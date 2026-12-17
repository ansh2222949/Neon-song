package com.neonsong.app.tv.remote

import com.neonsong.app.data.desktop.DesktopStatus
import com.neonsong.app.data.desktop.isLanAddress
import com.neonsong.app.data.tvlink.TV_LIMIT
import com.neonsong.app.data.tvlink.TV_PAIR
import com.neonsong.app.data.tvlink.TV_SESSION
import com.neonsong.app.data.tvlink.TvRequest
import com.neonsong.app.data.tvlink.TvWire
import com.neonsong.app.data.tvlink.commitment
import com.neonsong.app.data.tvlink.comparison
import com.neonsong.app.data.tvlink.digest
import com.neonsong.app.data.tvlink.equalSecrets
import com.neonsong.app.data.tvlink.randomSecret
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

internal interface PhoneAccess {
    fun acceptsPairing(): Boolean
    suspend fun approve(digits: String, grantHash: String): Boolean
    fun authorized(grantHash: String): Boolean
}

internal fun interface PhoneRequestHandler {
    suspend fun handle(request: TvRequest, body: String?): String
}

internal class PhoneServer(
    private val identity: TelevisionIdentity,
    private val access: PhoneAccess,
    private val createHandler: () -> PhoneRequestHandler,
) : Closeable {
    private val server = identity.sockets.createServerSocket() as SSLServerSocket
    private val clients = ConcurrentHashMap.newKeySet<SSLSocket>()
    private val pairing = AtomicBoolean(false)

    fun bind(ip: InetAddress, port: Int): Int {
        server.reuseAddress = true
        server.enabledProtocols = server.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
        server.bind(InetSocketAddress(ip, port), 4)
        return server.localPort
    }

    override fun close() {
        runCatching { server.close() }
        clients.forEach { runCatching { it.close() } }
    }

    suspend fun listen() = coroutineScope {
        while (isActive && !server.isClosed) {
            val peer = try {
                server.accept() as SSLSocket
            } catch (e: SocketException) {
                if (server.isClosed) break else throw e
            }
            val address = peer.inetAddress
            val local = isLanAddress(address.hostAddress.orEmpty()) || (address.isLoopbackAddress && server.inetAddress.isLoopbackAddress)
            if (!local || clients.size >= 4 || server.isClosed) {
                peer.close()
                continue
            }
            clients.add(peer)
            launch(Dispatchers.IO) {
                try {
                    peer.use {
                        it.soTimeout = 8000
                        it.startHandshake()
                        val wire = TvWire(it)
                        when (wire.read()) {
                            TV_PAIR -> {
                                pair(wire)
                                peer.finishReply()
                            }
                            TV_SESSION -> {
                                val hash = digest(wire.secret().toByteArray())
                                if (!access.authorized(hash)) {
                                    wire.send("401")
                                    peer.finishReply()
                                    return@use
                                }
                                wire.send("200")
                                val handler = createHandler()
                                while (isActive && !server.isClosed) {
                                    it.soTimeout = 45_000
                                    val header = wire.read(4096)
                                    if (!access.authorized(hash)) {
                                        wire.send("401")
                                        peer.finishReply()
                                        break
                                    }
                                    it.soTimeout = 12_000
                                    val request = Json.decodeFromString<TvRequest>(header)
                                    require(request.size in -1..TV_LIMIT)
                                    val body = if (request.size < 0) null else wire.readBody(request.size)
                                    if (!access.authorized(hash)) break
                                    val reply = try {
                                        handler.handle(request, body).also { text -> require(text.toByteArray().size <= TV_LIMIT) }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        wire.send(((e as? DesktopStatus)?.code ?: 400).toString())
                                        continue
                                    }
                                    if (!access.authorized(hash)) break
                                    wire.send("200")
                                    wire.send(reply)
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Malformed frames, timeouts and closed connections are isolated to this peer.
                } finally {
                    clients.remove(peer)
                }
            }
        }
    }

    // Let the client consume a terminal TLS record before closing. A reset with
    // a command still in flight can otherwise hide the authorization response.
    private fun SSLSocket.finishReply() {
        soTimeout = 1500
        inputStream.read(ByteArray(4096))
    }

    private suspend fun pair(wire: TvWire) {
        val claim = wire.secret()
        if (!access.acceptsPairing() || !pairing.compareAndSet(false, true)) {
            wire.send("403")
            return
        }
        try {
            val challenge = randomSecret()
            wire.send("200")
            wire.send(challenge)
            val nonce = wire.secret()
            val pin = identity.pin
            if (!equalSecrets(claim, commitment(pin, nonce))) {
                wire.send("403")
                return
            }
            val token = randomSecret()
            val allowed = withTimeoutOrNull(90_000) {
                access.approve(comparison(pin, nonce, challenge), digest(token.toByteArray()))
            }
            if (allowed != true) {
                wire.send("403")
                return
            }
            wire.send("200")
            wire.send(token)
        } finally {
            pairing.set(false)
        }
    }
}
