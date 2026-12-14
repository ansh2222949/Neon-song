package com.neonsong.app.ui.watch

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.watch.WatchChannelDetail
import com.neonsong.app.data.watch.WatchChannelSummary
import com.neonsong.app.data.watch.WatchChannelTabContent
import com.neonsong.app.data.watch.WatchChannelTabKind
import com.neonsong.app.data.watch.WatchQueueStore
import com.neonsong.app.data.watch.WatchUrlAndTimeUtils
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.data.watch.YouTubeWatchRepository
import com.neonsong.app.util.cancellableRunCatching
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ChannelSortOrder(val label: String) {
    LATEST("Latest"),
    POPULAR("Popular"),
}

sealed interface ChannelDetailUiState {
    data object Loading : ChannelDetailUiState
    data class Success(
        val detail: WatchChannelDetail,
        val activeTab: WatchChannelTabKind = detail.initialTab,
        val tabsData: Map<WatchChannelTabKind, WatchChannelTabContent> = mapOf(detail.initialTab to detail.initialTabContent),
        val isTabLoading: Boolean = false,
        val isLoadingMore: Boolean = false,
        val isSubscribed: Boolean = detail.isSubscribed,
        val isSubscribing: Boolean = false,
        val filterQuery: String = "",
        val sortOrder: ChannelSortOrder = ChannelSortOrder.LATEST,
        val likedPostIds: Set<String> = emptySet(),
        val votedPollChoices: Map<String, Int> = emptyMap(),
        val tabError: String? = null,
        val toastMessage: String? = null,
    ) : ChannelDetailUiState {
        val currentTabContent: WatchChannelTabContent? get() = tabsData[activeTab]

        val visibleVideos: List<WatchVideoItem>
            get() {
                val base = currentTabContent?.videos.orEmpty().map { vid ->
                    vid.copy(
                        channelAvatarUrl = vid.channelAvatarUrl ?: detail.avatarUrl,
                        channelId = vid.channelId ?: detail.channelId.takeIf(String::isNotBlank),
                        isVerifiedChannel = vid.isVerifiedChannel || detail.isVerified,
                    )
                }
                val q = filterQuery.trim()
                val filtered = if (q.isBlank()) base else base.filter {
                    it.title.contains(q, ignoreCase = true)
                }
                return when (sortOrder) {
                    ChannelSortOrder.LATEST -> filtered
                    ChannelSortOrder.POPULAR -> filtered.sortedByDescending {
                        WatchUrlAndTimeUtils.parseViewCountNumber(it.viewCountText)
                    }
                }
            }
    }
    data class Error(val message: String) : ChannelDetailUiState
}

/**
 * ViewModel backing [ChannelDetailScreen] (Videos, Shorts, Live, Playlists tabs + Play All + Subscribe).
 */
