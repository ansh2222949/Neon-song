package com.neonsong.app.features.settings.playback

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import com.neonsong.app.R
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlaybackProgressState
import com.neonsong.app.presence.DiscordConnectionPhase
import com.neonsong.app.presence.DiscordConnectionStatus
import com.neonsong.app.presence.DiscordPresence
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.neonsong.app.core.designsystem.components.GroupPosition
import com.neonsong.app.core.designsystem.components.groupShape
import com.neonsong.app.core.designsystem.components.settingHighlightGlow
import com.neonsong.app.ui.common.ExpressiveLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.LocalInSettingsGroup
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.theme.ExpressivePillShape
import com.neonsong.app.ui.theme.GlassActionButton as Button
import com.neonsong.app.ui.theme.GlassOutlinedActionButton as OutlinedButton
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.ui.theme.GlassTonalIconActionButton as FilledTonalIconButton
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.util.LocalHapticManager

const val LAST_FM_CREATE_KEY_URL = "https://www.last.fm/api/account/create"

private val CardOuterShape = SquircleShape(22.dp)

fun lastSyncSuffix(lastSyncAtMillis: Long): String {
    if (lastSyncAtMillis <= 0L) return ""
    return " \u2022 synced ${relativeTime(lastSyncAtMillis)}"
}

fun relativeTime(timestampMillis: Long): String {
    if (timestampMillis <= 0L) return "never"
    val delta = System.currentTimeMillis() - timestampMillis
    val minutes = delta / 60_000L
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        minutes < 60 * 24 -> "${minutes / 60}h ago"
        else -> "${minutes / (60 * 24)}d ago"
    }
}

@Composable
fun YouTubeAccountRow(
    accountName: String,
    channelHandle: String?,
    onDisconnect: () -> Unit,
    position: GroupPosition,
    isHighlighted: Boolean = false,
) {
    val hapticManager = LocalHapticManager.current
    val inGroup = LocalInSettingsGroup.current
    val shape = remember(position) { groupShape(position) }

    val rowBg = when {
        isHighlighted -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
        inGroup -> Color.Transparent
        LocalLiquidGlass.current -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.52f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val body: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GroupIconBadge(
                    icon = Icons.Filled.SmartDisplay,
                    container = MaterialTheme.colorScheme.errorContainer,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    size = 34.dp,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "YouTube Music",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        accountName.ifBlank { "Connected" },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!channelHandle.isNullOrBlank()) {
                        Text(
                            channelHandle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalIconButton(
                    onClick = {
                        hapticManager.click()
                        onDisconnect()
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Disconnect")
                }
            }
            if (inGroup && (position == GroupPosition.TOP || position == GroupPosition.MIDDLE)) {
                SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
            }
        }
    }

    if (inGroup) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(rowBg)
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            body()
        }
    } else {
        Surface(
            shape = shape,
            color = rowBg,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            body()
        }
    }
}

