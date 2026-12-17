package com.neonsong.app.ui.watch

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.util.Rational
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Brush
import com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.NeonLoadingWave
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.neonsong.app.data.watch.WatchChapter
import com.neonsong.app.data.watch.WatchCommentsPage
import com.neonsong.app.data.watch.WatchLikeStatus
import com.neonsong.app.data.watch.WatchPlaybackSourceSelector
import com.neonsong.app.data.watch.WatchQueueState
import com.neonsong.app.data.watch.WatchStreamBundle
import com.neonsong.app.data.watch.WatchUrlAndTimeUtils
import com.neonsong.app.ui.common.ExpressiveLoadingIndicator
import com.neonsong.app.ui.common.NeonPopupCardDialog
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.safeDrawingBottomPadding
import com.neonsong.app.ui.theme.LiquidGlassChip
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.GlassTonalActionButton as FilledTonalButton
import kotlinx.coroutines.delay

private val WatchSpeeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

/**
 * Full-featured standalone general YouTube Watch Player.
 * Supports DASH HD/4K MergingMediaSource, SponsorBlock, Queue Next/Prev + Auto-Play Next,
 * Like/Dislike, Watch Later, Channel Subscribe + navigation, Comments sheet, Chapters, and PiP.
 */
@OptIn(UnstableApi::class)
@Composable
fun WatchPlayerScreen(
    videoId: String,
    initialTitle: String = "",
    initialChannel: String = "",
    initialThumbnailUrl: String? = null,
    onBack: () -> Unit,
    onOpenChannel: (channelIdOrUrl: String, name: String, avatarUrl: String?) -> Unit = { _, _, _ -> },
    viewModel: WatchPlayerViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val liveState = viewModel.uiState.collectAsStateWithLifecycle()
    val uiState by remember(liveState) {
        derivedStateOf(structuralEqualityPolicy()) { liveState.value.withoutProgress() }
    }
    val queueState by viewModel.queueState.collectAsStateWithLifecycle()

    val activity = remember(view) {
        generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()
    }
    val audioManager = remember(view.context) {
        view.context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    val configuration = LocalConfiguration.current
    val wide = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val phone = configuration.smallestScreenWidthDp < 600
    var isFullscreen by rememberSaveable { mutableStateOf(false) }
    var exitedFullscreen by rememberSaveable { mutableStateOf(false) }
    var isZoomFill by remember { mutableStateOf(false) }
    var isInPipMode by remember {
        mutableStateOf(activity?.isInPictureInPictureMode == true)
    }
    var controlsVisible by remember { mutableStateOf(true) }
    var isScreenLocked by remember { mutableStateOf(false) }
    var showUnlockHint by remember { mutableStateOf(false) }
    var isRendered by remember { mutableStateOf(uiState.hasRenderedFirstFrame) }
    var isUserScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    val exoPlayer = remember(viewModel) { viewModel.getOrCreatePlayer() }
    var videoRatio by remember(exoPlayer) { mutableFloatStateOf(exoPlayer.videoSize.displayRatio()) }
    val isPlaying = uiState.isPlaying
    val isBuffering = uiState.isBuffering
    val hasEnded = uiState.isEnded
    val playerErrorMessage = uiState.playerError
    val durationMs = uiState.durationMs

    LaunchedEffect(uiState.activeVideoId, uiState.hasRenderedFirstFrame) {
        isRendered = uiState.hasRenderedFirstFrame || exoPlayer.playbackState == Player.STATE_READY
    }

    var showQualityDialog by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showChaptersDialog by remember { mutableStateOf(false) }
    var showQueueDialog by remember { mutableStateOf(false) }
    var showCommentsDialog by remember { mutableStateOf(false) }
    var showDescriptionExpanded by remember { mutableStateOf(false) }
    var showCastSheet by remember { mutableStateOf(false) }
    val liveCastState = viewModel.castState.collectAsStateWithLifecycle()
    val castSummary by remember(liveCastState) {
        derivedStateOf(structuralEqualityPolicy()) { liveCastState.value.copy(positionMs = 0L) }
    }
    LaunchedEffect(viewModel) {
        viewModel.castHub.initialize()
    }

    var brightnessHud by remember { mutableFloatStateOf(-1f) }
    var volumeHud by remember { mutableFloatStateOf(-1f) }
    var doubleTapFeedback by remember { mutableStateOf<String?>(null) }
    var doubleTapAccumulatedSec by remember { mutableIntStateOf(0) }
    var doubleTapSideRight by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(uiState.toastMessage) {
        val msg = uiState.toastMessage
        if (!msg.isNullOrBlank()) {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    // PiP change monitor
    DisposableEffect(activity) {
        val compActivity = activity as? ComponentActivity
        if (compActivity == null) {
            onDispose { }
        } else {
            val listener = Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { info ->
                isInPipMode = info.isInPictureInPictureMode
            }
            compActivity.addOnPictureInPictureModeChangedListener(listener)
            onDispose {
                compActivity.removeOnPictureInPictureModeChangedListener(listener)
            }
        }
    }

    // Coordinate Watch Player active state so PlayerHost suppresses Music overlays/PiP
    DisposableEffect(videoId) {
        viewModel.sessionCoordinator.setWatchPlayerActive(true, videoId)
        onDispose {
            viewModel.sessionCoordinator.setWatchPlayerActive(false)
        }
    }

    // Restore original window brightness override on player disposal
    DisposableEffect(activity) {
        val originalBrightness = activity?.window?.attributes?.screenBrightness
        onDispose {
            if (activity != null && originalBrightness != null) {
                val lp = activity.window?.attributes
                if (lp != null && lp.screenBrightness != originalBrightness) {
                    lp.screenBrightness = originalBrightness
                    activity.window.attributes = lp
                }
            }
        }
    }

    LaunchedEffect(videoId) {
        viewModel.openInitialVideo(
            videoId = videoId,
            title = initialTitle,
            channel = initialChannel,
            thumbnailUrl = initialThumbnailUrl,
        )
    }

    val loadState = uiState.loadState

    // App-scoped WatchPlaybackEngine manages ExoPlayer lifecycle, caching, SponsorBlock,
    // foreground service (screen-off + Mini-Player audio), and Auto-Play Next transitions.
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                videoRatio = videoSize.displayRatio()
            }

            override fun onRenderedFirstFrame() {
                isRendered = true
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
        }
    }

    // Capture the host policy once. A return to inline playback must also work
    // while a phone is held sideways and Android auto-rotate is enabled.
    val originalOrientation = remember(activity) { activity?.requestedOrientation }
    val windowed = isInPipMode || activity?.isInMultiWindowMode == true
    DisposableEffect(activity, view) {
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        val behavior = controller?.systemBarsBehavior
        onDispose {
            if (originalOrientation != null) activity?.requestedOrientation = originalOrientation
            if (behavior != null) controller.systemBarsBehavior = behavior
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(activity, isFullscreen, exitedFullscreen, phone, windowed) {
        if (activity == null || originalOrientation == null) return@LaunchedEffect
        val orientation = watchOrientation(originalOrientation, isFullscreen, exitedFullscreen && phone, windowed)
        if (orientation != activity.requestedOrientation) activity.requestedOrientation = orientation
        val controller = WindowCompat.getInsetsController(activity.window, view)
        if (isFullscreen && !windowed) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun leaveFullscreen() {
        isFullscreen = false
        exitedFullscreen = true
        isZoomFill = false
        controlsVisible = true
        isUserScrubbing = false
    }

    BackHandler {
        when {
            isScreenLocked -> {
                isScreenLocked = false
                controlsVisible = true
            }
            showCommentsDialog -> showCommentsDialog = false
            showQueueDialog -> showQueueDialog = false
            isFullscreen -> leaveFullscreen()
            viewModel.stepBackInHistory() -> Unit
            else -> onBack()
        }
    }

    LaunchedEffect(isZoomFill) {
        exoPlayer.setVideoScalingMode(
            if (isZoomFill) {
                C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            } else {
                C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            },
        )
    }

    LaunchedEffect(showUnlockHint) {
        if (showUnlockHint) {
            delay(2_200L)
            showUnlockHint = false
        }
    }

    LaunchedEffect(uiState.skippedSegmentBanner) {
        if (uiState.skippedSegmentBanner != null) {
            delay(4_500L)
            viewModel.dismissSkippedBanner()
        }
    }
    LaunchedEffect(brightnessHud) {
        if (brightnessHud >= 0f) {
            delay(1_100L)
            brightnessHud = -1f
        }
    }
    LaunchedEffect(volumeHud) {
        if (volumeHud >= 0f) {
            delay(1_100L)
            volumeHud = -1f
        }
    }
    LaunchedEffect(doubleTapFeedback) {
        if (doubleTapFeedback != null) {
            delay(750L)
            doubleTapFeedback = null
            doubleTapAccumulatedSec = 0
        }
    }
    LaunchedEffect(controlsVisible, isPlaying, isUserScrubbing, isFullscreen) {
        if (controlsVisible && isPlaying && !isUserScrubbing && isFullscreen) {
            delay(3_500L)
            controlsVisible = false
        }
    }

    val enterPip: () -> Unit = remember(activity) {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
                runCatching {
                    val params = PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .build()
                    activity.enterPictureInPictureMode(params)
                }
            }
        }
    }

    val readyBundle = (loadState as? WatchPlayerLoadState.Ready)?.bundle
    val readySelection = (loadState as? WatchPlayerLoadState.Ready)?.selection
    val readyHeight = (loadState as? WatchPlayerLoadState.Ready)?.selectedHeight

    val shownPosition = remember(liveState, durationMs) {
        derivedStateOf(structuralEqualityPolicy()) {
            if (isUserScrubbing && durationMs > 0L) (scrubFraction * durationMs).toLong()
            else liveState.value.positionMs
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isFullscreen || isInPipMode) Color.Black else MaterialTheme.colorScheme.background),
    ) {
        // Video Viewport Box
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isFullscreen || isInPipMode) Modifier.fillMaxSize()
                    else Modifier
                        .background(Color.Black)
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                        )
                        .then(if (wide) Modifier.fillMaxHeight(.57f) else Modifier.aspectRatio(16f / 9f)),
                )
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                modifier = if (isZoomFill) Modifier.fillMaxSize() else Modifier.aspectRatio(videoRatio),
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        exoPlayer.setVideoSurfaceView(this)
                    }
                },
                update = { surface ->
                    exoPlayer.setVideoSurfaceView(surface)
                },
                onRelease = { surface ->
                    exoPlayer.clearVideoSurfaceView(surface)
                },
            )

            if ((!isRendered || castSummary.isCastingToChromecast) && !uiState.initialThumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = remember(uiState.initialThumbnailUrl) {
                        ImageRequest.Builder(context)
                            .data(uiState.initialThumbnailUrl)
                            .crossfade(true)
                            .build()
                    },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (castSummary.isCastingToChromecast && !isInPipMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.56f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!controlsVisible) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 24.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xFF38BDF8).copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.55f)),
                                modifier = Modifier.size(52.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Filled.CastConnected,
                                        contentDescription = null,
                                        tint = Color(0xFFBAE6FD),
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                            }
                            Text(
                                text = "Casting to ${castSummary.chromecastDeviceName}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            val watchBadge = readySelection?.qualityLabel ?: castSummary.qualityBadge
                            if (watchBadge.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color.White.copy(alpha = 0.16f),
                                ) {
                                    Text(
                                        text = watchBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!isInPipMode) {
                // Gesture zones (Left: -10s / Brightness, Right: +10s / Volume)
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .pointerInput(uiState.activeVideoId, isScreenLocked) {
                                detectTapGestures(
                                    onTap = {
                                        if (isScreenLocked) showUnlockHint = true
                                        else controlsVisible = !controlsVisible
                                    },
                                    onDoubleTap = {
                                        if (isScreenLocked) {
                                            showUnlockHint = true
                                            return@detectTapGestures
                                        }
                                        viewModel.seekBy(-10_000L)
                                        val nextAcc = if (doubleTapSideRight == false) doubleTapAccumulatedSec + 10 else 10
                                        doubleTapAccumulatedSec = nextAcc
                                        doubleTapFeedback = "-${nextAcc}s"
                                        doubleTapSideRight = false
                                    },
                                )
                            }
                            .pointerInput(uiState.activeVideoId, isScreenLocked) {
                                detectVerticalDragGestures { change, dragAmount ->
                                    if (isScreenLocked) return@detectVerticalDragGestures
                                    change.consume()
                                    if (activity != null) {
                                        val lp = activity.window.attributes
                                        val cur = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                                        val next = (cur - dragAmount / 500f).coerceIn(0.02f, 1.0f)
                                        lp.screenBrightness = next
                                        activity.window.attributes = lp
                                        brightnessHud = next
                                    }
                                }
                            },
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .pointerInput(uiState.activeVideoId, isScreenLocked) {
                                detectTapGestures(
                                    onTap = {
                                        if (isScreenLocked) showUnlockHint = true
                                        else controlsVisible = !controlsVisible
                                    },
                                    onDoubleTap = {
                                        if (isScreenLocked) {
                                            showUnlockHint = true
                                            return@detectTapGestures
                                        }
                                        viewModel.seekBy(10_000L)
                                        val nextAcc = if (doubleTapSideRight == true) doubleTapAccumulatedSec + 10 else 10
                                        doubleTapAccumulatedSec = nextAcc
                                        doubleTapFeedback = "+${nextAcc}s"
                                        doubleTapSideRight = true
                                    },
                                )
                            }
                            .pointerInput(uiState.activeVideoId, isScreenLocked) {
                                var dragStartFraction: Float? = null
                                var accumulatedDragPx = 0f
                                var lastAppliedVolume = -1
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        if (!isScreenLocked && audioManager != null) {
                                            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                            val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                            dragStartFraction = cur.toFloat() / max.toFloat()
                                            accumulatedDragPx = 0f
                                            lastAppliedVolume = cur
                                        }
                                    },
                                    onDragEnd = {
                                        dragStartFraction = null
                                        accumulatedDragPx = 0f
                                        lastAppliedVolume = -1
                                    },
                                    onDragCancel = {
                                        dragStartFraction = null
                                        accumulatedDragPx = 0f
                                        lastAppliedVolume = -1
                                    },
                                ) { change, dragAmount ->
                                    if (isScreenLocked) return@detectVerticalDragGestures
                                    change.consume()
                                    if (audioManager != null) {
                                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        val startFraction = dragStartFraction ?: run {
                                            val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                            lastAppliedVolume = cur
                                            (cur.toFloat() / max.toFloat()).also { dragStartFraction = it }
                                        }
                                        val zoneHeight = size.height.coerceAtLeast(1).toFloat()
                                        accumulatedDragPx = (accumulatedDragPx + dragAmount).coerceIn(
                                            (startFraction - 1f) * zoneHeight,
                                            startFraction * zoneHeight,
                                        )
                                        val targetFraction = (startFraction - accumulatedDragPx / zoneHeight).coerceIn(0f, 1f)
                                        val next = kotlin.math.round(targetFraction * max).toInt().coerceIn(0, max)
                                        if (next != lastAppliedVolume) {
                                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                            lastAppliedVolume = next
                                        }
                                        volumeHud = next.toFloat() / max.toFloat()
                                    }
                                }
                            },
                    )
                }

                // Screen Lock Badge when locked
                androidx.compose.animation.AnimatedVisibility(
                    visible = isScreenLocked && showUnlockHint,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
                ) {
                    Surface(
                        onClick = {
                            isScreenLocked = false
                            showUnlockHint = false
                            controlsVisible = true
                        },
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.80f),
                        border = BorderStroke(0.9.dp, Color.White.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Filled.LockOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Text("Screen Locked • Tap to Unlock", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }

                val activeErrMsg = (loadState as? WatchPlayerLoadState.Error)?.message ?: playerErrorMessage
                val showBuffering = activeErrMsg == null && (loadState is WatchPlayerLoadState.Loading || isBuffering)
                if (showBuffering) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = if (!isRendered) 0.45f else 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        NeonLoadingWave(Modifier.size(64.dp, 28.dp), color = Color.White)
                    }
                } else if (activeErrMsg != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.78f))
                            .padding(20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(activeErrMsg, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (queueState.hasNext) {
                                    FilledTonalButton(onClick = {
                                        viewModel.playNextInQueue()
                                    }) {
                                        Text("Skip Next")
                                    }
                                }
                                FilledTonalButton(onClick = {
                                    viewModel.retryCurrentVideo()
                                }) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Reload Stream")
                                }
                            }
                        }
                    }
                } else if (hasEnded && !controlsVisible) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FilledTonalButton(onClick = {
                            exoPlayer.seekTo(0L)
                            exoPlayer.play()
                        }) {
                            Icon(Icons.Filled.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Replay")
                        }
                    }
                }

                // Brightness / Volume HUD
                androidx.compose.animation.AnimatedVisibility(
                    visible = brightnessHud >= 0f,
                    enter = fadeIn() + scaleIn(initialScale = 0.9f),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 24.dp),
                ) {
                    WatchMeterHud(icon = Icons.Filled.LightMode, fraction = brightnessHud)
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = volumeHud >= 0f,
                    enter = fadeIn() + scaleIn(initialScale = 0.9f),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 24.dp),
                ) {
                    val vIcon = when {
                        volumeHud <= 0.01f -> Icons.AutoMirrored.Filled.VolumeMute
                        volumeHud < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
                        else -> Icons.AutoMirrored.Filled.VolumeUp
                    }
                    WatchMeterHud(icon = vIcon, fraction = volumeHud)
                }

                // Double Tap Seek Feedback
                androidx.compose.animation.AnimatedVisibility(
                    visible = doubleTapFeedback != null,
                    enter = fadeIn() + scaleIn(initialScale = 0.85f),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(if (doubleTapSideRight == true) Alignment.CenterEnd else Alignment.CenterStart)
                        .padding(horizontal = 36.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.72f),
                        border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.28f)),
                    ) {
                        Text(
                            text = doubleTapFeedback.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }

                // SponsorBlock Skip Undo Pill
                androidx.compose.animation.AnimatedVisibility(
                    visible = uiState.skippedSegmentBanner != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, bottom = if (controlsVisible) 58.dp else 14.dp),
                ) {
                    val skipped = uiState.skippedSegmentBanner
                    if (skipped != null) {
                        Surface(
                            onClick = {
                                viewModel.undoSponsorSkip()
                            },
                            shape = RoundedCornerShape(50),
                            color = Color(0xFF1B5E20).copy(alpha = 0.92f),
                            border = BorderStroke(0.8.dp, Color(0xFF69F0AE).copy(alpha = 0.65f)),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Filled.FastForward, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Text(
                                    text = "Skipped ${skipped.displayLabel} • Tap to Undo",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }

                // Controls Overlay
                androidx.compose.animation.AnimatedVisibility(
                    visible = controlsVisible && !isScreenLocked && loadState !is WatchPlayerLoadState.Error && playerErrorMessage == null,
                    enter = fadeIn(tween(ExpressiveMotion.Quick)),
                    exit = fadeOut(tween(180)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    val scrim = remember {
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.68f),
                            0.44f to Color.Black.copy(alpha = 0.12f),
                            0.56f to Color.Black.copy(alpha = 0.12f),
                            1f to Color.Black.copy(alpha = 0.74f),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(scrim)
                            .then(if (isFullscreen) Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                                .padding(horizontal = 12.dp) else Modifier),
                    ) {
                        // Top Row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {
                                    if (isFullscreen) leaveFullscreen()
                                    else if (!viewModel.stepBackInHistory()) onBack()
                                },
                                modifier = Modifier.size(if (isFullscreen) 48.dp else 36.dp),
                            ) {
                                Icon(
                                    imageVector = if (isFullscreen) Icons.AutoMirrored.Filled.ArrowBack else Icons.Filled.KeyboardArrowDown,
                                    contentDescription = if (isFullscreen) "Exit fullscreen" else "Minimize to Mini-Player",
                                    tint = Color.White,
                                )
                            }
                            if (isFullscreen) {
                                Text(
                                    text = readyBundle?.title ?: uiState.initialTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            Surface(
                                onClick = viewModel::toggleAutoPlayNext,
                                shape = RoundedCornerShape(50),
                                color = if (queueState.autoPlayNext) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.34f)
                                } else {
                                    Color.Black.copy(alpha = 0.44f)
                                },
                                modifier = Modifier.padding(end = 5.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayCircle,
                                        contentDescription = "Autoplay",
                                        tint = if (queueState.autoPlayNext) Color.White else Color.White.copy(alpha = 0.68f),
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = if (queueState.autoPlayNext) "Auto ON" else "Auto OFF",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                            }
                            Surface(
                                onClick = viewModel::toggleSponsorBlock,
                                shape = RoundedCornerShape(50),
                                color = if (uiState.sponsorBlockEnabled) {
                                    Color(0xFF00C853).copy(alpha = 0.25f)
                                } else {
                                    Color.White.copy(alpha = 0.14f)
                                },
                                modifier = Modifier.padding(end = 4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Shield,
                                        contentDescription = "SponsorBlock",
                                        tint = if (uiState.sponsorBlockEnabled) Color(0xFF69F0AE) else Color.White.copy(alpha = 0.7f),
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = if (uiState.sponsorBlockEnabled) "SB" else "SB Off",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    isScreenLocked = true
                                    controlsVisible = false
                                    showUnlockHint = true
                                },
                                modifier = Modifier.size(if (isFullscreen) 48.dp else 34.dp),
                            ) {
                                Icon(Icons.Filled.Lock, contentDescription = "Lock screen", tint = Color.White, modifier = Modifier.size(if (isFullscreen) 24.dp else 19.dp))
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                IconButton(onClick = enterPip, modifier = Modifier.size(if (isFullscreen) 48.dp else 34.dp)) {
                                    Icon(Icons.Filled.PictureInPictureAlt, contentDescription = "PiP", tint = Color.White, modifier = Modifier.size(if (isFullscreen) 24.dp else 19.dp))
                                }
                            }
                            IconButton(onClick = { isZoomFill = !isZoomFill }, modifier = Modifier.size(if (isFullscreen) 48.dp else 34.dp)) {
                                Icon(
                                    if (isZoomFill) Icons.Filled.ZoomOut else Icons.Filled.ZoomIn,
                                    contentDescription = if (isZoomFill) "Fit video" else "Zoom to fill",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isFullscreen) 24.dp else 19.dp),
                                )
                            }
                            IconButton(onClick = { showCastSheet = true }, modifier = Modifier.size(if (isFullscreen) 48.dp else 34.dp)) {
                                Icon(
                                    if (castSummary.isAnyCastActive) Icons.Filled.CastConnected else Icons.Filled.Cast,
                                    contentDescription = "Cast & TV Display",
                                    tint = if (castSummary.isAnyCastActive) Color(0xFF7DD3FC) else Color.White,
                                    modifier = Modifier.size(if (isFullscreen) 24.dp else 19.dp),
                                )
                            }
                            Surface(
                                onClick = { showQualityDialog = true },
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.18f),
                            ) {
                                Text(
                                    text = readySelection?.qualityLabel ?: "Auto",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }

                        // Center Play / Seek / Prev / Next Row
                        Row(
                            modifier = Modifier.align(Alignment.Center).widthIn(max = if (isFullscreen) 432.dp else 340.dp).fillMaxWidth(0.94f),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val sideSize = if (isFullscreen) 56.dp else 48.dp
                            if (queueState.hasPrevious) {
                                WatchTransportButton(Icons.Filled.SkipPrevious, "Previous video", isFullscreen) {
                                    viewModel.playPreviousInQueue()
                                }
                            } else Spacer(Modifier.size(sideSize))
                            WatchTransportButton(Icons.Filled.Replay10, "Rewind 10s", isFullscreen) {
                                viewModel.seekBy(-10_000L)
                            }
                            if (showBuffering) {
                                Spacer(Modifier.size(if (isFullscreen) 72.dp else 56.dp))
                            } else {
                                Surface(
                                    onClick = { viewModel.togglePlayPause() },
                                    shape = CircleShape,
                                    color = Color.White.copy(alpha = .96f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                                    modifier = Modifier.size(if (isFullscreen) 72.dp else 56.dp),
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Crossfade(isPlaying, animationSpec = tween(130), label = "Play or pause") { playing ->
                                            Icon(
                                                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                                contentDescription = if (playing) "Pause" else "Play",
                                                tint = Color.Black,
                                                modifier = Modifier.size(if (isFullscreen) 42.dp else 34.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            WatchTransportButton(Icons.Filled.Forward10, "Forward 10s", isFullscreen) {
                                viewModel.seekBy(10_000L)
                            }
                            if (queueState.hasNext) {
                                WatchTransportButton(Icons.Filled.SkipNext, "Next video", isFullscreen) {
                                    viewModel.playNextInQueue()
                                }
                            } else Spacer(Modifier.size(sideSize))
                        }

                        // Bottom Timeline & Fullscreen Row
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            val dur = durationMs.coerceAtLeast(1L)
                            val accentColor = MaterialTheme.colorScheme.primary
                            val segments = readyBundle?.sponsorSegments.orEmpty()
                            var scrubberWidthPx by remember { mutableIntStateOf(1) }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp)
                                    .onSizeChanged { scrubberWidthPx = it.width.coerceAtLeast(1) }
                                    .pointerInput(durationMs) {
                                        detectTapGestures { offset ->
                                            if (durationMs > 0L) {
                                                val frac = (offset.x / scrubberWidthPx.toFloat()).coerceIn(0f, 1f)
                                                viewModel.seekTo((frac * durationMs).toLong())
                                                scrubFraction = frac
                                            }
                                        }
                                    }
                                    .pointerInput(durationMs) {
                                        detectHorizontalDragGestures(
                                            onDragStart = { offset ->
                                                isUserScrubbing = true
                                                scrubFraction = (offset.x / scrubberWidthPx.toFloat()).coerceIn(0f, 1f)
                                            },
                                            onHorizontalDrag = { change, _ ->
                                                change.consume()
                                                scrubFraction = (change.position.x / scrubberWidthPx.toFloat()).coerceIn(0f, 1f)
                                            },
                                            onDragEnd = {
                                                if (durationMs > 0L) {
                                                    viewModel.seekTo((scrubFraction * durationMs).toLong())
                                                }
                                                isUserScrubbing = false
                                            },
                                            onDragCancel = {
                                                isUserScrubbing = false
                                            },
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(16.dp),
                                ) {
                                    val barHeight = if (isUserScrubbing) 5.dp.toPx() else 3.5.dp.toPx()
                                    val topY = (size.height - barHeight) / 2f
                                    val radius = CornerRadius(barHeight / 2f, barHeight / 2f)
                                    // Inactive background track
                                    drawRoundRect(
                                        color = Color.White.copy(alpha = 0.28f),
                                        topLeft = Offset(0f, topY),
                                        size = Size(size.width, barHeight),
                                        cornerRadius = radius,
                                    )
                                    // Played progress track
                                    val sliderVal = if (isUserScrubbing) scrubFraction else (shownPosition.value.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                                    val playedWidth = (size.width * sliderVal).coerceIn(0f, size.width)
                                    if (playedWidth > 0f) {
                                        drawRoundRect(
                                            color = accentColor,
                                            topLeft = Offset(0f, topY),
                                            size = Size(playedWidth, barHeight),
                                            cornerRadius = radius,
                                        )
                                    }
                                    // SponsorBlock markers embedded directly inside the track
                                    if (uiState.sponsorBlockEnabled && segments.isNotEmpty() && durationMs > 0L) {
                                        segments.forEach { seg ->
                                            val startFrac = (seg.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                                            val endFrac = (seg.endMs.toFloat() / durationMs.toFloat()).coerceIn(startFrac, 1f)
                                            val w = ((endFrac - startFrac) * size.width).coerceAtLeast(3.dp.toPx())
                                            val segColor = when (seg.category.lowercase()) {
                                                "sponsor" -> Color(0xFF00E676)
                                                "selfpromo" -> Color(0xFFFFD740)
                                                "intro", "outro" -> Color(0xFF00E5FF)
                                                else -> Color(0xFFB388FF)
                                            }
                                            drawRect(
                                                color = segColor,
                                                topLeft = Offset(startFrac * size.width, topY),
                                                size = Size(w, barHeight),
                                            )
                                        }
                                    }
                                    // Sleek YouTube-style circular thumb
                                    val thumbRadius = if (isUserScrubbing) 8.dp.toPx() else 6.dp.toPx()
                                    drawCircle(
                                        color = accentColor,
                                        radius = thumbRadius,
                                        center = Offset(playedWidth, size.height / 2f),
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                WatchElapsedTime({ shownPosition.value }, durationMs, readyBundle?.isLive == true)
                                Spacer(Modifier.weight(1f))
                                if (isFullscreen) {
                                    Surface(
                                        onClick = { showSpeedDialog = true },
                                        shape = RoundedCornerShape(50),
                                        color = Color.White.copy(alpha = 0.16f),
                                    ) {
                                        Text(
                                            text = "${uiState.playbackSpeed}x",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                }
                                IconButton(
                                    onClick = { if (isFullscreen) leaveFullscreen() else isFullscreen = true },
                                    modifier = Modifier.size(if (isFullscreen) 48.dp else 36.dp),
                                ) {
                                    Icon(
                                        if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                        contentDescription = if (isFullscreen) "Exit Fullscreen" else "Fullscreen",
                                        tint = Color.White,
                                    )
                                }
                            }
                        }
                    }
                }
                if (isFullscreen && (loadState is WatchPlayerLoadState.Error || playerErrorMessage != null)) {
                    IconButton(
                        onClick = { leaveFullscreen() },
                        modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Exit fullscreen", tint = Color.White)
                    }
                }
            }
        }

        // Portrait Metadata + Working Creator Row + Like/Dislike/WatchLater/Comments/Queue + Up Next
        if (!isFullscreen && !isInPipMode) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .adaptiveContentWidth(maxWidth = 920.dp),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 14.dp,
                    bottom = safeDrawingBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Title & Stats Header
                item(key = "watch_meta_header") {
                    val bundle = readyBundle
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = bundle?.title ?: uiState.initialTitle.ifBlank { "Loading video…" },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        val metaLine = listOfNotNull(
                            WatchUrlAndTimeUtils.formatViewCount(bundle?.viewCount),
                            bundle?.uploadDateText,
                            readySelection?.videoStream?.let { "${it.displayQuality} • ${it.codecLabel}" },
                        ).joinToString(" • ")
                        if (metaLine.isNotBlank()) {
                            Text(metaLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // Channel Strip (Clickable -> ChannelDetailScreen + Working Subscribe button)
                if (readyBundle != null || uiState.initialChannel.isNotBlank()) {
                    item(key = "watch_channel") {
                        val channelName = readyBundle?.channelName ?: uiState.initialChannel
                        val channelTarget = readyBundle?.channelId
                            ?: WatchUrlAndTimeUtils.extractChannelIdFromUrl(readyBundle?.channelUrl)
                            ?: readyBundle?.channelUrl
                        val avatar = readyBundle?.channelAvatarUrl
                        val subCount = readyBundle?.subscriberCountText

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    shape = SquircleShape(16.dp),
                                    borderWidth = 0.7.dp,
                                    interactive = channelTarget != null,
                                    onClick = if (channelTarget != null) {
                                        {
                                            onOpenChannel(channelTarget, channelName, avatar)
                                        }
                                    } else null,
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ChannelAvatarThumb(url = avatar, name = channelName, size = 38.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = channelName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                                }
                                if (!subCount.isNullOrBlank()) {
                                    Text(subCount, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (readyBundle != null) {
                                Surface(
                                    onClick = viewModel::toggleSubscribeChannel,
                                    shape = CircleShape,
                                    color = if (uiState.isSubscribed) {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                ) {
                                    Text(
                                        text = if (uiState.isSubscribed) "Subscribed" else "Subscribe",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (uiState.isSubscribed) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onPrimary
                                        },
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Quick Interactive Action Bar (Like, Dislike, Watch Later, Comments, Queue, Speed, Quality, SB, Chapters, Description, Share)
                item(key = "watch_action_chips") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val likeText = readyBundle?.likeCount?.takeIf { it > 0L }?.let {
                            WatchUrlAndTimeUtils.formatViewCount(it)?.replace(" views", "")
                        } ?: "Like"
                        LiquidGlassChip(
                            selected = uiState.likeStatus == WatchLikeStatus.LIKE,
                            onClick = { viewModel.toggleLike(WatchLikeStatus.LIKE) },
                            shape = CircleShape,
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Icon(Icons.Filled.ThumbUp, contentDescription = "Like", modifier = Modifier.size(15.dp))
                                    Text(likeText, style = MaterialTheme.typography.labelMedium)
                                }
                            },
                        )
                        LiquidGlassChip(
                            selected = uiState.likeStatus == WatchLikeStatus.DISLIKE,
                            onClick = { viewModel.toggleLike(WatchLikeStatus.DISLIKE) },
                            shape = CircleShape,
                            label = {
                                Icon(Icons.Filled.ThumbDown, contentDescription = "Dislike", modifier = Modifier.size(15.dp))
                            },
                        )
                        LiquidGlassChip(
                            selected = uiState.isInWatchLater,
                            onClick = viewModel::toggleWatchLater,
                            shape = CircleShape,
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Icon(Icons.Filled.WatchLater, contentDescription = "Watch Later", modifier = Modifier.size(15.dp))
                                    Text(if (uiState.isInWatchLater) "Saved" else "Watch Later", style = MaterialTheme.typography.labelMedium)
                                }
                            },
                        )
                        LiquidGlassChip(
                            selected = showCommentsDialog,
                            onClick = {
                                viewModel.loadCommentsIfNeeded()
                                showCommentsDialog = true
                            },
                            shape = CircleShape,
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.Comment, contentDescription = "Comments", modifier = Modifier.size(15.dp))
                                    val cCount = uiState.commentsPage?.totalCount?.takeIf { it > 0 }
                                    Text(if (cCount != null) "Comments ($cCount)" else "Comments", style = MaterialTheme.typography.labelMedium)
                                }
                            },
                        )
                        if (queueState.items.size > 1) {
                            LiquidGlassChip(
                                selected = showQueueDialog,
                                onClick = { showQueueDialog = true },
                                shape = CircleShape,
                                label = {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = "Queue", modifier = Modifier.size(16.dp))
                                        Text("Queue (${queueState.currentIndex + 1}/${queueState.items.size})", style = MaterialTheme.typography.labelMedium)
                                    }
                                },
                            )
                        }
                        LiquidGlassChip(
                            selected = showSpeedDialog || uiState.playbackSpeed != 1.0f,
                            onClick = { showSpeedDialog = true },
                            shape = CircleShape,
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Icon(Icons.Filled.Speed, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Text("${uiState.playbackSpeed}x", style = MaterialTheme.typography.labelMedium)
                                }
                            },
                        )
                        LiquidGlassChip(
                            selected = readyHeight != null,
                            onClick = { showQualityDialog = true },
                            shape = CircleShape,
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Icon(Icons.Filled.HighQuality, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Text(readySelection?.qualityLabel ?: "Auto", style = MaterialTheme.typography.labelMedium)
                                }
                            },
                        )
                        LiquidGlassChip(
                            selected = uiState.sponsorBlockEnabled,
                            onClick = viewModel::toggleSponsorBlock,
                            shape = CircleShape,
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(15.dp))
                                    val sbCount = readyBundle?.sponsorSegments?.size ?: 0
                                    Text(if (sbCount > 0) "SB ($sbCount)" else "SponsorBlock", style = MaterialTheme.typography.labelMedium)
                                }
                            },
                        )
                        LiquidGlassChip(
                            selected = uiState.isLooping,
                            onClick = viewModel::toggleLoop,
                            shape = CircleShape,
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Icon(Icons.Filled.RepeatOne, contentDescription = "Loop", modifier = Modifier.size(15.dp))
                                    Text(if (uiState.isLooping) "Loop On" else "Loop", style = MaterialTheme.typography.labelMedium)
                                }
                            },
                        )
                        if (readyBundle?.chapters?.isNotEmpty() == true) {
                            LiquidGlassChip(
                                selected = false,
                                onClick = { showChaptersDialog = true },
                                shape = CircleShape,
                                label = {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Icon(Icons.Filled.Bookmark, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Text("Chapters (${readyBundle.chapters.size})", style = MaterialTheme.typography.labelMedium)
                                    }
                                },
                            )
                        }
                        if (!readyBundle?.description.isNullOrBlank()) {
                            LiquidGlassChip(
                                selected = showDescriptionExpanded,
                                onClick = { showDescriptionExpanded = !showDescriptionExpanded },
                                shape = CircleShape,
                                label = {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Icon(Icons.Filled.Description, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Text("Description", style = MaterialTheme.typography.labelMedium)
                                    }
                                },
                            )
                        }
                        LiquidGlassChip(
                            selected = false,
                            onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "https://www.youtube.com/watch?v=${uiState.activeVideoId}")
                                }
                                runCatching { context.startActivity(Intent.createChooser(sendIntent, "Share video")) }
                            },
                            shape = CircleShape,
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Text("Share", style = MaterialTheme.typography.labelMedium)
                                }
                            },
                        )
                    }
                }

                // Inline Current Chapter Strip when chapters are present
                val chapters = readyBundle?.chapters.orEmpty()
                if (chapters.isNotEmpty()) {
                    item(key = "watch_inline_chapters") {
                        val activeChapterIdx by remember(chapters, shownPosition) {
                            derivedStateOf { chapters.indexOfLast { it.startMs <= shownPosition.value }.coerceAtLeast(0) }
                        }
                        val activeChap = chapters[activeChapterIdx]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    shape = SquircleShape(14.dp),
                                    borderWidth = 0.65.dp,
                                    interactive = true,
                                    onClick = { showChaptersDialog = true },
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Bookmark, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Text(
                                text = "Ch ${activeChapterIdx + 1}/${chapters.size} • ${activeChap.title}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = WatchUrlAndTimeUtils.formatDurationMs(activeChap.startMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                // Expandable Description + Clickable Timestamps + Copy Link at Timestamp
                if (showDescriptionExpanded && !readyBundle?.description.isNullOrBlank()) {
                    item(key = "watch_description") {
                        val desc = readyBundle.description
                        val timestamps = remember(desc, durationMs) {
                            WatchUrlAndTimeUtils.parseDescriptionTimestamps(desc, maxDurationMs = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(shape = SquircleShape(18.dp), borderWidth = 0.7.dp)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                LiquidGlassChip(
                                    selected = false,
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        val secNow = (shownPosition.value / 1000L).coerceAtLeast(0L)
                                        val link = "https://youtu.be/${uiState.activeVideoId}?t=$secNow"
                                        cm?.setPrimaryClip(ClipData.newPlainText("YouTube link", link))
                                        android.widget.Toast.makeText(context, "Copied link at ${WatchUrlAndTimeUtils.formatDurationMs(shownPosition.value)}", android.widget.Toast.LENGTH_SHORT).show()
                                    },
                                    shape = CircleShape,
                                    label = {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                                            WatchCopyAtTimestampLabel { shownPosition.value }
                                        }
                                    },
                                )
                                LiquidGlassChip(
                                    selected = false,
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("Description", desc))
                                        android.widget.Toast.makeText(context, "Copied description", android.widget.Toast.LENGTH_SHORT).show()
                                    },
                                    shape = CircleShape,
                                    label = { Text("Copy Description", style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                            if (timestamps.isNotEmpty()) {
                                Text("Timestamps", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    timestamps.take(15).forEach { ts ->
                                        LiquidGlassChip(
                                            selected = false,
                                            onClick = { exoPlayer.seekTo(ts.timeMs) },
                                            shape = CircleShape,
                                            label = { Text("${ts.label} ${ts.contextTitle.take(22)}", style = MaterialTheme.typography.labelSmall) },
                                        )
                                    }
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            }
                            Text(desc, style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // Inline YouTube Mobile-style Comments Preview Card
                item(key = "watch_comments_preview") {
                    val page = uiState.commentsPage
                    val topComment = page?.comments?.firstOrNull()
                    val countText = page?.totalCount?.takeIf { it > 0 }?.let { cnt ->
                        WatchUrlAndTimeUtils.formatViewCount(cnt.toLong())?.replace(" views", "") ?: cnt.toString()
                    }
                    Surface(
                        onClick = {
                            viewModel.loadCommentsIfNeeded()
                            showCommentsDialog = true
                        },
                        shape = SquircleShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Comments",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (!countText.isNullOrBlank()) {
                                    Text(
                                        text = countText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Comment,
                                    contentDescription = "Open comments",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            when {
                                page?.isDisabled == true -> {
                                    Text(
                                        text = "Comments are turned off.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                topComment != null -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        ChannelAvatarThumb(
                                            url = topComment.authorAvatarUrl,
                                            name = topComment.authorName,
                                            size = 24.dp,
                                        )
                                        Text(
                                            text = topComment.text,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                uiState.isCommentsLoading -> {
                                    Text(
                                        text = "Loading top comment…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                else -> {
                                    Text(
                                        text = "Tap to read & browse comments",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // Up Next / Related Creator Videos (each card has Open Channel, Watch Next, Save Watch Later)
                val related = readyBundle?.relatedVideos.orEmpty()
                if (related.isNotEmpty()) {
                    item(key = "related_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Up Next",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { viewModel.toggleAutoPlayNext() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = "Autoplay",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (queueState.autoPlayNext) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Switch(
                                    checked = queueState.autoPlayNext,
                                    onCheckedChange = { viewModel.toggleAutoPlayNext() },
                                )
                            }
                        }
                    }
                    items(items = related, key = { "rel_${it.videoId}" }) { rel ->
                        WatchVideoCard(
                            item = rel,
                            onClick = {
                                viewModel.openRelatedVideo(
                                    videoId = rel.videoId,
                                    title = rel.title,
                                    channel = rel.channelName,
                                    thumbnailUrl = rel.thumbnailUrl,
                                )
                            },
                            onOpenChannel = rel.channelId?.let { chId ->
                                {
                                    onOpenChannel(chId, rel.channelName, rel.channelAvatarUrl)
                                }
                            },
                            onWatchNext = { viewModel.watchNextRelated(rel) },
                            onSaveWatchLater = { viewModel.saveVideoToWatchLater(rel) },
                        )
                    }
                }
            }
        }
    }

    // Modals: Quality, Speed, Chapters, Watch Queue, Comments
    if (showQualityDialog && readyBundle != null) {
        WatchQualityDialog(
            bundle = readyBundle,
            selectedHeight = readyHeight,
            selectedAudioTrackKey = uiState.preferredAudioTrackKey ?: readySelection?.selectedAudioTrackKey,
            onSelect = viewModel::selectQuality,
            onSelectAudioTrack = viewModel::selectAudioTrack,
            onDismiss = { showQualityDialog = false },
        )
    }
    if (showSpeedDialog) {
        WatchSpeedDialog(
            currentSpeed = uiState.playbackSpeed,
            onSelect = viewModel::setPlaybackSpeed,
            onDismiss = { showSpeedDialog = false },
        )
    }
    if (showChaptersDialog && readyBundle != null && readyBundle.chapters.isNotEmpty()) {
        WatchChaptersDialog(
            chapters = readyBundle.chapters,
            currentPositionMs = { liveState.value.positionMs },
            onSelectChapter = { chap -> viewModel.seekTo(chap.startMs) },
            onDismiss = { showChaptersDialog = false },
        )
    }
    if (showCastSheet) {
        com.neonsong.app.ui.player.CastControlSheet(
            onDismiss = { showCastSheet = false },
            watchQualityLabel = readySelection?.qualityLabel ?: "Auto",
            onOpenWatchQuality = if (readyBundle != null) { { showQualityDialog = true } } else null,
        )
    }
    if (showQueueDialog) {
        WatchQueueDialog(
            queueState = queueState,
            onSelectIndex = { idx ->
                viewModel.playQueueIndex(idx)
                showQueueDialog = false
            },
            onRemoveIndex = viewModel::removeFromQueue,
            onClearUpcoming = viewModel::clearUpcomingQueue,
            onToggleAutoPlay = viewModel::toggleAutoPlayNext,
            onDismiss = { showQueueDialog = false },
        )
    }
    if (showCommentsDialog) {
        WatchCommentsDialog(
            commentsPage = uiState.commentsPage,
            isLoading = uiState.isCommentsLoading,
            isLoadingMore = uiState.isCommentsLoadingMore,
            error = uiState.commentsError,
            onRetry = { viewModel.loadCommentsIfNeeded(force = true) },
            onLoadMore = viewModel::loadMoreComments,
            onOpenAuthorChannel = { url, name, avatar ->
                showCommentsDialog = false
                onOpenChannel(url, name, avatar)
            },
            onDismiss = { showCommentsDialog = false },
        )
    }
}

@Composable
private fun WatchMeterHud(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    fraction: Float,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.Black.copy(alpha = 0.72f),
        border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.24f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            Text("${(fraction * 100f).toInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}

@Composable
private fun WatchQueueDialog(
    queueState: WatchQueueState,
    onSelectIndex: (Int) -> Unit,
    onRemoveIndex: (Int) -> Unit,
    onClearUpcoming: () -> Unit,
    onToggleAutoPlay: () -> Unit,
    onDismiss: () -> Unit,
) {
    NeonPopupCardDialog(onDismissRequest = onDismiss, maxWidth = 420.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Watch Queue", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (queueState.sourceTitle.isNotBlank()) {
                        Text(queueState.sourceTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Auto-Next", style = MaterialTheme.typography.labelSmall)
                    Switch(checked = queueState.autoPlayNext, onCheckedChange = { onToggleAutoPlay() })
                }
            }
            if (queueState.items.size > 1) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    FilledTonalButton(onClick = onClearUpcoming) {
                        Text("Clear Upcoming", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(queueState.items, key = { i, v -> "q_${i}_${v.videoId}" }) { idx, vid ->
                    val isCurrent = idx == queueState.currentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                shape = SquircleShape(14.dp),
                                borderWidth = if (isCurrent) 1.1.dp else 0.7.dp,
                                accentTint = if (isCurrent) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                alphaScale = if (isCurrent) 1.25f else 0.9f,
                                interactive = true,
                                onClick = { onSelectIndex(idx) },
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${idx + 1}. ${vid.title}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = listOfNotNull(vid.channelName, vid.durationText).joinToString(" • ")
                            if (sub.isNotBlank()) {
                                Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (!isCurrent && queueState.items.size > 1) {
                            IconButton(onClick = { onRemoveIndex(idx) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = "Remove from queue", modifier = Modifier.size(16.dp))
                            }
                        } else if (isCurrent) {
                            Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun WatchCommentsDialog(
    commentsPage: WatchCommentsPage?,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenAuthorChannel: (url: String, name: String, avatar: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    NeonPopupCardDialog(onDismissRequest = onDismiss, maxWidth = 460.dp, maxHeight = 680.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = commentsPage?.totalCount?.takeIf { it > 0 }?.let { "Comments ($it)" } ?: "Comments",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            when {
                isLoading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    ExpressiveLoadingIndicator(message = "Loading comments…")
                }
                error != null -> Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FilledTonalButton(onClick = onRetry) { Text("Retry") }
                }
                commentsPage?.isDisabled == true -> Text("Comments are turned off for this video.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                commentsPage?.comments.isNullOrEmpty() -> Text("No comments found yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(commentsPage.comments, key = { "cmt_${it.commentId}" }) { c ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(shape = SquircleShape(14.dp), borderWidth = 0.65.dp)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.clickable(enabled = !c.authorChannelUrl.isNullOrBlank()) {
                                    c.authorChannelUrl?.let { onOpenAuthorChannel(it, c.authorName, c.authorAvatarUrl) }
                                },
                            ) {
                                ChannelAvatarThumb(url = c.authorAvatarUrl, name = c.authorName, size = 28.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = c.authorName,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (c.isChannelOwner) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (c.isPinned) {
                                            Icon(Icons.Filled.PushPin, contentDescription = "Pinned", modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                                        }
                                        if (c.isHearted) {
                                            Icon(Icons.Filled.Favorite, contentDescription = "Creator hearted", modifier = Modifier.size(12.dp), tint = Color(0xFFFF4081))
                                        }
                                    }
                                    if (!c.publishedTimeText.isNullOrBlank()) {
                                        Text(c.publishedTimeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            Text(c.text, style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp), color = MaterialTheme.colorScheme.onSurface)
                            val stats = listOfNotNull(
                                c.likeCountText?.let { "$it likes" },
                                c.replyCount.takeIf { it > 0 }?.let { "$it replies" },
                            ).joinToString(" • ")
                            if (stats.isNotBlank()) {
                                Text(stats, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (commentsPage.nextPage != null) {
                        item(key = "cmt_more") {
                            Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                if (isLoadingMore) {
                                    ExpressiveInlineLoadingIndicator(size = 24.dp)
                                } else {
                                    FilledTonalButton(onClick = onLoadMore) { Text("Load More Comments") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchQualityDialog(
    bundle: WatchStreamBundle,
    selectedHeight: Int?,
    selectedAudioTrackKey: String?,
    onSelect: (Int?) -> Unit,
    onSelectAudioTrack: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val heights = remember(bundle) { WatchPlaybackSourceSelector.availableHeights(bundle) }
    val audioTracks = remember(bundle) { WatchPlaybackSourceSelector.availableAudioTracks(bundle) }
    val autoSelection = remember(bundle, selectedAudioTrackKey) {
        WatchPlaybackSourceSelector.selectStreamsForQuality(
            bundle = bundle,
            preferredHeight = null,
            preferredAudioTrackKey = selectedAudioTrackKey,
        )
    }
    NeonPopupCardDialog(onDismissRequest = onDismiss, maxWidth = 360.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (audioTracks.size > 1) {
                Text("Audio Track", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    audioTracks.forEach { track ->
                        val isChosen = selectedAudioTrackKey == track.trackKey ||
                            (selectedAudioTrackKey == null && autoSelection.audioStream?.trackKey == track.trackKey)
                        LiquidGlassChip(
                            selected = isChosen,
                            onClick = {
                                onSelectAudioTrack(track.trackKey)
                                onDismiss()
                            },
                            shape = CircleShape,
                            label = {
                                Text(
                                    text = track.displayLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                )
                            },
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            }
            Text("Video Quality", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            WatchDialogOptionRow(
                title = "Auto (Recommended)",
                subtitle = "${autoSelection.qualityLabel} • Smooth playback",
                selected = selectedHeight == null,
                onClick = {
                    onSelect(null)
                    onDismiss()
                },
            )
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(heights, key = { "wq_$it" }) { h ->
                    val sample = bundle.videoStreams.filter { it.height == h }.maxByOrNull {
                        (if (it.isHardwareFriendlyCodec) 10 else 0) + (if (it.is60Fps) 4 else 0)
                    }
                    WatchDialogOptionRow(
                        title = sample?.displayQuality ?: "${h}p",
                        subtitle = sample?.codecLabel ?: "HD",
                        selected = selectedHeight == h,
                        onClick = {
                            onSelect(h)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchSpeedDialog(
    currentSpeed: Float,
    onSelect: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    NeonPopupCardDialog(onDismissRequest = onDismiss, maxWidth = 320.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Playback Speed", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            WatchSpeeds.forEach { spd ->
                WatchDialogOptionRow(
                    title = if (spd == 1.0f) "Normal (1.0x)" else "${spd}x",
                    subtitle = null,
                    selected = kotlin.math.abs(currentSpeed - spd) < 0.01f,
                    onClick = {
                        onSelect(spd)
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun WatchChaptersDialog(
    chapters: List<WatchChapter>,
    currentPositionMs: () -> Long,
    onSelectChapter: (WatchChapter) -> Unit,
    onDismiss: () -> Unit,
) {
    val activeIdx by remember(chapters, currentPositionMs) {
        derivedStateOf { chapters.indexOfLast { it.startMs <= currentPositionMs() }.coerceAtLeast(0) }
    }
    NeonPopupCardDialog(onDismissRequest = onDismiss, maxWidth = 380.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Chapters", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(chapters.size, key = { "chap_$it" }) { idx ->
                    val chap = chapters[idx]
                    WatchDialogOptionRow(
                        title = chap.title,
                        subtitle = WatchUrlAndTimeUtils.formatDurationMs(chap.startMs),
                        selected = idx == activeIdx,
                        onClick = {
                            onSelectChapter(chap)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchDialogOptionRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = SquircleShape(14.dp),
                borderWidth = if (selected) 1.1.dp else 0.7.dp,
                accentTint = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified,
                alphaScale = if (selected) 1.25f else 0.9f,
                interactive = true,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
    }
}

internal fun WatchPlayerUiState.withoutProgress(): WatchPlayerUiState = copy(positionMs = 0, bufferedPositionMs = 0)

@Composable
private fun WatchElapsedTime(position: () -> Long, durationMs: Long, isLive: Boolean) {
    Text(
        text = "${WatchUrlAndTimeUtils.formatDurationMs(position())} / ${
            if (isLive) "LIVE" else WatchUrlAndTimeUtils.formatDurationMs(durationMs)
        }",
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
    )
}

@Composable
private fun WatchCopyAtTimestampLabel(position: () -> Long) {
    Text(
        text = "Copy at ${WatchUrlAndTimeUtils.formatDurationMs(position())}",
        style = MaterialTheme.typography.labelSmall,
    )
}
