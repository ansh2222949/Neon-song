package com.neonsong.app.data.network

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.canvas.TidalAuthCooldown
import com.neonsong.app.data.canvas.TidalCanvas
import com.neonsong.app.data.music.potoken.BotGuardTokenGenerator
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class BotGuardTidalAndImageCoalescingTest {

    @Before
    fun setUp() {
        TidalAuthCooldown.reset()
    }

    @After
    fun tearDown() {
        TidalAuthCooldown.reset()
    }

    @Test
    fun `Tidal 401 triggers 30 min cooldown immediately and skips subsequent calls`() {
        val networkCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkCalls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .body("{}".toResponseBody())
                    .build()
            }
            .build()

        // First call tries Tidal once, receives 401, and aborts fallback album/alt queries.
        assertThat(TidalCanvas.search(client, "Song", "Artist", "Album", token = "test-token")).isNull()
        assertThat(networkCalls.get()).isEqualTo(1)
        assertThat(TidalAuthCooldown.isBlocked()).isTrue()

        // Second search must be skipped immediately without hitting network.
        assertThat(TidalCanvas.search(client, "Other Song", "Other Artist", null, token = "test-token")).isNull()
        assertThat(TidalCanvas.searchAlbum(client, "Album", "Artist", token = "test-token")).isNull()
        assertThat(networkCalls.get()).isEqualTo(1)
    }

    @Test
    fun `BotGuard 403 triggers 15 min cooldown on first failure and resets on network change`() {
        val now = AtomicLong(100_000L)
        val controller = BotGuardTokenGenerator.BotGuardCooldownController { now.get() }

        assertThat(controller.isBlocked()).isFalse()
        assertThat(controller.recordFailure(httpCode = 403)).isTrue()
        assertThat(controller.isBlocked()).isTrue()

        // Remains blocked before 15 minutes
        now.addAndGet(BotGuardTokenGenerator.BOOTSTRAP_COOLDOWN_MS - 1_000L)
        assertThat(controller.isBlocked()).isTrue()

        // Network change clears cooldown immediately
        controller.reset()
        assertThat(controller.isBlocked()).isFalse()

        // Non-HTTP transient failures still wait for threshold of 3
        controller.recordFailure(httpCode = null)
        controller.recordFailure(httpCode = null)
        assertThat(controller.isBlocked()).isFalse()
        controller.recordFailure(httpCode = null)
        assertThat(controller.isBlocked()).isTrue()
    }

    @Test
    fun `InFlightImageGetCoalescer deduplicates 4 concurrent identical GET requests into 1 network call`() {
        val upstreamHits = AtomicInteger(0)
        val leaderEntered = CountDownLatch(1)
        val followersWaiting = CountDownLatch(3)
        val coalescer = InFlightImageGetCoalescer()
        val releaseLeader = CountDownLatch(1)

        val payload = ByteArray(1024) { (it % 127).toByte() }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                // Each follower checks cancellation on entering awaitOutcome. Wait for
                // all three to join instead of relying on thread scheduling under load.
                coalescer.intercept(object : okhttp3.Interceptor.Chain by chain {
                    private var joined = false
                    override fun call(): okhttp3.Call {
                        if (!joined) {
                            joined = true
                            followersWaiting.countDown()
                        }
                        return chain.call()
                    }
                })
            }
            .addInterceptor { chain ->
                upstreamHits.incrementAndGet()
                leaderEntered.countDown()
                check(releaseLeader.await(20, TimeUnit.SECONDS))
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody())
                    .build()
            }
            .build()

        val url = "https://is1-ssl.mzstatic.com/image/thumb/test/24UMGIM21868.rgb.jpg/600x600bb.jpg"
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = (1..4).map {
                pool.submit(Callable {
                    client.newCall(Request.Builder().url(url).build()).execute().use { res ->
                        res.code to res.body?.bytes()
                    }
                })
            }
            assertThat(leaderEntered.await(5, TimeUnit.SECONDS)).isTrue()
            assertThat(followersWaiting.await(10, TimeUnit.SECONDS)).isTrue()
            releaseLeader.countDown()

            for (f in futures) {
                val (code, bytes) = f.get(5, TimeUnit.SECONDS)
                assertThat(code).isEqualTo(200)
                assertThat(bytes).isEqualTo(payload)
            }
            assertThat(upstreamHits.get()).isEqualTo(1)
        } finally {
            releaseLeader.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `concurrent initial Tidal searches serialize probe so 401 causes only 1 network request`() {
        val networkCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkCalls.incrementAndGet()
                Thread.sleep(60L)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .body("{}".toResponseBody())
                    .build()
            }
            .build()

        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = (1..4).map { idx ->
                pool.submit(Callable {
                    TidalCanvas.search(client, "Song $idx", "Artist $idx", null, token = "test-token")
                })
            }
            for (f in futures) {
                assertThat(f.get(5, TimeUnit.SECONDS)).isNull()
            }
            assertThat(networkCalls.get()).isEqualTo(1)
            assertThat(TidalAuthCooldown.isBlocked()).isTrue()
        } finally {
            pool.shutdownNow()
        }
    }
}
