package com.neonsong.app.ui.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.desktop.ComputerList
import com.neonsong.app.data.desktop.DesktopConnection
import com.neonsong.app.data.desktop.DesktopLibrary
import com.neonsong.app.data.desktop.DesktopSession
import com.neonsong.app.data.desktop.DesktopStatus
import com.neonsong.app.data.desktop.LinkState
import com.neonsong.app.data.desktop.LocalLibraryChanged
import com.neonsong.app.data.desktop.LocalNetwork
import com.neonsong.app.data.desktop.NearbyDesktops
import com.neonsong.app.data.desktop.PairedComputers
import com.neonsong.app.data.desktop.PairingOffer
import com.neonsong.app.data.desktop.RemotePlayer
import com.neonsong.app.data.desktop.RemoteTrack
import com.neonsong.app.data.desktop.monitorDesktop
import com.neonsong.app.data.local.db.ListenEvent
import com.neonsong.app.core.contracts.PlaybackController
import com.neonsong.app.data.tvlink.NearbyTelevisions
import com.neonsong.app.data.tvlink.PhoneSong
import com.neonsong.app.data.tvlink.TvConnection
import com.neonsong.app.data.tvlink.sendSong
import com.neonsong.app.data.tvlink.pauseTransferredSong
import com.neonsong.app.data.tvlink.transferableSong
import com.neonsong.app.data.tvlink.tvCommand
import com.neonsong.app.data.tvlink.TvCommand
import com.neonsong.app.playback.PlayableTrack
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.net.ssl.SSLException

