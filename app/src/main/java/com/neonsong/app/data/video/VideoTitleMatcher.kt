package com.neonsong.app.data.video

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Structured representation of a noisy YouTube video title after separating
 * artist brackets/prefixes, quoted CJK song titles, media tags, and variant cues.
 */
data class DecomposedVideoTitle(
    val rawTitle: String,
    val coreTitle: String,
    val normCoreTitle: String,
    val quotedTitles: List<String> = emptyList(),
    val bracketTexts: List<String> = emptyList(),
    val artistConfirmedInTitle: Boolean = false,
    val detectedVariants: Set<String> = emptySet(),
    val hasExplicitOfficialMvCue: Boolean = false,
    val hasShortFormCue: Boolean = false,
    val hasCanvasVisualCue: Boolean = false,
    val hasStaticOrSpamCue: Boolean = false,
)

/**
 * Candidate metadata passed into the unified video/Shorts ranker.
 */
data class VideoMatchCandidate(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSeconds: Int? = null,
    val channelId: String? = null,
    val isVerifiedArtistChannel: Boolean = false,
    val isOfficialMusicVideo: Boolean = false,
    val isAudioArtTrack: Boolean = false,
    val isShortForm: Boolean = false,
)

data class ScoredVideoMatch(
    val score: Double,
    val exactCoreTitleMatch: Boolean,
    val isExplicitOfficialMv: Boolean,
    val decomposed: DecomposedVideoTitle,
)

/**
 * Pure-Kotlin, script-aware entity and title matcher.
 *
 * Solves tricky YouTube naming patterns that naive `.contains()` and `【...】`-only stripping miss:
 * - Curly/square/Japanese artist brackets: `{Ado} 0`, `【Ado】0`, `[Ado] 0`, `Ado「0」`, `『0』`
 * - Single-character and numeric titles (`"0"`, `"7"`, `"X"`): strict whole-token boundary checks
 *   so `"2024"`, `"1080p"`, or `"Ep 10"` never false-match `"0"`.
 * - Number/script equivalents (`"0"` <-> `"zero"` / `"ゼロ"`, Hiragana/Katakana <-> Romaji).
 */
object VideoTitleMatcher {

    private val QUOTED_TITLE_REGEX = Regex("""[「『]([^」』]+)[」』]""")
    private val TAG_BRACKET_REGEX = Regex("""【([^】]*)】|\{([^}]*)\}|\[([^\]]*)\]|\(([^)]*)\)|〈([^〉]*)〉|《([^》]*)》""")
    private val SEPARATOR_SPLIT_REGEX = Regex("""\s+(?:[-–—|/]|//)\s+|\s*[:：]\s*""")
    private val ARTIST_SPLIT_REGEX = Regex(
        """\s*(?:,|&|×|\bx\b|\+|/|(?i)\bfeat\.?\b|(?i)\bft\.?\b|(?i)\bfeaturing\b|(?i)\band\b|(?i)\bwith\b)\s*""",
    )
    private val TOKEN_REGEX = Regex("""[\p{L}\p{N}]+""")
    private val TRAILING_NOISE_SUFFIX_REGEX = Regex(
        """\s*[|•—–-]\s*(?i)(?:official\s*(?:music\s*)?(?:video|audio|mv|m/v|visualizer|canvas|lyric\s*video)|music\s*video|lyric\s*video|lyrics?|full\s*(?:song|video|audio)|topic|#?shorts?|hd|4k).*$""",
    )
    private val INLINE_FEAT_REGEX = Regex("""(?i)\b(?:feat\.?|ft\.?|featuring)\b.*$""")

    private val NOISE_INSIDE_BRACKETS = listOf(
        "official", "music video", "official video", "official audio", "lyric", "lyrics",
        "lyrical", "visualizer", "visualiser", "audio", "video", "full song", "full video",
        "full ver", "short ver", "hd", "4k", "8k", "hq", "mv", "m/v", "pv", "cm",
        "teaser", "trailer", "promo", "canvas", "spotify canvas", "loop", "shorts", "#shorts",
        "from ", "ost", "soundtrack", "theme", "remaster", "remastered", "single version",
        "album version", "radio edit", "explicit", "clean", "feat.", "ft.", "featuring", "prod.",
        "with ", "episode ", "ep.", "公式", "歌ってみた", "弾いてみた",
    )

    private val STATIC_VIDEO_MARKERS = listOf(
        "lyric", "lyrics", "lyrical", "official audio", "audio only", "audio version",
        "full audio", "art track", "provided to youtube by", "full album", "jukebox",
        "mashup", "whatsapp status", "status video", "ringtone", "1 hour", "8d audio",
        "3d audio", "bass boosted", "reaction", "reacts", "fan made", "fanmade",
        "fan art", "fanart", "fan mv", "fan pv", "unofficial", "amv", "mmd", "gmv",
        "mad", "animation meme", "speedpaint", "ai cover", "ai version",
        "vietsub", "engsub", "eng sub", "sub esp", "spanish sub", "indo sub",
        "static image", "still image", "poster", "cover art", "tutorial",
        "guitar lesson", "piano tutorial", "how to play", "unboxing", "interview",
        "making of", "behind the scenes", "karaoke",
        "生歌", "歌ってみた", "弾いてみた", "カラオケ", "ニコカラ", "utattemita",
        "手描き", "描いてみた", "ファン", "パロディ", "二次創作", "非公式",
    )

