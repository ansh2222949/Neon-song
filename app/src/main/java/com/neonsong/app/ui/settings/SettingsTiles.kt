package com.neonsong.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BubbleChart
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.neonsong.app.features.settings.SettingsFullNamePopup
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.NeonTokens
import com.neonsong.app.ui.common.expressivePressScale
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.util.LocalHapticManager

private data class SettingsTile(
    val title: String,
    val icon: ImageVector,
    val detail: String,
    val value: String? = null,
)

// Order follows each tab's lazy sections. Item zero contains the preview and shortcuts.
private val audioSections = listOf(
    SettingsTile("Gateway", Icons.Filled.Bolt, "Audio Gateway"),
    SettingsTile("Quality", Icons.Filled.HighQuality, "Audio & Playback"),
    SettingsTile("Output", Icons.Filled.Headphones, "Output & Loudness"),
    SettingsTile("DSP", Icons.Filled.Tune, "Audiophile DSP & Mastering"),
    SettingsTile("Spatial", Icons.Filled.BubbleChart, "Spatial Studio"),
    SettingsTile("Auto DJ", Icons.Filled.Waves, "Auto DJ & Automix"),
)
private val appearanceSections = listOf(
    SettingsTile("Theme", Icons.Filled.Contrast, "Appearance"),
    SettingsTile("Accent", Icons.Filled.Palette, "Accent Color"),
    SettingsTile("App icon", Icons.Filled.Apps, "App Icon & Brand Emblem"),
    SettingsTile("Player", Icons.Filled.Dashboard, "Player & Controls"),
    SettingsTile("Lyrics", Icons.Filled.Lyrics, "Lyrics Studio"),
    SettingsTile("Canvas", Icons.Filled.SmartDisplay, "Canvas"),
)

private fun sectionsFor(tab: SettingsTab) = when (tab) {
    SettingsTab.AUDIO -> audioSections
    SettingsTab.APPEARANCE -> appearanceSections
    else -> emptyList()
}

internal fun settingsSectionIndex(tab: SettingsTab, section: String): Int =
    sectionsFor(tab).indexOfFirst { it.detail == section } + 1

@Composable
internal fun SettingsOverviewTiles(
    audioQuality: String,
    themeName: String,
    downloadCount: Int,
    onOpenTab: (SettingsTab) -> Unit,
    onDownloads: () -> Unit,
) {
    val tiles = listOf(
        SettingsTile("Audio", Icons.Filled.GraphicEq, SettingsTab.AUDIO.subtitle, "$audioQuality · EQ"),
        SettingsTile("Appearance", Icons.Filled.Palette, SettingsTab.APPEARANCE.subtitle, themeName),
        SettingsTile("Library", SettingsTab.LIBRARY.icon, SettingsTab.LIBRARY.subtitle, "Feed & imports"),
        SettingsTile("Downloads", Icons.Filled.CloudDownload, "Offline songs and storage", "$downloadCount offline"),
    )
    SettingsTileGrid(tiles, compact = false) { index ->
        when (index) {
            0 -> onOpenTab(SettingsTab.AUDIO)
            1 -> onOpenTab(SettingsTab.APPEARANCE)
            2 -> onOpenTab(SettingsTab.LIBRARY)
            else -> onDownloads()
        }
    }
}

@Composable
internal fun SettingsSectionTiles(tab: SettingsTab, onJump: (Int) -> Unit) {
    Spacer(Modifier.height(12.dp))
    SettingsTileGrid(sectionsFor(tab), compact = true) { index -> onJump(index + 1) }
}

@Composable
private fun SettingsTileGrid(tiles: List<SettingsTile>, compact: Boolean, onSelect: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            compact && available >= 640 -> 6
            compact && available >= 295 -> 3
            compact && available >= 190 -> 2
            !compact && available >= 640 -> 4
            !compact && available >= 300 -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(columns).forEachIndexed { row, entries ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    entries.forEachIndexed { column, tile ->
                        val index = row * columns + column
                        SettingsTileButton(tile, index, Modifier.weight(1f)) { onSelect(index) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTileButton(tile: SettingsTile, index: Int, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val glass = LocalLiquidGlass.current
    val compact = tile.value == null
    val shape = SquircleShape(if (compact) NeonTokens.CardRadius else NeonTokens.SectionRadius)
    val interaction = remember { MutableInteractionSource() }
    val haptic = LocalHapticManager.current
    var details by remember { mutableStateOf(false) }
    val (container, ink) = when (index) {
        1 -> colors.tertiaryContainer to colors.onTertiaryContainer
        2 -> colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.primaryContainer to colors.onPrimaryContainer
    }
    Box(modifier) {
        Surface(
            color = if (glass) colors.surfaceContainerHigh.copy(alpha = 0.76f) else colors.surfaceContainer,
            shape = shape,
            border = if (glass) BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.35f)) else null,
            modifier = Modifier
                .fillMaxWidth()
                .expressivePressScale(interaction)
                .clip(shape)
                .combinedClickable(
                    interactionSource = interaction,
                    indication = ripple(),
                    role = Role.Button,
                    onClick = { haptic.click(); onClick() },
                    onLongClick = { haptic.click(); details = true },
                ),
        ) {
            Column(
                modifier = Modifier
                    .heightIn(min = if (compact) 64.dp else 106.dp)
                    .padding(horizontal = if (compact) 6.dp else 14.dp, vertical = if (compact) 8.dp else 12.dp),
                horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start,
                verticalArrangement = Arrangement.Center,
            ) {
                if (compact) {
                    Icon(tile.icon, null, Modifier.size(21.dp), tint = colors.primary)
                    Spacer(Modifier.height(5.dp))
                } else {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        GroupIconBadge(tile.icon, container, ink, size = 34.dp, iconSize = 20.dp)
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    tile.title,
                    style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tile.value != null) {
                    Text(
                        tile.value,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        SettingsFullNamePopup(
            visible = details,
            title = tile.title,
            subtitle = tile.detail,
            value = tile.value,
            icon = tile.icon,
            iconContainer = container,
            iconTint = ink,
            onDismiss = { details = false },
        )
    }
}
