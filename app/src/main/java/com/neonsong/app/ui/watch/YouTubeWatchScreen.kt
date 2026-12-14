package com.neonsong.app.ui.watch

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.neonsong.app.R
import com.neonsong.app.ui.common.ExpressiveMotion
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.neonsong.app.data.watch.WatchCategory
import com.neonsong.app.data.watch.WatchChannelSummary
import com.neonsong.app.data.watch.WatchHomeMode
import com.neonsong.app.data.watch.WatchPlaylistSummary
import com.neonsong.app.data.watch.WatchSearchEntity
import com.neonsong.app.data.watch.WatchSearchFilter
import com.neonsong.app.data.watch.WatchUrlAndTimeUtils
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.ui.common.MediaFilterChip
import com.neonsong.app.ui.common.MediaLoadingRows
import com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator
import com.neonsong.app.ui.common.HeaderShape
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.liquidHeaderEntrance
import com.neonsong.app.ui.common.safeHorizontalContentPadding
import com.neonsong.app.ui.theme.LiquidGlassButton
import com.neonsong.app.ui.theme.LiquidGlassChip
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.LocalBottomChromePadding
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.ui.theme.rememberLayerBackdrop
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.ui.theme.GlassTonalActionButton as FilledTonalButton

private val WatchCardShape = SquircleShape(20.dp)
private val WatchThumbShape = SquircleShape(14.dp)

