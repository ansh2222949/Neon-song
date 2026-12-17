package com.neonsong.app.ui.common

import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close

import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.filled.Tv
import com.neonsong.app.ui.desktop.LocalTvRemote
import com.neonsong.app.data.tvlink.PhoneSong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.OutlinedTextField
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.ui.generate.MixLauncher
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.LocalLiquidGlassOverlayBackdrop
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.navigation.ArtistAlbumNavigator
import com.neonsong.app.ui.player.LocalMusicPlayer
import com.neonsong.app.ui.player.LocalAddToPlaylist
import com.neonsong.app.ui.player.PlayerCastMenuRow
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Which optional rows this instance of the sheet should show — matches the
 *  reference's per-screen menu variance (§1.7 / §6.5 / home.js's reduced
 *  menu): Home and Discover omit Copy/Delete Scrobble; Playlist/Search/
 *  Genre Detail include everything. */
data class TrackMenuCapabilities(
    val showCopyActions: Boolean = true,
    val showDeleteScrobble: Boolean = true,
)

sealed interface TrackMenuTarget {
    data class Track(val name: String, val artist: String, val url: String) : TrackMenuTarget
    data class Artist(val name: String, val url: String) : TrackMenuTarget
    data class Album(val name: String, val artist: String, val url: String) : TrackMenuTarget
}

@HiltViewModel
class ArtistAlbumMenuViewModel @Inject constructor(
    private val navigator: ArtistAlbumNavigator,
) : ViewModel() {
    fun openArtist(name: String, browseId: String? = null) {
        navigator.openArtist(name, browseId)
    }

    fun openAlbum(title: String, artist: String = "", browseId: String? = null) {
        navigator.openAlbum(title, artist, browseId)
    }
}

/** Thin bridge so TrackContextMenuSheet can reach the MixLauncher singleton
 *  the same way it already reaches GenreRowViewModel — every caller gets
 *  "Start Mix with this Song" working for free, with no per-screen wiring. */
@HiltViewModel
class StartMixMenuViewModel @Inject constructor(private val mixLauncher: MixLauncher) : ViewModel() {
    fun startMix(trackName: String, artistName: String, videoId: String? = null) {
        mixLauncher.startMix(trackName, artistName, videoId)
    }
}

enum class TrackDownloadStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    DOWNLOADED,
}

@HiltViewModel
class DownloadMenuViewModel @Inject constructor(
    private val downloadManager: com.neonsong.app.data.download.TrackDownloadManager,
    settingsPreferences: com.neonsong.app.data.local.SettingsPreferences,
    private val routeNavigator: com.neonsong.app.ui.navigation.AppRouteNavigator,
) : ViewModel() {
    val activeDownloads = downloadManager.downloads

    /** Mirrors Settings -> Audio & Streaming -> Download Quality so the
     *  3-dot menu label always shows what will actually be downloaded. */
    val downloadQuality = settingsPreferences.settings
        .map { it.downloadQuality }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), 27)

    suspend fun checkStatus(title: String, artist: String): TrackDownloadStatus = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (downloadManager.isDownloading(title, artist)) return@withContext TrackDownloadStatus.DOWNLOADING
        if (downloadManager.isTrackDownloaded(title, artist)) return@withContext TrackDownloadStatus.DOWNLOADED
        TrackDownloadStatus.NOT_DOWNLOADED
    }

    fun download(
        title: String,
        artist: String,
        album: String? = null,
        artworkUrl: String? = null,
        videoId: String? = null,
        durationMs: Long? = null,
    ) {
        downloadManager.downloadTrack(
            title = title,
            artist = artist,
            album = album,
            artworkUrl = artworkUrl,
            videoId = videoId,
            durationMs = durationMs,
        )
        routeNavigator.navigateTo(com.neonsong.app.ui.navigation.Screen.Downloads.route)
    }
}

