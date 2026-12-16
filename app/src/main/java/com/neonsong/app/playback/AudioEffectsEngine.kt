package com.neonsong.app.playback

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.Format
import com.neonsong.app.data.local.EQ_BAND_FREQS_HZ
import com.neonsong.app.data.local.EQ_MAX_GAIN_DB
import com.neonsong.app.data.local.EqualizerPreferences
import com.neonsong.app.data.local.EqualizerPresets
import com.neonsong.app.data.local.EqualizerSettings
import com.neonsong.app.data.local.SettingsPreferences
import java.io.Closeable
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
/**
 * Last-resort Android AudioFX layer for devices where native decoded-PCM DSP
 * cannot run. It is mutually exclusive with [NativeProcessingAudioSink]: the
 * platform effects are released whenever native Float32 processing is active,
 * preventing doubled EQ, gain, or limiting.
 *
 * Loudness normalization (ReplayGain tags via [LoudnessNormalizer]) is applied
 * here as a uniform tone-stage offset on top of the EQ curve. It stays OFF by
 * default and is bypassed whenever bit-perfect or USB-exclusive output is
 * active. Per-track feed contract for the player (read-only, no player
 * restructuring required): on track change, call [setReplayGainFromFormat]
 * with the new track's ExoPlayer [Format] (or [setReplayGainTags] with tags
 * parsed from file metadata via [LoudnessNormalizer.parseFromMap]); when the
 * direct USB path takes over, call [setUsbExclusiveActive].
 */
