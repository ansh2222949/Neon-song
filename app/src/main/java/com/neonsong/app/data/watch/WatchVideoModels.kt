package com.neonsong.app.data.watch

import androidx.compose.runtime.Immutable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.serialization.Serializable
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler

/**
 * Top-level mode switchers inside the isolated YouTube Watch Hub.
 */
enum class WatchHomeMode(val label: String) {
    FOR_YOU("For You"),
    SUBSCRIPTIONS("Subscriptions"),
    SHORTS("Shorts"),
    LIBRARY("Library"),
    EXPLORE("Explore"),
}

/**
 * Curated general YouTube Watch categories kept completely separate from Music recommendations.
 */
enum class WatchCategory(
    val id: String,
    val label: String,
    val defaultQuery: String,
) {
    TRENDING("trending", "Trending", "trending videos india today"),
    GAMING("gaming", "Gaming", "gaming new videos"),
    COMEDY("comedy", "Comedy & Creators", "indian youtube comedy creators latest"),
    TECH("tech", "Tech", "tech reviews gadgets explained"),
    PODCASTS("podcasts", "Podcasts", "full podcast episode interview"),
    SCIENCE("science", "Science & Docs", "science documentary explained"),
    MOVIES("movies", "Movies & Trailers", "official movie trailer 4k"),
    SPORTS("sports", "News & Sports", "sports match highlights news today"),
}

/**
 * Search filters applied only inside general YouTube Watch search (`Eg...` params).
 */
enum class WatchSearchFilter(
    val label: String,
    val innerTubeParams: String?,
) {
    ALL("All", null),
    VIDEOS("Videos", "EgIQAQ%3D%3D"),
    CHANNELS("Channels", "EgIQAg%3D%3D"),
    PLAYLISTS("Playlists", "EgIQAw%3D%3D"),
    LIVE("Live", "EgJAAQ%3D%3D"),
}

enum class WatchChannelTabKind(val label: String) {
    VIDEOS("Videos"),
    SHORTS("Shorts"),
    LIVE("Live"),
    PLAYLISTS("Playlists"),
    POSTS("Posts"),
}

enum class WatchLikeStatus {
    NONE,
    LIKE,
    DISLIKE,
}

/**
 * Lightweight video card metadata used in the Watch Home feed, Search results, Channels, Playlists, and Related feed.
 */
@Immutable
@Serializable
data class WatchVideoItem(
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String? = null,
    val channelAvatarUrl: String? = null,
    val isVerifiedChannel: Boolean = false,
    val thumbnailUrl: String? = null,
    val durationSeconds: Int? = null,
    val durationText: String? = null,
    val viewCountText: String? = null,
    val publishedTimeText: String? = null,
    val isLive: Boolean = false,
    val isShort: Boolean = false,
)

@Immutable
@Serializable
data class WatchChannelSummary(
    val channelId: String,
    val name: String,
    val handle: String? = null,
    val url: String = "",
    val avatarUrl: String? = null,
    val subscriberCountText: String? = null,
    val videoCountText: String? = null,
    val description: String? = null,
    val isVerified: Boolean = false,
)

@Immutable
@Serializable
data class WatchPlaylistSummary(
    val playlistId: String,
    val title: String,
    val author: String? = null,
    val authorChannelId: String? = null,
    val videoCountText: String? = null,
    val videoCount: Int? = null,
    val thumbnailUrl: String? = null,
)

sealed interface WatchSearchEntity {
    val stableKey: String

    data class Video(val item: WatchVideoItem) : WatchSearchEntity {
        override val stableKey: String = "v_${item.videoId}"
    }

    data class Channel(val item: WatchChannelSummary) : WatchSearchEntity {
        override val stableKey: String = "c_${item.channelId}_${item.name}"
    }

    data class Playlist(val item: WatchPlaylistSummary) : WatchSearchEntity {
        override val stableKey: String = "p_${item.playlistId}"
    }

