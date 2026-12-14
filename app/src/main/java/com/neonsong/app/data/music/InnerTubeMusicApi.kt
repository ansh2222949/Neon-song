package com.neonsong.app.data.music

import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.ytmusic.YtMusicAuthManager
import com.neonsong.app.data.ytmusic.YtConnection
import com.neonsong.app.util.cancellableRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class YouTubeMusicTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val artworkUrl: String? = null,
    val durationSeconds: Int? = null,
    val channelId: String? = null,
    val isVerifiedArtistChannel: Boolean = false,
    val isOfficialMusicVideo: Boolean = false,
    val isAudioArtTrack: Boolean = false,
    val isShortForm: Boolean = false,
    val albumBrowseId: String? = null,
)

data class CounterpartVideoInfo(
    val videoId: String,
    val isOfficialMusicVideo: Boolean,
    val artistChannelId: String? = null,
)

enum class YouTubeMusicEntityKind { ARTIST, ALBUM }

data class YouTubeMusicEntity(
    val kind: YouTubeMusicEntityKind,
    val name: String,
    val artist: String? = null,
    val subtitle: String? = null,
    val browseId: String,
    val playlistId: String? = null,
    val artworkUrl: String? = null,
)

data class YouTubeAudioStream(
    val videoId: String,
    val url: String,
    val itag: Int?,
    val mimeType: String?,
    val codec: String?,
    val bitrate: Int,
    val sampleRateHz: Int?,
    val durationMs: Long?,
    val contentLength: Long?,
    val isAdaptive: Boolean,
    val clientProfile: String,
    val authScope: String,
    val requestHeaders: Map<String, String> = emptyMap(),
    val expiresAtEpochMs: Long? = null,
) {
    val mediaCacheKey: String
        get() = "youtube:$videoId:$clientProfile:${itag ?: -1}:$authScope:${expiresAtEpochMs ?: 0L}"
}

data class YtMusicTasteSignals(
    val recentTracks: List<YouTubeMusicTrack> = emptyList(),
    val likedTracks: List<YouTubeMusicTrack> = emptyList(),
    val feedTracks: List<YouTubeMusicTrack> = emptyList(),
)

/** A provider explicitly identified the media as unavailable, rather than a
 * request merely failing because the network or extractor was slow. */
class ConfirmedUnplayableMediaException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

data class YouTubePlaylistResult(
    val id: String,
    val title: String,
    val author: String? = null,
    val artworkUrl: String? = null,
    val trackCount: Int = 0,
    val tracks: List<YouTubeMusicTrack> = emptyList(),
    /** False when continuation pages failed mid-load and [tracks] is only a
     *  prefix. Callers showing this must offer retry instead of caching it
     *  as the full playlist. */
    val isComplete: Boolean = true,
)

data class YouTubePlaylistSummary(
    val id: String,
    val title: String,
    val author: String? = null,
    val trackCountText: String? = null,
    val artworkUrl: String? = null,
)

data class YtAccountInfo(
    val accountName: String,
    val channelHandle: String? = null,
    val photoUrl: String? = null,
)

/**
 * One switchable YouTube channel within the signed-in session. Selection is
 * applied per-request, never via cookies: [pageId] (brand-channel delegation
 * token from `account/get_account_switcher`'s `pageIdToken`, the same
 * `pageid=` music.youtube.com sends when the user picks a channel) goes out
 * as the `X-Goog-PageId` header (+`X-Goog-AuthUser: 0`); [channelId]
 * (legacy `onBehalfOfUser`/UC token from `account_menu`) is sent as the
 * InnerTube context `user.onBehalfOfUser`; [authUserIndex] (multi-login
 * session index) goes out as the `X-Goog-AuthUser` header. Blank [pageId]
 * + null [channelId] = YouTube's default (first) channel.
 */
data class YtChannelOption(
    val channelId: String? = null,
    val authUserIndex: Int? = null,
    val accountName: String,
    val channelHandle: String? = null,
    val photoUrl: String? = null,
    val isActive: Boolean = false,
    val pageId: String = "",
)

/** One item of an OWNED playlist, carrying its `setVideoId` — the unique
 *  per-entry token required by ACTION_REMOVE_VIDEO edits. */
data class YtOwnedPlaylistItem(
    val videoId: String,
    val setVideoId: String? = null,
)

data class YtOwnedPlaylist(
    val id: String,
    val title: String,
    val items: List<YtOwnedPlaylistItem> = emptyList(),
    val isComplete: Boolean = true,
)

/**
 * Client for the same private InnerTube endpoints used by the YouTube Music
 * web/mobile clients. Search uses WEB_REMIX; playback delegates first to
 * InnerTubeX and keeps the older direct/NewPipe extractors as bounded fallbacks.
 *
 * Anonymous by default — but when a YouTube Music account is connected via
 * [YtMusicAuthManager], requests can opt in to the account's cookies +
 * SAPISIDHASH Authorization header, unlocking library browsing, playlist
 * creation and playlist edits (the same surfaces music.youtube.com uses).
 *
 * InnerTube is not a public/stable Google API. The web client key/version
 * are therefore bootstrapped from music.youtube.com and cached instead of
 * permanently tying search to a stale build identifier.
 */
