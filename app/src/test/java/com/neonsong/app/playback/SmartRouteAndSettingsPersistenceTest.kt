package com.neonsong.app.playback

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.local.EQ_BAND_FREQS_HZ
import com.neonsong.app.data.local.EqualizerPreferences
import com.neonsong.app.data.local.EqualizerPresets
import com.neonsong.app.data.local.SettingsPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class SmartRouteAndSettingsPersistenceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("neonsong_smart_route_profiles", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun coldStartOnSameRoute_preservesUserEqualizerAndClarityPresetEvenWithLegacyRouteCache() = runBlocking {
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val eqStore = PreferenceDataStoreFactory.create(scope = ioScope) {
                tempFolder.newFile("eq_cold_start.preferences_pb")
            }
            val miscStore = PreferenceDataStoreFactory.create(scope = ioScope) {
                tempFolder.newFile("misc_cold_start.preferences_pb")
            }
            val eqPrefs = EqualizerPreferences(eqStore)
            val miscPrefs = SettingsPreferences(miscStore, context)

            // User explicitly applied Rock preset and Reference (0) clarity before closing app
            eqPrefs.applyPreset(EqualizerPresets.ROCK)
            miscPrefs.setClarityPreset(ClarityPresets.REFERENCE.index)

            // Simulate stale legacy SmartRouteProfileManager cache from an older session
            val flatCsv = List(EQ_BAND_FREQS_HZ.size) { "0.00" }.joinToString(",")
            context.getSharedPreferences("neonsong_smart_route_profiles", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("eq_on_speaker:internal", false)
                .putString("eq_gains_speaker:internal", flatCsv)
                .commit()

            val appliedToEngines = mutableListOf<ClarityPreset>()
            val manager = SmartRouteProfileManager(
                context = context,
                settingsPreferences = miscPrefs,
                equalizerPreferences = eqPrefs,
                scope = ioScope,
            )

            // First route init after cold start on phone speaker
            manager.onRouteChanged(
                bluetoothActive = false,
                bluetoothName = null,
                usbDacName = null,
                hasUsbDac = false,
                applyClarityPresetToEngines = { appliedToEngines += it },
            )
            manager.awaitIdleForTesting()

            // Must NOT overwrite saved EQ, preset name, or clarity preset
            val persistedEq = eqPrefs.settings.first()
            assertThat(persistedEq.enabled).isTrue()
            assertThat(persistedEq.presetName).isEqualTo(EqualizerPresets.ROCK.name)
            assertThat(persistedEq.gainsDb).isEqualTo(EqualizerPresets.ROCK.gainsDb)
            assertThat(miscPrefs.settings.first().clarityPreset).isEqualTo(ClarityPresets.REFERENCE.index)
            assertThat(appliedToEngines).isEmpty()
        } finally {
            ioScope.cancel()
        }
    }

    @Test
    fun reopenAfterColdStart_preservesCustomEqAndNamedPresetsAcrossProcessRecreation() = runBlocking {
        val eqFile = tempFolder.newFile("eq_reopen.preferences_pb")
        val miscFile = tempFolder.newFile("misc_reopen.preferences_pb")

        val session1Scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val eqStore1 = PreferenceDataStoreFactory.create(scope = session1Scope) { eqFile }
            val miscStore1 = PreferenceDataStoreFactory.create(scope = session1Scope) { miscFile }
            val eqPrefs1 = EqualizerPreferences(eqStore1)
            val miscPrefs1 = SettingsPreferences(miscStore1, context)
            val manager1 = SmartRouteProfileManager(
                context = context,
                settingsPreferences = miscPrefs1,
                equalizerPreferences = eqPrefs1,
                scope = session1Scope,
            )

            manager1.onRouteChanged(
                bluetoothActive = false,
                bluetoothName = null,
                usbDacName = null,
                hasUsbDac = false,
                applyClarityPresetToEngines = {},
            )
            manager1.awaitIdleForTesting()

            // User selects Vocal Clarity and DAC clarity, then process closes
            eqPrefs1.applyPreset(EqualizerPresets.VOCAL_CLARITY)
            miscPrefs1.setClarityPreset(ClarityPresets.DAC.index)
            manager1.awaitIdleForTesting()
        } finally {
            session1Scope.cancel()
        }

        // Cold reopen with fresh managers reading the same files
        val session2Scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val eqStore2 = PreferenceDataStoreFactory.create(scope = session2Scope) { eqFile }
            val miscStore2 = PreferenceDataStoreFactory.create(scope = session2Scope) { miscFile }
            val eqPrefs2 = EqualizerPreferences(eqStore2)
            val miscPrefs2 = SettingsPreferences(miscStore2, context)
            val manager2 = SmartRouteProfileManager(
                context = context,
                settingsPreferences = miscPrefs2,
                equalizerPreferences = eqPrefs2,
                scope = session2Scope,
            )

            manager2.onRouteChanged(
                bluetoothActive = false,
                bluetoothName = null,
                usbDacName = null,
                hasUsbDac = false,
                applyClarityPresetToEngines = {},
            )
            manager2.awaitIdleForTesting()

            val restoredEq = eqPrefs2.settings.first()
            assertThat(restoredEq.enabled).isTrue()
            assertThat(restoredEq.presetName).isEqualTo(EqualizerPresets.VOCAL_CLARITY.name)
            assertThat(restoredEq.gainsDb).isEqualTo(EqualizerPresets.VOCAL_CLARITY.gainsDb)
            assertThat(miscPrefs2.settings.first().clarityPreset).isEqualTo(ClarityPresets.DAC.index)
        } finally {
            session2Scope.cancel()
        }
    }

    @Test
    fun genuineRouteSwitch_preservesNamedPresetNamesAndManualClarityPerDevice() = runBlocking {
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val eqStore = PreferenceDataStoreFactory.create(scope = ioScope) {
                tempFolder.newFile("eq_route_switch.preferences_pb")
            }
            val miscStore = PreferenceDataStoreFactory.create(scope = ioScope) {
                tempFolder.newFile("misc_route_switch.preferences_pb")
            }
            val eqPrefs = EqualizerPreferences(eqStore)
            val miscPrefs = SettingsPreferences(miscStore, context)
            val manager = SmartRouteProfileManager(
                context = context,
                settingsPreferences = miscPrefs,
                equalizerPreferences = eqPrefs,
                scope = ioScope,
            )

            // 1. Start on Speaker with Jazz + Reference clarity
            eqPrefs.applyPreset(EqualizerPresets.JAZZ)
            miscPrefs.setClarityPreset(ClarityPresets.REFERENCE.index)
            manager.onRouteChanged(
                bluetoothActive = false,
                bluetoothName = null,
                usbDacName = null,
                hasUsbDac = false,
                applyClarityPresetToEngines = {},
            )
            manager.awaitIdleForTesting()

            // 2. Connect Bluetooth headphones -> switches to HEADPHONE clarity
            val enginePresets = mutableListOf<ClarityPreset>()
            manager.onRouteChanged(
                bluetoothActive = true,
                bluetoothName = "Sony XM5",
                usbDacName = null,
                hasUsbDac = false,
                applyClarityPresetToEngines = { enginePresets += it },
            )
            manager.awaitIdleForTesting()
            assertThat(enginePresets.last()).isEqualTo(ClarityPresets.HEADPHONE)

            // 3. On Bluetooth, user chooses Deep Bass Clean + DAC Clarity
            eqPrefs.applyPreset(EqualizerPresets.DEEP_BASS)
            miscPrefs.setClarityPreset(ClarityPresets.DAC.index)
            manager.onClarityPresetChanged(ClarityPresets.DAC.index)
            manager.awaitIdleForTesting()

            // 4. Disconnect Bluetooth back to Speaker -> Speaker keeps Jazz & Reference!
            manager.onRouteChanged(
                bluetoothActive = false,
                bluetoothName = null,
                usbDacName = null,
                hasUsbDac = false,
                applyClarityPresetToEngines = { enginePresets += it },
            )
            manager.awaitIdleForTesting()
            assertThat(eqPrefs.settings.first().presetName).isEqualTo(EqualizerPresets.JAZZ.name)
            assertThat(eqPrefs.settings.first().gainsDb).isEqualTo(EqualizerPresets.JAZZ.gainsDb)
            assertThat(miscPrefs.settings.first().clarityPreset).isEqualTo(ClarityPresets.REFERENCE.index)

            // 5. Reconnect Bluetooth -> restores Deep Bass Clean name AND manual DAC clarity!
            manager.onRouteChanged(
                bluetoothActive = true,
                bluetoothName = "Sony XM5",
                usbDacName = null,
                hasUsbDac = false,
                applyClarityPresetToEngines = { enginePresets += it },
            )
            manager.awaitIdleForTesting()
            val btEq = eqPrefs.settings.first()
            assertThat(btEq.enabled).isTrue()
            assertThat(btEq.presetName).isEqualTo(EqualizerPresets.DEEP_BASS.name)
            assertThat(btEq.gainsDb).isEqualTo(EqualizerPresets.DEEP_BASS.gainsDb)
            assertThat(miscPrefs.settings.first().clarityPreset).isEqualTo(ClarityPresets.DAC.index)
        } finally {
            ioScope.cancel()
        }
    }

    @Test
    fun smartSwitchDisabled_neverChangesEqOrClarityOnRouteEvents() = runBlocking {
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val eqStore = PreferenceDataStoreFactory.create(scope = ioScope) {
                tempFolder.newFile("eq_disabled_switch.preferences_pb")
            }
            val miscStore = PreferenceDataStoreFactory.create(scope = ioScope) {
                tempFolder.newFile("misc_disabled_switch.preferences_pb")
            }
            val eqPrefs = EqualizerPreferences(eqStore)
            val miscPrefs = SettingsPreferences(miscStore, context)
            eqPrefs.applyPreset(EqualizerPresets.ELECTRONIC)
            miscPrefs.setClarityPreset(ClarityPresets.REFERENCE.index)

            val manager = SmartRouteProfileManager(
                context = context,
                settingsPreferences = miscPrefs,
                equalizerPreferences = eqPrefs,
                scope = ioScope,
            )
            manager.setAutoSwitchEnabled(false)

            val enginePresets = mutableListOf<ClarityPreset>()
            manager.onRouteChanged(
                bluetoothActive = false,
                bluetoothName = null,
                usbDacName = null,
                hasUsbDac = false,
                applyClarityPresetToEngines = { enginePresets += it },
            )
            manager.onRouteChanged(
                bluetoothActive = true,
                bluetoothName = "Buds",
                usbDacName = null,
                hasUsbDac = false,
                applyClarityPresetToEngines = { enginePresets += it },
            )
            manager.awaitIdleForTesting()

            assertThat(enginePresets).isEmpty()
            assertThat(eqPrefs.settings.first().presetName).isEqualTo(EqualizerPresets.ELECTRONIC.name)
            assertThat(miscPrefs.settings.first().clarityPreset).isEqualTo(ClarityPresets.REFERENCE.index)
        } finally {
            ioScope.cancel()
        }
    }

    @Test
    fun equalizerSetState_updatesEnabledPresetAndGainsAtomically() = runBlocking {
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val eqStore = PreferenceDataStoreFactory.create(scope = ioScope) {
                tempFolder.newFile("eq_atomic_state.preferences_pb")
            }
            val eqPrefs = EqualizerPreferences(eqStore)
            eqPrefs.setState(
                enabled = true,
                presetName = EqualizerPresets.ACOUSTIC.name,
                gainsDb = EqualizerPresets.ACOUSTIC.gainsDb,
            )
            val state = eqPrefs.settings.first()
            assertThat(state.enabled).isTrue()
            assertThat(state.presetName).isEqualTo(EqualizerPresets.ACOUSTIC.name)
            assertThat(state.gainsDb).isEqualTo(EqualizerPresets.ACOUSTIC.gainsDb)
        } finally {
            ioScope.cancel()
        }
    }
}
