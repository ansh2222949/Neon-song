package com.neonsong.app.data.video

import android.content.Context
import android.util.Log
import com.neonsong.app.data.canvas.CanvasArtwork
import com.neonsong.app.data.canvas.CanvasSource
import com.neonsong.app.data.canvas.standardHdCanvasStream
import com.neonsong.app.data.music.CounterpartVideoInfo
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.SyncedVideoStreamBundle
import com.neonsong.app.data.music.YOUTUBE_WEB_USER_AGENT
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.music.YouTubeStreamExtractor
import com.neonsong.app.data.music.resolveYouTubeStreamHeaders
import com.neonsong.app.util.cancellableRunCatching
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import com.neonsong.app.di.SingleFlight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

private const val TAG = "SyncedVideoRepo"
private const val CACHE_EXPIRY_MS = 3 * 60 * 60 * 1000L // 3 hours
private const val FAILED_ID_TTL_MS = 90_000L // 90 seconds negative cache
private const val MAX_CACHE_ENTRIES = 120
private const val PREFS_MATCH_CACHE = "neon_video_match_cache"
private const val PREFS_MAX_ENTRIES = 300

/**
 * Ultra-fast, high-accuracy music video & Shorts Canvas resolver with:
 * - In-flight request deduplication (prefetch + UI share the exact same coroutine)
 * - Smart script/bracket/whole-token decomposition ([VideoTitleMatcher]) solving `{Ado} 0` / `【Ado】0`
 * - YouTube Music `counterpart` (`MUSIC_VIDEO_TYPE_OMV`) + SponsorBlock/Chapter intro sync detection
 * - Automatic 1:1 square Art-Track detection and Shorts static-photo vs real-motion filtering ([ShortMotionAnalyzer])
 * - Persistent learned `trackKey -> videoId` cache across restarts
 */
