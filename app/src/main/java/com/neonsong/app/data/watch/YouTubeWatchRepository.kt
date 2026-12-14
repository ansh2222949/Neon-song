package com.neonsong.app.data.watch

import com.neonsong.app.data.search.WatchSearchHistoryRepository
import com.neonsong.app.data.ytmusic.YtConnection
import com.neonsong.app.data.ytmusic.YtMusicAuthManager
import com.neonsong.app.util.cancellableRunCatching
import com.neonsong.app.di.SingleFlight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

// The caller also bounds its wait because a coalesced extraction has its own coroutine scope.
internal suspend fun <T : Any> withWatchResolutionDeadline(resolve: suspend () -> T): T =
    withTimeoutOrNull(45_000L) { resolve() }
        ?: throw IOException("Video stream lookup timed out. Tap to retry.")

/**
 * Complete data repository for the isolated General YouTube Watch section.
 * Supports public discovery + authenticated Google account feeds (`FEwhat_to_watch`,
 * `FEsubscriptions`, `FElibrary`, `FEhistory`, Watch Later `VLWL`, Liked Videos `VLLL`),
 * Channel Pages (`ChannelInfo`/`ChannelTabInfo`), Playlist Pages (`PlaylistInfo`/`WEB browse`),
 * Video Comments, and live YouTube actions (Like/Dislike/Subscribe/Watch Later) using `www.youtube.com`.
 */
