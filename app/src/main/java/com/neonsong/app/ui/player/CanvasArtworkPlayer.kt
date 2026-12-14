package com.neonsong.app.ui.player

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import android.view.TextureView
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.neonsong.app.data.canvas.CANVAS_UA
import com.neonsong.app.data.canvas.CanvasArtwork
import com.neonsong.app.data.canvas.CanvasCache
import com.neonsong.app.data.canvas.CanvasSource
import com.neonsong.app.data.music.resolveYouTubeStreamHeaders
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val TAG = "CanvasArtworkPlayer"
private const val FRAME_CAPTURE_PX = 128

/**
 * How a motion artwork clip fills its container bounds.
 */
enum class CanvasContentMode {
    CROP,
    FIT_PORTRAIT,
}

@OptIn(UnstableApi::class)
@Composable
fun CanvasArtworkPlayer(
    canvas: CanvasArtwork,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    contentMode: CanvasContentMode = CanvasContentMode.CROP,
    alignPortraitTop: Boolean = false,
    onAspectRatioChanged: (Float) -> Unit = {},
    portraitRevealBounds: IntSize = IntSize.Zero,
    presentationAlpha: () -> Float = { 1f },
    onRenderedChanged: (Boolean) -> Unit = {},
    onFrameCaptured: ((Bitmap) -> Unit)? = null,
    refreshFrameEveryMs: Long? = null,
    frameCapturePx: Int = FRAME_CAPTURE_PX,
    onCoverChanged: (Float) -> Unit = {},
    bottomFade: Float = 0f,
    bottomFadeEndPx: Float? = null,
    pausedForTransition: Boolean = false,
) {
    val sources = remember(canvas.url, canvas.fallbackUrl, canvas.tallUrl) {
        listOfNotNull(canvas.url, canvas.fallbackUrl, canvas.tallUrl).filter(String::isNotBlank).distinct()
    }
    if (sources.isEmpty()) return
    // Key by primary canvas.url so Next/Prev track transitions in Fullscreen always get a clean
    // ExoPlayer + TextureView SurfaceTexture (avoids Samsung MediaCodec frozen-frame stalls).
    key(canvas.url) {
    val context = LocalContext.current

    var sourceIndex by remember(sources) { mutableIntStateOf(0) }
    val url = sources[sourceIndex]
    var rendered by remember(canvas.url) { mutableStateOf(false) }
    var clipAspect by remember(canvas.url) { mutableFloatStateOf(1f) }
    var textureView by remember { mutableStateOf<TextureView?>(null) }

    val currentContentMode by rememberUpdatedState(contentMode)
    val currentAlignPortraitTop by rememberUpdatedState(alignPortraitTop)
    val currentPresentationAlpha by rememberUpdatedState(presentationAlpha)
    val currentOnFrameCaptured by rememberUpdatedState(onFrameCaptured)
    val reportAspect by rememberUpdatedState(onAspectRatioChanged)
    val reportRendered by rememberUpdatedState(onRenderedChanged)
    val reportCover by rememberUpdatedState(onCoverChanged)

    // Separate upstream vs disk-cached factories:
    // MP4 clips (Tidal/Community) use SimpleCache; HLS (.m3u8) streams (Apple Music) use direct HTTP
    // so segment/playlist reloads never collide in SimpleCache.
    val httpFactory = remember {
        DefaultHttpDataSource.Factory()
            .setUserAgent(CANVAS_UA)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(
                mapOf(
                    "Origin" to "https://music.apple.com",
                    "Referer" to "https://music.apple.com/",
                ),
            )
    }
    val directMediaSourceFactory = remember(context) {
        DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpFactory))
    }
    val cachedMediaSourceFactory = remember(context) {
        val upstream = DefaultDataSource.Factory(context, httpFactory)
        DefaultMediaSourceFactory(CanvasCache.dataSourceFactory(context, upstream))
    }

    val player = remember {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 1_500,
                /* maxBufferMs = */ 4_500,
                /* bufferForPlaybackMs = */ 150,
                /* bufferForPlaybackAfterRebufferMs = */ 300,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        ExoPlayer.Builder(context)
            .setMediaSourceFactory(cachedMediaSourceFactory)
            .setLoadControl(loadControl)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setMaxVideoSize(1920, 1920)
                    .setMaxVideoBitrate(8_500_000)
                    .build()
            }
    }

    DisposableEffect(player, sources) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val width = videoSize.width * videoSize.pixelWidthHeightRatio
                val aspect = if (width.isFinite() && width > 0f && videoSize.height > 0) {
                    width / videoSize.height
                } else 1f
                clipAspect = aspect
                reportAspect(aspect)
                textureView?.applyContentTransform(aspect, currentContentMode, currentAlignPortraitTop)
            }

            override fun onRenderedFirstFrame() {
                textureView?.applyContentTransform(
                    clipAspect.takeIf { it > 0f } ?: 1f,
                    currentContentMode,
                    currentAlignPortraitTop,
                )
                rendered = true
            }

            override fun onPlayerError(error: PlaybackException) {
                if (sourceIndex < sources.lastIndex) {
                    Log.d(TAG, "Retrying canvas with alternate source (${error.errorCodeName})")
                    sourceIndex++
                } else {
                    Log.w(TAG, "Canvas sources exhausted (${error.errorCodeName})")
                    rendered = false
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }

    val foreground = rememberIsForeground()
    val currentForeground by rememberUpdatedState(foreground)
    val currentIsPlaying by rememberUpdatedState(isPlaying)
    LaunchedEffect(url, canvas.source, canvas.clipStartMs, canvas.clipEndMs, canvas.requestHeaders) {
        rendered = false
        clipAspect = 1f
        reportAspect(1f)
        val mime = mimeTypeOf(url)
        val clipStart = canvas.clipStartMs
        val clipEnd = canvas.clipEndMs
        val itemBuilder = MediaItem.Builder()
            .setUri(url)
            .apply { if (mime != null) setMimeType(mime) }
        if (clipStart != null && clipEnd != null && clipEnd > clipStart) {
            itemBuilder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clipStart)
                    .setEndPositionMs(clipEnd)
                    .build(),
            )
        }
        val item = itemBuilder.build()

        val isHls = mime == MimeTypes.APPLICATION_M3U8 || url.contains(".m3u8", ignoreCase = true)
        val headers = resolveCanvasPlaybackHeaders(canvas, url)
        val sourceFactory = when {
            headers.isNotEmpty() -> {
                val userAgent = headers.entries
                    .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                    ?.value
                    ?: CANVAS_UA
                val extraHeaders = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
                Log.d(
                    TAG,
                    "Preparing canvas source=${canvas.source} headers=${headers.keys} clip=${clipStart ?: 0}..${clipEnd ?: -1}",
                )
                val customHttp = DefaultHttpDataSource.Factory()
                    .setUserAgent(userAgent)
                    .setAllowCrossProtocolRedirects(true)
                    .setDefaultRequestProperties(extraHeaders)
                val upstream = DefaultDataSource.Factory(context, customHttp)
                DefaultMediaSourceFactory(if (isHls) upstream else CanvasCache.dataSourceFactory(context, upstream))
            }
            isHls -> directMediaSourceFactory
            else -> cachedMediaSourceFactory
        }
        val youtubeLoop = canvas.source == CanvasSource.YOUTUBE_MV || canvas.source == CanvasSource.YOUTUBE_SHORTS
        if (youtubeLoop && !isHls) {
            // Queue the next pass on the same decoder so its clipped start is buffered before the seam.
            player.repeatMode = Player.REPEAT_MODE_ALL
            player.setMediaSources(listOf(sourceFactory.createMediaSource(item), sourceFactory.createMediaSource(item)))
        } else {
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.setMediaSource(sourceFactory.createMediaSource(item))
        }
        player.prepare()
        // Always re-apply playWhenReady on media source changes / fallback retries even if rendered stayed false
        player.playWhenReady = currentForeground && currentIsPlaying
    }

    LaunchedEffect(foreground, isPlaying, pausedForTransition, rendered) {
        // Allow ExoPlayer to decode the very first frame even during a sheet transition so the
        // canvas is immediately visible, then pause decoding while transitioning if needed.
        player.playWhenReady = foreground && isPlaying && (!pausedForTransition || !rendered)
    }

    LaunchedEffect(rendered) {
        reportRendered(rendered)
        if (!rendered || currentOnFrameCaptured == null) return@LaunchedEffect
        withFrameMillis { }
        val view = textureView ?: return@LaunchedEffect
        val bitmap = view.captureAt(frameCapturePx, clipAspect, contentMode, alignPortraitTop)
        if (bitmap != null) {
            currentOnFrameCaptured?.invoke(bitmap)
        }
    }

    LaunchedEffect(rendered, refreshFrameEveryMs, frameCapturePx, clipAspect, contentMode, alignPortraitTop) {
        val interval = refreshFrameEveryMs ?: return@LaunchedEffect
        if (!rendered || currentOnFrameCaptured == null) return@LaunchedEffect
        while (isActive) {
            delay(interval)
            val view = textureView ?: continue
            val bitmap = view.captureAt(frameCapturePx, clipAspect, contentMode, alignPortraitTop)
            if (bitmap != null) {
                currentOnFrameCaptured?.invoke(bitmap)
            }
        }
    }

    val alphaState = animateFloatAsState(
        targetValue = if (rendered) 1f else 0f,
        animationSpec = tween(durationMillis = 320),
        label = "canvasAlpha",
    )

    LaunchedEffect(Unit) {
        snapshotFlow { alphaState.value * currentPresentationAlpha() }.collect { reportCover(it) }
    }

    DisposableEffect(Unit) {
        onDispose {
            reportRendered(false)
            reportCover(0f)
            reportAspect(0f)
        }
    }

    // Avoid wrapping TextureView inside CompositingStrategy.Offscreen + BlendMode.DstIn (can blank
    // HWUI TextureView output on Android 14–17); render a non-destructive top gradient fade instead.
    Box(
        modifier = modifier.graphicsLayer {
            this.alpha = (alphaState.value * currentPresentationAlpha()).coerceIn(0f, 1f)
        },
    ) {
        AndroidView(
            factory = { viewContext ->
                TextureView(viewContext).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    isOpaque = false
                    // Let ExoPlayer own surfaceTextureListener exclusively so surface callbacks and
                    // frame buffer presentation never get wiped out on Android 14-17 HWUI.
                    player.setVideoTextureView(this)
                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                        (v as? TextureView)?.applyContentTransform(
                            clipAspect.takeIf { it > 0f } ?: 1f,
                            currentContentMode,
                            currentAlignPortraitTop,
                        )
                    }
                    textureView = this
                }
            },
            update = { view ->
                if (textureView !== view) {
                    textureView = view
                    player.setVideoTextureView(view)
                }
                if (view.width > 0 && view.height > 0) {
                    view.applyContentTransform(clipAspect, contentMode, alignPortraitTop)
                } else {
                    view.post { view.applyContentTransform(clipAspect, contentMode, alignPortraitTop) }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (bottomFade > 0.001f) {
            val fadeFraction = bottomFade.coerceIn(0.05f, 1f)
            val startStop = (1f - fadeFraction).coerceIn(0f, 0.92f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            startStop to Color.Transparent,
                            ((startStop + 1f) * 0.5f) to Color.Black.copy(alpha = 0.42f),
                            1.0f to Color.Black.copy(alpha = 0.86f),
                        ),
                    ),
            )
        }
    }
    }
}

