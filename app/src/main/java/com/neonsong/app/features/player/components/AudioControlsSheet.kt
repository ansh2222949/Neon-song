package com.neonsong.app.features.player.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.neonsong.app.ui.theme.LiquidGlassChip
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import com.neonsong.app.ui.common.NeonGlassSection
import com.neonsong.app.ui.common.NeonPopupCardSheet
import com.neonsong.app.ui.common.StudioToggle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.core.contracts.PlaybackController
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.ui.common.SpatialImmersionPresetSelector
import com.neonsong.app.ui.player.VolumeSlider
import com.neonsong.app.ui.theme.GlassTonalActionButton as GlassTonalButton
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.audio.ui.HrtfHeadScaleSelector
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class StudioTab(val title: String) { Spatial("Spatial"), DJ("Auto DJ"), Playback("Playback") }

private data class StudioSpeedPreset(
    val label: String,
    val speed: Float,
    val pitch: Float,
    val lockVarispeed: Boolean = true,
)

private val StudioSpeedPresetsRow1 = listOf(
    StudioSpeedPreset("Slowed", speed = 0.85f, pitch = 0.85f, lockVarispeed = true),
    StudioSpeedPreset("Deep Slow", speed = 0.75f, pitch = 0.75f, lockVarispeed = true),
    StudioSpeedPreset("Normal", speed = 1.00f, pitch = 1.00f, lockVarispeed = true),
)

