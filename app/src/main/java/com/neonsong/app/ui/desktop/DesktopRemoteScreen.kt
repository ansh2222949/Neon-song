package com.neonsong.app.ui.desktop

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.desktop.isLanAddress
import com.neonsong.app.data.tvlink.PhoneSong
import com.neonsong.app.data.tvlink.changeQueue
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.lifecycle.repeatOnLifecycle
import com.neonsong.app.data.desktop.LinkState
import com.neonsong.app.data.desktop.PairingOffer
import com.neonsong.app.data.desktop.RemotePlayer
import com.neonsong.app.data.desktop.Transport
import com.neonsong.app.ui.common.LiquidGlassCard
import com.neonsong.app.ui.settings.SettingsGlassScaffold
import com.neonsong.app.ui.theme.GlassActionButton
import com.neonsong.app.ui.theme.GlassTonalActionButton
import com.neonsong.app.ui.theme.LocalNeonCorners
import java.text.DateFormat
import java.util.Date

@Composable
internal fun DesktopRemoteScreen(onBack: () -> Unit, model: DesktopRemoteViewModel = hiltViewModel(), tv: Boolean = false) {
    val scroll = rememberLazyListState()
    SettingsGlassScaffold(title = if (tv) "TV remote" else "Desktop sync", onBack = onBack, listState = scroll) { padding, _ ->
        DesktopRemoteContent(padding, scroll, if (tv) LocalTvRemote.current ?: model else model, tv)
    }
}

