package com.neonsong.app.playback.cast

import com.neonsong.app.data.music.SyncedVideoStreamBundle
import com.neonsong.app.data.music.YouTubeVideoStream
import com.neonsong.app.data.watch.WatchAudioStream
import com.neonsong.app.data.watch.WatchPlaybackSelection
import com.neonsong.app.data.watch.WatchPlaybackSourceSelector
import com.neonsong.app.data.watch.WatchStreamBundle
import com.neonsong.app.data.watch.WatchVideoStream
import com.neonsong.app.playback.MusicPlayerState
import java.util.Locale
import kotlin.math.abs

internal data class CastMusicChromecastMedia(
    val primaryUrl: String,
    val mimeType: String,
    val requestHeaders: Map<String, String>,
    val videoStream: YouTubeVideoStream?,
    val qualityBadge: String,
    val isHls: Boolean = false,
)

internal data class CastWatchChromecastMedia(
    val primaryUrl: String,
    val mimeType: String,
    val requestHeaders: Map<String, String>,
    val isVideo: Boolean,
    val qualityBadge: String,
)

internal data class CastWatchTvMedia(
    val videoStream: WatchVideoStream?,
    val pairedAudioStream: WatchAudioStream?,
    val hlsUrl: String?,
    val qualityBadge: String,
)

/**
 * Pure Kotlin stream selection, high-res artwork upgrading, and Audiophile/Video quality badge helpers
 * shared by Google Cast (`CC1AD845`), the TV Web Receiver (`/tv`), and `PlayerCastSheet`.
 */
internal object CastMediaHelpers {

    fun formatMusicAudioQualityBadge(state: MusicPlayerState): String {
        val codec = state.audioCodec?.trim()?.takeIf { it.isNotEmpty() }
        val lowerCodec = codec?.lowercase().orEmpty()
        val rateText = state.samplingRateKHz
            ?.takeIf { it > 0.0 }
            ?.let { khz ->
                if (abs(khz - khz.toInt()) < 0.05) "${khz.toInt()} kHz"
                else String.format(Locale.US, "%.1f kHz", khz)
            }
        val bitDepthText = state.bitDepth?.takeIf { it > 0 }?.let { "$it-bit" }

        if (lowerCodec.contains("atmos") || lowerCodec.contains("eac3") || lowerCodec.contains("ec-3")) {
            return buildList {
                add("DOLBY ATMOS")
                state.bitrateKbps?.takeIf { it > 0 }?.let { add("${it} kbps") }
            }.joinToString(" • ")
        }

        if (state.isLossless || lowerCodec.contains("flac") || lowerCodec.contains("alac") || lowerCodec.contains("hi-res")) {
            val base = buildList {
                bitDepthText?.let(::add)
                rateText?.let(::add)
                add(if (lowerCodec.contains("alac")) "ALAC" else "FLAC")
            }.joinToString(" • ")
            return if (state.bitDepth != null && state.bitDepth >= 24) "$base Hi-Res" else "$base Lossless"
        }

        val cleanCodec = when {
            lowerCodec.contains("opus") -> "OPUS"
            lowerCodec.contains("aac") || lowerCodec.contains("mp4a") -> "AAC"
            lowerCodec.contains("mp3") -> "MP3"
            lowerCodec.contains("vorbis") -> "OGG"
            else -> codec?.uppercase() ?: "HQ AUDIO"
        }
        val parts = buildList {
            add(cleanCodec)
            state.bitrateKbps?.takeIf { it > 0 }?.let { add("${it} kbps") }
            rateText?.let(::add)
        }
        return parts.joinToString(" • ")
    }

    fun formatMusicVideoQualityBadge(stream: YouTubeVideoStream?, audioState: MusicPlayerState): String {
        if (stream == null) return formatMusicAudioQualityBadge(audioState)
        val res = stream.displayQuality
        val codec = stream.codecLabel
        val parts = buildList {
            add(res)
            codec?.let(::add)
            if (audioState.isLossless) add("Synced Audio")
        }
        return parts.joinToString(" • ")
    }

