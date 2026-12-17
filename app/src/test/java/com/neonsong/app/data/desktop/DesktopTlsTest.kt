package com.neonsong.app.data.desktop

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okio.ByteString.Companion.toByteString
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.SocketFactory
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

class DesktopTlsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun realHttpsRejectsWrongIdentityAndSendsOnlyThePairedBearer(): Unit = runBlocking {
        val path = File(temp.root, "test.p12")
        val tool = File(System.getProperty("java.home"), "bin/keytool" + if (File.separatorChar == '\\') ".exe" else "")
        val password = UUID.randomUUID().toString()
        val generator = ProcessBuilder(
            tool.absolutePath, "-genkeypair", "-keyalg", "EC", "-alias", "server", "-validity", "2",
            "-storetype", "PKCS12", "-keystore", path.absolutePath, "-storepass", password,
            "-dname", "CN=lastwave-companion.local", "-ext", "SAN=dns:lastwave-companion.local",
        ).redirectErrorStream(true).start()
        val diagnostic = generator.inputStream.bufferedReader().readText()
        check(generator.waitFor() == 0) { diagnostic }
        val store = KeyStore.getInstance(path, password.toCharArray())
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keys.init(store, password.toCharArray())
        // Robolectric can change the JVM's default TLS provider between suites.
        val context = SSLContext.getInstance("TLS", "SunJSSE").apply {
            init(keys.keyManagers, null, null)
        }
        val server = context.serverSocketFactory.createServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val pin = store.getCertificate("server").encoded.toByteString().sha256().base64Url().trimEnd('=')
        val ticket = "a".repeat(43)
        val token = "b".repeat(43)
        val verified = CopyOnWriteArrayList<String>()
        val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val reader = socket.getInputStream().bufferedReader()
                        val route = reader.readLine()?.split(' ')?.get(1) ?: return@use
                        val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }
                            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                        val body = buildString {
                            repeat(headers.getValue("content-length").toInt()) { append(reader.read().toChar()) }
                        }
                        val pairing = route == "/v1/pair"
                        val auth = headers["authorization"]
                        val valid = if (pairing) auth == null && body == """{"ticket":"$ticket"}"""
                            else auth == "Bearer $token" && body == """{"action":"play"}"""
                        if (valid && "cookie" !in headers) verified.add(route)
                        val response = if (pairing) """{"token":"$token"}""" else ""
                        val status = if (pairing) "200 OK" else "204 No Content"
                        val output = socket.getOutputStream()
                        output.write(
                            ("HTTP/1.1 $status\r\nConnection: close\r\n" +
                                "Content-Length: ${response.length}\r\n\r\n$response").toByteArray(),
                        )
                        output.flush()
                        // Let the client consume the response and close first. Closing immediately
                        // can reset the connection before Conscrypt reads the headers on Windows.
                        reader.read()
                    }
                } catch (_: IOException) {
                    // The wrong certificate test aborts the handshake before any HTTP bytes.
                }
            }
        }
        try {
            val loopback = object : Dns {
                override fun lookup(hostname: String) = listOf(InetAddress.getLoopbackAddress())
            }
            for (identity in listOf("x".repeat(43), pin)) {
                val offer = requireNotNull(PairingOffer.read("LW1|10.0.0.2:${server.localPort}|$identity|$ticket"))
                val connection = DesktopConnection(offer.address, SocketFactory.getDefault(), loopback)
                try {
                    if (identity != pin) {
                        val failure = runCatching { connection.authorize(offer) }.exceptionOrNull()
                        assertThat(failure).isInstanceOf(SSLException::class.java)
                        assertThat(verified).isEmpty()
                    } else {
                        val peer = connection.authorize(offer)
                        connection.session(peer).transport(Transport.Play)
                    }
                } finally {
                    connection.close()
                }
            }
            assertThat(verified).containsExactly("/v1/pair", "/v1/command").inOrder()
        } finally {
            server.close()
            worker.join(5000)
        }
    }
}
