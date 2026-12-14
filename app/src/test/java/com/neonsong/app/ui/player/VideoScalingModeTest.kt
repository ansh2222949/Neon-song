package com.neonsong.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoScalingModeTest {
    @Test
    fun onlyFullscreenCyclesThroughStretch() {
        assertEquals(VideoScalingMode.FIT, VideoScalingMode.STRETCH.next(true))
        assertEquals(VideoScalingMode.ZOOM, VideoScalingMode.FIT.next(true))
        assertEquals(VideoScalingMode.STRETCH, VideoScalingMode.ZOOM.next(true))
        assertEquals(VideoScalingMode.ZOOM, VideoScalingMode.FIT.next(false))
        assertEquals(VideoScalingMode.FIT, VideoScalingMode.ZOOM.next(false))
    }
}
