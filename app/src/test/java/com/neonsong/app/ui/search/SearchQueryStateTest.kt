package com.neonsong.app.ui.search

import com.neonsong.app.data.search.SearchResultItem
import com.neonsong.app.data.search.SearchTab
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchQueryStateTest {
    private val previous = SearchUiState(
        query = "old",
        tab = SearchTab.ARTISTS,
        status = SearchStatus.RESULTS,
        results = listOf(SearchResultItem("Old result")),
        suggestions = listOf("old suggestion"),
        recentSearches = listOf("recent"),
    )

    @Test fun typingClearsPreviousContentButPreservesTabAndHistory() {
        assertEquals(
            SearchUiState(query = "new", tab = previous.tab, recentSearches = previous.recentSearches, isShowingSuggestions = true),
            previous.forQuery("new"),
        )
    }

    @Test fun clearingAfterFailureRestoresBrowseMode() {
        val error = previous.copy(status = SearchStatus.ERROR, errorMessage = "offline")
        assertEquals(SearchUiState(tab = previous.tab, recentSearches = previous.recentSearches), error.forQuery(""))
    }
}
