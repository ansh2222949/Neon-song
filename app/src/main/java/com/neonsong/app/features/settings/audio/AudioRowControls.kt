package com.neonsong.app.features.settings.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.neonsong.app.core.designsystem.components.GroupPosition
import com.neonsong.app.core.designsystem.components.groupShape
import com.neonsong.app.core.designsystem.components.settingHighlightGlow
import com.neonsong.app.ui.common.ConnectedButtonGroup
import com.neonsong.app.ui.common.ConnectedButtonItem
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.LocalInSettingsGroup
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.util.LocalHapticManager
import kotlin.math.roundToInt

@Composable
fun AutomixBarsRow(
    bars: Int,
    onBarsChange: (Int) -> Unit,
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
                        icon = Icons.Filled.AutoAwesome,
                        container = MaterialTheme.colorScheme.tertiaryContainer,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        size = 34.dp,
                        iconSize = 18.dp,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Transition length",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            if (bars >= 16) "Extended blend" else "Standard DJ overlap",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = if (bars >= 16) "16 bars" else "8 bars",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.height(10.dp))
                ConnectedButtonGroup(
                    items = listOf(
                        ConnectedButtonItem("8 Bars"),
                        ConnectedButtonItem("16 Bars"),
                    ),
                    selectedIndex = if (bars >= 16) 1 else 0,
                    onSelect = { idx ->
                        hapticManager.click()
                        onBarsChange(if (idx == 0) 8 else 16)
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
fun CrossfadeDurationRow(
    seconds: Int,
    onSecondsChange: (Int) -> Unit,
    position: GroupPosition = GroupPosition.SINGLE,
    isHighlighted: Boolean = false,
) {
    val hapticManager = LocalHapticManager.current
    val inGroup = LocalInSettingsGroup.current
    var sliderValue by remember { mutableFloatStateOf(seconds.coerceIn(1, 12).toFloat()) }
    var isDragging by remember { mutableStateOf(false) }
    LaunchedEffect(seconds) {
        if (!isDragging) sliderValue = seconds.coerceIn(1, 12).toFloat()
    }
    val shape = remember(position) { groupShape(position) }

    val blendStyle = when (sliderValue.roundToInt()) {
        in 1..2 -> "Quick overlap"
        in 3..5 -> "Balanced blend"
        in 6..8 -> "Long transition"
        else -> "Extended fade"
    }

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
                        icon = Icons.Filled.Tune,
                        container = MaterialTheme.colorScheme.secondaryContainer,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        size = 34.dp,
                        iconSize = 18.dp,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Crossfade duration", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            blendStyle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        "${sliderValue.roundToInt()}s",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = sliderValue,
                    onValueChange = { value ->
                        isDragging = true
                        val rounded = value.roundToInt().coerceIn(1, 12)
                        if (rounded.toFloat() != sliderValue) {
                            hapticManager.sliderDetent()
                            sliderValue = rounded.toFloat()
                            onSecondsChange(rounded)
                        }
                    },
                    onValueChangeFinished = {
                        isDragging = false
                    },
                    valueRange = 1f..12f,
                    steps = 10,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("1s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    Text("6s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    Text("12s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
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
