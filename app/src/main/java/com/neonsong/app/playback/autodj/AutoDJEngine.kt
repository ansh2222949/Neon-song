package com.neonsong.app.playback.autodj

import com.neonsong.app.playback.AutoMixCurveType
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.playback.isFlacLikeCodec
import com.neonsong.app.playback.spatialIndicatorLabel
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Result of evaluating two tracks for autonomous AutoDJ mixing.
 */
data class AutoDJTransitionPlan(
    val currentKey: CamelotKey?,
    val nextKey: CamelotKey?,
    val relationship: HarmonicRelationship,
    val harmonicScore: Float,
    val bpmScore: Float,
    val overallScore: Float,
    val recommendedCurve: AutoMixCurveType,
    val transitionDurationMs: Long,
    val description: String,
)

enum class AdaptiveTransitionStyle(val badgeLabel: String) {
    RANDOM_BEATMIX("Random"),
    HARMONIC_BEATMIX("Beatmatch"),
    FADE_OUT_ALIGNED("Fade Blend"),
    COLD_ENDING_PRESERVE("Cold Cut"),
    PHRASE_FADE("Smooth Blend"),
    BYPASS_ALBUM("Gapless Album"),
}

enum class MixFormat(val label: String, val prepareLeadMs: Long, val maxFadeMs: Long = Long.MAX_VALUE) {
    HI_RES("Hi-Res", 20_000L, 5_000L),
    ATMOS("Dolby Atmos", 20_000L, 4_000L),
    MULTICHANNEL("Multichannel", 20_000L, 4_000L),
    LOSSLESS("Lossless", 15_000L),
    OPUS("Opus", 10_000L),
    OTHER("Audio", 10_000L);

    companion object {
        fun detect(codec: String?, mime: String?, rateKHz: Double?, depth: Int?, lossless: Boolean, channels: Int?): MixFormat {
            val spatial = spatialIndicatorLabel(codec)
            return when {
                spatial == "ATMOS" || mime.equals("audio/eac3-joc", true) -> ATMOS
                spatial != null || (channels ?: 0) > 2 -> MULTICHANNEL
                mime.equals("audio/opus", true) || codec?.contains("opus", true) == true -> OPUS
                (rateKHz ?: 0.0) > 48.0 || (depth ?: 0) > 16 || codec?.contains("hi-res", true) == true -> HI_RES
                lossless || isFlacLikeCodec(codec) || mime in setOf("audio/flac", "audio/alac", "audio/raw", "audio/wav") -> LOSSLESS
                else -> OTHER
            }
        }
    }
}

/**
 * Song-aware transition plan combining acoustic intro/outro analysis,
 * harmonic compatibility, synced-lyric vocal protection, and adaptive DSP settings.
 */
data class AdaptiveMixDecision(
    val shouldBypass: Boolean = false,
    val bypassReason: String? = null,
    val cueOutMs: Long = 0L,
    val cueInMs: Long = 0L,
    val overlapMs: Long = 8_000L,
    val curveType: AutoMixCurveType = AutoMixCurveType.EQUAL_POWER,
    val echoEnabled: Boolean = false,
    val beatLocked: Boolean = false,
    val tempoRatio: Float = 1.0f,
    val bpmA: Float? = null,
    val bpmB: Float? = null,
    val bars: Int? = null,
    val keyPair: String? = null,
    val style: AdaptiveTransitionStyle = AdaptiveTransitionStyle.PHRASE_FADE,
    val vocalSafe: Boolean = true,
    val description: String = "Smooth Blend",
) {
    val nativeCurveIndex: Int
        get() = when (curveType) {
            AutoMixCurveType.EQUAL_POWER -> 0
            AutoMixCurveType.SMOOTH_S_CURVE -> 1
            AutoMixCurveType.BASS_SWAP_CLUB -> 2
            AutoMixCurveType.FAST_DROP -> 3
            AutoMixCurveType.LINEAR -> 0
        }
}

/**
 * Production AutoDJ Engine inspired by Mixxx & modern adaptive DJ transition planners.
 *
 * Capabilities:
 * 1. Acoustic intro/outro BeatGrid, downbeat, cold-stop vs fade-out, & FFT Camelot key analysis.
 * 2. Closed-window downbeat + drop cue selection with synced-lyric VocalMixCheck safety.
 * 3. Per-song transition style, curve, bar length, bass-swap, and echo selection.
 * 4. Autonomous harmonic queue reordering & album-sequence gapless preservation.
 */
@Singleton
class AutoDJEngine @Inject constructor() {