private fun TextureView.captureAt(
    maxPx: Int,
    clipAspect: Float,
    contentMode: CanvasContentMode,
    alignPortraitTop: Boolean,
): Bitmap? {
    val viewWidth = width
    val viewHeight = height
    if (viewWidth <= 0 || viewHeight <= 0) return null
    val scale = maxPx.toFloat() / maxOf(viewWidth, viewHeight)
    return runCatching {
        val frame = if (scale >= 1f) {
            getBitmap()
        } else {
            getBitmap(
                (viewWidth * scale).roundToInt().coerceAtLeast(1),
                (viewHeight * scale).roundToInt().coerceAtLeast(1),
            )
        } ?: return null
        if (contentMode != CanvasContentMode.FIT_PORTRAIT || clipAspect >= 1f || clipAspect <= 0f) {
            return frame
        }

        val viewAspect = viewWidth.toFloat() / viewHeight
        val contentWidth = if (clipAspect < viewAspect) frame.height * clipAspect else frame.width.toFloat()
        val contentHeight = if (clipAspect < viewAspect) frame.height.toFloat() else frame.width / clipAspect
        val left = ceil((frame.width - contentWidth) / 2f).toInt().coerceIn(0, frame.width - 1)
        val top = if (alignPortraitTop) 0 else
            ceil((frame.height - contentHeight) / 2f).toInt().coerceIn(0, frame.height - 1)
        val right = (frame.width - left).coerceAtLeast(left + 1)
        val bottom = if (alignPortraitTop) contentHeight.toInt().coerceIn(1, frame.height) else
            (frame.height - top).coerceAtLeast(top + 1)
        val cropped = try {
            Bitmap.createBitmap(frame, left, top, right - left, bottom - top)
        } catch (error: RuntimeException) {
            frame.recycle()
            throw error
        }
        if (cropped !== frame) frame.recycle()
        cropped
    }.getOrNull()
}

