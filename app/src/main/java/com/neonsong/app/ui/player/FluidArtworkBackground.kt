package com.neonsong.app.ui.player

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.PowerManager
import android.util.LruCache
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.neonsong.app.data.artwork.ArtworkNormalizer
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.common.ArtworkViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.intellij.lang.annotations.Language
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

// Beat-synced frosted fluid background ported from Clash-Projects/LastWave-Native
// (BeatSyncFluidBackground + lowResBlurLayer): renders the rotating cover &
// quarter lobes onto a ~100dp frosted canvas stretched smoothly to fill the screen,
// while the live audio rhythm speeds up, dilates, pushes, and brightens each beat hit.
private const val FLOW_SATURATION = 2.0f
private const val FLOW_DIM = 0.70f
private const val FLOW_SIGMA_PX = 39.7f
private const val FLUID_CANVAS_DP = 100
private const val ROTATION_DEN = 0.034
private const val TOP_ROTATION = 1.2
private const val BOTTOM_ROTATION = 0.67
private const val CONTAINER_ROTATION = -0.6
private const val RHYTHM_STRENGTH = 0.85f
private const val SPEED_BOOST = 1.8f
private const val DILATION = 0.16f
private const val DISPLACEMENT = 0.065f
private const val LOBE_SCALE = 0.5f
private const val RHYTHM_BRIGHTNESS = 0.14f
private const val RHYTHM_CONTRAST = 0.32f
private const val RHYTHM_SATURATION = 0.28f
private const val RHYTHM_HIGHLIGHTS = 0.12f
private const val SHAPE_GAIN = 1.5f
private const val COLOR_GAIN = 0.5f

private const val ATTACK_MS = 35f
private const val RELEASE_MS = 180f

private const val COVER_MORPH_MS = 1400
private const val APPEAR_MS = 650
private const val LYRICS_DIM = 0.85f
private const val FRAME_INTERVAL_MS = 33L

private const val TEXTURE_PX = 256
private const val TEXTURE_CACHE = 6

