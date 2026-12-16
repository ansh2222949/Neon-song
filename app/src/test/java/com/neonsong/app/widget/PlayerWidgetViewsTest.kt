package com.neonsong.app.widget

import android.app.Application
import android.content.ContextWrapper
import android.content.res.Resources
import android.graphics.Bitmap
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class PlayerWidgetViewsTest {
    @Test
    fun transportUpdatesAndProgressUseTheSameLayoutForEachStyle() {
        val app = RuntimeEnvironment.getApplication()
        // Unit tests run without packaged resources. Supply the one label used by a playing track.
        @Suppress("DEPRECATION")
        val labels = object : Resources(app.assets, app.resources.displayMetrics, app.resources.configuration) {
            override fun getString(id: Int): String =
                if (id == R.string.widget_pause) "Pause" else super.getString(id)
        }
        val context = object : ContextWrapper(app) {
            override fun getResources(): Resources = labels
        }
        WidgetSnapshot.write(context, WidgetSnapshot(
            title = "Long track title", artist = "Artist", sourcePackage = context.packageName,
            hasSession = true, isPlaying = true, progress = .2f,
        ))
        val art = Bitmap.createBitmap(200, 320, Bitmap.Config.ARGB_8888)
        val layouts = mapOf(
            PlayerWidget.VINYL to R.layout.widget_vinyl,
            PlayerWidget.MIDNIGHT to R.layout.widget_midnight,
            PlayerWidget.PULSE to R.layout.widget_pulse,
        )
        assertThat(PlayerWidget.entries.map { it.provider }).containsNoDuplicates()
        for ((widget, layout) in layouts) {
            val views = PlayerWidgetViews.build(context, widget, null, art)
            assertThat(views.layoutId).isEqualTo(layout)
            assertThat(PlayerWidgetViews.progress(context, widget, .7f).layoutId).isEqualTo(layout)
            assertThat(art.isRecycled).isFalse()
        }
    }
}
