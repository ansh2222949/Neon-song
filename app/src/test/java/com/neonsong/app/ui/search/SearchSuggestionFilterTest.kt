package com.neonsong.app.ui.search

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SearchSuggestionFilterTest {

    @Test
    fun filterAutocompleteSuggestions_excludesMatchingRecentAndPreservesOrder() {
        val suggestions = listOf("daft punk", "daft punk homework", "daft punk discovery", "david bowie")
        val matchingRecent = listOf("daft punk", "daft punk discovery")

        val filtered = filterAutocompleteSuggestions(suggestions, matchingRecent)

        assertThat(filtered).containsExactly("daft punk homework", "david bowie").inOrder()
    }

    @Test
    fun filterAutocompleteSuggestions_returnsOriginalListWhenNoMatchingRecent() {
        val suggestions = listOf("radiohead", "massive attack")

        val filtered = filterAutocompleteSuggestions(suggestions, emptyList())

        assertThat(filtered).isSameInstanceAs(suggestions)
    }
}
