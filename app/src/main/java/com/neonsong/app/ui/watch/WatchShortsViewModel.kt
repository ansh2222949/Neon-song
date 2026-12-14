package com.neonsong.app.ui.watch

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.watch.WatchChannelSummary
import com.neonsong.app.data.watch.WatchCommentsPage
import com.neonsong.app.data.watch.WatchLikeStatus
import com.neonsong.app.data.watch.WatchPlaybackSelection
import com.neonsong.app.data.watch.WatchPlaybackSourceSelector
import com.neonsong.app.data.watch.WatchQueueStore
import com.neonsong.app.data.watch.WatchStreamBundle
import com.neonsong.app.data.watch.WatchStreamCache
import com.neonsong.app.data.watch.WatchUrlAndTimeUtils
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.data.watch.YouTubeWatchRepository
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.util.cancellableRunCatching
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class WatchShortsUiState(
    val items: List<WatchVideoItem> = emptyList(),
    val initialIndex: Int = 0,
    val currentIndex: Int = 0,
    val bundles: Map<String, WatchStreamBundle> = emptyMap(),
    val selections: Map<String, WatchPlaybackSelection> = emptyMap(),
    val loadingIds: Set<String> = emptySet(),
    val errorById: Map<String, String> = emptyMap(),
    val likeStatuses: Map<String, WatchLikeStatus> = emptyMap(),
    val subscribedChannelIds: Set<String> = emptySet(),
    val subscribingChannelIds: Set<String> = emptySet(),
    val watchLaterIds: Set<String> = emptySet(),
    val isMuted: Boolean = false,
    val isLoadingMoreFeed: Boolean = false,
    val commentsVideoId: String? = null,
    val commentsPage: WatchCommentsPage? = null,
    val isCommentsLoading: Boolean = false,
    val isCommentsLoadingMore: Boolean = false,
    val commentsError: String? = null,
    val toastMessage: String? = null,
) {
    val currentItem: WatchVideoItem? get() = items.getOrNull(currentIndex)
}

