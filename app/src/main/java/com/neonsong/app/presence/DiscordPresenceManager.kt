package com.neonsong.app.presence

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import com.neonsong.app.data.artwork.ArtworkNormalizer
import com.neonsong.app.data.artwork.ArtworkRepository
import com.neonsong.app.data.artwork.DeferredArtworkLookup
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class DiscordConnectionPhase {
    DISABLED,
    IDLE,
    CONNECTING,
    CONNECTED,
    DISCORD_NOT_INSTALLED,
    ERROR,
}

@Immutable
data class DiscordConnectionStatus(
    val phase: DiscordConnectionPhase = DiscordConnectionPhase.IDLE,
    val detail: String = "Waiting for playback",
    val lastError: String? = null,
    val installedPackage: String? = null,
)

/**
 * Publishes what is playing to Discord as a Rich Presence activity.
 *
 * Behaviour is ported from the desktop client
 * (`Neon Song-Desktop/lib/features/presence/discord_presence_service.dart`):
 * push on track or play-state change, never on the position ticker; stay silent
 * when Discord is absent, refuses, or rate-limits; clear the card the moment
 * playback stops or the switch is turned off.
 *
 * Two throttles, both inherited from desktop and both load-bearing:
 * - [DiscordPresence.PUSH_INTERVAL_MS] on a signature of everything the card
 *   shows, so the ~16 Hz position stream costs at most one frame per interval.
 * - [DiscordPresence.RETRY_INTERVAL_MS] on connection attempts, because the
 *   common case is a user who simply does not have Discord installed and that
 *   must never be polled harder than the push cadence.
 *
 * A slow heartbeat re-evaluates on the same interval as the push throttle, so
 * presence can never go quietly stale (missed snapshot, Discord restarted while
 * paused, a push dropped by a dead transport).
 *
 * Playback is never touched, delayed or gated by anything in here: every
 * failure is swallowed and every frame is fire-and-forget.
 */