@HiltViewModel
internal class DesktopRemoteViewModel @Inject constructor(
    private val desktops: PairedComputers,
    private val network: LocalNetwork,
    private val discovery: NearbyDesktops,
    private val library: DesktopLibrary,
    private val televisions: NearbyTelevisions,
    private val playback: PlaybackController,
) : ViewModel() {
    private var television = false
    private val computers get() = if (television) desktops.televisions() else desktops
    private val target get() = if (television) "TV" else "Desktop"
    val phoneState get() = playback.state
    var digits by mutableStateOf<String?>(null)
        private set
    private var list = ComputerList()
    private var monitor: Job? = null
    private var request: Job? = null
    private var scan: Job? = null
    private var session: DesktopSession? = null
    private var visible = false
    private val refresh = Channel<Unit>(Channel.CONFLATED)

    var devices by mutableStateOf<List<String>>(emptyList())
        private set
    var selected by mutableStateOf(-1)
        private set
    var player by mutableStateOf<RemotePlayer?>(null)
        private set
    var status by mutableStateOf(LinkState.Offline)
        private set
    var notice by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var hits by mutableStateOf<List<RemoteTrack>>(emptyList())
        private set
    var nearby by mutableStateOf<List<String>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    var recent by mutableStateOf<List<ListenEvent>>(emptyList())
        private set

    // The phone player owns one authenticated connection. Discovery and the
    // authorization prompt only live while an explicit device picker is open.
    suspend fun whilePickerOpen() {
        try {
            if (selected < 0) discover()
            try {
                recent = library.recent()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice = "Could not load listening history."
            }
            awaitCancellation()
        } finally {
            scan?.cancel()
            if (pairing) cancelPairing()
        }
    }

    private var pairing = false

    suspend fun whileVisible(tv: Boolean, host: Boolean = false) {
        television = tv
        visible = true
        try {
            try {
                display(computers.load())
                if (!host) {
                    if (tv && selected < 0) discover()
                    recent = library.recent()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = "Could not read saved devices or history."
            }
            awaitCancellation()
        } finally {
            visible = false
            stop()
            scan?.cancel()
        }
    }

    fun discover() {
        if (scanning) return
        scan = viewModelScope.launch {
            scanning = true
            nearby = emptyList()
            try {
                val source = if (television) televisions.addresses() else discovery.names()
                withTimeoutOrNull(15_000) { source.collect { nearby = it } }
                if (nearby.isEmpty()) notice = if (television) "Enter the address shown on your TV."
                    else "No announcements found. Paste the code shown on Desktop to pair."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = if (television) "Enter the address shown on your TV." else "Discovery unavailable. Use a pairing code."
            } finally {
                scanning = false
            }
        }
    }

    private fun stop() {
        monitor?.cancel()
        request?.cancel()
        session = null
        player = null
        hits = emptyList()
        status = LinkState.Offline
    }

    private fun display(updated: ComputerList) {
        monitor?.cancel()
        list = updated
        devices = list.devices.map { it.address.label }
        selected = list.devices.indexOf(list.active)
        hits = emptyList()
        session = null
        player = null
        status = LinkState.Offline
        val peer = list.active ?: return
        if (!visible) return
        status = LinkState.Connecting
        monitor = viewModelScope.launch {
            var connection: DesktopConnection? = null
            var tvConnection: TvConnection? = null
            monitorDesktop(
                open = {
                    if (television) {
                        TvConnection(peer.address.ip).also { tvConnection = it }.session(peer)
                    } else {
                        network.connect(peer.address).also { connection = it }.session(peer)
                    }
                },
                release = { connection?.close(); tvConnection?.close() },
                waitForChange = { timeout -> withTimeoutOrNull(timeout) { refresh.receive() } },
            ) { state, snapshot, active ->
                status = state
                session = active
                if (player?.session != snapshot?.session) hits = emptyList()
                player = snapshot
                if (state == LinkState.Revoked) {
                    request?.cancel()
                    notice = "$target revoked access. Forget this device or pair again."
                }
            }
        }
    }

    fun pair(offer: PairingOffer) = runRequest {
        check(!television)
        val peer = withContext(Dispatchers.IO) {
            val connection = network.connect(offer.address)
            try { connection.authorize(offer) } finally { connection.close() }
        }
        display(computers.remember(peer))
    }

    fun pairTv(ip: String) = runRequest {
        check(television)
        scan?.cancel()
        pairing = true
        val connection = TvConnection(ip)
        try {
            val peer = connection.pair { digits = it }
            display(computers.remember(peer))
        } finally {
            pairing = false
            digits = null
            connection.close()
        }
    }

    fun cancelPairing() { request?.cancel() }

    fun sendToTv(queueOnly: Boolean, selectedSong: PlayableTrack? = null) = remote {
        check(television)
        val local = playback.state.value
        val song = if (selectedSong != null) PhoneSong.from(selectedSong, 0)
            else PhoneSong.from(local.current, local.positionMs)
        if (song == null) {
            notice = "Choose a streaming song with a YouTube ID first."
            return@remote
        }
        sendSong(song, queueOnly)
        if (!queueOnly && local.isPlaying && playback.state.value.current?.stableId == local.current?.stableId) {
            playback.pause()
        }
        notice = if (queueOnly) "Added to the TV queue." else "Playing on TV."
    }

    fun playResult(hit: RemoteTrack) = remote {
        check(television && hit in hits)
        val local = playback.state.value
        tvCommand(TvCommand("playResult", id = requireNotNull(hit.id)))
        if (local.isPlaying && playback.state.value.current?.stableId == local.current?.stableId) playback.pause()
        notice = "Playing on TV."
    }

    fun playHere(snapshot: RemotePlayer) = remote {
        check(television)
        val song = requireNotNull(snapshot.transferableSong())
        playback.playTrack(song.playable(), "Neon Song TV")
        val ready = withTimeoutOrNull(24_000) {
            playback.state.first { state ->
                state.current?.videoId == song.videoId && (state.error != null || state.isPlaying && !state.isBuffering)
            }
        }
        if (ready == null || ready.error != null || playback.state.value.current?.videoId != song.videoId) {
            notice = "This phone could not start the song. TV playback was left alone."
            return@remote
        }
        try {
            val latest = this.player(snapshot)
            val current = latest.transferableSong()
            if (current?.videoId != song.videoId || latest.session != snapshot.session ||
                latest.currentIndex != snapshot.currentIndex || latest.queueVersion != snapshot.queueVersion
            ) throw DesktopStatus(409)
            if (playback.state.value.current?.videoId != song.videoId) return@remote
            playback.seekTo(current.positionMs.coerceAtMost(ready.durationMs.takeIf { it > 0 } ?: current.positionMs))
            pauseTransferredSong(latest)
            notice = "Playing on this phone."
        } catch (error: Exception) {
            if (playback.state.value.current?.videoId == song.videoId) playback.pause()
            throw error
        }
    }

    fun choose(index: Int) {
        val peer = list.devices.getOrNull(index)
        stop()
        runRequest { display(computers.select(peer)) }
    }

    fun forget(index: Int) {
        val peer = list.devices.getOrNull(index) ?: return
        stop()
        runRequest { display(computers.forget(peer)) }
    }

    fun remote(action: suspend DesktopSession.() -> Unit) {
        if (busy) return
        val current = session ?: return
        runRequest {
            current.action()
            if (television) refresh.trySend(Unit)
        }
    }

    fun search(query: String) = remote {
        hits = emptyList()
        hits = this.search(query)
        if (hits.isEmpty()) notice = "No tracks found."
    }

    fun sync() = remote {
        if (player?.librarySyncEnabled != true) return@remote
        val result = library.exchange(this)
        recent = library.recent()
        notice = "Added ${result.playlists} playlists, ${result.tracks} tracks and ${result.listens} listens here."
    }

    private fun runRequest(block: suspend () -> Unit) {
        if (!visible || request?.isActive == true) return
        busy = true
        notice = ""
        val pending = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                notice = when (error) {
                    is LocalLibraryChanged -> "Your library changed. Sync again to include those edits."
                    is SSLException -> "Could not verify $target. Check the address and pair again."
                    is DesktopStatus -> when (error.code) {
                        401 -> "Authorization expired. Pair again."
                        403 -> if (television) "Pairing closed or access denied. Check Pair phone on TV."
                            else "Check local network access and library sharing on Desktop."
                        409 -> "The queue changed. Refresh your selection and try again."
                        422 -> "Unable to play this song on the TV. Playback stayed on your phone."
                        else -> "$target declined the request."
                    }
                    is IllegalArgumentException -> "Invalid or oversized data. Check the selection and try again."
                    else -> "Request failed. Check Wi-Fi and $target, then try again."
                }
            }
        }
        request = pending
        pending.invokeOnCompletion { if (request === pending) busy = false }
        pending.start()
    }
}
