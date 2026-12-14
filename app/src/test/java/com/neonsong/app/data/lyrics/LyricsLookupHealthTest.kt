package com.neonsong.app.data.lyrics

import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.local.db.DownloadedTrackDao
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOf
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LyricsLookupHealthTest {
    private fun repository(client: OkHttpClient): LyricsRepository {
        val settings = mockk<SettingsPreferences>()
        every { settings.settings } returns flowOf(MiscSettings())
        val dao = mockk<DownloadedTrackDao>(relaxed = true)
        io.mockk.coEvery { dao.findByTitleAndArtist(any(), any()) } returns null
        io.mockk.coEvery { dao.findByTrackKey(any()) } returns null
        return LyricsRepository(mockk(), mockk(), LrclibLyricsApi(client), mockk(), mockk(),
            mockk(), mockk(), mockk(), settings, dagger.Lazy { dao })
    }

    @Test fun outageIsRetryableAndOnlyConfirmedMissIsCached() = runBlocking {
        val calls = AtomicInteger()
        var outage = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            val code = if (outage) 503 else if (chain.request().url.encodedPath.endsWith("/get")) 404 else 200
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("test").body("[]".toResponseBody()).build()
        }.build()
        val repo = repository(client)
        suspend fun fetch() = repo.getLyrics("Song", "Artist", wordByWord = false)
        assertTrue(fetch() is LyricsResult.Error)
        outage = false
        assertEquals(LyricsResult.Empty, fetch())
        val afterMiss = calls.get()
        assertTrue(afterMiss > 1)
        assertEquals(LyricsResult.Empty, fetch())
        assertEquals(afterMiss, calls.get())
    }

    @Test fun missExpiresAndErrorsClearPriorMiss() {
        var time = 0L
        val cache = CatalogueMisses { time }
        cache.record("track", LyricsResult.Empty)
        assertTrue(cache.contains("track"))
        time += 30_000L
        assertFalse(cache.contains("track"))
        cache.record("track", LyricsResult.Empty)
        cache.record("track", LyricsResult.Error("timeout"))
        assertFalse(cache.contains("track"))
    }

    @Test fun lastSubscriberCancellationCancelsActualOkHttpCall() = runBlocking {
        val started = CompletableDeferred<Call>()
        val released = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            started.complete(chain.call())
            released.await(5, TimeUnit.SECONDS)
            throw java.io.IOException("finished")
        }.build()
        val repo = repository(client)
        try {
            val waiter = launch { repo.getLyrics("Song", "Artist", wordByWord = false) }
            val call = withTimeout(5_000) { started.await() }
            waiter.cancelAndJoin()
            withTimeout(2_000) { while (!call.isCanceled()) delay(5) }
        } finally {
            released.countDown()
        }
    }

    @Test fun overlappingSubscribersShareOneLookupWhenFirstSkips() = runBlocking {
        val shared = SharedLyricsLookups()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = launch {
            shared.run("track", {}) { entered.complete(Unit); release.await(); LyricsResult.Empty }
        }
        entered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            shared.run("track", {}) { error("duplicate") }
        }
        first.cancelAndJoin()
        release.complete(Unit)
        assertEquals(LyricsResult.Empty, second.await())
    }
}
