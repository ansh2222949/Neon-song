package com.neonsong.app.data.lossless

import android.util.Log
import com.neonsong.app.data.artwork.awaitSuccessfulBodyOrNull
import com.neonsong.app.data.plugin.ModuleManager
import com.neonsong.app.data.addon.AddonClient
import com.neonsong.app.data.addon.AddonTrack
import com.neonsong.app.data.addon.AddonStream
import com.neonsong.app.data.local.SettingsPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class LosslessAudioStream(
    val url: String,
    val mimeType: String = "application/dash+xml",
    /** 0 means unknown; never assume 16 for an unmeasured depth. */
    val bitDepth: Int = 0,
    val samplingRate: Double = 44.1,
    val formatId: Int = 6,
    val bitrateKbps: Int? = null,
    val trackId: Long = 0,
    val durationSeconds: Int = 0,
    val audioCodecOverride: String? = null,
)

data class BackendCredentials(
    val baseUrl: String = "",
    val apiKey: String = "",
    val isAddon: Boolean = false,
)

/** URI or inline MPD extracted from `/trackManifests`. */
data class AtmosManifestRef(
    val mpdUri: String? = null,
    val mpdXml: String? = null,
    val mpdBase64: String? = null,
)

private data class TidalCandidateItem(
    val id: Long,
    val title: String,
    val duration: Int = 0,
    val performerName: String = "",
    val albumArtistName: String = "",
    val albumTitle: String = "",
    val performers: String = "",
    val isAtmos: Boolean = false,
    val isSpatial: Boolean = false,
    val rawAddonId: String = "",
    /** Addon search flag (HI_RES_LOSSLESS vs LOSSLESS). Upstream answers a
     *  hi_res /stream with HTTP 200 + 16-bit on CD-only masters instead of
     *  an error, so without this the resolver stops at the first
     *  downgraded success and a 24-bit master later in the list is never
     *  tried. */
    val audioQuality: String = "",
    val bitDepth: Int? = null,
    val directStreamUrl: String? = null,
) {
    fun isHiResFlagged(): Boolean =
        (bitDepth ?: 0) > 16 ||
            audioQuality.contains("HI_RES", ignoreCase = true) ||
            audioQuality.contains("HI-RES", ignoreCase = true) ||
            audioQuality.contains("24-BIT", ignoreCase = true) ||
            audioQuality.contains("24BIT", ignoreCase = true) ||
            audioQuality.contains("24/")
}