@HiltViewModel
class ChannelDetailViewModel @Inject constructor(
    private val repository: YouTubeWatchRepository,
    private val queueStore: WatchQueueStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ChannelDetailUiState>(ChannelDetailUiState.Loading)
    val uiState: StateFlow<ChannelDetailUiState> = _uiState.asStateFlow()

    private var loadedTarget: String = ""
    private var loadJob: Job? = null
    private var tabJob: Job? = null

    fun loadChannel(channelIdOrUrl: String, forceRefresh: Boolean = false) {
        val clean = channelIdOrUrl.trim()
        if (clean.isBlank()) {
            _uiState.value = ChannelDetailUiState.Error("Invalid channel ID or URL.")
            return
        }
        if (!forceRefresh && clean == loadedTarget && _uiState.value is ChannelDetailUiState.Success) {
            return
        }
        loadedTarget = clean
        loadJob?.cancel()
        tabJob?.cancel()
        _uiState.value = ChannelDetailUiState.Loading

        loadJob = viewModelScope.launch {
            try {
                val detail = repository.fetchChannelDetails(clean)
                _uiState.value = ChannelDetailUiState.Success(detail = detail)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _uiState.value = ChannelDetailUiState.Error(e.message ?: "Failed to load channel.")
            }
        }
    }

    fun selectTab(kind: WatchChannelTabKind) {
        val current = _uiState.value as? ChannelDetailUiState.Success ?: return
        if (current.activeTab == kind && current.tabsData.containsKey(kind)) return

        val cached = current.tabsData[kind]
        if (cached != null) {
            _uiState.value = current.copy(activeTab = kind, isTabLoading = false, tabError = null)
            return
        }

        val handler = current.detail.tabHandlers[kind]
        if (handler == null && kind != WatchChannelTabKind.POSTS) return
        tabJob?.cancel()
        _uiState.value = current.copy(activeTab = kind, isTabLoading = true, tabError = null)

        tabJob = viewModelScope.launch {
            try {
                val content = if (kind == WatchChannelTabKind.POSTS) {
                    repository.fetchChannelPosts(channelId = current.detail.channelId, continuationToken = null)
                } else {
                    repository.fetchChannelTab(handler!!, kind, current.detail.name)
                }
                _uiState.update { state ->
                    val s = state as? ChannelDetailUiState.Success ?: return@update state
                    s.copy(
                        tabsData = s.tabsData + (kind to content),
                        isTabLoading = false,
                        tabError = null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _uiState.update { state ->
                    val s = state as? ChannelDetailUiState.Success ?: return@update state
                    s.copy(isTabLoading = false, tabError = e.message ?: "Unable to load ${kind.label}.")
                }
            }
        }
    }

    fun loadMoreActiveTab() {
        val current = _uiState.value as? ChannelDetailUiState.Success ?: return
        val tabContent = current.currentTabContent ?: return
        if (current.isLoadingMore || current.isTabLoading || !tabContent.canLoadMore) return

        _uiState.value = current.copy(isLoadingMore = true)
        viewModelScope.launch {
            try {
                val updated = repository.loadMoreChannelTab(
                    current = tabContent,
                    fallbackChannelName = current.detail.name,
                    channelId = current.detail.channelId,
                )
                _uiState.update { state ->
                    val s = state as? ChannelDetailUiState.Success ?: return@update state
                    s.copy(
                        tabsData = s.tabsData + (tabContent.tabKind to updated),
                        isLoadingMore = false,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _uiState.update { state ->
                    (state as? ChannelDetailUiState.Success)?.copy(isLoadingMore = false) ?: state
                }
            }
        }
    }

    fun togglePostLike(postId: String) {
        _uiState.update { state ->
            val s = state as? ChannelDetailUiState.Success ?: return@update state
            val next = if (postId in s.likedPostIds) s.likedPostIds - postId else s.likedPostIds + postId
            s.copy(likedPostIds = next)
        }
    }

    fun votePostPoll(postId: String, choiceIndex: Int) {
        _uiState.update { state ->
            val s = state as? ChannelDetailUiState.Success ?: return@update state
            s.copy(votedPollChoices = s.votedPollChoices + (postId to choiceIndex))
        }
    }

    fun setFilterQuery(query: String) {
        _uiState.update { state ->
            (state as? ChannelDetailUiState.Success)?.copy(filterQuery = query) ?: state
        }
    }

    fun setSortOrder(order: ChannelSortOrder) {
        _uiState.update { state ->
            (state as? ChannelDetailUiState.Success)?.copy(sortOrder = order) ?: state
        }
    }

    fun preparePlayVideo(item: WatchVideoItem, fromTabList: List<WatchVideoItem>? = null) {
        val current = _uiState.value as? ChannelDetailUiState.Success
        val list = fromTabList ?: current?.currentTabContent?.videos.orEmpty()
        val idx = list.indexOfFirst { it.videoId == item.videoId }
        if (list.isNotEmpty() && idx >= 0) {
            queueStore.playQueue(list, startIndex = idx, sourceTitle = current?.detail?.name ?: item.channelName)
        } else {
            queueStore.playSingle(item, sourceTitle = current?.detail?.name ?: item.channelName)
        }
    }

    fun playAllVideos(): WatchVideoItem? {
        val current = _uiState.value as? ChannelDetailUiState.Success ?: return null
        val preferredList = current.visibleVideos.takeIf { it.isNotEmpty() }
            ?: current.tabsData[WatchChannelTabKind.VIDEOS]?.videos.orEmpty()
        if (preferredList.isEmpty()) {
            _uiState.value = current.copy(toastMessage = "No playable videos in this tab yet")
            return null
        }
        queueStore.playQueue(preferredList, startIndex = 0, sourceTitle = current.detail.name)
        return preferredList.first()
    }

    fun shuffleVideos(): WatchVideoItem? {
        val current = _uiState.value as? ChannelDetailUiState.Success ?: return null
        val preferredList = current.visibleVideos.takeIf { it.isNotEmpty() }
            ?: current.tabsData[WatchChannelTabKind.VIDEOS]?.videos.orEmpty()
        if (preferredList.isEmpty()) {
            _uiState.value = current.copy(toastMessage = "No playable videos to shuffle")
            return null
        }
        val shuffled = preferredList.shuffled()
        queueStore.playQueue(shuffled, startIndex = 0, sourceTitle = "${current.detail.name} • Shuffle")
        return shuffled.first()
    }

    fun toggleSubscribe() {
        val current = _uiState.value as? ChannelDetailUiState.Success ?: return
        if (current.isSubscribing) return
        val newSub = !current.isSubscribed
        val detail = current.detail
        _uiState.value = current.copy(isSubscribed = newSub, isSubscribing = true)

        viewModelScope.launch {
            val summary = WatchChannelSummary(
                channelId = detail.channelId.ifBlank { detail.url },
                name = detail.name,
                handle = detail.handle,
                url = detail.url,
                avatarUrl = detail.avatarUrl,
                subscriberCountText = detail.subscriberCountText,
                isVerified = detail.isVerified,
            )
            val syncedRemote = cancellableRunCatching {
                repository.setChannelSubscribed(summary, newSub)
            }.getOrDefault(false)
            val isYtAuth = repository.connectionState.value.isConnected
            val msg = when {
                !newSub -> "Unsubscribed from ${detail.name}"
                isYtAuth && syncedRemote -> "Subscribed to ${detail.name}"
                else -> "Followed ${detail.name} in Watch Library"
            }
            _uiState.update { state ->
                (state as? ChannelDetailUiState.Success)?.copy(
                    isSubscribing = false,
                    toastMessage = msg,
                ) ?: state
            }
        }
    }

    fun watchNext(item: WatchVideoItem) {
        queueStore.enqueueNext(item)
        _uiState.update { state ->
            (state as? ChannelDetailUiState.Success)?.copy(toastMessage = "Added \"${item.title}\" to Watch Next") ?: state
        }
    }

    fun saveToWatchLater(item: WatchVideoItem) {
        viewModelScope.launch {
            val (localSaved, syncedYt) = repository.toggleSaveWatchLater(item)
            val msg = when {
                localSaved && syncedYt -> "Saved to YouTube Watch Later"
                localSaved -> "Saved to Watch Later"
                else -> "Removed from Watch Later"
            }
            _uiState.update { state ->
                (state as? ChannelDetailUiState.Success)?.copy(toastMessage = msg) ?: state
            }
        }
    }

    fun clearToast() {
        _uiState.update { state ->
            (state as? ChannelDetailUiState.Success)?.copy(toastMessage = null) ?: state
        }
    }
}
