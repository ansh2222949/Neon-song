package com.neonsong.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTitleMotionTest {
    @Test
    fun albumTitleLandsBesideArtworkInBothLayoutDirections() {
        for (width in listOf(280f, 344f, 820f)) {
            for (compactWidth in listOf(60f, width - 94f - 48f)) {
                val left = centeredTitleOffset(width, compactWidth, start = 94f, rtl = false)
                val right = centeredTitleOffset(width, compactWidth, start = 94f, rtl = true)
                assertEquals(94f, width / 2f + left - compactWidth / 2f, 0.001f)
                assertEquals(width - 94f, width / 2f + right + compactWidth / 2f, 0.001f)
            }
        }
    }

    @Test
    fun headerFadesInAsTheTitleLandsAndReversesWithScroll() {
        val progress = (0..120).map { profileHeaderProgress(it.toFloat(), 100f) }
        assertEquals(0f, progress[66], 0.0001f)
        assertEquals(0.5f, progress[83], 0.0001f)
        assertEquals(1f, progress[100], 0.0001f)
        assertEquals(1f, progress.last(), 0f)
        assertEquals(progress.reversed(), (120 downTo 0).map { profileHeaderProgress(it.toFloat(), 100f) })
        assertEquals(0f, profileHeaderProgress(1f, 0f), 0f)
    }

    @Test
    fun artworkSettlesAtNaturalSizeWithoutExposingAnEdge() {
        val hero = (-5..105).map { profileArtworkScale(it / 100f) }
        val player = (-5..105).map { profileArtworkScale(it / 100f, zoom = 0.025f) }
        assertTrue(player.first() < hero.first())
        for (scales in listOf(hero, player)) {
            assertTrue(scales.zipWithNext().all { (a, b) -> a >= b })
            assertEquals(1f, scales.last(), 0f)
        }
    }

    @Test
    fun rowsStaggerOnlyAtTheTopOfTheList() {
        val starts = (0..5).map(::profileRowStart)
        assertTrue(starts.zipWithNext().all { (a, b) -> a < b })
        assertTrue(starts.last() < 1f)
        assertEquals(starts.last(), profileRowStart(10_000), 0f)
        assertEquals(starts.first(), profileRowStart(-1), 0f)
    }

    @Test
    fun delayedRevealsStayClampedAndSettleTogether() {
        for (start in listOf(0f, 0.18f, 0.32f, 0.44f, profileRowStart(5))) {
            val samples = (-10..110).map { profileRevealFraction(it / 100f, start) }
            assertEquals(0f, profileRevealFraction(start, start), 0f)
            assertEquals(0.5f, profileRevealFraction((1f + start) / 2f, start), 0.0001f)
            assertEquals(1f, profileRevealFraction(1f, start), 0f)
            assertTrue(samples.all { it in 0f..1f })
            assertTrue(samples.zipWithNext().all { (a, b) -> a <= b })
        }
    }

    @Test fun homeMovesAsideOnceBeforeTheLogoLands() {
        val p = (0..100).map { homeSlotProgress(it / 100f) }
        assertEquals(0f, p[25], 0f)
        assertTrue(p[60] in 0.4f..0.6f)
        assertEquals(1f, p[96], 0f)
        assertTrue(p.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test
    fun photoPanCannotExposeEmptySpaceAfterRotatingOrZoomingOut() {
        val pan = androidx.compose.ui.geometry.Offset(2f, -2f)
        assertEquals(androidx.compose.ui.geometry.Offset(0.5f, 0f), cropOffset(pan, 800, 400, 1f, 0))
        assertEquals(androidx.compose.ui.geometry.Offset(0f, -0.5f), cropOffset(pan, 800, 400, 1f, 90))
        assertEquals(androidx.compose.ui.geometry.Offset(0.5f, -0.5f), cropOffset(pan, 400, 400, 2f, 0))
    }

    @Test
    fun titleProgressIsContinuousClampedAndReversible() {
        val up = (-10..220).map { profileTitleProgress(it.toFloat(), 190f) }
        assertEquals(0f, up.first(), 0f)
        assertEquals(1f, up.last(), 0f)
        assertTrue(up.zipWithNext().all { (a, b) -> b - a in 0f..0.013f })
        assertEquals(up.reversed(), (220 downTo -10).map { profileTitleProgress(it.toFloat(), 190f) })
        assertEquals(0f, profileTitleProgress(50f, 0f), 0f)
    }
}
