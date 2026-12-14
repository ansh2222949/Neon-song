package com.neonsong.app.ui.watch

import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.profileReveal
import com.neonsong.app.ui.common.profilePhotoFade
import com.neonsong.app.ui.common.profileTitleProgress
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.neonsong.app.data.watch.WatchChannelTabKind
import com.neonsong.app.data.watch.WatchPlaylistSummary
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.ui.common.ExpressiveLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator
import com.neonsong.app.ui.common.HeaderShape
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.safeDrawingBottomPadding
import com.neonsong.app.ui.player.LocalMiniPlayerScrollClearance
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
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.GlassTonalActionButton as FilledTonalButton

private val ChannelHeroScrim = Brush.verticalGradient(
    0.0f to Color.Black.copy(alpha = 0.35f),
    0.5f to Color.Black.copy(alpha = 0.25f),
    0.85f to Color.Black.copy(alpha = 0.85f),
    1.0f to Color.Black.copy(alpha = 0.96f),
)

/**
 * Full Creator / Channel detail screen (YouTube equivalent of [com.neonsong.app.ui.artist.ArtistDetailScreen]),
 * featuring Parallax Banner hero, Avatar, Subscribe sync, Play All / Shuffle, Videos / Shorts / Live / Playlists tabs.
 */
@Composable
fun ChannelDetailScreen(
    channelIdOrUrl: String,
    initialName: String = "",
    initialAvatarUrl: String? = null,
    onBack: () -> Unit,
    onOpenVideo: (WatchVideoItem) -> Unit,
    onOpenShort: (WatchVideoItem) -> Unit = onOpenVideo,
    onOpenPlaylist: (WatchPlaylistSummary) -> Unit,
    viewModel: ChannelDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val backdrop = rememberLayerBackdrop()
    val isGlass = isLiquidGlassBackdropSupported()

    var showFullBio by remember(channelIdOrUrl) { mutableStateOf(false) }

    LaunchedEffect(channelIdOrUrl) {
        viewModel.loadChannel(channelIdOrUrl)
    }

    val successState = state as? ChannelDetailUiState.Success
    LaunchedEffect(successState?.toastMessage) {
        val msg = successState?.toastMessage
        if (!msg.isNullOrBlank()) {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    val density = LocalDensity.current
    val titleStyle = MaterialTheme.typography.headlineSmall
    val titleScale = MaterialTheme.typography.titleMedium.fontSize.value / titleStyle.fontSize.value
    val entrance = remember(channelIdOrUrl) { Animatable(0f) }
    var titleHeight by remember(channelIdOrUrl, density) { mutableIntStateOf(with(density) { titleStyle.lineHeight.roundToPx() }) }
    var infoHeight by remember(channelIdOrUrl, density) { mutableIntStateOf(0) }
    val heroStart = 170.dp
    val avatarSize = 78.dp
    val toolbarCenter = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 34.dp
    val titleTop = with(density) { heroStart.toPx() + (avatarSize.toPx() - infoHeight).coerceAtLeast(0f) / 2f }
    val collapseAt = with(density) { (titleTop + titleHeight / 2f - toolbarCenter.toPx()).coerceAtLeast(1f) }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    fun scrollPx() = if (listState.firstVisibleItemIndex > 0) collapseAt
        else listState.firstVisibleItemScrollOffset.toFloat().coerceAtMost(collapseAt)
    fun toolbarFraction() = ((scrollPx() / collapseAt - 0.7f) / 0.3f).coerceIn(0f, 1f)
    val showCompactHeader by remember(listState, collapseAt) {
        derivedStateOf { toolbarFraction() > 0f }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        when (val current = state) {
            ChannelDetailUiState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ExpressiveLoadingIndicator(
                        message = if (initialName.isNotBlank()) "Loading $initialName…" else "Loading channel…",
                    )
                }
            }
            is ChannelDetailUiState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        Icons.Filled.OndemandVideo,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = current.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(onClick = onBack) { Text("Back") }
                        LiquidGlassButton(onClick = { viewModel.loadChannel(channelIdOrUrl, forceRefresh = true) }) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Retry")
                        }
                    }
                }
            }
            is ChannelDetailUiState.Success -> {
                val detail = current.detail
                LaunchedEffect(entrance) {
                    entrance.animateTo(1f, tween(ExpressiveMotion.Emphasized, easing = ExpressiveMotion.AppleEaseOut))
                }
                val colors = MaterialTheme.colorScheme
                val cover = remember(colors) {
                    Brush.linearGradient(listOf(colors.primaryContainer, colors.tertiaryContainer, colors.surface))
                }
                val tabContent = current.currentTabContent
                val bottomClearance = 28.dp + LocalMiniPlayerScrollClearance.current + safeDrawingBottomPadding()

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .liquidGlassSource(if (isGlass) backdrop else null)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .adaptiveContentWidth(maxWidth = 920.dp),
                    contentPadding = PaddingValues(bottom = bottomClearance),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Hero Banner & Creator Header
                    item(key = "channel_hero") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 288.dp),
                        ) {
                            Box(Modifier.matchParentSize().profilePhotoFade(0.88f).background(cover)) {
                                val banner = detail.bannerUrl?.takeIf { it.isNotBlank() } ?: detail.avatarUrl ?: initialAvatarUrl
                                if (!banner.isNullOrBlank()) {
                                    AsyncImage(
                                        model = remember(banner) {
                                            ImageRequest.Builder(context).data(banner).crossfade(true).build()
                                        },
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.matchParentSize().graphicsLayer {
                                            val off = if (listState.firstVisibleItemIndex == 0) {
                                                listState.firstVisibleItemScrollOffset.toFloat()
                                            } else 0f
                                            translationY = off * 0.28f
                                            scaleX = 1f + (1f - entrance.value) * 0.055f
                                            scaleY = scaleX
                                        },
                                    )
                                }
                                Box(Modifier.matchParentSize().background(ChannelHeroScrim))
                            }

                            // Creator Avatar + Name overlay
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .padding(start = 18.dp, end = 18.dp, top = heroStart, bottom = 40.dp)
                                    .profileReveal(entrance, 0.08f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                val avatar = detail.avatarUrl ?: initialAvatarUrl
                                val portrait = Modifier.size(avatarSize).graphicsLayer {
                                    val p = profileTitleProgress(scrollPx(), collapseAt)
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (rtl) 1f else 0f, 0.5f)
                                    scaleX = 1f - 0.54f * p
                                    scaleY = scaleX
                                    alpha = 1f - p
                                }
                                if (!avatar.isNullOrBlank()) {
                                    AsyncImage(
                                        model = remember(avatar) {
                                            ImageRequest.Builder(context).data(avatar).crossfade(true).build()
                                        },
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = portrait
                                            .border(2.dp, Color.White.copy(alpha = 0.82f), CircleShape)
                                            .padding(4.dp)
                                            .clip(CircleShape),
                                    )
                                } else {
                                    Box(
                                        modifier = portrait
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = detail.name.take(1).uppercase(),
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f).onSizeChanged { infoHeight = it.height },
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    // Keep the title's space when the lazy hero scrolls off screen.
                                    Spacer(Modifier.height(with(density) { titleHeight.toDp() }))
                                    listOfNotNull(detail.handle, detail.subscriberCountText).filter { it.isNotBlank() }.forEach { line ->
                                        Text(
                                            text = line,
                                            modifier = Modifier.graphicsLayer { alpha = 1f - toolbarFraction() },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White.copy(alpha = 0.88f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Bio + Play All / Shuffle / Subscribe Actions
                    item(key = "channel_actions") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .profileReveal(entrance, 0.26f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (detail.description.isNotBlank()) {
                                var expandable by remember(detail.description) { mutableStateOf(false) }
                                val arrow = animateFloatAsState(if (showFullBio) 180f else 0f,
                                    tween(ExpressiveMotion.Quick), label = "Channel bio")
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(enabled = expandable || showFullBio) { showFullBio = !showFullBio }
                                        .animateContentSize(tween(210, easing = ExpressiveMotion.AppleEaseOut))
                                        .heightIn(min = 48.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = detail.description,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant,
                                        maxLines = if (showFullBio) Int.MAX_VALUE else 2,
                                        overflow = TextOverflow.Ellipsis,
                                        onTextLayout = { if (!showFullBio) expandable = it.hasVisualOverflow },
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (expandable || showFullBio) {
                                        Icon(Icons.Filled.ExpandMore, contentDescription = null,
                                            tint = colors.primary,
                                            modifier = Modifier.padding(start = 8.dp).graphicsLayer { rotationZ = arrow.value })
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                LiquidGlassButton(
                                    onClick = { viewModel.playAllVideos()?.let(onOpenVideo) },
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "Play All",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { viewModel.shuffleVideos()?.let(onOpenVideo) },
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle", modifier = Modifier.size(18.dp))
                                }
                                FilledTonalButton(
                                    onClick = viewModel::toggleSubscribe,
                                    enabled = !current.isSubscribing,
                                    contentPadding = PaddingValues(horizontal = 6.dp),
                                    modifier = Modifier.weight(1.24f).heightIn(min = 48.dp),
                                ) {
                                    Icon(
                                        if (current.isSubscribed) Icons.Filled.Check else Icons.Filled.NotificationsActive,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = if (current.isSubscribed) "Subscribed" else "Subscribe",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    // Channel Tabs (Videos, Shorts, Live, Playlists)
                    item(key = "channel_tabs") {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .profileReveal(entrance, 0.4f)
                                .horizontalScroll(rememberScrollState())
                                .selectableGroup()
                                .padding(horizontal = 6.dp),
                        ) {
                            detail.availableTabs.forEach { kind ->
                                WatchCategoryTab(kind.label, current.activeTab == kind) { viewModel.selectTab(kind) }
                            }
                        }
                    }

                    // Sort (Latest / Popular) & Quick In-Channel Filter for video tabs
                    if (current.activeTab != WatchChannelTabKind.PLAYLISTS &&
                        current.activeTab != WatchChannelTabKind.POSTS &&
                        !current.isTabLoading &&
                        (tabContent?.videos?.isNotEmpty() == true)
                    ) {
                        item(key = "channel_sort_filter") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ChannelSortOrder.entries.forEach { order ->
                                        val selected = current.sortOrder == order
                                        LiquidGlassChip(
                                            selected = selected,
                                            onClick = { viewModel.setSortOrder(order) },
                                            shape = CircleShape,
                                            label = {
                                                Text(
                                                    text = order.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                )
                                            },
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(36.dp)
                                            .liquidGlassSurface(
                                                shape = RoundedCornerShape(18.dp),
                                                borderWidth = 0.65.dp,
                                            )
                                            .padding(horizontal = 12.dp),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.Search,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(15.dp),
                                            )
                                            BasicTextField(
                                                value = current.filterQuery,
                                                onValueChange = viewModel::setFilterQuery,
                                                singleLine = true,
                                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                ),
                                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                                modifier = Modifier.weight(1f),
                                                decorationBox = { inner ->
                                                    if (current.filterQuery.isEmpty()) {
                                                        Text(
                                                            text = "Filter uploads…",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                                            maxLines = 1,
                                                        )
                                                    }
                                                    inner()
                                                },
                                            )
                                            if (current.filterQuery.isNotEmpty()) {
                                                IconButton(
                                                    onClick = { viewModel.setFilterQuery("") },
                                                    modifier = Modifier.size(22.dp),
                                                ) {
                                                    Icon(Icons.Filled.Close, contentDescription = "Clear filter", modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Active Tab Body
                    when {
                        current.isTabLoading -> {
                            item(key = "tab_loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ExpressiveLoadingIndicator(message = "Loading ${current.activeTab.label}…")
                                }
                            }
                        }
                        current.tabError != null -> {
                            item(key = "tab_error") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(current.tabError, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    FilledTonalButton(onClick = { viewModel.selectTab(current.activeTab) }) {
                                        Text("Retry")
                                    }
                                }
                            }
                        }
                        current.activeTab == WatchChannelTabKind.PLAYLISTS -> {
                            val playlists = tabContent?.playlists.orEmpty()
                            if (playlists.isEmpty()) {
                                item(key = "pl_empty") {
                                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                        Text("No playlists found on this channel.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            } else {
                                items(playlists, key = { "ch_pl_${it.playlistId}" }) { pl ->
                                    Box(Modifier.padding(horizontal = 16.dp)) {
                                        WatchPlaylistCard(playlist = pl, onClick = { onOpenPlaylist(pl) })
                                    }
                                }
                            }
                        }
                        current.activeTab == WatchChannelTabKind.POSTS -> {
                            val posts = tabContent?.posts.orEmpty()
                            if (posts.isEmpty()) {
                                item(key = "posts_empty") {
                                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            "No Community Posts on this channel yet.",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else {
                                items(posts, key = { "ch_post_${it.postId}" }) { post ->
                                    Box(Modifier.padding(horizontal = 16.dp)) {
                                        WatchCommunityPostCard(
                                            post = post,
                                            isLiked = post.postId in current.likedPostIds,
                                            votedChoiceIndex = current.votedPollChoices[post.postId],
                                            onToggleLike = { viewModel.togglePostLike(post.postId) },
                                            onVoteChoice = { choiceIdx -> viewModel.votePostPoll(post.postId, choiceIdx) },
                                            onOpenChannel = null,
                                            onOpenVideo = { vid ->
                                                viewModel.preparePlayVideo(vid, listOf(vid))
                                                onOpenVideo(vid)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        current.activeTab == WatchChannelTabKind.SHORTS -> {
                            val videos = current.visibleVideos
                            if (videos.isEmpty()) {
                                item(key = "shorts_empty") {
                                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                        Text("No Shorts found.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            } else {
                                val rows = videos.chunked(2)
                                items(rows.size, key = { idx -> "ch_short_row_${rows[idx].first().videoId}" }) { rowIdx ->
                                    val pair = rows[rowIdx]
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        pair.forEach { shortItem ->
                                            ChannelShortTile(
                                                item = shortItem,
                                                onClick = {
                                                    viewModel.preparePlayVideo(shortItem, videos)
                                                    onOpenShort(shortItem)
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (pair.size == 1) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            val videos = current.visibleVideos
                            if (videos.isEmpty()) {
                                item(key = "vid_empty") {
                                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            if (current.filterQuery.isNotBlank()) "No uploads match \"${current.filterQuery}\""
                                            else "No videos in ${current.activeTab.label}.",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else {
                                items(videos, key = { "ch_vid_${it.videoId}" }) { vid ->
                                    Box(Modifier.padding(horizontal = 16.dp)) {
                                        WatchVideoCard(
                                            item = vid,
                                            onClick = {
                                                viewModel.preparePlayVideo(vid, videos)
                                                onOpenVideo(vid)
                                            },
                                            onOpenChannel = null,
                                            onWatchNext = { viewModel.watchNext(vid) },
                                            onSaveWatchLater = { viewModel.saveToWatchLater(vid) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (tabContent?.canLoadMore == true && !current.isTabLoading) {
                        item(key = "channel_load_more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (current.isLoadingMore) {
                                    ExpressiveInlineLoadingIndicator(size = 28.dp)
                                } else {
                                    FilledTonalButton(onClick = viewModel::loadMoreActiveTab) {
                                        Text("Load More")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top Floating Navigation Row (Transparent on Hero, Glass on Scroll)
        val shareUrl = successState?.detail?.url.orEmpty()
        if (showCompactHeader) {
            Box(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .graphicsLayer { alpha = toolbarFraction() }
                    .then(if (isGlass) {
                        Modifier.liquidGlassChrome(shape = HeaderShape, preset = LiquidGlassPreset.Header, backdrop = backdrop)
                    } else {
                        Modifier.liquidGlassSurface(shape = HeaderShape, borderWidth = 0.85.dp, alphaScale = 1.35f)
                    })
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .height(68.dp),
            )
        }
        successState?.detail?.let { detail ->
            // A single title moves from beside the portrait into the floating header.
            val ink = MaterialTheme.colorScheme.onSurface
            Box(
                Modifier.fillMaxWidth().align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .adaptiveContentWidth(maxWidth = 920.dp)
                    .padding(start = 110.dp, end = 18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().onSizeChanged { titleHeight = it.height }
                        .graphicsLayer {
                            val off = scrollPx()
                            val p = profileTitleProgress(off, collapseAt)
                            val fit = (1f - 24.dp.toPx() / size.width.coerceAtLeast(1f)).coerceAtLeast(0f)
                            val compact = minOf(titleScale, fit, 46.dp.toPx() / size.height.coerceAtLeast(1f))
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (rtl) 1f else 0f, 0.5f)
                            translationX = (if (rtl) 34.dp else (-34).dp).toPx() * p
                            translationY = titleTop - off + 14.dp.toPx() * (1f - entrance.value)
                            scaleX = 1f + (compact - 1f) * p
                            scaleY = scaleX
                            alpha = entrance.value
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    androidx.compose.foundation.text.BasicText(
                        text = detail.name,
                        style = titleStyle.copy(fontWeight = FontWeight.ExtraBold),
                        color = { androidx.compose.ui.graphics.lerp(Color.White, ink, toolbarFraction()) },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                    )
                    if (detail.isVerified) {
                        Icon(Icons.Filled.CheckCircle, "Verified", Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .zIndex(3f)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .adaptiveContentWidth(maxWidth = 920.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            LiquidGlassIconButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp),
                contentDescription = "Back",
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(20.dp))
            }

            Spacer(Modifier.weight(1f))

            if (shareUrl.isNotBlank()) {
                LiquidGlassIconButton(
                    onClick = {
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareUrl)
                        }
                        runCatching { context.startActivity(Intent.createChooser(sendIntent, "Share channel")) }
                    },
                    modifier = Modifier.size(48.dp),
                    contentDescription = "Share channel",
                ) {
                    Icon(Icons.Filled.Share, contentDescription = "Share", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
internal fun ChannelShortTile(
    item: WatchVideoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(272.dp)
            .liquidGlassSurface(
                shape = SquircleShape(18.dp),
                borderWidth = 0.7.dp,
                interactive = true,
                onClick = onClick,
            ),
    ) {
        AsyncImage(
            model = remember(item.thumbnailUrl) {
                ImageRequest.Builder(context).data(item.thumbnailUrl).crossfade(true).build()
            },
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(SquircleShape(18.dp)),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.45f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.88f),
                    ),
                ),
        )
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = Color.Black.copy(alpha = 0.72f),
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
        ) {
            Text(
                text = "SHORT",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!item.viewCountText.isNullOrBlank()) {
                Text(
                    text = item.viewCountText,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.82f),
                    maxLines = 1,
                )
            }
        }
    }
}