    companion object {
        const val DEFAULT_TRANSITION_MS = 10_000L
        const val MIN_TRANSITION_MS = 4_000L
        const val MAX_TRANSITION_MS = 16_000L
        const val OUTRO_TRIGGER_WINDOW_MS = 12_000L
        const val MIN_ADAPTIVE_TRACK_MS = 20_000L

        private const val DEFAULT_BPM = 124f
        private const val MIN_GRID_CONFIDENCE = 0.55f
        private const val MIN_KEY_CONFIDENCE = 0.45f
        private const val MAX_TEMPO_STRETCH = 0.08f
        private const val MAX_INTRO_TRIM_MS = 12_000L
        private const val MAX_OUTRO_TRIM_MS = 20_000L
        private const val AUTO_BEATMIX_MAX_MS = 16_000L
        private const val UNKNOWN_FADE_MS = 7_500L
        private const val VOCAL_CLASH_LIMIT_MS = 3_500L
        private const val MIN_VOCAL_FADE_MS = 2_500L
        private const val MAX_PHRASE_SEARCH_BARS = 4
        private const val MAX_INTRO_SKIP_BARS = 8
        private const val MAX_BEATMIX_CLASH_MS = 1_800.0

        private const val PHRASE_SCORE_CAP = 8.0
        private const val LOST_BAR_COST = 1.4
        private const val SHORTER_PHRASE_COST = 1.8
        private const val CLASH_COST_PER_SEC = 4.0
        private const val CUT_LINE_COST = 6.0
        private const val HIDDEN_ENTRY_COST = 4.0
        private const val SKIPPED_INTRO_BAR_COST = 0.75

        private val CAMELOT_CODE_REGEX = Regex("(?i)\\b(1[0-2]|[1-9])([ab])\\b")
        private val BRACKET_KEY_REGEX =
            Regex("(?i)[\\(\\[]([A-G][#b♯♭]?(?:\\s*(?:maj|major|min|minor|m))?)[\\)\\]]")
        private val BPM_REGEX = Regex("(?i)(?:\\b(\\d{2,3})\\s*bpm\\b|\\bbpm\\s*(\\d{2,3})\\b)")
    }

    /**
     * Evaluates harmonic and rhythmic compatibility between current track and incoming track.
     */
    fun planTransition(
        current: PlayableTrack,
        incoming: PlayableTrack,
        preferredCurve: AutoMixCurveType = AutoMixCurveType.EQUAL_POWER,
        bpmAOverride: Float? = null,
        bpmBOverride: Float? = null,
    ): AutoDJTransitionPlan {
        val keyA = extractKey(current)
        val keyB = extractKey(incoming)

        val harmonicResult = HarmonicMixing.evaluate(keyA, keyB)
        val harmonicScore = harmonicResult?.compatibilityScore ?: 0.75f
        val relationship = harmonicResult?.relationship ?: HarmonicRelationship.ADJACENT_FIFTH

        val bpmA = bpmAOverride?.takeIf { it.isFinite() && it in 50f..220f } ?: estimateBpm(current)
        val bpmB = bpmBOverride?.takeIf { it.isFinite() && it in 50f..220f } ?: estimateBpm(incoming)
        val bpmScore = HarmonicMixing.evaluateBpmAlignment(bpmA, bpmB)

        val overallScore = (harmonicScore * 0.65f) + (bpmScore * 0.35f)

        val recommendedCurve = when {
            preferredCurve != AutoMixCurveType.EQUAL_POWER -> preferredCurve
            harmonicResult == null -> if (bpmScore < 0.5f) AutoMixCurveType.FAST_DROP else AutoMixCurveType.EQUAL_POWER
            relationship == HarmonicRelationship.EXACT_MATCH || relationship == HarmonicRelationship.RELATIVE ->
                AutoMixCurveType.SMOOTH_S_CURVE
            relationship == HarmonicRelationship.ENERGY_BOOST ->
                AutoMixCurveType.BASS_SWAP_CLUB
            relationship == HarmonicRelationship.DISSONANT || bpmScore < 0.5f ->
                AutoMixCurveType.FAST_DROP
            else -> AutoMixCurveType.EQUAL_POWER
        }

        val transitionDurationMs = (
            if (harmonicResult == null) {
                DEFAULT_TRANSITION_MS
            } else {
                when (relationship) {
                    HarmonicRelationship.EXACT_MATCH,
                    HarmonicRelationship.RELATIVE -> 12_000L
                    HarmonicRelationship.ADJACENT_FIFTH -> 10_000L
                    HarmonicRelationship.ENERGY_BOOST,
                    HarmonicRelationship.SEMITONE_MODULATION,
                    HarmonicRelationship.DIAGONAL -> 8_000L
                    HarmonicRelationship.DISSONANT -> 5_000L
                }
            }
            ).coerceIn(MIN_TRANSITION_MS, MAX_TRANSITION_MS)

        val description = if (keyA != null && keyB != null) {
            "${relationship.description} (${keyA.code} \u2192 ${keyB.code})"
        } else {
            "Tempo & Energy Blend"
        }

        return AutoDJTransitionPlan(
            currentKey = keyA,
            nextKey = keyB,
            relationship = relationship,
            harmonicScore = harmonicScore,
            bpmScore = bpmScore,
            overallScore = overallScore,
            recommendedCurve = recommendedCurve,
            transitionDurationMs = transitionDurationMs,
            description = description,
        )
    }

