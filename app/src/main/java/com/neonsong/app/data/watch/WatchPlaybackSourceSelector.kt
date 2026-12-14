package com.neonsong.app.data.watch

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Pure Kotlin playback stream selector and SponsorBlock segment matcher
 * for the standalone general YouTube Watch Player.
 */
object WatchPlaybackSourceSelector {
    private const val CELLULAR_FAST_START_MAX_BITRATE_BPS = 2_500_000
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Picks the best video + compatible audio stream pair for the given quality target.
     * - If `preferredHeight == null` (Auto), picks up to 1080p (or 720p on metered connections)
     *   preferring hardware-friendly codecs (H.264 / VP9 / HEVC).
     * - DASH `videoOnly` streams are always paired with the highest-quality compatible audio track
     *   so ExoPlayer can merge them seamlessly via `MergingMediaSource`.
     */
    fun selectStreamsForQuality(
        bundle: WatchStreamBundle,
        preferredHeight: Int?,
        preferMeteredAutoCap: Boolean = false,
        preferredAudioTrackKey: String? = null,
    ): WatchPlaybackSelection {
        val bestAudio = selectBestAudioStream(
            streams = bundle.audioStreams,
            preferredAudioTrackKey = preferredAudioTrackKey,
        )
        val playableVideos = bundle.videoStreams.filter { stream ->
            !stream.isVideoOnly || bestAudio != null
        }

        if (bundle.isLive && !bundle.hlsUrl.isNullOrBlank() && preferredHeight == null) {
            return WatchPlaybackSelection(
                videoStream = null,
                audioStream = null,
                hlsUrl = bundle.hlsUrl,
                selectedAudioTrackKey = null,
            )
        }

        if (playableVideos.isEmpty()) {
            return WatchPlaybackSelection(
                videoStream = null,
                audioStream = bestAudio,
                hlsUrl = bundle.hlsUrl,
                selectedAudioTrackKey = bestAudio?.trackKey,
            )
        }

        val targetVideo = if (preferredHeight == null || preferredHeight <= 0) {
            val autoCeiling = if (preferMeteredAutoCap) 720 else 1080
            // Portrait Shorts use 1080x1920 where height=1920; compare on the short edge so 1080p Shorts aren't dropped to 360p!
            val underCeiling = playableVideos.filter { (it.effectiveTierHeight() ?: 720) <= autoCeiling }
            if (preferMeteredAutoCap && underCeiling.isEmpty()) {
                // Only oversized streams exist (>720p): pick the lowest tier & bitrate for fastest cellular start.
                playableVideos.minWithOrNull(
                    compareBy<WatchVideoStream> { it.effectiveTierHeight() ?: Int.MAX_VALUE }
                        .thenByDescending { codecSmoothnessScore(it) }
                        .thenBy { if (it.is60Fps) 1 else 0 }
                        .thenBy { it.bitrate },
                ) ?: playableVideos.first()
            } else {
                val basePool = underCeiling.ifEmpty { playableVideos }
                val pool = if (preferMeteredAutoCap) {
                    basePool.filter { it.bitrate <= 0 || it.bitrate <= CELLULAR_FAST_START_MAX_BITRATE_BPS }
                        .ifEmpty { basePool }
                } else {
                    basePool
                }
                pool.maxWithOrNull(
                    compareBy<WatchVideoStream> { it.effectiveTierHeight() ?: 0 }
                        .thenBy { codecSmoothnessScore(it) }
                        .thenBy { if (preferMeteredAutoCap && it.is60Fps) 0 else if (it.is60Fps) 1 else 0 }
                        .thenBy { if (preferMeteredAutoCap) -it.bitrate else it.bitrate },
                ) ?: playableVideos.first()
            }
        } else {
            val exactMatches = playableVideos.filter { it.height == preferredHeight || it.effectiveTierHeight() == preferredHeight }
            if (exactMatches.isNotEmpty()) {
                exactMatches.maxWithOrNull(
                    compareBy<WatchVideoStream> { codecSmoothnessScore(it) }
                        .thenBy { if (it.is60Fps) 1 else 0 }
                        .thenBy { it.bitrate },
                )!!
            } else {
                playableVideos.minWithOrNull(
                    compareBy<WatchVideoStream> { abs((it.effectiveTierHeight() ?: 0) - preferredHeight) }
                        .thenByDescending { codecSmoothnessScore(it) },
                ) ?: playableVideos.first()
            }
        }

        val pairedAudio = if (targetVideo.isVideoOnly) {
            selectBestAudioForVideo(
                video = targetVideo,
                audioStreams = bundle.audioStreams,
                preferredAudioTrackKey = preferredAudioTrackKey,
            ) ?: bestAudio
        } else {
            null
        }

        return WatchPlaybackSelection(
            videoStream = targetVideo,
            audioStream = pairedAudio,
            hlsUrl = if (bundle.isLive) bundle.hlsUrl else null,
            selectedAudioTrackKey = pairedAudio?.trackKey,
        )
    }

