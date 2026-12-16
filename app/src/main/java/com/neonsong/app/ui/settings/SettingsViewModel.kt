package com.neonsong.app.ui.settings

import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.backup.BackupRepository
import com.neonsong.app.data.backup.RestoreResult
import com.neonsong.app.data.generate.GenerateRepository
import com.neonsong.app.data.local.AccentMode
import com.neonsong.app.data.local.ThemeMode
import com.neonsong.app.data.local.AppLanguage
import com.neonsong.app.data.local.EqualizerSettings
import com.neonsong.app.data.local.LyricsUiVersion
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.PlayerFaceStyle
import com.neonsong.app.data.local.ScrobblerPreferences
import com.neonsong.app.data.local.ScrobblerSettings
import com.neonsong.app.data.local.SessionData
import com.neonsong.app.data.local.SessionPreferences
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.download.TrackDownloadManager
import com.neonsong.app.data.playlist.PlaylistRepository
import com.neonsong.app.data.playlist.SavedPlaylist
import com.neonsong.app.data.repository.AuthRepository
import com.neonsong.app.data.repository.ThemeRepository
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.data.repository.ThemeUiState
import com.neonsong.app.playback.NativeAudioEngine
import com.neonsong.app.util.FileExportHelper
import com.neonsong.app.data.generate.youtubeVideoIdOrNull
import com.neonsong.app.data.spotify.SpotifyAuthManager
import com.neonsong.app.data.spotify.SpotifyAuthState
import com.neonsong.app.data.spotify.SpotifyLibraryManager
import com.neonsong.app.data.spotify.SpotifyIsrcMatcher
import com.neonsong.app.data.spotify.SpotifyBatchProgress
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class PendingRestoreKind { FULL_BACKUP, PLAYLIST_MIRROR }

private val SettingsSharing = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000)
private const val SETTINGS_TAG = "SettingsViewModel"
private val backupJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

/** Settings aggregates several independent stores. A broken legacy value or
 * one unreadable Room table must only disable that section, never crash the
 * entire destination. Flow.catch preserves cancellation and handles only
 * failures from the upstream source. */
private fun <T> Flow<T>.withSettingsFallback(source: String, fallback: T): Flow<T> =
    catch { error ->
        android.util.Log.e(SETTINGS_TAG, "$source unavailable; using safe defaults", error)
        emit(fallback)
    }