@Singleton
class AudioEffectsEngine @Inject constructor(
    equalizerPreferences: EqualizerPreferences,
    settingsPreferences: SettingsPreferences,
    applicationScope: CoroutineScope,
    // Optional so manually constructed standby engines keep compiling without
    // the prefs binding; null simply leaves loudness normalization OFF.
    loudnessPrefs: LoudnessPrefs? = null,
) : Closeable {
    private val effectMutex = Mutex()
    private val applyRequests = Channel<Unit>(Channel.CONFLATED)
    private val jobs = mutableListOf<Job>()

    @Volatile private var requestedSessionId = C.AUDIO_SESSION_ID_UNSET
    @Volatile private var fallbackRequired = false
    @Volatile private var equalizerSettings = EqualizerSettings()
    @Volatile private var previewEqState: Pair<Boolean, FloatArray>? = null
    @Volatile private var studioClarityEnabled = false
    @Volatile private var bitPerfectActive = false
    @Volatile private var usbExclusiveActive = false
    @Volatile private var systemEffectsActive = false
    @Volatile private var loudnessMode: LoudnessMode = LoudnessMode.OFF
    @Volatile private var loudnessPreampDb = 0f
    @Volatile private var replayGainTags: ReplayGainTags? = null

    private var attachedSessionId = C.AUDIO_SESSION_ID_UNSET
    private val tone = PlatformToneEffect()

    init {
        jobs += applicationScope.launch(Dispatchers.Default) {
            for (ignored in applyRequests) {
                effectMutex.withLock { applyInternal() }
            }
        }
        jobs += applicationScope.launch(Dispatchers.Default) {
            equalizerPreferences.settings
                .distinctUntilChanged()
                .collect { settings ->
                    equalizerSettings = settings
                    previewEqState = null
                    requestApply()
                }
        }
        jobs += applicationScope.launch(Dispatchers.Default) {
            settingsPreferences.settings
                .map { it.isStudioMasterClarityEnabled }
                .distinctUntilChanged()
                .collect { enabled ->
                    studioClarityEnabled = enabled
                    requestApply()
                }
        }
        loudnessPrefs?.let { prefs ->
            jobs += applicationScope.launch(Dispatchers.Default) {
                prefs.settings
                    .collect { settings ->
                        loudnessMode = settings.mode
                        loudnessPreampDb = settings.preampDb
                        requestApply()
                    }
            }
        }
    }

    /** Live EQ preview during slider drag before DataStore persistence commits. */
    fun setEqualizerPreview(enabled: Boolean, gainsDb: FloatArray) {
        previewEqState = enabled to gainsDb.copyOf()
        requestApply()
    }

    /** Follows ExoPlayer whenever Android creates or replaces its audio session. */
    fun attach(audioSessionId: Int) {
        requestedSessionId = audioSessionId.takeIf { it > 0 }
            ?: C.AUDIO_SESSION_ID_UNSET
        requestApply()
    }

    /** Enables AudioFX only after both native output tiers have failed. */
    fun setFallbackRequired(required: Boolean) {
        if (fallbackRequired == required) return
        fallbackRequired = required
        requestApply()
    }

    /** Dynamically suppresses AudioFX when Bit-Perfect mode is active on a FLAC/Lossless track. */
    fun setBitPerfectActive(active: Boolean) {
        if (bitPerfectActive == active) return
        bitPerfectActive = active
        requestApply()
    }

    /** System audio-effects mode: the session belongs to external EQ / OEM
     *  Dolby, so the fallback tone effect stands down to a flat feed. */
    fun setSystemEffectsActive(active: Boolean) {
        if (systemEffectsActive == active) return
        systemEffectsActive = active
        requestApply()
    }

    /** Suppresses all processing (including loudness gain) while the direct USB path owns output. */
    fun setUsbExclusiveActive(active: Boolean) {
        if (usbExclusiveActive == active) return
        usbExclusiveActive = active
        requestApply()
    }

    /**
     * Feeds the current track's ReplayGain tags. Intended to be called by the
     * player on track change; passing null clears the correction.
     */
    fun setReplayGainTags(tags: ReplayGainTags?) {
        if (replayGainTags == tags) return
        replayGainTags = tags
        requestApply()
    }
    /**
     * Convenience feed that extracts ReplayGain tags from an ExoPlayer audio
     * [Format]'s container metadata. Safe to call with null or with formats
     * that expose no tags: the correction then falls back to 0 dB.
     */
    fun setReplayGainFromFormat(format: Format?) {
        val parsedTags = LoudnessNormalizer.parseFromFormat(format)
        setReplayGainTags(parsedTags)
    }

    fun detach() {
        requestedSessionId = C.AUDIO_SESSION_ID_UNSET
        fallbackRequired = false
        requestApply()
    }


    override fun close() {
        jobs.forEach(Job::cancel)
        jobs.clear()
        applyRequests.close()
        if (effectMutex.tryLock()) {
            try {
                releaseAllInternal()
                attachedSessionId = C.AUDIO_SESSION_ID_UNSET
            } finally {
                effectMutex.unlock()
            }
        }
    }
    private fun requestApply() {
        applyRequests.trySend(Unit)
    }

    private fun applyInternal() {
        val targetSessionId = requestedSessionId
        if (targetSessionId != attachedSessionId) {
            releaseAllInternal()
            attachedSessionId = targetSessionId
        }
        if (bitPerfectActive || usbExclusiveActive || systemEffectsActive ||
            !fallbackRequired || attachedSessionId == C.AUDIO_SESSION_ID_UNSET
        ) {
            releaseAllInternal()
            return
        }

        val loudnessGainDb = LoudnessNormalizer.gainForTags(
            tags = replayGainTags,
            mode = loudnessMode,
            preampDb = loudnessPreampDb,
            limiterEngaged = false,
        )
        val preview = previewEqState
        val userEqEnabled = preview?.first ?: equalizerSettings.enabled
        val loudnessActive = loudnessMode != LoudnessMode.OFF && loudnessGainDb != 0f
        val needsTone = userEqEnabled || studioClarityEnabled || loudnessActive
        if (needsTone) {
            tone.apply(attachedSessionId, buildCombinedCurve(userEqEnabled, preview?.second, loudnessActive, loudnessGainDb))
        } else {
            releaseAllInternal()
        }
    }

    private fun buildCombinedCurve(
        userEqEnabled: Boolean,
        previewGains: FloatArray?,
        loudnessActive: Boolean,
        loudnessGainDb: Float,
    ): FloatArray =
        FloatArray(EQ_BAND_FREQS_HZ.size) { index ->
            val studioGain = if (studioClarityEnabled) {
                EqualizerPresets.STUDIO_MASTER.gainsDb.getOrElse(index) { 0f }.takeIf { it.isFinite() } ?: 0f
            } else 0f
            val userGain = if (userEqEnabled) {
                val raw = previewGains?.getOrElse(index) { 0f } ?: equalizerSettings.gainsDb.getOrElse(index) { 0f }
                raw.takeIf { it.isFinite() } ?: 0f
            } else 0f
            val combined = studioGain + userGain
            val base = if (combined.isFinite()) combined.coerceIn(-EQ_MAX_GAIN_DB, EQ_MAX_GAIN_DB) else 0f
            if (!loudnessActive || loudnessGainDb == 0f || !loudnessGainDb.isFinite()) {
                base
            } else {
                val total = base + loudnessGainDb
                if (total.isFinite()) {
                    total.coerceIn(-LOUDNESS_STAGE_MAX_GAIN_DB, LOUDNESS_STAGE_MAX_GAIN_DB)
                } else {
                    base
                }
            }
        }

    private fun releaseAllInternal() = tone.close()

    private companion object {
        const val LOUDNESS_STAGE_MAX_GAIN_DB = 15f
    }
}

