package com.neonsong.app.data.music

import com.neonsong.app.data.ytmusic.YtConnection
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal object InnerTubeResponseParsers {
    private val IGNORED_ENTITY_DETAILS = setOf("Artist", "Album", "Single", "EP", "Playlist", "·", "•")
    private val IGNORED_TRACK_DETAILS = setOf("Song", "Video", "Explicit", "E", "·", "•")
    internal val YEAR_REGEX = Regex("""^\d{4}$""")
    private val AUTH_USER_REGEX = Regex("""(?:authuser[=/]|/u/)(\d+)""", RegexOption.IGNORE_CASE)
    private val PAGE_ID_REGEX = Regex("""pageid=([^&]+)""", RegexOption.IGNORE_CASE)

    internal fun playlistHeader(root: JsonElement): JsonObject? {
        val rootObj = root as? JsonObject ?: return findFirstHeaderRenderer(root)
        val header = rootObj.obj("header")
        return header?.obj("musicDetailHeaderRenderer")
            ?: header?.obj("musicResponsiveHeaderRenderer")
            ?: header?.obj("musicEditablePlaylistDetailHeaderRenderer")?.obj("header")?.obj("musicResponsiveHeaderRenderer")
            ?: header?.obj("musicEditablePlaylistDetailHeaderRenderer")?.obj("header")?.obj("musicDetailHeaderRenderer")
            ?: header?.obj("musicEditablePlaylistDetailHeaderRenderer")
            ?: header?.obj("musicVisualHeaderRenderer")
            ?: header?.obj("musicHeaderRenderer")
            ?: header?.obj("playlistHeaderRenderer")
            ?: findFirstHeaderRenderer(root)
    }

    internal fun findFirstHeaderRenderer(root: JsonElement): JsonObject? {
        val renderers = mutableListOf<JsonObject>()
        collectObjects(root, "musicResponsiveHeaderRenderer", renderers)
        collectObjects(root, "musicDetailHeaderRenderer", renderers)
        collectObjects(root, "musicEditablePlaylistDetailHeaderRenderer", renderers)
        collectObjects(root, "musicVisualHeaderRenderer", renderers)
        collectObjects(root, "musicHeaderRenderer", renderers)
        return renderers.firstOrNull()
    }

    internal fun extractTitleFromHeader(header: JsonObject?, root: JsonElement): String? {
        if (header != null) {
            val runsText = header.obj("title")?.array("runs")
                ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
                ?.trim()?.takeIf { it.isNotBlank() }
            if (runsText != null) return runsText

            val nestedHeader = header.obj("header")?.obj("musicResponsiveHeaderRenderer")
                ?: header.obj("header")?.obj("musicDetailHeaderRenderer")
                ?: header.obj("header")
            if (nestedHeader != null) {
                val nestedRuns = nestedHeader.obj("title")?.array("runs")
                    ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
                    ?.trim()?.takeIf { it.isNotBlank() }
                if (nestedRuns != null) return nestedRuns
            }

            val simpleTitle = header.obj("title")?.string("simpleText")
                ?: header.string("title")
            if (!simpleTitle.isNullOrBlank()) return simpleTitle.trim()
        }

        val titles = mutableListOf<JsonObject>()
        collectObjects(root, "musicResponsiveHeaderRenderer", titles)
        for (h in titles) {
            val t = h.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }?.trim()
            if (!t.isNullOrBlank()) return t
        }
        return null
    }

    internal fun findFirstAuthor(header: JsonObject?): String? {
        if (header == null) return null
        return header.obj("subtitle")?.array("runs")?.firstOrNull()?.asObject()?.string("text")
            ?: header.obj("straplineTextOne")?.array("runs")?.firstOrNull()?.asObject()?.string("text")
            ?: header.obj("secondSubtitle")?.array("runs")?.firstOrNull()?.asObject()?.string("text")
    }

    internal fun extractArtworkFromHeader(header: JsonObject?, root: JsonElement): String? {
        if (header != null) {
            extractThumbnailsUrl(header)?.let { return it }
        }
        val thumbObjects = mutableListOf<JsonObject>()
        collectObjects(root, "musicResponsiveHeaderRenderer", thumbObjects)
        collectObjects(root, "musicDetailHeaderRenderer", thumbObjects)
        collectObjects(root, "musicEditablePlaylistDetailHeaderRenderer", thumbObjects)
        collectObjects(root, "musicVisualHeaderRenderer", thumbObjects)
        collectObjects(root, "musicThumbnailRenderer", thumbObjects)
        for (to in thumbObjects) {
            extractThumbnailsUrl(to)?.let { return it }
        }
        return null
    }

    /**
     * Parses `getAccountSwitcherEndpoint` rows (`accountItem`, not
     * `accountItemRenderer`). Brand channels carry
     * `supportedTokens[].pageIdToken.pageId`; the main channel has no
     * `pageIdToken`. Multi-login index comes from
     * `accountSigninToken.signinUrl`'s `authuser=N` (brand rows under the
     * first login carry `authuser=0&pageid=...`).
     */
    internal fun parseAccountSwitcherChannels(root: JsonObject): List<YtChannelOption> {
        val items = mutableListOf<JsonObject>()
        collectObjects(root, "accountItem", items)
        if (items.isEmpty()) return emptyList()
        val options = mutableListOf<YtChannelOption>()
        for (item in items) {
            val name = item.obj("accountName")?.string("simpleText")?.trim()
                ?: item.obj("accountName")?.array("runs")?.firstOrNull()
                    ?.asObject()?.string("text")?.trim()
                ?: continue
            if (name.isBlank()) continue
            // "Other accounts" rows without a channel are still useful as
            // multi-login targets, but nameless rows never are.
            val (pageId, authUser, isSelected) = findSwitcherToken(item)
            val photo = item.obj("accountPhoto")?.obj("thumbnails")?.array("thumbnails")
                ?.lastOrNull()?.asObject()?.string("url")
                ?: extractThumbnailsUrl(item)
            val handle = item.obj("channelHandle")?.array("runs")?.firstOrNull()
                ?.asObject()?.string("text")
            options += YtChannelOption(
                channelId = null,
                authUserIndex = authUser,
                accountName = name,
                channelHandle = handle,
                photoUrl = photo,
                isActive = isSelected,
                pageId = pageId.orEmpty(),
            )
        }
        return options.distinctBy { Triple(it.pageId, it.authUserIndex, it.accountName.lowercase()) }
    }

    /** Marks the locally selected channel active (server `isSelected` is only
     *  a fallback for fresh logins — we switch per-request, never server-side). */
    internal fun markActiveChannel(options: List<YtChannelOption>, current: YtConnection): List<YtChannelOption> {
        if (options.isEmpty()) return options
        val matchIndex = options.indexOfFirst { option ->
            option.pageId == current.pageId &&
                option.channelId == current.onBehalfOfUser &&
                option.authUserIndex == current.authUserIndex
        }
        val resolved = if (matchIndex >= 0) {
            options.mapIndexed { index, option -> option.copy(isActive = index == matchIndex) }
        } else if (options.none { it.isActive }) {
            // No stored selection and no server hint: default (blank pageId) first.
            options.mapIndexed { index, option ->
                option.copy(isActive = index == options.indexOfFirst { it.pageId.isBlank() }.takeIf { it >= 0 } ?: 0)
            }
        } else {
            options
        }
        return resolved.sortedByDescending { it.isActive }
    }

    private data class SwitcherToken(
        val pageId: String?,
        val authUserIndex: Int?,
        val isSelected: Boolean,
    )

    private fun findSwitcherToken(item: JsonObject): SwitcherToken {
        var pageId: String? = null
        var pageIdFromUrl: String? = null
        var authUser: Int? = null
        var isSelected = false
        fun visit(element: JsonElement) {
            when (element) {
                is JsonObject -> element.forEach { (key, child) ->
                    if (child is JsonPrimitive && child.isString) {
                        val value = child.contentOrNull.orEmpty()
                        when (key) {
                            "pageId" -> if (pageId == null && value.isNotBlank()) pageId = value
                            "signinUrl", "signinurl" -> {
                                if (authUser == null) {
                                    AUTH_USER_REGEX.find(value)?.groupValues
                                        ?.getOrNull(1)?.toIntOrNull()?.let { authUser = it }
                                }
                                if (pageIdFromUrl == null) {
                                    PAGE_ID_REGEX.find(value)?.groupValues
                                        ?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { pageIdFromUrl = it }
                                }
                            }
                        }
                        if (authUser == null) {
                            AUTH_USER_REGEX.find(value)?.groupValues
                                ?.getOrNull(1)?.toIntOrNull()?.let { authUser = it }
                        }
                    } else if (child is JsonPrimitive) {
                        if (key == "isSelected" && child.toString() == "true") isSelected = true
                    }
                    visit(child)
                }
                is JsonArray -> element.forEach(::visit)
                else -> Unit
            }
        }
        visit(item)
        return SwitcherToken(pageId ?: pageIdFromUrl, authUser, isSelected)
    }

    /** Scoped search for a channel delegation token inside one menu entry. */
    internal fun findChannelToken(item: JsonObject): Pair<String?, Int?> {
        var onBehalf: String? = null
        var channelId: String? = null
        var browseId: String? = null
        var authUser: Int? = null
        fun visit(element: JsonElement) {
            when (element) {
                is JsonObject -> element.forEach { (key, child) ->
                    if (child is JsonPrimitive && child.isString) {
                        val value = child.contentOrNull.orEmpty()
                        when (key) {
                            "onBehalfOfUser" -> if (value.isNotBlank()) onBehalf = value
                            "channelId" -> if (value.isChannelId()) channelId = value
                            "browseId" -> if (value.isChannelId()) browseId = value
                        }
                        if (authUser == null) {
                            AUTH_USER_REGEX.find(value)?.groupValues
                                ?.getOrNull(1)?.toIntOrNull()?.let { authUser = it }
                        }
                    }
                    visit(child)
                }
                is JsonArray -> element.forEach(::visit)
                else -> Unit
            }
        }
        visit(item)
        return Pair(onBehalf ?: channelId ?: browseId, authUser)
    }

    private fun String.isChannelId(): Boolean =
        startsWith("UC") && length >= 20 && all { it.isLetterOrDigit() || it == '_' || it == '-' }


    /** Only playlist rows and their continuation, excluding recommendation shelves. */
    internal fun playlistTrackContainers(root: JsonElement): List<JsonElement> {
        val shelves = mutableListOf<JsonObject>()
        collectObjects(root, "musicPlaylistShelfRenderer", shelves)
        collectObjects(root, "musicPlaylistShelfContinuation", shelves)
        collectObjects(root, "playlistVideoListRenderer", shelves)
        collectObjects(root, "playlistVideoListContinuation", shelves)
        if (shelves.isNotEmpty()) return shelves

        val musicShelves = mutableListOf<JsonObject>()
        collectObjects(root, "musicShelfRenderer", musicShelves)
        val validShelves = musicShelves.filter { parseSongRenderers(it).isNotEmpty() }
        if (validShelves.isNotEmpty()) return validShelves

        val continuations = root.obj("continuationContents")
        continuations?.obj("musicShelfContinuation")?.let { return listOf(it) }
        return listOf("onResponseReceivedActions", "onResponseReceivedEndpoints", "onResponseReceivedCommands")
            .flatMap { key -> root.array(key).orEmpty() }
            .mapNotNull { action ->
                (action.obj("appendContinuationItemsAction") ?: action.obj("reloadContinuationItemsCommand"))
                    ?.array("continuationItems")
            }
    }

    internal fun playlistTrackContinuationToken(container: JsonElement): String? {
        val contents = (container as? JsonArray) ?: container.array("contents")
        if (contents != null) {
            for (i in contents.indices.reversed()) {
                val item = contents[i].asObject() ?: continue
                val continuationItem = item.obj("continuationItemRenderer") ?: continue
                val commands = mutableListOf<JsonObject>()
                collectObjects(continuationItem, "continuationCommand", commands)
                commands.firstNotNullOfOrNull { command ->
                    command.string("token")?.takeIf(String::isNotBlank)
                }?.let { return it }
                val nextData = mutableListOf<JsonObject>()
                collectObjects(continuationItem, "nextContinuationData", nextData)
                nextData.firstNotNullOfOrNull {
                    it.string("continuation")?.takeIf(String::isNotBlank)
                }?.let { return it }
            }
        }
        val commands = mutableListOf<JsonObject>()
        collectObjects(container, "continuationCommand", commands)
        commands.firstNotNullOfOrNull { command ->
            command.string("token")?.takeIf(String::isNotBlank)
        }?.let { return it }

        val continuations = mutableListOf<JsonObject>()
        collectObjects(container, "nextContinuationData", continuations)
        return continuations.firstNotNullOfOrNull {
            it.string("continuation")?.takeIf(String::isNotBlank)
        }
    }

    /** First continuation token anywhere in the tree (grid/list fallbacks). */
    internal fun genericContinuationToken(root: JsonElement): String? {
        val commands = mutableListOf<JsonObject>()
        collectObjects(root, "continuationCommand", commands)
        commands.firstNotNullOfOrNull { cmd ->
            cmd.string("token")?.takeIf(String::isNotBlank)
        }?.let { return it }

        val legacyItems = mutableListOf<JsonObject>()
        collectObjects(root, "nextContinuationData", legacyItems)
        return legacyItems.firstNotNullOfOrNull { it.string("continuation")?.takeIf(String::isNotBlank) }
    }

    internal fun extractSetVideoId(renderer: JsonObject): String? {
        (renderer["setVideoId"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)?.let { return it }
        renderer.obj("playlistItemData")?.let { data ->
            (data.string("playlistSetVideoId") ?: data.string("videoSetVideoId") ?: data.string("setVideoId"))
                ?.takeIf(String::isNotBlank)?.let { return it }
        }
        val editEndpoints = mutableListOf<JsonObject>()
        collectObjects(renderer, "playlistEditEndpoint", editEndpoints)
        for (ep in editEndpoints) {
            val actions = ep.array("actions") ?: continue
            for (action in actions) {
                val actObj = action.asObject() ?: continue
                val svId = actObj.string("setVideoId")
                if (!svId.isNullOrBlank()) return svId
            }
        }
        return findString(renderer, "setVideoId") ?: findString(renderer, "playlistSetVideoId")
    }

    internal fun parseAlbumTwoRowItems(container: JsonObject, defaultType: String): List<com.neonsong.app.data.model.ArtistAlbumItem> {
        val items = mutableListOf<JsonObject>()
        collectObjects(container, "musicTwoRowItemRenderer", items)
        return items.mapNotNull { item ->
            val title = item.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
                ?: item.obj("title")?.string("simpleText")
                ?: return@mapNotNull null
            val nav = item.obj("navigationEndpoint")?.obj("browseEndpoint")
                ?: item.obj("title")?.array("runs")?.firstOrNull()?.asObject()?.obj("navigationEndpoint")?.obj("browseEndpoint")
            val browseId = nav?.string("browseId") ?: ""
            val subtitleRuns = item.obj("subtitle")?.array("runs")?.mapNotNull { it.asObject()?.string("text") }.orEmpty()
            val year = subtitleRuns.firstOrNull { it.trim().matches(YEAR_REGEX) }
            val type = subtitleRuns.firstOrNull { it.equals("Single", true) || it.equals("EP", true) || it.equals("Album", true) } ?: defaultType
            val thumbs = item.obj("thumbnailRenderer")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.array("thumbnails")
                ?: item.obj("thumbnail")?.array("thumbnails")
            val artworkUrl = thumbs?.lastOrNull()?.asObject()?.string("url")?.highResolutionArtwork()

            com.neonsong.app.data.model.ArtistAlbumItem(
                title = title.trim(),
                browseId = browseId,
                year = year,
                type = type,
                artworkUrl = artworkUrl,
            )
        }
    }

    internal fun parseArtistTwoRowItems(container: JsonObject): List<com.neonsong.app.data.model.ArtistSummaryItem> {
        val items = mutableListOf<JsonObject>()
        collectObjects(container, "musicTwoRowItemRenderer", items)
        return items.flatMap { item ->
            val title = item.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
                ?: item.obj("title")?.string("simpleText")
                ?: return@flatMap emptyList()
            val nav = item.obj("navigationEndpoint")?.obj("browseEndpoint")
                ?: item.obj("title")?.array("runs")?.firstOrNull()?.asObject()?.obj("navigationEndpoint")?.obj("browseEndpoint")
            val browseId = nav?.string("browseId") ?: ""
            val subtitle = item.obj("subtitle")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            val thumbs = item.obj("thumbnailRenderer")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.array("thumbnails")
                ?: item.obj("thumbnail")?.array("thumbnails")
            val artworkUrl = thumbs?.lastOrNull()?.asObject()?.string("url")?.highResolutionArtwork()

            val split = com.neonsong.app.util.ArtistHelper.splitArtists(title)
            split.mapIndexed { index, singleName ->
                com.neonsong.app.data.model.ArtistSummaryItem(
                    name = singleName,
                    browseId = if (split.size == 1 || index == 0) browseId else "",
                    artworkUrl = artworkUrl,
                    subtitle = subtitle?.takeIf { it.isNotBlank() },
                )
            }
        }.distinctBy { it.name.lowercase().trim() }
    }

    private fun JsonObject.albumId(): String? =
        obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.takeIf { it.startsWith("MPRE") }

    internal fun parseSongRenderers(root: JsonElement): List<YouTubeMusicTrack> {
        val songs = mutableListOf<YouTubeMusicTrack>()
        val cardRenderers = mutableListOf<JsonObject>()
        collectObjects(root, "musicCardShelfRenderer", cardRenderers)
        songs.addAll(cardRenderers.mapNotNull(::parseCardShelfSong))

        val renderers = mutableListOf<JsonObject>()
        collectObjects(root, "musicResponsiveListItemRenderer", renderers)
        songs.addAll(renderers.mapNotNull(::parseSong))


        val queueRenderers = mutableListOf<JsonObject>()
        collectObjects(root, "playlistPanelVideoRenderer", queueRenderers)
        songs.addAll(queueRenderers.mapNotNull(::parsePlaylistPanelSong))

        if (songs.isEmpty()) {
            val ytVideos = mutableListOf<JsonObject>()
            collectObjects(root, "playlistVideoRenderer", ytVideos)
            songs.addAll(ytVideos.mapNotNull(::parsePlaylistVideoRenderer))
        }

        if (songs.isEmpty()) {
            val generalVideos = mutableListOf<JsonObject>()
            collectObjects(root, "videoRenderer", generalVideos)
            collectObjects(root, "compactVideoRenderer", generalVideos)
            songs.addAll(generalVideos.mapNotNull(::parseVideoRenderer))
        }
        return songs.distinctBy { it.videoId }.filter { it.videoId.isNotBlank() }
    }

    internal fun extractMusicVideoType(renderer: JsonObject): String? {
        val nav = renderer.obj("navigationEndpoint")?.obj("watchEndpoint")
            ?: renderer.obj("title")?.array("runs")?.firstOrNull()?.asObject()?.obj("navigationEndpoint")?.obj("watchEndpoint")
            ?: renderer.obj("overlay")?.obj("musicItemThumbnailOverlayRenderer")
                ?.obj("content")?.obj("musicPlayButtonRenderer")
                ?.obj("playNavigationEndpoint")?.obj("watchEndpoint")
        return nav?.obj("watchEndpointMusicSupportedConfigs")
            ?.obj("watchEndpointMusicConfig")
            ?.string("musicVideoType")
            ?: findString(renderer, "musicVideoType")
    }

    internal fun extractArtistChannelId(renderer: JsonObject): String? {
        val runs = buildList {
            renderer.obj("ownerText")?.array("runs")?.mapNotNull { it.asObject() }?.let(::addAll)
            renderer.obj("longBylineText")?.array("runs")?.mapNotNull { it.asObject() }?.let(::addAll)
            renderer.obj("shortBylineText")?.array("runs")?.mapNotNull { it.asObject() }?.let(::addAll)
        }
        return runs.firstOrNull {
            it.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
        }?.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
    }

    private fun isVerifiedOwnerBadge(renderer: JsonObject): Boolean {
        val badges = renderer.array("ownerBadges") ?: return false
        return badges.any { el ->
            val style = el.asObject()?.obj("metadataBadgeRenderer")?.string("style").orEmpty()
            style.contains("VERIFIED", ignoreCase = true) || style.contains("ARTIST", ignoreCase = true)
        }
    }

    internal fun parseShortsLockup(renderer: JsonObject): YouTubeMusicTrack? {
        val reelEndpoint = renderer.obj("onTap")?.obj("innertubeCommand")?.obj("reelWatchEndpoint")
        val videoId = reelEndpoint?.string("videoId")
            ?: findString(renderer, "videoId")
            ?: return null
        val overlay = renderer.obj("overlayMetadata")
        val title = overlay?.obj("primaryText")?.string("content")
            ?: renderer.obj("accessibilityText")?.string("content")
            ?: return null
        val artwork = reelEndpoint?.obj("thumbnail")?.array("thumbnails")?.lastOrNull()?.asObject()?.string("url")
            ?: extractThumbnailsUrl(renderer)
        return YouTubeMusicTrack(
            videoId = videoId,
            title = title.trim(),
            artist = "",
            album = null,
            artworkUrl = artwork,
            durationSeconds = null,
            isShortForm = true,
        )
    }

    internal fun parseReelItemRenderer(renderer: JsonObject): YouTubeMusicTrack? {
        val videoId = renderer.string("videoId")
            ?: renderer.obj("navigationEndpoint")?.obj("reelWatchEndpoint")?.string("videoId")
            ?: return null
        val title = renderer.obj("headline")?.string("simpleText")
            ?: renderer.obj("headline")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?: return null
        val artwork = renderer.obj("thumbnail")?.array("thumbnails")?.lastOrNull()?.asObject()?.string("url")
        return YouTubeMusicTrack(
            videoId = videoId,
            title = title.trim(),
            artist = "",
            album = null,
            artworkUrl = artwork,
            durationSeconds = null,
            isShortForm = true,
        )
    }

    internal fun parseVideoRenderer(renderer: JsonObject): YouTubeMusicTrack? {
        val videoId = renderer.string("videoId") ?: return null
        val title = renderer.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?: renderer.obj("title")?.string("simpleText")
            ?: return null
        val ownerRuns = renderer.obj("ownerText")?.array("runs")?.mapNotNull { it.asObject() }
            ?: renderer.obj("shortBylineText")?.array("runs")?.mapNotNull { it.asObject() }
            ?: emptyList()
        val artist = ownerRuns.firstOrNull()?.string("text") ?: "Unknown artist"
        val channelId = ownerRuns.firstOrNull()
            ?.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
        val duration = renderer.obj("lengthText")?.string("simpleText")?.let(::parseDuration)
            ?: renderer.string("lengthSeconds")?.toIntOrNull()
        val thumbnails = renderer.obj("thumbnail")?.array("thumbnails")
        val artwork = thumbnails?.lastOrNull()?.asObject()?.string("url")?.highResolutionArtwork()
        val isShortOverlay = renderer.array("thumbnailOverlays")?.any { overlay ->
            val style = overlay.asObject()?.obj("thumbnailOverlayTimeStatusRenderer")?.string("style").orEmpty()
            style.equals("SHORTS", ignoreCase = true)
        } == true || renderer.obj("navigationEndpoint")?.obj("reelWatchEndpoint") != null
        return YouTubeMusicTrack(
            videoId = videoId,
            title = title,
            artist = artist,
            album = null,
            artworkUrl = artwork,
            durationSeconds = duration,
            channelId = channelId,
            isVerifiedArtistChannel = isVerifiedOwnerBadge(renderer),
            isShortForm = isShortOverlay,
        )
    }

    /** Home carousels use compact two-row cards. Only cards whose own
     * navigation is a direct watch endpoint are songs; album, artist and
     * playlist cards are deliberately ignored. */
    internal fun parseHomeFeedSongs(root: JsonElement): List<YouTubeMusicTrack> {
        val rows = mutableListOf<JsonObject>()
        collectObjects(root, "musicResponsiveListItemRenderer", rows)
        val songs = rows.filter { row ->
            directWatchVideoId(row) != null
        }.mapNotNull(::parseSong).toMutableList()
        val renderers = mutableListOf<JsonObject>()
        collectObjects(root, "musicTwoRowItemRenderer", renderers)
        songs += renderers.mapNotNull(::parseTwoRowSong)
        return songs.distinctBy { it.videoId }.filter { it.videoId.isNotBlank() }
    }

    /**
     * Extracts the shelf title, optional strapline/subtitle, and the "more"
     * chevron's browse destination from a carousel renderer header.
     * Pattern follows YouTube Music's musicCarouselShelfBasicHeaderRenderer.
     * The triple is (title, subtitle, moreBrowseId); subtitle folds strapline
     * and subtitle the same way the previous Pair returned it.
     */
    internal fun parseCarouselShelfHeaderFull(carouselRenderer: JsonObject): Triple<String, String?, String?>? {
        val header = carouselRenderer.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")
            ?: carouselRenderer.obj("header")?.obj("musicShelfHeaderRenderer")
            ?: return null
        val title = header.obj("title")?.array("runs")?.joinToString("") {
            it.asObject()?.string("text").orEmpty()
        }?.trim()?.takeIf { it.isNotBlank() }
            ?: header.obj("title")?.string("simpleText")?.trim()?.takeIf { it.isNotBlank() }
            ?: return null

        val subtitle = (header.obj("strapline") ?: header.obj("subtitle"))?.array("runs")?.joinToString("") {
            it.asObject()?.string("text").orEmpty()
        }?.trim()?.takeIf { it.isNotBlank() }
            ?: (header.obj("strapline") ?: header.obj("subtitle"))?.string("simpleText")?.trim()?.takeIf { it.isNotBlank() }

        val moreBrowseId = header.obj("moreContentButton")
            ?.obj("buttonRenderer")
            ?.obj("navigationEndpoint")
            ?.obj("browseEndpoint")
            ?.string("browseId")
            ?.takeIf { it.isNotBlank() }

        return Triple(title, subtitle, moreBrowseId)
    }

    internal fun parseCarouselShelfHeader(carouselRenderer: JsonObject): Pair<String, String?>? {
        val full = parseCarouselShelfHeaderFull(carouselRenderer) ?: return null
        return full.first to full.second
    }

    /**
     * Parses a single musicCarouselShelfRenderer into a HomeShelf.
     * Extracts title and subtitle via [parseCarouselShelfHeader], then parses
     * child items (musicTwoRowItemRenderer and musicResponsiveListItemRenderer) into
     * [HomeShelfItem.Track] or [HomeShelfItem.Playlist], skipping items without a usable ID.
     *
     * Adapted from Metrolist's HomePage.Section.fromMusicCarouselShelfRenderer (GPL-3.0).
     */
    internal fun parseCarouselShelf(carouselRenderer: JsonObject): HomeShelf? {
        val headerFull = parseCarouselShelfHeaderFull(carouselRenderer) ?: return null
        val title = headerFull.first
        val subtitle = headerFull.second
        val moreBrowseId = headerFull.third
        val contents = carouselRenderer.array("contents") ?: return null
        val items = mutableListOf<HomeShelfItem>()

        for (contentElement in contents) {
            val contentObj = contentElement.asObject() ?: continue
            val twoRow = contentObj.obj("musicTwoRowItemRenderer")
            if (twoRow != null) {
                val twoRowNav = twoRow.obj("navigationEndpoint")
                val extras = parseHomeItemExtras(twoRow, twoRowNav, ::parseSong)
                val cardData = parseHomeCardData(twoRow)
                // Check if this two-row card is a playable song
                val song = parseTwoRowSong(twoRow)
                if (song != null && song.videoId.isNotBlank()) {
                    items.add(
                        HomeShelfItem.Track(
                            song,
                            aspectRatio = extras.aspectRatio,
                            itemType = extras.itemType,
                            caption = extras.caption,
                            cardData = cardData,
                        )
                    )
                    continue
                }

                // Otherwise check if it's a playlist or album card
                val nav = twoRowNav?.obj("browseEndpoint")
                    ?: twoRow.obj("title")?.array("runs")?.firstOrNull()?.asObject()?.obj("navigationEndpoint")?.obj("browseEndpoint")
                    ?: twoRow.obj("thumbnailOverlay")?.obj("musicItemThumbnailOverlayRenderer")?.obj("content")
                        ?.obj("musicPlayButtonRenderer")?.obj("playNavigationEndpoint")?.obj("watchEndpoint")
                    ?: twoRow.obj("onTap")?.obj("browseEndpoint")
                val browseId = nav?.string("browseId") ?: nav?.string("playlistId")

                // Skip cards with no id or artist cards (UC-prefixed browse IDs)
                if (browseId.isNullOrBlank() || browseId.startsWith("UC")) continue

                val playlistId = if (browseId.startsWith("VL")) browseId.removePrefix("VL") else browseId
                val itemTitle = twoRow.obj("title")?.array("runs")?.joinToString("") {
                    it.asObject()?.string("text").orEmpty()
                }?.trim()?.takeIf { it.isNotBlank() }
                    ?: twoRow.obj("title")?.string("simpleText")?.trim()?.takeIf { it.isNotBlank() }
                    ?: continue

                val subtitleRuns = twoRow.obj("subtitle")?.array("runs")?.mapNotNull { it.asObject() }.orEmpty()
                val author = subtitleRuns.firstOrNull {
                    it.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
                }?.string("text") ?: subtitleRuns.firstOrNull()?.string("text")
                    ?.takeUnless { it.equals("Playlist", ignoreCase = true) }
                val trackCountText = subtitleRuns.mapNotNull { it.string("text") }
                    .lastOrNull { "song" in it.lowercase() || "track" in it.lowercase() }
                val artwork = extractThumbnailsUrl(twoRow)

                items.add(
                    HomeShelfItem.Playlist(
                        YouTubePlaylistSummary(
                            id = playlistId,
                            title = itemTitle,
                            author = author?.trim(),
                            trackCountText = trackCountText,
                            artworkUrl = artwork,
                        ),
                        aspectRatio = extras.aspectRatio,
                        itemType = extras.itemType ?: "playlist",
                        caption = extras.caption,
                        collageArtworkUrls = extras.collageArtworkUrls,
                        previewSongs = extras.previewSongs,
                        cardData = cardData,
                    )
                )
                continue
            }

            val responsive = contentObj.obj("musicResponsiveListItemRenderer")
            if (responsive != null) {
                val song = parseSong(responsive)
                if (song != null && song.videoId.isNotBlank()) {
                    items.add(HomeShelfItem.Track(song))
                    continue
                }

                // Check for playlist/album responsive row
                val nav = responsive.array("flexColumns")?.firstOrNull()?.asObject()
                    ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")
                    ?.array("runs")?.firstOrNull()?.asObject()
                    ?.obj("navigationEndpoint")?.obj("browseEndpoint")
                    ?: responsive.obj("navigationEndpoint")?.obj("browseEndpoint")
                val browseId = nav?.string("browseId") ?: nav?.string("playlistId")
                if (browseId.isNullOrBlank() || browseId.startsWith("UC")) continue

                val playlistId = if (browseId.startsWith("VL")) browseId.removePrefix("VL") else browseId
                val itemTitle = responsive.array("flexColumns")?.firstOrNull()?.asObject()
                    ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")
                    ?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }?.trim()
                    ?: continue
                if (itemTitle.isBlank()) continue

                val subtitleRuns = responsive.array("flexColumns")?.getOrNull(1)?.asObject()
                    ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.array("runs")
                    ?.mapNotNull { it.asObject() }.orEmpty()
                val author = subtitleRuns.firstOrNull {
                    it.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
                }?.string("text") ?: subtitleRuns.firstOrNull()?.string("text")
                val artwork = extractThumbnailsUrl(responsive)

                items.add(
                    HomeShelfItem.Playlist(
                        YouTubePlaylistSummary(
                            id = playlistId,
                            title = itemTitle,
                            author = author?.trim(),
                            trackCountText = null,
                            artworkUrl = artwork,
                        ),
                        itemType = "playlist",
                    )
                )
            }
        }

        if (items.isEmpty()) return null
        return HomeShelf(
            title = title,
            subtitle = subtitle,
            items = items,
            strapline = subtitle,
            moreBrowseId = moreBrowseId,
            playAllButton = parseHomePlayAllButton(carouselRenderer),
            sourceItemCount = contents.size,
        )
    }

    /**
     * Parses the Home feed response into native YouTube Music carousel shelves in original order.
     * Walks contents.singleColumnBrowseResultsRenderer.tabs[0].tabRenderer.content.sectionListRenderer.contents
     * and maps each musicCarouselShelfRenderer using [parseCarouselShelf].
     */
    internal fun parseHomeShelves(root: JsonElement): List<HomeShelf> {
        val rootObj = root.asObject() ?: return emptyList()
        val sectionContents = rootObj.obj("contents")
            ?.obj("singleColumnBrowseResultsRenderer")
            ?.array("tabs")
            ?.firstOrNull()?.asObject()
            ?.obj("tabRenderer")
            ?.obj("content")
            ?.obj("sectionListRenderer")
            ?.array("contents")

        val carousels = if (sectionContents != null) {
            sectionContents.mapNotNull { it.asObject()?.obj("musicCarouselShelfRenderer") }
        } else {
            val collected = mutableListOf<JsonObject>()
            collectObjects(root, "musicCarouselShelfRenderer", collected)
            collected
        }

        return carousels.mapNotNull { parseCarouselShelf(it) }
    }

    /**
     * Parses the mood/activity chips row from YouTube Music Home response.
     * Walks sectionListRenderer.header.chipCloudRenderer.chips and extracts
     * title and browse parameters. Chips with missing title or params are skipped safely.
     */
    internal fun parseHomeChips(root: JsonElement): List<HomeChip> {
        val rootObj = root.asObject() ?: return emptyList()
        val secList = rootObj.obj("contents")
            ?.obj("singleColumnBrowseResultsRenderer")
            ?.array("tabs")
            ?.firstOrNull()?.asObject()
            ?.obj("tabRenderer")
            ?.obj("content")
            ?.obj("sectionListRenderer")

        val chipElements = secList?.obj("header")?.obj("chipCloudRenderer")?.array("chips")
            ?: run {
                val collected = mutableListOf<JsonObject>()
                collectObjects(root, "chipCloudRenderer", collected)
                collected.firstOrNull()?.array("chips")
            } ?: return emptyList()

        return chipElements.mapNotNull { element ->
            val renderer = element.asObject()?.obj("chipCloudChipRenderer") ?: return@mapNotNull null
            val title = renderer.obj("text")?.array("runs")?.firstOrNull()?.asObject()?.string("text")?.trim()
                ?: renderer.obj("text")?.string("simpleText")?.trim()
            if (title.isNullOrBlank()) return@mapNotNull null

            val endpoint = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")
            val params = endpoint?.string("params")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val browseId = endpoint.string("browseId")?.takeIf { it.isNotBlank() }

            HomeChip(
                title = title,
                params = params,
                browseId = browseId,
            )
        }
    }

    /**
     * Extracts the Home continuation token for pagination.
     * Checks sectionListRenderer.continuations on page 1,
     * sectionListContinuation.continuations on subsequent continuation pages,
     * with fallback to [genericContinuationToken].
     */
    internal fun parseHomeContinuationToken(root: JsonElement): String? {
        val rootObj = root.asObject() ?: return null

        // 1. Check page 1 sectionListRenderer.continuations
        val page1Continuations = rootObj.obj("contents")
            ?.obj("singleColumnBrowseResultsRenderer")
            ?.array("tabs")
            ?.firstOrNull()?.asObject()
            ?.obj("tabRenderer")
            ?.obj("content")
            ?.obj("sectionListRenderer")
            ?.array("continuations")

        page1Continuations?.mapNotNull { it.asObject() }?.firstNotNullOfOrNull {
            it.obj("nextContinuationData")?.string("continuation")?.takeIf(String::isNotBlank)
        }?.let { return it }

        // 2. Check continuation page sectionListContinuation.continuations
        val contContinuations = rootObj.obj("continuationContents")
            ?.obj("sectionListContinuation")
            ?.array("continuations")

        contContinuations?.mapNotNull { it.asObject() }?.firstNotNullOfOrNull {
            it.obj("nextContinuationData")?.string("continuation")?.takeIf(String::isNotBlank)
        }?.let { return it }

        // 3. Fallback to generic continuation token anywhere in tree
        return genericContinuationToken(root)
    }

    /**
     * Parses additional carousel shelves from a Home continuation response.
     * Walks continuationContents.sectionListContinuation.contents and maps each
     * musicCarouselShelfRenderer using [parseCarouselShelf].
     */
    internal fun parseHomeContinuationShelves(root: JsonElement): List<HomeShelf> {
        val rootObj = root.asObject() ?: return emptyList()
        val secContContents = rootObj.obj("continuationContents")
            ?.obj("sectionListContinuation")
            ?.array("contents")

        val carousels = if (secContContents != null) {
            secContContents.mapNotNull { it.asObject()?.obj("musicCarouselShelfRenderer") }
        } else {
            val collected = mutableListOf<JsonObject>()
            collectObjects(root, "musicCarouselShelfRenderer", collected)
            collected
        }

        return carousels.mapNotNull { parseCarouselShelf(it) }
    }

    private fun directWatchVideoId(renderer: JsonObject): String? =
        renderer.obj("playlistItemData")?.string("videoId")
            ?: renderer.obj("navigationEndpoint")?.obj("watchEndpoint")?.string("videoId")
            ?: (renderer.obj("overlay") ?: renderer.obj("thumbnailOverlay"))
                ?.obj("musicItemThumbnailOverlayRenderer")
                ?.obj("content")?.obj("musicPlayButtonRenderer")
                ?.obj("playNavigationEndpoint")?.obj("watchEndpoint")?.string("videoId")
            ?: renderer.obj("onTap")?.obj("watchEndpoint")?.string("videoId")
            ?: renderer.array("flexColumns")?.firstOrNull()?.asObject()
                ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")
                ?.array("runs")?.firstOrNull()?.asObject()
                ?.obj("navigationEndpoint")?.obj("watchEndpoint")?.string("videoId")
            ?: renderer.obj("doubleTapCommand")?.obj("watchEndpoint")?.string("videoId")

    private fun parseCardShelfSong(renderer: JsonObject): YouTubeMusicTrack? {
        val videoId = directWatchVideoId(renderer)
            ?: renderer.obj("title")?.array("runs")?.firstOrNull()?.asObject()
                ?.obj("navigationEndpoint")?.obj("watchEndpoint")?.string("videoId")
            ?: renderer.obj("onTap")?.obj("watchEndpoint")?.string("videoId")
            ?: findString(renderer, "videoId")
            ?: return null
        val titleRuns = renderer.obj("title")?.array("runs")
        val title = titleRuns?.joinToString("") { it.asObject()?.string("text").orEmpty() }?.trim()?.takeIf(String::isNotBlank)
            ?: renderer.obj("title")?.string("simpleText")?.trim()?.takeIf(String::isNotBlank)
            ?: return null
        val subRuns = renderer.obj("subtitle")?.array("runs")?.mapNotNull { it.asObject() }.orEmpty()
        val artist = subRuns.firstOrNull { run ->
            run.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
        }?.string("text") ?: subRuns.mapNotNull { it.string("text") }
            .firstOrNull { it.isLikelyArtistDetail() }
            ?: "Unknown artist"
        val albumRun = subRuns.firstOrNull { it.albumId() != null }
        val duration = subRuns.mapNotNull { it.string("text") }.firstNotNullOfOrNull(::parseDuration)
        val artwork = extractThumbnailsUrl(renderer)
        val mvType = extractMusicVideoType(renderer)
        val channelId = subRuns.firstOrNull { run ->
            run.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
        }?.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
        return YouTubeMusicTrack(
            videoId = videoId,
            title = title,
            artist = artist,
            album = albumRun?.string("text"),
            albumBrowseId = albumRun?.albumId(),
            artworkUrl = artwork,
            durationSeconds = duration,
            channelId = channelId,
            isOfficialMusicVideo = mvType == "MUSIC_VIDEO_TYPE_OMV",
            isAudioArtTrack = mvType == "MUSIC_VIDEO_TYPE_ATV",
        )
    }

    private fun parseTwoRowSong(renderer: JsonObject): YouTubeMusicTrack? {
        val titleRuns = renderer.obj("title")?.array("runs")
        val videoId = directWatchVideoId(renderer)
            ?: titleRuns?.firstOrNull()?.asObject()
                ?.obj("navigationEndpoint")?.obj("watchEndpoint")?.string("videoId")
            ?: return null
        val title = titleRuns?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?.trim()?.takeIf(String::isNotBlank)
            ?: renderer.obj("title")?.string("simpleText")?.trim()?.takeIf(String::isNotBlank)
            ?: return null
        val details = renderer.obj("subtitle")?.array("runs")
            ?.mapNotNull { it.asObject() }.orEmpty()
        val artist = details.firstOrNull { run ->
            run.obj("navigationEndpoint")?.obj("browseEndpoint")
                ?.string("browseId")?.startsWith("UC") == true
        }?.string("text") ?: details.mapNotNull { it.string("text") }
            .firstOrNull { it.isLikelyArtistDetail() }
            ?: "Unknown artist"
        val albumRun = details.firstOrNull { it.albumId() != null }
        val duration = details.mapNotNull { it.string("text") }.firstNotNullOfOrNull(::parseDuration)
        val artwork = extractThumbnailsUrl(renderer)
            ?: (renderer.obj("thumbnailRenderer") ?: renderer.obj("thumbnail"))
                ?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.array("thumbnails")
                ?.lastOrNull()?.asObject()?.string("url")?.let {
                    if (it.startsWith("//")) "https:$it" else it
                }?.highResolutionArtwork()
        val mvType = extractMusicVideoType(renderer)
        val channelId = details.firstOrNull { run ->
            run.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
        }?.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
        return YouTubeMusicTrack(
            videoId = videoId,
            title = title,
            artist = artist,
            album = albumRun?.string("text"),
            albumBrowseId = albumRun?.albumId(),
            artworkUrl = artwork,
            durationSeconds = duration,
            channelId = channelId,
            isOfficialMusicVideo = mvType == "MUSIC_VIDEO_TYPE_OMV",
            isAudioArtTrack = mvType == "MUSIC_VIDEO_TYPE_ATV",
        )
    }

    private fun parsePlaylistVideoRenderer(renderer: JsonObject): YouTubeMusicTrack? {
        val videoId = renderer.string("videoId") ?: return null
        val title = renderer.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?: renderer.obj("title")?.string("simpleText")
            ?: return null
        val artist = renderer.obj("shortBylineText")?.array("runs")?.firstOrNull()?.asObject()?.string("text")
            ?: "Unknown artist"
        val duration = renderer.string("lengthSeconds")?.toIntOrNull()
        val thumbnails = renderer.obj("thumbnail")?.array("thumbnails")
        val artwork = thumbnails?.lastOrNull()?.asObject()?.string("url")?.highResolutionArtwork()
            ?: extractThumbnailsUrl(renderer)
        return YouTubeMusicTrack(videoId, title, artist, null, artwork, duration)
    }

    private fun parsePlaylistPanelSong(renderer: JsonObject): YouTubeMusicTrack? {
        if (renderer.obj("unplayableText") != null) return null
        val videoId = renderer.string("videoId")
            ?: renderer.obj("navigationEndpoint")?.obj("watchEndpoint")?.string("videoId")
            ?: return null
        val title = renderer.obj("title")?.array("runs")
            ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?.trim()?.takeIf(String::isNotBlank)
            ?: renderer.obj("title")?.string("simpleText")?.trim()?.takeIf(String::isNotBlank)
            ?: return null
        val detailRuns = (renderer.obj("longBylineText") ?: renderer.obj("shortBylineText"))
            ?.array("runs")?.mapNotNull { it.asObject() }.orEmpty()
        val artist = detailRuns.firstOrNull { run ->
            run.obj("navigationEndpoint")?.obj("browseEndpoint")
                ?.string("browseId")?.startsWith("UC") == true
        }?.string("text") ?: detailRuns.mapNotNull { it.string("text") }
            .firstOrNull { it.isLikelyArtistDetail() }
            ?: "Unknown artist"
        val albumRun = detailRuns.firstOrNull { it.albumId() != null }
        val duration = renderer.obj("lengthText")?.array("runs")
            ?.mapNotNull { it.asObject()?.string("text") }
            ?.firstNotNullOfOrNull(::parseDuration)
        val artwork = extractThumbnailsUrl(renderer)
            ?: renderer.obj("thumbnail")?.array("thumbnails")
                ?.lastOrNull()?.asObject()?.string("url")?.let {
                    if (it.startsWith("//")) "https:$it" else it
                }?.highResolutionArtwork()
        val mvType = extractMusicVideoType(renderer)
        val channelId = detailRuns.firstOrNull { run ->
            run.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
        }?.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
        return YouTubeMusicTrack(
            videoId = videoId,
            title = title,
            artist = artist,
            album = albumRun?.string("text"),
            albumBrowseId = albumRun?.albumId(),
            artworkUrl = artwork,
            durationSeconds = duration,
            channelId = channelId,
            isOfficialMusicVideo = mvType == "MUSIC_VIDEO_TYPE_OMV",
            isAudioArtTrack = mvType == "MUSIC_VIDEO_TYPE_ATV",
        )
    }

    private fun parseSong(renderer: JsonObject): YouTubeMusicTrack? {
        val videoId = directWatchVideoId(renderer)
            ?: findString(renderer, "videoId")
            ?: return null
        val columns = renderer.array("flexColumns")
        val titleRuns = columns?.getOrNull(0)?.asObject()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.array("runs")
        val title = titleRuns?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?.trim()?.takeIf { it.isNotBlank() }
            ?: columns?.getOrNull(0)?.asObject()
                ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.string("simpleText")
                ?.trim()?.takeIf { it.isNotBlank() }
            ?: renderer.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
                ?.trim()?.takeIf { it.isNotBlank() }
            ?: renderer.obj("title")?.string("simpleText")?.trim()?.takeIf { it.isNotBlank() }
            ?: return null

        val detailRuns = (1 until (columns?.size ?: 0)).flatMap { idx ->
            columns?.getOrNull(idx)?.asObject()
                ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.array("runs")
                ?.mapNotNull { it.asObject() }.orEmpty()
        }
        val fixedRuns = renderer.array("fixedColumns")?.flatMap { col ->
            col.asObject()?.obj("musicResponsiveListItemFixedColumnRenderer")?.obj("text")?.array("runs")
                ?.mapNotNull { it.asObject() }.orEmpty()
        }.orEmpty()
        val allDetailRuns = detailRuns + fixedRuns + (renderer.obj("subtitle")?.array("runs")?.mapNotNull { it.asObject() }.orEmpty())

        val artist = allDetailRuns.firstOrNull { run ->
            run.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
        }?.string("text") ?: allDetailRuns.mapNotNull { it.string("text") }
            .firstOrNull { it.isLikelyArtistDetail() }
            ?: "Unknown artist"
        val albumRun = allDetailRuns.firstOrNull { it.albumId() != null }
        val duration = allDetailRuns.mapNotNull { it.string("text") }.firstNotNullOfOrNull(::parseDuration)
            ?: renderer.string("lengthSeconds")?.toIntOrNull()
        val artwork = extractThumbnailsUrl(renderer)
        val mvType = extractMusicVideoType(renderer)
        val channelId = allDetailRuns.firstOrNull { run ->
            run.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
        }?.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
        return YouTubeMusicTrack(
            videoId = videoId,
            title = title,
            artist = artist,
            album = albumRun?.string("text"),
            albumBrowseId = albumRun?.albumId(),
            artworkUrl = artwork,
            durationSeconds = duration,
            channelId = channelId,
            isOfficialMusicVideo = mvType == "MUSIC_VIDEO_TYPE_OMV",
            isAudioArtTrack = mvType == "MUSIC_VIDEO_TYPE_ATV",
        )
    }

    internal fun parseEntityRenderers(root: JsonElement, kind: YouTubeMusicEntityKind): List<YouTubeMusicEntity> {
        val renderers = mutableListOf<JsonObject>()
        collectObjects(root, "musicResponsiveListItemRenderer", renderers)
        return renderers.mapNotNull { renderer -> parseEntity(renderer, kind) }
            .distinctBy { it.browseId }
    }

    private fun parseEntity(renderer: JsonObject, kind: YouTubeMusicEntityKind): YouTubeMusicEntity? {
        val navigation = renderer.obj("navigationEndpoint")?.obj("browseEndpoint") ?: return null
        val browseId = navigation.string("browseId") ?: return null
        if (kind == YouTubeMusicEntityKind.ARTIST && !browseId.startsWith("UC")) return null
        if (kind == YouTubeMusicEntityKind.ALBUM && !browseId.startsWith("MPRE")) return null

        val columns = renderer.array("flexColumns")
        val name = columns?.getOrNull(0)?.asObject()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.array("runs")
            ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
            ?.trim()?.takeIf(String::isNotBlank) ?: return null
        val details = columns?.getOrNull(1)?.asObject()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.array("runs")
            ?.mapNotNull { it.asObject() }.orEmpty()
        val artist = if (kind == YouTubeMusicEntityKind.ALBUM) {
            details.firstOrNull { run ->
                run.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
            }?.string("text")
        } else null
        val subtitle = details.mapNotNull { it.string("text")?.trim() }
            .filter { it.isNotBlank() && it !in IGNORED_ENTITY_DETAILS }
            .joinToString(" · ")
            .trim()
            .takeIf(String::isNotBlank)
        val thumbnails = renderer.obj("thumbnail")?.obj("musicThumbnailRenderer")
            ?.obj("thumbnail")?.array("thumbnails")
        val artwork = thumbnails?.lastOrNull()?.asObject()?.string("url")?.let {
            (if (it.startsWith("//")) "https:$it" else it).highResolutionArtwork()
        }
        return YouTubeMusicEntity(
            kind = kind,
            name = name,
            artist = artist,
            subtitle = subtitle,
            browseId = browseId,
            playlistId = findString(renderer, "playlistId"),
            artworkUrl = artwork,
        )
    }

    internal fun parsePlaylistRenderers(root: JsonElement): List<YouTubePlaylistSummary> {
        val renderers = mutableListOf<JsonObject>()
        collectObjects(root, "musicResponsiveListItemRenderer", renderers)
        collectObjects(root, "musicTwoRowItemRenderer", renderers)
        collectObjects(root, "gridPlaylistRenderer", renderers)
        collectObjects(root, "musicGridItemRenderer", renderers)
        collectObjects(root, "playlistRenderer", renderers)
        return renderers.mapNotNull { renderer ->
            val nav = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")
                ?: renderer.obj("title")?.array("runs")?.firstOrNull()?.asObject()?.obj("navigationEndpoint")?.obj("browseEndpoint")
                ?: renderer.obj("thumbnailOverlay")?.obj("musicItemThumbnailOverlayRenderer")?.obj("content")?.obj("musicPlayButtonRenderer")?.obj("playNavigationEndpoint")?.obj("watchEndpoint")
                ?: renderer.obj("onTap")?.obj("browseEndpoint")
            val browseId = nav?.string("browseId") ?: nav?.string("playlistId") ?: return@mapNotNull null
            val playlistId = if (browseId.startsWith("VL")) browseId.removePrefix("VL") else browseId

            val title = renderer.array("flexColumns")?.getOrNull(0)?.asObject()
                ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.array("runs")
                ?.joinToString("") { it.asObject()?.string("text").orEmpty() }
                ?: renderer.obj("title")?.array("runs")?.joinToString("") { it.asObject()?.string("text").orEmpty() }
                ?: renderer.obj("title")?.string("simpleText")
                ?: return@mapNotNull null

            val subtitleRuns = renderer.array("flexColumns")?.getOrNull(1)?.asObject()
                ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.array("runs")
                ?: renderer.obj("subtitle")?.array("runs")
            val author = subtitleRuns?.firstOrNull {
                it.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")?.startsWith("UC") == true
            }?.string("text") ?: subtitleRuns?.firstOrNull()?.string("text")
                ?.takeUnless { it.equals("Playlist", ignoreCase = true) }

            val trackCountText = subtitleRuns?.mapNotNull { it.asObject()?.string("text") }?.lastOrNull { "song" in it.lowercase() || "track" in it.lowercase() }

            val artwork = extractThumbnailsUrl(renderer)

            YouTubePlaylistSummary(
                id = playlistId,
                title = title.trim(),
                author = author?.trim(),
                trackCountText = trackCountText,
                artworkUrl = artwork,
            )
        }.distinctBy { it.id }
    }

    internal fun extractThumbnailsUrl(renderer: JsonElement): String? {
        val foundArrays = mutableListOf<JsonArray>()
        fun findThumbnails(el: JsonElement) {
            when (el) {
                is JsonObject -> {
                    el.array("thumbnails")?.takeIf { it.isNotEmpty() }?.let { foundArrays += it }
                    el.values.forEach { findThumbnails(it) }
                }
                is JsonArray -> el.forEach { findThumbnails(it) }
                else -> Unit
            }
        }
        val thumbnailNode = renderer.asObject()?.let {
            it.obj("thumbnail") ?: it.obj("thumbnailRenderer") ?: it
        } ?: renderer
        findThumbnails(thumbnailNode)
        val bestArray = foundArrays.firstOrNull { it.isNotEmpty() } ?: return null
        val bestUrl = bestArray.lastOrNull()?.asObject()?.string("url")
            ?: bestArray.firstOrNull()?.asObject()?.string("url")
            ?: return null
        val formatted = if (bestUrl.startsWith("//")) "https:$bestUrl" else bestUrl
        return formatted.highResolutionArtwork()
    }

    internal fun collectObjects(element: JsonElement, key: String, output: MutableList<JsonObject>) {
        when (element) {
            is JsonObject -> element.forEach { (name, child) ->
                if (name == key && child is JsonObject) output += child
                collectObjects(child, key, output)
            }
            is JsonArray -> element.forEach { collectObjects(it, key, output) }
            else -> Unit
        }
    }

    internal fun findString(element: JsonElement, key: String): String? = when (element) {
        is JsonObject -> {
            (element[key] as? JsonPrimitive)?.contentOrNull
                ?: element.values.firstNotNullOfOrNull { findString(it, key) }
        }
        is JsonArray -> element.firstNotNullOfOrNull { findString(it, key) }
        else -> null
    }

    private fun String.isUsefulDetail(): Boolean =
        trim().isNotBlank() && trim() !in IGNORED_TRACK_DETAILS

    private fun String.isLikelyArtistDetail(): Boolean {
        val value = trim()
        if (!value.isUsefulDetail()) return false
        if (value.equals("Album", true) || value.equals("Single", true) ||
            value.equals("EP", true) || value.equals("Playlist", true)
        ) return false
        if (parseDuration(value) != null || value.matches(YEAR_REGEX)) return false
        // Centralized stat detection covers "15M listens", "15 ml listens",
        // "2.3M monthly listeners", "10K subscribers", "Track 16", etc.
        // The explicit contains-checks below stay as a fast pre-filter so a
        // future ArtistHelper regression can never leak counters as artists.
        if (value.contains(" view", ignoreCase = true) ||
            value.contains(" views", ignoreCase = true) ||
            value.contains(" song", ignoreCase = true) ||
            value.contains(" play", ignoreCase = true) ||
            value.contains(" plays", ignoreCase = true) ||
            value.contains(" stream", ignoreCase = true) ||
            value.contains(" track", ignoreCase = true) ||
            value.contains(" listen", ignoreCase = true) ||
            value.contains(" subscrib", ignoreCase = true) ||
            value.contains(" follow", ignoreCase = true) ||
            value.contains(" monthly", ignoreCase = true) ||
            value.contains(" fan", ignoreCase = true)
        ) return false
        if (com.neonsong.app.util.ArtistHelper.isPlayCountOrStat(value)) return false
        // Leading digit + stat word anywhere ("15 ml listens") is never an artist.
        // Real artists starting with digits ("1975", "21 Savage", "30 Seconds")
        // don't contain counter words, so this is safe.
        val lower = value.lowercase()
        if (value.firstOrNull()?.isDigit() == true &&
            (lower.contains("listen") || lower.contains("subscrib") ||
                lower.contains("follow") || lower.contains("monthly") ||
                lower.contains("play") || lower.contains("view") ||
                lower.contains("stream") || lower.contains("scrobbl"))
        ) return false
        return true
    }

    private fun parseDuration(value: String): Int? {
        val parts = value.trim().split(':').mapNotNull(String::toIntOrNull)
        if (parts.size !in 2..3) return null
        return parts.fold(0) { total, part -> total * 60 + part }
    }

    internal fun similarity(a: String, b: String): Int = TextMatch.similarity(a, b)

    internal fun matchScore(candidate: YouTubeMusicTrack, title: String, artist: String): Int =
        TextMatch.matchScore(candidate, title, artist)

    internal fun tokens(value: String): Set<String> = TextMatch.tokens(value)

    internal fun baseTitle(value: String): String = TextMatch.baseTitle(value)


    internal fun normalize(value: String): String = TextMatch.normalize(value)
}

internal fun String.highResolutionArtwork(): String {
    val url = if (startsWith("//")) "https:$this" else this
    return when {
        (url.contains("googleusercontent.com") || url.contains("ggpht.com")) && '=' in url ->
            url.substringBeforeLast('=') + "=w512-h512-l90-rj"
        else -> url
    }
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.int(key: String): Int? = string(key)?.toIntOrNull()
internal fun JsonElement.asObject(): JsonObject? = this as? JsonObject
internal fun JsonElement.obj(key: String): JsonObject? = (this as? JsonObject)?.obj(key)
internal fun JsonElement.array(key: String): JsonArray? = (this as? JsonObject)?.array(key)
internal fun JsonElement.string(key: String): String? = (this as? JsonObject)?.string(key)
internal fun JsonElement.int(key: String): Int? = (this as? JsonObject)?.int(key)
