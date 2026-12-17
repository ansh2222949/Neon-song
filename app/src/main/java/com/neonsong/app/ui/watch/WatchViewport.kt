package com.neonsong.app.ui.watch

import android.content.pm.ActivityInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.media3.common.VideoSize

internal fun watchOrientation(
    original: Int,
    fullscreen: Boolean,
    returningToPhone: Boolean,
    windowed: Boolean,
): Int = when {
    windowed -> original
    fullscreen -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    returningToPhone -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
    else -> original
}

internal fun VideoSize.displayRatio(): Float {
    if (width <= 0 || height <= 0) return 16f / 9f
    return (width * pixelWidthHeightRatio / height).takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
}

@Composable
internal fun WatchTransportButton(
    icon: ImageVector,
    label: String,
    fullscreen: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.Black.copy(alpha = if (fullscreen) .48f else .32f),
        border = BorderStroke(.75.dp, Color.White.copy(alpha = .24f)),
        modifier = Modifier.size(if (fullscreen) 56.dp else 48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size(if (fullscreen) 30.dp else 26.dp))
        }
    }
}
