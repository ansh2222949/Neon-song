package com.neonsong.app.playback.autodj

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.playback.PlayableTrack
import io.mockk.mockk
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class SongAcousticRecoveryTest {
    @Test
    fun failedAnalysisBacksOffAndRecoversWithoutRestartingPlayback() {
        val repo = SongAcousticRepository(RuntimeEnvironment.getApplication(), mockk())
        val track = PlayableTrack(title = "Test", artist = "Artist")
        val attempts = AtomicInteger()
        val failed = CountDownLatch(1)
        repo.requestAnalysis("song", track) {
            attempts.incrementAndGet()
            failed.countDown()
            throw java.io.IOException("Source unavailable")
        }
        check(failed.await(5, TimeUnit.SECONDS))

        // The worker is serial. Reaching the next provider means the failure was recorded.
        val recorded = CountDownLatch(1)
        repo.requestAnalysis("next", track) { recorded.countDown(); null }
        check(recorded.await(5, TimeUnit.SECONDS))
        repo.requestAnalysis("song", track) { attempts.incrementAndGet(); null }
        val drained = CountDownLatch(1)
        repo.requestAnalysis("barrier", track) { drained.countDown(); null }
        check(drained.await(5, TimeUnit.SECONDS))
        assertThat(attempts.get()).isEqualTo(1)

        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        val retried = CountDownLatch(1)
        repo.requestAnalysis("song", track) {
            attempts.incrementAndGet()
            retried.countDown()
            null
        }
        assertThat(retried.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(attempts.get()).isEqualTo(2)
    }

    @Test
    fun replacingTheUpcomingTrackDropsItsQueuedDecode() {
        val repo = SongAcousticRepository(RuntimeEnvironment.getApplication(), mockk())
        val track = PlayableTrack(title = "Test", artist = "Artist")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val discarded = AtomicInteger()
        repo.requestAnalysis("playing", track) {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            null
        }
        check(started.await(5, TimeUnit.SECONDS))
        try {
            repo.requestAnalysis("old", track) { discarded.incrementAndGet(); null }
            repo.requestAnalysis("over-limit", track) { discarded.incrementAndGet(); null }
            repo.retainAnalysis("playing", "new")
        } finally {
            release.countDown()
        }
        // A cancelled job can occupy its slot until its queued continuation drains.
        val accepted = CountDownLatch(1)
        repeat(100) {
            repo.requestAnalysis("new", track) { accepted.countDown(); null }
            if (accepted.await(50, TimeUnit.MILLISECONDS)) {
                assertThat(discarded.get()).isEqualTo(0)
                return
            }
        }
        error("The next track never acquired an analysis slot")
    }
}
