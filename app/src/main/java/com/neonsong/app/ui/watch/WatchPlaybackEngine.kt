package com.neonsong.app.ui.watch

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.neonsong.app.BuildConfig
import com.neonsong.app.data.network.NetworkMonitor
import androidx.compose.runtime.Immutable
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultAllocator
import com.neonsong.app.data.music.InnerTubeTrafficGuard
import com.neonsong.app.data.watch.SponsorSegment
import com.neonsong.app.data.watch.WatchPlaybackSelection
import com.neonsong.app.data.watch.WatchPlaybackSourceSelector
import com.neonsong.app.data.watch.WatchQueueStore
import com.neonsong.app.data.watch.WatchStreamCache
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.data.watch.WatchVideoStream
import com.neonsong.app.data.watch.YouTubeWatchRepository
import com.neonsong.app.data.watch.withWatchResolutionDeadline
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.WatchPlaybackService
import com.neonsong.app.data.watch.WatchMetadata
import com.neonsong.app.util.cancellableRunCatching
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import javax.inject.Inject
import javax.inject.Singleton

internal fun canResumeWatch(positionMs: Long, durationMs: Long): Boolean =
    positionMs >= 10_000L && (durationMs <= 0L || positionMs < durationMs - 8_000L)

@Immutable
data class WatchEngineState(
    val videoId: String = "",
    val currentVideo: WatchVideoItem? = null,
    val loadState: WatchPlayerLoadState = WatchPlayerLoadState.Loading,
    val preferredQualityHeight: Int? = null,
    val preferredAudioTrackKey: String? = null,
    val playbackSpeed: Float = 1.0f,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val isLooping: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val hasRenderedFirstFrame: Boolean = false,
    val sponsorBlockEnabled: Boolean = true,
    val skippedSegmentBanner: SponsorSegment? = null,
    val playerError: String? = null,
) {
    val hasActiveVideo: Boolean
        get() = videoId.isNotBlank() && currentVideo != null
}

/**
 * Isolated app-scoped ExoPlayer engine for YouTube Watch videos.
 *
 * Keeps video/audio decoding, disk cache ([WatchStreamCache]), background screen-off playback
 * ([WatchPlaybackService]), auto-next queue transitions, and Watch Mini-Player state completely
 * independent from [MusicPlayer].
 */
