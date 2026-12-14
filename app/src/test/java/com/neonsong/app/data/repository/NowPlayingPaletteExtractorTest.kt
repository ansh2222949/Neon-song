package com.neonsong.app.data.repository

import android.app.Application
import coil.size.Dimension
import coil.size.Size
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
class NowPlayingPaletteExtractorTest {

    @Test
    fun buildNowPlayingPaletteRequest_usesBounded96pxSoftwareDecode() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val context = RuntimeEnvironment.getApplication()
            val url = "https://lh3.googleusercontent.com/artwork=w1200-h1200"

            val request = buildNowPlayingPaletteRequest(context, url)

            assertThat(request.data).isEqualTo(url)
            assertThat(request.allowHardware).isFalse()
            assertThat(request.sizeResolver.size()).isEqualTo(Size(Dimension.Pixels(96), Dimension.Pixels(96)))
        } finally {
            Dispatchers.resetMain()
        }
    }
}
