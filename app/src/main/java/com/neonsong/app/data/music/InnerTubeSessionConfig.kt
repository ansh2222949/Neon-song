package com.neonsong.app.data.music

import com.neonsong.app.data.local.AppLanguage
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.local.appLocale
import java.util.Locale
import com.neonsong.app.data.ytmusic.YtMusicAuthManager
import com.neonsong.app.data.ytmusic.YtConnection
import com.neonsong.app.util.cancellableRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resumeWithException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.random.Random

internal data class WebConfig(val apiKey: String, val clientVersion: String, val visitorData: String?) {
    // Only send the key advertised by the web session.
    val query: String get() = if (apiKey.matches(WEB_KEY)) "key=$apiKey&prettyPrint=false" else "prettyPrint=false"

    private companion object { val WEB_KEY = Regex("[A-Za-z0-9_-]{1,128}") }
}


internal data class PlayerClient(
    val name: String,
    val version: String,
    val userAgent: String,
    val osName: String? = null,
    val osVersion: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val androidSdkVersion: String? = null,
) {
    val key = "$name@$version"
    /** Web clients must present a signatureTimestamp in the player
     *  request; app/TV clients resolve fine without one. */
    val needsSignatureTimestamp: Boolean
        get() = name == "WEB_REMIX" || name == "WEB_EMBEDDED_PLAYER" || name == "MWEB"
    val needsPoToken: Boolean
        get() = name == "WEB_REMIX" || name == "WEB_EMBEDDED_PLAYER" || name == "MWEB" || name == "ANDROID_MUSIC" || name == "ANDROID"
    val origin = if (name == "WEB_REMIX") InnerTubeConfig.YOUTUBE_MUSIC_ORIGIN else InnerTubeConfig.YOUTUBE_ORIGIN
    val referer = when (name) {
        "WEB_REMIX" -> "${InnerTubeConfig.YOUTUBE_MUSIC_ORIGIN}/"
        "TVHTML5", "TVHTML5_SIMPLY_EMBEDDED_PLAYER" -> "${InnerTubeConfig.YOUTUBE_ORIGIN}/tv"
        "WEB_EMBEDDED_PLAYER" -> "${InnerTubeConfig.YOUTUBE_ORIGIN}/embed"
        else -> "${InnerTubeConfig.YOUTUBE_ORIGIN}/"
    }
    val streamRequestHeaders = buildMap {
        put("User-Agent", userAgent)
        if (name == "WEB_REMIX" || name == "TVHTML5" || name == "TVHTML5_SIMPLY_EMBEDDED_PLAYER" || name == "WEB_EMBEDDED_PLAYER" || name == "MWEB") {
            put("Origin", origin)
            put("Referer", referer)
        }
    }
}

