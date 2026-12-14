package com.neonsong.app.data.repository

import com.neonsong.app.data.model.ArtistExternalLink
import com.neonsong.app.data.model.ArtistLinkPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

internal data class PublicArtistMetadata(
    val artistType: String? = null,
    val originCountry: String? = null,
    val activeYears: String? = null,
    val bio: String? = null,
    val externalLinks: List<ArtistExternalLink> = emptyList(),
)

internal data class MusicBrainzArtistMatch(
    val mbid: String,
    val artistType: String? = null,
    val originCountry: String? = null,
    val activeYears: String? = null,
)

internal data class MusicBrainzRelsResult(
    val links: List<ArtistExternalLink> = emptyList(),
    val wikidataId: String? = null,
    val wikipediaTitle: String? = null,
    val artistType: String? = null,
    val originCountry: String? = null,
    val activeYears: String? = null,
)

internal data class WikidataEntityResult(
    val links: List<ArtistExternalLink> = emptyList(),
    val enwikiTitle: String? = null,
    val hasWebsiteClaim: Boolean = false,
)

/**
 * Fetches verified official artist links (Instagram, X, Official Website, YouTube,
 * Spotify, Apple Music, TikTok, Facebook, SoundCloud, Wikipedia), metadata, and Wikipedia bio
 * summaries via key-free public endpoints (MusicBrainz WS/2, Wikidata, Wikipedia REST).
 */
internal object PublicArtistEnricher {
    private const val USER_AGENT = "NeonSong/1.0 (https://neonsong.app)"
    private const val MB_MIN_INTERVAL_MS = 1_100L
    private const val MAX_CACHE_ENTRIES = 64

    private val cache = ConcurrentHashMap<String, PublicArtistMetadata>()
    private val cacheOrder = ArrayDeque<String>()
    private val mbRateMutex = Mutex()
    @Volatile
    private var lastMbRequestMs: Long = 0L

    private val musicRoleKeywords = setOf(
        "singer", "musician", "rapper", "band", "group", "duo", "trio",
        "composer", "songwriter", "music producer", "record producer", "dj",
        "disc jockey", "vocalist", "playback singer", "recording artist",
        "hip hop artist", "pop artist", "rock band", "musical",
    )

