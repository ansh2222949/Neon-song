package com.neonsong.app.playback.cast

import android.graphics.Color
import android.net.Uri
import android.util.Log
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.TextTrackStyle
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class CastMediaRequest(
    val streamUrl: String,
    val mimeType: String,
    val title: String,
    val artist: String,
    val album: String?,
    val qualityBadge: String,
    val artworkUrl: String?,
    val vttUrl: String?,
    val vttEnabled: Boolean,
    val isVideo: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val playbackSpeed: Float,
    val autoplay: Boolean,
    val customMetaJson: String? = null,
    val customLyricsJson: String? = null,
)

/**
 * Low-level Google Cast (`CastContext` / `CastSession` / `RemoteMediaClient`) transport controller.
 * Supports music audio, music video, Watch video, WebVTT caption track switching, and custom
 * JSON messaging over [CUSTOM_NAMESPACE] (`urn:x-cast:com.neonsong.app`).
 */
internal class CastPlayback(
    private val scope: CoroutineScope,
    private val castContext: CastContext,
    private val listener: Listener,
) {
    interface Listener {
        fun onChromecastAttached(deviceName: String, isResumingSameSession: Boolean)
        fun onChromecastStatusUpdated(
            playing: Boolean,
            buffering: Boolean,
            positionMs: Long,
            durationMs: Long,
            speed: Float,
        )
        fun onChromecastTrackEnded()
        fun onChromecastError(message: String)
        fun onChromecastDetached()
    }

    private var session: CastSession? = null
    private var client: RemoteMediaClient? = null
    private var loadJob: Job? = null
    private var contentId: String? = null
    private var attachedVttTrack: Boolean = false
    private var requestedPlaying = true
    private var loading = false
    private var lastLoggedPlayerState: Int = MediaStatus.PLAYER_STATE_UNKNOWN

    val active: Boolean get() = session != null && session?.isConnected == true
    val connectedDeviceName: String? get() = session?.takeIf { it.isConnected }?.castDevice?.friendlyName

    private val callback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = updateState()
        override fun onMetadataUpdated() = updateState()
    }

    private val progress = RemoteMediaClient.ProgressListener { _, _ -> updateState() }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, id: String) = attach(session)
        override fun onSessionResumed(session: CastSession, suspended: Boolean) = attach(session)
        override fun onSessionEnded(session: CastSession, error: Int) {
            Log.i(TAG, "onSessionEnded error=$error sameSession=${this@CastPlayback.session == session}")
            if (this@CastPlayback.session == session) detach()
        }
        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            Log.w(TAG, "onSessionResumeFailed error=$error")
            onSessionEnded(session, error)
        }
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            Log.w(TAG, "onSessionStartFailed error=$error")
            listener.onChromecastError("Could not connect to Chromecast ($error)")
        }
        override fun onSessionSuspended(session: CastSession, reason: Int) {
            Log.w(TAG, "onSessionSuspended reason=$reason")
            if (this@CastPlayback.session != session) return
            loadJob?.cancel()
            if (loading) contentId = null
            loading = false
            listener.onChromecastError("Chromecast connection interrupted")
        }
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, id: String) = Unit
    }

    fun initialize() {
        castContext.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
        castContext.sessionManager.currentCastSession?.takeIf { it.isConnected }?.let(::attach)
    }

    private fun attach(newSession: CastSession) {
        val resuming = session != null && session?.sessionId == newSession.sessionId
        Log.i(TAG, "attach sessionId=${newSession.sessionId} device=${newSession.castDevice?.friendlyName} resuming=$resuming")
        client?.unregisterCallback(callback)
        client?.removeProgressListener(progress)
        session = newSession
        client = newSession.remoteMediaClient
        client?.registerCallback(callback)
        client?.addProgressListener(progress, 150)

        val currentRemoteId = client?.mediaInfo?.contentId
        if (resuming && contentId != null && currentRemoteId == contentId) {
            updateState()
            listener.onChromecastAttached(
                deviceName = newSession.castDevice?.friendlyName ?: "Chromecast",
                isResumingSameSession = true,
            )
            return
        }
        listener.onChromecastAttached(
            deviceName = newSession.castDevice?.friendlyName ?: "Chromecast",
            isResumingSameSession = false,
        )
    }

    fun load(buildRequest: suspend () -> CastMediaRequest?) {
        val remote = client ?: run {
            listener.onChromecastError("Chromecast is unavailable")
            return
        }
        loadJob?.cancel()
        contentId = null
        loading = true
        lastLoggedPlayerState = MediaStatus.PLAYER_STATE_UNKNOWN
        loadJob = scope.launch(Dispatchers.Main.immediate) {
            try {
                val request = buildRequest()
                if (request == null) {
                    loading = false
                    listener.onChromecastError("Could not resolve Cast media stream")
                    return@launch
                }
                contentId = request.streamUrl
                requestedPlaying = request.autoplay
                Log.i(
                    TAG,
                    "Loading on Chromecast: isVideo=${request.isVideo}, mime=${request.mimeType}, vttOn=${request.vttEnabled}, posMs=${request.positionMs}",
                )
                executeLoad(remote, request, includeVttTrack = request.vttUrl != null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Chromecast load threw exception", error)
                loading = false
                contentId = null
                listener.onChromecastError(error.message ?: "Could not cast media")
            }
        }
    }

    private fun buildLoadRequest(
        request: CastMediaRequest,
        includeVttTrack: Boolean,
        autoplay: Boolean,
    ): MediaLoadRequestData {
        val mediaType = if (request.isVideo) {
            MediaMetadata.MEDIA_TYPE_MOVIE
        } else {
            MediaMetadata.MEDIA_TYPE_MUSIC_TRACK
        }
        val metadata = MediaMetadata(mediaType).apply {
            putString(MediaMetadata.KEY_TITLE, request.title)
            putString(MediaMetadata.KEY_ARTIST, request.artist)
            if (request.qualityBadge.isNotBlank()) {
                putString(MediaMetadata.KEY_SUBTITLE, request.qualityBadge)
            }
            val albumLine = when {
                !request.isVideo && !request.album.isNullOrBlank() && request.qualityBadge.isNotBlank() ->
                    "${request.album} • ${request.qualityBadge.substringBefore(" • Neon Song")}"
                !request.isVideo && request.qualityBadge.isNotBlank() ->
                    request.qualityBadge.substringBefore(" • Neon Song")
                else -> request.album
            }
            albumLine?.takeIf { it.isNotBlank() }?.let {
                putString(MediaMetadata.KEY_ALBUM_TITLE, it)
            }
            request.artworkUrl?.takeIf {
                it.startsWith("https://", ignoreCase = true) ||
                    it.startsWith("http://", ignoreCase = true)
            }?.let { addImage(WebImage(Uri.parse(it))) }
        }

        val tracks = if (includeVttTrack && request.vttUrl != null) {
            listOf(
                MediaTrack.Builder(LYRICS_TRACK_ID, MediaTrack.TYPE_TEXT)
                    .setContentId(request.vttUrl)
                    .setContentType("text/vtt")
                    .setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
                    .setName("Synced Lyrics")
                    .setLanguage("en")
                    .build(),
            )
        } else {
            emptyList()
        }

        val textStyle = TextTrackStyle().apply {
            fontScale = 1.15f
            foregroundColor = Color.WHITE
            backgroundColor = Color.argb(145, 8, 10, 18)
            windowType = TextTrackStyle.WINDOW_TYPE_ROUNDED
            windowColor = Color.argb(145, 8, 10, 18)
            windowCornerRadius = 12
            edgeType = TextTrackStyle.EDGE_TYPE_DROP_SHADOW
            edgeColor = Color.argb(210, 0, 0, 0)
            fontGenericFamily = TextTrackStyle.FONT_FAMILY_SANS_SERIF
        }

        val mediaBuilder = MediaInfo.Builder(request.streamUrl)
            .setContentType(request.mimeType.substringBefore(';').ifBlank { "audio/mpeg" })
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setMetadata(metadata)
            .apply {
                if (request.durationMs > 0L) setStreamDuration(request.durationMs)
                if (tracks.isNotEmpty()) {
                    setMediaTracks(tracks)
                    setTextTrackStyle(textStyle)
                }
            }

        return MediaLoadRequestData.Builder()
            .setMediaInfo(mediaBuilder.build())
            .setAutoplay(autoplay)
            .setCurrentTime(request.positionMs.coerceAtLeast(0L))
            .setPlaybackRate(request.playbackSpeed.toDouble().coerceIn(0.5, 2.0))
            .apply {
                if (tracks.isNotEmpty()) {
                    setActiveTrackIds(if (request.vttEnabled) longArrayOf(LYRICS_TRACK_ID) else longArrayOf())
                }
            }
            .build()
    }

    private fun executeLoad(
        remote: RemoteMediaClient,
        request: CastMediaRequest,
        includeVttTrack: Boolean,
    ) {
        attachedVttTrack = includeVttTrack && request.vttUrl != null
        val autoplayAtLoad = requestedPlaying
        val loadRequest = buildLoadRequest(request, includeVttTrack, autoplayAtLoad)
        remote.load(loadRequest).setResultCallback { result ->
            if (contentId != request.streamUrl) return@setResultCallback
            if (!result.status.isSuccess) {
                Log.w(
                    TAG,
                    "Chromecast LOAD failed (includeVtt=$includeVttTrack): code=${result.status.statusCode}, msg=${result.status.statusMessage}",
                )
                if (includeVttTrack) {
                    Log.i(TAG, "Retrying Chromecast LOAD without WebVTT track")
                    executeLoad(remote, request, includeVttTrack = false)
                } else {
                    loading = false
                    contentId = null
                    listener.onChromecastError(
                        "Chromecast could not play media (${result.status.statusCode})",
                    )
                }
                return@setResultCallback
            }
            loading = false
            Log.i(TAG, "Chromecast LOAD succeeded (includeVtt=$includeVttTrack)")
            request.customMetaJson?.let(::sendCustomMessage)
            request.customLyricsJson?.let(::sendCustomMessage)
            if (requestedPlaying != autoplayAtLoad) {
                if (requestedPlaying) remote.play() else remote.pause()
            } else {
                updateState()
            }
        }
    }

    fun play(): Boolean {
        requestedPlaying = true
        if (!loading && contentId != null && client?.hasMediaSession() == true) {
            client?.play()
            return true
        }
        return false
    }

    fun pause() {
        requestedPlaying = false
        client?.pause()
    }

    fun setSpeed(speed: Float) {
        client?.setPlaybackRate(speed.toDouble().coerceIn(0.5, 2.0))
    }

    fun seek(positionMs: Long): Boolean {
        if (loading || contentId == null || client?.hasMediaSession() != true) {
            return false
        }
        client?.seek(MediaSeekOptions.Builder().setPosition(positionMs.coerceAtLeast(0L)).build())
        return true
    }

    fun setCaptionsActive(enabled: Boolean) {
        val remote = client ?: return
        if (loading || !attachedVttTrack || remote.hasMediaSession() != true) return
        val ids = if (enabled) longArrayOf(LYRICS_TRACK_ID) else longArrayOf()
        runCatching { remote.setActiveMediaTracks(ids) }
    }

    fun refreshCaptionsAfterUpdate() {
        val remote = client ?: return
        if (loading || !attachedVttTrack || remote.hasMediaSession() != true) return
        runCatching {
            remote.setActiveMediaTracks(longArrayOf()).setResultCallback {
                if (attachedVttTrack && client?.hasMediaSession() == true) {
                    runCatching { remote.setActiveMediaTracks(longArrayOf(LYRICS_TRACK_ID)) }
                }
            }
        }
    }

    fun sendCustomMessage(jsonPayload: String) {
        val s = session?.takeIf { it.isConnected } ?: return
        runCatching { s.sendMessage(CUSTOM_NAMESPACE, jsonPayload) }
    }

    fun hasLoadedContent(): Boolean = contentId != null && client?.hasMediaSession() == true

    fun disconnect() = castContext.sessionManager.endCurrentSession(true)

    private fun updateState() {
        val remote = client ?: return
        val expected = contentId ?: return
        if (loading || remote.mediaInfo?.contentId != expected) return
        val playerState = remote.playerState
        if (playerState != lastLoggedPlayerState) {
            lastLoggedPlayerState = playerState
            Log.i(TAG, "state=$playerState idle=${remote.idleReason} pos=${remote.approximateStreamPosition} dur=${remote.streamDuration}")
        }
        if (remote.isPlaying || remote.isPaused) requestedPlaying = remote.isPlaying
        listener.onChromecastStatusUpdated(
            playing = remote.isPlaying,
            buffering = remote.isBuffering,
            positionMs = remote.approximateStreamPosition,
            durationMs = remote.streamDuration,
            speed = remote.mediaStatus?.playbackRate?.toFloat() ?: 1f,
        )
        if (remote.playerState == MediaStatus.PLAYER_STATE_IDLE) {
            when (remote.idleReason) {
                MediaStatus.IDLE_REASON_FINISHED -> {
                    contentId = null
                    listener.onChromecastTrackEnded()
                }
                MediaStatus.IDLE_REASON_ERROR -> {
                    Log.w(TAG, "Chromecast IDLE_REASON_ERROR customData=${remote.mediaStatus?.customData}")
                    contentId = null
                    listener.onChromecastError("This media could not be played on Chromecast")
                }
            }
        }
    }

    private fun detach() {
        loadJob?.cancel()
        client?.unregisterCallback(callback)
        client?.removeProgressListener(progress)
        client = null
        session = null
        contentId = null
        attachedVttTrack = false
        loading = false
        listener.onChromecastDetached()
    }

    companion object {
        private const val TAG = "CastPlayback"
        const val CUSTOM_NAMESPACE = "urn:x-cast:com.neonsong.app"
        const val LYRICS_TRACK_ID = 1L
    }
}
