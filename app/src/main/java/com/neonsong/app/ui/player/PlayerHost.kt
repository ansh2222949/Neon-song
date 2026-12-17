@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
)

package com.neonsong.app.ui.player

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.drawable.Icon as AndroidIcon
import android.os.Build
import android.util.Rational
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.drawOutline
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.local.CanvasStyle
import com.neonsong.app.data.local.PlayerFaceStyle
import com.neonsong.app.data.lyrics.LyricsRepository
import com.neonsong.app.data.lyrics.LyricsResult
import com.neonsong.app.data.lyrics.LyricsTranslationService
import com.neonsong.app.data.lyrics.LyricsTranslationUiState
import com.neonsong.app.data.playlist.LIKED_SONGS_MODE
import com.neonsong.app.data.playlist.PlaylistRepository
import com.neonsong.app.data.playlist.SavedPlaylist
import com.neonsong.app.features.lyrics.LyricsUiState
import com.neonsong.app.features.player.domain.FullPlayerTab
import com.neonsong.app.features.player.domain.toGeneratedTrack
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.playback.resolve.MetadataLog
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.rememberLayerBackdrop
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

typealias FullPlayerTab = com.neonsong.app.features.player.domain.FullPlayerTab

private const val ACTION_PIP_CONTROL = "com.neonsong.app.ACTION_PIP_CONTROL"
private const val EXTRA_PIP_CMD = "pip_cmd"
private const val PIP_CMD_PREV = 1
private const val PIP_CMD_PLAY_PAUSE = 2
private const val PIP_CMD_NEXT = 3

val LocalMusicPlayer = staticCompositionLocalOf<MusicPlayer> {
    error("MusicPlayer is only available inside PlayerHost")
}

val LocalAddToPlaylist = staticCompositionLocalOf<(PlayableTrack) -> Unit> {
    error("Add-to-playlist is only available inside PlayerHost")
}

val LocalMiniPlayerScrollClearance = staticCompositionLocalOf { 0.dp }

internal fun Context.findActivity(): Activity? =
    generateSequence(this) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>()
        .firstOrNull()

/**
 * Tracks whether the Activity is currently in Picture-in-Picture (PiP) mode
 * and registers live RemoteAction controls (Previous, Play/Pause, Next).
 */
@Composable
private fun rememberPipController(
    player: MusicPlayer,
    isPlaying: Boolean,
    isVideoMode: Boolean,
    isEnabled: Boolean = true,
): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current

    var isInPipMode by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                activity?.isInPictureInPictureMode == true,
        )
    }

    // Fallback sync on configuration change
    LaunchedEffect(configuration) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
            isInPipMode = activity.isInPictureInPictureMode
        }
    }

    // Listen to instant PiP mode transitions on ComponentActivity
    DisposableEffect(activity) {
        val compActivity = activity as? ComponentActivity
            ?: return@DisposableEffect onDispose {}
        val listener = Consumer<PictureInPictureModeChangedInfo> { info ->
            isInPipMode = info.isInPictureInPictureMode
        }
        compActivity.addOnPictureInPictureModeChangedListener(listener)
        onDispose {
            compActivity.removeOnPictureInPictureModeChangedListener(listener)
        }
    }

    // BroadcastReceiver for PiP RemoteAction clicks (Previous / Play-Pause / Next)
    val currentPlayer by rememberUpdatedState(player)
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action != ACTION_PIP_CONTROL) return
                when (intent.getIntExtra(EXTRA_PIP_CMD, 0)) {
                    PIP_CMD_PREV -> currentPlayer.previous()
                    PIP_CMD_PLAY_PAUSE -> currentPlayer.togglePlayPause()
                    PIP_CMD_NEXT -> currentPlayer.next()
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(ACTION_PIP_CONTROL),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    val buildPipParams = remember(context, isPlaying, isVideoMode) {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                fun makeRemoteAction(cmd: Int, iconRes: Int, title: String): RemoteAction {
                    val intent = Intent(ACTION_PIP_CONTROL).apply {
                        setPackage(context.packageName)
                        putExtra(EXTRA_PIP_CMD, cmd)
                    }
                    val pendingIntent = PendingIntent.getBroadcast(
                        context,
                        cmd,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    return RemoteAction(
                        AndroidIcon.createWithResource(context, iconRes),
                        title,
                        title,
                        pendingIntent,
                    )
                }

                val actions = listOf(
                    makeRemoteAction(PIP_CMD_PREV, android.R.drawable.ic_media_previous, "Previous"),
                    makeRemoteAction(
                        PIP_CMD_PLAY_PAUSE,
                        if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                        if (isPlaying) "Pause" else "Play",
                    ),
                    makeRemoteAction(PIP_CMD_NEXT, android.R.drawable.ic_media_next, "Next"),
                )

                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .setActions(actions)
                    .apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            setSeamlessResizeEnabled(true)
                            setAutoEnterEnabled(isVideoMode && isPlaying)
                        }
                    }
                    .build()
            } else {
                null
            }
        }
    }

    // Keep PiP Play/Pause icon & Auto-PiP state synced with live playback
    LaunchedEffect(isPlaying, isVideoMode, isInPipMode, isEnabled) {
        if (isEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
            runCatching {
                buildPipParams()?.let { activity.setPictureInPictureParams(it) }
            }
        }
    }

    val enterPip = remember(activity, buildPipParams) {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
                runCatching {
                    buildPipParams()?.let { activity.enterPictureInPictureMode(it) }
                }
            }
        }
    }

    return (isInPipMode && isEnabled) to enterPip
}

@Stable
class AppleSheetController(
    private val scope: CoroutineScope,
    initialExpanded: Boolean = false,
) {
    val progress = Animatable(if (initialExpanded) 1f else 0f)

    var isDragging by mutableStateOf(false)
        private set

    var miniArtBounds by mutableStateOf(Rect.Zero)
    // Leaving video can restore the same artwork layout without another position callback.
    private var fullArtBounds by mutableStateOf(Rect.Zero)
    private var fullVideoBounds by mutableStateOf(Rect.Zero)

    internal fun updateFullBounds(bounds: Rect, video: Boolean) {
        if (bounds.isEmpty) return
        if (video) fullVideoBounds = bounds else fullArtBounds = bounds
    }

    internal fun fullBounds(video: Boolean): Rect = if (video) fullVideoBounds else fullArtBounds

    // Shared 3D horizontal swipe state so both Audio and Video cards respond 1:1 to finger swipes
    var cardDragX by mutableFloatStateOf(0f)

    private var targetProgress = if (initialExpanded) 1f else 0f
    private var snapJob: Job? = null
    private val dragChannel = Channel<Float>(Channel.CONFLATED)
    private var dragLoopJob: Job? = null

    val isExpanded: Boolean
        get() = progress.targetValue > 0.5f || progress.value > 0.5f

    private fun ensureDragLoop() {
        if (dragLoopJob?.isActive != true) {
            dragLoopJob = scope.launch(Dispatchers.Main.immediate) {
                for (target in dragChannel) {
                    progress.snapTo(target)
                }
            }
        }
    }

    private fun stopDragLoop() {
        dragLoopJob?.cancel()
        dragLoopJob = null
    }

    fun onDragBy(deltaY: Float, totalTravelPx: Float) {
        if (totalTravelPx <= 1f) return
        if (!isDragging) {
            isDragging = true
            targetProgress = progress.value
            snapJob?.cancel()
            ensureDragLoop()
        }
        val deltaFraction = -deltaY / totalTravelPx
        targetProgress += deltaFraction
        val clamped = when {
            targetProgress < 0f -> targetProgress * 0.18f
            targetProgress > 1f -> 1f + (targetProgress - 1f) * 0.15f
            else -> targetProgress
        }.coerceIn(-0.08f, 1.06f)

        dragChannel.trySend(clamped)
    }

    fun settle(velocityY: Float, totalTravelPx: Float, onDismissMini: (() -> Unit)? = null) {
        isDragging = false
        stopDragLoop()
        snapJob?.cancel()
        val safeTravel = totalTravelPx.coerceAtLeast(1f)
        val fractionVelocity = (-velocityY / safeTravel).coerceIn(-12f, 12f)
        val current = progress.value

        if (current < -0.03f && velocityY > 650f && onDismissMini != null) {
            targetProgress = 0f
            snapJob = scope.launch(Dispatchers.Main.immediate) {
                progress.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 420f))
            }
            onDismissMini()
            return
        }

        val shouldExpand = when {
            fractionVelocity > 1.35f -> true
            fractionVelocity < -1.35f -> false
            else -> current > 0.45f
        }

        targetProgress = if (shouldExpand) 1f else 0f
        expandTo(shouldExpand, initialVelocity = fractionVelocity)
    }

    fun expandTo(
        expand: Boolean,
        initialVelocity: Float = 0f,
        faceStyle: com.neonsong.app.data.local.PlayerFaceStyle = com.neonsong.app.data.local.PlayerFaceStyle.DEFAULT,
    ) {
        isDragging = false
        stopDragLoop()
        snapJob?.cancel()
        targetProgress = if (expand) 1f else 0f
        val spec = when (faceStyle) {
            com.neonsong.app.data.local.PlayerFaceStyle.BACKGROUND_ONLY -> spring(
                dampingRatio = 0.94f,
                stiffness = if (expand) 300f else 340f,
                visibilityThreshold = 0.0005f,
            )
            com.neonsong.app.data.local.PlayerFaceStyle.FULLSCREEN_HERO -> spring(
                dampingRatio = 0.85f,
                stiffness = if (expand) 350f else 390f,
                visibilityThreshold = 0.0005f,
            )
            com.neonsong.app.data.local.PlayerFaceStyle.CARD_ONLY -> spring(
                dampingRatio = 0.98f,
                stiffness = if (expand) 560f else 600f,
                visibilityThreshold = 0.0005f,
            )
            com.neonsong.app.data.local.PlayerFaceStyle.COMPACT -> spring(
                dampingRatio = 0.86f,
                stiffness = if (expand) 490f else 520f,
                visibilityThreshold = 0.0005f,
            )
            com.neonsong.app.data.local.PlayerFaceStyle.DEFAULT -> spring(
                dampingRatio = 0.88f,
                stiffness = 440f,
                visibilityThreshold = 0.0005f,
            )
        }
        snapJob = scope.launch(Dispatchers.Main.immediate) {
            progress.animateTo(
                targetValue = if (expand) 1f else 0f,
                initialVelocity = initialVelocity,
                animationSpec = spec,
            )
        }
    }
}