@Language("AGSL")
private val FLOW_AGSL = """
uniform shader curArt;
uniform shader prevArt;
uniform float2 curSize;
uniform float2 prevSize;
uniform float2 viewSize;
uniform float3 angles;
uniform float3 motion;
uniform float3 lobes;
uniform float morph;
uniform float dim;
uniform float2 tone;
uniform float2 light;

float2 rotateAt(float2 p, float2 c, float a) {
    float co = cos(a), s = sin(a);
    p -= c;
    return float2(co * p.x + s * p.y, -s * p.x + co * p.y) + c;
}

float2 crop(float2 dims, float2 p, int q) {
    float2 size = q > 0 ? max(float2(1.0), floor(dims * 0.5)) : dims;
    float2 offset = q == 2 ? floor(dims * 0.5) : float2(0.0);
    p = (p - 0.5) * (min(size.x, size.y) / size) + 0.5;
    return clamp(offset + p * size, offset + 0.5, offset + size - 0.5);
}

half3 source(float2 p, int q) {
    half3 c = curArt.eval(crop(curSize, p, q)).rgb;
    if (morph < 0.999) c = mix(prevArt.eval(crop(prevSize, p, q)).rgb, c, half(morph));
    half l = dot(c, half3(0.213, 0.715, 0.072));
    return clamp(half3(l) + (c - half3(l)) * half($FLOW_SATURATION), 0.0, 1.0);
}

bool inside(float2 p) {
    return all(greaterThanEqual(p, float2(0.0))) && all(lessThan(p, float2(1.0)));
}

half4 main(float2 coord) {
    float side = max(viewSize.x, viewSize.y);
    float2 uv = (coord - (viewSize - side) * 0.5) / side;
    float2 field = (uv - 0.5) / (1.0 + motion.x) + 0.5 + motion.yz;
    half3 c = source(field, 0);
    float2 p = rotateAt(field, float2(0.5), angles.z);
    if (inside(p)) {
        float2 top = rotateAt(p - motion.yz * 0.6, float2(0.25), angles.x) / 0.5;
        top = (top - 0.5) / (1.0 + lobes.x + lobes.z) + 0.5;
        if (inside(top)) c = source(top, 1);
        float2 bottom = (rotateAt(p + motion.yz * 0.6, float2(0.75), angles.y) - 0.5) / 0.5;
        bottom = (bottom - 0.5) / (1.0 + lobes.y - lobes.z) + 0.5;
        if (inside(bottom)) c = source(bottom, 2);
    }
    if (tone.x > 0.0) c += half(tone.x) * c * (1.0 - c) * (2.0 * c - 1.0);
    if (tone.y > 0.0) {
        half l = dot(c, half3(0.213, 0.715, 0.072));
        c = clamp(half3(l) + (c - half3(l)) * half(1.0 + tone.y), 0.0, 1.0);
    }
    c *= half(dim);
    half l = dot(c, half3(0.213, 0.715, 0.072));
    c += c * (1.0 - c) * (half(light.x) + half(light.y) * smoothstep(0.02, 0.65, l));
    return half4(c, 1.0);
}
""".trimIndent()

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LastWaveFlowRenderer {
    private val shader = RuntimeShader(FLOW_AGSL)
    private val paint = Paint()
    private val shaders = HashMap<Bitmap, BitmapShader>(2)

    private fun shaderFor(bitmap: Bitmap): BitmapShader = shaders.getOrPut(bitmap) {
        BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }

    fun reset() {
        shaders.clear()
        paint.shader = null
    }

    fun render(
        canvas: android.graphics.Canvas,
        w: Float,
        h: Float,
        clock: Double,
        seed: Int,
        cur: Bitmap,
        prev: Bitmap,
        morph: Float,
        rhythm: Float,
        dim: Float,
    ) {
        if (w <= 0f || h <= 0f) return
        shaders.keys.retainAll { it === cur || it === prev }
        shader.setInputShader("curArt", shaderFor(cur))
        shader.setInputShader("prevArt", shaderFor(prev))
        shader.setFloatUniform("curSize", cur.width.toFloat(), cur.height.toFloat())
        shader.setFloatUniform("prevSize", prev.width.toFloat(), prev.height.toFloat())
        shader.setFloatUniform("viewSize", w, h)
        val top = turn(clock, TOP_ROTATION, seed, 0)
        val bottom = turn(clock, BOTTOM_ROTATION, seed, 1)
        val container = turn(clock, CONTAINER_ROTATION, seed, 2)
        shader.setFloatUniform("angles", top, bottom, container)
        val r = rhythm.coerceIn(0f, 1f) * RHYTHM_STRENGTH * SHAPE_GAIN
        val push = DISPLACEMENT * r
        shader.setFloatUniform("motion", DILATION * r, push * cos(container), push * sin(container))
        val lobe = LOBE_SCALE * r
        val glow = rhythm.coerceIn(0f, 1f) * RHYTHM_STRENGTH * COLOR_GAIN
        shader.setFloatUniform("lobes", lobe, lobe, lobe * sin(top - bottom))
        shader.setFloatUniform("morph", morph)
        shader.setFloatUniform("dim", dim)
        shader.setFloatUniform("tone", RHYTHM_CONTRAST * glow, RHYTHM_SATURATION * glow)
        shader.setFloatUniform("light", RHYTHM_BRIGHTNESS * glow, RHYTHM_HIGHLIGHTS * glow)
        paint.shader = shader
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    private fun turn(clock: Double, num: Double, seed: Int, index: Int): Float {
        val phase = ((seed ushr (index * 5)) and 0x1F) / 32.0
        return ((clock * num / ROTATION_DEN / 360.0 + phase) % 1.0 * 2 * PI).toFloat()
    }
}

@Composable
private fun Modifier.lowResBlurLayer(sigma: Float): Modifier {
    val cachedBlur = remember(sigma) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.CLAMP).asComposeRenderEffect()
            }.getOrNull()
        } else {
            null
        }
    }
    return layout { measurable, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val scale = (maxOf(w, h) / FLUID_CANVAS_DP.dp.toPx()).coerceAtLeast(1f)
        val sw = (w / scale).toInt().coerceAtLeast(1)
        val sh = (h / scale).toInt().coerceAtLeast(1)
        val placeable = measurable.measure(Constraints.fixed(sw, sh))
        layout(w, h) {
            placeable.placeWithLayer(0, 0) {
                scaleX = w.toFloat() / sw
                scaleY = h.toFloat() / sh
                transformOrigin = TransformOrigin(0f, 0f)
                renderEffect = cachedBlur
            }
        }
    }
}