@Composable
internal fun DesktopRemoteContent(
    padding: PaddingValues,
    scroll: LazyListState = rememberLazyListState(),
    model: DesktopRemoteViewModel = hiltViewModel(),
    tv: Boolean = false,
) {
    val owner = LocalLifecycleOwner.current
    val target = if (tv) "TV" else "Desktop"
    val hosted = tv && LocalTvRemote.current === model
    LaunchedEffect(owner, model, tv, hosted) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (hosted) model.whilePickerOpen() else model.whileVisible(tv)
        }
    }
    val snapshot = model.player
    LaunchedEffect(model.digits, model.notice) {
        if (model.digits != null || model.notice.isNotBlank()) scroll.animateScrollToItem(0)
    }
    LazyColumn(
        Modifier.fillMaxSize().imePadding(), state = scroll, contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("status") {
            if (model.notice.isNotBlank()) Text(model.notice, color = MaterialTheme.colorScheme.primary)
            if (model.busy && model.digits == null) Text("Working…")
            model.digits?.let {
                LiquidGlassCard(Modifier.fillMaxWidth()) {
                    Text("Check both screens", style = MaterialTheme.typography.titleLarge)
                    Text(it, style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
                    Text("Only select Allow on your TV if these six digits match.")
                    GlassTonalActionButton(model::cancelPairing) { Text("Cancel") }
                }
            }
        }
        if (tv && snapshot != null) {
            item("tv-player") { TvPlaybackControls(snapshot, model) }
            item("send") { SendToTelevision(model) }
        }
        itemsIndexed(model.devices) { index, name ->
            val active = model.selected == index
            LiquidGlassCard(Modifier.fillMaxWidth()) {
                Text(if (tv) "Neon Song TV · ${name.substringBefore(':')}" else name, style = MaterialTheme.typography.titleMedium)
                if (active) Text(when (model.status) {
                    LinkState.Connecting -> "Connecting…"
                    LinkState.Online -> "Connected"
                    LinkState.Retrying -> "Waiting for $target on the local network…"
                    LinkState.Revoked -> "Pairing revoked"
                    LinkState.Untrusted -> "Certificate changed. Verify $target and pair again."
                    LinkState.Invalid -> "Incompatible response"
                    LinkState.Offline -> "Disconnected"
                })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassTonalActionButton({ model.choose(if (active) -1 else index) }, Modifier.remoteFocus()) {
                        Text(if (active) "Disconnect" else "Connect")
                    }
                    GlassTonalActionButton({ model.forget(index) }, Modifier.remoteFocus()) { Text("Forget") }
                }
            }
        }
        if (snapshot != null) {
            if (!tv) item("player") { RemoteControls(snapshot, model) }
            item("library") {
                LiquidGlassCard(Modifier.fillMaxWidth()) {
                    Text("Merge library", style = MaterialTheme.typography.titleMedium)
                    Text("Share playlists, likes and listening history both ways. Removed songs can return when merged.")
                    if (snapshot.librarySyncEnabled) {
                        GlassActionButton(model::sync, Modifier.remoteFocus(), enabled = !model.busy) { Text("Sync both ways") }
                    } else Text(if (tv) "Turn on library sync in Pair phone on the TV." else "Enable library sync on Desktop first.")
                }
            }
            item("search") {
                var query by remember { mutableStateOf("") }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, { if (it.toByteArray().size <= 320) query = it },
                        Modifier.weight(1f), label = { Text("Search $target") }, singleLine = true)
                    GlassActionButton({ model.search(query) }, Modifier.remoteFocus(), enabled = !model.busy && query.isNotBlank()) {
                        Text("Search")
                    }
                }
            }
            items(model.hits) { hit ->
                LiquidGlassCard(Modifier.fillMaxWidth().remoteFocus(), enabled = !model.busy,
                    onClick = { model.remote { enqueue(hit) } }) {
                    Text("+  ${hit.title}", maxLines = 1)
                    Text(hit.artist, style = MaterialTheme.typography.bodySmall)
                    if (tv && snapshot.tvShuffle != null) {
                        GlassActionButton({ model.playResult(hit) }, enabled = !model.busy) { Text("Play on TV") }
                    }
                }
            }
            item("queue") { Text("$target queue", style = MaterialTheme.typography.titleLarge) }
            itemsIndexed(snapshot.queue.orEmpty()) { index, track ->
                LiquidGlassCard(Modifier.fillMaxWidth().remoteFocus(), enabled = !model.busy, onClick = {
                    model.remote { select(snapshot, index) }
                }) {
                    Text("${index + 1}   ${track.title}", maxLines = 1,
                        color = if (index == snapshot.currentIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    Text(track.artist, style = MaterialTheme.typography.bodySmall)
                    if (tv) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        fun change(to: Int?) = model.remote { changeQueue(snapshot, index, to) }
                        if (index > 0) GlassTonalActionButton({ change(index - 1) }) { Text("Up") }
                        if (index < snapshot.queue.orEmpty().lastIndex) GlassTonalActionButton({ change(index + 1) }) { Text("Down") }
                        GlassTonalActionButton({ change(null) }) { Text("Remove") }
                    }
                }
            }
        }
        if (!tv) item("pair") { PairComputer(model) }
        else if (model.digits == null) item("tv") { PairTelevision(model) }
        if (model.recent.isNotEmpty()) {
            item("history") { Text("Recent listens", style = MaterialTheme.typography.titleLarge) }
            items(model.recent, key = { it.eventKey }) {
                Text("${it.title} · ${it.artist}\n${DateFormat.getDateTimeInstance().format(Date(it.playedAtMillis))}",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun PairTelevision(model: DesktopRemoteViewModel) {
    var ip by remember { mutableStateOf("") }
    LiquidGlassCard(Modifier.fillMaxWidth()) {
        Text("Connect to Neon Song TV", style = MaterialTheme.typography.titleLarge)
        Text("On your TV, open Pair phone and select Start pairing. Use the same Wi-Fi or your phone’s hotspot.")
        model.nearby.forEach { address ->
            GlassActionButton({ model.pairTv(address) }, enabled = !model.busy) { Text("Pair TV · $address") }
        }
        GlassTonalActionButton(model::discover, enabled = !model.scanning && !model.busy) {
            Text(if (model.scanning) "Looking for TVs…" else "Find nearby TVs")
        }
        OutlinedTextField(ip, { ip = it.filter { c -> c in '0'..'9' || c == '.' }.take(15) },
            Modifier.fillMaxWidth(), label = { Text("TV IP address") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        GlassActionButton({ model.pairTv(ip) }, enabled = !model.busy && isLanAddress(ip)) { Text("Pair TV") }
    }
}

@Composable
private fun SendToTelevision(model: DesktopRemoteViewModel) {
    val song by remember(model) { model.phoneState.map { it.current }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(model.phoneState.value.current)
    LiquidGlassCard(Modifier.fillMaxWidth()) {
        Text("From this phone", style = MaterialTheme.typography.titleMedium)
        if (PhoneSong.from(song, 0) == null) {
            Text("Play a YouTube song on this phone to send it to your TV.")
        } else {
            Text(song?.title.orEmpty(), maxLines = 1)
            Text("Play on TV replaces the TV queue and pauses this phone once playback starts.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassActionButton({ model.sendToTv(false) }, enabled = !model.busy) { Text("Play on TV") }
                GlassTonalActionButton({ model.sendToTv(true) }, enabled = !model.busy) { Text("Queue +") }
            }
        }
    }
}

@Composable
private fun Modifier.remoteFocus(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val target = onFocusChanged { focused = it.isFocused }
    return if (focused) target.border(2.dp, MaterialTheme.colorScheme.onSurface, LocalNeonCorners.current.card) else target
}

@Composable
private fun PairComputer(model: DesktopRemoteViewModel) {
    var code by remember { mutableStateOf("") }
    val offer = remember(code) { PairingOffer.read(code) }
    LiquidGlassCard(Modifier.fillMaxWidth()) {
        Text("Pair a desktop", style = MaterialTheme.typography.titleLarge)
        Text("On the same Wi-Fi, open LAN Companion in LastWave Desktop and copy its pairing code. Approve only your own desktop.")
        GlassTonalActionButton(model::discover, Modifier.remoteFocus(), enabled = !model.scanning) {
            Text(if (model.scanning) "Listening…" else "Find nearby desktops")
        }
        model.nearby.forEach { Text("Nearby · $it") }
        OutlinedTextField(
            value = code, onValueChange = { code = it.take(160) }, modifier = Modifier.fillMaxWidth(),
            label = { Text("LW1 pairing code") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation(),
            isError = code.isNotBlank() && offer == null,
        )
        offer?.let { pending ->
            Text("Pairing replaces the phone currently authorized on this desktop.")
            GlassActionButton(onClick = { code = ""; model.pair(pending) }, modifier = Modifier.remoteFocus(), enabled = !model.busy) {
                Text("Authorize ${pending.address.label}")
            }
        }
        Text("Forget removes access here. Revoke the phone on Desktop to invalidate its grant.",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun RemoteControls(player: RemotePlayer, model: DesktopRemoteViewModel) {
    var position by remember(player.session, player.currentIndex, player.current) { mutableStateOf<Float?>(null) }
    var volume by remember(player.session) { mutableStateOf<Float?>(null) }
    LiquidGlassCard(Modifier.fillMaxWidth()) {
        Text(player.current?.title ?: "Nothing playing", style = MaterialTheme.typography.titleLarge)
        Text(if (player.isBuffering) "Buffering…" else player.current?.artist.orEmpty())
        if (player.durationMs > 0) {
            val fraction = position ?: (player.positionMs.toFloat() / player.durationMs).coerceIn(0f, 1f)
            Text("${clock((fraction * player.durationMs).toLong())} / ${clock(player.durationMs)}")
            Slider(fraction, { position = it }, Modifier.remoteFocus(), enabled = !model.busy, onValueChangeFinished = {
                position?.let { model.remote { seek((it * player.durationMs).toLong()) } }
                position = null
            })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val middle = if (player.isPlaying) Transport.Pause else Transport.Play
            for (action in listOf(Transport.Previous, middle, Transport.Next)) {
                GlassTonalActionButton({ model.remote { transport(action) } }, Modifier.weight(1f).remoteFocus(), enabled = !model.busy) {
                    Text(if (action == Transport.Previous) "Prev" else action.name)
                }
            }
        }
        if (player.fixedVolume) {
            Text("Use the TV remote to adjust volume.")
            return@LiquidGlassCard
        }
        Text("Volume ${((volume ?: player.volume.toFloat()) * 100).toInt()}%")
        Slider(volume ?: player.volume.toFloat(), { volume = it }, Modifier.remoteFocus(), enabled = !model.busy,
            onValueChangeFinished = {
                volume?.let { model.remote { this.volume(it.toDouble()) } }
                volume = null
            })
    }
}

internal fun clock(ms: Long) = "${ms / 60000}:${(ms / 1000 % 60).toString().padStart(2, '0')}"
