package com.neonsong.app.ui.playlist
import androidx.compose.foundation.shape.RoundedCornerShape
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.rememberLayerBackdrop
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.profilePhotoFade
import com.neonsong.app.ui.common.profileReveal
import androidx.compose.foundation.layout.asPaddingValues
import com.neonsong.app.ui.common.NeonLivingCanvas
import com.neonsong.app.ui.common.expressivePressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.rounded.MyLocation
import com.neonsong.app.ui.common.GlassAlertDialog as AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.generate.GeneratedTrack
import com.neonsong.app.data.playlist.LIKED_SONGS_MODE
import com.neonsong.app.data.playlist.SavedPlaylist
import com.neonsong.app.data.playlist.isYouTubeOnly
import com.neonsong.app.playback.toPlayableTrack
import com.neonsong.app.ui.common.ArtworkImage
import com.neonsong.app.ui.common.ExpressiveLoadingIndicator
import com.neonsong.app.ui.theme.LiquidGlassButton
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.ui.common.PlaylistCover
import com.neonsong.app.ui.common.TrackContextMenuSheet
import com.neonsong.app.ui.common.TrackMenuCapabilities
import com.neonsong.app.ui.common.TrackMenuTarget
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.rememberAdaptiveHeaderHeight
import com.neonsong.app.ui.shell.FloatingNavDefaults
import com.neonsong.app.ui.theme.ArtworkShape
import com.neonsong.app.ui.theme.ExpressivePillShape
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

private val DetailRowShape = SquircleShape(16.dp)
private val DetailHandleShape = RoundedCornerShape(14.dp)
private val DetailHeaderShape = SquircleShape(topStart = 0.dp, topEnd = 0.dp, bottomStart = 24.dp, bottomEnd = 24.dp)

enum class PlaylistTrackSort(val label: String) {
    CUSTOM("Custom order"),
    DATE_ADDED("Date added"),
    NAME("Name"),
    ARTIST("Artist"),
    PLAY_TIME("Play time"),
}

internal object PlaylistSortMemory {
    private const val PREFS = "playlist_track_sort"
    private const val GLOBAL_KEY = "global_last_sort"

    fun load(context: android.content.Context, playlistId: Long): Pair<PlaylistTrackSort, Boolean> {
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val raw = prefs.getString(playlistId.toString(), null)
            ?: prefs.getString(GLOBAL_KEY, null)
            ?: return PlaylistTrackSort.CUSTOM to true
        val sort = PlaylistTrackSort.entries.firstOrNull { it.name == raw.substringBefore(':') }
            ?: return PlaylistTrackSort.CUSTOM to true
        return sort to (raw.substringAfter(':') == "asc")
    }

    fun save(context: android.content.Context, playlistId: Long, sort: PlaylistTrackSort, ascending: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
        val serialized = "${sort.name}:${if (ascending) "asc" else "desc"}"
        prefs.putString(playlistId.toString(), serialized)
        prefs.putString(GLOBAL_KEY, serialized)
        prefs.apply()
    }
}