    private val STATIC_SHORT_MARKERS = STATIC_VIDEO_MARKERS + listOf(
        "visualizer audio", "lyrics status", "status #shorts", "fan edit", "fanedit",
        "dance cover", "slowed + reverb", "nightcore", "sped up", "chipmunk",
    )

    private val MV_ONLY_DISALLOWED_MARKERS = listOf(
        "teaser", "trailer", "promo",
    )

    private val VARIANT_KEYWORDS = setOf(
        "live", "remix", "acoustic", "unplugged", "instrumental",
        "karaoke", "slowed", "reverb", "nightcore", "sped up", "lofi", "lo-fi", "cover",
    )

    private val OFFICIAL_LABEL_HINTS = listOf(
        "vevo", "t-series", "tseries", "sony music", "zee music", "yrf", "tips official",
        "saregama", "speed records", "universal music", "warner music", "atlantic",
        "hybe labels", "smtown", "jyp entertainment", "yg entertainment", "virgin music",
        "def jam", "republic records", "columbia records",
    )

    private val UNOFFICIAL_CHANNEL_WORDS = listOf(
        "fan", "fans", "fanpage", "fanmade", "fanart", "edit", "edits", "editz", "clip", "clips",
        "clipper", "archive", "daily", "updates", "stan", "reupload", "unofficial",
        "status", "lyrics", "lyric", "karaoke", "reaction", "reacts", "vietsub", "engsub",
        "sub", "subs", "amv", "mad", "beats", "mixes", "remix", "cover", "tribute",
        "切り抜き", "非公式", "まとめ", "サブ", "手描き",
    )

    private val VIDEO_FILLER_WORDS = setOf(
        "official", "music", "video", "mv", "m", "v", "lyrics", "lyric", "audio",
        "hd", "4k", "hq", "full", "song", "feat", "ft", "featuring", "by", "the",
        "shorts", "short", "canvas", "visual", "visualizer",
    )

    private val NUMBER_WORD_ALIASES: Map<String, Set<String>> = mapOf(
        "0" to setOf("0", "zero", "cero", "ゼロ", "zero0"),
        "zero" to setOf("0", "zero", "ゼロ"),
        "1" to setOf("1", "one", "uno", "ichi"),
        "one" to setOf("1", "one"),
        "2" to setOf("2", "two", "dos", "ni"),
        "two" to setOf("2", "two"),
        "3" to setOf("3", "three", "tres"),
        "three" to setOf("3", "three"),
        "4" to setOf("4", "four"),
        "5" to setOf("5", "five"),
        "6" to setOf("6", "six"),
        "7" to setOf("7", "seven"),
        "8" to setOf("8", "eight"),
        "9" to setOf("9", "nine"),
        "10" to setOf("10", "ten"),
    )

