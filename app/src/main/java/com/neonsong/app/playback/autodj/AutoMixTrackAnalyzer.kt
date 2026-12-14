package com.neonsong.app.playback.autodj

import com.neonsong.app.playback.AutoMixCurve
import com.neonsong.app.playback.AutoMixCurveType
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Constant-tempo beat & bar grid extracted from an analyzed PCM window.
 * All times are track media milliseconds.
 */
@Serializable
data class BeatGrid(
    val bpm: Float,
    val downbeatMs: Double,
    /** 0..1 beat consistency across window halves. */
    val confidence: Float,
    /** 0..1 clarity of Beat 1 (downbeat) vs beats 2..4 from <150 Hz kick energy. */
    val barConfidence: Float,
) {
    val beatMs: Double get() = 60_000.0 / bpm
    val barMs: Double get() = beatMs * BEATS_PER_BAR

    fun downbeatAtOrAfter(timeMs: Double): Double =
        downbeatMs + ceil((timeMs - downbeatMs) / barMs - 1e-9) * barMs

    fun downbeatAtOrBefore(timeMs: Double): Double =
        downbeatMs + floor((timeMs - downbeatMs) / barMs + 1e-9) * barMs

    companion object {
        const val BEATS_PER_BAR = 4
    }
}

@Serializable
enum class EndingStyle {
    /** Track master fades out steadily: mix can lock onto natural fadeStartMs. */
    FADE_OUT,
    /** Full-energy until a crisp stop: preserve the final hit before switching. */
    COLD,
    /** Decaying ring-out tail or ambiguous ending. */
    NATURAL,
}

@Serializable
enum class IntroStyle {
    /** Immediate downbeat/energy at track start. */
    COLD,
    /** Gradual ambient/percussive build before main groove. */
    BUILD,
}

@Serializable
data class PhraseMark(
    val ms: Long,
    /** > 0: 4-bar energy lift (drop/chorus); < 0: breakdown/outro drop. */
    val shiftDb: Float,
)

@Serializable
data class VocalSpan(
    val startMs: Long,
    val endMs: Long,
)

@Serializable
data class AudioWindowAnalysis(
    val startMs: Long,
    val endMs: Long,
    val grid: BeatGrid?,
    val camelotCode: String?,
    val keyConfidence: Float,
    val audibleStartMs: Long?,
    val audibleEndMs: Long?,
    val ending: EndingStyle,
    val fadeStartMs: Long?,
    val intro: IntroStyle,
    val phrases: List<PhraseMark> = emptyList(),
    /** Window average loudness in dBFS for level-aware blend adjustments. */
    val referenceDb: Float = -14f,
    /** Quantized PCM peaks in 50 ms bins, for a preview before both renderers are running. */
    val peaks: List<Int> = emptyList(),
    /** Attack offset in milliseconds at each beat starting on the first bar. 127 means no attack. */
    val attackOffsetsMs: List<Int> = emptyList(),
)

const val SONG_ANALYSIS_VERSION = 4

@Serializable
data class SongAcousticSignature(
    val version: Int = SONG_ANALYSIS_VERSION,
    val cacheKey: String,
    val durationMs: Long,
    val intro: AudioWindowAnalysis?,
    val outro: AudioWindowAnalysis?,
    /** Synced lyric spans from local/cached lyrics only; null when unknown. */
    val vocals: List<VocalSpan>? = null,
) {
    fun hasVocalsBetween(fromMs: Long, toMs: Long): Boolean? =
        vocals?.any { it.endMs > fromMs && it.startMs < toMs }
}

/**
 * Evaluates whether a planned transition causes vocal clashes, cuts an active
 * lyric line mid-phrase, or buries the incoming vocalist.
 */
