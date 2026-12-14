package com.neonsong.app.ui.watch

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.watch.WatchPlaylistDetail
import com.neonsong.app.data.watch.WatchPlaylistSummary
import com.neonsong.app.data.watch.WatchQueueStore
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

sealed interface WatchPlaylistUiState {
    data object Loading : WatchPlaylistUiState
    data class Success(
        val detail: WatchPlaylistDetail,
        val isBookmarked: Boolean = detail.isBookmarked,
        val isLoadingMore: Boolean = false,
        val filterQuery: String = "",
        val isReversed: Boolean = false,
        val toastMessage: String? = null,
    ) : WatchPlaylistUiState {
        val visibleVideos: List<WatchVideoItem>
            get() {
                val ordered = if (isReversed) detail.videos.asReversed() else detail.videos
                val q = filterQuery.trim()
                return if (q.isBlank()) ordered else ordered.filter {
                    it.title.contains(q, ignoreCase = true) ||
                        it.channelName.contains(q, ignoreCase = true)
                }
            }
    }
    data class Error(val message: String) : WatchPlaylistUiState
}

/**
 * ViewModel backing [WatchPlaylistDetailScreen] (ordered videos, Play All, Shuffle, Bookmark, Load More).
 */
@HiltViewModel
class WatchPlaylistDetailViewModel @Inject constructor(
    private val repository: YouTubeWatchRepository,
    private val queueStore: WatchQueueStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow<WatchPlaylistUiState>(WatchPlaylistUiState.Loading)
    val uiState: StateFlow<WatchPlaylistUiState> = _uiState.asStateFlow()

    private var loadedPlaylistId: String = ""
    private var loadJob: Job? = null

    fun loadPlaylist(playlistIdOrUrl: String, forceRefresh: Boolean = false) {
        val clean = playlistIdOrUrl.trim()
        if (clean.isBlank()) {
            _uiState.value = WatchPlaylistUiState.Error("Invalid playlist.")
            return
        }
        if (!forceRefresh && clean == loadedPlaylistId && _uiState.value is WatchPlaylistUiState.Success) {
            return
        }
        loadedPlaylistId = clean
        loadJob?.cancel()
        _uiState.value = WatchPlaylistUiState.Loading

        loadJob = viewModelScope.launch {
            try {
                val detail = repository.fetchPlaylistDetails(clean)
                _uiState.value = WatchPlaylistUiState.Success(detail = detail)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                _uiState.value = WatchPlaylistUiState.Error(e.message ?: "Failed to load playlist.")
            }
        }
    }

    fun setFilterQuery(query: String) {
        _uiState.update { state ->
            (state as? WatchPlaylistUiState.Success)?.copy(filterQuery = query) ?: state
        }
    }

    fun toggleReverseOrder() {
        _uiState.update { state ->
            (state as? WatchPlaylistUiState.Success)?.copy(isReversed = !state.isReversed) ?: state
        }
    }

    fun playFrom(index: Int): WatchVideoItem? {
        val current = _uiState.value as? WatchPlaylistUiState.Success ?: return null
        val list = current.visibleVideos
        if (list.isEmpty()) {
            _uiState.value = current.copy(toastMessage = "No videos match filter")
            return null
        }
        val safeIdx = index.coerceIn(0, list.lastIndex)
        queueStore.playQueue(list, startIndex = safeIdx, sourceTitle = current.detail.title)
        return list[safeIdx]
    }

    fun shuffle(): WatchVideoItem? {
        val current = _uiState.value as? WatchPlaylistUiState.Success ?: return null
        val list = current.visibleVideos
        if (list.isEmpty()) {
            _uiState.value = current.copy(toastMessage = "No videos to shuffle")
            return null
        }
        val shuffled = list.shuffled()
        queueStore.playQueue(shuffled, startIndex = 0, sourceTitle = "${current.detail.title} • Shuffle")
        return shuffled.first()
    }

    fun toggleBookmark() {
        val current = _uiState.value as? WatchPlaylistUiState.Success ?: return
        val detail = current.detail
        viewModelScope.launch {
            val summary = WatchPlaylistSummary(
                playlistId = detail.playlistId,
                title = detail.title,
                author = detail.author,
                authorChannelId = detail.authorChannelId,
                videoCountText = (detail.totalCount ?: detail.videos.size).let { "$it videos" },
                videoCount = detail.totalCount ?: detail.videos.size,
                thumbnailUrl = detail.thumbnailUrl,
            )
            val savedNow = cancellableRunCatching { repository.toggleBookmarkPlaylist(summary) }.getOrDefault(false)
            _uiState.update { state ->
                (state as? WatchPlaylistUiState.Success)?.copy(
                    isBookmarked = savedNow,
                    toastMessage = if (savedNow) "Saved to Watch Library" else "Removed from Watch Library",
                ) ?: state
            }
        }
    }

    fun loadMore() {
        val current = _uiState.value as? WatchPlaylistUiState.Success ?: return
        if (current.isLoadingMore || !current.detail.canLoadMore) return
        _uiState.value = current.copy(isLoadingMore = true)

        viewModelScope.launch {
            try {
                val updated = repository.loadMorePlaylistVideos(current.detail)
                _uiState.update { state ->
                    (state as? WatchPlaylistUiState.Success)?.copy(
                        detail = updated,
                        isLoadingMore = false,
                    ) ?: state
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _uiState.update { state ->
                    (state as? WatchPlaylistUiState.Success)?.copy(isLoadingMore = false) ?: state
                }
            }
        }
    }

    fun watchNext(item: WatchVideoItem) {
        queueStore.enqueueNext(item)
        _uiState.update { state ->
            (state as? WatchPlaylistUiState.Success)?.copy(toastMessage = "Added to Watch Next") ?: state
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
                (state as? WatchPlaylistUiState.Success)?.copy(toastMessage = msg) ?: state
            }
        }
    }

    fun clearToast() {
        _uiState.update { state ->
            (state as? WatchPlaylistUiState.Success)?.copy(toastMessage = null) ?: state
        }
    }
}
