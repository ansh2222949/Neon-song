package com.neonsong.app.data.watch

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated local Watch Library persistence (followed channels, bookmarked playlists,
 * Watch Later fallback & Watch History) kept completely separate from Room music tables.
 */
@Singleton
class WatchLibraryLocalStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _followedChannels = MutableStateFlow(loadList<WatchChannelSummary>(KEY_CHANNELS))
    val followedChannels: StateFlow<List<WatchChannelSummary>> = _followedChannels.asStateFlow()

    private val _savedPlaylists = MutableStateFlow(loadList<WatchPlaylistSummary>(KEY_PLAYLISTS))
    val savedPlaylists: StateFlow<List<WatchPlaylistSummary>> = _savedPlaylists.asStateFlow()

    private val _watchHistory = MutableStateFlow(loadList<WatchVideoItem>(KEY_HISTORY))
    val watchHistory: StateFlow<List<WatchVideoItem>> = _watchHistory.asStateFlow()

    private val _watchLater = MutableStateFlow(loadList<WatchVideoItem>(KEY_WATCH_LATER))
    val watchLater: StateFlow<List<WatchVideoItem>> = _watchLater.asStateFlow()

    private val resumeStore = OrderedWatchResumeStore(
        loadMap(KEY_RESUME_POSITIONS), CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ) { positions -> saveMap(KEY_RESUME_POSITIONS, positions) }
    val resumePositions: StateFlow<Map<String, Long>> = resumeStore.positions

    fun isChannelFollowed(channelId: String): Boolean =
        _followedChannels.value.any { it.channelId == channelId }

    fun setChannelFollowed(channel: WatchChannelSummary, followed: Boolean) {
        val current = _followedChannels.value.toMutableList()
        current.removeAll { it.channelId == channel.channelId }
        if (followed) current.add(0, channel)
        val capped = current.take(100)
        saveList(KEY_CHANNELS, capped)
        _followedChannels.value = capped
    }

    fun isPlaylistSaved(playlistId: String): Boolean =
        _savedPlaylists.value.any { it.playlistId == playlistId }

    fun togglePlaylistSaved(playlist: WatchPlaylistSummary): Boolean {
        val current = _savedPlaylists.value.toMutableList()
        val existed = current.removeAll { it.playlistId == playlist.playlistId }
        val nowSaved = !existed
        if (nowSaved) current.add(0, playlist)
        val capped = current.take(100)
        saveList(KEY_PLAYLISTS, capped)
        _savedPlaylists.value = capped
        return nowSaved
    }

    fun isInWatchLater(videoId: String): Boolean =
        _watchLater.value.any { it.videoId == videoId }

    fun addOrToggleWatchLater(item: WatchVideoItem, forceAdd: Boolean = false): Boolean {
        val current = _watchLater.value.toMutableList()
        val existed = current.removeAll { it.videoId == item.videoId }
        val nowSaved = if (forceAdd) true else !existed
        if (nowSaved) current.add(0, item)
        val capped = current.take(200)
        saveList(KEY_WATCH_LATER, capped)
        _watchLater.value = capped
        return nowSaved
    }

    fun recordHistory(item: WatchVideoItem) {
        if (item.videoId.isBlank()) return
        val current = _watchHistory.value.toMutableList()
        current.removeAll { it.videoId == item.videoId }
        current.add(0, item)
        val capped = current.take(50)
        saveList(KEY_HISTORY, capped)
        _watchHistory.value = capped
    }

    fun clearHistory() {
        saveList(KEY_HISTORY, emptyList<WatchVideoItem>())
        _watchHistory.value = emptyList()
    }

    fun getResumePositionMs(videoId: String): Long = resumeStore.get(videoId.trim())

    fun saveResumePosition(videoId: String, positionMs: Long, durationMs: Long) {
        val id = videoId.trim()
        if (id.isEmpty()) return
        val nearEnd = durationMs > 0L && positionMs >= (durationMs * 0.92f).toLong()
        resumeStore.save(id, positionMs.takeIf { it >= MIN_RESUME_SAVE_MS && !nearEnd })
    }

    private inline fun <reified T> loadList(key: String): List<T> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<T>>(raw) }.getOrDefault(emptyList())
    }

    private inline fun <reified T> saveList(key: String, list: List<T>) {
        prefs.edit().putString(key, json.encodeToString(list)).apply()
    }

    private fun loadMap(key: String): Map<String, Long> {
        val raw = prefs.getString(key, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
    }

    private fun saveMap(key: String, map: Map<String, Long>) {
        // Already running on Dispatchers.IO inside OrderedWatchResumeStore; commit()
        // writes directly on IO instead of queueing onto the main-thread QueuedWork.
        prefs.edit().putString(key, json.encodeToString(map)).commit()
    }

    companion object {
        private const val PREFS_NAME = "neonsong_watch_library"
        private const val KEY_CHANNELS = "followed_channels"
        private const val KEY_PLAYLISTS = "saved_playlists"
        private const val KEY_HISTORY = "watch_history"
        private const val KEY_WATCH_LATER = "watch_later"
        private const val KEY_RESUME_POSITIONS = "resume_positions"
        private const val MIN_RESUME_SAVE_MS = 10_000L
        internal const val MAX_RESUME_ENTRIES = 200
    }
}

/** One writer owns the ordered map. Pending values make an immediate reopen see the latest seek. */
internal class OrderedWatchResumeStore(
    initial: Map<String, Long>,
    ioScope: CoroutineScope,
    private val maxEntries: Int = WatchLibraryLocalStore.MAX_RESUME_ENTRIES,
    persist: (Map<String, Long>) -> Unit,
) {
    private class Change(val id: String, val position: Long?)
    private val changes = Channel<Change>(Channel.UNLIMITED)
    private val pending = mutableMapOf<String, Change>()
    private val published = MutableStateFlow(initial)
    val positions = published.asStateFlow()

    init {
        ioScope.launch {
            val ordered = LinkedHashMap(initial)
            for (first in changes) {
                val batch = mutableListOf(first)
                while (true) {
                    batch += changes.tryReceive().getOrNull() ?: break
                }
                var changed = false
                for (change in batch) {
                    val removed = ordered.remove(change.id)
                    if (change.position != null) ordered[change.id] = change.position
                    while (ordered.size > maxEntries) ordered.remove(ordered.keys.first())
                    if (removed != null || change.position != null) changed = true
                }
                val snapshot = if (changed) ordered.toMap() else null
                if (snapshot != null) published.value = snapshot
                synchronized(pending) {
                    for (change in batch) {
                        pending.remove(change.id, change)
                    }
                }
                if (snapshot != null) {
                    try {
                        persist(snapshot)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (error: Exception) {
                        android.util.Log.w("WatchLibrary", "Could not persist resume positions", error)
                    }
                }
            }
        }
    }

    fun get(id: String): Long = synchronized(pending) {
        val change = pending[id]
        if (change == null) published.value[id] ?: 0L else change.position ?: 0L
    }

    fun save(id: String, position: Long?) {
        val change = Change(id, position)
        synchronized(pending) {
            pending[id] = change
            changes.trySend(change)
        }
    }
}