@Composable
fun LastFmIntegrationCard(
    isConnected: Boolean,
    username: String,
    avatarUrl: String?,
    connecting: Boolean,
    awaitingApproval: Boolean,
    hasApiKey: Boolean,
    onConnect: () -> Unit,
    onCancel: () -> Unit,
    onDisconnect: () -> Unit,
    onSaveKeys: (String, String) -> Unit,
    onRemoveKey: () -> Unit,
    onOpenCreateKeyPage: () -> Unit,
    isHighlighted: Boolean = false,
) {
    var showDisconnectConfirm by remember { mutableStateOf(false) }
    var showKeyForm by remember(hasApiKey) { mutableStateOf(!hasApiKey) }
    var keyInput by remember { mutableStateOf("") }
    var secretInput by remember { mutableStateOf("") }
    val inGroup = LocalInSettingsGroup.current

    val cardBg = when {
        isHighlighted -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
        inGroup -> Color.Transparent
        LocalLiquidGlass.current -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.52f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val body: @Composable () -> Unit = {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = if (inGroup) 2.dp else 16.dp, vertical = if (inGroup) 4.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isConnected) {
                    if (avatarUrl != null) {
                        AsyncImage(
                            model = avatarUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        GroupIconBadge(
                            icon = Icons.Filled.CloudSync,
                            container = MaterialTheme.colorScheme.primaryContainer,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            size = 40.dp,
                            iconSize = 20.dp,
                        )
                    }
                } else {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (isConnected && username.isNotBlank()) username.take(1).uppercase() else "L",
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Last.fm",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (isConnected && username.isNotBlank()) username else "Not connected",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!isConnected) {
                        Text(
                            "Optional • Local stats remain active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (isConnected) {
                    Spacer(Modifier.width(8.dp))
                    FilledTonalIconButton(
                        onClick = { showDisconnectConfirm = true },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Disconnect")
                    }
                }
            }

            AnimatedVisibility(
                visible = !isConnected,
                enter = fadeIn(tween(200)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                exit = fadeOut(tween(160)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        awaitingApproval || connecting -> {
                            ExpressiveLoadingIndicator(
                                message = if (connecting) "Connecting to Last.fm…" else "Waiting for approval in the browser…",
                            )
                            TextButton(onClick = onCancel) { Text("Cancel") }
                        }
                        else -> {
                            Button(
                                onClick = onConnect,
                                enabled = hasApiKey,
                                shape = ExpressivePillShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Connect Last.fm") }
                            Text(
                                if (hasApiKey) "Approve in your browser. Stats keep working locally."
                                else "Add your API key below first, then connect.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "API key",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    if (hasApiKey) "Saved"
                                    else "Required — paste your free key",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { showKeyForm = !showKeyForm }) {
                                Text(if (showKeyForm) "Hide" else if (hasApiKey) "Change" else "Add key")
                            }
                        }

                        AnimatedVisibility(
                            visible = showKeyForm,
                            enter = fadeIn(tween(200)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                            exit = fadeOut(tween(160)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = keyInput,
                                    onValueChange = { keyInput = it.trim() },
                                    label = { Text("API key (32 chars)") },
                                    singleLine = true,
                                    shape = SquircleShape(16.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = secretInput,
                                    onValueChange = { secretInput = it.trim() },
                                    label = { Text("Shared secret") },
                                    singleLine = true,
                                    shape = SquircleShape(16.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = {
                                            onSaveKeys(keyInput, secretInput)
                                            keyInput = ""
                                            secretInput = ""
                                            showKeyForm = false
                                        },
                                        enabled = keyInput.length >= 16 && secretInput.length >= 16,
                                        shape = ExpressivePillShape,
                                        modifier = Modifier.weight(1f),
                                    ) { Text("Save key") }
                                    if (hasApiKey) {
                                        OutlinedButton(
                                            onClick = onRemoveKey,
                                            shape = ExpressivePillShape,
                                        ) { Text("Remove") }
                                    }
                                }
                                TextButton(onClick = onOpenCreateKeyPage) {
                                    Text("Get a free key at last.fm/api →")
                                }
                            }
                        }

                        if (!showKeyForm) {
                            TextButton(onClick = onOpenCreateKeyPage) {
                                Text("How to get a free key →")
                            }
                        }
                    }
                }
            }
        }
    }

    if (inGroup) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(cardBg)
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = CardOuterShape),
        ) {
            body()
        }
    } else {
        Surface(
            shape = CardOuterShape,
            color = cardBg,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = CardOuterShape),
        ) {
            body()
        }
    }

    if (showDisconnectConfirm) {
        AlertDialog(
            onDismissRequest = { showDisconnectConfirm = false },
            title = { Text("Disconnect Last.fm?") },
            text = { Text("Global scrobbles pause. Your Stats switch to local listening history — nothing is deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    showDisconnectConfirm = false
                    onDisconnect()
                }) { Text("Disconnect") }
            },
            dismissButton = { TextButton(onClick = { showDisconnectConfirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun DiscordPresencePreviewCard(
    enabled: Boolean,
    connectionStatus: DiscordConnectionStatus,
    playbackState: MusicPlayerState,
    progressState: PlaybackProgressState = PlaybackProgressState(),
) {
    val track = playbackState.current
    val previewTitle = track?.title?.takeIf { it.isNotBlank() } ?: "Neon Song Audio"
    val previewArtist = track?.artist?.takeIf { it.isNotBlank() } ?: "Waiting for playback"
    val durMs = progressState.durationMs.takeIf { it > 0L } ?: DiscordPresence.durationMs(playbackState)
    val rawPosMs = if (progressState.durationMs > 0L || progressState.positionMs > 0L) {
        progressState.positionMs
    } else {
        playbackState.positionMs
    }
    val posMs = if (durMs > 0L) rawPosMs.coerceIn(0L, durMs) else rawPosMs.coerceAtLeast(0L)
    val isPausedWithTrack = track != null && !playbackState.isPlaying
    val qualityText = remember(playbackState) {
        DiscordPresence.qualityLine(playbackState).ifBlank {
            playbackState.audioCodec?.takeIf { it.isNotBlank() } ?: "320k AAC"
        }
    }
    val statusMetaLine = if (isPausedWithTrack) {
        val pauseText = DiscordPresence.pauseBadge(posMs, durMs)
        if (qualityText.isNotBlank()) "$pauseText · $qualityText" else pauseText
    } else {
        qualityText
    }
    val artworkUrl = remember(track?.artworkUrl, track?.videoId) {
        DiscordPresence.largeImage(track?.artworkUrl, track?.videoId)
            .takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }
    val blurple = Color(0xFF5865F2)
    val (statusLabel, dotColor) = when {
        !enabled -> "Off" to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        connectionStatus.phase == DiscordConnectionPhase.CONNECTED && isPausedWithTrack ->
            "Paused" to Color(0xFFFFB300)
        connectionStatus.phase == DiscordConnectionPhase.CONNECTED -> "Live" to Color(0xFF00E676)
        connectionStatus.phase == DiscordConnectionPhase.CONNECTING -> "Connecting" to blurple
        connectionStatus.phase == DiscordConnectionPhase.DISCORD_NOT_INSTALLED -> "Missing App" to Color(0xFFFFB300)
        connectionStatus.phase == DiscordConnectionPhase.ERROR -> "Needs Wake" to Color(0xFFFFB300)
        else -> "Standby" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val cardAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (enabled) 1f else 0.56f,
        animationSpec = tween(220),
        label = "discordPreviewAlpha",
    )
    val progressFraction = if (durMs > 0L) (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f) else 0f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = cardAlpha }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "LISTENING TO NEON SONG",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = blurple,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Surface(
                shape = ExpressivePillShape,
                color = dotColor.copy(alpha = 0.14f),
                tonalElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = dotColor,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(54.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .align(Alignment.TopStart)
                        .clip(SquircleShape(14.dp))
                        .background(blurple.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artworkUrl != null) {
                        AsyncImage(
                            model = artworkUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Image(
                            painter = painterResource(id = R.drawable.ic_launcher_beru_foreground),
                            contentDescription = "Neon Song",
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_beru_foreground),
                        contentDescription = "Neon Song badge",
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = previewTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = previewArtist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusMetaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isPausedWithTrack) {
                        Color(0xFFFFB300)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (track != null && durMs > 0L) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = progressFraction
                                transformOrigin = TransformOrigin(0f, 0.5f)
                            }
                            .background(if (playbackState.isPlaying) blurple else Color(0xFFFFB300).copy(alpha = 0.85f)),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = DiscordPresence.formatClock(posMs),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (playbackState.isPlaying) "Synced live" else "Paused at ${DiscordPresence.formatClock(posMs)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (playbackState.isPlaying) blurple else Color(0xFFFFB300),
                    )
                    Text(
                        text = DiscordPresence.formatClock(durMs),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
