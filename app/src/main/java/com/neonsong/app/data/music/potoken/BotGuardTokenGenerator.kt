package com.neonsong.app.data.music.potoken

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import com.neonsong.app.util.cancellableRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class PoTokenResult(
    val playerToken: String,
    val sessionToken: String,
)

/**
 * Headless BotGuard engine that mints valid YouTube Proof-of-Origin (`po_token`)
 * values by running Google's JS challenge in a lightweight Android WebView.
 */
object BotGuardTokenGenerator {
    private const val TAG = "BotGuardTokenGen"
    private const val CREATE_URL = "https://www.youtube.com/api/jnn/v1/Create"
    private const val GENERATE_IT_URL = "https://www.youtube.com/api/jnn/v1/GenerateIT"
    private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
    private const val JS_BRIDGE = "BotGuardBridge"

    // A cold start must fit: WebView boot + Create HTTPS call + JS BotGuard +
    // GenerateIT call + minter creation, strictly serial. The old 1.5s budget
    // was physically impossible on anything but a warm cache + fast network,
    // so preWarm nearly always timed out, destroyed the freshly built engine,
    // and forced every first play to rebuild it from scratch (constant
    // WebView churn + wasted network + slower first-play).
    private const val COLD_START_TIMEOUT_MS = 10_000L
    private const val WARM_TIMEOUT_MS = 3_000L
    internal const val BOTGUARD_HTTP_TIMEOUT_MS = 2_000L

    // Consecutive full-bootstrap failures (WebView + Create + JS + GenerateIT)
    // mean the flow is systematically broken — e.g. YouTube changed a
    // challenge format — not one unlucky song. Past the threshold, minting
    // pauses and playback continues on the fallback resolvers instead of
    // rebuilding a doomed WebView engine (network + memory churn) per song.
    // Any success resets; expiry retries once and re-arms only on failure.
    private const val BOOTSTRAP_FAILURE_THRESHOLD = 3
    internal const val BOOTSTRAP_COOLDOWN_MS = 15 * 60 * 1000L
    private val cooldown = BotGuardCooldownController()

    private class BotGuardHttpException(val code: Int, override val message: String) : java.io.IOException(message)

    internal class BotGuardCooldownController(
        private val nowMs: () -> Long = { System.currentTimeMillis() },
    ) {
        @Volatile var blockedUntilMs: Long = 0L
            private set
        private var consecutiveFailures: Int = 0
        @Volatile var notificationLogged: Boolean = false

        @Synchronized
        fun isBlocked(): Boolean = nowMs() < blockedUntilMs

        /**
         * HTTP 401/403/429 immediately triggers the 15-min cooldown on the first
         * failure so Watch does not burn a WebView + Create request per video.
         */
        @Synchronized
        fun recordFailure(httpCode: Int? = null): Boolean {
            consecutiveFailures++
            val now = nowMs()
            val immediate = httpCode == 401 || httpCode == 403 || httpCode == 429
            if ((immediate || consecutiveFailures >= BOOTSTRAP_FAILURE_THRESHOLD) && now >= blockedUntilMs) {
                blockedUntilMs = now + BOOTSTRAP_COOLDOWN_MS
                val firstNotify = !notificationLogged
                notificationLogged = true
                return firstNotify
            }
            return false
        }

        @Synchronized
        fun recordSuccess() {
            consecutiveFailures = 0
            blockedUntilMs = 0L
            notificationLogged = false
        }

        @Synchronized
        fun reset() {
            consecutiveFailures = 0
            blockedUntilMs = 0L
            notificationLogged = false
        }
    }

