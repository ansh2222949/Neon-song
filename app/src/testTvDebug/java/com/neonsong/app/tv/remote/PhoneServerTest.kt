package com.neonsong.app.tv.remote

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.desktop.DesktopAddress
import com.neonsong.app.data.desktop.DesktopStatus
import com.neonsong.app.data.desktop.PairedComputer
import com.neonsong.app.data.tvlink.TV_PORT
import com.neonsong.app.data.tvlink.TvConnection
import com.neonsong.app.data.tvlink.equalSecrets
import com.neonsong.app.data.tvlink.randomSecret
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException

class PhoneServerTest {
    @get:Rule val temp = TemporaryFolder()

    private fun identity(): TelevisionIdentity {
        val path = File(temp.root, "television.p12")
        val binary = if (File.separatorChar == '\\') "keytool.exe" else "keytool"
        val tool = File(System.getProperty("java.home"), "bin/$binary")
        val password = UUID.randomUUID().toString()
        val job = ProcessBuilder(tool.absolutePath, "-genkeypair", "-keyalg", "EC", "-alias", "tv",
            "-validity", "2", "-storetype", "PKCS12", "-keystore", path.absolutePath,
            "-storepass", password, "-dname", "CN=Neon Song TV").redirectErrorStream(true).start()
        val response = job.inputStream.bufferedReader().readText()
        check(job.waitFor() == 0) { response }
        val store = KeyStore.getInstance(path, password.toCharArray())
        return TelevisionIdentity.from(store.getEntry("tv",
            KeyStore.PasswordProtection(password.toCharArray())) as KeyStore.PrivateKeyEntry)
    }

    @Test
    fun onlyAConfirmedPhoneCanControlThePinnedTvAndRevocationClosesAccess(): Unit = runBlocking {
        val identity = identity()
        val address = InetAddress.getLoopbackAddress()
        val calls = AtomicInteger()
        val prompts = AtomicInteger()
        val code = CompletableDeferred<String>()
        val allow = CompletableDeferred<Boolean>()
        val permission = object : PhoneAccess {
            @Volatile var open = false
            @Volatile var saved: String? = null
            override fun acceptsPairing() = open
            override suspend fun approve(digits: String, grantHash: String): Boolean {
                if (prompts.incrementAndGet() == 1) return false
                code.complete(digits)
                if (!allow.await()) return false
                saved = grantHash
                return true
            }
            override fun authorized(grantHash: String) = saved?.let { equalSecrets(grantHash, it) } == true
        }
        val server = PhoneServer(identity, permission) {
            PhoneRequestHandler { request, body ->
                check(request.route == "command" && body == """{"action":"play"}""")
                calls.incrementAndGet()
                ""
            }
        }
        val port = server.bind(address, 0)
        val host = launch(Dispatchers.IO) { server.listen() }
        val ip = "192.168.1.12"
        fun client() = TvConnection(ip) { InetSocketAddress(address, port) }
        val denied = client()
        val rejected = client()
        val approved = client()
        val fake = client()
        val wrongPin = client()
        val active = client()
        val reconnect = client()
        try {
            withTimeout(30000) {
                val failure = runCatching { denied.pair { error("not armed") } }.exceptionOrNull()
                denied.close()
                assertThat(failure).isInstanceOf(DesktopStatus::class.java)
                assertThat((failure as DesktopStatus).code).isEqualTo(403)
                assertThat(prompts.get()).isEqualTo(0)
                permission.open = true
                assertThat(runCatching { rejected.pair {} }.exceptionOrNull()).isInstanceOf(DesktopStatus::class.java)
                rejected.close()
                assertThat(permission.saved).isNull()
                val seen = CompletableDeferred<String>()
                val pairing = async { approved.pair { seen.complete(it) } }
                assertThat(seen.await()).matches("[0-9]{6}")
                assertThat(code.await()).isEqualTo(seen.await())
                assertThat(pairing.isCompleted).isFalse()
                assertThat(permission.saved).isNull()
                allow.complete(true)
                val phone = pairing.await()
                approved.close()
                assertThat(phone.address.certificate).isEqualTo(identity.pin)
                assertThat(permission.saved).isNotEqualTo(phone.token)
                val attacker = PairedComputer(phone.address, randomSecret())
                assertThat(runCatching { fake.session(attacker).transport(com.neonsong.app.data.desktop.Transport.Play) }
                    .exceptionOrNull()).isInstanceOf(DesktopStatus::class.java)
                fake.close()
                val impostor = PairedComputer(DesktopAddress(ip, TV_PORT, randomSecret()), phone.token)
                val play = com.neonsong.app.data.desktop.Transport.Play
                assertThat(runCatching { wrongPin.session(impostor).transport(play) }.exceptionOrNull())
                    .isInstanceOf(SSLException::class.java)
                assertThat(calls.get()).isEqualTo(0)
                active.session(phone).transport(play)
                active.close()
                val resumed = reconnect.session(phone)
                resumed.transport(play)
                permission.saved = null
                val revoked = runCatching { resumed.transport(play) }.exceptionOrNull()
                assertThat(revoked).isInstanceOf(DesktopStatus::class.java)
                assertThat((revoked as DesktopStatus).code).isEqualTo(401)
                assertThat(calls.get()).isEqualTo(2)
            }
        } finally {
            listOf(denied, rejected, approved, fake, wrongPin, active, reconnect).forEach { it.close() }
            server.close()
            host.cancel()
        }
    }
}
