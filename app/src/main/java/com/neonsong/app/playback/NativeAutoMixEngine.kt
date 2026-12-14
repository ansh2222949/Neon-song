package com.neonsong.app.playback

import android.util.Log
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.inject.Inject
import javax.inject.Singleton

enum class AutoMixState(val nativeValue: Int) {
    IDLE(0),
    PREBUFFERING_DECK_B(1),
    ANALYZING(2),
    MONITORING_OUTRO(3),
    FADING_AUTO(4),
    FADING_FAST(5),
    POST_RESTORE(6),
    SOURCE_STARVED(7);

    companion object {
        fun fromNative(value: Int): AutoMixState =
            entries.getOrNull(value)?.takeIf { it.nativeValue == value } ?: IDLE
    }
}

/**
 * Kotlin owner for the native C++ AutoDJ Automix engine.
 * Coordinates Mixxx-style dual-deck state transitions, silence trimming,
 * kick-band BPM & phase matching via WSOLA, 160Hz Linkwitz-Riley bass-swap,
 * and 1.2s echo fade-out tail.
 */
@Singleton
class NativeAutoMixEngine @Inject constructor() : Closeable {
    private val handleLock = ReentrantReadWriteLock()
    private val nativeDisabled = AtomicBoolean(false)
    private val nativeHandle = AtomicLong(
        if (NativeAudioEngine.libraryLoaded) {
            try {
                nativeCreate()
            } catch (error: LinkageError) {
                Log.e(TAG, "Native AutoMix engine unavailable", error)
                0L
            }
        } else {
            0L
        },
    )

    val isAvailable: Boolean
        get() = !nativeDisabled.get() && nativeHandle.get() != 0L

    fun configure(sampleRate: Int) {
        if (sampleRate <= 0) return
        withHandle(Unit) { nativeConfigure(it, sampleRate.toDouble()) }
    }

    fun setEnabled(enabled: Boolean) {
        withHandle(Unit) { nativeSetEnabled(it, enabled) }
    }

    fun setBarMode(bars: Int) {
        withHandle(Unit) { nativeSetBarMode(it, bars) }
    }

    /** 0 equal-power, 1 smooth S, 2 club bass swap, 3 fast drop. */
    fun setCurveType(curveType: Int) {
        withHandle(Unit) { nativeSetCurveType(it, curveType.coerceIn(0, 3)) }
    }

    fun setEchoEnabled(enabled: Boolean) {
        withHandle(Unit) { nativeSetEchoEnabled(it, enabled) }
    }

    fun setAnalyzedBpms(deckABpm: Float, deckBBpm: Float) {
        withHandle(Unit) { nativeSetAnalyzedBpms(it, deckABpm, deckBBpm) }
    }

    fun setSkipLeadingSilenceTrim(skip: Boolean) {
        withHandle(Unit) { nativeSetSkipLeadingSilenceTrim(it, skip) }
    }

    fun triggerFadeNow() {
        withHandle(Unit) { nativeTriggerFadeNow(it) }
    }

    fun triggerFadeBars(bars: Int) {
        withHandle(Unit) { nativeTriggerFadeBars(it, bars.coerceIn(4, 16)) }
    }

    fun triggerFadeDurationMs(durationMs: Long) {
        withHandle(Unit) { nativeTriggerFadeDurationMs(it, durationMs.coerceAtLeast(1L)) }
    }

    fun reset() {
        withHandle(Unit) { nativeReset(it) }
    }

    fun writeDeckBPcm(buffer: ByteBuffer, frameCount: Int): Int {
        if (!buffer.isDirect || frameCount <= 0) return 0
        val requiredBytes = frameCount.toLong() * STEREO_FRAME_BYTES
        if (requiredBytes > buffer.remaining().toLong()) return 0
        val offset = buffer.position()
        return withHandle(0) { nativeWriteDeckBPcm(it, buffer, offset, frameCount) }
    }

