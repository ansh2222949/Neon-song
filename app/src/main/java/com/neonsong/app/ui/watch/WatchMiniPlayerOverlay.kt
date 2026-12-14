package com.neonsong.app.ui.watch

import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.neonsong.app.data.watch.WatchUrlAndTimeUtils
import com.neonsong.app.ui.theme.LayerBackdrop
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassChrome

private val WatchMiniShape = SquircleShape(22.dp)

/**
 * YouTube Mobile-inspired docked Watch Mini-Player bar surfaced above the bottom navigation
 * dock while browsing Watch Home / Subscriptions / Feed / Channels with a Watch video active
 * (including screen-off background playback continuation).
 */
@OptIn(UnstableApi::class)
@Composable
fun WatchMiniPlayerOverlay(
    state: WatchEngineState,
    hasNext: Boolean,
    bottomPadding: Dp,
    player: ExoPlayer? = null,
    backdrop: LayerBackdrop? = null,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val video = state.currentVideo ?: return
    val context = LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    val duration = state.durationMs.coerceAtLeast(1L)
    val progress = if (video.isLive) 1f else (state.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    var miniFrameRendered by remember(state.videoId) { mutableStateOf(false) }

    LaunchedEffect(player) {
        if (player == null) {
            miniFrameRendered = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = bottomPadding),
    ) {
        Surface(
            shape = WatchMiniShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
            tonalElevation = 8.dp,
            shadowElevation = 10.dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .clip(WatchMiniShape)
                .liquidGlassChrome(
                    shape = WatchMiniShape,
                    preset = LiquidGlassPreset.FloatingControls,
                    backdrop = backdrop,
                    accentTint = primary,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onExpand,
                ),
        ) {
            Box(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Live 16:9 mini video TextureView (YouTube Mobile style) with thumbnail fallback
                    Box(
                        modifier = Modifier
                            .width(86.dp)
                            .height(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black),
                    ) {
                        val thumb = video.thumbnailUrl ?: "https://i.ytimg.com/vi/${video.videoId}/hqdefault.jpg"
                        if (player != null) {
                            DisposableEffect(player) {
                                val listener = object : Player.Listener {
                                    override fun onRenderedFirstFrame() {
                                        miniFrameRendered = true
                                    }
                                }
                                player.addListener(listener)
                                if (state.hasRenderedFirstFrame || player.isPlaying) {
                                    miniFrameRendered = true
                                }
                                onDispose {
                                    player.removeListener(listener)
                                    miniFrameRendered = false
                                }
                            }
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    TextureView(ctx).apply {
                                        isOpaque = false
                                        layoutParams = FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                        )
                                        tag = player
                                        player.setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                                        player.setVideoTextureView(this)
                                    }
                                },
                                update = { tv ->
                                    if (tv.tag !== player) {
                                        tv.tag = player
                                        player.setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                                        player.setVideoTextureView(tv)
                                    }
                                },
                                onRelease = { tv ->
                                    tv.tag = null
                                    player.clearVideoTextureView(tv)
                                    miniFrameRendered = false
                                },
                            )
                        }
                        if (!miniFrameRendered && !state.hasRenderedFirstFrame) {
                            AsyncImage(
                                model = remember(thumb) {
                                    ImageRequest.Builder(context)
                                        .data(thumb)
                                        .crossfade(true)
                                        .build()
                                },
                                contentDescription = video.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        if (video.isLive) {
                            Surface(
                                color = Color(0xFFE53935),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(3.dp),
                            ) {
                                Text(
                                    text = "LIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }

                    // Title + Channel + elapsed
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = video.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val timeMeta = if (video.isLive) {
                            "LIVE"
                        } else if (state.durationMs > 0L) {
                            "${WatchUrlAndTimeUtils.formatDurationMs(state.positionMs)} / ${WatchUrlAndTimeUtils.formatDurationMs(state.durationMs)}"
                        } else {
                            "YouTube Watch"
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = video.channelName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = " • $timeMeta",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }

                    // Transport actions
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(primary.copy(alpha = 0.14f))
                                .clickable(onClick = onTogglePlayPause),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state.isBuffering && !state.isPlaying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = primary,
                                )
                            } else {
                                Icon(
                                    imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                                    tint = primary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }

                        if (hasNext) {
                            IconButton(
                                onClick = onNext,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SkipNext,
                                    contentDescription = "Next video",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close video",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // YouTube-style bottom progress hairline inside floating pill
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction = progress)
                            .background(if (video.isLive) Color(0xFFE53935) else primary),
                    )
                }
            }
        }
    }
}
