package com.neonsong.app.playback.cast

import java.security.MessageDigest
import java.util.UUID

/** The TV link can control playback. Receiver media links grant read-only access. */
internal class CastSessionAccess {
    private data class TvPair(val controls: String, val media: String)
    @Volatile private var media = newKey()
    @Volatile private var tv: TvPair? = null

    private fun newKey() = UUID.randomUUID().toString()
    fun enableTv(): String = TvPair(newKey(), newKey()).also { tv = it }.controls
    fun disableTv() { tv = null }
    fun rotateReceiver() { media = newKey() }
    fun mediaPath(path: String): String = "/media/$media$path"

    // A browser pairing must never receive the independent Chromecast capability.
    fun tvMediaPath(path: String): String? {
        val key = tv?.media ?: return null
        val prefix = mediaPath("/")
        if (!path.startsWith(prefix)) return null
        return "/media/$key/" + path.removePrefix(prefix)
    }

    fun authorize(path: String, host: String?, origin: String?, expectedHost: String): String? {
        if (host != expectedHost) return null
        val isMedia = path.startsWith("/media/")
        if (origin != null && origin != "http://$expectedHost" &&
            !(isMedia && origin == RECEIVER_ORIGIN)) return null
        if (path == "/tv" || path == "/" || path == "/favicon.ico") return path
        if (!isMedia && !path.startsWith("/paired/")) return null
        val start = if (isMedia) 7 else 8
        val end = path.indexOf('/', start)
        if (end - start != 36) return null
        val presented = path.substring(start, end).toByteArray()
        fun matches(key: String?) = key != null && MessageDigest.isEqual(key.toByteArray(), presented)
        if (isMedia) {
            if (!matches(media) && (origin == RECEIVER_ORIGIN || !matches(tv?.media))) return null
        } else if (!matches(tv?.controls)) return null
        val route = path.substring(end)
        return when {
            isMedia -> route.takeIf { it.startsWith("/stream/") || it.startsWith("/artwork/") || it.startsWith("/lyrics/") }
            route == "/api/state" || route == "/api/lyrics" || route == "/events" || route == "/api/control" -> route
            else -> null
        }
    }

    companion object {
        const val RECEIVER_ORIGIN = "https://www.gstatic.com"
    }
}
