package com.neonsong.app.ui.watch

import androidx.annotation.MainThread
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.neonsong.app.data.watch.SponsorSegment
import com.neonsong.app.data.watch.WatchChannelSummary
import com.neonsong.app.data.watch.WatchCommentsPage
import com.neonsong.app.data.watch.WatchLikeStatus
import com.neonsong.app.data.watch.WatchPlaybackSelection
import com.neonsong.app.data.watch.WatchQueueState
import com.neonsong.app.data.watch.WatchQueueStore
import com.neonsong.app.data.watch.WatchStreamBundle
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.data.watch.YouTubeWatchRepository
import com.neonsong.app.util.cancellableRunCatching
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface WatchPlayerLoadState {
    data object Loading : WatchPlayerLoadState
    data class Ready(
        val bundle: WatchStreamBundle,
        val selection: WatchPlaybackSelection,
        val selectedHeight: Int? = null,
    ) : WatchPlayerLoadState
    data class Error(val message: String) : WatchPlayerLoadState
}

@Immutable
data class WatchPlayerUiState(
    val activeVideoId: String = "",
    val initialTitle: String = "",
    val initialChannel: String = "",
    val initialThumbnailUrl: String? = null,
    val loadState: WatchPlayerLoadState = WatchPlayerLoadState.Loading,
    val preferredQualityHeight: Int? = null,
    val preferredAudioTrackKey: String? = null,
    val likeStatus: WatchLikeStatus = WatchLikeStatus.NONE,
    val isSubscribed: Boolean = false,
    val isWatchLater: Boolean = false,
    val commentsPage: WatchCommentsPage? = null,
    val commentsError: String? = null,
    val isCommentsLoading: Boolean = false,
    val isCommentsLoadingMore: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val isLooping: Boolean = false,
    val sponsorBlockEnabled: Boolean = true,
    val skippedSegmentBanner: SponsorSegment? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val hasRenderedFirstFrame: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val playerError: String? = null,
    val canStepBack: Boolean = false,
    val toastMessage: String? = null,
) {
    val isInWatchLater: Boolean get() = isWatchLater
}

private data class WatchPlayerMetaState(
    val likeStatus: WatchLikeStatus = WatchLikeStatus.NONE,
    val isSubscribed: Boolean = false,
    val isWatchLater: Boolean = false,
    val commentsPage: WatchCommentsPage? = null,
    val commentsError: String? = null,
    val isCommentsLoading: Boolean = false,
    val isCommentsLoadingMore: Boolean = false,
    val historyCount: Int = 0,
    val toastMessage: String? = null,
)

/**
 * ViewModel for [WatchPlayerScreen], backed by app-scoped [WatchPlaybackEngine] so playback,
 * media cache, auto-play next, and lockscreen controls survive screen-off and Watch Mini-Player.
 */