    fun process(deckABuffer: ByteBuffer, frameCount: Int) {
        if (!deckABuffer.isDirect || frameCount <= 0) return
        val requiredBytes = frameCount.toLong() * STEREO_FRAME_BYTES
        if (requiredBytes > deckABuffer.remaining().toLong()) return
        val offset = deckABuffer.position()
        withHandle(Unit) { nativeProcess(it, deckABuffer, offset, frameCount) }
    }

    val state: AutoMixState
        get() = withHandle(AutoMixState.IDLE) { AutoMixState.fromNative(nativeGetState(it)) }

    val transitionProgress: Float
        get() = withHandle(0.0F, ::nativeGetTransitionProgress)

    val deckBLeadingTrimFrames: Long
        get() = withHandle(0L, ::nativeGetDeckBLeadingTrimFrames)

    val deckABpm: Float
        get() = withHandle(120.0F, ::nativeGetDeckABpm)

    val deckBBpm: Float
        get() = withHandle(120.0F, ::nativeGetDeckBBpm)

    override fun close() {
        val writeLock = handleLock.writeLock()
        writeLock.lock()
        try {
            nativeDisabled.set(true)
            val handle = nativeHandle.getAndSet(0L)
            if (handle != 0L) {
                try {
                    nativeDestroy(handle)
                } catch (error: LinkageError) {
                    Log.e(TAG, "Could not release native AutoMix engine", error)
                }
            }
        } finally {
            writeLock.unlock()
        }
    }

    private inline fun <T> withHandle(fallback: T, block: (Long) -> T): T {
        if (nativeDisabled.get()) return fallback
        val readLock = handleLock.readLock()
        readLock.lock()
        try {
            if (nativeDisabled.get()) return fallback
            val handle = nativeHandle.get()
            if (handle == 0L) return fallback
            return try {
                block(handle)
            } catch (error: LinkageError) {
                nativeDisabled.set(true)
                Log.e(TAG, "Native AutoMix call failed; disabling native AutoMix", error)
                fallback
            }
        } finally {
            readLock.unlock()
        }
    }

    companion object {
        private const val TAG = "NativeAutoMixEngine"
        private const val STEREO_FRAME_BYTES = 2 * Float.SIZE_BYTES

        @JvmStatic private external fun nativeCreate(): Long
        @JvmStatic private external fun nativeDestroy(handle: Long)
        @JvmStatic private external fun nativeConfigure(handle: Long, sampleRate: Double)
        @JvmStatic private external fun nativeSetEnabled(handle: Long, enabled: Boolean)
        @JvmStatic private external fun nativeSetBarMode(handle: Long, bars: Int)
        @JvmStatic private external fun nativeSetCurveType(handle: Long, curveType: Int)
        @JvmStatic private external fun nativeSetEchoEnabled(handle: Long, enabled: Boolean)
        @JvmStatic private external fun nativeSetAnalyzedBpms(handle: Long, deckABpm: Float, deckBBpm: Float)
        @JvmStatic private external fun nativeSetSkipLeadingSilenceTrim(handle: Long, skip: Boolean)
        @JvmStatic private external fun nativeTriggerFadeNow(handle: Long)
        @JvmStatic private external fun nativeTriggerFadeBars(handle: Long, bars: Int)
        @JvmStatic private external fun nativeTriggerFadeDurationMs(handle: Long, durationMs: Long)
        @JvmStatic private external fun nativeReset(handle: Long)
        @JvmStatic private external fun nativeWriteDeckBPcm(
            handle: Long,
            buffer: ByteBuffer,
            offsetBytes: Int,
            frameCount: Int,
        ): Int
        @JvmStatic private external fun nativeProcess(
            handle: Long,
            buffer: ByteBuffer,
            offsetBytes: Int,
            frameCount: Int,
        )
        @JvmStatic private external fun nativeGetState(handle: Long): Int
        @JvmStatic private external fun nativeGetTransitionProgress(handle: Long): Float
        @JvmStatic private external fun nativeGetDeckBLeadingTrimFrames(handle: Long): Long
        @JvmStatic private external fun nativeGetDeckABpm(handle: Long): Float
        @JvmStatic private external fun nativeGetDeckBBpm(handle: Long): Float
    }
}
