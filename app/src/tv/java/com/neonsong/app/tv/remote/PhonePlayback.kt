package com.neonsong.app.tv.remote

import android.content.Context
import android.media.AudioManager
import com.neonsong.app.core.contracts.PlaybackController
import com.neonsong.app.core.contracts.QueueController
import com.neonsong.app.data.desktop.DesktopLibrary
import com.neonsong.app.data.desktop.DesktopStatus
import com.neonsong.app.data.desktop.RemotePlayer
import com.neonsong.app.data.desktop.RemoteTrack
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.tvlink.PhoneSong
import com.neonsong.app.data.tvlink.TvCommand
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlayableTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import kotlin.math.roundToInt

internal class PhonePlayback @Inject constructor(
    @ApplicationContext context: Context,
    private val player: PlaybackController,
    private val queue: QueueController,
    private val catalog: InnerTubeMusicApi,
    private val library: DesktopLibrary,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val music = AudioManager.STREAM_MUSIC

    fun newSession(canSync: () -> Boolean): PhoneRequestHandler {
        val exchange = PhoneLibrary(library::receive)
        val results = mutableMapOf<String, PlayableTrack>()
        val queueState = QueueSnapshot()
        return PhoneRequestHandler { request, body ->
            when (request.route) {
                "state" -> {
                    val max = audio.getStreamMaxVolume(music)
                    val level = audio.getStreamVolume(music).toDouble() / max.coerceAtLeast(1)
                    val now = player.state.value
                    val snapshot = queueState.read(now, request.query, level.coerceIn(0.0, 1.0),
                        audio.isVolumeFixed || max == 0, canSync())
                    Json.encodeToString(snapshot)
                }
                "command" -> {
                    val command = Json.decodeFromString<TvCommand>(requireNotNull(body))
                    withContext(Dispatchers.Main.immediate) {
                        when (command.action) {
                            "play" -> player.resume()
                            "pause" -> player.pause()
                            "previous" -> player.previous()
                            "next" -> player.next()
                            "volume" -> {
                                val value = requireNotNull(command.volume)
                                require(value in 0.0..1.0 && !audio.isVolumeFixed)
                                audio.setStreamVolume(music, (value * audio.getStreamMaxVolume(music)).roundToInt(), 0)
                            }
                            "seek" -> {
                                val target = requireNotNull(command.positionMs)
                                require(target in 0..player.state.value.durationMs)
                                player.seekTo(target)
                            }
                            "shuffle" -> queue.toggleShuffle()
                            "repeat" -> queue.cycleRepeatMode()
                            "pauseTransferred" -> {
                                queueState.checkTransfer(command, player.state.value)
                                player.pause()
                            }
                            "playResult" -> {
                                val result = requireNotNull(results[command.id])
                                handoff(requireNotNull(PhoneSong.from(result, 0)))
                            }
                            "add" -> queue.addToQueue(requireNotNull(results[command.id]))
                            else -> queueState.edit(command, queue)
                        }
                    }
                    ""
                }
                "search" -> {
                    val text = requireNotNull(request.query["q"]).trim()
                    require(text.toByteArray().size in 1..320)
                    results.clear()
                    val songs = catalog.searchSongs(text, throwOnError = true).take(30)
                    Json.encodeToString(songs.map { item ->
                        val id = UUID.randomUUID().toString()
                        results[id] = PhoneSong(item.title, item.artist, item.videoId, 0).playable()
                        RemoteTrack(item.title, item.artist, id)
                    })
                }
                "handoff", "enqueue" -> {
                    val song = Json.decodeFromString<PhoneSong>(requireNotNull(body))
                    if (request.route == "enqueue") queue.addToQueue(song.playable())
                    else handoff(song)
                    ""
                }
                "library" -> {
                    if (!canSync()) throw DesktopStatus(403)
                    exchange.exchange(body, request.query)
                }
                else -> throw DesktopStatus(404)
            }
        }
    }

    private suspend fun handoff(song: PhoneSong) = withContext(Dispatchers.Main.immediate) {
        queue.playQueue(listOf(song.playable()), 0, "Phone")
        val ready = withTimeoutOrNull(24_000) {
            player.state.first {
                it.current?.videoId == song.videoId && (it.error != null || it.isPlaying && !it.isBuffering)
            }
        }
        if (ready == null || ready.error != null || player.state.value.current?.videoId != song.videoId) {
            throw DesktopStatus(422)
        }
        val limit = ready.durationMs.takeIf { it > 0 } ?: song.positionMs
        if (song.positionMs > 0) player.seekTo(song.positionMs.coerceAtMost(limit))
    }
}

internal class QueueSnapshot {
    private val session = UUID.randomUUID().toString()
    private var tracks = emptyList<PlayableTrack>()
    private var version = 0L

    fun read(
        now: MusicPlayerState,
        query: Map<String, String>,
        volume: Double,
        fixed: Boolean,
        sync: Boolean,
    ): RemotePlayer {
        if (tracks != now.queue) {
            version++
            tracks = now.queue.toList()
        }
        val changed = query["session"] != session || query["queueVersion"] != version.toString()
        fun row(song: PlayableTrack) = RemoteTrack(song.title.take(1024), song.artist.take(1024))
        return RemotePlayer(session, version, now.currentIndex, now.current?.let(::row),
            if (changed) tracks.map(::row) else null, now.positionMs.coerceAtLeast(0), now.durationMs.coerceAtLeast(0),
            volume, now.isPlaying, now.isBuffering, sync, fixed,
            tvVideoId = PhoneSong.from(now.current, 0)?.videoId,
            tvShuffle = now.shuffleEnabled, tvRepeat = now.repeatMode)
    }

    fun checkTransfer(command: TvCommand, now: MusicPlayerState) {
        if (command.session != session || command.queueVersion != version || tracks != now.queue ||
            command.index != now.currentIndex || now.currentIndex !in tracks.indices ||
            command.id == null || PhoneSong.from(now.current, 0)?.videoId != command.id
        ) throw DesktopStatus(409)
    }

    fun edit(command: TvCommand, queue: QueueController) {
        if (command.session != session || command.queueVersion != version || queue.state.value.queue != tracks) {
            throw DesktopStatus(409)
        }
        val index = requireNotNull(command.index)
        require(index in tracks.indices)
        when (command.action) {
            "select" -> queue.seekToQueueItem(index)
            "remove" -> queue.removeQueueItem(index)
            "move" -> queue.moveQueueItem(index, requireNotNull(command.to).also { require(it in tracks.indices) })
            else -> throw DesktopStatus(400)
        }
    }
}
