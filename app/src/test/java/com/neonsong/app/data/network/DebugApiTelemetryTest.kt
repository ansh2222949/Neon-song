package com.neonsong.app.data.network

import com.google.common.truth.Truth.assertThat
import okhttp3.Call
import okhttp3.Connection
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class DebugApiTelemetryTest {

    private lateinit var client: OkHttpClient
    private lateinit var clockMs: AtomicLong
    private lateinit var infoLogs: MutableList<Pair<String, String>>
    private lateinit var warnLogs: MutableList<Pair<String, String>>
    private lateinit var tracker: DebugApiTelemetryTracker

    @Before
    fun setUp() {
        client = OkHttpClient()
        clockMs = AtomicLong(1_000L)
        infoLogs = mutableListOf()
        warnLogs = mutableListOf()
        tracker = DebugApiTelemetryTracker(
            clockMs = { clockMs.get() },
            logInfo = { tag, msg -> synchronized(infoLogs) { infoLogs += tag to msg } },
            logWarn = { tag, msg -> synchronized(warnLogs) { warnLogs += tag to msg } },
            scheduleBackgroundTimers = false,
        )
    }

    @Test
    fun `classifyProvider maps all supported domains and BotGuard path accurately`() {
        val cases = listOf(
            "https://music.youtube.com/youtubei/v1/browse" to "YT_Music",
            "https://www.youtube.com/youtubei/v1/player" to "YT_Watch",
            "https://www.youtube.com/api/jnn/v1/Create" to "BotGuard",
            "https://rr1---sn-abcd.googlevideo.com/videoplayback" to "MediaStream_TTFB",
            "https://amp-api.music.apple.com/v1/catalog/us/songs" to "Canvas_Apple",
            "https://music.apple.com/us/album/test" to "Canvas_Apple",
            "https://openapi.tidal.com/v2/tracks" to "Canvas_Tidal",
            "https://canvas-proxy.example.workers.dev/canvas" to "Canvas_Community",
            "https://itunes.apple.com/search?term=test" to "Artwork_iTunes",
            "https://api.deezer.com/search" to "Artwork_Deezer",
            "https://api.spotify.com/v1/tracks" to "Spotify",
            "https://lrclib.net/api/get" to "Lyrics_LRCLIB",
            "https://lyrics.paxsenix.org/search" to "Lyrics_Paxsenix",
            "https://api.binimum.org/lyrics" to "Lyrics_Bini",
            "https://lyrics.boidu.dev/query" to "Lyrics_Better",
            "https://lyrics.kugou.com/search" to "Lyrics_Kugou",
            "https://api-lyrics.simpmusic.org/v1" to "Lyrics_SimpMusic",
            "https://apic-desktop.musixmatch.com/ws/1.1/macro.subtitles.get" to "Lyrics_Musixmatch",
            "https://sponsor.ajay.app/api/skipSegments" to "SponsorBlock",
            "https://ws.audioscrobbler.com/2.0/" to "LastFM",
            "https://suggestqueries.google.com/complete/search" to "Suggestions",
            "https://api.github.com/repos/foo/bar" to "Other(api.github.com)",
        )
        for ((url, expected) in cases) {
            assertThat(DebugApiTelemetry.classifyProvider(url.toHttpUrl())).isEqualTo(expected)
        }
    }

    @Test
    fun credentialsAndQueryValuesNeverReachTelemetry() {
        val interceptor = tracker.createInterceptor()
        executeChain(interceptor, "https://addon.invalid/a/private-token/manifest.json?key=private-key") { req ->
            clockMs.addAndGet(6500L)
            tracker.checkStuckCalls()
            response(req, 200)
        }
        val messages = (infoLogs + warnLogs).joinToString()
        assertThat(messages).contains("/[redacted]")
        assertThat(messages).doesNotContain("private-token")
        assertThat(messages).doesNotContain("private-key")
    }

    @Test
    fun `interceptor logs DONE and aggregates ok fail avgMs and maxMs per provider`() {
        val interceptor = tracker.createInterceptor()

        executeChain(interceptor, "https://music.youtube.com/youtubei/v1/browse") { req ->
            clockMs.addAndGet(100L)
            response(req, 200)
        }
        executeChain(interceptor, "https://music.youtube.com/youtubei/v1/next") { req ->
            clockMs.addAndGet(300L)
            response(req, 500)
        }

        assertThat(tracker.inFlightCount()).isEqualTo(0)
        assertThat(infoLogs).hasSize(2)
        assertThat(infoLogs[0].first).isEqualTo(DebugApiTelemetry.TAG_AUDIT)
        assertThat(infoLogs[0].second).isEqualTo(
            "DONE provider=YT_Music status=200 ms=100 total=1 inFlight=0 path=/youtubei/v1/browse",
        )
        assertThat(infoLogs[1].second).isEqualTo(
            "DONE provider=YT_Music status=500 ms=300 total=2 inFlight=0 path=/youtubei/v1/next",
        )

        val snap = tracker.snapshots().single()
        assertThat(snap.provider).isEqualTo("YT_Music")
        assertThat(snap.total).isEqualTo(2)
        assertThat(snap.ok).isEqualTo(1)
        assertThat(snap.fail).isEqualTo(1)
        assertThat(snap.cancelled).isEqualTo(0)
        assertThat(snap.avgMs).isEqualTo(200)
        assertThat(snap.maxMs).isEqualTo(300)
        assertThat(snap.lastStatus).isEqualTo("500")
    }

    @Test
    fun `interceptor records TIMEOUT CANCELLED and ERR outcomes`() {
        val interceptor = tracker.createInterceptor()

        val timedOut = runCatching {
            executeChain(interceptor, "https://lrclib.net/api/get") {
                clockMs.addAndGet(250L)
                throw SocketTimeoutException("read timed out")
            }
        }
        assertThat(timedOut.isFailure).isTrue()

        val cancelReq = Request.Builder().url("https://lrclib.net/api/search").build()
        val cancelledCall = client.newCall(cancelReq)
        cancelledCall.cancel()
        val cancelled = runCatching {
            executeChain(interceptor, cancelReq, cancelledCall) {
                clockMs.addAndGet(40L)
                throw IOException("Canceled")
            }
        }
        assertThat(cancelled.isFailure).isTrue()

        val errored = runCatching {
            executeChain(interceptor, "https://lrclib.net/api/cached") {
                clockMs.addAndGet(15L)
                throw IOException("connection reset")
            }
        }
        assertThat(errored.isFailure).isTrue()

        val doneMessages = infoLogs.map { it.second }
        assertThat(doneMessages[0]).contains("DONE provider=Lyrics_LRCLIB status=TIMEOUT ms=250 total=1 inFlight=0")
        assertThat(doneMessages[1]).contains("DONE provider=Lyrics_LRCLIB status=CANCELLED ms=40 total=2 inFlight=0")
        assertThat(doneMessages[2]).contains("DONE provider=Lyrics_LRCLIB status=ERR ms=15 total=3 inFlight=0")

        val snap = tracker.snapshots().single()
        assertThat(snap.fail).isEqualTo(2)
        assertThat(snap.cancelled).isEqualTo(1)
        assertThat(snap.lastStatus).isEqualTo("ERR")
    }

    @Test
    fun `summary only logs when new calls occurred and reset clears stats`() {
        tracker.logSummary(force = false)
        assertThat(infoLogs).isEmpty()

        val interceptor = tracker.createInterceptor()
        executeChain(interceptor, "https://sponsor.ajay.app/api/skipSegments") { req ->
            clockMs.addAndGet(55L)
            response(req, 200)
        }
        infoLogs.clear()

        tracker.logSummary(force = false)
        assertThat(infoLogs).hasSize(1)
        assertThat(infoLogs.single().first).isEqualTo(DebugApiTelemetry.TAG_SUMMARY)
        assertThat(infoLogs.single().second).contains("ApiAuditSummary (total=1, inFlight=0)")
        assertThat(infoLogs.single().second).contains("SponsorBlock")

        infoLogs.clear()
        tracker.logSummary(force = false)
        assertThat(infoLogs).isEmpty()

        tracker.logSummary(force = true)
        assertThat(infoLogs).hasSize(1)

        tracker.reset()
        assertThat(tracker.snapshots()).isEmpty()
    }

    @Test
    fun `watchdog flags non-media calls exceeding 6000ms and skips MediaStream_TTFB`() {
        val interceptor = tracker.createInterceptor()
        val started = CountDownLatch(2)
        val release = CountDownLatch(1)

        val mediaThread = Thread {
            executeChain(interceptor, "https://rr2---sn.googlevideo.com/videoplayback") { req ->
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
                response(req, 200)
            }
        }
        val apiThread = Thread {
            executeChain(interceptor, "https://www.youtube.com/youtubei/v1/next") { req ->
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
                response(req, 200)
            }
        }
        mediaThread.start()
        apiThread.start()
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()

        clockMs.addAndGet(6_100L)
        tracker.checkStuckCalls()
        assertThat(warnLogs).hasSize(1)
        assertThat(warnLogs.single().first).isEqualTo(DebugApiTelemetry.TAG_AUDIT)
        assertThat(warnLogs.single().second).isEqualTo(
            "STUCK provider=YT_Watch elapsedMs=6100 host=www.youtube.com path=/youtubei/v1/next",
        )

        // Within the same 6s repeat window, do not spam.
        clockMs.addAndGet(3_000L)
        tracker.checkStuckCalls()
        assertThat(warnLogs).hasSize(1)

        // Next 6s interval emits a repeat alert.
        clockMs.addAndGet(3_100L)
        tracker.checkStuckCalls()
        assertThat(warnLogs).hasSize(2)
        assertThat(warnLogs[1].second).contains("elapsedMs=12200")

        release.countDown()
        mediaThread.join(5_000)
        apiThread.join(5_000)
        assertThat(tracker.inFlightCount()).isEqualTo(0)
    }

    private fun executeChain(
        interceptor: Interceptor,
        url: String,
        handler: (Request) -> Response,
    ): Response {
        val request = Request.Builder().url(url).build()
        return executeChain(interceptor, request, client.newCall(request), handler)
    }

    private fun executeChain(
        interceptor: Interceptor,
        request: Request,
        call: Call,
        handler: (Request) -> Response,
    ): Response {
        val chain = object : Interceptor.Chain {
            override fun request(): Request = request
            override fun proceed(req: Request): Response = handler(req)
            override fun connection(): Connection? = null
            override fun call(): Call = call
            override fun connectTimeoutMillis(): Int = 15_000
            override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun readTimeoutMillis(): Int = 15_000
            override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun writeTimeoutMillis(): Int = 15_000
            override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        }
        return interceptor.intercept(chain)
    }

    private fun response(request: Request, code: Int): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..399) "OK" else "Error")
            .build()
}
