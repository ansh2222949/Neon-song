package com.neonsong.app.data.music

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private const val AUTO_MAX_VIDEO_HEIGHT = 720

/**
 * Resolves the signed/ciphered YouTube media URLs that raw InnerTube player
 * responses no longer reliably expose. Extraction happens locally; no proxy
 * or account is used.
 */
@Singleton
class YouTubeStreamExtractor @Inject constructor(
    private val http: OkHttpClient,
) {
    private val downloader = OkHttpNewPipeDownloader(http)

    fun invalidateCache(@Suppress("UNUSED_PARAMETER") videoId: String) = Unit

    suspend fun resolveAudioStream(
        videoId: String,
        preferM4a: Boolean = false,
        preferOpus: Boolean = false,
    ): YouTubeAudioStream = resolveAudioStream(
        videoId = videoId,
        preferM4a = preferM4a,
        preferOpus = preferOpus,
        skipProbe = false,
    )

    suspend fun resolveAudioStream(
        videoId: String,
        preferM4a: Boolean,
        preferOpus: Boolean,
        skipProbe: Boolean,
    ): YouTubeAudioStream = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        initialize()
        val info = try {
            StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            throw IOException("YouTube stream extraction failed for $videoId", error)
        }
        val ordered = info.audioStreams.sortedWith(
            compareBy<org.schabi.newpipe.extractor.stream.AudioStream> { audioPreference(it, preferM4a, preferOpus) }
                .thenByDescending { maxOf(it.averageBitrate, it.bitrate) },
        )
        if (ordered.isEmpty()) throw IOException("YouTube returned no playable audio stream for $videoId")
        val candidates = ordered.map { stream ->
            stream.toYouTubeAudioStream(videoId, info.duration, now)
        }
        if (skipProbe) {
            return@withContext candidates.first()
        }
        val playable = selectProbedCandidate(
            candidates = candidates,
            urlOf = { it.url },
            probe = ::probePlayable,
            limit = MAX_PROBED_AUDIO_STREAMS,
        )
        if (playable != null) return@withContext playable
        invalidatePlayerState(videoId)
        throw IOException("YouTube audio URLs were rejected for $videoId")
    }

    suspend fun resolveVideoStreamBundle(
        videoId: String,
    ): SyncedVideoStreamBundle = resolveVideoStreamBundle(videoId = videoId, skipProbe = false)

    suspend fun resolveVideoStreamBundle(
        videoId: String,
        skipProbe: Boolean,
    ): SyncedVideoStreamBundle = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        initialize()
        val info = try {
            StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            throw IOException("YouTube video stream extraction failed for $videoId", error)
        }
        val videoOnlyIds = info.videoOnlyStreams.map { it.content }.toSet()
        val allVideoStreams = buildList {
            addAll(info.videoOnlyStreams)
            addAll(info.videoStreams)
        }
        val validStreams = allVideoStreams.filter { stream ->
            stream.content.isNotBlank() && (
                stream.format?.mimeType?.contains("mp4", ignoreCase = true) == true ||
                stream.format?.mimeType?.contains("webm", ignoreCase = true) == true
            )
        }
        if (validStreams.isEmpty()) {
            throw IOException("YouTube returned no playable video streams for $videoId")
        }

        // Keep streams through 4K available. Prefer video-only AVC1/H.264 MP4,
        // then 30 fps over 60 fps so Auto favors smooth playback at full detail.
        val streamsByHeight = validStreams
            .map { stream ->
                val h = parseResolutionHeight(stream.resolution, stream.height)
                h to stream
            }
            .filter { it.first in 144..2160 }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, streams) ->
                streams.maxWithOrNull(
                    compareBy<org.schabi.newpipe.extractor.stream.VideoStream> {
                        // Prefer video-only streams (avoids wasting bandwidth on redundant audio)
                        if (it.content in videoOnlyIds) 1 else 0
                    }.thenBy {
                        // Prefer AVC1/H.264 MP4 for broad hardware decoding compatibility
                        val isAvc = it.codec?.contains("avc", ignoreCase = true) == true ||
                            it.format?.mimeType?.contains("mp4", ignoreCase = true) == true
                        if (isAvc) 1 else 0
                    }.thenBy {
                        // Auto favors the lighter 30 FPS stream; 60 FPS variants
                        // remain available when they are the only option at a height.
                        val is60 = runCatching { it.fps >= 50 }.getOrDefault(false) ||
                            it.resolution.orEmpty().contains("60")
                        if (is60) 0 else 1
                    }.thenBy { it.bitrate }
                )!!
            }

        val availableStreams = coroutineScope {
            streamsByHeight.keys.sortedDescending().map { height ->
                async(Dispatchers.Default) {
                    val raw = streamsByHeight[height]!!
                    raw.toYouTubeVideoStream(videoId, info.duration, now, hasAudio = raw.content !in videoOnlyIds)
                }
            }.awaitAll()
        }
        val muxedCastStreams = coroutineScope {
            info.videoStreams
                .filter { stream ->
                    stream.content.isNotBlank() && (
                        stream.format?.mimeType?.contains("mp4", ignoreCase = true) == true ||
                            stream.format?.mimeType?.contains("webm", ignoreCase = true) == true
                        )
                }
                .map { stream ->
                    async(Dispatchers.Default) {
                        stream.toYouTubeVideoStream(videoId, info.duration, now, hasAudio = true)
                    }
                }
                .awaitAll()
                .sortedWith(
                    compareByDescending<YouTubeVideoStream> { it.height ?: 0 }
                        .thenByDescending { if (it.codecLabel == "H.264" || it.mimeType?.contains("mp4", ignoreCase = true) == true) 1 else 0 }
                        .thenByDescending { it.bitrate ?: 0 },
                )
        }
        val resolvedHlsUrl = runCatching { info.hlsUrl }.getOrNull()?.takeIf { it.isNotBlank() }
        if (availableStreams.isEmpty()) {
            throw IOException("YouTube returned no valid video stream resolutions for $videoId")
        }

        // Auto balances sharpness with reliable decoding on phones. Higher
        // resolutions remain available in the quality picker for manual use.
        val defaultCandidates = availableStreams.filter { (it.height ?: 0) <= AUTO_MAX_VIDEO_HEIGHT }
            .ifEmpty { availableStreams }

        val selectedDefault = defaultCandidates.first()
        val playableDefault = if (skipProbe) {
            selectedDefault
        } else {
            val probeOk = probePlayableVideo(selectedDefault)
            if (!probeOk) {
                invalidatePlayerState(videoId)
                throw IOException("YouTube video URLs failed playback probe for $videoId")
            }
            selectedDefault
        }

        val storyboard = selectBestStoryboard(info.previewFrames)
        val chapterIntroMs = detectChapterIntroOffsetMs(info.streamSegments, info.duration)
        val uploaderChannelId = extractChannelIdFromUrl(info.uploaderUrl)

        SyncedVideoStreamBundle(
            videoId = videoId,
            defaultStream = playableDefault,
            availableStreams = availableStreams,
            videoTitle = info.name?.takeIf(String::isNotBlank),
            uploaderName = info.uploaderName?.takeIf(String::isNotBlank),
            isShortForm = info.isShortFormContent || (info.duration in 1L..65L),
            isUploaderVerified = runCatching { info.isUploaderVerified }.getOrDefault(false),
            uploaderChannelId = uploaderChannelId,
            storyboard = storyboard,
            detectedIntroOffsetMs = chapterIntroMs,
            muxedCastStreams = muxedCastStreams,
            hlsUrl = resolvedHlsUrl,
        )
    }

    private fun selectBestStoryboard(framesets: List<org.schabi.newpipe.extractor.stream.Frameset>?): StoryboardFramesetInfo? {
        if (framesets.isNullOrEmpty()) return null
        val chosen = framesets
            .filter { it.urls.isNotEmpty() && it.totalCount >= 2 && it.frameWidth > 0 && it.frameHeight > 0 }
            .sortedBy { kotlin.math.abs(it.frameWidth - 120) }
            .firstOrNull() ?: return null
        return StoryboardFramesetInfo(
            urls = chosen.urls,
            totalCount = chosen.totalCount,
            framesPerPageX = chosen.framesPerPageX,
            framesPerPageY = chosen.framesPerPageY,
            frameWidth = chosen.frameWidth,
            frameHeight = chosen.frameHeight,
            durationPerFrameMs = chosen.durationPerFrame,
        )
    }

    private fun detectChapterIntroOffsetMs(
        segments: List<org.schabi.newpipe.extractor.stream.StreamSegment>?,
        durationSec: Long,
    ): Long? {
        if (segments.isNullOrEmpty() || segments.size < 2) return null
        val first = segments[0]
        val second = segments[1]
        if (first.startTimeSeconds > 2) return null
        val secondStart = second.startTimeSeconds
        if (secondStart !in 2..90) return null
        if (durationSec > 0L && secondStart >= durationSec - 15L) return null

        val introMarkers = listOf("intro", "opening", "dialogue", "prologue", "skit", "prelude", "story", "scene")
        val songMarkers = listOf("song", "music", "track", "chorus", "verse", "start", "main")
        val firstTitle = first.title.orEmpty().lowercase()
        val secondTitle = second.title.orEmpty().lowercase()
        val looksLikeIntroChapter = introMarkers.any { firstTitle.contains(it) } ||
            songMarkers.any { secondTitle.contains(it) }
        return if (looksLikeIntroChapter) secondStart * 1_000L else null
    }

    private fun extractChannelIdFromUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return Regex("""/channel/(UC[a-zA-Z0-9_-]+)""").find(url)?.groupValues?.getOrNull(1)
    }

    suspend fun resolveVideoStream(
        videoId: String,
    ): YouTubeVideoStream = resolveVideoStreamBundle(videoId).defaultStream

    private fun parseResolutionHeight(resolution: String?, height: Int): Int {
        if (height > 0) return height
        return resolution.orEmpty().substringBefore('p').filter { it.isDigit() }.toIntOrNull() ?: 0
    }

    private fun probePlayableVideo(stream: YouTubeVideoStream): Boolean {
        val request = playbackProbeRequest(stream.url, stream.requestHeaders)
        val call = http.newCall(request)
        call.timeout().timeout(PROBE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        return try {
            call.execute().use { response ->
                acceptsPlaybackProbe(response.code, response.header("Content-Type").orEmpty())
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            false
        }
    }

    private fun org.schabi.newpipe.extractor.stream.VideoStream.toYouTubeVideoStream(
        videoId: String,
        durationSeconds: Long,
        now: Long,
        hasAudio: Boolean = false,
    ): YouTubeVideoStream {
        val streamUrl = deobfuscateThrottlingParameter(videoId, content)
        val rawBitrate = bitrate
        val normalizedBitrate = when {
            rawBitrate in 1..9_999 -> rawBitrate * 1_000
            rawBitrate > 0 -> rawBitrate
            else -> null
        }
        return YouTubeVideoStream(
            videoId = videoId,
            url = streamUrl,
            itag = itag.takeIf { it >= 0 },
            mimeType = format?.mimeType,
            codec = codec?.takeIf(String::isNotBlank),
            resolution = resolution,
            width = width.takeIf { it > 0 },
            height = height.takeIf { it > 0 },
            fps = runCatching { fps }.getOrNull()?.takeIf { it > 0 },
            bitrate = normalizedBitrate,
            durationMs = itagItem?.approxDurationMs?.takeIf { it > 0 }
                ?: durationSeconds.takeIf { it > 0 }?.times(1_000L),
            requestHeaders = resolveYouTubeStreamHeaders(
                url = streamUrl,
                refererVideoId = videoId,
            ),
            expiresAtEpochMs = extractStreamExpiryEpochMs(streamUrl)
                ?: (now + UNKNOWN_EXPIRY_TTL_MS),
            hasAudio = hasAudio,
        )
    }

    private fun extractStreamExpiryEpochMs(url: String): Long? {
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

    private fun org.schabi.newpipe.extractor.stream.AudioStream.toYouTubeAudioStream(
        videoId: String,
        durationSeconds: Long,
        now: Long,
    ): YouTubeAudioStream {
        val reportedBitrate = maxOf(averageBitrate, bitrate)
        return YouTubeAudioStream(
            videoId = videoId,
            url = content,
            itag = itag.takeIf { it >= 0 },
            mimeType = format?.mimeType,
            codec = codec?.takeIf(String::isNotBlank),
            // NewPipe reports kbps while raw InnerTube formats report bps;
            // normalize both providers to bps for one truthful UI value.
            bitrate = if (reportedBitrate in 1..9_999) reportedBitrate * 1_000 else reportedBitrate,
            sampleRateHz = itagItem?.sampleRate?.takeIf { it > 0 },
            durationMs = itagItem?.approxDurationMs?.takeIf { it > 0 }
                ?: durationSeconds.takeIf { it > 0 }?.times(1_000L),
            contentLength = itagItem?.contentLength?.takeIf { it > 0 },
            isAdaptive = true,
            clientProfile = NEWPIPE_CLIENT_PROFILE,
            authScope = ANONYMOUS_AUTH_SCOPE,
            requestHeaders = resolveYouTubeStreamHeaders(
                url = content,
                refererVideoId = videoId,
            ),
            expiresAtEpochMs = extractStreamExpiryEpochMs(content)
                ?: (now + UNKNOWN_EXPIRY_TTL_MS),
        )
    }

    private fun audioPreference(
        stream: org.schabi.newpipe.extractor.stream.AudioStream,
        preferM4a: Boolean,
        preferOpus: Boolean,
    ): Int {
        val mime = stream.format?.mimeType.orEmpty().lowercase()
        val opus = mime.contains("webm") || stream.codec?.contains("opus", ignoreCase = true) == true
        val m4a = mime.contains("mp4") || mime.contains("m4a")
        return when {
            preferOpus && opus -> 0
            preferM4a && m4a -> 0
            stream.itag == 251 || opus -> 1
            stream.itag == 140 || m4a -> 2
            else -> 3
        }
    }

    /**
     * Opens the URL the way ExoPlayer does: no two-byte range. A 206 for
     * `bytes=0-1` is not evidence the player can read the stream. The body
     * is closed as soon as the status line is known.
     */
    private fun probePlayable(stream: YouTubeAudioStream): Boolean {
        val request = playbackProbeRequest(stream.url, stream.requestHeaders)
        val call = http.newCall(request)
        call.timeout().timeout(PROBE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        return try {
            call.execute().use { response ->
                acceptsPlaybackProbe(response.code, response.header("Content-Type").orEmpty())
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            false
        }
    }

    suspend fun getSignatureTimestamp(videoId: String): Int? = withContext(Dispatchers.IO) {
        initialize()
        try {
            YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    fun decipherStreamUrl(videoId: String, signatureCipher: String): String? {
        initialize()
        val parameters = "https://cipher.invalid/?$signatureCipher".toHttpUrlOrNull() ?: return null
        var resolvedUrl = parameters.queryParameter("url") ?: return null
        val encryptedSignature = parameters.queryParameter("s")
        if (!encryptedSignature.isNullOrBlank()) {
            val signature = runCatching {
                YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, encryptedSignature)
            }.getOrNull() ?: return null
            if (resolvedUrl.toHttpUrlOrNull() == null) return null
            resolvedUrl = appendQueryParameterPreservingUrl(
                url = resolvedUrl,
                name = parameters.queryParameter("sp") ?: "signature",
                value = signature,
            )
        }
        return runCatching {
            YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, resolvedUrl)
        }.getOrDefault(resolvedUrl)
    }

    fun deobfuscateThrottlingParameter(videoId: String, url: String): String {
        initialize()
        return runCatching {
            YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, url)
        }.getOrDefault(url)
    }

    /** A rejected signed URL usually means NewPipe's cached player script is
     * stale. Clear that state locally so playback can recover without an app
     * force-stop. */
    fun invalidatePlayerState(videoId: String) {
        invalidateCache(videoId)
        runCatching { YoutubeJavaScriptPlayerManager.clearAllCaches() }
    }

    fun preWarm() {
        initialize()
    }

    private fun appendQueryParameterPreservingUrl(url: String, name: String, value: String): String {
        val fragmentIndex = url.indexOf('#').takeIf { it >= 0 } ?: url.length
        val base = url.substring(0, fragmentIndex)
        val fragment = url.substring(fragmentIndex)
        val separator = when {
            base.endsWith('?') || base.endsWith('&') -> ""
            '?' in base -> "&"
            else -> "?"
        }
        return "$base$separator${Uri.encode(name)}=${Uri.encode(value)}$fragment"
    }

    private fun initialize() {
        NewPipeInitializer.ensureInitialized(downloaderFactory = { downloader })
    }

    companion object {
        private const val UNKNOWN_EXPIRY_TTL_MS = 5 * 60 * 1000L
        private const val MAX_PROBED_AUDIO_STREAMS = 1
        private const val PROBE_TIMEOUT_MS = 3_000L
        private const val NEWPIPE_CLIENT_PROFILE = "NEWPIPE"
        private const val ANONYMOUS_AUTH_SCOPE = "anonymous"
    }
}

internal const val YOUTUBE_ORIGIN = "https://www.youtube.com"
internal const val YOUTUBE_ANDROID_STREAM_USER_AGENT =
    "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip"
internal const val YOUTUBE_ANDROID_VR_STREAM_USER_AGENT =
    "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
internal const val YOUTUBE_IOS_STREAM_USER_AGENT =
    "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2;)"

internal fun resolveYouTubeStreamHeaders(
    url: String,
    existingHeaders: Map<String, String> = emptyMap(),
    refererVideoId: String? = null,
): Map<String, String> {
    val parsed = url.toHttpUrlOrNull()
    val clientParam = parsed?.queryParameter("c")?.uppercase().orEmpty()
    val isAndroidVrClient = clientParam == "ANDROID_VR" ||
        url.contains("c=ANDROID_VR", ignoreCase = true)
    val isAndroidClient = !isAndroidVrClient && (
        clientParam.startsWith("ANDROID") || url.contains("c=ANDROID", ignoreCase = true)
    )
    val isIosClient = clientParam.startsWith("IOS") ||
        clientParam == "VISIONOS" ||
        url.contains("c=IOS", ignoreCase = true)
    val existingUserAgent = existingHeaders.entries
        .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
        ?.value
        ?.takeIf(String::isNotBlank)
    return buildMap {
        existingHeaders.forEach { (key, value) ->
            if (key.equals("User-Agent", ignoreCase = true)) {
                return@forEach
            }
            if (key.startsWith("X-YouTube-Client-", ignoreCase = true) ||
                key.equals("X-Goog-Visitor-Id", ignoreCase = true) ||
                key.equals("Cookie", ignoreCase = true) ||
                key.equals("Authorization", ignoreCase = true)
            ) {
                return@forEach
            }
            put(key, value)
        }
        when {
            isAndroidVrClient -> put(
                "User-Agent",
                existingUserAgent ?: YOUTUBE_ANDROID_VR_STREAM_USER_AGENT,
            )
            isAndroidClient -> put(
                "User-Agent",
                existingUserAgent ?: YOUTUBE_ANDROID_STREAM_USER_AGENT,
            )
            isIosClient -> put(
                "User-Agent",
                existingUserAgent ?: YOUTUBE_IOS_STREAM_USER_AGENT,
            )
            else -> {
                put("User-Agent", existingUserAgent ?: YOUTUBE_WEB_USER_AGENT)
                if (keys.none { it.equals("Origin", ignoreCase = true) }) put("Origin", YOUTUBE_ORIGIN)
                if (keys.none { it.equals("Referer", ignoreCase = true) }) {
                    put(
                        "Referer",
                        refererVideoId?.takeIf { it.isNotBlank() }?.let { "$YOUTUBE_ORIGIN/watch?v=$it" }
                            ?: "$YOUTUBE_ORIGIN/",
                    )
                }
            }
        }
    }
}

/** Bounded Range probe (`0-65535`) matching ExoPlayer chunk requests instead of open-ended or 2-byte fetches. */
internal fun playbackProbeRequest(url: String, headers: Map<String, String>): okhttp3.Request {
    val isHls = url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
    val sanitizedHeaders = resolveYouTubeStreamHeaders(url, headers)
    return okhttp3.Request.Builder()
        .url(url)
        .header("Accept", "*/*")
        .header("Accept-Encoding", "identity")
        .apply {
            if (!isHls) header("Range", "bytes=0-65535")
            sanitizedHeaders.forEach { (name, value) -> header(name, value) }
        }
        .build()
}

/** HTTP 403 and 410 are not playable. A tiny 206 is only accepted when the open itself succeeded. */
internal fun acceptsPlaybackProbe(code: Int, contentType: String): Boolean {
    if (code == 403 || code == 410) return false
    val type = contentType.lowercase()
    val playableType = !type.contains("text/html") &&
        !type.contains("application/json") &&
        !type.contains("text/plain")
    return (code == 200 || code == 206) && playableType
}

/**
 * Probes at most [limit] distinct URLs. A failed candidate is not retried.
 * [probe] may throw [kotlinx.coroutines.CancellationException].
 */
internal fun <T> selectProbedCandidate(
    candidates: List<T>,
    urlOf: (T) -> String,
    probe: (T) -> Boolean,
    limit: Int,
): T? {
    val seen = HashSet<String>()
    var probed = 0
    for (candidate in candidates) {
        if (probed >= limit) break
        val url = urlOf(candidate)
        if (url.isBlank() || !seen.add(url)) continue
        probed++
        if (probe(candidate)) return candidate
    }
    return null
}

private class OkHttpNewPipeDownloader(
    private val http: OkHttpClient,
) : Downloader() {
    override fun execute(request: Request): Response {
        val method = request.httpMethod()
        val rawData = request.dataToSend()
        NewPipeVisitorIdCache.getIfPresent(request.url(), method, rawData)?.let { cached ->
            return Response(200, "OK", cached.headers, cached.body, cached.latestUrl)
        }
        val headers = request.headers()
        val requestBuilder = okhttp3.Request.Builder()
            .url(request.url())
            .method(method, rawData?.toRequestBody())

        headers.forEach { (name, values) ->
            values.forEach { value -> requestBuilder.addHeader(name, value) }
        }
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            requestBuilder.header("User-Agent", YOUTUBE_WEB_USER_AGENT)
        }
        if (headers.keys.none { it.equals("Accept-Language", ignoreCase = true) }) {
            requestBuilder.header("Accept-Language", "en-US,en;q=0.9")
        }
        val parsedHost = request.url().toHttpUrlOrNull()?.host?.lowercase().orEmpty()
        val isYouTubeAppHost = parsedHost == "www.youtube.com" ||
            parsedHost == "music.youtube.com" ||
            parsedHost == "youtube.com" ||
            parsedHost == "m.youtube.com"
        val uaHeader = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value?.firstOrNull()
        val effectiveUa = uaHeader ?: YOUTUBE_WEB_USER_AGENT
        val isMobileNativeUa = effectiveUa.contains("com.google.android.youtube", ignoreCase = true) ||
            effectiveUa.contains("com.google.ios.youtube", ignoreCase = true) ||
            effectiveUa.contains("youtube.vr", ignoreCase = true) ||
            effectiveUa.contains("com.google.ios.youtubemusic", ignoreCase = true)

        if (isYouTubeAppHost && !isMobileNativeUa) {
            val origin = if (parsedHost == "music.youtube.com") {
                "https://music.youtube.com"
            } else {
                YOUTUBE_ORIGIN
            }
            if (headers.keys.none { it.equals("Origin", ignoreCase = true) }) {
                requestBuilder.header("Origin", origin)
            }
            if (headers.keys.none { it.equals("Referer", ignoreCase = true) }) {
                requestBuilder.header("Referer", "$origin/")
            }
        }

        return http.newCall(requestBuilder.build()).execute().use { response ->
            val responseHeaders = response.headers.names().associateWith(response.headers::values)
            val responseBody = response.body?.string().orEmpty()
            val latestUrl = response.request.url.toString()
            NewPipeVisitorIdCache.putIfValid(
                url = request.url(),
                method = method,
                data = rawData,
                code = response.code,
                headers = responseHeaders,
                body = responseBody,
                latestUrl = latestUrl,
            )
            Response(
                response.code,
                response.message,
                responseHeaders,
                responseBody,
                latestUrl,
            )
        }
    }
}

internal const val YOUTUBE_WEB_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