/**
 * Isolated General YouTube Watch Hub inside Neon Song:
 * Supports Personal For You feed, Subscriptions feed & channel bubbles, Library (Watch Later,
 * Liked Videos, History, Playlists), Category Explore, and Mixed Search (Videos, Channels, Playlists, Live).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeWatchScreen(
    onOpenVideo: (videoId: String, title: String?, channel: String?, thumbnailUrl: String?) -> Unit,
    onOpenShort: (videoId: String, title: String?, channel: String?, thumbnailUrl: String?) -> Unit = onOpenVideo,
    onOpenChannel: (channelIdOrUrl: String, name: String, avatarUrl: String?) -> Unit = { _, _, _ -> },
    onOpenPlaylist: (playlistId: String, title: String?) -> Unit = { _, _ -> },
    onOpenYouTubeLogin: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    isVisible: Boolean = true,
    viewModel: YouTubeWatchViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(state.isSearchMode, isVisible) {
        if (isVisible && state.isSearchMode) searchFocus.requestFocus()
    }
    val focusManager = LocalFocusManager.current
    androidx.activity.compose.BackHandler(enabled = isVisible && state.isSearchMode) {
        focusManager.clearFocus()
        viewModel.setSearchMode(false)
    }
    val density = LocalDensity.current

    val watchBackdrop = rememberLayerBackdrop { drawContent() }
    val isGlass = isLiquidGlassBackdropSupported()
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    val headerTopPadding = remember(headerHeightPx, density) {
        if (headerHeightPx > 0f) with(density) { headerHeightPx.toDp() } else 148.dp
    }
    val bottomPadding = LocalBottomChromePadding.current

    LaunchedEffect(isVisible) {
        viewModel.setTabVisible(isVisible)
        if (isVisible) viewModel.onVisible()
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { viewModel.setTabVisible(false) }
    }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage
        if (!msg.isNullOrBlank()) {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    fun openWatchItem(item: WatchVideoItem, contextList: List<WatchVideoItem>? = null) {
        viewModel.prepareSinglePlay(item, contextList)
        if (item.isShort) {
            onOpenShort(item.videoId, item.title, item.channelName, item.thumbnailUrl)
        } else {
            onOpenVideo(item.videoId, item.title, item.channelName, item.thumbnailUrl)
        }
    }

    fun navigateDirectLink(target: WatchDirectLinkTarget) {
        when (target) {
            is WatchDirectLinkTarget.Video -> {
                if (target.isShort) onOpenShort(target.videoId, null, null, null)
                else onOpenVideo(target.videoId, null, null, null)
            }
            is WatchDirectLinkTarget.Channel -> onOpenChannel(target.channelTarget, target.channelTarget, null)
            is WatchDirectLinkTarget.Playlist -> onOpenPlaylist(target.playlistId, null)
        }
    }

    // Move just the current content. Keep the header, scroll state and video callbacks in place.
    val showingPlaceholder = state.isFeedLoading && state.feedItems.isEmpty() && !state.isSearchMode
    val entrance = remember { Animatable(1f) }
    LaunchedEffect(state.isSearchMode, state.homeMode, state.selectedCategory, state.homeContentFilter,
        state.searchFilter, showingPlaceholder) {
        if (!showingPlaceholder) {
            entrance.snapTo(0f)
            entrance.animateTo(1f, tween(210, easing = ExpressiveMotion.AppleEaseOut))
        }
    }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = {
                if (state.isSearchMode && state.searchQuery.isNotBlank()) {
                    viewModel.executeSearchOrDirectLink()?.let(::navigateDirectLink)
                } else {
                    viewModel.refreshFeed()
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .liquidGlassSource(if (isGlass) watchBackdrop else null)
                .graphicsLayer {
                    val remaining = 1f - entrance.value
                    translationY = remaining * 8.dp.toPx()
                    alpha = 1f - remaining * 0.22f
                },
        ) {
            if (state.isSearchMode) {
                WatchSearchContent(
                    state = state,
                    topPadding = headerTopPadding + 10.dp,
                    bottomPadding = bottomPadding,
                    onSelectSuggestion = { sugg ->
                        focusManager.clearFocus()
                        viewModel.executeSearchOrDirectLink(sugg)?.let(::navigateDirectLink)
                    },
                    onRemoveRecent = viewModel::removeRecentSearch,
                    onClearRecent = viewModel::clearRecentSearches,
                    onRetrySearch = {
                        viewModel.executeSearchOrDirectLink()?.let(::navigateDirectLink)
                    },
                    onLoadMore = viewModel::loadMoreSearchResults,
                    onOpenVideo = { item, allVids -> openWatchItem(item, allVids) },
                    onOpenChannel = onOpenChannel,
                    onOpenPlaylist = onOpenPlaylist,
                    onWatchNext = viewModel::watchNext,
                    onSaveWatchLater = viewModel::saveToWatchLater,
                    onTogglePostLike = viewModel::togglePostLike,
                    onVotePostPoll = viewModel::votePostPoll,
                )
            } else {
                WatchHubFeedContent(
                    state = state,
                    topPadding = headerTopPadding + 10.dp,
                    bottomPadding = bottomPadding,
                    onRetry = viewModel::refreshFeed,
                    onLoadMore = viewModel::loadMoreFeed,
                    onOpenSearch = { viewModel.setSearchMode(true) },
                    onOpenYouTubeLogin = onOpenYouTubeLogin,
                    onOpenVideo = { item, contextList -> openWatchItem(item, contextList) },
                    onOpenChannel = onOpenChannel,
                    onOpenPlaylist = onOpenPlaylist,
                    onWatchNext = viewModel::watchNext,
                    onSaveWatchLater = viewModel::saveToWatchLater,
                    onClearHistory = viewModel::clearWatchHistory,
                    onSelectCategory = viewModel::selectCategory,
                    onSelectMode = viewModel::selectHomeMode,
                    onSelectContentFilter = viewModel::selectHomeContentFilter,
                    onTogglePostLike = viewModel::togglePostLike,
                    onVotePostPoll = viewModel::votePostPoll,
                )
            }
        }

        // Floating Liquid Glass Watch Header
        Surface(
            shape = HeaderShape,
            color = Color.Transparent,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .adaptiveContentWidth(maxWidth = 920.dp)
                .align(Alignment.TopCenter)
                .zIndex(2f)
                .liquidHeaderEntrance()
                .onSizeChanged { headerHeightPx = it.height.toFloat() }
                .then(
                    if (isGlass) {
                        Modifier.liquidGlassChrome(
                            shape = HeaderShape,
                            enabled = true,
                            preset = LiquidGlassPreset.Header,
                            backdrop = watchBackdrop,
                        )
                    } else {
                        Modifier.liquidGlassSurface(
                            shape = HeaderShape,
                            borderWidth = 0.9.dp,
                            alphaScale = 1.35f,
                        )
                    },
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    )
                    .padding(top = 6.dp, bottom = 12.dp),
            ) {
                if (state.isSearchMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LiquidGlassIconButton(
                            onClick = {
                                focusManager.clearFocus()
                                viewModel.setSearchMode(false)
                            },
                            modifier = Modifier.size(48.dp),
                            contentDescription = "Close video search",
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(20.dp))
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 52.dp)
                                .liquidGlassSurface(
                                    shape = RoundedCornerShape(21.dp),
                                    borderWidth = 0.85.dp,
                                    alphaScale = 1.1f,
                                )
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BasicTextField(
                                    value = state.searchQuery,
                                    onValueChange = viewModel::setSearchQuery,
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(
                                        onSearch = {
                                            focusManager.clearFocus()
                                            viewModel.executeSearchOrDirectLink()?.let(::navigateDirectLink)
                                        },
                                    ),
                                    modifier = Modifier.weight(1f).focusRequester(searchFocus),
                                    decorationBox = { inner ->
                                        if (state.searchQuery.isEmpty()) {
                                            Text(
                                                text = "Search videos, channels, playlists or link",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        inner()
                                    },
                                )
                                if (state.searchQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = { viewModel.setSearchQuery("") },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(Icons.Filled.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WatchSearchFilter.entries.forEach { filter ->
                            val selected = state.searchFilter == filter
                            LiquidGlassChip(
                                selected = selected,
                                onClick = { viewModel.setSearchFilter(filter) },
                                shape = CircleShape,
                                label = {
                                    Text(
                                        text = filter.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    )
                                },
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onBack != null) {
                            LiquidGlassIconButton(
                                onClick = onBack,
                                modifier = Modifier.size(48.dp),
                                contentDescription = "Back",
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.nav_watch),
                                    style = MaterialTheme.typography.headlineLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Surface(
                                    modifier = Modifier.weight(1f, fill = false),
                                    onClick = {
                                        if (state.isAccountConnected) {
                                            viewModel.selectHomeMode(WatchHomeMode.LIBRARY)
                                        } else {
                                            onOpenYouTubeLogin()
                                        }
                                    },
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.padding(
                                            start = if (!state.accountAvatarUrl.isNullOrBlank()) 4.dp else 9.dp,
                                            end = 9.dp,
                                            top = 3.dp,
                                            bottom = 3.dp,
                                        ),
                                    ) {
                                        if (state.isAccountConnected && !state.accountAvatarUrl.isNullOrBlank()) {
                                            ChannelAvatarThumb(
                                                url = state.accountAvatarUrl,
                                                name = state.accountName.ifBlank { "Account" },
                                                size = 18.dp,
                                            )
                                        }
                                        Text(
                                            text = if (state.isAccountConnected) state.accountName.ifBlank { "Account" } else "Sign in",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        LiquidGlassIconButton(
                            onClick = { viewModel.setSearchMode(true) },
                            modifier = Modifier.size(48.dp),
                            shape = CircleShape,
                            contentDescription = "Search creators and videos",
                        ) {
                            Icon(Icons.Filled.Search, contentDescription = "Search videos", modifier = Modifier.size(20.dp))
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // Keep navigation separate from the Explore category list.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val primaryModes = if (state.isAccountConnected) {
                            listOf(
                                WatchHomeMode.FOR_YOU,
                                WatchHomeMode.SUBSCRIPTIONS,
                                WatchHomeMode.SHORTS,
                                WatchHomeMode.LIBRARY,
                            )
                        } else {
                            listOf(WatchHomeMode.SHORTS, WatchHomeMode.LIBRARY)
                        }
                        (primaryModes + WatchHomeMode.EXPLORE).forEach { mode ->
                            MediaFilterChip(mode.label, state.homeMode == mode) { viewModel.selectHomeMode(mode) }
                        }
                    }
                    if (state.homeMode == WatchHomeMode.EXPLORE) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            WatchCategory.entries.forEach { category ->
                                WatchCategoryTab(category.label, state.selectedCategory == category) {
                                    viewModel.selectCategory(category)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun WatchCategoryTab(label: String, selected: Boolean, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val line = animateFloatAsState(if (selected) 1f else 0f, tween(ExpressiveMotion.Quick), label = "Watch category")
    Box(
        Modifier.clip(CircleShape).selectable(selected, role = Role.Tab, onClick = onSelect)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp)
            .drawBehind {
                val halfWidth = size.width * 0.4f * line.value
                val y = size.height - 5.dp.toPx()
                if (halfWidth > 0f) drawLine(colors.primary,
                    Offset(center.x - halfWidth, y), Offset(center.x + halfWidth, y),
                    strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            color = if (selected) colors.primary else colors.onSurfaceVariant)
    }
}

@Composable
private fun WatchHubFeedContent(
    state: YouTubeWatchUiState,
    topPadding: Dp,
    bottomPadding: Dp,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenYouTubeLogin: () -> Unit,
    onOpenVideo: (WatchVideoItem, List<WatchVideoItem>) -> Unit,
    onOpenChannel: (String, String, String?) -> Unit,
    onOpenPlaylist: (String, String?) -> Unit,
    onWatchNext: (WatchVideoItem) -> Unit,
    onSaveWatchLater: (WatchVideoItem) -> Unit,
    onClearHistory: () -> Unit,
    onSelectCategory: (WatchCategory) -> Unit,
    onSelectMode: (WatchHomeMode) -> Unit,
    onSelectContentFilter: (WatchFeedContentFilter) -> Unit,
    onTogglePostLike: (String) -> Unit,
    onVotePostPoll: (String, Int) -> Unit,
) {
    if (state.isFeedLoading && state.feedItems.isEmpty() && state.homeMode != WatchHomeMode.LIBRARY) {
        MediaLoadingRows(
            label = "Loading ${state.homeMode.label}…",
            modifier = Modifier.adaptiveContentWidth(maxWidth = 920.dp)
                .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomPadding),
            video = true,
        )
        return
    }

    if (state.homeMode == WatchHomeMode.LIBRARY) {
        WatchLibraryTabContent(
            state = state,
            topPadding = topPadding,
            bottomPadding = bottomPadding,
            onOpenYouTubeLogin = onOpenYouTubeLogin,
            onOpenVideo = onOpenVideo,
            onOpenChannel = onOpenChannel,
            onOpenPlaylist = onOpenPlaylist,
            onWatchNext = onWatchNext,
            onSaveWatchLater = onSaveWatchLater,
            onClearHistory = onClearHistory,
            onExploreTrending = { onSelectCategory(WatchCategory.TRENDING) },
        )
        return
    }

    if (state.feedError != null && state.feedItems.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPadding, bottom = bottomPadding)
                .padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.OndemandVideo, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
                Text(state.feedError, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(onClick = onRetry) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Retry")
                    }
                    FilledTonalButton(onClick = onOpenSearch) {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Search Creators")
                    }
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .adaptiveContentWidth(maxWidth = 920.dp)
            .safeHorizontalContentPadding(),
        contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding, start = 16.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Connect Account CTA when guest
        if (!state.isAccountConnected) {
            item(key = "connect_yt_banner") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            shape = WatchCardShape,
                            accentTint = MaterialTheme.colorScheme.primary,
                            alphaScale = 1.15f,
                            interactive = true,
                            onClick = onOpenYouTubeLogin,
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Filled.AccountCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                    Text(
                        stringResource(R.string.watch_feed_guest),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp))
                }
            }
        }

        // Resume unfinished videos from local history in either discovery feed.
        val unfinished = state.continueWatching.filter { video ->
            val position = state.resumePositions[video.videoId] ?: 0L
            !video.isLive && !video.isShort && canResumeWatch(position, (video.durationSeconds ?: 0) * 1000L)
        }
        if ((state.homeMode == WatchHomeMode.FOR_YOU || state.homeMode == WatchHomeMode.EXPLORE) && unfinished.isNotEmpty()) {
            item(key = "continue_watching_hdr") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Continue Watching", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { onSelectMode(WatchHomeMode.LIBRARY) }) {
                        Text("History", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            item(key = "continue_watching_row") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(unfinished.take(8), key = { "cw_${it.videoId}" }) { cw ->
                        val savedPos = state.resumePositions[cw.videoId] ?: 0L
                        val durMs = (cw.durationSeconds ?: 0) * 1000L
                        val frac = if (savedPos > 0L && durMs > 0L) (savedPos.toFloat() / durMs.toFloat()).coerceIn(0f, 1f) else 0f
                        WatchContinueCard(
                            item = cw,
                            progressFraction = frac,
                            resumePositionMs = savedPos,
                            onClick = { onOpenVideo(cw, unfinished) },
                        )
                    }
                }
            }
        }

        // Subscribed Channels Horizontal Strip
        if (state.homeMode == WatchHomeMode.SUBSCRIPTIONS && state.subscribedChannels.isNotEmpty()) {
            item(key = "sub_channels_bar") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    items(state.subscribedChannels, key = { "sub_${it.channelId}" }) { ch ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .width(66.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onOpenChannel(ch.channelId, ch.name, ch.avatarUrl) }
                                .padding(vertical = 4.dp),
                        ) {
                            ChannelAvatarThumb(url = ch.avatarUrl, name = ch.name, size = 50.dp)
                            Text(
                                text = ch.name,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        val showFeedContentFilters = (state.homeMode == WatchHomeMode.FOR_YOU || state.homeMode == WatchHomeMode.SUBSCRIPTIONS) &&
            state.feedPosts.isNotEmpty()
        if (showFeedContentFilters) {
            item(key = "watch_feed_content_filters") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                ) {
                    WatchFeedContentFilter.entries.forEach { filter ->
                        val selected = state.homeContentFilter == filter
                        val suffix = if (filter == WatchFeedContentFilter.POSTS) " (${state.feedPosts.size})" else ""
                        MediaFilterChip("${filter.label}$suffix", selected) { onSelectContentFilter(filter) }
                    }
                }
            }
        }

        if (state.feedItems.isEmpty() && state.feedPosts.isEmpty() && state.homeMode == WatchHomeMode.SUBSCRIPTIONS) {
            item(key = "subs_empty") {
                Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "No recent subscription videos yet. Tap any creator above or search channels!",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (state.homeMode == WatchHomeMode.SHORTS) {
            val rows = state.feedItems.chunked(2)
            items(rows.size, key = { idx -> "watch_shorts_row_${rows[idx].first().videoId}" }) { rowIdx ->
                val pair = rows[rowIdx]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { shortItem ->
                        ChannelShortTile(
                            item = shortItem.copy(isShort = true),
                            onClick = { onOpenVideo(shortItem.copy(isShort = true), state.feedItems) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else if (showFeedContentFilters && state.homeContentFilter == WatchFeedContentFilter.POSTS) {
            items(state.feedPosts, key = { "post_only_${it.postId}" }) { post ->
                WatchCommunityPostCard(
                    post = post,
                    isLiked = post.postId in state.likedPostIds,
                    votedChoiceIndex = state.votedPollChoices[post.postId],
                    onToggleLike = { onTogglePostLike(post.postId) },
                    onVoteChoice = { idx -> onVotePostPoll(post.postId, idx) },
                    onOpenChannel = { target, name, avatar -> onOpenChannel(target, name, avatar) },
                    onOpenVideo = { vid -> onOpenVideo(vid, listOf(vid)) },
                )
            }
        } else {
            val includePosts = showFeedContentFilters && state.homeContentFilter == WatchFeedContentFilter.ALL
            val postsList = if (includePosts) state.feedPosts else emptyList()
            state.feedItems.forEachIndexed { index, item ->
                val frac = item.resumeFraction(state.resumePositions)
                item(key = "watch_${state.homeMode.name}_${item.videoId}", contentType = "video") {
                    WatchVideoCard(
                        item = item,
                        resumeFraction = frac,
                        onClick = { onOpenVideo(item, state.feedItems) },
                        onOpenChannel = item.channelId?.let { chId -> { onOpenChannel(chId, item.channelName, item.channelAvatarUrl) } },
                        onWatchNext = { onWatchNext(item) },
                        onSaveWatchLater = { onSaveWatchLater(item) },
                    )
                }
                // Interleave creator Community Posts every 3 videos just like YouTube Mobile feed
                if (postsList.isNotEmpty() && (index + 1) % 3 == 0) {
                    val postIdx = index / 3
                    if (postIdx in postsList.indices) {
                        val post = postsList[postIdx]
                        item(key = "feed_post_${state.homeMode.name}_${post.postId}") {
                            WatchCommunityPostCard(
                                post = post,
                                isLiked = post.postId in state.likedPostIds,
                                votedChoiceIndex = state.votedPollChoices[post.postId],
                                onToggleLike = { onTogglePostLike(post.postId) },
                                onVoteChoice = { idx -> onVotePostPoll(post.postId, idx) },
                                onOpenChannel = { target, name, avatar -> onOpenChannel(target, name, avatar) },
                                onOpenVideo = { vid -> onOpenVideo(vid, listOf(vid)) },
                            )
                        }
                    }
                }
            }
            if (postsList.isNotEmpty() && state.feedItems.size < 3) {
                items(postsList.take(3), key = { "feed_post_tail_${state.homeMode.name}_${it.postId}" }) { post ->
                    WatchCommunityPostCard(
                        post = post,
                        isLiked = post.postId in state.likedPostIds,
                        votedChoiceIndex = state.votedPollChoices[post.postId],
                        onToggleLike = { onTogglePostLike(post.postId) },
                        onVoteChoice = { idx -> onVotePostPoll(post.postId, idx) },
                        onOpenChannel = { target, name, avatar -> onOpenChannel(target, name, avatar) },
                        onOpenVideo = { vid -> onOpenVideo(vid, listOf(vid)) },
                    )
                }
            }
        }

        if (state.feedContinuation != null) {
            item(key = "feed_load_more") {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    if (state.isLoadingMoreFeed) {
                        ExpressiveInlineLoadingIndicator(size = 28.dp)
                    } else {
                        FilledTonalButton(onClick = onLoadMore) {
                            Text("Load More Videos")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchLibraryTabContent(
    state: YouTubeWatchUiState,
    topPadding: Dp,
    bottomPadding: Dp,
    onOpenYouTubeLogin: () -> Unit,
    onOpenVideo: (WatchVideoItem, List<WatchVideoItem>) -> Unit,
    onOpenChannel: (String, String, String?) -> Unit,
    onOpenPlaylist: (String, String?) -> Unit,
    onWatchNext: (WatchVideoItem) -> Unit,
    onSaveWatchLater: (WatchVideoItem) -> Unit,
    onClearHistory: () -> Unit,
    onExploreTrending: () -> Unit,
) {
    val lib = state.libraryData
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .adaptiveContentWidth(maxWidth = 920.dp)
            .safeHorizontalContentPadding(),
        contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding, start = 16.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!state.isAccountConnected) {
            item(key = "lib_connect") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(shape = WatchCardShape, interactive = true, onClick = onOpenYouTubeLogin)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Filled.AccountCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Sign in to sync YouTube Playlists & Watch Later", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("Currently showing your local Watch bookmarks & history", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    LiquidGlassButton(onClick = onOpenYouTubeLogin) { Text("Connect") }
                }
            }
        }

        // Quick Collection Bento Grid (2x2 so labels never clip or ellipsize)
        item(key = "lib_quick_cards") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LibraryQuickCard(
                        title = "Watch Later",
                        subtitle = lib.watchLaterCountText ?: "Saved queue",
                        icon = Icons.Filled.WatchLater,
                        onClick = { onOpenPlaylist("WL", "Watch Later") },
                        modifier = Modifier.weight(1f),
                    )
                    LibraryQuickCard(
                        title = "Liked Videos",
                        subtitle = lib.likedVideosCountText ?: "Your likes",
                        icon = Icons.Filled.ThumbUp,
                        onClick = { onOpenPlaylist("LL", "Liked Videos") },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LibraryQuickCard(
                        title = "History",
                        subtitle = if (lib.historyVideos.isNotEmpty()) "${lib.historyVideos.size} recent videos" else "Recently watched",
                        icon = Icons.Filled.History,
                        onClick = { onOpenPlaylist("FEhistory", "Watch History") },
                        modifier = Modifier.weight(1f),
                    )
                    val activeQ = state.activeQueueState
                    val hasQ = activeQ.currentItem != null
                    LibraryQuickCard(
                        title = if (hasQ) "Active Queue" else "Explore Feed",
                        subtitle = if (hasQ) "${activeQ.items.size} queued • Resume" else "Trending videos",
                        icon = if (hasQ) Icons.AutoMirrored.Filled.PlaylistPlay else Icons.Filled.Explore,
                        onClick = {
                            val cur = activeQ.currentItem
                            if (cur != null) {
                                onOpenVideo(cur, activeQ.items)
                            } else {
                                onExploreTrending()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Followed / Subscribed Channels
        if (lib.followedChannels.isNotEmpty()) {
            item(key = "lib_channels_hdr") {
                Text("Followed Creators", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            item(key = "lib_channels_row") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(lib.followedChannels, key = { "lib_ch_${it.channelId}" }) { ch ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .width(72.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onOpenChannel(ch.channelId, ch.name, ch.avatarUrl) }
                                .padding(4.dp),
                        ) {
                            ChannelAvatarThumb(url = ch.avatarUrl, name = ch.name, size = 54.dp)
                            Text(ch.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Playlists Section
        if (lib.playlists.isNotEmpty()) {
            item(key = "lib_playlists_hdr") {
                Text("Playlists", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            items(lib.playlists, key = { "lib_pl_${it.playlistId}" }) { pl ->
                WatchPlaylistCard(
                    playlist = pl,
                    onClick = { onOpenPlaylist(pl.playlistId, pl.title) },
                )
            }
        }

        // Recently Watched Videos
        if (lib.historyVideos.isNotEmpty()) {
            item(key = "lib_history_hdr") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Recently Watched", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onClearHistory) {
                        Text("Clear local", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            items(lib.historyVideos, key = { "lib_hist_${it.videoId}" }) { vid ->
                WatchVideoCard(
                    item = vid,
                    onClick = { onOpenVideo(vid, lib.historyVideos) },
                    onOpenChannel = vid.channelId?.let { chId -> { onOpenChannel(chId, vid.channelName, vid.channelAvatarUrl) } },
                    onWatchNext = { onWatchNext(vid) },
                    onSaveWatchLater = { onSaveWatchLater(vid) },
                )
            }
        }
    }
}

@Composable
private fun LibraryQuickCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .liquidGlassSurface(shape = SquircleShape(18.dp), borderWidth = 0.75.dp, interactive = true, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = title, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun WatchContinueCard(
    item: WatchVideoItem,
    progressFraction: Float,
    resumePositionMs: Long,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .width(208.dp)
            .liquidGlassSurface(shape = SquircleShape(16.dp), borderWidth = 0.65.dp, interactive = true, onClick = onClick)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black.copy(alpha = 0.35f)),
        ) {
            AsyncImage(
                model = remember(item.thumbnailUrl) {
                    ImageRequest.Builder(context).data(item.thumbnailUrl).crossfade(true).build()
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Row(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f))))
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Text(
                    text = androidx.compose.ui.res.stringResource(com.neonsong.app.R.string.watch_resume_at, WatchUrlAndTimeUtils.formatDurationMs(resumePositionMs)),
                    style = MaterialTheme.typography.labelMedium, color = Color.White,
                )
            }
            if (progressFraction > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.25f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressFraction)
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
        Text(
            text = item.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.channelName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WatchSearchContent(
    state: YouTubeWatchUiState,
    topPadding: Dp,
    bottomPadding: Dp,
    onSelectSuggestion: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onRetrySearch: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenVideo: (WatchVideoItem, List<WatchVideoItem>) -> Unit,
    onOpenChannel: (String, String, String?) -> Unit,
    onOpenPlaylist: (String, String?) -> Unit,
    onWatchNext: (WatchVideoItem) -> Unit,
    onSaveWatchLater: (WatchVideoItem) -> Unit,
    onTogglePostLike: (String) -> Unit,
    onVotePostPoll: (String, Int) -> Unit,
) {
    val hasDirectUrl = remember(state.searchQuery) {
        WatchUrlAndTimeUtils.parseYouTubeVideoLink(state.searchQuery) != null ||
            WatchUrlAndTimeUtils.parseYouTubePlaylistId(state.searchQuery) != null ||
            WatchUrlAndTimeUtils.parseYouTubeChannelTarget(state.searchQuery) != null
    }
    val allSearchVideos = remember(state.searchEntities) {
        state.searchEntities.mapNotNull { (it as? WatchSearchEntity.Video)?.item }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .adaptiveContentWidth(maxWidth = 920.dp)
            .safeHorizontalContentPadding(),
        contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding, start = 16.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (hasDirectUrl) {
            item(key = "direct_url_card") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            shape = WatchCardShape,
                            accentTint = MaterialTheme.colorScheme.primary,
                            alphaScale = 1.25f,
                            interactive = true,
                            onClick = onRetrySearch,
                        )
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Filled.SmartDisplay, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Open YouTube Link Directly", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Opens Video, Creator Channel or Playlist in Watch Mode", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Open", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        if (state.suggestions.isNotEmpty() && !hasDirectUrl) {
            item(key = "watch_suggestions") {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.suggestions.forEach { suggestion ->
                        LiquidGlassChip(
                            selected = false,
                            onClick = { onSelectSuggestion(suggestion) },
                            shape = CircleShape,
                            label = { Text(suggestion, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
            }
        }

        if (state.searchQuery.isBlank()) {
            if (state.recentSearches.isNotEmpty()) {
                item(key = "recent_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Recent Video Searches", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = onClearRecent) {
                            Text("Clear", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                items(state.recentSearches, key = { "w_hist_$it" }) { recent ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectSuggestion(recent) }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.History, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(recent, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { onRemoveRecent(recent) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            } else {
                item(key = "search_empty_prompt") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "Search videos, channels or playlists, or paste a YouTube link",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else if (state.isSearching && state.searchEntities.isEmpty()) {
            item(key = "search_loading") {
                MediaLoadingRows(label = "Searching for “${state.searchQuery}”", video = true)
            }
        } else if (state.searchError != null && state.searchEntities.isEmpty()) {
            item(key = "search_error") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(state.searchError, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FilledTonalButton(onClick = onRetrySearch) { Text("Try Again") }
                }
            }
        } else {
            items(state.searchEntities, key = { it.stableKey }, contentType = { it.javaClass }) { entity ->
                when (entity) {
                    is WatchSearchEntity.Video -> WatchVideoCard(
                        item = entity.item,
                        resumeFraction = entity.item.resumeFraction(state.resumePositions),
                        onClick = { onOpenVideo(entity.item, allSearchVideos) },
                        onOpenChannel = entity.item.channelId?.let { chId -> { onOpenChannel(chId, entity.item.channelName, entity.item.channelAvatarUrl) } },
                        onWatchNext = { onWatchNext(entity.item) },
                        onSaveWatchLater = { onSaveWatchLater(entity.item) },
                    )
                    is WatchSearchEntity.Channel -> WatchChannelCard(
                        channel = entity.item,
                        onClick = { onOpenChannel(entity.item.channelId, entity.item.name, entity.item.avatarUrl) },
                    )
                    is WatchSearchEntity.Playlist -> WatchPlaylistCard(
                        playlist = entity.item,
                        onClick = { onOpenPlaylist(entity.item.playlistId, entity.item.title) },
                    )
                    is WatchSearchEntity.Post -> WatchCommunityPostCard(
                        post = entity.item,
                        isLiked = entity.item.postId in state.likedPostIds,
                        votedChoiceIndex = state.votedPollChoices[entity.item.postId],
                        onToggleLike = { onTogglePostLike(entity.item.postId) },
                        onVoteChoice = { idx -> onVotePostPoll(entity.item.postId, idx) },
                        onOpenChannel = { target, name, avatar -> onOpenChannel(target, name, avatar) },
                        onOpenVideo = { vid -> onOpenVideo(vid, listOf(vid)) },
                    )
                }
            }
            if (state.searchContinuation != null) {
                item(key = "load_more") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        if (state.isLoadingMoreSearch) {
                            ExpressiveInlineLoadingIndicator(size = 28.dp)
                        } else {
                            FilledTonalButton(onClick = onLoadMore) { Text("Load More Results") }
                        }
                    }
                }
            }
        }
    }
}

internal fun WatchVideoItem.resumeFraction(positions: Map<String, Long>): Float {
    val position = positions[videoId] ?: return 0f
    val duration = (durationSeconds ?: return 0f) * 1000L
    if (isLive || isShort || duration <= 0L || !canResumeWatch(position, duration)) return 0f
    return (position.toFloat() / duration).coerceIn(0f, 1f)
}

@Composable
internal fun WatchVideoCard(
    item: WatchVideoItem,
    onClick: () -> Unit,
    onOpenChannel: (() -> Unit)? = null,
    onWatchNext: (() -> Unit)? = null,
    onSaveWatchLater: (() -> Unit)? = null,
    resumeFraction: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = WatchCardShape,
                borderWidth = 0.65.dp,
                alphaScale = 0.92f,
                interactive = true,
                onClick = onClick,
            ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            AsyncImage(
                model = remember(item.thumbnailUrl) {
                    ImageRequest.Builder(context).data(item.thumbnailUrl).crossfade(true).build()
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )

            val badgeText = when {
                item.isLive -> "LIVE"
                item.isShort -> "SHORT"
                !item.durationText.isNullOrBlank() -> item.durationText
                item.durationSeconds != null && item.durationSeconds > 0 ->
                    WatchUrlAndTimeUtils.formatDurationMs(item.durationSeconds * 1000L)
                else -> null
            }
            if (!badgeText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (item.isLive) Color(0xFFD50000) else Color.Black.copy(alpha = 0.82f),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (resumeFraction > 0f && !item.isLive) {
                Surface(
                    color = Color.Black.copy(alpha = 0.74f),
                    shape = CircleShape,
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                ) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp), tint = Color.White)
                        Text(stringResource(R.string.watch_resume_chip), style = MaterialTheme.typography.labelMedium,
                            color = Color.White, maxLines = 1)
                    }
                }
                val progressColor = MaterialTheme.colorScheme.primary
                Spacer(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).drawBehind {
                    drawRect(Color.White.copy(alpha = 0.28f))
                    drawRect(progressColor, size = size.copy(width = size.width * resumeFraction.coerceIn(0f, 1f)))
                })
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(enabled = onOpenChannel != null) { onOpenChannel?.invoke() },
            ) {
                ChannelAvatarThumb(url = item.channelAvatarUrl, name = item.channelName, size = 48.dp)
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.clickable(enabled = onOpenChannel != null) { onOpenChannel?.invoke() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = item.channelName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.isVerifiedChannel) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = "Verified channel",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                val metaSuffix = listOfNotNull(item.viewCountText, item.publishedTimeText)
                    .filter(String::isNotBlank).joinToString(" • ")
                if (metaSuffix.isNotBlank()) {
                    Text(
                        text = metaSuffix,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (onWatchNext != null || onSaveWatchLater != null || onOpenChannel != null) {
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More options", modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        onWatchNext?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Watch Next") },
                                onClick = {
                                    menuExpanded = false
                                    action()
                                },
                            )
                        }
                        onSaveWatchLater?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Save to Watch Later") },
                                onClick = {
                                    menuExpanded = false
                                    action()
                                },
                            )
                        }
                        onOpenChannel?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Open Channel") },
                                onClick = {
                                    menuExpanded = false
                                    action()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Share Video Link") },
                            leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "https://www.youtube.com/watch?v=${item.videoId}")
                                }
                                runCatching { context.startActivity(Intent.createChooser(sendIntent, "Share video")) }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun WatchChannelCard(
    channel: WatchChannelSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = WatchCardShape,
                borderWidth = 0.7.dp,
                interactive = true,
                onClick = onClick,
            )
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ChannelAvatarThumb(url = channel.avatarUrl, name = channel.name, size = 56.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (channel.isVerified) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = "Verified", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                }
            }
            val meta = listOfNotNull(channel.handle, channel.subscriberCountText, channel.videoCountText).joinToString(" • ")
            if (meta.isNotBlank()) {
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!channel.description.isNullOrBlank()) {
                Text(channel.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
        ) {
            Text(
                text = "Channel",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
internal fun WatchPlaylistCard(
    playlist: WatchPlaylistSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = SquircleShape(18.dp),
                borderWidth = 0.7.dp,
                interactive = true,
                onClick = onClick,
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        var playlistThumbFailed by remember(playlist.thumbnailUrl) { mutableStateOf(false) }
        val plPlaceholderBrush = Brush.linearGradient(
            listOf(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.20f),
            ),
        )
        Box(
            modifier = Modifier
                .size(width = 128.dp, height = 74.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(plPlaceholderBrush),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                modifier = Modifier.size(26.dp),
            )
            if (!playlist.thumbnailUrl.isNullOrBlank() && !playlistThumbFailed) {
                AsyncImage(
                    model = remember(playlist.thumbnailUrl) {
                        ImageRequest.Builder(context).data(playlist.thumbnailUrl).crossfade(true).build()
                    },
                    contentDescription = playlist.title,
                    contentScale = ContentScale.Crop,
                    onError = { playlistThumbFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.78f),
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                    Text(
                        text = playlist.videoCountText ?: playlist.videoCount?.let { "$it videos" } ?: "Playlist",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!playlist.author.isNullOrBlank()) {
                Text(
                    text = playlist.author,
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
internal fun ChannelAvatarThumb(
    url: String?,
    name: String,
    size: Dp,
) {
    val context = LocalContext.current
    var loadFailed by remember(url) { mutableStateOf(false) }
    val showFallback = url.isNullOrBlank() || loadFailed
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (showFallback) {
            Text(
                text = name.trim().take(1).uppercase().ifBlank { "Y" },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        } else {
            AsyncImage(
                model = remember(url) {
                    ImageRequest.Builder(context).data(url).crossfade(true).build()
                },
                contentDescription = name,
                contentScale = ContentScale.Crop,
                onError = { loadFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
