package com.neonsong.app.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neonsong.app.R
import com.neonsong.app.ui.theme.GlassCircularProgressIndicator
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import kotlin.math.abs

private val LoaderCardShape = SquircleShape(NeonTokens.SectionRadius)
private val WaveHeights = floatArrayOf(.24f, .4f, .66f, .38f, .86f, .52f, 1f, .52f, .86f, .38f, .66f, .4f, .24f)

@Composable
fun ExpressiveLoadingIndicator(
    modifier: Modifier = Modifier,
    message: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val ink = remember(colors.onSurface, colors.primary) {
        Brush.horizontalGradient(listOf(colors.onSurface, colors.primary))
    }
    Column(
        modifier = modifier
            .liquidGlassSurface(shape = LoaderCardShape, borderWidth = 0.8.dp)
            .padding(horizontal = 26.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "NEON",
            style = MaterialTheme.typography.headlineMedium.copy(
                brush = ink,
                fontWeight = FontWeight.Black,
                letterSpacing = 6.sp,
            ),
            maxLines = 1,
            modifier = Modifier.padding(start = 6.dp),
        )
        Spacer(Modifier.height(8.dp))
        NeonLoadingWave(Modifier.width(100.dp).height(20.dp))
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A single draw-phase pulse. The wordmark and surrounding card stay still. */
@Composable
internal fun NeonLoadingWave(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val loading = stringResource(R.string.neon_loading)
    val pulse = rememberInfiniteTransition(label = "Loading wave").animateFloat(
        initialValue = -0.3f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(tween(1450, easing = LinearEasing)),
        label = "Wave position",
    )
    Spacer(
        modifier.progressSemantics().semantics { contentDescription = loading }
            .drawWithCache {
                val step = size.width / WaveHeights.size
                val stroke = minOf(step * 0.58f, 4.dp.toPx(), size.height)
                val amplitude = (size.height - stroke) / 2f
                onDrawBehind {
                    val position = pulse.value
                    for (i in WaveHeights.indices) {
                        val x = (i + 0.5f) * step
                        val proximity = (1f - abs(i.toFloat() / WaveHeights.lastIndex - position) / 0.3f).coerceAtLeast(0f)
                        val gain = proximity * proximity * (3f - 2f * proximity)
                        val half = amplitude * WaveHeights[i] * (0.38f + 0.62f * gain)
                        drawLine(color, Offset(x, center.y - half), Offset(x, center.y + half),
                            strokeWidth = stroke, cap = StrokeCap.Round, alpha = 0.45f + 0.55f * gain)
                    }
                }
            },
    )
}

/** Compact shared loader for pagination, buttons and row-level work. */
@Composable
fun ExpressiveInlineLoadingIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 22.dp,
    strokeWidth: Dp = 2.5.dp,
) {
    GlassCircularProgressIndicator(
        modifier = modifier.size(size),
        color = color,
        strokeWidth = strokeWidth,
    )
}
