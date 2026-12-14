package com.neonsong.app.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.session.MediaSession
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.net.wifi.WifiManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.util.UnstableApi
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.neonsong.app.MainActivity
import com.neonsong.app.R
import com.neonsong.app.data.download.TrackDownloadManager
import com.neonsong.app.data.watch.WatchQueueStore
import com.neonsong.app.ui.navigation.Screen
import com.neonsong.app.ui.watch.WatchEngineState
import com.neonsong.app.ui.watch.WatchPlaybackEngine
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Isolated foreground media service keeping YouTube Watch audio alive with the screen off or
 * while minimized to the docked Watch Mini-Player, without touching [MusicPlaybackService] or
 * Last.fm scrobbling stats.
 */
@AndroidEntryPoint
@UnstableApi
class WatchPlaybackService : Service() {

    @Inject
    lateinit var watchEngine: WatchPlaybackEngine

    @Inject
    lateinit var queueStore: WatchQueueStore

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSessionCompat? = null
    private var platformSessionToken: MediaSession.Token? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var artworkJob: Job? = null
    private var currentArtUrl: String? = null
    private var currentArtBitmap: Bitmap? = null
    private var isForegroundStarted = false
    private var lastNotificationSignature = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "NeonSong:WatchWakeLock",
        )?.apply { setReferenceCounted(false) }

        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wifiManager?.createWifiLock(wifiMode, "NeonSong:WatchWifiLock")
            ?.apply { setReferenceCounted(false) }

        mediaSession = MediaSessionCompat(this, "NeonSongWatchSession").apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS,
            )
            setCallback(
                object : MediaSessionCompat.Callback() {
                    override fun onPlay() = watchEngine.play()
                    override fun onPause() = watchEngine.pause()
                    override fun onSkipToNext() {
                        watchEngine.playNextInQueue()
                    }
                    override fun onSkipToPrevious() {
                        watchEngine.playPreviousInQueue()
                    }
                    override fun onSeekTo(pos: Long) = watchEngine.seekTo(pos)
                    override fun onFastForward() = watchEngine.seekBy(10_000L)
                    override fun onRewind() = watchEngine.seekBy(-10_000L)
                    override fun onStop() = watchEngine.stopAndClear()
                },
            )
            isActive = true
            platformSessionToken = sessionToken.token as? MediaSession.Token
        }

        scope.launch {
            combine(watchEngine.state, queueStore.queueState) { engine, queue -> engine to queue }
                .collect { (engine, queue) ->
                    handleStateUpdate(engine, hasNext = queue.hasNext, hasPrevious = queue.hasPrevious)
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> watchEngine.togglePlayPause()
            ACTION_PLAY -> watchEngine.play()
            ACTION_PAUSE -> watchEngine.pause()
            ACTION_NEXT -> watchEngine.playNextInQueue()
            ACTION_PREVIOUS -> watchEngine.playPreviousInQueue()
            ACTION_CLOSE -> {
                watchEngine.stopAndClear()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val state = watchEngine.state.value
                if (state.hasActiveVideo) {
                    ensureForeground(state)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        artworkJob?.cancel()
        runCatching {
            if (isForegroundStarted) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
                else @Suppress("DEPRECATION") stopForeground(true)
            }
        }
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun handleStateUpdate(state: WatchEngineState, hasNext: Boolean, hasPrevious: Boolean) {
        val video = state.currentVideo
        if (!state.hasActiveVideo || video == null) {
            releaseLocks()
            lastNotificationSignature = ""
            if (isForegroundStarted) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
                else @Suppress("DEPRECATION") stopForeground(true)
                isForegroundStarted = false
            }
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
            return
        }

        updateLocks(shouldHold = state.isPlaying || state.isBuffering)
        requestThumbnailIfNeeded(video.thumbnailUrl ?: "https://i.ytimg.com/vi/${video.videoId}/hqdefault.jpg")
        publishMediaSession(state, hasNext, hasPrevious)
        ensureForeground(state)

        val signature = "${video.videoId}|${video.title}|${video.channelName}|${state.isPlaying}|${state.isBuffering}|${currentArtUrl}|${currentArtBitmap != null}"
        if (signature != lastNotificationSignature) {
            val posted = runCatching {
                getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(state))
                true
            }.getOrDefault(false)
            if (posted) lastNotificationSignature = signature
        }
    }

    private fun ensureForeground(state: WatchEngineState) {
        if (isForegroundStarted) return
        val notification = buildNotification(state)
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.isSuccess
        isForegroundStarted = ok
    }

    private fun publishMediaSession(state: WatchEngineState, hasNext: Boolean, hasPrevious: Boolean) {
        val session = mediaSession ?: return
        val video = state.currentVideo ?: return
        val playbackState = when {
            state.isBuffering -> PlaybackStateCompat.STATE_BUFFERING
            state.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            state.isEnded -> PlaybackStateCompat.STATE_STOPPED
            else -> PlaybackStateCompat.STATE_PAUSED
        }
        var actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_FAST_FORWARD or
            PlaybackStateCompat.ACTION_REWIND or
            PlaybackStateCompat.ACTION_STOP
        if (hasNext) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
        if (hasPrevious || state.positionMs > 5_000L) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS

        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(playbackState, state.positionMs, if (state.isPlaying) state.playbackSpeed else 0f)
                .build(),
        )
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, video.videoId)
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, video.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, video.channelName)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "YouTube Watch")
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, state.durationMs.coerceAtLeast(0L))
                .apply {
                    currentArtBitmap?.takeUnless { it.isRecycled }?.let { bmp ->
                        putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bmp)
                    }
                }
                .build(),
        )
        session.setSessionActivity(openPlayerPendingIntent(state))
    }

    private fun requestThumbnailIfNeeded(url: String) {
        val clean = url.trim()
        if (clean.isBlank() || (clean == currentArtUrl && currentArtBitmap != null)) return
        currentArtUrl = clean
        artworkJob?.cancel()
        artworkJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                imageLoader.execute(
                    ImageRequest.Builder(this@WatchPlaybackService)
                        .data(clean)
                        .size(512)
                        .allowHardware(false)
                        .build(),
                )
            }
            if (clean != currentArtUrl) return@launch
            currentArtBitmap = (result as? SuccessResult)?.drawable?.toBitmap()
            lastNotificationSignature = ""
            val state = watchEngine.state.value
            val qs = queueStore.queueState.value
            if (state.hasActiveVideo) {
                publishMediaSession(state, qs.hasNext, qs.hasPrevious)
                runCatching {
                    getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(state))
                }
            }
        }
    }

    private fun buildNotification(state: WatchEngineState): Notification {
        val video = state.currentVideo
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        val mediaStyle = Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
        platformSessionToken?.let { mediaStyle.setMediaSession(it) }

        val playPauseIcon = if (state.isPlaying || state.isBuffering) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
        val playPauseTitle = if (state.isPlaying || state.isBuffering) "Pause" else "Play"

        return builder
            .setSmallIcon(R.drawable.ic_launcher_logo)
            .setContentTitle(video?.title ?: "YouTube Watch")
            .setContentText(video?.channelName ?: "Background playback")
            .setSubText("YouTube Watch")
            .setContentIntent(openPlayerPendingIntent(state))
            .setLargeIcon(currentArtBitmap?.takeUnless { it.isRecycled })
            .setOnlyAlertOnce(true)
            .setOngoing(state.isPlaying || state.isBuffering)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(mediaStyle)
            .addAction(
                Notification.Action.Builder(
                    R.drawable.ic_widget_skip_previous,
                    "Previous",
                    actionPendingIntent(ACTION_PREVIOUS, 101),
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    playPauseIcon,
                    playPauseTitle,
                    actionPendingIntent(ACTION_TOGGLE, 102),
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    R.drawable.ic_widget_skip_next,
                    "Next",
                    actionPendingIntent(ACTION_NEXT, 103),
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Close",
                    actionPendingIntent(ACTION_CLOSE, 104),
                ).build(),
            )
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            }
            .build()
    }

    private fun openPlayerPendingIntent(state: WatchEngineState): PendingIntent {
        val video = state.currentVideo
        val intent = Intent(this, MainActivity::class.java).apply {
            setClassName(this@WatchPlaybackService, "com.neonsong.app.NotificationEntry")
            action = ACTION_OPEN_WATCH_PLAYER
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (video != null) {
                putExtra(
                    TrackDownloadManager.EXTRA_NAVIGATE_TO,
                    Screen.WatchPlayer.createRoute(
                        videoId = video.videoId,
                        title = video.title,
                        channel = video.channelName,
                        thumbnailUrl = video.thumbnailUrl,
                    ),
                )
            }
        }
        return PendingIntent.getActivity(
            this,
            200,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, WatchPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun updateLocks(shouldHold: Boolean) {
        if (shouldHold) {
            runCatching {
                if (wakeLock?.isHeld == false) wakeLock?.acquire(4 * 60 * 60 * 1000L)
                if (wifiLock?.isHeld == false) wifiLock?.acquire()
            }
        } else {
            releaseLocks()
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "YouTube Watch Playback",
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = "Background audio and lockscreen controls for YouTube Watch videos"
                        setShowBadge(false)
                    },
                )
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "neonsong_watch_playback"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_OPEN_WATCH_PLAYER = "com.neonsong.app.ACTION_OPEN_WATCH_PLAYER"
        private const val ACTION_TOGGLE = "com.neonsong.app.WATCH_TOGGLE"
        private const val ACTION_PLAY = "com.neonsong.app.WATCH_PLAY"
        private const val ACTION_PAUSE = "com.neonsong.app.WATCH_PAUSE"
        private const val ACTION_NEXT = "com.neonsong.app.WATCH_NEXT"
        private const val ACTION_PREVIOUS = "com.neonsong.app.WATCH_PREVIOUS"
        private const val ACTION_CLOSE = "com.neonsong.app.WATCH_CLOSE"

        fun start(context: Context) {
            val intent = Intent(context, WatchPlaybackService::class.java)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, WatchPlaybackService::class.java)) }
        }
    }
}