    /**
     * Lists distinct audio tracks sorted with the creator's Original track first and auto-dubbed tracks last.
     */
    fun availableAudioTracks(bundle: WatchStreamBundle): List<WatchAudioStream> {
        if (bundle.audioStreams.isEmpty()) return emptyList()
        return bundle.audioStreams
            .groupBy { it.trackKey }
            .values
            .mapNotNull { group ->
                group.maxWithOrNull(
                    compareBy<WatchAudioStream> { audioTrackPriority(it) }
                        .thenBy { if (!it.isOpus) 1 else 0 }
                        .thenBy { it.bitrate },
                )
            }
            .sortedWith(
                compareByDescending<WatchAudioStream> { audioTrackPriority(it) }
                    .thenBy { it.displayLabel.lowercase() },
            )
    }

    /**
     * Selects all distinct user-selectable resolutions descending (`2160`, `1440`, `1080`, `720`, ...),
     * hiding unplayable video-only tiers if no audio track exists.
     */
    fun availableHeights(bundle: WatchStreamBundle): List<Int> {
        val hasAudio = bundle.audioStreams.isNotEmpty()
        return bundle.videoStreams
            .filter { !it.isVideoOnly || hasAudio }
            .mapNotNull { it.height }
            .distinct()
            .sortedDescending()
    }

    fun selectBestAudioStream(
        streams: List<WatchAudioStream>,
        preferredAudioTrackKey: String? = null,
    ): WatchAudioStream? {
        if (streams.isEmpty()) return null
        val targetPool = filterPoolForAudioTrack(streams, preferredAudioTrackKey)
        // Prefer original audio track first, then M4A (AAC-LC) at top bitrate for widest HW compatibility
        return targetPool.maxWithOrNull(
            compareBy<WatchAudioStream> { audioTrackPriority(it) }
                .thenBy { if (!it.isOpus) 1 else 0 }
                .thenBy { it.bitrate },
        )
    }

    private fun selectBestAudioForVideo(
        video: WatchVideoStream,
        audioStreams: List<WatchAudioStream>,
        preferredAudioTrackKey: String? = null,
    ): WatchAudioStream? {
        if (audioStreams.isEmpty()) return null
        val trackPool = filterPoolForAudioTrack(audioStreams, preferredAudioTrackKey)
        val isMp4Video = video.mimeType.orEmpty().contains("mp4", ignoreCase = true)
        val matchedContainer = if (isMp4Video) {
            trackPool.filter { it.mimeType.contains("mp4", ignoreCase = true) || !it.isOpus }
        } else {
            trackPool.filter { it.isOpus || it.mimeType.contains("webm", ignoreCase = true) }
        }
        return (matchedContainer.ifEmpty { trackPool })
            .maxWithOrNull(
                compareBy<WatchAudioStream> { audioTrackPriority(it) }
                    .thenBy { it.bitrate },
            )
    }

