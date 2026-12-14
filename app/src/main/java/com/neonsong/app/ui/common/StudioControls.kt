package com.neonsong.app.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.neonsong.app.util.LocalHapticManager

@Composable
internal fun <T> StudioChoices(
    title: String,
    choices: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) = StudioChoices(title, choices, selected, label, enabled = true, onSelect = onSelect)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> StudioChoices(
    title: String,
    choices: List<T>,
    selected: T?,
    label: (T) -> String,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticManager.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { choice ->
                val active = choice == selected
                Surface(
                    modifier = Modifier.selectable(selected = active, enabled = enabled, role = Role.RadioButton) {
                        if (!active) {
                            haptics.click()
                            onSelect(choice)
                        }
                    }.heightIn(min = 48.dp).padding(vertical = 5.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = if (active) colors.primaryContainer else colors.surfaceContainer,
                    contentColor = (if (active) colors.onPrimaryContainer else colors.onSurface)
                        .copy(alpha = if (enabled) 1f else 0.5f),
                    border = BorderStroke(1.dp, if (active) colors.primary else colors.outlineVariant),
                ) {
                    Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center) {
                        Text(label(choice), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
internal fun StudioToggle(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val haptics = LocalHapticManager.current
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch) {
            haptics.click()
            onChange(it)
        }.heightIn(min = 56.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

private val mixCurves = listOf("Equal power", "Smooth S", "Bass swap", "Fast drop")

@Composable
internal fun MixCurveSelector(selected: Int, onSelect: (Int) -> Unit) {
    StudioChoices("Transition curve", mixCurves.indices.toList(), selected, mixCurves::get, onSelect)
}
