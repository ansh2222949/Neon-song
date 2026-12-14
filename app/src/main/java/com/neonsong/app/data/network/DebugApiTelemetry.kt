package com.neonsong.app.data.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.neonsong.app.BuildConfig
import okhttp3.HttpUrl
import okhttp3.Interceptor
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Debug-only live network telemetry tracker measuring per-provider call counts,
 * latency, status codes, stuck non-media calls, and periodic audit summaries.
 *
 * Completely no-op in release builds (`!BuildConfig.DEBUG`).
 */
object DebugApiTelemetry {

    const val TAG_AUDIT = "ApiAudit"
    const val TAG_SUMMARY = "ApiAuditSummary"
    const val ACTION_DEBUG_SUMMARY = "com.neonsong.DEBUG_API_SUMMARY"
    const val ACTION_DEBUG_RESET = "com.neonsong.DEBUG_API_RESET"

    private val NO_OP_INTERCEPTOR = Interceptor { chain -> chain.proceed(chain.request()) }
    private val receiverRegistered = AtomicBoolean(false)

    internal val tracker by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        DebugApiTelemetryTracker(
            clockMs = { SystemClock.elapsedRealtime() },
            logInfo = { tag, msg -> runCatching { Log.i(tag, msg) } },
            logWarn = { tag, msg -> runCatching { Log.w(tag, msg) } },
            scheduleBackgroundTimers = true,
        )
    }

    private val debugInterceptor by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        tracker.createInterceptor()
    }

    /**
     * Returns the live audit [Interceptor] in debug builds, or a pass-through interceptor in release.
     */
    fun interceptor(): Interceptor =
        if (BuildConfig.DEBUG) debugInterceptor else NO_OP_INTERCEPTOR

    /**
     * Registers exported debug broadcasts (`com.neonsong.DEBUG_API_SUMMARY` and
     * `com.neonsong.DEBUG_API_RESET`) in debug builds. Safe to call multiple times.
     */
    fun registerDebugReceiver(context: Context) {
        if (!BuildConfig.DEBUG) return
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(ACTION_DEBUG_SUMMARY)
            addAction(ACTION_DEBUG_RESET)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    ACTION_DEBUG_SUMMARY -> tracker.logSummary(force = true)
                    ACTION_DEBUG_RESET -> tracker.reset()
                }
            }
        }
        ContextCompat.registerReceiver(
            context.applicationContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /**
     * Maps a request [HttpUrl] to a canonical telemetry provider label.
     */
    fun classifyProvider(url: HttpUrl): String =
        DebugApiTelemetryTracker.classifyProvider(url.host, url.encodedPath)
}

internal data class ProviderStatSnapshot(
    val provider: String,
    val total: Long,
    val ok: Long,
    val fail: Long,
    val cancelled: Long,
    val inFlight: Long,
    val avgMs: Long,
    val maxMs: Long,
    val lastStatus: String,
)