    internal val httpClient = OkHttpClient.Builder()
        .connectTimeout(BOTGUARD_HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(BOTGUARD_HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(BOTGUARD_HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .apply {
            if (com.neonsong.app.BuildConfig.DEBUG) {
                addInterceptor(com.neonsong.app.data.network.DebugApiTelemetry.interceptor())
            }
        }
        .build()

    private val mutex = Mutex()
    private var appContext: Context? = null
    private var engine: BotGuardEngine? = null
    private var engineSessionId: String? = null
    private var cachedSessionToken: String? = null
    private var engineReady = false
    private var permanentlyBroken = false

    private val playerTokenCache = LruCache<String, String>(200)

    fun resetForNetworkChange() {
        cooldown.reset()
        playerTokenCache.evictAll()
    }

    @MainThread
    fun initialize(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        Log.d(TAG, "BotGuard Token Generator initialized")
    }

    suspend fun preWarm(sessionId: String? = null) {
        val cleanSessionId = sessionId?.trim()?.takeIf { it.isNotBlank() } ?: return
        val ctx = appContext ?: return
        if (permanentlyBroken || !hasUsableWebView()) return
        if (cooldown.isBlocked()) return
        com.neonsong.app.util.cancellableRunCatching {
            withTimeoutOrNull(COLD_START_TIMEOUT_MS) {
                ensureEngineReady(ctx, cleanSessionId)
            }
        }
    }

    suspend fun mintToken(
        videoId: String,
        sessionId: String?,
    ): PoTokenResult? {
        val cleanSessionId = sessionId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val ctx = appContext ?: return null
        if (permanentlyBroken || !hasUsableWebView()) return null
        if (cooldown.isBlocked()) return null

        mutex.withLock {
            if (isEngineReadyForSession(cleanSessionId)) {
                val cachedPlayer = playerTokenCache.get(videoId)
                val sessionToken = cachedSessionToken
                if (cachedPlayer != null && sessionToken != null) {
                    return PoTokenResult(playerToken = cachedPlayer, sessionToken = sessionToken)
                }
            }
        }

        val timeout = if (!isEngineReadyForSession(cleanSessionId)) COLD_START_TIMEOUT_MS else WARM_TIMEOUT_MS

        return try {
            withTimeoutOrNull(timeout) {
                val result = mintTokenInternal(ctx, videoId, cleanSessionId, forceNewEngine = false)
                mutex.withLock {
                    playerTokenCache.put(videoId, result.playerToken)
                }
                result
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            Log.w(TAG, "PO Token minting failed for $videoId: ${e.message}")
            null
        }
    }

    private suspend fun ensureEngineReady(ctx: Context, sessionId: String) {
        getOrCreateEngine(ctx, sessionId, forceNewEngine = false)
    }

    private suspend fun mintTokenInternal(
        ctx: Context,
        videoId: String,
        sessionId: String,
        forceNewEngine: Boolean,
    ): PoTokenResult {
        val (eng, sessionTok, wasNew) = getOrCreateEngine(ctx, sessionId, forceNewEngine)
        val playerTok = try {
            eng.mint(videoId)
        } catch (e: Throwable) {
            if (wasNew) throw e
            Log.w(TAG, "Mint failed on existing engine; retrying with fresh engine")
            return mintTokenInternal(ctx, videoId, sessionId, forceNewEngine = true)
        }
        return PoTokenResult(playerToken = playerTok, sessionToken = sessionTok)
    }

    private suspend fun getOrCreateEngine(
        ctx: Context,
        sessionId: String,
        forceNewEngine: Boolean,
    ): Triple<BotGuardEngine, String, Boolean> = mutex.withLock {
        val needsNew = forceNewEngine || !isEngineReadyForSession(sessionId)
        if (needsNew) {
            if (cooldown.isBlocked()) {
                throw IllegalStateException("BotGuard in cooldown")
            }
            withContext(Dispatchers.Main) {
                engine?.close()
            }
            engine = null
            engineSessionId = null
            cachedSessionToken = null
            engineReady = false
            playerTokenCache.evictAll()

            try {
                val newEngine = BotGuardEngine.create(ctx)
                val newSessionToken = try {
                    newEngine.mint(sessionId)
                } catch (error: Throwable) {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                        newEngine.close()
                    }
                    throw error
                }

                engine = newEngine
                engineSessionId = sessionId
                cachedSessionToken = newSessionToken
                engineReady = true
                cooldown.recordSuccess()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                recordBootstrapFailure(error)
                throw error
            }
        }

        Triple(requireNotNull(engine), requireNotNull(cachedSessionToken), needsNew)
    }

    /** Mutex-guarded: only called from [getOrCreateEngine]'s locked section. */
    private fun recordBootstrapFailure(error: Throwable) {
        val code = (error as? BotGuardHttpException)?.code
        if (cooldown.recordFailure(code)) {
            Log.w(
                TAG,
                "BotGuard bootstrap failed (${code?.let { "HTTP $it" } ?: "bootstrap error"}); " +
                    "pausing PO-token minting for ${BOOTSTRAP_COOLDOWN_MS / 60_000} min " +
                    "(playback continues via fallback resolvers)",
            )
        }
    }

    private fun isEngineReadyForSession(sessionId: String): Boolean =
        engineReady && engineSessionId == sessionId && cachedSessionToken != null && engine?.isExpired == false

    private fun hasUsableWebView(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return runCatching { WebView.getCurrentWebViewPackage() != null }
            .onFailure { Log.w(TAG, "Unable to inspect WebView provider", it) }
            .getOrDefault(false)
    }

    private class BotGuardEngine private constructor(
        private val webView: WebView,
        private val readyDeferred: CompletableDeferred<BotGuardEngine>,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private val closed = AtomicBoolean(false)
        private val pendingMints = ConcurrentHashMap<String, CompletableDeferred<String>>()
        @Volatile private var expiresAtMs: Long = System.currentTimeMillis() + 50 * 60 * 1000L

        val isExpired: Boolean get() = System.currentTimeMillis() > expiresAtMs

        fun startBootstrap() {
            scope.launch {
                runCatching {
                    val html = withContext(Dispatchers.IO) {
                        webView.context.assets.open("po_token.html").bufferedReader().use { it.readText() }
                    }
                    val patched = html.replaceFirst("</script>", "\n$JS_BRIDGE.onPageLoaded()</script>")
                    webView.loadDataWithBaseURL("https://www.youtube.com", patched, "text/html", "utf-8", null)
                }.onFailure { error ->
                    Log.e(TAG, "BotGuard bootstrap failed", error)
                    readyDeferred.completeExceptionally(error)
                }
            }
        }

        @JavascriptInterface
        fun onPageLoaded() {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val requestBody = "[ \"$REQUEST_KEY\" ]".toRequestBody("application/json".toMediaType())
                    val request = Request.Builder()
                        .url(CREATE_URL)
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                        .header("Origin", "https://www.youtube.com")
                        .header("Referer", "https://www.youtube.com/")
                        .header("Accept", "*/*")
                        .header("Accept-Language", "en-US,en;q=0.9")
                        .header("Sec-Fetch-Site", "same-origin")
                        .header("Sec-Fetch-Mode", "cors")
                        .header("Sec-Fetch-Dest", "empty")
                        .post(requestBody)
                        .build()
                    val response = httpClient.newCall(request).execute().use { res ->
                        if (!res.isSuccessful) {
                            throw BotGuardHttpException(res.code, "BotGuard Create HTTP ${res.code}")
                        }
                        res.body?.string().orEmpty()
                    }
                    val challengeJson = parseCreateChallenge(response)

                    withContext(Dispatchers.Main) {
                        webView.evaluateJavascript(
                            """
                            try {
                                var data = $challengeJson;
                                runBotGuard(data).then(function(r) {
                                    window.webPoSignalOutput = r.webPoSignalOutput;
                                    $JS_BRIDGE.onBotGuardReady(r.botguardResponse);
                                }, function(e) {
                                    $JS_BRIDGE.onFatalError(e + "\n" + e.stack);
                                });
                            } catch(e) { $JS_BRIDGE.onFatalError(e + "\n" + e.stack); }
                            """.trimIndent(),
                            null,
                        )
                    }
                }.onFailure { error ->
                    Log.e(TAG, "Create challenge request failed", error)
                    readyDeferred.completeExceptionally(error)
                }
            }
        }

        @JavascriptInterface
        fun onBotGuardReady(botguardResponse: String) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val safeResponse = botguardResponse.replace("\\", "\\\\").replace("\"", "\\\"")
                    val requestBody = "[ \"$REQUEST_KEY\", \"$safeResponse\" ]".toRequestBody("application/json".toMediaType())
                    val request = Request.Builder()
                        .url(GENERATE_IT_URL)
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                        .header("Origin", "https://www.youtube.com")
                        .header("Referer", "https://www.youtube.com/")
                        .header("Accept", "*/*")
                        .header("Accept-Language", "en-US,en;q=0.9")
                        .header("Sec-Fetch-Site", "same-origin")
                        .header("Sec-Fetch-Mode", "cors")
                        .header("Sec-Fetch-Dest", "empty")
                        .post(requestBody)
                        .build()
                    val response = httpClient.newCall(request).execute().use { res ->
                        if (!res.isSuccessful) {
                            throw BotGuardHttpException(res.code, "BotGuard GenerateIT HTTP ${res.code}")
                        }
                        res.body?.string().orEmpty()
                    }
                    val (tokenU8, lifetimeSec) = parseIntegrityToken(response)
                    expiresAtMs = System.currentTimeMillis() + (lifetimeSec - 300L) * 1000L

                    withContext(Dispatchers.Main) {
                        webView.evaluateJavascript(
                            """
                            try {
                                createPoTokenMinter(window.webPoSignalOutput, $tokenU8).then(function() {
                                    $JS_BRIDGE.onMinterReady();
                                }).catch(function(e) {
                                    $JS_BRIDGE.onFatalError(e + "\n" + (e.stack || ''));
                                });
                            } catch(e) { $JS_BRIDGE.onFatalError(e + "\n" + e.stack); }
                            """.trimIndent(),
                            null,
                        )
                    }
                }.onFailure { error ->
                    Log.e(TAG, "GenerateIT request failed", error)
                    readyDeferred.completeExceptionally(error)
                }
            }
        }

        @JavascriptInterface
        fun onMinterReady() {
            readyDeferred.complete(this@BotGuardEngine)
        }

        @JavascriptInterface
        fun onFatalError(error: String) {
            Log.e(TAG, "BotGuard JS fatal error: $error")
            readyDeferred.completeExceptionally(IllegalStateException("BotGuard JS error: $error"))
        }

        suspend fun mint(identifier: String): String = withContext(Dispatchers.Main) {
            // computeIfAbsent so two concurrent mints for the same identifier
            // share one deferred instead of the second orphaning the first
            // (which used to leave an awaiter hanging until its outer timeout).
            val deferred = pendingMints.computeIfAbsent(identifier) { CompletableDeferred() }
            val u8Arg = stringToJsUint8Array(identifier)

            webView.evaluateJavascript(
                """
                try {
                    obtainPoToken($u8Arg).then(function(u8) {
                        $JS_BRIDGE.onMintOk(${jsStringLiteral(identifier)}, Array.from(u8).join(","));
                    }).catch(function(e) {
                        $JS_BRIDGE.onMintErr(${jsStringLiteral(identifier)}, e + "\n" + (e.stack || ''));
                    });
                } catch(e) { $JS_BRIDGE.onMintErr(${jsStringLiteral(identifier)}, e + "\n" + e.stack); }
                """.trimIndent(),
                null,
            )
            deferred.await()
        }

        @JavascriptInterface
        fun onMintOk(identifier: String, csvBytes: String) {
            // A malformed bridge payload must fail this mint, never the
            // bridge thread (an orphaned deferred would hang until timeout).
            val base64 = runCatching { commaSeparatedBytesToBase64(csvBytes) }.getOrNull()
            if (base64 == null) {
                pendingMints.remove(identifier)
                    ?.completeExceptionally(IllegalStateException("Mint payload was not numeric CSV"))
            } else {
                pendingMints.remove(identifier)?.complete(base64)
            }
        }

        @JavascriptInterface
        fun onMintErr(identifier: String, error: String) {
            Log.e(TAG, "Mint error for $identifier: $error")
            pendingMints.remove(identifier)?.completeExceptionally(IllegalStateException("Mint error: $error"))
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                // Fail in-flight mints so their awaiters surface an error
                // instead of hanging forever against a destroyed WebView,
                // and stop queued engine work.
                pendingMints.values.forEach {
                    it.completeExceptionally(IllegalStateException("BotGuard engine closed"))
                }
                pendingMints.clear()
                runCatching { scope.cancel() }
                webView.stopLoading()
                webView.removeJavascriptInterface(JS_BRIDGE)
                webView.destroy()
            }
        }

        /** Escapes a value interpolated into a JS string literal inside
         *  evaluateJavascript — quotes/backslashes/newlines would otherwise
         *  produce broken script (or inject it). */
        private fun jsStringLiteral(value: String): String = "\"" +
            value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r") +
            "\""

        companion object {
            @SuppressLint("SetJavaScriptEnabled")
            suspend fun create(context: Context): BotGuardEngine = withContext(Dispatchers.Main) {
                val readyDeferred = CompletableDeferred<BotGuardEngine>()
                val webView = WebView(context.applicationContext).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    webViewClient = object : WebViewClient() {
                        // Only the locally loaded bootstrap document may call the bridge.
                        override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
                    }
                }
                val engine = BotGuardEngine(webView, readyDeferred)
                webView.addJavascriptInterface(engine, JS_BRIDGE)
                engine.startBootstrap()
                try {
                    readyDeferred.await()
                } catch (t: Throwable) {
                    // Bootstrap is wrapped in caller-side withTimeoutOrNull — on
                    // timeout/cancellation the coroutine aborts HERE, and without
                    // this cleanup the freshly created WebView (a full rendering
                    // pipeline) leaked every single time. Repeated timeouts during
                    // slow-network periods compounded into real memory pressure.
                    engine.close()
                    throw t
                }
            }
        }
    }
}