    fun formatWatchQualityBadge(
        selection: WatchPlaybackSelection?,
        videoStream: WatchVideoStream? = selection?.videoStream,
        audioStream: WatchAudioStream? = selection?.audioStream,
        isLive: Boolean = false,
        hlsUrl: String? = selection?.hlsUrl,
    ): String {
        if (isLive && !hlsUrl.isNullOrBlank()) return "LIVE • HLS"
        if (videoStream != null) {
            val parts = buildList {
                add(videoStream.displayQuality)
                add(videoStream.codecLabel)
                if (!videoStream.isVideoOnly) {
                    add("Muxed")
                } else if (audioStream != null) {
                    add(if (audioStream.isOpus) "Opus Audio" else "AAC Audio")
                }
            }
            return parts.joinToString(" • ")
        }
        if (audioStream != null) {
            val kbps = (audioStream.bitrate / 1000).takeIf { it > 0 }?.let { "$it kbps" }
            return listOfNotNull(if (audioStream.isOpus) "OPUS" else "AAC", kbps).joinToString(" • ")
        }
        return "Auto"
    }

    /**
     * Picks an audio-bearing stream for casting Music Video to Google Chromecast (`CC1AD845`).
     * Never selects video-only adaptive DASH streams so Google TV never plays silent video.
     */
    fun selectCastMusicVideoForChromecast(
        bundle: SyncedVideoStreamBundle?,
        audioState: MusicPlayerState,
        preferredHeight: Int? = null,
    ): CastMusicChromecastMedia? =
        selectCastMusicVideoCandidatesForChromecast(bundle, audioState, preferredHeight).firstOrNull()

    /**
     * Returns all ranked audio-bearing candidates (progressive MP4 muxed first, alternate muxed,
     * then HLS) so CastHub can verify upstream reachability and fall back cleanly instead of
     * sending an expired/blocked stream to Google TV.
     */
    fun selectCastMusicVideoCandidatesForChromecast(
        bundle: SyncedVideoStreamBundle?,
        audioState: MusicPlayerState,
        preferredHeight: Int? = null,
    ): List<CastMusicChromecastMedia> {
        if (bundle == null) return emptyList()
        val muxedPool = (bundle.muxedCastStreams + bundle.availableStreams.filter { it.hasAudio })
            .distinctBy { it.url }

        val orderedMuxed = muxedPool.sortedByDescending { stream ->
            val h = stream.height ?: 0
            val mime = stream.mimeType.orEmpty().lowercase()
            val codecScore = when {
                stream.codecLabel == "H.264" || mime.contains("mp4") -> 100
                else -> 0
            }
            val heightScore = if (preferredHeight != null && preferredHeight > 0) {
                if (h == preferredHeight) 2_000 else 1_000 - abs(h - preferredHeight) * 10
            } else {
                h * 10
            }
            heightScore + codecScore + ((stream.bitrate ?: 0) / 10_000)
        }

        val results = ArrayList<CastMusicChromecastMedia>(orderedMuxed.size + 1)
        for (stream in orderedMuxed) {
            val mime = stream.mimeType?.substringBefore(';')?.takeIf { it.isNotBlank() } ?: "video/mp4"
            results += CastMusicChromecastMedia(
                primaryUrl = stream.url,
                mimeType = mime,
                requestHeaders = stream.requestHeaders,
                videoStream = stream,
                qualityBadge = "${stream.displayQuality}${stream.codecLabel?.let { " • $it" } ?: ""} • Audio+Video",
                isHls = false,
            )
        }

        if (!bundle.hlsUrl.isNullOrBlank()) {
            results += CastMusicChromecastMedia(
                primaryUrl = bundle.hlsUrl,
                mimeType = "application/x-mpegurl",
                requestHeaders = emptyMap(),
                videoStream = null,
                qualityBadge = "HD HLS • Audio+Video",
                isHls = true,
            )
        }
        return results
    }

