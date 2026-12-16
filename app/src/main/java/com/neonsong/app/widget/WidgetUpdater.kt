package com.neonsong.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TAG = "WidgetUpdater"
private const val ART_FILE_NAME = "widget_now_playing_art.png"
// Partial progress updates send only an Int (0 bitmaps) -> 3s cadence is silky smooth with zero launcher lag
private const val PROGRESS_TICK_MS = 3_000L
private const val PROGRESS_STEPS = 200

object WidgetUpdater {

    @Volatile
    var animationFrame: Int = 0
        private set

    @Volatile
    var memoryArtBitmap: Bitmap? = null
        internal set

    /** Shared scope reused by widget receivers (prevents per-broadcast scope leaks). */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var tickerJob: Job? = null

    @Volatile
    private var lastPushedStep: Int = -1

    /** Starts a lightweight, screen-aware progress ticker while music is playing (idempotent). */
    fun startWaveAnimation(context: Context) {
        synchronized(this) {
            if (tickerJob?.isActive == true) return
            val app = context.applicationContext
            val powerManager = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            tickerJob = scope.launch {
                while (isActive) {
                    delay(PROGRESS_TICK_MS)
                    val snapshot = WidgetSnapshot.read(app)
                    if (!snapshot.hasSession || !snapshot.isPlaying) {
                        stopWaveAnimation()
                        return@launch
                    }
                    // Never wake Binder / Launcher while screen is off
                    if (powerManager?.isInteractive == false) continue

                    val fraction = readLiveFraction(app, snapshot.progress)
                    val step = (fraction * PROGRESS_STEPS).toInt().coerceIn(0, PROGRESS_STEPS)
                    if (step == lastPushedStep) continue
                    lastPushedStep = step

                    if (!pushProgressOnly(app, fraction)) {
                        stopWaveAnimation()
                        return@launch
                    }
                }
            }
        }
    }

    /** Stops the widget ticker. */
    fun stopWaveAnimation() {
        synchronized(this) {
            tickerJob?.cancel()
            tickerJob = null
            lastPushedStep = -1
        }
    }

    /** Stops the ticker when the last player widget is removed. */
    fun stopIfNoWidgets(context: Context) {
        if (!hasPlacedWidgets(context.applicationContext)) {
            stopWaveAnimation()
        }
    }

