package com.neonsong.app.data.watch

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

/**
 * Pure Kotlin parser for general YouTube WEB InnerTube search/browse JSON responses
 * (`videoRenderer`, `lockupViewModel`, `channelRenderer`, `playlistRenderer`, `playlistVideoRenderer`).
 */
object WatchInnerTubeParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val HTML_BR_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

    fun parseWatchSearchPage(rawJson: String): WatchSearchPage {
        val mixed = parseMixedSearchPage(rawJson)
        val videos = mixed.entities.mapNotNull { (it as? WatchSearchEntity.Video)?.item }
        return WatchSearchPage(items = videos, continuationToken = mixed.continuationToken)
    }

    fun parseMixedSearchPage(rawJson: String): WatchMixedSearchPage {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull()
            ?: return WatchMixedSearchPage(emptyList())
        return parseMixedSearchRoot(root)
    }

    private fun parseMixedSearchRoot(root: JsonElement): WatchMixedSearchPage {
        val entities = mutableListOf<WatchSearchEntity>()
        val seenKeys = mutableSetOf<String>()

        fun emit(entity: WatchSearchEntity?) {
            if (entity != null && seenKeys.add(entity.stableKey)) {
                entities += entity
            }
        }

        // Walk renderers cleanly across Search, Home richGrid, Subscriptions, and History trees
        val candidates = mutableListOf<Pair<String, JsonObject>>()
        collectRenderers(
            element = root,
            targetKeys = setOf(
                "videoRenderer",
                "channelRenderer",
                "playlistRenderer",
                "lockupViewModel",
                "shortsLockupViewModel",
                "reelItemRenderer",
                "gridVideoRenderer",
                "compactVideoRenderer",
                "playlistVideoRenderer",
                "gridPlaylistRenderer",
                "gridChannelRenderer",
            ),
            out = candidates,
        )

        for ((type, obj) in candidates) {
            when (type) {
                "videoRenderer", "gridVideoRenderer", "compactVideoRenderer" -> {
                    parseVideoRenderer(obj)?.let { emit(WatchSearchEntity.Video(it)) }
                }
                "shortsLockupViewModel" -> {
                    parseShortsLockupViewModel(obj)?.let { emit(WatchSearchEntity.Video(it)) }
                }
                "reelItemRenderer" -> {
                    parseReelItemRenderer(obj)?.let { emit(WatchSearchEntity.Video(it)) }
                }
                "playlistVideoRenderer" -> {
                    parsePlaylistVideoRenderer(obj)?.let { emit(WatchSearchEntity.Video(it)) }
                }
                "channelRenderer", "gridChannelRenderer" -> {
                    parseChannelRenderer(obj)?.let { emit(WatchSearchEntity.Channel(it)) }
                }
                "playlistRenderer", "gridPlaylistRenderer" -> {
                    parsePlaylistRenderer(obj)?.let { emit(WatchSearchEntity.Playlist(it)) }
                }
                "lockupViewModel" -> {
                    parseLockupViewModel(obj)?.let(::emit)
                }
            }
        }

        return WatchMixedSearchPage(
            entities = entities,
            continuationToken = extractContinuationToken(root),
        )
    }

    fun parseHomeFeedWithPosts(rawJson: String): WatchHomeFeedPage {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull()
            ?: return WatchHomeFeedPage(videos = emptyList())
        val rawMatches = mutableListOf<Pair<String, JsonObject>>()
        collectRenderers(
            element = root,
            targetKeys = setOf(
                "videoRenderer",
                "lockupViewModel",
                "gridVideoRenderer",
                "compactVideoRenderer",
                "backstagePostThreadRenderer",
                "backstagePostRenderer",
                "postRenderer",
            ),
            out = rawMatches,
        )

        val entries = mutableListOf<WatchSearchEntity>()
        val videos = mutableListOf<WatchVideoItem>()
        val posts = mutableListOf<WatchPostItem>()
        val seenVideoIds = mutableSetOf<String>()
        val seenPostIds = mutableSetOf<String>()

        for ((key, obj) in rawMatches) {
            when (key) {
                "backstagePostThreadRenderer", "backstagePostRenderer", "postRenderer" -> {
                    val target = if (key == "backstagePostThreadRenderer") {
                        obj.wObj("post")?.wObj("backstagePostRenderer") ?: obj.wObj("post")?.wObj("postRenderer") ?: obj
                    } else {
                        obj
                    }
                    parsePostRenderer(target)?.let { post ->
                        if (seenPostIds.add(post.postId)) {
                            posts += post
                            entries += WatchSearchEntity.Post(post)
                        }
                    }
                }
                else -> {
                    val video = when (key) {
                        "videoRenderer", "gridVideoRenderer", "compactVideoRenderer" -> parseVideoRenderer(obj)
                        "lockupViewModel" -> (parseLockupViewModel(obj) as? WatchSearchEntity.Video)?.item
                        else -> null
                    }
                    if (video != null && seenVideoIds.add(video.videoId)) {
                        videos += video
                        entries += WatchSearchEntity.Video(video)
                    }
                }
            }
        }

        return WatchHomeFeedPage(
            videos = videos,
            posts = posts,
            feedEntries = entries,
            continuationToken = extractContinuationToken(root),
        )
    }

    fun parseCommunityPosts(rawJson: String): List<WatchPostItem> {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return emptyList()
        return parseCommunityPosts(root)
    }

    private fun parseCommunityPosts(root: JsonElement): List<WatchPostItem> {
        val matches = mutableListOf<Pair<String, JsonObject>>()
        collectRenderers(
            element = root,
            targetKeys = setOf("backstagePostThreadRenderer", "backstagePostRenderer", "postRenderer"),
            out = matches,
        )
        val posts = mutableListOf<WatchPostItem>()
        val seenIds = mutableSetOf<String>()
        for ((key, obj) in matches) {
            val target = if (key == "backstagePostThreadRenderer") {
                obj.wObj("post")?.wObj("backstagePostRenderer")
                    ?: obj.wObj("post")?.wObj("postRenderer")
                    ?: obj
            } else {
                obj
            }
            parsePostRenderer(target)?.let { post ->
                if (seenIds.add(post.postId)) {
                    posts += post
                }
            }
        }
        return posts
    }

    fun parseChannelPostsBrowse(rawJson: String): Pair<List<WatchPostItem>, String?> {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull()
            ?: return emptyList<WatchPostItem>() to null
        return parseCommunityPosts(root) to extractContinuationToken(root)
    }

    fun extractChannelPostsTabParams(rawJson: String): String? {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return null
        val tabs = mutableListOf<Pair<String, JsonObject>>()
        collectRenderers(element = root, targetKeys = setOf("tabRenderer"), out = tabs)
        for ((_, tabObj) in tabs) {
            val title = tabObj.wString("title")?.trim().orEmpty().lowercase()
            val ep = tabObj.wObj("endpoint")?.wObj("browseEndpoint")
            val params = ep?.wString("params")?.trim()
            val canonical = ep?.wString("canonicalBaseUrl").orEmpty().lowercase()
            val isPostsTab = title == "posts" || title == "community" ||
                canonical.endsWith("/posts") || canonical.endsWith("/community")
            if (isPostsTab && !params.isNullOrBlank()) {
                return params
            }
        }
        return null
    }

    internal fun parsePostRenderer(renderer: JsonObject): WatchPostItem? {
        val rawPostId = renderer.wString("postId")?.trim()
        val authorRuns = (renderer.wObj("authorText") ?: renderer.wObj("author"))
            ?.wArray("runs")?.mapNotNull { it as? JsonObject }.orEmpty()
        val authorName = renderer.wObj("authorText")?.wText()
            ?: authorRuns.firstOrNull()?.wString("text")?.trim()
            ?: return null
        val authorEp = renderer.wObj("authorEndpoint")?.wObj("browseEndpoint")
            ?: authorRuns.firstOrNull()?.wObj("navigationEndpoint")?.wObj("browseEndpoint")
        val authorChannelId = authorEp?.wString("browseId")?.trim()?.takeIf(String::isNotBlank)
        val authorCanonical = authorEp?.wString("canonicalBaseUrl")?.trim()?.takeIf(String::isNotBlank)
        val authorChannelUrl = authorCanonical?.let {
            if (it.startsWith("http")) it else "https://www.youtube.com$it"
        } ?: authorChannelId?.let(WatchUrlAndTimeUtils::normalizeChannelUrl)
        val authorAvatarUrl = renderer.wObj("authorThumbnail")?.wBestThumbnailUrl()
        val publishedTimeText = renderer.wObj("publishedTimeText")?.wText()
        val contentText = renderer.wObj("contentText")?.wText().orEmpty()

        val images = mutableListOf<String>()
        val pollChoices = mutableListOf<WatchPostPollChoice>()
        var totalPollVotesText: String? = null
        var attachedVideo: WatchVideoItem? = null

        val attachment = renderer.wObj("backstageAttachment") ?: renderer.wObj("attachment")
        if (attachment != null) {
            attachment.wObj("backstageImageRenderer")?.wObj("image")?.wBestThumbnailUrl()?.let { url ->
                images += url
            }
            attachment.wObj("postMultiImageRenderer")?.wArray("images")?.forEach { elem ->
                val url = (elem as? JsonObject)
                    ?.wObj("backstageImageRenderer")
                    ?.wObj("image")
                    ?.wBestThumbnailUrl()
                if (!url.isNullOrBlank()) images += url
            }
            attachment.wObj("videoRenderer")?.let { vidObj ->
                attachedVideo = parseVideoRenderer(vidObj)
            }
            attachment.wObj("pollRenderer")?.let { pollObj ->
                totalPollVotesText = pollObj.wObj("totalVotes")?.wText()
                pollObj.wArray("choices")?.forEach { cElem ->
                    val cObj = cElem as? JsonObject ?: return@forEach
                    val cText = cObj.wObj("text")?.wText() ?: return@forEach
                    val isSelected = (cObj["selected"] as? JsonPrimitive)?.booleanOrNull ?: false
                    val ratio = ((if (isSelected) cObj["voteRatioIfSelected"] else cObj["voteRatioIfNotSelected"])
                        ?: cObj["voteRatioIfSelected"]
                        ?: cObj["voteRatioIfNotSelected"]
                        ?: cObj["voteRatio"])?.let { (it as? JsonPrimitive)?.floatOrNull }
                    val pctText = (if (isSelected) cObj.wObj("votePercentageIfSelected") else cObj.wObj("votePercentageIfNotSelected"))
                        ?.wText()
                        ?: cObj.wObj("votePercentageIfSelected")?.wText()
                        ?: cObj.wObj("votePercentageIfNotSelected")?.wText()
                        ?: cObj.wObj("votePercentage")?.wText()
                    pollChoices += WatchPostPollChoice(
                        text = cText,
                        voteRatio = ratio,
                        votePercentageText = pctText,
                        imageUrl = cObj.wObj("image")?.wBestThumbnailUrl(),
                        isSelected = isSelected,
                    )
                }
            }
        }

        if (contentText.isBlank() && images.isEmpty() && pollChoices.isEmpty() && attachedVideo == null) {
            return null
        }

        val likeCountText = renderer.wObj("voteCount")?.wText()
            ?: renderer.wObj("voteButton")?.wObj("toggleButtonRenderer")?.wObj("defaultText")?.wText()
        val commentBtn = renderer.wObj("actionButtons")?.wObj("commentActionButtonRenderer")
        val commentCountText = commentBtn?.wObj("replyCount")?.wText()
            ?: commentBtn?.wObj("text")?.wText()
        val stableId = rawPostId?.takeIf(String::isNotBlank)
            ?: "${authorChannelId ?: authorName}_${contentText.take(40).hashCode()}_${publishedTimeText.orEmpty()}"

        return WatchPostItem(
            postId = stableId,
            authorName = authorName,
            authorChannelId = authorChannelId,
            authorChannelUrl = authorChannelUrl,
            authorAvatarUrl = authorAvatarUrl,
            isVerified = !renderer.wArray("ownerBadges").isNullOrEmpty(),
            publishedTimeText = publishedTimeText,
            text = contentText,
            images = images.distinct(),
            attachedVideo = attachedVideo,
            pollChoices = pollChoices,
            totalPollVotesText = totalPollVotesText,
            likeCountText = likeCountText,
            commentCountText = commentCountText,
        )
    }

    fun parseSubscriptionsFeed(rawJson: String): WatchSubscriptionsFeedPage {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull()
            ?: return WatchSubscriptionsFeedPage(emptyList(), emptyList())

        val channels = mutableListOf<WatchChannelSummary>()
        val seenChannelIds = mutableSetOf<String>()
        val subAvatars = mutableListOf<Pair<String, JsonObject>>()
        collectRenderers(
            element = root,
            targetKeys = setOf("channelListSubMenuAvatarRenderer"),
            out = subAvatars,
        )
        for ((_, avatarObj) in subAvatars) {
            val browseEp = avatarObj.wObj("navigationEndpoint")?.wObj("browseEndpoint")
            val channelId = browseEp?.wString("browseId")?.trim().orEmpty()
            if (channelId.isBlank() || !seenChannelIds.add(channelId)) continue
            val label = avatarObj.wObj("accessibility")?.wObj("accessibilityData")?.wString("label")
                ?: avatarObj.wObj("title")?.wString("simpleText")
                ?: channelId
            val avatarUrl = avatarObj.wObj("thumbnail")?.wBestThumbnailUrl()
            channels += WatchChannelSummary(
                channelId = channelId,
                name = label.trim(),
                url = WatchUrlAndTimeUtils.normalizeChannelUrl(channelId),
                avatarUrl = avatarUrl,
            )
        }

        val page = parseMixedSearchPage(rawJson)
        val videos = page.entities.mapNotNull { (it as? WatchSearchEntity.Video)?.item }
        val posts = parseCommunityPosts(root)
        // Fallback channel pills from video authors if subMenu wasn't present
        val resolvedChannels = if (channels.isNotEmpty()) {
            channels
        } else {
            videos.mapNotNull { v ->
                val cid = v.channelId ?: return@mapNotNull null
                if (!seenChannelIds.add(cid)) return@mapNotNull null
                WatchChannelSummary(
                    channelId = cid,
                    name = v.channelName,
                    url = WatchUrlAndTimeUtils.normalizeChannelUrl(cid),
                    avatarUrl = v.channelAvatarUrl,
                    isVerified = v.isVerifiedChannel,
                )
            }
        }

        return WatchSubscriptionsFeedPage(
            channels = resolvedChannels,
            videos = videos,
            posts = posts,
            continuationToken = page.continuationToken,
        )
    }

    fun parsePlaylistBrowse(rawJson: String, fallbackPlaylistId: String): WatchPlaylistDetail? {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return null
        val mixed = parseMixedSearchPage(rawJson)
        val videos = mixed.entities.mapNotNull { (it as? WatchSearchEntity.Video)?.item }

        val headers = mutableListOf<Pair<String, JsonObject>>()
        collectRenderers(
            element = root,
            targetKeys = setOf("playlistHeaderRenderer", "pageHeaderViewModel"),
            out = headers,
        )
        val headerObj = headers.firstOrNull { it.first == "playlistHeaderRenderer" }?.second
        val pageHeader = headers.firstOrNull { it.first == "pageHeaderViewModel" }?.second

        val title = headerObj?.wObj("title")?.wText()
            ?: pageHeader?.wObj("title")?.wObj("dynamicTextViewModel")?.wObj("text")?.wString("content")
            ?: when (fallbackPlaylistId.removePrefix("VL")) {
                "WL" -> "Watch Later"
                "LL" -> "Liked Videos"
                else -> "YouTube Playlist"
            }

        val ownerRuns = headerObj?.wObj("ownerText")?.wArray("runs")?.mapNotNull { it as? JsonObject }.orEmpty()
        val author = ownerRuns.firstOrNull()?.wString("text")
            ?: headerObj?.wObj("subtitle")?.wText()
        val authorId = ownerRuns.firstOrNull()
            ?.wObj("navigationEndpoint")?.wObj("browseEndpoint")?.wString("browseId")

        val heroThumb = headerObj?.wObj("playlistHeaderBanner")?.wObj("heroPlaylistVideoRenderer")?.wObj("thumbnail")?.wBestThumbnailUrl()
            ?: videos.firstOrNull()?.thumbnailUrl
        val countNum = headerObj?.wObj("numVideosText")?.wText()?.let { txt ->
            Regex("""([\d,]+)""").find(txt)?.groupValues?.getOrNull(1)?.replace(",", "")?.toIntOrNull()
        } ?: videos.size.takeIf { it > 0 }

        val description = headerObj?.wObj("descriptionText")?.wText().orEmpty()

        return WatchPlaylistDetail(
            playlistId = fallbackPlaylistId.removePrefix("VL"),
            title = title,
            author = author,
            authorChannelId = authorId,
            thumbnailUrl = heroThumb,
            description = description,
            totalCount = countNum,
            videos = videos,
            continuationToken = mixed.continuationToken,
        )
    }

    internal fun parseVideoRenderer(renderer: JsonObject): WatchVideoItem? {
        val videoId = renderer.wString("videoId")?.trim().orEmpty()
        if (videoId.isBlank()) return null

        val title = renderer.wObj("title")?.wText() ?: return null

        val ownerRuns = (renderer.wObj("ownerText") ?: renderer.wObj("shortBylineText") ?: renderer.wObj("longBylineText"))
            ?.wArray("runs")
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()
        val channelName = ownerRuns.firstOrNull()?.wString("text")?.trim().orEmpty()
            .ifBlank { "YouTube" }
        val channelId = ownerRuns.firstOrNull()
            ?.wObj("navigationEndpoint")?.wObj("browseEndpoint")?.wString("browseId")

        val isVerified = hasVerifiedBadge(renderer.wArray("ownerBadges"))

        val channelAvatarUrl = renderer.wObj("channelThumbnailSupportedRenderers")
            ?.wObj("channelThumbnailWithLinkRenderer")
            ?.wObj("thumbnail")
            ?.wBestThumbnailUrl()
            ?: renderer.wObj("channelThumbnail")?.wBestThumbnailUrl()

        val lengthText = renderer.wObj("lengthText")?.wText()
            ?: renderer.wArray("thumbnailOverlays")?.firstNotNullOfOrNull { overlay ->
                (overlay as? JsonObject)?.wObj("thumbnailOverlayTimeStatusRenderer")?.wObj("text")?.wString("simpleText")
            }

        val overlayStyle = renderer.wArray("thumbnailOverlays")?.firstNotNullOfOrNull { overlay ->
            (overlay as? JsonObject)?.wObj("thumbnailOverlayTimeStatusRenderer")?.wString("style")
        }.orEmpty()

        val isLive = overlayStyle.equals("LIVE", ignoreCase = true) ||
            lengthText.equals("LIVE", ignoreCase = true) ||
            renderer.wArray("badges")?.any { badge ->
                val badgeObj = (badge as? JsonObject)?.wObj("metadataBadgeRenderer")
                val style = badgeObj?.wString("style").orEmpty()
                val label = badgeObj?.wString("label").orEmpty()
                style.contains("LIVE", ignoreCase = true) || label.equals("LIVE", ignoreCase = true)
            } == true

        val isShort = overlayStyle.equals("SHORTS", ignoreCase = true) ||
            renderer.wObj("navigationEndpoint")?.wObj("reelWatchEndpoint") != null

        val viewCountText = renderer.wObj("shortViewCountText")?.wText()
            ?: renderer.wObj("viewCountText")?.wText()
        val publishedText = renderer.wObj("publishedTimeText")?.wText()
        val thumbnailUrl = renderer.wObj("thumbnail")?.wBestThumbnailUrl()
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        return WatchVideoItem(
            videoId = videoId,
            title = title.trim(),
            channelName = channelName,
            channelId = channelId,
            channelAvatarUrl = channelAvatarUrl,
            isVerifiedChannel = isVerified,
            thumbnailUrl = thumbnailUrl,
            durationSeconds = lengthText?.let(::parseDurationText),
            durationText = lengthText?.takeUnless { it.equals("LIVE", ignoreCase = true) },
            viewCountText = viewCountText?.trim()?.takeIf(String::isNotBlank),
            publishedTimeText = publishedText?.trim()?.takeIf(String::isNotBlank),
            isLive = isLive,
            isShort = isShort,
        )
    }

    internal fun parsePlaylistVideoRenderer(renderer: JsonObject): WatchVideoItem? {
        val videoId = renderer.wString("videoId")?.trim().orEmpty()
        if (videoId.isBlank()) return null
        val title = renderer.wObj("title")?.wText() ?: return null
        val ownerRuns = (renderer.wObj("shortBylineText") ?: renderer.wObj("longBylineText"))
            ?.wArray("runs")?.mapNotNull { it as? JsonObject }.orEmpty()
        val channelName = ownerRuns.firstOrNull()?.wString("text")?.trim().orEmpty().ifBlank { "YouTube" }
        val channelId = ownerRuns.firstOrNull()
            ?.wObj("navigationEndpoint")?.wObj("browseEndpoint")?.wString("browseId")
        val lengthText = renderer.wObj("lengthText")?.wText()
        val durationSec = lengthText?.let(::parseDurationText)
            ?: renderer.wString("lengthSeconds")?.toIntOrNull()
        val thumbnailUrl = renderer.wObj("thumbnail")?.wBestThumbnailUrl()
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        return WatchVideoItem(
            videoId = videoId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailUrl = thumbnailUrl,
            durationSeconds = durationSec,
            durationText = lengthText ?: durationSec?.let { WatchUrlAndTimeUtils.formatDurationMs(it * 1000L) },
        )
    }

    internal fun parseChannelRenderer(renderer: JsonObject): WatchChannelSummary? {
        val browseId = renderer.wString("channelId")?.trim()
            ?: renderer.wObj("navigationEndpoint")?.wObj("browseEndpoint")?.wString("browseId")?.trim()
            ?: return null
        if (browseId.isBlank()) return null

        val title = renderer.wObj("title")?.wText() ?: return null
        val avatar = renderer.wObj("thumbnail")?.wBestThumbnailUrl()
        val rawSub = renderer.wObj("subscriberCountText")?.wText()
        val rawVidCount = renderer.wObj("videoCountText")?.wText()

        // YouTube often puts handle (@xyz) in subscriberCountText and actual sub count in videoCountText
        val handle = rawSub?.takeIf { it.trim().startsWith("@") }
            ?: renderer.wObj("navigationEndpoint")?.wObj("browseEndpoint")?.wString("canonicalBaseUrl")
                ?.substringAfter("/")?.takeIf { it.startsWith("@") }
        val subCount = rawSub?.takeUnless { it.trim().startsWith("@") } ?: rawVidCount?.takeIf { it.contains("subscriber", ignoreCase = true) }
        val vidCount = rawVidCount?.takeIf { !it.contains("subscriber", ignoreCase = true) }

        return WatchChannelSummary(
            channelId = browseId,
            name = title,
            handle = handle,
            url = WatchUrlAndTimeUtils.normalizeChannelUrl(browseId),
            avatarUrl = avatar,
            subscriberCountText = subCount,
            videoCountText = vidCount,
            description = renderer.wObj("descriptionSnippet")?.wText(),
            isVerified = hasVerifiedBadge(renderer.wArray("ownerBadges")),
        )
    }

    internal fun parsePlaylistRenderer(renderer: JsonObject): WatchPlaylistSummary? {
        val playlistId = renderer.wString("playlistId")?.trim()
            ?: renderer.wObj("navigationEndpoint")?.wObj("browseEndpoint")?.wString("browseId")?.removePrefix("VL")?.trim()
            ?: return null
        if (playlistId.isBlank()) return null

        val title = renderer.wObj("title")?.wText() ?: return null
        val bylineRuns = (renderer.wObj("longBylineText") ?: renderer.wObj("shortBylineText"))
            ?.wArray("runs")?.mapNotNull { it as? JsonObject }.orEmpty()
        val author = bylineRuns.firstOrNull()?.wString("text")?.trim()
        val authorId = bylineRuns.firstOrNull()
            ?.wObj("navigationEndpoint")?.wObj("browseEndpoint")?.wString("browseId")

        val videoCountInt = renderer.wString("videoCount")?.toIntOrNull()
        val countText = renderer.wObj("videoCountShortText")?.wText()
            ?: renderer.wObj("videoCountText")?.wText()
            ?: videoCountInt?.let { "$it videos" }

        val thumb = renderer.wArray("thumbnails")?.firstOrNull()?.let { it as? JsonObject }?.wBestThumbnailUrl()
            ?: renderer.wObj("thumbnail")?.wBestThumbnailUrl()
            ?: renderer.wObj("thumbnailRenderer")?.wObj("playlistVideoThumbnailRenderer")?.wObj("thumbnail")?.wBestThumbnailUrl()
            ?: normalizeImageUrl(findFirstString(renderer.wObj("thumbnailRenderer") ?: renderer, "url"))

        return WatchPlaylistSummary(
            playlistId = playlistId,
            title = title,
            author = author,
            authorChannelId = authorId,
            videoCountText = countText,
            videoCount = videoCountInt,
            thumbnailUrl = thumb,
        )
    }

    /**
     * Parses YouTube's modern `lockupViewModel` (used in `FEwhat_to_watch` Home & `FElibrary` Playlists).
     */
    internal fun parseLockupViewModel(renderer: JsonObject): WatchSearchEntity? {
        val contentType = renderer.wString("contentType").orEmpty()
        val contentId = renderer.wString("contentId")?.trim().orEmpty()
        if (contentId.isBlank()) return null

        val metaVm = renderer.wObj("metadata")?.wObj("lockupMetadataViewModel") ?: return null
        val title = metaVm.wObj("title")?.wString("content")?.trim().orEmpty()
        if (title.isBlank()) return null

        val metaRows = metaVm.wObj("metadata")?.wObj("contentMetadataViewModel")
            ?.wArray("metadataRows")
            ?.mapNotNull { row ->
                (row as? JsonObject)?.wArray("metadataParts")
                    ?.mapNotNull { (it as? JsonObject)?.wObj("text")?.wString("content")?.trim() }
            }.orEmpty()
        val flatParts = metaRows.flatten().filter { it.isNotBlank() }

        val contentImage = renderer.wObj("contentImage")
        val collectionVm = contentImage?.wObj("collectionThumbnailViewModel")
        val thumbImg = contentImage?.wObj("thumbnailViewModel")?.wObj("image")?.wBestSourceUrl()
            ?: collectionVm?.wObj("primaryThumbnail")?.wObj("thumbnailViewModel")?.wObj("image")?.wBestSourceUrl()
            ?: collectionVm?.wArray("stackThumbnails")?.firstOrNull()?.let { it as? JsonObject }
                ?.wObj("thumbnailViewModel")?.wObj("image")?.wBestSourceUrl()
            ?: normalizeImageUrl(findFirstString(contentImage ?: renderer, "url"))

        return if (contentType.contains("PLAYLIST", ignoreCase = true) || contentId.startsWith("PL") || contentId.startsWith("VL")) {
            val cleanId = contentId.removePrefix("VL")
            val author = flatParts.firstOrNull { !it.contains("playlist", ignoreCase = true) && !it.contains("video", ignoreCase = true) }
            val countText = flatParts.firstOrNull { it.contains("video", ignoreCase = true) }
            WatchSearchEntity.Playlist(
                WatchPlaylistSummary(
                    playlistId = cleanId,
                    title = title,
                    author = author,
                    videoCountText = countText,
                    thumbnailUrl = thumbImg,
                ),
            )
        } else {
            val author = flatParts.firstOrNull().orEmpty().ifBlank { "YouTube" }
            val views = flatParts.firstOrNull { it.contains("view", ignoreCase = true) }
            val age = flatParts.lastOrNull { it != author && it != views }
            val channelBrowseId = findFirstString(metaVm, "browseId")?.takeIf { it.startsWith("UC") }
            val channelAvatar = metaVm.wObj("image")?.wObj("decoratedAvatarViewModel")
                ?.wObj("avatar")?.wObj("avatarViewModel")?.wObj("image")?.wBestSourceUrl()
            val badgeText = findFirstString(renderer.wObj("contentImage") ?: renderer, "text")
            val isLive = badgeText.equals("LIVE", ignoreCase = true)

            WatchSearchEntity.Video(
                WatchVideoItem(
                    videoId = contentId,
                    title = title,
                    channelName = author,
                    channelId = channelBrowseId,
                    channelAvatarUrl = channelAvatar,
                    thumbnailUrl = thumbImg ?: "https://i.ytimg.com/vi/$contentId/hqdefault.jpg",
                    durationSeconds = badgeText?.let(::parseDurationText),
                    durationText = badgeText?.takeUnless { it.equals("LIVE", ignoreCase = true) },
                    viewCountText = views,
                    publishedTimeText = age,
                    isLive = isLive,
                ),
            )
        }
    }

    internal fun parseShortsLockupViewModel(renderer: JsonObject): WatchVideoItem? {
        val videoId = renderer.wObj("onTap")
            ?.wObj("innertubeCommand")
            ?.wObj("reelWatchEndpoint")
            ?.wString("videoId")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: findFirstString(renderer, "videoId")?.takeIf { it.length == 11 }
            ?: return null

        val overlay = renderer.wObj("overlayMetadata")
        val title = overlay?.wObj("primaryText")?.wString("content")?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: renderer.wString("accessibilityText")?.substringBefore(',')?.trim()
            ?: "YouTube Short"
        val views = overlay?.wObj("secondaryText")?.wString("content")?.trim()
            ?.takeIf { it.isNotBlank() }
        val thumb = renderer.wObj("thumbnail")?.wBestSourceUrl()
            ?: normalizeImageUrl(findFirstString(renderer.wObj("thumbnail") ?: renderer, "url"))
            ?: "https://i.ytimg.com/vi/$videoId/oar2.jpg"

        return WatchVideoItem(
            videoId = videoId,
            title = title,
            channelName = "YouTube Shorts",
            thumbnailUrl = thumb,
            viewCountText = views,
            isShort = true,
        )
    }

    internal fun parseReelItemRenderer(renderer: JsonObject): WatchVideoItem? {
        val videoId = renderer.wString("videoId")?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val title = renderer.wObj("headline")?.wText() ?: "YouTube Short"
        val views = renderer.wObj("viewCountText")?.wText()
        val thumb = renderer.wObj("thumbnail")?.wBestThumbnailUrl()
            ?: "https://i.ytimg.com/vi/$videoId/oar2.jpg"
        return WatchVideoItem(
            videoId = videoId,
            title = title,
            channelName = "YouTube Shorts",
            thumbnailUrl = thumb,
            viewCountText = views,
            isShort = true,
        )
    }

    fun cleanHtmlDescription(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(HTML_BR_REGEX, "\n")
            .replace(HTML_TAG_REGEX, "")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&#x27;", "'")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()
    }

    private fun hasVerifiedBadge(badges: JsonArray?): Boolean =
        badges?.any { badge ->
            val style = (badge as? JsonObject)?.wObj("metadataBadgeRenderer")?.wString("style").orEmpty()
            style.contains("VERIFIED", ignoreCase = true) || style.contains("ARTIST", ignoreCase = true)
        } == true

    private fun extractContinuationToken(root: JsonElement): String? {
        val commands = mutableListOf<Pair<String, JsonObject>>()
        collectRenderers(root, setOf("continuationCommand"), commands)
        return commands.firstNotNullOfOrNull { (_, cmd) ->
            cmd.wString("token")?.takeIf(String::isNotBlank)
        }
    }

    private fun parseDurationText(text: String): Int? {
        val parts = text.trim().split(':').mapNotNull(String::toIntOrNull)
        if (parts.size !in 2..3) return null
        return parts.fold(0) { acc, part -> acc * 60 + part }
    }

    private fun collectRenderers(
        element: JsonElement,
        targetKeys: Set<String>,
        out: MutableList<Pair<String, JsonObject>>,
    ) {
        when (element) {
            is JsonObject -> element.forEach { (k, v) ->
                if (k in targetKeys && v is JsonObject) {
                    out += k to v
                } else {
                    collectRenderers(v, targetKeys, out)
                }
            }
            is JsonArray -> element.forEach { collectRenderers(it, targetKeys, out) }
            else -> Unit
        }
    }

    private fun findFirstString(element: JsonElement, targetKey: String): String? {
        when (element) {
            is JsonObject -> {
                (element[targetKey] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)?.let { return it }
                for (child in element.values) {
                    findFirstString(child, targetKey)?.let { return it }
                }
            }
            is JsonArray -> {
                for (child in element) {
                    findFirstString(child, targetKey)?.let { return it }
                }
            }
            else -> Unit
        }
        return null
    }

    private fun JsonObject.wObj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.wArray(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.wString(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.wText(): String? =
        wArray("runs")?.joinToString("") { (it as? JsonObject)?.wString("text").orEmpty() }
            ?.trim()?.takeIf(String::isNotBlank)
            ?: wString("simpleText")?.trim()?.takeIf(String::isNotBlank)

    private fun JsonObject.wBestThumbnailUrl(): String? {
        val thumbs = wArray("thumbnails") ?: return null
        val url = (thumbs.lastOrNull() as? JsonObject)?.wString("url")
            ?: (thumbs.firstOrNull() as? JsonObject)?.wString("url")
            ?: return null
        return normalizeImageUrl(url)
    }

    private fun JsonObject.wBestSourceUrl(): String? {
        val sources = wArray("sources") ?: return null
        val url = (sources.lastOrNull() as? JsonObject)?.wString("url")
            ?: (sources.firstOrNull() as? JsonObject)?.wString("url")
            ?: return null
        return normalizeImageUrl(url)
    }

    private fun normalizeImageUrl(url: String?): String? {
        val clean = url?.trim().orEmpty()
        if (clean.isBlank()) return null
        if (clean.startsWith("//")) return "https:$clean"
        return if (clean.startsWith("http")) clean else null
    }

    data class ParsedPlayerPayload(
        val playabilityStatus: String,
        val playabilityReason: String? = null,
        val title: String = "YouTube Video",
        val channelName: String = "YouTube",
        val channelId: String? = null,
        val thumbnailUrl: String? = null,
        val description: String = "",
        val durationMs: Long = 0L,
        val viewCount: Long? = null,
        val uploadDateText: String? = null,
        val isLive: Boolean = false,
        val hlsUrl: String? = null,
        val videoStreams: List<WatchVideoStream> = emptyList(),
        val audioStreams: List<WatchAudioStream> = emptyList(),
    )

    data class ParsedNextMetadata(
        val videoTitle: String? = null,
        val channelName: String? = null,
        val channelId: String? = null,
        val channelAvatarUrl: String? = null,
        val subscriberCountText: String? = null,
        val uploadDateText: String? = null,
        val chapters: List<WatchChapter> = emptyList(),
        val relatedVideos: List<WatchVideoItem> = emptyList(),
    )

    private val CODEC_PARAM_REGEX = Regex("""codecs=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    fun parsePlayerPayload(
        rawJson: String,
        videoId: String,
        streamHeaders: Map<String, String>,
        decipherSignatureCipher: ((String) -> String?)? = null,
        postProcessUrl: ((String) -> String)? = null,
    ): ParsedPlayerPayload? {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() as? JsonObject ?: return null
        val playability = root.wObj("playabilityStatus")
        val status = playability?.wString("status").orEmpty()
        val reason = playability?.wString("reason")?.trim()?.takeIf(String::isNotBlank)
            ?: playability?.wObj("errorScreen")?.wObj("playerErrorMessageRenderer")?.wObj("reason")?.wText()

        val details = root.wObj("videoDetails")
        val microformat = root.wObj("microformat")?.wObj("playerMicroformatRenderer")
        val title = details?.wString("title")?.trim()?.takeIf(String::isNotBlank)
            ?: microformat?.wObj("title")?.wText()
            ?: "YouTube Video"
        val channelName = details?.wString("author")?.trim()?.takeIf(String::isNotBlank)
            ?: microformat?.wString("ownerChannelName")?.trim()?.takeIf(String::isNotBlank)
            ?: "YouTube"
        val channelId = details?.wString("channelId")?.trim()?.takeIf(String::isNotBlank)
            ?: microformat?.wString("externalChannelId")?.trim()?.takeIf(String::isNotBlank)
        val durationSec = details?.wString("lengthSeconds")?.toLongOrNull()
            ?: microformat?.wString("lengthSeconds")?.toLongOrNull()
            ?: 0L
        val viewCount = details?.wString("viewCount")?.toLongOrNull()
            ?: microformat?.wString("viewCount")?.toLongOrNull()
        val description = details?.wString("shortDescription")?.trim().orEmpty()
            .ifBlank { microformat?.wObj("description")?.wText().orEmpty() }
        val isLive = (details?.get("isLiveContent") as? JsonPrimitive)?.booleanOrNull == true ||
            (details?.get("isLive") as? JsonPrimitive)?.booleanOrNull == true
        val rawDate = microformat?.wString("publishDate") ?: microformat?.wString("uploadDate")
        val thumbUrl = details?.wObj("thumbnail")?.wBestThumbnailUrl()
            ?: microformat?.wObj("thumbnail")?.wBestThumbnailUrl()

        val streaming = root.wObj("streamingData")
        val hlsUrl = streaming?.wString("hlsManifestUrl")?.trim()?.takeIf(String::isNotBlank)
        val rawFormats = buildList {
            streaming?.wArray("formats")?.forEach { (it as? JsonObject)?.let { obj -> add(obj to false) } }
            streaming?.wArray("adaptiveFormats")?.forEach { (it as? JsonObject)?.let { obj -> add(obj to true) } }
        }

        val videos = mutableListOf<WatchVideoStream>()
        val audios = mutableListOf<WatchAudioStream>()

        for ((fmt, isAdaptive) in rawFormats) {
            val mimeRaw = fmt.wString("mimeType").orEmpty()
            if (mimeRaw.isBlank()) continue
            val directUrl = fmt.wString("url")?.trim()?.takeIf(String::isNotBlank)
                ?: (fmt.wString("signatureCipher") ?: fmt.wString("cipher"))?.let { cipher ->
                    decipherSignatureCipher?.invoke(cipher)
                }
                ?: continue
            val finalUrl = postProcessUrl?.invoke(directUrl) ?: directUrl
            val containerMime = mimeRaw.substringBefore(';').trim()
            val codecs = CODEC_PARAM_REGEX.find(mimeRaw)?.groupValues?.getOrNull(1)
            val bitrate = fmt.wInt("averageBitrate") ?: fmt.wInt("bitrate") ?: 0

            if (containerMime.startsWith("video/", ignoreCase = true)) {
                val height = fmt.wInt("height")
                    ?: Regex("""(\d{3,4})p""").find(fmt.wString("qualityLabel").orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
                videos += WatchVideoStream(
                    url = finalUrl,
                    width = fmt.wInt("width"),
                    height = height,
                    fps = fmt.wInt("fps") ?: 30,
                    bitrate = bitrate.coerceAtLeast(0),
                    mimeType = containerMime,
                    codecs = codecs,
                    isVideoOnly = isAdaptive,
                    requestHeaders = streamHeaders,
                )
            } else if (containerMime.startsWith("audio/", ignoreCase = true)) {
                val isOpus = containerMime.contains("webm", ignoreCase = true) ||
                    codecs.orEmpty().contains("opus", ignoreCase = true)
                val trackObj = fmt.wObj("audioTrack")
                val trackId = trackObj?.wString("id")?.trim()?.takeIf(String::isNotBlank)
                val trackName = trackObj?.wString("displayName")?.trim()?.takeIf(String::isNotBlank)
                val isDefault = (trackObj?.get("audioIsDefault") as? JsonPrimitive)?.booleanOrNull ?: false
                val localeTag = trackId?.substringBefore('.')?.takeIf(String::isNotBlank)
                val lowerTrackName = trackName.orEmpty().lowercase()
                val trackKind = when {
                    lowerTrackName.contains("original") && !lowerTrackName.contains("dubbed") -> WatchAudioTrackKind.ORIGINAL
                    lowerTrackName.contains("dubbed") || lowerTrackName.contains("translated") -> WatchAudioTrackKind.DUBBED
                    lowerTrackName.contains("descriptive") || lowerTrackName.contains("description") -> WatchAudioTrackKind.DESCRIPTIVE
                    trackId != null && trackId.endsWith(".4") -> WatchAudioTrackKind.ORIGINAL
                    trackId != null && trackId.endsWith(".10") -> WatchAudioTrackKind.DUBBED
                    isDefault && trackId != null -> WatchAudioTrackKind.ORIGINAL
                    trackId != null -> WatchAudioTrackKind.SECONDARY
                    else -> WatchAudioTrackKind.UNKNOWN
                }
                audios += WatchAudioStream(
                    url = finalUrl,
                    mimeType = containerMime,
                    bitrate = bitrate.coerceAtLeast(0),
                    isOpus = isOpus,
                    trackId = trackId,
                    trackName = trackName,
                    localeTag = localeTag,
                    trackKind = trackKind,
                    requestHeaders = streamHeaders,
                )
            }
        }

        return ParsedPlayerPayload(
            playabilityStatus = status,
            playabilityReason = reason,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailUrl = thumbUrl,
            description = description,
            durationMs = durationSec.coerceAtLeast(0L) * 1000L,
            viewCount = viewCount,
            uploadDateText = WatchUrlAndTimeUtils.formatUploadDateText(rawDate),
            isLive = isLive,
            hlsUrl = hlsUrl,
            videoStreams = videos,
            audioStreams = audios,
        )
    }

    fun parseNextMetadata(rawJson: String, currentVideoId: String): ParsedNextMetadata {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return ParsedNextMetadata()
        val related = parseMixedSearchRoot(root).entities
            .mapNotNull { (it as? WatchSearchEntity.Video)?.item }
            .filter { it.videoId != currentVideoId }
            .distinctBy { it.videoId }
            .take(24)

        val ownerNodes = mutableListOf<Pair<String, JsonObject>>()
        collectRenderers(
            element = root,
            targetKeys = setOf("videoOwnerRenderer", "videoPrimaryInfoRenderer", "macroMarkersListItemRenderer", "chapterRenderer"),
            out = ownerNodes,
        )
        val ownerObj = ownerNodes.firstOrNull { it.first == "videoOwnerRenderer" }?.second
        val primaryObj = ownerNodes.firstOrNull { it.first == "videoPrimaryInfoRenderer" }?.second

        val nextTitle = primaryObj?.wObj("title")?.wText()
        val ownerRuns = ownerObj?.wObj("title")?.wArray("runs")?.mapNotNull { it as? JsonObject }.orEmpty()
        val nextChannelName = ownerObj?.wObj("title")?.wText()
            ?: ownerRuns.firstOrNull()?.wString("text")?.trim()?.takeIf(String::isNotBlank)
        val nextChannelId = ownerObj?.wObj("navigationEndpoint")?.wObj("browseEndpoint")?.wString("browseId")?.trim()
            ?: ownerRuns.firstOrNull()?.wObj("navigationEndpoint")?.wObj("browseEndpoint")?.wString("browseId")?.trim()
        val avatarUrl = ownerObj?.wObj("thumbnail")?.wBestThumbnailUrl()
        val subscriberText = ownerObj?.wObj("subscriberCountText")?.wText()
        val dateText = primaryObj?.wObj("dateText")?.wText()
            ?: primaryObj?.wObj("relativeDateText")?.wText()

        val chapters = ownerNodes
            .filter { it.first == "macroMarkersListItemRenderer" || it.first == "chapterRenderer" }
            .mapNotNull { (_, ch) ->
                val title = (ch.wObj("title") ?: ch.wObj("name"))?.wText() ?: return@mapNotNull null
                val startSec = ch.wObj("onTap")?.wObj("watchEndpoint")?.wInt("startTimeSeconds")?.toLong()
                    ?: ch.wObj("timeDescription")?.wText()?.let(::parseDurationText)?.toLong()
                    ?: ch.wInt("timeRangeStartMillis")?.let { it / 1000L }
                    ?: return@mapNotNull null
                WatchChapter(
                    title = title,
                    startMs = startSec.coerceAtLeast(0L) * 1000L,
                    thumbnailUrl = ch.wObj("thumbnail")?.wBestThumbnailUrl(),
                )
            }
            .distinctBy { it.startMs }
            .sortedBy { it.startMs }

        return ParsedNextMetadata(
            videoTitle = nextTitle,
            channelName = nextChannelName,
            channelId = nextChannelId?.takeIf(String::isNotBlank),
            channelAvatarUrl = avatarUrl,
            subscriberCountText = subscriberText,
            uploadDateText = dateText,
            chapters = chapters,
            relatedVideos = related,
        )
    }

    private fun JsonObject.wInt(key: String): Int? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
}
