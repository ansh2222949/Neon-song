package com.neonsong.app.data.canvas

import com.google.common.truth.Truth.assertThat
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class AppleMusicCanvasFanOutTest {

    @Before
    fun setUp() {
        AppleMusicCanvas.resetForTest(clearToken = true)
    }

    @After
    fun tearDown() {
        AppleMusicCanvas.resetForTest(clearToken = true)
    }

    private fun testWebPlayerJwt(): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val header = enc.encodeToString("""{"alg":"ES256","kid":"WebPlayKid"}""".toByteArray())
        val payload = enc.encodeToString("""{"iss":"AMPWebPlay","exp":4102444800}""".toByteArray())
        return "$header.$payload.AbCdEfGhIjKlMnOpQrStUvWx"
    }

    @Test
    fun `AppleMusicCanvas reuses fetched JWT token and caps multi-storefront fan-out & repeats`() {
        val htmlScrapes = AtomicInteger(0)
        val catalogCalls = AtomicInteger(0)
        val jwt = testWebPlayerJwt()

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url
                val body = when (url.host) {
                    "music.apple.com" -> {
                        htmlScrapes.incrementAndGet()
                        """<html><meta name="desktop-music-app/config/environment" content="token=$jwt"></html>"""
                    }
                    "amp-api.music.apple.com" -> {
                        catalogCalls.incrementAndGet()
                        """{"results":{"songs":{"data":[]}}}"""
                    }
                    else -> "{}"
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody())
                    .build()
            }
            .build()

        // Bilingual Japanese/English title + Album + Remix suffix (worst-case multi-pass fan-out)
        val first = AppleMusicCanvas.search(
            client = client,
            title = "うっせぇわ - Usseewa (Remix)",
            artist = "Ado",
            album = "Kyogen",
        )
        assertThat(first).isNull()
        assertThat(htmlScrapes.get()).isEqualTo(1)
        assertThat(catalogCalls.get()).isAtMost(AppleMusicCanvas.MAX_CATALOG_REQUESTS_PER_SEARCH)

        // Exact repeat query reuses cached token AND cached storefront misses (zero extra HTTP calls).
        val callsAfterFirst = catalogCalls.get()
        val second = AppleMusicCanvas.search(
            client = client,
            title = "うっせぇわ - Usseewa (Remix)",
            artist = "Ado",
            album = "Kyogen",
        )
        assertThat(second).isNull()
        assertThat(htmlScrapes.get()).isEqualTo(1)
        assertThat(catalogCalls.get()).isEqualTo(callsAfterFirst)

        // Another song reuses the cached JWT token without scraping music.apple.com again.
        AppleMusicCanvas.search(client, "New Song", "New Artist", null)
        assertThat(htmlScrapes.get()).isEqualTo(1)
    }
}
