package com.neonsong.app.tv.remote

import android.content.Context
import android.media.AudioManager
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.core.contracts.PlaybackController
import com.neonsong.app.core.contracts.QueueController
import com.neonsong.app.data.desktop.DesktopSession
import com.neonsong.app.data.desktop.Transport
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.tvlink.TvCommand
import com.neonsong.app.data.tvlink.TvRequest
import com.neonsong.app.data.tvlink.pauseTransferredSong
import com.neonsong.app.data.tvlink.tvCommand
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlayableTrack
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteTransportTest {
    @Test
    fun remoteUsesCatalogHandlesAndControlsTheSelectedTvTrack() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val context = mockk<Context>()
            val audio = mockk<AudioManager>(relaxed = true)
            every { context.getSystemService(AudioManager::class.java) } returns audio
            every { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) } returns 20
            val track = PlayableTrack("River", "Jia", videoId = "A1234567890")
            val state = MutableStateFlow(MusicPlayerState(current = track, currentIndex = 0,
                queue = listOf(track), durationMs = 180_000, isPlaying = true))
            val player = mockk<PlaybackController>(relaxed = true)
            every { player.state } returns state
            val queue = mockk<QueueController>(relaxed = true)
            every { queue.state } returns state
            val catalog = mockk<InnerTubeMusicApi>()
            coEvery { catalog.searchSongs("river", throwOnError = true) } returns listOf(
                YouTubeMusicTrack(videoId = "A1234567890", title = "River", artist = "Jia", artworkUrl = null),
            )
            val receiver = PhonePlayback(context, player, queue, catalog, mockk()).newSession { false }
            val phone = DesktopSession { route, body, query, _ -> receiver.handle(TvRequest(route, query), body) }
            val hit = phone.search("river").single()
            assertThat(hit.id).isNotEqualTo(track.videoId)
            phone.tvCommand(TvCommand("playResult", id = hit.id))
            verify { queue.playQueue(match { it.single().videoId == track.videoId }, 0, "Phone") }
            phone.search("river")
            assertThat(runCatching { phone.tvCommand(TvCommand("playResult", id = hit.id)) }.isFailure).isTrue()

            val snapshot = phone.player(null)
            phone.transport(Transport.Play)
            phone.transport(Transport.Next)
            phone.transport(Transport.Previous)
            phone.seek(30_000)
            phone.volume(.5)
            phone.tvCommand(TvCommand("repeat"))
            phone.tvCommand(TvCommand("shuffle"))
            phone.pauseTransferredSong(snapshot)
            assertThat(runCatching { phone.seek(180_001) }.isFailure).isTrue()
            verify(exactly = 1) {
                player.resume()
                player.next()
                player.previous()
                player.seekTo(30_000)
                player.pause()
                queue.toggleShuffle()
                queue.cycleRepeatMode()
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, 10, 0)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
