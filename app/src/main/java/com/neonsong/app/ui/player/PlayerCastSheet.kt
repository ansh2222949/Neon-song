package com.neonsong.app.ui.player

import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.mediarouter.app.MediaRouteButton
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.google.android.gms.cast.framework.CastButtonFactory
import com.neonsong.app.R
import com.neonsong.app.playback.cast.CastHub
import com.neonsong.app.playback.cast.CastHubState
import com.neonsong.app.playback.cast.CastSourceMode
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.util.LocalHapticManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class CastControlViewModel @Inject constructor(
    val castHub: CastHub,
) : ViewModel()

/**
 * Rich Liquid Glass Cast Control Sheet supporting Google Chromecast, instant LAN Apple-style TV
 * Web Display (`/tv`), synced TV lyrics toggle, Music Video & Watch Mode casting, companion audio
 * routing, and live synchronized transport/quality controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastControlSheet(
    onDismiss: () -> Unit,
    isMusicVideoActiveInPlayer: Boolean = false,
    onSetMusicVideoActiveInPlayer: ((Boolean) -> Unit)? = null,
    watchQualityLabel: String? = null,
    onOpenWatchQuality: (() -> Unit)? = null,
    viewModel: CastControlViewModel = hiltViewModel(),
) {
    val castHub = viewModel.castHub
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val hapticManager = LocalHapticManager.current
    val liveCastState = castHub.state.collectAsStateWithLifecycle()
    val ui by remember(liveCastState) {
        derivedStateOf(structuralEqualityPolicy()) { liveCastState.value.withoutProgress() }
    }

    LaunchedEffect(castHub) {
        castHub.initialize()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    com.neonsong.app.ui.common.BindSmoothModalBottomSheet(sheetState)
    var routeButton by remember { mutableStateOf<MediaRouteButton?>(null) }
    val television = com.neonsong.app.ui.desktop.LocalTvRemote.current
    var phoneRemote by remember { mutableStateOf(false) }
    if (phoneRemote) {
        ModalBottomSheet(onDismissRequest = { phoneRemote = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            com.neonsong.app.ui.desktop.DesktopRemoteContent(
                padding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                model = television ?: hiltViewModel(key = "neon-tv-remote"),
                tv = true,
            )
        }
        return
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = SquircleShape(28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header + Quality Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (ui.isAnyCastActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (ui.isAnyCastActive) Icons.Filled.CastConnected else Icons.Filled.Cast,
                        contentDescription = null,
                        tint = if (ui.isAnyCastActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.cast_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when {
                            ui.isCastingToChromecast -> "Connected to ${ui.chromecastDeviceName}"
                            ui.isTvDisplayRunning && ui.connectedTvClients > 0 ->
                                "Synced • ${ui.connectedTvClients} TV screen${if (ui.connectedTvClients == 1) "" else "s"} connected"
                            ui.isTvDisplayRunning -> "TV Display server live on Wi-Fi"
                            else -> "Chromecast, Smart TV, or browser"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (ui.isAnyCastActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (ui.qualityBadge.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = ui.qualityBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (!ui.error.isNullOrBlank()) {
                Surface(
                    shape = SquircleShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = ui.error.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = castHub::clearError, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Now-Casting Hero Control Card (shown whenever Music or Watch media is active)
            if (ui.activeSourceMode != CastSourceMode.NONE && ui.title.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            shape = SquircleShape(20.dp),
                            borderWidth = 0.85.dp,
                            accentTint = if (ui.isAnyCastActive) MaterialTheme.colorScheme.primary else Color.Unspecified,
                            alphaScale = 1.05f,
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(SquircleShape(13.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!ui.artworkUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = remember(ui.artworkUrl) {
                                        ImageRequest.Builder(context).data(ui.artworkUrl).crossfade(true).build()
                                    },
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(54.dp),
                                )
                            } else {
                                Icon(Icons.Filled.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                ) {
                                    Text(
                                        text = when {
                                            ui.activeSourceMode == CastSourceMode.WATCH -> "WATCH"
                                            ui.isVideoActive -> "MUSIC VIDEO"
                                            else -> "MUSIC"
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                if (ui.isBuffering) {
                                    Text(
                                        text = "Buffering...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = ui.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = ui.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { hapticManager.click(); castHub.skipPreviousActivePlayback() }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous")
                            }
                            Surface(
                                onClick = { hapticManager.click(); castHub.toggleActivePlayPause() },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (ui.isPlaying) "Pause" else "Play",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                            }
                            IconButton(onClick = { hapticManager.click(); castHub.skipNextActivePlayback() }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.SkipNext, contentDescription = "Next")
                            }
                        }
                    }

                    CastSheetProgressBar(
                        positionMs = { liveCastState.value.positionMs },
                        durationMs = ui.durationMs,
                        onSeek = castHub::seekActivePlayback,
                    )
                }
            }

            com.neonsong.app.ui.theme.GlassTonalActionButton(
                { phoneRemote = true }, Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Tv, null)
                Spacer(Modifier.width(8.dp))
                Text(if (television?.player != null) "Connected · Control Neon Song TV" else "Connect to Neon Song TV")
            }

            // Target 1: Google Chromecast / Google TV
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        shape = SquircleShape(18.dp),
                        borderWidth = if (ui.isCastingToChromecast) 1.1.dp else 0.75.dp,
                        accentTint = if (ui.isCastingToChromecast) MaterialTheme.colorScheme.primary else Color.Unspecified,
                        alphaScale = 1.0f,
                        interactive = true,
                        onClick = {
                            if (ui.isChromecastAvailable) {
                                routeButton?.performClick()
                            } else {
                                Toast.makeText(context, R.string.cast_unavailable, Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (ui.isChromecastAvailable) {
                        AndroidView(
                            modifier = Modifier.size(40.dp),
                            factory = { viewContext ->
                                MediaRouteButton(viewContext).apply {
                                    background = null
                                    setAlwaysVisible(true)
                                    CastButtonFactory.setUpMediaRouteButton(viewContext, this)
                                    routeButton = this
                                }
                            },
                        )
                    } else {
                        Icon(
                            Icons.Filled.Cast,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (ui.isCastingToChromecast) "Chromecast • ${ui.chromecastDeviceName}" else "Chromecast & Google TV",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            ui.isCastingToChromecast -> "Tap to switch device or speaker group"
                            ui.isChromecastAvailable -> "Tap to select your TV or Nest speaker"
                            else -> stringResource(R.string.cast_unavailable)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (ui.isCastingToChromecast) {
                    Surface(
                        onClick = { hapticManager.click(); castHub.disconnectChromecast() },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Text(
                            text = "Stop",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            if (ui.isCastingToChromecast && ui.usesDefaultMediaReceiver) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            shape = SquircleShape(14.dp),
                            borderWidth = 0.7.dp,
                            alphaScale = 0.85f,
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Google Default Receiver Active (CC1AD845)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Without a Cast Developer ID (NEONSONG_CAST_RECEIVER_ID), Google TV shows Google's built-in screen (lyrics subtitles only show during Video). Turn ON Smart TV Display below and open the URL in a Google TV browser for full Apple Lyrics UI.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!ui.isTvDisplayRunning) {
                        Surface(
                            onClick = { hapticManager.click(); castHub.setTvDisplayEnabled(true) },
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "Show URL",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            // Target 2: Smart TV / Apple-Style Liquid Glass Web Display (/tv)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        shape = SquircleShape(18.dp),
                        borderWidth = if (ui.isTvDisplayRunning) 1.1.dp else 0.75.dp,
                        accentTint = if (ui.isTvDisplayRunning) Color(0xFF38BDF8) else Color.Unspecified,
                        alphaScale = 1.0f,
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF38BDF8).copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tv,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Smart TV & Browser Display",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (ui.isTvDisplayRunning) {
                                if (ui.connectedTvClients > 0) "${ui.connectedTvClients} connected • Live Apple Lyrics UI"
                                else "Open the URL below in any TV / laptop browser"
                            } else {
                                "Full animated Lyrics, Duet L/R, Quality & Video on any TV"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = ui.isTvDisplayRunning,
                        onCheckedChange = { enabled ->
                            hapticManager.click()
                            castHub.setTvDisplayEnabled(enabled)
                        },
                    )
                }

                AnimatedVisibility(visible = ui.isTvDisplayRunning && !ui.tvDisplayUrl.isNullOrBlank()) {
                    val tvUrl = ui.tvDisplayUrl.orEmpty()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SquircleShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f))
                            .clickable {
                                clipboard.setText(AnnotatedString(tvUrl))
                                Toast.makeText(context, "Private TV link copied", Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = tvUrl,
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(tvUrl))
                                Toast.makeText(context, "Private TV link copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy URL", modifier = Modifier.size(17.dp))
                        }
                        IconButton(
                            onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, tvUrl)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(sendIntent, "Open on TV / Browser"))
                                }
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = "Share URL", modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }

            // Experience Toggles
            if (ui.activeSourceMode != CastSourceMode.WATCH) {
                CastSettingToggleRow(
                    icon = Icons.Filled.Lyrics,
                    title = "TV & Cast Synced Lyrics",
                    subtitle = "Word-by-word glow + duet L/R on TV Display & WebVTT subtitles on Chromecast",
                    checked = ui.tvLyricsEnabled,
                    onCheckedChange = {
                        hapticManager.click()
                        castHub.setTvLyricsEnabled(it)
                    },
                )

                val effectiveVideoChecked = ui.castVideoModeEnabled
                CastSettingToggleRow(
                    icon = Icons.Filled.SmartDisplay,
                    title = "Cast Music Video",
                    subtitle = if (ui.hasVideoAvailable) {
                        "Stream Music Video with audio${ui.videoQualityLabel?.let { " ($it)" } ?: ""}"
                    } else {
                        "Switch into Music Video with audio when available"
                    },
                    checked = effectiveVideoChecked,
                    onCheckedChange = { enabled ->
                        hapticManager.click()
                        castHub.setVideoModeEnabled(enabled)
                        castHub.requestMusicVideoMode(enabled)
                        onSetMusicVideoActiveInPlayer?.invoke(enabled)
                    },
                )
            } else if (onOpenWatchQuality != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            shape = SquircleShape(16.dp),
                            borderWidth = 0.75.dp,
                            alphaScale = 0.96f,
                            interactive = true,
                            onClick = {
                                onDismiss()
                                onOpenWatchQuality()
                            },
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.HighQuality, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Watch Cast Quality", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            watchQualityLabel ?: ui.qualityBadge.ifBlank { "Auto" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("Change", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }

            if (ui.isTvDisplayRunning && !ui.isCastingToChromecast) {
                CastSettingToggleRow(
                    icon = if (ui.companionDisplayOnly) Icons.Filled.Headphones else Icons.Filled.VolumeUp,
                    title = "Keep Audio on Phone / USB DAC",
                    subtitle = if (ui.companionDisplayOnly) {
                        "Phone speakers/headphones play audio • TV shows synced lyrics & video muted"
                    } else {
                        "TV browser plays audio/video • Phone speaker output muted"
                    },
                    checked = ui.companionDisplayOnly,
                    onCheckedChange = {
                        hapticManager.click()
                        castHub.setCompanionDisplayOnly(it)
                    },
                )
            }
        }
    }
}

@Composable
private fun CastSettingToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = SquircleShape(16.dp),
                borderWidth = 0.75.dp,
                alphaScale = 0.96f,
                interactive = true,
                onClick = { onCheckedChange(!checked) },
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun CastSheetProgressBar(
    positionMs: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
) {
    val safeDur = durationMs.coerceAtLeast(1L)
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val currentPos = positionMs()
    val shownFraction = if (dragging) dragFraction else (currentPos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
    val shownMs = if (dragging) (dragFraction * safeDur).toLong() else currentPos

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = shownFraction,
            onValueChange = { frac ->
                dragging = true
                dragFraction = frac
            },
            onValueChangeFinished = {
                onSeek((dragFraction * safeDur).toLong())
                dragging = false
            },
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
            ),
            modifier = Modifier.height(26.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatCastTimeMs(shownMs),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = formatCastTimeMs(durationMs),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun CastHubState.withoutProgress(): CastHubState = copy(positionMs = 0L)

private fun formatCastTimeMs(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}
