package com.neonsong.app.playback

import com.neonsong.app.data.local.EQ_BAND_FREQS_HZ
import com.neonsong.app.data.local.EQ_MAX_GAIN_DB
import com.neonsong.app.data.local.EqualizerPresets
import com.neonsong.app.data.local.EqualizerSettings
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SpatialTone
import com.neonsong.app.data.autoeq.PeqMath
import com.neonsong.app.data.autoeq.PeqSettings
import com.neonsong.app.data.local.ExternalEffect
import java.io.Closeable
import kotlin.math.log10
import kotlin.math.roundToInt

/** Broadcasts must never be able to request the system mix. */
internal class OtherAppSessions(private val ownPackage: String) {
    private val owners = linkedMapOf<Int, String>()

    fun clear() = owners.clear()

    fun update(id: Int, owner: String?, open: Boolean): Map<Int, String>? {
        if (id <= 0 || owner.isNullOrBlank() || owner.length > 255 || owner == ownPackage) return null
        val previous = owners[id]
        if (open) {
            if (previous != null) return null
            // Some players disappear without sending CLOSE. Bound the number of AudioFX handles.
            if (owners.size >= 8) owners.remove(owners.keys.first())
            owners[id] = owner
        } else {
            if (previous != owner) return null
            owners.remove(id)
        }
        return owners.toMap()
    }
}

internal enum class EffectStatus { UNAVAILABLE, TONE_ONLY, SPATIAL_ONLY, ACTIVE }

/** A player may stop one AudioTrack a moment before it starts its successor. */
internal class TrackGap {
    private var stoppedAt: Long? = null
    var active = false
        private set
    val holding get() = stoppedAt != null

    fun sample(playing: Boolean, normalMode: Boolean, nowMs: Long): Long? {
        if (!normalMode || playing || !active) {
            active = normalMode && playing
            stoppedAt = null
            return null
        }
        val since = stoppedAt ?: nowMs.also { stoppedAt = it }
        val remaining = 850L - (nowMs - since)
        if (remaining > 0) return remaining
        active = false
        stoppedAt = null
        return null
    }
}

internal fun interpolateExternalCurve(start: List<Float>, end: List<Float>, ratio: Float): List<Float> {
    val t = ratio.coerceIn(0f, 1f)
    if (t == 1f) return end
    return end.mapIndexed { index, target ->
        val from = start.getOrNull(index) ?: 0f
        from + (target - from) * t
    }
}

internal interface SessionProcessor : Closeable {
    val owner: String
    fun applyProfile(profile: OtherAppProfile): EffectStatus
}

/** Only the service collector owns these handles. Never share them with the player. */
internal class OtherAppProcessors(
    private val create: (Int, String) -> SessionProcessor,
) : Closeable {
    private val effects = mutableMapOf<Int, SessionProcessor>()

    fun update(profile: OtherAppProfile, owners: Map<Int, String>): List<EffectStatus> {
        if (profile.gainsDb == null && profile.spatialStrength == null) {
            close()
            return emptyList()
        }
        effects.keys.toList().forEach { id ->
            if (effects[id]?.owner != owners[id]) effects.remove(id)?.close()
        }
        return owners.map { (id, owner) ->
            val result = runCatching {
                effects.getOrPut(id) { create(id, owner) }.applyProfile(profile)
            }.getOrDefault(EffectStatus.UNAVAILABLE)
            if (result == EffectStatus.UNAVAILABLE) effects.remove(id)?.close()
            result
        }
    }

    override fun close() {
        effects.values.forEach { it.close() }
        effects.clear()
    }
}

enum class ExternalRoute { OFF, IDLE, NEON, BYPASSED, WAITING, SHARED, SESSION, RETRY }
enum class DeviceSpatial { UNKNOWN, UNAVAILABLE, OFF, ENABLED }

