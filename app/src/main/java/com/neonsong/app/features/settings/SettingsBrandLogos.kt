package com.neonsong.app.features.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.NeonBrand
import com.neonsong.app.ui.theme.ExpressivePillShape
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.SquircleShape

enum class SettingsBrandLogo {
    YOUTUBE_MUSIC,
    SPOTIFY,
    DISCORD,
    LAST_FM,
    NEON_GATEWAY,
    NEON_SONG,
}

private val BrandBadgeShape = SquircleShape(10.dp)

@Composable
fun SettingsBrandBadge(
    logo: SettingsBrandLogo,
    size: Dp = 34.dp,
    modifier: Modifier = Modifier,
) {
    when (logo) {
        SettingsBrandLogo.NEON_SONG -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(BrandBadgeShape)
                    .background(Color(0xFF0A0C12)),
                contentAlignment = Alignment.Center,
            ) {
                com.neonsong.app.ui.common.NeonAppLogo(size = size, shape = BrandBadgeShape)
            }
        }

        SettingsBrandLogo.YOUTUBE_MUSIC -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(BrandBadgeShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFFFF1744), Color(0xFFD50000)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(size * 0.64f)) {
                    val c = Offset(this.size.width / 2f, this.size.height / 2f)
                    val outerR = this.size.minDimension * 0.48f
                    val innerR = this.size.minDimension * 0.30f
                    drawCircle(
                        color = Color.White,
                        radius = outerR,
                        center = c,
                        style = Stroke(width = this.size.minDimension * 0.085f),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.22f),
                        radius = innerR,
                        center = c,
                    )
                    val triSize = this.size.minDimension * 0.24f
                    val path = Path().apply {
                        moveTo(c.x - triSize * 0.38f, c.y - triSize * 0.56f)
                        lineTo(c.x + triSize * 0.64f, c.y)
                        lineTo(c.x - triSize * 0.38f, c.y + triSize * 0.56f)
                        close()
                    }
                    drawPath(path, color = Color.White)
                }
            }
        }

        SettingsBrandLogo.SPOTIFY -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(BrandBadgeShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF1ED760), Color(0xFF169C46)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(size * 0.62f)) {
                    val w = this.size.width
                    val h = this.size.height
                    val stroke1 = Stroke(width = w * 0.13f, cap = StrokeCap.Round)
                    val stroke2 = Stroke(width = w * 0.11f, cap = StrokeCap.Round)
                    val stroke3 = Stroke(width = w * 0.095f, cap = StrokeCap.Round)

                    val p1 = Path().apply {
                        moveTo(w * 0.14f, h * 0.34f)
                        quadraticTo(w * 0.50f, h * 0.18f, w * 0.86f, h * 0.38f)
                    }
                    val p2 = Path().apply {
                        moveTo(w * 0.19f, h * 0.55f)
                        quadraticTo(w * 0.50f, h * 0.42f, w * 0.81f, h * 0.58f)
                    }
                    val p3 = Path().apply {
                        moveTo(w * 0.25f, h * 0.75f)
                        quadraticTo(w * 0.50f, h * 0.65f, w * 0.75f, h * 0.77f)
                    }
                    drawPath(p1, Color(0xFF0A140D), style = stroke1)
                    drawPath(p2, Color(0xFF0A140D), style = stroke2)
                    drawPath(p3, Color(0xFF0A140D), style = stroke3)
                }
            }
        }

        SettingsBrandLogo.DISCORD -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(BrandBadgeShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF6B77FF), Color(0xFF5865F2)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(size * 0.64f)) {
                    val w = this.size.width
                    val h = this.size.height
                    // Authentic stylized Clyde silhouette
                    val body = Path().apply {
                        moveTo(w * 0.20f, h * 0.24f)
                        quadraticTo(w * 0.33f, h * 0.17f, w * 0.39f, h * 0.17f)
                        lineTo(w * 0.42f, h * 0.23f)
                        lineTo(w * 0.58f, h * 0.23f)
                        lineTo(w * 0.61f, h * 0.17f)
                        quadraticTo(w * 0.67f, h * 0.17f, w * 0.80f, h * 0.24f)
                        cubicTo(w * 0.90f, h * 0.44f, w * 0.90f, h * 0.68f, w * 0.84f, h * 0.79f)
                        quadraticTo(w * 0.74f, h * 0.85f, w * 0.64f, h * 0.85f)
                        lineTo(w * 0.59f, h * 0.76f)
                        quadraticTo(w * 0.50f, h * 0.79f, w * 0.41f, h * 0.76f)
                        lineTo(w * 0.36f, h * 0.85f)
                        quadraticTo(w * 0.26f, h * 0.85f, w * 0.16f, h * 0.79f)
                        cubicTo(w * 0.10f, h * 0.68f, w * 0.10f, h * 0.44f, w * 0.20f, h * 0.24f)
                        close()
                    }
                    drawPath(body, color = Color.White)
                    val eyeR = w * 0.088f
                    drawCircle(color = Color(0xFF5865F2), radius = eyeR, center = Offset(w * 0.37f, h * 0.53f))
                    drawCircle(color = Color(0xFF5865F2), radius = eyeR, center = Offset(w * 0.63f, h * 0.53f))
                }
            }
        }

        SettingsBrandLogo.LAST_FM -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(BrandBadgeShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFFE31B23), Color(0xFFB8000A)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(size * 0.64f)) {
                    val w = this.size.width
                    val h = this.size.height
                    // Stylized double audio-scrobble stem emblem ("as" audio mark)
                    val stroke = Stroke(width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val leftLoop = Path().apply {
                        moveTo(w * 0.44f, h * 0.48f)
                        cubicTo(w * 0.38f, h * 0.34f, w * 0.16f, h * 0.36f, w * 0.16f, h * 0.55f)
                        cubicTo(w * 0.16f, h * 0.74f, w * 0.38f, h * 0.76f, w * 0.46f, h * 0.58f)
                        lineTo(w * 0.56f, h * 0.34f)
                        cubicTo(w * 0.62f, h * 0.22f, w * 0.82f, h * 0.22f, w * 0.84f, h * 0.36f)
                    }
                    val rightTail = Path().apply {
                        moveTo(w * 0.60f, h * 0.50f)
                        quadraticTo(w * 0.84f, h * 0.52f, w * 0.84f, h * 0.66f)
                        cubicTo(w * 0.84f, h * 0.78f, w * 0.64f, h * 0.78f, w * 0.58f, h * 0.68f)
                    }
                    drawPath(leftLoop, Color.White, style = stroke)
                    drawPath(rightTail, Color.White, style = stroke)
                }
            }
        }

        SettingsBrandLogo.NEON_GATEWAY -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(BrandBadgeShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF00E5FF), Color(0xFF536DFE)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(size * 0.62f)) {
                    val w = this.size.width
                    val h = this.size.height
                    val barW = w * 0.13f
                    val heights = floatArrayOf(0.42f, 0.78f, 0.56f, 0.88f, 0.38f)
                    val gap = (w - barW * heights.size) / (heights.size - 1)
                    heights.forEachIndexed { index, frac ->
                        val bh = h * frac
                        val x = index * (barW + gap)
                        val y = (h - bh) / 2f
                        drawRoundRect(
                            color = Color(0xFF06101F),
                            topLeft = Offset(x, y),
                            size = Size(barW, bh),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f, barW / 2f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsFullNamePopup(
    visible: Boolean,
    title: String,
    subtitle: String = "",
    value: String? = null,
    icon: ImageVector? = null,
    iconContainer: Color = MaterialTheme.colorScheme.primaryContainer,
    iconTint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    iconContent: (@Composable () -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    val isDark = LocalIsDarkTheme.current
    val surfaceColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.98f)
    }
    Popup(
        alignment = Alignment.TopCenter,
        offset = IntOffset(0, -18),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        Surface(
            shape = SquircleShape(20.dp),
            color = surfaceColor,
            shadowElevation = 14.dp,
            border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f)),
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(min = 210.dp, max = 330.dp)
                .clickable(onClick = onDismiss),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (iconContent != null) {
                    iconContent()
                } else if (icon != null) {
                    GroupIconBadge(
                        icon = icon,
                        container = iconContainer,
                        tint = iconTint,
                        size = 32.dp,
                        iconSize = 17.dp,
                    )
                }
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!value.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Surface(
                            shape = ExpressivePillShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = value,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    if (subtitle.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
