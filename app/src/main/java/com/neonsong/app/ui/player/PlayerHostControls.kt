@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
)

package com.neonsong.app.ui.player

import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.neonsong.app.features.lyrics.LyricInkText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.drawOutline
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.neonsong.app.data.lyrics.LyricLine
import com.neonsong.app.data.local.PlayerFaceStyle
import com.neonsong.app.features.lyrics.LyricsUiState
import com.neonsong.app.features.player.components.PlayerArtwork
import com.neonsong.app.features.player.components.PlayerProgressSlider
import com.neonsong.app.features.player.components.rememberSpatialTilt
import com.neonsong.app.features.player.domain.formatTime
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.playback.PlaybackProgressState
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.LocalLiquidGlassBackdrop
import com.neonsong.app.ui.theme.LocalLiquidGlassOverlayBackdrop
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassContainerColor
import com.neonsong.app.util.LocalHapticManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun SwipeDeckPeekCards(
    prevTrack: PlayableTrack?,
    nextTrack: PlayableTrack?,
    shownDragX: () -> Float,
    cardWidth: androidx.compose.ui.unit.Dp,
    cardHeight: androidx.compose.ui.unit.Dp,
    cornerRadius: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val maxSwipePx = with(density) { 220.dp.toPx().coerceAtLeast(1f) }
    val basePeekOffsetPx = with(density) { 36.dp.toPx() }
    val maxShadowPx = with(density) { 16.dp.toPx() }
    val cardShape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }

    // Only recomposes if swipe flips direction (left <-> right), never on every pixel
    val targetTrack by remember(prevTrack, nextTrack) {
        androidx.compose.runtime.derivedStateOf {
            val dx = shownDragX()
            if (abs(dx / maxSwipePx) <= 0.015f) null
            else if (dx > 0f) prevTrack else nextTrack
        }
    }
    val track = targetTrack ?: return

    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.90f),
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
        modifier = modifier
            .size(width = cardWidth, height = cardHeight)
            .graphicsLayer {
                val dragX = shownDragX()
                val swipeFraction = (dragX / maxSwipePx).coerceIn(-1f, 1f)
                val absFraction = abs(swipeFraction)
                val directionSign = if (swipeFraction > 0f) -1f else 1f
                val peekAlpha = (absFraction * 1.35f).coerceIn(0f, 0.92f)
                val peekScale = androidx.compose.ui.util.lerp(0.84f, 0.96f, absFraction)

                translationX = basePeekOffsetPx * (1f - absFraction) * directionSign - (dragX * 0.22f)
                scaleX = peekScale
                scaleY = peekScale
                rotationY = androidx.compose.ui.util.lerp(directionSign * -18f, 0f, absFraction)
                rotationZ = -swipeFraction * 3.5f
                cameraDistance = 18f * this.density
                alpha = peekAlpha
                shadowElevation = maxShadowPx * absFraction
                shape = cardShape
                clip = false
            },
    ) {
        Box(Modifier.fillMaxSize()) {
            PlayerArtwork(
                track = track,
                modifier = Modifier.fillMaxSize(),
                corner = cornerRadius,
                isPlaying = false,
                pausedForTransition = true,
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val absFraction = abs(shownDragX() / maxSwipePx).coerceIn(0f, 1f)
                        alpha = 0.28f * (1f - absFraction)
                    }
                    .background(Color.Black),
            )
        }
    }
}

