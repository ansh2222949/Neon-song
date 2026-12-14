package com.neonsong.app.features.player.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.neonsong.app.core.contracts.PlaybackController
import com.neonsong.app.core.contracts.QueueController
import com.neonsong.app.features.player.ui.AnimatedPlayPauseIcon
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.expressivePressScale
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.LiquidGlassSurface
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassContainerColor
import com.neonsong.app.ui.theme.neonSpecularRim
import com.neonsong.app.util.LocalHapticManager

@Composable
fun MainControls(
    state: MusicPlayerState,
    player: MusicPlayer? = null,
    playbackController: PlaybackController? = null,
    queueController: QueueController? = null,
    isTranslucent: Boolean = false,
    compact: Boolean = false,
    overridePlaying: Boolean? = null,
    onTogglePlay: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onPrev: (() -> Unit)? = null,
    ambientColor: Color = MaterialTheme.colorScheme.primary,
    ambientCompanion: Color = MaterialTheme.colorScheme.secondary,
) {
    val hapticManager = LocalHapticManager.current
    val fullDark = com.neonsong.app.ui.theme.LocalFullDarkAmoled.current
    val effectivePlaying = overridePlaying ?: state.isPlaying
    val playInteraction = remember { MutableInteractionSource() }

    val playGlowAlphaState = animateFloatAsState(
        targetValue = if (effectivePlaying && !fullDark) 0.72f else 0f,
        animationSpec = tween(420, easing = FastOutSlowInEasing),
        label = "playGlowAlpha",
    )
    val playGlowScaleState = animateFloatAsState(
        targetValue = when {
            state.isBuffering && overridePlaying == null -> 1.07f
            effectivePlaying -> 1.03f
            else -> 0.94f
        },
        animationSpec = ExpressiveMotion.appleFluidSpring(),
        label = "playGlowScale",
    )
    val outerGlowBrush = remember(ambientColor, ambientCompanion) {
        Brush.radialGradient(listOf(ambientColor.copy(alpha = 0.36f), ambientCompanion.copy(alpha = 0.14f), Color.Transparent))
    }
    val innerGlowBrush = remember(ambientColor, ambientCompanion) {
        Brush.radialGradient(listOf(ambientColor.copy(alpha = 0.65f), ambientCompanion.copy(alpha = 0.28f), Color.Transparent))
    }
    val playBorder = remember {
        BorderStroke(1.5.dp, Brush.linearGradient(listOf(Color.White, Color.White.copy(alpha = 0.50f))))
    }

    val playColor by animateColorAsState(
        targetValue = if (effectivePlaying) lerp(Color.White, ambientColor, 0.25f) else Color.White,
        animationSpec = tween(240),
        label = "Play surface",
    )

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val small = compact || maxWidth < 292.dp
        val sideButtonSize = 48.dp
        val skipButtonSize = if (small) 48.dp else 54.dp
        val playButtonSize = if (small) 60.dp else 72.dp
        val skipIconSize = if (small) 25.dp else 29.dp
        val playIconSize = if (small) 30.dp else 36.dp
        val corner by animateDpAsState(
            targetValue = if (effectivePlaying) playButtonSize * 0.34f else playButtonSize / 2,
            animationSpec = ExpressiveMotion.appleFluidSpring(),
            label = "Play corners",
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransportButton(
                icon = Icons.Filled.Shuffle,
                label = "Shuffle",
                mode = if (state.shuffleEnabled) "On" else "Off",
                selected = state.shuffleEnabled,
                accent = ambientColor,
                size = sideButtonSize,
            ) {
                hapticManager.click()
                queueController?.toggleShuffle() ?: player?.toggleShuffle()
            }
            TransportButton(Icons.Filled.SkipPrevious, "Previous", skipButtonSize, skipIconSize) {
                hapticManager.click()
                if (onPrev != null) onPrev() else playbackController?.previous() ?: player?.previous()
            }

            Box(
                modifier = Modifier.size(playButtonSize),
                contentAlignment = Alignment.Center,
            ) {
                val outerGlowSize = if (small) 92.dp else 112.dp
                Box(
                    modifier = Modifier
                        .requiredSize(outerGlowSize)
                        .graphicsLayer {
                            scaleX = playGlowScaleState.value
                            scaleY = playGlowScaleState.value
                            alpha = playGlowAlphaState.value
                        }
                        .background(outerGlowBrush, CircleShape)
                )
                // Vibrant inner core aura
                Box(
                    modifier = Modifier
                        .requiredSize(if (small) 74.dp else 88.dp)
                        .graphicsLayer {
                            val s = (playGlowScaleState.value - 0.02f).coerceAtLeast(0.90f)
                            val a = (playGlowAlphaState.value * 1.15f).coerceAtMost(1f)
                            scaleX = s
                            scaleY = s
                            alpha = a
                        }
                        .background(innerGlowBrush, CircleShape)
                )
                Surface(
                    shape = RoundedCornerShape(corner),
                    color = playColor,
                    contentColor = Color(0xFF0F1116),
                    shadowElevation = if (fullDark) 0.dp else if (effectivePlaying) 16.dp else 6.dp,
                    border = if (fullDark) null else playBorder,
                    onClick = {
                        hapticManager.toggle(!effectivePlaying)
                        if (onTogglePlay != null) onTogglePlay() else playbackController?.togglePlayPause() ?: player?.togglePlayPause()
                    },
                    interactionSource = playInteraction,
                    modifier = Modifier
                        .size(playButtonSize)
                        .expressivePressScale(playInteraction, targetScale = 0.92f),
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.isBuffering && overridePlaying == null) {
                            ExpressiveInlineLoadingIndicator(
                                size = if (small) 26.dp else 32.dp,
                                color = Color(0xFF0F1116),
                                strokeWidth = 3.dp,
                            )
                        } else {
                            AnimatedPlayPauseIcon(
                                isPlaying = effectivePlaying,
                                modifier = Modifier.size(playIconSize),
                            )
                        }
                    }
                }
            }

            TransportButton(Icons.Filled.SkipNext, "Next", skipButtonSize, skipIconSize) {
                hapticManager.click()
                if (onNext != null) onNext() else playbackController?.next() ?: player?.next()
            }
            TransportButton(
                icon = if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                label = "Repeat",
                mode = when (state.repeatMode) {
                    Player.REPEAT_MODE_ONE -> "One song"
                    Player.REPEAT_MODE_ALL -> "All songs"
                    else -> "Off"
                },
                selected = state.repeatMode != Player.REPEAT_MODE_OFF,
                accent = ambientColor,
                size = sideButtonSize,
            ) {
                hapticManager.click()
                queueController?.cycleRepeatMode() ?: player?.cycleRepeatMode()
            }
        }
    }
}

