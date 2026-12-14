package com.neonsong.app.features.player.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.res.stringResource
import androidx.media3.common.Player
import com.neonsong.app.R
import com.neonsong.app.data.local.AutoMixPreset
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.ui.common.MixCurveSelector
import com.neonsong.app.ui.common.NeonGlassSection
import com.neonsong.app.ui.common.StudioChoices
import com.neonsong.app.ui.common.StudioToggle
import com.neonsong.app.ui.player.AutoMixDurationControl
import com.neonsong.app.ui.player.AutoMixGraph
import com.neonsong.app.playback.AutoMixState
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.SignalPathReport
import com.neonsong.app.playback.formatSampleRateKHz
import com.neonsong.app.playback.isSpatialAudioCodec
import com.neonsong.app.ui.common.ExpressiveMotion

@Composable
fun AudiophileHeroBadge(
    state: MusicPlayerState,
    signalPath: SignalPathReport,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val isSpatial = remember(state.audioCodec) { isSpatialAudioCodec(state.audioCodec) }
    val isLossless = state.isLossless
    val isHiRes = isLossless && ((state.bitDepth ?: 16) > 16 || (state.samplingRateKHz ?: 44.1) > 48.0)

    val badgeLabel = remember(state.audioCodec, state.bitrateKbps, state.samplingRateKHz, state.bitDepth, isSpatial, isLossless, isHiRes) {
        when {
            isSpatial -> "Dolby Atmos"
            isHiRes -> "Hi-Res Lossless • ${state.bitDepth ?: 24}-bit / ${formatSampleRateKHz(state.samplingRateKHz ?: 96.0)}kHz"
            isLossless -> "Lossless • ${state.bitDepth ?: 16}-bit / ${formatSampleRateKHz(state.samplingRateKHz ?: 44.1)}kHz"
            else -> buildString {
                append(state.audioCodec?.takeIf(String::isNotBlank) ?: "Audio")
                state.bitrateKbps?.let { append(" • $it kbps") }
            }
        }
    }

    val badgeColor = when {
        isSpatial -> Color(0xFF7C4DFF)
        signalPath.bitPerfect -> Color(0xFF00E676)
        isHiRes -> Color(0xFF69F0AE)
        isLossless -> Color(0xFFB2FF59)
        else -> Color.White.copy(alpha = 0.72f)
    }

    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1.0f,
        animationSpec = ExpressiveMotion.appleTactileSpring(),
        label = "badgeScale",
    )

    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        interactionSource = interaction,
        shape = CircleShape,
        color = badgeColor.copy(alpha = 0.13f),
        border = BorderStroke(0.75.dp, badgeColor.copy(alpha = 0.36f)),
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (signalPath.bitPerfect) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF00E676)),
                )
            } else {
                Icon(
                    when {
                        isSpatial -> Icons.Filled.SurroundSound
                        isLossless -> Icons.Filled.HighQuality
                        else -> Icons.Filled.MusicNote
                    },
                    contentDescription = null,
                    tint = badgeColor,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = badgeLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp,
                ),
                color = badgeColor,
            )
            if (signalPath.bitPerfect) {
                Text(
                    text = "• Bit-Perfect",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = Color(0xFF00E676),
                )
            }
        }
    }
}