    private fun filterPoolForAudioTrack(
        streams: List<WatchAudioStream>,
        preferredAudioTrackKey: String?,
    ): List<WatchAudioStream> {
        if (!preferredAudioTrackKey.isNullOrBlank()) {
            val matched = streams.filter { it.trackKey == preferredAudioTrackKey }
            if (matched.isNotEmpty()) return matched
        }
        val originals = streams.filter { it.isExplicitlyOriginal }
        if (originals.isNotEmpty()) return originals
        val nonDubbed = streams.filter { !it.isExplicitlyDubbed && it.trackKind != WatchAudioTrackKind.SECONDARY }
        if (nonDubbed.isNotEmpty()) return nonDubbed
        return streams
    }

    private fun audioTrackPriority(stream: WatchAudioStream): Int = when {
        stream.isExplicitlyOriginal -> 4
        stream.isExplicitlyDubbed -> 0
        stream.trackKind == WatchAudioTrackKind.UNKNOWN -> 3
        stream.trackKind == WatchAudioTrackKind.SECONDARY -> 2
        else -> 1
    }

    private fun codecSmoothnessScore(stream: WatchVideoStream): Int = when (stream.codecLabel) {
        "H.264" -> 3
        "VP9", "HEVC" -> 2
        "HD" -> 1
        else -> 0 // AV1 software decode on mid-range devices often stalls high-FPS playback
    }

    private fun WatchVideoStream.effectiveTierHeight(): Int? {
        val h = height
        val w = width
        return if (w != null && h != null && h > w) w else h
    }

    /**
     * Parses a SponsorBlock `/api/skipSegments` JSON array response.
     */
    fun parseSponsorBlockSegments(jsonBody: String?): List<SponsorSegment> {
        val clean = jsonBody?.trim().orEmpty()
        if (clean.isBlank() || clean == "Not Found" || !clean.startsWith("[")) return emptyList()
        return runCatching {
            val array = json.parseToJsonElement(clean).jsonArray
            parseSponsorBlockArray(array)
        }.getOrDefault(emptyList())
    }

    private fun parseSponsorBlockArray(array: JsonArray): List<SponsorSegment> =
        array.mapNotNull { elem ->
            val obj = elem.jsonObject
            val action = obj["actionType"]?.jsonPrimitive?.content ?: "skip"
            if (action != "skip") return@mapNotNull null
            val seg = obj["segment"] as? JsonArray ?: return@mapNotNull null
            if (seg.size < 2) return@mapNotNull null
            val startSec = (seg[0] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val endSec = (seg[1] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val startMs = (startSec * 1000.0).roundToLong().coerceAtLeast(0L)
            val endMs = (endSec * 1000.0).roundToLong().coerceAtLeast(0L)
            if (endMs - startMs < 750L) return@mapNotNull null
            val category = obj["category"]?.jsonPrimitive?.content ?: "sponsor"
            val uuid = obj["UUID"]?.jsonPrimitive?.content ?: "$category-$startMs-$endMs"
            SponsorSegment(
                uuid = uuid,
                startMs = startMs,
                endMs = endMs,
                category = category,
                actionType = action,
            )
        }.sortedBy { it.startMs }

    /**
     * Returns a SponsorSegment currently overlapping [positionMs] that has not yet been
     * auto-skipped or undone in this viewing session.
     */
    fun findActiveSponsorSegment(
        positionMs: Long,
        segments: List<SponsorSegment>,
        ignoredSegmentUuids: Set<String>,
    ): SponsorSegment? {
        if (positionMs < 0L || segments.isEmpty()) return null
        return segments.firstOrNull { segment ->
            val isOpeningHookOrIntro = segment.startMs < 3_000L &&
                segment.category.lowercase() !in setOf("sponsor", "selfpromo")
            segment.uuid !in ignoredSegmentUuids &&
                !isOpeningHookOrIntro &&
                positionMs >= segment.startMs &&
                positionMs < (segment.endMs - 300L)
        }
    }
}
