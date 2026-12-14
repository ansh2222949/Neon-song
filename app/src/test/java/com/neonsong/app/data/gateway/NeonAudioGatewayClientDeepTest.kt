package com.neonsong.app.data.gateway

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SettingsPreferences
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class NeonAudioGatewayClientDeepTest {

    private fun encryptDesUrl(plainUrl: String): String {
        val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec("38346591".toByteArray(Charsets.US_ASCII), "DES"))
        return Base64.getEncoder().encodeToString(cipher.doFinal(plainUrl.toByteArray(Charsets.UTF_8)))
    }

    private fun jsonResponse(request: Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    private fun jioSongJson(
        id: String,
        title: String,
        artist: String,
        album: String = "",
        durationSec: Int = 240,
        rawMediaUrl: String? = "http://aac.saavncdn.com/111/${id}_96.mp4",
        supports320: String = "true",
    ): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("subtitle", "$artist - $album")
        put("more_info", JSONObject().apply {
            put("album", album)
            put("duration", durationSec.toString())
            put("320kbps", supports320)
            if (rawMediaUrl != null) {
                put("encrypted_media_url", encryptDesUrl(rawMediaUrl))
            }
            put("artistMap", JSONObject().apply {
                put("primary_artists", JSONArray().apply {
                    artist.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { name ->
                        put(JSONObject().put("name", name))
                    }
                })
            })
        })
    }

    private fun createClient(
        settingsState: MutableStateFlow<MiscSettings>,
        handler: (Request) -> Response,
    ): NeonAudioGatewayClient {
        val prefs = mockk<SettingsPreferences>(relaxed = true)
        every { prefs.latestSettings } returns settingsState
        every { prefs.settings } returns settingsState
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()
        return NeonAudioGatewayClient(okHttpClient = okHttp, settingsPreferences = prefs)
    }

    @Test
    fun `builtIn search picks verified match over remix and decodes 320k AAC stream`() = runTest {
        val state = MutableStateFlow(MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320))
        val client = createClient(state) { req ->
            val call = req.url.queryParameter("__call")
            assertThat(call).isEqualTo("search.getResults")
            val payload = JSONObject().put(
                "results",
                JSONArray().apply {
                    put(jioSongJson(id = "remix_1", title = "Kesariya (Lofi Remix)", artist = "DJ Random, Arijit Singh", durationSec = 210))
                    put(jioSongJson(id = "karaoke_1", title = "Kesariya (Karaoke Version)", artist = "Arijit Singh", durationSec = 268))
                    put(jioSongJson(id = "exact_1", title = "Kesariya", artist = "Pritam, Arijit Singh", album = "Brahmastra", durationSec = 268))
                },
            )
            jsonResponse(req, 200, payload.toString())
        }

        val resolved = client.resolvePrimaryStream(
            title = "Kesariya",
            artist = "Arijit Singh",
            expectedDurationSeconds = 268,
            expectedAlbum = "Brahmastra",
        )

        assertThat(resolved).isNotNull()
        assertThat(resolved!!.url).isEqualTo("https://aac.saavncdn.com/111/exact_1_320.mp4")
        assertThat(resolved.mimeType).isEqualTo("audio/mp4")
        assertThat(resolved.bitrateKbps).isEqualTo(320)
        assertThat(resolved.audioCodecOverride).isEqualTo("320k AAC")
        assertThat(resolved.durationSeconds).isEqualTo(268)
    }

    @Test
    fun `respects 320kbps false flag and caps CDN URL at 160k AAC`() = runTest {
        val state = MutableStateFlow(MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320))
        val client = createClient(state) { req ->
            val payload = JSONObject().put(
                "results",
                JSONArray().put(
                    jioSongJson(
                        id = "cap160",
                        title = "Rare Track",
                        artist = "Indie Artist",
                        durationSec = 200,
                        rawMediaUrl = "http://aac.saavncdn.com/999/rare_96.mp4",
                        supports320 = "false",
                    ),
                ),
            )
            jsonResponse(req, 200, payload.toString())
        }

        val resolved = client.resolvePrimaryStream(
            title = "Rare Track",
            artist = "Indie Artist",
            expectedDurationSeconds = 200,
        )

        assertThat(resolved).isNotNull()
        assertThat(resolved!!.url).isEqualTo("https://aac.saavncdn.com/999/rare_160.mp4")
        assertThat(resolved.bitrateKbps).isEqualTo(160)
        assertThat(resolved.audioCodecOverride).isEqualTo("160k AAC")
    }

    @Test
    fun `excluded 320k URL steps down cleanly to 160k then 96k AAC`() = runTest {
        val state = MutableStateFlow(MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320))
        val client = createClient(state) { req ->
            val payload = JSONObject().put(
                "results",
                JSONArray().put(
                    jioSongJson(
                        id = "fallback_tier",
                        title = "Gira Gira",
                        artist = "Ado",
                        durationSec = 276,
                        rawMediaUrl = "http://aac.saavncdn.com/55/gira_96.mp4",
                        supports320 = "true",
                    ),
                ),
            )
            jsonResponse(req, 200, payload.toString())
        }

        val tier160 = client.resolvePrimaryStream(
            title = "Gira Gira",
            artist = "Ado",
            expectedDurationSeconds = 276,
            excludedUrls = setOf("https://aac.saavncdn.com/55/gira_320.mp4"),
        )
        assertThat(tier160?.url).isEqualTo("https://aac.saavncdn.com/55/gira_160.mp4")
        assertThat(tier160?.audioCodecOverride).isEqualTo("160k AAC")

        val tier96 = client.resolvePrimaryStream(
            title = "Gira Gira",
            artist = "Ado",
            expectedDurationSeconds = 276,
            excludedUrls = setOf(
                "https://aac.saavncdn.com/55/gira_320.mp4",
                "https://aac.saavncdn.com/55/gira_160.mp4",
            ),
        )
        assertThat(tier96?.url).isEqualTo("https://aac.saavncdn.com/55/gira_96.mp4")
        assertThat(tier96?.audioCodecOverride).isEqualTo("96k AAC")
    }

    @Test
    fun `missing encrypted_media_url in search triggers song getDetails fallback`() = runTest {
        val state = MutableStateFlow(MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320))
        val calls = CopyOnWriteArrayList<String>()
        val client = createClient(state) { req ->
            val call = req.url.queryParameter("__call").orEmpty()
            calls += call
            when (call) {
                "search.getResults" -> jsonResponse(
                    req,
                    200,
                    JSONObject().put(
                        "results",
                        JSONArray().put(
                            jioSongJson(
                                id = "song_det_77",
                                title = "Channa Mereya",
                                artist = "Arijit Singh",
                                durationSec = 289,
                                rawMediaUrl = null,
                            ),
                        ),
                    ).toString(),
                )
                "song.getDetails" -> {
                    assertThat(req.url.queryParameter("pids")).isEqualTo("song_det_77")
                    val details = JSONObject().put(
                        "songs",
                        JSONArray().put(
                            jioSongJson(
                                id = "song_det_77",
                                title = "Channa Mereya",
                                artist = "Arijit Singh",
                                durationSec = 289,
                                rawMediaUrl = "http://aac.saavncdn.com/77/cm_96.mp4",
                            ),
                        ),
                    )
                    jsonResponse(req, 200, details.toString())
                }
                else -> jsonResponse(req, 404, "{}")
            }
        }

        val resolved = client.resolvePrimaryStream(
            title = "Channa Mereya",
            artist = "Arijit Singh",
            expectedDurationSeconds = 289,
        )

        assertThat(calls).containsExactly("search.getResults", "song.getDetails").inOrder()
        assertThat(resolved?.url).isEqualTo("https://aac.saavncdn.com/77/cm_320.mp4")
        assertThat(resolved?.audioCodecOverride).isEqualTo("320k AAC")
    }

    @Test
    fun `concurrent requests coalesce into one network call and positive cache serves subsequent calls`() = runTest {
        val state = MutableStateFlow(MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320))
        val networkHits = AtomicInteger(0)
        val client = createClient(state) { req ->
            networkHits.incrementAndGet()
            Thread.sleep(60)
            jsonResponse(
                req,
                200,
                JSONObject().put(
                    "results",
                    JSONArray().put(
                        jioSongJson(
                            id = "coalesce_1",
                            title = "Shape of You",
                            artist = "Ed Sheeran",
                            durationSec = 233,
                        ),
                    ),
                ).toString(),
            )
        }

        val results = (1..12).map {
            async {
                client.resolvePrimaryStream("Shape of You", "Ed Sheeran", expectedDurationSeconds = 233)
            }
        }.awaitAll()

        assertThat(results.all { it?.url == "https://aac.saavncdn.com/111/coalesce_1_320.mp4" }).isTrue()
        assertThat(networkHits.get()).isEqualTo(1)

        // Cached second round still makes 0 extra HTTP requests
        val cachedAgain = client.resolvePrimaryStream("Shape of You", "Ed Sheeran", expectedDurationSeconds = 233)
        assertThat(cachedAgain?.url).isEqualTo("https://aac.saavncdn.com/111/coalesce_1_320.mp4")
        assertThat(networkHits.get()).isEqualTo(1)
    }

    @Test
    fun `custom Cloudflare Worker URL routes search and falls back to built-in when worker fails`() = runTest {
        val workerUrl = "https://gw.example.workers.dev"
        val state = MutableStateFlow(
            MiscSettings(
                neonGatewayEnabled = true,
                neonGatewayQuality = 320,
                neonGatewayCustomUrl = workerUrl,
            ),
        )
        var failWorker = false
        val seenHosts = CopyOnWriteArrayList<String>()
        val client = createClient(state) { req ->
            seenHosts += "${req.url.host}${req.url.encodedPath}"
            when {
                req.url.host == "gw.example.workers.dev" && req.url.encodedPath == "/search" -> {
                    if (failWorker) throw IOException("Worker offline")
                    val trackJson = JSONObject().apply {
                        put("id", "9001")
                        put("title", "Blinding Lights")
                        put("artist", "The Weeknd")
                        put("album", "After Hours")
                        put("duration", 200)
                        put("streamUrl", "https://aac.saavncdn.com/worker/bl_320.mp4")
                    }
                    jsonResponse(req, 200, JSONObject().put("tracks", JSONArray().put(trackJson)).toString())
                }
                req.url.host == "www.jiosaavn.com" -> {
                    jsonResponse(
                        req,
                        200,
                        JSONObject().put(
                            "results",
                            JSONArray().put(
                                jioSongJson(
                                    id = "builtin_bl",
                                    title = "Blinding Lights",
                                    artist = "The Weeknd",
                                    album = "After Hours",
                                    durationSec = 200,
                                ),
                            ),
                        ).toString(),
                    )
                }
                else -> jsonResponse(req, 404, "{}")
            }
        }

        val workerStream = client.resolvePrimaryStream("Blinding Lights", "The Weeknd", 200)
        assertThat(workerStream?.url).isEqualTo("https://aac.saavncdn.com/worker/bl_320.mp4")
        assertThat(seenHosts.last()).isEqualTo("gw.example.workers.dev/search")

        failWorker = true
        client.clearCache()
        val fallbackStream = client.resolvePrimaryStream("Blinding Lights", "The Weeknd", 200)
        assertThat(fallbackStream?.url).isEqualTo("https://aac.saavncdn.com/111/builtin_bl_320.mp4")
        assertThat(seenHosts).contains("www.jiosaavn.com/api.php")
    }

    @Test
    fun `disabled gateway returns null without network, and 3 IO errors engage cooldown until resetCooldown`() = runTest {
        val state = MutableStateFlow(MiscSettings(neonGatewayEnabled = false, neonGatewayQuality = 320))
        val hits = AtomicInteger(0)
        val client = createClient(state) { req ->
            hits.incrementAndGet()
            throw IOException("Network timeout")
        }

        assertThat(client.resolvePrimaryStream("Kesariya", "Arijit Singh")).isNull()
        assertThat(hits.get()).isEqualTo(0)

        state.value = MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320)
        // 3 separate failures (single-word title avoids 3 queries multiplying cooldown check) trigger cooldown
        client.resolvePrimaryStream("TrackA", "ArtistA")
        client.resolvePrimaryStream("TrackB", "ArtistB")
        client.resolvePrimaryStream("TrackC", "ArtistC")
        assertThat(client.isCoolingDown).isTrue()

        val hitsBeforeCooldownCall = hits.get()
        assertThat(client.resolvePrimaryStream("TrackD", "ArtistD")).isNull()
        assertThat(hits.get()).isEqualTo(hitsBeforeCooldownCall)

        client.resetCooldown()
        assertThat(client.isCoolingDown).isFalse()
    }
}
