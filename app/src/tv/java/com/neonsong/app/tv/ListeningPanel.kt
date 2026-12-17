package com.neonsong.app.tv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.lyrics.LyricsResult
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.common.ArtworkImage
import com.neonsong.app.ui.theme.LocalNeonCorners
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun ListeningPanel(model: TelevisionLibrary) {
    val controls = model.playback
    val now by controls.state.collectAsStateWithLifecycle()
    val liked by model.likes.likedTrackKeys.collectAsStateWithLifecycle()
    val song = now.current
    if (song == null) {
        Text("Choose a song from Home, Search or Library.")
        return
    }
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        ArtworkImage(song.title, song.artist, song.artworkUrl, Icons.Filled.MusicNote,
            Modifier.weight(.8f).widthIn(max = 310.dp).aspectRatio(1f).clip(LocalNeonCorners.current.card))
        Column(Modifier.weight(1.2f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(song.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2)
            Text(song.artist, color = MaterialTheme.colorScheme.primary, maxLines = 1)
            Text(if (now.isBuffering) "Buffering…" else "${time(now.positionMs)} / ${time(now.durationMs)}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteButton("Previous") { controls.previous() }
                RemoteButton(if (now.isPlaying) "Pause" else "Play", selected = true) { controls.togglePlayPause() }
                RemoteButton("Next") { controls.next() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteButton("−10 s") { controls.skipBy(-10000) }
                RemoteButton("+10 s") { controls.skipBy(10000) }
                if (song.playbackUrl == null) {
                    val track = song.generated()
                    RemoteButton(if (track.key in liked) "Unlike" else "Like") { model.edit { model.likes.toggle(track) } }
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
    val state by queue.state.collectAsStateWithLifecycle()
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
                RemoteButton(track.title, Modifier.weight(1f), selected = index == state.currentIndex, detail = track.artist) {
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
internal fun LyricsPanel(model: TelevisionLibrary, song: PlayableTrack?) {
    if (song == null) {
        Text("Play a song to view lyrics.")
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
