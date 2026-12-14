package com.neonsong.app.playback

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.gateway.NeonAudioGatewayClient
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.lossless.LosslessMusicApi
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.YouTubeAudioStream
import com.neonsong.app.data.network.NetworkMonitor
import com.neonsong.app.playback.resolve.StreamCache
import com.neonsong.app.playback.resolve.playbackIdentity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class MusicPlayerGatewayPriorityTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val playerScopes = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        File(RuntimeEnvironment.getApplication().cacheDir, "playback_stream_cache").deleteRecursively()
    }

    @After
    fun tearDown() {
        playerScopes.forEach { it.cancel() }
        playerScopes.clear()
        Dispatchers.resetMain()
    }

    private fun encryptDesUrl(plainUrl: String): String {
        val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec("38346591".toByteArray(Charsets.US_ASCII), "DES"))
        return Base64.getEncoder().encodeToString(cipher.doFinal(plainUrl.toByteArray(Charsets.UTF_8)))
    }

    private fun jioResponse(req: Request, songs: List<Triple<String, String, String>>): Response {
        val results = JSONArray()
        for ((id, title, artist) in songs) {
            results.put(
                JSONObject().apply {
                    put("id", id)
                    put("title", title)
                    put("subtitle", "$artist - Single")
                    put("more_info", JSONObject().apply {
                        put("album", "Single")
                        put("duration", "240")
                        put("320kbps", "true")
                        put("encrypted_media_url", encryptDesUrl("http://aac.saavncdn.com/555/${id}_96.mp4"))
                        put("artistMap", JSONObject().apply {
                            put("primary_artists", JSONArray().put(JSONObject().put("name", artist)))
                        })
                    })
                },
            )
        }
        return Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(JSONObject().put("results", results).toString().toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun createPlayerWithGateway(
        settingsFlow: MutableStateFlow<MiscSettings>,
        innerTube: InnerTubeMusicApi = mockk(relaxed = true),
        losslessApi: LosslessMusicApi = mockk(relaxed = true),
        gatewayResponse: (Request) -> Response,
    ): MusicPlayer {
        val context = RuntimeEnvironment.getApplication()
        val dacMonitor = mockk<UsbDacMonitor>(relaxed = true)
        every { dacMonitor.state } returns MutableStateFlow(UsbDacMonitor.State())

        val prefs = mockk<SettingsPreferences>(relaxed = true)
        every { prefs.latestSettings } returns settingsFlow
        every { prefs.settings } returns settingsFlow

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> gatewayResponse(chain.request()) })
            .build()
        val gatewayClient = NeonAudioGatewayClient(okHttpClient = okHttp, settingsPreferences = prefs)

        val networkMonitor = mockk<NetworkMonitor>(relaxed = true)
        every { networkMonitor.isOnCellular() } returns false

        val discoverRepo = mockk<com.neonsong.app.data.discover.DiscoverRepository>(relaxed = true)
        every { discoverRepo.feed } returns MutableStateFlow(emptyList())

        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { playerScopes += it }
        return MusicPlayer(
            context = context,
            innerTube = innerTube,
            losslessMusicApi = losslessApi,
            moduleDrmFactory = mockk(relaxed = true),
            moduleManager = mockk(relaxed = true),
            offlineLicense = mockk(relaxed = true),
            segBridge = mockk(relaxed = true),
            settingsPreferences = prefs,
            equalizerPreferences = mockk(relaxed = true),
            discoverRepository = discoverRepo,
            nativeAudioEngine = dagger.Lazy { mockk(relaxed = true) },
            audioEffectsEngine = mockk(relaxed = true),
            applicationScope = appScope,
            downloadedTrackDao = dagger.Lazy { mockk(relaxed = true) },
            usbDacMonitor = dacMonitor,
            exclusiveUsbOutput = mockk(relaxed = true),
            songPlayStatsRepository = dagger.Lazy { mockk(relaxed = true) },
            nativeAutoMixEngine = dagger.Lazy { mockk(relaxed = true) },
            autoDJController = dagger.Lazy { mockk(relaxed = true) },
            autoEqController = mockk(relaxed = true),
            networkMonitor = networkMonitor,
            loudnessPrefs = mockk(relaxed = true),
            neonAudioGatewayClient = gatewayClient,
        )
    }

    private fun seedCachedYtOpus(player: MusicPlayer, track: PlayableTrack): StreamCache {
        val identity = track.playbackIdentity()!!
        val ytCache = StreamCache(
            trackId = identity.trackId,
            youtubeVideoId = identity.youtubeVideoId,
            streamUrl = "https://rr1---sn.googlevideo.com/videoplayback?itag=251&id=${identity.youtubeVideoId}",
            expiresAt = System.currentTimeMillis() + 3_600_000L,
            mimeType = "audio/webm",
            audioCodec = "opus",
            bitrateKbps = 149,
            durationMs = 240_000L,
            itag = 251,
            clientProfile = "NEWPIPE",
            rawCodec = "opus",
            bitrate = 149_000,
            sampleRateHz = 48_000,
            mediaCacheKey = "youtube:${identity.youtubeVideoId}:251",
        )
        player.streamResolverForTesting.cache.putFromPlayback(ytCache)
        return ytCache
    }

    @Test
    fun `cached YouTube OPUS stream does NOT block JioSaavn 320k AAC when Gateway is enabled`() = runBlocking {
        val settingsFlow = MutableStateFlow(MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320))
        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val player = createPlayerWithGateway(settingsFlow, innerTube = innerTube) { req ->
            jioResponse(req, listOf(Triple("jio_kesariya", "Kesariya", "Arijit Singh")))
        }
        val track = PlayableTrack(
            title = "Kesariya",
            artist = "Arijit Singh",
            durationMs = 240_000L,
            videoId = "yt_kes_vid",
            internalTrackId = "yt_kes_vid",
        )
        seedCachedYtOpus(player, track)

        val resolved = player.resolveRemoteTrackAudioStream(
            track = track,
            videoId = track.videoId,
            allowLocalDownloads = false,
            allowLossless = true,
        )

        assertThat(resolved.url).isEqualTo("https://aac.saavncdn.com/555/jio_kesariya_320.mp4")
        assertThat(resolved.mimeType).isEqualTo("audio/mp4")
        assertThat(resolved.audioCodec).isEqualTo("320k AAC")
        assertThat(resolved.bitrateKbps).isEqualTo(320)
        coVerify(exactly = 0) { innerTube.resolveAudioStream(any(), any()) }
    }

    @Test
    fun `cached YouTube OPUS is used immediately when Gateway is disabled or lossless bypassed`() = runBlocking {
        val settingsFlow = MutableStateFlow(MiscSettings(neonGatewayEnabled = false, neonGatewayQuality = 320))
        var jioHits = 0
        val player = createPlayerWithGateway(settingsFlow) { req ->
            jioHits++
            jioResponse(req, listOf(Triple("jio_kesariya", "Kesariya", "Arijit Singh")))
        }
        val track = PlayableTrack(
            title = "Kesariya",
            artist = "Arijit Singh",
            durationMs = 240_000L,
            videoId = "yt_kes_vid",
            internalTrackId = "yt_kes_vid",
        )
        seedCachedYtOpus(player, track)

        val disabledResolved = player.resolveRemoteTrackAudioStream(
            track = track,
            videoId = track.videoId,
            allowLocalDownloads = false,
            allowLossless = true,
        )
        assertThat(disabledResolved.audioCodec).isEqualTo("OPUS")
        assertThat(disabledResolved.mimeType).isEqualTo("audio/webm")
        assertThat(jioHits).isEqualTo(0)

        settingsFlow.value = MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320)
        val bypassedResolved = player.resolveRemoteTrackAudioStream(
            track = track,
            videoId = track.videoId,
            allowLocalDownloads = false,
            allowLossless = false,
        )
        assertThat(bypassedResolved.audioCodec).isEqualTo("OPUS")
        assertThat(jioHits).isEqualTo(0)
    }

    @Test
    fun `when Gateway finds no JioSaavn match, falls back seamlessly to cached YouTube OPUS`() = runBlocking {
        val settingsFlow = MutableStateFlow(MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320))
        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val player = createPlayerWithGateway(settingsFlow, innerTube = innerTube) { req ->
            jioResponse(req, emptyList())
        }
        val track = PlayableTrack(
            title = "Rare Youtube Remix 123",
            artist = "UnknownBedroomProducer",
            durationMs = 240_000L,
            videoId = "yt_rare_vid",
            internalTrackId = "yt_rare_vid",
        )
        seedCachedYtOpus(player, track)

        val resolved = player.resolveRemoteTrackAudioStream(
            track = track,
            videoId = track.videoId,
            allowLocalDownloads = false,
            allowLossless = true,
        )

        assertThat(resolved.audioCodec).isEqualTo("OPUS")
        assertThat(resolved.url).contains("yt_rare_vid")
        coVerify(exactly = 0) { innerTube.resolveAudioStream(any(), any()) }
    }

    @Test
    fun `excluded 320k URL on retry falls back to 160k AAC instead of OPUS`() = runBlocking {
        val settingsFlow = MutableStateFlow(MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320))
        val player = createPlayerWithGateway(settingsFlow) { req ->
            jioResponse(req, listOf(Triple("jio_retry", "Night Changes", "One Direction")))
        }
        val track = PlayableTrack(
            title = "Night Changes",
            artist = "One Direction",
            durationMs = 240_000L,
            videoId = "yt_nc_vid",
            internalTrackId = "yt_nc_vid",
        )
        seedCachedYtOpus(player, track)

        val retryStream = player.resolveRemoteTrackAudioStream(
            track = track,
            videoId = track.videoId,
            allowLocalDownloads = false,
            allowLossless = true,
            excludedLosslessUrls = setOf("https://aac.saavncdn.com/555/jio_retry_320.mp4"),
        )

        assertThat(retryStream.url).isEqualTo("https://aac.saavncdn.com/555/jio_retry_160.mp4")
        assertThat(retryStream.audioCodec).isEqualTo("160k AAC")
        assertThat(retryStream.bitrateKbps).isEqualTo(160)
    }

    @Test
    fun `resolvePreferredQueueStream falls back to JioSaavn Gateway when lossless is unavailable`() = runBlocking {
        val settingsFlow = MutableStateFlow(
            MiscSettings(
                neonGatewayEnabled = true,
                neonGatewayQuality = 320,
                preferLosslessStreaming = false,
            ),
        )
        val losslessApi = mockk<LosslessMusicApi>(relaxed = true)
        coEvery { losslessApi.resolveStream(any(), any(), any(), any(), any(), any()) } returns null
        val player = createPlayerWithGateway(settingsFlow, losslessApi = losslessApi) { req ->
            jioResponse(req, listOf(Triple("jio_autodj", "Channa Mereya", "Arijit Singh")))
        }
        val track = PlayableTrack(
            title = "Channa Mereya",
            artist = "Arijit Singh",
            durationMs = 240_000L,
            videoId = "yt_cm_vid",
            internalTrackId = "yt_cm_vid",
        )

        val queueStream = player.resolvePreferredQueueStreamForTesting(track)

        assertThat(queueStream).isNotNull()
        assertThat(queueStream!!.url).isEqualTo("https://aac.saavncdn.com/555/jio_autodj_320.mp4")
        assertThat(queueStream.audioCodec).isEqualTo("320k AAC")
    }

    @Test
    fun `findPreparedStreamFor skips stale YouTube OPUS when Gateway is active and swaps YT OPUS for 160k AAC`() {
        val settingsFlow = MutableStateFlow(MiscSettings(neonGatewayEnabled = true, neonGatewayQuality = 320))
        val player = createPlayerWithGateway(settingsFlow) { req ->
            jioResponse(req, emptyList())
        }
        val track = PlayableTrack(
            title = "Gira Gira",
            artist = "Ado",
            durationMs = 240_000L,
            videoId = "yt_gira",
            internalTrackId = "yt_gira",
        )
        val ytPrepared = MusicPlayer.ResolvedStream(
            url = "https://rr1---sn.googlevideo.com/opus",
            mimeType = "audio/webm",
            bitrateKbps = 149,
            audioCodec = "OPUS",
            cacheKey = "youtube:yt_gira:251",
            youtubeCandidate = YouTubeAudioStream(
                videoId = "yt_gira",
                url = "https://rr1---sn.googlevideo.com/opus",
                itag = 251,
                mimeType = "audio/webm",
                codec = "opus",
                bitrate = 149_000,
                sampleRateHz = 48_000,
                durationMs = 240_000L,
                contentLength = 1_000L,
                isAdaptive = true,
                clientProfile = "NEWPIPE",
                authScope = "anon",
                expiresAtEpochMs = System.currentTimeMillis() + 3_600_000L,
            ),
            expiresAtEpochMs = System.currentTimeMillis() + 3_600_000L,
        )
        player.registerPreparedStreamForTesting(ytPrepared)

        // When Gateway is ON and not bypassed, prepared YouTube OPUS must not block Gateway
        assertThat(player.findPreparedStreamForTesting(track, "yt_gira", bypassLossless = false)).isNull()
        // When bypassed or Gateway disabled, cached YT stream still works
        assertThat(player.findPreparedStreamForTesting(track, "yt_gira", bypassLossless = true)).isEqualTo(ytPrepared)

        // Gateway 160k AAC upgrades existing YouTube OPUS queue stream
        val gateway160 = MusicPlayer.ResolvedStream(
            url = "https://aac.saavncdn.com/555/gira_160.mp4",
            mimeType = "audio/mp4",
            bitrateKbps = 160,
            audioCodec = "160k AAC",
            cacheKey = "lossless:${track.mediaIdKey()}:${LosslessMusicApi.QUALITY_MP3_320}",
            isLossless = false,
            samplingRateKHz = 44.1,
        )
        assertThat(player.isWorthSwappingForTesting(ytPrepared, gateway160)).isTrue()

        // If a Gateway prepared stream is registered, findPreparedStreamFor returns it first
        player.registerPreparedStreamForTesting(gateway160)
        assertThat(player.findPreparedStreamForTesting(track, "yt_gira", bypassLossless = false)).isEqualTo(gateway160)
    }
}
