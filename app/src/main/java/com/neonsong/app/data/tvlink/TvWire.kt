package com.neonsong.app.data.tvlink

import com.neonsong.app.data.desktop.DesktopStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.toByteString
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.net.ssl.SSLSocket

internal const val TV_PORT = 48536
internal const val TV_SERVICE = "_neonsong-tv._tcp."
internal const val TV_PAIR = "NeonTV/1 pair"
internal const val TV_SESSION = "NeonTV/1 remote"
internal const val TV_LIMIT = 5 * 1024 * 1024
private val random = SecureRandom()
private val secretPattern = Regex("[A-Za-z0-9_-]{43}")

internal fun randomSecret() = ByteArray(32).apply(random::nextBytes).toByteString().base64Url().trimEnd('=')
internal fun digest(bytes: ByteArray) = bytes.toByteString().sha256().base64Url().trimEnd('=')
internal fun equalSecrets(left: String, right: String) =
    MessageDigest.isEqual(left.toByteArray(), right.toByteArray())

// Bind the comparison to this certificate. Neither side can choose its random
// contribution after seeing the other's. The six displayed digits never travel.
internal fun commitment(pin: String, nonce: String) =
    digest("NeonTV/1 commit $pin $nonce".toByteArray())

internal fun comparison(pin: String, nonce: String, challenge: String): String {
    val hash = MessageDigest.getInstance("SHA-256").digest("NeonTV/1 compare $pin $nonce $challenge".toByteArray())
    return String.format(Locale.ROOT, "%06d", (ByteBuffer.wrap(hash).int.toLong() and 0xffffffffL) % 1_000_000)
}

@Serializable
internal class TvRequest(
    val route: String,
    val query: Map<String, String> = emptyMap(),
    val size: Int = -1,
)

internal class TvWire(private val socket: SSLSocket) {
    private val input = DataInputStream(socket.inputStream)
    private val output = DataOutputStream(socket.outputStream)

    fun read(limit: Int = 128): String {
        val size = input.readInt()
        if (size !in 0..limit) throw IOException()
        return readBody(size)
    }

    fun readBody(size: Int): String {
        if (size !in 0..TV_LIMIT) throw IOException()
        return ByteArray(size).also { input.readFully(it) }.decodeToString(throwOnInvalidSequence = true)
    }

    fun secret() = read().also { require(secretPattern.matches(it)) }

    fun send(text: String) {
        val bytes = text.toByteArray()
        require(bytes.size <= TV_LIMIT)
        output.writeInt(bytes.size)
        output.write(bytes)
        output.flush()
    }

    fun status() {
        val code = read().toIntOrNull() ?: throw IOException()
        if (code != 200) throw DesktopStatus(code)
    }

    fun request(route: String, query: Map<String, String>, body: String?, limit: Long): String {
        val bytes = body?.toByteArray()
        require((bytes?.size ?: 0) <= TV_LIMIT)
        send(Json.encodeToString(TvRequest.serializer(), TvRequest(route, query, bytes?.size ?: -1)))
        if (bytes != null) {
            output.write(bytes)
            output.flush()
        }
        status()
        return read(minOf(TV_LIMIT.toLong(), limit).toInt())
    }
}