    data class Post(val item: WatchPostItem) : WatchSearchEntity {
        override val stableKey: String = "post_${item.postId}"
    }
}

@Immutable
@Serializable
data class WatchPostPollChoice(
    val text: String,
    val voteRatio: Float? = null,
    val votePercentageText: String? = null,
    val imageUrl: String? = null,
    val isSelected: Boolean = false,
)

@Immutable
@Serializable
data class WatchPostItem(
    val postId: String,
    val authorName: String,
    val authorChannelId: String? = null,
    val authorChannelUrl: String? = null,
    val authorAvatarUrl: String? = null,
    val isVerified: Boolean = false,
    val publishedTimeText: String? = null,
    val text: String = "",
    val images: List<String> = emptyList(),
    val attachedVideo: WatchVideoItem? = null,
    val pollChoices: List<WatchPostPollChoice> = emptyList(),
    val totalPollVotesText: String? = null,
    val likeCountText: String? = null,
    val commentCountText: String? = null,
)

@Immutable
data class WatchMixedSearchPage(
    val entities: List<WatchSearchEntity>,
    val continuationToken: String? = null,
)

@Immutable
data class WatchSearchPage(
    val items: List<WatchVideoItem>,
    val continuationToken: String? = null,
)

@Immutable
data class WatchHomeFeedPage(
    val videos: List<WatchVideoItem>,
    val posts: List<WatchPostItem> = emptyList(),
    val feedEntries: List<WatchSearchEntity> = emptyList(),
    val continuationToken: String? = null,
)

@Immutable
data class WatchSubscriptionsFeedPage(
    val channels: List<WatchChannelSummary>,
    val videos: List<WatchVideoItem>,
    val posts: List<WatchPostItem> = emptyList(),
    val continuationToken: String? = null,
)

@Immutable
data class WatchAccountLibrary(
    val watchLaterCountText: String? = null,
    val likedVideosCountText: String? = null,
    val historyVideos: List<WatchVideoItem> = emptyList(),
    val playlists: List<WatchPlaylistSummary> = emptyList(),
    val followedChannels: List<WatchChannelSummary> = emptyList(),
)

data class WatchChannelTabContent(
    val tabKind: WatchChannelTabKind,
    val videos: List<WatchVideoItem> = emptyList(),
    val playlists: List<WatchPlaylistSummary> = emptyList(),
    val posts: List<WatchPostItem> = emptyList(),
    val linkHandler: ListLinkHandler? = null,
    val nextPage: Page? = null,
    val continuationToken: String? = null,
) {
    val canLoadMore: Boolean
        get() = (linkHandler != null && nextPage != null) || !continuationToken.isNullOrBlank()
}

data class WatchChannelDetail(
    val channelId: String,
    val name: String,
    val handle: String? = null,
    val url: String = "",
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val subscriberCountText: String? = null,
    val description: String = "",
    val isVerified: Boolean = false,
    val isSubscribed: Boolean = false,
    val availableTabs: List<WatchChannelTabKind> = emptyList(),
    val tabHandlers: Map<WatchChannelTabKind, ListLinkHandler> = emptyMap(),
    val initialTab: WatchChannelTabKind = WatchChannelTabKind.VIDEOS,
    val initialTabContent: WatchChannelTabContent = WatchChannelTabContent(WatchChannelTabKind.VIDEOS),
)

data class WatchPlaylistDetail(
    val playlistId: String,
    val title: String,
    val author: String? = null,
    val authorChannelId: String? = null,
    val authorAvatarUrl: String? = null,
    val thumbnailUrl: String? = null,
    val description: String = "",
    val totalCount: Int? = null,
    val videos: List<WatchVideoItem> = emptyList(),
    val isBookmarked: Boolean = false,
    val continuationToken: String? = null,
    val newPipeUrl: String? = null,
    val newPipeNextPage: Page? = null,
) {
    val canLoadMore: Boolean
        get() = !continuationToken.isNullOrBlank() || (!newPipeUrl.isNullOrBlank() && newPipeNextPage != null)
}

