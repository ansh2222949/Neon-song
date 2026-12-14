package com.neonsong.app.ui.watch

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.watch.WatchAccountLibrary
import com.neonsong.app.data.watch.WatchCategory
import com.neonsong.app.data.watch.WatchChannelSummary
import com.neonsong.app.data.watch.WatchHomeMode
import com.neonsong.app.data.watch.WatchPostItem
import com.neonsong.app.data.watch.WatchQueueState
import com.neonsong.app.data.watch.WatchQueueStore
import com.neonsong.app.data.watch.WatchSearchEntity
import com.neonsong.app.data.watch.WatchSearchFilter
import com.neonsong.app.data.watch.WatchUrlAndTimeUtils
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.data.watch.YouTubeWatchRepository
import com.neonsong.app.util.cancellableRunCatching
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface WatchDirectLinkTarget {
    data class Video(val videoId: String, val isShort: Boolean = false) : WatchDirectLinkTarget
    data class Channel(val channelTarget: String) : WatchDirectLinkTarget
    data class Playlist(val playlistId: String) : WatchDirectLinkTarget
}

enum class WatchFeedContentFilter(val label: String) {
    ALL("All"),
    VIDEOS("Videos"),
    POSTS("Posts"),
}

@Immutable
data class YouTubeWatchUiState(
    val isAccountConnected: Boolean = false,
    val accountName: String = "",
    val accountAvatarUrl: String? = null,
    val homeMode: WatchHomeMode = WatchHomeMode.EXPLORE,
    val homeContentFilter: WatchFeedContentFilter = WatchFeedContentFilter.ALL,
    val selectedCategory: WatchCategory = WatchCategory.TRENDING,
    val feedItems: List<WatchVideoItem> = emptyList(),
    val feedPosts: List<WatchPostItem> = emptyList(),
    val likedPostIds: Set<String> = emptySet(),
    val votedPollChoices: Map<String, Int> = emptyMap(),
    val feedContinuation: String? = null,
    val subscribedChannels: List<WatchChannelSummary> = emptyList(),
    val libraryData: WatchAccountLibrary = WatchAccountLibrary(),
    val continueWatching: List<WatchVideoItem> = emptyList(),
    val resumePositions: Map<String, Long> = emptyMap(),
    val activeQueueState: WatchQueueState = WatchQueueState(),
    val isFeedLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMoreFeed: Boolean = false,
    val feedError: String? = null,
    val isSearchMode: Boolean = false,
    val searchQuery: String = "",
    val searchFilter: WatchSearchFilter = WatchSearchFilter.ALL,
    val searchEntities: List<WatchSearchEntity> = emptyList(),
    val searchContinuation: String? = null,
    val isSearching: Boolean = false,
    val isLoadingMoreSearch: Boolean = false,
    val searchError: String? = null,
    val suggestions: List<String> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val toastMessage: String? = null,
)

/**
 * ViewModel backing the full YouTube Watch Hub:
 * - Authenticated Account Feeds (`For You`, `Subscriptions`, `Library`) reusing [YtMusicAuthManager]
 * - Discovery Categories (`Explore`)
 * - Mixed Search (`Videos`, `Channels`, `Playlists`, `Live`)
 * - Strictly isolated Watch History & Queue
 */
