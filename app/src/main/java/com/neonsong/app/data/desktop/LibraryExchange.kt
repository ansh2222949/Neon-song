package com.neonsong.app.data.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

private const val MONTH_MS = 31L * 86_400_000
private val videoKey = Regex("[a-zA-Z0-9_-]{11}")

@Serializable
internal data class LibrarySong(
    val videoId: String,
    val name: String,
    val artist: String,
    val album: String,
    val durationSeconds: Long,
) {
    init {
        require(videoKey.matches(videoId) && name.isNotBlank() && name.isMetadata())
        require(artist.isMetadata() && album.isMetadata() && durationSeconds in 0..MONTH_MS / 1000)
    }
}

@Serializable
internal data class LibraryList(val id: String, val title: String, val tracks: List<LibrarySong>) {
    init { require(id.isDesktopId() && title.isNotBlank() && title.isMetadata()) }
}

@Serializable
internal data class LibraryPlay(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val playedAtMillis: Long,
) {
    init {
        require(title.isNotBlank() && title.isMetadata() && artist.isMetadata() && album.isMetadata())
        require(durationMs in 0..MONTH_MS && playedAtMillis in 1..(System.currentTimeMillis() + 86_400_000))
    }
}

@Serializable
internal data class LibraryPage(
    val playlists: List<LibraryList> = emptyList(),
    val likes: List<LibrarySong> = emptyList(),
    val history: List<LibraryPlay> = emptyList(),
    val nextCursor: String? = null,
)

// A bounded batch also limits peak memory on legacy phones. Never send two pieces
// of the same playlist in one POST, since Desktop requires distinct IDs per body.
internal fun LibraryPage.outgoing(batchSize: Int = 500): Sequence<LibraryPage> = sequence {
    var batch = mutableListOf<LibraryList>()
    var used = 0
    for (playlist in playlists) {
        if (used + playlist.tracks.size + 1 > batchSize && batch.isNotEmpty()) {
            yield(LibraryPage(playlists = batch))
            batch = mutableListOf()
            used = 0
        }
        if (playlist.tracks.size >= batchSize) {
            for (part in playlist.tracks.chunked(batchSize)) {
                yield(LibraryPage(playlists = listOf(playlist.copy(tracks = part))))
            }
        } else {
            batch.add(playlist)
            used += playlist.tracks.size + 1
        }
    }
    if (batch.isNotEmpty()) yield(LibraryPage(playlists = batch))
    for (part in likes.chunked(batchSize)) yield(LibraryPage(likes = part))
    for (part in history.chunked(batchSize)) yield(LibraryPage(history = part))
    if (playlists.isEmpty() && likes.isEmpty() && history.isEmpty()) yield(LibraryPage())
}

internal suspend fun DesktopSession.mergeLibrary(local: LibraryPage): LibraryPage {
    val uploads = local.outgoing().iterator()
    var response: String
    do {
        val body = desktopJson.encodeToString(uploads.next())
        require(body.toByteArray().size <= 16 * 1024 * 1024)
        response = exchange("library", body, mapOf("export" to (!uploads.hasNext()).toString()), 5_242_880)
    } while (uploads.hasNext())

    val cursors = mutableSetOf<String>()
    val titles = linkedMapOf<String, String>()
    val songs = mutableMapOf<String, MutableList<LibrarySong>>()
    val likes = mutableListOf<LibrarySong>()
    val plays = mutableListOf<LibraryPlay>()
    var total = 0
    var bytes = 0
    while (true) {
        bytes += response.toByteArray().size
        require(bytes <= 48 * 1024 * 1024)
        val page = desktopJson.decodeFromString<LibraryPage>(response)
        total += page.history.size + page.likes.size + page.playlists.sumOf { it.tracks.size + 1 }
        require(total <= 200_000)
        val pageIds = mutableSetOf<String>()
        for (part in page.playlists) {
            require(pageIds.add(part.id))
            require(titles.getOrPut(part.id) { part.title } == part.title)
            songs.getOrPut(part.id) { mutableListOf() }.addAll(part.tracks)
        }
        likes.addAll(page.likes)
        plays.addAll(page.history)
        val next = page.nextCursor ?: break
        require(cursors.size < 256 && next.matches(Regex("[A-Za-z0-9_-]{1,2048}")) && cursors.add(next))
        response = exchange("library", null, mapOf("cursor" to next), 5_242_880)
    }
    return LibraryPage(titles.map { (id, title) -> LibraryList(id, title, songs.getValue(id)) }, likes, plays)
}
