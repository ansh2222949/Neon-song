package com.neonsong.app.features.player.ui

import com.neonsong.app.playback.PlaybackProgressState
import org.junit.Assert.assertEquals
import org.junit.Test

class MiniPlayerProgressTest {
    @Test
    fun followsPlaybackBackwardSeeksAndTheNextTrack() {
        val samples = listOf(0L, 30_000L, 60_000L, 15_000L, 0L)
        val fractions = samples.map { PlaybackProgressState(it, 120_000L).miniPlayerFraction(240_000L) }
        assertEquals(listOf(0f, 0.25f, 0.5f, 0.125f, 0f), fractions)
    }

    @Test
    fun handlesUnknownDurationAndOutOfRangeSamples() {
        assertEquals(0.5f, PlaybackProgressState(60L, 0L).miniPlayerFraction(120L), 0f)
        assertEquals(0f, PlaybackProgressState(60L, -1L).miniPlayerFraction(0L), 0f)
        assertEquals(0f, PlaybackProgressState(-1L, 120L).miniPlayerFraction(0L), 0f)
        assertEquals(1f, PlaybackProgressState(160L, 120L).miniPlayerFraction(0L), 0f)
    }
}