@Singleton
class DiscordPresenceManager @Inject constructor(
    private val musicPlayer: MusicPlayer,
    private val preferences: DiscordPresencePreferences,
    private val artworkRepository: ArtworkRepository,
    private val applicationScope: CoroutineScope,
    @ApplicationContext private val context: Context,
) {
    private val lock = Mutex()

    private var transport: DiscordTransport? = null
    private var started = false

    private val _status = MutableStateFlow(DiscordConnectionStatus())
    val status: StateFlow<DiscordConnectionStatus> = _status.asStateFlow()

    @Volatile private var enabled = true
    @Volatile private var lastRemoteError: String? = null
    private var lastAttemptMs = 0L
    private var lastKey = ""
    private var lastPushMs = 0L
    private var lastPushedTrackKey = ""
    private var lastPushedPosMs = 0L
    private var lastPushedWallMs = 0L
    private var lastPushedPlaying = false
    private var lastPushedSpeed = 1f
    private val deferredArtwork = DeferredArtworkLookup(
        scope = applicationScope,
        source = "discord",
        hasMemoryHit = { key ->
            artworkRepository.resolved.value[key]
                ?.startsWith("http://") == true ||
                artworkRepository.resolved.value[key]?.startsWith("https://") == true
        },
        resolve = { name, artist ->
            runCatching { artworkRepository.resolve(name, artist) }
        },
    )
    private var observer: Job? = null
    private var heartbeat: Job? = null

    @Synchronized
    fun start() {
        if (started) return
        started = true
        observer = applicationScope.launch(Dispatchers.Default) {
            try {
                combine(
                    musicPlayer.state,
                    preferences.enabled,
                    artworkRepository.resolved,
                ) { state, on, resolved ->
                    Triple(state, on, resolved)
                }.collect { (state, on, resolved) ->
                    enabled = on
                    evaluate(state, resolved)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                Log.e(TAG, "Discord presence observer stopped", error)
            }
        }
        heartbeat = applicationScope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(DiscordPresence.PUSH_INTERVAL_MS)
                val snapshot = musicPlayer.state.value
                evaluate(snapshot, artworkRepository.resolved.value)
            }
        }
    }

    /** Re-evaluates immediately (settings toggle, or an explicit refresh). */
    fun refresh() {
        applicationScope.launch(Dispatchers.Default) {
            evaluate(musicPlayer.state.value, artworkRepository.resolved.value)
        }
    }

    /** Forces an immediate reconnect attempt without waiting for the 15s cooldown. */
    fun reconnectNow() {
        applicationScope.launch(Dispatchers.Default) {
            lock.withLock {
                lastAttemptMs = 0L
                lastKey = ""
                lastPushedTrackKey = ""
                lastPushedWallMs = 0L
                lastRemoteError = null
                runCatching { transport?.close() }
                transport = null
            }
            evaluate(musicPlayer.state.value, artworkRepository.resolved.value)
        }
    }

    private suspend fun evaluate(state: MusicPlayerState, resolvedArt: Map<String, String>) {
        val now = SystemClock.elapsedRealtime()
        lock.withLock {
            val installedPkg = runCatching {
                DiscordIpcTransport.findDiscordPackage(context)
                    ?: DiscordIpcTransport.findInstalledDiscordPackage(context)
            }.getOrNull()
            // Disabled or unconfigured: hide anything still on the profile.
            if (!enabled || !DiscordPresence.isConfigured()) {
                deferredArtwork.cancel()
                clearQuiet()
                _status.value = DiscordConnectionStatus(
                    phase = DiscordConnectionPhase.DISABLED,
                    detail = if (!enabled) "Rich Presence turned off" else "Missing Discord Application ID",
                    installedPackage = installedPkg,
                )
                return
            }
            val track = state.current
            if (track == null || track.title.isBlank()) {
                deferredArtwork.cancel()
                clearQuiet()
                _status.value = DiscordConnectionStatus(
                    phase = if (installedPkg == null) DiscordConnectionPhase.DISCORD_NOT_INSTALLED else DiscordConnectionPhase.IDLE,
                    detail = if (installedPkg == null) "Install Discord to show activity" else "Play a song to show on Discord",
                    installedPackage = installedPkg,
                )
                return
            }
            // The track's own http(s) art is exact; otherwise take whatever
            // the multi-provider pipeline (Apple -> Tidal -> Deezer ->
            // Spotify -> YouTube) has resolved for this title+artist. Either
            // way Discord gets a fetchable cover instead of the logo key.
            val ownArt = track.artworkUrl?.trim()
                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            val pipelineArt = resolvedArt[ArtworkNormalizer.cacheKey(track.title, track.artist)]
                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            if (ownArt == null && pipelineArt == null) {
                // Nothing cached yet. Wait before Deezer/iTunes/Tidal so a
                // skip does not search. The publish re-emits `resolved`,
                // which re-runs this evaluation with art.
                deferredArtwork.request(track.title, track.artist)
            }
            val effectiveState =
                if (pipelineArt != null && pipelineArt != track.artworkUrl) {
                    state.copy(current = track.copy(artworkUrl = pipelineArt))
                } else {
                    state
                }
            val key = DiscordPresence.signature(effectiveState)
            val trackKey = "${track.videoId.orEmpty()}|${track.title}|${track.artist}"
            val keyMatches = key == lastKey
            val sameTrackAndPlaying = trackKey == lastPushedTrackKey && state.isPlaying == lastPushedPlaying
            if (keyMatches && !shouldPushSameSignature(
                    sameTrackAndPlaying = sameTrackAndPlaying,
                    isPlaying = state.isPlaying,
                    positionMs = state.positionMs,
                    lastPushedPosMs = lastPushedPosMs,
                    lastPushedWallMs = lastPushedWallMs,
                    lastPushedPlaying = lastPushedPlaying,
                    lastPushedSpeed = lastPushedSpeed,
                    lastPushMs = lastPushMs,
                    nowMs = now,
                )
            ) {
                return // Position ticks stay off the wire while timeline matches Discord's bar.
            }
            val active = ensureConnected(now, installedPkg)
            if (active == null) {
                // ensureConnected already updated status and logged why (throttled vs missing).
                return
            }
            val sent = runCatching {
                active.setActivity(DiscordPresence.buildActivity(effectiveState, System.currentTimeMillis()))
            }.onFailure {
                Log.w(TAG, "Discord presence push failed", it)
            }.getOrDefault(false)
            if (!sent) {
                // Transport died mid-push: drop it so the next evaluation
                // reconnects instead of writing into a dead connection.
                Log.w(TAG, "Discord push rejected; dropping connection")
                runCatching { active.close() }
                transport = null
                lastAttemptMs = SystemClock.elapsedRealtime()
                _status.value = DiscordConnectionStatus(
                    phase = DiscordConnectionPhase.ERROR,
                    detail = "Discord rejected frame; retrying soon",
                    lastError = lastRemoteError ?: "sendFrame failed",
                    installedPackage = installedPkg,
                )
                return
            }
            lastKey = key
            lastPushMs = now
            lastPushedTrackKey = trackKey
            lastPushedPosMs = state.positionMs
            lastPushedWallMs = now
            lastPushedPlaying = state.isPlaying
            lastPushedSpeed = state.speed
            val remoteErr = lastRemoteError
            _status.value = if (remoteErr != null) {
                DiscordConnectionStatus(
                    phase = DiscordConnectionPhase.ERROR,
                    detail = remoteErr,
                    lastError = remoteErr,
                    installedPackage = installedPkg,
                )
            } else {
                val durMs = DiscordPresence.durationMs(effectiveState)
                val statusDetail = if (state.isPlaying) {
                    "Sharing: ${track.title}"
                } else {
                    "${DiscordPresence.pauseBadge(state.positionMs, durMs)} • ${track.title}"
                }
                DiscordConnectionStatus(
                    phase = DiscordConnectionPhase.CONNECTED,
                    detail = statusDetail,
                    installedPackage = installedPkg,
                )
            }
        }
    }

    /** Existing connection, or a new one if the retry throttle allows it. */
    private suspend fun ensureConnected(now: Long, installedPkg: String?): DiscordTransport? {
        val existing = transport
        if (existing != null && existing.isOpen) return existing
        if (existing != null && !existing.isOpen) {
            Log.d(TAG, "Discord transport dead; reconnecting")
            runCatching { existing.close() }
            transport = null
        }
        val rpcComponent = runCatching { DiscordIpcTransport.findRpcComponent(context) }.getOrNull()
        if (rpcComponent == null) {
            _status.value = DiscordConnectionStatus(
                phase = DiscordConnectionPhase.DISCORD_NOT_INSTALLED,
                detail = if (installedPkg == null) {
                    "Discord app not installed"
                } else {
                    "Update Discord to expose RPC service"
                },
                installedPackage = installedPkg,
            )
            return null
        }
        if (now - lastAttemptMs < DiscordPresence.RETRY_INTERVAL_MS) return null
        runCatching { existing?.close() }
        transport = null
        lastAttemptMs = now
        lastRemoteError = null
        _status.value = DiscordConnectionStatus(
            phase = DiscordConnectionPhase.CONNECTING,
            detail = "Connecting to ${rpcComponent.packageName}...",
            installedPackage = rpcComponent.packageName,
        )
        val fresh = DiscordIpcTransport.connectOrNull(
            context = context,
            onFrameCallback = { frame ->
                if (frame.contains("\"ERROR\"", ignoreCase = true)) {
                    val errMsg = Regex(""""message"\s*:\s*"([^"]+)"""").find(frame)?.groupValues?.getOrNull(1)
                        ?: "Discord RPC returned error"
                    lastRemoteError = errMsg
                    _status.value = _status.value.copy(
                        phase = DiscordConnectionPhase.ERROR,
                        detail = errMsg,
                        lastError = errMsg,
                    )
                } else if (frame.contains("\"READY\"", ignoreCase = true)) {
                    lastRemoteError = null
                }
            },
            onClosedCallback = { code, message ->
                Log.w(TAG, "Discord transport closed ($code: $message)")
                transport = null
            },
        )
        if (fresh == null) {
            Log.w(TAG, "Discord connect failed (app missing/signed-out/refusing?); retry in 15s")
            _status.value = DiscordConnectionStatus(
                phase = DiscordConnectionPhase.ERROR,
                detail = "Open Discord once or allow background activity",
                lastError = "RPC handshake timed out or refused",
                installedPackage = rpcComponent.packageName,
            )
        }
        return fresh?.also { transport = it }
    }

    /**
     * Hides the card without tearing the connection down, and forgets the last
     * signature so the next real track is never deduped away as "unchanged".
     */
    private fun clearQuiet() {
        lastKey = ""
        lastPushedTrackKey = ""
        lastPushedWallMs = 0L
        val active = transport ?: return
        runCatching { active.clearActivity() }
            .onFailure { Log.d(TAG, "Discord presence clear ignored", it) }
    }

    /** Best-effort clear + release. Never throws. */
    suspend fun shutdown() {
        heartbeat?.cancel()
        heartbeat = null
        observer?.cancel()
        observer = null
        lock.withLock {
            clearQuiet()
            runCatching { transport?.close() }
            transport = null
        }
        started = false
    }

    internal companion object {
        const val TAG = "DiscordPresence"
        const val SEEK_SYNC_THRESHOLD_MS = 2_000L
        const val MIN_SEEK_PUSH_GAP_MS = 400L
        const val TIMELINE_DRIFT_RESYNC_MS = 2_000L

        internal fun shouldPushSameSignature(
            sameTrackAndPlaying: Boolean,
            isPlaying: Boolean,
            positionMs: Long,
            lastPushedPosMs: Long,
            lastPushedWallMs: Long,
            lastPushedPlaying: Boolean,
            lastPushedSpeed: Float,
            lastPushMs: Long,
            nowMs: Long,
        ): Boolean {
            val songExpectedPosMs = if (lastPushedPlaying && lastPushedWallMs > 0L) {
                (lastPushedPosMs + ((nowMs - lastPushedWallMs) * lastPushedSpeed).toLong()).coerceAtLeast(0L)
            } else {
                lastPushedPosMs
            }
            // Discord's progress bar advances at 1.0x wall clock; periodic drift checks against 1.0x
            // wall time to re-align stalls or non-1.0x playback speeds without spamming mid-interval.
            val discordBarExpectedPosMs = if (lastPushedPlaying && lastPushedWallMs > 0L) {
                (lastPushedPosMs + (nowMs - lastPushedWallMs)).coerceAtLeast(0L)
            } else {
                lastPushedPosMs
            }
            val seekDriftMs = kotlin.math.abs(positionMs - songExpectedPosMs)
            val discordDriftMs = kotlin.math.abs(positionMs - discordBarExpectedPosMs)
            val userSeeked = sameTrackAndPlaying &&
                isPlaying &&
                seekDriftMs >= SEEK_SYNC_THRESHOLD_MS &&
                nowMs - lastPushMs >= MIN_SEEK_PUSH_GAP_MS
            val timelineDrifted = nowMs - lastPushMs >= DiscordPresence.PUSH_INTERVAL_MS &&
                (discordDriftMs >= TIMELINE_DRIFT_RESYNC_MS || !isPlaying)
            return userSeeked || timelineDrifted
        }
    }
}
