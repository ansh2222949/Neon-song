package com.neonsong.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Both placements render the same movable surface, with one decoder and one audio clock.
internal class MusicVideoPresentation(
    val canvas: Boolean,
    val surface: @Composable (Modifier, VideoScalingMode) -> Unit,
    val offset: MutableLongState,
    val setCanvas: (Boolean) -> Unit,
    val pip: () -> Unit,
)

internal val LocalMusicVideo = compositionLocalOf<MusicVideoPresentation?> { null }

@Composable
internal fun CanvasVideoActions(
    video: MusicVideoPresentation,
    modifier: Modifier,
    quality: () -> Unit,
    fullscreen: () -> Unit,
) {
    Row(
        modifier.background(Color.Black.copy(alpha = .54f), CircleShape).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconButton(onClick = { video.setCanvas(false) }) {
            Icon(Icons.Filled.AspectRatio, "Fit video in player", tint = Color.White)
        }
        IconButton(onClick = quality) {
            Icon(Icons.Filled.HighQuality, "Video quality", tint = Color.White)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            IconButton(onClick = video.pip) {
                Icon(Icons.Filled.PictureInPictureAlt, "Picture in picture", tint = Color.White)
            }
        }
        IconButton(onClick = fullscreen) {
            Icon(Icons.Filled.Fullscreen, "Fullscreen video", Modifier.size(26.dp), tint = Color.White)
        }
    }
}
