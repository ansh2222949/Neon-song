package com.neonsong.app.data.lyrics

import com.neonsong.app.di.SingleFlight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Dispatchers
import com.neonsong.app.data.local.LyricsProvider
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

fun isRtlText(text: CharSequence?): Boolean {
    if (text.isNullOrBlank()) return false
    var rtlCount = 0
    var ltrCount = 0
    var firstStrongRtl: Boolean? = null
    var i = 0
    while (i < text.length) {
        val codePoint = Character.codePointAt(text, i)
        when (Character.getDirectionality(codePoint)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> {
                if (firstStrongRtl == null) firstStrongRtl = true
                rtlCount++
            }
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> {
                if (firstStrongRtl == null) firstStrongRtl = false
                ltrCount++
            }
        }
        i += Character.charCount(codePoint)
    }
    return (firstStrongRtl == true) || (rtlCount > 0 && rtlCount >= ltrCount)
}

data class LyricSyllable(
    val timeMs: Long,
    val durationMs: Long,
    val text: String,
    val isBackground: Boolean = false,
    /** True when this fragment continues the previous token with no space
     *  (Apple Music `part` words like "with"+"drawals"). Views must not
     *  insert a visual separator before it. */
    val appendToPrevious: Boolean = false,
)

data class LyricLine(
    val timeMs: Long,
    val durationMs: Long = 0L,
    val text: String,
    val syllables: List<LyricSyllable> = emptyList(),
    val transliteration: String? = null,
    val transliterationSyllables: List<LyricSyllable> = emptyList(),
    val translation: String? = null,
    /** Duet alignment slot: 0 = primary vocalist (left), 1 = secondary vocalist (right). */
    val vocalist: Int = 0,
) {
    val hasSyllables: Boolean get() = syllables.isNotEmpty()
    val isRtl: Boolean get() = isRtlText(text) || syllables.any { isRtlText(it.text) }
}

