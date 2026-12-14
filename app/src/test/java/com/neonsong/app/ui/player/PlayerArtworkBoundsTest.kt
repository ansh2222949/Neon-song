package com.neonsong.app.ui.player

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerArtworkBoundsTest {
    private val cover = Rect(40f, 180f, 360f, 500f)
    private val video = Rect(0f, 220f, 400f, 445f)

    @Test fun minimizeAfterVideoUsesUnchangedSquareCover() = runBlocking {
        val sheet = AppleSheetController(this, initialExpanded = true)
        sheet.updateFullBounds(cover, video = false)
        sheet.updateFullBounds(video, video = true)
        // The same song can skip re-reporting its cover bounds when exiting video.
        assertEquals(cover, sheet.fullBounds(video = false))
        assertEquals(video, sheet.fullBounds(video = true))
    }

    @Test fun openingInVideoModeLeavesArtFallbackAvailable() = runBlocking {
        val sheet = AppleSheetController(this)
        sheet.updateFullBounds(video, video = true)
        assertEquals(Rect.Zero, sheet.fullBounds(video = false))
        sheet.updateFullBounds(cover, video = false)
        sheet.updateFullBounds(Rect.Zero, video = false)
        assertEquals(cover, sheet.fullBounds(video = false))
    }
}