internal data class VocalMixCheck(
    val clashMs: Double,
    val cutsLine: Boolean,
    val hidesEntry: Boolean,
    val known: Boolean,
) {
    companion object {
        private const val STEPS = 96
        private const val AUDIBLE_GAIN = 0.35f
        private const val HALF_GAIN = 0.5f

        fun evaluate(
            outgoing: SongAcousticSignature?,
            incoming: SongAcousticSignature?,
            cueOutMs: Double,
            cueInMs: Double,
            overlapMs: Double,
            tempoRatio: Float,
            curve: AutoMixCurveType,
        ): VocalMixCheck {
            val outLines = outgoing?.vocals
            val inLines = incoming?.vocals
            if (overlapMs <= 0.0 || (outLines.isNullOrEmpty() && inLines.isNullOrEmpty())) {
                return VocalMixCheck(0.0, cutsLine = false, hidesEntry = false, known = outLines != null && inLines != null)
            }
            fun isSinging(lines: List<VocalSpan>?, ms: Double): Boolean =
                lines?.any { it.startMs <= ms && ms < it.endMs } == true

            var clash = 0.0
            var outHalfMs: Double? = null
            var inHalfMs: Double? = null
            for (step in 0..STEPS) {
                val p = step.toFloat() / STEPS.toFloat()
                val gains = AutoMixCurve.calculateGains(p, curve)
                val outMs = cueOutMs + p * overlapMs
                val inMs = cueInMs + p * overlapMs * tempoRatio
                if (outHalfMs == null && gains.deckAGain < HALF_GAIN) outHalfMs = outMs
                if (inHalfMs == null && gains.deckBGain >= HALF_GAIN) inHalfMs = inMs
                if (gains.deckAGain >= AUDIBLE_GAIN &&
                    gains.deckBGain >= AUDIBLE_GAIN &&
                    isSinging(outLines, outMs) &&
                    isSinging(inLines, inMs)
                ) {
                    clash += overlapMs / STEPS
                }
            }
            val cuts = outHalfMs?.let { isSinging(outLines, it) } == true
            val faintUntil = inHalfMs ?: (cueInMs + overlapMs * tempoRatio)
            val hides = inLines?.any { it.startMs >= cueInMs && it.startMs < faintUntil } == true
            return VocalMixCheck(
                clashMs = clash,
                cutsLine = cuts,
                hidesEntry = hides,
                known = outLines != null && inLines != null,
            )
        }
    }
}

/**
 * Pure Kotlin DSP analyzer for intro/outro PCM windows (~11,025 Hz mono Float).
 * Computes beat grids (tempo + downbeat phase), Krumhansl-Kessler FFT Camelot
 * key detection, silence trimming, fade-out vs cold endings, and 4-bar phrases.
 */
object AutoMixTrackAnalyzer {
    private const val ONSET_FFT = 512
    private const val HOP = 128
    private const val CHROMA_FFT = 4096
    private const val MIN_BPM = 70.0
    private const val MAX_BPM = 180.0
    private const val BASS_CUTOFF_HZ = 150.0
    private const val MIN_ANALYSIS_SECONDS = 6
    private const val SILENCE_FLOOR_DB = -52.0
    private const val SILENCE_BELOW_PEAK_DB = 35.0
    private const val PHRASE_SPAN = 4
    private const val PHRASE_MIN_DB = 2.0

    private val onsetFft = FftPlan(ONSET_FFT)
    private val chromaFft = FftPlan(CHROMA_FFT)

