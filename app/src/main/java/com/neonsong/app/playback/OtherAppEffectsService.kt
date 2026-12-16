@file:Suppress("DEPRECATION") // Virtualizer is the session-scoped spatial effect on supported devices.

package com.neonsong.app.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.AudioEffect
import android.media.audiofx.Virtualizer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.neonsong.app.MainActivity
import com.neonsong.app.R
import com.neonsong.app.data.autoeq.AutoEqController
import com.neonsong.app.data.local.EqualizerPreferences
import com.neonsong.app.data.local.SettingsPreferences
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Singleton
class OtherAppEffectsMonitor @Inject constructor() {
    private val message = MutableStateFlow("Starting effects…")
    val status = message.asStateFlow()

    private val latest = MutableStateFlow(ExternalSoundHealth())
    val health = latest.asStateFlow()

    internal fun report(value: ExternalSoundHealth) {
        latest.value = value
        report(value.summary)
    }

    internal fun report(text: String) {
        message.value = text
    }

    fun start(context: Context) {
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, OtherAppEffectsService::class.java))
        }.onFailure {
            report("Could not start • toggle to retry")
            Log.w("OtherAppEffects", "Foreground start failed", it)
        }
    }
}

@AndroidEntryPoint
class OtherAppEffectsService : Service() {
    @Inject lateinit var settings: SettingsPreferences
    @Inject lateinit var equalizer: EqualizerPreferences
    @Inject lateinit var monitor: OtherAppEffectsMonitor

    @Inject lateinit var autoEq: AutoEqController
    @Inject lateinit var player: MusicPlayer

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessions by lazy { OtherAppSessions(packageName) }
    private data class Playback(
        val sessions: Map<Int, String> = emptyMap(),
        val active: Boolean = false,
        val route: Long = 0,
        val holding: Boolean = false,
        val systemSpatial: DeviceSpatial = DeviceSpatial.UNKNOWN,
        val rate: Int? = null,
        val check: Long = 0,
    )

    private val playback = MutableStateFlow(Playback())
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var registered = false
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null
    private lateinit var notification: NotificationCompat.Builder

    private val gap = TrackGap()
    private var gapTimer: Job? = null
    private var outputs: Set<Int>? = null
    private var delayedClose: Job? = null

    private fun publishStatus(health: ExternalSoundHealth) {
        val changed = monitor.status.value != health.summary
        monitor.report(health)
        if (changed) runCatching {
            getSystemService(NotificationManager::class.java)?.notify(
                STATUS_ID, notification.setContentText(health.summary).build(),
            )
        }
    }

    private fun spatialState(manager: AudioManager): DeviceSpatial {
        if (Build.VERSION.SDK_INT < 32) return DeviceSpatial.UNKNOWN
        return runCatching {
            val system = manager.spatializer
            when {
                !system.isAvailable -> DeviceSpatial.UNAVAILABLE
                system.isEnabled -> DeviceSpatial.ENABLED
                else -> DeviceSpatial.OFF
            }
        }.getOrDefault(DeviceSpatial.UNKNOWN)
    }

