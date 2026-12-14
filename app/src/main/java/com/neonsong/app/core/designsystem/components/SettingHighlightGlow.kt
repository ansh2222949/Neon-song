package com.neonsong.app.core.designsystem.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.neonsong.app.ui.theme.SquircleShape
import kotlinx.coroutines.delay

private val HighlightEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

@Composable
fun Modifier.settingHighlightGlow(
    isHighlighted: Boolean,
    shape: Shape = SquircleShape(20.dp),
): Modifier {
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val primaryColor = MaterialTheme.colorScheme.primary
    val glowAlpha = remember { Animatable(0f) }

    LaunchedEffect(isHighlighted) {
        if (isHighlighted) {
            delay(140L)
            bringIntoViewRequester.bringIntoView()
            glowAlpha.animateTo(0.85f, animationSpec = tween(220, easing = HighlightEase))
            glowAlpha.animateTo(0.32f, animationSpec = tween(420, easing = HighlightEase))
            glowAlpha.animateTo(0.75f, animationSpec = tween(360, easing = HighlightEase))
            glowAlpha.animateTo(0.28f, animationSpec = tween(520, easing = HighlightEase))
        } else if (glowAlpha.value > 0.005f) {
            glowAlpha.animateTo(0f, animationSpec = tween(260, easing = HighlightEase))
        }
    }

    return this
        .bringIntoViewRequester(bringIntoViewRequester)
        .drawWithCache {
            val stroke = Stroke(width = 1.8.dp.toPx())
            val outline = shape.createOutline(size, layoutDirection, this)
            onDrawWithContent {
                drawContent()
                val alpha = glowAlpha.value
                if (alpha > 0.01f) {
                    drawOutline(
                        outline = outline,
                        color = primaryColor.copy(alpha = alpha),
                        style = stroke,
                    )
                }
            }
        }
}

