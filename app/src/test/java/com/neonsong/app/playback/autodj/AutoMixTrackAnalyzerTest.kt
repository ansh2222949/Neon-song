package com.neonsong.app.playback.autodj

import com.neonsong.app.playback.AutoMixCurveType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

class AutoMixTrackAnalyzerTest {

    private fun synthesizeBeatTrack(
        sampleRate: Int = 11025,
        durationSec: Double = 24.0,
        bpm: Double = 124.0,
        leadingSilenceSec: Double = 0.0,
        trailingSilenceSec: Double = 0.0,
        fadeOutStartSec: Double? = null,
        includePad: Boolean = false,
    ): FloatArray {
        val totalSamples = (sampleRate * durationSec).roundToInt()
        val pcm = FloatArray(totalSamples)
        val beatSec = 60.0 / bpm
        val activeStartSec = leadingSilenceSec
        val activeEndSec = durationSec - trailingSilenceSec

        if (includePad) {
            val startSample = (activeStartSec * sampleRate).roundToInt().coerceIn(0, totalSamples)
            val endSample = (activeEndSec * sampleRate).roundToInt().coerceIn(0, totalSamples)
            for (i in startSample until endSample) {
                val t = i.toDouble() / sampleRate
                pcm[i] = (0.35 * sin(2.0 * PI * 220.0 * t) + 0.15 * sin(2.0 * PI * 330.0 * t)).toFloat()
            }
        }

        var beatIdx = 0
        var beatTimeSec = activeStartSec
        while (beatTimeSec < activeEndSec - 0.15) {
            val isDownbeat = (beatIdx % 4 == 0)
            val startSample = (beatTimeSec * sampleRate).roundToInt()
            val hitLen = (0.14 * sampleRate).roundToInt()
            for (k in 0 until hitLen) {
                val idx = startSample + k
                if (idx !in pcm.indices) break
                val t = k.toDouble() / sampleRate
                val env = exp(-t * if (isDownbeat) 18.0 else 28.0)
                val freq = if (isDownbeat) 72.0 else 650.0
                val amp = if (isDownbeat) 0.85 else 0.45
                pcm[idx] += (amp * env * sin(2.0 * PI * freq * t)).toFloat()
            }
            beatIdx++
            beatTimeSec = activeStartSec + beatIdx * beatSec
        }

        if (fadeOutStartSec != null) {
            val fadeStartSample = (fadeOutStartSec * sampleRate).roundToInt().coerceIn(0, totalSamples)
            val fadeEndSample = (activeEndSec * sampleRate).roundToInt().coerceIn(fadeStartSample + 1, totalSamples)
            val span = (fadeEndSample - fadeStartSample).coerceAtLeast(1)
            for (i in fadeStartSample until fadeEndSample) {
                val p = (i - fadeStartSample).toFloat() / span.toFloat()
                pcm[i] *= (1f - p).coerceIn(0f, 1f)
            }
            for (i in fadeEndSample until totalSamples) {
                pcm[i] = 0f
            }
        }
        return pcm
    }

    @Test
    fun `detects 124 BPM beat grid with high confidence`() {
        val pcm = synthesizeBeatTrack(bpm = 124.0, durationSec = 24.0)
        val analysis = AutoMixTrackAnalyzer.analyze(pcm, sampleRate = 11025, startMs = 0.0)

        val grid = analysis.grid
        assertNotNull("Expected beat grid for crisp 124 BPM loop", grid)
        assertTrue(
            "Expected BPM near 124 (got ${grid!!.bpm})",
            abs(grid.bpm - 124f) <= 2.5f,
        )
        assertTrue("Expected solid beat confidence (got ${grid.confidence})", grid.confidence >= 0.55f)
    }

    @Test
    fun randomMixAlignsTwoPcmWindowsWithDifferentMediaOffsets() {
        val a = AutoMixTrackAnalyzer.analyze(synthesizeBeatTrack(bpm = 124.0), 11025, 64_000.0, analyzeKey = false)
        val b = AutoMixTrackAnalyzer.analyze(synthesizeBeatTrack(bpm = 124.0, leadingSilenceSec = 0.7), 11025, 90_000.0, analyzeKey = false)
        assertNull(a.camelotCode)
        assertNull(b.camelotCode)
        val outgoing = SongAcousticSignature(cacheKey = "a", durationMs = 180_000L, intro = null, outro = null)
        val plan = RandomBeatSearch(66_000L, a, b)
            .plan(outgoing, outgoing.copy(cacheKey = "b"), kotlin.random.Random(42))
        assertNotNull("Expected an early PCM match for ${a.grid} and ${b.grid}", plan)
        requireNotNull(plan)
        assertTrue(plan.cueOutMs in 69_000L..71_000L)
        assertTrue(plan.cueInMs in 90_700L..111_000L)
        assertTrue(plan.cueOutMs + plan.overlapMs <= a.endMs)
        assertTrue(plan.cueInMs + plan.overlapMs * plan.tempoRatio <= b.endMs)
    }