@Composable
internal fun FloatingMorphArtworkOverlay(
    track: PlayableTrack,
    sheetController: AppleSheetController,
    isPlaying: Boolean,
    isMiniPlayerVisible: Boolean,
    progressState: StateFlow<PlaybackProgressState>,
    prevTrack: PlayableTrack? = null,
    nextTrack: PlayableTrack? = null,
    isVideoMode: Boolean = false,
    activeVideoId: String? = null,
    musicPlayer: MusicPlayer? = null,
    videoFullscreen: Boolean = false,
    isInPipMode: Boolean = false,
    onEnterPipMode: () -> Unit = {},
    videoScalingMode: VideoScalingMode = VideoScalingMode.FIT,
    onToggleVideoScalingMode: () -> Unit = {},
    videoQualityLabel: String = "Auto",
    onOpenVideoQuality: () -> Unit = {},
    onSetVideoFullscreen: (Boolean) -> Unit = {},
    onCloseVideoMode: () -> Unit = {},
    isAudioMorphActive: Boolean = false,
    isCardHiddenForCanvas: Boolean = false,
    playerFaceStyle: PlayerFaceStyle = PlayerFaceStyle.DEFAULT,
    sleeveCanvas: com.neonsong.app.data.canvas.CanvasArtwork? = null,
    ambientColor: Color = Color.White,
    ambientCompanion: Color = Color.White,
    videoHudVisible: Boolean = true,
    onPlayerInteraction: () -> Unit = {},
    onToggleBottomDock: () -> Unit = {},
    onToggleVideoHud: () -> Unit = {},
    onShowVideoHud: () -> Unit = {},
    lyricsStateFlow: StateFlow<LyricsUiState>? = null,
    lyricsOffsetMsFlow: StateFlow<Long>? = null,
    inlinePlayerLyricsEnabled: Boolean = false,
    playbackSpeed: Float = 1f,
    onOpenLyricsTab: () -> Unit = {},
) {
    val hasActiveVideo = isVideoMode && !activeVideoId.isNullOrBlank() && musicPlayer != null

    // If not video mode and morph is not active, do not compose (zero overhead and no touch occlusion)
    if (!hasActiveVideo && !isAudioMorphActive) return
    val isOverlaySettledCollapsed by remember {
        androidx.compose.runtime.derivedStateOf {
            sheetController.progress.value <= 0.005f
        }
    }
    if (hasActiveVideo && isOverlaySettledCollapsed && !isMiniPlayerVisible && !videoFullscreen && !isInPipMode) return

    val overlayVisible = hasActiveVideo || isAudioMorphActive

    val density = LocalDensity.current
    val view = LocalView.current
    val hapticManager = LocalHapticManager.current
    val trackIdentity = remember(track.videoId, track.title, track.artist) {
        "${track.videoId}_${track.title}_${track.artist}"
    }

    // Pinch-to-Zoom & Pan (P2P) state for Fullscreen Video Mode
    var pinchZoom by remember(trackIdentity, videoFullscreen) { mutableFloatStateOf(1f) }
    var panOffset by remember(trackIdentity, videoFullscreen) { mutableStateOf(Offset.Zero) }
    var isControlsLocked by remember(trackIdentity, videoFullscreen) { mutableStateOf(false) }
    val video = LocalMusicVideo.current
    var manualSyncOffsetMs by (video?.offset ?: rememberSaveable(trackIdentity) { mutableLongStateOf(0L) })

    LaunchedEffect(videoScalingMode) {
        pinchZoom = 1f
        panOffset = Offset.Zero
    }

    // Smooth spring for 3D horizontal swipe on both Audio Morph & Video Card
    val shownCardDragXState = animateFloatAsState(
        targetValue = sheetController.cardDragX,
        animationSpec = ExpressiveMotion.FloatFluidSpring,
        label = "floatingMorphCard3DSwipeX",
    )
    val showVideoPeekDeck by remember {
        androidx.compose.runtime.derivedStateOf { abs(shownCardDragXState.value) > 2f }
    }

    // Subtle spatial tilt in Expanded Video Mode & Floating Morph Overlay
    val isOverlaySettledExpanded by remember {
        androidx.compose.runtime.derivedStateOf {
            sheetController.progress.value > 0.85f
        }
    }
    val rawVideoTilt by rememberSpatialTilt(
        enabled = isOverlaySettledExpanded && !sheetController.isDragging && !videoFullscreen && !isInPipMode && isPlaying && !hasActiveVideo,
    )
    val videoTiltXState = animateFloatAsState(
        targetValue = rawVideoTilt.x * 4.2f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy, visibilityThreshold = 0.05f),
        label = "videoTiltX",
    )
    val videoTiltYState = animateFloatAsState(
        targetValue = rawVideoTilt.y * 3.5f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy, visibilityThreshold = 0.05f),
        label = "videoTiltY",
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(if (videoFullscreen || isInPipMode) 10f else 0.2f),
    ) {
        val screenWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val miniRect = sheetController.miniArtBounds.takeIf { !it.isEmpty } ?: run {
            val sizePx = with(density) { 48.dp.toPx() }
            val leftPx = with(density) { 28.dp.toPx() }
            val topPx = screenHeightPx - with(density) { 148.dp.toPx() }
            Rect(leftPx, topPx, leftPx + sizePx, topPx + sizePx)
        }

        val fullRect = sheetController.fullBounds(video = hasActiveVideo)
        val rawFullRect = if (!fullRect.isEmpty) {
            fullRect
        } else if (hasActiveVideo) {
            val estimatedWidth = screenWidthPx
            val estimatedHeight = estimatedWidth * (9f / 16f)
            val estimatedLeft = 0f
            val estimatedTop = screenHeightPx * 0.20f
            Rect(estimatedLeft, estimatedTop, estimatedLeft + estimatedWidth, estimatedTop + estimatedHeight)
        } else {
            val maxArtPx = with(density) { 370.dp.toPx() }
            val minDim = minOf(screenWidthPx, screenHeightPx) - with(density) { 48.dp.toPx() }
            val artSize = minDim.coerceIn(1f, maxArtPx)
            val estimatedLeft = (screenWidthPx - artSize) / 2f
            val estimatedTop = screenHeightPx * 0.14f
            Rect(estimatedLeft, estimatedTop, estimatedLeft + artSize, estimatedTop + artSize)
        }

        // Match FullPlayer's paused (0.88f) vs playing (1.0f) scale at p == 1f for seamless handoff
        val fullScaleFactor = if (hasActiveVideo || isPlaying) 1f else 0.88f
        val effectiveFullRect = if (fullScaleFactor == 1f) {
            rawFullRect
        } else {
            val w = rawFullRect.width * fullScaleFactor
            val h = rawFullRect.height * fullScaleFactor
            val cx = rawFullRect.center.x
            val cy = rawFullRect.center.y
            Rect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        }

        val targetFullFraction = if (hasActiveVideo && (videoFullscreen || isInPipMode)) 1f else 0f
        // Dispose the fullscreen transition with the video, even on an immediate collapse.
        val fullscreenProgress = if (hasActiveVideo) {
            animateFloatAsState(
                targetValue = targetFullFraction,
                animationSpec = if (isInPipMode) tween(0) else tween(220, easing = FastOutSlowInEasing),
                label = "videoSurfaceFullscreenBounds",
            ).value
        } else 0f

        val baseWidth = effectiveFullRect.width.coerceAtLeast(1f)
        val baseHeight = effectiveFullRect.height.coerceAtLeast(1f)
        val targetWidth = androidx.compose.ui.util.lerp(baseWidth, screenWidthPx, fullscreenProgress)
        val targetHeight = androidx.compose.ui.util.lerp(baseHeight, screenHeightPx, fullscreenProgress)

        val expandedCornerDp = when {
            hasActiveVideo -> 0.dp
            playerFaceStyle == PlayerFaceStyle.CARD_ONLY -> 22.dp
            playerFaceStyle == PlayerFaceStyle.COMPACT -> 22.dp
            playerFaceStyle == PlayerFaceStyle.FULLSCREEN_HERO -> 16.dp
            else -> 32.dp
        }
        val cornerDp = androidx.compose.ui.unit.lerp(
            expandedCornerDp,
            0.dp,
            fullscreenProgress,
        )
        val activeSurfaceShape = if (hasActiveVideo) RectangleShape else SquircleShape(cornerDp)
        val shadowDp = if (overlayVisible && !hasActiveVideo) {
            (if (isPlaying) 36.dp else 18.dp) * (1f - fullscreenProgress)
        } else {
            0.dp
        }

        val cardWidthDp = with(density) { targetWidth.toDp() }
        val cardHeightDp = with(density) { targetHeight.toDp() }

        // 3D Background Peek Deck Cards during 3D horizontal swipe
        if (overlayVisible && fullscreenProgress < 0.1f && !isInPipMode && showVideoPeekDeck) {
            SwipeDeckPeekCards(
                prevTrack = prevTrack,
                nextTrack = nextTrack,
                shownDragX = { shownCardDragXState.value },
                cardWidth = cardWidthDp,
                cardHeight = cardHeightDp,
                cornerRadius = cornerDp,
                modifier = Modifier.offset {
                    IntOffset(
                        x = effectiveFullRect.left.roundToInt(),
                        y = effectiveFullRect.top.roundToInt(),
                    )
                },
            )
        }

        Surface(
            shape = activeSurfaceShape,
            color = if (hasActiveVideo) {
                Color.Black
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.94f)
            },
            shadowElevation = shadowDp,
            border = if (!hasActiveVideo && fullscreenProgress < 0.5f && !isInPipMode) {
                BorderStroke(
                    width = 1.2.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.55f),
                            ambientCompanion.copy(alpha = 0.30f),
                            ambientColor.copy(alpha = 0.40f),
                        ),
                    ),
                )
            } else {
                null
            },
            modifier = Modifier
                .size(
                    width = cardWidthDp,
                    height = cardHeightDp,
                )
                .graphicsLayer {
                    val morphProgress = sheetController.progress.value.coerceIn(0f, 1f)
                    val curLeft = androidx.compose.ui.util.lerp(
                        androidx.compose.ui.util.lerp(miniRect.left, effectiveFullRect.left, morphProgress),
                        0f,
                        fullscreenProgress,
                    )
                    val curTop = androidx.compose.ui.util.lerp(
                        androidx.compose.ui.util.lerp(miniRect.top, effectiveFullRect.top, morphProgress),
                        0f,
                        fullscreenProgress,
                    )
                    val curW = androidx.compose.ui.util.lerp(
                        androidx.compose.ui.util.lerp(miniRect.width, effectiveFullRect.width, morphProgress),
                        screenWidthPx,
                        fullscreenProgress,
                    )
                    val curH = androidx.compose.ui.util.lerp(
                        androidx.compose.ui.util.lerp(miniRect.height, effectiveFullRect.height, morphProgress),
                        screenHeightPx,
                        fullscreenProgress,
                    )
                    transformOrigin = TransformOrigin(0f, 0f)
                    val styleScaleAdjust = when {
                        hasActiveVideo -> 1f
                        playerFaceStyle == PlayerFaceStyle.BACKGROUND_ONLY ->
                            androidx.compose.ui.util.lerp(1f, 0.78f, morphProgress)
                        playerFaceStyle == PlayerFaceStyle.FULLSCREEN_HERO ->
                            androidx.compose.ui.util.lerp(1f, 1.14f, morphProgress)
                        else -> 1f
                    }
                    val sx = (curW / targetWidth) * styleScaleAdjust
                    val sy = (curH / targetHeight) * styleScaleAdjust
                    scaleX = sx
                    scaleY = sy
                    val shownDragX = shownCardDragXState.value
                    val tiltX = videoTiltXState.value
                    val tiltY = videoTiltYState.value
                    val active3DWeight = (morphProgress * (1f - fullscreenProgress)).coerceIn(0f, 1f)
                    translationX = curLeft + (shownDragX + (tiltX * 0.75f)) * active3DWeight
                    translationY = curTop + (tiltY * 0.55f) * active3DWeight
                    rotationZ = ((shownDragX / 68f) + (tiltX * 0.10f)) * active3DWeight
                    rotationY = ((tiltX - (shownDragX / 36f)).coerceIn(-14f, 14f)) * active3DWeight
                    rotationX = ((-tiltY).coerceIn(-6f, 6f)) * active3DWeight
                    cameraDistance = 18f * this.density
                    alpha = when {
                        !overlayVisible -> 0f
                        hasActiveVideo -> 1f
                        playerFaceStyle == PlayerFaceStyle.BACKGROUND_ONLY || isCardHiddenForCanvas ->
                            (1f - (morphProgress / 0.55f)).coerceIn(0f, 1f)
                        playerFaceStyle == PlayerFaceStyle.FULLSCREEN_HERO ->
                            (1f - ((morphProgress - 0.45f) / 0.40f)).coerceIn(0f, 1f)
                        else -> 1f
                    }
                },
        ) {
            val dockedHudInteractive by remember(sheetController) {
                derivedStateOf { sheetController.progress.value > 0.65f }
            }
            val latestOnToggleBottomDock by rememberUpdatedState(onToggleBottomDock)
            val latestOnToggleVideoHud by rememberUpdatedState(onToggleVideoHud)
            val latestOnShowVideoHud by rememberUpdatedState(onShowVideoHud)
            val latestVideoHudVisible by rememberUpdatedState(videoHudVisible)
            val dockedHudAlpha by animateFloatAsState(
                targetValue = if (videoHudVisible) 1f else 0f,
                animationSpec = tween(if (videoHudVisible) 200 else 320, easing = FastOutSlowInEasing),
                label = "dockedVideoHudAlpha",
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (hasActiveVideo && dockedHudInteractive && !videoFullscreen && !isInPipMode) {
                            Modifier.pointerInput(hasActiveVideo) {
                                detectPlayerChromeTaps(
                                    onSingleTap = {
                                        if (video != null && screenHeightPx > screenWidthPx) {
                                            video.setCanvas(true)
                                            latestOnShowVideoHud()
                                        } else if (!latestVideoHudVisible) {
                                            latestOnShowVideoHud()
                                        } else {
                                            latestOnToggleVideoHud()
                                        }
                                    },
                                    onDoubleTap = { latestOnToggleBottomDock() },
                                    onTripleTap = { latestOnToggleVideoHud() },
                                )
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                if (hasActiveVideo) {
                    requireNotNull(video).surface(
                        Modifier
                        .fillMaxSize()
                        .clip(activeSurfaceShape)
                        .graphicsLayer {
                            if (videoFullscreen && !isInPipMode) {
                                scaleX = pinchZoom
                                scaleY = pinchZoom
                                translationX = panOffset.x
                                translationY = panOffset.y
                            }
                        },
                        videoScalingMode,
                    )

                // 1. Normal Video Card HUD (auto-hides in 3s and returns on tap; hidden in Fullscreen & PiP)
                if (dockedHudInteractive && !isInPipMode && fullscreenProgress < 0.85f && (videoHudVisible || dockedHudAlpha > 0.02f)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val curP = sheetController.progress.value.coerceIn(0f, 1f)
                                val hudAlpha = ((curP - 0.65f) / 0.35f).coerceIn(0f, 1f) * (1f - fullscreenProgress) * dockedHudAlpha
                                alpha = hudAlpha
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(88.dp)
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Black.copy(alpha = 0.74f), Color.Transparent),
                                    ),
                                ),
                        )

                        Row(
                            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) {
                                Row(
                                    Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.5f))
                                        .clickable(onClickLabel = "Choose video quality") {
                                            onPlayerInteraction()
                                            onOpenVideoQuality()
                                        }
                                        .height(48.dp).padding(start = 14.dp, end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        videoQualityLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Icon(Icons.Filled.ArrowDropDown, null, tint = Color.White)
                                }
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                IconButton(
                                    onClick = {
                                        onPlayerInteraction()
                                        onEnterPipMode()
                                    },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SmartDisplay,
                                        contentDescription = "Picture in picture",
                                        tint = Color.White,
                                        modifier = Modifier.size(23.dp),
                                    )
                                }
                            }
                            val isZoom = videoScalingMode == VideoScalingMode.ZOOM
                            IconButton(
                                onClick = {
                                    onPlayerInteraction()
                                    onToggleVideoScalingMode()
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = if (isZoom) Icons.Filled.ZoomOut else Icons.Filled.ZoomIn,
                                    contentDescription = if (isZoom) "Fit video" else "Zoom video",
                                    tint = Color.White,
                                    modifier = Modifier.size(23.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    onPlayerInteraction()
                                    onSetVideoFullscreen(true)
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Fullscreen,
                                    contentDescription = "Stretch music video to screen",
                                    tint = Color.White,
                                    modifier = Modifier.size(23.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    onPlayerInteraction()
                                    onCloseVideoMode()
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "Switch to audio artwork",
                                    tint = Color.White,
                                    modifier = Modifier.size(23.dp),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
                                .clip(CircleShape).background(Color.Black.copy(alpha = 0.72f)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val offset = String.format(java.util.Locale.US, "%+.2f", manualSyncOffsetMs / 1000.0)
                            listOf(-250L, 0L, 250L).forEach { change ->
                                val action = when (change) {
                                    0L -> "Reset video sync"
                                    -250L -> "Decrease offset by 250 milliseconds"
                                    else -> "Increase offset by 250 milliseconds"
                                }
                                Box(
                                    Modifier.clickable(onClickLabel = action) {
                                        onPlayerInteraction()
                                        manualSyncOffsetMs = if (change == 0L) 0L
                                            else (manualSyncOffsetMs + change).coerceIn(-5_000L, 5_000L)
                                    }.then(if (change == 0L) Modifier.height(48.dp) else Modifier.size(48.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        when (change) {
                                            0L -> if (manualSyncOffsetMs == 0L) "Sync · 0s" else "Sync · ${offset}s"
                                            -250L -> "−"
                                            else -> "+"
                                        },
                                        style = if (change == 0L) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge,
                                        color = Color.White,
                                    )
                                }
                            }
                        }

                        if (!videoHudVisible) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) {
                                        onShowVideoHud()
                                    },
                            )
                        }
                    }
                }

                // 2. Fullscreen Video HUD + Pinch-to-Zoom/Pan + PiP Launch (Directly inside FloatingMorphArtworkOverlay!)
                AnimatedVisibility(
                    visible = videoFullscreen && !isInPipMode,
                    enter = fadeIn(tween(200, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(180, easing = FastOutSlowInEasing)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    val videoProgress by progressState.collectAsStateWithLifecycle()
                    var fullscreenControlsVisible by remember(videoFullscreen) { mutableStateOf(true) }
                    var interactionCount by remember { mutableIntStateOf(0) }
                    fun showFullscreenControls() {
                        fullscreenControlsVisible = true
                        interactionCount++
                    }
                    var scrubFraction by remember(trackIdentity) { mutableFloatStateOf(-1f) }
                    var brightnessHudValue by remember { mutableFloatStateOf(-1f) }
                    var volumeHudFraction by remember { mutableFloatStateOf(-1f) }
                    var doubleTapSeekFeedback by remember { mutableStateOf<String?>(null) }
                    var doubleTapSeekSide by remember { mutableStateOf<Boolean?>(null) }

                    val activity = remember(view) { view.context.findActivity() }
                    DisposableEffect(activity) {
                        onDispose {
                            activity?.window?.let { win ->
                                val lp = win.attributes
                                if (lp.screenBrightness >= 0f) {
                                    lp.screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                                    win.attributes = lp
                                }
                            }
                        }
                    }
                    val audioManager = remember(view.context) {
                        view.context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    }

                    LaunchedEffect(fullscreenControlsVisible, videoFullscreen, scrubFraction, isPlaying, interactionCount) {
                        if (videoFullscreen && fullscreenControlsVisible && scrubFraction < 0f && isPlaying) {
                            delay(3_000L)
                            fullscreenControlsVisible = false
                        }
                    }
                    LaunchedEffect(brightnessHudValue) {
                        if (brightnessHudValue >= 0f) {
                            delay(1200L)
                            brightnessHudValue = -1f
                        }
                    }
                    LaunchedEffect(volumeHudFraction) {
                        if (volumeHudFraction >= 0f) {
                            delay(1200L)
                            volumeHudFraction = -1f
                        }
                    }
                    LaunchedEffect(doubleTapSeekFeedback) {
                        if (doubleTapSeekFeedback != null) {
                            delay(650L)
                            doubleTapSeekFeedback = null
                            doubleTapSeekSide = null
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            // 2-Finger Pinch-to-Zoom & Pan (P2P) anywhere on Fullscreen Video
                            .pointerInput(trackIdentity, isControlsLocked) {
                                if (isControlsLocked) return@pointerInput
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (event.changes.count { it.pressed } >= 2) {
                                            val zoomChange = event.calculateZoom()
                                            val panChange = event.calculatePan()
                                            val newZoom = (pinchZoom * zoomChange).coerceIn(1f, 3f)
                                            pinchZoom = newZoom
                                            if (newZoom > 1.02f) {
                                                val maxX = (size.width * (newZoom - 1f)) / 2f
                                                val maxY = (size.height * (newZoom - 1f)) / 2f
                                                panOffset = Offset(
                                                    x = (panOffset.x + panChange.x).coerceIn(-maxX, maxX),
                                                    y = (panOffset.y + panChange.y).coerceIn(-maxY, maxY),
                                                )
                                            } else {
                                                panOffset = Offset.Zero
                                            }
                                            event.changes.forEach { it.consume() }
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            },
                    ) {
                        // Left & Right 1-Finger Gesture Zones (Tap, Double-Tap Seek, Brightness & Volume)
                        Row(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .pointerInput(trackIdentity, isControlsLocked) {
                                        detectTapGestures(
                                            onTap = { fullscreenControlsVisible = !fullscreenControlsVisible },
                                            onDoubleTap = {
                                                if (isControlsLocked) return@detectTapGestures
                                                hapticManager.click()
                                                val upperBound = videoProgress.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                                                musicPlayer.seekTo((videoProgress.positionMs - 10_000L).coerceIn(0L, upperBound))
                                                doubleTapSeekFeedback = "-10s"
                                                doubleTapSeekSide = false
                                                showFullscreenControls()
                                            },
                                        )
                                    }
                                    .pointerInput(trackIdentity, isControlsLocked) {
                                        if (isControlsLocked) return@pointerInput
                                        detectVerticalDragGestures { change, dragAmount ->
                                            change.consume()
                                            if (activity != null) {
                                                val lp = activity.window.attributes
                                                val current = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                                                val delta = -dragAmount / 500f
                                                val newBrightness = (current + delta).coerceIn(0.02f, 1.0f)
                                                lp.screenBrightness = newBrightness
                                                activity.window.attributes = lp
                                                brightnessHudValue = newBrightness
                                            }
                                        }
                                    },
                            )

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .pointerInput(trackIdentity, isControlsLocked) {
                                        detectTapGestures(
                                            onTap = { fullscreenControlsVisible = !fullscreenControlsVisible },
                                            onDoubleTap = {
                                                if (isControlsLocked) return@detectTapGestures
                                                hapticManager.click()
                                                val upperBound = videoProgress.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                                                musicPlayer.seekTo((videoProgress.positionMs + 10_000L).coerceIn(0L, upperBound))
                                                doubleTapSeekFeedback = "+10s"
                                                doubleTapSeekSide = true
                                                showFullscreenControls()
                                            },
                                        )
                                    }
                                    .pointerInput(trackIdentity, isControlsLocked) {
                                        if (isControlsLocked) return@pointerInput
                                        var dragFraction = -1f
                                        detectVerticalDragGestures(
                                            onDragStart = {
                                                if (audioManager != null) {
                                                    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                                    val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                                    dragFraction = cur.toFloat() / max.toFloat()
                                                }
                                            },
                                            onVerticalDrag = { change, dragAmount ->
                                                change.consume()
                                                if (audioManager != null && dragFraction >= 0f) {
                                                    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                                    dragFraction = (dragFraction - dragAmount / 480f).coerceIn(0f, 1f)
                                                    val targetVol = (dragFraction * max).roundToInt().coerceIn(0, max)
                                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                                    volumeHudFraction = dragFraction
                                                }
                                            },
                                        )
                                    },
                            )
                        }

                        // Screen Lock Toggle Pill (always accessible when tapped in Fullscreen)
                        AnimatedVisibility(
                            visible = fullscreenControlsVisible,
                            enter = fadeIn(tween(180)),
                            exit = fadeOut(tween(240)),
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .padding(start = 16.dp),
                        ) {
                            if (brightnessHudValue < 0f) {
                                FullscreenVideoGlassButton(
                                    onClick = {
                                        hapticManager.click()
                                        isControlsLocked = !isControlsLocked
                                        showFullscreenControls()
                                    },
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isControlsLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                        contentDescription = if (isControlsLocked) "Unlock controls" else "Lock controls",
                                        tint = if (isControlsLocked) MaterialTheme.colorScheme.primary else Color.White,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }

                        // Brightness HUD
                        AnimatedVisibility(
                            visible = brightnessHudValue >= 0f && !isControlsLocked,
                            enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.9f),
                            exit = fadeOut(tween(200)),
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 36.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = Color.Black.copy(alpha = 0.65f),
                                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.3f)),
                                contentColor = Color.White,
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(Icons.Filled.LightMode, null, tint = Color.White, modifier = Modifier.size(24.dp))
                                    Box(
                                        modifier = Modifier
                                            .width(6.dp)
                                            .height(110.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(Color.White.copy(alpha = 0.25f)),
                                        contentAlignment = Alignment.BottomCenter,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .fillMaxHeight(brightnessHudValue.coerceIn(0f, 1f))
                                                .background(MaterialTheme.colorScheme.primary),
                                        )
                                    }
                                    Text(
                                        text = "${(brightnessHudValue * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                            }
                        }

                        // Volume HUD
                        AnimatedVisibility(
                            visible = volumeHudFraction >= 0f && !isControlsLocked,
                            enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.9f),
                            exit = fadeOut(tween(200)),
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 36.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = Color.Black.copy(alpha = 0.65f),
                                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.3f)),
                                contentColor = Color.White,
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    val volIcon = when {
                                        volumeHudFraction <= 0.01f -> Icons.Filled.VolumeMute
                                        volumeHudFraction < 0.5f -> Icons.Filled.VolumeDown
                                        else -> Icons.AutoMirrored.Filled.VolumeUp
                                    }
                                    Icon(volIcon, null, tint = Color.White, modifier = Modifier.size(24.dp))
                                    Box(
                                        modifier = Modifier
                                            .width(6.dp)
                                            .height(110.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(Color.White.copy(alpha = 0.25f)),
                                        contentAlignment = Alignment.BottomCenter,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .fillMaxHeight(volumeHudFraction.coerceIn(0f, 1f))
                                                .background(MaterialTheme.colorScheme.primary),
                                        )
                                    }
                                    Text(
                                        text = "${(volumeHudFraction * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                            }
                        }

                        // Double-Tap ±10s Seek Pill
                        AnimatedVisibility(
                            visible = doubleTapSeekFeedback != null && !isControlsLocked,
                            enter = fadeIn(tween(90)) + scaleIn(initialScale = 0.85f),
                            exit = fadeOut(tween(180)),
                            modifier = Modifier
                                .align(if (doubleTapSeekSide == true) Alignment.CenterEnd else Alignment.CenterStart)
                                .padding(horizontal = 54.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color.Black.copy(alpha = 0.70f),
                                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.35f)),
                                contentColor = Color.White,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = if (doubleTapSeekSide == true) Icons.Filled.FastForward else Icons.Filled.FastRewind,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Text(
                                        text = doubleTapSeekFeedback.orEmpty(),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                            }
                        }

                        // Top Fullscreen Bar
                        AnimatedVisibility(
                            visible = fullscreenControlsVisible && !isControlsLocked,
                            enter = fadeIn(tween(180)),
                            exit = fadeOut(tween(240)),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent),
                                    ),
                                )
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FullscreenVideoGlassButton(
                                    onClick = {
                                        hapticManager.click()
                                        onSetVideoFullscreen(false)
                                    },
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.FullscreenExit,
                                        contentDescription = "Exit fullscreen",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = track.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = track.artist,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White.copy(alpha = 0.78f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(Color(0xFF00E676).copy(alpha = 0.22f))
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF00E676)),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = if (pinchZoom > 1.05f) {
                                                    "${"%.1f".format(pinchZoom)}x • $videoQualityLabel"
                                                } else {
                                                    "SYNC • $videoQualityLabel"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = Color(0xFF00E676),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                val resetZoom = pinchZoom > 1.05f
                                val nextScale = videoScalingMode.next(fullscreen = true)
                                FullscreenVideoGlassButton(
                                    onClick = {
                                        hapticManager.click()
                                        if (pinchZoom > 1.05f) {
                                            pinchZoom = 1f
                                            panOffset = Offset.Zero
                                        } else {
                                            onToggleVideoScalingMode()
                                        }
                                        showFullscreenControls()
                                    },
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Icon(
                                        imageVector = when {
                                            resetZoom || nextScale == VideoScalingMode.FIT -> Icons.Filled.ZoomOut
                                            nextScale == VideoScalingMode.STRETCH -> Icons.Filled.Fullscreen
                                            else -> Icons.Filled.ZoomIn
                                        },
                                        contentDescription = when {
                                            resetZoom -> "Reset zoom"
                                            nextScale == VideoScalingMode.FIT -> "Fit original aspect ratio"
                                            nextScale == VideoScalingMode.STRETCH -> "Stretch to screen"
                                            else -> "Zoom to fill"
                                        },
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    FullscreenVideoGlassButton(
                                        onClick = {
                                            hapticManager.click()
                                            onEnterPipMode()
                                        },
                                        modifier = Modifier.size(44.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.SmartDisplay,
                                            contentDescription = "Picture in picture",
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                }
                                FullscreenVideoGlassButton(
                                    onClick = {
                                        hapticManager.click()
                                        onOpenVideoQuality()
                                        showFullscreenControls()
                                    },
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.HighQuality,
                                        contentDescription = "Video quality",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }

                        // Center Transport Controls (Previous, -10s, Play/Pause, +10s, Next)
                        AnimatedVisibility(
                            visible = fullscreenControlsVisible && !isControlsLocked,
                            enter = fadeIn(tween(180)),
                            exit = fadeOut(tween(240)),
                            modifier = Modifier.align(Alignment.Center),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(
                                    if (screenWidthPx < with(density) { 400.dp.toPx() }) 6.dp else 20.dp,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FullscreenVideoGlassButton(
                                    onClick = {
                                        hapticManager.click()
                                        musicPlayer.previous()
                                        showFullscreenControls()
                                    },
                                    modifier = Modifier.size(46.dp),
                                ) {
                                    Icon(Icons.Filled.SkipPrevious, "Previous track", tint = Color.White, modifier = Modifier.size(22.dp))
                                }
                                FullscreenVideoGlassButton(
                                    onClick = {
                                        hapticManager.click()
                                        val upperBound = videoProgress.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                                        musicPlayer.seekTo((videoProgress.positionMs - 10_000L).coerceIn(0L, upperBound))
                                        showFullscreenControls()
                                    },
                                    modifier = Modifier.size(54.dp),
                                ) {
                                    Icon(Icons.Filled.FastRewind, "Rewind 10 seconds", tint = Color.White, modifier = Modifier.size(25.dp))
                                }
                                FullscreenVideoGlassButton(
                                    onClick = {
                                        hapticManager.click()
                                        musicPlayer.togglePlayPause()
                                        showFullscreenControls()
                                    },
                                    modifier = Modifier.size(68.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause video" else "Play video",
                                        tint = Color.White,
                                        modifier = Modifier.size(34.dp),
                                    )
                                }
                                FullscreenVideoGlassButton(
                                    onClick = {
                                        hapticManager.click()
                                        val upperBound = videoProgress.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                                        musicPlayer.seekTo((videoProgress.positionMs + 10_000L).coerceIn(0L, upperBound))
                                        showFullscreenControls()
                                    },
                                    modifier = Modifier.size(54.dp),
                                ) {
                                    Icon(Icons.Filled.FastForward, "Forward 10 seconds", tint = Color.White, modifier = Modifier.size(25.dp))
                                }
                                FullscreenVideoGlassButton(
                                    onClick = {
                                        hapticManager.click()
                                        musicPlayer.next()
                                        showFullscreenControls()
                                    },
                                    modifier = Modifier.size(46.dp),
                                ) {
                                    Icon(Icons.Filled.SkipNext, "Next track", tint = Color.White, modifier = Modifier.size(22.dp))
                                }
                            }
                        }

                        // Bottom Scrubber Pill
                        AnimatedVisibility(
                            visible = fullscreenControlsVisible && !isControlsLocked,
                            enter = fadeIn(tween(180)),
                            exit = fadeOut(tween(240)),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .padding(horizontal = 24.dp, vertical = 18.dp),
                        ) {
                            val durationMs = videoProgress.durationMs.takeIf { it > 0L }
                                ?: track.durationMs?.takeIf { it > 0L }
                                ?: 0L
                            val positionMs = videoProgress.positionMs.coerceAtLeast(0L)
                                .let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
                            val progressFraction = if (durationMs > 0L) {
                                (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            val shownFraction = if (scrubFraction >= 0f) scrubFraction else progressFraction
                            val shownPositionMs = if (scrubFraction >= 0f && durationMs > 0L) {
                                (scrubFraction * durationMs).toLong()
                            } else {
                                positionMs
                            }
                            val isDark = LocalIsDarkTheme.current
                            val controlsShape = RoundedCornerShape(22.dp)
                            Surface(
                                modifier = Modifier.fillMaxWidth(0.92f),
                                shape = controlsShape,
                                color = Color.Black.copy(alpha = 0.54f),
                                border = BorderStroke(
                                    0.8.dp,
                                    Brush.linearGradient(
                                        listOf(
                                            Color.White.copy(alpha = if (isDark) 0.28f else 0.48f),
                                            Color.White.copy(alpha = if (isDark) 0.08f else 0.16f),
                                        ),
                                    ),
                                ),
                                contentColor = Color.White,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = formatTime(shownPositionMs),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                    )
                                    Slider(
                                        value = shownFraction,
                                        onValueChange = { value ->
                                            scrubFraction = value
                                            showFullscreenControls()
                                        },
                                        onValueChangeFinished = {
                                            if (durationMs > 0L && scrubFraction >= 0f) {
                                                musicPlayer.seekTo((scrubFraction.coerceIn(0f, 1f) * durationMs).toLong())
                                            }
                                            scrubFraction = -1f
                                        },
                                        enabled = durationMs > 0L,
                                        colors = SliderDefaults.colors(
                                            thumbColor = Color.White,
                                            activeTrackColor = MaterialTheme.colorScheme.primary,
                                            inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                                        ),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = if (durationMs > 0L) formatTime(durationMs) else "--:--",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White.copy(alpha = 0.82f),
                                    )
                                }
                            }
                        }

                        if (inlinePlayerLyricsEnabled && !isInPipMode && lyricsStateFlow != null) {
                            val fullscreenLyricsState by lyricsStateFlow.collectAsStateWithLifecycle()
                            val fullscreenLyricsOffsetMs by (lyricsOffsetMsFlow?.collectAsStateWithLifecycle()
                                ?: remember { mutableLongStateOf(0L) })
                            val lyricLiftPx = with(density) {
                                if (fullscreenControlsVisible && !isControlsLocked) 78.dp.toPx() else 0.dp.toPx()
                            }
                            val lyricTranslationY by animateFloatAsState(
                                targetValue = -lyricLiftPx,
                                animationSpec = spring(dampingRatio = 0.88f, stiffness = 300f),
                                label = "fullscreenVideoLyricLiftY",
                            )
                            InlinePlayerLyricsCornerOverlay(
                                lyricsState = fullscreenLyricsState,
                                progressState = progressState,
                                isPlaying = isPlaying,
                                playbackSpeed = playbackSpeed,
                                lyricsOffsetMs = fullscreenLyricsOffsetMs,
                                ambientColor = ambientColor,
                                secondaryColor = ambientCompanion,
                                useVideoBackdropScrim = true,
                                lyricsTapEnabled = !isControlsLocked,
                                onOpenFullLyrics = {
                                    onSetVideoFullscreen(false)
                                    onOpenLyricsTab()
                                },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .windowInsetsPadding(WindowInsets.safeDrawing)
                                    .padding(horizontal = 24.dp, vertical = 20.dp)
                                    .graphicsLayer {
                                        translationY = lyricTranslationY
                                    },
                            )
                        }
                    }
                }
            } else {
                PlayerArtwork(
                    track = track,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(activeSurfaceShape),
                    corner = cornerDp,
                    canvas = sleeveCanvas,
                    isPlaying = isPlaying,
                    pausedForTransition = true,
                )
            }
        }
    }
}
}

