package com.neonsong.app.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import com.neonsong.app.data.desktop.RemotePlayer
import com.neonsong.app.data.desktop.Transport
import com.neonsong.app.data.tvlink.TvCommand
import com.neonsong.app.data.tvlink.transferableSong
import com.neonsong.app.data.tvlink.tvCommand
import com.neonsong.app.ui.theme.GlassTonalActionButton
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface

internal val LocalTvRemote = compositionLocalOf<DesktopRemoteViewModel?> { null }

@Composable
internal fun rememberTvRemote(): DesktopRemoteViewModel {
    val model: DesktopRemoteViewModel = hiltViewModel(key = "neon-tv-remote")
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, model) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) { model.whileVisible(tv = true, host = true) }
    }
    return model
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TvPlaybackBar(modifier: Modifier) {
    val model = LocalTvRemote.current ?: return
    var expanded by remember { mutableStateOf(false) }
    if (expanded) {
        ModalBottomSheet(onDismissRequest = { expanded = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            DesktopRemoteContent(PaddingValues(16.dp), model = model, tv = true)
        }
    }
    val player = model.player ?: return
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().liquidGlassSurface(
            shape = SquircleShape(20.dp), accentTint = colors.primary, interactive = true,
            onClick = { expanded = true },
        ).padding(start = 14.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Tv, "Open TV controls", tint = colors.primary)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text("Neon Song TV", color = colors.primary, style = MaterialTheme.typography.labelSmall)
            Text(player.current?.title ?: "Choose a song", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
        }
        if (player.current != null) TransportButtons(player, model, compact = true)
        else Icon(Icons.Rounded.ExpandMore, "Show devices", Modifier.padding(end = 10.dp))
    }
}

@Composable
private fun TransportButtons(player: RemotePlayer, model: DesktopRemoteViewModel, compact: Boolean) {
    val middle = if (player.isPlaying) Transport.Pause else Transport.Play
    fun send(action: Transport) = model.remote { transport(action) }
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 12.dp)) {
        IconButton({ send(Transport.Previous) }, enabled = !model.busy) {
            Icon(Icons.Rounded.SkipPrevious, "Previous on TV")
        }
        FilledIconButton({ send(middle) }, enabled = !model.busy, modifier = Modifier.size(if (compact) 44.dp else 60.dp)) {
            Icon(if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                "${middle.name} on TV", Modifier.size(if (compact) 24.dp else 34.dp))
        }
        IconButton({ send(Transport.Next) }, enabled = !model.busy) {
            Icon(Icons.Rounded.SkipNext, "Next on TV")
        }
    }
}

@Composable
internal fun TvPlaybackControls(player: RemotePlayer, model: DesktopRemoteViewModel) {
    val transferable = player.transferableSong()
    val colors = MaterialTheme.colorScheme
    var seek by remember(player.session, player.currentIndex, player.current) { mutableStateOf<Float?>(null) }
    var level by remember(player.session) { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth().liquidGlassSurface(SquircleShape(24.dp), accentTint = colors.primary)
        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(64.dp).clip(SquircleShape(13.dp)).background(colors.primaryContainer),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Tv, null, tint = colors.onPrimaryContainer)
                if (transferable != null) AsyncImage(transferable.playable().artworkUrl, null,
                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Column(Modifier.weight(1f)) {
                Text(if (player.isBuffering) "Buffering on TV…" else "Neon Song TV",
                    style = MaterialTheme.typography.labelMedium, color = colors.primary)
                Text(player.current?.title ?: "Ready to play", fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(player.current?.artist ?: "Send a song or search below", style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (player.durationMs > 0L) {
            val fraction = seek ?: (player.positionMs.toFloat() / player.durationMs).coerceIn(0f, 1f)
            Slider(fraction, { seek = it }, enabled = !model.busy, onValueChangeFinished = {
                seek?.let { target -> model.remote { seek((target * player.durationMs).toLong().coerceAtMost(player.durationMs)) } }
                seek = null
            })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(clock((fraction * player.durationMs).toLong()), style = MaterialTheme.typography.labelSmall)
                Text(clock(player.durationMs), style = MaterialTheme.typography.labelSmall)
            }
        }
        if (player.current != null || !player.queue.isNullOrEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                if (player.tvShuffle != null) IconToggleButton(player.tvShuffle, {
                    model.remote { tvCommand(TvCommand("shuffle")) }
                }, enabled = !model.busy) {
                    Icon(Icons.Rounded.Shuffle, "Shuffle TV queue")
                }
                TransportButtons(player, model, compact = false)
                if (player.tvRepeat != null) IconButton({
                    model.remote { tvCommand(TvCommand("repeat")) }
                }, enabled = !model.busy) {
                    Icon(if (player.tvRepeat == 1) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        "Cycle TV repeat", tint = if (player.tvRepeat == 0) colors.onSurface else colors.primary)
                }
            }
        }
        if (player.fixedVolume) Text("Use the TV remote for volume.", style = MaterialTheme.typography.bodySmall)
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Rounded.VolumeUp, "TV volume")
            Slider(level ?: player.volume.toFloat(), { level = it }, Modifier.weight(1f), enabled = !model.busy,
                onValueChangeFinished = {
                    level?.let { target -> model.remote { volume(target.toDouble()) } }
                    level = null
                })
            Text("${((level ?: player.volume.toFloat()) * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        }
        if (transferable != null) {
            GlassTonalActionButton({ model.playHere(player) }, Modifier.fillMaxWidth(), enabled = !model.busy) {
                Icon(Icons.Rounded.PhoneAndroid, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Continue on this phone")
            }
        }
    }
}
