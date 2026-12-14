package com.neonsong.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neonsong.app.data.lossless.LosslessMusicApi
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.GroupPosition
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.common.SmoothOverlayVisibility
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton

/**
 * Target stream or download type when opening the Apple Music audio quality selector.
 */
enum class AudioQualityTarget(val title: String) {
    CELLULAR_STREAMING("Cellular Streaming"),
    WIFI_STREAMING("Wi-Fi Streaming"),
    DOWNLOADS("Downloads"),
}

/**
 * Apple Music style audio quality tiers mapped to Neon Song backend engine presets.
 */
enum class AppleAudioQualityTier(
    val qualityId: Int,
    val title: String,
    val subtitle: String,
    val technicalDetail: String,
) {
    HIGH_EFFICIENCY(
        qualityId = LosslessMusicApi.QUALITY_DATA_SAVER,
        title = "High Efficiency",
        subtitle = "AAC with low data usage",
        technicalDetail = "96 kbps HE-AAC",
    ),
    HIGH_QUALITY(
        qualityId = LosslessMusicApi.QUALITY_MP3_320,
        title = "High Quality",
        subtitle = "AAC 256 kbps",
        technicalDetail = "256 kbps AAC / 320 kbps MP3",
    ),
    LOSSLESS(
        qualityId = LosslessMusicApi.QUALITY_CD_LOSSLESS,
        title = "Lossless",
        subtitle = "ALAC up to 24-bit/48 kHz",
        technicalDetail = "16-bit/44.1 kHz to 24-bit/48 kHz FLAC/ALAC",
    ),
    HI_RES_LOSSLESS(
        qualityId = LosslessMusicApi.QUALITY_MAX_HI_RES,
        title = "Hi-Res Lossless",
        subtitle = "ALAC up to 24-bit/192 kHz",
        technicalDetail = "Up to 24-bit/192 kHz Studio FLAC/ALAC",
    ),
    DOLBY_ATMOS(
        qualityId = LosslessMusicApi.QUALITY_DOLBY_ATMOS,
        title = "Dolby Atmos",
        subtitle = "Spatial Audio with Dolby Atmos",
        technicalDetail = "Multichannel EAC3-JOC Spatial Audio",
    );

    companion object {
        fun fromQualityId(id: Int): AppleAudioQualityTier = when (id) {
            LosslessMusicApi.QUALITY_DATA_SAVER -> HIGH_EFFICIENCY
            LosslessMusicApi.QUALITY_MP3_320 -> HIGH_QUALITY
            LosslessMusicApi.QUALITY_CD_LOSSLESS, LosslessMusicApi.QUALITY_HI_RES_96 -> LOSSLESS
            LosslessMusicApi.QUALITY_DOLBY_ATMOS -> DOLBY_ATMOS
            LosslessMusicApi.QUALITY_MAX_HI_RES -> HI_RES_LOSSLESS
            else -> HI_RES_LOSSLESS
        }
    }
}

