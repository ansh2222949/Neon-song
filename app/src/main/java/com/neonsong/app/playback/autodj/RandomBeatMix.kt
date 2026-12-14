package com.neonsong.app.playback.autodj

import com.neonsong.app.playback.AutoMixCurveType
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.random.Random

/** Only measured audio is eligible. Never project the outro grid backwards through a song. */
data class RandomBeatSearch(
    val positionMs: Long,
    val playing: AudioWindowAnalysis,
    val alternateEntry: AudioWindowAnalysis? = null,
    val standbyReady: Boolean = false,
) {
    internal fun plan(
        outgoing: SongAcousticSignature,
        incoming: SongAcousticSignature,
        random: Random = Random.Default,
    ): AdaptiveMixDecision? {
        val a = reliableGrid(playing) ?: return null
        val earliest = positionMs + if (standbyReady) 900L else PREPARE_MS
        val first = a.downbeatAtOrAfter(maxOf(earliest, playing.startMs, playing.audibleStartMs ?: 0L).toDouble())
        val end = minOf(playing.endMs, playing.audibleEndMs ?: Long.MAX_VALUE, outgoing.durationMs)
        val bars = if (a.barMs < 1_750) 4 else 2
        val overlap = a.barMs * bars
        val curve = AutoMixCurveType.EQUAL_POWER
        val entries = listOfNotNull(incoming.intro, alternateEntry, incoming.outro).distinctBy { it.startMs }
        // Search measured bars in chronological order. Within a bar, prefer a strong local
        // match and randomize close alternatives rather than taking the first shuffled window.
        for (offset in 0..3) {
            val bar = first + offset * a.barMs
            if (bar + overlap > end + 60.0) break
            val outPhase = phase(playing, a, bar, bars) ?: continue
            val outMs = bar + outPhase.offset
            if (outMs < earliest || outMs + overlap > end) continue
            var best: AdaptiveMixDecision? = null
            var bestScore = Double.NEGATIVE_INFINITY
            for (window in entries) {
                val b = reliableGrid(window) ?: continue
                val ratio = a.bpm / b.bpm
                if (abs(ratio - 1f) > 0.03f) continue
                val start = maxOf(window.startMs, window.audibleStartMs ?: 0L)
                val entry = b.downbeatAtOrAfter(start.toDouble())
                val latest = minOf(
                    minOf(window.endMs, window.audibleEndMs ?: Long.MAX_VALUE) - overlap * ratio,
                    incoming.durationMs - maxOf(overlap * 3.1, 18_000.0),
                )
                if (entry > latest + 60.0) continue
                val count = ((latest + 60.0 - entry) / b.barMs).toInt().coerceIn(0, 32) + 1
                for (step in 0 until count) {
                    val target = entry + step * b.barMs
                    val inPhase = phase(window, b, target, bars) ?: continue
                    val inMs = target + inPhase.offset
                    if (inMs < start || inMs > latest) continue
                    val phrase = window.phrases.any { it.shiftDb >= 2f && abs(it.ms - inMs) < 100.0 }
                    val levelGap = abs(playing.referenceDb - window.referenceDb).coerceAtMost(18f)
                    val score = b.confidence + 0.55 * b.barConfidence + inPhase.strength -
                        18.0 * abs(ratio - 1f) - levelGap * 0.015 +
                        (if (phrase) 0.16 else 0.0) + random.nextDouble(0.14)
                    if (score <= bestScore) continue
                    if (incoming.vocals?.any { it.startMs < inMs && it.endMs > inMs } == true) continue
                    val vocals = VocalMixCheck.evaluate(outgoing, incoming, outMs, inMs, overlap, ratio, curve)
                    if (vocals.cutsLine || vocals.hidesEntry || vocals.clashMs > 100.0) continue
                    bestScore = score
                    best = AdaptiveMixDecision(
                        cueOutMs = outMs.roundToLong(),
                        cueInMs = inMs.roundToLong(),
                        overlapMs = overlap.roundToLong(),
                        curveType = curve,
                        beatLocked = true,
                        tempoRatio = ratio,
                        bpmA = a.bpm,
                        bpmB = b.bpm,
                        bars = bars,
                        style = AdaptiveTransitionStyle.RANDOM_BEATMIX,
                        vocalSafe = vocals.known,
                        description = "Random · ${a.bpm.roundToInt()} BPM · $bars bars",
                    )
                }
            }
            if (best != null) return best
        }
        return null
    }

    private data class Phase(val offset: Double, val strength: Double)

    /** Measure the beats actually being mixed, rejecting silent breaks and local tempo drift. */
    private fun phase(window: AudioWindowAnalysis, grid: BeatGrid, bar: Double, bars: Int): Phase? {
        val offsets = window.attackOffsetsMs
        if (offsets.isEmpty()) return Phase(0.0, 0.0)
        val first = grid.downbeatAtOrAfter(window.startMs.toDouble())
        val start = ((bar - first) / grid.beatMs).roundToInt()
        val length = bars * BeatGrid.BEATS_PER_BAR
        if (start < 0 || start + length > offsets.size || offsets[start] !in -60..60) return null
        val hits = IntArray(length)
        var count = 0
        for (i in start until start + length) {
            val offset = offsets[i]
            if (offset in -60..60) hits[count++] = offset
        }
        if (count < length * 0.6) return null
        hits.sort(0, count)
        val median = (hits[(count - 1) / 2] + hits[count / 2]) * 0.5
        val spread = hits[count * 3 / 4] - hits[count / 4]
        if (spread > 36 || abs(offsets[start] - median) > 35) return null
        return Phase(median, count.toDouble() / length - spread * 0.009)
    }

    companion object {
        const val PREPARE_MS = 3_000L
        const val WINDOW_MS = 28_000L
        const val STEP_MS = 16_000L

        internal fun reliableGrid(window: AudioWindowAnalysis?) = window?.grid?.takeIf {
            it.bpm in 65f..190f && it.confidence >= 0.60f && it.barConfidence >= 0.05f &&
                it.downbeatMs.isFinite() && window.startMs >= 0 && window.endMs > window.startMs
        }

        fun isCurrentCue(cueMs: Long, positionMs: Long): Boolean =
            cueMs - positionMs in -45L..18_000L
    }
}
