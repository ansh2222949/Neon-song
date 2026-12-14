package com.neonsong.app.data.search

import androidx.compose.runtime.Immutable
import com.neonsong.app.data.generate.GenerateJson
import com.neonsong.app.data.generate.GeneratedTrack
import com.neonsong.app.data.local.SessionPreferences
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.network.LastFmApiService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import com.neonsong.app.data.music.YOUTUBE_WEB_USER_AGENT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

enum class SearchTab { TRACKS, ARTISTS, ALBUMS, PLAYLISTS, USERS, VIDEOS }

@Immutable
data class SearchResultItem(
    val name: String,
    val artist: String? = null,
    val url: String = "",
    val listeners: String? = null,
    val artworkUrl: String? = null,
    val subtitle: String? = null,
    val videoId: String? = null,
    val entityId: String? = null,
    val durationSeconds: Int? = null,
)

/**
 * Account-free YouTube Music search for songs, artists, albums and playlists. Last.fm
 * is used only for its explicitly labelled exact-user lookup tab.
 */
@Singleton
class SearchRepository @Inject constructor(
    private val api: LastFmApiService,
    private val sessionPreferences: SessionPreferences,
    private val innerTube: InnerTubeMusicApi,
    private val watchRepository: com.neonsong.app.data.watch.YouTubeWatchRepository,
    private val http: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val suggestionsCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    suspend fun getSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val cached = suggestionsCache[trimmed.lowercase()]
        if (cached != null) return@withContext cached
        val url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=${URLEncoder.encode(trimmed, "UTF-8")}"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", YOUTUBE_WEB_USER_AGENT)
            .build()
        try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string() ?: return@withContext emptyList()
                val array = json.parseToJsonElement(body) as? JsonArray ?: return@withContext emptyList()
                if (array.size < 2) return@withContext emptyList()
                val suggestions = array[1] as? JsonArray ?: return@withContext emptyList()
                val list = suggestions.mapNotNull { (it as? JsonPrimitive)?.content }
                if (list.isNotEmpty()) {
                    if (suggestionsCache.size > 200) suggestionsCache.clear()
                    suggestionsCache[trimmed.lowercase()] = list
                }
                list
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            emptyList()
        }
    }

    suspend fun search(tab: SearchTab, query: String): List<SearchResultItem> {
        if (query.isBlank()) return emptyList()
        return when (tab) {
            SearchTab.TRACKS -> innerTube.searchSongs(query, throwOnError = true).map { track ->
                SearchResultItem(
                    name = track.title,
                    artist = track.artist,
                    artworkUrl = track.artworkUrl,
                    subtitle = track.album,
                    videoId = track.videoId,
                    entityId = track.videoId,
                    durationSeconds = track.durationSeconds,
                )
            }
            SearchTab.ARTISTS -> innerTube.searchArtists(query, throwOnError = true).map { artist ->
                SearchResultItem(
                    name = artist.name,
                    artworkUrl = artist.artworkUrl,
                    subtitle = artist.subtitle,
                    entityId = artist.browseId,
                )
            }
            SearchTab.ALBUMS -> innerTube.searchAlbums(query, throwOnError = true).map { album ->
                SearchResultItem(
                    name = album.name,
                    artist = album.artist,
                    artworkUrl = album.artworkUrl,
                    subtitle = album.subtitle,
                    entityId = album.browseId,
                )
            }
            SearchTab.PLAYLISTS -> innerTube.searchPlaylists(query, throwOnError = true).map { playlist ->
                SearchResultItem(
                    name = playlist.title,
                    artist = playlist.author,
                    artworkUrl = playlist.artworkUrl,
                    subtitle = playlist.author?.takeIf(String::isNotBlank) ?: "YouTube Music playlist",
                    entityId = playlist.id,
                )
            }
            // No shared key: user search needs a personal key, otherwise empty.
            SearchTab.USERS -> {
                val key = sessionPreferences.session.first().apiKey
                if (key.isBlank()) emptyList() else lookupUser(key, query)
            }
            SearchTab.VIDEOS -> watchRepository.searchGeneralVideos(query).items.map { video ->
                SearchResultItem(
                    name = video.title,
                    artist = video.channelName,
                    url = "https://www.youtube.com/watch?v=${video.videoId}",
                    artworkUrl = video.thumbnailUrl,
                    subtitle = listOfNotNull(
                        video.viewCountText,
                        video.publishedTimeText,
                        if (video.isLive) "LIVE" else video.durationText,
                    ).joinToString(" • ").takeIf(String::isNotBlank),
                    videoId = video.videoId,
                    entityId = video.videoId,
                    durationSeconds = video.durationSeconds,
                )
            }
        }.filter { it.name.isNotBlank() }
    }

    /** Returns the native-playable tracks behind a YT Music artist/album result. */
    suspend fun songsFor(item: SearchResultItem): List<YouTubeMusicTrack> =
        item.entityId?.takeIf(String::isNotBlank)?.let { innerTube.browseSongs(it) }.orEmpty()

    /**
     * Resolves the official Music Video (video clip) for a song, prioritizing official
     * music videos over topic channels, static album art audio, or lyric videos.
     */
    suspend fun findMusicVideo(
        title: String,
        artist: String,
        targetDurationMs: Long? = null,
    ): String? = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext null
        val cleanedSearchTitle = com.neonsong.app.data.video.VideoTitleMatcher.buildCleanSearchTitle(title, artist)
            .ifBlank { title.trim() }
        val primarySearchArtist = com.neonsong.app.data.video.VideoTitleMatcher.splitArtists(artist)
            .firstOrNull()?.ifBlank { artist.trim() } ?: artist.trim()

        val primaryQuery = if (cleanedSearchTitle.length <= 2) {
            "$primarySearchArtist \"$cleanedSearchTitle\" official music video"
        } else {
            "$cleanedSearchTitle $primarySearchArtist official music video".trim()
        }
        val primaryVideos = com.neonsong.app.util.cancellableRunCatching {
            innerTube.searchVideos(primaryQuery, limit = 15)
        }.getOrDefault(emptyList())
        val fallbackVideos = if (primaryVideos.isEmpty() || cleanedSearchTitle.length <= 2) {
            val secondQuery = if (cleanedSearchTitle.length <= 2) {
                "【$primarySearchArtist】$cleanedSearchTitle"
            } else {
                "$cleanedSearchTitle $primarySearchArtist official video"
            }
            com.neonsong.app.util.cancellableRunCatching {
                innerTube.searchVideos(secondQuery, limit = 12)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val videos = (primaryVideos + fallbackVideos).distinctBy { it.videoId }
        if (videos.isEmpty()) return@withContext null

        videos.mapNotNull { v ->
            val candidate = com.neonsong.app.data.video.VideoMatchCandidate(
                videoId = v.videoId,
                title = v.title,
                artist = v.artist,
                durationSeconds = v.durationSeconds,
                channelId = v.channelId,
                isVerifiedArtistChannel = v.isVerifiedArtistChannel,
                isOfficialMusicVideo = v.isOfficialMusicVideo,
                isAudioArtTrack = v.isAudioArtTrack,
                isShortForm = v.isShortForm,
            )
            val scored = com.neonsong.app.data.video.VideoTitleMatcher.scoreMusicVideoCandidate(
                trackTitle = title,
                trackArtist = artist,
                candidate = candidate,
                targetDurationMs = targetDurationMs,
            ) ?: return@mapNotNull null
            v.videoId to scored
        }
            .sortedWith(
                compareByDescending<Pair<String, com.neonsong.app.data.video.ScoredVideoMatch>> { it.second.score }
                    .thenByDescending { it.second.exactCoreTitleMatch },
            )
            .firstOrNull()
            ?.first
    }

    /**
     * Builds playback continuation for a selected search result without
     * changing the visible search results. Similar tracks come from Last.fm;
     * an artist search is only a fallback when that graph is unavailable.
     * Titles are deliberately unique so covers/remakes of the searched song
     * cannot fill the queue.
     */
    suspend fun similarSongsFor(item: SearchResultItem, limit: Int = 25): List<GeneratedTrack> =
        withContext(Dispatchers.IO) {
            val seedTitle = item.name.trim()
            val seedArtist = item.artist.orEmpty().trim()
            val videoId = item.videoId
            if (seedTitle.isBlank()) return@withContext emptyList()

            val related = if (!videoId.isNullOrBlank()) {
                try {
                    innerTube.fetchRelatedSongs(videoId, limit = limit * 2, prefetchStreams = false)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                emptyList()
            }

            val candidates = if (related.isNotEmpty()) {
                related.map { track ->
                    GeneratedTrack(
                        name = track.title,
                        artist = track.artist,
                        artworkUrl = track.artworkUrl,
                        album = track.album,
                        url = "https://music.youtube.com/watch?v=${track.videoId}",
                    )
                }
            } else {
                // No shared key: without a personal key there is no Last.fm
                // fallback — the YT radio above (empty here) is the result.
                val apiKey = sessionPreferences.session.first().apiKey
                if (apiKey.isBlank()) {
                    emptyList()
                } else try {
                    val response = api.get(
                        mapOf(
                            "method" to "track.getsimilar",
                            "track" to seedTitle,
                            "artist" to seedArtist,
                            "limit" to (limit * 3).coerceAtMost(100).toString(),
                            "api_key" to apiKey,
                            "format" to "json",
                            "autocorrect" to "1",
                        ),
                    )
                    val body = response.body()?.string()
                    if (!response.isSuccessful || body.isNullOrBlank()) {
                        emptyList()
                    } else {
                        val root = json.parseToJsonElement(body).jsonObject
                        GenerateJson.normalise(root["similartracks"]?.jsonObject?.get("track"))
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            }

            val seedTitleKey = queueTitleKey(seedTitle)
            val seedTitleLower = seedTitle.lowercase()
            val seenTitles = mutableSetOf(seedTitleKey)
            val artistCounts = mutableMapOf<String, Int>()

            candidates.filter { candidate ->
                val title = candidate.name.trim()
                val titleLower = title.lowercase()
                val titleKey = queueTitleKey(title)
                val artistKey = candidate.artist.trim().lowercase()
                val artistCount = artistCounts[artistKey] ?: 0

                val isDisallowed = titleLower.contains("mashup") || titleLower.contains("jukebox") ||
                    titleLower.contains("megamix") || titleLower.contains("all songs") ||
                    titleLower.contains("nonstop") || titleLower.contains("slowed") ||
                    titleLower.contains("compilation")
                val isSameSong = titleKey == seedTitleKey || titleLower == seedTitleLower

                val keep = !isDisallowed && !isSameSong &&
                    titleKey.isNotBlank() &&
                    candidate.artist.isNotBlank() &&
                    artistCount < 3 &&
                    seenTitles.add(titleKey)

                if (keep) artistCounts[artistKey] = artistCount + 1
                keep
            }.take(limit)
        }

    private suspend fun lookupUser(key: String, username: String): List<SearchResultItem> {
        val response = api.get(
            mapOf(
                "method" to "user.getinfo",
                "user" to username.trim(),
                "api_key" to key,
                "format" to "json",
            ),
        )
        val body = response.body()?.string() ?: return emptyList()
        if (!response.isSuccessful) return emptyList()
        val user = json.parseToJsonElement(body).jsonObject["user"]?.jsonObject ?: return emptyList()
        val name = (user["name"] as? JsonPrimitive)?.content.orEmpty()
        if (name.isBlank()) return emptyList()
        val images = user["image"]?.let { GenerateJson.asObjectList(it) }.orEmpty()
        val avatarUrl = images.lastOrNull {
            (it["#text"] as? JsonPrimitive)?.content?.isNotBlank() == true
        }?.get("#text")?.let { (it as? JsonPrimitive)?.content }
        val realName = (user["realname"] as? JsonPrimitive)?.content
        val playcount = (user["playcount"] as? JsonPrimitive)?.content
        return listOf(
            SearchResultItem(
                name = name,
                artist = realName?.takeIf(String::isNotBlank),
                url = (user["url"] as? JsonPrimitive)?.content.orEmpty(),
                listeners = playcount,
                artworkUrl = avatarUrl,
            ),
        )
    }

    private fun queueTitleKey(title: String): String = title
        .lowercase()
        .replace(TITLE_VARIANT, " ")
        .replace(NON_TITLE_CHARACTER, "")

    private companion object {
        val TITLE_VARIANT = Regex(
            """\s*[\[(][^)\]]*\b(?:official|video|audio|lyrics?|cover|karaoke|remaster(?:ed)?|live|version|edit|mix|slowed|reverb)[^)\]]*[])]""",
            RegexOption.IGNORE_CASE,
        )
        val NON_TITLE_CHARACTER = Regex("[^\\p{L}\\p{N}]+")
    }
}