/** A control readback. No player PCM or proprietary source metadata is exposed by AudioFX. */
data class ExternalSoundHealth(
    val route: ExternalRoute = ExternalRoute.OFF,
    val requested: Set<ExternalEffect> = emptySet(),
    val applied: Set<ExternalEffect> = emptySet(),
    val unavailable: Set<ExternalEffect> = emptySet(),
    val curve: List<Float> = emptyList(),
    val systemSpatial: DeviceSpatial = DeviceSpatial.UNKNOWN,
    val routeRateHz: Int? = null,
    val sessions: Int = 0,
    val partial: Boolean = false,
    val betweenTracks: Boolean = false,
) {
    val peakDb: Float get() = curve.maxOrNull()?.coerceAtLeast(0f) ?: 0f
    val trimDb: Float get() = externalTrimDb(peakDb)
    val connected: Boolean get() = route == ExternalRoute.SESSION || route == ExternalRoute.SHARED
    val summary: String get() = when (route) {
        ExternalRoute.OFF -> "Effects off"
        ExternalRoute.IDLE -> "Auto-connect on • waiting for music"
        ExternalRoute.NEON -> "Neon playback • external effects paused"
        ExternalRoute.BYPASSED -> "Choose an effect in Live sound"
        ExternalRoute.WAITING -> "Waiting for a compatible app session"
        ExternalRoute.RETRY -> "Output unavailable • retrying"
        ExternalRoute.SHARED, ExternalRoute.SESSION -> {
            val path = if (route == ExternalRoute.SHARED) "Shared EQ" else "App session"
            val names = buildList {
                if (ExternalEffect.EQ in applied) add("EQ")
                if (ExternalEffect.AUTO_EQ in applied) add("AutoEQ")
                if (ExternalEffect.CLARITY in applied) add("Clarity")
                if (ExternalEffect.VOICE in applied) add("Voice")
                if (ExternalEffect.TONE in applied) add("Tone")
                if (ExternalEffect.SPATIAL in applied) add("Spatial")
            }
            when {
                betweenTracks -> "$path • holding connection"
                partial -> "$path • some effects unavailable"
                else -> "$path • ${names.joinToString(" + ")}"
            }
        }
    }
}

internal fun externalTrimDb(peakDb: Float) = (peakDb - 1f).coerceAtLeast(0f)

/** Keep a boost's sign and ordering, but stop stacked treble boosts from
 * turning down the entire mix. Never undo the headphone profile's cuts. */
internal fun protectedGainDb(gain: Float): Float {
    val bounded = gain.takeIf { it.isFinite() }?.coerceIn(-EQ_MAX_GAIN_DB, EQ_MAX_GAIN_DB) ?: 0f
    if (bounded <= 1.5f) return bounded
    val excess = bounded - 1.5f
    return 1.5f + excess / (1f + excess)
}

/** One route at a time. Release a failed session before trying the output mix. */
internal class ExternalAudioRouter(private val processors: OtherAppProcessors) : Closeable {
    private var failedSessions: Map<Int, String>? = null

    fun update(
        profile: OtherAppProfile,
        owners: Map<Int, String>,
        mediaActive: Boolean,
        neonActive: Boolean,
        allowShared: Boolean,
        reconnect: Boolean,
    ): ExternalSoundHealth {
        val base = ExternalSoundHealth(requested = profile.requested, unavailable = profile.unavailable)
        val idle = when {
            neonActive -> ExternalRoute.NEON
            !mediaActive -> ExternalRoute.IDLE
            profile.gainsDb == null && profile.spatialStrength == null -> ExternalRoute.BYPASSED
            else -> null
        }
        if (reconnect || idle != null) close()
        if (idle != null) return base.copy(route = idle)
        val canShare = allowShared && profile.gainsDb != null
        if (failedSessions != owners) failedSessions = null
        if (owners.isNotEmpty() && (!canShare || failedSessions == null)) {
            val results = processors.update(profile, owners)
            if (!canShare || results.any { it != EffectStatus.UNAVAILABLE }) {
                failedSessions = null
                return report(base, profile, results, shared = false)
            }
            failedSessions = owners
        }
        if (!canShare) {
            close()
            return base.copy(route = ExternalRoute.WAITING)
        }
        val results = processors.update(profile.copy(spatialStrength = null), SHARED)
        if (results.all { it == EffectStatus.UNAVAILABLE }) failedSessions = null
        return report(base, profile, results, shared = true)
    }

    private fun report(
        base: ExternalSoundHealth,
        profile: OtherAppProfile,
        results: List<EffectStatus>,
        shared: Boolean,
    ): ExternalSoundHealth {
        val connected = results.count { it != EffectStatus.UNAVAILABLE }
        if (connected == 0) return base.copy(route = ExternalRoute.RETRY)
        val tone = profile.gainsDb != null && results.any { it == EffectStatus.ACTIVE || it == EffectStatus.TONE_ONLY }
        val spatial = !shared && profile.spatialStrength != null &&
            results.any { it == EffectStatus.ACTIVE || it == EffectStatus.SPATIAL_ONLY }
        val active = (profile.requested - profile.unavailable).filterTo(mutableSetOf()) {
            if (it == ExternalEffect.SPATIAL) spatial else tone
        }
        return base.copy(
            route = if (shared) ExternalRoute.SHARED else ExternalRoute.SESSION,
            applied = active,
            curve = if (tone) profile.gainsDb.orEmpty() else emptyList(),
            sessions = if (shared) 0 else connected,
            partial = results.any { it != EffectStatus.ACTIVE },
        )
    }