    private fun hasPlacedWidgets(context: Context): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context)
        PlayerWidget.entries.any {
            manager.getAppWidgetIds(ComponentName(context, it.provider)).isNotEmpty()
        }
    }.getOrDefault(false)

    private val publishMutex = Mutex()

    suspend fun publish(
        context: Context,
        title: String,
        artist: String,
        album: String?,
        sourceApp: String,
        sourcePackage: String,
        art: Bitmap?,
        isPlaying: Boolean,
    ) = publishMutex.withLock {
        val app = context.applicationContext
        memoryArtBitmap = art
        val fraction = readLiveFraction(app, 0f)
        lastPushedStep = (fraction * PROGRESS_STEPS).toInt().coerceIn(0, PROGRESS_STEPS)

        val baseSnapshot = WidgetSnapshot(
            title = title,
            artist = artist,
            album = album.orEmpty(),
            sourceApp = sourceApp,
            sourcePackage = sourcePackage,
            artPath = null,
            isPlaying = isPlaying,
            hasSession = true,
            progress = fraction,
        )
        // Write snapshot BEFORE pushing so title/artist always match the new in-memory art (zero mismatch flash)
        WidgetSnapshot.write(app, baseSnapshot)
        val hasWidgets = pushAll(app, eqFrame = 0, progressOverride = fraction)

        // Persist scaled 256px artwork only when widgets are actually placed (memoryArtBitmap covers instant placement)
        if (hasWidgets) {
            val artPath = art?.let { writeArt(app, it) }
            if (artPath != null) {
                WidgetSnapshot.write(app, baseSnapshot.copy(artPath = artPath))
            }
        }

        if (isPlaying && hasWidgets) startWaveAnimation(app) else stopWaveAnimation()
    }

    suspend fun clear(context: Context) = publishMutex.withLock {
        val app = context.applicationContext
        memoryArtBitmap = null
        stopWaveAnimation()
        val current = WidgetSnapshot.read(app)
        WidgetSnapshot.write(
            app,
            current.copy(artPath = null, isPlaying = false, hasSession = false, progress = 0f),
        )
        pushAll(app)
    }

    suspend fun setPlaying(context: Context, isPlaying: Boolean) = publishMutex.withLock {
        val app = context.applicationContext
        val current = WidgetSnapshot.read(app)
        if (!current.hasSession) return@withLock
        val fraction = readLiveFraction(app, current.progress)
        lastPushedStep = (fraction * PROGRESS_STEPS).toInt().coerceIn(0, PROGRESS_STEPS)
        WidgetSnapshot.write(
            app,
            current.copy(isPlaying = isPlaying, progress = fraction),
        )
        val hasWidgets = pushAll(app, eqFrame = 0, progressOverride = fraction)
        if (isPlaying && hasWidgets) startWaveAnimation(app) else stopWaveAnimation()
    }

    suspend fun sync(context: Context) {
        val app = context.applicationContext
        val hasWidgets = pushAll(app)
        val snapshot = WidgetSnapshot.read(app)
        if (hasWidgets && snapshot.hasSession && snapshot.isPlaying) {
            startWaveAnimation(app)
        }
    }

    suspend fun refreshTheme(context: Context) {
        pushAll(context.applicationContext)
    }

    internal fun updateWidgetIds(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
        widget: PlayerWidget,
        eqFrame: Int? = 0,
        progress: Float? = null,
    ) {
        val app = context.applicationContext
        val art = memoryArtBitmap
        for (id in ids) {
            runCatching {
                val views = when (widget) {
                    PlayerWidget.STANDARD -> WidgetViews.build(app, id, eqFrame, progress, art)
                    PlayerWidget.OBSIDIAN -> ObsidianWidgetViews.build(app, id, eqFrame, progress, art)
                    PlayerWidget.AURA -> AuraWidgetViews.build(app, id, eqFrame, progress, art)
                    else -> PlayerWidgetViews.build(app, widget, progress, art)
                }
                manager.updateAppWidget(id, views)
            }.onFailure { Log.w(TAG, "Unable to update $widget", it) }
        }
    }

    private inline fun forPlacedWidgets(
        context: Context,
        update: (AppWidgetManager, PlayerWidget, IntArray) -> Unit,
    ): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        var placed = false
        for (widget in PlayerWidget.entries) {
            runCatching {
                val ids = manager.getAppWidgetIds(ComponentName(context, widget.provider))
                if (ids.isNotEmpty()) {
                    placed = true
                    update(manager, widget, ids)
                }
            }.onFailure { Log.w(TAG, "Widget refresh failed for $widget", it) }
        }
        return placed
    }

    private fun pushAll(context: Context, eqFrame: Int? = null, progressOverride: Float? = null) =
        forPlacedWidgets(context) { manager, widget, ids ->
            updateWidgetIds(context, manager, ids, widget, eqFrame, progressOverride)
        }

    private fun pushProgressOnly(context: Context, progress: Float) =
        forPlacedWidgets(context) { manager, widget, ids ->
            for (id in ids) {
                val partial = when (widget) {
                    PlayerWidget.STANDARD -> WidgetViews.buildProgressOnly(context, id, progress)
                    PlayerWidget.OBSIDIAN -> ObsidianWidgetViews.buildProgressOnly(context, id, progress)
                    PlayerWidget.AURA -> AuraWidgetViews.buildProgressOnly(context, id, progress)
                    else -> PlayerWidgetViews.progress(context, widget, progress)
                }
                manager.partiallyUpdateAppWidget(id, partial)
            }
        }

    private fun readLiveFraction(context: Context, fallback: Float): Float = runCatching {
        val controller = WidgetActions.resolveController(context) ?: return fallback
        val state = controller.playbackState ?: return fallback
        val duration = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        if (duration <= 0L) return fallback
        val position = if (state.state == PlaybackState.STATE_PLAYING) {
            state.position + (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime)
        } else {
            state.position
        }
        (position.toFloat() / duration).coerceIn(0f, 1f)
    }.getOrDefault(fallback)

    @Synchronized
    private fun writeArt(context: Context, bitmap: Bitmap): String? = runCatching {
        val file = File(context.filesDir, ART_FILE_NAME)
        val pending = File(context.filesDir, "$ART_FILE_NAME.pending")
        val largest = maxOf(bitmap.width, bitmap.height)
        val cached = if (largest <= 256) bitmap else {
            val scale = 256f / largest
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        }
        FileOutputStream(pending).use { out -> cached.compress(Bitmap.CompressFormat.PNG, 90, out) }
        if (cached !== bitmap) cached.recycle()
        if (!pending.renameTo(file)) {
            pending.copyTo(file, overwrite = true)
            pending.delete()
        }
        file.absolutePath
    }.onFailure { Log.w(TAG, "failed to cache widget art", it) }.getOrNull()
}
