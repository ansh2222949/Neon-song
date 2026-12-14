@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
)

package com.neonsong.app.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.drawOutline
import com.neonsong.app.data.lyrics.LyricsTranslationUiState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.neonsong.app.data.artwork.ArtworkNormalizer
import com.neonsong.app.data.local.CanvasStyle
import com.neonsong.app.data.local.LyricsAnimation
import com.neonsong.app.data.local.LyricsTextStyle
import com.neonsong.app.data.local.LyricsUiVersion
import com.neonsong.app.data.local.PlayerFaceStyle
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.features.player.components.StudioTab
import com.neonsong.app.features.lyrics.LyricsUiState
import com.neonsong.app.features.player.components.MainControls
import com.neonsong.app.features.player.components.PlayerArtwork
import com.neonsong.app.features.player.components.PlayerFloatingDock
import com.neonsong.app.features.player.components.PlayerProgressSlider
import com.neonsong.app.features.player.components.SeekBar
import com.neonsong.app.features.player.components.rememberSpatialTilt
import com.neonsong.app.features.player.domain.FullPlayerTab
import com.neonsong.app.features.player.domain.formatTime
import com.neonsong.app.features.player.domain.toGeneratedTrack
import com.neonsong.app.features.queue.QueuePanel
import com.neonsong.app.playback.AutoMixState
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.playback.PlaybackChromeState
import com.neonsong.app.playback.PlaybackProgressState
import com.neonsong.app.ui.common.ArtworkViewModel
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.PredictiveBackScreen
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.rememberMusicKineticMotion
import com.neonsong.app.ui.theme.AnimatedIconButton
import com.neonsong.app.ui.theme.bounceClick
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.LocalLiquidGlassBackdrop
import com.neonsong.app.ui.theme.LocalLiquidGlassOverlayBackdrop
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassContainerColor
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.rememberLayerBackdrop
import com.neonsong.app.util.LocalHapticManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun PlayerHostExpandedSheetLayer(
    viewModel: PlayerViewModel,
    state: PlaybackChromeState,
    sheetController: AppleSheetController,
    activeFaceStyle: PlayerFaceStyle,
    isInPipMode: Boolean,
    isWatchPlayerActive: Boolean,
    isSheetActive: Boolean,
    isSheetSettledExpanded: Boolean,
    expanded: Boolean,
    currentTab: FullPlayerTab,
    onTabChange: (FullPlayerTab) -> Unit,
    isVideoMode: Boolean,
    isVideoFullscreen: Boolean,
    onVideoFullscreenChange: (Boolean) -> Unit,
    videoScalingMode: VideoScalingMode,
    onVideoScalingModeChange: (VideoScalingMode) -> Unit,
    onOpenVideoQuality: () -> Unit,
    onToggleVideoMode: () -> Unit,
    onSetVideoMode: (Boolean) -> Unit = {},
    onCloseVideoMode: () -> Unit,
    activeVideoId: String?,
    playerDismissProgress: Float,
    screenWidthPx: Float,
    screenHeightPx: Float,
    totalTravelPx: Float,
    sheetClipShape: Shape,
    shouldHideStaticArtworkForMorph: Boolean,
    onCollapse: () -> Unit,
    onOpenArtist: (String) -> Unit,
    topBarVisible: Boolean = true,
    playerControlsVisible: Boolean = true,
    bottomDockVisible: Boolean = true,
    autoHidePlayerControlsEnabled: Boolean = false,
    onSetAutoHidePlayerControlsEnabled: (Boolean) -> Unit = {},
    onPlayerInteraction: () -> Unit = {},
    onToggleBottomDock: () -> Unit = {},
    onTogglePlayerControls: () -> Unit = {},
    onShowPlayerControls: () -> Unit = {},
    onScrubbingChange: (Boolean) -> Unit = {},
    onDialogVisibilityChange: (Boolean) -> Unit = {},
) {
            // 3. FullPlayer Sheet (Stays at zIndex = 0f so it NEVER covers FloatingMorphArtworkOverlay)
            if (!isInPipMode && !isWatchPlayerActive && state.current != null && isSheetActive) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val progress = sheetController.progress.value.coerceIn(0f, 1f)
                            if (isVideoFullscreen) {
                                translationY = playerDismissProgress * 180f
                                alpha = if (progress <= 0.001f) 0f else (progress / 0.18f).coerceIn(0f, 1f)
                                val fsScale = 1f - (playerDismissProgress * 0.06f)
                                scaleX = fsScale
                                scaleY = fsScale
                                clip = false
                            } else {
                                when (activeFaceStyle) {
                                    PlayerFaceStyle.DEFAULT -> {
                                        translationY = (1f - progress) * screenHeightPx + (playerDismissProgress * 180f)
                                        alpha = if (progress <= 0.001f) 0f else (progress / 0.18f).coerceIn(0f, 1f)
                                        val sheetScale = androidx.compose.ui.util.lerp(0.92f, 1.0f, (progress / 0.85f).coerceIn(0f, 1f)) *
                                            (1f - (playerDismissProgress * 0.06f))
                                        scaleX = sheetScale
                                        scaleY = sheetScale
                                        transformOrigin = TransformOrigin(0.5f, 0.96f)
                                    }
                                    PlayerFaceStyle.BACKGROUND_ONLY -> {
                                        // Ambient Living Canvas: Dreamy center-out curtain bloom (zooms gently in from 1.12f -> 1.0f)
                                        translationY = (1f - progress) * screenHeightPx * 0.24f + (playerDismissProgress * 140f)
                                        alpha = if (progress <= 0.001f) 0f else (progress / 0.36f).coerceIn(0f, 1f)
                                        val bloomScale = androidx.compose.ui.util.lerp(1.12f, 1.0f, progress) *
                                            (1f - (playerDismissProgress * 0.04f))
                                        scaleX = bloomScale
                                        scaleY = bloomScale
                                        transformOrigin = TransformOrigin(0.5f, 0.45f)
                                    }
                                    PlayerFaceStyle.FULLSCREEN_HERO -> {
                                        // Immersive Fullscreen Art: Dramatic theatrical zoom expansion from lower deck
                                        translationY = (1f - progress) * screenHeightPx * 0.56f + (playerDismissProgress * 160f)
                                        alpha = if (progress <= 0.001f) 0f else (progress / 0.24f).coerceIn(0f, 1f)
                                        val heroScale = androidx.compose.ui.util.lerp(0.76f, 1.0f, progress) *
                                            (1f - (playerDismissProgress * 0.06f))
                                        scaleX = heroScale
                                        scaleY = heroScale
                                        transformOrigin = TransformOrigin(0.5f, 0.82f)
                                    }
                                    PlayerFaceStyle.CARD_ONLY -> {
                                        // Studio Clean: Precision 3D studio deck rise & snap with crisp tilt
                                        translationY = (1f - progress) * screenHeightPx * 0.84f + (playerDismissProgress * 180f)
                                        alpha = if (progress <= 0.001f) 0f else (progress / 0.12f).coerceIn(0f, 1f)
                                        val studioScale = androidx.compose.ui.util.lerp(0.84f, 1.0f, progress) *
                                            (1f - (playerDismissProgress * 0.05f))
                                        scaleX = studioScale
                                        scaleY = studioScale
                                        rotationX = (1f - progress) * 14f
                                        cameraDistance = 20f * this.density
                                        transformOrigin = TransformOrigin(0.5f, 0.92f)
                                    }
                                    PlayerFaceStyle.COMPACT -> {
                                        // Compact Studio: Balanced compact glide from mid-lower deck
                                        translationY = (1f - progress) * screenHeightPx * 0.42f + (playerDismissProgress * 160f)
                                        alpha = if (progress <= 0.001f) 0f else (progress / 0.20f).coerceIn(0f, 1f)
                                        val compactScale = androidx.compose.ui.util.lerp(0.90f, 1.0f, progress) *
                                            (1f - (playerDismissProgress * 0.05f))
                                        scaleX = compactScale
                                        scaleY = compactScale
                                        transformOrigin = TransformOrigin(0.5f, 0.72f)
                                    }
                                }
                                if (progress < 0.995f || playerDismissProgress > 0f) {
                                    shape = sheetClipShape
                                    clip = true
                                } else {
                                    clip = false
                                }
                            }
                        }
                        .zIndex(0f),
                ) {
                    PredictiveBackScreen(
                        enabled = expanded && state.current != null && currentTab == FullPlayerTab.NOW_PLAYING && sheetController.isExpanded && !isVideoFullscreen,
                        backgroundColor = Color.Transparent,
                        onBack = onCollapse,
                    ) {
                        ExpandedPlayer(
                            viewModel = viewModel,
                            currentTab = currentTab,
                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                           onTabChange = onTabChange,
                            onRetryLyrics = viewModel::retryLyrics,
                            onCollapse = onCollapse,
                            onOpenArtist = onOpenArtist,
                            topBarVisible = topBarVisible,
                            playerControlsVisible = playerControlsVisible,
                            bottomDockVisible = bottomDockVisible,
                            autoHidePlayerControlsEnabled = autoHidePlayerControlsEnabled,
                            onSetAutoHidePlayerControlsEnabled = onSetAutoHidePlayerControlsEnabled,
                            onPlayerInteraction = onPlayerInteraction,
                            onToggleBottomDock = onToggleBottomDock,
                            onTogglePlayerControls = onTogglePlayerControls,
                            onShowPlayerControls = onShowPlayerControls,
                            onScrubbingChange = onScrubbingChange,
                            onDialogVisibilityChange = onDialogVisibilityChange,
                            isVideoMode = isVideoMode,
                            isVideoFullscreen = isVideoFullscreen,
                            onVideoFullscreenChange = onVideoFullscreenChange,
                            videoScalingMode = videoScalingMode,
                            onVideoScalingModeChange = onVideoScalingModeChange,
                            onOpenVideoQuality = onOpenVideoQuality,
                            onToggleVideoMode = onToggleVideoMode,
                            onSetVideoMode = onSetVideoMode,
                            onCloseVideoMode = onCloseVideoMode,
                            activeVideoId = activeVideoId,
                            isSheetSettled = isSheetSettledExpanded,
                            sheetProgress = { sheetController.progress.value.coerceIn(0f, 1f) },
                            onVerticalDrag = { dy -> sheetController.onDragBy(dy, totalTravelPx) },
                            onVerticalDragEnd = { velY ->
                                sheetController.settle(velocityY = velY, totalTravelPx = totalTravelPx)
                            },
                            onHorizontalDrag = { dx -> sheetController.cardDragX = dx },
                            hideArtworkForMorph = shouldHideStaticArtworkForMorph,
                            onArtworkBoundsChanged = { rawRect, video ->
                                val curP = sheetController.progress.value.coerceIn(0f, 1f)
                                val curScale = if (isVideoFullscreen) {
                                    1f
                                } else {
                                    androidx.compose.ui.util.lerp(0.88f, 1.0f, (curP / 0.90f).coerceIn(0f, 1f))
                                }
                                val curSheetTranslationY = (1f - curP) * screenHeightPx
                                val pivotX = screenWidthPx * 0.5f
                                val pivotY = screenHeightPx * 0.96f
                                val safeScale = curScale.coerceAtLeast(0.5f)
                                val canonicalLeft = pivotX + (rawRect.left - pivotX) / safeScale
                                val canonicalTop = pivotY + ((rawRect.top - curSheetTranslationY) - pivotY) / safeScale
                                val bounds = Rect(
                                    left = canonicalLeft,
                                    top = canonicalTop,
                                    right = canonicalLeft + rawRect.width,
                                    bottom = canonicalTop + rawRect.height,
                                )
                                sheetController.updateFullBounds(bounds, video)
                            },
                        )
                    }
                }
            }
}

