package com.neonsong.app.playback.cast

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.framework.CastContext
import com.neonsong.app.BuildConfig
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.music.SyncedVideoStreamBundle
import com.neonsong.app.data.music.acceptsPlaybackProbe
import com.neonsong.app.data.music.playbackProbeRequest
import com.neonsong.app.data.video.SyncedVideoRepository
import com.neonsong.app.features.lyrics.LyricsUiState
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.watch.ActiveMediaSurface
import com.neonsong.app.ui.watch.WatchEngineState
import com.neonsong.app.ui.watch.WatchPlaybackEngine
import com.neonsong.app.ui.watch.WatchPlayerLoadState
import com.neonsong.app.ui.watch.WatchSessionCoordinator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

enum class CastSourceMode {
    NONE,
    MUSIC,
    WATCH,
}

@Immutable
data class CastHubState(
    val isChromecastAvailable: Boolean = false,
    val chromecastDeviceName: String? = null,
    val isTvDisplayRunning: Boolean = false,
    val tvDisplayUrl: String? = null,
    val connectedTvClients: Int = 0,
    val activeSourceMode: CastSourceMode = CastSourceMode.NONE,
    val trackKey: String = "",
    val title: String = "",
    val subtitle: String = "",
    val album: String? = null,
    val qualityBadge: String = "",
    val artworkUrl: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val hasVideoAvailable: Boolean = false,
    val isVideoActive: Boolean = false,
    val videoQualityLabel: String? = null,
    val tvLyricsEnabled: Boolean = true,
    val castVideoModeEnabled: Boolean = true,
    val companionDisplayOnly: Boolean = true,
    val usesDefaultMediaReceiver: Boolean = BuildConfig.CAST_RECEIVER_ID.isBlank(),
    val error: String? = null,
) {
    val isCastingToChromecast: Boolean get() = !chromecastDeviceName.isNullOrBlank()
    val isAnyCastActive: Boolean get() = isCastingToChromecast || isTvDisplayRunning
}

/**
 * Unified app-scoped Cast coordinator linking Google Chromecast, the LAN Apple Music / tvOS TV Web
 * Display ([CastStreamServer]), [MusicPlayer], [WatchPlaybackEngine], and synced Lyrics/Video state.
 */
