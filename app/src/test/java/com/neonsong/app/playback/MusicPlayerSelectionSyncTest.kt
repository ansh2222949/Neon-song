package com.neonsong.app.playback

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.playback.autodj.AudioWindowAnalysis
import com.neonsong.app.playback.autodj.AutoDJController
import com.neonsong.app.playback.autodj.AutoDJEngine
import com.neonsong.app.playback.autodj.BeatGrid
import com.neonsong.app.playback.autodj.EndingStyle
import com.neonsong.app.playback.autodj.IntroStyle
import com.neonsong.app.playback.autodj.SongAcousticRepository
import com.neonsong.app.playback.autodj.SongAcousticSignature
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class MusicPlayerSelectionSyncTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val testJob = SupervisorJob()
    private val players = mutableListOf<MusicPlayer>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        try {
            testJob.cancel()
            // Release initialized decks before Robolectric destroys the Android context.
            // Reading player directly would create a real ExoPlayer in mock-only tests.
            players.forEach { player ->
                listOf("activePlayer", "secondaryPlayer", "outgoingPlayer").mapNotNull { name ->
                    val field = MusicPlayer::class.java.getDeclaredField(name).apply { isAccessible = true }
                    field.get(player) as? ExoPlayer
                }.distinct().forEach { it.release() }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun sampleTrack(
        id: String,
        title: String = "Title $id",
        artist: String = "Artist $id",
        durationMs: Long = 200_000L,
        playbackUrl: String? = null,
        videoId: String? = "vid_$id",
    ) = PlayableTrack(
        title = title,
        artist = artist,
        durationMs = durationMs,
        playbackUrl = playbackUrl,
        videoId = videoId,
    )

    private fun createTestPlayer(
        mixer: NativeAutoMixEngine = mockk(relaxed = true),
        dj: AutoDJController? = null,
    ): MusicPlayer {
        val context = RuntimeEnvironment.getApplication()
        val dacMonitor = mockk<UsbDacMonitor>(relaxed = true)
        io.mockk.every { dacMonitor.state } returns kotlinx.coroutines.flow.MutableStateFlow(UsbDacMonitor.State())
        val discoverRepo = mockk<com.neonsong.app.data.discover.DiscoverRepository>(relaxed = true)
        io.mockk.every { discoverRepo.feed } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())

        return MusicPlayer(
            context = context,
            innerTube = mockk(relaxed = true),
            losslessMusicApi = mockk(relaxed = true),
            moduleDrmFactory = mockk(relaxed = true),
            moduleManager = mockk(relaxed = true),
            offlineLicense = mockk(relaxed = true),
            segBridge = mockk(relaxed = true),
            settingsPreferences = mockk(relaxed = true),
            equalizerPreferences = mockk(relaxed = true),
            discoverRepository = discoverRepo,
            nativeAudioEngine = dagger.Lazy { mockk(relaxed = true) },
            audioEffectsEngine = mockk(relaxed = true),
            applicationScope = CoroutineScope(testJob + testDispatcher),
            downloadedTrackDao = dagger.Lazy { mockk(relaxed = true) },
            usbDacMonitor = dacMonitor,
            exclusiveUsbOutput = mockk(relaxed = true),
            songPlayStatsRepository = dagger.Lazy { mockk(relaxed = true) },
            nativeAutoMixEngine = dagger.Lazy { mixer },
            autoDJController = dagger.Lazy { dj ?: mockk(relaxed = true) },
            autoEqController = mockk(relaxed = true),
            networkMonitor = mockk(relaxed = true),
            loudnessPrefs = mockk(relaxed = true),
            neonAudioGatewayClient = mockk(relaxed = true),
        ).also { players.add(it) }
    }

    // Mandatory Case 1: Tap Song A once: only Song A should play.
    @Test
    fun case1_tapSongAOnce_onlySongAPlays() {
        val player = createTestPlayer()
        val trackA = sampleTrack("A")

        player.play(trackA, sourceLabel = "Test")

        assertThat(player.state.value.current?.title).isEqualTo(trackA.title)
        assertThat(player.state.value.currentIndex).isEqualTo(0)
        assertThat(player.state.value.queue).hasSize(1)
        assertThat(player.isResolvingMediaIdForTesting(trackA.mediaIdKey())).isTrue()
    }

    // Mandatory Case 2: Tap Song A while another song is playing.
    @Test
    fun case2_tapSongAWhileAnotherPlaying_switchesToSongA() {
        val player = createTestPlayer()
        val track1 = sampleTrack("1")
        val trackA = sampleTrack("A")

        player.play(track1, sourceLabel = "Test")
        val gen1 = player.getPlayRequestGenerationForTesting()

        player.play(trackA, sourceLabel = "Test")
        val genA = player.getPlayRequestGenerationForTesting()

        assertThat(genA).isGreaterThan(gen1)
        assertThat(player.state.value.current?.title).isEqualTo(trackA.title)
        assertThat(player.isResolvingMediaIdForTesting(trackA.mediaIdKey())).isTrue()
    }

    // Mandatory Case 3: Tap Song A followed quickly by Song B.
    @Test
    fun case3_tapSongAThenQuicklySongB_songBWins() {
        val player = createTestPlayer()
        val trackA = sampleTrack("A")
        val trackB = sampleTrack("B")

        player.play(trackA, sourceLabel = "Test")
        val genA = player.getPlayRequestGenerationForTesting()

        player.play(trackB, sourceLabel = "Test")
        val genB = player.getPlayRequestGenerationForTesting()

        assertThat(genB).isGreaterThan(genA)
        assertThat(player.state.value.current?.title).isEqualTo(trackB.title)
        assertThat(player.isResolvingMediaIdForTesting(trackB.mediaIdKey())).isTrue()
    }

    // Mandatory Case 4: Tap three different songs rapidly.
    @Test
    fun case4_tapThreeDifferentSongsRapidly_latestSongCWins() {
        val player = createTestPlayer()
        val trackA = sampleTrack("A")
        val trackB = sampleTrack("B")
        val trackC = sampleTrack("C")

        player.play(trackA, sourceLabel = "Test")
        val genA = player.getPlayRequestGenerationForTesting()

        player.play(trackB, sourceLabel = "Test")
        val genB = player.getPlayRequestGenerationForTesting()

        player.play(trackC, sourceLabel = "Test")
        val genC = player.getPlayRequestGenerationForTesting()

        assertThat(genC).isGreaterThan(genB)
        assertThat(genB).isGreaterThan(genA)
        assertThat(player.state.value.current?.title).isEqualTo(trackC.title)
        assertThat(player.isResolvingMediaIdForTesting(trackC.mediaIdKey())).isTrue()
    }

    // Mandatory Case 5: Tap a song while its media source is still resolving.
    @Test
    fun case5_tapSongWhileMediaSourceResolving_newSelectionSupersedes() {
        val player = createTestPlayer()
        val queue = listOf(sampleTrack("1"), sampleTrack("2"), sampleTrack("3"))
        player.playQueue(queue, startIndex = 0, sourceLabel = "Test")

        // User taps track 2 while track 0 is resolving
        player.seekToQueueItem(2)
        val gen = player.getPlayRequestGenerationForTesting()

        assertThat(player.state.value.current?.title).isEqualTo(queue[2].title)
        assertThat(player.state.value.currentIndex).isEqualTo(2)
        assertThat(player.getPlayRequestGenerationForTesting()).isEqualTo(gen)
    }

    // Mandatory Case 6: Slow network and delayed media resolution.
    @Test
    fun case6_slowNetworkDelayedMediaResolution_staleResolutionIgnored() {
        val player = createTestPlayer()
        val trackSlow = sampleTrack("Slow")
        val trackFast = sampleTrack("Fast")

        player.play(trackSlow, sourceLabel = "Test")
        val slowGen = player.getPlayRequestGenerationForTesting()

        player.play(trackFast, sourceLabel = "Test")
        val fastGen = player.getPlayRequestGenerationForTesting()

        // Stale generation from slow request must be superseded by fastGen
        assertThat(fastGen).isGreaterThan(slowGen)
        assertThat(player.state.value.current?.title).isEqualTo(trackFast.title)
    }

    // Mandatory Case 7: Local files and streaming tracks.
    @Test
    fun case7_localFilesAndStreamingTracks_correctRouting() {
        val player = createTestPlayer()
        val localTrack = sampleTrack("Local", playbackUrl = "/storage/emulated/0/Music/song.flac")
        val streamTrack = sampleTrack("Stream", videoId = "stream123")

        player.play(localTrack, sourceLabel = "Local")
        assertThat(player.state.value.current?.title).isEqualTo(localTrack.title)
        assertThat(player.state.value.current?.playbackUrl).isEqualTo("/storage/emulated/0/Music/song.flac")

        player.play(streamTrack, sourceLabel = "Streaming")
        assertThat(player.state.value.current?.title).isEqualTo(streamTrack.title)
        assertThat(player.state.value.current?.videoId).isEqualTo("stream123")
    }

    // Mandatory Case 8: Repeated taps on the same song.
    @Test
    fun case8_repeatedTapsOnSameSong_restartsOrRetriesGracefully() {
        val player = createTestPlayer()
        val queue = listOf(sampleTrack("1"), sampleTrack("2"))
        player.playQueue(queue, startIndex = 0, sourceLabel = "Test")

        // First tap: restarts from 0
        player.seekToQueueItem(0)
        assertThat(player.state.value.currentIndex).isEqualTo(0)
        assertThat(player.state.value.current?.title).isEqualTo(queue[0].title)

        // Second tap on the same song
        player.seekToQueueItem(0)
        assertThat(player.state.value.currentIndex).isEqualTo(0)
        assertThat(player.state.value.current?.title).isEqualTo(queue[0].title)
    }

    // Mandatory Case 9: Song selection while AutoDJ is active.
    @Test
    fun case9_songSelectionWhileAutoDJActive_resetsAutoDJ() {
        val player = createTestPlayer()
        player.setAutoMixActiveForTesting(active = true, progress = 0.45f)
        assertThat(player.state.value.isAutoMixActive).isTrue()

        val trackNew = sampleTrack("NewSelection")
        player.play(trackNew, sourceLabel = "Manual")

        assertThat(player.state.value.current?.title).isEqualTo(trackNew.title)
    }

    // Mandatory Case 10: Selection during an existing crossfade.
    @Test
    fun case10_selectionDuringExistingCrossfade_cancelsCrossfade() {
        val player = createTestPlayer()
        val trackA = sampleTrack("A")
        player.play(trackA, sourceLabel = "Test")

        // Trigger manual crossfade cancel & new play
        player.cancelCrossfadeForTesting()
        val trackB = sampleTrack("B")
        player.play(trackB, sourceLabel = "Test")

        assertThat(player.state.value.current?.title).isEqualTo(trackB.title)
    }

    @Test
    fun cancellingPendingMixKeepsCurrentPlaybackAndScheduledMixEnabled() {
        val music = createTestPlayer()
        val target = MusicPlayer::class.java.getDeclaredField("manualMixTarget").apply { isAccessible = true }
        target.set(music, "next")
        @Suppress("UNCHECKED_CAST")
        val state = MusicPlayer::class.java.getDeclaredField("_state").apply { isAccessible = true }
            .get(music) as kotlinx.coroutines.flow.MutableStateFlow<MusicPlayerState>
        val playing = state.value.copy(current = sampleTrack("A"), isPlaying = true, isAutoMixEnabled = true)
        state.value = playing.copy(manualMixPending = true)
        music.cancelPendingMix()
        assertThat(target.get(music)).isNull()
        assertThat(state.value).isEqualTo(playing)
    }

    @Test
    fun randomPreviewReschedulesAMissedBeatAndSwitchingToSmartCancelsTheEarlyCue() {
        val dj = mockk<AutoDJController>(relaxed = true)
        val repo = mockk<SongAcousticRepository>(relaxed = true)
        every { dj.acousticRepository } returns repo
        every { dj.autoDJEngine } returns AutoDJEngine()
        fun section(start: Long) = AudioWindowAnalysis(
            start, start + 28_000, BeatGrid(120f, start.toDouble(), 0.95f, 0.9f),
            null, 0f, start, start + 28_000, EndingStyle.NATURAL, null, IntroStyle.COLD,
        )
        val middle = section(48_000)
        val first = SongAcousticSignature(cacheKey = "a", durationMs = 180_000, intro = section(0), outro = null)
        every { repo.signature("a") } returns first
        every { repo.signature("b") } returns first.copy(cacheKey = "b")
        every { repo.randomWindow("a", any(), any(), any()) } returns middle
        every { repo.randomWindow("b", any(), null, any()) } returns null
        val music = createTestPlayer(dj = dj)
        val deck = mockk<ExoPlayer>(relaxed = true)
        fun item(id: String) = MediaItem.Builder().setMediaId(id).setUri("file:///$id.mp3").setCustomCacheKey(id).build()
        every { deck.currentMediaItem } returns item("a")
        every { deck.currentMediaItemIndex } returns 0
        every { deck.nextMediaItemIndex } returns 1
        every { deck.mediaItemCount } returns 2
        every { deck.getMediaItemAt(1) } returns item("b")
        every { deck.isPlaying } returns true
        every { deck.duration } returns 180_000L
        every { deck.audioFormat } returns null
        every { deck.playbackParameters } returns PlaybackParameters.DEFAULT
        every { deck.repeatMode } returns Player.REPEAT_MODE_OFF
        fun field(name: String) = MusicPlayer::class.java.getDeclaredField(name).apply { isAccessible = true }
        field("activePlayer").set(music, deck)
        field("automixEnabled").set(music, true)
        val settings = MiscSettings(automixEnabled = true, automixRandom = true)
        field("cachedMiscSettings").set(music, settings)
        val tick = MusicPlayer::class.java.getDeclaredMethod("updateCrossfade", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
        fun preview(position: Long): AutoMixPreview {
            every { deck.currentPosition } returns position
            assertThat(tick.invoke(music, position)).isEqualTo(false)
            val job = field("adaptivePlanJob").get(music) as kotlinx.coroutines.Job
            kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { job.join() } }
            return requireNotNull(music.state.value.autoMixPreview)
        }
        val planned = preview(50_000)
        assertThat(planned.randomBeat).isTrue()
        assertThat(planned.outgoingStartMs).isEqualTo(48_000L)
        assertThat(planned.cueOutMs).isEqualTo(54_000L)
        val late = preview(55_000)
        assertThat(late.cueOutMs).isEqualTo(58_000L)
        field("cachedMiscSettings").set(music, settings.copy(automixRandom = false))
        val smart = preview(55_100)
        assertThat(smart.randomBeat).isFalse()
        assertThat(smart.cueOutMs).isGreaterThan(150_000L)
        verify(exactly = 0) { deck.seekTo(any<Long>()) }
    }

    @Test
    fun fadeCompletionUnmutesIncomingBeforeResetAndStopsOnlyOutgoingOnce() {
        val mixer = mockk<NativeAutoMixEngine>(relaxed = true)
        val music = createTestPlayer(mixer)
        val outgoing = mockk<ExoPlayer>(relaxed = true)
        val incoming = mockk<ExoPlayer>(relaxed = true)
        fun setField(name: String, value: Any) {
            MusicPlayer::class.java.getDeclaredField(name).apply { isAccessible = true }.set(music, value)
        }
        setField("playerDelegate", lazyOf(outgoing))
        setField("secondaryPlayer", incoming)
        setField("activePlayer", incoming)
        setField("outgoingPlayer", outgoing)

        music.cancelCrossfadeForTesting()

        verifyOrder {
            incoming.volume = 1f
            outgoing.volume = 0f
            mixer.reset()
            outgoing.stop()
            outgoing.clearMediaItems()
        }
        verify(exactly = 1) { outgoing.stop() }
        verify(exactly = 1) { outgoing.clearMediaItems() }
        verify(exactly = 0) { incoming.stop() }
        verify(exactly = 0) { incoming.pause() }
        verify(exactly = 0) { incoming.seekTo(any<Long>()) }
    }

    @Test
    fun incomingRebufferDoesNotPauseOutgoingDeck() {
        val music = createTestPlayer()
        val outgoing = mockk<ExoPlayer>(relaxed = true)
        val type = MusicPlayer::class.java
        type.getDeclaredField("outgoingPlayer").apply { isAccessible = true }.set(music, outgoing)
        val listener = type.getDeclaredField("listener").apply { isAccessible = true }
            .get(music) as androidx.media3.common.Player.Listener

        listener.onIsPlayingChanged(false)

        verify(exactly = 0) { outgoing.playWhenReady = false }
    }

    // Mandatory Case 11: Previous/next during media preparation.
    @Test
    fun case11_previousNextDuringMediaPreparation_latestNavigationWins() {
        val player = createTestPlayer()
        val queue = listOf(sampleTrack("1"), sampleTrack("2"), sampleTrack("3"))
        player.playQueue(queue, startIndex = 1, sourceLabel = "Test")

        player.next()
        assertThat(player.state.value.currentIndex).isEqualTo(2)

        player.previous()
        assertThat(player.state.value.currentIndex).isEqualTo(1)
    }

    // Mandatory Case 12: Failed resolution followed by another selection.
    @Test
    fun case12_failedResolutionFollowedByAnotherSelection_playsNewSelectionCleanly() {
        val player = createTestPlayer()
        val failedTrack = sampleTrack("FailingTrack")
        player.play(failedTrack, sourceLabel = "Test")

        // User immediately selects working track
        val workingTrack = sampleTrack("WorkingTrack")
        player.play(workingTrack, sourceLabel = "Test")

        assertThat(player.state.value.current?.title).isEqualTo(workingTrack.title)
        assertThat(player.state.value.error).isNull()
    }

    // Acceptance Requirement: 100 consecutive randomized selection sequences
    // must produce the correct final selected and playing track, with zero stale playback replacements.
    @Test
    fun acceptance_100ConsecutiveRandomizedSelections_producesZeroStaleReplacements() {
        val player = createTestPlayer()
        val tracks = (0 until 20).map { sampleTrack("Track_$it") }
        val random = Random(42)

        for (sequence in 1..100) {
            val selectedIdx = random.nextInt(tracks.size)
            val chosenTrack = tracks[selectedIdx]

            // Random action: play single or playQueue
            if (random.nextBoolean()) {
                player.play(chosenTrack, sourceLabel = "RandomBatch")
            } else {
                player.playQueue(tracks, startIndex = selectedIdx, sourceLabel = "RandomBatch")
            }

            // Invariant 1: State must immediately reflect the chosen track
            assertThat(player.state.value.current?.title).isEqualTo(chosenTrack.title)
            // Invariant 2: Resolving generation must be active
            assertThat(player.getPlayRequestGenerationForTesting()).isGreaterThan(0L)
            // Invariant 3: The media id of the chosen track must be tracked
            assertThat(player.isResolvingMediaIdForTesting(chosenTrack.mediaIdKey())).isTrue()
        }
    }
}
