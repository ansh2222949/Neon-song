package com.neonsong.app.playback

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.neonsong.app.playback.AutoMixState
import com.neonsong.app.playback.NativeAutoMixEngine
import com.neonsong.app.playback.autodj.AcousticAnalysisInput
import com.neonsong.app.playback.autodj.AdaptiveMixDecision
import com.neonsong.app.playback.autodj.AdaptiveTransitionStyle
import com.neonsong.app.playback.autodj.RandomBeatSearch
import com.neonsong.app.playback.autodj.AutoDJController
import com.neonsong.app.playback.autodj.AutoDJPlaybackHost
import com.neonsong.app.playback.autodj.AutoDJStatus
import com.neonsong.app.playback.autodj.MixFormat
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import android.media.MediaCodecList
import android.os.Handler
import androidx.core.content.ContextCompat
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.ts.AdtsExtractor
import com.neonsong.app.data.download.Fmp4IndexBuilder
import android.os.Looper
import coil.imageLoader
import coil.request.ImageRequest
import com.neonsong.app.data.discover.DiscoverRepository
import com.neonsong.app.data.generate.GeneratedTrack
import com.neonsong.app.data.generate.youtubeVideoIdOrNull
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.EqualizerPreferences
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.local.SpatialImmersionPreset
import com.neonsong.app.data.local.SpatialTone
import com.neonsong.app.data.local.db.DownloadedTrackEntity
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.ConfirmedUnplayableMediaException
import com.neonsong.app.data.music.YouTubeAudioStream
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.music.YOUTUBE_WEB_USER_AGENT
import com.neonsong.app.data.lossless.LosslessAudioStream
import com.neonsong.app.data.lossless.LosslessMusicApi
import com.neonsong.app.data.plugin.ModuleDrmFactory
import com.neonsong.app.data.plugin.SegmentedDashBridge
import com.neonsong.app.data.plugin.stableCacheKey
import com.neonsong.app.playback.resolve.MetadataLog
import com.neonsong.app.playback.resolve.PlaybackStartupLog
import com.neonsong.app.playback.resolve.StreamCache
import com.neonsong.app.playback.resolve.StreamResolveCoordinator
import com.neonsong.app.playback.resolve.TrackIdentity
import com.neonsong.app.playback.resolve.playbackIdentity
import com.neonsong.app.playback.resolve.toYouTubeAudioStream
import com.neonsong.app.playback.usb.UsbExclusivePrefs
import com.neonsong.app.widget.WidgetUpdater
import kotlinx.coroutines.flow.first
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.isActive
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.IdentityHashMap
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

private inline fun <T> runSuspendCatching(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (c: CancellationException) {
        throw c
    } catch (e: Throwable) {
        Result.failure(e)
    }

/**
 * Process-wide native ExoPlayer engine. A foreground service publishes its
 * platform MediaSession/notification while this object owns the actual
 * queue, ensuring the app UI and system controls always operate on the same
 * player instance.
 */
@OptIn(UnstableApi::class)
@Singleton
class MusicPlayer @Inject constructor(
    @ApplicationContext context: Context,
    private val innerTube: InnerTubeMusicApi,
    private val losslessMusicApi: LosslessMusicApi,
    private val neonAudioGatewayClient: com.neonsong.app.data.gateway.NeonAudioGatewayClient,
    private val moduleDrmFactory: ModuleDrmFactory,
    private val moduleManager: com.neonsong.app.data.plugin.ModuleManager,
    private val offlineLicense: com.neonsong.app.data.plugin.ModuleOfflineLicense,
    private val segBridge: SegmentedDashBridge,
    private val settingsPreferences: SettingsPreferences,
    private val equalizerPreferences: EqualizerPreferences,
    private val discoverRepository: DiscoverRepository,
    private val nativeAudioEngine: dagger.Lazy<NativeAudioEngine>,
    private val audioEffectsEngine: AudioEffectsEngine,
    private val applicationScope: CoroutineScope,
    private val downloadedTrackDao: dagger.Lazy<com.neonsong.app.data.local.db.DownloadedTrackDao>,
    private val usbDacMonitor: UsbDacMonitor,
    private val exclusiveUsbOutput: ExclusiveUsbOutput,
    private val songPlayStatsRepository: dagger.Lazy<com.neonsong.app.data.repository.SongPlayStatsRepository>,
    private val nativeAutoMixEngine: dagger.Lazy<NativeAutoMixEngine>,
    private val autoDJController: dagger.Lazy<com.neonsong.app.playback.autodj.AutoDJController>,
    /** AutoEQ: started with the player so the saved correction is published before playback. */
    private val autoEqController: com.neonsong.app.data.autoeq.AutoEqController,
    private val networkMonitor: com.neonsong.app.data.network.NetworkMonitor,
    private val loudnessPrefs: LoudnessPrefs,
) {
    private val appContext = context.applicationContext
    /**
     * Playback resolver is the only path allowed to publish a YouTube URL for
     * the selected track. Prefetch may fill the next track's cache entry and
     * must not replace a playback result.
     */
    private val streamResolver = StreamResolveCoordinator(
        cacheDir = File(appContext.cacheDir, "playback_stream_cache"),
        scope = applicationScope,
        extract = { videoId -> innerTube.resolveAudioStream(videoId) },
        extractPrefetch = { videoId -> innerTube.resolveAudioStream(videoId, isPrefetch = true) },
    )
    private val streamResolutionWakeLock by lazy {
        (appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "Neon Song:StreamResolutionWakeLock",
        )?.apply { setReferenceCounted(false) }
    }
    private val wakeLockUsers = java.util.concurrent.atomic.AtomicInteger(0)
    private val wakeLockLock = Any()

    private fun acquireResolutionWakeLock() {
        synchronized(wakeLockLock) {
            if (wakeLockUsers.incrementAndGet() == 1) {
                runCatching { streamResolutionWakeLock?.acquire(60_000L) }
            }
        }
    }

    private fun releaseResolutionWakeLock() {
        synchronized(wakeLockLock) {
            val remaining = wakeLockUsers.decrementAndGet().coerceAtLeast(0)
            if (remaining == 0) {
                wakeLockUsers.set(0)
                runCatching {
                    if (streamResolutionWakeLock?.isHeld == true) streamResolutionWakeLock?.release()
                }
            }
        }
    }
    private val extractorsFactory: ExtractorsFactory by lazy {
        DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setMp3ExtractorFlags(
                Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING or
                    Mp3Extractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING
            )
            .setAdtsExtractorFlags(
                AdtsExtractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING
            )
    }
    @javax.inject.Inject
    internal lateinit var castHubLazy: dagger.Lazy<com.neonsong.app.playback.cast.CastHub>
    private var castHubOverride: com.neonsong.app.playback.cast.CastHub? = null

    private fun castHubOrNull(): com.neonsong.app.playback.cast.CastHub? =
        castHubOverride ?: if (this::castHubLazy.isInitialized) castHubLazy.get() else null

    internal fun setCastHubForTesting(hub: com.neonsong.app.playback.cast.CastHub?) {
        castHubOverride = hub
    }

    private val _castDeviceName = MutableStateFlow<String?>(null)
    val castDeviceName: StateFlow<String?> = _castDeviceName
    private val isCasting: Boolean get() = !_castDeviceName.value.isNullOrBlank()
    @Volatile private var castBrowserAudioMuted: Boolean = false

    fun initializeCast(): Boolean = castHubOrNull()?.initialize() ?: false

    internal fun setCastBrowserAudioMuted(muted: Boolean) = onMain {
        castBrowserAudioMuted = muted
        if (!isCasting && playerDelegate.isInitialized()) {
            player.volume = if (muted) 0f else 1f
        }
    }

    internal fun prepareForCast(deviceName: String): MusicPlayerState {
        _castDeviceName.value = deviceName
        val snapshot = _state.value
        val now = SystemClock.elapsedRealtime()
        playheadKey = snapshot.current?.mediaIdKey()
        playheadPosMs = snapshot.positionMs.coerceAtLeast(0L)
        playheadWallMs = now
        playheadMoving = snapshot.isPlaying && !snapshot.isBuffering
        lastSeekTargetMs = -1L
        pendingRestoredSession = null
        cancelPendingPlaybackResolution()
        queueEnrichmentJob?.cancel()
        discoverQueueLoadJob?.cancel()
        radioQueueLoadJob?.cancel()
        cancelCrossfade()
        if (playerDelegate.isInitialized()) {
            player.stop()
            player.clearMediaItems()
        }
        if (snapshot.current != null) ensureForegroundService()
        return snapshot
    }

    internal suspend fun resolveCastStream(track: PlayableTrack): ResolvedStream =
        track.playbackUrl?.let { url ->
            val mime = track.playbackMimeType ?: withContext(Dispatchers.IO) {
                if (url.startsWith("content://")) appContext.contentResolver.getType(Uri.parse(url)) else null
            } ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                url.substringBefore('?').substringAfterLast('.').lowercase(),
            ) ?: "audio/mpeg"
            ResolvedStream(url, mime, null, null, url)
        } ?: resolveTrackAudioStreamWithRetry(track, track.videoId, allowLossless = true)

    internal fun castBuffering(playing: Boolean, nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        val flushed = advancePlayhead(playheadMoving, nowElapsedMs)
        playheadPosMs = flushed
        playheadMoving = false
        playheadWallMs = nowElapsedMs
        _state.update { it.copy(positionMs = flushed, isPlaying = playing, isBuffering = true, error = null) }
    }

    internal fun castError(message: String, nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        val flushed = advancePlayhead(playheadMoving, nowElapsedMs)
        playheadPosMs = flushed
        playheadMoving = false
        playheadWallMs = nowElapsedMs
        _state.update { it.copy(positionMs = flushed, isPlaying = false, isBuffering = false, error = message) }
    }

    internal fun updateCastState(playing: Boolean, buffering: Boolean, position: Long, duration: Long, speed: Float) {
        val now = SystemClock.elapsedRealtime()
        val safePos = position.coerceAtLeast(0L)
        val seekSettling = lastSeekTargetMs >= 0L && (now - lastSeekAtElapsedMs <= SEEK_SETTLE_WINDOW_MS)
        val effectivePos = if (seekSettling && kotlin.math.abs(safePos - lastSeekTargetMs) > 600L) {
            lastSeekTargetMs
        } else {
            if (seekSettling) lastSeekTargetMs = -1L
            playheadKey = _state.value.current?.mediaIdKey()
            playheadPosMs = safePos
            playheadWallMs = now
            playheadMoving = playing && !buffering
            safePos
        }
        _state.update {
            it.copy(
                isPlaying = playing,
                isBuffering = buffering,
                error = null,
                positionMs = effectivePos,
                durationMs = duration.takeIf { ms -> ms > 0L } ?: it.durationMs,
                speed = speed.takeIf { rate -> rate in 0.5f..2f } ?: it.speed,
            )
        }
        persistPlaybackSession()
    }

    internal fun castTrackEnded() {
        if (_state.value.repeatMode == Player.REPEAT_MODE_ONE) {
            playheadPosMs = 0L
            playheadWallMs = SystemClock.elapsedRealtime()
            _state.update { it.copy(positionMs = 0L) }
            castHubOrNull()?.loadMusicTrackOnChromecast(_state.value, autoplay = true)
        } else {
            next()
        }
    }

    internal fun finishCasting() {
        if (_castDeviceName.value == null) return
        _castDeviceName.value = null
        playheadMoving = false
        playheadWallMs = SystemClock.elapsedRealtime()
        _state.update { it.copy(isPlaying = false, isBuffering = false) }
        persistPlaybackSession()
    }
    private val playbackPreferences = appContext.getSharedPreferences(
        PLAYBACK_PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )
    private val persistenceJson = Json { ignoreUnknownKeys = true }
    private var lastPersistedSignature = ""
    private var playbackPersistenceJob: Job? = null
    private var pendingRestoredSession: PersistedPlaybackSession? = null
    @Volatile private var persistenceGeneration = 0L
    private val playbackPersistenceLock = Any()
    private var ticker: Job? = null
    private var playRequest: Job? = null
    private val playRequestGeneration = AtomicLong()
    /** Work that must not compete with the first audio buffer. Runs on READY. */
    private var startupFollowUp: (() -> Unit)? = null
    private var activeUpgradeJob: Job? = null
    private var activeUpgradeMediaId: String? = null
    private var activeUpgradeDeferred: Deferred<ResolvedStream?>? = null
    @Volatile var isMusicVideoModeActive: Boolean = false
        private set
    @Volatile private var cachedMiscSettings: MiscSettings = MiscSettings()
    @Volatile private var swappingMediaId: String? = null
    private var queueEnrichmentJob: Job? = null
    private var recommendationJob: Job? = null
    private var preloadJob: Job? = null
    private var autoDJStandbyFallbackJob: Job? = null
    private var currentTrackCacheJob: Job? = null
    private val resolutionRequests = ConcurrentHashMap<List<Any?>, Pair<Long, Deferred<ResolvedStream>>>()
    private var discoverQueueLoadJob: Job? = null
    private var discoverQueueActive = false
    private var radioQueueLoadJob: Job? = null
    private var radioQueueActive = false
    private val radioUsedSeeds = ConcurrentHashMap.newKeySet<String>()
    private var unavailableSkipJob: Job? = null
    private val unavailableMediaIds = mutableSetOf<String>()
    /**
     * Consecutive failure count per mediaId for auto-skip gating. First
     * transient failure (timeout, throttled OPUS URL, slow first resolve)
     * holds with tap-to-retry; only proven-dead or repeatedly failing
     * items auto-advance. Cleared on audible success / new queue.
     * Main-thread only.
     */
    private val unavailableAttemptCounts = mutableMapOf<String, Int>()
    /**
     * Explicit listening history (mediaIdKeys, oldest first) so Previous
     * under shuffle returns the song actually heard. ExoPlayer's internal
     * shuffle permutation is rebuilt on toggle, crossfade handoff and queue
     * edits, so previousMediaItemIndex rarely points at the last-heard song.
     * Keys (not indices) survive queue insertions/removals; stale keys are
     * skipped on pop. Main-thread only.
     */
    private val playHistory = ArrayDeque<String>()
    /** Guards the near-end late-preload so it fires once per upcoming item. */
    private var latePreloadKey: String? = null
    /** Last steady-state preload retry (elapsedRealtime); throttles the 30s ensure. */
    private var lastPreloadRetryMs = 0L
    /**
     * Debounce for the natural-end auto-advance safety net: ExoPlayer can
     * emit STATE_ENDED repeatedly (plus the ticker watchdog) for the same
     * stuck item. Without this, handleNaturalTrackEnd would re-launch
     * resolveAndPlayQueueItem every 60ms, churning generations.
     */
    private var lastAutoAdvanceKey: String? = null
    private var lastAutoAdvanceAtMs = 0L
    /**
     * Rendering watchdog (silent-advance safety net): ExoPlayer position at
     * the last ticker sample, buffer at the last sample, and when the
     * current stall began (0 = rendering or not monitored). See the ticker
     * check below for the full contract.
     */
    private var lastRenderPositionMs = -1L
    private var lastRenderBufferedMs = -1L
    private var renderStallSinceMs = 0L
    /** Same, for the inaudible-but-rendering branch + its position cursor. */
    private var inaudibleSinceMs = 0L
    private var lastAdvancingPositionMs = -1L
    /** Recovery attempts per mediaId, so a hopeless window stops at 2 and
     *  the existing error/unavailable machinery owns it from there. */
    private val silentRecoveries = mutableMapOf<String, Int>()
    /** Tail-pin watchdog cursor: window key + when the tail park began
     *  (0 = not parked). A track change always starts a fresh grace. */
    private var tailPinnedKey: String? = null
    private var tailPinnedSinceMs = 0L
    private var sleepTimerDeadlineMs: Long? = null
    private var sleepTimerStep = 0
    @Volatile
    private var crossfadeEnabled = false
    @Volatile
    private var crossfadeDurationMs = 5_000L
    private var activePlayer: ExoPlayer? = null
    private var secondaryPlayer: ExoPlayer? = null
    private var secondaryNativeEngine: NativeAudioEngine? = null
    private var secondaryEffects: AudioEffectsEngine? = null
    private var outgoingPlayer: ExoPlayer? = null
    private var overlapDurationMs = 0L
    private var autoMixHandoffStartedAtMs = 0L
    private var autoMixElapsedMs = 0L
    private var autoMixLastTickMs = 0L
    private val standbyWatchdog = StandbyWatchdog()
    private var manualMixTarget: String? = null
    private var manualMixDeadlineMs = 0L
    private var transferGain = 0f
    internal var outgoingWaveform: MixWaveform? = null
        private set
    internal var incomingWaveform: MixWaveform? = null
        private set
    private val recoveryEnabled get() = automixEnabled && cachedMiscSettings.automixRecovery
    private var standbyQueue: List<MediaItem> = emptyList()
    private var standbyIndex = C.INDEX_UNSET
    /**
     * True once the standby holds the upcoming queue and is preparing it, i.e.
     * [standbyIndex] / [standbyQueue] are live. Cleared by [cancelCrossfade]
     * and by the hand-off.
     */
    @Volatile private var crossfadeStandbyArmed = false
    @Volatile private var nativeBlendFallbackActive = false
    /**
     * True while an armed standby has not reached STATE_READY yet, so the
     * current-track downloader yields the connection. Only large lossless files
     * ran long enough to compete for bandwidth, which is why this never showed
     * up with Opus. Narrower than [crossfadeStandbyArmed] on purpose: once the
     * standby is buffered, background caching of the outgoing track resumes.
     */
    @Volatile private var crossfadeStandbyPreparing = false
    /** Spacing for next-track resolve kicks, so a failing module is not hammered. */
    private var lastCrossfadeResolveKickMs = 0L
    private var lastCrossfadeResolveIndex = C.INDEX_UNSET
    private var lastCrossfadeLogKey: String? = null
    private var lastCrossfadeLogAtMs = 0L

    @Volatile private var automixEnabled: Boolean = false
    @Volatile private var automixBars: Int = 8
    @Volatile private var automixAdaptiveMode: Boolean = true
    @Volatile private var preferredAutomixCurveType: Int = 0
    @Volatile private var settingsLoaded: Boolean = false
    @Volatile private var activeMixDecision: AdaptiveMixDecision? = null
    private var activeMixPairKey: String? = null
    private var activeMixInputsSig: String? = null
    private var randomSyncUnavailable = false
    private var lastBeatSearch: RandomBeatSearch? = null
    private var adaptivePlanJob: Job? = null
    private var checkedOutgoingItem: MediaItem? = null
    private var checkedIncomingItem: MediaItem? = null
    private var checkedIncomingFormat: androidx.media3.common.Format? = null
    private var checkedMixSettings: MiscSettings? = null

    private fun MiscSettings.sameMixAs(other: MiscSettings?): Boolean =
        other != null && autoMixDurationSeconds == other.autoMixDurationSeconds &&
            automixAdaptiveMode == other.automixAdaptiveMode && automixRandom == other.automixRandom &&
            automixCurveType == other.automixCurveType && automixBars == other.automixBars
    private var nextPlanCheckMs = 0L
    private var activeMixCurveType: AutoMixCurveType = AutoMixCurveType.EQUAL_POWER
    private var standbyCuedPositionMs: Long = 0L

    private fun currentAutoMixState(): AutoMixState =
        if (nativeAutoMixEngine.get().isAvailable) nativeAutoMixEngine.get().state else AutoMixState.IDLE

    private val isAutoDJActive: Boolean
        get() = runCatching { autoDJController.get().isEnabled }.getOrDefault(false)

    private fun currentAutoDJStatusString(): String? =
        when (val s = autoDJController.get().status.value) {
            is AutoDJStatus.Resolving -> "Resolving ${s.title}"
            is AutoDJStatus.WaitingLate -> "Buffering ${s.title}"
            is AutoDJStatus.Ready -> "Next up · ${s.title}"
            else -> null
        }

    private val autoDJHost = object : AutoDJPlaybackHost {
        override fun getTrackAt(index: Int): PlayableTrack? {
            return _state.value.queue.getOrNull(index)
        }
        override fun getQueueSize(): Int {
            return _state.value.queue.size
        }
        override fun getCurrentIndex(): Int {
            if (Looper.myLooper() == Looper.getMainLooper() && playerDelegate.isInitialized()) {
                return player.currentMediaItemIndex
            }
            return _state.value.currentIndex
        }
        override fun getNextQueueIndex(): Int {
            if (Looper.myLooper() == Looper.getMainLooper() && playerDelegate.isInitialized()) {
                return player.nextMediaItemIndex
            }
            return _state.value.currentIndex + 1
        }
        override fun isCurrentItem(index: Int): Boolean {
            if (Looper.myLooper() == Looper.getMainLooper() && playerDelegate.isInitialized()) {
                return player.currentMediaItemIndex == index
            }
            return _state.value.currentIndex == index
        }
        override suspend fun resolvePreferredStream(track: PlayableTrack): ResolvedStream? =
            resolvePreferredQueueStream(track)

        override fun registerResolvedStream(index: Int, track: PlayableTrack, stream: ResolvedStream) {
            onMain {
                if (!playerDelegate.isInitialized() || index !in 0 until player.mediaItemCount ||
                    index == player.currentMediaItemIndex
                ) return@onMain
                val queuedItem = player.getMediaItemAt(index)
                if (queuedItem.mediaId != track.mediaIdKey()) {
                    android.util.Log.d(
                        "MusicPlayer",
                        "Ignoring stale AutoDJ stream for ${track.mediaIdKey()} at index=$index; queue contains ${queuedItem.mediaId}",
                    )
                    return@onMain
                }
                val existing = queuedItem.localConfiguration?.customCacheKey?.let(preparedStreams::get)
                    ?: preparedStreams.values.firstOrNull {
                        it.url == queuedItem.localConfiguration?.uri?.toString()
                    }
                if (existing != null && !existing.isExpired() && !isWorthSwapping(existing, stream)) {
                    return@onMain
                }
                registerPreparedStream(stream)
                stagePendingQuality(track.mediaIdKey(), stream)
                track.videoId?.let { stagePendingQuality(it, stream) }
                val updatedItem = track.toMediaItem(stream)
                replaceMediaItemPreservingShuffle(index, updatedItem)
                if (crossfadeStandbyArmed && standbyIndex == index && outgoingPlayer == null) {
                    armCrossfadeStandby(index, updatedItem)
                }
            }
        }
        override fun armStandbyForNext(index: Int, track: PlayableTrack) {
            onMain {
                // AutoMix prepares at the format-specific lead time and analyzed cue.
                if (automixEnabled || outgoingPlayer != null || player.repeatMode == Player.REPEAT_MODE_ONE) return@onMain
                if (index !in 0 until player.mediaItemCount || index == player.currentMediaItemIndex) return@onMain
                val nextItem = player.getMediaItemAt(index)
                if (nextItem.mediaId != track.mediaIdKey()) return@onMain
                armCrossfadeStandby(index, nextItem)
            }
        }
        override fun isStandbyReady(index: Int): Boolean {
            val standby = currentStandby()
            if (Looper.myLooper() != Looper.getMainLooper() || !playerDelegate.isInitialized()) return false
            if (index != player.nextMediaItemIndex || index != standbyIndex || index !in 0 until player.mediaItemCount) return false
            val expectedMediaId = player.getMediaItemAt(index).mediaId
            return standby != null && crossfadeStandbyArmed &&
                standby.currentMediaItem?.mediaId == expectedMediaId &&
                standby.playbackState == Player.STATE_READY
        }
        override fun triggerAutoTransition(overlapMs: Long) {
            onMain {
                if (automixEnabled || outgoingPlayer != null || player.repeatMode == Player.REPEAT_MODE_ONE) return@onMain
                val effectiveBitPerfect = bitPerfectEnabled && !isSpatialAudioCodec(_state.value.audioCodec)
                val standby = currentStandby()
                val nextIndex = player.nextMediaItemIndex
                if (effectiveBitPerfect || !crossfadeEnabled) {
                    if (nextIndex != C.INDEX_UNSET && nextIndex in 0 until player.mediaItemCount) {
                        resolveAndPlayQueueItem(nextIndex)
                    }
                    return@onMain
                }
                val expectedMediaId = nextIndex.takeIf { it in 0 until player.mediaItemCount }
                    ?.let { player.getMediaItemAt(it).mediaId }
                val standbyMatchesNext = standby != null && crossfadeStandbyArmed &&
                    standbyIndex == nextIndex && expectedMediaId != null &&
                    standby.currentMediaItem?.mediaId == expectedMediaId
                if (standby != null && standbyMatchesNext && standby.playbackState == Player.STATE_READY) {
                    autoDJStandbyFallbackJob?.cancel()
                    autoDJStandbyFallbackJob = null
                    handOffCrossfade(standby, overlapMs, null)
                } else if (standby != null && standbyMatchesNext && standby.playbackState == Player.STATE_BUFFERING) {
                    scheduleAutoDJStandbyFallback(nextIndex, player.currentMediaItemIndex, overlapMs)
                } else if (nextIndex != C.INDEX_UNSET && nextIndex in 0 until player.mediaItemCount) {
                    android.util.Log.w("MusicPlayer", "AutoDJ standby did not match the queued next item; starting queue item directly")
                    resolveAndPlayQueueItem(nextIndex)
                }
            }
        }
        override fun setLateTrackBuffering(isWaiting: Boolean) {
            onMain {
                // Prefetch status belongs to the DJ monitor. Only the live player owns the spinner.
                _state.update { it.copy(autoDJStatus = currentAutoDJStatusString()) }
            }
        }
        override fun skipToNextPlayableItem(failedIndex: Int) {
            onMain {
                if (failedIndex in _state.value.queue.indices) {
                    scheduleUnavailableMediaSkip(
                        failedIndex,
                        _state.value.queue[failedIndex].mediaIdKey(),
                        playRequestGeneration.get(),
                        Exception("AutoDJ skip unplayable track"),
                        allowAutoSkip = true
                    )
                }
            }
        }
        override fun requestQueueRefill() {
            onMain {
                val index = _state.value.currentIndex
                if (index >= 0) {
                    extendDiscoverQueueIfNeeded(index)
                    extendRadioQueueIfNeeded(index)
                }
            }
        }
    }
    private val _state = MutableStateFlow(MusicPlayerState())
    val state: StateFlow<MusicPlayerState> = _state.asStateFlow()
    private val _visualBeatLevel = MutableStateFlow(0f)
    val visualBeatLevel: StateFlow<Float> = _visualBeatLevel.asStateFlow()
    private var visualBassEnv = 0f
    private var visualBassCrest = 0.28f

    private fun updateVisualBeatEnvelope(packedTelemetry: Int) {
        val bassPeak = (((packedTelemetry ushr 16) and 0xFFFF) / 10000f).coerceIn(0f, 1.5f)
        val transientSnap = ((packedTelemetry and 0xFFFF) / 10000f).coerceIn(0f, 1.5f)
        val combinedPeak = (0.70f * bassPeak + 0.30f * transientSnap)
        visualBassCrest = maxOf(combinedPeak, visualBassCrest * 0.992f).coerceAtLeast(0.16f)
        val normalized = (combinedPeak / visualBassCrest).coerceIn(0f, 1f)
        val alpha = if (normalized > visualBassEnv) 0.60f else 0.22f
        visualBassEnv += alpha * (normalized - visualBassEnv)
        val clipped = if (visualBassEnv < 0.015f) 0f else visualBassEnv.coerceIn(0f, 1f)
        _visualBeatLevel.value = clipped
    }
    val chromeState: StateFlow<PlaybackChromeState> = state
        .map {
            PlaybackChromeState(
                current = it.current,
                sourceLabel = it.sourceLabel,
                isPlaying = it.isPlaying,
                isBuffering = it.isBuffering,
                queueSize = it.queue.size,
                shuffleEnabled = it.shuffleEnabled,
                isLossless = it.isLossless,
                audioCodec = it.audioCodec,
                sleepTimerRemainingMs = it.sleepTimerRemainingMs,
            )
        }
        .distinctUntilChanged()
        .stateIn(applicationScope, SharingStarted.Eagerly, PlaybackChromeState())
    val progressState: StateFlow<PlaybackProgressState> = state
        .map {
            val dur = if (it.durationMs > 0L) it.durationMs else (it.current?.durationMs ?: findKnownDuration(it.current) ?: 0L)
            PlaybackProgressState(positionMs = it.positionMs, durationMs = dur)
        }
        .distinctUntilChanged()
        .stateIn(applicationScope, SharingStarted.Eagerly, PlaybackProgressState())

    private var errorRetryCount = 0
    private var retryMediaId: String? = null
    private val losslessBypassMediaIds = ConcurrentHashMap.newKeySet<String>()
    // Written by the settings collector, read on the main thread.
    @Volatile
    private var bitPerfectEnabled = false
    /** PCM rate reported by the decoder. Wins over a catalog tag that guessed 44.1. */
    @Volatile
    private var decodedSampleRateHz = 0
    /**
     * Whether the native layer actually honors the current Bit-Perfect
     * request (read back after every [updateBitPerfectState], not just the
     * DataStore wish). The verdict ANDs this with the sinks' direct-path
     * state so the badge can never claim Bit-Perfect on a pref alone.
     */
    @Volatile
    private var nativeBitPerfectApplied = false
    /** Previous system level saved when DAC mode auto-maxed it; -1 = untouched. */
    private var savedSystemVolume = -1
    private var dacVolumeManaged = false
    private val audioManager: AudioManager? by lazy {
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    /** Every ExoPlayer audio sink, so DAC routing/rate follow player rebuilds. */
    private val audioSinks = CopyOnWriteArrayList<NativeProcessingAudioSink>()
    /** Sink ownership is kept so native master/deck roles follow the player swap. */
    private val autoMixSinksByPlayer = IdentityHashMap<ExoPlayer, List<NativeProcessingAudioSink>>()
    /** True while the usbdevfs exclusive session owns output. */
    @Volatile private var usbExclusiveSinkActive = false
    @Volatile private var usbExclusivePrefEnabled = false
    /** System audio-effects mode pref (Settings -> Experimental, default OFF). */
    @Volatile private var systemEffectsModePref = false
    /** Effective mode: pref ON and on a mixer route (bypass routes suspend). */
    @Volatile private var systemEffectsEffective = false
    private val systemEffectsBridge by lazy { SystemEffectsBridge(appContext) }
    private val musicHapticsEngine by lazy { MusicHapticsEngine(appContext) }
    private val smartRouteProfileManager by lazy {
        SmartRouteProfileManager(appContext, settingsPreferences, equalizerPreferences, applicationScope)
    }

    fun setMusicHapticsEnabled(enabled: Boolean) {
        musicHapticsEngine.setEnabled(enabled)
    }

    fun isMusicHapticsEnabled(): Boolean = musicHapticsEngine.enabled

    fun setSmartRouteAutoSwitchEnabled(enabled: Boolean) {
        smartRouteProfileManager.setAutoSwitchEnabled(enabled)
    }

    fun isSmartRouteAutoSwitchEnabled(): Boolean = smartRouteProfileManager.autoSwitchEnabled

    /** AudioDeviceInfo id currently requested via setPreferredDevice, if any. */
    private var routedDacDeviceId: Int? = null

    /** True when a Bluetooth A2DP or BLE Audio output route is active. */
    @Volatile private var bluetoothA2dpActive = false
    @Volatile private var bluetoothDeviceName: String? = null

    private fun findBluetoothOutputDevice(): AudioDeviceInfo? = runCatching {
        audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { device ->
            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    device.type == AudioDeviceInfo.TYPE_BLE_BROADCAST)
        }
    }.getOrNull()

    private fun registerBluetoothRouteCallback() {
        val am = audioManager ?: return
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                syncBluetoothAacOptimization()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                syncBluetoothAacOptimization()
            }
        }
        syncBluetoothAacOptimization()
        am.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
    }

    @MainThread
    private fun syncBluetoothAacOptimization() {
        val btDevice = findBluetoothOutputDevice()
        val dac = usbDacMonitor.state.value.dac
        // USB DAC takes priority over Bluetooth if both are attached
        val isBtRoute = btDevice != null && (dac == null || !dac.hasUsbPeripheral)
        val prevBtRoute = bluetoothA2dpActive
        bluetoothA2dpActive = isBtRoute
        bluetoothDeviceName = btDevice?.productName?.toString()

        // Push -1.2 dBFS True-Peak Headroom to primary & crossfade standby C++ engines
        val headroomPref = cachedMiscSettings.bluetoothHeadroomEnabled
        val enableHeadroom = isBtRoute && headroomPref && !bitPerfectEnabled
        runCatching { nativeAudioEngine.get().setBluetoothAacOptimization(enableHeadroom) }
        runCatching { secondaryNativeEngine?.setBluetoothAacOptimization(enableHeadroom) }

        // Auto-switch Clarity voicing (SPEAKER / HEADPHONE / DAC) & per-device EQ curve
        if (settingsLoaded && !systemEffectsEffective && !bitPerfectEnabled) {
            smartRouteProfileManager.onRouteChanged(
                bluetoothActive = isBtRoute,
                bluetoothName = bluetoothDeviceName,
                usbDacName = dac?.name,
                hasUsbDac = dac?.hasUsbPeripheral == true,
                applyClarityPresetToEngines = { preset ->
                    runCatching { nativeAudioEngine.get().setClarityPreset(preset) }
                    runCatching { secondaryNativeEngine?.setClarityPreset(preset) }
                },
            )
        }

        if (prevBtRoute != isBtRoute) {
            android.util.Log.i(
                "MusicPlayer",
                "Bluetooth AAC Optimization: active=$enableHeadroom device='${bluetoothDeviceName ?: "none"}' (-1.2 dBFS headroom + 48kHz lock)",
            )
            applyDacRoutingFor(currentSourceRateHz())
            updateSignalPath()
        }
    }
    private val healthTracker = StreamHealthTracker()
    private var lastHealthTrackKey: String? = null
    private var lastSignalPathMs = 0L
    /**
     * Last explicit seek target + when it was issued. ExoPlayer applies seeks
     * asynchronously: for a few hundred ms after seekTo() it still reports
     * the pre-seek position, which the ticker would flash onto the slider
     * (jump back, then jump forward). [settleSeekPosition] masks those stale
     * reads with the target until the window expires or the track changes.
     */
    @Volatile private var lastSeekTargetMs = -1L
    @Volatile private var lastSeekAtElapsedMs = 0L
    @Volatile private var playheadPosMs = 0L
    @Volatile private var playheadWallMs = 0L
    @Volatile private var playheadMoving = false
    @Volatile private var playheadKey: String? = null
    private val _signalPath = MutableStateFlow(SignalPathReport.initial())
    /** Verified signal-path report; BIT-PERFECT shows only when all checks pass. */
    val signalPath: StateFlow<SignalPathReport> = _signalPath.asStateFlow()
    val usbDacState: StateFlow<UsbDacMonitor.State> = usbDacMonitor.state
    private val resolvingMediaIds = ConcurrentHashMap<String, Long>()
    private val preparedStreams = ConcurrentHashMap<String, ResolvedStream>()

    /**
     * Stream resolved for a track we are about to hand over to ExoPlayer, plus
     * the mediaId it belongs to.
     *
     * [takeOverPlayback] calls `seekToDefaultPosition`, which fires
     * [onMediaItemTransition]; that callback resets the quality fields so the
     * pill can never show the previous song's format. With the decoder no longer
     * permitted to write depth, that reset was the last chance to wipe a
     * perfectly good resolved depth, and the republish that used to run
     * afterwards only fired when `preparedStreams[customCacheKey]` happened to
     * resolve. Stashing the stream here lets the transition reset hand the
     * depth straight back, so the pill is correct from the first frame
     * regardless of cache-key bookkeeping.
     */
    private val pendingQualities = ConcurrentHashMap<String, ResolvedStream>()

    private fun stagePendingQuality(mediaId: String, stream: ResolvedStream) {
        pendingQualities[mediaId] = stream
    }

    /** Stashed stream for [mediaId], clearing the stash so it is used once. */
    private fun consumePendingQuality(mediaId: String): ResolvedStream? {
        return pendingQualities.remove(mediaId)
    }

    /**
     * Known track durations (ms) keyed by MediaItem customCacheKey and by
     * mediaId/videoId. ExoPlayer reports TIME_UNSET until it has parsed
     * enough of a throttled progressive stream to infer duration — for some
     * YouTube WebM/MP4 URLs that takes 30-40s, during which the progress bar
     * sat frozen at 0 with seeking disabled. Seeding the resolve-time
     * duration here (approxDurationMs / lossless durationSeconds / the exact
     * player duration once learned) keeps progress + seek alive from t=0.
     */
    private val knownDurations = ConcurrentHashMap<String, Long>()

    /**
     * Media id of the item that produced the currently published
     * [MusicPlayerState.durationMs]. A published duration is only reusable while
     * this still matches the item playing: without it, the outgoing track's
     * length became the incoming track's seek-bar ceiling *and* its crossfade
     * timer, which handed off to the next item seconds into a full-length track.
     * Written and read on the main thread alongside the state it describes.
     */
    private var durationOwnerMediaId: String? = null

    private val mediaCache: Cache by lazy {
        val cacheDir = java.io.File(appContext.cacheDir, "media_stream_cache")
        // Bounded playback buffer, not an offline library. LRU eviction keeps
        // recent rewind/next-track data while preventing multi-GB growth.
        val evictor = LeastRecentlyUsedCacheEvictor(MEDIA_STREAM_CACHE_BYTES)
        val dbProvider = StandaloneDatabaseProvider(appContext)
        SimpleCache(cacheDir, evictor, dbProvider)
    }

    private val cacheDataSourceFactory: CacheDataSource.Factory by lazy {
        val httpUpstream = DefaultHttpDataSource.Factory()
            .setUserAgent(YOUTUBE_WEB_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(6_000)
            .setReadTimeoutMs(8_000)
            .setContentTypePredicate(HttpDataSource.REJECT_PAYWALL_TYPES)
            .setDefaultRequestProperties(
                mapOf(
                    "Accept" to "audio/*,*/*;q=0.8",
                    "Accept-Encoding" to "identity",
                ),
            )
        val defaultDataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(appContext, httpUpstream)
        CacheDataSource.Factory()
            .setCache(mediaCache)
            .setUpstreamDataSourceFactory(defaultDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    // Sample the outgoing track before a transition replaces its metadata.
    private val listeningSession = ListeningSession()

    private fun recordLocalListenSignal(reason: Int) {
        val previousTrack = _state.value.current
        val listenedMs = listeningSession.finish(previousTrack, SystemClock.elapsedRealtime())
        if (previousTrack == null || listenedMs < 500L) return
        val duration = _state.value.durationMs
        val reachedEnd = duration > 0L && listenedMs * _state.value.speed >= duration * 0.85
        val automatic = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        // An early DJ transition is neither a skip nor a full play.
        val completedNaturally = reachedEnd || (automatic && duration <= 0L)
        val wasSkip = !automatic && !completedNaturally
        applicationScope.launch(Dispatchers.IO) {
            val repo = songPlayStatsRepository.get()
            repo.recordListenedMs(
                title = previousTrack.title,
                artist = previousTrack.artist,
                videoId = previousTrack.videoId,
                artworkUrl = previousTrack.artworkUrl,
                listenedMs = listenedMs,
                completed = completedNaturally,
            )
            if (wasSkip) {
                repo.recordSkip(previousTrack.title, previousTrack.artist, previousTrack.videoId)
            }
        }
    }

    private val listener: Player.Listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (player === this@MusicPlayer.player) {
                if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
                    events.contains(Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)
                ) {
                    // A buffering incoming deck still intends to play. Keep the outgoing audio
                    // alive through the refill, but honor pause and audio-focus suppression.
                    outgoingPlayer?.playWhenReady = player.playWhenReady &&
                        player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                }
                refresh(player)
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
                    runCatching { autoDJController.get().onQueueChanged() }
                }
            }
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (isCasting) return
            if (!playerDelegate.isInitialized()) return
            val stateName = when (playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> "UNKNOWN($playbackState)"
            }
            android.util.Log.i("MusicPlayer", "Playback state changed: $stateName, isPlaying=${player.isPlaying}, currentPos=${player.currentPosition}ms / ${player.duration}ms, bufferedPos=${player.bufferedPosition}ms, track='${_state.value.current?.title}'")
            if (playbackState == Player.STATE_BUFFERING) {
                PlaybackStartupLog.prepareEnd()
                android.util.Log.w("MusicPlayer", "Track BUFFERING / STALLED: '${_state.value.current?.title}' at ${player.currentPosition}ms (buffered=${player.bufferedPosition}ms)")
            }
            if (playbackState == Player.STATE_READY) {
                if (_state.value.isMixRecovering && outgoingPlayer == null) {
                    _state.update { it.copy(isMixRecovering = false) }
                }
                PlaybackStartupLog.prepareEnd()
                PlaybackStartupLog.ready()
                onMain { runStartupFollowUp() }
            }
            // Natural-end safety net: ExoPlayer auto-advances while a next
            // window exists, but when the queue truly ends — or the next
            // placeholder failed to open and ExoPlayer gave up — playback
            // parks in STATE_ENDED with isPlaying=false and never moves.
            // Users saw "song is over, never skips to next". Force a
            // lossless-first advance; the call is debounced and a no-op
            // when ExoPlayer already moved on.
            if (playbackState == Player.STATE_ENDED) {
                if (player.repeatMode == Player.REPEAT_MODE_ONE || _state.value.repeatMode == Player.REPEAT_MODE_ONE) {
                    onMain {
                        runCatching {
                            player.seekTo(player.currentMediaItemIndex, 0L)
                            player.prepare()
                            player.play()
                        }
                        resetPlayhead(0L, _state.value.current?.mediaIdKey())
                        _state.update { it.copy(positionMs = 0L, isPlaying = true) }
                    }
                } else {
                    android.util.Log.i("MusicPlayer", "Playback STATE_ENDED for '${_state.value.current?.title}' -> advancing to next")
                    onMain { handleNaturalTrackEnd() }
                }
            }
            refresh(player)
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                unavailableSkipJob?.cancel()
                unavailableSkipJob = null
                player.currentMediaItem?.mediaId?.let {
                    unavailableMediaIds.remove(it)
                    unavailableAttemptCounts.remove(it)
                }
            }
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (isCasting) return
            // In-place quality swap replaces the playing item with the same
            // song at the same position from a better source. It reports as
            // a playlist change but is not the queue moving on: skip history,
            // scrobble and re-resolve bookkeeping for it.
            if ((reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED ||
                 reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) &&
                mediaItem?.mediaId != null &&
                mediaItem.mediaId == swappingMediaId
            ) {
                swappingMediaId = null
                return
            }
            recordLocalListenSignal(reason)
            // Settle target or sanitize raw position from ExoPlayer
            val rawPos = player.currentPosition.coerceAtLeast(0L)
            val seekSettling = lastSeekTargetMs >= 0L &&
                (SystemClock.elapsedRealtime() - lastSeekAtElapsedMs <= SEEK_SETTLE_WINDOW_MS)
            val targetPos = when {
                seekSettling -> lastSeekTargetMs
                else -> if (rawPos > 1_500L) 0L else rawPos
            }
            lastSeekTargetMs = -1L
            playheadPosMs = targetPos
            playheadWallMs = SystemClock.elapsedRealtime()
            // Natural advances (track end, repeat-all wrap, crossfade
            // handoff) are the only transitions the explicit next()/queue-tap
            // paths don't record — manual seeks arrive as SEEK, not AUTO.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                recordHistory(_state.value.current?.mediaIdKey())
            }
            if (mediaItem != null) {
                val selectedMediaId = _state.value.current?.mediaIdKey()
                val isResolvingUserSelection = playRequest?.isActive == true ||
                    resolvingMediaIds.containsValue(playRequestGeneration.get())
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                    isResolvingUserSelection &&
                    selectedMediaId != null &&
                    mediaItem.mediaId != selectedMediaId
                ) {
                    android.util.Log.d("MusicPlayer", "Ignoring auto-transition to ${mediaItem.mediaId} while user selection $selectedMediaId is in flight")
                    player.pause()
                    return
                }
                losslessBypassMediaIds.retainAll(setOf(mediaItem.mediaId))
                if (retryMediaId != mediaItem.mediaId) {
                    retryMediaId = mediaItem.mediaId
                    errorRetryCount = 0
                }
                val currentIndex = player.currentMediaItemIndex
                val currentTrack = mediaItem.toPlayableTrack()
                playheadKey = currentTrack.mediaIdKey()
                updatePlayerWakeMode(currentTrack)
                val currentQueue = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toPlayableTrack() }
                // The stream we staged for this exact mediaId, if any. Taken
                // before the reset so the badge survives it.
                val stagedQuality = consumePendingQuality(mediaItem.mediaId)
                    ?: currentTrack.mediaIdKey().let(::consumePendingQuality)
                    ?: currentTrack.videoId?.let(::consumePendingQuality)
                val stream = stagedQuality
                    ?: mediaItem.localConfiguration?.customCacheKey?.let(preparedStreams::get)
                    ?: preparedStreams.values.firstOrNull { it.url == mediaItem.localConfiguration?.uri?.toString() }
                    ?: findPreparedStreamFor(currentTrack, currentTrack.videoId, currentTrack.mediaIdKey() in losslessBypassMediaIds)
                _state.update {
                    it.copy(
                        current = currentTrack,
                        currentIndex = currentIndex,
                        positionMs = targetPos,
                        bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0L),
                        durationMs = effectiveDuration(player.duration, player, it.durationMs),
                        queue = if (currentQueue.isNotEmpty()) currentQueue else it.queue,
                        isBuffering = player.playWhenReady && (
                            player.playbackState == Player.STATE_BUFFERING ||
                                (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0)
                            ),
                        error = null,
                        audioCodec = stream?.audioCodec,
                        bitrateKbps = stream?.bitrateKbps,
                        isLossless = stream?.isLossless == true,
                        bitDepth = stream?.bitDepth,
                        samplingRateKHz = if (isSpatialAudioCodec(stream?.audioCodec)) 48.0 else stream?.samplingRateKHz,
                    )
                }
                decodedSampleRateHz = 0
                stream?.let { s ->
                    publishResolvedQuality(s, expectedMediaId = mediaItem.mediaId)
                    applyDacRoutingFor(dacRateFor(s), s.audioCodec)
                    if (!s.isLossless && s.audioCodec != "DOLBY ATMOS") {
                        scheduleQualityUpgrade(
                            track = currentTrack,
                            expectedMediaId = mediaItem.mediaId,
                            generation = playRequestGeneration.get(),
                            currentStream = s,
                        )
                    }
                } ?: run {
                    applyDacRoutingFor(currentSourceRateHz())
                }
                if (outgoingPlayer == null) cancelCrossfade()
                // Queue placeholders are intentionally non-playable until
                // their signed stream has been resolved. Resolve an item
                // before Media3 can attempt to open its neonsong:// URI.
                val prepared = stream
                    ?: mediaItem.localConfiguration?.customCacheKey?.let(preparedStreams::get)
                    ?: preparedStreams.values.firstOrNull { it.url == mediaItem.localConfiguration?.uri?.toString() }
                    ?: findPreparedStreamFor(currentTrack, currentTrack.videoId, currentTrack.mediaIdKey() in losslessBypassMediaIds)
                if (mediaItem.localConfiguration?.uri?.scheme == "neonsong" || prepared?.isExpired() == true) {
                    // During lazy-player construction a restored queue is
                    // installed before the lazy value is published. Defer
                    // resolution until the first explicit playback action.
                    if (playerDelegate.isInitialized()) {
                        resolveAndPlayQueueItem(currentIndex)
                    }
                    return
                }
                if (currentTrack.playbackUrl != null) {
                    applicationScope.launch(Dispatchers.IO) {
                        publishLocalTrackQuality(currentTrack)
                    }
                }
                updateBitPerfectState()
                enrichUpcomingQueue(currentIndex)
                scheduleDeferredRecommendations()
                val nextIndex = if (player.shuffleModeEnabled) {
                    player.nextMediaItemIndex
                } else {
                    currentIndex + 1
                }
                if (nextIndex != C.INDEX_UNSET && nextIndex in 0 until player.mediaItemCount) {
                    preloadNextTrack(nextIndex, player.getMediaItemAt(nextIndex).toPlayableTrack())
                }
                runCatching {
                    autoDJController.get().onTrackTransition(currentIndex)
                }
            }
        }
        override fun onPlayerError(error: PlaybackException) {
            if (isCasting) return
            cancelCrossfade()
            resolutionRequests.clear()
            val currentTrack = _state.value.current
            val currentPos = player.currentPosition.coerceAtLeast(0)
            android.util.Log.e("MusicPlayer", "Playback ERROR on track '${currentTrack?.title}': code=${error.errorCodeName} (${error.errorCode}), msg=${error.message}, pos=${currentPos}ms", error)
            // A track that demonstrably played must never be auto-skipped as
            // "unavailable": mid-stream failures (throttled/rotated URLs,
            // network blips) are transient, while genuinely dead tracks fail
            // before producing audible playback. Holding with tap-to-retry
            // stops one bad stretch from eating the whole queue 3s at a time.
            val playedAudibly = currentPos >= MIN_AUDIBLE_PLAYBACK_MS
            val trackVideoId = currentTrack?.videoId
            val failedIndex = player.currentMediaItemIndex
            val failedMediaId = player.currentMediaItem?.mediaId
            val selectedMediaId = currentTrack?.mediaIdKey()
            val selectedResolution = selectedMediaId?.let(resolvingMediaIds::get)

            if (failedMediaId != null && selectedMediaId != null && failedMediaId != selectedMediaId) {
                android.util.Log.d("MusicPlayer", "Ignoring stale player error on discarded track $failedMediaId (selected: $selectedMediaId)")
                return
            }

            if (selectedResolution == playRequestGeneration.get() &&
                (selectedMediaId != failedMediaId || player.currentMediaItem?.localConfiguration?.uri?.scheme == "neonsong")
            ) return
            val rejectedStream = player.currentMediaItem
                ?.localConfiguration
                ?.customCacheKey
                ?.let(preparedStreams::get)
            val customCacheKey = player.currentMediaItem?.localConfiguration?.customCacheKey
            val failedLocalStream = player.currentMediaItem?.localConfiguration?.uri?.scheme in setOf("file", "content")
            val failedLosslessStream = !failedLocalStream && (rejectedStream?.isLossless
                ?: customCacheKey?.startsWith("lossless:")
                ?: _state.value.isLossless)
            val rejectedYouTubeCandidate = rejectedStream?.youtubeCandidate
            val videoId = rejectedYouTubeCandidate?.videoId ?: trackVideoId
            val httpStatus = error.httpStatusCodeOrNull()

            if (currentTrack?.playbackUrl != null && failedMediaId?.startsWith("local:") == true) {
                _state.update { it.copy(error = error.message ?: "Local file playback error (${error.errorCodeName})", isPlaying = false, isBuffering = false) }
                scheduleUnavailableMediaSkip(failedIndex, failedMediaId, failure = error, allowAutoSkip = !playedAudibly)
                return
            }

            rejectedStream?.let {
                logStreamEvent(
                    stage = "player-error",
                    stream = it,
                    retry = errorRetryCount,
                    httpStatus = httpStatus,
                    error = error,
                )
            } ?: currentTrack?.let { logResolutionFailure(it, "player-error", errorRetryCount, error) }

            if (failedLosslessStream) {
                if (failedMediaId != null) {
                    losslessBypassMediaIds += failedMediaId
                }
            } else if (!failedLocalStream && !videoId.isNullOrBlank()) {
                if (rejectedYouTubeCandidate == null) innerTube.invalidateCache(videoId)
                innerTube.reportPlaybackFailure(videoId, rejectedYouTubeCandidate)
                currentTrack?.playbackIdentity()?.takeIf { it.youtubeVideoId == videoId }?.let { identity ->
                    streamResolver.cache.invalidate(identity)
                }
            }

            val confirmedUnplayable = isExplicitlyUnplayableFailure(error)

            if (currentTrack != null &&
                errorRetryCount < MAX_PLAYBACK_RETRIES &&
                (failedLocalStream || failedLosslessStream || confirmedUnplayable || isRetryablePlaybackFailure(error))
            ) {
                errorRetryCount++
                val retry = errorRetryCount
                val generation = playRequestGeneration.incrementAndGet()
                playRequest?.cancel()
                cancelActiveUpgrade()
                playRequest = applicationScope.launch(Dispatchers.IO) {
                    var retryResolutionFailure: Throwable? = null
                    try {
                        rejectedStream?.cacheKey?.let { cacheKey ->
                            runCatching { mediaCache.removeResource(cacheKey) }
                            preparedStreams.remove(cacheKey)
                        }
                        val retryDelayMs = if (failedLocalStream || failedLosslessStream) 0L else playbackRetryDelayMs(error, retry)
                        if (retryDelayMs > 0L) delay(retryDelayMs)
                        currentCoroutineContext().ensureActive()
                        val updated = currentTrack.copy(
                            playbackUrl = null,
                            playbackMimeType = null,
                        )
                        val stream = resolveTrackAudioStream(
                            track = updated,
                            allowLocalDownloads = false,
                            videoId = videoId,
                            allowLossless = failedMediaId !in losslessBypassMediaIds,
                            excludedLosslessUrls = if (failedLosslessStream) {
                                setOfNotNull(rejectedStream?.url)
                            } else emptySet(),
                        )
                        withContext(Dispatchers.Main.immediate) {
                            if (generation != playRequestGeneration.get() ||
                                player.currentMediaItemIndex != failedIndex ||
                                player.currentMediaItem?.mediaId != failedMediaId
                            ) {
                                return@withContext
                            }
                            if (failedIndex in 0 until player.mediaItemCount) {
                                registerPreparedStream(stream)
                                publishResolvedQuality(stream, expectedMediaId = failedMediaId)
                                applyDacRoutingFor(dacRateFor(stream))
                                logStreamEvent("player-retry", stream, retry = retry)
                                cacheCurrentTrackStream(stream)
                                replaceMediaItemPreservingShuffle(failedIndex, updated.toMediaItem(stream))
                                lastSeekTargetMs = currentPos
                                lastSeekAtElapsedMs = SystemClock.elapsedRealtime()
                                player.seekTo(failedIndex, currentPos)
                                player.prepare()
                                player.play()
                                preloadNextQueueItem(failedIndex)
                                if (!stream.isLossless && stream.audioCodec != "DOLBY ATMOS") {
                                    scheduleQualityUpgrade(
                                        track = updated,
                                        expectedMediaId = failedMediaId ?: updated.mediaIdKey(),
                                        generation = generation,
                                        currentStream = stream,
                                    )
                                }
                            }
                        }
                        return@launch
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (e: Throwable) {
                        retryResolutionFailure = e
                        logResolutionFailure(currentTrack, "player-retry-resolve", retry, e)
                    }
                    withContext(Dispatchers.Main.immediate) {
                        if (generation != playRequestGeneration.get() ||
                            player.currentMediaItemIndex != failedIndex ||
                            player.currentMediaItem?.mediaId != failedMediaId
                        ) {
                            return@withContext
                        }
                        _state.update { it.copy(error = error.message ?: "Playback error (${error.errorCodeName})", isBuffering = false) }
                        val retryProvenUnplayable = retryResolutionFailure != null &&
                            isExplicitlyUnplayableFailure(retryResolutionFailure)
                        scheduleUnavailableMediaSkip(
                            failedIndex = failedIndex,
                            failedMediaId = failedMediaId,
                            expectedGeneration = generation,
                            failure = retryResolutionFailure ?: error,
                            allowAutoSkip = retryProvenUnplayable ||
                                shouldAutoSkipForPlaybackError(error, playedAudibly, confirmedUnplayable),
                        )
                    }
                }
                _state.update { it.copy(isBuffering = true, error = null) }
                return
            }

            _state.update { it.copy(error = error.message ?: "Playback error (${error.errorCodeName})", isBuffering = false) }
            scheduleUnavailableMediaSkip(failedIndex, failedMediaId, failure = error, allowAutoSkip = shouldAutoSkipForPlaybackError(error, playedAudibly, confirmedUnplayable))
        }
    }

    // USB exclusive output is engaged from [applyDacRoutingFor] while
    // Bit-Perfect (or the USB Exclusive toggle) is on and a DAC is granted.
    // The sink graph is always NativeProcessingAudioSink so exclusive can
    // start mid-session without rebuilding ExoPlayer.
    private fun createPlayer(
        engineProvider: () -> NativeAudioEngine?,
        effects: AudioEffectsEngine,
        handleAudioFocus: Boolean,
    ): ExoPlayer {
        val playerSinks = mutableListOf<NativeProcessingAudioSink>()
        val resolving = ResolvingDataSource.Factory(cacheDataSourceFactory) { dataSpec ->
            val placeholder = dataSpec.uri.takeIf { it.scheme == "neonsong" }
            val resolvedPlaceholder = placeholder?.let { uri ->
                val videoId = uri.lastPathSegment.takeIf { uri.host == "youtube" }
                val title = uri.getQueryParameter("title").orEmpty()
                val artist = uri.getQueryParameter("artist").orEmpty()
                val activeVideoId = streamResolver.playback.requested?.youtubeVideoId
                    ?: _state.value.current?.videoId
                if (!videoId.isNullOrBlank() && !activeVideoId.isNullOrBlank() && videoId != activeVideoId) {
                    android.util.Log.i(
                        "NeonSongResolver",
                        "[RESOLVE_IGNORED_STALE] trackId=$activeVideoId youtubeVideoId=$videoId durationMs=-1 elapsedMs=0 loader",
                    )
                    throw java.io.IOException("Ignoring stale placeholder resolve for $videoId")
                }
                val track = when {
                    !videoId.isNullOrBlank() -> _state.value.queue.firstOrNull { it.videoId == videoId }
                        ?: _state.value.current?.takeIf { it.videoId == videoId }
                        ?: PlayableTrack(
                            title = title,
                            artist = artist,
                            videoId = videoId,
                            internalTrackId = streamResolver.playback.requested
                                ?.takeIf { it.youtubeVideoId == videoId }
                                ?.trackId,
                        )
                    else -> _state.value.current?.takeIf { it.videoId.isNullOrBlank() }
                }?.let { resolvedTrack ->
                    resolvedTrack.copy(durationMs = resolvedTrack.durationMs ?: findKnownDuration(resolvedTrack))
                } ?: throw java.io.IOException("Refusing title-only placeholder resolve")
                // Media3 can open the next item before its transition callback.
                // Resolve queue placeholders on its loader thread as well.
                val bypassLossless = track.mediaIdKey() in losslessBypassMediaIds
                // An already-prepared stream for this track skips the blocking
                // re-resolve entirely (worst-case loader stall was 30-90s).
                val preparedHit = findPreparedStreamFor(track, videoId, bypassLossless)
                    ?.takeUnless { hit ->
                        val resolvedId = hit.youtubeCandidate?.videoId
                        !videoId.isNullOrBlank() && resolvedId != null && resolvedId != videoId
                    }
                if (preparedHit != null) {
                    android.util.Log.i("MusicPlayer", "[MEDIA3] loader prepared-hit '${track.title}' key=${preparedHit.cacheKey}")
                    applicationScope.launch(Dispatchers.Main.immediate) {
                        stagePendingQuality(track.mediaIdKey(), preparedHit)
                        track.videoId?.let { stagePendingQuality(it, preparedHit) }
                    }
                    preparedHit
                } else {
                    runCatching {
                        runBlocking(Dispatchers.IO) {
                            resolveTrackAudioStreamWithRetry(track, track.videoId, allowLossless = !bypassLossless).also { resolved ->
                                logStreamEvent("loader-prepared", resolved, retry = 0)
                                android.util.Log.i("MusicPlayer", "[MEDIA3] loader resolved '${track.title}' key=${resolved.cacheKey} codec=${resolved.audioCodec}")
                                applicationScope.launch(Dispatchers.Main.immediate) {
                                    registerPreparedStream(resolved)
                                    stagePendingQuality(track.mediaIdKey(), resolved)
                                    track.videoId?.let { stagePendingQuality(it, resolved) }
                                    val isCurrentlyPlaying = track.mediaIdKey() == _state.value.current?.mediaIdKey()
                                    if (isCurrentlyPlaying) {
                                        publishResolvedQuality(resolved, expectedMediaId = track.mediaIdKey())
                                    }
                                }
                            }
                        }
                    }.getOrElse { failure ->
                        losslessBypassMediaIds += track.mediaIdKey()
                        logResolutionFailure(track, "loader-resolve", 0, failure)
                        null
                    }
                }
            }
            if (placeholder != null && resolvedPlaceholder == null) {
                throw java.io.IOException("Unable to resolve stream for ${placeholder.getQueryParameter("title") ?: placeholder}")
            }
            val stream = resolvedPlaceholder ?: dataSpec.key?.let(preparedStreams::get)
                ?: preparedStreams.values.firstOrNull { it.url == dataSpec.uri.toString() }
            if (stream?.isExpired() == true) {
                throw java.io.IOException("Signed stream expired before open")
            }
            when {
                resolvedPlaceholder != null -> dataSpec.buildUpon()
                    .setUri(resolvedPlaceholder.url)
                    .setKey(resolvedPlaceholder.cacheKey)
                    .build()
                    .withRequestHeaders(resolvedPlaceholder.requestHeaders)
                stream != null -> dataSpec.withRequestHeaders(stream.requestHeaders)
                else -> dataSpec
            }
        }
        val baseLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ if (handleAudioFocus) 45_000 else 1_500,
                /* maxBufferMs = */ if (handleAudioFocus) 120_000 else 5_000,
                /* bufferForPlaybackMs = */ if (handleAudioFocus) 100 else 500,
                /* bufferForPlaybackAfterRebufferMs = */ if (handleAudioFocus) 300 else 800,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(10_000, true)
            .build()
        val renderersFactory = object : DefaultRenderersFactory(appContext) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink {
                val fallbackSink = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(false)
                    .setAudioCapabilities(AudioCapabilities.getCapabilities(context))
                    .build()
                val engine = runCatching(engineProvider).getOrNull()
                val enhancedSink = try {
                    DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(true)
                        .setEnableAudioTrackPlaybackParams(false)
                        .setAudioCapabilities(AudioCapabilities.getCapabilities(context))
                        .build()
                } catch (error: Exception) {
                    android.util.Log.w("MusicPlayer", "Enhanced audio sink unavailable; using PCM16", error)
                    effects.setFallbackRequired(true)
                    DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(false)
                        .setEnableAudioTrackPlaybackParams(false)
                        .setAudioCapabilities(AudioCapabilities.getCapabilities(context))
                        .build()
                } catch (error: LinkageError) {
                    android.util.Log.w("MusicPlayer", "Enhanced audio sink linkage failed; using PCM16", error)
                    effects.setFallbackRequired(true)
                    DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(false)
                        .setEnableAudioTrackPlaybackParams(false)
                        .setAudioCapabilities(AudioCapabilities.getCapabilities(context))
                        .build()
                }
                if (engine?.isAvailable == true) {
                    effects.setFallbackRequired(false)
                } else {
                    effects.setFallbackRequired(true)
                }
                val processorEngine = engine ?: nativeAudioEngine.get()
                return NativeProcessingAudioSink(
                    enhancedDelegate = enhancedSink,
                    fallbackDelegate = fallbackSink,
                    processor = NativePcmAudioProcessor(processorEngine),
                    onPlatformEffectsRequired = effects::setFallbackRequired,
                    usbOutput = if (handleAudioFocus) UsbBitPerfectOutput(audioManager) else null,
                    // The crossfade standby must not share the DAC. Its
                    // volume is 0, and a second configure() retunes the clock
                    // to the next track (44.1 PCM written into a 96 kHz alt).
                    exclusiveUsb = if (handleAudioFocus) exclusiveUsbOutput else null,
                    autoMixEngine = runCatching { nativeAutoMixEngine.get() }.getOrNull(),
                    standbyAutoMixRole = !handleAudioFocus,
                ).also { sink ->
                    sink.setAutoMixEnabled(automixEnabled)
                    sink.setAutoMixActive(handleAudioFocus)
                    playerSinks += sink
                    sink.onConfiguredFormat = { rateHz, _, _ ->
                        // Only the currently active player may publish sample rate and
                        // re-settle bit-perfect/system volume, otherwise the standby deck's
                        // pre-buffered next track would overwrite the playing track's pill.
                        val isActiveSink = activePlayer == null ||
                            autoMixSinksByPlayer[activePlayer]?.contains(sink) == true
                        if (isActiveSink) {
                            onDecodedPcmFormatConfigured(rateHz)
                        }
                    }
                    sink.bitDepthHintProvider = {
                        val s = _state.value
                        val hintRate = s.samplingRateKHz
                            ?: (if (decodedSampleRateHz > 0) decodedSampleRateHz / 1000.0 else 0.0)
                        // Output sizing biases UP safely: an unknown depth must not size a
                        // 16-bit output that would truncate a true 24-bit source,
                        // so only a genuinely reported depth is used as-is and
                        // everything else falls through to the up-biasing
                        // rate guess. A reported 16 is trusted even at >48kHz —
                        // 16/96 and 16/192 are real, and the sources no longer
                        // send a placeholder 16.
                        val hintKnown = s.bitDepth?.takeIf { it > 0 }
                        parseQualityFromCodec(s.audioCodec)?.substringBefore('/')?.toIntOrNull()
                            ?: hintKnown
                            ?: inferBitDepth(s.copy(bitDepth = hintKnown))
                            ?: run {
                                when {
                                    hintRate > 192.0 -> 32
                                    hintRate > 48.0 -> 24
                                    else -> null
                                }
                            }
                    }
                    val isSpatial = isSpatialAudioCodec(_state.value.audioCodec)
                    sink.setBitPerfectRequested(!isSpatial && bitPerfectEnabled)
                    sink.syncExclusiveUsb(handleAudioFocus && exclusiveUsbWanted())
                    audioSinks.add(sink)
                    runCatching {
                        routedDacDeviceId?.let { id -> findOutputDevice(id)?.let(sink::setPreferredDevice) }
                    }
                }
            }

            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>,
            ) {
                // Hardware/platform Dolby Atmos & Spatial audio MediaCodec renderer:
                // Placed ahead of FFmpeg so Android's native Dolby Atmos HAL and Spatializer
                // decode E-AC-3 JOC with hardware dialogue normalization, full volume
                // (no -8 dB FFmpeg downmix attenuation), and system spatial virtualization.
                // Standard codecs (FLAC, Opus, AAC, MP3, Vorbis) return FORMAT_UNSUPPORTED_TYPE
                // here so FFmpeg retains priority for them.
                val dolbySpatialRenderer = object : MediaCodecAudioRenderer(
                    context,
                    mediaCodecSelector,
                    enableDecoderFallback,
                    eventHandler,
                    eventListener,
                    audioSink,
                ) {
                    override fun supportsFormat(
                        mediaCodecSelector: MediaCodecSelector,
                        format: androidx.media3.common.Format,
                    ): Int {
                        val mime = format.sampleMimeType?.lowercase().orEmpty()
                        val codecs = format.codecs?.lowercase().orEmpty()
                        val containerMime = format.containerMimeType?.lowercase().orEmpty()
                        val combined = "$mime $codecs $containerMime"
                        val isDolbyOrSpatial = combined.contains("eac3") || combined.contains("ec-3") ||
                            combined.contains("ec+3") || combined.contains("ac-3") ||
                            combined.contains("ac3") || combined.contains("ac4") ||
                            combined.contains("mha1") || combined.contains("mhm1") ||
                            combined.contains("joc")
                        if (!isDolbyOrSpatial) {
                            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
                        }
                        return super.supportsFormat(mediaCodecSelector, format)
                    }

                    // Force MediaCodec decoding to multichannel 5.1/7.1 PCM instead of compressed
                    // bitstream passthrough so our C++ 16-band EQ, Clarity, and Tube Warmth run!
                    override fun shouldUseBypass(format: androidx.media3.common.Format): Boolean {
                        return false
                    }
                }
                out.add(dolbySpatialRenderer)

                super.buildAudioRenderers(
                    context,
                    extensionRendererMode,
                    mediaCodecSelector,
                    enableDecoderFallback,
                    audioSink,
                    eventHandler,
                    eventListener,
                    out,
                )
            }
        }.apply {
            // FFmpeg-first decoding, the Poweramp/VLC model: every codec the
            // bundled GPL build supports (FLAC 24/96-192, Opus, AAC, MP3,
            // Vorbis) decodes through the same battle-tested software path on
            // every device, eliminating per-OEM platform codec bugs that
            // surface as noise/distortion. setEnableDecoderFallback keeps the
            // platform decoder for anything FFmpeg rejects.
            setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            setEnableDecoderFallback(true)
            setEnableAudioTrackPlaybackParams(false)
            setMediaCodecSelector(accurateAudioMediaCodecSelector)
        }

        return ExoPlayer.Builder(appContext, renderersFactory)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(appContext, extractorsFactory).setDataSourceFactory(resolving)
                    // Module-resolved items carry their Widevine session in
                    // the prepared stream; the session manager (and license
                    // envelope) comes from the module via ModuleDrmFactory.
                    // Everything else plays clear as before.
                    .setDrmSessionManagerProvider { mediaItem ->
                        val stream = mediaItem.localConfiguration?.customCacheKey
                            ?.let(preparedStreams::get)
                        val descriptor = stream?.segmentedDrm
                        if (descriptor?.drm == null) DrmSessionManager.DRM_UNSUPPORTED
                        else moduleDrmFactory.sessionManagerFor(descriptor)
                    },
            )
            .setLoadControl(baseLoadControl)
            .build().also { builtPlayer ->
                autoMixSinksByPlayer[builtPlayer] = playerSinks.toList()
                if (castBrowserAudioMuted) builtPlayer.volume = 0f
            }.apply {
                // Feed ReplayGain container tags into loudness normalization.
                // Additive listener: never touches playback, 0 dB without tags.
                addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                    override fun onAudioInputFormatChanged(
                        eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                        format: androidx.media3.common.Format,
                        decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
                    ) {
                        runCatching { effects.setReplayGainFromFormat(format) }
                        // Crossfade standby or background players must NEVER publish format or rate to active state.
                        if (this@apply !== activePlayer) return
                        // Pre-buffering of the next track in the playlist must NOT leak into the active track's quality pill.
                        if (eventTime.windowIndex != currentMediaItemIndex) return
                        val rateHz = format.sampleRate
                        val sampleMime = format.sampleMimeType?.lowercase().orEmpty()
                        val detectedCodec = when {
                            LosslessMusicApi.isAtmosCodec(sampleMime) -> "DOLBY ATMOS"
                            LosslessMusicApi.isEac3Codec(sampleMime) -> "DOLBY DIGITAL PLUS"
                            LosslessMusicApi.isAc3Codec(sampleMime) -> "DOLBY DIGITAL"
                            sampleMime.contains("mha1") || sampleMime.contains("mhm1") -> "SPATIAL AUDIO"
                            sampleMime.contains("opus") -> "OPUS"
                            sampleMime.contains("flac") -> "FLAC"
                            sampleMime.contains("mp4a") || sampleMime.contains("aac") -> "AAC"
                            sampleMime.contains("mp3") || sampleMime.contains("mpeg") -> "MP3"
                            else -> null
                        }
                        val bitrate = format.bitrate.takeIf { it > 0 }?.let { (it + 500) / 1000 }
                        val manifestDepth = this@apply.currentMediaItem?.localConfiguration?.customCacheKey
                            ?.let(preparedStreams::get)?.url
                            ?.let { runCatching { renditionDepthFromStreamUrl(it) }.getOrNull() }
                        _state.update { snapshot ->
                            var updated = snapshot
                            val isSpatial = isSpatialAudioCodec(detectedCodec) || isSpatialAudioCodec(updated.audioCodec)
                            if (isSpatial) {
                                decodedSampleRateHz = 48000
                                updated = updated.copy(samplingRateKHz = 48.0)
                            } else if (rateHz > 0) {
                                decodedSampleRateHz = rateHz
                                val kHz = rateHz / 1000.0
                                if (updated.samplingRateKHz != kHz) updated = updated.copy(samplingRateKHz = kHz)
                            }
                            // The pill describes the SONG, not the decoder.
                            // format.pcmEncoding is the decoder's OUTPUT width: a
                            // 24-bit FLAC routinely decodes to 16-bit PCM on a
                            // device whose decoder (or mixer) cannot carry more,
                            // so reading it here reported the phone's limits as
                            // the file's depth. Only the source depth already
                            // resolved by publishResolvedQuality / the local
                            // retriever is used, through the shared hi-res rule
                            // (a rate above 48kHz is 24-bit in practice, so a
                            // reported 16 is corrected there).
                            val sourceDepth = manifestDepth
                                ?: resolveDepthForDisplay(
                                    updated.bitDepth,
                                    updated.samplingRateKHz ?: (if (rateHz > 0) rateHz / 1000.0 else null),
                                ) ?: parseQualityFromCodec(updated.audioCodec)?.substringBefore('/')?.toIntOrNull()
                              ?: if ((detectedCodec == "FLAC" || updated.isLossless) && rateHz > 48_000) 24 else null
                            if (isSpatialAudioCodec(detectedCodec)) {
                                updated = updated.copy(audioCodec = detectedCodec, isLossless = false)
                            } else if (!isSpatialAudioCodec(updated.audioCodec) && detectedCodec != null) {
                                val currentIsExplicit = isExplicitQuality(updated.audioCodec, updated.bitDepth, updated.samplingRateKHz)
                                val detectedBadge = when {
                                    detectedCodec == "FLAC" && rateHz > 0 && sourceDepth != null -> {
                                        "$sourceDepth/${formatSampleRateKHz(rateHz / 1000.0)}kHz"
                                    }
                                    detectedCodec == "FLAC" &&
                                        ((sourceDepth ?: 0) > 16 || rateHz > 48_000) -> "HI-RES FLAC"
                                    else -> detectedCodec
                                }
                                val finalCodec = if (detectedCodec == "FLAC") {
                                    if (detectedBadge == "FLAC" && currentIsExplicit && updated.audioCodec?.contains("/") == true) {
                                        updated.audioCodec
                                    } else {
                                        detectedBadge
                                    }
                                } else if (currentIsExplicit && updated.audioCodec != "FLAC" && updated.audioCodec != "HI-RES FLAC" && updated.audioCodec != "LOSSLESS") {
                                    updated.audioCodec
                                } else {
                                    detectedBadge
                                }
                                updated = updated.copy(
                                    audioCodec = finalCodec,
                                    bitDepth = manifestDepth ?: updated.bitDepth ?: sourceDepth,
                                    bitrateKbps = if (detectedCodec == "FLAC") (updated.bitrateKbps ?: bitrate) else (updated.bitrateKbps ?: bitrate ?: if (detectedCodec == "OPUS") 160 else null),
                                    isLossless = detectedCodec == "FLAC",
                                )
                            }
                            android.util.Log.i("MusicPlayer", "AudioInputFormatChanged: mime=${format.sampleMimeType}, rate=${rateHz}Hz, bitrate=${format.bitrate}, detectedCodec=$detectedCodec -> qualityPill=[codec=${updated.audioCodec}, depth=${updated.bitDepth}, bitrate=${updated.bitrateKbps}kbps, rate=${updated.samplingRateKHz}kHz]")
                            updated
                        }
                        if (isSpatialAudioCodec(detectedCodec)) {
                            audioSinks.forEach { sink ->
                                runCatching { sink.setBitPerfectRequested(false) }
                                runCatching { sink.setOutputSampleRateOverride(null) }
                            }
                            onMain {
                                updateBitPerfectState()
                                applyDacRoutingFor(48000, detectedCodec)
                            }
                        }
                    }
                })
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .setAllowedCapturePolicy(C.ALLOW_CAPTURE_BY_ALL)
                        .build(),
                    handleAudioFocus,
                )
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_LOCAL)
                addListener(object : Player.Listener {
                    override fun onAudioSessionIdChanged(audioSessionId: Int) {
                        effects.attach(audioSessionId)
                        runCatching { systemEffectsBridge.onSessionChanged(audioSessionId) }
                        runCatching { musicHapticsEngine.onAudioSessionIdChanged(audioSessionId) }
                    }
                })
            }
    }

    /** Keeps the native master on the outgoing deck until its blend completes. */
    @MainThread
    private fun setAutoMixRoles(active: ExoPlayer?, standby: ExoPlayer?) {
        autoMixSinksByPlayer[active]?.forEach { it.setAutoMixActive(true) }
        autoMixSinksByPlayer[standby]?.forEach { it.setAutoMixActive(false) }
    }

    private fun onDecodedPcmFormatConfigured(rateHz: Int) {
        if (rateHz <= 0) return
        // The sink's format.pcmEncoding (the callback's second argument) is the
        // DECODER's output width, not the song's depth, and is deliberately
        // dropped: the bundled FFmpeg decoder only ever emits
        // ENCODING_PCM_16BIT or ENCODING_PCM_FLOAT, so treating it as source
        // depth relabelled every 24-bit track as 16-bit a moment after playback
        // started. Only the sample rate (preserved end to end) is recorded; the
        // pill's depth comes from publishResolvedQuality / the local retriever,
        // which describe the song itself.
        decodedSampleRateHz = rateHz
        val rateKHz = rateHz / 1000.0
        _state.update { current ->
            val isSpatial = isSpatialAudioCodec(current.audioCodec)
            if (isSpatial) return@update current
            if (current.samplingRateKHz == rateKHz) current else current.copy(samplingRateKHz = rateKHz)
        }
        updateBitPerfectState()
    }

    private val playerDelegate: Lazy<ExoPlayer> = lazy {
        createPlayer({ nativeAudioEngine.get() }, audioEffectsEngine, true)
            .also { restoredPlayer ->
                activePlayer = restoredPlayer
                restoredPlayer.addListener(listener)
                // A persisted queue is UI state, not a reason to touch the
                // device's codec/audio stack during process launch. Hydrate
                // ExoPlayer only when an actual player operation first asks
                // for it. The renderer, sink, DSP and fallback graph above is
                // otherwise identical on every device.
                val restoredSession = pendingRestoredSession
                pendingRestoredSession = null
                if (restoredSession != null && restoredSession.queue.isNotEmpty()) {
                    val restoredIndex = restoredSession.currentIndex.coerceIn(restoredSession.queue.indices)
                    restoredPlayer.setMediaItems(
                        restoredSession.queue.map(PlayableTrack::toMediaItem),
                        restoredIndex,
                        restoredSession.positionMs.coerceAtLeast(0),
                    )
                    restoredPlayer.shuffleModeEnabled = restoredSession.shuffleEnabled
                    restoredPlayer.repeatMode = restoredSession.repeatMode.takeIf {
                        it in Player.REPEAT_MODE_OFF..Player.REPEAT_MODE_ALL
                    } ?: Player.REPEAT_MODE_OFF
                    // A persisted tempo stretch resamples by definition — it
                    // must not survive into a Bit-Perfect session.
                    val restoredSpeed = restoredSession.speed.coerceIn(0.5f, 2f)
                    val restoredPitch = restoredSession.pitch.coerceIn(0.5f, 2f)
                    restoredPlayer.playbackParameters = PlaybackParameters(
                        if (bitPerfectEnabled) 1f else restoredSpeed,
                        if (bitPerfectEnabled) 1f else restoredPitch,
                    )
                    restoredPlayer.pause()
                    val restoredTrack = restoredSession.queue.getOrNull(restoredIndex)
                    restoredPlayer.setWakeMode(determineTargetWakeMode(restoredTrack))
                }
            }
    }

    private val player: ExoPlayer
        get() = activePlayer ?: playerDelegate.value

    init {
        setupSpatializerListener()
        registerBluetoothRouteCallback()
        runCatching { autoDJController.get().attachHost(autoDJHost, applicationScope, streamResolver) }
        runCatching { restorePlaybackSession() }.getOrElse { error ->
            // A corrupt session or OEM media-stack failure must not become a
            // permanent launch-crash loop. Discard only the resumable session.
            android.util.Log.e("MusicPlayer", "Playback restore disabled", error)
            _state.value = MusicPlayerState()
            clearPersistedPlaybackSession()
            false
        }
        ticker = applicationScope.launch(Dispatchers.Main.immediate) {
            while (true) {
                // The ticker is the sole driver of progress-bar updates: it
                // must never die (one escaping exception used to kill the
                // 60ms cadence permanently, leaving the bar to update only on
                // rare player events) and every path must reach the delay
                // below, including crossfade handoffs and track mismatches.
                var cadenceMs = 500L
                try {
                    val usbAlive = !exclusiveUsbOutput.isActive() || exclusiveUsbOutput.isStreamingAudio()
                    // Seek-bar clock keeps running while the track is
                    // BUFFERING (e.g. TIME_UNSET at track start while the
                    // container parses): the notification/system session
                    // extrapolates position from speed and keeps moving, so
                    // freezing the wall clock here pinned the main-player bar
                    // at 0:00 while the notification looked normal. Paused /
                    // ended states still freeze via isPlaying=false.
                    val playingNow = _state.value.isPlaying &&
                        !exclusiveUsbOutput.isPaused() &&
                        usbAlive
                    listeningSession.sample(_state.value.current, playingNow && !_state.value.isBuffering && !isCasting,
                        SystemClock.elapsedRealtime())
                    val playhead = advancePlayhead(playingNow)
                    if (playhead != _state.value.positionMs) {
                        _state.update { it.copy(positionMs = playhead) }
                    }
                    if (!isCasting && exclusiveUsbOutput.isActive()) {
                        // Never touch ExoPlayer here. Its playback thread holds
                        // the player lock inside the blocking USB write, so a
                        // currentPosition read froze the seek bar after the
                        // first buffer and left drift on "measuring…".
                        publishExclusiveDrift()
                        cadenceMs = if (exclusiveUsbOutput.isPaused()) 250L else 60L
                    } else if (isCasting) {
                        val remaining = sleepTimerDeadlineMs?.minus(SystemClock.elapsedRealtime())
                        if (remaining != null && remaining <= 0) {
                            sleepTimerDeadlineMs = null
                            sleepTimerStep = 0
                            pause()
                        }
                        _state.update { it.copy(sleepTimerRemainingMs = remaining?.coerceAtLeast(0)) }
                        castHubOrNull()?.onMusicStateUpdated(_state.value)
                        cadenceMs = 100L
                    } else if (_state.value.current != null && playerDelegate.isInitialized()) {
                        val remaining = sleepTimerDeadlineMs?.minus(SystemClock.elapsedRealtime())
                        if (remaining != null && remaining <= 0) {
                            sleepTimerDeadlineMs = null
                            sleepTimerStep = 0
                            player.pause()
                        }
                        if (outgoingPlayer != null) {
                            cadenceMs = 50L
                        }
                        if (!isCurrentMediaMatch(player, _state.value.current) && !player.isPlaying) {
                            _state.update { it.copy(sleepTimerRemainingMs = remaining?.coerceAtLeast(0)) }
                            cadenceMs = if (player.playWhenReady) 60L else 500L
                        } else {
                            val dur = effectiveDuration(player.duration, player, _state.value.durationMs)
                            val pos = _state.value.positionMs
                            val buf = player.bufferedPosition.coerceAtLeast(0)
                            val sleepRemaining = remaining?.coerceAtLeast(0)

                            if (updateCrossfade(pos)) {
                                cadenceMs = 60L
                            } else {

                    // Steady-state ensure: if the track-start preload failed or
                    // was cancelled, don't wait for the 30s second-chance —
                    // retry every 30s so the next track is resolved well
                    // BEFORE the fade window (crossfade needs processed
                    // bytes, not a last-second scramble). Stops firing once
                    // the item is replaced; also tightens gapless natural
                    // advances, not just fades.
                    if (player.isPlaying && outgoingPlayer == null && preloadJob?.isActive != true) {
                        val nowMs = SystemClock.elapsedRealtime()
                        if (nowMs - lastPreloadRetryMs >= 30_000L) {
                            val upcomingIndex = player.nextMediaItemIndex
                            if (upcomingIndex != C.INDEX_UNSET &&
                                upcomingIndex in 0 until player.mediaItemCount &&
                                upcomingIndex != player.currentMediaItemIndex &&
                                player.getMediaItemAt(upcomingIndex).localConfiguration?.uri?.scheme == "neonsong"
                            ) {
                                lastPreloadRetryMs = nowMs
                                preloadNextQueueItem(player.currentMediaItemIndex)
                            }
                        }
                    }

                    // Second-chance preload: the track-start preload may have
                    // failed, been skipped (paused then) or resolved too slowly.
                    // Without this, the natural transition lands on an
                    // unresolved placeholder -> audible gap, then an error and
                    // an auto-skip to the following song ("glitch then skips").
                    // Fires once per upcoming item inside the last 30s.
                    if (player.isPlaying && dur > 0L) {
                        val remainingMs = dur - pos
                        if (remainingMs in 1..30_000L && preloadJob?.isActive != true) {
                            val upcomingIndex = player.nextMediaItemIndex
                            if (upcomingIndex != C.INDEX_UNSET &&
                                upcomingIndex in 0 until player.mediaItemCount &&
                                upcomingIndex != player.currentMediaItemIndex
                            ) {
                                val upcomingItem = player.getMediaItemAt(upcomingIndex)
                                if (upcomingItem.localConfiguration?.uri?.scheme == "neonsong" &&
                                    upcomingItem.mediaId != latePreloadKey
                                ) {
                                    latePreloadKey = upcomingItem.mediaId
                                    preloadNextQueueItem(player.currentMediaItemIndex)
                                }
                            }
                        }
                    }

                    // End-of-track watchdog: onPlaybackStateChanged(ENDED)
                    // already forces a lossless-first advance, but events can
                    // be missed while the ticker is the only observer (e.g.
                    // crossfade handoff, OEM binder stalls). If ExoPlayer is
                    // parked at ENDED — or pinned READY at the duration tail
                    // with playWhenReady and a next window — drive the same
                    // debounced lossless-first advance. BUFFERING is
                    // deliberately excluded: the next lossless resolve may
                    // still be in flight and must never be skipped for speed.
                    if (player.playbackState == Player.STATE_ENDED) {
                        handleNaturalTrackEnd()
                    } else if (player.duration > 0L &&
                        // Pinned-tail advance only on the TRUE ExoPlayer
                        // duration: a seeded/approximate denominator can sit
                        // below the real end and would otherwise "advance"
                        // mid-track on any transient pause (freeze, then jump
                        // to the next song). Genuine ends still arrive via the
                        // STATE_ENDED branch above.
                        pos >= player.duration - END_OF_TRACK_STALL_THRESHOLD_MS &&
                        player.playWhenReady &&
                        !player.isPlaying &&
                        player.playbackState == Player.STATE_READY &&
                        _state.value.error == null &&
                        player.nextMediaItemIndex != C.INDEX_UNSET
                    ) {
                        handleNaturalTrackEnd()
                    }

                    // Tail-pin watchdog: parked AT the duration tail with
                    // playWhenReady but no ENDED and no advance - BUFFERING
                    // on a stalled next-resolve, or READY-frozen while still
                    // reporting playing. The ENDED branch above, the
                    // pinned-tail advance (!isPlaying only) and the render
                    // watchdog (parked branch needs !isPlaying; rendering
                    // branch treats a frozen clock as "wait longer") all miss
                    // this shape, so the bar sits at -0:00 with Pause showing
                    // until the user taps next. After a grace window, drive
                    // the same debounced lossless-first advance, which no-ops
                    // for repeat-one, paused, actively-resolving, neonsong
                    // placeholders and end-of-queue states.
                    val tailNow = SystemClock.elapsedRealtime()
                    val tailKey = "${player.currentMediaItem?.mediaId}|${player.currentMediaItemIndex}"
                    val tailPinned = player.duration > 0L &&
                        pos >= player.duration - END_OF_TRACK_STALL_THRESHOLD_MS &&
                        player.playWhenReady &&
                        _state.value.error == null &&
                        player.playbackState != Player.STATE_ENDED &&
                        player.nextMediaItemIndex != C.INDEX_UNSET
                    if (!tailPinned || tailKey != tailPinnedKey) {
                        tailPinnedKey = tailKey.takeIf { tailPinned }
                        tailPinnedSinceMs = 0L
                    } else if (tailPinnedSinceMs == 0L) {
                        tailPinnedSinceMs = tailNow
                    } else if (tailNow - tailPinnedSinceMs >= TAIL_PIN_TIMEOUT_MS) {
                        tailPinnedSinceMs = 0L
                        handleNaturalTrackEnd()
                    }

                    // Stream-health sampling: effective clock drift + glitch
                    // watch, 1 Hz while playing. Feeds the signal-path popup.
                    val tickerNow = SystemClock.elapsedRealtime()
                    updateRenderStallWatchdog(tickerNow)
                    val healthPlaying = player.isPlaying || _state.value.isPlaying
                    if (healthPlaying && tickerNow - lastSignalPathMs >= SIGNAL_PATH_TICK_MS) {
                        lastSignalPathMs = tickerNow
                        val exclusiveRate = exclusiveUsbOutput.currentRateHz()
                        if (exclusiveUsbOutput.isActive() && exclusiveRate > 0) {
                            healthTracker.sampleExclusive(
                                exclusiveUsbOutput.framesWritten(),
                                exclusiveRate,
                                tickerNow,
                                true,
                            )
                        } else {
                            healthTracker.sample(pos, tickerNow, true)
                        }
                        updateSignalPath()
                    }

                    if (player.isPlaying && playerDelegate.isInitialized()) {
                        val wantHaptics = musicHapticsEngine.enabled
                        val wantVisualBeat = _visualBeatLevel.subscriptionCount.value > 0
                        if (wantHaptics || wantVisualBeat) {
                            val telemetry = runCatching {
                                val primaryTel = nativeAudioEngine.get().consumeHapticTelemetry()
                                val secondaryTel = secondaryNativeEngine?.consumeHapticTelemetry() ?: 0
                                if (player === secondaryPlayer && secondaryTel != 0) secondaryTel else primaryTel
                            }.getOrDefault(0)
                            if (wantHaptics) {
                                musicHapticsEngine.pollAndFire(telemetry, player.isPlaying)
                            }
                            if (wantVisualBeat) {
                                updateVisualBeatEnvelope(telemetry)
                            }
                        } else if (_visualBeatLevel.value > 0f) {
                            visualBassEnv = 0f
                            _visualBeatLevel.value = 0f
                        }
                        val effectiveBitPerfect = bitPerfectEnabled && !isSpatialAudioCodec(_state.value.audioCodec)
                        val djTransitionMs = if (crossfadeEnabled && !automixEnabled && !effectiveBitPerfect) crossfadeDurationMs else 0L
                        runCatching {
                            autoDJController.get().onPlaybackTick(
                                currentPositionMs = pos,
                                durationMs = dur,
                                isPlaying = player.isPlaying,
                                transitionDurationMs = djTransitionMs,
                            )
                        }
                    } else if (_visualBeatLevel.value > 0f) {
                        visualBassEnv = 0f
                        _visualBeatLevel.value = 0f
                    }

                    val previous = _state.value
                    val unchanged = previous.positionMs == pos &&
                        previous.bufferedPositionMs == buf &&
                        previous.durationMs == dur &&
                        previous.sleepTimerRemainingMs == sleepRemaining
                    if (!unchanged) {
                                _state.update {
                                    it.copy(
                                        positionMs = pos,
                                        bufferedPositionMs = buf,
                                        durationMs = dur,
                                        sleepTimerRemainingMs = sleepRemaining,
                                    )
                                }
                            }
                            castHubOrNull()?.takeIf { it.state.value.isAnyCastActive }?.onMusicStateUpdated(_state.value)
                            // Preserve lazy player startup when there is no
                            // restored or active queue. The short-circuit
                            // avoids touching ExoPlayer.
                            cadenceMs = when {
                                outgoingPlayer != null && player.isPlaying -> 32L
                                // Tighten only the last fraction of a beat before a scheduled handoff.
                                _state.value.isPlaying && activeMixDecision?.let {
                                    it.style == AdaptiveTransitionStyle.RANDOM_BEATMIX &&
                                        it.cueOutMs - pos in 0L..150L
                                } == true -> 12L
                                _state.value.isPlaying -> 60L
                                else -> 500L
                            }
                            }
                        }
                    }
                } catch (cancellation: kotlinx.coroutines.CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    android.util.Log.w("MusicPlayer", "Progress ticker recovered", error)
                    cadenceMs = 500L
                }
                delay(cadenceMs)
            }
        }

        applicationScope.launch {
            settingsPreferences.settings.distinctUntilChanged().collect { settings ->
                val wasGatewayEnabled = cachedMiscSettings.neonGatewayEnabled
                cachedMiscSettings = settings
                if (settings.neonGatewayEnabled && !wasGatewayEnabled) {
                    preparedStreams.entries.removeIf { (key, value) ->
                        !value.isLossless &&
                            !key.startsWith("local:") &&
                            !key.startsWith("offline:") &&
                            !key.startsWith("lossless:")
                    }
                }
                // Broadcast once for both decks and any DSP processor created later.
                com.neonsong.audio.AudioEngineBridge.setHrtfHeadScale(settings.hrtfHeadScale)
                com.neonsong.audio.AudioEngineBridge.setVocalInstrumentSeparation(settings.vocalInstrumentSeparation)
                musicHapticsEngine.syncConfig(
                    enable = settings.musicHapticsEnabled,
                    newMode = HapticMode.fromId(settings.musicHapticsMode),
                    newIntensity = HapticIntensity.fromId(settings.musicHapticsIntensity),
                )
                smartRouteProfileManager.setAutoSwitchEnabled(settings.smartRouteAutoSwitchEnabled)
                crossfadeEnabled = settings.crossfadeEnabled
                crossfadeDurationMs = settings.crossfadeSeconds.coerceIn(1, 12) * 1000L
                if (automixAdaptiveMode && automixEnabled &&
                    (!settings.automixAdaptiveMode || !settings.automixEnabled || settings.isBitPerfectEnabled)
                ) {
                    autoDJController.get().acousticRepository?.retainAnalysis(null, null)
                }
                automixEnabled = settings.automixEnabled
                automixBars = settings.automixBars
                automixAdaptiveMode = settings.automixAdaptiveMode
                preferredAutomixCurveType = settings.automixCurveType
                runCatching {
                    nativeAutoMixEngine.get().setEnabled(settings.automixEnabled)
                }
                // A preference emission during a volume fade must not reattach the muted
                // ring writer. There is no native reader on that route.
                onMain {
                    // Keep the active deck's curve and echo until this handoff completes.
                    if (outgoingPlayer == null) runCatching {
                        val engine = nativeAutoMixEngine.get()
                        engine.setBarMode(settings.automixBars)
                        engine.setCurveType(settings.automixCurveType)
                        if (!settings.automixAdaptiveMode) engine.setEchoEnabled(settings.automixCurveType in 2..3)
                    }
                    if (outgoingPlayer == null && !crossfadeStandbyArmed) {
                        audioSinks.forEach { sink -> sink.setAutoMixEnabled(settings.automixEnabled) }
                    }
                }
                val wasBitPerfect = bitPerfectEnabled
                bitPerfectEnabled = settings.isBitPerfectEnabled
                systemEffectsModePref = settings.systemEffectsMode
                updateBitPerfectState()
                settingsLoaded = true
                if (bitPerfectEnabled && settings.isStudioMasterClarityEnabled) {
                    // Self-heal: both must never be on — Bit-Perfect wins.
                    settingsPreferences.setStudioMasterClarity(false)
                }
                if (bitPerfectEnabled && !wasBitPerfect) {
                    // Freshly engaged: ask for direct USB access right away so
                    // the DAC route is usable without hunting for the dialog.
                    maybeRequestUsbPermission()
                } else if (!bitPerfectEnabled) {
                    if (usbExclusivePrefEnabled) {
                        usbExclusivePrefEnabled = false
                    }
                    applicationScope.launch {
                        runCatching { UsbExclusivePrefs.setEnabled(appContext, false) }
                    }
                }
                onMain {
                    syncBluetoothAacOptimization()
                    applyDacRoutingFor(currentSourceRateHz())
                    updateSignalPath()
                }
                if (playerDelegate.isInitialized()) {
                    onMain {
                        if ((!crossfadeEnabled && !automixEnabled) || bitPerfectEnabled) cancelCrossfade()
                        if (bitPerfectEnabled) {
                            // Bulletproofing: tempo stretch resamples and any
                            // leftover fade gain scales samples — both defeat
                            // bit-perfect, so engaging the mode resets them.
                            if (player.playbackParameters != PlaybackParameters.DEFAULT) {
                                player.playbackParameters = PlaybackParameters.DEFAULT
                            }
                            if (!castBrowserAudioMuted && runCatching { player.volume }.getOrDefault(1f) != 1f) {
                                runCatching { player.volume = 1f }
                            }
                        }
                    }
                }
            }
        }

        applicationScope.launch {
            usbDacMonitor.state.collect {
                if (bitPerfectEnabled && usbExclusivePrefEnabled) {
                    maybeRequestUsbPermission()
                }
                onMain {
                    syncBluetoothAacOptimization()
                    applyDacRoutingFor(currentSourceRateHz())
                    updateSignalPath()
                }
            }
        }

        applicationScope.launch {
            UsbExclusivePrefs.enabledFlow(appContext).collect { enabled ->
                usbExclusivePrefEnabled = enabled && bitPerfectEnabled
                if (usbExclusivePrefEnabled) maybeRequestUsbPermission()
                onMain {
                    syncBluetoothAacOptimization()
                    applyDacRoutingFor(currentSourceRateHz())
                    updateSignalPath()
                }
            }
        }

        applicationScope.launch {
            discoverRepository.feed.collect { feed ->
                if (discoverQueueActive) appendMissingDiscoverTracks(feed.map(GeneratedTrack::toPlayableTrack))
            }
        }
    }

    fun play(
        track: PlayableTrack,
        sourceLabel: String = "Neon Song",
        startRadio: Boolean = true,
    ) = onMain {
        pendingRestoredSession = null
        disableDiscoverQueue()
        disableRadioQueue()
        queueEnrichmentJob?.cancel()
        unavailableSkipJob?.cancel()
        unavailableMediaIds.clear()
        unavailableAttemptCounts.clear()
        playHistory.clear()
        latePreloadKey = null
        lastPreloadRetryMs = 0L
        radioQueueActive = startRadio
        startResolvedQueuePlayback(
            tracks = listOf(track),
            selectedIndex = 0,
            startPositionMs = 0L,
            sourceLabel = sourceLabel,
            endlessDiscover = false,
        )
        if (startRadio) {
            _state.update { it.copy(isEndlessQueue = true) }
            // Deferred to startup follow-up to prevent race conditions with initial stream resolution
        }
    }

    fun playQueue(
        tracks: List<PlayableTrack>,
        startIndex: Int = 0,
        sourceLabel: String = "Neon Song",
        startShuffled: Boolean = false,
        enableRadioContinuation: Boolean = false,
    ) = onMain {
        disableRadioQueue()
        playQueueInternal(
            tracks,
            startIndex,
            endlessDiscover = false,
            sourceLabel = sourceLabel,
            startShuffled = startShuffled,
            enableRadioContinuation = enableRadioContinuation,
        )
    }

    fun playDiscoverQueue(tracks: List<PlayableTrack>, startIndex: Int = 0) = onMain {
        disableRadioQueue()
        playQueueInternal(tracks, startIndex, endlessDiscover = true, sourceLabel = "Discover", startShuffled = false)
    }

    private fun playQueueInternal(
        tracks: List<PlayableTrack>,
        startIndex: Int,
        endlessDiscover: Boolean,
        sourceLabel: String = if (endlessDiscover) "Discover" else "Neon Song",
        startShuffled: Boolean = false,
        enableRadioContinuation: Boolean = false,
    ) {
        if (tracks.isEmpty()) return
        pendingRestoredSession = null
        discoverQueueLoadJob?.cancel()
        discoverQueueActive = endlessDiscover
        if (enableRadioContinuation) {
            radioQueueActive = true
        } else {
            disableRadioQueue()
        }
        val selectedIndex = startIndex.coerceIn(tracks.indices)
        playRequest?.cancel()
        queueEnrichmentJob?.cancel()
        unavailableSkipJob?.cancel()
        unavailableMediaIds.clear()
        unavailableAttemptCounts.clear()
        // Fresh queue context: previous-queue history no longer applies.
        // (Same-queue navigations via startResolvedQueuePlayback keep it.)
        playHistory.clear()
        latePreloadKey = null
        lastPreloadRetryMs = 0L
        startResolvedQueuePlayback(
            tracks = tracks,
            selectedIndex = selectedIndex,
            startPositionMs = 0L,
            sourceLabel = sourceLabel,
            endlessDiscover = endlessDiscover || enableRadioContinuation,
            startShuffled = startShuffled,
        )
        if (enableRadioContinuation) {
            _state.update { it.copy(isEndlessQueue = true) }
            // Deferred to startup follow-up to prevent race conditions with initial stream resolution
        }
    }

    private fun startResolvedQueuePlayback(
        tracks: List<PlayableTrack>,
        selectedIndex: Int,
        startPositionMs: Long,
        sourceLabel: String,
        endlessDiscover: Boolean,
        startShuffled: Boolean = false,
    ) {
        val selectedTrack = tracks[selectedIndex].withYoutubeArtwork()
        PlaybackStartupLog.begin(
            trackId = selectedTrack.internalTrackId?.takeIf { it.isNotBlank() } ?: selectedTrack.videoId.orEmpty(),
            youtubeVideoId = selectedTrack.videoId,
        )
        if (isCasting) {
            onMain {
                cancelPendingPlaybackResolution()
                ensureForegroundService()
                resetPlayhead(startPositionMs, selectedTrack.mediaIdKey())
                _state.value = _state.value.copy(current = selectedTrack, queue = tracks,
                    currentIndex = selectedIndex, positionMs = startPositionMs,
                    durationMs = selectedTrack.durationMs ?: findKnownDuration(selectedTrack) ?: 0L,
                    sourceLabel = sourceLabel, isEndlessQueue = endlessDiscover,
                    shuffleEnabled = startShuffled, error = null)
                durationOwnerMediaId = selectedTrack.mediaIdKey()
                castHubOrNull()?.loadMusicTrackOnChromecast(_state.value)
            }
            return
        }
        warmArtwork(selectedTrack)
        val generation = playRequestGeneration.incrementAndGet()
        playRequest?.cancel()
        cancelStaleResolverWork("queue-playback")
        resolvingMediaIds.clear()
        val selectedMediaId = selectedTrack.mediaIdKey()
        resolvingMediaIds[selectedMediaId] = generation
        selectedTrack.videoId?.let { resolvingMediaIds[it] = generation }
        tracks.getOrNull(selectedIndex)?.playbackIdentity()?.let { streamResolver.playback.begin(it) }
        cancelActiveUpgrade()
        preloadJob?.cancel()
        onMain {
            if (generation != playRequestGeneration.get()) return@onMain
            ensureForegroundService()
            cancelCrossfade()
            losslessBypassMediaIds.clear()
            errorRetryCount = 0
            retryMediaId = null
            if (playerDelegate.isInitialized()) {
                player.stop()
                player.clearMediaItems()
            }
            resetPlayhead(startPositionMs, selectedTrack.mediaIdKey())
            _state.value = MusicPlayerState(
                current = selectedTrack,
                queue = tracks,
                currentIndex = selectedIndex,
                sourceLabel = sourceLabel,
                isEndlessQueue = endlessDiscover || radioQueueActive,
                isBuffering = true,
                isPlaying = true,
                positionMs = startPositionMs.coerceAtLeast(0L),
                // Seed duration so the main-player seek bar has a denominator
                // from t=0 when one is known (repeat plays, enriched metadata,
                // knownDurations). Without this the bar sat at 0:00/disabled
                // until ExoPlayer parsed the container (TIME_UNSET -> READY),
                // while the notification extrapolated via speed and looked fine.
                durationMs = selectedTrack.durationMs ?: findKnownDuration(selectedTrack) ?: 0L,
                shuffleEnabled = if (playerDelegate.isInitialized()) player.shuffleModeEnabled else startShuffled,
                repeatMode = if (playerDelegate.isInitialized()) player.repeatMode else _state.value.repeatMode,
            )
            durationOwnerMediaId = selectedTrack.mediaIdKey()
            persistPlaybackSession()
        }
        playRequest = applicationScope.launch(Dispatchers.IO) {
            try {
                val resolved = if (selectedTrack.playbackUrl == null) {
                    resolveTrackAudioStreamWithRetry(
                        track = selectedTrack,
                        videoId = selectedTrack.videoId,
                        allowLossless = selectedTrack.mediaIdKey() !in losslessBypassMediaIds,
                    )
                } else {
                    null
                }
                currentCoroutineContext().ensureActive()
                if (generation != playRequestGeneration.get()) return@launch
                withContext(Dispatchers.Main.immediate) {
                    if (generation != playRequestGeneration.get()) return@withContext
                    val isShuffle = startShuffled || (playerDelegate.isInitialized() && player.shuffleModeEnabled)
                    resolved?.let {
                        registerPreparedStream(it)
                        stagePendingQuality(selectedTrack.mediaIdKey(), it)
                        publishResolvedQuality(it, expectedMediaId = selectedTrack.mediaIdKey())
                        applyDacRoutingFor(dacRateFor(it))
                        logStreamEvent("player-prepare", it, retry = 0)
                        cacheCurrentTrackStream(it)
                    }
                    if (selectedTrack.playbackUrl != null) {
                        applicationScope.launch(Dispatchers.IO) { publishLocalTrackQuality(selectedTrack) }
                    }
                    val learnedVideoId = resolved?.youtubeCandidate?.videoId?.takeIf { it.isNotBlank() }
                    val playbackTrack = if (learnedVideoId != null && selectedTrack.videoId.isNullOrBlank()) {
                        selectedTrack.copy(videoId = learnedVideoId, internalTrackId = learnedVideoId)
                    } else {
                        selectedTrack
                    }
                    if (playbackTrack !== selectedTrack) {
                        _state.update { state ->
                            val queue = state.queue.toMutableList()
                            if (selectedIndex in queue.indices) queue[selectedIndex] = playbackTrack
                            state.copy(current = playbackTrack, queue = queue)
                        }
                    }
                    val mediaItems = tracks.mapIndexed { index, track ->
                        val itemTrack = if (index == selectedIndex) playbackTrack else track
                        itemTrack.toMediaItem(if (index == selectedIndex) resolved else null)
                    }
                    resetPlayhead(startPositionMs, selectedTrack.mediaIdKey())
                    updatePlayerWakeMode(selectedTrack)
                    player.setMediaItems(mediaItems, selectedIndex, startPositionMs.coerceAtLeast(0L))
                    if (isShuffle) {
                        if (mediaItems.size > 1) {
                            val remaining = mediaItems.indices.filter { it != selectedIndex }.shuffled()
                            val order = (listOf(selectedIndex) + remaining).toIntArray()
                            player.setShuffleOrder(DefaultShuffleOrder(order, Random.nextLong()))
                        }
                        player.shuffleModeEnabled = true
                    } else {
                        player.shuffleModeEnabled = false
                    }
                    PlaybackStartupLog.prepareStart()
                    player.prepare()
                    player.play()
                    enrichUpcomingQueue(selectedIndex)
                    resolved?.let { stream ->
                        if (!stream.isLossless && stream.audioCodec != "DOLBY ATMOS") {
                            scheduleQualityUpgrade(
                                track = playbackTrack,
                                expectedMediaId = playbackTrack.mediaIdKey(),
                                generation = generation,
                                currentStream = stream,
                            )
                        }
                    }
                    scheduleStartupFollowUp {
                        preloadNextQueueItem(selectedIndex)
                        scheduleDeferredRecommendations()
                        if (radioQueueActive) {
                            startRadioQueue(playbackTrack)
                        }
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                currentCoroutineContext().ensureActive()
                if (generation != playRequestGeneration.get()) return@launch
                logResolutionFailure(selectedTrack, "resolve-before-prepare", 0, error)
                if (selectedTrack.mediaIdKey() !in losslessBypassMediaIds) {
                    losslessBypassMediaIds += selectedTrack.mediaIdKey()
                    val ytFallback = try {
                        resolveYoutubeTrackAudioStream(selectedTrack, selectedTrack.videoId)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Throwable) {
                        null
                    }
                    if (ytFallback != null && generation == playRequestGeneration.get()) {
                        withContext(Dispatchers.Main.immediate) {
                            if (generation != playRequestGeneration.get()) return@withContext
                            val isShuffle = startShuffled || (playerDelegate.isInitialized() && player.shuffleModeEnabled)
                            registerPreparedStream(ytFallback)
                            stagePendingQuality(selectedTrack.mediaIdKey(), ytFallback)
                            publishResolvedQuality(ytFallback, expectedMediaId = selectedTrack.mediaIdKey())
                            cacheCurrentTrackStream(ytFallback)
                            val mediaItems = tracks.mapIndexed { index, track ->
                                track.toMediaItem(if (index == selectedIndex) ytFallback else null)
                            }
                            player.setMediaItems(mediaItems, selectedIndex, startPositionMs.coerceAtLeast(0L))
                            if (isShuffle) {
                                if (mediaItems.size > 1) {
                                    val remaining = mediaItems.indices.filter { it != selectedIndex }.shuffled()
                                    val order = (listOf(selectedIndex) + remaining).toIntArray()
                                    player.setShuffleOrder(DefaultShuffleOrder(order, Random.nextLong()))
                                }
                                player.shuffleModeEnabled = true
                            } else {
                                player.shuffleModeEnabled = false
                            }
                            player.prepare()
                            player.play()
                            enrichUpcomingQueue(selectedIndex)
                            if (endlessDiscover) {
                                appendMissingDiscoverTracks(discoverRepository.getCachedFeed().map(GeneratedTrack::toPlayableTrack))
                            }
                            scheduleQualityUpgrade(
                                track = selectedTrack,
                                expectedMediaId = selectedTrack.mediaIdKey(),
                                generation = generation,
                                currentStream = ytFallback,
                            )
                            scheduleDeferredRecommendations()
                            preloadNextQueueItem(selectedIndex)
                        }
                        return@launch
                    }
                }
                withContext(Dispatchers.Main.immediate) {
                    if (generation == playRequestGeneration.get()) {
                        val failedKey = selectedTrack.mediaIdKey()
                        val attempts = (unavailableAttemptCounts[failedKey] ?: 0) + 1
                        unavailableAttemptCounts[failedKey] = attempts
                        val provenDead = isExplicitlyUnplayableFailure(error) || isUnsupportedMediaFailure(error)
                        if (!provenDead && attempts < MIN_UNAVAILABLE_ATTEMPTS_BEFORE_SKIP) {
                            val isOffline = isNetworkException(error)
                            _state.update {
                                it.copy(
                                    isPlaying = false,
                                    isBuffering = false,
                                    error = if (isOffline) "Track not available offline"
                                    else error.message?.takeIf(String::isNotBlank)
                                        ?: "Couldn't load this track. Tap play to retry.",
                                )
                            }
                            return@withContext
                        }
                        unavailableMediaIds += failedKey
                        val nextIndex = if (startShuffled) {
                            tracks.indices
                                .filter { tracks[it].mediaIdKey() !in unavailableMediaIds }
                                .randomOrNull()
                        } else {
                            val ordered = (selectedIndex + 1 until tracks.size) +
                                if (player.repeatMode == Player.REPEAT_MODE_ALL) {
                                    0 until selectedIndex
                                } else {
                                    emptyList()
                                }
                            ordered.firstOrNull { tracks[it].mediaIdKey() !in unavailableMediaIds }
                        }
                        if (nextIndex != null) {
                            playRequest = null
                            startResolvedQueuePlayback(
                                tracks = tracks,
                                selectedIndex = nextIndex,
                                startPositionMs = 0L,
                                sourceLabel = sourceLabel,
                                endlessDiscover = endlessDiscover,
                                startShuffled = startShuffled,
                            )
                        } else {
                            val isOffline = isNetworkException(error)
                            val userMessage = if (isOffline) {
                                "Track not available offline"
                            } else {
                                error.message ?: "Unable to resolve audio"
                            }
                            _state.update {
                                it.copy(
                                    isPlaying = false,
                                    isBuffering = false,
                                    error = userMessage,
                                )
                            }
                        }
                    }
                }
            } finally {
                resolvingMediaIds.remove(selectedMediaId, generation)
                selectedTrack.videoId?.let { resolvingMediaIds.remove(it, generation) }
            }
        }
    }

    fun playNext(track: PlayableTrack) = onMain {
        val enriched = track.withYoutubeArtwork()
        if (isCasting) {
            _state.update { snapshot ->
                val queue = snapshot.queue.toMutableList()
                queue.add((snapshot.currentIndex + 1).coerceIn(0, queue.size), enriched)
                snapshot.copy(queue = queue)
            }
            persistPlaybackSession()
            return@onMain
        }
        val wasEnded = player.playbackState == Player.STATE_ENDED
        val wasEmpty = player.mediaItemCount == 0
        val currentIndex = player.currentMediaItemIndex
        val index = (currentIndex + 1).coerceIn(0, player.mediaItemCount)
        player.addMediaItem(index, enriched.toMediaItem())
        // Under shuffle the insert lands at a random permutation spot;
        // pin it directly after the current track so it truly plays next.
        placeInsertedIndexInShuffleOrder(index, last = false)
        refresh(player)
        enrichUpcomingQueue(currentIndex.coerceAtLeast(0))
        val nextIndex = if (player.shuffleModeEnabled) player.nextMediaItemIndex else (currentIndex + 1)
        if (nextIndex != C.INDEX_UNSET && nextIndex in 0 until player.mediaItemCount) {
            preloadNextTrack(nextIndex, player.getMediaItemAt(nextIndex).toPlayableTrack())
        }
        if (wasEmpty || wasEnded) {
            player.seekToDefaultPosition(index)
            player.prepare()
            player.play()
        }
        persistPlaybackSession()
    }

    fun addToQueue(track: PlayableTrack) = onMain {
        val enriched = track.withYoutubeArtwork()
        if (isCasting) {
            _state.update { it.copy(queue = it.queue + enriched) }
            persistPlaybackSession()
        } else {
            val wasEnded = player.playbackState == Player.STATE_ENDED
            val wasEmpty = player.mediaItemCount == 0
            val previousCount = player.mediaItemCount
            player.addMediaItem(enriched.toMediaItem())
            // Under shuffle the append lands at a random permutation
            // spot; pin it at the end of the actual play order.
            placeInsertedIndexInShuffleOrder(player.mediaItemCount - 1, last = true)
            refresh(player)
            val currentIndex = player.currentMediaItemIndex
            enrichUpcomingQueue(currentIndex.coerceAtLeast(0))
            val nextIndex = if (player.shuffleModeEnabled) player.nextMediaItemIndex else currentIndex + 1
            if (nextIndex == player.mediaItemCount - 1) {
                preloadNextTrack(nextIndex, player.getMediaItemAt(nextIndex).toPlayableTrack())
            }
            if (wasEmpty || (wasEnded && currentIndex >= previousCount - 1)) {
                player.seekToDefaultPosition(previousCount)
                player.prepare()
                player.play()
            }
            persistPlaybackSession()
        }
    }

    /** Adds the varied continuation loaded for a search-started track.
     * A stale response can never modify a newer playback queue. */
    fun appendSearchRecommendations(seed: PlayableTrack, tracks: List<PlayableTrack>) {
        if (tracks.isEmpty()) return
        onMain {
            val current = player.currentMediaItem?.toPlayableTrack() ?: return@onMain
            val sameSeed = if (!seed.videoId.isNullOrBlank()) {
                seed.videoId == current.videoId
            } else {
                seed.title.equals(current.title, ignoreCase = true) &&
                    seed.artist.equals(current.artist, ignoreCase = true)
            }
            if (!sameSeed || _state.value.sourceLabel != "Search") return@onMain

            val seenQueueKeys = (0 until player.mediaItemCount).mapTo(mutableSetOf()) {
                player.getMediaItemAt(it).toPlayableTrack().queueKey()
            }
            val seenTitles = (0 until player.mediaItemCount).mapTo(mutableSetOf()) {
                player.getMediaItemAt(it).toPlayableTrack().searchQueueTitleKey()
            }
            val fresh = tracks.filter { track ->
                track.title.isNotBlank() && track.artist.isNotBlank() &&
                    seenQueueKeys.add(track.queueKey()) &&
                    seenTitles.add(track.searchQueueTitleKey())
            }
            if (fresh.isEmpty()) return@onMain

            player.addMediaItems(fresh.map(PlayableTrack::toMediaItem))
            refresh(player)
            val currentIndex = player.currentMediaItemIndex
            enrichUpcomingQueue(currentIndex)
            val nextIndex = if (player.shuffleModeEnabled) player.nextMediaItemIndex else currentIndex + 1
            if (nextIndex != C.INDEX_UNSET && nextIndex in 0 until player.mediaItemCount) {
                preloadNextTrack(nextIndex, player.getMediaItemAt(nextIndex).toPlayableTrack())
            }
        }
    }

    fun resume() = onMain {
        exclusiveUsbOutput.setPaused(false)
        if (isCasting) {
            playheadMoving = true
            playheadWallMs = SystemClock.elapsedRealtime()
            if (castHubOrNull()?.playMusicOnChromecast() == true) {
                _state.update { it.copy(isPlaying = true) }
            }
            return@onMain
        }
        ensureForegroundService()
        if (retryInterruptedPlayback()) return@onMain
        val pendingCurrent = _state.value.current
        if (player.mediaItemCount == 0 && pendingCurrent != null) {
            val q = _state.value.queue.ifEmpty { listOf(pendingCurrent) }
            val idx = _state.value.currentIndex.coerceIn(q.indices)
            startResolvedQueuePlayback(
                tracks = q,
                selectedIndex = idx,
                startPositionMs = _state.value.positionMs,
                sourceLabel = _state.value.sourceLabel,
                endlessDiscover = _state.value.isEndlessQueue,
                startShuffled = _state.value.shuffleEnabled,
            )
            return@onMain
        }
        val currentItem = player.currentMediaItem
        val currentPrepared = currentItem
            ?.localConfiguration
            ?.customCacheKey
            ?.let(preparedStreams::get)
        if (currentItem?.localConfiguration?.uri?.scheme == "neonsong" || currentPrepared?.isExpired() == true) {
            resolveAndPlayQueueItem(player.currentMediaItemIndex)
            return@onMain
        }
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) {
            seekTo(0)
            player.prepare()
        }
        player.play()
    }

    fun pause() {
        cancelPendingPlaybackResolution()
        onMain {
            exclusiveUsbOutput.setPaused(true)
            if (isCasting) {
                val now = SystemClock.elapsedRealtime()
                val flushed = advancePlayhead(playheadMoving, now)
                playheadPosMs = flushed
                playheadMoving = false
                playheadWallMs = now
                castHubOrNull()?.pauseChromecast()
                if (playerDelegate.isInitialized()) player.pause()
                _state.update { it.copy(positionMs = flushed, isPlaying = false, isBuffering = false) }
                castHubOrNull()?.onMusicStateUpdated(_state.value)
                return@onMain
            }
            if (playerDelegate.isInitialized()) player.pause()
            _state.update { it.copy(isPlaying = false, isBuffering = false) }
            castHubOrNull()?.onMusicStateUpdated(_state.value)
        }
    }

    fun togglePlayPause() = onMain {
        if (isCasting) {
            if (_state.value.isPlaying || _state.value.isBuffering) pause() else resume()
            return@onMain
        }
        if (playRequest?.isActive == true && _state.value.isBuffering) {
            pause()
            return@onMain
        }
        val holdingUsb = exclusiveUsbOutput.isActive() && !exclusiveUsbOutput.isPaused()
        val playing = _state.value.isPlaying ||
            (playerDelegate.isInitialized() && (player.isPlaying || player.playWhenReady)) ||
            holdingUsb
        if (playing) pause() else resume()
    }

    @MainThread
    private fun retryInterruptedPlayback(): Boolean {
        val snapshot = _state.value
        val track = snapshot.current ?: return false
        if (snapshot.error == null || track.playbackUrl != null) return false
        errorRetryCount = 0
        val queue = snapshot.queue.ifEmpty { listOf(track) }
        startResolvedQueuePlayback(
            tracks = queue,
            selectedIndex = snapshot.currentIndex.coerceIn(queue.indices),
            startPositionMs = snapshot.positionMs,
            sourceLabel = snapshot.sourceLabel,
            endlessDiscover = snapshot.isEndlessQueue,
            startShuffled = snapshot.shuffleEnabled,
        )
        return true
    }

    /** Returns the live sub-millisecond playback position of the active audio player. */
    fun currentPositionMs(): Long {
        if (isCasting) return _state.value.positionMs
        if (Looper.myLooper() == Looper.getMainLooper() && playerDelegate.isInitialized()) {
            return runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(_state.value.positionMs)
        }
        return _state.value.positionMs
    }

    /** Prevents external Addon/Dolby swaps while Music Video mode needs frame-locked YouTube timing. */
    fun setMusicVideoModeActive(active: Boolean) {
        isMusicVideoModeActive = active
        if (active) {
            activeUpgradeJob?.cancel()
            activeUpgradeJob = null
            activeUpgradeMediaId = null
            activeUpgradeDeferred?.cancel()
            activeUpgradeDeferred = null
        }
    }

    /** Returns the hardware audio output presentation latency in milliseconds. */
    fun presentationLatencyMs(): Long {
        val us = runCatching { nativeAudioEngine.get().getPresentationLatencyUs() }.getOrDefault(0L)
        if (us > 0L) return (us / 1000L).coerceIn(0L, 450L)
        val btLatencyMs = if (findBluetoothOutputDevice() != null) 140L else 55L
        val spatialPenaltyMs = if (isSpatialAudioCodec(_state.value.audioCodec)) 70L else 0L
        return (btLatencyMs + spatialPenaltyMs).coerceIn(45L, 450L)
    }

    fun seekTo(positionMs: Long) = onMain {
        if (isCasting) {
            val target = positionMs.coerceAtLeast(0)
            val now = SystemClock.elapsedRealtime()
            lastSeekTargetMs = target
            lastSeekAtElapsedMs = now
            playheadPosMs = target
            playheadWallMs = now
            _state.update { it.copy(positionMs = target) }
            castHubOrNull()?.seekChromecast(target)
            return@onMain
        }
        cancelCrossfade()
        val target = positionMs.coerceAtLeast(0)
        val now = SystemClock.elapsedRealtime()
        lastSeekTargetMs = target
        lastSeekAtElapsedMs = now
        playheadPosMs = target
        playheadWallMs = now
        exclusiveUsbOutput.noteSeek(target * 1_000L)
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
    }

    private fun resetPlayhead(startPosMs: Long = 0L, key: String? = null) {
        val now = SystemClock.elapsedRealtime()
        val target = startPosMs.coerceAtLeast(0L)
        lastSeekTargetMs = target
        lastSeekAtElapsedMs = now
        playheadPosMs = target
        playheadWallMs = now
        playheadKey = key
        playheadMoving = false
    }

    /**
     * Masks pre-seek position reads with the seek target while ExoPlayer
     * lands the seek. Self-healing: the window expires on its own and any
     * track change clears it, so a failed seek can only pin the display for
     * [SEEK_SETTLE_WINDOW_MS], never wedge it.
     */
    private fun settleSeekPosition(rawPosMs: Long): Long {
        val target = lastSeekTargetMs
        if (target < 0L) return rawPosMs
        if (SystemClock.elapsedRealtime() - lastSeekAtElapsedMs > SEEK_SETTLE_WINDOW_MS) {
            lastSeekTargetMs = -1L
            return rawPosMs
        }
        return target
    }

    private fun exclusiveAwarePositionMs(fallbackMs: Long): Long {
        if (!exclusiveUsbOutput.isActive()) return fallbackMs
        return playheadPosMs.coerceAtLeast(0L)
    }

    private fun isCurrentMediaMatch(player: Player, expected: PlayableTrack?): Boolean {
        if (expected == null) return false
        val currentItem = runCatching { player.currentMediaItem }.getOrNull() ?: return false

        // Actively rendering audio is the authoritative source of playback truth
        if (player.isPlaying && playRequest?.isActive != true && runCatching { player.currentMediaItemIndex }.getOrDefault(-1) == _state.value.currentIndex) return true

        val currentIndex = runCatching { player.currentMediaItemIndex }.getOrNull() ?: -1
        if (currentIndex >= 0 && currentIndex == _state.value.currentIndex && currentIndex in 0 until player.mediaItemCount) {
            return true
        }

        val itemMediaId = currentItem.mediaId
        val expectedKey = expected.mediaIdKey()
        if (itemMediaId == expectedKey) return true

        val expectedVideoId = expected.videoId?.takeIf { it.isNotBlank() }
        if (expectedVideoId != null) {
            if (itemMediaId == expectedVideoId) return true
            if (itemMediaId.removePrefix("local:") == expectedVideoId) return true
        }

        val expectedPlaybackUrl = expected.playbackUrl?.takeIf { it.isNotBlank() }
        if (expectedPlaybackUrl != null) {
            if (itemMediaId == expectedPlaybackUrl || itemMediaId == "local:$expectedPlaybackUrl") return true
            if (itemMediaId.removePrefix("local:") == expectedPlaybackUrl) return true
            val uriStr = currentItem.localConfiguration?.uri?.toString()
            if (uriStr == expectedPlaybackUrl || uriStr == "file://$expectedPlaybackUrl") return true
        }

        val itemTitle = currentItem.mediaMetadata.title?.toString()?.trim()
        val itemArtist = currentItem.mediaMetadata.artist?.toString()?.trim()
        val expectedTitle = expected.title.trim()
        val expectedArtist = expected.artist.trim()
        if (!itemTitle.isNullOrBlank() && itemTitle.equals(expectedTitle, ignoreCase = true)) {
            if (itemArtist.isNullOrBlank() || expectedArtist.isBlank() ||
                itemArtist.equals(expectedArtist, ignoreCase = true) ||
                itemArtist.contains(expectedArtist, ignoreCase = true) ||
                expectedArtist.contains(itemArtist, ignoreCase = true)
            ) {
                return true
            }
        }

        val queryKey = "query:${expected.artist.lowercase()}|${expected.title.lowercase()}"
        if (itemMediaId == queryKey) return true

        return false
    }

    /**
     * Accurate audio playhead clock.
     * In standard playback, aligns with ExoPlayer's true hardware audio presentation position
     * ([Player.getCurrentPosition]) to ensure sub-millisecond sync with vocals and lyrics.
     * When scrubbing, holds at [lastSeekTargetMs] during the settle window.
     * In exclusive USB bit-perfect mode, follows the DAC stream clock without blocking ExoPlayer.
     */
    private fun advancePlayhead(playing: Boolean, nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        val now = nowElapsedMs
        val key = _state.value.current?.mediaIdKey()
        val seekAge = now - lastSeekAtElapsedMs
        if (lastSeekTargetMs >= 0L) {
            if (seekAge in 0..SEEK_SETTLE_WINDOW_MS) {
                playheadPosMs = lastSeekTargetMs
                playheadWallMs = now
                playheadKey = key
                playheadMoving = playing
                return playheadPosMs
            } else {
                lastSeekTargetMs = -1L
            }
        }
        if (key != playheadKey) {
            playheadKey = key
            playheadPosMs = 0L
            playheadWallMs = now
            playheadMoving = playing
        }
        if (!isCasting && !exclusiveUsbOutput.isActive() && playerDelegate.isInitialized()) {
            val playbackState = player.playbackState
            val currentMediaMatch = isCurrentMediaMatch(player, _state.value.current)
            if (currentMediaMatch && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)) {
                val exoPos = player.currentPosition.coerceAtLeast(0L)
                if (playbackState == Player.STATE_BUFFERING && playheadPosMs == 0L && exoPos > 1_500L) {
                    return 0L
                }
                playheadPosMs = exoPos
                playheadWallMs = now
                playheadMoving = playing && playbackState == Player.STATE_READY
                val dur = _state.value.durationMs
                return if (dur > 0L) exoPos.coerceAtMost(dur) else exoPos
            } else if (playbackState == Player.STATE_ENDED) {
                val dur = if (_state.value.durationMs > 0L) _state.value.durationMs else player.duration.coerceAtLeast(0L)
                playheadPosMs = dur
                playheadWallMs = now
                playheadMoving = false
                return dur
            }
            // IDLE, or the player is still holding the previous item while the
            // queue has already moved on. Nothing is rendering, so the playhead
            // must not fall through to the wall clock below: that clock keeps
            // counting whenever _state.isPlaying is true, and it is held true on
            // purpose across resolve/buffer windows so a locked screen does not
            // drop its wake lock. The two together made the seek bar run
            // forward through a stall or a track transition - the "playing while
            // buffering" report. Freeze here instead; the real position resumes
            // as soon as the item matches again.
            //
            // USB-exclusive output is excluded above and keeps its own stream
            // clock, so bit-perfect playback is untouched by this.
            playheadMoving = false
            playheadWallMs = now
            return playheadPosMs
        }
        val effectiveRate = if (isCasting) _state.value.speed.coerceIn(0.5f, 2.0f).toDouble() else 1.0
        val effectivePlaying = if (isCasting) playing && !_state.value.isBuffering else playing
        if (!effectivePlaying) {
            if (playheadMoving) {
                playheadPosMs += (((now - playheadWallMs).coerceAtLeast(0L)) * effectiveRate).toLong()
                playheadMoving = false
            }
            playheadWallMs = now
            val dur = _state.value.durationMs
            return if (dur > 0L) playheadPosMs.coerceAtMost(dur) else playheadPosMs
        }
        if (!playheadMoving) {
            playheadWallMs = now
            playheadMoving = true
        }
        val pos = playheadPosMs + (((now - playheadWallMs).coerceAtLeast(0L)) * effectiveRate).toLong()
        val dur = _state.value.durationMs
        return if (dur > 0L) pos.coerceAtMost(dur) else pos
    }

    internal fun seedCastStateForTesting(
        deviceName: String?,
        track: PlayableTrack?,
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        durationMs: Long,
        speed: Float = 1f,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ) {
        _castDeviceName.value = deviceName
        _state.update {
            it.copy(
                current = track,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                positionMs = positionMs,
                durationMs = durationMs,
                speed = speed,
            )
        }
        playheadKey = track?.mediaIdKey()
        playheadPosMs = positionMs
        playheadWallMs = nowElapsedMs
        playheadMoving = isPlaying && !isBuffering
        lastSeekTargetMs = -1L
    }

    internal fun advancePlayheadForTesting(playing: Boolean, nowElapsedMs: Long): Long =
        advancePlayhead(playing, nowElapsedMs)

    private fun publishExclusiveDrift() {
        if (exclusiveUsbOutput.isPaused()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastSignalPathMs < SIGNAL_PATH_TICK_MS) return
        lastSignalPathMs = now
        val rate = exclusiveUsbOutput.currentRateHz()
        if (rate > 0) {
            healthTracker.sampleExclusive(
                exclusiveUsbOutput.framesWritten(),
                rate,
                now,
                true,
            )
        }
        _signalPath.value = _signalPath.value.copy(
            driftPpm = healthTracker.driftPpm,
            glitchCount = healthTracker.glitchCount,
            isPlaying = _state.value.isPlaying,
        )
    }

    @MainThread
    private fun resolveMixCurveType(rawIndex: Int): AutoMixCurveType = when (rawIndex) {
        1 -> AutoMixCurveType.SMOOTH_S_CURVE
        2 -> AutoMixCurveType.BASS_SWAP_CLUB
        3 -> AutoMixCurveType.FAST_DROP
        else -> AutoMixCurveType.EQUAL_POWER
    }

    private fun analysisCacheKeyForItem(item: MediaItem, stream: ResolvedStream?): String? {
        val local = item.localConfiguration ?: return null
        if (local.drmConfiguration != null) return null
        val uri = local.uri
        if (uri.scheme == "neonsong") return null
        val uriText = uri.toString()
        if (uriText.endsWith(".mpd", ignoreCase = true) ||
            local.mimeType.equals(MimeTypes.APPLICATION_MPD, ignoreCase = true)
        ) {
            return null
        }
        return stream?.cacheKey ?: local.customCacheKey ?: uriText
    }

    private fun buildAcousticAnalysisInput(item: MediaItem, stream: ResolvedStream?): AcousticAnalysisInput? {
        val key = analysisCacheKeyForItem(item, stream) ?: return null
        val local = item.localConfiguration ?: return null
        val base = DataSpec.Builder()
            .setUri(local.uri)
            .setKey(key)
            .build()
        val headers = stream?.requestHeaders
        val spec = if (!headers.isNullOrEmpty()) base.withRequestHeaders(headers) else base
        return AcousticAnalysisInput(cacheDataSourceFactory, spec)
    }

    @MainThread
    private fun clearAdaptiveMixPlan() {
        val hadPlan = activeMixDecision != null || activeMixPairKey != null
        adaptivePlanJob?.cancel()
        adaptivePlanJob = null
        nextPlanCheckMs = 0L
        checkedOutgoingItem = null
        checkedIncomingItem = null
        checkedIncomingFormat = null
        activeMixDecision = null
        activeMixPairKey = null
        activeMixInputsSig = null
        randomSyncUnavailable = false
        lastBeatSearch = null
        if (hadPlan) {
            autoDJController.get().acousticRepository?.retainAnalysis(null, null)
            _state.update {
                if (it.autoMixPlanLabel == null && it.autoMixKeyPair == null && it.autoMixVocalSafe) {
                    it
                } else {
                    it.copy(
                        autoMixPlanLabel = null,
                        autoMixPreview = null,
                        autoMixKeyPair = null,
                        autoMixVocalSafe = true,
                    )
                }
            }
        }
    }

    @MainThread
    private fun refreshAdaptiveMixPlan(
        nextItem: MediaItem?,
        nextStream: ResolvedStream?,
        standby: ExoPlayer?,
        armedForNext: Boolean,
        timingDurationMs: Long,
        livePosMs: Long,
    ): AdaptiveMixDecision? {
        if (!automixEnabled || nextItem == null) {
            clearAdaptiveMixPlan()
            return null
        }
        val currentItem = player.currentMediaItem ?: run {
            clearAdaptiveMixPlan()
            return null
        }
        val incomingFormat = if (armedForNext) standby?.audioFormat else null
        val mixSettings = cachedMiscSettings
        val manualSeconds = mixSettings.autoMixDurationSeconds
        val now = SystemClock.elapsedRealtime()
        val missedBeat = activeMixDecision?.let {
            it.style == AdaptiveTransitionStyle.RANDOM_BEATMIX &&
                (!RandomBeatSearch.isCurrentCue(it.cueOutMs, livePosMs) ||
                    player.playbackParameters.speed != 1f || player.playbackParameters.pitch != 1f)
        } == true
        if (!missedBeat && now < nextPlanCheckMs && checkedOutgoingItem === currentItem && checkedIncomingItem === nextItem &&
            checkedIncomingFormat === incomingFormat && mixSettings.sameMixAs(checkedMixSettings)
        ) return activeMixDecision
        checkedOutgoingItem = currentItem
        checkedIncomingItem = nextItem
        checkedIncomingFormat = incomingFormat
        checkedMixSettings = mixSettings
        nextPlanCheckMs = now + 1_000L
        val currentTrack = currentItem.toPlayableTrack()
        val nextTrack = nextItem.toPlayableTrack()
        val outStream = currentItem.localConfiguration?.customCacheKey?.let(preparedStreams::get)
        val outKey = analysisCacheKeyForItem(currentItem, outStream)
        val inKey = analysisCacheKeyForItem(nextItem, nextStream)
        val controller = autoDJController.get()
        val repo = controller.acousticRepository
        val current = _state.value
        val playingFormat = player.audioFormat
        val fromFormat = MixFormat.detect(
            current.audioCodec ?: outStream?.audioCodec, playingFormat?.sampleMimeType ?: outStream?.mimeType ?: currentTrack.playbackMimeType,
            playingFormat?.sampleRate?.takeIf { it > 0 }?.div(1000.0) ?: current.samplingRateKHz ?: outStream?.samplingRateKHz,
            current.bitDepth ?: outStream?.bitDepth, current.isLossless || outStream?.isLossless == true, playingFormat?.channelCount,
        )
        val toFormat = MixFormat.detect(
            nextStream?.audioCodec, incomingFormat?.sampleMimeType ?: nextStream?.mimeType ?: nextTrack.playbackMimeType,
            incomingFormat?.sampleRate?.takeIf { it > 0 }?.div(1000.0) ?: nextStream?.samplingRateKHz,
            nextStream?.bitDepth, nextStream?.isLossless == true, incomingFormat?.channelCount,
        )

        val pairKey = "${currentItem.mediaId}->${nextItem.mediaId}"
        if (pairKey != activeMixPairKey || !mixSettings.automixRandom) randomSyncUnavailable = false
        val randomMode = mixSettings.automixRandom && !randomSyncUnavailable && manualMixTarget == null &&
            fromFormat.maxFadeMs == Long.MAX_VALUE && toFormat.maxFadeMs == Long.MAX_VALUE &&
            player.playbackParameters.speed == 1f && player.playbackParameters.pitch == 1f &&
            currentItem.mediaId != nextItem.mediaId
        val inAnalysisWindow = player.isPlaying &&
            timingDurationMs > 0L &&
            (randomMode || livePosMs >= timingDurationMs / 5L || (timingDurationMs - livePosMs) <= 90_000L)
        repo?.retainAnalysis(outKey.takeIf { automixAdaptiveMode && inAnalysisWindow },
            inKey.takeIf { automixAdaptiveMode && inAnalysisWindow })
        if (automixAdaptiveMode && repo != null && inAnalysisWindow) {
            if (outKey != null) {
                repo.requestAnalysis(outKey, currentTrack) {
                    buildAcousticAnalysisInput(currentItem, outStream)
                }
            }
            val nextResolved = nextItem.localConfiguration?.uri?.scheme != "neonsong"
            if (inKey != null && nextResolved && (randomMode || armedForNext || (timingDurationMs - livePosMs) <= 75_000L)) {
                repo.requestAnalysis(inKey, nextTrack) {
                    buildAcousticAnalysisInput(nextItem, nextStream)
                }
            }
        }

        val outSig = if (automixAdaptiveMode && repo != null) {
            outKey?.let(repo::signature) ?: repo.signatureForTrack(currentTrack)
        } else null
        val inSig = if (automixAdaptiveMode && repo != null) {
            inKey?.let(repo::signature) ?: repo.signatureForTrack(nextTrack)
        } else null

        val inDurationMs = inSig?.durationMs?.takeIf { it > 0L }
            ?: standby?.takeIf { armedForNext }?.duration?.takeIf { it > 0L }
            ?: nextStream?.durationMs
            ?: nextTrack.durationMs
            ?: 0L
        val speed = player.playbackParameters.speed.takeIf { it.isFinite() && it > 0.25f } ?: 1f
        val pitch = player.playbackParameters.pitch.takeIf { it.isFinite() && it > 0.25f } ?: 1f
        val adaptive = mixSettings.automixAdaptiveMode
        val curve = resolveMixCurveType(mixSettings.automixCurveType)
        val bars = mixSettings.automixBars

        val inputsSig = buildString {
            append(randomMode).append('|')
            append(outSig?.cacheKey.orEmpty()).append('|')
            append(inSig?.cacheKey.orEmpty()).append('|')
            append(timingDurationMs / 1000L).append('|')
            append(inDurationMs / 1000L).append('|')
            append(adaptive).append('|')
            append(mixSettings.automixCurveType).append('|')
            append(bars).append('|')
            append(manualSeconds).append('|')
            append(fromFormat).append('|').append(toFormat).append('|')
            append((speed * 100f).toInt()).append('|')
            append((pitch * 100f).toInt())
        }

        val unchanged = pairKey == activeMixPairKey && inputsSig == activeMixInputsSig
        if (unchanged && !missedBeat) {
            if (adaptivePlanJob?.isActive == true) return activeMixDecision
            val existing = activeMixDecision
            if (existing != null && (!randomMode || existing.shouldBypass ||
                    existing.style == AdaptiveTransitionStyle.RANDOM_BEATMIX ||
                    existing.cueOutMs - livePosMs < 10_000L)
            ) return existing
        }
        val search = if (randomMode && repo != null && inAnalysisWindow && outKey != null && inKey != null &&
            outSig?.cacheKey == outKey && inSig?.cacheKey == inKey && timingDurationMs - livePosMs > 14_000L
        ) {
            val entry = repo.randomWindow(inKey, inSig, null) {
                buildAcousticAnalysisInput(nextItem, nextStream)
            }
            if (RandomBeatSearch.reliableGrid(inSig.intro) == null && RandomBeatSearch.reliableGrid(entry) == null &&
                RandomBeatSearch.reliableGrid(inSig.outro) == null
            ) {
                repo.retryEntry(inKey, inSig.durationMs)
                null
            } else {
                repo.randomWindow(outKey, outSig, livePosMs) {
                    buildAcousticAnalysisInput(currentItem, outStream)
                }?.let { RandomBeatSearch(livePosMs, it, entry,
                    standbyReady = armedForNext && standby?.playbackState == Player.STATE_READY) }
            }
        } else null
        // The previous search already covered the next four bars. Check again when the
        // measured window changes, after a seek, or as we approach the end of that range.
        val previous = lastBeatSearch
        if (unchanged && !missedBeat && activeMixDecision != null && (search == null ||
                (previous != null && search.playing === previous.playing &&
                    search.alternateEntry === previous.alternateEntry &&
                    search.standbyReady == previous.standbyReady &&
                    search.positionMs - previous.positionMs in 0L..3_500L))
        ) return activeMixDecision
        lastBeatSearch = search
        adaptivePlanJob?.cancel()
        if (pairKey != activeMixPairKey) _state.update { it.copy(autoMixPreview = null) }
        activeMixPairKey = pairKey
        activeMixInputsSig = inputsSig
        activeMixDecision = null
        adaptivePlanJob = applicationScope.launch(Dispatchers.Main.immediate) {
            val decision = try {
                withContext(Dispatchers.Default) {
                    controller.autoDJEngine.planAdaptiveTransition(
                        current = currentTrack,
                        incoming = nextTrack,
                        outgoingDurationMs = timingDurationMs,
                        incomingDurationMs = inDurationMs,
                        outgoingSignature = outSig,
                        incomingSignature = inSig,
                        preferredCurve = curve,
                        preferredBars = bars,
                        manualOverlapMs = manualSeconds?.times(1_000L),
                        adaptiveMode = adaptive,
                        outgoingFormat = fromFormat,
                        incomingFormat = toFormat,
                        userSpeed = speed,
                        userPitch = pitch,
                        randomSearch = search,
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("MusicPlayer", "Automix plan unavailable for this pair", error)
                AdaptiveMixDecision(shouldBypass = true, bypassReason = "Transition unavailable",
                    description = "Playing through to the next track")
            }
            val next = player.nextMediaItemIndex
            if (!automixEnabled || outgoingPlayer != null || !mixSettings.sameMixAs(cachedMiscSettings) ||
                player.currentMediaItem != currentItem ||
                next !in 0 until player.mediaItemCount || player.getMediaItemAt(next) != nextItem
            ) return@launch
            activeMixDecision = decision
            val early = decision.style == AdaptiveTransitionStyle.RANDOM_BEATMIX
            val outWindow = if (early) search?.playing else outSig?.outro
            if (search != null && !early && !decision.shouldBypass && inKey != null &&
                RandomBeatSearch.reliableGrid(search.playing) != null
            ) repo?.retryEntry(inKey, inDurationMs)
            val inWindow = if (early) {
                listOfNotNull(inSig?.intro, search?.alternateEntry, inSig?.outro)
                    .firstOrNull { decision.cueInMs in it.startMs until it.endMs && it.grid?.bpm == decision.bpmB }
            } else inSig?.intro
            val preview = if (decision.shouldBypass) null else AutoMixPreview(
                currentTrack.title, nextTrack.title, fromFormat, toFormat,
                decision.cueOutMs, decision.cueInMs, decision.overlapMs, decision.description,
                curve = decision.curveType, beatSyncBpm = decision.bpmA.takeIf { decision.beatLocked },
                outgoingPeaks = outWindow?.peaks.orEmpty(), incomingPeaks = inWindow?.peaks.orEmpty(),
                outgoingStartMs = outWindow?.startMs ?: 0L, incomingStartMs = inWindow?.startMs ?: 0L,
                randomBeat = early,
                speed = speed, tempoRatio = decision.tempoRatio,
            )
            _state.update {
                it.copy(
                    autoMixPreview = preview,
                    autoMixPlanLabel = decision.description,
                    autoMixKeyPair = decision.keyPair,
                    autoMixVocalSafe = decision.vocalSafe,
                )
            }
        }
        return null
    }

    private fun cancelCrossfade() {
        standbyWatchdog.reset()
        manualMixTarget = null
        transferGain = 0f
        autoDJStandbyFallbackJob?.cancel()
        autoDJStandbyFallbackJob = null
        crossfadeStandbyArmed = false
        crossfadeStandbyPreparing = false
        nativeBlendFallbackActive = false
        lastCrossfadeLogKey = null
        autoMixHandoffStartedAtMs = 0L
        autoMixElapsedMs = 0L
        autoMixLastTickMs = 0L
        standbyCuedPositionMs = 0L
        clearAdaptiveMixPlan()
        activeMixCurveType = resolveMixCurveType(preferredAutomixCurveType)
        val engine = nativeAutoMixEngine.get()
        val outgoing = outgoingPlayer
        if (outgoing != null) {
            autoMixSinksByPlayer[outgoing]?.forEach { it.mixWaveform = null }
            autoMixSinksByPlayer[player]?.forEach { it.mixWaveform = null }
            outgoingWaveform = null
            incomingWaveform = null
            // Both AudioTracks are already running at the planned cue. Make the
            // incoming track audible before resetting the mixer or stopping its master.
            autoMixSinksByPlayer[player]?.forEach { it.setAutoMixEnabled(false) }
            player.volume = 1f
            outgoing.volume = 0f
        }
        runCatching { engine.reset() }
        _state.update {
            it.copy(
                isAutoMixActive = false,
                manualMixPending = false,
                isMixRecovering = false,
                autoMixState = AutoMixState.IDLE,
                autoMixProgress = 0f,
                autoMixPlanLabel = null,
                autoMixKeyPair = null,
                autoMixVocalSafe = true,
            )
        }
        if (!playerDelegate.isInitialized()) return
        outgoingPlayer = null
        val standby = outgoing ?: currentStandby()
        standby?.stop()
        standby?.clearMediaItems()
        standbyQueue = emptyList()
        standbyIndex = C.INDEX_UNSET
        if (outgoing == null) player.volume = 1f
        setAutoMixRoles(player, null)
        autoMixSinksByPlayer[player]?.forEach { it.setAutoMixEnabled(automixEnabled) }
        // Re-lock DAC routing & sample rate to the newly promoted active track cleanly.
        val promotedRateHz = autoMixSinksByPlayer[player]
            ?.firstNotNullOfOrNull { it.currentMixOutputSampleRateHz() }
            ?: currentSourceRateHz()
        applyDacRoutingFor(promotedRateHz)
    }

    /**
     * The standby player without creating one. Never forces the lazy primary:
     * when [player] IS the secondary the primary was necessarily built first.
     */
    private fun currentStandby(): ExoPlayer? =
        if (player === secondaryPlayer) {
            playerDelegate.value.takeIf { playerDelegate.isInitialized() }
        } else {
            secondaryPlayer
        }

    /** Builds the standby on first crossfade; afterwards it is reused and swapped. */
    @MainThread
    private fun standbyOrCreate(): ExoPlayer = currentStandby() ?: run {
        val engine = NativeAudioEngine(settingsPreferences, equalizerPreferences, applicationScope)
        engine.setBluetoothAacOptimization(
            bluetoothA2dpActive && cachedMiscSettings.bluetoothHeadroomEnabled && !bitPerfectEnabled,
        )
        if (systemEffectsEffective) {
            engine.setEqualizer(false, FloatArray(NativeAudioEngine.EQUALIZER_BAND_COUNT))
            engine.setStudioMasterClarity(false)
            engine.setBauerCrossfeedEnabled(false)
            engine.setAnalogTubeWarmthEnabled(false)
            engine.setMonoBassEnabled(false)
            engine.setSpatialImmersionEnabled(false)
            engine.systemFlattened = true
        }
        val effects = AudioEffectsEngine(equalizerPreferences, settingsPreferences, applicationScope, loudnessPrefs)
        effects.setBitPerfectActive(bitPerfectEnabled && !isSpatialAudioCodec(_state.value.audioCodec))
        effects.setUsbExclusiveActive(usbExclusiveSinkActive)
        effects.setSystemEffectsActive(systemEffectsEffective)
        if (bitPerfectEnabled && !isSpatialAudioCodec(_state.value.audioCodec)) {
            engine.setBitPerfect(true)
        }
        secondaryNativeEngine = engine
        secondaryEffects = effects
        createPlayer({ engine }, effects, false).also { secondaryPlayer = it }
    }

    /**
     * Installs the current queue on the standby and lets it prepare, so the next
     * track spends the rest of this one buffering. Runs as soon as the next item
     * is resolved instead of at the edge of the fade window: with short-TTL
     * module/addon FLAC URLs the old inside-the-window arm left no time to
     * resolve, prepare and buffer, and every such fade became a hard cut.
     * Re-armed automatically when the item at [nextIndex] is replaced (a TTL
     * refresh swaps it), and torn down by [cancelCrossfade] on every queue edit.
     */
    @MainThread
    private fun armCrossfadeStandby(nextIndex: Int, nextItem: MediaItem, initialCueMs: Long = 0L) {
        val standby = standbyOrCreate()
        // Lock standby Deck B's output sample rate to Deck A's current output rate when mixing
        // (essential when e.g. Deck A is 96kHz Hi-Res FLAC and Deck B is 44.1kHz Lossless or Opus).
        val preview = _state.value.autoMixPreview
        val useNativeMix = automixEnabled && preview?.fromFormat?.maxFadeMs == Long.MAX_VALUE &&
            preview.toFormat.maxFadeMs == Long.MAX_VALUE
        val activeMixRateHz = autoMixSinksByPlayer[player]
            ?.firstNotNullOfOrNull { it.currentMixOutputSampleRateHz() }
            ?: currentSourceRateHz()
            ?: 48_000
        autoMixSinksByPlayer[standby]?.forEach { sink ->
            sink.setAutoMixActive(false)
            sink.setAutoMixEnabled(useNativeMix)
            sink.setOutputSampleRateOverride(if (useNativeMix || !automixEnabled) activeMixRateHz else null)
        }
        val resolvedCueMs = if (initialCueMs > 0L) {
            initialCueMs
        } else {
            activeMixDecision?.takeIf { automixEnabled && !it.shouldBypass }?.cueInMs?.coerceAtLeast(0L) ?: 0L
        }
        standbyCuedPositionMs = resolvedCueMs
        standbyQueue = (0 until player.mediaItemCount).map(player::getMediaItemAt)
        standbyIndex = nextIndex
        standby.volume = 0f
        standby.setAudioAttributes(player.audioAttributes, false)
        standby.playWhenReady = false
        standby.pause()
        standby.setMediaItems(standbyQueue, nextIndex, resolvedCueMs)
        standby.prepare()
        crossfadeStandbyArmed = true
        crossfadeStandbyPreparing = true
        logCrossfadeDecision(
            "armed",
            "index=$nextIndex cue=${resolvedCueMs}ms track='${nextItem.mediaMetadata.title}'",
        )
    }

    @MainThread
    private fun scheduleAutoDJStandbyFallback(
        nextIndex: Int,
        currentIndex: Int,
        overlapMs: Long,
    ) {
        if (autoDJStandbyFallbackJob?.isActive == true) return
        if (nextIndex !in 0 until player.mediaItemCount || currentIndex != player.currentMediaItemIndex) return
        val currentMediaId = player.currentMediaItem?.mediaId ?: return
        val nextMediaId = player.getMediaItemAt(nextIndex).mediaId
        autoDJStandbyFallbackJob = applicationScope.launch {
            delay(AUTO_DJ_STANDBY_GRACE_MS)
            withContext(Dispatchers.Main.immediate) {
                if (automixEnabled || outgoingPlayer != null || !playerDelegate.isInitialized() ||
                    player.currentMediaItemIndex != currentIndex ||
                    player.currentMediaItem?.mediaId != currentMediaId ||
                    player.nextMediaItemIndex != nextIndex ||
                    nextIndex !in 0 until player.mediaItemCount ||
                    player.getMediaItemAt(nextIndex).mediaId != nextMediaId
                ) return@withContext

                val standby = currentStandby()
                val standbyReadyForNext = standby != null && crossfadeStandbyArmed &&
                    standbyIndex == nextIndex &&
                    standby.currentMediaItem?.mediaId == nextMediaId &&
                    standby.playbackState == Player.STATE_READY
                if (standby != null && standbyReadyForNext) {
                    val effectiveBitPerfect = bitPerfectEnabled && !isSpatialAudioCodec(_state.value.audioCodec)
                    if (effectiveBitPerfect) {
                        resolveAndPlayQueueItem(nextIndex)
                        return@withContext
                    }
                    handOffCrossfade(standby, overlapMs, null)
                } else {
                    logCrossfadeDecision(
                        "standby-timeout",
                        "index=$nextIndex state=${standby?.playbackState} -> direct queue start",
                    )
                    _state.update { it.copy(isBuffering = false) }
                    resolveAndPlayQueueItem(nextIndex)
                }
            }
        }
    }

    /**
     * One line per crossfade decision, rate-limited per key. Only the hand-off
     * used to log, which is why a missed fade was indistinguishable from a
     * disabled one; the armed/waiting states repeat on every 60ms tick and must
     * not flood logcat.
     */
    @MainThread
    private fun logCrossfadeDecision(key: String, detail: String) {
        val now = SystemClock.elapsedRealtime()
        if (lastCrossfadeLogKey == key && now - lastCrossfadeLogAtMs < CROSSFADE_LOG_THROTTLE_MS) return
        lastCrossfadeLogKey = key
        lastCrossfadeLogAtMs = now
        android.util.Log.i("MusicPlayer", "Crossfade[$key]: $detail")
    }

    @MainThread
    private fun stopNativeBlend() {
        nativeBlendFallbackActive = true
        autoMixSinksByPlayer[outgoingPlayer]?.forEach { it.setAutoMixEnabled(false) }
        autoMixSinksByPlayer[player]?.forEach { it.setAutoMixEnabled(false) }
        runCatching { nativeAutoMixEngine.get().reset() }
        setAutoMixRoles(player, null)
        _state.update { it.copy(autoMixPreview = it.autoMixPreview?.copy(beatSyncBpm = null, description = "Volume crossfade")) }
    }

    private fun clearManualMixRequest() {
        if (manualMixTarget == null) return
        manualMixTarget = null
        _state.update { it.copy(manualMixPending = false) }
    }

    @MainThread
    private fun updateCrossfade(positionMs: Long): Boolean {
        val effectiveBitPerfect = bitPerfectEnabled && !isSpatialAudioCodec(_state.value.audioCodec)
        if ((!crossfadeEnabled && !automixEnabled) || effectiveBitPerfect || (automixEnabled && bitPerfectEnabled)) return false
        outgoingPlayer?.let { outgoing ->
            if (!player.isPlaying) {
                autoMixLastTickMs = 0L
                if (!player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) return false
                if (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE) {
                    // Free a blocked ring writer and let A cover B's refill. The normal
                    // renderer watchdog can now retry B even while this fade is suspended.
                    if (!nativeBlendFallbackActive) stopNativeBlend()
                    if (outgoing.isPlaying) {
                        outgoing.volume = 1f
                        player.volume = 0f
                        overlapDurationMs = (overlapDurationMs - autoMixElapsedMs).coerceAtLeast(1L)
                        autoMixElapsedMs = 0L
                    } else {
                        cancelCrossfade()
                    }
                    if (recoveryEnabled) _state.update { it.copy(isMixRecovering = true) }
                }
                return false
            }
            val nowMs = SystemClock.elapsedRealtime()
            val incomingPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
            val isEngineFading = automixEnabled
            val speed = outgoing.playbackParameters.speed.takeIf { it.isFinite() && it > 0.25f } ?: 1f
            val tailMs = outgoing.duration.takeIf { it > 0L }?.let {
                ((it - outgoing.currentPosition).coerceAtLeast(0L) / speed).toLong()
            } ?: Long.MAX_VALUE
            var wallProgress = if (isEngineFading) {
                if (autoMixLastTickMs > 0L) {
                    autoMixElapsedMs += (nowMs - autoMixLastTickMs).coerceIn(0L, 500L)
                }
                autoMixLastTickMs = nowMs
                autoMixElapsedMs = maxOf(autoMixElapsedMs, overlapDurationMs - tailMs)
                (autoMixElapsedMs.toFloat() / overlapDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1.5f)
            } else {
                (incomingPos.toFloat() / overlapDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            }
            val autoMixEngineInstance = nativeAutoMixEngine.get()
            val sinksSupportNativeMix = !nativeBlendFallbackActive &&
                automixEnabled &&
                autoMixEngineInstance.isAvailable &&
                autoMixSinksByPlayer[outgoing]?.any { it.isAutoMixPathReady() } == true &&
                autoMixSinksByPlayer[player]?.any { it.isAutoMixPathReady() } == true
            val nativeEngineState = if (sinksSupportNativeMix) autoMixEngineInstance.state else AutoMixState.IDLE
            val nativeBlendStalled = sinksSupportNativeMix &&
                (nativeEngineState == AutoMixState.SOURCE_STARVED ||
                    (nativeEngineState == AutoMixState.IDLE && nowMs - autoMixHandoffStartedAtMs >= 350L))
            if (nativeBlendStalled || (automixEnabled && !nativeBlendFallbackActive && !sinksSupportNativeMix && (nowMs - autoMixHandoffStartedAtMs) >= 150L)) {
                stopNativeBlend()
                if (nativeEngineState == AutoMixState.SOURCE_STARVED) {
                    // The native path has returned to full outgoing gain. Start the player
                    // fade from that same gain, within the time left in the overlap.
                    overlapDurationMs = (overlapDurationMs - autoMixElapsedMs).coerceAtLeast(1L)
                    autoMixElapsedMs = 0L
                    wallProgress = 0f
                }
                android.util.Log.w(
                    "MusicPlayer",
                    "AutoMix fallback to dual-deck fade (state=$nativeEngineState sinksReady=$sinksSupportNativeMix)",
                )
            }
            val isNativeSinkBlending = !nativeBlendFallbackActive && sinksSupportNativeMix
            val nativeProgress = if (isNativeSinkBlending) autoMixEngineInstance.transitionProgress else 0f
            if (isNativeSinkBlending) {
                transferGain = maxOf(transferGain, AutoMixContinuity.transferGain(
                    minOf(tailMs, overlapDurationMs - autoMixElapsedMs), overlapDurationMs,
                ))
            }
            val nativeComplete = isNativeSinkBlending && (
                nativeEngineState == AutoMixState.POST_RESTORE ||
                    nativeProgress >= 0.999f
                )
            val isBlendComplete = if (isNativeSinkBlending) {
                nativeComplete || transferGain >= 1f || outgoing.playbackState == Player.STATE_ENDED || outgoing.playerError != null
            } else {
                wallProgress >= 1f || outgoing.playbackState == Player.STATE_ENDED || outgoing.playerError != null
            }
            if (isBlendComplete) {
                cancelCrossfade()
            } else {
                val progress = wallProgress.coerceIn(0f, 1f)
                if (automixEnabled) {
                    val audibleProgress = if (isNativeSinkBlending) nativeProgress + (1f - nativeProgress) * transferGain else progress
                    outgoingWaveform?.progress = audibleProgress
                    incomingWaveform?.progress = audibleProgress
                    _state.update { it.copy(autoMixState = AutoMixState.FADING_AUTO, autoMixProgress = audibleProgress,
                        isAutoMixActive = true, isMixRecovering = false) }
                }
                if (isNativeSinkBlending) {
                    // The master already contains B. Complementary gains avoid doubling it.
                    player.volume = transferGain
                    outgoing.volume = 1f - transferGain
                    outgoing.playWhenReady = true
                } else {
                    // Smooth perceptual fade: adaptive curve for AutoMix or S-curve/quadratic for crossfade
                    if (automixEnabled) {
                        val gains = AutoMixCurve.calculateGains(progress, activeMixCurveType)
                        player.volume = gains.deckBGain.coerceIn(0f, 1f)
                        outgoing.volume = gains.deckAGain.coerceIn(0f, 1f)
                    } else {
                        val outGain = (1f - progress) * (1f - progress)
                        val inGain = progress * progress
                        player.volume = inGain
                        outgoing.volume = outGain
                    }
                    outgoing.playWhenReady = true
                }
            }
            return false
        }
        if (!player.isPlaying || player.repeatMode == Player.REPEAT_MODE_ONE) {
            clearManualMixRequest()
            return false
        }
        // Time the handoff off the best-known duration. Requiring the TRUE
        // container duration alone means TIME_UNSET streams (YouTube WebM/MP4
        // takes 30-40s to parse) never arm. Fall back to the seeded /
        // resolve-time duration also used by the progress bar.
        //
        // A window opened off a duration that belongs to ANOTHER track is worse
        // than no window at all: `remaining` crosses its threshold seconds into
        // a full-length track and the hand-off abandons the rest of it. So
        // effectiveDuration returns 0 here rather than the outgoing track's
        // length, and this track simply idles until its own duration is known.
        if (manualMixTarget != null && SystemClock.elapsedRealtime() >= manualMixDeadlineMs) {
            clearManualMixRequest()
        }
        val timingDurationMs = player.duration.takeIf { it > 0L }
            ?: effectiveDuration(player.duration, player, _state.value.durationMs).takeIf { it > 0L }
            ?: return false
        val nextIndex = player.nextMediaItemIndex
        val hasNext = nextIndex != C.INDEX_UNSET &&
            nextIndex != player.currentMediaItemIndex &&
            nextIndex in 0 until player.mediaItemCount
        val nextItem = if (hasNext) player.getMediaItemAt(nextIndex) else null
        val stream = nextItem?.localConfiguration?.customCacheKey?.let(preparedStreams::get)
        val livePosMs = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
            .takeIf { it > 0L } ?: positionMs.coerceAtLeast(0L)
        // Pure state only: never materializes the standby just to ask whether it
        // is already armed, which would build a second player on the first tick
        // of every track.
        val armedForNext = crossfadeStandbyArmed && standbyIndex == nextIndex &&
            standbyQueue.size == player.mediaItemCount &&
            standbyQueue.getOrNull(nextIndex) == nextItem
        val standby = currentStandby()
        if (manualMixTarget != nextItem?.mediaId) clearManualMixRequest()
        if (!hasNext || nextItem == null) {
            clearAdaptiveMixPlan()
            return false
        }
        if (automixEnabled) {
            val decision = refreshAdaptiveMixPlan(
                nextItem = nextItem,
                nextStream = stream,
                standby = standby,
                armedForNext = armedForNext,
                timingDurationMs = timingDurationMs,
                livePosMs = livePosMs,
            ) ?: return false
            val nextResolved = nextItem.localConfiguration?.uri?.scheme != "neonsong"
            val streamExpired = stream?.isExpired() == true
            val manual = manualMixTarget != null
            if (decision.shouldBypass && !manual) {
                if (nextResolved && !streamExpired) {
                    if (armedForNext) cancelCrossfade()
                    logCrossfadeDecision("idle-bypass", decision.bypassReason ?: "bypass")
                }
                // The normal queue resolver also handles bypassed album transitions.
                return false
            } else {
                val speed = player.playbackParameters.speed.takeIf { it.isFinite() && it > 0.25f } ?: 1f
                val msUntilCueOut = if (manual) 0L else ((decision.cueOutMs - livePosMs) / speed).toLong()
                val armLeadMs = _state.value.autoMixPreview?.prepareLeadMs ?: CROSSFADE_ARM_LEAD_MS
                val standbyReady = armedForNext && standby?.playbackState == Player.STATE_READY &&
                    standby.currentMediaItem?.mediaId == nextItem.mediaId
                if ((!nextResolved || streamExpired) &&
                    (cachedMiscSettings.automixRandom || msUntilCueOut <= armLeadMs + CROSSFADE_PREP_REFRESH_LEAD_MS)
                ) {
                    val nowMs = SystemClock.elapsedRealtime()
                    val dueForKick = lastCrossfadeResolveIndex != nextIndex ||
                        nowMs - lastCrossfadeResolveKickMs >= CROSSFADE_RESOLVE_RETRY_MS
                    logCrossfadeDecision(
                        if (!nextResolved) "adaptive-unresolved" else "adaptive-expired",
                        "index=$nextIndex remaining=${timingDurationMs - livePosMs}ms " +
                            "inFlight=${preloadJob?.isActive == true} dueForKick=$dueForKick",
                    )
                    if (dueForKick && preloadJob?.isActive != true) {
                        lastCrossfadeResolveIndex = nextIndex
                        lastCrossfadeResolveKickMs = nowMs
                        preloadNextTrack(nextIndex, nextItem.toPlayableTrack())
                    }
                    return false
                }
                if (!armedForNext) {
                    if (msUntilCueOut <= armLeadMs && nextResolved) {
                        armCrossfadeStandby(nextIndex, nextItem, decision.cueInMs)
                    } else {
                        logCrossfadeDecision(
                            "idle-adaptive-wait",
                            "cueOutDelta=${msUntilCueOut}ms hasNext=$hasNext resolved=$nextResolved",
                        )
                    }
                    return false
                }
                if (recoveryEnabled && !standbyReady && standby != null &&
                    standbyWatchdog.shouldRetry(nextItem.mediaId, SystemClock.elapsedRealtime(),
                        standby.bufferedPosition, standby.playerError != null || standby.playbackState == Player.STATE_IDLE)
                ) {
                    logCrossfadeDecision("recover-standby", "index=$nextIndex")
                    _state.update { it.copy(isMixRecovering = true) }
                    armCrossfadeStandby(nextIndex, nextItem, decision.cueInMs)
                    return false
                }
                if (standbyReady && _state.value.isMixRecovering) _state.update { it.copy(isMixRecovering = false) }
                if (standby != null && standbyReady &&
                    kotlin.math.abs(standbyCuedPositionMs - decision.cueInMs) >
                    (if (decision.style == AdaptiveTransitionStyle.RANDOM_BEATMIX) 12L else 80L)
                ) {
                    standby.seekTo(decision.cueInMs)
                    standbyCuedPositionMs = decision.cueInMs
                    return false
                }
                if (msUntilCueOut > 0L) {
                    if (standbyReady) crossfadeStandbyPreparing = false
                    else {
                        logCrossfadeDecision(
                            "waiting-ready",
                            "remaining=${timingDurationMs - livePosMs}ms state=${standby?.playbackState} " +
                                "buffered=${standby?.bufferedPosition}ms",
                        )
                    }
                    return false
                }
                if (standby == null || !standbyReady) {
                    logCrossfadeDecision(
                        "waiting-ready",
                        "remaining=${timingDurationMs - livePosMs}ms state=${standby?.playbackState} " +
                            "buffered=${standby?.bufferedPosition}ms",
                    )
                    return false
                }
                if (standbyQueue.size != player.mediaItemCount ||
                    standbyQueue.indices.any { standbyQueue[it] != player.getMediaItemAt(it) }
                ) {
                    cancelCrossfade()
                    return false
                }
                val remainingMs = ((timingDurationMs - livePosMs) / speed).toLong()
                if (remainingMs <= 0L) return false
                if (!manual && decision.style == AdaptiveTransitionStyle.RANDOM_BEATMIX &&
                    !RandomBeatSearch.isCurrentCue(decision.cueOutMs, livePosMs)
                ) return false
                // Do not leave a song early if these output paths cannot apply the required tempo change.
                if (!manual && decision.style == AdaptiveTransitionStyle.RANDOM_BEATMIX &&
                    kotlin.math.abs(decision.tempoRatio - 1f) > 0.004f && !canSyncDecks(player, standby)
                ) {
                    randomSyncUnavailable = true
                    activeMixInputsSig = null
                    nextPlanCheckMs = 0L
                    return false
                }
                val overlap = AutoMixContinuity.overlap(
                    plannedMs = decision.overlapMs,
                    remainingMs = if (manual) minOf(remainingMs, decision.overlapMs) else remainingMs,
                    bufferedAheadMs = standby.bufferedPosition - standby.currentPosition,
                    incomingRemainingMs = standby.duration.takeIf { it > 0L }?.let { it - standby.currentPosition },
                    speed = speed,
                ) ?: return false
                handOffCrossfade(standby, overlap, decision)
                return true
            }
        }

        val plan = planCrossfade(
            CrossfadePlanInput(
                crossfadeEnabled = true,
                bitPerfectEnabled = false,
                isPlaying = player.isPlaying,
                repeatOne = player.repeatMode == Player.REPEAT_MODE_ONE,
                durationMs = timingDurationMs,
                positionMs = livePosMs,
                crossfadeMs = crossfadeDurationMs,
                playbackSpeed = player.playbackParameters.speed,
                hasNextItem = hasNext,
                nextItemResolved = nextItem?.localConfiguration?.uri?.scheme != "neonsong",
                streamExpired = stream?.isExpired() == true,
                standbyArmedForNext = armedForNext,
                standbyReady = armedForNext && standby?.playbackState == Player.STATE_READY,
                standbyDurationMs = if (armedForNext) standby?.duration ?: 0L else 0L,
                standbyBufferedMs = if (armedForNext) {
                    runCatching { standby?.bufferedPosition ?: 0L }.getOrDefault(0L)
                } else 0L,
                armLeadMs = CROSSFADE_ARM_LEAD_MS,
                refreshLeadMs = CROSSFADE_PREP_REFRESH_LEAD_MS,
            ),
        )

        when (plan) {
            // Idle carries the blocking gate (disabled/bit-perfect/paused/no-next/
            // too-early/...). It used to return silently, which made a missed fade
            // indistinguishable from a disabled one in logcat; rate-limited here
            // so the 60ms ticker cannot flood.
            is CrossfadeDecision.Idle -> {
                logCrossfadeDecision(
                    "idle-${plan.reason.name.lowercase()}",
                    "remaining=${timingDurationMs - livePosMs}ms hasNext=$hasNext " +
                        "armed=$armedForNext ready=${standby?.playbackState == Player.STATE_READY}",
                )
                return false
            }

            is CrossfadeDecision.ResolveNext -> {
                // Unresolved or dead-signed next item. Refreshing early
                // (CROSSFADE_PREP_REFRESH_LEAD_MS) instead of at the window edge
                // is what lets provider-module FLAC actually blend.
                //
                // A module that keeps failing must not be re-requested on every
                // tick, so kicks are spaced by CROSSFADE_RESOLVE_RETRY_MS and
                // re-armed whenever the target index changes.
                val nowMs = SystemClock.elapsedRealtime()
                val dueForKick = lastCrossfadeResolveIndex != nextIndex ||
                    nowMs - lastCrossfadeResolveKickMs >= CROSSFADE_RESOLVE_RETRY_MS
                logCrossfadeDecision(
                    plan.reason.name.lowercase(),
                    "index=$nextIndex remaining=${timingDurationMs - livePosMs}ms " +
                        "inFlight=${preloadJob?.isActive == true} dueForKick=$dueForKick",
                )
                if (dueForKick && preloadJob?.isActive != true) {
                    lastCrossfadeResolveIndex = nextIndex
                    lastCrossfadeResolveKickMs = nowMs
                    preloadNextTrack(nextIndex, nextItem?.toPlayableTrack())
                }
                return false
            }

            CrossfadeDecision.Arm -> {
                if (nextItem != null) armCrossfadeStandby(nextIndex, nextItem)
                return false
            }

            CrossfadeDecision.WaitingForReady -> {
                logCrossfadeDecision(
                    "waiting-ready",
                    "remaining=${timingDurationMs - livePosMs}ms state=${standby?.playbackState} " +
                        "buffered=${standby?.bufferedPosition}ms",
                )
                return false
            }

            CrossfadeDecision.WaitingForWindow -> {
                // Buffered: let the outgoing track's background caching resume.
                crossfadeStandbyPreparing = false
                return false
            }

            is CrossfadeDecision.HandOff -> {
                if (standby == null || nextItem == null) return false
                // A queue edit during preparation must never start a stale next track.
                if (standbyQueue.size != player.mediaItemCount ||
                    standbyQueue.indices.any { standbyQueue[it] != player.getMediaItemAt(it) }
                ) {
                    cancelCrossfade()
                    return false
                }
                handOffCrossfade(standby, plan.overlapMs)
                return true
            }
        }
    }

    @MainThread
    private fun canSyncDecks(outgoing: ExoPlayer, standby: ExoPlayer): Boolean {
        if (!nativeAutoMixEngine.get().isAvailable) return false
        val rate = autoMixSinksByPlayer[outgoing]?.firstOrNull { it.isAutoMixPathReady() }
            ?.currentOutputSampleRateHz() ?: return false
        return autoMixSinksByPlayer[standby]?.any {
            it.isAutoMixPathReady() && it.currentOutputSampleRateHz() == rate
        } == true
    }

    /** Swaps the standby in as the active player and starts the blend. */
    @MainThread
    private fun handOffCrossfade(
        standby: ExoPlayer,
        overlapMs: Long,
        decision: AdaptiveMixDecision? = activeMixDecision,
    ) {
        val outgoing = player
        clearManualMixRequest()
        transferGain = 0f
        val shuffleOrder = mutableListOf<Int>()
        val timeline = outgoing.currentTimeline
        var index = timeline.getFirstWindowIndex(outgoing.shuffleModeEnabled)
        while (index != C.INDEX_UNSET) {
            shuffleOrder.add(index)
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, outgoing.shuffleModeEnabled)
        }
        standby.setShuffleOrder(DefaultShuffleOrder(shuffleOrder.toIntArray(), Random.nextLong()))
        standby.shuffleModeEnabled = outgoing.shuffleModeEnabled
        standby.repeatMode = outgoing.repeatMode
        standby.playbackParameters = outgoing.playbackParameters
        activeMixCurveType = decision?.curveType ?: resolveMixCurveType(preferredAutomixCurveType)
        val cuePosMs = (decision?.cueInMs ?: standbyCuedPositionMs).coerceAtLeast(0L)
        overlapDurationMs = overlapMs
        autoMixHandoffStartedAtMs = SystemClock.elapsedRealtime()
        outgoing.volume = 1f
        standby.volume = 0f
        outgoing.removeListener(listener)
        outgoing.setAudioAttributes(outgoing.audioAttributes, false)
        outgoing.repeatMode = Player.REPEAT_MODE_OFF
        outgoing.shuffleModeEnabled = false
        outgoing.removeMediaItems(outgoing.currentMediaItemIndex + 1, outgoing.mediaItemCount)
        outgoingPlayer = outgoing
        activePlayer = standby
        nativeBlendFallbackActive = false
        val preview = _state.value.autoMixPreview
        // Simple fades can stay on the two live AudioTracks for the entire transition.
        // Only use the shared PCM ring when the plan needs cross-deck DSP.
        val needsDsp = decision?.beatLocked == true || decision?.echoEnabled == true ||
            activeMixCurveType == AutoMixCurveType.BASS_SWAP_CLUB
        val isNativeSinkBlending = automixEnabled && needsDsp && overlapMs >= 2_000L &&
            preview?.fromFormat?.maxFadeMs == Long.MAX_VALUE && preview.toFormat.maxFadeMs == Long.MAX_VALUE &&
            canSyncDecks(outgoing, standby)
        if (isNativeSinkBlending) {
            // Keep the outgoing deck as the native audible master and re-arm pending fade cleanly.
            autoMixSinksByPlayer[outgoing]?.forEach { it.setAutoMixEnabled(true) }
            autoMixSinksByPlayer[standby]?.forEach { it.setAutoMixEnabled(true) }
            setAutoMixRoles(outgoing, standby)
            standby.volume = 0f
        } else {
            nativeBlendFallbackActive = true
            setAutoMixRoles(standby, null)
            autoMixSinksByPlayer[outgoing]?.forEach { it.setAutoMixEnabled(false) }
            autoMixSinksByPlayer[standby]?.forEach { it.setAutoMixEnabled(false) }
        }
        if (automixEnabled) {
            outgoingWaveform = MixWaveform()
            incomingWaveform = MixWaveform()
            autoMixSinksByPlayer[outgoing]?.forEach { it.mixWaveform = outgoingWaveform }
            autoMixSinksByPlayer[standby]?.forEach { it.mixWaveform = incomingWaveform }
        }
        standby.addListener(listener)
        standby.setAudioAttributes(standby.audioAttributes, true)
        standby.play()
        if (isNativeSinkBlending) {
            runCatching {
                val engine = nativeAutoMixEngine.get()
                engine.setCurveType(decision?.nativeCurveIndex ?: preferredAutomixCurveType)
                engine.setEchoEnabled(decision?.echoEnabled ?: false)
                val tempo = decision?.bpmA ?: 120f
                engine.setAnalyzedBpms(tempo, if (decision?.beatLocked == true) decision.bpmB ?: tempo else tempo)
                engine.setSkipLeadingSilenceTrim(cuePosMs > 0L)
                engine.triggerFadeDurationMs(overlapMs)
            }
        }
        // The standby is now the live player; the outgoing one is the next
        // standby. Cleared so the downloader resumes caching the new track.
        crossfadeStandbyArmed = false
        crossfadeStandbyPreparing = false
        lastCrossfadeLogKey = null
        autoMixElapsedMs = 0L
        autoMixLastTickMs = SystemClock.elapsedRealtime()
        if (automixEnabled) {
            _state.update {
                it.copy(
                    autoMixState = AutoMixState.FADING_AUTO, isAutoMixActive = true, autoMixProgress = 0f,
                    autoMixPreview = preview?.copy(
                        overlapMs = overlapMs,
                        cueOutMs = outgoing.currentPosition.coerceAtLeast(0L),
                        description = if (isNativeSinkBlending || !needsDsp) preview.description else "Volume crossfade",
                        beatSyncBpm = preview.beatSyncBpm.takeIf { isNativeSinkBlending },
                    ),
                )
            }
        }

        // Fire transition BEFORE mutating _state so listen stats and shuffle history
        // capture the outgoing track and its real played position.
        listener.onMediaItemTransition(standby.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)

        val handoffPosMs = runCatching { standby.currentPosition.coerceAtLeast(0L) }
            .getOrDefault(cuePosMs)
            .let { pos -> if (pos > 0L) pos else cuePosMs }

        // Immediately update player state to the new track so the UI never freezes on the previous song
        val nextTrack = standby.currentMediaItem?.toPlayableTrack()
            ?: _state.value.queue.getOrNull(standby.currentMediaItemIndex)
        if (nextTrack != null) {
            _state.update {
                it.copy(
                    current = nextTrack,
                    currentIndex = standby.currentMediaItemIndex,
                    durationMs = standby.duration.takeIf { d -> d > 0 } ?: nextTrack.durationMs ?: 0L,
                    positionMs = handoffPosMs,
                    isPlaying = true,
                    isBuffering = false,
                )
            }
        } else {
            _state.update { it.copy(isPlaying = true, isBuffering = false) }
        }
        playheadKey = standby.currentMediaItem?.mediaId ?: _state.value.current?.mediaIdKey()
        playheadPosMs = handoffPosMs
        playheadWallMs = SystemClock.elapsedRealtime()
        playheadMoving = true
        android.util.Log.i(
            "MusicPlayer",
            "Crossfade: handing off '${outgoing.currentMediaItem?.mediaMetadata?.title}' -> " +
                "'${standby.currentMediaItem?.mediaMetadata?.title}' (overlap=${overlapDurationMs}ms style=${decision?.style})",
        )
        refresh(standby)
    }

    private fun updateBitPerfectState() {
        // Bit-Perfect applies to stereo lossless/PCM streams (FLAC, YouTube Music, local downloads).
        // Dolby Atmos / Spatial audio requires system decoding & binaural virtualization;
        // forcing bit-perfect bypass or bit-perfect mixer on Atmos mutes the output.
        val isSpatial = isSpatialAudioCodec(_state.value.audioCodec)
        val effectiveBitPerfect = bitPerfectEnabled && !isSpatial
        val primaryOk = runCatching {
            val engine = nativeAudioEngine.get()
            engine.setBitPerfect(effectiveBitPerfect)
            engine.isAvailable && engine.isBitPerfectActive() == effectiveBitPerfect
        }.getOrDefault(false)
        audioEffectsEngine.setBitPerfectActive(effectiveBitPerfect)
        val secondaryOk = secondaryNativeEngine?.let { engine ->
            runCatching {
                engine.setBitPerfect(effectiveBitPerfect)
                engine.isAvailable && engine.isBitPerfectActive() == effectiveBitPerfect
            }.getOrDefault(false)
        } ?: true
        secondaryEffects?.setBitPerfectActive(effectiveBitPerfect)
        nativeBitPerfectApplied = primaryOk && secondaryOk
        android.util.Log.i(
            "MusicPlayer",
            "BIT-PERFECT REQUEST enabled=$effectiveBitPerfect nativeApplied=$nativeBitPerfectApplied " +
                "(primary=$primaryOk secondary=$secondaryOk)",
        )
        // Volume settles here (not only on DAC route/resolve events) so a
        // legacy auto-max restore owed by older builds is settled promptly
        // when the toggle flips, with or without a USB DAC attached.
        manageDacSystemVolume(effectiveBitPerfect)
        updateSystemEffectsState()
    }

    /**
     * System audio-effects mode: pref ON + mixer route = flat in-app DSP and
     * a published audio session for external EQ / OEM Dolby. Bypass routes
     * (bit-perfect, USB exclusive) suspend it automatically; ending the mode
     * re-pushes the user's DSP prefs (collectors only fire on change).
     */
    private fun updateSystemEffectsState() {
        val bypassRoute = nativeBitPerfectApplied || usbExclusiveSinkActive
        val effective = systemEffectsModePref && !bypassRoute
        if (effective == systemEffectsEffective) return
        systemEffectsEffective = effective
        val engines = listOfNotNull(
            runCatching { nativeAudioEngine.get() }.getOrNull(),
            secondaryNativeEngine,
        )
        if (effective) {
            val zeros = FloatArray(NativeAudioEngine.EQUALIZER_BAND_COUNT)
            engines.forEach { engine ->
                runCatching { engine.setEqualizer(false, zeros) }
                runCatching { engine.setStudioMasterClarity(false) }
                runCatching { engine.setBauerCrossfeedEnabled(false) }
                runCatching { engine.setAnalogTubeWarmthEnabled(false) }
                runCatching { engine.setMonoBassEnabled(false) }
                runCatching { engine.setSpatialImmersionEnabled(false) }
                engine.systemFlattened = true
            }
        } else {
            engines.forEach { it.systemFlattened = false }
            applicationScope.launch(Dispatchers.IO) {
                val eq = runCatching { equalizerPreferences.settings.first() }.getOrNull()
                val misc = runCatching { settingsPreferences.settings.first() }.getOrNull()
                val gains = eq?.gainsDb?.toFloatArray()
                    ?.takeIf { it.size == NativeAudioEngine.EQUALIZER_BAND_COUNT }
                engines.forEach { engine ->
                    if (gains != null) {
                        runCatching { engine.setEqualizer(eq?.enabled == true, gains) }
                    }
                    if (misc != null) {
                        runCatching { engine.setStudioMasterClarity(misc.isStudioMasterClarityEnabled) }
                        runCatching { engine.setClarityPreset(ClarityPresets.fromIndex(misc.clarityPreset)) }
                        runCatching { engine.setClarityAtmosBypass(misc.clarityAtmosBypass) }
                        runCatching { engine.setBauerCrossfeedEnabled(misc.bauerCrossfeedEnabled) }
                        runCatching { engine.setAnalogTubeWarmthEnabled(misc.analogTubeWarmthEnabled) }
                        runCatching { engine.setMonoBassEnabled(misc.monoBassEnabled) }
                        runCatching { engine.setSpatialImmersionEnabled(misc.spatialImmersionEnabled) }
                        runCatching { engine.setSpatialTone(misc.spatialTone) }
                        runCatching { engine.setSpatialImmersionStrength(misc.spatialImmersionPreset.strength) }
                    }
                }
            }
        }
        runCatching { audioEffectsEngine.setSystemEffectsActive(effective) }
        runCatching { secondaryEffects?.setSystemEffectsActive(effective) }
        runCatching { systemEffectsBridge.setModeActive(effective) }
        android.util.Log.i(
            "MusicPlayer",
            "SYSTEM EFFECTS effective=$effective (pref=$systemEffectsModePref bypassRoute=$bypassRoute)",
        )
        PlaybackDiagnostics.event(
            "SystemEffects",
            "effective=$effective pref=$systemEffectsModePref bypassRoute=$bypassRoute",
        )
    }

    /** Forwards USB-access permission requests to [UsbDacMonitor]. */
    fun requestUsbPermission() = usbDacMonitor.requestPermission()

    /** Device key already prompted for USB access (deny = no nagging). */
    private var usbPermissionPromptedKey: String? = null

    /**
     * Asks for direct USB access when Bit-Perfect is on and a USB audio
     * peripheral is present but not yet granted. Once per device: a deny is
     * respected until the DAC is detached (which clears the key via null).
     * No peripheral / already granted / toggle off = silent no-op.
     */
    private fun maybeRequestUsbPermission() {
        if (!bitPerfectEnabled || !usbExclusivePrefEnabled) return
        val dac = usbDacMonitor.state.value.dac ?: run {
            usbPermissionPromptedKey = null
            return
        }
        if (!dac.hasUsbPeripheral || dac.usbPermissionGranted) return
        val key = "${dac.vendorId}:${dac.productId}:${dac.name}"
        if (usbPermissionPromptedKey == key) return
        usbPermissionPromptedKey = key
        runCatching { usbDacMonitor.requestPermission() }
    }

    private fun findOutputDevice(deviceId: Int): AudioDeviceInfo? = runCatching {
        audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.id == deviceId }
    }.getOrNull()

    private fun currentSourceRateHz(): Int? =
        if (isSpatialAudioCodec(_state.value.audioCodec)) 48000
        else _state.value.samplingRateKHz?.times(1000.0)?.toInt()?.takeIf { it > 0 }

    private fun dacRateFor(resolved: ResolvedStream): Int? =
        if (isSpatialAudioCodec(resolved.audioCodec) || isSpatialAudioCodec(_state.value.audioCodec)) 48000
        else resolved.samplingRateKHz?.times(1000.0)?.toInt()?.takeIf { it > 0 }
            ?: currentSourceRateHz()

    private fun exclusiveUsbWanted(): Boolean {
        if (isCasting) return false
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return false
        if (!bitPerfectEnabled || !usbExclusivePrefEnabled) return false
        // E-AC-3 JOC / 360 RA is multichannel. Exclusive USB is stereo PCM
        // only — keep Android's decoder+mixer so Atmos actually plays.
        if (isSpatialAudioCodec(_state.value.audioCodec)) return false
        val dac = usbDacMonitor.state.value.dac
        return dac?.hasUsbPeripheral == true && dac.usbPermissionGranted
    }

    /** True only for genuine Atmos decode: an E-AC-3 JOC decoder. A plain
     *  `audio/eac3`/`ac3` decoder (common, video-passthrough silicon) cannot
     *  render an Atmos music stream — treating it as capable used to request
     *  spatial manifests that ExoPlayer then choked on (3003 → retry loop →
     *  "Playback interrupted") instead of dropping to stereo. */
    private val isAtmosSpatialDecoderAvailable: Boolean by lazy {
        runCatching {
            val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
            codecList.codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { type ->
                    type.equals("audio/eac3-joc", ignoreCase = true)
                }
            }
        }.getOrDefault(false)
    }

    private val isEac3CoreDecoderAvailable: Boolean by lazy {
        val platform = runCatching {
            val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
            codecList.codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { type ->
                    type.equals("audio/eac3-joc", ignoreCase = true) ||
                        type.equals("audio/eac3", ignoreCase = true) ||
                        type.equals("audio/ac3", ignoreCase = true)
                }
            }
        }.getOrDefault(false)
        // Bundled FFmpeg decodes the E-AC-3 core of JOC streams on any device.
        val ffmpeg = runCatching {
            androidx.media3.decoder.ffmpeg.FfmpegLibrary.isAvailable() &&
                androidx.media3.decoder.ffmpeg.FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_E_AC3)
        }.getOrDefault(false)
        android.util.Log.i("MusicPlayer", "[E-AC-3 CORE] decoder availability platform=$platform ffmpeg=$ffmpeg")
        platform || ffmpeg
    }

    @androidx.annotation.VisibleForTesting
    internal val isAtmosDecoderAvailable: Boolean
        get() = isEac3CoreDecoderAvailable

    fun isSpatialAudioSupportedOnDevice(): Boolean {
        // Genuine spatial rendering requires hardware E-AC-3 JOC support or Android Spatializer.
        // Software FFmpeg core decoding alone only downmixes/decodes core audio and is NOT genuine spatial rendering.
        if (isAtmosSpatialDecoderAvailable) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
            val am = audioManager ?: return false
            val spatializer = am.spatializer
            if (spatializer.isAvailable && spatializer.isEnabled) {
                return true
            }
        }
        return false
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S_V2)
    private object SpatializerHelper {
        fun registerListener(
            context: Context,
            audioManager: AudioManager,
            onChanged: () -> Unit,
        ) {
            val spatializer = audioManager.spatializer
            spatializer.addOnSpatializerStateChangedListener(
                ContextCompat.getMainExecutor(context),
                object : android.media.Spatializer.OnSpatializerStateChangedListener {
                    override fun onSpatializerEnabledChanged(sp: android.media.Spatializer, enabled: Boolean) {
                        android.util.Log.i("MusicPlayer", "System Spatializer enabled changed: $enabled")
                        onChanged()
                    }

                    override fun onSpatializerAvailableChanged(sp: android.media.Spatializer, available: Boolean) {
                        android.util.Log.i("MusicPlayer", "System Spatializer available changed: $available")
                        onChanged()
                    }
                }
            )
        }
    }

    private fun setupSpatializerListener() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
            val am = audioManager ?: return
            runCatching {
                SpatializerHelper.registerListener(appContext, am) {
                    updateSignalPath()
                    if (isSpatialAudioCodec(_state.value.audioCodec)) {
                        applyDacRoutingFor(48000)
                    }
                }
            }
        }
    }

    /**
     * Routes ExoPlayer output to the USB DAC at the track's native rate.
     * Always active when a DAC is present (it can only improve delivery);
     * the Bit-Perfect toggle decides bypass, volume policy and verdict.
     * The SOURCE rate always drives the output-stream request (44.1/48/
     * 88.2/96/176.4/192/352.8/384 kHz) — never a fixed 48 kHz — so no
     * Neon Song resampler runs when the route accepts the source format.
     */
    private fun applyDacRoutingFor(sourceRateHz: Int?, streamCodec: String? = null) {
        val isSpatial = isSpatialAudioCodec(streamCodec) || isSpatialAudioCodec(_state.value.audioCodec)
        val effectiveRateHz = if (isSpatial) 48000 else sourceRateHz
        val dac = usbDacMonitor.state.value.dac
        val exclusiveWanted = exclusiveUsbWanted()
        exclusiveUsbOutput.setWanted(exclusiveWanted)
        audioSinks.forEach { sink ->
            sink.setBitPerfectRequested(!isSpatial && bitPerfectEnabled)
            sink.syncExclusiveUsb(exclusiveWanted)
        }
        val exclusive = exclusiveUsbOutput.isActive()
        usbExclusiveSinkActive = exclusive
        runCatching { audioEffectsEngine.setUsbExclusiveActive(exclusive) }
        runCatching { secondaryEffects?.setUsbExclusiveActive(exclusive) }
        // Same-family fallback for DACs lacking the source rate (88.2 ->
        // 44.1 kHz): the exclusive stream opens at the supported rate with
        // native soxr conversion instead of failing onto the mixer. Null =
        // native rate (or no DAC / not exclusive): today's behavior.
        // The signal path stays honest automatically — the resampler check
        // fails, so a converted track can never report gold.
        val usbRates = exclusiveUsbOutput.supportedHardwareRatesHz()
        val platformRates = dac?.sampleRatesHz.orEmpty()
        val dacRates = when {
            usbRates.isNotEmpty() && platformRates.isNotEmpty() ->
                usbRates.filter { it in platformRates }.ifEmpty { usbRates }
            usbRates.isNotEmpty() -> usbRates
            platformRates.isNotEmpty() -> platformRates
            else -> {
                val known = exclusiveUsbOutput.lastHardwareRateHz()
                if (known > 0) listOf(known) else emptyList()
            }
        }
        val fallbackHz = if (exclusiveWanted && dac != null) {
            selectExclusiveRateFallback(effectiveRateHz, dacRates)
        } else {
            null
        }
        val device = if (!exclusive && dac != null && dac.deviceId > 0 && (effectiveRateHz ?: 0) > 0) {
            findOutputDevice(dac.deviceId)
        } else {
            null
        }
        routedDacDeviceId = device?.id
        val isBtA2dp = bluetoothA2dpActive && dac == null && !exclusive && !bitPerfectEnabled
        val targetOutputRateOverride = when {
            isSpatial -> null
            isBtA2dp -> 48_000 // Direct 48 kHz libsoxr HQ lock for Bluetooth A2DP / AAC
            else -> effectiveRateHz
        }

        // Ensure C++ headroom flag stays synced whenever Bit-Perfect or route changes
        val enableBtHeadroom = isBtA2dp && cachedMiscSettings.bluetoothHeadroomEnabled
        runCatching { nativeAudioEngine.get().setBluetoothAacOptimization(enableBtHeadroom) }
        runCatching { secondaryNativeEngine?.setBluetoothAacOptimization(enableBtHeadroom) }

        audioSinks.forEach { sink ->
            runCatching { sink.setPreferredDevice(if (exclusive) null else device) }
            runCatching { sink.setOutputSampleRateOverride(targetOutputRateOverride) }
            runCatching { sink.setExclusiveFallbackRateHz(fallbackHz, effectiveRateHz) }
        }
        android.util.Log.i(
            "MusicPlayer",
            "BIT-PERFECT OUTPUT REQUEST srcRate=$effectiveRateHz " +
                "dac=${dac?.name} routed=${device != null} exclusive=$exclusive " +
                "wanted=$exclusiveWanted bitPerfect=$bitPerfectEnabled isSpatial=$isSpatial " +
                "rateFallback=${fallbackHz?.let { "$effectiveRateHz->$it" } ?: "none"}",
        )
        usbDacMonitor.setRouteRequested(exclusive || device != null)
        exclusiveUsbOutput.syncListeningGain()
        manageDacSystemVolume(!isSpatial && bitPerfectEnabled)
        updateSystemEffectsState()
    }

    /**
     * Volume stays workable in Bit-Perfect: the app never forces the system
     * level to MAX, so the keys always do something and there is no ear-blast
     * on engage. Below-unity gain is applied in software on the direct sink
     * path (a granted BIT_PERFECT bypass ignores AudioTrack volume), and the
     * signal-path verdict honestly reports scaled output until unity — MAX
     * (or a hardware-volume route) is still the only bit-exact state.
     * A manual change mid-session is respected and never overwritten.
     *
     * The persisted session below only settles restores owed by older builds
     * that used to auto-max; this build never strands the level at max.
     */
    private fun manageDacSystemVolume(engaged: Boolean) {
        if (engaged) return
        val manager = audioManager ?: return
        if (dacVolumeManaged || persistedVolumeManaged()) {
            dacVolumeManaged = false
            val saved = savedSystemVolume.takeIf { it >= 0 } ?: persistedSavedVolume()
            val max = runCatching { manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
            val current = runCatching { manager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(-1)
            if (saved in 0 until max && current == max) {
                runCatching { manager.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0) }
            }
            savedSystemVolume = -1
            persistVolumeSession(saved = -1, managed = false)
        }
    }

    private fun volumeSessionPrefs() =
        appContext.getSharedPreferences("neonsong_bitperfect_volume", Context.MODE_PRIVATE)

    private fun persistedVolumeManaged(): Boolean = runCatching {
        volumeSessionPrefs().getBoolean(KEY_VOLUME_MANAGED, false)
    }.getOrDefault(false)

    private fun persistedSavedVolume(): Int = runCatching {
        volumeSessionPrefs().getInt(KEY_VOLUME_SAVED, -1)
    }.getOrDefault(-1)

    private fun persistVolumeSession(saved: Int, managed: Boolean) {
        runCatching {
            volumeSessionPrefs().edit()
                .putInt(KEY_VOLUME_SAVED, saved)
                .putBoolean(KEY_VOLUME_MANAGED, managed)
                .apply()
        }
    }

    /** Rebuilds the verified signal-path report; main thread (reads player). */
    private fun updateSignalPath() {
        val snapshot = _state.value
        val trackKey = snapshot.current?.let { track ->
            track.videoId?.takeIf { id -> id.isNotBlank() }
                ?: "${track.title}|${track.artist}"
        }
        if (trackKey != lastHealthTrackKey) {
            lastHealthTrackKey = trackKey
            healthTracker.reset()
        }
        val initialized = playerDelegate.isInitialized()
        val exclusive = exclusiveUsbOutput.isActive() || audioSinks.any { sink ->
            runCatching { sink.isExclusiveUsbActive() }.getOrDefault(false)
        }
        val isConverting = audioSinks.any { sink ->
            runCatching { sink.isExclusiveConverting() }.getOrDefault(false)
        } || exclusiveUsbOutput.isClockFallbackActive()
        val clockFallback = exclusive && isConverting
        val exclusiveRate = exclusiveUsbOutput.currentRateHz()
        val appRateHz = if (exclusive && exclusiveRate > 0) {
            exclusiveRate
        } else {
            audioSinks.firstNotNullOfOrNull { sink ->
                runCatching { sink.currentOutputSampleRateHz() }.getOrNull()?.takeIf { it > 0 }
            } ?: 0
        }
        val sourceRateHz = if (isSpatialAudioCodec(snapshot.audioCodec)) 48000
        else snapshot.samplingRateKHz?.times(1000.0)?.toInt()?.takeIf { it > 0 }
            ?: (if (!clockFallback) appRateHz.takeIf { exclusive && it > 0 } else null)
            ?: audioSinks.firstNotNullOfOrNull { sink ->
                runCatching { sink.exclusiveSourceSampleRateHz() }.getOrNull()?.takeIf { it > 0 }
            }
        // Backfill the MEASURED rate into state when metadata omitted it
        // (rate only — never depth). Without this a stream that reported only
        // a depth would render as a bare "24-BIT FLAC" for audio the pipeline
        // proves is running at 96kHz.
        // Spatial is excluded: its 48kHz here is a forced pipeline rate.
        if (snapshot.samplingRateKHz == null && (sourceRateHz ?: 0) > 0 &&
            !isSpatialAudioCodec(snapshot.audioCodec)
        ) {
            _state.update { it.copy(samplingRateKHz = sourceRateHz!! / 1000.0) }
        }
        val platformRateHz = runCatching { audioManager?.mixerRateHz() }.getOrNull() ?: 0
        val speed = if (initialized) {
            runCatching { player.playbackParameters.speed }.getOrDefault(snapshot.speed)
        } else {
            snapshot.speed
        }
        val playerUnity = if (initialized) {
            runCatching { player.volume == 1f }.getOrDefault(true)
        } else {
            true
        }
        // Effective gain is what the sinks forwarded to AudioTrack: ducking
        // scales it without touching player.volume, so observe the sinks.
        val appVolume = if (initialized) {
            val sinkVolume = audioSinks.minOfOrNull { sink ->
                runCatching { sink.currentVolume() }.getOrDefault(1f)
            } ?: 1f
            minOf(if (playerUnity) 1f else 0f, sinkVolume)
        } else {
            1f
        }
        val sysMax = runCatching {
            audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        }.getOrNull() ?: 0
        val sysVol = runCatching {
            audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC)
        }.getOrNull() ?: 0
        val sysFixed = runCatching {
            audioManager?.isVolumeFixed()
        }.getOrNull() == true
        val dac = usbDacMonitor.state.value.dac
        val srcLabel = snapshot.audioCodec
            ?: if (snapshot.isLossless) "LOSSLESS" else "Audio"
        usbExclusiveSinkActive = exclusive
        val sinkDirect = exclusive || audioSinks.any { sink ->
            runCatching { sink.isBitPerfectBypassActive() }.getOrDefault(false)
        }
        val sinkStale = !exclusive && audioSinks.any { sink ->
            runCatching { sink.isBitPerfectConfigStale() }.getOrDefault(false)
        }
        val dspBypassActuallyActive = !clockFallback &&
            (exclusive || (bitPerfectEnabled && nativeBitPerfectApplied && sinkDirect && !sinkStale))
        val mixerBypassGranted = audioSinks.any {
            runCatching { it.isPlatformBitPerfectConfigured() }.getOrDefault(false)
        }
        val routedRequested = exclusive ||
            (routedDacDeviceId != null && routedDacDeviceId == dac?.deviceId)
        val hardwareVolume = exclusive && exclusiveUsbOutput.usesHardwareVolume()
        val exclusiveAppVolume = if (exclusive && hardwareVolume) {
            1f
        } else if (exclusive) {
            exclusiveUsbOutput.softwareGain()
        } else {
            appVolume
        }
        exclusiveUsbOutput.syncListeningGain()
        _signalPath.value = evaluateSignalPath(
            SignalPathInput(
                sourceLabel = srcLabel,
                sourceRateHz = sourceRateHz,
                // The source row follows the same shared hi-res rule as the pill
                // (resolveDepthForDisplay), so the dialog can never disagree
                // with the badge. Only when that yields nothing do we fall back
                // to parsing an explicit depth out of the label; the sample
                // rate alone still never asserts a depth here.
                sourceBitDepth = resolveDepthForDisplay(
                    snapshot.bitDepth,
                    snapshot.samplingRateKHz,
                )
                    ?: parseQualityFromCodec(srcLabel)?.substringBefore('/')?.toIntOrNull()
                    ?: parseQualityFromCodec(snapshot.audioCodec)?.substringBefore('/')?.toIntOrNull()
                    ?: inferBitDepth(snapshot, allowRateGuess = false),
                isLossless = snapshot.isLossless,
                appOutputRateHz = appRateHz,
                platformMixerRateHz = platformRateHz,
                platformBitPerfectConfigured = mixerBypassGranted,
                dspBypassEnabled = dspBypassActuallyActive,
                crossfadeMixing = outgoingPlayer != null,
                speed = speed,
                appVolume = exclusiveAppVolume,
                systemVolume = sysVol,
                systemVolumeMax = sysMax,
                systemVolumeFixed = sysFixed || hardwareVolume,
                dac = dac,
                routedToDac = routedRequested,
                routeVerified = exclusive && !clockFallback && exclusiveUsbOutput.isClockMatched(),
                driftPpm = healthTracker.driftPpm,
                glitchCount = healthTracker.glitchCount,
                isPlaying = snapshot.isPlaying,
                usbExclusiveActive = exclusive,
                exclusiveClockMatched = exclusive && !clockFallback && exclusiveUsbOutput.isClockMatched(),
                exclusiveHardwareVolume = hardwareVolume,
                exclusiveFailureReason = exclusiveUsbOutput.lastFailureReason.takeIf { !exclusive },
                clockFallbackResampled = clockFallback,
                parametricEqActive = com.neonsong.app.playback.eq.ParametricEqNative.isEngaged(),
                bluetoothHeadroomActive = bluetoothA2dpActive && (dac == null || !dac.hasUsbPeripheral) && !exclusive && cachedMiscSettings.bluetoothHeadroomEnabled && !bitPerfectEnabled,
                bluetoothHeadroomDisabledByUser = bluetoothA2dpActive && (dac == null || !dac.hasUsbPeripheral) && !exclusive && !cachedMiscSettings.bluetoothHeadroomEnabled && !bitPerfectEnabled,
                bluetoothDeviceName = bluetoothDeviceName,
                spatialImmersionActive = !bitPerfectEnabled && !systemEffectsEffective && cachedMiscSettings.spatialImmersionEnabled,
            ),
        )
    }

    private fun allNativeEngines(): List<NativeAudioEngine> = listOfNotNull(
        runCatching { nativeAudioEngine.get() }.getOrNull(),
        secondaryNativeEngine,
    )

    private fun allEffectsEngines(): List<AudioEffectsEngine> = listOfNotNull(
        audioEffectsEngine,
        secondaryEffects,
    )

    /** Unified DSP sync: pushes live 16-band EQ preview across primary & standby engines and AudioFX. */
    fun syncEqualizerPreview(enabled: Boolean, gainsDb: FloatArray) {
        allNativeEngines().forEach { engine ->
            runCatching { engine.setEqualizer(enabled, gainsDb) }
        }
        allEffectsEngines().forEach { effects ->
            runCatching { effects.setEqualizerPreview(enabled, gainsDb) }
        }
    }

    /** Unified DSP sync: applies Studio Master Clarity across primary & standby engines immediately. */
    fun syncStudioMasterClarity(enabled: Boolean) {
        allNativeEngines().forEach { engine ->
            runCatching { engine.setStudioMasterClarity(enabled) }
        }
    }

    /** Unified DSP sync: applies Clarity output preset across primary & standby engines immediately. */
    fun syncClarityPreset(preset: ClarityPreset) {
        smartRouteProfileManager.onClarityPresetChanged(preset.index)
        allNativeEngines().forEach { engine ->
            runCatching { engine.setClarityPreset(preset) }
        }
    }

    /** Unified DSP sync: applies Clarity spatial bypass across primary & standby engines immediately. */
    fun syncClarityAtmosBypass(enabled: Boolean) {
        allNativeEngines().forEach { engine ->
            runCatching { engine.setClarityAtmosBypass(enabled) }
        }
    }

    /** Unified DSP sync: updates Bit-Perfect mode across primary & standby engines and AudioFX immediately. */
    fun syncBitPerfectMode(enabled: Boolean) {
        bitPerfectEnabled = enabled
        updateBitPerfectState()
    }

    fun setSpatialImmersionEnabled(enabled: Boolean) {
        applicationScope.launch {
            settingsPreferences.setSpatialImmersionEnabled(enabled)
            cachedMiscSettings = cachedMiscSettings.copy(spatialImmersionEnabled = enabled)
            allNativeEngines().forEach { engine -> runCatching { engine.setSpatialImmersionEnabled(enabled) } }
            updateSignalPath()
        }
    }

    fun setHrtfHeadScale(scale: Float) {
        applicationScope.launch { settingsPreferences.setHrtfHeadScale(scale) }
    }

    fun setVocalInstrumentSeparation(separation: Float) {
        applicationScope.launch { settingsPreferences.setVocalInstrumentSeparation(separation) }
    }

    fun setSpatialTone(tone: SpatialTone) {
        applicationScope.launch { settingsPreferences.setSpatialTone(tone) }
    }

    fun setSpatialImmersionPreset(preset: SpatialImmersionPreset) {
        applicationScope.launch {
            settingsPreferences.setSpatialImmersionPreset(preset)
            cachedMiscSettings = cachedMiscSettings.copy(spatialImmersionPreset = preset)
            allNativeEngines().forEach { engine -> runCatching { engine.setSpatialImmersionStrength(preset.strength) } }
            updateSignalPath()
        }
    }

    fun seekToQueueItem(index: Int) = onMain {
        if (isCasting) {
            val snapshot = _state.value
            if (index in snapshot.queue.indices) {
                val targetTrack = snapshot.queue[index]
                resetPlayhead(0L, targetTrack.mediaIdKey())
                _state.value = snapshot.copy(current = targetTrack, currentIndex = index,
                    positionMs = 0, durationMs = targetTrack.durationMs ?: findKnownDuration(targetTrack) ?: 0L, error = null)
                castHubOrNull()?.loadMusicTrackOnChromecast(_state.value)
            }
            return@onMain
        }
        val snapshot = _state.value
        // If user taps the song currently playing, restart it from 0:00 immediately
        if (index in snapshot.queue.indices && index == snapshot.currentIndex) {
            if (snapshot.error != null || player.currentMediaItem?.localConfiguration?.uri?.scheme == "neonsong") {
                resolveAndPlayQueueItem(index)
            } else {
                seekTo(0)
                player.play()
            }
            return@onMain
        }
        if (index in snapshot.queue.indices && index != snapshot.currentIndex) {
            recordHistory(snapshot.current?.mediaIdKey())
        }
        resetPlayhead(0L, snapshot.queue.getOrNull(index)?.mediaIdKey())
        if (index in 0 until player.mediaItemCount) {
            resolveAndPlayQueueItem(index)
        } else {
            playPendingQueueItem(index, _state.value)
        }
    }
    fun previous() = onMain {
        if (isCasting) {
            if (_state.value.positionMs > 5_000) seekTo(0)
            else seekToQueueItem(previousQueueIndex(_state.value))
            return@onMain
        }
        cancelCrossfade()
        val pendingState = _state.value
        if (player.currentPosition > 5_000) {
            seekTo(0)
        } else {
            // Under shuffle, walk the explicit listening history first:
            // the engine permutation is rebuilt on toggle/handoff/edits, so
            // its "previous" is often a song never heard in this session.
            // With exhausted history there is no heard song to return to —
            // restart instead of jumping to a random unheard track.
            val historyIndex = if (pendingState.shuffleEnabled) popHistoryIndex(pendingState) else null
            if (historyIndex == null && pendingState.shuffleEnabled) {
                seekTo(0)
                return@onMain
            }
            val activeBaseIndex = if (playRequest?.isActive == true && pendingState.currentIndex in 0 until player.mediaItemCount) {
                pendingState.currentIndex
            } else {
                player.currentMediaItemIndex
            }
            // Under REPEAT_ONE the engine loops previous onto the current
            // item, so a manual previous would replay the same track and
            // look dead. Fall through to the logical queue order instead;
            // a single-track loop (no logical previous) still replays.
            val enginePrev = if (player.currentTimeline.isEmpty) {
                player.previousMediaItemIndex.takeIf { it != C.INDEX_UNSET }
            } else {
                player.currentTimeline.getPreviousWindowIndex(
                    activeBaseIndex,
                    player.repeatMode,
                    player.shuffleModeEnabled
                ).takeIf { it != C.INDEX_UNSET }
            }
            val repeatOne = player.repeatMode == Player.REPEAT_MODE_ONE ||
                pendingState.repeatMode == Player.REPEAT_MODE_ONE
            val index = historyIndex
                ?: if (enginePrev == null || (repeatOne && enginePrev == activeBaseIndex)) {
                    val logical = previousQueueIndex(pendingState)
                    if (logical != C.INDEX_UNSET) logical else enginePrev
                } else {
                    enginePrev
                }
            index.takeIf { it != C.INDEX_UNSET }?.let {
                if (it in 0 until player.mediaItemCount) resolveAndPlayQueueItem(it)
                else playPendingQueueItem(it, pendingState)
            }
        }
    }
    fun next() = onMain {
        if (isCasting) {
            seekToQueueItem(nextQueueIndex(_state.value))
            return@onMain
        }
        val pendingState = _state.value
        recordHistory(pendingState.current?.mediaIdKey())
        if (automixEnabled && outgoingPlayer == null) {
            val standby = currentStandby()
            val nextIndex = player.nextMediaItemIndex
            val hasNext = nextIndex != C.INDEX_UNSET && nextIndex in 0 until player.mediaItemCount
            val nextItem = if (hasNext) player.getMediaItemAt(nextIndex) else null
            val armedForNext = crossfadeStandbyArmed && standbyIndex == nextIndex &&
                standbyQueue.size == player.mediaItemCount &&
                standbyQueue.getOrNull(nextIndex) == nextItem
            if (standby != null && armedForNext && standby.playbackState == Player.STATE_READY) {
                val bpm = nativeAutoMixEngine.get().deckABpm.takeIf { it in 50f..220f } ?: 120f
                val msPerBeat = (60_000f / bpm).toLong()
                val fourBarsMs = 4 * 4 * msPerBeat
                handOffCrossfade(standby, fourBarsMs)
                return@onMain
            }
        }
        val activeBaseIndex = if (playRequest?.isActive == true && pendingState.currentIndex in 0 until player.mediaItemCount) {
            pendingState.currentIndex
        } else {
            player.currentMediaItemIndex
        }
        val engineNext = if (player.currentTimeline.isEmpty) {
            player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }
        } else {
            player.currentTimeline.getNextWindowIndex(
                activeBaseIndex,
                player.repeatMode,
                player.shuffleModeEnabled
            ).takeIf { it != C.INDEX_UNSET }
        }
        // Under REPEAT_ONE the engine loops next/previous onto the current
        // item, so a manual next would replay the same track and look dead.
        // Fall through to the logical queue order instead; a single-track
        // loop (no logical next) still replays via the engine index.
        val repeatOne = player.repeatMode == Player.REPEAT_MODE_ONE ||
            pendingState.repeatMode == Player.REPEAT_MODE_ONE
        val index = if (engineNext == null || (repeatOne && engineNext == activeBaseIndex)) {
            val logical = nextQueueIndex(pendingState)
            if (logical != C.INDEX_UNSET) logical else engineNext
        } else {
            engineNext
        }
        index.takeIf { it != C.INDEX_UNSET }?.let {
            if (it in 0 until player.mediaItemCount) resolveAndPlayQueueItem(it)
            else playPendingQueueItem(it, pendingState)
        }
    }

    private fun recordHistory(mediaIdKey: String?) {
        if (mediaIdKey.isNullOrBlank()) return
        synchronized(playHistory) {
            if (playHistory.lastOrNull() == mediaIdKey) return
            playHistory.addLast(mediaIdKey)
            while (playHistory.size > MAX_PLAY_HISTORY) playHistory.removeFirst()
        }
    }

    /**
     * Queue tracks plus history entries still present in the queue, for
     * recently-played exclusion sets. History stores keys only; entries
     * that left the queue can't be resolved back to tracks and are skipped.
     */
    private fun List<PlayableTrack>.withHistoryTracks(): List<PlayableTrack> {
        val historyKeys = synchronized(playHistory) { playHistory.toList() }
        if (historyKeys.isEmpty()) return this
        val byKey = associateBy { it.mediaIdKey() }
        return this + historyKeys.mapNotNull { byKey[it] }
    }

    /**
     * Newest history entry that still exists in [snapshot]'s queue and isn't
     * the current track, resolved to its present queue index (or null).
     */
    private fun popHistoryIndex(snapshot: MusicPlayerState): Int? {
        val currentKey = snapshot.current?.mediaIdKey()
        synchronized(playHistory) {
            while (playHistory.isNotEmpty()) {
                val key = playHistory.removeLast()
                if (key == currentKey) continue
                val index = snapshot.queue.indexOfFirst { it.mediaIdKey() == key }
                if (index >= 0) return index
            }
        }
        return null
    }

    @androidx.annotation.VisibleForTesting
    internal fun recordHistoryForTesting(mediaIdKey: String?) = recordHistory(mediaIdKey)

    @androidx.annotation.VisibleForTesting
    internal fun popHistoryIndexForTesting(snapshot: MusicPlayerState): Int? = popHistoryIndex(snapshot)

    @androidx.annotation.VisibleForTesting
    internal fun withHistoryTracksForTesting(tracks: List<PlayableTrack>): List<PlayableTrack> = tracks.withHistoryTracks()

    @androidx.annotation.VisibleForTesting
    internal fun getPlayHistoryForTesting(): List<String> = synchronized(playHistory) { playHistory.toList() }

    @androidx.annotation.VisibleForTesting
    internal fun clearPlayHistoryForTesting() = synchronized(playHistory) { playHistory.clear() }

    @androidx.annotation.VisibleForTesting
    internal fun advancePlayheadForTesting(playing: Boolean): Long = advancePlayhead(playing)

    @androidx.annotation.VisibleForTesting
    internal fun getPlayheadKeyForTesting(): String? = playheadKey

    @androidx.annotation.VisibleForTesting
    internal fun getPlayheadPosMsForTesting(): Long = playheadPosMs

    @androidx.annotation.VisibleForTesting
    internal fun setCurrentTrackForTesting(track: PlayableTrack?) {
        _state.update { it.copy(current = track) }
    }

    @androidx.annotation.VisibleForTesting
    internal fun cancelCrossfadeForTesting() = cancelCrossfade()

    @androidx.annotation.VisibleForTesting
    internal val streamResolverForTesting: StreamResolveCoordinator
        get() = streamResolver

    @androidx.annotation.VisibleForTesting
    internal suspend fun resolvePreferredQueueStreamForTesting(track: PlayableTrack): ResolvedStream? =
        resolvePreferredQueueStream(track)

    @androidx.annotation.VisibleForTesting
    internal fun findPreparedStreamForTesting(
        track: PlayableTrack,
        videoId: String?,
        bypassLossless: Boolean,
    ): ResolvedStream? = findPreparedStreamFor(track, videoId, bypassLossless)

    @androidx.annotation.VisibleForTesting
    internal fun isWorthSwappingForTesting(current: ResolvedStream, candidate: ResolvedStream): Boolean =
        isWorthSwapping(current, candidate)

    @androidx.annotation.VisibleForTesting
    internal fun registerPreparedStreamForTesting(stream: ResolvedStream) = registerPreparedStream(stream)

    @androidx.annotation.VisibleForTesting
    internal fun setAutoMixActiveForTesting(active: Boolean, progress: Float) {
        _state.update {
            it.copy(
                isAutoMixActive = active,
                autoMixState = if (active) AutoMixState.FADING_FAST else AutoMixState.IDLE,
                autoMixProgress = progress,
            )
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun getPlayRequestGenerationForTesting(): Long = playRequestGeneration.get()

    @androidx.annotation.VisibleForTesting
    internal fun isResolvingMediaIdForTesting(mediaId: String): Boolean = resolvingMediaIds.containsKey(mediaId)

    @androidx.annotation.VisibleForTesting
    internal fun determineTargetWakeMode(track: PlayableTrack?): Int {
        if (track == null) return C.WAKE_MODE_LOCAL
        val url = track.playbackUrl.orEmpty()
        if (url.startsWith("http://") || url.startsWith("https://")) {
            return C.WAKE_MODE_NETWORK
        }
        if (url.startsWith("/") || url.startsWith("file://")) {
            return C.WAKE_MODE_LOCAL
        }
        if (url.startsWith("content://")) {
            val uri = runCatching { android.net.Uri.parse(url) }.getOrNull()
            val authority = uri?.authority.orEmpty()
            val isKnownLocalProvider = authority == "media" ||
                authority == "com.android.providers.media.documents" ||
                authority == "com.android.externalstorage.documents"
            return if (isKnownLocalProvider) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK
        }
        if (!track.videoId.isNullOrBlank() && url.isBlank()) {
            return C.WAKE_MODE_NETWORK
        }
        return C.WAKE_MODE_LOCAL
    }

    private fun updatePlayerWakeMode(track: PlayableTrack? = _state.value.current) {
        if (!playerDelegate.isInitialized()) return
        val targetMode = determineTargetWakeMode(track)
        runCatching {
            player.setWakeMode(targetMode)
        }
    }

    /**
     * Next queue indices in true playback order (shuffle/repeat aware) for
     * queue UI. Must be called on the main thread; falls back to logical
     * queue order when the engine isn't initialized yet.
     */
    fun peekUpcomingIndices(limit: Int = 3): List<Int> {
        val safeLimit = limit.coerceIn(1, 10)
        if (playerDelegate.isInitialized() && !player.currentTimeline.isEmpty) {
            val out = mutableListOf<Int>()
            var next = player.currentTimeline.getNextWindowIndex(
                player.currentMediaItemIndex, player.repeatMode, player.shuffleModeEnabled,
            )
            var guard = 0
            while (next != C.INDEX_UNSET && out.size < safeLimit && guard++ < player.mediaItemCount + 2) {
                if (next == player.currentMediaItemIndex) break
                if (next in 0 until player.mediaItemCount &&
                    player.getMediaItemAt(next).mediaId !in unavailableMediaIds
                ) {
                    out.add(next)
                }
                next = player.currentTimeline.getNextWindowIndex(next, player.repeatMode, player.shuffleModeEnabled)
            }
            return out
        }
        val snapshot = _state.value
        if (snapshot.queue.isEmpty() || snapshot.currentIndex !in snapshot.queue.indices) return emptyList()
        return ((snapshot.currentIndex + 1) until minOf(snapshot.currentIndex + 1 + safeLimit, snapshot.queue.size)).toList()
    }

    /**
     * Under shuffle, an inserted timeline item lands at a random permutation
     * spot — "Play next" wouldn't play next and "Add to queue" wouldn't play
     * last. Splice [index] into the live shuffle permutation instead:
     * [last] = false puts it directly after the current track, true appends
     * it at the end of the play order. Main thread only.
     */
    @MainThread
    private fun placeInsertedIndexInShuffleOrder(index: Int, last: Boolean) {
        if (!player.shuffleModeEnabled) return
        val timeline = player.currentTimeline
        if (timeline.isEmpty || index !in 0 until player.mediaItemCount) return
        val order = mutableListOf<Int>()
        var cursor = timeline.getFirstWindowIndex(true)
        var guard = 0
        while (cursor != C.INDEX_UNSET && guard++ < player.mediaItemCount + 1) {
            order.add(cursor)
            cursor = timeline.getNextWindowIndex(cursor, Player.REPEAT_MODE_OFF, true)
        }
        if (index !in order) return
        order.remove(index)
        val currentIndex = player.currentMediaItemIndex
        val currentPos = order.indexOf(currentIndex)
        if (last || currentPos == -1) {
            order.add(index)
        } else {
            val at = (currentPos + 1).coerceIn(0, order.size)
            order.add(at, index)
        }
        player.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), Random.nextLong()))
    }

    /**
     * In ExoPlayer, replaceMediaItem() internally removes and re-inserts the
     * item into ShuffleOrder at a completely random position (using
     * DefaultShuffleOrder.cloneAndInsert). This scrambles the upcoming order,
     * causes the current track to be placed into the future and repeat, or
     * changes which track plays next. Preserve the exact active permutation.
     */
    @MainThread
    private fun replaceMediaItemPreservingShuffle(index: Int, mediaItem: MediaItem) {
        if (!player.shuffleModeEnabled || player.currentTimeline.isEmpty) {
            player.replaceMediaItem(index, mediaItem)
            return
        }
        val timeline = player.currentTimeline
        val count = player.mediaItemCount
        val order = mutableListOf<Int>()
        var cursor = timeline.getFirstWindowIndex(true)
        var guard = 0
        while (cursor != C.INDEX_UNSET && guard++ < count + 1) {
            order.add(cursor)
            cursor = timeline.getNextWindowIndex(cursor, Player.REPEAT_MODE_OFF, true)
        }
        player.replaceMediaItem(index, mediaItem)
        if (order.size == count && index in order) {
            player.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), Random.nextLong()))
        }
    }

    private fun nextQueueIndex(state: MusicPlayerState): Int {
        val queue = state.queue
        if (queue.isEmpty()) return C.INDEX_UNSET
        val start = (state.currentIndex + 1).coerceAtLeast(0)
        // Shuffle fallback (engine has no next, e.g. repeat-off at the true
        // permutation end): with repeat-all/one keep going on a random track,
        // otherwise stop — an unconditional random jump here made shuffle
        // play forever and made manual-next at the end jump unpredictably.
        // Manual navigation only (auto-advance replays in place on ONE), so a
        // repeat-one next at the end wraps instead of silently doing nothing.
        val wrapRepeat = state.repeatMode == Player.REPEAT_MODE_ALL ||
            state.repeatMode == Player.REPEAT_MODE_ONE
        val ordered = if (state.shuffleEnabled) {
            if (wrapRepeat) queue.indices.shuffled() else emptyList()
        } else {
            (start until queue.size) + if (wrapRepeat) (0 until start) else emptyList()
        }
        return ordered.firstOrNull { it != state.currentIndex && queue[it].mediaIdKey() !in unavailableMediaIds }
            ?: C.INDEX_UNSET
    }

    private fun previousQueueIndex(state: MusicPlayerState): Int {
        val queue = state.queue
        if (queue.isEmpty()) return C.INDEX_UNSET
        val start = state.currentIndex - 1
        // Manual navigation only: repeat-one wraps like repeat-all so a
        // manual previous never silently does nothing (auto-advance still
        // replays in place on ONE via handleNaturalTrackEnd).
        val wrapRepeat = state.repeatMode == Player.REPEAT_MODE_ALL ||
            state.repeatMode == Player.REPEAT_MODE_ONE
        val ordered = (start downTo 0) + if (wrapRepeat) (queue.lastIndex downTo 0) else emptyList()
        return ordered.firstOrNull { queue[it].mediaIdKey() !in unavailableMediaIds }
            ?: C.INDEX_UNSET
    }

    @MainThread
    private fun playPendingQueueItem(index: Int, pendingState: MusicPlayerState) {
        if (index !in pendingState.queue.indices) return
        if (index in 0 until player.mediaItemCount) {
            resolveAndPlayQueueItem(index)
        } else {
            startResolvedQueuePlayback(
                tracks = pendingState.queue,
                selectedIndex = index,
                startPositionMs = 0L,
                sourceLabel = pendingState.sourceLabel,
                endlessDiscover = pendingState.isEndlessQueue,
                startShuffled = pendingState.shuffleEnabled,
            )
        }
    }

    /**
     * Takes over playback of [index] after (re)installing its media source.
     * The loader thread may have already opened its own resolve of this
     * placeholder and started audible playback while the app-level resolve
     * was still in flight: rewinding to zero then replays the intro seconds
     * ("plays a moment then jumps"). Only seek when still at the very start.
     */
    @MainThread
    private fun takeOverPlayback(index: Int, expectedMediaId: String, resumeMs: Long? = null) {
        val alreadyAudible = player.currentMediaItemIndex == index &&
            player.currentMediaItem?.mediaId == expectedMediaId &&
            (player.isPlaying || player.currentPosition > 1_500L)
        if (resumeMs != null) {
            resetPlayhead(resumeMs, expectedMediaId)
            player.seekTo(index, resumeMs)
        } else if (!alreadyAudible) {
            player.seekToDefaultPosition(index)
        }
        if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) {
            PlaybackStartupLog.prepareStart()
            player.prepare()
        }
        player.play()
    }

    @MainThread
    private fun resolveAndPlayQueueItem(index: Int, resumeMs: Long? = null) {
        if (index !in 0 until player.mediaItemCount) {
            playPendingQueueItem(index, _state.value)
            return
        }
        cancelCrossfade()
        ensureForegroundService()
        val generation = playRequestGeneration.incrementAndGet()
        playRequest?.cancel()
        cancelStaleResolverWork("queue-item")
        cancelActiveUpgrade()
        preloadJob?.cancel()
        unavailableSkipJob?.cancel()
        unavailableSkipJob = null
        val mediaItem = player.getMediaItemAt(index)
        val track = mediaItem.toPlayableTrack()
        PlaybackStartupLog.begin(
            trackId = track.internalTrackId?.takeIf { it.isNotBlank() } ?: track.videoId.orEmpty(),
            youtubeVideoId = track.videoId,
        )
        track.playbackIdentity()?.let { streamResolver.playback.begin(it) }
        val prepared = mediaItem.localConfiguration?.customCacheKey?.let(preparedStreams::get)
            ?: preparedStreams.values.firstOrNull { it.url == mediaItem.localConfiguration?.uri?.toString() }
            ?: findPreparedStreamFor(track, track.videoId, track.mediaIdKey() in losslessBypassMediaIds)
        val preparedMatches = prepared?.youtubeCandidate?.videoId?.let { resolvedId ->
            track.videoId.isNullOrBlank() || resolvedId == track.videoId
        } ?: true
        if (!preparedMatches && prepared != null) {
            preparedStreams.remove(prepared.cacheKey)
            prepared.youtubeCandidate?.videoId?.takeIf { it.isNotBlank() }?.let { innerTube.invalidateCache(it) }
            track.playbackIdentity()?.let {
                streamResolver.cache.invalidate(it)
                innerTube.invalidateCache(it.youtubeVideoId)
            }
        }
        if (resumeMs == null && preparedMatches && mediaItem.localConfiguration?.uri?.scheme != "neonsong" && prepared?.isExpired() != true) {
            // Already resolved: publish quality synchronously so the badge is
            // correct from the first frame (no transition may fire for a
            // same-item play to republish it later). The stream is also staged,
            // because takeOverPlayback's seek fires the transition reset that
            // clears these very fields.
            prepared?.let { stream ->
                stagePendingQuality(mediaItem.mediaId, stream)
                stagePendingQuality(track.mediaIdKey(), stream)
                track.videoId?.let { stagePendingQuality(it, stream) }
                publishResolvedQuality(stream, expectedMediaId = mediaItem.mediaId)
            }
            PlaybackStartupLog.cacheLookupStart()
            PlaybackStartupLog.cacheLookupEnd(hit = true)
            takeOverPlayback(index, mediaItem.mediaId)
            val playing = prepared
            scheduleStartupFollowUp { preloadNextQueueItem(index) }
            if (playing != null && !playing.isLossless && playing.audioCodec != "DOLBY ATMOS") {
                scheduleQualityUpgrade(
                    track = track,
                    expectedMediaId = mediaItem.mediaId,
                    generation = generation,
                    currentStream = playing,
                )
            }
            return
        }

        val expectedMediaId = mediaItem.mediaId
        resetPlayhead(resumeMs ?: 0L, expectedMediaId)
        resolvingMediaIds[expectedMediaId] = generation
        resolvingMediaIds[track.mediaIdKey()] = generation
        track.videoId?.let { resolvingMediaIds[it] = generation }
        // Screen-off continuity: do NOT player.pause() here. Pausing drops
        // ExoPlayer's WAKE_MODE_NETWORK wake/wifi lock and lets refresh()
        // flip state to not-playing, which releases the service WifiLock —
        // then a locked-screen resolve stalls until unlock. The placeholder
        // at [index] has no audible output yet, and when jumping from a
        // different playing index keeping playback running avoids a silent
        // gap; the seek below cuts over once the lossless-first stream is
        // ready.
        _state.update {
            it.copy(
                current = track,
                currentIndex = index,
                positionMs = resumeMs ?: 0L,
                isMixRecovering = resumeMs != null,
                bufferedPositionMs = 0L,
                durationMs = track.durationMs ?: findKnownDuration(track) ?: 0L,
                isPlaying = true,
                isBuffering = true,
                error = null,
                // New track owns its badge: clear quality so the pill never
                // shows the previous song's format, and never lets a stale
                // explicit badge shield a generic publish via the
                // same-track guard in publishResolvedQuality.
                audioCodec = null,
                bitrateKbps = null,
                isLossless = false,
                bitDepth = null,
                samplingRateKHz = null,
            )
        }
        decodedSampleRateHz = 0
        playRequest = applicationScope.launch(Dispatchers.IO) {
            try {
                val resolved = resolveTrackAudioStreamWithRetry(
                    track = track,
                    videoId = track.videoId,
                    allowLossless = expectedMediaId !in losslessBypassMediaIds,
                )
                currentCoroutineContext().ensureActive()
                withContext(Dispatchers.Main.immediate) {
                    if (generation != playRequestGeneration.get() ||
                        index !in 0 until player.mediaItemCount ||
                        player.getMediaItemAt(index).mediaId != expectedMediaId
                    ) {
                        return@withContext
                    }
                    registerPreparedStream(resolved)
                    // Staged so the transition reset fired by takeOverPlayback's
                    // seek hands the resolved depth straight back instead of
                    // blanking the pill.
                    stagePendingQuality(expectedMediaId, resolved)
                    stagePendingQuality(track.mediaIdKey(), resolved)
                    track.videoId?.let { stagePendingQuality(it, resolved) }
                    publishResolvedQuality(resolved, expectedMediaId = expectedMediaId)
                    applyDacRoutingFor(dacRateFor(resolved))
                    logStreamEvent("queue-prepare", resolved, retry = 0)
                    cacheCurrentTrackStream(resolved)
                    val learnedVideoId = resolved.youtubeCandidate?.videoId?.takeIf { it.isNotBlank() }
                    val resolvedDurationMs = resolved.durationMs?.takeIf { it > 0L }
                        ?: resolved.youtubeCandidate?.durationMs?.takeIf { it > 0L }
                        ?: track.durationMs
                    val updatedTrack = track.copy(
                        videoId = track.videoId?.takeIf { it.isNotBlank() } ?: learnedVideoId,
                        internalTrackId = track.internalTrackId?.takeIf { it.isNotBlank() } ?: learnedVideoId ?: track.videoId,
                        durationMs = resolvedDurationMs,
                    )
                    if (updatedTrack != track) {
                        _state.update { state ->
                            val mutableQueue = state.queue.toMutableList()
                            if (index in mutableQueue.indices) {
                                mutableQueue[index] = updatedTrack
                            }
                            state.copy(
                                current = if (state.currentIndex == index) updatedTrack else state.current,
                                queue = mutableQueue,
                            )
                        }
                    }
                    replaceMediaItemPreservingShuffle(index, updatedTrack.toMediaItem(resolved))
                    takeOverPlayback(index, expectedMediaId, resumeMs)
                    enrichUpcomingQueue(index)
                    if (!resolved.isLossless && resolved.audioCodec != "DOLBY ATMOS") {
                        scheduleQualityUpgrade(
                            track = updatedTrack,
                            expectedMediaId = expectedMediaId,
                            generation = generation,
                            currentStream = resolved,
                        )
                    }
                    scheduleStartupFollowUp {
                        preloadNextQueueItem(index)
                        scheduleDeferredRecommendations()
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                logResolutionFailure(track, "queue-resolve", 0, error)
                if (expectedMediaId !in losslessBypassMediaIds) {
                    losslessBypassMediaIds += expectedMediaId
                    val ytFallback = try {
                        resolveYoutubeTrackAudioStream(track, track.videoId)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Throwable) {
                        null
                    }
                    if (ytFallback != null && generation == playRequestGeneration.get()) {
                        withContext(Dispatchers.Main.immediate) {
                            if (generation != playRequestGeneration.get() ||
                                index !in 0 until player.mediaItemCount ||
                                player.getMediaItemAt(index).mediaId != expectedMediaId
                            ) {
                                return@withContext
                            }
                            registerPreparedStream(ytFallback)
                            stagePendingQuality(expectedMediaId, ytFallback)
                            stagePendingQuality(track.mediaIdKey(), ytFallback)
                            track.videoId?.let { stagePendingQuality(it, ytFallback) }
                            publishResolvedQuality(ytFallback, expectedMediaId = expectedMediaId)
                            applyDacRoutingFor(dacRateFor(ytFallback))
                            logStreamEvent("queue-prepare-yt-fallback", ytFallback, retry = 0)
                            cacheCurrentTrackStream(ytFallback)
                            replaceMediaItemPreservingShuffle(index, track.toMediaItem(ytFallback))
                            takeOverPlayback(index, expectedMediaId, resumeMs)
                            enrichUpcomingQueue(index)
                            scheduleDeferredRecommendations()
                            preloadNextQueueItem(index)
                            scheduleQualityUpgrade(
                                track = track,
                                expectedMediaId = expectedMediaId,
                                generation = generation,
                                currentStream = ytFallback,
                            )
                        }
                        return@launch
                    }
                }
                withContext(Dispatchers.Main.immediate) {
                    if (generation == playRequestGeneration.get()) {
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = false,
                                error = error.message ?: "Unable to resolve audio",
                            )
                        }
                        scheduleUnavailableMediaSkip(index, expectedMediaId, generation, error, allowAutoSkip = resumeMs == null)
                    }
                }
            } finally {
                resolvingMediaIds.remove(expectedMediaId, generation)
                resolvingMediaIds.remove(track.mediaIdKey(), generation)
                track.videoId?.let { resolvingMediaIds.remove(it, generation) }
            }
        }
    }

    private fun cancelActiveUpgrade() {
        activeUpgradeJob?.cancel()
        activeUpgradeJob = null
        activeUpgradeMediaId = null
        activeUpgradeDeferred?.cancel()
        activeUpgradeDeferred = null
    }

    private fun cancelPendingPlaybackResolution() {
        playRequestGeneration.incrementAndGet()
        playRequest?.cancel()
        playRequest = null
        cancelStaleResolverWork("playback-cancelled")
        cancelActiveUpgrade()
        preloadJob?.cancel()
        preloadJob = null
        currentTrackCacheJob?.cancel()
        currentTrackCacheJob = null
        unavailableSkipJob?.cancel()
        unavailableSkipJob = null
    }

    /**
     * Drops every in-flight YouTube resolve except the one the caller is
     * about to start. Shared [resolutionRequests] live on [applicationScope],
     * so cancelling [playRequest] alone used to let them finish and publish.
     */
    private fun cancelStaleResolverWork(reason: String) {
        streamResolver.cancelAll(reason)
        resolutionRequests.values.forEach { it.second.cancel() }
        resolutionRequests.clear()
        queueEnrichmentJob?.cancel()
        queueEnrichmentJob = null
        startupFollowUp = null
    }

    private fun scheduleStartupFollowUp(block: () -> Unit) {
        if (playerDelegate.isInitialized() && player.playbackState == Player.STATE_READY && player.isPlaying) {
            block()
        } else {
            startupFollowUp = block
        }
    }

    private fun runStartupFollowUp() {
        val block = startupFollowUp ?: return
        startupFollowUp = null
        block()
    }

    fun toggleShuffle() = setShuffleEnabled(!state.value.shuffleEnabled)

    fun setShuffleEnabled(enabled: Boolean) = onMain {
        if (isCasting) {
            _state.update { it.copy(shuffleEnabled = enabled) }
            persistPlaybackSession()
            return@onMain
        }
        // Converge BOTH flags: refresh() mirrors the engine flag into state
        // on every player event, so returning early on engine-only equality
        // leaves a stale state flag behind — the toggle then visibly flips
        // back ("unsuffles itself") on the next event.
        if (player.shuffleModeEnabled == enabled && _state.value.shuffleEnabled == enabled) return@onMain
        cancelCrossfade()
        if (enabled && player.mediaItemCount > 1) {
            val current = player.currentMediaItemIndex.takeIf { it in 0 until player.mediaItemCount } ?: 0
            val rest = (0 until player.mediaItemCount).filter { it != current }.shuffled()
            val order = (listOf(current) + rest).toIntArray()
            player.setShuffleOrder(DefaultShuffleOrder(order, Random.nextLong()))
        }
        player.shuffleModeEnabled = enabled
        preloadNextQueueItem(player.currentMediaItemIndex)
        _state.update { it.copy(shuffleEnabled = enabled) }
        persistPlaybackSession()
    }

    fun cycleRepeatMode() = setRepeatMode(
        when (state.value.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        },
    )

    fun setRepeatMode(mode: Int) = onMain {
        val supportedMode = when (mode) {
            Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL -> mode
            else -> Player.REPEAT_MODE_OFF
        }
        if (isCasting) {
            _state.update { it.copy(repeatMode = supportedMode) }
            persistPlaybackSession()
            return@onMain
        }
        if (playerDelegate.isInitialized()) {
            player.repeatMode = supportedMode
        }
        _state.update { it.copy(repeatMode = supportedMode) }
        persistPlaybackSession()
    }
    fun cycleSpeed() = onMain {
        if (isCasting) {
            val next = when {
                _state.value.speed < 1f -> 1f
                _state.value.speed < 1.25f -> 1.25f
                _state.value.speed < 1.5f -> 1.5f
                _state.value.speed < 2f -> 2f
                else -> 0.75f
            }
            castHubOrNull()?.setChromecastSpeed(next)
            return@onMain
        }
        cancelCrossfade()
        val next = when {
            player.playbackParameters.speed < 1f -> 1f
            player.playbackParameters.speed < 1.25f -> 1.25f
            player.playbackParameters.speed < 1.5f -> 1.5f
            player.playbackParameters.speed < 2f -> 2f
            else -> 0.75f
        }
        setPlaybackParameters(next, player.playbackParameters.pitch)
    }

    fun setPlaybackParameters(speed: Float, pitch: Float) = onMain {
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0.25f, 3.0f) else 1.0f
        val safePitch = if (pitch.isFinite()) pitch.coerceIn(0.25f, 3.0f) else 1.0f
        val effectiveSpeed = if (bitPerfectEnabled) 1.0f else safeSpeed
        val effectivePitch = if (bitPerfectEnabled) 1.0f else safePitch
        if (effectiveSpeed != _state.value.speed || effectivePitch != _state.value.pitch) {
            cancelCrossfade()
        }
        if (playerDelegate.isInitialized()) {
            player.playbackParameters = PlaybackParameters(effectiveSpeed, effectivePitch)
        }
        _state.update { it.copy(speed = effectiveSpeed, pitch = effectivePitch) }
        if (isCasting) {
            castHubOrNull()?.setChromecastSpeed(effectiveSpeed)
        }
        updateSignalPath()
        persistPlaybackSession()
    }

    fun setSpeed(speed: Float) = onMain {
        setPlaybackParameters(speed, _state.value.pitch)
    }

    fun setPitch(pitch: Float) = onMain {
        setPlaybackParameters(_state.value.speed, pitch)
    }

    fun resetPlaybackParameters() = onMain {
        setPlaybackParameters(1.0f, 1.0f)
    }

    fun setAutomixEnabled(enabled: Boolean) = onMain {
        automixEnabled = enabled
        runCatching { nativeAutoMixEngine.get().setEnabled(enabled) }
        audioSinks.forEach { sink -> sink.setAutoMixEnabled(enabled) }
        if (!enabled && (!crossfadeEnabled || outgoingPlayer != null || activeMixPairKey != null)) {
            cancelCrossfade()
        }
        _state.update { it.copy(isAutoMixEnabled = enabled) }
        applicationScope.launch {
            settingsPreferences.setAutomixEnabled(enabled)
        }
    }

    fun setAutomixBars(bars: Int) = onMain {
        val safeBars = if (bars >= 16) 16 else 8
        automixBars = safeBars
        runCatching { nativeAutoMixEngine.get().setBarMode(safeBars) }
        _state.update { it.copy(autoMixBars = safeBars) }
        applicationScope.launch {
            settingsPreferences.setAutomixBars(safeBars)
        }
    }

    fun setAutomixAdaptiveMode(enabled: Boolean) {
        applicationScope.launch { settingsPreferences.setAutomixAdaptiveMode(enabled) }
    }

    fun applyAutoMixPreset(preset: com.neonsong.app.data.local.AutoMixPreset) = onMain {
        if (outgoingPlayer != null || manualMixTarget != null || bitPerfectEnabled || !automixEnabled) return@onMain
        applicationScope.launch { settingsPreferences.applyAutoMixPreset(preset) }
    }

    fun cancelPendingMix() = onMain {
        // Drop only the immediate request. The prepared deck can still serve the scheduled outro.
        if (outgoingPlayer == null) clearManualMixRequest()
    }

    fun setAutomixRecovery(enabled: Boolean) {
        applicationScope.launch { settingsPreferences.setAutomixRecovery(enabled) }
    }

    fun setAutomixCurveType(curve: Int) {
        applicationScope.launch { settingsPreferences.setAutomixCurveType(curve) }
    }

    fun setAutoMixDurationSeconds(seconds: Int?) {
        applicationScope.launch(Dispatchers.Main.immediate) { settingsPreferences.setAutoMixDurationSeconds(seconds) }
    }

    fun setAutoDJEnabled(enabled: Boolean) = onMain {
        runCatching { autoDJController.get().setEnabledDirect(enabled) }
        _state.update { it.copy(isAutoDJActive = enabled) }
        applicationScope.launch {
            settingsPreferences.setAutoDJEnabled(enabled)
        }
    }

    fun triggerManualMix() = onMain {
        if (isCasting || bitPerfectEnabled || !player.isPlaying || player.repeatMode == Player.REPEAT_MODE_ONE) return@onMain
        if (!automixEnabled) {
            setAutomixEnabled(true)
        }
        if (outgoingPlayer != null) return@onMain
        val nextIndex = player.nextMediaItemIndex
        if (nextIndex !in 0 until player.mediaItemCount || nextIndex == player.currentMediaItemIndex) return@onMain
        manualMixTarget = player.getMediaItemAt(nextIndex).mediaId
        nextPlanCheckMs = 0L
        manualMixDeadlineMs = SystemClock.elapsedRealtime() + 15_000L
        _state.update { it.copy(manualMixPending = true) }
        updateCrossfade(player.currentPosition)
    }

    fun cycleSleepTimer() = onMain {
        setSleepTimerMinutes(SLEEP_TIMER_MINUTES[(sleepTimerStep + 1) % SLEEP_TIMER_MINUTES.size])
    }

    fun setSleepTimerMinutes(minutes: Int) = onMain {
        if (minutes < 0) return@onMain
        sleepTimerStep = SLEEP_TIMER_MINUTES.indexOf(minutes).coerceAtLeast(0)
        sleepTimerDeadlineMs = minutes.takeIf { it > 0 }
            ?.let { SystemClock.elapsedRealtime() + it * 60_000L }
        _state.update {
            it.copy(sleepTimerRemainingMs = sleepTimerDeadlineMs?.minus(SystemClock.elapsedRealtime()))
        }
    }
    fun clearUpcoming() = onMain {
        if (isCasting) {
            _state.update { it.copy(queue = it.queue.take(it.currentIndex + 1), isEndlessQueue = false) }
            persistPlaybackSession()
            return@onMain
        }
        cancelCrossfade()
        disableDiscoverQueue()
        disableRadioQueue()
        val current = player.currentMediaItemIndex
        if (current >= 0 && current + 1 < player.mediaItemCount) {
            player.removeMediaItems(current + 1, player.mediaItemCount)
        }
    }
    /**
     * Stops playback and tears down the service.
     *
     * @param clearSession When true (the default — matches every existing
     *   caller's prior behavior), the persisted queue/track in
     *   SharedPreferences is wiped along with the in-memory state, so the
     *   next launch starts with no player. Pass false when the stop is
     *   incidental (e.g. the task was swiped from Recents while nothing was
     *   playing) and the last session should still be restorable the next
     *   time the app opens.
     */
    fun stopAndClear(clearSession: Boolean = true) = onMain {
        if (isCasting) castHubOrNull()?.disconnectChromecast()
        cancelCrossfade()
        resolutionRequests.values.forEach { it.second.cancel() }
        resolutionRequests.clear()
        cancelPendingPlaybackResolution()
        queueEnrichmentJob?.cancel()
        disableDiscoverQueue()
        disableRadioQueue()
        unavailableSkipJob?.cancel()
        sleepTimerDeadlineMs = null
        sleepTimerStep = 0
        player.stop()
        player.clearMediaItems()
        // Shuffle is engine state that survives stop()/clearMediaItems(): without
        // this reset the next fresh queue silently inherits shuffle while the
        // fresh state says off — until the first refresh() flips it back on.
        player.shuffleModeEnabled = false
        preparedStreams.clear()
        _state.value = MusicPlayerState()
        if (clearSession) clearPersistedPlaybackSession()
        applicationScope.launch(Dispatchers.IO) { WidgetUpdater.clear(appContext) }
        appContext.stopService(Intent(appContext, MusicPlaybackService::class.java))
    }
    fun removeQueueItem(index: Int) = onMain {
        if (isCasting) {
            val snapshot = _state.value
            if (index !in snapshot.queue.indices) return@onMain
            val queue = snapshot.queue.toMutableList().apply { removeAt(index) }
            if (queue.isEmpty()) {
                stopAndClear()
                return@onMain
            }
            val currentIndex = (snapshot.currentIndex - if (index < snapshot.currentIndex) 1 else 0)
                .coerceIn(queue.indices)
            _state.value = snapshot.copy(queue = queue, currentIndex = currentIndex, current = queue[currentIndex])
            if (index == snapshot.currentIndex) seekToQueueItem(currentIndex)
            persistPlaybackSession()
            return@onMain
        }
        cancelCrossfade()
        if (index in 0 until player.mediaItemCount) {
            player.removeMediaItem(index)
            refresh(player)
            persistPlaybackSession()
        }
    }
    fun moveQueueItem(fromIndex: Int, toIndex: Int) = onMain {
        if (fromIndex == toIndex) return@onMain
        if (isCasting) {
            val snapshot = _state.value
            if (fromIndex !in snapshot.queue.indices || toIndex !in snapshot.queue.indices) return@onMain
            val queue = snapshot.queue.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
            val currentIndex = when (snapshot.currentIndex) {
                fromIndex -> toIndex
                in minOf(fromIndex, toIndex)..maxOf(fromIndex, toIndex) ->
                    if (fromIndex < toIndex) snapshot.currentIndex - 1 else snapshot.currentIndex + 1
                else -> snapshot.currentIndex
            }.coerceIn(queue.indices)
            _state.value = snapshot.copy(queue = queue, currentIndex = currentIndex, current = queue[currentIndex])
            persistPlaybackSession()
            return@onMain
        }
        cancelCrossfade()
        if (fromIndex in 0 until player.mediaItemCount && toIndex in 0 until player.mediaItemCount) {
            player.moveMediaItem(fromIndex, toIndex)
            refresh(player)
            persistPlaybackSession()
        }
    }
    fun clearError() = _state.update { it.copy(error = null) }
    fun retry() = onMain {
        val snapshot = _state.value
        val currentTrack = snapshot.current ?: return@onMain
        val queue = snapshot.queue.ifEmpty { listOf(currentTrack) }
        unavailableMediaIds.clear()
        errorRetryCount = 0
        resolutionRequests.clear()
        startResolvedQueuePlayback(
            tracks = queue,
            selectedIndex = snapshot.currentIndex.coerceIn(queue.indices),
            startPositionMs = snapshot.positionMs,
            sourceLabel = snapshot.sourceLabel,
            endlessDiscover = snapshot.isEndlessQueue,
            startShuffled = snapshot.shuffleEnabled,
        )
    }

    /**
     * Attaches a YouTube thumbnail when the video id is already known.
     * Does not search, and does not resolve streams. Scrolling a playlist
     * must not start resolver work.
     */
    private fun enrichUpcomingQueue(currentIndex: Int) {
        queueEnrichmentJob?.cancel()
        queueEnrichmentJob = null
        if (currentIndex !in 0 until player.mediaItemCount) return
        val nextIndex = if (player.shuffleModeEnabled) player.nextMediaItemIndex else currentIndex + 1
        if (nextIndex == C.INDEX_UNSET || nextIndex !in 0 until player.mediaItemCount) return
        if (nextIndex == player.currentMediaItemIndex) return
        val item = player.getMediaItemAt(nextIndex)
        val track = item.toPlayableTrack()
        val videoId = track.videoId?.takeIf { it.isNotBlank() } ?: return
        if (!track.artworkUrl.isNullOrBlank()) return
        replaceMediaItemPreservingShuffle(nextIndex, track.withYoutubeArtwork().toMediaItem(
            item.localConfiguration?.customCacheKey?.let(preparedStreams::get)?.takeUnless { it.isExpired() },
        ))
        warmArtwork(track.copy(videoId = videoId))
    }

    private var thumbnailJob: Job? = null

    private fun warmArtwork(track: PlayableTrack) {
        val url = track.withYoutubeArtwork().artworkUrl?.takeIf(String::isNotBlank) ?: return
        val videoId = track.videoId
        thumbnailJob?.cancel()
        MetadataLog.delayed("thumbnail", videoId)
        thumbnailJob = applicationScope.launch {
            delay(MetadataLog.SETTLE_MS)
            MetadataLog.started("thumbnail", videoId)
            appContext.imageLoader.enqueue(ImageRequest.Builder(appContext).data(url).size(512).build())
        }
    }

    /**
     * Radio and discover growth hit the network. They wait until the current
     * song has been playing, so they do not share the startup connection
     * with the stream extract or the next-track prefetch.
     */
    private fun scheduleDeferredRecommendations() {
        val generation = playRequestGeneration.get()
        val videoId = _state.value.current?.videoId
        recommendationJob?.cancel()
        MetadataLog.delayed("recommendations", videoId)
        recommendationJob = applicationScope.launch {
            delay(MetadataLog.SETTLE_MS)
            if (generation != playRequestGeneration.get()) {
                MetadataLog.skipped("recommendations", videoId)
                return@launch
            }
            MetadataLog.started("recommendations", videoId)
            withContext(Dispatchers.Main.immediate) {
                if (generation != playRequestGeneration.get()) return@withContext
                val index = player.currentMediaItemIndex
                if (index !in 0 until player.mediaItemCount) return@withContext
                if (_state.value.isEndlessQueue) {
                    appendMissingDiscoverTracks(discoverRepository.getCachedFeed().map(GeneratedTrack::toPlayableTrack))
                }
                extendDiscoverQueueIfNeeded(index)
                extendRadioQueueIfNeeded(index)
            }
        }
    }

    /**
     * Pre-resolves only the next track. The track after that stays unresolved
     * until it becomes the next selection.
     */
    @MainThread
    private fun preloadNextQueueItem(currentIndex: Int) {
        val nextIndex = if (player.shuffleModeEnabled) player.nextMediaItemIndex else currentIndex + 1
        if (nextIndex == C.INDEX_UNSET || nextIndex !in 0 until player.mediaItemCount) return
        val nextItem = player.getMediaItemAt(nextIndex)
        if (nextItem.localConfiguration?.uri?.scheme != "neonsong") return
        preloadNextTrack(nextIndex, nextItem.toPlayableTrack())
    }

    private fun preloadNextTrack(nextIndex: Int, nextTrack: PlayableTrack?) {
        if (nextTrack == null || nextTrack.playbackUrl != null) return
        if (innerTube.isBackgroundPrefetchPaused()) return
        val identity = nextTrack.playbackIdentity() ?: return
        if (streamResolver.playback.requested == identity) return
        warmArtwork(nextTrack)
        preloadJob?.cancel()
        preloadJob = null
        val activeQuality = activeStreamingQuality(cachedMiscSettings)
        val preferLossless = cachedMiscSettings.preferLosslessStreaming &&
            activeQuality != LosslessMusicApi.QUALITY_YOUTUBE

        preloadJob = applicationScope.launch(Dispatchers.IO) {
            // 1. If Neon Audio Gateway is active, warm its 320k AAC stream first for instant skips.
            val gatewayStream = if (currentGatewayEnabled()) {
                runCatching { resolveGatewayTrackAudioStream(nextTrack) }.getOrNull()
            } else null
            if (gatewayStream != null) {
                installPrefetchedQueueStream(identity, nextIndex, nextTrack, gatewayStream)
            }
            // 2. Otherwise prefetch YouTube stream so next track is ready with 0ms lag
            val ytJob = if (gatewayStream == null) {
                streamResolver.prefetchNext(identity, nextTrack.durationMs) { entry ->
                    if (entry.youtubeVideoId == identity.youtubeVideoId) {
                        installPrefetchedQueueStream(identity, nextIndex, nextTrack, entry.toPlayerStream())
                    }
                }
            } else null
            // 3. Concurrently check for preferred/lossless stream; if available, installPrefetchedQueueStream
            // upgrades the item via isWorthSwapping
            if (preferLossless) {
                val preferred = resolvePreferredQueueStream(nextTrack)
                if (preferred != null) {
                    installPrefetchedQueueStream(identity, nextIndex, nextTrack, preferred)
                }
            }
            ytJob?.join()
        }
    }

    private suspend fun installPrefetchedQueueStream(
        identity: TrackIdentity,
        nextIndex: Int,
        requestedTrack: PlayableTrack,
        resolved: ResolvedStream,
    ): Boolean {
        if (resolved.isExpired()) return false
        val uri = Uri.parse(resolved.url)
        if (uri.scheme == "http" || uri.scheme == "https") {
            val dataSpec = DataSpec.Builder()
                .setUri(uri)
                .setPosition(0)
                .setLength(NEXT_TRACK_PREFETCH_BYTES)
                .setKey(resolved.cacheKey)
                .build()
                .withRequestHeaders(resolved.requestHeaders)
            val rejected = runCatching {
                val cacheWriter = CacheWriter(
                    cacheDataSourceFactory.createDataSource(),
                    dataSpec,
                    null,
                    null,
                )
                val cancellationHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) cacheWriter.cancel()
                }
                try {
                    cacheWriter.cache()
                } finally {
                    cancellationHandle?.dispose()
                }
            }.exceptionOrNull()
            if (rejected is CancellationException) throw rejected
            if (rejected != null) {
                logResolutionFailure(requestedTrack, "next-cache", 0, rejected)
                val status = rejected.httpStatusCodeOrNull()
                if (status == 403 || status == 410) {
                    if (!resolved.isLossless) {
                        streamResolver.cache.invalidate(identity)
                        innerTube.reportPlaybackFailure(identity.youtubeVideoId)
                    }
                    return false
                }
            }
        }

        return withContext(Dispatchers.Main.immediate) {
            if (!playerDelegate.isInitialized() || streamResolver.playback.requested == identity) {
                return@withContext true
            }
            if (nextIndex !in 0 until player.mediaItemCount || nextIndex == player.currentMediaItemIndex) {
                return@withContext true
            }
            val queuedItem = player.getMediaItemAt(nextIndex)
            val queuedTrack = queuedItem.toPlayableTrack()
            if (queuedTrack.videoId != identity.youtubeVideoId ||
                queuedTrack.mediaIdKey() != requestedTrack.mediaIdKey()
            ) return@withContext true

            val existing = queuedItem.localConfiguration?.customCacheKey?.let(preparedStreams::get)
                ?: preparedStreams.values.firstOrNull { it.url == queuedItem.localConfiguration?.uri?.toString() }
            if (existing != null && !existing.isExpired() && !isWorthSwapping(existing, resolved)) {
                return@withContext true
            }
            registerPreparedStream(resolved)
            stagePendingQuality(queuedTrack.mediaIdKey(), resolved)
            queuedTrack.videoId?.let { stagePendingQuality(it, resolved) }
            val updatedItem = queuedTrack.toMediaItem(resolved)
            replaceMediaItemPreservingShuffle(nextIndex, updatedItem)
            if (crossfadeStandbyArmed && standbyIndex == nextIndex && outgoingPlayer == null) {
                armCrossfadeStandby(nextIndex, updatedItem)
            }
            logStreamEvent("next-prepared", resolved, retry = 0)
            true
        }
    }

    /**
     * Progressively caches the current stream ahead of playback under one
     * stable [ResolvedStream.cacheKey].
     *
     * Startup stays streaming-immediate: playback is prepared/started first
     * and this job begins only after [CURRENT_TRACK_CACHE_START_DELAY_MS],
     * then fills bounded [CURRENT_TRACK_CACHE_CHUNK_BYTES] windows with
     * [CURRENT_TRACK_CACHE_CHUNK_DELAY_MS] yields so it never competes as a
     * full-track predownload. Playback reads go through the same
     * CacheDataSource key (see [createPlayer]'s ResolvingDataSource), so
     * backward seeks hit ranges ExoPlayer already buffered and forward seeks
     * increasingly hit progressively cached ranges locally. YouTube fallback
     * resolution/playback is untouched; this job only adds cache.
     */
    private fun cacheCurrentTrackStream(stream: ResolvedStream?) {
        currentTrackCacheJob?.cancel()
        if (stream == null) return
        val uri = Uri.parse(stream.url)
        if (uri.scheme !in setOf("http", "https")) return
        val cacheKey = stream.cacheKey
        val requestHeaders = stream.requestHeaders
        currentTrackCacheJob = applicationScope.launch(Dispatchers.IO) {
            // Let ExoPlayer open the stream and buffer the opening window
            // first; background caching must never delay audibility.
            delay(CURRENT_TRACK_CACHE_START_DELAY_MS)
            if (!_state.value.isPlaying) return@launch
            currentCoroutineContext().ensureActive()
            var offset = 0L
            while (isActive) {
                currentCoroutineContext().ensureActive()
                // An armed crossfade standby needs the pipe to reach STATE_READY.
                // Yield while it holds the upcoming queue rather than
                // cancelling, so no progress is lost and caching resumes after
                // the hand-off. Only files big enough to still be downloading
                // at the fade ever hit this, which is why Opus never showed the
                // starvation that made lossless fades fail.
                if (crossfadeStandbyPreparing) {
                    delay(CURRENT_TRACK_CACHE_STANDBY_YIELD_MS)
                    continue
                }
                // Skip windows ExoPlayer already cached while playing so we
                // extend ahead of playback instead of re-downloading it.
                var skippedWindows = 0
                while (isActive && skippedWindows < CURRENT_TRACK_CACHE_MAX_SKIP_WINDOWS &&
                    runCatching { mediaCache.isCached(cacheKey, offset, CURRENT_TRACK_CACHE_CHUNK_BYTES) }.getOrDefault(false)
                ) {
                    offset += CURRENT_TRACK_CACHE_CHUNK_BYTES
                    skippedWindows++
                    if (offset >= CURRENT_TRACK_CACHE_MAX_BYTES) return@launch
                }
                if (offset >= CURRENT_TRACK_CACHE_MAX_BYTES) return@launch
                currentCoroutineContext().ensureActive()
                val dataSpec = DataSpec.Builder()
                    .setUri(uri)
                    .setPosition(offset)
                    .setLength(CURRENT_TRACK_CACHE_CHUNK_BYTES)
                    .setKey(cacheKey)
                    .build()
                    .withRequestHeaders(requestHeaders)
                try {
                    cacheSingleChunk(dataSpec)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    // Upstream range failure (e.g. rotated signed URL) must
                    // never break playback; ExoPlayer keeps streaming and the
                    // next resolve restarts this job with the same stable key.
                    break
                }
                offset += CURRENT_TRACK_CACHE_CHUNK_BYTES
                if (offset >= CURRENT_TRACK_CACHE_MAX_BYTES) break
                delay(CURRENT_TRACK_CACHE_CHUNK_DELAY_MS)
            }
        }
    }

    /** Caches one bounded [dataSpec] window; cancellable via the parent job. */
    private suspend fun cacheSingleChunk(dataSpec: DataSpec) {
        val cacheWriter = CacheWriter(
            cacheDataSourceFactory.createDataSource(),
            dataSpec,
            null,
            null,
        )
        val cancellationHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) cacheWriter.cancel()
        }
        try {
            cacheWriter.cache()
        } finally {
            cancellationHandle?.dispose()
        }
    }

    /** Keeps a Discover-started queue supplied before its loaded tail is reached. */
    private fun extendDiscoverQueueIfNeeded(currentIndex: Int) {
        if (!discoverQueueActive || discoverQueueLoadJob?.isActive == true) return
        discoverQueueLoadJob = applicationScope.launch {
            try {
                val shouldLoad = withContext(Dispatchers.Main.immediate) {
                    discoverQueueActive &&
                        currentIndex >= 0 &&
                        player.mediaItemCount - currentIndex - 1 <= DISCOVER_QUEUE_REFILL_THRESHOLD
                }
                if (!shouldLoad) return@launch

                val batch = runSuspendCatching {
                    discoverRepository.nextBatch(DISCOVER_QUEUE_BATCH_SIZE)
                }.onFailure { error ->
                    android.util.Log.d("MusicPlayer", "Discover queue refill failed", error)
                }.getOrDefault(emptyList())
                appendMissingDiscoverTracks(batch.map(GeneratedTrack::toPlayableTrack))
            } finally {
                discoverQueueLoadJob = null
            }
        }
    }

    @MainThread
    private fun orderTracksHarmonicallyIfActive(
        tracks: List<PlayableTrack>,
        fallbackSeed: PlayableTrack? = null,
    ): List<PlayableTrack> {
        if (tracks.size <= 1 || !isAutoDJActive || !automixEnabled || !automixAdaptiveMode) {
            return tracks
        }
        val seedTrack = if (player.mediaItemCount > 0) {
            player.getMediaItemAt(player.mediaItemCount - 1).toPlayableTrack()
        } else {
            fallbackSeed
        } ?: return tracks
        return autoDJController.get().optimizeQueue(seedTrack, tracks)
    }

    private fun appendMissingDiscoverTracks(tracks: List<PlayableTrack>) {
        if (tracks.isEmpty()) return
        onMain {
            val known = (0 until player.mediaItemCount).map {
                player.getMediaItemAt(it).toPlayableTrack().queueKey()
            }.toSet()
            val fresh = tracks.filterNot { it.queueKey() in known }
            if (fresh.isNotEmpty()) {
                val ordered = orderTracksHarmonicallyIfActive(fresh)
                val previousCount = player.mediaItemCount
                player.addMediaItems(ordered.map(PlayableTrack::toMediaItem))
                refresh(player)
                val isPlayerStoppedAtEnd = player.playbackState == Player.STATE_ENDED &&
                    player.currentMediaItemIndex >= previousCount - 1
                if (isPlayerStoppedAtEnd) {
                    val nextToPlay = previousCount.coerceIn(0, player.mediaItemCount - 1)
                    resolveAndPlayQueueItem(nextToPlay)
                }
            }
        }
    }

    private fun disableDiscoverQueue() {
        discoverQueueActive = false
        discoverQueueLoadJob?.cancel()
        discoverQueueLoadJob = null
    }

    private fun disableRadioQueue() {
        radioQueueActive = false
        radioQueueLoadJob?.cancel()
        radioQueueLoadJob = null
        radioUsedSeeds.clear()
    }

    private fun isDisallowedRadioTitle(titleLower: String): Boolean {
        return DISALLOWED_RADIO_KEYWORDS.any { titleLower.contains(it) }
    }

    private fun cleanCoreTitle(title: String): String {
        var s = title.lowercase().trim()
        s = s.replace(CORE_TITLE_BRACKET_REGEX, "")
        s = s.replace(CORE_TITLE_GENERAL_BRACKET_REGEX, "")
        s = s.replace(CORE_TITLE_HYPHEN_REGEX, "")
        s = s.replace(NON_ALNUM_SPACE_REGEX, " ")
        return s.replace(MULTI_SPACE_REGEX, " ").trim()
    }

    private fun cleanCoreArtist(artist: String): String {
        var a = artist.lowercase().trim()
        val match = CORE_ARTIST_PRIMARY_REGEX.find(a)
        if (match != null) {
            a = match.groupValues[1]
        }
        a = a.replace(NON_ALNUM_SPACE_REGEX, " ")
        return a.replace(MULTI_SPACE_REGEX, " ").trim()
    }

    private fun isSameCoreSongOrVersion(
        candidateTitle: String,
        candidateArtist: String,
        knownCoreTitleArtists: Set<String>,
        knownCoreTitles: Set<String>,
        seedTitle: String,
        seedArtist: String,
    ): Boolean {
        val candTitleLower = candidateTitle.trim().lowercase()
        val candArtistLower = candidateArtist.trim().lowercase()
        val seedTitleLower = seedTitle.trim().lowercase()
        val seedArtistLower = seedArtist.trim().lowercase()

        if (candTitleLower == seedTitleLower && candArtistLower == seedArtistLower) return true

        val coreCandTitle = cleanCoreTitle(candidateTitle)
        val coreCandArtist = cleanCoreArtist(candidateArtist)
        val coreSeedTitle = cleanCoreTitle(seedTitle)
        val coreSeedArtist = cleanCoreArtist(seedArtist)

        if (coreCandTitle.isBlank()) return true

        if (coreCandTitle == coreSeedTitle) {
            if (coreCandArtist == coreSeedArtist ||
                candArtistLower.contains(seedArtistLower) ||
                seedArtistLower.contains(candArtistLower)
            ) {
                return true
            }
        }

        val candKey = "$coreCandTitle|$coreCandArtist"
        if (candKey in knownCoreTitleArtists) return true

        if (coreCandArtist.isNotBlank() && coreCandTitle in knownCoreTitles) {
            val hasArtistMatch = knownCoreTitleArtists.any { it.endsWith("|$coreCandArtist") }
            if (hasArtistMatch) return true
        }

        return false
    }

    /**
     * Curates dynamic, context-aware radio tracks similar to YouTube Music:
     * - Multi-seed related automix from /next ensures the candidate pool never starves.
     * - Seamlessly branches to similar artist radio searches and local listener taste.
     * - Strict anti-duplicate-version filter excludes covers, acoustic, live, remix,
     *   lo-fi, slowed, or remaster variants of already-played or queued songs.
     * - Smoothly paces artist distribution and blends listener affinity.
     */
    private suspend fun fetchContextAwareRadioTracks(
        primarySeed: PlayableTrack,
        fallbackSeeds: List<PlayableTrack> = emptyList(),
        knownVideoIds: Set<String>,
        knownKeys: Set<String>,
        knownCoreTitleArtists: Set<String>,
        knownCoreTitles: Set<String>,
        batchSize: Int = RADIO_QUEUE_BATCH_SIZE,
    ): List<PlayableTrack> {
        val seenVideoIds = knownVideoIds.toMutableSet()
        val seenKeys = knownKeys.toMutableSet()
        val currentCoreTitleArtists = knownCoreTitleArtists.toMutableSet()
        val currentCoreTitles = knownCoreTitles.toMutableSet()

        val candidateYtTracks = mutableListOf<YouTubeMusicTrack>()
        val seenCandidateIds = mutableSetOf<String>()

        fun addCandidates(tracks: List<YouTubeMusicTrack>) {
            for (track in tracks) {
                if (track.videoId.isNotBlank() && seenCandidateIds.add(track.videoId)) {
                    candidateYtTracks.add(track)
                }
            }
        }

        // 1. Primary seed automix / related
        val primarySeedVideoId = primarySeed.videoId?.takeIf(String::isNotBlank)
            ?: innerTube.findBestMatchOrNull(primarySeed.title, primarySeed.artist, prefetchStreams = false)?.videoId
            ?: runSuspendCatching {
                innerTube.searchSongs("${primarySeed.artist} ${primarySeed.title}", limit = 3, prefetchStreams = false).firstOrNull()?.videoId
            }.getOrNull()

        if (primarySeedVideoId != null) {
            radioUsedSeeds.add(primarySeedVideoId)
            val related = runSuspendCatching {
                innerTube.fetchRelatedSongs(primarySeedVideoId, limit = batchSize, prefetchStreams = false)
            }.getOrDefault(emptyList())
            addCandidates(related)
        }

        // 2. Branch out to fallback seeds from tail/recent queue to avoid same-cluster starvation
        if (candidateYtTracks.count { it.videoId !in seenVideoIds } < 20) {
            for (seed in fallbackSeeds.take(3)) {
                val seedVideoId = seed.videoId?.takeIf(String::isNotBlank)
                    ?: runSuspendCatching {
                        innerTube.findBestMatchOrNull(seed.title, seed.artist, prefetchStreams = false)?.videoId
                    }.getOrNull()
                if (seedVideoId != null && seedVideoId !in radioUsedSeeds) {
                    radioUsedSeeds.add(seedVideoId)
                    val related = runSuspendCatching {
                        innerTube.fetchRelatedSongs(seedVideoId, limit = 25, prefetchStreams = false)
                    }.getOrDefault(emptyList())
                    addCandidates(related)
                }
                if (candidateYtTracks.count { it.videoId !in seenVideoIds } >= 25) break
            }
        }

        // 3. Dynamic taste radio search on primary artist to keep continuous flow
        if (candidateYtTracks.count { it.videoId !in seenVideoIds } < 20 && primarySeed.artist.isNotBlank()) {
            val queries = listOf(
                "${primarySeed.artist} radio",
                "${primarySeed.artist} ${primarySeed.title} similar songs",
            )
            for (query in queries) {
                val searchTracks = runSuspendCatching {
                    innerTube.searchSongs(query, limit = 20, prefetchStreams = false)
                }.getOrDefault(emptyList())
                addCandidates(searchTracks)
                if (candidateYtTracks.count { it.videoId !in seenVideoIds } >= 25) break
            }
        }

        // 4. Fallback to listener taste profile from recent high-engagement artists
        if (candidateYtTracks.count { it.videoId !in seenVideoIds } < 15) {
            val statsRepo = runSuspendCatching { songPlayStatsRepository.get() }.getOrNull()
            val topTasteArtists = runSuspendCatching {
                statsRepo?.mostPlayedSince(30, 10)?.map { it.artist.trim() }?.filter { it.isNotBlank() }.orEmpty()
            }.getOrDefault(emptyList())

            for (artist in topTasteArtists.shuffled().take(2)) {
                val artistTracks = runSuspendCatching {
                    innerTube.searchSongs("$artist songs", limit = 15, prefetchStreams = false)
                }.getOrDefault(emptyList())
                addCandidates(artistTracks)
            }
        }

        if (candidateYtTracks.isEmpty()) return emptyList()

        val generatedCandidates = candidateYtTracks.map { yt ->
            com.neonsong.app.data.generate.GeneratedTrack(
                name = yt.title,
                artist = yt.artist,
                album = yt.album,
                artworkUrl = yt.artworkUrl,
                url = "https://music.youtube.com/watch?v=${yt.videoId}",
            )
        }
        val allowedKeys = runSuspendCatching {
            discoverRepository.filterRecommendationExclusions(generatedCandidates).mapTo(mutableSetOf()) { it.key }
        }.getOrDefault(generatedCandidates.mapTo(mutableSetOf()) { it.key })

        val statsRepo = runSuspendCatching { songPlayStatsRepository.get() }.getOrNull()
        val affinityArtists = runSuspendCatching {
            statsRepo?.mostPlayedSince(30, 40)?.map { it.artist.trim().lowercase() }?.toSet().orEmpty()
        }.getOrDefault(emptySet())

        val artistCounts = mutableMapOf<String, Int>()
        val filtered = mutableListOf<PlayableTrack>()

        for (yt in candidateYtTracks) {
            val title = yt.title.trim()
            val titleLower = title.lowercase()
            val artist = yt.artist.trim()
            val artistLower = artist.lowercase()
            val trackKey = "$titleLower|$artistLower"

            if (title.isBlank() || artist.isBlank()) continue
            if (yt.videoId == primarySeedVideoId) continue
            if (yt.videoId in seenVideoIds || trackKey in seenKeys) continue
            if (trackKey !in allowedKeys) continue
            if (isDisallowedRadioTitle(titleLower)) continue

            // Strict anti-duplicate-version check: rejects acoustic, live, remix, cover, lofi of any queued/heard track
            if (isSameCoreSongOrVersion(
                    candidateTitle = title,
                    candidateArtist = artist,
                    knownCoreTitleArtists = currentCoreTitleArtists,
                    knownCoreTitles = currentCoreTitles,
                    seedTitle = primarySeed.title,
                    seedArtist = primarySeed.artist,
                )
            ) {
                continue
            }

            val skips = statsRepo?.skipCountFor(title, artist) ?: 0
            if (skips >= 2) continue

            val currentArtistCount = artistCounts.getOrDefault(artistLower, 0)
            if (currentArtistCount >= 3) continue

            artistCounts[artistLower] = currentArtistCount + 1
            seenVideoIds.add(yt.videoId)
            seenKeys.add(trackKey)
            val coreTitle = cleanCoreTitle(title)
            val coreArtist = cleanCoreArtist(artist)
            currentCoreTitleArtists.add("$coreTitle|$coreArtist")
            currentCoreTitles.add(coreTitle)

            filtered.add(
                PlayableTrack(
                    title = title,
                    artist = artist,
                    album = yt.album,
                    artworkUrl = yt.artworkUrl,
                    videoId = yt.videoId,
                    durationMs = yt.durationSeconds?.takeIf { it > 0 }?.times(1_000L),
                ),
            )

            if (filtered.size >= batchSize) break
        }

        if (affinityArtists.isNotEmpty() && filtered.size > 4) {
            val (highAffinity, normal) = filtered.partition { it.artist.trim().lowercase() in affinityArtists }
            if (highAffinity.isNotEmpty()) {
                val interleaved = mutableListOf<PlayableTrack>()
                var hiIdx = 0
                var normIdx = 0
                while (hiIdx < highAffinity.size || normIdx < normal.size) {
                    repeat(3) {
                        if (normIdx < normal.size) interleaved.add(normal[normIdx++])
                    }
                    if (hiIdx < highAffinity.size) interleaved.add(highAffinity[hiIdx++])
                }
                return interleaved
            }
        }

        return filtered
    }

    private fun startRadioQueue(seed: PlayableTrack, resumePlaybackImmediately: Boolean = false) {
        radioQueueLoadJob?.cancel()
        radioUsedSeeds.clear()
        seed.videoId?.takeIf(String::isNotBlank)?.let { radioUsedSeeds.add(it) }

        radioQueueLoadJob = applicationScope.launch(Dispatchers.IO) {
            try {
                val existingTracks = withContext(Dispatchers.Main.immediate) {
                    if (!playerDelegate.isInitialized()) emptyList()
                    else (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toPlayableTrack() }
                }
                val existingVideoIds = existingTracks.mapNotNullTo(mutableSetOf()) { it.videoId }
                val existingKeys = existingTracks.mapTo(mutableSetOf()) { it.queueKey() }
                val knownCoreTitleArtists = existingTracks.withHistoryTracks().mapTo(mutableSetOf()) {
                    "${cleanCoreTitle(it.title)}|${cleanCoreArtist(it.artist)}"
                }
                val knownCoreTitles = existingTracks.withHistoryTracks().mapTo(mutableSetOf()) {
                    cleanCoreTitle(it.title)
                }

                val fallbackSeeds = existingTracks.takeLast(5).filter { !it.artist.equals(seed.artist, ignoreCase = true) }
                val toAdd = fetchContextAwareRadioTracks(
                    primarySeed = seed,
                    fallbackSeeds = fallbackSeeds,
                    knownVideoIds = existingVideoIds,
                    knownKeys = existingKeys,
                    knownCoreTitleArtists = knownCoreTitleArtists,
                    knownCoreTitles = knownCoreTitles,
                    batchSize = RADIO_QUEUE_BATCH_SIZE,
                )
                if (toAdd.isEmpty() || !radioQueueActive) return@launch

                withContext(Dispatchers.Main.immediate) {
                    if (!radioQueueActive || !playerDelegate.isInitialized()) return@withContext
                    if (playRequest?.isActive == true || player.mediaItemCount == 0) return@withContext
                    val current = player.currentMediaItem?.toPlayableTrack() ?: _state.value.current
                    val stillCurrentSeed = resumePlaybackImmediately ||
                        (seed.videoId != null && current?.videoId == seed.videoId) ||
                        (current?.title.equals(seed.title, ignoreCase = true) && current?.artist.equals(seed.artist, ignoreCase = true))
                    if (!stillCurrentSeed) return@withContext

                    val currentKeys = (0 until player.mediaItemCount).mapTo(mutableSetOf()) {
                        player.getMediaItemAt(it).toPlayableTrack().queueKey()
                    }
                    val validToAdd = toAdd.filter { it.queueKey() !in currentKeys }
                    if (validToAdd.isNotEmpty()) {
                        val ordered = orderTracksHarmonicallyIfActive(validToAdd, current)
                        val previousCount = player.mediaItemCount
                        player.addMediaItems(ordered.map(PlayableTrack::toMediaItem))
                        refresh(player)
                        _state.update { it.copy(isEndlessQueue = true) }
                        enrichUpcomingQueue(player.currentMediaItemIndex)

                        val isPlayerStoppedAtEnd = player.playbackState == Player.STATE_ENDED &&
                            previousCount > 0 &&
                            player.currentMediaItemIndex >= previousCount - 1
                        if ((isPlayerStoppedAtEnd || resumePlaybackImmediately) && playRequest?.isActive != true) {
                            val nextToPlay = previousCount.coerceIn(0, player.mediaItemCount - 1)
                            android.util.Log.i("MusicPlayer", "Queue expired/started: auto-resuming endless playback at index $nextToPlay")
                            resolveAndPlayQueueItem(nextToPlay)
                        } else {
                            val nextIndex = player.currentMediaItemIndex + 1
                            if (nextIndex in 0 until player.mediaItemCount) {
                                preloadNextTrack(nextIndex, player.getMediaItemAt(nextIndex).toPlayableTrack())
                            }
                        }
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (e: Exception) {
                android.util.Log.d("MusicPlayer", "Failed to start radio queue", e)
            }
        }
    }

    private fun extendRadioQueueIfNeeded(currentIndex: Int, forceIfAtEnd: Boolean = false) {
        if (!radioQueueActive || radioQueueLoadJob?.isActive == true) return
        val currentCount = player.mediaItemCount
        val remaining = currentCount - currentIndex - 1
        if (!forceIfAtEnd && (currentIndex < 0 || remaining > RADIO_QUEUE_REFILL_THRESHOLD)) return

        radioQueueLoadJob = applicationScope.launch(Dispatchers.IO) {
            try {
                val currentQueue = withContext(Dispatchers.Main.immediate) {
                    if (!playerDelegate.isInitialized()) emptyList()
                    else (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toPlayableTrack() }
                }
                if (currentQueue.isEmpty() || !radioQueueActive) return@launch

                val knownVideoIds = currentQueue.mapNotNullTo(mutableSetOf()) { it.videoId }
                val knownKeys = currentQueue.mapTo(mutableSetOf()) { it.queueKey() }
                val knownCoreTitleArtists = currentQueue.withHistoryTracks().mapTo(mutableSetOf()) {
                    "${cleanCoreTitle(it.title)}|${cleanCoreArtist(it.artist)}"
                }
                val knownCoreTitles = currentQueue.withHistoryTracks().mapTo(mutableSetOf()) {
                    cleanCoreTitle(it.title)
                }

                val nextSeed = currentQueue
                    .drop(currentIndex.coerceAtLeast(0))
                    .firstOrNull { it.videoId != null && it.videoId !in radioUsedSeeds }
                    ?: currentQueue.getOrNull(currentIndex)
                    ?: currentQueue.lastOrNull { it.videoId != null }
                    ?: return@launch

                val fallbackSeeds = currentQueue
                    .takeLast(10)
                    .filter { !it.artist.equals(nextSeed.artist, ignoreCase = true) }
                    .distinctBy { it.artist.lowercase() }

                val toAdd = fetchContextAwareRadioTracks(
                    primarySeed = nextSeed,
                    fallbackSeeds = fallbackSeeds,
                    knownVideoIds = knownVideoIds,
                    knownKeys = knownKeys,
                    knownCoreTitleArtists = knownCoreTitleArtists,
                    knownCoreTitles = knownCoreTitles,
                    batchSize = RADIO_QUEUE_BATCH_SIZE,
                )
                if (toAdd.isEmpty() || !radioQueueActive) return@launch

                withContext(Dispatchers.Main.immediate) {
                    if (!radioQueueActive || !playerDelegate.isInitialized()) return@withContext
                    val existingKeys = (0 until player.mediaItemCount).mapTo(mutableSetOf()) {
                        player.getMediaItemAt(it).toPlayableTrack().queueKey()
                    }
                    val validToAdd = toAdd.filter { it.queueKey() !in existingKeys }
                    if (validToAdd.isNotEmpty()) {
                        val ordered = orderTracksHarmonicallyIfActive(validToAdd)
                        val previousCount = player.mediaItemCount
                        player.addMediaItems(ordered.map(PlayableTrack::toMediaItem))
                        refresh(player)
                        _state.update { it.copy(isEndlessQueue = true) }
                        enrichUpcomingQueue(currentIndex)

                        val isPlayerStoppedAtEnd = player.playbackState == Player.STATE_ENDED &&
                            player.currentMediaItemIndex >= previousCount - 1
                        if (isPlayerStoppedAtEnd) {
                            val nextToPlay = previousCount.coerceIn(0, player.mediaItemCount - 1)
                            android.util.Log.i("MusicPlayer", "End of queue reached: auto-resuming infinite playback at index $nextToPlay")
                            resolveAndPlayQueueItem(nextToPlay)
                        } else {
                            val nextIndex = player.currentMediaItemIndex + 1
                            if (nextIndex in 0 until player.mediaItemCount) {
                                preloadNextTrack(nextIndex, player.getMediaItemAt(nextIndex).toPlayableTrack())
                            }
                        }
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (e: Exception) {
                android.util.Log.d("MusicPlayer", "Failed to extend radio queue", e)
            }
        }
    }


    /**
     * Natural-end auto-advance safety net. Called from
     * [Player.Listener.onPlaybackStateChanged] when ExoPlayer parks in
     * STATE_ENDED, and from the progress ticker when playback stalls at the
     * track tail without advancing.
     *
     * Lossless-first is never skipped: the advance always goes through
     * [resolveAndPlayQueueItem], which tries the lossless/provider-module
     * stream first (unless that exact mediaId already proved lossless-dead
     * and sits in [losslessBypassMediaIds]) and only then falls back to
     * YouTube. No YouTube-only shortcut lives on this path.
     */
    @MainThread
    private fun handleNaturalTrackEnd() {
        if (isCasting) return
        if (!playerDelegate.isInitialized()) return
        if (player.mediaItemCount == 0) return
        // An explicit user action or error-recovery path already owns the
        // next transition — never steal it. This keeps manual next(),
        // queue-taps and unavailable-skips authoritative.
        if (playRequest?.isActive == true) return
        if (unavailableSkipJob?.isActive == true) return
        val currentIndex = player.currentMediaItemIndex
        if (currentIndex == C.INDEX_UNSET || currentIndex !in 0 until player.mediaItemCount) return
        val currentMediaItem = player.currentMediaItem
        val currentUriScheme = currentMediaItem?.localConfiguration?.uri?.scheme
        val mediaId = currentMediaItem?.mediaId
        // If this track is actively resolving or is a neonsong placeholder, it has NOT played yet;
        // resolve and start it immediately if the engine stopped on it.
        if (currentUriScheme == "neonsong") {
            if (player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE) {
                resolveAndPlayQueueItem(currentIndex)
            }
            return
        }
        if (mediaId != null && resolvingMediaIds.containsKey(mediaId)) return

        // REPEAT_ONE loops the same track: always replay the current item, never advance
        if (player.repeatMode == Player.REPEAT_MODE_ONE || _state.value.repeatMode == Player.REPEAT_MODE_ONE) {
            runCatching {
                player.seekTo(currentIndex, 0L)
                player.prepare()
                player.play()
            }
            resetPlayhead(0L, mediaId)
            _state.update { it.copy(positionMs = 0L, isPlaying = true) }
            return
        }

        effectiveDuration(player.duration, player, _state.value.durationMs)
        val trueDurMs = player.duration
        val pos = runCatching { player.currentPosition }.getOrDefault(0L)

        // If the current track is near the start (just transitioned / resolving),
        // do not auto-advance past it unless the engine explicitly ended playback.
        if (pos < 2_000L && player.playbackState != Player.STATE_ENDED && (trueDurMs > 5_000L || currentUriScheme == "neonsong")) return

        val stuckAtEnd = player.playbackState == Player.STATE_ENDED ||
            (
                trueDurMs > 0L &&
                    pos >= trueDurMs - END_OF_TRACK_STALL_THRESHOLD_MS &&
                    player.playWhenReady &&
                    !player.isPlaying &&
                    player.playbackState == Player.STATE_READY &&
                    _state.value.error == null
            )
        if (!stuckAtEnd) return
        if (mediaId == null) return
        val key = "$mediaId|$currentIndex|${player.mediaItemCount}|${player.shuffleModeEnabled}|${player.repeatMode}"
        val now = SystemClock.elapsedRealtime()
        if (key == lastAutoAdvanceKey && now - lastAutoAdvanceAtMs < AUTO_ADVANCE_DEBOUNCE_MS) return
        lastAutoAdvanceKey = key
        lastAutoAdvanceAtMs = now

        val timeline = player.currentTimeline
        if (timeline.isEmpty) return
        var nextIndex = timeline.getNextWindowIndex(currentIndex, player.repeatMode, player.shuffleModeEnabled)
        if (nextIndex == C.INDEX_UNSET) {
            // Queue end: endless queues refill asynchronously — kick them
            // and seamlessly resume once items land without pausing/stopping.
            if (discoverQueueActive) {
                extendDiscoverQueueIfNeeded(currentIndex)
                return
            }
            if (radioQueueActive) {
                extendRadioQueueIfNeeded(currentIndex, forceIfAtEnd = true)
                return
            }
            if (player.repeatMode == Player.REPEAT_MODE_ALL && player.mediaItemCount > 0) {
                nextIndex = if (player.shuffleModeEnabled) {
                    timeline.getFirstWindowIndex(true).takeIf { it != C.INDEX_UNSET } ?: 0
                } else {
                    0
                }
            } else {
                val currentTrack = player.currentMediaItem?.toPlayableTrack()
                if (currentTrack != null && player.repeatMode != Player.REPEAT_MODE_ONE) {
                    radioQueueActive = true
                    _state.update { it.copy(isEndlessQueue = true) }
                    startRadioQueue(currentTrack, resumePlaybackImmediately = true)
                    return
                }
                _state.update { it.copy(isPlaying = false, isBuffering = false) }
                persistPlaybackSession()
                return
            }
        }
        if (nextIndex == currentIndex || nextIndex !in 0 until player.mediaItemCount) return
        // Never land on a track already proven unavailable in this session.
        var guard = 0
        while (guard++ < player.mediaItemCount) {
            if (nextIndex == C.INDEX_UNSET || nextIndex == currentIndex) {
                nextIndex = C.INDEX_UNSET
                break
            }
            val candidateId = if (nextIndex in 0 until player.mediaItemCount) {
                player.getMediaItemAt(nextIndex).mediaId
            } else null
            if (candidateId != null && candidateId !in unavailableMediaIds) break
            nextIndex = timeline.getNextWindowIndex(nextIndex, player.repeatMode, player.shuffleModeEnabled)
        }
        if (nextIndex == C.INDEX_UNSET || nextIndex !in 0 until player.mediaItemCount) {
            _state.update { it.copy(isPlaying = false, isBuffering = false) }
            persistPlaybackSession()
            return
        }
        resolveAndPlayQueueItem(nextIndex)
    }

    /**
     * Rendering watchdog: the progress bar is a wall clock and [refresh]
     * preserves the playing flag while a track resolves, so the UI can show
     * a normally-moving "playing" track while nothing audible comes out.
     * Two shapes, both fixed by the same recovery a manual seek performs
     * (renderer reset + fresh source):
     *
     * 1. Parked: ExoPlayer is not rendering at all — wedged placeholder
     *    load, dead-but-not-erroring source after a window swap, or a stuck
     *    IDLE/READY window, all with playWhenReady=true. Fires after
     *    [RENDER_STALL_TIMEOUT_MS] with zero movement in position AND
     *    buffer. A growing buffer means a slow network, which must never
     *    be interrupted.
     * 2. Inaudible: ExoPlayer reports rendering with an advancing position
     *    yet no music stream is active system-wide
     *    ([AudioManager.isMusicActive]) — output gated downstream of the
     *    player (stale device route, dead exclusive session, wedged sink).
     *    Fires after [INAUDIBLE_TIMEOUT_MS] of advancing-but-silent output.
     *    USB-exclusive playback bypasses AudioTrack by design, so it is
     *    excluded here (the parked branch still guards it).
     *
     * A frozen incoming buffer is monitored even during an overlap. Never fires during a resolve/skip, on
     * ENDED (owned by [handleNaturalTrackEnd]), while casting, paused, or
     * with an error showing — healthy playback is never touched.
     */
    @MainThread
    private fun updateRenderStallWatchdog(nowMs: Long) {
        val snapshot = _state.value
        val stalledWindow = player.currentMediaItemIndex
        val mediaId = player.currentMediaItem?.mediaId
        val recoveringBuffer = recoveryEnabled && !player.isPlaying &&
            (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE)
        val windowOk = !isCasting &&
            playerDelegate.isInitialized() &&
            player.mediaItemCount > 0 &&
            (snapshot.isPlaying || recoveringBuffer) &&
            snapshot.error == null &&
            player.playWhenReady &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            playRequest?.isActive != true &&
            unavailableSkipJob?.isActive != true &&
            (outgoingPlayer == null || recoveringBuffer) &&
            stalledWindow != C.INDEX_UNSET &&
            stalledWindow in 0 until player.mediaItemCount &&
            mediaId != null &&
            isCurrentMediaMatch(player, snapshot.current) &&
            player.playbackState != Player.STATE_ENDED
        // Null mediaId can't smart-cast through the flag above; re-check
        // here so the recovery call below type-checks.
        if (!windowOk || mediaId == null) {
            renderStallSinceMs = 0L
            inaudibleSinceMs = 0L
            return
        }
        val posNow = runCatching { player.currentPosition }.getOrDefault(0L)
        val bufNow = runCatching { player.bufferedPosition }.getOrDefault(0L)
        val progressed = posNow != lastRenderPositionMs || bufNow != lastRenderBufferedMs
        lastRenderPositionMs = posNow
        lastRenderBufferedMs = bufNow
        if (!player.isPlaying || (recoveryEnabled && !progressed)) {
            // Parked branch: only a fully frozen loader counts as stalled.
            inaudibleSinceMs = 0L
            if (progressed) {
                renderStallSinceMs = 0L
                return
            }
            if (renderStallSinceMs == 0L) {
                renderStallSinceMs = nowMs
                return
            }
            val timeout = if (recoveringBuffer) 4_000L else RENDER_STALL_TIMEOUT_MS
            if (nowMs - renderStallSinceMs < timeout) return
            renderStallSinceMs = 0L
            recoverSilentAdvance(stalledWindow, mediaId)
            return
        }
        // Rendering branch: position must be advancing (else the parked
        // branch above owns it) with no active music stream behind it.
        renderStallSinceMs = 0L
        val usbBypass = exclusiveUsbOutput.isActive()
        val musicActive = usbBypass || runCatching { audioManager?.isMusicActive == true }.getOrDefault(true)
        if (posNow == lastAdvancingPositionMs || musicActive) {
            lastAdvancingPositionMs = posNow
            if (musicActive) inaudibleSinceMs = 0L
            return
        }
        lastAdvancingPositionMs = posNow
        if (inaudibleSinceMs == 0L) {
            inaudibleSinceMs = nowMs
            return
        }
        if (nowMs - inaudibleSinceMs < INAUDIBLE_TIMEOUT_MS) return
        inaudibleSinceMs = 0L
        recoverSilentAdvance(stalledWindow, mediaId)
    }

    /**
     * Tiered recovery for a window the watchdog proved silent. Attempt 1 on
     * an already-resolved window mirrors the proven manual-seek rescue: a
     * same-position seek resets the stalled renderers and re-opens the
     * registered source without moving the playhead. Anything else (or a
     * repeat stall) goes through the full lossless-first
     * [resolveAndPlayQueueItem], which also covers expired/dead signed URLs
     * with fresh ones. Capped per track; beyond that the existing
     * error/unavailable machinery owns the window.
     */
    @MainThread
    private fun recoverSilentAdvance(index: Int, mediaId: String) {
        if (isCasting) return
        if (!playerDelegate.isInitialized() || index !in 0 until player.mediaItemCount) return
        if (!isCurrentMediaMatch(player, _state.value.current) || !player.playWhenReady || _state.value.error != null) return
        if (silentRecoveries.size > 64) silentRecoveries.clear()
        val attempt = (silentRecoveries[mediaId] ?: 0) + 1
        if (attempt > MAX_SILENT_RECOVERIES) {
            if (recoveryEnabled) {
                cancelCrossfade()
                player.pause()
                _state.update { it.copy(isPlaying = false, isBuffering = false, error = "Playback interrupted. Tap play to retry.") }
            }
            return
        }
        silentRecoveries[mediaId] = attempt
        val item = player.getMediaItemAt(index)
        val prepared = item.localConfiguration?.customCacheKey?.let(preparedStreams::get)
        val windowResolved = item.localConfiguration?.uri?.scheme != "neonsong" && prepared?.isExpired() != true
        android.util.Log.w(
            "MusicPlayer",
            "Silent window '${_state.value.current?.title}' (attempt $attempt): " +
                "state=${player.playbackState} playWhenReady=${player.playWhenReady} " +
                "pos=${player.currentPosition}ms buf=${player.bufferedPosition}ms " +
                "resolved=$windowResolved -> ${if (windowResolved && attempt == 1) "renderer reset" else "re-resolve"}",
        )
        if (windowResolved && attempt == 1) {
            if (recoveryEnabled) _state.update { it.copy(isMixRecovering = true) }
            runCatching { player.seekTo(player.currentPosition.coerceAtLeast(0L)) }
            if (player.playbackState == Player.STATE_IDLE) runCatching { player.prepare() }
            runCatching { player.play() }
            return
        }
        if (recoveryEnabled && item.toPlayableTrack().playbackUrl == null) {
            val position = player.currentPosition.coerceAtLeast(0L)
            prepared?.let { preparedStreams.remove(it.cacheKey) }
            item.toPlayableTrack().playbackIdentity()?.let {
                streamResolver.cache.invalidate(it)
                innerTube.invalidateCache(it.youtubeVideoId)
            }
            resolveAndPlayQueueItem(index, resumeMs = position)
        } else {
            resolveAndPlayQueueItem(index)
        }
    }

    @MainThread
    private fun scheduleUnavailableMediaSkip(
        failedIndex: Int,
        failedMediaId: String?,
        expectedGeneration: Long = playRequestGeneration.get(),
        failure: Throwable,
        allowAutoSkip: Boolean = true,
    ) {
        if (failure is CancellationException || expectedGeneration != playRequestGeneration.get()) return
        if (!allowAutoSkip) {
            player.pause()
            _state.update { it.copy(isPlaying = false, isBuffering = false, error = "Playback interrupted. Tap play to retry.") }
            return
        }
        if (failedIndex == C.INDEX_UNSET || failedMediaId == null) return
        // No premature 1-2s skip: first transient failure holds with
        // tap-to-retry; only proven-dead or repeatedly failing items
        // auto-advance. Player-error retries already exhausted
        // MAX_PLAYBACK_RETRIES before reaching here, so they skip at once.
        val provenDead = isExplicitlyUnplayableFailure(failure) || isUnsupportedMediaFailure(failure)
        val attempts = (unavailableAttemptCounts[failedMediaId] ?: 0) + 1
        unavailableAttemptCounts[failedMediaId] = attempts
        val alreadyRetriedExhaustively = errorRetryCount >= MAX_PLAYBACK_RETRIES
        if (!provenDead && !alreadyRetriedExhaustively && attempts < MIN_UNAVAILABLE_ATTEMPTS_BEFORE_SKIP) {
            player.pause()
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    error = failure.message?.takeIf(String::isNotBlank)
                        ?: "Couldn't load this track. Tap play to retry.",
                )
            }
            return
        }
        unavailableSkipJob?.cancel()
        unavailableSkipJob = applicationScope.launch(Dispatchers.Main.immediate) {
            yield()
            val snapshot = _state.value
            val hasTimeline = !player.currentTimeline.isEmpty
            val failedItemStillQueued = if (hasTimeline) {
                failedIndex in 0 until player.mediaItemCount && player.getMediaItemAt(failedIndex).mediaId == failedMediaId
            } else {
                snapshot.queue.getOrNull(failedIndex)?.mediaIdKey() == failedMediaId
            }
            if (expectedGeneration != playRequestGeneration.get() ||
                !failedItemStillQueued || _state.value.currentIndex != failedIndex || player.isPlaying
            ) {
                unavailableSkipJob = null
                return@launch
            }

            // A resolver or Media3 load has completed with a failure; advance
            // only while the same failed item is still selected.
            unavailableMediaIds += failedMediaId
            if (!hasTimeline) {
                unavailableSkipJob = null
                val nextIndex = nextQueueIndex(snapshot)
                if (nextIndex == C.INDEX_UNSET) {
                    player.stop()
                    _state.update { it.copy(isPlaying = false, isBuffering = false, error = "Track unavailable") }
                } else {
                    playPendingQueueItem(nextIndex, snapshot)
                }
                return@launch
            }
            val timeline = player.currentTimeline
            val repeatMode = if (player.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
            var nextIndex = timeline.getNextWindowIndex(failedIndex, repeatMode, player.shuffleModeEnabled)
            var visited = 0
            while (nextIndex != C.INDEX_UNSET && visited < player.mediaItemCount) {
                if (nextIndex == failedIndex) {
                    nextIndex = C.INDEX_UNSET
                    break
                }
                if (player.getMediaItemAt(nextIndex).mediaId !in unavailableMediaIds) break
                nextIndex = timeline.getNextWindowIndex(nextIndex, repeatMode, player.shuffleModeEnabled)
                visited++
            }
            if (visited >= player.mediaItemCount) nextIndex = C.INDEX_UNSET
            unavailableSkipJob = null
            if (nextIndex == C.INDEX_UNSET) {
                player.stop()
                _state.update {
                    it.copy(isPlaying = false, isBuffering = false, error = "Track unavailable")
                }
                return@launch
            }
            ensureForegroundService()
            _state.update { it.copy(error = null, isBuffering = true) }
            resolveAndPlayQueueItem(nextIndex)
        }
    }

    private fun onMain(action: () -> Unit) {
        applicationScope.launch(Dispatchers.Main.immediate) { action() }
    }

    data class ResolvedStream(
        val url: String,
        val mimeType: String,
        val bitrateKbps: Int?,
        val audioCodec: String?,
        val cacheKey: String,
        val requestHeaders: Map<String, String> = emptyMap(),
        val isLossless: Boolean = false,
        val bitDepth: Int? = null,
        val samplingRateKHz: Double? = null,
        val youtubeCandidate: YouTubeAudioStream? = null,
        val durationMs: Long? = null,
        /** Provider chunk descriptor; when set, playback is DASH+Widevine. */
        val segmentedDrm: com.neonsong.app.data.plugin.SegmentedStreamDescriptor? = null,
        /** Wall-clock ms when the minted URL dies (addon `exp`, YouTube
         *  `expire`); null = unknown or never expires. Stale prefetches are
         *  re-resolved instead of handed dead to ExoPlayer. */
        val expiresAtEpochMs: Long? = null,
    )

    private fun isNetworkException(error: Throwable): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is java.net.UnknownHostException ||
                cause is java.net.ConnectException ||
                cause is java.net.SocketTimeoutException ||
                cause is java.net.NoRouteToHostException ||
                (cause is java.io.IOException && cause.message?.contains("Unable to resolve host", ignoreCase = true) == true)
            ) {
                return true
            }
            cause = cause.cause
        }
        return false
    }

    private fun cleanTrackTitle(raw: String): String =
        raw.replace(CLEAN_TRACK_TITLE_BRACKET_REGEX, "")
            .replace(CLEAN_TRACK_TITLE_HYPHEN_REGEX, "")
            .trim()

    private fun cleanTrackArtist(raw: String): String =
        raw.split(CLEAN_TRACK_ARTIST_SPLIT_REGEX).firstOrNull()?.trim() ?: raw.trim()

    private fun sanitizeFilename(title: String): String =
        title.replace(UNSAFE_FILENAME_REGEX, "_").trim().ifBlank { "track" }

    private suspend fun checkAndBuildLocalStream(
        targetUrl: String,
        displayTitle: String,
        displayArtist: String,
        badge: String? = null,
        isLosslessTrack: Boolean? = null,
        knownBitrate: Int? = null,
        fallbackMime: String? = null,
        knownDurationMs: Long? = null,
    ): ResolvedStream? {
        val uri = if (targetUrl.startsWith("/") && !targetUrl.startsWith("file://")) {
            Uri.fromFile(File(targetUrl))
        } else {
            Uri.parse(targetUrl)
        }

        val isAccessible = when {
            targetUrl.startsWith("content://") -> runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { it.read() != -1 } == true
            }.getOrDefault(false)
            else -> runCatching {
                val file = if (targetUrl.startsWith("file://")) {
                    File(uri.path.orEmpty())
                } else {
                    File(targetUrl)
                }
                file.inputStream().use { it.read() != -1 }
            }.getOrDefault(false)
        }

        if (!isAccessible) return null

        // Module offline download: same bytes as streaming, keys in the
        // sidecar. Unusable here (no keys / unrenewable expiry) -> null so
        // playback falls through to streaming instead of failing on ciphertext.
        offlineModuleStream(
            targetUrl = targetUrl,
            uri = uri,
            displayTitle = displayTitle,
            displayArtist = displayArtist,
        )?.let { return it }

        val pathLower = (uri.path ?: targetUrl).lowercase()
        val mime = fallbackMime?.takeIf(String::isNotBlank) ?: when {
            pathLower.endsWith(".flac") -> "audio/flac"
            pathLower.endsWith(".m4a") || pathLower.endsWith(".mp4") || pathLower.endsWith(".aac") -> "audio/mp4"
            pathLower.endsWith(".opus") || pathLower.endsWith(".ogg") -> "audio/ogg"
            pathLower.endsWith(".mp3") -> "audio/mpeg"
            pathLower.endsWith(".webm") -> "audio/webm"
            pathLower.endsWith(".wav") -> "audio/x-wav"
            targetUrl.startsWith("content://") -> runCatching { appContext.contentResolver.getType(uri) }.getOrNull() ?: "audio/flac"
            else -> "audio/flac"
        }

        var bitrateKbps: Int? = knownBitrate
        var bitDepth: Int? = null
        var samplingRateKHz: Double? = null
        var fileDurationMs: Long? = null

        runCatching {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                if (targetUrl.startsWith("content://")) {
                    retriever.setDataSource(appContext, uri)
                } else {
                    retriever.setDataSource(uri.path ?: targetUrl.removePrefix("file://"))
                }
                fileDurationMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.takeIf { it > 0 }
                if (bitrateKbps == null || bitrateKbps == 0) {
                    bitrateKbps = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)
                        ?.toIntOrNull()?.let { it / 1000 }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    samplingRateKHz = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                        ?.toDoubleOrNull()?.let { it / 1000.0 }
                    bitDepth = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)
                        ?.toIntOrNull()
                }
            } finally {
                retriever.release()
            }
        }

        // Heal unindexed fragmented MP4s (Atmos / AAC DASH downloads):
        // If file is local and writable, build sidx/mfra seek index and patch duration in-place.
        if (pathLower.endsWith(".m4a") || pathLower.endsWith(".mp4")) {
            runCatching {
                val candidatePath = uri.path ?: targetUrl.removePrefix("file://")
                val localFile = File(candidatePath)
                if (localFile.isFile && localFile.canWrite()) {
                    val finalDurationHint = fileDurationMs ?: knownDurationMs ?: 0L
                    if (Fmp4IndexBuilder.finalizeFmp4(localFile, finalDurationHint)) {
                        if (fileDurationMs == null || fileDurationMs <= 0L) {
                            fileDurationMs = knownDurationMs?.takeIf { it > 0 }
                        }
                    }
                }
            }
        }

        // FLAC STREAMINFO fallback: device- and API-independent ground truth.
        // The retriever keys above need API 31+ and still return null on
        // several OEMs/files, which left bitDepth null and the pill stuck at
        // rate-only ("44.1kHz FLAC"). The header parse works on every device.
        if ((mime.contains("flac") || (uri.path ?: targetUrl).endsWith(".flac", ignoreCase = true)) &&
            (bitDepth == null || samplingRateKHz == null)
        ) {
            runCatching {
                val header: FlacStreamInfo? = if (targetUrl.startsWith("content://")) {
                    appContext.contentResolver.openInputStream(uri)?.use { readFlacStreamInfo(it) }
                } else {
                    val path = uri.path ?: targetUrl.removePrefix("file://")
                    java.io.File(path).takeIf { it.isFile && it.canRead() }?.inputStream()?.use { readFlacStreamInfo(it) }
                }
                if (header != null) {
                    if (bitDepth == null) bitDepth = header.bitDepth?.takeIf { it > 0 }
                    if (samplingRateKHz == null) header.sampleRateHz?.takeIf { it > 0 }?.let { samplingRateKHz = it / 1000.0 }
                }
            }
        }

        val resolvedBadge = badge ?: when {
            mime.contains("flac") -> {
                // Retriever facts only: present depth is trusted (even
                // 16/96), absent depth is unknown — the rate alone never
                // asserts 16 or 24 here.
                val d = bitDepth?.takeIf { it > 0 }
                if (samplingRateKHz != null && samplingRateKHz > 0.0) {
                    if (d != null) "$d/${formatSampleRateKHz(samplingRateKHz)}kHz"
                    else "${formatSampleRateKHz(samplingRateKHz)}kHz FLAC"
                } else if ((d ?: 0) > 16) "HI-RES FLAC" else "FLAC"
            }
            mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> "M4A AAC"
            mime.contains("opus") || mime.contains("ogg") -> "OPUS"
            mime.contains("mp3") || mime.contains("mpeg") -> "320k MP3"
            else -> "AUDIO"
        }

        val isLossless = isLosslessTrack ?: mime.contains("flac")
        val trackKey = "${displayArtist.lowercase()}_${displayTitle.lowercase()}"
        val effectiveDurationMs = fileDurationMs ?: knownDurationMs?.takeIf { it > 0 }

        return ResolvedStream(
            url = uri.toString(),
            mimeType = mime,
            bitrateKbps = bitrateKbps,
            audioCodec = resolvedBadge,
            cacheKey = "local:$trackKey",
            isLossless = isLossless,
            bitDepth = bitDepth?.takeIf { it > 0 },
            samplingRateKHz = samplingRateKHz?.takeIf { it > 0.0 },
            durationMs = effectiveDurationMs,
        )
    }

    /**
     * Offline playback for module downloads: local MPD over the downloaded
     * bytes + persisted CDM keys. Returns null unless this exact file has
     * usable keys (fresh or renewed), letting remote streaming take over.
     */
    private suspend fun offlineModuleStream(
        targetUrl: String,
        uri: Uri,
        displayTitle: String,
        displayArtist: String,
    ): ResolvedStream? {
        val sidecar = moduleManager.readOfflineSidecar(displayTitle, displayArtist) ?: return null
        if (sidecar.keySetIdB64.isBlank()) return null
        val filePath = when {
            targetUrl.startsWith("content://") -> null
            targetUrl.startsWith("file://") -> uri.path
            else -> targetUrl
        }
        val matches = (filePath != null && sidecar.audioFilePath == filePath) ||
            (sidecar.mediaStoreUri.isNotBlank() && sidecar.mediaStoreUri == targetUrl) ||
            (sidecar.bytes > 0 && filePath != null &&
                runCatching { File(filePath).length() == sidecar.bytes }.getOrDefault(false))
        if (!matches) return null
        val initialDesc = runCatching {
            persistenceJson.decodeFromString<com.neonsong.app.data.plugin.SegmentedStreamDescriptor>(
                sidecar.descriptorJson,
            )
        }.getOrNull()
        val drm = initialDesc?.drm ?: return null
        val readyDesc = initialDesc.copy(drm = drm.copy(keySetIdB64 = sidecar.keySetIdB64, licenseUrl = sidecar.licenseUrl))
        val finalDesc = if (System.currentTimeMillis() > sidecar.licenseExpiresAtMs) {
            val renewed = withTimeoutOrNull(OFFLINE_LICENSE_RENEW_TIMEOUT_MS) {
                offlineLicense.renew(readyDesc, sidecar.keySetIdB64)
            } ?: return null
            val updated = readyDesc.copy(
                drm = readyDesc.drm?.copy(keySetIdB64 = renewed.keySetIdB64),
            )
            moduleManager.writeOfflineSidecar(
                displayTitle, displayArtist,
                sidecar.copy(
                    keySetIdB64 = renewed.keySetIdB64,
                    licenseExpiresAtMs = renewed.licenseExpiresAtMs,
                    descriptorJson = moduleManager.encodeDescriptor(updated),
                ),
            )
            updated
        } else {
            readyDesc
        }
        var descriptor = finalDesc
        val s = descriptor.stream
        return ResolvedStream(
            url = segBridge.mpdUriForBase(descriptor, targetUrl).toString(),
            mimeType = MimeTypes.APPLICATION_MPD,
            bitrateKbps = s.bandwidth.takeIf { it > 0 }?.div(1000),
            audioCodec = segBridge.audioBadge(descriptor),
            cacheKey = "offline:${displayArtist.lowercase()}_${displayTitle.lowercase()}",
            isLossless = !s.codec.equals("opus", ignoreCase = true),
            bitDepth = s.bitDepth?.takeIf { it > 0 },
            samplingRateKHz = s.sampleRate.takeIf { it > 0 }?.div(1000.0),
            // Seed the slider denominator: the MPD timeline alone may take a
            // while to parse, and without this the bar sat dead until then.
            durationMs = descriptor.durationSec.takeIf { it > 0 }?.times(1_000L),
            segmentedDrm = descriptor,
        )
    }

    private suspend fun resolveLocalDownloadedAudioStream(
        track: PlayableTrack,
        deepScan: Boolean = true,
    ): ResolvedStream? {
        val title = track.title.trim()
        val artist = track.artist.trim()

        // 1. If track already carries a playbackUrl (e.g. from Downloads screen), check it first
        track.playbackUrl?.takeIf(String::isNotBlank)?.let { preUrl ->
            val resolved = checkAndBuildLocalStream(
                targetUrl = preUrl,
                displayTitle = title,
                displayArtist = artist,
                fallbackMime = track.playbackMimeType,
                knownDurationMs = track.durationMs ?: findKnownDuration(track),
            )
            if (resolved != null) return resolved
        }

        if (title.isBlank()) return null

        val cleanTitle = cleanTrackTitle(title)
        val cleanArtist = cleanTrackArtist(artist)
        val downloadFolder = runCatching {
            com.neonsong.app.data.local.sanitizeDownloadFolderName(settingsPreferences.settings.first().downloadFolder)
        }.getOrDefault(com.neonsong.app.data.local.DEFAULT_DOWNLOAD_FOLDER)
        val downloadDirs = listOf(downloadFolder, com.neonsong.app.data.local.DEFAULT_DOWNLOAD_FOLDER)
            .distinct()
            .map { File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), it) }
        val appMusicDir = appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC)

        // 2. Query Room database with multiple fallbacks
        val dao = runCatching { downloadedTrackDao.get() }.getOrNull()
        var downloaded: DownloadedTrackEntity? = null
        if (dao != null) {
            val key = "${artist.lowercase()}_${title.lowercase()}"
            val cleanKey = "${cleanArtist.lowercase()}_${cleanTitle.lowercase()}"
            downloaded = runCatching {
                dao.findByTrackKey(key)
                    ?: dao.findByTitleAndArtist(title, artist)
                    ?: (if (cleanKey != key) dao.findByTrackKey(cleanKey) else null)
                    ?: (if (cleanTitle != title || cleanArtist != artist) dao.findByTitleAndArtist(cleanTitle, cleanArtist) else null)
                    ?: dao.getAllList().firstOrNull { entity ->
                        val eTitle = entity.title.trim()
                        val eArtist = entity.artist.trim()
                        val titleMatches = eTitle.equals(title, ignoreCase = true) ||
                            cleanTrackTitle(eTitle).equals(cleanTitle, ignoreCase = true)
                        val artistMatches = when {
                            cleanArtist.isBlank() -> eArtist.isBlank()
                            cleanArtist.length < 3 -> eArtist.equals(cleanArtist, ignoreCase = true)
                            else -> cleanTrackArtist(eArtist).equals(cleanArtist, ignoreCase = true) ||
                                (eArtist.isNotBlank() && (eArtist.contains(cleanArtist, ignoreCase = true) || cleanArtist.contains(eArtist, ignoreCase = true)))
                        }
                        titleMatches && artistMatches
                    }
            }.getOrNull()
        }

        // 3. If entity found in DB, check its mediaStoreUri and filePath
        if (downloaded != null) {
            val candidates = mutableListOf<String>()
            downloaded.mediaStoreUri?.takeIf(String::isNotBlank)?.let { candidates.add(it) }
            downloaded.filePath.takeIf(String::isNotBlank)?.let { if (!candidates.contains(it)) candidates.add(it) }
            val fileName = File(downloaded.filePath).name
            findDownloadFileByName(downloadDirs, fileName)?.absolutePath
                ?.takeIf { !candidates.contains(it) }?.let { candidates.add(it) }

            for (candidate in candidates) {
                val resolved = checkAndBuildLocalStream(
                    targetUrl = candidate,
                    displayTitle = downloaded.title,
                    displayArtist = downloaded.artist,
                    badge = downloaded.formatBadge,
                    isLosslessTrack = downloaded.isLossless,
                    knownBitrate = downloaded.bitrateKbps,
                    knownDurationMs = downloaded.durationMs.takeIf { it > 0L },
                )
                if (resolved != null) {
                    if (candidate != downloaded.filePath && candidate.startsWith("/")) {
                        runCatching { dao?.insert(downloaded.copy(filePath = candidate)) }
                    }
                    return resolved
                }
            }
        }

        // Startup skips the directory walk. A Music/ tree of thousands of
        // files was blocking playback even when the YouTube URL was cached.
        if (!deepScan) return null

        // 4. Fallback: Search physical download directories (Music/<folder> + legacy Music/Neon Song)
        val candidateExtensions = listOf("flac", "m4a", "mp3", "opus", "ogg", "webm", "wav")
        val candidateBases = listOf(
            "$artist - $title",
            "$cleanArtist - $cleanTitle",
            "$artist - $cleanTitle",
            title,
            cleanTitle,
        ).map { sanitizeFilename(it) }.distinct()

        val searchDirs = (downloadDirs.filter { it.exists() } + listOfNotNull(appMusicDir?.takeIf { it.exists() })).distinctBy { it.absolutePath }
        // Index each dir once (organized subfolders can hold many files).
        val indexedByName = mutableMapOf<String, File>()
        for (dir in searchDirs) {
            runCatching {
                dir.walkTopDown().maxDepth(6).forEach { f ->
                    if (f.isFile && f.length() > 0) indexedByName.getOrPut(f.name) { f }
                }
            }
        }
        for (base in candidateBases) {
            for (ext in candidateExtensions) {
                val candidateFile = indexedByName["$base.$ext"] ?: continue
                val resolved = checkAndBuildLocalStream(
                    targetUrl = candidateFile.absolutePath,
                    displayTitle = title,
                    displayArtist = artist,
                    knownDurationMs = track.durationMs ?: findKnownDuration(track),
                )
                if (resolved != null) {
                    runCatching {
                        dao?.insert(
                            DownloadedTrackEntity(
                                trackKey = "${cleanArtist.lowercase()}_${cleanTitle.lowercase()}",
                                title = title,
                                artist = artist,
                                album = track.album.orEmpty(),
                                artworkUrl = track.artworkUrl,
                                filePath = candidateFile.absolutePath,
                                fileSizeBytes = candidateFile.length(),
                                formatBadge = ext.uppercase(),
                                isLossless = ext.equals("flac", ignoreCase = true),
                                downloadedAtMillis = candidateFile.lastModified(),
                            )
                        )
                    }
                    return resolved
                }
            }
        }

        return null
    }

    /** Finds a file by name under the given roots (top level first, then
     *  organized subfolders). Null when missing or empty. */
    private fun findDownloadFileByName(dirs: List<File>, fileName: String): File? {
        if (fileName.isBlank()) return null
        for (dir in dirs) {
            if (!dir.exists()) continue
            val direct = File(dir, fileName)
            if (direct.exists() && direct.length() > 0) return direct
            val nested = runCatching {
                dir.walkTopDown().maxDepth(6)
                    .firstOrNull { it.isFile && it.name == fileName && it.length() > 0 }
            }.getOrNull()
            if (nested != null) return nested
        }
        return null
    }

    /**
     * How long the lossless / provider-module branch may run before playback
     * falls back to YouTube.
     */
    private enum class LosslessBudget {
        /**
         * Interactive playback: give up quickly so the user hears *something*.
         * The module chain is several round trips (up to four searches plus a
         * stream fetch per quality tier), so this regularly expires on slow
         * links — which is the right trade when a track is already playing.
         */
        Interactive,

        /**
         * Background preload: nobody is waiting on audio, so never time out.
         * A 3.5s cap made the next track settle on the Opus stream instead of
         * the requested FLAC, or on nothing at all, which is why the crossfade
         * standby was still unprepared when its window opened.
         */
        Unbounded,
    }

    private suspend fun resolveTrackAudioStream(
        track: PlayableTrack,
        videoId: String?,
        allowLossless: Boolean = true,
        excludedLosslessUrls: Set<String> = emptySet(),
        allowLocalDownloads: Boolean = true,
        losslessBudget: LosslessBudget = LosslessBudget.Interactive,
    ): ResolvedStream = withContext(Dispatchers.IO) {
        val identityKey = track.playbackIdentity()?.cacheKey
            ?: track.internalTrackId?.takeIf { it.isNotBlank() }
            ?: videoId?.takeIf { it.isNotBlank() }
            ?: track.playbackUrl
        val key = listOf(identityKey, videoId, allowLossless, excludedLosslessUrls, allowLocalDownloads, losslessBudget)
        val now = SystemClock.elapsedRealtime()
        resolutionRequests.entries.removeIf { it.value.second.isCompleted || now - it.value.first > 60_000L }

        lateinit var entry: Pair<Long, Deferred<ResolvedStream>>
        val deferred = applicationScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                resolveRemoteTrackAudioStream(
                    track = track,
                    videoId = videoId,
                    allowLossless = allowLossless,
                    allowLocalDownloads = allowLocalDownloads,
                    excludedLosslessUrls = excludedLosslessUrls,
                )
            } finally {
                resolutionRequests.remove(key, entry)
            }
        }
        entry = now to deferred
        val activeEntry = resolutionRequests.putIfAbsent(key, entry) ?: entry
        if (activeEntry !== entry) deferred.cancel()

        try {
            activeEntry.second.await().also {
                if (it.isExpired()) throw java.io.IOException("Prepared stream expired")
            }
        } catch (error: Throwable) {
            if (error !is CancellationException || activeEntry.second.isCancelled) {
                resolutionRequests.remove(key, activeEntry)
            }
            throw error
        }
    }

    internal fun currentGatewayEnabled(): Boolean =
        runCatching { settingsPreferences.latestSettings.value }.getOrNull()?.neonGatewayEnabled
            ?: cachedMiscSettings.neonGatewayEnabled

    internal suspend fun resolveRemoteTrackAudioStream(
        track: PlayableTrack,
        videoId: String?,
        allowLocalDownloads: Boolean = true,
        allowLossless: Boolean = true,
        excludedLosslessUrls: Set<String> = emptySet(),
    ): ResolvedStream {
        val gatewayActive = currentGatewayEnabled() && allowLossless
        val directId = videoId?.takeIf { it.isNotBlank() } ?: track.videoId?.takeIf { it.isNotBlank() }
        val identity = directId?.let { id ->
            TrackIdentity(track.internalTrackId?.takeIf { it.isNotBlank() } ?: id, id)
        }
        PlaybackStartupLog.cacheLookupStart()
        val cached = identity?.let { streamResolver.cache.get(it) }?.takeIf { it.matches(identity) }
        PlaybackStartupLog.cacheLookupEnd(hit = cached != null)
        // Only short-circuit to cached YouTube OPUS before Gateway when Gateway is OFF or bypassed.
        if (cached != null && identity != null && !gatewayActive) {
            streamResolver.playback.begin(identity)
            return acceptResolvedIdentity(track, identity, cached)
        }
        return coroutineScope {
            val localQuick = async(Dispatchers.IO) {
                if (!allowLocalDownloads) null
                else runSuspendCatching { resolveLocalDownloadedAudioStream(track, deepScan = false) }.getOrNull()
            }
            val gatewayPreferred = if (gatewayActive) {
                async(Dispatchers.IO) {
                    runSuspendCatching {
                        resolveGatewayTrackAudioStream(track, excludedUrls = excludedLosslessUrls)
                    }.getOrNull()
                }
            } else null

            val localHit = localQuick.await()
            if (localHit != null) {
                gatewayPreferred?.cancel()
                return@coroutineScope localHit
            }

            gatewayPreferred?.await()?.let { gatewayStream ->
                android.util.Log.i(
                    "MusicPlayer",
                    "[GATEWAY] Playing JioSaavn ${gatewayStream.audioCodec} for '${track.title}' (overrodeYtCache=${cached != null})",
                )
                return@coroutineScope gatewayStream
            }

            if (cached != null && identity != null) {
                streamResolver.playback.begin(identity)
                return@coroutineScope acceptResolvedIdentity(track, identity, cached)
            }

            resolveYoutubeTrackAudioStream(track, videoId)
        }
    }

    private suspend fun resolveGatewayTrackAudioStream(
        track: PlayableTrack,
        excludedUrls: Set<String> = emptySet(),
    ): ResolvedStream? {
        if (!currentGatewayEnabled()) return null
        val expectedSec = (track.durationMs?.takeIf { it > 0L } ?: findKnownDuration(track))
            ?.div(1_000L)
            ?.toInt()
            ?.takeIf { it > 0 }
        val stream = neonAudioGatewayClient.resolvePrimaryStream(
            title = track.title,
            artist = track.artist,
            expectedDurationSeconds = expectedSec,
            expectedAlbum = track.album,
            excludedUrls = excludedUrls,
        ) ?: run {
            android.util.Log.i("MusicPlayer", "[GATEWAY] No JioSaavn stream for '${track.title}' (${track.artist}); using fallback")
            return null
        }
        return resolveLosslessTrackAudioStreamMeta(track, stream)
    }

    private fun resolveLosslessTrackAudioStreamMeta(
        track: PlayableTrack,
        stream: LosslessAudioStream,
    ): ResolvedStream {
        val manifestCodec = LosslessMusicApi.manifestCodecOf(stream.url)?.lowercase()
        val codecEvidence = manifestCodec ?: stream.mimeType
        val manifestIsLossy = manifestCodec?.let {
            it.contains("opus") || it.contains("mp4a") || it.contains("aac") || it.contains("mp3") ||
                LosslessMusicApi.isLossyDolbyCodec(it)
        } == true || LosslessMusicApi.isLossyDolbyCodec(stream.mimeType)
        val manifestIsSpatial = LosslessMusicApi.isSpatialAudioCodec(codecEvidence)
        val isLossless = !manifestIsLossy && !manifestIsSpatial &&
            stream.formatId != LosslessMusicApi.QUALITY_DOLBY_ATMOS &&
            stream.formatId != LosslessMusicApi.QUALITY_MP3_320 &&
            stream.formatId != LosslessMusicApi.QUALITY_DATA_SAVER &&
            !stream.mimeType.contains("mp3", ignoreCase = true) &&
            !stream.mimeType.contains("aac", ignoreCase = true)

        val dolbyCodecBadge = LosslessMusicApi.dolbyCodecLabel(codecEvidence)
        val manifestCodecBadge = when {
            dolbyCodecBadge != null -> dolbyCodecBadge
            codecEvidence.contains("mha1", ignoreCase = true) || codecEvidence.contains("mhm1", ignoreCase = true) -> "SPATIAL AUDIO"
            codecEvidence.contains("flac", ignoreCase = true) ->
                if (stream.bitDepth > 16 || stream.samplingRate > 48.0) "HI-RES FLAC" else "FLAC"
            codecEvidence.contains("opus", ignoreCase = true) -> "OPUS"
            codecEvidence.contains("mp4a", ignoreCase = true) || codecEvidence.contains("aac", ignoreCase = true) -> "AAC"
            codecEvidence.contains("mp3", ignoreCase = true) -> "MP3"
            else -> null
        }
        val effectiveRate = if (stream.samplingRate > 1000.0) stream.samplingRate / 1000.0 else stream.samplingRate
        val streamBitDepth = stream.bitDepth.takeIf { it > 0 }
            ?: if (isLossless && effectiveRate > 48.0) 24 else null
        val resolvedBitDepth: Int? = resolveDepthForDisplay(streamBitDepth, effectiveRate)
            ?: parseQualityFromCodec(stream.audioCodecOverride)?.substringBefore('/')?.toIntOrNull()
            ?: streamBitDepth
        val badge = when {
            stream.audioCodecOverride != null -> stream.audioCodecOverride
            manifestCodecBadge == "DOLBY ATMOS" || manifestCodecBadge == "SPATIAL AUDIO" -> manifestCodecBadge
            (resolvedBitDepth ?: 0) > 0 && effectiveRate > 0.0 ->
                "$resolvedBitDepth/${formatSampleRateKHz(effectiveRate)}kHz"
            manifestCodecBadge != null -> manifestCodecBadge
            (resolvedBitDepth ?: 0) > 16 || effectiveRate > 48.0 -> "HI-RES FLAC"
            stream.formatId == LosslessMusicApi.QUALITY_MP3_320 -> "MP3 320k"
            stream.formatId == LosslessMusicApi.QUALITY_DATA_SAVER -> "HE-AAC"
            else -> "LOSSLESS"
        }
        val playUrl: String
        val mimeType: String
        if (stream.url.startsWith("data:application/dash+xml;base64,")) {
            val xml = String(
                android.util.Base64.decode(stream.url.substringAfter("base64,"), android.util.Base64.DEFAULT),
                Charsets.UTF_8,
            )
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(xml.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(16)
            val dir = File(appContext.cacheDir, "tidal_mpd").apply { mkdirs() }
            val prefix = "tidal_${stream.trackId}_${stream.formatId}_"
            val file = File(dir, "$prefix$digest.mpd")
            if (!file.exists()) {
                runCatching {
                    val tmp = File(dir, "${file.name}.tmp")
                    tmp.writeText(xml, Charsets.UTF_8)
                    if (!tmp.renameTo(file)) file.writeText(xml, Charsets.UTF_8)
                }.getOrElse {
                    file.writeText(xml, Charsets.UTF_8)
                }
                runCatching {
                    dir.listFiles { f -> f.name.startsWith(prefix) && f.name != file.name }
                        ?.forEach { runCatching { it.delete() } }
                }
            }
            playUrl = Uri.fromFile(file).toString()
            mimeType = MimeTypes.APPLICATION_MPD
        } else {
            playUrl = stream.url
            mimeType = stream.mimeType.ifBlank { "audio/flac" }
        }

        return ResolvedStream(
            url = playUrl,
            mimeType = mimeType,
            bitrateKbps = stream.bitrateKbps,
            audioCodec = badge,
            cacheKey = "lossless:${track.mediaIdKey()}:${stream.formatId}",
            isLossless = isLossless,
            bitDepth = resolvedBitDepth?.takeIf { it > 0 } ?: streamBitDepth,
            samplingRateKHz = effectiveRate.takeIf { it > 0.0 },
            durationMs = stream.durationSeconds.takeIf { it > 0 }?.times(1_000L)
                ?: track.durationMs
                ?: findKnownDuration(track),
            expiresAtEpochMs = addonUrlExpiryMs(playUrl),
        )
    }

    private fun activeStreamingQuality(misc: MiscSettings): Int {
        val networkQuality = if (networkMonitor.isOnCellular()) {
            misc.cellularStreamingQuality
        } else {
            misc.wifiStreamingQuality
        }
        if (!misc.preferLosslessStreaming) {
            return when (networkQuality) {
                LosslessMusicApi.QUALITY_DATA_SAVER,
                LosslessMusicApi.QUALITY_YOUTUBE -> networkQuality
                else -> LosslessMusicApi.QUALITY_MP3_320
            }
        }
        return when {
            misc.dolbyAtmosMode.equals("Off", ignoreCase = true) &&
                networkQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS -> LosslessMusicApi.QUALITY_MAX_HI_RES
            misc.dolbyAtmosMode.equals("Always On", ignoreCase = true) &&
                networkQuality != LosslessMusicApi.QUALITY_YOUTUBE &&
                networkQuality != LosslessMusicApi.QUALITY_DATA_SAVER -> LosslessMusicApi.QUALITY_DOLBY_ATMOS
            else -> networkQuality
        }
    }

    private fun shouldAllowSpatialStream(misc: MiscSettings): Boolean = when {
        misc.dolbyAtmosMode.equals("Off", ignoreCase = true) -> false
        misc.dolbyAtmosMode.equals("Always On", ignoreCase = true) -> true
        else -> isSpatialAudioSupportedOnDevice()
    }

    private suspend fun resolveLosslessTrackAudioStream(
        track: PlayableTrack,
        misc: MiscSettings,
        excludedLosslessUrls: Set<String> = emptySet(),
        expectedDurationSeconds: Int? = null,
    ): ResolvedStream? {
        val requestedQuality = activeStreamingQuality(misc)
        if (requestedQuality == LosslessMusicApi.QUALITY_YOUTUBE) return null
        if (!misc.preferLosslessStreaming && requestedQuality == LosslessMusicApi.QUALITY_MP3_320) return null
        val spatialAllowed = shouldAllowSpatialStream(misc)
        val effectiveQuality = if (requestedQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS && !spatialAllowed) {
            LosslessMusicApi.QUALITY_MAX_HI_RES
        } else {
            requestedQuality
        }
        val stream = losslessMusicApi.resolveStream(
            title = track.title,
            artist = track.artist,
            expectedDurationSeconds = expectedDurationSeconds,
            expectedAlbum = track.album,
            preferredQuality = effectiveQuality,
            excludedUrls = excludedLosslessUrls,
        ) ?: return null

        if (stream.url.isBlank() || stream.url in excludedLosslessUrls) return null

        val isSpatialStream = { s: LosslessAudioStream ->
            val mc = LosslessMusicApi.manifestCodecOf(s.url)?.lowercase()
            LosslessMusicApi.isSpatialAudioCodec(mc ?: s.mimeType) || s.audioCodecOverride == "DOLBY ATMOS"
        }
        var chosenStream = stream
        if (isSpatialStream(chosenStream) && !spatialAllowed) {
            android.util.Log.w(
                "MusicPlayer",
                "[LOSSLESS] veto: spatial manifest for '${track.title}' (mode=${misc.dolbyAtmosMode}); requesting stereo tier",
            )
            val stereoStream = losslessMusicApi.resolveStream(
                title = track.title,
                artist = track.artist,
                expectedDurationSeconds = expectedDurationSeconds,
                expectedAlbum = track.album,
                preferredQuality = LosslessMusicApi.QUALITY_MAX_HI_RES,
                excludedUrls = excludedLosslessUrls + chosenStream.url,
            ) ?: return null
            if (stereoStream.url.isBlank() || isSpatialStream(stereoStream)) return null
            chosenStream = stereoStream
        }
        return resolveLosslessTrackAudioStreamMeta(track, chosenStream)
    }

    /** Resolve the configured premium stream for an upcoming DJ deck before
     * the YouTube-only extraction fallback is considered. */
    private suspend fun resolvePreferredQueueStream(track: PlayableTrack): ResolvedStream? {
        val misc = cachedMiscSettings
        val requestedQuality = activeStreamingQuality(misc)
        val allowAddonLossless = misc.preferLosslessStreaming &&
            requestedQuality != LosslessMusicApi.QUALITY_YOUTUBE &&
            !losslessMusicApi.isCoolingDown
        val expectedSeconds = (track.durationMs?.takeIf { it > 0L } ?: findKnownDuration(track))
            ?.div(1_000L)
            ?.toInt()
            ?.takeIf { it > 0 }
        if (allowAddonLossless) {
            val lossless = try {
                resolveLosslessTrackAudioStream(
                    track = track,
                    misc = misc,
                    expectedDurationSeconds = expectedSeconds,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                android.util.Log.w(
                    "MusicPlayer",
                    "[DJ PREFETCH] preferred stream failed for '${track.title}': ${error.message}",
                )
                null
            }
            if (lossless != null) return lossless
        }
        if (currentGatewayEnabled() && track.mediaIdKey() !in losslessBypassMediaIds) {
            return runSuspendCatching { resolveGatewayTrackAudioStream(track) }.getOrNull()
        }
        return null
    }

    private suspend fun resolveYoutubeTrackAudioStream(
        track: PlayableTrack,
        videoId: String?,
    ): ResolvedStream {
        val directId = videoId?.takeIf { it.isNotBlank() } ?: track.videoId?.takeIf { it.isNotBlank() }
        if (directId != null) {
            val identity = TrackIdentity(
                trackId = track.internalTrackId?.takeIf { it.isNotBlank() } ?: directId,
                youtubeVideoId = directId,
            )
            val entry = streamResolver.resolvePlayback(identity, track.durationMs)
            return acceptResolvedIdentity(track, identity, entry)
        }
        if (track.title.isBlank()) {
            throw java.io.IOException("No video ID or search query available for track")
        }
        PlaybackStartupLog.videoIdLookupStart()
        val matchId = try {
            innerTube.findBestMatch(
                title = track.title,
                artist = track.artist,
                prefetchStreams = false,
            ).videoId.takeIf { it.isNotBlank() }
                ?: throw java.io.IOException("No playable match found")
        } finally {
            PlaybackStartupLog.videoIdLookupEnd()
        }
        val identity = TrackIdentity(matchId, matchId)
        val entry = streamResolver.resolvePlayback(identity, track.durationMs)
        if (entry.youtubeVideoId != matchId) {
            streamResolver.cache.invalidate(identity)
            innerTube.invalidateCache(matchId)
            innerTube.invalidateCache(entry.youtubeVideoId)
            throw java.io.IOException("Rejected mismatched stream requested=$matchId resolved=${entry.youtubeVideoId}")
        }
        return entry.toPlayerStream()
    }

    private fun acceptResolvedIdentity(
        track: PlayableTrack,
        identity: TrackIdentity,
        entry: StreamCache,
    ): ResolvedStream {
        if (!entry.matches(identity)) {
            streamResolver.cache.invalidate(identity)
            innerTube.invalidateCache(identity.youtubeVideoId)
            innerTube.invalidateCache(entry.youtubeVideoId)
            throw java.io.IOException(
                "Rejected mismatched stream requested=${identity.youtubeVideoId} resolved=${entry.youtubeVideoId}",
            )
        }
        val active = streamResolver.playback.requested
        if (active != null && active != identity) {
            throw com.neonsong.app.playback.resolve.StaleResolveException(identity)
        }
        return entry.toPlayerStream().also { resolved ->
            val resolvedId = resolved.youtubeCandidate?.videoId
            val requestedId = track.videoId?.takeIf { it.isNotBlank() } ?: identity.youtubeVideoId
            if (resolvedId != null && resolvedId != requestedId) {
                streamResolver.cache.invalidate(identity)
                preparedStreams.remove(resolved.cacheKey)
                innerTube.invalidateCache(resolvedId)
                throw java.io.IOException(
                    "Rejected mismatched stream requested=$requestedId resolved=$resolvedId",
                )
            }
        }
    }

    private fun StreamCache.toPlayerStream(): ResolvedStream {
        val ytStream = toYouTubeAudioStream()
        val trueBitrate = ytStream.bitrate.takeIf { it > 0 }?.let { (it + 500) / 1_000 }
        val rawCodec = ytStream.codec?.substringBefore(',')?.trim()?.uppercase()?.ifBlank {
            ytStream.mimeType?.substringAfter("audio/")?.substringBefore(';')?.uppercase()?.ifBlank { "WEBM" } ?: "WEBM"
        } ?: "WEBM"
        val codec = when {
            rawCodec.contains("OPUS") || rawCodec == "WEBM" -> "OPUS"
            rawCodec.contains("M4A") || rawCodec.contains("MP4") || rawCodec.contains("MP4A") || rawCodec.contains("AAC") -> "AAC"
            else -> rawCodec
        }
        val cleanMime = ytStream.mimeType?.substringBefore(';')?.trim().orEmpty()
        return ResolvedStream(
            url = ytStream.url,
            mimeType = cleanMime,
            bitrateKbps = trueBitrate,
            audioCodec = codec,
            cacheKey = ytStream.mediaCacheKey,
            requestHeaders = ytStream.requestHeaders,
            isLossless = false,
            samplingRateKHz = ytStream.sampleRateHz?.let { it / 1_000.0 },
            youtubeCandidate = ytStream,
            durationMs = ytStream.durationMs?.takeIf { it > 0 },
            expiresAtEpochMs = ytStream.expiresAtEpochMs,
        )
    }

    private fun publishResolvedQuality(resolved: ResolvedStream, expectedMediaId: String? = null) {
        if (expectedMediaId != null) {
            val current = _state.value.current
            val currentMediaId = current?.mediaIdKey()
            val matches = currentMediaId == expectedMediaId ||
                current?.videoId == expectedMediaId ||
                (playerDelegate.isInitialized() && player.currentMediaItem?.mediaId == expectedMediaId)
            if (current != null && !matches) {
                android.util.Log.d(
                    "MusicPlayer",
                    "Quality Pill: ignoring publishResolvedQuality for non-current track (expected=$expectedMediaId, current=$currentMediaId)",
                )
                return
            }
        }
        android.util.Log.i(
            "MusicPlayer",
            "Quality Pill: publishResolvedQuality(codec=${resolved.audioCodec}, depth=${resolved.bitDepth}, rate=${resolved.samplingRateKHz}kHz, kbps=${resolved.bitrateKbps}, isLossless=${resolved.isLossless})",
        )
        val seedMs = resolved.durationMs ?: resolved.youtubeCandidate?.durationMs
            ?: _state.value.current?.durationMs ?: findKnownDuration(_state.value.current)
        _state.update {
            // Never let a generic-unknown stream ("AUDIO"/"LOCAL AUDIO" with
            // only a measured bitrate, no depth/rate) clobber an explicit
            // quality the same track already published (lossless depth/rate
            // or an explicit YouTube OPUS/AAC). Late duplicate publishes
            // (retry, transition republish, local retriever fallback) used to
            // flip "24-bit / 192 kHz" to "AUDIO 1343 kbps". Honest explicit
            // downgrades (e.g. retry falling back to YouTube OPUS) still apply.
            val incomingExplicit = isExplicitQuality(
                resolved.audioCodec, resolved.bitDepth, resolved.samplingRateKHz,
            )
            val currentExplicit = isExplicitQuality(
                it.audioCodec, it.bitDepth, it.samplingRateKHz,
            )
            if (currentExplicit && !incomingExplicit) {
                it.copy(
                    durationMs = if (it.durationMs <= 0L) seedMs?.takeIf { ms -> ms > 0 } ?: it.durationMs else it.durationMs,
                )
            } else {
                it.copy(
                    bitrateKbps = resolved.bitrateKbps,
                    audioCodec = resolved.audioCodec,
                    isLossless = resolved.isLossless,
                    bitDepth = resolved.bitDepth,
                    samplingRateKHz = if (isSpatialAudioCodec(resolved.audioCodec)) {
                        48.0
                    } else {
                        // The freshly resolved stream's explicit sample rate MUST take priority over
                        // any residual or standby decodedSampleRateHz from previous tracks/decoders.
                        resolved.samplingRateKHz
                            ?: (if (decodedSampleRateHz > 0) decodedSampleRateHz / 1000.0 else it.samplingRateKHz)
                    },
                    // Seed the progress denominator the moment the stream
                    // resolves instead of waiting for ExoPlayer to parse the
                    // container (which can lag 30-40s on throttled URLs and left
                    // the bar frozen at 0:00 with seeking disabled). The ticker
                    // swaps in the exact player duration once known.
                    durationMs = if (it.durationMs <= 0L) seedMs?.takeIf { ms -> ms > 0 } ?: it.durationMs else it.durationMs,
                )
            }
        }
        rememberKnownDuration(_state.value.current?.mediaIdKey(), seedMs)
        rememberTrackDuration(_state.value.current, seedMs)
        updateBitPerfectState()
        if (isSpatialAudioCodec(resolved.audioCodec)) {
            onMain { applyDacRoutingFor(currentSourceRateHz()) }
        }
    }

    private fun isWorthSwapping(current: ResolvedStream, candidate: ResolvedStream): Boolean {
        val misc = cachedMiscSettings
        val requestedQuality = activeStreamingQuality(misc)
        val spatialAllowed = shouldAllowSpatialStream(misc)
        // Dolby Atmos candidate beats a lossy stream, or upgrades stereo lossless when Atmos is active/configured
        if (candidate.audioCodec == "DOLBY ATMOS") {
            if (!spatialAllowed) return false
            return current.audioCodec != "DOLBY ATMOS" &&
                (!current.isLossless || requestedQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS)
        }
        // Lossless candidate beats lossy stream
        if (candidate.isLossless && !current.isLossless) {
            return true
        }
        // Hi-Res candidate beats CD lossless
        if (candidate.isLossless && current.isLossless) {
            val candDepth = candidate.bitDepth ?: 16
            val currDepth = current.bitDepth ?: 16
            val candRate = candidate.samplingRateKHz ?: 44.1
            val currRate = current.samplingRateKHz ?: 44.1
            if (candDepth > currDepth || candRate > currRate) return true
        }
        // Neon Audio Gateway stream replaces YouTube OPUS even at matching bitrate (e.g. 160k AAC)
        if (!current.isLossless &&
            current.audioCodec != "DOLBY ATMOS" &&
            current.youtubeCandidate != null &&
            candidate.cacheKey.startsWith("lossless:") &&
            currentGatewayEnabled()
        ) {
            return true
        }
        // Higher bitrate within lossy (e.g. 320k vs 160k)
        val candKbps = candidate.bitrateKbps ?: 0
        val currKbps = current.bitrateKbps ?: 0
        if (candKbps >= currKbps + 64) {
            return true
        }
        return false
    }

    /**
     * DJ mode keeps quality upgrades open early in the song, then freezes
     * source replacement near its outgoing cue or once the standby deck is
     * preparing. This follows Neon Song's handoff lock and avoids changing a
     * decoder underneath an active blend.
     */
    private fun isStreamSwapLocked(): Boolean {
        if (!playerDelegate.isInitialized()) return true
        if (outgoingPlayer != null || crossfadeStandbyPreparing || crossfadeStandbyArmed ||
            currentAutoMixState() != AutoMixState.IDLE
        ) return true

        val active = player
        val durationMs = active.duration.takeIf { it > 0L }
            ?: effectiveDuration(active.duration, active, _state.value.durationMs).takeIf { it > 0L }
            ?: return false
        val remainingMs = (durationMs - active.currentPosition.coerceAtLeast(0L)).coerceAtLeast(0L)
        val lockWindowMs = when {
            isAutoDJActive || _state.value.isAutoDJActive -> AUTO_DJ_STREAM_SWAP_LOCK_MS
            automixEnabled || crossfadeEnabled -> CROSSFADE_STREAM_SWAP_LOCK_MS
            else -> 0L
        }
        return lockWindowMs > 0L && remainingMs <= lockWindowMs
    }

    private fun scheduleQualityUpgrade(
        track: PlayableTrack,
        expectedMediaId: String,
        generation: Long,
        currentStream: ResolvedStream,
    ) {
        if (expectedMediaId == activeUpgradeMediaId && activeUpgradeJob?.isActive == true) {
            android.util.Log.i("MusicPlayer", "[STREAM UPGRADE] already running for '${track.title}'")
            return
        }
        if (isMusicVideoModeActive && !track.videoId.isNullOrBlank()) {
            android.util.Log.i(
                "MusicPlayer",
                "[STREAM UPGRADE] skipped '${track.title}' while Music Video mode is active to keep YouTube A/V sync",
            )
            return
        }
        val misc = cachedMiscSettings
        val requestedQuality = activeStreamingQuality(misc)
        val wantLossless = misc.preferLosslessStreaming &&
            requestedQuality != LosslessMusicApi.QUALITY_YOUTUBE
        if (!wantLossless || losslessMusicApi.isCoolingDown) {
            android.util.Log.i(
                "MusicPlayer",
                "[STREAM UPGRADE] skipped '${track.title}' prefer=${misc.preferLosslessStreaming} quality=$requestedQuality cooling=${losslessMusicApi.isCoolingDown}",
            )
            return
        }
        val wantsAtmos = requestedQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS && shouldAllowSpatialStream(misc)
        if (currentStream.audioCodec == "DOLBY ATMOS") return
        if (currentStream.isLossless && !wantsAtmos) return
        if (isStreamSwapLocked()) {
            android.util.Log.d("MusicPlayer", "[STREAM UPGRADE] DJ/crossfade lock is active; deferring the source swap")
            return
        }

        val inFlightLossless = activeUpgradeDeferred
        activeUpgradeDeferred = null

        activeUpgradeJob?.cancel()
        activeUpgradeMediaId = expectedMediaId
        android.util.Log.i(
            "MusicPlayer",
            "[STREAM UPGRADE] starting for '${track.title}' quality=$requestedQuality atmosMode=${misc.dolbyAtmosMode}",
        )
        activeUpgradeJob = applicationScope.launch(Dispatchers.IO) {
            try {
                val expectedSec = (track.durationMs?.takeIf { it > 0 } ?: currentStream.durationMs)
                    ?.div(1_000)
                    ?.toInt()
                var seed = if (inFlightLossless != null) {
                    runCatching { inFlightLossless.await() }.getOrNull()
                } else {
                    null
                }
                // A duration miss must not end the search. The addon drops
                // candidates outside its own ceiling when expected duration
                // is set, and a stream that still fails the 35s check is
                // excluded so the next candidate can be resolved.
                val upgraded = selectDurationCompatibleUpgrade(
                    expectedSec = expectedSec,
                    toleranceSec = UPGRADE_DURATION_TOLERANCE_SEC,
                    urlOf = { it.url },
                    durationSecOf = { it.durationMs?.div(1_000)?.toInt() },
                    onRejected = { rejected ->
                        val candidateSec = rejected.durationMs?.div(1_000)?.toInt()
                        android.util.Log.w(
                            "MusicPlayer",
                            "[STREAM UPGRADE] Severe duration mismatch for '${track.title}': " +
                                "expected ${expectedSec}s vs candidate ${candidateSec}s",
                        )
                    },
                ) { excluded ->
                    currentCoroutineContext().ensureActive()
                    if (generation != playRequestGeneration.get()) return@selectDurationCompatibleUpgrade null
                    val pending = seed?.takeIf { it.url !in excluded }
                    seed = null
                    pending ?: runCatching {
                        resolveLosslessTrackAudioStream(
                            track = track,
                            misc = misc,
                            excludedLosslessUrls = excluded,
                            expectedDurationSeconds = expectedSec,
                        )
                    }.getOrNull()
                }

                if (upgraded == null) {
                    android.util.Log.i("MusicPlayer", "[STREAM UPGRADE] No upgrade stream found for '${track.title}'")
                    return@launch
                }

                // Verify the upgraded stream is genuinely better than what is currently playing
                if (!isWorthSwapping(currentStream, upgraded)) {
                    android.util.Log.i("MusicPlayer", "[STREAM UPGRADE] Stream for '${track.title}' not worth swapping (codec=${upgraded.audioCodec})")
                    return@launch
                }

                currentCoroutineContext().ensureActive()
                if (generation != playRequestGeneration.get()) return@launch

                val knownDur = upgraded.durationMs
                    ?: track.durationMs
                    ?: findKnownDuration(track)
                knownDur?.let { d ->
                    rememberKnownDuration(upgraded.cacheKey, d)
                    rememberKnownDuration(track.mediaIdKey(), d)
                    rememberTrackDuration(track, d)
                }
                registerPreparedStream(upgraded)
                cacheCurrentTrackStream(upgraded)
                logStreamEvent("stream-upgrade-cached", upgraded, retry = 0)

                // Check whether the active track is still playing and eligible for swap
                val currentPos = withContext(Dispatchers.Main.immediate) {
                    if (!playerDelegate.isInitialized()) return@withContext -1L
                    if (generation != playRequestGeneration.get()) return@withContext -1L
                    val currentIndex = player.currentMediaItemIndex
                    if (currentIndex !in 0 until player.mediaItemCount) return@withContext -1L
                    val currentItem = player.getMediaItemAt(currentIndex)
                    if (currentItem.mediaId != expectedMediaId && currentItem.mediaId != track.mediaIdKey()) return@withContext -1L

                    val dur = player.duration
                    val pos = player.currentPosition
                    if (dur > 0L && pos > dur - 12_000L) {
                        android.util.Log.d("MusicPlayer", "[STREAM UPGRADE] Near end of track (${pos}/${dur}ms), omitting swap")
                        return@withContext -1L
                    }
                    if (isStreamSwapLocked()) {
                        android.util.Log.d("MusicPlayer", "[STREAM UPGRADE] DJ/crossfade lock became active; omitting source swap")
                        return@withContext -1L
                    }
                    pos
                }
                if (currentPos < 0L) return@launch

                // Pre-audition on silent background player before touching active playback
                var swapCandidate = upgraded
                var auditionSuccess = auditionStream(
                    track = track,
                    upgraded = swapCandidate,
                    targetPositionMs = currentPos,
                    expectedDurationMs = knownDur,
                    generation = generation,
                )
                if (!auditionSuccess && upgraded.audioCodec == "DOLBY ATMOS") {
                    // Immersive mix proved unplayable here: fall back to
                    // stereo lossless via the same hot-swap path so the track
                    // still promotes off lossy instead of sticking on it.
                    android.util.Log.w("MusicPlayer", "[STREAM UPGRADE] Immersive audition failed for '${track.title}'; trying stereo fallback via hot-swap")
                    val stereoMisc = misc.copy(
                        dolbyAtmosMode = "Off",
                        losslessQuality = if (requestedQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS) {
                            LosslessMusicApi.QUALITY_MAX_HI_RES
                        } else {
                            requestedQuality
                        },
                        cellularStreamingQuality = if (misc.cellularStreamingQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS) {
                            LosslessMusicApi.QUALITY_MAX_HI_RES
                        } else {
                            misc.cellularStreamingQuality
                        },
                        wifiStreamingQuality = if (misc.wifiStreamingQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS) {
                            LosslessMusicApi.QUALITY_MAX_HI_RES
                        } else {
                            misc.wifiStreamingQuality
                        },
                    )
                    val stereoCandidate = runCatching {
                        resolveLosslessTrackAudioStream(
                            track,
                            stereoMisc,
                            excludedLosslessUrls = emptySet(),
                            expectedDurationSeconds = expectedSec,
                        )
                    }.getOrNull()
                    if (stereoCandidate != null && isWorthSwapping(currentStream, stereoCandidate)) {
                        val stereoKnownDur = stereoCandidate.durationMs ?: knownDur
                        registerPreparedStream(stereoCandidate)
                        cacheCurrentTrackStream(stereoCandidate)
                        val stereoAudition = auditionStream(
                            track = track,
                            upgraded = stereoCandidate,
                            targetPositionMs = currentPos,
                            expectedDurationMs = stereoKnownDur,
                            generation = generation,
                        )
                        if (stereoAudition) {
                            swapCandidate = stereoCandidate
                            auditionSuccess = true
                        }
                    }
                }
                if (!auditionSuccess) {
                    android.util.Log.w("MusicPlayer", "[STREAM UPGRADE] Audition failed for '${track.title}'; retaining active stream without interruption")
                    // Never cut audio for a failed probe: drop the bad
                    // rendition so a later retry doesn't reuse it.
                    runCatching { preparedStreams.remove(swapCandidate.cacheKey) }
                    runCatching { mediaCache.removeResource(swapCandidate.cacheKey) }
                    return@launch
                }

                currentCoroutineContext().ensureActive()
                if (generation != playRequestGeneration.get()) return@launch

                // Perform seamless swap on Main thread with cached bytes ready
                withContext(Dispatchers.Main.immediate) {
                    if (generation != playRequestGeneration.get()) return@withContext
                    if (!playerDelegate.isInitialized()) return@withContext
                    val currentIndex = player.currentMediaItemIndex
                    if (currentIndex !in 0 until player.mediaItemCount) return@withContext
                    val currentItem = player.getMediaItemAt(currentIndex)
                    if (currentItem.mediaId != expectedMediaId && currentItem.mediaId != track.mediaIdKey()) return@withContext

                    val dur = player.duration
                    val swapPos = player.currentPosition
                    if (dur > 0L && swapPos > dur - 10_000L) {
                        android.util.Log.d("MusicPlayer", "[STREAM UPGRADE] Near end of track (${swapPos}/${dur}ms), omitting swap")
                        return@withContext
                    }
                    if (isStreamSwapLocked()) {
                        android.util.Log.d("MusicPlayer", "[STREAM UPGRADE] DJ/crossfade lock became active; omitting source swap")
                        return@withContext
                    }
                    val playWhenReady = player.playWhenReady
                    val updatedMediaItem = track.toMediaItem(swapCandidate)

                    // Same song, same position, better source: mark so the
                    // transition callback doesn't treat it as a new track.
                    swappingMediaId = updatedMediaItem.mediaId
                    registerPreparedStream(swapCandidate)
                    stagePendingQuality(updatedMediaItem.mediaId, swapCandidate)
                    stagePendingQuality(track.mediaIdKey(), swapCandidate)
                    track.videoId?.let { stagePendingQuality(it, swapCandidate) }
                    replaceMediaItemPreservingShuffle(currentIndex, updatedMediaItem)
                    lastSeekTargetMs = swapPos
                    lastSeekAtElapsedMs = SystemClock.elapsedRealtime()
                    player.seekTo(currentIndex, swapPos)
                    player.prepare()
                    if (playWhenReady) {
                        player.play()
                    }

                    // Update quality pill and signal path quality teller immediately
                    publishResolvedQuality(swapCandidate, expectedMediaId = track.mediaIdKey())
                    applyDacRoutingFor(dacRateFor(swapCandidate), swapCandidate.audioCodec)
                    updateBitPerfectState()

                    logStreamEvent("stream-upgrade-swapped", swapCandidate, retry = 0)
                    android.util.Log.i(
                        "MusicPlayer",
                        "[STREAM UPGRADE] Seamlessly hot-swapped '${track.title}' to ${swapCandidate.audioCodec} (${swapCandidate.bitrateKbps}kbps, ${swapCandidate.samplingRateKHz}kHz) at ${swapPos}ms",
                    )
                }
            } catch (_: CancellationException) {
            } catch (e: Throwable) {
                android.util.Log.w("MusicPlayer", "[STREAM UPGRADE] Exception upgrading '${track.title}': ${e.message}")
            }
        }
    }

    private suspend fun auditionStream(
        track: PlayableTrack,
        upgraded: ResolvedStream,
        targetPositionMs: Long,
        expectedDurationMs: Long?,
        generation: Long = playRequestGeneration.get(),
    ): Boolean = withContext(Dispatchers.Main) {
        var auditionPlayer: ExoPlayer? = null
        try {
            val resolvingFactory = ResolvingDataSource.Factory(cacheDataSourceFactory) { dataSpec ->
                val stream = dataSpec.key?.let(preparedStreams::get)
                    ?: preparedStreams.values.firstOrNull { it.url == dataSpec.uri.toString() }
                if (stream != null) {
                    dataSpec.buildUpon()
                        .setKey(stream.cacheKey)
                        .build()
                        .withRequestHeaders(stream.requestHeaders)
                } else {
                    dataSpec
                }
            }
            // Same decode path as the active player: platform immersive
            // renderer ahead of software fallback so a spatial mix auditions
            // exactly as it would play. A bare factory without it fails
            // spatial manifests here while the main pipeline could play them.
            val renderersFactory = object : DefaultRenderersFactory(appContext) {
                override fun buildAudioRenderers(
                    context: Context,
                    extensionRendererMode: Int,
                    mediaCodecSelector: MediaCodecSelector,
                    enableDecoderFallback: Boolean,
                    audioSink: AudioSink,
                    eventHandler: Handler,
                    eventListener: AudioRendererEventListener,
                    out: ArrayList<Renderer>,
                ) {
                    val immersiveRenderer = object : MediaCodecAudioRenderer(
                        context,
                        mediaCodecSelector,
                        enableDecoderFallback,
                        eventHandler,
                        eventListener,
                        audioSink,
                    ) {
                        override fun supportsFormat(
                            mediaCodecSelector: MediaCodecSelector,
                            format: androidx.media3.common.Format,
                        ): Int {
                            val mime = format.sampleMimeType?.lowercase().orEmpty()
                            val codecs = format.codecs?.lowercase().orEmpty()
                            val containerMime = format.containerMimeType?.lowercase().orEmpty()
                            val combined = "$mime $codecs $containerMime"
                            val isImmersive = combined.contains("eac3") || combined.contains("ec-3") ||
                                combined.contains("ec+3") || combined.contains("ac-3") ||
                                combined.contains("ac3") || combined.contains("ac4") ||
                                combined.contains("mha1") || combined.contains("mhm1") ||
                                combined.contains("joc")
                            if (!isImmersive) {
                                return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
                            }
                            return super.supportsFormat(mediaCodecSelector, format)
                        }

                        // Force MediaCodec decoding to multichannel 5.1/7.1 PCM instead of compressed bitstream
                        override fun shouldUseBypass(format: androidx.media3.common.Format): Boolean {
                            return false
                        }
                    }
                    out.add(immersiveRenderer)
                    super.buildAudioRenderers(
                        context,
                        extensionRendererMode,
                        mediaCodecSelector,
                        enableDecoderFallback,
                        audioSink,
                        eventHandler,
                        eventListener,
                        out,
                    )
                }
            }.apply {
                setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                setEnableDecoderFallback(true)
                setMediaCodecSelector(accurateAudioMediaCodecSelector)
            }
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 15_000,
                    /* maxBufferMs = */ 15_000,
                    /* bufferForPlaybackMs = */ 1_500,
                    /* bufferForPlaybackAfterRebufferMs = */ 1_500,
                )
                .build()

            auditionPlayer = ExoPlayer.Builder(appContext, renderersFactory)
                .setMediaSourceFactory(
                    DefaultMediaSourceFactory(appContext, extractorsFactory).setDataSourceFactory(resolvingFactory)
                        .setDrmSessionManagerProvider { mediaItem ->
                            val stream = mediaItem.localConfiguration?.customCacheKey
                                ?.let(preparedStreams::get)
                            val descriptor = stream?.segmentedDrm
                            if (descriptor?.drm == null) DrmSessionManager.DRM_UNSUPPORTED
                            else moduleDrmFactory.sessionManagerFor(descriptor)
                        },
                )
                .setLoadControl(loadControl)
                .build().apply {
                    playWhenReady = false
                    volume = 0f
                }

            val testItem = track.toMediaItem(upgraded)
            auditionPlayer.setMediaItem(testItem)
            if (targetPositionMs > 0L) {
                auditionPlayer.seekTo(targetPositionMs)
            }
            auditionPlayer.prepare()

            val auditionStartMs = SystemClock.elapsedRealtime()
            while (currentCoroutineContext().isActive) {
                if (generation != playRequestGeneration.get()) return@withContext false
                if (SystemClock.elapsedRealtime() - auditionStartMs >= AUDITION_TIMEOUT_MS) {
                    android.util.Log.w("MusicPlayer", "[STREAM AUDITION] Timed out waiting for '${track.title}'")
                    return@withContext false
                }
                if (auditionPlayer.playerError != null) {
                    android.util.Log.w(
                        "MusicPlayer",
                        "[STREAM AUDITION] Stream failed: ${auditionPlayer.playerError?.errorCodeName}",
                    )
                    return@withContext false
                }
                if (auditionPlayer.playbackState == Player.STATE_ENDED) {
                    android.util.Log.w(
                        "MusicPlayer",
                        "[STREAM AUDITION] Stream ended prematurely",
                    )
                    return@withContext false
                }
                if (auditionPlayer.playbackState == Player.STATE_READY) {
                    val candidateDur = auditionPlayer.duration
                    if (expectedDurationMs != null && expectedDurationMs > 0L && candidateDur > 0L) {
                        if (kotlin.math.abs(candidateDur - expectedDurationMs) > UPGRADE_DURATION_TOLERANCE_SEC * 1_000L) {
                            android.util.Log.w(
                                "MusicPlayer",
                                "[STREAM AUDITION] Duration mismatch: expected ${expectedDurationMs}ms vs candidate ${candidateDur}ms",
                            )
                            return@withContext false
                        }
                    }
                    // Codec truth: a lossless claim arriving as lossy bytes, or
                    // a spatial claim arriving as plain stereo bytes, is a
                    // transcode/mislabeled rendition — reject before the swap.
                    val audioFormat = auditionPlayer.audioFormat
                    val decodedMime = runCatching { audioFormat?.sampleMimeType?.lowercase().orEmpty() }.getOrDefault("")
                    val containerMime = runCatching { audioFormat?.containerMimeType?.lowercase().orEmpty() }.getOrDefault("")
                    val codecs = runCatching { audioFormat?.codecs?.lowercase().orEmpty() }.getOrDefault("")
                    val combinedCodecInfo = "$decodedMime $containerMime $codecs"
                    if (decodedMime.isNotBlank() || codecs.isNotBlank()) {
                        val claimsSpatial = upgraded.audioCodec == "DOLBY ATMOS" || upgraded.audioCodec == "SPATIAL AUDIO"
                        val isSpatialMime = combinedCodecInfo.contains("eac3") || combinedCodecInfo.contains("ec-3") ||
                            combinedCodecInfo.contains("ec+3") || combinedCodecInfo.contains("ac-3") ||
                            combinedCodecInfo.contains("ac3") || combinedCodecInfo.contains("mha1") ||
                            combinedCodecInfo.contains("mhm1") || combinedCodecInfo.contains("joc") ||
                            combinedCodecInfo.contains("atmos") ||
                            (decodedMime == "audio/mp4" && (codecs.contains("ec") || codecs.isBlank()))
                        if (claimsSpatial && !isSpatialMime) {
                            android.util.Log.w(
                                "MusicPlayer",
                                "[STREAM AUDITION] Codec mismatch: claimed ${upgraded.audioCodec} but decoded mime=$decodedMime container=$containerMime codecs=$codecs",
                            )
                            return@withContext false
                        }
                        if (upgraded.isLossless) {
                            val isLossyMime = decodedMime.contains("opus") || decodedMime.contains("mp4a") ||
                                decodedMime.contains("aac") || decodedMime.contains("mp3") || decodedMime.contains("mpeg")
                            if (isLossyMime) {
                                android.util.Log.w(
                                    "MusicPlayer",
                                    "[STREAM AUDITION] Codec mismatch: claimed lossless but decoded $decodedMime",
                                )
                                return@withContext false
                            }
                        }
                    }
                    val currentLivePos = if (playerDelegate.isInitialized()) player.currentPosition else targetPositionMs
                    // Stale check: the live edge moved on or the track
                    // changed while auditioning; this candidate no longer
                    // matches the swap point.
                    if (generation != playRequestGeneration.get()) return@withContext false
                    val neededBuffer = currentLivePos + 4_000L
                    if (auditionPlayer.bufferedPosition >= neededBuffer || auditionPlayer.bufferedPercentage >= 100) {
                        android.util.Log.i(
                            "MusicPlayer",
                            "[STREAM AUDITION] Stream audition successful! Buffered through ${auditionPlayer.bufferedPosition}ms",
                        )
                        return@withContext true
                    }
                }
                delay(150L)
            }
            false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Throwable) {
            android.util.Log.w("MusicPlayer", "[STREAM AUDITION] Exception during audition: ${e.message}")
            false
        } finally {
            auditionPlayer?.let { p ->
                runCatching { p.release() }
            }
            if (currentCoroutineContext().isActive) delay(150L)
        }
    }

    /**
     * Explicit (honest) quality: a named format, or depth + rate that render
     * the resolution branch. Generic "AUDIO"/"LOCAL AUDIO"/blank with only a
     * measured bitrate is not explicit.
     */
    private fun isExplicitQuality(codec: String?, bitDepth: Int?, samplingRateKHz: Double?): Boolean {
        if (bitDepth != null && samplingRateKHz != null) return true
        val label = codec?.uppercase().orEmpty()
        return label.isNotBlank() && label != "AUDIO" && label != "LOCAL AUDIO"
    }

    private suspend fun resolveTrackAudioStreamWithRetry(
        track: PlayableTrack,
        videoId: String?,
        allowLossless: Boolean,
        losslessBudget: LosslessBudget = LosslessBudget.Interactive,
    ): ResolvedStream {
        acquireResolutionWakeLock()
        try {
            var lastFailure: Throwable? = null
            repeat(2) { attempt ->
                try {
                    return resolveTrackAudioStream(track, videoId, allowLossless, losslessBudget = losslessBudget)
                } catch (error: Throwable) {
                    if (error is CancellationException &&
                        error !is kotlinx.coroutines.TimeoutCancellationException
                    ) {
                        throw error
                    }
                    val failure = if (error is kotlinx.coroutines.TimeoutCancellationException) {
                        java.io.IOException("Timed out resolving audio", error)
                    } else {
                        error
                    }
                    lastFailure = failure
                    if (attempt == 0 && failure is java.io.IOException) {
                        delay(PLAYBACK_RETRY_BASE_DELAY_MS + Random.nextLong(PLAYBACK_RETRY_JITTER_MS + 1L))
                    } else {
                        throw failure
                    }
                }
            }
            throw lastFailure ?: java.io.IOException("Unable to resolve audio")
        } finally {
            releaseResolutionWakeLock()
        }
    }

    private fun rememberKnownDuration(key: String?, durationMs: Long?) {
        if (key.isNullOrBlank()) return
        val ms = durationMs?.takeIf { it > 0 } ?: return
        knownDurations[key] = ms
        if (knownDurations.size > MAX_KNOWN_DURATIONS) {
            val activeKeys = if (playerDelegate.isInitialized()) {
                runCatching {
                    (0 until player.mediaItemCount).flatMapTo(mutableSetOf()) {
                        val item = player.getMediaItemAt(it)
                        setOfNotNull(item.mediaId, item.localConfiguration?.customCacheKey)
                    }
                }.getOrDefault(emptySet())
            } else {
                emptySet()
            }
            knownDurations.keys.filterNot(activeKeys::contains)
                .take(knownDurations.size - MAX_KNOWN_DURATIONS)
                .forEach(knownDurations::remove)
        }
    }

    private fun rememberTrackDuration(track: PlayableTrack?, durationMs: Long?) {
        if (track == null) return
        val ms = durationMs?.takeIf { it > 0L } ?: track.durationMs?.takeIf { it > 0L } ?: return
        rememberKnownDuration(track.mediaIdKey(), ms)
        rememberKnownDuration(track.videoId, ms)
        rememberKnownDuration("${track.artist}|${track.title}".lowercase(), ms)
        rememberKnownDuration("${track.title}|${track.artist}".lowercase(), ms)
        rememberKnownDuration("query:${track.artist.lowercase()}|${track.title.lowercase()}", ms)
    }

    private fun findKnownDuration(track: PlayableTrack?): Long? {
        if (track == null) return null
        if (track.durationMs != null && track.durationMs > 0L) return track.durationMs
        return track.mediaIdKey().let(knownDurations::get)
            ?: track.videoId?.let(knownDurations::get)
            ?: "${track.artist}|${track.title}".lowercase().let(knownDurations::get)
            ?: "${track.title}|${track.artist}".lowercase().let(knownDurations::get)
            ?: "query:${track.artist.lowercase()}|${track.title.lowercase()}".let(knownDurations::get)
    }

    /**
     * Best-known duration for the item the player currently holds, applied
     * through [selectDuration] so a previous track's length can never be reused
     * as this one's denominator or crossfade timer.
     *
     * Returns 0 while nothing trustworthy is known, which is the honest answer:
     * a stream whose container has not parsed yet has no length, and the caller
     * shows no denominator rather than the outgoing track's. Reuse across
     * re-reads of the *same* item is still allowed, so a mid-track rebuffer
     * cannot freeze the progress bar at 0:00.
     */
    private fun effectiveDuration(
        playerDurationMs: Long,
        player: Player?,
        previousMs: Long,
    ): Long {
        val current = try {
            player?.currentMediaItem
        } catch (_: Exception) {
            null
        }
        val currentTrack = current?.toPlayableTrack() ?: _state.value.current
        if (playerDurationMs > 0) {
            rememberKnownDuration(current?.localConfiguration?.customCacheKey, playerDurationMs)
            rememberKnownDuration(current?.mediaId, playerDurationMs)
            rememberTrackDuration(currentTrack, playerDurationMs)
            durationOwnerMediaId = current?.mediaId
            return playerDurationMs
        }
        // Everything below is keyed to the item in hand, so it is trustworthy
        // even across a transition. `previousMs` deliberately is not: that is
        // whatever was published last, which after a track change describes a
        // different song entirely.
        val knownForCurrentItem = current?.localConfiguration?.customCacheKey?.let(knownDurations::get)
            ?: current?.mediaId?.let(knownDurations::get)
            ?: findKnownDuration(currentTrack)
            ?: current?.mediaMetadata?.extras?.getLong("durationMs")?.takeIf { it > 0L }
            ?: currentTrack?.durationMs?.takeIf { it > 0L }
            ?: current?.localConfiguration?.customCacheKey?.let(preparedStreams::get)?.durationMs
        return selectDuration(
            DurationRequest(
                playerMs = playerDurationMs,
                knownForCurrentItemMs = knownForCurrentItem?.coerceAtLeast(0L) ?: 0L,
                publishedMs = previousMs,
                publishedBelongsToCurrentItem = current?.mediaId != null &&
                    durationOwnerMediaId == current.mediaId,
            ),
        )
    }

    private fun findPreparedStreamFor(
        track: PlayableTrack,
        videoId: String?,
        bypassLossless: Boolean,
    ): ResolvedStream? {
        val matchVideoId = videoId ?: track.videoId
        val localKey = "${track.artist.trim().lowercase()}_${track.title.trim().lowercase()}"
        val losslessPrefix = "lossless:${track.mediaIdKey()}:"
        val activeStreams = preparedStreams.values.filterNot { it.isExpired() }
        // 1. Prefer offline / local downloads and lossless / Gateway streams before YouTube fallback
        activeStreams.firstOrNull { stream ->
            val cacheKey = stream.cacheKey
            ((cacheKey.startsWith("local:") || cacheKey.startsWith("offline:")) &&
                cacheKey.substringAfter(':') == localKey) ||
                (!bypassLossless && cacheKey.startsWith(losslessPrefix))
        }?.let { return it }
        // 2. Skip cached YouTube OPUS when Gateway is active and not bypassed so Gateway gets first shot
        if (currentGatewayEnabled() && !bypassLossless) return null
        return activeStreams.firstOrNull { stream ->
            matchVideoId != null && stream.youtubeCandidate?.videoId == matchVideoId
        }
    }

    private fun registerPreparedStream(stream: ResolvedStream) {
        preparedStreams.entries.removeIf { it.value.isExpired() }
        preparedStreams[stream.cacheKey] = stream
        val seedMs = stream.durationMs ?: stream.youtubeCandidate?.durationMs
            ?: _state.value.current?.durationMs ?: findKnownDuration(_state.value.current)
        rememberKnownDuration(stream.cacheKey, seedMs)
        rememberKnownDuration(stream.youtubeCandidate?.videoId, seedMs)
        rememberTrackDuration(_state.value.current, seedMs)
        if (preparedStreams.size <= MAX_PREPARED_STREAMS) return
        val activeKeys = if (playerDelegate.isInitialized()) {
            (0 until player.mediaItemCount).mapNotNullTo(mutableSetOf()) {
                player.getMediaItemAt(it).localConfiguration?.customCacheKey
            }
        } else {
            emptySet()
        }
        preparedStreams.keys
            .asSequence()
            .filterNot(activeKeys::contains)
            .take(preparedStreams.size - MAX_PREPARED_STREAMS)
            .forEach(preparedStreams::remove)
    }

    private fun logStreamEvent(
        stage: String,
        stream: ResolvedStream,
        retry: Int,
        httpStatus: Int? = null,
        error: Throwable? = null,
    ) {
        val candidate = stream.youtubeCandidate
        val expiryMs = stream.expiresAtEpochMs ?: candidate?.expiresAtEpochMs
        val expiry = when {
            expiryMs == null -> "unknown"
            expiryMs <= System.currentTimeMillis() -> "expired"
            else -> "fresh"
        }
        PlaybackDiagnostics.event(
            "Stream",
            "stage=$stage videoId=${candidate?.videoId.orEmpty()} " +
                "client=${candidate?.clientProfile ?: if (stream.isLossless) "LOSSLESS" else "unknown"} " +
                "itag=${candidate?.itag ?: -1} mime=${stream.mimeType} expiry=$expiry " +
                "retry=$retry http=${httpStatus ?: 0} error=${error?.javaClass?.simpleName.orEmpty()}",
        )
    }

    private fun logResolutionFailure(
        track: PlayableTrack,
        stage: String,
        retry: Int,
        error: Throwable,
    ) {
        PlaybackDiagnostics.event(
            "Stream",
            "stage=$stage videoId=${track.videoId.orEmpty()} client=unresolved itag=-1 " +
                "mime=unknown expiry=unknown retry=$retry http=${error.httpStatusCodeOrNull() ?: 0} " +
                "error=${error.javaClass.simpleName}",
        )
        android.util.Log.e(
            "MusicPlayer",
            "Playback stream failure at $stage (${error.javaClass.simpleName})",
        )
    }

    private fun ResolvedStream.isExpired(now: Long = System.currentTimeMillis()): Boolean =
        expiresAtEpochMs?.let { it - now <= RESOLVED_URL_EXPIRY_MARGIN_MS }
            ?: (youtubeCandidate?.expiresAtEpochMs?.let { it - now <= RESOLVED_URL_EXPIRY_MARGIN_MS } == true)

    /** Addon media URLs carry `exp` (ms epoch; far-future = never expires).
     *  Tolerates s-epoch in case a proxy ever rewrites the param. */
    private fun addonUrlExpiryMs(url: String): Long? {
        val raw = runCatching { Uri.parse(url).getQueryParameter("exp") }.getOrNull() ?: return null
        val num = raw.toLongOrNull()?.takeIf { it > 0L } ?: return null
        return if (num > 1_000_000_000_000L) num else num * 1_000L
    }

    private fun Throwable.httpStatusCodeOrNull(): Int? = causeChain()
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
        ?.responseCode

    /**
     * Rendition depth for the bytes actually playing. Handles every URL shape
     * this pipeline stores: base64 data URLs (pre-resolve), the MPD file we
     * wrote from them (file:// post-resolve), and raw XML. Network URLs
     * return null — never fetch here; the resolve path already measured them.
     */
    private fun renditionDepthFromStreamUrl(url: String): Int? {
        if (url.startsWith("data:application/dash+xml")) {
            return runCatching { LosslessMusicApi.manifestBitDepthOf(url) }.getOrNull()
        }
        if (url.trimStart().startsWith("<")) {
            return runCatching { LosslessMusicApi.manifestBitDepthOf(url) }.getOrNull()
        }
        val path = when {
            url.startsWith("file://") -> runCatching { Uri.parse(url).path }.getOrNull()
            url.startsWith("/") -> url
            else -> null
        } ?: return null
        return runCatching {
            val f = java.io.File(path)
            if (!f.exists() || f.length() <= 0L || f.length() > 256 * 1024L) return@runCatching null
            val head = ByteArray(32 * 1024)
            java.io.FileInputStream(f).use { ins ->
                val n = ins.read(head)
                if (n <= 0) return@runCatching null
                LosslessMusicApi.manifestBitDepthOf(String(head, 0, n, Charsets.UTF_8))
            }
        }.getOrNull()
    }

    private fun playbackRetryDelayMs(error: PlaybackException, retry: Int): Long {
        val status = error.httpStatusCodeOrNull()
        // 403 (expired/throttled googlevideo URL) benefits from a short
        // backoff so the fresh resolve + open isn't re-throttled instantly.
        val transientHttp = status == 403 || status == 408 || status == 429 || (status != null && status in 500..599)
        val transientNetwork = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        if (!transientHttp && !transientNetwork) return 0L
        val exponential = PLAYBACK_RETRY_BASE_DELAY_MS * (1L shl (retry - 1).coerceAtMost(3))
        return exponential + Random.nextLong(PLAYBACK_RETRY_JITTER_MS + 1L)
    }

    private fun isRetryablePlaybackFailure(error: PlaybackException): Boolean {
        if (isUnsupportedMediaFailure(error)) return true
        val status = error.httpStatusCodeOrNull()
        if (status == 401 || status == 403 || status == 404 || status == 410 ||
            status == 408 || status == 429 || (status != null && status in 500..599)
        ) return true
        return error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ||
            error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ||
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
    }

    /**
     * Auto-skip gate for playback errors. Mid-queue tracks that fail at
     * position 0 with a transient HTTP status (401/403 throttled or expired
     * signed URL, 408/429, 5xx) or a network/timeout blip must HOLD with
     * tap-to-retry instead of auto-advancing: otherwise one bad stretch
     * eats the queue 2-3s at a time ("buffers then skips"). Only
     * confirmed-unplayable, permanent decode/format errors, or 404/410
     * (gone) auto-skip — same as a track that already played audibly never
     * skipping.
     */
    private fun shouldAutoSkipForPlaybackError(
        error: PlaybackException,
        playedAudibly: Boolean,
        confirmedUnplayable: Boolean,
    ): Boolean {
        if (playedAudibly) return false
        if (confirmedUnplayable || isUnsupportedMediaFailure(error)) return true
        when (error.httpStatusCodeOrNull()) {
            404, 410 -> return true
            401, 403, 408, 429 -> return false
            in 500..599 -> return false
        }
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> false
            else -> !isRetryablePlaybackFailure(error)
        }
    }

    private fun publishLocalTrackQuality(track: PlayableTrack) {
        val url = track.playbackUrl ?: return
        val retriever = android.media.MediaMetadataRetriever()
        try {
            if (url.startsWith("content://")) {
                retriever.setDataSource(appContext, Uri.parse(url))
            } else {
                retriever.setDataSource(url.removePrefix("file://"))
            }
            val mime = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.lowercase().orEmpty()
            val bitrateStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)
            val bitrateKbps = bitrateStr?.toIntOrNull()?.let { it / 1000 }
            val sampleRateStr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
            } else null
            val sampleRateKHz = sampleRateStr?.toDoubleOrNull()?.let { it / 1000.0 }
            val bitDepthStr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)
            } else null
            val bitDepth = bitDepthStr?.toIntOrNull()

            val isFlac = mime.contains("flac") || url.endsWith(".flac", ignoreCase = true)
            val isM4a = mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") || url.endsWith(".m4a", ignoreCase = true)
            val isOpus = mime.contains("opus") || mime.contains("ogg") || url.endsWith(".opus", ignoreCase = true)
            val isMp3 = mime.contains("mp3") || mime.contains("mpeg") || url.endsWith(".mp3", ignoreCase = true)

            // Retriever values are measured container facts (STREAMINFO),
            // not backend hearsay: a present 16 beside 96kHz is a genuine
            // 16/96 file — trust it. When the retriever omits depth/rate
            // (pre-S APIs, several OEMs/files), the FLAC header itself is
            // read instead — same STREAMINFO facts, working on every device.
            // Only a truly unreadable header stays unknown, never a guessed
            // 16 or 44.1.
            var effectiveBitDepth = bitDepth?.takeIf { it > 0 }
            var effectiveRateKHz = sampleRateKHz
            if (isFlac && (effectiveBitDepth == null || effectiveRateKHz == null)) {
                runCatching {
                    val header: FlacStreamInfo? = if (url.startsWith("content://")) {
                        appContext.contentResolver.openInputStream(Uri.parse(url))?.use { readFlacStreamInfo(it) }
                    } else {
                        java.io.File(url.removePrefix("file://")).takeIf { it.isFile && it.canRead() }
                            ?.inputStream()?.use { readFlacStreamInfo(it) }
                    }
                    if (header != null) {
                        if (effectiveBitDepth == null) effectiveBitDepth = header.bitDepth?.takeIf { it > 0 }
                        if (effectiveRateKHz == null) header.sampleRateHz?.takeIf { it > 0 }?.let { effectiveRateKHz = it / 1000.0 }
                    }
                }
            }

            val codec = when {
                isFlac && effectiveBitDepth != null && effectiveRateKHz != null && effectiveRateKHz > 0.0 ->
                    "$effectiveBitDepth/${formatSampleRateKHz(effectiveRateKHz)}kHz"
                isFlac && ((effectiveBitDepth ?: 0) > 16 || (effectiveRateKHz ?: 0.0) > 48.0) -> "HI-RES FLAC"
                isFlac -> "FLAC"
                isM4a -> "AAC"
                isOpus -> "OPUS"
                isMp3 -> "MP3"
                else -> "LOCAL AUDIO"
            }

            val expectedKey = track.mediaIdKey()
            var applied = false
            _state.update {
                if (it.current?.mediaIdKey() != expectedKey) return@update it
                applied = true
                it.copy(
                    audioCodec = codec,
                    bitrateKbps = bitrateKbps,
                    bitDepth = effectiveBitDepth,
                    samplingRateKHz = effectiveRateKHz,
                    // FLAC is lossless at every bit depth. Requiring >16 here
                    // marked CD-quality (16/44.1) FLAC — and any FLAC whose
                    // container omits BITS_PER_SAMPLE — as lossy, which pushed
                    // qualityLabel onto the kbps branch ("FLAC 1324 kbps")
                    // instead of showing the bit depth / sample rate.
                    isLossless = isFlac,
                )
            }
            if (applied) {
                onMain {
                    applyDacRoutingFor(currentSourceRateHz())
                }
                updateBitPerfectState()
            }
        } catch (_: Exception) {
            // Retriever unreadable (scoped-storage race, odd container):
            // badge from the file extension so the pill never falls back
            // to a bare "AUDIO" with no provenance.
            val lower = url.lowercase()
            val fallbackCodec = when {
                lower.endsWith(".flac") -> "FLAC"
                lower.endsWith(".m4a") || lower.endsWith(".mp4") || lower.endsWith(".aac") -> "AAC"
                lower.endsWith(".opus") || lower.endsWith(".ogg") -> "OPUS"
                lower.endsWith(".mp3") -> "MP3"
                lower.endsWith(".wav") -> "WAV"
                else -> "AUDIO"
            }
            val expectedKey = track.mediaIdKey()
            var fallbackApplied = false
            _state.update {
                if (it.current?.mediaIdKey() != expectedKey) return@update it
                fallbackApplied = true
                it.copy(
                    audioCodec = fallbackCodec,
                    // Unknown, not 16/44.1: asserting depths/rates for an
                    // unreadable file is exactly the false-tag bug.
                    bitDepth = null,
                    samplingRateKHz = null,
                    isLossless = fallbackCodec == "FLAC",
                )
            }
            if (fallbackApplied) {
                onMain {
                    applyDacRoutingFor(currentSourceRateHz())
                }
                updateBitPerfectState()
            }
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun ensureForegroundService() {
        val intent = PlaybackRequests.create(appContext)
        // Background-start restrictions (Android 12+) can reject this when
        // playback is triggered from widget/tile paths — that must never take
        // the app down; playback simply continues without foreground priority.
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) appContext.startForegroundService(intent)
            else appContext.startService(intent)
        }.onFailure {
            android.util.Log.w("MusicPlayer", "Foreground service start rejected", it)
        }
    }

    private fun restorePlaybackSession(): Boolean {
        val raw = playbackPreferences.getString(PLAYBACK_SESSION_KEY, null) ?: return false
        val session = runCatching {
            persistenceJson.decodeFromString<PersistedPlaybackSession>(raw)
        }.getOrElse {
            clearPersistedPlaybackSession()
            return false
        }
        val restoredQueue = session.queue
            .filter { it.title.isNotBlank() && it.artist.isNotBlank() }
            .map {
                val isLocal = it.playbackUrl?.let { url ->
                    url.startsWith("/") || url.startsWith("content://") || url.startsWith("file://")
                } == true
                if (isLocal) it else it.copy(playbackUrl = null, playbackMimeType = null)
            }
        if (restoredQueue.isEmpty()) {
            clearPersistedPlaybackSession()
            return false
        }
        val restoredIndex = session.currentIndex.coerceIn(restoredQueue.indices)
        discoverQueueActive = session.isEndlessQueue && session.sourceLabel == "Discover"
        radioQueueActive = session.isEndlessQueue && session.sourceLabel != "Discover"
        val restoredDuration = session.durationMs.takeIf { it > 0L }
            ?: restoredQueue[restoredIndex].durationMs
            ?: findKnownDuration(restoredQueue[restoredIndex])
            ?: 0L
        _state.value = MusicPlayerState(
            current = restoredQueue[restoredIndex],
            queue = restoredQueue,
            currentIndex = restoredIndex,
            sourceLabel = session.sourceLabel,
            isEndlessQueue = session.isEndlessQueue,
            positionMs = session.positionMs.coerceAtLeast(0),
            durationMs = restoredDuration,
            shuffleEnabled = session.shuffleEnabled,
            repeatMode = session.repeatMode,
            speed = session.speed,
            pitch = session.pitch,
        )
        durationOwnerMediaId = restoredQueue[restoredIndex].mediaIdKey()
        val restoredTrack = restoredQueue[restoredIndex]
        val restoredKey = restoredTrack.mediaIdKey()
        playheadKey = restoredKey
        playheadPosMs = session.positionMs.coerceAtLeast(0)
        playheadWallMs = SystemClock.elapsedRealtime()
        playheadMoving = false
        pendingRestoredSession = session.copy(
            queue = restoredQueue,
            currentIndex = restoredIndex,
        )
        return true
    }

    private fun isExplicitlyUnplayableFailure(error: Throwable): Boolean =
        error.causeChain().filterIsInstance<java.io.IOException>().firstOrNull() is ConfirmedUnplayableMediaException

    private fun isUnsupportedMediaFailure(error: Throwable): Boolean =
        error.causeChain().filterIsInstance<PlaybackException>().any {
            it.errorCode in PERMANENT_PLAYBACK_ERROR_CODES
        }

    private fun Throwable.causeChain(): Sequence<Throwable> =
        generateSequence(this) { it.cause }.take(12)

    private fun persistPlaybackSession() {
        val snapshot = _state.value
        val sourceQueue = snapshot.queue.ifEmpty {
            snapshot.current?.let(::listOf).orEmpty()
        }
        if (sourceQueue.isEmpty()) {
            clearPersistedPlaybackSession()
            return
        }
        val sourceIndex = snapshot.currentIndex.coerceIn(sourceQueue.indices)
        val startIndex = (sourceIndex - RESTORED_PREVIOUS_TRACKS).coerceAtLeast(0)
        val endIndex = minOf(sourceQueue.size, startIndex + MAX_PERSISTED_QUEUE_SIZE)
        val persistedQueue = sourceQueue.subList(startIndex, endIndex).map {
            val isLocal = it.playbackUrl?.let { url ->
                url.startsWith("/") || url.startsWith("content://") || url.startsWith("file://")
            } == true
            if (isLocal) it else it.copy(playbackUrl = null, playbackMimeType = null)
        }
        val persistedIndex = sourceIndex - startIndex
        val signature = buildString {
            append(persistedQueue.size).append('|')
            append(persistedIndex).append('|')
            append(persistedQueue[persistedIndex].queueKey()).append('|')
            append(snapshot.positionMs / POSITION_PERSIST_INTERVAL_MS).append('|')
            append(snapshot.sourceLabel).append('|')
            append(snapshot.isEndlessQueue).append('|')
            append(snapshot.shuffleEnabled).append('|')
            append(snapshot.repeatMode).append('|')
            append(snapshot.speed)
        }
        if (signature == lastPersistedSignature) return
        val currentDuration = snapshot.durationMs.takeIf { it > 0L }
            ?: snapshot.current?.durationMs
            ?: 0L
        val session = PersistedPlaybackSession(
            queue = persistedQueue,
            currentIndex = persistedIndex,
            positionMs = snapshot.positionMs.coerceAtLeast(0),
            sourceLabel = snapshot.sourceLabel,
            isEndlessQueue = snapshot.isEndlessQueue,
            shuffleEnabled = snapshot.shuffleEnabled,
            repeatMode = snapshot.repeatMode,
            speed = snapshot.speed,
            pitch = snapshot.pitch,
            durationMs = currentDuration,
        )
        lastPersistedSignature = signature
        val generation = ++persistenceGeneration
        playbackPersistenceJob?.cancel()
        playbackPersistenceJob = applicationScope.launch(Dispatchers.IO) {
            val encoded = runCatching { persistenceJson.encodeToString(session) }.getOrNull()
                ?: return@launch
            synchronized(playbackPersistenceLock) {
                if (generation == persistenceGeneration) {
                    playbackPreferences.edit().putString(PLAYBACK_SESSION_KEY, encoded).apply()
                }
            }
        }
    }

    private fun clearPersistedPlaybackSession() {
        pendingRestoredSession = null
        persistenceGeneration++
        playbackPersistenceJob?.cancel()
        playbackPersistenceJob = null
        lastPersistedSignature = ""
        synchronized(playbackPersistenceLock) {
            playbackPreferences.edit().remove(PLAYBACK_SESSION_KEY).apply()
        }
    }


    @MainThread
    private fun refresh(player: Player) {
        if (isCasting) return
        val previous = _state.value
        val selectedMediaId = previous.current?.mediaIdKey()
        val selectionIsResolving = selectedMediaId != null &&
            resolvingMediaIds[selectedMediaId] == playRequestGeneration.get()
        if ((selectionIsResolving || unavailableSkipJob?.isActive == true) &&
            (player.currentMediaItemIndex != previous.currentIndex || !isCurrentMediaMatch(player, previous.current))
        ) return
        val queue = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toPlayableTrack() }
        val current = player.currentMediaItem?.toPlayableTrack()
        if (queue.isEmpty() && current == null && previous.current != null) {
            // ExoPlayer briefly reports an empty timeline while a selected
            // track is being resolved. Keep the logical queue available for
            // transport controls until the new timeline is installed.
            return
        }
        if (exclusiveUsbOutput.isActive()) {
            exclusiveUsbOutput.setPaused(!player.playWhenReady)
        }
        val sameTrack = current?.let { it.title == previous.current?.title && it.artist == previous.current?.artist } == true ||
            (current?.videoId != null && current.videoId == previous.current?.videoId)
        val rawBuffering = player.playWhenReady && (
            player.playbackState == Player.STATE_BUFFERING ||
                (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0)
            )
        // Screen-off continuity: while the selected track is under explicit
        // lossless-first resolution, ExoPlayer reports not-playing (loader
        // blocked in runBlocking) and refresh() would downgrade the state —
        // releasing the service wake/wifi locks mid-resolve so a locked
        // screen stalls until unlock. Preserve the intended playing state.
        val rawPlaying = player.isPlaying
        val isBuffering = player.playWhenReady && (rawBuffering || (selectionIsResolving && previous.isBuffering))
        val isPlayingState = rawPlaying || (player.playWhenReady && selectionIsResolving && previous.isPlaying)
        // Never zero out a known duration when ExoPlayer briefly reports
        // TIME_UNSET (buffering / container not parsed yet): that reset froze
        // the bar at 0:00 and disabled seeking until the next event.
        val dur = effectiveDuration(player.duration, player, previous.durationMs)
        val currentMediaMatch = isCurrentMediaMatch(player, previous.current) || player.isPlaying
        val pos = if (!exclusiveUsbOutput.isActive() && player.playbackState != Player.STATE_IDLE && currentMediaMatch) {
            settleSeekPosition(player.currentPosition.coerceAtLeast(0L)).let { raw ->
                if (previous.positionMs == 0L && player.playbackState == Player.STATE_BUFFERING && raw > 1_500L) 0L else raw
            }
        } else {
            previous.positionMs
        }
        val hasExplicitPrevious = sameTrack && isExplicitQuality(previous.audioCodec, previous.bitDepth, previous.samplingRateKHz)
        val streamForCurrent = if (!hasExplicitPrevious) {
            player.currentMediaItem?.localConfiguration?.customCacheKey?.let(preparedStreams::get)
                ?: preparedStreams.values.firstOrNull { it.url == player.currentMediaItem?.localConfiguration?.uri?.toString() }
                ?: current?.let { findPreparedStreamFor(it, it.videoId, it.mediaIdKey() in losslessBypassMediaIds) }
        } else null

        val autoMixEng = nativeAutoMixEngine.get()
        val blendInProgress = automixEnabled && outgoingPlayer != null
        val mixState = if (blendInProgress) AutoMixState.FADING_AUTO else if (autoMixEng.isAvailable) autoMixEng.state else AutoMixState.IDLE
        val isMixActive = mixState != AutoMixState.IDLE
        val rawMixProgress = if (blendInProgress) previous.autoMixProgress else 0f
        val mixProgress = if (rawMixProgress.isFinite()) rawMixProgress.coerceIn(0f, 1f) else 0f
        val mixBpm = activeMixDecision?.bpmA?.takeIf { isMixActive && it.isFinite() && it > 0f }
        val djStatus = currentAutoDJStatusString()
        val decisionSnapshot = if (automixEnabled) activeMixDecision else null

        _state.value = MusicPlayerState(
            current = current,
            queue = queue,
            currentIndex = player.currentMediaItemIndex.takeIf { player.mediaItemCount > 0 } ?: -1,
            sourceLabel = previous.sourceLabel,
            isEndlessQueue = discoverQueueActive || radioQueueActive,
            isPlaying = isPlayingState,
            isBuffering = isBuffering,
            positionMs = pos,
            bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0),
            durationMs = dur,
            shuffleEnabled = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            speed = player.playbackParameters.speed,
            pitch = player.playbackParameters.pitch,
            bitrateKbps = previous.bitrateKbps.takeIf { hasExplicitPrevious } ?: streamForCurrent?.bitrateKbps,
            audioCodec = previous.audioCodec.takeIf { hasExplicitPrevious } ?: streamForCurrent?.audioCodec,
            isLossless = (previous.isLossless && sameTrack) || (streamForCurrent?.isLossless == true),
            bitDepth = previous.bitDepth.takeIf { hasExplicitPrevious } ?: streamForCurrent?.bitDepth,
            samplingRateKHz = previous.samplingRateKHz.takeIf { hasExplicitPrevious } ?: streamForCurrent?.samplingRateKHz,
            sleepTimerRemainingMs = sleepTimerDeadlineMs?.minus(SystemClock.elapsedRealtime())?.coerceAtLeast(0),
            isAutoMixActive = isMixActive,
            isAutoMixEnabled = automixEnabled,
            autoMixBars = automixBars,
            autoMixState = mixState,
            autoMixProgress = mixProgress,
            autoMixBpm = mixBpm,
            autoMixPlanLabel = decisionSnapshot?.description,
            autoMixPreview = previous.autoMixPreview.takeIf { automixEnabled && (blendInProgress || sameTrack) },
            manualMixPending = manualMixTarget != null,
            isMixRecovering = previous.isMixRecovering && sameTrack && automixEnabled,
            autoMixKeyPair = decisionSnapshot?.keyPair,
            autoMixVocalSafe = decisionSnapshot?.vocalSafe ?: true,
            isAutoDJActive = autoDJController.get().isEnabled,
            autoDJStatus = djStatus,
            error = if (isPlayingState) null else previous.error,
        )
        if (queue.size != previous.queue.size) {
            runCatching { autoDJController.get().onQueueChanged() }
        }
        persistPlaybackSession()
        updateSignalPath()
    }

    companion object {
        /**
         * Fallback target when the DAC descriptor lacks the source rate.
         * Resamples to a clock rate supported by the DAC (including 48kHz, 96kHz, etc.)
         * so playback continues flawlessly without the DAC going silent on clock mismatch.
         * Priority:
         * 1. Same-family integer divisor (e.g. 88.2 -> 44.1, 192 -> 96).
         * 2. Same-family integer multiple (e.g. 44.1 -> 88.2, 48 -> 96).
         * 3. Same clock family (44.1k or 48k family), closest to source rate.
         * 4. Closest supported rate overall (e.g. 44.1k -> 48kHz).
         * Returns null only if the source rate is already supported natively,
         * or if supportedHz is empty / sourceHz invalid.
         */
        fun selectExclusiveRateFallback(sourceHz: Int?, supportedHz: List<Int>): Int? {
            val src = sourceHz?.takeIf { it > 0 } ?: return null
            val supported = supportedHz.filter { it > 0 }.toSet()
            if (supported.isEmpty() || src in supported) return null

            // When a DAC lacks a high-rate 44.1 kHz crystal (88.2 / 176.4 / 352.8 / 705.6 kHz),
            // prefer its native 48 kHz-family hardware crystal (96 / 192 / 384 / 48 kHz) where
            // USB High-Speed 125us microframes have exact integer frame counts (12 / 24 / 48 / 6).
            if (src > 44100 && src % 44100 == 0) {
                val family48 = supported.filter { it % 48000 == 0 }
                if (family48.isNotEmpty()) {
                    val hiRes48 = family48.filter { it >= src }.minOrNull()
                        ?: family48.maxOrNull()
                    if (hiRes48 != null) return hiRes48
                }
            }

            // 1. Same-family integer divisor (e.g. 192 -> 96 or 48)
            val divisors = supported.filter { it < src && src % it == 0 }
            divisors.maxOrNull()?.let { return it }

            // 2. Same-family integer multiple (e.g. 44.1 -> 88.2, 48 -> 96)
            val multiples = supported.filter { it > src && it % src == 0 }
            multiples.minOrNull()?.let { return it }

            // 3. Same clock family (44.1k family vs 48k family), closest to source
            val is441Family = (src % 44100 == 0)
            val is48Family = (src % 48000 == 0)
            val sameFamily = supported.filter {
                (is441Family && it % 44100 == 0) || (is48Family && it % 48000 == 0)
            }
            sameFamily.minByOrNull { kotlin.math.abs(it - src) }?.let { return it }

            // 4. Closest supported rate overall (e.g. 44.1k -> 48kHz)
            return supported.minByOrNull { kotlin.math.abs(it - src) }
        }

        const val AUDITION_TIMEOUT_MS = 25_000L
        const val YOUTUBE_PROMOTE_BUDGET_MS = 12_000L
        const val MISSING_ARTIST_METADATA_TIMEOUT_MS = 220L
        const val LOCAL_STREAM_WAIT_MS = 40L
        const val LOSSLESS_HARD_CAP_MS = 1_000L
        const val POST_YOUTUBE_LOSSLESS_GRACE_MS = 180L
        const val UNBOUNDED_LOSSLESS_TIMEOUT_MS = 8_000L
        /** Total cap for one YouTube fallback chain from fork, covering the
         *  promote wait plus every stacked re-resolve. Normal resolves take
         *  seconds; past this the track fails fast instead of spinning. */
        const val YT_RESOLVE_TOTAL_TIMEOUT_MS = 30_000L
        const val DISCOVER_QUEUE_BATCH_SIZE = 16
        const val DISCOVER_QUEUE_REFILL_THRESHOLD = 8
        const val RADIO_QUEUE_BATCH_SIZE = 35
        const val RADIO_QUEUE_REFILL_THRESHOLD = 14
        const val POSITION_PERSIST_INTERVAL_MS = 5_000L
        const val MAX_PERSISTED_QUEUE_SIZE = 200
        const val RESTORED_PREVIOUS_TRACKS = 50
        const val PLAYBACK_PREFERENCES_NAME = "neonsong_playback_session"
        const val PLAYBACK_SESSION_KEY = "active_session"
        /** Persisted Bit-Perfect volume session (survives process restarts). */
        const val KEY_VOLUME_MANAGED = "bitperfect_volume_managed"
        const val KEY_VOLUME_SAVED = "bitperfect_volume_saved"
        /** Ticker-driven session persistence cadence (explicit state changes persist immediately). */
        const val TICKER_PERSIST_INTERVAL_MS = 2_000L
        /** Masks pre-seek position reads with the seek target while ExoPlayer lands. */
        const val SEEK_SETTLE_WINDOW_MS = 400L
        /** Signal-path report + stream-health sampling cadence while playing. */
        const val SIGNAL_PATH_TICK_MS = 1_000L
        const val MAX_PLAYBACK_RETRIES = 3
        /** Consecutive failures for the same mediaId before auto-advance is
         *  allowed. First transient failure holds with tap-to-retry so a
         *  slow first OPUS resolve never looks like a 1-2s play-then-skip.
         *  Proven-dead (confirmed-unplayable / unsupported) still skips at once. */
        const val MIN_UNAVAILABLE_ATTEMPTS_BEFORE_SKIP = 2
        /** A failure at/after this position means the track audibly played,
         *  so it must hold with tap-to-retry instead of auto-skipping. */
        const val MIN_AUDIBLE_PLAYBACK_MS = 1_000L
        /** Tail window where a pinned READY+playWhenReady state counts as a
         *  missed natural advance and triggers the lossless-first watchdog. */
        const val END_OF_TRACK_STALL_THRESHOLD_MS = 750L
        /** Grace before a tail-parked window (pos pinned at the duration
         *  with playWhenReady, no ENDED) is force-advanced. Well above
         *  gapless handoffs (ms) and resolve hiccups, far below "stuck
         *  at -0:00 forever". */
        const val TAIL_PIN_TIMEOUT_MS = 5_000L
        /** Debounce so STATE_ENDED + ticker watchdog can't churn generations. */
        const val AUTO_ADVANCE_DEBOUNCE_MS = 3_000L
        /** Buffered lead kept for the crossfade standby: the next track is
         *  resolved and prepared this far ahead of the fade window, so the
         *  hand-off only ever has to wait for STATE_READY. */
        const val CROSSFADE_ARM_LEAD_MS = 10_000L
        /** Extra headroom on top of [CROSSFADE_ARM_LEAD_MS] for re-requesting a
         *  next-track stream whose signed URL is dead or inside the expiry
         *  margin. Provider modules / addons mint short-TTL FLAC URLs, so a
         *  resolve started at track start reads expired by the time the window
         *  opens; re-requesting at the window edge left no time to prepare and
         *  turned every such fade into a hard cut. */
        const val CROSSFADE_PREP_REFRESH_LEAD_MS = 30_000L
        /** Rate limit for the per-tick crossfade decision log. */
        const val CROSSFADE_LOG_THROTTLE_MS = 5_000L
        /** Minimum gap between next-track resolve kicks for the same item. */
        const val CROSSFADE_RESOLVE_RETRY_MS = 8_000L
        /** DJ mode resolves quality upgrades early and freezes swaps for the final 35s. */
        const val AUTO_DJ_STREAM_SWAP_LOCK_MS = 35_000L
        const val CROSSFADE_STREAM_SWAP_LOCK_MS = 15_000L
        /** Briefly wait for a stale-but-armed standby before starting the queue item directly. */
        const val AUTO_DJ_STANDBY_GRACE_MS = 300L
        /** Poll cadence used while the downloader yields to an armed standby. */
        const val CURRENT_TRACK_CACHE_STANDBY_YIELD_MS = 500L
        /** UI-playing but ExoPlayer frozen (pos + buffer) this long means a
         *  silent window, not slow loading — legit rebuffers advance the
         *  buffer and reset the clock. Well above normal hitches, far below
         *  a full silent track. */
        const val RENDER_STALL_TIMEOUT_MS = 8_000L
        /** Rendering with an advancing position yet no active music stream
         *  this long means gated output, not a startup gap (those last a
         *  second or two). User-muted-to-zero still counts as active, so
         *  this never fires on a deliberately silent phone. */
        const val INAUDIBLE_TIMEOUT_MS = 10_000L
        /** Renderer-reset, then re-resolve. Beyond that the error/unavailable
         *  machinery owns the window — never loop recovery forever. */
        const val MAX_SILENT_RECOVERIES = 2
        const val PLAYBACK_RETRY_BASE_DELAY_MS = 100L
        const val PLAYBACK_RETRY_JITTER_MS = 50L
        const val PLAYBACK_RETRY_INTERACTIVE_JITTER_MS = 25L
        const val MEDIA_STREAM_CACHE_BYTES = 256L * 1024 * 1024
        const val NEXT_TRACK_PREFETCH_BYTES = 2L * 1024 * 1024
        const val NEXT_TRACK_PREFETCH_DELAY_MS = 200L
        /** Delayed start keeps current-track caching off the startup path. */
        const val CURRENT_TRACK_CACHE_START_DELAY_MS = 4_000L
        /** Bounded windows: progressive ahead-cache, never a full predownload. */
        const val CURRENT_TRACK_CACHE_CHUNK_BYTES = 2L * 1024 * 1024
        const val CURRENT_TRACK_CACHE_CHUNK_DELAY_MS = 400L
        /** Safety cap so one hi-res FLAC cannot fill the whole stream cache. */
        const val CURRENT_TRACK_CACHE_MAX_BYTES = 96L * 1024 * 1024
        const val CURRENT_TRACK_CACHE_MAX_SKIP_WINDOWS = 64
        const val MAX_PREPARED_STREAMS = 256
        const val MAX_KNOWN_DURATIONS = 512
        /** Cap for the explicit shuffle-Previous listening history. */
        const val MAX_PLAY_HISTORY = 100
        const val RESOLVED_URL_EXPIRY_MARGIN_MS = 2 * 60 * 1000L
        /** Offline license renewal attempt before giving up to streaming. */
        const val OFFLINE_LICENSE_RENEW_TIMEOUT_MS = 8_000L
        val PERMANENT_PLAYBACK_ERROR_CODES = setOf(
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        )
        val SLEEP_TIMER_MINUTES = intArrayOf(0, 15, 30, 60)

        private val DISALLOWED_RADIO_KEYWORDS = listOf(
            "mashup", "mash up", "mash-up", "jukebox", "juke box",
            "mega mix", "megamix", "non stop", "nonstop", "non-stop",
            "all songs", "top songs", "audio jukebox", "full album", "full songs", "compilation",
            "slowed + reverb", "slowed and reverb", "slowed reverb", "slowed & reverb",
            "bass boosted", "8d audio", "karaoke", "ringtone", "instrumental",
            "1 hour", "10 hour", "10 hours", "extended mix",
            "nightcore", "clean version", "sped up", "speed up",
            "soundtrack compilation", "reaction",
        )
        private val CORE_TITLE_BRACKET_REGEX = Regex(
            """[\(\[\{](?:feat\.?|featuring|with|remix|acoustic|live|unplugged|radio edit|radio mix|club mix|extended|version|ver\.|remaster|remastered|deluxe|anniversary|lo-?fi|slowed|reverb|sped up|speed up|karaoke|instrumental|cover|reprise|clean|explicit|bonus|official|audio|video|lyrics?|visualizer|original mix|mix)[^\)\]\}]*[\)\]\}]""",
            RegexOption.IGNORE_CASE,
        )
        private val CORE_TITLE_GENERAL_BRACKET_REGEX = Regex(
            """[\(\[\{][^\)\]\}]*(?:live|edit|mix|version|remaster|\d{4})[^\)\]\}]*[\)\]\}]""",
            RegexOption.IGNORE_CASE,
        )
        private val CORE_TITLE_HYPHEN_REGEX = Regex(
            """\s*[-–—|/]\s*(?:feat\.?|remix|acoustic|live|unplugged|radio edit|extended|version|remaster.*|deluxe.*|lo-?fi.*|slowed.*|reverb.*|sped up.*|karaoke|instrumental|cover.*|reprise|bonus.*|official.*).*$""",
            RegexOption.IGNORE_CASE,
        )
        private val CORE_ARTIST_PRIMARY_REGEX = Regex(
            """^(.*?)(?:\s+(?:feat\.?|ft\.?|featuring|with|&|,|/)\s+.*)$""",
            RegexOption.IGNORE_CASE,
        )
        private val NON_ALNUM_SPACE_REGEX = Regex("""[^\p{L}\p{N}\p{M}\s]""")
        private val MULTI_SPACE_REGEX = Regex("""\s+""")
        private val CLEAN_TRACK_TITLE_BRACKET_REGEX = Regex(
            """(?i)\s*[\(\[](feat\.|ft\.|official\s*(music)?\s*video|audio|lyrics|remastered?|hd|4k|visualizer)[^\)\]]*[\)\]]""",
        )
        private val CLEAN_TRACK_TITLE_HYPHEN_REGEX = Regex(
            """(?i)\s*-\s*(official\s*(music)?\s*video|audio|lyrics|remastered?).*""",
        )
        private val CLEAN_TRACK_ARTIST_SPLIT_REGEX = Regex("""(?i)\s*(,|&|feat\.|ft\.|/|with)\s*""")
        private val UNSAFE_FILENAME_REGEX = Regex("""[\\/:*?"<>|]""")
    }
}