private object FluidTextureCache {
    private val cache = LruCache<String, Bitmap>(TEXTURE_CACHE)
    private var isCallbacksRegistered = false

    fun get(key: String): Bitmap? = synchronized(cache) {
        cache.get(key)?.takeUnless { it.isRecycled }
    }

    fun put(key: String, bitmap: Bitmap) {
        synchronized(cache) { cache.put(key, bitmap) }
    }

    fun clear() {
        synchronized(cache) { cache.evictAll() }
    }

    fun initMemoryCallbacks(context: Context) {
        if (isCallbacksRegistered) return
        val app = context.applicationContext as? Application ?: return
        @Suppress("DEPRECATION")
        app.registerComponentCallbacks(
            object : ComponentCallbacks2 {
                override fun onConfigurationChanged(newConfig: Configuration) {}

                @Deprecated("Deprecated in Java", ReplaceWith("onTrimMemory(level)"))
                override fun onLowMemory() {
                    clear()
                }

                override fun onTrimMemory(level: Int) {
                    if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                        clear()
                    }
                }
            },
        )
        isCallbacksRegistered = true
    }
}

private val inFlightRequests = ConcurrentHashMap<String, Deferred<Bitmap?>>()

private suspend fun loadTexture(
    context: Context,
    url: String,
    preBlur: Boolean = false,
): Bitmap? = withContext(Dispatchers.IO) {
    FluidTextureCache.initMemoryCallbacks(context)
    val cacheKey = if (preBlur) "$url-preblurred" else url
    FluidTextureCache.get(cacheKey)?.let { return@withContext it }

    coroutineScope {
        val deferred = inFlightRequests.computeIfAbsent(cacheKey) {
            async(Dispatchers.IO) {
                try {
                    loadTextureInternal(context, url, preBlur, cacheKey)
                } finally {
                    inFlightRequests.remove(cacheKey)
                }
            }
        }
        deferred.await()
    }
}

