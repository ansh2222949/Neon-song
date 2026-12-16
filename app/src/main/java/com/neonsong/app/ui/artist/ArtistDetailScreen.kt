package com.neonsong.app.ui.artist

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.drawBehind
import com.neonsong.app.ui.common.profileReveal
import com.neonsong.app.ui.common.profileArtworkScale
import com.neonsong.app.ui.common.profileHeaderProgress
import com.neonsong.app.ui.common.profileRowStart
import com.neonsong.app.ui.common.rememberProfileEntrance
import com.neonsong.app.ui.common.revealOnFirstVisible
import com.neonsong.app.ui.common.profilePhotoFade
import com.neonsong.app.ui.common.profileTitleProgress
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.neonsong.app.data.artwork.ArtworkNormalizer
import com.neonsong.app.data.model.ArtistAlbumItem
import com.neonsong.app.data.model.ArtistSummaryItem
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.common.ArtworkImage
import com.neonsong.app.ui.common.ExpressiveLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.TrackContextMenuSheet
import com.neonsong.app.ui.common.TrackMenuCapabilities
import com.neonsong.app.ui.common.TrackMenuTarget
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.expressivePressScale
import com.neonsong.app.ui.common.safeDrawingBottomPadding
import com.neonsong.app.ui.genres.GenreExplorer
import com.neonsong.app.ui.player.LocalMiniPlayerScrollClearance
import com.neonsong.app.ui.player.LocalMusicPlayer
import com.neonsong.app.ui.player.PlayingWaveBars
import com.neonsong.app.ui.theme.ExpressivePillShape
import com.neonsong.app.ui.theme.GlassIconActionButton
import com.neonsong.app.ui.theme.LiquidGlassButton
import com.neonsong.app.ui.theme.LiquidGlassChip
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.ui.theme.rememberLayerBackdrop
import com.neonsong.app.util.ArtistHelper