    suspend fun fetch(
        okHttpClient: OkHttpClient,
        artistName: String,
        browseId: String? = null,
        existingBio: String? = null,
    ): PublicArtistMetadata = withContext(Dispatchers.IO) {
        val cleanName = artistName.trim()
        val cacheKey = cleanName.lowercase()
        val fallbackYouTube = listOfNotNull(buildYouTubeChannelLink(browseId))
        cache[cacheKey]?.let { cached ->
            return@withContext cached.copy(
                externalLinks = mergeExternalLinks(cached.externalLinks, fallbackYouTube),
            )
        }

        val fetched = withTimeoutOrNull(9_500L) {
            runCancellable {
                val encodedArtist = URLEncoder.encode(cleanName, "UTF-8")
                val searchUrl =
                    "https://musicbrainz.org/ws/2/artist?query=artist:%22$encodedArtist%22&fmt=json&limit=5"

                val mbMatch = executeMusicBrainzGet(okHttpClient, searchUrl)
                    ?.let { parseMusicBrainzSearch(it, cleanName) }

                val rels = mbMatch?.let { match ->
                    executeMusicBrainzGet(
                        okHttpClient,
                        "https://musicbrainz.org/ws/2/artist/${match.mbid}?inc=url-rels&fmt=json",
                    )?.let(::parseMusicBrainzRels)
                } ?: MusicBrainzRelsResult()

                val resolvedQid = rels.wikidataId ?: searchWikidataArtistQid(okHttpClient, cleanName)

                var wikidataResult = WikidataEntityResult()
                var wikiBioFromRels: String? = null

                coroutineScope {
                    val wdDeferred = resolvedQid?.let { qid ->
                        async {
                            executeGet(
                                okHttpClient,
                                "https://www.wikidata.org/wiki/Special:EntityData/$qid.json",
                            )?.let { parseWikidataEntity(it, qid) } ?: WikidataEntityResult()
                        }
                    }
                    val preWikiDeferred = if (existingBio.isNullOrBlank() && !rels.wikipediaTitle.isNullOrBlank()) {
                        async { fetchWikipediaSummary(okHttpClient, rels.wikipediaTitle) }
                    } else {
                        null
                    }
                    if (wdDeferred != null) wikidataResult = wdDeferred.await()
                    if (preWikiDeferred != null) wikiBioFromRels = preWikiDeferred.await()
                }

                val enwikiTitle = rels.wikipediaTitle ?: wikidataResult.enwikiTitle
                val wikiLink = enwikiTitle?.let(::buildWikipediaLink)
                val finalWikiBio = when {
                    !existingBio.isNullOrBlank() -> null
                    wikiBioFromRels != null -> wikiBioFromRels
                    !enwikiTitle.isNullOrBlank() -> fetchWikipediaSummary(okHttpClient, enwikiTitle)
                    else -> null
                }

                // When a verified Wikidata entity resolves cleanly without an official website claim (P856),
                // omit unverified MusicBrainz "official homepage" entries that are prone to spam links.
                val filteredMbLinks = if (resolvedQid != null && !wikidataResult.hasWebsiteClaim) {
                    rels.links.filterNot { it.platform == ArtistLinkPlatform.WEBSITE }
                } else {
                    rels.links
                }

                val mergedLinks = mergeExternalLinks(
                    wikidataResult.links,
                    filteredMbLinks,
                    listOfNotNull(wikiLink),
                    fallbackYouTube,
                )

                PublicArtistMetadata(
                    artistType = rels.artistType ?: mbMatch?.artistType,
                    originCountry = rels.originCountry ?: mbMatch?.originCountry,
                    activeYears = rels.activeYears ?: mbMatch?.activeYears,
                    bio = finalWikiBio,
                    externalLinks = mergedLinks,
                )
            }
        } ?: PublicArtistMetadata(externalLinks = fallbackYouTube)

        if (fetched.externalLinks.size > fallbackYouTube.size || fetched.bio != null) {
            synchronized(cacheOrder) {
                if (!cache.containsKey(cacheKey)) {
                    if (cacheOrder.size >= MAX_CACHE_ENTRIES) {
                        cacheOrder.removeFirstOrNull()?.let(cache::remove)
                    }
                    cacheOrder.addLast(cacheKey)
                }
                cache[cacheKey] = fetched
            }
        }

        fetched.copy(
            externalLinks = mergeExternalLinks(fetched.externalLinks, fallbackYouTube),
        )
    }

    internal fun buildYouTubeChannelLink(browseId: String?): ArtistExternalLink? {
        val clean = browseId?.trim().orEmpty()
        if (!clean.startsWith("UC") || clean.length < 10) return null
        return ArtistExternalLink(
            platform = ArtistLinkPlatform.YOUTUBE,
            url = "https://www.youtube.com/channel/$clean",
            handleOrDomain = "YouTube",
        )
    }

    internal fun parseMusicBrainzSearch(jsonBody: String, artistName: String): MusicBrainzArtistMatch? {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return null
        val artists = root.optJSONArray("artists") ?: return null
        val targetNorm = normalizeName(artistName)
        if (targetNorm.isEmpty()) return null

        var bestObj: JSONObject? = null
        var bestRankScore = -1

        for (i in 0 until artists.length()) {
            val candidate = artists.optJSONObject(i) ?: continue
            val mbScore = candidate.optInt("score", 0)
            if (mbScore < 72) continue

            val candidateName = candidate.optString("name", "")
            val candidateNorm = normalizeName(candidateName)
            var isExactMatch = candidateNorm == targetNorm
            if (!isExactMatch) {
                val aliases = candidate.optJSONArray("aliases")
                if (aliases != null) {
                    for (j in 0 until aliases.length()) {
                        val aliasName = aliases.optJSONObject(j)?.optString("name", "").orEmpty()
                        if (normalizeName(aliasName) == targetNorm) {
                            isExactMatch = true
                            break
                        }
                    }
                }
            }

            if (!isExactMatch && mbScore < 94) continue
            val effectiveScore = mbScore + if (isExactMatch) 100 else 0
            if (effectiveScore > bestRankScore) {
                bestRankScore = effectiveScore
                bestObj = candidate
            }
        }

        val chosen = bestObj ?: return null
        val mbid = chosen.optString("id").trim().takeIf { it.isNotEmpty() } ?: return null
        return MusicBrainzArtistMatch(
            mbid = mbid,
            artistType = chosen.optString("type").takeIf { it.isNotBlank() && it != "Other" },
            originCountry = extractOrigin(chosen),
            activeYears = extractActiveYears(chosen),
        )
    }

