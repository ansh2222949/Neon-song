package com.neonsong.app.ui.common

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollHeaderTest {
    private val drag = NestedScrollSource.UserInput
    private val fling = NestedScrollSource.SideEffect

    @Test
    fun headerConsumesOnlyItsVerticalTravelAndLeavesTheRestForTheList() {
        val header = HeaderMotion(54, mutableFloatStateOf(0f), false, null)
        assertEquals(Offset.Zero, header.onPreScroll(Offset(-83f, 0f), drag))
        assertEquals(Offset(0f, -27f), header.onPreScroll(Offset(40f, -27f), drag))
        assertEquals(Offset(0f, -27f), header.onPreScroll(Offset(0f, -120f), fling))
        assertEquals(Offset.Zero, header.onPreScroll(Offset(0f, -12f), drag))
        assertEquals(54f, header.offset, 0f)
    }

    @Test
    fun downwardScrollWaitsForListAndReturnsRemainderToRefresh() {
        val header = HeaderMotion(54, mutableFloatStateOf(1f), false, null)
        assertEquals(Offset.Zero, header.onPreScroll(Offset(0f, 72f), drag))
        assertEquals(Offset.Zero, header.onPostScroll(Offset(0f, 72f), Offset.Zero, drag))
        assertEquals(54f, header.offset, 0f)
        assertEquals(Offset(0f, 27f), header.onPostScroll(Offset(0f, 45f), Offset(0f, 27f), drag))
        assertEquals(Offset(0f, 27f), header.onPostScroll(Offset.Zero, Offset(0f, 52f), fling))
        assertEquals(0f, header.offset, 0f)
    }

    @Test
    fun partialCollapseSurvivesDensityChanges() {
        val fraction = mutableFloatStateOf(0f)
        HeaderMotion(120, fraction, false, null).onPreScroll(Offset(0f, -30f), drag)
        assertEquals(45f, HeaderMotion(180, fraction, false, null).offset, 0f)
    }

    @Test
    fun overlayNeverConsumesTheScrollTwice() {
        val header = HeaderMotion(54, mutableFloatStateOf(0f), true, null)
        assertEquals(Offset.Zero, header.onPreScroll(Offset(12f, -80f), drag))
        assertEquals(Offset.Zero, header.onPostScroll(Offset.Zero, Offset(0f, 45f), fling))
        assertEquals(0f, header.offset, 0f)
    }

    @Test
    fun playlistNameHasRoomForTwoLinesBesideArtworkAndThreeActions() {
        val toolbarWidth = 384f - 110f - 158f
        val expanded = 384f - 48f
        val width = heroWrapWidth(expanded, toolbarWidth, 26f)
        assertTrue(width in 215f..expanded)
        assertEquals(13.5f, 26f * toolbarWidth / width, 0.001f)
        assertEquals(expanded, heroWrapWidth(expanded, 300f, 28f), 0f)
        assertEquals(expanded * 0.60f, heroWrapWidth(expanded, 0f, 28f), 0f)
    }

    @Test
    fun nameFitsBetweenActionsBeforeItCrossesTheToolbar() {
        val samples = (-10..110).map { headerDockProgress(headerFraction(it.toFloat(), 100f)) }
        assertEquals(0f, samples.first(), 0f)
        assertEquals(1f, samples[50], 0.0001f)
        assertEquals(1f, samples.last(), 0f)
        assertTrue(samples.zipWithNext().all { (a, b) -> a <= b })
        assertEquals(0f, headerFraction(90f, 0f), 0f)
    }
}
