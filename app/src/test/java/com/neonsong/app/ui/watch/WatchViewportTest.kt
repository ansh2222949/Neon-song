package com.neonsong.app.ui.watch

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchViewportTest {
    private val original = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    @Test fun phoneReturnsToPortraitEvenWhenHeldSideways() {
        assertEquals(original, watchOrientation(original, false, false, false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, watchOrientation(original, true, false, false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT, watchOrientation(original, false, true, false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, watchOrientation(original, true, true, false))
    }

    @Test fun multiWindowAndPipDoNotForceRotation() {
        for (full in listOf(false, true)) {
            assertEquals(original, watchOrientation(original, full, true, true))
        }
    }
}