    @Test
    fun silentWindowsNeverProduceAnEarlyBeat() {
        val silent = AutoMixTrackAnalyzer.analyze(FloatArray(11025 * 24), 11025, 64_000.0)
        assertNull(silent.grid)
    }

    @Test
    fun `detects leading silence and trims audibleStartMs`() {
        val pcm = synthesizeBeatTrack(bpm = 120.0, durationSec = 18.0, leadingSilenceSec = 2.4)
        val analysis = AutoMixTrackAnalyzer.analyze(pcm, sampleRate = 11025, startMs = 0.0)

        val startMs = analysis.audibleStartMs
        assertNotNull(startMs)
        assertTrue("Expected audibleStartMs >= 2100ms, got $startMs", startMs!! >= 2100L)
        assertTrue("Expected audibleStartMs <= 2700ms, got $startMs", startMs <= 2700L)
    }

    @Test
    fun `distinguishes cold ending from gradual fade out`() {
        val coldPcm = synthesizeBeatTrack(
            bpm = 122.0,
            durationSec = 22.0,
            trailingSilenceSec = 3.0,
            fadeOutStartSec = null,
            includePad = true,
        )
        val coldAnalysis = AutoMixTrackAnalyzer.analyze(coldPcm, sampleRate = 11025, startMs = 150_000.0)
        assertEquals(EndingStyle.COLD, coldAnalysis.ending)
        assertNull(coldAnalysis.fadeStartMs)
        assertNotNull(coldAnalysis.audibleEndMs)
        assertTrue(coldAnalysis.audibleEndMs!! < 170_500L)

        val fadePcm = synthesizeBeatTrack(
            bpm = 122.0,
            durationSec = 24.0,
            trailingSilenceSec = 1.5,
            fadeOutStartSec = 14.0,
            includePad = true,
        )
        val fadeAnalysis = AutoMixTrackAnalyzer.analyze(fadePcm, sampleRate = 11025, startMs = 150_000.0)
        assertEquals(EndingStyle.FADE_OUT, fadeAnalysis.ending)
        assertNotNull(fadeAnalysis.fadeStartMs)
    }

    @Test
    fun `vocal mix check flags active overlap and mid-line cut`() {
        val outgoing = SongAcousticSignature(
            cacheKey = "out",
            durationMs = 200_000L,
            intro = null,
            outro = null,
            vocals = listOf(VocalSpan(188_000L, 196_000L)),
        )
        val incomingClashing = SongAcousticSignature(
            cacheKey = "in_clash",
            durationMs = 200_000L,
            intro = null,
            outro = null,
            vocals = listOf(VocalSpan(1_000L, 9_000L)),
        )
        val incomingInstrumental = SongAcousticSignature(
            cacheKey = "in_clean",
            durationMs = 200_000L,
            intro = null,
            outro = null,
            vocals = listOf(VocalSpan(16_000L, 24_000L)),
        )

        val clashResult = VocalMixCheck.evaluate(
            outgoing = outgoing,
            incoming = incomingClashing,
            cueOutMs = 188_000.0,
            cueInMs = 0.0,
            overlapMs = 10_000.0,
            tempoRatio = 1.0f,
            curve = AutoMixCurveType.EQUAL_POWER,
        )
        assertTrue(clashResult.known)
        assertTrue("Expected vocal clash ms > 1500, got ${clashResult.clashMs}", clashResult.clashMs > 1500.0)
        assertTrue(clashResult.cutsLine)

        val cleanResult = VocalMixCheck.evaluate(
            outgoing = outgoing,
            incoming = incomingInstrumental,
            cueOutMs = 197_000.0,
            cueInMs = 0.0,
            overlapMs = 3_000.0,
            tempoRatio = 1.0f,
            curve = AutoMixCurveType.EQUAL_POWER,
        )
        assertEquals(0.0, cleanResult.clashMs, 0.1)
        assertFalse(cleanResult.cutsLine)
    }
}