@Composable
fun AutoDJLiveMonitorCard(state: MusicPlayerState, player: MusicPlayer, settings: MiscSettings) {
    val isBlending = state.autoMixState == AutoMixState.FADING_AUTO || state.autoMixState == AutoMixState.FADING_FAST
    val repeatOne = state.repeatMode == Player.REPEAT_MODE_ONE
    val mixingAvailable = !settings.isBitPerfectEnabled && !repeatOne
    val preview = state.autoMixPreview
        NeonGlassSection(horizontalMargin = 0.dp) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preview == null || !state.isAutoMixEnabled || !mixingAvailable) {
                val next = if (state.currentIndex >= 0 && !state.shuffleEnabled && !repeatOne)
                    state.queue.getOrNull(state.currentIndex + 1) else null
                state.current?.let { track ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayerArtwork(track, Modifier.size(56.dp), corner = 14.dp, decodeSizePx = 180)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(if (state.isPlaying) "Now playing" else "Current track",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(track.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(next?.let { "Up next · ${it.title}" } ?: track.artist,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (state.isAutoMixEnabled && mixingAvailable) {
                    if (preview != null) {
                        AutoMixGraph(
                            player = player,
                            mix = preview,
                            keyPair = state.autoMixKeyPair,
                            vocalSafe = state.autoMixVocalSafe,
                        )
                    } else {
                        Text(when (state.autoMixState) {
                            AutoMixState.ANALYZING -> "Listening for the beat"
                            AutoMixState.PREBUFFERING_DECK_B -> "Preparing the next track"
                            AutoMixState.MONITORING_OUTRO -> "Waiting for the outro"
                            AutoMixState.FADING_AUTO, AutoMixState.FADING_FAST -> "Mix in progress"
                            else -> state.autoMixPlanLabel ?: stringResource(R.string.auto_mix_waiting)
                        }, style = MaterialTheme.typography.bodyMedium)
                    }
                    val hasNext = state.queue.size > 1 && (state.currentIndex in 0 until state.queue.lastIndex ||
                        state.shuffleEnabled || state.repeatMode == Player.REPEAT_MODE_ALL)
                    if (state.manualMixPending && !isBlending) {
                        Button(onClick = player::cancelPendingMix, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.auto_mix_cancel))
                        }
                    } else if (hasNext && !isBlending) {
                        Button(onClick = player::triggerManualMix, enabled = state.isPlaying,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.auto_mix_now))
                        }
                    }
            }
        }
    }
    NeonGlassSection(horizontalMargin = 0.dp) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioToggle("Auto DJ queue", state.autoDJStatus.takeIf { state.isAutoDJActive }
                ?: "Prepare upcoming tracks and refill the queue", state.isAutoDJActive, onChange = player::setAutoDJEnabled)
            HorizontalDivider()
            StudioToggle("Automix", when {
                settings.isBitPerfectEnabled -> "Paused for bit-perfect playback"
                repeatOne -> "Paused while repeating one track"
                isBlending -> "Blending into the next track"
                else -> "Blend the outgoing and incoming tracks"
            }, state.isAutoMixEnabled, enabled = !settings.isBitPerfectEnabled, onChange = player::setAutomixEnabled)
            if (state.isAutoMixEnabled && mixingAvailable) {
                val duration = settings.autoMixDurationSeconds
                MixPresetChoices(settings, !isBlending && !state.manualMixPending, player::applyAutoMixPreset)
                StudioToggle("Song-adaptive mixing", "Use tempo, phrasing and vocal timing when available",
                    settings.automixAdaptiveMode, onChange = player::setAutomixAdaptiveMode)
                StudioToggle(stringResource(R.string.auto_mix_recovery),
                    stringResource(if (state.isMixRecovering) R.string.auto_mix_recovering else R.string.auto_mix_recovery_hint),
                    settings.automixRecovery, onChange = player::setAutomixRecovery)
                AutoMixDurationControl(player, duration)
                if (duration == null && !settings.automixAdaptiveMode) {
                    StudioChoices("Phrase length", listOf(8, 16), state.autoMixBars, { "$it bars" }, player::setAutomixBars)
                }
                if (!settings.automixAdaptiveMode) MixCurveSelector(settings.automixCurveType, player::setAutomixCurveType)
            }
        }
    }
}

@Composable
private fun MixPresetChoices(settings: MiscSettings, enabled: Boolean, onSelect: (AutoMixPreset) -> Unit) {
    val adaptive = stringResource(R.string.auto_mix_preset_adaptive)
    val random = stringResource(R.string.auto_mix_preset_random)
    val smooth = stringResource(R.string.auto_mix_preset_smooth)
    val club = stringResource(R.string.auto_mix_preset_club)
    val drop = stringResource(R.string.auto_mix_preset_drop)
    val seconds = stringResource(R.string.auto_mix_preset_seconds)
    val selected = AutoMixPreset.entries.firstOrNull { it.matches(settings) }
    StudioChoices(
        title = stringResource(if (selected == null) R.string.auto_mix_presets_custom else R.string.auto_mix_presets),
        choices = AutoMixPreset.entries,
        selected = selected,
        label = { preset ->
            val name = when (preset) {
                AutoMixPreset.ADAPTIVE -> adaptive
                AutoMixPreset.RANDOM -> random
                AutoMixPreset.SMOOTH -> smooth
                AutoMixPreset.CLUB -> club
                AutoMixPreset.DROP -> drop
            }
            preset.seconds?.let { "$name · $it$seconds" } ?: name
        },
        onSelect = onSelect,
        enabled = enabled,
    )
    if (selected == AutoMixPreset.RANDOM) {
        Text(
            stringResource(R.string.auto_mix_random_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
