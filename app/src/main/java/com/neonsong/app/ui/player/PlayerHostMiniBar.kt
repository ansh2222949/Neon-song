package com.neonsong.app.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.local.PlayerFaceStyle
import com.neonsong.app.features.player.ui.MiniPlayer
import com.neonsong.app.playback.PlaybackChromeState
import com.neonsong.app.ui.theme.LayerBackdrop

/**
 * Renders the collapsed Music MiniPlayer or mutually exclusive Watch MiniPlayer overlay.
 */
@Composable
internal fun BoxScope.PlayerHostMiniBarLayer(
    viewModel: PlayerViewModel,
    state: PlaybackChromeState,
    sheetController: AppleSheetController,
    activeFaceStyle: PlayerFaceStyle,
    screenHeightPx: Float,
    totalTravelPx: Float,
    isMiniPlayerVisible: Boolean,
    isMiniAlphaVisible: Boolean,
    isWatchMiniPlayerVisible: Boolean,
    animatedMiniBottomPadding: Dp,
    miniGlass: Boolean,
    miniBackdrop: LayerBackdrop?,
    shouldHideStaticArtworkForMorph: Boolean,
    metadataWorkActivated: Boolean,
    onExpand: () -> Unit,
) {
    // 2. MiniPlayer (Hidden in PiP Mode)
    if (isMiniPlayerVisible) {
        if (isMiniAlphaVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer {
                        val progress = sheetController.progress.value.coerceIn(0f, 1f)
                        when (activeFaceStyle) {
                            PlayerFaceStyle.DEFAULT -> {
                                alpha = (1f - (progress / 0.32f)).coerceIn(0f, 1f)
                                translationY = -progress * (screenHeightPx * 0.25f)
                                val miniScale = androidx.compose.ui.util.lerp(1f, 1.04f, (progress / 0.35f).coerceIn(0f, 1f))
                                scaleX = miniScale
                                scaleY = miniScale
                            }
                            PlayerFaceStyle.BACKGROUND_ONLY -> {
                                // Ambient Living Canvas: MiniPlayer softly sinks & dissolves into ambient haze
                                alpha = (1f - (progress / 0.28f)).coerceIn(0f, 1f)
                                translationY = progress * 56.dp.toPx()
                                val miniScale = androidx.compose.ui.util.lerp(1f, 0.90f, (progress / 0.30f).coerceIn(0f, 1f))
                                scaleX = miniScale
                                scaleY = miniScale
                            }
                            PlayerFaceStyle.FULLSCREEN_HERO -> {
                                // Immersive Fullscreen Hero: MiniPlayer lifts & widens dramatically into the banner
                                alpha = (1f - (progress / 0.36f)).coerceIn(0f, 1f)
                                translationY = -progress * (screenHeightPx * 0.16f)
                                val miniScale = androidx.compose.ui.util.lerp(1f, 1.12f, (progress / 0.38f).coerceIn(0f, 1f))
                                scaleX = miniScale
                                scaleY = miniScale
                            }
                            PlayerFaceStyle.CARD_ONLY -> {
                                // Studio Clean: MiniPlayer drops cleanly downward below dock with zero horizontal bloom
                                alpha = (1f - (progress / 0.24f)).coerceIn(0f, 1f)
                                translationY = progress * 110.dp.toPx()
                                val miniScale = androidx.compose.ui.util.lerp(1f, 0.96f, (progress / 0.25f).coerceIn(0f, 1f))
                                scaleX = miniScale
                                scaleY = miniScale
                            }
                            PlayerFaceStyle.COMPACT -> {
                                // Compact Studio: Crisp upward fade tuck
                                alpha = (1f - (progress / 0.26f)).coerceIn(0f, 1f)
                                translationY = -progress * 44.dp.toPx()
                                val miniScale = androidx.compose.ui.util.lerp(1f, 0.94f, (progress / 0.28f).coerceIn(0f, 1f))
                                scaleX = miniScale
                                scaleY = miniScale
                            }
                        }
                    },
            ) {
                MiniPlayer(
                    state = state,
                    progressState = viewModel.progressState,
                    isLossless = state.isLossless,
                    audioCodec = state.audioCodec,
                    onExpand = onExpand,
                    onToggle = viewModel.player::togglePlayPause,
                    onPrevious = viewModel.player::previous,
                    onNext = viewModel.player::next,
                    onClose = viewModel.player::stopAndClear,
                    bottomPadding = animatedMiniBottomPadding,
                    edgeToEdge = false,
                    backdrop = if (miniGlass) miniBackdrop else null,
                    onVerticalDrag = { dy -> sheetController.onDragBy(dy, totalTravelPx) },
                    onVerticalDragEnd = { velY ->
                        sheetController.settle(
                            velocityY = velY,
                            totalTravelPx = totalTravelPx,
                            onDismissMini = viewModel.player::stopAndClear,
                        )
                    },
                    hideArtworkForMorph = shouldHideStaticArtworkForMorph,
                    onArtworkBoundsChanged = {
                        if (sheetController.miniArtBounds.isEmpty || sheetController.progress.value <= 0.005f) {
                            sheetController.miniArtBounds = it
                        }
                    },
                    deferArtworkResolve = !metadataWorkActivated,
                )
            }
        }
    }

    if (isWatchMiniPlayerVisible) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(2f),
        ) {
            WatchMiniPlayerContent(viewModel, animatedMiniBottomPadding, if (miniGlass) miniBackdrop else null)
        }
    }
}

