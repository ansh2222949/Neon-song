package com.neonsong.app.playback.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import com.neonsong.app.playback.MusicPlayer
import fi.iki.elonen.NanoHTTPD
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Local-network HTTP/SSE media, artwork, WebVTT captions, and Apple-style TV Web Display
 * server for Google Chromecast (`CC1AD845`), Custom Cast Web Receiver, and Smart TV browsers.
 */
@OptIn(UnstableApi::class)
internal class CastStreamServer(
    private val context: Context,
    val address: String,
    port: Int = DEFAULT_TV_PORT,
    private val httpClient: OkHttpClient,
    private val onControlCommand: (String) -> Unit = {},
    private val onClientCountChanged: (Int) -> Unit = {},
) : NanoHTTPD(address, port) {

    private val streamHttpClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()

    data class StreamEntry(
        val slot: String,
        val path: String,
        val url: String,
        val mimeType: String,
        val requestHeaders: Map<String, String> = emptyMap(),
    )

    private data class CachedArtwork(
        val sourceUrl: String,
        val bytes: ByteArray,
        val contentType: String,
    )

    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Neon Song:CastStream")
    private val wifiLock = context.getSystemService(WifiManager::class.java)
        .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Neon Song:CastStream")

    private val streamsByPath = ConcurrentHashMap<String, StreamEntry>()
    private val pathBySlot = ConcurrentHashMap<String, String>()
    private val sseClients = CopyOnWriteArrayList<SseClientStream>()
    private val artLock = Any()

    @Volatile private var artworkPath: String = "/artwork/${UUID.randomUUID()}.jpg"
    @Volatile private var artworkSourceUrl: String? = null
    @Volatile private var cachedArtwork: CachedArtwork? = null

    @Volatile private var lyricsVttPath: String = "/lyrics/${UUID.randomUUID()}.vtt"
    @Volatile private var lyricsVttBody: String = "WEBVTT\n\n"
    @Volatile private var lyricsJsonBody: String = """{"type":"lyrics","status":"idle","lines":[]}"""
    @Volatile private var stateJsonBody: String = """{"mode":"NONE","isPlaying":false,"positionMs":0,"durationMs":0}"""

    private val clientCounter = AtomicInteger(0)

    private val access = CastSessionAccess()
    private val host: String get() = "$address:$listeningPort"
    private fun mediaUrl(path: String) = "http://$host" + access.mediaPath(path)

    fun tvMediaUrl(url: String?): String {
        val origin = "http://$host"
        if (url == null || !url.startsWith("$origin/")) return ""
        val path = access.tvMediaPath(url.removePrefix(origin)) ?: return ""
        return origin + path
    }

    fun receiverDisconnected() = access.rotateReceiver()

    @Synchronized
    fun enableTv(): String {
        disableTv()
        return "http://$host/tv#" + access.enableTv()
    }

    @Synchronized
    fun disableTv() {
        access.disableTv()
        stateJsonBody = """{"mode":"NONE","isPlaying":false}"""
        sseClients.forEach { it.close() }
    }

    fun publish(source: MusicPlayer.ResolvedStream): String =
        publishSlot("audio", source.url, source.mimeType, source.requestHeaders)

    fun publishSlot(
        slot: String,
        url: String,
        mimeType: String,
        requestHeaders: Map<String, String> = emptyMap(),
    ): String {
        val cleanMime = mimeType.ifBlank { "application/octet-stream" }
        val path = "/stream/$slot-${UUID.randomUUID()}"
        val entry = StreamEntry(
            slot = slot,
            path = path,
            url = url,
            mimeType = cleanMime,
            requestHeaders = requestHeaders,
        )
        val oldPath = pathBySlot.put(slot, path)
        if (oldPath != null) {
            streamsByPath.remove(oldPath)
        }
        streamsByPath[path] = entry
        return mediaUrl(path)
    }

    fun clearSlot(slot: String) {
        val oldPath = pathBySlot.remove(slot) ?: return
        streamsByPath.remove(oldPath)
    }

    fun publishArtwork(rawUrl: String?): String? = synchronized(artLock) {
        val clean = rawUrl?.trim()?.takeIf { it.isNotEmpty() }
        val upgraded = clean?.let { CastMediaHelpers.upgradeArtworkUrl(it) ?: it }
        if (upgraded != artworkSourceUrl) {
            artworkSourceUrl = upgraded
            artworkPath = "/artwork/${UUID.randomUUID()}.jpg"
            cachedArtwork = null
        }
        if (upgraded != null) mediaUrl(artworkPath) else null
    }

    fun publishLyricsSnapshot(vttBody: String, jsonBody: String, trackChanged: Boolean = false): String {
        lyricsVttBody = vttBody
        lyricsJsonBody = jsonBody
        if (trackChanged) {
            lyricsVttPath = "/lyrics/${UUID.randomUUID()}.vtt"
        }
        broadcastSse("lyrics", jsonBody)
        return mediaUrl(lyricsVttPath)
    }

    fun currentVttUrl(): String = mediaUrl(lyricsVttPath)

    fun updateStateJson(stateJson: String, broadcastToSse: Boolean = true) {
        stateJsonBody = stateJson
        if (broadcastToSse && sseClients.isNotEmpty()) {
            broadcastSse("state", stateJson)
        }
    }

    private fun broadcastSse(event: String, dataJson: String) {
        if (sseClients.isEmpty()) return
        val frame = castSseFrame(event, dataJson)
        for (client in sseClients) {
            client.enqueue(frame)
        }
    }

    override fun stop() {
        disableTv()
        streamsByPath.clear()
        pathBySlot.clear()
        artworkSourceUrl = null
        synchronized(artLock) { cachedArtwork = null }
        for (client in sseClients) {
            client.close()
        }
        sseClients.clear()
        clientCounter.set(0)
        try {
            super.stop()
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
            if (wifiLock.isHeld) wifiLock.release()
        }
    }

    override fun serve(session: IHTTPSession): Response {
        val origin = session.headers["origin"]
        val uri = access.authorize(session.uri ?: "/", session.headers["host"], origin, host)
            ?: return protect(newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Pair with the phone first"))
        val receiver = origin == CastSessionAccess.RECEIVER_ORIGIN
        val response = when {
            session.method == Method.OPTIONS && receiver ->
                protect(newFixedLengthResponse(Response.Status.NO_CONTENT, MIME_PLAINTEXT, ""))
            session.method != Method.GET && session.method != Method.HEAD && uri != "/api/control" -> methodNotAllowed()
            else -> dispatch(session, uri)
        }
        if (receiver) {
            response.addHeader("Access-Control-Allow-Origin", CastSessionAccess.RECEIVER_ORIGIN)
            response.addHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS")
            response.addHeader("Access-Control-Allow-Headers", "Range, Content-Type")
            response.addHeader("Access-Control-Expose-Headers", "Content-Range, Accept-Ranges, Content-Length")
        }
        return response
    }

    private fun dispatch(session: IHTTPSession, uri: String): Response {
        return when {
            uri == "/" || uri == "/tv" -> {
                if (session.method != Method.GET && session.method != Method.HEAD) {
                    methodNotAllowed()
                } else {
                    protect(newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", CastTvWebUi.renderHtml()))
                }
            }
            uri == "/favicon.ico" -> {
                protect(newFixedLengthResponse(Response.Status.NO_CONTENT, MIME_PLAINTEXT, ""))
            }
            uri == "/api/state" -> {
                protect(newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", stateJsonBody))
            }
            uri == "/api/lyrics" -> {
                protect(newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", lyricsJsonBody))
            }
            uri == lyricsVttPath -> {
                protect(newFixedLengthResponse(Response.Status.OK, "text/vtt; charset=utf-8", lyricsVttBody))
            }
            uri == artworkPath -> {
                serveArtwork(uri)
            }
            uri == "/events" -> {
                serveSse(session)
            }
            uri == "/api/control" -> {
                serveControl(session)
            }
            else -> {
                val entry = streamsByPath[uri]
                if (entry != null) {
                    serveStream(session, entry)
                } else {
                    protect(newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found"))
                }
            }
        }
    }

    private fun methodNotAllowed(): Response =
        protect(newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "Method not allowed"))

    private fun serveControl(session: IHTTPSession): Response {
        if (session.method != Method.POST) return methodNotAllowed()
        fun invalid() = protect(newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Invalid control"))
        if (session.headers["content-type"]?.substringBefore(';')?.trim() != "application/json") return invalid()
        val length = session.headers["content-length"]?.toIntOrNull()?.takeIf { it in 1..4096 } ?: return invalid()
        val bytes = ByteArray(length)
        try {
            java.io.DataInputStream(session.inputStream).readFully(bytes)
            val body = org.json.JSONObject(String(bytes, StandardCharsets.UTF_8))
            if (body.optString("cmd").isBlank()) return invalid()
            // Pairing may have expired while the client was sending its body.
            synchronized(this) {
                if (!stillPaired(session, "/api/control")) return invalid()
                onControlCommand(body.toString())
            }
        } catch (_: Exception) {
            return invalid()
        }
        return protect(newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", """{"ok":true}"""))
    }

    private fun stillPaired(session: IHTTPSession, route: String): Boolean =
        access.authorize(session.uri ?: "", session.headers["host"], session.headers["origin"], host) == route

    @Synchronized
    private fun serveSse(session: IHTTPSession): Response {
        if (!stillPaired(session, "/events")) {
            return protect(newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Pair again"))
        }
        while (sseClients.size >= MAX_SSE_CLIENTS) {
            val oldest = sseClients.firstOrNull() ?: break
            sseClients.remove(oldest)
            oldest.close()
        }
        val client = SseClientStream { closedClient ->
            if (sseClients.remove(closedClient)) {
                onClientCountChanged(sseClients.size.coerceAtLeast(0))
            }
        }
        sseClients.add(client)
        onClientCountChanged(sseClients.size)

        // Immediately hydrate newly connected TV display
        client.enqueue(castSseFrame("state", stateJsonBody))
        client.enqueue(castSseFrame("lyrics", lyricsJsonBody))

        return protect(newChunkedResponse(Response.Status.OK, "text/event-stream; charset=utf-8", client)).apply {
            addHeader("Connection", "keep-alive")
            addHeader("X-Accel-Buffering", "no")
        }
    }

    private fun serveArtwork(uri: String): Response {
        val src: String
        synchronized(artLock) {
            src = artworkSourceUrl?.takeIf { uri == artworkPath }
                ?: return protect(newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No artwork"))
            cachedArtwork?.takeIf { it.sourceUrl == src }?.let { cached ->
                return protect(
                    newFixedLengthResponse(
                        Response.Status.OK,
                        cached.contentType,
                        ByteArrayInputStream(cached.bytes),
                        cached.bytes.size.toLong(),
                    ),
                )
            }
        }
        return try {
            val fetched = loadArtworkBytes(src)
                ?: return protect(newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Artwork unavailable"))
            if (fetched.bytes.size <= MAX_ARTWORK_CACHE_BYTES) {
                synchronized(artLock) {
                    if (artworkSourceUrl == src) cachedArtwork = fetched
                }
            }
            protect(
                newFixedLengthResponse(
                    Response.Status.OK,
                    fetched.contentType,
                    ByteArrayInputStream(fetched.bytes),
                    fetched.bytes.size.toLong(),
                ),
            )
        } catch (error: Exception) {
            Log.w(TAG, "Artwork fetch failed")
            protect(newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Artwork unavailable"))
        }
    }

    private fun loadArtworkBytes(src: String): CachedArtwork? {
        if (src.startsWith("content://") || src.startsWith("file://")) {
            val uri = Uri.parse(src)
            val mime = context.contentResolver.getType(uri)
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                    src.substringBefore('?').substringAfterLast('.').lowercase(),
                )
                ?: "image/jpeg"
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            return if (bytes.isNotEmpty()) CachedArtwork(src, bytes, mime) else null
        }

        val urlsToTry = buildList {
            add(src)
            if (src.contains("i.ytimg.com") && src.endsWith("/hq720.jpg")) {
                add(src.replace("/hq720.jpg", "/hqdefault.jpg"))
            }
        }
        for (candidateUrl in urlsToTry) {
            val req = Request.Builder()
                .url(candidateUrl)
                .header("Accept", "image/*")
                .build()
            streamHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val body = resp.body?.bytes() ?: return@use
                if (body.isNotEmpty()) {
                    val cType = resp.header("Content-Type")?.substringBefore(';')?.takeIf { it.startsWith("image/") }
                        ?: "image/jpeg"
                    return CachedArtwork(src, body, cType)
                }
            }
        }
        return null
    }

    private data class ParsedContentRange(
        val start: Long?,
        val end: Long?,
        val total: Long?,
    )

    private fun parseContentRange(header: String?): ParsedContentRange? {
        val raw = header?.trim() ?: return null
        val starMatch = Regex("""bytes\s+\*/(\d+)""", RegexOption.IGNORE_CASE).matchEntire(raw)
        if (starMatch != null) {
            return ParsedContentRange(null, null, starMatch.groupValues[1].toLongOrNull())
        }
        val rangeMatch = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE).matchEntire(raw)
            ?: return null
        val start = rangeMatch.groupValues[1].toLongOrNull() ?: return null
        val end = rangeMatch.groupValues[2].toLongOrNull() ?: return null
        val total = rangeMatch.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
        return ParsedContentRange(start, end, total)
    }

    private fun serveStream(session: IHTTPSession, source: StreamEntry): Response {
        if (session.method != Method.GET && session.method != Method.HEAD) {
            return methodNotAllowed()
        }
        val mergedHeaders = LinkedHashMap<String, String>(source.requestHeaders).apply {
            if (keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                put("User-Agent", com.neonsong.app.data.music.YOUTUBE_WEB_USER_AGENT)
            }
        }
        val isRemoteHttp = source.url.startsWith("http://", ignoreCase = true) ||
            source.url.startsWith("https://", ignoreCase = true)
        return if (isRemoteHttp) {
            serveHttpStream(session, source, mergedHeaders)
        } else {
            serveLocalStream(session, source, mergedHeaders)
        }
    }

    private fun serveHttpStream(
        session: IHTTPSession,
        source: StreamEntry,
        mergedHeaders: Map<String, String>,
    ): Response {
        val requestedRange = session.headers["range"]?.trim()?.takeIf { it.isNotEmpty() }
        val upstreamRange = if (session.method == Method.HEAD) "bytes=0-0" else (requestedRange ?: "bytes=0-")
        val reqBuilder = Request.Builder()
            .url(source.url)
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")
            .header("Range", upstreamRange)
        mergedHeaders.forEach { (name, value) -> reqBuilder.header(name, value) }

        return try {
            val resp = streamHttpClient.newCall(reqBuilder.build()).execute()
            if (resp.code == 416) {
                val total = parseContentRange(resp.header("Content-Range"))?.total ?: -1L
                resp.close()
                return rangeError(total)
            }
            if (!resp.isSuccessful) {
                Log.w(TAG, "Upstream HTTP ${resp.code} for ${source.slot} (${source.mimeType}) range=${requestedRange ?: "full"}")
                resp.close()
                return protect(newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Upstream HTTP ${resp.code}"))
            }

            val parsedCr = parseContentRange(resp.header("Content-Range"))
            val bodyLenHeader = resp.header("Content-Length")?.toLongOrNull()
            val bodyContentLen = resp.body?.contentLength()?.takeIf { it >= 0L } ?: bodyLenHeader ?: -1L
            val total = parsedCr?.total ?: if (resp.code == 200) bodyContentLen else -1L

            if (session.method == Method.HEAD) {
                resp.close()
                val match = requestedRange?.let { Regex("""bytes=(\d*)-(\d*)""").matchEntire(it) }
                if (requestedRange != null && (match == null || total <= 0L)) {
                    return rangeError(total)
                }
                var start = 0L
                var end = if (total > 0L) total - 1L else -1L
                if (requestedRange != null && match != null && total > 0L) {
                    val first = match.groupValues[1]
                    val last = match.groupValues[2]
                    if (first.isEmpty()) {
                        val suffix = last.toLongOrNull()?.takeIf { it > 0L } ?: return rangeError(total)
                        start = (total - suffix).coerceAtLeast(0L)
                    } else {
                        start = first.toLongOrNull() ?: return rangeError(total)
                        if (last.isNotEmpty()) end = minOf(last.toLongOrNull() ?: return rangeError(total), total - 1L)
                    }
                    if (start >= total || end < start) return rangeError(total)
                }
                val len = if (total > 0L && end >= start) end - start + 1L else 0L
                val status = if (requestedRange != null) Response.Status.PARTIAL_CONTENT else Response.Status.OK
                return protect(
                    newFixedLengthResponse(status, source.mimeType, ByteArrayInputStream(ByteArray(0)), len),
                ).apply {
                    addHeader("Accept-Ranges", if (total > 0L) "bytes" else "none")
                    if (requestedRange != null && total > 0L) addHeader("Content-Range", "bytes $start-$end/$total")
                }
            }

            val body = resp.body ?: run {
                resp.close()
                return protect(newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Empty stream body"))
            }
            val rawStream = body.byteStream()
            val guardedStream = object : FilterInputStream(rawStream) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        resp.close()
                    }
                }
            }
            val status = if (requestedRange != null && resp.code == 206) {
                Response.Status.PARTIAL_CONTENT
            } else {
                Response.Status.OK
            }
            Log.i(
                TAG,
                "Serving http ${source.slot} (${source.mimeType}) up=${resp.code} down=${status.requestStatus} range=${requestedRange ?: "full"} len=$bodyContentLen total=$total",
            )
            val response = if (bodyContentLen >= 0L) {
                newFixedLengthResponse(status, source.mimeType, guardedStream, bodyContentLen)
            } else {
                newChunkedResponse(status, source.mimeType, guardedStream)
            }
            response.addHeader("Accept-Ranges", if (total >= 0L || resp.header("Accept-Ranges") == "bytes") "bytes" else "none")
            if (status == Response.Status.PARTIAL_CONTENT) {
                resp.header("Content-Range")?.let { response.addHeader("Content-Range", it) }
            }
            return protect(response)
        } catch (error: Exception) {
            Log.w(
                TAG,
                "Stream proxy failed (${error::class.java.simpleName})",
            )
            return protect(newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Stream unavailable"))
        }
    }

    private fun serveLocalStream(
        session: IHTTPSession,
        source: StreamEntry,
        mergedHeaders: Map<String, String>,
    ): Response {
        val factory = DefaultDataSource.Factory(
            context,
            DefaultHttpDataSource.Factory()
                .setUserAgent(mergedHeaders["User-Agent"] ?: com.neonsong.app.data.music.YOUTUBE_WEB_USER_AGENT)
                .setAllowCrossProtocolRedirects(false)
                .setConnectTimeoutMs(8_000)
                .setReadTimeoutMs(15_000)
                .setDefaultRequestProperties(mergedHeaders),
        )
        val dataSource = factory.createDataSource()
        var input: DataSourceInputStream? = null
        try {
            val spec = DataSpec.Builder().setUri(source.url).build()
            val total = dataSource.open(spec)
            dataSource.close()
            val requestedRange = session.headers["range"]
            if (total == 0L) {
                return if (requestedRange != null) rangeError(total)
                else protect(newFixedLengthResponse(Response.Status.OK, source.mimeType, ""))
            }
            val range = requestedRange.takeIf { total > 0 }
            val match = range?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it) }
            var start = 0L
            var end = if (total != C.LENGTH_UNSET.toLong()) total - 1 else Long.MAX_VALUE
            if (range != null) {
                if (match == null || total <= 0) return rangeError(total)
                val first = match.groupValues[1]
                val last = match.groupValues[2]
                if (first.isEmpty()) {
                    val suffix = last.toLongOrNull()?.takeIf { it > 0 } ?: return rangeError(total)
                    start = (total - suffix).coerceAtLeast(0)
                } else {
                    start = first.toLongOrNull() ?: return rangeError(total)
                    if (last.isNotEmpty()) end = minOf(last.toLongOrNull() ?: return rangeError(total), end)
                }
                if (start >= total || end < start) return rangeError(total)
            }
            val length = if (total >= 0) end - start + 1 else C.LENGTH_UNSET.toLong()
            if (session.method == Method.HEAD) {
                val status = if (range == null) Response.Status.OK else Response.Status.PARTIAL_CONTENT
                val headResp = newFixedLengthResponse(status, source.mimeType, ByteArrayInputStream(ByteArray(0)), length.coerceAtLeast(0))
                headResp.addHeader("Accept-Ranges", if (total >= 0) "bytes" else "none")
                if (range != null) headResp.addHeader("Content-Range", "bytes $start-$end/$total")
                return protect(headResp)
            }
            Log.i(TAG, "Serving local ${source.slot} (${source.mimeType}) range=${range ?: "full"} len=$length/$total")
            input = DataSourceInputStream(
                factory.createDataSource(),
                spec.buildUpon().setPosition(start).setLength(length).build(),
            )
            val status = if (range == null) Response.Status.OK else Response.Status.PARTIAL_CONTENT
            val response = if (length >= 0) {
                newFixedLengthResponse(status, source.mimeType, input, length)
            } else {
                newChunkedResponse(status, source.mimeType, input)
            }
            response.addHeader("Accept-Ranges", if (total >= 0) "bytes" else "none")
            if (range != null) response.addHeader("Content-Range", "bytes $start-$end/$total")
            return protect(response)
        } catch (error: Exception) {
            Log.w(
                TAG,
                "Local stream failed (${error::class.java.simpleName})",
            )
            input?.close()
            return protect(newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Stream unavailable"))
        } finally {
            dataSource.close()
        }
    }

    private fun rangeError(total: Long): Response = protect(
        newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "Invalid range"),
    ).apply { if (total >= 0) addHeader("Content-Range", "bytes */$total") }

    private fun protect(response: Response): Response = response.apply {
        addHeader("Cache-Control", "no-store")
        addHeader("Referrer-Policy", "no-referrer")
        addHeader("X-Content-Type-Options", "nosniff")
        addHeader("Content-Security-Policy", "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'")
    }

    private class SseClientStream(
        private val onClosed: (SseClientStream) -> Unit,
    ) : InputStream() {
        private val queue = LinkedBlockingQueue<ByteArray>(64)
        @Volatile private var closed = false
        private var currentChunk: ByteArray = ByteArray(0)
        private var offset: Int = 0

        fun enqueue(bytes: ByteArray) {
            if (closed) return
            while (!queue.offer(bytes)) {
                if (closed) return
                queue.poll()
            }
        }

        override fun read(): Int {
            val single = ByteArray(1)
            val n = read(single, 0, 1)
            return if (n <= 0) -1 else (single[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (!closed) {
                if (offset < currentChunk.size) {
                    val count = minOf(len, currentChunk.size - offset)
                    System.arraycopy(currentChunk, offset, b, off, count)
                    offset += count
                    return count
                }
                val polled = queue.poll(12, TimeUnit.SECONDS)
                if (closed) return -1
                if (polled == null) {
                    currentChunk = KEEPALIVE_BYTES
                    offset = 0
                } else {
                    currentChunk = polled
                    offset = 0
                }
            }
            return -1
        }

        override fun close() {
            if (closed) return
            closed = true
            queue.clear()
            queue.offer(ByteArray(0))
            onClosed(this)
        }

        private companion object {
            val KEEPALIVE_BYTES: ByteArray = ": ping\n\n".toByteArray(StandardCharsets.UTF_8)
        }
    }

    internal data class InterfaceIpCandidate(
        val interfaceName: String,
        val ipAddress: String,
        val isWifiTransport: Boolean = false,
        val isEthernetTransport: Boolean = false,
        val isSiteLocal: Boolean = true,
    )

    companion object {
        private const val TAG = "CastStreamServer"
        private const val DEFAULT_TV_PORT = 8787
        private const val SOCKET_TIMEOUT_MS = 30_000
        private const val MAX_SSE_CLIENTS = 8
        private const val MAX_ARTWORK_CACHE_BYTES = 6 * 1024 * 1024

        private val EXCLUDED_IFACE_PREFIXES = listOf(
            "lo", "dummy", "rmnet", "ccmni", "v4-", "ril", "tun", "tap", "ppp", "ipsec", "wg", "clat",
        )
        private val USB_TETHER_PREFIXES = listOf("rndis", "usb", "ncm", "ecm")
        private val WIFI_HOTSPOT_PREFIXES = listOf("swlan", "wlan", "ap", "softap", "wifi")
        private val WIRED_ETH_PREFIXES = listOf("eth", "en")

        private fun isExcludedInterface(name: String): Boolean =
            EXCLUDED_IFACE_PREFIXES.any { name.startsWith(it) }

        private fun isUsbTetherInterface(name: String): Boolean =
            USB_TETHER_PREFIXES.any { name.startsWith(it) }

        private fun isWifiOrHotspotInterface(name: String): Boolean =
            WIFI_HOTSPOT_PREFIXES.any { name.startsWith(it) }

        private fun isWiredEthernetInterface(name: String): Boolean =
            WIRED_ETH_PREFIXES.any { name.startsWith(it) }

        internal fun rankCandidate(candidate: InterfaceIpCandidate): Int {
            val name = candidate.interfaceName.lowercase()
            if (isExcludedInterface(name)) return Int.MAX_VALUE
            val usb = isUsbTetherInterface(name)
            val wifiOrAp = isWifiOrHotspotInterface(name)
            val p2p = name.startsWith("p2p")
            val wiredEth = isWiredEthernetInterface(name) || (candidate.isEthernetTransport && !usb)
            return when {
                candidate.isWifiTransport && !usb && !p2p -> 0
                wifiOrAp && candidate.isSiteLocal -> 1
                wiredEth && candidate.isSiteLocal -> 2
                wifiOrAp -> 3
                p2p && candidate.isSiteLocal -> 4
                candidate.isEthernetTransport && !usb && candidate.isSiteLocal -> 5
                candidate.isSiteLocal && !usb -> 6
                usb && candidate.isSiteLocal -> 7
                else -> Int.MAX_VALUE
            }
        }

        internal fun selectPreferredLanIpv4(candidates: List<InterfaceIpCandidate>): String? =
            candidates
                .mapNotNull { candidate ->
                    val rank = rankCandidate(candidate)
                    if (rank == Int.MAX_VALUE) null else rank to candidate
                }
                .groupBy { (_, candidate) -> candidate.ipAddress }
                .values
                .map { entries -> entries.minBy { (rank, _) -> rank } }
                .minByOrNull { (rank, _) -> rank }
                ?.second
                ?.ipAddress

        fun findLanIpv4Address(context: Context): String? {
            val candidates = ArrayList<InterfaceIpCandidate>()
            val manager = context.getSystemService(ConnectivityManager::class.java)
            if (manager != null) {
                val networks = (listOfNotNull(manager.activeNetwork) + manager.allNetworks).distinct()
                for (network in networks) {
                    val caps = manager.getNetworkCapabilities(network) ?: continue
                    val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    val isEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    if (!isWifi && !isEth) continue
                    val props = manager.getLinkProperties(network) ?: continue
                    val ifaceName = props.interfaceName.orEmpty()
                    for (linkAddr in props.linkAddresses) {
                        val addr = linkAddr.address as? Inet4Address ?: continue
                        if (addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                        val ip = addr.hostAddress ?: continue
                        candidates += InterfaceIpCandidate(
                            interfaceName = ifaceName,
                            ipAddress = ip,
                            isWifiTransport = isWifi,
                            isEthernetTransport = isEth,
                            isSiteLocal = addr.isSiteLocalAddress,
                        )
                    }
                }
            }

            // Include Android Wi-Fi hotspot / SoftAP interfaces (swlan0 / ap0 / wlan1) which may not appear in ConnectivityManager
            runCatching {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .filter { it.isUp && !it.isLoopback }
                    .forEach { iface ->
                        val ifaceName = iface.name.orEmpty()
                        for (addr in iface.inetAddresses.toList()) {
                            if (addr !is Inet4Address) continue
                            if (addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                            val ip = addr.hostAddress ?: continue
                            candidates += InterfaceIpCandidate(
                                interfaceName = ifaceName,
                                ipAddress = ip,
                                isSiteLocal = addr.isSiteLocalAddress,
                            )
                        }
                    }
            }

            return selectPreferredLanIpv4(candidates)
        }

        fun create(
            context: Context,
            httpClient: OkHttpClient = OkHttpClient(),
            onControlCommand: (String) -> Unit = {},
            onClientCountChanged: (Int) -> Unit = {},
        ): CastStreamServer {
            val address = findLanIpv4Address(context)
                ?: error("Connect your phone and TV to the same Wi-Fi or Hotspot")
            var server: CastStreamServer? = null
            try {
                server = try {
                    CastStreamServer(
                        context = context,
                        address = address,
                        port = DEFAULT_TV_PORT,
                        httpClient = httpClient,
                        onControlCommand = onControlCommand,
                        onClientCountChanged = onClientCountChanged,
                    ).also { it.start(SOCKET_TIMEOUT_MS, true) }
                } catch (_: Exception) {
                    CastStreamServer(
                        context = context,
                        address = address,
                        port = 0,
                        httpClient = httpClient,
                        onControlCommand = onControlCommand,
                        onClientCountChanged = onClientCountChanged,
                    ).also { it.start(SOCKET_TIMEOUT_MS, true) }
                }
                server.wakeLock.acquire()
                server.wifiLock.acquire()
                Log.i(TAG, "Cast server started on LAN")
                return server
            } catch (error: Exception) {
                server?.stop()
                throw error
            }
        }
    }
}

/** Each physical data line must remain part of the same SSE event, even for pretty JSON. */
internal fun castSseFrame(event: String, json: String): ByteArray {
    require(event == "state" || event == "lyrics")
    return buildString {
        append("event: ").append(event).append('\n')
        for (line in json.lineSequence()) append("data: ").append(line).append('\n')
        append('\n')
    }.toByteArray(StandardCharsets.UTF_8)
}
