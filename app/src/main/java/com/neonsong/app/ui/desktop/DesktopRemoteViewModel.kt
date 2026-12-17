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
    private val computers: PairedComputers,
    private val network: LocalNetwork,
    private val discovery: NearbyDesktops,
    private val library: DesktopLibrary,
) : ViewModel() {
    private var list = ComputerList()
    private var monitor: Job? = null
    private var request: Job? = null
    private var scan: Job? = null
    private var session: DesktopSession? = null
    private var visible = false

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

    suspend fun whileVisible() {
        visible = true
        try {
            try {
                display(computers.load())
                recent = library.recent()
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
                withTimeoutOrNull(15_000) { discovery.names().collect { nearby = it } }
                if (nearby.isEmpty()) notice = "No announcements found. Paste the code shown on Desktop to pair."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = "Discovery unavailable. Use a pairing code."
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
            monitorDesktop(
                open = {
                    val opened = network.connect(peer.address)
                    connection = opened
                    opened.session(peer)
                },
                release = { connection?.close() },
            ) { state, snapshot, active ->
                status = state
                session = active
                if (player?.session != snapshot?.session) hits = emptyList()
                player = snapshot
                if (state == LinkState.Revoked) {
                    request?.cancel()
                    notice = "Desktop revoked access. Forget this device or pair again."
                }
            }
        }
    }

    fun pair(offer: PairingOffer) = runRequest {
        val peer = withContext(Dispatchers.IO) {
            val connection = network.connect(offer.address)
            try { connection.authorize(offer) } finally { connection.close() }
        }
        display(computers.remember(peer))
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
        runRequest { current.action() }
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
                    is SSLException -> "Could not verify this desktop. Check the pairing code."
                    is DesktopStatus -> when (error.code) {
                        401 -> "Authorization expired. Request a new pairing code."
                        403 -> "Check local network access and library sharing on Desktop."
                        409 -> "The desktop state changed. Refresh your selection and try again."
                        else -> "Desktop declined the request."
                    }
                    is IllegalArgumentException -> "Invalid or oversized data. Check the selection and try again."
                    else -> "Request failed. Check Wi-Fi and Desktop, then try again."
                }
            }
        }
        request = pending
        pending.invokeOnCompletion { if (request === pending) busy = false }
        pending.start()
    }
}
