package com.neonsong.app.playback

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.neonsong.app.data.local.EQ_MAX_GAIN_DB
import com.neonsong.app.data.local.EqualizerPreferences
import com.neonsong.app.data.local.EqualizerPresets
import com.neonsong.app.data.local.SettingsPreferences
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Automatically switches Studio Master Clarity presets (SPEAKER / HEADPHONE / DAC)
 * and restores per-device saved 16-Band EQ curves whenever Bluetooth headphones,
 * wired IEMs, or USB DACs connect/disconnect.
 */
class SmartRouteProfileManager(
    context: Context,
    private val settingsPreferences: SettingsPreferences,
    private val equalizerPreferences: EqualizerPreferences,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class SavedRouteEq(
        val enabled: Boolean,
        val presetName: String,
        val gainsDb: List<Float>,
    )

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val routeMutex = Mutex()

    @Volatile var autoSwitchEnabled: Boolean = true
        private set

    @Volatile var activeRouteKey: String = ""
        private set

    private var syncedRouteKey: String = ""

    @Volatile private var lastRouteJob: Job? = null
    @Volatile private var lastClarityJob: Job? = null

    internal suspend fun awaitIdleForTesting() {
        lastRouteJob?.join()
        lastClarityJob?.join()
        routeMutex.withLock {}
    }

    init {
        scope.launch(ioDispatcher) {
            equalizerPreferences.settings
                .distinctUntilChanged()
                .collect { currentEq ->
                    routeMutex.withLock {
                        if (syncedRouteKey.isNotEmpty() && syncedRouteKey == activeRouteKey) {
                            saveEqForRoute(
                                routeKey = syncedRouteKey,
                                enabled = currentEq.enabled,
                                presetName = currentEq.presetName,
                                gainsDb = currentEq.gainsDb,
                            )
                        }
                    }
                }
        }
    }

    fun setAutoSwitchEnabled(enabled: Boolean) {
        autoSwitchEnabled = enabled
    }

    /** Records a manual Clarity preset choice under the active route so future route switches keep it. */
    fun onClarityPresetChanged(presetIndex: Int) {
        lastClarityJob = scope.launch(ioDispatcher) {
            routeMutex.withLock {
                if (syncedRouteKey.isNotEmpty()) {
                    saveClarityForRoute(syncedRouteKey, presetIndex)
                }
            }
        }
    }

    private fun hasWiredHeadphones(): Boolean = runCatching {
        audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any { dev ->
            dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && dev.type == AudioDeviceInfo.TYPE_USB_HEADSET)
        } == true
    }.getOrDefault(false)

    /**
     * Call whenever Bluetooth, Wired, or USB DAC state changes, and save current EQ
     * to the outgoing route before loading the incoming route's profile.
     * On cold start where the device matches the previous session's active route (or no prior
     * route is recorded), preserves the user's currently persisted EQ and Clarity choices.
     */
    fun onRouteChanged(
        bluetoothActive: Boolean,
        bluetoothName: String?,
        usbDacName: String?,
        hasUsbDac: Boolean,
        applyClarityPresetToEngines: (ClarityPreset) -> Unit,
    ) {
        if (!autoSwitchEnabled) return

        val wiredActive = !hasUsbDac && !bluetoothActive && hasWiredHeadphones()
        val safeDacName = usbDacName?.trim()?.replace(':', '_')?.lowercase()
        val safeBtName = bluetoothName?.trim()?.replace(':', '_')?.lowercase()
        val newRouteKey = when {
            hasUsbDac && !safeDacName.isNullOrBlank() -> "dac:$safeDacName"
            bluetoothActive && !safeBtName.isNullOrBlank() -> "bt:$safeBtName"
            wiredActive -> ROUTE_WIRED_HEADPHONE
            else -> ROUTE_SPEAKER
        }

        if (newRouteKey == activeRouteKey) return
        val previousRouteKey = activeRouteKey
        activeRouteKey = newRouteKey

        val targetClarityPreset = when {
            hasUsbDac -> ClarityPresets.DAC          // Index 3 in DspProcessor.h
            bluetoothActive || wiredActive -> ClarityPresets.HEADPHONE // Index 2 in DspProcessor.h
            else -> ClarityPresets.SPEAKER           // Index 1 in DspProcessor.h
        }

        lastRouteJob = scope.launch(ioDispatcher) {
            routeMutex.withLock {
                if (activeRouteKey != newRouteKey) return@withLock

                val lastPersistedRoute = prefs.getString(KEY_LAST_ROUTE_KEY, null)
                prefs.edit().putString(KEY_LAST_ROUTE_KEY, newRouteKey).apply()

                val effectiveOutgoingRoute = syncedRouteKey.ifEmpty { lastPersistedRoute.orEmpty() }
                val isColdStartSameOrFirstRoute = syncedRouteKey.isEmpty() &&
                    (lastPersistedRoute.isNullOrEmpty() || lastPersistedRoute == newRouteKey)

                if (isColdStartSameOrFirstRoute) {
                    syncedRouteKey = newRouteKey
                    val currentEq = runCatching { equalizerPreferences.settings.first() }.getOrNull()
                    if (currentEq != null) {
                        saveEqForRoute(newRouteKey, currentEq.enabled, currentEq.presetName, currentEq.gainsDb)
                    }
                    val currentClarity = runCatching { settingsPreferences.settings.first().clarityPreset }.getOrNull()
                    if (currentClarity != null) {
                        saveClarityForRoute(newRouteKey, currentClarity)
                    }
                    Log.i(TAG, "Cold-start preserved EQ & Clarity for route '$newRouteKey'")
                    return@withLock
                }

                // Outgoing route snapshot before switching syncedRouteKey to the new route
                if (effectiveOutgoingRoute.isNotEmpty() && effectiveOutgoingRoute != newRouteKey) {
                    if (syncedRouteKey.isNotEmpty() || loadEqForRoute(effectiveOutgoingRoute) == null) {
                        runCatching {
                            val currentEq = equalizerPreferences.settings.first()
                            saveEqForRoute(effectiveOutgoingRoute, currentEq.enabled, currentEq.presetName, currentEq.gainsDb)
                        }
                    }
                    if (syncedRouteKey.isNotEmpty() || loadClarityForRoute(effectiveOutgoingRoute) == null) {
                        runCatching {
                            val currentClarity = settingsPreferences.settings.first().clarityPreset
                            saveClarityForRoute(effectiveOutgoingRoute, currentClarity)
                        }
                    }
                }

                // Switch active sync target before writing restored state so DataStore emissions stay under newRouteKey
                syncedRouteKey = newRouteKey

                val targetClarityIndex = loadClarityForRoute(newRouteKey) ?: targetClarityPreset.index
                val resolvedClarityPreset = ClarityPresets.fromIndex(targetClarityIndex)
                applyClarityPresetToEngines(resolvedClarityPreset)
                runCatching { settingsPreferences.setClarityPreset(resolvedClarityPreset.index) }

                runCatching {
                    val restored = loadEqForRoute(newRouteKey)
                    if (restored != null) {
                        equalizerPreferences.setState(
                            enabled = restored.enabled,
                            presetName = restored.presetName,
                            gainsDb = restored.gainsDb,
                        )
                        Log.i(TAG, "Auto-switched EQ (${restored.presetName}) & Clarity ($resolvedClarityPreset) for device '$newRouteKey'")
                    } else {
                        Log.i(TAG, "Auto-switched Clarity ($resolvedClarityPreset) for new device '$newRouteKey'")
                    }
                }
            }
        }
    }

    private fun saveEqForRoute(
        routeKey: String,
        enabled: Boolean,
        presetName: String,
        gainsDb: List<Float>,
    ) {
        if (gainsDb.isEmpty()) return
        val csv = gainsDb.joinToString(",") { gain ->
            val safeGain = if (gain.isFinite()) gain.coerceIn(-EQ_MAX_GAIN_DB, EQ_MAX_GAIN_DB) else 0f
            "%.2f".format(java.util.Locale.US, safeGain)
        }
        prefs.edit()
            .putBoolean("eq_on_$routeKey", enabled)
            .putString("eq_preset_$routeKey", presetName)
            .putString("eq_gains_$routeKey", csv)
            .apply()
    }

    private fun loadEqForRoute(routeKey: String): SavedRouteEq? {
        val csv = prefs.getString("eq_gains_$routeKey", null) ?: return null
        val gains = csv.split(',').mapNotNull { token ->
            token.trim().toFloatOrNull()?.takeIf { f -> f.isFinite() }?.coerceIn(-EQ_MAX_GAIN_DB, EQ_MAX_GAIN_DB)
        }
        if (gains.size != NativeAudioEngine.EQUALIZER_BAND_COUNT) return null
        val enabled = prefs.getBoolean("eq_on_$routeKey", true)
        val rawPreset = prefs.getString("eq_preset_$routeKey", null)
        val presetName = if (rawPreset == EqualizerPresets.CUSTOM_NAME) {
            EqualizerPresets.CUSTOM_NAME
        } else {
            rawPreset?.let(EqualizerPresets::byName)?.name ?: EqualizerPresets.CUSTOM_NAME
        }
        return SavedRouteEq(enabled = enabled, presetName = presetName, gainsDb = gains)
    }

    private fun saveClarityForRoute(routeKey: String, clarityIndex: Int) {
        prefs.edit()
            .putInt("clarity_$routeKey", clarityIndex.coerceIn(0, 3))
            .apply()
    }

    private fun loadClarityForRoute(routeKey: String): Int? =
        if (prefs.contains("clarity_$routeKey")) prefs.getInt("clarity_$routeKey", 0).coerceIn(0, 3) else null

    companion object {
        private const val TAG = "SmartRouteProfile"
        private const val PREFS_NAME = "neonsong_smart_route_profiles"
        private const val KEY_LAST_ROUTE_KEY = "last_active_route_key"
        private const val ROUTE_SPEAKER = "speaker:internal"
        private const val ROUTE_WIRED_HEADPHONE = "wired:headphones"
    }
}