internal class DebugApiTelemetryTracker(
    private val clockMs: () -> Long,
    private val logInfo: (tag: String, message: String) -> Unit,
    private val logWarn: (tag: String, message: String) -> Unit,
    private val scheduleBackgroundTimers: Boolean = true,
) {

    private enum class Outcome { OK, FAIL, CANCELLED }

    private data class ActiveCall(
        val id: Long,
        val provider: String,
        val host: String,
        val shortPath: String,
        val startedAtMs: Long,
        @Volatile var lastStuckAlertMs: Long,
    )

    private class ProviderStats(val provider: String) {
        var total: Long = 0L
        var ok: Long = 0L
        var fail: Long = 0L
        var cancelled: Long = 0L
        var inFlight: Long = 0L
        var completed: Long = 0L
        var totalDurationMs: Long = 0L
        var maxMs: Long = 0L
        var lastStatus: String = "-"

        @Synchronized
        fun onStart() {
            total += 1L
            inFlight += 1L
        }

        @Synchronized
        fun onFinish(outcome: Outcome, status: String, durationMs: Long): Long {
            inFlight = (inFlight - 1L).coerceAtLeast(0L)
            completed += 1L
            totalDurationMs += durationMs
            if (durationMs > maxMs) {
                maxMs = durationMs
            }
            lastStatus = status
            when (outcome) {
                Outcome.OK -> ok += 1L
                Outcome.FAIL -> fail += 1L
                Outcome.CANCELLED -> cancelled += 1L
            }
            return total
        }

        @Synchronized
        fun resetPreservingInFlight(): Boolean {
            if (inFlight <= 0L) return false
            total = inFlight
            ok = 0L
            fail = 0L
            cancelled = 0L
            completed = 0L
            totalDurationMs = 0L
            maxMs = 0L
            lastStatus = "-"
            return true
        }

        @Synchronized
        fun snapshot(): ProviderStatSnapshot {
            val avg = if (completed > 0L) totalDurationMs / completed else 0L
            return ProviderStatSnapshot(
                provider = provider,
                total = total,
                ok = ok,
                fail = fail,
                cancelled = cancelled,
                inFlight = inFlight,
                avgMs = avg,
                maxMs = maxMs,
                lastStatus = lastStatus,
            )
        }
    }

    private val callSeq = AtomicLong(0L)
    private val activeCalls = ConcurrentHashMap<Long, ActiveCall>()
    private val providerStats = ConcurrentHashMap<String, ProviderStats>()
    private val hasNewActivity = AtomicBoolean(false)
    private val timerLock = Any()

    private var watchdogFuture: ScheduledFuture<*>? = null
    private var summaryFuture: ScheduledFuture<*>? = null

    private val executor: ScheduledExecutorService? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        if (!scheduleBackgroundTimers) {
            null
        } else {
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "DebugApiTelemetry").apply { isDaemon = true }
            }
        }
    }

    fun createInterceptor(): Interceptor = Interceptor { chain ->
        val request = chain.request()
        val url = request.url
        val host = url.host.lowercase(Locale.US)
        val rawPath = url.encodedPath.ifEmpty { "/" }
        val provider = classifyProvider(host, rawPath)
        val shortPath = if (rawPath in SAFE_PATHS) rawPath else "/[redacted]"
        val startedAtMs = clockMs()
        val callId = callSeq.incrementAndGet()

        val activeCall = ActiveCall(
            id = callId,
            provider = provider,
            host = host,
            shortPath = shortPath,
            startedAtMs = startedAtMs,
            lastStuckAlertMs = startedAtMs,
        )
        activeCalls[callId] = activeCall
        val stats = providerStats.getOrPut(provider) { ProviderStats(provider) }
        stats.onStart()
        hasNewActivity.set(true)
        ensureTimersRunningIfNeeded()

        try {
            val response = chain.proceed(request)
            val durationMs = (clockMs() - startedAtMs).coerceAtLeast(0L)
            activeCalls.remove(callId)
            stopWatchdogIfIdle()

            val outcome = if (response.code in 200..399) Outcome.OK else Outcome.FAIL
            val status = response.code.toString()
            val providerTotal = stats.onFinish(outcome, status, durationMs)
            hasNewActivity.set(true)
            logDone(provider, status, durationMs, providerTotal, activeCalls.size, shortPath)
            response
        } catch (t: Throwable) {
            val durationMs = (clockMs() - startedAtMs).coerceAtLeast(0L)
            activeCalls.remove(callId)
            stopWatchdogIfIdle()

            val isCancelled = chain.call().isCanceled() || t is CancellationException
            val isTimeout = !isCancelled && (t is SocketTimeoutException || t is InterruptedIOException)
            val (outcome, status) = when {
                isCancelled -> Outcome.CANCELLED to "CANCELLED"
                isTimeout -> Outcome.FAIL to "TIMEOUT"
                else -> Outcome.FAIL to "ERR"
            }
            val providerTotal = stats.onFinish(outcome, status, durationMs)
            hasNewActivity.set(true)
            logDone(provider, status, durationMs, providerTotal, activeCalls.size, shortPath)
            throw t
        }
    }

    fun checkStuckCalls() {
        if (activeCalls.isEmpty()) {
            stopWatchdogIfIdle()
            return
        }
        val now = clockMs()
        for (call in activeCalls.values) {
            if (call.provider == PROVIDER_MEDIA_STREAM) continue
            val elapsedMs = now - call.startedAtMs
            if (elapsedMs > STUCK_THRESHOLD_MS && (now - call.lastStuckAlertMs) >= STUCK_THRESHOLD_MS) {
                call.lastStuckAlertMs = now
                logWarn(
                    DebugApiTelemetry.TAG_AUDIT,
                    "STUCK provider=${call.provider} elapsedMs=$elapsedMs host=${call.host} path=${call.shortPath}",
                )
            }
        }
    }

    fun logSummary(force: Boolean = false) {
        val hadActivity = hasNewActivity.getAndSet(false)
        if (!force && !hadActivity) {
            if (activeCalls.isEmpty()) {
                stopSummaryIfIdle()
            }
            return
        }
        logInfo(DebugApiTelemetry.TAG_SUMMARY, buildSummaryReport())
    }

    fun buildSummaryReport(): String {
        val rows = snapshots()
        val totalCalls = rows.sumOf { it.total }
        val totalInFlight = rows.sumOf { it.inFlight }
        if (rows.isEmpty()) {
            return "=== ApiAuditSummary (total=0, inFlight=0) === (no calls recorded)"
        }
        val sb = StringBuilder(256 + rows.size * 80)
        sb.append("=== ApiAuditSummary (total=").append(totalCalls)
            .append(", inFlight=").append(totalInFlight).append(") ===\n")
        sb.append(
            String.format(
                Locale.US,
                "%-20s %6s %5s %5s %5s %5s %7s %7s  %s",
                "Provider", "Total", "OK", "Fail", "Cncl", "Actv", "AvgMs", "MaxMs", "Last",
            ),
        )
        for (row in rows) {
            sb.append('\n').append(
                String.format(
                    Locale.US,
                    "%-20s %6d %5d %5d %5d %5d %7d %7d  %s",
                    row.provider,
                    row.total,
                    row.ok,
                    row.fail,
                    row.cancelled,
                    row.inFlight,
                    row.avgMs,
                    row.maxMs,
                    row.lastStatus,
                ),
            )
        }
        return sb.toString()
    }

    fun snapshots(): List<ProviderStatSnapshot> =
        providerStats.values
            .map { it.snapshot() }
            .sortedWith(compareByDescending<ProviderStatSnapshot> { it.total }.thenBy { it.provider })

    fun inFlightCount(): Int = activeCalls.size

    fun reset() {
        val iterator = providerStats.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!entry.value.resetPreservingInFlight()) {
                iterator.remove()
            }
        }
        hasNewActivity.set(false)
        logInfo(DebugApiTelemetry.TAG_SUMMARY, "ApiAuditSummary counters reset (activeInFlight=${activeCalls.size})")
    }

    private fun logDone(
        provider: String,
        status: String,
        durationMs: Long,
        providerTotal: Long,
        remainingInFlight: Int,
        shortPath: String,
    ) {
        logInfo(
            DebugApiTelemetry.TAG_AUDIT,
            "DONE provider=$provider status=$status ms=$durationMs total=$providerTotal inFlight=$remainingInFlight path=$shortPath",
        )
    }

    private fun ensureTimersRunningIfNeeded() {
        val exec = executor ?: return
        synchronized(timerLock) {
            if (activeCalls.isNotEmpty() && watchdogFuture == null) {
                watchdogFuture = exec.scheduleWithFixedDelay(
                    { runCatching { checkStuckCalls() } },
                    WATCHDOG_POLL_MS,
                    WATCHDOG_POLL_MS,
                    TimeUnit.MILLISECONDS,
                )
            }
            if (summaryFuture == null) {
                summaryFuture = exec.scheduleWithFixedDelay(
                    { runCatching { logSummary(force = false) } },
                    SUMMARY_INTERVAL_MS,
                    SUMMARY_INTERVAL_MS,
                    TimeUnit.MILLISECONDS,
                )
            }
        }
    }

    private fun stopWatchdogIfIdle() {
        if (!scheduleBackgroundTimers || activeCalls.isNotEmpty()) return
        synchronized(timerLock) {
            if (activeCalls.isEmpty()) {
                watchdogFuture?.cancel(false)
                watchdogFuture = null
            }
        }
    }

    private fun stopSummaryIfIdle() {
        if (!scheduleBackgroundTimers || activeCalls.isNotEmpty() || hasNewActivity.get()) return
        synchronized(timerLock) {
            if (activeCalls.isEmpty() && !hasNewActivity.get()) {
                summaryFuture?.cancel(false)
                summaryFuture = null
            }
        }
    }

    companion object {
        const val PROVIDER_MEDIA_STREAM = "MediaStream_TTFB"
        const val STUCK_THRESHOLD_MS = 6_000L
        private const val WATCHDOG_POLL_MS = 1_000L
        private const val SUMMARY_INTERVAL_MS = 15_000L
        private val SAFE_PATHS = setOf("/youtubei/v1/browse", "/youtubei/v1/next", "/youtubei/v1/player",
            "/youtubei/v1/search", "/api/get", "/api/search", "/search", "/download")
        private const val MAX_SHORT_PATH_CHARS = 96

        fun shortenPath(encodedPath: String): String {
            val clean = encodedPath.ifEmpty { "/" }
            return if (clean.length <= MAX_SHORT_PATH_CHARS) {
                clean
            } else {
                clean.take(MAX_SHORT_PATH_CHARS - 3) + "..."
            }
        }

        fun classifyProvider(rawHost: String, rawPath: String): String {
            val host = rawHost.lowercase(Locale.US)
            val path = rawPath.lowercase(Locale.US)
            // BotGuard /api/jnn sits on www.youtube.com, so match it before YT_Watch.
            if (path.contains("/api/jnn")) return "BotGuard"
            return when {
                hostMatches(host, "music.youtube.com") -> "YT_Music"
                hostMatches(host, "youtube.com") && path.startsWith("/youtubei") -> "YT_Watch"
                hostMatches(host, "googlevideo.com") -> PROVIDER_MEDIA_STREAM
                hostMatches(host, "music.apple.com") -> "Canvas_Apple"
                hostMatches(host, "tidal.com") -> "Canvas_Tidal"
                hostMatches(host, "workers.dev") -> "Canvas_Community"
                hostMatches(host, "itunes.apple.com") -> "Artwork_iTunes"
                hostMatches(host, "deezer.com") -> "Artwork_Deezer"
                hostMatches(host, "spotify.com") -> "Spotify"
                hostMatches(host, "lrclib.net") -> "Lyrics_LRCLIB"
                hostMatches(host, "paxsenix.org") -> "Lyrics_Paxsenix"
                hostMatches(host, "binimum.org") -> "Lyrics_Bini"
                hostMatches(host, "boidu.dev") -> "Lyrics_Better"
                hostMatches(host, "kugou.com") -> "Lyrics_Kugou"
                hostMatches(host, "simpmusic.org") -> "Lyrics_SimpMusic"
                hostMatches(host, "musixmatch.com") -> "Lyrics_Musixmatch"
                hostMatches(host, "sponsor.ajay.app") -> "SponsorBlock"
                hostMatches(host, "audioscrobbler.com") -> "LastFM"
                hostMatches(host, "suggestqueries.google.com") -> "Suggestions"
                else -> "Other(${host.ifEmpty { "unknown" }})"
            }
        }

        private fun hostMatches(host: String, domain: String): Boolean =
            host == domain || host.endsWith(".$domain")
    }
}