private fun formatDate(millis: Long): String =
    SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(millis))

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun PlaylistDetailScreen(
    playlistId: Long,
    onBack: () -> Unit,
    onOpenPlaylist: ((Long) -> Unit)? = null,
    viewModel: PlaylistViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val musicPlayer = com.neonsong.app.ui.player.LocalMusicPlayer.current
    val playbackState by musicPlayer.chromeState.collectAsStateWithLifecycle()
    val backgroundBeat = com.neonsong.app.ui.common.rememberMusicBeatState(musicPlayer, playbackState.isPlaying)

    LaunchedEffect(playlistId) {
        viewModel.loadDetail(playlistId)
    }

    LaunchedEffect(state.toastMessage) {
        state.toastMessage?.let { msg ->
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.dismissToast()
        }
    }

    val currentFound = state.detailPlaylist?.takeIf { it.id == playlistId }
        ?: state.playlists.firstOrNull { it.id == playlistId }
    var cachedPlaylist by remember(playlistId) {
        mutableStateOf(currentFound)
    }
    LaunchedEffect(currentFound) {
        if (currentFound != null) cachedPlaylist = currentFound
    }
    val playlist = currentFound ?: cachedPlaylist

    if (playlist == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            ExpressiveLoadingIndicator(message = "Loading playlist...")
        }
        return
    }

    val isThisPlaylistLoaded =
        playbackState.sourceLabel == playlist.title && playbackState.current != null
    val isThisPlaylistPlaying = playbackState.isPlaying && isThisPlaylistLoaded
    var coverEditorOpen by rememberSaveable { mutableStateOf(false) }
    var coverPickerPending by remember { mutableStateOf(false) }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            viewModel.setCustomCover(playlistId, uri.toString())
        }
        coverPickerPending = false
    }

    var menuTarget by remember { mutableStateOf<GeneratedTrack?>(null) }
    var overflowMenuOpen by remember { mutableStateOf(false) }
    val syncedPlaylistIds by viewModel.syncedPlaylistIds.collectAsStateWithLifecycle()
    var sortMenuOpen by remember { mutableStateOf(false) }
    val initialSort = remember(playlistId) { PlaylistSortMemory.load(context, playlistId) }
    var currentSort by rememberSaveable(playlistId) { mutableStateOf(initialSort.first) }
    var sortAscending by rememberSaveable(playlistId) { mutableStateOf(initialSort.second) }
    var isReorderLocked by rememberSaveable(playlistId) { mutableStateOf(true) }
    var searchQuery by rememberSaveable(playlistId) { mutableStateOf("") }
    var isSearchActive by rememberSaveable(playlistId) { mutableStateOf(false) }

    val displayTracks = remember(playlist.tracks, currentSort, sortAscending, searchQuery) {
        val sorted = when (currentSort) {
            PlaylistTrackSort.CUSTOM -> if (sortAscending) playlist.tracks else playlist.tracks.reversed()
            PlaylistTrackSort.DATE_ADDED -> if (sortAscending) playlist.tracks else playlist.tracks.reversed()
            PlaylistTrackSort.NAME -> if (sortAscending) {
                playlist.tracks.sortedBy { it.name.lowercase() }
            } else {
                playlist.tracks.sortedByDescending { it.name.lowercase() }
            }
            PlaylistTrackSort.ARTIST -> if (sortAscending) {
                playlist.tracks.sortedBy { it.artist.lowercase() }
            } else {
                playlist.tracks.sortedByDescending { it.artist.lowercase() }
            }
            PlaylistTrackSort.PLAY_TIME -> if (sortAscending) {
                playlist.tracks.sortedBy { it.playcount ?: it.listeners ?: 0L }
            } else {
                playlist.tracks.sortedByDescending { it.playcount ?: it.listeners ?: 0L }
            }
        }
        if (searchQuery.isNotBlank()) {
            val q = searchQuery.lowercase()
            sorted.filter { it.name.lowercase().contains(q) || it.artist.lowercase().contains(q) }
        } else {
            sorted
        }
    }

    val listState = rememberLazyListState()
    val dragScope = rememberCoroutineScope()
    var draggingIndex by remember(playlistId) { mutableIntStateOf(-1) }
    var dragOffsetY by remember(playlistId) { mutableFloatStateOf(0f) }
    // Single throttled edge auto-scroll job. The old code launched a fresh
    // `dragScope.launch { scrollBy() }` on EVERY drag callback inside the edge
    // zone — dozens of concurrent scrollBy() mutators racing layoutInfo reads
    // and moveTrack() recompositions, which kills the app at the viewport edge.
    var edgeScrollJob by remember(playlistId) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun cancelEdgeScroll() {
        edgeScrollJob?.cancel()
        edgeScrollJob = null
    }
    // Permanent reorder only makes sense on the stored order: Custom (ascending)
    // on a local playlist with the lock opened.
    val reorderEnabled = !isReorderLocked &&
        !playlist.isYouTubeOnly &&
        currentSort == PlaylistTrackSort.CUSTOM &&
        sortAscending
    // Stable content keys aligned to the DISPLAYED order (not playlist.tracks
    // order) so animateItem() never sees duplicate or shifting keys at the
    // scroll edge. The old code built keys from playlist.tracks but consumed
    // them by displayTracks index — reversed/sorted lists then reused the
    // wrong key per row, which crashes Lazy layout ("key was already used" /
    // anchor out of bounds) on fast edge flings. Duplicates get occurrence
    // suffixes; album disambiguates same name+artist across releases.
    val displayKeys = remember(displayTracks) {
        val counts = mutableMapOf<String, Int>()
        displayTracks.map { track ->
            val base = if (track.url.isNotBlank()) {
                "url:${track.url}"
            } else {
                "t:${track.name.lowercase()}|${track.artist.lowercase()}|${track.album?.lowercase().orEmpty()}"
            }
            val n = counts.getOrDefault(base, 0)
            counts[base] = n + 1
            "$base#$n"
        }
    }
    LaunchedEffect(playlist.tracks.size, displayTracks.size) {
        if (draggingIndex < 0 || draggingIndex >= displayTracks.size) {
            cancelEdgeScroll()
            draggingIndex = -1
            dragOffsetY = 0f
        }
    }
    val entrance = remember(playlistId) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(entrance) {
        entrance.animateTo(1f, tween(320, easing = ExpressiveMotion.AppleEaseOut))
    }

    val detailBackdrop = rememberLayerBackdrop()
    val isGlass = isLiquidGlassBackdropSupported()

    val fallbackArtworkTrack = remember(playlist.id, playlist.customCoverUri, playlist.tracks.firstOrNull()?.artworkUrl) {
        val coverUrl = playlist.customCoverUri?.takeIf { it.isNotBlank() }
            ?: playlist.tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
        coverUrl?.let { com.neonsong.app.playback.PlayableTrack(title = playlist.title, artist = "", artworkUrl = it) }
    }

    NeonLivingCanvas(
        currentTrack = playbackState.current,
        fallbackTrack = fallbackArtworkTrack,
        beatLevel = backgroundBeat,
        isPlaying = playbackState.isPlaying || playbackState.current == null,
        isScrolling = false,
    ) {
        val adaptiveCoverHeight = rememberAdaptiveHeaderHeight(
            smallPhone = 380.dp,
            standardPhone = 440.dp,
            largePhone = 480.dp,
            tablet = 520.dp,
        )
        val pageColor = MaterialTheme.colorScheme.background
        val titleTop = adaptiveCoverHeight * 0.77f
        val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val threshold = with(androidx.compose.ui.platform.LocalDensity.current) {
            (titleTop - statusBar - 48.dp).roundToPx().coerceAtLeast(1)
        }
        val showScrolledHeader by remember(listState, threshold) {
            derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset >= threshold }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .liquidGlassSource(if (isGlass) detailBackdrop else null),
        ) {
            // The list moves over the slower cover and meets the page background at its lower edge.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(adaptiveCoverHeight)
                    .graphicsLayer {
                        val offset = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else size.height
                        translationY = -offset * 0.45f
                        alpha = entrance.value * (1f - (offset / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f))
                        scaleX = 1f + 0.035f * (1f - entrance.value)
                        scaleY = scaleX
                    }
                    .profilePhotoFade(0.68f),
            ) {
                PlaylistCover(playlist = playlist, modifier = Modifier.fillMaxSize(), cornerRadius = 0.dp)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color.Black.copy(alpha = 0.45f),
                                0.35f to Color.Black.copy(alpha = 0.14f),
                                0.66f to pageColor.copy(alpha = 0.72f),
                                0.86f to pageColor,
                                1.00f to pageColor,
                            ),
                        ),
                )
            }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = com.neonsong.app.ui.theme.NeonSpacing.ScreenHorizontal,
                end = com.neonsong.app.ui.theme.NeonSpacing.ScreenHorizontal,
                top = 0.dp,
                bottom = com.neonsong.app.ui.theme.LocalBottomChromePadding.current,
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp),
            modifier = Modifier
                .fillMaxSize()
                .adaptiveContentWidth(maxWidth = 860.dp)
                .align(Alignment.TopCenter),
        ) {
            // Hero Header Section
            item(key = "hero_section") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = titleTop)
                        .padding(horizontal = 4.dp)
                        .profileReveal(entrance, 0.12f),
                ) {
                    // Big Bold Playlist Title (overlaid in hero)
                    Text(
                        text = playlist.title,
                        modifier = Modifier.graphicsLayer {
                            val offset = listState.firstVisibleItemScrollOffset.toFloat()
                            val t = (offset / threshold).coerceIn(0f, 1f)
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f)
                            scaleX = 1f - t * 0.12f
                            scaleY = scaleX
                            alpha = ((1.06f - t) / 0.16f).coerceIn(0f, 1f)
                        },
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-1.0).sp,
                        ),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(Modifier.height(10.dp))

                    // Metadata line (tracks count & date)
                    Text(
                        text = if (playlist.isYouTubeOnly) {
                            playlist.remoteTrackCount?.let { "$it songs • YouTube Music" } ?: "YouTube Music"
                        } else {
                            "${playlist.tracks.size} songs \u2022 ${formatDate(playlist.createdAtMillis)}"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )

                    Spacer(Modifier.height(16.dp))

                    // Minimalist Hero Action Buttons (Shuffle • Big Play Pill • Locate)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Circular Shuffle Button
                        LiquidGlassIconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (isThisPlaylistPlaying) {
                                    musicPlayer.toggleShuffle()
                                } else if (displayTracks.isNotEmpty()) {
                                    val playableTracks = displayTracks.map(GeneratedTrack::toPlayableTrack)
                                    val randomIndex = playableTracks.indices.random()
                                    musicPlayer.playQueue(
                                        playableTracks,
                                        startIndex = randomIndex,
                                        sourceLabel = playlist.title,
                                        startShuffled = true,
                                    )
                                }
                            },
                            modifier = Modifier.size(48.dp),
                            shape = CircleShape,
                            accentTint = if (isThisPlaylistPlaying && playbackState.shuffleEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.secondary
                            },
                            contentDescription = "Shuffle playlist",
                        ) {
                            Icon(
                                Icons.Filled.Shuffle,
                                contentDescription = null,
                                tint = if (isThisPlaylistPlaying && playbackState.shuffleEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        // Prominent Center Play / Playing Pill Button with Spring Physics
                        LiquidGlassButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (isThisPlaylistLoaded) {
                                    musicPlayer.togglePlayPause()
                                } else if (displayTracks.isNotEmpty()) {
                                    musicPlayer.playQueue(
                                        displayTracks.map(GeneratedTrack::toPlayableTrack),
                                        startIndex = 0,
                                        sourceLabel = playlist.title,
                                    )
                                }
                            },
                            enabled = isThisPlaylistLoaded || displayTracks.isNotEmpty(),
                            shape = CircleShape,
                            modifier = Modifier
                                .height(48.dp)
                                .padding(horizontal = 2.dp)
                                .widthIn(min = 128.dp),
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                if (isThisPlaylistPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                when {
                                    isThisPlaylistPlaying -> "Pause"
                                    isThisPlaylistLoaded -> "Resume"
                                    else -> "Play"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        // Locate current song
                        LiquidGlassIconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val playingTrack = playbackState.current
                                if (playingTrack != null && isThisPlaylistPlaying) {
                                    val index = displayTracks.indexOfFirst { it.name.equals(playingTrack.title, ignoreCase = true) && it.artist.equals(playingTrack.artist, ignoreCase = true) }
                                    if (index >= 0) {
                                        dragScope.launch { listState.animateScrollToItem(index + 1) } // +1 for the hero section
                                    }
                                }
                            },
                            modifier = Modifier.size(48.dp),
                            shape = CircleShape,
                            accentTint = MaterialTheme.colorScheme.secondary,
                            contentDescription = "Locate playing song",
                        ) {
                            Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // Sort Filter Pill & Lock Icon Row (Custom order, Date added, Name, Artist, Play time)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            LiquidGlassButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    sortMenuOpen = true
                                },
                                shape = ExpressivePillShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = currentSort.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Icon(
                                        imageVector = if (sortAscending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = sortMenuOpen,
                                onDismissRequest = { sortMenuOpen = false },
                                shape = RoundedCornerShape(20.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                tonalElevation = 6.dp,
                                shadowElevation = 10.dp,
                                modifier = Modifier.widthIn(min = 210.dp),
                            ) {
                                PlaylistTrackSort.entries.forEach { option ->
                                    val isSelected = currentSort == option
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = option.label,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                )
                                                Spacer(Modifier.width(16.dp))
                                                Icon(
                                                    imageVector = when {
                                                        isSelected && !sortAscending -> Icons.Filled.ArrowDownward
                                                        isSelected && sortAscending -> Icons.Filled.ArrowUpward
                                                        else -> Icons.Filled.SwapVert
                                                    },
                                                    contentDescription = null,
                                                    tint = if (isSelected) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                                    },
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        },
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val newSort: PlaylistTrackSort
                                            val newAscending: Boolean
                                            if (currentSort == option) {
                                                newSort = option
                                                newAscending = !sortAscending
                                            } else {
                                                newSort = option
                                                newAscending = option != PlaylistTrackSort.PLAY_TIME
                                            }
                                            currentSort = newSort
                                            sortAscending = newAscending
                                            PlaylistSortMemory.save(context, playlistId, newSort, newAscending)
                                            sortMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                if (playlist.isYouTubeOnly) {
                                    playlist.remoteTrackCount?.let { "$it tracks" } ?: "Tracks"
                                } else {
                                    "${playlist.tracks.size} tracks"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Medium,
                            )
                            LiquidGlassIconButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    isReorderLocked = !isReorderLocked
                                },
                                modifier = Modifier.size(36.dp),
                                accentTint = MaterialTheme.colorScheme.secondary,
                                contentDescription = if (isReorderLocked) "Reorder locked" else "Reorder unlocked",
                            ) {
                                Icon(
                                    imageVector = if (isReorderLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = isSearchActive,
                        enter = expandVertically(ExpressiveMotion.appleFluidSpring()) + fadeIn(tween(180)),
                        exit = shrinkVertically(ExpressiveMotion.appleFluidSpring()) + fadeOut(tween(130)),
                    ) {
                        androidx.compose.material3.OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search in playlist") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                AnimatedVisibility(
                                    visible = searchQuery.isNotEmpty(),
                                    enter = fadeIn(tween(150)) + scaleIn(
                                        initialScale = 0.78f,
                                        animationSpec = ExpressiveMotion.appleTactileSpring(),
                                    ),
                                    exit = fadeOut(tween(110)) + scaleOut(
                                        targetScale = 0.78f,
                                        animationSpec = tween(110),
                                    ),
                                ) {
                                    LiquidGlassIconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier.size(36.dp),
                                        contentDescription = "Clear search",
                                    ) {
                                        Icon(Icons.Filled.Close, contentDescription = null)
                                    }
                                }
                            },
                            shape = SquircleShape(16.dp),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                        )
                    }

                    Spacer(Modifier.height(6.dp))
                }
            }

            // Track items
            if (displayTracks.isEmpty()) {
                item(key = "empty_tracks", contentType = "empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.isDetailLoading) {
                            ExpressiveLoadingIndicator(message = "Loading tracks...")
                        } else if (searchQuery.isNotBlank()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "No tracks matching \"$searchQuery\"",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(onClick = { searchQuery = "" }) {
                                    Text("Clear search")
                                }
                            }
                        } else {
                            Text(
                                "No tracks in this playlist yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                if (!isReorderLocked && !reorderEnabled && !playlist.isYouTubeOnly && displayTracks.size > 1) {
                    item(key = "reorder_sort_hint", contentType = "hint") {
                        Text(
                            "Switch to Custom order to rearrange",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
                itemsIndexed(
                    items = displayTracks,
                    key = { index, _ ->
                        // Never fall back to a bare "track_$index": two rows
                        // would share one key after insert/delete and Lazy
                        // throws at the viewport edge. displayKeys is always
                        // exactly displayTracks.size long (same remember input).
                        displayKeys.getOrElse(index) { "pos_fallback_$index" }
                    },
                    contentType = { _, _ -> "playlist_track" },
                ) { index, track ->
                    val isPlayingThisSong = playbackState.isPlaying &&
                        playbackState.current?.title.equals(track.name, ignoreCase = true) &&
                        playbackState.current?.artist.equals(track.artist, ignoreCase = true)
                    val isDragging = reorderEnabled && index == draggingIndex
                    val stableKey = displayKeys.getOrElse(index) { "pos_fallback_$index" }

                    val dragLiftProgress = animateFloatAsState(
                        targetValue = if (isDragging) 1f else 0f,
                        animationSpec = ExpressiveMotion.FloatReleaseSpring,
                        label = "playlistDragLift",
                    )

                    Box(
                        modifier = Modifier
                            .animateItem(
                                fadeInSpec = tween(180),
                                fadeOutSpec = tween(130),
                                placementSpec = ExpressiveMotion.appleFluidSpring(),
                            )
                            .zIndex(if (isDragging) 1f else 0f)
                            .graphicsLayer {
                                val lift = dragLiftProgress.value
                                translationY = if (isDragging) dragOffsetY else 0f
                                shadowElevation = 18f * lift
                                val s = 1f + 0.025f * lift
                                scaleX = s
                                scaleY = s
                                alpha = 1f - 0.04f * lift
                            },
                    ) {
                        NativeTrackRow(
                            index = index + 1,
                            track = track,
                            isPlaying = isPlayingThisSong,
                            showDivider = index < displayTracks.lastIndex,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (displayTracks.isEmpty()) return@NativeTrackRow
                                // index is from composition time; match track by key first to avoid list mutation drift
                                val trackIndex = displayTracks.indexOfFirst { it.key == track.key }.takeIf { it >= 0 }
                                val safeIndex = trackIndex ?: index.coerceIn(displayTracks.indices)
                                runCatching {
                                    musicPlayer.playQueue(
                                        displayTracks.map(GeneratedTrack::toPlayableTrack),
                                        startIndex = safeIndex,
                                        sourceLabel = playlist.title,
                                        startShuffled = playbackState.shuffleEnabled,
                                    )
                                }
                            },
                            onMenu = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                menuTarget = track
                            },
                            dragHandle = if (!reorderEnabled) {
                                null
                            } else {
                                {
                                    Icon(
                                        Icons.Filled.DragHandle,
                                        stringResource(com.neonsong.app.R.string.queue_drag_hint),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDragging) 1f else 0.6f),
                                        modifier = Modifier
                                            .padding(start = 4.dp)
                                            .size(40.dp)
                                            .clip(DetailHandleShape)
                                            .background(
                                                if (isDragging) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                                else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                                            )
                                            .padding(8.dp)
                                            .pointerInput(stableKey) {
                                                detectDragGestures(
                                                    onDragStart = {
                                                        draggingIndex = index
                                                        dragOffsetY = 0f
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    },
                                                    onDragEnd = {
                                                        cancelEdgeScroll()
                                                        draggingIndex = -1
                                                        dragOffsetY = 0f
                                                    },
                                                    onDragCancel = {
                                                        cancelEdgeScroll()
                                                        draggingIndex = -1
                                                        dragOffsetY = 0f
                                                    },
                                                    onDrag = { change, dragAmount ->
                                                        change.consume()
                                                        val source = draggingIndex
                                                        if (source < 0 || source !in displayTracks.indices) {
                                                            cancelEdgeScroll()
                                                            return@detectDragGestures
                                                        }
                                                        dragOffsetY += dragAmount.y
                                                        // layoutInfo can throw while the list is
                                                        // recomposing under moveTrack(); never let a
                                                        // scroll-edge read crash the app.
                                                        val layoutInfo = runCatching { listState.layoutInfo }.getOrNull()
                                                            ?: return@detectDragGestures
                                                        val visible = runCatching { layoutInfo.visibleItemsInfo }.getOrNull()
                                                            ?: return@detectDragGestures
                                                        if (visible.isEmpty()) return@detectDragGestures
                                                        val draggedInfo = visible
                                                            .firstOrNull { it.index == source + 1 }
                                                            ?: return@detectDragGestures
                                                        val draggedCenter = draggedInfo.offset + draggedInfo.size / 2 + dragOffsetY.toInt()
                                                        // +1 offsets the hero header item at position 0.
                                                        val target = visible.firstOrNull { info ->
                                                            val trackIndex = info.index - 1
                                                            info.index != source + 1 &&
                                                                trackIndex in displayTracks.indices &&
                                                                draggedCenter in info.offset..(info.offset + info.size)
                                                        }?.index?.minus(1)
                                                        if (target != null && target != source && target in displayTracks.indices) {
                                                            runCatching { viewModel.moveTrack(playlistId, source, target) }
                                                            val targetInfo = runCatching {
                                                                listState.layoutInfo.visibleItemsInfo
                                                                    .firstOrNull { it.index == target + 1 }
                                                            }.getOrNull()
                                                            if (targetInfo != null) {
                                                                dragOffsetY += (draggedInfo.offset - targetInfo.offset).toFloat()
                                                            }
                                                            draggingIndex = target
                                                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
                                                        }
                                                        val viewportStart = runCatching { layoutInfo.viewportStartOffset }.getOrDefault(0)
                                                        val viewportEnd = runCatching { layoutInfo.viewportEndOffset }.getOrDefault(0)
                                                        if (viewportEnd <= viewportStart) {
                                                            cancelEdgeScroll()
                                                            return@detectDragGestures
                                                        }
                                                        val edgeZone = 180
                                                        val direction = when {
                                                            draggedCenter < viewportStart + edgeZone -> -1f
                                                            draggedCenter > viewportEnd - edgeZone -> 1f
                                                            else -> 0f
                                                        }
                                                        if (direction == 0f) {
                                                            cancelEdgeScroll()
                                                        } else if (edgeScrollJob?.isActive != true) {
                                                            edgeScrollJob = dragScope.launch {
                                                                while (isActive && draggingIndex >= 0) {
                                                                    runCatching { listState.scrollBy(direction * 16f) }
                                                                    delay(16L)
                                                                }
                                                            }
                                                        }
                                                    },
                                                )
                                            },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    // 2. Floating Top Bar (outside liquidGlassSource so it refracts the scrolling list!)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .align(Alignment.TopCenter)
            .then(
                if (showScrolledHeader) {
                    Modifier.liquidGlassChrome(
                        shape = DetailHeaderShape,
                        preset = LiquidGlassPreset.Header,
                        backdrop = detailBackdrop,
                    )
                } else Modifier,
            ),
    ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveContentWidth(maxWidth = 860.dp)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidGlassIconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp),
                    contentDescription = "Back",
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = if (showScrolledHeader) MaterialTheme.colorScheme.onSurface else Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedVisibility(
                        visible = showScrolledHeader,
                        enter = fadeIn(tween(180)) + scaleIn(
                            initialScale = 0.94f,
                            animationSpec = ExpressiveMotion.appleTactileSpring(),
                        ),
                        exit = fadeOut(tween(140)) + scaleOut(
                            targetScale = 0.94f,
                            animationSpec = tween(140),
                        ),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(32.dp)) {
                                PlaylistCover(
                                    playlist = playlist,
                                    modifier = Modifier.fillMaxSize(),
                                    cornerRadius = 8.dp,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = playlist.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showScrolledHeader && playlist.tracks.isNotEmpty(),
                    enter = fadeIn(tween(180)) + scaleIn(
                        initialScale = 0.88f,
                        animationSpec = ExpressiveMotion.appleTactileSpring(),
                    ),
                    exit = fadeOut(tween(130)) + scaleOut(
                        targetScale = 0.88f,
                        animationSpec = tween(130),
                    ),
                ) {
                    LiquidGlassIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val playingTrack = playbackState.current
                            if (playingTrack != null && isThisPlaylistPlaying) {
                                val index = displayTracks.indexOfFirst { it.name.equals(playingTrack.title, ignoreCase = true) && it.artist.equals(playingTrack.artist, ignoreCase = true) }
                                if (index >= 0) {
                                    dragScope.launch { listState.animateScrollToItem(index + 1) }
                                }
                            }
                        },
                        modifier = Modifier.size(42.dp),
                        accentTint = MaterialTheme.colorScheme.secondary,
                        contentDescription = "Locate playing song",
                    ) {
                        Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.width(6.dp))

                // Circular glass actions stay legible over both the cover and scrolled header.
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LiquidGlassIconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                isSearchActive = !isSearchActive
                                if (!isSearchActive) searchQuery = ""
                            },
                            modifier = Modifier.size(42.dp),
                            accentTint = if (isSearchActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                            contentDescription = "Search in playlist",
                        ) {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = null,
                                tint = if (isSearchActive) MaterialTheme.colorScheme.primary else if (showScrolledHeader) MaterialTheme.colorScheme.onSurface else Color.White,
                            )
                        }
                        Box {
                            LiquidGlassIconButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    overflowMenuOpen = true
                                },
                                modifier = Modifier.size(42.dp),
                                accentTint = MaterialTheme.colorScheme.secondary,
                                contentDescription = "Playlist options",
                            ) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = null,
                                    tint = if (showScrolledHeader) MaterialTheme.colorScheme.onSurface else Color.White,
                                )
                            }

                        DropdownMenu(
                            expanded = overflowMenuOpen,
                            onDismissRequest = { overflowMenuOpen = false },
                            shape = RoundedCornerShape(24.dp),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 6.dp,
                            shadowElevation = 12.dp,
                        ) {
                            DropdownMenuItem(
                                text = { Text(if (playlist.isPinned) "Unpin playlist" else "Pin to top") },
                                leadingIcon = { Icon(Icons.Filled.PushPin, contentDescription = null) },
                                onClick = {
                                    viewModel.togglePinned(playlistId)
                                    overflowMenuOpen = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Download all songs") },
                                leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    viewModel.downloadPlaylist(playlistId)
                                    overflowMenuOpen = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Cancel playlist downloads") },
                                leadingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    viewModel.cancelPlaylistDownloads(playlistId)
                                    overflowMenuOpen = false
                                },
                            )
                            if (playlist.isYouTubeOnly) {
                                DropdownMenuItem(
                                    text = { Text("Make available locally") },
                                    leadingIcon = { Icon(Icons.Filled.BookmarkAdd, contentDescription = null) },
                                    onClick = {
                                        viewModel.makeLocal(playlistId)
                                        overflowMenuOpen = false
                                    },
                                )
                            } else {
                                if (playlist.mode != LIKED_SONGS_MODE) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (state.regeneratingId == playlistId) "Regenerating…"
                                                else "Regenerate playlist",
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.Refresh,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        },
                                        enabled = state.regeneratingId == null,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            viewModel.regenerate(playlistId) { newId ->
                                                onOpenPlaylist?.invoke(newId)
                                            }
                                            overflowMenuOpen = false
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Change cover image") },
                                    leadingIcon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = null) },
                                    onClick = {
                                        coverEditorOpen = true
                                        overflowMenuOpen = false
                                    },
                                )
                                if (playlist.mode != LIKED_SONGS_MODE) {
                                    DropdownMenuItem(
                                        text = { Text("Rename playlist") },
                                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                        onClick = {
                                            viewModel.requestRename(playlistId)
                                            overflowMenuOpen = false
                                        },
                                    )
                                }
                            }
                            DropdownMenuItem(
                                text = { Text("Export / Share") },
                                leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                onClick = {
                                    viewModel.openExportSheet(playlistId)
                                    overflowMenuOpen = false
                                },
                            )
                            if (!playlist.isYouTubeOnly) {
                                val isSyncedToYt = syncedPlaylistIds == null || playlistId in (syncedPlaylistIds ?: emptySet())
                                DropdownMenuItem(
                                    text = { Text(if (isSyncedToYt) "Syncing to YouTube Music" else "Sync to YouTube Music") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.CloudSync,
                                            contentDescription = null,
                                            tint = if (isSyncedToYt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewModel.toggleYtSync(playlistId)
                                        overflowMenuOpen = false
                                    },
                                )
                            }
                                DropdownMenuItem(
                                    text = { Text("Delete playlist", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = {
                                        viewModel.requestDelete(playlistId)
                                        overflowMenuOpen = false
                                    },
                                )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = state.regeneratingId == playlistId,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = com.neonsong.app.ui.theme.LocalBottomChromePadding.current),
        ) {
            Surface(
                shape = ExpressivePillShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                shadowElevation = 8.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator(
                        size = 20.dp,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        strokeWidth = 2.dp,
                    )
                    Text(
                        "Building a fresh playlist…",
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        // Toasts
        state.toastMessage?.let { msg ->
            LaunchedEffect(msg) {
                kotlinx.coroutines.delay(3000)
                viewModel.dismissToast()
            }
            Surface(
                shape = ExpressivePillShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = com.neonsong.app.ui.theme.LocalBottomChromePadding.current),
            ) {
                Text(
                    msg,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        }
    }

    // Cover Editor Dialog
    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = coverEditorOpen, exitDurationMs = 210L) {
        AlertDialog(
            onDismissRequest = { coverEditorOpen = false },
            title = { Text("Playlist cover") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PlaylistCover(playlist = playlist, modifier = Modifier.size(140.dp), cornerRadius = 26.dp)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (playlist.customCoverUri.isNullOrBlank()) {
                            "Automatic cover uses the first song with available artwork metadata."
                        } else {
                            "This playlist is using your selected image."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        coverPickerPending = true
                        coverEditorOpen = false
                        coverPicker.launch(arrayOf("image/*"))
                    },
                ) {
                    Text(if (playlist.customCoverUri.isNullOrBlank()) "Choose image" else "Change image")
                }
            },
            dismissButton = {
                Row {
                    if (!playlist.customCoverUri.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                viewModel.setCustomCover(playlistId, null)
                                coverEditorOpen = false
                            },
                        ) { Text("Use automatic") }
                    }
                    TextButton(onClick = { coverEditorOpen = false }) { Text("Done") }
                }
            },
        )
    }

    // Delete confirmation dialog
    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = state.deleteConfirmForPlaylistId != null, exitDurationMs = 210L) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDeleteConfirm,
            title = { Text("Delete playlist?") },
            text = { Text("This will permanently remove \"${playlist.title}\".") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.confirmDelete()
                    onBack()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissDeleteConfirm) { Text("Cancel") } },
        )
    }

    // Rename dialog
    com.neonsong.app.ui.common.SmoothNullableOverlay(value = state.renamePlaylistId, exitDurationMs = 210L) { id ->
        var title by remember(id) { mutableStateOf(playlist.title) }
        AlertDialog(
            onDismissRequest = viewModel::dismissRename,
            title = { Text("Rename playlist") },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Playlist name") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.renamePlaylist(title) }, enabled = title.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissRename) { Text("Cancel") } },
        )
    }

    // Export bottom sheet
    state.exportSheetForPlaylistId?.let { id ->
        ExportBottomSheet(
            onDismiss = viewModel::dismissExportSheet,
            onSaveCsv = { viewModel.exportSave(id, ExportFormat.CSV) },
            onSaveM3u = { viewModel.exportSave(id, ExportFormat.M3U) },
            onShareCsv = { viewModel.exportShare(id, ExportFormat.CSV) },
            onShareM3u = { viewModel.exportShare(id, ExportFormat.M3U) },
        )
    }

    // Track Context Menu
    com.neonsong.app.ui.common.SmoothNullableOverlay(value = menuTarget, exitDurationMs = 240L) { track ->
        TrackContextMenuSheet(
            target = TrackMenuTarget.Track(track.name, track.artist, track.url),
            capabilities = TrackMenuCapabilities(showCopyActions = true, showDeleteScrobble = true),
            playbackSourceLabel = playlist.title,
            onDismiss = { menuTarget = null },
            onRemoveFromPlaylist = {
                val realIndex = playlist.tracks.indexOfFirst {
                    (it.url.isNotBlank() && it.url == track.url) ||
                        (it.name.equals(track.name, ignoreCase = true) && it.artist.equals(track.artist, ignoreCase = true))
                }
                if (realIndex >= 0) {
                    viewModel.removeTrack(playlistId, realIndex)
                }
            },
            onDeleteScrobble = { name, artist -> viewModel.deleteScrobble(name, artist) },
            onRefreshArtwork = { viewModel.refreshArtwork(track.name, track.artist) },
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NativeTrackRow(
    index: Int,
    track: GeneratedTrack,
    isPlaying: Boolean,
    showDivider: Boolean = false,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    dragHandle: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val primary = MaterialTheme.colorScheme.primary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .expressivePressScale(interactionSource)
            .clip(DetailRowShape)
            .background(if (isPlaying) primary.copy(alpha = 0.11f) else Color.Transparent)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick,
                onLongClick = if (dragHandle != null) null else onMenu,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.width(30.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = index.toString(),
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Medium,
                    color = if (isPlaying) primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f),
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(46.dp).clip(ArtworkShape)) {
                ArtworkImage(
                    name = track.name,
                    artist = track.artist,
                    embeddedUrl = track.artworkUrl,
                    fallbackIcon = Icons.Filled.MusicNote,
                    decodeSizePx = 160,
                    crossfade = false,
                    modifier = Modifier.fillMaxSize(),
                )
                if (isPlaying) {
                    com.neonsong.app.ui.player.PlayingWaveBars(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp).size(22.dp, 16.dp),
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            // Title & Artist
            Column(Modifier.weight(1f)) {
                Text(
                    text = track.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Medium,
                    color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Drag handle (only when reorder is enabled by the caller)
            dragHandle?.invoke()
            // Options menu button with stroke / outline container matching Discover and Statistics
            com.neonsong.app.ui.common.OverflowMenuButton(onClick = onMenu)
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 98.dp, end = 6.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
            )
        }
    }
}