@HiltViewModel
class YouTubeWatchViewModel @Inject constructor(
    private val repository: YouTubeWatchRepository,
    private val queueStore: WatchQueueStore,
    private val trafficGuard: com.neonsong.app.data.music.InnerTubeTrafficGuard,
    private val sessionCoordinator: WatchSessionCoordinator,
) : ViewModel() {

    private var postsEnrichJob: Job? = null
    private var tabVisible = false
    private var hasBecomeVisible = false
    private var pendingInitialForceRefresh = false
    private var lastCommunityCreators: List<String> = emptyList()

    private val _uiState = MutableStateFlow(YouTubeWatchUiState())
    val uiState: StateFlow<YouTubeWatchUiState> = _uiState.asStateFlow()

    private val categoryCache = mutableMapOf<WatchCategory, List<WatchVideoItem>>()
    private var feedJob: Job? = null
    private var loadMoreFeedJob: Job? = null
    private var searchDebounceJob: Job? = null
    private var searchJob: Job? = null
    private var suggestionsJob: Job? = null
    private var loadMoreSearchJob: Job? = null

    init {
        viewModelScope.launch {
            repository.searchHistory.collect { history ->
                _uiState.update { it.copy(recentSearches = history) }
            }
        }
        viewModelScope.launch {
            repository.connectionState
                .map { Triple(it.isConnected, it.accountName, it.photoUrl) }
                .distinctUntilChanged()
                .collect { (connected, name, photo) ->
                    val prevConnected = _uiState.value.isAccountConnected
                    val targetMode = if (connected && _uiState.value.homeMode == WatchHomeMode.EXPLORE && !prevConnected) {
                        WatchHomeMode.FOR_YOU
                    } else if (!connected && (_uiState.value.homeMode == WatchHomeMode.FOR_YOU || _uiState.value.homeMode == WatchHomeMode.SUBSCRIPTIONS)) {
                        WatchHomeMode.EXPLORE
                    } else {
                        _uiState.value.homeMode
                    }
                    _uiState.update {
                        it.copy(
                            isAccountConnected = connected,
                            accountName = name,
                            accountAvatarUrl = photo,
                            homeMode = targetMode,
                        )
                    }
                    val force = connected != prevConnected
                    if (force && tabVisible && hasBecomeVisible) {
                        loadActiveMode(forceRefresh = true)
                    } else if (force) {
                        pendingInitialForceRefresh = true
                    }
                }
        }
        viewModelScope.launch {
            repository.savedPlaylists.collect {
                if (_uiState.value.homeMode == WatchHomeMode.LIBRARY) {
                    refreshLibrarySnapshotOnly()
                }
            }
        }
        viewModelScope.launch {
            repository.followedChannels.collect {
                if (_uiState.value.homeMode == WatchHomeMode.LIBRARY) {
                    refreshLibrarySnapshotOnly()
                }
            }
        }
        viewModelScope.launch {
            repository.localHistory.collect { hist ->
                _uiState.update { it.copy(continueWatching = hist.take(10)) }
                if (_uiState.value.homeMode == WatchHomeMode.LIBRARY) {
                    refreshLibrarySnapshotOnly()
                }
            }
        }
        viewModelScope.launch {
            repository.resumePositions.collect { positions ->
                _uiState.update { it.copy(resumePositions = positions) }
            }
        }
        viewModelScope.launch {
            queueStore.queueState.collect { q ->
                _uiState.update { it.copy(activeQueueState = q) }
            }
        }
    }

    fun setTabVisible(visible: Boolean) {
        tabVisible = visible
        sessionCoordinator.setWatchTabActive(visible)
    }

    fun onVisible() {
        if (hasBecomeVisible && !pendingInitialForceRefresh) return
        hasBecomeVisible = true
        val force = pendingInitialForceRefresh
        pendingInitialForceRefresh = false
        loadActiveMode(forceRefresh = force)
    }

    fun selectHomeMode(mode: WatchHomeMode) {
        if (_uiState.value.homeMode == mode && !_uiState.value.isSearchMode && _uiState.value.feedError == null) {
            return
        }
        _uiState.update { it.copy(homeMode = mode, isSearchMode = false, feedError = null) }
        loadActiveMode(forceRefresh = false)
    }

    fun selectCategory(category: WatchCategory) {
        _uiState.update {
            it.copy(homeMode = WatchHomeMode.EXPLORE, selectedCategory = category, isSearchMode = false)
        }
        loadActiveMode(forceRefresh = false)
    }

    fun refreshFeed() {
        loadActiveMode(forceRefresh = true)
    }

    private fun loadActiveMode(forceRefresh: Boolean) {
        loadMoreFeedJob?.cancel()
        postsEnrichJob?.cancel()
        lastCommunityCreators = emptyList()
        _uiState.update { state ->
            if (forceRefresh) state.copy(isLoadingMoreFeed = false)
            else state.copy(feedItems = emptyList(), feedPosts = emptyList(), subscribedChannels = emptyList(),
                feedContinuation = null, isLoadingMoreFeed = false)
        }
        when (_uiState.value.homeMode) {
            WatchHomeMode.FOR_YOU -> loadForYou(forceRefresh)
            WatchHomeMode.SUBSCRIPTIONS -> loadSubscriptions(forceRefresh)
            WatchHomeMode.SHORTS -> loadShorts(forceRefresh)
            WatchHomeMode.LIBRARY -> loadLibrary(forceRefresh)
            WatchHomeMode.EXPLORE -> loadCategory(_uiState.value.selectedCategory, forceRefresh)
        }
    }

    private fun loadShorts(forceRefresh: Boolean) {
        feedJob?.cancel()
        _uiState.update {
            it.copy(
                isFeedLoading = it.feedItems.isEmpty() || !forceRefresh,
                isRefreshing = forceRefresh,
                feedError = null,
            )
        }
        feedJob = viewModelScope.launch {
            try {
                val page = repository.fetchShortsFeed(continuationToken = null)
                _uiState.update {
                    it.copy(
                        feedItems = page.items,
                        feedContinuation = page.continuationToken,
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = if (page.items.isEmpty()) "Couldn't load Shorts right now." else null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = e.message ?: "Failed to load Shorts",
                    )
                }
            }
        }
    }

    fun selectHomeContentFilter(filter: WatchFeedContentFilter) {
        _uiState.update { it.copy(homeContentFilter = filter) }
        if (filter == WatchFeedContentFilter.POSTS && _uiState.value.feedPosts.isEmpty()) {
            enrichCommunityPostsAsync(lastCommunityCreators, _uiState.value.feedPosts)
        }
    }

    fun togglePostLike(postId: String) {
        _uiState.update { cur ->
            val next = if (postId in cur.likedPostIds) cur.likedPostIds - postId else cur.likedPostIds + postId
            cur.copy(likedPostIds = next)
        }
    }

    fun votePostPoll(postId: String, choiceIndex: Int) {
        _uiState.update { cur ->
            cur.copy(votedPollChoices = cur.votedPollChoices + (postId to choiceIndex))
        }
    }

    private fun enrichCommunityPostsAsync(channelIds: List<String>, existingPosts: List<WatchPostItem>) {
        if (existingPosts.isNotEmpty() || !trafficGuard.shouldAllowLowPriorityWork()) return
        val targets = channelIds.distinct().take(1)
        if (targets.isEmpty()) return
        postsEnrichJob?.cancel()
        postsEnrichJob = viewModelScope.launch {
            val fetched = cancellableRunCatching {
                repository.fetchCreatorCommunityPosts(targets, maxCreators = 1)
            }.getOrDefault(emptyList())
            if (fetched.isNotEmpty()) {
                _uiState.update { cur ->
                    cur.copy(feedPosts = (cur.feedPosts + fetched).distinctBy { it.postId })
                }
            }
        }
    }

    private fun loadForYou(forceRefresh: Boolean) {
        feedJob?.cancel()
        postsEnrichJob?.cancel()
        _uiState.update {
            it.copy(
                isFeedLoading = it.feedItems.isEmpty() || !forceRefresh,
                isRefreshing = forceRefresh,
                feedError = null,
            )
        }
        feedJob = viewModelScope.launch {
            try {
                val page = repository.fetchRichHomeFeed(continuationToken = null, forceRefresh = forceRefresh)
                _uiState.update {
                    it.copy(
                        feedItems = page.videos,
                        feedPosts = page.posts,
                        feedContinuation = page.continuationToken,
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = if (page.videos.isEmpty() && page.posts.isEmpty()) "Couldn't load your feed right now." else null,
                    )
                }
                lastCommunityCreators = (page.videos.mapNotNull { it.channelId } +
                    repository.followedChannels.value.map { it.channelId }).distinct()
                if (_uiState.value.homeContentFilter == WatchFeedContentFilter.POSTS) {
                    enrichCommunityPostsAsync(lastCommunityCreators, page.posts)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = e.message ?: "Failed to load YouTube feed",
                    )
                }
            }
        }
    }

    private fun loadSubscriptions(forceRefresh: Boolean) {
        feedJob?.cancel()
        postsEnrichJob?.cancel()
        _uiState.update {
            it.copy(
                isFeedLoading = it.feedItems.isEmpty() || !forceRefresh,
                isRefreshing = forceRefresh,
                feedError = null,
            )
        }
        feedJob = viewModelScope.launch {
            try {
                val page = repository.fetchSubscriptionsFeed(continuationToken = null, forceRefresh = forceRefresh)
                _uiState.update {
                    it.copy(
                        subscribedChannels = page.channels,
                        feedItems = page.videos,
                        feedPosts = page.posts,
                        feedContinuation = page.continuationToken,
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = null,
                    )
                }
                lastCommunityCreators = (page.channels.map { it.channelId } +
                    page.videos.mapNotNull { it.channelId }).distinct()
                if (_uiState.value.homeContentFilter == WatchFeedContentFilter.POSTS) {
                    enrichCommunityPostsAsync(lastCommunityCreators, page.posts)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = e.message ?: "Failed to load Subscriptions",
                    )
                }
            }
        }
    }

    private fun loadLibrary(forceRefresh: Boolean) {
        feedJob?.cancel()
        _uiState.update {
            it.copy(isFeedLoading = !forceRefresh, isRefreshing = forceRefresh, feedError = null)
        }
        feedJob = viewModelScope.launch {
            try {
                val lib = repository.fetchAccountLibrary()
                _uiState.update {
                    it.copy(
                        libraryData = lib,
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = e.message ?: "Failed to load Watch Library",
                    )
                }
            }
        }
    }

    private fun refreshLibrarySnapshotOnly() {
        _uiState.update { state ->
            state.copy(
                libraryData = state.libraryData.copy(
                    playlists = (state.libraryData.playlists + repository.savedPlaylists.value).distinctBy { it.playlistId },
                    followedChannels = repository.followedChannels.value,
                    historyVideos = (repository.localHistory.value + state.libraryData.historyVideos).distinctBy { it.videoId }.take(20),
                ),
            )
        }
    }

    private fun loadCategory(category: WatchCategory, forceRefresh: Boolean = false) {
        feedJob?.cancel()
        val cached = if (!forceRefresh) categoryCache[category] else null
        if (cached != null) {
            _uiState.update {
                it.copy(
                    selectedCategory = category,
                    feedItems = cached,
                    feedContinuation = null,
                    isFeedLoading = false,
                    isRefreshing = false,
                    feedError = null,
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                selectedCategory = category,
                isFeedLoading = it.feedItems.isEmpty() || !forceRefresh,
                isRefreshing = forceRefresh,
                feedError = null,
            )
        }

        feedJob = viewModelScope.launch {
            try {
                val items = repository.fetchCategoryFeed(category)
                if (items.isNotEmpty()) categoryCache[category] = items
                _uiState.update {
                    it.copy(
                        feedItems = items,
                        feedContinuation = null,
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = if (items.isEmpty()) "Couldn't load videos right now." else null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isFeedLoading = false,
                        isRefreshing = false,
                        feedError = e.message ?: "Failed to load videos",
                    )
                }
            }
        }
    }

    fun loadMoreFeed() {
        val token = _uiState.value.feedContinuation ?: return
        if (_uiState.value.isLoadingMoreFeed || _uiState.value.isFeedLoading || _uiState.value.isRefreshing) return
        val mode = _uiState.value.homeMode
        loadMoreFeedJob?.cancel()
        loadMoreFeedJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreFeed = true) }
            try {
                when (mode) {
                    WatchHomeMode.FOR_YOU -> {
                        val next = repository.fetchRichHomeFeed(token)
                        _uiState.update { st ->
                            st.copy(
                                feedItems = (st.feedItems + next.videos).distinctBy { it.videoId },
                                feedPosts = (st.feedPosts + next.posts).distinctBy { it.postId },
                                feedContinuation = next.continuationToken,
                                isLoadingMoreFeed = false,
                            )
                        }
                    }
                    WatchHomeMode.SUBSCRIPTIONS -> {
                        val next = repository.fetchSubscriptionsFeed(token)
                        _uiState.update { st ->
                            st.copy(
                                feedItems = (st.feedItems + next.videos).distinctBy { it.videoId },
                                feedPosts = (st.feedPosts + next.posts).distinctBy { it.postId },
                                feedContinuation = next.continuationToken,
                                isLoadingMoreFeed = false,
                            )
                        }
                    }
                    WatchHomeMode.SHORTS -> {
                        val next = repository.fetchShortsFeed(continuationToken = token)
                        _uiState.update { st ->
                            st.copy(
                                feedItems = (st.feedItems + next.items).distinctBy { it.videoId },
                                feedContinuation = next.continuationToken,
                                isLoadingMoreFeed = false,
                            )
                        }
                    }
                    else -> _uiState.update { it.copy(isLoadingMoreFeed = false) }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoadingMoreFeed = false) }
            }
        }
    }

    fun prepareSinglePlay(item: WatchVideoItem, contextList: List<WatchVideoItem>? = null) {
        val list = contextList?.takeIf { it.isNotEmpty() }
        if (list != null) {
            val idx = list.indexOfFirst { it.videoId == item.videoId }
            if (idx >= 0) {
                queueStore.playQueue(list, idx, sourceTitle = _uiState.value.homeMode.label)
                return
            }
        }
        queueStore.playSingle(item, sourceTitle = item.channelName)
    }

    fun watchNext(item: WatchVideoItem) {
        queueStore.enqueueNext(item)
        _uiState.update { it.copy(toastMessage = "Added \"${item.title}\" to Watch Next") }
    }

    fun saveToWatchLater(item: WatchVideoItem) {
        viewModelScope.launch {
            val (localSaved, syncedYt) = repository.toggleSaveWatchLater(item)
            val msg = when {
                localSaved && syncedYt -> "Saved to YouTube Watch Later"
                localSaved -> "Saved to Watch Later"
                else -> "Removed from Watch Later"
            }
            _uiState.update { it.copy(toastMessage = msg) }
        }
    }

    fun clearWatchHistory() {
        repository.clearLocalWatchHistory()
        _uiState.update { state ->
            state.copy(
                libraryData = state.libraryData.copy(historyVideos = emptyList()),
                toastMessage = "Watch history cleared",
            )
        }
    }

    // Search Mode
    fun setSearchMode(enabled: Boolean) {
        _uiState.update { state ->
            if (!enabled) {
                searchDebounceJob?.cancel()
                searchJob?.cancel()
                suggestionsJob?.cancel()
                loadMoreSearchJob?.cancel()
                state.copy(isSearchMode = false, isSearching = false, isLoadingMoreSearch = false, suggestions = emptyList(), searchError = null)
            } else {
                state.copy(isSearchMode = true)
            }
        }
    }

    fun setSearchQuery(query: String) {
        loadMoreSearchJob?.cancel()
        _uiState.update { it.copy(searchQuery = query, searchEntities = emptyList(), searchContinuation = null,
            suggestions = emptyList(), isSearching = false, isLoadingMoreSearch = false, searchError = null) }
        searchDebounceJob?.cancel()
        searchJob?.cancel()
        suggestionsJob?.cancel()

        if (query.isBlank()) {
            _uiState.update {
                it.copy(
                    searchEntities = emptyList(),
                    searchContinuation = null,
                    suggestions = emptyList(),
                    isSearching = false,
                    searchError = null,
                )
            }
            return
        }

        if (parseDirectLink(query) != null) {
            _uiState.update { it.copy(suggestions = emptyList()) }
            return
        }

        suggestionsJob = viewModelScope.launch {
            delay(80L)
            val list = repository.getWatchSuggestions(query)
            if (_uiState.value.searchQuery == query) {
                _uiState.update { it.copy(suggestions = list) }
            }
        }

        searchDebounceJob = viewModelScope.launch {
            delay(450L)
            runSearch(query, saveHistory = false)
        }
    }

    fun setSearchFilter(filter: WatchSearchFilter) {
        if (_uiState.value.searchFilter == filter) return
        _uiState.update { it.copy(searchFilter = filter, searchEntities = emptyList(), searchContinuation = null) }
        val q = _uiState.value.searchQuery.trim()
        if (q.isNotBlank()) {
            executeSearch(q)
        }
    }

    fun parseDirectLink(raw: String): WatchDirectLinkTarget? {
        WatchUrlAndTimeUtils.parseYouTubePlaylistId(raw)?.let { return WatchDirectLinkTarget.Playlist(it) }
        WatchUrlAndTimeUtils.parseYouTubeVideoLink(raw)?.let { return WatchDirectLinkTarget.Video(it.videoId, it.isShortFormUrl) }
        WatchUrlAndTimeUtils.parseYouTubeChannelTarget(raw)?.let { return WatchDirectLinkTarget.Channel(it) }
        return null
    }

    fun executeSearchOrDirectLink(query: String = _uiState.value.searchQuery): WatchDirectLinkTarget? {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return null

        val direct = parseDirectLink(trimmed)
        if (direct != null) {
            repository.addSearchHistory(trimmed)
            return direct
        }

        executeSearch(trimmed)
        return null
    }

    private fun executeSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        searchDebounceJob?.cancel()
        searchJob?.cancel()
        suggestionsJob?.cancel()
        loadMoreSearchJob?.cancel()
        _uiState.update {
            it.copy(
                isSearchMode = true,
                isLoadingMoreSearch = false,
                searchContinuation = null,
                searchQuery = trimmed,
                suggestions = emptyList(),
                searchError = null,
            )
        }
        searchJob = viewModelScope.launch {
            runSearch(trimmed, saveHistory = true)
        }
    }

    private suspend fun runSearch(query: String, saveHistory: Boolean) {
        val filter = _uiState.value.searchFilter
        _uiState.update { it.copy(isSearching = true, searchError = null) }
        if (saveHistory) repository.addSearchHistory(query)
        try {
            val page = repository.searchMixed(query = query, filter = filter)
            if (_uiState.value.searchQuery.trim() != query.trim() || _uiState.value.searchFilter != filter) return
            _uiState.update {
                it.copy(
                    searchEntities = page.entities,
                    searchContinuation = page.continuationToken,
                    isSearching = false,
                    searchError = null,
                )
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isSearching = false,
                    searchError = e.message ?: "Video search failed",
                )
            }
        }
    }

    fun loadMoreSearchResults() {
        val token = _uiState.value.searchContinuation ?: return
        if (_uiState.value.isLoadingMoreSearch || _uiState.value.isSearching) return
        val currentQuery = _uiState.value.searchQuery
        val currentFilter = _uiState.value.searchFilter

        loadMoreSearchJob?.cancel()
        loadMoreSearchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreSearch = true) }
            try {
                val page = cancellableRunCatching {
                    repository.searchMixed(
                        query = currentQuery,
                        continuationToken = token,
                        filter = currentFilter,
                    )
                }.getOrNull()
                if (_uiState.value.searchQuery == currentQuery && _uiState.value.searchFilter == currentFilter && page != null) {
                    _uiState.update { state ->
                        val merged = (state.searchEntities + page.entities).distinctBy { it.stableKey }
                        state.copy(
                            searchEntities = merged,
                            searchContinuation = page.continuationToken,
                            isLoadingMoreSearch = false,
                        )
                    }
                } else {
                    _uiState.update { it.copy(isLoadingMoreSearch = false) }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoadingMoreSearch = false) }
            }
        }
    }

    fun removeRecentSearch(query: String) = repository.removeSearchHistory(query)
    fun clearRecentSearches() = repository.clearSearchHistory()
    fun clearToast() = _uiState.update { it.copy(toastMessage = null) }
}
