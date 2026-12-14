package com.neonsong.app.data.artwork

import com.neonsong.app.data.music.ExtractorLeases
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ProviderSchedulingTest {
    @Test fun readyFallbackWaitsOnlyForThePreferenceGrace() = runTest {
        val slow = CompletableDeferred<String?>()
        val fast = CompletableDeferred<String?>("fallback")
        assertEquals(1 to "fallback", preferredProviderHit(listOf(slow, fast), 350))
        assertTrue(slow.isCancelled)
        assertEquals(350L, testScheduler.currentTime)
    }

    @Test fun preferredProviderWinsIfReadyWithinGrace() = runTest {
        val preferred = async { delay(200); "preferred" }
        val fallback = CompletableDeferred<String?>("fallback")
        assertEquals(0 to "preferred", preferredProviderHit(listOf(preferred, fallback)))
    }

    @Test fun failuresCoolOnlyTheirProviderAndHealthyMissesCanRetry() = runBlocking {
        var now = 0L
        val health = ProviderHealth { now }
        assertNull(health.attempt<String>("Apple", 2_000) { throw IOException("offline") })
        var retries = 0
        assertNull(health.attempt<String>("Apple", 2_000) { retries++; "unexpected" })
        assertEquals(0, retries)
        assertNull(health.attempt<String>("Tidal", 2_000) { null })
        assertEquals("cover", health.attempt("Tidal", 2_000) { "cover" })
        now += 30_000
        assertEquals("motion", health.attempt("Apple", 2_000) { "motion" })
    }

    @Test fun foregroundExtractionGetsIndependentMutableStateWhilePrefetchIsActive() {
        val leases = ExtractorLeases { StringBuilder() }
        val prefetch = requireNotNull(leases.acquire())
        prefetch.append("visitor")
        val foreground = requireNotNull(leases.acquire())
        foreground.append("account")
        assertNull(leases.acquire())
        assertNotSame(prefetch, foreground)
        assertEquals("visitor", prefetch.toString())
        leases.release(prefetch)
        leases.release(foreground)
        assertSame(prefetch, leases.acquire())
    }
}
