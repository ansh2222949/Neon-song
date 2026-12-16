package com.neonsong.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kyant.backdrop.Backdrop
import com.neonsong.app.ui.theme.LayerBackdrop
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.LocalLiquidGlassBackdrop
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.ui.theme.rememberLayerBackdrop

/** Only the bottom corners are rounded for smooth header bleed with Squircle curvature. */
val HeaderShape = SquircleShape(
    topStart = CornerSize(0.dp),
    topEnd = CornerSize(0.dp),
    bottomEnd = CornerSize(26.dp),
    bottomStart = CornerSize(26.dp),
)

@Composable
fun rememberExpressiveHeaderBackdrop(): LayerBackdrop? {
    return rememberLayerBackdrop {
        drawContent()
    }
}

@Composable
fun Modifier.liquidHeaderEntrance(): Modifier = profileReveal(rememberProfileEntrance())

@Composable
fun ExpressiveHeader(
    title: String,
    motion: HeaderMotion,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backdrop: Backdrop? = LocalLiquidGlassBackdrop.current,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    secondaryContentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
    actions: @Composable RowScope.() -> Unit = {},
) {
    val songAccent = ArtworkPaletteCache.activeSongPalette.value?.primary ?: MaterialTheme.colorScheme.primary
    val fullDark = com.neonsong.app.ui.theme.LocalFullDarkAmoled.current
    val isDark = LocalIsDarkTheme.current
    val isGlassActive = LocalLiquidGlass.current &&
        backdrop != null &&
        isLiquidGlassBackdropSupported()

    Box(modifier.fillMaxWidth().liquidHeaderEntrance().scrollHeader(motion).zIndex(1f)) {
        Surface(
            shape = HeaderShape,
            color = if (isGlassActive) {
                Color.Transparent
            } else {
                MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.88f else 0.94f)
            },
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = null,
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (fullDark) 0.dp else if (isDark) 12.dp else 6.dp,
                    shape = HeaderShape,
                    ambientColor = songAccent.copy(alpha = 0.22f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.42f else 0.16f),
                    clip = false,
                )
                .then(
                    if (isGlassActive && backdrop != null) {
                        Modifier.liquidGlassChrome(
                            shape = HeaderShape,
                            enabled = true,
                            preset = LiquidGlassPreset.Header,
                            backdrop = backdrop,
                            accentTint = Color.Unspecified, // Lets subtle song-reactive tint apply automatically
                        )
                    } else {
                        Modifier.liquidGlassSurface(
                            shape = HeaderShape,
                            borderWidth = 0.9.dp,
                            accentTint = Color.Unspecified,
                            alphaScale = 1.35f,
                        )
                    },
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawWithCache {
                        if (fullDark) return@drawWithCache onDrawBehind { }
                        val topSheenBrush = Brush.verticalGradient(
                            0.0f to Color.White.copy(alpha = if (isDark) 0.12f else 0.18f),
                            0.35f to Color.White.copy(alpha = 0.02f),
                            1.0f to Color.Transparent,
                        )
                        val glowRadius = (size.width * 0.85f).coerceAtLeast(1f)
                        val glowBrush = Brush.radialGradient(
                            colors = listOf(
                                songAccent.copy(alpha = if (isDark) 0.08f else 0.05f),
                                songAccent.copy(alpha = if (isDark) 0.02f else 0.01f),
                                Color.Transparent,
                            ),
                            center = Offset(size.width * 0.75f, 0f),
                            radius = glowRadius,
                        )
                        val shimmerWidth = size.width * 0.35f
                        val shimmerCenter = size.width * 0.6f
                        val shimmerBrush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = if (isDark) 0.07f else 0.12f),
                                Color.Transparent,
                            ),
                            startX = shimmerCenter - shimmerWidth / 2f,
                            endX = shimmerCenter + shimmerWidth / 2f,
                        )
                        val shimmerHeight = 2.dp.toPx()

                        onDrawBehind {
                            drawRect(brush = topSheenBrush)
                            drawCircle(brush = glowBrush, radius = glowRadius)
                            drawRect(brush = shimmerBrush, size = Size(size.width, shimmerHeight))
                        }
                    }
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    )
                    .padding(top = 6.dp, bottom = 10.dp),
            ) {
                ScrollHeaderRow(
                    motion = motion,
                    title = title,
                    subtitle = subtitle,
                    color = contentColor,
                    captionColor = secondaryContentColor,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    leading = {
                        if (onBack != null) {
                            LiquidGlassIconButton(
                                onClick = onBack,
                                modifier = Modifier.size(40.dp),
                                accentTint = Color.Unspecified,
                                contentDescription = "Back",
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = contentColor,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        } else {
                            NeonAppLogo(size = 36.dp)
                        }
                    },
                    actions = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            content = actions,
                        )
                    },
                )
            }
        }
    }
}

@Composable
fun HeaderActionIcon(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
) {
    LiquidGlassIconButton(
        onClick = onClick,
        modifier = Modifier.size(40.dp),
        contentDescription = contentDescription,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}