private val StudioSpeedPresetsRow2 = listOf(
    StudioSpeedPreset("Nightcore", speed = 1.15f, pitch = 1.15f, lockVarispeed = true),
    StudioSpeedPreset("Sped Up", speed = 1.25f, pitch = 1.25f, lockVarispeed = true),
    StudioSpeedPreset("Vaporwave", speed = 0.80f, pitch = 0.70f, lockVarispeed = false),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioControlsSheet(
    player: MusicPlayer,
    state: MusicPlayerState,
    studioSettings: MiscSettings,
    initialStudioTab: StudioTab,
    playbackController: PlaybackController? = null,
    onDismiss: () -> Unit,
) {
    var tab by rememberSaveable(initialStudioTab) { mutableStateOf(initialStudioTab) }
    val tabStates = rememberSaveableStateHolder()
    val signalPath by player.signalPath.collectAsStateWithLifecycle()
    val isBitPerfect = studioSettings.isBitPerfectEnabled || signalPath.bitPerfect

    NeonPopupCardSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Audio Studio", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                LiquidGlassIconButton(onClick = onDismiss, modifier = Modifier.size(48.dp), shape = CircleShape,
                    contentDescription = "Close") {
                    Icon(Icons.Filled.Close, contentDescription = null)
                }
            }
            PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                StudioTab.entries.forEach { page ->
                    Tab(selected = page == tab, onClick = { tab = page }, text = { Text(page.title) })
                }
            }
            tabStates.SaveableStateProvider(tab.name) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (tab) {
                        StudioTab.Spatial -> {
                            NeonGlassSection(horizontalMargin = 0.dp) {
                                Column(Modifier.padding(horizontal = 16.dp)) {
                                    StudioToggle("3D Spatial Studio", when {
                                        isBitPerfect -> "Paused for bit-perfect playback"
                                        studioSettings.systemEffectsMode && !signalPath.usbExclusiveActive -> "System audio effects control this output"
                                        studioSettings.spatialImmersionEnabled -> studioSettings.spatialImmersionPreset.title
                                        else -> "Place stereo sound around the listener"
                                    }, studioSettings.spatialImmersionEnabled, enabled = !isBitPerfect,
                                        onChange = player::setSpatialImmersionEnabled)
                                }
                            }
                            if (!isBitPerfect) {
                                SpatialImmersionPresetSelector(
                                    selectedPreset = studioSettings.spatialImmersionPreset,
                                    onPresetSelected = player::setSpatialImmersionPreset,
                                    tone = studioSettings.spatialTone,
                                    onToneSelected = player::setSpatialTone,
                                )
                                if (studioSettings.spatialImmersionEnabled) {
                                    HrtfHeadScaleSelector(
                                        headScale = studioSettings.hrtfHeadScale,
                                        separation = studioSettings.vocalInstrumentSeparation,
                                        onHeadScaleChange = player::setHrtfHeadScale,
                                        onSeparationChange = player::setVocalInstrumentSeparation,
                                    )
                                }
                            }
                        }
                        StudioTab.DJ -> AutoDJLiveMonitorCard(state, player, studioSettings)
                        StudioTab.Playback -> {
                            PlaybackStudioControls(player, state, playbackController, isBitPerfect)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackStudioControls(player: MusicPlayer, state: MusicPlayerState, playbackController: PlaybackController?, isBitPerfect: Boolean) {
    val haptics = LocalHapticFeedback.current
    val sectionShape = remember { SquircleShape(20.dp) }
    var isLocked by rememberSaveable {
        mutableStateOf(abs(state.speed - state.pitch) < 0.005f)
    }
    var currentSpeed by remember(state.speed) { mutableFloatStateOf(state.speed) }
    var currentPitch by remember(state.pitch) { mutableFloatStateOf(state.pitch) }

    fun applySpeedAndPitch(speed: Float, pitch: Float) {
        currentSpeed = speed
        currentPitch = pitch
        if (speed == 1.0f && pitch == 1.0f) {
            playbackController?.resetPlaybackParameters() ?: player.resetPlaybackParameters()
        } else {
            playbackController?.setPlaybackParameters(speed, pitch)
                ?: player.setPlaybackParameters(speed, pitch)
        }
    }

    // Volume Section Card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = sectionShape,
                borderWidth = 0.85.dp,
                alphaScale = 1.05f,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "System Volume",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            VolumeSlider(
                isTranslucent = false,
                primaryColor = MaterialTheme.colorScheme.primary,
            )
        }
    }

    // Studio Slowed & Pitch Section Card
    val isPitchActive = (currentSpeed != 1.0f || currentPitch != 1.0f) && !isBitPerfect
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = sectionShape,
                borderWidth = 0.85.dp,
                accentTint = if (isPitchActive) MaterialTheme.colorScheme.primary else Color.Unspecified,
                alphaScale = 1.05f,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Slowed & Pitch Control",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = when {
                            isBitPerfect -> "Turn off Bit-Perfect to adjust playback"
                            isLocked -> "Linked • speed and pitch move together"
                            else -> "Free • change speed or pitch separately"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = isLocked,
                        enabled = !isBitPerfect,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            isLocked = !isLocked
                            if (isLocked) {
                                applySpeedAndPitch(currentSpeed, currentSpeed)
                            }
                        },
                        label = {
                            Text(
                                if (isLocked) "Linked" else "Free",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        },
                        border = null,
                        shape = RoundedCornerShape(16.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            iconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )

                    GlassTonalButton(
                        onClick = {
                            if (!isBitPerfect) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                isLocked = true
                                applySpeedAndPitch(1.0f, 1.0f)
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(32.dp)
                            .graphicsLayer { alpha = if (isBitPerfect) 0.5f else 1f },
                    ) {
                        Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (isBitPerfect) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF00E676).copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.HighQuality,
                            contentDescription = null,
                            tint = Color(0xFF00E676),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Bit-Perfect keeps the original speed and pitch. Turn it off in Audio settings to use these controls.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF00E676),
                        )
                    }
                }
            }

            // Speed Slider
            Column(
                modifier = Modifier.graphicsLayer { alpha = if (isBitPerfect) 0.5f else 1f },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Playback Speed",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Surface(
                        shape = SquircleShape(9.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = "${String.format(Locale.US, "%.2f", currentSpeed)}x",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Slider(
                    value = currentSpeed,
                    enabled = !isBitPerfect,
                    onValueChange = { value ->
                        val rounded = ((value * 100).roundToInt() / 100f).coerceIn(0.50f, 1.50f)
                        if (rounded != currentSpeed) {
                            currentSpeed = rounded
                            if (isLocked) currentPitch = rounded
                        }
                    },
                    onValueChangeFinished = { applySpeedAndPitch(currentSpeed, currentPitch) },
                    valueRange = 0.50f..1.50f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Pitch Slider
            Column(
                modifier = Modifier.graphicsLayer { alpha = if (isBitPerfect) 0.5f else 1f },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Audio Pitch (Tone)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Surface(
                        shape = SquircleShape(9.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = "${String.format(Locale.US, "%.2f", currentPitch)}x",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Slider(
                    value = currentPitch,
                    enabled = !isBitPerfect,
                    onValueChange = { value ->
                        val rounded = ((value * 100).roundToInt() / 100f).coerceIn(0.50f, 1.50f)
                        if (rounded != currentPitch) {
                            currentPitch = rounded
                            if (isLocked) currentSpeed = rounded
                        }
                    },
                    onValueChangeFinished = { applySpeedAndPitch(currentSpeed, currentPitch) },
                    valueRange = 0.50f..1.50f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.secondary,
                        activeTrackColor = MaterialTheme.colorScheme.secondary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Quick Presets
            Text(
                text = "Studio Presets",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            listOf(StudioSpeedPresetsRow1, StudioSpeedPresetsRow2).forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowPresets.forEach { preset ->
                        val isPresetActive = abs(currentSpeed - preset.speed) < 0.005f &&
                            abs(currentPitch - preset.pitch) < 0.005f

                        LiquidGlassChip(
                            selected = isPresetActive,
                            enabled = !isBitPerfect,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                isLocked = preset.lockVarispeed
                                applySpeedAndPitch(preset.speed, preset.pitch)
                            },
                            shape = CircleShape,
                            accentTint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                            label = {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isPresetActive) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isPresetActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}