@Singleton
class YouTubeWatchRepository @Inject constructor(
    private val http: OkHttpClient,
    private val watchHistory: WatchSearchHistoryRepository,
    private val ytAuth: YtMusicAuthManager,
    private val localLibrary: WatchLibraryLocalStore,
    private val innerTubeXBridge: WatchInnerTubeXBridge,
    private val trafficGuard: com.neonsong.app.data.music.InnerTubeTrafficGuard,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val json = Json { ignoreUnknownKeys = true }
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bundleCache = mutableMapOf<String, CachedWatchBundle>()
    private val inFlightBundles = SingleFlight<String, PlayableWatchBundle>(repoScope)
    private data class BundleRefresh(
        val allowAuthFallback: Boolean,
        val allowStreamProbe: Boolean,
        val excludedClients: Set<String>,
        val preferredHeight: Int?,
        val preferMeteredAutoCap: Boolean,
    )
    private val channelPostsParamsCache = ConcurrentHashMap<String, String>()
    private val visitorDataMutex = Mutex()
    private val streamExtractor by lazy {
        WatchStreamExtractorDelegate(
            http = http,
            json = json,
            jsonMediaType = jsonMediaType,
            ytAuth = ytAuth,
            localLibrary = localLibrary,
            innerTubeXBridge = innerTubeXBridge,
            trafficGuard = trafficGuard,
            tripAnonCooldown = { reason -> tripAnonCooldown(reason) },
            webSession = object : WatchWebSession {
                override suspend fun ensureVisitorData(): String? = this@YouTubeWatchRepository.ensureVisitorData()
                override fun buildWebClientContext(authenticated: Boolean): JsonObject =
                    this@YouTubeWatchRepository.buildWebClientContext(authenticated)
                override suspend fun postYouTubeWeb(
                    url: String,
                    bodyJson: String,
                    timeoutMs: Long,
                    authenticated: Boolean,
                ): String = this@YouTubeWatchRepository.postYouTubeWeb(
                    url = url,
                    bodyJson = bodyJson,
                    timeoutMs = timeoutMs,
                    authenticated = authenticated,
                )
            },
        )
    }
    @Volatile
    private var cachedHomeFeed: Pair<Long, WatchHomeFeedPage>? = null
    @Volatile
    private var cachedHomeAuthFlag: Boolean = false
    @Volatile
    private var cachedSubsFeed: Pair<Long, WatchSubscriptionsFeedPage>? = null

    init {
        trafficGuard.addSessionResetListener {
            cachedHomeFeed = null
            cachedSubsFeed = null
            streamExtractor.resetClientCooldowns()
        }
    }

    internal fun recordClientForbidden(clientName: String?) = streamExtractor.recordClientForbidden(clientName)

    private fun isAnonRateLimited(): Boolean = trafficGuard.isRateLimited()

    private fun tripAnonCooldown(reason: String, durationMs: Long = ANON_COOLDOWN_MS) {
        trafficGuard.recordRateLimit("YouTubeWatchRepository", reason, durationMs)
    }

    val connectionState: StateFlow<YtConnection> = ytAuth.connection
    val searchHistory: StateFlow<List<String>> = watchHistory.history
    val followedChannels: StateFlow<List<WatchChannelSummary>> = localLibrary.followedChannels
    val savedPlaylists: StateFlow<List<WatchPlaylistSummary>> = localLibrary.savedPlaylists
    val localHistory: StateFlow<List<WatchVideoItem>> = localLibrary.watchHistory
    val localWatchLater: StateFlow<List<WatchVideoItem>> = localLibrary.watchLater

    fun addSearchHistory(query: String) = watchHistory.add(query)
    fun removeSearchHistory(query: String) = watchHistory.remove(query)
    fun clearSearchHistory() = watchHistory.clear()
    fun recordWatchHistory(item: WatchVideoItem) = localLibrary.recordHistory(item)
    fun clearLocalWatchHistory() = localLibrary.clearHistory()
    val resumePositions: StateFlow<Map<String, Long>> = localLibrary.resumePositions
    fun getResumePositionMs(videoId: String): Long = localLibrary.getResumePositionMs(videoId)
    fun savePlaybackProgress(videoId: String, positionMs: Long, durationMs: Long) =
        localLibrary.saveResumePosition(videoId, positionMs, durationMs)

    // -------------------------------------------------------------------------
    // Account Feeds (Personalized For You, Subscriptions, Library)
    // -------------------------------------------------------------------------

    suspend fun fetchRichHomeFeed(
        continuationToken: String? = null,
        forceRefresh: Boolean = false,
    ): WatchHomeFeedPage =
        withContext(Dispatchers.IO) {
            val isAuth = ytAuth.connection.value.isConnected
            if (continuationToken == null && !forceRefresh && cachedHomeAuthFlag == isAuth) {
                cachedHomeFeed?.let { (ts, cached) ->
                    if (System.currentTimeMillis() - ts < FEED_MEMORY_TTL_MS) {
                        return@withContext cached
                    }
                }
            }
            if (!isAuth && continuationToken.isNullOrBlank()) {
                val fallback = fetchCategoryFeed(WatchCategory.TRENDING)
                return@withContext WatchHomeFeedPage(
                    videos = fallback,
                    feedEntries = fallback.map { WatchSearchEntity.Video(it) },
                )
            }
            val raw = postBrowse(
                browseId = if (continuationToken == null) "FEwhat_to_watch" else null,
                continuation = continuationToken,
                authenticated = isAuth,
            )
            val parsed = WatchInnerTubeParser.parseHomeFeedWithPosts(raw)
            val result = if (parsed.videos.isEmpty() && parsed.posts.isEmpty() && continuationToken == null) {
                val fallback = fetchCategoryFeed(WatchCategory.TRENDING)
                WatchHomeFeedPage(
                    videos = fallback,
                    feedEntries = fallback.map { WatchSearchEntity.Video(it) },
                )
            } else {
                parsed
            }
            if (continuationToken == null && (result.videos.isNotEmpty() || result.posts.isNotEmpty())) {
                cachedHomeAuthFlag = isAuth
                cachedHomeFeed = System.currentTimeMillis() to result
            }
            result
        }

    suspend fun fetchCreatorCommunityPosts(channelIds: List<String>, maxCreators: Int = 3): List<WatchPostItem> =
        withContext(Dispatchers.IO) {
            if (!trafficGuard.shouldAllowLowPriorityWork()) return@withContext emptyList()
            val cleanIds = channelIds
                .map { it.trim() }
                .filter { it.startsWith("UC") }
                .distinct()
                .take(maxCreators)
            if (cleanIds.isEmpty()) return@withContext emptyList()
            val collected = ArrayList<WatchPostItem>()
            for (cid in cleanIds) {
                if (!trafficGuard.shouldAllowLowPriorityWork()) break
                ensureActive()
                val items = withTimeoutOrNull(4_000L) {
                    cancellableRunCatching { fetchChannelPosts(cid).posts.take(3) }.getOrDefault(emptyList())
                }.orEmpty()
                collected += items
            }
            collected.distinctBy { it.postId }
        }

    suspend fun fetchChannelPosts(
        channelId: String,
        continuationToken: String? = null,
    ): WatchChannelTabContent = withContext(Dispatchers.IO) {
        val cleanId = channelId.trim()
        // Channel Community Posts are public creator endpoints; keep anonymous so Watch Hub never adds account load.
        if (!continuationToken.isNullOrBlank()) {
            val raw = postBrowse(continuation = continuationToken, authenticated = false)
            val (posts, nextToken) = WatchInnerTubeParser.parseChannelPostsBrowse(raw)
            return@withContext WatchChannelTabContent(
                tabKind = WatchChannelTabKind.POSTS,
                posts = posts,
                continuationToken = nextToken,
            )
        }
        if (!cleanId.startsWith("UC")) {
            return@withContext WatchChannelTabContent(WatchChannelTabKind.POSTS)
        }
        val params = channelPostsParamsCache[cleanId] ?: run {
            val channelRootRaw = postBrowse(browseId = cleanId, authenticated = false)
            WatchInnerTubeParser.extractChannelPostsTabParams(channelRootRaw)?.also { found ->
                channelPostsParamsCache[cleanId] = found
            }
        } ?: return@withContext WatchChannelTabContent(WatchChannelTabKind.POSTS)

        val postsRaw = postBrowse(browseId = cleanId, params = params, authenticated = false)
        val (posts, nextToken) = WatchInnerTubeParser.parseChannelPostsBrowse(postsRaw)
        WatchChannelTabContent(
            tabKind = WatchChannelTabKind.POSTS,
            posts = posts,
            continuationToken = nextToken,
        )
    }

    suspend fun fetchSubscriptionsFeed(
        continuationToken: String? = null,
        forceRefresh: Boolean = false,
    ): WatchSubscriptionsFeedPage =
        withContext(Dispatchers.IO) {
            if (!ytAuth.connection.value.isConnected) {
                return@withContext WatchSubscriptionsFeedPage(
                    channels = localLibrary.followedChannels.value,
                    videos = emptyList(),
                )
            }
            if (continuationToken == null && !forceRefresh) {
                cachedSubsFeed?.let { (ts, cached) ->
                    if (System.currentTimeMillis() - ts < FEED_MEMORY_TTL_MS) {
                        return@withContext cached
                    }
                }
            }
            val raw = postBrowse(
                browseId = if (continuationToken == null) "FEsubscriptions" else null,
                continuation = continuationToken,
                authenticated = true,
            )
            val page = WatchInnerTubeParser.parseSubscriptionsFeed(raw)
            val resolved = if (page.channels.isEmpty() && continuationToken == null) {
                page.copy(channels = localLibrary.followedChannels.value)
            } else {
                page
            }
            if (continuationToken == null && (resolved.videos.isNotEmpty() || resolved.channels.isNotEmpty())) {
                cachedSubsFeed = System.currentTimeMillis() to resolved
            }
            resolved
        }

    suspend fun fetchAccountLibrary(): WatchAccountLibrary = withContext(Dispatchers.IO) {
        val localSaved = localLibrary.savedPlaylists.value
        val localChannels = localLibrary.followedChannels.value
        val localHist = localLibrary.watchHistory.value
        val localWl = localLibrary.watchLater.value

        if (!ytAuth.connection.value.isConnected) {
            return@withContext WatchAccountLibrary(
                watchLaterCountText = if (localWl.isNotEmpty()) "${localWl.size} videos" else "Saved locally",
                likedVideosCountText = "Connect account",
                historyVideos = localHist,
                playlists = localSaved,
                followedChannels = localChannels,
            )
        }

        coroutineScope {
            val playlistsDeferred = async {
                cancellableRunCatching {
                    val raw = postBrowse(browseId = "FEplaylist_aggregation", authenticated = true)
                    val fromAgg = WatchInnerTubeParser.parseMixedSearchPage(raw).entities
                        .mapNotNull { (it as? WatchSearchEntity.Playlist)?.item }
                    if (fromAgg.isNotEmpty()) fromAgg
                    else {
                        val libRaw = postBrowse(browseId = "FElibrary", authenticated = true)
                        WatchInnerTubeParser.parseMixedSearchPage(libRaw).entities
                            .mapNotNull { (it as? WatchSearchEntity.Playlist)?.item }
                    }
                }.getOrDefault(emptyList())
            }
            val historyDeferred = async {
                cancellableRunCatching {
                    val raw = postBrowse(browseId = "FEhistory", authenticated = true)
                    WatchInnerTubeParser.parseWatchSearchPage(raw).items.take(15)
                }.getOrDefault(emptyList())
            }

            val remotePlaylists = playlistsDeferred.await()
            val remoteHistory = historyDeferred.await()
            val mergedPlaylists = (remotePlaylists + localSaved).distinctBy { it.playlistId }
            val mergedHistory = (remoteHistory + localHist).distinctBy { it.videoId }.take(20)

            WatchAccountLibrary(
                watchLaterCountText = if (localWl.isNotEmpty()) "${localWl.size} saved" else "Saved queue",
                likedVideosCountText = "Your likes",
                historyVideos = mergedHistory,
                playlists = mergedPlaylists,
                followedChannels = localChannels,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Public Discovery & Mixed Search (Videos, Channels, Playlists, Live)
    // -------------------------------------------------------------------------

    suspend fun fetchCategoryFeed(category: WatchCategory): List<WatchVideoItem> = withContext(Dispatchers.IO) {
        if (category == WatchCategory.TRENDING) {
            val raw = cancellableRunCatching { postBrowse(browseId = "FEtrending", authenticated = false) }.getOrNull()
            val trending = raw?.let { WatchInnerTubeParser.parseWatchSearchPage(it).items }.orEmpty()
            if (trending.isNotEmpty()) return@withContext trending
        }
        searchGeneralVideos(query = category.defaultQuery, filter = WatchSearchFilter.VIDEOS).items
    }

    suspend fun searchGeneralVideos(
        query: String,
        continuationToken: String? = null,
        filter: WatchSearchFilter = WatchSearchFilter.ALL,
    ): WatchSearchPage = withContext(Dispatchers.IO) {
        val mixed = searchMixed(query = query, continuationToken = continuationToken, filter = filter)
        WatchSearchPage(
            items = mixed.entities.mapNotNull { (it as? WatchSearchEntity.Video)?.item },
            continuationToken = mixed.continuationToken,
        )
    }

    suspend fun searchMixed(
        query: String,
        continuationToken: String? = null,
        filter: WatchSearchFilter = WatchSearchFilter.ALL,
    ): WatchMixedSearchPage = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank() && continuationToken.isNullOrBlank()) {
            return@withContext WatchMixedSearchPage(emptyList())
        }

        if (trafficGuard.getWebVisitorData().isNullOrBlank()) {
            ensureVisitorData()
        }
        val body = buildJsonObject {
            put("context", buildWebClientContext(authenticated = false))
            if (!continuationToken.isNullOrBlank()) {
                put("continuation", continuationToken)
            } else {
                put("query", cleanQuery)
                filter.innerTubeParams?.let { put("params", it) }
            }
        }

        val rawResponse = postYouTubeWeb(
            url = "$YOUTUBE_WEB_API/search?prettyPrint=false",
            bodyJson = body.toString(),
            timeoutMs = 10_000L,
            authenticated = false,
        )
        WatchInnerTubeParser.parseMixedSearchPage(rawResponse)
    }

    /**
     * Fetches vertical Shorts for Watch Hub (`WatchHomeMode.SHORTS`) and endless swipe playback.
     */
    suspend fun fetchShortsFeed(
        continuationToken: String? = null,
        queryHint: String? = null,
    ): WatchSearchPage = withContext(Dispatchers.IO) {
        val isAuth = ytAuth.connection.value.isConnected
        if (continuationToken == null && isAuth && queryHint.isNullOrBlank()) {
            val homeRaw = cancellableRunCatching {
                postBrowse(browseId = "FEwhat_to_watch", authenticated = true)
            }.getOrNull().orEmpty()
            val homeShorts = WatchInnerTubeParser.parseWatchSearchPage(homeRaw).items.filter { it.isShort }
            if (homeShorts.size >= 4) {
                return@withContext WatchSearchPage(homeShorts.distinctBy { it.videoId })
            }
        }
        val query = queryHint?.takeIf { it.isNotBlank() } ?: "#shorts trending"
        val page = searchGeneralVideos(
            query = query,
            continuationToken = continuationToken,
            filter = WatchSearchFilter.VIDEOS,
        )
        val filtered = page.items
            .map { if (it.isShort || (it.durationSeconds ?: 999) <= 75) it.copy(isShort = true) else it }
            .filter { it.isShort || (it.durationSeconds ?: 999) <= 75 }
        WatchSearchPage(
            items = filtered.ifEmpty { page.items.map { it.copy(isShort = true) } },
            continuationToken = page.continuationToken,
        )
    }

    // -------------------------------------------------------------------------
    // Creator / Channel Page (ChannelInfo + ChannelTabInfo + Subscribe sync)
    // -------------------------------------------------------------------------

    suspend fun fetchChannelDetails(channelIdOrUrl: String): WatchChannelDetail = withContext(Dispatchers.IO) {
        ensureNewPipeInitialized()
        val channelUrl = WatchUrlAndTimeUtils.normalizeChannelUrl(channelIdOrUrl)
        val info = ChannelInfo.getInfo(ServiceList.YouTube, channelUrl)
        ensureActive()

        val mappedHandlers = linkedMapOf<WatchChannelTabKind, ListLinkHandler>()
        info.tabs.orEmpty().forEach { tab ->
            val kind = mapChannelTabKind(tab.contentFilters)
            if (kind != null && !mappedHandlers.containsKey(kind)) {
                mappedHandlers[kind] = tab
            }
        }

        val channelId = info.id.orEmpty().ifBlank {
            WatchUrlAndTimeUtils.extractChannelIdFromUrl(info.url ?: channelUrl).orEmpty()
        }
        val resolvedTabs = (mappedHandlers.keys.toList().ifEmpty { listOf(WatchChannelTabKind.VIDEOS) }).let { base ->
            if (channelId.startsWith("UC") && WatchChannelTabKind.POSTS !in base) {
                base + WatchChannelTabKind.POSTS
            } else {
                base
            }
        }
        val firstTabKind = resolvedTabs.first()
        val firstHandler = mappedHandlers[firstTabKind]

        val initialTabContent = if (firstHandler != null) {
            cancellableRunCatching { fetchChannelTab(firstHandler, firstTabKind, info.name) }
                .getOrElse { WatchChannelTabContent(firstTabKind) }
        } else {
            WatchChannelTabContent(firstTabKind)
        }

        val subText = info.subscriberCount.takeIf { it >= 0L }?.let { subs ->
            WatchUrlAndTimeUtils.formatViewCount(subs)?.replace("views", "subscribers")
        }
        val avatarUrl = info.avatars.orEmpty().lastOrNull()?.url
        val bannerUrl = info.banners.orEmpty().lastOrNull()?.url
        val handle = WatchUrlAndTimeUtils.extractChannelIdFromUrl(info.url)?.takeIf { it.startsWith("@") }

        val isSub = localLibrary.isChannelFollowed(channelId) || (
            ytAuth.connection.value.isConnected && channelId.startsWith("UC") &&
                cancellableRunCatching { checkChannelSubscribedOnline(channelId) }.getOrDefault(false)
            )

        WatchChannelDetail(
            channelId = channelId,
            name = info.name?.trim().orEmpty().ifBlank { "Channel" },
            handle = handle,
            url = info.url ?: channelUrl,
            avatarUrl = avatarUrl,
            bannerUrl = bannerUrl,
            subscriberCountText = subText,
            description = info.description.orEmpty().trim(),
            isVerified = info.isVerified,
            isSubscribed = isSub,
            availableTabs = resolvedTabs,
            tabHandlers = mappedHandlers,
            initialTab = firstTabKind,
            initialTabContent = initialTabContent,
        )
    }

    suspend fun fetchChannelTab(
        handler: ListLinkHandler,
        kind: WatchChannelTabKind,
        fallbackChannelName: String = "Channel",
    ): WatchChannelTabContent = withContext(Dispatchers.IO) {
        ensureNewPipeInitialized()
        val tabInfo = ChannelTabInfo.getInfo(ServiceList.YouTube, handler)
        val (videos, playlists) = convertChannelTabItems(tabInfo.relatedItems.orEmpty(), kind, fallbackChannelName)
        WatchChannelTabContent(
            tabKind = kind,
            videos = videos,
            playlists = playlists,
            linkHandler = handler,
            nextPage = tabInfo.nextPage,
        )
    }

    suspend fun loadMoreChannelTab(
        current: WatchChannelTabContent,
        fallbackChannelName: String = "Channel",
        channelId: String = "",
    ): WatchChannelTabContent = withContext(Dispatchers.IO) {
        if (current.tabKind == WatchChannelTabKind.POSTS) {
            val token = current.continuationToken ?: return@withContext current
            val next = fetchChannelPosts(channelId = channelId, continuationToken = token)
            return@withContext current.copy(
                posts = (current.posts + next.posts).distinctBy { it.postId },
                continuationToken = next.continuationToken,
            )
        }
        val handler = current.linkHandler ?: return@withContext current
        val nextPage = current.nextPage ?: return@withContext current
        ensureNewPipeInitialized()
        val page = ChannelTabInfo.getMoreItems(ServiceList.YouTube, handler, nextPage)
        val (newVideos, newPlaylists) = convertChannelTabItems(page.items.orEmpty(), current.tabKind, fallbackChannelName)
        current.copy(
            videos = (current.videos + newVideos).distinctBy { it.videoId },
            playlists = (current.playlists + newPlaylists).distinctBy { it.playlistId },
            nextPage = page.nextPage,
        )
    }

    private fun convertChannelTabItems(
        items: List<InfoItem>,
        kind: WatchChannelTabKind,
        fallbackChannelName: String,
    ): Pair<List<WatchVideoItem>, List<WatchPlaylistSummary>> {
        val videos = mutableListOf<WatchVideoItem>()
        val playlists = mutableListOf<WatchPlaylistSummary>()
        for (item in items) {
            when (item) {
                is StreamInfoItem -> toWatchVideoItem(item, fallbackChannelName, forceShort = kind == WatchChannelTabKind.SHORTS)?.let { videos += it }
                is PlaylistInfoItem -> {
                    val plId = WatchUrlAndTimeUtils.parseYouTubePlaylistId(item.url)
                        ?: item.url?.substringAfter("list=")?.substringBefore('&')
                        ?: continue
                    playlists += WatchPlaylistSummary(
                        playlistId = plId,
                        title = item.name?.trim().orEmpty().ifBlank { "Playlist" },
                        author = item.uploaderName?.trim() ?: fallbackChannelName,
                        videoCountText = item.streamCount.takeIf { it > 0L }?.let { "$it videos" },
                        videoCount = item.streamCount.takeIf { it > 0L }?.toInt(),
                        thumbnailUrl = item.thumbnails.lastOrNull()?.url,
                    )
                }
            }
        }
        return videos to playlists
    }

    private fun mapChannelTabKind(filters: List<String>?): WatchChannelTabKind? {
        val clean = filters.orEmpty()
        return when {
            ChannelTabs.VIDEOS in clean -> WatchChannelTabKind.VIDEOS
            ChannelTabs.SHORTS in clean -> WatchChannelTabKind.SHORTS
            ChannelTabs.LIVESTREAMS in clean -> WatchChannelTabKind.LIVE
            ChannelTabs.PLAYLISTS in clean -> WatchChannelTabKind.PLAYLISTS
            else -> null
        }
    }

    // -------------------------------------------------------------------------
    // Playlist Page (Watch Later, Liked Videos, History, Public & Channel Playlists)
    // -------------------------------------------------------------------------

    suspend fun fetchPlaylistDetails(playlistIdOrUrl: String): WatchPlaylistDetail = withContext(Dispatchers.IO) {
        val extractedId = WatchUrlAndTimeUtils.parseYouTubePlaylistId(playlistIdOrUrl)
            ?: playlistIdOrUrl.trim().removePrefix("VL")
        val isAuth = ytAuth.connection.value.isConnected
        val isPersonalSpecial = extractedId == "WL" || extractedId == "LL" || extractedId == "FEhistory" || extractedId == "LM"

        if (isPersonalSpecial && !isAuth) {
            val localItems = if (extractedId == "FEhistory") localLibrary.watchHistory.value else localLibrary.watchLater.value
            return@withContext WatchPlaylistDetail(
                playlistId = extractedId,
                title = when (extractedId) {
                    "WL" -> "Watch Later"
                    "LL" -> "Liked Videos"
                    "FEhistory" -> "Watch History"
                    else -> "Saved Videos"
                },
                author = "Local Watch Library",
                thumbnailUrl = localItems.firstOrNull()?.thumbnailUrl,
                totalCount = localItems.size,
                videos = localItems,
                isBookmarked = localLibrary.isPlaylistSaved(extractedId),
            )
        }

        if (isAuth) {
            val browseId = when {
                extractedId == "FEhistory" -> "FEhistory"
                extractedId.startsWith("VL") -> extractedId
                else -> "VL$extractedId"
            }
            val raw = cancellableRunCatching { postBrowse(browseId = browseId, authenticated = true) }.getOrNull()
            val parsed = raw?.let { WatchInnerTubeParser.parsePlaylistBrowse(it, extractedId) }
            if (parsed != null && parsed.videos.isNotEmpty()) {
                return@withContext parsed.copy(isBookmarked = localLibrary.isPlaylistSaved(extractedId))
            }
        }

        ensureNewPipeInitialized()
        val url = "https://www.youtube.com/playlist?list=$extractedId"
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, url)
        val videos = info.relatedItems.orEmpty().mapNotNull { toWatchVideoItem(it) }
        WatchPlaylistDetail(
            playlistId = extractedId,
            title = info.name?.trim().orEmpty().ifBlank { "Playlist" },
            author = info.uploaderName?.trim(),
            authorChannelId = WatchUrlAndTimeUtils.extractChannelIdFromUrl(info.uploaderUrl),
            authorAvatarUrl = info.uploaderAvatars.orEmpty().lastOrNull()?.url,
            thumbnailUrl = info.thumbnails.orEmpty().lastOrNull()?.url ?: videos.firstOrNull()?.thumbnailUrl,
            description = info.description?.content.orEmpty(),
            totalCount = info.streamCount.takeIf { it > 0L }?.toInt() ?: videos.size,
            videos = videos,
            isBookmarked = localLibrary.isPlaylistSaved(extractedId),
            newPipeUrl = info.url ?: url,
            newPipeNextPage = info.nextPage,
        )
    }

    suspend fun loadMorePlaylistVideos(current: WatchPlaylistDetail): WatchPlaylistDetail = withContext(Dispatchers.IO) {
        if (!current.continuationToken.isNullOrBlank()) {
            val raw = postBrowse(continuation = current.continuationToken, authenticated = ytAuth.connection.value.isConnected)
            val more = WatchInnerTubeParser.parseWatchSearchPage(raw)
            return@withContext current.copy(
                videos = (current.videos + more.items).distinctBy { it.videoId },
                continuationToken = more.continuationToken,
            )
        }
        val url = current.newPipeUrl
        val page = current.newPipeNextPage
        if (!url.isNullOrBlank() && page != null) {
            ensureNewPipeInitialized()
            val next = PlaylistInfo.getMoreItems(ServiceList.YouTube, url, page)
            val appended = next.items.orEmpty().mapNotNull { toWatchVideoItem(it) }
            return@withContext current.copy(
                videos = (current.videos + appended).distinctBy { it.videoId },
                newPipeNextPage = next.nextPage,
            )
        }
        current
    }

    // -------------------------------------------------------------------------
    // Video Stream Extraction + SponsorBlock + Initial Account States
    // -------------------------------------------------------------------------

    /**
     * Best-effort background prefetch for upcoming queue items and top Home cards.
     * Deduplicates via [inFlightBundles] and warms [bundleCache] so tapping opens faster.
     */
    suspend fun prefetchVideoBundle(videoId: String): WatchStreamBundle? {
        val cleanId = videoId.trim()
        if (cleanId.isBlank() || !trafficGuard.shouldAllowLowPriorityWork()) return null
        return cancellableRunCatching {
            fetchPlayableBundle(
                videoId = cleanId,
                forceRefresh = false,
                allowAuthFallback = false,
                allowStreamProbe = false,
            ).current
        }.getOrNull()
    }

    suspend fun fetchVideoBundle(
        videoId: String,
        forceRefresh: Boolean = false,
        allowAuthFallback: Boolean = true,
        allowStreamProbe: Boolean = allowAuthFallback,
        excludeClients: Set<String> = emptySet(),
        preferredHeight: Int? = null,
        preferMeteredAutoCap: Boolean = false,
        includeSponsorBlock: Boolean = true,
    ): WatchStreamBundle = fetchPlayableBundle(
        videoId, forceRefresh, allowAuthFallback, allowStreamProbe, excludeClients, preferredHeight, preferMeteredAutoCap,
        completeSnapshot = true,
        includeSponsorBlock = includeSponsorBlock,
    ).let { entry ->
        // Snapshot consumers (including Shorts) use related videos to extend their feed.
        entry.enrich {}
        entry.current
    }

    internal suspend fun fetchPlayableBundle(
        videoId: String,
        forceRefresh: Boolean = false,
        allowAuthFallback: Boolean = true,
        allowStreamProbe: Boolean = allowAuthFallback,
        excludeClients: Set<String> = emptySet(),
        preferredHeight: Int? = null,
        preferMeteredAutoCap: Boolean = false,
        completeSnapshot: Boolean = false,
        includeSponsorBlock: Boolean = true,
    ): PlayableWatchBundle = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        require(cleanId.isNotBlank()) { "Video ID is blank" }

        val refresh = if (forceRefresh || excludeClients.isNotEmpty()) {
            BundleRefresh(allowAuthFallback, allowStreamProbe, excludeClients.toSet(), preferredHeight, preferMeteredAutoCap)
        } else null
        val bundle = inFlightBundles.run(
            key = cleanId,
            refreshKey = refresh,
            lookup = {
                if (refresh != null) {
                    bundleCache.remove(cleanId)
                    null
                } else {
                    bundleCache[cleanId]?.takeIf {
                        System.currentTimeMillis() - it.cachedAtMs < BUNDLE_CACHE_TTL_MS
                    }?.bundle
                }
            },
            publish = { resolved ->
                if (bundleCache.size >= 12 && cleanId !in bundleCache) {
                    bundleCache.entries.minByOrNull { it.value.cachedAtMs }?.let { bundleCache.remove(it.key) }
                }
                bundleCache[cleanId] = CachedWatchBundle(resolved, System.currentTimeMillis())
            },
        ) {
            val resolvedDurationMs = java.util.concurrent.atomic.AtomicLong(0L)
            val metadata = WatchMetadataRequests(repoScope,
                next = { withTimeoutOrNull(4_500L) { streamExtractor.fetchNextMetadata(cleanId) } },
                sponsors = {
                    val isShortVideo = resolvedDurationMs.get() in 1L..SHORT_VIDEO_SPONSORBLOCK_SKIP_MS
                    if (!includeSponsorBlock || isShortVideo) {
                        emptyList()
                    } else {
                        withTimeoutOrNull(2_800L) { streamExtractor.fetchSponsorBlockSegments(cleanId) }.orEmpty()
                    }
                },
            )
            if (completeSnapshot) metadata.start()
            val streams = try {
                withWatchResolutionDeadline {
                    streamExtractor.extractVideoBundleUncached(cleanId, allowAuthFallback, allowStreamProbe,
                        refresh?.excludedClients ?: excludeClients, preferredHeight, preferMeteredAutoCap)
                }
            } catch (failure: Throwable) {
                if (completeSnapshot) metadata.cancel()
                throw failure
            }
            resolvedDurationMs.set(streams.durationMs)
            PlayableWatchBundle(streams, metadata,
                locallySaved = { localLibrary.isInWatchLater(cleanId) },
                locallyFollowed = localLibrary::isChannelFollowed,
            )
        }
        bundle
    }


    // -------------------------------------------------------------------------
    // Comments Extraction (NewPipe CommentsInfo + Pagination)
    // -------------------------------------------------------------------------

    suspend fun fetchVideoComments(videoId: String): WatchCommentsPage = withContext(Dispatchers.IO) {
        ensureNewPipeInitialized()
        val url = "https://www.youtube.com/watch?v=${videoId.trim()}"
        val info = CommentsInfo.getInfo(ServiceList.YouTube, url)
        WatchCommentsPage(
            comments = info.relatedItems.orEmpty().mapNotNull(::toCommentItem),
            totalCount = info.commentsCount,
            isDisabled = info.isCommentsDisabled,
            videoUrl = info.url ?: url,
            nextPage = info.nextPage,
        )
    }

    suspend fun loadMoreComments(current: WatchCommentsPage): WatchCommentsPage = withContext(Dispatchers.IO) {
        val page = current.nextPage ?: return@withContext current
        val url = current.videoUrl.takeIf(String::isNotBlank) ?: return@withContext current
        ensureNewPipeInitialized()
        val next = CommentsInfo.getMoreItems(ServiceList.YouTube, url, page)
        val appended = next.items.orEmpty().mapNotNull(::toCommentItem)
        current.copy(
            comments = (current.comments + appended).distinctBy { it.commentId },
            nextPage = next.nextPage,
        )
    }

    // -------------------------------------------------------------------------
    // Account Actions (Like, Dislike, Subscribe, Save to Watch Later / Library)
    // -------------------------------------------------------------------------

    suspend fun setVideoLikeStatus(videoId: String, target: WatchLikeStatus): Boolean = withContext(Dispatchers.IO) {
        if (!ytAuth.connection.value.isConnected) return@withContext false
        val endpoint = when (target) {
            WatchLikeStatus.LIKE -> "like/like"
            WatchLikeStatus.DISLIKE -> "like/dislike"
            WatchLikeStatus.NONE -> "like/removelike"
        }
        val body = buildJsonObject {
            put("context", buildWebClientContext(authenticated = true))
            put("target", buildJsonObject { put("videoId", videoId) })
        }
        cancellableRunCatching {
            postYouTubeWeb(
                url = "$YOUTUBE_WEB_API/$endpoint?prettyPrint=false",
                bodyJson = body.toString(),
                timeoutMs = 8_000L,
                authenticated = true,
            )
            true
        }.getOrDefault(false)
    }

    suspend fun setChannelSubscribed(channel: WatchChannelSummary, subscribe: Boolean): Boolean = withContext(Dispatchers.IO) {
        localLibrary.setChannelFollowed(channel, subscribe)
        if (!ytAuth.connection.value.isConnected || !channel.channelId.startsWith("UC")) {
            return@withContext true
        }
        val endpoint = if (subscribe) "subscription/subscribe" else "subscription/unsubscribe"
        val body = buildJsonObject {
            put("context", buildWebClientContext(authenticated = true))
            put("channelIds", buildJsonArray { add(JsonPrimitive(channel.channelId)) })
        }
        cancellableRunCatching {
            postYouTubeWeb(
                url = "$YOUTUBE_WEB_API/$endpoint?prettyPrint=false",
                bodyJson = body.toString(),
                timeoutMs = 8_000L,
                authenticated = true,
            )
            true
        }.getOrDefault(false)
    }

    suspend fun toggleSaveWatchLater(item: WatchVideoItem): Pair<Boolean, Boolean> = withContext(Dispatchers.IO) {
        val nowLocalSaved = localLibrary.addOrToggleWatchLater(item, forceAdd = false)
        if (!ytAuth.connection.value.isConnected || !nowLocalSaved) {
            return@withContext nowLocalSaved to false
        }
        val body = buildJsonObject {
            put("context", buildWebClientContext(authenticated = true))
            put("playlistId", "WL")
            put(
                "actions",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("action", "ACTION_ADD_VIDEO")
                            put("addedVideoId", item.videoId)
                        },
                    )
                },
            )
        }
        val synced = cancellableRunCatching {
            postYouTubeWeb(
                url = "$YOUTUBE_WEB_API/browse/edit_playlist?prettyPrint=false",
                bodyJson = body.toString(),
                timeoutMs = 8_000L,
                authenticated = true,
            )
            true
        }.getOrDefault(false)
        nowLocalSaved to synced
    }

    suspend fun toggleBookmarkPlaylist(playlist: WatchPlaylistSummary): Boolean = withContext(Dispatchers.IO) {
        val savedLocally = localLibrary.togglePlaylistSaved(playlist)
        if (ytAuth.connection.value.isConnected && !playlist.playlistId.startsWith("FE") && playlist.playlistId != "WL" && playlist.playlistId != "LL") {
            val endpoint = if (savedLocally) "like/like" else "like/removelike"
            val body = buildJsonObject {
                put("context", buildWebClientContext(authenticated = true))
                put("target", buildJsonObject { put("playlistId", playlist.playlistId) })
            }
            cancellableRunCatching {
                postYouTubeWeb(
                    url = "$YOUTUBE_WEB_API/$endpoint?prettyPrint=false",
                    bodyJson = body.toString(),
                    timeoutMs = 8_000L,
                    authenticated = true,
                )
            }
        }
        savedLocally
    }

    private suspend fun checkChannelSubscribedOnline(channelId: String): Boolean {
        val raw = postBrowse(browseId = channelId, authenticated = true)
        return raw.contains("\"subscribed\":true") || raw.contains("\"subscribeButtonRenderer\":{\"subscribed\":true")
    }

    /**
     * Fetches YouTube autocomplete suggestions strictly for Video Search without altering music history.
     */
    suspend fun getWatchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=${URLEncoder.encode(trimmed, "UTF-8")}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_USER_AGENT)
            .build()
        cancellableRunCatching {
            http.newCall(req).awaitResponse().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string() ?: return@use emptyList()
                val arr = json.parseToJsonElement(body) as? JsonArray ?: return@use emptyList()
                val inner = arr.getOrNull(1) as? JsonArray ?: return@use emptyList()
                inner.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.take(8)
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun postBrowse(
        browseId: String? = null,
        continuation: String? = null,
        params: String? = null,
        authenticated: Boolean,
    ): String {
        if (!authenticated && trafficGuard.getWebVisitorData().isNullOrBlank()) {
            ensureVisitorData()
        }
        val body = buildJsonObject {
            put("context", buildWebClientContext(authenticated = authenticated))
            if (!continuation.isNullOrBlank()) put("continuation", continuation)
            else if (!browseId.isNullOrBlank()) {
                put("browseId", browseId)
                if (!params.isNullOrBlank()) put("params", params)
            }
        }
        return postYouTubeWeb(
            url = "$YOUTUBE_WEB_API/browse?prettyPrint=false",
            bodyJson = body.toString(),
            timeoutMs = 10_000L,
            authenticated = authenticated,
        )
    }

    private suspend fun ensureVisitorData(): String? {
        trafficGuard.getWebVisitorData()?.takeIf(String::isNotBlank)?.let { return it }
        if (isAnonRateLimited()) return null
        return visitorDataMutex.withLock {
            trafficGuard.getWebVisitorData()?.takeIf(String::isNotBlank)?.let { return@withLock it }
            if (isAnonRateLimited()) return@withLock null
            val bodyJson = buildJsonObject {
                put("context", buildWebClientContext(authenticated = false))
            }.toString()
            val raw = cancellableRunCatching {
                postYouTubeWeb(
                    url = "$YOUTUBE_WEB_API/visitor_id?prettyPrint=false",
                    bodyJson = bodyJson,
                    timeoutMs = 4_000L,
                    authenticated = false,
                )
            }.getOrNull().orEmpty()
            Regex(""""visitorData"\s*:\s*"([^"]+)"""").find(raw)?.groupValues?.getOrNull(1)
                ?.takeIf(String::isNotBlank)
                ?.also { trafficGuard.updateWebVisitorData(it) }
        }
    }

    private fun buildWebClientContext(authenticated: Boolean): JsonObject {
        val country = Locale.getDefault().country.ifBlank { "IN" }
        val lang = Locale.getDefault().language.ifBlank { "en" }
        val vd = trafficGuard.getWebVisitorData()?.takeIf(String::isNotBlank)
        return buildJsonObject {
            put(
                "client",
                buildJsonObject {
                    put("clientName", "WEB")
                    put("clientVersion", WEB_CLIENT_VERSION)
                    put("hl", lang)
                    put("gl", country)
                    vd?.let { put("visitorData", it) }
                },
            )
            if (authenticated) {
                ytAuth.connection.value.onBehalfOfUser?.takeIf { it.isNotBlank() }?.let { delegate ->
                    put(
                        "user",
                        buildJsonObject {
                            put("lockedSafetyMode", false)
                            put("onBehalfOfUser", delegate)
                        },
                    )
                }
            }
        }
    }

    private suspend fun postYouTubeWeb(
        url: String,
        bodyJson: String,
        timeoutMs: Long,
        authenticated: Boolean = false,
    ): String {
        if (!authenticated && isAnonRateLimited()) {
            throw IOException("YouTube rate-limited this network (cooldown active)")
        }
        val maxAttempts = if (authenticated) 2 else 1
        var lastError: IOException? = null
        for (attempt in 1..maxAttempts) {
            currentCoroutineContext().ensureActive()
            val reqBuilder = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody(jsonMediaType))
                .header("Content-Type", "application/json")
                .header("User-Agent", WEB_USER_AGENT)
                .header("Origin", YOUTUBE_ORIGIN)
                .header("X-Origin", YOUTUBE_ORIGIN)
                .header("Referer", "$YOUTUBE_ORIGIN/")
                .header("X-Goog-Api-Format-Version", "1")
                .header("X-YouTube-Client-Name", "1")
                .header("X-YouTube-Client-Version", WEB_CLIENT_VERSION)
            trafficGuard.getWebVisitorData()?.takeIf(String::isNotBlank)?.let { reqBuilder.header("X-Goog-Visitor-Id", it) }

            if (authenticated) {
                val account = ytAuth.connection.value
                ytAuth.cookieHeaderValue(account)?.let { reqBuilder.header("Cookie", it) }
                ytAuth.authorizationHeaderValue(origin = YOUTUBE_ORIGIN, account = account)
                    ?.let { reqBuilder.header("Authorization", it) }
                val pageId = account.pageId.takeIf { it.isNotBlank() }
                if (pageId != null) {
                    reqBuilder.header("X-Goog-PageId", pageId)
                    reqBuilder.header("X-Goog-AuthUser", (account.authUserIndex ?: 0).toString())
                } else {
                    account.authUserIndex?.let { reqBuilder.header("X-Goog-AuthUser", it.toString()) }
                }
            }

            val client = http.newBuilder()
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
            client.newCall(reqBuilder.build()).awaitResponse().use { resp ->
                if (resp.isSuccessful) {
                    return resp.body?.string().orEmpty()
                }
                if (resp.code == 429) {
                    tripAnonCooldown("HTTP 429 on browse/web endpoint")
                    throw IOException("YouTube rate-limited this network (HTTP 429)")
                }
                if (authenticated && (resp.code == 401 || resp.code == 403) && attempt < maxAttempts) {
                    if (ytAuth.refreshCookiesFromCookieManager()) {
                        continue
                    }
                }
                lastError = IOException("YouTube WEB HTTP ${resp.code}")
            }
        }
        throw lastError ?: IOException("YouTube WEB request failed")
    }

    private fun toCommentItem(item: org.schabi.newpipe.extractor.comments.CommentsInfoItem): WatchCommentItem? {
        val text = item.commentText.content?.trim().orEmpty()
        if (text.isBlank()) return null
        val cleanText = WatchInnerTubeParser.cleanHtmlDescription(text)
        return WatchCommentItem(
            commentId = item.commentId.orEmpty().ifBlank { "${item.uploaderName}_${cleanText.hashCode()}" },
            authorName = item.uploaderName?.trim().orEmpty().ifBlank { "YouTube User" },
            authorAvatarUrl = item.uploaderAvatars.orEmpty().lastOrNull()?.url,
            authorChannelUrl = item.uploaderUrl,
            isVerified = item.isUploaderVerified,
            isChannelOwner = item.isChannelOwner,
            isPinned = item.isPinned,
            isHearted = item.isHeartedByUploader,
            publishedTimeText = WatchUrlAndTimeUtils.formatUploadDateText(item.textualUploadDate),
            text = cleanText,
            likeCountText = item.textualLikeCount?.takeIf(String::isNotBlank)
                ?: item.likeCount.takeIf { it > 0 }?.toString(),
            replyCount = item.replyCount.coerceAtLeast(0),
        )
    }

    private fun ensureNewPipeInitialized() = streamExtractor.ensureNewPipeInitialized()

    private data class CachedWatchBundle(
        val bundle: PlayableWatchBundle,
        val cachedAtMs: Long,
    )

    companion object {
        private const val TAG = WatchRepoConfig.TAG
        private const val ANON_COOLDOWN_MS = 3 * 60 * 1000L
        private const val BUNDLE_CACHE_TTL_MS = 10 * 60 * 1000L
        private const val SHORT_VIDEO_SPONSORBLOCK_SKIP_MS = 60_000L
        private const val FEED_MEMORY_TTL_MS = 120 * 1000L
        private const val YOUTUBE_ORIGIN = WatchRepoConfig.YOUTUBE_ORIGIN
        private const val YOUTUBE_WEB_API = WatchRepoConfig.YOUTUBE_WEB_API
        private const val WEB_CLIENT_VERSION = WatchRepoConfig.WEB_CLIENT_VERSION
        private const val WEB_USER_AGENT = WatchRepoConfig.WEB_USER_AGENT
    }
}