@Immutable
data class WatchCommentItem(
    val commentId: String,
    val authorName: String,
    val authorAvatarUrl: String? = null,
    val authorChannelUrl: String? = null,
    val isVerified: Boolean = false,
    val isChannelOwner: Boolean = false,
    val isPinned: Boolean = false,
    val isHearted: Boolean = false,
    val publishedTimeText: String? = null,
    val text: String,
    val likeCountText: String? = null,
    val replyCount: Int = 0,
)

data class WatchCommentsPage(
    val comments: List<WatchCommentItem>,
    val totalCount: Int = -1,
    val isDisabled: Boolean = false,
    val videoUrl: String = "",
    val nextPage: Page? = null,
)

@Immutable
data class WatchQueueState(
    val items: List<WatchVideoItem> = emptyList(),
    val currentIndex: Int = -1,
    val sourceTitle: String = "",
    val autoPlayNext: Boolean = true,
) {
    val currentItem: WatchVideoItem? get() = items.getOrNull(currentIndex)
    val hasNext: Boolean get() = currentIndex in 0 until (items.size - 1)
    val hasPrevious: Boolean get() = currentIndex > 0
}

@Immutable
data class WatchVideoStream(
    val url: String,
    val width: Int? = null,
    val height: Int? = null,
    val fps: Int = 30,
    val bitrate: Int = 0,
    val mimeType: String? = null,
    val codecs: String? = null,
    val isVideoOnly: Boolean = true,
    val requestHeaders: Map<String, String> = emptyMap(),
) {
    val is60Fps: Boolean get() = fps >= 50

    val codecLabel: String
        get() {
            val c = codecs.orEmpty().lowercase()
            val m = mimeType.orEmpty().lowercase()
            return when {
                c.contains("av01") || m.contains("av01") -> "AV1"
                c.contains("vp09") || c.contains("vp9") || m.contains("vp9") -> "VP9"
                c.contains("avc") || c.contains("h264") || m.contains("mp4") -> "H.264"
                c.contains("hev") || c.contains("hvc") || c.contains("h265") -> "HEVC"
                else -> "HD"
            }
        }

    val isHardwareFriendlyCodec: Boolean
        get() = codecLabel == "H.264" || codecLabel == "VP9" || codecLabel == "HEVC"

    val displayQuality: String
        get() = buildString {
            append(height?.let { "${it}p" } ?: "Auto")
            if (is60Fps) append("60")
        }
}

enum class WatchAudioTrackKind {
    ORIGINAL,
    DUBBED,
    DESCRIPTIVE,
    SECONDARY,
    UNKNOWN,
}

@Immutable
data class WatchAudioStream(
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val isOpus: Boolean = false,
    val trackId: String? = null,
    val trackName: String? = null,
    val localeTag: String? = null,
    val trackKind: WatchAudioTrackKind = WatchAudioTrackKind.UNKNOWN,
    val requestHeaders: Map<String, String> = emptyMap(),
) {
    val isExplicitlyDubbed: Boolean
        get() {
            if (trackKind == WatchAudioTrackKind.DUBBED || trackKind == WatchAudioTrackKind.DESCRIPTIVE) {
                return true
            }
            val lower = trackName.orEmpty().lowercase()
            return lower.contains("dubbed") || lower.contains("translated")
        }

    val isExplicitlyOriginal: Boolean
        get() = trackKind == WatchAudioTrackKind.ORIGINAL ||
            (trackName.orEmpty().contains("original", ignoreCase = true) && !isExplicitlyDubbed)

    val trackKey: String
        get() = trackId?.takeIf(String::isNotBlank)
            ?: localeTag?.takeIf(String::isNotBlank)?.let { "${trackKind.name.lowercase()}_$it" }
            ?: trackKind.name.lowercase()

    val displayLabel: String
        get() {
            val rawName = trackName?.trim()?.takeIf(String::isNotBlank)
            if (rawName != null) return rawName
            val lang = localeTag?.takeIf(String::isNotBlank)?.let { tag ->
                java.util.Locale.forLanguageTag(tag).getDisplayLanguage(java.util.Locale.ENGLISH)
                    .takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
            }
            return when {
                isExplicitlyOriginal -> lang?.let { "$it (Original)" } ?: "Original Audio"
                trackKind == WatchAudioTrackKind.DUBBED -> lang?.let { "$it (Dubbed)" } ?: "Dubbed Audio"
                trackKind == WatchAudioTrackKind.DESCRIPTIVE -> lang?.let { "$it (Descriptive)" } ?: "Audio Description"
                lang != null -> lang
                else -> "Original Audio"
            }
        }
}

