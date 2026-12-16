package com.neonsong.app.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kyant.backdrop.Backdrop
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.liquidGlassChrome

internal fun LazyListState.heroScroll(travel: Float): Float =
    if (firstVisibleItemIndex > 0) travel else firstVisibleItemScrollOffset.toFloat().coerceAtMost(travel)

/** Wrap a wide heading once, before scrolling, so a crowded toolbar can keep readable type. */
internal fun heroWrapWidth(expanded: Float, available: Float, fontSize: Float): Float =
    (available * fontSize / 13.5f).coerceIn(expanded * 0.60f, expanded)

/** The list reserves the measured height. This single heading stays alive after item zero is recycled. */
@Composable
internal fun BoxScope.MovingProfileTitle(
    title: String,
    style: TextStyle,
    list: LazyListState,
    top: Dp,
    travel: Float,
    inset: Dp,
    toolbarStart: Dp,
    toolbarEnd: Dp,
    entrance: () -> Float,
    onHeight: (Int) -> Unit,
    maxWidth: Dp = 860.dp,
) {
    val heroInk = MaterialTheme.colorScheme.onBackground
    val headerInk = MaterialTheme.colorScheme.onSurface
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val centered = style.textAlign == TextAlign.Center
    val textScale = MaterialTheme.typography.titleMedium.fontSize.value / style.fontSize.value
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).zIndex(11f)
            .adaptiveContentWidth(maxWidth).safeHorizontalContentPadding().padding(horizontal = inset),
        contentAlignment = if (centered) Alignment.TopCenter else Alignment.TopStart,
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val start = toolbarStart - inset
        val end = toolbarEnd - inset
        val wrapWidth = if (centered) this.maxWidth else heroWrapWidth(
            this.maxWidth.value, (this.maxWidth - start - end).value, style.fontSize.value,
        ).dp
        BasicText(
            text = title,
            style = style,
            color = { lerp(heroInk, headerInk, profileHeaderProgress(list.heroScroll(travel), travel)) },
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = wrapWidth)
                .semantics { heading() }
                .onSizeChanged { onHeight(it.height) }
                .graphicsLayer {
                    val scroll = list.heroScroll(travel)
                    val p = profileTitleProgress(scroll, travel)
                    val available = (widthPx - (start + end).toPx()).coerceAtLeast(1f)
                    val compact = minOf(textScale, available / size.width, 46.dp.toPx() / size.height)
                    val pivot = if (centered) 0.5f else if (rtl) 1f else 0f
                    transformOrigin = TransformOrigin(pivot, 0f)
                    scaleX = 1f + (compact - 1f) * p
                    scaleY = scaleX
                    val dx = if (centered) centeredTitleOffset(widthPx, size.width * compact, start.toPx(), rtl)
                        else start.toPx() * if (rtl) -1f else 1f
                    translationX = dx * p
                    translationY = top.toPx() - scroll - size.height * compact * p / 2f +
                        ExpressiveMotion.ProfileTravel.toPx() * (1f - entrance())
                    alpha = entrance()
                },
        )
    }
}

/** Music and video playlists share a back button and a single cover-to-toolbar heading. */
@Composable
internal fun BoxScope.PlaylistHeroBar(
    title: String,
    loaded: Boolean,
    list: LazyListState,
    barHeight: Dp,
    top: Dp,
    backdrop: Backdrop?,
    onBack: () -> Unit,
    onHeight: (Int) -> Unit,
    video: Boolean = false,
) {
    val entrance = rememberProfileEntrance(title)
    val titleTop = if (loaded) top else barHeight - 32.dp
    val travel = with(LocalDensity.current) { (titleTop - barHeight + 32.dp).toPx().coerceAtLeast(0f) }
    Box(Modifier.fillMaxWidth().height(barHeight).zIndex(2f)) {
        Surface(
            modifier = Modifier.matchParentSize()
                .graphicsLayer { alpha = if (loaded) profileHeaderProgress(list.heroScroll(travel), travel) else 1f }
                .liquidGlassChrome(shape = HeaderShape, preset = LiquidGlassPreset.Header, backdrop = backdrop),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
            shape = HeaderShape,
        ) {}
        Box(Modifier.align(Alignment.BottomStart).safeHorizontalContentPadding().padding(12.dp)) {
            HeaderActionIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
        }
        if (!loaded) {
            androidx.compose.material3.Text(
                title, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.BottomStart).safeHorizontalContentPadding()
                    .padding(start = 68.dp, end = 16.dp, bottom = 20.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (loaded) {
        val base = if (video || title.length > 23) MaterialTheme.typography.headlineMedium
            else MaterialTheme.typography.displaySmall
        MovingProfileTitle(
            title = title,
            style = base.copy(
                fontWeight = FontWeight.Black, letterSpacing = (-0.8).sp,
                textAlign = if (video) TextAlign.Center else TextAlign.Start,
            ),
            list = list, top = titleTop, travel = travel,
            inset = if (video) 36.dp else 18.dp,
            toolbarStart = 66.dp, toolbarEnd = 18.dp,
            entrance = { entrance.value }, onHeight = onHeight,
            maxWidth = if (video) 900.dp else 860.dp,
        )
    }
}
