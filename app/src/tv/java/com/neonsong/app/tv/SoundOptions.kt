package com.neonsong.app.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.local.AccentMode
import com.neonsong.app.data.local.EQ_BAND_FREQS_HZ
import com.neonsong.app.data.local.EQ_MAX_GAIN_DB
import com.neonsong.app.data.local.EqualizerSettings
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.eqBandLabel

@Composable
internal fun SoundOptions(model: TelevisionLibrary) {
    val eq by model.audio.equalizerSettings.collectAsStateWithLifecycle(EqualizerSettings())
    val settings by model.audio.miscSettings.collectAsStateWithLifecycle(MiscSettings())
    val colors by model.theme.uiState.collectAsStateWithLifecycle()
    val dynamic = colors.mode == AccentMode.DYNAMIC
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            RemoteButton("Dynamic colors · ${if (dynamic) "On" else "Off"}", Modifier.fillMaxWidth(), dynamic) {
                model.edit { model.theme.setMode(if (dynamic) AccentMode.MANUAL else AccentMode.DYNAMIC) }
            }
        }
        item {
            RemoteButton("Adapt to album art", Modifier.fillMaxWidth(), settings.dynamicNowPlayingEnabled) {
                model.edit { model.theme.setDynamicNowPlaying(!settings.dynamicNowPlayingEnabled) }
            }
        }
        item {
            RemoteButton("Prefer lossless streaming", Modifier.fillMaxWidth(), settings.preferLosslessStreaming) {
                model.edit { model.audio.setPreferLosslessStreaming(!settings.preferLosslessStreaming) }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RemoteButton("Equalizer · ${if (eq.enabled) "On" else "Off"}", selected = eq.enabled) {
                    model.edit { model.audio.setEqualizerEnabled(!eq.enabled) }
                }
                RemoteButton("Reset bands") { model.edit { model.audio.resetEqualizer() } }
            }
        }
        items(EQ_BAND_FREQS_HZ.size) { index ->
            val gain = eq.gainsDb.getOrElse(index) { 0f }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${eqBandLabel(EQ_BAND_FREQS_HZ[index])} Hz", Modifier.weight(1f))
                for (delta in listOf(-1f, 1f)) {
                    if (delta == 1f) Text("$gain dB")
                    RemoteButton(if (delta > 0) "+1 dB" else "−1 dB") {
                        model.edit {
                            model.audio.setEqualizerBandGain(index, (gain + delta).coerceIn(-EQ_MAX_GAIN_DB, EQ_MAX_GAIN_DB))
                        }
                    }
                }
            }
        }
    }
}
