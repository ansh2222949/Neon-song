package com.neonsong.app.ui.watch

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.ui.player.activeWatchVideo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WatchPlaybackUiStateGatingTest {

    @Test
    fun resumeMarkerOnlyAppearsForAnUnfinishedVideo() {
        val video = WatchVideoItem("video", "Title", "Channel", durationSeconds = 100)
        val positions = mapOf("video" to 25_000L)
        assertThat(video.resumeFraction(positions)).isEqualTo(0.25f)
        assertThat(video.copy(isLive = true).resumeFraction(positions)).isEqualTo(0f)
        assertThat(video.copy(isShort = true).resumeFraction(positions)).isEqualTo(0f)
        assertThat(video.copy(durationSeconds = null).resumeFraction(positions)).isEqualTo(0f)
        assertThat(video.resumeFraction(mapOf("video" to 9_999L))).isEqualTo(0f)
        assertThat(video.resumeFraction(mapOf("video" to 10_000L))).isEqualTo(0.1f)
        assertThat(video.resumeFraction(mapOf("video" to 92_000L))).isEqualTo(0f)
        assertThat(video.resumeFraction(mapOf("video" to 100_000L))).isEqualTo(0f)
    }

    @Test
    fun pollShortsPosition_stopsWhenPausedAndResumesWhenPlaying() = runTest {
        val isPlaying = MutableStateFlow(false)
        var samples = 0

        val job = launch {
            isPlaying.pollShortsPosition {
                samples++
            }
        }

        // Paused initially: zero wakeups over a full minute (~400 cycles if ungated).
        runCurrent()
        advanceTimeBy(60_000L)
        runCurrent()
        assertThat(samples).isEqualTo(0)

        // Playing: immediate sample + every 150ms.
        isPlaying.value = true
        runCurrent()
        assertThat(samples).isEqualTo(1)

        advanceTimeBy(450L)
        runCurrent()
        assertThat(samples).isEqualTo(4)

        // Paused again: zero additional wakeups over 60s.
        isPlaying.value = false
        runCurrent()
        val samplesWhenPaused = samples
        advanceTimeBy(60_000L)
        runCurrent()
        assertThat(samples).isEqualTo(samplesWhenPaused)

        // Resumed: starts sampling again, then stops cleanly on cancellation (lifecycle leave).
        isPlaying.value = true
        runCurrent()
        assertThat(samples).isEqualTo(samplesWhenPaused + 1)

        job.cancel()
        val samplesAtCancel = samples
        advanceTimeBy(60_000L)
        runCurrent()
        assertThat(samples).isEqualTo(samplesAtCancel)
    }

    @Test
    fun activeWatchVideo_narrowsStateAndIgnoresProgressTicks() = runTest {
        val engineState = MutableStateFlow(WatchEngineState())
        val emissions = mutableListOf<Boolean>()

        val job = launch {
            engineState.activeWatchVideo().collect { emissions += it }
        }
        runCurrent()
        assertThat(emissions).containsExactly(false)

        val video1 = WatchVideoItem(videoId = "vid1", title = "Clip 1", channelName = "Chan 1")
        engineState.value = WatchEngineState(
            videoId = "vid1",
            currentVideo = video1,
            isPlaying = true,
            durationMs = 120_000L,
        )
        runCurrent()
        assertThat(emissions).containsExactly(false, true).inOrder()

        // 400ms position/buffered updates and play/pause toggles must not emit.
        for (tick in 1..20) {
            engineState.value = engineState.value.copy(
                positionMs = tick * 400L,
                bufferedPositionMs = tick * 1_200L,
                isPlaying = tick % 2 == 0,
            )
            runCurrent()
        }
        assertThat(emissions).containsExactly(false, true).inOrder()

        // Switching directly to another active video keeps hasActiveVideo = true with no redundant emission.
        val video2 = WatchVideoItem(videoId = "vid2", title = "Clip 2", channelName = "Chan 2")
        engineState.value = engineState.value.copy(videoId = "vid2", currentVideo = video2, positionMs = 0L)
        runCurrent()
        assertThat(emissions).containsExactly(false, true).inOrder()

        // Stopping clears active video and emits false once.
        engineState.value = WatchEngineState()
        runCurrent()
        assertThat(emissions).containsExactly(false, true, false).inOrder()

        job.cancel()
    }

    @Test
    fun withoutProgress_isolates400msPositionAndBufferUpdates() {
        val tick1 = WatchPlayerUiState(
            activeVideoId = "vid1",
            initialTitle = "Demo",
            isPlaying = true,
            durationMs = 90_000L,
            positionMs = 400L,
            bufferedPositionMs = 4_000L,
        )
        val tick2 = tick1.copy(
            positionMs = 800L,
            bufferedPositionMs = 12_000L,
        )

        assertThat(tick2.withoutProgress()).isEqualTo(tick1.withoutProgress())
        assertThat(tick1.copy(isPlaying = false).withoutProgress()).isNotEqualTo(tick1.withoutProgress())
    }
}