    internal fun parseMusicBrainzRels(jsonBody: String): MusicBrainzRelsResult {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return MusicBrainzRelsResult()
        val relations = root.optJSONArray("relations")
        val links = mutableListOf<ArtistExternalLink>()
        var wikidataId: String? = null
        var wikipediaTitle: String? = null

        if (relations != null) {
            for (i in 0 until relations.length()) {
                val rel = relations.optJSONObject(i) ?: continue
                val relType = rel.optString("type", "").lowercase()
                val rawUrl = rel.optJSONObject("url")?.optString("resource")?.trim().orEmpty()
                if (rawUrl.isEmpty()) continue

                val qid = extractWikidataQid(rawUrl)
                if (qid != null) {
                    wikidataId = qid
                    continue
                }

                val wikiTitle = extractWikipediaTitle(rawUrl)
                if (wikiTitle != null && wikipediaTitle == null) {
                    wikipediaTitle = wikiTitle
                }

                classifyExternalUrl(rawUrl, relType)?.let(links::add)
            }
        }

        return MusicBrainzRelsResult(
            links = links,
            wikidataId = wikidataId,
            wikipediaTitle = wikipediaTitle,
            artistType = root.optString("type").takeIf { it.isNotBlank() && it != "Other" },
            originCountry = extractOrigin(root),
            activeYears = extractActiveYears(root),
        )
    }

    internal fun parseWikidataSearchForMusicQid(jsonBody: String, artistName: String): String? {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return null
        val searchArr = root.optJSONArray("search") ?: return null
        val targetNorm = normalizeName(artistName)
        if (targetNorm.isEmpty()) return null

        for (i in 0 until searchArr.length()) {
            val item = searchArr.optJSONObject(i) ?: continue
            val qid = item.optString("id").trim().takeIf { it.startsWith("Q") } ?: continue
            val label = item.optString("label", "")
            val matchText = item.optJSONObject("match")?.optString("text", "").orEmpty()
            val desc = item.optString("description", "").lowercase()
            val nameMatches = normalizeName(label) == targetNorm || normalizeName(matchText) == targetNorm
            val isMusicEntity = musicRoleKeywords.any { kw -> desc.contains(kw) }
            if (nameMatches && isMusicEntity) {
                return qid
            }
        }
        return null
    }

