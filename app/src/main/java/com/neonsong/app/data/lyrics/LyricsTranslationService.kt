package com.neonsong.app.data.lyrics

import android.icu.text.Transliterator
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class LyricTargetLanguage(
    val code: String,
    val label: String,
    val shortCode: String = code.substringBefore('-').uppercase(),
)

@Immutable
data class LyricsTranslationUiState(
    val showTranslation: Boolean = false,
    val showPronunciation: Boolean = false,
    val targetLang: String = "en",
    val isTranslating: Boolean = false,
    val error: String? = null,
    val translationsByIndex: Map<Int, String> = emptyMap(),
    val pronunciationsByIndex: Map<Int, String> = emptyMap(),
    val plainTranslation: String? = null,
    val plainPronunciation: String? = null,
    val pronunciationSupported: Boolean = true,
) {
    val isAssistActive: Boolean get() = showTranslation || showPronunciation
}

@Singleton
class LyricsTranslationService @Inject constructor(
    private val okHttpClient: OkHttpClient,
) {
    private val transliterators = ConcurrentHashMap<String, Transliterator>()
    private val translationCache = ConcurrentHashMap<String, Map<Int, String>>()
    private val plainTranslationCache = ConcurrentHashMap<String, String>()
    private val cacheKeysOrder = ArrayDeque<String>()

    fun buildPronunciations(lines: List<LyricLine>): Map<Int, String> {
        if (lines.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Int, String>()
        for (index in lines.indices) {
            val line = lines[index]
            val nativeRoman = line.transliteration?.trim()?.takeIf { it.isNotEmpty() }
            if (nativeRoman != null) {
                result[index] = nativeRoman
            } else {
                romanizeLine(line.text)?.let { roman ->
                    result[index] = roman
                }
            }
        }
        return result
    }

    fun buildPlainPronunciation(plainLyrics: String): String? {
        if (plainLyrics.isBlank()) return null
        val sourceLines = plainLyrics.lines()
        var convertedAny = false
        val outLines = sourceLines.map { line ->
            val roman = romanizeLine(line)
            if (roman != null) {
                convertedAny = true
                roman
            } else {
                line
            }
        }
        return if (convertedAny) outLines.joinToString("\n") else null
    }

    fun hasPronounceableContent(lines: List<LyricLine>, plainLyrics: String?): Boolean {
        if (lines.any { !it.transliteration.isNullOrBlank() || hasNonLatinLetters(it.text) }) {
            return true
        }
        return !plainLyrics.isNullOrBlank() && hasNonLatinLetters(plainLyrics)
    }

    suspend fun translateLines(
        trackKey: String,
        lines: List<LyricLine>,
        targetLang: String,
    ): Result<Map<Int, String>> = withContext(Dispatchers.IO) {
        if (lines.isEmpty()) return@withContext Result.success(emptyMap())
        val normTarget = normalizeLanguageCode(targetLang)
        val cacheKey = "$trackKey|$normTarget"
        translationCache[cacheKey]?.let { return@withContext Result.success(it) }

        val nativeMap = LinkedHashMap<Int, String>()
        if (normTarget == "en") {
            lines.forEachIndexed { idx, line ->
                line.translation?.trim()?.takeIf { it.isNotEmpty() }?.let { nativeMap[idx] = it }
            }
        }

        val itemsToTranslate = lines.mapIndexedNotNull { idx, line ->
            if (nativeMap.containsKey(idx)) return@mapIndexedNotNull null
            val clean = line.text.trim()
            if (isMeaningfulLyricText(clean)) idx to clean else null
        }

        if (itemsToTranslate.isEmpty()) {
            return@withContext Result.success(nativeMap)
        }

        val sourceLang = detectDominantLanguageCode(itemsToTranslate.map { it.second })
        if (sourceLang != AUTODETECT_LANG && sourceLang.equals(normTarget, ignoreCase = true)) {
            val identity = itemsToTranslate.associate { it.first to it.second } + nativeMap
            return@withContext Result.success(identity)
        }

        val translated = ConcurrentHashMap<Int, String>().apply { putAll(nativeMap) }
        val batches = buildBatches(itemsToTranslate)
        val semaphore = Semaphore(2)
        var anyFailure: Exception? = null

        coroutineScope {
            batches.map { batch ->
                async {
                    semaphore.withPermit {
                        val batchResult = translateBatchWithAlignedFallback(
                            batch = batch,
                            sourceLang = sourceLang,
                            targetLang = normTarget,
                        )
                        if (batchResult.isNotEmpty()) {
                            translated.putAll(batchResult)
                        } else if (anyFailure == null) {
                            anyFailure = IllegalStateException("Translation unavailable")
                        }
                    }
                }
            }.awaitAll()
        }

        val firstFailure = anyFailure
        if (translated.isEmpty() && firstFailure != null) {
            return@withContext Result.failure(firstFailure)
        }

        val snapshot = translated.toMap()
        if (snapshot.isNotEmpty()) {
            rememberCachedTranslation(cacheKey, snapshot)
        }
        Result.success(snapshot)
    }

    suspend fun translatePlainLyrics(
        trackKey: String,
        plainLyrics: String,
        targetLang: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val normTarget = normalizeLanguageCode(targetLang)
        val cacheKey = "plain|$trackKey|$normTarget"
        plainTranslationCache[cacheKey]?.let { return@withContext Result.success(it) }

        val rawLines = plainLyrics.lines()
        val fakeLines = rawLines.mapIndexed { idx, line ->
            LyricLine(timeMs = idx.toLong(), text = line)
        }
        val translatedMap = translateLines("plain_lines_$trackKey", fakeLines, normTarget)
            .getOrElse { return@withContext Result.failure(it) }
        val merged = rawLines.indices.joinToString("\n") { idx ->
            translatedMap[idx] ?: rawLines[idx]
        }
        if (merged.isNotBlank()) {
            plainTranslationCache[cacheKey] = merged
        }
        Result.success(merged)
    }

    internal fun romanizeLine(text: String): String? {
        val clean = text.trim()
        if (!isMeaningfulLyricText(clean) || !hasNonLatinLetters(clean)) return null
        val scriptId = pickTransliteratorId(clean)
        return runCatching {
            val scriptTransliterator = transliterators.computeIfAbsent(scriptId) { id ->
                Transliterator.getInstance(id)
            }
            val rawLatin = scriptTransliterator.transliterate(clean)
            val preSmoothed = smoothIndicNasals(rawLatin)
            val schwaTrimmed = if (scriptId in INDIC_SCHWA_TRIM_IDS) {
                trimIndicTrailingSchwa(preSmoothed)
            } else {
                preSmoothed
            }
            val asciiTransliterator = transliterators.computeIfAbsent(ASCII_FOLD_ID) { id ->
                Transliterator.getInstance(id)
            }
            val folded = asciiTransliterator.transliterate(schwaTrimmed)
            cleanRomanizedOutput(folded)
                .takeIf { it.isNotBlank() && !it.equals(clean, ignoreCase = true) }
                ?.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() }
        }.getOrNull()
    }

    private suspend fun translateBatchWithAlignedFallback(
        batch: List<Pair<Int, String>>,
        sourceLang: String,
        targetLang: String,
    ): Map<Int, String> {
        if (batch.isEmpty()) return emptyMap()
        val joined = batch.joinToString("\n") { it.second }
        val parsed = fetchMyMemoryTranslation(joined, sourceLang, targetLang, batch.size)
        if (parsed != null && parsed.size == batch.size) {
            return batch.indices.associate { i -> batch[i].first to parsed[i] }
        }
        if (batch.size == 1) return emptyMap()

        // Fallback per-line when line count didn't preserve \n delimiters cleanly
        val perLine = LinkedHashMap<Int, String>()
        for ((index, lineText) in batch) {
            val single = fetchMyMemoryTranslation(lineText, sourceLang, targetLang, expectedLines = 1)
                ?.firstOrNull()
            if (!single.isNullOrBlank()) {
                perLine[index] = single
            }
        }
        return perLine
    }

    private fun fetchMyMemoryTranslation(
        text: String,
        sourceLang: String,
        targetLang: String,
        expectedLines: Int,
    ): List<String>? {
        val encodedText = URLEncoder.encode(text, "UTF-8")
        val langPair = URLEncoder.encode("$sourceLang|$targetLang", "UTF-8")
        val url = "https://api.mymemory.translated.net/get?q=$encodedText&langpair=$langPair"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "NeonSong/1.0")
            .header("Accept", "application/json")
            .get()
            .build()
        val body = try {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            return null
        } ?: return null

        return parseMyMemoryResponse(body, expectedLines)
    }

    private fun rememberCachedTranslation(key: String, value: Map<Int, String>) {
        synchronized(cacheKeysOrder) {
            if (!translationCache.containsKey(key)) {
                if (cacheKeysOrder.size >= MAX_CACHE_ENTRIES) {
                    cacheKeysOrder.removeFirstOrNull()?.let(translationCache::remove)
                }
                cacheKeysOrder.addLast(key)
            }
            translationCache[key] = value
        }
    }

    companion object {
        private const val AUTODETECT_LANG = "Autodetect"
        private const val ASCII_FOLD_ID = "Latin-ASCII; NFD; [:Nonspacing Mark:] Remove; NFC"
        private val INDIC_NASAL_LOWER = Regex("""m[\u0323\u0307\u0310]""")
        private val INDIC_NASAL_UPPER = Regex("""M[\u0323\u0307\u0310]""")
        private val INDIC_SCHWA_TOKEN_REGEX = Regex("""(?<=[aeiouāīūēō][bcdfghjklmnpqrstvwxyzśṣṇṭḍṛḷ])a(?=[.,!?;:'"]?$)""")
        private val REGEX_COMBINING_MARKS = Regex("""\p{InCombiningDiacriticalMarks}+""")
        private val REGEX_PUNCT_SPACE = Regex("""\s+([,.;!?])""")
        private val REGEX_MULTI_SPACE = Regex("""\s{2,}""")
        private val REGEX_NEWLINE_SPLIT = Regex("""\r?\n""")
        private val INDIC_SCHWA_TRIM_IDS = setOf("Devanagari-Latin", "Gurmukhi-Latin", "Gujarati-Latin", "Bengali-Latin")
        private const val MAX_BATCH_LINES = 8
        private const val MAX_BATCH_UTF8_BYTES = 410
        private const val MAX_CACHE_ENTRIES = 128

        val SupportedLanguages: List<LyricTargetLanguage> = listOf(
            LyricTargetLanguage("en", "English", "EN"),
            LyricTargetLanguage("hi", "हिन्दी (Hindi)", "HI"),
            LyricTargetLanguage("pa", "ਪੰਜਾਬੀ (Punjabi)", "PA"),
            LyricTargetLanguage("es", "Español", "ES"),
            LyricTargetLanguage("fr", "Français", "FR"),
            LyricTargetLanguage("de", "Deutsch", "DE"),
            LyricTargetLanguage("ja", "日本語", "JA"),
            LyricTargetLanguage("ko", "한국어", "KO"),
            LyricTargetLanguage("zh-CN", "中文", "ZH"),
            LyricTargetLanguage("ar", "العربية", "AR"),
            LyricTargetLanguage("pt", "Português", "PT"),
            LyricTargetLanguage("ru", "Русский", "RU"),
            LyricTargetLanguage("bn", "বাংলা (Bengali)", "BN"),
            LyricTargetLanguage("ta", "தமிழ் (Tamil)", "TA"),
        )

        fun normalizeLanguageCode(raw: String?): String {
            val clean = raw?.trim().orEmpty()
            return SupportedLanguages.firstOrNull { it.code.equals(clean, ignoreCase = true) }?.code ?: "en"
        }

        internal fun isMeaningfulLyricText(text: String): Boolean {
            if (text.isBlank()) return false
            return text.any { ch -> Character.isLetterOrDigit(ch) }
        }

        internal fun hasNonLatinLetters(text: String): Boolean {
            var i = 0
            while (i < text.length) {
                val cp = Character.codePointAt(text, i)
                if (Character.isLetter(cp)) {
                    val script = Character.UnicodeScript.of(cp)
                    if (script != Character.UnicodeScript.LATIN && script != Character.UnicodeScript.COMMON) {
                        return true
                    }
                }
                i += Character.charCount(cp)
            }
            return false
        }

        internal fun detectDominantLanguageCode(texts: List<String>): String {
            val scriptCounts = HashMap<Character.UnicodeScript, Int>()
            for (text in texts) {
                var i = 0
                while (i < text.length) {
                    val cp = Character.codePointAt(text, i)
                    if (Character.isLetter(cp)) {
                        val script = Character.UnicodeScript.of(cp)
                        if (script != Character.UnicodeScript.LATIN && script != Character.UnicodeScript.COMMON) {
                            scriptCounts[script] = (scriptCounts[script] ?: 0) + 1
                        }
                    }
                    i += Character.charCount(cp)
                }
            }
            if (scriptCounts.isEmpty()) return AUTODETECT_LANG
            val hasKana = (scriptCounts[Character.UnicodeScript.HIRAGANA] ?: 0) +
                (scriptCounts[Character.UnicodeScript.KATAKANA] ?: 0) > 0
            if (hasKana) return "ja"

            val top = scriptCounts.maxByOrNull { it.value }?.key ?: return AUTODETECT_LANG
            return when (top) {
                Character.UnicodeScript.DEVANAGARI -> "hi"
                Character.UnicodeScript.GURMUKHI -> "pa"
                Character.UnicodeScript.BENGALI -> "bn"
                Character.UnicodeScript.TAMIL -> "ta"
                Character.UnicodeScript.TELUGU -> "te"
                Character.UnicodeScript.GUJARATI -> "gu"
                Character.UnicodeScript.KANNADA -> "kn"
                Character.UnicodeScript.MALAYALAM -> "ml"
                Character.UnicodeScript.HANGUL -> "ko"
                Character.UnicodeScript.HAN -> "zh-CN"
                Character.UnicodeScript.ARABIC -> "ar"
                Character.UnicodeScript.CYRILLIC -> "ru"
                Character.UnicodeScript.GREEK -> "el"
                Character.UnicodeScript.THAI -> "th"
                Character.UnicodeScript.HEBREW -> "he"
                else -> AUTODETECT_LANG
            }
        }

        internal fun pickTransliteratorId(text: String): String {
            val counts = HashMap<Character.UnicodeScript, Int>()
            var i = 0
            while (i < text.length) {
                val cp = Character.codePointAt(text, i)
                if (Character.isLetter(cp)) {
                    val s = Character.UnicodeScript.of(cp)
                    if (s != Character.UnicodeScript.LATIN && s != Character.UnicodeScript.COMMON) {
                        counts[s] = (counts[s] ?: 0) + 1
                    }
                }
                i += Character.charCount(cp)
            }
            if ((counts[Character.UnicodeScript.HIRAGANA] ?: 0) +
                (counts[Character.UnicodeScript.KATAKANA] ?: 0) > 0
            ) {
                return "Katakana-Latin; Hiragana-Latin; Any-Latin"
            }
            return when (counts.maxByOrNull { it.value }?.key) {
                Character.UnicodeScript.DEVANAGARI -> "Devanagari-Latin"
                Character.UnicodeScript.GURMUKHI -> "Gurmukhi-Latin"
                Character.UnicodeScript.BENGALI -> "Bengali-Latin"
                Character.UnicodeScript.TAMIL -> "Tamil-Latin"
                Character.UnicodeScript.TELUGU -> "Telugu-Latin"
                Character.UnicodeScript.GUJARATI -> "Gujarati-Latin"
                Character.UnicodeScript.KANNADA -> "Kannada-Latin"
                Character.UnicodeScript.MALAYALAM -> "Malayalam-Latin"
                Character.UnicodeScript.HANGUL -> "Hangul-Latin"
                Character.UnicodeScript.HAN -> "Han-Latin"
                Character.UnicodeScript.ARABIC -> "Arabic-Latin"
                Character.UnicodeScript.CYRILLIC -> "Cyrillic-Latin"
                Character.UnicodeScript.GREEK -> "Greek-Latin"
                Character.UnicodeScript.THAI -> "Thai-Latin"
                else -> "Any-Latin"
            }
        }

        internal fun smoothIndicNasals(raw: String): String {
            val nfd = Normalizer.normalize(raw, Normalizer.Form.NFD)
            return nfd
                .replace('ṃ', 'n')
                .replace('ṁ', 'n')
                .replace('ṅ', 'n')
                .replace(INDIC_NASAL_LOWER, "n")
                .replace(INDIC_NASAL_UPPER, "N")
        }

        internal fun trimIndicTrailingSchwa(rawLatin: String): String {
            // Drop silent final short -a on Indic words ending in V+C+a while preserving long -ā (mera/tera/raja).
            val nfc = Normalizer.normalize(rawLatin, Normalizer.Form.NFC)
            return nfc.split(' ').joinToString(" ") { token ->
                val cleanLen = token.count { it.isLetter() }
                if (cleanLen >= 4) {
                    token.replace(INDIC_SCHWA_TOKEN_REGEX, "")
                } else {
                    token
                }
            }
        }

        internal fun cleanRomanizedOutput(raw: String): String {
            val folded = Normalizer.normalize(smoothIndicNasals(raw), Normalizer.Form.NFD)
                .replace(REGEX_COMBINING_MARKS, "")
                .replace(REGEX_PUNCT_SPACE, "$1")
                .replace(REGEX_MULTI_SPACE, " ")
                .trim()
            return folded
        }

        internal fun buildBatches(items: List<Pair<Int, String>>): List<List<Pair<Int, String>>> {
            if (items.isEmpty()) return emptyList()
            val batches = mutableListOf<List<Pair<Int, String>>>()
            var current = mutableListOf<Pair<Int, String>>()
            var currentUtf8Bytes = 0
            for (item in items) {
                val itemBytes = item.second.toByteArray(Charsets.UTF_8).size + 1
                if (current.isNotEmpty() &&
                    (current.size >= MAX_BATCH_LINES || currentUtf8Bytes + itemBytes > MAX_BATCH_UTF8_BYTES)
                ) {
                    batches += current
                    current = mutableListOf()
                    currentUtf8Bytes = 0
                }
                current += item
                currentUtf8Bytes += itemBytes
            }
            if (current.isNotEmpty()) batches += current
            return batches
        }

        internal fun parseMyMemoryResponse(jsonBody: String, expectedLines: Int): List<String>? {
            val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return null
            if (root.optInt("responseStatus", 0) != 200) return null
            val raw = root.optJSONObject("responseData")?.optString("translatedText")
                ?.takeIf { it.isNotBlank() } ?: return null
            val unescaped = unescapeBasicHtml(raw)
            val lines = unescaped.split(REGEX_NEWLINE_SPLIT).map { it.trim() }
            if (expectedLines == 1) {
                return listOf(lines.joinToString(" ").trim())
            }
            return lines.takeIf { it.size == expectedLines }
        }

        private fun unescapeBasicHtml(input: String): String =
            input
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
    }
}
