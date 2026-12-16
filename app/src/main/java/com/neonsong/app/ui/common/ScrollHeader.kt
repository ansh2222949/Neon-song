package com.neonsong.app.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal fun headerFraction(offset: Float, travel: Float): Float =
    if (travel > 0f) (offset / travel).coerceIn(0f, 1f) else 0f

// Finish moving sideways before the title reaches the toolbar's touch targets.
internal fun headerDockProgress(fraction: Float): Float =
    profileTitleProgress(0.32f + fraction * 1.7f, 1f)

/**
 * A header above a list consumes its own space first. On the way back it waits until the
 * list reaches the top. An overlay instead reads the actual list position, including restores
 * and scrollToItem, and never consumes a second copy of the same gesture.
 */
class HeaderMotion internal constructor(
    internal val travel: Int,
    private val position: MutableFloatState,
    private val overlay: Boolean,
    private val list: LazyListState?,
) : NestedScrollConnection {
    private val listOffset: Float
        get() = when {
            list == null -> 0f
            list.firstVisibleItemIndex > 0 -> travel.toFloat()
            else -> list.firstVisibleItemScrollOffset.coerceAtMost(travel).toFloat()
        }

    // A short list can run out of scroll before the heading reaches its resting place.
    // Move the list and header together for only that remaining distance.
    internal val extra: Float
        get() = minOf(position.floatValue * travel, travel - listOffset)

    internal val offset: Float
        get() = listOffset + extra

    private fun consume(dy: Float): Offset {
        if (dy == 0f || (overlay && list == null)) return Offset.Zero
        val before = extra
        val after = (before - dy).coerceIn(0f, travel - listOffset)
        if (before == after) return Offset.Zero
        position.floatValue = headerFraction(after, travel.toFloat())
        return Offset(0f, before - after)
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource) =
        consume(if (overlay) available.y.coerceAtLeast(0f) else available.y.coerceAtMost(0f))

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        consume(if (overlay) available.y.coerceAtMost(0f) else available.y.coerceAtLeast(0f))

    internal fun applyTo(modifier: Modifier): Modifier = if (overlay) {
        // Keep the expanded measurement for list contentPadding, even when fully collapsed.
        modifier.graphicsLayer { translationY = -offset }
    } else {
        modifier.layout { measurable, constraints ->
            val header = measurable.measure(constraints)
            val shift = offset.roundToInt()
            layout(header.width, (header.height - shift).coerceAtLeast(constraints.minHeight)) {
                header.placeRelative(0, -shift)
            }
        }
    }
}

@Composable
private fun headerTravel() = with(LocalDensity.current) {
    maxOf(54.dp.roundToPx(), 46.sp.roundToPx())
}

@Composable
internal fun rememberColumnHeader(vararg keys: Any?): HeaderMotion {
    val travel = headerTravel()
    val position = rememberSaveable(*keys) { mutableFloatStateOf(0f) }
    return remember(travel, position) { HeaderMotion(travel, position, false, null) }
}

@Composable
internal fun rememberOverlayHeader(list: LazyListState?): HeaderMotion {
    val travel = headerTravel()
    return remember(travel, list) { HeaderMotion(travel, mutableFloatStateOf(0f), true, list) }
}

internal fun Modifier.scrollHeader(motion: HeaderMotion): Modifier = motion.applyTo(this)

internal fun Modifier.scrollHeaderBody(motion: HeaderMotion): Modifier =
    nestedScroll(motion).graphicsLayer { translationY = -motion.extra }

/** One accessible heading, with fixed controls and a fading caption in the compact title slot. */
@Composable
internal fun ScrollHeaderRow(
    motion: HeaderMotion,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    color: Color = MaterialTheme.colorScheme.onSurface,
    captionColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    leading: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            Row(verticalAlignment = Alignment.CenterVertically, content = leading)
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            Text(
                title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontSize = 32.sp, lineHeight = 40.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp,
                ),
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Box {
                if (!subtitle.isNullOrBlank() && !subtitle.equals(title, ignoreCase = true)) {
                    Text(
                        subtitle, color = captionColor, style = MaterialTheme.typography.labelMedium,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) { children, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val start = children[0].measure(loose)
        val gap = 10.dp.roundToPx()
        val inset = if (start.width == 0) 0 else start.width + gap
        val end = children[1].measure(loose.copy(maxWidth = (width - inset - 76.dp.roundToPx()).coerceAtLeast(0)))
        val slot = (width - inset - end.width - if (end.width == 0) 0 else gap).coerceAtLeast(1)
        val compact = 20f / 32f
        val name = children[2].measure(loose.copy(maxWidth = minOf(width, (slot / compact).toInt())))
        val caption = children[3].measure(loose.copy(maxWidth = slot))
        val bar = maxOf(48.dp.roundToPx(), start.height, end.height, caption.height, (name.height * compact).roundToInt())
        val travel = motion.travel
        val rtl = layoutDirection == LayoutDirection.Rtl
        layout(width, bar + travel) {
            start.placeRelativeWithLayer(0, (bar - start.height) / 2) { translationY = motion.offset }
            end.placeRelativeWithLayer(width - end.width, (bar - end.height) / 2) { translationY = motion.offset }
            caption.placeRelativeWithLayer(inset, (bar - caption.height) / 2) {
                val offset = motion.offset
                alpha = (1f - offset * 2.5f / travel).coerceIn(0f, 1f)
                translationY = offset * 0.65f
            }
            name.placeRelativeWithLayer(0, 0) {
                val fraction = motion.offset / travel
                val dock = headerDockProgress(fraction)
                scaleX = 1f - (1f - compact) * dock
                scaleY = scaleX
                transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0f)
                translationX = inset * dock * if (rtl) -1f else 1f
                translationY = bar + (travel - name.height * scaleY + (travel - bar) * fraction) * 0.5f
            }
        }
    }
}
