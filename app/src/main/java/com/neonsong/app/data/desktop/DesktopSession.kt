package com.neonsong.app.data.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

internal fun String.isDesktopId() =
    length == 36 && runCatching { UUID.fromString(this).toString() == this }.getOrDefault(false)

internal fun String.isMetadata() = length <= 1024 && none { it.isISOControl() && it != '\n' && it != '\t' }

@Serializable
internal data class RemoteTrack(val title: String, val artist: String, val id: String? = null) {
    init { require(title.isMetadata() && artist.isMetadata() && (id == null || id.isDesktopId())) }
}

@Serializable
internal data class RemotePlayer(
    val session: String,
    val queueVersion: Long,
    val currentIndex: Int,
    val current: RemoteTrack?,
    val queue: List<RemoteTrack>?,
    val positionMs: Long,
    val durationMs: Long,
    val volume: Double,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val librarySyncEnabled: Boolean = false,
    val fixedVolume: Boolean = false,
    val tvVideoId: String? = null,
    val tvShuffle: Boolean? = null,
    val tvRepeat: Int? = null,
) {
    init {
        require(session.isDesktopId() && queueVersion >= 0 && currentIndex >= -1)
        require(positionMs >= 0 && durationMs >= 0 && volume in 0.0..1.0)
    }
}

internal enum class Transport { Play, Pause, Next, Previous }

internal class DesktopSession(
    internal val exchange: suspend (String, String?, Map<String, String>, Long) -> String,
) {
    suspend fun player(previous: RemotePlayer?): RemotePlayer = withContext(Dispatchers.Default) {
        val query = previous?.let {
            mapOf("session" to it.session, "queueVersion" to it.queueVersion.toString())
        }.orEmpty()
        val latest = desktopJson.decodeFromString<RemotePlayer>(exchange("state", null, query, 4_194_304))
        val tracks = latest.queue ?: run {
            require(previous != null && previous.session == latest.session && previous.queueVersion == latest.queueVersion)
            requireNotNull(previous.queue)
        }
        require(tracks.size <= 20_000 && (latest.currentIndex in tracks.indices || latest.current == null))
        latest.copy(queue = tracks)
    }

    suspend fun search(text: String): List<RemoteTrack> {
        require(text.trim().toByteArray().size in 1..320)
        val reply = exchange("search", null, mapOf("q" to text.trim()), 256_000)
        return desktopJson.decodeFromString<List<RemoteTrack>>(reply).also { hits ->
            require(hits.size <= 30 && hits.all { it.id != null })
        }
    }

    suspend fun transport(key: Transport) = command(key.name.lowercase())
    suspend fun seek(position: Long) = command("seek") {
        require(position >= 0)
        put("positionMs", position)
    }

    suspend fun volume(level: Double) = command("volume") {
        require(level in 0.0..1.0)
        put("volume", level)
    }

    suspend fun select(player: RemotePlayer, index: Int) = command("select") {
        require(index in requireNotNull(player.queue).indices)
        put("index", index)
        put("queueVersion", player.queueVersion)
        put("session", player.session)
    }

    suspend fun enqueue(hit: RemoteTrack) = command("add") { put("id", requireNotNull(hit.id)) }

    private suspend fun command(action: String, fields: JsonObjectBuilder.() -> Unit = {}) {
        val payload = buildJsonObject {
            put("action", action)
            fields()
        }
        exchange("command", payload.toString(), emptyMap(), 4096)
    }
}
