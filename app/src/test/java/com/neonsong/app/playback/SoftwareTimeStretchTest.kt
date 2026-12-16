package com.neonsong.app.playback

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.google.common.truth.Truth.assertThat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class SoftwareTimeStretchTest {
    @Test fun pitchAndDurationChangeIndependentlyOnStereoPcm() {
        val rate = 48000
        for ((speed, pitch) in listOf(.85f to .85f, .75f to 1f, 1f to 1.25f)) {
            val chain = DefaultAudioSink.DefaultAudioProcessorChain()
            chain.applyPlaybackParameters(PlaybackParameters(speed, pitch))
            val sonic = chain.audioProcessors.last()
            sonic.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
            sonic.flush(AudioProcessor.StreamMetadata.DEFAULT)
            assertThat(sonic.isActive).isTrue()
            val input = ByteBuffer.allocateDirect(rate * 4).order(ByteOrder.nativeOrder())
            repeat(rate) {
                val sample = (12000 * sin(2 * PI * 440 * it / rate)).toInt().toShort()
                input.putShort(sample).putShort(sample)
            }
            input.flip()
            sonic.queueInput(input)
            sonic.queueEndOfStream()
            var frames = 0
            var crossings = 0
            var previous = 0
            while (!sonic.isEnded) {
                val output = sonic.output.order(ByteOrder.nativeOrder())
                if (!output.hasRemaining()) break
                while (output.remaining() >= 4) {
                    val sample = output.short.toInt()
                    check(sample == output.short.toInt())
                    if (sample > 0 && previous <= 0) crossings++
                    previous = sample
                    frames++
                }
            }
            val seconds = frames.toDouble() / rate
            val frequency = crossings / seconds
            println("speed=$speed pitch=$pitch measured duration=$seconds s frequency=$frequency Hz")
            assertThat(seconds).isWithin(0.025).of(1.0 / speed)
            assertThat(frequency).isWithin(5.0).of(440.0 * pitch)
            sonic.reset()
        }
    }
}
