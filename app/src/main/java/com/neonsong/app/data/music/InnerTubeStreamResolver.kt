package com.neonsong.app.data.music

import android.net.Uri
import android.os.SystemClock
import com.neonsong.app.data.ytmusic.YtMusicAuthManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private data class SharedStreamRequest(
    val deferred: Deferred<YouTubeAudioStream>,
    val waiters: AtomicInteger = AtomicInteger(0),
    val isPrefetch: Boolean = false,
)

private data class DirectFastPathResult(
    val stream: YouTubeAudioStream?,
    val rateLimited: Boolean = false,
    val loginRequired: Boolean = false,
)


private data class CachedStream(
    val cachedAtEpochMs: Long,
    val stream: YouTubeAudioStream,
)

private data class StreamCacheKey(
    val videoId: String,
    val clientProfile: String,
    val itag: Int?,
    val authScope: String,
    val expiresAtEpochMs: Long?,
) {
    fun matches(stream: YouTubeAudioStream): Boolean =
        clientProfile == stream.clientProfile &&
            itag == stream.itag &&
            authScope == stream.authScope &&
            expiresAtEpochMs == stream.expiresAtEpochMs

    companion object {
        fun from(stream: YouTubeAudioStream) = StreamCacheKey(
            videoId = stream.videoId,
            clientProfile = stream.clientProfile,
            itag = stream.itag,
            authScope = stream.authScope,
            expiresAtEpochMs = stream.expiresAtEpochMs,
        )
    }
}