    /**
     * Song-adaptive transition planner that uses analyzed intro/outro acoustics,
     * downbeat/phrase alignment, harmonic key/BPM fit, and synced-lyric safety.
     */
    fun planAdaptiveTransition(
        current: PlayableTrack,
        incoming: PlayableTrack,
        outgoingDurationMs: Long,
        incomingDurationMs: Long,
        outgoingSignature: SongAcousticSignature? = null,
        incomingSignature: SongAcousticSignature? = null,
        preferredCurve: AutoMixCurveType = AutoMixCurveType.EQUAL_POWER,
        preferredBars: Int = 8,
        adaptiveMode: Boolean = true,
        liveDeckABpm: Float? = null,
        userSpeed: Float = 1f,
        userPitch: Float = 1f,
        outgoingFormat: MixFormat = MixFormat.OTHER,
        incomingFormat: MixFormat = MixFormat.OTHER,
        manualOverlapMs: Long? = null,
        randomSearch: RandomBeatSearch? = null,
    ): AdaptiveMixDecision {
        if (outgoingDurationMs in 1L until MIN_ADAPTIVE_TRACK_MS ||
            incomingDurationMs in 1L until MIN_ADAPTIVE_TRACK_MS ||
            outgoingDurationMs <= 0L
        ) {
            return AdaptiveMixDecision(
                shouldBypass = true,
                bypassReason = "Track too short or duration unknown",
                style = AdaptiveTransitionStyle.PHRASE_FADE,
            )
        }
        if (isAlbumSequence(current, incoming)) {
            return AdaptiveMixDecision(
                shouldBypass = true,
                bypassReason = "Gapless album sequence",
                style = AdaptiveTransitionStyle.BYPASS_ALBUM,
                description = "Gapless Album Flow",
            )
        }

        val outro = outgoingSignature?.outro
        val intro = incomingSignature?.intro
        val outEnd = outro?.audibleEndMs
            ?.coerceIn((outgoingDurationMs - MAX_OUTRO_TRIM_MS).coerceAtLeast(0L), outgoingDurationMs)
            ?: outgoingDurationMs
        val inStart = intro?.audibleStartMs?.coerceIn(0L, MAX_INTRO_TRIM_MS) ?: 0L

        val keyA = outro?.camelotCode?.takeIf { outro.keyConfidence >= MIN_KEY_CONFIDENCE }
            ?.let(CamelotKey::fromCode)
            ?: extractKey(current)
        val keyB = intro?.camelotCode?.takeIf { intro.keyConfidence >= MIN_KEY_CONFIDENCE }
            ?.let(CamelotKey::fromCode)
            ?: extractKey(incoming)
        val harmonic = HarmonicMixing.evaluate(keyA, keyB)
        val keyPairLabel = if (keyA != null && keyB != null) "${keyA.code} \u2192 ${keyB.code}" else null

        val maxFadeMs = minOf(outgoingFormat.maxFadeMs, incomingFormat.maxFadeMs)
        val speed = userSpeed.takeIf { it.isFinite() && it > 0f }?.toDouble() ?: 1.0
        val requested = manualOverlapMs?.coerceIn(1_000L, 12_000L)?.let { timerMs ->
            val incomingAvailableMs = if (incomingDurationMs > 0) ((incomingDurationMs - inStart) / speed).toLong() else timerMs
            minOf(timerMs, maxFadeMs, (outgoingDurationMs * 0.4 / speed).toLong(), incomingAvailableMs)
        }
        val canSync = maxFadeMs == Long.MAX_VALUE && userSpeed == 1f && userPitch == 1f
        if (canSync && adaptiveMode && manualOverlapMs == null && randomSearch != null &&
            outgoingSignature != null && incomingSignature != null
        ) {
            randomSearch.plan(outgoingSignature, incomingSignature)?.let { return it }
        }
        if (canSync && outro != null && intro != null) {
            tryBeatMatchPlan(
                outro = outro,
                intro = intro,
                outgoingSignature = outgoingSignature,
                incomingSignature = incomingSignature,
                outgoingDurationMs = outgoingDurationMs,
                outEnd = outEnd,
                inStart = inStart,
                harmonic = harmonic,
                keyPairLabel = keyPairLabel,
                preferredCurve = preferredCurve,
                preferredBars = preferredBars,
                adaptiveMode = adaptiveMode,
                requested = requested,
            )?.let { return it }
        }

        return buildEndingAwareFadePlan(
            current = current,
            incoming = incoming,
            outgoingDurationMs = outgoingDurationMs,
            outro = outro,
            intro = intro,
            outgoingSignature = outgoingSignature,
            incomingSignature = incomingSignature,
            outEnd = outEnd,
            inStart = inStart,
            harmonic = harmonic,
            keyPairLabel = keyPairLabel,
            preferredCurve = preferredCurve,
            preferredBars = preferredBars,
            adaptiveMode = adaptiveMode,
            liveDeckABpm = liveDeckABpm,
            maxFadeMs = maxFadeMs,
            requested = requested,
            playbackSpeed = speed,
        )
    }