/**
 * Renders the 3D background deck peek cards (Previous & Next tracks in queue)
 * behind the active Audio or Video card during a 3D horizontal swipe.
 */

@HiltViewModel
class PlayerViewModel @Inject constructor(
    val player: MusicPlayer,
    private val playlistRepository: PlaylistRepository,
    private val lyricsRepository: LyricsRepository,
    private val lyricsTranslationService: LyricsTranslationService,
    private val canvasRepository: com.neonsong.app.data.canvas.CanvasRepository,
    private val settingsPreferences: com.neonsong.app.data.local.SettingsPreferences,
    val navigator: com.neonsong.app.ui.navigation.ArtistAlbumNavigator,
    val genreExplorer: com.neonsong.app.ui.genres.GenreExplorer,
    val mixLauncher: com.neonsong.app.ui.generate.MixLauncher,
    private val ytMusicLibraryManager: com.neonsong.app.data.ytmusic.YtMusicLibraryManager,
    private val likedSongsManager: com.neonsong.app.data.playlist.LikedSongsManager,
    private val scrobbleRepository: com.neonsong.app.data.repository.ScrobbleRepository,
    private val downloadManager: com.neonsong.app.data.download.TrackDownloadManager,
    private val routeNavigator: com.neonsong.app.ui.navigation.AppRouteNavigator,
    private val searchRepository: dagger.Lazy<com.neonsong.app.data.search.SearchRepository>,
    private val syncedVideoRepository: com.neonsong.app.data.video.SyncedVideoRepository,
    val watchSessionCoordinator: com.neonsong.app.ui.watch.WatchSessionCoordinator,
    val watchPlaybackEngine: com.neonsong.app.ui.watch.WatchPlaybackEngine,
    val castHub: com.neonsong.app.playback.cast.CastHub,
) : ViewModel() {
    val navEvents = navigator.events
    val state = player.state
    val chromeState = player.chromeState
    val progressState = player.progressState
    val castState = castHub.state
    val fullPlayerState = player.state
        .map { it.copy(positionMs = 0L, bufferedPositionMs = 0L, autoMixProgress = 0f) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, player.state.value.copy(positionMs = 0L, bufferedPositionMs = 0L, autoMixProgress = 0f))
    val settings: StateFlow<com.neonsong.app.data.local.MiscSettings> = settingsPreferences.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.neonsong.app.data.local.MiscSettings())
    val activeDownloads = downloadManager.downloads
        .map { map -> map.values.filter { !it.isFinished && it.error == null } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun navigateToDownloads() {
        routeNavigator.navigateTo(com.neonsong.app.ui.navigation.Screen.Downloads.route)
    }

    private val _metadataWorkActivated = MutableStateFlow(player.state.value.isPlaying)
    val metadataWorkActivated: StateFlow<Boolean> = _metadataWorkActivated.asStateFlow()

    fun notifyPlayerOrLyricsOpened() {
        _metadataWorkActivated.value = true
    }

    internal fun shouldDeferColdStartMetadata(): Boolean = !_metadataWorkActivated.value

    private val _customPlaylists = MutableStateFlow<List<SavedPlaylist>>(emptyList())
    val customPlaylists = _customPlaylists.asStateFlow()
    private var customPlaylistsLoaded = false
    val likedTrackKeys = likedSongsManager.likedTrackKeys

    private data class ResolvedVideoEntry(
        val videoId: String,
        val verifiedWithDuration: Boolean,
    )

    private val _resolvedMusicVideoIds = MutableStateFlow<Map<String, ResolvedVideoEntry>>(emptyMap())
    val resolvedMusicVideoIds: StateFlow<Map<String, String>> = _resolvedMusicVideoIds
        .map { map -> map.mapValues { it.value.videoId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private var activeVideoResolveJob: Job? = null
    private var prefetchVideoResolveJob: Job? = null

    fun videoLookupKey(track: PlayableTrack): String =
        "${track.videoId.orEmpty()}|${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}"

    fun isSpecialVersionTrack(title: String, artist: String): Boolean {
        val combined = "$title $artist".lowercase()
        return VERSION_MARKERS.any { combined.contains(it) }
    }

    private fun stripAudioOnlyNoise(title: String): String =
        title
            .replace(BRACKET_NOISE_REGEX, "")
            .replace(SUFFIX_NOISE_REGEX, "")
            .trim()
            .ifBlank { title.trim() }

    fun cancelVideoPrefetch() {
        activeVideoResolveJob?.cancel()
        activeVideoResolveJob = null
        prefetchVideoResolveJob?.cancel()
        prefetchVideoResolveJob = null
    }

    fun resolveMusicVideoForTrack(
        track: PlayableTrack,
        isVideoModeActive: Boolean = false,
    ) {
        if (!isVideoModeActive) {
            cancelVideoPrefetch()
            return
        }
        val key = videoLookupKey(track)
        val liveState = player.state.value
        val knownDurationMs = track.durationMs?.takeIf { it > 0L }
            ?: liveState.durationMs.takeIf { it > 0L && liveState.current?.title == track.title }

        val existing = _resolvedMusicVideoIds.value[key]
        if (existing != null && (existing.verifiedWithDuration || knownDurationMs == null)) {
            return
        }

        cancelVideoPrefetch()
        activeVideoResolveJob = viewModelScope.launch(Dispatchers.IO) {
            // Debounce on rapid skips so we never fire YouTube searches or StreamInfo calls while scrubbing queue.
            delay(2_500L)
            coroutineContext.ensureActive()

            val latestState = player.state.value
            val latestCurrent = latestState.current
            if (latestCurrent != null &&
                (!latestCurrent.title.equals(track.title, ignoreCase = true) ||
                    !latestCurrent.artist.equals(track.artist, ignoreCase = true))
            ) {
                return@launch
            }

            val directTrackVideoId = track.videoId?.takeIf { it.isNotBlank() }?.let { extractYouTubeVideoId(it) }
            if (directTrackVideoId != null) {
                _resolvedMusicVideoIds.update {
                    it + (key to ResolvedVideoEntry(directTrackVideoId, verifiedWithDuration = true))
                }
                syncedVideoRepository.prefetchVideo(
                    trackTitle = track.title,
                    trackArtist = track.artist,
                    videoId = directTrackVideoId,
                    targetDurationMs = knownDurationMs,
                    trackAlbum = track.album,
                )
                val upcoming = latestState.queue.getOrNull(latestState.currentIndex + 1)
                if (upcoming != null && _resolvedMusicVideoIds.value[videoLookupKey(upcoming)] == null) {
                    prefetchVideoForUpcomingTrack(upcoming)
                }
                return@launch
            }

            val effectiveDurationMs = track.durationMs?.takeIf { it > 0L }
                ?: latestCurrent?.durationMs?.takeIf { it > 0L }
                ?: latestState.durationMs.takeIf { it > 0L }
            val fallbackVideoId = (track.videoId?.takeIf { it.isNotBlank() }
                ?: latestCurrent?.videoId?.takeIf { it.isNotBlank() })
                ?.let { extractYouTubeVideoId(it) }

            if (fallbackVideoId != null && isSpecialVersionTrack(track.title, track.artist)) {
                _resolvedMusicVideoIds.update {
                    it + (videoLookupKey(latestCurrent ?: track) to ResolvedVideoEntry(fallbackVideoId, true))
                }
                syncedVideoRepository.prefetchVideo(
                    trackTitle = track.title,
                    trackArtist = track.artist,
                    videoId = fallbackVideoId,
                    targetDurationMs = effectiveDurationMs,
                )
                return@launch
            }

            val resolvedId = findAccurateMusicVideoId(
                title = track.title,
                artist = track.artist,
                targetDurationMs = effectiveDurationMs,
                fallbackVideoId = fallbackVideoId,
            )

            coroutineContext.ensureActive()
            if (!resolvedId.isNullOrBlank()) {
                val entry = ResolvedVideoEntry(
                    videoId = resolvedId,
                    verifiedWithDuration = effectiveDurationMs != null,
                )
                _resolvedMusicVideoIds.update { map ->
                    val updated = map + (key to entry)
                    if (latestCurrent != null) {
                        updated + (videoLookupKey(latestCurrent) to entry)
                    } else {
                        updated
                    }
                }
                syncedVideoRepository.prefetchVideo(
                    trackTitle = track.title,
                    trackArtist = track.artist,
                    videoId = resolvedId,
                    targetDurationMs = effectiveDurationMs,
                )
            }

            val upcoming = latestState.queue.getOrNull(latestState.currentIndex + 1)
            if (upcoming != null && _resolvedMusicVideoIds.value[videoLookupKey(upcoming)] == null) {
                prefetchVideoForUpcomingTrack(upcoming)
            }
        }
    }

    private suspend fun findAccurateMusicVideoId(
        title: String,
        artist: String,
        targetDurationMs: Long?,
        fallbackVideoId: String?,
    ): String? {
        val repo = searchRepository.get()
        val cleanTitle = stripAudioOnlyNoise(title)
        val primaryArtist = com.neonsong.app.util.ArtistHelper.splitArtists(artist)
            .firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: artist.trim()

        val pass1 = runCatching {
            repo.findMusicVideo(cleanTitle, artist, targetDurationMs = targetDurationMs)
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { extractYouTubeVideoId(it) }
        if (!pass1.isNullOrBlank()) return pass1

        if (!primaryArtist.equals(artist.trim(), ignoreCase = true)) {
            val pass2 = runCatching {
                repo.findMusicVideo(cleanTitle, primaryArtist, targetDurationMs = targetDurationMs)
            }.getOrNull()?.takeIf { it.isNotBlank() }?.let { extractYouTubeVideoId(it) }
            if (!pass2.isNullOrBlank()) return pass2
        }

        return fallbackVideoId
    }

    private fun prefetchVideoForUpcomingTrack(upcoming: PlayableTrack) {
        prefetchVideoResolveJob?.cancel()
        prefetchVideoResolveJob = viewModelScope.launch(Dispatchers.IO) {
            delay(1_500L)
            val key = videoLookupKey(upcoming)
            if (_resolvedMusicVideoIds.value.containsKey(key)) return@launch
            val directId = upcoming.videoId?.takeIf { it.isNotBlank() }?.let { extractYouTubeVideoId(it) }
            if (directId != null && isSpecialVersionTrack(upcoming.title, upcoming.artist)) {
                _resolvedMusicVideoIds.update {
                    it + (key to ResolvedVideoEntry(directId, verifiedWithDuration = true))
                }
                syncedVideoRepository.prefetchVideo(
                    trackTitle = upcoming.title,
                    trackArtist = upcoming.artist,
                    videoId = directId,
                    targetDurationMs = upcoming.durationMs?.takeIf { it > 0L },
                )
                return@launch
            }
            val resolvedId = findAccurateMusicVideoId(
                title = upcoming.title,
                artist = upcoming.artist,
                targetDurationMs = upcoming.durationMs?.takeIf { it > 0L },
                fallbackVideoId = directId,
            )
            if (!resolvedId.isNullOrBlank()) {
                _resolvedMusicVideoIds.update {
                    it + (key to ResolvedVideoEntry(resolvedId, upcoming.durationMs != null))
                }
                syncedVideoRepository.prefetchVideo(
                    trackTitle = upcoming.title,
                    trackArtist = upcoming.artist,
                    videoId = resolvedId,
                    targetDurationMs = upcoming.durationMs?.takeIf { it > 0L },
                )
            }
        }
    }

    private val _toastMessage = MutableSharedFlow<String>()
    val toastMessage = _toastMessage.asSharedFlow()

    private val _liveLyricsOffsetMs = MutableStateFlow<Long?>(null)
    val liveLyricsOffsetMs: StateFlow<Long> = combine(
        _liveLyricsOffsetMs,
        settingsPreferences.settings.map { it.lyricsOffsetMs },
    ) { override, pref -> override ?: pref }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    fun openArtist(name: String, browseId: String? = null) {
        navigator.openArtist(name, browseId)
    }

    fun openAlbum(title: String, artist: String = "", browseId: String? = null) {
        navigator.openAlbum(title, artist, browseId)
    }

    fun setLyricsOffsetMs(offsetMs: Long) {
        val clamped = offsetMs.coerceIn(-10000L, 10000L)
        _liveLyricsOffsetMs.value = clamped
        viewModelScope.launch {
            settingsPreferences.setLyricsOffsetMs(clamped)
        }
    }

    fun setLyricsFontScale(scale: Float) {
        viewModelScope.launch {
            settingsPreferences.setLyricsFontScale(scale)
        }
    }

    private val _translationRetryTick = MutableStateFlow(0)
    private val _lyricsTranslationState = MutableStateFlow(LyricsTranslationUiState())
    val lyricsTranslationState: StateFlow<LyricsTranslationUiState> = _lyricsTranslationState.asStateFlow()

    fun toggleLyricsTranslation() {
        val next = !_lyricsTranslationState.value.showTranslation
        viewModelScope.launch {
            settingsPreferences.setLyricsTranslationEnabled(next)
        }
    }

    fun toggleLyricsPronunciation() {
        val next = !_lyricsTranslationState.value.showPronunciation
        viewModelScope.launch {
            settingsPreferences.setLyricsPronunciationEnabled(next)
        }
    }

    fun setLyricsTranslationTargetLang(langCode: String) {
        val norm = LyricsTranslationService.normalizeLanguageCode(langCode)
        viewModelScope.launch {
            settingsPreferences.setLyricsTranslationTargetLang(norm)
            if (!_lyricsTranslationState.value.showTranslation) {
                settingsPreferences.setLyricsTranslationEnabled(true)
            }
        }
    }

    fun disableLyricsAssist() {
        viewModelScope.launch {
            settingsPreferences.setLyricsTranslationEnabled(false)
            settingsPreferences.setLyricsPronunciationEnabled(false)
        }
    }

    fun retryLyricsTranslation() {
        _translationRetryTick.update { it + 1 }
    }

    fun setAutoHidePlayerControlsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setAutoHidePlayerControlsEnabled(enabled)
        }
    }

    private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val lyricsState = _lyricsState.asStateFlow()

    private var currentTrackLyricsKey: String? = null
    private var lyricsJob: Job? = null

    private val _canvasState = MutableStateFlow<com.neonsong.app.data.canvas.CanvasArtwork?>(null)
    val canvasState = _canvasState.asStateFlow()
    private var currentCanvasTrackKey: String? = null
    private var canvasJob: Job? = null

    private companion object {
        const val LOADING_SPINNER_DELAY_MS = 250L
        const val INTERACTIVE_SETTLE_DEBOUNCE_MS = 280L

        val VERSION_MARKERS = listOf(
            "slowed", "reverb", "lofi", "lo-fi", "remix", "mashup", "mash-up", "mash up",
            "nightcore", "sped up", "speed up", "8d", "bass boosted", "live", "unplugged",
            "acoustic", "cover", "karaoke", "instrumental", "reprise", "dj ", "club mix",
            "extended mix", "radio edit",
        )
        val BRACKET_NOISE_REGEX = Regex(
            """[\(\[\{]\s*(?:official\s*(?:music\s*)?(?:audio|video|lyric\s*video|visualizer)|audio|lyrics?|visualizer|full\s*audio|hd|4k)\s*[\)\]\}]""",
            RegexOption.IGNORE_CASE,
        )
        val SUFFIX_NOISE_REGEX = Regex(
            """\s*[-–—|]\s*(?:official\s*(?:music\s*)?(?:audio|video|lyric\s*video|visualizer)|full\s*audio|audio|lyrics?|visualizer)\s*$""",
            RegexOption.IGNORE_CASE,
        )
    }

    init {
        viewModelScope.launch {
            playlistRepository.changes.collect {
                if (customPlaylistsLoaded) refreshCustomPlaylists()
            }
        }
        viewModelScope.launch {
            ytMusicLibraryManager.playlists.collect {
                if (customPlaylistsLoaded) refreshCustomPlaylists()
            }
        }
        viewModelScope.launch {
            player.chromeState
                .map { it.isPlaying }
                .distinctUntilChanged()
                .collect { playing ->
                    if (playing) _metadataWorkActivated.value = true
                }
        }
        viewModelScope.launch {
            var lastTrackIdentityKey: String? = null
            combine(
                player.chromeState.map { it.current }.distinctUntilChanged(),
                settingsPreferences.settings.map { it.wordByWordLyrics to it.lyricsProvider }.distinctUntilChanged(),
            ) { track, options -> track to options }.collect { (track, options) ->
                val (wordByWord, provider) = options
                val trackIdKey = track?.let { "${it.videoId ?: ""}|${it.artist}|${it.title}" }
                val key = track?.let { "$trackIdKey|$wordByWord|$provider" }
                if (key != currentTrackLyricsKey) {
                    val isTrackChange = trackIdKey != lastTrackIdentityKey
                    lastTrackIdentityKey = trackIdKey
                    currentTrackLyricsKey = key
                    if (track != null) {
                        if (isTrackChange) {
                            // Clear previous song's lyrics immediately so old lines don't linger 1-2s on skip
                            lyricsJob?.cancel()
                            if (_metadataWorkActivated.value) {
                                _lyricsState.value = LyricsUiState.Loading
                            }
                        }
                        loadLyrics(track, forceRefresh = false, wordByWord = wordByWord)
                    } else {
                        lyricsJob?.cancel()
                        _lyricsState.value = LyricsUiState.Idle
                    }
                }
            }
        }
        viewModelScope.launch {
            combine(
                player.chromeState.map { it.current }.distinctUntilChanged(),
                settingsPreferences.settings.map {
                    Triple(it.canvasEnabled, it.canvasOverCellular, it.canvasStyle)
                }.distinctUntilChanged(),
            ) { track, (enabled, cellular, style) ->
                val preferSpotify = style == CanvasStyle.SPOTIFY
                Triple(track, enabled to cellular, preferSpotify)
            }.collect { (track, flags, preferSpotify) ->
                val (enabled, cellular) = flags
                val key = track?.let {
                    "${it.videoId ?: ""}|${it.artist}|${it.title}|$enabled|$cellular|$preferSpotify"
                }
                if (key != currentCanvasTrackKey) {
                    currentCanvasTrackKey = key
                    canvasJob?.cancel()
                    if (track != null && enabled) {
                        val cachedCanvas = canvasRepository.cached(track, preferSpotify = preferSpotify)
                        _canvasState.value = cachedCanvas
                        canvasJob = viewModelScope.launch {
                            if (!_metadataWorkActivated.value) {
                                _metadataWorkActivated.first { it }
                                if (currentCanvasTrackKey != key) return@launch
                            }
                            if (cachedCanvas == null) {
                                waitUntilAudible(track, timeoutMs = 1_600L)
                                delay(INTERACTIVE_SETTLE_DEBOUNCE_MS)
                                if (currentCanvasTrackKey != key) return@launch
                                val result = canvasRepository.canvasFor(
                                    track = track,
                                    cellularAllowed = cellular,
                                    preferSpotify = preferSpotify,
                                )
                                if (currentCanvasTrackKey != key) return@launch
                                _canvasState.value = result
                            }
                        }
                    } else {
                        _canvasState.value = null
                    }
                }
            }
        }
        var lastTranslatedScopeKey: String? = null
        viewModelScope.launch {
            combine(
                lyricsState,
                settingsPreferences.settings
                    .map {
                        Triple(
                            it.lyricsTranslationEnabled,
                            it.lyricsPronunciationEnabled,
                            LyricsTranslationService.normalizeLanguageCode(it.lyricsTranslationTargetLang),
                        )
                    }
                    .distinctUntilChanged(),
                _translationRetryTick,
            ) { lyrics, prefs, _ -> lyrics to prefs }
                .collectLatest { (lyrics, prefs) ->
                    val (translateEnabled, pronounceEnabled, targetLang) = prefs
                    if (lyrics !is LyricsUiState.Success || lyrics.isInstrumental) {
                        lastTranslatedScopeKey = null
                        _lyricsTranslationState.value = LyricsTranslationUiState(
                            showTranslation = translateEnabled,
                            showPronunciation = pronounceEnabled,
                            targetLang = targetLang,
                            pronunciationSupported = false,
                        )
                        return@collectLatest
                    }

                    val pronounceSupported = lyricsTranslationService.hasPronounceableContent(
                        lines = lyrics.lines,
                        plainLyrics = lyrics.plainLyrics,
                    )
                    val linePron = if (pronounceEnabled && pronounceSupported && lyrics.lines.isNotEmpty()) {
                        lyricsTranslationService.buildPronunciations(lyrics.lines)
                    } else {
                        emptyMap()
                    }
                    val plainPron = if (
                        pronounceEnabled &&
                        pronounceSupported &&
                        lyrics.lines.isEmpty() &&
                        !lyrics.plainLyrics.isNullOrBlank()
                    ) {
                        lyricsTranslationService.buildPlainPronunciation(lyrics.plainLyrics)
                    } else {
                        null
                    }

                    if (!translateEnabled) {
                        _lyricsTranslationState.value = LyricsTranslationUiState(
                            showTranslation = false,
                            showPronunciation = pronounceEnabled,
                            targetLang = targetLang,
                            isTranslating = false,
                            error = null,
                            translationsByIndex = emptyMap(),
                            pronunciationsByIndex = linePron,
                            plainTranslation = null,
                            plainPronunciation = plainPron,
                            pronunciationSupported = pronounceSupported,
                        )
                        return@collectLatest
                    }

                    val curTrack = player.state.value.current
                    val trackIdentity = curTrack?.let {
                        it.videoId?.takeIf { id -> id.isNotBlank() } ?: "${it.artist}|${it.title}"
                    } ?: "track"
                    val trackKey = "$trackIdentity|${lyrics.lines.size}|${lyrics.plainLyrics?.hashCode() ?: 0}"
                    val scopeKey = "$trackKey|$targetLang"
                    val prev = _lyricsTranslationState.value
                    val reusePrevious = scopeKey == lastTranslatedScopeKey &&
                        (prev.translationsByIndex.isNotEmpty() || !prev.plainTranslation.isNullOrBlank())

                    if (reusePrevious) {
                        _lyricsTranslationState.value = prev.copy(
                            showTranslation = true,
                            showPronunciation = pronounceEnabled,
                            targetLang = targetLang,
                            isTranslating = false,
                            error = null,
                            pronunciationsByIndex = linePron,
                            plainPronunciation = plainPron,
                            pronunciationSupported = pronounceSupported,
                        )
                        return@collectLatest
                    }

                    _lyricsTranslationState.value = LyricsTranslationUiState(
                        showTranslation = true,
                        showPronunciation = pronounceEnabled,
                        targetLang = targetLang,
                        isTranslating = true,
                        error = null,
                        translationsByIndex = emptyMap(),
                        pronunciationsByIndex = linePron,
                        plainTranslation = null,
                        plainPronunciation = plainPron,
                        pronunciationSupported = pronounceSupported,
                    )

                    if (lyrics.lines.isNotEmpty()) {
                        val result = lyricsTranslationService.translateLines(
                            trackKey = trackKey,
                            lines = lyrics.lines,
                            targetLang = targetLang,
                        )
                        coroutineContext.ensureActive()
                        result.fold(
                            onSuccess = { map ->
                                lastTranslatedScopeKey = scopeKey
                                _lyricsTranslationState.update {
                                    it.copy(
                                        isTranslating = false,
                                        error = null,
                                        translationsByIndex = map,
                                        plainTranslation = null,
                                    )
                                }
                            },
                            onFailure = { err ->
                                _lyricsTranslationState.update {
                                    it.copy(
                                        isTranslating = false,
                                        error = err.message ?: "Translation unavailable",
                                    )
                                }
                            },
                        )
                    } else if (!lyrics.plainLyrics.isNullOrBlank()) {
                        val result = lyricsTranslationService.translatePlainLyrics(
                            trackKey = trackKey,
                            plainLyrics = lyrics.plainLyrics,
                            targetLang = targetLang,
                        )
                        coroutineContext.ensureActive()
                        result.fold(
                            onSuccess = { translatedText ->
                                lastTranslatedScopeKey = scopeKey
                                _lyricsTranslationState.update {
                                    it.copy(
                                        isTranslating = false,
                                        error = null,
                                        translationsByIndex = emptyMap(),
                                        plainTranslation = translatedText,
                                    )
                                }
                            },
                            onFailure = { err ->
                                _lyricsTranslationState.update {
                                    it.copy(
                                        isTranslating = false,
                                        error = err.message ?: "Translation unavailable",
                                    )
                                }
                            },
                        )
                    } else {
                        _lyricsTranslationState.update { it.copy(isTranslating = false) }
                    }
                }
        }
    }

    private suspend fun refreshCustomPlaylists() {
        try {
            _customPlaylists.value = (playlistRepository.getAll()
                .filter { it.mode == "custom" || it.mode == LIKED_SONGS_MODE }
                .sortedByDescending { it.mode == LIKED_SONGS_MODE } + ytMusicLibraryManager.playlists.value)
                .distinctBy { it.id }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            customPlaylistsLoaded = false
            android.util.Log.e("PlayerViewModel", "Couldn't refresh playlists", error)
        }
    }

    fun prepareCustomPlaylists() {
        if (customPlaylistsLoaded) return
        customPlaylistsLoaded = true
        viewModelScope.launch { refreshCustomPlaylists() }
    }

    private suspend fun waitUntilAudible(track: PlayableTrack, timeoutMs: Long = 4_000L) {
        withTimeoutOrNull(timeoutMs) {
            player.state.first { state ->
                val same = if (!track.videoId.isNullOrBlank()) {
                    state.current?.videoId == track.videoId
                } else {
                    state.current?.title == track.title && state.current?.artist == track.artist
                }
                same && state.isPlaying && !state.isBuffering && state.error == null
            }
        }
    }

    fun loadLyrics(
        track: PlayableTrack,
        forceRefresh: Boolean = false,
        wordByWord: Boolean = settings.value.wordByWordLyrics,
    ) {
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            if (!forceRefresh && !_metadataWorkActivated.value) {
                _metadataWorkActivated.first { it }
            }
            waitUntilAudible(track, timeoutMs = 1_500L)
            delay(INTERACTIVE_SETTLE_DEBOUNCE_MS)
            MetadataLog.started("lyrics", track.videoId)
            val loadingIndicator = launch {
                delay(LOADING_SPINNER_DELAY_MS)
                _lyricsState.value = LyricsUiState.Loading
            }
            try {
                val durationSeconds = if (player.state.value.durationMs > 0) {
                    (player.state.value.durationMs / 1000).toInt()
                } else null

                val result = try {
                    lyricsRepository.getLyrics(
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        durationSeconds = durationSeconds
                            ?: track.durationMs?.takeIf { it > 0 }?.let { (it / 1000).toInt() },
                        forceRefresh = forceRefresh,
                        wordByWord = wordByWord,
                        videoId = track.videoId,
                        onPartialResult = { partial ->
                            withContext(Dispatchers.Main.immediate) {
                                coroutineContext.ensureActive()
                                publishLyrics(partial, wanted = track)
                            }
                        },
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    LyricsResult.Error(error.message ?: "Couldn't load lyrics")
                }
                coroutineContext.ensureActive()
                if (result is LyricsResult.Success || _lyricsState.value !is LyricsUiState.Success) {
                    publishLyrics(result, wanted = track)
                }
            } finally {
                loadingIndicator.cancel()
            }
        }
    }

    private fun publishLyrics(result: LyricsResult, wanted: PlayableTrack? = null) {
        if (wanted != null) {
            val current = player.state.value.current
            val same = if (!wanted.videoId.isNullOrBlank() || !current?.videoId.isNullOrBlank()) {
                !wanted.videoId.isNullOrBlank() && wanted.videoId == current?.videoId
            } else {
                current != null && current.title.equals(wanted.title, ignoreCase = true) &&
                    current.artist.equals(wanted.artist, ignoreCase = true)
            }
            if (!same) return
        }
        when (result) {
            is LyricsResult.Success -> {
                val lines = if (result.isSynced && result.lines.isNotEmpty() && !result.isInstrumental) {
                    com.neonsong.app.ui.player.normalizeWordSpacing(
                        com.neonsong.app.data.lyrics.LyricsRepository.normalizeLyricTiming(result.lines),
                    )
                } else result.lines
                _lyricsState.value = LyricsUiState.Success(
                    lines = lines,
                    isSynced = result.isSynced,
                    isWordSynced = result.isWordSynced || lines.any { it.hasSyllables },
                    plainLyrics = result.plainLyrics,
                    isInstrumental = result.isInstrumental,
                    source = result.source,
                )
            }
            is LyricsResult.Empty -> {
                _lyricsState.value = LyricsUiState.Empty
            }
            is LyricsResult.Error -> {
                _lyricsState.value = LyricsUiState.Error(result.message)
            }
        }
    }

    fun retryLyrics() {
        val track = player.state.value.current ?: return
        loadLyrics(track, forceRefresh = true)
    }

    fun addToPlaylists(
        playlistIds: Set<Long>,
        duplicatePlaylistIds: Set<Long>,
        track: PlayableTrack,
    ) {
        if (playlistIds.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val generatedTrack = track.toGeneratedTrack()
                var remoteChanged = false
                var anyAdded = false
                playlistIds.forEach { playlistId ->
                    val allowDuplicate = playlistId in duplicatePlaylistIds
                    if (playlistId < 0L) {
                        val added = ytMusicLibraryManager.addTrack(playlistId, generatedTrack, allowDuplicate)
                        remoteChanged = remoteChanged || added
                        anyAdded = anyAdded || added
                    } else {
                        anyAdded = playlistRepository.addTrack(
                            id = playlistId,
                            track = generatedTrack,
                            allowDuplicate = allowDuplicate,
                        ) != null || anyAdded
                    }
                }
                if (remoteChanged) {
                    ytMusicLibraryManager.refresh()
                    refreshCustomPlaylists()
                }
                _toastMessage.emit(if (anyAdded) "Added to playlist" else "Couldn't add to playlist")
            }
        }
    }

    suspend fun findDuplicatePlaylistIds(playlistIds: Set<Long>, track: PlayableTrack): Set<Long> {
        val generatedTrack = track.toGeneratedTrack()
        val localDuplicates = _customPlaylists.value
            .filter { playlist ->
                playlist.id in playlistIds &&
                    playlist.remotePlaylistId == null &&
                    playlist.tracks.any {
                        it.key == generatedTrack.key ||
                            (it.name.equals(generatedTrack.name, ignoreCase = true) && it.artist.equals(generatedTrack.artist, ignoreCase = true))
                    }
            }
            .mapTo(mutableSetOf(), SavedPlaylist::id)
        val remoteIds = playlistIds.filterTo(mutableSetOf()) { it < 0L }
        return localDuplicates + ytMusicLibraryManager.findDuplicatePlaylistIds(remoteIds, generatedTrack)
    }

    suspend fun findCachedDuplicatePlaylistIds(playlistIds: Set<Long>, track: PlayableTrack): Set<Long> {
        val generatedTrack = track.toGeneratedTrack()
        val remoteIds = playlistIds.filterTo(mutableSetOf()) { it < 0L }
        return ytMusicLibraryManager.findCachedDuplicatePlaylistIds(remoteIds, generatedTrack)
    }

    fun createPlaylistAndAdd(title: String, track: PlayableTrack) {
        if (title.isBlank()) return
        viewModelScope.launch {
            runCatching {
                val playlist = playlistRepository.createCustom(title)
                playlistRepository.addTrack(playlist.id, track.toGeneratedTrack())
                _toastMessage.emit("Added to playlist")
            }
        }
    }

    fun toggleLiked(track: PlayableTrack) {
        viewModelScope.launch {
            val loved = likedSongsManager.toggle(track.toGeneratedTrack())
            mirrorLastFmLove(track, loved)
        }
    }

    fun like(track: PlayableTrack) {
        viewModelScope.launch {
            likedSongsManager.like(track.toGeneratedTrack())
            mirrorLastFmLove(track, loved = true)
        }
    }

    private suspend fun mirrorLastFmLove(track: PlayableTrack, loved: Boolean) {
        when (val result = scrobbleRepository.setTrackLoved(track.artist, track.title, loved)) {
            com.neonsong.app.data.repository.ScrobbleRepository.Result.Success,
            com.neonsong.app.data.repository.ScrobbleRepository.Result.NoSessionKey -> Unit
            is com.neonsong.app.data.repository.ScrobbleRepository.Result.Failed ->
                android.util.Log.w("PlayerViewModel", "Last.fm love sync failed: ${result.message}")
        }
    }

    fun openWatchMiniPlayer() {
        val v = watchPlaybackEngine.state.value.currentVideo ?: return
        routeNavigator.navigateTo(
            com.neonsong.app.ui.navigation.Screen.WatchPlayer.createRoute(
                videoId = v.videoId,
                title = v.title,
                channel = v.channelName,
                thumbnailUrl = v.thumbnailUrl,
            ),
        )
    }
}

