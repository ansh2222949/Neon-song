package com.neonsong.app.data.addon

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class AddonPrivacyTest {
    @Test
    fun probeCannotFollowRedirectsOrCacheResponses() {
        val client = AddonClient.probeTransport(OkHttpClient.Builder())
        assertThat(client.followRedirects).isFalse()
        assertThat(client.followSslRedirects).isFalse()
        assertThat(client.cache).isNull()
    }

    @Test
    fun credentialsRequireSecureEndpointAndFailuresHideTokenPaths() = runBlocking {
        val sent = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            sent.add(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(403).message("Mock").body("private-body".toResponseBody()).build()
        }.build()
        for (url in listOf("http://addon.invalid/a/token", "https://addon.invalid/a/token?other=value",
            "https://user@addon.invalid/a/token", "https://addon.invalid/unsigned")) {
            assertThat(AddonClient(url, client, "synthetic").manifest().isFailure).isTrue()
        }
        assertThat(sent).isEmpty()
        val result = AddonClient("https://addon.invalid/a/private-path", client, "synthetic").manifest()
        assertThat(sent.single().header("X-LW-Sign")).isNotEmpty()
        assertThat(result.exceptionOrNull().toString()).doesNotContain("private")
    }
}
