package com.neonsong.app.data.lyrics

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.artwork.ProviderHttpOutcome
import com.neonsong.app.data.local.LyricsProvider
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.local.db.DownloadedTrackDao
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class LyricsProviderCooldownAndTimeoutTest {

    @Test
    fun `health tracker cools down immediately on 401 403 502 and after 2 timeouts`() {
        val now = AtomicLong(1_000L)
        val health = LyricsProviderHealthTracker { now.get() }

        assertThat(health.isAvailable(LyricsProviderId.MUSIXMATCH)).isTrue()
        health.recordOutcome(LyricsProviderId.MUSIXMATCH, ProviderHttpOutcome.HttpFailure(403))
        assertThat(health.isAvailable(LyricsProviderId.MUSIXMATCH)).isFalse()

        health.recordOutcome(LyricsProviderId.APPLE_MUSIC, ProviderHttpOutcome.HttpFailure(502))
        assertThat(health.isAvailable(LyricsProviderId.APPLE_MUSIC)).isFalse()

        health.recordOutcome(LyricsProviderId.SIMP_MUSIC, ProviderHttpOutcome.HttpFailure(401))
        assertThat(health.isAvailable(LyricsProviderId.SIMP_MUSIC)).isFalse()

        // Transient 503 should remain retryable
        health.recordOutcome(LyricsProviderId.LRCLIB, ProviderHttpOutcome.HttpFailure(503))
        assertThat(health.isAvailable(LyricsProviderId.LRCLIB)).isTrue()

        // 1 timeout does not open circuit; a subsequent 404 resets counter; 2 consecutive timeouts opens it
        health.recordTimeout(LyricsProviderId.BINI)
        assertThat(health.isAvailable(LyricsProviderId.BINI)).isTrue()
        health.recordOutcome(LyricsProviderId.BINI, ProviderHttpOutcome.NotFound)
        health.recordTimeout(LyricsProviderId.BINI)
        assertThat(health.isAvailable(LyricsProviderId.BINI)).isTrue()
        health.recordTimeout(LyricsProviderId.BINI)
        assertThat(health.isAvailable(LyricsProviderId.BINI)).isFalse()

        // Advance past 20-min cooldown -> recovers
        now.addAndGet(LyricsProviderHealthTracker.COOLDOWN_MS + 1L)
        assertThat(health.isAvailable(LyricsProviderId.MUSIXMATCH)).isTrue()
        assertThat(health.isAvailable(LyricsProviderId.BINI)).isTrue()
    }

    @Test
    fun `repository skips cooled down 403 and 502 providers while LRCLIB still resolves`() = runBlocking {
        val now = AtomicLong(10_000L)
        val health = LyricsProviderHealthTracker { now.get() }

        val mxmCalls = AtomicInteger(0)
        val simpCalls = AtomicInteger(0)
        val paxCalls = AtomicInteger(0)
        val lrclibCalls = AtomicInteger(0)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val host = chain.request().url.host
                when {
                    host.contains("musixmatch") -> {
                        mxmCalls.incrementAndGet()
                        resp(chain.request(), 403, "{}")
                    }
                    host.contains("simpmusic") -> {
                        simpCalls.incrementAndGet()
                        resp(chain.request(), 403, "{}")
                    }
                    host.contains("itunes.apple.com") -> {
                        resp(
                            chain.request(),
                            200,
                            """{"resultCount":1,"results":[{"trackId":123,"trackName":"Song","artistName":"Artist","trackTimeMillis":180000}]}""",
                        )
                    }
                    host.contains("paxsenix") -> {
                        paxCalls.incrementAndGet()
                        resp(chain.request(), 502, "bad gateway")
                    }
                    host.contains("lrclib.net") -> {
                        lrclibCalls.incrementAndGet()
                        resp(
                            chain.request(),
                            200,
                            """{"id":1,"trackName":"Song","artistName":"Artist","duration":180,"syncedLyrics":"[00:05.00] Hello world","plainLyrics":"Hello world"}""",
                        )
                    }
                    else -> resp(chain.request(), 404, "{}")
                }
            }
            .build()

        val settings = mockk<SettingsPreferences>()
        every { settings.settings } returns flowOf(MiscSettings(lyricsProvider = LyricsProvider.AUTO))
        val dao = mockk<DownloadedTrackDao>(relaxed = true)
        coEvery { dao.findByTitleAndArtist(any(), any()) } returns null
        coEvery { dao.findByTrackKey(any()) } returns null

        val repo = LyricsRepository(
            betterLyricsApi = BetterLyricsApi(client),
            kugouApi = KugouLyricsApi(client),
            lrclibApi = LrclibLyricsApi(client),
            appleMusicApi = AppleMusicLyricsApi(client),
            neonSongLyricsApi = NeonSongLyricsApi(client),
            biniApi = BiniLyricsApi(client),
            simpMusicApi = SimpMusicLyricsApi(client),
            musixmatchApi = MusixmatchLyricsApi(client),
            settingsPreferences = settings,
            downloadedTrackDao = dagger.Lazy { dao },
            providerHealth = health,
        )

        val first = repo.getLyrics("Song One", "Artist A", durationSeconds = 180, videoId = "vid1")
        assertThat(first).isInstanceOf(LyricsResult.Success::class.java)
        assertThat(mxmCalls.get()).isEqualTo(0)
        assertThat(simpCalls.get()).isEqualTo(1)
        assertThat(paxCalls.get()).isEqualTo(1)
        assertThat(lrclibCalls.get()).isEqualTo(1)

        // Second lookup within 20 min must NOT call 403/502 cooled providers again.
        val second = repo.getLyrics("Song Two", "Artist B", durationSeconds = 180, videoId = "vid2")
        assertThat(second).isInstanceOf(LyricsResult.Success::class.java)
        assertThat(mxmCalls.get()).isEqualTo(0)
        assertThat(simpCalls.get()).isEqualTo(1)
        assertThat(paxCalls.get()).isEqualTo(1)
        assertThat(lrclibCalls.get()).isEqualTo(2)
    }

    @Test
    fun `hanging OkHttp socket is cancelled promptly on timeout`() = runBlocking {
        val activeCall = AtomicReference<Call?>()
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                activeCall.set(chain.call())
                release.await(6, TimeUnit.SECONDS)
                throw java.io.IOException("released")
            }
            .build()
        try {
            val health = LyricsProviderHealthTracker()
            val observer = com.neonsong.app.data.artwork.LyricsHttpOutcomeObserver { outcome ->
                health.recordOutcome(LyricsProviderId.BINI, outcome)
            }
            val res = kotlinx.coroutines.withTimeoutOrNull(150L) {
                kotlinx.coroutines.withContext(observer) {
                    BiniLyricsApi(client).fetchLyrics("Song", "Artist")
                }
            }
            assertThat(res).isNull()
            assertThat(activeCall.get()?.isCanceled()).isTrue()
        } finally {
            release.countDown()
        }
    }

    @Test
    fun `BetterLyrics and Musixmatch abort cleanly on 401 and 403 while LRCLIB caps miss retries`() = runBlocking {
        val betterCalls = AtomicInteger(0)
        val mxmCalls = AtomicInteger(0)
        val lrcCalls = AtomicInteger(0)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url
                val host = url.host
                when {
                    host.contains("boidu.dev") -> {
                        betterCalls.incrementAndGet()
                        resp(chain.request(), 401, "{}")
                    }
                    host.contains("musixmatch") -> {
                        val count = mxmCalls.incrementAndGet()
                        if (url.encodedPath.contains("token.get")) {
                            resp(chain.request(), 200, """{"message":{"header":{"status_code":200},"body":{"user_token":"tok123"}}}""")
                        } else {
                            resp(chain.request(), 403, "{}")
                        }
                    }
                    host.contains("lrclib.net") -> {
                        lrcCalls.incrementAndGet()
                        if (url.encodedPath.endsWith("/get")) {
                            resp(chain.request(), 404, "{}")
                        } else {
                            resp(chain.request(), 200, "[]")
                        }
                    }
                    else -> resp(chain.request(), 404, "{}")
                }
            }
            .build()

        // 401 on BetterLyrics must abort on the very first endpoint (not 6-12 retries).
        assertThat(BetterLyricsApi(client).fetchWordLyrics("Song (feat. Guest)", "Artist", 180, "Album")).isNull()
        assertThat(betterCalls.get()).isEqualTo(1)

        // 403 on Musixmatch track.search after token.get must not clear & re-fetch token.
        assertThat(MusixmatchLyricsApi(client, com.neonsong.app.data.local.ProviderAccess {
            com.neonsong.app.data.local.ProviderKeys(musixmatch = "test")
        }).fetchLyrics("Song", "Artist", 180)).isNull()
        assertThat(mxmCalls.get()).isEqualTo(2)

        // LRCLIB miss collapses 8 historical attempts down to <= 3 requests.
        assertThat(LrclibLyricsApi(client).fetchLyrics("Song (feat. Guest)", "Artist", "Album", 180)).isNull()
        assertThat(lrcCalls.get()).isAtMost(3)
    }

    @Test
    fun `Auto skips other providers when Neon Song returns synced lyrics`() = runBlocking {
        val neonMock = mockk<NeonSongLyricsApi>()
        val appleMock = mockk<AppleMusicLyricsApi>()
        val biniMock = mockk<BiniLyricsApi>()
        val betterMock = mockk<BetterLyricsApi>()
        val kugouMock = mockk<KugouLyricsApi>()
        val simpMock = mockk<SimpMusicLyricsApi>()
        val mxmMock = mockk<MusixmatchLyricsApi>()
        val lrcMock = mockk<LrclibLyricsApi>()

        val wordResult = LyricsResult.Success(
            lines = listOf(
                LyricLine(
                    timeMs = 1_000L,
                    durationMs = 2_000L,
                    text = "Hello world",
                    syllables = listOf(LyricSyllable(1_000L, 1_000L, "Hello"), LyricSyllable(2_000L, 1_000L, "world")),
                ),
            ),
            isSynced = true,
            isWordSynced = true,
            plainLyrics = "Hello world",
            isInstrumental = false,
            source = "Neon Song (Word-Sync)",
        )
        coEvery { neonMock.fetchLyricsWithIsrc(any(), any(), any(), any(), any()) } returns (null to wordResult)
        coEvery { appleMock.fetchLyrics(any(), any(), any(), any()) } coAnswers {
            kotlinx.coroutines.delay(500L)
            null
        }

        val settings = mockk<SettingsPreferences>()
        every { settings.settings } returns flowOf(MiscSettings(lyricsProvider = LyricsProvider.AUTO))
        val dao = mockk<DownloadedTrackDao>(relaxed = true)
        coEvery { dao.findByTitleAndArtist(any(), any()) } returns null
        coEvery { dao.findByTrackKey(any()) } returns null

        val repo = LyricsRepository(
            betterLyricsApi = betterMock,
            kugouApi = kugouMock,
            lrclibApi = lrcMock,
            appleMusicApi = appleMock,
            neonSongLyricsApi = neonMock,
            biniApi = biniMock,
            simpMusicApi = simpMock,
            musixmatchApi = mxmMock,
            settingsPreferences = settings,
            downloadedTrackDao = dagger.Lazy { dao },
        )

        val resolved = repo.getLyrics("Hello Song", "Artist", durationSeconds = 180, videoId = "vid_fast")
        assertThat(resolved).isEqualTo(wordResult)
        io.mockk.coVerify(exactly = 0) { biniMock.identify(any(), any(), any(), any(), any()) }
        io.mockk.coVerify(exactly = 0) { betterMock.fetchWordLyrics(any(), any(), any(), any()) }
        io.mockk.coVerify(exactly = 0) { kugouMock.fetchWordLyrics(any(), any(), any()) }
        io.mockk.coVerify(exactly = 0) { simpMock.fetchLyrics(any(), any()) }
    }

    private fun resp(req: okhttp3.Request, code: Int, body: String): Response =
        Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("test")
            .body(body.toResponseBody())
            .build()
}