@Immutable
data class WatchChapter(
    val title: String,
    val startMs: Long,
    val thumbnailUrl: String? = null,
)

@Immutable
data class SponsorSegment(
    val uuid: String,
    val startMs: Long,
    val endMs: Long,
    val category: String,
    val actionType: String = "skip",
) {
    val displayLabel: String
        get() = when (category.lowercase()) {
            "sponsor" -> "Sponsor"
            "selfpromo" -> "Self-Promo"
            "interaction" -> "Reminder"
            "intro" -> "Intro"
            "outro" -> "Outro"
            "preview" -> "Preview"
            else -> "Segment"
        }
}

@Immutable
data class WatchStreamBundle(
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String? = null,
    val channelUrl: String? = null,
    val channelAvatarUrl: String? = null,
    val subscriberCountText: String? = null,
    val viewCount: Long? = null,
    val likeCount: Long? = null,
    val uploadDateText: String? = null,
    val description: String = "",
    val durationMs: Long = 0L,
    val isLive: Boolean = false,
    val hlsUrl: String? = null,
    val thumbnailUrl: String? = null,
    val videoStreams: List<WatchVideoStream> = emptyList(),
    val audioStreams: List<WatchAudioStream> = emptyList(),
    val chapters: List<WatchChapter> = emptyList(),
    val relatedVideos: List<WatchVideoItem> = emptyList(),
    val sponsorSegments: List<SponsorSegment> = emptyList(),
    val initialLikeStatus: WatchLikeStatus = WatchLikeStatus.NONE,
    val initialIsSubscribed: Boolean = false,
    val initialIsInWatchLater: Boolean = false,
    val resolvedClientName: String? = null,
)

@Immutable
data class WatchPlaybackSelection(
    val videoStream: WatchVideoStream?,
    val audioStream: WatchAudioStream?,
    val hlsUrl: String? = null,
    val selectedAudioTrackKey: String? = audioStream?.trackKey,
) {
    val isHlsLive: Boolean get() = !hlsUrl.isNullOrBlank() && videoStream == null
    val isMergingDash: Boolean get() = videoStream?.isVideoOnly == true && audioStream != null

    val qualityLabel: String
        get() = when {
            videoStream != null -> videoStream.displayQuality
            isHlsLive -> "LIVE"
            else -> "Auto"
        }
}

@Immutable
data class DescriptionTimestamp(
    val label: String,
    val timeMs: Long,
    val contextTitle: String,
)

@Immutable
data class WatchLinkInfo(
    val videoId: String,
    val isYouTubeMusicHost: Boolean,
    val isShortFormUrl: Boolean,
    val startPositionSeconds: Long? = null,
)

/**
 * Pure URL & time formatting utilities for general YouTube Watch flows.
 */
object WatchUrlAndTimeUtils {
    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    private val PLAYLIST_ID_REGEX = Regex("[A-Za-z0-9_-]{1,128}")
    private val youtubeHosts = setOf(
        "youtube.com", "www.youtube.com", "music.youtube.com", "m.youtube.com", "youtu.be",
        "www.youtube-nocookie.com",
    )

