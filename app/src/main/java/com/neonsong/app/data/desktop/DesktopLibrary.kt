package com.neonsong.app.data.desktop

import androidx.room.withTransaction
import com.neonsong.app.data.generate.StoredTrack
import com.neonsong.app.data.generate.toGenerated
import com.neonsong.app.data.generate.youtubeVideoIdOrNull
import com.neonsong.app.data.local.db.AppDatabase
import com.neonsong.app.data.local.db.ListenEvent
import com.neonsong.app.data.local.db.PlaylistLink
import com.neonsong.app.data.local.db.SavedPlaylistEntity
import com.neonsong.app.data.playlist.LIKED_SONGS_MODE
import com.neonsong.app.data.playlist.LIKED_SONGS_TITLE
import com.neonsong.app.data.playlist.PlaylistRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

internal data class SyncResult(val playlists: Int, val tracks: Int, val listens: Int)
internal class LocalLibraryChanged : Exception()

@Singleton
internal class DesktopLibrary @Inject constructor(
    private val db: AppDatabase,
    private val playlists: PlaylistRepository,
) {
    private val sync = Mutex()
    private val saved get() = db.savedPlaylistDao()
    private val journal get() = db.librarySyncDao()

    suspend fun recent() = journal.history(25)

    // Also used by the TV receiving a phone library. Both sides use the same
    // identity rules, edit lock, transaction and public mirror notifications.
    suspend fun receive(page: LibraryPage): LibraryPage = withContext(Dispatchers.IO) {
        sync.withLock {
            playlists.awaitPlaylistRestore()
            playlists.applyDesktopChanges {
                db.withTransaction {
                    mergeRows(saved.getAll(), page)
                    export(saved.getAll())
                }
            }
        }
    }

    suspend fun exchange(session: DesktopSession): SyncResult = withContext(Dispatchers.IO) {
        sync.withLock {
            playlists.awaitPlaylistRestore()
            val (before, local) = db.withTransaction {
                val rows = saved.getAll()
                rows to export(rows)
            }
            // Never hold a Room transaction or the playlist edit lock during network I/O.
            val remote = session.mergeLibrary(local)
            playlists.applyDesktopChanges {
                db.withTransaction {
                    if (saved.getAll() != before) throw LocalLibraryChanged()
                    mergeRows(before, remote)
                }
            }
        }
    }

    private suspend fun export(rows: List<SavedPlaylistEntity>): LibraryPage {
        val links = journal.links().associate { it.playlistId to it.remoteId }
        val portable = mutableListOf<LibraryList>()
        val likes = mutableListOf<LibrarySong>()
        for (row in rows) {
            if (row.mode == "local") continue
            val tracks = desktopJson.decodeFromString<List<StoredTrack>>(row.tracksJson)
                .mapNotNull { track ->
                    val key = track.toGenerated().youtubeVideoIdOrNull() ?: return@mapNotNull null
                    if (track.name.isBlank()) return@mapNotNull null
                    LibrarySong(key, track.name, track.artist, track.album.orEmpty(), 0)
                }.distinctBy { it.videoId }
            if (row.mode == LIKED_SONGS_MODE) {
                likes.addAll(tracks)
            } else if (tracks.isNotEmpty() || row.tracksJson.trim() == "[]") {
                val id = links[row.id] ?: UUID.randomUUID().toString().also {
                    journal.link(PlaylistLink(row.id, it))
                }
                portable.add(LibraryList(id, row.title, tracks))
            }
        }
        val events = journal.history(200_001)
        require(events.size <= 200_000)
        return LibraryPage(portable, likes, events.map {
            LibraryPlay(it.title, it.artist, it.album, it.durationMs, it.playedAtMillis)
        })
    }

    private suspend fun mergeRows(rows: List<SavedPlaylistEntity>, remote: LibraryPage): SyncResult {
        val links = journal.links().associate { it.remoteId to it.playlistId }
        val existing = rows.associateBy { it.id }
        var nextId = maxOf(System.currentTimeMillis(), (existing.keys.maxOrNull() ?: 0) + 1)
        var created = 0
        var added = 0

        suspend fun append(row: SavedPlaylistEntity?, title: String, tracks: List<LibrarySong>, link: String?) {
            val liked = link == null
            val target = row ?: SavedPlaylistEntity(
                id = nextId++, title = title, subtitle = "",
                mode = if (liked) LIKED_SONGS_MODE else "custom",
                tracksJson = "[]", createdAtMillis = System.currentTimeMillis(), isPinned = liked,
            )
            check(target.mode != "local" && (target.mode == LIKED_SONGS_MODE) == liked)
            // Preserve unknown JSON fields and intentional duplicates in the existing list.
            val original = desktopJson.decodeFromString<JsonArray>(target.tracksJson)
            val seen = original.mapNotNullTo(hashSetOf()) {
                desktopJson.decodeFromJsonElement<StoredTrack>(it).toGenerated().youtubeVideoIdOrNull()
            }
            val fresh = tracks.filter { seen.add(it.videoId) }.map {
                desktopJson.encodeToJsonElement(StoredTrack(
                    name = it.name.trim(), artist = it.artist, album = it.album, url = it.videoId,
                    image = "https://i.ytimg.com/vi/${it.videoId}/hqdefault.jpg",
                ))
            }
            if (row != null && fresh.isEmpty()) return
            saved.upsert(target.copy(tracksJson = JsonArray(original + fresh).toString()))
            added += fresh.size
            if (row == null) {
                created++
                if (link != null) journal.link(PlaylistLink(target.id, link))
            }
        }

        for (list in remote.playlists) {
            val title = if (list.title.trim().equals(LIKED_SONGS_TITLE, true)) "Liked Songs (Desktop)" else list.title.trim()
            append(existing[links[list.id]], title, list.tracks, list.id)
        }
        if (remote.likes.isNotEmpty()) {
            append(rows.firstOrNull { it.mode == LIKED_SONGS_MODE }, LIKED_SONGS_TITLE, remote.likes, null)
        }
        val newPlays = remote.history.chunked(500).sumOf { part ->
            journal.record(part.map {
                ListenEvent.of(it.title, it.artist, it.album, it.durationMs, it.playedAtMillis)
            }).count { it != -1L }
        }
        return SyncResult(created, added, newPlays)
    }
}