    internal fun parseWikidataEntity(jsonBody: String, qid: String): WikidataEntityResult {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return WikidataEntityResult()
        val entity = root.optJSONObject("entities")?.optJSONObject(qid)
            ?: return WikidataEntityResult()
        val claims = entity.optJSONObject("claims")
        val links = mutableListOf<ArtistExternalLink>()
        var hasWebsiteClaim = false

        if (claims != null) {
            extractClaimValue(claims, "P2003")?.let { rawHandle ->
                val handle = rawHandle.trim().trimStart('@').trim('/')
                if (handle.isNotEmpty() && !handle.contains('/')) {
                    links += ArtistExternalLink(
                        platform = ArtistLinkPlatform.INSTAGRAM,
                        url = "https://www.instagram.com/$handle/",
                        handleOrDomain = "@$handle",
                    )
                }
            }
            extractClaimValue(claims, "P2002")?.let { rawHandle ->
                val handle = rawHandle.trim().trimStart('@').trim('/')
                if (handle.isNotEmpty() && !handle.contains('/')) {
                    links += ArtistExternalLink(
                        platform = ArtistLinkPlatform.X,
                        url = "https://x.com/$handle",
                        handleOrDomain = "@$handle",
                    )
                }
            }
            extractClaimValue(claims, "P856")?.let { rawSite ->
                normalizeHttpsUrl(rawSite)?.let { safeUrl ->
                    hasWebsiteClaim = true
                    links += ArtistExternalLink(
                        platform = ArtistLinkPlatform.WEBSITE,
                        url = safeUrl,
                        handleOrDomain = extractDomain(safeUrl),
                    )
                }
            }
            extractClaimValue(claims, "P2397")?.let { channelId ->
                val cleanId = channelId.trim()
                if (cleanId.isNotEmpty()) {
                    links += ArtistExternalLink(
                        platform = ArtistLinkPlatform.YOUTUBE,
                        url = "https://www.youtube.com/channel/$cleanId",
                        handleOrDomain = "YouTube",
                    )
                }
            }
            extractClaimValue(claims, "P1902")?.let { spotifyId ->
                val cleanId = spotifyId.trim()
                if (cleanId.isNotEmpty()) {
                    links += ArtistExternalLink(
                        platform = ArtistLinkPlatform.SPOTIFY,
                        url = "https://open.spotify.com/artist/$cleanId",
                        handleOrDomain = "Spotify",
                    )
                }
            }
            extractClaimValue(claims, "P2850")?.let { appleId ->
                val cleanId = appleId.trim()
                if (cleanId.isNotEmpty()) {
                    links += ArtistExternalLink(
                        platform = ArtistLinkPlatform.APPLE_MUSIC,
                        url = "https://music.apple.com/artist/$cleanId",
                        handleOrDomain = "Apple Music",
                    )
                }
            }
            extractClaimValue(claims, "P7085")?.let { tiktok ->
                val handle = tiktok.trim().trimStart('@').trim('/')
                if (handle.isNotEmpty() && !handle.contains('/')) {
                    links += ArtistExternalLink(
                        platform = ArtistLinkPlatform.TIKTOK,
                        url = "https://www.tiktok.com/@$handle",
                        handleOrDomain = "@$handle",
                    )
                }
            }
            extractClaimValue(claims, "P2013")?.let { fb ->
                val handle = fb.trim().trim('/')
                if (handle.isNotEmpty()) {
                    links += ArtistExternalLink(
                        platform = ArtistLinkPlatform.FACEBOOK,
                        url = "https://www.facebook.com/$handle",
                        handleOrDomain = "@$handle",
                    )
                }
            }
            extractClaimValue(claims, "P3040")?.let { sc ->
                val handle = sc.trim().trim('/')
                if (handle.isNotEmpty()) {
                    links += ArtistExternalLink(
                        platform = ArtistLinkPlatform.SOUNDCLOUD,
                        url = "https://soundcloud.com/$handle",
                        handleOrDomain = "@$handle",
                    )
                }
            }
        }

        val enwikiTitle = entity.optJSONObject("sitelinks")
            ?.optJSONObject("enwiki")
            ?.optString("title")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        return WikidataEntityResult(
            links = links,
            enwikiTitle = enwikiTitle,
            hasWebsiteClaim = hasWebsiteClaim,
        )
    }

    internal fun parseWikipediaSummary(jsonBody: String): String? {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return null
        if (root.optString("type").equals("disambiguation", ignoreCase = true)) return null
        return root.optString("extract", "")
            .trim()
            .takeIf { it.length >= 24 }
    }

