package com.neonsong.app.ui.search

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.search.SearchHistoryRepository
import com.neonsong.app.data.search.SearchRepository
import com.neonsong.app.data.search.SearchResultItem
import com.neonsong.app.data.search.SearchTab
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.util.cancellableRunCatching
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SearchStatus { IDLE, LOADING, EMPTY, RESULTS, ERROR }

@Immutable
data class SearchUiState(
    val query: String = "",
    val tab: SearchTab = SearchTab.TRACKS,
    val status: SearchStatus = SearchStatus.IDLE,
    val results: List<SearchResultItem> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val isShowingSuggestions: Boolean = false,
    val errorMessage: String? = null,
)

internal fun SearchUiState.forQuery(text: String) = copy(
    query = text,
    status = SearchStatus.IDLE,
    results = emptyList(),
    suggestions = emptyList(),
    isShowingSuggestions = text.isNotBlank(),
    errorMessage = null,
)


/**
 * YouTube Music & Last.fm search with live auto-complete suggestions,
 * persistent search history, debounced search, and multi-tab results.
 */
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val repository: SearchRepository,
    private val historyRepository: SearchHistoryRepository,
    private val musicPlayer: MusicPlayer,
    private val settingsPreferences: SettingsPreferences,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    val isWatchEnabled: StateFlow<Boolean> = settingsPreferences.settings
        .map { it.generalYouTubeVideosEnabled }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private var debounceJob: Job? = null
    private var searchJob: Job? = null
    private var suggestionsJob: Job? = null
    private var searchQueueJob: Job? = null
    private var lastIssuedQuery: String = ""

    init {
        viewModelScope.launch {
            historyRepository.history.collect { history ->
                _uiState.update { it.copy(recentSearches = history) }
            }
        }
        viewModelScope.launch {
            isWatchEnabled.collect { enabled ->
                if (!enabled && _uiState.value.tab == SearchTab.VIDEOS) {
                    setTab(SearchTab.TRACKS)
                }
            }
        }
    }

    fun setQuery(query: String) {
        _uiState.update { it.forQuery(query) }
        debounceJob?.cancel()
        searchJob?.cancel()
        suggestionsJob?.cancel()

        if (query.isBlank()) return

        // Fast suggestions debounce (60ms for instant feel)
        suggestionsJob = viewModelScope.launch {
            delay(60)
            val suggestions = repository.getSuggestions(query)
            if (_uiState.value.query == query) {
                _uiState.update { it.copy(suggestions = suggestions) }
            }
        }

        // Full search results debounce (400ms)
        debounceJob = viewModelScope.launch {
            delay(400)
            runSearch(query, saveToHistory = false)
        }
    }

    fun setTab(tab: SearchTab) {
        if (_uiState.value.tab == tab) return
        _uiState.update {
            it.copy(
                tab = tab,
                isShowingSuggestions = false,
                results = emptyList(),
                errorMessage = null,
                status = if (it.query.isBlank()) SearchStatus.IDLE else SearchStatus.LOADING,
            )
        }
        val q = _uiState.value.query
        if (q.isNotBlank()) {
            debounceJob?.cancel()
            searchJob?.cancel()
            suggestionsJob?.cancel()
            searchJob = viewModelScope.launch { runSearch(q, saveToHistory = false) }
        }
    }

    fun searchNow() {
        val q = _uiState.value.query
        if (q.isBlank()) return
        executeSearch(q)
    }

    fun executeSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        debounceJob?.cancel()
        searchJob?.cancel()
        suggestionsJob?.cancel()
        _uiState.update {
            it.copy(
                query = trimmed,
                status = SearchStatus.LOADING,
                results = emptyList(),
                isShowingSuggestions = false,
                errorMessage = null,
            )
        }
        searchJob = viewModelScope.launch { runSearch(trimmed, saveToHistory = true) }
    }

    fun removeRecentSearch(query: String) {
        historyRepository.remove(query)
    }

    fun clearRecentSearches() {
        historyRepository.clear()
    }

    fun dismissSuggestions() {
        _uiState.update { it.copy(isShowingSuggestions = false) }
    }

    fun playResult(item: SearchResultItem) {
        searchQueueJob?.cancel()
        val tab = _uiState.value.tab
        when (tab) {
            SearchTab.TRACKS -> {
                val selected = PlayableTrack(
                    title = item.name,
                    artist = item.artist.orEmpty(),
                    album = item.subtitle,
                    artworkUrl = item.artworkUrl,
                    videoId = item.videoId?.takeIf { it.isNotBlank() } ?: item.entityId?.takeIf { it.isNotBlank() },
                    durationMs = item.durationSeconds?.takeIf { it > 0 }?.times(1_000L),
                )
                // Start immediately. Similar song radio queue loads and extends infinitely.
                musicPlayer.play(selected, sourceLabel = "Search", startRadio = true)
            }
            SearchTab.ARTISTS, SearchTab.ALBUMS -> {
                searchQueueJob = viewModelScope.launch {
                    val tracks = cancellableRunCatching { repository.songsFor(item) }.getOrDefault(emptyList())
                    if (tracks.isNotEmpty()) {
                        musicPlayer.playQueue(tracks.map { track ->
                            PlayableTrack(
                                title = track.title,
                                artist = track.artist.takeUnless { it == "Unknown artist" } ?: item.artist ?: item.name,
                                album = track.album ?: if (tab == SearchTab.ALBUMS) item.name else null,
                                artworkUrl = track.artworkUrl ?: item.artworkUrl,
                                videoId = track.videoId,
                                durationMs = track.durationSeconds?.takeIf { it > 0 }?.times(1_000L),
                            )
                        }, sourceLabel = "Search")
                    }
                }
            }
            SearchTab.PLAYLISTS, SearchTab.USERS, SearchTab.VIDEOS -> Unit
        }
    }

    private suspend fun runSearch(query: String, saveToHistory: Boolean) {
        val tab = _uiState.value.tab
        lastIssuedQuery = query
        _uiState.update { it.copy(status = SearchStatus.LOADING, errorMessage = null) }
        if (saveToHistory) {
            historyRepository.add(query)
        }
        try {
            val results = repository.search(tab, query)
            // Stale-response guard: discard if the user has typed something
            // new since this call was issued.
            if (lastIssuedQuery != query || _uiState.value.query != query || _uiState.value.tab != tab) return
            _uiState.update {
                it.copy(
                    status = if (results.isEmpty()) SearchStatus.EMPTY else SearchStatus.RESULTS,
                    results = results,
                    errorMessage = null,
                    isShowingSuggestions = it.isShowingSuggestions && results.isNotEmpty(),
                )
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (lastIssuedQuery != query || _uiState.value.query != query || _uiState.value.tab != tab) return
            _uiState.update {
                it.copy(
                    status = SearchStatus.ERROR,
                    results = emptyList(),
                    isShowingSuggestions = false,
                    errorMessage = e.message ?: "Search failed. Check your connection.",
                )
            }
        }
    }

    fun clearQuery() {
        debounceJob?.cancel()
        searchJob?.cancel()
        suggestionsJob?.cancel()
        _uiState.update {
            it.copy(
                query = "",
                status = SearchStatus.IDLE,
                results = emptyList(),
                suggestions = emptyList(),
                isShowingSuggestions = false,
                errorMessage = null,
            )
        }
    }
}
