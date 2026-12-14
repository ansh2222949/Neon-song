package com.neonsong.app.playback.autodj

import com.neonsong.app.playback.AutoMixCurveType
import com.neonsong.app.playback.PlayableTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDJAdaptivePlannerTest {

    private val engine = AutoDJEngine()

    private fun track(
        id: String,
        title: String,
        artist: String = "Artist",
        album: String? = null,
        durationMs: Long = 200_000L,
        trackNumber: Int? = null,
    ) = PlayableTrack(
        videoId = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        trackNumber = trackNumber,
    )

    private fun window(
        startMs: Long,
        endMs: Long,
        bpm: Float? = null,
        downbeatMs: Double = startMs.toDouble(),
        gridConfidence: Float = 0.85f,
        barConfidence: Float = 0.65f,
        camelotCode: String? = null,
        keyConfidence: Float = 0.8f,
        audibleStartMs: Long? = null,
        audibleEndMs: Long? = null,
        ending: EndingStyle = EndingStyle.NATURAL,
        fadeStartMs: Long? = null,
        intro: IntroStyle = IntroStyle.COLD,
        phrases: List<PhraseMark> = emptyList(),
    ) = AudioWindowAnalysis(
        startMs = startMs,
        endMs = endMs,
        grid = bpm?.let { BeatGrid(it, downbeatMs, gridConfidence, barConfidence) },
        camelotCode = camelotCode,
        keyConfidence = keyConfidence,
        audibleStartMs = audibleStartMs,
        audibleEndMs = audibleEndMs,
        ending = ending,
        fadeStartMs = fadeStartMs,
        intro = intro,
        phrases = phrases,
    )

    @Test
    fun randomMixTakesTheFirstReachableBarAndVariesTheMeasuredEntry() {
        val playing = window(64_000, 92_000, 120f, downbeatMs = 64_250.0)
        val intro = window(0, 36_000, 120f, downbeatMs = 500.0, audibleStartMs = 2_000)
        val middle = window(80_000, 108_000, 120f, downbeatMs = 80_500.0)
        val a = SongAcousticSignature(cacheKey = "a", durationMs = 200_000, intro = null, outro = null)
        val b = a.copy(cacheKey = "b", intro = intro)
        val search = RandomBeatSearch(70_000, playing, middle)
        val entries = (0..20).map {
            val plan = requireNotNull(search.plan(a, b, kotlin.random.Random(it)))
            assertTrue(plan.beatLocked)
            assertEquals(74_250L, plan.cueOutMs)
            assertEquals(4_000L, plan.overlapMs)
            assertEquals(500L, plan.cueInMs % 2_000L)
            assertTrue(plan.cueInMs in 2_000L..32_000L || plan.cueInMs in 80_000L..104_000L)
            plan.cueInMs
        }
        assertTrue(entries.toSet().size > 1)
        assertTrue(entries.any { it >= 80_000L })
        assertFalse(RandomBeatSearch.isCurrentCue(74_250, 74_500))
        assertFalse(RandomBeatSearch.isCurrentCue(74_250, 20_000))
        assertTrue(RandomBeatSearch.isCurrentCue(74_250, 74_285))
        assertEquals(78_250L, search.copy(positionMs = 74_500).plan(a, b)?.cueOutMs)
    }

    @Test
    fun randomMixSkipsBreaksAndCorrectsLocalAttackPhase() {
        val a = SongAcousticSignature(cacheKey = "a", durationMs = 200_000, intro = null, outro = null)
        val live = window(0, 28_000, 120f).copy(attackOffsetsMs = List(56) { if (it < 12) 127 else 18 })
        val quiet = window(0, 36_000, 120f).copy(attackOffsetsMs = List(72) { 127 })
        val ending = window(164_000, 200_000, 120f).copy(attackOffsetsMs = List(72) { 9 })
        val b = a.copy(cacheKey = "b", intro = quiet, outro = ending)
        val decision = requireNotNull(RandomBeatSearch(0, live).plan(a, b))
        assertEquals(6_018L, decision.cueOutMs)
        assertEquals(9L, decision.cueInMs % 2_000L)
        assertTrue(decision.cueInMs in 164_000L..182_000L)
        assertTrue(RandomBeatSearch(0, live).plan(a, b.copy(outro = null)) == null)
    }

    @Test
    fun randomReadyDeckCanStartSoonerButNeverReuseALateCue() {
        val live = window(0, 28_000, 120f)
        val a = SongAcousticSignature(cacheKey = "a", durationMs = 180_000, intro = live, outro = null)
        val b = a.copy(cacheKey = "b")
        assertEquals(2_000L, RandomBeatSearch(0, live, standbyReady = true).plan(a, b)!!.cueOutMs)
        assertEquals(4_000L, RandomBeatSearch(0, live).plan(a, b)!!.cueOutMs)
        assertFalse(RandomBeatSearch.isCurrentCue(4_000L, 4_060L))
    }

    @Test
    fun randomMixRejectsWeakGridsUnmeasuredAudioAndVocals() {
        val a = SongAcousticSignature(cacheKey = "a", durationMs = 200_000, intro = null, outro = null)
        val b = a.copy(cacheKey = "b", intro = window(0, 36_000, 120f))
        val search = RandomBeatSearch(50_000, window(48_000, 76_000, 121f))
        assertTrue(search.plan(a, b) != null)
        assertTrue(search.plan(a, b.copy(intro = window(0, 36_000, 95f))) == null)
        assertTrue(search.plan(a, b.copy(intro = window(0, 36_000, 120f, gridConfidence = 0.3f))) == null)
        assertTrue(search.copy(positionMs = 74_000).plan(a, b) == null)
        assertTrue(search.plan(a.copy(vocals = listOf(VocalSpan(45_000, 76_000))), b) == null)
        assertTrue(search.plan(a, b.copy(vocals = listOf(VocalSpan(0, 36_000)))) == null)
    }

    @Test
    fun randomMixIsOptInAndHonoursFormatTimerSpeedAndAlbumBypass() {
        val a = track("a", "A", album = "Record", trackNumber = 1)
        val b = track("b", "B")
        val sig = SongAcousticSignature(cacheKey = "a", durationMs = 200_000,
            intro = window(0, 36_000, 120f), outro = null)
        val search = RandomBeatSearch(70_000, window(64_000, 92_000, 120f))
        fun plan(random: RandomBeatSearch? = search, speed: Float = 1f, timer: Long? = null,
                 format: MixFormat = MixFormat.OTHER, next: PlayableTrack = b) =
            engine.planAdaptiveTransition(a, next, 200_000, 200_000, sig, sig.copy(cacheKey = "b"),
                userSpeed = speed, manualOverlapMs = timer, incomingFormat = format, randomSearch = random)
        assertEquals(AdaptiveTransitionStyle.RANDOM_BEATMIX, plan().style)
        assertTrue(plan(null).cueOutMs > 150_000)
        assertFalse(plan(speed = 1.2f).beatLocked)
        assertFalse(plan(format = MixFormat.ATMOS).beatLocked)
        assertEquals(195_000L, plan(timer = 5_000).cueOutMs)
        assertTrue(plan(next = b.copy(album = "Record", trackNumber = 2)).shouldBypass)
    }

    @Test
    fun manualDurationSetsTheFadeAndCueWithoutAcousticData() {
        for (seconds in listOf(1, 5, 12)) {
            for (speed in listOf(0.5f, 1f, 2f)) {
                val ms = seconds * 1000L
                val plan = engine.planAdaptiveTransition(
                    track("a", "First"), track("b", "Second"), 200_000L, 180_000L,
                    manualOverlapMs = ms, userSpeed = speed,
                )
                assertEquals(ms, plan.overlapMs)
                assertEquals(200_000L - (ms * speed).toLong(), plan.cueOutMs)
                assertFalse(plan.beatLocked)
            }
        }
    }

    @Test
    fun manualTimerRespectsFormatCapsAndGaplessAlbums() {
        val a = track("a", "First")
        val b = track("b", "Second")
        val plan = engine.planAdaptiveTransition(a, b, 120_000L, 130_000L,
            incomingFormat = MixFormat.ATMOS, manualOverlapMs = 12_000L)
        assertEquals(4_000L, plan.overlapMs)
        assertEquals(116_000L, plan.cueOutMs)
        assertTrue(engine.planAdaptiveTransition(a.copy(album = "Record", trackNumber = 1),
            b.copy(album = "Record", trackNumber = 2), 120_000L, 130_000L,
            manualOverlapMs = 12_000L).shouldBypass)
    }

    @Test
    fun manualTimerKeepsBothCuesOnDownbeatsEvenWhenDurationIsNotWholeBars() {
        val outro = window(140_000, 200_000, bpm = 120f, downbeatMs = 140_000.0)
        val intro = window(0, 50_000, bpm = 125f, downbeatMs = 500.0)
        val plan = engine.planAdaptiveTransition(track("a", "First"), track("b", "Second"), 200_000, 200_000,
            outgoingSignature = SongAcousticSignature(cacheKey = "a", durationMs = 200_000, intro = null, outro = outro),
            incomingSignature = SongAcousticSignature(cacheKey = "b", durationMs = 200_000, intro = intro, outro = null),
            manualOverlapMs = 3_000L)
        assertTrue(plan.beatLocked)
        assertEquals(3_000L, plan.overlapMs)
        assertEquals(0L, (plan.cueOutMs - 140_000L) % 2_000L)
        assertEquals(0L, (plan.cueInMs - 500L) % 1_920L)
    }

    @Test
    fun `high resolution and spatial fades fit the audible ending in either deck order`() {
        val from = track("a", "Outro")
        val to = track("b", "Intro")
        for ((format, limit) in listOf(MixFormat.HI_RES to 5_000L, MixFormat.ATMOS to 4_000L)) {
            for ((a, b) in listOf(format to MixFormat.OPUS, MixFormat.LOSSLESS to format)) {
                val decision = engine.planAdaptiveTransition(
                    from, to, 200_000L, 180_000L, outgoingFormat = a, incomingFormat = b,
                )
                assertEquals(limit, decision.overlapMs)
                assertEquals(200_000L, decision.cueOutMs + decision.overlapMs)
                assertFalse(decision.beatLocked)
                assertFalse(decision.echoEnabled)
                assertEquals(AutoMixCurveType.SMOOTH_S_CURVE, decision.curveType)
            }
        }
    }

    @Test
    fun `format detection uses decoded layout and stream metadata`() {
        assertEquals(MixFormat.ATMOS, MixFormat.detect(null, "audio/eac3-joc", 48.0, null, false, 6))
        assertEquals(MixFormat.MULTICHANNEL, MixFormat.detect("FLAC", "audio/flac", 96.0, 24, true, 6))
        assertEquals(MixFormat.HI_RES, MixFormat.detect("FLAC", "audio/flac", 96.0, 24, true, 2))
        assertEquals(MixFormat.LOSSLESS, MixFormat.detect("FLAC", "audio/flac", 44.1, 16, true, 2))
        assertEquals(MixFormat.OPUS, MixFormat.detect(null, "audio/opus", 48.0, null, false, 2))
        assertEquals(MixFormat.OTHER, MixFormat.detect(null, null, null, null, false, null))
    }

    @Test
    fun `bypasses crossfade for consecutive album tracks`() {
        val current = track("t1", "Intro", album = "After Hours", trackNumber = 1)
        val next = track("t2", "Hardest To Love", album = "After Hours", trackNumber = 2)

        val decision = engine.planAdaptiveTransition(
            current = current,
            incoming = next,
            outgoingDurationMs = 200_000L,
            incomingDurationMs = 210_000L,
        )

        assertTrue(decision.shouldBypass)
        assertEquals(AdaptiveTransitionStyle.BYPASS_ALBUM, decision.style)
    }

    @Test
    fun `preserves cold ending with fast cut and echo disabled`() {
        val current = track("a", "Rock Finale", artist = "Band A")
        val next = track("b", "Fresh Opener", artist = "Band B")
        val outSig = SongAcousticSignature(
            cacheKey = "a",
            durationMs = 200_000L,
            intro = null,
            outro = window(
                startMs = 164_000L,
                endMs = 200_000L,
                audibleEndMs = 197_000L,
                ending = EndingStyle.COLD,
            ),
        )
        val inSig = SongAcousticSignature(
            cacheKey = "b",
            durationMs = 200_000L,
            intro = window(
                startMs = 0L,
                endMs = 36_000L,
                audibleStartMs = 450L,
                intro = IntroStyle.COLD,
            ),
            outro = null,
        )

        val decision = engine.planAdaptiveTransition(
            current = current,
            incoming = next,
            outgoingDurationMs = 200_000L,
            incomingDurationMs = 200_000L,
            outgoingSignature = outSig,
            incomingSignature = inSig,
            adaptiveMode = true,
        )

        assertFalse(decision.shouldBypass)
        assertEquals(AdaptiveTransitionStyle.COLD_ENDING_PRESERVE, decision.style)
        assertEquals(AutoMixCurveType.FAST_DROP, decision.curveType)
        assertFalse(decision.echoEnabled)
        assertEquals(650L, decision.overlapMs)
        assertEquals(197_000L - 650L, decision.cueOutMs)
        assertEquals(450L, decision.cueInMs)
    }

    @Test
    fun `aligns gradual fade out with smooth s curve and echo off`() {
        val current = track("a", "Ballad", artist = "Artist A")
        val next = track("b", "Next Track", artist = "Artist B")
        val outSig = SongAcousticSignature(
            cacheKey = "a",
            durationMs = 200_000L,
            intro = null,
            outro = window(
                startMs = 164_000L,
                endMs = 200_000L,
                audibleEndMs = 199_000L,
                ending = EndingStyle.FADE_OUT,
                fadeStartMs = 191_000L,
            ),
        )

        val decision = engine.planAdaptiveTransition(
            current = current,
            incoming = next,
            outgoingDurationMs = 200_000L,
            incomingDurationMs = 200_000L,
            outgoingSignature = outSig,
            incomingSignature = null,
            adaptiveMode = true,
        )

        assertEquals(AdaptiveTransitionStyle.FADE_OUT_ALIGNED, decision.style)
        assertEquals(AutoMixCurveType.SMOOTH_S_CURVE, decision.curveType)
        assertFalse(decision.echoEnabled)
        assertEquals(8_000L, decision.overlapMs)
        assertEquals(191_000L, decision.cueOutMs)
    }

    @Test
    fun `selects beatlocked club bass swap for strong groove adjacent key pair`() {
        val current = track("a", "Club A", artist = "DJ A")
        val next = track("b", "Club B", artist = "DJ B")
        val outSig = SongAcousticSignature(
            cacheKey = "a",
            durationMs = 200_000L,
            intro = null,
            outro = window(
                startMs = 164_000L,
                endMs = 200_000L,
                bpm = 125f,
                downbeatMs = 164_000.0,
                camelotCode = "8A",
                audibleEndMs = 200_000L,
            ),
        )
        val inSig = SongAcousticSignature(
            cacheKey = "b",
            durationMs = 200_000L,
            intro = window(
                startMs = 0L,
                endMs = 36_000L,
                bpm = 128f,
                downbeatMs = 1_500.0,
                camelotCode = "9A",
                audibleStartMs = 1_200L,
            ),
            outro = null,
        )

        val decision = engine.planAdaptiveTransition(
            current = current,
            incoming = next,
            outgoingDurationMs = 200_000L,
            incomingDurationMs = 200_000L,
            outgoingSignature = outSig,
            incomingSignature = inSig,
            adaptiveMode = true,
        )

        assertTrue(decision.beatLocked)
        assertEquals(AdaptiveTransitionStyle.HARMONIC_BEATMIX, decision.style)
        assertEquals(AutoMixCurveType.BASS_SWAP_CLUB, decision.curveType)
        assertTrue(decision.echoEnabled)
        assertTrue(decision.cueInMs >= 1_500L)
        assertEquals("8A \u2192 9A", decision.keyPair)
    }

    @Test
    fun `delays cueOut to finish active vocal phrase and caps clash`() {
        val current = track("a", "Vocal Song", artist = "Singer A")
        val next = track("b", "Next Song", artist = "Singer B")
        val outSig = SongAcousticSignature(
            cacheKey = "a",
            durationMs = 200_000L,
            intro = null,
            outro = window(
                startMs = 164_000L,
                endMs = 200_000L,
                audibleEndMs = 200_000L,
                ending = EndingStyle.NATURAL,
            ),
            vocals = listOf(VocalSpan(190_000L, 195_500L)),
        )
        val inSig = SongAcousticSignature(
            cacheKey = "b",
            durationMs = 200_000L,
            intro = window(
                startMs = 0L,
                endMs = 36_000L,
                audibleStartMs = 0L,
            ),
            outro = null,
            vocals = listOf(VocalSpan(500L, 15_000L)),
        )

        val decision = engine.planAdaptiveTransition(
            current = current,
            incoming = next,
            outgoingDurationMs = 200_000L,
            incomingDurationMs = 200_000L,
            outgoingSignature = outSig,
            incomingSignature = inSig,
            adaptiveMode = true,
        )

        assertFalse(decision.shouldBypass)
        assertTrue(
            "Expected cueOut >= 195_500ms to finish lyric line, got ${decision.cueOutMs}",
            decision.cueOutMs >= 195_500L,
        )
        assertTrue("Expected compact overlap <= 4500ms, got ${decision.overlapMs}", decision.overlapMs <= 4_500L)
    }

    @Test
    fun `optimizes queue using analyzed acoustic signatures`() {
        val seed = track("seed", "Midnight Drive", artist = "Neon")
        val dissonantFast = track("c1", "Aggressive", artist = "X")
        val compatibleClose = track("c2", "Dreamscape", artist = "Y")

        val signatures = mapOf(
            "seed" to SongAcousticSignature(
                cacheKey = "seed",
                durationMs = 200_000L,
                intro = window(0L, 36_000L, bpm = 124f, camelotCode = "8A"),
                outro = window(164_000L, 200_000L, bpm = 124f, camelotCode = "8A"),
            ),
            "c1" to SongAcousticSignature(
                cacheKey = "c1",
                durationMs = 200_000L,
                intro = window(0L, 36_000L, bpm = 172f, camelotCode = "3B"),
                outro = null,
            ),
            "c2" to SongAcousticSignature(
                cacheKey = "c2",
                durationMs = 200_000L,
                intro = window(0L, 36_000L, bpm = 126f, camelotCode = "9A"),
                outro = null,
            ),
        )

        val ordered = engine.optimizeQueueHarmonically(
            seed = seed,
            upcomingQueue = listOf(dissonantFast, compatibleClose),
            signatureProvider = { t -> signatures[t.videoId] },
        )

        assertEquals(listOf("c2", "c1"), ordered.map { it.videoId })
    }
}