    internal fun classifyExternalUrl(rawUrl: String, relType: String = ""): ArtistExternalLink? {
        val safeUrl = normalizeHttpsUrl(rawUrl) ?: return null
        val uri = runCatching { URI(safeUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }

        return when {
            host == "instagram.com" -> {
                val handle = segments.firstOrNull()?.takeIf {
                    it !in setOf("p", "reel", "reels", "explore", "stories", "accounts")
                } ?: return null
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.INSTAGRAM,
                    url = "https://www.instagram.com/$handle/",
                    handleOrDomain = "@$handle",
                )
            }
            host == "x.com" || host == "twitter.com" || host == "mobile.twitter.com" -> {
                val handle = segments.firstOrNull()?.takeIf {
                    it !in setOf("intent", "share", "search", "hashtag", "i")
                } ?: return null
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.X,
                    url = "https://x.com/$handle",
                    handleOrDomain = "@$handle",
                )
            }
            host == "youtube.com" || host == "music.youtube.com" || host == "m.youtube.com" -> {
                val first = segments.firstOrNull() ?: return null
                if (first in setOf("watch", "playlist", "results", "shorts")) return null
                val handleLabel = when {
                    first.startsWith("@") -> first
                    first == "c" && segments.size > 1 -> "@${segments[1]}"
                    else -> "YouTube"
                }
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.YOUTUBE,
                    url = safeUrl,
                    handleOrDomain = handleLabel,
                )
            }
            host == "open.spotify.com" && segments.firstOrNull() == "artist" -> {
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.SPOTIFY,
                    url = safeUrl,
                    handleOrDomain = "Spotify",
                )
            }
            host == "music.apple.com" -> {
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.APPLE_MUSIC,
                    url = safeUrl,
                    handleOrDomain = "Apple Music",
                )
            }
            host == "tiktok.com" -> {
                val handle = segments.firstOrNull()?.takeIf { it.startsWith("@") } ?: return null
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.TIKTOK,
                    url = "https://www.tiktok.com/$handle",
                    handleOrDomain = handle,
                )
            }
            host == "facebook.com" || host == "m.facebook.com" -> {
                val handle = segments.firstOrNull()?.takeIf {
                    it !in setOf("sharer", "share", "watch", "groups", "events")
                } ?: return null
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.FACEBOOK,
                    url = "https://www.facebook.com/$handle",
                    handleOrDomain = handle,
                )
            }
            host == "soundcloud.com" -> {
                val handle = segments.firstOrNull() ?: return null
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.SOUNDCLOUD,
                    url = "https://soundcloud.com/$handle",
                    handleOrDomain = "@$handle",
                )
            }
            host == "en.wikipedia.org" && segments.firstOrNull() == "wiki" -> {
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.WIKIPEDIA,
                    url = safeUrl,
                    handleOrDomain = "Wikipedia",
                )
            }
            relType == "official homepage" -> {
                ArtistExternalLink(
                    platform = ArtistLinkPlatform.WEBSITE,
                    url = safeUrl,
                    handleOrDomain = host,
                )
            }
            else -> null
        }
    }

    internal fun mergeExternalLinks(vararg sources: List<ArtistExternalLink>): List<ArtistExternalLink> {
        val byPlatform = LinkedHashMap<ArtistLinkPlatform, ArtistExternalLink>()
        for (source in sources) {
            for (link in source) {
                val existing = byPlatform[link.platform]
                val shouldReplace = when {
                    existing == null -> true
                    link.platform == ArtistLinkPlatform.YOUTUBE &&
                        link.handleOrDomain?.startsWith("@") == true &&
                        existing.handleOrDomain?.startsWith("@") != true -> true
                    link.platform == ArtistLinkPlatform.YOUTUBE &&
                        link.handleOrDomain?.contains("official", ignoreCase = true) == true &&
                        existing.handleOrDomain?.contains("official", ignoreCase = true) != true -> true
                    else -> false
                }
                if (shouldReplace) {
                    byPlatform[link.platform] = link
                }
            }
        }
        return byPlatform.values.sortedBy { it.platform.sortOrder }
    }

    private suspend fun searchWikidataArtistQid(okHttpClient: OkHttpClient, artistName: String): String? {
        val encoded = URLEncoder.encode(artistName, "UTF-8")
        val url =
            "https://www.wikidata.org/w/api.php?action=wbsearchentities&search=$encoded&language=en&format=json&type=item&limit=5"
        val json = executeGet(okHttpClient, url) ?: return null
        return parseWikidataSearchForMusicQid(json, artistName)
    }

    private suspend fun fetchWikipediaSummary(okHttpClient: OkHttpClient, title: String): String? {
        val encodedTitle = URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
            .replace("+", "%20")
        return executeGet(
            okHttpClient,
            "https://en.wikipedia.org/api/rest_v1/page/summary/$encodedTitle",
        )?.let(::parseWikipediaSummary)
    }

    private suspend fun executeMusicBrainzGet(client: OkHttpClient, url: String): String? {
        repeat(2) { attempt ->
            mbRateMutex.withLock {
                val elapsed = System.currentTimeMillis() - lastMbRequestMs
                if (elapsed in 0 until MB_MIN_INTERVAL_MS) {
                    delay(MB_MIN_INTERVAL_MS - elapsed)
                }
                lastMbRequestMs = System.currentTimeMillis()
            }
            val result = executeGetWithStatus(client, url)
            if (result.body != null) return result.body
            if (attempt == 0 && (result.code == 429 || result.code == 503)) {
                delay(1_200L)
            } else {
                return null
            }
        }
        return null
    }

    private fun extractClaimValue(claims: JSONObject, propertyId: String): String? {
        val array = claims.optJSONArray(propertyId) ?: return null
        var normalFallback: String? = null
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val rank = item.optString("rank")
            if (rank == "deprecated") continue
            val value = item.optJSONObject("mainsnak")
                ?.optJSONObject("datavalue")
                ?.optString("value")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: continue
            if (rank == "preferred") return value
            if (normalFallback == null) normalFallback = value
        }
        return normalFallback
    }

    private fun extractOrigin(artistJson: JSONObject): String? {
        val beginArea = artistJson.optJSONObject("begin-area")?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
        val area = artistJson.optJSONObject("area")?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
        val countryCode = artistJson.optString("country").trim().takeIf { it.length == 2 }
        return when {
            beginArea != null && area != null && !beginArea.equals(area, ignoreCase = true) -> "$beginArea, $area"
            area != null -> area
            beginArea != null -> beginArea
            else -> countryCode
        }
    }

    private fun extractActiveYears(artistJson: JSONObject): String? {
        val type = artistJson.optString("type")
        val span = artistJson.optJSONObject("life-span") ?: return null
        val begin = span.optString("begin").trim().take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
        val end = span.optString("end").trim().take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
        val ended = span.optBoolean("ended", false)
        return when {
            begin == null -> null
            type.equals("Person", ignoreCase = true) -> {
                if (ended && end != null) "$begin – $end" else "Born $begin"
            }
            ended && end != null -> "$begin – $end"
            else -> "$begin – Present"
        }
    }

    private fun extractWikidataQid(rawUrl: String): String? {
        val match = Regex("""wikidata\.org/wiki/(Q\d+)""", RegexOption.IGNORE_CASE).find(rawUrl)
        return match?.groupValues?.getOrNull(1)?.uppercase()
    }

    private fun extractWikipediaTitle(rawUrl: String): String? {
        val match = Regex("""en\.wikipedia\.org/wiki/([^?#]+)""", RegexOption.IGNORE_CASE).find(rawUrl)
        return match?.groupValues?.getOrNull(1)?.replace('_', ' ')
    }

    private fun buildWikipediaLink(title: String): ArtistExternalLink {
        val slug = title.trim().replace(' ', '_')
        return ArtistExternalLink(
            platform = ArtistLinkPlatform.WIKIPEDIA,
            url = "https://en.wikipedia.org/wiki/$slug",
            handleOrDomain = "Wikipedia",
        )
    }

    private fun normalizeHttpsUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val upgraded = if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://" + trimmed.substring(7)
        } else {
            trimmed
        }
        val uri = runCatching { URI(upgraded) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) return null
        return upgraded
    }

    private fun extractDomain(url: String): String? =
        runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()

    private fun normalizeName(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .lowercase()
            .replace(Regex("[^\\p{Alnum}]+"), " ")
            .trim()
    }

    private data class HttpGetResult(val code: Int, val body: String?)

    private fun executeGet(client: OkHttpClient, url: String): String? =
        executeGetWithStatus(client, url).body

    private fun executeGetWithStatus(client: OkHttpClient, url: String): HttpGetResult {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    HttpGetResult(response.code, null)
                } else {
                    HttpGetResult(response.code, response.body?.string())
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            HttpGetResult(0, null)
        }
    }

    private inline fun <T> runCancellable(block: () -> T): T? {
        return try {
            block()
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            null
        }
    }
}