    /**
     * Picks the best high-res hardware video stream for `/tv` Web Display (which pairs video+audio).
     */
    fun selectCastMusicVideoStream(
        bundle: SyncedVideoStreamBundle?,
        preferredHeight: Int? = null,
    ): YouTubeVideoStream? {
        if (bundle == null) return null
        val candidates = bundle.availableStreams.ifEmpty { listOf(bundle.defaultStream) }
        val h264Mp4 = candidates.filter {
            val mime = it.mimeType.orEmpty().lowercase()
            val codec = it.codecLabel
            (mime.contains("mp4") || codec == "H.264") && !codec.equals("AV1", ignoreCase = true)
        }.ifEmpty {
            candidates.filter { it.isHardwareFriendlyCodec }.ifEmpty { candidates }
        }

        if (preferredHeight != null && preferredHeight > 0) {
            h264Mp4.filter { it.height == preferredHeight }
                .maxByOrNull { (if (it.codecLabel == "H.264") 100 else 0) + (if (it.is60Fps) 10 else 0) + ((it.bitrate ?: 0) / 10_000) }
                ?.let { return it }
        }

        return h264Mp4.maxByOrNull { s ->
            val h = s.height ?: 0
            val resScore = when (h) {
                1080 -> 110
                720 -> 100
                480 -> 70
                360 -> 50
                else -> if (h > 1080) 80 else 30
            }
            val codecBonus = when (s.codecLabel) {
                "H.264" -> 30
                "HEVC" -> 12
                "VP9" -> 8
                else -> 0
            }
            resScore + codecBonus + (if (s.is60Fps && h <= 1080) 4 else 0)
        } ?: bundle.fastStartStream
    }

    /**
     * Selects a single playable stream URL for Google Chromecast (`CC1AD845`).
     * Chromecast `MediaInfo` requires a muxed (`!isVideoOnly`) MP4 container or HLS stream.
     */
    fun selectCastWatchMediaForChromecast(
        bundle: WatchStreamBundle,
        preferredHeight: Int? = null,
        preferredAudioTrackKey: String? = null,
    ): CastWatchChromecastMedia? {
        if (bundle.isLive && !bundle.hlsUrl.isNullOrBlank()) {
            return CastWatchChromecastMedia(
                primaryUrl = bundle.hlsUrl,
                mimeType = "application/x-mpegurl",
                requestHeaders = emptyMap(),
                isVideo = true,
                qualityBadge = "LIVE • HLS",
            )
        }

        val muxedVideos = bundle.videoStreams.filter { !it.isVideoOnly }
        val chosenMuxed = if (preferredHeight != null && preferredHeight > 0) {
            muxedVideos.filter { it.height == preferredHeight }
                .maxByOrNull { (if (it.codecLabel == "H.264" || it.mimeType?.contains("mp4", true) == true) 10_000_000 else 0) + it.bitrate }
                ?: muxedVideos.maxByOrNull { stream ->
                    val h = stream.height ?: 0
                    val diff = abs(h - preferredHeight)
                    -diff * 100 + (if (stream.codecLabel == "H.264" || stream.mimeType?.contains("mp4", true) == true) 50 else 0)
                }
        } else {
            muxedVideos.maxByOrNull { stream ->
                val h = stream.height ?: 0
                val codecBonus = if (stream.codecLabel == "H.264" || stream.mimeType?.contains("mp4", true) == true) 20_000 else 0
                h * 10 + codecBonus + (stream.bitrate / 10_000)
            }
        }

        if (chosenMuxed != null) {
            val mime = chosenMuxed.mimeType?.substringBefore(';')?.takeIf { it.isNotBlank() } ?: "video/mp4"
            return CastWatchChromecastMedia(
                primaryUrl = chosenMuxed.url,
                mimeType = mime,
                requestHeaders = chosenMuxed.requestHeaders,
                isVideo = true,
                qualityBadge = formatWatchQualityBadge(null, videoStream = chosenMuxed, audioStream = null),
            )
        }

        if (!bundle.hlsUrl.isNullOrBlank()) {
            return CastWatchChromecastMedia(
                primaryUrl = bundle.hlsUrl,
                mimeType = "application/x-mpegurl",
                requestHeaders = emptyMap(),
                isVideo = true,
                qualityBadge = "HLS Adaptive",
            )
        }

        val fallbackAudio = WatchPlaybackSourceSelector.selectBestAudioStream(
            streams = bundle.audioStreams,
            preferredAudioTrackKey = preferredAudioTrackKey,
        ) ?: return null

        val mime = fallbackAudio.mimeType.substringBefore(';').takeIf { it.isNotBlank() }
            ?: if (fallbackAudio.isOpus) "audio/webm" else "audio/mp4"
        return CastWatchChromecastMedia(
            primaryUrl = fallbackAudio.url,
            mimeType = mime,
            requestHeaders = fallbackAudio.requestHeaders,
            isVideo = false,
            qualityBadge = formatWatchQualityBadge(null, videoStream = null, audioStream = fallbackAudio),
        )
    }

