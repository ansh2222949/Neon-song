package com.neonsong.audio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.neonsong.app.ui.common.NeonGlassSection
import com.neonsong.app.ui.common.StudioChoices
import com.neonsong.audio.HrtfHeadPreset
import com.neonsong.audio.HrtfHeadScaleConfig
import com.neonsong.audio.VocalSeparationConfig
import com.neonsong.audio.VocalSeparationPreset
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun HrtfHeadScaleSelector(
    headScale: Float,
    separation: Float,
    onHeadScaleChange: (Float) -> Unit,
    onSeparationChange: (Float) -> Unit,
) {
    var head by remember(headScale) { mutableFloatStateOf(HrtfHeadScaleConfig.clamp(headScale)) }
    var vocals by remember(separation) { mutableFloatStateOf(VocalSeparationConfig.clamp(separation)) }
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    NeonGlassSection(horizontalMargin = 0.dp) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Headphone tuning", style = MaterialTheme.typography.titleLarge)
            StudioChoices("Head size", HrtfHeadPreset.entries, HrtfHeadPreset.fromScale(head), { it.shortTitle }) {
                head = it.scale
                onHeadScaleChange(it.scale)
            }
            Text(String.format(Locale.getDefault(), "%.2f×  ·  %.1f cm  ·  %.0f µs side delay  ·  %.1f kHz notch",
                head, HrtfHeadScaleConfig.radiusCm(head), HrtfHeadScaleConfig.sideItdMicros(head),
                HrtfHeadScaleConfig.pinnaNotchKhz(head)), style = MaterialTheme.typography.bodySmall, color = secondary)
            Slider(value = head, onValueChange = { head = (it * 100f).roundToInt() / 100f },
                onValueChangeFinished = { onHeadScaleChange(head) },
                valueRange = HrtfHeadScaleConfig.MIN_SCALE..HrtfHeadScaleConfig.MAX_SCALE, steps = 32,
                modifier = Modifier.semantics { contentDescription = "Head size" })
            HorizontalDivider()
            StudioChoices("Vocal separation", VocalSeparationPreset.entries, VocalSeparationPreset.fromValue(vocals), { it.title }) {
                vocals = it.separation
                onSeparationChange(it.separation)
            }
            Text(String.format(Locale.getDefault(), "%d%%  ·  %+.1f dB vocal focus  ·  %+.1f dB surround",
                (vocals * 100).roundToInt(), VocalSeparationConfig.vocalFocusDb(vocals),
                VocalSeparationConfig.surroundUnmaskDb(vocals)), style = MaterialTheme.typography.bodySmall, color = secondary)
            Slider(value = vocals, onValueChange = { vocals = (it * 20f).roundToInt() / 20f },
                onValueChangeFinished = { onSeparationChange(vocals) },
                valueRange = VocalSeparationConfig.MIN_SEPARATION..VocalSeparationConfig.MAX_SEPARATION, steps = 19,
                modifier = Modifier.semantics { contentDescription = "Vocal separation" })
        }
    }
}
