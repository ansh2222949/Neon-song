package com.neonsong.app.ui.feed

import com.neonsong.app.ui.common.rememberOverlayHeader
import com.neonsong.app.ui.common.scrollHeaderBody
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import com.neonsong.app.ui.theme.LocalBottomChromePadding
import com.neonsong.app.ui.theme.NeonSpacing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.neonsong.app.R
import com.neonsong.app.data.feed.FeedArtist
import com.neonsong.app.data.local.HomeSection
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.playback.toPlayableTrack
import com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator
import com.neonsong.app.ui.common.TrackContextMenuSheet
import com.neonsong.app.ui.common.TrackMenuCapabilities
import com.neonsong.app.ui.common.TrackMenuTarget
import com.neonsong.app.ui.common.TrackMiniTrayData
import com.neonsong.app.ui.common.TrackMiniTraySheet
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.safeHorizontalContentPadding
import com.neonsong.app.ui.feed.cards.CardTokens
import com.neonsong.app.ui.feed.cards.ShelfSquareSkeletonRow
import com.neonsong.app.ui.feed.cards.ShelfWideSkeletonRow
import com.neonsong.app.ui.feed.cards.rememberSquareCardWidth
import com.neonsong.app.ui.feed.cards.rememberWideCardWidth
import com.neonsong.app.ui.navigation.ArtistAlbumNavigator
import com.neonsong.app.ui.player.LocalMusicPlayer
import com.neonsong.app.ui.common.NeonGlassSection
import com.neonsong.app.ui.common.revealingItem
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.rememberLayerBackdrop
import com.neonsong.app.util.ArtistHelper
import kotlin.math.abs