data class SettingsScreenState(
    val session: SessionData = SessionData(),
    val theme: ThemeUiState? = null,
    val misc: MiscSettings = MiscSettings(),
    val recommendationExclusionCount: Int = 0,
    val toastMessage: String? = null,
    val showColorWheel: Boolean = false,
    val showClearAllConfirm: Boolean = false,
    val showRestoreConfirm: Boolean = false,
    val pendingRestoreContent: String? = null,
    val pendingRestorePlaylistCount: Int? = null,
    val pendingRestoreKind: PendingRestoreKind? = null,
    val pendingRestoreUri: android.net.Uri? = null,
    val showSessionKeyDialog: Boolean = false,
    val sessionKeyError: String? = null,
    val sessionKeyLoading: Boolean = false,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val authCallback: com.neonsong.app.data.repository.LastFmAuthCallbackCoordinator,
    private val homeRepository: com.neonsong.app.data.repository.HomeRepository,
    private val sessionPreferences: SessionPreferences,
    private val themeRepository: ThemeRepository,
    private val settingsPreferences: SettingsPreferences,
    otherAppEffects: com.neonsong.app.playback.OtherAppEffectsMonitor,
    private val audioEngine: dagger.Lazy<NativeAudioEngine>,
    private val generateRepository: GenerateRepository,
    private val discoverRepository: com.neonsong.app.data.discover.DiscoverRepository,
    private val backupRepository: BackupRepository,
    private val playlistRepository: PlaylistRepository,
    private val musicPlayer: MusicPlayer,
    private val downloadManager: TrackDownloadManager,
    private val fileExportHelper: FileExportHelper,
    private val scrobblerPreferences: ScrobblerPreferences,
    private val discordPresencePreferences: com.neonsong.app.presence.DiscordPresencePreferences,
    private val discordPresenceManager: com.neonsong.app.presence.DiscordPresenceManager,
    private val equalizerPreferences: com.neonsong.app.data.local.EqualizerPreferences,
    private val loudnessPrefs: com.neonsong.app.playback.LoudnessPrefs,
    private val ytAuthManager: com.neonsong.app.data.ytmusic.YtMusicAuthManager,
    private val ytMusicSyncManager: com.neonsong.app.data.ytmusic.YtMusicSyncManager,
    private val ytMusicPreferences: com.neonsong.app.data.ytmusic.YtMusicPreferences,
    private val ytMusicLibraryManager: com.neonsong.app.data.ytmusic.YtMusicLibraryManager,
    private val downloadedTrackDao: com.neonsong.app.data.local.db.DownloadedTrackDao,
    private val appLocaleManager: com.neonsong.app.util.AppLocaleManager,
    val playlistImportManager: com.neonsong.app.data.playlist.PlaylistImportManager,
    val innerTube: com.neonsong.app.data.music.InnerTubeMusicApi,
    val appUpdateManager: com.neonsong.app.data.update.AppUpdateManager,
    private val spotifyAuthManager: SpotifyAuthManager,
    private val spotifyLibraryManager: SpotifyLibraryManager,
    private val spotifyIsrcMatcher: SpotifyIsrcMatcher,
    private val neonAudioGatewayClient: com.neonsong.app.data.gateway.NeonAudioGatewayClient,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) : ViewModel() {

    val spotifyAuthState: StateFlow<SpotifyAuthState> = spotifyAuthManager.authState
    val otherAppEffectsStatus = otherAppEffects.status
    val externalSoundHealth = otherAppEffects.health
    val spotifyClientId: StateFlow<String> = spotifyAuthManager.clientIdFlow
    val spotifyRedirectUri: StateFlow<String> = spotifyAuthManager.redirectUriFlow
    private val _spotifyPlaylists = MutableStateFlow<List<SavedPlaylist>>(emptyList())
    val spotifyPlaylists: StateFlow<List<SavedPlaylist>> = _spotifyPlaylists.asStateFlow()
    private val _spotifyLoading = MutableStateFlow(false)
    val spotifyLoading: StateFlow<Boolean> = _spotifyLoading.asStateFlow()
    private val _spotifyError = MutableStateFlow<String?>(null)
    val spotifyError: StateFlow<String?> = _spotifyError.asStateFlow()
    private val _spotifyImportProgress = MutableStateFlow<SpotifyBatchProgress?>(null)
    val spotifyImportProgress: StateFlow<SpotifyBatchProgress?> = _spotifyImportProgress.asStateFlow()

    val authState: StateFlow<com.neonsong.app.data.model.AuthState> = authRepository.authState
    val updateInfo = appUpdateManager.updateInfo

    fun checkForUpdates() = appUpdateManager.checkForUpdate(isSilent = false)
    fun openUpdate(context: android.content.Context) = appUpdateManager.openUpdate(context)
    fun downloadAndInstallUpdate(context: android.content.Context) = appUpdateManager.downloadAndInstall(context)
    fun setCustomUpdateUrl(url: String) = appUpdateManager.setCustomUpdateUrl(url)
    fun getCustomUpdateUrl(): String = appUpdateManager.getCustomUpdateUrl()

    /** YouTube Music account connection + playlist-sync state (§ YouTube Music). */
    val ytConnection: StateFlow<com.neonsong.app.data.ytmusic.YtConnection> = ytAuthManager.connection
    val ytSyncState: StateFlow<com.neonsong.app.data.ytmusic.YtSyncState> = ytMusicSyncManager.state
    val ytSyncEnabled: StateFlow<Boolean> = ytMusicPreferences.syncEnabled
        .withSettingsFallback("YouTube sync preference", false)
        .stateIn(viewModelScope, SettingsSharing, false)
    /** History sync defaults ON (see YtMusicPreferences.historySyncEnabled). */
    val ytHistorySyncEnabled: StateFlow<Boolean> = ytMusicPreferences.historySyncEnabled
        .withSettingsFallback("YouTube history sync preference", true)
        .stateIn(viewModelScope, SettingsSharing, true)
    val ytLastSyncAt: StateFlow<Long> = ytMusicPreferences.lastSyncAt
        .withSettingsFallback("YouTube sync timestamp", 0L)
        .stateIn(viewModelScope, SettingsSharing, 0L)
    val syncedPlaylistIds: StateFlow<Set<Long>?> = ytMusicPreferences.syncedPlaylistIds
        .withSettingsFallback("YouTube playlist selection", null)
        .stateIn(viewModelScope, SettingsSharing, null)
    /**
     * Discord Rich Presence switch. Defaults ON (see
     * [com.neonsong.app.presence.DiscordPresencePreferences.enabled]).
     *
     * No nudge to the publisher is needed: DiscordPresenceManager observes this
     * very preference, so writing it evaluates presence against the current
     * playback state immediately — the card is hidden or shown now, not at the
     * next track change.
     */
    val discordPresenceEnabled: StateFlow<Boolean> = discordPresencePreferences.enabled
        .withSettingsFallback("Discord presence preference", true)
        .stateIn(viewModelScope, SettingsSharing, true)
    val discordConnectionStatus: StateFlow<com.neonsong.app.presence.DiscordConnectionStatus> =
        discordPresenceManager.status
    val currentPlaybackState: StateFlow<com.neonsong.app.playback.MusicPlayerState> = musicPlayer.state
    val playbackProgressState: StateFlow<com.neonsong.app.playback.PlaybackProgressState> =
        musicPlayer.progressState

    fun setDiscordPresenceEnabled(enabled: Boolean) {
        launchSettingsAction("update Discord presence") {
            discordPresencePreferences.setEnabled(enabled)
        }
    }

    fun reconnectDiscord() {
        discordPresenceManager.start()
        discordPresenceManager.reconnectNow()
        showToast("Checking Discord Rich Presence…")
    }

    fun openDiscordApp(targetContext: android.content.Context) {
        val intent = com.neonsong.app.presence.DiscordIpcTransport.findLaunchIntent(targetContext)
        if (intent != null) {
            runCatching { targetContext.startActivity(intent) }
                .onFailure { showToast("Unable to open Discord") }
        } else {
            showToast("Discord app is not installed")
        }
    }
    val ytAccountPlaylists = ytMusicLibraryManager.accountPlaylists
    val hiddenYtLibraryPlaylistIds: StateFlow<Set<String>> = ytMusicPreferences.hiddenLibraryPlaylistIds
        .withSettingsFallback("YouTube library visibility", emptySet())
        .stateIn(viewModelScope, SettingsSharing, emptySet())
    private val _ytChannels = MutableStateFlow<List<com.neonsong.app.data.music.YtChannelOption>>(emptyList())
    val ytChannels: StateFlow<List<com.neonsong.app.data.music.YtChannelOption>> = _ytChannels.asStateFlow()
    private val _ytChannelsLoading = MutableStateFlow(false)
    val ytChannelsLoading: StateFlow<Boolean> = _ytChannelsLoading.asStateFlow()
    val allPlaylists: StateFlow<List<com.neonsong.app.data.playlist.SavedPlaylist>> = playlistRepository.playlists
        .map { playlists -> playlists }
        .withSettingsFallback("playlists", emptyList())
        .stateIn(viewModelScope, SettingsSharing, emptyList())

    private val _avatarUrl = MutableStateFlow<String?>(null)
    val avatarUrl: StateFlow<String?> = _avatarUrl.asStateFlow()

    val session: StateFlow<SessionData> = kotlinx.coroutines.flow.combine(
        sessionPreferences.session,
        authRepository.authState,
    ) { sess, auth ->
        if (sess.username.isNotBlank()) {
            sess
        } else if (auth is com.neonsong.app.data.model.AuthState.SignedIn && auth.username.isNotBlank()) {
            sess.copy(username = auth.username)
        } else {
            sess
        }
    }
        .withSettingsFallback("session", SessionData())
        .stateIn(viewModelScope, SettingsSharing, SessionData())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<MatchResult>>(emptyList())
    val searchResults: StateFlow<List<MatchResult>> = _searchResults.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            session
                .map { it.username }
                .distinctUntilChanged()
                .collect { username ->
                    if (username.isNotBlank()) {
                        homeRepository.fetchStats(username).onSuccess { stats ->
                            _avatarUrl.value = stats.avatarUrl
                        }
                    } else {
                        _avatarUrl.value = null
                    }
                }
        }

        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            _searchQuery
                .debounce(150)
                .collectLatest { query ->
                    if (query.isBlank()) {
                        _searchResults.value = emptyList()
                    } else {
                        val results = withContext(Dispatchers.Default) {
                            FuzzyMatcher.search(query, SettingsSearchIndex.allEntries)
                        }
                        _searchResults.value = results
                    }
                }
        }
    }

    val theme: StateFlow<ThemeUiState> = themeRepository.uiState

    val misc: StateFlow<MiscSettings> = settingsPreferences.settings
        .withSettingsFallback("misc preferences", MiscSettings())
        .stateIn(viewModelScope, SettingsSharing, MiscSettings())

    val scrobbler: StateFlow<ScrobblerSettings> = scrobblerPreferences.settings
        .withSettingsFallback("scrobbler preferences", ScrobblerSettings())
        .stateIn(viewModelScope, SettingsSharing, ScrobblerSettings())

    /** Experimental 16-band equalizer state (Settings → Experimental). */
    val equalizer: StateFlow<EqualizerSettings> = equalizerPreferences.settings
        .withSettingsFallback("equalizer preferences", EqualizerSettings())
        .stateIn(viewModelScope, SettingsSharing, EqualizerSettings())
    private val _liveEqGains = MutableStateFlow(EqualizerSettings().gainsDb)
    /** Real-time 16-band EQ gains updated continuously during slider drag & preset taps. */
    val liveEqGains: StateFlow<List<Float>> = _liveEqGains.asStateFlow()
    private var immediateEqGains = EqualizerSettings().gainsDb.toFloatArray()
    private var immediateEqEnabled = false

    val downloadCount: StateFlow<Int> = downloadedTrackDao.count()
        .withSettingsFallback("download count", 0)
        .stateIn(viewModelScope, SettingsSharing, 0)

    val downloadTotalBytes: StateFlow<Long?> = downloadedTrackDao.totalBytes()
        .withSettingsFallback("download size", 0L)
        .stateIn(viewModelScope, SettingsSharing, 0L)

    private val _uiState = MutableStateFlow(SettingsScreenState())
    val uiState: StateFlow<SettingsScreenState> = _uiState.asStateFlow()

    /** Prevent DataStore/Room/runtime write failures from escaping as an
     * uncaught root coroutine and terminating the app. */
    private fun launchSettingsAction(action: String, block: suspend () -> Unit) =
        viewModelScope.launch {
            try {
                block()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                android.util.Log.e(SETTINGS_TAG, "Failed to $action", error)
                _uiState.update { state ->
                    state.copy(toastMessage = "Couldn't $action. Please try again.")
                }
            } catch (error: LinkageError) {
                // Missing/altered framework or JNI symbols on a custom ROM
                // disable only this action, never the Settings destination.
                android.util.Log.e(SETTINGS_TAG, "Unsupported platform action: $action", error)
                _uiState.update { state ->
                    state.copy(toastMessage = "This action isn't supported on this device.")
                }
            }
        }

    private val eqPreviews = Channel<Pair<Boolean, FloatArray>>(Channel.CONFLATED)

    init {
        viewModelScope.launch {
            for ((enabled, gains) in eqPreviews) {
                try {
                    withContext(Dispatchers.Default) {
                        musicPlayer.syncEqualizerPreview(enabled, gains)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    android.util.Log.e(SETTINGS_TAG, "Equalizer preview failed", error)
                    _uiState.update { it.copy(toastMessage = "Couldn't apply equalizer settings.") }
                } catch (error: LinkageError) {
                    android.util.Log.e(SETTINGS_TAG, "Equalizer unavailable", error)
                    _uiState.update { it.copy(toastMessage = "Equalizer isn't available on this device.") }
                }
            }
        }
        viewModelScope.launch {
            equalizer.collect {
                immediateEqEnabled = it.enabled
                immediateEqGains = it.gainsDb.toFloatArray()
                _liveEqGains.value = it.gainsDb
            }
        }
        viewModelScope.launch {
            generateRepository.observeRecommendationExclusions()
                .withSettingsFallback("recommendation exclusions", emptyList())
                .collect { exclusions ->
                    _uiState.update { it.copy(recommendationExclusionCount = exclusions.size) }
                }
        }
    }

    fun refreshRecommendationExclusionCount() {
        launchSettingsAction("refresh exclusions") {
            val count = generateRepository.recommendationExclusionCount()
            _uiState.update { it.copy(recommendationExclusionCount = count) }
        }
    }

    // ── Integrations / Scrobbling: Last.fm is optional and lives here, not
    //    in onboarding. Bring-your-own-key with no shared key: everyone
    //    pastes their own API key/secret (created at last.fm/api/account/
    //    create) before connecting. Connect/disconnect anytime; stats +
    //    scrobbling degrade to local-first when disconnected. ──

    /** True when a Last.fm username is persisted (scrobbles sync globally). */
    val isLastFmConnected: StateFlow<Boolean> = session
        .map { it.username.isNotBlank() }
        .stateIn(viewModelScope, SettingsSharing, false)

    /**
     * True when the user pasted their own API key + secret. There is no
     * shared key: web auth and every Last.fm call require this.
     */
    val hasApiKey: StateFlow<Boolean> = session
        .map { it.apiKey.isNotBlank() && it.apiSecret.isNotBlank() }
        .stateIn(viewModelScope, SettingsSharing, false)

    fun saveApiCredentials(apiKey: String, apiSecret: String) {
        val key = apiKey.trim()
        val secret = apiSecret.trim()
        if (key.length < 16 || secret.length < 16) {
            _uiState.update { it.copy(toastMessage = "That key/secret looks too short — check both fields") }
            return
        }
        launchSettingsAction("save API credentials") {
            authRepository.saveApiCredentials(key, secret)
            _uiState.update { it.copy(toastMessage = "API key saved — now connect Last.fm") }
        }
    }

    /** Forgets the saved key (e.g. it was revoked). Reconnecting needs a key again. */
    fun clearApiKey() {
        launchSettingsAction("remove the API key") {
            sessionPreferences.setApiCredentials("", "")
            _uiState.update { it.copy(toastMessage = "API key removed") }
        }
    }

    /** Pending Last.fm web-auth URL for Settings to open in Custom Tabs. Null when idle. */
    private val _lastFmAuthUrl = MutableStateFlow<String?>(null)
    val lastFmAuthUrl: StateFlow<String?> = _lastFmAuthUrl.asStateFlow()

    private val _lastFmConnecting = MutableStateFlow(false)
    val lastFmConnecting: StateFlow<Boolean> = _lastFmConnecting.asStateFlow()

    init {
        // Complete Settings-initiated Last.fm web auth from the app callback.
        // AuthViewModel observes the same singleton for the (legacy) login
        // path; both funnel through AuthRepository.completeWebAuth.
        viewModelScope.launch {
            authCallback.pendingToken.collect { token ->
                token ?: return@collect
                if (_lastFmAuthUrl.value == null && !_lastFmConnecting.value) return@collect
                if (!authCallback.consume(token)) return@collect
                _lastFmConnecting.value = true
                try {
                    val result = authRepository.completeWebAuth(token)
                    if (result.isFailure) {
                        _uiState.update {
                            it.copy(toastMessage = result.exceptionOrNull()?.message ?: "Could not connect Last.fm")
                        }
                    } else {
                        runCatching { sessionPreferences.exitGuestMode() }
                        _uiState.update { it.copy(toastMessage = "Last.fm connected") }
                    }
                } finally {
                    _lastFmConnecting.value = false
                    _lastFmAuthUrl.value = null
                }
            }
        }
    }

    /** Starts Last.fm web auth; the URL flows to Settings via [lastFmAuthUrl]. */
    fun beginLastFmConnect() {
        val url = authRepository.authUrl()
        if (url == null) {
            _uiState.update { it.copy(toastMessage = "Paste your API key below first — then connect") }
            return
        }
        _lastFmAuthUrl.value = url
    }

    fun cancelLastFmConnect() {
        authCallback.cancel()
        _lastFmAuthUrl.value = null
        _lastFmConnecting.value = false
    }

    fun onReturnedFromBrowser() {
        authCallback.pendingToken.value?.let { token ->
            // Collected by the init observer above; this is a resume fallback.
        }
    }

    fun disconnectLastFm() {
        authCallback.cancel()
        launchSettingsAction("disconnect Last.fm") {
            authRepository.signOut()
            _lastFmAuthUrl.value = null
            _uiState.update { it.copy(toastMessage = "Last.fm disconnected — using local stats") }
        }
    }

    fun logOut(onComplete: () -> Unit) {
        launchSettingsAction("log out") {
            sessionPreferences.logOutApiCredentials()
            onComplete()
        }
    }

    fun clearSession(onComplete: () -> Unit) {
        launchSettingsAction("clear the session") {
            sessionPreferences.clearAll()
            onComplete()
        }
    }

    // ── Appearance (§8.2 / §8.3 / §8.4) ──

    fun setThemeMode(mode: ThemeMode) = launchSettingsAction("update theme mode") { themeRepository.setThemeMode(mode) }
    fun setPageBackgroundStyle(style: com.neonsong.app.data.local.PageBackgroundStyle) =
        launchSettingsAction("update page background") { themeRepository.setPageBackgroundStyle(style) }
    fun setFullDarkAmoled(enabled: Boolean) = launchSettingsAction("update Full Dark AMOLED") { themeRepository.setFullDarkAmoled(enabled) }
    fun setAmoled(enabled: Boolean) = launchSettingsAction("update AMOLED mode") { themeRepository.setAmoled(enabled) }
    fun setLiquidGlass(enabled: Boolean) = launchSettingsAction("update Liquid Glass") { themeRepository.setLiquidGlass(enabled) }
    fun setCornerScale(scale: Float) = launchSettingsAction("update corner radius scale") { themeRepository.setCornerScale(scale) }
    fun setAppIcon(@androidx.annotation.DrawableRes resId: Int) {
        com.neonsong.app.ui.common.NeonBrand.applyKey(com.neonsong.app.ui.common.NeonBrand.keyForRes(resId))
        launchSettingsAction("update app icon") {
            settingsPreferences.setAppIconKey(com.neonsong.app.ui.common.NeonBrand.keyForRes(resId))
        }
    }
    fun setAppLogoPhoto(crop: android.graphics.Bitmap) = launchSettingsAction("save your logo") {
        withContext(Dispatchers.IO) {
            val photos = com.neonsong.app.data.local.LogoPhotos(context)
            val key = photos.save(crop)
            try {
                settingsPreferences.setAppIconKey(key)
            } catch (error: java.io.IOException) {
                photos.remove(key)
                throw error
            }
        }
    }
    fun setAccentMode(mode: AccentMode) = launchSettingsAction("update accent mode") { themeRepository.setMode(mode) }
    fun setManualAccent(color: Color) = launchSettingsAction("update accent color") { themeRepository.setManualAccent(color) }
    fun openColorWheel() = _uiState.update { it.copy(showColorWheel = true) }
    fun dismissColorWheel() = _uiState.update { it.copy(showColorWheel = false) }
    fun applyCustomColor(color: Color) {
        setManualAccent(color)
        dismissColorWheel()
    }

    fun setDynamicNowPlaying(enabled: Boolean) = launchSettingsAction("update dynamic theme") { themeRepository.setDynamicNowPlaying(enabled) }
    fun setSettingsPhoto(uri: android.net.Uri?) = launchSettingsAction("update settings photo") {
        if (uri == null) {
            settingsPreferences.setSettingsPhotoUri(null)
            return@launchSettingsAction
        }
        val destFile = java.io.File(context.filesDir, "custom_profile_dp.jpg")
        withContext(Dispatchers.IO) {
            if (uri.scheme == "file" && uri.path == destFile.absolutePath) {
                // Already saved into destFile directly by DP cropper
            } else {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
        settingsPreferences.setSettingsPhotoUri("${destFile.absolutePath}?t=${System.currentTimeMillis()}")
        _uiState.update { it.copy(toastMessage = "Profile picture updated") }
    }
    fun setUseCustomFont(enabled: Boolean) = launchSettingsAction("update the app font") { settingsPreferences.setUseCustomFont(enabled) }
    fun setPreferLosslessStreaming(enabled: Boolean) = launchSettingsAction("update streaming preference") { settingsPreferences.setPreferLosslessStreaming(enabled) }
    fun setLosslessQuality(quality: Int) = launchSettingsAction("update streaming quality") { settingsPreferences.setLosslessQuality(quality) }
    fun setCellularStreamingQuality(quality: Int) = launchSettingsAction("update cellular streaming quality") { settingsPreferences.setCellularStreamingQuality(quality) }
    fun setWifiStreamingQuality(quality: Int) = launchSettingsAction("update wifi streaming quality") { settingsPreferences.setWifiStreamingQuality(quality) }
    fun setDownloadQuality(quality: Int) = launchSettingsAction("update download quality") { settingsPreferences.setDownloadQuality(quality) }
    fun setDolbyAtmosMode(mode: String) = launchSettingsAction("update dolby atmos mode") { settingsPreferences.setDolbyAtmosMode(mode) }
    fun setStudioMasterClarity(enabled: Boolean) {
        // Apply immediately across primary & standby engines; DataStore persists for future instances.
        launchSettingsAction("update Studio Master Clarity") {
            withContext(NonCancellable) {
                withContext(Dispatchers.Default) { musicPlayer.syncStudioMasterClarity(enabled) }
                settingsPreferences.setStudioMasterClarity(enabled)
                if (enabled) {
                    // Enabling DSP clarity disables Bit-Perfect mode
                    settingsPreferences.setBitPerfectEnabled(false)
                    withContext(Dispatchers.Default) { musicPlayer.syncBitPerfectMode(false) }
                    com.neonsong.app.playback.usb.UsbExclusivePrefs.setEnabled(context, false)
                }
            }
        }
    }
    fun setBitPerfectEnabled(enabled: Boolean) {
        launchSettingsAction("update Bit-Perfect mode") {
            withContext(NonCancellable) {
                withContext(Dispatchers.Default) { musicPlayer.syncBitPerfectMode(enabled) }
                settingsPreferences.setBitPerfectEnabled(enabled)
                com.neonsong.app.playback.usb.UsbExclusivePrefs.setEnabled(context, enabled)
                if (enabled) {
                    // When Bit-Perfect is turned on, automatically turn off Studio Master Clarity
                    settingsPreferences.setStudioMasterClarity(false)
                    withContext(Dispatchers.Default) { musicPlayer.syncStudioMasterClarity(false) }
                }
            }
        }
    }

    /** System audio-effects mode (Settings -> Experimental, default OFF):
     *  flattens in-app DSP on mixer routes and publishes the audio session
     *  for external equalizer / OEM Dolby processing. Bypass routes suspend
     *  it automatically in the player; no native call needed here. */
    fun setSystemEffectsMode(enabled: Boolean) = launchSettingsAction("update system effects mode") {
        settingsPreferences.setSystemEffectsMode(enabled)
    }

    fun setOtherAppEffects(enabled: Boolean) = launchSettingsAction("update effects for other apps") {
        settingsPreferences.setOtherAppEffects(enabled)
    }

    fun setSharedOutputFallback(enabled: Boolean) = launchSettingsAction("update shared output fallback") {
        settingsPreferences.setSharedOutputFallback(enabled)
    }

    fun setExternalEffect(effect: com.neonsong.app.data.local.ExternalEffect, enabled: Boolean) =
        launchSettingsAction("update external effect") { settingsPreferences.setExternalEffect(effect, enabled) }

    fun resetExternalEffects() = launchSettingsAction("reset external effects") {
        settingsPreferences.resetExternalEffects()
    }

    /** Synced Music Video (Settings -> Experimental, default OFF). */
    fun setMusicVideoEnabled(enabled: Boolean) = launchSettingsAction("update music video setting") {
        settingsPreferences.setMusicVideoEnabled(enabled)
    }

    /** Isolated General YouTube Watch section & Watch Player (Settings -> Experimental, default OFF). */
    fun setShareLegacyPlayback(enabled: Boolean) = launchSettingsAction("update playback sharing") {
        settingsPreferences.setShareLegacyPlayback(enabled)
    }
    fun setGeneralYouTubeVideosEnabled(enabled: Boolean) = launchSettingsAction("update general YouTube Watch setting") {
        settingsPreferences.setGeneralYouTubeVideosEnabled(enabled)
    }

    fun setButtonNowPlayingEnabled(enabled: Boolean) = launchSettingsAction("update button now playing setting") {
        settingsPreferences.setButtonNowPlayingEnabled(enabled)
    }

    // ── USB exclusive output (direct DAC, default OFF) ──

    val usbExclusiveEnabled: StateFlow<Boolean> =
        com.neonsong.app.playback.usb.UsbExclusivePrefs.enabledFlow(context)
            .withSettingsFallback("USB exclusive output", false)
            .stateIn(viewModelScope, SettingsSharing, false)

    fun setUsbExclusiveEnabled(enabled: Boolean) = launchSettingsAction("update USB exclusive output") {
        if (enabled && android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            _uiState.update { it.copy(toastMessage = "USB exclusive needs Android 10 or newer") }
            return@launchSettingsAction
        }
        withContext(NonCancellable) {
            if (enabled) {
                // Persist Bit-Perfect before USB Exclusive so MusicPlayer's settings collector
                // never sees (!bitPerfectEnabled) and clears USB Exclusive back to false.
                withContext(Dispatchers.Default) { musicPlayer.syncBitPerfectMode(true) }
                settingsPreferences.setBitPerfectEnabled(true)
                settingsPreferences.setStudioMasterClarity(false)
                withContext(Dispatchers.Default) { musicPlayer.syncStudioMasterClarity(false) }
            }
            com.neonsong.app.playback.usb.UsbExclusivePrefs.setEnabled(context, enabled)
        }
        if (enabled) {
            _uiState.update { it.copy(toastMessage = "USB exclusive on — Bit-Perfect will use usbdevfs when a DAC is granted") }
        }
    }

    // ── Clarity output preset + spatial bypass ──

    fun setClarityPreset(preset: Int) = launchSettingsAction("update clarity preset") {
        val safe = preset.coerceIn(0, 3)
        withContext(NonCancellable) {
            withContext(Dispatchers.Default) {
                musicPlayer.syncClarityPreset(com.neonsong.app.playback.ClarityPresets.fromIndex(safe))
            }
            settingsPreferences.setClarityPreset(safe)
        }
    }

    fun setClarityAtmosBypass(enabled: Boolean) = launchSettingsAction("update clarity spatial bypass") {
        withContext(NonCancellable) {
            withContext(Dispatchers.Default) { musicPlayer.syncClarityAtmosBypass(enabled) }
            settingsPreferences.setClarityAtmosBypass(enabled)
        }
    }

    // ── Loudness normalization (ReplayGain, default OFF) ──

    val loudness: StateFlow<com.neonsong.app.playback.LoudnessSettings> = loudnessPrefs.settings
        .withSettingsFallback("loudness normalization", com.neonsong.app.playback.LoudnessSettings())
        .stateIn(viewModelScope, SettingsSharing, com.neonsong.app.playback.LoudnessSettings())

    fun setLoudnessMode(mode: com.neonsong.app.playback.LoudnessMode) =
        launchSettingsAction("update loudness mode") { loudnessPrefs.setMode(mode) }

    fun setLoudnessPreamp(preampDb: Float) =
        launchSettingsAction("update loudness preamp") { loudnessPrefs.setPreampDb(preampDb) }
    fun setLyricsUiVersion(version: LyricsUiVersion) = launchSettingsAction("update lyrics UI version") { settingsPreferences.setLyricsUiVersion(version) }
    fun setLyricsTextStyle(style: com.neonsong.app.data.local.LyricsTextStyle) = launchSettingsAction("update lyrics text style") { settingsPreferences.setLyricsTextStyle(style) }
    fun setWordByWordLyrics(enabled: Boolean) = launchSettingsAction("update word-by-word lyrics") { settingsPreferences.setWordByWordLyrics(enabled) }
    fun setLyricsAnimation(animation: com.neonsong.app.data.local.LyricsAnimation) = launchSettingsAction("update lyrics animation") { settingsPreferences.setLyricsAnimation(animation) }
    fun setLyricsProvider(provider: com.neonsong.app.data.local.LyricsProvider) = launchSettingsAction("update lyrics provider") { settingsPreferences.setLyricsProvider(provider) }
    fun setLyricsOffsetMs(offsetMs: Long) = launchSettingsAction("update lyrics sync offset") {
        settingsPreferences.setLyricsOffsetMs(offsetMs.coerceIn(-10000L, 10000L))
    }
    fun setLyricsFontScale(scale: Float) = launchSettingsAction("update lyrics font scale") {
        settingsPreferences.setLyricsFontScale(scale)
    }
    fun setCrossfadeEnabled(enabled: Boolean) = launchSettingsAction("update crossfade") { settingsPreferences.setCrossfadeEnabled(enabled) }
    fun setCrossfadeSeconds(seconds: Int) = launchSettingsAction("update crossfade duration") {
        settingsPreferences.setCrossfadeSeconds(seconds.coerceIn(1, 12))
    }
    fun setAutomixEnabled(enabled: Boolean) = launchSettingsAction("update automix") { settingsPreferences.setAutomixEnabled(enabled) }
    fun setAutomixBars(bars: Int) = launchSettingsAction("update automix bars") {
        settingsPreferences.setAutomixBars(bars)
    }
    fun setAutoDJEnabled(enabled: Boolean) = launchSettingsAction("update autodj") { settingsPreferences.setAutoDJEnabled(enabled) }
    fun setBluetoothHeadroomEnabled(enabled: Boolean) = launchSettingsAction("update Bluetooth headroom") {
        settingsPreferences.setBluetoothHeadroomEnabled(enabled)
    }
    fun setBauerCrossfeedEnabled(enabled: Boolean) = launchSettingsAction("update Bauer crossfeed") { settingsPreferences.setBauerCrossfeedEnabled(enabled) }
    fun setAnalogTubeWarmthEnabled(enabled: Boolean) = launchSettingsAction("update analog tube warmth") { settingsPreferences.setAnalogTubeWarmthEnabled(enabled) }
    fun setMonoBassEnabled(enabled: Boolean) = launchSettingsAction("update mono bass") { settingsPreferences.setMonoBassEnabled(enabled) }
    fun setSpatialImmersionEnabled(enabled: Boolean) = launchSettingsAction("update 3D spatial immersion") { settingsPreferences.setSpatialImmersionEnabled(enabled) }
    fun setSpatialTone(tone: com.neonsong.app.data.local.SpatialTone) =
        launchSettingsAction("update spatial tone") { settingsPreferences.setSpatialTone(tone) }
    fun setSpatialImmersionPreset(preset: com.neonsong.app.data.local.SpatialImmersionPreset) =
        launchSettingsAction("update spatial mix profile") {
            settingsPreferences.setSpatialImmersionPreset(preset)
        }
    fun setMusicHapticsEnabled(enabled: Boolean) = launchSettingsAction("update music haptics") { settingsPreferences.setMusicHapticsEnabled(enabled) }
    fun setMusicHapticsMode(mode: String) = launchSettingsAction("update music haptics mode") { settingsPreferences.setMusicHapticsMode(mode) }
    fun setMusicHapticsIntensity(intensity: String) = launchSettingsAction("update music haptics intensity") { settingsPreferences.setMusicHapticsIntensity(intensity) }
    fun setSmartRouteAutoSwitchEnabled(enabled: Boolean) = launchSettingsAction("update smart route auto switch") { settingsPreferences.setSmartRouteAutoSwitchEnabled(enabled) }
    fun setAutomixCurveType(curveType: Int) = launchSettingsAction("update automix curve") { settingsPreferences.setAutomixCurveType(curveType) }
    fun setAutomixAdaptiveMode(enabled: Boolean) = launchSettingsAction("update adaptive automix") { settingsPreferences.setAutomixAdaptiveMode(enabled) }
    fun saveYtMusicSections(order: List<String>, hidden: Set<String>) = launchSettingsAction("save YouTube Music sections") {
        settingsPreferences.setYtMusicSections(order, hidden)
    }
    fun resetYtMusicSections() = launchSettingsAction("reset YouTube Music sections") {
        settingsPreferences.resetYtMusicSections()
    }
    fun setHomeSectionVisible(sectionId: String, visible: Boolean) = launchSettingsAction("update home section visibility") {
        settingsPreferences.setHomeSectionVisible(sectionId, visible)
    }
    fun showAllHomeSections() = launchSettingsAction("show all home sections") {
        settingsPreferences.showAllHomeSections()
    }
    fun setPreferProviderModules(enabled: Boolean) = launchSettingsAction("update prefer provider modules") {
        settingsPreferences.setPreferProviderModules(enabled)
    }
    fun setWavySeekbarEnabled(enabled: Boolean) = launchSettingsAction("update seekbar style") {
        settingsPreferences.setWavySeekbarEnabled(enabled)
    }
    fun setPlayerFaceStyle(style: PlayerFaceStyle) = launchSettingsAction("update player face style") {
        settingsPreferences.setPlayerFaceStyle(style)
    }
    fun setRotatingBackgroundEnabled(enabled: Boolean) = launchSettingsAction("update rotating background") {
        settingsPreferences.setRotatingBackgroundEnabled(enabled)
    }
    fun setInlinePlayerLyricsEnabled(enabled: Boolean) = launchSettingsAction("update inline player lyrics") {
        settingsPreferences.setInlinePlayerLyricsEnabled(enabled)
    }
    fun setAutoHidePlayerControlsEnabled(enabled: Boolean) = launchSettingsAction("update auto-hide player controls") {
        settingsPreferences.setAutoHidePlayerControlsEnabled(enabled)
    }
    fun setReactiveLyricsBounceEnabled(enabled: Boolean) = launchSettingsAction("update reactive lyrics bounce") {
        settingsPreferences.setReactiveLyricsBounceEnabled(enabled)
    }
    fun setNeonGatewayEnabled(enabled: Boolean) = launchSettingsAction("update Neon Audio Gateway") {
        settingsPreferences.setNeonGatewayEnabled(enabled)
        if (enabled) neonAudioGatewayClient.resetCooldown()
    }
    fun setNeonGatewayQuality(qualityKbps: Int) = launchSettingsAction("update Neon Gateway quality") {
        settingsPreferences.setNeonGatewayQuality(qualityKbps)
        neonAudioGatewayClient.clearCache()
    }
    fun setNeonGatewayCustomUrl(url: String?) = launchSettingsAction("update Neon Gateway URL") {
        settingsPreferences.setNeonGatewayCustomUrl(url)
        neonAudioGatewayClient.clearCache()
        neonAudioGatewayClient.resetCooldown()
    }
    fun testNeonGateway() = launchSettingsAction("test Neon Audio Gateway") {
        val result = neonAudioGatewayClient.testConnection()
        _uiState.update {
            it.copy(toastMessage = result.getOrElse { err -> "Gateway check failed: ${err.message}" })
        }
    }
    fun setCastTvLyricsEnabled(enabled: Boolean) = launchSettingsAction("update cast TV lyrics setting") {
        settingsPreferences.setCastTvLyricsEnabled(enabled)
    }
    fun setCastVideoModeEnabled(enabled: Boolean) = launchSettingsAction("update cast video mode setting") {
        settingsPreferences.setCastVideoModeEnabled(enabled)
    }
    fun setCastCompanionDisplayOnly(enabled: Boolean) = launchSettingsAction("update cast companion display setting") {
        settingsPreferences.setCastCompanionDisplayOnly(enabled)
    }
    fun setCanvasEnabled(enabled: Boolean) = launchSettingsAction("update canvas enabled setting") {
        settingsPreferences.setCanvasEnabled(enabled)
    }
    fun setCanvasStyle(style: com.neonsong.app.data.local.CanvasStyle) = launchSettingsAction("update canvas style setting") {
        settingsPreferences.setCanvasStyle(style)
    }
    fun setCanvasFullBleed(enabled: Boolean) = launchSettingsAction("update canvas full-bleed setting") {
        settingsPreferences.setCanvasFullBleed(enabled)
    }
    fun setCanvasOverCellular(enabled: Boolean) = launchSettingsAction("update canvas cellular setting") {
        settingsPreferences.setCanvasOverCellular(enabled)
    }
    fun setDownloadLyrics(enabled: Boolean) = launchSettingsAction("update download lyrics setting") {
        settingsPreferences.setDownloadLyrics(enabled)
    }

    /** Persists + applies; AppLocaleManager owns error handling and threading. */
    fun setAppLanguage(language: AppLanguage) {
        appLocaleManager.applyLanguage(language)
    }

    // ── Experimental: 15-band equalizer ──

    fun setEqualizerEnabled(enabled: Boolean) {
        immediateEqEnabled = enabled
        eqPreviews.trySend(enabled to immediateEqGains.copyOf())
        launchSettingsAction("update the equalizer") { equalizerPreferences.setEnabled(enabled) }
    }

    /** Selecting a preset also switches the EQ on — an off equalizer with a
     *  fresh preset would read as a dead control. */
    fun applyEqPreset(name: String) {
        com.neonsong.app.data.local.EqualizerPresets.byName(name)?.let { preset ->
            immediateEqEnabled = true
            immediateEqGains = preset.gainsDb.toFloatArray()
            _liveEqGains.value = preset.gainsDb
            eqPreviews.trySend(true to immediateEqGains.copyOf())
            launchSettingsAction("apply the equalizer preset") { equalizerPreferences.applyPreset(preset) }
        }
    }

    /** Audible preview during drag; persistence is deferred until release. */
    fun previewEqBandGain(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in immediateEqGains.indices || !gainDb.isFinite()) return
        immediateEqGains = immediateEqGains.copyOf().also {
            it[bandIndex] = gainDb.coerceIn(
                -com.neonsong.app.data.local.EQ_MAX_GAIN_DB,
                com.neonsong.app.data.local.EQ_MAX_GAIN_DB,
            )
        }
        _liveEqGains.value = immediateEqGains.toList()
        eqPreviews.trySend(immediateEqEnabled to immediateEqGains.copyOf())
    }

    /** Manual band drag → curve becomes Custom. */
    fun setEqBandGain(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in immediateEqGains.indices) return
        previewEqBandGain(bandIndex, gainDb)
        launchSettingsAction("update the equalizer band") { equalizerPreferences.setBandGain(bandIndex, gainDb) }
    }

    // ── Data management (§8.5) ──

    fun clearRecommendationExclusions() {
        launchSettingsAction("clear exclusions") {
            discoverRepository.clearRecommendationExclusions()
            refreshRecommendationExclusionCount()
            _uiState.update { it.copy(toastMessage = "Exclusion history cleared") }
        }
    }

    fun requestClearAllData() = _uiState.update { it.copy(showClearAllConfirm = true) }
    fun dismissClearAllConfirm() = _uiState.update { it.copy(showClearAllConfirm = false) }
    fun confirmClearAllData(onComplete: () -> Unit) {
        launchSettingsAction("clear saved data") {
            // MusicPlayer.stopAndClear posts through Dispatchers.Main.immediate.
            // Invoke it on the main dispatcher before any suspension so queue,
            // service, cast, and widget state are reset before sign-out can
            // cancel this coroutine. The singleton player stays alive.
            withContext(Dispatchers.Main.immediate) {
                musicPlayer.stopAndClear(clearSession = true)
            }
            downloadManager.clearAllDownloads()
            discoverRepository.clearRecommendationExclusions()
            playlistRepository.clearAll()
            if (com.neonsong.app.ui.common.NeonBrand.isPhoto(settingsPreferences.readAppIconKeySync())) {
                settingsPreferences.setAppIconKey(com.neonsong.app.ui.common.NeonBrand.KEY_BERU_3D)
            }
            // Session last: clearing it navigates to login and can cancel this
            // scope, which used to interrupt the reset halfway through.
            sessionPreferences.clearAll()
            _uiState.update { it.copy(showClearAllConfirm = false) }
            onComplete()
        }
    }

    // ── Backup & Restore (§8.6) ──

    fun exportBackup(uri: android.net.Uri, appVersionName: String) {
        launchSettingsAction("export backup") {
            val bytesWritten = withContext(Dispatchers.IO) {
                val json = backupRepository.buildBackup(appVersionName)
                if (json.isBlank()) -1L else fileExportHelper.writeTextToUri(uri, json)
            }
            if (bytesWritten < 0L) {
                _uiState.update { it.copy(toastMessage = "Backup creation failed: empty data") }
            } else {
                _uiState.update { it.copy(toastMessage = "Backup saved successfully (${bytesWritten / 1024} KB)") }
            }
        }
    }

    fun handleRestorePicked(uri: android.net.Uri) {
        launchSettingsAction("read the backup file") {
            val content = withContext(Dispatchers.IO) {
                fileExportHelper.readTextFromUri(uri)
            }
            if (content.isNullOrBlank()) {
                _uiState.update { it.copy(toastMessage = "Selected file is empty or unreadable") }
                return@launchSettingsAction
            }
            stagePendingRestore(content, uri)
        }
    }

    fun handleCsvPicked(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val displayName = runCatching {
                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Imported Playlist.csv"

                val fileType = displayName.substringAfterLast('.', "File").uppercase()
                _uiState.update { it.copy(toastMessage = "Matching and importing $fileType songs...") }

                val inputStream = context.contentResolver.openInputStream(uri)
                    ?: error("Could not open selected playlist file")

                val (saved, result) = inputStream.use { playlistImportManager.importCsvStream(it, displayName) }
                _uiState.update {
                    it.copy(toastMessage = "Imported \"${saved.title}\": ${result.matchedCount} tracks, ${result.totalRows - result.matchedCount} skipped")
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(toastMessage = "Import failed: ${e.localizedMessage ?: e.message}")
                }
            }
        }
    }

    /** Called once the file picker returns raw file content — validates and
     *  stages the restore, showing a confirm dialog with the item count
     *  before actually applying anything (§8.6). */
    fun stagePendingRestore(content: String, uri: android.net.Uri) {
        launchSettingsAction("stage the restore") {
            val (backup, mirrorCount) = withContext(Dispatchers.Default) {
                val parsedBackup = try {
                    backupJson
                        .decodeFromString(com.neonsong.app.data.backup.BackupFile.serializer(), content)
                        .takeIf { it.type == "neonsong-backup" }
                } catch (_: Exception) {
                    null
                }
                val parsedMirror = if (parsedBackup == null) {
                    playlistRepository.publicMirrorPlaylistCount(content)
                } else {
                    null
                }
                parsedBackup to parsedMirror
            }
            if (backup == null && mirrorCount == null) {
                _uiState.update { it.copy(toastMessage = "That isn't a Neon Song backup or playlist JSON") }
                return@launchSettingsAction
            }
            _uiState.update {
                it.copy(
                    showRestoreConfirm = true,
                    pendingRestoreContent = content,
                    pendingRestorePlaylistCount = backup?.playlists?.size ?: mirrorCount,
                    pendingRestoreKind = if (backup != null) PendingRestoreKind.FULL_BACKUP else PendingRestoreKind.PLAYLIST_MIRROR,
                    pendingRestoreUri = uri,
                )
            }
        }
    }

    fun dismissRestoreConfirm() = _uiState.update {
        it.copy(
            showRestoreConfirm = false,
            pendingRestoreContent = null,
            pendingRestorePlaylistCount = null,
            pendingRestoreKind = null,
            pendingRestoreUri = null,
        )
    }

    fun confirmRestore(onComplete: () -> Unit) {
        val pending = _uiState.value
        val content = pending.pendingRestoreContent ?: return
        launchSettingsAction("restore the backup") {
            if (pending.pendingRestoreKind == PendingRestoreKind.PLAYLIST_MIRROR) {
                pending.pendingRestoreUri?.let(fileExportHelper::rememberPlaylistMirrorUri)
                playlistRepository.importPublicMirror(content)
                    .onSuccess { count ->
                        _uiState.update {
                            it.copy(
                                showRestoreConfirm = false,
                                pendingRestoreContent = null,
                                pendingRestoreKind = null,
                                pendingRestoreUri = null,
                                toastMessage = "Synced $count playlist(s) from local JSON",
                            )
                        }
                        kotlinx.coroutines.delay(900)
                        onComplete()
                    }
                    .onFailure { error ->
                        _uiState.update {
                            it.copy(showRestoreConfirm = false, toastMessage = "Playlist sync failed: ${error.message}")
                        }
                    }
                return@launchSettingsAction
            }

            when (val result = backupRepository.restore(content)) {
                is RestoreResult.Success -> {
                    generateRepository.invalidateRecommendationExclusionCache()
                    discoverRepository.reset()
                    refreshRecommendationExclusionCount()
                    val exclusionNote = if (result.exclusionCount > 0) " and recommendation exclusions" else ""
                    _uiState.update {
                        it.copy(
                            showRestoreConfirm = false,
                            pendingRestoreContent = null,
                            toastMessage = "Restored ${result.playlistCount} playlist(s)$exclusionNote",
                        )
                    }
                    kotlinx.coroutines.delay(900)
                    onComplete()
                }
                RestoreResult.UnsupportedSchema -> _uiState.update { it.copy(showRestoreConfirm = false, toastMessage = "This backup was made with a newer version of Neon Song") }
                RestoreResult.InvalidFile -> _uiState.update { it.copy(showRestoreConfirm = false, toastMessage = "That file doesn't look like a Neon Song backup") }
                is RestoreResult.Failed -> _uiState.update { it.copy(showRestoreConfirm = false, toastMessage = "Restore failed: ${result.message}") }
            }
        }
    }

    fun showToast(message: String) = _uiState.update { it.copy(toastMessage = message) }

    fun dismissToast() = _uiState.update { it.copy(toastMessage = null) }

    // ── Diagnostics ──

    /** Builds a troubleshooting report (app/device info, notification-listener
     *  grant, widget snapshot + placed-widget count, persisted crash-guard
     *  log, and this process's own logcat — readable without any permission)
     *  and opens the system share sheet for it via the existing FileProvider
     *  export path. Runs off the main thread; failures surface as a toast
     *  through [launchSettingsAction]. */
    fun exportDiagnostics() {
        launchSettingsAction("export diagnostics") {
            val report = withContext(Dispatchers.IO) { buildDiagnosticsReport() }
            val filename = "neonsong-diagnostics-${System.currentTimeMillis()}.txt"
            fileExportHelper.shareFile(filename, report, "text/plain")
            _uiState.update { it.copy(toastMessage = "Diagnostics ready to share") }
        }
    }

    private suspend fun buildDiagnosticsReport(): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        sb.appendLine("Neon Song diagnostics")
        sb.appendLine("time=${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "unknown"
        val versionCode = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toString()
            } else {
                @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, 0).versionCode.toString()
            }
        }.getOrNull() ?: "unknown"
        sb.appendLine("app=${context.packageName} version=$versionName ($versionCode)")
        sb.appendLine("device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} sdk=${android.os.Build.VERSION.SDK_INT}")
        val snapshot = runCatching { com.neonsong.app.widget.NowPlayingWidgetSnapshot.read(context) }.getOrNull()
        if (snapshot == null) {
            sb.appendLine("widgetSnapshot=<unreadable>")
        } else {
            val artExists = snapshot.artPath?.let { java.io.File(it).exists() } ?: false
            sb.appendLine("widgetSnapshot: hasSession=${snapshot.hasSession} isPlaying=${snapshot.isPlaying}")
            sb.appendLine("  title=${snapshot.title} artist=${snapshot.artist} album=${snapshot.album}")
            sb.appendLine("  sourceApp=${snapshot.sourceApp} sourcePackage=${snapshot.sourcePackage}")
            sb.appendLine("  artPath=${snapshot.artPath} artExists=$artExists")
        }
        val placedWidgets = runCatching {
            val manager = android.appwidget.AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(
                android.content.ComponentName(context, com.neonsong.app.widget.NowPlayingWidgetReceiver::class.java),
            ).size
        }.getOrNull()
        sb.appendLine("placedWidgets=${placedWidgets ?: "<lookup failed>"}")
        sb.appendLine("---- crashes (persisted across restarts) ----")
        sb.appendLine(readCrashReports())
        sb.appendLine("---- startup trail (how far the last launches got) ----")
        sb.appendLine(runCatching { com.neonsong.app.StartupTrail.readTail(context) }.getOrDefault("(startup trail unavailable)"))
        sb.appendLine("---- logcat (this process) ----")
        sb.append(readOwnLogcat())
        sb.appendLine("---- end ----")
        sb.toString()
    }

    /** Dumps this process's logcat ring buffer. An app may always read its
     *  own logs without any permission; capped to the newest lines so the
     *  share sheet stays responsive. Never throws — failures become a
     *  one-line note. */
    private suspend fun readOwnLogcat(): String = withContext(Dispatchers.IO) {
        runCatching {
            val pid = android.os.Process.myPid().toString()
            val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "--pid", pid)
                .redirectErrorStream(true)
                .start()
            try {
                kotlinx.coroutines.withTimeoutOrNull(LOGCAT_TIMEOUT_SEC * 1_000L) {
                    val lines = ArrayDeque<String>()
                    process.inputStream.bufferedReader(Charsets.UTF_8).useLines { seq ->
                        seq.forEach { line ->
                            lines.addLast(line)
                            if (lines.size > LOGCAT_MAX_LINES) lines.removeFirst()
                        }
                    }
                    lines.joinToString("\n").ifBlank { "(empty log buffer)" }
                } ?: "(logcat timed out)"
            } finally {
                runCatching { process.destroy() }
            }
        }.getOrElse { "(logcat unavailable: ${it.message})" }
    }

    /** The retained crash reports, newest first.
     *
     *  `logcat` dies with the crashed process, so a post-restart export would
     *  otherwise never show the actual stack — these files are the reason a
     *  crash survives process death. Falls back to the pre-4.3 crash log so an
     *  older crash is not lost. Never throws. */
    private fun readCrashReports(): String {
        val files = runCatching { com.neonsong.app.diagnostics.CrashRecorder.crashFiles(context) }
            .getOrDefault(emptyList())
        val legacy = runCatching {
            java.io.File(context.applicationInfo.dataDir, LEGACY_CRASH_LOG)
                .takeIf { it.exists() }
                ?.readText(Charsets.UTF_8)
                ?.let { "\n(legacy $LEGACY_CRASH_LOG)\n$it" }
                .orEmpty()
        }.getOrDefault("")

        if (files.isEmpty() && legacy.isBlank()) return "(no recorded crashes)"
        return files.joinToString("\n") { file ->
            "\n=== ${file.name} ===\n" + runCatching { file.readText(Charsets.UTF_8) }
                .getOrElse { "(crash report unreadable: ${it.message})" }
        } + legacy
    }

    private companion object {
        const val LOGCAT_MAX_LINES = 3000
        const val LOGCAT_TIMEOUT_SEC = 8L
        const val LEGACY_CRASH_LOG = "neonsong_crash_guard.log"
    }

    // ── Scrobbler ──

    /** The master toggle only turns scrobbling on if a session key already
     *  exists — track.scrobble/updateNowPlaying are signed calls this app
     *  can't make without one. If it's missing, this opens the password
     *  dialog instead of silently flipping a switch that wouldn't actually
     *  do anything yet; the toggle itself gets set once that succeeds. */
    fun setScrobblerEnabled(enabled: Boolean) {
        if (enabled && session.value.sessionKey.isBlank()) {
            _uiState.update { it.copy(showSessionKeyDialog = true) }
            return
        }
        launchSettingsAction("update scrobbling") { scrobblerPreferences.setEnabled(enabled) }
    }

    fun setSubmitNowPlaying(enabled: Boolean) = launchSettingsAction("update Now Playing submission") { scrobblerPreferences.setSubmitNowPlaying(enabled) }
    fun setScrobblePercent(percent: Int) = launchSettingsAction("update the scrobble threshold") { scrobblerPreferences.setScrobblePercent(percent) }

    // ── YouTube Music account ──

    /** Sync only turns on with a connected account; flipping it on triggers
     *  an immediate first mirror pass instead of waiting for the next tick. */
    fun setYtSyncEnabled(enabled: Boolean) {
        if (enabled && !ytConnection.value.isConnected) return
        launchSettingsAction("update YouTube sync") {
            ytMusicPreferences.setSyncEnabled(enabled)
            if (enabled) runCatching { ytMusicSyncManager.syncNow("enabled") }
        }
    }

    /** History sync only turns on with a connected account. Turning it off
     *  stops new submissions and cancels pending sync work (handled by
     *  YtMusicHistorySyncManager); the explicit choice itself is preserved
     *  across disconnects by YtMusicPreferences. */
    fun setYtHistorySyncEnabled(enabled: Boolean) {
        if (enabled && !ytConnection.value.isConnected) return
        launchSettingsAction("update YouTube history sync") {
            ytMusicPreferences.setHistorySyncEnabled(enabled)
        }
    }

    fun disconnectYouTube() {
        launchSettingsAction("disconnect YouTube Music") {
            ytMusicPreferences.setSyncEnabled(false)
            ytAuthManager.signOut()
            _uiState.update { it.copy(toastMessage = "YouTube Music disconnected") }
        }
    }

    fun togglePlaylistSync(playlistId: Long, enabled: Boolean) {
        launchSettingsAction("update playlist sync") {
            val allIds = allPlaylists.value.map { it.id }
            ytMusicPreferences.togglePlaylistSync(allIds, playlistId, enabled)
            if (ytSyncEnabled.value) {
                runCatching { ytMusicSyncManager.syncNow("selection_change") }
            }
        }
    }

    fun selectAllPlaylistsForSync(select: Boolean) {
        launchSettingsAction("update playlist sync") {
            val allIds = if (select) allPlaylists.value.map { it.id }.toSet() else emptySet()
            ytMusicPreferences.setSyncedPlaylistIds(allIds)
            if (ytSyncEnabled.value) {
                runCatching { ytMusicSyncManager.syncNow("selection_change") }
            }
        }
    }

    fun setYtLibraryPlaylistVisible(playlistId: String, visible: Boolean) {
        launchSettingsAction("update YouTube playlist visibility") {
            ytMusicPreferences.setLibraryPlaylistVisible(playlistId, visible)
        }
    }

    fun setAllYtLibraryPlaylistsVisible(visible: Boolean) {
        launchSettingsAction("update YouTube playlist visibility") {
            ytMusicPreferences.setAllLibraryPlaylistsVisible(
                playlistIds = ytAccountPlaylists.value.mapTo(mutableSetOf()) { it.id },
                visible = visible,
            )
        }
    }

    /** Lists every channel/profile switchable inside the signed-in session. */
    fun loadYtChannels() {
        if (_ytChannelsLoading.value) return
        viewModelScope.launch {
            if (!ytAuthManager.connection.value.isConnected) {
                _ytChannels.value = emptyList()
                return@launch
            }
            _ytChannelsLoading.value = true
            try {
                _ytChannels.value = innerTube.fetchAvailableChannels()
                if (_ytChannels.value.isEmpty()) {
                    _uiState.update { it.copy(toastMessage = "Couldn't load YouTube channels. Please try again.") }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                android.util.Log.e(SETTINGS_TAG, "Failed to load YouTube channels", error)
                _uiState.update { it.copy(toastMessage = "Couldn't load YouTube channels. Please try again.") }
            } catch (error: LinkageError) {
                _uiState.update { it.copy(toastMessage = "This action isn't supported on this device.") }
            } finally {
                _ytChannelsLoading.value = false
            }
        }
    }

    /**
     * Switches the active YouTube channel inside the current session
     * (cookies unchanged — the selection rides per-request). The library
     * refreshes for the new channel and sync mirrors are kept per channel,
     * so each channel re-mirrors cleanly instead of reconciling against
     * another channel's playlists.
     */
    fun selectYtChannel(channel: com.neonsong.app.data.music.YtChannelOption) {
        launchSettingsAction("switch YouTube channel") {
            ytMusicPreferences.saveChannelSelection(
                channel.channelId,
                channel.authUserIndex,
                channel.accountName,
                channel.channelHandle,
                channel.photoUrl,
                channel.pageId,
            )
            _uiState.update { it.copy(toastMessage = "Switched to ${channel.accountName} — refreshing library…") }
            runCatching { ytMusicLibraryManager.refresh() }
            if (ytSyncEnabled.value) {
                runCatching { ytMusicSyncManager.syncNow("channel_switch") }
            }
        }
    }

    fun syncYouTubeNow() {
        launchSettingsAction("sync YouTube Music") { ytMusicSyncManager.syncNow("manual") }
    }

    fun dismissSessionKeyDialog() = _uiState.update { it.copy(showSessionKeyDialog = false, sessionKeyError = null) }

    fun submitPassword(password: String) {
        _uiState.update { it.copy(sessionKeyLoading = true, sessionKeyError = null) }
        launchSettingsAction("enable scrobbling") {
            when (val result = authRepository.obtainSessionKey(password)) {
                AuthRepository.SessionKeyResult.Success -> {
                    scrobblerPreferences.setEnabled(true)
                    _uiState.update { it.copy(showSessionKeyDialog = false, sessionKeyLoading = false, toastMessage = "Scrobbling enabled") }
                }
                is AuthRepository.SessionKeyResult.Failed -> {
                    _uiState.update { it.copy(sessionKeyLoading = false, sessionKeyError = result.message) }
                }
            }
        }
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun clearSearch() {
        _searchQuery.value = ""
        _searchResults.value = emptyList()
    }

    fun setSpotifyClientId(clientId: String) {
        viewModelScope.launch {
            spotifyAuthManager.setClientId(clientId)
            _uiState.update { it.copy(toastMessage = "Spotify Client ID saved") }
        }
    }

    fun setSpotifyRedirectUri(redirectUri: String) {
        viewModelScope.launch {
            spotifyAuthManager.setRedirectUri(redirectUri)
            _uiState.update { it.copy(toastMessage = "Spotify Redirect URI saved") }
        }
    }

    fun launchSpotifyLogin(context: android.content.Context) {
        viewModelScope.launch {
            try {
                spotifyAuthManager.launchAuthIntent(context)
            } catch (e: Exception) {
                _uiState.update { it.copy(toastMessage = "Failed to launch Spotify login: ${e.message}") }
            }
        }
    }

    fun disconnectSpotify() {
        viewModelScope.launch {
            spotifyAuthManager.logout()
            _spotifyPlaylists.value = emptyList()
            _spotifyError.value = null
            _uiState.update { it.copy(toastMessage = "Spotify disconnected") }
        }
    }

    fun loadSpotifyPlaylists(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            _spotifyLoading.value = true
            _spotifyError.value = null
            try {
                spotifyLibraryManager.getUserPlaylists(forceRefresh).collect { result ->
                    result.onSuccess { playlists ->
                        _spotifyPlaylists.value = playlists
                        _spotifyLoading.value = false
                        _spotifyError.value = null
                    }.onFailure { err ->
                        _spotifyLoading.value = false
                        _spotifyError.value = err.message
                        _uiState.update { it.copy(toastMessage = "Spotify: ${err.message}") }
                    }
                }
            } catch (e: Exception) {
                _spotifyLoading.value = false
                _spotifyError.value = e.message
                _uiState.update { it.copy(toastMessage = "Error loading playlists: ${e.message}") }
            }
        }
    }

    fun importSpotifyLikedSongs() {
        viewModelScope.launch {
            _spotifyLoading.value = true
            try {
                spotifyLibraryManager.getLikedSongs().collect { result ->
                    val likedPlaylist = result.getOrNull()
                    if (likedPlaylist != null) {
                        _spotifyLoading.value = false
                        _uiState.update { it.copy(toastMessage = "Resolving ${likedPlaylist.tracks.size} Liked Songs with YouTube...") }
                        spotifyIsrcMatcher.resolveLikedSongs(likedPlaylist).collect { progress ->
                            _spotifyImportProgress.value = progress
                            if (progress.isFinished) {
                                val validTracks = progress.resolvedTracks
                                if (validTracks.isNotEmpty()) {
                                    val existing = playlistRepository.ensureLikedSongs()
                                    val existingIds = existing.tracks.mapNotNull { it.youtubeVideoIdOrNull() }.toSet()
                                    val newTracks = validTracks.filter { it.youtubeVideoIdOrNull() !in existingIds }
                                    newTracks.forEach { track ->
                                        playlistRepository.addTrack(existing.id, track)
                                    }
                                    _uiState.update { it.copy(toastMessage = "Successfully imported ${newTracks.size} Liked Songs!") }
                                }
                                delay(2000L)
                                _spotifyImportProgress.value = null
                            }
                        }
                    } else {
                        val err = result.exceptionOrNull()
                        _spotifyLoading.value = false
                        _uiState.update { it.copy(toastMessage = "Failed to fetch Spotify Liked Songs: ${err?.message}") }
                    }
                }
            } catch (e: Exception) {
                _spotifyLoading.value = false
                _uiState.update { it.copy(toastMessage = "Error: ${e.message}") }
            }
        }
    }

    fun importSpotifyPlaylist(playlistSummary: SavedPlaylist) {
        viewModelScope.launch {
            val remoteId = playlistSummary.remotePlaylistId ?: return@launch
            _spotifyLoading.value = true
            try {
                spotifyLibraryManager.getPlaylistTracks(remoteId, playlistSummary.title).collect { result ->
                    val fullPlaylist = result.getOrNull()
                    if (fullPlaylist != null) {
                        _spotifyLoading.value = false
                        _uiState.update { it.copy(toastMessage = "Resolving ${fullPlaylist.tracks.size} tracks for '${playlistSummary.title}'...") }
                        spotifyIsrcMatcher.resolvePlaylist(fullPlaylist).collect { progress ->
                            _spotifyImportProgress.value = progress
                            if (progress.isFinished) {
                                val validTracks = progress.resolvedTracks
                                if (validTracks.isNotEmpty()) {
                                    playlistRepository.save(
                                        title = playlistSummary.title,
                                        subtitle = "${validTracks.size} tracks • Imported from Spotify",
                                        mode = "custom",
                                        tracks = validTracks,
                                        coverUri = playlistSummary.remoteArtworkUrl,
                                    )
                                    _uiState.update { it.copy(toastMessage = "Playlist '${playlistSummary.title}' imported (${validTracks.size} tracks)!") }
                                } else {
                                    _uiState.update { it.copy(toastMessage = "Could not resolve audio streams for '${playlistSummary.title}'") }
                                }
                                delay(2000L)
                                _spotifyImportProgress.value = null
                            }
                        }
                    } else {
                        val err = result.exceptionOrNull()
                        _spotifyLoading.value = false
                        _spotifyError.value = err?.message
                        _uiState.update { it.copy(toastMessage = "Failed to fetch playlist tracks: ${err?.message}") }
                    }
                }
            } catch (e: Exception) {
                _spotifyLoading.value = false
                _uiState.update { it.copy(toastMessage = "Error importing playlist: ${e.message}") }
            }
        }
    }
}