    private data class CandidateCue(
        val bars: Int,
        val cueOut: Double,
        val cueIn: Double,
        val overlap: Double,
        val barsBack: Int,
    )

    private data class CueVerdict(
        val totalScore: Double,
        val clashMs: Double,
        val cutsLine: Boolean,
        val vocalsKnown: Boolean,
    )

    private fun tryBeatMatchPlan(
        outro: AudioWindowAnalysis,
        intro: AudioWindowAnalysis,
        outgoingSignature: SongAcousticSignature?,
        incomingSignature: SongAcousticSignature?,
        outgoingDurationMs: Long,
        outEnd: Long,
        inStart: Long,
        harmonic: KeyCompatibilityResult?,
        keyPairLabel: String?,
        preferredCurve: AutoMixCurveType,
        preferredBars: Int,
        adaptiveMode: Boolean,
        requested: Long?,
    ): AdaptiveMixDecision? {
        val outGrid = outro.grid?.takeIf { it.confidence >= MIN_GRID_CONFIDENCE } ?: return null
        val inGrid = intro.grid?.takeIf { it.confidence >= MIN_GRID_CONFIDENCE } ?: return null
        val ratio = matchTempoRatio(outGrid.bpm, inGrid.bpm) ?: return null
        val barMs = outGrid.barMs
        if (!barMs.isFinite() || barMs <= 0.0) return null

        val relationship = harmonic?.relationship
        val tempoDelta = abs(ratio - 1f)
        val coldOutro = outro.ending == EndingStyle.COLD && outro.phrases.none { it.shiftDb < -2f }

        val targetBars = if (!adaptiveMode) {
            preferredBars.coerceIn(4, 16)
        } else {
            when {
                relationship == HarmonicRelationship.DISSONANT -> 4
                coldOutro -> 4
                8 * barMs <= AUTO_BEATMIX_MAX_MS -> 8
                else -> 4
            }
        }

        val strongGroove = outGrid.barConfidence >= 0.35f || inGrid.barConfidence >= 0.35f
        val chosenCurve = if (!adaptiveMode) {
            preferredCurve
        } else {
            when (relationship) {
                HarmonicRelationship.EXACT_MATCH,
                HarmonicRelationship.RELATIVE ->
                    if (strongGroove && tempoDelta <= 0.03f) AutoMixCurveType.EQUAL_POWER else AutoMixCurveType.SMOOTH_S_CURVE
                HarmonicRelationship.ENERGY_BOOST,
                HarmonicRelationship.SEMITONE_MODULATION,
                HarmonicRelationship.DIAGONAL -> AutoMixCurveType.BASS_SWAP_CLUB
                HarmonicRelationship.DISSONANT ->
                    if (tempoDelta > 0.05f) AutoMixCurveType.FAST_DROP else AutoMixCurveType.BASS_SWAP_CLUB
                HarmonicRelationship.ADJACENT_FIFTH, null ->
                    if (strongGroove) AutoMixCurveType.BASS_SWAP_CLUB else AutoMixCurveType.EQUAL_POWER
            }
        }

        val echoEnabled = if (!adaptiveMode) {
            chosenCurve == AutoMixCurveType.BASS_SWAP_CLUB || chosenCurve == AutoMixCurveType.FAST_DROP
        } else {
            relationship == HarmonicRelationship.ENERGY_BOOST ||
                relationship == HarmonicRelationship.DISSONANT ||
                chosenCurve == AutoMixCurveType.BASS_SWAP_CLUB
        }

        val maxBarsAllowed = when {
            relationship == HarmonicRelationship.DISSONANT || coldOutro -> 4
            else -> targetBars
        }

        val lengths = if (requested != null) {
            listOf((requested / barMs).roundToLong().toInt().coerceAtLeast(1) to requested.toDouble())
        } else {
            listOf(16, 8, 4)
                .filter { it <= maxBarsAllowed && it * barMs <= outgoingDurationMs * 0.4 }
                .ifEmpty { listOf(4) }
                .map { it to (it * barMs).coerceIn(MIN_TRANSITION_MS.toDouble(), MAX_TRANSITION_MS.toDouble()) }
        }
        val best = lengths
            .flatMap { (bars, overlap) ->
                val latest = outGrid.downbeatAtOrBefore(outEnd - overlap)
                val cueOuts = (0..MAX_PHRASE_SEARCH_BARS)
                    .map { latest - it * barMs }
                    .filter { it >= outro.startMs && it >= outgoingDurationMs * 0.5 && it + overlap <= outEnd + 200.0 }
                val cueIns = buildCandidateCueIns(inGrid, intro, inStart, overlap * ratio)
                cueIns.flatMap { cueIn ->
                    cueOuts.map { cueOut ->
                        CandidateCue(bars, cueOut, cueIn, overlap, ((latest - cueOut) / barMs).roundToLong().toInt())
                    }
                }
            }
            .map { candidate ->
                candidate to scoreCandidate(
                    candidate = candidate,
                    preferredBars = targetBars,
                    bar = barMs,
                    ratio = ratio,
                    curve = chosenCurve,
                    outro = outro,
                    intro = intro,
                    outgoingSignature = outgoingSignature,
                    incomingSignature = incomingSignature,
                )
            }
            .maxByOrNull { it.second.totalScore }
            ?.takeIf { it.second.clashMs <= MAX_BEATMIX_CLASH_MS }
            ?: return null

        val (chosen, verdict) = best
        val vocalSafe = verdict.vocalsKnown && verdict.clashMs <= 100.0 && !verdict.cutsLine
        val descParts = buildList {
            add("Beatmatch ${outGrid.bpm.roundToInt()} BPM")
            keyPairLabel?.let { add(it) }
            if (chosenCurve == AutoMixCurveType.BASS_SWAP_CLUB) add("160Hz Bass Swap")
            if (echoEnabled) add("Echo")
            if (vocalSafe) add("Vocal-Safe")
        }

        return AdaptiveMixDecision(
            shouldBypass = false,
            cueOutMs = chosen.cueOut.roundToLong().coerceAtLeast(0L),
            cueInMs = chosen.cueIn.roundToLong().coerceAtLeast(0L),
            overlapMs = chosen.overlap.roundToLong(),
            curveType = chosenCurve,
            echoEnabled = echoEnabled,
            beatLocked = true,
            tempoRatio = ratio,
            bpmA = outGrid.bpm,
            bpmB = inGrid.bpm,
            bars = chosen.bars.takeIf { requested == null },
            keyPair = keyPairLabel,
            style = AdaptiveTransitionStyle.HARMONIC_BEATMIX,
            vocalSafe = vocalSafe,
            description = descParts.joinToString(" • "),
        )
    }