@OptIn(UnstableApi::class)
@HiltViewModel
class WatchPlayerViewModel @Inject constructor(
    private val engine: WatchPlaybackEngine,
    private val repository: YouTubeWatchRepository,
    private val queueStore: WatchQueueStore,
    val sessionCoordinator: WatchSessionCoordinator,
    val castHub: com.neonsong.app.playback.cast.CastHub,
) : ViewModel() {

    val castState: StateFlow<com.neonsong.app.playback.cast.CastHubState> = castHub.state

    private val _meta = MutableStateFlow(WatchPlayerMetaState())
    private val relatedHistory = ArrayDeque<WatchVideoItem>()
    val queueState: StateFlow<WatchQueueState> = queueStore.queueState

    val uiState: StateFlow<WatchPlayerUiState> = combine(engine.state, _meta) { eng, meta ->
        WatchPlayerUiState(
            activeVideoId = eng.videoId,
            initialTitle = eng.currentVideo?.title.orEmpty(),
            initialChannel = eng.currentVideo?.channelName.orEmpty(),
            initialThumbnailUrl = eng.currentVideo?.thumbnailUrl,
            loadState = eng.loadState,
            preferredQualityHeight = eng.preferredQualityHeight,
            preferredAudioTrackKey = eng.preferredAudioTrackKey,
            likeStatus = meta.likeStatus,
            isSubscribed = meta.isSubscribed,
            isWatchLater = meta.isWatchLater,
            commentsPage = meta.commentsPage,
            commentsError = meta.commentsError,
            isCommentsLoading = meta.isCommentsLoading,
            isCommentsLoadingMore = meta.isCommentsLoadingMore,
            playbackSpeed = eng.playbackSpeed,
            isLooping = eng.isLooping,
            sponsorBlockEnabled = eng.sponsorBlockEnabled,
            skippedSegmentBanner = eng.skippedSegmentBanner,
            isPlaying = eng.isPlaying,
            isBuffering = eng.isBuffering,
            isEnded = eng.isEnded,
            hasRenderedFirstFrame = eng.hasRenderedFirstFrame,
            positionMs = eng.positionMs,
            durationMs = eng.durationMs,
            bufferedPositionMs = eng.bufferedPositionMs,
            playerError = eng.playerError,
            canStepBack = meta.historyCount > 0,
            toastMessage = meta.toastMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = WatchPlayerUiState(),
    )

    private var commentsJob: Job? = null
    private var syncedBundleVideoId: String? = null

    init {
        viewModelScope.launch {
            engine.state
                .map { s ->
                    val ready = s.loadState as? WatchPlayerLoadState.Ready
                    s.videoId to ready?.bundle
                }
                .distinctUntilChanged { a, b ->
                    a.first == b.first && (a.second === b.second)
                }
                .collect { (vid, bundle) ->
                    if (vid.isNotBlank() && vid != syncedBundleVideoId) {
                        commentsJob?.cancel()
                        _meta.update {
                            it.copy(
                                likeStatus = bundle?.initialLikeStatus ?: WatchLikeStatus.NONE,
                                isSubscribed = bundle?.initialIsSubscribed ?: false,
                                isWatchLater = bundle?.initialIsInWatchLater ?: false,
                                commentsPage = null,
                                commentsError = null,
                                isCommentsLoading = false,
                                isCommentsLoadingMore = false,
                            )
                        }
                    }
                    if (bundle != null && bundle.videoId == vid && syncedBundleVideoId != vid) {
                        syncedBundleVideoId = vid
                        _meta.update {
                            it.copy(
                                likeStatus = bundle.initialLikeStatus,
                                isSubscribed = bundle.initialIsSubscribed,
                                isWatchLater = bundle.initialIsInWatchLater,
                            )
                        }
                        // Comments load lazily on user tap so video startup stays free of extra scrapes.
                    }
                }
        }
    }

    @MainThread
    fun getOrCreatePlayer(): ExoPlayer = engine.getOrCreatePlayer()

    fun openInitialVideo(
        videoId: String,
        title: String = "",
        channel: String = "",
        thumbnailUrl: String? = null,
    ) {
        val clean = videoId.trim()
        if (clean.isBlank()) return
        sessionCoordinator.setWatchPlayerActive(true, clean)
        engine.openVideo(
            videoId = clean,
            title = title,
            channel = channel,
            thumbnailUrl = thumbnailUrl,
            forceReload = false,
        )
    }

    fun openRelatedVideo(
        videoId: String,
        title: String = "",
        channel: String = "",
        thumbnailUrl: String? = null,
    ) {
        val clean = videoId.trim()
        if (clean.isBlank()) return
        engine.state.value.currentVideo?.let { current ->
            if (current.videoId != clean) {
                relatedHistory.addLast(current)
                _meta.update { it.copy(historyCount = relatedHistory.size) }
            }
        }
        engine.openVideo(
            videoId = clean,
            title = title,
            channel = channel,
            thumbnailUrl = thumbnailUrl,
            forceReload = false,
        )
    }

    fun stepBackInHistory(): Boolean {
        val prev = if (relatedHistory.isNotEmpty()) relatedHistory.removeLast() else return false
        _meta.update { it.copy(historyCount = relatedHistory.size) }
        engine.openVideo(
            videoId = prev.videoId,
            title = prev.title,
            channel = prev.channelName,
            thumbnailUrl = prev.thumbnailUrl,
            forceReload = false,
        )
        return true
    }

    fun playNextInQueue(): Boolean = engine.playNextInQueue()
    fun playPreviousInQueue(): Boolean = engine.playPreviousInQueue()
    fun playQueueIndex(index: Int) = engine.playQueueIndex(index)
    fun removeFromQueue(index: Int) = queueStore.removeAt(index)
    fun clearUpcomingQueue() = queueStore.clearUpcoming()
    fun toggleAutoPlayNext() = queueStore.toggleAutoPlayNext()

    fun watchNextRelated(item: WatchVideoItem) {
        queueStore.enqueueNext(item)
        _meta.update { it.copy(toastMessage = "Added \"${item.title}\" to Up Next") }
    }

    fun play() = engine.play()
    fun pause() = engine.pause()
    fun togglePlayPause() = engine.togglePlayPause()
    fun seekTo(positionMs: Long) = engine.seekTo(positionMs)
    fun seekBy(deltaMs: Long) = engine.seekBy(deltaMs)
    fun toggleLoop() = engine.toggleLoop()
    fun setPlaybackSpeed(speed: Float) = engine.setPlaybackSpeed(speed)
    fun selectQuality(height: Int?) = engine.selectQuality(height)
    fun selectAudioTrack(trackKey: String?) = engine.selectAudioTrack(trackKey)
    fun retryCurrentVideo() = engine.reloadStreamFresh()
    fun toggleSponsorBlock() = engine.toggleSponsorBlock()
    fun dismissSkippedBanner() = engine.dismissSkippedBanner()
    fun undoSponsorSkip() = engine.undoSponsorSkip()

    fun toggleLike(target: WatchLikeStatus) {
        val cur = uiState.value
        val vid = cur.activeVideoId
        if (vid.isBlank()) return
        val newStatus = if (cur.likeStatus == target) WatchLikeStatus.NONE else target
        _meta.update { it.copy(likeStatus = newStatus) }
        viewModelScope.launch {
            val syncedRemote = cancellableRunCatching { repository.setVideoLikeStatus(vid, newStatus) }.getOrDefault(false)
            val msg = when {
                !repository.connectionState.value.isConnected && newStatus != WatchLikeStatus.NONE -> "Saved feedback locally (sign in for YT sync)"
                newStatus == WatchLikeStatus.LIKE && syncedRemote -> "Added to Liked videos"
                newStatus == WatchLikeStatus.NONE -> "Feedback cleared"
                else -> null
            }
            if (msg != null) _meta.update { it.copy(toastMessage = msg) }
        }
    }

    fun toggleSubscribeChannel() {
        val ready = engine.state.value.loadState as? WatchPlayerLoadState.Ready ?: return
        val bundle = ready.bundle
        val chId = bundle.channelId
        val nextSub = !_meta.value.isSubscribed
        _meta.update { it.copy(isSubscribed = nextSub) }
        viewModelScope.launch {
            val summary = WatchChannelSummary(
                channelId = chId.orEmpty().ifBlank { bundle.channelName },
                name = bundle.channelName,
                url = bundle.channelUrl.orEmpty(),
                avatarUrl = bundle.channelAvatarUrl,
                subscriberCountText = bundle.subscriberCountText,
            )
            val syncedRemote = cancellableRunCatching { repository.setChannelSubscribed(summary, nextSub) }.getOrDefault(false)
            val msg = when {
                !nextSub -> "Unsubscribed from ${bundle.channelName}"
                repository.connectionState.value.isConnected && syncedRemote -> "Subscribed to ${bundle.channelName}"
                else -> "Followed ${bundle.channelName} in Watch Library"
            }
            _meta.update { it.copy(toastMessage = msg) }
        }
    }

    fun toggleWatchLater() {
        val ready = engine.state.value.loadState as? WatchPlayerLoadState.Ready ?: return
        val bundle = ready.bundle
        val item = WatchVideoItem(
            videoId = bundle.videoId,
            title = bundle.title,
            channelName = bundle.channelName,
            channelId = bundle.channelId,
            channelAvatarUrl = bundle.channelAvatarUrl,
            thumbnailUrl = bundle.thumbnailUrl,
            durationSeconds = (bundle.durationMs / 1000L).toInt().takeIf { it > 0 },
            isLive = bundle.isLive,
        )
        saveVideoToWatchLater(item, updateActiveFlag = true)
    }

    fun saveVideoToWatchLater(item: WatchVideoItem, updateActiveFlag: Boolean = false) {
        viewModelScope.launch {
            val (localSaved, syncedYt) = repository.toggleSaveWatchLater(item)
            _meta.update { cur ->
                cur.copy(
                    isWatchLater = if (updateActiveFlag || item.videoId == engine.state.value.videoId) localSaved else cur.isWatchLater,
                    toastMessage = when {
                        localSaved && syncedYt -> "Saved to YouTube Watch Later"
                        localSaved -> "Saved to Watch Later"
                        else -> "Removed from Watch Later"
                    },
                )
            }
        }
    }

    fun loadCommentsIfNeeded(force: Boolean = false) {
        val vid = engine.state.value.videoId
        if (vid.isBlank()) return
        val m = _meta.value
        if (!force && (m.commentsPage != null || m.isCommentsLoading)) return

        commentsJob?.cancel()
        _meta.update { it.copy(isCommentsLoading = true, commentsError = null) }
        commentsJob = viewModelScope.launch {
            try {
                val page = repository.fetchVideoComments(vid)
                if (engine.state.value.videoId != vid) return@launch
                _meta.update { it.copy(commentsPage = page, isCommentsLoading = false, commentsError = null) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _meta.update { it.copy(isCommentsLoading = false, commentsError = e.message ?: "Unable to load comments.") }
            }
        }
    }

    fun loadMoreComments() {
        val currentPage = _meta.value.commentsPage ?: return
        if (currentPage.nextPage == null || _meta.value.isCommentsLoadingMore) return
        val vid = engine.state.value.videoId
        if (vid.isBlank()) return
        _meta.update { it.copy(isCommentsLoadingMore = true) }
        viewModelScope.launch {
            try {
                val updated = repository.loadMoreComments(currentPage)
                if (engine.state.value.videoId != vid) return@launch
                _meta.update { it.copy(commentsPage = updated, isCommentsLoadingMore = false) }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _meta.update { it.copy(isCommentsLoadingMore = false) }
            }
        }
    }

    fun clearToast() {
        _meta.update { it.copy(toastMessage = null) }
    }

    override fun onCleared() {
        sessionCoordinator.setWatchPlayerActive(false)
        super.onCleared()
    }
}