@Singleton
class LosslessMusicApi @Inject constructor(
    okHttpClient: OkHttpClient,
    private val moduleManager: ModuleManager,
    private val settingsPreferences: SettingsPreferences,
) {
    private val client = okHttpClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()
    private val resolutionClient = client.newBuilder()
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedCredentials: BackendCredentials? = null
    @Volatile
    private var cachedModuleCreds: BackendCredentials? = null
    @Volatile
    private var consecutiveFailures = 0
    @Volatile
    private var failureCooldownUntilMs = 0L

    private fun recordBackendFailure(networkError: Boolean) {
        val count = ++consecutiveFailures
        if (networkError || count >= 3) {
            val backoffMs = (15_000L * (1L shl (count - 1).coerceAtMost(3))).coerceAtMost(120_000L)
            failureCooldownUntilMs = System.currentTimeMillis() + backoffMs
        }
    }
    val isConfigured: Boolean
        get() {
            if (System.currentTimeMillis() < failureCooldownUntilMs) return false
            val addonUrl = settingsPreferences.addonUrl.value
            return settingsPreferences.addonEnabled.value && !addonUrl.isNullOrBlank()
        }

    /**
     * True only while a recent backend failure is backing off. Unlike
     * [isConfigured] (false on cold start before JNI loads — gating on it
     * killed lossless entirely, see d625587), this is safe to skip on:
     * the backend just failed, so attempting would only burn the resolve
     * timeout before falling back to YouTube anyway.
     */
    val isCoolingDown: Boolean
        get() = System.currentTimeMillis() < failureCooldownUntilMs

    companion object {
        // Quality presets
        const val QUALITY_DOLBY_ATMOS = 28 // Dolby Atmos Spatial Audio
        const val QUALITY_MAX_HI_RES = 27 // Up to 24-bit / 192 kHz
        const val QUALITY_HI_RES_96 = 7   // Up to 24-bit / 96 kHz
        const val QUALITY_CD_LOSSLESS = 6 // 16-bit / 44.1 kHz FLAC
        const val QUALITY_MP3_320 = 5     // 320 kbps MP3 / AAC High
        const val QUALITY_DATA_SAVER = 4  // 96 kbps HE-AAC Data Saver
        const val QUALITY_YOUTUBE = -1    // YouTube Music standard stream

        fun getQualityAttemptOrder(preferred: Int): List<Int> {
            // YouTube is strict: no lossless attempt, no upgrade. Empty = caller goes straight to YouTube.
            if (preferred == QUALITY_YOUTUBE) return emptyList()
            // Atmos only when explicitly selected: atmos -> hi-res -> CD -> 320, then YouTube.
            // Data Saver (96k) is skipped — YouTube 128-256k beats it; tried only when explicitly chosen.
            if (preferred == QUALITY_DOLBY_ATMOS) {
                return listOf(
                    QUALITY_DOLBY_ATMOS,
                    QUALITY_MAX_HI_RES,
                    QUALITY_HI_RES_96,
                    QUALITY_CD_LOSSLESS,
                    QUALITY_MP3_320,
                )
            }
            // Hi-Res steps DOWN only, never up to Atmos. YouTube last.
            if (preferred == QUALITY_MAX_HI_RES) {
                return listOf(
                    QUALITY_MAX_HI_RES,
                    QUALITY_HI_RES_96,
                    QUALITY_CD_LOSSLESS,
                    QUALITY_MP3_320,
                )
            }
            if (preferred == QUALITY_HI_RES_96) {
                return listOf(
                    QUALITY_HI_RES_96,
                    QUALITY_CD_LOSSLESS,
                    QUALITY_MP3_320,
                )
            }
            // Lower tiers: preferred first, then higher above, then lower below.
            // Never includes Atmos (28) — Atmos plays only when explicitly selected.
            // Data Saver is excluded from fallback (YouTube beats 96k) unless explicitly chosen.
            val tiersAscending = listOf(
                QUALITY_DATA_SAVER,
                QUALITY_MP3_320,
                QUALITY_CD_LOSSLESS,
                QUALITY_HI_RES_96,
                QUALITY_MAX_HI_RES,
            )
            val index = tiersAscending.indexOf(preferred)
            if (index == -1) return listOf(QUALITY_MAX_HI_RES, QUALITY_HI_RES_96, QUALITY_CD_LOSSLESS, QUALITY_MP3_320)

            val preferredQuality = tiersAscending[index]
            val above = tiersAscending.subList(index + 1, tiersAscending.size)
            val below = tiersAscending.subList(0, index).reversed()

            return (listOf(preferredQuality) + above + below)
                .distinct()
                .filter { it != QUALITY_DATA_SAVER || preferred == QUALITY_DATA_SAVER }
        }

        private val MANIFEST_CODECS = Regex("""codecs="([^"]+)"""")
        private val ATMOS_CODEC = Regex(
            """(?:\batmos\b|\bdolby[\s._-]+atmos\b|\bec\+3\b|\beac3[-_ ]?joc\b|\bjoc\b)""",
            RegexOption.IGNORE_CASE,
        )
        private val EAC3_CODEC = Regex("""(?:\bec-3\b|\bec3\b|\beac3\b)""", RegexOption.IGNORE_CASE)
        private val AC3_CODEC = Regex("""(?:\bac-3\b|\bac3\b)""", RegexOption.IGNORE_CASE)
        private val MANIFEST_SAMPLE_RATE = Regex("""audioSamplingRate="(\d+)"""", RegexOption.IGNORE_CASE)
        // Tidal rendition id carries ground truth: id="FLAC_HIRES,48000,24".
        // Parsed when present so a missing/slow probe or stale catalogue tier
        // can never downgrade a real 24-bit rendition to a fabricated 16.
        private val MANIFEST_RENDITION = Regex("""Representation[^>]*id="[^"]*,(\d+),(\d+)"""", RegexOption.IGNORE_CASE)

        /** True only when the DASH manifest explicitly identifies Atmos or JOC. */
        fun isAtmosManifest(mpdXml: String): Boolean {
            if (mpdXml.isBlank()) return false
            return ATMOS_CODEC.containsMatchIn(mpdXml)
        }

        fun isSpatialManifest(mpdXml: String): Boolean {
            if (mpdXml.isBlank()) return false
            val lower = mpdXml.lowercase()
            return lower.contains("mha1") || lower.contains("mhm1") || lower.contains("mpeg-h") ||
                lower.contains("360ra") || lower.contains("sony_360") || lower.contains("spatial")
        }

        /** First `codecs=` value inside a base64 DASH data URL, or null when unreadable. */
        fun manifestCodecOf(dataUrl: String): String? {
            val b64 = dataUrl.substringAfter("base64,", "").trim()
            if (b64.isEmpty()) return null
            return runCatching {
                val xml = String(
                    android.util.Base64.decode(b64, android.util.Base64.DEFAULT),
                    Charsets.UTF_8,
                ).lowercase()
                MANIFEST_CODECS.find(xml)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }

        /** Extract audioSamplingRate from base64 DASH data URL or XML. */
        fun manifestSampleRateOf(dataUrl: String): Int? {
            val b64 = dataUrl.substringAfter("base64,", "").trim()
            val xml = if (b64.isNotEmpty() && dataUrl.startsWith("data:application/dash+xml")) {
                runCatching {
                    String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
                }.getOrNull()
            } else if (dataUrl.trimStart().startsWith("<")) {
                dataUrl
            } else null
            if (xml.isNullOrBlank()) return null
            return MANIFEST_SAMPLE_RATE.find(xml)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }
        }

        /** Depth from the rendition id (`FLAC_HIRES,48000,24` -> 24). Null when unreadable. */
        fun manifestBitDepthOf(dataUrl: String): Int? {
            val b64 = dataUrl.substringAfter("base64,", "").trim()
            val xml = if (b64.isNotEmpty() && dataUrl.startsWith("data:application/dash+xml")) {
                runCatching {
                    String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
                }.getOrNull()
            } else if (dataUrl.trimStart().startsWith("<")) {
                dataUrl
            } else null
            if (xml.isNullOrBlank()) return null
            return MANIFEST_RENDITION.find(xml)?.groupValues?.getOrNull(2)?.toIntOrNull()?.takeIf { it in 8..32 }
        }

        /** True only for codec labels that explicitly signal Atmos/JOC. */
        fun isAtmosCodec(codec: String?): Boolean {
            return codec?.let(ATMOS_CODEC::containsMatchIn) == true
        }

        fun isEac3Codec(codec: String?): Boolean =
            codec?.let(EAC3_CODEC::containsMatchIn) == true

        fun isAc3Codec(codec: String?): Boolean =
            codec?.let(AC3_CODEC::containsMatchIn) == true

        fun isLossyDolbyCodec(codec: String?): Boolean =
            isEac3Codec(codec) || isAc3Codec(codec)

        fun isSpatialAudioCodec(codec: String?): Boolean =
            isAtmosCodec(codec) ||
                codec?.contains("mha1", ignoreCase = true) == true ||
                codec?.contains("mhm1", ignoreCase = true) == true

        fun dolbyCodecLabel(codec: String?): String? = when {
            isAtmosCodec(codec) -> "DOLBY ATMOS"
            isEac3Codec(codec) -> "DOLBY DIGITAL PLUS"
            isAc3Codec(codec) -> "DOLBY DIGITAL"
            else -> null
        }

        /** True only when a URL/manifest explicitly signals Atmos or JOC. */
        fun isAtmosStreamUrl(url: String): Boolean {
            if (url.startsWith("data:application/dash+xml")) {
                val b64 = url.substringAfter("base64,", "").trim()
                if (b64.isEmpty()) return false
                val xml = runCatching {
                    String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
                }.getOrNull() ?: return false
                return isAtmosManifest(xml)
            }
            return ATMOS_CODEC.containsMatchIn(url)
        }

        /** True when the stream points to a known prank or decoy CDN stream. */
        fun isDecoyStream(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.lowercase()
            return lower.contains("pranks-cdn") || lower.contains("definatelynagato")
        }

        /**
         * Pull an MPD URI or inline XML/base64 out of the many JSON shapes the
         * backend has used for `/trackManifests/?atmos=true`.
         */
        fun extractAtmosManifestRef(json: JSONObject): AtmosManifestRef? {
            fun fromObject(obj: JSONObject?): AtmosManifestRef? {
                if (obj == null) return null
                sequenceOf("uri", "url", "manifestUrl", "mpdUrl").forEach { key ->
                    val value = obj.optString(key)?.takeIf { it.isNotBlank() } ?: return@forEach
                    if (value.startsWith("http", ignoreCase = true)) {
                        return AtmosManifestRef(mpdUri = value)
                    }
                }
                val manifest = obj.optString("manifest")
                if (manifest.isNotBlank()) {
                    val trimmed = manifest.trimStart()
                    return when {
                        trimmed.startsWith("<") -> AtmosManifestRef(mpdXml = manifest)
                        trimmed.startsWith("http", ignoreCase = true) -> AtmosManifestRef(mpdUri = manifest)
                        else -> AtmosManifestRef(mpdBase64 = manifest)
                    }
                }
                return null
            }
            fun walk(obj: JSONObject?, depth: Int): AtmosManifestRef? {
                if (obj == null || depth > 6) return null
                fromObject(obj)?.let { return it }
                obj.optJSONObject("attributes")?.let { walk(it, depth + 1) }?.let { return it }
                obj.optJSONObject("data")?.let { walk(it, depth + 1) }?.let { return it }
                return null
            }
            return walk(json, 0)
        }

        fun parseSpatialFlags(item: JSONObject): Pair<Boolean, Boolean> {
            var atmos = false
            var spatial = false
            fun consider(raw: String?) {
                val m = raw?.uppercase().orEmpty()
                if (m.isBlank()) return
                if (isAtmosCodec(m)) atmos = true
                if (m.contains("360") || m.contains("SONY") || (m.contains("SPATIAL") && !m.contains("ATMOS"))) {
                    spatial = true
                }
            }
            val modes = item.optJSONArray("audioModes")
            val modeCount = modes?.length() ?: 0
            for (i in 0 until modeCount) consider(modes?.optString(i))
            val tags = item.optJSONObject("mediaMetadata")?.optJSONArray("tags")
                ?: item.optJSONArray("mediaMetadataTags")
            val tagCount = tags?.length() ?: 0
            for (i in 0 until tagCount) consider(tags?.optString(i))
            consider(item.optString("audioQuality"))
            return atmos to spatial
        }

        private const val TAG = "LosslessMusicApi"
        // Bug #2 ("same song, different language audio"): Tidal returns one
        // entry per language for Indian soundtracks (e.g. Devara Part 1 in
        // Telugu/Hindi/Tamil share title "Ayudha Pooja" and artist
        // "Kaala Bhairava"). 8s tolerated cross-language duration overlap,
        // so tighten to ±5s. Duration only vets when the caller supplies it.
        private const val MAX_DURATION_DIFFERENCE_SECONDS = 30
        // Language markers found in YouTube/Tidal titles and album names.
        // Used to veto same-title different-language matches (bug #2) and to
        // detect ambiguous candidate sets that must fall back to YouTube.
        private val LANGUAGE_TOKENS = setOf(
            "telugu", "tamil", "hindi", "kannada", "malayalam", "punjabi",
            "marathi", "gujarati", "bengali", "bhojpuri", "odia", "oriya",
            "assamese", "urdu", "sanskrit", "english", "spanish", "french",
            "german", "italian", "portuguese", "japanese", "korean", "chinese",
            "arabic", "turkish",
        )
        data class TitleParts(
            val words: List<String>,
            val core: String,
            val versions: Set<String>,
            val context: Set<String>,
        )

        private val VERSION_WORDS = setOf(
            "remix", "remixes", "rmx", "refix", "flip", "bootleg", "mashup", "medley",
            "live", "concert", "unplugged", "acoustic", "instrumental", "karaoke",
            "vocals", "vocal", "acapella", "acappella", "backing", "stems", "stem",
            "cover", "demo", "reprise", "remake", "rework", "extended", "edit",
            "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "symphonic",
            "part", "pt", "chapter", "atmos", "dolby", "spatial",
            "piano", "ver", "version", "tv", "anime", "game", "size", "short",
            "guitar", "violin", "cello", "flute", "sax", "saxophone", "orchestra", "strings",
            "orgel", "musicbox", "lullaby", "chiptune", "8bit", "parody", "meme",
            "offvocal", "inst", "arrangement", "arrange", "first", "take", "firsttake",
            "english", "japanese", "korean", "chinese", "spanish", "hindi", "tamil", "telugu",
            "french", "german", "italian", "russian", "slow", "fast", "mix", "dub",
            "chopped", "screwed",
        )

        private val NEUTRAL_SEGMENTS = setOf(
            "albumversion", "originalversion", "originalmix", "singleversion",
            "radioversion", "radioedit", "stereoversion", "monoversion",
            "studioversion", "fullversion", "standardversion", "explicitversion",
            "deluxeversion", "originaltrack", "audio", "officialaudio", "officialvideo",
            "musicvideo", "lyricvideo", "lyrics", "lyric", "visualizer", "4k", "hd",
        )

        private val NOISE_WORDS = setOf(
            "official", "video", "audio", "lyrics", "lyric", "lyrical", "visualizer",
            "song", "songs", "full", "music", "the", "and", "from", "feat", "ft",
            "featuring", "with", "new", "latest", "free", "download", "remaster",
            "remastered", "explicit", "clean", "bonus", "track", "deluxe", "original",
            "album", "single", "hd", "hq", "4k", "mp3", "ost", "soundtrack", "mv",
            "version", "versions", "mix", "mixes",
        )

        private val RECORD_LABELS = setOf(
            "tseries", "t series", "zeemusiccompany", "zeemusic", "zee music", "zee music company",
            "sonymusicindia", "sonymusic", "sony music", "sony music india",
            "yrf", "yashrajfilms", "tips", "tipsmusic", "tips official",
            "venus", "speedrecords", "speed records", "saregama", "geetmp3", "geet mp3",
            "whitehillmusic", "white hill music", "vyrloriginals", "vyrl", "desimusicfactory",
            "eros", "erosnow", "adityamusic", "aditya music", "laharimusic", "lahari music",
            "t-series", "sony", "universal", "warner",
        )

        private fun isRecordLabel(artist: String): Boolean {
            val norm = normalizeText(artist).replace(" ", "")
            return RECORD_LABELS.any { norm == it.replace(" ", "") || (it.length >= 4 && norm.contains(it.replace(" ", ""))) }
        }

        private val TRAILING_NOISE = setOf(
            "song", "songs", "video", "audio", "lyrics", "lyric", "lyrical",
            "official", "full", "hd", "hq", "4k", "mp3", "ost", "soundtrack", "mv", "track",
        )

        private val JOINING_WORDS = setOf("and")
        private val ARTIST_SEPARATORS =
            Regex("""\s*(?:[,&/;·|]|\band\b|\bx\b|\bvs\.?\b|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bwith\b)\s*""", RegexOption.IGNORE_CASE)

        private val DIACRITICS = Regex("[\\u0300-\\u036F]+")
        private val NON_ALPHANUMERIC = Regex("[^\\p{L}\\p{N}\\p{M}]+")
        private val MULTI_SPACE = Regex("\\s+")

        private val BRACKET_SEGMENT_REGEX = Regex("""[(\[]([^()\[\]]*)[)\]]""")
        private val DASH_SPLIT_REGEX = Regex("""\s*[-–—:|]+\s*""")
        private val FEAT_WORD_REGEX = Regex("""\b(?:feat|ft|featuring|with)\b.*""", RegexOption.IGNORE_CASE)
        private val WORD_SPLIT_REGEX = Regex("""[\s.·/]+""")
        private val NUMBER_TOKEN_REGEX = Regex("""\b\d+\b""")
        private val INITIALS_DOT_REGEX = Regex("""\b([a-z])\s*\.\s*(?=[a-z]\b)""")
        private val INITIALS_SPACE_REGEX = Regex("""\b([a-z])\s+(?=[a-z]\b)""")
        private val CREDIT_HYPHEN_SPLIT_REGEX = Regex("""\s+-\s+""")
        fun normalizeText(raw: String): String = Normalizer.normalize(
            Normalizer.normalize(raw, Normalizer.Form.NFD)
                .replace(DIACRITICS, ""),
            Normalizer.Form.NFC,
        )
            .lowercase(Locale.ROOT)
            .replace("$", "s")
            .replace(NON_ALPHANUMERIC, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
        private val TOPIC_CHANNEL_SUFFIX = Regex("""(?i)\s*[-–—]\s*topic\s*$|\s+topic\s*$""")
        private val CJK_BRACKET_TAG = Regex("""【[^】]*】""")
        private val PIPE_NOISE = Regex("""\s*\|.*$""")
        private val SOUNDTRACK_SUFFIX = Regex(
            """(?i)\s*[\[(]\s*(?:from\s+(?:the\s+)?(?:original\s+)?(?:motion\s+picture|movie|film|soundtrack)|soundtrack|ost)\s*(?:["“][^"”\r\n]+["”]|[^\])]+)?\s*[\])]\s*$|\s*[-–—|]\s*(?:from\s+(?:the\s+)?(?:original\s+)?(?:motion\s+picture|movie|film|soundtrack)|soundtrack|ost)\s*.*$""",
        )
        private val FEATURING_CLAUSE = Regex("""(?i)(?:\s*[\[(])?\s*(feat\.?|ft\.?|featuring|with)\s+.*$""")
        private val BRACKETED_DISPLAY_NOISE = Regex(
            """(?i)[\[(]\s*(?:explicit|clean|(?:official\s+)?(?:music\s+)?(?:audio|video|lyrics?|lyric\s+video|visualizer|hd|4k|mv|full\s+song|full\s+audio|prod\.?\s*(?:by\s*)?[^\])]+)|remaster(?:ed)?(?:\s*\d{2,4})?|\d{2,4}\s*remaster(?:ed)?|deluxe(?:\s*edition)?|bonus(?:\s*track)?|special\s*edition|anniversary(?:\s*edition)?|radio\s*edit|single\s*version|album\s*version|with\s+[^\])]+|from\s+[^\])]+)\s*[\])]""",
        )
        private val TRAILING_DISPLAY_NOISE = Regex(
            """(?i)\s*[-–—|]\s*(?:official\s+)?(?:music\s+)?(?:audio|video|lyrics?|visualizer|mv|full\s+song|coke\s*studio(?:\s*season\s*\d+)?|a\s*colors\s*show|tiny\s*desk|live\s*session|unplugged|acoustic\s*version)\s*$""",
        )
        private val VERSION_NOISE_REGEX = Regex(
            """(?i)\s*[\[(]\s*(?:remaster(?:ed)?(?:\s*\d{2,4})?|\d{2,4}\s*remaster(?:ed)?|deluxe(?:\s*edition)?|bonus(?:\s*track)?|radio\s*edit|single\s*version|album\s*version|anniversary(?:\s*edition)?|special\s*edition|original\s*mix|extended\s*mix|club\s*mix|acoustic|live(?:\s*at[^\])]*)?|edit|version|mono|stereo|clean|explicit|re-?recorded|pt\.?\s*\d+|part\s*\d+|from\s+[^\])]+)\s*[\])]|\s*[-–—|]\s*(?:remaster(?:ed)?(?:\s*\d{2,4})?|\d{2,4}\s*remaster(?:ed)?|deluxe(?:\s*edition)?|bonus(?:\s*track)?|radio\s*edit|single\s*version|album\s*version|anniversary(?:\s*edition)?|live(?:\s*at.*)?|acoustic|re-?recorded|mono|stereo|coke\s*studio.*|a\s*colors\s*show)\s*$""",
        )
        /** Atmos/Spatial version markers ("(Dolby Atmos)", "(Atmos)", "- Dolby Atmos",
         *  "(Spatial Audio)", "(360 Reality Audio)"). Stripped for title matching so an
         *  Atmos mix of the same song verifies against the stereo request title; the
         *  "atmos" identity-variant tag (below) still de-preferences it for stereo
         *  tiers while the Atmos boost/ordering prefers it when 28 is selected. */
        private val ATMOS_VERSION_MARKER = Regex(
            """(?i)[\[(]\s*(?:dolby\s+atmos|dolby|atmos|spatial\s+audio|spatial|360(?:\s*reality\s*audio)?|sony\s+360|mpeg-?\s*h)\s*[\])]|\s*[-–—]\s*(?:dolby\s+atmos|dolby|atmos|spatial\s+audio|spatial)\s*$""",
        )

        fun extractCoreTitle(title: String): String {
            return title
                .replace(SOUNDTRACK_SUFFIX, " ")
                .replace(VERSION_NOISE_REGEX, " ")
                .replace(ATMOS_VERSION_MARKER, " ")
                .replace(BRACKETED_DISPLAY_NOISE, " ")
                .replace(TRAILING_DISPLAY_NOISE, " ")
                .replace(FEATURING_CLAUSE, " ")
                .replace(MULTI_SPACE, " ")
                .trim()
        }

        fun parseTitle(raw: String, artist: String = "", album: String? = null): TitleParts {
            val versions = sortedSetOf<String>()
            val context = mutableSetOf<String>()
            var text = raw
                .replace(CJK_BRACKET_TAG, " ")
                .lowercase(Locale.ROOT)
                .replace("&", " and ")
                .replace("$", "s")

            // 1. Bracketed asides, innermost first: "(From "Satyamev Jayate")", "[Official Audio]"
            val bracketRegex = BRACKET_SEGMENT_REGEX
            repeat(3) {
                if (!bracketRegex.containsMatchIn(text)) return@repeat
                text = bracketRegex.replace(text) { match ->
                    classifySegment(match.groupValues[1], versions, context)
                    " "
                }
            }
            // Unbalanced bracket
            text.indexOfFirst { it == '(' || it == '[' }.takeIf { it >= 0 }?.let { open ->
                classifySegment(text.substring(open), versions, context)
                text = text.substring(0, open)
            }

            // 2. Dash-, colon-, and pipe-separated tails: "Animal - Arjan Vailly", "Paniyon Sa - Satyamev Jayate"
            val dashRegex = DASH_SPLIT_REGEX
            repeat(3) {
                val dash = dashRegex.find(text) ?: return@repeat
                val head = text.substring(0, dash.range.first).trim()
                val tail = text.substring(dash.range.last + 1).trim()
                if (head.isBlank() || tail.isBlank()) return@repeat

                if (isArtistOrAlbumName(head, artist, album)) {
                    classifySegment(head, versions, context)
                    text = tail
                } else if (isArtistOrAlbumName(tail, artist, album)) {
                    classifySegment(tail, versions, context)
                    text = head
                } else if (isSegmentMetadata(tail)) {
                    classifySegment(tail, versions, context)
                    text = head
                } else if (isSegmentMetadata(head)) {
                    classifySegment(head, versions, context)
                    text = tail
                } else {
                    classifySegment(tail, versions, context)
                    text = head
                }
            }

            // 3. Featuring clause
            text = text.replace(FEAT_WORD_REGEX, " ")

            var words = text.split(WORD_SPLIT_REGEX)
                .map { it.replace(NON_ALPHANUMERIC, "") }
                .filter { it.isNotEmpty() && it !in JOINING_WORDS }

            while (words.size > 1 && words.last() in TRAILING_NOISE) {
                words = words.dropLast(1)
            }

            return TitleParts(
                words = words,
                core = words.joinToString(""),
                versions = versions,
                context = context,
            )
        }

        private fun classifySegment(
            segment: String,
            versions: MutableSet<String>,
            context: MutableSet<String>,
        ) {
            val words = segment.split(WORD_SPLIT_REGEX)
                .map { it.replace(NON_ALPHANUMERIC, "") }
                .filter { it.isNotEmpty() }
            if (words.isEmpty()) return
            if (words.joinToString("") in NEUTRAL_SEGMENTS) return
            val marks = words.filter { it in VERSION_WORDS }
            if (marks.isNotEmpty()) {
                versions += marks
                return
            }
            context += words.filter { it.length > 2 && it !in NOISE_WORDS }
        }

        private fun isSegmentMetadata(segment: String): Boolean {
            val words = segment.split(WORD_SPLIT_REGEX)
                .map { it.replace(NON_ALPHANUMERIC, "") }
                .filter { it.isNotEmpty() }
            if (words.isEmpty()) return true
            if (words.joinToString("") in NEUTRAL_SEGMENTS) return true
            if (words.any { it in VERSION_WORDS }) return true
            return words.all { it in NOISE_WORDS || it in NEUTRAL_SEGMENTS || it in VERSION_WORDS }
        }

        private fun isArtistOrAlbumName(text: String, artist: String, album: String?): Boolean {
            if (text.isBlank()) return false
            val words = text.split(WORD_SPLIT_REGEX).map { it.replace(NON_ALPHANUMERIC, "") }.filter { it.isNotEmpty() }
            if (words.isEmpty()) return false

            val artistWords = artist.lowercase(Locale.ROOT).split(WORD_SPLIT_REGEX)
                .map { it.replace(NON_ALPHANUMERIC, "") }
                .filter { it.isNotEmpty() }
                .toSet()
            if (words.all { it in artistWords } || (artistWords.isNotEmpty() && artistWords.all { it in words })) return true

            for (part in text.split(ARTIST_SEPARATORS)) {
                val partWords = part.split(WORD_SPLIT_REGEX).map { it.replace(NON_ALPHANUMERIC, "") }.filter { it.isNotEmpty() }
                if (partWords.isNotEmpty() && artistWords.isNotEmpty() &&
                    (partWords.all { it in artistWords } || artistWords.all { it in partWords })) {
                    return true
                }
            }

            if (!album.isNullOrBlank()) {
                val albumWords = album.lowercase(Locale.ROOT).split(WORD_SPLIT_REGEX)
                    .map { it.replace(NON_ALPHANUMERIC, "") }
                    .filter { it.isNotEmpty() }
                    .toSet()
                if (words.all { it in albumWords } || (albumWords.isNotEmpty() && albumWords.all { it in words })) return true
            }

            return false
        }

        private val ARTIST_NOISE_WORDS = setOf("the", "and", "feat", "ft", "featuring", "with", "x", "topic")
        private val PERFORMING_ROLE_WORDS = setOf(
            "mainartist", "featuredartist", "performer", "vocal", "vocals", "vocalist", "singer",
        )
        private val UNREQUESTED_ARTIST_PROJECT_TOKENS = setOf(
            "first", "take", "cover", "tribute", "karaoke", "piano", "lullaby",
            "orchestra", "orchestral", "strings", "musicbox", "8bit", "chiptune", "kidz",
        )
        private val GENERIC_ALBUM_WORDS = setOf(
            "the", "best", "single", "album", "vol", "volume", "deluxe", "edition",
            "hits", "music", "song", "songs", "live", "one", "zero", "part",
            "remaster", "remastered", "expanded", "complete", "collection", "greatest",
            "track", "tracks", "original", "version", "ep", "lp", "ost", "soundtrack",
        )
        private val IDENTITY_VARIANT_PATTERNS = listOf(
            "live" to Regex("\\blive\\b"),
            "acoustic" to Regex("\\bacoustic\\b"),
            "karaoke" to Regex("\\bkaraoke\\b|カラオケ"),
            "instrumental" to Regex("\\binstrumental\\b|\\boff\\s*vocal\\b|\\binst\\b|オフボーカル"),
            "tribute" to Regex("\\btribute\\b"),
            "cover" to Regex("\\bcover\\b|歌ってみた|弾いてみた"),
            "remix" to Regex("\\bremix(?:ed)?\\b"),
            "mashup" to Regex("""\bmash[ -]?up\b|\b[a-z0-9]+\s+x\s+[a-z0-9]+\b"""),
            "demo" to Regex("\\bdemo\\b"),
            "slowed" to Regex("\\bslowed\\b"),
            "reverb" to Regex("\\breverb\\b"),
            "sped-up" to Regex("\\bsped up\\b|\\bspeed up\\b"),
            "nightcore" to Regex("\\bnightcore\\b"),
            "radio-edit" to Regex("\\bradio edit\\b"),
            "extended" to Regex("\\bextended(?: version| mix)?\\b"),
            "first-take" to Regex("""\bfirst\s+take\b"""),
            "piano-ver" to Regex("""\bpiano\s*(?:ver(?:sion)?|cover|solo|arrange(?:ment)?)\b|ピアノ"""),
            "orchestral" to Regex("""\borchestr(?:a|al)\b|\bsymphonic\b"""),
            "8bit" to Regex("""\b8[\s-]?bit\b|\bchiptune\b|\bmusic\s*box\b|\borgel\b|\blullaby\b"""),
            "parody" to Regex("""\bparody\b"""),
            "atmos" to Regex("\\bdolby\\b|\\batmos\\b|\\bspatial\\b|360\\s*reality|sony\\s*360"),
        )

        private fun hasNonAsciiLetter(value: String): Boolean = value.any { ch ->
            ch.code >= 128 && Character.isLetter(ch)
        }

        /**
         * YouTube Music formats bilingual titles as "Native - Romanized" (e.g. "うっせぇわ - Usseewa").
         * Extracts both independent forms when one half is non-Latin and the other is Latin.
         */
        internal fun extractBilingualTitles(
            rawTitle: String,
            artist: String = "",
            album: String? = null,
        ): List<String> {
            val cleaned = cleanForSearch(rawTitle)
            val parts = cleaned.split(Regex("""\s+[-–—/]\s+""")).map { it.trim() }.filter { it.isNotBlank() }
            if (parts.size != 2) return emptyList()
            val (left, right) = parts
            if (isArtistOrAlbumName(left, artist, album) || isArtistOrAlbumName(right, artist, album) ||
                isSegmentMetadata(left) || isSegmentMetadata(right)
            ) {
                return emptyList()
            }
            val leftNonAscii = hasNonAsciiLetter(left)
            val rightNonAscii = hasNonAsciiLetter(right)
            return if (leftNonAscii != rightNonAscii) listOf(left, right) else emptyList()
        }

        internal fun scoreTrackMatch(
            candidateTitle: String,
            candidateArtist: String,
            candidateAlbum: String = "",
            candidateDurationSec: Int = 0,
            targetTitle: String,
            targetArtist: String,
            expectedDurationSeconds: Int? = null,
            expectedAlbum: String? = null,
        ): Int? = verifiedMatchScore(
            item = TidalCandidateItem(
                id = 1L,
                title = candidateTitle,
                duration = candidateDurationSec,
                performerName = candidateArtist,
                albumArtistName = candidateArtist,
                albumTitle = candidateAlbum,
                performers = candidateArtist,
            ),
            title = targetTitle,
            artist = targetArtist,
            expectedDurationSeconds = expectedDurationSeconds,
            expectedAlbum = expectedAlbum,
        )

        internal fun buildCandidateQueries(
            title: String,
            artist: String,
            expectedAlbum: String? = null,
        ): List<String> {
            val cleanTitle = cleanForSearch(title).ifBlank { title }
            val cleanArtist = cleanForSearch(artist).ifBlank { artist }
            val bilingualTitles = extractBilingualTitles(title, cleanArtist, expectedAlbum)
            val parsedTarget = parseTitle(title, cleanArtist, expectedAlbum)
            val searchableTitle = (parsedTarget.words + parsedTarget.versions).joinToString(" ").ifBlank { cleanTitle }

            val artistList = cleanArtist.split(ARTIST_SEPARATORS)
                .map { cleanForSearch(it) }
                .filter { it.isNotBlank() }
            val primaryArtist = artistList.firstOrNull().orEmpty()
            val secondaryArtist = artistList.getOrNull(1).orEmpty()

            val titleQueries = (listOf(searchableTitle) + bilingualTitles)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            return buildList {
                for (tq in titleQueries) {
                    if (primaryArtist.isNotBlank()) add("$tq $primaryArtist".trim())
                }
                if (secondaryArtist.isNotBlank()) add("$searchableTitle $secondaryArtist".trim())
                titleQueries.forEach { add(it) }
                if (cleanArtist.isNotBlank() && cleanArtist != primaryArtist) add("$searchableTitle $cleanArtist".trim())
                if (parsedTarget.core.length >= 4 && parsedTarget.core.all { it.code < 128 }) {
                    add(foldTransliteration(searchableTitle).trim())
                }
            }.filter { it.isNotBlank() }.distinct()
        }

        internal fun verifiedMatchScoreForTesting(
            candidateTitle: String,
            candidateArtist: String,
            candidateAlbum: String = "",
            candidateDurationSec: Int = 0,
            targetTitle: String,
            targetArtist: String,
            expectedDurationSeconds: Int? = null,
            expectedAlbum: String? = null,
        ): Int? = scoreTrackMatch(
            candidateTitle,
            candidateArtist,
            candidateAlbum,
            candidateDurationSec,
            targetTitle,
            targetArtist,
            expectedDurationSeconds,
            expectedAlbum,
        )

        private fun verifiedMatchScore(
            item: TidalCandidateItem,
            title: String,
            artist: String,
            expectedDurationSeconds: Int?,
            expectedAlbum: String?,
        ): Int? {
            val matchArtist = cleanForSearch(artist).ifBlank { artist }
            val bilingualCandidates = extractBilingualTitles(title, matchArtist, expectedAlbum)
            val wantedVariants = (listOf(title) + bilingualCandidates)
                .distinct()
                .map { parseTitle(it, matchArtist, expectedAlbum) }
                .filter { it.core.isNotBlank() && it.core.any(Char::isLetterOrDigit) }
            val wanted = wantedVariants.firstOrNull() ?: return null
            val got = parseTitle(item.title, item.performerName, item.albumTitle)
            if (got.core.isBlank() || !got.core.any(Char::isLetterOrDigit)) return null

            // 1. Version agreement: asking for original must never land on remix, live, acoustic, karaoke, piano ver, etc.
            if (wantedVariants.none { it.versions == got.versions }) {
                Log.d(TAG, "reject candidate id=${item.id}: version mismatch wanted=${wanted.versions} got=${got.versions} for '$title'")
                return null
            }

            // Severe mismatches (karaoke, instrumental, tribute, cover, first take, piano solo, 8-bit, etc.)
            val targetVariants = identityVariants(title, matchArtist)
            val candidateVariants = identityVariants(item.title, item.performerName)
            val strictBlockTags = setOf(
                "instrumental", "karaoke", "tribute", "cover",
                "first-take", "piano-ver", "orchestral", "8bit", "parody",
            )
            val severeMismatch = strictBlockTags.any { tag ->
                !targetVariants.contains(tag) && candidateVariants.contains(tag)
            }
            if (severeMismatch) {
                Log.d(TAG, "reject candidate id=${item.id}: severe variant mismatch target=$targetVariants candidate=$candidateVariants for '$title'")
                return null
            }

            // Reject cover/tribute/first-take style project credits unless the caller explicitly asked for them
            val targetArtistNorm = normalizeText(matchArtist).split(' ').toSet()
            val targetTitleNorm = normalizeText(title).split(' ').toSet()
            val candidateArtistWords = normalizeText("${item.performerName} ${item.albumArtistName}").split(' ').filter { it.isNotEmpty() }.toSet()
            val hasUnrequestedProjectTag = candidateArtistWords.any { token ->
                token in UNREQUESTED_ARTIST_PROJECT_TOKENS &&
                    token !in targetArtistNorm &&
                    token !in targetTitleNorm
            }
            if (hasUnrequestedProjectTag) {
                Log.d(TAG, "reject candidate id=${item.id}: unrequested artist project credit '${item.performerName}' for '$title'")
                return null
            }

            // 2. Title core matching across wanted + any valid bilingual form ("うっせぇわ" / "Usseewa")
            var bestIsExact = false
            var bestIsNorm = false
            var bestIsPhonetic = false
            var bestIsFuzzy = false
            var bestCoreDistance = Int.MAX_VALUE
            for (w in wantedVariants) {
                val isExact = w.core == got.core
                val isNorm = w.core.replace(" ", "") == got.core.replace(" ", "")
                val bothAscii = w.core.all { it.code < 128 } && got.core.all { it.code < 128 }
                val isPhonetic = bothAscii && foldTransliteration(w.core) == foldTransliteration(got.core)
                val dist = levenshtein(w.core, got.core)
                val minLen = minOf(w.core.length, got.core.length)
                // Only allow tiny typo fuzzy match on longer Latin titles (never on CJK or 7-char words like "calling"/"falling")
                val isFuzzy = bothAscii && minLen >= 10 && dist <= (if (minLen >= 16) 2 else 1)
                if (isExact || isNorm || isPhonetic || isFuzzy) {
                    bestIsExact = bestIsExact || isExact
                    bestIsNorm = bestIsNorm || isNorm
                    bestIsPhonetic = bestIsPhonetic || isPhonetic
                    bestIsFuzzy = bestIsFuzzy || isFuzzy
                    if (dist < bestCoreDistance) bestCoreDistance = dist
                }
            }
            if (!bestIsExact && !bestIsNorm && !bestIsPhonetic && !bestIsFuzzy) return null

            val isExactCore = bestIsExact
            val isNormalizedCore = bestIsNorm
            val isPhoneticCore = bestIsPhonetic
            val coreDistance = if (bestCoreDistance == Int.MAX_VALUE) 0 else bestCoreDistance

            // 3. Artist verification & exact-master duration tie-break
            val hasArtistMatch = isVerifiedArtistMatch(
                targetArtist = matchArtist,
                performer = item.performerName,
                albumArtist = item.albumArtistName,
                performersText = item.performers,
            )

            val durationDifference = if (expectedDurationSeconds != null && expectedDurationSeconds > 0 && item.duration > 0) {
                kotlin.math.abs(item.duration - expectedDurationSeconds)
            } else null

            val isLabel = isRecordLabel(matchArtist)
            val hasAlbumCtx = hasAlbumOrContextOverlap(wanted, got, expectedAlbum, item.albumTitle)

            // When credits disagree (e.g. composer vs singer in regional music, or channel name like T-Series/Sony Music India):
            // Allow ONLY IF exact title master matches duration to within <= 2 seconds AND (it is a label OR strong album match)!
            val creditDisagreeOverride = !hasArtistMatch && (isExactCore || isNormalizedCore || isPhoneticCore) &&
                (isLabel || hasAlbumCtx) &&
                durationDifference != null && durationDifference <= 2

            if (!hasArtistMatch && !creditDisagreeOverride) {
                Log.d(TAG, "reject candidate id=${item.id}: artist mismatch target='$matchArtist' performer='${item.performerName}' for '$title'")
                return null
            }

            // Bug #2: same title + same artist in another language (Telugu vs Hindi vs Tamil)
            val expectedLanguages = extractLanguages("$title ${expectedAlbum.orEmpty()}")
            val candidateLanguages = extractLanguages("${item.title} ${item.albumTitle}")
            if (expectedLanguages.isNotEmpty() && candidateLanguages.isNotEmpty() &&
                expectedLanguages.intersect(candidateLanguages).isEmpty()
            ) {
                Log.d(TAG, "reject candidate id=${item.id} title='${item.title}' album='${item.albumTitle}': language mismatch expected=$expectedLanguages candidate=$candidateLanguages for '$title'")
                return null
            }

            // 4. Duration ceiling
            val maxDurationDifference = when {
                hasArtistMatch && isExactCore -> 45
                hasArtistMatch -> 35
                else -> 2 // Credit disagree override strictly capped at 2 seconds
            }
            if (durationDifference != null && durationDifference > maxDurationDifference) {
                Log.d(TAG, "reject candidate id=${item.id}: duration ${item.duration}s vs expected ${expectedDurationSeconds}s (Δ${durationDifference}s > ${maxDurationDifference}s) for '$title'")
                return null
            }

            // 5. Scoring
            var score = 1_000 - coreDistance * 30
            if (isExactCore) score += 400
            else if (isNormalizedCore) score += 300
            else if (isPhoneticCore) score += 200

            if (hasArtistMatch) {
                score += 300
            } else {
                // Master tie-break penalty so any credited candidate beats it
                score -= 300
            }

            // Context alignment (shared movie/album/soundtrack name in brackets or packaging)
            if (wanted.context.isNotEmpty() && got.context.isNotEmpty() && wanted.context.any { it in got.context }) {
                score += 200
            }

            expectedAlbum?.takeIf(String::isNotBlank)?.let { album ->
                val normExpected = normalizeTitle(album, "")
                val normCandidate = normalizeTitle(item.albumTitle, "")
                if (normExpected.isNotBlank() && normCandidate.isNotBlank()) {
                    when {
                        normExpected == normCandidate -> score += 500
                        normCandidate.contains(normExpected) || normExpected.contains(normCandidate) -> score += 300
                        else -> {
                            val expTokens = normExpected.split(' ').filter { it.length > 1 }.toSet()
                            val candTokens = normCandidate.split(' ').filter { it.length > 1 }.toSet()
                            val expNumbers = NUMBER_TOKEN_REGEX.findAll(normExpected).map { it.value }.toSet()
                            val candNumbers = NUMBER_TOKEN_REGEX.findAll(normCandidate).map { it.value }.toSet()
                            val numbersClash = expNumbers.isNotEmpty() && candNumbers.isNotEmpty() && expNumbers != candNumbers
                            val overlap = expTokens.intersect(candTokens).size
                            if (!numbersClash && expTokens.isNotEmpty() && overlap >= minOf(2, expTokens.size) && overlap * 2 >= expTokens.size) {
                                score += 150
                            } else {
                                score -= 100
                                Log.d(TAG, "album mismatch penalty id=${item.id}: expected='$album' candidate='${item.albumTitle}' for '$title'")
                            }
                        }
                    }
                }
            }
            durationDifference?.let { score += (maxDurationDifference - it) * 5 }
            return score
        }

        private fun extractLanguages(raw: String): Set<String> {
            if (raw.isBlank()) return emptySet()
            return normalizeText(raw).split(' ').toSet().intersect(LANGUAGE_TOKENS)
        }

        private fun hasAlbumOrContextOverlap(
            wanted: TitleParts,
            got: TitleParts,
            expectedAlbum: String?,
            candidateAlbum: String?,
        ): Boolean {
            if (wanted.context.isNotEmpty() && got.context.isNotEmpty() && wanted.context.any { it in got.context }) {
                return true
            }
            if (wanted.context.isNotEmpty() && !candidateAlbum.isNullOrBlank()) {
                val normCand = normalizeText(candidateAlbum).split(' ').filter { it.length > 2 }.toSet()
                if (wanted.context.any { it in normCand }) return true
            }
            if (got.context.isNotEmpty() && !expectedAlbum.isNullOrBlank()) {
                val normExp = normalizeText(expectedAlbum).split(' ').filter { it.length > 2 }.toSet()
                if (got.context.any { it in normExp }) return true
            }
            if (!expectedAlbum.isNullOrBlank() && !candidateAlbum.isNullOrBlank()) {
                val normExp = normalizeText(expectedAlbum)
                val normCand = normalizeText(candidateAlbum)
                if (normExp.isNotBlank() && normCand.isNotBlank()) {
                    if (normExp == normCand || normExp.contains(normCand) || normCand.contains(normExp)) {
                        if (normExp !in GENERIC_ALBUM_WORDS && normCand !in GENERIC_ALBUM_WORDS) return true
                    }
                    val expTokens = normExp.split(' ').filter { it.length > 2 && it !in GENERIC_ALBUM_WORDS }.toSet()
                    val candTokens = normCand.split(' ').filter { it.length > 2 && it !in GENERIC_ALBUM_WORDS }.toSet()
                    if (expTokens.size >= 2 && candTokens.size >= 2 && expTokens.intersect(candTokens).size >= 2) return true
                }
            }
            return false
        }

        /**
         * When multiple language releases exist and the request specifies an
         * expected language, filter candidates to match that language.
         * Never drops all candidates to empty.
         */
        private fun gateAmbiguousLanguage(
            verified: List<TidalCandidateItem>,
            title: String,
            expectedAlbum: String?,
        ): List<TidalCandidateItem> {
            if (verified.size < 2) return verified
            val expectedLanguages = extractLanguages("$title ${expectedAlbum.orEmpty()}")
            if (expectedLanguages.isNotEmpty()) {
                val matching = verified.filter {
                    val candidateLangs = extractLanguages("${it.title} ${it.albumTitle}")
                    candidateLangs.isEmpty() || candidateLangs.intersect(expectedLanguages).isNotEmpty()
                }
                if (matching.isNotEmpty()) return matching
            }
            return verified
        }

        private fun cleanForSearch(raw: String): String {
            return raw
                .replace(TOPIC_CHANNEL_SUFFIX, "")
                .replace(CJK_BRACKET_TAG, " ")
                .replace(PIPE_NOISE, "")
                .replace(SOUNDTRACK_SUFFIX, "")
                .replace(FEATURING_CLAUSE, " ")
                .replace(ATMOS_VERSION_MARKER, " ")
                .replace(BRACKETED_DISPLAY_NOISE, " ")
                .replace(TRAILING_DISPLAY_NOISE, " ")
                .replace(MULTI_SPACE, " ")
                .trim()
        }

        private fun normalizeTitle(raw: String, artist: String): String {
            var cleaned = cleanForSearch(raw)
            if (artist.isNotBlank()) {
                val cleanArt = cleanForSearch(artist).ifBlank { artist }
                cleaned = cleaned.replaceFirst(
                    Regex("""^\s*${Regex.escape(cleanArt)}\s*[-–—:]\s*""", RegexOption.IGNORE_CASE),
                    "",
                )
                cleaned = cleaned.replace(
                    Regex("""(?i)\s*[-–—:]\s*${Regex.escape(cleanArt)}\s*$"""),
                    "",
                )
            }
            return normalizeText(cleaned)
        }

        private fun levenshtein(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            var previous = IntArray(b.length + 1) { it }
            var current = IntArray(b.length + 1)
            for (i in 1..a.length) {
                current[0] = i
                for (j in 1..b.length) {
                    current[j] = minOf(
                        previous[j] + 1,
                        current[j - 1] + 1,
                        previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1,
                    )
                }
                val swap = previous
                previous = current
                current = swap
            }
            return previous[b.length]
        }

        private fun identityVariants(raw: String, artist: String): Set<String> {
            val withoutArtistPrefix = if (artist.isBlank()) raw else raw.replaceFirst(
                Regex("""^\s*${Regex.escape(artist)}\s*[-–—:]\s*""", RegexOption.IGNORE_CASE),
                "",
            )
            val normalized = normalizeText(withoutArtistPrefix)
            return IDENTITY_VARIANT_PATTERNS.mapNotNullTo(linkedSetOf()) { (name, pattern) ->
                name.takeIf { pattern.containsMatchIn(normalized) }
            }
        }

        /** True for an Atmos/Spatial mix by backend flag OR by title label ("(Dolby Atmos)"
         *  version suffix). Labels matter because some catalogue items omit audioModes; the
         *  "atmos" identity-variant tag keeps such items de-preferenced (never vetoed) for
         *  stereo tiers while the Atmos boost/ordering prefers them when 28 is selected. */
        private fun isAtmosCandidate(item: TidalCandidateItem): Boolean =
            item.isAtmos || item.isSpatial ||
                identityVariants(item.title, item.performerName).contains("atmos")

        private fun foldTransliteration(str: String): String {
            return str
                .replace("aa", "a")
                .replace("ee", "i")
                .replace("oo", "u")
                .replace("th", "t")
                .replace("dh", "d")
                .replace("bh", "b")
                .replace("kh", "k")
                .replace("gh", "g")
                .replace("sh", "s")
                .replace("zh", "z")
                .replace("ph", "f")
                .replace("v", "w")
                .replace("ll", "l")
                .replace("tt", "t")
                .replace("dd", "d")
                .replace("pp", "p")
                .replace("mm", "m")
                .replace("nn", "n")
                .replace("ss", "s")
                .replace("rr", "r")
                .replace("cc", "c")
                .replace("yy", "y")
        }

        private fun cleanArtistIdentity(raw: String): String {
            val normalized = normalizeText(raw)
            // Collapse single-letter initials: "a r rahman" -> "ar rahman", "a p dhillon" -> "ap dhillon"
            val collapsed = normalized.replace(INITIALS_SPACE_REGEX, "$1")
            return collapsed
                .split(' ')
                .filter { it !in ARTIST_NOISE_WORDS }
                .joinToString(" ")
                .trim()
        }

        internal fun artistNames(value: String): Set<List<String>> {
            val lowered = value.lowercase(Locale.ROOT).replace("$", "s")
            return lowered
                .replace(INITIALS_DOT_REGEX, "$1")
                .replace(INITIALS_SPACE_REGEX, "$1")
                .split(ARTIST_SEPARATORS)
                .map { name ->
                    name.split(WORD_SPLIT_REGEX)
                        .map { it.replace(NON_ALPHANUMERIC, "") }
                        .filter { it.length > 1 && it !in ARTIST_NOISE_WORDS }
                }
                .filter { it.isNotEmpty() }
                .toSet()
        }

        private fun runOfWords(outer: List<String>, inner: List<String>): Boolean {
            if (inner.isEmpty() || inner.size > outer.size) return false
            if (inner.size == 1 && outer.size > 1) {
                return false
            }
            return (0..outer.size - inner.size).any { at ->
                outer.subList(at, at + inner.size) == inner
            }
        }

        private fun isVerifiedArtistMatch(
            targetArtist: String,
            performer: String,
            albumArtist: String,
            performersText: String?,
        ): Boolean {
            val target = cleanArtistIdentity(targetArtist)
            if (target.isBlank()) return false
            val primaryIdentities = listOf(performer, albumArtist)
                .map(::cleanArtistIdentity)
                .filter(String::isNotBlank)
            if (primaryIdentities.any { it == target }) return true

            val targetArtists = artistNames(targetArtist)
            val candidateArtists = (listOf(performer, albumArtist) + listOfNotNull(performersText))
                .filter(String::isNotBlank)
                .flatMap { artistNames(it) }
                .toSet()

            if (targetArtists.isEmpty() || candidateArtists.isEmpty()) return false

            for (ta in targetArtists) {
                for (ca in candidateArtists) {
                    if (ta == ca) return true
                    if (runOfWords(ta, ca) || runOfWords(ca, ta)) return true
                }
            }

            // Only match explicit performing-role credit lines here — never flatten raw artist
            // tokens from primaryIdentities, which caused "Ado" to false-match "Clavick & Ado THE FIRST TAKE".
            val performingCredits = performersText?.let { raw ->
                normalizeText(raw)
                    .split(CREDIT_HYPHEN_SPLIT_REGEX)
                    .filter { credit -> PERFORMING_ROLE_WORDS.any { role -> role in credit.split(' ') } }
            }.orEmpty()
            val performingTokens = performingCredits
                .flatMap { it.split(' ') }
                .toSet()
            val targetTokens = target.split(' ').filter { it.length > 1 }.toSet()
            return performingTokens.isNotEmpty() && targetTokens.isNotEmpty() && targetTokens.all(performingTokens::contains)
        }
    }

    private data class CachedAddonLookup(
        val stream: LosslessAudioStream?,
        val expiresAtMs: Long,
    )

    private val inFlightAddonLookups = ConcurrentHashMap<String, CompletableDeferred<LosslessAudioStream?>>()
    private val recentAddonLookups = ConcurrentHashMap<String, CachedAddonLookup>()

    fun invalidateCredentialsCache() {
        cachedCredentials = null
        cachedModuleCreds = null
        consecutiveFailures = 0
        failureCooldownUntilMs = 0L
    }

    suspend fun getCredentials(): BackendCredentials? = withContext(Dispatchers.IO) {
        // Read one revision to avoid pairing a new add-on host with an old key.
        val settings = settingsPreferences.settings.first()
        val addonUrl = settings.addonUrl
        val addonKey = settings.addonSigningKey
        if (settings.addonEnabled && addonUrl.isNotBlank()) {
            val normalized = AddonClient.normalizeBase(addonUrl)
            val key = addonKey.takeIf { it.isNotBlank() } ?: "addon"
            val current = cachedCredentials
            if (current != null && current.baseUrl == normalized && current.apiKey == key) {
                return@withContext current
            }
            return@withContext BackendCredentials(baseUrl = normalized, apiKey = key, isAddon = true)
                .also { cachedCredentials = it }
        }

        cachedModuleCreds?.let { return@withContext it }

        val handles = moduleManager.enabledHandles()
        for (handle in handles) {
            val config = moduleManager.readDecryptedConfig(handle) ?: continue
            val url = config.optString("baseUrl").ifBlank {
                config.optJSONObject("tidal")?.optString("baseUrl").orEmpty()
            }
            if (url.startsWith("http://") || url.startsWith("https://")) {
                val normalized = AddonClient.normalizeBase(url)
                val secret = config.optString("secret").ifBlank {
                    config.optString("clientSecret").ifBlank { config.optString("apiKey") }
                }
                return@withContext BackendCredentials(
                    baseUrl = normalized,
                    apiKey = secret.ifBlank { "addon" },
                    isAddon = true,
                ).also { cachedModuleCreds = it }
            }
        }
        null
    }
    suspend fun resolveStream(
        title: String,
        artist: String,
        expectedDurationSeconds: Int? = null,
        expectedAlbum: String? = null,
        preferredQuality: Int = QUALITY_MAX_HI_RES,
        excludedUrls: Set<String> = emptySet(),
        isDownload: Boolean = false,
    ): LosslessAudioStream? = withContext(Dispatchers.IO) {
        if (preferredQuality == QUALITY_YOUTUBE || title.isBlank() || artist.isBlank()) {
            return@withContext null
        }

        val creds = getCredentials()
        if (creds == null || creds.baseUrl.isBlank() || !creds.isAddon) {
            return@withContext null
        }

        // Deduplicate concurrent identical lookups (player upgrade + queue preloader)
        if (excludedUrls.isEmpty() && !isDownload) {
            val lookupKey = "${cleanForSearch(title).lowercase(Locale.ROOT)}|${cleanForSearch(artist).lowercase(Locale.ROOT)}|$preferredQuality|${expectedDurationSeconds ?: -1}|${creds.baseUrl}"
            val now = System.currentTimeMillis()
            recentAddonLookups[lookupKey]?.let { cached ->
                if (cached.expiresAtMs > now) return@withContext cached.stream
                recentAddonLookups.remove(lookupKey, cached)
            }
            val newDeferred = CompletableDeferred<LosslessAudioStream?>()
            val existing = inFlightAddonLookups.putIfAbsent(lookupKey, newDeferred)
            if (existing != null) {
                return@withContext existing.await()
            }
            try {
                val resolved = resolveFromAddon(
                    title = title,
                    artist = artist,
                    expectedDurationSeconds = expectedDurationSeconds,
                    expectedAlbum = expectedAlbum,
                    preferredQuality = preferredQuality,
                    addonBaseUrl = creds.baseUrl,
                    clientSecret = creds.apiKey.takeIf { it != "addon" },
                    excludedUrls = excludedUrls,
                    isDownload = false,
                )
                val ttlMs = if (resolved != null) 45_000L else 20_000L
                if (recentAddonLookups.size > 48) {
                    val t = System.currentTimeMillis()
                    recentAddonLookups.entries.removeIf { it.value.expiresAtMs <= t }
                    if (recentAddonLookups.size > 48) recentAddonLookups.clear()
                }
                recentAddonLookups[lookupKey] = CachedAddonLookup(resolved, System.currentTimeMillis() + ttlMs)
                newDeferred.complete(resolved)
                return@withContext resolved
            } catch (cancelled: CancellationException) {
                newDeferred.cancel(cancelled)
                throw cancelled
            } catch (error: Throwable) {
                newDeferred.completeExceptionally(error)
                throw error
            } finally {
                inFlightAddonLookups.remove(lookupKey, newDeferred)
            }
        }


        return@withContext resolveFromAddon(
            title = title,
            artist = artist,
            expectedDurationSeconds = expectedDurationSeconds,
            expectedAlbum = expectedAlbum,
            preferredQuality = preferredQuality,
            addonBaseUrl = creds.baseUrl,
            clientSecret = creds.apiKey.takeIf { it != "addon" },
            excludedUrls = excludedUrls,
            isDownload = isDownload,
        )
    }

    private fun isNetworkException(error: Throwable): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is java.net.UnknownHostException ||
                cause is java.net.ConnectException ||
                cause is java.net.SocketTimeoutException ||
                cause is java.net.NoRouteToHostException ||
                (cause is java.io.IOException && cause.message?.contains("Unable to resolve host", ignoreCase = true) == true)
            ) return true
            cause = cause.cause
        }
        return false
    }

    private suspend fun resolveFromAddon(
        title: String,
        artist: String,
        expectedDurationSeconds: Int?,
        expectedAlbum: String?,
        preferredQuality: Int,
        addonBaseUrl: String,
        clientSecret: String? = null,
        excludedUrls: Set<String>,
        isDownload: Boolean = false,
    ): LosslessAudioStream? {
        val httpClient = if (isDownload) client else resolutionClient
        val addonClient = AddonClient(addonBaseUrl, httpClient, clientSecret = clientSecret)
        var sawNetworkFailure = false
        var sawAnyResponse = false
        val queries = buildCandidateQueries(title, artist, expectedAlbum)

        val isAtmosPreferred = preferredQuality == QUALITY_DOLBY_ATMOS
        val qualityParam = when (preferredQuality) {
            QUALITY_DOLBY_ATMOS -> "lossless"
            QUALITY_MAX_HI_RES, QUALITY_HI_RES_96 -> "hi_res"
            QUALITY_CD_LOSSLESS -> "lossless"
            QUALITY_MP3_320 -> "high"
            QUALITY_DATA_SAVER -> "low"
            else -> "lossless"
        }

        var candidates: List<TidalCandidateItem> = emptyList()
        for (query in queries) {
            currentCoroutineContext().ensureActive()
            val searchResult = addonClient.search(query, qualityParam, isAtmosPreferred)
            searchResult.onSuccess { sawAnyResponse = true }
                .onFailure { if (isNetworkException(it)) sawNetworkFailure = true }
            val tracks = searchResult.getOrNull() ?: continue

            val verified = tracks.asSequence()
                .map { track ->
                    TidalCandidateItem(
                        id = track.id.toLongOrNull() ?: track.id.hashCode().toLong(),
                        title = track.title,
                        duration = track.duration.toInt(),
                        performerName = track.artist,
                        albumArtistName = track.artist,
                        albumTitle = track.album,
                        performers = track.artist,
                        isAtmos = track.isDolbyAtmos || track.atmos,
                        isSpatial = track.audioModes.any { it.contains("360", ignoreCase = true) || it.contains("SPATIAL", ignoreCase = true) },
                        rawAddonId = track.id,
                        audioQuality = track.audioQuality,
                        bitDepth = track.bitDepth,
                        directStreamUrl = track.directStreamUrl,
                    )
                }
                .mapNotNull { item ->
                    verifiedMatchScore(
                        item = item,
                        title = title,
                        artist = artist,
                        expectedDurationSeconds = expectedDurationSeconds,
                        expectedAlbum = expectedAlbum,
                    )?.let { score ->
                        var finalScore = score
                        if (isAtmosPreferred && isAtmosCandidate(item)) finalScore += 200
                        item to finalScore
                    }
                }
                .sortedWith(compareByDescending { it.second })
                .map { it.first }
                .distinctBy { it.rawAddonId.ifBlank { it.id.toString() } }
                .toList()

            if (verified.isNotEmpty()) {
                val gated = gateAmbiguousLanguage(verified, title, expectedAlbum)
                if (gated.isNotEmpty()) {
                    candidates = gated
                    break
                }
            }
        }

        if (candidates.isEmpty()) {
            Log.w(TAG, "resolveFromAddon: No matching candidate found for '$title' by '$artist'")
            return null
        }

        // Hi-res preference: hi-res-flagged masters first (stable — score
        // order kept within each group). A CD-only master otherwise scores
        // identically to the 24-bit master and backend order wins the coin
        // flip, parking playback at 16-bit forever.
        val wantsHiRes = qualityParam == "hi_res" && !isAtmosPreferred
        val ordered = if (isAtmosPreferred) {
            candidates.sortedWith(compareByDescending<TidalCandidateItem> { isAtmosCandidate(it) })
        } else if (wantsHiRes) {
            candidates.sortedWith(compareByDescending<TidalCandidateItem> { it.isHiResFlagged() })
        } else {
            candidates
        }

        // Tier waterfall (backend search params). Rules:
        // - YouTube: strict, never reaches here (resolveStream returns null early).
        // - Atmos (28): atmos -> hi_res -> lossless -> high, then YouTube. Only path containing "atmos".
        // - Hi-Res (27/7): step DOWN only (hi_res -> lossless -> high), never up to Atmos. YouTube last.
        // - Lower tiers: preferred first, then higher above, then lower. Never Atmos.
        val qualitiesToTry = when {
            isAtmosPreferred -> listOf("atmos", "hi_res", "lossless", "high")
            qualityParam == "hi_res" -> listOf("hi_res", "lossless", "high")
            qualityParam == "lossless" -> listOf("lossless", "hi_res", "high")
            qualityParam == "high" -> listOf("high", "lossless", "hi_res")
            qualityParam == "low" -> listOf("low", "high", "lossless", "hi_res")
            else -> listOf(qualityParam, "lossless", "high")
        }
        for (q in qualitiesToTry) {
            // Each tier declares its own intent: only the immersive tier
            // asks for the spatial mix, later tiers ask for stereo so a
            // missing/unplayable spatial mix still resolves to stereo
            // instead of failing the whole waterfall.
            val wantAtmos = q == "atmos"
            val targetCandidates = if (wantAtmos) {
                val atmosMatches = ordered.filter { isAtmosCandidate(it) }
                if (atmosMatches.isNotEmpty()) atmosMatches else ordered
            } else {
                val stereoMatches = ordered.filter { !isAtmosCandidate(it) }
                if (stereoMatches.isNotEmpty()) stereoMatches else ordered
            }

            // Hi-res / Atmos tiers scan wider: a silently-downgraded answer
            // below must not consume the attempt budget for the whole tier.
            val tierBudget = if (wantAtmos) 3 else if (wantsHiRes && q == "hi_res") 4 else 2
            for (candidate in targetCandidates.take(tierBudget)) {
                currentCoroutineContext().ensureActive()
                val trackId = candidate.rawAddonId.ifBlank { candidate.id.toString() }
                val streamResult = addonClient.stream(trackId, q, wantAtmos, isDownload = isDownload)
                streamResult.onSuccess { sawAnyResponse = true }
                    .onFailure { if (isNetworkException(it)) sawNetworkFailure = true }
                val stream = streamResult.getOrNull()
                val rawUrl = stream?.dataUrl?.takeIf { it.isNotBlank() }
                    ?: stream?.manifestXml?.takeIf { it.isNotBlank() }?.let { xml ->
                        val b64 = android.util.Base64.encodeToString(xml.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                        "data:application/dash+xml;base64,$b64"
                    }
                    ?: stream?.extractManifestPayload()
                    ?: stream?.effectiveStreamUrl
                    ?: candidate.directStreamUrl?.takeIf { it.isNotBlank() }
                    ?: continue

                if (rawUrl in excludedUrls) continue
                if (isDecoyStream(rawUrl) || (stream?.url?.let(::isDecoyStream) == true)) {
                    Log.w(TAG, "resolveFromAddon: candidate $trackId returned decoy prank stream ($rawUrl); skipping")
                    continue
                }
                if (!wantAtmos && isAtmosStreamUrl(rawUrl)) continue

                // Atmos is a property of the STREAM (audioMode flag or spatial
                // URL), never of the request: a stereo fallback for an Atmos
                // preference must be labeled (and badged) as what it is.
                val isStreamAtmos = stream?.isDolbyAtmos == true ||
                    (stream?.audioMode?.contains("ATMOS", ignoreCase = true) == true) ||
                    isAtmosCodec(stream?.codec) ||
                    (wantAtmos && candidate.isAtmos && isEac3Codec(stream?.codec)) ||
                    isAtmosStreamUrl(rawUrl)

                // Atmos isolation: a hi-res/CD/320 request must never come home
                // as Dolby (the URL check above misses manifests whose
                // spatial-ness is only in the audioMode flag). Atmos plays
                // only when explicitly selected (quality 28).
                if (!wantAtmos && isStreamAtmos) {
                    Log.i(TAG, "resolveFromAddon: skipping spatial stream for track $trackId (stereo tier requested)")
                    continue
                }
                val manifestSampleRate = manifestSampleRateOf(rawUrl)
                val manifestDepth = manifestBitDepthOf(rawUrl)
                val streamSampleRate = stream?.sampleRate ?: 0.0
                val rawSampleRate = if (streamSampleRate > 1000.0) streamSampleRate else if (streamSampleRate > 0.0) streamSampleRate * 1000.0 else 44100.0
                val effectiveSampleRate = manifestSampleRate?.toDouble() ?: rawSampleRate
                val isHiResFlagged = candidate.isHiResFlagged() ||
                    stream?.quality?.contains("HI_RES", ignoreCase = true) == true ||
                    stream?.quality?.contains("HI-RES", ignoreCase = true) == true ||
                    stream?.audioQuality?.contains("HI_RES", ignoreCase = true) == true ||
                    stream?.audioQuality?.contains("HI-RES", ignoreCase = true) == true ||
                    stream?.quality?.contains("24-BIT", ignoreCase = true) == true ||
                    stream?.quality?.contains("24BIT", ignoreCase = true) == true ||
                    stream?.quality?.contains("24/") == true ||
                    (stream?.bitDepth ?: 0) > 16 ||
                    (manifestDepth ?: 0) > 16 ||
                    effectiveSampleRate > 48000.0
                // these bytes) > addon numbers > hi-res inference. 0 stays
                // unknown — never fabricate 16 for an unmeasured depth.
                val reportedDepth = manifestDepth
                    ?: stream?.bitDepth?.takeIf { it > 0 }
                    ?: candidate.bitDepth?.takeIf { it > 0 }
                val effectiveBitDepth = when {
                    (reportedDepth ?: 0) > 0 -> reportedDepth
                    effectiveSampleRate > 192000.0 -> 32
                    isHiResFlagged -> 24
                    else -> null
                }
                val streamCodec = stream?.codec.orEmpty()
                val formatId = when {
                    isStreamAtmos -> QUALITY_DOLBY_ATMOS
                    (effectiveBitDepth ?: 0) > 16 || effectiveSampleRate > 48000.0 || isHiResFlagged -> {
                        if (effectiveSampleRate > 96000.0) QUALITY_MAX_HI_RES else QUALITY_HI_RES_96
                    }
                    streamCodec.equals("flac", ignoreCase = true) || effectiveBitDepth == 16 -> QUALITY_CD_LOSSLESS
                    stream?.quality?.equals("high", ignoreCase = true) == true -> QUALITY_MP3_320
                    else -> QUALITY_CD_LOSSLESS
                }

                // A hi_res request answered with ≤16-bit/≤48kHz is a silent
                // downgrade (CD-only master), not a hi-res hit: keep
                // scanning candidates instead of parking playback at 16-bit
                // while a 24-bit master sits later in the list. The
                // "lossless" tier below still accepts 16-bit normally.
                val isHiResTierHit = formatId == QUALITY_MAX_HI_RES || formatId == QUALITY_HI_RES_96
                val isHiResAttempt = q == "hi_res"
                if (isHiResAttempt && !isStreamAtmos && !isHiResTierHit) {
                    Log.i(TAG, "resolveFromAddon: candidate $trackId answered hi_res with ${effectiveBitDepth ?: 0}-bit/${effectiveSampleRate}Hz; trying next candidate")
                    continue
                }

                Log.i(TAG, "resolveFromAddon: Acquired stream for track $trackId: formatId=$formatId, bitDepth=${effectiveBitDepth ?: "unknown"}, sampleRate=${effectiveSampleRate}Hz, codec=$streamCodec")
                consecutiveFailures = 0
                failureCooldownUntilMs = 0L

                val streamMimeType = resolveStreamMimeType(
                    rawUrl = rawUrl,
                    codec = stream?.codec ?: streamCodec,
                    format = stream?.format,
                    isStreamAtmos = isStreamAtmos,
                )

                if (!isValidManifest(rawUrl, streamMimeType)) {
                    Log.w(TAG, "resolveFromAddon: candidate $trackId returned invalid manifest ($streamMimeType); skipping")
                    continue
                }

                return LosslessAudioStream(
                    url = rawUrl,
                    mimeType = streamMimeType,
                    bitDepth = effectiveBitDepth ?: (if (isHiResFlagged || effectiveSampleRate > 48000.0) 24 else 0),
                    samplingRate = effectiveSampleRate / 1000.0,
                    formatId = formatId,
                    bitrateKbps = stream?.bitrate?.let { if (it > 10_000) it / 1000 else it },
                    trackId = candidate.id,
                    durationSeconds = candidate.duration,
                    audioCodecOverride = when {
                        isStreamAtmos -> "DOLBY ATMOS"
                        streamCodec.equals("mp3", ignoreCase = true) -> "MP3 320k"
                        else -> null
                    },
                )
            }
        }
        if (!sawAnyResponse && sawNetworkFailure) {
            recordBackendFailure(networkError = true)
        }
        return null
    }
    internal fun resolveStreamMimeType(
        rawUrl: String,
        codec: String?,
        format: String?,
        isStreamAtmos: Boolean,
    ): String {
        val lowerUrlPath = rawUrl.substringBefore('?').lowercase()
        val lowerCodec = codec?.trim()?.lowercase().orEmpty()
        val lowerFormat = format?.trim()?.lowercase().orEmpty()

        if (rawUrl.startsWith("data:application/dash+xml") ||
            lowerUrlPath.endsWith(".mpd") ||
            lowerFormat == "mpd" ||
            rawUrl.trimStart().startsWith("<MPD")
        ) {
            return "application/dash+xml"
        }

        if (lowerUrlPath.endsWith(".m3u8") ||
            lowerFormat == "hls" ||
            lowerFormat == "m3u8" ||
            rawUrl.trimStart().startsWith("#EXTM3U")
        ) {
            return "application/x-mpegURL"
        }

        if (isStreamAtmos) {
            return "audio/mp4"
        }

        if (lowerUrlPath.endsWith(".flac") || lowerCodec == "flac" || lowerFormat == "flac") {
            return "audio/flac"
        }

        if (lowerUrlPath.endsWith(".alac") || lowerCodec == "alac") {
            return "audio/mp4"
        }

        if (lowerUrlPath.endsWith(".wav") || lowerCodec == "wav" || lowerCodec == "wave") {
            return "audio/wav"
        }

        if (lowerUrlPath.endsWith(".mp3") || lowerCodec == "mp3") {
            return "audio/mpeg"
        }

        if (lowerUrlPath.endsWith(".mp4") ||
            lowerUrlPath.endsWith(".m4a") ||
            lowerUrlPath.endsWith(".aac") ||
            lowerCodec == "aac" ||
            lowerCodec == "mp4a"
        ) {
            return "audio/mp4"
        }

        return "audio/flac"
    }

    internal fun isValidManifest(rawUrl: String, mimeType: String): Boolean {
        if (mimeType == "application/dash+xml") {
            if (rawUrl.startsWith("data:application/dash+xml;base64,")) {
                val b64 = rawUrl.substringAfter("base64,").trim()
                return runCatching {
                    val decoded = String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
                    (decoded.contains("<MPD", ignoreCase = true) || decoded.contains("<Period", ignoreCase = true)) &&
                        !decoded.contains("<html", ignoreCase = true)
                }.getOrDefault(false)
            }
            if (rawUrl.startsWith("<")) {
                return (rawUrl.contains("<MPD", ignoreCase = true) || rawUrl.contains("<Period", ignoreCase = true)) &&
                    !rawUrl.contains("<html", ignoreCase = true)
            }
            return rawUrl.startsWith("http://") || rawUrl.startsWith("https://")
        }
        if (mimeType == "application/x-mpegURL") {
            if (rawUrl.startsWith("#EXTM3U")) return true
            return rawUrl.startsWith("http://") || rawUrl.startsWith("https://")
        }
        return true
    }
}