@Composable
private fun ExpandedPlayer(
    viewModel: PlayerViewModel,
    currentTab: FullPlayerTab,
    onTabChange: (FullPlayerTab) -> Unit,
    onRetryLyrics: () -> Unit,
    onCollapse: () -> Unit,
    onOpenArtist: (String) -> Unit,
    topBarVisible: Boolean = true,
    playerControlsVisible: Boolean = true,
    bottomDockVisible: Boolean = true,
    autoHidePlayerControlsEnabled: Boolean = false,
    onSetAutoHidePlayerControlsEnabled: (Boolean) -> Unit = {},
    onPlayerInteraction: () -> Unit = {},
    onToggleBottomDock: () -> Unit = {},
    onTogglePlayerControls: () -> Unit = {},
    onShowPlayerControls: () -> Unit = {},
    onScrubbingChange: (Boolean) -> Unit = {},
    onDialogVisibilityChange: (Boolean) -> Unit = {},
    onDragStatusChange: (Boolean) -> Unit = {},
    isVideoMode: Boolean = false,
    isVideoFullscreen: Boolean = false,
    onVideoFullscreenChange: (Boolean) -> Unit = {},
    videoScalingMode: VideoScalingMode = VideoScalingMode.FIT,
    onVideoScalingModeChange: (VideoScalingMode) -> Unit = {},
    onOpenVideoQuality: () -> Unit = {},
    onToggleVideoMode: () -> Unit = {},
    onSetVideoMode: (Boolean) -> Unit = {},
    onCloseVideoMode: () -> Unit = {},
    activeVideoId: String? = null,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    isSheetSettled: Boolean = true,
    sheetProgress: () -> Float = { 1f },
    onVerticalDrag: (Float) -> Unit = {},
    onVerticalDragEnd: (Float) -> Unit = {},
    onHorizontalDrag: (Float) -> Unit = {},
    hideArtworkForMorph: Boolean = false,
    onArtworkBoundsChanged: (bounds: Rect, video: Boolean) -> Unit = { _, _ -> },
) {
    val state by viewModel.fullPlayerState.collectAsStateWithLifecycle()
    val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()
    val canvas by viewModel.canvasState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val likedTrackKeys by viewModel.likedTrackKeys.collectAsStateWithLifecycle()
    val currentTrack = state.current
    val isLiked = currentTrack != null &&
        currentTrack.toGeneratedTrack().key in likedTrackKeys
    val lyricsOffsetMs by viewModel.liveLyricsOffsetMs.collectAsStateWithLifecycle()
    val lyricsTranslationState by viewModel.lyricsTranslationState.collectAsStateWithLifecycle()
    FullPlayer(
        state = state,
        progressState = viewModel.progressState,
        player = viewModel.player,
        studioSettings = settings,
        lyricsState = lyricsState,
        lyricsUiVersion = settings.lyricsUiVersion,
        lyricsTextStyle = settings.lyricsTextStyle,
        lyricsAnimation = settings.lyricsAnimation,
        wavySeekbarEnabled = settings.wavySeekbarEnabled,
        rotatingBackgroundEnabled = settings.rotatingBackgroundEnabled,
        lyricsOffsetMs = lyricsOffsetMs,
        onSetLyricsOffsetMs = viewModel::setLyricsOffsetMs,
        lyricsFontScale = settings.lyricsFontScale,
        onSetLyricsFontScale = viewModel::setLyricsFontScale,
        lyricsTranslationState = lyricsTranslationState,
        onToggleLyricsTranslation = viewModel::toggleLyricsTranslation,
        onToggleLyricsPronunciation = viewModel::toggleLyricsPronunciation,
        onSelectLyricsTranslationLang = viewModel::setLyricsTranslationTargetLang,
        onDisableLyricsAssist = viewModel::disableLyricsAssist,
        onRetryLyricsTranslation = viewModel::retryLyricsTranslation,
        canvas = canvas,
        canvasEnabled = settings.canvasEnabled,
        canvasStyle = settings.canvasStyle,
        canvasFullBleedEnabled = settings.canvasFullBleed,
        preferredFaceStyle = settings.playerFaceStyle,
        inlinePlayerLyricsEnabled = settings.inlinePlayerLyricsEnabled,
        currentTab = currentTab,
        onTabChange = onTabChange,
        onRetryLyrics = onRetryLyrics,
        onCollapse = onCollapse,
        onOpenArtist = onOpenArtist,
        topBarVisible = topBarVisible,
        playerControlsVisible = playerControlsVisible,
        bottomDockVisible = bottomDockVisible,
        autoHidePlayerControlsEnabled = autoHidePlayerControlsEnabled,
        onSetAutoHidePlayerControlsEnabled = onSetAutoHidePlayerControlsEnabled,
        onPlayerInteraction = onPlayerInteraction,
        onToggleBottomDock = onToggleBottomDock,
        onTogglePlayerControls = onTogglePlayerControls,
        onShowPlayerControls = onShowPlayerControls,
        onScrubbingChange = onScrubbingChange,
        onDialogVisibilityChange = onDialogVisibilityChange,
        isLiked = isLiked,
        onToggleLiked = { currentTrack?.let(viewModel::toggleLiked) },
        onDoubleTapLike = { currentTrack?.let(viewModel::like) },
        onDragStatusChange = onDragStatusChange,
        activeVideoId = activeVideoId,
        isVideoMode = isVideoMode,
        isVideoFullscreen = isVideoFullscreen,
        onVideoFullscreenChange = onVideoFullscreenChange,
        videoScalingMode = videoScalingMode,
        onVideoScalingModeChange = onVideoScalingModeChange,
        onOpenVideoQuality = onOpenVideoQuality,
        onToggleVideoMode = onToggleVideoMode,
        onSetVideoMode = onSetVideoMode,
        onCloseVideoMode = onCloseVideoMode,
        sharedTransitionScope = sharedTransitionScope,
        animatedVisibilityScope = animatedVisibilityScope,
        isSheetSettled = isSheetSettled,
        sheetProgress = sheetProgress,
        onVerticalDrag = onVerticalDrag,
        onVerticalDragEnd = onVerticalDragEnd,
        onHorizontalDrag = onHorizontalDrag,
        hideArtworkForMorph = hideArtworkForMorph,
        onArtworkBoundsChanged = onArtworkBoundsChanged,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FullPlayer(
    state: MusicPlayerState,
    progressState: StateFlow<PlaybackProgressState>,
    player: MusicPlayer,
    studioSettings: MiscSettings,
    lyricsState: LyricsUiState,
    lyricsUiVersion: LyricsUiVersion = LyricsUiVersion.MODERN,
    lyricsTextStyle: LyricsTextStyle = LyricsTextStyle.MATCH_DESIGN,
    lyricsAnimation: LyricsAnimation = LyricsAnimation.APPLE_FLUID,
    wavySeekbarEnabled: Boolean = true,
    rotatingBackgroundEnabled: Boolean = true,
    lyricsOffsetMs: Long = 0L,
    onSetLyricsOffsetMs: ((Long) -> Unit)? = null,
    lyricsFontScale: Float = 1.0f,
    onSetLyricsFontScale: ((Float) -> Unit)? = null,
    lyricsTranslationState: LyricsTranslationUiState = LyricsTranslationUiState(),
    onToggleLyricsTranslation: () -> Unit = {},
    onToggleLyricsPronunciation: () -> Unit = {},
    onSelectLyricsTranslationLang: (String) -> Unit = {},
    onDisableLyricsAssist: () -> Unit = {},
    onRetryLyricsTranslation: () -> Unit = {},
    canvas: com.neonsong.app.data.canvas.CanvasArtwork? = null,
    canvasEnabled: Boolean = true,
    canvasStyle: CanvasStyle = CanvasStyle.SPOTIFY,
    canvasFullBleedEnabled: Boolean = true,
    preferredFaceStyle: PlayerFaceStyle = PlayerFaceStyle.DEFAULT,
    inlinePlayerLyricsEnabled: Boolean = false,
    currentTab: FullPlayerTab,
    onTabChange: (FullPlayerTab) -> Unit,
    onRetryLyrics: () -> Unit,
    onCollapse: () -> Unit,
    onOpenArtist: (String) -> Unit = {},
    topBarVisible: Boolean = true,
    playerControlsVisible: Boolean = true,
    bottomDockVisible: Boolean = true,
    autoHidePlayerControlsEnabled: Boolean = false,
    onSetAutoHidePlayerControlsEnabled: (Boolean) -> Unit = {},
    onPlayerInteraction: () -> Unit = {},
    onToggleBottomDock: () -> Unit = {},
    onTogglePlayerControls: () -> Unit = {},
    onShowPlayerControls: () -> Unit = {},
    onScrubbingChange: (Boolean) -> Unit = {},
    onDialogVisibilityChange: (Boolean) -> Unit = {},
    isLiked: Boolean = false,
    onToggleLiked: () -> Unit = {},
    onDoubleTapLike: () -> Unit = {},
    onDragStatusChange: (Boolean) -> Unit = {},
    activeVideoId: String? = null,
    isVideoMode: Boolean = false,
    isVideoFullscreen: Boolean = false,
    onVideoFullscreenChange: (Boolean) -> Unit = {},
    videoScalingMode: VideoScalingMode = VideoScalingMode.FIT,
    onVideoScalingModeChange: (VideoScalingMode) -> Unit = {},
    onOpenVideoQuality: () -> Unit = {},
    onToggleVideoMode: (() -> Unit)? = null,
    onSetVideoMode: ((Boolean) -> Unit)? = null,
    onCloseVideoMode: (() -> Unit)? = null,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    isSheetSettled: Boolean = true,
    sheetProgress: () -> Float = { 1f },
    onVerticalDrag: (Float) -> Unit = {},
    onVerticalDragEnd: (Float) -> Unit = {},
    onHorizontalDrag: (Float) -> Unit = {},
    hideArtworkForMorph: Boolean = false,
    onArtworkBoundsChanged: (bounds: Rect, video: Boolean) -> Unit = { _, _ -> },
) {
    val track = state.current ?: return
    val hapticManager = LocalHapticManager.current
    val effectiveVideoId = activeVideoId?.takeIf { it.isNotBlank() }
    val hasVideo = !effectiveVideoId.isNullOrBlank()
    val view = LocalView.current
    val enterVideoMode = {
        if (hasVideo && !isVideoMode) {
            onToggleVideoMode?.invoke()
        }
    }

    val closeVideoMode = {
        view.context.findActivity()?.requestedOrientation =
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onVideoFullscreenChange(false)
        onCloseVideoMode?.invoke()
    }
    BackHandler(enabled = isVideoMode) {
        if (isVideoFullscreen) {
            onVideoFullscreenChange(false)
        } else {
            closeVideoMode()
        }
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(view.context, isVideoMode, lifecycleOwner) {
        if (!isVideoMode) return@DisposableEffect onDispose {}
        val ctx = view.context
        val powerManager = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager

        fun switchToVoice() {
            if (isVideoMode) {
                closeVideoMode()
            }
        }

        val screenOffReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    switchToVoice()
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        ContextCompat.registerReceiver(
            ctx,
            screenOffReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val lifecycleObserver = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                if (powerManager?.isInteractive == false) {
                    switchToVoice()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            runCatching { ctx.unregisterReceiver(screenOffReceiver) }
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
        }
    }

    var showLyricsOffsetDialog by rememberSaveable { mutableStateOf(false) }
    var showSignalPath by rememberSaveable { mutableStateOf(false) }
    var initialStudioTab by rememberSaveable { mutableStateOf(StudioTab.Spatial) }
    var showAudioControls by rememberSaveable { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val isLandscapeScreen = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val playerFaceStyle = preferredFaceStyle
    val fullDark = com.neonsong.app.ui.theme.LocalFullDarkAmoled.current
    val isCompactStyle = playerFaceStyle == PlayerFaceStyle.COMPACT
    val isCanvasActive = canvasEnabled && canvas != null && !isVideoMode
    // CARD_ONLY & COMPACT always keep the sleek framed Card visible (never overridden by fullscreen Canvas),
    // while DEFAULT / BACKGROUND_ONLY / FULLSCREEN_HERO adapt smoothly across portrait & landscape.
    val showSpotifyFullscreenCanvas = isCanvasActive &&
        canvasStyle == CanvasStyle.SPOTIFY &&
        canvasFullBleedEnabled &&
        !isLandscapeScreen &&
        playerFaceStyle != PlayerFaceStyle.CARD_ONLY &&
        playerFaceStyle != PlayerFaceStyle.COMPACT
    val showAppleFullBleedCanvas = canvasEnabled &&
        canvasStyle == CanvasStyle.APPLE_MUSIC &&
        canvasFullBleedEnabled &&
        !isLandscapeScreen &&
        !isVideoMode &&
        (playerFaceStyle == PlayerFaceStyle.BACKGROUND_ONLY || playerFaceStyle == PlayerFaceStyle.FULLSCREEN_HERO)
    val showFullBleedCanvas = showSpotifyFullscreenCanvas || showAppleFullBleedCanvas
    val showBackgroundCoverHero = !showSpotifyFullscreenCanvas &&
        canvasFullBleedEnabled &&
        !isLandscapeScreen &&
        !isVideoMode &&
        (playerFaceStyle == PlayerFaceStyle.DEFAULT || playerFaceStyle == PlayerFaceStyle.BACKGROUND_ONLY)
    val showSleeveCanvas = isCanvasActive && !showFullBleedCanvas
    val prevTrack = remember(state.queue, state.currentIndex) {
        state.queue.getOrNull(state.currentIndex - 1)
    }
    val nextTrack = remember(state.queue, state.currentIndex) {
        state.queue.getOrNull(state.currentIndex + 1)
    }
    val activeCanvas = remember(canvas, showFullBleedCanvas, canvasEnabled, isVideoMode) {
        if (!canvasEnabled || isVideoMode) {
            null
        } else {
            val tall = canvas?.tallUrl
            if (showFullBleedCanvas && canvas != null && !tall.isNullOrBlank() && tall != canvas.url) {
                canvas.copy(url = tall, fallbackUrl = canvas.fallbackUrl ?: canvas.url)
            } else {
                canvas
            }
        }
    }
    var canvasAspect by remember(activeCanvas?.url) { mutableFloatStateOf(0f) }
    var canvasRendered by remember(activeCanvas?.url) { mutableStateOf(false) }
    var lyricsFullscreen by rememberSaveable(currentTab) { mutableStateOf(false) }
    var showTrackMenu by rememberSaveable(track.videoId, track.title) { mutableStateOf(false) }
    var isScrubbingState by remember { mutableStateOf(false) }
    var isDismissDragging by remember { mutableStateOf(false) }
    LaunchedEffect(isDismissDragging) { onDragStatusChange(isDismissDragging) }
    val isAnyPlayerSheetOpen = showTrackMenu || showLyricsOffsetDialog || showSignalPath || showAudioControls
    // Use LaunchedEffect for system bars & orientation switching so config-change recompositions never cancel landscape.
    LaunchedEffect(
        view,
        lyricsFullscreen,
        isVideoFullscreen,
        isSheetSettled,
        currentTab,
        topBarVisible,
        playerControlsVisible,
        isAnyPlayerSheetOpen,
    ) {
        val fullscreenActive = lyricsFullscreen || isVideoFullscreen
        val activity = view.context.findActivity()
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        val hideFullSystemChrome = isSheetSettled &&
            !isAnyPlayerSheetOpen &&
            currentTab == FullPlayerTab.NOW_PLAYING &&
            !playerControlsVisible
        val hideTopStatusBarOnly = isSheetSettled &&
            !isAnyPlayerSheetOpen &&
            currentTab == FullPlayerTab.NOW_PLAYING &&
            !topBarVisible &&
            playerControlsVisible

        when {
            fullscreenActive || hideFullSystemChrome -> {
                controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller?.hide(WindowInsetsCompat.Type.systemBars())
            }
            hideTopStatusBarOnly -> {
                controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller?.hide(WindowInsetsCompat.Type.statusBars())
                controller?.show(WindowInsetsCompat.Type.navigationBars())
            }
            else -> {
                controller?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        // Let fullscreen video follow the phone's rotation, including portrait lock.
        activity?.requestedOrientation = if (isVideoFullscreen) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER
        } else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    DisposableEffect(Unit) {
        onDispose {
            val activity = view.context.findActivity()
            activity?.window?.let { WindowCompat.getInsetsController(it, view) }
                ?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    val musicKinetic = rememberMusicKineticMotion(
        player = player,
        enabled = currentTab == FullPlayerTab.NOW_PLAYING &&
            state.isPlaying &&
            !state.isBuffering &&
            isSheetSettled &&
            !isDismissDragging &&
            !isVideoMode &&
            !isScrubbingState,
    )
    val musicBeatState = musicKinetic.beatLevel
    val musicBeatPhaseState = musicKinetic.beatPhase
    LaunchedEffect(showTrackMenu, showLyricsOffsetDialog, showSignalPath, showAudioControls) {
        onDialogVisibilityChange(showTrackMenu || showLyricsOffsetDialog || showSignalPath || showAudioControls)
    }
    LaunchedEffect(isScrubbingState) {
        onScrubbingChange(isScrubbingState)
    }
    var artworkDragX by remember(track.videoId, track.title) { mutableFloatStateOf(0f) }
    var seekOverlayDirection by remember(track.videoId, track.title) { mutableStateOf<SeekDirection?>(null) }
    var seekOverlaySeconds by remember(track.videoId, track.title) { mutableIntStateOf(0) }
    var lastTapTimestamp by remember(track.videoId, track.title) { mutableLongStateOf(0L) }
    var lastTapSide by remember(track.videoId, track.title) { mutableStateOf<SeekDirection?>(null) }
    var lastLikeTapTimestamp by remember(track.videoId, track.title) { mutableLongStateOf(0L) }
    var seekResetJob by remember(track.videoId, track.title) { mutableStateOf<Job?>(null) }
    var singleTapConfirmJob by remember(track.videoId, track.title) { mutableStateOf<Job?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val shownArtworkXState = animateFloatAsState(
        targetValue = artworkDragX,
        animationSpec = ExpressiveMotion.FloatFluidSpring,
        label = "fullPlayerArtworkX",
    )
    val showArtworkPeekDeck by remember {
        androidx.compose.runtime.derivedStateOf { abs(shownArtworkXState.value) > 2f }
    }
    val swipeThreshold = with(LocalDensity.current) { 54.dp.toPx() }

    val context = LocalContext.current
    val artworkViewModel: ArtworkViewModel = hiltViewModel()
    val artworkKey = remember(track.title, track.artist) { ArtworkNormalizer.cacheKey(track.title, track.artist) }
    val resolvedAmbientUrl by remember(artworkKey) {
        artworkViewModel.resolved.map { it[artworkKey] }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = artworkViewModel.resolved.value[artworkKey])

    val paletteUrl = remember(resolvedAmbientUrl, track.artworkUrl) {
        resolvedAmbientUrl?.takeIf { it.isNotBlank() }
            ?: ArtworkNormalizer.upscaleYoutubeArtwork(track.artworkUrl)?.takeIf { it.isNotBlank() }
    }
    val cachedPalette = remember(paletteUrl) {
        com.neonsong.app.ui.common.ArtworkPaletteCache.peek(paletteUrl)
    }
    val initialPrimary = cachedPalette?.primary
        ?: com.neonsong.app.ui.common.ArtworkPaletteCache.lastValidPalette?.primary
        ?: com.neonsong.app.ui.common.ArtworkPaletteCache.activeSongPalette.value?.primary
    val initialSecondary = cachedPalette?.secondary
        ?: com.neonsong.app.ui.common.ArtworkPaletteCache.lastValidPalette?.secondary
        ?: com.neonsong.app.ui.common.ArtworkPaletteCache.activeSongPalette.value?.secondary
    val initialTertiary = cachedPalette?.tertiary
        ?: com.neonsong.app.ui.common.ArtworkPaletteCache.lastValidPalette?.tertiary
        ?: com.neonsong.app.ui.common.ArtworkPaletteCache.activeSongPalette.value?.tertiary

    var ambientPrimary by remember { mutableStateOf(initialPrimary) }
    var ambientSecondary by remember { mutableStateOf(initialSecondary) }
    var ambientTertiary by remember { mutableStateOf(initialTertiary) }

    // Synchronous Frame-0 adoption of cached palette colors on song change
    if (cachedPalette != null && cachedPalette.primary != ambientPrimary) {
        ambientPrimary = cachedPalette.primary
        ambientSecondary = cachedPalette.secondary
        ambientTertiary = cachedPalette.tertiary
    }

    LaunchedEffect(paletteUrl) {
        val url = paletteUrl ?: return@LaunchedEffect
        val colors = cachedPalette ?: com.neonsong.app.ui.common.ArtworkPaletteCache.getOrExtract(context, url)
        if (colors != null) {
            ambientPrimary = colors.primary
            ambientSecondary = colors.secondary
            ambientTertiary = colors.tertiary
            com.neonsong.app.ui.common.ArtworkPaletteCache.setActiveSongPalette(colors)
        }
    }
    val ambientSpec = tween<Color>(durationMillis = 140, easing = FastOutSlowInEasing)
    val ambientColor by animateColorAsState(
        targetValue = ambientPrimary ?: MaterialTheme.colorScheme.primary,
        animationSpec = ambientSpec,
        label = "playerAmbientColor",
    )
    val ambientCompanion by animateColorAsState(
        targetValue = ambientSecondary ?: androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.tertiary, ambientColor, 0.48f),
        animationSpec = ambientSpec,
        label = "playerAmbientCompanion",
    )
    val ambientDeep by animateColorAsState(
        targetValue = ambientTertiary ?: androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.secondary, ambientColor, 0.25f),
        animationSpec = ambientSpec,
        label = "playerAmbientDeep",
    )

    fun Modifier.playerVerticalSwipe(enabled: Boolean): Modifier = if (!enabled) this else pointerInput(track.videoId, track.title, currentTab) {
        val velocityTracker = VelocityTracker()
        var accUpDrag = 0f
        detectVerticalDragGestures(
            onDragStart = {
                isDismissDragging = true
                accUpDrag = 0f
            },
            onDragCancel = {
                isDismissDragging = false
                onVerticalDragEnd(0f)
            },
            onDragEnd = {
                isDismissDragging = false
                val velocityY = velocityTracker.calculateVelocity().y
                if (currentTab == FullPlayerTab.NOW_PLAYING && (accUpDrag < -swipeThreshold || velocityY < -900f)) {
                    onVerticalDragEnd(0f)
                    onTabChange(FullPlayerTab.QUEUE)
                } else {
                    onVerticalDragEnd(velocityY)
                }
            },
        ) { change, amount ->
            velocityTracker.addPosition(change.uptimeMillis, change.position)
            accUpDrag += amount
            change.consume()
            onVerticalDrag(amount)
        }
    }

    val dockBackdrop = if (currentTab == FullPlayerTab.NOW_PLAYING && playerControlsVisible &&
        isSheetSettled && !isDismissDragging && !isVideoFullscreen && isLiquidGlassBackdropSupported()
    ) rememberLayerBackdrop() else null
    CompositionLocalProvider(
        LocalLiquidGlassBackdrop provides null,
        LocalLiquidGlassOverlayBackdrop provides null,
    ) {
        val topBarAlphaState = animateFloatAsState(
            targetValue = if (topBarVisible || currentTab != FullPlayerTab.NOW_PLAYING) 1f else 0f,
            animationSpec = tween(if (topBarVisible) 220 else 320, easing = FastOutSlowInEasing),
            label = "playerTopBarVisibilityAlpha",
        )
        val controlsAlphaState = animateFloatAsState(
            targetValue = if (playerControlsVisible || currentTab != FullPlayerTab.NOW_PLAYING) 1f else 0f,
            animationSpec = tween(if (playerControlsVisible) 220 else 340, easing = FastOutSlowInEasing),
            label = "playerControlsVisibilityAlpha",
        )
        val isDockActuallyVisible = (bottomDockVisible && playerControlsVisible) || currentTab != FullPlayerTab.NOW_PLAYING
        val dockAlphaState = animateFloatAsState(
            targetValue = if (isDockActuallyVisible) 1f else 0f,
            animationSpec = spring(
                dampingRatio = 0.88f,
                stiffness = 420f,
                visibilityThreshold = 0.002f,
            ),
            label = "playerBottomDockVisibilityAlpha",
        )
        val showFloatingDock by remember {
            androidx.compose.runtime.derivedStateOf { dockAlphaState.value > 0.01f }
        }
        var controlsHeightPx by remember { mutableIntStateOf(0) }
        var dockSlotHeightPx by remember { mutableIntStateOf(0) }
        val bottomClearancePx = with(LocalDensity.current) { if (isCompactStyle) 10.dp.toPx() else 16.dp.toPx() }
        val controlsDockDropPx = if (playerControlsVisible && currentTab == FullPlayerTab.NOW_PLAYING && dockSlotHeightPx > 0) {
            (1f - dockAlphaState.value.coerceIn(0f, 1f)) * dockSlotHeightPx.toFloat()
        } else {
            0f
        }
        val fullscreenLyricsDropPx by animateFloatAsState(
            targetValue = if (!playerControlsVisible && currentTab == FullPlayerTab.NOW_PLAYING && !isLandscapeScreen && controlsHeightPx > 0) {
                (controlsHeightPx - bottomClearancePx).coerceAtLeast(0f)
            } else {
                0f
            },
            animationSpec = ExpressiveMotion.appleFluidSpring(),
            label = "fullscreenLyricsDropY",
        )
        val latestTopBarVisible by rememberUpdatedState(topBarVisible)
        val latestBottomVisible by rememberUpdatedState(playerControlsVisible)
        val latestBottomDockVisible by rememberUpdatedState(bottomDockVisible)
        val latestShowControlsBg by rememberUpdatedState(onShowPlayerControls)
        val latestToggleBottomDockBg by rememberUpdatedState(onToggleBottomDock)
        val latestToggleControlsBg by rememberUpdatedState(onTogglePlayerControls)
        val latestInteractionBg by rememberUpdatedState(onPlayerInteraction)
        Surface(
            color = if (playerFaceStyle == PlayerFaceStyle.CARD_ONLY) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxSize()
                .playerVerticalSwipe(enabled = !isLandscapeScreen && !isVideoFullscreen),
        ) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .pointerInput(currentTab, topBarVisible, playerControlsVisible, bottomDockVisible) {
                        if (currentTab != FullPlayerTab.NOW_PLAYING) return@pointerInput
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (topBarVisible && playerControlsVisible) {
                                latestInteractionBg()
                            }
                        }
                    }
                    .pointerInput(currentTab) {
                        if (currentTab != FullPlayerTab.NOW_PLAYING) return@pointerInput
                        detectPlayerChromeTaps(
                            onSingleTap = {
                                if (!latestTopBarVisible || !latestBottomVisible || !latestBottomDockVisible) {
                                    latestShowControlsBg()
                                } else {
                                    latestInteractionBg()
                                }
                            },
                            onDoubleTap = {
                                latestToggleBottomDockBg()
                            },
                            onTripleTap = {
                                latestToggleControlsBg()
                            },
                        )
                    },
            ) {
                val bgWidth = constraints.maxWidth.toFloat()
                val bgHeight = constraints.maxHeight.toFloat()
                val bgMaxDimension = maxOf(bgWidth, bgHeight, 1f)
                val isLandscape = constraints.maxWidth > constraints.maxHeight
                val heroBottomPxState = remember { mutableFloatStateOf(0f) }

                Box(
                    Modifier.matchParentSize().liquidGlassSource(dockBackdrop),
                ) {
                    when (playerFaceStyle) {
                        PlayerFaceStyle.CARD_ONLY -> {
                            // Studio Clean: Pure solid dark minimal surface with ZERO background art or blur
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                            )
                        }
                        PlayerFaceStyle.FULLSCREEN_HERO -> {
                            // Immersive Fullscreen Art: High-res edge-to-edge album artwork fills the whole screen
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                            )
                            val heroAlphaState = animateFloatAsState(
                                targetValue = if (currentTab == FullPlayerTab.NOW_PLAYING) 1f else 0f,
                                animationSpec = tween(280, easing = FastOutSlowInEasing),
                                label = "fullscreenHeroAlpha",
                            )
                            val showFullscreenHero by remember {
                                androidx.compose.runtime.derivedStateOf { heroAlphaState.value > 0.001f }
                            }
                            if (showFullscreenHero && !isLandscape && !isVideoMode) {
                                val artUrl = paletteUrl ?: track.artworkUrl
                                if (artUrl.isNullOrBlank() && activeCanvas == null) {
                                    com.neonsong.app.features.player.components.PlayerArtwork(
                                        track = track, modifier = Modifier.fillMaxSize(), corner = 0.dp,
                                    )
                                } else if (!artUrl.isNullOrBlank()) {
                                    val fullscreenArtModel = remember(artUrl, context) {
                                        coil.request.ImageRequest.Builder(context)
                                            .data(artUrl)
                                            .crossfade(350)
                                            .allowHardware(true)
                                            .build()
                                    }
                                    coil.compose.AsyncImage(
                                        model = fullscreenArtModel,
                                        contentDescription = null,
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                val canvasCoverFade = if (showFullBleedCanvas && canvasRendered) 0f else 1f
                                                alpha = canvasCoverFade * heroAlphaState.value * ((sheetProgress() - 0.80f) / 0.20f).coerceIn(0f, 1f)
                                            },
                                    )
                                }
                                if (!showSpotifyFullscreenCanvas && activeCanvas != null && currentTab == FullPlayerTab.NOW_PLAYING) {
                                    CanvasArtworkPlayer(
                                        canvas = activeCanvas,
                                        isPlaying = state.isPlaying,
                                        contentMode = CanvasContentMode.CROP,
                                        alignPortraitTop = true,
                                        bottomFade = 0f,
                                        presentationAlpha = { heroAlphaState.value * ((sheetProgress() - 0.80f) / 0.20f).coerceIn(0f, 1f) },
                                        onAspectRatioChanged = { canvasAspect = it },
                                        onRenderedChanged = { canvasRendered = it },
                                        pausedForTransition = isVideoMode || isDismissDragging || currentTab != FullPlayerTab.NOW_PLAYING || !isSheetSettled,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                // Gradient protection scrim for top icons & controls (skip if Spotify overlay renders its own scrim)
                                if (!showSpotifyFullscreenCanvas) {
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                                                scaleY = 1f + musicBeatState.value * 0.16f
                                            }
                                            .background(
                                                Brush.verticalGradient(
                                                    0.00f to Color.Black.copy(alpha = 0.66f),
                                                    0.10f to Color.Black.copy(alpha = 0.54f),
                                                    0.22f to Color.Transparent,
                                                    0.50f to Color.Black.copy(alpha = if (fullDark) 0.24f else 0.25f),
                                                    0.72f to Color.Black.copy(alpha = if (fullDark) 0.66f else 0.65f),
                                                    1.00f to if (fullDark) Color.Black.copy(alpha = 0.94f) else Color.Black.copy(alpha = 0.88f),
                                                ),
                                            ),
                                    )
                                }
                            }
                        }
                        PlayerFaceStyle.DEFAULT, PlayerFaceStyle.BACKGROUND_ONLY, PlayerFaceStyle.COMPACT -> {
                            FluidArtworkBackground(
                                track = track,
                                modifier = Modifier.fillMaxSize(),
                                extraBlur = currentTab == FullPlayerTab.LYRICS,
                                rotatingBackgroundEnabled = rotatingBackgroundEnabled,
                                isPlaying = state.isPlaying &&
                                    !isVideoMode &&
                                    isSheetSettled &&
                                    !isDismissDragging &&
                                    currentTab != FullPlayerTab.LYRICS &&
                                    !(showSpotifyFullscreenCanvas && canvasRendered && currentTab == FullPlayerTab.NOW_PLAYING) &&
                                    !(showAppleFullBleedCanvas && canvasRendered && currentTab == FullPlayerTab.NOW_PLAYING),
                                beatLevel = musicBeatState,
                                beatPhase = musicBeatPhaseState,
                                fallback = {
                                    val staticBlurTransform = remember(currentTab) {
                                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                                            listOf(
                                                BlurTransformation(
                                                    radius = if (currentTab == FullPlayerTab.LYRICS) 25 else 18,
                                                    maxDimension = 100,
                                                ),
                                            )
                                        } else {
                                            emptyList()
                                        }
                                    }
                                    PlayerArtwork(
                                        track = track,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                scaleX = 1.35f
                                                scaleY = scaleX
                                                alpha = 0.9f
                                            }
                                            .then(
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                                    if (currentTab == FullPlayerTab.LYRICS) {
                                                        Modifier.blur(36.dp)
                                                    } else {
                                                        Modifier.blur(20.dp)
                                                    }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                        corner = 0.dp,
                                        decodeSizePx = 500,
                                        transformations = staticBlurTransform,
                                    )
                                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)))
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.radialGradient(
                                                    0f to ambientColor.copy(alpha = 0.62f),
                                                    0.45f to ambientColor.copy(alpha = 0.24f),
                                                    1f to Color.Transparent,
                                                    center = Offset(bgWidth * 0.25f, bgHeight * 0.20f),
                                                    radius = bgMaxDimension * 0.85f,
                                                ),
                                            ),
                                    )
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.radialGradient(
                                                    0f to ambientCompanion.copy(alpha = 0.55f),
                                                    0.50f to ambientCompanion.copy(alpha = 0.22f),
                                                    1f to Color.Transparent,
                                                    center = Offset(bgWidth * 0.88f, bgHeight * 0.65f),
                                                    radius = bgMaxDimension * 0.80f,
                                                ),
                                            ),
                                    )
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.radialGradient(
                                                    0f to ambientDeep.copy(alpha = 0.45f),
                                                    0.55f to ambientDeep.copy(alpha = 0.16f),
                                                    1f to Color.Transparent,
                                                    center = Offset(bgWidth * 0.15f, bgHeight * 0.82f),
                                                    radius = bgMaxDimension * 0.72f,
                                                ),
                                            ),
                                    )
                                },
                            )
                            val fullDarkState = rememberUpdatedState(fullDark)
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .drawWithCache {
                                        val isFullDarkNow = fullDarkState.value
                                        val verticalDepth = Brush.verticalGradient(
                                            0.00f to Color.Black.copy(alpha = if (isFullDarkNow) 0.22f else 0.18f),
                                            0.34f to Color.Black.copy(alpha = if (isFullDarkNow) 0.08f else 0.06f),
                                            0.64f to Color.Black.copy(alpha = if (isFullDarkNow) 0.46f else 0.32f),
                                            1.00f to Color.Black.copy(alpha = if (isFullDarkNow) 0.90f else 0.64f),
                                        )
                                        val edgeVignette = Brush.radialGradient(
                                            0.0f to Color.Transparent,
                                            0.68f to Color.Transparent,
                                            1.0f to Color.Black.copy(alpha = if (isFullDarkNow) 0.30f else 0.26f),
                                            center = Offset(size.width * 0.50f, size.height * 0.40f),
                                            radius = maxOf(size.width, size.height) * 0.82f,
                                        )
                                        onDrawBehind {
                                            drawRect(verticalDepth)
                                            drawRect(edgeVignette)
                                        }
                                    },
                            )
                            if (showBackgroundCoverHero || showFullBleedCanvas) {
                                val heroHeightModifier = Modifier.layout { measurable, heroConstraints ->
                                    val targetHeightPx = (heroBottomPxState.floatValue.takeIf { it > 0f }
                                        ?: (bgHeight * 0.54f))
                                        .roundToInt()
                                        .coerceIn(0, heroConstraints.maxHeight)
                                    val placeable = measurable.measure(
                                        heroConstraints.copy(minHeight = targetHeightPx, maxHeight = targetHeightPx),
                                    )
                                    layout(placeable.width, placeable.height) {
                                        placeable.place(0, 0)
                                    }
                                }
                                val heroAlphaState = animateFloatAsState(
                                    targetValue = if (currentTab == FullPlayerTab.NOW_PLAYING) 1f else 0f,
                                    animationSpec = tween(280, easing = FastOutSlowInEasing),
                                    label = "heroAlpha",
                                )
                                val showHero by remember {
                                    androidx.compose.runtime.derivedStateOf { heroAlphaState.value > 0.001f }
                                }
                                val backdropAlphaFactor = if (playerFaceStyle == PlayerFaceStyle.DEFAULT) 0.54f else 1f
                                if (showHero && showBackgroundCoverHero) {
                                    StaticArtworkHero(
                                        name = track.title,
                                        artist = track.artist,
                                        embeddedUrl = track.artworkUrl,
                                        resolvedUrl = resolvedAmbientUrl,
                                        bottomFade = if (playerFaceStyle == PlayerFaceStyle.DEFAULT) 0.56f else 0.42f,
                                        alpha = 1f,
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .fillMaxWidth()
                                            .then(heroHeightModifier)
                                            .graphicsLayer {
                                                alpha = backdropAlphaFactor * heroAlphaState.value * ((sheetProgress() - 0.80f) / 0.20f).coerceIn(0f, 1f)
                                            },
                                    )
                                }
                                if (showAppleFullBleedCanvas && activeCanvas != null && currentTab == FullPlayerTab.NOW_PLAYING) {
                                    CanvasArtworkPlayer(
                                        canvas = activeCanvas,
                                        isPlaying = state.isPlaying,
                                        contentMode = CanvasContentMode.CROP,
                                        alignPortraitTop = true,
                                        bottomFade = 0.38f,
                                        presentationAlpha = { heroAlphaState.value * ((sheetProgress() - 0.80f) / 0.20f).coerceIn(0f, 1f) },
                                        onAspectRatioChanged = { canvasAspect = it },
                                        onRenderedChanged = { canvasRendered = it },
                                        pausedForTransition = isVideoMode || isDismissDragging || currentTab != FullPlayerTab.NOW_PLAYING || !isSheetSettled,
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .fillMaxWidth()
                                            .then(heroHeightModifier),
                                    )
                                }
                            }
                        }
                    }
                    if (showSpotifyFullscreenCanvas && activeCanvas != null && currentTab == FullPlayerTab.NOW_PLAYING) {
                        val spotifyCanvasAlphaState = animateFloatAsState(
                            targetValue = if (currentTab == FullPlayerTab.NOW_PLAYING) 1f else 0f,
                            animationSpec = tween(280, easing = FastOutSlowInEasing),
                            label = "spotifyCanvasAlpha",
                        )
                        Box(Modifier.fillMaxSize()) {
                            CanvasArtworkPlayer(
                                canvas = activeCanvas,
                                isPlaying = state.isPlaying,
                                contentMode = CanvasContentMode.CROP,
                                alignPortraitTop = false,
                                bottomFade = 0f,
                                presentationAlpha = {
                                    spotifyCanvasAlphaState.value *
                                        ((sheetProgress() - 0.72f) / 0.28f).coerceIn(0f, 1f)
                                },
                                onAspectRatioChanged = { canvasAspect = it },
                                onRenderedChanged = { canvasRendered = it },
                                pausedForTransition = isVideoMode || isDismissDragging || currentTab != FullPlayerTab.NOW_PLAYING || !isSheetSettled,
                                modifier = Modifier.fillMaxSize(),
                            )
                            // Spotify Canvas readability gradient scrims (keeps top icons & bottom controls legible)
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            0.00f to Color.Black.copy(alpha = 0.52f),
                                            0.18f to Color.Black.copy(alpha = 0.16f),
                                            0.46f to Color.Transparent,
                                            0.64f to Color.Black.copy(alpha = 0.36f),
                                            0.80f to Color.Black.copy(alpha = 0.74f),
                                            1.00f to Color.Black.copy(alpha = 0.92f),
                                        ),
                                    ),
                            )
                        }
                    }
                    val lyricsVeilState = animateFloatAsState(
                        targetValue = if (currentTab == FullPlayerTab.LYRICS) 1f else 0f,
                        animationSpec = tween(260),
                        label = "lyricsVeil",
                    )
                    val showLyricsVeil by remember { androidx.compose.runtime.derivedStateOf { lyricsVeilState.value > 0.01f } }
                    val lyricsVeilBrush = remember {
                        Brush.verticalGradient(
                            0.00f to Color.Black.copy(alpha = 0.62f),
                            0.35f to Color.Black.copy(alpha = 0.52f),
                            0.70f to Color.Black.copy(alpha = 0.58f),
                            1.00f to Color.Black.copy(alpha = 0.72f),
                        )
                    }
                    if (showLyricsVeil) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = lyricsVeilState.value }
                                .background(lyricsVeilBrush),
                        )
                    }
                }

                SharedTransitionLayout {
                    val tabSharedScope = this
                    val tabArtSharedKey = "tab_hero_artwork_${track.videoId ?: track.title}"
                    val baseSafeInsets = if (lyricsFullscreen || isVideoFullscreen) {
                        WindowInsets.safeDrawing
                    } else {
                        WindowInsets.systemBarsIgnoringVisibility
                            .union(WindowInsets.displayCutout)
                            .union(WindowInsets.ime)
                    }
                    Column(
                        Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(
                                if (isVideoMode && !isLandscapeScreen) {
                                    baseSafeInsets.only(WindowInsetsSides.Vertical)
                                } else {
                                    baseSafeInsets
                                },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (!lyricsFullscreen) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            alpha = topBarAlphaState.value
                                            translationY = (1f - topBarAlphaState.value) * -12.dp.toPx()
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    SheetGrabberPill(isDragging = isDismissDragging)

                                    if (currentTab != FullPlayerTab.LYRICS) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .adaptiveContentWidth(maxWidth = if (isLandscape) 1100.dp else 640.dp)
                                                .height(if (isLandscape) 44.dp else 52.dp)
                                                .padding(horizontal = 20.dp)
                                                .playerVerticalSwipe(enabled = !isLandscapeScreen && !isVideoFullscreen),
                                        ) {
                                            LiquidGlassIconButton(
                                                onClick = {
                                                    if (currentTab != FullPlayerTab.NOW_PLAYING) {
                                                        onTabChange(FullPlayerTab.NOW_PLAYING)
                                                    } else {
                                                        onCollapse()
                                                    }
                                                },
                                                modifier = Modifier
                                                    .align(Alignment.CenterStart)
                                                    .size(44.dp),
                                                shape = CircleShape,
                                                contentDescription = if (currentTab != FullPlayerTab.NOW_PLAYING) "Back to player" else "Minimize player",
                                            ) {
                                                Icon(
                                                    if (currentTab != FullPlayerTab.NOW_PLAYING) Icons.AutoMirrored.Filled.ArrowBack else Icons.Filled.ExpandMore,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(26.dp),
                                                    tint = Color.White.copy(alpha = 0.94f),
                                                )
                                            }
                                            if (currentTab == FullPlayerTab.NOW_PLAYING) {
                                                Box(Modifier.align(Alignment.CenterStart).padding(start = 52.dp)) {
                                                    AutoMixTransitionButton(
                                                        player = player,
                                                        autoMixState = state.autoMixState,
                                                        isAutoMixEnabled = state.isAutoMixEnabled,
                                                        hasMixPlan = state.autoMixPreview != null,
                                                        accentColor = ambientColor,
                                                        companionColor = ambientCompanion,
                                                    ) {
                                                        initialStudioTab = StudioTab.DJ
                                                        showAudioControls = true
                                                    }
                                                }
                                            }
                                            Column(
                                                Modifier.align(Alignment.Center).padding(horizontal = 99.dp).height(48.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center,
                                            ) {
                                                Text(
                                                    when (currentTab) {
                                                        FullPlayerTab.NOW_PLAYING -> if (isVideoMode) "MUSIC VIDEO" else "NOW PLAYING"
                                                        FullPlayerTab.LYRICS -> "LYRICS"
                                                        FullPlayerTab.QUEUE -> "PLAYING QUEUE"
                                                    },
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = Color.White.copy(alpha = 0.95f),
                                                    fontWeight = FontWeight.Bold,
                                                    letterSpacing = 0.9.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    state.sourceLabel.takeIf { it.isNotBlank() } ?: "Neon Song",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = Color.White.copy(alpha = 0.8f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            Row(
                                                modifier = Modifier.align(Alignment.CenterEnd),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                val isCustomAudio = state.speed != 1f || state.pitch != 1f || state.autoMixState != AutoMixState.IDLE || state.isAutoMixEnabled
                                                LiquidGlassIconButton(
                                                    onClick = {
                                                        hapticManager.click()
                                                        initialStudioTab = StudioTab.Spatial
                                                        showAudioControls = true
                                                    },
                                                    modifier = Modifier.size(44.dp),
                                                    shape = CircleShape,
                                                    accentTint = if (isCustomAudio) Color(0xFF8B5CF6) else Color.Unspecified,
                                                    contentDescription = "Auto DJ & Audio Studio",
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            Icons.Filled.AutoAwesome,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(20.dp),
                                                            tint = if (isCustomAudio) Color(0xFFDDD6FE) else Color.White.copy(alpha = 0.94f),
                                                        )
                                                        if (isCustomAudio) {
                                                            Box(
                                                                Modifier
                                                                    .align(Alignment.TopEnd)
                                                                    .offset(x = 2.dp, y = (-2).dp)
                                                                    .size(5.dp)
                                                                    .background(Color(0xFF8B5CF6), CircleShape),
                                                            )
                                                        }
                                                    }
                                                }
                                                LiquidGlassIconButton(
                                                    onClick = { showTrackMenu = true },
                                                    modifier = Modifier.size(44.dp),
                                                    shape = CircleShape,
                                                    contentDescription = "Song options",
                                                ) {
                                                    Icon(
                                                        Icons.Filled.MoreVert,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(22.dp),
                                                        tint = Color.White.copy(alpha = 0.94f),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (!topBarVisible && currentTab == FullPlayerTab.NOW_PLAYING) {
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .pointerInput(currentTab) {
                                                detectPlayerChromeTaps(
                                                    onSingleTap = { latestShowControlsBg() },
                                                    onDoubleTap = { latestToggleBottomDockBg() },
                                                    onTripleTap = { latestToggleControlsBg() },
                                                )
                                            },
                                    )
                                }
                            }
                        }

                        if (!lyricsFullscreen && currentTab != FullPlayerTab.LYRICS) Spacer(Modifier.height(6.dp))

                        val tabFadeEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
                        AnimatedContent(
                            targetState = currentTab,
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (isVideoMode && !isLandscape) {
                                        Modifier.fillMaxWidth()
                                    } else {
                                        Modifier.adaptiveContentWidth(maxWidth = if (isLandscape) 1100.dp else 680.dp)
                                    },
                                ),
                            transitionSpec = {
                                if (targetState == FullPlayerTab.LYRICS || initialState == FullPlayerTab.LYRICS) {
                                    val direction = if (targetState == FullPlayerTab.LYRICS) 1 else -1
                                    (fadeIn(tween(210, easing = tabFadeEasing)) +
                                        slideInVertically(tween(210, easing = tabFadeEasing)) { direction * it / 36 }) togetherWith
                                        (fadeOut(tween(140)) +
                                            slideOutVertically(tween(160, easing = tabFadeEasing)) { -direction * it / 48 })
                                } else {
                                    val dur = 260
                                    if (targetState != FullPlayerTab.NOW_PLAYING) {
                                        (slideInVertically(tween(dur, easing = FastOutSlowInEasing)) { it / 12 } +
                                            fadeIn(tween(dur))) togetherWith
                                            (slideOutVertically(tween(dur, easing = FastOutSlowInEasing)) { -it / 12 } +
                                                fadeOut(tween(dur)))
                                    } else {
                                        (slideInVertically(tween(dur, easing = FastOutSlowInEasing)) { -it / 12 } +
                                            fadeIn(tween(dur))) togetherWith
                                            (slideOutVertically(tween(dur, easing = FastOutSlowInEasing)) { it / 12 } +
                                                fadeOut(tween(dur)))
                                    }
                                }
                            },
                            label = "playerTabContent",
                        ) { tab ->
                            when (tab) {
                                FullPlayerTab.LYRICS -> {
                                    PredictiveBackScreen(
                                        enabled = currentTab == FullPlayerTab.LYRICS,
                                        backgroundColor = Color.Transparent,
                                        onBack = {
                                            if (lyricsFullscreen) {
                                                lyricsFullscreen = false
                                            } else {
                                                onTabChange(FullPlayerTab.NOW_PLAYING)
                                            }
                                        },
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .adaptiveContentWidth(maxWidth = 720.dp),
                                        ) {
                                            AnimatedVisibility(
                                                visible = !lyricsFullscreen,
                                                enter = fadeIn(tween(200)) + expandVertically(tween(220)),
                                                exit = fadeOut(tween(160)) + shrinkVertically(tween(200)),
                                            ) {
                                                Row(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = if (isLandscape) 0.dp else 4.dp)
                                                        .height(if (isLandscape) 48.dp else 60.dp)
                                                        .background(Color.Black.copy(alpha = 0.25f), SquircleShape(24.dp))
                                                        .padding(horizontal = 4.dp)
                                                        .playerVerticalSwipe(enabled = !isLandscapeScreen && !isVideoFullscreen),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    LiquidGlassIconButton(
                                                        onClick = { onTabChange(FullPlayerTab.NOW_PLAYING) },
                                                        modifier = Modifier.size(48.dp),
                                                        shape = CircleShape,
                                                        contentDescription = "Back to player",
                                                    ) {
                                                        Icon(
                                                            Icons.AutoMirrored.Filled.ArrowBack,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(22.dp),
                                                            tint = Color.White.copy(alpha = 0.94f),
                                                        )
                                                    }
                                                    Spacer(Modifier.width(6.dp))
                                                    Row(
                                                        modifier = Modifier.weight(1f),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    ) {
                                                        val headerSharedArtModifier = with(tabSharedScope) {
                                                            Modifier.sharedBounds(
                                                                sharedContentState = rememberSharedContentState(key = tabArtSharedKey),
                                                                animatedVisibilityScope = this@AnimatedContent,
                                                                boundsTransform = { _, _ ->
                                                                    spring(
                                                                        dampingRatio = 0.86f,
                                                                        stiffness = 280f,
                                                                    )
                                                                },
                                                                clipInOverlayDuringTransition = OverlayClip(SquircleShape(14.dp)),
                                                            )
                                                        }
                                                        PlayerArtwork(
                                                            track = track,
                                                            modifier = Modifier
                                                                .size(42.dp)
                                                                .then(headerSharedArtModifier)
                                                                .border(
                                                                    width = 0.6.dp,
                                                                    color = Color.White.copy(alpha = 0.22f),
                                                                    shape = SquircleShape(9.dp),
                                                                ),
                                                            corner = 9.dp,
                                                            decodeSizePx = 128,
                                                        )
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = track.title,
                                                                style = MaterialTheme.typography.titleSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                color = Color.White.copy(alpha = 0.96f),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            Text(
                                                                text = track.artist,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = Color.White.copy(alpha = 0.66f),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                        }
                                                    }
                                                    Spacer(Modifier.width(8.dp))
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                                    ) {
                                                        if (onSetLyricsOffsetMs != null) {
                                                            LiquidGlassIconButton(
                                                                onClick = { showLyricsOffsetDialog = true },
                                                                modifier = Modifier.size(48.dp),
                                                                shape = CircleShape,
                                                                accentTint = if (lyricsOffsetMs != 0L) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                                                contentDescription = "Lyrics sync offset",
                                                            ) {
                                                                Icon(
                                                                    Icons.Filled.Timer,
                                                                    contentDescription = null,
                                                                    modifier = Modifier.size(20.dp),
                                                                    tint = if (lyricsOffsetMs != 0L) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.90f),
                                                                )
                                                            }
                                                        }
                                                        LiquidGlassIconButton(
                                                            onClick = { showTrackMenu = true },
                                                            modifier = Modifier.size(48.dp),
                                                            shape = CircleShape,
                                                            contentDescription = "Song options",
                                                        ) {
                                                            Icon(
                                                                Icons.Filled.MoreVert,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(20.dp),
                                                                tint = Color.White.copy(alpha = 0.90f),
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            if (lyricsUiVersion != LyricsUiVersion.CLASSIC) {
                                                ModernLyricsPanel(
                                                    state = state,
                                                    player = player,
                                                    lyricsState = lyricsState,
                                                    progressState = progressState,
                                                    wavySeekbarEnabled = wavySeekbarEnabled,
                                                    lyricsOffsetMs = lyricsOffsetMs,
                                                    lyricsStyle = lyricsUiVersion,
                                                    lyricsTextStyle = lyricsTextStyle,
                                                    reactiveBounceEnabled = studioSettings.reactiveLyricsBounceEnabled,
                                                    lyricsFontScale = lyricsFontScale,
                                                    onLyricsFontScaleChange = onSetLyricsFontScale ?: {},
                                                    translationState = lyricsTranslationState,
                                                    onToggleTranslation = onToggleLyricsTranslation,
                                                    onTogglePronunciation = onToggleLyricsPronunciation,
                                                    onSelectTranslationLang = onSelectLyricsTranslationLang,
                                                    onDisableLyricsAssist = onDisableLyricsAssist,
                                                    onRetryTranslation = onRetryLyricsTranslation,
                                                    onRetry = onRetryLyrics,
                                                    onToggleFullscreen = { lyricsFullscreen = !lyricsFullscreen },
                                                    isFullscreen = lyricsFullscreen,
                                                    onOpenLyricsOffset = { showLyricsOffsetDialog = true },
                                                    primaryColor = ambientColor,
                                                    secondaryColor = ambientCompanion,
                                                    tertiaryColor = ambientDeep,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .fillMaxWidth(),
                                                )
                                            } else {
                                                LyricsPanel(
                                                    state = state,
                                                    progressState = progressState,
                                                    player = player,
                                                    lyricsState = lyricsState,
                                                    lyricsAnimation = lyricsAnimation,
                                                    wavySeekbarEnabled = wavySeekbarEnabled,
                                                    lyricsOffsetMs = lyricsOffsetMs,
                                                    lyricsTextStyle = lyricsTextStyle,
                                                    reactiveBounceEnabled = studioSettings.reactiveLyricsBounceEnabled,
                                                    lyricsFontScale = lyricsFontScale,
                                                    onLyricsFontScaleChange = onSetLyricsFontScale ?: {},
                                                    translationState = lyricsTranslationState,
                                                    onToggleTranslation = onToggleLyricsTranslation,
                                                    onTogglePronunciation = onToggleLyricsPronunciation,
                                                    onSelectTranslationLang = onSelectLyricsTranslationLang,
                                                    onDisableLyricsAssist = onDisableLyricsAssist,
                                                    onRetryTranslation = onRetryLyricsTranslation,
                                                    onRetry = onRetryLyrics,
                                                    onToggleFullscreen = { lyricsFullscreen = !lyricsFullscreen },
                                                    isFullscreen = lyricsFullscreen,
                                                    onOpenLyricsOffset = { showLyricsOffsetDialog = true },
                                                    primaryColor = ambientColor,
                                                    secondaryColor = ambientCompanion,
                                                    tertiaryColor = ambientDeep,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .fillMaxWidth(),
                                                )
                                            }
                                        }
                                    }
                                }

                            FullPlayerTab.QUEUE -> {
                                PredictiveBackScreen(
                                    enabled = currentTab == FullPlayerTab.QUEUE,
                                    backgroundColor = Color.Transparent,
                                    onBack = { onTabChange(FullPlayerTab.NOW_PLAYING) },
                                ) {
                                    QueuePanel(
                                        state = state,
                                        player = player,
                                        ambientColor = ambientColor,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .adaptiveContentWidth(maxWidth = 720.dp)
                                            .padding(horizontal = 14.dp),
                                    )
                                }
                            }

                            FullPlayerTab.NOW_PLAYING -> {
                                val isCardHidden = (!isLandscapeScreen && (playerFaceStyle == PlayerFaceStyle.BACKGROUND_ONLY ||
                                    playerFaceStyle == PlayerFaceStyle.FULLSCREEN_HERO)) ||
                                    showSpotifyFullscreenCanvas
                                val rawSpatialTilt by rememberSpatialTilt(
                                    enabled = currentTab == FullPlayerTab.NOW_PLAYING &&
                                        !isCardHidden &&
                                        state.isPlaying &&
                                        !isDismissDragging &&
                                        !isScrubbingState &&
                                        isSheetSettled &&
                                        !hideArtworkForMorph &&
                                        !isVideoMode,
                                )
                                val spatialTiltX = animateFloatAsState(
                                    targetValue = rawSpatialTilt.x * 5.5f,
                                    animationSpec = spring(
                                        stiffness = Spring.StiffnessMediumLow,
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        visibilityThreshold = 0.08f,
                                    ),
                                    label = "spatialTiltX",
                                )
                                val spatialTiltY = animateFloatAsState(
                                    targetValue = rawSpatialTilt.y * 4.5f,
                                    animationSpec = spring(
                                        stiffness = Spring.StiffnessMediumLow,
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        visibilityThreshold = 0.08f,
                                    ),
                                    label = "spatialTiltY",
                                )
                                val latestPlayerControlsVisible by rememberUpdatedState(playerControlsVisible)
                                val latestTopControlsVisible by rememberUpdatedState(topBarVisible)
                                val latestOnShowPlayerControls by rememberUpdatedState(onShowPlayerControls)
                                val latestOnTogglePlayerControls by rememberUpdatedState(onTogglePlayerControls)
                                val latestOnPlayerInteraction by rememberUpdatedState(onPlayerInteraction)

                                val artworkContent = @Composable { artworkMod: Modifier ->
                                    val sleeveAlphaState = animateFloatAsState(
                                        targetValue = if (isCardHidden) 0f else 1f,
                                        animationSpec = tween(350, easing = FastOutSlowInEasing),
                                        label = "sleeveAlpha",
                                    )

                                    var lastBounds by remember(track.videoId, track.title) { mutableStateOf<Rect?>(null) }
                                    BoxWithConstraints(
                                        modifier = artworkMod
                                            .onGloballyPositioned { coordinates ->
                                                val rootPos = coordinates.positionInRoot()
                                                val bottom = rootPos.y + coordinates.size.height
                                                if (bottom > 0f && kotlin.math.abs(bottom - heroBottomPxState.floatValue) > 2f) {
                                                    heroBottomPxState.floatValue = bottom
                                                }
                                            }
                                            .then(if (isCardHidden) Modifier.pointerInput(Unit) {} else Modifier)
                                            .pointerInput(track.videoId, track.title, isVideoMode) {
                                                val velocityTracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                                                awaitEachGesture {
                                                    val down = awaitFirstDown(requireUnconsumed = false)
                                                    var dragDirection = 0 // 0 = NONE/TAP, 1 = HORIZONTAL (track skip), 2 = VERTICAL (drag to mini player)
                                                    val touchSlop = viewConfiguration.touchSlop
                                                    val initialX = down.position.x
                                                    val initialY = down.position.y
                                                    var lastY = initialY
                                                    velocityTracker.resetTracking()
                                                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                                                    while (true) {
                                                        val event = awaitPointerEvent()
                                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break

                                                        if (!change.pressed) {
                                                            when (dragDirection) {
                                                                1 -> {
                                                                    when {
                                                                        artworkDragX < -swipeThreshold -> player.next()
                                                                        artworkDragX > swipeThreshold -> player.previous()
                                                                    }
                                                                    artworkDragX = 0f
                                                                    onHorizontalDrag(0f)
                                                                }
                                                                2 -> {
                                                                    isDismissDragging = false
                                                                    val velY = velocityTracker.calculateVelocity().y
                                                                    val accUpDrag = initialY - change.position.y
                                                                    if (currentTab == FullPlayerTab.NOW_PLAYING && (accUpDrag > swipeThreshold * 1.5f || velY < -900f)) {
                                                                        onVerticalDragEnd(0f)
                                                                        onTabChange(FullPlayerTab.QUEUE)
                                                                    } else {
                                                                        onVerticalDragEnd(velY)
                                                                    }
                                                                }
                                                                // Leave dragDirection == 0 unconsumed so the outer FullPlayer
                                                                // detectTapGestures handles single-tap & double-tap cleanly once.
                                                                else -> Unit
                                                            }
                                                            break
                                                        }

                                                        if (change.isConsumed) {
                                                            singleTapConfirmJob?.cancel()
                                                            if (dragDirection == 2) {
                                                                isDismissDragging = false
                                                                onVerticalDragEnd(0f)
                                                            }
                                                            artworkDragX = 0f
                                                            onHorizontalDrag(0f)
                                                            lastLikeTapTimestamp = 0L
                                                            lastTapTimestamp = 0L
                                                            lastTapSide = null
                                                            break
                                                        }

                                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                                        val dx = change.position.x - initialX
                                                        val dy = change.position.y - initialY

                                                        if (dragDirection == 0) {
                                                            if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                                                                dragDirection = 1
                                                                lastLikeTapTimestamp = 0L
                                                                lastTapTimestamp = 0L
                                                                lastTapSide = null
                                                                change.consume()
                                                            } else if (abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                                                                dragDirection = 2
                                                                isDismissDragging = true
                                                                lastLikeTapTimestamp = 0L
                                                                lastTapTimestamp = 0L
                                                                lastTapSide = null
                                                                val stepDy = change.position.y - lastY
                                                                lastY = change.position.y
                                                                onVerticalDrag(stepDy)
                                                                change.consume()
                                                            }
                                                        } else if (dragDirection == 1) {
                                                            change.consume()
                                                            artworkDragX = dx
                                                            onHorizontalDrag(dx)
                                                        } else if (dragDirection == 2) {
                                                            change.consume()
                                                            val stepDy = change.position.y - lastY
                                                            lastY = change.position.y
                                                            onVerticalDrag(stepDy)
                                                        }
                                                    }
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isVideoMode && hasVideo) {
                                            val videoWidth = if (isLandscape) {
                                                minOf(maxWidth, ((maxHeight - 12.dp) * 16f / 9f)).coerceAtLeast(240.dp)
                                            } else {
                                                maxWidth
                                            }
                                            val videoHeight = minOf(videoWidth * (9f / 16f), maxHeight).coerceAtLeast(160.dp)

                                            Box(
                                                modifier = Modifier
                                                    .then(
                                                        if (isLandscape) {
                                                            Modifier.width(videoWidth).height(videoHeight)
                                                        } else {
                                                            Modifier.fillMaxWidth().height(videoHeight)
                                                        },
                                                    )
                                                    .align(Alignment.Center)
                                                    .onGloballyPositioned { coords ->
                                                        val pos = coords.positionInRoot()
                                                        val sz = coords.size
                                                        if (sz.width > 0 && sz.height > 0 && !isVideoFullscreen) {
                                                            onArtworkBoundsChanged(
                                                                Rect(
                                                                    left = pos.x,
                                                                    top = pos.y,
                                                                    right = pos.x + sz.width,
                                                                    bottom = pos.y + sz.height,
                                                                ),
                                                                true,
                                                            )
                                                        }
                                                    },
                                            )
                                        } else {
                                            val maxArtCap = when {
                                                isCompactStyle && isLandscape -> 190.dp
                                                isCompactStyle -> 216.dp
                                                isLandscape -> 275.dp
                                                inlinePlayerLyricsEnabled && !isVideoMode -> 308.dp
                                                else -> 370.dp
                                            }
                                            val artworkSize = (minOf(maxWidth, maxHeight) - if (isLandscape) 28.dp else if (isCompactStyle) 12.dp else 8.dp)
                                                .coerceAtLeast(0.dp)
                                                .coerceAtMost(maxArtCap)

                                            val showSleeve by remember {
                                                androidx.compose.runtime.derivedStateOf { sleeveAlphaState.value > 0.001f }
                                            }
                                            if (showSleeve) {
                                                val ambientHaloBrush = remember(ambientColor, ambientCompanion, ambientDeep) {
                                                    Brush.radialGradient(
                                                        0.0f to ambientColor.copy(alpha = 0.62f),
                                                        0.48f to ambientCompanion.copy(alpha = 0.28f),
                                                        0.82f to ambientDeep.copy(alpha = 0.14f),
                                                        1.0f to Color.Transparent,
                                                    )
                                                }
                                                val shadowOcclusionBrush = remember {
                                                    Brush.radialGradient(
                                                        listOf(
                                                            Color.Black.copy(alpha = 0.80f),
                                                            Color.Black.copy(alpha = 0.40f),
                                                            Color.Transparent,
                                                        ),
                                                    )
                                                }
                                                val hasInCardMotion = showSleeveCanvas && activeCanvas != null
                                                val glowAlphaState = animateFloatAsState(
                                                    targetValue = when {
                                                        state.isPlaying && hasInCardMotion -> 0.88f
                                                        state.isPlaying -> 0.70f
                                                        else -> 0.35f
                                                    },
                                                    animationSpec = tween(420, easing = FastOutSlowInEasing),
                                                    label = "artworkGlowAlpha",
                                                )
                                                val morphCorner = if (isCompactStyle) 22.dp else 28.dp
                                                val artworkShape = remember(morphCorner) { SquircleShape(morphCorner) }
                                                val frostOuterShape = remember(morphCorner) { SquircleShape(morphCorner + 12.dp) }
                                                val frostInnerShape = remember(morphCorner) { SquircleShape(morphCorner + 5.dp) }
                                                val frostGlassOuterBrush = remember(ambientColor, ambientCompanion) {
                                                    Brush.linearGradient(
                                                        listOf(
                                                            Color.White.copy(alpha = 0.24f),
                                                            ambientColor.copy(alpha = 0.18f),
                                                            Color.White.copy(alpha = 0.05f),
                                                            ambientCompanion.copy(alpha = 0.20f),
                                                        ),
                                                    )
                                                }
                                                val frostGlassInnerBrush = remember(ambientCompanion, ambientColor) {
                                                    Brush.linearGradient(
                                                        listOf(
                                                            ambientCompanion.copy(alpha = 0.18f),
                                                            Color.White.copy(alpha = 0.18f),
                                                            ambientColor.copy(alpha = 0.14f),
                                                            Color.White.copy(alpha = 0.04f),
                                                        ),
                                                    )
                                                }
                                                val frostRimOuter = remember(ambientCompanion) {
                                                    Brush.linearGradient(
                                                        listOf(
                                                            Color.White.copy(alpha = 0.52f),
                                                            Color.White.copy(alpha = 0.14f),
                                                            ambientCompanion.copy(alpha = 0.28f),
                                                            Color.White.copy(alpha = 0.08f),
                                                        ),
                                                    )
                                                }
                                                val frostRimInner = remember(ambientColor) {
                                                    Brush.linearGradient(
                                                        listOf(
                                                            ambientColor.copy(alpha = 0.34f),
                                                            Color.White.copy(alpha = 0.38f),
                                                            Color.White.copy(alpha = 0.08f),
                                                            ambientColor.copy(alpha = 0.22f),
                                                        ),
                                                    )
                                                }

                                                if (playerFaceStyle != PlayerFaceStyle.CARD_ONLY) {
                                                    val haloSpread = if (hasInCardMotion) 88.dp else 68.dp
                                                    Box(
                                                        modifier = Modifier
                                                            .size(artworkSize + haloSpread)
                                                            .graphicsLayer {
                                                                val b = if (!isScrubbingState && state.isPlaying) musicBeatState.value else 0f
                                                                val phase = musicBeatPhaseState.value
                                                                val haloScale = 1f + b * 0.13f
                                                                scaleX = haloScale
                                                                scaleY = haloScale
                                                                translationX = shownArtworkXState.value * 0.7f - (spatialTiltX.value * 0.9f) + (cos(phase * 0.65f) * 9.dp.toPx() * b)
                                                                translationY = -(spatialTiltY.value * 0.7f) + (sin(phase) * 14.dp.toPx() * b) - (6.dp.toPx() * b)
                                                                alpha = (glowAlphaState.value * sleeveAlphaState.value * (0.85f + b * 0.25f)).coerceIn(0f, 1f)
                                                            }
                                                            .background(
                                                                ambientHaloBrush,
                                                                shape = CircleShape,
                                                            ),
                                                    )
                                                }

                                                val baseArtworkScale = when {
                                                    isScrubbingState -> 0.84f
                                                    state.isPlaying -> 1.0f
                                                    else -> 0.88f
                                                }
                                                val artworkPlayingScaleState = animateFloatAsState(
                                                    targetValue = baseArtworkScale,
                                                    animationSpec = ExpressiveMotion.appleSheetSpring(),
                                                    label = "artworkPlayingScale",
                                                )

                                                if (!fullDark || (hasInCardMotion && playerFaceStyle != PlayerFaceStyle.CARD_ONLY)) {
                                                    // Frosted glass acoustic layers behind the stationary album artwork:
                                                    // Move & bounce up/down with beat telemetry while the cover image stays crisp and still.
                                                    Box(
                                                        modifier = Modifier
                                                            .size(artworkSize + 18.dp)
                                                            .graphicsLayer {
                                                                val b = if (!isScrubbingState && state.isPlaying) musicBeatState.value else 0f
                                                                val phase = musicBeatPhaseState.value
                                                                val frostScale = artworkPlayingScaleState.value * (1.02f + b * (if (isCompactStyle) 0.11f else 0.095f))
                                                                scaleX = frostScale
                                                                scaleY = frostScale
                                                                translationX = shownArtworkXState.value + (cos(phase * 0.72f) * 12.dp.toPx() * b)
                                                                translationY = (sin(phase) * 18.dp.toPx() * b) - (11.dp.toPx() * b)
                                                                rotationZ = (sin(phase * 0.5f) * 4.2f * b) + (shownArtworkXState.value / 95f)
                                                                alpha = if (hideArtworkForMorph) 0f else (if (state.isPlaying) (0.28f + 0.58f * b) else 0.14f) * sleeveAlphaState.value
                                                            }
                                                            .background(
                                                                brush = frostGlassOuterBrush,
                                                                shape = frostOuterShape,
                                                            )
                                                            .border(
                                                                width = 1.05.dp,
                                                                brush = frostRimOuter,
                                                                shape = frostOuterShape,
                                                            ),
                                                    )

                                                    Box(
                                                        modifier = Modifier
                                                            .size(artworkSize + 6.dp)
                                                            .graphicsLayer {
                                                                val b = if (!isScrubbingState && state.isPlaying) musicBeatState.value else 0f
                                                                val phase = musicBeatPhaseState.value
                                                                val frostScale = artworkPlayingScaleState.value * (1.0f + b * (if (isCompactStyle) 0.085f else 0.075f))
                                                                scaleX = frostScale
                                                                scaleY = frostScale
                                                                translationX = shownArtworkXState.value - (cos(phase * 0.85f) * 10.dp.toPx() * b)
                                                                translationY = -(sin(phase * 1.15f) * 15.dp.toPx() * b) + (9.dp.toPx() * b)
                                                                rotationZ = -(sin(phase * 0.55f) * 3.4f * b) + (shownArtworkXState.value / 110f)
                                                                alpha = if (hideArtworkForMorph) 0f else (if (state.isPlaying) (0.24f + 0.52f * b) else 0.10f) * sleeveAlphaState.value
                                                            }
                                                            .background(
                                                                brush = frostGlassInnerBrush,
                                                                shape = frostInnerShape,
                                                            )
                                                            .border(
                                                                width = 0.9.dp,
                                                                brush = frostRimInner,
                                                                shape = frostInnerShape,
                                                            ),
                                                    )
                                                }

                                                // 3D Background Peek Deck Cards during horizontal swipe
                                                if (showArtworkPeekDeck) {
                                                    SwipeDeckPeekCards(
                                                        prevTrack = prevTrack,
                                                        nextTrack = nextTrack,
                                                        shownDragX = { shownArtworkXState.value },
                                                        cardWidth = artworkSize,
                                                        cardHeight = artworkSize,
                                                        cornerRadius = morphCorner,
                                                        modifier = Modifier.align(Alignment.Center),
                                                    )
                                                }

                                                Box(
                                                    modifier = Modifier
                                                        .size(artworkSize - 10.dp)
                                                        .graphicsLayer {
                                                            scaleX = artworkPlayingScaleState.value
                                                            scaleY = artworkPlayingScaleState.value
                                                            translationX = shownArtworkXState.value + (spatialTiltX.value * 0.4f)
                                                            translationY = 16f + (spatialTiltY.value * 0.5f)
                                                            alpha = if (hideArtworkForMorph) 0f else (if (state.isPlaying) 0.65f else 0.40f) * sleeveAlphaState.value
                                                        }
                                                        .background(
                                                            shadowOcclusionBrush,
                                                            shape = artworkShape,
                                                        ),
                                                )

                                                val artworkSharedKey = "player_artwork_${track.videoId ?: track.title}"
                                                val sharedArtworkModifier = if (sharedTransitionScope != null && animatedVisibilityScope != null) {
                                                    with(sharedTransitionScope) {
                                                        Modifier.sharedBounds(
                                                            sharedContentState = rememberSharedContentState(key = artworkSharedKey),
                                                            animatedVisibilityScope = animatedVisibilityScope,
                                                            boundsTransform = { _, _ ->
                                                                spring(
                                                                    dampingRatio = 0.84f,
                                                                    stiffness = 380f,
                                                                )
                                                            },
                                                            clipInOverlayDuringTransition = OverlayClip(SquircleShape(morphCorner)),
                                                        )
                                                    }
                                                } else Modifier

                                                Surface(
                                                    shape = artworkShape,
                                                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
                                                    tonalElevation = 10.dp,
                                                    shadowElevation = if (fullDark) 0.dp else if (state.isPlaying) 42.dp else 18.dp,
                                                    modifier = Modifier
                                                        .size(artworkSize)
                                                        .then(sharedArtworkModifier)
                                                        .onGloballyPositioned { coords ->
                                                            val pos = coords.positionInRoot()
                                                            val sz = coords.size
                                                            if (sz.width > 0 && sz.height > 0 && !isVideoFullscreen) {
                                                                val rect = Rect(
                                                                    left = pos.x,
                                                                    top = pos.y,
                                                                    right = pos.x + sz.width,
                                                                    bottom = pos.y + sz.height,
                                                                )
                                                                val prev = lastBounds
                                                                if (prev == null ||
                                                                    kotlin.math.abs(rect.left - prev.left) > 1.5f ||
                                                                    kotlin.math.abs(rect.top - prev.top) > 1.5f ||
                                                                    kotlin.math.abs(rect.width - prev.width) > 1.5f ||
                                                                    kotlin.math.abs(rect.height - prev.height) > 1.5f
                                                                ) {
                                                                    lastBounds = rect
                                                                    onArtworkBoundsChanged(rect, false)
                                                                }
                                                            }
                                                        }
                                                        .graphicsLayer {
                                                            val artworkX = shownArtworkXState.value
                                                            scaleX = artworkPlayingScaleState.value
                                                            scaleY = scaleX
                                                            translationX = artworkX + (spatialTiltX.value * 0.75f)
                                                            translationY = spatialTiltY.value * 0.55f
                                                            rotationZ = (artworkX / 75f) + (spatialTiltX.value * 0.10f)
                                                            rotationY = (spatialTiltX.value - (artworkX / 45f)).coerceIn(-6f, 6f)
                                                            rotationX = (-spatialTiltY.value).coerceIn(-5f, 5f)
                                                            cameraDistance = 18f * this.density
                                                            alpha = if (hideArtworkForMorph) 0f else sleeveAlphaState.value
                                                        }
                                                        .then(if (isCardHidden) Modifier.pointerInput(Unit) {} else Modifier)
                                                        .drawWithCache {
                                                            if (fullDark) return@drawWithCache onDrawBehind { }
                                                            val strokePx = 1.3.dp.toPx()
                                                            val cornerPx = morphCorner.toPx()
                                                            val outline = artworkShape.createOutline(size, layoutDirection, this)
                                                            val prismBorder = Brush.linearGradient(
                                                                listOf(
                                                                    Color.White.copy(alpha = 0.62f),
                                                                    Color.White.copy(alpha = 0.16f),
                                                                    ambientCompanion.copy(alpha = 0.36f),
                                                                    Color.Black.copy(alpha = 0.22f),
                                                                    ambientColor.copy(alpha = 0.44f),
                                                                ),
                                                                start = Offset.Zero,
                                                                end = Offset(size.width, size.height),
                                                            )
                                                            val topRimBrush = Brush.horizontalGradient(
                                                                listOf(
                                                                    Color.Transparent,
                                                                    Color.White.copy(alpha = 0.72f),
                                                                    Color.White.copy(alpha = 0.90f),
                                                                    Color.White.copy(alpha = 0.38f),
                                                                    Color.Transparent,
                                                                ),
                                                            )
                                                            val rimHeight = 1.5.dp.toPx()
                                                            onDrawWithContent {
                                                                drawContent()
                                                                if (hideArtworkForMorph || sleeveAlphaState.value <= 0.001f) return@onDrawWithContent
                                                                drawOutline(
                                                                    outline = outline,
                                                                    brush = prismBorder,
                                                                    style = Stroke(width = strokePx),
                                                                )
                                                                translate(left = spatialTiltX.value * 4f) {
                                                                    drawRect(
                                                                        brush = topRimBrush,
                                                                        topLeft = Offset(cornerPx * 0.4f, 0f),
                                                                        size = Size((size.width - cornerPx * 0.8f).coerceAtLeast(0f), rimHeight),
                                                                    )
                                                                }
                                                            }
                                                        },
                                                ) {
                                                    val heroTabSharedModifier = if (!isCardHidden && !isVideoMode) {
                                                        with(tabSharedScope) {
                                                            Modifier.sharedBounds(
                                                                sharedContentState = rememberSharedContentState(key = tabArtSharedKey),
                                                                animatedVisibilityScope = this@AnimatedContent,
                                                                boundsTransform = { _, _ ->
                                                                    spring(
                                                                        dampingRatio = 0.86f,
                                                                        stiffness = 280f,
                                                                    )
                                                                },
                                                                clipInOverlayDuringTransition = OverlayClip(SquircleShape(16.dp)),
                                                            )
                                                        }
                                                    } else Modifier
                                                    Box(
                                                        Modifier
                                                            .fillMaxSize()
                                                            .then(heroTabSharedModifier)
                                                            .graphicsLayer {
                                                                shape = RoundedCornerShape(morphCorner)
                                                                clip = true
                                                            },
                                                    ) {
                                                        PlayerArtwork(
                                                            track = track,
                                                            modifier = Modifier.fillMaxSize(),
                                                            corner = morphCorner,
                                                            canvas = if (showSleeveCanvas) activeCanvas else null,
                                                            isPlaying = state.isPlaying,
                                                            pausedForTransition = isVideoMode || isDismissDragging || currentTab != FullPlayerTab.NOW_PLAYING,
                                                            onAspectRatioChanged = { canvasAspect = it },
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        androidx.compose.animation.AnimatedVisibility(
                                                visible = seekOverlayDirection == SeekDirection.REWIND,
                                                enter = fadeIn(tween(100)) + scaleIn(ExpressiveMotion.spatialSpring(), initialScale = 0.88f),
                                                exit = fadeOut(tween(200)),
                                                modifier = Modifier
                                                    .align(Alignment.CenterStart)
                                                    .fillMaxWidth(0.42f)
                                                    .height(130.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .clip(RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp, topEnd = 72.dp, bottomEnd = 72.dp))
                                                        .background(Color.Black.copy(alpha = 0.58f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Column(
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.Center,
                                                    ) {
                                                        Surface(
                                                            shape = CircleShape,
                                                            color = Color.White.copy(alpha = 0.22f),
                                                            modifier = Modifier.size(52.dp),
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Icon(
                                                                    Icons.Filled.FastRewind,
                                                                    contentDescription = "Seek rewind",
                                                                    tint = Color.White,
                                                                    modifier = Modifier.size(28.dp),
                                                                )
                                                            }
                                                        }
                                                        Spacer(Modifier.height(6.dp))
                                                        Text(
                                                            "-${seekOverlaySeconds}s",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.ExtraBold,
                                                            color = Color.White,
                                                        )
                                                    }
                                                }
                                            }

                                            androidx.compose.animation.AnimatedVisibility(
                                                visible = seekOverlayDirection == SeekDirection.FORWARD,
                                                enter = fadeIn(tween(100)) + scaleIn(ExpressiveMotion.spatialSpring(), initialScale = 0.88f),
                                                exit = fadeOut(tween(200)),
                                                modifier = Modifier
                                                    .align(Alignment.CenterEnd)
                                                    .fillMaxWidth(0.42f)
                                                    .height(130.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .clip(RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp, topStart = 72.dp, bottomStart = 72.dp))
                                                        .background(Color.Black.copy(alpha = 0.58f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Column(
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.Center,
                                                    ) {
                                                        Surface(
                                                            shape = CircleShape,
                                                            color = Color.White.copy(alpha = 0.22f),
                                                            modifier = Modifier.size(52.dp),
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Icon(
                                                                    Icons.Filled.FastForward,
                                                                    contentDescription = "Seek forward",
                                                                    tint = Color.White,
                                                                    modifier = Modifier.size(28.dp),
                                                                )
                                                            }
                                                        }
                                                        Spacer(Modifier.height(6.dp))
                                                        Text(
                                                            "+${seekOverlaySeconds}s",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.ExtraBold,
                                                            color = Color.White,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    val controlsContent = @Composable { controlsMod: Modifier ->
                                        val verticalGap = when {
                                            isLandscape -> 5.dp
                                            isCompactStyle -> 7.dp
                                            else -> 12.dp
                                        }
                                        Box(
                                            modifier = controlsMod.onSizeChanged { controlsHeightPx = it.height },
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .graphicsLayer {
                                                        alpha = controlsAlphaState.value
                                                        translationY = (1f - controlsAlphaState.value) * 14.dp.toPx()
                                                    },
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .zIndex(1f)
                                                        .graphicsLayer {
                                                            translationY = controlsDockDropPx
                                                        },
                                                ) {
                                                    Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(
                                                        horizontal = if (isLandscape) 4.dp else 6.dp,
                                                        vertical = if (isLandscape) 2.dp else 4.dp,
                                                    ),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                AnimatedVisibility(
                                                    visible = showSpotifyFullscreenCanvas,
                                                    enter = fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.85f),
                                                    exit = fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 0.85f),
                                                ) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(46.dp)
                                                                .clip(SquircleShape(10.dp))
                                                                .background(Color.White.copy(alpha = 0.10f))
                                                                .border(
                                                                    width = 0.8.dp,
                                                                    color = Color.White.copy(alpha = 0.24f),
                                                                    shape = SquircleShape(10.dp),
                                                                ),
                                                        ) {
                                                            com.neonsong.app.ui.common.ArtworkImage(
                                                                name = track.title,
                                                                artist = track.artist,
                                                                embeddedUrl = track.artworkUrl,
                                                                fallbackIcon = Icons.Filled.MusicNote,
                                                                decodeSizePx = 180,
                                                                enable3DGlass = false,
                                                                modifier = Modifier.fillMaxSize(),
                                                            )
                                                        }
                                                        Spacer(Modifier.width(12.dp))
                                                    }
                                                }
                                                Column(Modifier.weight(1f)) {
                                                    Text(
                                                        track.title,
                                                        style = MaterialTheme.typography.headlineSmall.copy(
                                                            fontSize = if (isLandscape) 18.sp else 22.sp,
                                                            letterSpacing = (-0.4).sp,
                                                            fontWeight = FontWeight.ExtraBold,
                                                        ),
                                                        color = Color.White,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .basicMarquee(
                                                                iterations = Int.MAX_VALUE,
                                                                velocity = 35.dp,
                                                                initialDelayMillis = 900,
                                                            ),
                                                    )
                                                    Spacer(Modifier.height(2.dp))
                                                    val splitArtists = remember(track.artist) {
                                                        com.neonsong.app.util.ArtistHelper.splitArtists(track.artist)
                                                    }
                                                    FlowRow(
                                                        horizontalArrangement = Arrangement.spacedBy(0.dp),
                                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                                    ) {
                                                        splitArtists.forEachIndexed { index, artName ->
                                                            Text(
                                                                text = artName,
                                                                style = MaterialTheme.typography.titleMedium.copy(
                                                                    fontSize = if (isLandscape) 13.sp else 15.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                ),
                                                                color = Color.White.copy(alpha = 0.82f),
                                                                modifier = Modifier
                                                                    .bounceClick { onOpenArtist(artName) },
                                                            )
                                                            if (index < splitArtists.lastIndex) {
                                                                Text(
                                                                    text = " • ",
                                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                                        fontSize = 13.sp,
                                                                        fontWeight = FontWeight.Normal,
                                                                    ),
                                                                    color = Color.White.copy(alpha = 0.45f),
                                                                )
                                                            }
                                                        }
                                                    }
                                                }

                                                Spacer(Modifier.width(14.dp))

                                                val likeHeartPulseState = animateFloatAsState(
                                                    targetValue = if (isLiked) 1.22f else 1.0f,
                                                    animationSpec = ExpressiveMotion.appleBouncySpring(),
                                                    label = "likeHeartPulse",
                                                )
                                                LiquidGlassIconButton(
                                                    onClick = { hapticManager.toggle(!isLiked); onToggleLiked() },
                                                    modifier = Modifier.size(if (isLandscape) 38.dp else 48.dp),
                                                    shape = CircleShape,
                                                    accentTint = if (isLiked) Color(0xFFFF2D55) else Color.White.copy(alpha = 0.12f),
                                                    contentDescription = if (isLiked) "Unlike song" else "Like song",
                                                ) {
                                                    Icon(
                                                        imageVector = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                                        contentDescription = null,
                                                        tint = if (isLiked) Color(0xFFFF2D55) else Color.White.copy(alpha = 0.85f),
                                                        modifier = Modifier
                                                            .size(if (isLandscape) 19.dp else 24.dp)
                                                            .graphicsLayer {
                                                                scaleX = likeHeartPulseState.value
                                                                scaleY = likeHeartPulseState.value
                                                            },
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(verticalGap))
                                            SeekBar(
                                                progressState = progressState,
                                                isPlaying = state.isPlaying &&
                                                    currentTab == FullPlayerTab.NOW_PLAYING &&
                                                    isSheetSettled &&
                                                    !isVideoFullscreen,
                                                isBuffering = state.isBuffering,
                                                trackKey = track.videoId ?: "${track.artist}|${track.title}",
                                                wavyEnabled = wavySeekbarEnabled,
                                                onSeek = { targetMs -> player.seekTo(targetMs) },
                                                // The artwork scrim stays dark in both glass and solid modes.
                                                isTranslucent = true,
                                                fallbackDurationMs = track.durationMs ?: state.durationMs,
                                                primaryColor = ambientColor,
                                                secondaryColor = ambientCompanion,
                                                tertiaryColor = ambientDeep,
                                                onScrubbingChange = { isScrubbingState = it },
                                            )
                                            Spacer(Modifier.height(verticalGap))
                                                MainControls(
                                                    state = state,
                                                    player = player,
                                                    isTranslucent = true,
                                                    compact = isLandscape,
                                                    overridePlaying = null,
                                                    onTogglePlay = null,
                                                    onNext = if (isVideoMode) { { player.next() } } else null,
                                                    onPrev = if (isVideoMode) { { player.previous() } } else null,
                                                    ambientColor = ambientColor,
                                                    ambientCompanion = ambientCompanion,
                                                )
                                            }
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .zIndex(0f)
                                                    .onSizeChanged { dockSlotHeightPx = it.height },
                                            ) {
                                                Spacer(Modifier.height(if (isLandscape) 6.dp else if (isCompactStyle) 10.dp else 16.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(if (isLandscape || isCompactStyle) 52.dp else 58.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    if (showFloatingDock) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .graphicsLayer {
                                                                    val a = dockAlphaState.value.coerceIn(0f, 1f)
                                                                    alpha = a
                                                                    val s = 0.94f + 0.06f * a
                                                                    scaleX = s
                                                                    scaleY = s
                                                                    translationY = (1f - a) * 26.dp.toPx()
                                                                },
                                                        ) {
                                                            PlayerFloatingDock(
                                                                state = state,
                                                                player = player,
                                                                currentTab = currentTab,
                                                                onTabChange = onTabChange,
                                                                isVideoMode = isVideoMode,
                                                                hasVideo = hasVideo,
                                                                onToggleVideo = {
                                                                    if (isVideoMode) closeVideoMode() else enterVideoMode()
                                                                },
                                                                onOpenSignalPath = { showSignalPath = true },
                                                                onOpenAudioControls = {
                                                                    initialStudioTab = StudioTab.Spatial
                                                                    showAudioControls = true
                                                                },
                                                                backdrop = dockBackdrop,
                                                                compact = isLandscape || isCompactStyle,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        if (!playerControlsVisible && currentTab == FullPlayerTab.NOW_PLAYING) {
                                            Box(
                                                modifier = Modifier
                                                    .matchParentSize()
                                                    .pointerInput(currentTab) {
                                                        detectPlayerChromeTaps(
                                                            onSingleTap = { latestShowControlsBg() },
                                                            onDoubleTap = { latestToggleBottomDockBg() },
                                                            onTripleTap = { latestToggleControlsBg() },
                                                        )
                                                    },
                                            )
                                        }
                                        }
                                    }

                                    val nextAutoMixTitle = remember(state.queue, state.currentIndex) {
                                        val nextIdx = state.currentIndex + 1
                                        if (nextIdx in state.queue.indices) state.queue[nextIdx].title else null
                                    }
                                    val autoMixLiveHudOverlay = @Composable { hudMod: Modifier ->
                                        AutoMixLiveBlendHud(
                                            player = player,
                                            visible = !isVideoFullscreen && topBarVisible && !isDismissDragging,
                                            autoMixState = state.autoMixState,
                                            manualMixPending = state.manualMixPending,
                                            mix = state.autoMixPreview,
                                            keyPair = state.autoMixKeyPair,
                                            fallbackNextTitle = nextAutoMixTitle,
                                            accentColor = ambientColor,
                                            companionColor = ambientCompanion,
                                            onClick = {
                                                initialStudioTab = StudioTab.DJ
                                                showAudioControls = true
                                            },
                                            modifier = hudMod,
                                        )
                                    }

                                    if (isLandscape) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                                .padding(start = if (isVideoMode) 0.dp else 20.dp, end = 20.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .weight(1.05f)
                                                    .fillMaxHeight(),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                artworkContent(Modifier.fillMaxSize())
                                                autoMixLiveHudOverlay(
                                                    Modifier
                                                        .align(Alignment.TopCenter)
                                                        .zIndex(3f)
                                                        .padding(top = 6.dp, start = 12.dp, end = 12.dp),
                                                )
                                                if (inlinePlayerLyricsEnabled && !isVideoFullscreen) {
                                                    InlinePlayerLyricsCornerOverlay(
                                                        lyricsState = lyricsState,
                                                        progressState = progressState,
                                                        isPlaying = state.isPlaying,
                                                        playbackSpeed = state.speed,
                                                        lyricsOffsetMs = lyricsOffsetMs,
                                                        ambientColor = ambientColor,
                                                        secondaryColor = ambientCompanion,
                                                        useVideoBackdropScrim = true,
                                                        onOpenFullLyrics = { onTabChange(FullPlayerTab.LYRICS) },
                                                        onDoubleTapChrome = { latestToggleBottomDockBg() },
                                                        onTripleTapChrome = { latestToggleControlsBg() },
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .align(Alignment.BottomCenter)
                                                            .padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
                                                    )
                                                }
                                            }
                                            Column(
                                                modifier = Modifier
                                                    .weight(1.15f)
                                                    .fillMaxHeight(),
                                                verticalArrangement = Arrangement.Center,
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                            ) {
                                                controlsContent(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .graphicsLayer {
                                                            val p = sheetProgress()
                                                            alpha = ((p - 0.24f) / 0.42f).coerceIn(0f, 1f)
                                                            translationY = (1f - p) * 28.dp.toPx()
                                                        },
                                                )
                                            }
                                        }
                                    } else {
                                        Column(
                                            Modifier
                                                .fillMaxSize()
                                                .padding(bottom = if (isCompactStyle) 12.dp else 18.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .weight(1f)
                                                    .padding(horizontal = if (isVideoMode) 0.dp else 20.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                artworkContent(Modifier.fillMaxSize())
                                                autoMixLiveHudOverlay(
                                                    Modifier
                                                        .align(Alignment.TopCenter)
                                                        .zIndex(3f)
                                                        .padding(top = 6.dp, start = 12.dp, end = 12.dp),
                                                )
                                                if (inlinePlayerLyricsEnabled && !isVideoMode && !isVideoFullscreen && isCardHidden) {
                                                    InlinePlayerLyricsCornerOverlay(
                                                        lyricsState = lyricsState,
                                                        progressState = progressState,
                                                        isPlaying = state.isPlaying,
                                                        playbackSpeed = state.speed,
                                                        lyricsOffsetMs = lyricsOffsetMs,
                                                        ambientColor = ambientColor,
                                                        secondaryColor = ambientCompanion,
                                                        useVideoBackdropScrim = true,
                                                        onOpenFullLyrics = { onTabChange(FullPlayerTab.LYRICS) },
                                                        onDoubleTapChrome = { latestToggleBottomDockBg() },
                                                        onTripleTapChrome = { latestToggleControlsBg() },
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .align(Alignment.BottomCenter)
                                                            .zIndex(2f)
                                                            .graphicsLayer {
                                                                translationY = if (playerControlsVisible) controlsDockDropPx else fullscreenLyricsDropPx
                                                            }
                                                            .padding(start = 4.dp, end = 4.dp, bottom = 6.dp),
                                                    )
                                                }
                                            }
                                            if (inlinePlayerLyricsEnabled && !isVideoFullscreen && (!isCardHidden || isVideoMode)) {
                                                InlinePlayerLyricsCornerOverlay(
                                                    lyricsState = lyricsState,
                                                    progressState = progressState,
                                                    isPlaying = state.isPlaying,
                                                    playbackSpeed = state.speed,
                                                    lyricsOffsetMs = lyricsOffsetMs,
                                                    ambientColor = ambientColor,
                                                    secondaryColor = ambientCompanion,
                                                    onOpenFullLyrics = { onTabChange(FullPlayerTab.LYRICS) },
                                                    onDoubleTapChrome = { latestToggleBottomDockBg() },
                                                    onTripleTapChrome = { latestToggleControlsBg() },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .zIndex(2f)
                                                        .graphicsLayer {
                                                            translationY = if (playerControlsVisible) controlsDockDropPx else fullscreenLyricsDropPx
                                                        }
                                                        .padding(horizontal = 24.dp, vertical = 4.dp),
                                                )
                                            }
                                            Spacer(Modifier.height(if (isCompactStyle) 4.dp else 8.dp))
                                            controlsContent(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 20.dp)
                                                    .graphicsLayer {
                                                        val p = sheetProgress()
                                                        alpha = ((p - 0.24f) / 0.42f).coerceIn(0f, 1f)
                                                        translationY = (1f - p) * 28.dp.toPx()
                                                    },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        state.error?.takeUnless { lyricsFullscreen }?.let { message ->
                            Surface(
                                onClick = player::retry,
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.ErrorOutline, null, modifier = Modifier.size(21.dp))
                                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                        Text(
                                            message,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "Tap to retry",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                                        )
                                    }
                                    IconButton(
                                        onClick = player::clearError,
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(Icons.Filled.Close, "Dismiss error", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            }
            FullPlayerModalSheets(
                track = track,
                state = state,
                player = player,
                studioSettings = studioSettings,
                initialStudioTab = initialStudioTab,
                lyricsOffsetMs = lyricsOffsetMs,
                onSetLyricsOffsetMs = onSetLyricsOffsetMs,
                showTrackMenu = showTrackMenu,
                onDismissTrackMenu = { showTrackMenu = false },
                showLyricsOffsetDialog = showLyricsOffsetDialog,
                onDismissLyricsOffsetDialog = { showLyricsOffsetDialog = false },
                showSignalPath = showSignalPath,
                onDismissSignalPath = { showSignalPath = false },
                showAudioControls = showAudioControls,
                onDismissAudioControls = { showAudioControls = false },
                autoHidePlayerControlsEnabled = autoHidePlayerControlsEnabled,
                onSetAutoHidePlayerControlsEnabled = onSetAutoHidePlayerControlsEnabled,
            )
}

}

internal suspend fun PointerInputScope.detectPlayerChromeTaps(
    onSingleTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onTripleTap: () -> Unit,
) {
    val maxTapMoveSq = (viewConfiguration.touchSlop * 2.2f).let { it * it }
    val maxPairDriftSq = (viewConfiguration.touchSlop * 8f).let { it * it }
    val tapWindowMs = viewConfiguration.doubleTapTimeoutMillis.coerceIn(240L, 300L)
    awaitEachGesture {
        val down1 = awaitFirstDown(requireUnconsumed = true)
        val up1 = awaitUnconsumedTapRelease(down1.id, down1.position, maxTapMoveSq) ?: return@awaitEachGesture
        val pos1 = up1.position
        up1.consume()

        val down2 = withTimeoutOrNull(tapWindowMs) {
            awaitFirstDown(requireUnconsumed = true)
        }
        if (down2 == null || (down2.position - pos1).getDistanceSquared() > maxPairDriftSq) {
            onSingleTap()
            return@awaitEachGesture
        }
        val up2 = awaitUnconsumedTapRelease(down2.id, down2.position, maxTapMoveSq) ?: return@awaitEachGesture
        val pos2 = up2.position
        up2.consume()

        val down3 = withTimeoutOrNull(tapWindowMs) {
            awaitFirstDown(requireUnconsumed = true)
        }
        if (down3 == null || (down3.position - pos2).getDistanceSquared() > maxPairDriftSq) {
            onDoubleTap()
            return@awaitEachGesture
        }
        val up3 = awaitUnconsumedTapRelease(down3.id, down3.position, maxTapMoveSq) ?: return@awaitEachGesture
        up3.consume()
        onTripleTap()
    }
}

private suspend fun AwaitPointerEventScope.awaitUnconsumedTapRelease(
    pointerId: PointerId,
    downPosition: Offset,
    maxMoveSq: Float,
): PointerInputChange? {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == pointerId } ?: return null
        if (change.isConsumed) return null
        if ((change.position - downPosition).getDistanceSquared() > maxMoveSq) return null
        if (!change.pressed) return change
    }
}
