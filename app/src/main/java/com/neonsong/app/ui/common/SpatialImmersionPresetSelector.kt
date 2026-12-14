package com.neonsong.app.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.neonsong.app.data.local.SpatialImmersionPreset
import com.neonsong.app.data.local.SpatialTone

@Composable
fun SpatialImmersionPresetSelector(
    selectedPreset: SpatialImmersionPreset,
    onPresetSelected: (SpatialImmersionPreset) -> Unit,
    tone: SpatialTone,
    onToneSelected: (SpatialTone) -> Unit,
    modifier: Modifier = Modifier,
    wrappedInCard: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = if (wrappedInCard) 0.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(selectedPreset.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(selectedPreset.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(74.dp)
                    .background(colors.surfaceContainerHighest.copy(alpha = 0.6f), MaterialTheme.shapes.medium),
            ) {
                val listener = Offset(size.width * 0.5f, size.height * 0.84f)
                val depth = size.height * (0.48f + 0.32f * selectedPreset.strength)
                val width = size.width * (0.20f + 0.25f * selectedPreset.strength)
                for (ring in 1..3) {
                    val rx = width * ring / 3f
                    val ry = depth * ring / 3f
                    drawArc(
                        colors.primary.copy(alpha = 0.16f * ring),
                        180f,
                        180f,
                        false,
                        Offset(listener.x - rx, listener.y - ry),
                        Size(2f * rx, 2f * ry),
                        style = Stroke(1.dp.toPx()),
                    )
                }
                for (side in -1..1 step 2) {
                    val speaker = Offset(listener.x + width * side * 0.8f, listener.y - depth * 0.6f)
                    drawLine(colors.tertiary.copy(alpha = 0.4f), listener, speaker, 1.dp.toPx())
                    drawCircle(colors.tertiary, 4.dp.toPx(), speaker)
                }
                drawCircle(colors.primary, 5.dp.toPx(), listener)
            }
            StudioChoices("Soundstage", SpatialImmersionPreset.entries, selectedPreset, { it.shortTitle }, onPresetSelected)
            StudioChoices("Tone filter", SpatialTone.entries, tone, { it.title }, onToneSelected)
        }
    }

    if (wrappedInCard) {
        NeonGlassSection(modifier, horizontalMargin = 0.dp, content = { content() })
    } else {
        content()
    }
}