/**
 * Floating draggable Now Playing pill and active download indicator shown over app content.
 */
@Composable
internal fun PlayerHostFloatingMiniOverlays(
    viewModel: PlayerViewModel,
    state: PlaybackChromeState,
    buttonNowPlayingEnabled: Boolean,
    activeDownloadsCount: Int,
    latestDownloadProgressPercent: Int,
    expanded: Boolean,
    isInPipMode: Boolean,
    isWatchPlayerActive: Boolean,
    metadataWorkActivated: Boolean,
    onExpand: () -> Unit,
) {
    val currentTrack = state.current
    if (currentTrack != null && !expanded && buttonNowPlayingEnabled && !isInPipMode && !isWatchPlayerActive) {
        DraggableNowPlayingButton(
            track = currentTrack,
            progressState = viewModel.progressState,
            isPlaying = state.isPlaying,
            deferArtworkResolve = !metadataWorkActivated,
            onExpand = onExpand,
        )
    }
    com.neonsong.app.ui.download.DraggableDownloadOverlay(
        activeDownloadsCount = activeDownloadsCount,
        latestProgressPercent = latestDownloadProgressPercent,
        visible = activeDownloadsCount > 0 && !expanded && !isInPipMode,
        onOpenDownloads = { viewModel.navigateToDownloads() },
    )
}

/**
 * Animated bottom navigation dock container synchronized with full-player sheet progress.
 */
@Composable
internal fun PlayerHostBottomNavDock(
    isSheetSettledExpanded: Boolean,
    isInPipMode: Boolean,
    isWatchPlayerActive: Boolean,
    showBottomNavSlot: Boolean,
    hasBottomNavigation: Boolean,
    navEnterExitProgressState: State<Float>,
    sheetController: AppleSheetController,
    bottomNavSlot: State<@Composable () -> Unit>,
) {
    // 5. Bottom Navigation Dock (Hidden in PiP Mode or when navigated to non-dock screen)
    if (!isSheetSettledExpanded && !isInPipMode && !isWatchPlayerActive && showBottomNavSlot) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val navProgress = navEnterExitProgressState.value
                    val progress = sheetController.progress.value.coerceIn(0f, 1f)
                    val sheetNavVisibility = (1f - (progress / 0.45f)).coerceIn(0f, 1f)
                    alpha = sheetNavVisibility * navProgress
                    val sheetTranslationY = (1f - sheetNavVisibility) * 80.dp.toPx()
                    val routeExitTranslationY = (1f - navProgress) * 74.dp.toPx()
                    translationY = sheetTranslationY + routeExitTranslationY
                }
                .then(
                    if (!hasBottomNavigation) {
                        Modifier.pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown()
                            }
                        }
                    } else Modifier,
                ),
        ) {
            bottomNavSlot.value()
        }
    }
}

@Composable
private fun WatchMiniPlayerContent(
    viewModel: PlayerViewModel,
    bottomPadding: Dp,
    backdrop: LayerBackdrop?,
) {
    val engine = viewModel.watchPlaybackEngine
    val watchState by engine.state.collectAsStateWithLifecycle()
    val queue by engine.queueState.collectAsStateWithLifecycle()
    val player = remember(engine) { engine.getOrCreatePlayer() }
    com.neonsong.app.ui.watch.WatchMiniPlayerOverlay(
        state = watchState,
        hasNext = queue.hasNext,
        bottomPadding = bottomPadding,
        player = player,
        backdrop = backdrop,
        onExpand = { viewModel.openWatchMiniPlayer() },
        onTogglePlayPause = { engine.togglePlayPause() },
        onNext = { engine.playNextInQueue() },
        onClose = { engine.stopAndClear() },
    )
}
