package com.neonsong.app.playback

import androidx.media3.common.C
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.math.abs

/** One renderer writes PCM peaks, the UI reads them by fade position. No audio is retained. */
internal class MixWaveform {
    private val peaks = AtomicIntegerArray(BARS)
    @Volatile var progress = 0f

    fun peak(index: Int): Float? = peaks.get(index).takeIf { it > 0 }?.let { (it - 1) / 1000f }

    fun capture(buffer: ByteBuffer, encoding: Int) {
        val bytes = when (encoding) {
            C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_32BIT -> 4
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_16BIT -> 2
            else -> return
        }
        if (buffer.remaining() < bytes) return
        val index = (progress * BARS).toInt().coerceIn(0, BARS - 1)
        val order = buffer.order()
        var peak = 0f
        try {
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            var i = buffer.position()
            while (i <= buffer.limit() - bytes) {
                val sample = when (encoding) {
                    C.ENCODING_PCM_FLOAT -> buffer.getFloat(i)
                    C.ENCODING_PCM_32BIT -> buffer.getInt(i) / 2147483648f
                    C.ENCODING_PCM_24BIT -> buffer.getShort(i + 1) / 32768f
                    else -> buffer.getShort(i) / 32768f
                }
                if (sample.isFinite()) peak = maxOf(peak, abs(sample))
                i += bytes
            }
        } finally {
            buffer.order(order)
        }
        // Reserve zero for an unobserved bin, so actual silence replaces a preview.
        val level = 1 + (peak.coerceAtMost(1f) * 1000).toInt()
        if (level > peaks.get(index)) peaks.set(index, level)
    }

    companion object { const val BARS = 96 }
}
