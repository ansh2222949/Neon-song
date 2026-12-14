package com.neonsong.app.features.settings.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.neonsong.app.R
import com.neonsong.app.core.designsystem.components.GroupPosition
import com.neonsong.app.core.designsystem.components.groupShape
import com.neonsong.app.core.designsystem.components.settingHighlightGlow
import com.neonsong.app.data.local.PageBackgroundStyle
import com.neonsong.app.data.local.ThemeMode
import com.neonsong.app.ui.common.ConnectedButtonGroup
import com.neonsong.app.ui.common.ConnectedButtonItem
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.LocalInSettingsGroup
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.util.LocalHapticManager

@Composable
fun ThemeModeSelectorCard(
    currentThemeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    position: GroupPosition = GroupPosition.SINGLE,
    isHighlighted: Boolean = false,
) {
    val hapticManager = LocalHapticManager.current
    val inGroup = LocalInSettingsGroup.current
    val shape = remember(position) { groupShape(position) }

    val rowBg = when {
        isHighlighted -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
        inGroup -> Color.Transparent
        LocalLiquidGlass.current -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.52f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val body: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GroupIconBadge(
                        icon = Icons.Filled.BrightnessAuto,
                        container = MaterialTheme.colorScheme.primaryContainer,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        size = 34.dp,
                        iconSize = 18.dp,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_theme_mode),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            stringResource(R.string.settings_theme_mode_sub),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                val items = listOf(
                    ConnectedButtonItem(stringResource(R.string.theme_mode_system)),
                    ConnectedButtonItem(stringResource(R.string.theme_mode_light)),
                    ConnectedButtonItem(stringResource(R.string.theme_mode_dark)),
                    ConnectedButtonItem(stringResource(R.string.theme_mode_amoled)),
                )
                val selectedIdx = when (currentThemeMode) {
                    ThemeMode.SYSTEM -> 0
                    ThemeMode.LIGHT -> 1
                    ThemeMode.DARK -> 2
                    ThemeMode.AMOLED -> 3
                }
                ConnectedButtonGroup(
                    items = items,
                    selectedIndex = selectedIdx,
                    onSelect = { idx ->
                        hapticManager.click()
                        val mode = when (idx) {
                            0 -> ThemeMode.SYSTEM
                            1 -> ThemeMode.LIGHT
                            2 -> ThemeMode.DARK
                            else -> ThemeMode.AMOLED
                        }
                        onSelectThemeMode(mode)
                    },
                )
            }
            if (inGroup && (position == GroupPosition.TOP || position == GroupPosition.MIDDLE)) {
                SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
            }
        }
    }

    if (inGroup) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(rowBg)
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            body()
        }
    } else {
        Surface(
            shape = shape,
            color = rowBg,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            body()
        }
    }
}

@Composable
fun PageBackgroundSelectorCard(
    currentStyle: PageBackgroundStyle,
    onSelectStyle: (PageBackgroundStyle) -> Unit,
    position: GroupPosition = GroupPosition.SINGLE,
    isHighlighted: Boolean = false,
) {
    val hapticManager = LocalHapticManager.current
    val inGroup = LocalInSettingsGroup.current
    val shape = remember(position) { groupShape(position) }

    val rowBg = when {
        isHighlighted -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
        inGroup -> Color.Transparent
        LocalLiquidGlass.current -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.52f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val body: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GroupIconBadge(
                        icon = Icons.Filled.Wallpaper,
                        container = MaterialTheme.colorScheme.tertiaryContainer,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        size = 34.dp,
                        iconSize = 18.dp,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Page Background",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            currentStyle.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                val items = listOf(
                    ConnectedButtonItem("Normal"),
                    ConnectedButtonItem("Gradient"),
                    ConnectedButtonItem("Song Live"),
                )
                val selectedIdx = when (currentStyle) {
                    PageBackgroundStyle.NORMAL -> 0
                    PageBackgroundStyle.GRADIENT -> 1
                    PageBackgroundStyle.SONG_REACTIVE -> 2
                }
                ConnectedButtonGroup(
                    items = items,
                    selectedIndex = selectedIdx,
                    onSelect = { idx ->
                        hapticManager.click()
                        val style = when (idx) {
                            0 -> PageBackgroundStyle.NORMAL
                            1 -> PageBackgroundStyle.GRADIENT
                            else -> PageBackgroundStyle.SONG_REACTIVE
                        }
                        onSelectStyle(style)
                    },
                )
            }
            if (inGroup && (position == GroupPosition.TOP || position == GroupPosition.MIDDLE)) {
                SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
            }
        }
    }

    if (inGroup) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(rowBg)
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            body()
        }
    } else {
        Surface(
            shape = shape,
            color = rowBg,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            body()
        }
    }
}