internal object InnerTubeConfig {
    val UNSUPPORTED_YT_REGIONS = setOf("CN", "RU", "IR", "KP", "CU", "SY", "BY")
    val GERMAN_COUNTRIES = setOf("DE", "AT", "CH")
    val FRENCH_COUNTRIES = setOf("FR", "BE", "CH", "CA")
    val ARABIC_COUNTRIES = setOf("SA", "EG", "AE", "IQ", "MA", "DZ", "SD", "YE", "SY", "TN", "JO", "LY", "LB", "OM", "KW", "QA", "BH")
    val ENGLISH_COUNTRIES = setOf("US", "GB", "CA", "AU", "NZ", "IE", "ZA")
    val LATIN_AMERICA_OR_SPAIN = setOf("ES", "MX", "AR", "CO", "CL", "PE", "VE", "EC", "GT", "CU", "BO", "DO", "HN", "PY", "SV", "NI", "CR", "PR", "PA", "UY")
    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    val CLIENT_IDS = mapOf(
        "WEB" to "1",
        "WEB_REMIX" to "67",
        "IOS" to "5",
        "IOS_MUSIC" to "26",
        "IOS_CREATOR" to "15",
        "ANDROID" to "3",
        "ANDROID_MUSIC" to "21",
        "ANDROID_VR" to "28",
        "ANDROID_TESTSUITE" to "30",
        "ANDROID_CREATOR" to "14",
        "TVHTML5" to "7",
        "TVHTML5_SIMPLY_EMBEDDED_PLAYER" to "85",
        "VISIONOS" to "101",
        "WEB_EMBEDDED_PLAYER" to "56",
        "MWEB" to "2",
    )
    const val YOUTUBE_MUSIC_ORIGIN = "https://music.youtube.com"
    const val YOUTUBE_ORIGIN = "https://www.youtube.com"
    const val MUSIC_API = "https://music.youtube.com/youtubei/v1"
    const val YOUTUBE_API = "https://www.youtube.com/youtubei/v1"
    const val CONFIG_REQUEST_TIMEOUT_MS = 4_000L
    const val REQUEST_RETRY_BASE_DELAY_MS = 250L
    const val REQUEST_RETRY_JITTER_MS = 180L
    const val MUSIC_RATE_LIMIT_COOLDOWN_MS = 3 * 60 * 1000L
    const val NEWPIPE_SOURCE = "NEWPIPE"
    const val ANONYMOUS_AUTH_SCOPE = "anonymous"
    const val STREAM_LOG_TAG = "NeonSongStream"
    const val PLAYLIST_LOG_TAG = "NeonSongPlaylist"
    const val WEB_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    const val FALLBACK_WEB_VERSION = "1.20261115.01.00"
    const val YOUTUBE_WEB_VERSION = "2.20261115.01.00"
    val DIRECT_FAST_CLIENT_ORDER = listOf("VISIONOS", "ANDROID_VR", "TVHTML5")
    val PLAYER_CLIENTS = listOf(
        PlayerClient(
            name = "ANDROID_VR",
            version = "1.65.10",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            osName = "Android",
            osVersion = "12",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            androidSdkVersion = "32",
        ),
        PlayerClient(
            name = "VISIONOS",
            version = "0.1",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
            osName = "visionOS",
            osVersion = "1.3.21O771",
            deviceMake = "Apple",
            deviceModel = "RealityDevice14,1",
        ),
        PlayerClient(
            name = "TVHTML5",
            version = "7.20261115.08.00",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
        ),
        PlayerClient(
            name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            version = "2.0",
            userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/4.0 Chrome/76.0.3809.146 TV Safari/537.36",
        ),
        PlayerClient(
            name = "ANDROID_TESTSUITE",
            version = "1.9",
            userAgent = "com.google.android.youtube/1.9 (Linux; U; Android 12) gzip",
            osName = "Android",
            osVersion = "12",
        ),
        PlayerClient(
            name = "IOS_MUSIC",
            version = "7.27.0",
            userAgent = "com.google.ios.youtubemusic/7.27.0 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)",
            osName = "iOS",
            osVersion = "17.5.1.21F90",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
        ),
        PlayerClient(
            name = "ANDROID_MUSIC",
            version = "7.27.52",
            userAgent = "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 14; en_US; Pixel 8; Build/UD1A.230803.041) gzip",
            osName = "Android",
            osVersion = "14",
            deviceMake = "Google",
            deviceModel = "Pixel 8",
            androidSdkVersion = "34",
        ),
        PlayerClient(
            name = "IOS",
            version = "21.26.4",
            userAgent = "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2;)",
            osName = "iPhone",
            osVersion = "18.3.2.22D82",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
        ),
        PlayerClient(
            name = "ANDROID",
            version = "21.26.364",
            userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
            osName = "Android",
            osVersion = "11",
        ),
        PlayerClient(
            name = "ANDROID_CREATOR",
            version = "24.32.100",
            userAgent = "com.google.android.apps.youtube.creator/24.32.100 (Linux; U; Android 13; en_US) gzip",
            osName = "Android",
            osVersion = "13",
        ),
        PlayerClient(
            name = "IOS_CREATOR",
            version = "24.32.100",
            userAgent = "com.google.ios.creator/24.32.100 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)",
            osName = "iOS",
            osVersion = "17.5.1.21F90",
        ),
        PlayerClient(
            name = "WEB_REMIX",
            version = FALLBACK_WEB_VERSION,
            userAgent = WEB_USER_AGENT,
        ),
        PlayerClient(
            name = "WEB_EMBEDDED_PLAYER",
            version = FALLBACK_WEB_VERSION,
            userAgent = WEB_USER_AGENT,
        ),
        PlayerClient(
            name = "MWEB",
            version = "2.20261115.05.00",
            userAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1",
        ),
    )
}

