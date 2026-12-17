package com.neonsong.app.data.tvlink

import com.neonsong.app.data.desktop.DesktopAddress
import com.neonsong.app.data.desktop.DesktopSession
import com.neonsong.app.data.desktop.DesktopStatus
import com.neonsong.app.data.desktop.PairedComputer
import com.neonsong.app.data.desktop.isLanAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

internal val tvName = X500Principal("CN=Neon Song TV")

// A hotspot's own phone can have cellular as the default network. Match the
// directly attached LAN before opening a socket, including Android SoftAP.
internal fun sameLan(address: InetAddress): Boolean {
    if (!isLanAddress(address.hostAddress.orEmpty())) return false
    return NetworkInterface.getNetworkInterfaces().toList().any { nic ->
        !nic.isLoopback && !nic.isPointToPoint && nic.isUp && nic.interfaceAddresses.any { item ->
            val local = item.address.address
            val prefix = item.networkPrefixLength.toInt()
            local.size == 4 && prefix in 8..30 && (0 until prefix).all { bit ->
                val mask = 128 shr (bit % 8)
                (local[bit / 8].toInt() xor address.address[bit / 8].toInt()) and mask == 0
            }
        }
    }
}

private class TvCertificate(private val expected: String?) : X509TrustManager {
    override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException()

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val cert = chain?.singleOrNull() ?: throw CertificateException()
        cert.checkValidity()
        if (cert.subjectX500Principal != tvName || cert.issuerX500Principal != tvName) throw CertificateException()
        try {
            cert.verify(cert.publicKey)
        } catch (e: java.security.GeneralSecurityException) {
            throw CertificateException(e)
        }
        // An unpinned connection can only run the comparison ceremony.
        if (expected != null && digest(cert.encoded) != expected) throw CertificateException()
    }
}

internal class TvConnection(
    private val ip: String,
    private val destination: () -> InetSocketAddress = {
        require(isLanAddress(ip))
        val target = InetAddress.getByName(ip)
        if (!sameLan(target)) throw IOException()
        InetSocketAddress(target, TV_PORT)
    },
) {
    private val gate = Mutex()
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var closed = false
    private var authenticated: TvWire? = null

    fun close() {
        closed = true
        val current = socket
        if (current != null) Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable {
            runCatching { current.close() }
        })
    }

    private fun open(pin: String?): SSLSocket {
        check(socket == null)
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(TvCertificate(pin)), null) }
        val link = tls.socketFactory.createSocket() as SSLSocket
        socket = link
        if (closed) {
            link.close()
            throw IOException()
        }
        link.enabledProtocols = link.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
        link.soTimeout = 8000
        link.connect(destination(), 4000)
        link.startHandshake()
        return link
    }

    private suspend fun <T> io(block: () -> T) = gate.withLock {
        coroutineScope {
            suspendCancellableCoroutine<T> { result ->
                result.invokeOnCancellation { close() }
                launch(Dispatchers.IO) {
                    result.resumeWith(runCatching {
                        if (closed) throw IOException()
                        try {
                            block()
                        } catch (e: DesktopStatus) {
                            throw e
                        } catch (e: Exception) {
                            close()
                            throw e
                        }
                    })
                }
            }
        }
    }

    suspend fun pair(show: (String) -> Unit): PairedComputer = io {
        val link = open(null)
        val pin = digest(link.session.peerCertificates.first().encoded)
        val nonce = randomSecret()
        val wire = TvWire(link)
        wire.send(TV_PAIR)
        wire.send(commitment(pin, nonce))
        wire.status()
        val challenge = wire.secret()
        wire.send(nonce)
        link.soTimeout = 95_000
        show(comparison(pin, nonce, challenge))
        wire.status()
        PairedComputer(DesktopAddress(ip, TV_PORT, pin), wire.secret())
    }

    fun session(peer: PairedComputer): DesktopSession {
        require(peer.address.ip == ip && peer.address.port == TV_PORT)
        return DesktopSession { route, body, query, limit ->
            io {
                val channel = authenticated ?: run {
                    val link = open(peer.address.certificate)
                    val wire = TvWire(link)
                    wire.send(TV_SESSION)
                    wire.send(peer.token)
                    wire.status()
                    link.soTimeout = 35_000
                    authenticated = wire
                    wire
                }
                channel.request(route, query, body, limit)
            }
        }
    }
}