@Composable
internal fun AnimatedPlayPauseIcon(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = androidx.compose.material3.LocalContentColor.current,
) = com.neonsong.app.features.player.ui.AnimatedPlayPauseIcon(isPlaying, modifier, tint)

@Composable
fun PlayingWaveBars(
    modifier: Modifier = Modifier,
    waveColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    shape: Shape = CircleShape,
    isPlaying: Boolean = true,
    animated: Boolean = true,
) = com.neonsong.app.features.player.ui.PlayingWaveBars(modifier, waveColor, containerColor, shape, isPlaying, animated)

@Composable
private fun FullscreenVideoGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.size(48.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val backdrop = LocalLiquidGlassOverlayBackdrop.current ?: LocalLiquidGlassBackdrop.current
    val isGlass = LocalLiquidGlass.current &&
        isLiquidGlassBackdropSupported() &&
        backdrop != null
    val isDark = LocalIsDarkTheme.current

    Surface(
        onClick = onClick,
        modifier = modifier.then(
            if (isGlass) {
                Modifier.liquidGlassChrome(
                    shape = CircleShape,
                    enabled = true,
                    preset = LiquidGlassPreset.MiniPlayer,
                    backdrop = backdrop,
                )
            } else {
                Modifier
            },
        ),
        shape = CircleShape,
        color = liquidGlassContainerColor(
            color = Color.Black.copy(alpha = 0.48f),
            enabled = isGlass,
            backdrop = backdrop,
        ),
        contentColor = Color.White,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = if (isGlass) null else BorderStroke(
            0.85.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.36f),
                    Color.White.copy(alpha = 0.10f),
                ),
            ),
        ),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

