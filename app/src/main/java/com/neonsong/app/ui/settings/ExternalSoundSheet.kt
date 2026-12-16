package com.neonsong.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.local.EqualizerSettings
import com.neonsong.app.data.local.ExternalEffect
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.playback.DeviceSpatial
import com.neonsong.app.playback.ExternalRoute
import com.neonsong.app.playback.ExternalSoundHealth
import com.neonsong.app.ui.common.NeonPopupCardSheet
import com.neonsong.app.ui.theme.GlassIconActionButton
import com.neonsong.app.ui.theme.GlassTextActionButton
import com.neonsong.app.ui.theme.SquircleShape
import java.util.Locale

@Composable
internal fun ExternalSoundSheet(
    viewModel: SettingsViewModel,
    misc: MiscSettings,
    eq: EqualizerSettings,
    onDismiss: () -> Unit,
) {
    val health by viewModel.externalSoundHealth.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    NeonPopupCardSheet(onDismissRequest = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.GraphicEq, null, tint = colors.primary)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Live sound", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Effects for other apps", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            GlassIconActionButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close") }
        }
        Spacer(Modifier.height(14.dp))
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SoundHealthCard(health)
            Row(
                Modifier.fillMaxWidth().background(colors.tertiary.copy(alpha = .09f), SquircleShape(18.dp)).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.Headphones, null, tint = colors.tertiary)
                Column(Modifier.weight(1f)) {
                    val spatial = when (health.systemSpatial) {
                        DeviceSpatial.ENABLED -> "Android spatial enabled"
                        DeviceSpatial.OFF -> "Android spatial off"
                        DeviceSpatial.UNAVAILABLE -> "Spatial unavailable on this output"
                        DeviceSpatial.UNKNOWN -> "System spatial status unknown"
                    }
                    Text(spatial, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Check Dolby Atmos or 360 Reality Audio in the music app. Android does not share the track format here.",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            Text("Live controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Column(Modifier.background(colors.surfaceContainer.copy(alpha = .64f), SquircleShape(20.dp))) {
                ExternalEffect.entries.forEachIndexed { index, effect ->
                    if (index != 0) HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = colors.outlineVariant.copy(alpha = .36f),
                    )
                    val (title, hint) = when (effect) {
                        ExternalEffect.EQ -> "Equalizer" to eq.presetName
                        ExternalEffect.AUTO_EQ -> "AutoEQ" to "Headphone correction"
                        ExternalEffect.CLARITY -> "Clarity" to "Studio tone curve"
                        ExternalEffect.VOICE -> "Voice focus" to "Lift vocals gently in both ears"
                        ExternalEffect.TONE -> "Spatial tone" to misc.spatialTone.title
                        ExternalEffect.SPATIAL -> "Neon spatial" to misc.spatialImmersionPreset.title
                        ExternalEffect.LEVEL_GUARD -> "Level guard" to "Soften boosts to keep vocals audible"
                    }
                    val selected = misc.externalEffectOverrides[effect] ?: (effect in health.requested)
                    val applied = effect in health.applied
                    val status = when {
                        !selected -> "Off"
                        effect == ExternalEffect.AUTO_EQ && effect in health.unavailable -> "Choose a profile"
                        effect == ExternalEffect.TONE && effect in health.unavailable -> "Choose a tone in Spatial Studio"
                        applied && effect == ExternalEffect.LEVEL_GUARD && health.peakDb <= 1.5f -> "Ready"
                        applied && effect == ExternalEffect.EQ && eq.gainsDb.all { it == 0f } -> "Flat"
                        applied -> "Active"
                        effect == ExternalEffect.SPATIAL && health.route == ExternalRoute.SHARED -> "Requires an app session"
                        health.route == ExternalRoute.RETRY -> "Retrying"
                        health.connected -> "Unavailable"
                        else -> "Standby"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .toggleable(selected, role = Role.Switch) { viewModel.setExternalEffect(effect, it) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                "$status  ·  $hint", style = MaterialTheme.typography.bodySmall,
                                color = if (applied) colors.primary else colors.onSurfaceVariant,
                            )
                        }
                        Switch(checked = selected, onCheckedChange = null)
                    }
                }
            }
            Text(
                "These switches affect external playback only. Shared EQ can also change sounds mixed with music.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            )
            GlassTextActionButton(
                onClick = viewModel::resetExternalEffects,
                enabled = misc.externalEffectOverrides.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Reset to player settings") }
        }
    }
}

@Composable
private fun SoundHealthCard(health: ExternalSoundHealth) {
    val colors = MaterialTheme.colorScheme
    val accent = if (health.connected) colors.primary else colors.onSurfaceVariant
    val curve = health.curve
    Column(
        Modifier.fillMaxWidth().background(
            Brush.linearGradient(listOf(colors.primary.copy(alpha = .17f), colors.secondary.copy(alpha = .05f))),
            SquircleShape(22.dp),
        ).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(accent, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text("Sound health", style = MaterialTheme.typography.labelLarge, color = accent)
        }
        Text(
            health.summary, style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 5.dp),
        )
        if (curve.isNotEmpty()) {
            Canvas(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(62.dp)) {
                val step = size.width / curve.size
                val mid = size.height / 2
                for (i in curve.indices) {
                    val x = step * (i + .5f)
                    drawLine(accent.copy(alpha = .10f), Offset(x, 3f), Offset(x, size.height - 3f), step * .42f, StrokeCap.Round)
                    val db = curve[i]
                    drawLine(
                        if (db >= 0f) accent else colors.tertiary,
                        Offset(x, mid), Offset(x, mid - db.coerceIn(-8f, 8f) * mid / 8.5f),
                        step * .42f, StrokeCap.Round,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (label in listOf("20 Hz", "250 Hz", "1 kHz", "4 kHz", "20 kHz")) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HealthValue("EQ boost", if (curve.isEmpty()) "—" else "%.1f dB".format(Locale.ROOT, health.peakDb))
            val trim = if (health.trimDb > 0f) -health.trimDb else 0f
            HealthValue("Auto trim", if (curve.isEmpty()) "—" else "%.1f dB".format(Locale.ROOT, trim))
            HealthValue("System rate", health.routeRateHz?.let { "%.1f kHz".format(Locale.ROOT, it / 1000f) } ?: "—")
        }
        Text(
            "Shows EQ settings and connection health. Track loudness and clipping are unknown.",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun HealthValue(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}
