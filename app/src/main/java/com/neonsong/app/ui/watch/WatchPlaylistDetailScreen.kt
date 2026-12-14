package com.neonsong.app.ui.watch

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.neonsong.app.data.watch.WatchUrlAndTimeUtils
import com.neonsong.app.data.watch.WatchVideoItem
import com.neonsong.app.ui.common.ExpressiveHeader
import com.neonsong.app.ui.common.ExpressiveLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator
import com.neonsong.app.ui.common.NeonGlassSection
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.rememberExpressiveHeaderBackdrop
import com.neonsong.app.ui.common.safeDrawingBottomPadding
import com.neonsong.app.ui.player.LocalMiniPlayerScrollClearance
import com.neonsong.app.ui.theme.LiquidGlassButton
import com.neonsong.app.ui.theme.LiquidGlassChip
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.GlassTonalActionButton as FilledTonalButton

/**
 * YouTube Video Playlist Detail Page (parallel to [com.neonsong.app.ui.feed.FeedPlaylistDetailScreen]).
 * Supports Play All, Shuffle, Save/Bookmark, clickable Creator Channel, Watch Next & Watch Later actions.
 */
@Composable
fun WatchPlaylistDetailScreen(
    playlistId: String,
    initialTitle: String = "",
    onBack: () -> Unit,
    onOpenVideo: (WatchVideoItem) -> Unit,
    onOpenChannel: (channelId: String, name: String) -> Unit,
    viewModel: WatchPlaylistDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val backdrop = rememberExpressiveHeaderBackdrop()
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var headerHeightPx by remember { mutableIntStateOf(0) }
    val headerHeight = if (headerHeightPx > 0) with(density) { headerHeightPx.toDp() } else 68.dp

    LaunchedEffect(playlistId) {
        viewModel.loadPlaylist(playlistId)
    }

    val successState = state as? WatchPlaylistUiState.Success
    LaunchedEffect(successState?.toastMessage) {
        val msg = successState?.toastMessage
        if (!msg.isNullOrBlank()) {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .adaptiveContentWidth(maxWidth = 900.dp),
        ) {
            when (val current = state) {
                WatchPlaylistUiState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = headerHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        ExpressiveLoadingIndicator(message = "Opening playlist…")
                    }
                }
                is WatchPlaylistUiState.Error -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = headerHeight)
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Filled.OndemandVideo, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = current.message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))
                        FilledTonalButton(onClick = { viewModel.loadPlaylist(playlistId, forceRefresh = true) }) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Retry")
                        }
                    }
                }
                is WatchPlaylistUiState.Success -> {
                    val detail = current.detail
                    val visibleVideos = current.visibleVideos
                    val bottomClearance = 28.dp + LocalMiniPlayerScrollClearance.current + safeDrawingBottomPadding()
                    val totalDurMs = remember(detail.videos) {
                        detail.videos.mapNotNull { it.durationSeconds }.sum() * 1000L
                    }
                    val metaText = remember(detail, totalDurMs) {
                        listOfNotNull(
                            "${detail.totalCount ?: detail.videos.size} videos",
                            totalDurMs.takeIf { it > 0L }?.let(WatchUrlAndTimeUtils::formatDurationMs),
                        ).joinToString(" • ")
                    }

                    // Soft atmospheric artwork backdrop behind playlist hero
                    if (!detail.thumbnailUrl.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(360.dp),
                        ) {
                            AsyncImage(
                                model = remember(detail.thumbnailUrl) {
                                    ImageRequest.Builder(context).data(detail.thumbnailUrl).crossfade(true).build()
                                },
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(48.dp)
                                    .alpha(0.35f),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            0.0f to Color.Transparent,
                                            0.65f to MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                                            1.0f to MaterialTheme.colorScheme.background,
                                        ),
                                    ),
                            )
                        }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .liquidGlassSource(backdrop),
                        contentPadding = PaddingValues(
                            top = headerHeight + 12.dp,
                            bottom = bottomClearance,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Hero Card
                        item(key = "pl_hero") {
                            var heroThumbFailed by remember(detail.thumbnailUrl) { mutableStateOf(false) }
                            val fallbackHeroBrush = Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
                                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.22f),
                                ),
                            )
                            NeonGlassSection(verticalPadding = 18.dp) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(0.78f)
                                            .aspectRatio(16f / 9f)
                                            .clip(SquircleShape(18.dp))
                                            .background(fallbackHeroBrush),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.QueueMusic,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                                            modifier = Modifier.size(44.dp),
                                        )
                                        if (!detail.thumbnailUrl.isNullOrBlank() && !heroThumbFailed) {
                                            AsyncImage(
                                                model = remember(detail.thumbnailUrl) {
                                                    ImageRequest.Builder(context).data(detail.thumbnailUrl).crossfade(true).build()
                                                },
                                                contentDescription = detail.title,
                                                contentScale = ContentScale.Crop,
                                                onError = { heroThumbFailed = true },
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }

                                    Text(
                                        text = detail.title,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (!detail.author.isNullOrBlank()) {
                                            val canOpenAuthor = !detail.authorChannelId.isNullOrBlank()
                                            Surface(
                                                onClick = {
                                                    val chId = detail.authorChannelId
                                                    if (!chId.isNullOrBlank()) {
                                                        onOpenChannel(chId, detail.author)
                                                    }
                                                },
                                                enabled = canOpenAuthor,
                                                shape = CircleShape,
                                                color = if (canOpenAuthor) {
                                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f)
                                                } else {
                                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                                },
                                            ) {
                                                Text(
                                                    text = detail.author,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (canOpenAuthor) {
                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            text = metaText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }

                                    if (detail.description.isNotBlank()) {
                                        Text(
                                            text = detail.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        LiquidGlassButton(
                                            onClick = { viewModel.playFrom(0)?.let(onOpenVideo) },
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            modifier = Modifier.weight(1f).height(48.dp),
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("Play All", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                        }
                                        FilledTonalButton(
                                            onClick = { viewModel.shuffle()?.let(onOpenVideo) },
                                            contentPadding = PaddingValues(horizontal = 12.dp),
                                            modifier = Modifier.weight(1f).height(48.dp),
                                        ) {
                                            Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Shuffle", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                        }
                                        FilledTonalButton(
                                            onClick = viewModel::toggleBookmark,
                                            contentPadding = PaddingValues(horizontal = 14.dp),
                                            modifier = Modifier.height(48.dp),
                                        ) {
                                            Icon(
                                                if (current.isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                                contentDescription = "Save playlist",
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (detail.videos.isNotEmpty()) {
                            item(key = "pl_filter_row") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(38.dp)
                                            .liquidGlassSurface(
                                                shape = RoundedCornerShape(19.dp),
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
                                            Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                            BasicTextField(
                                                value = current.filterQuery,
                                                onValueChange = viewModel::setFilterQuery,
                                                singleLine = true,
                                                textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                                modifier = Modifier.weight(1f),
                                                decorationBox = { inner ->
                                                    if (current.filterQuery.isEmpty()) {
                                                        Text(
                                                            text = "Search in playlist…",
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
                                                    Icon(Icons.Filled.Close, contentDescription = "Clear", modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        }
                                    }
                                    LiquidGlassChip(
                                        selected = current.isReversed,
                                        onClick = viewModel::toggleReverseOrder,
                                        shape = CircleShape,
                                        label = {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Icon(Icons.Filled.SwapVert, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Text(if (current.isReversed) "Reversed" else "Order", style = MaterialTheme.typography.labelMedium)
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (visibleVideos.isEmpty()) {
                            item(key = "pl_empty") {
                                Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        if (current.filterQuery.isNotBlank()) "No videos match \"${current.filterQuery}\""
                                        else "No videos found in this playlist.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            val isWatchLaterPl = detail.playlistId.equals("WL", ignoreCase = true)
                            itemsIndexed(
                                items = visibleVideos,
                                key = { index, item -> "pl_${index}_${item.videoId}" },
                            ) { index, video ->
                                PlaylistVideoRow(
                                    index = index + 1,
                                    video = video,
                                    watchLaterLabel = if (isWatchLaterPl) "Remove from Watch Later" else "Save to Watch Later",
                                    onClick = { viewModel.playFrom(index)?.let(onOpenVideo) },
                                    onOpenChannel = {
                                        val chId = video.channelId
                                        if (!chId.isNullOrBlank()) onOpenChannel(chId, video.channelName)
                                    },
                                    onWatchNext = { viewModel.watchNext(video) },
                                    onSaveWatchLater = { viewModel.saveToWatchLater(video) },
                                )
                            }
                        }

                        if (detail.canLoadMore) {
                            item(key = "pl_more") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (current.isLoadingMore) {
                                        ExpressiveInlineLoadingIndicator(size = 28.dp)
                                    } else {
                                        FilledTonalButton(onClick = viewModel::loadMore) {
                                            Text("Load More Videos")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            ExpressiveHeader(
                title = successState?.detail?.title?.takeIf(String::isNotBlank) ?: initialTitle.ifBlank { "Playlist" },
                subtitle = successState?.detail?.author ?: "YouTube Playlist",
                onBack = onBack,
                backdrop = backdrop,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .zIndex(2f)
                    .onSizeChanged { headerHeightPx = it.height },
            )
        }
    }
}

@Composable
private fun PlaylistVideoRow(
    index: Int,
    video: WatchVideoItem,
    watchLaterLabel: String = "Save to Watch Later",
    onClick: () -> Unit,
    onOpenChannel: () -> Unit,
    onWatchNext: () -> Unit,
    onSaveWatchLater: () -> Unit,
) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .liquidGlassSurface(
                shape = SquircleShape(16.dp),
                borderWidth = 0.65.dp,
                interactive = true,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "$index",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(24.dp),
            textAlign = TextAlign.Center,
        )

        Box(
            modifier = Modifier
                .size(width = 112.dp, height = 64.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black.copy(alpha = 0.35f)),
        ) {
            AsyncImage(
                model = remember(video.thumbnailUrl) {
                    ImageRequest.Builder(context).data(video.thumbnailUrl).crossfade(true).build()
                },
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            val badge = if (video.isLive) "LIVE" else video.durationText
            if (!badge.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (video.isLive) Color(0xFFD50000) else Color.Black.copy(alpha = 0.78f),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = video.channelName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(enabled = !video.channelId.isNullOrBlank(), onClick = onOpenChannel),
            )
        }

        Box {
            IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More actions", modifier = Modifier.size(18.dp))
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("Watch Next") },
                    onClick = {
                        menuExpanded = false
                        onWatchNext()
                    },
                )
                DropdownMenuItem(
                    text = { Text(watchLaterLabel) },
                    onClick = {
                        menuExpanded = false
                        onSaveWatchLater()
                    },
                )
                if (!video.channelId.isNullOrBlank()) {
                    DropdownMenuItem(
                        text = { Text("Open Channel") },
                        onClick = {
                            menuExpanded = false
                            onOpenChannel()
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
                            putExtra(Intent.EXTRA_TEXT, "https://www.youtube.com/watch?v=${video.videoId}")
                        }
                        runCatching { context.startActivity(Intent.createChooser(sendIntent, "Share video")) }
                    },
                )
            }
        }
    }
}
