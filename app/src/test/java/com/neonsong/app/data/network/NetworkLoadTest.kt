package com.neonsong.app.data.network

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.canvas.CommunityManifestCache
import com.neonsong.app.data.feed.FeedArtistPages
import com.neonsong.app.data.model.ArtistPageData
import com.neonsong.app.data.watch.WatchPrewarms
import com.neonsong.app.di.NetworkModule
import com.neonsong.app.di.SingleFlight
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Test

class NetworkLoadTest {
    @Test
    fun addonProbesShareConnectionsAndRetainTheirOwnPolicy() {
        val base = OkHttpClient.Builder().addInterceptor { error("Unexpected interceptor") }.build()
        val probe = NetworkModule.provideAddonProbeClient(base)
        assertThat(probe.connectionPool).isSameInstanceAs(base.connectionPool)
        assertThat(probe.dispatcher).isSameInstanceAs(base.dispatcher)
        assertThat(probe.interceptors).isEmpty()
        assertThat(probe.connectTimeoutMillis).isEqualTo(6_000)
        assertThat(probe.readTimeoutMillis).isEqualTo(8_000)
    }

    @Test
    fun cancellingOneWaiterLeavesTheSharedExtractionRunning() = runTest {
        val requests = SingleFlight<String, String>(this)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = launch {
            requests.run("track") {
                started.complete(Unit)
                release.await()
                "stream"
            }
        }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            requests.run("track") { error("duplicate extraction") }
        }
        first.cancelAndJoin()
        release.complete(Unit)
        assertThat(second.await()).isEqualTo("stream")
    }

    @Test
    fun equivalentRefreshesJoinAndOlderCompletionCannotOverwriteCache() = runTest {
        val requests = SingleFlight<String, String>(this)
        val old = CompletableDeferred<String>()
        val fresh = CompletableDeferred<String>()
        var cached: String? = null
        suspend fun fetch(refresh: String?, load: suspend () -> String) =
            requests.run("video", refresh, lookup = { if (refresh == null) cached else null },
                publish = { cached = it }, load = load)
        val prefetch = async(start = CoroutineStart.UNDISPATCHED) { fetch(null) { old.await() } }
        val recovery = async(start = CoroutineStart.UNDISPATCHED) { fetch("exclude-A") { fresh.await() } }
        val secondRecovery = async(start = CoroutineStart.UNDISPATCHED) {
            fetch("exclude-A") { error("duplicate recovery") }
        }
        fresh.complete("new")
        assertThat(recovery.await()).isEqualTo("new")
        assertThat(secondRecovery.await()).isEqualTo("new")
        old.complete("old")
        assertThat(prefetch.await()).isEqualTo("old")
        assertThat(fetch(null) { error("cache miss") }).isEqualTo("new")
    }

    @Test
    fun coldManifestOutageGetsShortRetryAndSuccessfulManifestGetsLongTtl() {
        var now = 0L
        val cache = CommunityManifestCache<String> { now }
        assertThat(cache.get { null }).isEmpty()
        now = 29_999L
        assertThat(cache.get { error("early retry") }).isEmpty()
        now++
        assertThat(cache.get { listOf("motion") }).containsExactly("motion")
        now += 30 * 60_000L - 1
        assertThat(cache.get { error("early refresh") }).containsExactly("motion")
        now++
        assertThat(cache.get { null }).containsExactly("motion")
        now += 30_000L
        assertThat(cache.get { listOf("updated") }).containsExactly("updated")
    }

    @Test
    fun failedAndCancelledPrewarmsCanRetryImmediately() = runTest {
        var now = 0L
        val tracker = WatchPrewarms { now }
        var writes = 0
        tracker.run("video", 100) { writes++; false }
        val entered = CompletableDeferred<Unit>()
        val cancelled = launch {
            tracker.run("video", 100) {
                writes++
                entered.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        entered.await()
        tracker.run("video", 100) { error("duplicate write") }
        cancelled.cancelAndJoin()
        tracker.run("video", 100) { writes++; true }
        tracker.run("video", 100) { error("already warm") }
        now += 10 * 60_000L
        tracker.run("video", 100) { writes++; true }
        assertThat(writes).isEqualTo(4)
    }

    @Test
    fun largerRangeAndEvictedStreamCanWarmAgain() = runTest {
        val tracker = WatchPrewarms { 50L }
        var writes = 0
        tracker.run("audio", 50) { writes++; true }
        tracker.run("audio", 100) { writes++; true }
        tracker.forget("audio")
        tracker.run("audio", 50) { writes++; true }
        assertThat(writes).isEqualTo(3)
    }

    @Test
    fun feedShelvesShareOneArtistRequestAndReuseItsResponse() = runTest {
        var calls = 0
        val released = CompletableDeferred<Unit>()
        val pages = FeedArtistPages(this) { id, name ->
            calls++
            released.await()
            ArtistPageData(name, id)
        }
        val releases = async(start = CoroutineStart.UNDISPATCHED) { pages.get("UC1", "Artist") }
        val albums = async(start = CoroutineStart.UNDISPATCHED) { pages.get("UC1", "Artist") }
        released.complete(Unit)
        assertThat(releases.await()).isSameInstanceAs(albums.await())
        assertThat(pages.get("UC1", "Artist")?.browseId).isEqualTo("UC1")
        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun failedArtistLookupCanRetryWithinTheSameRefresh() = runTest {
        var calls = 0
        val pages = FeedArtistPages(this) { id, name ->
            if (++calls == 1) throw java.io.IOException("offline")
            ArtistPageData(name, id)
        }
        assertThat(pages.get("UC1", "Artist")).isNull()
        assertThat(pages.get("UC1", "Artist")?.browseId).isEqualTo("UC1")
    }
}
