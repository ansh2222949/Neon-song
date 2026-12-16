package com.neonsong.app.ui.album

import com.neonsong.app.ui.common.MovingProfileTitle
import com.neonsong.app.ui.common.heroScroll
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.model.ArtistAlbumItem
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.common.ArtworkImage
import com.neonsong.app.ui.common.ExpressiveLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.TrackContextMenuSheet
import com.neonsong.app.ui.common.TrackMenuCapabilities
import com.neonsong.app.ui.common.TrackMenuTarget
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.rememberAdaptiveCardWidth
import com.neonsong.app.ui.common.rememberAdaptiveHeroSize
import com.neonsong.app.ui.common.safeDrawingBottomPadding
import com.neonsong.app.ui.common.safeHorizontalContentPadding
import com.neonsong.app.ui.player.LocalMiniPlayerScrollClearance
import com.neonsong.app.ui.player.LocalMusicPlayer
import com.neonsong.app.ui.player.PlayingWaveBars
import com.neonsong.app.ui.theme.GlassActionButton as Button
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.LiquidGlassButton
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.ui.theme.rememberLayerBackdrop
import com.neonsong.app.util.ArtistHelper
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import com.neonsong.app.ui.common.profileReveal
import com.neonsong.app.ui.common.profileArtworkScale
import com.neonsong.app.ui.common.profileHeaderProgress
import com.neonsong.app.ui.common.profileRowStart
import com.neonsong.app.ui.common.rememberProfileEntrance
import com.neonsong.app.ui.common.revealOnFirstVisible
import com.neonsong.app.ui.common.liquidHeaderEntrance