internal enum class SeekDirection { REWIND, FORWARD }

@Composable
internal fun SheetGrabberPill(isDragging: Boolean) {
    val scaleXState = animateFloatAsState(
        targetValue = if (isDragging) 1.22f else 1f,
        animationSpec = ExpressiveMotion.FloatReleaseSpring,
        label = "grabberScaleX",
    )
    val alphaState = animateFloatAsState(
        targetValue = if (isDragging) 0.85f else 0.42f,
        animationSpec = tween(150),
        label = "grabberAlpha",
    )
    Box(
        modifier = Modifier
            .padding(top = 6.dp, bottom = 2.dp)
            .size(width = 36.dp, height = 4.5.dp)
            .graphicsLayer {
                scaleX = scaleXState.value
                alpha = alphaState.value
            }
            .clip(CircleShape)
            .background(Color.White),
    )
}

@Composable
internal fun PlayerProgressSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource,
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
) = com.neonsong.app.features.player.components.PlayerProgressSlider(
    value, onValueChange, onValueChangeFinished, valueRange, enabled, modifier, interactionSource, primaryColor, tertiaryColor
)

internal var isQueueLockedState by mutableStateOf(false)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun PlayerArtwork(
    track: PlayableTrack,
    modifier: Modifier,
    corner: androidx.compose.ui.unit.Dp,
    decodeSizePx: Int? = null,
    canvas: com.neonsong.app.data.canvas.CanvasArtwork? = null,
    isPlaying: Boolean = false,
    pausedForTransition: Boolean = false,
    transformations: List<coil.transform.Transformation> = emptyList(),
    onAspectRatioChanged: (Float) -> Unit = {},
    deferArtworkResolve: Boolean = false,
) = com.neonsong.app.features.player.components.PlayerArtwork(
    track,
    modifier,
    corner,
    decodeSizePx,
    canvas,
    isPlaying,
    pausedForTransition,
    transformations,
    onAspectRatioChanged,
    deferArtworkResolve,
)