val LocalBottomNavSlot = staticCompositionLocalOf<androidx.compose.runtime.MutableState<@Composable () -> Unit>> {
    error("LocalBottomNavSlot not provided")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerHost(
    viewModel: PlayerViewModel = hiltViewModel(),
    hasBottomNavigation: Boolean = false,
    content: @Composable () -> Unit,
) {
    val state by viewModel.chromeState.collectAsStateWithLifecycle()
    val fullPlayerState by viewModel.fullPlayerState.collectAsStateWithLifecycle()
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val syncedVideoViewModel: SyncedVideoViewModel = hiltViewModel()
    val syncedVideoUiState by syncedVideoViewModel.uiState.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var currentTab by rememberSaveable { mutableStateOf(FullPlayerTab.NOW_PLAYING) }
    var playlistTrack by remember { mutableStateOf<PlayableTrack?>(null) }
    val context = LocalContext.current
    val requestAddToPlaylist = remember(viewModel) {
        { track: PlayableTrack ->
            viewModel.prepareCustomPlaylists()
            playlistTrack = track
        }
    }
    val trackKey = state.current?.let { it.videoId ?: "${it.artist}|${it.title}" }
    LaunchedEffect(trackKey) {
        if (trackKey == null) {
            expanded = false
            currentTab = FullPlayerTab.NOW_PLAYING
        }
    }
    LaunchedEffect(expanded) {
        if (!expanded) {
            currentTab = FullPlayerTab.NOW_PLAYING
        }
    }
    LaunchedEffect(expanded, currentTab) {
        if (expanded || currentTab == FullPlayerTab.LYRICS) {
            viewModel.notifyPlayerOrLyricsOpened()
        }
    }
    LaunchedEffect(Unit) {
        viewModel.navEvents.collect {
            expanded = false
            currentTab = FullPlayerTab.NOW_PLAYING
        }
    }
    LaunchedEffect(Unit) {
        viewModel.mixLauncher.requests.collect {
            expanded = false
            currentTab = FullPlayerTab.NOW_PLAYING
        }
    }
    LaunchedEffect(Unit) {
        viewModel.genreExplorer.pendingGenre.collect { genre ->
            if (genre != null) {
                expanded = false
                currentTab = FullPlayerTab.NOW_PLAYING
            }
        }
    }
    val density = LocalDensity.current
    val imeBottom = WindowInsets.ime.getBottom(density)
    val isImeOpen = WindowInsets.isImeVisible || imeBottom > 0

    val resolvedMusicVideoIds by viewModel.resolvedMusicVideoIds.collectAsStateWithLifecycle()
    val activeVideoId = state.current?.let { current ->
        current.videoId?.takeIf { it.isNotBlank() }?.let { extractYouTubeVideoId(it) }
            ?: resolvedMusicVideoIds[viewModel.videoLookupKey(current)]
    }
    val trackIdentity = remember(state.current?.videoId, state.current?.title, state.current?.artist) {
        "${state.current?.videoId}_${state.current?.title}_${state.current?.artist}"
    }
    var isVideoMode by rememberSaveable { mutableStateOf(false) }
    var preferVideoCanvas by rememberSaveable { mutableStateOf(true) }
    val videoOffset = rememberSaveable(trackIdentity) { androidx.compose.runtime.mutableLongStateOf(0L) }
    var isVideoFullscreen by rememberSaveable(trackIdentity) { mutableStateOf(false) }
    var showVideoQualityDialog by rememberSaveable(trackIdentity) { mutableStateOf(false) }
    var videoScalingMode by rememberSaveable(trackIdentity) { mutableStateOf(VideoScalingMode.FIT) }
    var fullscreenScale by rememberSaveable(trackIdentity, isVideoFullscreen) { mutableStateOf(VideoScalingMode.STRETCH) }

    val isWatchPlayerActive by viewModel.watchSessionCoordinator.isWatchPlayerActive.collectAsStateWithLifecycle()
    val isWatchShortsActive by viewModel.watchSessionCoordinator.isWatchShortsActive.collectAsStateWithLifecycle()
    val activeMediaSurface by viewModel.watchSessionCoordinator.activeMediaSurface.collectAsStateWithLifecycle()
    val metadataWorkActivated by viewModel.metadataWorkActivated.collectAsStateWithLifecycle()
    val watchEngine = viewModel.watchPlaybackEngine
    val hasActiveWatchVideo by remember(watchEngine) {
        watchEngine.state.activeWatchVideo()
    }.collectAsStateWithLifecycle(initialValue = watchEngine.state.value.hasActiveVideo)

    // Picture-in-Picture (PiP) state and RemoteAction controls
    val (isInPipMode, enterPipMode) = rememberPipController(
        player = viewModel.player,
        isPlaying = state.isPlaying,
        isVideoMode = isVideoMode && !activeVideoId.isNullOrBlank(),
        isEnabled = !isWatchPlayerActive && !isWatchShortsActive,
    )

    val isWatchMiniPlayerVisible = hasActiveWatchVideo &&
        !isImeOpen &&
        !isInPipMode &&
        !isWatchPlayerActive &&
        !isWatchShortsActive &&
        (activeMediaSurface == com.neonsong.app.ui.watch.ActiveMediaSurface.WATCH || state.current == null)
    val isMiniPlayerVisible = state.current != null &&
        !settings.buttonNowPlayingEnabled &&
        !isImeOpen &&
        !isInPipMode &&
        !isWatchPlayerActive &&
        !isWatchShortsActive &&
        !isWatchMiniPlayerVisible
    val isAnyMiniPlayerVisible = isMiniPlayerVisible || isWatchMiniPlayerVisible

    LaunchedEffect(viewModel) {
        viewModel.castHub.musicVideoModeRequests.collect { enabled ->
            isVideoMode = enabled
        }
    }

    LaunchedEffect(isVideoMode) {
        viewModel.player.setMusicVideoModeActive(isVideoMode)
    }

    LaunchedEffect(isVideoMode, activeVideoId, state.current?.videoId, state.current?.title, state.current?.artist) {
        val track = state.current
        if (isVideoMode && track != null && !activeVideoId.isNullOrBlank()) {
            val durMs = track.durationMs ?: viewModel.progressState.value.durationMs.takeIf { it > 0L }
            syncedVideoViewModel.loadVideo(
                title = track.title,
                artist = track.artist,
                videoId = activeVideoId,
                targetDurationMs = durMs,
                trackAlbum = track.album,
            )
        }
    }

    LaunchedEffect(viewModel) {
        combine(
            viewModel.lyricsState,
            viewModel.liveLyricsOffsetMs,
            viewModel.chromeState.map { it.current },
        ) { lyrics, offsetMs, track ->
            Triple(track, lyrics, offsetMs)
        }.collect { (track, lyrics, offsetMs) ->
            val key = track?.let { it.videoId?.takeIf(String::isNotBlank) ?: "${it.artist}|${it.title}" }.orEmpty()
            viewModel.castHub.updateMusicLyrics(key, lyrics, offsetMs)
        }
    }

    LaunchedEffect(isVideoMode, syncedVideoUiState, state.current?.videoId, state.current?.title, state.current?.artist) {
        val current = state.current
        val key = current?.let { it.videoId?.takeIf(String::isNotBlank) ?: "${it.artist}|${it.title}" }.orEmpty()
        val ready = syncedVideoUiState as? SyncedVideoUiState.Ready
        viewModel.castHub.updateMusicVideoContext(
            trackKey = key,
            isVideoMode = isVideoMode,
            bundle = ready?.bundle,
            selectedHeight = ready?.selectedHeight,
        )
    }

    LaunchedEffect(
        state.current?.videoId,
        state.current?.title,
        state.current?.artist,
        isVideoMode,
    ) {
        if (!isVideoMode) {
            viewModel.cancelVideoPrefetch()
            return@LaunchedEffect
        }
        state.current?.let { current ->
            val liveDuration = viewModel.progressState.value.durationMs
            val trackWithLiveDuration = if (current.durationMs == null && liveDuration > 0L) {
                current.copy(durationMs = liveDuration)
            } else {
                current
            }
            viewModel.resolveMusicVideoForTrack(trackWithLiveDuration, isVideoModeActive = true)
        }
    }

    val miniBackdrop = rememberLayerBackdrop {
        drawContent()
    }
    val miniGlass = LocalLiquidGlass.current && isLiquidGlassBackdropSupported()

    val bottomNavSlot = remember { mutableStateOf<@Composable () -> Unit>({}) }
    LaunchedEffect(viewModel) {
        viewModel.toastMessage.collect { msg ->
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val scope = rememberCoroutineScope()
    val sheetController = remember { AppleSheetController(scope, initialExpanded = expanded) }
    val activeFaceStyle = settings.playerFaceStyle

    LaunchedEffect(expanded, activeFaceStyle) {
        if (sheetController.isExpanded != expanded && !sheetController.isDragging) {
            sheetController.expandTo(expanded, faceStyle = activeFaceStyle)
        }
    }
    LaunchedEffect(sheetController.progress.isRunning, sheetController.isDragging) {
        if (!sheetController.progress.isRunning && !sheetController.isDragging) {
            expanded = sheetController.progress.value > 0.5f
        }
    }

    val isSheetSettledExpanded by remember {
        androidx.compose.runtime.derivedStateOf {
            sheetController.progress.value >= 0.92f && !sheetController.isDragging
        }
    }
    val isSheetSettledCollapsed by remember {
        androidx.compose.runtime.derivedStateOf {
            sheetController.progress.value <= 0.04f && !sheetController.isDragging
        }
    }
    val isSheetActive by remember {
        androidx.compose.runtime.derivedStateOf {
            sheetController.progress.value > 0.001f || sheetController.isDragging || expanded
        }
    }
    val isMiniAlphaVisible by remember {
        androidx.compose.runtime.derivedStateOf {
            sheetController.progress.value < 0.32f || sheetController.isDragging || sheetController.miniArtBounds.isEmpty
        }
    }
    val hasActiveVideo = isVideoMode && !activeVideoId.isNullOrBlank()
    val autoHideFullPlayer = settings.autoHidePlayerControlsEnabled
    var topBarVisible by remember { mutableStateOf(true) }
    var bottomControlsVisible by remember { mutableStateOf(true) }
    var bottomDockVisible by remember { mutableStateOf(true) }
    var videoHudVisible by remember { mutableStateOf(true) }
    var controlsInteractionTick by remember { mutableIntStateOf(0) }
    var isPlayerScrubbing by remember { mutableStateOf(false) }
    var isPlayerDialogOpen by remember { mutableStateOf(false) }

    LaunchedEffect(expanded, currentTab, isVideoMode, state.isPlaying, autoHideFullPlayer) {
        if (!expanded || currentTab != FullPlayerTab.NOW_PLAYING) {
            topBarVisible = true
            bottomControlsVisible = true
            bottomDockVisible = true
        } else if (bottomControlsVisible && (!autoHideFullPlayer || !state.isPlaying)) {
            topBarVisible = true
        }
        if (!expanded || currentTab != FullPlayerTab.NOW_PLAYING || !state.isPlaying || !hasActiveVideo) {
            videoHudVisible = true
        }
        if (expanded) {
            controlsInteractionTick++
        }
    }

    LaunchedEffect(
        autoHideFullPlayer,
        topBarVisible,
        bottomControlsVisible,
        videoHudVisible,
        controlsInteractionTick,
        state.isPlaying,
        currentTab,
        isSheetSettledExpanded,
        hasActiveVideo,
        isVideoFullscreen,
        isPlayerScrubbing,
        isPlayerDialogOpen,
        isInPipMode,
    ) {
        if (!autoHideFullPlayer && !topBarVisible && bottomControlsVisible) {
            topBarVisible = true
        }
        if (currentTab != FullPlayerTab.NOW_PLAYING || !state.isPlaying) {
            topBarVisible = bottomControlsVisible || currentTab != FullPlayerTab.NOW_PLAYING
            videoHudVisible = true
            return@LaunchedEffect
        }
        val canHideTop = autoHideFullPlayer && topBarVisible
        val canHideVideoHud = hasActiveVideo && videoHudVisible
        if ((canHideTop || canHideVideoHud) &&
            isSheetSettledExpanded &&
            !isVideoFullscreen &&
            !isInPipMode &&
            !isPlayerScrubbing &&
            !isPlayerDialogOpen
        ) {
            delay(4_000L)
            if (autoHideFullPlayer) topBarVisible = false
            if (hasActiveVideo) videoHudVisible = false
        }
    }

    // Morph card is active whenever Video Mode is on OR the sheet is dragging/transitioning between Mini and Full
    val isAudioMorphActive = !hasActiveVideo &&
        currentTab == FullPlayerTab.NOW_PLAYING &&
        !isInPipMode &&
        (!isSheetSettledExpanded && !isSheetSettledCollapsed)
    val shouldHideStaticArtworkForMorph = currentTab == FullPlayerTab.NOW_PLAYING &&
        !sheetController.miniArtBounds.isEmpty &&
        (hasActiveVideo || isAudioMorphActive)
    val activeCanvas by viewModel.canvasState.collectAsStateWithLifecycle()
    val hostConfiguration = LocalConfiguration.current
    val isSpotifyFullscreenCanvasOverlay = currentTab == FullPlayerTab.NOW_PLAYING &&
        !hasActiveVideo &&
        settings.canvasEnabled &&
        settings.canvasStyle == CanvasStyle.SPOTIFY &&
        settings.canvasFullBleed &&
        activeCanvas != null &&
        hostConfiguration.orientation != Configuration.ORIENTATION_LANDSCAPE &&
        activeFaceStyle != PlayerFaceStyle.CARD_ONLY &&
        activeFaceStyle != PlayerFaceStyle.COMPACT

    val prevQueueTrack = remember(fullPlayerState.queue, fullPlayerState.currentIndex) {
        fullPlayerState.queue.getOrNull(fullPlayerState.currentIndex - 1)
    }
    val nextQueueTrack = remember(fullPlayerState.queue, fullPlayerState.currentIndex) {
        fullPlayerState.queue.getOrNull(fullPlayerState.currentIndex + 1)
    }

    val navEnterExitProgressState = animateFloatAsState(
        targetValue = if (hasBottomNavigation) 1f else 0f,
        animationSpec = ExpressiveMotion.FloatFluidSpring,
        label = "navEnterExitProgress",
    )
    val showBottomNavSlot by remember {
        androidx.compose.runtime.derivedStateOf { navEnterExitProgressState.value > 0.001f }
    }
    val animatedMiniBottomPadding by animateDpAsState(
        targetValue = if (hasBottomNavigation) 84.dp else 14.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 380f,
        ),
        label = "miniPlayerBottomPadding",
    )

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dockHeight = if (hasBottomNavigation) 68.dp else 0.dp
    val television = com.neonsong.app.ui.desktop.rememberTvRemote()
    val showTvBar = television.status == com.neonsong.app.data.desktop.LinkState.Online &&
        !isImeOpen && !isInPipMode && !isWatchPlayerActive && !isWatchShortsActive && !isWatchMiniPlayerVisible
    val tvHeight = if (showTvBar) 66.dp else 0.dp
    val miniPlayerHeight = (if (isAnyMiniPlayerVisible) 72.dp else 0.dp) + tvHeight
    val targetBottomPadding = navBarBottom + dockHeight + miniPlayerHeight + 24.dp
    val animatedHostBottomPadding by animateDpAsState(
        targetValue = targetBottomPadding,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f),
        label = "hostBottomChromePadding"
    )

    val videoTrack = state.current
    val videoPresentation = if (hasActiveVideo && videoTrack != null && activeVideoId != null) {
        val surface = remember(trackIdentity, activeVideoId, viewModel, syncedVideoViewModel) {
            androidx.compose.runtime.movableContentOf<Modifier, VideoScalingMode> { modifier, scaling ->
                SyncedVideoSurface(
                    track = videoTrack,
                    musicPlayer = viewModel.player,
                    modifier = modifier,
                    videoId = activeVideoId,
                    videoScalingMode = scaling,
                    manualSyncOffsetMs = videoOffset.longValue,
                    viewModel = syncedVideoViewModel,
                )
            }
        }
        MusicVideoPresentation(
            canvas = preferVideoCanvas && isSheetActive && !isVideoFullscreen && !isInPipMode &&
                !isWatchPlayerActive && currentTab == FullPlayerTab.NOW_PLAYING &&
                hostConfiguration.orientation == Configuration.ORIENTATION_PORTRAIT,
            surface = surface,
            offset = videoOffset,
            setCanvas = { preferVideoCanvas = it },
            pip = enterPipMode,
        )
    } else null

    CompositionLocalProvider(
        LocalMusicVideo provides videoPresentation,
        com.neonsong.app.ui.desktop.LocalTvRemote provides television,
        LocalMusicPlayer provides viewModel.player,
        LocalAddToPlaylist provides requestAddToPlaylist,
        LocalMiniPlayerScrollClearance provides ((if (isAnyMiniPlayerVisible) 88.dp else 0.dp) + tvHeight),
        LocalBottomNavSlot provides bottomNavSlot,
        com.neonsong.app.ui.theme.LocalBottomChromePadding provides animatedHostBottomPadding,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            val screenWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val screenHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val totalTravelPx = screenHeightPx
            val appScaleClipShape = remember { com.neonsong.app.ui.theme.SquircleShape(26.dp) }
            val sheetClipShape = remember { com.neonsong.app.ui.theme.SquircleShape(32.dp) }

            // 1. Main App Content (Hidden in PiP Mode)
            if (!isInPipMode) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val progress = sheetController.progress.value.coerceIn(0f, 1f)
                            val scale = androidx.compose.ui.util.lerp(1f, 0.94f, progress)
                            scaleX = scale
                            scaleY = scale
                            if (progress > 0.005f) {
                                shape = appScaleClipShape
                                clip = true
                            } else {
                                clip = false
                            }
                            alpha = androidx.compose.ui.util.lerp(1f, 0.78f, progress)
                        }
                        .liquidGlassSource(if (miniGlass) miniBackdrop else null),
                ) {
                    com.neonsong.app.ui.common.NeonLivingCanvas(
                        currentTrack = state.current,
                        isPlaying = state.isPlaying && !isSheetActive && !isVideoMode,
                        isScrolling = false,
                        rotatingBackgroundEnabled = settings.rotatingBackgroundEnabled,
                        subtleMotion = false,
                    ) {
                        content()
                    }
                }
            }


            val collapsePlayerSheet: () -> Unit = {
                expanded = false
                sheetController.expandTo(false, faceStyle = activeFaceStyle)
            }

            PlayerHostMiniBarLayer(
                viewModel = viewModel,
                state = state,
                sheetController = sheetController,
                activeFaceStyle = activeFaceStyle,
                screenHeightPx = screenHeightPx,
                totalTravelPx = totalTravelPx,
                isMiniPlayerVisible = isMiniPlayerVisible,
                isMiniAlphaVisible = isMiniAlphaVisible,
                isWatchMiniPlayerVisible = isWatchMiniPlayerVisible,
                animatedMiniBottomPadding = animatedMiniBottomPadding,
                miniGlass = miniGlass,
                miniBackdrop = miniBackdrop,
                shouldHideStaticArtworkForMorph = shouldHideStaticArtworkForMorph,
                metadataWorkActivated = metadataWorkActivated,
                onExpand = {
                    expanded = true
                    sheetController.expandTo(true, faceStyle = activeFaceStyle)
                },
            )

            if (showTvBar && !isSheetActive) {
                val clearance = if (isMiniPlayerVisible) 78.dp else 0.dp
                com.neonsong.app.ui.desktop.TvPlaybackBar(
                    Modifier.align(Alignment.BottomCenter)
                        .padding(horizontal = 14.dp)
                        .padding(bottom = animatedMiniBottomPadding + navBarBottom + clearance),
                )
            }

            PlayerHostFloatingMiniOverlays(
                viewModel = viewModel,
                state = state,
                buttonNowPlayingEnabled = settings.buttonNowPlayingEnabled,
                activeDownloadsCount = activeDownloads.size,
                latestDownloadProgressPercent = activeDownloads.firstOrNull()?.progressPercent ?: 0,
                expanded = expanded,
                isInPipMode = isInPipMode,
                isWatchPlayerActive = isWatchPlayerActive,
                metadataWorkActivated = metadataWorkActivated,
                onExpand = {
                    expanded = true
                    sheetController.expandTo(true, faceStyle = activeFaceStyle)
                },
            )

            var playerDismissProgress by remember { mutableFloatStateOf(0f) }
            val isPlayerExpanded = (expanded || sheetController.isExpanded || sheetController.progress.value > 0.5f) && !isVideoFullscreen && !isInPipMode && state.current != null

            PredictiveBackHandler(enabled = isPlayerExpanded) { progressFlow: Flow<BackEventCompat> ->
                try {
                    progressFlow.collect { backEvent ->
                        playerDismissProgress = backEvent.progress
                    }
                    if (currentTab != FullPlayerTab.NOW_PLAYING) {
                        currentTab = FullPlayerTab.NOW_PLAYING
                    } else {
                        expanded = false
                        sheetController.expandTo(false, faceStyle = activeFaceStyle)
                    }
                    playerDismissProgress = 0f
                } catch (_: CancellationException) {
                    playerDismissProgress = 0f
                }
            }

            PlayerHostExpandedSheetLayer(
                viewModel = viewModel,
                state = state,
                sheetController = sheetController,
                activeFaceStyle = activeFaceStyle,
                isInPipMode = isInPipMode,
                isWatchPlayerActive = isWatchPlayerActive,
                isSheetActive = isSheetActive,
                isSheetSettledExpanded = isSheetSettledExpanded,
                expanded = expanded,
                currentTab = currentTab,
                onTabChange = { currentTab = it },
                isVideoMode = isVideoMode,
                isVideoFullscreen = isVideoFullscreen,
                onVideoFullscreenChange = { isVideoFullscreen = it },
                videoScalingMode = videoScalingMode,
                onVideoScalingModeChange = { videoScalingMode = it },
                onOpenVideoQuality = { showVideoQualityDialog = true },
                onToggleVideoMode = {
                    preferVideoCanvas = true
                    isVideoMode = !isVideoMode
                },
                onSetVideoMode = { isVideoMode = it },
                onCloseVideoMode = {
                    isVideoFullscreen = false
                    isVideoMode = false
                },
                activeVideoId = activeVideoId,
                playerDismissProgress = playerDismissProgress,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                totalTravelPx = totalTravelPx,
                sheetClipShape = sheetClipShape,
                shouldHideStaticArtworkForMorph = shouldHideStaticArtworkForMorph,
                onCollapse = collapsePlayerSheet,
                onOpenArtist = { artist ->
                    collapsePlayerSheet()
                    viewModel.openArtist(artist)
                },
                topBarVisible = topBarVisible,
                playerControlsVisible = bottomControlsVisible,
                bottomDockVisible = bottomDockVisible,
                autoHidePlayerControlsEnabled = autoHideFullPlayer,
                onSetAutoHidePlayerControlsEnabled = viewModel::setAutoHidePlayerControlsEnabled,
                onPlayerInteraction = { controlsInteractionTick++ },
                onToggleBottomDock = {
                    if (!bottomControlsVisible) {
                        topBarVisible = true
                        bottomControlsVisible = true
                        bottomDockVisible = false
                        if (hasActiveVideo) videoHudVisible = true
                    } else {
                        bottomDockVisible = !bottomDockVisible
                    }
                    controlsInteractionTick++
                },
                onTogglePlayerControls = {
                    val nextVisible = !bottomControlsVisible
                    bottomControlsVisible = nextVisible
                    bottomDockVisible = nextVisible
                    topBarVisible = nextVisible
                    if (hasActiveVideo) videoHudVisible = nextVisible
                    controlsInteractionTick++
                },
                onShowPlayerControls = {
                    topBarVisible = true
                    bottomControlsVisible = true
                    bottomDockVisible = true
                    if (hasActiveVideo) videoHudVisible = true
                    controlsInteractionTick++
                },
                onScrubbingChange = { isPlayerScrubbing = it },
                onDialogVisibilityChange = { isPlayerDialogOpen = it },
            )

            // 4. Floating Morph Card (Audio Artwork + Video Surface + Fullscreen HUD + PiP)
            if (videoPresentation?.canvas != true &&
                (currentTab == FullPlayerTab.NOW_PLAYING || isVideoFullscreen || isInPipMode)
            ) {
                state.current?.let { currentTrack ->
                    FloatingMorphArtworkOverlay(
                        track = currentTrack,
                        prevTrack = prevQueueTrack,
                        nextTrack = nextQueueTrack,
                        sheetController = sheetController,
                        isPlaying = state.isPlaying,
                        isMiniPlayerVisible = isMiniPlayerVisible,
                        progressState = viewModel.progressState,
                        isVideoMode = isVideoMode,
                        activeVideoId = activeVideoId,
                        musicPlayer = viewModel.player,
                        videoFullscreen = isVideoFullscreen,
                        isInPipMode = isInPipMode,
                        onEnterPipMode = enterPipMode,
                        videoScalingMode = when {
                            isInPipMode -> VideoScalingMode.FIT
                            isVideoFullscreen -> fullscreenScale
                            else -> videoScalingMode
                        },
                        onToggleVideoScalingMode = {
                            if (isVideoFullscreen) {
                                fullscreenScale = fullscreenScale.next(fullscreen = true)
                            } else {
                                videoScalingMode = videoScalingMode.next(fullscreen = false)
                            }
                        },
                        videoQualityLabel = (syncedVideoUiState as? SyncedVideoUiState.Ready)?.currentQualityLabel ?: "Auto",
                        onOpenVideoQuality = { showVideoQualityDialog = true },
                        onSetVideoFullscreen = { isVideoFullscreen = it },
                        onCloseVideoMode = {
                            isVideoFullscreen = false
                            isVideoMode = false
                        },
                        isAudioMorphActive = isAudioMorphActive,
                        isCardHiddenForCanvas = isSpotifyFullscreenCanvasOverlay,
                        playerFaceStyle = activeFaceStyle,
                        sleeveCanvas = null,
                        ambientColor = MaterialTheme.colorScheme.primary,
                        ambientCompanion = MaterialTheme.colorScheme.tertiary,
                        videoHudVisible = videoHudVisible,
                        onPlayerInteraction = { controlsInteractionTick++ },
                        onToggleBottomDock = {
                            if (!bottomControlsVisible) {
                                topBarVisible = true
                                bottomControlsVisible = true
                                bottomDockVisible = false
                                if (hasActiveVideo) videoHudVisible = true
                            } else {
                                bottomDockVisible = !bottomDockVisible
                            }
                            controlsInteractionTick++
                        },
                        onToggleVideoHud = {
                            val nextVisible = !(videoHudVisible && bottomControlsVisible && topBarVisible)
                            videoHudVisible = nextVisible
                            bottomControlsVisible = nextVisible
                            bottomDockVisible = nextVisible
                            topBarVisible = nextVisible
                            controlsInteractionTick++
                        },
                        onShowVideoHud = {
                            videoHudVisible = true
                            topBarVisible = true
                            bottomControlsVisible = true
                            bottomDockVisible = true
                            controlsInteractionTick++
                        },
                        lyricsStateFlow = viewModel.lyricsState,
                        lyricsOffsetMsFlow = viewModel.liveLyricsOffsetMs,
                        inlinePlayerLyricsEnabled = settings.inlinePlayerLyricsEnabled,
                        playbackSpeed = fullPlayerState.speed,
                        onOpenLyricsTab = { currentTab = FullPlayerTab.LYRICS },
                    )
                }
            }

            PlayerHostBottomNavDock(
                isSheetSettledExpanded = isSheetSettledExpanded,
                isInPipMode = isInPipMode,
                isWatchPlayerActive = isWatchPlayerActive,
                showBottomNavSlot = showBottomNavSlot,
                hasBottomNavigation = hasBottomNavigation,
                navEnterExitProgressState = navEnterExitProgressState,
                sheetController = sheetController,
                bottomNavSlot = bottomNavSlot,
            )

            PlayerHostModalDialogs(
                viewModel = viewModel,
                playlistTrack = playlistTrack,
                onDismissPlaylistTrack = { playlistTrack = null },
                syncedVideoUiState = syncedVideoUiState,
                showVideoQualityDialog = showVideoQualityDialog,
                onDismissVideoQualityDialog = { showVideoQualityDialog = false },
                onSelectQuality = syncedVideoViewModel::selectQuality,
                isInPipMode = isInPipMode,
            )
        }
    }
}


internal fun Flow<com.neonsong.app.ui.watch.WatchEngineState>.activeWatchVideo(): Flow<Boolean> =
    map { it.hasActiveVideo }.distinctUntilChanged()