/** Short label for the configured download tier — must stay in sync with the
 *  Download Quality tiers in SettingsScreen (28/27/7/6/5/4/-1). */
fun downloadLabelForQuality(quality: Int): String = when (quality) {
    28 -> "Download (Dolby Atmos)"
    27, 7 -> "Download (Hi-Res)"
    6 -> "Download (CD Lossless)"
    5 -> "Download (Standard)"
    4 -> "Download (Data Saver)"
    -1 -> "Download (YouTube)"
    else -> "Download (Hi-Res)"
}

@HiltViewModel
class RecommendationExclusionMenuViewModel @Inject constructor(
    private val discoverRepository: com.neonsong.app.data.discover.DiscoverRepository,
) : ViewModel() {
    fun exclude(trackName: String, artistName: String) {
        viewModelScope.launch {
            discoverRepository.excludeFromRecommendations(trackName, artistName)
        }
    }
}

/** Same idea, for the Genre row — every caller (Home, Discover, Playlist,
 *  Search) gets "tap the genre to open it in Genres" for free, without
 *  each of them needing to pass onExploreGenre + a NavController down
 *  through their own screen. */
@HiltViewModel
class ExploreGenreMenuViewModel @Inject constructor(private val genreExplorer: com.neonsong.app.ui.genres.GenreExplorer) : ViewModel() {
    fun explore(genre: String) {
        genreExplorer.explore(genre)
    }
}

/** music.youtube.com rather than youtube.com: if YouTube Music is installed
 *  it's registered as that domain's Android App Link target, so a plain
 *  ACTION_VIEW opens the app directly — no explicit package targeting (and
 *  the manifest <queries> visibility declaration that would need) required.
 *  Falls back to the YouTube Music website when the app isn't installed. */
