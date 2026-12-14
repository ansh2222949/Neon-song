package com.neonsong.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.neonsong.app.ui.theme.SquircleShape

@Composable
internal fun MediaLoadingRows(
    label: String,
    modifier: Modifier = Modifier,
    video: Boolean = false,
    round: Boolean = false,
) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(360, easing = ExpressiveMotion.AppleEaseOut)) }
    val colors = MaterialTheme.colorScheme
    val placeholder = colors.onSurface.copy(alpha = 0.1f)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ExpressiveInlineLoadingIndicator(size = 18.dp, color = colors.primary, strokeWidth = 2.dp)
            Text(
                label, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        repeat(if (video) 2 else 6) { index ->
            Column(
                modifier = Modifier.graphicsLayer {
                    val fraction = (reveal.value * 1.5f - index * 0.1f).coerceIn(0f, 1f)
                    alpha = fraction
                    translationY = 8.dp.toPx() * (1f - fraction)
                },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (video) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(placeholder, SquircleShape(18.dp)))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        Modifier.size(if (video) 40.dp else 52.dp)
                            .background(placeholder, if (round || video) CircleShape else SquircleShape(12.dp)),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Spacer(Modifier.fillMaxWidth(0.85f - 0.12f * (index % 3)).height(13.dp).background(placeholder, CircleShape))
                        Spacer(Modifier.fillMaxWidth(0.46f).height(10.dp).background(placeholder, CircleShape))
                    }
                }
            }
        }
    }
}