    // Minimal Hiragana/Katakana -> Romaji table for cross-script artist/title matching
    // (e.g. "アド" <-> "Ado", "ゼロ" <-> "Zero", "うっせぇわ" -> "usseewa").
    private val KANA_DIGRAPHS = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "せぇ" to "see", "しぇ" to "she", "ちぇ" to "che", "てぃ" to "ti", "でぃ" to "di",
    )

    private val KANA_MONOGRAPHS = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'を' to "wo", 'ん' to "n",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o",
        'ゃ' to "ya", 'ゅ' to "yu", 'ょ' to "yo",
    )

    fun normalize(value: String): String {
        val nfkc = Normalizer.normalize(value, Normalizer.Form.NFKC)
        val nfd = Normalizer.normalize(nfkc, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return Normalizer.normalize(nfd, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT)
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')
            .replace('&', ' ')
            .replace(Regex("[^\\p{L}\\p{N}\\s'/#-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun katakanaToHiragana(input: String): String = buildString(input.length) {
        for (ch in input) {
            if (ch in '\u30A1'..'\u30F6') {
                append((ch.code - 0x60).toChar())
            } else {
                append(ch)
            }
        }
    }

    fun transliterateKanaToRomaji(raw: String): String {
        val hira = katakanaToHiragana(Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase(Locale.ROOT))
        val out = StringBuilder(hira.length * 2)
        var i = 0
        while (i < hira.length) {
            val ch = hira[i]
            if (ch == 'っ' && i + 1 < hira.length) {
                val next = hira.substring(i + 1)
                val nextRomaji = KANA_DIGRAPHS.entries.firstOrNull { next.startsWith(it.key) }?.value
                    ?: KANA_MONOGRAPHS[hira[i + 1]]
                if (!nextRomaji.isNullOrEmpty()) {
                    out.append(nextRomaji.first())
                }
                i++
                continue
            }
            if (ch == 'ー') {
                if (out.isNotEmpty() && out.last() in "aeiou") {
                    out.append(out.last())
                }
                i++
                continue
            }
            val di = if (i + 1 < hira.length) KANA_DIGRAPHS[hira.substring(i, i + 2)] else null
            if (di != null) {
                out.append(di)
                i += 2
            } else {
                val mono = KANA_MONOGRAPHS[ch]
                if (mono != null) out.append(mono) else out.append(ch)
                i++
            }
        }
        return normalize(out.toString())
    }

    fun splitArtistsPreserveCase(artist: String): List<String> =
        artist.split(ARTIST_SPLIT_REGEX)
            .map { it.trim().trim(',', '&', '/', ';').trim() }
            .filter { it.length >= 2 || (it.length == 1 && !it.first().isDigit()) }
            .distinct()

    fun splitArtists(artist: String): List<String> =
        splitArtistsPreserveCase(artist)
            .map { normalize(it) }
            .filter { it.length >= 2 || (it.length == 1 && !it.first().isDigit()) }
            .distinct()

    fun tokenize(value: String, stripVideoFiller: Boolean = true, preserveTokens: Set<String> = emptySet()): List<String> {
        val norm = normalize(value)
        return TOKEN_REGEX.findAll(norm)
            .map { it.value }
            .filter { tok ->
                if (!stripVideoFiller) return@filter true
                tok in preserveTokens || tok !in VIDEO_FILLER_WORDS
            }
            .toList()
    }

    fun expandTokenForms(token: String): Set<String> = buildSet {
        add(token)
        NUMBER_WORD_ALIASES[token]?.let(::addAll)
        val romaji = transliterateKanaToRomaji(token)
        if (romaji.isNotBlank() && romaji != token) {
            add(romaji)
            NUMBER_WORD_ALIASES[romaji]?.let(::addAll)
        }
    }

    private fun artistTextMatches(fragment: String, expectedArtist: String): Boolean {
        val fragNorm = normalize(fragment).replace(Regex("#+"), "").trim()
        if (fragNorm.isBlank() || expectedArtist.isBlank()) return false
        val fragRomaji = transliterateKanaToRomaji(fragNorm)
        val wantList = splitArtists(expectedArtist).ifEmpty { listOf(normalize(expectedArtist)) }
        return wantList.any { want ->
            if (want.isBlank()) return@any false
            val wantRomaji = transliterateKanaToRomaji(want)
            fragNorm == want ||
                fragRomaji == wantRomaji ||
                (fragNorm.length >= 2 && (fragNorm == want || fragNorm.startsWith("$want ") || fragNorm.endsWith(" $want"))) ||
                (want.length >= 3 && (fragNorm.contains(want) || fragRomaji.contains(wantRomaji)))
        }
    }

    /**
     * Extracts clean core song title, bracketed artist confirmations (`{Ado}`, `【Ado】`, `[Ado]`),
     * quoted Japanese/CJK titles (`「0」`), and quality/version/shorts markers.
     */
    fun decomposeTitle(
        rawTitle: String,
        expectedArtist: String = "",
        expectedTitle: String = "",
    ): DecomposedVideoTitle {
        val nfkc = Normalizer.normalize(rawTitle, Normalizer.Form.NFKC).trim()
        val quotedTitles = QUOTED_TITLE_REGEX.findAll(nfkc)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotBlank() }
            .toList()

        val normExpectedTitle = normalize(expectedTitle)
        val bracketTexts = mutableListOf<String>()
        var artistConfirmedInBracket = false

        // Strip trailing hashtags (#shorts, #ado, etc.) after noting short cues
        val lowerFull = normalize(nfkc)
        val hasShortCue = lowerFull.contains("#shorts") ||
            lowerFull.contains("#short") ||
            Regex("""(^|\s)shorts($|\s)""").containsMatchIn(lowerFull)
        val hasCanvasCue = lowerFull.contains("canvas") ||
            lowerFull.contains("visualizer") ||
            lowerFull.contains("visualiser") ||
            lowerFull.contains("visual loop") ||
            lowerFull.contains("mv teaser")
        val hasStaticCue = STATIC_VIDEO_MARKERS.any { lowerFull.contains(it) }
        val hasOfficialMvCue = lowerFull.contains("official music video") ||
            lowerFull.contains("official video") ||
            lowerFull.contains("music video") ||
            lowerFull.contains("official mv") ||
            lowerFull.contains("full video song") ||
            lowerFull.contains("m/v")

        val expectedArtistVariants = splitArtists(expectedArtist)
        val working = StringBuilder()
        var lastIndex = 0
        for (match in TAG_BRACKET_REGEX.findAll(nfkc)) {
            working.append(nfkc, lastIndex, match.range.first)
            val inner = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty().trim()
            if (inner.isNotBlank()) {
                bracketTexts += inner
                val normInner = normalize(inner)
                val isArtistBracket = expectedArtist.isNotBlank() && artistTextMatches(inner, expectedArtist)
                val matchesWantedTitle = normExpectedTitle.isNotBlank() && (normInner == normExpectedTitle || expandTokenForms(normExpectedTitle).contains(normInner))
                val isNoise = !matchesWantedTitle && NOISE_INSIDE_BRACKETS.any { normInner.contains(it) }
                when {
                    isArtistBracket -> {
                        artistConfirmedInBracket = true
                        working.append(' ')
                    }
                    isNoise -> working.append(' ')
                    matchesWantedTitle -> working.append(' ').append(inner).append(' ')
                    else -> working.append(' ').append(inner).append(' ')
                }
            }
            lastIndex = match.range.last + 1
        }
        working.append(nfkc, lastIndex, nfkc.length)

        var clean = working.toString()
            .replace('「', ' ')
            .replace('」', ' ')
            .replace('『', ' ')
            .replace('』', ' ')
            .replace(Regex("""#\S+"""), " ")
            .replace(TRAILING_NOISE_SUFFIX_REGEX, " ")
            .replace(INLINE_FEAT_REGEX, " ")
            .replace(Regex("""\s+/\s+"""), " / ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Strip trailing "/ Artist" or "Artist /" suffix cleanly (e.g. "Ashiato - Brave the unknown - / 9Lana")
        var artistConfirmedInSeparator = false
        if (expectedArtistVariants.isNotEmpty() && clean.contains(" / ")) {
            val slashParts = clean.split(" / ").map { it.trim() }.filter { it.isNotBlank() }
            if (slashParts.size == 2) {
                val leftIsArt = artistTextMatches(slashParts[0], expectedArtist)
                val rightIsArt = artistTextMatches(slashParts[1], expectedArtist)
                when {
                    rightIsArt && !leftIsArt -> {
                        clean = slashParts[0]
                        artistConfirmedInSeparator = true
                    }
                    leftIsArt && !rightIsArt -> {
                        clean = slashParts[1]
                        artistConfirmedInSeparator = true
                    }
                }
            }
        }

        // Strip leading/trailing Artist separator like "Ado - 0" or "0 - Ado"
        val splitParts = clean.split(SEPARATOR_SPLIT_REGEX).map { it.trim() }.filter { it.isNotBlank() }
        if (!artistConfirmedInSeparator && splitParts.size == 2 && expectedArtistVariants.isNotEmpty()) {
            val leftIsArtist = artistTextMatches(splitParts[0], expectedArtist)
            val rightIsArtist = artistTextMatches(splitParts[1], expectedArtist)
            when {
                leftIsArtist && !rightIsArtist -> {
                    clean = splitParts[1]
                    artistConfirmedInSeparator = true
                }
                rightIsArtist && !leftIsArtist -> {
                    clean = splitParts[0]
                    artistConfirmedInSeparator = true
                }
            }
        }

        // If artist prefix remains directly without separator ("ado 0" when expectedTitle doesn't start with artist)
        val normCleanBeforePrefixStrip = normalize(clean)
        if (!artistConfirmedInBracket && !artistConfirmedInSeparator && expectedArtistVariants.isNotEmpty()) {
            for (art in expectedArtistVariants) {
                if (art.isNotBlank() &&
                    normExpectedTitle != art &&
                    !normExpectedTitle.startsWith("$art ") &&
                    normCleanBeforePrefixStrip.startsWith("$art ")
                ) {
                    val remainder = normCleanBeforePrefixStrip.removePrefix("$art ").trim()
                    if (remainder.isNotBlank()) {
                        clean = remainder
                        artistConfirmedInSeparator = true
                        break
                    }
                }
            }
        }

        val finalCore = clean.trim(' ', '-', '–', '—', ':', '/', '|', '"', '\'').ifBlank {
            quotedTitles.firstOrNull() ?: nfkc
        }
        val normCore = normalize(finalCore)

        val normFullCheck = normalize(rawTitle)
        val hasFanMarker = STATIC_VIDEO_MARKERS.any { marker ->
            if (marker.length <= 3) {
                Regex("""(^|\s)${Regex.escape(marker)}($|\s)""").containsMatchIn(normFullCheck)
            } else {
                normFullCheck.contains(marker)
            }
        }

        val normArtistCheck = expectedArtist.lowercase(Locale.ROOT)
        // Only treat variant keywords as unwanted if the candidate contains them and track didn't request them
        val detectedVariants = VARIANT_KEYWORDS.filter { kw ->
            Regex("(^|\\s)${Regex.escape(kw)}($|\\s)").containsMatchIn(lowerFull)
        }.toSet()

        return DecomposedVideoTitle(
            rawTitle = rawTitle,
            coreTitle = finalCore,
            normCoreTitle = normCore,
            quotedTitles = quotedTitles,
            bracketTexts = bracketTexts,
            artistConfirmedInTitle = artistConfirmedInBracket || artistConfirmedInSeparator,
            detectedVariants = detectedVariants,
            hasExplicitOfficialMvCue = hasOfficialMvCue,
            hasShortFormCue = hasShortCue,
            hasCanvasVisualCue = hasCanvasCue,
            hasStaticOrSpamCue = hasStaticCue || hasFanMarker || (normArtistCheck.isBlank() && false),
        )
    }

    /**
     * Produces a clean, non-redundant YouTube search query from bilingual titles such as
     * `"足跡 - Brave the unknown - - Ashiato - Brave the unknown -"` -> `"Ashiato Brave the unknown"`.
     */
    fun buildCleanSearchTitle(rawTitle: String, expectedArtist: String): String {
        val core = decomposeTitle(rawTitle, expectedArtist).coreTitle
        val parts = core.split(Regex("""\s+-+\s+-\s+|\s+--\s+"""))
            .map { it.trim(' ', '-', '–', '—').trim() }
            .filter { it.isNotBlank() }
        if (parts.size >= 2) {
            // Pick the segment containing ASCII/Latin words if mixed script, else deduplicate tokens
            val latinSegment = parts.firstOrNull { seg -> seg.any { it in 'a'..'z' || it in 'A'..'Z' } }
            if (!latinSegment.isNullOrBlank()) return latinSegment
        }
        val tokens = core.split(Regex("\\s+")).filter { it.isNotBlank() && it != "-" }
        return tokens.distinctBy { normalize(it) }.joinToString(" ").ifBlank { core }
    }

    private fun tokenMatches(
        targetToken: String,
        candidateTokens: Set<String>,
        candidateExpanded: Set<String>,
    ): Boolean {
        val targetExpanded = expandTokenForms(targetToken)
        if (targetExpanded.any { it in candidateTokens || it in candidateExpanded }) {
            return true
        }
        // Only apply fuzzy string tolerance on non-trivial tokens (length >= 4),
        // so short/numeric tokens like "0", "x", "10" never blur together.
        if (targetToken.length >= 4 && !targetToken.all(Char::isDigit)) {
            return candidateTokens.any { cand ->
                cand.length >= 4 && !cand.all(Char::isDigit) && charSimilarity(targetToken, cand) >= 0.80
            }
        }
        return false
    }

    internal fun charSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val dist = levenshtein(a, b)
        return 1.0 - dist.toDouble() / max(a.length, b.length).toDouble()
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val cur = dp[j]
                dp[j] = if (a[i - 1] == b[j - 1]) {
                    prev
                } else {
                    1 + minOf(prev, dp[j], dp[j - 1])
                }
                prev = cur
            }
        }
        return dp[b.length]
    }

    private fun durationScore(targetDurationMs: Long?, candidateDurationSec: Int?): Double {
        val targetMs = targetDurationMs?.takeIf { it > 10_000L } ?: return 0.0
        val candMs = candidateDurationSec?.takeIf { it > 0 }?.toLong()?.times(1_000L) ?: return 0.0
        val signedDiffMs = candMs - targetMs
        val absDiffMs = abs(signedDiffMs)
        return when {
            absDiffMs <= 2_500L -> 12.0
            signedDiffMs in 2_501L..12_000L -> 8.5
            signedDiffMs in -6_000L..-2_501L -> 5.0
            absDiffMs <= 25_000L -> 1.0
            absDiffMs <= 45_000L -> -6.0
            else -> -20.0
        }
    }

    fun scoreMusicVideoCandidate(
        trackTitle: String,
        trackArtist: String,
        candidate: VideoMatchCandidate,
        preferredVideoId: String? = null,
        targetDurationMs: Long? = null,
        trackAlbum: String? = null,
        expectedArtistChannelId: String? = null,
    ): ScoredVideoMatch? {
        val trackDecomp = decomposeTitle(trackTitle, trackArtist)
        val candDecomp = decomposeTitle(candidate.title, trackArtist, trackDecomp.coreTitle)

        val candArtistNorm = normalize(candidate.artist)
        val candTitleNorm = normalize(candidate.title)

        // Reject Topic / Art Tracks / Shorts (<45s) / unexpected remixes & static lyric uploads
        if (candidate.isAudioArtTrack || candidate.isShortForm) return null
        if (candArtistNorm.endsWith(" - topic") || candArtistNorm == "topic" || candArtistNorm.contains("art track")) {
            return null
        }
        if (candDecomp.hasStaticOrSpamCue || candDecomp.hasShortFormCue) return null
        if (MV_ONLY_DISALLOWED_MARKERS.any { candTitleNorm.contains(it) }) return null
        if (hasUnofficialChannelName(candidate.artist, trackArtist)) return null
        val allowedVariants = trackDecomp.detectedVariants
        if ((candDecomp.detectedVariants - allowedVariants).isNotEmpty()) return null

        val durSec = candidate.durationSeconds?.toLong()
        if (durSec != null && durSec in 1L..45L) return null

        val targetMs = targetDurationMs?.takeIf { it > 10_000L }
        val candDurMs = durSec?.takeIf { it > 0L }?.times(1_000L)
        if (targetMs != null && candDurMs != null) {
            val diffMs = candDurMs - targetMs
            if (diffMs > 45_000L || diffMs < -20_000L) return null
        }

        // Tokenize core titles using whole-token boundaries (stops "0" matching "2024"!)
        // For bilingual titles ("足跡 - Brave the unknown - - Ashiato - Brave the unknown -"),
        // evaluate BOTH full tokens AND clean Latin/primary segment, picking the strongest valid overlap.
        val dedupTitle = buildCleanSearchTitle(trackTitle, trackArtist)
        val rawCoreTokens = tokenize(trackDecomp.coreTitle, stripVideoFiller = false)
            .ifEmpty { tokenize(trackTitle, stripVideoFiller = false) }
            .distinct()
        val dedupTokens = tokenize(dedupTitle, stripVideoFiller = false).distinct()
        val preserveSet = (rawCoreTokens + dedupTokens).toSet()

        val targetTitleSets = buildList {
            if (rawCoreTokens.isNotEmpty()) add(rawCoreTokens)
            if (dedupTokens.isNotEmpty()) add(dedupTokens)
            // For bilingual YTM titles ("プロポーズ - propose", "あぶく - Bubble"), each script half
            // is a complete title alias so MVs using only the native or English script pass coverage.
            val bilingualHalves = trackDecomp.coreTitle
                .split(Regex("""\s+-+\s+-\s+|\s+--\s+|\s+[–—-]\s+"""))
                .map { it.trim(' ', '-', '–', '—').trim() }
                .filter { it.isNotBlank() }
            val hasNonAsciiHalf = bilingualHalves.any { seg -> seg.any { it.code > 127 } }
            val hasAsciiHalf = bilingualHalves.any { seg -> seg.any { it in 'a'..'z' || it in 'A'..'Z' } }
            if (bilingualHalves.size >= 2 && hasNonAsciiHalf && hasAsciiHalf) {
                bilingualHalves.forEach { half ->
                    val halfTokens = tokenize(half, stripVideoFiller = false).distinct()
                    if (halfTokens.isNotEmpty()) add(halfTokens)
                }
            }
        }
        val candCoreTokensList = tokenize(candDecomp.coreTitle, stripVideoFiller = true, preserveTokens = preserveSet)
            .ifEmpty { tokenize(candidate.title, stripVideoFiller = false) }
        val candCoreTokens = candCoreTokensList.toSet()
        val candExpanded = candCoreTokens.flatMap(::expandTokenForms).toSet()

        val targetCoreTokens = targetTitleSets
            .maxByOrNull { tokens ->
                val hits = tokens.count { tokenMatches(it, candCoreTokens, candExpanded) }
                (hits.toDouble() / tokens.size.toDouble()) * 100.0 + minOf(hits, 4)
            }
            ?: rawCoreTokens

        if (targetCoreTokens.isEmpty() || candCoreTokens.isEmpty()) return null

        val matchedCount = targetCoreTokens.count { tokenMatches(it, candCoreTokens, candExpanded) }
        val titleCoverage = matchedCount.toDouble() / targetCoreTokens.size.toDouble()
        if (titleCoverage < 0.60) return null

        // For ultra-short titles (1-2 tokens, e.g. "0" or "X"), reject bloated unrelated video titles
        val targetExpandedAll = targetCoreTokens.flatMap(::expandTokenForms).toSet()
        val artistTokens = tokenize(trackArtist, stripVideoFiller = false).toSet()
        val albumTokens = tokenize(trackAlbum.orEmpty(), stripVideoFiller = false).toSet()
        val leftoverTokens = (candCoreTokens - targetExpandedAll - artistTokens - albumTokens - preserveSet)
            .filterNot { it in VIDEO_FILLER_WORDS }

        val targetNormSet = targetCoreTokens.toSet()
        val exactCoreMatch = candDecomp.normCoreTitle == trackDecomp.normCoreTitle ||
            candDecomp.normCoreTitle == normalize(dedupTitle) ||
            candDecomp.quotedTitles.any { normalize(it) == trackDecomp.normCoreTitle } ||
            (targetCoreTokens.size == 1 && candCoreTokens == targetNormSet) ||
            (candCoreTokensList.size == targetCoreTokens.size && targetCoreTokens.all { tokenMatches(it, candCoreTokens, candExpanded) })

        if (targetCoreTokens.size == 1 && leftoverTokens.size > 2 && !exactCoreMatch) {
            return null
        }

        // Artist verification gate (including official account boost so verified artists always beat fan uploads)
        val isOfficialAccount = isOfficialAccountForArtist(
            channelName = candidate.artist,
            channelId = candidate.channelId,
            isVerifiedChannel = candidate.isVerifiedArtistChannel,
            expectedArtist = trackArtist,
            expectedArtistChannelId = expectedArtistChannelId,
        )
        val wantArtists = splitArtists(trackArtist)
        val candCombined = "$candTitleNorm $candArtistNorm"
        val channelIdMatch = !expectedArtistChannelId.isNullOrBlank() && candidate.channelId == expectedArtistChannelId
        val artistInChannel = wantArtists.any { a ->
            artistTextMatches(candidate.artist, a) || candArtistNorm.contains(a) || transliterateKanaToRomaji(candArtistNorm).contains(a)
        }
        val artistInTitle = candDecomp.artistConfirmedInTitle || wantArtists.any { a ->
            artistTextMatches(candidate.title, a) || Regex("(^|\\s)${Regex.escape(a)}($|\\s)").containsMatchIn(candCombined)
        }
        val isOfficialLabel = OFFICIAL_LABEL_HINTS.any { candArtistNorm.contains(it) }
        val albumWords = tokenize(trackAlbum.orEmpty(), stripVideoFiller = true).toSet()
        val albumHit = isOfficialLabel && albumWords.isNotEmpty() &&
            albumWords.count { it in candCoreTokens }.toDouble() / albumWords.size >= 0.50

        if (wantArtists.isNotEmpty() && !isOfficialAccount && !channelIdMatch && !artistInChannel && !artistInTitle && !albumHit) {
            return null
        }

        val officialBonus = buildDoubleScore(
            isOfficialAccount to 24.0,
            candidate.isOfficialMusicVideo to 18.0,
            candDecomp.hasExplicitOfficialMvCue to 13.0,
            isOfficialLabel to 4.0,
            candidate.isVerifiedArtistChannel to 6.5,
            channelIdMatch to 10.0,
        )
        val artistBonus = when {
            channelIdMatch -> 14.0
            artistInChannel && artistInTitle -> 13.0
            artistInChannel -> 11.0
            artistInTitle -> 8.5
            albumHit -> 7.0
            else -> 0.0
        }
        val exactBonus = when {
            exactCoreMatch -> 14.0
            candDecomp.normCoreTitle.contains(trackDecomp.normCoreTitle) && trackDecomp.normCoreTitle.length >= 4 -> 5.0
            else -> 0.0
        }
        val extraPenalty = when {
            targetCoreTokens.size <= 2 -> leftoverTokens.size * 3.5
            leftoverTokens.size > 2 -> (leftoverTokens.size - 2) * 1.8
            else -> 0.0
        }
        val variantAdj = when {
            allowedVariants.isNotEmpty() && allowedVariants.any { it in candDecomp.detectedVariants } -> 8.0
            allowedVariants.isNotEmpty() && candDecomp.detectedVariants.isEmpty() -> -5.0
            else -> 0.0
        }
        val preferredBonus = if (candidate.videoId == preferredVideoId) 2.5 else 0.0
        val durScore = durationScore(targetDurationMs, candidate.durationSeconds)

        val totalScore = (titleCoverage * 14.0) +
            exactBonus +
            artistBonus +
            officialBonus +
            preferredBonus +
            durScore +
            variantAdj -
            extraPenalty

        if (totalScore < 20.0) return null

        return ScoredVideoMatch(
            score = totalScore,
            exactCoreTitleMatch = exactCoreMatch,
            isExplicitOfficialMv = candidate.isOfficialMusicVideo || candDecomp.hasExplicitOfficialMvCue,
            decomposed = candDecomp,
        )
    }

    internal fun hasUnofficialChannelName(channelName: String?, expectedArtist: String): Boolean {
        val cleanChannel = channelName?.trim().orEmpty()
        if (cleanChannel.isBlank()) return false
        val normChannel = normalize(cleanChannel)
        val expectedNorm = normalize(expectedArtist)
        return UNOFFICIAL_CHANNEL_WORDS.any { word ->
            val wordMatchesChannel = if (word.any { it.code > 127 }) {
                normChannel.contains(word)
            } else {
                Regex("""(^|\s)${Regex.escape(word)}($|\s)""").containsMatchIn(normChannel)
            }
            wordMatchesChannel && !expectedNorm.contains(word)
        }
    }

    /**
     * Strictly verifies that a channel belongs to an official Artist or verified Record Label
     * (never fan edits, status pages, or random unverified uploaders).
     */
    fun isOfficialAccountForArtist(
        channelName: String?,
        channelId: String?,
        isVerifiedChannel: Boolean,
        expectedArtist: String,
        expectedArtistChannelId: String? = null,
    ): Boolean {
        if (!expectedArtistChannelId.isNullOrBlank() && !channelId.isNullOrBlank() && channelId == expectedArtistChannelId) {
            return true
        }
        val cleanChannel = channelName?.trim().orEmpty()
        if (cleanChannel.isBlank() || cleanChannel.equals("Unknown artist", ignoreCase = true)) {
            return false
        }
        val normChannel = normalize(cleanChannel)
        if (normChannel.endsWith(" - topic") || normChannel == "topic" || normChannel.contains("art track")) {
            return false
        }
        if (hasUnofficialChannelName(cleanChannel, expectedArtist)) return false

        val wantArtists = splitArtists(expectedArtist)
        val channelMatchesArtist = wantArtists.any { want ->
            artistTextMatches(cleanChannel, want) ||
                normChannel == want ||
                transliterateKanaToRomaji(normChannel) == transliterateKanaToRomaji(want)
        }
        val isOfficialLabel = OFFICIAL_LABEL_HINTS.any { label -> normChannel.contains(label) }

        // Must have YouTube verification / Official Artist badge AND represent the Artist or a major Record Label
        return isVerifiedChannel && (channelMatchesArtist || isOfficialLabel)
    }

    /**
     * Scores a YouTube Short / short-form vertical visual clip for Spotify-style Canvas playback.
     * Intentionally rejects fan edits, unverified channels, static status/lyrics clips, and wrong songs.
     */
    fun scoreShortCanvasCandidate(
        trackTitle: String,
        trackArtist: String,
        candidate: VideoMatchCandidate,
        expectedArtistChannelId: String? = null,
    ): ScoredVideoMatch? {
        val durSec = candidate.durationSeconds
        if (durSec != null && (durSec < 3 || durSec > 65)) return null

        val trackDecomp = decomposeTitle(trackTitle, trackArtist)
        val candDecomp = decomposeTitle(candidate.title, trackArtist, trackDecomp.coreTitle)

        val candArtistNorm = normalize(candidate.artist)
        val lowerTitle = normalize(candidate.title)
        if (candidate.isAudioArtTrack) return null
        if (candArtistNorm.endsWith(" - topic") || candArtistNorm == "topic") return null
        if (STATIC_SHORT_MARKERS.any { lowerTitle.contains(it) }) return null
        if ((candDecomp.detectedVariants - trackDecomp.detectedVariants).isNotEmpty()) return null

        // When uploader metadata is already known on the search card, strictly reject non-official accounts early!
        val hasCardUploader = candidate.artist.isNotBlank() && !candidate.artist.equals("Unknown artist", ignoreCase = true)
        if (hasCardUploader && !isOfficialAccountForArtist(
                channelName = candidate.artist,
                channelId = candidate.channelId,
                isVerifiedChannel = candidate.isVerifiedArtistChannel,
                expectedArtist = trackArtist,
                expectedArtistChannelId = expectedArtistChannelId,
            )
        ) {
            return null
        }

        val targetTokens = tokenize(trackDecomp.coreTitle, stripVideoFiller = false)
            .ifEmpty { tokenize(trackTitle, stripVideoFiller = false) }
        val preserveSet = targetTokens.toSet()
        val candTokensList = tokenize(candDecomp.coreTitle, stripVideoFiller = true, preserveTokens = preserveSet)
            .ifEmpty { tokenize(candidate.title, stripVideoFiller = false) }
        val candTokens = candTokensList.toSet()
        val candExpanded = candTokens.flatMap(::expandTokenForms).toSet()
        if (targetTokens.isEmpty() || candTokens.isEmpty()) return null

        val matchedCount = targetTokens.count { tokenMatches(it, candTokens, candExpanded) }
        val titleCoverage = matchedCount.toDouble() / targetTokens.size.toDouble()
        if (titleCoverage < 0.70) return null

        // Strict artist gate even on Shorts cards lacking ownerText (requires artist in title/channel)
        val wantArtists = splitArtists(trackArtist)
        val channelIdMatch = !expectedArtistChannelId.isNullOrBlank() && candidate.channelId == expectedArtistChannelId
        val artistInChannel = wantArtists.any { a ->
            artistTextMatches(candidate.artist, a) || candArtistNorm.contains(a) || transliterateKanaToRomaji(candArtistNorm).contains(a)
        }
        val artistInTitle = candDecomp.artistConfirmedInTitle || wantArtists.any { a -> artistTextMatches(candidate.title, a) }
        val isOfficialLabel = OFFICIAL_LABEL_HINTS.any { candArtistNorm.contains(it) }
        if (wantArtists.isNotEmpty() && !channelIdMatch && !artistInChannel && !artistInTitle && !isOfficialLabel) {
            return null
        }

        val targetExpandedAll = targetTokens.flatMap(::expandTokenForms).toSet()
        val artistTokens = tokenize(trackArtist, stripVideoFiller = false).toSet()
        val leftoverTokens = (candTokens - targetExpandedAll - artistTokens)
            .filterNot { it in VIDEO_FILLER_WORDS }

        val exactCoreMatch = candDecomp.normCoreTitle == trackDecomp.normCoreTitle ||
            candDecomp.quotedTitles.any { normalize(it) == trackDecomp.normCoreTitle } ||
            (targetTokens.size == 1 && candTokens == targetTokens.toSet())
        if (targetTokens.size == 1 && leftoverTokens.size > 3 && !exactCoreMatch) return null

        // Duration sweet spot: 4..20s loops feel just like native Spotify Canvas
        val durScore = when (durSec) {
            null -> 2.0
            in 4..20 -> 9.0
            in 21..40 -> 5.5
            else -> 2.0
        }
        val intentBonus = buildDoubleScore(
            candDecomp.hasCanvasVisualCue to 12.0,
            candDecomp.hasExplicitOfficialMvCue to 8.0,
            candDecomp.hasShortFormCue to 4.5,
            candidate.isShortForm to 6.0,
            candidate.isVerifiedArtistChannel to 18.0,
            channelIdMatch to 20.0,
            isOfficialLabel to 6.0,
        )
        val artistScore = if (artistInChannel) 11.0 else if (artistInTitle) 7.5 else 3.0
        val extraPenalty = leftoverTokens.size * 2.2

        val totalScore = (titleCoverage * 14.0) +
            (if (exactCoreMatch) 12.0 else 0.0) +
            artistScore +
            intentBonus +
            durScore -
            extraPenalty

        if (totalScore < 22.0) return null

        return ScoredVideoMatch(
            score = totalScore,
            exactCoreTitleMatch = exactCoreMatch,
            isExplicitOfficialMv = candDecomp.hasCanvasVisualCue || candDecomp.hasExplicitOfficialMvCue,
            decomposed = candDecomp,
        )
    }

    private fun buildDoubleScore(vararg pairs: Pair<Boolean, Double>): Double {
        var total = 0.0
        for ((flag, pts) in pairs) {
            if (flag) total += pts
        }
        return total
    }
}
