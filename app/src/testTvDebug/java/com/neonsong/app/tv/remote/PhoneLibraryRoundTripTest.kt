package com.neonsong.app.tv.remote

import android.app.Application
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.desktop.DesktopLibrary
import com.neonsong.app.data.desktop.DesktopSession
import com.neonsong.app.data.desktop.SyncResult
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
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
// A SQLite-only fixture must not replace the host TLS provider for the socket tests.
@ConscryptMode(ConscryptMode.Mode.OFF)
class PhoneLibraryRoundTripTest {
    private suspend fun seed(db: AppDatabase, title: String, video: String): DesktopLibrary {
        val mirror = mockk<PlaylistPublicMirror>()
        coEvery { mirror.restoreIfDatabaseEmpty() } returns 0
        coEvery { mirror.writeFromDatabase() } returns Result.success(Unit)
        val lists = db.savedPlaylistDao()
        val tracks = listOf(StoredTrack(title, "Artist", video, "file:///art.jpg"))
        val item = SavedPlaylistEntity(1, title, "", "custom", Json.encodeToString(tracks), 2)
        lists.upsert(item)
        lists.upsert(item.copy(id = 2, title = "Liked Songs", mode = "liked", isPinned = true))
        db.librarySyncDao().record(listOf(ListenEvent.of(title, "Artist", "", 32000, 40000)))
        return DesktopLibrary(db, PlaylistRepository(lists, mockk(), mockk(), mirror, mockk()))
    }

    @Test
    fun sameLocalIdsOnDifferentDevicesMergeWithoutOverwritingOrDuplicating(): Unit = runBlocking {
        fun database() = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).build()
        val mobile = database()
        val tv = database()
        try {
            val phoneLibrary = seed(mobile, "Phone", "01234567890")
            val tvLibrary = seed(tv, "TV", "abcdefghijk")
            val receiver = PhoneLibrary(tvLibrary::receive)
            val session = DesktopSession { route, body, query, _ ->
                assertThat(route).isEqualTo("library")
                receiver.exchange(body, query)
            }
            assertThat(phoneLibrary.exchange(session)).isEqualTo(SyncResult(1, 2, 1))
            assertThat(phoneLibrary.exchange(session)).isEqualTo(SyncResult(0, 0, 0))
            for ((db, title) in listOf(mobile to "Phone", tv to "TV")) {
                val all = db.savedPlaylistDao().getAll()
                assertThat(all.map { it.title }).containsExactly("Liked Songs", "Phone", "TV")
                assertThat(all.single { it.id == 1L }.title).isEqualTo(title)
                val liked = all.single { it.mode == "liked" }
                assertThat(Json.decodeFromString<List<StoredTrack>>(liked.tracksJson).map { it.name })
                    .containsExactly("Phone", "TV")
                assertThat(db.librarySyncDao().history(10).map { it.title }).containsExactly("Phone", "TV")
            }
        } finally {
            mobile.close()
            tv.close()
        }
    }
}