    private fun buildCandidateCueIns(
        grid: BeatGrid,
        intro: AudioWindowAnalysis,
        inStart: Long,
        incomingSpan: Double,
    ): List<Double> {
        val first = grid.downbeatAtOrAfter(inStart.toDouble()).coerceAtLeast(inStart.toDouble())
        val latest = first + MAX_INTRO_SKIP_BARS * grid.barMs
        val dropAligned = intro.phrases
            .filter { it.shiftDb > 0f }
            .map { grid.downbeatAtOrBefore(it.ms - incomingSpan + grid.barMs / 4.0) }
            .filter { it in first..latest }
        return (listOf(first) + dropAligned).distinct().filter { it + incomingSpan <= intro.endMs }
    }

    private fun scoreCandidate(
        candidate: CandidateCue,
        preferredBars: Int,
        bar: Double,
        ratio: Float,
        curve: AutoMixCurveType,
        outro: AudioWindowAnalysis,
        intro: AudioWindowAnalysis,
        outgoingSignature: SongAcousticSignature?,
        incomingSignature: SongAcousticSignature?,
    ): CueVerdict {
        val sectionAtStart = outro.phrases
            .filter { abs(it.ms - candidate.cueOut) <= bar / 4.0 }
            .maxOfOrNull { abs(it.shiftDb).toDouble() } ?: 0.0
        val incomingEnd = candidate.cueIn + candidate.overlap * ratio
        val dropAtEnd = intro.phrases
            .filter { it.shiftDb > 0f && abs(it.ms - incomingEnd) <= bar / 4.0 }
            .maxOfOrNull { it.shiftDb.toDouble() } ?: 0.0

        val vocals = VocalMixCheck.evaluate(
            outgoing = outgoingSignature,
            incoming = incomingSignature,
            cueOutMs = candidate.cueOut,
            cueInMs = candidate.cueIn,
            overlapMs = candidate.overlap,
            tempoRatio = ratio,
            curve = curve,
        )

        val total = sectionAtStart.coerceAtMost(PHRASE_SCORE_CAP) +
            dropAtEnd.coerceAtMost(PHRASE_SCORE_CAP) -
            candidate.barsBack * LOST_BAR_COST -
            (preferredBars / candidate.bars.coerceAtLeast(1) - 1) * SHORTER_PHRASE_COST -
            (vocals.clashMs / 1000.0) * CLASH_COST_PER_SEC -
            (if (vocals.cutsLine) CUT_LINE_COST else 0.0) -
            (if (vocals.hidesEntry) HIDDEN_ENTRY_COST else 0.0) -
            ((candidate.cueIn - intro.startMs).coerceAtLeast(0.0) / bar.coerceAtLeast(1.0)) * SKIPPED_INTRO_BAR_COST

        return CueVerdict(total, vocals.clashMs, vocals.cutsLine, vocals.known)
    }

