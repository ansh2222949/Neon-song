package com.neonsong.app.tv

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.download.DownloadProgress
import com.neonsong.app.data.download.TrackDownloadManager
import com.neonsong.app.playback.PlayableTrack
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TelevisionDownloadsTest {
    private val manager = mockk<TrackDownloadManager>(relaxed = true)
    private val controls = TelevisionDownloads(manager)
    private val track = PlayableTrack("Night", "Kai", "Road", videoId = "12345678901", durationMs = 150000L)

    @Test
    fun reflectsOnlyTheSelectedSongAndRoutesCancelAndRetryToItsJob() = runTest {
        val key = TrackDownloadManager.makeDownloadKey(track.title, track.artist)
        val progress = DownloadProgress(key, track.title, track.artist, 43, isWaitingForConnection = true)
        val jobs = MutableStateFlow(mapOf("unrelated" to progress))
        every { manager.downloads } returns jobs
        coEvery { manager.isTrackDownloaded(track.title, track.artist) } returns false
        val state = controls.observe(track)
        assertThat(state.first()).isEqualTo(OfflineState.Ready)
        controls.select(track, state.first())
        jobs.value = mapOf(key to progress)
        assertThat(state.first()).isEqualTo(OfflineState.Saving(43, true))
        controls.select(track, state.first())
        verify(exactly = 1) { manager.cancelDownload("Night", "Kai") }
        jobs.value = mapOf(key to progress.copy(error = "Network error"))
        assertThat(state.first()).isEqualTo(OfflineState.Failed)
        controls.select(track, state.first())
        jobs.value = mapOf(key to progress.copy(isFinished = true))
        assertThat(state.first()).isEqualTo(OfflineState.Available)
        controls.select(track, state.first())
        verify(exactly = 2) { manager.downloadTrack("Night", "Kai", "Road", null, null, "12345678901", 150000L) }
    }

    @Test
    fun savedAndLocalSongsDoNotStartAnotherTransfer() = runTest {
        coEvery { manager.isTrackDownloaded(track.title, track.artist) } returns true
        for (item in listOf(track, track.copy(playbackUrl = "content://music/3"))) {
            val state = controls.observe(item).first()
            assertThat(state).isEqualTo(OfflineState.Available)
            controls.select(item, state)
        }
        verify(exactly = 0) { manager.downloadTrack(any(), any(), any(), any(), any(), any(), any()) }
    }
}