@Singleton
@UnstableApi
class WatchPlaybackEngine @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: YouTubeWatchRepository,
    private val trafficGuard: InnerTubeTrafficGuard,
    private val streamCache: WatchStreamCache,
    private val queueStore: WatchQueueStore,
    private val sessionCoordinator: WatchSessionCoordinator,
    private val musicPlayer: dagger.Lazy<MusicPlayer>,
    private val networkMonitor: NetworkMonitor,
) {
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(WatchEngineState())
    val state: StateFlow<WatchEngineState> = _state.asStateFlow()

    @javax.inject.Inject
    internal lateinit var castHubLazy: dagger.Lazy<com.neonsong.app.playback.cast.CastHub>

    private fun castHubOrNull(): com.neonsong.app.playback.cast.CastHub? =
        if (this::castHubLazy.isInitialized) castHubLazy.get() else null

    private var castDeviceName: String? = null
    val isCasting: Boolean get() = !castDeviceName.isNullOrBlank()
    @Volatile private var castBrowserAudioMuted: Boolean = false
    private var castPlayheadPosMs: Long = 0L
    private var castPlayheadWallMs: Long = 0L
    private var castPlayheadMoving: Boolean = false
    private var castSeekTargetMs: Long = -1L
    private var castSeekAtElapsedMs: Long = 0L

    internal fun setCastBrowserAudioMuted(muted: Boolean) {
        engineScope.launch {
            castBrowserAudioMuted = muted
            if (!isCasting) {
                exoPlayerInstance?.volume = if (muted) 0f else 1f
            }
        }
    }

    internal fun prepareForCast(deviceName: String): WatchEngineState {
        castDeviceName = deviceName
        val cur = _state.value
        val now = SystemClock.elapsedRealtime()
        castPlayheadPosMs = cur.positionMs.coerceAtLeast(0L)
        castPlayheadWallMs = now
        castPlayheadMoving = cur.isPlaying && !cur.isBuffering
        castSeekTargetMs = -1L
        lookaheadJob?.cancel()
        exoPlayerInstance?.let { existing ->
            runCatching {
                existing.playWhenReady = false
                existing.stop()
                existing.clearMediaItems()
            }
        }
        startTickerIfNeeded()
        return cur
    }

    internal fun castBuffering(playing: Boolean) {
        castPlayheadMoving = false
        castPlayheadWallMs = SystemClock.elapsedRealtime()
        _state.update { it.copy(isPlaying = playing, isBuffering = true, playerError = null) }
    }

    internal fun castError(message: String) {
        castPlayheadMoving = false
        castPlayheadWallMs = SystemClock.elapsedRealtime()
        _state.update { it.copy(isPlaying = false, isBuffering = false, playerError = message) }
    }

    internal fun updateCastState(playing: Boolean, buffering: Boolean, positionMs: Long, durationMs: Long, speed: Float) {
        val now = SystemClock.elapsedRealtime()
        val safePos = positionMs.coerceAtLeast(0L)
        val seekSettling = castSeekTargetMs >= 0L && (now - castSeekAtElapsedMs <= 2_200L)
        val effectivePos = if (seekSettling && abs(safePos - castSeekTargetMs) > 600L) {
            castSeekTargetMs
        } else {
            if (seekSettling) castSeekTargetMs = -1L
            castPlayheadPosMs = safePos
            castPlayheadWallMs = now
            castPlayheadMoving = playing && !buffering
            safePos
        }
        _state.update {
            it.copy(
                isPlaying = playing,
                isBuffering = buffering,
                isEnded = false,
                playerError = null,
                positionMs = effectivePos,
                durationMs = durationMs.takeIf { ms -> ms > 0L } ?: it.durationMs,
                playbackSpeed = speed.takeIf { r -> r in 0.5f..2.0f } ?: it.playbackSpeed,
            )
        }
        sessionCoordinator.setWatchPlaybackBusy(playing || buffering)
    }

    internal fun castTrackEnded() {
        val cur = _state.value
        if (cur.isLooping) {
            castPlayheadPosMs = 0L
            castPlayheadWallMs = SystemClock.elapsedRealtime()
            _state.update { it.copy(positionMs = 0L, isEnded = false) }
            castHubOrNull()?.onWatchVideoSelected(_state.value)
        } else {
            val qs = queueStore.queueState.value
            if (qs.autoPlayNext && qs.hasNext && autoAdvancedFromEndedId != cur.videoId) {
                autoAdvancedFromEndedId = cur.videoId
                playNextInQueue()
            } else {
                castPlayheadMoving = false
                _state.update { it.copy(isPlaying = false, isBuffering = false, isEnded = true) }
            }
        }
    }

    internal fun finishCasting() {
        if (castDeviceName == null) return
        castDeviceName = null
        castPlayheadMoving = false
        castPlayheadWallMs = SystemClock.elapsedRealtime()
        _state.update { it.copy(isPlaying = false, isBuffering = false) }
        sessionCoordinator.setWatchPlaybackBusy(false)
    }

    private var exoPlayerInstance: ExoPlayer? = null
    private var loadJob: Job? = null
    private var prewarmNextJob: Job? = null
    private var lookaheadJob: Job? = null
    private var tickerJob: Job? = null
    private var musicObserverStarted = false
    private val autoRecoveryAttemptedVideoIds = mutableSetOf<String>()
    private val stallStepdownCountByVideoId = mutableMapOf<String, Int>()
    private val attemptedStallUrlsByVideoId = mutableMapOf<String, MutableSet<String>>()

    private val ignoredSponsorUuids = mutableSetOf<String>()
    private var lastSavedProgressAtMs = 0L
    private var lastLookaheadTriggerMs = 0L
    private var autoAdvancedFromEndedId: String? = null
    @Volatile
    private var loadedPlayerVideoId: String = ""

    @Volatile
    private var prefetchedNextForVideoId: String? = null

    private data class WatchTtffTrace(
        val videoId: String,
        val tapElapsedMs: Long,
        var resolveMs: Long = -1L,
        var resolvedAtMs: Long = 0L,
        var setMediaSourceMs: Long = -1L,
        var preparedAtMs: Long = 0L,
        var client: String = "unknown",
        var itag: String = "-",
        var res: String = "-",
        var hasVideo: Boolean = true,
        var completed: Boolean = false,
    )

    @Volatile
    private var activeTtffTrace: WatchTtffTrace? = null

    fun openVideo(
        videoId: String,
        title: String = "",
        channel: String = "",
        thumbnailUrl: String? = null,
        forceReload: Boolean = false,
    ) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return

        ensureMusicIsolationObserver()

        val cur = _state.value
        if (!forceReload && cur.videoId == cleanId && (cur.loadState is WatchPlayerLoadState.Ready || loadJob?.isActive == true)) {
            pauseMusicIfPlaying()
            sessionCoordinator.markWatchActivated(cleanId)
            return
        }

        loadVideoInternal(
            videoId = cleanId,
            title = title,
            channel = channel,
            thumbnailUrl = thumbnailUrl,
            forceRefresh = forceReload,
        )
    }

    fun reloadStreamFresh() {
        val cur = _state.value
        val vid = cur.videoId.takeIf(String::isNotBlank) ?: return
        loadVideoInternal(
            videoId = vid,
            title = cur.currentVideo?.title.orEmpty(),
            channel = cur.currentVideo?.channelName.orEmpty(),
            thumbnailUrl = cur.currentVideo?.thumbnailUrl,
            forceRefresh = true,
        )
    }

    val queueState = queueStore.queueState

    @androidx.annotation.MainThread
    fun getOrCreatePlayer(): ExoPlayer = getOrCreatePlayerOnMain()

    fun play() {
        engineScope.launch {
            pauseMusicIfPlaying()
            val cur = _state.value
            if (!cur.hasActiveVideo) return@launch
            sessionCoordinator.markWatchActivated(cur.videoId)
            if (isCasting) {
                castPlayheadMoving = true
                castPlayheadWallMs = SystemClock.elapsedRealtime()
                if (castHubOrNull()?.playWatchOnChromecast() == true) {
                    _state.update { it.copy(isPlaying = true, isEnded = false) }
                }
                return@launch
            }
            val player = getOrCreatePlayerOnMain()
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekToDefaultPosition()
            }
            if (player.playbackState == Player.STATE_IDLE && cur.loadState is WatchPlayerLoadState.Ready) {
                prepareSelectionOnPlayer(player, cur.videoId, cur.loadState.selection, seekToResume = false)
            }
            player.playWhenReady = true
            player.play()
            WatchPlaybackService.start(appContext)
        }
    }

    fun pause() {
        engineScope.launch {
            lookaheadJob?.cancel()
            if (isCasting) {
                castPlayheadMoving = false
                castPlayheadWallMs = SystemClock.elapsedRealtime()
                castHubOrNull()?.pauseChromecast()
                _state.update { it.copy(isPlaying = false, isBuffering = false) }
                return@launch
            }
            exoPlayerInstance?.pause()
        }
    }

    fun togglePlayPause() {
        if (isCasting) {
            if (_state.value.isPlaying || _state.value.isBuffering) pause() else play()
            return
        }
        val player = exoPlayerInstance
        if (player != null && (player.isPlaying || player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)) {
            pause()
        } else {
            play()
        }
    }

    fun seekTo(positionMs: Long) {
        engineScope.launch {
            lookaheadJob?.cancel()
            if (isCasting) {
                val dur = _state.value.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                val target = positionMs.coerceIn(0L, dur)
                val now = SystemClock.elapsedRealtime()
                castSeekTargetMs = target
                castSeekAtElapsedMs = now
                castPlayheadPosMs = target
                castPlayheadWallMs = now
                _state.update { it.copy(positionMs = target, isEnded = false) }
                castHubOrNull()?.seekChromecast(target)
                return@launch
            }
            val player = exoPlayerInstance ?: return@launch
            val duration = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
            val target = positionMs.coerceIn(0L, duration)
            player.seekTo(target)
            _state.update { it.copy(positionMs = target, isEnded = false) }
        }
    }

    fun seekBy(deltaMs: Long) {
        val curPos = if (isCasting) _state.value.positionMs else (exoPlayerInstance?.currentPosition ?: return)
        seekTo((curPos + deltaMs).coerceAtLeast(0L))
    }

    fun toggleLoop() {
        engineScope.launch {
            val nextLoop = !_state.value.isLooping
            _state.update { it.copy(isLooping = nextLoop) }
            exoPlayerInstance?.repeatMode = if (nextLoop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        engineScope.launch {
            _state.update { it.copy(playbackSpeed = clamped) }
            if (isCasting) {
                castHubOrNull()?.setChromecastSpeed(clamped)
            } else {
                exoPlayerInstance?.playbackParameters = PlaybackParameters(clamped)
            }
        }
    }

    fun toggleSponsorBlock() {
        _state.update { it.copy(sponsorBlockEnabled = !it.sponsorBlockEnabled, skippedSegmentBanner = null) }
    }

    fun dismissSkippedBanner() {
        _state.update { it.copy(skippedSegmentBanner = null) }
    }

    fun undoSponsorSkip() {
        val seg = _state.value.skippedSegmentBanner ?: return
        ignoredSponsorUuids += seg.uuid
        _state.update { it.copy(skippedSegmentBanner = null) }
        seekTo(seg.startMs)
    }

    fun selectQuality(height: Int?) {
        val cur = _state.value
        val ready = cur.loadState as? WatchPlayerLoadState.Ready ?: return
        val newSelection = WatchPlaybackSourceSelector.selectStreamsForQuality(
            bundle = ready.bundle,
            preferredHeight = height,
            preferMeteredAutoCap = isMeteredNetwork(),
            preferredAudioTrackKey = cur.preferredAudioTrackKey,
        )
        applyUpdatedSelection(
            ready = ready,
            newSelection = newSelection,
            videoId = cur.videoId,
            preferredHeight = height,
            preferredAudioTrackKey = cur.preferredAudioTrackKey,
        )
    }

    fun selectAudioTrack(trackKey: String?) {
        val cur = _state.value
        val ready = cur.loadState as? WatchPlayerLoadState.Ready ?: return
        val newSelection = WatchPlaybackSourceSelector.selectStreamsForQuality(
            bundle = ready.bundle,
            preferredHeight = cur.preferredQualityHeight,
            preferMeteredAutoCap = isMeteredNetwork(),
            preferredAudioTrackKey = trackKey,
        )
        applyUpdatedSelection(
            ready = ready,
            newSelection = newSelection,
            videoId = cur.videoId,
            preferredHeight = cur.preferredQualityHeight,
            preferredAudioTrackKey = trackKey,
        )
    }

    private fun applyUpdatedSelection(
        ready: WatchPlayerLoadState.Ready,
        newSelection: WatchPlaybackSelection,
        videoId: String,
        preferredHeight: Int?,
        preferredAudioTrackKey: String?,
    ) {
        _state.update {
            it.copy(
                preferredQualityHeight = preferredHeight,
                preferredAudioTrackKey = preferredAudioTrackKey,
                loadState = ready.copy(selection = newSelection, selectedHeight = preferredHeight),
                playerError = null,
            )
        }
        engineScope.launch {
            if (isCasting) {
                castHubOrNull()?.onWatchVideoSelected(_state.value)
                return@launch
            }
            val player = getOrCreatePlayerOnMain()
            val preservePos = player.currentPosition.coerceAtLeast(0L)
            val resumePlay = player.playWhenReady || player.isPlaying
            val mediaSource = streamCache.buildMediaSource(newSelection, videoId)
            loadedPlayerVideoId = videoId
            player.setMediaSource(mediaSource)
            player.seekToWatchStart(if (ready.bundle.isLive) 0L else preservePos)
            player.prepare()
            player.playWhenReady = resumePlay
        }
    }

    fun playNextInQueue(): Boolean {
        val next = queueStore.nextVideo() ?: return false
        val current = _state.value.videoId
        if (current.isNotBlank() && current != next.videoId) {
            persistCurrentPosition()
        }
        loadVideoInternal(
            videoId = next.videoId,
            title = next.title,
            channel = next.channelName,
            thumbnailUrl = next.thumbnailUrl,
            forceRefresh = false,
        )
        return true
    }

    fun playPreviousInQueue(): Boolean {
        val player = exoPlayerInstance
        val pos = if (isCasting) _state.value.positionMs else (player?.currentPosition ?: 0L)
        if (pos > 5_000L) {
            seekTo(0L)
            return true
        }
        val prev = queueStore.previousVideo() ?: return false
        persistCurrentPosition()
        loadVideoInternal(
            videoId = prev.videoId,
            title = prev.title,
            channel = prev.channelName,
            thumbnailUrl = prev.thumbnailUrl,
            forceRefresh = false,
        )
        return true
    }

    fun playQueueIndex(index: Int) {
        val item = queueStore.selectIndex(index) ?: return
        if (_state.value.videoId == item.videoId) return
        persistCurrentPosition()
        loadVideoInternal(
            videoId = item.videoId,
            title = item.title,
            channel = item.channelName,
            thumbnailUrl = item.thumbnailUrl,
            forceRefresh = false,
        )
    }

    fun stopAndClear() {
        loadJob?.cancel()
        prewarmNextJob?.cancel()
        lookaheadJob?.cancel()
        tickerJob?.cancel()
        persistCurrentPosition()
        loadedPlayerVideoId = ""
        streamCache.isActivePlaybackBuffering = false
        engineScope.launch {
            runCatching {
                exoPlayerInstance?.apply {
                    playWhenReady = false
                    stop()
                    clearMediaItems()
                }
            }
            WatchPlaybackService.stop(appContext)
            _state.value = WatchEngineState()
            val hasMusic = musicPlayer.get().chromeState.value.current != null
            sessionCoordinator.markWatchCleared(hasMusic)
        }
    }

    private fun loadVideoInternal(
        videoId: String,
        title: String,
        channel: String,
        thumbnailUrl: String?,
        forceRefresh: Boolean,
        recoveryErrorMessage: String? = null,
        excludeClients: Set<String> = emptySet(),
    ) {
        if (recoveryErrorMessage == null) {
            autoRecoveryAttemptedVideoIds.remove(videoId)
            stallStepdownCountByVideoId.remove(videoId)
            attemptedStallUrlsByVideoId.remove(videoId)
        }
        val prevVideoId = _state.value.videoId
        if (prevVideoId.isNotBlank() && prevVideoId != videoId && loadedPlayerVideoId == prevVideoId) {
            persistCurrentPosition()
        }

        loadJob?.cancel()
        prewarmNextJob?.cancel()
        lookaheadJob?.cancel()
        ignoredSponsorUuids.clear()
        autoAdvancedFromEndedId = null
        prefetchedNextForVideoId = null
        lastSavedProgressAtMs = 0L
        lastLookaheadTriggerMs = 0L
        activeTtffTrace = if (BuildConfig.DEBUG) {
            WatchTtffTrace(videoId = videoId, tapElapsedMs = SystemClock.elapsedRealtime())
        } else {
            null
        }
        val preferredHeightForLoad = _state.value.preferredQualityHeight
        val preferMeteredAutoCapForLoad = isMeteredNetwork()
        // Stop/clear old ExoPlayer media BEFORE switching _state.videoId so the ticker never writes
        // the previous video's position under the newly tapped video's ID.
        loadedPlayerVideoId = ""
        exoPlayerInstance?.let { existing ->
            runCatching {
                existing.playWhenReady = false
                existing.stop()
                existing.clearMediaItems()
            }
        }
        streamCache.isActivePlaybackBuffering = true

        pauseMusicIfPlaying()
        sessionCoordinator.markWatchActivated(videoId)
        sessionCoordinator.setWatchPlaybackBusy(true)

        val fallbackItem = WatchVideoItem(
            videoId = videoId,
            title = title.ifBlank { "Loading video…" },
            channelName = channel.ifBlank { "YouTube" },
            thumbnailUrl = thumbnailUrl ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
        )
        queueStore.syncCurrentVideo(fallbackItem)
        _state.update {
            it.copy(
                videoId = videoId,
                currentVideo = fallbackItem,
                loadState = WatchPlayerLoadState.Loading,
                preferredAudioTrackKey = null,
                isBuffering = true,
                isEnded = false,
                positionMs = 0L,
                durationMs = 0L,
                bufferedPositionMs = 0L,
                hasRenderedFirstFrame = false,
                skippedSegmentBanner = null,
                playerError = null,
            )
        }
        startTickerIfNeeded()
        WatchPlaybackService.start(appContext)

        loadJob = engineScope.launch {
            try {
                val entry = withWatchResolutionDeadline {
                    repository.fetchPlayableBundle(
                        videoId = videoId,
                        forceRefresh = forceRefresh,
                        excludeClients = excludeClients,
                        preferredHeight = preferredHeightForLoad,
                        preferMeteredAutoCap = preferMeteredAutoCapForLoad,
                    )
                }
                ensureActive()

                val resolveDoneAtMs = SystemClock.elapsedRealtime()
                val bundle = entry.current
                activeTtffTrace?.takeIf { it.videoId == videoId }?.apply {
                    resolveMs = (resolveDoneAtMs - tapElapsedMs).coerceAtLeast(0L)
                    resolvedAtMs = resolveDoneAtMs
                    client = bundle.resolvedClientName ?: "unknown"
                }
                val fullItem = WatchVideoItem(
                    videoId = bundle.videoId,
                    title = bundle.title.takeUnless { it == "YouTube Video" && title.isNotBlank() } ?: title,
                    channelName = bundle.channelName.takeUnless { it == "YouTube" && channel.isNotBlank() } ?: channel,
                    channelId = bundle.channelId,
                    channelAvatarUrl = bundle.channelAvatarUrl,
                    thumbnailUrl = bundle.thumbnailUrl ?: thumbnailUrl,
                    durationSeconds = (bundle.durationMs / 1000L).toInt().takeIf { it > 0 },
                    isLive = bundle.isLive,
                )
                queueStore.syncCurrentVideo(fullItem)
                if (bundle.relatedVideos.isNotEmpty()) {
                    queueStore.seedRelatedIfSingle(bundle.relatedVideos.take(12))
                }
                val selection = WatchPlaybackSourceSelector.selectStreamsForQuality(
                    bundle = bundle,
                    preferredHeight = preferredHeightForLoad,
                    preferMeteredAutoCap = preferMeteredAutoCapForLoad,
                    preferredAudioTrackKey = null,
                )
                if (selection.videoStream == null && selection.audioStream == null && selection.hlsUrl.isNullOrBlank()) {
                    streamCache.isActivePlaybackBuffering = false
                    val noStreamError = "No playable video stream found for this video."
                    _state.update {
                        it.copy(
                            currentVideo = fullItem,
                            loadState = WatchPlayerLoadState.Error(
                                recoveryErrorMessage?.let { sourceError -> "$sourceError; refresh failed: $noStreamError" }
                                    ?: noStreamError,
                            ),
                            playerError = recoveryErrorMessage,
                            isBuffering = false,
                        )
                    }
                    return@launch
                }

                val resolvedBundle = bundle.copy(
                    title = fullItem.title,
                    channelName = fullItem.channelName,
                )
                _state.update {
                    it.copy(
                        currentVideo = fullItem,
                        loadState = WatchPlayerLoadState.Ready(
                            bundle = resolvedBundle,
                            selection = selection,
                            selectedHeight = _state.value.preferredQualityHeight,
                        ),
                        preferredAudioTrackKey = selection.selectedAudioTrackKey,
                        durationMs = resolvedBundle.durationMs.coerceAtLeast(0L),
                    )
                }

                if (castHubOrNull()?.isChromecastActiveForWatch() == true || isCasting) {
                    val savedResume = if (bundle.isLive) 0L else repository.getResumePositionMs(videoId)
                    val validResume = canResumeWatch(savedResume, bundle.durationMs)
                    val startMs = if (validResume) savedResume else 0L
                    castPlayheadPosMs = startMs
                    castPlayheadWallMs = SystemClock.elapsedRealtime()
                    _state.update { it.copy(positionMs = startMs) }
                    castHubOrNull()?.onWatchVideoSelected(_state.value)
                } else {
                    val player = getOrCreatePlayerOnMain()
                    prepareSelectionOnPlayer(
                        player = player,
                        videoId = videoId,
                        selection = selection,
                        seekToResume = !bundle.isLive,
                        expectedDurationMs = bundle.durationMs,
                    )
                    player.playWhenReady = true
                    player.play()
                    castHubOrNull()?.takeIf { it.state.value.isTvDisplayRunning }?.onWatchVideoSelected(_state.value)
                }
                activeTtffTrace?.takeIf { it.videoId == videoId }?.apply {
                    val now = SystemClock.elapsedRealtime()
                    val base = if (resolvedAtMs > 0L) resolvedAtMs else tapElapsedMs
                    setMediaSourceMs = (now - base).coerceAtLeast(0L)
                    preparedAtMs = now
                    client = resolvedBundle.resolvedClientName ?: client
                    hasVideo = selection.videoStream != null || !selection.hlsUrl.isNullOrBlank()
                    val primaryUrl = selection.videoStream?.url ?: selection.audioStream?.url ?: selection.hlsUrl
                    itag = runCatching {
                        primaryUrl?.let { Uri.parse(it).getQueryParameter("itag") }
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "-"
                    res = selection.qualityLabel
                }
                withContext(Dispatchers.IO) {
                    cancellableRunCatching { repository.recordWatchHistory(fullItem) }
                        .onFailure { Log.w("WatchPlaybackEngine", "Could not save Watch history", it) }
                }
                entry.enrich { metadata ->
                    val current = _state.value
                    val enriched = current.withMetadata(videoId, metadata)
                    if (enriched === current) return@enrich
                    _state.value = enriched
                    enriched.currentVideo?.let { queueStore.syncCurrentVideo(it) }
                    val related = metadata.next?.relatedVideos.orEmpty()
                    if (related.isNotEmpty()) queueStore.seedRelatedIfSingle(related.take(12))
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                streamCache.isActivePlaybackBuffering = false
                sessionCoordinator.setWatchPlaybackBusy(false)
                val loadError = e.message ?: "Failed to load video stream."
                _state.update {
                    it.copy(
                        loadState = WatchPlayerLoadState.Error(
                            recoveryErrorMessage?.let { sourceError -> "$sourceError; stream refresh failed: $loadError" }
                                ?: loadError,
                        ),
                        playerError = recoveryErrorMessage,
                        isBuffering = false,
                    )
                }
            }
        }
    }

    private fun prepareSelectionOnPlayer(
        player: ExoPlayer,
        videoId: String,
        selection: WatchPlaybackSelection,
        seekToResume: Boolean,
        expectedDurationMs: Long = 0L,
    ) {
        val mediaSource = streamCache.buildMediaSource(selection, videoId)
        loadedPlayerVideoId = videoId
        player.setMediaSource(mediaSource)
        player.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
        player.repeatMode = if (_state.value.isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        val savedResume = if (seekToResume) repository.getResumePositionMs(videoId) else 0L
        val validResume = canResumeWatch(savedResume, expectedDurationMs)
        val resumeMs = if (validResume) savedResume else 0L
        player.seekToWatchStart(resumeMs)
        _state.update { it.copy(positionMs = resumeMs) }
        player.prepare()
    }

    private fun scheduleNextQueuePrewarm(expectedCurrentVideoId: String) {
        if (!trafficGuard.shouldAllowLowPriorityWork()) return
        prewarmNextJob?.cancel()
        val next = queueStore.queueState.value.let { qs ->
            qs.items.getOrNull(qs.currentIndex + 1)
        } ?: return
        if (next.videoId == expectedCurrentVideoId) return
        val metered = isMeteredNetwork()
        val preferredHeight = _state.value.preferredQualityHeight
        val preferredAudioKey = _state.value.preferredAudioTrackKey
        prewarmNextJob = engineScope.launch(Dispatchers.IO) {
            val bundle = cancellableRunCatching { repository.prefetchVideoBundle(next.videoId) }.getOrNull()
                ?: return@launch
            val selection = WatchPlaybackSourceSelector.selectStreamsForQuality(
                bundle = bundle,
                preferredHeight = preferredHeight,
                preferMeteredAutoCap = metered,
                preferredAudioTrackKey = preferredAudioKey,
            )
            val maxVideoBytes = if (metered) NEXT_PREWARM_VIDEO_CELLULAR_BYTES else NEXT_PREWARM_VIDEO_WIFI_BYTES
            val maxAudioBytes = if (metered) NEXT_PREWARM_AUDIO_CELLULAR_BYTES else NEXT_PREWARM_AUDIO_WIFI_BYTES
            cancellableRunCatching {
                streamCache.prewarmSelection(
                    videoId = next.videoId,
                    selection = selection,
                    maxVideoBytes = maxVideoBytes,
                    maxAudioBytes = maxAudioBytes,
                )
            }
        }
    }

    private fun getOrCreatePlayerOnMain(): ExoPlayer {
        exoPlayerInstance?.let { return it }

        val renderersFactory = DefaultRenderersFactory(appContext)
            .setEnableDecoderFallback(true)
        // Fast-start tuning: 600ms startup buffer + 1.5s rebuffer recovery for near-instant TTFF,
        // while 15s-45s ahead buffer + 12s back buffer keep scrubbing & switching smooth.
        val loadControl = buildWatchLoadControl()
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val created = ExoPlayer.Builder(appContext, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setHandleAudioBecomingNoisy(true)
            .build()
        if (castBrowserAudioMuted) created.volume = 0f

        created.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    pauseMusicIfPlaying()
                    sessionCoordinator.markWatchActivated(_state.value.videoId)
                }
                sessionCoordinator.setWatchPlaybackBusy(isPlaying || _state.value.isBuffering)
                _state.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val cur = _state.value
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        streamCache.isActivePlaybackBuffering = true
                        sessionCoordinator.setWatchPlaybackBusy(true)
                        _state.update { it.copy(isBuffering = true, isEnded = false) }
                    }
                    Player.STATE_READY -> {
                        streamCache.isActivePlaybackBuffering = false
                        sessionCoordinator.setWatchPlaybackBusy(created.playWhenReady || created.isPlaying)
                        logTtffIfReadyFallback(cur.videoId)
                        _state.update {
                            it.copy(
                                isBuffering = false,
                                isEnded = false,
                                playerError = null,
                                durationMs = created.duration.takeIf { d -> d > 0L } ?: it.durationMs,
                            )
                        }
                    }
                    Player.STATE_ENDED -> {
                        streamCache.isActivePlaybackBuffering = false
                        sessionCoordinator.setWatchPlaybackBusy(false)
                        if (loadedPlayerVideoId != cur.videoId) return
                        _state.update { it.copy(isBuffering = false, isEnded = true, isPlaying = false) }
                        if (cur.videoId.isNotBlank() && created.duration > 0L) {
                            repository.savePlaybackProgress(cur.videoId, created.duration, created.duration)
                        }
                        val qs = queueStore.queueState.value
                        if (!cur.isLooping && qs.autoPlayNext && qs.hasNext && autoAdvancedFromEndedId != cur.videoId) {
                            autoAdvancedFromEndedId = cur.videoId
                            playNextInQueue()
                        }
                    }
                    else -> Unit
                }
            }

            override fun onRenderedFirstFrame() {
                logTtffFirstFrame(_state.value.videoId)
                _state.update { it.copy(hasRenderedFirstFrame = true) }
            }

            override fun onPlayerError(error: PlaybackException) {
                sessionCoordinator.setWatchPlaybackBusy(false)
                val videoId = _state.value.videoId
                Log.e(
                    "WatchPlaybackEngine",
                    "Playback error code=${error.errorCodeName} videoId=$videoId",
                    error,
                )
                if (videoId.isBlank() || loadedPlayerVideoId != videoId) return

                val rootCause = generateSequence<Throwable>(error) { it.cause }.lastOrNull() ?: error
                val causeDescription = rootCause.message?.takeIf { it.isNotBlank() }
                    ?: rootCause::class.simpleName?.takeIf { it.isNotBlank() }
                    ?: error.errorCodeName
                val detailedError = "Source error (${causeDescription.take(180)})"

                if (!autoRecoveryAttemptedVideoIds.add(videoId)) {
                    _state.update {
                        if (it.videoId != videoId) it else it.copy(playerError = detailedError, isBuffering = false)
                    }
                    return
                }

                _state.update { it.copy(playerError = null, isBuffering = true) }
                engineScope.launch {
                    try {
                        recoverFromPlaybackError(videoId, error, detailedError)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (recoveryError: Exception) {
                        val recoveryDetail = recoveryError.message?.takeIf { it.isNotBlank() }
                            ?: recoveryError::class.simpleName
                            ?: "unknown recovery error"
                        showPlaybackError(videoId, "$detailedError; recovery failed ($recoveryDetail)")
                    }
                }
            }
        })

        exoPlayerInstance = created
        return created
    }

    private suspend fun recoverFromPlaybackError(
        videoId: String,
        error: PlaybackException,
        detailedError: String,
    ) {
        val ready = (_state.value.loadState as? WatchPlayerLoadState.Ready)
            ?.takeIf { _state.value.videoId == videoId }
        if (loadedPlayerVideoId != videoId || _state.value.videoId != videoId) return
        if (exoPlayerInstance?.recoverExpiredLiveWindow(ready?.bundle?.isLive == true, error.errorCode) == true) return
        val failedSelection = ready?.selection
        val fallbackSelection = ready?.let(::findFallbackSelection)
        val cacheFailure = isCacheFailure(error)
        val forbiddenFailure = isForbiddenFailure(error)
        val canRefreshStream = !trafficGuard.isRateLimited() && !isRateLimitFailure(error)

        if (forbiddenFailure && !canRefreshStream) {
            showPlaybackError(videoId, detailedError)
            return
        }
        if (!forbiddenFailure && fallbackSelection == null && !cacheFailure) {
            showPlaybackError(videoId, detailedError)
            return
        }

        if (failedSelection != null) {
            withContext(Dispatchers.IO) {
                runCatching { streamCache.evictKeysForSelection(videoId, failedSelection) }
            }
        }

        if (_state.value.videoId != videoId) return
        if (forbiddenFailure) {
            val current = _state.value
            val item = current.currentVideo
            val failedClient = ready?.bundle?.resolvedClientName
            repository.recordClientForbidden(failedClient)
            loadVideoInternal(
                videoId = videoId,
                title = item?.title.orEmpty(),
                channel = item?.channelName.orEmpty(),
                thumbnailUrl = item?.thumbnailUrl,
                forceRefresh = true,
                recoveryErrorMessage = detailedError,
                excludeClients = setOfNotNull(failedClient),
            )
            return
        }

        if (fallbackSelection != null) {
            val readyForFallback = checkNotNull(ready)
            val player = getOrCreatePlayerOnMain()
            val positionMs = player.currentPosition.coerceAtLeast(0L)
            val shouldResume = player.playWhenReady || player.isPlaying
            val updatedReady = readyForFallback.copy(
                selection = fallbackSelection,
                selectedHeight = fallbackSelection.videoStream?.height ?: readyForFallback.selectedHeight,
            )
            _state.update {
                if (it.videoId != videoId) it else it.copy(
                    loadState = updatedReady,
                    preferredAudioTrackKey = fallbackSelection.selectedAudioTrackKey,
                    playerError = null,
                    isBuffering = true,
                )
            }
            val mediaSource = streamCache.buildMediaSource(fallbackSelection, videoId)
            loadedPlayerVideoId = videoId
            player.setMediaSource(mediaSource)
            player.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
            player.repeatMode = if (_state.value.isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            if (!readyForFallback.bundle.isLive) {
                player.seekTo(positionMs)
            }
            player.prepare()
            player.playWhenReady = shouldResume
            if (shouldResume) player.play()
            return
        }

        if (cacheFailure && canRefreshStream) {
            val current = _state.value
            val item = current.currentVideo
            loadVideoInternal(
                videoId = videoId,
                title = item?.title.orEmpty(),
                channel = item?.channelName.orEmpty(),
                thumbnailUrl = item?.thumbnailUrl,
                forceRefresh = true,
                recoveryErrorMessage = detailedError,
            )
            return
        }

        showPlaybackError(videoId, detailedError)
    }

    private fun recoverFromBufferingStall(
        videoId: String,
        ready: WatchPlayerLoadState.Ready,
        positionMs: Long,
    ) {
        if (_state.value.videoId != videoId || loadedPlayerVideoId != videoId) return
        val player = exoPlayerInstance ?: return
        val stepdownCount = stallStepdownCountByVideoId[videoId] ?: 0
        val excludedUrls = attemptedStallUrlsByVideoId.getOrPut(videoId) { mutableSetOf() }
        ready.selection.videoStream?.url?.let { excludedUrls += it }
        val stepdownSelection = if (stepdownCount < 2) {
            findStallStepdownSelection(ready, excludedUrls)
        } else {
            null
        }
        if (stepdownSelection != null) {
            stallStepdownCountByVideoId[videoId] = stepdownCount + 1
            stepdownSelection.videoStream?.url?.let { excludedUrls += it }
            Log.w(
                "WatchPlaybackEngine",
                "Stall detected at ${positionMs}ms for $videoId; stepping down to ${stepdownSelection.qualityLabel} (attempt=${stepdownCount + 1})",
            )
            lookaheadJob?.cancel()
            val shouldResume = player.playWhenReady || player.isPlaying
            val updatedReady = ready.copy(
                selection = stepdownSelection,
                selectedHeight = stepdownSelection.videoStream?.height ?: ready.selectedHeight,
            )
            _state.update {
                if (it.videoId != videoId) it else it.copy(
                    loadState = updatedReady,
                    preferredAudioTrackKey = stepdownSelection.selectedAudioTrackKey,
                    playerError = null,
                    isBuffering = true,
                )
            }
            val mediaSource = streamCache.buildMediaSource(stepdownSelection, videoId)
            loadedPlayerVideoId = videoId
            player.setMediaSource(mediaSource)
            player.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
            player.repeatMode = if (_state.value.isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            if (!ready.bundle.isLive) player.seekTo(positionMs.coerceAtLeast(0L))
            player.prepare()
            player.playWhenReady = shouldResume
            if (shouldResume) player.play()
            return
        }
        if (!trafficGuard.isRateLimited()) {
            Log.w("WatchPlaybackEngine", "Mid-playback stall at ${positionMs}ms for $videoId; refreshing stream URLs")
            val current = _state.value
            val item = current.currentVideo
            lookaheadJob?.cancel()
            streamCache.evictKeysForSelection(videoId, ready.selection)
            loadVideoInternal(
                videoId = videoId,
                title = item?.title.orEmpty(),
                channel = item?.channelName.orEmpty(),
                thumbnailUrl = item?.thumbnailUrl,
                forceRefresh = true,
            )
        }
    }

    private fun findStallStepdownSelection(
        ready: WatchPlayerLoadState.Ready,
        excludedUrls: Set<String>,
    ): WatchPlaybackSelection? {
        val bundle = ready.bundle
        val current = ready.selection
        val candidateVideo = selectStallStepdownVideo(
            currentVideo = current.videoStream,
            candidates = bundle.videoStreams,
            hasAudioStreams = bundle.audioStreams.isNotEmpty(),
            excludedUrls = excludedUrls,
        )
        if (candidateVideo != null) {
            return WatchPlaybackSourceSelector.selectStreamsForQuality(
                bundle = bundle.copy(videoStreams = listOf(candidateVideo)),
                preferredHeight = candidateVideo.height,
                preferMeteredAutoCap = isMeteredNetwork(),
                preferredAudioTrackKey = current.selectedAudioTrackKey,
            )
        }
        return findFallbackSelection(ready)
    }

    private fun findFallbackSelection(ready: WatchPlayerLoadState.Ready): WatchPlaybackSelection? {
        val bundle = ready.bundle
        val current = ready.selection
        val currentVideo = current.videoStream
        val currentAudio = current.audioStream
        val currentHeight = currentVideo?.height
        val candidateVideo = bundle.videoStreams
            .asSequence()
            .filter { it.url != currentVideo?.url }
            .filter { !it.isVideoOnly || bundle.audioStreams.isNotEmpty() }
            .sortedWith(
                compareBy<WatchVideoStream> {
                    if (currentVideo?.isVideoOnly == true && !it.isVideoOnly) 0 else 1
                }.thenBy {
                    if (currentVideo != null && it.codecLabel != currentVideo.codecLabel) 0 else 1
                }.thenBy {
                    if (currentHeight != null && it.height != null) {
                        abs(it.height - currentHeight)
                    } else {
                        0
                    }
                }.thenByDescending { codecFallbackPriority(it.codecLabel) }
                    .thenByDescending { it.bitrate },
            )
            .firstOrNull()

        if (candidateVideo != null) {
            return WatchPlaybackSourceSelector.selectStreamsForQuality(
                bundle = bundle.copy(videoStreams = listOf(candidateVideo)),
                preferredHeight = candidateVideo.height,
                preferMeteredAutoCap = isMeteredNetwork(),
                preferredAudioTrackKey = current.selectedAudioTrackKey,
            )
        }

        val candidateAudio = bundle.audioStreams.firstOrNull { it.url != currentAudio?.url }
        if (candidateAudio != null && (currentVideo == null || currentVideo.isVideoOnly)) {
            if (currentVideo == null) {
                return WatchPlaybackSelection(
                    videoStream = null,
                    audioStream = candidateAudio,
                    hlsUrl = null,
                    selectedAudioTrackKey = candidateAudio.trackKey,
                )
            }
            return WatchPlaybackSourceSelector.selectStreamsForQuality(
                bundle = bundle.copy(
                    videoStreams = listOf(currentVideo),
                    audioStreams = listOf(candidateAudio),
                ),
                preferredHeight = currentVideo.height,
                preferMeteredAutoCap = isMeteredNetwork(),
                preferredAudioTrackKey = candidateAudio.trackKey,
            )
        }

        if (current.videoStream != null && !bundle.hlsUrl.isNullOrBlank()) {
            return WatchPlaybackSelection(
                videoStream = null,
                audioStream = null,
                hlsUrl = bundle.hlsUrl,
                selectedAudioTrackKey = null,
            )
        }
        return null
    }

    private fun codecFallbackPriority(codecLabel: String): Int = when (codecLabel) {
        "H.264" -> 4
        "VP9" -> 3
        "HEVC" -> 2
        "HD" -> 1
        else -> 0
    }

    private fun isCacheFailure(error: PlaybackException): Boolean =
        generateSequence<Throwable>(error) { it.cause }.any { cause ->
            cause::class.simpleName.orEmpty().contains("cache", ignoreCase = true) ||
                cause.message.orEmpty().contains("cache", ignoreCase = true)
        }

    private fun isForbiddenFailure(error: PlaybackException): Boolean =
        generateSequence<Throwable>(error) { it.cause }
            .any { Regex("\\b403\\b").containsMatchIn(it.message.orEmpty()) }

    private fun isRateLimitFailure(error: PlaybackException): Boolean =
        generateSequence<Throwable>(error) { it.cause }.any { cause ->
            val text = "${cause::class.simpleName.orEmpty()} ${cause.message.orEmpty()}"
            Regex("\\b429\\b|rate.?limit|cooldown|too many requests", RegexOption.IGNORE_CASE)
                .containsMatchIn(text)
        }

    private fun showPlaybackError(videoId: String, detailedError: String) {
        _state.update {
            if (it.videoId != videoId) it else it.copy(
                playerError = detailedError,
                isBuffering = false,
            )
        }
        streamCache.isActivePlaybackBuffering = false
    }

    private fun startTickerIfNeeded() {
        if (tickerJob?.isActive == true) return
        tickerJob = engineScope.launch {
            var stallTrackId = ""
            var lastPosMs = -1L
            var lastBufMs = -1L
            var bufferingStallMs = 0L
            while (true) {
                val cur = _state.value
                if (isCasting && cur.hasActiveVideo) {
                    val now = SystemClock.elapsedRealtime()
                    val moving = cur.isPlaying && !cur.isBuffering
                    val seekSettling = castSeekTargetMs >= 0L && (now - castSeekAtElapsedMs <= 2_200L)
                    val nextPos = when {
                        seekSettling -> castSeekTargetMs
                        moving -> {
                            if (!castPlayheadMoving) {
                                castPlayheadWallMs = now
                                castPlayheadMoving = true
                            }
                            val delta = ((now - castPlayheadWallMs).coerceAtLeast(0L) * cur.playbackSpeed).toLong()
                            val raw = castPlayheadPosMs + delta
                            if (cur.durationMs > 0L) raw.coerceAtMost(cur.durationMs) else raw
                        }
                        else -> {
                            if (castPlayheadMoving) {
                                val delta = ((now - castPlayheadWallMs).coerceAtLeast(0L) * cur.playbackSpeed).toLong()
                                castPlayheadPosMs += delta
                                castPlayheadMoving = false
                            }
                            castPlayheadWallMs = now
                            castPlayheadPosMs
                        }
                    }
                    if (nextPos != cur.positionMs) {
                        _state.update { it.copy(positionMs = nextPos) }
                    }
                    castHubOrNull()?.onWatchStateUpdated(_state.value)
                    delay(120L)
                    continue
                }
                val player = exoPlayerInstance
                val ready = cur.loadState as? WatchPlayerLoadState.Ready
                if (cur.hasActiveVideo && player != null && ready != null && loadedPlayerVideoId == cur.videoId) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = player.duration.takeIf { it > 0L } ?: cur.durationMs
                    val buf = player.bufferedPosition.coerceAtLeast(0L)
                    val bufferingNow = player.playbackState == Player.STATE_BUFFERING
                    streamCache.isActivePlaybackBuffering = bufferingNow
                    if (bufferingNow) {
                        lookaheadJob?.cancel()
                    }
                    _state.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = dur,
                            bufferedPositionMs = buf,
                            isPlaying = player.isPlaying,
                            isBuffering = bufferingNow,
                        )
                    }

                    if (stallTrackId != cur.videoId) {
                        stallTrackId = cur.videoId
                        lastPosMs = pos
                        lastBufMs = buf
                        bufferingStallMs = 0L
                    }
                    if (player.playWhenReady && bufferingNow && pos == lastPosMs && buf <= lastBufMs + 250L) {
                        bufferingStallMs += 400L
                    } else {
                        lastPosMs = pos
                        lastBufMs = buf
                        bufferingStallMs = 0L
                    }
                    if (bufferingStallMs >= WATCH_BUFFER_STALL_RECOVERY_MS) {
                        bufferingStallMs = 0L
                        recoverFromBufferingStall(cur.videoId, ready, pos)
                    }

                    if (cur.sponsorBlockEnabled && player.isPlaying) {
                        val match = WatchPlaybackSourceSelector.findActiveSponsorSegment(
                            positionMs = pos,
                            segments = ready.bundle.sponsorSegments,
                            ignoredSegmentUuids = ignoredSponsorUuids,
                        )
                        if (match != null) {
                            ignoredSponsorUuids += match.uuid
                            _state.update { it.copy(skippedSegmentBanner = match) }
                            player.seekTo(match.endMs)
                        }
                    }

                    val now = System.currentTimeMillis()
                    if (player.isPlaying && dur > 0L && now - lastSavedProgressAtMs >= 2_500L) {
                        lastSavedProgressAtMs = now
                        repository.savePlaybackProgress(cur.videoId, pos, dur)
                    }
                    val bufferedAheadMs = (buf - pos).coerceAtLeast(0L)
                    if (player.isPlaying &&
                        !bufferingNow &&
                        !ready.bundle.isLive &&
                        dur > 0L &&
                        lookaheadJob?.isActive != true
                    ) {
                        val elapsed = SystemClock.elapsedRealtime()
                        if (elapsed - lastLookaheadTriggerMs >= WATCH_LOOKAHEAD_POLL_MS) {
                            lastLookaheadTriggerMs = elapsed
                            val metered = isMeteredNetwork()
                            lookaheadJob = engineScope.launch(Dispatchers.IO) {
                                cancellableRunCatching {
                                    streamCache.prefetchLookaheadForActive(
                                        videoId = cur.videoId,
                                        selection = ready.selection,
                                        positionMs = pos,
                                        metered = metered,
                                    )
                                }
                            }
                        }
                    }
                    if (player.isPlaying &&
                        !bufferingNow &&
                        !ready.bundle.isLive &&
                        dur > 15_000L &&
                        pos >= WATCH_EARLY_PREWARM_PLAYED_MS &&
                        bufferedAheadMs >= WATCH_EARLY_PREWARM_BUFFER_MS &&
                        prefetchedNextForVideoId != cur.videoId
                    ) {
                        prefetchedNextForVideoId = cur.videoId
                        scheduleNextQueuePrewarm(cur.videoId)
                    }
                    castHubOrNull()?.takeIf { it.state.value.isTvDisplayRunning }?.onWatchStateUpdated(_state.value)
                }
                delay(400L)
            }
        }
    }

    private fun isMeteredNetwork(): Boolean {
        if (networkMonitor.isOnCellular()) return true
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        return runCatching { cm?.isActiveNetworkMetered == true }.getOrDefault(false)
    }

    private fun logTtffIfReadyFallback(videoId: String) {
        val trace = activeTtffTrace ?: return
        if (trace.hasVideo || trace.completed || trace.videoId != videoId) return
        logTtffFirstFrame(videoId)
    }

    private fun logTtffFirstFrame(videoId: String) {
        if (!BuildConfig.DEBUG) return
        val trace = activeTtffTrace ?: return
        if (trace.completed || trace.videoId != videoId) return
        trace.completed = true
        val now = SystemClock.elapsedRealtime()
        val firstFrameMs = if (trace.preparedAtMs > 0L) (now - trace.preparedAtMs).coerceAtLeast(0L) else 0L
        val totalMs = (now - trace.tapElapsedMs).coerceAtLeast(0L)
        Log.i(
            "WatchTTFF",
            "tap -> resolveMs=${trace.resolveMs} -> setMediaSourceMs=${trace.setMediaSourceMs} -> " +
                "firstFrameMs=$firstFrameMs (totalMs=$totalMs, videoId=${trace.videoId}, " +
                "client=${trace.client}, itag=${trace.itag}, res=${trace.res})",
        )
    }

    internal companion object {
        internal const val WATCH_MIN_BUFFER_MS = 15_000
        internal const val WATCH_MAX_BUFFER_MS = 45_000
        internal const val WATCH_BUFFER_FOR_PLAYBACK_MS = 600
        internal const val WATCH_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 1_500
        internal const val WATCH_BACK_BUFFER_MS = 12_000
        internal const val WATCH_BUFFER_STALL_RECOVERY_MS = 6_500L
        private const val WATCH_LOOKAHEAD_POLL_MS = 2_000L
        private const val WATCH_EARLY_PREWARM_PLAYED_MS = 8_000L
        private const val WATCH_EARLY_PREWARM_BUFFER_MS = 8_000L
        private const val NEXT_PREWARM_VIDEO_WIFI_BYTES = 512L * 1024L
        private const val NEXT_PREWARM_AUDIO_WIFI_BYTES = 192L * 1024L
        private const val NEXT_PREWARM_VIDEO_CELLULAR_BYTES = 256L * 1024L
        private const val NEXT_PREWARM_AUDIO_CELLULAR_BYTES = 128L * 1024L

        internal fun selectStallStepdownVideo(
            currentVideo: WatchVideoStream?,
            candidates: List<WatchVideoStream>,
            hasAudioStreams: Boolean,
            excludedUrls: Set<String> = emptySet(),
        ): WatchVideoStream? {
            val eligible = candidates.filter {
                it.url != currentVideo?.url &&
                    it.url !in excludedUrls &&
                    (!it.isVideoOnly || hasAudioStreams)
            }
            if (eligible.isEmpty()) return null
            if (currentVideo == null) {
                return eligible.minByOrNull { it.bitrate }
            }
            val currentHeight = currentVideo.height ?: Int.MAX_VALUE
            val lowerThroughput = eligible.filter { candidate ->
                val candHeight = candidate.height ?: 0
                candHeight <= currentHeight && (
                    candidate.bitrate < currentVideo.bitrate ||
                        (currentVideo.fps > 30 && candHeight == currentHeight && candidate.fps <= 30)
                    )
            }
            val pool = lowerThroughput.ifEmpty { eligible }
            return pool.sortedWith(
                compareBy<WatchVideoStream> {
                    if (currentVideo.fps > 30 && it.height == currentHeight && it.fps <= 30) 0 else 1
                }.thenBy {
                    if ((it.height ?: 0) >= 360) 0 else 1
                }.thenByDescending { it.height ?: 0 }
                    .thenBy { it.fps }
                    .thenByDescending { it.bitrate },
            ).firstOrNull()
        }

        internal fun buildWatchLoadControl(): DefaultLoadControl =
            DefaultLoadControl.Builder()
                .setAllocator(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
                .setBufferDurationsMs(
                    WATCH_MIN_BUFFER_MS,
                    WATCH_MAX_BUFFER_MS,
                    WATCH_BUFFER_FOR_PLAYBACK_MS,
                    WATCH_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                )
                .setBackBuffer(WATCH_BACK_BUFFER_MS, true)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
    }

    private fun persistCurrentPosition() {
        val vid = _state.value.videoId.takeIf(String::isNotBlank) ?: return
        if (loadedPlayerVideoId != vid || _state.value.loadState !is WatchPlayerLoadState.Ready) return
        val player = exoPlayerInstance ?: return
        if (player.duration > 0L) {
            repository.savePlaybackProgress(vid, player.currentPosition, player.duration)
        }
    }

    private fun pauseMusicIfPlaying() {
        runCatching {
            val mp = musicPlayer.get()
            if (mp.chromeState.value.isPlaying) {
                mp.pause()
            }
        }
    }

    private fun ensureMusicIsolationObserver() {
        if (musicObserverStarted) return
        musicObserverStarted = true
        engineScope.launch {
            var prevPlaying = musicPlayer.get().chromeState.value.isPlaying
            musicPlayer.get().chromeState
                .map { it.isPlaying to it.current?.videoId }
                .distinctUntilChanged()
                .collect { (isPlayingNow, _) ->
                    if (isPlayingNow && !prevPlaying) {
                        sessionCoordinator.markMusicActivated()
                        if (_state.value.isPlaying) {
                            exoPlayerInstance?.pause()
                        }
                    }
                    prevPlaying = isPlayingNow
                }
        }
    }
}

internal fun Player.seekToWatchStart(resumeMs: Long) {
    if (resumeMs > 0L) seekTo(resumeMs) else seekToDefaultPosition()
}

internal fun Player.recoverExpiredLiveWindow(isLive: Boolean, errorCode: Int): Boolean {
    if (!isLive || errorCode != PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) return false
    seekToDefaultPosition()
    prepare()
    return true
}

internal fun WatchEngineState.withMetadata(expectedId: String, metadata: WatchMetadata): WatchEngineState {
    val ready = loadState as? WatchPlayerLoadState.Ready ?: return this
    if (videoId != expectedId) return this
    val updated = metadata.merge(ready.bundle)
    if (updated == ready.bundle) return this
    val item = currentVideo?.copy(
        title = updated.title,
        channelName = updated.channelName,
        channelId = updated.channelId ?: currentVideo.channelId,
        channelAvatarUrl = updated.channelAvatarUrl ?: currentVideo.channelAvatarUrl,
    )
    return copy(currentVideo = item, loadState = ready.copy(bundle = updated))
}
