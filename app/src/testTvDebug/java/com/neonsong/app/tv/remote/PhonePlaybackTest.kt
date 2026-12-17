package com.neonsong.app.tv.remote

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.core.contracts.QueueController
import com.neonsong.app.data.desktop.DesktopSession
import com.neonsong.app.data.desktop.DesktopStatus
import com.neonsong.app.data.desktop.LibraryList
import com.neonsong.app.data.desktop.LibraryPage
import com.neonsong.app.data.desktop.LibraryPlay
import com.neonsong.app.data.desktop.LibrarySong
import com.neonsong.app.data.desktop.mergeLibrary
import com.neonsong.app.data.tvlink.PhoneSong
import com.neonsong.app.data.tvlink.TvCommand
import com.neonsong.app.data.tvlink.changeQueue
import com.neonsong.app.data.tvlink.sendSong
import com.neonsong.app.data.tvlink.pauseTransferredSong
import com.neonsong.app.data.tvlink.transferableSong
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlayableTrack
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import org.junit.Test

class PhonePlaybackTest {
    private val song = PlayableTrack("Sun", "Ari", videoId = "A2345678901")

    @Test
    fun handoffCarriesPositionAndVideoIdentityWithoutLocalPathsOrStreamUrls() = runTest {
        assertThat(PhoneSong.from(song.copy(playbackUrl = "content://private"), 0)).isNull()
        assertThat(PhoneSong.from(song.copy(videoId = "https://example.org"), 0)).isNull()
        val transfer = requireNotNull(PhoneSong.from(song.copy(artworkUrl = "https://example.org/private"), 8123))
        val routes = mutableListOf<String>()
        val api = DesktopSession { route, body, _, _ ->
            routes.add(route)
            assertThat(body).doesNotContain("private")
            val received = Json.decodeFromString<PhoneSong>(requireNotNull(body))
            assertThat(received.playable().videoId).isEqualTo(song.videoId)
            assertThat(received.positionMs).isEqualTo(8123L)
            ""
        }
        api.sendSong(transfer, false)
        api.sendSong(transfer, true)
        assertThat(routes).containsExactly("handoff", "enqueue").inOrder()
    }

    @Test
    fun returningToPhoneRejectsPrivateMediaAndAChangedTvSelection() = runTest {
        val model = QueueSnapshot()
        var now = MusicPlayerState(current = song, currentIndex = 0, positionMs = 4567L,
            queue = listOf(song, song.copy(title = "Next", videoId = "B2345678901")), shuffleEnabled = true)
        val api = DesktopSession { route, body, query, _ ->
            if (route == "state") Json.encodeToString(model.read(now, query, .4, false, false))
            else {
                val command = Json.decodeFromString<TvCommand>(requireNotNull(body))
                assertThat(command.action).isEqualTo("pauseTransferred")
                model.checkTransfer(command, now)
                ""
            }
        }
        val snapshot = api.player(null)
        assertThat(snapshot.tvShuffle).isTrue()
        assertThat(snapshot.transferableSong()?.positionMs).isEqualTo(4567L)
        assertThat(snapshot.copy(tvVideoId = "file:///private").transferableSong()).isNull()
        api.pauseTransferredSong(snapshot)
        now = now.copy(current = now.queue[1], currentIndex = 1)
        val error = runCatching { api.pauseTransferredSong(snapshot) }.exceptionOrNull()
        assertThat((error as DesktopStatus).code).isEqualTo(409)
        now = now.copy(current = song.copy(playbackUrl = "content://private"))
        assertThat(api.player(snapshot).transferableSong()).isNull()
    }

    @Test
    fun queueRejectsStaleAndOutOfBoundsChanges() = runTest {
        val model = QueueSnapshot()
        val queue = mockk<QueueController>(relaxed = true)
        val current = MutableStateFlow(MusicPlayerState(queue = listOf(song, PlayableTrack("Moon", "Ari"))))
        every { queue.state } returns current
        val state = model.read(current.value, emptyMap(), 0.5, false, false)
        val api = DesktopSession { _, body, _, _ ->
            model.edit(Json.decodeFromString<TvCommand>(requireNotNull(body)), queue)
            ""
        }
        api.changeQueue(state, 0, 1)
        api.changeQueue(state, 1, null)
        verify(exactly = 1) { queue.moveQueueItem(0, 1) }
        verify(exactly = 1) { queue.removeQueueItem(1) }
        assertThat(runCatching { api.changeQueue(state, 0, 7) }.isFailure).isTrue()
        current.value = current.value.copy(queue = current.value.queue.reversed())
        assertThat(runCatching { api.changeQueue(state, 1, null) }.exceptionOrNull()).isInstanceOf(DesktopStatus::class.java)
        verify(exactly = 1) { queue.removeQueueItem(1) }
    }

    @Test
    fun mergesMultiPageListsLikesAndHistoryOnlyAfterFinalBatch() = runTest {
        val songs = List(730) { LibrarySong(it.toString().padStart(11, '0'), "Title $it", "Artist", "", 20) }
        val local = LibraryPage(listOf(LibraryList(UUID.randomUUID().toString(), "Mine", songs)), songs,
            listOf(LibraryPlay("Song", "Artist", "", 100, 1234)))
        var merges = 0
        val library = PhoneLibrary { page ->
            assertThat(page).isEqualTo(local)
            merges++
            page.copy(history = page.history + LibraryPlay("TV", "Other", "", 200, 2934))
        }
        val api = DesktopSession { _, body, query, _ -> library.exchange(body, query) }
        val merged = api.mergeLibrary(local)
        assertThat(merged.playlists).isEqualTo(local.playlists)
        assertThat(merged.likes).isEqualTo(songs)
        assertThat(merged.history.last().title).isEqualTo("TV")
        assertThat(merges).isEqualTo(1)
        assertThat(runCatching { library.exchange(null, mapOf("cursor" to "expired")) }.isFailure).isTrue()
        assertThat(runCatching { library.exchange("""{"likes":[{}]}""", mapOf("export" to "true")) }.isFailure).isTrue()
        assertThat(merges).isEqualTo(1)
    }
}
