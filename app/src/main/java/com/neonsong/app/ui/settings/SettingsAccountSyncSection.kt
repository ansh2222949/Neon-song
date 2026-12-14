package com.neonsong.app.ui.settings

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.R
import com.neonsong.app.features.settings.SettingsBrandBadge
import com.neonsong.app.features.settings.SettingsBrandLogo
import com.neonsong.app.features.settings.library.SpotifyIntegrationSheet
import com.neonsong.app.features.settings.library.YouTubeChannelSheet
import com.neonsong.app.features.settings.library.YouTubeLibraryVisibilitySheet
import com.neonsong.app.features.settings.library.SyncPlaylistsSheet
import com.neonsong.app.features.settings.playback.DiscordPresencePreviewCard
import com.neonsong.app.features.settings.playback.LAST_FM_CREATE_KEY_URL
import com.neonsong.app.features.settings.playback.LastFmIntegrationCard
import com.neonsong.app.features.settings.playback.YouTubeAccountRow
import com.neonsong.app.presence.DiscordConnectionPhase
import com.neonsong.app.features.settings.playback.lastSyncSuffix
import com.neonsong.app.features.settings.playback.relativeTime
import com.neonsong.app.ui.common.GlassAlertDialog as AlertDialog
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.common.SmoothOverlayVisibility
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.util.LocalHapticManager