internal class InnerTubeStreamResolver(
    private val http: OkHttpClient,
    private val streamExtractor: YouTubeStreamExtractor,
    private val innerTubeXExtractor: InnerTubeXStreamExtractor,
    private val ytAuth: YtMusicAuthManager,
    private val trafficGuard: InnerTubeTrafficGuard,
    private val sessionConfig: InnerTubeSessionConfig,
    private val onInvalidateMatchCache: (String) -> Unit,
) {
    private val streamCache = ConcurrentHashMap<StreamCacheKey, CachedStream>()
    private val activeStreamRequests = ConcurrentHashMap<String, SharedStreamRequest>()
    internal val apiScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + containedAudioResolutionFailure(STREAM_LOG_TAG),
    )
    private val failedClientsUntil = ConcurrentHashMap<String, Long>()
    private val lastResolvedStreams = ConcurrentHashMap<String, YouTubeAudioStream>()
    @Volatile private var lastSuccessfulClientName: String? = null

    internal fun invalidateCache(videoId: String) {
        streamCache.keys.removeIf { it.videoId == videoId }
        lastResolvedStreams.entries.removeIf { it.value.videoId == videoId }
        activeStreamRequests.entries.removeIf { (key, request) ->
            if (!key.startsWith("$videoId|")) return@removeIf false
            request.deferred.cancel()
            true
        }
        onInvalidateMatchCache(videoId)
        streamExtractor.invalidateCache(videoId)
    }

    /** Marks the exact extractor/client that produced a rejected URL, then
     * clears its state so the next attempt cannot pick the same stale result. */
    internal fun reportPlaybackFailure(videoId: String, rejected: YouTubeAudioStream? = null) {
        val stream = rejected ?: lastResolvedStreams[resolutionKey(videoId, sessionConfig.playbackAuthScope())]
        if (stream != null && stream.clientProfile != NEWPIPE_SOURCE) {
            failedClientsUntil[clientFailureKey(videoId, stream.clientProfile, stream.authScope)] =
                System.currentTimeMillis() + CLIENT_COOLDOWN_MS
            if (stream.clientProfile.startsWith("INNERTUBEX:")) {
                innerTubeXExtractor.reportPlaybackFailure(videoId, stream.authScope, stream.clientProfile)
            }
        }
        streamCache.keys.removeIf { key ->
            key.videoId == videoId && (stream == null || key.matches(stream))
        }
        lastResolvedStreams.entries.removeIf { it.value.videoId == videoId }
        activeStreamRequests.entries.removeIf { (key, request) ->
            if (!key.startsWith("$videoId|")) return@removeIf false
            request.deferred.cancel()
            true
        }
        if (stream == null || stream.clientProfile == NEWPIPE_SOURCE) {
            streamExtractor.invalidatePlayerState(videoId)
        } else {
            streamExtractor.invalidateCache(videoId)
        }
    }

    /** Proactively resolves and seeds the in-memory stream cache in the background */
    internal fun prefetchStream(videoId: String) {
        if (videoId.isBlank() || !trafficGuard.shouldAllowLowPriorityWork()) return
        apiScope.launch {
            try {
                resolveAudioStream(videoId, isPrefetch = true)
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // Prefetch is opportunistic; foreground playback resolves again.
            }
        }
    }

    /** Instant in-memory stream peek for 0ms playback (Desktop way). Returns null if not cached/fresh. */
    internal fun peekCachedStream(videoId: String): YouTubeAudioStream? {
        if (videoId.isBlank()) return null
        val now = System.currentTimeMillis()
        val authScope = sessionConfig.playbackAuthScope()
        val entry = streamCache.entries
            .asSequence()
            .filter { it.key.videoId == videoId && it.key.authScope == authScope }
            .sortedByDescending { it.value.cachedAtEpochMs }
            .firstOrNull() ?: return null
        val cached = entry.value
        return if (cached.stream.isFresh(cached.cachedAtEpochMs, now)) {
            cached.stream
        } else {
            null
        }
    }

    /** Resolves and byte-probes an expiring googlevideo URL immediately before use. */
    internal suspend fun resolveAudioStream(videoId: String): YouTubeAudioStream =
        resolveAudioStream(videoId = videoId, isPrefetch = false)

    internal suspend fun resolveAudioStream(videoId: String, isPrefetch: Boolean): YouTubeAudioStream = withContext(Dispatchers.IO) {
        require(videoId.isNotBlank()) { "Missing YouTube Music video id" }
        val startedAt = SystemClock.elapsedRealtime()
        logStage(videoId, "start")
        val now = System.currentTimeMillis()
        val authScope = sessionConfig.playbackAuthScope()

        streamCache.entries
            .asSequence()
            .filter { it.key.videoId == videoId && it.key.authScope == authScope }
            .sortedByDescending { it.value.cachedAtEpochMs }
            .firstOrNull()
            ?.let { entry ->
                val cached = entry.value
                val stream = cached.stream
                if (stream.isFresh(cached.cachedAtEpochMs, now)) {
                    lastResolvedStreams[resolutionKey(videoId, authScope)] = stream
                    logStreamEvent("cache-hit", stream)
                    return@withContext stream
                }
                streamCache.remove(entry.key, entry.value)
                lastResolvedStreams.remove(resolutionKey(videoId, authScope), stream)
                if (stream.expiresAtEpochMs == null || stream.expiresAtEpochMs - now > URL_EXPIRY_MARGIN_MS) {
                    reportPlaybackFailure(videoId, stream)
                }
                logStreamEvent("cache-rejected", stream)
            }

        if (sessionConfig.isMusicRateLimited()) {
            throw InnerTubeMusicApi.InnerTubeHttpException(429)
        }
        if (isPrefetch && !trafficGuard.shouldAllowLowPriorityWork()) {
            throw IOException("Background prefetch paused by traffic guard")
        }

        val requestKey = resolutionKey(videoId, authScope)
        val shared = activeStreamRequests.computeIfAbsent(requestKey) {
            lateinit var request: SharedStreamRequest
            val deferred = apiScope.async(start = CoroutineStart.LAZY) {
                try {
                    kotlinx.coroutines.withTimeout(STREAM_RESOLVE_TOTAL_TIMEOUT_MS) {
                        resolveAudioStreamInternal(videoId, authScope, startedAt, isPrefetch)
                    }
                } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                    throw IOException("Timed out resolving audio stream for $videoId", timeout)
                }
            }
            request = SharedStreamRequest(deferred, isPrefetch = isPrefetch)
            deferred.invokeOnCompletion {
                activeStreamRequests.remove(requestKey, request)
            }
            request
        }
        shared.waiters.incrementAndGet()
        shared.deferred.start()
        try {
            // Hard cap on one full resolution: without it a bad network could
            // chain every fallback stage into a 60-90s wait before the caller
            // ever got a chance to retry with fresh state.
            try {
                kotlinx.coroutines.withTimeoutOrNull(STREAM_RESOLVE_TOTAL_TIMEOUT_MS) {
                    shared.deferred.await()
                } ?: throw IOException("Timed out resolving audio stream for $videoId")
            } catch (err: Exception) {
                if (!isPrefetch && shared.isPrefetch && err !is kotlinx.coroutines.CancellationException && !sessionConfig.isMusicRateLimited() && ytAuth.connection.value.isConnected) {
                    // Background prefetch ran without auth escalation; retry once for explicit playback.
                    resolveAudioStreamInternal(videoId, authScope, SystemClock.elapsedRealtime(), isPrefetch = false)
                } else {
                    throw err
                }
            }
        } finally {
            shared.waiters.decrementAndGet()
            // Do not cancel the shared deferred when the last waiter leaves.
            // Prefetch is cancelled the moment the user taps that same track,
            // which used to abort a player response that had already arrived
            // and force a second 2s youtubei/player round trip. The request
            // lives on apiScope, writes the stream cache, and the next waiter
            // joins it via activeStreamRequests.
        }
    }

    /**
     * Download-only NewPipe extraction preferring the Opus (WebM) rendition, which
     * the download pipeline remuxes losslessly into a fully tagged .opus file.
     * No fallback to [resolveAudioStream]: the download path already tried it.
     */
    internal suspend fun resolveDownloadStream(videoId: String): YouTubeAudioStream = withContext(Dispatchers.IO) {
        require(videoId.isNotBlank()) { "Missing YouTube Music video id" }
        streamExtractor.resolveAudioStream(videoId, preferOpus = true)
    }

    /**
     * One youtubei/player POST. The client that served the previous song goes
     * first; the next client runs only if this one returns no direct URL.
     * Parallel hedges used to open VISIONOS, ANDROID_VR, and TVHTML5 together
     * and cancel the losers after the winner, which showed up as several
     * player requests and a cancellation immediately after a ~2s extract.
     */
    private suspend fun resolveDirectUrlFastPath(
        videoId: String,
        authScope: String,
        isPrefetch: Boolean = false,
    ): DirectFastPathResult {
        if (sessionConfig.isMusicRateLimited()) {
            noteAttempt("direct-fast=rate-limited")
            return DirectFastPathResult(stream = null, rateLimited = true)
        }
        // Cached-only visitor data: keep music.youtube.com and www.youtube.com slots isolated.
        val musicVisitor = trafficGuard.getMusicVisitorData() ?: sessionConfig.currentVisitorData()
        val webVisitor = trafficGuard.getWebVisitorData()
        val nowMs = System.currentTimeMillis()
        val ordered = DIRECT_FAST_CLIENT_ORDER
            .mapNotNull { name -> PLAYER_CLIENTS.firstOrNull { it.name == name } }
            .filter { nowMs >= (failedClientsUntil[clientFailureKey(videoId, it.key, authScope)] ?: 0L) }
            .sortedByDescending { it.name == lastSuccessfulClientName }
        if (ordered.isEmpty()) {
            noteAttempt("direct-fast=no-clients")
            return DirectFastPathResult(stream = null)
        }

        var sawLoginOrAgeRestriction = false
        val deadline = SystemClock.elapsedRealtime() + DIRECT_FAST_PATH_BUDGET_MS
        for (client in ordered) {
            if (sessionConfig.isMusicRateLimited()) {
                noteAttempt("direct-fast=rate-limited")
                return DirectFastPathResult(stream = null, rateLimited = true, loginRequired = sawLoginOrAgeRestriction)
            }
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0L) {
                noteAttempt("direct-fast=budget-exhausted")
                return DirectFastPathResult(stream = null, loginRequired = sawLoginOrAgeRestriction)
            }
            val clientVisitorData = if (client.name == "WEB_REMIX") musicVisitor else webVisitor
            var failed = false
            val stream = try {
                kotlinx.coroutines.withTimeoutOrNull(minOf(DIRECT_FAST_CLIENT_TIMEOUT_MS, remaining)) {
                    resolveDirectClientStream(
                        videoId = videoId,
                        client = client,
                        visitorData = clientVisitorData,
                        signatureTimestamp = null,
                        playerPoToken = null,
                        gvsPoToken = null,
                        authScope = authScope,
                        probeCandidates = !isPrefetch,
                        allowCipherFormats = false,
                        maxAttempts = 1,
                        allowAuth = false,
                    )
                }
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                failed = true
                if ((error as? InnerTubeMusicApi.InnerTubeHttpException)?.responseCode == 429 || sessionConfig.isMusicRateLimited()) {
                    noteAttempt("client=${client.name} outcome=rate-limited")
                    return DirectFastPathResult(stream = null, rateLimited = true, loginRequired = sawLoginOrAgeRestriction)
                }
                val msg = error.message.orEmpty()
                if (msg.contains("LOGIN_REQUIRED", ignoreCase = true) ||
                    msg.contains("sign in", ignoreCase = true) ||
                    msg.contains("confirm your age", ignoreCase = true) ||
                    msg.contains("age-restricted", ignoreCase = true)
                ) {
                    sawLoginOrAgeRestriction = true
                }
                failedClientsUntil[clientFailureKey(videoId, client.key, authScope)] =
                    System.currentTimeMillis() + CLIENT_COOLDOWN_MS
                if (lastSuccessfulClientName == client.name) {
                    lastSuccessfulClientName = null
                }
                noteAttempt("client=${client.name} outcome=error ${resolutionFailureDetail(error)}")
                null
            }
            if (stream != null) {
                noteAttempt("client=${client.name} outcome=probed-url itag=${stream.itag ?: -1}")
                lastSuccessfulClientName = client.name
                return DirectFastPathResult(stream = stream)
            }
            if (!failed) noteAttempt("client=${client.name} outcome=timeout")
        }
        noteAttempt("direct-fast=exhausted")
        return DirectFastPathResult(stream = null, loginRequired = sawLoginOrAgeRestriction)
    }

    private suspend fun resolveAudioStreamInternal(
        videoId: String,
        authScope: String,
        startedAt: Long,
        isPrefetch: Boolean = false,
    ): YouTubeAudioStream = kotlinx.coroutines.withContext(ResolutionAttemptLog()) {
        val now = System.currentTimeMillis()
        if (sessionConfig.isMusicRateLimited()) {
            noteAttempt("cooldown=active")
            logResolveAttempts(videoId, failed = true)
            throw InnerTubeMusicApi.InnerTubeHttpException(429)
        }

        // Sequential extraction: try direct fast-path first; only invoke InnerTubeX
        // if fast-path fails (and not rate-limited); only invoke NewPipe if InnerTubeX also fails.
        val fastResult = resolveDirectUrlFastPath(videoId, authScope, isPrefetch = isPrefetch)
        val fast = fastResult.stream
        if (fast != null) {
            cacheResolvedStream(fast, now)
            lastResolvedStreams[resolutionKey(videoId, authScope)] = fast
            logStreamEvent("direct-fast-resolved", fast)
            logStage(videoId, "direct-fast", startedAt)
            logResolveAttempts(videoId, failed = false)
            return@withContext fast
        }
        if (fastResult.rateLimited || sessionConfig.isMusicRateLimited()) {
            noteAttempt("fallback=skipped-rate-limited")
            logResolveAttempts(videoId, failed = true)
            throw InnerTubeMusicApi.InnerTubeHttpException(429)
        }

        val viaInnerTubeX = resolveViaInnerTubeX(
            videoId = videoId,
            authScope = authScope,
            isPrefetch = isPrefetch,
            allowAuthOnRetry = !isPrefetch && fastResult.loginRequired,
            now = now,
            startedAt = startedAt,
        )
        if (viaInnerTubeX != null) {
            logResolveAttempts(videoId, failed = false)
            return@withContext viaInnerTubeX
        }
        if (sessionConfig.isMusicRateLimited()) {
            noteAttempt("newpipe=skipped-rate-limited")
            logResolveAttempts(videoId, failed = true)
            throw InnerTubeMusicApi.InnerTubeHttpException(429)
        }

        val viaNewPipe = resolveViaNewPipe(
            videoId = videoId,
            authScope = authScope,
            isPrefetch = isPrefetch,
            now = now,
            startedAt = startedAt,
        )
        if (viaNewPipe != null) {
            logResolveAttempts(videoId, failed = false)
            return@withContext viaNewPipe
        }

        noteAttempt("fallback=exhausted")
        logResolveAttempts(videoId, failed = true)
        throw IOException("Unable to resolve a playable audio stream for $videoId")
    }

    private suspend fun resolveViaInnerTubeX(
        videoId: String,
        authScope: String,
        isPrefetch: Boolean,
        allowAuthOnRetry: Boolean,
        now: Long,
        startedAt: Long,
    ): YouTubeAudioStream? {
        if (sessionConfig.isMusicRateLimited()) return null
        suspend fun attempt(allowAuth: Boolean): YouTubeAudioStream? {
            var failed = false
            val candidate = try {
                kotlinx.coroutines.withTimeoutOrNull(INNERTUBEX_STAGE_TIMEOUT_MS) {
                    val visitorData = sessionConfig.ensureWebVisitorData()
                    innerTubeXExtractor.resolve(videoId, visitorData, authScope, allowAuth = allowAuth)
                }
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (failure: Throwable) {
                failed = true
                logClientFailure(videoId, "INNERTUBEX", failure)
                noteAttempt("client=INNERTUBEX outcome=error ${resolutionFailureDetail(failure)}")
                null
            }
            if (candidate == null) {
                if (!failed) noteAttempt("client=INNERTUBEX outcome=empty")
                return null
            }
            val compatible = candidate.isAdaptive || isCompatibleAudioCandidate(candidate)
            if (!compatible) {
                noteAttempt("client=INNERTUBEX outcome=incompatible itag=${candidate.itag ?: -1}")
                logStreamEvent("innertubex-rejected", candidate, detail = "compatible=false")
                innerTubeXExtractor.reportPlaybackFailure(
                    videoId = videoId,
                    authScope = authScope,
                    clientProfile = candidate.clientProfile,
                )
                return null
            }
            val playableOk = isPrefetch || probeStream(candidate, "innertubex-probe")
            if (!playableOk) {
                noteAttempt("client=INNERTUBEX outcome=probe-failed itag=${candidate.itag ?: -1}")
                logStreamEvent("innertubex-probe-failed", candidate)
                innerTubeXExtractor.reportPlaybackFailure(
                    videoId = videoId,
                    authScope = authScope,
                    clientProfile = candidate.clientProfile,
                )
                return null
            }
            cacheResolvedStream(candidate, now)
            lastResolvedStreams[resolutionKey(videoId, authScope)] = candidate
            logStreamEvent("resolved", candidate)
            logStage(videoId, "innertubex", startedAt)
            return candidate
        }

        attempt(allowAuth = false)?.let { return it }
        if (allowAuthOnRetry && !sessionConfig.isMusicRateLimited() && ytAuth.connection.value.isConnected) {
            return attempt(allowAuth = true)
        }
        return null
    }

    private suspend fun resolveViaNewPipe(
        videoId: String,
        authScope: String,
        isPrefetch: Boolean,
        now: Long,
        startedAt: Long,
    ): YouTubeAudioStream? {
        if (sessionConfig.isMusicRateLimited()) return null
        var failed = false
        val stream = try {
            kotlinx.coroutines.withTimeoutOrNull(NEWPIPE_FALLBACK_TIMEOUT_MS) {
                streamExtractor.resolveAudioStream(
                    videoId = videoId,
                    preferM4a = false,
                    preferOpus = true,
                    skipProbe = isPrefetch,
                )
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            failed = true
            logClientFailure(videoId, "NEWPIPE", failure)
            noteAttempt("client=NEWPIPE outcome=error ${resolutionFailureDetail(failure)}")
            null
        }
        if (stream != null) {
            noteAttempt("client=NEWPIPE outcome=accepted itag=${stream.itag ?: -1} mime=${stream.mimeType.orEmpty()}")
            cacheResolvedStream(stream, now)
            lastResolvedStreams[resolutionKey(videoId, authScope)] = stream
            logStreamEvent("resolved", stream)
            logStage(videoId, "newpipe", startedAt)
            return stream
        }
        if (!failed) noteAttempt("client=NEWPIPE outcome=empty")
        return null
    }

    private suspend fun resolveDirectClientStream(
        videoId: String,
        client: PlayerClient,
        visitorData: String?,
        signatureTimestamp: Int?,
        playerPoToken: String?,
        gvsPoToken: String?,
        authScope: String,
        probeCandidates: Boolean = true,
        allowCipherFormats: Boolean = true,
        maxAttempts: Int = MAX_PLAYER_REQUEST_ATTEMPTS,
        allowAuth: Boolean = false,
    ): YouTubeAudioStream {
        val body = buildJsonObject {
            put("context", buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", client.name)
                    put("clientVersion", client.version)
                    val (hl, gl) = sessionConfig.getEffectiveHlGl()
                    put("hl", hl)
                    put("gl", gl)
                    if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                    if (!client.osName.isNullOrBlank()) put("osName", client.osName)
                    if (!client.osVersion.isNullOrBlank()) put("osVersion", client.osVersion)
                    if (!client.deviceMake.isNullOrBlank()) put("deviceMake", client.deviceMake)
                    if (!client.deviceModel.isNullOrBlank()) put("deviceModel", client.deviceModel)
                    if (!client.androidSdkVersion.isNullOrBlank()) {
                        put("androidSdkVersion", client.androidSdkVersion)
                    }
                })
                if (!playerPoToken.isNullOrBlank()) {
                    put("serviceIntegrityDimensions", buildJsonObject {
                        put("poToken", playerPoToken)
                    })
                }
            })
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            if (signatureTimestamp != null) {
                put("playbackContext", buildJsonObject {
                    put("contentPlaybackContext", buildJsonObject {
                        put("signatureTimestamp", signatureTimestamp)
                    })
                })
            }
        }
        val playerApi = if (client.name == "WEB_REMIX") MUSIC_API else YOUTUBE_API
        val root = sessionConfig.post(
            url = "$playerApi/player?prettyPrint=false",
            body = body,
            clientName = client.name,
            clientVersion = client.version,
            userAgent = client.userAgent,
            authenticated = allowAuth && client.name == "WEB_REMIX" && ytAuth.connection.value.isConnected,
            origin = client.origin,
            referer = client.referer,
            visitorData = visitorData,
            maxAttempts = maxAttempts,
            // Whole-call cap (connect + read + body): the injected client's
            // 15s socket timeouts otherwise let one hung POST stall a hedged
            // racer for 30s+ across its two attempts.
            callTimeoutMs = PLAYER_REQUEST_CALL_TIMEOUT_MS,
        )
        val status = root.obj("playabilityStatus")
        val state = status?.string("status")
        if (state != "OK") {
            val reason = status?.string("reason").orEmpty()
            if (state == "UNPLAYABLE" && reason.isConfirmedUnavailableReason()) {
                throw ConfirmedUnplayableMediaException(reason.ifBlank { state.orEmpty() })
            }
            throw IOException(reason.ifBlank { "Player status ${state ?: "missing"}" })
        }

        val streaming = root.obj("streamingData")
        val streamRequestHeaders = client.streamRequestHeaders
        val responseExpiry = streaming?.string("expiresInSeconds")
            ?.toLongOrNull()
            ?.let { System.currentTimeMillis() + it.coerceAtLeast(1L) * 1_000L }
        val formats = buildList {
            streaming?.array("formats").orEmpty().forEach { add(it to false) }
            streaming?.array("adaptiveFormats").orEmpty().forEach { add(it to true) }
        }
        val candidates = formats.mapNotNull { (element, isAdaptive) ->
                val format = element as? JsonObject ?: return@mapNotNull null
                val url = format.string("url")
                    ?: if (allowCipherFormats) {
                        (format.string("signatureCipher") ?: format.string("cipher"))
                            ?.let { streamExtractor.decipherStreamUrl(videoId, it) }
                    } else {
                        null
                    }
                    ?: return@mapNotNull null
                val mime = format.string("mimeType")
                if (mime?.startsWith("audio/") != true) return@mapNotNull null
                val finalUrl = appendPoToken(url, gvsPoToken)
                YouTubeAudioStream(
                    videoId = videoId,
                    url = finalUrl,
                    itag = format.int("itag"),
                    mimeType = mime.substringBefore(';'),
                    codec = extractCodec(mime),
                    bitrate = format.int("bitrate") ?: 0,
                    sampleRateHz = format.string("audioSampleRate")?.toIntOrNull(),
                    durationMs = format.string("approxDurationMs")?.toLongOrNull(),
                    contentLength = format.string("contentLength")?.toLongOrNull(),
                    isAdaptive = isAdaptive,
                    clientProfile = client.key,
                    authScope = authScope,
                    requestHeaders = streamRequestHeaders,
                    expiresAtEpochMs = listOfNotNull(streamExpiryEpochMs(finalUrl), responseExpiry).minOrNull()
                        ?: System.currentTimeMillis() + UNKNOWN_STREAM_EXPIRY_TTL_MS,
                )
            }
            .filter(::isCompatibleAudioCandidate)
            // IOS-app formats only serve bounded-Range requests and 403 the
            // open-ended opens ExoPlayer (and plain probes) use — never play
            // them, on any path.
            .filter { !it.clientProfile.startsWith("IOS@") }
            .sortedWith(
                compareByDescending<YouTubeAudioStream> { it.isAdaptive }
                    .thenByDescending { it.codec?.contains("opus", ignoreCase = true) == true || it.mimeType?.contains("webm") == true || it.itag == 251 }
                    .thenByDescending { it.bitrate },
            )
        // Direct fast path: no probeCandidates. Stage 2 still probes defensively for cipher clients.
        if (!probeCandidates) {
            return candidates.firstOrNull()
                ?: throw IOException("${client.key} returned no usable audio URL")
        }
        for (candidate in candidates.take(MAX_FORMAT_PROBES_PER_CLIENT)) {
            if (probeStream(candidate, "client-probe")) return candidate
        }
        throw IOException("${client.key} returned no usable audio URL")
    }

    private fun cacheResolvedStream(stream: YouTubeAudioStream, cachedAt: Long) {
        streamCache[StreamCacheKey.from(stream)] = CachedStream(cachedAt, stream)
        pruneStreamCache()
    }

    private suspend fun probeStream(
        stream: YouTubeAudioStream,
        stage: String,
        retry: Int = 0,
    ): Boolean {
        val now = System.currentTimeMillis()
        if (stream.expiresAtEpochMs != null && stream.expiresAtEpochMs - now <= URL_EXPIRY_MARGIN_MS) {
            logStreamEvent(stage, stream, retry = retry, detail = "expired=true")
            noteAttempt("probe stage=$stage client=${stream.clientProfile} itag=${stream.itag ?: -1} outcome=expired")
            return false
        }
        val isHls = stream.mimeType?.contains("mpegurl", true) == true ||
            stream.url.substringBefore('?').endsWith(".m3u8", true) ||
            stream.codec?.equals("hls", true) == true
        val requestBuilder = Request.Builder()
            .url(stream.url)
            .header("Accept-Encoding", "identity")
            .apply {
                if (!isHls) header("Range", "bytes=0-1")
                stream.requestHeaders.forEach { (name, value) -> header(name, value) }
            }
        val request = requestBuilder.build()
        val call = http.newCall(request)
        call.timeout().timeout(STREAM_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        return try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        val valid = try {
                            response.use {
                                val contentType = it.header("Content-Type").orEmpty().lowercase()
                                val validType = !contentType.contains("text/html") &&
                                    !contentType.contains("application/json") &&
                                    !contentType.contains("text/plain")
                                val ok = (it.code == 200 || it.code == 206) &&
                                    validType && it.body?.source()?.request(1L) == true
                                logStreamEvent(
                                    stage = stage,
                                    stream = stream,
                                    httpStatus = it.code,
                                    retry = retry,
                                    detail = "valid=$ok type=${contentType.substringBefore(';').take(40)}",
                                )
                                ok
                            }
                        } catch (_: Throwable) {
                            false
                        }
                        if (continuation.isActive) continuation.resume(valid)
                    }
                })
            }.also { valid ->
                noteAttempt("probe stage=$stage client=${stream.clientProfile} itag=${stream.itag ?: -1} valid=$valid")
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            logStreamEvent(stage, stream, retry = retry, detail = "error=${error::class.java.simpleName}")
            noteAttempt(
                "probe stage=$stage client=${stream.clientProfile} itag=${stream.itag ?: -1} " +
                    resolutionFailureDetail(error),
            )
            false
        }
    }

    private fun YouTubeAudioStream.isFresh(cachedAt: Long, now: Long): Boolean =
        now - cachedAt < STREAM_TTL_MS &&
            (expiresAtEpochMs == null || expiresAtEpochMs - now > URL_EXPIRY_MARGIN_MS)

    private fun appendPoToken(url: String, token: String?): String {
        if (token.isNullOrBlank()) return url
        val parsed = url.toHttpUrlOrNull() ?: return url
        if (parsed.queryParameter("pot") != null) return url
        val fragmentIndex = url.indexOf('#').takeIf { it >= 0 } ?: url.length
        val base = url.substring(0, fragmentIndex)
        val fragment = url.substring(fragmentIndex)
        val separator = when {
            base.endsWith('?') || base.endsWith('&') -> ""
            '?' in base -> "&"
            else -> "?"
        }
        return "$base${separator}${Uri.encode("pot")}=${Uri.encode(token)}$fragment"
    }

    private fun streamExpiryEpochMs(url: String): Long? {
        val parsed = url.toHttpUrlOrNull()
        val queryExpire = parsed?.queryParameter("expire")?.toLongOrNull()
        if (queryExpire != null) return queryExpire * 1_000L
        val pathExpire = Regex("""/expire/(\d+)""")
            .find(parsed?.encodedPath ?: url)
            ?.groupValues
            ?.getOrNull(1)
            ?.toLongOrNull()
        return pathExpire?.times(1_000L)
    }

    private fun clientFailureKey(videoId: String, clientKey: String, authScope: String): String =
        "$videoId|$clientKey|$authScope"

    private fun resolutionKey(videoId: String, authScope: String): String = "$videoId|$authScope"


    private fun extractCodec(mimeType: String): String? = CODEC_PATTERN
        .find(mimeType)
        ?.groupValues
        ?.getOrNull(1)
        ?.substringBefore(',')
        ?.trim()

    private fun isCompatibleAudioCandidate(stream: YouTubeAudioStream): Boolean {
        val mime = stream.mimeType.orEmpty().lowercase()
        val codec = stream.codec.orEmpty().lowercase()
        return when {
            mime == "audio/webm" -> codec.isBlank() || codec.contains("opus") || codec.contains("vorbis")
            mime == "audio/mp4" || mime == "audio/m4a" -> codec.isBlank() || codec.contains("mp4a") || codec.contains("aac")
            mime == "audio/ogg" -> codec.isBlank() || codec.contains("opus") || codec.contains("vorbis")
            mime == "audio/mpeg" -> true
            else -> false
        }
    }

    private fun logStreamEvent(
        stage: String,
        stream: YouTubeAudioStream,
        httpStatus: Int? = null,
        retry: Int = 0,
        detail: String? = null,
    ) {
        android.util.Log.i(STREAM_LOG_TAG, "[YOUTUBE] stage=$stage videoId=${stream.videoId} client=${stream.clientProfile} status=$httpStatus retry=$retry detail=$detail")
        val now = System.currentTimeMillis()
        val expiryState = when {
            stream.expiresAtEpochMs == null -> "unknown"
            stream.expiresAtEpochMs <= now -> "expired"
            else -> "fresh"
        }
        android.util.Log.d(
            STREAM_LOG_TAG,
            "stage=$stage videoId=${stream.videoId} client=${stream.clientProfile} " +
                "itag=${stream.itag ?: -1} mime=${stream.mimeType.orEmpty()} " +
                "expiry=$expiryState retry=$retry http=${httpStatus ?: 0} ${detail?.take(80).orEmpty()}",
        )
    }

    private suspend fun noteAttempt(entry: String) {
        currentCoroutineContext()[ResolutionAttemptLog]?.record(entry)
    }

    private suspend fun logResolveAttempts(videoId: String, failed: Boolean) {
        val summary = currentCoroutineContext()[ResolutionAttemptLog]?.summary() ?: "none"
        android.util.Log.i(
            STREAM_LOG_TAG,
            "[YOUTUBE] id=$videoId resolve=${if (failed) "failed" else "ok"} $summary",
        )
    }

    private fun logStage(videoId: String, stage: String, startedAt: Long? = null) {
        val elapsed = startedAt?.let { SystemClock.elapsedRealtime() - it }
        android.util.Log.i(STREAM_LOG_TAG, "[YOUTUBE] id=$videoId stage=$stage" + (elapsed?.let { " +${it}ms" } ?: ""))
    }

    private fun logClientFailure(videoId: String, client: String, error: Throwable?) {
        val status = generateSequence(error) { it.cause }
            .filterIsInstance<InnerTubeMusicApi.InnerTubeHttpException>()
            .firstOrNull()
            ?.responseCode ?: 0
        android.util.Log.d(
            STREAM_LOG_TAG,
            "stage=client-resolve-failed videoId=$videoId client=$client itag=-1 " +
                "mime=unknown expiry=unknown retry=0 http=$status error=${error?.javaClass?.simpleName.orEmpty()}",
        )
    }

    private fun Throwable.confirmedUnavailableReasonOrNull(): String? {
        val causes = generateSequence(this) { it.cause }.take(10).toList()
        causes.filterIsInstance<ConfirmedUnplayableMediaException>()
            .firstOrNull()
            ?.message
            ?.takeIf(String::isNotBlank)
            ?.let { return it }
        return causes.firstNotNullOfOrNull { cause ->
            cause.message?.takeIf { it.isConfirmedUnavailableReason() }
        }
    }

    private fun String.isConfirmedUnavailableReason(): Boolean {
        val reason = lowercase()
        return CONFIRMED_UNAVAILABLE_REASONS.any(reason::contains)
    }

    /** Keeps the stream cache from growing without bound over long sessions:
     *  drops expired entries first, then trims the oldest inserts. */
    private fun pruneStreamCache() {
        val now = System.currentTimeMillis()
        if (failedClientsUntil.size > 64) {
            failedClientsUntil.entries.removeIf { it.value <= now }
        }
        if (lastResolvedStreams.size > MAX_LAST_RESOLVED_ENTRIES) {
            lastResolvedStreams.entries.removeIf { (_, stream) ->
                stream.expiresAtEpochMs?.let { exp -> exp - now <= URL_EXPIRY_MARGIN_MS } ?: false
            }
            if (lastResolvedStreams.size > MAX_LAST_RESOLVED_ENTRIES) {
                lastResolvedStreams.entries
                    .sortedBy { it.value.expiresAtEpochMs ?: Long.MAX_VALUE }
                    .take(lastResolvedStreams.size - MAX_LAST_RESOLVED_ENTRIES)
                    .forEach { lastResolvedStreams.remove(it.key, it.value) }
            }
        }
        if (streamCache.size <= MAX_STREAM_CACHE_ENTRIES) return
        streamCache.entries.removeIf { !it.value.stream.isFresh(it.value.cachedAtEpochMs, now) }
        if (streamCache.size > MAX_STREAM_CACHE_ENTRIES) {
            streamCache.entries
                .sortedBy { it.value.cachedAtEpochMs }
                .take(streamCache.size - MAX_STREAM_CACHE_ENTRIES)
                .forEach { streamCache.remove(it.key, it.value) }
        }
    }

    private companion object {
        const val MAX_LAST_RESOLVED_ENTRIES = 64
        const val DIRECT_FAST_CLIENT_TIMEOUT_MS = 2_500L
        const val DIRECT_FAST_PATH_BUDGET_MS = 4_000L
        const val PLAYER_REQUEST_CALL_TIMEOUT_MS = 6_000L
        const val STREAM_RESOLVE_TOTAL_TIMEOUT_MS = 12_000L
        const val INNERTUBEX_STAGE_TIMEOUT_MS = 4_000L
        const val NEWPIPE_FALLBACK_TIMEOUT_MS = 6_000L
        const val MAX_FORMAT_PROBES_PER_CLIENT = 2
        const val MAX_PLAYER_REQUEST_ATTEMPTS = 2
        const val STREAM_PROBE_TIMEOUT_MS = 4_000L
        const val URL_EXPIRY_MARGIN_MS = 2 * 60 * 1000L
        const val UNKNOWN_STREAM_EXPIRY_TTL_MS = 5 * 60 * 1000L
        val CONFIRMED_UNAVAILABLE_REASONS = listOf(
            "video has been removed",
            "video has been deleted",
            "video was removed",
            "video was deleted",
            "this video is private",
            "this is a private video",
            "not available in your country",
            "blocked in your country",
            "copyright claim",
        )
        const val CLIENT_COOLDOWN_MS = 60_000L
        const val MAX_STREAM_CACHE_ENTRIES = 64
        const val STREAM_TTL_MS = 4 * 60 * 60 * 1000L
        const val NEWPIPE_SOURCE = InnerTubeConfig.NEWPIPE_SOURCE
        const val ANONYMOUS_AUTH_SCOPE = InnerTubeConfig.ANONYMOUS_AUTH_SCOPE
        const val STREAM_LOG_TAG = InnerTubeConfig.STREAM_LOG_TAG
        const val MUSIC_API = InnerTubeConfig.MUSIC_API
        const val YOUTUBE_API = InnerTubeConfig.YOUTUBE_API
        val DIRECT_FAST_CLIENT_ORDER = InnerTubeConfig.DIRECT_FAST_CLIENT_ORDER
        val PLAYER_CLIENTS = InnerTubeConfig.PLAYER_CLIENTS
        val CODEC_PATTERN = Regex("""codecs?=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    }
}
