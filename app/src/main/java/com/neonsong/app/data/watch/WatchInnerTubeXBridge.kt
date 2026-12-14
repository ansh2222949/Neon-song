package com.neonsong.app.data.watch

import android.util.Log
import com.neonsong.app.data.music.InnerTubeXKtorTransport
import com.neonsong.app.data.music.potoken.BotGuardTokenGenerator
import com.neonsong.app.data.ytmusic.YtMusicAuthManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume

data class WatchResolvedPlayerConfig(
    val playerUrl: String?,
    val signatureTimestamp: Int?,
    val visitorData: String?,
    val clientVersion: String? = null,
)

/**
 * Watch-isolated compatibility bridge for `innertubex` (bundled as `runtimeOnly`).
 * Provides:
 * - Up-to-date YouTube JS `signatureCipher` & `n` parameter solving (`YouTubeCipherService` + `yt_ejs`)
 * - Live player config & `signatureTimestamp` extraction (`YtConfigParserImpl`)
 * - Multi-client stream extraction fallback (`InnerTubeExtractor` with `ContentHints(wantVideo = true)` + BotGuard PoToken)
 *
 * Strictly isolated from Music playback, AutoDJ, Queue, History sync, and Scrobbling.
 */
@Singleton
class WatchInnerTubeXBridge @Inject constructor(
    private val ytAuth: YtMusicAuthManager,
) {
    private val runtimeLock = Any()
    private val extractorSlotsLock = Any()
    private val extractorPermits = Semaphore(2)
    private val idleExtractors = ArrayDeque<ExtractorSlot>(2)
    private val failedCipherPlayers = ConcurrentHashMap<String, Long>()
    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cachedRuntime: RuntimeStack? = null

    @Volatile
    private var lastInitFailureMs: Long = 0L

    @Volatile
    private var cachedPlayerConfig: Pair<Long, WatchResolvedPlayerConfig>? = null

    fun invalidateSession() {
        cachedPlayerConfig = null
        failedCipherPlayers.clear()
    }

    internal fun isCipherFailed(playerUrl: String): Boolean {
        val until = failedCipherPlayers[playerUrl] ?: return false
        if (System.currentTimeMillis() >= until) {
            failedCipherPlayers.remove(playerUrl, until)
            return false
        }
        return true
    }

    private fun markCipherFailed(playerUrl: String) {
        if (playerUrl.isNotBlank()) {
            failedCipherPlayers[playerUrl] = System.currentTimeMillis() + CIPHER_FAILURE_COOLDOWN_MS
        }
    }

    private fun getRuntime(): RuntimeStack? {
        cachedRuntime?.let { return it }
        val now = System.currentTimeMillis()
        if (now - lastInitFailureMs < INIT_RETRY_COOLDOWN_MS) return null
        return synchronized(runtimeLock) {
            cachedRuntime?.let { return@synchronized it }
            val currentNow = System.currentTimeMillis()
            if (currentNow - lastInitFailureMs < INIT_RETRY_COOLDOWN_MS) return@synchronized null
            try {
                createRuntime().also { cachedRuntime = it }
            } catch (t: Throwable) {
                lastInitFailureMs = currentNow
                Log.w(TAG, "InnerTubeX bridge unavailable; NewPipe remains fallback", t)
                null
            }
        }
    }

    suspend fun fetchPlayerConfig(videoId: String): WatchResolvedPlayerConfig? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        cachedPlayerConfig?.let { (atMs, cfg) ->
            if (now - atMs < PLAYER_CONFIG_TTL_MS && !cfg.playerUrl.isNullOrBlank()) {
                return@withContext cfg
            }
        }
        val stack = getRuntime() ?: return@withContext null
        val fetchMethod = stack.configParser.javaClass.methods.firstOrNull {
            it.name == "fetchConfig" && it.parameterCount == 3
        } ?: return@withContext null
        val rawCfg = runCatching {
            invokeSuspend(stack.configParser, fetchMethod, arrayOf(videoId, false))
        }.getOrNull() ?: return@withContext null

        val resolved = WatchResolvedPlayerConfig(
            playerUrl = readString(rawCfg, "getPlayerUrl")?.takeIf(String::isNotBlank),
            signatureTimestamp = readInt(rawCfg, "getSignatureTimestamp"),
            visitorData = readString(rawCfg, "getVisitorData")?.takeIf(String::isNotBlank),
            clientVersion = readString(rawCfg, "getClientVersion")?.takeIf(String::isNotBlank),
        )
        if (!resolved.playerUrl.isNullOrBlank()) {
            cachedPlayerConfig = System.currentTimeMillis() to resolved
        }
        resolved
    }

    suspend fun warmupCipher(playerUrl: String): Boolean = withContext(Dispatchers.IO) {
        if (playerUrl.isBlank() || isCipherFailed(playerUrl)) return@withContext false
        val stack = getRuntime() ?: return@withContext false
        val initMethod = stack.cipherService.javaClass.methods.firstOrNull {
            it.name == "initialize" && it.parameterCount == 1
        }
        val preloadMethod = stack.cipherService.javaClass.methods.firstOrNull {
            it.name == "preloadPlayerCode" && it.parameterCount == 2
        } ?: return@withContext true
        val ok = withTimeoutOrNull(CIPHER_WARMUP_TIMEOUT_MS) {
            runCatching {
                initMethod?.let { invokeSuspend(stack.cipherService, it, emptyArray()) }
                invokeSuspend(stack.cipherService, preloadMethod, arrayOf(playerUrl))
                true
            }.onFailure { err ->
                Log.w(TAG, "InnerTubeX cipher warmup failed: ${err.message}")
            }.getOrDefault(false)
        } ?: run {
            Log.w(TAG, "InnerTubeX cipher warmup timed out after ${CIPHER_WARMUP_TIMEOUT_MS}ms")
            false
        }
        if (!ok) markCipherFailed(playerUrl)
        ok
    }

    suspend fun decipherSignatureCipher(playerUrl: String, signatureCipher: String): String? = withContext(Dispatchers.Default) {
        if (playerUrl.isBlank() || signatureCipher.isBlank() || isCipherFailed(playerUrl)) return@withContext null
        val stack = getRuntime() ?: return@withContext null
        val method = stack.cipherService.javaClass.methods.firstOrNull {
            it.name == "deobfuscateSignatureCipher" && it.parameterCount == 3
        } ?: return@withContext null
        runCatching {
            invokeSuspend(stack.cipherService, method, arrayOf(playerUrl, signatureCipher)) as? String
        }.onFailure { err ->
            Log.w(TAG, "InnerTubeX deobfuscateSignatureCipher failed: ${err.message}")
            if (err !is CancellationException) markCipherFailed(playerUrl)
        }.getOrNull()?.takeIf(String::isNotBlank)
    }

    suspend fun processNParameter(playerUrl: String, url: String): String? = withContext(Dispatchers.Default) {
        if (playerUrl.isBlank() || url.isBlank() || isCipherFailed(playerUrl)) return@withContext null
        if (!url.contains("n=", ignoreCase = true)) return@withContext url
        val stack = getRuntime() ?: return@withContext null
        val method = stack.cipherService.javaClass.methods.firstOrNull {
            it.name == "processNParameter" && it.parameterCount == 3
        } ?: return@withContext null
        runCatching {
            invokeSuspend(stack.cipherService, method, arrayOf(playerUrl, url)) as? String
        }.onFailure { err ->
            Log.w(TAG, "InnerTubeX processNParameter failed: ${err.message}")
            if (err !is CancellationException) markCipherFailed(playerUrl)
        }.getOrNull()?.takeIf(String::isNotBlank)
    }

    suspend fun extractPlayableBundle(
        videoId: String,
        allowAuth: Boolean,
        visitorData: String?,
        nextMeta: WatchInnerTubeParser.ParsedNextMetadata?,
        sponsorSegments: List<SponsorSegment>,
        initialIsSubscribed: Boolean,
        initialIsInWatchLater: Boolean,
    ): WatchStreamBundle? = withContext(Dispatchers.IO) {
        val stack = getRuntime() ?: return@withContext null
        try {
            val connection = ytAuth.connection.value
            val useAuth = allowAuth && connection.isConnected
            val cookieHeader = if (useAuth) ytAuth.cookieHeaderValue(connection) else null

            val hintsClass = Class.forName("com.metrolist.innertubex.extraction.ContentHints")
            val hintsCtor = hintsClass.getConstructor(
                Boolean::class.javaObjectType,
                Boolean::class.javaObjectType,
                Boolean::class.javaObjectType,
                Boolean::class.javaObjectType,
                Boolean::class.javaObjectType,
                Boolean::class.javaObjectType,
                String::class.java,
                Boolean::class.javaPrimitiveType,
                String::class.java,
                Boolean::class.javaPrimitiveType,
                Int::class.javaObjectType,
            )
            val hints = hintsCtor.newInstance(null, null, null, null, null, null, null, true, null, false, null)
            val withCaps = hintsClass.methods.firstOrNull {
                it.name == "withStreamCapabilities" && it.parameterCount == 3
            } ?: return@withContext null
            val configuredHints = withCaps.invoke(hints, true, false, true)
            val audioQuality = enumValue("com.metrolist.innertubex.extraction.AudioQuality", "HIGH")
            val extractMethod = stack.extractor.javaClass.methods.firstOrNull {
                it.name == "extract" && it.parameterCount == 6
            } ?: return@withContext null

            val nonce = UUID.randomUUID().toString().replace("-", "")
            val extracted = extractorPermits.withPermit {
                val slot = synchronized(extractorSlotsLock) {
                    idleExtractors.removeFirstOrNull()
                } ?: createExtractorSlot(stack)
                var canReuseSlot = false
                try {
                    setProperty(slot.innerTube, "VisitorData", visitorData?.takeIf(String::isNotBlank))
                    setProperty(slot.innerTube, "Cookie", cookieHeader)
                    setProperty(slot.innerTube, "UseLoginForBrowse", useAuth)
                    val res = invokeSuspend(
                        receiver = slot.extractor,
                        method = extractMethod,
                        arguments = arrayOf(
                            videoId,
                            configuredHints,
                            emptySet<String>(),
                            audioQuality,
                            nonce,
                        ),
                    )
                    canReuseSlot = true
                    res
                } finally {
                    if (canReuseSlot) {
                        synchronized(extractorSlotsLock) {
                            if (idleExtractors.size < 2) idleExtractors.addLast(slot)
                        }
                    }
                }
            } ?: return@withContext null

            convertExtractedToBundle(
                extracted = extracted,
                videoId = videoId,
                nextMeta = nextMeta,
                sponsorSegments = sponsorSegments,
                initialIsSubscribed = initialIsSubscribed,
                initialIsInWatchLater = initialIsInWatchLater,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "InnerTubeX Watch fallback failed for $videoId: ${t.message}")
            null
        }
    }

    private fun convertExtractedToBundle(
        extracted: Any,
        videoId: String,
        nextMeta: WatchInnerTubeParser.ParsedNextMetadata?,
        sponsorSegments: List<SponsorSegment>,
        initialIsSubscribed: Boolean,
        initialIsInWatchLater: Boolean,
    ): WatchStreamBundle? {
        val rawHeaders = (readValue(extracted, "getHeaders") as? Map<*, *>)
            ?.mapNotNull { (k, v) ->
                val key = (k as? String)?.trim()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val value = (v as? String)?.trim()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                key to value
            }
            ?.toMap()
            .orEmpty()

        val audioUrl = readString(extracted, "getAudioUrl")?.trim().orEmpty()
        val videoUrl = readString(extracted, "getVideoUrl")?.trim()?.takeIf {
            it.startsWith("https://", ignoreCase = true) && !it.startsWith("sabr", ignoreCase = true)
        }
        val audioMime = readString(extracted, "getMimeType")?.trim()
        val isHls = audioMime.orEmpty().contains("mpegurl", ignoreCase = true) ||
            audioUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)

        val hlsUrl = if (videoUrl == null && isHls && audioUrl.startsWith("https://", ignoreCase = true)) {
            audioUrl
        } else {
            null
        }

        val videoStreams = if (videoUrl != null) {
            listOf(
                WatchVideoStream(
                    url = videoUrl,
                    width = readInt(extracted, "getVideoWidth"),
                    height = readInt(extracted, "getVideoHeight"),
                    fps = 30,
                    bitrate = readInt(extracted, "getVideoBitrate") ?: 0,
                    mimeType = readString(extracted, "getVideoMimeType"),
                    codecs = readString(extracted, "getVideoCodecs"),
                    isVideoOnly = !isHls && audioUrl.isNotBlank(),
                    requestHeaders = rawHeaders,
                ),
            )
        } else {
            emptyList()
        }

        val audioStreams = if (!isHls && audioUrl.startsWith("https://", ignoreCase = true) &&
            !audioUrl.startsWith("sabr", ignoreCase = true)
        ) {
            val audioCodecs = readString(extracted, "getCodecs")
            val isOpus = audioMime.orEmpty().contains("webm", ignoreCase = true) ||
                audioCodecs.orEmpty().contains("opus", ignoreCase = true)
            listOf(
                WatchAudioStream(
                    url = audioUrl,
                    mimeType = audioMime.orEmpty().ifBlank { "audio/mp4" },
                    bitrate = readInt(extracted, "getBitrate") ?: 0,
                    isOpus = isOpus,
                    trackKind = WatchAudioTrackKind.ORIGINAL,
                    requestHeaders = rawHeaders,
                ),
            )
        } else {
            emptyList()
        }

        if (videoStreams.isEmpty() && audioStreams.isEmpty() && hlsUrl.isNullOrBlank()) {
            return null
        }

        val meta = readValue(extracted, "getMediaMetadata")
        val title = meta?.let { readString(it, "getTitle") }?.trim()?.takeIf { it.isNotBlank() }
            ?: nextMeta?.videoTitle
            ?: "YouTube Video"
        val author = meta?.let { readString(it, "getAuthor") }?.trim()?.takeIf { it.isNotBlank() }
            ?: nextMeta?.channelName
            ?: "YouTube"
        val channelId = meta?.let { readString(it, "getChannelId") }?.trim()?.takeIf { it.isNotBlank() }
            ?: nextMeta?.channelId
        val durationMs = (meta?.let { readLong(it, "getDurationSeconds") } ?: 0L).coerceAtLeast(0L) * 1000L
        val isLive = meta?.let { readValue(it, "isLive") as? Boolean } ?: false
        val clientName = readString(extracted, "getClientName").orEmpty()
        Log.d(TAG, "InnerTubeX resolved $videoId via client=$clientName height=${videoStreams.firstOrNull()?.height}")

        return WatchStreamBundle(
            videoId = videoId,
            title = title,
            channelName = author,
            channelId = channelId,
            channelUrl = channelId?.let(WatchUrlAndTimeUtils::normalizeChannelUrl),
            channelAvatarUrl = nextMeta?.channelAvatarUrl,
            subscriberCountText = nextMeta?.subscriberCountText,
            uploadDateText = nextMeta?.uploadDateText,
            durationMs = durationMs,
            isLive = isLive,
            hlsUrl = hlsUrl,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            videoStreams = videoStreams,
            audioStreams = audioStreams,
            chapters = nextMeta?.chapters.orEmpty(),
            relatedVideos = nextMeta?.relatedVideos.orEmpty(),
            sponsorSegments = sponsorSegments,
            initialIsSubscribed = initialIsSubscribed,
            initialIsInWatchLater = initialIsInWatchLater,
        )
    }

    private fun createRuntime(): RuntimeStack {
        val httpClient = InnerTubeXKtorTransport.createHttpClient()
        val repository = companionCall(
            "com.metrolist.innertubex.cipher.PlayerConfigRepository",
            "disabled",
        )
        val configStore = constructWithDefaults(
            "com.metrolist.innertubex.cipher.RemotePlayerConfigStore",
            arrayOf(httpClient, repository),
            defaultMask = 4,
        )
        val innerTube = constructWithDefaults(
            "com.metrolist.innertubex.InnerTube",
            arrayOf(httpClient),
            defaultMask = 6,
        )
        val cipherService = constructWithDefaults(
            "com.metrolist.innertubex.cipher.YouTubeCipherService",
            arrayOf(httpClient, configStore),
            defaultMask = 4,
        )
        val configParser = constructWithDefaults(
            "com.metrolist.innertubex.extraction.YtConfigParserImpl",
            arrayOf(httpClient, innerTube, configStore),
            defaultMask = 8,
        )
        val tokenProvider = createBotGuardTokenProviderProxy()
        val extractor = constructWithDefaults(
            "com.metrolist.innertubex.extraction.InnerTubeExtractor",
            arrayOf(configParser, cipherService, innerTube, null, tokenProvider),
            defaultMask = 104,
        )
        val initialSlot = ExtractorSlot(innerTube = innerTube, extractor = extractor)
        synchronized(extractorSlotsLock) {
            idleExtractors.clear()
            idleExtractors.addLast(initialSlot)
        }
        return RuntimeStack(
            httpClient = httpClient,
            cipherService = cipherService,
            configParser = configParser,
            extractor = extractor,
            tokenProvider = tokenProvider,
        )
    }

    private fun createExtractorSlot(stack: RuntimeStack): ExtractorSlot {
        val innerTube = constructWithDefaults(
            "com.metrolist.innertubex.InnerTube",
            arrayOf(stack.httpClient),
            defaultMask = 6,
        )
        val extractor = constructWithDefaults(
            "com.metrolist.innertubex.extraction.InnerTubeExtractor",
            arrayOf(stack.configParser, stack.cipherService, innerTube, null, stack.tokenProvider),
            defaultMask = 104,
        )
        return ExtractorSlot(innerTube = innerTube, extractor = extractor)
    }

    private fun createBotGuardTokenProviderProxy(): Any {
        val tokenProviderInterface = Class.forName("com.metrolist.innertubex.extraction.TokenProvider")
        val capsClass = Class.forName("com.metrolist.innertubex.extraction.TokenProviderCapabilities")
        val poKindClass = "com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind"
        val poKinds = setOf(
            enumValue(poKindClass, "WEB_BOTGUARD"),
            enumValue(poKindClass, "WEBPAGE_ATTESTATION"),
        )
        val capabilities = capsClass.getConstructor(Set::class.java, Boolean::class.javaPrimitiveType)
            .newInstance(poKinds, true)
        val poTokenResultClass = Class.forName("com.metrolist.innertubex.extraction.PoTokenResult")
        val poTokenResultCtor = poTokenResultClass.getConstructor(
            String::class.java,
            String::class.java,
            String::class.java,
        )

        return Proxy.newProxyInstance(
            tokenProviderInterface.classLoader,
            arrayOf(tokenProviderInterface),
        ) { proxy, method, rawArgs ->
            val args = rawArgs ?: emptyArray<Any?>()
            when (method.name) {
                "equals" -> proxy === args.getOrNull(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "WatchBotGuardTokenProvider"
                "getCapabilities" -> capabilities
                "getPoToken" -> {
                    @Suppress("UNCHECKED_CAST")
                    val cont = args.lastOrNull() as? Continuation<Any?> ?: return@newProxyInstance null
                    val videoId = (args.getOrNull(0) as? String).orEmpty()
                    val visitorData = (args.getOrNull(1) as? String)?.takeIf { it.isNotBlank() }
                    bridgeScope.launch {
                        try {
                            val minted = if (videoId.isNotBlank() && visitorData != null) {
                                BotGuardTokenGenerator.mintToken(videoId = videoId, sessionId = visitorData)
                            } else {
                                null
                            }
                            if (minted != null) {
                                val poObj = poTokenResultCtor.newInstance(
                                    minted.sessionToken,
                                    minted.playerToken,
                                    visitorData,
                                )
                                cont.resume(poObj)
                            } else {
                                cont.resumeWith(Result.failure(IllegalStateException("BotGuard PoToken unavailable")))
                            }
                        } catch (c: CancellationException) {
                            cont.resumeWith(Result.failure(c))
                        } catch (t: Throwable) {
                            cont.resumeWith(Result.failure(t))
                        }
                    }
                    COROUTINE_SUSPENDED
                }
                "prewarm", "invalidateAttestation", "close" -> Unit
                else -> Unit
            }
        }
    }

    private suspend fun invokeSuspend(
        receiver: Any,
        method: Method,
        arguments: Array<Any?>,
    ): Any? = suspendCancellableCoroutine { continuation ->
        val completion = object : Continuation<Any?> {
            override val context: CoroutineContext = continuation.context

            override fun resumeWith(result: Result<Any?>) {
                continuation.resumeWith(result)
            }
        }
        try {
            val result = method.invoke(receiver, *(arguments + completion))
            if (result !== COROUTINE_SUSPENDED && continuation.isActive) {
                continuation.resume(result)
            }
        } catch (error: InvocationTargetException) {
            if (continuation.isActive) {
                continuation.resumeWith(Result.failure(error.targetException ?: error))
            }
        } catch (error: Throwable) {
            if (continuation.isActive) {
                continuation.resumeWith(Result.failure(error))
            }
        }
    }

    private fun companionCall(className: String, methodName: String): Any {
        val companion = runCatching {
            Class.forName(className).getField("Companion").get(null)
        }.recoverCatching {
            val companionClass = Class.forName("$className\$Companion")
            val field = companionClass.declaredFields.firstOrNull {
                it.name == "INSTANCE" || it.name == "\$\$INSTANCE" || it.name == "Companion"
            } ?: companionClass.getField("INSTANCE")
            field.isAccessible = true
            field.get(null)
        }.getOrThrow()
        return companion.javaClass.getMethod(methodName).invoke(companion)
    }

    private fun constructWithDefaults(
        className: String,
        required: Array<Any?>,
        defaultMask: Int,
    ): Any {
        val type = Class.forName(className)
        val constructor = type.declaredConstructors.firstOrNull { candidate ->
            candidate.parameterCount >= required.size + 2 &&
                candidate.parameterTypes[candidate.parameterCount - 2] == Int::class.javaPrimitiveType &&
                candidate.parameterTypes.last().name == "kotlin.jvm.internal.DefaultConstructorMarker" &&
                required.withIndex().all { (index, value) ->
                    value == null || candidate.parameterTypes[index].isAssignableFrom(value.javaClass)
                }
        } ?: error("No compatible constructor for $className")
        constructor.isAccessible = true
        val originalParameterCount = constructor.parameterCount - 2
        val arguments = arrayOfNulls<Any?>(constructor.parameterCount)
        required.copyInto(arguments)
        arguments[originalParameterCount] = defaultMask
        return constructor.newInstance(*arguments)
    }

    private fun setProperty(instance: Any, suffix: String, value: Any?) {
        instance.javaClass.methods.firstOrNull {
            it.name == "set$suffix" && it.parameterCount == 1
        }?.invoke(instance, value)
    }

    private fun enumValue(className: String, name: String): Any =
        (Class.forName(className).enumConstants as Array<*>).first { (it as Enum<*>).name == name }!!

    private fun readValue(instance: Any, getter: String): Any? =
        instance.javaClass.methods.firstOrNull { it.name == getter && it.parameterCount == 0 }?.invoke(instance)

    private fun readString(instance: Any, getter: String): String? = readValue(instance, getter) as? String

    private fun readInt(instance: Any, getter: String): Int? = (readValue(instance, getter) as? Number)?.toInt()

    private fun readLong(instance: Any, getter: String): Long? = (readValue(instance, getter) as? Number)?.toLong()

    private class ExtractorSlot(
        val innerTube: Any,
        val extractor: Any,
    )

    private data class RuntimeStack(
        val httpClient: Any,
        val cipherService: Any,
        val configParser: Any,
        val extractor: Any,
        val tokenProvider: Any,
    )

    private companion object {
        const val TAG = "WatchInnerTubeXBridge"
        const val INIT_RETRY_COOLDOWN_MS = 60_000L
        const val PLAYER_CONFIG_TTL_MS = 10 * 60_000L
        const val CIPHER_WARMUP_TIMEOUT_MS = 5_000L
        const val CIPHER_FAILURE_COOLDOWN_MS = 5 * 60_000L
    }
}
