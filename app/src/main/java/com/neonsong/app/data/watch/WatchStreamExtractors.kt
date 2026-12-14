package com.neonsong.app.data.watch

import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.neonsong.app.data.music.potoken.BotGuardTokenGenerator
import com.neonsong.app.data.music.resolveYouTubeStreamHeaders
import com.neonsong.app.data.ytmusic.YtMusicAuthManager
import com.neonsong.app.util.cancellableRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.neonsong.app.data.music.NewPipeInitializer
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NewPipeRequest
import org.schabi.newpipe.extractor.downloader.Response as NewPipeResponse
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal object WatchRepoConfig {
    const val TAG = "YouTubeWatchRepo"
    const val YOUTUBE_ORIGIN = "https://www.youtube.com"
    const val YOUTUBE_WEB_API = "https://www.youtube.com/youtubei/v1"
    const val WEB_CLIENT_VERSION = "2.20261115.01.00"
    const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
}

internal interface WatchWebSession {
    suspend fun ensureVisitorData(): String?
    fun buildWebClientContext(authenticated: Boolean): JsonObject
    suspend fun postYouTubeWeb(
        url: String,
        bodyJson: String,
        timeoutMs: Long = 10_000L,
        authenticated: Boolean,
    ): String
}

internal class WatchClientCooldownTracker(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
    private val blockedUntilMs = ConcurrentHashMap<String, Long>()

    fun isBlocked(clientName: String): Boolean {
        val until = blockedUntilMs[clientName] ?: return false
        if (nowMs() >= until) {
            blockedUntilMs.remove(clientName, until)
            return false
        }
        return true
    }

    fun recordFailure(clientName: String) {
        if (clientName.isBlank()) return
        blockedUntilMs[clientName] = nowMs() + cooldownMs
    }

    fun reset() {
        blockedUntilMs.clear()
    }

    fun <T> partitionActive(
        clients: List<T>,
        exclude: Set<String>,
        nameOf: (T) -> String,
    ): Pair<List<T>, List<T>> {
        val candidates = clients.filterNot { nameOf(it) in exclude }
        return candidates.partition { !isBlocked(nameOf(it)) }
    }

    companion object {
        internal const val DEFAULT_COOLDOWN_MS = 10 * 60 * 1000L
    }
}

internal suspend fun okhttp3.Call.awaitResponse(): okhttp3.Response =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                if (continuation.isActive) continuation.resume(response) else response.close()
            }
        })
    }

