package com.neonsong.app.ui.watch

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

enum class ActiveMediaSurface {
    NONE,
    MUSIC,
    WATCH,
}

/**
 * Lightweight coordination bridge keeping the isolated Watch Player, Watch Shorts Player,
 * and Music [PlayerHost] from colliding over Picture-in-Picture params, lockscreen controls,
 * or MiniPlayer chrome while enabling background/mini-player coexistence.
 */
@Singleton
class WatchSessionCoordinator @Inject constructor() {
    private val _isWatchPlayerActive = MutableStateFlow(false)
    val isWatchPlayerActive: StateFlow<Boolean> = _isWatchPlayerActive.asStateFlow()

    private val _isWatchShortsActive = MutableStateFlow(false)
    val isWatchShortsActive: StateFlow<Boolean> = _isWatchShortsActive.asStateFlow()

    private var isWatchTabActive = false
    private var isWatchPlaybackBusy = false

    private val _isWatchOrShortsActive = MutableStateFlow(false)
    /** True while Watch tab, Watch Player, Watch Shorts, or active Watch buffering/playback is active. */
    val isWatchOrShortsActive: StateFlow<Boolean> = _isWatchOrShortsActive.asStateFlow()

    private val _currentVideoId = MutableStateFlow<String?>(null)
    val currentVideoId: StateFlow<String?> = _currentVideoId.asStateFlow()

    private val _activeMediaSurface = MutableStateFlow(ActiveMediaSurface.NONE)
    val activeMediaSurface: StateFlow<ActiveMediaSurface> = _activeMediaSurface.asStateFlow()

    fun isWatchOrShortsActiveNow(): Boolean = _isWatchOrShortsActive.value

    private fun refreshWatchOrShortsActive() {
        _isWatchOrShortsActive.value =
            isWatchTabActive ||
            _isWatchPlayerActive.value ||
            _isWatchShortsActive.value ||
            isWatchPlaybackBusy
    }

    fun setWatchTabActive(active: Boolean) {
        isWatchTabActive = active
        refreshWatchOrShortsActive()
    }

    fun setWatchPlaybackBusy(busy: Boolean) {
        isWatchPlaybackBusy = busy
        refreshWatchOrShortsActive()
    }

    fun setWatchPlayerActive(active: Boolean, videoId: String? = null) {
        _isWatchPlayerActive.value = active
        if (active && !videoId.isNullOrBlank()) {
            _currentVideoId.value = videoId
            _activeMediaSurface.value = ActiveMediaSurface.WATCH
        } else if (!active && _currentVideoId.value == null) {
            _currentVideoId.value = null
        }
        refreshWatchOrShortsActive()
    }

    fun setWatchShortsActive(active: Boolean) {
        _isWatchShortsActive.value = active
        refreshWatchOrShortsActive()
    }

    fun markWatchActivated(videoId: String?) {
        if (!videoId.isNullOrBlank()) {
            _currentVideoId.value = videoId
        }
        _activeMediaSurface.value = ActiveMediaSurface.WATCH
        refreshWatchOrShortsActive()
    }

    fun markWatchCleared(hasActiveMusicTrack: Boolean) {
        _currentVideoId.update { null }
        _isWatchPlayerActive.value = false
        isWatchPlaybackBusy = false
        _activeMediaSurface.value = if (hasActiveMusicTrack) {
            ActiveMediaSurface.MUSIC
        } else {
            ActiveMediaSurface.NONE
        }
        refreshWatchOrShortsActive()
    }

    fun markMusicActivated() {
        _activeMediaSurface.value = ActiveMediaSurface.MUSIC
    }
}