@Singleton
class SyncedVideoRepository @Inject constructor(
    private val innerTube: InnerTubeMusicApi,
    private val streamExtractor: YouTubeStreamExtractor,
    private val okHttpClient: OkHttpClient,
    @ApplicationContext private val context: Context?,
    private val trafficGuard: com.neonsong.app.data.music.InnerTubeTrafficGuard,
) {
    constructor(
        innerTube: InnerTubeMusicApi,
        streamExtractor: YouTubeStreamExtractor,
        okHttpClient: OkHttpClient,
        context: Context?,
    ) : this(
        innerTube = innerTube,
        streamExtractor = streamExtractor,
        okHttpClient = okHttpClient,
        context = context,
        trafficGuard = com.neonsong.app.data.music.InnerTubeTrafficGuard.createForTest(),
    )

    // 2-arg test constructor preserving existing unit-test call sites
    constructor(
        innerTube: InnerTubeMusicApi,
        streamExtractor: YouTubeStreamExtractor,
    ) : this(
        innerTube = innerTube,
        streamExtractor = streamExtractor,
        okHttpClient = OkHttpClient(),
        context = null,
        trafficGuard = com.neonsong.app.data.music.InnerTubeTrafficGuard.createForTest(),
    )

    private val cache = ConcurrentHashMap<String, CachedVideoBundle>()
    private val failedVideoIds = ConcurrentHashMap<String, Long>()
    private val artistChannelCache = ConcurrentHashMap<String, String>()
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightRequests = SingleFlight<String, Result<SyncedVideoStreamBundle>>(prefetchScope)
    private val matchPrefs by lazy {
        context?.getSharedPreferences(PREFS_MATCH_CACHE, Context.MODE_PRIVATE)
    }

    private data class CachedVideoBundle(
        val bundle: SyncedVideoStreamBundle,
        val expiresAtMs: Long,
        val verifiedWithDuration: Boolean = false,
    )

    private data class ScoredCandidate(
        val track: YouTubeMusicTrack,
        val score: Double,
        val originalIndex: Int,
        val isExplicitOfficialMv: Boolean,
        val exactCoreTitleMatch: Boolean,
    )

    private fun trackCacheKey(title: String, artist: String, videoId: String? = null): String {
        val clean = VideoTitleMatcher.normalize(cleanTrackTitle(title, artist))
        val normArtist = VideoTitleMatcher.normalize(artist)
        return if (clean.isNotBlank() || normArtist.isNotBlank()) {
            "track:$clean|$normArtist"
        } else {
            "id:${videoId.orEmpty()}"
        }
    }

    private fun videoCacheKey(videoId: String): String = "video:$videoId"

    private fun normalize(value: String): String = VideoTitleMatcher.normalize(value)

    private fun cleanTrackTitle(title: String, artist: String = ""): String =
        VideoTitleMatcher.decomposeTitle(title, artist).coreTitle

    private fun primaryArtists(artist: String): List<String> =
        VideoTitleMatcher.splitArtistsPreserveCase(artist)

    private fun readPersistedVideoId(trackKey: String): String? = runCatching {
        matchPrefs?.getString(trackKey, null)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun persistResolvedVideoId(trackKey: String, videoId: String) {
        val prefs = matchPrefs ?: return
        runCatching {
            if (prefs.all.size >= PREFS_MAX_ENTRIES) {
                prefs.edit().clear().apply()
            }
            prefs.edit().putString(trackKey, videoId).apply()
        }
    }

    private fun rankedMusicVideoCandidates(
        trackTitle: String,
        trackArtist: String,
        candidates: List<YouTubeMusicTrack>,
        preferredVideoId: String?,
        targetDurationMs: Long? = null,
        trackAlbum: String? = null,
        expectedArtistChannelId: String? = null,
    ): List<ScoredCandidate> {
        return candidates.withIndex()
            .mapNotNull { (index, candidate) ->
                val scored = VideoTitleMatcher.scoreMusicVideoCandidate(
                    trackTitle = trackTitle,
                    trackArtist = trackArtist,
                    candidate = VideoMatchCandidate(
                        videoId = candidate.videoId,
                        title = candidate.title,
                        artist = candidate.artist,
                        durationSeconds = candidate.durationSeconds,
                        channelId = candidate.channelId,
                        isVerifiedArtistChannel = candidate.isVerifiedArtistChannel,
                        isOfficialMusicVideo = candidate.isOfficialMusicVideo,
                        isAudioArtTrack = candidate.isAudioArtTrack,
                        isShortForm = candidate.isShortForm,
                    ),
                    preferredVideoId = preferredVideoId,
                    targetDurationMs = targetDurationMs,
                    trackAlbum = trackAlbum,
                    expectedArtistChannelId = expectedArtistChannelId,
                ) ?: return@mapNotNull null

                ScoredCandidate(
                    track = candidate,
                    score = scored.score,
                    originalIndex = index,
                    isExplicitOfficialMv = scored.isExplicitOfficialMv,
                    exactCoreTitleMatch = scored.exactCoreTitleMatch,
                )
            }
            .sortedWith(
                compareByDescending<ScoredCandidate> { it.score }
                    .thenByDescending { it.exactCoreTitleMatch }
                    .thenBy { it.originalIndex },
            )
    }

    private fun isRecentlyFailed(videoId: String, now: Long): Boolean {
        val failedAt = failedVideoIds[videoId] ?: return false
        if (now - failedAt > FAILED_ID_TTL_MS) {
            failedVideoIds.remove(videoId, failedAt)
            return false
        }
        return true
    }

    private fun cacheBundle(
        trackKey: String,
        videoId: String,
        bundle: SyncedVideoStreamBundle,
        now: Long,
        verifiedWithDuration: Boolean = false,
        persistMatch: Boolean = true,
    ) {
        val minTtlMs = 60_000L
        val streamExpiry = bundle.defaultStream.expiresAtEpochMs
        val safeStreamExpiry = if (streamExpiry != null && streamExpiry > now + minTtlMs) {
            streamExpiry - 30_000L
        } else {
            now + CACHE_EXPIRY_MS
        }
        val cachedExpiry = minOf(now + CACHE_EXPIRY_MS, safeStreamExpiry)
        val cached = CachedVideoBundle(bundle, cachedExpiry, verifiedWithDuration)
        pruneCacheIfNeeded()
        cache[videoCacheKey(videoId)] = cached
        cache[trackKey] = cached
        if (persistMatch && (!bundle.defaultStream.isSquareArtTrack || bundle.availableStreams.any { it.isWidescreen })) {
            persistResolvedVideoId(trackKey, videoId)
        }
    }

    private fun isDurationReasonable(targetDurationMs: Long?, streamDurationMs: Long?): Boolean {
        val target = targetDurationMs?.takeIf { it > 10_000L } ?: return true
        val actual = streamDurationMs?.takeIf { it > 10_000L } ?: return true
        return abs(target - actual) <= 30_000L
    }

    private suspend fun fetchSponsorBlockIntroOffsetMs(videoId: String): Long? = withContext(Dispatchers.IO) {
        if (context == null && okHttpClient.interceptors.isEmpty() && okHttpClient.networkInterceptors.isEmpty()) {
            return@withContext null
        }
        cancellableRunCatching {
            val sbClient = okHttpClient.newBuilder()
                .callTimeout(1_300L, TimeUnit.MILLISECONDS)
                .connectTimeout(900L, TimeUnit.MILLISECONDS)
                .readTimeout(900L, TimeUnit.MILLISECONDS)
                .build()
            val url = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&categories=%5B%22music_offtopic%22%2C%22intro%22%5D"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "NeonSong-App")
                .build()
            sbClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank() || !body.trimStart().startsWith("[")) return@use null
                val arr = Json { ignoreUnknownKeys = true; isLenient = true }.parseToJsonElement(body).jsonArray
                for (item in arr) {
                    val seg = item.jsonObject["segment"]?.jsonArray ?: continue
                    if (seg.size < 2) continue
                    val startSec = seg[0].jsonPrimitive.doubleOrNull ?: -1.0
                    val endSec = seg[1].jsonPrimitive.doubleOrNull ?: -1.0
                    if (startSec in 0.0..3.0 && endSec in 1.5..90.0 && endSec > startSec) {
                        return@use (endSec * 1_000.0).toLong()
                    }
                }
                null
            }
        }.getOrNull()
    }

    internal suspend fun enrichBundleWithIntroSync(bundle: SyncedVideoStreamBundle): SyncedVideoStreamBundle {
        // Chapters from YouTube already populated `bundle.detectedIntroOffsetMs`; check SponsorBlock if missing
        if (bundle.detectedIntroOffsetMs != null && bundle.detectedIntroOffsetMs > 0L) {
            return bundle
        }
        val sbOffset = withTimeoutOrNull(1_400L) {
            fetchSponsorBlockIntroOffsetMs(bundle.videoId)
        }
        return if (sbOffset != null && sbOffset > 0L) {
            bundle.copy(detectedIntroOffsetMs = sbOffset)
        } else {
            bundle
        }
    }

    private suspend fun searchAndRank(
        trackTitle: String,
        trackArtist: String,
        preferredId: String?,
        targetDurationMs: Long?,
        trackAlbum: String? = null,
        expectedArtistChannelId: String? = null,
    ): List<ScoredCandidate> {
        val cleanTitle = VideoTitleMatcher.buildCleanSearchTitle(trackTitle, trackArtist)
            .ifBlank { cleanTrackTitle(trackTitle, trackArtist) }
        val artistQuery = primaryArtists(trackArtist).take(2).joinToString(" ").ifBlank { trackArtist }
        val hasSpecialVariant = VideoTitleMatcher.decomposeTitle(trackTitle, trackArtist).detectedVariants.isNotEmpty()
        val isUltraShortTitle = cleanTitle.length <= 2

        val primaryQuery = when {
            isUltraShortTitle -> "$artistQuery \"$cleanTitle\" official music video"
            hasSpecialVariant -> "$cleanTitle $artistQuery official video"
            else -> "$cleanTitle $artistQuery official music video"
        }
        val primaryResults = cancellableRunCatching {
            innerTube.searchVideos(primaryQuery, limit = 15)
        }.getOrDefault(emptyList())

        var ranked = rankedMusicVideoCandidates(
            trackTitle = trackTitle,
            trackArtist = trackArtist,
            candidates = primaryResults,
            preferredVideoId = preferredId,
            targetDurationMs = targetDurationMs,
            trackAlbum = trackAlbum,
            expectedArtistChannelId = expectedArtistChannelId,
        )

        val needsFallback = ranked.isEmpty() ||
            ranked.first().score < 28.0 ||
            !ranked.first().isExplicitOfficialMv ||
            isUltraShortTitle
        if (needsFallback) {
            val cleanAlbum = trackAlbum?.let { cleanTrackTitle(it, trackArtist) }?.takeIf {
                it.length >= 3 && !it.equals(cleanTitle, ignoreCase = true)
            }
            val fallbackQuery = when {
                isUltraShortTitle -> "【$artistQuery】$cleanTitle"
                cleanAlbum != null -> "$cleanTitle $artistQuery $cleanAlbum video song"
                else -> "$cleanTitle $artistQuery"
            }
            val fallbackResults = cancellableRunCatching {
                innerTube.searchVideos(fallbackQuery, limit = 15)
            }.getOrDefault(emptyList())
            val merged = (primaryResults + fallbackResults).distinctBy { it.videoId }
            ranked = rankedMusicVideoCandidates(
                trackTitle = trackTitle,
                trackArtist = trackArtist,
                candidates = merged,
                preferredVideoId = preferredId,
                targetDurationMs = targetDurationMs,
                trackAlbum = trackAlbum,
                expectedArtistChannelId = expectedArtistChannelId,
            )
        }
        return ranked
    }

    fun invalidateTrack(trackTitle: String, trackArtist: String, videoId: String?) {
        val trackKey = trackCacheKey(trackTitle, trackArtist, videoId)
        runCatching { matchPrefs?.edit()?.remove(trackKey)?.apply() }
        cache.remove(trackKey)?.let { removed ->
            cache.remove(videoCacheKey(removed.bundle.videoId))
            failedVideoIds[removed.bundle.videoId] = System.currentTimeMillis()
        }
        videoId?.trim()?.takeIf { it.isNotBlank() }?.let { id ->
            cache.remove(videoCacheKey(id))
            failedVideoIds[id] = System.currentTimeMillis()
        }
    }

    private fun isDirectBundleAuthenticMv(
        bundle: SyncedVideoStreamBundle,
        trackTitle: String,
        trackArtist: String,
        targetDurationMs: Long?,
    ): Boolean {
        if (bundle.isShortForm) return false
        if (bundle.defaultStream.isSquareArtTrack && bundle.availableStreams.none { it.isWidescreen }) {
            return false
        }
        if (!bundle.defaultStream.isWidescreen && bundle.availableStreams.none { it.isWidescreen }) {
            return false
        }
        if (!isDurationReasonable(targetDurationMs, bundle.defaultStream.durationMs)) {
            return false
        }
        val uploaderLower = normalize(bundle.uploaderName.orEmpty())
        if (uploaderLower.endsWith(" - topic") || uploaderLower == "topic" || uploaderLower.contains("art track")) {
            return false
        }
        val titleStr = bundle.videoTitle.orEmpty()
        if (titleStr.isNotBlank()) {
            val allowedVariants = VideoTitleMatcher.decomposeTitle(trackTitle, trackArtist).detectedVariants
            val bundleDecomp = VideoTitleMatcher.decomposeTitle(titleStr, bundle.uploaderName.orEmpty())
            val titleLower = normalize(titleStr)
            if (DIRECT_AUDIO_ONLY_MARKERS.any { titleLower.contains(it) }) return false
            if ((bundleDecomp.detectedVariants - allowedVariants).isNotEmpty()) return false
        }
        return true
    }

    private suspend fun resolveOfficialArtistChannelId(
        primaryArtist: String,
        trackId: String?,
    ): String? {
        val normArtist = normalize(primaryArtist)
        if (normArtist.isBlank()) return null
        artistChannelCache[normArtist]?.let { return it }

        val fromCounterpart = if (!trackId.isNullOrBlank()) {
            withTimeoutOrNull(1_200L) {
                cancellableRunCatching { innerTube.fetchCounterpartMusicVideo(trackId)?.artistChannelId }.getOrNull()
            }
        } else null
        if (!fromCounterpart.isNullOrBlank()) {
            artistChannelCache[normArtist] = fromCounterpart
            return fromCounterpart
        }

        val artists = withTimeoutOrNull(1_400L) {
            cancellableRunCatching { innerTube.searchArtists(primaryArtist, limit = 3) }.getOrNull()
        }.orEmpty()
        val matched = artists.firstOrNull { entity ->
            VideoTitleMatcher.normalize(entity.name) == normArtist ||
                VideoTitleMatcher.transliterateKanaToRomaji(entity.name) == VideoTitleMatcher.transliterateKanaToRomaji(primaryArtist)
        }?.browseId
        if (!matched.isNullOrBlank()) {
            artistChannelCache[normArtist] = matched
        }
        return matched
    }

    /**
     * Resolves an authentic, **real-motion** vertical YouTube Short strictly from an
     * **official Artist or Verified Label account** for Spotify-style Canvas,
     * rejecting fan channels, unverified uploaders, and static cover-photo / static-lyrics Shorts.
     */
    suspend fun resolveShortCanvas(
        trackTitle: String,
        trackArtist: String,
        trackAlbum: String? = null,
        trackId: String? = null,
        cellular: Boolean = false,
    ): CanvasArtwork? = coroutineScope {
        if (!trafficGuard.shouldAllowLowPriorityWork()) return@coroutineScope null
        val cleanTitle = cleanTrackTitle(trackTitle, trackArtist)
        val primaryArtist = primaryArtists(trackArtist).firstOrNull()?.ifBlank { trackArtist } ?: trackArtist
        if (cleanTitle.isBlank() || primaryArtist.isBlank()) return@coroutineScope null

        val artistChannelDeferred = async(Dispatchers.IO) {
            resolveOfficialArtistChannelId(primaryArtist, trackId)
        }

        val query1 = if (cleanTitle.length <= 2) {
            "$primaryArtist \"$cleanTitle\" official #shorts"
        } else {
            "$cleanTitle $primaryArtist official #shorts"
        }
        val query2 = if (cleanTitle.length <= 2) {
            "$primaryArtist \"$cleanTitle\" #shorts"
        } else {
            "$cleanTitle $primaryArtist #shorts"
        }

        val pass1Deferred = async(Dispatchers.IO) {
            cancellableRunCatching { innerTube.searchShorts(query1, limit = 15) }.getOrDefault(emptyList())
        }
        val pass2Deferred = async(Dispatchers.IO) {
            cancellableRunCatching { innerTube.searchShorts(query2, limit = 15) }.getOrDefault(emptyList())
        }

        val expectedArtistChannelId = artistChannelDeferred.await()
        val candidates = (pass1Deferred.await() + pass2Deferred.await()).distinctBy { it.videoId }
        if (candidates.isEmpty()) return@coroutineScope null

        val scored = candidates.mapNotNull { item ->
            val match = VideoTitleMatcher.scoreShortCanvasCandidate(
                trackTitle = trackTitle,
                trackArtist = trackArtist,
                candidate = VideoMatchCandidate(
                    videoId = item.videoId,
                    title = item.title,
                    artist = item.artist,
                    durationSeconds = item.durationSeconds,
                    channelId = item.channelId,
                    isVerifiedArtistChannel = item.isVerifiedArtistChannel,
                    isOfficialMusicVideo = item.isOfficialMusicVideo,
                    isAudioArtTrack = item.isAudioArtTrack,
                    isShortForm = item.isShortForm || (item.durationSeconds != null && item.durationSeconds <= 65),
                ),
                expectedArtistChannelId = expectedArtistChannelId,
            ) ?: return@mapNotNull null
            item to match
        }.sortedWith(
            compareByDescending<Pair<YouTubeMusicTrack, ScoredVideoMatch>> {
                it.first.isVerifiedArtistChannel ||
                    (!expectedArtistChannelId.isNullOrBlank() && it.first.channelId == expectedArtistChannelId)
            }.thenByDescending { it.second.score },
        ).take(2)

        for ((candidate, _) in scored) {
            val id = candidate.videoId.trim().takeIf { it.isNotBlank() } ?: continue
            val bundle = cancellableRunCatching { streamExtractor.resolveVideoStreamBundle(id) }.getOrNull()
                ?: continue

            // Strict post-extraction official account gate: even if `shortsLockupViewModel` had no
            // uploader name in search results, `StreamInfo` gives real uploaderName, channelId, & badge!
            val isOfficialAccount = VideoTitleMatcher.isOfficialAccountForArtist(
                channelName = bundle.uploaderName ?: candidate.artist,
                channelId = bundle.uploaderChannelId ?: candidate.channelId,
                isVerifiedChannel = bundle.isUploaderVerified || candidate.isVerifiedArtistChannel,
                expectedArtist = trackArtist,
                expectedArtistChannelId = expectedArtistChannelId,
            )
            if (!isOfficialAccount) {
                Log.d(TAG, "Skipping non-official Short $id (uploader=${bundle.uploaderName}, verified=${bundle.isUploaderVerified})")
                continue
            }

            val portraitStreams = bundle.availableStreams.filter { it.isPortraitVertical }
            val nonSquareStreams = bundle.availableStreams.filter { !it.isSquareArtTrack }
            val pool = portraitStreams.ifEmpty { nonSquareStreams }.ifEmpty { listOf(bundle.fastStartStream) }
            val hwPool = pool.filter { it.isHardwareFriendlyCodec }.ifEmpty { pool }

            val maxShortSide = if (cellular) 720 else 1080
            val chosen = hwPool.standardHdCanvasStream() ?: hwPool
                .filter { s -> minOf(s.width ?: maxShortSide, s.height ?: maxShortSide) in 360..maxShortSide }
                .maxByOrNull { s -> minOf(s.width ?: 0, s.height ?: 0) }
                ?: hwPool.maxByOrNull { s -> s.height ?: 0 }
                ?: bundle.fastStartStream

            if (chosen.url.isBlank()) continue

            val motion = ShortMotionAnalyzer.assessBundleMotion(bundle, chosen, okHttpClient)
            if (motion.verdict == ShortMotionVerdict.STATIC_IMAGE) {
                Log.d(TAG, "Skipping static photo Short $id (${motion.reason})")
                continue
            }
            if (chosen.isSquareArtTrack && motion.verdict != ShortMotionVerdict.REAL_MOTION) {
                continue
            }
            if (!chosen.isPortraitVertical && motion.verdict == ShortMotionVerdict.INCONCLUSIVE) {
                continue
            }

            val durMs = chosen.durationMs ?: bundle.defaultStream.durationMs ?: 0L
            val (clipStart, clipEnd) = when {
                durMs in 3_000L..18_500L -> 0L to durMs
                durMs > 18_500L -> 2_000L to minOf(durMs - 500L, 18_000L)
                else -> null to null
            }
            val headers = resolveYouTubeStreamHeaders(
                url = chosen.url,
                existingHeaders = chosen.requestHeaders,
                refererVideoId = bundle.videoId,
            )
            val fallbackStreamUrl = hwPool
                .firstOrNull { it.url.isNotBlank() && it.url != chosen.url }
                ?.url
                ?: nonSquareStreams.firstOrNull { it.url.isNotBlank() && it.url != chosen.url }?.url
            return@coroutineScope CanvasArtwork(
                url = chosen.url,
                fallbackUrl = fallbackStreamUrl,
                tallUrl = chosen.url,
                title = cleanTitle,
                artist = bundle.uploaderName ?: candidate.artist.ifBlank { trackArtist },
                album = trackAlbum,
                source = CanvasSource.YOUTUBE_SHORTS,
                requestHeaders = headers,
                clipStartMs = clipStart,
                clipEndMs = clipEnd,
            )
        }
        null
    }

    /**
     * Prefetches and caches the video stream bundle asynchronously in the background.
     * Deduplicated with [resolveVideo] so UI opening mid-prefetch joins instantly.
     */
    fun prefetchVideo(
        trackTitle: String,
        trackArtist: String,
        videoId: String?,
        targetDurationMs: Long? = null,
        trackAlbum: String? = null,
    ) {
        if (!trafficGuard.shouldAllowLowPriorityWork()) return
        val trackKey = trackCacheKey(trackTitle, trackArtist, videoId)
        val now = System.currentTimeMillis()
        if (cache[trackKey]?.let { it.expiresAtMs > now } == true) return

        prefetchScope.launch {
            runCatching {
                resolveVideoWithMode(
                    trackTitle = trackTitle,
                    trackArtist = trackArtist,
                    videoId = videoId,
                    targetDurationMs = targetDurationMs,
                    trackAlbum = trackAlbum,
                    mode = Resolution.Prefetch,
                )
            }
        }
    }

    suspend fun resolveVideo(
        trackTitle: String,
        trackArtist: String,
        videoId: String?,
        targetDurationMs: Long? = null,
        trackAlbum: String? = null,
    ): Result<SyncedVideoStreamBundle> = resolveVideoWithMode(
        trackTitle = trackTitle,
        trackArtist = trackArtist,
        videoId = videoId,
        targetDurationMs = targetDurationMs,
        trackAlbum = trackAlbum,
        mode = Resolution.Checked,
    )

    // ExoPlayer opens the selected stream immediately. Reserve the extra HTTP
    // probe for retry and other clients that need a verified URL before playback.
    internal suspend fun resolveForPlayer(
        title: String, artist: String, id: String?, durationMs: Long?, album: String?,
    ) = resolveVideoWithMode(title, artist, id, durationMs, album, Resolution.Playback)

    private enum class Resolution { Checked, Prefetch, Playback }

    private suspend fun resolveVideoWithMode(
        trackTitle: String,
        trackArtist: String,
        videoId: String?,
        targetDurationMs: Long? = null,
        trackAlbum: String? = null,
        mode: Resolution,
    ): Result<SyncedVideoStreamBundle> = withContext(Dispatchers.IO) {
        val trackKey = trackCacheKey(trackTitle, trackArtist, videoId)
        val hasKnownDuration = targetDurationMs != null && targetDurationMs > 10_000L
        inFlightRequests.run(trackKey, lookup = {
            cache[trackKey]?.takeIf {
                it.expiresAtMs > System.currentTimeMillis() && (it.verifiedWithDuration || !hasKnownDuration)
            }?.let { Result.success(it.bundle) }
        }) {
            resolveVideoInternal(
                trackKey = trackKey,
                trackTitle = trackTitle,
                trackArtist = trackArtist,
                videoId = videoId,
                targetDurationMs = targetDurationMs,
                trackAlbum = trackAlbum,
                mode = mode,
            )
        }
    }

    private suspend fun extractVideoBundle(id: String, mode: Resolution): SyncedVideoStreamBundle =
        if (mode != Resolution.Checked) {
            streamExtractor.resolveVideoStreamBundle(id, skipProbe = true)
        } else {
            streamExtractor.resolveVideoStreamBundle(id)
        }

    private suspend fun resolveVideoInternal(
        trackKey: String,
        trackTitle: String,
        trackArtist: String,
        videoId: String?,
        targetDurationMs: Long?,
        trackAlbum: String? = null,
        mode: Resolution,
    ): Result<SyncedVideoStreamBundle> = coroutineScope {
        suspend fun prepare(bundle: SyncedVideoStreamBundle) =
            if (mode == Resolution.Playback) bundle else enrichBundleWithIntroSync(bundle)

        try {
            val now = System.currentTimeMillis()
            val preferredId = videoId?.trim()?.takeIf { it.isNotBlank() }
                ?: readPersistedVideoId(trackKey)

            if (preferredId != null) {
                cache[videoCacheKey(preferredId)]?.let { cached ->
                    if (cached.expiresAtMs > now && !cached.bundle.defaultStream.isSquareArtTrack) {
                        cache[trackKey] = cached
                        return@coroutineScope Result.success(cached.bundle)
                    }
                    if (cached.expiresAtMs <= now) cache.remove(videoCacheKey(preferredId), cached)
                }
            }

            // Launch direct extraction and YTM counterpart lookup first; only run fallback MV search
            // if counterpart/direct resolution fails to produce an authentic non-square MV.
            val directDeferred = if (preferredId != null && !isRecentlyFailed(preferredId, now)) {
                async {
                    cancellableRunCatching { extractVideoBundle(preferredId, mode) }.getOrNull()
                }
            } else {
                null
            }

            val counterpartDeferred = if (preferredId != null) {
                async {
                    withTimeoutOrNull(1_600L) {
                        cancellableRunCatching { innerTube.fetchCounterpartMusicVideo(preferredId) }.getOrNull()
                    }
                }
            } else {
                null
            }

            val counterpartInfo: CounterpartVideoInfo? = counterpartDeferred?.await()
            val counterpartId = counterpartInfo?.videoId?.takeIf {
                it.isNotBlank() && it != preferredId && !isRecentlyFailed(it, now)
            }

            // If YouTube Music explicitly links an Official Music Video counterpart (OMV) for this ATV track:
            if (counterpartId != null && counterpartInfo.isOfficialMusicVideo) {
                val cpBundleRaw = cancellableRunCatching { extractVideoBundle(counterpartId, mode) }.getOrNull()
                if (cpBundleRaw != null && !cpBundleRaw.defaultStream.isSquareArtTrack) {
                    directDeferred?.cancel()
                    val enriched = prepare(cpBundleRaw.copy(isOfficialMusicVideo = true))
                    cacheBundle(
                        trackKey = trackKey,
                        videoId = counterpartId,
                        bundle = enriched,
                        now = now,
                        verifiedWithDuration = true,
                    )
                    return@coroutineScope Result.success(enriched)
                }
            }

            val directBundle = directDeferred?.await()
            val directLooksLikeRealMv = directBundle != null &&
                isDirectBundleAuthenticMv(directBundle, trackTitle, trackArtist, targetDurationMs)
            val isDurationVerified = targetDurationMs != null && targetDurationMs > 10_000L

            if (directLooksLikeRealMv && preferredId != null) {
                val enriched = prepare(directBundle)
                cacheBundle(
                    trackKey = trackKey,
                    videoId = preferredId,
                    bundle = enriched,
                    now = now,
                    verifiedWithDuration = isDurationVerified,
                )
                return@coroutineScope Result.success(enriched)
            }

            val expectedChannelId = resolveOfficialArtistChannelId(
                primaryArtist = primaryArtists(trackArtist).firstOrNull()?.ifBlank { trackArtist } ?: trackArtist,
                trackId = preferredId,
            )
            val rankedCandidates = searchAndRank(
                trackTitle = trackTitle,
                trackArtist = trackArtist,
                preferredId = preferredId,
                targetDurationMs = targetDurationMs,
                trackAlbum = trackAlbum,
                expectedArtistChannelId = expectedChannelId,
            )

            // Sequential fallback capped at 3 eligible candidates (skipping already-checked square directId)
            var lastFailure: Exception? = null
            var squareFallback: SyncedVideoStreamBundle? = directBundle
            val eligibleCandidates = rankedCandidates
                .filter {
                    val id = it.track.videoId.trim()
                    id.isNotBlank() &&
                        !(id == preferredId && directBundle != null) &&
                        !isRecentlyFailed(id, now)
                }
                .take(3)

            for (scored in eligibleCandidates) {
                val targetVideoId = scored.track.videoId.trim()
                val cachedBundle = cache[videoCacheKey(targetVideoId)]?.takeIf {
                    it.expiresAtMs > now && !it.bundle.defaultStream.isSquareArtTrack
                }?.bundle
                try {
                    val bundle = cachedBundle ?: extractVideoBundle(targetVideoId, mode)
                    if (bundle.defaultStream.isSquareArtTrack && bundle.availableStreams.none { it.isWidescreen }) {
                        if (squareFallback == null) squareFallback = bundle
                        continue
                    }
                    val verifiedOfficial = bundle.isUploaderVerified ||
                        scored.track.isVerifiedArtistChannel ||
                        (!expectedChannelId.isNullOrBlank() && bundle.uploaderChannelId == expectedChannelId)
                    val normalizedBundle = if (verifiedOfficial && !bundle.isUploaderVerified) {
                        bundle.copy(isUploaderVerified = true)
                    } else {
                        bundle
                    }
                    val enriched = prepare(normalizedBundle)
                    cacheBundle(trackKey, targetVideoId, enriched, now, verifiedWithDuration = isDurationVerified)
                    return@coroutineScope Result.success(enriched)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    failedVideoIds[targetVideoId] = System.currentTimeMillis()
                    lastFailure = error
                }
            }

            if (squareFallback != null) {
                cacheBundle(trackKey, squareFallback.videoId, squareFallback, now, verifiedWithDuration = isDurationVerified, persistMatch = false)
                return@coroutineScope Result.success(squareFallback)
            }

            throw lastFailure ?: IllegalStateException("Could not find a music video for $trackTitle — $trackArtist")
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Log.w(TAG, "Failed to resolve video stream for $trackTitle: ${error.message}", error)
            Result.failure(error)
        }
    }

    private fun pruneCacheIfNeeded() {
        if (cache.size <= MAX_CACHE_ENTRIES) return
        val now = System.currentTimeMillis()
        cache.entries.filter { it.value.expiresAtMs <= now }.forEach { cache.remove(it.key) }
        while (cache.size > MAX_CACHE_ENTRIES) {
            val oldestKey = cache.entries.minByOrNull { it.value.expiresAtMs }?.key ?: break
            cache.remove(oldestKey)
        }
    }

    private companion object {
        val DIRECT_AUDIO_ONLY_MARKERS = listOf(
            "official audio", "audio only", "(audio)", "[audio]",
            "audio version", "art track", "provided to youtube by",
            "static image", "still image", "poster",
        )
        const val MAX_STREAM_CANDIDATES = 5
    }
}