internal fun formatTime(ms: Long): String = com.neonsong.app.features.player.domain.formatTime(ms)

private val inlineLyricBlurPool = android.util.LruCache<Int, BlurEffect>(24)

private fun getInlinePooledBlurEffect(radiusPx: Float): BlurEffect? {
    if (radiusPx <= 0.35f) return null
    val key = (radiusPx * 2f).roundToInt()
    if (key <= 0) return null
    return inlineLyricBlurPool.get(key) ?: run {
        val qRadius = key / 2f
        val effect = BlurEffect(qRadius, qRadius, TileMode.Clamp)
        inlineLyricBlurPool.put(key, effect)
        effect
    }
}

internal fun LyricLine.hasMovingInlineSyllable(positionMs: Long): Boolean =
    syllables.any { positionMs >= it.timeMs && positionMs - it.timeMs < it.durationMs }

internal fun advanceInlineWordFill(display: Double, target: Double, frameStep: Double): Double {
    val predicted = display + frameStep
    val error = target - predicted
    if (abs(error) > 180.0) return target
    return (predicted + error * 0.28).coerceIn(display, maxOf(display, target))
}

@Composable
private fun rememberInlineLyricFramePosition(sampleMs: State<Long>, speed: Float): State<Long> {
    val displayMs = remember(sampleMs) { mutableLongStateOf(sampleMs.value) }
    val speedState by rememberUpdatedState(speed.coerceIn(0.5f, 2f))
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, sampleMs) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastSample = sampleMs.value
            var sampleFrameNanos = -1L
            var lastFrameNanos = -1L
            var display = lastSample.toDouble()
            while (true) {
                withFrameNanos { now ->
                    val sample = sampleMs.value
                    val spd = speedState.toDouble()
                    if (sample != lastSample || sampleFrameNanos < 0L) {
                        lastSample = sample
                        sampleFrameNanos = now
                    }
                    val target = sample + (((now - sampleFrameNanos) / 1_000_000.0) * spd).coerceAtMost(240.0)
                    val frameDt = if (lastFrameNanos < 0L) 0.0 else ((now - lastFrameNanos) / 1_000_000.0) * spd
                    lastFrameNanos = now
                    display = advanceInlineWordFill(display, target, frameDt)
                    displayMs.longValue = display.toLong()
                }
            }
        }
    }
    return displayMs
}

