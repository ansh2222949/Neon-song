package com.neonsong.app.playback.cast

import android.app.Application
import com.google.common.truth.Truth.assertThat
import fi.iki.elonen.NanoHTTPD
import io.mockk.every
import io.mockk.mockk
import okhttp3.OkHttpClient
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class CastServerPrivacyTest {
    @Test
    fun serverRequiresCurrentPairingAndNeverRoutesCommandsFromMediaUrls() {
        val commands = mutableListOf<String>()
        val server = CastStreamServer(
            context = RuntimeEnvironment.getApplication(),
            address = "127.0.0.1",
            httpClient = OkHttpClient.Builder().addInterceptor { error("Unexpected network request") }.build(),
            onControlCommand = { commands.add(it) },
        )
        // Exercise request dispatch in memory, without opening a listening socket.
        val link = server.enableTv()
        val authority = link.substringAfter("http://").substringBefore('/')
        val paired = "/paired/" + link.substringAfter('#')
        val body = """{"cmd":"pause"}""".toByteArray()
        fun status(path: String, verb: NanoHTTPD.Method = NanoHTTPD.Method.GET): Int {
            val request = mockk<NanoHTTPD.IHTTPSession>()
            every { request.uri } returns path
            every { request.method } returns verb
            every { request.headers } returns mutableMapOf(
                "host" to authority, "content-type" to "application/json", "content-length" to body.size.toString(),
            )
            every { request.inputStream } returns body.inputStream()
            return server.serve(request).use { response ->
                assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull()
                assertThat(response.getHeader("Access-Control-Allow-Private-Network")).isNull()
                response.status.requestStatus
            }
        }
        assertThat(status("/api/state")).isEqualTo(403)
        assertThat(status("$paired/api/state")).isEqualTo(200)
        assertThat(status("$paired/api/control")).isEqualTo(405)
        assertThat(status("$paired/api/control", NanoHTTPD.Method.POST)).isEqualTo(200)
        val old = requireNotNull(server.publishArtwork("https://example.invalid/old.jpg")).substringAfter(authority)
        server.publishArtwork("https://example.invalid/new.jpg")
        assertThat(status(old)).isEqualTo(404)
        assertThat(status(old.substringBefore("/artwork/") + "/api/control", NanoHTTPD.Method.POST)).isEqualTo(403)
        server.disableTv()
        assertThat(status("$paired/api/control", NanoHTTPD.Method.POST)).isEqualTo(403)
        assertThat(commands).hasSize(1)
    }
}
