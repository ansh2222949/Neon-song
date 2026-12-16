package com.neonsong.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.unit.Dp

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

/** Bring the toolbar in only during the last third of the title's travel. */
internal fun profileHeaderProgress(scrollPx: Float, travelPx: Float): Float {
    if (travelPx <= 0f) return 0f
    return ((scrollPx / travelPx - 0.66f) / 0.34f).coerceIn(0f, 1f)
}

/** Offset of a centered label when its leading edge reaches the header artwork. */
internal fun centeredTitleOffset(width: Float, compactWidth: Float, start: Float, rtl: Boolean): Float {
    val offset = start - (width - compactWidth) / 2f
    return if (rtl) -offset else offset
}

/** Keep the hero, labels and actions on the same clock, even when data arrives late. */
@Composable
internal fun rememberProfileEntrance(vararg keys: Any?, ready: Boolean = true): Animatable<Float, AnimationVector1D> {
    val entrance = remember(*keys) { Animatable(0f) }
    LaunchedEffect(entrance, ready) {
        if (ready && entrance.value < 1f) entrance.animateTo(1f, ExpressiveMotion.ProfileTween)
    }
    return entrance
}

internal fun profileRevealFraction(progress: Float, start: Float): Float =
    ((progress - start) / (1f - start)).coerceIn(0f, 1f)

internal fun profileRowStart(index: Int): Float = 0.42f + 0.06f * index.coerceIn(0, 5)

internal fun profileArtworkScale(progress: Float, zoom: Float = 0.07f): Float =
    1f + (1f - progress.coerceIn(0f, 1f)) * zoom

internal fun Modifier.profileReveal(
    entrance: Animatable<Float, AnimationVector1D>,
    start: Float = 0f,
    travel: Dp = ExpressiveMotion.ProfileTravel,
) = graphicsLayer {
    val fraction = profileRevealFraction(entrance.value, start)
    alpha = fraction
    translationY = travel.toPx() * (1f - fraction)
}

/** Lazy prefetch can compose a section long before it is visible. Save only the seen
 * flag with the item's key and remove the observer and layer once it has settled. */
@Composable
internal fun Modifier.revealOnFirstVisible(start: Float = 0f): Modifier {
    var seen by rememberSaveable { mutableStateOf(false) }
    var settled by remember { mutableStateOf(seen) }
    if (settled) return this

    val entrance = remember { Animatable(0f) }
    val observed = if (seen) {
        LaunchedEffect(entrance) {
            entrance.animateTo(1f, ExpressiveMotion.ProfileTween)
            settled = true
        }
        this
    } else {
        onVisibilityChanged(minDurationMs = 0, minFractionVisible = 0.01f) { if (it) seen = true }
    }
    return observed.profileReveal(entrance, start)
}

/** Reveal a whole shelf together, keeping the lazy list's original key and content type. */
internal fun LazyListScope.revealingItem(
    key: Any,
    contentType: Any? = null,
    start: Float = 0f,
    content: @Composable () -> Unit,
) {
    item(key, contentType) {
        Column(Modifier.revealOnFirstVisible(start)) { content() }
    }
}