    private fun youtubeUrl(raw: String?) = raw?.trim()?.toHttpUrlOrNull()?.takeIf {
        it.host in youtubeHosts && it.username.isEmpty() && it.password.isEmpty() &&
            it.port == (if (it.isHttps) 443 else 80)
    }
    private val TIMESTAMP_LINE_REGEX = Regex("""(?<!\d)(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?!\d)""")

    fun parseYouTubeVideoLink(rawUrl: String?): WatchLinkInfo? {
        val raw = rawUrl?.trim().orEmpty()
        val url = youtubeUrl(raw) ?: return null
        val path = url.pathSegments.dropLastWhile { it.isEmpty() }
        val first = path.firstOrNull()
        val isMusicHost = url.host == "music.youtube.com"
        val isShort = first == "shorts"
        val ids = url.queryParameterValues("v")
        val candidateId = when {
            url.host == "youtu.be" -> path.singleOrNull()?.takeIf { ids.isEmpty() }
            first == "watch" && path.size == 1 -> ids.singleOrNull()
            first in setOf("shorts", "live", "watch", "embed", "vi", "v") &&
                path.size == 2 && ids.isEmpty() -> path[1]
            else -> null
        } ?: return null
        if (!VIDEO_ID_REGEX.matches(candidateId)) return null

        val startSec = parseStartTimeSeconds(raw)
        return WatchLinkInfo(
            videoId = candidateId,
            isYouTubeMusicHost = isMusicHost,
            isShortFormUrl = isShort,
            startPositionSeconds = startSec,
        )
    }

    fun parseYouTubePlaylistId(rawUrl: String?): String? {
        val url = youtubeUrl(rawUrl) ?: return null
        if (url.host == "music.youtube.com" || parseYouTubeVideoLink(rawUrl) != null) return null
        return url.queryParameterValues("list").singleOrNull()?.takeIf(PLAYLIST_ID_REGEX::matches)
    }

    fun parseYouTubeChannelTarget(rawUrl: String?): String? {
        val url = youtubeUrl(rawUrl) ?: return null
        if (url.host !in setOf("www.youtube.com", "youtube.com", "m.youtube.com")) return null
        val first = url.pathSegments.firstOrNull() ?: return null
        val name = if (first.startsWith("@")) first.drop(1) else url.pathSegments.getOrNull(1)
        if (name.isNullOrBlank() || name.length > 128 || name.any { it in "/\\?#" || it.isISOControl() }) return null
        return when {
            first.startsWith("@") -> "@$name"
            first == "channel" -> name
            first == "c" || first == "user" -> "/$first/$name"
            else -> null
        }
    }

    fun normalizeChannelUrl(channelIdOrUrl: String): String {
        val clean = channelIdOrUrl.trim()
        if (clean.startsWith("http://") || clean.startsWith("https://")) return clean
        return when {
            clean.startsWith("UC") && !clean.contains('/') -> "https://www.youtube.com/channel/$clean"
            clean.startsWith("@") -> "https://www.youtube.com/$clean"
            clean.startsWith("/") -> "https://www.youtube.com$clean"
            else -> "https://www.youtube.com/channel/$clean"
        }
    }

    fun extractChannelIdFromUrl(url: String?): String? {
        val clean = url?.trim().orEmpty()
        if (clean.isBlank()) return null
        if (clean.startsWith("UC") && !clean.contains('/') && !clean.contains('?')) return clean
        return when {
            clean.contains("/channel/") -> clean.substringAfter("/channel/", "")
                .substringBefore('/').substringBefore('?').substringBefore('#').takeIf(String::isNotBlank)
            clean.contains("/@") -> "@" + clean.substringAfter("/@", "")
                .substringBefore('/').substringBefore('?').substringBefore('#').takeIf(String::isNotBlank)
            else -> null
        }
    }