    // A transient gap is normal when a player changes tracks. Hold the old
    // effect briefly, without extending the timeout for duplicate callbacks.
    private fun checkPlayback() {
        val manager = audio ?: return
        val normalMode = runCatching { manager.mode == AudioManager.MODE_NORMAL }.getOrDefault(false)
        val playing = normalMode && runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                manager.activePlaybackConfigurations.any { config ->
                    val attrs = config.audioAttributes
                    attrs.usage == AudioAttributes.USAGE_MEDIA &&
                        (attrs.contentType == AudioAttributes.CONTENT_TYPE_MUSIC ||
                            attrs.contentType == AudioAttributes.CONTENT_TYPE_MOVIE ||
                            attrs.contentType == AudioAttributes.CONTENT_TYPE_UNKNOWN)
                }
            } else manager.isMusicActive
        }.getOrDefault(false)
        val remaining = gap.sample(playing, normalMode, SystemClock.elapsedRealtime())
        if (remaining == null) {
            gapTimer?.cancel()
            gapTimer = null
        } else if (gapTimer == null) {
            gapTimer = scope.launch {
                delay(remaining)
                gapTimer = null
                checkPlayback()
            }
        }
        val old = playback.value
        val stopped = (old.active && !gap.active) || !normalMode
        if (stopped) {
            delayedClose?.cancel()
            sessions.clear()
        }
        playback.value = old.copy(
            sessions = if (stopped) emptyMap() else old.sessions,
            active = gap.active,
            holding = gap.holding,
            systemSpatial = spatialState(manager),
            rate = manager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull(),
            check = old.check + 1,
        )
    }

    private fun outputsChanged() {
        val ids = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.map { it.id }?.toSet() ?: return
        val previous = outputs
        outputs = ids
        if (previous != null && ids != previous) {
            val old = playback.value
            playback.value = old.copy(route = old.route + 1)
        }
        checkPlayback()
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = outputsChanged()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = outputsChanged()
    }

    private fun watchPlayback() {
        val main = Handler(Looper.getMainLooper())
        if (Build.VERSION.SDK_INT >= 26) {
            val callback = object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                    checkPlayback()
                }
            }
            runCatching { audio?.registerAudioPlaybackCallback(callback, main) }
                .onSuccess { playbackCallback = callback }
        }
        runCatching { audio?.registerAudioDeviceCallback(devices, main) }
        scope.launch {
            while (isActive) {
                checkPlayback()
                // Also recover after missed broadcasts, service restart or a lost effect handle.
                delay(if (playbackCallback == null) 1500L else if (playback.value.active) 6000L else 30000L)
            }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Broadcasts are exported by design. Ignore malformed data and unrelated content.
            runCatching {
                val open = when (intent.action) {
                    AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> true
                    AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> false
                    else -> return
                }
                val type = intent.getIntExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                if (open && type != AudioEffect.CONTENT_TYPE_MUSIC && type != AudioEffect.CONTENT_TYPE_MOVIE) return
                val owner = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
                if (Build.VERSION.SDK_INT >= 34 && sentFromPackage?.let { it != owner } == true) return
                val id = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
                sessions.update(id, owner, open)?.let { owners ->
                    delayedClose?.cancel()
                    if (!open && owners.isEmpty() && playback.value.active) {
                        // CLOSE/OPEN bursts should never attach the shared mix in between.
                        delayedClose = scope.launch {
                            delay(900)
                            playback.value = playback.value.copy(sessions = emptyMap())
                        }
                    } else {
                        playback.value = playback.value.copy(sessions = owners)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        try {
            val notifications = checkNotNull(getSystemService(NotificationManager::class.java))
            if (Build.VERSION.SDK_INT >= 26) {
                notifications.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Effects for other apps", NotificationManager.IMPORTANCE_LOW),
                )
            }
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val disable = Intent(this, OtherAppEffectsService::class.java).setAction(STOP)
            notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_logo)
                .setContentTitle("Neon Song • Effects for other apps")
                .setContentText("Listening for compatible music sessions")
                .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags))
                .addAction(0, "Turn off", PendingIntent.getService(this, 0, disable, flags))
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
            startForeground(STATUS_ID, notification.build())
            val filter = IntentFilter(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
            }
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            registered = true
        } catch (failure: RuntimeException) {
            Log.w("OtherAppEffects", "Session listener unavailable", failure)
            monitor.report("Could not start • toggle to retry")
            stopSelf()
            return
        }
        watchPlayback()
        scope.launch(Dispatchers.Default) {
            val effects = ExternalAudioRouter(OtherAppProcessors(::SessionEffects))
            var lastRoute = -1L
            try {
                val profiles = combine(settings.settings, equalizer.settings, autoEq.enabled, autoEq.state) {
                    misc, eq, on, state ->
                    if (misc.otherAppEffectsEnabled) {
                        OtherAppProfile.from(misc, eq, state.settings, on).forOutput() to misc.sharedOutputFallback
                    } else null
                }.distinctUntilChanged()
                // Preparing a queue on activity startup must not release another player's EQ.
                val neon = player.state.map { it.isPlaying && !it.isBuffering }.distinctUntilChanged()
                var previous: OtherAppProfile? = null
                combine(profiles, playback, neon) { config, signal, own ->
                    config?.let { Triple(it, signal, own) }
                }.takeWhile { it != null }.collectLatest { state ->
                    val (config, signal, own) = checkNotNull(state)
                    val (target, allowShared) = config
                    val before = previous?.gainsDb
                    val after = target.gainsDb
                    val moving = signal.active && !own && before != null && after != null && before != after
                    val steps = if (moving) 5 else 1
                    for (step in 1..steps) {
                        val frame = if (step == steps) target else target.copy(
                            gainsDb = interpolateExternalCurve(checkNotNull(before), checkNotNull(after), step / 5f),
                        )
                        val health = effects.update(
                            frame, signal.sessions, signal.active, own,
                            allowShared = allowShared, reconnect = signal.route != lastRoute,
                        )
                        lastRoute = signal.route
                        previous = if (health.connected) frame else null
                        if (step < steps) delay(12) else withContext(Dispatchers.Main) {
                            publishStatus(health.copy(
                                systemSpatial = signal.systemSpatial,
                                routeRateHz = signal.rate,
                                betweenTracks = signal.holding,
                            ))
                        }
                    }
                }
                withContext(Dispatchers.Main) { stopSelf() }
            } finally {
                effects.close()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            scope.launch {
                runCatching { settings.setOtherAppEffects(false) }
                    .onFailure { Log.w("OtherAppEffects", "Could not save switch", it) }
                stopSelf()
            }
            return START_NOT_STICKY
        }
        // MainActivity starts this service again on every resume. Existing
        // sessions are healthy until the platform tells us otherwise.
        if (registered) checkPlayback()
        return START_STICKY
    }

    override fun onDestroy() {
        if (registered) unregisterReceiver(receiver)
        if (Build.VERSION.SDK_INT >= 26) {
            playbackCallback?.let { runCatching { audio?.unregisterAudioPlaybackCallback(it) } }
        }
        runCatching { audio?.unregisterAudioDeviceCallback(devices) }
        scope.cancel()
        monitor.report(ExternalSoundHealth())
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    private companion object {
        const val CHANNEL = "other_app_effects"
        const val STATUS_ID = 8107
        const val STOP = "com.neonsong.app.STOP_OTHER_APP_EFFECTS"
    }
}

