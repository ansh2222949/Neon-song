package com.neonsong.app.ui.player

import androidx.media3.common.C
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.playback.AutoMixCurveType
import com.neonsong.app.playback.AutoMixPreview
import com.neonsong.app.playback.MixWaveform
import com.neonsong.app.playback.autodj.MixFormat
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AutoMixVisualMappingTest {

    @Test
    fun sampleMixVisualBarsUsesAnalyzedOutAndInPeaks() {
        val outgoingPeaks = List(100) { idx -> if (idx < 50) 204 else 64 }
        val incomingPeaks = List(100) { idx -> if (idx < 50) 32 else 255 }
        val mix = AutoMixPreview(
            fromTitle = "Deck A",
            toTitle = "Deck B",
            fromFormat = MixFormat.LOSSLESS,
            toFormat = MixFormat.HI_RES,
            cueOutMs = 10_000L,
            cueInMs = 500L,
            overlapMs = 4_000L,
            description = "Matched transition",
            curve = AutoMixCurveType.EQUAL_POWER,
            outgoingPeaks = outgoingPeaks,
            incomingPeaks = incomingPeaks,
            outgoingStartMs = 10_000L,
            incomingStartMs = 500L,
            speed = 1f,
            tempoRatio = 1f,
        )

        val bars = sampleMixVisualBars(mix, outgoingWaveform = null, incomingWaveform = null, barCount = 16)
        assertThat(bars).hasSize(16)
        assertThat(bars.first().outgoing).isGreaterThan(bars.last().outgoing)
        assertThat(bars.last().incoming).isGreaterThan(bars.first().incoming)
        bars.forEach { sample ->
            assertThat(sample.outgoing).isAtLeast(0.08f)
            assertThat(sample.outgoing).isAtMost(1.0f)
            assertThat(sample.incoming).isAtLeast(0.08f)
            assertThat(sample.incoming).isAtMost(1.0f)
        }
    }

    @Test
    fun livePcmMixWaveformOverridesAnalyzedSilhouetteForPassedBars() {
        val mix = AutoMixPreview(
            fromTitle = "Deck A",
            toTitle = "Deck B",
            fromFormat = MixFormat.OPUS,
            toFormat = MixFormat.LOSSLESS,
            cueOutMs = 0L,
            cueInMs = 0L,
            overlapMs = 4_000L,
            description = "Crossfade",
            outgoingPeaks = List(80) { 20 },
            incomingPeaks = List(80) { 20 },
        )
        val liveOut = MixWaveform().apply {
            progress = 0.02f
            capture(pcm16Buffer(amplitude = 30_000), C.ENCODING_PCM_16BIT)
        }
        val bars = sampleMixVisualBars(mix, outgoingWaveform = liveOut, incomingWaveform = null, barCount = 16)
        assertThat(bars.first().outgoing).isGreaterThan(0.90f)
        assertThat(bars.last().outgoing).isLessThan(0.35f)
    }

    @Test
    fun emptyPeaksUseOrganicTrackContourAndNullMixUsesRestingProfile() {
        assertThat(sampleMixVisualBars(null, null, null, barCount = 0)).isEmpty()
        val resting = sampleMixVisualBars(null, null, null, barCount = 12)
        assertThat(resting).hasSize(12)
        resting.forEach { sample ->
            assertThat(sample.outgoing).isEqualTo(0.16f)
            assertThat(sample.incoming).isEqualTo(0.16f)
        }

        val streamPreview = AutoMixPreview(
            fromTitle = "Kazarijyanainoyonamidawa",
            toTitle = "Shoka",
            fromFormat = MixFormat.OTHER,
            toFormat = MixFormat.OTHER,
            cueOutMs = 240_000L,
            cueInMs = 0L,
            overlapMs = 12_000L,
            description = "Smooth Blend",
        )
        val contoured = sampleMixVisualBars(streamPreview, null, null, barCount = 16)
        assertThat(contoured.map { it.outgoing }.toSet().size).isGreaterThan(4)
        contoured.forEach { sample ->
            assertThat(sample.outgoing).isAtLeast(0.24f)
            assertThat(sample.outgoing).isAtMost(0.96f)
            assertThat(sample.incoming).isAtLeast(0.24f)
            assertThat(sample.incoming).isAtMost(0.96f)
        }
    }

    @Test
    fun allCurveTypesMapToDisplayNames() {
        AutoMixCurveType.entries.forEach { curve ->
            assertThat(autoMixCurveDisplayName(curve)).isNotEmpty()
        }
    }

    private fun pcm16Buffer(amplitude: Short): ByteBuffer =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(4) { putShort(amplitude) }
            flip()
        }
}