    private fun parseStartTimeSeconds(raw: String): Long? {
        val tParam = Regex("""[?&](?:t|start)=([0-9hmsHMS]+)""").find(raw)?.groupValues?.getOrNull(1)
            ?: return null
        tParam.toLongOrNull()?.let { return it }
        val h = Regex("""(\d+)h""", RegexOption.IGNORE_CASE).find(tParam)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val m = Regex("""(\d+)m""", RegexOption.IGNORE_CASE).find(tParam)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val s = Regex("""(\d+)s""", RegexOption.IGNORE_CASE).find(tParam)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val total = h * 3600L + m * 60L + s
        return total.takeIf { it > 0L }
    }

    fun parseDescriptionTimestamps(description: String, maxDurationMs: Long = Long.MAX_VALUE): List<DescriptionTimestamp> {
        if (description.isBlank()) return emptyList()
        val results = mutableListOf<DescriptionTimestamp>()
        val seenMs = mutableSetOf<Long>()
        for (line in description.lineSequence()) {
            val match = TIMESTAMP_LINE_REGEX.find(line) ?: continue
            val hours = match.groupValues[1].toLongOrNull() ?: 0L
            val mins = match.groupValues[2].toLongOrNull() ?: continue
            val secs = match.groupValues[3].toLongOrNull() ?: continue
            if (mins >= 60 && hours == 0L) continue
            if (secs >= 60) continue
            val ms = ((hours * 3600L) + (mins * 60L) + secs) * 1000L
            if (ms > maxDurationMs) continue
            if (!seenMs.add(ms)) continue
            val cleanedTitle = line.replace(match.value, "")
                .trim()
                .trimStart('-', '–', '—', '|', ':', '•', '·')
                .trim()
                .ifBlank { "Jump to ${match.value}" }
            results += DescriptionTimestamp(
                label = match.value,
                timeMs = ms,
                contextTitle = cleanedTitle,
            )
        }
        return results
    }

    fun formatDurationMs(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    fun formatViewCount(views: Long?): String? {
        if (views == null || views <= 0L) return null
        return when {
            views >= 1_000_000_000L -> "%.1fB views".format(views / 1_000_000_000.0)
            views >= 1_000_000L -> "%.1fM views".format(views / 1_000_000.0)
            views >= 1_000L -> "%.1fK views".format(views / 1_000.0)
            else -> "$views views"
        }.replace(".0", "")
    }

    fun formatUploadDateText(raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        if (clean.isBlank()) return null
        val date = runCatching { java.time.OffsetDateTime.parse(clean).toLocalDate() }.getOrNull()
            ?: runCatching { java.time.ZonedDateTime.parse(clean).toLocalDate() }.getOrNull()
            ?: runCatching { java.time.LocalDate.parse(clean.substringBefore('T')) }.getOrNull()
        if (date != null) {
            return date.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.ENGLISH))
        }
        return clean
    }

    /**
     * Parses compact view-count strings (`1.4M views`, `320K views`, `12,340`) into numeric values for sorting.
     */
    fun parseViewCountNumber(raw: String?): Long {
        val clean = raw?.trim().orEmpty()
            .replace("views", "", ignoreCase = true)
            .replace("watching", "", ignoreCase = true)
            .replace(",", "")
            .trim()
        if (clean.isBlank()) return 0L
        val mult = when {
            clean.endsWith("B", ignoreCase = true) -> 1_000_000_000.0
            clean.endsWith("M", ignoreCase = true) -> 1_000_000.0
            clean.endsWith("K", ignoreCase = true) -> 1_000.0
            else -> 1.0
        }
        val numPart = clean.trimEnd { !it.isDigit() && it != '.' }.toDoubleOrNull() ?: return 0L
        return (numPart * mult).toLong().coerceAtLeast(0L)
    }
}