private val ArtistLatestCardShape = SquircleShape(22.dp)
private val ArtistTrackRowShape = SquircleShape(18.dp)
private val ArtistBioCardShape = SquircleShape(22.dp)
private val ArtistCarouselCardShape = SquircleShape(22.dp)
private val ArtistCarouselThumbShape = SquircleShape(15.dp)
private val ArtistHeaderShape = SquircleShape(
    topStart = CornerSize(0.dp),
    topEnd = CornerSize(0.dp),
    bottomEnd = CornerSize(24.dp),
    bottomStart = CornerSize(24.dp),
)
private val ArtistPortraitHeight = 210.dp

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ArtistDetailScreen(
    artistName: String,
    browseId: String? = null,
    onBack: () -> Unit,
    onOpenAlbum: (title: String, artist: String, browseId: String?) -> Unit = { _, _, _ -> },
    onOpenArtist: (name: String, browseId: String?) -> Unit = { _, _ -> },
    viewModel: ArtistViewModel = hiltViewModel(),
    genreBridge: ArtistDetailGenreBridge = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val musicPlayer = LocalMusicPlayer.current
    val playbackState by musicPlayer.chromeState.collectAsStateWithLifecycle()
    val backgroundBeat = com.neonsong.app.ui.common.rememberMusicBeatState(musicPlayer, playbackState.isPlaying)
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(artistName, browseId) {
        viewModel.loadArtist(artistName, browseId)
    }

    var selectedTrackMenu by remember { mutableStateOf<PlayableTrack?>(null) }
    var showAboutSheet by rememberSaveable { mutableStateOf(false) }
    var showAllSongs by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val density = LocalDensity.current
    val titleTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + ArtistPortraitHeight
    val travel = with(density) { (ArtistPortraitHeight - 20.dp).toPx() }
    fun scrollPx() = if (listState.firstVisibleItemIndex == 0) {
        listState.firstVisibleItemScrollOffset.toFloat().coerceAtMost(travel)
    } else travel
    fun headerFraction() = profileHeaderProgress(scrollPx(), travel)
    val showScrolledHeader by remember(listState, travel) { derivedStateOf { headerFraction() > 0f } }
    val nameStyle = MaterialTheme.typography.displayMedium.copy(
        fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp,
    )
    var nameHeight by remember(artistName, browseId, density) {
        mutableIntStateOf(with(density) { nameStyle.lineHeight.roundToPx() })
    }
    val entrance = rememberProfileEntrance(artistName, browseId, ready = uiState is ArtistUiState.Success)
    val isHeroVisible by remember {
        derivedStateOf { listState.firstVisibleItemIndex == 0 }
    }
    var headerHeight by remember { mutableIntStateOf(0) }
    val showPinnedPlayback by remember(listState) {
        derivedStateOf {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            first != null && (first.index > 0 || first.offset + first.size <= headerHeight)
        }
    }

    val artistBackdrop = rememberLayerBackdrop()
    val isGlass = isLiquidGlassBackdropSupported()
    val loadedArtist = (uiState as? ArtistUiState.Success)?.data
    val isArtistPlaying = loadedArtist != null && playbackState.isPlaying &&
        (playbackState.sourceLabel == loadedArtist.name ||
            playbackState.current?.artist.equals(loadedArtist.name, ignoreCase = true))
    val onArtistPlayback: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (isArtistPlaying) musicPlayer.togglePlayPause() else viewModel.playAll()
    }
    val fallbackArtistUrl = remember(loadedArtist?.artworkUrl, loadedArtist?.bannerUrl, loadedArtist?.fallbackArtworkUrl) {
        listOfNotNull(loadedArtist?.artworkUrl, loadedArtist?.bannerUrl, loadedArtist?.fallbackArtworkUrl)
            .firstOrNull(ArtworkNormalizer::isRealImage)
    }
    val fallbackArtistTrack = remember(fallbackArtistUrl, loadedArtist?.name) {
        fallbackArtistUrl?.let { PlayableTrack(title = loadedArtist?.name.orEmpty(), artist = loadedArtist?.name.orEmpty(), artworkUrl = it) }
    }

    // Synchronous Frame-0 palette peek + smooth draw-phase transition inside NeonLivingCanvas (exact same picture colors, zero recomposition)
    val peekedDominantColor = remember(fallbackArtistUrl) {
        com.neonsong.app.ui.common.ArtworkPaletteCache.peek(fallbackArtistUrl)?.primary
    }
    var dominantColor by remember(artistName, browseId) { mutableStateOf(peekedDominantColor) }
    val ambientColor = dominantColor ?: peekedDominantColor ?: MaterialTheme.colorScheme.primary

    com.neonsong.app.ui.common.NeonLivingCanvas(
        currentTrack = playbackState.current,
        fallbackTrack = fallbackArtistTrack,
        beatLevel = backgroundBeat,
        isPlaying = playbackState.isPlaying || playbackState.current == null,
        accentOverride = ambientColor,
        isScrolling = false,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .liquidGlassSource(if (isGlass) artistBackdrop else null),
        ) {
            when (val state = uiState) {
                is ArtistUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ExpressiveLoadingIndicator(message = "Loading $artistName...")
                    }
                }
                is ArtistUiState.Error -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp),
                        ) {
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(16.dp))
                            LiquidGlassButton(
                                onClick = { viewModel.loadArtist(artistName, browseId) },
                                shape = ExpressivePillShape,
                            ) {
                                Text("Retry", color = Color.White)
                            }
                        }
                    }
                }
                is ArtistUiState.Success -> {
                    val data = state.data
                    var heroHeight by remember { mutableIntStateOf(0) }

                    val context = LocalContext.current
                    val artworkCandidates = remember(data) {
                        listOfNotNull(data.artworkUrl, data.bannerUrl, data.fallbackArtworkUrl)
                            .filter(ArtworkNormalizer::isRealImage)
                            .distinct()
                    }
                    var artworkIndex by remember(data) { mutableIntStateOf(0) }
                    val artistArtwork = artworkCandidates.getOrNull(artworkIndex)

                    LaunchedEffect(artistArtwork) {
                        val url = artistArtwork?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
                        com.neonsong.app.ui.common.ArtworkPaletteCache.getOrExtract(context, url)?.primary?.let {
                            dominantColor = it
                        }
                    }

                    // The scrim travels with the text. Only the portrait moves more slowly.
                    if (isHeroVisible) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .wrapContentHeight(align = Alignment.Top, unbounded = true)
                                .height(if (heroHeight > 0) with(density) { heroHeight.toDp() } else titleTop + 170.dp)
                                .graphicsLayer {
                                    translationY = -listState.firstVisibleItemScrollOffset.toFloat()
                                    clip = true
                                }
                                .profilePhotoFade(start = 0.71f),
                        ) {
                            if (artistArtwork != null) {
                                AsyncImage(
                                    model = artistArtwork,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    alignment = androidx.compose.ui.BiasAlignment(0f, -0.72f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(titleTop + 100.dp)
                                        .graphicsLayer {
                                            translationY = listState.firstVisibleItemScrollOffset * 0.36f
                                            scaleX = profileArtworkScale(entrance.value)
                                            scaleY = scaleX
                                        },
                                    onError = { artworkIndex++ },
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(titleTop),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Filled.Person,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.4f),
                                        modifier = Modifier.size(96.dp),
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .drawWithCache {
                                        val shade = Brush.verticalGradient(
                                            0f to Color.Black.copy(alpha = 0.38f),
                                            0.32f to Color.Transparent,
                                            0.76f to Color.Black.copy(alpha = 0.68f),
                                            1f to Color.Black,
                                            endY = (titleTop + 88.dp).toPx(),
                                        )
                                        onDrawBehind { drawRect(shade) }
                                    },
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp)
                                    .align(Alignment.BottomCenter)
                                    .graphicsLayer {
                                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                                        scaleY = 1f + backgroundBeat.value * 0.3f
                                    }
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.Transparent,
                                                ambientColor.copy(alpha = 0.16f),
                                                ambientColor.copy(alpha = 0.28f),
                                            ),
                                        ),
                                    ),
                            )
                        }
                    }

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 0.dp,
                        bottom = 28.dp + LocalMiniPlayerScrollClearance.current + safeDrawingBottomPadding(),
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .adaptiveContentWidth(maxWidth = 860.dp)
                        .align(Alignment.TopCenter),
                ) {
                    // 1. Artist Hero Section
                    item(key = "artist_hero") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { heroHeight = it.height }
                                .padding(bottom = 16.dp),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(titleTop),
                                contentAlignment = Alignment.BottomStart,
                            ) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = isArtistPlaying,
                                    enter = fadeIn() + slideInVertically { it / 3 },
                                    exit = fadeOut() + slideOutVertically { it / 3 },
                                ) {
                                    Surface(
                                        shape = ExpressivePillShape,
                                        color = Color.Black.copy(alpha = 0.55f),
                                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                                        modifier = Modifier.padding(bottom = 10.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            PlayingWaveBars(
                                                modifier = Modifier.size(18.dp, 14.dp),
                                                containerColor = Color.Transparent,
                                                waveColor = Color.White,
                                            )
                                            Text(
                                                text = "NOW PLAYING",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    letterSpacing = 0.9.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                ),
                                                color = Color.White,
                                            )
                                        }
                                    }
                                }
                            }

                            // Reserve the measured title space. One title above the list travels
                            // with this slot and stays pinned even when the item is recycled.
                            Spacer(Modifier.height(with(density) { nameHeight.toDp() }))

                            val metaParts = remember(data.subscribers, data.monthlyListeners, data.topSongs.size, data.albums.size) {
                                buildList {
                                    (data.subscribers ?: data.monthlyListeners)?.takeIf { it.isNotBlank() }?.let { add(it) }
                                    if (data.topSongs.isNotEmpty()) add("${data.topSongs.size} songs")
                                    if (data.albums.isNotEmpty()) add("${data.albums.size} albums")
                                }
                            }
                            if (metaParts.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = metaParts.joinToString(" • "),
                                    modifier = Modifier.profileReveal(entrance, 0.18f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.85f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Spacer(Modifier.height(22.dp))

                            val playInteraction = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier.fillMaxWidth().profileReveal(entrance, 0.32f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    onClick = onArtistPlayback,
                                    enabled = data.topSongs.isNotEmpty(),
                                    interactionSource = playInteraction,
                                    shape = ExpressivePillShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    shadowElevation = 2.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .expressivePressScale(playInteraction),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                                    ) {
                                        ArtistPlaybackIcon(isArtistPlaying)
                                        Text(
                                            text = if (isArtistPlaying) "Pause" else "Play",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }

                                LiquidGlassIconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewModel.playShuffle()
                                    },
                                    enabled = data.topSongs.isNotEmpty(),
                                    modifier = Modifier.size(48.dp),
                                    accentTint = ambientColor.copy(alpha = 0.10f),
                                    contentDescription = "Shuffle artist songs",
                                ) {
                                    Icon(
                                        Icons.Filled.Shuffle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }

                                LiquidGlassIconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewModel.startArtistMix()
                                    },
                                    modifier = Modifier.size(48.dp),
                                    accentTint = ambientColor.copy(alpha = 0.10f),
                                    contentDescription = "Start artist radio",
                                ) {
                                    Icon(
                                        Icons.Filled.Radio,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }

                                LiquidGlassIconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        showAboutSheet = true
                                    },
                                    modifier = Modifier.size(48.dp),
                                    accentTint = ambientColor.copy(alpha = 0.10f),
                                    contentDescription = "About ${data.name}",
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Info,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }

                    // 1b. Latest Release Section
                    val latestAlbum = data.albums.firstOrNull()
                    if (latestAlbum != null) {
                        item(key = "latest_release") {
                            val latestInteraction = remember { MutableInteractionSource() }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .revealOnFirstVisible(0.44f)
                                    .padding(vertical = 2.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .expressivePressScale(latestInteraction)
                                        .liquidGlassSurface(
                                            shape = ArtistLatestCardShape,
                                            borderWidth = 0.5.dp,
                                            accentTint = ambientColor.copy(alpha = 0.05f),
                                            alphaScale = 0.56f,
                                        )
                                        .clip(ArtistLatestCardShape)
                                        .clickable(
                                            interactionSource = latestInteraction,
                                            indication = ripple(),
                                        ) {
                                            onOpenAlbum(latestAlbum.title, data.name, latestAlbum.browseId)
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        ArtworkImage(
                                            name = latestAlbum.title,
                                            artist = data.name,
                                            embeddedUrl = latestAlbum.artworkUrl,
                                            fallbackIcon = Icons.Filled.Album,
                                            decodeSizePx = 220,
                                            modifier = Modifier
                                                .size(68.dp)
                                                .clip(RoundedCornerShape(12.dp)),
                                        )
                                        Spacer(Modifier.width(14.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = "LATEST RELEASE",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontSize = 10.sp,
                                                    letterSpacing = 0.9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                ),
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = latestAlbum.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = listOfNotNull(
                                                    latestAlbum.year,
                                                    latestAlbum.type ?: "Album",
                                                    ArtistHelper.primaryArtist(data.name),
                                                ).joinToString(" \u2022 "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color.White.copy(alpha = 0.72f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowForwardIos,
                                            contentDescription = "Open",
                                            tint = Color.White.copy(alpha = 0.65f),
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. Top Songs Section
                    if (data.topSongs.isNotEmpty()) {
                        val initialDisplayLimit = 5
                        val visibleSongs = if (showAllSongs || data.topSongs.size <= initialDisplayLimit) {
                            data.topSongs
                        } else {
                            data.topSongs.take(initialDisplayLimit)
                        }

                        item(key = "top_songs_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .revealOnFirstVisible(0.38f)
                                    .padding(top = 6.dp, bottom = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "Top Songs",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowForwardIos,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.6f),
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }

                        itemsIndexed(
                            visibleSongs,
                            key = { index, track -> "${track.videoId ?: track.title}_$index" },
                            contentType = { _, _ -> "artist_top_song" },
                        ) { index, track ->
                            val isPlayingThis = playbackState.isPlaying &&
                                playbackState.current?.title.equals(track.title, ignoreCase = true) &&
                                playbackState.current?.artist.equals(track.artist, ignoreCase = true)
                            val rowInteraction = remember { MutableInteractionSource() }
                            val selection = animateFloatAsState(
                                if (isPlayingThis) 1f else 0f,
                                tween(ExpressiveMotion.Quick),
                                label = "Artist song playing",
                            )
                            val selectionColor = MaterialTheme.colorScheme.primary

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem(fadeInSpec = null, fadeOutSpec = tween(130), placementSpec = null)
                                    .revealOnFirstVisible(profileRowStart(index))
                                    .expressivePressScale(rowInteraction)
                                    .clip(ArtistTrackRowShape)
                                    .drawBehind {
                                        if (selection.value > 0f) drawRect(selectionColor, alpha = selection.value * 0.11f)
                                    }
                                    .clickable(
                                        interactionSource = rowInteraction,
                                        indication = ripple(),
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val fullIndex = data.topSongs.indexOf(track).takeIf { it >= 0 } ?: index
                                        viewModel.playAll(startIndex = fullIndex)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = (index + 1).toString(),
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        color = if (isPlayingThis) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.42f),
                                        modifier = Modifier.width(28.dp),
                                        textAlign = TextAlign.Center,
                                    )

                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .graphicsLayer {
                                                scaleX = 1f + selection.value * 0.04f
                                                scaleY = scaleX
                                            }
                                            .clip(RoundedCornerShape(10.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ArtworkImage(
                                            name = track.title,
                                            artist = ArtistHelper.primaryArtist(track.artist),
                                            embeddedUrl = track.artworkUrl,
                                            fallbackIcon = Icons.Filled.MusicNote,
                                            decodeSizePx = 160,
                                            crossfade = false,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                        if (isPlayingThis) {
                                            PlayingWaveBars(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(2.dp)
                                                    .size(22.dp, 16.dp),
                                            )
                                        }
                                    }

                                    Spacer(Modifier.width(16.dp))

                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = track.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = if (isPlayingThis) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isPlayingThis) MaterialTheme.colorScheme.primary else Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = track.album ?: ArtistHelper.primaryArtist(track.artist),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = Color.White.copy(alpha = 0.6f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }

                                    GlassIconActionButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            selectedTrackMenu = track
                                        },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.MoreVert,
                                            contentDescription = "Track options",
                                            tint = Color.White.copy(alpha = 0.72f),
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                if (index < visibleSongs.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 84.dp, end = 4.dp),
                                        thickness = 0.5.dp,
                                        color = Color.White.copy(alpha = 0.06f),
                                    )
                                }
                            }
                        }

                        if (data.topSongs.size > initialDisplayLimit) {
                            item(key = "top_songs_toggle_button") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .revealOnFirstVisible(0.24f)
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    LiquidGlassChip(
                                        selected = false,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            showAllSongs = !showAllSongs
                                        },
                                        shape = CircleShape,
                                        label = {
                                            AnimatedContent(
                                                targetState = showAllSongs,
                                                transitionSpec = {
                                                    (fadeIn(tween(180)) + scaleIn(
                                                        initialScale = 0.94f,
                                                        animationSpec = ExpressiveMotion.appleTactileSpring(),
                                                    )) togetherWith (fadeOut(tween(120)) + scaleOut(targetScale = 0.94f))
                                                },
                                                label = "artistTopSongsToggle",
                                            ) { expanded ->
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Text(
                                                        text = if (expanded) "Show Less" else "See All ${data.topSongs.size} Songs",
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = Color.White,
                                                    )
                                                    Icon(
                                                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 3. Albums Carousel
                    if (data.albums.isNotEmpty()) {
                        item(key = "albums_header") {
                            Text(
                                text = "Albums",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.revealOnFirstVisible().padding(top = 8.dp),
                            )
                        }

                        item(key = "albums_row") {
                            LazyRow(
                                modifier = Modifier.revealOnFirstVisible(0.18f),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                            ) {
                                items(data.albums, key = { it.browseId.ifBlank { it.title } }) { album ->
                                    ArtistAlbumCard(
                                        item = album,
                                        onClick = {
                                            onOpenAlbum(album.title, ArtistHelper.primaryArtist(data.name), album.browseId)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 4. Singles & EPs Carousel
                    if (data.singles.isNotEmpty()) {
                        item(key = "singles_header") {
                            Text(
                                text = "Singles & EPs",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.revealOnFirstVisible().padding(top = 8.dp),
                            )
                        }

                        item(key = "singles_row") {
                            LazyRow(
                                modifier = Modifier.revealOnFirstVisible(0.18f),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                            ) {
                                items(data.singles, key = { it.browseId.ifBlank { it.title } }) { single ->
                                    ArtistAlbumCard(
                                        item = single,
                                        onClick = {
                                            onOpenAlbum(single.title, ArtistHelper.primaryArtist(data.name), single.browseId)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 5. Similar Artists Carousel
                    if (data.similarArtists.isNotEmpty()) {
                        item(key = "similar_artists_header") {
                            Text(
                                text = "Fans Also Like",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.revealOnFirstVisible().padding(top = 8.dp),
                            )
                        }

                        item(key = "similar_artists_row") {
                            val individualArtists = remember(data.similarArtists) {
                                data.similarArtists.flatMap { item ->
                                    val split = ArtistHelper.splitArtists(item.name)
                                    if (split.size <= 1) listOf(item)
                                    else split.map { singleName ->
                                        item.copy(name = singleName, browseId = "")
                                    }
                                }.distinctBy { it.name.lowercase().trim() }
                            }
                            LazyRow(
                                modifier = Modifier.revealOnFirstVisible(0.18f),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                            ) {
                                items(individualArtists, key = { it.browseId.ifBlank { it.name } }) { artist ->
                                    SimilarArtistCard(
                                        artist = artist,
                                        onClick = {
                                            onOpenArtist(ArtistHelper.primaryArtist(artist.name), artist.browseId)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 6. Genre Tags & Bio at Bottom (Apple Music layout)
                    if (data.tags.isNotEmpty() || !data.bio.isNullOrBlank()) {
                        item(key = "artist_tags_bio") {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(top = 8.dp),
                            ) {
                                if (data.tags.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth().revealOnFirstVisible(),
                                    ) {
                                        data.tags.take(6).forEach { tag ->
                                            LiquidGlassChip(
                                                selected = false,
                                                onClick = { genreBridge.genreExplorer.explore(tag) },
                                                shape = RoundedCornerShape(12.dp),
                                                label = { Text(tag, color = Color.White) },
                                            )
                                        }
                                    }
                                }

                                if (!data.bio.isNullOrBlank() || data.externalLinks.isNotEmpty()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .revealOnFirstVisible(0.18f)
                                            .liquidGlassSurface(
                                                shape = ArtistBioCardShape,
                                                borderWidth = 0.7.dp,
                                                accentTint = ambientColor,
                                                interactive = true,
                                                onClick = { showAboutSheet = true },
                                            )
                                            .padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = "About ${ArtistHelper.primaryArtist(data.name)}",
                                                style = MaterialTheme.typography.titleLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Icon(
                                                Icons.AutoMirrored.Filled.ArrowForwardIos, null,
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        if (!data.bio.isNullOrBlank()) {
                                            Text(
                                                text = data.bio,
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 4,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = if (data.externalLinks.isEmpty()) "Full profile" else "Full profile and links",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .onSizeChanged { headerHeight = it.height },
        ) {
            if (showScrolledHeader) {
                Box(
                    Modifier.matchParentSize()
                        .graphicsLayer { alpha = headerFraction() }
                        .liquidGlassChrome(
                            shape = ArtistHeaderShape,
                            preset = LiquidGlassPreset.Header,
                            backdrop = artistBackdrop,
                            accentTint = ambientColor.copy(alpha = 0.25f),
                        ),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveContentWidth(maxWidth = 860.dp)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidGlassIconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp),
                    contentDescription = "Back",
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }

                if (fallbackArtistUrl != null && showScrolledHeader) {
                    Spacer(Modifier.width(10.dp))
                    AsyncImage(
                        model = fallbackArtistUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(34.dp).graphicsLayer {
                            val p = headerFraction()
                            alpha = p
                            scaleX = 0.82f + 0.18f * p
                            scaleY = scaleX
                        }.clip(CircleShape),
                    )
                }
                Spacer(Modifier.weight(1f))

                AnimatedVisibility(
                    visible = showPinnedPlayback && loadedArtist?.topSongs?.isNotEmpty() == true,
                    enter = fadeIn() + scaleIn(initialScale = 0.84f),
                    exit = fadeOut() + scaleOut(targetScale = 0.84f),
                ) {
                    Surface(
                        onClick = onArtistPlayback,
                        modifier = Modifier.size(48.dp).semantics {
                            contentDescription = if (isArtistPlaying) "Pause artist" else "Play artist"
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Box(contentAlignment = Alignment.Center) { ArtistPlaybackIcon(isArtistPlaying) }
                    }
                }
            }
        }
        if (loadedArtist != null) {
            val ink = MaterialTheme.colorScheme.onSurface
            val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
            val targetStart = if (fallbackArtistUrl == null) 68.dp else 112.dp
            val textScale = MaterialTheme.typography.titleMedium.fontSize.value / nameStyle.fontSize.value
            Box(
                Modifier.fillMaxWidth().align(Alignment.TopCenter)
                    .adaptiveContentWidth(maxWidth = 860.dp).padding(horizontal = 16.dp),
            ) {
                androidx.compose.foundation.text.BasicText(
                    text = ArtistHelper.primaryArtist(loadedArtist.name),
                    style = nameStyle,
                    color = { androidx.compose.ui.graphics.lerp(Color.White, ink, headerFraction()) },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                        .semantics { heading() }
                        .onSizeChanged { nameHeight = it.height }
                        .graphicsLayer {
                            val scroll = scrollPx()
                            val p = profileTitleProgress(scroll, travel)
                            val available = (size.width - (targetStart + 36.dp).toPx()).coerceAtLeast(1f)
                            val compact = minOf(textScale, available / size.width, 46.dp.toPx() / size.height)
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (rtl) 1f else 0f, 0f)
                            scaleX = 1f + (compact - 1f) * p
                            scaleY = scaleX
                            translationX = (targetStart - 16.dp).toPx() * p * (if (rtl) -1f else 1f)
                            translationY = titleTop.toPx() - scroll + (10.dp.toPx() - size.height * compact / 2f) * p +
                                ExpressiveMotion.ProfileTravel.toPx() * (1f - entrance.value)
                            alpha = entrance.value
                        },
                )
            }
        }
    }

    com.neonsong.app.ui.common.SmoothNullableOverlay(value = selectedTrackMenu, exitDurationMs = 240L) { track ->
        TrackContextMenuSheet(
            target = TrackMenuTarget.Track(track.title, track.artist, ""),
            capabilities = TrackMenuCapabilities(showCopyActions = true, showDeleteScrobble = false),
            playableTrack = track,
            playbackSourceLabel = artistName,
            onDismiss = { selectedTrackMenu = null },
        )
    }

    val loadedAboutArtist = (uiState as? ArtistUiState.Success)?.data
    com.neonsong.app.ui.common.SmoothNullableOverlay(
        value = if (showAboutSheet) loadedAboutArtist else null,
        exitDurationMs = 240L,
    ) { aboutData ->
        ArtistAboutSheet(
            data = aboutData,
            accentColor = ambientColor,
            onDismiss = { showAboutSheet = false },
            onExploreTag = { tag ->
                showAboutSheet = false
                genreBridge.genreExplorer.explore(tag)
            },
        )
    }
}

@Composable
private fun ArtistPlaybackIcon(playing: Boolean) {
    AnimatedContent(
        targetState = playing,
        transitionSpec = {
            (fadeIn(tween(150)) + scaleIn(initialScale = 0.75f)) togetherWith
                (fadeOut(tween(100)) + scaleOut(targetScale = 0.75f))
        },
        label = "Artist playback",
    ) { active ->
        Icon(
            imageVector = if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun ArtistAlbumCard(
    item: ArtistAlbumItem,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .width(164.dp)
            .expressivePressScale(interactionSource)
            .liquidGlassSurface(
                shape = ArtistCarouselCardShape,
                borderWidth = 0.5.dp,
                alphaScale = 0.44f,
            )
            .clip(ArtistCarouselCardShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick,
            )
            .padding(10.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(ArtistCarouselThumbShape)
                    .border(0.5.dp, Color.White.copy(alpha = 0.10f), ArtistCarouselThumbShape),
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
                        shape = RoundedCornerShape(7.dp),
                        color = Color.Black.copy(alpha = 0.68f),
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

            Spacer(Modifier.height(10.dp))

            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.type ?: "Album",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.65f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SimilarArtistCard(
    artist: ArtistSummaryItem,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .width(142.dp)
            .expressivePressScale(interactionSource)
            .liquidGlassSurface(
                shape = ArtistCarouselCardShape,
                borderWidth = 0.5.dp,
                alphaScale = 0.44f,
            )
            .clip(ArtistCarouselCardShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick,
            )
            .padding(10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(100.dp)
                    .clip(CircleShape)
                    .border(0.75.dp, Color.White.copy(alpha = 0.14f), CircleShape),
            ) {
                if (!artist.artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artist.artworkUrl,
                        contentDescription = ArtistHelper.primaryArtist(artist.name),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Person, contentDescription = null, tint = Color.White)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Text(
                text = ArtistHelper.primaryArtist(artist.name),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@dagger.hilt.android.lifecycle.HiltViewModel
class ArtistDetailGenreBridge @javax.inject.Inject constructor(
    val genreExplorer: GenreExplorer,
) : androidx.lifecycle.ViewModel()
