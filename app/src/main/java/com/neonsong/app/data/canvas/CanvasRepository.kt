package com.neonsong.app.data.canvas

import com.neonsong.app.data.artwork.ProviderHealth
import com.neonsong.app.data.artwork.preferredProviderHit
import android.util.Log
import com.neonsong.app.data.music.YOUTUBE_WEB_USER_AGENT
import com.neonsong.app.data.music.resolveYouTubeStreamHeaders
import com.neonsong.app.data.network.NetworkMonitor
import com.neonsong.app.data.video.SyncedVideoRepository
import com.neonsong.app.data.video.VideoTitleMatcher
import com.neonsong.app.playback.PlayableTrack
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Finds the looping video that belongs behind a track's or a release's cover
 * art (Apple motion artwork, Tidal video cover, Community Canvas manifest,
 * or a lightweight YouTube MV loop fallback when Spotify Canvas is enabled).
 */
@Singleton
class CanvasRepository @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val networkMonitor: NetworkMonitor,
    private val syncedVideoRepository: SyncedVideoRepository,
    private val access: com.neonsong.app.data.local.ProviderAccess,
    private val trafficGuard: com.neonsong.app.data.music.InnerTubeTrafficGuard,
) {
    constructor(
        okHttpClient: OkHttpClient,
        networkMonitor: NetworkMonitor,
        syncedVideoRepository: SyncedVideoRepository,
    ) : this(
        okHttpClient = okHttpClient,
        networkMonitor = networkMonitor,
        syncedVideoRepository = syncedVideoRepository,
        access = com.neonsong.app.data.local.ProviderAccess(),
        trafficGuard = com.neonsong.app.data.music.InnerTubeTrafficGuard.createForTest(),
    )

    private val health = ProviderHealth()
    private suspend fun queryProvider(
        name: String, search: (OkHttpClient) -> CanvasArtwork?,
    ): CanvasArtwork? = kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
        val active = java.util.concurrent.atomic.AtomicReference<okhttp3.Call?>()
        continuation.invokeOnCancellation { active.get()?.cancel() }
        val client = okHttpClient.newBuilder()
            .callTimeout(2_500L, java.util.concurrent.TimeUnit.MILLISECONDS)
            .addInterceptor { chain ->
                val call = chain.call()
                active.set(call)
                if (!continuation.isActive) call.cancel()
                try {
                    chain.proceed(chain.request()).also {
                        if (it.code == 429 || it.code >= 500) health.failed(name)
                    }
                } catch (e: java.io.IOException) {
                    if (!call.isCanceled()) health.failed(name)
                    throw e
                }
            }.build()
        Dispatchers.IO.dispatch(continuation.context) {
            if (continuation.isActive) continuation.resumeWith(runCatching { search(client) })
        }
    }

    private class Entry(
        val artwork: CanvasArtwork?,
        val withAlbum: Boolean,
        val timestampMs: Long = System.currentTimeMillis(),
    )

    private val cache = object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean =
            size > CACHE_SIZE
    }

    private val keyLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun canvasFor(
        track: PlayableTrack,
        cellularAllowed: Boolean = true,
        preferSpotify: Boolean = false,
    ): CanvasArtwork? {
        val rawTitle = track.title.cleaned()
        val rawArtist = track.artist.cleaned()
        if (rawTitle.isBlank() || rawArtist.isBlank()) return null

        // If YouTube title has "Artist - Song Title", strip the artist prefix
        val title = stripLeadingArtistPrefix(rawTitle, rawArtist)
        val album = track.album?.cleaned()?.takeIf { it.isNotBlank() }
        val id = track.videoId?.takeIf { it.isNotBlank() } ?: "$rawArtist-$title"

        return canvasFor(
            title = title,
            artist = rawArtist,
            album = album,
            trackId = id,
            cellularAllowed = cellularAllowed,
            preferSpotify = preferSpotify,
        )
    }

    suspend fun canvasFor(
        title: String,
        artist: String,
        album: String?,
        trackId: String? = null,
        cellularAllowed: Boolean = true,
        preferSpotify: Boolean = false,
    ): CanvasArtwork? {
        val cleanTitle = stripLeadingArtistPrefix(title.cleaned(), artist.cleaned())
        val cleanArtist = artist.cleaned()
        if (cleanTitle.isBlank() || cleanArtist.isBlank()) return null

        val id = trackId ?: "$cleanArtist-$cleanTitle"
        val styleTag = if (preferSpotify) "spotify" else "apple"
        val key = "song|$styleTag|$id"

        val now = System.currentTimeMillis()
        val cachedAnswer = synchronized(cache) { cache[key] }
        if (cachedAnswer != null && cachedAnswer.reusable(album != null, now)) {
            return cachedAnswer.artwork
        }

        if (!cellularAllowed && networkMonitor.isOnCellular()) {
            Log.d(TAG, "Skipping online canvas fetch on cellular connection (cellularAllowed=false)")
            return cachedAnswer?.artwork
        }

        return resolve(key, album != null) {
            raceSources(
                cleanTitle = cleanTitle,
                cleanArtist = cleanArtist,
                album = album,
                preferSpotify = preferSpotify,
                appleBlock = { queryProvider("Apple") { AppleMusicCanvas.search(it, cleanTitle, cleanArtist, album) } },
                tidalBlock = {
                    val token = access.current().tidal
                    if (token.isBlank()) null else queryProvider("Tidal") { TidalCanvas.search(it, cleanTitle, cleanArtist, album, token) }
                },
                communityBlock = { queryProvider("Community") { CommunityCanvas.search(it, cleanTitle, cleanArtist, album) } },
                mvFallbackBlock = if (preferSpotify && trafficGuard.shouldAllowLowPriorityWork()) {
                    { mvCanvasFallback(cleanTitle, cleanArtist, album, trackId) }
                } else {
                    null
                },
            )
        }
    }

    fun cached(track: PlayableTrack, preferSpotify: Boolean = false): CanvasArtwork? {
        val cleanTitle = stripLeadingArtistPrefix(track.title.cleaned(), track.artist.cleaned())
        val id = track.videoId?.takeIf { it.isNotBlank() } ?: "${track.artist.cleaned()}-$cleanTitle"
        val styleTag = if (preferSpotify) "spotify" else "apple"
        val key = "song|$styleTag|$id"
        return synchronized(cache) { cache[key]?.artwork }
    }

    suspend fun canvasForAlbum(
        album: String,
        artist: String,
        cellularAllowed: Boolean = true,
    ): CanvasArtwork? {
        val name = album.cleaned()
        val credit = artist.cleaned()
        if (name.isBlank() || credit.isBlank()) return null

        val key = "album|$name|$credit"
        val now = System.currentTimeMillis()
        val cachedAnswer = synchronized(cache) { cache[key] }
        if (cachedAnswer != null && cachedAnswer.reusable(withAlbum = true, now = now)) {
            return cachedAnswer.artwork
        }

        if (!cellularAllowed && networkMonitor.isOnCellular()) {
            return null
        }

        return resolve(key, withAlbum = true) {
            raceSources(
                cleanTitle = name,
                cleanArtist = credit,
                album = name,
                preferSpotify = false,
                appleBlock = { queryProvider("Apple") { AppleMusicCanvas.searchAlbum(it, name, credit) } },
                tidalBlock = {
                    val token = access.current().tidal
                    if (token.isBlank()) null else queryProvider("Tidal") { TidalCanvas.searchAlbum(it, name, credit, token) }
                },
                communityBlock = { queryProvider("Community") { CommunityCanvas.search(it, name, credit, name) } },
            )
        }
    }

    private suspend fun raceSources(
        cleanTitle: String,
        cleanArtist: String,
        album: String?,
        preferSpotify: Boolean,
        appleBlock: suspend () -> CanvasArtwork?,
        tidalBlock: suspend () -> CanvasArtwork?,
        communityBlock: suspend () -> CanvasArtwork?,
        mvFallbackBlock: (suspend () -> CanvasArtwork?)? = null,
    ): CanvasArtwork? = coroutineScope {
        fun source(name: String, block: suspend () -> CanvasArtwork?) = async(Dispatchers.IO) {
            health.attempt(name, 2_500L, block)?.takeIf { it.matches(cleanTitle, cleanArtist, album) }
        }
        val primaryName = if (preferSpotify) "Community" else "Apple"
        val primaryJob = source(primaryName, if (preferSpotify) communityBlock else appleBlock)
        val fastPrimary = withTimeoutOrNull(PRIMARY_CANVAS_HEDGE_MS) { primaryJob.await() }
        if (fastPrimary != null) {
            return@coroutineScope if (preferSpotify) {
                fastPrimary.copy(tallUrl = fastPrimary.tallUrl ?: fastPrimary.url)
            } else {
                fastPrimary
            }
        }

        val secondaryJob = source(
            if (preferSpotify) "Apple" else "Community",
            if (preferSpotify) appleBlock else communityBlock,
        )
        val order = buildList {
            if (preferSpotify) {
                add(primaryJob)
                add(secondaryJob)
            } else {
                add(primaryJob)
                if (!TidalAuthCooldown.isBlocked()) {
                    add(source("Tidal", tidalBlock))
                }
                add(secondaryJob)
            }
            if (preferSpotify && !TidalAuthCooldown.isBlocked()) {
                add(source("Tidal", tidalBlock))
            }
        }
        val hit = preferredProviderHit(order)
        if (hit != null) {
            val (rank, art) = hit
            return@coroutineScope when {
                preferSpotify && rank == 0 -> art.copy(tallUrl = art.tallUrl ?: art.url)
                preferSpotify && rank == 1 && !art.tallUrl.isNullOrBlank() && art.tallUrl != art.url ->
                    art.copy(url = art.tallUrl, fallbackUrl = art.url)
                else -> art
            }
        }
        mvFallbackBlock?.let {
            Log.d(TAG, "Apple/Tidal/Community missed for '$cleanTitle'; trying YouTube Canvas fallback")
            it()
        }
    }

    private suspend fun mvCanvasFallback(
        cleanTitle: String,
        cleanArtist: String,
        album: String?,
        trackId: String?,
    ): CanvasArtwork? {
        if (!trafficGuard.shouldAllowLowPriorityWork()) return null
        val ytVideoId = trackId?.trim()?.takeIf { id ->
            id.length == 11 && id.all { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' }
        }
        // First try authentic, real-motion vertical YouTube Shorts from the artist/visualizers
        // (matching Spotify Canvas 9:16 feel while rejecting static cover-photo Shorts).
        // Bound Shorts lookup independently so slow/unofficial Shorts never starve MV fallback.
        val shortsCanvas = withTimeoutOrNull(SHORTS_FALLBACK_TIMEOUT_MS) {
            com.neonsong.app.util.cancellableRunCatching {
                syncedVideoRepository.resolveShortCanvas(
                    trackTitle = cleanTitle,
                    trackArtist = cleanArtist,
                    trackAlbum = album,
                    trackId = ytVideoId,
                    cellular = networkMonitor.isOnCellular(),
                )
            }.getOrNull()
        }
        if (shortsCanvas != null) {
            Log.d(TAG, "Resolved YOUTUBE_SHORTS Canvas for '$cleanTitle'")
            return shortsCanvas
        }

        val bundle = withTimeoutOrNull(MV_FALLBACK_TIMEOUT_MS) {
            syncedVideoRepository.resolveVideo(
                trackTitle = cleanTitle,
                trackArtist = cleanArtist,
                videoId = ytVideoId,
                targetDurationMs = null,
                trackAlbum = album,
            ).getOrNull()
        } ?: return null

        // Strictly reject unofficial/fan-art YouTube MVs when populating Canvas behind the player.
        // Verified Artist channels, official labels, and YTM-linked OMV counterparts still pass cleanly.
        val hasUploaderMetadata = !bundle.uploaderName.isNullOrBlank() || !bundle.uploaderChannelId.isNullOrBlank()
        if (hasUploaderMetadata && !bundle.isOfficialMusicVideo) {
            val isOfficialMvChannel = VideoTitleMatcher.isOfficialAccountForArtist(
                channelName = bundle.uploaderName,
                channelId = bundle.uploaderChannelId,
                isVerifiedChannel = bundle.isUploaderVerified,
                expectedArtist = cleanArtist,
            )
            if (!isOfficialMvChannel) {
                Log.d(
                    TAG,
                    "Skipping non-official MV Canvas fallback (${bundle.videoId}, uploader=${bundle.uploaderName}, verified=${bundle.isUploaderVerified})",
                )
                return null
            }
        }

        val nonSquareStreams = bundle.availableStreams.filter { !it.isSquareArtTrack }
        val hwStreams = nonSquareStreams.filter { it.isHardwareFriendlyCodec }
        val pool = hwStreams.ifEmpty { nonSquareStreams }.ifEmpty { listOf(bundle.fastStartStream) }
        val maxHeight = if (networkMonitor.isOnCellular()) 720 else 1080
        val chosen = pool.standardHdCanvasStream() ?: pool
            .filter { (it.height ?: 0) in 480..maxHeight }
            .maxByOrNull { it.height ?: 0 }
            ?: pool.filter { (it.height ?: 0) in 360..maxHeight }.maxByOrNull { it.height ?: 0 }
            ?: pool.minByOrNull { kotlin.math.abs((it.height ?: 720) - 720) }
            ?: bundle.fastStartStream

        if (chosen.url.isBlank()) return null

        val durMs = chosen.durationMs ?: bundle.defaultStream.durationMs ?: 0L
        val (clipStart, clipEnd) = when {
            durMs >= 55_000L -> 25_000L to 43_000L
            durMs >= 22_000L -> 4_000L to minOf(durMs - 1_000L, 22_000L)
            else -> null to null
        }
        val headers = resolveYouTubeStreamHeaders(
            url = chosen.url,
            existingHeaders = chosen.requestHeaders,
            refererVideoId = bundle.videoId,
        )
        val fallbackStreamUrl = pool
            .firstOrNull { it.url.isNotBlank() && it.url != chosen.url && (it.height ?: 0) <= (chosen.height ?: Int.MAX_VALUE) }
            ?.url
            ?: bundle.fastStartStream.url.takeIf { it.isNotBlank() && it != chosen.url }
        Log.d(TAG, "Resolved YOUTUBE_MV Canvas for '$cleanTitle' (${bundle.videoId}, ${chosen.height}p, uploader=${bundle.uploaderName})")
        return CanvasArtwork(
            url = chosen.url,
            fallbackUrl = fallbackStreamUrl,
            tallUrl = chosen.url,
            title = cleanTitle,
            artist = cleanArtist,
            album = album,
            source = CanvasSource.YOUTUBE_MV,
            requestHeaders = headers,
            clipStartMs = clipStart,
            clipEndMs = clipEnd,
        )
    }

    private suspend fun resolve(
        key: String,
        withAlbum: Boolean,
        lookUp: suspend () -> CanvasArtwork?,
    ): CanvasArtwork? {
        val nowInitial = System.currentTimeMillis()
        synchronized(cache) {
            cache[key]?.let { if (it.reusable(withAlbum, nowInitial)) return it.artwork }
        }
        val keyMutex = keyLocks.computeIfAbsent(key) { Mutex() }
        return try {
            keyMutex.withLock {
                val now = System.currentTimeMillis()
                synchronized(cache) {
                    cache[key]?.let { if (it.reusable(withAlbum, now)) return@withLock it.artwork }
                }
                val found = withContext(Dispatchers.IO) { lookUp() }
                synchronized(cache) { cache[key] = Entry(found, withAlbum, System.currentTimeMillis()) }
                found
            }
        } finally {
            if (!keyMutex.isLocked) {
                keyLocks.remove(key, keyMutex)
            }
        }
    }

    private fun Entry.reusable(withAlbum: Boolean, now: Long): Boolean {
        if (artwork != null) return true
        // Misses expire after 45 seconds so temporary network stalls can recover
        if (now - timestampMs > MISS_TTL_MS) return false
        return this.withAlbum || !withAlbum
    }

    private fun stripLeadingArtistPrefix(title: String, artist: String): String {
        val primaryArtist = splitArtists(artist).firstOrNull().orEmpty()
        for (sep in listOf(" - ", " – ", " — ")) {
            if (title.contains(sep)) {
                val before = title.substringBefore(sep).trim()
                val after = title.substringAfter(sep).trim()
                val normBefore = before.normalizeForMatch()
                if (after.isNotBlank() && primaryArtist.isNotBlank() &&
                    (normBefore == primaryArtist || normBefore.contains(primaryArtist) || primaryArtist.contains(normBefore))
                ) {
                    return after
                }
            }
        }
        return title
    }

    private fun String.cleaned(): String = cleanCanvasTitle()
        .replace(NOISE, " ")
        .substringBefore(" | ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { this.trim() }

    internal companion object {
        private const val TAG = "CanvasRepository"
        private const val CACHE_SIZE = 64
        private const val MISS_TTL_MS = 45_000L
        private const val PRIMARY_CANVAS_HEDGE_MS = 380L
        internal const val SHORTS_FALLBACK_TIMEOUT_MS = 7_500L
        internal const val MV_FALLBACK_TIMEOUT_MS = 10_000L

        private val NOISE = Regex(
            """\((?:from|official|lyrical|video|audio|visualizer)[^)]*\)|\[[^]]*]|""" +
                """\b(?:official (?:video|audio|music video|lyric video)|lyrical|full song|4k video|visualizer)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}
