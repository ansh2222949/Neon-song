package com.neonsong.app.ui.home

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.generate.TasteProfileProvider
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SessionData
import com.neonsong.app.data.local.SessionPreferences
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.repository.HomeInitialData
import com.neonsong.app.data.repository.HomeRepository
import com.neonsong.app.data.repository.HomeStats
import com.neonsong.app.data.repository.LocalStatsRepository
import com.neonsong.app.data.repository.RecentTracksPage
import com.neonsong.app.data.repository.ScrobbleRepository
import com.neonsong.app.data.repository.ThemeRepository
import com.neonsong.app.data.repository.ViewingProfileState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class HomeStatsPollingTest {

    @Test
    fun pollSelectedStats_performsZeroPollsWhenHiddenAndResumesWhenSelected() = runTest {
        val visible = MutableStateFlow(false)
        var pollsStarted = 0
        var ticks = 0

        val job = launch {
            visible.pollSelectedStats {
                pollsStarted++
                while (true) {
                    ticks++
                    delay(12_000L)
                }
            }
        }

        runCurrent()
        advanceTimeBy(60_000L)
        assertThat(pollsStarted).isEqualTo(0)
        assertThat(ticks).isEqualTo(0)

        visible.value = true
        runCurrent()
        assertThat(pollsStarted).isEqualTo(1)
        assertThat(ticks).isEqualTo(1)

        advanceTimeBy(24_000L)
        runCurrent()
        assertThat(ticks).isEqualTo(3)

        visible.value = false
        runCurrent()
        val ticksBeforeHide = ticks
        advanceTimeBy(60_000L)
        assertThat(ticks).isEqualTo(ticksBeforeHide)

        visible.value = true
        runCurrent()
        assertThat(pollsStarted).isEqualTo(2)
        assertThat(ticks).isEqualTo(ticksBeforeHide + 1)

        job.cancel()
    }

    @Test
    fun homeViewModel_pollWhileVisible_skipsPollingWhileOffScreenAndResumesOnReturn() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val initialLoaded = CompletableDeferred<Unit>()
            val pollCalls = AtomicInteger(0)
            var activeFetchGate = CompletableDeferred<Unit>()

            val homeRepository = mockk<HomeRepository>(relaxed = true)
            coEvery { homeRepository.fetchInitialData(any(), any()) } coAnswers {
                initialLoaded.complete(Unit)
                Result.success(
                    HomeInitialData(
                        stats = HomeStats(10, 5, 3, 2),
                        recent = RecentTracksPage(null, emptyList(), page = 1, totalPages = 1, totalScrobbles = 10),
                        topTracks = emptyList(),
                    )
                )
            }
            coEvery { homeRepository.fetchRecentTracks(any(), any(), any(), any()) } coAnswers {
                pollCalls.incrementAndGet()
                activeFetchGate.complete(Unit)
                Result.success(RecentTracksPage(null, emptyList(), page = 1, totalPages = 1, totalScrobbles = 10))
            }
            coEvery { homeRepository.fetchStats(any(), any()) } coAnswers {
                Result.success(HomeStats(10, 5, 3, 2))
            }
            coEvery { homeRepository.fetchTopArtistsForPeriod(any(), any(), any()) } returns Result.success(emptyList())
            coEvery { homeRepository.fetchTopAlbums(any(), any(), any()) } returns Result.success(emptyList())
            coEvery { homeRepository.fetchTopTracksForPeriod(any(), any(), any()) } returns Result.success(emptyList())

            val sessionFlow = MutableStateFlow(SessionData(apiKey = "k", apiSecret = "s", username = "alice"))
            val sessionPreferences = mockk<SessionPreferences>(relaxed = true) {
                every { session } returns sessionFlow
            }
            val settingsFlow = MutableStateFlow(MiscSettings())
            val settingsPreferences = mockk<SettingsPreferences>(relaxed = true) {
                every { settings } returns settingsFlow
            }
            val scrobbleEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
            val scrobbleRepository = mockk<ScrobbleRepository>(relaxed = true) {
                every { this@mockk.scrobbleEvents } returns scrobbleEvents
            }

            val viewModel = HomeViewModel(
                homeRepository = homeRepository,
                localStatsRepository = mockk<LocalStatsRepository>(relaxed = true),
                tasteProfileProvider = mockk<TasteProfileProvider>(relaxed = true),
                sessionPreferences = sessionPreferences,
                themeRepository = mockk<ThemeRepository>(relaxed = true),
                viewingProfileState = ViewingProfileState(),
                settingsPreferences = settingsPreferences,
                scrobbleRepository = scrobbleRepository,
            )

            withTimeout(2_000L) { initialLoaded.await() }
            runCurrent()

            val visible = MutableStateFlow(false)
            val pollJob = launch { viewModel.pollWhileVisible(visible) }

            runCurrent()
            advanceTimeBy(60_000L)
            scrobbleEvents.tryEmit(Unit)
            advanceTimeBy(5_000L)

            assertThat(pollCalls.get()).isEqualTo(0)
            coVerify(exactly = 0) { homeRepository.fetchRecentTracks(any(), any(), any(), any()) }
            coVerify(exactly = 0) { homeRepository.fetchStats(any(), any()) }

            visible.value = true
            runCurrent()
            withTimeout(2_000L) { activeFetchGate.await() }
            assertThat(pollCalls.get()).isAtLeast(1)

            visible.value = false
            runCurrent()
            Thread.sleep(50L)
            val callsAfterHide = pollCalls.get()
            advanceTimeBy(60_000L)
            scrobbleEvents.tryEmit(Unit)
            advanceTimeBy(5_000L)
            assertThat(pollCalls.get()).isEqualTo(callsAfterHide)

            activeFetchGate = CompletableDeferred()
            visible.value = true
            runCurrent()
            withTimeout(2_000L) { activeFetchGate.await() }
            assertThat(pollCalls.get()).isGreaterThan(callsAfterHide)

            pollJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }
}
