package com.neonsong.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.R
import com.neonsong.app.features.settings.AudioCodecSnapshot
import com.neonsong.app.features.settings.SettingsBrandBadge
import com.neonsong.app.features.settings.SettingsBrandLogo
import com.neonsong.app.features.settings.SettingsLivePreviewCard
import com.neonsong.app.features.settings.audio.AutomixBarsRow
import com.neonsong.app.features.settings.audio.ClarityPresetDialog
import com.neonsong.app.features.settings.audio.CrossfadeDurationRow
import com.neonsong.app.features.settings.audio.EqualizerSheet
import com.neonsong.app.features.settings.audio.LoudnessModeDialog
import com.neonsong.app.playback.ClarityPresets
import com.neonsong.app.playback.LoudnessMode
import com.neonsong.app.ui.common.ConnectedButtonGroup
import com.neonsong.app.ui.common.ConnectedButtonItem
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.GroupPosition
import com.neonsong.app.ui.common.MixCurveSelector
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.common.SpatialImmersionPresetSelector
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.util.BatteryOptimizationHelper
import com.neonsong.app.util.LocalHapticManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun WorkerEndpointDialog(initialUrl: String, onSave: (String?) -> Unit, onDismiss: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf(initialUrl) }
    val url = draft.trim()
    val valid = url.isEmpty() || url.toHttpUrlOrNull() != null
    com.neonsong.app.ui.common.GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Worker Endpoint") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter your Worker URL, or leave it blank to use the on-device engine.")
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text("Worker URL") },
                    isError = !valid,
                    supportingText = if (valid) null else ({ Text("Enter a complete HTTP or HTTPS URL") }),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onSave(url.takeIf { it.isNotEmpty() }) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

