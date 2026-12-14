package com.neonsong.app.data.ytmusic

import android.util.Log
import com.neonsong.app.data.generate.distinctSongs
import com.neonsong.app.data.generate.youtubeVideoIdOrNull
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.YtOwnedPlaylist
import com.neonsong.app.data.playlist.PlaylistRepository
import com.neonsong.app.data.playlist.SavedPlaylist
import com.neonsong.app.util.cancellableRunCatching
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

sealed interface YtSyncState {
    /** Connected + enabled, waiting for the next change/interval. */
    data object Idle : YtSyncState

    data class Running(val current: Int, val total: Int, val label: String) : YtSyncState

    data class Completed(
        val atMillis: Long,
        val syncedPlaylists: Int,
        val failedPlaylists: Int,
        val unmatchedTracks: Int,
    ) : YtSyncState

    data class Failed(val message: String) : YtSyncState
}

/**
 * Keeps every Neon Song playlist mirrored to the user's YouTube Music account
 * ("sync here → there, 24/7") — including the built-in Liked Songs, which
 * syncs as its own private "Liked Songs" mirror. Importing FROM YT Music
 * stays selective — the user picks which playlists to import — but everything
 * saved in Neon Song is pushed up automatically.
 *
 * Reconcile model (idempotent full-diff per playlist — safe to run any number
 * of times, on any trigger):
 *   1. Ensure a remote counterpart exists (mapping table in DataStore;
 *      created PRIVATE so nothing goes public without consent).
 *   2. Match each local track to a videoId via InnerTube search (cached).
 *   3. Read back the owned playlist with setVideoIds.
 *   4. Remove entries no longer desired; append missing ones (batched ≤50).
 *   5. Rename the remote when the local title changed.
 * Local deletions propagate too: orphaned mappings delete their remote.
 *
 * Triggers: app start, every playlist mutation (debounced), and a periodic
 * timer — single-flight mutex keeps overlapping runs harmless.
 */
