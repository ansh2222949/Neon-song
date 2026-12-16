@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.neonsong.app.playback

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.os.Build
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.Clock
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs the optional native Float32 DSP in front of Media3 while keeping an
 * independent, conservative [DefaultAudioSink] ready as the fail-open path.
 * Devices that reject Float32 AudioTrack still receive the native DSP result;
 * Media3 performs only the final Float32-to-PCM16 conversion. If native/JNI
 * processing itself fails, the untouched source buffer is retried through the
 * plain platform PCM path.
 *
 * Bit-Perfect clean path: when requested, decoded PCM of ANY depth
 * (16/24/32-bit integer or Float) is handed to the platform sink untouched —
 * no Float conversion, no libsoxr resampler, no DSP container, no AudioFX.
 * The source sample rate therefore drives the opened AudioTrack directly.
 */
class NativeProcessingAudioSink(
    private val enhancedDelegate: DefaultAudioSink,
    private val fallbackDelegate: DefaultAudioSink,
    private val processor: NativePcmAudioProcessor,
    private val onPlatformEffectsRequired: (Boolean) -> Unit = {},
    private val usbOutput: UsbBitPerfectOutput? = null,
    private val exclusiveUsb: ExclusiveUsbOutput? = null,
    private val autoMixEngine: NativeAutoMixEngine? = null,
    private val standbyAutoMixRole: Boolean = false,
) : AudioSink {
    private var activeDelegate: DefaultAudioSink = fallbackDelegate
    private var requestedPlayback = PlaybackParameters.DEFAULT
    private val needsTimeStretch: Boolean
        get() = !bitPerfectRequested && requestedPlayback != PlaybackParameters.DEFAULT
    // Read on the main thread for the signal-path verdict, written on the
    // renderer thread — volatile so bypass/stale reads never go stale.
    @Volatile private var processingActive = false
    private var floatOutputDisabled = false
    private var nativePathDisabled = false
    private var playing = false
    @Volatile private var bitPerfectRequested = false
    // Generation tracking so the verdict can separate bitPerfectRequested
    // from bitPerfectActuallyActive: the flag only takes effect when the sink
    // next configures (next track). A mid-track toggle leaves stale config.
    @Volatile private var bitPerfectAtConfigure = false
    @Volatile private var hasConfigured = false
    @Volatile private var exclusiveWanted = false
    @Volatile private var usbExclusive = false
    @Volatile private var autoMixEnabled = false
    @Volatile internal var mixWaveform: MixWaveform? = null
    @Volatile private var autoMixActive = !standbyAutoMixRole
    @Volatile private var lastAutoMixSampleRateHz = 0
    @Volatile private var exclusiveStartFailed = false
    @Volatile private var exclusiveEnded = false
    private data class ExclusiveFallbackTarget(val targetHz: Int, val sourceHz: Int?)

    @Volatile private var exclusiveFallbackTarget: ExclusiveFallbackTarget? = null
    private var exclusiveConvertSourceHz = 0
    private var exclusiveBufferQueued = false
    private var pendingUsbFloat: ByteBuffer? = null
    private var pendingUsbPtsUs = 0L
    @Volatile private var requestedOutputOverrideHz: Int? = null

    /**
     * AutoEQ on routes where PCM never enters the native Float32 DSP (USB
     * exclusive, Bit-Perfect AudioTrack, platform fallback).
     * The converter / processed paths get the same EQ inside the native DSP.
     */
    private val directEq = com.neonsong.app.playback.eq.DirectPcmEq()
    /** Buffer already equalised: Media3 retries the same object until consumed. */
    private var directEqBuffer: ByteBuffer? = null

    private var configuredFormat: Format? = null
    private var configuredBufferSize = 0
    private var configuredOutputChannels: IntArray? = null
    private var processedFormat: Format? = null
    private var outputChannelCount = 2

    private var pendingInputLimit = 0
    private var pendingOutput: ByteBuffer? = null
    @Volatile
    private var lastVolume = 1f
    // Buffer already gain-scaled for the current direct-passthrough buffer
    // (see handleDirectPassthrough). Renderer thread only.
    private var lastGainBuffer: ByteBuffer? = null
    private var pendingPresentationTimeUs = 0L
    private var pendingAccessUnitCount = 0
    private var standbyReadPosition = 0
    private var pendingOutputFrameCount = 0
    private var nextOutputPresentationTimeUs = 0L

    private var endOfStreamQueued = false
    private var endOfStreamOutput: ByteBuffer? = null

    var onConfiguredFormat: ((sampleRateHz: Int, pcmEncoding: Int, channelCount: Int) -> Unit)? = null
    var bitDepthHintProvider: (() -> Int?)? = null

    /** Updated by MusicPlayer when the dual-deck players swap roles. */
    fun setAutoMixActive(active: Boolean) {
        autoMixActive = active
    }

    /** Avoids a JNI availability query on every renderer callback. */
    fun setAutoMixEnabled(enabled: Boolean) {
        val activeEngine = autoMixEngine?.takeIf { it.isAvailable }
        autoMixEnabled = enabled && activeEngine != null
        val mixRateHz = currentMixOutputSampleRateHz() ?: 0
        if (autoMixEnabled && autoMixActive && outputChannelCount == 2 && mixRateHz in 8_000..48_000 &&
            mixRateHz != lastAutoMixSampleRateHz && activeEngine?.state == AutoMixState.IDLE
        ) {
            runCatching { activeEngine.configure(mixRateHz) }
            lastAutoMixSampleRateHz = mixRateHz
        }
    }

    /** Current processed or raw configured output rate in Hz, if any. */
    fun currentMixOutputSampleRateHz(): Int? =
        processedFormat?.sampleRate?.takeIf { it > 0 }
            ?: configuredFormat?.sampleRate?.takeIf { it > 0 }

    /** True only when this sink is actively routing stereo Float32 DSP for native AutoMix. */
    fun isAutoMixPathReady(): Boolean =
        processingActive && autoMixEnabled && outputChannelCount == 2 &&
            currentOutputSampleRateHz() in 8_000..48_000 && !usbExclusive && !bitPerfectAtConfigure

    override fun setListener(listener: AudioSink.Listener) {
        enhancedDelegate.setListener(listener)
        fallbackDelegate.setListener(listener)
    }

    override fun setClock(clock: Clock) {
        enhancedDelegate.setClock(clock)
        fallbackDelegate.setClock(clock)
    }

    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int {
        val fallbackSupport = fallbackDelegate.getFormatSupport(format)
        if (nativePathDisabled || !processor.isAvailable || !canProcess(format)) {
            return fallbackSupport
        }
        val floatSupport = enhancedDelegate.getFormatSupport(asFloatProbeFormat(format))
        if (!floatOutputDisabled && floatSupport != AudioSink.SINK_FORMAT_UNSUPPORTED) {
            return floatSupport
        }
        val processedPcm16Support = fallbackDelegate.getFormatSupport(asFloatProbeFormat(format))
        return if (processedPcm16Support != AudioSink.SINK_FORMAT_UNSUPPORTED) {
            processedPcm16Support
        } else fallbackSupport
    }

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        AudioOffloadSupport.DEFAULT_UNSUPPORTED

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long =
        if (usbExclusive) {
            exclusiveUsb?.getCurrentPositionUs() ?: AudioSink.CURRENT_POSITION_NOT_SET
        } else {
            activeDelegate.getCurrentPositionUs(sourceEnded)
        }

    override fun configure(format: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        configuredFormat = format
        configuredBufferSize = specifiedBufferSize
        configuredOutputChannels = outputChannels?.clone()
        clearPending()
        clearEndOfStream()
        processingActive = false
        processedFormat = null
        hasConfigured = true
        nativePathDisabled = false
        floatOutputDisabled = false
        exclusiveStartFailed = false
        exclusiveEnded = false
        // A fallback target calculated for a previous track (e.g. 176.4 -> 192 kHz)
        // must never leak into a subsequent track with a different native rate (e.g. 44.1 kHz).
        if (exclusiveFallbackTarget?.sourceHz != null && exclusiveFallbackTarget?.sourceHz != format.sampleRate) {
            clearExclusiveConverter()
        }

        if (format.sampleRate > 0) {
            onConfiguredFormat?.invoke(format.sampleRate, format.pcmEncoding, format.channelCount)
        }
        directEqBuffer = null
        if (format.sampleMimeType == MimeTypes.AUDIO_RAW && format.sampleRate > 0) {
            directEq.configure(format.sampleRate, format.channelCount, format.pcmEncoding)
        }

        if (tryConfigureExclusiveUsb(format)) {
            bitPerfectAtConfigure = true
            return
        }

        if (bitPerfectRequested) {
            Log.i(
                TAG,
                "BIT-PERFECT REQUEST srcRate=${format.sampleRate} " +
                    "srcEnc=${format.pcmEncoding} srcCh=${format.channelCount}",
            )
            if (tryConfigureBitPerfectDirect(format, specifiedBufferSize, outputChannels)) {
                bitPerfectAtConfigure = true
                return
            }
            bitPerfectAtConfigure = false
            Log.w(
                TAG,
                "BIT-PERFECT compat path: direct ${format.pcmEncoding}/${format.sampleRate} Hz " +
                    "unavailable; DSP-bypassed conversion follows (verdict must fail)",
            )
        } else {
            bitPerfectAtConfigure = false
        }

        val nativeEligible = !nativePathDisabled && processor.isAvailable && canProcess(format)
        if (nativeEligible && tryConfigureNativePath(format, outputChannels)) {
            return
        }
        Log.i(
            TAG,
            "Audio route=platform fallback mime=${format.sampleMimeType} rate=${format.sampleRate} " +
                "channels=${format.channelCount} encoding=${format.pcmEncoding} " +
                "nativeAvailable=${processor.isAvailable} nativeEligible=$nativeEligible",
        )
        configureFallback(format, specifiedBufferSize, outputChannels)
    }

    /**
     * Dedicated Bit-Perfect clean path for every PCM depth: the decoder's
     * buffer reaches AudioTrack with no Float conversion, no SRC and no DSP.
     * Returns false when the device cannot open the source format directly —
     * the caller then falls through to the DSP-bypassed compatibility path,
     * which the signal-path verdict must NOT report as bit-perfect.
     */
    private fun tryConfigureBitPerfectDirect(
        format: Format,
        specifiedBufferSize: Int,
        outputChannels: IntArray?,
    ): Boolean {
        if (format.sampleMimeType != MimeTypes.AUDIO_RAW ||
            format.sampleRate <= 0 ||
            format.channelCount !in 1..2 ||
            format.pcmEncoding !in SUPPORTED_ENCODINGS
        ) {
            return false
        }
        return try {
            if (format.pcmEncoding == C.ENCODING_PCM_FLOAT) {
                // Float sources need a Float AudioTrack to stay bit-exact;
                // the PCM16-only fallback would quantize them.
                if (floatOutputDisabled ||
                    enhancedDelegate.getFormatSupport(format) == AudioSink.SINK_FORMAT_UNSUPPORTED
                ) {
                    return false
                }
                safeResetProcessor()
                // Platform BIT_PERFECT preference must be active BEFORE the
                // AudioTrack opens — setting it after configure() leaves the
                // first track on the shared mixer (192k -> 48k hijack).
                configureUsbOutput(format, format.pcmEncoding, outputChannels)
                enhancedDelegate.configure(format, specifiedBufferSize, outputChannels)
                if (activeDelegate !== enhancedDelegate) safeFlush(fallbackDelegate)
                activeDelegate = enhancedDelegate
                processingActive = false
                processedFormat = null
                lastGainBuffer = null
                syncDelegateVolume()
                notifyPlatformEffectsRequired(false)
                if (playing) enhancedDelegate.play()
            } else {
                // 16/24/32-bit integer PCM straight through in its native
                // packing: the source rate opens the AudioTrack, so no
                // Neon Song resampler runs at any depth.
                safeResetProcessor()
                configureUsbOutput(format, format.pcmEncoding, outputChannels)
                fallbackDelegate.configure(format, specifiedBufferSize, outputChannels)
                if (activeDelegate !== fallbackDelegate) safeFlush(enhancedDelegate)
                activeDelegate = fallbackDelegate
                processingActive = false
                processedFormat = null
                lastGainBuffer = null
                syncDelegateVolume()
                notifyPlatformEffectsRequired(false)
                if (playing) fallbackDelegate.play()
            }
            Log.i(
                TAG,
                "BIT-PERFECT OUTPUT ACTUAL rate=${format.sampleRate} enc=${format.pcmEncoding} " +
                    "ch=${format.channelCount} DSP=false SRC=false softwareGain=false active=true",
            )
            true
        } catch (error: Exception) {
            Log.w(TAG, "Bit-Perfect direct configure failed", error)
            false
        } catch (error: LinkageError) {
            Log.w(TAG, "Bit-Perfect direct configure linkage failed", error)
            false
        }
    }

    private fun tryConfigureNativePath(format: Format, outputChannels: IntArray?): Boolean {
        val outputFormat = try {
            processor.reset()
            processor.setTrimFrameCount(format.encoderDelay, format.encoderPadding)
            processor.configure(AudioProcessor.AudioFormat(format))
        } catch (error: Exception) {
            disableNativePath("Native DSP configuration failed", error)
            return false
        } catch (error: LinkageError) {
            disableNativePath("Native DSP configuration linkage failed", error)
            return false
        }

        if (outputFormat == AudioProcessor.AudioFormat.NOT_SET ||
            outputFormat.sampleRate <= 0 ||
            outputFormat.channelCount !in 1..MAX_DSP_CHANNELS ||
            outputFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            disableNativePath("Native DSP rejected decoded PCM", null)
            return false
        }

        val floatFormat = asFloatFormat(format, outputFormat)
        processedFormat = floatFormat
        outputChannelCount = outputFormat.channelCount
        val mixEngine = autoMixEngine
        if (autoMixEnabled && autoMixActive && mixEngine?.isAvailable == true &&
            outputChannelCount == 2 && outputFormat.sampleRate in 8_000..48_000 && outputFormat.sampleRate != lastAutoMixSampleRateHz &&
            mixEngine.state == AutoMixState.IDLE
        ) {
            runCatching { mixEngine.configure(outputFormat.sampleRate) }
            lastAutoMixSampleRateHz = outputFormat.sampleRate
        }
        try {
            processor.flush()
        } catch (error: Exception) {
            disableNativePath("Native DSP activation failed", error)
            return false
        } catch (error: LinkageError) {
            disableNativePath("Native DSP activation linkage failed", error)
            return false
        }

        val allowFloatAudioTrack = !floatOutputDisabled && !needsTimeStretch
        if (allowFloatAudioTrack &&
            enhancedDelegate.getFormatSupport(floatFormat) != AudioSink.SINK_FORMAT_UNSUPPORTED
        ) {
            try {
                enhancedDelegate.configure(floatFormat, 0, outputChannels)
                if (activeDelegate !== enhancedDelegate) safeFlush(fallbackDelegate)
                activeDelegate = enhancedDelegate
                processingActive = true
                configureUsbOutput(floatFormat, C.ENCODING_PCM_FLOAT, outputChannels)
                lastGainBuffer = null
                syncDelegateVolume()
                notifyPlatformEffectsRequired(false)
                if (playing) enhancedDelegate.play()
                Log.i(
                    TAG,
                    "Native DSP active input=${format.channelCount}ch/${format.pcmEncoding} " +
                        "output=${outputFormat.channelCount}ch Float32 AudioTrack",
                )
                return true
            } catch (error: Exception) {
                disableFloatOutput("Float32 AudioTrack configuration failed", error)
            } catch (error: LinkageError) {
                disableFloatOutput("Float32 AudioTrack configuration linkage failed", error)
            }
        }

        return try {
            // Float output is deliberately fed into a float-disabled sink.
            // Media3's ToInt16PcmAudioProcessor performs the final conversion,
            // while all native DSP remains 32-bit floating point.
            fallbackDelegate.setPlaybackParameters(requestedPlayback)
            fallbackDelegate.configure(floatFormat, 0, outputChannels)
            if (activeDelegate !== fallbackDelegate) safeFlush(enhancedDelegate)
            activeDelegate = fallbackDelegate
            processingActive = true
            configureUsbOutput(floatFormat, C.ENCODING_PCM_16BIT, outputChannels)
            lastGainBuffer = null
            syncDelegateVolume()
            notifyPlatformEffectsRequired(false)
            if (playing) fallbackDelegate.play()
            Log.i(
                TAG,
                "Native DSP active input=${format.channelCount}ch/${format.pcmEncoding} " +
                    "output=${outputFormat.channelCount}ch PCM16 AudioTrack compatibility output",
            )
            true
        } catch (error: Exception) {
            disableNativePath("Processed PCM16 compatibility configuration failed", error)
            false
        } catch (error: LinkageError) {
            disableNativePath("Processed PCM16 compatibility linkage failed", error)
            false
        }
    }

    private fun configureFallback(
        format: Format,
        specifiedBufferSize: Int,
        outputChannels: IntArray?,
    ) {
        processingActive = false
        clearPending()
        clearEndOfStream()
        processedFormat = null
        safeResetProcessor()
        fallbackDelegate.configure(format, specifiedBufferSize, outputChannels)
        if (activeDelegate !== fallbackDelegate) safeFlush(enhancedDelegate)
        activeDelegate = fallbackDelegate
        // Request the mixer format actually sent to AudioTrack (the source
        // encoding here), not a hardcoded PCM16 that can never match a
        // 24-bit direct stream on read-back.
        configureUsbOutput(format, format.pcmEncoding, outputChannels)
        lastGainBuffer = null
        syncDelegateVolume()
        notifyPlatformEffectsRequired(true)
        if (playing) fallbackDelegate.play()
    }

    override fun play() {
        playing = true
        if (usbExclusive) {
            exclusiveUsb?.setPaused(false)
            return
        }
        if (!processingActive) {
            activeDelegate.play()
            return
        }
        try {
            activeDelegate.play()
        } catch (error: Exception) {
            if (!recoverProcessingPath("Processed output play failed", error)) throw error
            activeDelegate.play()
        } catch (error: LinkageError) {
            if (!recoverProcessingPath("Processed output play linkage failed", error)) throw error
            activeDelegate.play()
        }
    }

    override fun handleDiscontinuity() {
        clearPending()
        clearEndOfStream()
        if (usbExclusive) {
            exclusiveBufferQueued = false
            pendingUsbFloat = null
            exclusiveUsb?.handleDiscontinuity()
            return
        }
        if (!processingActive) {
            activeDelegate.handleDiscontinuity()
            return
        }
        try {
            processor.flush()
            activeDelegate.handleDiscontinuity()
        } catch (error: Exception) {
            if (!recoverProcessingPath("Processed discontinuity handling failed", error)) throw error
            activeDelegate.handleDiscontinuity()
        } catch (error: LinkageError) {
            if (!recoverProcessingPath("Processed discontinuity linkage failed", error)) throw error
            activeDelegate.handleDiscontinuity()
        }
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        if (needsTimeStretch && usbExclusive && pendingUsbFloat == null) {
            leaveExclusiveUsb(configureAndroid = true)
        }
        if (pendingOutput == null) {
            maybeAdoptExclusiveUsb()
            if (!selectPlaybackOutput()) return false
        }
        if (pendingOutput == null && !bitPerfectRequested) {
            mixWaveform?.capture(buffer, configuredFormat?.pcmEncoding ?: C.ENCODING_INVALID)
        }
        if (directEqBuffer !== buffer && isDirectEqRoute()) {
            directEq.process(buffer)
            directEqBuffer = buffer
        }
        val consumed = handleRoutedBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        if (consumed) {
            directEqBuffer = null
            lastGainBuffer = null
        }
        return consumed
    }

    private fun isDirectEqRoute(): Boolean = !bitPerfectRequested && when {
        usbExclusive -> !isExclusiveConverting()
        else -> !processingActive
    }

    private fun handleRoutedBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        if (usbExclusive) {
            if (exclusiveUsb?.isPaused() == true) {
                return false
            }
            val ok = if (isExclusiveConverting()) {
                handleExclusiveConvertedBuffer(buffer, presentationTimeUs)
            } else {
                val fmt = configuredFormat
                val gain = exclusiveUsb?.softwareGain() ?: lastVolume
                val needsGain = gain < 1f - 1e-6f && gain >= 0f && buffer.hasRemaining() &&
                    fmt?.sampleMimeType == MimeTypes.AUDIO_RAW
                if (needsGain && fmt != null) {
                    if (lastGainBuffer !== buffer) {
                        scalePcmInPlace(buffer, buffer.position(), buffer.limit(), fmt.pcmEncoding, gain)
                        lastGainBuffer = buffer
                    }
                } else {
                    lastGainBuffer = null
                }
                exclusiveUsb?.write(
                    buffer,
                    presentationTimeUs,
                    isFloatBuffer = fmt?.pcmEncoding == C.ENCODING_PCM_FLOAT,
                ) == true
            }
            if (ok) {
                exclusiveEnded = false
                return true
            }
            if (exclusiveUsb?.isStreamAlive() == true) return false
            if (exclusiveUsb?.restartIfStopped() == true) return false
            exclusiveStartFailed = true
            leaveExclusiveUsb(configureAndroid = true)
        }
        if (!processingActive) {
            return handleDirectPassthrough(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        try {
            return handleProcessedBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        } catch (error: Exception) {
            if (!recoverProcessingPath("Native/processed buffer failed", error)) throw error
        } catch (error: LinkageError) {
            if (!recoverProcessingPath("Native/processed buffer linkage failed", error)) throw error
        }
        if (!processingActive) {
            return fallbackDelegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        return try {
            handleProcessedBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        } catch (retryError: Exception) {
            if (!switchToPlatformFallback("Processed PCM16 retry failed", retryError)) throw retryError
            fallbackDelegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        } catch (retryError: LinkageError) {
            if (!switchToPlatformFallback("Processed PCM16 retry linkage failed", retryError)) throw retryError
            fallbackDelegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
    }

    /**
     * Bit-perfect direct path with workable volume. At unity gain the buffer
     * passes untouched (bit-exact). Below unity — app volume, ducking, fades —
     * samples are scaled in software first, because a granted BIT_PERFECT
     * mixer bypass ignores AudioTrack volume: without this the volume keys
     * would go dead the moment raw output engages. Any scaling is observed
     * via [currentVolume], so the signal-path verdict honestly fails while
     * attenuated and passes again at unity.
     */
    private fun handleDirectPassthrough(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        val gain = lastVolume
        val needsGain = bitPerfectRequested && bitPerfectAtConfigure && hasConfigured &&
            gain < 1f - 1e-6f && gain >= 0f && buffer.hasRemaining()
        if (!needsGain) {
            lastGainBuffer = null
            return activeDelegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        // Media3 retries the SAME buffer object when the delegate partially
        // consumes it. Scale once per buffer identity: re-scaling the tail on
        // retry would compound attenuation.
        if (lastGainBuffer !== buffer) {
            val fmt = configuredFormat
            if (fmt == null || fmt.sampleMimeType != MimeTypes.AUDIO_RAW) {
                return activeDelegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            }
            scalePcmInPlace(buffer, buffer.position(), buffer.limit(), fmt.pcmEncoding, gain)
            lastGainBuffer = buffer
        }
        return activeDelegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    /** Linear gain on interleaved PCM, in place, with proper rounding/clipping. */
    private fun scalePcmInPlace(
        buffer: ByteBuffer,
        startPos: Int,
        endPos: Int,
        media3Encoding: Int,
        gain: Float,
    ) {
        if (buffer.isReadOnly || startPos >= endPos) return
        val safeGain = if (gain.isFinite()) gain.coerceIn(0f, 1f) else 0f
        val originalOrder = buffer.order()
        try {
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            if (safeGain <= 0f) {
                var pos = startPos
                while (pos + 8 <= endPos) {
                    buffer.putLong(pos, 0L)
                    pos += 8
                }
                while (pos < endPos) {
                    buffer.put(pos, 0.toByte())
                    pos++
                }
                return
            }

            when (media3Encoding) {
                C.ENCODING_PCM_16BIT -> {
                    val gainDouble = safeGain.toDouble()
                    var pos = startPos
                    while (pos + 1 < endPos) {
                        val sample = buffer.getShort(pos).toInt()
                        val scaled = Math.round(sample * gainDouble).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        buffer.putShort(pos, scaled.toShort())
                        pos += 2
                    }
                }
                C.ENCODING_PCM_24BIT -> {
                    val gainDouble = safeGain.toDouble()
                    var pos = startPos
                    while (pos + 2 < endPos) {
                        val b1 = buffer.get(pos).toInt() and 0xFF
                        val b2 = buffer.get(pos + 1).toInt() and 0xFF
                        val b3 = buffer.get(pos + 2).toInt()
                        val sample = (b1 or (b2 shl 8) or (b3 shl 16))
                        val scaled = Math.round(sample * gainDouble).toInt()
                            .coerceIn(-8388608, 8388607)
                        buffer.put(pos, scaled.toByte())
                        buffer.put(pos + 1, (scaled shr 8).toByte())
                        buffer.put(pos + 2, (scaled shr 16).toByte())
                        pos += 3
                    }
                }
                C.ENCODING_PCM_32BIT -> {
                    val gainDouble = safeGain.toDouble()
                    var pos = startPos
                    while (pos + 3 < endPos) {
                        val sample = buffer.getInt(pos)
                        val scaled = Math.round(sample * gainDouble)
                            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                        buffer.putInt(pos, scaled.toInt())
                        pos += 4
                    }
                }
                C.ENCODING_PCM_FLOAT -> {
                    var pos = startPos
                    while (pos + 3 < endPos) {
                        val sample = buffer.getFloat(pos)
                        val scaled = if (sample.isFinite()) (sample * safeGain).coerceIn(-1f, 1f) else 0f
                        buffer.putFloat(pos, scaled)
                        pos += 4
                    }
                }
                else -> Unit
            }
        } finally {
            buffer.order(originalOrder)
        }
    }

    private fun handleProcessedBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        if (pendingOutput == null) {
            if (!buffer.hasRemaining()) return true
            processor.queueInput(buffer.duplicate())
            pendingInputLimit = buffer.limit()
            val output = processor.getOutput()
            pendingOutput = output
            standbyReadPosition = output.position()
            pendingPresentationTimeUs = presentationTimeUs
            pendingAccessUnitCount = encodedAccessUnitCount
            pendingOutputFrameCount = output.remaining() /
                (Float.SIZE_BYTES * outputChannelCount)

            // Deck A (Master): mixes in Deck B if autoMixActive is true
            if (autoMixActive && isAutoMixPathReady() && output.isDirect) {
                val frames = output.remaining() / (Float.SIZE_BYTES * outputChannelCount)
                if (frames > 0) {
                    autoMixEngine?.process(output, frames)
                }
            }
        }

        val output = pendingOutput ?: return true
        val consumedByDelegate = !output.hasRemaining() || activeDelegate.handleBuffer(
            output,
            pendingPresentationTimeUs,
            pendingAccessUnitCount,
        )
        if (feedsStandbyMixer()) {
            // AudioTrack and the mixer accept data independently. Keep the AudioTrack
            // position monotonic and retry only the mixer's unread, clocked frames.
            if (standbyReadPosition < output.position()) {
                val accepted = output.duplicate().order(output.order())
                accepted.position(standbyReadPosition)
                accepted.limit(output.position())
                routeStandbyDeckBPcm(accepted)
                standbyReadPosition = accepted.position()
                if (consumedByDelegate && accepted.hasRemaining()) return false
            }
        } else {
            standbyReadPosition = output.position()
        }
        if (!consumedByDelegate || output.hasRemaining()) return false

        val outRate = processor.nativeOutputSampleRate.coerceAtLeast(1)
        nextOutputPresentationTimeUs = pendingPresentationTimeUs +
            pendingOutputFrameCount * MICROS_PER_SECOND / outRate
        if (buffer.position() < pendingInputLimit) {
            buffer.position(pendingInputLimit)
        }
        clearPending()
        return true
    }

    private var standbyScratchDirectBuffer: ByteBuffer? = null

    private fun getOrAllocateScratchDirectBuffer(requiredBytes: Int): ByteBuffer {
        val current = standbyScratchDirectBuffer
        if (current == null || current.capacity() < requiredBytes) {
            val allocated = ByteBuffer.allocateDirect(requiredBytes.coerceAtLeast(4096 * Float.SIZE_BYTES * 2))
                .order(ByteOrder.LITTLE_ENDIAN)
            standbyScratchDirectBuffer = allocated
            return allocated
        }
        return current
    }

    private fun routeStandbyDeckBPcm(output: ByteBuffer): Int {
        if (!autoMixEnabled || !output.hasRemaining()) return 0
        val engine = autoMixEngine ?: return 0

        val inChannelCount = outputChannelCount
        val directBuffer: ByteBuffer
        val frames: Int

        if (inChannelCount == 1) {
            val monoBytesPerFrame = Float.SIZE_BYTES
            frames = output.remaining() / monoBytesPerFrame
            if (frames <= 0) return 0

            val requiredBytes = frames * Float.SIZE_BYTES * 2
            val scratch = getOrAllocateScratchDirectBuffer(requiredBytes)
            scratch.clear()

            val origPos = output.position()
            val origOrder = output.order()
            output.order(ByteOrder.LITTLE_ENDIAN)
            for (f in 0 until frames) {
                val sample = output.getFloat(origPos + f * monoBytesPerFrame)
                scratch.putFloat(sample)
                scratch.putFloat(sample)
            }
            output.order(origOrder)
            scratch.flip()
            directBuffer = scratch
        } else if (inChannelCount == 2 && !output.isDirect) {
            val bytesPerFrame = Float.SIZE_BYTES * 2
            frames = output.remaining() / bytesPerFrame
            if (frames <= 0) return 0

            val requiredBytes = frames * bytesPerFrame
            val scratch = getOrAllocateScratchDirectBuffer(requiredBytes)
            scratch.clear()
            val slice = output.duplicate()
            scratch.put(slice)
            scratch.flip()
            directBuffer = scratch
        } else if (inChannelCount == 2 && output.isDirect) {
            val bytesPerFrame = Float.SIZE_BYTES * 2
            frames = output.remaining() / bytesPerFrame
            if (frames <= 0) return 0
            directBuffer = output
        } else {
            Log.w(TAG, "Standby Deck B received unsupported channel count: $inChannelCount")
            return 0
        }

        val written = engine.writeDeckBPcm(directBuffer, frames)
        val validFrames = written.coerceIn(0, frames)

        if (validFrames > 0) {
            val inputBytesPerFrame = Float.SIZE_BYTES * inChannelCount
            output.position(output.position() + validFrames * inputBytesPerFrame)
        }
        return validFrames
    }

    private fun feedsStandbyMixer(): Boolean =
        !autoMixActive && autoMixEnabled && outputChannelCount in 1..2 &&
            currentOutputSampleRateHz() in 8_000..48_000 && autoMixEngine?.isAvailable == true

    override fun playToEndOfStream() {
        if (usbExclusive) {
            if (exclusiveEnded) return
            if (exclusiveConvertSourceHz > 0 && !drainExclusiveConverterTail()) return
            exclusiveEnded = true
            return
        }
        if (!processingActive) {
            activeDelegate.playToEndOfStream()
            return
        }
        try {
            if (!endOfStreamQueued) {
                processor.queueEndOfStream()
                endOfStreamOutput = processor.getOutput()
                endOfStreamQueued = true
            }
            val tail = endOfStreamOutput
            if (tail?.hasRemaining() == true) {
                if (!feedsStandbyMixer()) {
                    activeDelegate.handleBuffer(tail, nextOutputPresentationTimeUs, 1)
                    if (tail.hasRemaining()) return
                } else {
                    routeStandbyDeckBPcm(tail)
                    if (tail.hasRemaining()) return
                }
            }
            activeDelegate.playToEndOfStream()
        } catch (error: Exception) {
            if (!recoverProcessingPath("Processed end-of-stream failed", error)) throw error
            activeDelegate.playToEndOfStream()
        } catch (error: LinkageError) {
            if (!recoverProcessingPath("Processed end-of-stream linkage failed", error)) throw error
            activeDelegate.playToEndOfStream()
        }
    }

    override fun isEnded(): Boolean =
        if (usbExclusive) {
            exclusiveEnded && exclusiveUsb?.hasQueuedWrites() != true
        } else {
            activeDelegate.isEnded() &&
                pendingOutput == null &&
                endOfStreamOutput?.hasRemaining() != true
        }

    override fun hasPendingData(): Boolean =
        if (usbExclusive) {
            if (exclusiveEnded) exclusiveUsb?.hasQueuedWrites() == true
            else exclusiveUsb?.hasPendingData() == true || pendingUsbFloat?.hasRemaining() == true ||
                endOfStreamOutput?.hasRemaining() == true
        } else {
            pendingOutput != null ||
                endOfStreamOutput?.hasRemaining() == true ||
                activeDelegate.hasPendingData()
        }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        requestedPlayback = if (bitPerfectRequested) PlaybackParameters.DEFAULT else playbackParameters
        fallbackDelegate.setPlaybackParameters(requestedPlayback)
    }

    override fun getPlaybackParameters(): PlaybackParameters = requestedPlayback

    // Media3 disables Sonic on its float output. Change only the output sink at
    // a PCM buffer boundary. The native processor, trim and SRC keep their state.
    private fun selectPlaybackOutput(): Boolean {
        if (!processingActive || usbExclusive || bitPerfectRequested) return true
        val format = processedFormat ?: return true
        val wantFloat = !needsTimeStretch && !floatOutputDisabled
        if (wantFloat == (activeDelegate === enhancedDelegate)) return true
        if (wantFloat && enhancedDelegate.getFormatSupport(format) == AudioSink.SINK_FORMAT_UNSUPPORTED) {
            floatOutputDisabled = true
            return true
        }
        // Finish queued audio before changing clocks. Never consume the next
        // input buffer until the previous track has drained.
        if (playing && activeDelegate.hasPendingData()) {
            activeDelegate.playToEndOfStream()
            if (!activeDelegate.isEnded()) return false
        }
        safeFlush(activeDelegate)
        if (wantFloat) {
            try {
                enhancedDelegate.configure(format, 0, configuredOutputChannels)
                activeDelegate = enhancedDelegate
            } catch (failure: Exception) {
                disableFloatOutput("Unable to restore Float32 after time stretch", failure)
            }
        }
        if (!wantFloat || floatOutputDisabled) {
            fallbackDelegate.setPlaybackParameters(requestedPlayback)
            fallbackDelegate.configure(format, 0, configuredOutputChannels)
            activeDelegate = fallbackDelegate
        }
        val floatOutput = activeDelegate === enhancedDelegate
        configureUsbOutput(format, if (floatOutput) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT, configuredOutputChannels)
        syncDelegateVolume()
        if (playing) activeDelegate.play()
        return true
    }

    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {
        // Silence-skipping deletes samples — invisible to the signal-path
        // verdict, so it must be enforced here rather than merely observed.
        val effective = if (bitPerfectRequested && skipSilenceEnabled) {
            Log.w(TAG, "BIT-PERFECT: skip-silence ignored (would remove samples)")
            false
        } else {
            skipSilenceEnabled
        }
        enhancedDelegate.setSkipSilenceEnabled(effective)
        fallbackDelegate.setSkipSilenceEnabled(effective)
    }

    override fun getSkipSilenceEnabled(): Boolean =
        activeDelegate.getSkipSilenceEnabled()

    override fun setAudioAttributes(audioAttributes: AudioAttributes) {
        usbOutput?.setAttributes(audioAttributes.audioAttributesV21.audioAttributes)
        enhancedDelegate.setAudioAttributes(audioAttributes)
        fallbackDelegate.setAudioAttributes(audioAttributes)
    }

    override fun getAudioAttributes(): AudioAttributes? =
        activeDelegate.getAudioAttributes()

    override fun setAudioSessionId(audioSessionId: Int) {
        enhancedDelegate.setAudioSessionId(audioSessionId)
        fallbackDelegate.setAudioSessionId(audioSessionId)
    }

    override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) {
        // Aux sends (reverb etc.) recolor PCM and are invisible to the
        // verdict — never attach them while Bit-Perfect is requested. The app
        // never sets an aux effect, so dropping the call keeps the chain none.
        if (bitPerfectRequested) return
        enhancedDelegate.setAuxEffectInfo(auxEffectInfo)
        fallbackDelegate.setAuxEffectInfo(auxEffectInfo)
    }

    override fun setPreferredDevice(audioDeviceInfo: AudioDeviceInfo?) {
        usbOutput?.setDevice(audioDeviceInfo)
        enhancedDelegate.setPreferredDevice(audioDeviceInfo)
        fallbackDelegate.setPreferredDevice(audioDeviceInfo)
    }

    /**
     * USB-DAC mode: request the track's native rate so the sink opens its
     * AudioTrack without app-side resampling. Null restores default
     * behavior. Takes effect when the sink next configures (next track).
     */
    fun setOutputSampleRateOverride(sampleRateHz: Int?) {
        requestedOutputOverrideHz = sampleRateHz
        runCatching { processor.setOutputSampleRateOverride(sampleRateHz) }
    }

    /**
     * Same-family fallback target the exclusive stream should open at when
     * the DAC lacks the source rate (null = native). Takes effect on the
     * next exclusive configure; cleared automatically when routing pushes
     * null (DAC removed, exclusive off, or rate natively supported).
     */
    fun setExclusiveFallbackRateHz(sampleRateHz: Int?, forSourceHz: Int? = null) {
        val target = sampleRateHz?.takeIf { it > 0 }
        exclusiveFallbackTarget = target?.let { ExclusiveFallbackTarget(it, forSourceHz?.takeIf { s -> s > 0 }) }
    }

    /** Actual rate the sink configured, 0 when unresolved. */
    fun currentOutputSampleRateHz(): Int =
        if (usbExclusive) {
            exclusiveUsb?.currentRateHz() ?: 0
        } else if (processingActive) {
            processedFormat?.sampleRate ?: 0
        } else {
            configuredFormat?.sampleRate ?: 0
        }

    fun syncExclusiveUsb(wanted: Boolean) {
        val wasWanted = exclusiveWanted
        exclusiveWanted = wanted
        if (wanted && !wasWanted) {
            exclusiveStartFailed = false
        } else if (!wanted && usbExclusive) {
            leaveExclusiveUsb(configureAndroid = hasConfigured && configuredFormat != null)
        }
    }

    fun notifyExclusiveUsbMayStart() {
        exclusiveWanted = true
        exclusiveStartFailed = false
    }

    fun setBitPerfectRequested(enabled: Boolean) {
        if (bitPerfectRequested == enabled) return
        bitPerfectRequested = enabled
        usbOutput?.setEnabled(enabled)
        if (enabled) {
            // Push the verdict-invisible modifiers to their neutral state
            // immediately: a mid-track toggle must not leave a previously
            // enabled skip/aux attached until the next configure. (Aux sends
            // are additionally dropped in setAuxEffectInfo while requested.)
            setSkipSilenceEnabled(false)
        }
        Log.i(TAG, "BIT-PERFECT requested=$enabled (takes effect on next configure)")
    }

    fun isPlatformBitPerfectConfigured(): Boolean = usbOutput?.isConfigured() == true

    /**
     * True only when the ACTIVE AudioTrack configuration is the untouched
     * direct path — requested AND configured direct AND still direct (no
     * runtime recovery rerouted through conversion since).
     */
    fun isBitPerfectBypassActive(): Boolean =
        usbExclusive ||
            (bitPerfectRequested && hasConfigured && bitPerfectAtConfigure && !processingActive)

    fun isExclusiveUsbActive(): Boolean = usbExclusive

    /**
     * True when the toggle changed after the active configuration was built
     * (mid-track toggle): the verdict must fail until the next track
     * reconfigures, instead of claiming bypass for pre-toggle audio.
     */
    fun isBitPerfectConfigStale(): Boolean =
        !usbExclusive && hasConfigured && (bitPerfectRequested != bitPerfectAtConfigure)

    private fun tryConfigureExclusiveUsb(format: Format): Boolean {
        if (!exclusiveWanted || exclusiveStartFailed || needsTimeStretch) return false
        val session = exclusiveUsb ?: return false
        if (format.sampleMimeType != MimeTypes.AUDIO_RAW ||
            format.sampleRate <= 0 ||
            format.channelCount !in 1..2 ||
            format.pcmEncoding !in SUPPORTED_ENCODINGS
        ) {
            return false
        }
        // Release AudioTrack before claiming the USB interface. While the
        // mixer still owns the DAC, libusb cannot detach snd-usb-audio and
        // exclusive start fails closed onto the shared 48 kHz track.
        runCatching { enhancedDelegate.pause() }
        runCatching { fallbackDelegate.pause() }
        runCatching { enhancedDelegate.flush() }
        runCatching { fallbackDelegate.flush() }
        // Fallback target: when the DAC descriptor lacks the source rate,
        // open the stream at the supported rate (e.g. 88.2 -> 44.1, 44.1 -> 48 kHz)
        // and convert through native soxr so the DAC receives a supported clock rate.
        val fallbackTarget = resolveExclusiveFallbackHz(format.sampleRate)
        val started = runCatching {
            session.configure(format, fallbackTarget, bitDepthHintProvider?.invoke())
        }.getOrDefault(false)
        if (!started) {
            exclusiveStartFailed = true
            usbExclusive = false
            clearExclusiveConverter()
            if (playing) {
                runCatching { activeDelegate.play() }
            }
            return false
        }
        val negotiatedRate = session.currentRateHz().takeIf { it > 0 && it != format.sampleRate }
            ?: fallbackTarget
        if (negotiatedRate != null) {
            exclusiveFallbackTarget = ExclusiveFallbackTarget(negotiatedRate, format.sampleRate)
            // Fail closed like a failed exclusive start below: an open
            // 44.1 kHz stream fed raw 88.2 kHz bytes is garbage, so tear the
            // half-opened session down and let the flow continue onto the
            // mixer path. Never stall here — the render watchdog would sit
            // on silence.
            if (!setupExclusiveConverter(format, negotiatedRate)) {
                Log.w(TAG, "Exclusive rate fallback conversion unavailable; leaving exclusive USB")
                runCatching { exclusiveUsb?.reset() }
                exclusiveStartFailed = true
                usbExclusive = false
                clearExclusiveConverter()
                if (playing) {
                    runCatching { activeDelegate.play() }
                }
                return false
            }
            Log.i(
                TAG,
                "EXCLUSIVE USB RATE FALLBACK ${format.sampleRate} -> $negotiatedRate Hz " +
                    "(DAC lacks source rate; native soxr conversion, no gold)",
            )
        } else {
            clearExclusiveConverter()
        }
        enterExclusiveUsb()
        processingActive = false
        processedFormat = null
        lastGainBuffer = null
        usbOutput?.setFormat(null)
        activeDelegate = fallbackDelegate
        syncDelegateVolume()
        notifyPlatformEffectsRequired(false)
        Log.i(
            TAG,
            "EXCLUSIVE USB OUTPUT rate=${format.sampleRate} enc=${format.pcmEncoding} " +
                "ch=${format.channelCount} AudioTrack=idle",
        )
        return true
    }

    private fun maybeAdoptExclusiveUsb() {
        if (!exclusiveWanted || usbExclusive || exclusiveStartFailed || !hasConfigured) return
        val format = configuredFormat ?: return
        if (tryConfigureExclusiveUsb(format)) {
            bitPerfectAtConfigure = true
        }
    }

    private fun enterExclusiveUsb() {
        usbExclusive = true
        exclusiveWanted = true
        exclusiveStartFailed = false
        exclusiveEnded = false
    }

    private fun leaveExclusiveUsb(configureAndroid: Boolean) {
        usbExclusive = false
        exclusiveEnded = false
        clearExclusiveConverter()
        runCatching { exclusiveUsb?.reset() }
        if (!configureAndroid) return
        val format = configuredFormat ?: return
        if (bitPerfectRequested &&
            tryConfigureBitPerfectDirect(format, configuredBufferSize, configuredOutputChannels)
        ) {
            bitPerfectAtConfigure = true
            return
        }
        if (!bitPerfectRequested &&
            tryConfigureNativePath(format, configuredOutputChannels)
        ) {
            bitPerfectAtConfigure = false
            return
        }
        configureFallback(format, configuredBufferSize, configuredOutputChannels)
        bitPerfectAtConfigure = false
    }

    /**
     * Builds the native soxr conversion for exclusive rate fallback
     * (source -> target, e.g. 88.2 -> 44.1 kHz). Borrows the shared
     * processor the same way the AudioTrack native path does, then restores
     * that path's output override — the instance keeps the conversion until
     * its next reset/configure, and every path entry rebuilds it anyway.
     */
    private fun setupExclusiveConverter(source: Format, targetHz: Int): Boolean {
        clearExclusiveConverter()
        if (!processor.isAvailable) return false
        return try {
            processor.reset()
            processor.setTrimFrameCount(source.encoderDelay, source.encoderPadding)
            processor.setOutputSampleRateOverride(targetHz)
            val out = processor.configure(AudioProcessor.AudioFormat(source))
            processor.setOutputSampleRateOverride(requestedOutputOverrideHz)
            if (out == AudioProcessor.AudioFormat.NOT_SET || out.sampleRate != targetHz) {
                runCatching { processor.reset() }
                false
            } else {
                processor.flush()
                exclusiveConvertSourceHz = source.sampleRate
                true
            }
        } catch (error: Exception) {
            Log.w(TAG, "Exclusive converter setup failed", error)
            runCatching { processor.reset() }
            runCatching { processor.setOutputSampleRateOverride(requestedOutputOverrideHz) }
            false
        } catch (error: LinkageError) {
            Log.w(TAG, "Exclusive converter setup linkage failed", error)
            runCatching { processor.reset() }
            runCatching { processor.setOutputSampleRateOverride(requestedOutputOverrideHz) }
            false
        }
    }

    private fun clearExclusiveConverter() {
        exclusiveFallbackTarget = null
        exclusiveConvertSourceHz = 0
        exclusiveBufferQueued = false
        pendingUsbFloat = null
    }

    private fun resolveExclusiveFallbackHz(sourceRateHz: Int): Int? {
        val target = exclusiveFallbackTarget ?: return null
        return target.targetHz.takeIf {
            it > 0 && it != sourceRateHz && (target.sourceHz == null || target.sourceHz == sourceRateHz)
        }
    }

    fun isExclusiveConverting(): Boolean {
        val source = configuredFormat ?: return false
        if (!usbExclusive) return false
        val activeUsbRate = exclusiveUsb?.currentRateHz() ?: 0
        if (activeUsbRate > 0 && activeUsbRate != source.sampleRate) return true
        return resolveExclusiveFallbackHz(source.sampleRate) != null
    }

    fun exclusiveSourceSampleRateHz(): Int = configuredFormat?.sampleRate ?: 0

    /**
     * Converted exclusive write: source PCM through native soxr at the
     * fallback rate, straight into the USB queue (Float32, same path float
     * decoder output already takes). Mirrors the pending discipline of
     * [handleProcessedBuffer]: leftovers drain first and new input is only
     * consumed once its output is fully written or stashed — never
     * double-fed on retry.
     */
    private fun handleExclusiveConvertedBuffer(buffer: ByteBuffer, presentationTimeUs: Long): Boolean {
        pendingUsbFloat?.let { pending ->
            if (pending.hasRemaining()) {
                if (!writeConvertedToUsb(pending, pendingUsbPtsUs)) return false
            }
            pendingUsbFloat = null
        }

        val source = configuredFormat ?: return false
        val activeUsbRate = exclusiveUsb?.currentRateHz()?.takeIf { it > 0 && it != source.sampleRate }
        val target = activeUsbRate ?: resolveExclusiveFallbackHz(source.sampleRate) ?: return false

        if (!exclusiveBufferQueued) {
            if (!buffer.hasRemaining()) return true
            if (exclusiveConvertSourceHz != source.sampleRate || processor.nativeOutputSampleRate != target) {
                if (!setupExclusiveConverter(source, target)) return false
            }
            processor.queueInput(buffer.duplicate())
            pendingUsbPtsUs = presentationTimeUs
            exclusiveBufferQueued = true
        }

        val gain = exclusiveUsb?.softwareGain() ?: lastVolume
        var guard = 0
        while (guard++ < 32) {
            val out = processor.getOutput()
            if (out === AudioProcessor.EMPTY_BUFFER || !out.hasRemaining()) break
            if (gain < 1f - 1e-6f && gain >= 0f) {
                scalePcmInPlace(out, out.position(), out.limit(), C.ENCODING_PCM_FLOAT, gain)
            }
            if (!writeConvertedToUsb(out, presentationTimeUs)) {
                pendingUsbFloat = out
                pendingUsbPtsUs = presentationTimeUs
                return false
            }
        }

        buffer.position(buffer.limit())
        exclusiveBufferQueued = false
        return true
    }

    private fun writeConvertedToUsb(output: ByteBuffer, presentationTimeUs: Long): Boolean {
        val session = exclusiveUsb ?: return false
        return session.write(output, presentationTimeUs, isFloatBuffer = true)
    }

    private fun drainExclusiveConverterTail(): Boolean {
        val session = exclusiveUsb ?: return true
        if (!endOfStreamQueued) {
            processor.queueEndOfStream()
            endOfStreamOutput = processor.getOutput()
            endOfStreamQueued = true
            val tail = endOfStreamOutput
            val gain = session.softwareGain()
            if (tail != null && gain >= 0f && gain < 1f) {
                scalePcmInPlace(tail, tail.position(), tail.limit(), C.ENCODING_PCM_FLOAT, gain)
            }
        }
        val tail = endOfStreamOutput ?: return true
        return !tail.hasRemaining() || writeConvertedToUsb(tail, pendingUsbPtsUs) || !session.isStreamAlive()
    }

    private fun configureUsbOutput(format: Format, media3Encoding: Int, channels: IntArray?) {
        if (format.sampleMimeType != MimeTypes.AUDIO_RAW || format.sampleRate <= 0) {
            usbOutput?.setFormat(null)
            return
        }
        val count = channels?.size ?: format.channelCount
        val mask = when (count) {
            1 -> AudioFormat.CHANNEL_OUT_MONO
            2 -> AudioFormat.CHANNEL_OUT_STEREO
            else -> { usbOutput?.setFormat(null); return }
        }
        // Media3 C.ENCODING_* ints are NOT android.media.AudioFormat ints
        // (e.g. Media3 24-bit != Android 24-bit-packed). Passing them through
        // raw builds a wrong mixer request (24-bit source asked as 8-bit),
        // so BIT_PERFECT never matches and the mixer hijacks to 48 kHz.
        val androidEncoding = androidEncodingFor(media3Encoding)
        if (androidEncoding == 0) {
            Log.w(TAG, "BIT-PERFECT mixer request skipped: no Android encoding for Media3 $media3Encoding")
            usbOutput?.setFormat(null)
            return
        }
        val pcm = runCatching {
            AudioFormat.Builder().setSampleRate(format.sampleRate)
                .setEncoding(androidEncoding).setChannelMask(mask).build()
        }.getOrNull()
        usbOutput?.setFormat(pcm)
    }

    /**
     * Maps Media3 PCM encoding to the platform AudioFormat encoding used by
     * AudioTrack and AudioMixerAttributes. Returns 0 when the device cannot
     * represent the source depth directly (caller fails closed).
     */
    private fun androidEncodingFor(media3Encoding: Int): Int = when (media3Encoding) {
        C.ENCODING_PCM_16BIT -> AudioFormat.ENCODING_PCM_16BIT
        C.ENCODING_PCM_24BIT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            AudioFormat.ENCODING_PCM_24BIT_PACKED
        } else {
            0
        }
        C.ENCODING_PCM_32BIT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioFormat.ENCODING_PCM_32BIT
        } else {
            0
        }
        C.ENCODING_PCM_FLOAT -> AudioFormat.ENCODING_PCM_FLOAT
        else -> 0
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        enhancedDelegate.setOutputStreamOffsetUs(outputStreamOffsetUs)
        fallbackDelegate.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun enableTunnelingV21() {
        enhancedDelegate.enableTunnelingV21()
        fallbackDelegate.enableTunnelingV21()
    }

    override fun disableTunneling() {
        enhancedDelegate.disableTunneling()
        fallbackDelegate.disableTunneling()
    }

    override fun setOffloadMode(offloadMode: Int) {
        enhancedDelegate.setOffloadMode(AudioSink.OFFLOAD_MODE_DISABLED)
        fallbackDelegate.setOffloadMode(AudioSink.OFFLOAD_MODE_DISABLED)
    }

    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) {
        enhancedDelegate.setOffloadDelayPadding(delayInFrames, paddingInFrames)
        fallbackDelegate.setOffloadDelayPadding(delayInFrames, paddingInFrames)
    }

    override fun getAudioTrackBufferSizeUs(): Long =
        if (usbExclusive) C.TIME_UNSET else activeDelegate.audioTrackBufferSizeUs

    override fun setVolume(volume: Float) {
        // Recorded: Media3's audio-focus manager scales this on transient
        // duck, bypassing ExoPlayer.getVolume. Bit-perfect verification must
        // observe the gain that actually reaches AudioTrack, not the request.
        val safeVolume = if (volume.isFinite()) volume.coerceIn(0f, 1f) else 0f
        lastVolume = safeVolume
        exclusiveUsb?.setVolume(safeVolume)
        // Exclusive usbdevfs never uses AudioTrack volume. Feature Unit
        // volume (when present) keeps PCM untouched. Mixer BIT_PERFECT
        // ignores AudioTrack volume, so the direct path pins platform gain
        // at unity and scales in software only when exclusive is off.
        val forwarded = if (usbExclusive ||
            (bitPerfectRequested && bitPerfectAtConfigure && !processingActive)
        ) 1f else safeVolume
        enhancedDelegate.setVolume(forwarded)
        fallbackDelegate.setVolume(forwarded)
    }

    /** Last gain reaching the output (1 = unity). */
    fun currentVolume(): Float =
        if (usbExclusive) exclusiveUsb?.softwareGain() ?: lastVolume else lastVolume

    /**
     * Reconciles platform gain after a (re)configure: unity on the direct
     * bypass (software gain in handleDirectPassthrough owns it), otherwise
     * the last requested volume.
     */
    private fun syncDelegateVolume() {
        val safeVolume = if (lastVolume.isFinite()) lastVolume.coerceIn(0f, 1f) else 0f
        val forwarded = if (usbExclusive ||
            (bitPerfectRequested && bitPerfectAtConfigure && !processingActive)
        ) 1f else safeVolume
        runCatching { enhancedDelegate.setVolume(forwarded) }
        runCatching { fallbackDelegate.setVolume(forwarded) }
    }

    override fun pause() {
        playing = false
        if (usbExclusive) {
            // Media3 calls audioSink.pause() whenever the renderer stops for
            // STATE_BUFFERING (e.g. refilling SampleQueue right after a
            // forward seek). Setting exclusiveUsb.setPaused(true) here locks
            // out handleBuffer() pre-fill and cuts off queued post-seek audio.
            // User/focus pause state is driven by playWhenReady in MusicPlayer.
            return
        }
        activeDelegate.pause()
    }

    override fun flush() {
        directEq.reset()
        directEqBuffer = null
        clearPending()
        clearEndOfStream()
        exclusiveEnded = false
        val mixState = autoMixEngine?.state
        if (!autoMixActive && (standbyAutoMixRole || autoMixEnabled) &&
            mixState != AutoMixState.FADING_AUTO &&
            mixState != AutoMixState.FADING_FAST &&
            mixState != AutoMixState.POST_RESTORE &&
            mixState != AutoMixState.SOURCE_STARVED
        ) {
            runCatching { autoMixEngine?.reset() }
        }
        if (usbExclusive) {
            exclusiveBufferQueued = false
            exclusiveUsb?.flush()
            // Drop converter state on seek: stale soxr delay would smear
            // pre-seek audio into the new position. Rebuilt lazily on the
            // next converted buffer.
            pendingUsbFloat = null
            if (exclusiveConvertSourceHz > 0) {
                runCatching { processor.flush() }
            }
            return
        }
        if (processingActive) {
            try {
                processor.flush()
                activeDelegate.flush()
                return
            } catch (error: Exception) {
                if (!recoverProcessingPath("Processed flush failed", error)) throw error
            } catch (error: LinkageError) {
                if (!recoverProcessingPath("Processed flush linkage failed", error)) throw error
            }
        }
        activeDelegate.flush()
    }

    override fun reset() {
        directEq.reset()
        directEqBuffer = null
        val mixState = autoMixEngine?.state
        if (!autoMixActive && (standbyAutoMixRole || autoMixEnabled) &&
            mixState != AutoMixState.FADING_AUTO &&
            mixState != AutoMixState.FADING_FAST &&
            mixState != AutoMixState.POST_RESTORE &&
            mixState != AutoMixState.SOURCE_STARVED
        ) {
            runCatching { autoMixEngine?.reset() }
        }
        standbyScratchDirectBuffer = null
        usbOutput?.setFormat(null)
        if (usbExclusive && exclusiveWanted) {
            exclusiveUsb?.prepareForNextItem()
            exclusiveEnded = false
        } else {
            exclusiveUsb?.reset()
            usbExclusive = false
            exclusiveEnded = false
            exclusiveStartFailed = false
        }
        clearPending()
        clearEndOfStream()
        configuredFormat = null
        configuredBufferSize = 0
        configuredOutputChannels = null
        processedFormat = null
        processingActive = false
        playing = false
        hasConfigured = false
        bitPerfectAtConfigure = usbExclusive
        nativePathDisabled = false
        floatOutputDisabled = false
        clearExclusiveConverter()
        notifyPlatformEffectsRequired(false)
        safeResetProcessor()
        safeReset(enhancedDelegate)
        fallbackDelegate.reset()
        activeDelegate = fallbackDelegate
    }

    override fun release() {
        runCatching { directEq.release() }
        directEqBuffer = null
        standbyScratchDirectBuffer = null
        clearExclusiveConverter()
        usbOutput?.setFormat(null)
        if (usbExclusive) runCatching { exclusiveUsb?.reset() }
        usbExclusive = false
        exclusiveEnded = false
        exclusiveStartFailed = false
        clearPending()
        clearEndOfStream()
        processedFormat = null
        processingActive = false
        playing = false
        hasConfigured = false
        bitPerfectAtConfigure = false
        notifyPlatformEffectsRequired(false)
        safeResetProcessor()
        try {
            enhancedDelegate.release()
        } catch (error: Exception) {
            Log.w(TAG, "Enhanced sink release failed", error)
        } catch (error: LinkageError) {
            Log.w(TAG, "Enhanced sink release linkage failed", error)
        }
        fallbackDelegate.release()
    }

    private fun recoverProcessingPath(reason: String, error: Throwable): Boolean =
        if (activeDelegate === enhancedDelegate && switchToProcessedPcm16(reason, error)) {
            true
        } else {
            switchToPlatformFallback(reason, error)
        }

    private fun switchToProcessedPcm16(reason: String, error: Throwable): Boolean {
        val format = configuredFormat ?: return false
        val floatFormat = processedFormat ?: return false
        disableFloatOutput(reason, error)
        clearPending()
        clearEndOfStream()
        safeFlush(enhancedDelegate)
        return try {
            processor.flush()
            // A runtime output recovery retries the current untouched source
            // buffer, so encoder delay must not be removed a second time.
            processor.beginStream(0, format.encoderPadding)
            fallbackDelegate.flush()
            fallbackDelegate.configure(floatFormat, 0, configuredOutputChannels)
            activeDelegate = fallbackDelegate
            processingActive = true
            bitPerfectAtConfigure = false
            lastGainBuffer = null
            syncDelegateVolume()
            configureUsbOutput(floatFormat, C.ENCODING_PCM_16BIT, configuredOutputChannels)
            notifyPlatformEffectsRequired(false)
            if (playing) fallbackDelegate.play()
            Log.w(TAG, "Recovered with native Float32 DSP and PCM16 AudioTrack output")
            true
        } catch (fallbackError: Exception) {
            Log.w(TAG, "Processed PCM16 recovery failed", fallbackError)
            false
        } catch (fallbackError: LinkageError) {
            Log.w(TAG, "Processed PCM16 recovery linkage failed", fallbackError)
            false
        }
    }

    private fun switchToPlatformFallback(reason: String, error: Throwable): Boolean {
        val format = configuredFormat ?: return false
        disableNativePath(reason, error)
        processingActive = false
        clearPending()
        clearEndOfStream()
        processedFormat = null
        safeResetProcessor()
        safeFlush(enhancedDelegate)
        return try {
            fallbackDelegate.flush()
            fallbackDelegate.configure(
                format,
                configuredBufferSize,
                configuredOutputChannels,
            )
            activeDelegate = fallbackDelegate
            bitPerfectAtConfigure = false
            lastGainBuffer = null
            syncDelegateVolume()
            notifyPlatformEffectsRequired(true)
            configureUsbOutput(format, format.pcmEncoding, configuredOutputChannels)
            if (playing) fallbackDelegate.play()
            true
        } catch (fallbackError: Exception) {
            Log.e(TAG, "PCM16 fallback configuration failed", fallbackError)
            false
        } catch (fallbackError: LinkageError) {
            Log.e(TAG, "PCM16 fallback linkage failed", fallbackError)
            false
        }
    }

    private fun disableFloatOutput(reason: String, error: Throwable) {
        floatOutputDisabled = true
        Log.w(TAG, "$reason; keeping native DSP through PCM16 compatibility output", error)
        PlaybackDiagnostics.counter(PlaybackDiagnostics.nativeFallbacks, TAG, reason)
    }

    private fun disableNativePath(reason: String, error: Throwable?) {
        nativePathDisabled = true
        if (error != null) {
            Log.w(TAG, "$reason; locking this player to conservative platform PCM", error)
        } else {
            Log.w(TAG, "$reason; locking this player to conservative platform PCM")
        }
        PlaybackDiagnostics.counter(PlaybackDiagnostics.nativeFallbacks, TAG, reason)
        safeResetProcessor()
    }

    private fun notifyPlatformEffectsRequired(required: Boolean) {
        try {
            onPlatformEffectsRequired(required)
        } catch (error: Exception) {
            Log.w(TAG, "Platform effect routing notification failed", error)
        } catch (error: LinkageError) {
            Log.w(TAG, "Platform effect routing linkage failed", error)
        }
    }

    private fun safeResetProcessor() {
        try {
            processor.reset()
        } catch (error: Exception) {
            Log.w(TAG, "Native processor reset failed", error)
        } catch (error: LinkageError) {
            Log.w(TAG, "Native processor reset linkage failed", error)
        }
    }

    private fun safeFlush(delegate: DefaultAudioSink) {
        try {
            delegate.flush()
        } catch (error: Exception) {
            Log.w(TAG, "Inactive audio sink flush failed", error)
        } catch (error: LinkageError) {
            Log.w(TAG, "Inactive audio sink flush linkage failed", error)
        }
    }

    private fun safeReset(delegate: DefaultAudioSink) {
        try {
            delegate.reset()
        } catch (error: Exception) {
            Log.w(TAG, "Enhanced audio sink reset failed", error)
        } catch (error: LinkageError) {
            Log.w(TAG, "Enhanced audio sink reset linkage failed", error)
        }
    }

    private fun canProcess(format: Format): Boolean =
        format.sampleMimeType == MimeTypes.AUDIO_RAW &&
            format.sampleRate > 0 &&
            format.channelCount in 1..MAX_DSP_CHANNELS &&
            format.pcmEncoding in SUPPORTED_ENCODINGS

    private fun asFloatProbeFormat(format: Format): Format =
        format.buildUpon()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(processor.outputSampleRateFor(format.sampleRate))
            .setPcmEncoding(C.ENCODING_PCM_FLOAT)
            .setEncoderDelay(0)
            .setEncoderPadding(0)
            .build()

    private fun asFloatFormat(
        format: Format,
        outputFormat: AudioProcessor.AudioFormat,
    ): Format = format.buildUpon()
        .setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setSampleRate(outputFormat.sampleRate)
        .setChannelCount(outputFormat.channelCount)
        .setPcmEncoding(outputFormat.encoding)
        .setEncoderDelay(0)
        .setEncoderPadding(0)
        .build()

    private fun clearPending() {
        pendingInputLimit = 0
        pendingOutput = null
        lastGainBuffer = null
        pendingPresentationTimeUs = 0L
        pendingAccessUnitCount = 0
        pendingOutputFrameCount = 0
    }

    private fun clearEndOfStream() {
        endOfStreamQueued = false
        endOfStreamOutput = null
        nextOutputPresentationTimeUs = 0L
    }

    private companion object {
        const val TAG = "NativeAudioSink"
        const val MICROS_PER_SECOND = 1_000_000L
        const val MAX_DSP_CHANNELS = 12
        val SUPPORTED_ENCODINGS = setOf(
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT,
        )
    }
}