private fun TextureView.applyContentTransform(
    clipAspect: Float,
    contentMode: CanvasContentMode,
    alignPortraitTop: Boolean,
): Boolean {
    val bounds = IntSize(width, height)
    val safeAspect = if (clipAspect.isFinite() && clipAspect > 0f) clipAspect else 1f
    if (bounds.width <= 0 || bounds.height <= 0) {
        setTransform(Matrix())
        return false
    }
    val viewAspect = bounds.width.toFloat() / bounds.height
    if (abs(safeAspect - viewAspect) < 0.01f) {
        setTransform(Matrix())
        return true
    }
    val pivotX = bounds.width / 2f
    val pivotY = if (alignPortraitTop && safeAspect < 1f) {
        0f
    } else bounds.height / 2f
    val matrix = Matrix().apply {
        val fit = contentMode == CanvasContentMode.FIT_PORTRAIT && safeAspect < 1f
        if (fit && safeAspect > viewAspect) {
            setScale(1f, viewAspect / safeAspect, pivotX, pivotY)
        } else if (fit) {
            setScale(safeAspect / viewAspect, 1f, pivotX, pivotY)
        } else if (safeAspect > viewAspect) {
            setScale(safeAspect / viewAspect, 1f, pivotX, pivotY)
        } else {
            setScale(1f, viewAspect / safeAspect, pivotX, pivotY)
        }
    }
    setTransform(matrix)
    return true
}

private fun mimeTypeOf(url: String): String? {
    val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
    return when {
        path.endsWith(".m3u8") || url.contains(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
        path.endsWith(".mp4") || url.contains(".mp4", ignoreCase = true) -> MimeTypes.VIDEO_MP4
        else -> null
    }
}

internal fun resolveCanvasPlaybackHeaders(
    canvas: CanvasArtwork,
    activeUrl: String,
): Map<String, String> {
    val isMvStream = canvas.source == CanvasSource.YOUTUBE_MV ||
        canvas.source == CanvasSource.YOUTUBE_SHORTS
    return if (isMvStream) {
        resolveYouTubeStreamHeaders(
            url = activeUrl,
            existingHeaders = canvas.requestHeaders,
        )
    } else {
        canvas.requestHeaders
    }
}