/** One session per owner. Close before changing the session ID. */
internal class PlatformToneEffect : Closeable {
    private var toneEffect: ToneEffect? = null
    private var lastAppliedCurve: FloatArray? = null

    fun apply(attachedSessionId: Int, gainsDb: FloatArray, sharedOutput: Boolean = false): Boolean {
        require(if (sharedOutput) attachedSessionId == 0 else attachedSessionId > 0)
        var effect = toneEffect
        val existingControl = effect != null && effect.hasControl()
        if (existingControl && lastAppliedCurve?.contentEquals(gainsDb) == true && effect?.isEnabled() == true) return true
        if (!existingControl) {
            releaseToneInternal()
            effect = createToneEffect(attachedSessionId)
            toneEffect = effect
        }
        if (effect?.apply(gainsDb) == true) {
            lastAppliedCurve = gainsDb.copyOf()
            return true
        }

        if (effect is ModernDynamicsEffect) {
            Log.w(TAG, "DynamicsProcessing rejected this device; using legacy Equalizer")
            releaseToneInternal()
            val legacy = LegacyEqualizerEffect.create(attachedSessionId)
            toneEffect = legacy
            if (legacy?.apply(gainsDb) == true) {
                lastAppliedCurve = gainsDb.copyOf()
                return true
            } else {
                Log.w(TAG, "Platform Equalizer is unavailable on this audio route")
                releaseToneInternal()
            }
        } else {
            Log.w(TAG, "Platform Equalizer failed on this audio route")
            releaseToneInternal()
        }
        return false
    }