internal suspend fun okhttp3.Call.readInnerTubeResponseBody(): Pair<Int, String> =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, error: IOException) {
                continuation.resumeWithException(error)
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val result = runCatching {
                    response.use { it.code to it.body?.string().orEmpty() }
                }
                continuation.resumeWith(result)
            }
        })
    }

internal class InnerTubeSessionConfig(
    private val http: OkHttpClient,
    private val json: Json,
    private val ytAuth: YtMusicAuthManager,
    private val settingsPreferences: SettingsPreferences,
    private val trafficGuard: InnerTubeTrafficGuard,
) {
    private val configMutex = Mutex()
    @Volatile private var cachedAuthScopeKey: Pair<Long, String>? = null
    @Volatile private var cachedAuthScopeValue: String = ANONYMOUS_AUTH_SCOPE
    @Volatile private var webConfig: WebConfig? = null
    @Volatile private var webConfigRetryAfterMs: Long = 0L

    internal fun resetSession() {
        webConfig = null
        webConfigRetryAfterMs = 0L
    }

    internal fun currentVisitorData(): String? = webConfig?.visitorData

    internal fun isMusicRateLimited(): Boolean = trafficGuard.isRateLimited()

    internal fun isBackgroundPrefetchPaused(): Boolean = !trafficGuard.shouldAllowLowPriorityWork()

    internal suspend fun preWarmPlayback() {
        cancellableRunCatching { getWebConfig() }
        cancellableRunCatching { ensureWebVisitorData() }
    }

    internal fun accountCacheKey(): String {
        val conn = ytAuth.connection.value
        return if (!conn.isConnected) {
            ANONYMOUS_AUTH_SCOPE
        } else {
            "${conn.accountName}|${conn.connectedAtMillis}|${conn.onBehalfOfUser.orEmpty()}|${conn.authUserIndex ?: -1}|${conn.pageId}"
        }
    }

    internal fun playbackAuthScope(): String {
        val connection = ytAuth.connection.value
        if (!connection.isConnected) return ANONYMOUS_AUTH_SCOPE
        val cookie = ytAuth.cookieHeaderValue().orEmpty()
        val key = connection.connectedAtMillis to cookie
        if (cachedAuthScopeKey == key) return cachedAuthScopeValue
        val digest = if (cookie.isNotEmpty()) {
            MessageDigest.getInstance("SHA-256")
                .digest(cookie.toByteArray())
                .take(8)
                .joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') }
        } else {
            "none"
        }
        val scope = "account:${connection.connectedAtMillis}:$digest"
        cachedAuthScopeKey = key
        cachedAuthScopeValue = scope
        return scope
    }

    internal suspend fun ensureWebVisitorData(): String? {
        trafficGuard.getWebVisitorData()?.let { return it }
        if (isMusicRateLimited()) return null
        val body = buildJsonObject {
            put("context", context("WEB", YOUTUBE_WEB_VERSION, visitorData = null, authenticated = false))
        }
        val root = cancellableRunCatching {
            post(
                url = "$YOUTUBE_API/visitor_id?prettyPrint=false",
                body = body,
                clientName = "WEB",
                clientVersion = YOUTUBE_WEB_VERSION,
                userAgent = WEB_USER_AGENT,
                origin = YOUTUBE_ORIGIN,
                referer = "$YOUTUBE_ORIGIN/",
                maxAttempts = 1,
                callTimeoutMs = CONFIG_REQUEST_TIMEOUT_MS,
            )
        }.getOrNull() ?: return null
        val vd = root.string("visitorData")?.takeIf { it.isNotBlank() }
            ?: root.obj("responseContext")?.string("visitorData")?.takeIf { it.isNotBlank() }
        vd?.let { trafficGuard.updateWebVisitorData(it) }
        return vd
    }

    internal suspend fun getWebConfig(): WebConfig {
        webConfig?.let { return it }
        if (isMusicRateLimited()) {
            return WebConfig("", FALLBACK_WEB_VERSION, null)
        }
        val now = System.currentTimeMillis()
        if (now < webConfigRetryAfterMs) {
            return WebConfig("", FALLBACK_WEB_VERSION, null)
        }
        return configMutex.withLock {
            webConfig?.let { return@withLock it }
            if (isMusicRateLimited()) {
                return@withLock WebConfig("", FALLBACK_WEB_VERSION, null)
            }
            val currentNow = System.currentTimeMillis()
            if (currentNow < webConfigRetryAfterMs) {
                return@withLock WebConfig("", FALLBACK_WEB_VERSION, null)
            }
            val fetched = cancellableRunCatching { fetchWebConfig() }.getOrNull()
            if (fetched != null) {
                webConfig = fetched
                webConfigRetryAfterMs = 0L
                trafficGuard.updateMusicVisitorData(fetched.visitorData)
                fetched
            } else {
                // Retry after a short cooldown instead of pinning fallback config forever.
                webConfigRetryAfterMs = System.currentTimeMillis() + 30_000L
                WebConfig("", FALLBACK_WEB_VERSION, null)
            }
        }
    }

    private suspend fun fetchWebConfig(): WebConfig {
        val request = Request.Builder()
            .url("$YOUTUBE_MUSIC_ORIGIN/")
            .header("User-Agent", WEB_USER_AGENT)
            .header("Cookie", "SOCS=CAESEwgDEgk2ODE4NDk5NzAaAmVuIAEaBgiA_LyaBg; CONSENT=YES+cb.20210328-17-p0.en+FX+999")
            .build()
        val call = http.newCall(request).apply {
            timeout().timeout(CONFIG_REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
        val (status, html) = call.readResponseBody()
        if (status == 429) {
            trafficGuard.recordRateLimit("InnerTubeMusicApi", "HTTP 429 on fetchWebConfig", MUSIC_RATE_LIMIT_COOLDOWN_MS)
            throw InnerTubeMusicApi.InnerTubeHttpException(429)
        }
        if (status !in 200..299) throw IOException("YouTube Music config HTTP $status")
        val parsed = WebConfig(
            apiKey = findConfig(html, "INNERTUBE_API_KEY").orEmpty(),
            clientVersion = findConfig(html, "INNERTUBE_CONTEXT_CLIENT_VERSION") ?: FALLBACK_WEB_VERSION,
            visitorData = findConfig(html, "VISITOR_DATA"),
        )
        trafficGuard.updateMusicVisitorData(parsed.visitorData)
        return parsed
    }

    private fun findConfig(html: String, key: String): String? {
        if (html.isBlank()) return null
        val escaped = Regex("\\\"$key\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"")
            .find(html)?.groupValues?.getOrNull(1)
        return escaped
            ?.replace("\\u003d", "=")
            ?.replace("\\x3d", "=")
            ?.replace("\\/", "/")
    }

    internal suspend fun post(
        url: String,
        body: JsonObject,
        clientName: String,
        clientVersion: String,
        userAgent: String,
        authenticated: Boolean = false,
        origin: String = YOUTUBE_MUSIC_ORIGIN,
        referer: String = "$YOUTUBE_MUSIC_ORIGIN/",
        visitorData: String? = null,
        maxAttempts: Int = 2,
        callTimeoutMs: Long? = null,
        authenticatedAccount: YtConnection? = null,
        loginCandidate: YtConnection? = null,
    ): JsonObject {
        // Only the identity check can use a session that is not the active account.
        if (loginCandidate != null) {
            require(authenticated && authenticatedAccount == null &&
                url.substringBefore('?') == "$MUSIC_API/account/account_menu")
        }
        fun buildRequest(): Request {
            val sanitizedBody = if (!authenticated && body["context"]?.jsonObject?.contains("user") == true) {
                val origContext = body["context"]?.jsonObject
                if (origContext != null) {
                    val cleanContext = JsonObject(origContext.filterKeys { it != "user" })
                    JsonObject(body.toMutableMap().apply { put("context", cleanContext) })
                } else body
            } else body

            val builder = Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("User-Agent", userAgent)
                .header("Origin", origin)
                .header("X-Origin", origin)
                .header("Referer", referer)
                .header("X-Goog-Api-Format-Version", "1")
                .header("X-YouTube-Client-Name", CLIENT_IDS[clientName] ?: clientName)
                .header("X-YouTube-Client-Version", clientVersion)
                .apply {
                    val (hl, gl) = getEffectiveHlGl()
                    header("Accept-Language", "$hl-$gl,$hl;q=0.9,en;q=0.8")
                }

            if (!visitorData.isNullOrBlank()) {
                builder.header("X-Goog-Visitor-Id", visitorData)
            }

            // Account-authenticated surface: cookies + per-request SAPISIDHASH.
            // Only applied when explicitly requested AND a connection exists —
            // anonymous endpoints must stay cookie-free so playback never
            // depends on login state.
            if (authenticated) {
                val account = loginCandidate ?: authenticatedAccount ?: ytAuth.connection.value
                if (authenticatedAccount != null && ytAuth.connection.value != account) {
                    throw kotlinx.coroutines.CancellationException("YouTube account changed")
                }
                ytAuth.cookieHeaderValue(account)?.let { builder.header("Cookie", it) }
                ytAuth.authorizationHeaderValue(account = account)?.let { builder.header("Authorization", it) }
                // Brand-channel delegation: same cookies, but YouTube answers as
                // the selected channel instead of the default (first) one.
                // Mirrors music.youtube.com, which sends `pageid=` on its switcher
                // `signin` request and `X-Goog-PageId` per API call afterwards.
                val pageId = account.pageId.takeIf { it.isNotBlank() }
                if (pageId != null) {
                    builder.header("X-Goog-PageId", pageId)
                    builder.header("X-Goog-AuthUser", (account.authUserIndex ?: 0).toString())
                } else {
                    // Multi-login session index: cookies are shared across the
                    // session's Google accounts, this flag picks which one answers.
                    account.authUserIndex?.let { builder.header("X-Goog-AuthUser", it.toString()) }
                }
            }

            return builder
                .post(sanitizedBody.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        }

        var lastException: Exception? = null
        for (attempt in 1..maxAttempts) {
            currentCoroutineContext().ensureActive()
            if (isMusicRateLimited()) {
                throw InnerTubeMusicApi.InnerTubeHttpException(429)
            }
            val request = buildRequest()
            try {
                val call = http.newCall(request)
                callTimeoutMs?.let { call.timeout().timeout(it, TimeUnit.MILLISECONDS) }
                val (status, text) = call.readResponseBody()
                if (status !in 200..299) {
                    if (status == 429) {
                        trafficGuard.recordRateLimit(
                            source = "InnerTubeMusicApi",
                            reason = "HTTP 429 on $clientName",
                            durationMs = MUSIC_RATE_LIMIT_COOLDOWN_MS,
                        )
                        throw InnerTubeMusicApi.InnerTubeHttpException(429)
                    }
                    if (status == 400 || status == 403) webConfig = null
                    if (authenticated && loginCandidate == null && (status == 401 || status == 403)) {
                        if (attempt < maxAttempts && ytAuth.refreshCookiesFromCookieManager()) {
                            android.util.Log.i(PLAYLIST_LOG_TAG, "Auto-refreshed YouTube cookies from CookieManager after HTTP $status; retrying request")
                            continue
                        }
                    }
                    throw InnerTubeMusicApi.InnerTubeHttpException(status)
                }
                return try {
                    val parsed = json.parseToJsonElement(text).jsonObject
                    val responseVd = parsed.string("visitorData")?.takeIf { it.isNotBlank() }
                        ?: parsed.obj("responseContext")?.string("visitorData")?.takeIf { it.isNotBlank() }
                    if (responseVd != null) {
                        if (url.startsWith(YOUTUBE_API)) {
                            trafficGuard.updateWebVisitorData(responseVd)
                        } else if (url.startsWith(MUSIC_API)) {
                            trafficGuard.updateMusicVisitorData(responseVd)
                        }
                    }
                    parsed
                } catch (error: Exception) {
                    throw IOException("Invalid InnerTube response", error)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                if (attempt >= maxAttempts || !e.isTransientRequestFailure()) break
                val exponential = REQUEST_RETRY_BASE_DELAY_MS * (1L shl (attempt - 1).coerceAtMost(3))
                delay(exponential + Random.nextLong(REQUEST_RETRY_JITTER_MS + 1L))
            }
        }
        throw (lastException as? IOException) ?: IOException("InnerTube call failed: ${lastException}")
    }

    private suspend fun okhttp3.Call.readResponseBody(): Pair<Int, String> = readInnerTubeResponseBody()

    private fun Exception.isTransientRequestFailure(): Boolean = when (this) {
        // Only HTTP-level transient statuses retry. Broad `IOException -> true`
        // used to retry connection resets/DNS for a full second per call on the
        // interactive path; keep connect timeouts classified as transient below.
        // Never retry HTTP 429: trigger cooldown and fail fast instead.
        is InnerTubeMusicApi.InnerTubeHttpException -> responseCode == 408 || responseCode in 500..599
        is java.net.SocketTimeoutException, is java.net.ConnectException -> true
        is IOException -> this is java.io.InterruptedIOException
        else -> false
    }

    fun getEffectiveHlGl(): Pair<String, String> {
        val languageTag = runCatching { settingsPreferences.readLanguageTagSync() }.getOrNull()
        val language = AppLanguage.fromTag(languageTag)
        val locale = language.appLocale()
        val hl = when (language) {
            AppLanguage.SYSTEM -> {
                val sysLang = locale.language.ifBlank { "en" }
                val sysCountry = locale.country
                if (sysCountry.isNotBlank() && (sysLang.equals("zh", ignoreCase = true) || sysLang.equals("pt", ignoreCase = true))) {
                    "$sysLang-$sysCountry"
                } else sysLang
            }
            AppLanguage.CHINESE_SIMPLIFIED -> "zh-CN"
            AppLanguage.PORTUGUESE_BRAZIL -> "pt-BR"
            else -> language.tag
        }
        val gl = resolveRegionCode(language, locale)
        return hl to gl
    }


    private fun resolveRegionCode(language: AppLanguage, locale: Locale): String {
        val sysCountry = runCatching { Locale.getDefault().country }.getOrDefault("")
        val localeCountry = locale.country
        val resolved = if (localeCountry.length == 2 && localeCountry.all { it.isLetter() }) {
            localeCountry.uppercase()
        } else {
            when (language) {
                AppLanguage.TURKISH -> "TR"
                AppLanguage.CHINESE_SIMPLIFIED -> "CN"
                AppLanguage.RUSSIAN -> "RU"
                AppLanguage.PORTUGUESE_BRAZIL -> "BR"
                AppLanguage.SPANISH -> if (sysCountry in LATIN_AMERICA_OR_SPAIN) sysCountry else "ES"
                AppLanguage.INDONESIAN -> "ID"
                AppLanguage.HINDI -> "IN"
                AppLanguage.GERMAN -> if (sysCountry in GERMAN_COUNTRIES) sysCountry else "DE"
                AppLanguage.FRENCH -> if (sysCountry in FRENCH_COUNTRIES) sysCountry else "FR"
                AppLanguage.JAPANESE -> "JP"
                AppLanguage.KOREAN -> "KR"
                AppLanguage.ARABIC -> if (sysCountry in ARABIC_COUNTRIES) sysCountry else "SA"
                AppLanguage.ENGLISH -> if (sysCountry in ENGLISH_COUNTRIES) sysCountry else "US"
                AppLanguage.SYSTEM -> if (sysCountry.length == 2 && sysCountry.all { it.isLetter() }) sysCountry.uppercase() else "US"
            }
        }
        return if (resolved in UNSUPPORTED_YT_REGIONS || resolved.isBlank()) "US" else resolved
    }

    internal fun context(
        name: String,
        version: String,
        visitorData: String?,
        osVersion: String? = null,
        authenticated: Boolean = false,
    ): JsonObject {
        val (hl, gl) = getEffectiveHlGl()
        return buildJsonObject {
            put("client", buildJsonObject {
                put("clientName", name)
                put("clientVersion", version)
                put("hl", hl)
                put("gl", gl)
                if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                if (!osVersion.isNullOrBlank()) put("osVersion", osVersion)
            })
            // Brand-channel delegation: same session cookies, but YouTube
            // renders the selected channel's library/history/likes instead of
            // the default (first) channel's. Only attach when authenticated!
            if (authenticated) {
                ytAuth.connection.value.onBehalfOfUser?.takeIf { it.isNotBlank() }?.let { delegate ->
                    put("user", buildJsonObject {
                        put("lockedSafetyMode", false)
                        put("onBehalfOfUser", delegate)
                    })
                }
            }
        }
    }

    private companion object {
        val UNSUPPORTED_YT_REGIONS = InnerTubeConfig.UNSUPPORTED_YT_REGIONS
        val GERMAN_COUNTRIES = InnerTubeConfig.GERMAN_COUNTRIES
        val FRENCH_COUNTRIES = InnerTubeConfig.FRENCH_COUNTRIES
        val ARABIC_COUNTRIES = InnerTubeConfig.ARABIC_COUNTRIES
        val ENGLISH_COUNTRIES = InnerTubeConfig.ENGLISH_COUNTRIES
        val LATIN_AMERICA_OR_SPAIN = InnerTubeConfig.LATIN_AMERICA_OR_SPAIN
        val JSON_MEDIA_TYPE = InnerTubeConfig.JSON_MEDIA_TYPE
        val CLIENT_IDS = InnerTubeConfig.CLIENT_IDS
        const val YOUTUBE_MUSIC_ORIGIN = InnerTubeConfig.YOUTUBE_MUSIC_ORIGIN
        const val YOUTUBE_ORIGIN = InnerTubeConfig.YOUTUBE_ORIGIN
        const val MUSIC_API = InnerTubeConfig.MUSIC_API
        const val YOUTUBE_API = InnerTubeConfig.YOUTUBE_API
        const val CONFIG_REQUEST_TIMEOUT_MS = InnerTubeConfig.CONFIG_REQUEST_TIMEOUT_MS
        const val REQUEST_RETRY_BASE_DELAY_MS = InnerTubeConfig.REQUEST_RETRY_BASE_DELAY_MS
        const val REQUEST_RETRY_JITTER_MS = InnerTubeConfig.REQUEST_RETRY_JITTER_MS
        const val MUSIC_RATE_LIMIT_COOLDOWN_MS = InnerTubeConfig.MUSIC_RATE_LIMIT_COOLDOWN_MS
        const val ANONYMOUS_AUTH_SCOPE = InnerTubeConfig.ANONYMOUS_AUTH_SCOPE
        const val PLAYLIST_LOG_TAG = InnerTubeConfig.PLAYLIST_LOG_TAG
        const val WEB_USER_AGENT = InnerTubeConfig.WEB_USER_AGENT
        const val FALLBACK_WEB_VERSION = InnerTubeConfig.FALLBACK_WEB_VERSION
        const val YOUTUBE_WEB_VERSION = InnerTubeConfig.YOUTUBE_WEB_VERSION
    }
}