    private fun buildEndingAwareFadePlan(
        current: PlayableTrack,
        incoming: PlayableTrack,
        outgoingDurationMs: Long,
        outro: AudioWindowAnalysis?,
        intro: AudioWindowAnalysis?,
        outgoingSignature: SongAcousticSignature?,
        incomingSignature: SongAcousticSignature?,
        outEnd: Long,
        inStart: Long,
        harmonic: KeyCompatibilityResult?,
        keyPairLabel: String?,
        preferredCurve: AutoMixCurveType,
        preferredBars: Int,
        adaptiveMode: Boolean,
        liveDeckABpm: Float?,
        maxFadeMs: Long,
        requested: Long?,
        playbackSpeed: Double,
    ): AdaptiveMixDecision {
        val bpmA = outro?.grid?.bpm
            ?: liveDeckABpm?.takeIf { it.isFinite() && it in 50f..220f }
            ?: estimateBpmIfPresent(current)
        val bpmB = intro?.grid?.bpm ?: estimateBpmIfPresent(incoming)
        val relationship = harmonic?.relationship

        var style = AdaptiveTransitionStyle.PHRASE_FADE
        var curve = if (adaptiveMode) AutoMixCurveType.EQUAL_POWER else preferredCurve
        var echoEnabled = !adaptiveMode &&
            (preferredCurve == AutoMixCurveType.BASS_SWAP_CLUB || preferredCurve == AutoMixCurveType.FAST_DROP)

        var overlap = when {
            outro == null -> {
                val safeBpm = bpmA ?: DEFAULT_BPM
                val barMs = (4.0 * (60_000.0 / safeBpm)).roundToLong()
                val bars = if (adaptiveMode) {
                    when (relationship) {
                        HarmonicRelationship.DISSONANT -> 4
                        HarmonicRelationship.EXACT_MATCH, HarmonicRelationship.RELATIVE -> 8
                        else -> preferredBars.coerceIn(4, 8)
                    }
                } else {
                    preferredBars.coerceIn(4, 16)
                }
                (bars * barMs).coerceIn(MIN_TRANSITION_MS, if (outro == null && relationship == null) UNKNOWN_FADE_MS else MAX_TRANSITION_MS)
            }
            outro.ending == EndingStyle.COLD -> {
                style = AdaptiveTransitionStyle.COLD_ENDING_PRESERVE
                if (adaptiveMode) {
                    curve = AutoMixCurveType.FAST_DROP
                    echoEnabled = false
                }
                if (intro?.intro == IntroStyle.COLD) 650L else 1_800L
            }
            outro.ending == EndingStyle.FADE_OUT -> {
                style = AdaptiveTransitionStyle.FADE_OUT_ALIGNED
                if (adaptiveMode) {
                    curve = AutoMixCurveType.SMOOTH_S_CURVE
                    echoEnabled = false
                }
                (outEnd - (outro.fadeStartMs ?: outEnd)).coerceIn(5_000L, 12_000L)
            }
            else -> {
                if (adaptiveMode) {
                    when (relationship) {
                        HarmonicRelationship.DISSONANT -> {
                            curve = AutoMixCurveType.FAST_DROP
                            echoEnabled = true
                            4_500L
                        }
                        HarmonicRelationship.ENERGY_BOOST -> {
                            curve = AutoMixCurveType.BASS_SWAP_CLUB
                            echoEnabled = true
                            7_000L
                        }
                        HarmonicRelationship.EXACT_MATCH, HarmonicRelationship.RELATIVE -> {
                            curve = AutoMixCurveType.SMOOTH_S_CURVE
                            echoEnabled = false
                            9_000L
                        }
                        else -> {
                            curve = if (outro.intro == IntroStyle.COLD) AutoMixCurveType.EQUAL_POWER else AutoMixCurveType.SMOOTH_S_CURVE
                            echoEnabled = false
                            7_000L
                        }
                    }
                } else {
                    val safeBpm = bpmA ?: DEFAULT_BPM
                    (preferredBars.coerceIn(4, 16) * (4.0 * 60_000.0 / safeBpm).roundToLong())
                        .coerceIn(MIN_TRANSITION_MS, MAX_TRANSITION_MS)
                }
            }
        }

        if (maxFadeMs != Long.MAX_VALUE) {
            curve = AutoMixCurveType.SMOOTH_S_CURVE
            echoEnabled = false
            overlap = minOf(overlap, maxFadeMs)
        }
        overlap = overlap.coerceAtMost((outgoingDurationMs * 0.4).toLong()).coerceAtLeast(500L)
        // Cue points are media timestamps. A manual timer is elapsed playback time.
        if (requested != null) overlap = (requested * playbackSpeed).roundToLong()
        var cueOut = (outEnd - overlap).coerceAtLeast(0L)

        // Avoid cutting an active outgoing vocal line or burying incoming vocals.
        if (requested == null && style != AdaptiveTransitionStyle.COLD_ENDING_PRESERVE) {
            val finishLine = outgoingSignature?.vocals
                ?.filter { it.startMs < cueOut + (overlap * 3L) / 4L && it.endMs > cueOut }
                ?.maxOfOrNull { it.endMs }
            if (finishLine != null) {
                val adjustedCueOut = minOf(finishLine, outEnd - MIN_VOCAL_FADE_MS).coerceAtLeast(cueOut)
                if (outEnd - adjustedCueOut >= MIN_VOCAL_FADE_MS) {
                    cueOut = adjustedCueOut
                    overlap = outEnd - cueOut
                }
            }

            val firstIncomingLine = incomingSignature?.vocals?.firstOrNull { it.endMs > inStart }?.startMs
            if (firstIncomingLine != null && firstIncomingLine < inStart + overlap / 2L) {
                overlap = maxOf(MIN_VOCAL_FADE_MS, (firstIncomingLine - inStart) * 2L).coerceAtMost(outEnd - cueOut)
                cueOut = outEnd - overlap
            }

            val outVocals = outgoingSignature?.hasVocalsBetween(cueOut, outEnd)
            val inVocals = incomingSignature?.hasVocalsBetween(inStart, inStart + overlap)
            if (outVocals == true && inVocals == true && overlap > VOCAL_CLASH_LIMIT_MS) {
                overlap = VOCAL_CLASH_LIMIT_MS
                cueOut = outEnd - overlap
            }
        }

        val vocalsClear = outgoingSignature?.hasVocalsBetween(cueOut, outEnd) != true ||
            incomingSignature?.hasVocalsBetween(inStart, inStart + overlap) != true

        val descParts = buildList {
            add(style.badgeLabel)
            bpmA?.let { add("${it.roundToInt()} BPM") }
            keyPairLabel?.let { add(it) }
            if (style == AdaptiveTransitionStyle.COLD_ENDING_PRESERVE) add("${overlap}ms")
            else if (curve == AutoMixCurveType.BASS_SWAP_CLUB) add("Bass Swap")
            else if (curve == AutoMixCurveType.SMOOTH_S_CURVE) add("Smooth S")
        }

        return AdaptiveMixDecision(
            shouldBypass = false,
            cueOutMs = cueOut.coerceAtLeast(0L),
            cueInMs = inStart.coerceAtLeast(0L),
            overlapMs = requested ?: overlap.coerceAtLeast(500L),
            curveType = curve,
            echoEnabled = echoEnabled,
            beatLocked = false,
            tempoRatio = 1.0f,
            bpmA = bpmA,
            bpmB = bpmB,
            bars = null,
            keyPair = keyPairLabel,
            style = style,
            vocalSafe = vocalsClear,
            description = descParts.joinToString(" • "),
        )
    }