private class SessionEffects(private val id: Int, override val owner: String) : SessionProcessor {
    private val tone = PlatformToneEffect()
    private var spatial: Virtualizer? = null
    private var retrySpatialAt = 0L
    private var appliedStrength: Short? = null

    override fun applyProfile(profile: OtherAppProfile): EffectStatus {
        val gains = profile.gainsDb
        val strength = profile.spatialStrength
        if (gains == null) tone.close()
        if (strength == null) releaseSpatial()
        val toneApplied = gains != null && tone.apply(id, gains.toFloatArray(), sharedOutput = id == 0)
        val spatialApplied = id > 0 && strength != null && SystemClock.elapsedRealtime() >= retrySpatialAt && runCatching {
            val effect = spatial ?: Virtualizer(0, id).also { spatial = it }
            check(effect.hasControl())
            if (effect.strengthSupported && appliedStrength != strength) effect.setStrength(strength)
            if (!effect.enabled) check(effect.setEnabled(true) == AudioEffect.SUCCESS)
            check(effect.enabled && effect.virtualizationMode != Virtualizer.VIRTUALIZATION_MODE_OFF)
            appliedStrength = strength
        }.onFailure {
            releaseSpatial()
            retrySpatialAt = SystemClock.elapsedRealtime() + 30_000L
        }.isSuccess
        return when {
            !toneApplied && !spatialApplied -> EffectStatus.UNAVAILABLE
            gains != null && !toneApplied -> EffectStatus.SPATIAL_ONLY
            strength != null && !spatialApplied -> EffectStatus.TONE_ONLY
            else -> EffectStatus.ACTIVE
        }
    }

    private fun releaseSpatial() {
        val effect = spatial ?: return
        spatial = null
        appliedStrength = null
        runCatching { if (effect.hasControl()) effect.setEnabled(false) }
        runCatching { effect.release() }
    }

    override fun close() {
        tone.close()
        releaseSpatial()
    }
}
