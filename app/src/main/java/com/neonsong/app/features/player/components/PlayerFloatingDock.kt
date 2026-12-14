package com.neonsong.app.features.player.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.R
import com.neonsong.app.core.contracts.PlaybackController
import com.neonsong.app.features.player.domain.FullPlayerTab
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.spatialIndicatorLabel
import com.neonsong.app.ui.common.ArtworkPaletteCache
import com.neonsong.app.ui.theme.Backdrop
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.LiquidGlassSurface
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassContainerColor
import com.neonsong.app.ui.theme.neonSpecularRim
import com.neonsong.app.util.LocalHapticManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun PlayerModeButton(
    active: Boolean,
    description: String,
    icon: ImageVector,
    onClick: () -> Unit,
    background: Color,
    foreground: Color,
    iconSize: Dp,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val songAccent = ArtworkPaletteCache.activeSongPalette.value?.primary ?: MaterialTheme.colorScheme.primary
    val container by animateColorAsState(
        if (active) songAccent.copy(alpha = 0.26f)
        else liquidGlassContainerColor(background),
        tween(200),
        label = "modeContainer",
    )
    val content by animateColorAsState(
        if (active) Color.White else foreground,
        tween(200),
        label = "modeContent",
    )
    LiquidGlassSurface(
        glassModifier = Modifier.liquidGlassChrome(
            CircleShape,
            LocalLiquidGlass.current,
            LiquidGlassPreset.PlayerControls,
            interactionSource = interaction,
            accentTint = if (active) songAccent else Color.Unspecified,
        ),
        onClick = onClick,
        shape = CircleShape,
        color = container,
        contentColor = content,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        interactionSource = interaction,
        modifier = modifier
            .neonSpecularRim(
                topHighlightAlpha = if (active) 0.52f else 0.34f,
                accentGlow = if (active) songAccent else Color.Transparent,
            )
            .semantics {
                selected = active
                stateDescription = description
            },
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, description, Modifier.size(iconSize))
        }
    }
}

@Composable
fun PlayerFloatingDock(
    state: MusicPlayerState,
    player: MusicPlayer,
    playbackController: PlaybackController? = null,
    currentTab: FullPlayerTab,
    onTabChange: (FullPlayerTab) -> Unit,
    isVideoMode: Boolean,
    hasVideo: Boolean,
    onToggleVideo: () -> Unit,
    onOpenSignalPath: () -> Unit,
    onOpenAudioControls: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    backdrop: Backdrop? = null,
) {
    val bitPerfect by remember(player) { player.signalPath.map { it.bitPerfect }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialValue = player.signalPath.value.bitPerfect)
    val colors = MaterialTheme.colorScheme
    val glass = LocalLiquidGlass.current
    val accent = ArtworkPaletteCache.activeSongPalette.value?.primary ?: colors.primary
    val lyricsOpen = currentTab == FullPlayerTab.LYRICS
    val queueOpen = currentTab == FullPlayerTab.QUEUE
    val count = state.queue.size
    val minutes = state.sleepTimerRemainingMs?.takeIf { it > 0L }?.let { ((it - 1L) / 60_000L + 1L).toInt() }
    val badge = remember(state.audioCodec, state.isLossless, state.bitDepth, state.samplingRateKHz, bitPerfect) {
        val codec = state.audioCodec?.lowercase().orEmpty()
        val spatial = spatialIndicatorLabel(state.audioCodec)
        when {
            spatial != null -> spatial
            bitPerfect -> "DIRECT"
            state.isLossless && ((state.bitDepth ?: 0) > 16 || (state.samplingRateKHz ?: 0.0) > 48.0) -> "HI-RES"
            "alac" in codec -> "ALAC"
            state.isLossless || "flac" in codec -> "FLAC"
            "opus" in codec -> "OPUS"
            "aac" in codec || "mp4a" in codec -> "AAC"
            "vorbis" in codec || "ogg" in codec -> "OGG"
            "mp3" in codec || "mpeg" in codec -> "MP3"
            "wav" in codec || "pcm" in codec -> "PCM"
            else -> codec.substringAfter('/').substringBefore(';').substringBefore('.').take(6).uppercase().ifBlank { "HQ" }
        }
    }

    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BoxWithConstraints(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .shadow(if (glass) 6.dp else 2.dp, CircleShape)
                .clip(CircleShape)
                .then(
                    if (glass) {
                        Modifier
                            .background(colors.surface.copy(alpha = if (backdrop == null) 0.30f else 0.12f))
                            .liquidGlassChrome(
                                shape = CircleShape,
                                preset = LiquidGlassPreset.BottomNavigation,
                                backdrop = backdrop,
                                accentTint = accent,
                                borderWidth = 1.2.dp,
                            )
                    } else {
                        Modifier
                            .background(colors.surfaceContainerHigh)
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.55f), CircleShape)
                    },
                )
                .padding(horizontal = if (compact) 4.dp else 6.dp, vertical = if (compact) 2.dp else 3.dp),
        ) {
            val iconSize = if (compact) 22.dp else 24.dp
            Row(
                modifier = if (maxWidth < 240.dp) {
                    Modifier.horizontalScroll(rememberScrollState()).width(240.dp)
                } else Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val slot = Modifier.weight(1f).height(if (compact) 48.dp else 52.dp)
                DockAction(
                    modifier = slot,
                    icon = Icons.Rounded.Lyrics,
                    iconSize = iconSize,
                    label = stringResource(R.string.player_dock_lyrics),
                    selected = lyricsOpen,
                    accent = accent,
                    onClick = { onTabChange(if (lyricsOpen) FullPlayerTab.NOW_PLAYING else FullPlayerTab.LYRICS) },
                )
                DockAction(
                    modifier = slot,
                    icon = Icons.Rounded.OndemandVideo,
                    iconSize = iconSize,
                    label = stringResource(R.string.settings_music_video),
                    selected = isVideoMode,
                    enabled = hasVideo || isVideoMode,
                    accent = accent,
                    onClick = onToggleVideo,
                )
                DockAction(
                    modifier = slot,
                    icon = Icons.Rounded.GraphicEq,
                    iconSize = iconSize,
                    label = stringResource(R.string.signal_title),
                    value = badge,
                    spokenValue = badge,
                    qualityBadge = true,
                    accent = accent,
                    onClick = onOpenSignalPath,
                    onLongClick = onOpenAudioControls,
                )
                DockAction(
                    modifier = slot,
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    iconSize = iconSize,
                    label = stringResource(R.string.player_dock_queue),
                    value = if (count > 99) "99+" else count.takeIf { it > 0 }?.toString(),
                    spokenValue = pluralStringResource(R.plurals.player_dock_queue_count, count, count),
                    selected = queueOpen,
                    accent = accent,
                    onClick = { onTabChange(if (queueOpen) FullPlayerTab.NOW_PLAYING else FullPlayerTab.QUEUE) },
                )
                DockAction(
                    modifier = slot,
                    icon = Icons.Rounded.Timer,
                    iconSize = iconSize,
                    label = stringResource(R.string.player_dock_timer),
                    value = minutes?.let { stringResource(R.string.player_dock_minutes_short, it) },
                    spokenValue = minutes?.let { pluralStringResource(R.plurals.player_dock_time_remaining, it, it) }
                        ?: stringResource(R.string.player_dock_timer_off),
                    selected = minutes != null,
                    accent = accent,
                    onClick = { playbackController?.cycleSleepTimer() ?: player.cycleSleepTimer() },
                )
            }
        }
    }
}