@Composable
fun AppleAudioQualityScreen(
    preferLossless: Boolean,
    cellularQuality: Int,
    wifiQuality: Int,
    downloadQuality: Int,
    dolbyAtmosMode: String = "Automatic",
    onToggleLossless: (Boolean) -> Unit,
    onNavigateToTarget: (AudioQualityTarget) -> Unit,
    onSelectDolbyAtmos: (String) -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    SettingsGlassScaffold(
        title = "Audio Quality",
        subtitle = "Streaming & downloads",
        onBack = onBack,
        listState = listState,
        modifier = modifier,
    ) { contentPadding, _ ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .adaptiveContentWidth(maxWidth = 780.dp),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "lossless_master_section", contentType = "settings_group") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsGlassSection(title = "Lossless Audio", edgeToEdge = true) {
                        SettingsToggleCard(
                            icon = Icons.Filled.GraphicEq,
                            iconContainer = MaterialTheme.colorScheme.primaryContainer,
                            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            title = "Lossless Audio",
                            subtitle = if (preferLossless) "Bit-perfect lossless streaming active" else "Compressed AAC / MP3 playback",
                            checked = preferLossless,
                            onCheckedChange = onToggleLossless,
                            position = GroupPosition.SINGLE,
                        )
                    }
                    Text(
                        text = "Lossless audio preserves full studio detail and uses significantly more data and storage.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }

            item(key = "dolby_atmos_section", contentType = "settings_group") {
                val options = remember {
                    listOf(
                        "Automatic" to "Uses Dolby Atmos when spatial hardware is active",
                        "Always On" to "Always requests Dolby Atmos when available",
                        "Off" to "Standard stereo playback",
                    )
                }
                SettingsGlassSection(title = "Dolby Atmos", edgeToEdge = true) {
                    Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
                        options.forEachIndexed { index, (option, optionSubtitle) ->
                            val isSelected = dolbyAtmosMode.equals(option, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectable(selected = isSelected, role = Role.RadioButton) {
                                        if (!isSelected) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectDolbyAtmos(option)
                                        }
                                    }
                                    .heightIn(min = 56.dp)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GroupIconBadge(
                                    icon = Icons.Filled.SurroundSound,
                                    container = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    tint = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    size = 34.dp,
                                    iconSize = 18.dp,
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = option,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = optionSubtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (isSelected) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            if (index < options.lastIndex) {
                                SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
                            }
                        }
                    }
                }
            }

            item(key = "destinations_section", contentType = "settings_group") {
                val effectiveCellularId = if (preferLossless) {
                    if (dolbyAtmosMode.equals("Off", ignoreCase = true) && cellularQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS) {
                        LosslessMusicApi.QUALITY_MAX_HI_RES
                    } else {
                        cellularQuality
                    }
                } else if (cellularQuality == LosslessMusicApi.QUALITY_DATA_SAVER) {
                    LosslessMusicApi.QUALITY_DATA_SAVER
                } else {
                    LosslessMusicApi.QUALITY_MP3_320
                }
                val effectiveWifiId = if (preferLossless) {
                    if (dolbyAtmosMode.equals("Off", ignoreCase = true) && wifiQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS) {
                        LosslessMusicApi.QUALITY_MAX_HI_RES
                    } else {
                        wifiQuality
                    }
                } else {
                    LosslessMusicApi.QUALITY_MP3_320
                }
                val effectiveDownloadId = if (dolbyAtmosMode.equals("Off", ignoreCase = true) && downloadQuality == LosslessMusicApi.QUALITY_DOLBY_ATMOS) {
                    LosslessMusicApi.QUALITY_MAX_HI_RES
                } else {
                    downloadQuality
                }

                SettingsGlassSection(title = "Profiles by Connection", edgeToEdge = true) {
                    SettingsGroup(rowCount = 3) { index, position ->
                        val commonPos = position.toCommon()
                        when (index) {
                            0 -> {
                                val tier = AppleAudioQualityTier.fromQualityId(effectiveCellularId)
                                LiquidQualityActionRow(
                                    title = "Cellular Streaming",
                                    subtitle = tier.technicalDetail,
                                    trailingValue = tier.title,
                                    position = commonPos,
                                    onClick = { onNavigateToTarget(AudioQualityTarget.CELLULAR_STREAMING) },
                                )
                            }
                            1 -> {
                                val tier = AppleAudioQualityTier.fromQualityId(effectiveWifiId)
                                LiquidQualityActionRow(
                                    title = "Wi-Fi Streaming",
                                    subtitle = tier.technicalDetail,
                                    trailingValue = tier.title,
                                    position = commonPos,
                                    onClick = { onNavigateToTarget(AudioQualityTarget.WIFI_STREAMING) },
                                )
                            }
                            else -> {
                                val tier = AppleAudioQualityTier.fromQualityId(effectiveDownloadId)
                                LiquidQualityActionRow(
                                    title = "Downloads",
                                    subtitle = tier.technicalDetail,
                                    trailingValue = tier.title,
                                    position = commonPos,
                                    onClick = { onNavigateToTarget(AudioQualityTarget.DOWNLOADS) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AppleAudioQualityPickerScreen(
    target: AudioQualityTarget,
    preferLossless: Boolean,
    selectedQualityId: Int,
    dolbyAtmosMode: String = "Automatic",
    onSelectTier: (AppleAudioQualityTier) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var showAboutDialog by remember { mutableStateOf(false) }
    val atmosDisabled = dolbyAtmosMode.equals("Off", ignoreCase = true)
    val effectiveSelectedId = when {
        target == AudioQualityTarget.DOWNLOADS -> if (atmosDisabled && selectedQualityId == LosslessMusicApi.QUALITY_DOLBY_ATMOS) LosslessMusicApi.QUALITY_MAX_HI_RES else selectedQualityId
        !preferLossless && target == AudioQualityTarget.CELLULAR_STREAMING ->
            if (selectedQualityId == LosslessMusicApi.QUALITY_DATA_SAVER) LosslessMusicApi.QUALITY_DATA_SAVER else LosslessMusicApi.QUALITY_MP3_320
        !preferLossless && target == AudioQualityTarget.WIFI_STREAMING -> LosslessMusicApi.QUALITY_MP3_320
        atmosDisabled && selectedQualityId == LosslessMusicApi.QUALITY_DOLBY_ATMOS -> LosslessMusicApi.QUALITY_MAX_HI_RES
        else -> selectedQualityId
    }
    val currentTier = AppleAudioQualityTier.fromQualityId(effectiveSelectedId)
    val listState = rememberLazyListState()

    val tiers = remember(target, preferLossless, atmosDisabled) {
        when (target) {
            AudioQualityTarget.CELLULAR_STREAMING -> {
                if (preferLossless) {
                    buildList {
                        add(AppleAudioQualityTier.HIGH_EFFICIENCY)
                        add(AppleAudioQualityTier.HIGH_QUALITY)
                        add(AppleAudioQualityTier.LOSSLESS)
                        add(AppleAudioQualityTier.HI_RES_LOSSLESS)
                        if (!atmosDisabled) add(AppleAudioQualityTier.DOLBY_ATMOS)
                    }
                } else {
                    listOf(
                        AppleAudioQualityTier.HIGH_EFFICIENCY,
                        AppleAudioQualityTier.HIGH_QUALITY,
                    )
                }
            }
            AudioQualityTarget.WIFI_STREAMING -> {
                if (preferLossless) {
                    buildList {
                        add(AppleAudioQualityTier.HIGH_QUALITY)
                        add(AppleAudioQualityTier.LOSSLESS)
                        add(AppleAudioQualityTier.HI_RES_LOSSLESS)
                        if (!atmosDisabled) add(AppleAudioQualityTier.DOLBY_ATMOS)
                    }
                } else {
                    listOf(AppleAudioQualityTier.HIGH_QUALITY)
                }
            }
            AudioQualityTarget.DOWNLOADS -> {
                buildList {
                    add(AppleAudioQualityTier.HIGH_QUALITY)
                    add(AppleAudioQualityTier.LOSSLESS)
                    add(AppleAudioQualityTier.HI_RES_LOSSLESS)
                    if (!atmosDisabled) add(AppleAudioQualityTier.DOLBY_ATMOS)
                }
            }
        }
    }

    SettingsGlassScaffold(
        title = target.title,
        subtitle = "Audio resolution profile",
        onBack = onBack,
        listState = listState,
        modifier = modifier,
    ) { contentPadding, _ ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .adaptiveContentWidth(maxWidth = 780.dp),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "quality_tiers_group", contentType = "settings_group") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsGlassSection(title = "Quality Tier", edgeToEdge = true) {
                        Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
                            tiers.forEachIndexed { index, tier ->
                                val isSelected = currentTier == tier
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .selectable(selected = isSelected, role = Role.RadioButton) {
                                            if (!isSelected) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectTier(tier)
                                            }
                                        }
                                        .heightIn(min = 56.dp)
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = tier.title,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = "${tier.subtitle} • ${tier.technicalDetail}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (isSelected) {
                                        Spacer(Modifier.width(8.dp))
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                if (index < tiers.lastIndex) {
                                    SettingsHairlineDivider(startIndent = 16.dp, endIndent = 16.dp)
                                }
                            }
                        }
                    }

                    val footnoteText = if (target == AudioQualityTarget.DOWNLOADS) {
                        "10 GB holds roughly 3,000 High Quality, 1,000 Lossless, or 200 Hi-Res tracks."
                    } else {
                        "A 3-minute song uses ~6 MB at High Quality, ~36 MB Lossless (24/48), or ~145 MB Hi-Res (24/192)."
                    }
                    Text(
                        text = footnoteText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }

            item(key = "about_lossless_link", contentType = "settings_group") {
                SettingsGlassSection(edgeToEdge = true) {
                    SettingsActionCard(
                        icon = Icons.Filled.Info,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "About Lossless Audio",
                        subtitle = "Bit-depth, bandwidth & hardware DAC notes",
                        onClick = { showAboutDialog = true },
                        position = GroupPosition.SINGLE,
                    )
                }
            }
        }
    }

    SmoothOverlayVisibility(visible = showAboutDialog, exitDurationMs = 210L) {
        AboutLosslessAudioDialog(onDismiss = { showAboutDialog = false })
    }
}

@Composable
private fun LiquidQualityActionRow(
    title: String,
    subtitle: String,
    trailingValue: String,
    position: GroupPosition,
    onClick: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = trailingValue,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(18.dp),
            )
        }
        if (position == GroupPosition.TOP || position == GroupPosition.MIDDLE) {
            SettingsHairlineDivider(startIndent = 16.dp, endIndent = 16.dp)
        }
    }
}

@Composable
fun AboutLosslessAudioDialog(
    onDismiss: () -> Unit,
) {
    com.neonsong.app.ui.common.NeonPopupCardDialog(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "About Lossless Audio",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Neon Song streams audio up to 24-bit/192 kHz Studio Master FLAC and ALAC.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                    lineHeight = 20.sp,
                )
                Text(
                    text = "• Hi-Res Lossless above 24-bit/48 kHz works best over USB DAC or wired headphones.\n• Standard Bluetooth codecs compress audio; use wired listening for bit-perfect output.\n• Lossless downloads require substantially more device storage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 19.sp,
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(
                        text = "Done",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