    fun analyze(pcm: FloatArray, sampleRate: Int, startMs: Double, analyzeKey: Boolean = true): AudioWindowAnalysis {
        if (pcm.isEmpty() || sampleRate <= 0) {
            return AudioWindowAnalysis(
                startMs = startMs.toLong(),
                endMs = startMs.toLong(),
                grid = null,
                camelotCode = null,
                keyConfidence = 0f,
                audibleStartMs = null,
                audibleEndMs = null,
                ending = EndingStyle.NATURAL,
                fadeStartMs = null,
                intro = IntroStyle.COLD,
                phrases = emptyList(),
            )
        }
        val endMs = startMs + pcm.size * 1000.0 / sampleRate
        val onsets = computeOnsets(pcm, sampleRate)
        val frameMs = HOP * 1000.0 / sampleRate
        val frameCenterMs = { frame: Double -> startMs + (frame * HOP + ONSET_FFT / 2) * 1000.0 / sampleRate }
        val onsetTimeMs = { frame: Double -> startMs + (frame * HOP + ONSET_FFT * 7 / 8) * 1000.0 / sampleRate }

        val contour = LevelContour(onsets.rmsDb, frameMs)
        val audibleStart = contour.firstAudible()?.let { frameCenterMs(it.toDouble()).toLong() }
        val audibleEnd = contour.lastAudible()?.let { frameCenterMs(it.toDouble()).toLong() }
        val hasEnoughAudio = pcm.size >= sampleRate * MIN_ANALYSIS_SECONDS

        val grid = if (hasEnoughAudio) {
            fitGrid(onsets, sampleRate.toDouble() / HOP)?.let { fit ->
                BeatGrid(
                    bpm = fit.bpm.toFloat(),
                    downbeatMs = onsetTimeMs(fit.downbeatFrame),
                    confidence = fit.confidence.toFloat(),
                    barConfidence = fit.barConfidence.toFloat(),
                )
            }
        } else {
            null
        }
        val keyResult = if (analyzeKey && hasEnoughAudio) estimateCamelotKey(pcm, sampleRate) else null
        val fadeFrame = contour.fadeOutStart()

        return AudioWindowAnalysis(
            startMs = startMs.toLong(),
            endMs = endMs.toLong(),
            grid = grid,
            camelotCode = keyResult?.first,
            keyConfidence = keyResult?.second ?: 0f,
            audibleStartMs = audibleStart,
            audibleEndMs = audibleEnd,
            ending = when {
                fadeFrame != null -> EndingStyle.FADE_OUT
                contour.endsCold() -> EndingStyle.COLD
                else -> EndingStyle.NATURAL
            },
            fadeStartMs = fadeFrame?.let { frameCenterMs(it.toDouble()).toLong() },
            intro = if (contour.startsCold()) IntroStyle.COLD else IntroStyle.BUILD,
            phrases = grid?.let { detectPhraseMarks(it, onsets.rmsDb, frameCenterMs) }.orEmpty(),
            referenceDb = contour.referenceDb.toFloat(),
            attackOffsetsMs = grid?.let {
                attackOffsets(it, startMs, endMs, onsets.novelty, onsetTimeMs(0.0), frameMs)
            }.orEmpty(),
            peaks = List(ceil(pcm.size * 20.0 / sampleRate).toInt()) { bin ->
                val first = bin * sampleRate / 20
                val last = minOf(pcm.size, (bin + 1) * sampleRate / 20)
                var peak = 0f
                for (i in first until last) {
                    val level = abs(pcm[i])
                    if (level.isFinite()) peak = maxOf(peak, level)
                }
                (peak.coerceAtMost(1f) * 255).roundToInt()
            },
        )
    }

    // Reuse the spectral flux already computed by the analyzer, without another FFT or decoder.
    private fun attackOffsets(
        grid: BeatGrid, start: Double, end: Double, novelty: FloatArray, firstMs: Double, frameMs: Double,
    ): List<Int> {
        if (novelty.isEmpty()) return emptyList()
        val first = grid.downbeatAtOrAfter(start)
        val count = ceil((end - first) / grid.beatMs).toInt().coerceAtLeast(0)
        val floor = (novelty.maxOrNull() ?: 0f) * 0.025f
        return List(count) { index ->
            val expected = first + index * grid.beatMs
            val frame = (expected - firstMs) / frameMs
            val radius = 60.0 / frameMs
            val left = ceil(frame - radius).toInt().coerceAtLeast(0)
            val right = kotlin.math.floor(frame + radius).toInt().coerceAtMost(novelty.lastIndex)
            var peak = floor
            var offset = 127
            for (i in left..right) {
                if (novelty[i] > peak) {
                    peak = novelty[i]
                    offset = ((i - frame) * frameMs).roundToInt()
                }
            }
            offset
        }
    }

    private class OnsetSignals(
        val novelty: FloatArray,
        val bassNovelty: FloatArray,
        val rmsDb: FloatArray,
    )