/**
 * ViewModel powering the full-screen vertical swipe YouTube Shorts Player:
 * manages infinite Shorts feed preloading, portrait 1080p stream resolution,
 * auto-loop state, Likes/Dislikes, Channel subscriptions, Watch Later, and Comments.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@HiltViewModel
class WatchShortsViewModel @Inject constructor(
    private val repository: YouTubeWatchRepository,
    private val streamCache: WatchStreamCache,
    private val queueStore: WatchQueueStore,
    private val musicPlayer: MusicPlayer,
    private val watchPlaybackEngine: WatchPlaybackEngine,
    val sessionCoordinator: WatchSessionCoordinator,
    private val trafficGuard: com.neonsong.app.data.music.InnerTubeTrafficGuard,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WatchShortsUiState())
    val uiState: StateFlow<WatchShortsUiState> = _uiState.asStateFlow()

    private val inFlightLoads = mutableMapOf<String, Job>()
    private var feedPaginationToken: String? = null
    private var hasReachedEndOfFeed: Boolean = false
    private var feedGeneration: Long = 0L
    private var loadMoreJob: Job? = null
    private var commentsJob: Job? = null
    private var commentsLoadMoreJob: Job? = null
    private var commentsGeneration: Long = 0L
    private var initializedKey: String = ""

    fun buildShortMediaSource(selection: WatchPlaybackSelection, videoId: String): MediaSource =
        streamCache.buildMediaSource(selection, videoId)

    fun initialize(
        videoId: String,
        title: String = "",
        channel: String = "",
        thumbnailUrl: String? = null,
    ) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return
        if (initializedKey == cleanId && _uiState.value.items.isNotEmpty()) {
            sessionCoordinator.setWatchShortsActive(true)
            sessionCoordinator.setWatchPlayerActive(true, cleanId)
            return
        }
        initializedKey = cleanId
        inFlightLoads.values.forEach { it.cancel() }
        inFlightLoads.clear()
        ensureMusicPaused()
        sessionCoordinator.setWatchShortsActive(true)
        sessionCoordinator.setWatchPlayerActive(true, cleanId)

        loadMoreJob?.cancel()
        loadMoreJob = null
        feedPaginationToken = null
        hasReachedEndOfFeed = false
        feedGeneration++
        commentsJob?.cancel()
        commentsJob = null
        commentsLoadMoreJob?.cancel()
        commentsLoadMoreJob = null
        commentsGeneration++

        val queue = queueStore.queueState.value.items
        val seedFromQueue = queue.filter { it.isShort || it.videoId == cleanId }
        val startIdx = seedFromQueue.indexOfFirst { it.videoId == cleanId }
        val initialList = if (seedFromQueue.isNotEmpty() && startIdx >= 0) {
            seedFromQueue
        } else {
            listOf(
                WatchVideoItem(
                    videoId = cleanId,
                    title = title.ifBlank { "YouTube Short" },
                    channelName = channel.ifBlank { "YouTube Shorts" },
                    thumbnailUrl = thumbnailUrl ?: "https://i.ytimg.com/vi/$cleanId/oar2.jpg",
                    isShort = true,
                ),
            )
        }
        val safeStart = if (startIdx >= 0) startIdx else 0

        _uiState.update {
            WatchShortsUiState(
                items = initialList,
                initialIndex = safeStart,
                currentIndex = safeStart,
                watchLaterIds = repository.localWatchLater.value.map { wl -> wl.videoId }.toSet(),
                subscribedChannelIds = repository.followedChannels.value.map { ch -> ch.channelId }.toSet(),
            )
        }

        preloadWindowAround(safeStart)
        if (initialList.size - safeStart <= 3) {
            loadMoreShorts(seedQuery = channel.takeIf { it.isNotBlank() && it != "YouTube" && it != "YouTube Shorts" })
        }
    }

    fun onPageSelected(index: Int) {
        val list = _uiState.value.items
        if (index !in list.indices) return
        val item = list[index]
        _uiState.update { it.copy(currentIndex = index) }
        sessionCoordinator.setWatchPlayerActive(true, item.videoId)
        ensureMusicPaused()

        // Record Watch History & sync active queue position silently
        val existingBundle = _uiState.value.bundles[item.videoId]
        val bundle = if (existingBundle != null && existingBundle.relatedVideos.isEmpty()) {
            // Enrich active Short's optional metadata only once the user actually swipes onto it.
            existingBundle.also {
                viewModelScope.launch {
                    val enriched = cancellableRunCatching {
                        repository.fetchVideoBundle(
                            videoId = item.videoId,
                            forceRefresh = false,
                            allowAuthFallback = true,
                            allowStreamProbe = false,
                            includeSponsorBlock = false,
                        )
                    }.getOrNull() ?: return@launch
                    _uiState.update { cur -> cur.copy(bundles = cur.bundles + (item.videoId to enriched)) }
                }
            }
        } else {
            existingBundle
        }
        val historyItem = if (bundle != null) {
            item.copy(
                title = bundle.title,
                channelName = bundle.channelName,
                channelId = bundle.channelId ?: item.channelId,
                channelAvatarUrl = bundle.channelAvatarUrl ?: item.channelAvatarUrl,
                isShort = true,
            )
        } else {
            item.copy(isShort = true)
        }
        repository.recordWatchHistory(historyItem)
        queueStore.syncCurrentVideo(historyItem, fallbackSource = "Shorts")

        preloadWindowAround(index)
        if (list.size - index <= 3) {
            loadMoreShorts()
        }
    }

    fun retryVideo(videoId: String) {
        loadStreamFor(videoId, forceRefresh = true, isNextPrewarm = false)
    }

    private fun preloadWindowAround(index: Int) {
        val list = _uiState.value.items
        list.getOrNull(index)?.let {
            loadStreamFor(it.videoId, forceRefresh = false, isNextPrewarm = false)
        }
        if (!trafficGuard.isRateLimited()) {
            list.getOrNull(index + 1)?.let {
                loadStreamFor(it.videoId, forceRefresh = false, isNextPrewarm = true)
            }
        }
    }

    private fun loadStreamFor(
        videoId: String,
        forceRefresh: Boolean,
        isNextPrewarm: Boolean,
    ) {
        if (videoId.isBlank()) return
        val st = _uiState.value
        if (!forceRefresh && st.selections.containsKey(videoId) && !st.errorById.containsKey(videoId)) return
        if (!forceRefresh && inFlightLoads[videoId]?.isActive == true) return

        inFlightLoads[videoId]?.cancel()
        _uiState.update {
            it.copy(
                loadingIds = it.loadingIds + videoId,
                errorById = it.errorById - videoId,
            )
        }

        inFlightLoads[videoId] = viewModelScope.launch {
            try {
                val bundle = if (isNextPrewarm) {
                    repository.prefetchVideoBundle(videoId) ?: run {
                        _uiState.update { cur -> cur.copy(loadingIds = cur.loadingIds - videoId) }
                        return@launch
                    }
                } else {
                    repository.fetchVideoBundle(
                        videoId = videoId,
                        forceRefresh = forceRefresh,
                        allowAuthFallback = true,
                        allowStreamProbe = true,
                        includeSponsorBlock = false,
                    )
                }
                val selection = WatchPlaybackSourceSelector.selectStreamsForQuality(bundle, preferredHeight = null)
                if (selection.videoStream == null && selection.hlsUrl.isNullOrBlank()) {
                    _uiState.update { cur ->
                        cur.copy(
                            loadingIds = cur.loadingIds - videoId,
                            errorById = cur.errorById + (videoId to "No playable stream for this Short."),
                        )
                    }
                    return@launch
                }

                _uiState.update { cur ->
                    val updatedItems = cur.items.map { existing ->
                        if (existing.videoId == videoId) {
                            existing.copy(
                                title = bundle.title,
                                channelName = bundle.channelName,
                                channelId = bundle.channelId ?: existing.channelId,
                                channelAvatarUrl = bundle.channelAvatarUrl ?: existing.channelAvatarUrl,
                                isShort = true,
                            )
                        } else {
                            existing
                        }
                    }
                    val relatedShorts = bundle.relatedVideos
                        .filter { it.isShort || (it.durationSeconds ?: 999) <= 75 }
                        .map { it.copy(isShort = true) }
                    val existingIds = updatedItems.mapTo(mutableSetOf()) { it.videoId }
                    val newShorts = relatedShorts.filter { it.videoId !in existingIds }.take(4)

                    cur.copy(
                        items = if (cur.items.size <= 3 && newShorts.isNotEmpty()) updatedItems + newShorts else updatedItems,
                        bundles = cur.bundles + (videoId to bundle),
                        selections = cur.selections + (videoId to selection),
                        loadingIds = cur.loadingIds - videoId,
                        errorById = cur.errorById - videoId,
                        likeStatuses = cur.likeStatuses + (videoId to (cur.likeStatuses[videoId] ?: bundle.initialLikeStatus)),
                        watchLaterIds = if (bundle.initialIsInWatchLater) cur.watchLaterIds + videoId else cur.watchLaterIds,
                        subscribedChannelIds = if (bundle.initialIsSubscribed && !bundle.channelId.isNullOrBlank()) {
                            cur.subscribedChannelIds + bundle.channelId
                        } else {
                            cur.subscribedChannelIds
                        },
                    )
                }
                // Warm initial video & audio container bytes into local WatchStreamCache
                if (!isNextPrewarm || trafficGuard.shouldAllowLowPriorityWork()) {
                    cancellableRunCatching {
                        streamCache.prewarmSelection(
                            videoId = videoId,
                            selection = selection,
                            maxVideoBytes = 384L * 1024L,
                            maxAudioBytes = 128L * 1024L,
                        )
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _uiState.update { cur ->
                    cur.copy(
                        loadingIds = cur.loadingIds - videoId,
                        errorById = cur.errorById + (videoId to (e.message ?: "Failed to load Short")),
                    )
                }
            }
        }
    }

    private fun loadMoreShorts(seedQuery: String? = null) {
        if (hasReachedEndOfFeed || loadMoreJob?.isActive == true || !trafficGuard.shouldAllowLowPriorityWork()) return
        val generation = feedGeneration
        val requestToken = feedPaginationToken
        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreFeed = true) }
            try {
                val hint = seedQuery?.let { "$it #shorts" }
                val page = repository.fetchShortsFeed(
                    continuationToken = requestToken,
                    queryHint = hint,
                )
                if (generation != feedGeneration) return@launch
                val nextToken = page.continuationToken?.takeIf { it.isNotBlank() }
                if (nextToken == null || nextToken == requestToken) {
                    feedPaginationToken = null
                    hasReachedEndOfFeed = true
                } else {
                    feedPaginationToken = nextToken
                    hasReachedEndOfFeed = false
                }
                _uiState.update { cur ->
                    val seenIds = cur.items.mapTo(mutableSetOf()) { it.videoId }
                    val fresh = page.items.mapNotNull { item ->
                        if (seenIds.add(item.videoId)) item.copy(isShort = true) else null
                    }
                    cur.copy(
                        items = cur.items + fresh,
                        isLoadingMoreFeed = false,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                if (generation == feedGeneration) {
                    _uiState.update { it.copy(isLoadingMoreFeed = false) }
                }
            }
        }
    }

    fun toggleLike(
        videoId: String,
        target: WatchLikeStatus,
        forceLikeOnly: Boolean = false,
    ) {
        val currentStatus = _uiState.value.likeStatuses[videoId] ?: WatchLikeStatus.NONE
        val next = when {
            forceLikeOnly -> WatchLikeStatus.LIKE
            currentStatus == target -> WatchLikeStatus.NONE
            else -> target
        }
        if (forceLikeOnly && currentStatus == WatchLikeStatus.LIKE) return

        _uiState.update { it.copy(likeStatuses = it.likeStatuses + (videoId to next)) }
        if (!repository.connectionState.value.isConnected) {
            if (!forceLikeOnly) {
                _uiState.update { it.copy(toastMessage = "Rated locally — connect account in Watch to sync") }
            }
            return
        }
        viewModelScope.launch {
            val ok = cancellableRunCatching { repository.setVideoLikeStatus(videoId, next) }.getOrDefault(false)
            if (!ok && !forceLikeOnly) {
                _uiState.update {
                    it.copy(
                        likeStatuses = it.likeStatuses + (videoId to currentStatus),
                        toastMessage = "Couldn't sync rating — check YouTube session",
                    )
                }
            }
        }
    }

    fun toggleSubscribe(videoId: String) {
        val bundle = _uiState.value.bundles[videoId] ?: return
        val item = _uiState.value.items.firstOrNull { it.videoId == videoId }
        val channelId = bundle.channelId
            ?: WatchUrlAndTimeUtils.extractChannelIdFromUrl(bundle.channelUrl)
            ?: item?.channelId
            ?: bundle.channelName
        if (channelId.isBlank() || channelId in _uiState.value.subscribingChannelIds) return

        val currentlySub = channelId in _uiState.value.subscribedChannelIds
        val nextSub = !currentlySub
        _uiState.update { cur ->
            cur.copy(
                subscribedChannelIds = if (nextSub) cur.subscribedChannelIds + channelId else cur.subscribedChannelIds - channelId,
                subscribingChannelIds = cur.subscribingChannelIds + channelId,
            )
        }
        viewModelScope.launch {
            val summary = WatchChannelSummary(
                channelId = channelId,
                name = bundle.channelName,
                url = bundle.channelUrl ?: WatchUrlAndTimeUtils.normalizeChannelUrl(channelId),
                avatarUrl = bundle.channelAvatarUrl,
                subscriberCountText = bundle.subscriberCountText,
            )
            val synced = cancellableRunCatching { repository.setChannelSubscribed(summary, nextSub) }.getOrDefault(false)
            val isAuth = repository.connectionState.value.isConnected
            val msg = when {
                !nextSub -> "Unsubscribed from ${bundle.channelName}"
                isAuth && synced -> "Subscribed to ${bundle.channelName}"
                else -> "Followed ${bundle.channelName} in Watch Library"
            }
            _uiState.update { cur ->
                cur.copy(
                    subscribingChannelIds = cur.subscribingChannelIds - channelId,
                    toastMessage = msg,
                )
            }
        }
    }

    fun toggleWatchLater(item: WatchVideoItem) {
        viewModelScope.launch {
            val (savedLocal, syncedYt) = repository.toggleSaveWatchLater(item)
            val msg = when {
                savedLocal && syncedYt -> "Saved to YouTube Watch Later"
                savedLocal -> "Saved to Watch Later"
                else -> "Removed from Watch Later"
            }
            _uiState.update { cur ->
                cur.copy(
                    watchLaterIds = if (savedLocal) cur.watchLaterIds + item.videoId else cur.watchLaterIds - item.videoId,
                    toastMessage = msg,
                )
            }
        }
    }

    fun toggleMute() {
        _uiState.update { it.copy(isMuted = !it.isMuted) }
    }

    fun loadCommentsFor(videoId: String, force: Boolean = false) {
        if (videoId.isBlank()) return
        val cur = _uiState.value
        if (!force && cur.commentsVideoId == videoId && (cur.commentsPage != null || cur.isCommentsLoading)) return

        commentsJob?.cancel()
        commentsLoadMoreJob?.cancel()
        commentsLoadMoreJob = null
        val generation = ++commentsGeneration
        _uiState.update {
            it.copy(
                commentsVideoId = videoId,
                commentsPage = if (cur.commentsVideoId == videoId) cur.commentsPage else null,
                isCommentsLoading = true,
                isCommentsLoadingMore = false,
                commentsError = null,
            )
        }
        commentsJob = viewModelScope.launch {
            try {
                val page = repository.fetchVideoComments(videoId)
                if (generation != commentsGeneration || _uiState.value.commentsVideoId != videoId) return@launch
                _uiState.update {
                    it.copy(commentsPage = page, isCommentsLoading = false, commentsError = null)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (generation != commentsGeneration || _uiState.value.commentsVideoId != videoId) return@launch
                _uiState.update {
                    it.copy(isCommentsLoading = false, commentsError = e.message ?: "Couldn't load comments.")
                }
            }
        }
    }

    fun loadMoreComments() {
        val cur = _uiState.value
        val page = cur.commentsPage ?: return
        val vid = cur.commentsVideoId ?: return
        if (page.nextPage == null || cur.isCommentsLoadingMore || commentsLoadMoreJob?.isActive == true) return
        val generation = commentsGeneration
        _uiState.update { it.copy(isCommentsLoadingMore = true) }
        commentsLoadMoreJob = viewModelScope.launch {
            try {
                val updated = repository.loadMoreComments(page)
                if (generation != commentsGeneration || _uiState.value.commentsVideoId != vid) return@launch
                _uiState.update { it.copy(commentsPage = updated, isCommentsLoadingMore = false) }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                if (generation != commentsGeneration || _uiState.value.commentsVideoId != vid) return@launch
                _uiState.update { it.copy(isCommentsLoadingMore = false) }
            }
        }
    }

    fun ensureMusicPaused() {
        if (musicPlayer.chromeState.value.isPlaying) {
            musicPlayer.pause()
        }
        if (watchPlaybackEngine.state.value.isPlaying) {
            watchPlaybackEngine.pause()
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    override fun onCleared() {
        sessionCoordinator.setWatchShortsActive(false)
        sessionCoordinator.setWatchPlayerActive(false)
        super.onCleared()
    }
}
