package com.neonsong.app.data.canvas

import android.util.Log
import android.os.SystemClock
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient

/**
 * A community-curated `song + artist -> looping video` index (ViMusic manifest).
 *
 * Covers back catalog and independent tracks that major streaming services lack.
 * Held in memory for [TTL_MS] to avoid re-fetching per track.
 */
object CommunityCanvas {

    private const val TAG = "CommunityCanvas"
    private const val MANIFEST = "https://vivimusicanvas.mkmdevilmi.workers.dev/canvas.json"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private data class Entry(
        val song: String,
        val artist: String,
        val album: String,
        val url: String,
    )

    private val manifestCache = CommunityManifestCache<Entry>()

    fun search(client: OkHttpClient, title: String, artist: String, album: String?): CanvasArtwork? {
        val index = manifest(client).ifEmpty { return null }

        val wantTitle = title.cleanCanvasTitle().normalizeForMatch()
        val wantArtists = splitArtists(artist.cleanCanvasArtist())
        val wantAlbum = album?.cleanCanvasTitle()?.normalizeForMatch()

        val hit = index.firstOrNull { entry ->
            val song = entry.song.cleanCanvasTitle().normalizeForMatch()
            val creditedArtists = splitArtists(entry.artist.cleanCanvasArtist())
            val listed = entry.album.cleanCanvasTitle().normalizeForMatch()
            val titleOk = song.isNotBlank() && wantTitle.isNotBlank() &&
                (wantTitle == song || wantTitle.contains(song) || song.contains(wantTitle))
            val artistOk = creditedArtists.isNotEmpty() && wantArtists.isNotEmpty() &&
                wantArtists.any { want ->
                    creditedArtists.any { got -> got == want || got.contains(want) || want.contains(got) }
                }
            val albumOk = listed.isBlank() || wantAlbum.isNullOrBlank() ||
                listed == wantAlbum || listed.contains(wantAlbum) || wantAlbum.contains(listed)
            titleOk && artistOk && albumOk
        } ?: return null

        Log.d(TAG, "manifest hit for '${hit.song}' by '${hit.artist}'")
        return CanvasArtwork(
            url = hit.url,
            tallUrl = hit.url,
            title = hit.song,
            artist = hit.artist,
            album = hit.album.takeIf { it.isNotBlank() },
            source = CanvasSource.COMMUNITY,
        )
    }

    private fun manifest(client: OkHttpClient): List<Entry> = manifestCache.get {
        val body = canvasGet(client, MANIFEST, mapOf("User-Agent" to CANVAS_UA)) ?: return@get null
        val parsed = runCatching {
            json.parseToJsonElement(body).jsonObject["items"]?.jsonArray
                ?.mapNotNull { item ->
                    val obj = item.jsonObject
                    Entry(
                        song = obj["song"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                        artist = obj["artist"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                        album = obj["album"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    )
                }
        }.getOrNull().orEmpty()

        parsed.takeIf { it.isNotEmpty() }?.also { Log.d(TAG, "manifest holds ${it.size} entries") }
    }
}

internal class CommunityManifestCache<T>(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var entries: List<T> = emptyList()
    private var retryAt = 0L
    private var pending: FutureTask<List<T>>? = null

    fun get(fetch: () -> List<T>?): List<T> {
        val task = synchronized(this) {
            if (now() < retryAt) return entries
            pending ?: FutureTask {
                try {
                    val fresh = fetch()
                    synchronized(this) {
                        if (fresh != null) entries = fresh
                        retryAt = now() + if (fresh != null) 30 * 60_000L else 30_000L
                        entries
                    }
                } finally {
                    synchronized(this) { pending = null }
                }
            }.also { pending = it }
        }
        task.run() // Exactly one caller performs the fetch, outside the cache lock.
        return try {
            task.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }
}