    private fun createToneEffect(audioSessionId: Int): ToneEffect? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ModernDynamicsEffect.create(audioSessionId)?.let { return it }
        }
        return LegacyEqualizerEffect.create(audioSessionId)
    }

    override fun close() {
        releaseToneInternal()
    }

    private fun releaseToneInternal() {
        toneEffect?.release()
        toneEffect = null
        lastAppliedCurve = null
    }
    private interface ToneEffect {
        fun hasControl(): Boolean
        fun isEnabled(): Boolean
        fun apply(gainsDb: FloatArray): Boolean
        fun release()
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private class ModernDynamicsEffect private constructor(
        private val processor: DynamicsProcessing,
    ) : ToneEffect {
        private var configured = false
        override fun hasControl(): Boolean = runCatching { processor.hasControl() }.getOrDefault(false)
        override fun isEnabled(): Boolean = runCatching { processor.enabled }.getOrDefault(false)

        override fun apply(gainsDb: FloatArray): Boolean = runCatching {
            val headroomDb = calculateHeadroomDb(gainsDb)
            processor.setInputGainAllChannelsTo(headroomDb)
            val preEq = DynamicsProcessing.Eq(true, true, EQ_BAND_FREQS_HZ.size)
            EQ_BAND_FREQS_HZ.forEachIndexed { index, frequency ->
                preEq.setBand(
                    index,
                    DynamicsProcessing.EqBand(true, frequency.toFloat(), gainsDb.getOrElse(index) { 0f }),
                )
            }
            processor.setPreEqAllChannelsTo(preEq)
            if (!configured || !processor.enabled) {
                processor.setLimiterAllChannelsTo(
                    DynamicsProcessing.Limiter(
                        true,
                        true,
                        0,
                        1.0f,
                        120.0f,
                        12.0f,
                        -1.0f,
                        0.0f,
                    ),
                )
                check(processor.setEnabled(true) == AudioEffect.SUCCESS)
                configured = true
            }
            check(processor.hasControl() && processor.enabled)
        }.onFailure { Log.w(TAG, "DynamicsProcessing apply failed", it) }.isSuccess

        override fun release() {
            runCatching { if (processor.hasControl()) processor.setEnabled(false) }
            runCatching { processor.release() }
        }

        companion object {
            fun create(audioSessionId: Int): ModernDynamicsEffect? {
                for (channels in if (audioSessionId == 0) intArrayOf(2) else intArrayOf(12, 2)) {
                    val created = runCatching {
                        val config = DynamicsProcessing.Config.Builder(
                            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                            channels,
                            true,
                            EQ_BAND_FREQS_HZ.size,
                            false, 0,
                            false, 0,
                            true,
                        ).build()
                        ModernDynamicsEffect(DynamicsProcessing(EFFECT_PRIORITY, audioSessionId, config))
                    }.onFailure {
                        Log.w(TAG, "DynamicsProcessing(${channels}ch) creation failed", it)
                    }.getOrNull()
                    if (created != null) return created
                }
                return null
            }
        }
    }

    private class LegacyEqualizerEffect private constructor(
        private val equalizer: Equalizer,
    ) : ToneEffect {
        override fun hasControl(): Boolean = runCatching { equalizer.hasControl() }.getOrDefault(false)
        override fun isEnabled(): Boolean = runCatching { equalizer.enabled }.getOrDefault(false)

        override fun apply(gainsDb: FloatArray): Boolean = runCatching {
            val range = equalizer.bandLevelRange
            val minimumMb = range.first().toInt()
            val maximumMb = range.last().toInt()
            val headroomDb = calculateHeadroomDb(gainsDb)
            for (band in 0 until equalizer.numberOfBands.toInt()) {
                val centerHz = equalizer.getCenterFreq(band.toShort()) / MILLIHERTZ_PER_HZ
                val gainDb = interpolateCurve(centerHz, gainsDb) + headroomDb
                val levelMb = (gainDb * MILLIBELS_PER_DB).roundToInt().coerceIn(minimumMb, maximumMb)
                equalizer.setBandLevel(band.toShort(), levelMb.toShort())
            }
            check(equalizer.setEnabled(true) == AudioEffect.SUCCESS && equalizer.hasControl() && equalizer.enabled)
        }.onFailure { Log.w(TAG, "Legacy Equalizer apply failed", it) }.isSuccess

        override fun release() {
            runCatching { if (equalizer.hasControl()) equalizer.setEnabled(false) }
            runCatching { equalizer.release() }
        }

        companion object {
            fun create(audioSessionId: Int): LegacyEqualizerEffect? = runCatching {
                LegacyEqualizerEffect(Equalizer(EFFECT_PRIORITY, audioSessionId))
            }.onFailure { Log.w(TAG, "Legacy Equalizer creation failed", it) }.getOrNull()
        }
    }

    private companion object {
        const val TAG = "FallbackAudioFX"
        const val EFFECT_PRIORITY = 0
        const val MILLIHERTZ_PER_HZ = 1_000
        const val MILLIBELS_PER_DB = 100f

        val EQ_LOG_FREQS = FloatArray(EQ_BAND_FREQS_HZ.size) { ln(EQ_BAND_FREQS_HZ[it].toFloat()) }

        fun calculateHeadroomDb(gainsDb: FloatArray): Float {
            val maximumBoost = gainsDb.filter { it.isFinite() }.maxOrNull()?.coerceAtLeast(0f) ?: 0f
            return -externalTrimDb(maximumBoost)
        }

        fun interpolateCurve(hz: Int, gainsDb: FloatArray): Float {
            if (gainsDb.size != EQ_BAND_FREQS_HZ.size) return 0f
            if (hz <= EQ_BAND_FREQS_HZ.first()) return gainsDb.first()
            if (hz >= EQ_BAND_FREQS_HZ.last()) return gainsDb.last()
            val logHz = ln(hz.toFloat())
            for (index in 0 until EQ_BAND_FREQS_HZ.lastIndex) {
                if (hz in EQ_BAND_FREQS_HZ[index]..EQ_BAND_FREQS_HZ[index + 1]) {
                    val position = (logHz - EQ_LOG_FREQS[index]) /
                        (EQ_LOG_FREQS[index + 1] - EQ_LOG_FREQS[index])
                    return gainsDb[index] + (gainsDb[index + 1] - gainsDb[index]) * position
                }
            }
            return 0f
        }
    }
}
