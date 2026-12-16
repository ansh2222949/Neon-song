package com.neonsong.app.ui.settings

import com.neonsong.app.ui.common.rememberOverlayHeader
import com.neonsong.app.ui.common.scrollHeaderBody
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.ui.common.ExpressiveHeader
import com.neonsong.app.ui.common.NeonLivingCanvas
import com.neonsong.app.ui.player.LocalMusicPlayer
import com.neonsong.app.ui.theme.Backdrop
import com.neonsong.app.ui.theme.LayerBackdrop
import com.neonsong.app.ui.theme.LocalBottomChromePadding
import com.neonsong.app.ui.theme.NeonSpacing
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.rememberLayerBackdrop

/**
 * Unified Liquid Glass scaffold for Settings sub-screens.
 *
 * Uses [SubcomposeLayout] to measure the pinned [ExpressiveHeader] in the Layout pass
 * and feed exact top clearance into [content] on frame 1 with zero backwards writes.
 */
@Composable
fun SettingsGlassScaffold(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null,
    listState: LazyListState? = null,
    rotatingBackgroundEnabled: Boolean = true,
    @Suppress("UNUSED_PARAMETER") reuseParentBackdrop: Boolean = true,
    content: @Composable (contentPadding: PaddingValues, backdrop: Backdrop?) -> Unit,
) {
    val musicPlayer = LocalMusicPlayer.current
    val isGlassSupported = isLiquidGlassBackdropSupported()
    val settingsBackdrop = rememberLayerBackdrop { drawContent() }
    val backdrop: LayerBackdrop? = if (isGlassSupported) settingsBackdrop else null
    val bottomChromePadding = LocalBottomChromePadding.current
    val headerMotion = rememberOverlayHeader(listState)

    SubcomposeLayout(
        modifier = modifier.fillMaxSize(),
    ) { constraints ->
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val headerPlaceables = subcompose("settings_header") {
            ExpressiveHeader(
                motion = headerMotion,
                title = title,
                subtitle = subtitle,
                onBack = onBack,
                backdrop = backdrop,
                actions = actions ?: {},
            )
        }.map { it.measure(looseConstraints) }

        val headerHeightPx = headerPlaceables.maxOfOrNull { it.height } ?: 0
        val contentPadding = PaddingValues(
            start = NeonSpacing.ScreenHorizontal,
            end = NeonSpacing.ScreenHorizontal,
            top = headerHeightPx.toDp() + 14.dp,
            bottom = bottomChromePadding,
        )

        val bodyPlaceables = subcompose("settings_body") {
            SettingsScaffoldBodyHost(
                musicPlayer = musicPlayer,
                listState = listState,
                rotatingBackgroundEnabled = rotatingBackgroundEnabled,
                backdrop = backdrop,
                contentPadding = contentPadding,
                content = { padding, source ->
                    Box(Modifier.fillMaxSize().scrollHeaderBody(headerMotion), contentAlignment = Alignment.TopCenter) {
                        content(padding, source)
                    }
                },
            )
        }.map { it.measure(constraints) }

        layout(constraints.maxWidth, constraints.maxHeight) {
            bodyPlaceables.forEach { it.placeRelative(0, 0) }
            headerPlaceables.forEach { it.placeRelative(0, 0) }
        }
    }
}

/** Isolates high-frequency playback/scroll observations so ExpressiveHeader never recomposes on scroll. */
@Composable
private fun SettingsScaffoldBodyHost(
    musicPlayer: MusicPlayer,
    listState: LazyListState?,
    rotatingBackgroundEnabled: Boolean,
    backdrop: LayerBackdrop?,
    contentPadding: PaddingValues,
    content: @Composable (contentPadding: PaddingValues, backdrop: Backdrop?) -> Unit,
) {
    val playbackState by musicPlayer.chromeState.collectAsStateWithLifecycle()
    val isScrolling by remember(listState) {
        derivedStateOf { listState?.isScrollInProgress == true }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .liquidGlassSource(backdrop),
        contentAlignment = Alignment.TopCenter,
    ) {
        NeonLivingCanvas(
            currentTrack = playbackState.current,
            isPlaying = playbackState.isPlaying,
            isScrolling = isScrolling,
            rotatingBackgroundEnabled = rotatingBackgroundEnabled,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                content(contentPadding, null)
            }
        }
    }
}
