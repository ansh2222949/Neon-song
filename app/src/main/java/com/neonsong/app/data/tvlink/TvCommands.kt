package com.neonsong.app.data.tvlink

import com.neonsong.app.data.desktop.DesktopSession
import com.neonsong.app.data.desktop.RemotePlayer
import com.neonsong.app.data.desktop.isMetadata
import com.neonsong.app.playback.PlayableTrack
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class PhoneSong(
    val title: String, val artist: String, val videoId: String, val positionMs: Long,
) {
    init {
        require(title.isNotBlank() && title.isMetadata() && artist.isMetadata())
        require(videoId.matches(Regex("[A-Za-z0-9_-]{11}")))
        require(positionMs in 0..2_678_400_000L)
    }

    fun playable() = PlayableTrack(title, artist, videoId = videoId,
        artworkUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg")

    companion object {
        fun from(song: PlayableTrack?, position: Long): PhoneSong? {
            if (song == null || song.playbackUrl != null || song.videoId.isNullOrBlank()) return null
            return runCatching { PhoneSong(song.title, song.artist, song.videoId, position) }.getOrNull()
        }
    }
}

@Serializable
internal class TvCommand(
    val action: String,
    val positionMs: Long? = null,
    val volume: Double? = null,
    val index: Int? = null,
    val queueVersion: Long? = null,
    val session: String? = null,
    val to: Int? = null,
    val id: String? = null,
)

internal fun RemotePlayer.transferableSong(): PhoneSong? {
    val track = current ?: return null
    val id = tvVideoId ?: return null
    if (currentIndex !in queue.orEmpty().indices) return null
    return runCatching { PhoneSong(track.title, track.artist, id, positionMs) }.getOrNull()
}

internal suspend fun DesktopSession.tvCommand(command: TvCommand) {
    exchange("command", Json.encodeToString(command), emptyMap(), 4096)
}

internal suspend fun DesktopSession.pauseTransferredSong(player: RemotePlayer) {
    val song = requireNotNull(player.transferableSong())
    tvCommand(TvCommand("pauseTransferred", index = player.currentIndex, session = player.session,
        queueVersion = player.queueVersion, id = song.videoId))
}

internal suspend fun DesktopSession.changeQueue(state: RemotePlayer, index: Int, to: Int?) {
    val tracks = requireNotNull(state.queue)
    require(index in tracks.indices && (to == null || to in tracks.indices))
    val command = TvCommand(if (to == null) "remove" else "move", index = index, to = to,
        session = state.session, queueVersion = state.queueVersion)
    exchange("command", Json.encodeToString(command), emptyMap(), 4096)
}

internal suspend fun DesktopSession.sendSong(song: PhoneSong, queueOnly: Boolean) {
    exchange(if (queueOnly) "enqueue" else "handoff", Json.encodeToString(song), emptyMap(), 4096)
}