/**
 * 120Hz frame-interpolated Apple Music-style Liquid Glass live lyric capsule anchored cleanly
 * inside FullPlayer & Video Mode with smooth duet left/right vocal separation, feathered wave
 * word-fill, blur-into-focus line transitions, pre-vocal countdown dots, and upcoming line peek.
 */
@Composable
internal fun InlinePlayerLyricsCornerOverlay(
    lyricsState: LyricsUiState,
    progressState: StateFlow<PlaybackProgressState>,
    isPlaying: Boolean,
    playbackSpeed: Float,
    lyricsOffsetMs: Long,
    ambientColor: Color,
    onOpenFullLyrics: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryColor: Color = ambientColor,
    useVideoBackdropScrim: Boolean = false,
    lyricsTapEnabled: Boolean = true,
    onDoubleTapChrome: (() -> Unit)? = null,
    onTripleTapChrome: (() -> Unit)? = null,
) {
    val success = lyricsState as? LyricsUiState.Success ?: return
    if (success.isInstrumental) return
    val syncedLines = success.lines
    val fallbackPlainLine = remember(success.plainLyrics) {
        success.plainLyrics
            ?.lineSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() }
            .orEmpty()
    }
    if (syncedLines.isEmpty() && fallbackPlainLine.isEmpty()) return

    val offsetState by rememberUpdatedState(lyricsOffsetMs)
    val sampleMs = if (syncedLines.isEmpty()) remember { mutableLongStateOf(0L) } else {
        val progress = progressState.collectAsStateWithLifecycle()
        remember(progress) { derivedStateOf { progress.value.positionMs } }
    }
    val activeIndex by remember(syncedLines, sampleMs) {
        derivedStateOf {
            if (syncedLines.isEmpty()) -1
            else activeLineIndex(syncedLines, (sampleMs.value + offsetState).coerceAtLeast(0L))
        }
    }

    val resolvedSlotIndex = if (syncedLines.isNotEmpty()) {
        if (activeIndex in syncedLines.indices) activeIndex else 0
    } else -1
    val activeSlotLine = syncedLines.getOrNull(resolvedSlotIndex)
    if (activeSlotLine == null && fallbackPlainLine.isBlank()) return

    val activeIsBgRow = activeSlotLine?.let { it.syllables.isNotEmpty() && it.syllables.all { s -> s.isBackground } } == true
    val activeIsSecondary = activeSlotLine?.vocalist == 1
    val smoothEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    val exitEasing = remember { CubicBezierEasing(0.4f, 0f, 1f, 1f) }

    val density = LocalDensity.current
    val featherPx = remember(density) { with(density) { 24.dp.toPx() } }
    val tapInteraction = remember { MutableInteractionSource() }
    val tapGestureMod = if (onDoubleTapChrome != null || onTripleTapChrome != null) {
        Modifier.pointerInput(lyricsTapEnabled, onOpenFullLyrics, onDoubleTapChrome, onTripleTapChrome) {
            detectPlayerChromeTaps(
                onSingleTap = { if (lyricsTapEnabled) onOpenFullLyrics() },
                onDoubleTap = { onDoubleTapChrome?.invoke() },
                onTripleTap = { onTripleTapChrome?.invoke() },
            )
        }
    } else {
        Modifier.clickable(
            interactionSource = tapInteraction,
            indication = null,
            enabled = lyricsTapEnabled,
            onClick = onOpenFullLyrics,
        )
    }

    val baseStyle = MaterialTheme.typography.titleMedium.copy(
        fontSize = if (activeIsBgRow) 15.5.sp else 17.5.sp,
        lineHeight = if (activeIsBgRow) 21.sp else 23.sp,
        letterSpacing = (-0.28).sp,
        fontWeight = if (activeIsBgRow) FontWeight.Bold else FontWeight.ExtraBold,
        textMotion = TextMotion.Static,
    )
    val dimStyle = remember(baseStyle, useVideoBackdropScrim) {
        if (useVideoBackdropScrim) {
            baseStyle.copy(
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.92f),
                    offset = Offset(0f, 2f),
                    blurRadius = 14f,
                ),
            )
        } else {
            baseStyle.copy(
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.35f),
                    offset = Offset(0f, 1f),
                    blurRadius = 6f,
                ),
            )
        }
    }
    val subStyle = MaterialTheme.typography.bodySmall.copy(
        fontSize = 12.5.sp,
        lineHeight = 17.sp,
        letterSpacing = (-0.12).sp,
        fontWeight = FontWeight.Medium,
        textMotion = TextMotion.Static,
    )

    val preEntryMode = syncedLines.isNotEmpty() && activeIndex < 0
    val nextInterludeLine = if (syncedLines.isNotEmpty() && activeIndex in syncedLines.indices) {
        syncedLines.getOrNull(activeIndex + 1)
    } else if (preEntryMode) {
        syncedLines.firstOrNull()
    } else null
    val countdownTargetMs by remember(syncedLines, activeIndex, preEntryMode, sampleMs) {
        derivedStateOf {
            val pos = (sampleMs.value + offsetState).coerceAtLeast(0L)
            when {
                preEntryMode && activeSlotLine != null && activeSlotLine.timeMs - pos in 120L..25_000L ->
                    activeSlotLine.timeMs
                activeSlotLine != null && activeSlotLine.durationMs > 0L &&
                    nextInterludeLine != null &&
                    pos > activeSlotLine.timeMs + activeSlotLine.durationMs + 800L &&
                    nextInterludeLine.timeMs - pos in 200L..25_000L ->
                    nextInterludeLine.timeMs
                else -> -1L
            }
        }
    }
    val animatingSyllable by remember(activeSlotLine, sampleMs) {
        derivedStateOf(structuralEqualityPolicy()) {
            activeSlotLine?.hasMovingInlineSyllable(sampleMs.value + offsetState) == true
        }
    }
    val framePositionMs = if (isPlaying && (countdownTargetMs > 0L || animatingSyllable)) {
        rememberInlineLyricFramePosition(sampleMs, playbackSpeed)
    } else sampleMs
    val countdownAlignEnd = if (preEntryMode) {
        activeIsSecondary || activeIsBgRow
    } else {
        (nextInterludeLine?.vocalist == 1) ||
            (nextInterludeLine?.syllables?.isNotEmpty() == true && nextInterludeLine.syllables.all { it.isBackground })
    }

    val containerAlign = if (activeIsSecondary || activeIsBgRow) Alignment.CenterEnd else Alignment.CenterStart

    Box(
        modifier = modifier
            .then(tapGestureMod)
            .padding(
                horizontal = if (useVideoBackdropScrim) 8.dp else 4.dp,
                vertical = if (useVideoBackdropScrim) 4.dp else 2.dp,
            ),
        contentAlignment = containerAlign,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            AnimatedVisibility(
                visible = isPlaying && countdownTargetMs > 0L,
                enter = fadeIn(tween(260, easing = smoothEasing)),
                exit = fadeOut(tween(220, easing = exitEasing)),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = if (countdownAlignEnd) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    InlineVocalAnticipationDots(
                        targetTimeMs = countdownTargetMs.coerceAtLeast(0L),
                        currentPositionMs = { (framePositionMs.value + offsetState).coerceAtLeast(0L) },
                        accentColor = if (countdownAlignEnd) secondaryColor else ambientColor,
                    )
                }
            }

            AnimatedContent(
                targetState = resolvedSlotIndex,
                transitionSpec = {
                    val direction = if (targetState >= initialState) 1 else -1
                    (fadeIn(tween(330, easing = smoothEasing)) +
                        slideInVertically(
                            animationSpec = spring(dampingRatio = 0.93f, stiffness = 180f),
                            initialOffsetY = { direction * (it * 0.30f).roundToInt() },
                        ))
                        .togetherWith(
                            fadeOut(tween(240, easing = exitEasing)) +
                                slideOutVertically(
                                    animationSpec = tween(260, easing = smoothEasing),
                                    targetOffsetY = { -direction * (it * 0.22f).roundToInt() },
                                ),
                        )
                        .using(
                            SizeTransform(clip = false) { _, _ ->
                                spring(dampingRatio = 0.90f, stiffness = 240f)
                            },
                        )
                },
                contentAlignment = containerAlign,
                label = "appleInlineCornerLyric",
            ) { slotIdx ->
                val slotLine = if (slotIdx >= 0) syncedLines.getOrNull(slotIdx) else null
                val slotText = slotLine?.text?.trim()?.ifBlank { "♪" } ?: fallbackPlainLine
                if (slotText.isBlank()) return@AnimatedContent

                val slotIsBg = slotLine?.let { it.syllables.isNotEmpty() && it.syllables.all { s -> s.isBackground } } == true
                val slotIsSecondary = slotLine?.vocalist == 1
                val slotDuetRight = slotIsSecondary || slotIsBg
                val slotRtl = slotLine?.isRtl == true
                val slotPivotX = if (slotRtl xor slotDuetRight) 1f else 0f
                val slotAccent = if (slotIsSecondary) secondaryColor else ambientColor
                val slotGlowColor = remember(slotAccent) { lerp(slotAccent, Color.White, 0.58f) }
                val slotAlign = if (slotDuetRight) Alignment.CenterEnd else Alignment.CenterStart
                val slotTextAlign = if (slotDuetRight) TextAlign.End else TextAlign.Start
                val slotWaitingIntro = preEntryMode && slotIdx == 0 && (slotLine?.timeMs ?: 0L) > 0L

                val slotGlowStyle = remember(baseStyle, slotGlowColor, useVideoBackdropScrim) {
                    baseStyle.copy(
                        shadow = Shadow(
                            color = if (useVideoBackdropScrim) slotGlowColor.copy(alpha = 0.96f) else slotGlowColor.copy(alpha = 0.84f),
                            offset = Offset.Zero,
                            blurRadius = if (useVideoBackdropScrim) 26f else 22f,
                        ),
                    )
                }

                // Smooth Apple blur-into-focus + micro-scale onset per entering line
                val onsetProgress = remember(slotIdx) { Animatable(0f) }
                LaunchedEffect(slotIdx, slotWaitingIntro) {
                    if (!slotWaitingIntro) {
                        onsetProgress.snapTo(0f)
                        onsetProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = spring(
                                dampingRatio = 0.86f,
                                stiffness = 200f,
                                visibilityThreshold = 0.002f,
                            ),
                        )
                    } else {
                        onsetProgress.snapTo(1f)
                    }
                }

                val layoutDir = if (slotRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                transformOrigin = TransformOrigin(slotPivotX, 0.5f)
                                val t = onsetProgress.value
                                val s = 0.96f + (1f - 0.96f) * t
                                scaleX = s
                                scaleY = s
                                val baseAlpha = when {
                                    slotWaitingIntro -> 0.54f
                                    slotIsBg -> 0.88f
                                    else -> 1f
                                }
                                alpha = baseAlpha * (0.70f + 0.30f * t)
                            },
                        horizontalAlignment = if (slotDuetRight) Alignment.End else Alignment.Start,
                    ) {
                        if (slotLine != null && slotLine.hasSyllables) {
                            val featherBrush = remember(slotRtl, featherPx) {
                                Brush.horizontalGradient(
                                    colors = if (slotRtl) listOf(Color.Transparent, Color.Black)
                                             else listOf(Color.Black, Color.Transparent),
                                    endX = featherPx,
                                )
                            }
                            val displayTexts = remember(slotLine) { resolveSyllableDisplayTexts(slotLine) }
                            val fullText = remember(slotLine, displayTexts) {
                                slotLine.syllables.indices.joinToString("") {
                                    displayTexts.getOrElse(it) { slotLine.syllables[it].text }
                                }.ifBlank { slotText }
                            }
                            val charRanges = remember(slotLine, displayTexts) {
                                var offset = 0
                                slotLine.syllables.indices.map { i ->
                                    val start = offset
                                    offset += displayTexts.getOrElse(i) { slotLine.syllables[i].text }.length
                                    start to offset
                                }
                            }
                            var textLayout by remember(fullText, slotDuetRight) { mutableStateOf<TextLayoutResult?>(null) }

                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = slotAlign) {
                                Text(
                                    text = fullText,
                                    style = dimStyle,
                                    color = Color.White.copy(alpha = if (useVideoBackdropScrim) 0.42f else 0.34f),
                                    textAlign = slotTextAlign,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { textLayout = it },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                val inlineGlassBrush = com.neonsong.app.features.lyrics.rememberLiquidGlassActiveInkBrush(
                                    accentColor = MaterialTheme.colorScheme.primary,
                                    lineHeight = slotGlowStyle.lineHeight,
                                    tintMix = 0.12f,
                                )
                                LyricInkText(
                                    text = fullText,
                                    style = slotGlowStyle.copy(brush = inlineGlassBrush, alpha = 0.98f),
                                    textAlign = slotTextAlign,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                        .drawWithContent {
                                            val l = textLayout ?: return@drawWithContent
                                            val textLength = fullText.length
                                            if (textLength == 0) return@drawWithContent
                                            val pos = (framePositionMs.value + offsetState).coerceAtLeast(0L)
                                            var fill = 0f
                                            var sylIdx = -1
                                            var sylP = 0f
                                            for (i in slotLine.syllables.indices) {
                                                val syl = slotLine.syllables[i]
                                                if (pos < syl.timeMs) break
                                                val (cs, ce) = charRanges[i]
                                                val linear = if (syl.durationMs <= 0L) 1f
                                                else ((pos - syl.timeMs).toFloat() / syl.durationMs).coerceIn(0f, 1f)
                                                val p = linear * linear * (3f - 2f * linear)
                                                fill = cs + (ce - cs) * p
                                                sylIdx = i
                                                sylP = p
                                                if (p < 1f) break
                                            }
                                            if (fill <= 0f) return@drawWithContent
                                            if (fill >= textLength) {
                                                drawContent()
                                                return@drawWithContent
                                            }

                                            val (sCs, sCe) = charRanges[sylIdx]
                                            val startIdx = sCs.coerceIn(0, textLength - 1)
                                            val lastIdx = (sCe - 1).coerceIn(startIdx, textLength - 1)
                                            val sameLine = l.getLineForOffset(startIdx) == l.getLineForOffset(lastIdx)
                                            val activeVisualLine: Int
                                            val wipeX: Float
                                            if (sameLine) {
                                                activeVisualLine = l.getLineForOffset(startIdx)
                                                val xs = l.getHorizontalPosition(startIdx, true)
                                                val xe = if (sCe < textLength && l.getLineForOffset(sCe) == activeVisualLine) {
                                                    l.getHorizontalPosition(sCe, true)
                                                } else if (slotRtl) l.getLineLeft(activeVisualLine) else l.getLineRight(activeVisualLine)
                                                wipeX = xs + (xe - xs) * sylP
                                            } else {
                                                val charIdx = fill.toInt().coerceIn(0, textLength - 1)
                                                val frac = fill - charIdx
                                                activeVisualLine = l.getLineForOffset(charIdx)
                                                val x0 = l.getHorizontalPosition(charIdx, true)
                                                val x1 = if (charIdx + 1 < textLength && l.getLineForOffset(charIdx + 1) == activeVisualLine) {
                                                    l.getHorizontalPosition(charIdx + 1, true)
                                                } else if (slotRtl) l.getLineLeft(activeVisualLine) else l.getLineRight(activeVisualLine)
                                                wipeX = x0 + (x1 - x0) * frac
                                            }

                                            drawContent()

                                            val w = size.width.coerceAtLeast(1f)
                                            val lineTop = l.getLineTop(activeVisualLine)
                                            val lineBottom = l.getLineBottom(activeVisualLine)
                                            val lineStartX = l.getLineLeft(activeVisualLine)
                                            val lineEndX = l.getLineRight(activeVisualLine)
                                            val lineSpan = (lineEndX - lineStartX).coerceAtLeast(1f)

                                            val featherLeft = if (slotRtl) {
                                                val lineFrac = ((lineEndX - wipeX) / lineSpan).coerceIn(0f, 1f)
                                                lineEndX - (lineSpan + featherPx) * lineFrac
                                            } else {
                                                val lineFrac = ((wipeX - lineStartX) / lineSpan).coerceIn(0f, 1f)
                                                lineStartX + (lineSpan + featherPx) * lineFrac - featherPx
                                            }

                                            translate(left = featherLeft, top = lineTop) {
                                                drawRect(featherBrush, Offset(-featherLeft, 0f),
                                                    Size(w, (lineBottom - lineTop).coerceAtLeast(1f)), blendMode = BlendMode.DstIn)
                                            }
                                            if (lineBottom < size.height) {
                                                drawRect(
                                                    color = Color.Transparent,
                                                    topLeft = Offset(0f, lineBottom),
                                                    size = Size(w, size.height - lineBottom),
                                                    blendMode = BlendMode.Clear,
                                                )
                                            }
                                        },
                                )
                            }
                        } else {
                            val inlinePlainGlassBrush = com.neonsong.app.features.lyrics.rememberLiquidGlassActiveInkBrush(
                                accentColor = MaterialTheme.colorScheme.primary,
                                lineHeight = slotGlowStyle.lineHeight,
                                tintMix = 0.12f,
                            )
                            LyricInkText(
                                text = slotText,
                                style = (if (slotWaitingIntro) dimStyle else slotGlowStyle).copy(
                                    brush = inlinePlainGlassBrush,
                                    alpha = if (slotWaitingIntro) 0.56f else 0.98f,
                                ),
                                textAlign = slotTextAlign,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        slotLine?.transliteration?.takeIf { it.isNotBlank() }?.let { translit ->
                            Text(
                                text = translit,
                                style = subStyle,
                                color = Color.White.copy(alpha = 0.72f),
                                textAlign = slotTextAlign,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineVocalAnticipationDots(
    targetTimeMs: Long,
    currentPositionMs: () -> Long,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val dotGlow = remember(accentColor) { lerp(accentColor, Color.White, 0.52f) }
    Canvas(
        modifier = modifier
            .width(34.dp)
            .height(10.dp),
    ) {
        val pos = currentPositionMs()
        val remaining = (targetTimeMs - pos).coerceAtLeast(0L)
        val dotRadius = 2.8.dp.toPx()
        val spacing = 10.dp.toPx()
        val centerY = size.height / 2f
        val startX = dotRadius + 2.dp.toPx()

        // Animate 3 dots filling smoothly in sequence over the last 3.6 seconds before vocals drop
        val windowMs = 3600f
        val progress = (1f - (remaining / windowMs).coerceIn(0f, 1f))
        val pulse = (kotlin.math.sin((pos % 1200L) / 1200f * 2f * kotlin.math.PI.toFloat()) + 1f) * 0.5f

        for (i in 0 until 3) {
            val dotThreshold = i / 3f
            val dotLocal = ((progress - dotThreshold) * 3f).coerceIn(0f, 1f)
            val baseScale = 0.72f + 0.28f * dotLocal + (if (dotLocal in 0.05f..0.95f) 0.14f * pulse else 0f)
            val alpha = 0.26f + 0.68f * dotLocal
            drawCircle(
                color = dotGlow.copy(alpha = alpha.coerceIn(0.20f, 0.96f)),
                radius = dotRadius * baseScale,
                center = Offset(startX + i * spacing, centerY),
            )
        }
    }
}
