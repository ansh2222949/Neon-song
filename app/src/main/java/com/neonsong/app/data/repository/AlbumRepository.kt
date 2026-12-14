package com.neonsong.app.data.repository

import com.neonsong.app.data.local.SessionPreferences
import com.neonsong.app.data.model.AlbumPageData
import com.neonsong.app.data.model.ArtistAlbumItem
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.network.LastFmApiService
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.util.asJsonObjectList
import com.neonsong.app.util.cancellableRunCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AlbumRepository @Inject constructor(
    private val innerTube: InnerTubeMusicApi,
    private val lastFmApi: LastFmApiService,
    private val sessionPreferences: SessionPreferences,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun getAlbumDetails(
        albumTitle: String,
        artistName: String = "",
        browseId: String? = null,
        playing: PlayableTrack? = null,
        onLoaded: (AlbumPageData) -> Unit = {},
    ): AlbumPageData = withContext(Dispatchers.IO) {
        val cleanTitle = albumTitle.trim()
        val cleanArtist = artistName.trim()
        if (cleanTitle.isBlank()) throw java.io.IOException("Album title is empty.")

        // The whole resolve + load runs under one timeout so a stalled
        // lookup can never leave the screen on its spinner forever — a
        // timeout surfaces as an error with Retry instead.
        val loaded = kotlinx.coroutines.withTimeoutOrNull(25_000L) {
            val targetBrowseId = browseId?.takeIf {
                it.startsWith("MPRE") || it.startsWith("VL") || it.startsWith("OLAK") || it.startsWith("PL")
            }

            val identity = AlbumIdentity(cleanTitle, cleanArtist, playing)

            coroutineScope {
                // Load InnerTube album data in parallel with Last.fm metadata
                val innerTubeDeferred = async {
                    suspend fun fetch(id: String) = cancellableRunCatching {
                        innerTube.fetchAlbumPage(id, albumTitleFallback = cleanTitle, artistFallback = cleanArtist)
                    }.getOrNull()
                    // Known album IDs come directly from the catalog. For a track menu
                    // lookup, verify the title before opening or displaying a search hit.
                    if (targetBrowseId != null) return@async fetch(targetBrowseId)
                    val withArtist = "$cleanTitle $cleanArtist".trim()
                    val queries = if (identity.isSoundtrack) listOf(cleanTitle, withArtist) else listOf(withArtist, cleanTitle)
                    val tried = mutableSetOf<String>()
                    for (query in queries.distinct()) {
                        val candidates = cancellableRunCatching { innerTube.searchAlbums(query, limit = 12) }
                            .getOrNull().orEmpty().filter { it.browseId.isNotBlank() && identity.sameTitle(it.name) }
                            .sortedByDescending { identity.sameArtist(it.artist) }
                        for (candidate in candidates) {
                            if (tried.size >= 3) break
                            if (!tried.add(candidate.browseId)) continue
                            val page = fetch(candidate.browseId) ?: continue
                            if (identity.matches(page)) return@async page
                        }
                    }
                    null
                }

                val lastFmDeferred = async {
                    if (cleanArtist.isNotBlank()) {
                        cancellableRunCatching { fetchLastFmAlbumInfo(cleanTitle, cleanArtist) }.getOrNull()
                    } else null
                }

                val result = innerTubeDeferred.await()
                val songs = if (result?.tracks.isNullOrEmpty()) {
                    val query = listOf(result?.title ?: cleanTitle, result?.artist ?: cleanArtist)
                        .filter { it.isNotBlank() }.joinToString(" ")
                    cancellableRunCatching { innerTube.searchSongs(query, limit = 25) }.getOrDefault(emptyList())
                } else emptyList()
                val linkedId = targetBrowseId ?: identity.linkedAlbum(songs)
                val linkedPage = if (linkedId != null && linkedId != result?.browseId && targetBrowseId == null) {
                    cancellableRunCatching {
                        innerTube.fetchAlbumPage(linkedId, albumTitleFallback = cleanTitle, artistFallback = cleanArtist)
                    }.getOrNull()?.takeIf {
                        it.browseId == linkedId && it.tracks.isNotEmpty() && identity.sameTitle(it.title)
                    }
                } else null
                val ytData = linkedPage ?: result

                val finalTitle = ytData?.title?.takeIf(String::isNotBlank) ?: cleanTitle.ifBlank { "Album" }
                val finalArtist = ytData?.artist?.takeIf(String::isNotBlank) ?: cleanArtist.ifBlank { "Various Artists" }
                val artwork = ytData?.artworkUrl
                val description = ytData?.description?.takeIf(String::isNotBlank)
                val releaseYear = ytData?.releaseYear

                var tracks = ytData?.tracks.orEmpty()

                // A release ID can span several singers. Without one require both credits and title.
                if (tracks.isEmpty() && finalTitle.isNotBlank()) {
                    tracks = songs.filter { track ->
                        if (track.videoId.isBlank()) return@filter false
                        if (linkedId?.startsWith("MPRE") == true && track.albumBrowseId != null) {
                            return@filter track.albumBrowseId == linkedId
                        }
                        val artistOk = identity.sameArtist(track.artist) || track.artist.equals(finalArtist, true)
                        val albumOk = identity.sameTitle(track.album) || track.album.equals(finalTitle, ignoreCase = true) ||
                            (track.album.isNullOrBlank() && track.title.equals(finalTitle, ignoreCase = true))
                        artistOk && albumOk
                    }.map { track ->
                        PlayableTrack(
                            title = track.title,
                            artist = track.artist.takeUnless { it == "Unknown artist" } ?: finalArtist,
                            album = track.album?.takeIf(String::isNotBlank) ?: finalTitle,
                            artworkUrl = track.artworkUrl ?: artwork,
                            videoId = track.videoId,
                        )
                    }
                }

                // The page never actually loaded and the fallback found
                // nothing either: report an error with Retry rather than a
                // hollow page whose play buttons are all dead.
                if (ytData == null && tracks.isEmpty()) {
                    throw java.io.IOException("Couldn't load \"$finalTitle\". Check your connection and try again.")
                }

                val pageData = AlbumPageData(
                    title = finalTitle,
                    artist = finalArtist,
                    artistBrowseId = ytData?.artistBrowseId,
                    browseId = ytData?.browseId ?: linkedId.orEmpty(),
                    artworkUrl = artwork ?: tracks.firstOrNull()?.artworkUrl,
                    releaseYear = releaseYear,
                    trackCountText = if (tracks == ytData?.tracks) ytData?.trackCountText else null,
                    durationText = ytData?.durationText,
                    description = description,
                    tracks = tracks,
                    otherAlbums = ytData?.otherAlbums.orEmpty(),
                )
                if (tracks.isNotEmpty()) onLoaded(pageData)
                val lfmData = lastFmDeferred.await()
                pageData.copy(
                    artworkUrl = pageData.artworkUrl ?: lfmData?.artworkUrl,
                    description = pageData.description ?: lfmData?.description,
                    releaseYear = pageData.releaseYear ?: lfmData?.releaseYear,
                    genres = lfmData?.tags.orEmpty(),
                )
            }
        } ?: throw java.io.IOException("Couldn't load \"$cleanTitle\". Check your connection and try again.")

        loaded
    }

    private data class LastFmAlbumMeta(
        val description: String? = null,
        val artworkUrl: String? = null,
        val releaseYear: String? = null,
        val tags: List<String> = emptyList(),
    )

    private suspend fun fetchLastFmAlbumInfo(albumTitle: String, artistName: String): LastFmAlbumMeta? {
        val session = cancellableRunCatching { sessionPreferences.session.first() }.getOrNull()
        // No shared key: without a personal key the YT Music path below is used.
        val apiKey = session?.apiKey?.takeIf(String::isNotBlank) ?: return null

        val response = lastFmApi.get(
            mapOf(
                "method" to "album.getinfo",
                "album" to albumTitle,
                "artist" to artistName,
                "autocorrect" to "1",
                "api_key" to apiKey,
                "format" to "json",
            ),
        )
        if (!response.isSuccessful) return null
        val body = response.body()?.string().orEmpty()
        val albumObj = json.parseToJsonElement(body).jsonObject["album"]?.jsonObject ?: return null

        val desc = albumObj["wiki"]?.jsonObject?.get("summary")?.jsonPrimitive?.contentOrNull
            ?.replace(Regex("<a\\b[^>]*>.*?</a>", RegexOption.IGNORE_CASE), "")
            ?.trim()?.takeIf(String::isNotBlank)

        val published = albumObj["wiki"]?.jsonObject?.get("published")?.jsonPrimitive?.contentOrNull
        val releaseYear = published?.let { Regex("(19|20)\\d{2}").find(it)?.value }

        val tags = albumObj["tags"]?.jsonObject?.get("tag").asJsonObjectList().mapNotNull {
            it["name"]?.jsonPrimitive?.contentOrNull
        }

        val images = albumObj["image"].asJsonObjectList()
        val artworkUrl = images.lastOrNull {
            it["#text"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true
        }?.get("#text")?.jsonPrimitive?.contentOrNull

        return LastFmAlbumMeta(
            description = desc,
            artworkUrl = artworkUrl,
            releaseYear = releaseYear,
            tags = tags,
        )
    }
}
