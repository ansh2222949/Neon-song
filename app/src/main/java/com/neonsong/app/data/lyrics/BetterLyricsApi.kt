package com.neonsong.app.data.lyrics

import com.neonsong.app.data.artwork.ProviderHttpOutcome
import com.neonsong.app.data.artwork.awaitProviderHttpOutcome
import kotlinx.coroutines.CancellationException

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class BetterLyricsGetResponse(
    val ttml: String? = null,
)

@Serializable
private data class BetterLyricsTtmlResponse(
    val lyrics: String? = null,
)

/**
 * BetterLyrics word-sync provider (https://lyrics-api.boidu.dev).
 *
 * Free, no API key, GPL-3.0. Serves Apple-Music TTML with per-syllable
 * `<span begin end>` timing, which maps 1:1 onto [LyricLine]/[LyricSyllable].
 *
 * Chain position: before Kugou — both TTML endpoints are
 * tried (`/getLyrics` returns `{"ttml"}`, `/ttml/getLyrics` returns
 * `{"lyrics"}`).
 */
@Singleton
class BetterLyricsApi @Inject constructor(
    private val okHttpClient: OkHttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    suspend fun fetchWordLyrics(
        title: String,
        artist: String,
        durationSeconds: Int? = null,
        album: String? = null,
    ): List<LyricLine>? = withContext(Dispatchers.IO) {
        if (title.isBlank() || artist.isBlank()) return@withContext null

        val cleanedTitle = LrclibLyricsApi.cleanTrackTitle(title)
        val cleanedArtist = LrclibLyricsApi.cleanArtistName(artist)
        // Prefer cleaned title/artist first so most tracks resolve in 1-2 requests
        // instead of wasting 3 raw calls before stripping "(feat. ...)" suffixes.
        val firstPass = queryEndpoints(cleanedTitle, cleanedArtist, durationSeconds, album)
        if (firstPass.lines != null || firstPass.abortRemaining) {
            return@withContext firstPass.lines
        }

        if (cleanedTitle != title || cleanedArtist != artist) {
            return@withContext queryEndpoints(title, artist, durationSeconds, album).lines
        }

        null
    }

    suspend fun fetchPortatoLyrics(
        title: String,
        artist: String,
        durationSeconds: Int? = null,
        album: String? = null,
    ): List<LyricLine>? = withContext(Dispatchers.IO) {
        if (title.isBlank() || artist.isBlank()) return@withContext null
        val cleanedTitle = LrclibLyricsApi.cleanTrackTitle(title)
        val cleanedArtist = LrclibLyricsApi.cleanArtistName(artist)
        val first = fetchDocument(
            baseUrl = "https://lyrics-api.boidu.dev/qq/getLyrics",
            title = cleanedTitle,
            artist = cleanedArtist,
            durationSeconds = durationSeconds,
            album = album,
        )
        if (first.lines != null || first.abortRemaining) return@withContext first.lines
        if (cleanedTitle != title || cleanedArtist != artist) {
            fetchDocument(
                baseUrl = "https://lyrics-api.boidu.dev/qq/getLyrics",
                title = title,
                artist = artist,
                durationSeconds = durationSeconds,
                album = album,
            ).lines
        } else null
    }

    private data class DocumentFetchResult(
        val lines: List<LyricLine>? = null,
        val abortRemaining: Boolean = false,
    )

    private suspend fun queryEndpoints(
        title: String,
        artist: String,
        durationSeconds: Int?,
        album: String?,
    ): DocumentFetchResult {
        val get = fetchDocument(
            baseUrl = "https://lyrics-api.boidu.dev/getLyrics",
            title = title,
            artist = artist,
            durationSeconds = durationSeconds,
            album = album,
        )
        if (get.lines != null || get.abortRemaining) return get

        val ttml = fetchDocument(
            baseUrl = "https://lyrics-api.boidu.dev/ttml/getLyrics",
            title = title,
            artist = artist,
            durationSeconds = durationSeconds,
            album = album,
        )
        if (ttml.lines != null || ttml.abortRemaining) return ttml

        return DocumentFetchResult()
    }

    private suspend fun fetchDocument(
        baseUrl: String,
        title: String,
        artist: String,
        durationSeconds: Int?,
        album: String?,
    ): DocumentFetchResult {
        val builder = baseUrl.toHttpUrlOrNull()?.newBuilder() ?: return DocumentFetchResult()
        builder.addQueryParameter("s", title.trim())
        builder.addQueryParameter("a", artist.trim())
        if (durationSeconds != null && durationSeconds > 0) {
            builder.addQueryParameter("d", durationSeconds.toString())
        }
        if (!album.isNullOrBlank()) {
            builder.addQueryParameter("al", album.trim())
        }
        val request = Request.Builder()
            .url(builder.build())
            .header("User-Agent", "NeonSong-Android/1.0")
            .header("Accept", "application/json")
            .get()
            .build()

        return try {
            when (val outcome = okHttpClient.newCall(request).awaitProviderHttpOutcome()) {
                is ProviderHttpOutcome.Success ->
                    DocumentFetchResult(lines = parseDocument(outcome.body)?.takeIf { it.isNotEmpty() })
                is ProviderHttpOutcome.HttpFailure ->
                    DocumentFetchResult(abortRemaining = outcome.code == 401 || outcome.code == 403 || outcome.code == 429 || outcome.code >= 500)
                ProviderHttpOutcome.Timeout,
                ProviderHttpOutcome.NetworkError,
                -> DocumentFetchResult(abortRemaining = true)
                ProviderHttpOutcome.NotFound ->
                    DocumentFetchResult()
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            DocumentFetchResult(abortRemaining = true)
        }
    }

    internal fun parseDocument(raw: String): List<LyricLine>? {
        val payload = unwrapPayload(raw) ?: return null
        if (payload.isBlank()) return null
        // TTML word timing first via the shared DOM parser.
        if ("<tt" in payload.lowercase() || "http://www.w3.org/ns/ttml" in payload) {
            TtmlParser.parse(payload).takeIf { it.isNotEmpty() }?.let { return it }
        }
        // Karaoke line format with millisecond ranges.
        parseKaraokeLrc(payload).takeIf { it.isNotEmpty() }?.let { return it }
        // Enhanced + plain LRC (word stamps become syllables).
        LyricsRepository.parseEnhancedLrc(payload).takeIf { it.isNotEmpty() }?.let { return it }
        LyricsRepository.parseLrc(payload).takeIf { it.isNotEmpty() }?.let { return it }
        // Legacy regex path for odd TTML shapes the DOM parser skips.
        parseTtml(payload).takeIf { it.isNotEmpty() }?.let { return it }
        return null
    }

    internal fun unwrapPayload(raw: String): String? {
        val trimmed = raw.replace("\uFEFF", "").trim()
        if (trimmed.isBlank()) return null
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return trimmed
        return try {
            val element = json.parseToJsonElement(trimmed)
            extractContent(element)?.trim()?.takeIf { it.isNotEmpty() } ?: trimmed
        } catch (_: Exception) {
            trimmed
        }
    }

    private fun extractContent(element: kotlinx.serialization.json.JsonElement): String? {
        return when (element) {
            is kotlinx.serialization.json.JsonNull -> null
            is kotlinx.serialization.json.JsonPrimitive -> if (element.isString) {
                val text = element.content.trim()
                if (text.isEmpty()) return null
                // Nested JSON string: unwrap one more level.
                if ((text.startsWith("{") || text.startsWith("[")) &&
                    runCatching { json.parseToJsonElement(text) }.getOrNull() != null
                ) {
                    runCatching { json.parseToJsonElement(text) }.getOrNull()?.let { extractContent(it) } ?: text
                } else text
            } else null
            is kotlinx.serialization.json.JsonArray -> element.mapNotNull { extractContent(it) }
                .joinToString("\n").takeIf { it.isNotBlank() }
            is kotlinx.serialization.json.JsonObject -> {
                if (element["isError"]?.toString() == "true" || element["ok"]?.toString() == "false") return null
                val keys = listOf(
                    "ttml", "ttmlContent", "lyrics", "lrc", "content", "text",
                    "plainLyrics", "syncedLyrics", "line", "lines", "lyric",
                    "data", "result", "response",
                )
                keys.asSequence().mapNotNull { element[it]?.let { v -> extractContent(v) } }.firstOrNull()
            }
        }
    }

    private val KARAOKE_LINE_REGEX = Regex("""^\[(\d{1,8}),(\d{1,8})](.*)$""")
    private val KARAOKE_WORD_REGEX = Regex("""\((\d{1,8}),(\d{1,8})(?:,\d{1,8})?\)([^()]*)""")
    private val KARAOKE_TIME_REGEX = Regex("""\(\d{1,8},\d{1,8}(?:,\d{1,8})?\)""")

    internal fun parseKaraokeLrc(raw: String): List<LyricLine> {
        if ("[" !in raw || "(" !in raw) return emptyList()
        val rows = mutableListOf<LyricLine>()
        for (source in raw.lines()) {
            val match = KARAOKE_LINE_REGEX.matchEntire(source.trim()) ?: continue
            val lineStart = match.groupValues[1].toLongOrNull() ?: continue
            val lineDuration = match.groupValues[2].toLongOrNull() ?: 0L
            val body = match.groupValues[3]
            val words = KARAOKE_WORD_REGEX.findAll(body).mapNotNull { word ->
                val text = LyricsRepository.decodeEntities(word.groupValues[3]).trim()
                if (text.isEmpty()) return@mapNotNull null
                val startMs = word.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val durMs = word.groupValues[2].toLongOrNull() ?: 0L
                LyricSyllable(timeMs = startMs, durationMs = durMs.coerceAtLeast(0L), text = text)
            }.toList()
            if (words.isEmpty()) continue
            val text = LyricsRepository.decodeEntities(body.replace(KARAOKE_TIME_REGEX, "")).trim()
            if (text.isEmpty()) continue
            rows += LyricLine(
                timeMs = minOf(lineStart, words.first().timeMs),
                durationMs = lineDuration.coerceAtLeast(0L),
                text = text,
                syllables = words,
            )
        }
        return rows.sortedBy { it.timeMs }
    }

    companion object {
        private val P_TAG_REGEX = Regex(
            """<p\b[^>]*>(.*?)</p>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val TIME_ATTR_REGEX = Regex("""\b(begin|end|dur)\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
        private val AGENT_ATTR_REGEX = Regex("""\b(?:ttm:)?agent\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
        private val SPAN_TAG_REGEX = Regex(
            """<span\b[^>]*>(.*?)</span>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val XML_TAG_REGEX = Regex("""<[^>]+>""")

        fun parseTtml(ttml: String): List<LyricLine> {
            // Prefer the shared DOM parser; the regex below is the fallback
            // for documents the DOM pass skips.
            TtmlParser.parse(ttml).takeIf { it.isNotEmpty() }?.let { return it }
            val lines = mutableListOf<LyricLine>()
            val primaryAgents = mutableListOf<String>()
            for (pMatch in P_TAG_REGEX.findAll(ttml)) {
                val openTag = pMatch.value.substringBefore('>')
                val attrs = TIME_ATTR_REGEX.findAll(openTag).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                val lineStartMs = parseTtmlTime(attrs["begin"] ?: "") ?: continue
                val lineEndMs = parseTtmlTime(attrs["end"] ?: "")
                    ?: attrs["dur"]?.let { parseTtmlTime(it)?.let { dur -> lineStartMs + dur } }
                    ?: (lineStartMs + 1500L)
                val rawAgent = AGENT_ATTR_REGEX.find(openTag)?.groupValues?.getOrNull(1)
                val vocalist = DuetVocalistHelper.resolveAgentSlot(rawAgent, emptyMap(), primaryAgents)
                val inner = pMatch.groupValues[1]

                val syllables = mutableListOf<LyricSyllable>()
                val words = mutableListOf<String>()
                for (sMatch in SPAN_TAG_REGEX.findAll(inner)) {
                    val spanOpen = sMatch.value.substringBefore('>')
                    val spanAttrs = TIME_ATTR_REGEX.findAll(spanOpen).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    val wStart = parseTtmlTime(spanAttrs["begin"] ?: "") ?: continue
                    val wEnd = parseTtmlTime(spanAttrs["end"] ?: "")
                        ?: spanAttrs["dur"]?.let { parseTtmlTime(it)?.let { dur -> wStart + dur } }
                        ?: wStart
                    val word = unescapeXml(sMatch.groupValues[1].trim())
                    if (word.isEmpty()) continue
                    words.add(word)
                    syllables.add(
                        LyricSyllable(
                            timeMs = wStart,
                            durationMs = (wEnd - wStart).coerceAtLeast(0L),
                            text = word,
                        ),
                    )
                }

                // Lines without word spans (e.g. instrumental markers) still
                // carry line timing — keep them as line-sync lines.
                if (syllables.isEmpty()) {
                    val text = unescapeXml(inner.replace(XML_TAG_REGEX, "").trim())
                    if (text.isEmpty()) continue
                    lines.add(
                        LyricLine(
                            timeMs = lineStartMs,
                            durationMs = (lineEndMs - lineStartMs).coerceAtLeast(0L),
                            text = text,
                            vocalist = vocalist,
                        ),
                    )
                } else {
                    lines.add(
                        LyricLine(
                            timeMs = lineStartMs,
                            durationMs = (lineEndMs - lineStartMs).coerceAtLeast(0L),
                            text = words.joinToString(" "),
                            syllables = syllables,
                            vocalist = vocalist,
                        ),
                    )
                }
            }
            return lines.sortedBy { it.timeMs }
        }

        /** TTML times are seconds floats ("9.731", "9.731s"), "500ms", or clock times ("3:53.713"). */
        fun parseTtmlTime(raw: String): Long? {
            val value = raw.trim()
            if (value.isEmpty()) return null
            return try {
                when {
                    ':' in value -> {
                        val parts = value.split(':')
                        var totalMs = 0L
                        for (i in parts.indices) {
                            val part = parts[i].toDoubleOrNull() ?: return null
                            val power = parts.size - 1 - i
                            totalMs += (part * 60.0.pow(power) * 1000L).toLong()
                        }
                        totalMs
                    }
                    value.endsWith("ms", ignoreCase = true) -> {
                        value.dropLast(2).trim().toDoubleOrNull()?.toLong()
                    }
                    value.endsWith("s", ignoreCase = true) -> {
                        (value.dropLast(1).trim().toDoubleOrNull() ?: return null).times(1000L).toLong()
                    }
                    else -> {
                        (value.toDoubleOrNull() ?: return null).times(1000L).toLong()
                    }
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun Double.pow(n: Int): Double {
            var result = 1.0
            repeat(n) { result *= this }
            return result
        }

        fun unescapeXml(raw: String): String =
            raw.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
    }
}