    private fun isAlbumSequence(outgoing: PlayableTrack, incoming: PlayableTrack): Boolean {
        val album = outgoing.album?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val outNum = outgoing.trackNumber ?: return false
        val inNum = incoming.trackNumber ?: return false
        return album.isNotEmpty() && album == incoming.album?.trim()?.lowercase(Locale.ROOT) && inNum == outNum + 1
    }

    private fun matchTempoRatio(outBpm: Float, inBpm: Float): Float? {
        if (!outBpm.isFinite() || !inBpm.isFinite() || outBpm <= 0f || inBpm <= 0f) return null
        return listOf(0.5f, 1f, 2f)
            .map { factor -> outBpm / (inBpm * factor) }
            .minByOrNull { abs(it - 1f) }
            ?.takeIf { abs(it - 1f) <= MAX_TEMPO_STRETCH }
    }

    /**
     * Determines whether playback has entered the outro cue-point window for crossfade triggering.
     */
    fun shouldTriggerTransition(
        currentPositionMs: Long,
        totalDurationMs: Long,
        transitionWindowMs: Long = OUTRO_TRIGGER_WINDOW_MS,
    ): Boolean {
        if (totalDurationMs <= 0L || currentPositionMs <= 0L) return false
        val remainingMs = totalDurationMs - currentPositionMs
        return remainingMs in 1L..transitionWindowMs
    }