@Singleton
class InnerTubeMusicApi @Inject constructor(
    private val http: OkHttpClient,
    private val streamExtractor: YouTubeStreamExtractor,
    private val innerTubeXExtractor: InnerTubeXStreamExtractor,
    private val ytAuth: YtMusicAuthManager,
    private val settingsPreferences: SettingsPreferences,
    private val trafficGuard: InnerTubeTrafficGuard,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val matchCache = ConcurrentHashMap<String, YouTubeMusicTrack>()
    @Volatile private var cachedHomeRoot: CachedHomeRoot? = null
    private val inFlightHomeRoots = ConcurrentHashMap<String, Deferred<JsonObject>>()
    @Volatile private var cachedTasteSignals: CachedTasteSignals? = null
    private val inFlightTasteRequests = ConcurrentHashMap<String, Deferred<YtMusicTasteSignals>>()
    private val preferredLikedBrowseIdByAccount = ConcurrentHashMap<String, String>()
    @Volatile private var cachedNewReleases: CachedNewReleases? = null
    private val inFlightNewReleases = ConcurrentHashMap<String, Deferred<List<YouTubePlaylistSummary>>>()
    @Volatile private var cachedCharts: CachedCharts? = null
    private val inFlightCharts = ConcurrentHashMap<String, Deferred<List<YouTubeMusicTrack>>>()
    private val artistPageCache = object : LinkedHashMap<String, Pair<Long, com.neonsong.app.data.model.ArtistPageData>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, com.neonsong.app.data.model.ArtistPageData>>): Boolean = size > 64
    }
    private val inFlightArtistPages = ConcurrentHashMap<String, Deferred<com.neonsong.app.data.model.ArtistPageData?>>()
    private val albumPageCache = object : LinkedHashMap<String, Pair<Long, com.neonsong.app.data.model.AlbumPageData>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, com.neonsong.app.data.model.AlbumPageData>>): Boolean = size > 64
    }
    private val inFlightAlbumPages = ConcurrentHashMap<String, Deferred<com.neonsong.app.data.model.AlbumPageData?>>()
    private val entitySearchCache = object : LinkedHashMap<String, CachedEntitySearch>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntitySearch>): Boolean = size > 128
    }
    private val inFlightEntitySearches = ConcurrentHashMap<String, Deferred<List<YouTubeMusicEntity>>>()

    private val sessionConfig = InnerTubeSessionConfig(
        http = http,
        json = json,
        ytAuth = ytAuth,
        settingsPreferences = settingsPreferences,
        trafficGuard = trafficGuard,
    )
    private val streamResolver = InnerTubeStreamResolver(
        http = http,
        streamExtractor = streamExtractor,
        innerTubeXExtractor = innerTubeXExtractor,
        ytAuth = ytAuth,
        trafficGuard = trafficGuard,
        sessionConfig = sessionConfig,
        onInvalidateMatchCache = { videoId -> matchCache.values.removeIf { it.videoId == videoId } },
    )

    init {
        trafficGuard.addSessionResetListener {
            sessionConfig.resetSession()
            invalidateFeedCaches()
        }
    }

    /** Clears feed/browse/search TTL caches on explicit pull-to-refresh or session reset. */
    fun invalidateFeedCaches() {
        cachedHomeRoot = null
        cachedTasteSignals = null
        cachedNewReleases = null
        cachedCharts = null
        synchronized(artistPageCache) { artistPageCache.clear() }
        synchronized(albumPageCache) { albumPageCache.clear() }
        synchronized(entitySearchCache) { entitySearchCache.clear() }
    }

    fun isBackgroundPrefetchPaused(): Boolean = sessionConfig.isBackgroundPrefetchPaused()

    fun invalidateCache(videoId: String) = streamResolver.invalidateCache(videoId)

    /** Marks the exact extractor/client that produced a rejected URL, then
     * clears its state so the next attempt cannot pick the same stale result. */
    fun reportPlaybackFailure(videoId: String, rejected: YouTubeAudioStream? = null) =
        streamResolver.reportPlaybackFailure(videoId, rejected)

    /** Proactively resolves and seeds the in-memory stream cache in the background */
    fun prefetchStream(videoId: String) = streamResolver.prefetchStream(videoId)

    /** Instant in-memory stream peek for 0ms playback (Desktop way). Returns null if not cached/fresh. */
    fun peekCachedStream(videoId: String): YouTubeAudioStream? = streamResolver.peekCachedStream(videoId)

    /** Resolves and byte-probes an expiring googlevideo URL immediately before use. */
    suspend fun resolveAudioStream(videoId: String): YouTubeAudioStream =
        streamResolver.resolveAudioStream(videoId)

    suspend fun resolveAudioStream(videoId: String, isPrefetch: Boolean): YouTubeAudioStream =
        streamResolver.resolveAudioStream(videoId, isPrefetch)

    /**
     * Download-only NewPipe extraction preferring the Opus (WebM) rendition, which
     * the download pipeline remuxes losslessly into a fully tagged .opus file.
     * No fallback to [resolveAudioStream]: the download path already tried it.
     */
    suspend fun resolveDownloadStream(videoId: String): YouTubeAudioStream =
        streamResolver.resolveDownloadStream(videoId)

    /** Warms cached Music web config + www.youtube.com webVisitorData without blocking startup. */
    suspend fun preWarmPlayback() = sessionConfig.preWarmPlayback()

    fun getEffectiveHlGl(): Pair<String, String> = sessionConfig.getEffectiveHlGl()

    fun extractPlaylistId(input: String): String {
        val clean = input.trim()
        if (clean.contains("list=")) {
            return clean.substringAfter("list=").substringBefore('&').substringBefore('#')
        }
        if (clean.contains("playlist/")) {
            return clean.substringAfter("playlist/").substringBefore('?').substringBefore('/')
        }
        return clean
    }

    /**
     * Loads and parses any YouTube Music or standard YouTube playlist by ID or
     * URL — following continuation pages until the playlist is exhausted, so
     * playlists of ANY length import fully (a single browse response only
     * returns ~100 items, which used to silently truncate imports).
     *
     * When an account is connected, the first attempt is authenticated so
     * owned/private playlists resolve too; it transparently falls back to
     * anonymous for public ones.
     * [maxTracks] keeps preview/radio surfaces bounded; imports leave it null
     * and retain the exhaustive continuation behavior above.
     */
    suspend fun fetchPlaylist(
        playlistIdOrUrl: String,
        maxTracks: Int? = null,
        progressive: Boolean = false,
        onPageLoaded: ((List<YouTubeMusicTrack>) -> Unit)? = null,
    ): YouTubePlaylistResult? = withContext(Dispatchers.IO) {
        val rawId = extractPlaylistId(playlistIdOrUrl)
        if (rawId.isBlank()) return@withContext null
        val browseId = when {
            rawId.startsWith("VL") || rawId.startsWith("RDCLAK") || rawId.startsWith("FE") || rawId.startsWith("MPRE") || rawId.startsWith("UC") -> rawId
            else -> "VL$rawId"
        }

        val rootResult = cancellableRunCatching { fetchPlaylistRoot(browseId) }
        val (root, authenticatedAs) = rootResult.getOrNull() ?: run {
            val cause = rootResult.exceptionOrNull()?.javaClass?.simpleName
                ?: "null-response"
            android.util.Log.w(
                PLAYLIST_LOG_TAG,
                "playlist-root-failed browseId=$browseId error=$cause",
            )
            return@withContext null
        }
        val isLiked = com.neonsong.app.data.playlist.PlaylistImportManager.isYtLikedId(rawId)
        val header = InnerTubeResponseParsers.playlistHeader(root)
        val title = InnerTubeResponseParsers.extractTitleFromHeader(header, root)
            ?: if (isLiked) "Liked Music" else null

        val author = header?.obj("subtitle")?.array("runs")?.firstOrNull()?.asObject()?.string("text")
            ?: header?.obj("straplineTextOne")?.array("runs")?.firstOrNull()?.asObject()?.string("text")
            ?: InnerTubeResponseParsers.findFirstAuthor(header)
            ?: if (isLiked) "YouTube Music" else null

        val artworkUrl = InnerTubeResponseParsers.extractArtworkFromHeader(header, root)

        val trackLimit = maxTracks?.coerceAtLeast(1)
        val songs = mutableListOf<YouTubeMusicTrack>()
        val isNextResponse = (root as? JsonObject)?.obj("contents")?.obj("singleColumnMusicWatchNextResultsRenderer") != null ||
            (root as? JsonObject)?.obj("currentVideoEndpoint") != null
        val playlistPage = browseId.startsWith("VL") && !isNextResponse
        fun trackContainers(page: JsonElement): List<JsonElement> =
            if (playlistPage) InnerTubeResponseParsers.playlistTrackContainers(page) else listOf(page)
        val initialContainers = trackContainers(root)
        val initialSongs = if (initialContainers.isNotEmpty()) {
            initialContainers.flatMap(InnerTubeResponseParsers::parseSongRenderers).ifEmpty { InnerTubeResponseParsers.parseSongRenderers(root) }
        } else {
            InnerTubeResponseParsers.parseSongRenderers(root)
        }.distinctBy { it.videoId }.let { parsed ->
            trackLimit?.let { parsed.take(it) } ?: parsed
        }
        if (initialSongs.isEmpty() && initialContainers.isEmpty()) {
            val topKeys = (root as? JsonObject)?.keys?.take(8)?.joinToString(",").orEmpty()
            android.util.Log.w(
                PLAYLIST_LOG_TAG,
                "playlist-empty-containers browseId=$browseId keys=$topKeys",
            )
            return@withContext null
        }
        val containers = if (initialContainers.isNotEmpty()) initialContainers else listOf(root)
        songs += initialSongs

        // Follow continuation pages until gone. Safety cap is enormous on
        // purpose (60k tracks) — it only exists to bound a pathological loop.
        fun continuation(containers: List<JsonElement>, pageJson: JsonElement): String? =
            containers.firstNotNullOfOrNull {
                if (playlistPage) InnerTubeResponseParsers.playlistTrackContinuationToken(it) else InnerTubeResponseParsers.genericContinuationToken(it)
            } ?: InnerTubeResponseParsers.genericContinuationToken(pageJson)
        var token = continuation(containers, root)
        if ((trackLimit != null || progressive) && songs.isNotEmpty()) {
            onPageLoaded?.invoke(songs.toList())
        }
        val seenTokens = mutableSetOf<String>()
        val knownVideoIds = songs.mapTo(mutableSetOf()) { it.videoId }
        var page = 0
        var truncated = false
        while (
            !token.isNullOrBlank() &&
            page < MAX_CONTINUATION_PAGES &&
            (trackLimit == null || songs.size < trackLimit)
        ) {
            val currentToken = token ?: break
            if (!seenTokens.add(currentToken)) {
                truncated = true
                break
            }
            val nextPage = cancellableRunCatching {
                browseContinuation(currentToken, authenticated = authenticatedAs)
            }.getOrNull()
            if (nextPage == null) {
                // Transient page failure (rate-limit/offline): keep the tracks
                // already collected instead of failing the whole playlist —
                // callers surface isComplete=false with a retry affordance.
                android.util.Log.w(
                    PLAYLIST_LOG_TAG,
                    "playlist-continuation-failed browseId=$browseId page=$page collected=${songs.size}",
                )
                truncated = true
                break
            }
            val pageContainers = trackContainers(nextPage)
            val pageSongs = if (pageContainers.isNotEmpty()) {
                pageContainers.flatMap(InnerTubeResponseParsers::parseSongRenderers)
            } else {
                InnerTubeResponseParsers.parseSongRenderers(nextPage)
            }
            if (pageSongs.isEmpty()) {
                android.util.Log.w(
                    PLAYLIST_LOG_TAG,
                    "playlist-continuation-empty browseId=$browseId page=$page collected=${songs.size}",
                )
                truncated = true
                break
            }
            val newSongs = pageSongs
                .filter { knownVideoIds.add(it.videoId) }
                .let { parsed -> trackLimit?.let { parsed.take(it - songs.size) } ?: parsed }
            songs += newSongs
            if (trackLimit != null || progressive) onPageLoaded?.invoke(songs.toList())
            token = continuation(pageContainers, nextPage)
            page++
        }
        if (!token.isNullOrBlank() && (trackLimit == null || songs.size < trackLimit)) truncated = true
        if (trackLimit == null && songs.isNotEmpty()) onPageLoaded?.invoke(songs.toList())
        if (truncated) {
            android.util.Log.w(
                PLAYLIST_LOG_TAG,
                "playlist-truncated browseId=$browseId collected=${songs.size} pages=$page",
            )
        }
        // Zero tracks means nothing usable loaded (root error page, private /
        // deleted playlist, or blocked request) — keep the null contract so
        // callers fall back to cached data / error UI instead of an empty list.
        if (songs.isEmpty()) {
            android.util.Log.w(PLAYLIST_LOG_TAG, "playlist-no-tracks browseId=$browseId")
            return@withContext null
        }
        YouTubePlaylistResult(
            id = rawId,
            title = title ?: "",
            author = author,
            artworkUrl = artworkUrl,
            trackCount = songs.size,
            tracks = songs,
            isComplete = !truncated,
        )
    }

    suspend fun fetchPlaylistArtwork(playlistIdOrUrl: String): String? = withContext(Dispatchers.IO) {
        val rawId = extractPlaylistId(playlistIdOrUrl)
        if (rawId.isBlank()) return@withContext null
        val browseId = when {
            rawId.startsWith("VL") || rawId.startsWith("RDCLAK") || rawId.startsWith("FE") || rawId.startsWith("MPRE") || rawId.startsWith("UC") -> rawId
            else -> "VL$rawId"
        }
        val root = fetchPlaylistRoot(browseId)?.first ?: return@withContext null
        InnerTubeResponseParsers.extractArtworkFromHeader(InnerTubeResponseParsers.playlistHeader(root), root)
            ?: InnerTubeResponseParsers.parseSongRenderers(root).firstNotNullOfOrNull { it.artworkUrl?.takeIf(String::isNotBlank) }
    }

    private suspend fun fetchPlaylistRoot(browseId: String): Pair<JsonElement, Boolean>? {
        val isLiked = com.neonsong.app.data.playlist.PlaylistImportManager.isYtLikedId(browseId)
        if (ytAuth.connection.value.isConnected) {
            cancellableRunCatching { browseRoot(browseId, authenticated = true) }.getOrNull()?.let {
                if (InnerTubeResponseParsers.parseSongRenderers(it).isNotEmpty()) return it to true
            }
            if (isLiked) {
                cancellableRunCatching { browseRoot("FEmusic_liked_videos", authenticated = true) }.getOrNull()?.let {
                    if (InnerTubeResponseParsers.parseSongRenderers(it).isNotEmpty()) return it to true
                }
                if (browseId != "LM") {
                    cancellableRunCatching { browseRoot("LM", authenticated = true) }.getOrNull()?.let {
                        if (InnerTubeResponseParsers.parseSongRenderers(it).isNotEmpty()) return it to true
                    }
                }
            }
        }
        cancellableRunCatching { browseRoot(browseId, authenticated = false) }.getOrNull()?.let {
            if (InnerTubeResponseParsers.parseSongRenderers(it).isNotEmpty()) return it to false
        }
        // RDCLAK / RD-prefixed IDs (radio/mix) or Liked Music fall back to the "next" endpoint
        if (browseId.startsWith("RDCLAK") || browseId.startsWith("RD") || isLiked) {
            val playlistId = if (isLiked) "LM" else browseId.removePrefix("VL")
            val auth = ytAuth.connection.value.isConnected
            cancellableRunCatching { fetchPlaylistViaNext(playlistId, authenticated = auth) }.getOrNull()?.let {
                return it to auth
            }
        }
        return null
    }

    /**
     * Resolves a playlist (RDCLAK…, RD… radio/mix or Liked Music fallback)
     * through the `next` endpoint when browse fails or returns no tracks.
     */
    private suspend fun fetchPlaylistViaNext(playlistId: String, authenticated: Boolean = false): JsonElement? {
        val config = sessionConfig.getWebConfig()
        val root = sessionConfig.post(
            url = "$MUSIC_API/next?${config.query}",
            body = buildJsonObject {
                put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData, authenticated = authenticated))
                put("playlistId", playlistId)
                put("isAudioOnly", true)
            },
            clientName = "WEB_REMIX",
            clientVersion = config.clientVersion,
            userAgent = WEB_USER_AGENT,
            authenticated = authenticated,
            callTimeoutMs = RELATED_REQUEST_TIMEOUT_MS,
        )
        // Sanity-check: the response must contain at least one track renderer.
        val hasTracks = InnerTubeResponseParsers.parseSongRenderers(root).isNotEmpty()
        return if (hasTracks) root else null
    }

    /** The account's own library playlists (FEmusic_liked_playlists). */
    suspend fun fetchLibraryPlaylists(): List<YouTubePlaylistSummary> = withContext(Dispatchers.IO) {
        val config = sessionConfig.getWebConfig()
        // Let the initial request failure propagate. Treating a network/auth
        // failure as a real empty library made valid playlists flash away.
        val root = sessionConfig.post(
            url = "$MUSIC_API/browse?${config.query}",
            body = buildJsonObject {
                put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData, authenticated = true))
                put("browseId", LIBRARY_PLAYLISTS_BROWSE_ID)
            },
            clientName = "WEB_REMIX",
            clientVersion = config.clientVersion,
            userAgent = WEB_USER_AGENT,
            authenticated = true,
        )

        val summaries = InnerTubeResponseParsers.parsePlaylistRenderers(root).toMutableList()
        var token = InnerTubeResponseParsers.genericContinuationToken(root)
        val seenTokens = mutableSetOf<String>()
        var page = 0
        while (!token.isNullOrBlank() && page < 20 && seenTokens.add(token)) {
            val nextPage = cancellableRunCatching { browseContinuation(token, authenticated = true) }.getOrNull() ?: break
            summaries += InnerTubeResponseParsers.parsePlaylistRenderers(nextPage)
            token = InnerTubeResponseParsers.genericContinuationToken(nextPage)
            page++
        }
        summaries.distinctBy { it.id }.filter { it.id.isNotBlank() }
    }

    /** Read-only signals and playable Home-feed candidates from a connected
     * account. Coalesces overlapping requests (e.g. FeedRepository +
     * TasteProfileProvider) and shares the cached/in-flight Home browse root. */
    suspend fun fetchTasteSignals(
        recentLimit: Int = 30,
        likedLimit: Int = 24,
        feedLimit: Int = 40,
    ): YtMusicTasteSignals = withContext(Dispatchers.IO) {
        if (!ytAuth.connection.value.isConnected) return@withContext YtMusicTasteSignals()
        val accountKey = sessionConfig.accountCacheKey()
        val now = System.currentTimeMillis()
        cachedTasteSignals?.let { cached ->
            if (cached.accountKey == accountKey &&
                now - cached.cachedAtMs < TASTE_SIGNALS_CACHE_TTL_MS &&
                cached.recentLimit >= recentLimit &&
                cached.likedLimit >= likedLimit &&
                cached.feedLimit >= feedLimit
            ) {
                return@withContext YtMusicTasteSignals(
                    recentTracks = cached.signals.recentTracks.take(recentLimit.coerceIn(0, 50)),
                    likedTracks = cached.signals.likedTracks.take(likedLimit.coerceIn(0, 50)),
                    feedTracks = cached.signals.feedTracks.take(feedLimit.coerceIn(0, 60)),
                )
            }
        }

        val reqRecent = maxOf(recentLimit.coerceIn(0, 50), 40)
        val reqLiked = maxOf(likedLimit.coerceIn(0, 50), 40)
        val reqFeed = maxOf(feedLimit.coerceIn(0, 60), 60)
        val sharedDeferred = inFlightTasteRequests.computeIfAbsent(accountKey) {
            lateinit var deferred: Deferred<YtMusicTasteSignals>
            deferred = streamResolver.apiScope.async(start = CoroutineStart.LAZY) {
                kotlinx.coroutines.coroutineScope {
                    val recent = async {
                        cancellableRunCatching { InnerTubeResponseParsers.parseSongRenderers(browseRoot(YT_HISTORY_BROWSE_ID, authenticated = true)) }
                            .getOrDefault(emptyList())
                            .distinctBy { it.videoId }
                            .take(reqRecent)
                    }
                    val liked = async {
                        cancellableRunCatching {
                            val preferred = preferredLikedBrowseIdByAccount[accountKey]
                            val root = when (preferred) {
                                "NONE" -> null
                                "FEmusic_liked_videos" -> cancellableRunCatching {
                                    browseRoot("FEmusic_liked_videos", authenticated = true)
                                }.getOrNull()
                                else -> {
                                    val primary = cancellableRunCatching {
                                        browseRoot(YT_LIKED_BROWSE_ID, authenticated = true)
                                    }.getOrNull()
                                    if (primary != null && InnerTubeResponseParsers.parseSongRenderers(primary).isNotEmpty()) {
                                        preferredLikedBrowseIdByAccount[accountKey] = YT_LIKED_BROWSE_ID
                                        primary
                                    } else {
                                        val fallback = cancellableRunCatching {
                                            browseRoot("FEmusic_liked_videos", authenticated = true)
                                        }.getOrNull()
                                        if (fallback != null && InnerTubeResponseParsers.parseSongRenderers(fallback).isNotEmpty()) {
                                            preferredLikedBrowseIdByAccount[accountKey] = "FEmusic_liked_videos"
                                            fallback
                                        } else {
                                            // Remember empty result only when primary responded cleanly with empty tracks.
                                            if (primary != null && fallback != null) {
                                                preferredLikedBrowseIdByAccount[accountKey] = "NONE"
                                            }
                                            fallback ?: primary
                                        }
                                    }
                                }
                            }
                            if (root != null) InnerTubeResponseParsers.parseSongRenderers(root) else emptyList()
                        }
                            .getOrDefault(emptyList())
                            .distinctBy { it.videoId }
                            .take(reqLiked)
                    }
                    val feed = async {
                        cancellableRunCatching {
                            InnerTubeResponseParsers.parseHomeFeedSongs(fetchHomeRootCoalesced(authenticated = true))
                        }
                            .getOrDefault(emptyList())
                            .distinctBy { it.videoId }
                            .take(reqFeed)
                    }
                    YtMusicTasteSignals(
                        recentTracks = recent.await(),
                        likedTracks = liked.await(),
                        feedTracks = feed.await(),
                    ).also { result ->
                        cachedTasteSignals = CachedTasteSignals(
                            accountKey = accountKey,
                            recentLimit = reqRecent,
                            likedLimit = reqLiked,
                            feedLimit = reqFeed,
                            cachedAtMs = System.currentTimeMillis(),
                            signals = result,
                        )
                    }
                }
            }
            deferred.invokeOnCompletion {
                inFlightTasteRequests.remove(accountKey, deferred)
            }
            deferred
        }
        sharedDeferred.start()
        val full = sharedDeferred.await()
        YtMusicTasteSignals(
            recentTracks = full.recentTracks.take(recentLimit.coerceIn(0, 50)),
            likedTracks = full.likedTracks.take(likedLimit.coerceIn(0, 50)),
            feedTracks = full.feedTracks.take(feedLimit.coerceIn(0, 60)),
        )
    }

    suspend fun fetchNewReleases(): List<YouTubePlaylistSummary> = withContext(Dispatchers.IO) {
        val isAuth = ytAuth.connection.value.isConnected
        val hlGl = getEffectiveHlGl()
        val accountKey = if (isAuth) sessionConfig.accountCacheKey() else ANONYMOUS_AUTH_SCOPE
        val cacheKey = "$isAuth|$accountKey|${hlGl.first}_${hlGl.second}"
        val now = System.currentTimeMillis()
        cachedNewReleases?.let { cached ->
            if (cached.cacheKey == cacheKey && now - cached.cachedAtMs < FEED_METADATA_CACHE_TTL_MS) {
                return@withContext cached.items
            }
        }
        val deferred = inFlightNewReleases.computeIfAbsent(cacheKey) {
            lateinit var job: Deferred<List<YouTubePlaylistSummary>>
            job = streamResolver.apiScope.async(start = CoroutineStart.LAZY) {
                val root = browseRoot(YT_NEW_RELEASES_BROWSE_ID, authenticated = isAuth)
                InnerTubeResponseParsers.parsePlaylistRenderers(root).also { items ->
                    cachedNewReleases = CachedNewReleases(cacheKey, System.currentTimeMillis(), items)
                }
            }
            job.invokeOnCompletion { inFlightNewReleases.remove(cacheKey, job) }
            job
        }
        deferred.start()
        cancellableRunCatching { deferred.await() }.getOrDefault(emptyList())
    }

    data class NewReleasesBrowseBatch(
        val directTracks: List<YouTubeMusicTrack>,
        val albums: List<YouTubePlaylistSummary>,
        val continuationToken: String?,
    )

    suspend fun fetchNewReleasesPage(continuationToken: String? = null): NewReleasesBrowseBatch = withContext(Dispatchers.IO) {
        val isAuth = ytAuth.connection.value.isConnected
        val root = if (!continuationToken.isNullOrBlank()) {
            browseContinuation(continuationToken, authenticated = isAuth)
        } else {
            browseRoot(YT_NEW_RELEASES_BROWSE_ID, authenticated = isAuth)
        }
        val directTracks = (InnerTubeResponseParsers.parseSongRenderers(root) + InnerTubeResponseParsers.parseHomeFeedSongs(root)).distinctBy { it.videoId }
        val albums = InnerTubeResponseParsers.parsePlaylistRenderers(root)
        val nextToken = InnerTubeResponseParsers.genericContinuationToken(root)
        NewReleasesBrowseBatch(directTracks, albums, nextToken)
    }


    suspend fun fetchNewReleasesAlbumsGrid(continuationToken: String? = null): Pair<List<YouTubePlaylistSummary>, String?> = withContext(Dispatchers.IO) {
        val isAuth = ytAuth.connection.value.isConnected
        val root = if (!continuationToken.isNullOrBlank()) {
            browseContinuation(continuationToken, authenticated = isAuth)
        } else {
            browseRoot("FEmusic_new_releases_albums", authenticated = isAuth)
        }
        val albums = InnerTubeResponseParsers.parsePlaylistRenderers(root)
        val nextToken = InnerTubeResponseParsers.genericContinuationToken(root)
        albums to nextToken
    }


    suspend fun fetchCharts(): List<YouTubeMusicTrack> = withContext(Dispatchers.IO) {
        val hlGl = getEffectiveHlGl()
        val cacheKey = "${hlGl.first}_${hlGl.second}"
        val now = System.currentTimeMillis()
        cachedCharts?.let { cached ->
            if (cached.cacheKey == cacheKey && now - cached.cachedAtMs < FEED_METADATA_CACHE_TTL_MS) {
                return@withContext cached.tracks
            }
        }
        val deferred = inFlightCharts.computeIfAbsent(cacheKey) {
            lateinit var job: Deferred<List<YouTubeMusicTrack>>
            job = streamResolver.apiScope.async(start = CoroutineStart.LAZY) {
                val root = browseRoot(YT_CHARTS_BROWSE_ID, authenticated = false)
                InnerTubeResponseParsers.parseSongRenderers(root).also { tracks ->
                    cachedCharts = CachedCharts(cacheKey, System.currentTimeMillis(), tracks)
                }
            }
            job.invokeOnCompletion { inFlightCharts.remove(cacheKey, job) }
            job
        }
        deferred.start()
        cancellableRunCatching { deferred.await() }.getOrDefault(emptyList())
    }

    private suspend fun fetchHomeRootCoalesced(authenticated: Boolean): JsonObject {
        val hlGl = getEffectiveHlGl()
        val accountKey = if (authenticated) sessionConfig.accountCacheKey() else ANONYMOUS_AUTH_SCOPE
        val key = "$authenticated|$accountKey|${hlGl.first}_${hlGl.second}"
        val now = System.currentTimeMillis()
        cachedHomeRoot?.let { cached ->
            if (cached.accountKey == key && cached.hlGl == hlGl && now - cached.cachedAtMs < HOME_ROOT_CACHE_TTL_MS) {
                return cached.root
            }
        }
        val deferred = inFlightHomeRoots.computeIfAbsent(key) {
            lateinit var job: Deferred<JsonObject>
            job = streamResolver.apiScope.async(start = CoroutineStart.LAZY) {
                browseRoot(YT_HOME_BROWSE_ID, authenticated = authenticated).also { root ->
                    cachedHomeRoot = CachedHomeRoot(
                        accountKey = key,
                        hlGl = hlGl,
                        cachedAtMs = System.currentTimeMillis(),
                        root = root,
                    )
                }
            }
            job.invokeOnCompletion {
                inFlightHomeRoots.remove(key, job)
            }
            job
        }
        deferred.start()
        return deferred.await()
    }

    suspend fun fetchHomeMixes(): List<YouTubePlaylistSummary> = withContext(Dispatchers.IO) {
        val isAuth = ytAuth.connection.value.isConnected
        cancellableRunCatching {
            val root = fetchHomeRootCoalesced(authenticated = isAuth)
            InnerTubeResponseParsers.parsePlaylistRenderers(root)
        }.getOrDefault(emptyList())
    }

    suspend fun fetchHomeSongs(): List<YouTubeMusicTrack> = withContext(Dispatchers.IO) {
        val isAuth = ytAuth.connection.value.isConnected
        cancellableRunCatching {
            val root = fetchHomeRootCoalesced(authenticated = isAuth)
            InnerTubeResponseParsers.parseHomeFeedSongs(root)
        }.getOrDefault(emptyList())
    }

    suspend fun fetchHomeShelves(): List<HomeShelf> = withContext(Dispatchers.IO) {
        val isAuth = ytAuth.connection.value.isConnected
        val root = cancellableRunCatching {
            try {
                fetchHomeRootCoalesced(authenticated = isAuth)
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (isAuth) fetchHomeRootCoalesced(authenticated = false) else throw error
            }
        }.getOrNull()

        if (root == null) emptyList() else cancellableRunCatching { InnerTubeResponseParsers.parseHomeShelves(root) }.getOrDefault(emptyList())
    }

    /**
     * Fetches the default YouTube Music Home page once and parses native shelves,
     * chips, continuation token, mixes, and tracks from the single browse response.
     */
    suspend fun fetchHomeBundle(throwOnError: Boolean = false): HomeBrowseBundle = withContext(Dispatchers.IO) {
        val isAuth = ytAuth.connection.value.isConnected
        val rootResult = cancellableRunCatching {
            try {
                fetchHomeRootCoalesced(authenticated = isAuth)
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (isAuth) fetchHomeRootCoalesced(authenticated = false) else throw error
            }
        }
        val root = if (throwOnError) rootResult.getOrThrow() else rootResult.getOrNull()
        if (root == null) return@withContext HomeBrowseBundle()

        val shelves = cancellableRunCatching { InnerTubeResponseParsers.parseHomeShelves(root) }.getOrDefault(emptyList())
        val chips = cancellableRunCatching { InnerTubeResponseParsers.parseHomeChips(root) }.getOrDefault(emptyList())
        val continuationToken = cancellableRunCatching { InnerTubeResponseParsers.parseHomeContinuationToken(root) }.getOrNull()
        val mixes = cancellableRunCatching { InnerTubeResponseParsers.parsePlaylistRenderers(root) }.getOrDefault(emptyList())
        val songs = if (isAuth) {
            emptyList()
        } else {
            cancellableRunCatching { InnerTubeResponseParsers.parseHomeFeedSongs(root) }.getOrDefault(emptyList())
        }
        HomeBrowseBundle(
            page = HomePage(
                shelves = shelves,
                chips = chips,
                continuationToken = continuationToken,
            ),
            mixes = mixes,
            songs = songs,
        )
    }

    /**
     * Fetches the default YouTube Music Home page: native shelves, mood/activity chips,
     * and continuation token for pagination. Reuses the existing shelf parser.
     * Uses the same authenticated/guest handling with automatic fallback to guest mode on auth failure.
     */
    suspend fun fetchHomePage(throwOnError: Boolean = false): HomePage =
        fetchHomeBundle(throwOnError = throwOnError).page

    /**
     * Fetches the next page of YouTube Music Home carousel shelves using [token].
     * Returns additional shelves and the next continuation token if available.
     * Preserves authenticated context with fallback to guest mode on auth failure.
     */
    suspend fun fetchHomeContinuation(token: String): HomePage = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext HomePage()
        val isAuth = ytAuth.connection.value.isConnected
        val root = try {
            browseContinuation(token, authenticated = isAuth)
        } catch (c: CancellationException) {
            throw c
        } catch (error: Throwable) {
            if (isAuth) browseContinuation(token, authenticated = false) else throw error
        }

        val shelves = cancellableRunCatching { InnerTubeResponseParsers.parseHomeContinuationShelves(root) }.getOrDefault(emptyList())
            .ifEmpty { cancellableRunCatching { InnerTubeResponseParsers.parseHomeShelves(root) }.getOrDefault(emptyList()) }
        val nextToken = cancellableRunCatching { InnerTubeResponseParsers.parseHomeContinuationToken(root) }.getOrNull()

        HomePage(
            shelves = shelves,
            chips = emptyList(),
            continuationToken = nextToken,
        )
    }

    /**
     * Fetches the YouTube Music Home page filtered by a mood/activity [chip].
     * Passes the dynamic chip params from YTM's response to the browse endpoint.
     * Uses the same authenticated/guest handling with automatic fallback to guest mode on auth failure.
     */
    suspend fun fetchHomeChip(chip: HomeChip): HomePage = withContext(Dispatchers.IO) {
        val browseId = chip.browseId?.takeIf { it.isNotBlank() } ?: YT_HOME_BROWSE_ID
        val params = chip.params?.takeIf { it.isNotBlank() }
        val isAuth = ytAuth.connection.value.isConnected

        val root = try {
            browseRoot(browseId, authenticated = isAuth, params = params)
        } catch (c: CancellationException) {
            throw c
        } catch (error: Throwable) {
            if (isAuth) browseRoot(browseId, authenticated = false, params = params) else throw error
        }

        val shelves = cancellableRunCatching { InnerTubeResponseParsers.parseHomeShelves(root) }.getOrDefault(emptyList())
        val continuationToken = cancellableRunCatching { InnerTubeResponseParsers.parseHomeContinuationToken(root) }.getOrNull()

        HomePage(
            shelves = shelves,
            chips = emptyList(),
            continuationToken = continuationToken,
        )
    }

    suspend fun fetchPlaylistPreview(playlistId: String): PlaylistPreview? = withContext(Dispatchers.IO) {
        val id = playlistId.removePrefix("VL").trim()
        if (id.isEmpty()) return@withContext null
        val root = browseRoot("VL$id", authenticated = ytAuth.connection.value.isConnected)
        if (root == null) null else parsePlaylistPreview(root)
    }

    /**
     * Returns the per-play `videostatsPlaybackUrl` tracking URL for [videoId]
     * from an AUTHENTICATED `player` response, or null when there is no
     * connected account or the response carries no tracking URL.
     *
     * This mirrors ytmusicapi's `get_song` + `add_history_item` pair: history
     * is registered by GET-ing this URL (see [submitHistoryPlayback]), never
     * by merely fetching the song, resolving its stream, or reading history.
     * The player call MUST be authenticated — per ytmusicapi issue #703 an
     * anonymous player response yields a tracking URL whose ping returns 204
     * yet never lands in history.
     */
    suspend fun fetchHistoryTrackingUrl(videoId: String, account: YtConnection): String? = withContext(Dispatchers.IO) {
        if (!account.isConnected || ytAuth.connection.value != account) return@withContext null
        val config = sessionConfig.getWebConfig()
        val root = sessionConfig.post(
            url = "$MUSIC_API/player?${config.query}",
            body = buildJsonObject {
                put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData, authenticated = true))
                put("videoId", videoId)
                put("playbackContext", buildJsonObject {
                    put("contentPlaybackContext", buildJsonObject {
                        // Same default signature timestamp used by ytmusicapi's get_song.
                        put("signatureTimestamp", System.currentTimeMillis() / 86_400_000L - 1L)
                    })
                })
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            },
            clientName = "WEB_REMIX",
            clientVersion = config.clientVersion,
            userAgent = WEB_USER_AGENT,
            authenticated = true,
            authenticatedAccount = account,
            visitorData = config.visitorData,
        )
        root.obj("playbackTracking")?.obj("videostatsPlaybackUrl")?.string("baseUrl")
    }

    /**
     * Registers one listen by GET-ing a [trackingBaseUrl] previously obtained
     * from [fetchHistoryTrackingUrl], mirroring ytmusicapi's
     * `add_history_item` (`ver=2`, `c=WEB_REMIX`, random 16-char `cpn`).
     *
     * @return the HTTP status code. 2xx means YouTube accepted the ping
     *   (204 in practice). Note the upstream caveat (ytmusicapi #703): 204
     *   can also be returned when nothing is recorded, which is why callers
     *   must only submit URLs from authenticated player responses.
     *
     * Privacy: the tracking URL and account cookies are authenticating
     * material — this function never logs them, only the resulting code.
     */
    suspend fun submitHistoryPlayback(trackingBaseUrl: String, cpn: String, account: YtConnection): Int =
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            if (!account.isConnected || ytAuth.connection.value != account) {
                throw kotlinx.coroutines.CancellationException("YouTube account changed")
            }
            val base = trackingBaseUrl.toHttpUrlOrNull()
                ?: throw IOException("Invalid history tracking URL")
            require(base.isHttps && (base.host == "youtube.com" || base.host.endsWith(".youtube.com"))) {
                "Unexpected history tracking host"
            }
            val url = base.newBuilder()
                .setQueryParameter("ver", "2")
                .setQueryParameter("c", "WEB_REMIX")
                .setQueryParameter("cpn", cpn)
                .build()
            val builder = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", WEB_USER_AGENT)
                .header("Origin", YOUTUBE_MUSIC_ORIGIN)
                .header("X-Origin", YOUTUBE_MUSIC_ORIGIN)
                .header("Referer", "$YOUTUBE_MUSIC_ORIGIN/")
            // Same account surface as every other authenticated call: the
            // ping is attributed to whoever owns these cookies.
            ytAuth.cookieHeaderValue(account)?.let { builder.header("Cookie", it) }
            ytAuth.authorizationHeaderValue(account = account)?.let { builder.header("Authorization", it) }
            val historyPageId = account.pageId.takeIf { it.isNotBlank() }
            if (historyPageId != null) {
                builder.header("X-Goog-PageId", historyPageId)
                builder.header("X-Goog-AuthUser", (account.authUserIndex ?: 0).toString())
            } else {
                account.authUserIndex?.let { builder.header("X-Goog-AuthUser", it.toString()) }
            }
            sessionConfig.currentVisitorData()?.let { builder.header("X-Goog-Visitor-Id", it) }
            val call = http.newCall(builder.build())
            call.timeout().timeout(HISTORY_PING_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        response.use {
                            if (continuation.isActive) continuation.resume(it.code)
                        }
                    }
                })
            }
        }

    /** Verify a new login without publishing it or inheriting the old channel's delegation. */
    internal suspend fun verifyLoginAccount(candidate: YtConnection): YtAccountInfo? = withContext(Dispatchers.IO) {
        if (ytAuth.sapisid(candidate) == null || candidate.cookies["LOGIN_INFO"].isNullOrBlank()) return@withContext null
        val config = sessionConfig.getWebConfig()
        val root = cancellableRunCatching {
            sessionConfig.post(
                url = "$MUSIC_API/account/account_menu?${config.query}",
                body = buildJsonObject {
                    put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                },
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
                authenticated = true,
                loginCandidate = candidate,
                maxAttempts = 1,
            )
        }.getOrNull() ?: return@withContext null

        val headers = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "activeAccountHeaderRenderer", headers)
        val header = headers.firstOrNull() ?: return@withContext null
        val accountName = header.obj("accountName")?.array("runs")?.firstOrNull()
            ?.asObject()?.string("text")?.trim().orEmpty()
        if (accountName.isBlank()) return@withContext null
        YtAccountInfo(
            accountName = accountName,
            channelHandle = header.obj("channelHandle")?.array("runs")?.firstOrNull()
                ?.asObject()?.string("text"),
            photoUrl = header.obj("accountPhoto")?.obj("thumbnails")?.array("thumbnails")
                ?.lastOrNull()?.asObject()?.string("url"),
        )
    }

    /**
     * Every channel/profile switchable inside the current session, active
     * entry first. Primary source is `GET /getAccountSwitcherEndpoint` — the
     * same endpoint music.youtube.com fires on the avatar → switch-account
     * button — whose `accountItem` entries carry the brand-channel delegation
     * token (`pageIdToken.pageId`, surfaced in the web client's
     * `signin?...&pageid=` switch request) and/or a multi-login
     * `authuser=N` index. `account_menu` (`accountItemRenderer` /
     * `onBehalfOfUser`) is kept as a fallback. Cookies stay identical across
     * channels, which is why cookie-only clients are stuck on the first one.
     */
    suspend fun fetchAvailableChannels(): List<YtChannelOption> = withContext(Dispatchers.IO) {
        if (!ytAuth.connection.value.isConnected) return@withContext emptyList()
        val config = sessionConfig.getWebConfig()
        val switcherRoot = cancellableRunCatching { fetchAccountSwitcherRoot(config) }.getOrNull()
        val switcherOptions = switcherRoot?.let(InnerTubeResponseParsers::parseAccountSwitcherChannels).orEmpty()
        if (switcherOptions.isNotEmpty()) return@withContext InnerTubeResponseParsers.markActiveChannel(switcherOptions, ytAuth.connection.value)

        val root = cancellableRunCatching {
            sessionConfig.post(
                url = "$MUSIC_API/account/account_menu?${config.query}",
                body = buildJsonObject {
                    put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData, authenticated = true))
                },
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
                authenticated = true,
            )
        }.getOrNull() ?: return@withContext emptyList()

        val options = mutableListOf<YtChannelOption>()
        // Active session channel — the baseline "default" choice.
        val activeHeaders = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "activeAccountHeaderRenderer", activeHeaders)
        activeHeaders.firstOrNull()?.let { header ->
            val name = header.obj("accountName")?.array("runs")?.firstOrNull()
                ?.asObject()?.string("text")?.trim().orEmpty()
            if (name.isNotBlank()) {
                options += YtChannelOption(
                    accountName = name,
                    channelHandle = header.obj("channelHandle")?.array("runs")?.firstOrNull()
                        ?.asObject()?.string("text"),
                    photoUrl = header.obj("accountPhoto")?.obj("thumbnails")?.array("thumbnails")
                        ?.lastOrNull()?.asObject()?.string("url"),
                    isActive = true,
                )
            }
        }

        val items = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "accountItemRenderer", items)
        for (item in items) {
            val name = item.obj("accountName")?.string("simpleText")?.trim()
                ?: item.obj("accountName")?.array("runs")?.firstOrNull()
                    ?.asObject()?.string("text")?.trim()
                ?: continue
            if (name.isBlank()) continue
            val (channelId, authUser) = InnerTubeResponseParsers.findChannelToken(item)
            val photo = item.obj("accountPhoto")?.obj("thumbnails")?.array("thumbnails")
                ?.lastOrNull()?.asObject()?.string("url")
                ?: InnerTubeResponseParsers.extractThumbnailsUrl(item)
            val handle = item.obj("channelHandle")?.array("runs")?.firstOrNull()
                ?.asObject()?.string("text")
            // Skip the row that merely repeats the active session entry.
            if (channelId == null && authUser == null &&
                options.any { it.accountName.equals(name, ignoreCase = true) }
            ) continue
            options += YtChannelOption(
                channelId = channelId,
                authUserIndex = authUser,
                accountName = name,
                channelHandle = handle,
                photoUrl = photo,
                isActive = false,
            )
        }
        InnerTubeResponseParsers.markActiveChannel(
            options.distinctBy { Triple(it.channelId, it.authUserIndex, it.accountName.lowercase()) },
            ytAuth.connection.value,
        )
    }

    /**
     * GETs music.youtube.com's own account-switcher endpoint (the one the
     * avatar → switch-account button fires), which answers as `)]}\'` +
     * `{"code":"SUCCESS","data":{...}}`. Returns the `data` subtree, or
     * throws on any failure (callers fall back to `account_menu`).
     */
    private suspend fun fetchAccountSwitcherRoot(config: WebConfig): JsonObject = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val account = ytAuth.connection.value
        if (!account.isConnected) throw IOException("YouTube Music not connected")
        val builder = Request.Builder()
            .url("$YOUTUBE_MUSIC_ORIGIN/getAccountSwitcherEndpoint")
            .get()
            .header("User-Agent", WEB_USER_AGENT)
            .header("Origin", YOUTUBE_MUSIC_ORIGIN)
            .header("Referer", "$YOUTUBE_MUSIC_ORIGIN/")
            .header("X-YouTube-Client-Name", CLIENT_IDS["WEB_REMIX"] ?: "WEB_REMIX")
            .header("X-YouTube-Client-Version", config.clientVersion)
        ytAuth.cookieHeaderValue(account)?.let { builder.header("Cookie", it) }
        ytAuth.authorizationHeaderValue(account = account)?.let { builder.header("Authorization", it) }
        // The web client always sends an explicit authuser here (0 for the
        // first login); brand rows under it carry `authuser=0&pageid=...`.
        builder.header("X-Goog-AuthUser", (account.authUserIndex ?: 0).toString())
        sessionConfig.currentVisitorData()?.let { builder.header("X-Goog-Visitor-Id", it) }
        val call = http.newCall(builder.build())
        call.timeout().timeout(ACCOUNT_SWITCHER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        val (status, text) = call.readInnerTubeResponseBody()
        if (status !in 200..299) throw InnerTubeHttpException(status)
        // Anti-hijack prefix (`)]}\'`): the JSON payload starts at the first `{`.
        val body = text.substringAfter('{', missingDelimiterValue = "")
        if (body.isEmpty()) throw IOException("Empty account switcher response")
        val parsed = try {
            json.parseToJsonElement("{$body").jsonObject
        } catch (error: Exception) {
            throw IOException("Invalid account switcher response", error)
        }
        if (parsed["code"]?.jsonPrimitive?.contentOrNull != "SUCCESS") {
            throw IOException("Account switcher rejected session")
        }
        parsed["data"]?.jsonObject ?: parsed
    }

    suspend fun createRemotePlaylist(title: String): String? = withContext(Dispatchers.IO) {
        if (!ytAuth.connection.value.isConnected) return@withContext null
        val cleanTitle = title.replace("<", "(").replace(">", ")").take(150)
            .ifBlank { "Neon Song Playlist" }
        val config = sessionConfig.getWebConfig()
        val root = cancellableRunCatching {
            sessionConfig.post(
                url = "$MUSIC_API/playlist/create?${config.query}",
                body = buildJsonObject {
                    put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData, authenticated = true))
                    put("title", cleanTitle)
                    put("privacyStatus", "PRIVATE")
                },
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
                authenticated = true,
            )
        }.onFailure {
            android.util.Log.w(PLAYLIST_LOG_TAG, "createRemotePlaylist failed for \"$cleanTitle\"", it)
        }.getOrNull() ?: return@withContext null
        root.string("playlistId")?.takeIf { it.isNotBlank() }
            ?: InnerTubeResponseParsers.findString(root, "playlistId")?.takeIf { it.isNotBlank() }
    }

    /** Renames an owned remote playlist via ACTION_SET_PLAYLIST_NAME. */
    suspend fun renameRemotePlaylist(playlistId: String, title: String): Boolean = withContext(Dispatchers.IO) {
        editRemotePlaylist(
            playlistId = playlistId,
            actions = listOf(buildJsonObject {
                put("action", "ACTION_SET_PLAYLIST_NAME")
                put("playlistName", title.take(150))
            }),
        )
    }

    /** Deletes a remote playlist owned by the connected account. */
    suspend fun deleteRemotePlaylist(playlistId: String): Boolean = withContext(Dispatchers.IO) {
        if (!ytAuth.connection.value.isConnected) return@withContext false
        val config = sessionConfig.getWebConfig()
        // HTTP success is authoritative for this endpoint; some responses omit
        // the "status" field entirely, so don't require it.
        cancellableRunCatching {
            sessionConfig.post(
                url = "$MUSIC_API/playlist/delete?${config.query}",
                body = buildJsonObject {
                    put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData, authenticated = true))
                    put("playlistId", playlistId)
                },
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
                authenticated = true,
            )
            true
        }.getOrDefault(false)
    }

    /** Appends videos (deduped server-side); batched at InnerTube's ~50 actions/request. */
    suspend fun addVideosToRemotePlaylist(playlistId: String, videoIds: List<String>): Boolean =
        withContext(Dispatchers.IO) {
            if (videoIds.isEmpty()) return@withContext true
            videoIds.chunked(WRITE_ACTIONS_PER_REQUEST).all { chunk ->
                editRemotePlaylist(
                    playlistId = playlistId,
                    actions = chunk.map { videoId ->
                        buildJsonObject {
                            put("action", "ACTION_ADD_VIDEO")
                            put("addedVideoId", videoId)
                            put("dedupeOption", "DEDUPE_OPTION_SKIP")
                        }
                    },
                )
            }
        }

    /** Removes entries by their per-entry setVideoId (from [fetchOwnedPlaylist]). */
    suspend fun removeVideosFromRemotePlaylist(
        playlistId: String,
        removals: List<Pair<String, String>>,
    ): Boolean = withContext(Dispatchers.IO) {
        if (removals.isEmpty()) return@withContext true
        removals.chunked(WRITE_ACTIONS_PER_REQUEST).all { chunk ->
            editRemotePlaylist(
                playlistId = playlistId,
                actions = chunk.map { (setVideoId, removedVideoId) ->
                    buildJsonObject {
                        put("action", "ACTION_REMOVE_VIDEO")
                        put("setVideoId", setVideoId)
                        put("removedVideoId", removedVideoId)
                    }
                },
            )
        }
    }

    /** Reads back an OWNED playlist with each item's setVideoId for diffs/removals. */
    suspend fun fetchOwnedPlaylist(
        playlistIdOrUrl: String,
        stopAfterVideoId: String? = null,
        throwOnError: Boolean = false,
    ): YtOwnedPlaylist? = withContext(Dispatchers.IO) {
        if (!ytAuth.connection.value.isConnected) return@withContext null
        val rawId = extractPlaylistId(playlistIdOrUrl)
        if (rawId.isBlank()) return@withContext null
        val browseId = when {
            rawId.startsWith("VL") || rawId.startsWith("RDCLAK") || rawId.startsWith("FE") || rawId.startsWith("MPRE") || rawId.startsWith("UC") -> rawId
            else -> "VL$rawId"
        }

        val rootResult = cancellableRunCatching { browseRoot(browseId, authenticated = true) }
        val fallbackResult = if (rootResult.isFailure && browseId != rawId) {
            cancellableRunCatching { browseRoot(rawId, authenticated = true) }
        } else null
        val root = rootResult.getOrNull()
            ?: fallbackResult?.getOrNull()
            ?: run {
                val error = fallbackResult?.exceptionOrNull() ?: rootResult.exceptionOrNull()
                android.util.Log.w(PLAYLIST_LOG_TAG, "fetchOwnedPlaylist failed for browseId=$browseId", error)
                if (throwOnError && error != null) throw error
                return@withContext null
            }

        val header = InnerTubeResponseParsers.playlistHeader(root)
        val title = InnerTubeResponseParsers.extractTitleFromHeader(header, root)
            ?: root.obj("header")?.obj("musicEditablePlaylistDetailHeaderRenderer")
                ?.obj("header")?.obj("musicResponsiveHeaderRenderer")?.obj("title")?.array("runs")
                ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?: root.obj("header")?.obj("musicDetailHeaderRenderer")?.obj("title")?.array("runs")
                ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?: root.obj("header")?.obj("musicResponsiveHeaderRenderer")?.obj("title")?.array("runs")
                ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?: "Playlist"

        val shelves = InnerTubeResponseParsers.playlistTrackContainers(root)
        val containers = if (shelves.isNotEmpty()) shelves else listOf(root)

        val items = mutableListOf<YtOwnedPlaylistItem>()
        val seenEntries = mutableSetOf<String>()
        fun absorb(element: JsonElement) {
            val renderers = mutableListOf<JsonObject>()
            InnerTubeResponseParsers.collectObjects(element, "musicResponsiveListItemRenderer", renderers)
            InnerTubeResponseParsers.collectObjects(element, "playlistVideoRenderer", renderers)
            for (renderer in renderers) {
                val videoId = renderer.obj("playlistItemData")?.string("videoId")
                    ?: (renderer["videoId"] as? JsonPrimitive)?.contentOrNull
                    ?: InnerTubeResponseParsers.findString(renderer, "videoId")
                    ?: continue
                val setVideoId = InnerTubeResponseParsers.extractSetVideoId(renderer)
                val entryKey = setVideoId ?: videoId
                if (videoId.isBlank() || !seenEntries.add(entryKey)) continue
                items += YtOwnedPlaylistItem(videoId, setVideoId)
            }
        }
        containers.forEach(::absorb)

        var token = containers.firstNotNullOfOrNull(InnerTubeResponseParsers::playlistTrackContinuationToken)
        val seenTokens = mutableSetOf<String>()
        var page = 0
        var truncated = false
        fun targetFound() = stopAfterVideoId != null && items.any {
            it.videoId == stopAfterVideoId && !it.setVideoId.isNullOrBlank()
        }
        while (!targetFound() && !token.isNullOrBlank() && page < MAX_CONTINUATION_PAGES) {
            val currentToken = token ?: break
            if (!seenTokens.add(currentToken)) {
                truncated = true
                break
            }
            val nextPageResult = cancellableRunCatching { browseContinuation(currentToken, authenticated = true) }
            val nextPage = nextPageResult.getOrNull()
            if (nextPage == null) {
                if (throwOnError) {
                    nextPageResult.exceptionOrNull()?.let { throw it }
                }
                truncated = true
                break
            }
            val pageContainers = InnerTubeResponseParsers.playlistTrackContainers(nextPage)
            val effectivePageContainers = if (pageContainers.isNotEmpty()) pageContainers else listOf(nextPage)
            effectivePageContainers.forEach(::absorb)
            token = effectivePageContainers.firstNotNullOfOrNull(InnerTubeResponseParsers::playlistTrackContinuationToken)
            page++
        }
        if (!targetFound() && !token.isNullOrBlank()) truncated = true

        YtOwnedPlaylist(id = rawId, title = title, items = items, isComplete = !truncated)
    }

    private suspend fun editRemotePlaylist(playlistId: String, actions: List<JsonElement>): Boolean =
        withContext(Dispatchers.IO) {
            if (!ytAuth.connection.value.isConnected) return@withContext false
            val cleanId = playlistId.removePrefix("VL")
            val config = sessionConfig.getWebConfig()
            cancellableRunCatching {
                val root = sessionConfig.post(
                    url = "$MUSIC_API/browse/edit_playlist?${config.query}",
                    body = buildJsonObject {
                        put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData, authenticated = true))
                        put("playlistId", cleanId)
                        put("actions", JsonArray(actions))
                    },
                    clientName = "WEB_REMIX",
                    clientVersion = config.clientVersion,
                    userAgent = WEB_USER_AGENT,
                    authenticated = true,
                )
                val status = root.string("status").orEmpty()
                status.isBlank() || status.contains("SUCCEEDED", ignoreCase = true) || root["actions"] != null
            }.getOrElse { false }
        }

    private suspend fun browseRoot(browseId: String, authenticated: Boolean, params: String? = null): JsonObject {
        val config = sessionConfig.getWebConfig()
        return sessionConfig.post(
            url = "$MUSIC_API/browse?${config.query}",
            body = buildJsonObject {
                put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData, authenticated = authenticated))
                put("browseId", browseId)
                if (!params.isNullOrBlank()) {
                    put("params", params)
                }
            },
            clientName = "WEB_REMIX",
            clientVersion = config.clientVersion,
            userAgent = WEB_USER_AGENT,
            authenticated = authenticated,
        )
    }

    private suspend fun browseContinuation(token: String, authenticated: Boolean): JsonObject {
        val config = sessionConfig.getWebConfig()
        return sessionConfig.post(
            url = "$MUSIC_API/browse?${config.query}",
            body = buildJsonObject {
                put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData, authenticated = authenticated))
                put("continuation", token)
            },
            clientName = "WEB_REMIX",
            clientVersion = config.clientVersion,
            userAgent = WEB_USER_AGENT,
            authenticated = authenticated,
        )
    }

    suspend fun searchSongs(
        query: String,
        limit: Int = 30,
        prefetchStreams: Boolean = false,
        throwOnError: Boolean = false,
    ): List<YouTubeMusicTrack> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val config = sessionConfig.getWebConfig()
        suspend fun runSearch(params: String?): List<YouTubeMusicTrack> {
            val body = buildJsonObject {
                put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                put("query", query.trim())
                if (params != null) put("params", params)
            }
            val root = sessionConfig.post(
                url = "$MUSIC_API/search?${config.query}",
                body = body,
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
                callTimeoutMs = SEARCH_REQUEST_TIMEOUT_MS,
            )
            return InnerTubeResponseParsers.parseSongRenderers(root)
        }
        val filteredResult = cancellableRunCatching { runSearch("EgWKAQIIAWoKEAkQBRAKEAMQBA==") }
        if (throwOnError && filteredResult.isFailure) throw filteredResult.exceptionOrNull()!!
        val filtered = filteredResult.getOrDefault(emptyList())
        // Unfiltered POST only when the filtered search came back empty (rare miss).
        val results = if (filtered.isEmpty()) {
            val fallbackResult = cancellableRunCatching { runSearch(null) }
            if (throwOnError && fallbackResult.isFailure) throw fallbackResult.exceptionOrNull()!!
            fallbackResult.getOrDefault(emptyList())
        } else {
            filtered
        }

        val finalResults = results
            .distinctBy { it.videoId }
            .filter { it.videoId.isNotBlank() }
            .take(limit)
        if (prefetchStreams) finalResults.take(2).forEach { prefetchStream(it.videoId) }
        finalResults
    }

    /**
     * Dedicated YouTube Music video search (music videos/official clips),
     * using the VIDEOS filter parameter (EgWKAQIQAWoKEAkQBRAKEAMQBA==).
     */
    suspend fun searchVideos(
        query: String,
        limit: Int = 10,
    ): List<YouTubeMusicTrack> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val config = sessionConfig.getWebConfig()
        suspend fun runYtmSearch(params: String?): List<YouTubeMusicTrack> {
            val body = buildJsonObject {
                put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                put("query", query.trim())
                if (params != null) put("params", params)
            }
            val root = sessionConfig.post(
                url = "$MUSIC_API/search?${config.query}",
                body = body,
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
                callTimeoutMs = SEARCH_REQUEST_TIMEOUT_MS,
            )
            return InnerTubeResponseParsers.parseSongRenderers(root)
        }
        suspend fun runWebVideoSearch(): List<YouTubeMusicTrack> {
            val webVisitorData = sessionConfig.ensureWebVisitorData()
            val body = buildJsonObject {
                put("context", sessionConfig.context("WEB", YOUTUBE_WEB_VERSION, webVisitorData))
                put("query", query.trim())
            }
            val root = sessionConfig.post(
                url = "$YOUTUBE_API/search?${config.query}",
                body = body,
                clientName = "WEB",
                clientVersion = YOUTUBE_WEB_VERSION,
                userAgent = WEB_USER_AGENT,
                origin = YOUTUBE_ORIGIN,
                referer = "$YOUTUBE_ORIGIN/",
                visitorData = webVisitorData,
                callTimeoutMs = SEARCH_REQUEST_TIMEOUT_MS,
            )
            val renderers = mutableListOf<JsonObject>()
            InnerTubeResponseParsers.collectObjects(root, "videoRenderer", renderers)
            return renderers.mapNotNull(InnerTubeResponseParsers::parseVideoRenderer)
        }
        val (webResults, ytmResults) = kotlinx.coroutines.coroutineScope {
            val webDeferred = async {
                cancellableRunCatching { runWebVideoSearch() }.getOrDefault(emptyList())
            }
            val ytmDeferred = async {
                val filtered = cancellableRunCatching {
                    runYtmSearch("EgWKAQIQAWoKEAkQBRAKEAMQBA==")
                }.getOrDefault(emptyList())
                if (filtered.isEmpty()) {
                    cancellableRunCatching { runYtmSearch(null) }.getOrDefault(emptyList())
                } else {
                    filtered
                }
            }
            webDeferred.await() to ytmDeferred.await()
        }
        // Prefer regular YouTube WEB results first: YTM WEB_REMIX sometimes re-titles
        // official MVs with a "Live At ..." album subtitle that triggers live rejection.
        (webResults + ytmResults)
            .distinctBy { it.videoId }
            .filter { it.videoId.isNotBlank() }
            .take(limit)
    }

    /**
     * Searches YouTube for Shorts / vertical short-form clips matching a song+artist query
     * so Spotify-style Canvas can use official moving vertical Shorts when Apple/Tidal miss.
     */
    suspend fun searchShorts(
        query: String,
        limit: Int = 15,
    ): List<YouTubeMusicTrack> = withContext(Dispatchers.IO) {
        if (query.isBlank() || !trafficGuard.shouldAllowLowPriorityWork()) return@withContext emptyList()
        val config = sessionConfig.getWebConfig()
        val webVisitorData = sessionConfig.ensureWebVisitorData()
        val body = buildJsonObject {
            put("context", sessionConfig.context("WEB", YOUTUBE_WEB_VERSION, webVisitorData))
            put("query", query.trim())
            // Filter: Short (< 4 minutes) on YouTube Search
            put("params", "EgIYAQ==")
        }
        val root = cancellableRunCatching {
            sessionConfig.post(
                url = "$YOUTUBE_API/search?${config.query}",
                body = body,
                clientName = "WEB",
                clientVersion = YOUTUBE_WEB_VERSION,
                userAgent = WEB_USER_AGENT,
                origin = YOUTUBE_ORIGIN,
                referer = "$YOUTUBE_ORIGIN/",
                visitorData = webVisitorData,
                callTimeoutMs = SEARCH_REQUEST_TIMEOUT_MS,
            )
        }.getOrNull() ?: return@withContext emptyList()

        val found = mutableListOf<YouTubeMusicTrack>()

        // Prefer videoRenderer first as it includes uploader channelId & VERIFIED_ARTIST ownerBadges
        val videoRenderers = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "videoRenderer", videoRenderers)
        found += videoRenderers.mapNotNull(InnerTubeResponseParsers::parseVideoRenderer)
            .filter { it.isShortForm || (it.durationSeconds != null && it.durationSeconds in 3..65) }

        val shortLockups = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "shortsLockupViewModel", shortLockups)
        found += shortLockups.mapNotNull(InnerTubeResponseParsers::parseShortsLockup)

        val reelRenderers = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "reelItemRenderer", reelRenderers)
        found += reelRenderers.mapNotNull(InnerTubeResponseParsers::parseReelItemRenderer)

        found.distinctBy { it.videoId }
            .filter { it.videoId.isNotBlank() }
            .take(limit)
    }

    /**
     * Queries YouTube Music `/next` to extract YouTube's official label-linked Music Video
     * counterpart (`playlistPanelVideoWrapperRenderer.counterpart` / `MUSIC_VIDEO_TYPE_OMV`)
     * for a given audio track videoId.
     */
    suspend fun fetchCounterpartMusicVideo(audioVideoId: String): CounterpartVideoInfo? = withContext(Dispatchers.IO) {
        if (audioVideoId.isBlank()) return@withContext null
        val config = sessionConfig.getWebConfig()
        val root = cancellableRunCatching {
            sessionConfig.post(
                url = "$MUSIC_API/next?${config.query}",
                body = buildJsonObject {
                    put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                    put("videoId", audioVideoId)
                },
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
                callTimeoutMs = CONFIG_REQUEST_TIMEOUT_MS,
            )
        }.getOrNull() ?: return@withContext null

        val wrappers = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "playlistPanelVideoWrapperRenderer", wrappers)
        for (wrapper in wrappers) {
            val primary = wrapper.obj("primaryRenderer")?.obj("playlistPanelVideoRenderer")
            val primaryId = primary?.string("videoId")
            val primaryType = primary?.let(InnerTubeResponseParsers::extractMusicVideoType)
            val counterparts = wrapper.array("counterpart")?.mapNotNull {
                it.asObject()?.obj("counterpartRenderer")?.obj("playlistPanelVideoRenderer")
            }.orEmpty()

            if (primaryId == audioVideoId || primary == null || counterparts.any { it.string("videoId") == audioVideoId }) {
                if (primary != null && primaryType == "MUSIC_VIDEO_TYPE_OMV" && !primaryId.isNullOrBlank()) {
                    val channelId = InnerTubeResponseParsers.extractArtistChannelId(primary)
                    return@withContext CounterpartVideoInfo(primaryId, isOfficialMusicVideo = true, artistChannelId = channelId)
                }
                for (cp in counterparts) {
                    val cpId = cp.string("videoId")?.takeIf { it.isNotBlank() } ?: continue
                    val cpType = InnerTubeResponseParsers.extractMusicVideoType(cp)
                    if (cpType == "MUSIC_VIDEO_TYPE_OMV" || cpId != audioVideoId) {
                        val channelId = InnerTubeResponseParsers.extractArtistChannelId(cp)
                        return@withContext CounterpartVideoInfo(
                            videoId = cpId,
                            isOfficialMusicVideo = cpType == "MUSIC_VIDEO_TYPE_OMV",
                            artistChannelId = channelId,
                        )
                    }
                }
            }
        }
        null
    }

    /** Anonymous YouTube Music radio for a seed video. This intentionally
     * stays cookie-free so related-song playlists work without an account. */
    suspend fun fetchRelatedSongs(
        videoId: String,
        limit: Int = 30,
        prefetchStreams: Boolean = false,
    ): List<YouTubeMusicTrack> = withContext(Dispatchers.IO) {
        if (videoId.isBlank() || limit <= 0) return@withContext emptyList()
        val config = sessionConfig.getWebConfig()
        val root = sessionConfig.post(
            url = "$MUSIC_API/next?${config.query}",
            body = buildJsonObject {
                put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                put("videoId", videoId)
                put("playlistId", "RDAMVM$videoId")
                put("params", "wAEB")
                put("isAudioOnly", true)
            },
            clientName = "WEB_REMIX",
            clientVersion = config.clientVersion,
            userAgent = WEB_USER_AGENT,
            callTimeoutMs = RELATED_REQUEST_TIMEOUT_MS,
        )
        val results = InnerTubeResponseParsers.parseSongRenderers(root)
            .filterNot { it.videoId == videoId }
            .take(limit)
        if (prefetchStreams) results.take(2).forEach { prefetchStream(it.videoId) }
        results
    }

    suspend fun searchArtists(query: String, limit: Int = 30, throwOnError: Boolean = false): List<YouTubeMusicEntity> =
        searchEntities(query, YouTubeMusicEntityKind.ARTIST, ARTIST_SEARCH_FILTER, limit, throwOnError)

    suspend fun searchAlbums(query: String, limit: Int = 30, throwOnError: Boolean = false): List<YouTubeMusicEntity> =
        searchEntities(query, YouTubeMusicEntityKind.ALBUM, ALBUM_SEARCH_FILTER, limit, throwOnError)

    /** Loads and parses full artist details including top songs, albums, singles, and similar artists. */
    suspend fun fetchArtistPage(
        browseId: String,
        artistNameFallback: String = "",
        includeFullTracklist: Boolean = true,
        onLoaded: (com.neonsong.app.data.model.ArtistPageData) -> Unit = {},
    ): com.neonsong.app.data.model.ArtistPageData? = withContext(Dispatchers.IO) {
        if (browseId.isBlank()) return@withContext null
        val hlGl = getEffectiveHlGl()
        val now = System.currentTimeMillis()
        val fullKey = "$browseId|${hlGl.first}_${hlGl.second}|full"
        val liteKey = "$browseId|${hlGl.first}_${hlGl.second}|lite"
        val cacheKey = if (includeFullTracklist) fullKey else liteKey
        val cachedHit = synchronized(artistPageCache) {
            artistPageCache[fullKey]?.takeIf { now - it.first < FEED_METADATA_CACHE_TTL_MS }?.second
                ?: if (!includeFullTracklist) {
                    artistPageCache[liteKey]?.takeIf { now - it.first < FEED_METADATA_CACHE_TTL_MS }?.second
                } else null
        }
        if (cachedHit != null) {
            onLoaded(cachedHit)
            return@withContext cachedHit
        }
        val deferred = inFlightArtistPages.computeIfAbsent(cacheKey) {
            lateinit var job: Deferred<com.neonsong.app.data.model.ArtistPageData?>
            job = streamResolver.apiScope.async(start = CoroutineStart.LAZY) {
                fetchArtistPageUncached(browseId, artistNameFallback, includeFullTracklist, onLoaded)?.also { page ->
                    synchronized(artistPageCache) {
                        artistPageCache[cacheKey] = System.currentTimeMillis() to page
                    }
                }
            }
            job.invokeOnCompletion { inFlightArtistPages.remove(cacheKey, job) }
            job
        }
        deferred.start()
        cancellableRunCatching { deferred.await() }.getOrNull()
    }

    private suspend fun fetchArtistPageUncached(
        browseId: String,
        artistNameFallback: String,
        includeFullTracklist: Boolean,
        onLoaded: (com.neonsong.app.data.model.ArtistPageData) -> Unit,
    ): com.neonsong.app.data.model.ArtistPageData? {
        val config = sessionConfig.getWebConfig()
        val root = cancellableRunCatching {
            sessionConfig.post(
                url = "$MUSIC_API/browse?${config.query}",
                body = buildJsonObject {
                    put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                    put("browseId", browseId)
                },
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
            )
        }.getOrNull() ?: return null

        val header = root.obj("header")?.obj("musicVisualHeaderRenderer")
            ?: root.obj("header")?.obj("musicImmersiveHeaderRenderer")
            ?: root.obj("header")?.obj("musicHeaderRenderer")

        val rawTitle = header?.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?.ifBlank { null }
            ?: header?.string("title")
            ?: artistNameFallback.ifBlank { "Artist" }
        val title = com.neonsong.app.util.ArtistHelper.primaryArtist(rawTitle).trim().ifBlank { rawTitle }

        val subscriberText = header?.obj("subscriptionButton")?.obj("subscribeButtonRenderer")?.obj("subscriberCountText")?.array("runs")
            ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?: header?.obj("subtitle")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?: header?.obj("straplineTextOne")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }

        val descRuns = header?.obj("description")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }

        val bannerThumbs = header?.obj("thumbnail")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.array("thumbnails")
            ?: header?.obj("thumbnail")?.array("thumbnails")
        val avatarThumbs = header?.obj("foregroundThumbnail")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.array("thumbnails")
            ?: bannerThumbs

        val artworkUrl = avatarThumbs?.lastOrNull()?.asObject()?.string("url")?.highResolutionArtwork()
            ?: header?.let(InnerTubeResponseParsers::extractThumbnailsUrl)
        val bannerUrl = bannerThumbs?.lastOrNull()?.asObject()?.string("url")?.highResolutionArtwork()
            ?: artworkUrl

        val shelves = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "musicShelfRenderer", shelves)
        InnerTubeResponseParsers.collectObjects(root, "musicCarouselShelfRenderer", shelves)

        var topSongs = emptyList<com.neonsong.app.playback.PlayableTrack>()
        val albums = mutableListOf<com.neonsong.app.data.model.ArtistAlbumItem>()
        val singles = mutableListOf<com.neonsong.app.data.model.ArtistAlbumItem>()
        val similarArtists = mutableListOf<com.neonsong.app.data.model.ArtistSummaryItem>()

        for (shelf in shelves) {
            val heading = shelf.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
                ?: shelf.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")?.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
                ?: ""

            when {
                heading.contains("song", ignoreCase = true) || heading.contains("track", ignoreCase = true) -> {
                    if (topSongs.isEmpty()) {
                        val parsed = InnerTubeResponseParsers.parseSongRenderers(shelf)
                        val previewTracks = parsed.map { track ->
                            com.neonsong.app.playback.PlayableTrack(
                                title = track.title,
                                artist = track.artist.takeUnless { it == "Unknown artist" } ?: title,
                                album = track.album,
                                artworkUrl = track.artworkUrl ?: artworkUrl,
                                videoId = track.videoId,
                                durationMs = track.durationSeconds?.takeIf { it > 0 }?.times(1_000L),
                            )
                        }

                        if (previewTracks.isNotEmpty()) {
                            onLoaded(com.neonsong.app.data.model.ArtistPageData(
                                name = title,
                                browseId = browseId,
                                artworkUrl = artworkUrl,
                                bannerUrl = bannerUrl,
                                topSongs = previewTracks,
                            ))
                        }

                        // YouTube Music artist overview only embeds 5 preview tracks in the initial shelf.
                        // Follow the shelf's "Show all" / "More" endpoint (e.g. VLOLAK... or FEmusic_artist_more_tracks) to get full top tracks.
                        val moreEndpoint = shelf.obj("bottomEndpoint")?.obj("browseEndpoint")
                            ?: shelf.obj("bottomText")?.array("runs")?.firstOrNull()?.asObject()?.obj("navigationEndpoint")?.obj("browseEndpoint")
                            ?: shelf.obj("title")?.array("runs")?.firstOrNull()?.asObject()?.obj("navigationEndpoint")?.obj("browseEndpoint")
                            ?: shelf.obj("header")?.obj("musicShelfHeaderRenderer")?.obj("title")?.array("runs")?.firstOrNull()?.asObject()?.obj("navigationEndpoint")?.obj("browseEndpoint")
                            ?: shelf.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")?.obj("moreContentButton")?.obj("buttonRenderer")?.obj("navigationEndpoint")?.obj("browseEndpoint")

                        val moreBrowseId = moreEndpoint?.string("browseId")
                        val moreParams = moreEndpoint?.string("params")

                        val fullTracks = if (includeFullTracklist && !moreBrowseId.isNullOrBlank()) {
                            cancellableRunCatching {
                                browseSongs(moreBrowseId, params = moreParams, limit = 100).map { track ->
                                    com.neonsong.app.playback.PlayableTrack(
                                        title = track.title,
                                        artist = track.artist.takeUnless { it == "Unknown artist" } ?: title,
                                        album = track.album,
                                        artworkUrl = track.artworkUrl ?: artworkUrl,
                                        videoId = track.videoId,
                                        durationMs = track.durationSeconds?.takeIf { it > 0 }?.times(1_000L),
                                    )
                                }
                            }.getOrNull()
                        } else null

                        topSongs = if (!fullTracks.isNullOrEmpty()) {
                            fullTracks
                        } else {
                            previewTracks
                        }
                    }
                }
                heading.contains("album", ignoreCase = true) -> {
                    albums.addAll(InnerTubeResponseParsers.parseAlbumTwoRowItems(shelf, defaultType = "Album"))
                }
                heading.contains("single", ignoreCase = true) || heading.contains("ep", ignoreCase = true) -> {
                    singles.addAll(InnerTubeResponseParsers.parseAlbumTwoRowItems(shelf, defaultType = "Single"))
                }
                heading.contains("similar", ignoreCase = true) || heading.contains("fans", ignoreCase = true) || heading.contains("like", ignoreCase = true) -> {
                    similarArtists.addAll(InnerTubeResponseParsers.parseArtistTwoRowItems(shelf))
                }
            }
        }

        // Fallback: If no top songs shelf was explicitly labelled, try parsing songs from whole root
        if (topSongs.isEmpty()) {
            val parsed = InnerTubeResponseParsers.parseSongRenderers(root)
            topSongs = parsed.map { track ->
                com.neonsong.app.playback.PlayableTrack(
                    title = track.title,
                    artist = track.artist.takeUnless { it == "Unknown artist" } ?: title,
                    album = track.album,
                    artworkUrl = track.artworkUrl ?: artworkUrl,
                    videoId = track.videoId,
                    durationMs = track.durationSeconds?.takeIf { it > 0 }?.times(1_000L),
                )
            }
        }

        // Catalog pages do not resolve audio. Playback resolves the selected
        // track and, at most, the next one.

        return com.neonsong.app.data.model.ArtistPageData(
            name = title,
            browseId = browseId,
            artworkUrl = artworkUrl,
            bannerUrl = bannerUrl,
            subscribers = subscriberText?.takeIf(String::isNotBlank),
            bio = descRuns?.takeIf(String::isNotBlank),
            topSongs = topSongs,
            albums = albums.distinctBy { it.browseId.ifBlank { it.title } },
            singles = singles.distinctBy { it.browseId.ifBlank { it.title } },
            similarArtists = similarArtists.distinctBy { it.browseId.ifBlank { it.name } },
        )
    }

    /** Loads and parses complete album details including ordered tracklist and metadata. */
    suspend fun fetchAlbumPage(
        browseId: String,
        albumTitleFallback: String = "",
        artistFallback: String = "",
        includeTracklist: Boolean = true,
    ): com.neonsong.app.data.model.AlbumPageData? = withContext(Dispatchers.IO) {
        if (browseId.isBlank()) return@withContext null
        val hlGl = getEffectiveHlGl()
        val now = System.currentTimeMillis()
        val fullKey = "$browseId|${hlGl.first}_${hlGl.second}|full"
        val liteKey = "$browseId|${hlGl.first}_${hlGl.second}|lite"
        val cacheKey = if (includeTracklist) fullKey else liteKey
        synchronized(albumPageCache) {
            albumPageCache[fullKey]?.takeIf { now - it.first < FEED_METADATA_CACHE_TTL_MS }?.second
                ?: if (!includeTracklist) {
                    albumPageCache[liteKey]?.takeIf { now - it.first < FEED_METADATA_CACHE_TTL_MS }?.second
                } else null
        }?.let { return@withContext it }
        val deferred = inFlightAlbumPages.computeIfAbsent(cacheKey) {
            lateinit var job: Deferred<com.neonsong.app.data.model.AlbumPageData?>
            job = streamResolver.apiScope.async(start = CoroutineStart.LAZY) {
                fetchAlbumPageUncached(browseId, albumTitleFallback, artistFallback, includeTracklist)?.also { page ->
                    synchronized(albumPageCache) {
                        albumPageCache[cacheKey] = System.currentTimeMillis() to page
                    }
                }
            }
            job.invokeOnCompletion { inFlightAlbumPages.remove(cacheKey, job) }
            job
        }
        deferred.start()
        cancellableRunCatching { deferred.await() }.getOrNull()
    }

    private suspend fun fetchAlbumPageUncached(
        browseId: String,
        albumTitleFallback: String,
        artistFallback: String,
        includeTracklist: Boolean,
    ): com.neonsong.app.data.model.AlbumPageData? {
        val normalizedBrowseId = if (browseId.startsWith("PL") || browseId.startsWith("OLAK")) "VL$browseId" else browseId
        val config = sessionConfig.getWebConfig()
        val root = cancellableRunCatching {
            sessionConfig.post(
                url = "$MUSIC_API/browse?${config.query}",
                body = buildJsonObject {
                    put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                    put("browseId", normalizedBrowseId)
                },
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
            )
        }.getOrNull() ?: return null

        val responsiveHeaders = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "musicResponsiveHeaderRenderer", responsiveHeaders)
        val header = root.obj("header")?.obj("musicDetailHeaderRenderer")
            ?: root.obj("header")?.obj("musicResponsiveHeaderRenderer")
            ?: root.obj("header")?.obj("musicEditablePlaylistDetailHeaderRenderer")?.obj("header")?.obj("musicResponsiveHeaderRenderer")
            ?: responsiveHeaders.firstOrNull()

        val title = header?.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?.ifBlank { null }
            ?: header?.string("title")
            ?: albumTitleFallback.ifBlank { "Album" }

        val subRuns = header?.obj("subtitle")?.array("runs")?.mapNotNull { it.asObject() }.orEmpty()
        val artistRun = subRuns.firstOrNull { it.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true }
        val artist = artistRun?.string("text") ?: header?.obj("straplineTextOne")?.array("runs")?.firstOrNull()?.asObject()?.string("text") ?: artistFallback.ifBlank { "Various Artists" }
        val artistBrowseId = artistRun?.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")

        val releaseYear = subRuns.mapNotNull { it.string("text") }.firstOrNull { it.trim().matches(InnerTubeResponseParsers.YEAR_REGEX) }

        val secondSubtitleRuns = header?.obj("secondSubtitle")?.array("runs")?.mapNotNull { it.asObject()?.string("text") }.orEmpty()
        val durationText = secondSubtitleRuns.firstOrNull { "min" in it.lowercase() || "hour" in it.lowercase() || "sec" in it.lowercase() }

        val descRuns = header?.obj("description")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }

        val thumbs = header?.obj("thumbnail")?.obj("croppedSquareThumbnailRenderer")?.array("thumbnails")
            ?: header?.obj("thumbnail")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.array("thumbnails")
            ?: header?.obj("thumbnail")?.array("thumbnails")
        val artworkUrl = thumbs?.lastOrNull()?.asObject()?.string("url")?.highResolutionArtwork()

        val songPages = if (includeTracklist) collectBrowseSongPages(root, limit = 100) else BrowseSongPages(emptyList(), isComplete = false)
        val tracks = songPages.tracks.map { track ->
            val cleanArtist = track.artist.trim()
            val resolvedArtist = if (com.neonsong.app.util.ArtistHelper.isPlayCountOrStat(cleanArtist) ||
                cleanArtist.isBlank() ||
                cleanArtist.equals("Unknown artist", ignoreCase = true)
            ) {
                artist
            } else {
                cleanArtist
            }
            com.neonsong.app.playback.PlayableTrack(
                title = track.title,
                artist = resolvedArtist,
                album = title,
                artworkUrl = track.artworkUrl ?: artworkUrl,
                videoId = track.videoId,
                durationMs = track.durationSeconds?.takeIf { it > 0 }?.times(1_000L),
            )
        }

        // Catalog pages do not resolve audio. Playback resolves the selected
        // track and, at most, the next one.

        val otherAlbums = mutableListOf<com.neonsong.app.data.model.ArtistAlbumItem>()
        val shelves = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "musicCarouselShelfRenderer", shelves)
        for (shelf in shelves) {
            val heading = shelf.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")?.obj("title")?.array("runs")
                ?.joinToString("") { it.asObject()?.string("text").orEmpty() } ?: ""
            if (heading.contains("album", ignoreCase = true) || heading.contains("more by", ignoreCase = true)) {
                otherAlbums.addAll(InnerTubeResponseParsers.parseAlbumTwoRowItems(shelf, defaultType = "Album"))
            }
        }

        return com.neonsong.app.data.model.AlbumPageData(
            title = title,
            artist = artist,
            artistBrowseId = artistBrowseId,
            browseId = browseId,
            artworkUrl = artworkUrl,
            releaseYear = releaseYear,
            trackCountText = if (songPages.isComplete) "${tracks.size} songs" else null,
            durationText = durationText,
            description = descRuns?.takeIf(String::isNotBlank),
            tracks = tracks,
            otherAlbums = otherAlbums.distinctBy { it.browseId.ifBlank { it.title } },
        )
    }

    /** Loads playable songs for an artist or album without opening YouTube. */
    suspend fun browseSongs(browseId: String, params: String? = null, limit: Int? = null): List<YouTubeMusicTrack> = withContext(Dispatchers.IO) {
        require(browseId.isNotBlank()) { "Missing YouTube Music browse id" }
        val config = sessionConfig.getWebConfig()
        val root = sessionConfig.post(
            url = "$MUSIC_API/browse?${config.query}",
            body = buildJsonObject {
                put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                put("browseId", browseId)
                if (!params.isNullOrBlank()) {
                    put("params", params)
                }
            },
            clientName = "WEB_REMIX",
            clientVersion = config.clientVersion,
            userAgent = WEB_USER_AGENT,
        )
        val result = collectBrowseSongPages(root, limit).tracks
        result
    }

    private data class BrowseSongPages(val tracks: List<YouTubeMusicTrack>, val isComplete: Boolean)

    private suspend fun collectBrowseSongPages(root: JsonElement, limit: Int?): BrowseSongPages {
        val shelves = mutableListOf<JsonObject>()
        InnerTubeResponseParsers.collectObjects(root, "musicPlaylistShelfRenderer", shelves)
        if (shelves.isEmpty()) InnerTubeResponseParsers.collectObjects(root, "musicShelfRenderer", shelves)
        val primaryShelf = shelves.firstOrNull { shelf ->
            val heading = shelf.obj("title")?.array("runs")
                ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            heading.equals("Songs", ignoreCase = true) || heading.equals("Tracks", ignoreCase = true)
        } ?: shelves.firstOrNull()

        val songs = mutableListOf<YouTubeMusicTrack>()
        songs.addAll(InnerTubeResponseParsers.parseSongRenderers(primaryShelf ?: root))
        if (primaryShelf == null) return BrowseSongPages(songs.take(limit ?: songs.size), isComplete = false)

        var token = InnerTubeResponseParsers.playlistTrackContinuationToken(primaryShelf)
        val seenTokens = mutableSetOf<String>()
        val knownVideoIds = songs.mapTo(mutableSetOf()) { it.videoId }
        var page = 0
        val maxPages = if (limit != null) minOf(8, (limit / 20) + 1) else 6
        while (!token.isNullOrBlank() && page < maxPages && (limit == null || songs.size < limit)) {
            val currentToken = token ?: break
            if (!seenTokens.add(currentToken)) break
            val nextPage = cancellableRunCatching {
                browseContinuation(currentToken, authenticated = false)
            }.getOrNull() ?: break
            val containers = InnerTubeResponseParsers.playlistTrackContainers(nextPage)
            if (containers.isEmpty()) break
            val pageSongs = containers.flatMap(InnerTubeResponseParsers::parseSongRenderers)
            songs.addAll(pageSongs.filter { knownVideoIds.add(it.videoId) })
            token = containers.firstNotNullOfOrNull(InnerTubeResponseParsers::playlistTrackContinuationToken)
            page++
        }

        val result = if (limit != null) songs.take(limit) else songs
        return BrowseSongPages(result, token.isNullOrBlank() && result.size == songs.size)
    }

    private suspend fun searchEntities(
        query: String,
        kind: YouTubeMusicEntityKind,
        filter: String,
        limit: Int,
        throwOnError: Boolean = false,
    ): List<YouTubeMusicEntity> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val hlGl = getEffectiveHlGl()
        val cacheKey = "${kind.name}|${trimmed.lowercase()}|${hlGl.first}_${hlGl.second}"
        val now = System.currentTimeMillis()
        if (!throwOnError) {
            synchronized(entitySearchCache) {
                entitySearchCache[cacheKey]?.takeIf {
                    now - it.cachedAtMs < FEED_METADATA_CACHE_TTL_MS &&
                        (it.requestedLimit >= limit || it.items.size < it.requestedLimit)
                }?.items?.take(limit)
            }?.let { return@withContext it }
        }
        val flightKey = "$cacheKey|$limit|$throwOnError"
        val deferred = inFlightEntitySearches.computeIfAbsent(flightKey) {
            lateinit var job: Deferred<List<YouTubeMusicEntity>>
            job = streamResolver.apiScope.async(start = CoroutineStart.LAZY) {
                val config = sessionConfig.getWebConfig()
                val root = sessionConfig.post(
                    url = "$MUSIC_API/search?${config.query}",
                    body = buildJsonObject {
                        put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                        put("query", trimmed)
                        put("params", filter)
                    },
                    clientName = "WEB_REMIX",
                    clientVersion = config.clientVersion,
                    userAgent = WEB_USER_AGENT,
                )
                val parsed = InnerTubeResponseParsers.parseEntityRenderers(root, kind)
                synchronized(entitySearchCache) {
                    entitySearchCache[cacheKey] = CachedEntitySearch(
                        cachedAtMs = System.currentTimeMillis(),
                        requestedLimit = limit,
                        items = parsed,
                    )
                }
                parsed.take(limit)
            }
            job.invokeOnCompletion { inFlightEntitySearches.remove(flightKey, job) }
            job
        }
        deferred.start()
        val result = cancellableRunCatching { deferred.await() }
        if (throwOnError) result.getOrThrow() else result.getOrDefault(emptyList())
    }

    suspend fun searchPlaylists(
        query: String,
        limit: Int = 30,
        throwOnError: Boolean = false,
    ): List<YouTubePlaylistSummary> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val config = sessionConfig.getWebConfig()
        val rootResult = cancellableRunCatching {
            sessionConfig.post(
                url = "$MUSIC_API/search?${config.query}",
                body = buildJsonObject {
                    put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                    put("query", query.trim())
                    put("params", "Eg-KAQwIABAAGAAgACgB")
                },
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
            )
        }
        val root = if (throwOnError) rootResult.getOrThrow() else rootResult.getOrNull() ?: return@withContext emptyList()
        InnerTubeResponseParsers.parsePlaylistRenderers(root).take(limit)
    }

    /** Fetches rich metadata (title, artist, album, artwork) for a single YouTube video ID */
    suspend fun fetchSongDetails(videoId: String): YouTubeMusicTrack? = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext null

        // 1. Try InnerTube /player or /next (returns exact artist, title, album, artwork from YouTube Music)
        try {
            val config = sessionConfig.getWebConfig()
            val root = sessionConfig.post(
                url = "$MUSIC_API/player?${config.query}",
                body = buildJsonObject {
                    put("context", sessionConfig.context("WEB_REMIX", config.clientVersion, config.visitorData))
                    put("videoId", videoId)
                },
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
            )
            val videoDetails = root.obj("videoDetails")
            var title = videoDetails?.string("title")
            var artist = videoDetails?.string("author")
            val durationSec = videoDetails?.string("lengthSeconds")?.toIntOrNull()
            val thumbs = videoDetails?.obj("thumbnail")?.array("thumbnails")
            val artworkUrl = thumbs?.lastOrNull()?.let { (it as? JsonObject)?.string("url") }

            if (!title.isNullOrBlank() && !artist.isNullOrBlank()) {
                if (artist.endsWith(" - Topic")) {
                    artist = artist.removeSuffix(" - Topic").trim()
                }
                if (title.contains(" - ")) {
                    val parts = title.split(" - ", limit = 2)
                    if (artist.isBlank() || artist == "YouTube Music" || artist.equals(parts[0].trim(), ignoreCase = true)) {
                        artist = parts[0].trim()
                        title = parts[1].trim()
                    }
                }
                return@withContext YouTubeMusicTrack(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    artworkUrl = artworkUrl ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                    durationSeconds = durationSec,
                )
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Exception) {}

        // 2. Fallback: YouTube oEmbed
        try {
            val oembedUrl = "https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$videoId&format=json"
            val request = Request.Builder()
                .url(oembedUrl)
                .header("User-Agent", WEB_USER_AGENT)
                .build()
            val call = http.newCall(request).apply {
                timeout().timeout(OEMBED_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }
            val (status, jsonStr) = call.readInnerTubeResponseBody()
            if (status in 200..299 && jsonStr.isNotBlank()) {
                val obj = json.parseToJsonElement(jsonStr).jsonObject
                val rawTitle = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val author = obj["author_name"]?.jsonPrimitive?.contentOrNull.orEmpty().removeSuffix(" - Topic").trim()
                val thumbnail = obj["thumbnail_url"]?.jsonPrimitive?.contentOrNull ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

                var finalTitle = rawTitle
                var finalArtist = author.ifBlank { "YouTube Music" }
                if (rawTitle.contains(" - ")) {
                    val split = rawTitle.split(" - ", limit = 2)
                    finalArtist = split[0].trim()
                    finalTitle = split[1].trim()
                }

                if (finalTitle.isNotBlank()) {
                    return@withContext YouTubeMusicTrack(
                        videoId = videoId,
                        title = finalTitle,
                        artist = finalArtist,
                        artworkUrl = thumbnail,
                    )
                }
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Exception) {}

        null
    }

    suspend fun findBestMatch(
        title: String,
        artist: String,
        prefetchStreams: Boolean = false,
        excludedVideoId: String? = null,
        excludedVideoIds: Set<String> = emptySet(),
    ): YouTubeMusicTrack {
        val cleanArtist = artist.takeUnless { it.equals("Unknown artist", ignoreCase = true) }.orEmpty()
        val cacheKey = "${InnerTubeResponseParsers.normalize(cleanArtist)}|${InnerTubeResponseParsers.normalize(title)}"
        matchCache[cacheKey]?.takeIf { it.videoId != excludedVideoId && it.videoId !in excludedVideoIds }?.let { return it }
        val results = searchSongs(
            query = listOf(title, cleanArtist).filter { it.isNotBlank() }.joinToString(" "),
            limit = 30,
            prefetchStreams = prefetchStreams,
        )
        val validCandidates = results.filter {
            it.videoId.isNotBlank() && it.videoId != excludedVideoId && it.videoId !in excludedVideoIds
        }
        val best = validCandidates.asSequence()
            .filter { candidate ->
                // Hybrid gate: 4.2.3's recall numbers (title >= 60, artist >= 35
                // with its contains clauses) minus its title-blind second chance
                // and minus 4.2.4's loosening (>= 30 + fuzzy subset matcher),
                // which substituted wrong tracks. Strict misses throw below.
                maxOf(
                    InnerTubeResponseParsers.similarity(candidate.title, title),
                    InnerTubeResponseParsers.similarity(InnerTubeResponseParsers.baseTitle(candidate.title), InnerTubeResponseParsers.baseTitle(title)),
                ) >= 60 &&
                    (cleanArtist.isBlank() ||
                        InnerTubeResponseParsers.similarity(candidate.artist, cleanArtist) >= 35 ||
                        InnerTubeResponseParsers.normalize(candidate.artist).contains(InnerTubeResponseParsers.normalize(cleanArtist)) ||
                        InnerTubeResponseParsers.normalize(candidate.title).contains(InnerTubeResponseParsers.normalize(cleanArtist)))
            }
            .maxByOrNull { candidate -> InnerTubeResponseParsers.matchScore(candidate, title, cleanArtist) }
            ?: throw IOException("No reliable YouTube Music match found for $title by $artist")
        return best.also {
            if (matchCache.size > MAX_MATCH_CACHE_ENTRIES) matchCache.clear()
            matchCache[cacheKey] = it
        }
    }

    suspend fun findBestMatchOrNull(
        title: String,
        artist: String,
        prefetchStreams: Boolean = false,
    ): YouTubeMusicTrack? = try {
        findBestMatch(title, artist, prefetchStreams)
    } catch (cancellation: kotlinx.coroutines.CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }

    /**
     * SimpMusic / Metrolist / ArchiveTune style broad search for downloads.
     * Same scoring as playback but across multiple query variants
     * (title+artist, title-only, base/cleaned title) so a track that plays
     * still resolves for download even when the first strict query misses.
     * Never throws (except cancellation) — returns ranked candidates,
     * best first, possibly empty.
     */
    suspend fun findDownloadCandidates(
        title: String,
        artist: String,
        excludedVideoIds: Set<String> = emptySet(),
        limit: Int = 6,
    ): List<YouTubeMusicTrack> = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext emptyList()
        val cleanArtist = artist.takeUnless {
            it.isBlank() || it.equals("Unknown artist", ignoreCase = true)
        }.orEmpty()
        val cleanTitle = InnerTubeResponseParsers.baseTitle(title).trim().ifBlank { title.trim() }
        val queries = linkedSetOf(
            listOf(title.trim(), cleanArtist).filter { it.isNotBlank() }.joinToString(" "),
            title.trim(),
            listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" "),
            cleanTitle,
        ).filter { it.isNotBlank() }.take(4)
        val merged = linkedMapOf<String, YouTubeMusicTrack>()
        for (query in queries) {
            try {
                val results = searchSongs(query = query, limit = 15, prefetchStreams = false)
                for (track in results) {
                    if (track.videoId.isBlank() || track.videoId in excludedVideoIds) continue
                    merged.putIfAbsent(track.videoId, track)
                }
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (_: Exception) {
            }
            // Enough to try: downloads resolve candidates serially, so a
            // huge list only burns the per-track budget. Ten ranked
            // candidates across the query variants is plenty.
            if (merged.size >= 10) break
        }
        if (merged.isEmpty()) return@withContext emptyList()
        val ranked = merged.values.sortedByDescending { InnerTubeResponseParsers.matchScore(it, title, cleanArtist) }
        val plausible = ranked.filter { candidate ->
            TextMatch.isSafeTitleMatch(candidate.title, title, cleanArtist)
        }
        plausible.take(limit.coerceIn(1, 10))
    }

    suspend fun isPlayable(title: String, artist: String): Boolean =
        findBestMatchOrNull(title, artist) != null

    private data class CachedNewReleases(
        val cacheKey: String,
        val cachedAtMs: Long,
        val items: List<YouTubePlaylistSummary>,
    )

    private data class CachedCharts(
        val cacheKey: String,
        val cachedAtMs: Long,
        val tracks: List<YouTubeMusicTrack>,
    )

    private data class CachedEntitySearch(
        val cachedAtMs: Long,
        val requestedLimit: Int,
        val items: List<YouTubeMusicEntity>,
    )

    private data class CachedHomeRoot(
        val accountKey: String,
        val hlGl: Pair<String, String>,
        val cachedAtMs: Long,
        val root: JsonObject,
    )

    private data class CachedTasteSignals(
        val accountKey: String,
        val recentLimit: Int,
        val likedLimit: Int,
        val feedLimit: Int,
        val cachedAtMs: Long,
        val signals: YtMusicTasteSignals,
    )

    /** Visible to the history-sync manager so it can tell auth failures
     *  (drop, never retry) apart from transient ones (bounded retry). */
    internal class InnerTubeHttpException(val responseCode: Int) :
        IOException("InnerTube HTTP $responseCode")

    private companion object {
        const val OEMBED_TIMEOUT_MS = 5_000L
        const val CONFIG_REQUEST_TIMEOUT_MS = InnerTubeConfig.CONFIG_REQUEST_TIMEOUT_MS
        val CLIENT_IDS = InnerTubeConfig.CLIENT_IDS
        const val YOUTUBE_MUSIC_ORIGIN = InnerTubeConfig.YOUTUBE_MUSIC_ORIGIN
        const val MUSIC_API = InnerTubeConfig.MUSIC_API
        const val YOUTUBE_API = InnerTubeConfig.YOUTUBE_API
        const val LIBRARY_PLAYLISTS_BROWSE_ID = "FEmusic_liked_playlists"
        const val YT_HISTORY_BROWSE_ID = "FEmusic_history"
        const val YT_LIKED_BROWSE_ID = "VLLM"
        const val YT_HOME_BROWSE_ID = "FEmusic_home"
        const val YT_NEW_RELEASES_BROWSE_ID = "FEmusic_new_releases"
        const val YT_CHARTS_BROWSE_ID = "FEmusic_charts"
        const val MAX_CONTINUATION_PAGES = 600
        const val WRITE_ACTIONS_PER_REQUEST = 50
        const val RELATED_REQUEST_TIMEOUT_MS = 8_000L
        const val SEARCH_REQUEST_TIMEOUT_MS = 10_000L
        const val ACCOUNT_SWITCHER_TIMEOUT_MS = 15_000L
        const val HISTORY_PING_TIMEOUT_MS = 15_000L
        const val HOME_ROOT_CACHE_TTL_MS = 15 * 60_000L
        const val TASTE_SIGNALS_CACHE_TTL_MS = 15 * 60_000L
        const val FEED_METADATA_CACHE_TTL_MS = 15 * 60_000L
        const val MAX_MATCH_CACHE_ENTRIES = 1024
        const val ANONYMOUS_AUTH_SCOPE = InnerTubeConfig.ANONYMOUS_AUTH_SCOPE
        const val PLAYLIST_LOG_TAG = InnerTubeConfig.PLAYLIST_LOG_TAG
        const val WEB_USER_AGENT = InnerTubeConfig.WEB_USER_AGENT
        const val YOUTUBE_WEB_VERSION = InnerTubeConfig.YOUTUBE_WEB_VERSION
        const val ARTIST_SEARCH_FILTER = "EgWKAQIgAWoKEAkQBRAKEAMQBA=="
        const val ALBUM_SEARCH_FILTER = "EgWKAQIYAWoKEAkQBRAKEAMQBA=="
    }
}