@Composable
private fun DockAction(
    modifier: Modifier,
    icon: ImageVector,
    iconSize: Dp,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
    selected: Boolean? = null,
    value: String? = null,
    spokenValue: String? = null,
    qualityBadge: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHapticManager.current
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) 0.93f else 1f, spring(stiffness = 620f), label = "dockPress")
    val ink = MaterialTheme.colorScheme.onSurface
    val tint by animateColorAsState(
        when {
            !enabled -> ink.copy(alpha = 0.38f)
            selected == true || qualityBadge -> lerp(ink, accent, 0.24f)
            else -> ink.copy(alpha = 0.88f)
        },
        tween(150), label = "dockInk",
    )
    val fill by animateColorAsState(
        when {
            selected == true -> accent.copy(alpha = 0.22f)
            qualityBadge -> ink.copy(alpha = if (LocalLiquidGlass.current) 0.10f else 0.07f)
            else -> Color.Transparent
        },
        tween(150), label = "dockFill",
    )
    val valueStyle = MaterialTheme.typography.labelSmall.copy(
        fontWeight = if (qualityBadge) FontWeight.Bold else FontWeight.Medium,
        letterSpacing = if (qualityBadge) 0.55.sp else 0.sp,
    )
    val longClickLabel = if (onLongClick != null) stringResource(R.string.player_dock_audio_controls) else null

    BoxWithConstraints(
        modifier
            .semantics {
                contentDescription = label
                if (selected != null) this.selected = selected
                if (spokenValue != null) stateDescription = spokenValue
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                enabled = enabled,
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick,
                onClick = {
                    haptics.click()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Keep the touch target fixed as the inner mark compresses or the readout changes.
        val shape = if (qualityBadge) RoundedCornerShape(8.dp) else CircleShape
        val inset = if (qualityBadge) 6.dp else 2.dp
        val showValue = if (value != null) {
            val measured = rememberTextMeasurer().measure(value, valueStyle, maxLines = 1, softWrap = false)
            val textWidth = with(LocalDensity.current) { measured.size.width.toDp() }
            val iconWidth = if (qualityBadge) 0.dp else iconSize + 3.dp
            textWidth + iconWidth + inset * 2 <= maxWidth
        } else false
        Row(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
                .then(if (qualityBadge) Modifier else Modifier.fillMaxWidth().height(38.dp))
                .clip(shape)
                .background(fill)
                .then(if (qualityBadge) Modifier.border(1.dp, tint.copy(alpha = 0.22f), shape) else Modifier)
                .indication(interaction, ripple(color = tint))
                .padding(horizontal = inset, vertical = if (qualityBadge) 4.dp else 0.dp)
                .clearAndSetSemantics { },
            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!qualityBadge || !showValue) Icon(icon, null, Modifier.size(iconSize), tint = tint)
            if (showValue && value != null) Text(value, color = tint, style = valueStyle, maxLines = 1, softWrap = false)
        }
    }
}
