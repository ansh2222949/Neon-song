package com.neonsong.app.data.music

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.localization.Localization
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared thread-safe initializer for process-global [NewPipe].
 * Ensures concurrent Music and Watch callers initialize [NewPipe] at most once
 * while allowing the first caller to supply its own [Downloader].
 */
internal object NewPipeInitializer {
    private val lock = Any()

    fun ensureInitialized(
        downloaderFactory: () -> Downloader,
        localization: Localization = Localization.DEFAULT,
    ): Boolean = ensureInitializedWith(
        isInitialized = { NewPipe.getDownloader() != null },
        init = { NewPipe.init(downloaderFactory(), localization) },
    )

    internal fun ensureInitializedWith(
        isInitialized: () -> Boolean,
        init: () -> Unit,
    ): Boolean {
        if (isInitialized()) return false
        synchronized(lock) {
            if (isInitialized()) return false
            init()
            return true
        }
    }
}

/**
 * Caches NewPipe `/youtubei/v1/visitor_id` POST responses per `(endpoint, client payload)`
 * so repeated NewPipe extractions do not re-fetch fresh visitor IDs every video/short.
 */
internal object NewPipeVisitorIdCache {
    private const val VISITOR_ID_TTL_MS = 30 * 60_000L

    internal data class CachedVisitorResponse(
        val expiresAtMs: Long,
        val headers: Map<String, List<String>>,
        val body: String,
        val latestUrl: String,
    )

    private val entries = ConcurrentHashMap<String, CachedVisitorResponse>()

    fun clear() = entries.clear()

    private fun cacheKey(url: String, method: String, data: ByteArray?): String? {
        if (!method.equals("POST", ignoreCase = true) || !url.contains("/youtubei/v1/visitor_id")) {
            return null
        }
        val payload = data?.decodeToString().orEmpty()
        return "${url.substringBefore('?')}|${payload.hashCode()}|${payload.length}"
    }

    fun getIfPresent(
        url: String,
        method: String,
        data: ByteArray?,
        nowMs: Long = System.currentTimeMillis(),
    ): CachedVisitorResponse? {
        val key = cacheKey(url, method, data) ?: return null
        val cached = entries[key] ?: return null
        if (nowMs >= cached.expiresAtMs) {
            entries.remove(key, cached)
            return null
        }
        return cached
    }

    fun putIfValid(
        url: String,
        method: String,
        data: ByteArray?,
        code: Int,
        headers: Map<String, List<String>>,
        body: String,
        latestUrl: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (code != 200 || !body.contains("visitorData")) return
        val key = cacheKey(url, method, data) ?: return
        entries[key] = CachedVisitorResponse(
            expiresAtMs = nowMs + VISITOR_ID_TTL_MS,
            headers = headers,
            body = body,
            latestUrl = latestUrl,
        )
    }
}