internal object DuetVocalistHelper {
    private val V_AGENT_REGEX = Regex("""^v(\d+)$""", RegexOption.IGNORE_CASE)
    private val GROUP_TOKENS = setOf("v1000", "both", "all", "chorus", "group", "everyone", "duet")
    private val LRC_EXPLICIT_VOICE_REGEX = Regex(
        """^(?:\[\s*(?:v|voice)\s*([1-9])\s*:?\s*\]|(?:v|voice)\s*([1-9])\s*:\s*|<\s*v\s*([^>]+)\s*>\s*)(.+?)(?:</v>)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val LRC_SPEAKER_COLON_REGEX = Regex(
        """^(?:\[([^\[\]:]{1,24})\]|([A-Za-z][A-Za-z0-9 .&'\-]{0,23}))\s*:\s+(.+)$""",
    )
    private val IGNORED_SECTION_LABELS = setOf(
        "intro", "verse", "verse 1", "verse 2", "verse 3", "chorus", "pre-chorus", "pre chorus",
        "post-chorus", "post chorus", "bridge", "outro", "hook", "refrain", "solo", "instrumental",
        "interlude", "break", "spoken", "note", "part", "part 1", "part 2",
    )

    fun resolveAgentSlot(
        rawAgent: String?,
        agentTypes: Map<String, String> = emptyMap(),
        primaryPersonAgents: MutableList<String>,
    ): Int {
        val id = rawAgent?.trim()?.takeIf { it.isNotEmpty() } ?: return 0
        val lower = id.lowercase()
        val type = agentTypes[id]?.lowercase()?.trim()
            ?: agentTypes[lower]?.lowercase()?.trim()
        if (type == "group" || type == "other" || lower in GROUP_TOKENS) {
            return 0
        }
        val vMatch = V_AGENT_REGEX.matchEntire(lower)
        if (vMatch != null && type.isNullOrEmpty() && primaryPersonAgents.isEmpty()) {
            val num = vMatch.groupValues[1].toIntOrNull() ?: 1
            return if (num <= 1) 0 else 1
        }
        if (primaryPersonAgents.isEmpty()) {
            primaryPersonAgents += id
            return 0
        }
        return if (primaryPersonAgents.first().equals(id, ignoreCase = true)) 0 else 1
    }

    data class ExplicitVoiceExtraction(
        val vocalist: Int?,
        val speakerName: String?,
        val strippedText: String,
    )

    fun extractExplicitVoiceTag(rawBody: String): ExplicitVoiceExtraction {
        val trimmed = rawBody.trimStart()
        val match = LRC_EXPLICIT_VOICE_REGEX.matchEntire(trimmed) ?: return ExplicitVoiceExtraction(null, null, rawBody)
        val numToken = match.groupValues[1].ifEmpty { match.groupValues[2] }
        val xmlVoiceToken = match.groupValues[3].trim()
        val body = match.groupValues[4].trimStart()
        return when {
            numToken.isNotEmpty() -> {
                val n = numToken.toIntOrNull() ?: 1
                ExplicitVoiceExtraction(if (n <= 1) 0 else 1, null, body)
            }
            xmlVoiceToken.isNotEmpty() -> {
                val vMatch = V_AGENT_REGEX.matchEntire(xmlVoiceToken)
                val slot = when {
                    xmlVoiceToken.lowercase() in GROUP_TOKENS -> 0
                    vMatch != null -> if ((vMatch.groupValues[1].toIntOrNull() ?: 1) <= 1) 0 else 1
                    xmlVoiceToken == "1" || xmlVoiceToken.equals("lead", ignoreCase = true) -> 0
                    xmlVoiceToken == "2" -> 1
                    else -> null
                }
                val speaker = if (slot == null) xmlVoiceToken else null
                ExplicitVoiceExtraction(slot, speaker, body)
            }
            else -> ExplicitVoiceExtraction(null, null, rawBody)
        }
    }

    fun extractCandidateSpeakerLabel(cleanText: String): Pair<String, String>? {
        val trimmed = cleanText.trim()
        val match = LRC_SPEAKER_COLON_REGEX.matchEntire(trimmed) ?: return null
        val label = match.groupValues[1].ifEmpty { match.groupValues[2] }.trim()
        val body = match.groupValues[3].trim()
        if (label.isEmpty() || body.isEmpty()) return null
        if (label.lowercase() in IGNORED_SECTION_LABELS) return null
        if (label.split(' ').count { it.isNotBlank() } > 3) return null
        return label to body
    }

    fun resolveNamedSpeakerSlot(
        speaker: String?,
        seenSpeakers: MutableList<String>,
    ): Int {
        val label = speaker?.trim()?.takeIf { it.isNotEmpty() } ?: return 0
        if (label.lowercase() in GROUP_TOKENS) return 0
        if (seenSpeakers.isEmpty()) {
            seenSpeakers += label
            return 0
        }
        return if (seenSpeakers.first().equals(label, ignoreCase = true)) 0 else 1
    }
}

sealed interface LyricsResult {
    data class Success(
        val lines: List<LyricLine>,
        val isSynced: Boolean,
        val isWordSynced: Boolean = false,
        val plainLyrics: String? = null,
        val isInstrumental: Boolean = false,
        val source: String? = null,
    ) : LyricsResult {
        val isRtl: Boolean get() = lines.any { it.isRtl } || isRtlText(plainLyrics)
    }

    data object Empty : LyricsResult
    data class Error(val message: String) : LyricsResult
}

@Singleton
class LyricsRepository @Inject constructor(
    private val betterLyricsApi: BetterLyricsApi,
    private val kugouApi: KugouLyricsApi,
    private val lrclibApi: LrclibLyricsApi,
    private val appleMusicApi: AppleMusicLyricsApi,
    private val neonSongLyricsApi: NeonSongLyricsApi,
    private val biniApi: BiniLyricsApi,
    private val simpMusicApi: SimpMusicLyricsApi,
    private val musixmatchApi: MusixmatchLyricsApi,
    private val settingsPreferences: com.neonsong.app.data.local.SettingsPreferences,
    private val downloadedTrackDao: dagger.Lazy<com.neonsong.app.data.local.db.DownloadedTrackDao>,
) {
    private val cache = ConcurrentHashMap<String, LyricsResult>()
    private val lookups = SharedLyricsLookups()
    private val misses = CatalogueMisses()
    private val recentAttempts = CatalogueMisses()
    private var providerHealth = LyricsProviderHealthTracker()
    private val isrcCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>): Boolean = size > 128
    }

    internal constructor(
        betterLyricsApi: BetterLyricsApi,
        kugouApi: KugouLyricsApi,
        lrclibApi: LrclibLyricsApi,
        appleMusicApi: AppleMusicLyricsApi,
        neonSongLyricsApi: NeonSongLyricsApi,
        biniApi: BiniLyricsApi,
        simpMusicApi: SimpMusicLyricsApi,
        musixmatchApi: MusixmatchLyricsApi,
        settingsPreferences: com.neonsong.app.data.local.SettingsPreferences,
        downloadedTrackDao: dagger.Lazy<com.neonsong.app.data.local.db.DownloadedTrackDao>,
        providerHealth: LyricsProviderHealthTracker,
    ) : this(
        betterLyricsApi,
        kugouApi,
        lrclibApi,
        appleMusicApi,
        neonSongLyricsApi,
        biniApi,
        simpMusicApi,
        musixmatchApi,
        settingsPreferences,
        downloadedTrackDao,
    ) {
        this.providerHealth = providerHealth
    }

    private fun rememberIsrc(videoId: String?, isrc: String?) {
        if (videoId.isNullOrBlank() || isrc.isNullOrBlank()) return
        synchronized(isrcCache) { isrcCache[videoId] = isrc }
    }

    suspend fun getLyrics(
        title: String,
        artist: String,
        album: String? = null,
        durationSeconds: Int? = null,
        forceRefresh: Boolean = false,
        wordByWord: Boolean = true,
        videoId: String? = null,
        isrc: String? = null,
        onPartialResult: suspend (LyricsResult.Success) -> Unit = {},
    ): LyricsResult = withContext(Dispatchers.Default) {
        val preferred = try {
            settingsPreferences.settings.first().lyricsProvider
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            LyricsProvider.LOCAL
        }
        val effectiveVideoId = videoId?.trim()?.takeIf { it.isNotBlank() }
        val cacheKey = "${effectiveVideoId ?: ""}|${artist.trim().lowercase()}|${title.trim().lowercase()}|${album?.trim()?.lowercase()}|$durationSeconds|$wordByWord|${preferred.id}|${isrc.orEmpty()}"
        // Bounded: a long session must not grow this map without limit.
        // Eviction is coarse (oldest-first is untracked); a miss re-fetches
        // in milliseconds, so dropping hot entries only costs one fetch.
        if (cache.size > 320) {
            runCatching { cache.keys.take(64).forEach { cache.remove(it) } }
        }
        if (!forceRefresh) {
            cache[cacheKey]?.let { return@withContext it }
            if (recentAttempts.contains(cacheKey)) {
                return@withContext LyricsResult.Error("Lyrics lookup was inconclusive. Try again.")
            }
        }

        lookups.run(cacheKey, onPartialResult) { partial ->
            val result = resolveLyrics(title, artist, album, durationSeconds, wordByWord, effectiveVideoId,
                isrc, preferred, forceRefresh, partial)
            if (result is LyricsResult.Success) cache[cacheKey] = result
            else if (forceRefresh) cache.remove(cacheKey)
            // Briefly suppress repeated multi-provider misses. Explicit refresh always bypasses this.
            if (wordByWord && preferred == LyricsProvider.AUTO) {
                recentAttempts.record(cacheKey, if (result is LyricsResult.Error) LyricsResult.Empty else result)
            }
            result
        }
    }

    /**
     * Zero-network lookup checking only in-memory cache and offline downloads
     * so AutoMix vocal protection never triggers background provider requests.
     */
    suspend fun peekCachedOrOfflineSyncedLyrics(
        title: String,
        artist: String,
        videoId: String? = null,
    ): LyricsResult.Success? = withContext(Dispatchers.IO) {
        val cleanVideoId = videoId?.trim()?.takeIf { it.isNotBlank() }
        val normArtist = artist.trim().lowercase()
        val normTitle = title.trim().lowercase()
        val cacheHit = cache.entries.firstOrNull { (k, v) ->
            v is LyricsResult.Success && v.isSynced && (
                (cleanVideoId != null && k.startsWith("$cleanVideoId|")) ||
                    k.contains("|$normArtist|$normTitle|")
                )
        }?.value as? LyricsResult.Success
        if (cacheHit != null) return@withContext cacheHit

        val localTrack = runCatching {
            val dao = downloadedTrackDao.get()
            val track = dao.findByTitleAndArtist(title, artist)
                ?: dao.findByTrackKey("${normArtist}_${normTitle}")
                ?: run {
                    val ct = LrclibLyricsApi.cleanTrackTitle(title)
                    val ca = LrclibLyricsApi.cleanArtistName(artist)
                    if (ct != title || ca != artist) dao.findByTitleAndArtist(ct, ca) else null
                }
            track?.let { t ->
                if (t.syncedLyrics.isNullOrBlank() && !t.lrcFilePath.isNullOrBlank()) {
                    val lrcFile = java.io.File(t.lrcFilePath)
                    if (lrcFile.exists() && lrcFile.length() > 0) {
                        val diskSynced = runCatching { lrcFile.readText() }.getOrNull()
                        if (!diskSynced.isNullOrBlank()) return@let t.copy(syncedLyrics = diskSynced)
                    }
                }
                t
            }
        }.getOrNull()
        val syncedRaw = localTrack?.syncedLyrics?.takeIf { it.isNotBlank() } ?: return@withContext null
        val lines = parseLrc(syncedRaw)
        if (lines.isEmpty()) return@withContext null
        LyricsResult.Success(
            lines = lines,
            isSynced = true,
            isWordSynced = lines.any { it.hasSyllables },
            plainLyrics = localTrack.plainLyrics,
            isInstrumental = false,
            source = "Downloaded Lyrics (LRC)",
        )
    }

    private suspend fun resolveLyrics(
        title: String, artist: String, album: String?, durationSeconds: Int?, wordByWord: Boolean,
        effectiveVideoId: String?, isrc: String?, preferred: LyricsProvider,
        forceRefresh: Boolean, onPartialResult: suspend (LyricsResult.Success) -> Unit,
    ): LyricsResult = withContext(Dispatchers.Default) {
        var localLyrics: LyricsResult.Success? = null
        run {
            // 0. LOCAL OFFLINE: Check if this track is downloaded with embedded or saved lyrics.
            // "Artist - Title" and "Title (feat. X)" variants must still hit the
            // same row, otherwise a correct offline copy is skipped and a
            // wrong online hit is served instead.
            val localTrack = withContext(Dispatchers.IO) {
                runCatching {
                    val dao = downloadedTrackDao.get()
                    val track = dao.findByTitleAndArtist(title, artist)
                        ?: dao.findByTrackKey("${artist.lowercase()}_${title.lowercase()}")
                        ?: run {
                            val ct = LrclibLyricsApi.cleanTrackTitle(title)
                            val ca = LrclibLyricsApi.cleanArtistName(artist)
                            if (ct != title || ca != artist) dao.findByTitleAndArtist(ct, ca) else null
                        }
                    track?.let { t ->
                        if (t.syncedLyrics.isNullOrBlank() && !t.lrcFilePath.isNullOrBlank()) {
                            val lrcFile = java.io.File(t.lrcFilePath)
                            if (lrcFile.exists() && lrcFile.length() > 0) {
                                val diskSynced = runCatching { lrcFile.readText() }.getOrNull()
                                if (!diskSynced.isNullOrBlank()) {
                                    return@let t.copy(syncedLyrics = diskSynced)
                                }
                            }
                        }
                        t
                    }
                }.getOrNull()
            }
            if (localTrack != null && (localTrack.hasLyrics || !localTrack.plainLyrics.isNullOrBlank() || !localTrack.syncedLyrics.isNullOrBlank() || !localTrack.lrcFilePath.isNullOrBlank())) {
                val synced = localTrack.syncedLyrics
                if (!synced.isNullOrBlank()) {
                    val lines = parseLrc(synced)
                    if (lines.isNotEmpty()) {
                        val result = LyricsResult.Success(
                            lines = lines,
                            isSynced = true,
                            isWordSynced = lines.any { it.hasSyllables },
                            plainLyrics = localTrack.plainLyrics,
                            isInstrumental = false,
                            source = "Downloaded Lyrics (LRC)",
                        )
                        if (!wordByWord || result.isWordSynced) return@withContext result
                        localLyrics = result
                        onPartialResult(result)
                        return@run
                    }
                }
                val plain = localTrack.plainLyrics
                if (!plain.isNullOrBlank()) {
                    val result = LyricsResult.Success(
                        lines = emptyList(),
                        isSynced = false,
                        isWordSynced = false,
                        plainLyrics = plain.trim(),
                        isInstrumental = false,
                        source = "Downloaded Lyrics (Plain)",
                    )
                    if (!wordByWord || result.isWordSynced) return@withContext result
                    localLyrics = result
                    onPartialResult(result)
                }
            }
        }

        if (preferred == LyricsProvider.LOCAL) return@withContext localLyrics ?: LyricsResult.Empty

        // Opt-in providers are exclusive. Auto stops as soon as a usable result arrives.
        val sources = when {
            preferred.isWordProvider -> listOf(preferred)
            preferred == LyricsProvider.AUTO && wordByWord ->
                listOf(LyricsProvider.NEONSONG, LyricsProvider.APPLE_MUSIC, LyricsProvider.SIMP_MUSIC)
            else -> emptyList()
        }
        val recordingIsrc = isrc?.takeIf { it.isNotBlank() }
            ?: effectiveVideoId?.let { synchronized(isrcCache) { isrcCache[it] } }
        val found = withTimeoutOrNull(WORD_LOOKUP_TIMEOUT_MS) {
            for (source in sources) {
                val hit = fetchPreferredWord(source, title, artist, album, durationSeconds,
                    effectiveVideoId, recordingIsrc) ?: continue
                return@withTimeoutOrNull hit
            }
            null
        }
        if (found != null) return@withContext found
        if (preferred.isWordProvider) return@withContext localLyrics ?: LyricsResult.Empty
        localLyrics?.takeIf { it.isSynced }?.let { return@withContext it }

        var catalogueAnswered = false
        val catalogueKey = "${artist.trim().lowercase()}|${title.trim().lowercase()}|${album.orEmpty().trim().lowercase()}|$durationSeconds"
        suspend fun catalogue(): LyricsResult.Success? {
            if (!forceRefresh && misses.contains(catalogueKey)) {
                catalogueAnswered = true
                return null
            }
            if (!providerHealth.isAvailable(LyricsProviderId.LRCLIB)) {
                return null
            }
            return try {
                runWithProviderHealth(LyricsProviderId.LRCLIB, LRCLIB_TIMEOUT_MS) {
                    val hit = fetchFromLrclib(title, artist, album, durationSeconds)
                    catalogueAnswered = title.isNotBlank() && artist.isNotBlank()
                    if (catalogueAnswered) misses.record(catalogueKey, hit ?: LyricsResult.Empty)
                    hit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        catalogue() ?: localLyrics ?: if (catalogueAnswered && (!wordByWord || preferred == LyricsProvider.LRCLIB)) {
            LyricsResult.Empty
        } else {
            LyricsResult.Error("Lyrics lookup was inconclusive. Try again.")
        }
    }

    private suspend fun fetchFromLrclib(
        title: String,
        artist: String,
        album: String?,
        durationSeconds: Int?,
    ): LyricsResult.Success? {
        val lrclibRecord = lrclibApi.fetchLyrics(title, artist, album, durationSeconds) ?: return null

        if (lrclibRecord.instrumental == true) {
            return LyricsResult.Success(
                lines = emptyList(),
                isSynced = false,
                isWordSynced = false,
                plainLyrics = null,
                isInstrumental = true,
                source = "LRCLIB (Instrumental)",
            )
        }

        val synced = lrclibRecord.syncedLyrics
        if (!synced.isNullOrBlank()) {
            val lines = parseLrc(synced)
            if (lines.isNotEmpty()) {
                val wordSynced = lines.any { it.hasSyllables }
                return LyricsResult.Success(
                    lines = lines,
                    isSynced = true,
                    isWordSynced = wordSynced,
                    plainLyrics = lrclibRecord.plainLyrics,
                    isInstrumental = false,
                    source = if (wordSynced) "LRCLIB (Word-Sync)" else "LRCLIB (Line-Sync)",
                )
            }
        }

        val plain = lrclibRecord.plainLyrics
        if (!plain.isNullOrBlank()) {
            return LyricsResult.Success(
                lines = emptyList(),
                isSynced = false,
                isWordSynced = false,
                plainLyrics = plain.trim(),
                isInstrumental = false,
                source = "LRCLIB (Plain)",
            )
        }
        return null
    }

    private suspend fun fetchPreferredWord(
        preferred: LyricsProvider,
        title: String,
        artist: String,
        album: String?,
        durationSeconds: Int?,
        videoId: String?,
        isrc: String?,
    ): LyricsResult.Success? = when (preferred) {
        LyricsProvider.NEONSONG ->
            fetchWordFromNeonSong(title, artist, album, durationSeconds, isrc, videoId)
        LyricsProvider.APPLE_MUSIC ->
            fetchWordFromAppleMusic(title, artist, album, durationSeconds)
        LyricsProvider.BETTER_LYRICS ->
            fetchWordFromBetterLyrics(title, artist, album, durationSeconds)
        LyricsProvider.KUGOU ->
            fetchWordFromKugou(title, artist, durationSeconds)
        LyricsProvider.SIMP_MUSIC ->
            fetchWordFromSimpMusic(videoId, durationSeconds)
        LyricsProvider.MUSIXMATCH ->
            fetchWordFromMusixmatch(title, artist, durationSeconds)
        LyricsProvider.BINI_LYRICS ->
            fetchWordFromBini(title, artist, album, durationSeconds, isrc, null, videoId)
        else -> null
    }

    private suspend fun <T> runWithProviderHealth(
        providerId: LyricsProviderId,
        timeoutMs: Long,
        block: suspend () -> T?,
    ): T? {
        if (!providerHealth.isAvailable(providerId)) return null
        val observer = com.neonsong.app.data.artwork.LyricsHttpOutcomeObserver { outcome ->
            providerHealth.recordOutcome(providerId, outcome)
        }
        return try {
            withContext(observer) {
                withTimeout(timeoutMs) {
                    block()
                }
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            providerHealth.recordTimeout(providerId)
            null
        }
    }

    private suspend fun fetchWordFromNeonSong(
        title: String,
        artist: String,
        album: String?,
        durationSeconds: Int?,
        isrc: String?,
        videoId: String? = null,
    ): LyricsResult.Success? {
        return try {
            runWithProviderHealth(LyricsProviderId.NEONSONG, PROVIDER_TIMEOUT_MS) {
                val searchTitle = forSearchTitle(title)
                val searchArtist = forSearchArtist(artist)
                val hit = neonSongLyricsApi.fetchLyricsWithIsrc(
                    searchTitle,
                    searchArtist,
                    album,
                    durationSeconds,
                    isrc,
                ) ?: if ((searchTitle != title || searchArtist != artist) &&
                    providerHealth.isAvailable(LyricsProviderId.NEONSONG)
                ) {
                    neonSongLyricsApi.fetchLyricsWithIsrc(
                        title,
                        artist,
                        album,
                        durationSeconds,
                        isrc,
                    )
                } else {
                    null
                }
                val (foundIsrc, res) = hit ?: return@runWithProviderHealth null

                foundIsrc?.takeIf { it.isNotBlank() }?.let { rememberIsrc(videoId, it) }
                res.takeIf { it.isInstrumental || plausibleDuration(it.lines, durationSeconds) }
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun fetchWordFromAppleMusic(
        title: String,
        artist: String,
        album: String?,
        durationSeconds: Int?,
    ): LyricsResult.Success? {
        return try {
            runWithProviderHealth(LyricsProviderId.APPLE_MUSIC, PROVIDER_TIMEOUT_MS) {
                appleMusicApi.fetchLyrics(title, artist, album, durationSeconds)
                    // Like every other fuzzy provider: a same-title wrong-cut
                    // timeline must not win the race on speed alone.
                    ?.takeIf { it.isInstrumental || plausibleDuration(it.lines, durationSeconds) }
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun fetchWordFromBini(
        title: String,
        artist: String,
        album: String?,
        durationSeconds: Int?,
        isrc: String?,
        hit: BiniHit?,
        videoId: String?,
        allowIdentify: Boolean = true,
    ): LyricsResult.Success? {
        try {
            return runWithProviderHealth(LyricsProviderId.BINI, PROVIDER_TIMEOUT_MS) {
                val resolvedHit = hit ?: if (allowIdentify) {
                    runCatching {
                        biniApi.identify(forSearchTitle(title), forSearchArtist(artist), durationSeconds, album, isrc)
                    }.getOrNull()
                } else {
                    null
                } ?: return@runWithProviderHealth null
                val (foundIsrc, lines) = biniApi.fetchLinesFor(resolvedHit) ?: return@runWithProviderHealth null
                rememberIsrc(videoId, foundIsrc ?: resolvedHit.isrc)
                if (lines.isEmpty()) return@runWithProviderHealth null
                if (!plausibleDuration(lines, durationSeconds)) return@runWithProviderHealth null
                val hasWordTiming = lines.any { it.hasSyllables }
                LyricsResult.Success(
                    lines = lines,
                    isSynced = true,
                    isWordSynced = hasWordTiming,
                    plainLyrics = lines.joinToString("\n") { it.text },
                    isInstrumental = false,
                    source = if (hasWordTiming) "Syllable-Sync (Word-Sync)" else "Syllable-Sync (Line-Sync)",
                )
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
        }
        return null
    }

    private suspend fun fetchWordFromSimpMusic(
        videoId: String?,
        durationSeconds: Int?,
    ): LyricsResult.Success? {
        try {
            return runWithProviderHealth(LyricsProviderId.SIMP_MUSIC, PROVIDER_TIMEOUT_MS) {
                val lines = simpMusicApi.fetchLyrics(videoId, durationSeconds)
                if (!lines.isNullOrEmpty() && plausibleDuration(lines, durationSeconds)) {
                    val hasWordTiming = lines.any { it.hasSyllables }
                    LyricsResult.Success(
                        lines = lines,
                        isSynced = true,
                        isWordSynced = hasWordTiming,
                        plainLyrics = lines.joinToString("\n") { it.text },
                        isInstrumental = false,
                        source = if (hasWordTiming) "Video-Match (Word-Sync)" else "Video-Match (Line-Sync)",
                    )
                } else {
                    null
                }
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
        }
        return null
    }

    private suspend fun fetchWordFromMusixmatch(
        title: String,
        artist: String,
        durationSeconds: Int?,
    ): LyricsResult.Success? {
        try {
            return runWithProviderHealth(LyricsProviderId.MUSIXMATCH, PROVIDER_TIMEOUT_MS) {
                val lines = musixmatchApi.fetchLyrics(title, artist, durationSeconds)
                if (!lines.isNullOrEmpty() && plausibleDuration(lines, durationSeconds)) {
                    // Server fuzzy-matches with no usable candidate identity:
                    // reject wrong-cut timelines before they poison line-sync.
                    LyricsResult.Success(
                        lines = lines,
                        isSynced = true,
                        isWordSynced = lines.any { it.hasSyllables },
                        plainLyrics = lines.joinToString("\n") { it.text },
                        isInstrumental = false,
                        source = "Catalog (Line-Sync)",
                    )
                } else {
                    null
                }
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
        }
        return null
    }

    private suspend fun fetchWordFromBetterLyrics(
        title: String,
        artist: String,
        album: String? = null,
        durationSeconds: Int? = null,
    ): LyricsResult.Success? {
        try {
            return runWithProviderHealth(LyricsProviderId.BETTER, PROVIDER_TIMEOUT_MS) {
                val searchTitle = forSearchTitle(title)
                val searchArtist = forSearchArtist(artist)
                val betterLines = betterLyricsApi.fetchWordLyrics(
                    searchTitle,
                    searchArtist,
                    durationSeconds,
                    album,
                ) ?: if ((searchTitle != title || searchArtist != artist) &&
                    providerHealth.isAvailable(LyricsProviderId.BETTER)
                ) {
                    betterLyricsApi.fetchWordLyrics(title, artist, durationSeconds, album)
                } else {
                    null
                }
                if (!betterLines.isNullOrEmpty() && plausibleDuration(betterLines, durationSeconds)) {
                    // TTML carries no candidate identity: duration plausibility only.
                    val hasWordTiming = betterLines.any { it.hasSyllables }
                    LyricsResult.Success(
                        lines = betterLines,
                        isSynced = true,
                        isWordSynced = hasWordTiming,
                        plainLyrics = betterLines.joinToString("\n") { it.text },
                        isInstrumental = false,
                        source = if (hasWordTiming) "BetterLyrics (Word-Sync)" else "BetterLyrics (Line-Sync)",
                    )
                } else {
                    null
                }
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
        }
        return null
    }

    private suspend fun fetchWordFromKugou(
        title: String,
        artist: String,
        durationSeconds: Int?,
    ): LyricsResult.Success? {
        try {
            return runWithProviderHealth(LyricsProviderId.KUGOU, PROVIDER_TIMEOUT_MS) {
                val kugouLines = kugouApi.fetchWordLyrics(title, artist, durationSeconds)
                if (!kugouLines.isNullOrEmpty() && plausibleDuration(kugouLines, durationSeconds)) {
                    val hasWordTiming = kugouLines.any { it.hasSyllables }
                    LyricsResult.Success(
                        lines = kugouLines,
                        isSynced = true,
                        isWordSynced = hasWordTiming,
                        plainLyrics = kugouLines.joinToString("\n") { it.text },
                        isInstrumental = false,
                        source = "Kugou KRC (Word-Sync)",
                    )
                } else {
                    null
                }
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Exception) {
        }
        return null
    }

    companion object {
        /**
         * Edge-to-edge timing normalization: overlapping rows are the reason
         * two lines light up at once around a boundary or a highlight jumps.
         * Only shrinks overlaps — exact data passes through untouched:
         * exact-duplicate stamps collapse, a line ending past the next
         * line's start is pulled back to it, and every syllable is capped
         * at the next syllable's start and its own line end. Idempotent.
         */
        fun normalizeLyricTiming(lines: List<LyricLine>): List<LyricLine> {
            if (lines.isEmpty()) return lines
            val sorted = lines.sortedBy { it.timeMs }
            // Exact duplicates (same stamp, same words) keep the first copy.
            val deduped = mutableListOf<LyricLine>()
            sorted.forEach { line ->
                val prev = deduped.lastOrNull()
                if (prev != null && prev.timeMs == line.timeMs &&
                    prev.text.trim() == line.text.trim() &&
                    prev.syllables.size == line.syllables.size
                ) {
                    return@forEach
                }
                deduped += line
            }
            return deduped.mapIndexed { index, line ->
                val nextStart = deduped.getOrNull(index + 1)?.timeMs
                var duration = line.durationMs
                if (duration > 0 && nextStart != null && nextStart > line.timeMs &&
                    line.timeMs + duration > nextStart
                ) {
                    duration = nextStart - line.timeMs
                }
                val lineEnd = if (duration > 0) line.timeMs + duration else {
                    line.syllables.maxOfOrNull { it.timeMs + it.durationMs }
                        ?: line.transliterationSyllables.maxOfOrNull { it.timeMs + it.durationMs }
                        ?: line.timeMs
                }
                fun clampSyllables(units: List<LyricSyllable>): List<LyricSyllable> {
                    if (units.size < 2 && (units.isEmpty() || units.first().timeMs + units.first().durationMs <= lineEnd)) {
                        return units
                    }
                    val ordered = units.sortedBy { it.timeMs }
                    return ordered.mapIndexed { si, syl ->
                        val nextSylStart = ordered.getOrNull(si + 1)?.timeMs
                        var end = syl.timeMs + syl.durationMs
                        if (nextSylStart != null && nextSylStart > syl.timeMs && end > nextSylStart) {
                            end = nextSylStart
                        }
                        if (lineEnd > syl.timeMs && end > lineEnd) end = lineEnd
                        if (end < syl.timeMs) end = syl.timeMs
                        if (end - syl.timeMs != syl.durationMs) syl.copy(durationMs = end - syl.timeMs) else syl
                    }
                }
                val syllables = clampSyllables(line.syllables)
                val translit = clampSyllables(line.transliterationSyllables)
                if (duration != line.durationMs || syllables !== line.syllables || translit !== line.transliterationSyllables) {
                    line.copy(durationMs = duration, syllables = syllables, transliterationSyllables = translit)
                } else line
            }
        }

        /**
         * Duration plausibility for providers whose responses carry no
         * candidate identity (BetterLyrics): the server
         * fuzzy-matches, so a same-title wrong-artist hit is otherwise
         * undetectable client-side. The lyric timeline must roughly fit the
         * track: reject timelines running 45s+ past the end, or covering
         * under half of a track while missing 90s+ (wrong shorter song).
         * Lenient by design — outros/skits legitimately end early.
         */
        fun plausibleDuration(lines: List<LyricLine>, durationSeconds: Int?): Boolean {
            if (durationSeconds == null || durationSeconds <= 0) return true
            if (lines.size < 3) return true
            val expectedMs = durationSeconds * 1000L
            if (expectedMs < 60_000L) return true
            val endMs = lines.maxOfOrNull { line ->
                val sylEnd = line.syllables.maxOfOrNull { it.timeMs + it.durationMs } ?: 0L
                maxOf(line.timeMs + line.durationMs, sylEnd, line.timeMs)
            } ?: return true
            if (endMs <= 0L) return true
            if (endMs > expectedMs + 45_000L) return false
            if (endMs < expectedMs * 0.5 && expectedMs - endMs > 90_000L) return false
            return true
        }

        private val TIMESTAMP_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{2,3}))?\]""")
        private val WORD_STAMP_REGEX = Regex("""<(\d{1,3}):(\d{2})[.:](\d{2,3})>""")
        private val OFFSET_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*\]""", RegexOption.IGNORE_CASE)
        /**
         * Backing vocals in LRC have no role markup — convention is a fully
         * parenthesized row ("(ooh, yeah)"). Dots/brackets are timestamps,
         * never vocals, so only parens count.
         */
        fun isBackgroundVocalText(text: String): Boolean {
            val t = text.trim()
            if (t.length < 3 || !t.startsWith('(') || !t.endsWith(')')) return false
            var depth = 0
            for (i in t.indices) {
                when (t[i]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                if (depth == 0) return i == t.lastIndex
            }
            return false
        }

        /** Display form of a backing row: one outer paren pair off, inners kept. */
        fun stripBackgroundParens(text: String): String =
            if (isBackgroundVocalText(text)) {
                val t = text.trim()
                t.substring(1, t.length - 1).trim()
            } else text

        /** A row whose every syllable is backing — renders dim, never as lead. */
        fun LyricLine.isBackgroundLine(): Boolean =
            syllables.isNotEmpty() && syllables.all { it.isBackground }

        /** Terminal punctuation: a row ending here never continues below it. */
        private val TERMINAL_PUNCT = setOf('.', '?', '!', '…', '。', '？', '！', '।', '॥', '؛', '؟', '。')
        private const val CONTINUATION_GAP_WORD_MS = 1000L
        private const val CONTINUATION_GAP_LINE_MS = 400L
        private const val CONTINUATION_MAX_SPAN_MS = 8000L
        private const val CONTINUATION_MAX_CHARS = 140

        /**
         * Groups continuation rows: a row that picks up within a breath of
         * the previous row's end (and the previous row doesn't end with
         * terminal punctuation) is one phrase split across timestamps, so
         * the two merge into a single visual group instead of two
         * constant-gapped rows. Word-sync pairs keep per-word timing, so
         * the karaoke fill stays truthful; line-sync pairs only merge on a
         * tiny gap where the early highlight is negligible. Backing rows,
         * blanks and ♪ markers never merge. Bounded: no chaining past a
         * span/text cap, overlaps/duets never merge (gap < 0).
         */
        fun mergeContinuationLines(lines: List<LyricLine>): List<LyricLine> {
            if (lines.size < 2) return lines
            val out = mutableListOf<LyricLine>()
            var cur: LyricLine? = null
            fun flush() {
                cur?.let(out::add)
                cur = null
            }
            for (line in lines) {
                val c = cur
                if (c == null) {
                    cur = line
                    continue
                }
                val cEnd = c.timeMs + c.durationMs
                val nEnd = line.timeMs + line.durationMs
                val gap = line.timeMs - cEnd
                val bothWordSync = c.hasSyllables && line.hasSyllables
                val gapCap = if (bothWordSync) CONTINUATION_GAP_WORD_MS else CONTINUATION_GAP_LINE_MS
                val canMerge = !c.isBackgroundLine() && !line.isBackgroundLine() &&
                    c.vocalist == line.vocalist &&
                    c.text.isNotBlank() && line.text.isNotBlank() &&
                    c.text.trim() != "♪" && line.text.trim() != "♪" &&
                    gap in 0..gapCap &&
                    c.text.trimEnd().lastOrNull() !in TERMINAL_PUNCT &&
                    (nEnd - c.timeMs) <= CONTINUATION_MAX_SPAN_MS &&
                    (c.text.length + 1 + line.text.length) <= CONTINUATION_MAX_CHARS
                if (!canMerge) {
                    flush()
                    cur = line
                    continue
                }
                cur = c.copy(
                    durationMs = (maxOf(cEnd, nEnd) - c.timeMs).coerceAtLeast(0L),
                    text = (c.text.trimEnd() + " " + line.text.trimStart()).trim(),
                    syllables = (c.syllables + line.syllables).sortedBy { it.timeMs },
                    transliteration = listOfNotNull(
                        c.transliteration?.takeIf { it.isNotBlank() },
                        line.transliteration?.takeIf { it.isNotBlank() },
                    ).joinToString(" ").takeIf { it.isNotBlank() },
                    transliterationSyllables = (c.transliterationSyllables + line.transliterationSyllables)
                        .sortedBy { it.timeMs },
                )
            }
            flush()
            return out
        }
        private const val WORD_LOOKUP_TIMEOUT_MS = 6_000L
        /** Bounded per-provider budget so hanging sockets abort promptly via Call.cancel(). */
        internal const val PROVIDER_TIMEOUT_MS = 4_000L
        internal const val LRCLIB_TIMEOUT_MS = 4_500L


        private val SEARCH_WHITESPACE = Regex("""\s+""")
        private val SEARCH_CREDITS = listOf(
            Regex("""\s*[(\[]\s*(feat|ft|featuring|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE),
            Regex("""\s+(feat|ft|featuring)\.?\s+.*$""", RegexOption.IGNORE_CASE),
            Regex(
                """\s*[(\[]\s*(official\s*)?(music\s*)?""" +
                    """(video|audio|visuali[sz]er|lyrics?\s*video|lyrics?|m/?v|hd|hq|4k|full\s*song)""" +
                    """\s*[)\]]""",
                RegexOption.IGNORE_CASE,
            ),
            Regex("""\s*[(\[]\s*official\s*[)\]]""", RegexOption.IGNORE_CASE),
        )

        fun forSearchTitle(raw: String): String {
            var name = raw
            SEARCH_CREDITS.forEach { pattern -> name = pattern.replace(name, " ") }
            return name.replace(SEARCH_WHITESPACE, " ").trim().trimEnd(',', '-', '–', '—').trim()
                .ifBlank { raw.trim() }
        }

        fun forSearchArtist(raw: String): String =
            raw.removeSuffix(" - Topic").trim().ifBlank { raw.trim() }

        fun decodeEntities(raw: String): String {
            if ('&' !in raw) return raw
            var out = raw
            out = out.replace(Regex("&#x([0-9a-fA-F]+);")) {
                runCatching { it.groupValues[1].toInt(16).toChar().toString() }.getOrDefault(it.value)
            }
            out = out.replace(Regex("&#(\\d+);")) {
                runCatching { it.groupValues[1].toInt().toChar().toString() }.getOrDefault(it.value)
            }
            out = out.replace("&nbsp;", " ")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&")
            return out
        }

        private fun stampToMs(minutes: Long, seconds: Long, fractionStr: String): Long {
            val fractionMs = when (fractionStr.length) {
                2 -> (fractionStr.toLongOrNull() ?: 0L) * 10
                3 -> fractionStr.toLongOrNull() ?: 0L
                1 -> (fractionStr.toLongOrNull() ?: 0L) * 100
                else -> 0L
            }
            return (minutes * 60 * 1000) + (seconds * 1000) + fractionMs
        }

        private fun parseWordRuns(body: String, lineStartMs: Long, lineEndMs: Long?): List<LyricSyllable> {
            val marks = WORD_STAMP_REGEX.findAll(body).toList()
            if (marks.isEmpty()) return emptyList()
            data class Run(val startMs: Long, val text: String)
            val runs = marks.mapIndexed { index, mark ->
                val until = marks.getOrNull(index + 1)?.range?.first ?: body.length
                val startMs = stampToMs(
                    mark.groupValues[1].toLongOrNull() ?: 0L,
                    mark.groupValues[2].toLongOrNull() ?: 0L,
                    mark.groupValues[3],
                )
                Run(startMs, body.substring(mark.range.last + 1, until))
            }
            val words = mutableListOf<LyricSyllable>()
            runs.forEachIndexed { index, run ->
                val text = decodeEntities(run.text).trim()
                if (text.isBlank()) return@forEachIndexed
                val endMs = runs.getOrNull(index + 1)?.startMs
                    ?: lineEndMs
                    ?: (run.startMs + 800L)
                words += LyricSyllable(
                    timeMs = run.startMs.coerceAtLeast(0L),
                    durationMs = (endMs - run.startMs).coerceAtLeast(0L),
                    text = text,
                )
            }
            return words
        }

        fun parseLrc(lrcContent: String): List<LyricLine> {
            data class Raw(val timeMs: Long, val body: String)
            data class PreparedRaw(
                val timeMs: Long,
                val cleanText: String,
                val words: List<LyricSyllable>,
                val explicitVocalist: Int?,
                val explicitSpeakerName: String?,
                val colonSpeaker: Pair<String, String>?,
            )
            val raws = mutableListOf<Raw>()
            var offsetMs = 0L

            for (line in lrcContent.lines()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue

                val offsetMatch = OFFSET_REGEX.find(trimmed)
                if (offsetMatch != null) {
                    offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                    continue
                }

                val matches = TIMESTAMP_REGEX.findAll(trimmed).toList()
                if (matches.isEmpty()) continue

                val body = trimmed.replace(TIMESTAMP_REGEX, "")
                for (match in matches) {
                    val totalMs = stampToMs(
                        match.groupValues[1].toLongOrNull() ?: 0L,
                        match.groupValues[2].toLongOrNull() ?: 0L,
                        match.groupValues.getOrNull(3).orEmpty(),
                    ) + offsetMs
                    raws += Raw(totalMs.coerceAtLeast(0L), body)
                }
            }
            raws.sortBy { it.timeMs }

            val prepared = ArrayList<PreparedRaw>(raws.size)
            val colonSpeakers = LinkedHashSet<String>()
            var colonLineCount = 0
            raws.forEachIndexed { index, raw ->
                val nextStart = raws.getOrNull(index + 1)?.timeMs
                val voiceTag = DuetVocalistHelper.extractExplicitVoiceTag(raw.body)
                val bodyText = voiceTag.strippedText
                val cleanText = decodeEntities(bodyText.replace(WORD_STAMP_REGEX, "").trim())
                val words = parseWordRuns(bodyText, raw.timeMs, nextStart)
                val colonCandidate = if (voiceTag.vocalist == null && voiceTag.speakerName == null) {
                    DuetVocalistHelper.extractCandidateSpeakerLabel(cleanText)
                } else null
                if (colonCandidate != null) {
                    colonSpeakers += colonCandidate.first.lowercase()
                    colonLineCount++
                }
                prepared += PreparedRaw(
                    timeMs = raw.timeMs,
                    cleanText = cleanText,
                    words = words,
                    explicitVocalist = voiceTag.vocalist,
                    explicitSpeakerName = voiceTag.speakerName,
                    colonSpeaker = colonCandidate,
                )
            }

            val useColonSpeakers = colonSpeakers.size >= 2 && colonLineCount >= 3
            val seenSpeakers = mutableListOf<String>()
            val result = mutableListOf<LyricLine>()

            prepared.forEachIndexed { index, item ->
                val nextStart = prepared.getOrNull(index + 1)?.timeMs
                val vocalist = when {
                    item.explicitVocalist != null -> item.explicitVocalist
                    item.explicitSpeakerName != null ->
                        DuetVocalistHelper.resolveNamedSpeakerSlot(item.explicitSpeakerName, seenSpeakers)
                    useColonSpeakers && item.colonSpeaker != null ->
                        DuetVocalistHelper.resolveNamedSpeakerSlot(item.colonSpeaker.first, seenSpeakers)
                    else -> 0
                }
                val cleanText = if (useColonSpeakers && item.colonSpeaker != null) {
                    item.colonSpeaker.second
                } else {
                    item.cleanText
                }
                val words = if (useColonSpeakers && item.colonSpeaker != null && item.words.isNotEmpty()) {
                    val label = item.colonSpeaker.first
                    val firstText = item.words.first().text
                    val prefixRegex = Regex("""^\[?\Q$label\E\]?\s*:\s*""", RegexOption.IGNORE_CASE)
                    val trimmedFirst = prefixRegex.replaceFirst(firstText, "").trim()
                    if (trimmedFirst != firstText) {
                        if (trimmedFirst.isEmpty()) item.words.drop(1)
                        else listOf(item.words.first().copy(text = trimmedFirst)) + item.words.drop(1)
                    } else item.words
                } else {
                    item.words
                }

                // Backing vocals ride as dim rows, never bright lead rows.
                val isBg = isBackgroundVocalText(cleanText)
                val displayText = if (isBg) stripBackgroundParens(cleanText) else cleanText
                if (words.isNotEmpty()) {
                    val lineStart = minOf(item.timeMs, words.first().timeMs)
                    val joined = words.joinToString(" ") { it.text }
                    // Keep the author spacing when the plain body carries
                    // punctuation the word join would rewrite.
                    val text = if (!isBg && displayText.isNotBlank() && displayText.length >= joined.length) {
                        displayText
                    } else if (isBg) {
                        displayText.ifBlank { joined }
                    } else joined
                    result += LyricLine(
                        timeMs = lineStart,
                        durationMs = ((nextStart ?: (words.maxOf { it.timeMs + it.durationMs })) - lineStart).coerceAtLeast(0L),
                        text = text,
                        syllables = if (isBg) words.map { it.copy(isBackground = true) } else words,
                        vocalist = vocalist,
                    )
                } else {
                    val lineDuration = if (nextStart != null && nextStart > item.timeMs) nextStart - item.timeMs else 0L
                    // Line-sync backing rows get one covering bg syllable so
                    // downstream renders them as dim accompaniment rows with
                    // a real focus window instead of bright lead rows.
                    val syllables = if (isBg && displayText.isNotBlank()) {
                        listOf(
                            LyricSyllable(
                                timeMs = item.timeMs,
                                durationMs = lineDuration.takeIf { it > 0 } ?: 4000L,
                                text = displayText,
                                isBackground = true,
                            ),
                        )
                    } else emptyList()
                    result += LyricLine(
                        timeMs = item.timeMs,
                        durationMs = lineDuration,
                        text = displayText,
                        syllables = syllables,
                        vocalist = vocalist,
                    )
                }
            }

            return result.sortedBy { it.timeMs }
        }

        fun parseEnhancedLrc(lrcContent: String): List<LyricLine> {
            val parsed = parseLrc(lrcContent)
            return parsed.takeIf { lines -> lines.any { it.hasSyllables } } ?: emptyList()
        }
    }
}

internal enum class LyricsProviderId {
    BINI,
    BETTER,
    KUGOU,
    SIMP_MUSIC,
    APPLE_MUSIC,
    MUSIXMATCH,
    NEONSONG,
    LRCLIB,
}

internal class LyricsProviderHealthTracker(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class ProviderHealth(
        var blockedUntilMs: Long = 0L,
        var consecutiveTimeouts: Int = 0,
    )

    private val entries = ConcurrentHashMap<LyricsProviderId, ProviderHealth>()

    fun isAvailable(providerId: LyricsProviderId): Boolean {
        val entry = entries[providerId] ?: return true
        return synchronized(entry) { nowMs() >= entry.blockedUntilMs }
    }

    fun recordOutcome(
        providerId: LyricsProviderId,
        outcome: com.neonsong.app.data.artwork.ProviderHttpOutcome,
    ) {
        when (outcome) {
            is com.neonsong.app.data.artwork.ProviderHttpOutcome.Success,
            com.neonsong.app.data.artwork.ProviderHttpOutcome.NotFound,
            -> {
                entries[providerId]?.let { entry ->
                    synchronized(entry) { entry.consecutiveTimeouts = 0 }
                }
            }
            is com.neonsong.app.data.artwork.ProviderHttpOutcome.HttpFailure -> {
                if (outcome.code == 401 || outcome.code == 403 || outcome.code == 502) {
                    val entry = entries.getOrPut(providerId) { ProviderHealth() }
                    synchronized(entry) {
                        entry.blockedUntilMs = maxOf(entry.blockedUntilMs, nowMs() + COOLDOWN_MS)
                    }
                }
            }
            com.neonsong.app.data.artwork.ProviderHttpOutcome.Timeout -> recordTimeout(providerId)
            com.neonsong.app.data.artwork.ProviderHttpOutcome.NetworkError -> Unit
        }
    }

    fun recordTimeout(providerId: LyricsProviderId) {
        val entry = entries.getOrPut(providerId) { ProviderHealth() }
        synchronized(entry) {
            entry.consecutiveTimeouts += 1
            if (entry.consecutiveTimeouts >= CONSECUTIVE_TIMEOUT_THRESHOLD) {
                entry.blockedUntilMs = maxOf(entry.blockedUntilMs, nowMs() + COOLDOWN_MS)
            }
        }
    }

    fun reset() {
        entries.clear()
    }

    companion object {
        const val COOLDOWN_MS = 20 * 60_000L
        const val CONSECUTIVE_TIMEOUT_THRESHOLD = 2
    }
}

internal class CatalogueMisses(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val until = LinkedHashMap<String, Long>()
    @Synchronized fun contains(key: String): Boolean = (until[key] ?: Long.MIN_VALUE) > now()
    @Synchronized fun record(key: String, result: LyricsResult) {
        until.remove(key)
        if (result == LyricsResult.Empty) {
            until[key] = now() + 30_000L
            if (until.size > 320) until.remove(until.keys.first())
        }
    }
}

/** The last departing subscriber cancels HTTP work. Each subscriber receives partial results in its own scope. */
internal class SharedLyricsLookups {
    private class Session {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val flight = SingleFlight<String, LyricsResult>(owner)
        val partial = MutableStateFlow<LyricsResult.Success?>(null)
        var completed: LyricsResult? = null
        var users = 0
    }
    private val active = mutableMapOf<String, Session>()

    suspend fun run(key: String, onPartial: suspend (LyricsResult.Success) -> Unit,
        load: suspend (suspend (LyricsResult.Success) -> Unit) -> LyricsResult): LyricsResult = coroutineScope {
        val session = synchronized(active) { active.getOrPut(key) { Session() }.also { it.users++ } }
        val listener = launch(start = CoroutineStart.UNDISPATCHED) { session.partial.filterNotNull().collect(onPartial) }
        try {
            session.flight.run(key, lookup = { session.completed }, publish = { session.completed = it }) {
                load { session.partial.value = it }
            }
        } finally {
            listener.cancel()
            synchronized(active) {
                if (--session.users == 0) {
                    active.remove(key)
                    session.owner.cancel()
                }
            }
        }
    }
}