    override fun close() {
        failedSessions = null
        processors.close()
    }

    private companion object {
        val SHARED = mapOf(0 to "shared-output")
    }
}

internal data class OtherAppProfile(
    val gainsDb: List<Float>?,
    val spatialStrength: Short?,
    val requested: Set<ExternalEffect> = emptySet(),
    val unavailable: Set<ExternalEffect> = emptySet(),
) {
    /** Apply once, before the ramp. The readback uses exactly the curve sent to AudioFX. */
    fun forOutput(): OtherAppProfile =
        if (ExternalEffect.LEVEL_GUARD in requested) copy(gainsDb = gainsDb?.map(::protectedGainDb)) else this

    companion object {
        fun from(
            settings: MiscSettings,
            eq: EqualizerSettings,
            autoEq: PeqSettings? = null,
            autoEnabled: Boolean = autoEq != null,
        ): OtherAppProfile {
            val defaults = setOfNotNull(
                ExternalEffect.EQ.takeIf { eq.enabled },
                ExternalEffect.AUTO_EQ.takeIf { autoEnabled },
                ExternalEffect.CLARITY.takeIf { settings.isStudioMasterClarityEnabled },
                ExternalEffect.SPATIAL.takeIf { settings.spatialImmersionEnabled },
                ExternalEffect.TONE.takeIf { settings.spatialImmersionEnabled && settings.spatialTone != SpatialTone.FLAT },
                ExternalEffect.LEVEL_GUARD,
            )
            val requested = ExternalEffect.entries.filterTo(mutableSetOf()) {
                settings.externalEffectOverrides[it] ?: (it in defaults)
            }
            val unavailable = mutableSetOf<ExternalEffect>()
            val spatial = ExternalEffect.SPATIAL in requested
            val tone = if (ExternalEffect.TONE in requested) settings.spatialTone else SpatialTone.FLAT
            if (tone == SpatialTone.FLAT && ExternalEffect.TONE in requested) unavailable += ExternalEffect.TONE
            val useEq = ExternalEffect.EQ in requested
            val clarity = ExternalEffect.CLARITY in requested
            val voice = ExternalEffect.VOICE in requested
            val trims = ClarityPresets.fromIndex(settings.clarityPreset).trimsDb
            val correction = autoEq?.takeIf { ExternalEffect.AUTO_EQ in requested && !it.isFlat }
            if (correction == null && ExternalEffect.AUTO_EQ in requested) unavailable += ExternalEffect.AUTO_EQ
            val gains = if (useEq || clarity || voice || tone != SpatialTone.FLAT || correction != null) {
                EQ_BAND_FREQS_HZ.mapIndexed { i, hz ->
                    val user = if (useEq) eq.gainsDb.getOrNull(i)?.takeIf { it.isFinite() } ?: 0f else 0f
                    val studio = if (clarity) {
                        EqualizerPresets.STUDIO_MASTER.gainsDb[i] + when (hz) {
                            in 40..100 -> trims[1]
                            in 2500..4000 -> trims[4]
                            in 10000..20000 -> trims[5]
                            else -> 0f
                        }
                    } else 0f
                    val shelf = when {
                        hz <= 220 -> tone.bass
                        hz >= 4000 -> tone.treble
                        else -> 0f
                    }
                    val headphone = correction?.let {
                        (it.preampDb + PeqMath.filtersDb(it.filters, hz.toDouble()))
                            .takeIf { value -> value.isFinite() }?.toFloat()
                    } ?: 0f
                    // Same presence curve on both ears. No channel subtraction or center extraction.
                    val presence = if (!voice) 0f else when (hz) {
                        in 20..100 -> -0.8f
                        250, 400 -> 0.5f
                        630 -> 0.9f
                        1000, 1600 -> 1.5f
                        2500 -> 1.1f
                        4000 -> 0.4f
                        else -> 0f
                    }
                    (user + studio + headphone + presence + 20f * log10(1f + shelf))
                        .coerceIn(-EQ_MAX_GAIN_DB, EQ_MAX_GAIN_DB)
                }
            } else null
            val strength = if (spatial) {
                (settings.spatialImmersionPreset.strength * 1000).roundToInt().coerceIn(0, 1000).toShort()
            } else null
            return OtherAppProfile(gains, strength, requested, unavailable)
        }
    }
}