@Singleton
class YtMusicSyncManager @Inject constructor(
    private val playlistRepository: PlaylistRepository,
    private val innerTube: InnerTubeMusicApi,
    private val ytAuth: YtMusicAuthManager,
    private val preferences: YtMusicPreferences,
    private val libraryManager: YtMusicLibraryManager,
    private val applicationScope: CoroutineScope,
    private val trafficGuard: com.neonsong.app.data.music.InnerTubeTrafficGuard,
    private val watchSessionCoordinator: com.neonsong.app.ui.watch.WatchSessionCoordinator,
) {
    constructor(
        playlistRepository: PlaylistRepository,
        innerTube: InnerTubeMusicApi,
        ytAuth: YtMusicAuthManager,
        preferences: YtMusicPreferences,
        libraryManager: YtMusicLibraryManager,
        applicationScope: CoroutineScope,
        trafficGuard: com.neonsong.app.data.music.InnerTubeTrafficGuard,
    ) : this(
        playlistRepository = playlistRepository,
        innerTube = innerTube,
        ytAuth = ytAuth,
        preferences = preferences,
        libraryManager = libraryManager,
        applicationScope = applicationScope,
        trafficGuard = trafficGuard,
        watchSessionCoordinator = com.neonsong.app.ui.watch.WatchSessionCoordinator(),
    )

    internal var nowMs: () -> Long = { System.currentTimeMillis() }

    private val _state = MutableStateFlow<YtSyncState>(YtSyncState.Idle)
    val state: StateFlow<YtSyncState> = _state.asStateFlow()

    private val negativeMatchCache = ConcurrentHashMap<String, Long>()
    private val lastLocalSignatureByPlaylistId = ConcurrentHashMap<Long, List<String>>()
    @Volatile private var started = false
    @Volatile private var sessionExpired = false
    @Volatile private var isForeground = false
    @Volatile private var pendingDeferredSync = false
    @Volatile private var suppressChangeUntilMs = 0L
    @Volatile private var lastSyncAttemptAtMs = 0L
    @Volatile private var nextRetryAllowedAtMs = 0L
    @Volatile private var consecutiveFailureCount = 0

    fun onForeground() {
        isForeground = true
        if (!started) return
        if (watchSessionCoordinator.isWatchOrShortsActiveNow()) {
            pendingDeferredSync = true
            return
        }
        val now = nowMs()
        if (trafficGuard.isRateLimited() || now < nextRetryAllowedAtMs) return
        if (lastSyncAttemptAtMs > 0L && now - lastSyncAttemptAtMs < MIN_AUTOMATIC_SYNC_INTERVAL_MS) return
        applicationScope.launch {
            cancellableRunCatching { syncNow("foreground") }
        }
    }

    fun onBackground() {
        isForeground = false
    }

    fun start() {
        if (started) return
        started = true

        // Every playlist mutation eventually mirrors up. Debounced so bulk
        // operations (imports, restores) produce ONE sync pass, not hundreds.
        applicationScope.launch {
            playlistRepository.changes
                .debounce(DEBOUNCE_MS)
                .collect {
                    if (nowMs() < suppressChangeUntilMs) return@collect
                    cancellableRunCatching { syncNow("change") }
                }
        }

        applicationScope.launch {
            delay(INITIAL_DELAY_MS)
            cancellableRunCatching { syncNow("startup") }
        }

        applicationScope.launch {
            watchSessionCoordinator.isWatchOrShortsActive
                .drop(1)
                .distinctUntilChanged()
                .collect { active ->
                    if (!active && pendingDeferredSync && isForeground) {
                        val now = nowMs()
                        if (trafficGuard.isRateLimited() || now < nextRetryAllowedAtMs) return@collect
                        if (lastSyncAttemptAtMs > 0L && now - lastSyncAttemptAtMs < MIN_AUTOMATIC_SYNC_INTERVAL_MS) return@collect
                        pendingDeferredSync = false
                        cancellableRunCatching { syncNow("deferred_watch_idle") }
                    }
                }
        }

        // Foreground-aware periodic reconciliation (>= 5 min idle cadence, paused during Watch/Shorts, backoff, or rate-limit).
        applicationScope.launch {
            while (true) {
                delay(PERIODIC_INTERVAL_MS)
                if (!isForeground) continue
                if (watchSessionCoordinator.isWatchOrShortsActiveNow()) {
                    pendingDeferredSync = true
                    continue
                }
                val now = nowMs()
                if (trafficGuard.isRateLimited() || now < nextRetryAllowedAtMs) continue
                if (lastSyncAttemptAtMs > 0L && now - lastSyncAttemptAtMs < MIN_AUTOMATIC_SYNC_INTERVAL_MS) continue
                cancellableRunCatching { syncNow("periodic") }
            }
        }
    }

    /**
     * One full reconcile pass. Returns false when skipped (not connected /
     * sync disabled / Watch or Shorts active / rate-limited / min interval) or failed.
     */
    suspend fun syncNow(reason: String = "manual"): Boolean = preferences.playlistSyncMutex.withLock {
        if (trafficGuard.isRateLimited()) {
            return false
        }
        val currentMs = nowMs()
        val isBackgroundReason = reason == "periodic" ||
            reason == "foreground" ||
            reason == "startup" ||
            reason == "deferred_watch_idle" ||
            reason == "change"
        val isCadenceGoverned = reason == "periodic" ||
            reason == "foreground" ||
            reason == "startup" ||
            reason == "deferred_watch_idle"
        val isLowPriorityAutomatic = reason == "periodic" || reason == "startup" || reason == "deferred_watch_idle"
        if (isBackgroundReason && watchSessionCoordinator.isWatchOrShortsActiveNow()) {
            pendingDeferredSync = true
            return false
        }
        if (isCadenceGoverned && lastSyncAttemptAtMs > 0L && (currentMs - lastSyncAttemptAtMs) < MIN_AUTOMATIC_SYNC_INTERVAL_MS) {
            return false
        }
        if (isLowPriorityAutomatic && !trafficGuard.shouldAllowLowPriorityWork()) {
            return false
        }
        if (isBackgroundReason && currentMs < nextRetryAllowedAtMs) {
            return false
        }
        val conn = ytAuth.connection.value
        if (!conn.isConnected) {
            sessionExpired = false
            consecutiveFailureCount = 0
            nextRetryAllowedAtMs = 0L
            _state.value = YtSyncState.Idle
            return false
        }
        if (!preferences.isSyncActive()) {
            _state.value = YtSyncState.Idle
            return false
        }
        lastSyncAttemptAtMs = currentMs
        pendingDeferredSync = false

        // Proactively refresh credentials from system CookieManager if available or expired
        if (sessionExpired) {
            val refreshed = ytAuth.refreshCookiesFromCookieManager()
            if (!refreshed) {
                _state.value = YtSyncState.Failed("YouTube Music session expired. Please sign in again.")
                return false
            }
            sessionExpired = false
        } else {
            ytAuth.refreshCookiesFromCookieManager()
        }

        try {
            // Liked Songs included: it mirrors as a private "Liked Songs"
            // playlist. Selective-sync users opt in via the sync picker.
            val allPlaylists = playlistRepository.getAll().filterNot { it.remotePlaylistId != null }
            val syncedIds = preferences.syncedPlaylistIds.first()
            val playlists = if (syncedIds != null) allPlaylists.filter { it.id in syncedIds } else allPlaylists

            if (playlists.isEmpty()) {
                _state.value = YtSyncState.Completed(System.currentTimeMillis(), 0, 0, 0)
                preferences.setLastSyncAt(System.currentTimeMillis())
                if (reason == "manual") libraryManager.refresh() else libraryManager.refreshIfDue()
                return true
            }

            val mappings = preferences.mappings().toMutableMap()
            var unmatchedTotal = 0
            var failed = 0

            // Deletion propagation: mappings whose local playlist vanished
            // mean "deleted in Neon Song" — delete the remote mirror too.
            val liveIds = allPlaylists.mapTo(mutableSetOf()) { it.id }
            val orphans = mappings.keys.filterNot { it in liveIds }
            var removedAnyMapping = false
            for (orphanId in orphans) {
                val removedMapping = mappings.remove(orphanId)
                val remoteId = removedMapping?.remotePlaylistId
                removedAnyMapping = true
                if (remoteId != null && removedMapping?.deleteRemoteWithLocal == true) {
                    runCatching { innerTube.deleteRemotePlaylist(remoteId) }
                        .onFailure { Log.w(TAG, "Orphan remote delete failed ($remoteId)", it) }
                }
            }
            // One persistence pass for ALL orphan removals instead of one
            // serialized full-map write per deleted playlist.
            if (removedAnyMapping) preferences.setMappings(mappings)

            var authFailure = false
            var rateLimited = false
            val skipUnchangedPlaylists = reason == "change"
            playlists.forEachIndexed { index, playlist ->
                if (authFailure || rateLimited || trafficGuard.isRateLimited()) return@forEachIndexed
                val signature = playlistSignature(playlist)
                val mapping = mappings[playlist.id]
                val recentlySynced = mapping != null &&
                    mapping.lastSyncAtMillis > 0L &&
                    (currentMs - mapping.lastSyncAtMillis) < MIN_AUTOMATIC_SYNC_INTERVAL_MS
                if (skipUnchangedPlaylists && recentlySynced && lastLocalSignatureByPlaylistId[playlist.id] == signature) {
                    return@forEachIndexed
                }
                _state.value = YtSyncState.Running(index + 1, playlists.size, playlist.title)
                try {
                    unmatchedTotal += reconcile(playlist, mappings)
                    lastLocalSignatureByPlaylistId[playlist.id] = signature
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    Log.w(TAG, "YT sync failed for \"${playlist.title}\"", e)
                    val httpCode = generateSequence<Throwable>(e) { it.cause }
                        .filterIsInstance<InnerTubeMusicApi.InnerTubeHttpException>()
                        .firstOrNull()
                        ?.responseCode
                    when (httpCode) {
                        429 -> {
                            rateLimited = true
                            trafficGuard.recordRateLimit("YtMusicSyncManager", "HTTP 429 during playlist sync")
                        }
                        401, 403 -> authFailure = true
                    }
                }
                delay(WRITE_PACE_MS)
            }

            if (rateLimited) {
                applyFailureBackoff(isAuthOrRateLimit = true)
                _state.value = YtSyncState.Failed("YouTube rate-limited requests; sync paused temporarily.")
                return false
            }

            if (authFailure) {
                val recovered = ytAuth.refreshCookiesFromCookieManager()
                if (!recovered) {
                    applyFailureBackoff(isAuthOrRateLimit = true)
                    sessionExpired = true
                    _state.value = YtSyncState.Failed("YouTube Music session expired. Please sign in again.")
                    return false
                }
                applyFailureBackoff(isAuthOrRateLimit = true)
            } else if (failed > 0) {
                applyFailureBackoff(isAuthOrRateLimit = false)
            } else {
                consecutiveFailureCount = 0
                nextRetryAllowedAtMs = 0L
            }

            val now = System.currentTimeMillis()
            preferences.setLastSyncAt(now)
            _state.value = YtSyncState.Completed(now, playlists.size - failed, failed, unmatchedTotal)
            if (reason == "manual") libraryManager.refresh() else libraryManager.refreshIfDue()
            Log.d(TAG, "YT sync ($reason): ${playlists.size - failed}/${playlists.size} ok, $unmatchedTotal unmatched")
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val httpCode = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<InnerTubeMusicApi.InnerTubeHttpException>()
                .firstOrNull()
                ?.responseCode
            if (httpCode == 429) {
                trafficGuard.recordRateLimit("YtMusicSyncManager", "HTTP 429 during sync pass")
            }
            applyFailureBackoff(isAuthOrRateLimit = httpCode == 401 || httpCode == 403 || httpCode == 429)
            Log.w(TAG, "YT sync pass failed", e)
            _state.value = YtSyncState.Failed(e.message ?: "Sync failed")
            return false
        }
    }

    private fun applyFailureBackoff(isAuthOrRateLimit: Boolean) {
        val attempt = (consecutiveFailureCount + 1).coerceAtMost(5)
        consecutiveFailureCount = attempt
        val base = if (isAuthOrRateLimit) AUTH_OR_RATE_FAILURE_BACKOFF_MS else BASE_FAILURE_BACKOFF_MS
        val backoffMs = (base shl (attempt - 1).coerceAtMost(4)).coerceAtMost(MAX_FAILURE_BACKOFF_MS)
        nextRetryAllowedAtMs = System.currentTimeMillis() + backoffMs
    }

    /** Reconciles one playlist against its remote mirror; returns unmatched track count. */
    private suspend fun reconcile(playlist: SavedPlaylist, allMappings: MutableMap<Long, YtPlaylistMapping>): Int {
        var mapping = allMappings[playlist.id]
        var remoteId = mapping?.remotePlaylistId

        var remote: YtOwnedPlaylist? = null
        if (remoteId != null) {
            try {
                remote = innerTube.fetchOwnedPlaylist(remoteId, throwOnError = true)
            } catch (e: InnerTubeMusicApi.InnerTubeHttpException) {
                if (e.responseCode == 404) {
                    Log.w(TAG, "Linked remote playlist $remoteId for \"${playlist.title}\" was deleted on YouTube; recreating mirror")
                    remoteId = null
                    mapping = null
                    allMappings.remove(playlist.id)
                    preferences.setMappings(allMappings)
                } else {
                    throw e
                }
            }
        }
        var mutatedRemote = false
        if (remoteId != null && remote == null) {
            throw IllegalStateException("Could not read linked YouTube Music playlist: $remoteId")
        }
        if (remoteId == null) {
            remoteId = innerTube.createRemotePlaylist(playlist.title)
                ?: throw IllegalStateException("Could not create YouTube Music playlist")
            mapping = YtPlaylistMapping(remoteId, playlist.title)
            allMappings[playlist.id] = mapping
            preferences.setMappings(allMappings)
            mutatedRemote = true
        } else if (remoteId != null && mapping?.remoteTitle != playlist.title && playlist.title.isNotBlank()) {
            innerTube.renameRemotePlaylist(remoteId, playlist.title)
            mapping = (mapping ?: YtPlaylistMapping(remoteId, "")).copy(remoteTitle = playlist.title)
            allMappings[playlist.id] = mapping
            preferences.setMappings(allMappings)
        }
        remoteId ?: throw IllegalStateException("Unreachable")

        // Resolve every local track to a videoId (order-preserving).
        // Bounded parallel matching: a 200-track playlist used to chain up to
        // 200 sequential InnerTube searches (~2.5s cap each) while holding the
        // single sync mutex; six-way parallelism cuts that ~6x with identical
        // results.
        if (negativeMatchCache.size > MAX_NEGATIVE_CACHE_ENTRIES) {
            val t = System.currentTimeMillis()
            negativeMatchCache.entries.removeIf { it.value < t }
        }
        val now = System.currentTimeMillis()
        val matchLimiter = Semaphore(MATCH_CONCURRENCY)
        val resolvedVideoIds = coroutineScope {
            playlist.tracks.map { track ->
                async {
                    track.youtubeVideoIdOrNull()?.let { return@async it }
                    matchLimiter.withPermit {
                        if (trafficGuard.isRateLimited()) return@async null
                        val cacheKey = track.key
                        val negativeUntil = negativeMatchCache[cacheKey] ?: 0L
                        if (now < negativeUntil) {
                            null
                        } else {
                            innerTube.findBestMatchOrNull(track.name, track.artist)?.videoId.also { resolved ->
                                if (resolved == null) negativeMatchCache[cacheKey] = now + NEGATIVE_MATCH_TTL_MS
                                else negativeMatchCache.remove(cacheKey)
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        val desiredVideoIds = mutableListOf<String>()
        var unmatched = 0
        for (videoId in resolvedVideoIds) {
            if (videoId != null) desiredVideoIds += videoId else unmatched++
        }
        // Push guard: only tracks carrying an explicit YouTube identity
        // (watch URL / bare videoId on the track itself) may be uploaded to
        // the user's YouTube playlist. Fuzzy search guesses stay local-only:
        // pushing a guess is how songs the user never added end up in their
        // YouTube playlist. Unresolvable tracks already count as unmatched;
        // fuzzy-but-unpushable ids are counted too so the report stays honest.
        val exactVideoIds = playlist.tracks.mapNotNull { it.youtubeVideoIdOrNull() }.toSet()

        // Fresh read-back only when we mutated the remote this pass (create /
        // rename); otherwise the top verification fetch is already current.
        val currentRemote = if (mutatedRemote) {
            innerTube.fetchOwnedPlaylist(remoteId, throwOnError = true)
        } else {
            remote
        } ?: innerTube.fetchOwnedPlaylist(remoteId, throwOnError = true)
        ?: throw IllegalStateException("Could not read complete YouTube Music playlist")
        check(currentRemote.isComplete) { "Incomplete YouTube Music playlist snapshot for $remoteId; skipping destructive diff" }
        val remoteItems = currentRemote.items
        val remoteVideoIds = remoteItems.map { it.videoId }
        val baseline = mapping?.lastSyncedVideoIds.orEmpty().toSet()
        val localSet = desiredVideoIds.toSet()
        val remoteSet = remoteVideoIds.toSet()

        // Three-way merge against the previous successful baseline. Additions
        // from either app flow to the other; a removal on either side remains
        // a removal instead of being resurrected by the unchanged copy.
        val removedLocally = baseline - localSet
        val removedRemotely = baseline - remoteSet
        val finalSet = if (baseline.isEmpty()) {
            // A newly linked mirror has no shared history yet; Neon Song is
            // authoritative for that first pass so stale remote entries do
            // not get imported as random local songs.
            localSet
        } else {
            (baseline - removedLocally - removedRemotely) +
                (localSet - baseline) + (remoteSet - baseline)
        }
        // Distinct: a duplicated videoId locally must collapse to one entry —
        // otherwise the duplicate is pushed to YouTube and amplified remote.
        val finalVideoIds = buildList {
            desiredVideoIds.filterTo(this) { it in finalSet }
            remoteVideoIds.filterTo(this) { it in finalSet && it !in this }
        }.distinct()

        val toRemove = remoteItems
            .filter { it.videoId !in finalSet }
            .mapNotNull { item ->
                val svId = item.setVideoId
                if (svId.isNullOrBlank()) {
                    Log.w(TAG, "Skipping removal of ${item.videoId} in $remoteId: missing setVideoId")
                    null
                } else {
                    svId to item.videoId
                }
            }
        val toAdd = finalVideoIds.filter { it !in remoteSet && it in exactVideoIds }
        unmatched += finalVideoIds.count { it !in remoteSet && it !in exactVideoIds }

        if (toRemove.isNotEmpty()) {
            check(innerTube.removeVideosFromRemotePlaylist(remoteId, toRemove)) {
                "YouTube Music rejected playlist removals"
            }
        }
        if (toAdd.isNotEmpty()) {
            check(innerTube.addVideosToRemotePlaylist(remoteId, toAdd)) {
                "YouTube Music rejected playlist additions"
            }
        }

        // Pull account-side additions/removals into the local copy. Unmatched
        // local tracks are preserved because they have no reliable video ID.
        if (finalVideoIds != desiredVideoIds) {
            val remoteMetadata = checkNotNull(innerTube.fetchPlaylist(remoteId)) {
                "Could not read YouTube Music track metadata"
            }.tracks
                .associateBy { it.videoId }
            val localByVideoId = resolvedVideoIds.mapIndexedNotNull { index, videoId ->
                videoId?.let { it to playlist.tracks[index] }
            }.toMap()
            // Keys of songs already represented with a KEPT resolved videoId. A
            // videoId-less local copy with the same key is the classic
            // heart-like (Qobuz/local, url="") vs YT-copy duplicate — drop it
            // here so the merge heals instead of preserving both copies.
            // (Only kept videoIds count: a removed copy must not swallow the
            // surviving videoId-less original.)
            val resolvedKeys = localByVideoId
                .filterKeys { it in finalSet }
                .values.mapTo(mutableSetOf()) { it.key }
            val mergedTracks = buildList {
                val seenVideoIds = mutableSetOf<String>()
                playlist.tracks.forEachIndexed { index, track ->
                    val videoId = resolvedVideoIds[index]
                    if (videoId == null) {
                        if (track.key !in resolvedKeys) add(track)
                    } else if (videoId in finalSet && seenVideoIds.add(videoId)) {
                        // The merge resolved this row's id: stamp it so the
                        // persisted copy plays directly instead of searching.
                        add(
                            if (track.youtubeVideoIdOrNull() == null) {
                                track.copy(url = "https://music.youtube.com/watch?v=$videoId")
                            } else {
                                track
                            },
                        )
                    }
                }
                val represented = resolvedVideoIds.filterNotNull().toSet()
                finalVideoIds.filterNot { it in represented }.forEach { videoId ->
                    val track = localByVideoId[videoId]
                        ?: remoteMetadata[videoId]?.toGeneratedTrack()
                    if (track != null) {
                        add(track)
                    } else {
                        Log.w(TAG, "Skipping remote videoId=$videoId in $remoteId: missing track metadata")
                    }
                }
            }.distinctSongs()
            suppressChangeUntilMs = nowMs() + DEBOUNCE_MS + 2_000L
            checkNotNull(playlistRepository.replaceTracksForSync(playlist.id, mergedTracks, playlist.tracks)) {
                "Playlist changed during sync; retry on the next pass"
            }
        }

        allMappings[playlist.id] = (allMappings[playlist.id] ?: YtPlaylistMapping(remoteId, playlist.title))
            .copy(
                remoteTitle = playlist.title,
                lastSyncAtMillis = now,
                lastSyncedVideoIds = finalVideoIds,
            )
        preferences.setMappings(allMappings)
        return unmatched
    }

    private fun playlistSignature(playlist: SavedPlaylist): List<String> =
        playlist.tracks.map { "${it.key}|${it.youtubeVideoIdOrNull().orEmpty()}" }

    internal companion object {
        const val TAG = "YtMusicSyncManager"
        const val DEBOUNCE_MS = 750L
        const val INITIAL_DELAY_MS = 30_000L
        const val PERIODIC_INTERVAL_MS = 15 * 60 * 1000L
        const val MIN_AUTOMATIC_SYNC_INTERVAL_MS = 15 * 60 * 1000L
        const val BASE_FAILURE_BACKOFF_MS = 60 * 1000L
        const val AUTH_OR_RATE_FAILURE_BACKOFF_MS = 2 * 60 * 1000L
        const val MAX_FAILURE_BACKOFF_MS = 15 * 60 * 1000L
        const val WRITE_PACE_MS = 350L
        const val NEGATIVE_MATCH_TTL_MS = 6 * 60 * 60_000L
        const val MATCH_CONCURRENCY = 6
        const val MAX_NEGATIVE_CACHE_ENTRIES = 2048
    }
}
