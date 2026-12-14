package com.neonsong.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Activity-scoped so navigating back to the feed never replays the launch. */
internal class HomeLogoFlight(enabled: Boolean) {
    val progress = Animatable(if (enabled) 0f else 1f)
    var finished by mutableStateOf(!enabled)
    var exiting by mutableStateOf(false)
    var released by mutableStateOf(false)
    var destination by mutableStateOf(Rect.Zero)
}

internal val LocalHomeLogoFlight = compositionLocalOf<HomeLogoFlight?> { null }

internal fun homeSlotProgress(flight: Float): Float {
    val t = ((flight - 0.28f) / 0.65f).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Keep the landing bounds stationary. Only the title moves as the icon approaches. */
@Composable
internal fun Modifier.makeRoomForHomeLogo(): Modifier {
    val flight = LocalHomeLogoFlight.current ?: return this
    if (flight.finished) return this
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    return graphicsLayer {
        val gap = homeSlotProgress(flight.progress.value)
        translationX = (if (rtl) 42.dp else (-42).dp).toPx() * (1f - gap)
    }
}

@Composable
internal fun HomeHeaderLogo() {
    val flight = LocalHomeLogoFlight.current
    val landing = if (flight != null && !flight.finished) {
        Modifier.onGloballyPositioned { flight.destination = it.boundsInWindow() }
            .graphicsLayer { alpha = if (flight.finished) 1f else 0f }
    } else Modifier
    NeonAppLogo(modifier = landing.clearAndSetSemantics {}, size = 34.dp)
}

/** The header is clipped to its glass shape, so fly a single copy above the navigation host. */
@Composable
internal fun HomeLogoHost(flight: HomeLogoFlight, content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        content()
        if (!flight.finished) {
            // Some devices skip the platform exit callback on warm starts.
            LaunchedEffect(flight) {
                delay(1_600)
                flight.finished = true
            }
            if (flight.exiting && !flight.destination.isEmpty) {
                val progress = flight.progress
                val platformCrop = NeonBrand.photo == null && NeonBrand.AppIconRes == com.neonsong.app.R.drawable.beru_icon_3d
                var source by remember { mutableStateOf(Rect.Zero) }
                LaunchedEffect(flight.released) {
                    if (!flight.released) return@LaunchedEffect
                    progress.animateTo(1f, tween(460, easing = FastOutSlowInEasing))
                    flight.finished = true
                }
                NeonAppLogo(
                    size = 192.dp,
                    modifier = Modifier.align(Alignment.Center).clearAndSetSemantics {}
                        .onGloballyPositioned { source = it.boundsInWindow() }
                        .graphicsLayer {
                            clip = true
                            shape = CircleShape
                            val to = flight.destination
                            if (source.isEmpty || to.isEmpty) {
                                alpha = 0f
                            } else {
                                val t = progress.value
                                val distance = to.center - source.center
                                translationX = distance.x * t * (0.76f + 0.24f * t)
                                translationY = distance.y * t
                                scaleX = 1f + (to.width / source.width - 1f) * t
                                scaleY = scaleX
                            }
                        }
                        .graphicsLayer {
                            // The platform masks the central two thirds of the splash artwork.
                            // Zoom back out to the full picture while the logo moves.
                            scaleX = if (platformCrop) 1f + 0.5f * (1f - progress.value) else 1f
                            scaleY = scaleX
                        },
                )
            }
        }
    }
}