    private fun computeOnsets(pcm: FloatArray, sampleRate: Int): OnsetSignals {
        val count = if (pcm.size < ONSET_FFT) 0 else (pcm.size - ONSET_FFT) / HOP + 1
        val novelty = FloatArray(count)
        val bass = FloatArray(count)
        val rmsDb = FloatArray(count)
        val re = DoubleArray(ONSET_FFT)
        val im = DoubleArray(ONSET_FFT)
        val previous = DoubleArray(ONSET_FFT / 2)
        var previousBassEnergy = 0.0
        val bassBin = (BASS_CUTOFF_HZ * ONSET_FFT / sampleRate).toInt().coerceAtLeast(1)

        for (frame in 0 until count) {
            val offset = frame * HOP
            var energy = 0.0
            for (i in 0 until ONSET_FFT) {
                val raw = pcm[offset + i].toDouble()
                val sample = if (raw.isFinite()) raw else 0.0
                energy += sample * sample
                re[i] = sample * onsetFft.window[i]
                im[i] = 0.0
            }
            rmsDb[frame] = (10.0 * log10(energy / ONSET_FFT + 1e-12)).toFloat()
            onsetFft.transform(re, im)
            var flux = 0.0
            var bassEnergy = 0.0
            for (bin in 1 until ONSET_FFT / 2) {
                val linear = sqrt(re[bin] * re[bin] + im[bin] * im[bin])
                val magnitude = ln(1.0 + 1_000.0 * linear)
                val rise = magnitude - previous[bin]
                if (frame > 0 && rise > 0.0) flux += rise
                previous[bin] = magnitude
                if (bin <= bassBin) bassEnergy += linear * linear
            }
            novelty[frame] = flux.toFloat()
            bass[frame] = (bassEnergy - previousBassEnergy).coerceAtLeast(0.0).toFloat()
            previousBassEnergy = bassEnergy
        }
        return OnsetSignals(adaptiveThreshold(novelty), adaptiveThreshold(bass), rmsDb)
    }

    private fun adaptiveThreshold(signal: FloatArray, radius: Int = 16): FloatArray {
        val out = FloatArray(signal.size)
        var sum = 0.0
        var lo = 0
        var hi = -1
        for (i in signal.indices) {
            while (hi < minOf(signal.lastIndex, i + radius)) sum += signal[++hi]
            while (lo < i - radius) sum -= signal[lo++]
            val mean = sum / (hi - lo + 1)
            out[i] = (signal[i] - mean).coerceAtLeast(0.0).toFloat()
        }
        return out
    }

    private class GridFit(
        val bpm: Double,
        val downbeatFrame: Double,
        val confidence: Double,
        val barConfidence: Double,
    )

    private fun fitGrid(onsets: OnsetSignals, framesPerSecond: Double): GridFit? {
        val novelty = onsets.novelty
        if (novelty.size < framesPerSecond * MIN_ANALYSIS_SECONDS || novelty.all { it == 0f }) return null
        val coarse = coarsePeriod(novelty, framesPerSecond) ?: return null

        var bestPeriod = coarse
        var bestScore = -1.0
        for (step in -30..30) {
            val period = coarse * (1.0 + step / 1_000.0)
            val score = bestPhase(novelty, period, 0, novelty.size).second
            if (score > bestScore) {
                bestScore = score
                bestPeriod = period
            }
        }
        val (phase, _) = bestPhase(novelty, bestPeriod, 0, novelty.size)
        val beats = generateSequence(phase) { it + bestPeriod }.takeWhile { it < novelty.size - 1 }.toList()
        if (beats.size < 16) return null

        val hitRate = beatHitRate(novelty, beats)
        val half = novelty.size / 2
        val firstHalf = bestPhase(novelty, bestPeriod, 0, half).first
        val secondHalf = bestPhase(novelty, bestPeriod, half, novelty.size).first
        val drift = abs(wrapPhase(firstHalf - secondHalf, bestPeriod))
        val stable = drift <= bestPeriod * 0.08
        var confidence = ((hitRate - 0.3) / 0.6).coerceIn(0.0, 1.0)
        if (!stable) confidence *= 0.5

        val slotScores = DoubleArray(BeatGrid.BEATS_PER_BAR)
        beats.forEachIndexed { index, frame ->
            slotScores[index % BeatGrid.BEATS_PER_BAR] += peakNear(onsets.bassNovelty, frame)
        }
        val ranked = slotScores.indices.sortedByDescending { slotScores[it] }
        val top = slotScores[ranked[0]]
        val barConfidence = if (top <= 0.0) 0.0 else ((top - slotScores[ranked[1]]) / top).coerceIn(0.0, 1.0)

        return GridFit(
            bpm = 60.0 * framesPerSecond / bestPeriod,
            downbeatFrame = beats[ranked[0]],
            confidence = confidence,
            barConfidence = barConfidence,
        )
    }