internal fun LazyListScope.settingsAudioItems(
    viewModel: SettingsViewModel,
    misc: com.neonsong.app.data.local.MiscSettings,
    highlightedSettingId: String?,
    isBatteryOptimizationIgnored: Boolean,
    context: android.content.Context,
    onOpenAudioQuality: () -> Unit,
    onOpenWorkerEndpoint: () -> Unit,
    onOpenLoudnessDialog: () -> Unit,
    onOpenEqSheet: () -> Unit,
    onOpenClarityPresetDialog: () -> Unit,
    onOpenAutoEq: () -> Unit,
) {
    item(key = "audio_gateway_section", contentType = "settings_group") {
        SettingsGlassSection(title = "Audio Gateway", edgeToEdge = true) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleCard(
                    icon = Icons.Filled.Public,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    iconContent = { SettingsBrandBadge(SettingsBrandLogo.NEON_GATEWAY) },
                    title = "Neon Audio Gateway",
                    subtitle = if (misc.neonGatewayEnabled) {
                        val sourceMode = if (misc.neonGatewayCustomUrl.isBlank()) "Built-in engine" else "Custom Worker"
                        "Primary ${misc.neonGatewayQuality} kbps AAC • $sourceMode"
                    } else {
                        "Off • Using standard streaming sources"
                    },
                    checked = misc.neonGatewayEnabled,
                    onCheckedChange = viewModel::setNeonGatewayEnabled,
                    position = if (misc.neonGatewayEnabled) GroupPosition.TOP else GroupPosition.SINGLE,
                    isHighlighted = (highlightedSettingId == "audio.neon_gateway"),
                )
                AnimatedVisibility(
                    visible = misc.neonGatewayEnabled,
                    enter = fadeIn(tween(200)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                    exit = fadeOut(tween(160)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Gateway Stream Bitrate",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            val options = listOf(320 to "320k Master", 160 to "160k High", 96 to "96k Saver")
                            ConnectedButtonGroup(
                                items = options.map { ConnectedButtonItem(it.second) },
                                selectedIndex = options.indexOfFirst { it.first == misc.neonGatewayQuality }.coerceAtLeast(0),
                                onSelect = { idx ->
                                    viewModel.setNeonGatewayQuality(options[idx].first)
                                },
                            )
                        }
                        SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
                        SettingsActionCard(
                            icon = Icons.Filled.Link,
                            iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                            title = "Worker Endpoint",
                            subtitle = misc.neonGatewayCustomUrl.ifBlank { "Using built-in on-device engine (zero server)" },
                            trailingValue = if (misc.neonGatewayCustomUrl.isBlank()) "Built-in" else "Custom",
                            onClick = onOpenWorkerEndpoint,
                            position = GroupPosition.MIDDLE,
                        )
                        SettingsActionCard(
                            icon = Icons.Filled.Speed,
                            iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                            title = "Test Gateway Connection",
                            subtitle = "Verify 320 kbps stream resolution",
                            onClick = viewModel::testNeonGateway,
                            position = GroupPosition.BOTTOM,
                        )
                    }
                }
            }
        }
    }

    item(key = "audio_streaming_section", contentType = "settings_group") {
        SettingsGlassSection(title = stringResource(R.string.settings_section_audio), edgeToEdge = true) {
            val currentTier = AppleAudioQualityTier.fromQualityId(misc.wifiStreamingQuality)
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsActionCard(
                    icon = Icons.Filled.HighQuality,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = "Audio Quality",
                    subtitle = if (misc.preferLosslessStreaming) "Lossless streaming enabled" else "High Quality AAC / MP3",
                    trailingValue = if (misc.preferLosslessStreaming) currentTier.title else "Standard",
                    onClick = { onOpenAudioQuality() },
                    position = GroupPosition.TOP,
                    isHighlighted = (highlightedSettingId == "audio.streaming_quality" || highlightedSettingId == "audio.quality"),
                )
                SettingsToggleCard(
                    icon = Icons.Filled.Tune,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = stringResource(R.string.settings_bit_perfect),
                    subtitle = if (misc.isBitPerfectEnabled) stringResource(R.string.settings_bit_perfect_on_detail) else stringResource(R.string.settings_bit_perfect_off_detail),
                    checked = misc.isBitPerfectEnabled,
                    onCheckedChange = viewModel::setBitPerfectEnabled,
                    position = GroupPosition.MIDDLE,
                    isHighlighted = (highlightedSettingId == "audio.bit_perfect"),
                )
                SettingsToggleCard(
                    icon = Icons.Filled.GraphicEq,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = stringResource(R.string.settings_crossfade),
                    subtitle = when {
                        misc.automixEnabled -> "Disabled while Automix is active"
                        misc.crossfadeEnabled && misc.isBitPerfectEnabled -> "Paused while Bit-Perfect is enabled"
                        misc.crossfadeEnabled -> "${misc.crossfadeSeconds}s transition blend"
                        else -> "Blend track endings smoothly"
                    },
                    checked = misc.crossfadeEnabled,
                    onCheckedChange = viewModel::setCrossfadeEnabled,
                    position = GroupPosition.MIDDLE,
                    isHighlighted = (highlightedSettingId == "audio.crossfade"),
                )
                AnimatedVisibility(
                    visible = misc.crossfadeEnabled,
                    enter = fadeIn(tween(200)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                    exit = fadeOut(tween(160)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
                ) {
                    CrossfadeDurationRow(
                        seconds = misc.crossfadeSeconds,
                        onSecondsChange = viewModel::setCrossfadeSeconds,
                        position = com.neonsong.app.core.designsystem.components.GroupPosition.MIDDLE,
                        isHighlighted = (highlightedSettingId == "audio.crossfade_duration"),
                    )
                }
                SettingsToggleCard(
                    icon = Icons.Filled.NotificationsActive,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = "Legacy playback sharing",
                    subtitle = "Let other apps, including KWGT and Tasker, read song details and playback position",
                    checked = misc.shareLegacyPlayback,
                    onCheckedChange = viewModel::setShareLegacyPlayback,
                    position = GroupPosition.MIDDLE,
                    isHighlighted = (highlightedSettingId == "audio.legacy_sharing"),
                )
                SettingsToggleCard(
                    icon = Icons.Filled.Lyrics,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = stringResource(R.string.settings_download_lyrics),
                    subtitle = if (misc.downloadLyrics) "Save .lrc files with downloads" else "Audio only for downloads",
                    checked = misc.downloadLyrics,
                    onCheckedChange = viewModel::setDownloadLyrics,
                    position = if (!isBatteryOptimizationIgnored) GroupPosition.MIDDLE else GroupPosition.BOTTOM,
                    isHighlighted = (highlightedSettingId == "audio.download_lyrics"),
                )
                if (!isBatteryOptimizationIgnored) {
                    SettingsActionCard(
                        icon = Icons.Filled.Bolt,
                        iconContainer = MaterialTheme.colorScheme.errorContainer,
                        iconTint = MaterialTheme.colorScheme.onErrorContainer,
                        title = stringResource(R.string.settings_battery_title),
                        subtitle = "Exempt background playback from sleep limits",
                        onClick = { BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context) },
                        position = GroupPosition.BOTTOM,
                        isHighlighted = (highlightedSettingId == "audio.battery_optimization"),
                    )
                }
            }
        }
    }

    item(key = "audio_output_section", contentType = "settings_group") {
        SettingsAudioOutputSection(
            viewModel = viewModel,
            misc = misc,
            highlightedSettingId = highlightedSettingId,
            onOpenLoudnessDialog = onOpenLoudnessDialog,
            onOpenEqSheet = onOpenEqSheet,
            onOpenClarityPresetDialog = onOpenClarityPresetDialog,
            onOpenAutoEq = onOpenAutoEq,
        )
    }

    item(key = "audio_dsp_section", contentType = "settings_group") {
        SettingsGlassSection(title = "Audiophile DSP", edgeToEdge = true) {
            val activeHapticMode = com.neonsong.app.playback.HapticMode.fromId(misc.musicHapticsMode)
            val activeHapticIntensity = com.neonsong.app.playback.HapticIntensity.fromId(misc.musicHapticsIntensity)

            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleCard(
                    icon = Icons.Filled.Headphones,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = "Bluetooth True-Peak Headroom",
                    subtitle = if (misc.bluetoothHeadroomEnabled) "-1.2 dBFS margin on Bluetooth" else "0.0 dBFS unity output",
                    checked = misc.bluetoothHeadroomEnabled,
                    onCheckedChange = viewModel::setBluetoothHeadroomEnabled,
                    position = GroupPosition.TOP,
                    isHighlighted = (highlightedSettingId == "audio.bluetooth_headroom"),
                )
                SettingsToggleCard(
                    icon = Icons.Filled.Headphones,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = "Bauer Crossfeed",
                    subtitle = if (misc.bauerCrossfeedEnabled) "Natural headphone speaker image" else "Original stereo image",
                    checked = misc.bauerCrossfeedEnabled,
                    onCheckedChange = viewModel::setBauerCrossfeedEnabled,
                    position = GroupPosition.MIDDLE,
                )
                SettingsToggleCard(
                    icon = Icons.Filled.Bolt,
                    iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = "Analog Tube Warmth",
                    subtitle = if (misc.analogTubeWarmthEnabled) "Subtle harmonic warmth" else "Transparent output",
                    checked = misc.analogTubeWarmthEnabled,
                    onCheckedChange = viewModel::setAnalogTubeWarmthEnabled,
                    position = GroupPosition.MIDDLE,
                )
                SettingsToggleCard(
                    icon = Icons.Filled.Waves,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = "Mono Bass (<130 Hz)",
                    subtitle = if (misc.monoBassEnabled) "Centered low frequencies" else "Full stereo bass",
                    checked = misc.monoBassEnabled,
                    onCheckedChange = viewModel::setMonoBassEnabled,
                    position = GroupPosition.MIDDLE,
                )
                SettingsToggleCard(
                    icon = Icons.Filled.NotificationsActive,
                    iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = "Music Haptics",
                    subtitle = if (misc.musicHapticsEnabled) "${activeHapticMode.label} • ${activeHapticIntensity.label}" else "Tactile beats disabled",
                    checked = misc.musicHapticsEnabled,
                    onCheckedChange = viewModel::setMusicHapticsEnabled,
                    position = GroupPosition.MIDDLE,
                )
                AnimatedVisibility(
                    visible = misc.musicHapticsEnabled,
                    enter = fadeIn(tween(200)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                    exit = fadeOut(tween(160)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        MusicHapticsConfigRow(
                            selectedMode = activeHapticMode,
                            selectedIntensity = activeHapticIntensity,
                            onSelectMode = { viewModel.setMusicHapticsMode(it.id) },
                            onSelectIntensity = { viewModel.setMusicHapticsIntensity(it.id) },
                        )
                        SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
                    }
                }
                SettingsToggleCard(
                    icon = Icons.Filled.Tune,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = "Smart Device Profile",
                    subtitle = if (misc.smartRouteAutoSwitchEnabled) "Auto-switches Clarity & EQ per device" else "Manual output profile",
                    checked = misc.smartRouteAutoSwitchEnabled,
                    onCheckedChange = viewModel::setSmartRouteAutoSwitchEnabled,
                    position = GroupPosition.BOTTOM,
                )
            }
        }
    }

    item(key = "audio_spatial_section", contentType = "settings_group") {
        SettingsGlassSection(title = "Spatial Studio", edgeToEdge = true) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleCard(
                    icon = Icons.Filled.GraphicEq,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = "3D Spatial Studio",
                    isHighlighted = highlightedSettingId == "audio.spatial_studio",
                    subtitle = when {
                        misc.isBitPerfectEnabled && misc.spatialImmersionEnabled -> "Paused for bit-perfect playback"
                        misc.spatialImmersionEnabled -> "${misc.spatialImmersionPreset.title} • ${misc.spatialTone.title}"
                        else -> "Standard stereo playback"
                    },
                    checked = misc.spatialImmersionEnabled,
                    onCheckedChange = viewModel::setSpatialImmersionEnabled,
                    position = if (misc.spatialImmersionEnabled) GroupPosition.TOP else GroupPosition.SINGLE,
                )
                AnimatedVisibility(
                    visible = misc.spatialImmersionEnabled,
                    enter = fadeIn(tween(220)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                    exit = fadeOut(tween(170)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
                ) {
                    SpatialImmersionPresetSelector(
                        selectedPreset = misc.spatialImmersionPreset,
                        onPresetSelected = viewModel::setSpatialImmersionPreset,
                        tone = misc.spatialTone,
                        onToneSelected = viewModel::setSpatialTone,
                        wrappedInCard = false,
                    )
                }
            }
        }
    }

    item(key = "audio_dj_section", contentType = "settings_group") {
        SettingsGlassSection(title = "Auto DJ & Automix", edgeToEdge = true) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleCard(
                    icon = Icons.Filled.AutoAwesome,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = "Auto DJ",
                    subtitle = if (misc.autoDJEnabled) "Replenishes queue automatically" else "Manual queue control",
                    checked = misc.autoDJEnabled,
                    onCheckedChange = viewModel::setAutoDJEnabled,
                    position = GroupPosition.TOP,
                    isHighlighted = (highlightedSettingId == "audio.autodj"),
                )
                SettingsToggleCard(
                    icon = Icons.Filled.AutoAwesome,
                    iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = "Automix",
                    subtitle = when {
                        misc.automixEnabled && misc.isBitPerfectEnabled -> "Paused for bit-perfect playback"
                        misc.automixEnabled && misc.automixAdaptiveMode -> "Adaptive per-track transition"
                        else -> "Beatmatched transition blending"
                    },
                    checked = misc.automixEnabled,
                    onCheckedChange = viewModel::setAutomixEnabled,
                    position = if (misc.automixEnabled) GroupPosition.MIDDLE else GroupPosition.BOTTOM,
                    isHighlighted = (highlightedSettingId == "audio.automix"),
                )
                AnimatedVisibility(
                    visible = misc.automixEnabled,
                    enter = fadeIn(tween(220)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                    exit = fadeOut(tween(170)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        AutomixBarsRow(
                            bars = misc.automixBars,
                            onBarsChange = viewModel::setAutomixBars,
                            position = com.neonsong.app.core.designsystem.components.GroupPosition.MIDDLE,
                            isHighlighted = (highlightedSettingId == "audio.automix_bars"),
                        )
                        SettingsToggleCard(
                            icon = Icons.Filled.AutoAwesome,
                            iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                            title = "Song-adaptive mixing",
                            subtitle = if (misc.automixAdaptiveMode) "Adapts transition per track pair" else "Uses fixed bar count and curve",
                            checked = misc.automixAdaptiveMode,
                            onCheckedChange = viewModel::setAutomixAdaptiveMode,
                            position = if (!misc.automixAdaptiveMode) GroupPosition.MIDDLE else GroupPosition.BOTTOM,
                        )
                        AnimatedVisibility(
                            visible = !misc.automixAdaptiveMode,
                            enter = fadeIn(tween(200)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                            exit = fadeOut(tween(160)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                MixCurveSelector(misc.automixCurveType, viewModel::setAutomixCurveType)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsAudioDialogsAndSheets(
    viewModel: SettingsViewModel,
    misc: com.neonsong.app.data.local.MiscSettings,
    showEqSheet: Boolean,
    onDismissEqSheet: () -> Unit,
    onOpenAutoEqFromEq: () -> Unit,
    showAutoEq: Boolean,
    onDismissAutoEq: () -> Unit,
    showLoudnessDialog: Boolean,
    onDismissLoudnessDialog: () -> Unit,
    showClarityPresetDialog: Boolean,
    onDismissClarityPresetDialog: () -> Unit,
) {
    val eqEaseOut = remember { androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    androidx.compose.animation.AnimatedVisibility(
        visible = showEqSheet,
        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240, easing = eqEaseOut)) +
            androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(260, easing = eqEaseOut)) { (it * 0.08f).toInt() },
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200, easing = eqEaseOut)) +
            androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(220, easing = eqEaseOut)) { (it * 0.08f).toInt() },
    ) {
        val eq by viewModel.equalizer.collectAsStateWithLifecycle()
        EqualizerSheet(
            eq = eq,
            onDismiss = { onDismissEqSheet() },
            onSetEnabled = viewModel::setEqualizerEnabled,
            onPickPreset = viewModel::applyEqPreset,
            onBandPreview = viewModel::previewEqBandGain,
            onBandChange = viewModel::setEqBandGain,
            onOpenAutoEq = {
                onDismissEqSheet()
                onOpenAutoEqFromEq()
            },
        )
    }

    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = showAutoEq, exitDurationMs = 210L) {
        com.neonsong.app.ui.settings.autoeq.AutoEqDialog(onDismiss = { onDismissAutoEq() })
    }

    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = showLoudnessDialog, exitDurationMs = 210L) {
        val loudness by viewModel.loudness.collectAsStateWithLifecycle()
        LoudnessModeDialog(
            current = loudness.mode,
            onSelect = {
                viewModel.setLoudnessMode(it)
                onDismissLoudnessDialog()
            },
            onDismiss = { onDismissLoudnessDialog() },
        )
    }

    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = showClarityPresetDialog, exitDurationMs = 210L) {
        ClarityPresetDialog(
            currentIndex = misc.clarityPreset,
            onSelect = {
                viewModel.setClarityPreset(it)
                onDismissClarityPresetDialog()
            },
            onDismiss = { onDismissClarityPresetDialog() },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MusicHapticsConfigRow(
    selectedMode: com.neonsong.app.playback.HapticMode,
    selectedIntensity: com.neonsong.app.playback.HapticIntensity,
    onSelectMode: (com.neonsong.app.playback.HapticMode) -> Unit,
    onSelectIntensity: (com.neonsong.app.playback.HapticIntensity) -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val isDark = LocalIsDarkTheme.current
    val hapticManager = LocalHapticManager.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 64.dp, end = 16.dp, top = 8.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Mode • ${selectedMode.description}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            com.neonsong.app.playback.HapticMode.entries.forEach { modeOption ->
                val isSelected = modeOption == selectedMode
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectMode(modeOption) },
                    label = {
                        Text(
                            text = modeOption.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    },
                    shape = SettingsChipShape,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = primary.copy(alpha = 0.20f),
                        selectedLabelColor = primary,
                        containerColor = (if (isDark) Color.White else primary).copy(alpha = 0.05f),
                        labelColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        borderColor = (if (isDark) Color.White else primary).copy(alpha = 0.12f),
                        selectedBorderColor = primary.copy(alpha = 0.55f),
                    ),
                )
            }
        }

        Text(
            text = "Intensity",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
        )
        ConnectedButtonGroup(
            items = com.neonsong.app.playback.HapticIntensity.entries.map { ConnectedButtonItem(it.label) },
            selectedIndex = com.neonsong.app.playback.HapticIntensity.entries.indexOf(selectedIntensity).coerceAtLeast(0),
            onSelect = { idx ->
                hapticManager.click()
                onSelectIntensity(com.neonsong.app.playback.HapticIntensity.entries[idx])
            },
        )
    }
}