@OptIn(UnstableApi::class)
internal class WatchStreamExtractorDelegate(
    private val http: OkHttpClient,
    private val json: Json,
    private val jsonMediaType: okhttp3.MediaType,
    private val ytAuth: YtMusicAuthManager,
    private val localLibrary: WatchLibraryLocalStore,
    private val innerTubeXBridge: WatchInnerTubeXBridge,
    private val trafficGuard: com.neonsong.app.data.music.InnerTubeTrafficGuard,
    private val tripAnonCooldown: (String) -> Unit,
    private val webSession: WatchWebSession,
) {
    private val clientCooldowns = WatchClientCooldownTracker()
    private val sponsorBlockCache = object : LinkedHashMap<String, CachedSponsorSegments>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedSponsorSegments>): Boolean = size > 512
    }
    @Volatile private var lastSuccessfulDirectClientName: String? = null

    internal fun recordClientForbidden(clientName: String?) {
        val clean = clientName?.trim()?.takeIf { it.isNotBlank() } ?: return
        clientCooldowns.recordFailure(clean)
        if (lastSuccessfulDirectClientName == clean) {
            lastSuccessfulDirectClientName = null
        }
    }

    internal fun resetClientCooldowns() {
        clientCooldowns.reset()
        lastSuccessfulDirectClientName = null
    }

    private fun isAnonRateLimited(): Boolean = trafficGuard.isRateLimited()

    private suspend fun ensureVisitorData(): String? = webSession.ensureVisitorData()

    private fun buildWebClientContext(authenticated: Boolean): JsonObject =
        webSession.buildWebClientContext(authenticated)

    private suspend fun postYouTubeWeb(
        url: String,
        bodyJson: String,
        timeoutMs: Long = 10_000L,
        authenticated: Boolean,
    ): String = webSession.postYouTubeWeb(
        url = url,
        bodyJson = bodyJson,
        timeoutMs = timeoutMs,
        authenticated = authenticated,
    )

    internal suspend fun extractVideoBundleUncached(
        cleanId: String,
        allowAuthFallback: Boolean,
        allowStreamProbe: Boolean,
        excludeClients: Set<String>,
        preferredHeight: Int?,
        preferMeteredAutoCap: Boolean,
    ): WatchStreamBundle = withContext(Dispatchers.IO) {
        coroutineScope {
            // 1. Primary ultra-fast unblocked path: direct InnerTube /player clients (ANDROID_VR, TVHTML5)
            // Always try zero-account-load anonymous clients first unless IP is currently in rate-limit cooldown.
            var lastFailureMessage: String? = null
            var sawBotOrRateLimit = isAnonRateLimited()
            var resolvedPayload: WatchInnerTubeParser.ParsedPlayerPayload? = null
            var resolvedClientName: String? = null

            if (!sawBotOrRateLimit) {
                var anon403Count = 0
                val (activeAnonClients, _) = clientCooldowns.partitionActive(DIRECT_WATCH_CLIENTS, excludeClients) { it.name }
                val orderedAnonClients = activeAnonClients.sortedByDescending { it.name == lastSuccessfulDirectClientName }
                for (client in orderedAnonClients) {
                    ensureActive()
                    val timeoutMs = if (client.isNativeMobileClient) 3_500L else 6_000L
                    val outcome = withTimeoutOrNull(timeoutMs) {
                        cancellableRunCatching {
                            fetchDirectClientPayload(cleanId, client, authenticated = false)
                        }.getOrNull()
                    } ?: run {
                        if (lastSuccessfulDirectClientName == client.name) {
                            lastSuccessfulDirectClientName = null
                        }
                        continue
                    }
                    if (outcome.isRateLimited) {
                        sawBotOrRateLimit = true
                        tripAnonCooldown("HTTP ${outcome.httpCode ?: 429} on ${client.name}")
                        break
                    }
                    if (outcome.httpCode == 403) {
                        anon403Count++
                        recordClientForbidden(client.name)
                        lastFailureMessage = "YouTube returned HTTP 403 on ${client.name}"
                        if (anon403Count >= 2) {
                            sawBotOrRateLimit = true
                            tripAnonCooldown("Repeated HTTP 403 on anonymous /player (${client.name})")
                            break
                        }
                    }
                    val attempt = outcome.payload ?: continue
                    val hasStreams = attempt.videoStreams.isNotEmpty() ||
                        attempt.audioStreams.isNotEmpty() ||
                        !attempt.hlsUrl.isNullOrBlank()
                    if (attempt.playabilityStatus == "OK" && hasStreams) {
                        val probeOutcome = if (!allowStreamProbe) {
                            ProbeOutcome.Ok
                        } else {
                            probeWatchPayloadPlayable(
                                videoId = cleanId,
                                payload = attempt,
                                clientTag = client.name,
                                preferredHeight = preferredHeight,
                                preferMeteredAutoCap = preferMeteredAutoCap,
                            )
                        }
                        if (probeOutcome is ProbeOutcome.Ok) {
                            Log.d(TAG, "resolve $cleanId via ${client.name} (anon) OK probe=$allowStreamProbe")
                            lastSuccessfulDirectClientName = client.name
                            resolvedPayload = attempt
                            resolvedClientName = client.name
                            break
                        } else if (probeOutcome is ProbeOutcome.HttpRejected && probeOutcome.code == 403) {
                            recordClientForbidden(client.name)
                        }
                    }
                    Log.d(TAG, "resolve $cleanId client=${client.name} (anon) status=${attempt.playabilityStatus}")
                    val reason = attempt.playabilityReason.orEmpty()
                    if (attempt.playabilityStatus == "LOGIN_REQUIRED" ||
                        reason.contains("confirm you", ignoreCase = true) ||
                        reason.contains("not a bot", ignoreCase = true)
                    ) {
                        sawBotOrRateLimit = true
                        tripAnonCooldown("bot-check on ${client.name}")
                        if (reason.isNotBlank()) lastFailureMessage = reason
                        break
                    }
                    if (reason.isNotBlank()) {
                        lastFailureMessage = reason
                    }
                }
            }


            // 2. If anonymous clients hit bot-check / LOGIN_REQUIRED (or IP cooldown) and user explicitly
            // opened this video while signed in, use authenticated clients (TVHTML5 -> WEB).
            // During active rate-limit/bot-check cooldown we avoid hammering multiple extra fallback tiers.
            val useAuth = allowAuthFallback && ytAuth.connection.value.isConnected
            if (resolvedPayload == null && useAuth) {
                val baseAuthClients = if (sawBotOrRateLimit || isAnonRateLimited()) {
                    listOf(WEB_AUTH_CLIENT)
                } else {
                    AUTH_FALLBACK_CLIENTS
                }
                val (activeAuth, cooledAuth) = clientCooldowns.partitionActive(baseAuthClients, excludeClients) { it.name }
                val orderedAuthClients = activeAuth + cooledAuth
                for (client in orderedAuthClients) {
                    ensureActive()
                    val timeout = if (client.supportsPoToken) 6_000L else 5_500L
                    val outcome = withTimeoutOrNull(timeout) {
                        cancellableRunCatching {
                            fetchDirectClientPayload(cleanId, client, authenticated = true)
                        }.getOrNull()
                    } ?: continue

                    if (outcome.isRateLimited) {
                        sawBotOrRateLimit = true
                        tripAnonCooldown("HTTP ${outcome.httpCode ?: 429} on auth ${client.name}")
                        lastFailureMessage = "YouTube temporarily rate-limited requests from this IP."
                        break
                    }
                    if (outcome.httpCode == 403) {
                        recordClientForbidden(client.name)
                    }
                    val attempt = outcome.payload ?: continue
                    val hasStreams = attempt.videoStreams.isNotEmpty() ||
                        attempt.audioStreams.isNotEmpty() ||
                        !attempt.hlsUrl.isNullOrBlank()
                    if (attempt.playabilityStatus == "OK" && hasStreams) {
                        val probeOutcome = if (!allowStreamProbe) {
                            ProbeOutcome.Ok
                        } else {
                            probeWatchPayloadPlayable(
                                videoId = cleanId,
                                payload = attempt,
                                clientTag = "${client.name}_AUTH",
                                preferredHeight = preferredHeight,
                                preferMeteredAutoCap = preferMeteredAutoCap,
                            )
                        }
                        if (probeOutcome is ProbeOutcome.Ok) {
                            Log.d(TAG, "resolve $cleanId via ${client.name} (auth) OK")
                            resolvedPayload = attempt
                            resolvedClientName = client.name
                            break
                        } else if (probeOutcome is ProbeOutcome.HttpRejected && probeOutcome.code == 403) {
                            recordClientForbidden(client.name)
                        }
                    }
                    Log.w(TAG, "resolve $cleanId client=${client.name} (auth) rejected status=${attempt.playabilityStatus}")
                    if (!attempt.playabilityReason.isNullOrBlank()) {
                        lastFailureMessage = attempt.playabilityReason
                    }
                }
            }

            // 3. Fallback to InnerTubeX only if not in unsigned/rate-limited state; skip NewPipe when IP is rate-limited
            // because NewPipe hits the same flagged IP with extra webpage scrapes and prolongs blocks.
            val bundle = if (resolvedPayload != null) {
                buildBundleFromPayload(
                    cleanId = cleanId,
                    payload = resolvedPayload,
                    resolvedClientName = resolvedClientName,
                )
            } else {
                if (isAnonRateLimited() && !useAuth) {
                    throw IOException(
                        lastFailureMessage
                            ?: "YouTube rate-limited this network — switch Wi-Fi/Mobile data or sign in to Watch.",
                    )
                }
                val xBundle = if ("INNERTUBEX" !in excludeClients && !clientCooldowns.isBlocked("INNERTUBEX") && !isAnonRateLimited() && !sawBotOrRateLimit) {
                    withTimeoutOrNull(8_000L) {
                        cancellableRunCatching {
                            val prelim = innerTubeXBridge.extractPlayableBundle(
                                videoId = cleanId,
                                allowAuth = useAuth,
                                visitorData = trafficGuard.getWebVisitorData(),
                                nextMeta = null,
                                sponsorSegments = emptyList(),
                                initialIsSubscribed = false,
                                initialIsInWatchLater = localLibrary.isInWatchLater(cleanId),
                            )
                            prelim?.takeIf { candidate ->
                                if (!allowStreamProbe) return@takeIf true
                                val sel = WatchPlaybackSourceSelector.selectStreamsForQuality(
                                    bundle = candidate,
                                    preferredHeight = preferredHeight,
                                    preferMeteredAutoCap = preferMeteredAutoCap,
                                )
                                val outcome = probeSelectionParallel(
                                    videoId = cleanId,
                                    selection = sel,
                                    clientTag = "INNERTUBEX",
                                )
                                if (outcome is ProbeOutcome.HttpRejected && outcome.code == 403) {
                                    recordClientForbidden("INNERTUBEX")
                                }
                                outcome is ProbeOutcome.Ok
                            }
                        }.getOrNull()
                    }
                } else {
                    null
                }
                when {
                    xBundle != null -> xBundle.copy(resolvedClientName = "INNERTUBEX")
                    !isAnonRateLimited() && !sawBotOrRateLimit && "NEWPIPE" !in excludeClients -> {
                        val npBundle = withTimeoutOrNull(8_000L) {
                            extractViaNewPipeFallback(cleanId, lastFailureMessage)
                                .copy(resolvedClientName = "NEWPIPE")
                        }
                        npBundle ?: throw IOException(
                            lastFailureMessage ?: "Video stream lookup timed out. Tap to retry.",
                        )
                    }
                    else -> throw IOException(
                        lastFailureMessage
                            ?: "YouTube blocked stream loading on this IP — switch Wi-Fi/Mobile data or retry in a few minutes.",
                    )
                }
            }

            bundle
        }
    }

    private fun buildBundleFromPayload(
        cleanId: String,
        payload: WatchInnerTubeParser.ParsedPlayerPayload,
        resolvedClientName: String?,
    ): WatchStreamBundle {
        val resolvedTitle = payload.title.takeUnless { it == "YouTube Video" }
            ?: "YouTube Video"
        val resolvedChannelName = payload.channelName.takeUnless { it == "YouTube" }
            ?: "YouTube"
        val resolvedChannelId = payload.channelId
        val channelUrl = resolvedChannelId?.let(WatchUrlAndTimeUtils::normalizeChannelUrl)
        val parsedChapters = WatchUrlAndTimeUtils.parseDescriptionTimestamps(
            payload.description,
            maxDurationMs = payload.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE,
        ).map { WatchChapter(title = it.contextTitle, startMs = it.timeMs) }
        return WatchStreamBundle(
            videoId = cleanId,
            title = resolvedTitle,
            channelName = resolvedChannelName,
            channelId = resolvedChannelId,
            channelUrl = channelUrl,
            viewCount = payload.viewCount,
            likeCount = null,
            uploadDateText = payload.uploadDateText,
            description = payload.description,
            durationMs = payload.durationMs,
            isLive = payload.isLive,
            hlsUrl = payload.hlsUrl,
            thumbnailUrl = payload.thumbnailUrl ?: "https://i.ytimg.com/vi/$cleanId/hqdefault.jpg",
            videoStreams = payload.videoStreams,
            audioStreams = payload.audioStreams,
            chapters = parsedChapters,
            initialIsSubscribed = !resolvedChannelId.isNullOrBlank() && localLibrary.isChannelFollowed(resolvedChannelId),
            initialIsInWatchLater = localLibrary.isInWatchLater(cleanId),
            resolvedClientName = resolvedClientName,
        )
    }

    private suspend fun fetchDirectClientPayload(
        videoId: String,
        client: WatchDirectClient,
        authenticated: Boolean,
    ): DirectFetchAttempt {
        val lang = Locale.getDefault().language.ifBlank { "en" }
        val country = Locale.getDefault().country.ifBlank { "IN" }
        val needsUpfrontWebConfig = !client.isNativeMobileClient && client.name != "TVHTML5"
        var playerConfig = if (needsUpfrontWebConfig) {
            withTimeoutOrNull(3_000L) {
                innerTubeXBridge.fetchPlayerConfig(videoId)
            }
        } else {
            null
        }
        val resolvedVisitor = if (client.isNativeMobileClient) {
            // Native mobile/VR clients work cleanly without firing an extra /visitor_id request on cold start.
            trafficGuard.getWebVisitorData()
        } else {
            playerConfig?.visitorData?.takeIf(String::isNotBlank)
                ?.also { trafficGuard.updateWebVisitorData(it) }
                ?: trafficGuard.getWebVisitorData()
                ?: ensureVisitorData()
        }
        val effectiveClientVersion = if (client.name == "WEB") {
            playerConfig?.clientVersion ?: client.version
        } else {
            client.version
        }
        val signatureTimestamp = if (needsUpfrontWebConfig) {
            playerConfig?.signatureTimestamp ?: runCatching {
                ensureNewPipeInitialized()
                YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
            }.getOrNull()
        } else {
            null
        }
        val mintedPoToken = if (client.supportsPoToken && !resolvedVisitor.isNullOrBlank()) {
            withTimeoutOrNull(2_500L) {
                BotGuardTokenGenerator.mintToken(
                    videoId = videoId,
                    sessionId = resolvedVisitor,
                )
            }
        } else {
            null
        }

        val body = buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put(
                        "client",
                        buildJsonObject {
                            put("clientName", client.name)
                            put("clientVersion", effectiveClientVersion)
                            put("hl", lang)
                            put("gl", country)
                            resolvedVisitor?.takeIf(String::isNotBlank)?.let { put("visitorData", it) }
                            client.osName?.let { put("osName", it) }
                            client.osVersion?.let { put("osVersion", it) }
                            client.deviceMake?.let { put("deviceMake", it) }
                            client.deviceModel?.let { put("deviceModel", it) }
                            client.androidSdkVersion?.let { put("androidSdkVersion", it) }
                        },
                    )
                    if (authenticated) {
                        ytAuth.connection.value.onBehalfOfUser?.takeIf(String::isNotBlank)?.let { delegate ->
                            put(
                                "user",
                                buildJsonObject {
                                    put("lockedSafetyMode", false)
                                    put("onBehalfOfUser", delegate)
                                },
                            )
                        }
                    }
                },
            )
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            if (signatureTimestamp != null) {
                put(
                    "playbackContext",
                    buildJsonObject {
                        put(
                            "contentPlaybackContext",
                            buildJsonObject {
                                put("signatureTimestamp", signatureTimestamp)
                            },
                        )
                    },
                )
            }
            if (mintedPoToken != null) {
                put(
                    "serviceIntegrityDimensions",
                    buildJsonObject {
                        put("poToken", mintedPoToken.sessionToken)
                    },
                )
            }
        }

        val maxAttempts = if (authenticated) 2 else 1
        var raw = ""
        var lastHttpCode: Int? = null
        for (attempt in 1..maxAttempts) {
            currentCoroutineContext().ensureActive()
            val reqBuilder = Request.Builder()
                .url("$YOUTUBE_WEB_API/player?prettyPrint=false")
                .post(body.toString().toRequestBody(jsonMediaType))
                .header("Content-Type", "application/json")
                .header("User-Agent", client.userAgent)
                .header("X-YouTube-Client-Name", client.clientIdHeader)
                .header("X-YouTube-Client-Version", effectiveClientVersion)
                .header("X-Goog-Api-Format-Version", "1")
            resolvedVisitor?.takeIf(String::isNotBlank)?.let { reqBuilder.header("X-Goog-Visitor-Id", it) }
            if (client.needsOriginReferer) {
                reqBuilder.header("Origin", YOUTUBE_ORIGIN)
                reqBuilder.header("X-Origin", YOUTUBE_ORIGIN)
                reqBuilder.header("Referer", client.referer ?: "$YOUTUBE_ORIGIN/")
            }
            if (authenticated) {
                val account = ytAuth.connection.value
                ytAuth.cookieHeaderValue(account)?.let { reqBuilder.header("Cookie", it) }
                ytAuth.authorizationHeaderValue(origin = YOUTUBE_ORIGIN, account = account)
                    ?.let { reqBuilder.header("Authorization", it) }
                val pageId = account.pageId.takeIf(String::isNotBlank)
                if (pageId != null) {
                    reqBuilder.header("X-Goog-PageId", pageId)
                    reqBuilder.header("X-Goog-AuthUser", (account.authUserIndex ?: 0).toString())
                } else {
                    account.authUserIndex?.let { reqBuilder.header("X-Goog-AuthUser", it.toString()) }
                }
            }

            var retryCookie = false
            raw = http.newBuilder()
                .callTimeout(4_500L, TimeUnit.MILLISECONDS)
                .build()
                .newCall(reqBuilder.build())
                .awaitResponse()
                .use { resp ->
                    lastHttpCode = resp.code
                    if (resp.isSuccessful) {
                        resp.body?.string().orEmpty()
                    } else if (resp.code == 429) {
                        return DirectFetchAttempt(httpCode = 429, isRateLimited = true)
                    } else {
                        if (authenticated && (resp.code == 401 || resp.code == 403) && attempt < maxAttempts) {
                            retryCookie = ytAuth.refreshCookiesFromCookieManager()
                        }
                        ""
                    }
                }
            if (raw.isNotBlank() || !retryCookie) break
        }
        if (raw.isBlank()) return DirectFetchAttempt(httpCode = lastHttpCode)

        val needsJsDeobfuscate = !client.isNativeMobileClient
        val gvsPoToken = mintedPoToken?.playerToken
        val (solvedCiphers, solvedUrls) = if (needsJsDeobfuscate) {
            preSolveStreamingPayload(
                rawJson = raw,
                videoId = videoId,
                resolvePlayerUrl = {
                    playerConfig?.playerUrl ?: withTimeoutOrNull(2_500L) {
                        innerTubeXBridge.fetchPlayerConfig(videoId)?.also { playerConfig = it }?.playerUrl
                    }
                },
                gvsPoToken = gvsPoToken,
            )
        } else {
            emptyMap<String, String>() to emptyMap()
        }

        val parsed = WatchInnerTubeParser.parsePlayerPayload(
            rawJson = raw,
            videoId = videoId,
            streamHeaders = client.streamHeaders,
            decipherSignatureCipher = if (needsJsDeobfuscate) {
                { cipher -> solvedCiphers[cipher] }
            } else {
                null
            },
            postProcessUrl = if (needsJsDeobfuscate) {
                { u -> solvedUrls[u] ?: appendPoToken(u, gvsPoToken) }
            } else {
                null
            },
        )
        return DirectFetchAttempt(payload = parsed, httpCode = lastHttpCode)
    }

    private suspend fun preSolveStreamingPayload(
        rawJson: String,
        videoId: String,
        resolvePlayerUrl: suspend () -> String?,
        gvsPoToken: String?,
    ): Pair<Map<String, String>, Map<String, String>> {
        val root = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
            ?: return emptyMap<String, String>() to emptyMap()
        val sd = root["streamingData"] as? JsonObject ?: return emptyMap<String, String>() to emptyMap()

        val rawCiphers = LinkedHashSet<String>()
        val rawUrls = LinkedHashSet<String>()
        val arrays = listOfNotNull(
            sd["formats"] as? JsonArray,
            sd["adaptiveFormats"] as? JsonArray,
        )
        for (arr in arrays) {
            for (elem in arr) {
                val obj = elem as? JsonObject ?: continue
                val cipher = (obj["signatureCipher"] as? JsonPrimitive)?.contentOrNull
                    ?: (obj["cipher"] as? JsonPrimitive)?.contentOrNull
                if (!cipher.isNullOrBlank()) {
                    rawCiphers += cipher
                } else {
                    val u = (obj["url"] as? JsonPrimitive)?.contentOrNull
                    if (!u.isNullOrBlank()) rawUrls += u
                }
            }
        }
        (sd["hlsManifestUrl"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)?.let { rawUrls += it }
        if (rawCiphers.isEmpty() && rawUrls.isEmpty()) return emptyMap<String, String>() to emptyMap()

        // Solve each unique raw `n` token ONCE instead of 20+ sequential JS runs per video,
        // trying OkHttp-backed NewPipe first and warming InnerTubeX at most once on fallback.
        val solvedNByRaw = HashMap<String, String>()
        var lazyPlayerUrlResolved = false
        var cachedPlayerUrl: String? = null
        var innerTubeXCipherWarmed = false
        var innerTubeXCipherBlocked = false

        suspend fun getInnerTubeXPlayerUrlOrNull(): String? {
            if (innerTubeXCipherBlocked) return null
            if (!lazyPlayerUrlResolved) {
                lazyPlayerUrlResolved = true
                cachedPlayerUrl = resolvePlayerUrl()
            }
            val url = cachedPlayerUrl?.takeIf(String::isNotBlank)
            if (url == null || innerTubeXBridge.isCipherFailed(url)) {
                innerTubeXCipherBlocked = true
                return null
            }
            if (!innerTubeXCipherWarmed) {
                innerTubeXCipherWarmed = true
                if (!innerTubeXBridge.warmupCipher(url)) {
                    innerTubeXCipherBlocked = true
                    return null
                }
            }
            return url
        }

        suspend fun resolveUniqueN(url: String): String {
            val rawN = extractQueryParam(url, "n") ?: return url
            solvedNByRaw[rawN]?.let { cached ->
                return replaceQueryParam(url, "n", cached)
            }
            val newPipeUrl = deobfuscateWatchUrl(videoId, url)
            val newPipeN = extractQueryParam(newPipeUrl, "n")
            if (!newPipeN.isNullOrBlank() && newPipeN != rawN) {
                solvedNByRaw[rawN] = newPipeN
                return newPipeUrl
            }
            val pUrl = getInnerTubeXPlayerUrlOrNull() ?: return newPipeUrl
            val ejsUrl = withTimeoutOrNull(1_200L) {
                innerTubeXBridge.processNParameter(pUrl, url)
            }
            val ejsN = ejsUrl?.let { extractQueryParam(it, "n") }
            if (!ejsN.isNullOrBlank() && ejsN != rawN) {
                solvedNByRaw[rawN] = ejsN
                return ejsUrl
            }
            innerTubeXCipherBlocked = true
            return newPipeUrl
        }

        return withTimeoutOrNull(6_000L) {
            val solvedCiphers = HashMap<String, String>(rawCiphers.size)
            for (cipher in rawCiphers) {
                currentCoroutineContext().ensureActive()
                val newPipeBase = decipherStreamCipherSignatureOnly(videoId, cipher)
                val baseUrl = if (!newPipeBase.isNullOrBlank()) {
                    newPipeBase
                } else {
                    val pUrl = getInnerTubeXPlayerUrlOrNull()
                    if (pUrl != null) {
                        withTimeoutOrNull(1_200L) {
                            innerTubeXBridge.decipherSignatureCipher(pUrl, cipher)
                        }?.takeIf(String::isNotBlank) ?: run {
                            innerTubeXCipherBlocked = true
                            null
                        }
                    } else {
                        null
                    }
                }
                if (!baseUrl.isNullOrBlank()) {
                    val solved = resolveUniqueN(baseUrl)
                    solvedCiphers[cipher] = appendPoToken(solved, gvsPoToken)
                }
            }

            val solvedUrls = HashMap<String, String>(rawUrls.size)
            for (rawUrl in rawUrls) {
                currentCoroutineContext().ensureActive()
                val solved = resolveUniqueN(rawUrl)
                solvedUrls[rawUrl] = appendPoToken(solved, gvsPoToken)
            }

            solvedCiphers to solvedUrls
        } ?: (emptyMap<String, String>() to emptyMap())
    }

    private fun extractQueryParam(url: String, key: String): String? =
        runCatching { url.toHttpUrlOrNull()?.queryParameter(key) }.getOrNull()

    private fun replaceQueryParam(url: String, key: String, newValue: String): String {
        val httpUrl = url.toHttpUrlOrNull() ?: return url
        return httpUrl.newBuilder().setQueryParameter(key, newValue).build().toString()
    }

    private fun appendPoToken(url: String, poToken: String?): String {
        if (poToken.isNullOrBlank() || url.isBlank()) return url
        if (url.contains("&pot=", ignoreCase = true) || url.contains("?pot=", ignoreCase = true)) {
            return url
        }
        val sep = if ('?' in url) '&' else '?'
        return "$url${sep}pot=${URLEncoder.encode(poToken, "UTF-8")}"
    }

    private sealed interface ProbeOutcome {
        data object Ok : ProbeOutcome
        data class HttpRejected(val code: Int) : ProbeOutcome
        data object Failed : ProbeOutcome
    }

    private suspend fun probeWatchPayloadPlayable(
        videoId: String,
        payload: WatchInnerTubeParser.ParsedPlayerPayload,
        clientTag: String,
        preferredHeight: Int?,
        preferMeteredAutoCap: Boolean,
    ): ProbeOutcome {
        val probeBundle = WatchStreamBundle(
            videoId = videoId,
            title = payload.title,
            channelName = payload.channelName,
            durationMs = payload.durationMs,
            isLive = payload.isLive,
            hlsUrl = payload.hlsUrl,
            videoStreams = payload.videoStreams,
            audioStreams = payload.audioStreams,
        )
        val sel = WatchPlaybackSourceSelector.selectStreamsForQuality(
            bundle = probeBundle,
            preferredHeight = preferredHeight,
            preferMeteredAutoCap = preferMeteredAutoCap,
        )
        return probeSelectionParallel(videoId, sel, clientTag)
    }

    private suspend fun probeSelectionParallel(
        videoId: String,
        selection: WatchPlaybackSelection,
        clientTag: String,
    ): ProbeOutcome = coroutineScope {
        val videoStream = selection.videoStream
        val audioStream = selection.audioStream
        val hls = selection.hlsUrl
        if (videoStream == null && !hls.isNullOrBlank()) {
            return@coroutineScope probeUrlRangePlayable(videoId, hls, emptyMap(), isHls = true, tag = "${clientTag}_HLS")
        }
        val primaryUrl = videoStream?.url ?: audioStream?.url ?: return@coroutineScope ProbeOutcome.Failed
        val primaryHeaders = videoStream?.requestHeaders ?: audioStream?.requestHeaders.orEmpty()
        val hasDistinctAudio = audioStream != null && audioStream.url != primaryUrl

        val primaryDeferred = async(Dispatchers.IO) {
            probeUrlRangePlayable(videoId, primaryUrl, primaryHeaders, isHls = false, tag = clientTag)
        }
        val audioDeferred = if (hasDistinctAudio) {
            async(Dispatchers.IO) {
                val audio = checkNotNull(audioStream)
                probeUrlRangePlayable(videoId, audio.url, audio.requestHeaders, isHls = false, tag = "${clientTag}_AUDIO")
            }
        } else null

        val primaryResult = primaryDeferred.await()
        val audioResult = audioDeferred?.await() ?: ProbeOutcome.Ok
        when {
            primaryResult is ProbeOutcome.HttpRejected -> primaryResult
            audioResult is ProbeOutcome.HttpRejected -> audioResult
            primaryResult is ProbeOutcome.Ok && audioResult is ProbeOutcome.Ok -> ProbeOutcome.Ok
            else -> ProbeOutcome.Failed
        }
    }

    private suspend fun probeUrlRangePlayable(
        videoId: String,
        url: String,
        headers: Map<String, String>,
        isHls: Boolean,
        tag: String,
    ): ProbeOutcome {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")
        if (!isHls) {
            reqBuilder.header("Range", "bytes=0-1")
        }
        resolveYouTubeStreamHeaders(url, headers).forEach { (k, v) -> reqBuilder.header(k, v) }
        return cancellableRunCatching {
            http.newBuilder()
                .connectTimeout(STREAM_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(STREAM_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .callTimeout(STREAM_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build()
                .newCall(reqBuilder.build())
                .awaitResponse()
                .use { resp ->
                    val type = resp.header("Content-Type").orEmpty().lowercase()
                    val badType = type.contains("text/html") || type.contains("application/json")
                    val hasBody = isHls || resp.body?.source()?.request(1L) == true
                    val ok = (resp.code == 200 || resp.code == 206) && !badType && hasBody
                    if (!ok) {
                        Log.w(TAG, "probe failed client=$tag videoId=$videoId code=${resp.code} type=$type")
                        ProbeOutcome.HttpRejected(resp.code)
                    } else {
                        ProbeOutcome.Ok
                    }
                }
        }.onFailure { err ->
            Log.w(TAG, "probe error client=$tag videoId=$videoId err=${err.message}")
        }.getOrDefault(ProbeOutcome.Failed)
    }

    internal suspend fun fetchNextMetadata(videoId: String): WatchInnerTubeParser.ParsedNextMetadata? {
        if (trafficGuard.getWebVisitorData().isNullOrBlank()) {
            ensureVisitorData()
        }
        val body = buildJsonObject {
            put("context", buildWebClientContext(authenticated = false))
            put("videoId", videoId)
        }
        val raw = postYouTubeWeb(
            url = "$YOUTUBE_WEB_API/next?prettyPrint=false",
            bodyJson = body.toString(),
            timeoutMs = 5_000L,
            authenticated = false,
        )
        if (raw.isBlank()) return null
        Regex(""""visitorData"\s*:\s*"([^"]+)"""").find(raw)?.groupValues?.getOrNull(1)
            ?.takeIf(String::isNotBlank)
            ?.let { trafficGuard.updateWebVisitorData(it) }
        return WatchInnerTubeParser.parseNextMetadata(raw, currentVideoId = videoId)
    }

    private fun decipherStreamCipherSignatureOnly(videoId: String, signatureCipher: String): String? {
        ensureNewPipeInitialized()
        val parsed = "https://cipher.invalid/?$signatureCipher".toHttpUrlOrNull() ?: return null
        var baseUrl = parsed.queryParameter("url") ?: return null
        val encSig = parsed.queryParameter("s")
        if (!encSig.isNullOrBlank()) {
            val sig = runCatching { YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, encSig) }.getOrNull()
                ?: return null
            val sp = parsed.queryParameter("sp") ?: "signature"
            val sep = if ('?' in baseUrl) "&" else "?"
            baseUrl = "$baseUrl$sep${URLEncoder.encode(sp, "UTF-8")}=${URLEncoder.encode(sig, "UTF-8")}"
        }
        return baseUrl
    }

    private suspend fun extractViaNewPipeFallback(
        cleanId: String,
        priorReason: String?,
    ): WatchStreamBundle = withContext(Dispatchers.IO) {
        ensureNewPipeInitialized()
        val streamInfo = try {
            runInterruptible {
                StreamInfo.getInfo(
                    ServiceList.YouTube,
                    "https://www.youtube.com/watch?v=$cleanId",
                )
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            val hint = priorReason ?: e.message ?: "Failed to load video stream."
            throw IOException(hint, e)
        }
        ensureActive()

        val rawVideos = (streamInfo.videoOnlyStreams.orEmpty() + streamInfo.videoStreams.orEmpty())
            .filter { it.isUrl && it.content.isNotBlank() }
            .map { vs ->
                val deobfuscatedUrl = deobfuscateWatchUrl(cleanId, vs.content)
                val resolvedHeight = vs.height.takeIf { it > 0 }
                    ?: Regex("""(\d{3,4})p""").find(vs.quality.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
                WatchVideoStream(
                    url = deobfuscatedUrl,
                    width = vs.width.takeIf { it > 0 },
                    height = resolvedHeight,
                    fps = vs.fps.takeIf { it > 0 } ?: 30,
                    bitrate = vs.bitrate.coerceAtLeast(0),
                    mimeType = vs.format?.mimeType,
                    codecs = vs.codec,
                    isVideoOnly = vs.isVideoOnly(),
                    requestHeaders = resolveYouTubeStreamHeaders(deobfuscatedUrl),
                )
            }

        val rawAudio = streamInfo.audioStreams.orEmpty()
            .filter { it.isUrl && it.content.isNotBlank() }
            .map { audio ->
                val deobfuscatedUrl = deobfuscateWatchUrl(cleanId, audio.content)
                val mime = audio.format?.mimeType ?: "audio/mp4"
                val isOpus = mime.contains("webm", ignoreCase = true) ||
                    audio.codec.orEmpty().contains("opus", ignoreCase = true)
                val trackName = audio.audioTrackName?.trim()?.takeIf(String::isNotBlank)
                WatchAudioStream(
                    url = deobfuscatedUrl,
                    mimeType = mime,
                    bitrate = audio.averageBitrate.takeIf { it > 0 } ?: audio.bitrate.coerceAtLeast(0),
                    isOpus = isOpus,
                    trackId = audio.audioTrackId?.trim()?.takeIf(String::isNotBlank),
                    trackName = trackName,
                    localeTag = audio.audioLocale?.toLanguageTag()?.takeIf(String::isNotBlank),
                    trackKind = mapAudioTrackKind(audio.audioTrackType, trackName),
                    requestHeaders = resolveYouTubeStreamHeaders(deobfuscatedUrl),
                )
            }

        val chapters = streamInfo.streamSegments.orEmpty().mapNotNull { seg ->
            val title = seg.title?.trim()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            WatchChapter(
                title = title,
                startMs = seg.startTimeSeconds.coerceAtLeast(0) * 1000L,
                thumbnailUrl = seg.previewUrl,
            )
        }.sortedBy { it.startMs }

        val related = streamInfo.relatedItems.orEmpty()
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { toWatchVideoItem(it) }
            .distinctBy { it.videoId }
            .take(24)

        val rawDesc = streamInfo.description?.let { desc ->
            if (desc.type == Description.HTML) WatchInnerTubeParser.cleanHtmlDescription(desc.content.orEmpty())
            else desc.content.orEmpty()
        }.orEmpty()

        val subText = streamInfo.uploaderSubscriberCount.takeIf { it > 0L }?.let { subs ->
            WatchUrlAndTimeUtils.formatViewCount(subs)?.replace("views", "subscribers")
        }

        val extractedChannelId = WatchUrlAndTimeUtils.extractChannelIdFromUrl(streamInfo.uploaderUrl)
        val isLive = streamInfo.streamType == StreamType.LIVE_STREAM

        val resolvedTitle = streamInfo.name?.trim()?.takeIf { it.isNotBlank() && it != "YouTube Video" }
            ?: "YouTube Video"
        val resolvedChannelName = streamInfo.uploaderName?.trim()?.takeIf { it.isNotBlank() && it != "YouTube" }
            ?: "YouTube"
        val resolvedChannelId = extractedChannelId

        WatchStreamBundle(
            videoId = cleanId,
            title = resolvedTitle,
            channelName = resolvedChannelName,
            channelId = resolvedChannelId,
            channelUrl = streamInfo.uploaderUrl ?: resolvedChannelId?.let(WatchUrlAndTimeUtils::normalizeChannelUrl),
            channelAvatarUrl = streamInfo.uploaderAvatars.lastOrNull()?.url,
            subscriberCountText = subText,
            viewCount = streamInfo.viewCount.takeIf { it >= 0L },
            likeCount = streamInfo.likeCount.takeIf { it >= 0L },
            uploadDateText = WatchUrlAndTimeUtils.formatUploadDateText(streamInfo.textualUploadDate),
            description = rawDesc,
            durationMs = streamInfo.duration.coerceAtLeast(0L) * 1000L,
            isLive = isLive,
            hlsUrl = streamInfo.hlsUrl?.takeIf(String::isNotBlank),
            thumbnailUrl = streamInfo.thumbnails.lastOrNull()?.url
                ?: "https://i.ytimg.com/vi/$cleanId/hqdefault.jpg",
            videoStreams = rawVideos,
            audioStreams = rawAudio,
            chapters = chapters,
            relatedVideos = related,
            initialIsSubscribed = !resolvedChannelId.isNullOrBlank() && localLibrary.isChannelFollowed(resolvedChannelId),
            initialIsInWatchLater = localLibrary.isInWatchLater(cleanId),
        )
    }

    private fun deobfuscateWatchUrl(videoId: String, rawUrl: String): String =
        runCatching {
            YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, rawUrl)
        }.getOrDefault(rawUrl)

    private fun mapAudioTrackKind(
        trackType: AudioTrackType?,
        trackName: String?,
    ): WatchAudioTrackKind {
        return when (trackType) {
            AudioTrackType.ORIGINAL -> WatchAudioTrackKind.ORIGINAL
            AudioTrackType.DUBBED -> WatchAudioTrackKind.DUBBED
            AudioTrackType.DESCRIPTIVE -> WatchAudioTrackKind.DESCRIPTIVE
            AudioTrackType.SECONDARY -> WatchAudioTrackKind.SECONDARY
            null -> {
                val lower = trackName.orEmpty().lowercase()
                when {
                    lower.contains("dubbed") || lower.contains("translated") -> WatchAudioTrackKind.DUBBED
                    lower.contains("descriptive") -> WatchAudioTrackKind.DESCRIPTIVE
                    lower.contains("original") -> WatchAudioTrackKind.ORIGINAL
                    else -> WatchAudioTrackKind.UNKNOWN
                }
            }
        }
    }

    internal suspend fun fetchSponsorBlockSegments(videoId: String): List<SponsorSegment> {
        val now = System.currentTimeMillis()
        synchronized(sponsorBlockCache) {
            sponsorBlockCache[videoId]?.let { cached ->
                if (now < cached.expiresAtMs) return cached.segments
            }
        }
        val url = "https://sponsor.ajay.app/api/skipSegments?videoID=${URLEncoder.encode(videoId, "UTF-8")}" +
            "&categories=%5B%22sponsor%22%2C%22selfpromo%22%2C%22interaction%22%2C%22outro%22%5D"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "NeonSong/1.0")
            .build()
        val callClient = http.newBuilder()
            .callTimeout(3_000L, TimeUnit.MILLISECONDS)
            .build()
        callClient.newCall(req).awaitResponse().use { resp ->
            val segments = if (resp.isSuccessful) {
                WatchPlaybackSourceSelector.parseSponsorBlockSegments(resp.body?.string())
            } else null
            // Cache genuine 404/empty misses (12h) and hits (6h); leave 429/5xx uncached for retry.
            when {
                segments != null -> synchronized(sponsorBlockCache) {
                    val ttl = if (segments.isEmpty()) SPONSOR_MISS_TTL_MS else SPONSOR_HIT_TTL_MS
                    sponsorBlockCache[videoId] = CachedSponsorSegments(System.currentTimeMillis() + ttl, segments)
                }
                resp.code == 404 -> synchronized(sponsorBlockCache) {
                    sponsorBlockCache[videoId] = CachedSponsorSegments(System.currentTimeMillis() + SPONSOR_MISS_TTL_MS, emptyList())
                }
            }
            return segments.orEmpty()
        }
    }

    private data class CachedSponsorSegments(
        val expiresAtMs: Long,
        val segments: List<SponsorSegment>,
    )

    internal fun ensureNewPipeInitialized() {
        NewPipeInitializer.ensureInitialized(downloaderFactory = { WatchNewPipeDownloader(http) })
    }

    private class WatchNewPipeDownloader(
        baseHttp: OkHttpClient,
    ) : Downloader() {
        private val http = baseHttp.newBuilder()
            .callTimeout(6_000L, TimeUnit.MILLISECONDS)
            .build()

        override fun execute(request: NewPipeRequest): NewPipeResponse {
            val method = request.httpMethod().uppercase()
            val data = request.dataToSend()
            com.neonsong.app.data.music.NewPipeVisitorIdCache
                .getIfPresent(request.url(), method, data)
                ?.let { cached ->
                    return NewPipeResponse(200, "OK", cached.headers, cached.body, cached.latestUrl)
                }
            val builder = Request.Builder().url(request.url())
            request.headers().forEach { (key, values) ->
                values.forEach { value -> builder.addHeader(key, value) }
            }
            if (!request.headers().keys.any { it.equals("User-Agent", ignoreCase = true) }) {
                builder.header("User-Agent", WEB_USER_AGENT)
            }
            when (method) {
                "POST" -> builder.post((data ?: ByteArray(0)).toRequestBody(null))
                "HEAD" -> builder.head()
                else -> builder.get()
            }
            http.newCall(builder.build()).execute().use { response ->
                val headersMap = response.headers.toMultimap()
                val bodyStr = response.body?.string().orEmpty()
                val latestUrl = response.request.url.toString()
                com.neonsong.app.data.music.NewPipeVisitorIdCache.putIfValid(
                    url = request.url(),
                    method = method,
                    data = data,
                    code = response.code,
                    headers = headersMap,
                    body = bodyStr,
                    latestUrl = latestUrl,
                )
                return NewPipeResponse(
                    response.code,
                    response.message,
                    headersMap,
                    bodyStr,
                    latestUrl,
                )
            }
        }
    }

    private data class DirectFetchAttempt(
        val payload: WatchInnerTubeParser.ParsedPlayerPayload? = null,
        val httpCode: Int? = null,
        val isRateLimited: Boolean = false,
    )

    private data class WatchDirectClient(
        val name: String,
        val version: String,
        val userAgent: String,
        val clientIdHeader: String,
        val isNativeMobileClient: Boolean,
        val needsOriginReferer: Boolean = false,
        val referer: String? = null,
        val supportsPoToken: Boolean = false,
        val osName: String? = null,
        val osVersion: String? = null,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val androidSdkVersion: String? = null,
    ) {
        // Keep X-YouTube-Client-* strictly on /youtubei/v1/ API calls; googlevideo.com CDN requests
        // only receive User-Agent (+ Origin/Referer for web clients).
        val streamHeaders: Map<String, String> = buildMap {
            put("User-Agent", userAgent)
            if (needsOriginReferer) {
                put("Origin", YOUTUBE_ORIGIN)
                put("Referer", referer ?: "$YOUTUBE_ORIGIN/")
            }
        }
    }

    companion object {
        private const val TAG = WatchRepoConfig.TAG
        private const val YOUTUBE_ORIGIN = WatchRepoConfig.YOUTUBE_ORIGIN
        private const val YOUTUBE_WEB_API = WatchRepoConfig.YOUTUBE_WEB_API
        private const val WEB_CLIENT_VERSION = WatchRepoConfig.WEB_CLIENT_VERSION
        private const val STREAM_PROBE_TIMEOUT_MS = 2_200L
        private const val SPONSOR_HIT_TTL_MS = 6L * 60 * 60_000L
        private const val SPONSOR_MISS_TTL_MS = 12L * 60 * 60_000L
        private const val WEB_USER_AGENT = WatchRepoConfig.WEB_USER_AGENT
        private val TVHTML5_CLIENT = WatchDirectClient(
            name = "TVHTML5",
            version = "7.20261115.08.00",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
            clientIdHeader = "7",
            isNativeMobileClient = false,
            needsOriginReferer = true,
            referer = "$YOUTUBE_ORIGIN/tv",
            supportsPoToken = false,
        )
        private val WEB_AUTH_CLIENT = WatchDirectClient(
            name = "WEB",
            version = WEB_CLIENT_VERSION,
            userAgent = WEB_USER_AGENT,
            clientIdHeader = "1",
            isNativeMobileClient = false,
            needsOriginReferer = true,
            referer = "$YOUTUBE_ORIGIN/",
            supportsPoToken = true,
        )
        private val AUTH_FALLBACK_CLIENTS = listOf(
            TVHTML5_CLIENT,
            WEB_AUTH_CLIENT,
        )
        private val DIRECT_WATCH_CLIENTS = listOf(
            WatchDirectClient(
                name = "ANDROID_VR",
                version = "1.65.10",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                clientIdHeader = "28",
                isNativeMobileClient = true,
                osName = "Android",
                osVersion = "12",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                androidSdkVersion = "32",
            ),
            WatchDirectClient(
                name = "VISIONOS",
                version = "0.1",
                userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
                clientIdHeader = "101",
                isNativeMobileClient = true,
                osName = "visionOS",
                osVersion = "1.3.21O771",
                deviceMake = "Apple",
                deviceModel = "RealityDevice14,1",
            ),
            TVHTML5_CLIENT,
        )
    }
}

internal fun toWatchVideoItem(
    item: StreamInfoItem,
    fallbackChannel: String = "YouTube",
    forceShort: Boolean = false,
): WatchVideoItem? {
    val relId = WatchUrlAndTimeUtils.parseYouTubeVideoLink(item.url)?.videoId
        ?: return null
    val durationSec = item.duration.takeIf { it > 0L }?.toInt()
    return WatchVideoItem(
        videoId = relId,
        title = item.name?.trim().orEmpty().ifBlank { return null },
        channelName = item.uploaderName?.trim().orEmpty().ifBlank { fallbackChannel },
        channelId = WatchUrlAndTimeUtils.extractChannelIdFromUrl(item.uploaderUrl),
        channelAvatarUrl = item.uploaderAvatars.lastOrNull()?.url,
        isVerifiedChannel = item.isUploaderVerified,
        thumbnailUrl = item.thumbnails.lastOrNull()?.url
            ?: "https://i.ytimg.com/vi/$relId/hqdefault.jpg",
        durationSeconds = durationSec,
        durationText = durationSec?.let { WatchUrlAndTimeUtils.formatDurationMs(it * 1000L) },
        viewCountText = WatchUrlAndTimeUtils.formatViewCount(item.viewCount),
        publishedTimeText = WatchUrlAndTimeUtils.formatUploadDateText(item.textualUploadDate),
        isLive = item.streamType == StreamType.LIVE_STREAM || item.streamType == StreamType.POST_LIVE_STREAM,
        isShort = forceShort || item.isShortFormContent,
    )
}

/** One immutable stream selection and its optional metadata, shared by this cache generation. */
internal class PlayableWatchBundle(
    private val streams: WatchStreamBundle,
    private val requests: WatchMetadataRequests,
    private val locallySaved: () -> Boolean,
    private val locallyFollowed: (String) -> Boolean,
) {
    val current: WatchStreamBundle get() = requests.current.merge(streams).let { bundle ->
        bundle.copy(initialIsInWatchLater = locallySaved(),
            initialIsSubscribed = bundle.initialIsSubscribed || bundle.channelId?.let(locallyFollowed) == true)
    }

    suspend fun enrich(onUpdate: (WatchMetadata) -> Unit) = requests.enrich(onUpdate)
}

internal class WatchMetadataRequests(
    scope: CoroutineScope,
    next: suspend () -> WatchInnerTubeParser.ParsedNextMetadata?,
    sponsors: suspend () -> List<SponsorSegment>,
) {
    private val metadata = MutableStateFlow(WatchMetadata())
    private val nextJob by lazy {
        scope.async {
            cancellableRunCatching { next() }.getOrNull()?.let { page -> metadata.update { it.copy(next = page) } }
        }
    }
    private val sponsorJob by lazy {
        scope.async {
            cancellableRunCatching { sponsors() }.getOrNull()?.let { segments -> metadata.update { it.copy(segments = segments) } }
        }
    }

    val current: WatchMetadata get() = metadata.value

    fun start() {
        nextJob.start()
        sponsorJob.start()
    }

    fun cancel() {
        nextJob.cancel()
        sponsorJob.cancel()
    }

    suspend fun enrich(onUpdate: (WatchMetadata) -> Unit) = coroutineScope {
        launch { nextJob.await(); onUpdate(metadata.value) }
        launch { sponsorJob.await(); onUpdate(metadata.value) }
        Unit
    }
}

internal data class WatchMetadata(
    val next: WatchInnerTubeParser.ParsedNextMetadata? = null,
    val segments: List<SponsorSegment> = emptyList(),
) {
    fun merge(bundle: WatchStreamBundle): WatchStreamBundle {
        val channelId = bundle.channelId ?: next?.channelId
        return bundle.copy(
            title = if (bundle.title == "YouTube Video") next?.videoTitle ?: bundle.title else bundle.title,
            channelName = if (bundle.channelName == "YouTube") next?.channelName ?: bundle.channelName else bundle.channelName,
            channelId = channelId,
            channelUrl = bundle.channelUrl ?: channelId?.let(WatchUrlAndTimeUtils::normalizeChannelUrl),
            channelAvatarUrl = bundle.channelAvatarUrl ?: next?.channelAvatarUrl,
            subscriberCountText = bundle.subscriberCountText ?: next?.subscriberCountText,
            uploadDateText = bundle.uploadDateText ?: next?.uploadDateText,
            chapters = (next?.chapters.orEmpty() + bundle.chapters).distinctBy { it.startMs }.sortedBy { it.startMs },
            relatedVideos = (bundle.relatedVideos + next?.relatedVideos.orEmpty()).distinctBy { it.videoId },
            sponsorSegments = (bundle.sponsorSegments + segments).distinct(),
        )
    }
}
