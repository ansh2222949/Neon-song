package com.neonsong.app.data.search

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared local SharedPreferences-backed search history store.
 * Separate instances preserve isolation between Music search and General Video search.
 */
open class LocalSearchHistoryStore(
    context: Context,
    prefsName: String,
    private val keyName: String = "recent_queries",
    private val maxItems: Int = 25,
) {
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _history = MutableStateFlow<List<String>>(loadHistory())
    val history: StateFlow<List<String>> = _history.asStateFlow()

    fun add(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        val current = _history.value.toMutableList()
        current.removeAll { it.equals(trimmed, ignoreCase = true) }
        current.add(0, trimmed)
        val capped = current.take(maxItems)
        saveHistory(capped)
        _history.value = capped
    }

    fun remove(query: String) {
        val current = _history.value.toMutableList()
        current.removeAll { it.equals(query, ignoreCase = true) }
        saveHistory(current)
        _history.value = current
    }

    fun clear() {
        saveHistory(emptyList())
        _history.value = emptyList()
    }

    private fun loadHistory(): List<String> {
        val raw = prefs.getString(keyName, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    private fun saveHistory(list: List<String>) {
        val encoded = json.encodeToString(list)
        prefs.edit().putString(keyName, encoded).apply()
    }
}

@Singleton
class SearchHistoryRepository @Inject constructor(
    @ApplicationContext context: Context,
) : LocalSearchHistoryStore(context = context, prefsName = "neonsong_search_history")

@Singleton
class WatchSearchHistoryRepository @Inject constructor(
    @ApplicationContext context: Context,
) : LocalSearchHistoryStore(context = context, prefsName = "neonsong_watch_search_history")