@Composable
private fun SettingsAudioOutputSection(
    viewModel: SettingsViewModel,
    misc: com.neonsong.app.data.local.MiscSettings,
    highlightedSettingId: String?,
    onOpenLoudnessDialog: () -> Unit,
    onOpenEqSheet: () -> Unit,
    onOpenClarityPresetDialog: () -> Unit,
    onOpenAutoEq: () -> Unit,
) {
    val eq by viewModel.equalizer.collectAsStateWithLifecycle()
    val usbExclusiveEnabled by viewModel.usbExclusiveEnabled.collectAsStateWithLifecycle()
    val loudness by viewModel.loudness.collectAsStateWithLifecycle()
    val otherAppStatus by viewModel.otherAppEffectsStatus.collectAsStateWithLifecycle()
    var showLiveSound by rememberSaveable { mutableStateOf(false) }
    if (showLiveSound && misc.otherAppEffectsEnabled) {
        ExternalSoundSheet(viewModel, misc, eq) { showLiveSound = false }
    }

    SettingsGlassSection(title = "Output & Equalizer", edgeToEdge = true) {
        val clarityPreset = remember(misc.clarityPreset) { ClarityPresets.fromIndex(misc.clarityPreset) }
        val loudnessValue = when (loudness.mode) {
            LoudnessMode.TRACK -> "Track"
            LoudnessMode.ALBUM -> "Album"
            else -> "Off"
        }
        val loudnessSubtitle = when (loudness.mode) {
            LoudnessMode.TRACK -> "Normalize every track to -14 LUFS"
            LoudnessMode.ALBUM -> "Preserve album dynamics"
            else -> "Play tracks at original level"
        }
        SettingsGroup(rowCount = if (misc.otherAppEffectsEnabled) 11 else 9) { index, position ->
            when (index) {
                0 -> SettingsToggleCard(
                    icon = Icons.Filled.Usb,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = "USB Exclusive Output",
                    subtitle = if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
                        "Requires Android 10 or newer"
                    } else if (usbExclusiveEnabled || misc.isBitPerfectEnabled) {
                        "Direct DAC hardware routing active"
                    } else {
                        "Direct usbdevfs routing when DAC connected"
                    },
                    checked = usbExclusiveEnabled,
                    onCheckedChange = viewModel::setUsbExclusiveEnabled,
                    position = position,
                    isHighlighted = (highlightedSettingId == "audio.usb_exclusive"),
                )
                1 -> SettingsActionCard(
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = "Loudness Normalization",
                    subtitle = loudnessSubtitle,
                    trailingValue = loudnessValue,
                    onClick = onOpenLoudnessDialog,
                    position = position,
                    isHighlighted = (highlightedSettingId == "audio.loudness_normalization"),
                )
                2 -> SettingsActionCard(
                    icon = Icons.Filled.GraphicEq,
                    iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = stringResource(R.string.settings_equalizer),
                    subtitle = if (misc.isBitPerfectEnabled && eq.enabled) "Bypassed while Bit-Perfect is active" else "16-band parametric & AutoEq",
                    trailingValue = if (eq.enabled) eq.presetName else "Off",
                    onClick = onOpenEqSheet,
                    position = position,
                    isHighlighted = (highlightedSettingId == "audio.equalizer"),
                )
                3 -> SettingsToggleCard(
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = "System Audio Effects",
                    subtitle = if (misc.systemEffectsMode) "External effects active • in-app EQ bypassed" else "Allow external Dolby / equalizer apps",
                    checked = misc.systemEffectsMode,
                    onCheckedChange = viewModel::setSystemEffectsMode,
                    position = position,
                    isHighlighted = (highlightedSettingId == "audio.system_audio_effects"),
                )
                4 -> SettingsToggleCard(
                    icon = Icons.Filled.Waves,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = stringResource(R.string.settings_studio_clarity),
                    subtitle = if (misc.isStudioMasterClarityEnabled) "Airy detail & separation" else "Unshaped natural output",
                    checked = misc.isStudioMasterClarityEnabled,
                    onCheckedChange = viewModel::setStudioMasterClarity,
                    position = position,
                    isHighlighted = (highlightedSettingId == "audio.studio_clarity"),
                )
                5 -> SettingsActionCard(
                    icon = Icons.Filled.Tune,
                    iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = "Clarity Output Preset",
                    subtitle = clarityPreset.description,
                    trailingValue = clarityPreset.displayName,
                    onClick = onOpenClarityPresetDialog,
                    position = position,
                    isHighlighted = (highlightedSettingId == "audio.clarity_preset"),
                )
                6 -> SettingsToggleCard(
                    icon = Icons.Filled.GraphicEq,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = "Clarity Spatial Bypass",
                    subtitle = if (misc.clarityAtmosBypass) "Bypass Clarity on multichannel audio" else "Process all sources",
                    checked = misc.clarityAtmosBypass,
                    onCheckedChange = viewModel::setClarityAtmosBypass,
                    position = position,
                    isHighlighted = (highlightedSettingId == "audio.clarity_spatial_bypass"),
                )
                7 -> SettingsActionCard(
                    icon = Icons.Filled.Headphones,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = stringResource(R.string.autoeq_title),
                    subtitle = "Measured headphone frequency compensation",
                    onClick = onOpenAutoEq,
                    position = position,
                    isHighlighted = (highlightedSettingId == "audio.autoeq"),
                )
                8 -> SettingsToggleCard(
                    icon = Icons.Filled.GraphicEq,
                    iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = "Effects for other apps",
                    subtitle = if (misc.otherAppEffectsEnabled) otherAppStatus
                        else "Auto-connect EQ, AutoEQ and supported effects",
                    checked = misc.otherAppEffectsEnabled,
                    onCheckedChange = viewModel::setOtherAppEffects,
                    position = position,
                    isHighlighted = (highlightedSettingId == "audio.other_app_effects"),
                )
                9 -> SettingsActionCard(
                    icon = Icons.Filled.Waves,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = "Live sound",
                    subtitle = "Sound health, spatial status and individual effects",
                    onClick = { showLiveSound = true },
                    position = position,
                )
                else -> SettingsToggleCard(
                    icon = Icons.Filled.Headphones,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = "Shared output fallback",
                    subtitle = "Try shared EQ when a player does not connect. Other mixed sounds may change until music stops.",
                    checked = misc.sharedOutputFallback,
                    onCheckedChange = viewModel::setSharedOutputFallback,
                    position = position,
                )
            }
        }
    }
}