@OptIn(UnstableApi::class)
@Singleton
class CastHub @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val settingsPreferences: SettingsPreferences,
    private val sessionCoordinator: WatchSessionCoordinator,
    private val musicPlayerLazy: dagger.Lazy<MusicPlayer>,
    private val watchEngineLazy: dagger.Lazy<WatchPlaybackEngine>,
    private val syncedVideoRepoLazy: dagger.Lazy<SyncedVideoRepository>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val jsonParser = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(CastHubState())
    val state: StateFlow<CastHubState> = _state.asStateFlow()

    private val _musicVideoModeRequests = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)
    val musicVideoModeRequests: SharedFlow<Boolean> = _musicVideoModeRequests.asSharedFlow()

    fun requestMusicVideoMode(enabled: Boolean) {
        _musicVideoModeRequests.tryEmit(enabled)
    }

    @Volatile private var streamServer: CastStreamServer? = null
    @Volatile private var castPlayback: CastPlayback? = null
    @Volatile private var initialized = false

    // Music Lyrics & Video context pushed by PlayerViewModel / UI
    @Volatile private var musicLyricsTrackKey: String = ""
    @Volatile private var musicLyricsState: LyricsUiState = LyricsUiState.Idle
    @Volatile private var musicLyricsOffsetMs: Long = 0L
    @Volatile private var musicLyricsVersion: Long = 0L

    @Volatile private var musicVideoTrackKey: String = ""
    @Volatile private var musicVideoModeActive: Boolean = false
    @Volatile private var musicVideoBundle: SyncedVideoStreamBundle? = null
    @Volatile private var musicVideoSelectedHeight: Int? = null
    @Volatile private var cachedVideoBundleKey: String = ""
    @Volatile private var cachedVideoBundle: SyncedVideoStreamBundle? = null

    @Volatile private var publishedMusicSlotKey: String = ""
    @Volatile private var publishedMusicVideoSlotKey: String = ""
    @Volatile private var publishedWatchSlotKey: String = ""
    @Volatile private var publishedAudioUrl: String? = null
    @Volatile private var publishedVideoUrl: String? = null
    @Volatile private var publishedPairedAudioUrl: String? = null
    @Volatile private var publishedQualityBadge: String = ""
    @Volatile private var lastBroadcastSig: String = ""
    @Volatile private var lastBroadcastPositionMs: Long = 0L
    @Volatile private var lastBroadcastAtElapsedMs: Long = 0L
    @Volatile private var stateSeq: Long = 0L

    private var serverPrepareJob: Job? = null
    private var tvStartJob: Job? = null
    private var sseHeartbeatJob: Job? = null
    private var observersStarted = false
    private val serverMutex = Mutex()

    private val castListener = object : CastPlayback.Listener {
        override fun onChromecastAttached(deviceName: String, isResumingSameSession: Boolean) {
            _state.update { it.copy(chromecastDeviceName = deviceName, error = null) }
            ensureObserversStarted()
            val surface = resolvePreferredSurface()
            Log.i(TAG, "onChromecastAttached device=$deviceName surface=$surface resuming=$isResumingSameSession")
            if (surface == CastSourceMode.WATCH) {
                val eng = watchEngineLazy.get()
                val snap = eng.prepareForCast(deviceName)
                if (!isResumingSameSession) {
                    loadWatchOnChromecast(snap, autoplay = snap.isPlaying || !snap.isEnded)
                }
            } else {
                val mp = musicPlayerLazy.get()
                val snap = mp.prepareForCast(deviceName)
                if (!isResumingSameSession && snap.current != null) {
                    loadMusicOnChromecast(snap, autoplay = snap.isPlaying)
                }
            }
            pushStateToServer(force = true)
        }

        override fun onChromecastStatusUpdated(
            playing: Boolean,
            buffering: Boolean,
            positionMs: Long,
            durationMs: Long,
            speed: Float,
        ) {
            val activeSource = _state.value.activeSourceMode
            if (activeSource == CastSourceMode.WATCH) {
                watchEngineLazy.get().updateCastState(playing, buffering, positionMs, durationMs, speed)
            } else {
                musicPlayerLazy.get().updateCastState(playing, buffering, positionMs, durationMs, speed)
            }
            pushStateToServer(force = abs(positionMs - lastBroadcastPositionMs) > 650L)
        }

        override fun onChromecastTrackEnded() {
            if (_state.value.activeSourceMode == CastSourceMode.WATCH) {
                watchEngineLazy.get().castTrackEnded()
            } else {
                musicPlayerLazy.get().castTrackEnded()
            }
        }

        override fun onChromecastError(message: String) {
            _state.update { it.copy(error = message) }
            if (_state.value.activeSourceMode == CastSourceMode.WATCH) {
                watchEngineLazy.get().castError(message)
            } else {
                musicPlayerLazy.get().castError(message)
            }
            pushStateToServer(force = true)
        }

        override fun onChromecastDetached() {
            streamServer?.receiverDisconnected()
            _state.update { it.copy(chromecastDeviceName = null) }
            musicPlayerLazy.get().finishCasting()
            watchEngineLazy.get().finishCasting()
            if (!_state.value.isTvDisplayRunning) {
                stopServerAsync()
            } else {
                resetPublishedSlotCache()
                serverPrepareJob?.cancel()
                serverPrepareJob = scope.launch {
                    if (!_state.value.isTvDisplayRunning || _state.value.isCastingToChromecast) return@launch
                    publishActiveMediaForServer()
                    pushStateToServer(force = true)
                }
            }
        }
    }

    fun initialize(): Boolean {
        ensureObserversStarted()
        if (initialized) return _state.value.isChromecastAvailable
        return runCatching {
            val castContext = CastContext.getSharedInstance(context)
            val playback = CastPlayback(scope, castContext, castListener)
            castPlayback = playback
            playback.initialize()
            initialized = true
            _state.update { it.copy(isChromecastAvailable = true) }
            true
        }.getOrElse { error ->
            Log.w(TAG, "Google Cast SDK unavailable", error)
            initialized = true
            _state.update { it.copy(isChromecastAvailable = false) }
            false
        }
    }

    fun setTvDisplayEnabled(enabled: Boolean) {
        ensureObserversStarted()
        tvStartJob?.cancel()
        if (enabled) {
            tvStartJob = scope.launch {
                val srv = runCatching { ensureServerStarted() }.getOrNull()
                if (srv == null) {
                    _state.update {
                        it.copy(
                            isTvDisplayRunning = false,
                            tvDisplayUrl = null,
                            error = "Connect your phone and TV to the same Wi-Fi or Hotspot",
                        )
                    }
                    return@launch
                }
                if (!isActive) return@launch
                val pairingLink = srv.enableTv()
                _state.update {
                    it.copy(
                        isTvDisplayRunning = true,
                        tvDisplayUrl = pairingLink,
                        error = null,
                    )
                }
                syncBrowserAudioMuteState()
                publishActiveMediaForServer()
                pushStateToServer(force = true)
                startSseHeartbeatIfNeeded()
            }
        } else {
            streamServer?.disableTv()
            _state.update { it.copy(isTvDisplayRunning = false, tvDisplayUrl = null, connectedTvClients = 0) }
            syncBrowserAudioMuteState()
            if (!_state.value.isCastingToChromecast) {
                stopServerAsync()
            } else {
                pushStateToServer(force = true)
            }
        }
    }

    fun disconnectChromecast() {
        castPlayback?.disconnect()
    }

    fun stopAllCasting() {
        castPlayback?.disconnect()
        setTvDisplayEnabled(false)
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun setTvLyricsEnabled(enabled: Boolean) {
        scope.launch { settingsPreferences.setCastTvLyricsEnabled(enabled) }
    }

    fun setVideoModeEnabled(enabled: Boolean) {
        scope.launch { settingsPreferences.setCastVideoModeEnabled(enabled) }
    }

    fun setCompanionDisplayOnly(enabled: Boolean) {
        scope.launch { settingsPreferences.setCastCompanionDisplayOnly(enabled) }
    }

    fun seekActivePlayback(positionMs: Long) {
        if (_state.value.activeSourceMode == CastSourceMode.WATCH) {
            watchEngineLazy.get().seekTo(positionMs)
        } else {
            musicPlayerLazy.get().seekTo(positionMs)
        }
    }

    fun toggleActivePlayPause() {
        if (_state.value.activeSourceMode == CastSourceMode.WATCH) {
            watchEngineLazy.get().togglePlayPause()
        } else {
            musicPlayerLazy.get().togglePlayPause()
        }
    }

    fun skipNextActivePlayback() {
        if (_state.value.activeSourceMode == CastSourceMode.WATCH) {
            watchEngineLazy.get().playNextInQueue()
        } else {
            musicPlayerLazy.get().next()
        }
    }

    fun skipPreviousActivePlayback() {
        if (_state.value.activeSourceMode == CastSourceMode.WATCH) {
            watchEngineLazy.get().playPreviousInQueue()
        } else {
            musicPlayerLazy.get().previous()
        }
    }

    // ── Hooks invoked from MusicPlayer ──

    fun onMusicStateUpdated(state: MusicPlayerState) {
        ensureObserversStarted()
        val hasCurrent = state.current != null
        val surface = resolvePreferredSurface()
        if (!hasCurrent && surface != CastSourceMode.WATCH) {
            pushStateToServer(force = false)
            return
        }
        syncBrowserAudioMuteState()
        if (_state.value.isTvDisplayRunning || _state.value.isCastingToChromecast) {
            if (surface != CastSourceMode.WATCH && state.current != null) {
                val key = trackKeyForMusic(state)
                if (key != publishedMusicSlotKey ||
                    (musicVideoModeActive && _state.value.castVideoModeEnabled && publishedMusicVideoSlotKey != key)
                ) {
                    scope.launch { publishMusicToServerIfNeeded(state) }
                } else {
                    pushStateToServer(force = false)
                }
            }
        }
    }

    fun loadMusicTrackOnChromecast(snapshot: MusicPlayerState, autoplay: Boolean = true) {
        val cp = castPlayback ?: return
        if (!cp.active) return
        watchEngineLazy.get().finishCasting()
        loadMusicOnChromecast(snapshot, autoplay)
    }

    fun playMusicOnChromecast(): Boolean {
        val cp = castPlayback ?: return false
        if (!cp.active) return false
        if (_state.value.activeSourceMode == CastSourceMode.MUSIC && cp.play()) return true
        val state = musicPlayerLazy.get().state.value
        if (state.current == null) return false
        val startState = if (state.durationMs > 0 && state.positionMs >= state.durationMs) {
            state.copy(positionMs = 0L)
        } else {
            state
        }
        loadMusicOnChromecast(startState, autoplay = true)
        return true
    }

    fun pauseChromecast() {
        castPlayback?.pause()
    }

    fun seekChromecast(positionMs: Long): Boolean {
        val cp = castPlayback ?: return false
        if (!cp.active) return false
        val ok = cp.seek(positionMs)
        pushStateToServer(force = true)
        return ok
    }

    fun setChromecastSpeed(speed: Float) {
        castPlayback?.setSpeed(speed)
        pushStateToServer(force = true)
    }

    fun updateMusicLyrics(
        trackKey: String,
        lyricsState: LyricsUiState,
        offsetMs: Long,
    ) {
        val sameTrack = trackKey == musicLyricsTrackKey
        val prevLyricsState = musicLyricsState
        val changed = !sameTrack || lyricsState != prevLyricsState || offsetMs != musicLyricsOffsetMs
        if (!changed) return
        musicLyricsTrackKey = trackKey
        musicLyricsState = lyricsState
        musicLyricsOffsetMs = offsetMs
        musicLyricsVersion++

        val durMs = musicPlayerLazy.get().state.value.durationMs
        val vtt = CastLyricsFormatter.buildWebVtt(lyricsState, trackDurationMs = durMs, offsetMs = offsetMs)
        val jsonStr = CastLyricsFormatter.buildLyricsJson(
            lyricsState = lyricsState,
            trackKey = trackKey,
            offsetMs = offsetMs,
            version = musicLyricsVersion,
        )
        streamServer?.publishLyricsSnapshot(vtt, jsonStr, trackChanged = !sameTrack)
        castPlayback?.sendCustomMessage(jsonStr)

        // If Chromecast started playing before synced lyrics finished loading over the network,
        // re-assert the active WebVTT track once synced lyrics arrive.
        val hadSyncedBefore = sameTrack && (prevLyricsState as? LyricsUiState.Success)?.isSynced == true
        val hasSyncedNow = (lyricsState as? LyricsUiState.Success)?.let { it.isSynced && it.lines.isNotEmpty() } == true
        if (!hadSyncedBefore && hasSyncedNow && _state.value.isCastingToChromecast && _state.value.tvLyricsEnabled) {
            castPlayback?.refreshCaptionsAfterUpdate()
        }

        pushStateToServer(force = true)
    }

    fun updateMusicVideoContext(
        trackKey: String,
        isVideoMode: Boolean,
        bundle: SyncedVideoStreamBundle?,
        selectedHeight: Int?,
    ) {
        val prevActive = musicVideoModeActive && _state.value.castVideoModeEnabled
        val prevBundleId = musicVideoBundle?.videoId
        val prevHeight = musicVideoSelectedHeight
        if (bundle != null && trackKey.isNotBlank()) {
            cachedVideoBundleKey = trackKey
            cachedVideoBundle = bundle
        }
        val effectiveBundle = bundle ?: cachedVideoBundle.takeIf { cachedVideoBundleKey == trackKey }
        musicVideoTrackKey = trackKey
        musicVideoModeActive = isVideoMode
        musicVideoBundle = effectiveBundle
        musicVideoSelectedHeight = selectedHeight

        val nextActive = isVideoMode && effectiveBundle != null && _state.value.castVideoModeEnabled
        val switchedMedia = (prevActive != nextActive) ||
            (nextActive && (prevBundleId != effectiveBundle?.videoId || prevHeight != selectedHeight))

        if (switchedMedia && _state.value.activeSourceMode != CastSourceMode.WATCH) {
            if (_state.value.isCastingToChromecast) {
                val snap = musicPlayerLazy.get().state.value
                if (snap.current != null) {
                    loadMusicOnChromecast(snap, autoplay = snap.isPlaying)
                }
            } else if (_state.value.isTvDisplayRunning) {
                scope.launch { publishMusicToServerIfNeeded(musicPlayerLazy.get().state.value, forceRepublish = true) }
            }
        } else {
            pushStateToServer(force = switchedMedia)
        }
    }

    // ── Hooks invoked from WatchPlaybackEngine ──

    fun isChromecastActiveForWatch(): Boolean =
        _state.value.isCastingToChromecast &&
            (_state.value.activeSourceMode == CastSourceMode.WATCH ||
                sessionCoordinator.activeMediaSurface.value == ActiveMediaSurface.WATCH)

    fun onWatchVideoSelected(engineState: WatchEngineState) {
        ensureObserversStarted()
        if (_state.value.isCastingToChromecast) {
            musicPlayerLazy.get().finishCasting()
            loadWatchOnChromecast(engineState, autoplay = true)
        } else if (_state.value.isTvDisplayRunning) {
            scope.launch {
                publishWatchToServerIfNeeded(engineState, forceRepublish = true)
                pushStateToServer(force = true)
            }
        }
    }

    fun onWatchStateUpdated(engineState: WatchEngineState) {
        ensureObserversStarted()
        syncBrowserAudioMuteState()
        if (_state.value.isTvDisplayRunning || _state.value.isCastingToChromecast) {
            if (resolvePreferredSurface() == CastSourceMode.WATCH) {
                if (engineState.videoId != publishedWatchSlotKey.substringBefore('|')) {
                    scope.launch { publishWatchToServerIfNeeded(engineState) }
                } else {
                    pushStateToServer(force = false)
                }
            }
        }
    }

    fun playWatchOnChromecast(): Boolean {
        val cp = castPlayback ?: return false
        if (!cp.active) return false
        if (_state.value.activeSourceMode == CastSourceMode.WATCH && cp.play()) return true
        val state = watchEngineLazy.get().state.value
        if (!state.hasActiveVideo) return false
        val startState = if (state.isEnded) state.copy(positionMs = 0L, isEnded = false) else state
        loadWatchOnChromecast(startState, autoplay = true)
        return true
    }

    fun activateWatchCastOnExistingChromecast(engineState: WatchEngineState) {
        if (!_state.value.isCastingToChromecast) return
        musicPlayerLazy.get().finishCasting()
        val snap = watchEngineLazy.get().prepareForCast(_state.value.chromecastDeviceName ?: "Chromecast")
        loadWatchOnChromecast(snap, autoplay = true)
    }

    // ── Internal Loading & Synchronization ──

    private fun loadMusicOnChromecast(snapshot: MusicPlayerState, autoplay: Boolean) {
        val cp = castPlayback ?: return
        val track = snapshot.current ?: return
        val mp = musicPlayerLazy.get()
        mp.castBuffering(autoplay)
        _state.update { it.copy(activeSourceMode = CastSourceMode.MUSIC, error = null) }

        cp.load {
            val srv = ensureServerStarted()
            val srvArtUrl = srv.publishArtwork(track.artworkUrl)
            val chromecastArtUrl = resolveChromecastArtworkUrl(track.artworkUrl, srvArtUrl)
            val key = trackKeyForMusic(snapshot)

            val wantVideo = musicVideoModeActive && _state.value.castVideoModeEnabled
            val effectiveBundle = if (wantVideo) resolveEffectiveVideoBundle(track, key) else null
            val castVideo = if (wantVideo) selectReachableChromecastVideo(effectiveBundle, snapshot) else null

            val vtt = CastLyricsFormatter.buildWebVtt(
                lyricsState = if (musicLyricsTrackKey == key) musicLyricsState else LyricsUiState.Idle,
                trackDurationMs = snapshot.durationMs,
                offsetMs = musicLyricsOffsetMs,
            )
            val jsonLyrics = CastLyricsFormatter.buildLyricsJson(
                lyricsState = if (musicLyricsTrackKey == key) musicLyricsState else LyricsUiState.Idle,
                trackKey = key,
                offsetMs = musicLyricsOffsetMs,
                version = musicLyricsVersion,
            )
            val vttUrl = srv.publishLyricsSnapshot(vtt, jsonLyrics, trackChanged = true)

            val mediaUrl: String
            val mediaMime: String
            val qualityBadge: String
            val isVideo: Boolean

            if (castVideo != null) {
                mediaUrl = if (castVideo.isHls) {
                    castVideo.primaryUrl
                } else {
                    srv.publishSlot(
                        slot = "video",
                        url = castVideo.primaryUrl,
                        mimeType = castVideo.mimeType,
                        requestHeaders = castVideo.requestHeaders,
                    )
                }
                mediaMime = castVideo.mimeType
                qualityBadge = castVideo.qualityBadge
                isVideo = true
                // Keep `/tv` paired high-res stream ready if opened simultaneously
                val tvVidStream = CastMediaHelpers.selectCastMusicVideoStream(effectiveBundle, musicVideoSelectedHeight)
                val resolvedAudio = runCatching { mp.resolveCastStream(track) }.getOrNull()
                if (tvVidStream != null && resolvedAudio != null) {
                    publishedAudioUrl = srv.publishSlot("audio", resolvedAudio.url, resolvedAudio.mimeType, resolvedAudio.requestHeaders)
                    publishedVideoUrl = srv.publishSlot(
                        slot = "video_tv",
                        url = tvVidStream.url,
                        mimeType = tvVidStream.mimeType?.substringBefore(';') ?: "video/mp4",
                        requestHeaders = tvVidStream.requestHeaders,
                    )
                    publishedPairedAudioUrl = if (tvVidStream.hasAudio) null else publishedAudioUrl
                } else {
                    publishedVideoUrl = mediaUrl
                    publishedPairedAudioUrl = null
                    publishedAudioUrl = null
                }
                publishedMusicVideoSlotKey = key
            } else {
                val resolved = mp.resolveCastStream(track)
                mediaUrl = srv.publishSlot(
                    slot = "audio",
                    url = resolved.url,
                    mimeType = resolved.mimeType,
                    requestHeaders = resolved.requestHeaders,
                )
                mediaMime = resolved.mimeType.substringBefore(';')
                qualityBadge = CastMediaHelpers.formatMusicAudioQualityBadge(snapshot)
                isVideo = false
                publishedAudioUrl = mediaUrl
                publishedVideoUrl = null
                publishedPairedAudioUrl = null
                publishedMusicSlotKey = key
            }
            publishedQualityBadge = qualityBadge

            val customMeta = buildJsonObject {
                put("type", "meta")
                put("title", track.title)
                put("artist", track.artist)
                put("album", track.album.orEmpty())
                put("qualityBadge", qualityBadge)
                put("artworkUrl", chromecastArtUrl.orEmpty())
                put("tvLyricsEnabled", _state.value.tvLyricsEnabled)
                put("isVideoMode", isVideo)
            }.toString()

            pushStateToServer(force = true)

            CastMediaRequest(
                streamUrl = mediaUrl,
                mimeType = mediaMime,
                title = track.title,
                artist = track.artist,
                album = track.album,
                qualityBadge = "$qualityBadge • Neon Song",
                artworkUrl = chromecastArtUrl,
                vttUrl = vttUrl,
                vttEnabled = _state.value.tvLyricsEnabled,
                isVideo = isVideo,
                positionMs = snapshot.positionMs,
                durationMs = snapshot.durationMs,
                playbackSpeed = snapshot.speed,
                autoplay = autoplay,
                customMetaJson = customMeta,
                customLyricsJson = jsonLyrics,
            )
        }
    }

    private suspend fun resolveEffectiveVideoBundle(
        track: PlayableTrack,
        key: String,
    ): SyncedVideoStreamBundle? {
        if (cachedVideoBundleKey == key && cachedVideoBundle != null) return cachedVideoBundle
        if (musicVideoTrackKey == key && musicVideoBundle != null) {
            cachedVideoBundleKey = key
            cachedVideoBundle = musicVideoBundle
            return musicVideoBundle
        }
        val resolved = runCatching {
            syncedVideoRepoLazy.get().resolveVideo(
                trackTitle = track.title,
                trackArtist = track.artist,
                videoId = track.videoId,
                targetDurationMs = track.durationMs,
                trackAlbum = track.album,
            ).getOrNull()
        }.getOrNull()
        if (resolved != null) {
            cachedVideoBundleKey = key
            cachedVideoBundle = resolved
            val currentMpKey = trackKeyForMusic(musicPlayerLazy.get().state.value)
            if (currentMpKey == key) {
                musicVideoTrackKey = key
                musicVideoBundle = resolved
            }
        }
        return resolved
    }

    private suspend fun selectReachableChromecastVideo(
        bundle: SyncedVideoStreamBundle?,
        snapshot: MusicPlayerState,
    ): CastMusicChromecastMedia? {
        val candidates = CastMediaHelpers.selectCastMusicVideoCandidatesForChromecast(
            bundle = bundle,
            audioState = snapshot,
            preferredHeight = musicVideoSelectedHeight,
        )
        if (candidates.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            for (candidate in candidates) {
                val ok = probeStreamUrlReachable(
                    url = candidate.primaryUrl,
                    headers = candidate.requestHeaders,
                    isHls = candidate.isHls,
                )
                if (ok) return@withContext candidate
                Log.w(TAG, "Chromecast video candidate failed upstream probe: mime=${candidate.mimeType} isHls=${candidate.isHls}")
            }
            null
        }
    }

    private fun probeStreamUrlReachable(
        url: String,
        headers: Map<String, String>,
        isHls: Boolean,
    ): Boolean {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return true
        }
        val req = if (isHls) {
            Request.Builder().url(url).header("Accept", "*/*").build()
        } else {
            playbackProbeRequest(url, headers)
        }
        val probeClient = okHttpClient.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()
        return runCatching {
            probeClient.newCall(req).execute().use { resp ->
                if (isHls) resp.isSuccessful else acceptsPlaybackProbe(resp.code, resp.header("Content-Type").orEmpty())
            }
        }.getOrDefault(false)
    }

    private fun resolveChromecastArtworkUrl(rawArtworkUrl: String?, fallbackProxyUrl: String?): String? {
        val raw = rawArtworkUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return fallbackProxyUrl
        val upgraded = CastMediaHelpers.upgradeArtworkUrl(raw) ?: raw
        return upgraded.takeIf { it.startsWith("https://", ignoreCase = true) } ?: fallbackProxyUrl
    }

    private fun loadWatchOnChromecast(snapshot: WatchEngineState, autoplay: Boolean) {
        val cp = castPlayback ?: return
        val ready = snapshot.loadState as? WatchPlayerLoadState.Ready ?: return
        watchEngineLazy.get().castBuffering(autoplay)
        _state.update { it.copy(activeSourceMode = CastSourceMode.WATCH, error = null) }

        cp.load {
            val srv = ensureServerStarted()
            val srvArtUrl = srv.publishArtwork(ready.bundle.thumbnailUrl)
            val chromecastArtUrl = resolveChromecastArtworkUrl(ready.bundle.thumbnailUrl, srvArtUrl)
            val castChoice = CastMediaHelpers.selectCastWatchMediaForChromecast(
                bundle = ready.bundle,
                preferredHeight = snapshot.preferredQualityHeight,
                preferredAudioTrackKey = snapshot.preferredAudioTrackKey,
            ) ?: return@load null

            val mediaUrl = srv.publishSlot(
                slot = if (castChoice.isVideo) "video" else "audio",
                url = castChoice.primaryUrl,
                mimeType = castChoice.mimeType,
                requestHeaders = castChoice.requestHeaders,
            )
            publishedWatchSlotKey = "${ready.bundle.videoId}|${snapshot.preferredQualityHeight}|${snapshot.preferredAudioTrackKey}"
            publishedVideoUrl = if (castChoice.isVideo) mediaUrl else null
            publishedAudioUrl = if (!castChoice.isVideo) mediaUrl else null
            publishedPairedAudioUrl = null
            publishedQualityBadge = castChoice.qualityBadge

            // Also publish crisp TV Web Display streams so `/tv` can watch HD paired streams if open
            val tvChoice = CastMediaHelpers.selectCastWatchMediaForTvWeb(
                bundle = ready.bundle,
                selection = ready.selection,
                preferredHeight = snapshot.preferredQualityHeight,
                preferredAudioTrackKey = snapshot.preferredAudioTrackKey,
            )
            if (tvChoice.videoStream != null && tvChoice.videoStream.isVideoOnly && tvChoice.pairedAudioStream != null) {
                publishedVideoUrl = srv.publishSlot(
                    slot = "video",
                    url = tvChoice.videoStream.url,
                    mimeType = tvChoice.videoStream.mimeType?.substringBefore(';') ?: "video/mp4",
                    requestHeaders = tvChoice.videoStream.requestHeaders,
                )
                publishedPairedAudioUrl = srv.publishSlot(
                    slot = "paired_audio",
                    url = tvChoice.pairedAudioStream.url,
                    mimeType = tvChoice.pairedAudioStream.mimeType.substringBefore(';'),
                    requestHeaders = tvChoice.pairedAudioStream.requestHeaders,
                )
            }

            val customMeta = buildJsonObject {
                put("type", "meta")
                put("title", ready.bundle.title)
                put("artist", ready.bundle.channelName)
                put("album", "Neon Song Watch")
                put("qualityBadge", castChoice.qualityBadge)
                put("artworkUrl", chromecastArtUrl.orEmpty())
                put("tvLyricsEnabled", false)
                put("isVideoMode", castChoice.isVideo)
            }.toString()

            pushStateToServer(force = true)

            CastMediaRequest(
                streamUrl = mediaUrl,
                mimeType = castChoice.mimeType,
                title = ready.bundle.title,
                artist = ready.bundle.channelName,
                album = "Watch Mode",
                qualityBadge = "${castChoice.qualityBadge} • Watch",
                artworkUrl = chromecastArtUrl,
                vttUrl = null,
                vttEnabled = false,
                isVideo = castChoice.isVideo,
                positionMs = if (ready.bundle.isLive) 0L else snapshot.positionMs,
                durationMs = snapshot.durationMs.takeIf { it > 0L } ?: ready.bundle.durationMs,
                playbackSpeed = snapshot.playbackSpeed,
                autoplay = autoplay,
                customMetaJson = customMeta,
                customLyricsJson = null,
            )
        }
    }

    private suspend fun publishActiveMediaForServer() {
        val surface = resolvePreferredSurface()
        if (surface == CastSourceMode.WATCH) {
            publishWatchToServerIfNeeded(watchEngineLazy.get().state.value, forceRepublish = true)
        } else {
            val mpState = musicPlayerLazy.get().state.value
            if (mpState.current != null) {
                publishMusicToServerIfNeeded(mpState, forceRepublish = true)
            }
        }
    }

    private suspend fun publishMusicToServerIfNeeded(
        musicState: MusicPlayerState,
        forceRepublish: Boolean = false,
    ) {
        val srv = streamServer ?: return
        val track = musicState.current ?: return
        val key = trackKeyForMusic(musicState)
        if (!forceRepublish && publishedMusicSlotKey == key && publishedAudioUrl != null) {
            return
        }
        runCatching {
            srv.publishArtwork(track.artworkUrl)
            val resolved = musicPlayerLazy.get().resolveCastStream(track)
            publishedAudioUrl = srv.publishSlot(
                slot = "audio",
                url = resolved.url,
                mimeType = resolved.mimeType,
                requestHeaders = resolved.requestHeaders,
            )
            publishedMusicSlotKey = key

            val wantVideo = musicVideoModeActive && _state.value.castVideoModeEnabled
            val effectiveBundle = if (wantVideo) resolveEffectiveVideoBundle(track, key) else null
            val vidStream = if (wantVideo) {
                CastMediaHelpers.selectCastMusicVideoStream(effectiveBundle, musicVideoSelectedHeight)
            } else {
                null
            }
            if (vidStream != null) {
                publishedVideoUrl = srv.publishSlot(
                    slot = "video",
                    url = vidStream.url,
                    mimeType = vidStream.mimeType?.substringBefore(';') ?: "video/mp4",
                    requestHeaders = vidStream.requestHeaders,
                )
                publishedPairedAudioUrl = if (vidStream.hasAudio) null else publishedAudioUrl
                publishedMusicVideoSlotKey = key
                publishedQualityBadge = CastMediaHelpers.formatMusicVideoQualityBadge(vidStream, musicState)
            } else {
                publishedVideoUrl = null
                publishedPairedAudioUrl = null
                publishedQualityBadge = CastMediaHelpers.formatMusicAudioQualityBadge(musicState)
            }
            pushStateToServer(force = true)
        }.onFailure {
            if (it !is CancellationException) Log.w(TAG, "Failed publishing Music stream to TV server", it)
        }
    }

    private suspend fun publishWatchToServerIfNeeded(
        watchState: WatchEngineState,
        forceRepublish: Boolean = false,
    ) {
        val srv = streamServer ?: return
        val ready = watchState.loadState as? WatchPlayerLoadState.Ready ?: return
        val slotKey = "${ready.bundle.videoId}|${watchState.preferredQualityHeight}|${watchState.preferredAudioTrackKey}"
        if (!forceRepublish && publishedWatchSlotKey == slotKey && (publishedVideoUrl != null || publishedAudioUrl != null)) {
            return
        }
        runCatching {
            srv.publishArtwork(ready.bundle.thumbnailUrl)
            val tvChoice = CastMediaHelpers.selectCastWatchMediaForTvWeb(
                bundle = ready.bundle,
                selection = ready.selection,
                preferredHeight = watchState.preferredQualityHeight,
                preferredAudioTrackKey = watchState.preferredAudioTrackKey,
            )
            if (tvChoice.videoStream != null) {
                publishedVideoUrl = srv.publishSlot(
                    slot = "video",
                    url = tvChoice.videoStream.url,
                    mimeType = tvChoice.videoStream.mimeType?.substringBefore(';') ?: "video/mp4",
                    requestHeaders = tvChoice.videoStream.requestHeaders,
                )
                publishedPairedAudioUrl = tvChoice.pairedAudioStream?.let { aStream ->
                    srv.publishSlot(
                        slot = "paired_audio",
                        url = aStream.url,
                        mimeType = aStream.mimeType.substringBefore(';'),
                        requestHeaders = aStream.requestHeaders,
                    )
                }
                publishedAudioUrl = null
            } else if (tvChoice.hlsUrl != null) {
                publishedVideoUrl = tvChoice.hlsUrl
                publishedPairedAudioUrl = null
                publishedAudioUrl = null
            } else if (tvChoice.pairedAudioStream != null) {
                publishedAudioUrl = srv.publishSlot(
                    slot = "audio",
                    url = tvChoice.pairedAudioStream.url,
                    mimeType = tvChoice.pairedAudioStream.mimeType.substringBefore(';'),
                    requestHeaders = tvChoice.pairedAudioStream.requestHeaders,
                )
                publishedVideoUrl = null
                publishedPairedAudioUrl = null
            }
            publishedWatchSlotKey = slotKey
            publishedQualityBadge = tvChoice.qualityBadge
            pushStateToServer(force = true)
        }.onFailure {
            if (it !is CancellationException) Log.w(TAG, "Failed publishing Watch stream to TV server", it)
        }
    }

    private fun resolvePreferredSurface(): CastSourceMode {
        val surface = sessionCoordinator.activeMediaSurface.value
        val watchState = watchEngineLazy.get().state.value
        val musicState = musicPlayerLazy.get().state.value
        return when {
            surface == ActiveMediaSurface.WATCH && watchState.hasActiveVideo -> CastSourceMode.WATCH
            surface == ActiveMediaSurface.MUSIC && musicState.current != null -> CastSourceMode.MUSIC
            watchState.hasActiveVideo && musicState.current == null -> CastSourceMode.WATCH
            musicState.current != null -> CastSourceMode.MUSIC
            else -> CastSourceMode.NONE
        }
    }

    private fun buildMergedUiState(source: CastSourceMode): CastHubState {
        val prev = _state.value
        return when (source) {
            CastSourceMode.WATCH -> {
                val w = watchEngineLazy.get().state.value
                val ready = w.loadState as? WatchPlayerLoadState.Ready
                val qBadge = if (publishedQualityBadge.isNotBlank() && publishedWatchSlotKey.startsWith(w.videoId)) {
                    publishedQualityBadge
                } else {
                    CastMediaHelpers.formatWatchQualityBadge(ready?.selection, isLive = ready?.bundle?.isLive == true)
                }
                val vLabel = ready?.selection?.videoStream?.displayQuality
                prev.copy(
                    activeSourceMode = CastSourceMode.WATCH,
                    trackKey = "watch:${w.videoId}",
                    title = ready?.bundle?.title ?: w.currentVideo?.title.orEmpty(),
                    subtitle = ready?.bundle?.channelName ?: w.currentVideo?.channelName.orEmpty(),
                    album = "Watch Mode",
                    qualityBadge = qBadge,
                    artworkUrl = ready?.bundle?.thumbnailUrl ?: w.currentVideo?.thumbnailUrl,
                    isPlaying = w.isPlaying,
                    isBuffering = w.isBuffering,
                    positionMs = w.positionMs,
                    durationMs = w.durationMs.takeIf { it > 0L } ?: (ready?.bundle?.durationMs ?: 0L),
                    playbackSpeed = w.playbackSpeed,
                    hasVideoAvailable = true,
                    isVideoActive = true,
                    videoQualityLabel = vLabel,
                )
            }
            CastSourceMode.MUSIC -> {
                val m = musicPlayerLazy.get().state.value
                val track = m.current
                val key = trackKeyForMusic(m)
                val hasVid = musicVideoTrackKey == key && musicVideoBundle != null
                val videoOn = musicVideoModeActive && hasVid && prev.castVideoModeEnabled
                val vStream = if (videoOn) {
                    CastMediaHelpers.selectCastMusicVideoStream(musicVideoBundle, musicVideoSelectedHeight)
                } else {
                    null
                }
                val qBadge = if (vStream != null) {
                    CastMediaHelpers.formatMusicVideoQualityBadge(vStream, m)
                } else {
                    CastMediaHelpers.formatMusicAudioQualityBadge(m)
                }
                prev.copy(
                    activeSourceMode = CastSourceMode.MUSIC,
                    trackKey = key,
                    title = track?.title.orEmpty(),
                    subtitle = track?.artist.orEmpty(),
                    album = track?.album,
                    qualityBadge = qBadge,
                    artworkUrl = track?.artworkUrl,
                    isPlaying = m.isPlaying,
                    isBuffering = m.isBuffering,
                    positionMs = m.positionMs,
                    durationMs = m.durationMs,
                    playbackSpeed = m.speed,
                    hasVideoAvailable = hasVid,
                    isVideoActive = videoOn,
                    videoQualityLabel = vStream?.displayQuality,
                )
            }
            CastSourceMode.NONE -> prev.copy(
                activeSourceMode = CastSourceMode.NONE,
                trackKey = "",
                title = "",
                subtitle = "",
                album = null,
                qualityBadge = "",
                artworkUrl = null,
                isPlaying = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = 0L,
                hasVideoAvailable = false,
                isVideoActive = false,
                videoQualityLabel = null,
            )
        }
    }

    private fun pushStateToServer(force: Boolean) {
        val surface = resolvePreferredSurface()
        val merged = buildMergedUiState(surface)
        _state.value = merged

        val srv = streamServer ?: return
        val now = SystemClock.elapsedRealtime()
        val sig = listOf(
            merged.activeSourceMode.name,
            merged.trackKey,
            merged.title,
            merged.subtitle,
            merged.qualityBadge,
            merged.isPlaying,
            merged.isBuffering,
            merged.durationMs,
            merged.playbackSpeed,
            merged.isVideoActive,
            merged.hasVideoAvailable,
            merged.tvLyricsEnabled,
            merged.companionDisplayOnly,
            merged.chromecastDeviceName.orEmpty(),
            publishedAudioUrl.orEmpty(),
            publishedVideoUrl.orEmpty(),
            publishedPairedAudioUrl.orEmpty(),
            musicLyricsVersion,
        ).joinToString("|")

        val posJump = abs(merged.positionMs - lastBroadcastPositionMs) > 650L
        val elapsedSincePush = now - lastBroadcastAtElapsedMs
        val shouldBroadcast = force || sig != lastBroadcastSig || posJump || (merged.isPlaying && elapsedSincePush >= 1_000L)

        val artUrl = srv.publishArtwork(merged.artworkUrl)
        val seq = ++stateSeq
        val stateJson = buildJsonObject {
            put("type", "state")
            put("seq", seq)
            put("mode", merged.activeSourceMode.name)
            put("trackKey", merged.trackKey)
            put("title", merged.title)
            put("artist", merged.subtitle)
            put("channel", merged.subtitle)
            put("album", merged.album.orEmpty())
            put("qualityBadge", merged.qualityBadge)
            put("artworkUrl", srv.tvMediaUrl(artUrl))
            put("isPlaying", merged.isPlaying)
            put("isBuffering", merged.isBuffering)
            put("positionMs", merged.positionMs)
            put("durationMs", merged.durationMs)
            put("speed", merged.playbackSpeed)
            put("hasVideo", merged.hasVideoAvailable)
            put("isVideoMode", merged.isVideoActive)
            put("videoUrl", srv.tvMediaUrl(publishedVideoUrl))
            put("audioUrl", srv.tvMediaUrl(publishedAudioUrl))
            put("videoPairedAudioUrl", srv.tvMediaUrl(publishedPairedAudioUrl))
            put("tvLyricsEnabled", merged.tvLyricsEnabled)
            put("companionMode", merged.companionDisplayOnly)
            put("chromecastActive", merged.isCastingToChromecast)
            put("chromecastName", merged.chromecastDeviceName.orEmpty())
            put("lyricsVersion", musicLyricsVersion)
        }.toString()

        srv.updateStateJson(stateJson, broadcastToSse = shouldBroadcast)
        if (shouldBroadcast) {
            lastBroadcastSig = sig
            lastBroadcastPositionMs = merged.positionMs
            lastBroadcastAtElapsedMs = now
        }
    }

    private fun handleRemoteControlJson(rawJson: String) {
        val parsed = runCatching { jsonParser.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return
        val cmd = (parsed["cmd"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return
        val positionMs = (parsed["positionMs"] as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull?.coerceAtLeast(0L)
        val speed = (parsed["speed"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toFloatOrNull()?.takeIf { it.isFinite() }
        mainHandler.post {
            val activeSource = _state.value.activeSourceMode
            when (cmd) {
                "togglePlayPause" -> {
                    if (activeSource == CastSourceMode.WATCH) watchEngineLazy.get().togglePlayPause()
                    else musicPlayerLazy.get().togglePlayPause()
                }
                "play" -> {
                    if (activeSource == CastSourceMode.WATCH) watchEngineLazy.get().play()
                    else musicPlayerLazy.get().resume()
                }
                "pause" -> {
                    if (activeSource == CastSourceMode.WATCH) watchEngineLazy.get().pause()
                    else musicPlayerLazy.get().pause()
                }
                "next" -> {
                    if (activeSource == CastSourceMode.WATCH) watchEngineLazy.get().playNextInQueue()
                    else musicPlayerLazy.get().next()
                }
                "previous" -> {
                    if (activeSource == CastSourceMode.WATCH) watchEngineLazy.get().playPreviousInQueue()
                    else musicPlayerLazy.get().previous()
                }
                "seek" -> if (positionMs != null) {
                    if (activeSource == CastSourceMode.WATCH) watchEngineLazy.get().seekTo(positionMs)
                    else musicPlayerLazy.get().seekTo(positionMs)
                }
                "setSpeed" -> if (speed != null) {
                    if (activeSource == CastSourceMode.WATCH) watchEngineLazy.get().setPlaybackSpeed(speed)
                    else musicPlayerLazy.get().setPlaybackParameters(speed, musicPlayerLazy.get().state.value.pitch)
                }
                "toggleLyrics" -> scope.launch {
                    settingsPreferences.setCastTvLyricsEnabled(!_state.value.tvLyricsEnabled)
                }
                "toggleVideo" -> scope.launch {
                    val next = !_state.value.castVideoModeEnabled
                    settingsPreferences.setCastVideoModeEnabled(next)
                    requestMusicVideoMode(next)
                }
                "toggleCompanion" -> scope.launch {
                    settingsPreferences.setCastCompanionDisplayOnly(!_state.value.companionDisplayOnly)
                }
            }
        }
    }

    private fun ensureObserversStarted() {
        if (observersStarted) return
        observersStarted = true
        scope.launch {
            settingsPreferences.settings
                .map { Triple(it.castTvLyricsEnabled, it.castVideoModeEnabled, it.castCompanionDisplayOnly) }
                .distinctUntilChanged()
                .collectLatest { (tvLyrics, castVideo, companionOnly) ->
                    val prev = _state.value
                    _state.update {
                        it.copy(
                            tvLyricsEnabled = tvLyrics,
                            castVideoModeEnabled = castVideo,
                            companionDisplayOnly = companionOnly,
                        )
                    }
                    if (prev.tvLyricsEnabled != tvLyrics) {
                        castPlayback?.setCaptionsActive(tvLyrics)
                        castPlayback?.sendCustomMessage(
                            buildJsonObject {
                                put("type", "settings")
                                put("tvLyricsEnabled", tvLyrics)
                                put("offsetMs", musicLyricsOffsetMs)
                            }.toString(),
                        )
                    }
                    if (prev.castVideoModeEnabled != castVideo) {
                        if (_state.value.isCastingToChromecast && _state.value.activeSourceMode == CastSourceMode.MUSIC) {
                            musicPlayerLazy.get().state.value.takeIf { it.current != null }?.let { snap ->
                                loadMusicOnChromecast(snap, autoplay = snap.isPlaying)
                            }
                        } else if (_state.value.isTvDisplayRunning) {
                            publishActiveMediaForServer()
                        }
                    }
                    syncBrowserAudioMuteState()
                    pushStateToServer(force = true)
                }
        }
        scope.launch {
            sessionCoordinator.activeMediaSurface
                .collectLatest {
                    if (_state.value.isTvDisplayRunning) {
                        publishActiveMediaForServer()
                    }
                    pushStateToServer(force = true)
                }
        }
    }

    private fun syncBrowserAudioMuteState() {
        val st = _state.value
        val shouldMuteLocalPhone = !st.isCastingToChromecast &&
            st.isTvDisplayRunning &&
            !st.companionDisplayOnly
        musicPlayerLazy.get().setCastBrowserAudioMuted(shouldMuteLocalPhone)
        watchEngineLazy.get().setCastBrowserAudioMuted(shouldMuteLocalPhone)
    }

    private suspend fun ensureServerStarted(): CastStreamServer = serverMutex.withLock {
        streamServer?.let { existing ->
            val current = withContext(Dispatchers.IO) { CastStreamServer.findLanIpv4Address(context) }
            if (current == existing.address) return@withLock existing
            streamServer = null
            resetPublishedSlotCache()
            withContext(NonCancellable + Dispatchers.IO) { existing.stop() }
        }
        var created: CastStreamServer? = null
        try {
            val srv = withContext(Dispatchers.IO) {
                CastStreamServer.create(
                    context = context,
                    httpClient = okHttpClient,
                    onControlCommand = ::handleRemoteControlJson,
                    onClientCountChanged = { count ->
                        _state.update { it.copy(connectedTvClients = count) }
                    },
                ).also { created = it }
            }
            streamServer = srv
            if (_state.value.isTvDisplayRunning) {
                val link = srv.enableTv()
                _state.update { it.copy(tvDisplayUrl = link) }
            }
            return@withLock srv
        } catch (error: Exception) {
            withContext(NonCancellable + Dispatchers.IO) { created?.stop() }
            throw error
        }
    }

    private fun startSseHeartbeatIfNeeded() {
        if (sseHeartbeatJob?.isActive == true) return
        sseHeartbeatJob = scope.launch {
            while (isActive && (_state.value.isTvDisplayRunning || _state.value.isCastingToChromecast)) {
                pushStateToServer(force = false)
                delay(750L)
            }
        }
    }

    private fun stopServerAsync() {
        sseHeartbeatJob?.cancel()
        sseHeartbeatJob = null
        serverPrepareJob?.cancel()
        serverPrepareJob = null
        val previous = streamServer
        streamServer = null
        resetPublishedSlotCache()
        if (previous != null) {
            scope.launch(Dispatchers.IO) { previous.stop() }
        }
    }

    private fun resetPublishedSlotCache() {
        publishedMusicSlotKey = ""
        publishedMusicVideoSlotKey = ""
        publishedWatchSlotKey = ""
        publishedAudioUrl = null
        publishedVideoUrl = null
        publishedPairedAudioUrl = null
    }

    private fun trackKeyForMusic(state: MusicPlayerState): String =
        state.current?.let { it.videoId?.takeIf(String::isNotBlank) ?: "${it.artist}|${it.title}" }.orEmpty()

    companion object {
        private const val TAG = "CastHub"
    }
}
