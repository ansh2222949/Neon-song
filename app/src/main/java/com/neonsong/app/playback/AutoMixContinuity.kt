package com.neonsong.app.playback

/** Scheduling in playback milliseconds. All decisions belong to the main-thread player ticker. */
internal object AutoMixContinuity {
    // The last PCM block can reach AudioTrack well before STATE_ENDED on deep-buffer devices.
    // Move the output to the already running incoming track while the master still has PCM.
    fun transferGain(remainingMs: Long, overlapMs: Long): Float {
        val reserve = minOf(800L, overlapMs / 3)
        val ramp = minOf(240L, overlapMs / 4).coerceAtLeast(1L)
        val progress = (1f - (remainingMs - reserve).toFloat() / ramp).coerceIn(0f, 1f)
        return progress * progress * (3f - 2f * progress)
    }

    /** Delay a marginal fade until enough of B is playable, shortening it as A runs out. */
    fun overlap(
        plannedMs: Long,
        remainingMs: Long,
        bufferedAheadMs: Long,
        incomingRemainingMs: Long?,
        speed: Float,
    ): Long? {
        val available = (bufferedAheadMs.coerceAtLeast(0L) / speed).toLong()
        val trackLimit = incomingRemainingMs?.let { (it / speed / 3).toLong() } ?: Long.MAX_VALUE
        val target = minOf(plannedMs, remainingMs, trackLimit)
        if (target <= 0) return null
        val complete = incomingRemainingMs != null && bufferedAheadMs >= incomingRemainingMs
        val safe = if (complete) available else (available - 750L).coerceAtLeast(0L)
        if (safe < minOf(target, 2_000L)) return null
        if (safe < target && remainingMs > safe + 250L) return null
        return minOf(target, safe)
    }
}

/** One retry per standby item. A slow but growing buffer must never be discarded. */
internal class StandbyWatchdog {
    private var item: String? = null
    private var bufferedMs = 0L
    private var sinceMs = 0L
    private var retried = false

    fun reset() { item = null }

    fun shouldRetry(key: String, nowMs: Long, bufferMs: Long, failed: Boolean): Boolean {
        if (item != key) {
            item = key
            retried = false
            sinceMs = nowMs
            bufferedMs = bufferMs
        }
        if (retried) return false
        if (bufferMs != bufferedMs) {
            sinceMs = nowMs
            bufferedMs = bufferMs
        }
        if (!failed && nowMs - sinceMs < 5_000L) return false
        retried = true
        return true
    }
}