@Composable
internal fun SettingsLivePreviewHost(
    previewTab: SettingsTab,
    viewModel: SettingsViewModel,
    musicPlayer: com.neonsong.app.playback.MusicPlayer,
    themeUiState: com.neonsong.app.data.repository.ThemeUiState?,
    misc: com.neonsong.app.data.local.MiscSettings,
    isolateSongPalette: Boolean,
    onToggleIsolateSongPalette: () -> Unit,
    onOpenEqualizer: () -> Unit,
    backdrop: com.neonsong.app.ui.theme.Backdrop?,
    modifier: Modifier = Modifier,
) {
    if (previewTab == SettingsTab.AUDIO) {
        val eq by viewModel.equalizer.collectAsStateWithLifecycle()
        val liveEqGains by viewModel.liveEqGains.collectAsStateWithLifecycle()
        val usbExclusiveEnabled by viewModel.usbExclusiveEnabled.collectAsStateWithLifecycle()
        val loudness by viewModel.loudness.collectAsStateWithLifecycle()
        val codecSnapshot by remember(musicPlayer) {
            musicPlayer.state
                .map { AudioCodecSnapshot(it.audioCodec, it.bitDepth, it.samplingRateKHz, it.isLossless, it.bitrateKbps) }
                .distinctUntilChanged()
        }.collectAsStateWithLifecycle(
            initialValue = musicPlayer.state.value.let {
                AudioCodecSnapshot(it.audioCodec, it.bitDepth, it.samplingRateKHz, it.isLossless, it.bitrateKbps)
            },
        )
        SettingsLivePreviewCard(
            tab = previewTab,
            themeUiState = themeUiState,
            misc = misc,
            eq = eq,
            liveEqGains = liveEqGains,
            usbExclusiveEnabled = usbExclusiveEnabled,
            loudness = loudness,
            codecSnapshot = codecSnapshot,
            isolateSongPalette = isolateSongPalette,
            onToggleIsolateSongPalette = onToggleIsolateSongPalette,
            onOpenEqualizer = onOpenEqualizer,
            backdrop = backdrop,
            modifier = modifier,
        )
    } else {
        SettingsLivePreviewCard(
            tab = previewTab,
            themeUiState = themeUiState,
            misc = misc,
            eq = viewModel.equalizer.value,
            liveEqGains = emptyList(),
            usbExclusiveEnabled = false,
            loudness = viewModel.loudness.value,
            codecSnapshot = AudioCodecSnapshot(),
            isolateSongPalette = isolateSongPalette,
            onToggleIsolateSongPalette = onToggleIsolateSongPalette,
            onOpenEqualizer = onOpenEqualizer,
            backdrop = backdrop,
            modifier = modifier,
        )
    }
}
