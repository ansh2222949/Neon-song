package com.neonsong.app.tv.remote

import com.neonsong.app.data.desktop.DesktopStatus
import com.neonsong.app.data.desktop.LibraryList
import com.neonsong.app.data.desktop.LibraryPage
import com.neonsong.app.data.desktop.outgoing
import com.neonsong.app.data.tvlink.randomSecret
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// One transaction per complete upload. Cursors and staged edits belong to a
// single authenticated connection. A broken connection drops uncommitted data.
internal class PhoneLibrary(private val merge: suspend (LibraryPage) -> LibraryPage) {
    private val parts = mutableListOf<LibraryPage>()
    private var size = 0
    private var pages: Iterator<LibraryPage>? = null
    private var cursor: String? = null

    suspend fun exchange(body: String?, query: Map<String, String>): String {
        if (body == null) {
            if (cursor == null || query["cursor"] != cursor) throw DesktopStatus(409)
            return next()
        }
        try {
            if (query["start"] == "true") clear()
            val export = requireNotNull(query["export"]?.toBooleanStrictOrNull())
            size += body.toByteArray().size
            require(size <= 16 * 1024 * 1024 && parts.size < 256)
            val part = Json.decodeFromString<LibraryPage>(body)
            require(part.nextCursor == null && part.likes.size + part.history.size +
                part.playlists.sumOf { it.tracks.size + 1 } <= 501)
            parts.add(part)
            if (!export) return "{}"
            val lists = parts.flatMap { it.playlists }.groupBy { it.id }.map { (id, pieces) ->
                val title = pieces.first().title
                require(pieces.all { it.title == title })
                LibraryList(id, title, pieces.flatMap { it.tracks })
            }
            val combined = LibraryPage(lists, parts.flatMap { it.likes }, parts.flatMap { it.history })
            clear()
            pages = merge(combined).outgoing(300).iterator()
            return next()
        } catch (e: Exception) {
            clear()
            throw e
        }
    }

    private fun next(): String {
        val current = requireNotNull(pages)
        val page = current.next()
        cursor = if (current.hasNext()) randomSecret() else null
        if (cursor == null) pages = null
        return Json.encodeToString(page.copy(nextCursor = cursor))
    }

    private fun clear() {
        size = 0
        parts.clear()
        pages = null
        cursor = null
    }
}
