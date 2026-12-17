package com.neonsong.app.data.desktop

import android.app.Application
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.generate.StoredTrack
import com.neonsong.app.data.local.db.AppDatabase
import com.neonsong.app.data.local.db.ListenEvent
import com.neonsong.app.data.local.db.SavedPlaylistEntity
import com.neonsong.app.data.playlist.PlaylistPublicMirror
import com.neonsong.app.data.playlist.PlaylistRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class LibraryRoundTripTest {
    @Test
    fun exportsPortableRowsMergesEveryPageAndPreservesConcurrentEdits(): Unit = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).build()
        try {
            val dao = database.savedPlaylistDao()
            val journal = database.librarySyncDao()
            val mirror = mockk<PlaylistPublicMirror>()
            coEvery { mirror.restoreIfDatabaseEmpty() } returns 0
            coEvery { mirror.writeFromDatabase() } returns Result.success(Unit)
            val repository = PlaylistRepository(dao, mockk(), mockk(), mirror, mockk())
            val sync = DesktopLibrary(database, repository)
            val local = StoredTrack("Here", "Local", "12345678901", "file:///private.png")
            val portable = desktopJson.encodeToString(listOf(local))
            val original = SavedPlaylistEntity(40, "Mine", "Keep", "custom", portable, 33, customCoverUri = "content://cover")
            dao.upsert(original)
            dao.upsert(original.copy(id = 41, mode = "liked", title = "Liked Songs"))
            dao.upsert(original.copy(id = 42, mode = "local", title = "Private"))
            journal.record(listOf(ListenEvent.of("Here", "Local", "", 40000, 11005)))
            val added = LibrarySong("ABCDEFGHIJK", "There", "Other", "Blue", 190)
            val imported = LibraryPlay("There", "Other", "Blue", 190000, 22000)
            val another = UUID.randomUUID().toString()
            var firstId: String? = null
            var invalidTail = false
            var edit = false
            val peer = DesktopSession { route, body, query, _ ->
                assertThat(route).isEqualTo("library")
                if (body != null) {
                    assertThat(body).doesNotContain("private.png")
                    assertThat(body).doesNotContain("Private")
                    val outgoing = desktopJson.decodeFromString<LibraryPage>(body)
                    outgoing.playlists.firstOrNull { it.title == "Mine" }?.let {
                        if (firstId == null) firstId = it.id
                        assertThat(it.id).isEqualTo(firstId)
                        assertThat(it.tracks.first().videoId).isEqualTo(local.url)
                    }
                    if (outgoing.likes.isNotEmpty()) assertThat(outgoing.likes.first().name).isEqualTo("Here")
                    if (query["export"] == "false") "{}" else {
                        assertThat(outgoing.history.any { it.playedAtMillis == 11005L }).isTrue()
                        desktopJson.encodeToString(LibraryPage(
                            playlists = listOf(LibraryList(requireNotNull(firstId), "Remote rename", listOf(added))),
                            likes = listOf(added), nextCursor = "tail",
                        ))
                    }
                } else {
                    assertThat(query["cursor"]).isEqualTo("tail")
                    if (edit) dao.upsert(requireNotNull(dao.getById(40)).copy(title = "Newer edit"))
                    if (invalidTail) """{"likes":[{"videoId":"bad"}]}""" else desktopJson.encodeToString(
                        LibraryPage(
                            playlists = listOf(
                                LibraryList(requireNotNull(firstId), "Remote rename", listOf(added)),
                                LibraryList(another, "Mine", listOf(added)),
                            ),
                            history = listOf(imported, imported.copy(title = " THERE ", playedAtMillis = 22222)),
                        ),
                    )
                }
            }
            invalidTail = true
            assertThat(runCatching { sync.exchange(peer) }.isFailure).isTrue()
            assertThat(dao.getById(40)).isEqualTo(original)
            assertThat(journal.history(10)).hasSize(1)
            invalidTail = false
            assertThat(sync.exchange(peer)).isEqualTo(SyncResult(1, 3, 1))
            assertThat(sync.exchange(peer)).isEqualTo(SyncResult(0, 0, 0))
            assertThat(dao.getAll()).hasSize(4)
            val merged = requireNotNull(dao.getById(40))
            assertThat(merged.title).isEqualTo("Mine")
            assertThat(merged.customCoverUri).isEqualTo("content://cover")
            assertThat(merged.tracksJson).contains("private.png")
            assertThat(desktopJson.decodeFromString<List<StoredTrack>>(merged.tracksJson).map { it.url })
                .containsExactly(local.url, added.videoId).inOrder()
            assertThat(dao.getById(41)?.tracksJson).contains("There")
            assertThat(journal.history(10)).hasSize(2)
            edit = true
            assertThat(runCatching { sync.exchange(peer) }.exceptionOrNull()).isInstanceOf(LocalLibraryChanged::class.java)
            assertThat(dao.getById(40)?.title).isEqualTo("Newer edit")
        } finally {
            database.close()
        }
    }
}