private fun openUrl(context: Context, url: String) {
    if (url.isBlank()) return
    try {
        val targetUri = if (url.startsWith("http://") || url.startsWith("https://")) {
            android.net.Uri.parse(url)
        } else {
            android.net.Uri.parse("https://$url")
        }
        context.startActivity(Intent(Intent.ACTION_VIEW, targetUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        // Fallback or handle gracefully
    }
}

private fun buildLastFmUrl(target: TrackMenuTarget): String {
    return when (target) {
        is TrackMenuTarget.Track -> if (target.url.isNotBlank()) target.url else try {
            "https://www.last.fm/music/${java.net.URLEncoder.encode(target.artist, "UTF-8")}/_/${java.net.URLEncoder.encode(target.name, "UTF-8")}"
        } catch (e: Exception) { "" }
        is TrackMenuTarget.Artist -> if (target.url.isNotBlank()) target.url else try {
            "https://www.last.fm/music/${java.net.URLEncoder.encode(target.name, "UTF-8")}"
        } catch (e: Exception) { "" }
        is TrackMenuTarget.Album -> if (target.url.isNotBlank()) target.url else try {
            "https://www.last.fm/music/${java.net.URLEncoder.encode(target.artist, "UTF-8")}/${java.net.URLEncoder.encode(target.name, "UTF-8")}"
        } catch (e: Exception) { "" }
    }
}

/**
 * Faithful port of the shared track/artist/album 3-dot menu used across
 * Home, Playlist, Search, Discover, and Genre Detail (§1.7 / §6.5). One
 * component, capability-gated per screen rather than duplicated per screen.
 *
 * The sheet's own surface and every row here are tinted from the live app
 * accent (MaterialTheme.colorScheme) rather than a fixed neutral color —
 * see accentTint() below — so switching accent (a preset, Monochrome,
 * wallpaper Dynamic Color, or Dynamic Now Playing) restyles this popup the
 * same way it restyles the rest of the app, with no extra wiring needed
 * here: colorScheme.primary/primaryContainer already reflect whichever
 * source is currently driving the theme.
 *
 * [onStartMix] defaults to routing through MixLauncher (which
 * GenerateViewModel and MainShell both listen to) rather than requiring
 * every call site to wire it — "Start Mix with this Song" now works
 * everywhere this sheet is used with zero per-screen changes. A caller can
 * still pass its own [onStartMix] to override that default if a screen
 * ever needs different behavior.
 *
 * [onExploreGenre] / [onDeleteScrobble] remain caller-supplied: those need
 * screen-specific navigation / API side effects this component doesn't own.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackContextMenuSheet(
    target: TrackMenuTarget,
    capabilities: TrackMenuCapabilities,
    playableTrack: PlayableTrack? = null,
    onDismiss: () -> Unit,
    playbackSourceLabel: String = "Neon Song",
    onPlayInNeonSong: (() -> Unit)? = null,
    onStartMix: ((trackName: String, artistName: String) -> Unit)? = null,
    onExploreGenre: ((genre: String) -> Unit)? = null,
    onDeleteScrobble: ((trackName: String, artistName: String) -> Unit)? = null,
    onRefreshArtwork: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onRemoveFromQueue: (() -> Unit)? = null,
    genreResolverViewModel: GenreRowViewModel = hiltViewModel(),
    startMixViewModel: StartMixMenuViewModel = hiltViewModel(),
    exploreGenreViewModel: ExploreGenreMenuViewModel = hiltViewModel(),
    downloadViewModel: DownloadMenuViewModel = hiltViewModel(),
    exclusionViewModel: RecommendationExclusionMenuViewModel = hiltViewModel(),
    artistAlbumViewModel: ArtistAlbumMenuViewModel = hiltViewModel(),
    autoHidePlayerControlsEnabled: Boolean? = null,
    onToggleAutoHidePlayerControls: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val sheetState = rememberModalBottomSheetState()
    val musicPlayer = LocalMusicPlayer.current
    val addToPlaylist = LocalAddToPlaylist.current
    var showDetailsSheet by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var resolvedGenre by remember(target) { mutableStateOf<String?>(null) }
    var resolvingGenre by remember(target) { mutableStateOf(false) }
    val activeDownloads by downloadViewModel.activeDownloads.collectAsStateWithLifecycle()
    val downloadQuality by downloadViewModel.downloadQuality.collectAsStateWithLifecycle()
    val downloadLabel = remember(downloadQuality) { downloadLabelForQuality(downloadQuality) }
    var isDownloaded by remember(target) { mutableStateOf(false) }

    val isTargetDownloading = remember(target, activeDownloads) {
        if (target is TrackMenuTarget.Track) {
            val downloadKey = com.neonsong.app.data.download.TrackDownloadManager.makeDownloadKey(target.name, target.artist)
            activeDownloads[downloadKey]?.let { !it.isFinished } == true
        } else false
    }

    LaunchedEffect(target, isTargetDownloading) {
        if (target is TrackMenuTarget.Track) {
            isDownloaded = runCatching {
                downloadViewModel.checkStatus(target.name, target.artist)
            }.getOrDefault(TrackDownloadStatus.NOT_DOWNLOADED) == TrackDownloadStatus.DOWNLOADED
        }
    }

    LaunchedEffect(target) {
        if (target is TrackMenuTarget.Track) {
            resolvingGenre = true
            resolvedGenre = runCatching { genreResolverViewModel.resolve(target.name, target.artist) }.getOrNull()
            resolvingGenre = false
        }
    }

    fun exploreGenre(genre: String) {
        if (onExploreGenre != null) onExploreGenre(genre)
        else exploreGenreViewModel.explore(genre)
    }

    if (showDetailsSheet && target is TrackMenuTarget.Track) {
        val playable = playableTrack ?: PlayableTrack(title = target.name, artist = target.artist)
        TrackDetailsSheet(
            title = target.name,
            artist = target.artist,
            album = playable.album,
            artworkUrl = playable.artworkUrl,
            videoId = playable.videoId,
            durationMs = playable.durationMs,
            onDismiss = {
                showDetailsSheet = false
                onDismiss()
            },
            onPlayTrack = {
                onPlayInNeonSong?.invoke() ?: musicPlayer.play(playable, sourceLabel = playbackSourceLabel)
            },
        )
        return
    }

    if (showTimerDialog) {
        var isExpanded by remember { mutableStateOf(false) }
        var customMinutes by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        val customDuration = customMinutes.toIntOrNull()?.takeIf { it > 0 }
        var showCustomDialog by remember { mutableStateOf(false) }

        if (showCustomDialog) {
            AlertDialog(
                onDismissRequest = { showCustomDialog = false },
                title = { Text("Custom sleep timer") },
                text = {
                    OutlinedTextField(
                        value = customMinutes,
                        onValueChange = { customMinutes = it },
                        label = { Text("Minutes") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        isError = customMinutes.isNotEmpty() && customDuration == null,
                        supportingText = {
                            if (customMinutes.isNotEmpty() && customDuration == null) {
                                Text("Enter a positive whole number")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = customDuration != null,
                        onClick = {
                            customDuration?.let(musicPlayer::setSleepTimerMinutes)
                            showCustomDialog = false
                            showTimerDialog = false
                            onDismiss()
                        },
                    ) { Text("Set timer") }
                },
                dismissButton = {
                    TextButton(onClick = { showCustomDialog = false }) { Text("Cancel") }
                }
            )
        } else {
            val timerDialogShape = remember { SquircleShape(28.dp) }
            val overlayBackdrop = LocalLiquidGlassOverlayBackdrop.current
            androidx.compose.ui.window.Dialog(onDismissRequest = { showTimerDialog = false }) {
                Surface(
                    shape = timerDialogShape,
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassChrome(
                            shape = timerDialogShape,
                            enabled = true,
                            preset = LiquidGlassPreset.ModalSheet,
                            backdrop = overlayBackdrop,
                        ),
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Sleep timer", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = { showCustomDialog = true },
                                modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            ) {
                                Icon(Icons.Filled.Add, "Custom Timer")
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        listOf(0, 15, 30, 60).forEach { minutes ->
                            Surface(
                                onClick = {
                                    musicPlayer.setSleepTimerMinutes(minutes)
                                    showTimerDialog = false
                                    onDismiss()
                                },
                                shape = SquircleShape(14.dp),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                            ) {
                                Text(
                                    text = if (minutes == 0) "Off" else "$minutes minutes",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val sheetShape = remember {
        SquircleShape(
            topStart = CornerSize(28.dp),
            topEnd = CornerSize(28.dp),
            bottomEnd = CornerSize(0.dp),
            bottomStart = CornerSize(0.dp),
        )
    }
    com.neonsong.app.ui.common.NeonPopupCardSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (target is TrackMenuTarget.Track) {
                TrackMenuHeader(
                    title = target.name,
                    artist = target.artist,
                    artworkUrl = playableTrack?.artworkUrl,
                )

                StartMixCard {
                    if (onStartMix != null) onStartMix(target.name, target.artist)
                    else startMixViewModel.startMix(target.name, target.artist, playableTrack?.videoId)
                    onDismiss()
                }

                val television = LocalTvRemote.current
                val playable = playableTrack ?: PlayableTrack(title = target.name, artist = target.artist)
                QuickActionsRow(
                    onPlay = {
                        onPlayInNeonSong?.invoke() ?: musicPlayer.play(playable, sourceLabel = playbackSourceLabel)
                        onDismiss()
                    },
                    onPlayNext = { musicPlayer.playNext(playable); onDismiss() },
                    onAddToPlaylist = { addToPlaylist(playable); onDismiss() },
                )
                val rows = buildList<@Composable (GroupPosition) -> Unit> {
                    val t = target
                    if (resolvingGenre || !resolvedGenre.isNullOrBlank()) {
                        add { pos ->
                            val genre = resolvedGenre
                            MenuInfoRow(
                                icon = Icons.Filled.Sell,
                                text = if (resolvingGenre) "Resolving genre\u2026" else "Genre: ${genre?.takeIf { it.isNotBlank() } ?: "Unknown"}",
                                loading = resolvingGenre,
                                position = pos,
                                onClick = if (!resolvingGenre && !genre.isNullOrBlank()) {
                                    { exploreGenre(genre); onDismiss() }
                                } else null,
                            )
                        }
                    }
                    add { pos -> MenuActionRow(Icons.Filled.Timer, "Sleep timer", showTrailingChevron = true, position = pos) { showTimerDialog = true } }
                    if (autoHidePlayerControlsEnabled != null && onToggleAutoHidePlayerControls != null) {
                        add { pos ->
                            MenuToggleRow(
                                icon = if (autoHidePlayerControlsEnabled) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                label = "Auto-hide top & status bar (4s)",
                                subtitle = if (autoHidePlayerControlsEnabled) {
                                    "Top bar, clock & battery hide after 4s · 2x tap hides all"
                                } else {
                                    "Top bar stays visible · double-tap hides all"
                                },
                                checked = autoHidePlayerControlsEnabled,
                                position = pos,
                                onCheckedChange = onToggleAutoHidePlayerControls,
                            )
                        }
                    }
                    val splitArtists = com.neonsong.app.util.ArtistHelper.splitArtists(t.artist)
                    for (art in splitArtists) {
                        add { pos ->
                            MenuActionRow(Icons.Filled.Person, "Go to Artist ($art)", position = pos) {
                                artistAlbumViewModel.openArtist(art)
                                onDismiss()
                            }
                        }
                    }
                    if (!playable.album.isNullOrBlank()) {
                        add { pos ->
                            val primaryArt = splitArtists.firstOrNull() ?: t.artist
                            val album = playable.album
                            if (album.isNullOrBlank()) return@add
                            MenuActionRow(Icons.Filled.Album, "Go to Album ($album)", position = pos) {
                                artistAlbumViewModel.openAlbum(album, primaryArt)
                                onDismiss()
                            }
                        }
                    }
                    val isDownloading = isTargetDownloading
                    add { pos ->
                        when {
                            isDownloaded -> {
                                MenuActionRow(Icons.Filled.CheckCircle, "Downloaded", position = pos) {
                                    android.widget.Toast.makeText(
                                        context,
                                        "Track is already downloaded",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                    onDismiss()
                                }
                            }
                            isDownloading -> {
                                MenuActionRow(Icons.Filled.Download, "Downloading\u2026", position = pos) {
                                    android.widget.Toast.makeText(
                                        context,
                                        "Download is in progress",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                    onDismiss()
                                }
                            }
                            else -> {
                                MenuActionRow(Icons.Filled.Download, downloadLabel, position = pos) {
                                    downloadViewModel.download(
                                        title = t.name,
                                        artist = t.artist,
                                        album = playable.album,
                                        artworkUrl = playable.artworkUrl,
                                        videoId = playable.videoId,
                                        durationMs = playable.durationMs,
                                    )
                                    onDismiss()
                                }
                            }
                        }
                    }
                    if (television?.player != null && !television.busy && PhoneSong.from(playable, 0) != null) {
                        add { pos ->
                            MenuActionRow(Icons.Filled.Tv, "Play on TV", position = pos) {
                                television.sendToTv(false, playable)
                                onDismiss()
                            }
                        }
                        add { pos ->
                            MenuActionRow(Icons.AutoMirrored.Filled.QueueMusic, "Add to TV queue", position = pos) {
                                television.sendToTv(true, playable)
                                onDismiss()
                            }
                        }
                    }
                    add { pos -> MenuActionRow(Icons.AutoMirrored.Filled.QueueMusic, "Add to queue", position = pos) { musicPlayer.addToQueue(playable); onDismiss() } }
                    add { pos ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    shape = groupShape(pos),
                                    borderWidth = 0.5.dp,
                                    alphaScale = 0.82f,
                                ),
                        ) {
                            PlayerCastMenuRow(musicPlayer)
                        }
                    }
                    add { pos -> MenuActionRow(Icons.Filled.Language, "Open in Last.fm", showTrailingChevron = true, position = pos) { openUrl(context, buildLastFmUrl(target)); onDismiss() } }
                    if (onRefreshArtwork != null) {
                        add { pos -> MenuActionRow(Icons.Filled.Refresh, "Refresh Cover Art", position = pos) { onRefreshArtwork(); onDismiss() } }
                    }
                    if (capabilities.showCopyActions) {
                        add { pos -> MenuActionRow(Icons.Filled.ContentCopy, "Copy Song", position = pos) { clipboard.setText(AnnotatedString("${t.name} \u2014 ${t.artist}")); onDismiss() } }
                    }
                    add { pos ->
                        MenuActionRow(Icons.Filled.Info, "Details & Audio Specs", showTrailingChevron = true, position = pos) {
                            showDetailsSheet = true
                        }
                    }
                    add { pos ->
                        MenuActionRow(Icons.Filled.ThumbDown, "Don't recommend again", danger = true, position = pos) {
                            exclusionViewModel.exclude(t.name, t.artist)
                            onDismiss()
                        }
                    }
                    if (onRemoveFromPlaylist != null) {
                        add { pos ->
                            MenuActionRow(Icons.Filled.Delete, "Remove from Playlist", danger = true, position = pos) {
                                onRemoveFromPlaylist()
                                onDismiss()
                            }
                        }
                    }
                    if (onRemoveFromQueue != null) {
                        add { pos ->
                            MenuActionRow(Icons.Filled.Delete, "Remove from Queue", danger = true, position = pos) {
                                onRemoveFromQueue()
                                onDismiss()
                            }
                        }
                    }
                }
                ExpressiveGroup(rowCount = rows.size) { index, position -> rows[index](position) }
            } else if (target is TrackMenuTarget.Artist) {
                val rows = buildList<@Composable (GroupPosition) -> Unit> {
                    add { pos ->
                        MenuActionRow(Icons.Filled.Person, "View Artist Page", position = pos) {
                            artistAlbumViewModel.openArtist(target.name)
                            onDismiss()
                        }
                    }
                    add { pos ->
                        MenuActionRow(Icons.Filled.Language, "Open in Last.fm", position = pos) {
                            openUrl(context, buildLastFmUrl(target))
                            onDismiss()
                        }
                    }
                }
                ExpressiveGroup(rowCount = rows.size) { index, position -> rows[index](position) }
            } else if (target is TrackMenuTarget.Album) {
                val rows = buildList<@Composable (GroupPosition) -> Unit> {
                    add { pos ->
                        MenuActionRow(Icons.Filled.Album, "View Album Page", position = pos) {
                            artistAlbumViewModel.openAlbum(target.name, target.artist)
                            onDismiss()
                        }
                    }
                    if (target.artist.isNotBlank()) {
                        add { pos ->
                            MenuActionRow(Icons.Filled.Person, "View Artist (${target.artist})", position = pos) {
                                artistAlbumViewModel.openArtist(target.artist)
                                onDismiss()
                            }
                        }
                    }
                    add { pos ->
                        MenuActionRow(Icons.Filled.Language, "Open in Last.fm", position = pos) {
                            openUrl(context, buildLastFmUrl(target))
                            onDismiss()
                        }
                    }
                }
                ExpressiveGroup(rowCount = rows.size) { index, position -> rows[index](position) }
            }
        }
    }
}

/**
 * "Start Mix with this Song" (§6) — a featured card rather than a plain
 * text row, so it reads as the primary action in the sheet. Colored with
 * the app's live accent (MaterialTheme.colorScheme.primary), which already
 * reflects whichever source is currently driving the theme — a manual
 * preset, Monochrome, wallpaper Dynamic Color, or (when active) the
 * Dynamic Now Playing Theme's extracted artwork palette. There's no
 * separate "which accent source" branch to maintain here: reading
 * colorScheme.primary is inherently correct for all of them since that's
 * exactly the value ThemeRepository recomputes for whichever source is
 * currently active.
 */
@Composable
private fun TrackMenuHeader(
    title: String,
    artist: String,
    artworkUrl: String?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkImage(
            name = title,
            artist = artist,
            embeddedUrl = artworkUrl,
            fallbackIcon = Icons.Filled.MusicNote,
            decodeSizePx = 128,
            crossfade = false,
            modifier = Modifier
                .size(44.dp)
                .clip(SquircleShape(12.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (artist.isNotBlank()) {
                Text(
                    text = artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StartMixCard(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        border = androidx.compose.foundation.BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
        ),
        shape = SquircleShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .padding(horizontal = 14.dp, vertical = 11.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Shuffle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Text(
                "Start Mix with this Song",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.AutoMirrored.Filled.ArrowForwardIos,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.78f),
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

/** Three balanced quick actions directly below Start Mix. */
@Composable
private fun QuickActionsRow(
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToPlaylist: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        QuickActionCard(Icons.Filled.PlayCircle, "Play", Modifier.weight(1f), onPlay)
        QuickActionCard(Icons.Filled.QueuePlayNext, "Play next", Modifier.weight(1f), onPlayNext)
        QuickActionCard(Icons.AutoMirrored.Filled.PlaylistAdd, "Playlist", Modifier.weight(1f), onAddToPlaylist)
    }
}

@Composable
private fun QuickActionCard(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .liquidGlassSurface(
                shape = SquircleShape(16.dp),
                borderWidth = 0.5.dp,
                alphaScale = 0.80f,
            )
            .clip(SquircleShape(16.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(21.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MenuActionRow(
    icon: ImageVector,
    label: String,
    danger: Boolean = false,
    showTrailingChevron: Boolean = false,
    position: GroupPosition = GroupPosition.SINGLE,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val contentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val badgeColor = if (danger) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    }
    val badgeContentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = groupShape(position),
                borderWidth = 0.5.dp,
                alphaScale = 0.82f,
            )
            .clip(groupShape(position))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(SquircleShape(10.dp))
                    .background(badgeColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = badgeContentColor, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(14.dp))
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (showTrailingChevron) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.AutoMirrored.Filled.ArrowForwardIos,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@Composable
private fun MenuToggleRow(
    icon: ImageVector,
    label: String,
    subtitle: String,
    checked: Boolean,
    position: GroupPosition = GroupPosition.SINGLE,
    onCheckedChange: (Boolean) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val badgeColor = if (checked) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    }
    val badgeTint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = groupShape(position),
                borderWidth = 0.5.dp,
                alphaScale = 0.82f,
            )
            .clip(groupShape(position))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { onCheckedChange(!checked) },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(SquircleShape(10.dp))
                    .background(badgeColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = badgeTint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
        }
    }
}

@Composable
private fun MenuInfoRow(
    icon: ImageVector,
    text: String,
    loading: Boolean,
    position: GroupPosition = GroupPosition.SINGLE,
    onClick: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = groupShape(position),
                borderWidth = 0.5.dp,
                alphaScale = 0.82f,
            )
            .clip(groupShape(position))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(SquircleShape(10.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                ExpressiveInlineLoadingIndicator(
                    modifier = Modifier.padding(start = 8.dp),
                    size = 14.dp,
                    strokeWidth = 2.dp,
                )
            } else if (onClick != null) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.AutoMirrored.Filled.ArrowForwardIos,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}
