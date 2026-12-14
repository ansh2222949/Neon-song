package com.neonsong.app.ui.search

import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import com.neonsong.app.ui.theme.bounceClick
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.search.SearchResultItem
import com.neonsong.app.data.search.SearchTab
import com.neonsong.app.ui.common.ArtworkImage
import com.neonsong.app.ui.common.MediaLoadingRows
import com.neonsong.app.ui.common.MediaFilterChip
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.HeaderActionIcon
import com.neonsong.app.ui.common.OverflowMenuButton
import com.neonsong.app.ui.common.TrackContextMenuSheet
import com.neonsong.app.ui.common.TrackMenuCapabilities
import com.neonsong.app.ui.common.TrackMenuTarget
import com.neonsong.app.ui.common.TrackMiniTrayData
import com.neonsong.app.ui.common.TrackMiniTraySheet
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.expressivePressScale
import com.neonsong.app.ui.common.safeDrawingBottomPadding
import com.neonsong.app.ui.common.safeHorizontalContentPadding
import com.neonsong.app.ui.player.LocalMiniPlayerScrollClearance
import com.neonsong.app.ui.player.LocalMusicPlayer
import com.neonsong.app.ui.player.PlayingWaveBars
import androidx.compose.foundation.lazy.rememberLazyListState
import com.neonsong.app.ui.common.NeonLivingCanvas
import com.neonsong.app.ui.theme.Backdrop
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.rememberLayerBackdrop
import com.neonsong.app.ui.theme.GlassFilledIconActionButton as FilledIconButton
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.ui.theme.LiquidGlassButton
import com.neonsong.app.ui.theme.LiquidGlassChip
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.ui.theme.rememberLiquidTouchInteraction

private val EXPLORE_GENRES = listOf(
    "Pop", "Rock", "Hip-Hop", "Lo-Fi", "Electronic", "Indie",
    "R&B", "Bollywood", "Jazz", "Metal", "Acoustic", "Chill",
    "Anime", "Classical", "Synthwave",
)

private val SearchRowShape = SquircleShape(16.dp)
private val SearchThumbShape = SquircleShape(12.dp)
private val SearchTopCardShape = SquircleShape(22.dp)
private val SearchTopThumbShape = SquircleShape(14.dp)
private val SearchBarShape = SquircleShape(26.dp)
private val SearchGenreChipShape = SquircleShape(14.dp)