internal fun LazyListScope.settingsYouTubeItems(
    viewModel: SettingsViewModel,
    misc: com.neonsong.app.data.local.MiscSettings,
    highlightedSettingId: String?,
    onOpenYouTubeLogin: () -> Unit,
    onDisconnectConfirm: () -> Unit,
    onOpenYtChannelSheet: () -> Unit,
    onOpenYouTubeImport: () -> Unit,
    onOpenSyncPlaylistsSheet: () -> Unit,
    onOpenYtLibraryVisibilitySheet: () -> Unit,
) {
    item(key = "youtube_account_section", contentType = "settings_group") {
        SettingsYouTubeAccountSection(
            viewModel = viewModel,
            highlightedSettingId = highlightedSettingId,
            onOpenYouTubeLogin = onOpenYouTubeLogin,
            onDisconnectConfirm = onDisconnectConfirm,
            onOpenYtChannelSheet = onOpenYtChannelSheet,
            onOpenYouTubeImport = onOpenYouTubeImport,
            onOpenSyncPlaylistsSheet = onOpenSyncPlaylistsSheet,
            onOpenYtLibraryVisibilitySheet = onOpenYtLibraryVisibilitySheet,
        )
    }
    item(key = "youtube_shelves_section", contentType = "shelves_editor") {
        SettingsGlassSection(
            title = "YouTube Music Shelves",
            edgeToEdge = true,
            trailingBadge = {
                TextButton(onClick = viewModel::resetYtMusicSections) {
                    Text("Reset", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
            },
        ) {
            YouTubeMusicShelvesEditor(
                order = misc.ytMusicSectionsOrder,
                hidden = misc.ytMusicHiddenSections,
                onSave = viewModel::saveYtMusicSections,
                onReset = viewModel::resetYtMusicSections,
                showHeader = false,
            )
        }
    }
}

internal fun LazyListScope.settingsLastFmItems(
    viewModel: SettingsViewModel,
    session: com.neonsong.app.data.local.SessionData,
    avatarUrl: String?,
    isLastFmConnected: Boolean,
    lastFmConnecting: Boolean,
    lastFmAuthUrl: String?,
    hasApiKey: Boolean,
    highlightedSettingId: String?,
    context: android.content.Context,
) {
    item(key = "lastfm_card_section", contentType = "lastfm_card") {
        SettingsGlassSection(title = "Last.fm Scrobbler") {
            LastFmIntegrationCard(
                isConnected = isLastFmConnected,
                username = session.username,
                avatarUrl = avatarUrl,
                connecting = lastFmConnecting,
                awaitingApproval = lastFmAuthUrl != null,
                hasApiKey = hasApiKey,
                isHighlighted = (highlightedSettingId in listOf("lastfm.connect", "lastfm.api_credentials")),
                onConnect = { viewModel.beginLastFmConnect() },
                onCancel = viewModel::cancelLastFmConnect,
                onDisconnect = viewModel::disconnectLastFm,
                onSaveKeys = viewModel::saveApiCredentials,
                onRemoveKey = viewModel::clearApiKey,
                onOpenCreateKeyPage = {
                    runCatching {
                        androidx.browser.customtabs.CustomTabsIntent.Builder().build()
                            .launchUrl(context, Uri.parse(LAST_FM_CREATE_KEY_URL))
                    }.onFailure {
                        viewModel.showToast("No browser available to open Last.fm")
                    }
                },
            )
        }
    }
}

internal fun LazyListScope.settingsDiscordItems(
    viewModel: SettingsViewModel,
    highlightedSettingId: String?,
    context: android.content.Context,
) {
    item(key = "discord_presence_section", contentType = "settings_group") {
        val discordEnabled by viewModel.discordPresenceEnabled.collectAsStateWithLifecycle()
        val discordStatus by viewModel.discordConnectionStatus.collectAsStateWithLifecycle()
        val playbackState by viewModel.currentPlaybackState.collectAsStateWithLifecycle()
        val progressState by viewModel.playbackProgressState.collectAsStateWithLifecycle()
        val blurple = Color(0xFF5865F2)

        SettingsGlassSection(title = "Discord Rich Presence", edgeToEdge = true) {
            Column(modifier = Modifier.fillMaxWidth()) {
                DiscordPresencePreviewCard(
                    enabled = discordEnabled,
                    connectionStatus = discordStatus,
                    playbackState = playbackState,
                    progressState = progressState,
                )
                SettingsHairlineDivider(startIndent = 16.dp, endIndent = 16.dp)
                SettingsGroup(rowCount = if (discordStatus.installedPackage != null) 3 else 2) { index, position ->
                    when (index) {
                        0 -> SettingsToggleCard(
                            icon = Icons.Filled.Headphones,
                            iconContainer = blurple.copy(alpha = 0.16f),
                            iconTint = blurple,
                            iconContent = { SettingsBrandBadge(SettingsBrandLogo.DISCORD) },
                            title = "Show Listening Activity",
                            subtitle = if (discordEnabled) {
                                "Live-synced progress, pause time & audio quality on Discord"
                            } else {
                                "Rich Presence sharing paused"
                            },
                            checked = discordEnabled,
                            onCheckedChange = viewModel::setDiscordPresenceEnabled,
                            position = position,
                            isHighlighted = (highlightedSettingId == "services.discord"),
                        )
                        1 -> SettingsActionCard(
                            icon = Icons.Filled.Refresh,
                            iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                            title = "RPC Connection",
                            subtitle = discordStatus.detail,
                            trailingValue = when (discordStatus.phase) {
                                DiscordConnectionPhase.CONNECTED -> "Active"
                                DiscordConnectionPhase.CONNECTING -> "Syncing"
                                else -> "Retry"
                            },
                            onClick = viewModel::reconnectDiscord,
                            position = position,
                            isHighlighted = (highlightedSettingId == "services.discord_status"),
                        )
                        else -> SettingsActionCard(
                            icon = Icons.Filled.CloudSync,
                            iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                            title = "Open Discord App",
                            subtitle = "Keep Discord signed in & unfrozen for instant RPC updates",
                            trailingValue = "Launch",
                            onClick = { viewModel.openDiscordApp(context) },
                            position = position,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsAccountSyncDialogsAndSheets(
    viewModel: SettingsViewModel,
    state: SettingsScreenState,
    showYtDisconnectConfirm: Boolean,
    onDismissYtDisconnectConfirm: () -> Unit,
    showSyncPlaylistsSheet: Boolean,
    onDismissSyncPlaylistsSheet: () -> Unit,
    showYtLibraryVisibilitySheet: Boolean,
    onDismissYtLibraryVisibilitySheet: () -> Unit,
    showYtChannelSheet: Boolean,
    onDismissYtChannelSheet: () -> Unit,
    showYouTubeImportSheet: Boolean,
    onDismissYouTubeImportSheet: () -> Unit,
    showSpotifySheet: Boolean,
    onDismissSpotifySheet: () -> Unit,
    onOpenExternalImport: () -> Unit,
) {
    if (showYtDisconnectConfirm) {
        AlertDialog(
            onDismissRequest = { onDismissYtDisconnectConfirm() },
            title = { Text(stringResource(R.string.dialog_disconnect_yt_title)) },
            text = { Text(stringResource(R.string.dialog_disconnect_yt_text)) },
            confirmButton = {
                TextButton(onClick = {
                    onDismissYtDisconnectConfirm()
                    viewModel.disconnectYouTube()
                }) { Text(stringResource(R.string.common_disconnect)) }
            },
            dismissButton = {
                TextButton(onClick = { onDismissYtDisconnectConfirm() }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    if (state.showSessionKeyDialog) {
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = viewModel::dismissSessionKeyDialog,
            title = { Text("Enable scrobbling") },
            text = {
                Column {
                    Text(
                        "Last.fm only allows scrobbling through a signed session. It is sent directly to Last.fm over HTTPS and never stored.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(16.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Last.fm password") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        isError = state.sessionKeyError != null,
                        supportingText = state.sessionKeyError?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.submitPassword(password) },
                    enabled = !state.sessionKeyLoading,
                ) {
                    if (state.sessionKeyLoading) {
                        com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator(size = 18.dp)
                    } else {
                        Text("Enable")
                    }
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissSessionKeyDialog) { Text("Cancel") } },
        )
    }

    SmoothOverlayVisibility(visible = showSyncPlaylistsSheet, exitDurationMs = 240L) {
        val allPlaylists by viewModel.allPlaylists.collectAsStateWithLifecycle()
        val syncedPlaylistIds by viewModel.syncedPlaylistIds.collectAsStateWithLifecycle()
        SyncPlaylistsSheet(
            playlists = allPlaylists,
            syncedIds = syncedPlaylistIds,
            onToggleSync = viewModel::togglePlaylistSync,
            onSelectAll = viewModel::selectAllPlaylistsForSync,
            onDismiss = { onDismissSyncPlaylistsSheet() },
        )
    }

    SmoothOverlayVisibility(visible = showYtLibraryVisibilitySheet, exitDurationMs = 240L) {
        val ytAccountPlaylists by viewModel.ytAccountPlaylists.collectAsStateWithLifecycle()
        val hiddenYtLibraryPlaylistIds by viewModel.hiddenYtLibraryPlaylistIds.collectAsStateWithLifecycle()
        YouTubeLibraryVisibilitySheet(
            playlists = ytAccountPlaylists,
            hiddenIds = hiddenYtLibraryPlaylistIds,
            onSetVisible = viewModel::setYtLibraryPlaylistVisible,
            onSetAllVisible = viewModel::setAllYtLibraryPlaylistsVisible,
            onDismiss = { onDismissYtLibraryVisibilitySheet() },
        )
    }

    SmoothOverlayVisibility(visible = showYtChannelSheet, exitDurationMs = 240L) {
        val ytChannels by viewModel.ytChannels.collectAsStateWithLifecycle()
        val ytChannelsLoading by viewModel.ytChannelsLoading.collectAsStateWithLifecycle()
        val ytConnection by viewModel.ytConnection.collectAsStateWithLifecycle()
        YouTubeChannelSheet(
            channels = ytChannels,
            isLoading = ytChannelsLoading,
            selectedChannelId = ytConnection.onBehalfOfUser,
            selectedAuthUser = ytConnection.authUserIndex,
            selectedPageId = ytConnection.pageId,
            onReload = viewModel::loadYtChannels,
            onSelect = {
                viewModel.selectYtChannel(it)
                onDismissYtChannelSheet()
            },
            onDismiss = { onDismissYtChannelSheet() },
        )
    }

    SmoothOverlayVisibility(visible = showYouTubeImportSheet, exitDurationMs = 240L) {
        YouTubeImportSheet(
            onDismiss = { onDismissYouTubeImportSheet() },
            innerTube = viewModel.innerTube,
            importManager = viewModel.playlistImportManager,
            onImportSuccess = { saved ->
                viewModel.showToast("Imported \"${saved.title}\" (${saved.tracks.size} tracks)")
            },
        )
    }

    SmoothOverlayVisibility(visible = showSpotifySheet, exitDurationMs = 240L) {
        val spotifyAuthState by viewModel.spotifyAuthState.collectAsStateWithLifecycle()
        val spotifyClientId by viewModel.spotifyClientId.collectAsStateWithLifecycle()
        val spotifyRedirectUri by viewModel.spotifyRedirectUri.collectAsStateWithLifecycle()
        val spotifyPlaylists by viewModel.spotifyPlaylists.collectAsStateWithLifecycle()
        val spotifyLoading by viewModel.spotifyLoading.collectAsStateWithLifecycle()
        val spotifyError by viewModel.spotifyError.collectAsStateWithLifecycle()
        val spotifyImportProgress by viewModel.spotifyImportProgress.collectAsStateWithLifecycle()
        SpotifyIntegrationSheet(
            authState = spotifyAuthState,
            clientId = spotifyClientId,
            redirectUri = spotifyRedirectUri,
            playlists = spotifyPlaylists,
            isLoading = spotifyLoading,
            errorMessage = spotifyError,
            importProgress = spotifyImportProgress,
            onSetClientId = viewModel::setSpotifyClientId,
            onSetRedirectUri = viewModel::setSpotifyRedirectUri,
            onLogin = viewModel::launchSpotifyLogin,
            onDisconnect = viewModel::disconnectSpotify,
            onRefreshPlaylists = { viewModel.loadSpotifyPlaylists(forceRefresh = true) },
            onImportLikedSongs = viewModel::importSpotifyLikedSongs,
            onImportPlaylist = viewModel::importSpotifyPlaylist,
            onOpenExternalImport = {
                onDismissSpotifySheet()
                onOpenExternalImport()
            },
            onDismiss = { onDismissSpotifySheet() },
        )
    }
}

/**
 * YouTube Music Shelves Reordering & Visibility Editor.
 */
@Composable
internal fun YouTubeMusicShelvesEditor(
    order: List<String>,
    hidden: Set<String>,
    onSave: (order: List<String>, hidden: Set<String>) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
) {
    val hapticManager = LocalHapticManager.current
    val effectiveOrder = remember(order) { if (order.isEmpty()) DEFAULT_YT_MUSIC_SECTIONS else order }

    Column(modifier = modifier.fillMaxWidth()) {
        if (showHeader) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${effectiveOrder.size - hidden.size} of ${effectiveOrder.size} active",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
                TextButton(onClick = onReset) {
                    Text("Reset", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        effectiveOrder.forEachIndexed { index, shelfName ->
            val isHidden = shelfName in hidden
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GroupIconBadge(
                    icon = if (isHidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    container = if (isHidden) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.primaryContainer,
                    tint = if (isHidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
                    size = 34.dp,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = shelfName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isHidden) FontWeight.Normal else FontWeight.Medium,
                    color = if (isHidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(
                    onClick = {
                        if (index > 0) {
                            val mutable = effectiveOrder.toMutableList()
                            val item = mutable.removeAt(index)
                            mutable.add(index - 1, item)
                            onSave(mutable, hidden)
                        }
                    },
                    enabled = index > 0,
                ) {
                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move Up")
                }
                IconButton(
                    onClick = {
                        if (index < effectiveOrder.size - 1) {
                            val mutable = effectiveOrder.toMutableList()
                            val item = mutable.removeAt(index)
                            mutable.add(index + 1, item)
                            onSave(mutable, hidden)
                        }
                    },
                    enabled = index < effectiveOrder.size - 1,
                ) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move Down")
                }
                IconButton(
                    onClick = {
                        hapticManager.click()
                        val nextHidden = if (isHidden) hidden - shelfName else hidden + shelfName
                        onSave(effectiveOrder, nextHidden)
                    },
                ) {
                    Icon(
                        if (isHidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = "Toggle Visibility",
                        tint = if (isHidden) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (index < effectiveOrder.lastIndex) {
                SettingsHairlineDivider(startIndent = 62.dp, endIndent = 16.dp)
            }
        }
    }
}

@Composable
private fun SettingsYouTubeAccountSection(
    viewModel: SettingsViewModel,
    highlightedSettingId: String?,
    onOpenYouTubeLogin: () -> Unit,
    onDisconnectConfirm: () -> Unit,
    onOpenYtChannelSheet: () -> Unit,
    onOpenYouTubeImport: () -> Unit,
    onOpenSyncPlaylistsSheet: () -> Unit,
    onOpenYtLibraryVisibilitySheet: () -> Unit,
) {
    val ytConnection by viewModel.ytConnection.collectAsStateWithLifecycle()
    val ytSyncEnabled by viewModel.ytSyncEnabled.collectAsStateWithLifecycle()
    val ytHistorySyncEnabled by viewModel.ytHistorySyncEnabled.collectAsStateWithLifecycle()
    val ytSyncState by viewModel.ytSyncState.collectAsStateWithLifecycle()
    val ytLastSyncAt by viewModel.ytLastSyncAt.collectAsStateWithLifecycle()
    val syncedPlaylistIds by viewModel.syncedPlaylistIds.collectAsStateWithLifecycle()
    val allPlaylists by viewModel.allPlaylists.collectAsStateWithLifecycle()
    val ytAccountPlaylists by viewModel.ytAccountPlaylists.collectAsStateWithLifecycle()
    val hiddenYtLibraryPlaylistIds by viewModel.hiddenYtLibraryPlaylistIds.collectAsStateWithLifecycle()
    val ytChannels by viewModel.ytChannels.collectAsStateWithLifecycle()

    SettingsGlassSection(title = stringResource(R.string.settings_section_youtube), edgeToEdge = true) {
        val ytConnected = ytConnection.isConnected
        val syncSubtitle = when (val sync = ytSyncState) {
            is com.neonsong.app.data.ytmusic.YtSyncState.Running -> "Syncing ${sync.current}/${sync.total}"
            is com.neonsong.app.data.ytmusic.YtSyncState.Completed -> "Mirrored ${relativeTime(sync.atMillis)}"
            is com.neonsong.app.data.ytmusic.YtSyncState.Failed -> "Sync retry scheduled"
            else -> if (!ytConnected) "Connect an account first" else if (ytSyncEnabled) "24/7 sync active" + lastSyncSuffix(ytLastSyncAt) else "Mirror library with YouTube Music"
        }
        val currentChannelName = ytChannels.firstOrNull {
            it.channelId == ytConnection.onBehalfOfUser &&
                it.authUserIndex == ytConnection.authUserIndex &&
                it.pageId == ytConnection.pageId
        }?.accountName ?: ytConnection.accountName
        val ytRowCount = if (ytConnected) 7 else 3

        SettingsGroup(rowCount = ytRowCount) { index, position ->
            when (index) {
                0 -> if (ytConnected) {
                    YouTubeAccountRow(
                        accountName = ytConnection.accountName,
                        channelHandle = ytConnection.channelHandle,
                        onDisconnect = onDisconnectConfirm,
                        position = position,
                        isHighlighted = (highlightedSettingId == "youtube.account"),
                    )
                } else {
                    SettingsActionCard(
                        icon = Icons.Filled.CloudSync,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.settings_connect_yt),
                        subtitle = stringResource(R.string.settings_connect_yt_sub),
                        onClick = onOpenYouTubeLogin,
                        position = position,
                        isHighlighted = (highlightedSettingId == "youtube.account"),
                    )
                }
                1 -> SettingsToggleCard(
                    icon = Icons.Filled.CloudSync,
                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = stringResource(R.string.settings_yt_sync),
                    subtitle = syncSubtitle,
                    checked = ytConnected && ytSyncEnabled,
                    enabled = ytConnected,
                    onCheckedChange = viewModel::setYtSyncEnabled,
                    position = position,
                    isHighlighted = (highlightedSettingId == "youtube.sync"),
                )
                2 -> if (ytConnected) {
                    SettingsActionCard(
                        icon = Icons.Filled.SwitchAccount,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "YouTube channel",
                        subtitle = currentChannelName.ifBlank { "Default channel" },
                        onClick = onOpenYtChannelSheet,
                        position = position,
                        isHighlighted = (highlightedSettingId == "youtube.channel"),
                    )
                } else {
                    SettingsActionCard(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = "Import from YouTube Music",
                        subtitle = "Search, browse, or paste links",
                        onClick = onOpenYouTubeImport,
                        position = position,
                        isHighlighted = (highlightedSettingId == "youtube.import"),
                    )
                }
                3 -> {
                    val selectedCount = syncedPlaylistIds?.size ?: allPlaylists.size
                    val syncCountText = if (syncedPlaylistIds == null || selectedCount == allPlaylists.size) {
                        "All (${allPlaylists.size})"
                    } else {
                        "$selectedCount / ${allPlaylists.size}"
                    }
                    SettingsActionCard(
                        icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.settings_select_playlists),
                        subtitle = "Choose which playlists mirror",
                        trailingValue = syncCountText,
                        onClick = onOpenSyncPlaylistsSheet,
                        position = position,
                        isHighlighted = (highlightedSettingId == "youtube.select_playlists"),
                    )
                }
                4 -> {
                    val shownCount = ytAccountPlaylists.count { it.id !in hiddenYtLibraryPlaylistIds }
                    val visibilityCount = if (shownCount == ytAccountPlaylists.size) {
                        "All (${ytAccountPlaylists.size})"
                    } else {
                        "$shownCount / ${ytAccountPlaylists.size}"
                    }
                    SettingsActionCard(
                        icon = Icons.Filled.Visibility,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.settings_yt_shown),
                        subtitle = "Control playlists shown in library",
                        trailingValue = visibilityCount,
                        onClick = onOpenYtLibraryVisibilitySheet,
                        position = position,
                        isHighlighted = (highlightedSettingId == "youtube.shown_playlists"),
                    )
                }
                5 -> SettingsActionCard(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = stringResource(R.string.settings_make_local),
                    subtitle = stringResource(R.string.settings_make_local_sub),
                    onClick = onOpenYouTubeImport,
                    position = position,
                    isHighlighted = (highlightedSettingId == "youtube.import"),
                )
                else -> SettingsToggleCard(
                    icon = Icons.Filled.History,
                    iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = stringResource(R.string.settings_yt_history),
                    subtitle = if (ytHistorySyncEnabled) "Listening updates YouTube history" else "History isolated to Neon Song",
                    checked = ytHistorySyncEnabled,
                    onCheckedChange = viewModel::setYtHistorySyncEnabled,
                    position = position,
                    isHighlighted = (highlightedSettingId == "youtube.history"),
                )
            }
        }
    }
}
