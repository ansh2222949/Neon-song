package com.neonsong.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** Fade the entire photo and its scrim into whatever the live page is drawing underneath. */
internal fun Modifier.profilePhotoFade(start: Float) = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val mask = Brush.verticalGradient(
        start to Color.Black,
        start + (1f - start) * 0.5f to Color.Black.copy(alpha = 0.48f),
        1f to Color.Transparent,
    )
    onDrawWithContent {
        drawContent()
        drawRect(mask, blendMode = BlendMode.DstIn)
    }
}

internal fun profileTitleProgress(scrollPx: Float, travelPx: Float): Float {
    if (travelPx <= 0f) return 0f
    val t = ((scrollPx / travelPx - 0.32f) / 0.68f).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Each profile uses a single clock outside the lazy list. Scrolling back never restarts it. */
internal fun Modifier.profileReveal(
    entrance: Animatable<Float, AnimationVector1D>,
    start: Float,
) = graphicsLayer {
    val fraction = ((entrance.value - start) / (1f - start)).coerceIn(0f, 1f)
    alpha = fraction
    translationY = 14.dp.toPx() * (1f - fraction)
}