internal val FeedCardShape = SquircleShape(18.dp)
internal val FeedThumbShape = SquircleShape(12.dp)
internal val FeedTileShape = SquircleShape(22.dp)
internal val FeedTileIconShape = SquircleShape(16.dp)
internal val FeedHeaderShape = SquircleShape(0.dp, 0.dp, 26.dp, 26.dp)
internal val FeedCardBorder = BorderStroke(
    0.85.dp,
    Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.05f)),
    ),
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FeedScreen(
    onOpenSettings: () -> Unit,
    onOpenSettingsSection: (String) -> Unit = { onOpenSettings() },
    onOpenSearch: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenFeedPlaylist: (playlistId: String, title: String) -> Unit,
    onOpenPlaylist: (Long) -> Unit = {},
    onOpenGenerator: () -> Unit = {},
    onOpenFriends: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenFriendProfile: (username: String, displayName: String?, avatarUrl: String?) -> Unit = { _, _, _ -> },
    onOpenNewReleases: () -> Unit = {},
    viewModel: FeedViewModel = hiltViewModel(),
    artistAlbumNavigator: ArtistAlbumNavigator = hiltViewModel<ArtistAlbumNavBridgeFeed>().navigator,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val hiddenSections by viewModel.hiddenHomeSections.collectAsStateWithLifecycle()
    fun isSectionVisible(section: HomeSection) = section.id !in hiddenSections
    val ytHidden by viewModel.ytMusicHiddenSections.collectAsStateWithLifecycle()
    val ytOrder by viewModel.ytMusicSectionsOrder.collectAsStateWithLifecycle()
    val rotatingBackgroundEnabled by viewModel.rotatingBackgroundEnabled.collectAsStateWithLifecycle()
    val spotifyImports by viewModel.spotifyImports.collectAsStateWithLifecycle()
    val discoveryTracks by viewModel.discoveryTracks.collectAsStateWithLifecycle()

    BackHandler(enabled = state.isChipActive) {
        viewModel.selectChip(null)
    }

    val showSynthetic = !state.isChipActive
    val listState = rememberLazyListState()

    var previousChip by remember { mutableStateOf(state.selectedChip) }
    LaunchedEffect(state.selectedChip) {
        if (previousChip != state.selectedChip) {
            previousChip = state.selectedChip
            listState.scrollToItem(0)
        }
    }

    val shouldLoadMore by remember(listState) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val total = layout.totalItemsCount
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 3
        }
    }
    LaunchedEffect(
        shouldLoadMore,
        state.pagedShelves.size,
        state.chipShelves.size,
        state.defaultContinuationToken,
        state.chipContinuationToken,
    ) {
        if (shouldLoadMore && !state.isLoading && !state.isLoadingMore && !state.isRefreshing && !state.isChipLoading) {
            viewModel.loadMoreHomeShelves()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) viewModel.onVisible()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val musicPlayer = LocalMusicPlayer.current
    val activeQuickPickPlayback by remember(musicPlayer) {
        musicPlayer.chromeState
            .map { it.current?.videoId to it.isPlaying }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = musicPlayer.chromeState.value.current?.videoId to musicPlayer.chromeState.value.isPlaying)
    var menuTrack by remember { mutableStateOf<YouTubeMusicTrack?>(null) }
    var miniTrayTrack by remember { mutableStateOf<TrackMiniTrayData?>(null) }
    var showAccountSheet by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val hasFeedContent = remember(state.feedData, discoveryTracks, spotifyImports, state.isChipActive) {
        state.isChipActive || spotifyImports.isNotEmpty() || discoveryTracks.isNotEmpty() || with(state.feedData) {
            quickTiles.isNotEmpty() || mixes.isNotEmpty() || topArtists.isNotEmpty() ||
                quickPicks.isNotEmpty() || jumpBackIn.isNotEmpty() || recentAlbums.isNotEmpty() ||
                heavyRotation.isNotEmpty() || ytLikedSongs.isNotEmpty() || ytRecentSongs.isNotEmpty() ||
                (becauseYouListenTo?.items?.isNotEmpty() == true) || freshFinds.isNotEmpty() ||
                spotlight != null || charts.isNotEmpty() || newReleases.isNotEmpty() || friends.isNotEmpty() ||
                nativeShelves.isNotEmpty()
        }
    }

    val radioPreview = remember(state.feedData) {
        state.feedData.radioSeeds().take(12).toList()
    }
    val now = java.time.LocalDateTime.now()
    val greeting = stringResource(
        when (now.hour) {
            in 5..11 -> R.string.feed_greeting_morning
            in 12..16 -> R.string.feed_greeting_afternoon
            in 17..21 -> R.string.feed_greeting_evening
            else -> R.string.feed_greeting_night
        },
    )
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val formattedDate = remember(now.toLocalDate(), locale) {
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEMMMd")
        now.format(java.time.format.DateTimeFormatter.ofPattern(pattern, locale))
    }

    LaunchedEffect(state.error, hasFeedContent) {
        val error = state.error ?: return@LaunchedEffect
        if (hasFeedContent) {
            val result = snackbarHostState.showSnackbar(error, actionLabel = "Retry", withDismissAction = true)
            viewModel.dismissError()
            if (result == SnackbarResult.ActionPerformed) viewModel.refresh()
        }
    }

    val isDark = LocalIsDarkTheme.current

    val feedBackdrop = rememberLayerBackdrop {
        drawContent()
    }
    // Keep glass source stable so starting/stopping scroll never tears down the modifier chain or flickers the header
    val isGlassSupported = isLiquidGlassBackdropSupported()

    val headerMotion = rememberOverlayHeader(listState)
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val headerTopPadding = remember(headerHeightPx, density) {
        if (headerHeightPx > 0f) with(density) { headerHeightPx.toDp() } else 145.dp
    }

    Box(Modifier.fillMaxSize()) {

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier
                .fillMaxSize()
                .liquidGlassSource(if (isGlassSupported) feedBackdrop else null),
        ) {
            if (state.isLoading && spotifyImports.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = headerTopPadding),
                ) {
                    FeedLoadingSkeleton()
                }
            } else if (!hasFeedContent) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = headerTopPadding),
                ) {
                    FeedEmptyState(
                        message = if (state.error != null) {
                            "We couldn't load your recommendations. Try again, or find something in search."
                        } else {
                            "Search for a favorite or explore something new. Your music starts here."
                        },
                        onRetry = viewModel::loadFeed,
                        onOpenSearch = onOpenSearch,
                    )
                }
            } else {
                val individualTopArtists = remember(state.feedData.topArtists) {
                    state.feedData.topArtists.flatMap { artist ->
                        val split = ArtistHelper.splitArtists(artist.name)
                        if (split.size <= 1) {
                            listOf(artist.copy(name = ArtistHelper.primaryArtist(artist.name)))
                        } else {
                            split.map { singleName ->
                                FeedArtist(
                                    name = singleName,
                                    browseId = if (singleName.equals(artist.name, ignoreCase = true)) artist.browseId else null,
                                    artworkUrl = artist.artworkUrl,
                                )
                            }
                        }
                    }.distinctBy { it.name.trim().lowercase() }
                }

                val visibleNativeShelves = remember(state.feedData.nativeShelves, ytHidden, ytOrder) {
                    state.feedData.nativeShelves
                        .filter { shelf -> shelf.title !in ytHidden && shelf.items.isNotEmpty() }
                        .let { list ->
                            if (ytOrder.isEmpty()) list
                            else {
                                list.sortedWith(compareBy { shelf ->
                                    val idx = ytOrder.indexOfFirst { it.equals(shelf.title, ignoreCase = true) }
                                    if (idx >= 0) idx else Int.MAX_VALUE
                                })
                            }
                        }
                }

                val quickTiles = remember(state.feedData.quickTiles, state.feedData.isYtConnected) {
                    if (state.feedData.isYtConnected) {
                        state.feedData.quickTiles
                    } else {
                        state.feedData.quickTiles.filter {
                            it.collection != "yt_liked" && it.collection != "yt_recent" &&
                                it.playlistId != "yt_liked" && it.playlistId != "yt_recent"
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val bottomPadding = LocalBottomChromePadding.current
                    val topPadding = headerTopPadding + 10.dp

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .scrollHeaderBody(headerMotion)
                            .fillMaxHeight()
                            .adaptiveContentWidth(maxWidth = 1000.dp)
                            .safeHorizontalContentPadding(),
                        contentPadding = PaddingValues(
                            top = topPadding,
                            bottom = bottomPadding,
                        ),
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        if (showSynthetic && isSectionVisible(HomeSection.HERO)) {
                            revealingItem(key = "hero", contentType = "hero") {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    FlowRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = NeonSpacing.ScreenHorizontal),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = greeting,
                                            modifier = Modifier.align(Alignment.CenterVertically).padding(end = 12.dp),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = formattedDate,
                                            modifier = Modifier.align(Alignment.CenterVertically),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    InfiniteRadioHero(
                                        preview = radioPreview,
                                        onPlay = viewModel::playInfiniteRadio,
                                        onShuffle = {
                                            if (state.feedData.quickPicks.isNotEmpty()) {
                                                viewModel.shuffleTracksQueue(state.feedData.quickPicks, "Neon Infinite Radio")
                                            } else {
                                                viewModel.playInfiniteRadio()
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && spotifyImports.isNotEmpty()) {
                            revealingItem(key = "spotify_imports", contentType = "media_row", start = 0.12f) {
                                Column {
                                    FeedSectionHeader(title = "Your Spotify playlists")
                                    FeedMediaRow {
                                        items(spotifyImports, key = { it.id }) { playlist ->
                                            FeedPlaylistCard(
                                                title = playlist.title,
                                                subtitle = "${playlist.tracks.size} tracks",
                                                artworkUrl = playlist.customCoverUri ?: playlist.tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
                                                onClick = { onOpenPlaylist(playlist.id) },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.QUICK_TILES) && quickTiles.isNotEmpty()) {
                            revealingItem(key = "quick_tiles", contentType = "quick_tiles", start = 0.18f) {
                                FeedGlassSection {
                                    FeedSectionHeader(
                                        title = "Quick access",
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    QuickTilesGrid(
                                        tiles = quickTiles,
                                        onTileClick = { tile ->
                                            when {
                                                tile.collection == "radio" -> onOpenDiscover()
                                                tile.collection == "discover_mix" -> viewModel.playDiscoverMix(tile)
                                                tile.collection == "mix" -> onOpenGenerator()
                                                tile.collection == "my_mix" -> viewModel.playMyMix(tile)
                                                tile.collection == "yt_liked" || tile.playlistId == "yt_liked" -> onOpenFeedPlaylist("yt_liked", tile.title)
                                                tile.collection == "yt_recent" || tile.playlistId == "yt_recent" -> onOpenFeedPlaylist("yt_recent", tile.title)
                                                tile.collection == "new_releases" -> onOpenNewReleases()
                                                tile.localPlaylistId != null -> onOpenPlaylist(tile.localPlaylistId)
                                                !tile.playlistId.isNullOrBlank() -> onOpenFeedPlaylist(tile.playlistId, tile.title)
                                                else -> viewModel.handleQuickTileClick(tile)
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.TASTE_STRIP)) {
                            val displayTags = state.feedData.tasteTags.ifEmpty {
                                listOf("Rock", "Indie", "Pop", "Electronic", "Hip-Hop", "R&B", "Synthwave", "Alternative")
                            }
                            revealingItem(key = "taste_strip", contentType = "taste_strip", start = 0.24f) {
                                TasteStrip(
                                    tags = displayTags,
                                    launching = state.launchingRadio,
                                    onTagClick = { tag -> viewModel.playDiscoveryQuery(tag.displayName(), tag) },
                                )
                            }
                        }

                        if (state.isChipActive) {
                            if (state.isChipLoading) {
                                item(key = "chip_loading_skeleton", contentType = "skeleton") {
                                    Column(verticalArrangement = Arrangement.spacedBy(CardTokens.sectionGap)) {
                                        ShelfSquareSkeletonRow(
                                            cardWidth = rememberSquareCardWidth(),
                                        )
                                        ShelfWideSkeletonRow(
                                            cardWidth = rememberWideCardWidth(),
                                        )
                                    }
                                }
                            } else {
                                for ((shelfIndex, shelf) in state.chipShelves.withIndex()) {
                                    if (shelf.items.isEmpty()) continue
                                    revealingItem(
                                        key = "chip_shelf_${shelfIndex}_${shelf.title}",
                                        start = 0.09f * shelfIndex.coerceAtMost(4),
                                        contentType = "home_shelf",
                                    ) {
                                        HomeShelfCard(
                                            shelf = shelf,
                                            onPlayTrack = { track, title -> viewModel.playTrack(track, title) },
                                            onPlayTracksQueue = { tracks, idx, title -> viewModel.playTracksQueue(tracks, idx, title) },
                                            onShuffleTracksQueue = { tracks, title -> viewModel.shuffleTracksQueue(tracks, title) },
                                            onOpenFeedPlaylist = onOpenFeedPlaylist,
                                            onOpenAlbum = { title, artist, id -> artistAlbumNavigator.openAlbum(title, artist, id) },
                                            onTrackLongClick = { tray -> miniTrayTrack = tray },
                                            onPlayPlaylist = viewModel::playPlaylistSummary,
                                            onTrackMenu = { menuTrack = it },
                                        )
                                    }
                                }
                            }
                        } else {
                            for ((shelfIndex, shelf) in visibleNativeShelves.withIndex()) {
                                revealingItem(
                                    key = "native_shelf_${shelfIndex}_${shelf.title}",
                                    start = 0.09f * shelfIndex.coerceAtMost(4),
                                    contentType = "home_shelf",
                                ) {
                                    HomeShelfCard(
                                        shelf = shelf,
                                        onPlayTrack = { track, title -> viewModel.playTrack(track, title) },
                                        onPlayTracksQueue = { tracks, idx, title -> viewModel.playTracksQueue(tracks, idx, title) },
                                        onShuffleTracksQueue = { tracks, title -> viewModel.shuffleTracksQueue(tracks, title) },
                                        onOpenFeedPlaylist = onOpenFeedPlaylist,
                                        onOpenAlbum = { title, artist, id -> artistAlbumNavigator.openAlbum(title, artist, id) },
                                        onTrackLongClick = { tray -> miniTrayTrack = tray },
                                        onPlayPlaylist = viewModel::playPlaylistSummary,
                                        onTrackMenu = { menuTrack = it },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.QUICK_PICKS) && state.feedData.quickPicks.isNotEmpty()) {
                            revealingItem(key = "quick_picks", contentType = "quick_picks", start = 0.32f) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    val title = "Picked for you"
                                    val subtitle = if (state.feedData.hasYtRecommendations) {
                                        "From your listening · refreshed for you"
                                    } else if (state.feedData.hasPersonalContent) {
                                        "Matched to your taste profile"
                                    } else {
                                        "Trending songs worth playing now"
                                    }
                                    FeedSectionHeader(
                                        title = title,
                                        subtitle = subtitle,
                                        actionText = "Play all",
                                        actionIcon = Icons.Filled.PlayArrow,
                                        onActionClick = { viewModel.playTracksQueue(state.feedData.quickPicks, 0, "Quick Picks") },
                                        onShuffleClick = { viewModel.shuffleTracksQueue(state.feedData.quickPicks, "Quick Picks") },
                                    )
                                    QuickPicksRows(
                                        tracks = state.feedData.quickPicks,
                                        currentPlayingVideoId = activeQuickPickPlayback.first,
                                        isPlaying = activeQuickPickPlayback.second,
                                        onTrackClick = { index -> viewModel.playTracksQueue(state.feedData.quickPicks, index, "Quick Picks") },
                                        onMenuClick = { menuTrack = it },
                                        onLongClick = { track, index ->
                                            miniTrayTrack = TrackMiniTrayData(
                                                title = track.title,
                                                artist = track.artist,
                                                album = track.album,
                                                artworkUrl = track.artworkUrl,
                                                videoId = track.videoId.takeIf(String::isNotBlank),
                                                sourceLabel = "Home",
                                                onPlay = { viewModel.playTracksQueue(state.feedData.quickPicks, index, "Quick Picks") },
                                            )
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && discoveryTracks.isNotEmpty()) {
                            revealingItem(key = "discover_new_music", contentType = "media_row") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = stringResource(R.string.feed_discover),
                                        subtitle = stringResource(R.string.feed_discover_sub),
                                        actionText = stringResource(R.string.feed_see_all),
                                        actionIcon = Icons.AutoMirrored.Filled.ArrowForwardIos,
                                        onActionClick = onOpenDiscover,
                                    )
                                    FeedMediaRow(
                                        content = {
                                            itemsIndexed(
                                                discoveryTracks,
                                                key = { index, track -> "disc_${track.url}_${track.name}_$index" },
                                            ) { index, track ->
                                                FeedMediaCard(
                                                    title = track.name,
                                                    subtitle = ArtistHelper.primaryArtist(track.artist),
                                                    artworkUrl = track.artworkUrl,
                                                    fallbackIcon = Icons.Filled.Explore,
                                                    onClick = {
                                                        val queue = discoveryTracks.map { it.toPlayableTrack() }
                                                        musicPlayer.playDiscoverQueue(queue, index)
                                                    },
                                                    onPlayClick = {
                                                        val queue = discoveryTracks.map { it.toPlayableTrack() }
                                                        musicPlayer.playDiscoverQueue(queue, index)
                                                    },
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.BECAUSE_YOU_LISTEN_TO)) {
                            state.feedData.becauseYouListenTo?.takeIf { it.items.isNotEmpty() }?.let { section ->
                                revealingItem(key = "because_you_listen_to", contentType = "media_row") {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        FeedSectionHeader(
                                            title = section.title,
                                            subtitle = section.subtitle,
                                            actionText = "Play all",
                                            actionIcon = Icons.Filled.PlayArrow,
                                            onActionClick = { viewModel.playTracksQueue(section.items, 0, section.title) },
                                            onShuffleClick = { viewModel.shuffleTracksQueue(section.items, section.title) },
                                        )
                                        FeedMediaRow(
                                            content = {
                                                itemsIndexed(
                                                    section.items,
                                                    key = { index, track -> "bylt_${track.videoId}_${track.title}_$index" },
                                                ) { index, track ->
                                                    FeedMediaCard(
                                                        title = track.title,
                                                        subtitle = ArtistHelper.primaryArtist(track.artist),
                                                        artworkUrl = track.artworkUrl,
                                                        fallbackIcon = Icons.Filled.MusicNote,
                                                        onClick = { viewModel.playTracksQueue(section.items, index, section.title) },
                                                        onLongClick = {
                                                            miniTrayTrack = TrackMiniTrayData(
                                                                title = track.title,
                                                                artist = track.artist,
                                                                album = track.album,
                                                                artworkUrl = track.artworkUrl,
                                                                videoId = track.videoId.takeIf(String::isNotBlank),
                                                                sourceLabel = "Home",
                                                                onPlay = { viewModel.playTracksQueue(section.items, index, section.title) },
                                                            )
                                                        },
                                                        onPlayClick = { viewModel.playTracksQueue(section.items, index, section.title) },
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.FRESH_FINDS) && state.feedData.freshFinds.isNotEmpty()) {
                            revealingItem(key = "fresh_finds", contentType = "media_row") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = "Fresh finds",
                                        actionText = "Play all",
                                        actionIcon = Icons.Filled.PlayArrow,
                                        onActionClick = { viewModel.playTracksQueue(state.feedData.freshFinds, 0, "Fresh Finds") },
                                        onShuffleClick = { viewModel.shuffleTracksQueue(state.feedData.freshFinds, "Fresh Finds") },
                                    )
                                    FeedMediaRow(
                                        content = {
                                            itemsIndexed(
                                                state.feedData.freshFinds,
                                                key = { index, track -> "ff_${track.videoId}_${track.title}_$index" },
                                            ) { index, track ->
                                                FeedMediaCard(
                                                    title = track.title,
                                                    subtitle = ArtistHelper.primaryArtist(track.artist),
                                                    artworkUrl = track.artworkUrl,
                                                    fallbackIcon = Icons.Filled.Whatshot,
                                                    onLongClick = {
                                                        miniTrayTrack = TrackMiniTrayData(
                                                            title = track.title,
                                                            artist = track.artist,
                                                            album = track.album,
                                                            artworkUrl = track.artworkUrl,
                                                            videoId = track.videoId.takeIf(String::isNotBlank),
                                                            sourceLabel = "Home",
                                                            onPlay = { viewModel.playTracksQueue(state.feedData.freshFinds, index, "Fresh Finds") },
                                                        )
                                                    },
                                                    onClick = { viewModel.playTracksQueue(state.feedData.freshFinds, index, "Fresh Finds") },
                                                    onPlayClick = { viewModel.playTracksQueue(state.feedData.freshFinds, index, "Fresh Finds") },
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.JUMP_BACK_IN) && state.feedData.jumpBackIn.isNotEmpty()) {
                            revealingItem(key = "jump_back_in", contentType = "media_row") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = "Recently Played",
                                        actionText = "Play all",
                                        actionIcon = Icons.Filled.PlayArrow,
                                        onActionClick = { viewModel.playRecentQueue(state.feedData.jumpBackIn, 0) },
                                    )
                                    FeedMediaRow(
                                        content = {
                                            itemsIndexed(
                                                state.feedData.jumpBackIn,
                                                key = { index, track -> "jbi_${track.url}_${track.date?.uts}_$index" },
                                            ) { index, track ->
                                                RecentTrackCard(
                                                    track = track,
                                                    onClick = { viewModel.playRecentQueue(state.feedData.jumpBackIn, index) },
                                                    onLongClick = {
                                                        miniTrayTrack = TrackMiniTrayData(
                                                            title = track.name,
                                                            artist = track.artist.displayName,
                                                            artworkUrl = track.artworkUrl,
                                                            sourceLabel = "Home",
                                                            onPlay = { viewModel.playRecentQueue(state.feedData.jumpBackIn, index) },
                                                        )
                                                    },
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.MIXES) && state.feedData.mixes.isNotEmpty()) {
                            revealingItem(key = "mixed_for_you", contentType = "media_row") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = "Mixes to explore",
                                        actionText = "Shuffle",
                                        actionIcon = Icons.Filled.Shuffle,
                                        onActionClick = {
                                            state.feedData.mixes.randomOrNull()?.let(viewModel::playMix)
                                        },
                                    )
                                    FeedMediaRow(
                                        content = {
                                            itemsIndexed(
                                                state.feedData.mixes,
                                                key = { index, mix -> "mix_${mix.seed.videoId}_${mix.title}_$index" },
                                            ) { _, mix ->
                                                FeedPlaylistCard(
                                                    title = mix.title,
                                                    subtitle = "Endless artist radio",
                                                    artworkUrl = mix.seed.artworkUrl,
                                                    onClick = { viewModel.playMix(mix) },
                                                    onPlayClick = { viewModel.playMix(mix) },
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.SPOTLIGHT)) {
                            state.feedData.spotlight?.let { spotlight ->
                                revealingItem(key = "spotlight_hero", contentType = "spotlight") {
                                    SpotlightHeroCard(
                                        spotlight = spotlight,
                                        onPlayRadio = {
                                            viewModel.playArtistRadio(
                                                FeedArtist(
                                                    ArtistHelper.primaryArtist(spotlight.artistName),
                                                    spotlight.browseId,
                                                    spotlight.artworkUrl,
                                                ),
                                            )
                                        },
                                        onOpenArtist = {
                                            artistAlbumNavigator.openArtist(
                                                ArtistHelper.primaryArtist(spotlight.artistName),
                                                spotlight.browseId ?: "",
                                            )
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.TOP_ARTISTS) && individualTopArtists.isNotEmpty()) {
                            revealingItem(key = "top_artists", contentType = "artists_row") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = "Artists for you",
                                    )
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        modifier = Modifier.padding(top = 12.dp),
                                    ) {
                                        itemsIndexed(
                                            individualTopArtists,
                                            key = { index, artist -> "artist_${artist.browseId}_${artist.name}_$index" },
                                        ) { index, artist ->
                                            ArtistAvatarCard(
                                                artist = artist,
                                                isTop = index < 3,
                                                onClick = {
                                                    artistAlbumNavigator.openArtist(
                                                        name = ArtistHelper.primaryArtist(artist.name),
                                                        browseId = artist.browseId ?: "",
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.HEAVY_ROTATION) && state.feedData.heavyRotation.isNotEmpty()) {
                            revealingItem(key = "heavy_rotation", contentType = "media_row") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = "Favorites to revisit",
                                        actionText = "Play all",
                                        actionIcon = Icons.Filled.PlayArrow,
                                        onActionClick = { viewModel.playGeneratedQueue(state.feedData.heavyRotation, 0, "Heavy Rotation") },
                                    )
                                    FeedMediaRow(
                                        content = {
                                            itemsIndexed(
                                                state.feedData.heavyRotation,
                                                key = { index, track -> "hr_${track.url}_${track.name}_$index" },
                                            ) { index, track ->
                                                FeedMediaCard(
                                                    title = track.name,
                                                    subtitle = ArtistHelper.primaryArtist(track.artist),
                                                    artworkUrl = track.artworkUrl,
                                                    fallbackIcon = Icons.Filled.MusicNote,
                                                    onClick = { viewModel.playGeneratedQueue(state.feedData.heavyRotation, index, "Heavy Rotation") },
                                                    onLongClick = {
                                                        miniTrayTrack = TrackMiniTrayData(
                                                            title = track.name,
                                                            artist = track.artist,
                                                            artworkUrl = track.artworkUrl,
                                                            sourceLabel = "Home",
                                                            onPlay = { viewModel.playGeneratedQueue(state.feedData.heavyRotation, index, "Heavy Rotation") },
                                                        )
                                                    },
                                                    onPlayClick = { viewModel.playGeneratedQueue(state.feedData.heavyRotation, index, "Heavy Rotation") },
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.ALBUMS) && state.feedData.recentAlbums.isNotEmpty()) {
                            revealingItem(key = "albums_in_rotation", contentType = "media_row") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = "Albums for you",
                                    )
                                    FeedMediaRow(
                                        content = {
                                            itemsIndexed(
                                                state.feedData.recentAlbums,
                                                key = { index, album -> "album_${album.browseId}_${album.title}_$index" },
                                            ) { _, album ->
                                                FeedMediaCard(
                                                    title = album.title,
                                                    subtitle = ArtistHelper.primaryArtist(album.artist),
                                                    artworkUrl = album.artworkUrl,
                                                    fallbackIcon = Icons.Filled.Album,
                                                    onClick = {
                                                        artistAlbumNavigator.openAlbum(
                                                            title = album.title,
                                                            artist = ArtistHelper.primaryArtist(album.artist),
                                                            browseId = album.browseId ?: "",
                                                        )
                                                    },
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.CHARTS) && state.feedData.charts.isNotEmpty()) {
                            revealingItem(key = "trending_charts", contentType = "charts") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = "Trending now",
                                        actionText = "Play all",
                                        actionIcon = Icons.Filled.PlayArrow,
                                        onActionClick = { viewModel.playTracksQueue(state.feedData.charts, 0, "Top Charts") },
                                        onShuffleClick = { viewModel.shuffleTracksQueue(state.feedData.charts, "Top Charts") },
                                    )
                                    val topChartTracks = remember(state.feedData.charts) { state.feedData.charts.take(15) }
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.padding(top = 12.dp),
                                    ) {
                                        itemsIndexed(
                                            topChartTracks,
                                            key = { index, track -> "chart_${track.videoId}_$index" },
                                        ) { index, track ->
                                            ChartTrackCard(
                                                rank = index + 1,
                                                track = track,
                                                onClick = { viewModel.playTracksQueue(state.feedData.charts, index, "Top Charts") },
                                                onLongClick = {
                                                    miniTrayTrack = TrackMiniTrayData(
                                                        title = track.title,
                                                        artist = track.artist,
                                                        album = track.album,
                                                        artworkUrl = track.artworkUrl,
                                                        videoId = track.videoId.takeIf(String::isNotBlank),
                                                        sourceLabel = "Home",
                                                        onPlay = { viewModel.playTracksQueue(state.feedData.charts, index, "Top Charts") },
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.NEW_RELEASES) && state.feedData.newReleases.isNotEmpty()) {
                            revealingItem(key = "new_releases", contentType = "media_row") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = "New Releases for You",
                                        actionText = "See all",
                                        actionIcon = Icons.AutoMirrored.Filled.ArrowForwardIos,
                                        onActionClick = onOpenNewReleases,
                                    )
                                    FeedMediaRow(
                                        content = {
                                            itemsIndexed(
                                                state.feedData.newReleases,
                                                key = { index, summary -> "nr_${summary.id}_${summary.title}_$index" },
                                            ) { _, summary ->
                                                FeedMediaCard(
                                                    title = summary.title,
                                                    subtitle = summary.author?.let(ArtistHelper::primaryArtist) ?: "Album",
                                                    artworkUrl = summary.artworkUrl,
                                                    fallbackIcon = Icons.Filled.NewReleases,
                                                    badgeText = "NEW",
                                                    onClick = {
                                                        artistAlbumNavigator.openAlbum(
                                                            title = summary.title,
                                                            artist = summary.author?.let(ArtistHelper::primaryArtist) ?: "",
                                                            browseId = summary.id,
                                                        )
                                                    },
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (showSynthetic && isSectionVisible(HomeSection.FRIENDS) && state.feedData.friends.isNotEmpty()) {
                            revealingItem(key = "friends_activity", contentType = "friends_row") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FeedSectionHeader(
                                        title = "Your friends",
                                        actionText = "See all",
                                        actionIcon = Icons.AutoMirrored.Filled.ArrowForwardIos,
                                        onActionClick = onOpenFriends,
                                    )
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        modifier = Modifier.padding(top = 12.dp),
                                    ) {
                                        itemsIndexed(
                                            state.feedData.friends,
                                            key = { index, friend -> "friend_${friend.name}_$index" },
                                        ) { _, friend ->
                                            FriendAvatarCard(
                                                friend = friend,
                                                onClick = {
                                                    onOpenFriendProfile(friend.name, friend.displayName, friend.avatarUrl)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (!state.isChipActive) {
                            for ((shelfIndex, shelf) in state.pagedShelves.withIndex()) {
                                if (shelf.items.isEmpty()) continue
                                revealingItem(
                                    key = "paged_shelf_${shelfIndex}_${shelf.title}",
                                    start = 0.09f * shelfIndex.coerceAtMost(4),
                                    contentType = "home_shelf",
                                ) {
                                    HomeShelfCard(
                                        shelf = shelf,
                                        onPlayTrack = { track, title -> viewModel.playTrack(track, title) },
                                        onPlayTracksQueue = { tracks, idx, title -> viewModel.playTracksQueue(tracks, idx, title) },
                                        onShuffleTracksQueue = { tracks, title -> viewModel.shuffleTracksQueue(tracks, title) },
                                        onOpenFeedPlaylist = onOpenFeedPlaylist,
                                        onOpenAlbum = { title, artist, id -> artistAlbumNavigator.openAlbum(title, artist, id) },
                                        onTrackLongClick = { tray -> miniTrayTrack = tray },
                                        onPlayPlaylist = viewModel::playPlaylistSummary,
                                        onTrackMenu = { menuTrack = it },
                                    )
                                }
                            }
                        }

                        if (state.isLoadingMore) {
                            item(key = "loading_more_indicator", contentType = "loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ExpressiveInlineLoadingIndicator(size = 28.dp)
                                }
                            }
                        }

                        if (showSynthetic) {
                            revealingItem(key = "feed_footer", contentType = "footer") {
                                FeedFooter(lastUpdatedMillis = state.feedData.lastUpdatedMillis)
                            }
                        }
                    }
                }
            }
        }

        LiquidGlassHomeHeader(
            backdrop = if (isGlassSupported) feedBackdrop else null,
            title = stringResource(R.string.feed_home),
            avatarUrl = state.avatarUrl,
            customPhotoUri = state.customPhotoUri,
            chips = state.homeChips,
            selectedChip = state.selectedChip,
            chipThumbnails = state.chipThumbnails,
            onChipClick = viewModel::onHomeChipSelected,
            onOpenDownloads = onOpenDownloads,
            onOpenSearch = onOpenSearch,
            onOpenSettings = onOpenSettings,
            onOpenAccount = { showAccountSheet = true },
            motion = headerMotion,
            modifier = Modifier
                .fillMaxWidth()
                .adaptiveContentWidth(maxWidth = 920.dp)
                .align(Alignment.TopCenter)
                .zIndex(2f)
                .onSizeChanged { size ->
                    val newHeight = size.height.toFloat()
                    if (abs(headerHeightPx - newHeight) > 1f) {
                        headerHeightPx = newHeight
                    }
                },
        )
        if (showAccountSheet) {
            AppleAccountModalSheet(
                onOpenGenerator = onOpenGenerator,
                displayName = state.feedData.userName ?: state.feedData.ytAccountName,
                avatarUrl = state.avatarUrl,
                customPhotoUri = state.customPhotoUri,
                onDismiss = { showAccountSheet = false },
                onOpenSettings = onOpenSettings,
                onOpenDownloads = onOpenDownloads,
                onOpenLastFm = {
                    showAccountSheet = false
                    onOpenFriends()
                },
                onOpenDiscover = {
                    showAccountSheet = false
                    onOpenDiscover()
                },
                onOpenAudioQuality = {
                    showAccountSheet = false
                    onOpenSettingsSection("audio_quality")
                },
                onOpenEqualizer = {
                    showAccountSheet = false
                    onOpenSettingsSection("equalizer")
                },
            )
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .adaptiveContentWidth(maxWidth = 600.dp)
                .safeHorizontalContentPadding()
                .padding(bottom = LocalBottomChromePadding.current),
        )
    }

    menuTrack?.let { track ->
        TrackContextMenuSheet(
            target = TrackMenuTarget.Track(track.title, track.artist, ""),
            capabilities = TrackMenuCapabilities(showCopyActions = false, showDeleteScrobble = false),
            playableTrack = PlayableTrack(
                title = track.title,
                artist = track.artist,
                album = track.album,
                artworkUrl = track.artworkUrl,
                videoId = track.videoId.takeIf(String::isNotBlank),
            ),
            playbackSourceLabel = "Home",
            onDismiss = { menuTrack = null },
        )
    }

    miniTrayTrack?.let { tray ->
        TrackMiniTraySheet(
            data = tray,
            onDismiss = { miniTrayTrack = null },
        )
    }
}

/**
 * Reusable Liquid Glass container for Home shelves.
 * Delegates to shared NeonGlassSection for unified Liquid Glass styling across the app.
 */
@Composable
internal fun FeedGlassSection(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    NeonGlassSection(modifier = modifier, content = content)
}

internal fun String.displayName(): String =
    split(" ", "-", "_").filter { it.isNotBlank() }.joinToString(" ") {
        it.replaceFirstChar { c -> c.uppercase() }
    }

internal fun relativeTime(uts: String?): String? {
    val epoch = uts?.toLongOrNull() ?: return null
    val now = System.currentTimeMillis() / 1000
    val diff = (now - epoch).coerceAtLeast(0)
    return when {
        diff < 3600 -> "${(diff / 60).coerceAtLeast(1)}m ago"
        diff < 86400 -> "${diff / 3600}h ago"
        diff < 86400 * 7 -> "${diff / 86400}d ago"
        diff < 86400 * 30 -> "${diff / (86400 * 7)}w ago"
        else -> "${diff / (86400 * 30)}mo ago"
    }
}

@dagger.hilt.android.lifecycle.HiltViewModel
class ArtistAlbumNavBridgeFeed @javax.inject.Inject constructor(val navigator: ArtistAlbumNavigator) : androidx.lifecycle.ViewModel()
