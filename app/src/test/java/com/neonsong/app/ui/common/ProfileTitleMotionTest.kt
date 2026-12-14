package com.neonsong.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTitleMotionTest {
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
