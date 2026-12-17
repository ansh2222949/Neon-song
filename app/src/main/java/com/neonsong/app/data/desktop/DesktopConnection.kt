package com.neonsong.app.data.desktop

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resumeWithException

internal val desktopJson = Json { ignoreUnknownKeys = true }
internal class DesktopStatus(val code: Int) : IOException()

internal class LocalNetwork @Inject constructor(@ApplicationContext private val context: Context) {
    fun connect(address: DesktopAddress): DesktopConnection {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork ?: throw IOException()
        val caps = manager.getNetworkCapabilities(network) ?: throw IOException()
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) throw IOException()
        return DesktopConnection(address, network.socketFactory)
    }
}

private class DesktopIdentity(private val expected: String) : X509TrustManager {
    override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException()

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException()
        leaf.checkValidity()
        val fingerprint = leaf.encoded.toByteString().sha256().base64Url().trimEnd('=')
        if (fingerprint != expected) throw CertificateException("Unexpected desktop identity")
    }
}

// Use Desktop's certificate DNS name so OkHttp also performs normal hostname verification.
// Resolve that single name locally to the user-approved address. No system DNS or proxy.
internal class DesktopConnection(
    private val address: DesktopAddress,
    sockets: SocketFactory,
    resolver: Dns = object : Dns {
        override fun lookup(hostname: String) = listOf(InetAddress.getByName(address.ip))
    },
) {
    private val base = HttpUrl.Builder().scheme("https").host("lastwave-companion.local")
        .port(address.port).addPathSegment("v1").build()
    private val identity = DesktopIdentity(address.certificate)
    private val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(identity), null) }
    private val http = OkHttpClient.Builder()
        .socketFactory(sockets).dns(resolver).proxy(Proxy.NO_PROXY)
        .sslSocketFactory(tls.socketFactory, identity)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(4, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
        .build()

    @Serializable private class Grant(val token: String)

    suspend fun authorize(offer: PairingOffer): PairedComputer {
        require(address === offer.address)
        val payload = buildJsonObject { put("ticket", offer.ticket) }
        val response = send("pair", null, payload.toString(), emptyMap(), 1024)
        return PairedComputer(address, desktopJson.decodeFromString<Grant>(response).token)
    }

    fun session(peer: PairedComputer): DesktopSession {
        require(address === peer.address)
        return DesktopSession { route, body, query, limit -> send(route, peer.token, body, query, limit) }
    }

    fun close() {
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
    }

    private suspend fun send(
        route: String, token: String?, body: String?, query: Map<String, String>, limit: Long,
    ): String = suspendCancellableCoroutine { continuation ->
        val url = base.newBuilder().addPathSegment(route)
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        val request = Request.Builder().url(url.build()).apply {
            token?.let { header("Authorization", "Bearer $it") }
            body?.let { post(it.toRequestBody("application/json".toMediaType())) }
        }.build()
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (!it.isSuccessful) throw DesktopStatus(it.code)
                        val source = it.body?.source() ?: throw IOException()
                        if (source.request(limit + 1)) throw IOException()
                        source.readUtf8()
                    }
                }
                continuation.resumeWith(result)
            }
        })
    }
}