    /**
     * Selects crispest playback streams for the Neon Song TV Web Display (`/tv`),
     * supporting both single-URL muxed streams and dual `<video>` + `<audio>` (e.g. 1080p60/4K DASH).
     */
    fun selectCastWatchMediaForTvWeb(
        bundle: WatchStreamBundle,
        selection: WatchPlaybackSelection?,
        preferredHeight: Int? = null,
        preferredAudioTrackKey: String? = null,
    ): CastWatchTvMedia {
        val effective = selection ?: WatchPlaybackSourceSelector.selectStreamsForQuality(
            bundle = bundle,
            preferredHeight = preferredHeight,
            preferMeteredAutoCap = false,
            preferredAudioTrackKey = preferredAudioTrackKey,
        )
        // Prefer browser-safe codecs (H.264/VP9/AV1) & AAC M4A audio for wide Smart TV browser compatibility
        val vStream = effective.videoStream
        val aStream = if (vStream?.isVideoOnly == true) {
            val nonOpusPreferred = bundle.audioStreams
                .filter { !it.isOpus }
                .let { pool ->
                    if (preferredAudioTrackKey.isNullOrBlank()) pool
                    else pool.filter { it.trackKey == preferredAudioTrackKey }.ifEmpty { pool }
                }
                .maxByOrNull { it.bitrate }
            nonOpusPreferred ?: effective.audioStream
        } else {
            null
        }
        return CastWatchTvMedia(
            videoStream = vStream,
            pairedAudioStream = aStream,
            hlsUrl = effective.hlsUrl,
            qualityBadge = formatWatchQualityBadge(
                selection = effective,
                videoStream = vStream,
                audioStream = aStream ?: effective.audioStream,
                isLive = bundle.isLive,
                hlsUrl = effective.hlsUrl,
            ),
        )
    }

    fun upgradeArtworkUrl(rawUrl: String?): String? {
        val clean = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (clean.contains("googleusercontent.com", ignoreCase = true) ||
            clean.contains("ggpht.com", ignoreCase = true)
        ) {
            return clean.replace(GOOGLE_SIZE_SUFFIX_REGEX, "=w1200-h1200-l90-rj")
        }
        val ytMatch = YT_THUMB_REGEX.find(clean)
        if (ytMatch != null) {
            val videoId = ytMatch.groupValues[1]
            return "https://i.ytimg.com/vi/$videoId/hq720.jpg"
        }
        return clean
    }

    private val GOOGLE_SIZE_SUFFIX_REGEX = Regex("""=[whs]\d+[^\s"']*""")
    private val YT_THUMB_REGEX = Regex("""https?://i(?:9)?\.ytimg\.com/vi(?:_webp)?/([^/]+)/(?:default|mqdefault|hqdefault|sddefault)\.(?:jpg|webp)(?:\?.*)?$""")
}
