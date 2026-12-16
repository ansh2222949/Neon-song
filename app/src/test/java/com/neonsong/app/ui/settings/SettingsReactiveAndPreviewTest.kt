package com.neonsong.app.ui.settings

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.R
import com.neonsong.app.data.backup.BackupRepository
import com.neonsong.app.data.discover.DiscoverRepository
import com.neonsong.app.data.download.TrackDownloadManager
import com.neonsong.app.data.generate.GenerateRepository
import com.neonsong.app.data.local.EqualizerPreferences
import com.neonsong.app.data.local.AutoMixPreset
import com.neonsong.app.data.local.EqualizerPresets
import com.neonsong.app.data.local.EqualizerSettings
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.ScrobblerPreferences
import com.neonsong.app.data.local.ScrobblerSettings
import com.neonsong.app.data.local.SessionData
import com.neonsong.app.data.local.SessionPreferences
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.local.ThemeMode
import com.neonsong.app.data.local.ThemePreferences
import com.neonsong.app.data.local.db.DownloadedTrackDao
import com.neonsong.app.data.local.db.RecommendationExclusionEntity
import com.neonsong.app.data.model.AuthState
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.playlist.PlaylistImportManager
import com.neonsong.app.data.playlist.PlaylistRepository
import com.neonsong.app.data.repository.AuthRepository
import com.neonsong.app.data.repository.HomeRepository
import com.neonsong.app.data.repository.LastFmAuthCallbackCoordinator
import com.neonsong.app.data.repository.ThemeRepository
import com.neonsong.app.data.repository.ThemeUiState
import com.neonsong.app.data.spotify.SpotifyAuthManager
import com.neonsong.app.data.spotify.SpotifyIsrcMatcher
import com.neonsong.app.data.spotify.SpotifyLibraryManager
import com.neonsong.app.data.update.AppUpdateManager
import com.neonsong.app.data.update.UpdateInfo
import com.neonsong.app.data.ytmusic.YtConnection
import com.neonsong.app.data.ytmusic.YtMusicAuthManager
import com.neonsong.app.data.ytmusic.YtMusicLibraryManager
import com.neonsong.app.data.ytmusic.YtMusicPreferences
import com.neonsong.app.data.ytmusic.YtMusicSyncManager
import com.neonsong.app.data.ytmusic.YtSyncState
import com.neonsong.app.playback.LoudnessPrefs
import com.neonsong.app.playback.LoudnessSettings
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.NativeAudioEngine
import com.neonsong.app.presence.DiscordPresencePreferences
import com.neonsong.app.ui.common.NeonBrand
import com.neonsong.app.ui.theme.MAX_CORNER_SCALE
import com.neonsong.app.ui.theme.MIN_CORNER_SCALE
import com.neonsong.app.ui.theme.NeonCornerTokens
import com.neonsong.app.ui.theme.clampCornerScale
import com.neonsong.app.util.AppLocaleManager
import com.neonsong.app.util.FileExportHelper
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class SettingsReactiveAndPreviewTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    private fun createViewModel(
        themeRepository: ThemeRepository = mockk(relaxed = true),
        settingsPreferences: SettingsPreferences = mockk(relaxed = true),
        musicPlayer: MusicPlayer = mockk(relaxed = true),
    ): SettingsViewModel {
        val authRepository = mockk<AuthRepository>(relaxed = true).apply {
            every { authState } returns MutableStateFlow(AuthState.SignedOut)
        }
        val authCallback = mockk<LastFmAuthCallbackCoordinator>(relaxed = true).apply {
            every { pendingToken } returns MutableStateFlow(null)
        }
        val sessionPreferences = mockk<SessionPreferences>(relaxed = true).apply {
            every { session } returns MutableStateFlow(SessionData())
        }
        every { themeRepository.uiState } returns MutableStateFlow(mockk<ThemeUiState>(relaxed = true))
        every { settingsPreferences.settings } returns MutableStateFlow(MiscSettings())
        val playlistRepository = mockk<PlaylistRepository>(relaxed = true).apply {
            every { playlists } returns MutableStateFlow(emptyList())
        }
        val scrobblerPreferences = mockk<ScrobblerPreferences>(relaxed = true).apply {
            every { settings } returns MutableStateFlow(ScrobblerSettings())
        }
        val discordPresencePreferences = mockk<DiscordPresencePreferences>(relaxed = true).apply {
            every { enabled } returns MutableStateFlow(true)
        }
        val discordPresenceManager = mockk<com.neonsong.app.presence.DiscordPresenceManager>(relaxed = true).apply {
            every { status } returns MutableStateFlow(com.neonsong.app.presence.DiscordConnectionStatus())
        }
        val equalizerPreferences = mockk<EqualizerPreferences>(relaxed = true).apply {
            every { settings } returns MutableStateFlow(EqualizerSettings())
        }
        val loudnessPrefs = mockk<LoudnessPrefs>(relaxed = true).apply {
            every { settings } returns MutableStateFlow(LoudnessSettings())
        }
        val ytAuthManager = mockk<YtMusicAuthManager>(relaxed = true).apply {
            every { connection } returns MutableStateFlow(YtConnection.DISCONNECTED)
        }
        val ytMusicSyncManager = mockk<YtMusicSyncManager>(relaxed = true).apply {
            every { state } returns MutableStateFlow(YtSyncState.Idle)
        }
        val ytMusicPreferences = mockk<YtMusicPreferences>(relaxed = true).apply {
            every { syncEnabled } returns MutableStateFlow(false)
            every { historySyncEnabled } returns MutableStateFlow(true)
            every { lastSyncAt } returns MutableStateFlow(0L)
            every { syncedPlaylistIds } returns MutableStateFlow(null)
            every { hiddenLibraryPlaylistIds } returns MutableStateFlow(emptySet())
        }
        val ytMusicLibraryManager = mockk<YtMusicLibraryManager>(relaxed = true).apply {
            every { accountPlaylists } returns MutableStateFlow(emptyList())
        }
        val downloadedTrackDao = mockk<DownloadedTrackDao>(relaxed = true).apply {
            every { count() } returns MutableStateFlow(0)
            every { totalBytes() } returns MutableStateFlow(0L)
        }
        val generateRepository = mockk<GenerateRepository>(relaxed = true).apply {
            every { observeRecommendationExclusions() } returns MutableStateFlow(emptyList<RecommendationExclusionEntity>())
        }
        val appUpdateManager = mockk<AppUpdateManager>(relaxed = true).apply {
            every { updateInfo } returns MutableStateFlow(UpdateInfo())
        }
        every { musicPlayer.state } returns MutableStateFlow(MusicPlayerState())
        every { musicPlayer.progressState } returns MutableStateFlow(
            com.neonsong.app.playback.PlaybackProgressState(),
        )

        return SettingsViewModel(
            authRepository = authRepository,
            authCallback = authCallback,
            homeRepository = mockk<HomeRepository>(relaxed = true),
            sessionPreferences = sessionPreferences,
            themeRepository = themeRepository,
            settingsPreferences = settingsPreferences,
            otherAppEffects = com.neonsong.app.playback.OtherAppEffectsMonitor(),
            audioEngine = mockk<dagger.Lazy<NativeAudioEngine>>(relaxed = true),
            generateRepository = generateRepository,
            discoverRepository = mockk<DiscoverRepository>(relaxed = true),
            backupRepository = mockk<BackupRepository>(relaxed = true),
            playlistRepository = playlistRepository,
            musicPlayer = musicPlayer,
            downloadManager = mockk<TrackDownloadManager>(relaxed = true),
            fileExportHelper = mockk<FileExportHelper>(relaxed = true),
            scrobblerPreferences = scrobblerPreferences,
            discordPresencePreferences = discordPresencePreferences,
            discordPresenceManager = discordPresenceManager,
            equalizerPreferences = equalizerPreferences,
            loudnessPrefs = loudnessPrefs,
            ytAuthManager = ytAuthManager,
            ytMusicSyncManager = ytMusicSyncManager,
            ytMusicPreferences = ytMusicPreferences,
            ytMusicLibraryManager = ytMusicLibraryManager,
            downloadedTrackDao = downloadedTrackDao,
            appLocaleManager = mockk<AppLocaleManager>(relaxed = true),
            playlistImportManager = mockk<PlaylistImportManager>(relaxed = true),
            innerTube = mockk<InnerTubeMusicApi>(relaxed = true),
            appUpdateManager = appUpdateManager,
            spotifyAuthManager = mockk<SpotifyAuthManager>(relaxed = true),
            spotifyLibraryManager = mockk<SpotifyLibraryManager>(relaxed = true),
            spotifyIsrcMatcher = mockk<SpotifyIsrcMatcher>(relaxed = true),
            neonAudioGatewayClient = mockk(relaxed = true),
            context = RuntimeEnvironment.getApplication(),
        )
    }

    @Test
    fun amoledToggle_preservesSystemThemeMode() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("theme_amoled_test.preferences_pb")
        }
        val prefs = ThemePreferences(dataStore)

        prefs.setThemeMode(ThemeMode.SYSTEM)
        prefs.setAmoled(true)
        val afterEnable = prefs.prefs.first()
        assertThat(afterEnable.themeMode).isEqualTo(ThemeMode.SYSTEM)
        assertThat(afterEnable.amoled).isTrue()

        prefs.setAmoled(false)
        val afterDisable = prefs.prefs.first()
        assertThat(afterDisable.themeMode).isEqualTo(ThemeMode.SYSTEM)
        assertThat(afterDisable.amoled).isFalse()
    }

    @Test
    fun liquidGlassAndCornerScale_persistAndClampCorrectly() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("theme_glass_corner_test.preferences_pb")
        }
        val prefs = ThemePreferences(dataStore)

        prefs.setLiquidGlass(false)
        prefs.setCornerScale(2.5f)
        val high = prefs.prefs.first()
        assertThat(high.liquidGlass).isFalse()
        assertThat(high.cornerScale).isEqualTo(MAX_CORNER_SCALE)

        prefs.setCornerScale(0.1f)
        val low = prefs.prefs.first()
        assertThat(low.cornerScale).isEqualTo(MIN_CORNER_SCALE)
    }

    @Test
    fun neonCornerTokens_scaleProportionallyAndClampInvalidInputs() {
        val scaled = NeonCornerTokens(1.25f)
        assertThat(scaled.scale).isEqualTo(1.25f)
        assertThat(scaled.mediumDp.value).isWithin(0.01f).of(22.5f)
        assertThat(clampCornerScale(Float.NaN)).isEqualTo(1.0f)
    }

    @Test
    fun customLogoKeyPersistsWithoutStoringAPickerUriAndResetsToBuiltIn() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("app_logo.preferences_pb")
        }
        val context = RuntimeEnvironment.getApplication()
        val prefs = SettingsPreferences(store, context)
        val photos = com.neonsong.app.data.local.LogoPhotos(context)
        val bitmap = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
        val key = photos.save(bitmap)
        assertThat(NeonBrand.isPhoto(key)).isTrue()
        prefs.setAppIconKey(key)
        assertThat(prefs.settings.first().appIconKey).isEqualTo(key)
        assertThat(prefs.readAppIconKeySync()).isEqualTo(key)
        assertThat(photos.read(key)?.width).isEqualTo(96)
        NeonBrand.applyKey(key, bitmap)
        assertThat(NeonBrand.photo).isSameInstanceAs(bitmap)
        prefs.setAppIconKey(NeonBrand.KEY_BERU_3D)
        NeonBrand.applyKey(NeonBrand.KEY_BERU_3D)
        assertThat(NeonBrand.photo).isNull()
        assertThat(photos.read(key)).isNull()
        assertThat(prefs.settings.first().appIconKey).isEqualTo(NeonBrand.KEY_BERU_3D)
    }

    @Test
    fun logoStoreRejectsOversizedAndUncroppedImages() {
        val photos = com.neonsong.app.data.local.LogoPhotos(RuntimeEnvironment.getApplication())
        for ((width, height) in listOf(641 to 641, 64 to 96)) {
            val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            assertThat(runCatching { photos.save(bitmap) }.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        }
        assertThat(photos.read("photo_../../files")).isNull()
    }

    @Test
    fun logoKeysRejectPathsAndUnknownValues() {
        listOf(null, "", "photo_../test", "content://test/a", "file:///private.png", "photo_abc").forEach {
            assertThat(NeonBrand.normalize(it)).isEqualTo(NeonBrand.KEY_BERU_3D)
        }
    }

    @Test
    fun neonBrand_keyRoundTripAppliesDrawableRes() {
        NeonBrand.applyKey(NeonBrand.KEY_MONOCHROME_GLASS)
        assertThat(NeonBrand.AppIconRes).isEqualTo(R.drawable.ic_launcher_beru_foreground)
        assertThat(NeonBrand.keyForRes(NeonBrand.AppIconRes)).isEqualTo(NeonBrand.KEY_MONOCHROME_GLASS)

        NeonBrand.applyKey(NeonBrand.KEY_BERU_3D)
        assertThat(NeonBrand.AppIconRes).isEqualTo(R.drawable.beru_icon_3d)
        assertThat(NeonBrand.keyForRes(NeonBrand.AppIconRes)).isEqualTo(NeonBrand.KEY_BERU_3D)
    }

    @Test
    fun settingsViewModel_exposesLiveEqGainsOnDragAndPreset() {
        val musicPlayer = mockk<MusicPlayer>(relaxed = true)
        val vm = createViewModel(musicPlayer = musicPlayer)
        try {
            vm.previewEqBandGain(3, 5.5f)
            assertThat(vm.liveEqGains.value[3]).isEqualTo(5.5f)

            vm.applyEqPreset(EqualizerPresets.STUDIO_MASTER.name)
            assertThat(vm.liveEqGains.value).isEqualTo(EqualizerPresets.STUDIO_MASTER.gainsDb)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun settingsViewModel_persistsAppIconLiquidGlassAndCornerScale() {
        val themeRepository = mockk<ThemeRepository>(relaxed = true)
        val settingsPreferences = mockk<SettingsPreferences>(relaxed = true)
        val vm = createViewModel(
            themeRepository = themeRepository,
            settingsPreferences = settingsPreferences,
        )
        try {
            vm.setLiquidGlass(false)
            vm.setCornerScale(1.2f)
            vm.setAppIcon(R.drawable.ic_launcher_beru_foreground)

            coVerify { themeRepository.setLiquidGlass(false) }
            coVerify { themeRepository.setCornerScale(1.2f) }
            coVerify { settingsPreferences.setAppIconKey(NeonBrand.KEY_MONOCHROME_GLASS) }
            assertThat(NeonBrand.AppIconRes).isEqualTo(R.drawable.ic_launcher_beru_foreground)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun autoMixPresetsChangeTimingAndCurveTogetherAndRespectManualEdits() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("mix_presets.preferences_pb")
        }
        val prefs = SettingsPreferences(store, RuntimeEnvironment.getApplication())
        prefs.setAutomixBars(16)
        prefs.setAutomixRecovery(false)
        prefs.setAutoDJEnabled(true)
        for (preset in listOf(AutoMixPreset.SMOOTH, AutoMixPreset.CLUB, AutoMixPreset.DROP, AutoMixPreset.RANDOM, AutoMixPreset.ADAPTIVE)) {
            prefs.applyAutoMixPreset(preset)
            val settings = prefs.settings.first()
            assertThat(AutoMixPreset.entries.filter { it.matches(settings) }).containsExactly(preset)
            assertThat(settings.autoMixDurationSeconds).isEqualTo(prefs.autoMixDurationSeconds.first())
            assertThat(settings.automixBars).isEqualTo(16)
            assertThat(settings.automixRecovery).isFalse()
            assertThat(settings.autoDJEnabled).isTrue()
        }
        assertThat(prefs.autoMixDurationSeconds.first()).isNull()
        prefs.applyAutoMixPreset(AutoMixPreset.RANDOM)
        prefs.setAutoMixDurationSeconds(7)
        val manual = prefs.settings.first()
        assertThat(manual.automixRandom).isFalse()
        assertThat(AutoMixPreset.entries.any { it.matches(manual) }).isFalse()
        prefs.setAutoMixDurationSeconds(null)
        assertThat(AutoMixPreset.ADAPTIVE.matches(prefs.settings.first())).isTrue()
        prefs.applyAutoMixPreset(AutoMixPreset.RANDOM)
        prefs.setAutomixAdaptiveMode(false)
        prefs.setAutomixAdaptiveMode(true)
        assertThat(AutoMixPreset.ADAPTIVE.matches(prefs.settings.first())).isTrue()
    }

    @Test
    fun autoMixTimerDefaultsToAutoAndRestoresManualSecondsAcrossReaders() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("mix_duration.preferences_pb")
        }
        val prefs = SettingsPreferences(store, RuntimeEnvironment.getApplication())
        assertThat(prefs.autoMixDurationSeconds.first()).isNull()
        prefs.setAutoMixDurationSeconds(7)
        val reopened = SettingsPreferences(store, RuntimeEnvironment.getApplication())
        assertThat(reopened.autoMixDurationSeconds.first()).isEqualTo(7)
        prefs.setAutoMixDurationSeconds(40)
        assertThat(reopened.autoMixDurationSeconds.first()).isEqualTo(12)
        prefs.setAutoMixDurationSeconds(null)
        assertThat(reopened.autoMixDurationSeconds.first()).isNull()
    }

    @Test
    fun inlinePlayerLyricsSetting_persistsAndUpdatesViaViewModel() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("settings_inline_lyrics_test.preferences_pb")
        }
        val prefs = SettingsPreferences(dataStore, RuntimeEnvironment.getApplication())
        assertThat(prefs.settings.first().inlinePlayerLyricsEnabled).isTrue()

        prefs.setInlinePlayerLyricsEnabled(false)
        assertThat(prefs.settings.first().inlinePlayerLyricsEnabled).isFalse()

        prefs.setInlinePlayerLyricsEnabled(true)
        assertThat(prefs.settings.first().inlinePlayerLyricsEnabled).isTrue()

        val settingsMock = mockk<SettingsPreferences>(relaxed = true)
        val vm = createViewModel(settingsPreferences = settingsMock)
        try {
            vm.setInlinePlayerLyricsEnabled(true)
            coVerify { settingsMock.setInlinePlayerLyricsEnabled(true) }
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun canvasStyleSetting_defaultsToSpotifyAndSwitchesCleanly() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("settings_canvas_style_test.preferences_pb")
        }
        val prefs = SettingsPreferences(dataStore, RuntimeEnvironment.getApplication())
        assertThat(prefs.settings.first().canvasStyle).isEqualTo(com.neonsong.app.data.local.CanvasStyle.SPOTIFY)

        prefs.setCanvasStyle(com.neonsong.app.data.local.CanvasStyle.APPLE_MUSIC)
        assertThat(prefs.settings.first().canvasStyle).isEqualTo(com.neonsong.app.data.local.CanvasStyle.APPLE_MUSIC)

        val settingsMock = mockk<SettingsPreferences>(relaxed = true)
        val vm = createViewModel(settingsPreferences = settingsMock)
        try {
            vm.setCanvasStyle(com.neonsong.app.data.local.CanvasStyle.SPOTIFY)
            coVerify { settingsMock.setCanvasStyle(com.neonsong.app.data.local.CanvasStyle.SPOTIFY) }
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun autoHidePlayerControlsSetting_defaultsOnPersistsAndIsSearchable() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("settings_auto_hide_controls_test.preferences_pb")
        }
        val prefs = SettingsPreferences(dataStore, RuntimeEnvironment.getApplication())
        assertThat(prefs.settings.first().autoHidePlayerControlsEnabled).isTrue()

        prefs.setAutoHidePlayerControlsEnabled(false)
        assertThat(prefs.settings.first().autoHidePlayerControlsEnabled).isFalse()

        prefs.setAutoHidePlayerControlsEnabled(true)
        assertThat(prefs.settings.first().autoHidePlayerControlsEnabled).isTrue()

        val settingsMock = mockk<SettingsPreferences>(relaxed = true)
        val vm = createViewModel(settingsPreferences = settingsMock)
        try {
            vm.setAutoHidePlayerControlsEnabled(false)
            coVerify { settingsMock.setAutoHidePlayerControlsEnabled(false) }
        } finally {
            vm.viewModelScope.cancel()
        }

        assertThat(
            SettingsSearchIndex.allEntries.any { it.id == "appearance.auto_hide_player_controls" },
        ).isTrue()
    }

    @Test
    fun neonGatewayAndReactiveLyricsBounce_defaultOnPersistAndAreSearchable() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("settings_gateway_and_bounce_test.preferences_pb")
        }
        val prefs = SettingsPreferences(dataStore, RuntimeEnvironment.getApplication())
        val initial = prefs.settings.first()
        assertThat(initial.neonGatewayEnabled).isTrue()
        assertThat(initial.neonGatewayQuality).isEqualTo(320)
        assertThat(initial.reactiveLyricsBounceEnabled).isTrue()

        prefs.setNeonGatewayEnabled(false)
        prefs.setNeonGatewayQuality(160)
        prefs.setReactiveLyricsBounceEnabled(false)

        val updated = prefs.settings.first()
        assertThat(updated.neonGatewayEnabled).isFalse()
        assertThat(updated.neonGatewayQuality).isEqualTo(160)
        assertThat(updated.reactiveLyricsBounceEnabled).isFalse()

        prefs.setReactiveLyricsBounceEnabled(true)
        assertThat(prefs.settings.first().reactiveLyricsBounceEnabled).isTrue()

        assertThat(
            SettingsSearchIndex.allEntries.any { it.id == "audio.neon_gateway" },
        ).isTrue()
        assertThat(
            SettingsSearchIndex.allEntries.any { it.id == "appearance.reactive_lyrics_bounce" },
        ).isTrue()
    }

    @Test
    fun lyricsUiVersion_preservesExistingIdsAndPersistsEveryDesign() = runTest {
        val versions = com.neonsong.app.data.local.LyricsUiVersion.entries
        assertThat(versions.map { it.id }).containsExactly(
            "modern",
            "aurora_pill",
            "editorial_stage",
            "classic",
            "focus_glass",
        ).inOrder()
        versions.forEach { version ->
            assertThat(version.title.isNotBlank()).isTrue()
            assertThat(version.subtitle.isNotBlank()).isTrue()
            assertThat(com.neonsong.app.data.local.LyricsUiVersion.fromId(version.id)).isEqualTo(version)
        }
        assertThat(com.neonsong.app.data.local.LyricsUiVersion.fromId(null))
            .isEqualTo(com.neonsong.app.data.local.LyricsUiVersion.MODERN)
        assertThat(com.neonsong.app.data.local.LyricsUiVersion.fromId("unknown_style"))
            .isEqualTo(com.neonsong.app.data.local.LyricsUiVersion.MODERN)

        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("settings_lyrics_ui_version_test.preferences_pb")
        }
        val prefs = SettingsPreferences(dataStore, RuntimeEnvironment.getApplication())
        assertThat(prefs.settings.first().lyricsUiVersion)
            .isEqualTo(com.neonsong.app.data.local.LyricsUiVersion.MODERN)

        versions.forEach { version ->
            prefs.setLyricsUiVersion(version)
            assertThat(prefs.settings.first().lyricsUiVersion).isEqualTo(version)
        }

        val settingsMock = mockk<SettingsPreferences>(relaxed = true)
        val vm = createViewModel(settingsPreferences = settingsMock)
        try {
            vm.setLyricsUiVersion(com.neonsong.app.data.local.LyricsUiVersion.AURORA_PILL)
            coVerify { settingsMock.setLyricsUiVersion(com.neonsong.app.data.local.LyricsUiVersion.AURORA_PILL) }
            vm.setLyricsTextStyle(com.neonsong.app.data.local.LyricsTextStyle.EDITORIAL_SERIF)
            coVerify { settingsMock.setLyricsTextStyle(com.neonsong.app.data.local.LyricsTextStyle.EDITORIAL_SERIF) }
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun lyricsTextStyle_resolvesDistinctFontsForEveryDesignAndOverridesAcrossOgAndModern() = runTest {
        val textStyles = com.neonsong.app.data.local.LyricsTextStyle.entries
        assertThat(textStyles.map { it.id }).containsExactly(
            "match_design",
            "apple_sans",
            "aurora_rounded",
            "editorial_serif",
            "mono_studio",
            "slanted_script",
        ).inOrder()
        textStyles.forEach { style ->
            assertThat(style.title.isNotBlank()).isTrue()
            assertThat(style.subtitle.isNotBlank()).isTrue()
            assertThat(com.neonsong.app.data.local.LyricsTextStyle.fromId(style.id)).isEqualTo(style)
        }
        assertThat(com.neonsong.app.data.local.LyricsTextStyle.fromId(null))
            .isEqualTo(com.neonsong.app.data.local.LyricsTextStyle.MATCH_DESIGN)

        // When auto-matching by design, every LyricsUiVersion gets a distinct font profile
        val byDesign = com.neonsong.app.data.local.LyricsUiVersion.entries.map { version ->
            com.neonsong.app.features.lyrics.resolveLyricsTypography(
                design = version,
                textStyle = com.neonsong.app.data.local.LyricsTextStyle.MATCH_DESIGN,
            )
        }
        assertThat(byDesign.map { it.fontFamily }.distinct()).hasSize(com.neonsong.app.data.local.LyricsUiVersion.entries.size)

        // Explicit text style overrides apply uniformly to BOTH Modern AND Classic (OG) lyrics
        val serifModern = com.neonsong.app.features.lyrics.resolveLyricsTypography(
            design = com.neonsong.app.data.local.LyricsUiVersion.MODERN,
            textStyle = com.neonsong.app.data.local.LyricsTextStyle.EDITORIAL_SERIF,
        )
        val serifClassic = com.neonsong.app.features.lyrics.resolveLyricsTypography(
            design = com.neonsong.app.data.local.LyricsUiVersion.CLASSIC,
            textStyle = com.neonsong.app.data.local.LyricsTextStyle.EDITORIAL_SERIF,
        )
        assertThat(serifModern.fontFamily).isEqualTo(androidx.compose.ui.text.font.FontFamily.Serif)
        assertThat(serifClassic.fontFamily).isEqualTo(androidx.compose.ui.text.font.FontFamily.Serif)

        val monoClassic = com.neonsong.app.features.lyrics.resolveLyricsTypography(
            design = com.neonsong.app.data.local.LyricsUiVersion.CLASSIC,
            textStyle = com.neonsong.app.data.local.LyricsTextStyle.MONO_STUDIO,
        )
        assertThat(monoClassic.fontFamily).isEqualTo(androidx.compose.ui.text.font.FontFamily.Monospace)

        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("settings_lyrics_text_style_test.preferences_pb")
        }
        val prefs = SettingsPreferences(dataStore, RuntimeEnvironment.getApplication())
        assertThat(prefs.settings.first().lyricsTextStyle)
            .isEqualTo(com.neonsong.app.data.local.LyricsTextStyle.MATCH_DESIGN)
        prefs.setLyricsTextStyle(com.neonsong.app.data.local.LyricsTextStyle.MONO_STUDIO)
        assertThat(prefs.settings.first().lyricsTextStyle)
            .isEqualTo(com.neonsong.app.data.local.LyricsTextStyle.MONO_STUDIO)
    }

    @Test
    fun discordSettings_areSearchableAndReconnectInvokesManager() = runTest {
        assertThat(
            SettingsSearchIndex.allEntries.any { it.id == "services.discord" && it.parentTab == SettingsTab.DISCORD },
        ).isTrue()
        assertThat(
            SettingsSearchIndex.allEntries.any { it.id == "services.discord_status" && it.parentTab == SettingsTab.DISCORD },
        ).isTrue()

        val manager = mockk<com.neonsong.app.presence.DiscordPresenceManager>(relaxed = true).apply {
            every { status } returns MutableStateFlow(com.neonsong.app.presence.DiscordConnectionStatus())
        }
        val prefs = mockk<DiscordPresencePreferences>(relaxed = true).apply {
            every { enabled } returns MutableStateFlow(true)
        }
        val themeRepo = mockk<ThemeRepository>(relaxed = true).apply {
            every { uiState } returns MutableStateFlow(mockk<ThemeUiState>(relaxed = true))
        }
        val settingsPrefs = mockk<SettingsPreferences>(relaxed = true).apply {
            every { settings } returns MutableStateFlow(MiscSettings())
        }
        val player = mockk<MusicPlayer>(relaxed = true).apply {
            every { state } returns MutableStateFlow(MusicPlayerState())
            every { progressState } returns MutableStateFlow(
                com.neonsong.app.playback.PlaybackProgressState(),
            )
        }
        val vm = SettingsViewModel(
            authRepository = mockk<AuthRepository>(relaxed = true).apply { every { authState } returns MutableStateFlow(AuthState.SignedOut) },
            authCallback = mockk<LastFmAuthCallbackCoordinator>(relaxed = true).apply { every { pendingToken } returns MutableStateFlow(null) },
            homeRepository = mockk<HomeRepository>(relaxed = true),
            sessionPreferences = mockk<SessionPreferences>(relaxed = true).apply { every { session } returns MutableStateFlow(SessionData()) },
            themeRepository = themeRepo,
            settingsPreferences = settingsPrefs,
            otherAppEffects = com.neonsong.app.playback.OtherAppEffectsMonitor(),
            audioEngine = mockk<dagger.Lazy<NativeAudioEngine>>(relaxed = true),
            generateRepository = mockk<GenerateRepository>(relaxed = true).apply { every { observeRecommendationExclusions() } returns MutableStateFlow(emptyList()) },
            discoverRepository = mockk<DiscoverRepository>(relaxed = true),
            backupRepository = mockk<BackupRepository>(relaxed = true),
            playlistRepository = mockk<PlaylistRepository>(relaxed = true).apply { every { playlists } returns MutableStateFlow(emptyList()) },
            musicPlayer = player,
            downloadManager = mockk<TrackDownloadManager>(relaxed = true),
            fileExportHelper = mockk<FileExportHelper>(relaxed = true),
            scrobblerPreferences = mockk<ScrobblerPreferences>(relaxed = true).apply { every { settings } returns MutableStateFlow(ScrobblerSettings()) },
            discordPresencePreferences = prefs,
            discordPresenceManager = manager,
            equalizerPreferences = mockk<EqualizerPreferences>(relaxed = true).apply { every { settings } returns MutableStateFlow(EqualizerSettings()) },
            loudnessPrefs = mockk<LoudnessPrefs>(relaxed = true).apply { every { settings } returns MutableStateFlow(LoudnessSettings()) },
            ytAuthManager = mockk<YtMusicAuthManager>(relaxed = true).apply { every { connection } returns MutableStateFlow(YtConnection.DISCONNECTED) },
            ytMusicSyncManager = mockk<YtMusicSyncManager>(relaxed = true).apply { every { state } returns MutableStateFlow(YtSyncState.Idle) },
            ytMusicPreferences = mockk<YtMusicPreferences>(relaxed = true).apply {
                every { syncEnabled } returns MutableStateFlow(false)
                every { historySyncEnabled } returns MutableStateFlow(true)
                every { lastSyncAt } returns MutableStateFlow(0L)
                every { syncedPlaylistIds } returns MutableStateFlow(null)
                every { hiddenLibraryPlaylistIds } returns MutableStateFlow(emptySet())
            },
            ytMusicLibraryManager = mockk<YtMusicLibraryManager>(relaxed = true).apply { every { accountPlaylists } returns MutableStateFlow(emptyList()) },
            downloadedTrackDao = mockk<DownloadedTrackDao>(relaxed = true).apply {
                every { count() } returns MutableStateFlow(0)
                every { totalBytes() } returns MutableStateFlow(0L)
            },
            appLocaleManager = mockk<AppLocaleManager>(relaxed = true),
            playlistImportManager = mockk<PlaylistImportManager>(relaxed = true),
            innerTube = mockk<InnerTubeMusicApi>(relaxed = true),
            appUpdateManager = mockk<AppUpdateManager>(relaxed = true).apply { every { updateInfo } returns MutableStateFlow(UpdateInfo()) },
            spotifyAuthManager = mockk<SpotifyAuthManager>(relaxed = true),
            spotifyLibraryManager = mockk<SpotifyLibraryManager>(relaxed = true),
            spotifyIsrcMatcher = mockk<SpotifyIsrcMatcher>(relaxed = true),
            neonAudioGatewayClient = mockk(relaxed = true),
            context = RuntimeEnvironment.getApplication(),
        )
        try {
            vm.reconnectDiscord()
            io.mockk.verify { manager.start() }
            io.mockk.verify { manager.reconnectNow() }
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}

