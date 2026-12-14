package com.neonsong.app.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun MediaFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        if (selected) colors.primary else colors.surfaceContainer,
        tween(ExpressiveMotion.Quick), label = "Filter background",
    )
    val ink by animateColorAsState(
        if (selected) colors.onPrimary else colors.onSurfaceVariant,
        tween(ExpressiveMotion.Quick), label = "Filter label",
    )
    Surface(
        selected = selected,
        onClick = onClick,
        shape = CircleShape,
        color = fill,
        contentColor = ink,
        border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.48f)),
    ) {
        Box(Modifier.heightIn(min = 40.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
