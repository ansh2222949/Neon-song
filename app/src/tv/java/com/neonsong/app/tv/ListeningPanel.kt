package com.neonsong.app.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.lyrics.LyricsResult
import com.neonsong.app.playback.PlayableTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun ListeningPanel(model: TelevisionLibrary, navigate: (Destination) -> Unit) {
    val controls = model.playback
    val now by remember(controls) {
        controls.state.map { it.copy(positionMs = 0L, bufferedPositionMs = 0L) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(controls.state.value)
    val liked by model.likes.likedTrackKeys.collectAsStateWithLifecycle()
    val song = now.current
    if (song == null) {
        MusicSpotlight(model, navigate, "Choose a song")
        return
    }
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        key(song.stableId) {
            RecordSleeve(song, now.isPlaying, Modifier.weight(1f).height(298.dp).padding(14.dp))
        }
        Column(Modifier.weight(1.1f).verticalScroll(rememberScrollState()).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(song.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = MaterialTheme.colorScheme.primary, maxLines = 1)
            PlaybackTimeline(model, now.durationMs, now.isBuffering)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                RemoteButton("Previous", Modifier.size(46.dp), icon = Icons.Rounded.SkipPrevious, iconOnly = true) {
                    controls.previous()
                }
                RemoteButton("Back 10 seconds", Modifier.size(46.dp), icon = Icons.Rounded.Replay10,
                    iconOnly = true) { controls.skipBy(-10000) }
                RemoteButton(if (now.isPlaying) "Pause" else "Play", Modifier.size(60.dp), selected = true,
                    icon = if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, iconOnly = true) {
                    controls.togglePlayPause()
                }
                RemoteButton("Forward 10 seconds", Modifier.size(46.dp), icon = Icons.Rounded.Forward10,
                    iconOnly = true) { controls.skipBy(10000) }
                RemoteButton("Next", Modifier.size(46.dp), icon = Icons.Rounded.SkipNext, iconOnly = true) {
                    controls.next()
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteButton("Lyrics", icon = Destination.Lyrics.icon) { navigate(Destination.Lyrics) }
                RemoteButton("Queue", icon = Destination.Queue.icon) { navigate(Destination.Queue) }
                if (song.playbackUrl == null) {
                    val track = song.generated()
                    RemoteButton(if (track.key in liked) "Unlike" else "Like", selected = track.key in liked,
                        icon = Icons.Rounded.Favorite) { model.edit { model.likes.toggle(track) } }
                }
            }
            key(song) { OfflineControl(model.transfers, song) }
            Text(listOfNotNull(now.audioCodec, now.bitDepth?.let { "$it bit" },
                now.samplingRateKHz?.let { "$it kHz" }, if (now.isLossless) "Lossless" else null)
                .joinToString(" · "))
            now.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun PlaybackTimeline(model: TelevisionLibrary, duration: Long, buffering: Boolean) {
    val state = model.playback.state.collectAsStateWithLifecycle()
    val seconds by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.positionMs / 1000L } }
    val accent = MaterialTheme.colorScheme.primary
    val rail = MaterialTheme.colorScheme.onSurface.copy(.22f)
    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val fraction = (state.value.positionMs.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
        val end = Offset(size.width * (if (duration > 0) fraction else 0f), center.y)
        drawLine(rail, Offset(0f, center.y), Offset(size.width, center.y), 4.dp.toPx(), StrokeCap.Round)
        drawLine(accent, Offset(0f, center.y), end, 4.dp.toPx(), StrokeCap.Round)
        drawCircle(accent, 5.dp.toPx(), end)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(if (buffering) "Buffering…" else time(seconds * 1000), style = MaterialTheme.typography.labelMedium)
        Text(time(duration), style = MaterialTheme.typography.labelMedium)
    }
}

private fun time(ms: Long) = "${ms.coerceAtLeast(0) / 60000}:${(ms.coerceAtLeast(0) / 1000 % 60).toString().padStart(2, '0')}"

@Composable
private fun OfflineControl(transfers: TelevisionDownloads, song: PlayableTrack) {
    val observed by remember(song) { transfers.observe(song) }.collectAsStateWithLifecycle(null)
    when (val state = observed ?: return) {
        OfflineState.Available -> Text("Available offline")
        OfflineState.Ready -> RemoteButton("Download") { transfers.select(song, state) }
        OfflineState.Failed -> RemoteButton("Retry download") { transfers.select(song, state) }
        is OfflineState.Saving -> RemoteButton(
            "Cancel download",
            detail = if (state.waiting) "Waiting for connection" else "${state.percent}%",
        ) { transfers.select(song, state) }
    }
}

@Composable
internal fun QueueEditor(model: TelevisionLibrary) {
    val queue = model.queue
    val state by remember(queue) {
        queue.state.map { it.copy(positionMs = 0L, bufferedPositionMs = 0L) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(queue.state.value)
    val songs = state.queue
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteButton("Shuffle", selected = state.shuffleEnabled) { queue.toggleShuffle() }
                val repeat = when (state.repeatMode) { 1 -> "one"; 2 -> "all"; else -> "off" }
                RemoteButton("Repeat $repeat") { queue.cycleRepeatMode() }
                RemoteButton("Clear upcoming") { queue.clearUpcoming() }
            }
        }
        if (songs.isEmpty()) item { Text("Your queue is empty.") }
        itemsIndexed(songs) { index, track ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteButton(track.title, Modifier.weight(1f), selected = index == state.currentIndex, detail = track.artist, artwork = track) {
                    queue.seekToQueueItem(index)
                }
                if (index > 0) RemoteButton("Up") { queue.moveQueueItem(index, index - 1) }
                if (index < songs.lastIndex) RemoteButton("Down") { queue.moveQueueItem(index, index + 1) }
                RemoteButton("Remove") { queue.removeQueueItem(index) }
            }
        }
    }
}

@Composable
internal fun LyricsPanel(model: TelevisionLibrary, song: PlayableTrack?, navigate: (Destination) -> Unit) {
    if (song == null) {
        MusicSpotlight(model, navigate, "Play a song for lyrics")
        return
    }
    val result by produceState<LyricsResult?>(null, song.stableId) {
        value = null
        value = try {
            model.lyrics.getLyrics(song.title, song.artist, song.album,
                song.durationMs?.div(1000)?.toInt(), videoId = song.videoId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LyricsResult.Empty
        }
    }
    val lyrics = result as? LyricsResult.Success
    val lines = lyrics?.lines.orEmpty()
    val active by remember(lines) {
        model.playback.state.map { now ->
            lines.indexOfLast { it.timeMs <= now.positionMs }
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(-1)
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (lines.isEmpty()) {
            val plain = lyrics?.plainLyrics ?: if (result == null) "Finding lyrics…" else "No lyrics available."
            itemsIndexed(plain.lines()) { _, text ->
                Text(text, Modifier.fillMaxWidth().focusable())
            }
        } else {
            itemsIndexed(lines) { index, line ->
                if (lyrics?.isSynced == true) {
                    RemoteButton(line.text, Modifier.fillMaxWidth(), selected = index == active) {
                        model.playback.seekTo(line.timeMs.coerceAtLeast(0))
                    }
                } else Text(line.text, Modifier.focusable())
            }
        }
    }
}
