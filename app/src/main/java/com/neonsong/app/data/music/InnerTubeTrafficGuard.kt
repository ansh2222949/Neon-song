package com.neonsong.app.data.music

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.util.Log
import com.neonsong.app.data.watch.WatchInnerTubeXBridge
import com.neonsong.app.data.music.potoken.BotGuardTokenGenerator
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared InnerTube traffic coordinator across Music, Canvas/SyncedVideo, and Watch.
 *
 * Centralizes:
 * - One global cooldown + 5-minute P2 recovery buffer so optional background work stays paused
 *   while active playback recovers.
 * - Cleanly separated `musicVisitorData` (music.youtube.com) and `webVisitorData` (www.youtube.com).
 * - One ConnectivityManager network-switch listener that flushes cooldowns and stale visitor/bridge state.
 */
@Singleton
class InnerTubeTrafficGuard internal constructor(
    private val appContext: Context?,
    private val watchBridge: WatchInnerTubeXBridge?,
    private val nowMs: () -> Long,
    registerNetworkCallback: Boolean,
) {
    @Inject
    constructor(
        @ApplicationContext appContext: Context,
        watchBridge: WatchInnerTubeXBridge,
    ) : this(
        appContext = appContext.applicationContext,
        watchBridge = watchBridge,
        nowMs = { System.currentTimeMillis() },
        registerNetworkCallback = true,
    )

    private val stateLock = Any()
    private val resetListeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile private var cooldownUntilMs: Long = 0L
    @Volatile private var lowPriorityPausedUntilMs: Long = 0L
    @Volatile private var musicVisitorData: String? = null
    @Volatile private var webVisitorData: String? = null
    @Volatile private var lastNetworkHandle: Long? = null
    @Volatile private var networkWasLost = false

    init {
        if (registerNetworkCallback && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            appContext?.let { ctx ->
                runCatching {
                    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    cm?.registerDefaultNetworkCallback(
                        object : ConnectivityManager.NetworkCallback() {
                            override fun onAvailable(network: Network) {
                                val handle = network.networkHandle
                                val prev = lastNetworkHandle
                                val shouldReset = (prev != null && prev != handle) || (networkWasLost && prev != null)
                                lastNetworkHandle = handle
                                if (shouldReset) {
                                    onNetworkChanged("network switch")
                                }
                                networkWasLost = false
                            }

                            override fun onLost(network: Network) {
                                networkWasLost = true
                            }
                        },
                    )
                }
            }
        }
    }

    fun addSessionResetListener(listener: () -> Unit) {
        resetListeners.addIfAbsent(listener)
    }

    fun recordRateLimit(
        source: String,
        reason: String,
        durationMs: Long = DEFAULT_COOLDOWN_MS,
    ) {
        val now = nowMs()
        val boundedDuration = durationMs.coerceAtLeast(1_000L)
        val nextCooldownUntil = now + boundedDuration
        val nextLowPriorityUntil = nextCooldownUntil + LOW_PRIORITY_RECOVERY_BUFFER_MS
        synchronized(stateLock) {
            cooldownUntilMs = maxOf(cooldownUntilMs, nextCooldownUntil)
            lowPriorityPausedUntilMs = maxOf(lowPriorityPausedUntilMs, nextLowPriorityUntil)
            musicVisitorData = null
            webVisitorData = null
        }
        watchBridge?.invalidateSession()
        Log.w(
            TAG,
            "Tripped InnerTube cooldown by $source ($reason): cooldown=${boundedDuration / 1000}s, " +
                "lowPriorityPaused=${(nextLowPriorityUntil - now) / 1000}s",
        )
    }

    fun isRateLimited(): Boolean = nowMs() < cooldownUntilMs

    /**
     * Returns `true` only outside both the active rate-limit cooldown and the trailing 5-minute
     * P2 recovery buffer so background prefetches, AutoDJ, YT Canvas fallback, and feeds stay
     * idle while foreground playback stabilizes.
     */
    fun shouldAllowLowPriorityWork(): Boolean {
        val now = nowMs()
        return now >= cooldownUntilMs && now >= lowPriorityPausedUntilMs
    }

    fun getMusicVisitorData(): String? = musicVisitorData

    fun updateMusicVisitorData(value: String?) {
        val clean = value?.trim()?.takeIf { it.isNotBlank() } ?: return
        musicVisitorData = clean
    }

    fun getWebVisitorData(): String? = webVisitorData

    fun updateWebVisitorData(value: String?) {
        val clean = value?.trim()?.takeIf { it.isNotBlank() } ?: return
        webVisitorData = clean
    }

    fun onNetworkChanged(reason: String = "network switch") {
        Log.d(TAG, "Resetting InnerTube traffic guard state ($reason)")
        synchronized(stateLock) {
            cooldownUntilMs = 0L
            lowPriorityPausedUntilMs = 0L
            musicVisitorData = null
            webVisitorData = null
        }
        watchBridge?.invalidateSession()
        NewPipeVisitorIdCache.clear()
        BotGuardTokenGenerator.resetForNetworkChange()
        resetListeners.forEach { listener -> runCatching { listener() } }
    }

    companion object {
        private const val TAG = "InnerTubeTrafficGuard"
        const val DEFAULT_COOLDOWN_MS = 3 * 60 * 1000L
        const val LOW_PRIORITY_RECOVERY_BUFFER_MS = 5 * 60 * 1000L

        internal fun createForTest(
            watchBridge: WatchInnerTubeXBridge? = null,
            nowMs: () -> Long = { System.currentTimeMillis() },
        ): InnerTubeTrafficGuard = InnerTubeTrafficGuard(
            appContext = null,
            watchBridge = watchBridge,
            nowMs = nowMs,
            registerNetworkCallback = false,
        )
    }
}