private val SEARCH_FILTER_TABS = listOf(
    SearchTab.TRACKS to "Songs",
    SearchTab.ARTISTS to "Artists",
    SearchTab.ALBUMS to "Albums",
    SearchTab.PLAYLISTS to "Playlists",
    SearchTab.USERS to "Users",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit = {},
    onOpenArtist: (name: String, browseId: String?) -> Unit = { _, _ -> },
    onOpenAlbum: (title: String, artist: String, browseId: String?) -> Unit = { _, _, _ -> },
    onOpenPlaylist: (playlistId: String) -> Unit = {},
    onOpenWatchVideo: (videoId: String, title: String?, channel: String?, thumbnailUrl: String?) -> Unit = { _, _, _, _ -> },
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isWatchEnabled by viewModel.isWatchEnabled.collectAsStateWithLifecycle()
    val visibleFilterTabs = remember(isWatchEnabled) {
        if (isWatchEnabled) SEARCH_FILTER_TABS + (SearchTab.VIDEOS to "Videos") else SEARCH_FILTER_TABS
    }
    val musicPlayer = LocalMusicPlayer.current
    val playbackState by musicPlayer.chromeState.collectAsStateWithLifecycle()
    var menuTarget by remember { mutableStateOf<TrackMenuTarget?>(null) }
    var miniTrayItem by remember { mutableStateOf<SearchResultItem?>(null) }
    val focusManager = LocalFocusManager.current
    val resultsListState = androidx.compose.runtime.key(state.query, state.tab) { rememberLazyListState() }
    var showAllRecent by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val searchBackdrop = rememberLayerBackdrop()
    val isGlass = isLiquidGlassBackdropSupported()

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .adaptiveContentWidth(maxWidth = 860.dp)
                .fillMaxSize()
                .imePadding(),
        ) {
            // Top Header: Minimalist Title, Back Button, and Quiet Filter Pills
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    )
                    .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HeaderActionIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Search",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }

                Spacer(Modifier.height(12.dp))

                SearchFilterPills(
                    tabs = visibleFilterTabs,
                    selectedTab = state.tab,
                    onTabSelected = viewModel::setTab,
                )
            }

            // Middle Content Area
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .safeHorizontalContentPadding()
                    .clipToBounds()
                    .liquidGlassSource(if (isGlass) searchBackdrop else null),
            ) {
                val matchingRecent = remember(state.query, state.recentSearches) {
                    val q = state.query.trim().lowercase()
                    if (q.isEmpty()) emptyList()
                    else state.recentSearches.filter { it.lowercase().contains(q) }.take(3)
                }
                val filteredSuggestions = remember(state.suggestions, matchingRecent) {
                    filterAutocompleteSuggestions(state.suggestions, matchingRecent)
                }

                val searchMode = when {
                    state.query.isBlank() -> "idle"
                    state.isShowingSuggestions && state.results.isEmpty() &&
                        (state.suggestions.isNotEmpty() || matchingRecent.isNotEmpty()) -> "suggestions"
                    state.status == SearchStatus.IDLE -> "status_LOADING"
                    else -> "status_${state.status}"
                }

                AnimatedContent(
                    targetState = searchMode,
                    transitionSpec = {
                        (fadeIn(tween(200, easing = ExpressiveMotion.AppleEaseOut)) +
                            slideInVertically(tween(220, easing = ExpressiveMotion.AppleEaseOut)) { it / 28 })
                            .togetherWith(
                                fadeOut(tween(130)) +
                                    slideOutVertically(tween(140)) { -it / 40 },
                            )
                    },
                    label = "searchModeTransition",
                ) { mode ->
                    when {
                        // 1. Empty Query State: Recent Searches & Minimalist Genre Tags
                        mode == "idle" -> {
                            LazyColumn(
                                contentPadding = PaddingValues(top = 12.dp, bottom = 12.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                if (state.recentSearches.isNotEmpty()) {
                                    item(key = "history_header") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 18.dp, vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("Recent", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                            Spacer(Modifier.weight(1f))
                                            if (state.recentSearches.size > 3) {
                                                TextButton(onClick = { showAllRecent = !showAllRecent }) {
                                                    Text(if (showAllRecent) "Show less" else "Show all")
                                                }
                                            }
                                            TextButton(onClick = viewModel::clearRecentSearches) {
                                                Text(
                                                    "Clear",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                    }
                                    items(
                                        if (showAllRecent) state.recentSearches else state.recentSearches.take(3),
                                        key = { "hist_$it" },
                                    ) { recentQuery ->
                                        RecentSearchRow(
                                            text = recentQuery,
                                            onClick = {
                                                focusManager.clearFocus()
                                                viewModel.executeSearch(recentQuery)
                                            },
                                            onDelete = { viewModel.removeRecentSearch(recentQuery) },
                                            modifier = Modifier.animateItem(
                                                fadeInSpec = tween(160),
                                                fadeOutSpec = tween(120),
                                                placementSpec = ExpressiveMotion.appleFluidSpring(),
                                            ),
                                        )
                                    }
                                    item(key = "history_spacer") {
                                        Spacer(Modifier.height(14.dp))
                                    }
                                }

                                item(key = "explore_section") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 18.dp, vertical = 8.dp),
                                    ) {
                                        Text(
                                            "Browse genres",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(bottom = 12.dp),
                                        )
                                        GenreGrid { genre ->
                                            focusManager.clearFocus()
                                            viewModel.executeSearch(genre)
                                        }
                                    }
                                }
                            }
                        }

                        // 2. Live Auto-Complete Suggestions
                        mode == "suggestions" -> {
                            LazyColumn(
                                contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                if (matchingRecent.isNotEmpty()) {
                                    items(matchingRecent, key = { "recent_match_$it" }) { recentText ->
                                        SuggestionRow(
                                            fullText = recentText,
                                            query = state.query,
                                            isHistory = true,
                                            onClick = {
                                                focusManager.clearFocus()
                                                viewModel.executeSearch(recentText)
                                            },
                                            onInsert = { viewModel.setQuery(recentText) },
                                            modifier = Modifier.animateItem(
                                                fadeInSpec = tween(160),
                                                fadeOutSpec = tween(110),
                                                placementSpec = ExpressiveMotion.appleFluidSpring(),
                                            ),
                                        )
                                    }
                                }

                                items(
                                    filteredSuggestions,
                                    key = { "sugg_$it" },
                                ) { suggestion ->
                                    SuggestionRow(
                                        fullText = suggestion,
                                        query = state.query,
                                        isHistory = false,
                                        onClick = {
                                            focusManager.clearFocus()
                                            viewModel.executeSearch(suggestion)
                                        },
                                        onInsert = { viewModel.setQuery(suggestion) },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = tween(160),
                                            fadeOutSpec = tween(110),
                                            placementSpec = ExpressiveMotion.appleFluidSpring(),
                                        ),
                                    )
                                }
                            }
                        }

                        // 3. Search Results State: Loading, Empty, Error, Results
                        mode == "status_LOADING" -> {
                            MediaLoadingRows(
                                label = "Searching for “${state.query.trim()}”",
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                                round = state.tab == SearchTab.ARTISTS || state.tab == SearchTab.USERS,
                            )
                        }

                        mode == "status_EMPTY" -> {
                            Box(
                                Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        Icons.Filled.Search,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(40.dp),
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "No results for “${state.query}”",
                                        textAlign = TextAlign.Center,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    TextButton(onClick = viewModel::clearQuery) { Text("Clear search") }
                                }
                            }
                        }

                        mode == "status_ERROR" -> {
                            Box(
                                Modifier.fillMaxSize().padding(horizontal = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        Icons.Filled.Search,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(40.dp),
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        state.errorMessage ?: "Search failed. Check your connection.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    LiquidGlassButton(onClick = { viewModel.searchNow() }) {
                                        Text("Retry")
                                    }
                                }
                            }
                        }

                        else -> {
                            val topResult = state.results.firstOrNull()
                            val otherResults = if (state.results.size > 1) state.results.drop(1) else emptyList()

                            LazyColumn(
                                state = resultsListState,
                                contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                // Compact horizontal suggestion chips above results when typing
                                if (state.isShowingSuggestions && state.suggestions.isNotEmpty()) {
                                    item(key = "inline_suggestions") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .padding(horizontal = 16.dp, vertical = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            state.suggestions.take(5).forEach { sugg ->
                                                LiquidGlassChip(
                                                    selected = false,
                                                    onClick = {
                                                        focusManager.clearFocus()
                                                        viewModel.executeSearch(sugg)
                                                    },
                                                    shape = CircleShape,
                                                    label = {
                                                        Text(
                                                            sugg,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(4.dp))
                                    }
                                }

                                if (topResult != null && state.tab != SearchTab.USERS) {
                                    val isTopPlaying = state.tab == SearchTab.TRACKS && playbackState.isPlaying &&
                                        playbackState.current?.title.equals(topResult.name, ignoreCase = true) &&
                                        (topResult.artist.isNullOrBlank() || playbackState.current?.artist.equals(topResult.artist, ignoreCase = true))

                                    item(key = "top_result_card", contentType = "top_card") {
                                        TopResultCard(
                                            item = topResult,
                                            tab = state.tab,
                                            isPlaying = isTopPlaying,
                                            modifier = Modifier.animateItem(
                                                fadeInSpec = tween(190),
                                                fadeOutSpec = tween(130),
                                                placementSpec = ExpressiveMotion.appleFluidSpring(),
                                            ),
                                            onPlay = {
                                                focusManager.clearFocus()
                                                when (state.tab) {
                                                    SearchTab.ARTISTS -> onOpenArtist(topResult.name, topResult.entityId)
                                                    SearchTab.ALBUMS -> onOpenAlbum(topResult.name, topResult.artist.orEmpty(), topResult.entityId)
                                                    SearchTab.PLAYLISTS -> topResult.entityId?.let(onOpenPlaylist)
                                                    SearchTab.VIDEOS -> topResult.videoId?.let { vid ->
                                                        onOpenWatchVideo(vid, topResult.name, topResult.artist, topResult.artworkUrl)
                                                    }
                                                    else -> viewModel.playResult(topResult)
                                                }
                                            },
                                            onLongClick = {
                                                if (state.tab == SearchTab.TRACKS) miniTrayItem = topResult
                                            },
                                            onMenu = {
                                                menuTarget = when (state.tab) {
                                                    SearchTab.TRACKS -> TrackMenuTarget.Track(topResult.name, topResult.artist.orEmpty(), topResult.url)
                                                    SearchTab.ARTISTS -> TrackMenuTarget.Artist(topResult.name, topResult.url)
                                                    SearchTab.ALBUMS -> TrackMenuTarget.Album(topResult.name, topResult.artist.orEmpty(), topResult.url)
                                                    SearchTab.PLAYLISTS, SearchTab.USERS, SearchTab.VIDEOS -> null
                                                }
                                            },
                                        )
                                        Spacer(Modifier.height(6.dp))
                                    }
                                }

                                items(
                                    if (state.tab == SearchTab.USERS) state.results else otherResults,
                                    key = { it.entityId ?: it.url.ifBlank { it.name + it.artist.orEmpty() } },
                                    contentType = { "search_result" },
                                ) { item ->
                                    val isItemPlaying = state.tab == SearchTab.TRACKS && playbackState.isPlaying &&
                                        playbackState.current?.title.equals(item.name, ignoreCase = true) &&
                                        (item.artist.isNullOrBlank() || playbackState.current?.artist.equals(item.artist, ignoreCase = true))

                                    SearchResultRow(
                                        item = item,
                                        tab = state.tab,
                                        isPlaying = isItemPlaying,
                                        onClick = {
                                            focusManager.clearFocus()
                                            when (state.tab) {
                                                SearchTab.ARTISTS -> onOpenArtist(item.name, item.entityId)
                                                SearchTab.ALBUMS -> onOpenAlbum(item.name, item.artist.orEmpty(), item.entityId)
                                                SearchTab.PLAYLISTS -> item.entityId?.let(onOpenPlaylist)
                                                SearchTab.VIDEOS -> item.videoId?.let { vid ->
                                                    onOpenWatchVideo(vid, item.name, item.artist, item.artworkUrl)
                                                }
                                                else -> viewModel.playResult(item)
                                            }
                                        },
                                        onLongClick = {
                                            if (state.tab == SearchTab.TRACKS) {
                                                miniTrayItem = item
                                            }
                                        },
                                        onMenu = {
                                            menuTarget = when (state.tab) {
                                                SearchTab.TRACKS -> TrackMenuTarget.Track(item.name, item.artist.orEmpty(), item.url)
                                                SearchTab.ARTISTS -> TrackMenuTarget.Artist(item.name, item.url)
                                                SearchTab.ALBUMS -> TrackMenuTarget.Album(item.name, item.artist.orEmpty(), item.url)
                                                SearchTab.PLAYLISTS, SearchTab.USERS, SearchTab.VIDEOS -> null
                                            }
                                        },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = tween(180),
                                            fadeOutSpec = tween(130),
                                            placementSpec = ExpressiveMotion.appleFluidSpring(),
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val isImeOpen = WindowInsets.isImeVisible
            val bottomPadding = if (isImeOpen) {
                8.dp
            } else {
                12.dp + LocalMiniPlayerScrollClearance.current + safeDrawingBottomPadding()
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeHorizontalContentPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = bottomPadding),
            ) {
                BottomSearchBar(
                    query = state.query,
                    onQueryChange = viewModel::setQuery,
                    onSearch = {
                        focusManager.clearFocus()
                        viewModel.searchNow()
                    },
                    onClear = viewModel::clearQuery,
                    tab = state.tab,
                    backdrop = if (isGlass) searchBackdrop else null,
                )
            }
        }
    }

    menuTarget?.let { target ->
        TrackContextMenuSheet(
            target = target,
            capabilities = TrackMenuCapabilities(showCopyActions = true, showDeleteScrobble = true),
            playbackSourceLabel = "Search",
            onDismiss = { menuTarget = null },
        )
    }

    miniTrayItem?.let { item ->
        TrackMiniTraySheet(
            data = TrackMiniTrayData(
                title = item.name,
                artist = item.artist.orEmpty(),
                album = item.subtitle,
                artworkUrl = item.artworkUrl,
                videoId = item.videoId,
                sourceLabel = "Search",
                onPlay = { viewModel.playResult(item) },
            ),
            onDismiss = { miniTrayItem = null },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopResultCard(
    item: SearchResultItem,
    tab: SearchTab,
    isPlaying: Boolean = false,
    onPlay: () -> Unit,
    onMenu: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val shape = SearchTopCardShape
    val haptics = LocalHapticFeedback.current
    val glassTouch = rememberLiquidTouchInteraction()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .liquidGlassSurface(
                shape = shape,
                borderWidth = 0.dp,
                accentTint = if (isPlaying) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent,
                alphaScale = 0.92f,
                interactive = true,
                interaction = glassTouch,
            )
            .combinedClickable(
                onClick = onPlay,
                onLongClick = onLongClick?.let { action ->
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        action()
                    }
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val fallback = when (tab) {
                SearchTab.TRACKS -> if (isPlaying) Icons.Filled.GraphicEq else Icons.Filled.MusicNote
                SearchTab.ARTISTS -> Icons.Filled.Person
                SearchTab.ALBUMS -> Icons.Filled.Album
                SearchTab.PLAYLISTS -> Icons.AutoMirrored.Filled.QueueMusic
                SearchTab.USERS -> Icons.Filled.Person
                SearchTab.VIDEOS -> Icons.Filled.SmartDisplay
            }
            Box(
                modifier = Modifier
                    .size(width = if (tab == SearchTab.VIDEOS) 96.dp else 72.dp, height = if (tab == SearchTab.VIDEOS) 56.dp else 72.dp)
                    .clip(if (tab == SearchTab.ARTISTS) CircleShape else SearchTopThumbShape),
            ) {
                if (tab == SearchTab.VIDEOS) {
                    coil.compose.AsyncImage(
                        model = item.artworkUrl,
                        contentDescription = item.name,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    ArtworkImage(
                        name = item.name,
                        artist = item.artist.orEmpty(),
                        embeddedUrl = item.artworkUrl,
                        fallbackIcon = fallback,
                        decodeSizePx = 220,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (isPlaying) {
                    PlayingWaveBars(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp)
                            .size(24.dp, 18.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when (tab) {
                        SearchTab.TRACKS -> "TOP SONG"
                        SearchTab.ARTISTS -> "TOP ARTIST"
                        SearchTab.ALBUMS -> "TOP ALBUM"
                        SearchTab.PLAYLISTS -> "TOP PLAYLIST"
                        SearchTab.USERS -> "USER"
                        SearchTab.VIDEOS -> "TOP VIDEO"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        letterSpacing = 0.9.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
                Text(
                    item.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = when (tab) {
                    SearchTab.TRACKS -> item.artist.orEmpty()
                    SearchTab.ALBUMS -> item.artist.orEmpty()
                    SearchTab.PLAYLISTS -> item.subtitle.orEmpty()
                    SearchTab.ARTISTS -> item.subtitle.orEmpty().ifBlank { "Artist" }
                    SearchTab.USERS -> item.artist.orEmpty()
                    SearchTab.VIDEOS -> listOfNotNull(item.artist, item.subtitle).joinToString(" • ")
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = onPlay,
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    if (tab == SearchTab.TRACKS || tab == SearchTab.VIDEOS) Icons.Filled.PlayArrow
                    else Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = when (tab) {
                        SearchTab.ARTISTS -> "Open artist"
                        SearchTab.ALBUMS -> "Open album"
                        SearchTab.PLAYLISTS -> "Open playlist"
                        else -> "Play top result"
                    },
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }
            if (tab != SearchTab.PLAYLISTS && tab != SearchTab.USERS && tab != SearchTab.VIDEOS) {
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = onMenu,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "More options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    fullText: String,
    query: String,
    isHistory: Boolean,
    onClick: () -> Unit,
    onInsert: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val baseColor = MaterialTheme.colorScheme.onSurface
    val highlightColor = MaterialTheme.colorScheme.primary
    val annotated = remember(fullText, query, baseColor, highlightColor) {
        buildHighlightedSuggestion(fullText, query, baseColor, highlightColor)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .bounceClick(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (isHistory) Icons.Filled.History else Icons.Filled.Search,
            contentDescription = null,
            tint = if (isHistory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = annotated,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp),
        )
        IconButton(
            onClick = onInsert,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Insert into search bar",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = 45f },
            )
        }
    }
}

private fun buildHighlightedSuggestion(
    suggestion: String,
    query: String,
    baseColor: Color,
    highlightColor: Color,
): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) return AnnotatedString(suggestion)
    val lowerSug = suggestion.lowercase()
    val lowerQ = q.lowercase()
    val idx = lowerSug.indexOf(lowerQ)
    if (idx < 0) return AnnotatedString(suggestion)

    return buildAnnotatedString {
        if (idx > 0) {
            withStyle(SpanStyle(color = baseColor, fontWeight = FontWeight.Normal)) {
                append(suggestion.substring(0, idx))
            }
        }
        withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.Bold)) {
            append(suggestion.substring(idx, idx + q.length))
        }
        if (idx + q.length < suggestion.length) {
            withStyle(SpanStyle(color = baseColor, fontWeight = FontWeight.SemiBold)) {
                append(suggestion.substring(idx + q.length))
            }
        }
    }
}

@Composable
private fun RecentSearchRow(
    text: String,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .bounceClick(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.History,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp),
        )
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                Icons.Filled.Close,
                contentDescription = "Remove from history",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun SearchResultRow(
    item: SearchResultItem,
    tab: SearchTab,
    isPlaying: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    fun openLastFm(path: String) {
        val base = item.url.ifBlank { "https://www.last.fm/user/${item.name}" }.trimEnd('/')
        try {
            context.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("$base$path"))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Exception) { }
    }

    val rowShape = SearchRowShape
    val rowInteraction = remember { MutableInteractionSource() }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp)
                .expressivePressScale(rowInteraction)
                .clip(rowShape)
                .then(
                    if (isPlaying) {
                        Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.11f), rowShape)
                    } else {
                        Modifier
                    },
                )
                .combinedClickable(
                    interactionSource = rowInteraction,
                    indication = ripple(),
                    enabled = tab != SearchTab.USERS,
                    onClick = onClick,
                    onLongClick = if (tab == SearchTab.TRACKS) onLongClick else onMenu,
                )
                .padding(horizontal = 8.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        val fallback = when (tab) {
            SearchTab.TRACKS -> if (isPlaying) Icons.Filled.GraphicEq else Icons.Filled.MusicNote
            SearchTab.ARTISTS -> Icons.Filled.Person
            SearchTab.ALBUMS -> Icons.Filled.Album
            SearchTab.PLAYLISTS -> Icons.AutoMirrored.Filled.QueueMusic
            SearchTab.USERS -> Icons.Filled.Person
            SearchTab.VIDEOS -> Icons.Filled.SmartDisplay
        }
        val thumbW = when (tab) {
            SearchTab.VIDEOS -> 88.dp
            SearchTab.ARTISTS, SearchTab.USERS -> 54.dp
            else -> 48.dp
        }
        val thumbH = when (tab) {
            SearchTab.VIDEOS -> 50.dp
            SearchTab.ARTISTS, SearchTab.USERS -> 54.dp
            else -> 48.dp
        }
        Box(modifier = Modifier.size(width = thumbW, height = thumbH)) {
            if (tab == SearchTab.VIDEOS) {
                coil.compose.AsyncImage(
                    model = item.artworkUrl,
                    contentDescription = item.name,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(SearchThumbShape),
                )
            } else {
                ArtworkImage(
                    name = item.name,
                    artist = item.artist.orEmpty(),
                    embeddedUrl = item.artworkUrl,
                    fallbackIcon = fallback,
                    decodeSizePx = 160,
                    crossfade = false,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(if (tab == SearchTab.ARTISTS || tab == SearchTab.USERS) CircleShape else SearchThumbShape),
                )
            }
            if (isPlaying) {
                PlayingWaveBars(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(2.dp)
                        .size(22.dp, 16.dp),
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Medium,
                color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = when (tab) {
                SearchTab.TRACKS -> if (!item.artist.isNullOrBlank()) "Song \u2022 ${item.artist}" else "Song"
                SearchTab.ALBUMS -> if (!item.artist.isNullOrBlank()) "Album \u2022 ${item.artist}" else "Album"
                SearchTab.PLAYLISTS -> item.subtitle.orEmpty().ifBlank { "Playlist" }
                SearchTab.ARTISTS -> "Artist"
                SearchTab.USERS -> listOfNotNull(item.artist, item.listeners?.let { "$it scrobbles" }).joinToString(" \u2022 ")
                SearchTab.VIDEOS -> listOfNotNull(item.artist, item.subtitle).joinToString(" \u2022 ")
            }
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (tab == SearchTab.USERS) {
            IconButton(onClick = { openLastFm("/+addfriend") }) {
                Icon(Icons.Filled.PersonAdd, contentDescription = "Follow ${item.name} on Last.fm")
            }
            IconButton(onClick = { openLastFm("/+removefriend") }) {
                Icon(Icons.Filled.PersonRemove, contentDescription = "Unfollow ${item.name} on Last.fm")
            }
        } else if (tab != SearchTab.PLAYLISTS && tab != SearchTab.VIDEOS) {
            OverflowMenuButton(onClick = onMenu)
        }
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f),
            thickness = 0.5.dp,
            modifier = Modifier.padding(start = 76.dp, end = 18.dp),
        )
    }
}

/**
 * FIXED: High-contrast Apple Music filter pills (selected pill has vibrant fill + crisp text).
 */
@Composable
private fun GenreGrid(onGenre: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tones = listOf(colors.primary, colors.tertiary, colors.secondary, colors.error)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (width >= 490) 3 else if (width >= 268) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EXPLORE_GENRES.chunked(columns).forEachIndexed { row, genres ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    genres.forEachIndexed { index, genre ->
                        val accent = tones[(row * columns + index) % tones.size]
                        Surface(
                            onClick = { onGenre(genre) },
                            modifier = Modifier.weight(1f),
                            shape = SearchGenreChipShape,
                            color = colors.surfaceContainer,
                        ) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 66.dp)
                                    .drawWithCache {
                                        val center = androidx.compose.ui.geometry.Offset(size.width, size.height * 0.78f)
                                        val radius = size.height * 0.75f
                                        onDrawBehind {
                                            drawRect(accent.copy(alpha = 0.10f))
                                            drawCircle(accent.copy(alpha = 0.14f), radius, center)
                                            repeat(3) { ring ->
                                                drawCircle(
                                                    accent.copy(alpha = 0.24f), radius * (0.5f + ring * 0.15f), center,
                                                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                                                )
                                            }
                                            drawCircle(accent.copy(alpha = 0.55f), radius * 0.3f, center)
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(genre, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    repeat(columns - genres.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun SearchFilterPills(
    tabs: List<Pair<SearchTab, String>>,
    selectedTab: SearchTab,
    onTabSelected: (SearchTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (tab, label) ->
            MediaFilterChip(label, selectedTab == tab) { onTabSelected(tab) }
        }
    }
}

@Composable
private fun BottomSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    tab: SearchTab,
    backdrop: Backdrop? = null,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val barShape = SearchBarShape
    var isFocused by remember { mutableStateOf(false) }
    val focusScale by animateFloatAsState(
        targetValue = if (isFocused) 1.012f else 1f,
        animationSpec = ExpressiveMotion.appleTactileSpring(),
        label = "searchBarFocusScale",
    )
    val accentStrength by animateFloatAsState(
        targetValue = when {
            query.isNotEmpty() -> 1f
            isFocused -> 0.58f
            else -> 0f
        },
        animationSpec = tween(180),
        label = "searchBarAccent",
    )
    val resolvedAccentTint = if (accentStrength > 0.02f) {
        MaterialTheme.colorScheme.primary.copy(alpha = accentStrength)
    } else {
        Color.Unspecified
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = focusScale
                scaleY = focusScale
            }
            .height(54.dp)
            .then(
                if (backdrop != null) {
                    Modifier.liquidGlassChrome(
                        shape = barShape,
                        preset = LiquidGlassPreset.BottomNavigation,
                        backdrop = backdrop,
                        accentTint = resolvedAccentTint,
                    )
                } else {
                    Modifier.liquidGlassSurface(
                        shape = barShape,
                        borderWidth = 0.9.dp,
                        accentTint = resolvedAccentTint,
                        alphaScale = 1.25f,
                    )
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = "Search",
                tint = if (query.isNotEmpty() || isFocused) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                },
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = when (tab) {
                            SearchTab.USERS -> "Search Last.fm users\u2026"
                            SearchTab.VIDEOS -> "Search creator videos\u2026"
                            else -> "Songs, artists, albums\u2026"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            focusManager.clearFocus()
                            onSearch()
                        },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { isFocused = it.isFocused },
                )
            }
            AnimatedVisibility(
                visible = query.isNotEmpty(),
                enter = fadeIn(tween(150)) + scaleIn(
                    initialScale = 0.78f,
                    animationSpec = ExpressiveMotion.appleTactileSpring(),
                ),
                exit = fadeOut(tween(110)) + scaleOut(
                    targetScale = 0.78f,
                    animationSpec = tween(110),
                ),
            ) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        Icons.Filled.Clear,
                        contentDescription = "Clear search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

internal fun filterAutocompleteSuggestions(
    suggestions: List<String>,
    matchingRecent: List<String>,
): List<String> {
    if (matchingRecent.isEmpty()) return suggestions
    val recentSet = matchingRecent.toHashSet()
    return suggestions.filter { it !in recentSet }
}
