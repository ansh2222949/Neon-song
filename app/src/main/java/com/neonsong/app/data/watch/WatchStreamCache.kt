package com.neonsong.app.data.watch

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.neonsong.app.data.music.resolveYouTubeStreamHeaders
import dagger.hilt.android.qualifiers.ApplicationContext
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated Media3 disk cache + HTTP/2 connection-pooled OkHttp DataSource for Watch Mode
 * (`WatchPlaybackEngine` and `WatchShortsScreen`).
 *
 * Uses a dedicated `watch_media_cache` directory and its own [SimpleCache] instance so it
 * never collides with `MusicPlayer`'s `media_cache` lock.
 */
@Singleton
@UnstableApi
class WatchStreamCache @Inject constructor(
    @ApplicationContext context: Context,
    baseOkHttpClient: OkHttpClient,
) {
    private val databaseProvider = StandaloneDatabaseProvider(context)

    val cache: SimpleCache by lazy {
        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        SimpleCache(
            cacheDir,
            LeastRecentlyUsedCacheEvictor(MAX_WATCH_CACHE_BYTES),
            databaseProvider,
        )
    }

    /**
     * Shares the app's warm connection pool & dispatcher (HTTP/2 multiplexing, zero cold TLS)
     * while bypassing the small 8 MB metadata HTTP cache and enforcing snappy media timeouts.
     */
    private val streamingClient: OkHttpClient by lazy {
        baseOkHttpClient.newBuilder()
            .cache(null)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val clientStreamBaseHeaders = mapOf(
        "Accept" to "*/*",
        "Accept-Encoding" to "identity",
    )

    private val prewarms = WatchPrewarms()
    @Volatile
    var isActivePlaybackBuffering: Boolean = false

    fun upstreamDataSourceFactory(
        extraHeaders: Map<String, String> = emptyMap(),
        chunkProgressiveMedia: Boolean = true,
    ): DataSource.Factory {
        val mergedHeaders = clientStreamBaseHeaders + extraHeaders
        return DataSource.Factory {
            WatchOkHttpDataSource(
                callFactory = streamingClient,
                defaultProperties = mergedHeaders,
                chunkProgressiveMedia = chunkProgressiveMedia,
            )
        }
    }

    fun cacheDataSourceFactory(
        extraHeaders: Map<String, String> = emptyMap(),
    ): CacheDataSource.Factory =
        CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamDataSourceFactory(extraHeaders))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    fun buildMediaSource(
        selection: WatchPlaybackSelection,
        videoId: String,
    ): MediaSource {
        val vStream = selection.videoStream
        val aStream = selection.audioStream
        val hls = selection.hlsUrl

        if (vStream == null && !hls.isNullOrBlank()) {
            val hlsFactory = HlsMediaSource.Factory(upstreamDataSourceFactory(chunkProgressiveMedia = false))
                .setAllowChunklessPreparation(true)
            return hlsFactory.createMediaSource(MediaItem.fromUri(hls))
        }

        if (vStream != null && vStream.isVideoOnly && aStream != null) {
            val vKey = videoCacheKey(videoId, vStream)
            val aKey = audioCacheKey(videoId, aStream)
            val vFactory = ProgressiveMediaSource.Factory(cacheDataSourceFactory(vStream.requestHeaders))
                .setContinueLoadingCheckIntervalBytes(PRELOAD_CHECK_INTERVAL_BYTES)
            val aFactory = ProgressiveMediaSource.Factory(cacheDataSourceFactory(aStream.requestHeaders))
                .setContinueLoadingCheckIntervalBytes(PRELOAD_CHECK_INTERVAL_BYTES)
            val videoItem = MediaItem.Builder()
                .setUri(vStream.url)
                .setCustomCacheKey(vKey)
                .build()
            val audioItem = MediaItem.Builder()
                .setUri(aStream.url)
                .setCustomCacheKey(aKey)
                .build()
            return MergingMediaSource(
                true,
                vFactory.createMediaSource(videoItem),
                aFactory.createMediaSource(audioItem),
            )
        }

        if (vStream != null) {
            val vKey = videoCacheKey(videoId, vStream)
            val vFactory = ProgressiveMediaSource.Factory(cacheDataSourceFactory(vStream.requestHeaders))
                .setContinueLoadingCheckIntervalBytes(PRELOAD_CHECK_INTERVAL_BYTES)
            val item = MediaItem.Builder()
                .setUri(vStream.url)
                .setCustomCacheKey(vKey)
                .build()
            return vFactory.createMediaSource(item)
        }

        val fallbackUrl = aStream?.url ?: hls.orEmpty()
        val fallbackKey = aStream?.let { audioCacheKey(videoId, it) }
        val factory = ProgressiveMediaSource.Factory(cacheDataSourceFactory(aStream?.requestHeaders.orEmpty()))
        val item = MediaItem.Builder()
            .setUri(fallbackUrl)
            .apply { if (fallbackKey != null) setCustomCacheKey(fallbackKey) }
            .build()
        return factory.createMediaSource(item)
    }

    /**
     * Pre-warms initial container headers + first media chunks on [Dispatchers.IO] into the local
     * Media3 [SimpleCache] so opening an Up-Next or tapped Watch video begins playback near-instantly.
     */
    suspend fun prewarmSelection(
        videoId: String,
        selection: WatchPlaybackSelection,
        maxVideoBytes: Long = DEFAULT_PREWARM_VIDEO_BYTES,
        maxAudioBytes: Long = DEFAULT_PREWARM_AUDIO_BYTES,
    ) = withContext(Dispatchers.IO) {
        val vStream = selection.videoStream ?: return@withContext
        if (isActivePlaybackBuffering) return@withContext
        val aStream = selection.audioStream
        val vKey = videoCacheKey(videoId, vStream)
        prewarmRange(vStream.url, vKey, vStream.requestHeaders, maxVideoBytes)
        if (aStream != null && vStream.isVideoOnly && !isActivePlaybackBuffering) {
            prewarmRange(aStream.url, audioCacheKey(videoId, aStream), aStream.requestHeaders, maxAudioBytes)
        }
    }

    private val lookaheadMutex = Mutex()

    /**
     * YouTube-style rolling disk lookahead ahead of the active playback position.
     * Pre-caches upcoming 2 MiB chunks into [SimpleCache] while playback is healthy
     * and yields immediately if the active player starts buffering or seeks elsewhere.
     */
    suspend fun prefetchLookaheadForActive(
        videoId: String,
        selection: WatchPlaybackSelection,
        positionMs: Long,
        metered: Boolean,
    ) = withContext(Dispatchers.IO) {
        if (videoId.isBlank() || positionMs < 0L || isActivePlaybackBuffering) return@withContext
        val vStream = selection.videoStream
        val aStream = selection.audioStream
        if (vStream == null && aStream == null) return@withContext
        if (!lookaheadMutex.tryLock()) return@withContext
        try {
            if (isActivePlaybackBuffering) return@withContext
            if (vStream != null) {
                val horizonBytes = computeLookaheadHorizonBytes(vStream.bitrate, metered = metered, isAudio = false)
                prefetchStreamLookahead(
                    url = vStream.url,
                    cacheKey = videoCacheKey(videoId, vStream),
                    headers = vStream.requestHeaders,
                    bitrateBps = vStream.bitrate,
                    positionMs = positionMs,
                    horizonBytes = horizonBytes,
                )
            }
            if (aStream != null && (vStream == null || vStream.isVideoOnly) && !isActivePlaybackBuffering) {
                val audioHorizonBytes = computeLookaheadHorizonBytes(aStream.bitrate, metered = metered, isAudio = true)
                prefetchStreamLookahead(
                    url = aStream.url,
                    cacheKey = audioCacheKey(videoId, aStream),
                    headers = aStream.requestHeaders,
                    bitrateBps = aStream.bitrate,
                    positionMs = positionMs,
                    horizonBytes = audioHorizonBytes,
                )
            }
        } finally {
            lookaheadMutex.unlock()
        }
    }

    private suspend fun prefetchStreamLookahead(
        url: String,
        cacheKey: String,
        headers: Map<String, String>,
        bitrateBps: Int,
        positionMs: Long,
        horizonBytes: Long,
    ) {
        if (url.isBlank() || horizonBytes <= 0L || isActivePlaybackBuffering) return
        val approxPlayByte = ((positionMs.coerceAtLeast(0L) * bitrateBps.coerceAtLeast(128_000).toLong()) / 8_000L)
        val totalLen = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
            .takeIf { it > 0L }
            ?: url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
        if (totalLen != null && approxPlayByte >= totalLen) return

        val spans = runCatching {
            cache.getCachedSpans(cacheKey).map { it.position to it.length }
        }.getOrDefault(emptyList())
        val startOffset = estimateLookaheadStartOffset(spans, approxPlayByte, horizonBytes)
        if (startOffset < 0L) return

        val maxEnd = minOf(
            startOffset + MAX_CHUNKS_PER_LOOKAHEAD_PASS * CHUNKED_GOOGLEVIDEO_BYTES,
            approxPlayByte + horizonBytes,
            totalLen ?: Long.MAX_VALUE,
        )
        if (maxEnd <= startOffset) return

        val source = cacheDataSourceFactory(headers).createDataSourceForDownloading()
        val scratch = ByteArray(64 * 1024)
        var cursor = startOffset
        while (cursor < maxEnd) {
            currentCoroutineContext().ensureActive()
            if (isActivePlaybackBuffering) return
            val chunkLen = minOf(CHUNKED_GOOGLEVIDEO_BYTES, maxEnd - cursor)
            if (chunkLen <= 0L) break
            val alreadyCached = cache.getCachedLength(cacheKey, cursor, chunkLen)
            if (alreadyCached >= chunkLen) {
                cursor += chunkLen
                continue
            }
            val spec = DataSpec.Builder()
                .setUri(url)
                .setPosition(cursor)
                .setLength(chunkLen)
                .setKey(cacheKey)
                .build()
            try {
                runInterruptible {
                    CacheWriter(source, spec, scratch) { _, _, _ ->
                        if (isActivePlaybackBuffering) {
                            throw CancellationException("Active playback is buffering")
                        }
                    }.cache()
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                return
            }
            cursor += chunkLen
        }
    }

    private suspend fun prewarmRange(
        url: String,
        cacheKey: String,
        headers: Map<String, String>,
        maxBytes: Long,
    ) {
        if (url.isBlank() || maxBytes <= 0L) return
        prewarms.run(cacheKey, maxBytes) {
            if (isActivePlaybackBuffering) return@run false
            try {
                val cachedBytes = cache.getCachedLength(cacheKey, 0L, maxBytes)
                if (cachedBytes > 0L && cachedBytes >= maxBytes / 2L) return@run true
                val source = cacheDataSourceFactory(headers).createDataSourceForDownloading()
                val spec = DataSpec.Builder()
                    .setUri(url)
                    .setPosition(0L)
                    .setLength(maxBytes)
                    .setKey(cacheKey)
                    .build()
                runInterruptible { CacheWriter(source, spec, ByteArray(64 * 1024), null).cache() }
                cache.getCachedLength(cacheKey, 0L, maxBytes) > 0L
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun videoCacheKey(videoId: String, stream: WatchVideoStream): String {
        val h = stream.height ?: 0
        val codecTag = stream.codecLabel.lowercase()
        return "watch_v_${videoId}_${h}p${stream.fps}_${codecTag}_${streamCacheIdentity(stream.url, stream.bitrate)}"
    }

    private fun audioCacheKey(videoId: String, stream: WatchAudioStream): String {
        val trackSuffix = stream.trackKey.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return "watch_a_${videoId}_${stream.bitrate}_${if (stream.isOpus) "opus" else "aac"}_${trackSuffix}_${streamCacheIdentity(stream.url, stream.bitrate)}"
    }

    private fun streamCacheIdentity(url: String, bitrate: Int): String {
        val parsed = url.toHttpUrlOrNull()
        val itag = parsed?.queryParameter("itag")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,24}")) }
        val clen = parsed?.queryParameter("clen")?.toLongOrNull()?.takeIf { it >= 0L }?.toString()
        val fallback = if (itag != null && clen != null) {
            ""
        } else {
            val shortPath = parsed?.encodedPath.orEmpty()
                .takeLast(32)
                .replace(Regex("[^A-Za-z0-9_-]"), "_")
            val pathHash = "${parsed?.encodedPath.orEmpty()}|$bitrate".hashCode().toUInt().toString(16)
            "_p${shortPath}_b${bitrate}_$pathHash"
        }
        return "i${itag ?: "x"}_c${clen ?: "x"}$fallback"
    }

    /** Removes cached bytes for the selected streams before retrying a failed source. */
    fun evictKeysForSelection(videoId: String, selection: WatchPlaybackSelection) {
        val keys = buildList {
            selection.videoStream?.let { add(videoCacheKey(videoId, it)) }
            selection.audioStream?.let { add(audioCacheKey(videoId, it)) }
        }
        keys.forEach { key ->
            prewarms.forget(key)
            runCatching { cache.removeResource(key) }
        }
    }

    companion object {
        private const val CACHE_DIR_NAME = "watch_media_cache"
        private const val MAX_WATCH_CACHE_BYTES = 256L * 1024L * 1024L
        private const val PRELOAD_CHECK_INTERVAL_BYTES = 1024 * 1024
        private const val DEFAULT_PREWARM_VIDEO_BYTES = 1_536L * 1024L
        private const val DEFAULT_PREWARM_AUDIO_BYTES = 384L * 1024L
        private const val LOOKAHEAD_SECONDS_WIFI = 28L
        private const val LOOKAHEAD_SECONDS_CELLULAR = 14L
        private const val MIN_VIDEO_LOOKAHEAD_WIFI_BYTES = 4L * 1024L * 1024L
        private const val MAX_VIDEO_LOOKAHEAD_WIFI_BYTES = 14L * 1024L * 1024L
        private const val MIN_VIDEO_LOOKAHEAD_CELLULAR_BYTES = 2L * 1024L * 1024L
        private const val MAX_VIDEO_LOOKAHEAD_CELLULAR_BYTES = 6L * 1024L * 1024L
        private const val MAX_AUDIO_LOOKAHEAD_WIFI_BYTES = 1_536L * 1024L
        private const val MAX_AUDIO_LOOKAHEAD_CELLULAR_BYTES = 768L * 1024L
        private const val MAX_CHUNKS_PER_LOOKAHEAD_PASS = 3L
        internal const val INITIAL_GOOGLEVIDEO_BYTES = 512L * 1024L
        internal const val CHUNKED_GOOGLEVIDEO_BYTES = 2L * 1024L * 1024L

        internal fun chunkLengthForPosition(position: Long): Long =
            if (position == 0L) INITIAL_GOOGLEVIDEO_BYTES else CHUNKED_GOOGLEVIDEO_BYTES

        internal fun computeLookaheadHorizonBytes(
            bitrateBps: Int,
            metered: Boolean,
            isAudio: Boolean,
        ): Long {
            if (isAudio) {
                return if (metered) MAX_AUDIO_LOOKAHEAD_CELLULAR_BYTES else MAX_AUDIO_LOOKAHEAD_WIFI_BYTES
            }
            val seconds = if (metered) LOOKAHEAD_SECONDS_CELLULAR else LOOKAHEAD_SECONDS_WIFI
            val minBytes = if (metered) MIN_VIDEO_LOOKAHEAD_CELLULAR_BYTES else MIN_VIDEO_LOOKAHEAD_WIFI_BYTES
            val maxBytes = if (metered) MAX_VIDEO_LOOKAHEAD_CELLULAR_BYTES else MAX_VIDEO_LOOKAHEAD_WIFI_BYTES
            return ((bitrateBps.coerceAtLeast(350_000).toLong() / 8L) * seconds).coerceIn(minBytes, maxBytes)
        }

        internal fun estimateLookaheadStartOffset(
            spans: List<Pair<Long, Long>>,
            approxPlayByte: Long,
            horizonBytes: Long,
        ): Long {
            if (horizonBytes <= 0L) return -1L
            val sorted = spans.filter { it.second > 0L }.sortedBy { it.first }
            val anchor = sorted.lastOrNull { (pos, len) ->
                pos <= approxPlayByte && (pos + len) > approxPlayByte
            } ?: sorted.firstOrNull { (pos, _) ->
                pos in approxPlayByte..(approxPlayByte + CHUNKED_GOOGLEVIDEO_BYTES)
            }
            if (anchor == null) {
                return (approxPlayByte.coerceAtLeast(0L) / INITIAL_GOOGLEVIDEO_BYTES) * INITIAL_GOOGLEVIDEO_BYTES
            }
            var frontier = anchor.first + anchor.second
            for ((pos, len) in sorted) {
                if (pos > frontier + 64L * 1024L) break
                val end = pos + len
                if (end > frontier) frontier = end
            }
            return if (frontier - approxPlayByte >= horizonBytes) -1L else frontier
        }
    }
}

/**
 * Lightweight OkHttp-backed [HttpDataSource] reusing the shared HTTP/2 connection pool for
 * low-latency YouTube CDN chunk streaming.
 */
@UnstableApi
internal class WatchOkHttpDataSource(
    private val callFactory: OkHttpClient,
    defaultProperties: Map<String, String>,
    private val chunkProgressiveMedia: Boolean = true,
) : BaseDataSource(/* isNetwork = */ true), HttpDataSource {

    private val requestProperties = LinkedHashMap<String, String>(defaultProperties)
    private var currentDataSpec: DataSpec? = null
    private var response: Response? = null
    private var responseByteStream: InputStream? = null
    private var opened = false
    private var bytesToRead = 0L
    private var bytesRead = 0L
    private var chunkedMode = false
    private var chunkRemaining = 0L
    private var nextChunkStartPos = 0L

    override fun setRequestProperty(name: String, value: String) {
        synchronized(requestProperties) {
            requestProperties[name] = value
        }
    }

    override fun clearRequestProperty(name: String) {
        synchronized(requestProperties) {
            requestProperties.remove(name)
        }
    }

    override fun clearAllRequestProperties() {
        synchronized(requestProperties) {
            requestProperties.clear()
        }
    }

    override fun getResponseCode(): Int {
        val code = response?.code ?: -1
        return if (code <= 0) -1 else code
    }

    override fun getResponseHeaders(): Map<String, List<String>> =
        response?.headers?.toMultimap() ?: emptyMap()

    override fun getUri(): Uri? =
        response?.request?.url?.toString()?.let(Uri::parse) ?: currentDataSpec?.uri

    override fun open(dataSpec: DataSpec): Long {
        currentDataSpec = dataSpec
        bytesRead = 0L
        bytesToRead = 0L
        chunkedMode = false
        chunkRemaining = 0L
        nextChunkStartPos = dataSpec.position
        transferInitializing(dataSpec)

        val isGoogleVideoUnbounded = chunkProgressiveMedia && dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET &&
            dataSpec.length == C.LENGTH_UNSET.toLong() &&
            dataSpec.uri.host?.contains("googlevideo.com", ignoreCase = true) == true &&
            !dataSpec.uri.path.orEmpty().endsWith(".m3u8", ignoreCase = true)

        val firstRequestSpec = if (isGoogleVideoUnbounded) {
            dataSpec.buildUpon()
                .setLength(WatchStreamCache.chunkLengthForPosition(dataSpec.position))
                .build()
        } else {
            dataSpec
        }

        val executedResponse = executeRequestNullable(firstRequestSpec, dataSpec)
        if (executedResponse == null) {
            opened = true
            transferStarted(dataSpec)
            return if (dataSpec.length == C.LENGTH_UNSET.toLong()) 0L else dataSpec.length
        }
        val contentRange = if (executedResponse.code == 206) parseContentRange(executedResponse.header("Content-Range")) else null
        val bodyContentLen = executedResponse.body?.contentLength()?.takeIf { it >= 0L }?.let { length ->
            if (executedResponse.code == 200) length - dataSpec.position else length
        } ?: C.LENGTH_UNSET.toLong()

        if (isGoogleVideoUnbounded && executedResponse.code == 206 && contentRange != null && contentRange.total != null) {
            val remainingTotal = (contentRange.total - dataSpec.position).coerceAtLeast(0L)
            val thisChunkLen = (contentRange.end - contentRange.start + 1L).coerceAtLeast(0L)
            chunkedMode = true
            chunkRemaining = thisChunkLen
            nextChunkStartPos = contentRange.start + thisChunkLen
            bytesToRead = remainingTotal
        } else {
            bytesToRead = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> {
                    // A bounded request can legitimately extend beyond the end of the resource.
                    val available = contentRange?.total?.minus(dataSpec.position)
                        ?: bodyContentLen.takeIf { executedResponse.code == 200 && it >= 0L }
                    available?.let { minOf(dataSpec.length, it) } ?: dataSpec.length
                }
                bodyContentLen != C.LENGTH_UNSET.toLong() -> bodyContentLen
                else -> C.LENGTH_UNSET.toLong()
            }
        }

        opened = true
        transferStarted(dataSpec)
        return if (dataSpec.length == C.LENGTH_UNSET.toLong()) bytesToRead else dataSpec.length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (chunkedMode && chunkRemaining <= 0L) {
            val baseSpec = currentDataSpec ?: return C.RESULT_END_OF_INPUT
            val remainingTotal = if (bytesToRead != C.LENGTH_UNSET.toLong()) {
                bytesToRead - bytesRead
            } else {
                0L
            }
            if (remainingTotal <= 0L) return C.RESULT_END_OF_INPUT
            val openedNext = openNextChunk(baseSpec, minOf(WatchStreamCache.CHUNKED_GOOGLEVIDEO_BYTES, remainingTotal))
            if (!openedNext) throw EOFException("Stream ended before the advertised byte count")
        }

        val stream = responseByteStream ?: return C.RESULT_END_OF_INPUT
        val readLength = when {
            chunkedMode -> minOf(length.toLong(), chunkRemaining).toInt()
            bytesToRead != C.LENGTH_UNSET.toLong() -> {
                val remaining = bytesToRead - bytesRead
                if (remaining <= 0L) return C.RESULT_END_OF_INPUT
                minOf(length.toLong(), remaining).toInt()
            }
            else -> length
        }
        if (readLength <= 0) return C.RESULT_END_OF_INPUT

        val count = try {
            stream.read(buffer, offset, readLength)
        } catch (e: IOException) {
            val spec = currentDataSpec
            if (spec != null) {
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    e,
                    spec,
                    HttpDataSource.HttpDataSourceException.TYPE_READ,
                )
            }
            throw IOException(e)
        }

        if (count == -1) {
            if (bytesToRead != C.LENGTH_UNSET.toLong() && bytesRead < bytesToRead) {
                throw EOFException()
            }
            return C.RESULT_END_OF_INPUT
        }

        bytesRead += count
        if (chunkedMode) {
            chunkRemaining = (chunkRemaining - count).coerceAtLeast(0L)
        }
        bytesTransferred(count)
        return count
    }

    private fun openNextChunk(baseSpec: DataSpec, length: Long): Boolean {
        closeConnectionQuietly()
        val nextSpec = baseSpec.buildUpon()
            .setPosition(nextChunkStartPos)
            .setLength(length)
            .build()
        val executedResponse = executeRequestNullable(nextSpec, baseSpec) ?: return false
        val range = parseContentRange(executedResponse.header("Content-Range"))
            ?: throw EOFException("Missing Content-Range for continuation")
        if (range.total != null && range.total != baseSpec.position + bytesToRead ||
            range.end - range.start + 1 > length) {
            closeConnectionQuietly()
            throw IOException("Inconsistent byte range during continuation")
        }
        chunkRemaining = range.end - range.start + 1
        nextChunkStartPos = range.end + 1
        return true
    }

    private fun executeRequestNullable(
        requestSpec: DataSpec,
        errorSpec: DataSpec,
    ): Response? {
        val request = buildRequest(requestSpec)
        val executedResponse: Response = try {
            callFactory.newCall(request).execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                errorSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }
        response = executedResponse
        val body = executedResponse.body
        responseByteStream = body?.byteStream()

        val responseCode = executedResponse.code
        if (!executedResponse.isSuccessful) {
            if (responseCode == 416) {
                val total = executedResponse.header("Content-Range")?.substringAfter("bytes */", "")?.toLongOrNull()
                if (total == requestSpec.position) {
                    closeConnectionQuietly()
                    return null
                }
            }
            if (responseCode == 403) {
                Log.w(
                    "WatchStreamCache",
                    "HTTP 403 host=${request.url.host} c=${request.url.queryParameter("c")} " +
                        "itag=${request.url.queryParameter("itag")} ua=${request.header("User-Agent")} " +
                        "range=${request.header("Range")}",
                )
            }
            val invalidResponse = HttpDataSource.InvalidResponseCodeException(
                responseCode,
                executedResponse.message,
                if (responseCode == 416) androidx.media3.datasource.DataSourceException(
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                ) else null,
                executedResponse.headers.toMultimap(),
                errorSpec,
                ByteArray(0),
            )
            closeConnectionQuietly()
            throw invalidResponse
        }
        val range = parseContentRange(executedResponse.header("Content-Range"))
        val invalidPartial = responseCode == 206 && (range == null ||
            range.start != requestSpec.position || range.end < range.start ||
            (range.total != null && range.end >= range.total))
        val ignoredRange = responseCode == 200 && requestSpec.position > 0L
        // A cache seed often leaves a small prefix. Reuse a full response for this case only.
        val canSkipPrefix = chunkProgressiveMedia && !chunkedMode && body != null &&
            requestSpec.position <= WatchStreamCache.INITIAL_GOOGLEVIDEO_BYTES &&
            requestSpec.position <= body.contentLength()
        if ((ignoredRange && !canSkipPrefix) || invalidPartial) {
            closeConnectionQuietly()
            throw HttpDataSource.HttpDataSourceException(
                "Server did not return the requested byte offset",
                errorSpec,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }
        if (ignoredRange) {
            try {
                checkNotNull(body).source().skip(requestSpec.position)
            } catch (error: IOException) {
                closeConnectionQuietly()
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    error, errorSpec, HttpDataSource.HttpDataSourceException.TYPE_OPEN,
                )
            }
        }
        return executedResponse
    }

    private data class ContentRangeInfo(val start: Long, val end: Long, val total: Long?)

    private fun parseContentRange(header: String?): ContentRangeInfo? {
        if (header.isNullOrBlank()) return null
        val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE).find(header) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull()
        return ContentRangeInfo(start = start, end = end, total = total)
    }

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
        closeConnectionQuietly()
        currentDataSpec = null
    }

    private fun buildRequest(dataSpec: DataSpec): Request {
        val url = dataSpec.uri.toString().toHttpUrlOrNull()
            ?: throw HttpDataSource.HttpDataSourceException(
                "Invalid stream URL: ${dataSpec.uri}",
                dataSpec,
                PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        val requestHeaders = LinkedHashMap<String, String>()
        synchronized(requestProperties) {
            requestHeaders.putAll(requestProperties)
        }
        dataSpec.httpRequestHeaders.forEach { (k, v) -> requestHeaders[k] = v }
        val resolvedHeaders = resolveYouTubeStreamHeaders(url.toString(), requestHeaders)
        val headersBuilder = Headers.Builder()
        resolvedHeaders.forEach { (k, v) -> headersBuilder.set(k, v) }
        val isRangeRequest = dataSpec.position > 0L || dataSpec.length != C.LENGTH_UNSET.toLong()
        if (isRangeRequest) {
            val rangeEnd = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                (dataSpec.position + dataSpec.length - 1L).toString()
            } else {
                ""
            }
            headersBuilder.set("Range", "bytes=${dataSpec.position}-$rangeEnd")
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .headers(headersBuilder.build())

        if (!dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) {
            reqBuilder.header("Accept-Encoding", "identity")
        }

        val method = when (dataSpec.httpMethod) {
            DataSpec.HTTP_METHOD_POST -> "POST"
            DataSpec.HTTP_METHOD_HEAD -> "HEAD"
            else -> "GET"
        }
        val body = dataSpec.httpBody?.toRequestBody("application/octet-stream".toMediaTypeOrNull())
            ?: if (method == "POST") ByteArray(0).toRequestBody(null) else null
        return reqBuilder.method(method, body).build()
    }

    private fun closeConnectionQuietly() {
        runCatching { responseByteStream?.close() }
        runCatching { response?.close() }
        responseByteStream = null
        response = null
    }
}

/** Tracks speculative range writes separately for each video or audio stream. */
internal class WatchPrewarms(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private data class WarmRange(val bytes: Long, val expiresAt: Long)
    private val recent = LinkedHashMap<String, WarmRange>()
    private val writing = mutableMapOf<String, Any>()
    private val gate = Semaphore(2)

    fun forget(key: String) {
        synchronized(recent) {
            recent.remove(key)
            writing.remove(key)
        }
    }

    suspend fun run(key: String, bytes: Long, write: suspend () -> Boolean) {
        val owner = Any()
        synchronized(recent) {
            val hit = recent[key]
            if (hit != null && hit.bytes >= bytes && now() < hit.expiresAt) return
            if (key in writing) return
            writing[key] = owner
        }
        try {
            if (gate.withPermit { write() }) {
                currentCoroutineContext().ensureActive()
                synchronized(recent) {
                    if (writing[key] === owner) {
                        recent.remove(key)
                        recent[key] = WarmRange(bytes, now() + 10 * 60_000L)
                        if (recent.size > 256) recent.remove(recent.keys.first())
                    }
                }
            }
        } finally {
            synchronized(recent) { writing.remove(key, owner) }
        }
    }
}
