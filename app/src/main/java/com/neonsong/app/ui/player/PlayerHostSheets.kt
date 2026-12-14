package com.neonsong.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.features.player.components.StudioTab
import com.neonsong.app.features.player.components.AddToPlaylistDialogHost
import com.neonsong.app.features.player.components.AudioControlsSheet
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.common.SmoothNullableOverlay
import com.neonsong.app.ui.common.SmoothOverlayVisibility
import com.neonsong.app.ui.common.TrackContextMenuSheet
import com.neonsong.app.ui.common.TrackMenuCapabilities
import com.neonsong.app.ui.common.TrackMenuTarget

/**
 * Host-level modal dialogs for playlist assignment and video stream quality selection.
 */
@Composable
internal fun PlayerHostModalDialogs(
    viewModel: PlayerViewModel,
    playlistTrack: PlayableTrack?,
    onDismissPlaylistTrack: () -> Unit,
    syncedVideoUiState: SyncedVideoUiState,
    showVideoQualityDialog: Boolean,
    onDismissVideoQualityDialog: () -> Unit,
    onSelectQuality: (Int?) -> Unit,
    isInPipMode: Boolean,
) {
    SmoothNullableOverlay(value = playlistTrack, exitDurationMs = 240L) { track ->
        AddToPlaylistDialogHost(
            viewModel = viewModel,
            track = track,
            onDismiss = onDismissPlaylistTrack,
            onAdd = { playlistIds, duplicatePlaylistIds ->
                viewModel.addToPlaylists(playlistIds, duplicatePlaylistIds, track)
                onDismissPlaylistTrack()
            },
            onFindDuplicates = { playlistIds ->
                viewModel.findDuplicatePlaylistIds(playlistIds, track)
            },
            onFindCachedDuplicates = { playlistIds ->
                viewModel.findCachedDuplicatePlaylistIds(playlistIds, track)
            },
            onCreate = { title ->
                viewModel.createPlaylistAndAdd(title, track)
                onDismissPlaylistTrack()
            },
        )
    }
    val readyVideo = syncedVideoUiState as? SyncedVideoUiState.Ready
    SmoothNullableOverlay(
        value = if (showVideoQualityDialog && !isInPipMode) readyVideo else null,
        exitDurationMs = 210L,
    ) { resolvedVideo ->
        VideoQualityDialog(
            bundle = resolvedVideo.bundle,
            selectedHeight = resolvedVideo.selectedHeight,
            onSelectQuality = onSelectQuality,
            onDismiss = onDismissVideoQualityDialog,
        )
    }
}

/**
 * Modal sheets and dialogs triggered from the expanded full player.
 */
@Composable
internal fun FullPlayerModalSheets(
    track: PlayableTrack,
    state: MusicPlayerState,
    player: MusicPlayer,
    studioSettings: MiscSettings,
    initialStudioTab: StudioTab,
    lyricsOffsetMs: Long,
    onSetLyricsOffsetMs: ((Long) -> Unit)?,
    showTrackMenu: Boolean,
    onDismissTrackMenu: () -> Unit,
    showLyricsOffsetDialog: Boolean,
    onDismissLyricsOffsetDialog: () -> Unit,
    showSignalPath: Boolean,
    onDismissSignalPath: () -> Unit,
    showAudioControls: Boolean,
    onDismissAudioControls: () -> Unit,
    showCastSheet: Boolean = false,
    onDismissCastSheet: () -> Unit = {},
    isVideoMode: Boolean = false,
    onSetVideoMode: ((Boolean) -> Unit)? = null,
    autoHidePlayerControlsEnabled: Boolean = false,
    onSetAutoHidePlayerControlsEnabled: ((Boolean) -> Unit)? = null,
) {
    SmoothOverlayVisibility(visible = showTrackMenu, exitDurationMs = 240L) {
        TrackContextMenuSheet(
            target = TrackMenuTarget.Track(track.title, track.artist, ""),
            capabilities = TrackMenuCapabilities(
                showCopyActions = true,
                showDeleteScrobble = false,
            ),
            playableTrack = track,
            onDismiss = onDismissTrackMenu,
            onPlayInNeonSong = { if (!player.chromeState.value.isPlaying) player.resume() },
            autoHidePlayerControlsEnabled = if (onSetAutoHidePlayerControlsEnabled != null) autoHidePlayerControlsEnabled else null,
            onToggleAutoHidePlayerControls = onSetAutoHidePlayerControlsEnabled,
        )
    }
    SmoothOverlayVisibility(visible = showLyricsOffsetDialog && onSetLyricsOffsetMs != null, exitDurationMs = 210L) {
        val setter = onSetLyricsOffsetMs ?: return@SmoothOverlayVisibility
        LyricsOffsetDialog(
            currentMs = lyricsOffsetMs,
            onSelect = setter,
            onDismiss = onDismissLyricsOffsetDialog,
        )
    }
    SmoothOverlayVisibility(visible = showSignalPath, exitDurationMs = 210L) {
        val signalPath by player.signalPath.collectAsStateWithLifecycle()
        val usbDac by player.usbDacState.collectAsStateWithLifecycle()
        val dac = usbDac.dac
        SignalPathDialog(
            report = signalPath,
            needsUsbPermission = dac != null && dac.hasUsbPeripheral && !dac.usbPermissionGranted,
            onRequestUsbAccess = player::requestUsbPermission,
            onDismiss = onDismissSignalPath,
        )
    }
    SmoothOverlayVisibility(visible = showAudioControls, exitDurationMs = 240L) {
        AudioControlsSheet(
            player = player,
            state = state,
            studioSettings = studioSettings,
            initialStudioTab = initialStudioTab,
            onDismiss = onDismissAudioControls,
        )
    }
    SmoothOverlayVisibility(visible = showCastSheet, exitDurationMs = 240L) {
        CastControlSheet(
            onDismiss = onDismissCastSheet,
            isMusicVideoActiveInPlayer = isVideoMode,
            onSetMusicVideoActiveInPlayer = onSetVideoMode,
        )
    }
}
