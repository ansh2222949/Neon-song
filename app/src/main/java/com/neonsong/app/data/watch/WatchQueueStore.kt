package com.neonsong.app.data.watch

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated Watch video queue manager (Play All, Shuffle, Next, Previous, Watch Next).
 * Completely separate from [com.neonsong.app.playback.MusicPlayer] and music queues.
 */
@Singleton
class WatchQueueStore @Inject constructor() {
    private val _queueState = MutableStateFlow(WatchQueueState())
    val queueState: StateFlow<WatchQueueState> = _queueState.asStateFlow()

    fun playSingle(item: WatchVideoItem, sourceTitle: String = "Watch") {
        _queueState.update { current ->
            current.copy(
                items = listOf(item),
                currentIndex = 0,
                sourceTitle = sourceTitle,
            )
        }
    }

    fun playQueue(items: List<WatchVideoItem>, startIndex: Int = 0, sourceTitle: String) {
        if (items.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, items.lastIndex)
        _queueState.update { current ->
            current.copy(
                items = items.distinctBy { it.videoId },
                currentIndex = safeIdx,
                sourceTitle = sourceTitle,
            )
        }
    }

    fun syncCurrentVideo(item: WatchVideoItem, fallbackSource: String = "Watch") {
        _queueState.update { current ->
            val existingIdx = current.items.indexOfFirst { it.videoId == item.videoId }
            if (existingIdx >= 0) {
                val updatedList = current.items.toMutableList().apply { set(existingIdx, item) }
                current.copy(items = updatedList, currentIndex = existingIdx)
            } else {
                current.copy(
                    items = listOf(item),
                    currentIndex = 0,
                    sourceTitle = fallbackSource,
                )
            }
        }
    }

    fun enqueueNext(item: WatchVideoItem) {
        _queueState.update { current ->
            if (current.items.isEmpty() || current.currentIndex !in current.items.indices) {
                return@update current.copy(items = listOf(item), currentIndex = 0, sourceTitle = "Up Next")
            }
            val mutable = current.items.toMutableList()
            val curId = current.currentItem?.videoId
            if (curId == item.videoId) return@update current
            val existing = mutable.indexOfFirst { it.videoId == item.videoId }
            var newCurrentIndex = current.currentIndex
            if (existing >= 0) {
                mutable.removeAt(existing)
                if (existing < newCurrentIndex) newCurrentIndex -= 1
            }
            val insertAt = (newCurrentIndex + 1).coerceIn(0, mutable.size)
            mutable.add(insertAt, item)
            current.copy(items = mutable, currentIndex = newCurrentIndex)
        }
    }

    fun nextVideo(): WatchVideoItem? {
        var picked: WatchVideoItem? = null
        _queueState.update { current ->
            if (current.currentIndex + 1 in current.items.indices) {
                val nextIdx = current.currentIndex + 1
                picked = current.items[nextIdx]
                current.copy(currentIndex = nextIdx)
            } else {
                current
            }
        }
        return picked
    }

    fun previousVideo(): WatchVideoItem? {
        var picked: WatchVideoItem? = null
        _queueState.update { current ->
            if (current.currentIndex - 1 in current.items.indices) {
                val prevIdx = current.currentIndex - 1
                picked = current.items[prevIdx]
                current.copy(currentIndex = prevIdx)
            } else {
                current
            }
        }
        return picked
    }

    fun selectIndex(index: Int): WatchVideoItem? {
        var picked: WatchVideoItem? = null
        _queueState.update { current ->
            if (index in current.items.indices) {
                picked = current.items[index]
                current.copy(currentIndex = index)
            } else {
                current
            }
        }
        return picked
    }

    fun toggleAutoPlayNext() {
        _queueState.update { it.copy(autoPlayNext = !it.autoPlayNext) }
    }

    fun removeAt(index: Int) {
        _queueState.update { current ->
            if (index !in current.items.indices || current.items.size <= 1) return@update current
            val mutable = current.items.toMutableList()
            mutable.removeAt(index)
            val newIdx = when {
                index < current.currentIndex -> (current.currentIndex - 1).coerceAtLeast(0)
                index == current.currentIndex -> current.currentIndex.coerceIn(0, mutable.lastIndex)
                else -> current.currentIndex
            }
            current.copy(items = mutable, currentIndex = newIdx)
        }
    }

    fun clearUpcoming() {
        _queueState.update { current ->
            val curItem = current.currentItem ?: return@update WatchQueueState()
            current.copy(items = listOf(curItem), currentIndex = 0)
        }
    }

    /**
     * When only a single video is queued (e.g. from a deep link or single card tap), seeds
     * YouTube's related Up Next items so Autoplay Next transitions continuously without interruption.
     */
    fun seedRelatedIfSingle(related: List<WatchVideoItem>) {
        if (related.isEmpty()) return
        _queueState.update { current ->
            val curItem = current.currentItem ?: return@update current
            if (current.items.size > 1) return@update current
            val appended = related.filter { it.videoId != curItem.videoId }
            if (appended.isEmpty()) return@update current
            current.copy(
                items = (listOf(curItem) + appended).distinctBy { it.videoId },
                currentIndex = 0,
            )
        }
    }
}