    /**
     * Optimizes upcoming queue order using greedy harmonic pathfinding.
     * Optionally consults analyzed audio [SongAcousticSignature]s when available.
     */
    fun optimizeQueueHarmonically(
        seed: PlayableTrack,
        upcomingQueue: List<PlayableTrack>,
        signatureProvider: (PlayableTrack) -> SongAcousticSignature? = { null },
    ): List<PlayableTrack> {
        if (upcomingQueue.size <= 1) return upcomingQueue

        fun resolveKey(track: PlayableTrack): CamelotKey? {
            val sig = signatureProvider(track)
            val analyzed = (sig?.outro ?: sig?.intro)?.takeIf { it.keyConfidence >= MIN_KEY_CONFIDENCE }
                ?.camelotCode?.let(CamelotKey::fromCode)
            return analyzed ?: extractKey(track)
        }

        fun resolveBpm(track: PlayableTrack): Float {
            val sig = signatureProvider(track)
            val grid = (sig?.intro?.grid?.takeIf { it.confidence >= MIN_GRID_CONFIDENCE }
                ?: sig?.outro?.grid?.takeIf { it.confidence >= MIN_GRID_CONFIDENCE })
            return grid?.bpm ?: estimateBpm(track)
        }

        val count = upcomingQueue.size
        val keys = Array(count) { resolveKey(upcomingQueue[it]) }
        val bpms = FloatArray(count) { resolveBpm(upcomingQueue[it]) }
        val used = BooleanArray(count)

        val sorted = ArrayList<PlayableTrack>(count)
        var currentKey = resolveKey(seed)
        var currentBpm = resolveBpm(seed)

        repeat(count) {
            var bestIdx = -1
            var bestScore = Float.NEGATIVE_INFINITY
            for (i in 0 until count) {
                if (used[i]) continue
                val harmonicScore = HarmonicMixing.evaluate(currentKey, keys[i])?.compatibilityScore ?: 0.75f
                val bpmScore = HarmonicMixing.evaluateBpmAlignment(currentBpm, bpms[i])
                val score = (harmonicScore * 0.65f) + (bpmScore * 0.35f)
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }
            if (bestIdx < 0) return@repeat
            used[bestIdx] = true
            sorted.add(upcomingQueue[bestIdx])
            currentKey = keys[bestIdx]
            currentBpm = bpms[bestIdx]
        }
        return sorted
    }

    fun extractKey(track: PlayableTrack): CamelotKey? {
        val album = track.album.orEmpty()
        val text = if (album.isEmpty()) track.title else "${track.title} $album"
        CAMELOT_CODE_REGEX.find(text)?.let { match ->
            val code = "${match.groupValues[1]}${match.groupValues[2].uppercase(Locale.ROOT)}"
            CamelotKey.fromCode(code)?.let { return it }
        }
        BRACKET_KEY_REGEX.find(text)?.let { match ->
            CamelotKey.parse(match.groupValues[1])?.let { return it }
        }
        return CamelotKey.parse(track.album)
    }

    private fun estimateBpmIfPresent(track: PlayableTrack): Float? {
        val sources = arrayOf(track.title, track.album.orEmpty())
        for (src in sources) {
            if (src.isEmpty()) continue
            val match = BPM_REGEX.find(src) ?: continue
            val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }
            val parsed = raw.toFloatOrNull()
            if (parsed != null && parsed in 50f..220f) return parsed
        }
        return null
    }

    private fun estimateBpm(track: PlayableTrack): Float = estimateBpmIfPresent(track) ?: DEFAULT_BPM
}