@Composable
private fun TransportButton(
    icon: ImageVector,
    label: String,
    size: Dp,
    iconSize: Dp = 21.dp,
    mode: String? = null,
    selected: Boolean = false,
    accent: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val glass = LocalLiquidGlass.current
    val selectedColor = if (selected) lerp(Color.White, accent, 0.35f) else Color.Transparent
    val fill by animateColorAsState(selectedColor, tween(180), label = "Transport selection")
    val ink by animateColorAsState(
        if (selected) Color(0xFF101116) else Color.White.copy(alpha = if (mode == null) 0.96f else 0.78f),
        tween(180), label = "Transport icon",
    )
    LiquidGlassSurface(
        onClick = onClick,
        interactionSource = interaction,
        shape = CircleShape,
        glassModifier = Modifier.liquidGlassChrome(
            shape = CircleShape,
            enabled = glass,
            preset = LiquidGlassPreset.PlayerControls,
            interactionSource = interaction,
        ),
        color = if (glass) Color.Transparent else liquidGlassContainerColor(Color.White.copy(alpha = 0.12f)),
        contentColor = ink,
        border = if (glass) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        modifier = Modifier
            .size(size)
            .semantics { if (mode != null) stateDescription = mode }
            .neonSpecularRim(topHighlightAlpha = 0.32f),
    ) {
        Box(Modifier.fillMaxSize().background(fill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(iconSize))
        }
    }
}