private val AlbumHeroShape = SquircleShape(26.dp)
private val AlbumActionShape = SquircleShape(16.dp)
private val AlbumRowShape = SquircleShape(16.dp)
private val AlbumDescShape = SquircleShape(22.dp)
private val AlbumCardShape = SquircleShape(22.dp)
private val AlbumCardThumbShape = SquircleShape(14.dp)
private val AlbumHeaderButtonSize = 48.dp
private val AlbumHeaderInset = 10.dp
private val AlbumHeaderVerticalPadding = 6.dp
private val AlbumHeaderCoverSize = 36.dp
private val AlbumTitleInset = 20.dp
private val AlbumTitleGap = 20.dp
private val AlbumHeroPadding = 6.dp
private val AlbumHeaderShape = SquircleShape(
    topStart = CornerSize(0.dp),
    topEnd = CornerSize(0.dp),
    bottomEnd = CornerSize(24.dp),
    bottomStart = CornerSize(24.dp),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AlbumDetailScreen(
    albumTitle: String,
    artistName: String = "",
    browseId: String? = null,
    onBack: () -> Unit,
    onOpenArtist: (name: String, browseId: String?) -> Unit = { _, _ -> },
    onOpenAlbum: (title: String, artist: String, browseId: String?) -> Unit = { _, _, _ -> },
    viewModel: AlbumViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val musicPlayer = LocalMusicPlayer.current
    val playbackState by musicPlayer.chromeState.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(albumTitle, artistName, browseId) {
        viewModel.loadAlbum(albumTitle, artistName, browseId)
    }

    var selectedTrackMenu by remember { mutableStateOf<PlayableTrack?>(null) }
    val listState = rememberLazyListState()

    val heroSize = rememberAdaptiveHeroSize(
        smallPhone = 206.dp, standardPhone = 248.dp, largePhone = 272.dp, tablet = 290.dp,
    )
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val listTop = statusTop + 56.dp
    val titleTop = listTop + AlbumHeroPadding + heroSize + AlbumTitleGap
    val headerCenter = statusTop + AlbumHeaderVerticalPadding + AlbumHeaderButtonSize / 2
    val travel = with(density) { (titleTop - headerCenter).toPx() }
    fun scrollPx() = listState.heroScroll(travel)
    fun headerFraction() = profileHeaderProgress(scrollPx(), travel)
    val showScrolledHeader by remember(listState, travel) { derivedStateOf { headerFraction() > 0f } }
    val albumBackdrop = rememberLayerBackdrop()
    val isGlass = com.neonsong.app.ui.theme.LocalLiquidGlass.current && isLiquidGlassBackdropSupported()
    val loadedAlbum = (uiState as? AlbumUiState.Success)?.data
    val titleStyle = (if ((loadedAlbum?.title ?: albumTitle).length > 23) MaterialTheme.typography.headlineMedium
        else MaterialTheme.typography.displaySmall).copy(
        fontWeight = FontWeight.Black,
        letterSpacing = (-1.0).sp,
        textAlign = TextAlign.Center,
    )
    var titleHeight by remember(loadedAlbum?.title, density) {
        mutableIntStateOf(with(density) { titleStyle.lineHeight.roundToPx() })
    }
    val entrance = rememberProfileEntrance(albumTitle, artistName, browseId, ready = loadedAlbum != null)
    val isAlbumPlaying = loadedAlbum != null && playbackState.isPlaying &&
        (playbackState.sourceLabel.contains(loadedAlbum.title, ignoreCase = true) ||
            playbackState.current?.album.equals(loadedAlbum.title, ignoreCase = true))
    val primary = MaterialTheme.colorScheme.primary
    val fallbackAlbumTrack = remember(loadedAlbum?.artworkUrl, loadedAlbum?.title) {
        loadedAlbum?.artworkUrl?.takeIf { it.isNotBlank() }?.let { art ->
            PlayableTrack(title = loadedAlbum.title, artist = loadedAlbum.artist, artworkUrl = art)
        }
    }

    com.neonsong.app.ui.common.NeonLivingCanvas(
        currentTrack = playbackState.current,
        fallbackTrack = fallbackAlbumTrack,
        isPlaying = playbackState.isPlaying || playbackState.current == null,
        isScrolling = false,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .liquidGlassSource(if (isGlass) albumBackdrop else null),
        ) {
            when (val state = uiState) {
                is AlbumUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ExpressiveLoadingIndicator(message = "Loading $albumTitle...")
                    }
                }
                is AlbumUiState.Error -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = { viewModel.loadAlbum(albumTitle, artistName, browseId) }) {
                                Text("Retry")
                            }
                        }
                    }
                }
                is AlbumUiState.Success -> {
                    val data = state.data
                    val saveState by viewModel.saveUiState.collectAsStateWithLifecycle()
                    LazyColumn(
                        state = listState,
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = listTop,
                        bottom = 32.dp + LocalMiniPlayerScrollClearance.current + safeDrawingBottomPadding(),
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .adaptiveContentWidth(maxWidth = 860.dp)
                        .align(Alignment.TopCenter)
                        .safeHorizontalContentPadding(),
                ) {
                    // 1. Album Hero Header
                    item(key = "album_hero") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = AlbumTitleInset - 16.dp, vertical = AlbumHeroPadding),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(heroSize)
                                    .graphicsLayer {
                                        val p = scrollPx() / travel
                                        scaleX = profileArtworkScale(entrance.value) - 0.18f * p
                                        scaleY = scaleX
                                        translationY = 12.dp.toPx() * p
                                        alpha = entrance.value * (1f - p * p)
                                    }
                                    .drawWithCache {
                                        val halo = Brush.radialGradient(
                                            listOf(primary.copy(alpha = 0.28f), Color.Transparent),
                                            radius = size.minDimension * 0.84f,
                                        )
                                        onDrawBehind { drawCircle(halo, radius = size.minDimension * 0.84f) }
                                    }
                                    .shadow(
                                        elevation = 14.dp,
                                        shape = AlbumHeroShape,
                                        ambientColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                        spotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.40f),
                                    ),
                            ) {
                                ArtworkImage(
                                    name = data.title,
                                    artist = data.artist,
                                    embeddedUrl = data.artworkUrl,
                                    fallbackIcon = Icons.Filled.Album,
                                    decodeSizePx = 512,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(AlbumHeroShape),
                                )
                            }

                            // Reserve the measured height of the single title drawn above the list and header.
                            Spacer(Modifier.height(AlbumTitleGap + with(density) { titleHeight.toDp() }))

                            Spacer(Modifier.height(8.dp))

                            // Clickable Artist Link(s)
                            val splitArtists = remember(data.artist) {
                                ArtistHelper.splitArtists(data.artist)
                            }
                            FlowRow(
                                modifier = Modifier.profileReveal(entrance, 0.12f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                splitArtists.forEach { artName ->
                                    Surface(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onOpenArtist(artName, if (splitArtists.size == 1) data.artistBrowseId else null)
                                        },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                                    ) {
                                        Text(
                                            text = artName,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }

                            val metaText = listOfNotNull(
                                data.releaseYear,
                                data.tracks.size.takeIf { it > 0 }?.let { if (it == 1) "1 song" else "$it songs" },
                                data.durationText,
                            ).joinToString(" \u2022 ")

                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = metaText,
                                modifier = Modifier.profileReveal(entrance, 0.18f),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            Spacer(Modifier.height(20.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth().profileReveal(entrance, 0.32f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (isAlbumPlaying) musicPlayer.togglePlayPause() else viewModel.playAll()
                                    },
                                    enabled = data.tracks.isNotEmpty(),
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f).height(52.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Icon(if (isAlbumPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        null, Modifier.size(22.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isAlbumPlaying) "Pause" else "Play",
                                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }

                                LiquidGlassButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewModel.playShuffle()
                                    },
                                    enabled = data.tracks.isNotEmpty(),
                                    shape = CircleShape,
                                    accentTint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Shuffle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Shuffle",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewModel.saveToLibrary()
                                    },
                                    enabled = !saveState.isSaving && !saveState.savedToLibrary && data.tracks.isNotEmpty(),
                                    modifier = Modifier.size(52.dp),
                                ) {
                                    Icon(
                                        if (saveState.savedToLibrary) Icons.Filled.Check else Icons.Filled.BookmarkAdd,
                                        contentDescription = if (saveState.savedToLibrary) "Saved to library" else "Save album to library",
                                        tint = if (saveState.savedToLibrary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                            }

                            saveState.saveError?.let { message ->
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            Spacer(Modifier.height(8.dp))
                        }
                    }

                    if (data.tracks.isNotEmpty()) {
                        item(key = "track_heading", contentType = "heading") {
                            Text("Tracks", style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.revealOnFirstVisible(0.38f).padding(6.dp))
                        }
                    }
                    if (data.tracks.isEmpty()) {
                        item(key = "tracklist_empty") {
                            Text(
                                text = "No tracks listed for this album right now — try again later.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.revealOnFirstVisible(0.38f).padding(vertical = 8.dp),
                            )
                        }
                    }

                    itemsIndexed(
                        data.tracks,
                        key = { index, track -> "${track.videoId ?: track.title}_$index" },
                        contentType = { _, _ -> "album_track" },
                    ) { index, track ->
                        val isPlayingThis = playbackState.isPlaying &&
                            playbackState.current?.title.equals(track.title, ignoreCase = true) &&
                            (playbackState.current?.artist.isNullOrBlank() || playbackState.current?.artist.equals(track.artist, ignoreCase = true))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .revealOnFirstVisible(profileRowStart(index))
                                .background(
                                    if (isPlayingThis) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.62f)
                                    else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.44f),
                                    AlbumRowShape,
                                )
                                .clip(AlbumRowShape)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    viewModel.playAll(startIndex = index)
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // Clean Track Number or Playing Wave Indicator
                                Box(
                                    modifier = Modifier.width(40.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isPlayingThis) {
                                        PlayingWaveBars(
                                            modifier = Modifier.size(18.dp, 14.dp),
                                            containerColor = Color.Transparent,
                                            waveColor = MaterialTheme.colorScheme.primary,
                                        )
                                    } else {
                                        Text(
                                            text = (index + 1).toString(),
                                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }

                                Spacer(Modifier.width(12.dp))

                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = track.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = if (isPlayingThis) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isPlayingThis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val showTrackArtist = track.artist.isNotBlank() &&
                                        !ArtistHelper.isPlayCountOrStat(track.artist) &&
                                        !track.artist.equals(data.artist, ignoreCase = true)
                                    if (showTrackArtist) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = track.artist,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        selectedTrackMenu = track
                                    },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.MoreVert,
                                        contentDescription = "Options",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }

                    // 3. Description / Wiki Card
                    if (!data.description.isNullOrBlank()) {
                        item(key = "album_description") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .revealOnFirstVisible()
                                    .padding(top = 10.dp)
                                    .liquidGlassSurface(
                                        shape = AlbumDescShape,
                                        borderWidth = 0.8.dp,
                                    )
                                    .padding(16.dp),
                            ) {
                                Column {
                                    Text(
                                        text = "About this Album",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = data.description,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        lineHeight = MaterialTheme.typography.bodyMedium.lineHeight,
                                    )
                                }
                            }
                        }
                    }

                    // 4. Other Albums by Artist
                    if (data.otherAlbums.isNotEmpty()) {
                        item(key = "other_albums_header") {
                            Text(
                                text = "More by ${data.artist}",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.revealOnFirstVisible().padding(top = 12.dp, bottom = 4.dp),
                            )
                        }

                        item(key = "other_albums_row") {
                            LazyRow(
                                modifier = Modifier.revealOnFirstVisible(0.18f),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                            ) {
                                items(data.otherAlbums, key = { it.browseId.ifBlank { it.title } }) { otherAlbum ->
                                    AlbumCard(
                                        item = otherAlbum,
                                        onClick = {
                                            onOpenAlbum(otherAlbum.title, data.artist, otherAlbum.browseId)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Pinned Top Navigation Bar (OUTSIDE liquidGlassSource so it live-refracts the album & tracks)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .zIndex(10f)
                .liquidHeaderEntrance()
                .align(Alignment.TopCenter),
        ) {
            if (showScrolledHeader) {
                Box(
                    Modifier.matchParentSize()
                        .graphicsLayer { alpha = headerFraction() }
                        .then(
                            if (isGlass) Modifier.liquidGlassChrome(
                                shape = AlbumHeaderShape,
                                preset = LiquidGlassPreset.Header,
                                backdrop = albumBackdrop,
                            ) else Modifier.background(MaterialTheme.colorScheme.surface, AlbumHeaderShape),
                        ),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveContentWidth(maxWidth = 860.dp)
                    .safeHorizontalContentPadding()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = AlbumHeaderInset, vertical = AlbumHeaderVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidGlassIconButton(
                    onClick = onBack,
                    modifier = Modifier.size(AlbumHeaderButtonSize),
                    contentDescription = "Back",
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }

                if (showScrolledHeader && loadedAlbum != null) {
                    Spacer(Modifier.width(AlbumHeaderInset))
                    ArtworkImage(
                        name = loadedAlbum.title, artist = loadedAlbum.artist,
                        embeddedUrl = loadedAlbum.artworkUrl, fallbackIcon = Icons.Filled.Album,
                        decodeSizePx = 128,
                        modifier = Modifier.size(AlbumHeaderCoverSize).graphicsLayer {
                            val p = headerFraction()
                            alpha = p
                            scaleX = 0.82f + 0.18f * p
                            scaleY = scaleX
                        }.clip(RoundedCornerShape(9.dp)),
                    )
                }
                Spacer(Modifier.weight(1f))

                AnimatedVisibility(
                    visible = showScrolledHeader && loadedAlbum?.tracks?.isNotEmpty() == true,
                    enter = fadeIn() + scaleIn(),
                    exit = fadeOut() + scaleOut(),
                ) {
                    LiquidGlassIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (isAlbumPlaying) musicPlayer.togglePlayPause() else viewModel.playAll()
                        },
                        modifier = Modifier.size(AlbumHeaderButtonSize),
                        accentTint = MaterialTheme.colorScheme.primary,
                        contentDescription = if (isAlbumPlaying) "Pause album" else "Play album",
                    ) {
                        Icon(
                            if (isAlbumPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }

        if (loadedAlbum != null) {
            MovingProfileTitle(
                title = loadedAlbum.title,
                style = titleStyle,
                list = listState,
                top = titleTop,
                travel = travel,
                inset = AlbumTitleInset,
                toolbarStart = AlbumHeaderButtonSize + AlbumHeaderCoverSize + AlbumHeaderInset * 3,
                toolbarEnd = AlbumHeaderButtonSize + AlbumHeaderInset * 2,
                entrance = { entrance.value },
                onHeight = { titleHeight = it },
            )
        }
    }

    com.neonsong.app.ui.common.SmoothNullableOverlay(value = selectedTrackMenu, exitDurationMs = 240L) { track ->
        val safeArtist = track.artist.takeIf { !ArtistHelper.isPlayCountOrStat(it) && it.isNotBlank() }
            ?: (uiState as? AlbumUiState.Success)?.data?.artist ?: ""
        val safeTrack = if (track.artist != safeArtist && safeArtist.isNotBlank()) track.copy(artist = safeArtist) else track
        TrackContextMenuSheet(
            target = TrackMenuTarget.Track(safeTrack.title, safeTrack.artist, ""),
            capabilities = TrackMenuCapabilities(showCopyActions = true, showDeleteScrobble = false),
            playableTrack = safeTrack,
            playbackSourceLabel = albumTitle,
            onDismiss = { selectedTrackMenu = null },
        )
    }
}

@Composable
private fun AlbumCard(
    item: ArtistAlbumItem,
    onClick: () -> Unit,
) {
    val cardWidth = rememberAdaptiveCardWidth()
    Box(
        modifier = Modifier
            .width(cardWidth)
            .liquidGlassSurface(
                shape = AlbumCardShape,
                borderWidth = 0.dp,
            )
            .clip(AlbumCardShape)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(AlbumCardThumbShape),
            ) {
                ArtworkImage(
                    name = item.title,
                    artist = "",
                    embeddedUrl = item.artworkUrl,
                    fallbackIcon = Icons.Filled.Album,
                    decodeSizePx = 280,
                    crossfade = false,
                    modifier = Modifier.fillMaxSize(),
                )
                if (!item.year.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.65f),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp),
                    ) {
                        Text(
                            text = item.year,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.type ?: "Album",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