    private fun coarsePeriod(novelty: FloatArray, framesPerSecond: Double): Double? {
        val minLag = floor(60.0 * framesPerSecond / MAX_BPM).toInt().coerceAtLeast(2)
        val maxLag = ceil(60.0 * framesPerSecond / MIN_BPM).toInt()
        if (maxLag + 2 >= novelty.size) return null
        val weighted = DoubleArray(maxLag + 2)
        for (lag in (minLag - 1)..(maxLag + 1)) {
            var sum = 0.0
            for (t in 0 until novelty.size - lag) sum += novelty[t] * novelty[t + lag]
            val bpm = 60.0 * framesPerSecond / lag
            val octaves = log2(bpm / 120.0)
            weighted[lag] = sum / (novelty.size - lag) * exp(-0.5 * octaves * octaves)
        }
        var best = minLag
        for (lag in minLag..maxLag) {
            if (weighted[lag] > weighted[best]) best = lag
        }
        if (weighted[best] <= 0.0) return null
        val left = weighted[best - 1]
        val right = weighted[best + 1]
        val denom = left - 2.0 * weighted[best] + right
        val offset = if (denom == 0.0) 0.0 else (0.5 * (left - right) / denom).coerceIn(-0.5, 0.5)
        return best + offset
    }

    private fun bestPhase(novelty: FloatArray, period: Double, from: Int, until: Int): Pair<Double, Double> {
        var bestPhase = 0.0
        var bestScore = -1.0
        var phase = 0.0
        while (phase < period) {
            var sum = 0.0
            var count = 0
            var frame = from + phase
            while (frame < until - 1) {
                sum += interpolate(novelty, frame)
                count++
                frame += period
            }
            val score = if (count == 0) 0.0 else sum / count
            if (score > bestScore) {
                bestScore = score
                bestPhase = from + phase
            }
            phase += 0.5
        }
        return (bestPhase % period) to bestScore
    }

    private fun beatHitRate(novelty: FloatArray, beats: List<Double>): Double {
        val sorted = novelty.sortedArray()
        // Isolated drum hits can occupy less than ten percent of the frames. In that
        // case the 90th percentile is silence even when every grid beat has a strong hit.
        val peak = sorted.last()
        if (peak <= 0f) return 0.0
        val threshold = sorted[(sorted.size * 0.9).toInt().coerceAtMost(sorted.lastIndex)]
            .takeIf { it > 0f } ?: peak * 0.05f
        return beats.count { peakNear(novelty, it) > threshold }.toDouble() / beats.size
    }

    private fun detectPhraseMarks(
        grid: BeatGrid,
        rmsDb: FloatArray,
        frameMs: (Double) -> Double,
    ): List<PhraseMark> {
        if (rmsDb.isEmpty()) return emptyList()
        val first = frameMs(0.0)
        val last = frameMs((rmsDb.size - 1).toDouble())
        if (last <= first) return emptyList()
        val bars = generateSequence(grid.downbeatAtOrAfter(first)) { it + grid.barMs }
            .takeWhile { it + grid.barMs <= last }
            .toList()
        if (bars.size < PHRASE_SPAN * 2) return emptyList()

        val barLevels = bars.map { start ->
            val from = ((start - first) / (last - first) * (rmsDb.size - 1)).toInt().coerceIn(0, rmsDb.lastIndex)
            val until = ((start + grid.barMs - first) / (last - first) * (rmsDb.size - 1)).toInt().coerceIn(from + 1, rmsDb.size)
            var power = 0.0
            for (i in from until until) power += Math.pow(10.0, rmsDb[i] / 10.0)
            10.0 * log10(power / (until - from) + 1e-12)
        }
        return (PHRASE_SPAN until bars.size - PHRASE_SPAN + 1).mapNotNull { k ->
            val before = barLevels.subList(k - PHRASE_SPAN, k).average()
            val after = barLevels.subList(k, k + PHRASE_SPAN).average()
            val shift = after - before
            if (abs(shift) >= PHRASE_MIN_DB) PhraseMark(bars[k].toLong(), shift.toFloat()) else null
        }
    }

