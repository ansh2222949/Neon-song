package com.neonsong.app.ui.watch

import android.content.Intent
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.neonsong.app.data.watch.WatchLikeStatus
import com.neonsong.app.data.watch.WatchUrlAndTimeUtils
import com.neonsong.app.ui.common.NeonLoadingWave
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.GlassTonalActionButton as FilledTonalButton
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay

/**
 * Full-screen Vertical Swipe YouTube Shorts Player with automatic seamless looping,
 * preloaded swipe pages, double-tap heart Like, hold-for-2x speed, comments modal,
 * live Like/Dislike/Subscribe/Watch Later sync, and zero MusicPlayer interference.
 */
@OptIn(UnstableApi::class)
@Composable
fun WatchShortsScreen(
    videoId: String,
    initialTitle: String = "",
    initialChannel: String = "",
    initialThumbnailUrl: String? = null,
    onBack: () -> Unit,
    onOpenChannel: (channelIdOrUrl: String, name: String, avatarUrl: String?) -> Unit,
    onOpenInStandardPlayer: (videoId: String, title: String?, channel: String?, thumbnailUrl: String?) -> Unit,
    viewModel: WatchShortsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(videoId) {
        viewModel.initialize(
            videoId = videoId,
            title = initialTitle,
            channel = initialChannel,
            thumbnailUrl = initialThumbnailUrl,
        )
    }

    LaunchedEffect(uiState.toastMessage) {
        val msg = uiState.toastMessage
        if (!msg.isNullOrBlank()) {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    val pagerState = rememberPagerState(
        initialPage = uiState.initialIndex.coerceIn(0, (uiState.items.size - 1).coerceAtLeast(0)),
        pageCount = { uiState.items.size.coerceAtLeast(1) },
    )

    var scrolledToInitial by remember(videoId) { mutableStateOf(false) }
    LaunchedEffect(uiState.items.size, uiState.initialIndex) {
        if (!scrolledToInitial && uiState.initialIndex in uiState.items.indices) {
            scrolledToInitial = true
            if (pagerState.currentPage != uiState.initialIndex) {
                pagerState.scrollToPage(uiState.initialIndex)
            }
        }
    }

    LaunchedEffect(pagerState.settledPage, uiState.items.size) {
        if (pagerState.settledPage in uiState.items.indices) {
            viewModel.onPageSelected(pagerState.settledPage)
        }
    }

    // Shared ExoPlayer locked in auto-loop mode for butter-smooth vertical Shorts playback
    val exoPlayer = remember(context) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(8_000, 30_000, 200, 600)
            .setBackBuffer(5_000, true)
            .build()
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .forceEnableMediaCodecAsynchronousQueueing()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
            }
    }

    var isPlaying by remember(exoPlayer) { mutableStateOf(exoPlayer.isPlaying) }
    var isBuffering by remember { mutableStateOf(true) }
    var isRendered by remember { mutableStateOf(false) }
    var isManuallyPaused by remember { mutableStateOf(false) }
    var isHold2xSpeed by remember { mutableStateOf(false) }
    var isCropFill by remember { mutableStateOf(true) }
    var showTapStatusBadge by remember { mutableStateOf(false) }
    var doubleTapHeartTrigger by remember { mutableIntStateOf(0) }
    var likedVideoId by remember { mutableStateOf<String?>(null) }
    var playerErrorMsg by remember { mutableStateOf<String?>(null) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isUserScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var showCommentsDialog by remember { mutableStateOf(false) }
    var activeLoadedSig by remember { mutableStateOf<String?>(null) }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                isRendered = true
                isBuffering = false
                playerErrorMsg = null
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                if (playing) {
                    viewModel.ensureMusicPaused()
                }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                currentPosMs = newPosition.positionMs.coerceAtLeast(0L)
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (exoPlayer.duration > 0L) durationMs = exoPlayer.duration
                if (state == Player.STATE_READY) {
                    playerErrorMsg = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                playerErrorMsg = error.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Couldn't play this Short right now."
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && exoPlayer.isPlaying) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(videoId) {
        onDispose {
            viewModel.sessionCoordinator.setWatchShortsActive(false)
            viewModel.sessionCoordinator.setWatchPlayerActive(false)
        }
    }

    BackHandler {
        if (showCommentsDialog) {
            showCommentsDialog = false
        } else {
            onBack()
        }
    }

    val activeItem = uiState.items.getOrNull(pagerState.settledPage) ?: uiState.currentItem
    val activeVideoId = activeItem?.videoId.orEmpty()
    val activeSelection = uiState.selections[activeVideoId]
    val activeBundle = uiState.bundles[activeVideoId]
    val activeError = uiState.errorById[activeVideoId] ?: playerErrorMsg

    // Prepare ExoPlayer whenever settled page stream selection becomes available
    LaunchedEffect(activeVideoId, activeSelection) {
        if (activeVideoId.isBlank() || activeSelection == null) return@LaunchedEffect
        val sig = buildString {
            append(activeVideoId)
            append('|')
            append(activeSelection.videoStream?.url.orEmpty())
            append('|')
            append(activeSelection.audioStream?.url.orEmpty())
            append('|')
            append(activeSelection.hlsUrl.orEmpty())
        }
        if (sig == activeLoadedSig) return@LaunchedEffect

        activeLoadedSig = sig
        isRendered = false
        isBuffering = true
        isManuallyPaused = false
        playerErrorMsg = null
        currentPosMs = 0L
        durationMs = activeBundle?.durationMs ?: 0L

        val source = viewModel.buildShortMediaSource(selection = activeSelection, videoId = activeVideoId)
        exoPlayer.setMediaSource(source, 0L)
        exoPlayer.repeatMode = Player.REPEAT_MODE_ONE
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    LaunchedEffect(uiState.isMuted) {
        exoPlayer.volume = if (uiState.isMuted) 0f else 1f
    }

    LaunchedEffect(isHold2xSpeed) {
        exoPlayer.playbackParameters = PlaybackParameters(if (isHold2xSpeed) 2.0f else 1.0f)
    }

    LaunchedEffect(isCropFill) {
        exoPlayer.setVideoScalingMode(
            if (isCropFill) C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            else C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
        )
    }

    LaunchedEffect(exoPlayer, activeVideoId, lifecycleOwner) {
        if (activeVideoId.isBlank()) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { isPlaying }.pollShortsPosition {
                currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                val duration = exoPlayer.duration
                if (duration > 0L) durationMs = duration
            }
        }
    }

    LaunchedEffect(showTapStatusBadge) {
        if (showTapStatusBadge) {
            delay(650L)
            showTapStatusBadge = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (uiState.items.isNotEmpty()) {
            VerticalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
            ) { pageIdx ->
                val item = uiState.items[pageIdx]
                val vidId = item.videoId
                val pageBundle = uiState.bundles[vidId]
                val pageError = if (pageIdx == pagerState.settledPage) activeError else uiState.errorById[vidId]
                val pageLoading = (vidId in uiState.loadingIds) || (pageIdx == pagerState.settledPage && isBuffering && pageError == null)
                val isCurrentSettled = pageIdx == pagerState.settledPage && !pagerState.isScrollInProgress

                var titleExpanded by remember(vidId) { mutableStateOf(false) }

                Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                    // Full-bleed vertical thumbnail beneath video (prevents swipe black flashes)
                    val thumb = pageBundle?.thumbnailUrl ?: item.thumbnailUrl
                    if (!thumb.isNullOrBlank()) {
                        AsyncImage(
                            model = remember(thumb) {
                                ImageRequest.Builder(context).data(thumb).crossfade(true).build()
                            },
                            contentDescription = item.title,
                            contentScale = if (isCropFill) ContentScale.Crop else ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    // Active Video TextureView (smoothly clips and transforms inside VerticalPager layers)
                    if (isCurrentSettled && uiState.selections[vidId] != null) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    layoutParams = FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    exoPlayer.setVideoTextureView(this)
                                }
                            },
                            onRelease = { tv ->
                                exoPlayer.clearVideoTextureView(tv)
                            },
                        )
                    }

                    // Touch Surface: Tap Play/Pause, Double-Tap Like, Long-Press 2x Speed
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(vidId) {
                                detectTapGestures(
                                    onTap = {
                                        if (isManuallyPaused) {
                                            isManuallyPaused = false
                                            exoPlayer.play()
                                        } else {
                                            isManuallyPaused = true
                                            exoPlayer.pause()
                                        }
                                        showTapStatusBadge = true
                                    },
                                    onDoubleTap = {
                                        viewModel.toggleLike(vidId, WatchLikeStatus.LIKE, forceLikeOnly = true)
                                        likedVideoId = vidId
                                        doubleTapHeartTrigger += 1
                                    },
                                    onLongPress = {
                                        isHold2xSpeed = true
                                    },
                                    onPress = {
                                        tryAwaitRelease()
                                        if (isHold2xSpeed) isHold2xSpeed = false
                                    },
                                )
                            },
                    )

                    // Top & Bottom gradient legibility scrims
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color.Black.copy(alpha = 0.65f),
                                    1.0f to Color.Transparent,
                                ),
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    0.45f to Color.Black.copy(alpha = 0.45f),
                                    1.0f to Color.Black.copy(alpha = 0.88f),
                                ),
                            ),
                    )

                    // Center Buffering / Error Recovery / Play-Pause Feedback
                    if (pageError != null) {
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(pageError, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                            FilledTonalButton(onClick = {
                                activeLoadedSig = null
                                playerErrorMsg = null
                                viewModel.retryVideo(vidId)
                            }) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Reload Short")
                            }
                        }
                    } else if (pageLoading && !isRendered && isCurrentSettled) {
                        NeonLoadingWave(Modifier.align(Alignment.Center).size(64.dp, 28.dp), color = Color.White)
                    } else if (isManuallyPaused || showTapStatusBadge) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.55f),
                            modifier = Modifier.align(Alignment.Center).size(66.dp),
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(
                                    if (isManuallyPaused || !isPlaying) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(38.dp),
                                )
                            }
                        }
                    }

                    // Double-Tap Heart Animation Burst
                    if (likedVideoId == vidId) {
                        ShortsHeartBurst(
                            trigger = doubleTapHeartTrigger,
                            onFinished = { likedVideoId = null },
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }

                    // Right Action Rail (Like, Dislike, Comments, Watch Later, Share)
                    val likeStatus = uiState.likeStatuses[vidId] ?: WatchLikeStatus.NONE
                    val likeCountText = pageBundle?.likeCount?.takeIf { it > 0L }?.let {
                        WatchUrlAndTimeUtils.formatViewCount(it)?.replace(" views", "")
                    } ?: "Like"
                    val isWatchLater = vidId in uiState.watchLaterIds
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(end = 12.dp, bottom = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        ShortsRailAction(
                            icon = Icons.Filled.ThumbUp,
                            label = likeCountText,
                            selected = likeStatus == WatchLikeStatus.LIKE,
                            selectedTint = MaterialTheme.colorScheme.primary,
                            onClick = { viewModel.toggleLike(vidId, WatchLikeStatus.LIKE) },
                        )
                        ShortsRailAction(
                            icon = Icons.Filled.ThumbDown,
                            label = "Dislike",
                            selected = likeStatus == WatchLikeStatus.DISLIKE,
                            selectedTint = Color(0xFFFF6B6B),
                            onClick = { viewModel.toggleLike(vidId, WatchLikeStatus.DISLIKE) },
                        )
                        ShortsRailAction(
                            icon = Icons.AutoMirrored.Filled.Comment,
                            label = if (uiState.commentsVideoId == vidId && uiState.commentsPage?.totalCount != null) {
                                WatchUrlAndTimeUtils.formatViewCount(uiState.commentsPage!!.totalCount.toLong())
                                    ?.replace(" views", "") ?: "Comments"
                            } else "Comments",
                            onClick = {
                                viewModel.loadCommentsFor(vidId)
                                showCommentsDialog = true
                            },
                        )
                        ShortsRailAction(
                            icon = if (isWatchLater) Icons.Filled.Bookmark else Icons.Filled.WatchLater,
                            label = if (isWatchLater) "Saved" else "Save",
                            selected = isWatchLater,
                            selectedTint = MaterialTheme.colorScheme.primary,
                            onClick = { viewModel.toggleWatchLater(item) },
                        )
                        ShortsRailAction(
                            icon = Icons.Filled.Share,
                            label = "Share",
                            onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "https://youtube.com/shorts/$vidId")
                                }
                                runCatching { context.startActivity(Intent.createChooser(sendIntent, "Share Short")) }
                            },
                        )
                    }

                    // Bottom-Left Creator Bar + Subscribe + Expandable Short Title
                    val channelName = pageBundle?.channelName ?: item.channelName
                    val channelTarget = pageBundle?.channelId
                        ?: WatchUrlAndTimeUtils.extractChannelIdFromUrl(pageBundle?.channelUrl)
                        ?: item.channelId
                    val avatar = pageBundle?.channelAvatarUrl ?: item.channelAvatarUrl
                    val isSub = channelTarget != null && channelTarget in uiState.subscribedChannelIds

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .navigationBarsPadding()
                            .padding(start = 16.dp, end = 86.dp, bottom = 26.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(CircleShape)
                                    .clickable(enabled = channelTarget != null) {
                                        exoPlayer.pause()
                                        if (channelTarget != null) {
                                            onOpenChannel(channelTarget, channelName, avatar)
                                        }
                                    }
                                    .padding(vertical = 2.dp),
                            ) {
                                ChannelAvatarThumb(url = avatar, name = channelName, size = 34.dp)
                                Text(
                                    text = channelName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (item.isVerifiedChannel) {
                                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                                }
                            }
                            if (pageBundle != null) {
                                Surface(
                                    onClick = { viewModel.toggleSubscribe(vidId) },
                                    shape = CircleShape,
                                    color = if (isSub) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.primary,
                                ) {
                                    Text(
                                        text = if (isSub) "Subscribed" else "Subscribe",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSub) Color.White else MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        Text(
                            text = pageBundle?.title ?: item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            maxLines = if (titleExpanded) 6 else 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { titleExpanded = !titleExpanded },
                        )
                        val metaSub = listOfNotNull(
                            pageBundle?.viewCount?.let(WatchUrlAndTimeUtils::formatViewCount) ?: item.viewCountText,
                            pageBundle?.uploadDateText,
                        ).joinToString(" • ")
                        if (metaSub.isNotBlank()) {
                            Text(
                                text = metaSub,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Floating Top Bar (Back, Loop Badge / 2x Speed Indicator, Mute, Fit/Fill, Full Player)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidGlassIconButton(
                onClick = onBack,
                modifier = Modifier.size(40.dp),
                contentDescription = "Back",
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
            }

            Text(
                text = "Shorts",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )

            Surface(
                shape = CircleShape,
                color = if (isHold2xSpeed) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.16f),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Filled.RepeatOne, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Text(
                        text = if (isHold2xSpeed) "2x Speed" else "Auto-Loop",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            LiquidGlassIconButton(
                onClick = viewModel::toggleMute,
                modifier = Modifier.size(38.dp),
                contentDescription = if (uiState.isMuted) "Unmute" else "Mute",
            ) {
                Icon(
                    if (uiState.isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }

            LiquidGlassIconButton(
                onClick = { isCropFill = !isCropFill },
                modifier = Modifier.size(38.dp),
                contentDescription = "Toggle Fit or Fill",
            ) {
                Icon(Icons.Filled.AspectRatio, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }

            if (activeItem != null) {
                LiquidGlassIconButton(
                    onClick = {
                        exoPlayer.pause()
                        onOpenInStandardPlayer(
                            activeItem.videoId,
                            activeBundle?.title ?: activeItem.title,
                            activeBundle?.channelName ?: activeItem.channelName,
                            activeBundle?.thumbnailUrl ?: activeItem.thumbnailUrl,
                        )
                    },
                    modifier = Modifier.size(38.dp),
                    contentDescription = "Open in Full Watch Player",
                ) {
                    Icon(Icons.Filled.OpenInFull, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Ultra-Thin Scrubbable Progress Bar along very bottom
        if (activeItem != null) {
            val dur = durationMs.coerceAtLeast(1L)
            val frac = if (isUserScrubbing) scrubFraction else (currentPosMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val accentColor = MaterialTheme.colorScheme.primary
            var barWidthPx by remember { mutableIntStateOf(1) }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .height(20.dp)
                    .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1) }
                    .pointerInput(durationMs) {
                        detectTapGestures { offset ->
                            if (durationMs > 0L) {
                                val f = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                                exoPlayer.seekTo((f * durationMs).toLong())
                            }
                        }
                    }
                    .pointerInput(durationMs) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                isUserScrubbing = true
                                scrubFraction = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                scrubFraction = (change.position.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                if (durationMs > 0L) exoPlayer.seekTo((scrubFraction * durationMs).toLong())
                                isUserScrubbing = false
                            },
                            onDragCancel = { isUserScrubbing = false },
                        )
                    },
                contentAlignment = Alignment.BottomCenter,
            ) {
                Canvas(modifier = Modifier.fillMaxWidth().height(if (isUserScrubbing) 6.dp else 3.dp)) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.25f),
                        size = Size(size.width, size.height),
                        cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                    )
                    drawRoundRect(
                        color = accentColor,
                        size = Size((size.width * frac).coerceIn(0f, size.width), size.height),
                        cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                    )
                }
            }
        }
    }

    // Comments Sheet right inside Shorts Player
    if (showCommentsDialog) {
        WatchCommentsDialog(
            commentsPage = uiState.commentsPage,
            isLoading = uiState.isCommentsLoading,
            isLoadingMore = uiState.isCommentsLoadingMore,
            error = uiState.commentsError,
            onRetry = {
                if (activeVideoId.isNotBlank()) viewModel.loadCommentsFor(activeVideoId, force = true)
            },
            onLoadMore = viewModel::loadMoreComments,
            onOpenAuthorChannel = { url, name, avatar ->
                showCommentsDialog = false
                exoPlayer.pause()
                onOpenChannel(url, name, avatar)
            },
            onDismiss = { showCommentsDialog = false },
        )
    }
}

@Composable
private fun ShortsRailAction(
    icon: ImageVector,
    label: String,
    selected: Boolean = false,
    selectedTint: Color = Color.White,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = if (selected) selectedTint.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.42f),
            border = BorderStroke(0.7.dp, if (selected) selectedTint.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.22f)),
            modifier = Modifier.size(44.dp),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (selected) selectedTint else Color.White,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.90f),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 6f,
                ),
            ),
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
        )
    }
}

@Composable
private fun ShortsHeartBurst(
    trigger: Int,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(420, easing = androidx.compose.animation.core.LinearEasing))
        onFinished()
    }

    Icon(
        imageVector = Icons.Filled.Favorite,
        contentDescription = null,
        tint = Color(0xFFFF4081),
        modifier = modifier
            .size(92.dp)
            .graphicsLayer {
                val t = progress.value
                val scale = 0.65f + 0.42f * ExpressiveMotion.AppleEaseOut.transform((t / 0.45f).coerceAtMost(1f))
                scaleX = scale
                scaleY = scale
                alpha = ((1f - t) / 0.55f).coerceIn(0f, 1f)
                translationY = -10.dp.toPx() * t
            },
    )
}

internal suspend fun Flow<Boolean>.pollShortsPosition(sample: () -> Unit) =
    distinctUntilChanged().collectLatest { playing ->
        if (!playing) return@collectLatest
        while (true) {
            sample()
            delay(150L)
        }
    }
