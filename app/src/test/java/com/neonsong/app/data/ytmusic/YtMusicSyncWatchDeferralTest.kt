package com.neonsong.app.data.ytmusic

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.InnerTubeTrafficGuard
import com.neonsong.app.data.playlist.PlaylistRepository
import com.neonsong.app.ui.watch.WatchSessionCoordinator
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class YtMusicSyncWatchDeferralTest {

    private lateinit var scope: CoroutineScope
    private lateinit var playlistRepository: PlaylistRepository
    private lateinit var preferences: YtMusicPreferences
    private lateinit var libraryManager: YtMusicLibraryManager
    private lateinit var sessionCoordinator: WatchSessionCoordinator
    private lateinit var syncManager: YtMusicSyncManager
    private val now = AtomicLong(10_000_000L)

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        playlistRepository = mockk(relaxed = true)
        every { playlistRepository.changes } returns MutableSharedFlow()
        coEvery { playlistRepository.getAll() } returns emptyList()

        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val auth = mockk<YtMusicAuthManager>(relaxed = true)
        every { auth.connection } returns MutableStateFlow(
            YtConnection(cookies = mapOf("SAPISID" to "test_sapisid"), accountName = "Tester"),
        )
        coEvery { auth.refreshCookiesFromCookieManager() } returns true

        preferences = mockk(relaxed = true)
        every { preferences.playlistSyncMutex } returns Mutex()
        coEvery { preferences.isSyncActive() } returns true
        every { preferences.syncedPlaylistIds } returns flowOf(emptySet())

        libraryManager = mockk(relaxed = true)
        sessionCoordinator = WatchSessionCoordinator()
        syncManager = YtMusicSyncManager(
            playlistRepository = playlistRepository,
            innerTube = innerTube,
            ytAuth = auth,
            preferences = preferences,
            libraryManager = libraryManager,
            applicationScope = scope,
            trafficGuard = InnerTubeTrafficGuard.createForTest { now.get() },
            watchSessionCoordinator = sessionCoordinator,
        ).apply {
            nowMs = { now.get() }
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `background sync is deferred while Watch or Shorts is active and runs when idle`() = runTest {
        syncManager.start()
        sessionCoordinator.setWatchTabActive(true)
        syncManager.onForeground()

        assertThat(syncManager.syncNow("startup")).isFalse()
        assertThat(syncManager.syncNow("periodic")).isFalse()
        assertThat(syncManager.syncNow("foreground")).isFalse()
        assertThat(syncManager.syncNow("change")).isFalse()
        coVerify(exactly = 0) { playlistRepository.getAll() }

        // Manual sync triggered explicitly by user still runs cleanly.
        assertThat(syncManager.syncNow("manual")).isTrue()
        coVerify(exactly = 1) { playlistRepository.getAll() }

        // Even after leaving Watch tab, automatic periodic/foreground sync respects MIN_AUTOMATIC_SYNC_INTERVAL_MS.
        sessionCoordinator.setWatchTabActive(false)
        assertThat(syncManager.syncNow("foreground")).isFalse()
        coVerify(exactly = 1) { playlistRepository.getAll() }

        // Queue another deferred sync during active Shorts playback, advance past cooldown, then exit Shorts.
        sessionCoordinator.setWatchShortsActive(true)
        assertThat(syncManager.syncNow("periodic")).isFalse()
        now.addAndGet(YtMusicSyncManager.MIN_AUTOMATIC_SYNC_INTERVAL_MS + 1_000L)
        sessionCoordinator.setWatchShortsActive(false)
        runCurrent()

        coVerify(exactly = 2) { playlistRepository.getAll() }
    }
}