    // Krumhansl-Kessler key profiles (tonic = index 0)
    private val MAJOR_PROFILE = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR_PROFILE = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    private val PITCH_CLASS_MAJOR_CAMELOT = arrayOf("8B", "3B", "10B", "5B", "12B", "7B", "2B", "9B", "4B", "11B", "6B", "1B")
    private val PITCH_CLASS_MINOR_CAMELOT = arrayOf("5A", "12A", "7A", "2A", "9A", "4A", "11A", "6A", "1A", "8A", "3A", "10A")

    private fun estimateCamelotKey(pcm: FloatArray, sampleRate: Int): Pair<String, Float>? {
        val chroma = DoubleArray(12)
        val re = DoubleArray(CHROMA_FFT)
        val im = DoubleArray(CHROMA_FFT)
        val frameChroma = DoubleArray(12)
        val binPitchClass = IntArray(CHROMA_FFT / 2) { bin ->
            val hz = bin.toDouble() * sampleRate / CHROMA_FFT
            if (hz < 65.0 || hz > 2_100.0) -1 else ((12.0 * log2(hz / 440.0)).roundToInt() + 9).mod(12)
        }
        var offset = 0
        while (offset + CHROMA_FFT <= pcm.size) {
            for (i in 0 until CHROMA_FFT) {
                val raw = pcm[offset + i].toDouble()
                re[i] = (if (raw.isFinite()) raw else 0.0) * chromaFft.window[i]
                im[i] = 0.0
            }
            chromaFft.transform(re, im)
            frameChroma.fill(0.0)
            for (bin in 1 until CHROMA_FFT / 2) {
                val pc = binPitchClass[bin]
                if (pc >= 0) frameChroma[pc] += sqrt(re[bin] * re[bin] + im[bin] * im[bin])
            }
            val total = frameChroma.sum()
            if (total > 1e-3) {
                for (pc in 0 until 12) chroma[pc] += frameChroma[pc] / total
            }
            offset += CHROMA_FFT / 2
        }
        if (chroma.sum() <= 0.0) return null

        data class KeyScore(val code: String, val score: Double)
        val candidates = (0 until 12).flatMap { tonic ->
            listOf(false, true).map { minor ->
                val profile = if (minor) MINOR_PROFILE else MAJOR_PROFILE
                val rotated = DoubleArray(12) { pc -> profile[(pc - tonic).mod(12)] }
                val code = if (minor) PITCH_CLASS_MINOR_CAMELOT[tonic] else PITCH_CLASS_MAJOR_CAMELOT[tonic]
                KeyScore(code, pearson(chroma, rotated))
            }
        }.sortedByDescending { it.score }

        val best = candidates.first()
        val bestNum = best.code.dropLast(1)
        val rival = candidates.firstOrNull { it.code.dropLast(1) != bestNum } ?: return null
        val confidence = if (best.score < 0.45) 0.0 else ((best.score - rival.score) / 0.1).coerceIn(0.0, 1.0)
        return best.code to confidence.toFloat()
    }

    private fun pearson(a: DoubleArray, b: DoubleArray): Double {
        val meanA = a.average()
        val meanB = b.average()
        var num = 0.0
        var sumA = 0.0
        var sumB = 0.0
        for (i in a.indices) {
            val da = a[i] - meanA
            val db = b[i] - meanB
            num += da * db
            sumA += da * da
            sumB += db * db
        }
        val denom = sqrt(sumA * sumB)
        return if (denom == 0.0) 0.0 else num / denom
    }

    private fun peakNear(signal: FloatArray, frame: Double): Double {
        val center = frame.roundToInt()
        var peak = 0f
        for (i in (center - 1)..(center + 1)) {
            if (i in signal.indices && signal[i] > peak) peak = signal[i]
        }
        return peak.toDouble()
    }

    private fun interpolate(signal: FloatArray, position: Double): Double {
        val idx = position.toInt()
        if (idx < 0 || idx + 1 >= signal.size) return 0.0
        val frac = position - idx
        return signal[idx] * (1.0 - frac) + signal[idx + 1] * frac
    }

    private fun wrapPhase(value: Double, period: Double): Double {
        var wrapped = value % period
        if (wrapped > period / 2.0) wrapped -= period
        if (wrapped < -period / 2.0) wrapped += period
        return wrapped
    }

