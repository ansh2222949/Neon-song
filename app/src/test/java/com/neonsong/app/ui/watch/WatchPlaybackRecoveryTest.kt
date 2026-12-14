package com.neonsong.app.ui.watch

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.neonsong.app.data.watch.withWatchResolutionDeadline
import io.mockk.Called
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifySequence
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WatchPlaybackRecoveryTest {
    @Test fun newSourceUsesItsDefaultPositionAndVodResumesAtItsSavedPosition() {
        val player = mockk<Player>(relaxed = true)
        player.seekToWatchStart(0L)
        player.seekToWatchStart(18_000L)
        verifySequence {
            player.seekToDefaultPosition()
            player.seekTo(18_000L)
        }
    }

    @Test fun expiredLiveWindowReusesSourceAndPreservesPlayIntent() {
        val player = mockk<Player>(relaxed = true)
        assertTrue(player.recoverExpiredLiveWindow(true, PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW))
        verifySequence {
            player.seekToDefaultPosition()
            player.prepare()
        }
    }

    @Test fun unrelatedErrorsKeepTheirExistingRecoveryPath() {
        val player = mockk<Player>()
        assertFalse(player.recoverExpiredLiveWindow(false, PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW))
        assertFalse(player.recoverExpiredLiveWindow(true, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        verify { player wasNot Called }
    }

    @Test fun stalledLookupTimesOutOnceAndClearsTheWorker() = runTest {
        var attempts = 0
        var stopped = false
        val result = runCatching {
            withWatchResolutionDeadline {
                attempts++
                try { awaitCancellation() } finally { stopped = true }
            }
        }
        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue(stopped)
        assertEquals(1, attempts)
        assertEquals(45_000L, testScheduler.currentTime)
    }

    @Test fun fastLookupReturnsImmediatelyAndUserCancellationPropagates() = runTest {
        assertEquals("ready", withWatchResolutionDeadline { "ready" })
        assertEquals(0L, testScheduler.currentTime)
        val entered = CompletableDeferred<Unit>()
        val job = launch {
            withWatchResolutionDeadline {
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        entered.await()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(0L, testScheduler.currentTime)
    }
}