private suspend fun loadTextureInternal(
    context: Context,
    url: String,
    preBlur: Boolean,
    cacheKey: String,
): Bitmap? {
    val request = ImageRequest.Builder(context)
        .data(url)
        .size(TEXTURE_PX)
        .allowHardware(false)
        .build()

    val result = try {
        context.imageLoader.execute(request)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    val drawable = (result as? SuccessResult)?.drawable ?: return null
    var bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
        drawable.bitmap
    } else {
        val bmp = Bitmap.createBitmap(TEXTURE_PX, TEXTURE_PX, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        drawable.setBounds(0, 0, TEXTURE_PX, TEXTURE_PX)
        drawable.draw(canvas)
        bmp
    }
    if (bitmap.isRecycled) return null

    if (preBlur) {
        bitmap = FastBlur.blurArtwork(bitmap, radius = 18, maxDimension = 64)
    }

    FluidTextureCache.put(cacheKey, bitmap)
    return bitmap
}

@Volatile
private var cachedFluidLowRam: Boolean? = null

@Composable
fun isFluidSupported(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false

    val context = LocalContext.current
    val view = LocalView.current

    if (view.isInEditMode) return false
    if (!view.isHardwareAccelerated) return false

    val isLowRam = cachedFluidLowRam ?: runCatching {
        (context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
            ?.isLowRamDevice == true
    }.getOrDefault(false).also { cachedFluidLowRam = it }
    return !isLowRam
}

private fun createFallbackColorFilter(): ColorFilter {
    val b = 0.62f
    val s = 1.72f
    val cm = 1.28f
    val co = -0.5f * 0.28f * 255f
    val lr = 0.2126f
    val lg = 0.7152f
    val lb = 0.0722f
    val invS = 1f - s
    return ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                (invS * lr + s) * b * cm, invS * lg * b * cm, invS * lb * b * cm, 0f, co,
                invS * lr * b * cm, (invS * lg + s) * b * cm, invS * lb * b * cm, 0f, co,
                invS * lr * b * cm, invS * lg * b * cm, (invS * lb + s) * b * cm, 0f, co,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
}

@Composable
fun FluidArtworkBackground(
    track: PlayableTrack,
    modifier: Modifier = Modifier,
    extraBlur: Boolean = false,
    rotatingBackgroundEnabled: Boolean = true,
    isPlaying: Boolean = true,
    beatLevel: State<Float>? = null,
    beatPhase: State<Float>? = null,
    artworkViewModel: ArtworkViewModel = hiltViewModel(),
    fallback: @Composable () -> Unit,
) {
    val fluidSupported = isFluidSupported()
    if (!rotatingBackgroundEnabled || !fluidSupported) {
        Box(modifier) {
            fallback()
        }
        return
    }

    val context = LocalContext.current
    val embeddedUrl = track.artworkUrl
    val isReal = remember(embeddedUrl) { ArtworkNormalizer.isRealImage(embeddedUrl) }
    val key = remember(track.title, track.artist) { ArtworkNormalizer.cacheKey(track.title, track.artist) }
    val resolvedUrl by remember(key) {
        artworkViewModel.resolved.map { it[key] }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = artworkViewModel.resolved.value[key])

    val localCover = embeddedUrl?.startsWith("file://") == true
    LaunchedEffect(key, localCover) {
        if (!localCover && !isReal && resolvedUrl.isNullOrBlank()) {
            artworkViewModel.resolve(track.title, track.artist)
        }
    }

    val artworkUrl = when {
        localCover -> embeddedUrl
        !resolvedUrl.isNullOrBlank() -> resolvedUrl
        isReal -> ArtworkNormalizer.upscaleYoutubeArtwork(embeddedUrl)
        else -> null
    }

    val agslRenderer = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { LastWaveFlowRenderer() }.getOrNull()
        } else {
            null
        }
    }

    val cachedInitialBitmap = remember(artworkUrl, agslRenderer == null) {
        artworkUrl?.let { FluidTextureCache.get(if (agslRenderer == null) "$it-preblurred" else it) }
    }

    var current by remember { mutableStateOf<Bitmap?>(cachedInitialBitmap) }
    LaunchedEffect(cachedInitialBitmap) {
        if (cachedInitialBitmap != null && current !== cachedInitialBitmap) {
            current = cachedInitialBitmap
        }
    }
    var previous by remember { mutableStateOf<Bitmap?>(null) }
    val morph = remember { Animatable(1f) }
    val appear = remember { Animatable(if (cachedInitialBitmap != null) 1f else 0f) }
    val showFallback by remember {
        derivedStateOf { appear.value < 0.999f || current == null }
    }
    val seed = remember(track.videoId, track.title, track.artist) {
        ((track.videoId?.hashCode() ?: track.title.hashCode()) * 31) xor track.artist.hashCode()
    }

    DisposableEffect(Unit) {
        onDispose {
            agslRenderer?.reset()
        }
    }

    LaunchedEffect(artworkUrl, agslRenderer == null) {
        val url = artworkUrl?.takeIf { it.isNotBlank() }
        if (url == null) {
            if (current != null) {
                appear.animateTo(0f, tween(340, easing = FastOutSlowInEasing))
                current = null
                previous = null
            }
            return@LaunchedEffect
        }
        val bitmap = loadTexture(context, url, preBlur = (agslRenderer == null)) ?: return@LaunchedEffect
        val showing = current?.takeIf { !it.isRecycled }
        current = bitmap
        if (showing != null && showing !== bitmap) {
            previous = showing
            morph.snapTo(0f)
            try {
                morph.animateTo(1f, tween(COVER_MORPH_MS, easing = FastOutSlowInEasing))
            } finally {
                previous = null
            }
        }
    }

    LaunchedEffect(current != null) {
        if (current != null) {
            appear.animateTo(1f, tween(APPEAR_MS, easing = FastOutSlowInEasing))
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val powerManager = remember(context) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    val isScreenInteractive = powerManager?.isInteractive ?: true
    val motionActive = current != null &&
        isPlaying &&
        lifecycleState.isAtLeast(Lifecycle.State.RESUMED) &&
        isScreenInteractive

    var clockNanos by remember { mutableLongStateOf(0L) }
    var clock by remember { mutableDoubleStateOf(0.0) }
    var rhythmEnvelope by remember { mutableFloatStateOf(0f) }
    val currentBeatState by rememberUpdatedState(beatLevel)

    LaunchedEffect(motionActive) {
        if (!motionActive) {
            rhythmEnvelope = 0f
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        while (isActive) {
            delay(FRAME_INTERVAL_MS)
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceIn(0.001f, 0.1f)
            last = now
            val target = (currentBeatState?.value ?: 0f).coerceIn(0f, 1f)
            val dtMs = dt * 1000f
            val tau = if (target > rhythmEnvelope) ATTACK_MS else RELEASE_MS
            rhythmEnvelope = (rhythmEnvelope + (target - rhythmEnvelope) * (1f - exp(-dtMs / tau))).coerceIn(0f, 1f)
            clock += dt * (1f + SPEED_BOOST * rhythmEnvelope * RHYTHM_STRENGTH * SHAPE_GAIN)
            clockNanos = now
        }
    }

    val fallbackFilter = remember { createFallbackColorFilter() }
    var cachedCurBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cachedCurImage by remember { mutableStateOf<ImageBitmap?>(null) }

    Box(modifier) {
        if (showFallback) {
            fallback()
        }
        if (current == null) return@Box
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = appear.value }
                .lowResBlurLayer(FLOW_SIGMA_PX)
                .drawBehind {
                    @Suppress("UNUSED_VARIABLE") val frame = clockNanos
                    val cur = current?.takeIf { !it.isRecycled } ?: return@drawBehind
                    val prv = previous?.takeIf { !it.isRecycled } ?: cur

                    if (agslRenderer != null) {
                        drawIntoCanvas { canvas ->
                            agslRenderer.render(
                                canvas = canvas.nativeCanvas,
                                w = size.width,
                                h = size.height,
                                clock = clock,
                                seed = seed,
                                cur = cur,
                                prev = prv,
                                morph = morph.value,
                                rhythm = if (motionActive) rhythmEnvelope else 0f,
                                dim = if (extraBlur) FLOW_DIM * LYRICS_DIM else FLOW_DIM,
                            )
                        }
                    } else {
                        if (cur !== cachedCurBitmap) {
                            cachedCurBitmap = cur
                            cachedCurImage = cur.asImageBitmap()
                        }
                        val img = cachedCurImage ?: return@drawBehind
                        val scale = 1f + (if (motionActive) rhythmEnvelope * 0.14f else 0f)
                        val longest = maxOf(size.width, size.height) * sqrt(2f) * scale
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val deg = ((clock * 14.0) % 360.0).toFloat()
                        rotate(degrees = deg, pivot = Offset(cx, cy)) {
                            drawImage(
                                image = img,
                                dstOffset = IntOffset((cx - longest / 2f).toInt(), (cy - longest / 2f).toInt()),
                                dstSize = IntSize(longest.toInt().coerceAtLeast(1), longest.toInt().coerceAtLeast(1)),
                                alpha = 1f,
                                colorFilter = fallbackFilter,
                            )
                        }
                    }
                },
        )
    }
}