    /** Both analysis windows run thousands of transforms of the same two sizes per song. */
    private class FftPlan(private val size: Int) {
        val window = DoubleArray(size) { 0.5 - 0.5 * cos(2.0 * PI * it / size) }
        private val reversed = IntArray(size) {
            Integer.reverse(it) ushr (Integer.SIZE - Integer.numberOfTrailingZeros(size))
        }
        private val realRoots = DoubleArray(size / 2) { cos(-2.0 * PI * it / size) }
        private val imagRoots = DoubleArray(size / 2) { sin(-2.0 * PI * it / size) }

        fun transform(re: DoubleArray, im: DoubleArray) {
            for (i in 1 until size) {
                val j = reversed[i]
                if (i < j) {
                    val real = re[i]
                    val imag = im[i]
                    re[i] = re[j]
                    im[i] = im[j]
                    re[j] = real
                    im[j] = imag
                }
            }
            var len = 2
            while (len <= size) {
                val half = len / 2
                val stride = size / len
                var start = 0
                while (start < size) {
                    var root = 0
                    for (a in start until start + half) {
                        val b = a + half
                        val wr = realRoots[root]
                        val wi = imagRoots[root]
                        val tr = re[b] * wr - im[b] * wi
                        val ti = re[b] * wi + im[b] * wr
                        re[b] = re[a] - tr
                        im[b] = im[a] - ti
                        re[a] += tr
                        im[a] += ti
                        root += stride
                    }
                    start += len
                }
                len *= 2
            }
        }
    }

    private class LevelContour(private val rawDb: FloatArray, frameMs: Double) {
        private val framesPerSecond = 1000.0 / frameMs
        private val smoothedDb: DoubleArray
        val referenceDb: Double
        private val floorDb: Double

        init {
            val radius = (framesPerSecond * 0.5).toInt()
            val power = DoubleArray(rawDb.size) { Math.pow(10.0, rawDb[it] / 10.0) }
            smoothedDb = DoubleArray(rawDb.size)
            var sum = 0.0
            var lo = 0
            var hi = -1
            for (i in rawDb.indices) {
                while (hi < minOf(rawDb.lastIndex, i + radius)) sum += power[++hi]
                while (lo < i - radius) sum -= power[lo++]
                smoothedDb[i] = 10.0 * log10(sum / (hi - lo + 1) + 1e-12)
            }
            floorDb = maxOf(SILENCE_FLOOR_DB, percentile(rawDb.map(Float::toDouble), 0.95) - SILENCE_BELOW_PEAK_DB)
            referenceDb = percentile(smoothedDb.toList(), 0.9)
        }

        private fun percentile(values: List<Double>, fraction: Double): Double {
            if (values.isEmpty()) return -120.0
            val sorted = values.sorted()
            return sorted[(sorted.size * fraction).toInt().coerceAtMost(sorted.lastIndex)]
        }

        fun firstAudible(): Int? = rawDb.indices.firstOrNull { rawDb[it] >= floorDb }
        fun lastAudible(): Int? = rawDb.indices.lastOrNull { rawDb[it] >= floorDb }

        fun startsCold(): Boolean {
            val start = firstAudible() ?: return false
            val until = minOf(smoothedDb.size, start + (framesPerSecond * 1.5).toInt())
            return (start until until).any { smoothedDb[it] >= referenceDb - 6.0 }
        }

        fun endsCold(): Boolean {
            val end = lastAudible() ?: return false
            val from = maxOf(0, end - framesPerSecond.toInt())
            return (from..end).any { smoothedDb[it] >= referenceDb - 6.0 }
        }

        fun fadeOutStart(): Int? {
            val end = lastAudible() ?: return null
            val start = (end downTo 0).firstOrNull { smoothedDb[it] >= referenceDb - 3.0 } ?: return null
            if ((end - start) < framesPerSecond * 4) return null
            val nearEnd = maxOf(start, end - framesPerSecond.toInt())
            if (smoothedDb[nearEnd] > referenceDb - 15.0) return null
            var lowest = smoothedDb[start]
            for (i in start..end) {
                if (smoothedDb[i] > lowest + 3.0) return null
                if (smoothedDb[i] < lowest) lowest = smoothedDb[i]
            }
            return start
        }
    }
}
