package com.neonsong.app.data.gateway

import android.util.Log
import com.neonsong.app.data.addon.AddonClient
import com.neonsong.app.data.addon.AddonHealth
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.lossless.LosslessAudioStream
import com.neonsong.app.data.lossless.LosslessMusicApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-app engine equivalent to `ansh2222949/neon-audio-gateway`:
 *
 * - Primary on-device mode resolves JioSaavn search + artist hits + DES-ECB
 *   cipher URLs (`38346591`) into 320 / 160 / 96 kbps AAC CDN streams with zero
 *   external server dependency.
 * - Optional custom Worker mode delegates `/search` + `/stream/{id}` to a
 *   user-configured Cloudflare Worker deployment of `neon-audio-gateway`.
 */
@Singleton
class NeonAudioGatewayClient @Inject constructor(
    okHttpClient: OkHttpClient,
    private val settingsPreferences: SettingsPreferences,
) {
    private val httpClient = okHttpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    private data class CachedEntry(
        val stream: LosslessAudioStream?,
        val expiresAtMs: Long,
    )

    private val streamCache = ConcurrentHashMap<String, CachedEntry>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<LosslessAudioStream?>>()

    @Volatile
    private var consecutiveFailures = 0

    @Volatile
    private var cooldownUntilMs = 0L

    val isEnabled: Boolean
        get() = settingsPreferences.latestSettings.value.neonGatewayEnabled

    val isCoolingDown: Boolean
        get() = System.currentTimeMillis() < cooldownUntilMs

    fun resetCooldown() {
        consecutiveFailures = 0
        cooldownUntilMs = 0L
    }

    fun clearCache() {
        streamCache.clear()
    }

    suspend fun testConnection(customUrlOverride: String? = null): Result<String> = withContext(Dispatchers.IO) {
        val customUrl = (customUrlOverride ?: settingsPreferences.latestSettings.value.neonGatewayCustomUrl)
            .trim()
        resetCooldown()
        if (customUrl.isNotBlank()) {
            val client = AddonClient(customUrl, httpClient)
            val health = client.health()
            return@withContext when (health) {
                is AddonHealth.Ok -> Result.success(health.info ?: "Worker Gateway Connected")
                is AddonHealth.Rejected -> Result.failure(IOException(health.reason))
                is AddonHealth.Unreachable -> Result.failure(IOException(health.reason))
            }
        }
        val probe = queryBuiltInCatalog("Arijit Singh Kesariya", qualityKbps = 320, limit = 3)
        if (probe.isNotEmpty()) {
            Result.success("Built-in 320k AAC Gateway Ready")
        } else {
            Result.failure(IOException("Built-in Gateway unreachable"))
        }
    }

    suspend fun resolvePrimaryStream(
        title: String,
        artist: String,
        expectedDurationSeconds: Int? = null,
        expectedAlbum: String? = null,
        excludedUrls: Set<String> = emptySet(),
    ): LosslessAudioStream? = withContext(Dispatchers.IO) {
        val prefs = settingsPreferences.latestSettings.value
        if (!prefs.neonGatewayEnabled || title.isBlank()) {
            Log.d(TAG, "Gateway skipped for '$title' (enabled=${prefs.neonGatewayEnabled})")
            return@withContext null
        }
        if (isCoolingDown) {
            Log.d(TAG, "Gateway skipped for '$title' (cooldown active)")
            return@withContext null
        }

        val qualityKbps = JioSaavnDecipher.normalizeQualityKbps(prefs.neonGatewayQuality)
        val customUrl = prefs.neonGatewayCustomUrl.trim()
        val cacheKey = "${title.lowercase(Locale.ROOT)}|${artist.lowercase(Locale.ROOT)}|$qualityKbps|${expectedDurationSeconds ?: -1}|$customUrl"

        if (excludedUrls.isEmpty()) {
            val now = System.currentTimeMillis()
            streamCache[cacheKey]?.let { cached ->
                if (cached.expiresAtMs > now) return@withContext cached.stream
                streamCache.remove(cacheKey, cached)
            }
            val deferred = CompletableDeferred<LosslessAudioStream?>()
            val existing = inFlight.putIfAbsent(cacheKey, deferred)
            if (existing != null) return@withContext existing.await()
            return@withContext try {
                val resolved = resolveUncached(
                    title = title,
                    artist = artist,
                    expectedDurationSeconds = expectedDurationSeconds,
                    expectedAlbum = expectedAlbum,
                    qualityKbps = qualityKbps,
                    customUrl = customUrl,
                    excludedUrls = excludedUrls,
                )
                val ttlMs = if (resolved != null) POSITIVE_TTL_MS else NEGATIVE_TTL_MS
                if (streamCache.size >= MAX_CACHE_ENTRIES) {
                    streamCache.clear()
                }
                streamCache[cacheKey] = CachedEntry(resolved, System.currentTimeMillis() + ttlMs)
                deferred.complete(resolved)
                resolved
            } catch (t: Throwable) {
                deferred.complete(null)
                if (t is CancellationException) throw t
                null
            } finally {
                inFlight.remove(cacheKey, deferred)
            }
        }

        resolveUncached(
            title = title,
            artist = artist,
            expectedDurationSeconds = expectedDurationSeconds,
            expectedAlbum = expectedAlbum,
            qualityKbps = qualityKbps,
            customUrl = customUrl,
            excludedUrls = excludedUrls,
        )
    }

    private suspend fun resolveUncached(
        title: String,
        artist: String,
        expectedDurationSeconds: Int?,
        expectedAlbum: String?,
        qualityKbps: Int,
        customUrl: String,
        excludedUrls: Set<String>,
    ): LosslessAudioStream? {
        if (customUrl.isNotBlank() && (customUrl.startsWith("http://") || customUrl.startsWith("https://"))) {
            resolveViaCustomWorker(
                customUrl = customUrl,
                title = title,
                artist = artist,
                expectedDurationSeconds = expectedDurationSeconds,
                expectedAlbum = expectedAlbum,
                qualityKbps = qualityKbps,
                excludedUrls = excludedUrls,
            )?.let { return it }
        }
        return resolveBuiltIn(
            title = title,
            artist = artist,
            expectedDurationSeconds = expectedDurationSeconds,
            expectedAlbum = expectedAlbum,
            qualityKbps = qualityKbps,
            excludedUrls = excludedUrls,
        )
    }

    private suspend fun resolveViaCustomWorker(
        customUrl: String,
        title: String,
        artist: String,
        expectedDurationSeconds: Int?,
        expectedAlbum: String?,
        qualityKbps: Int,
        excludedUrls: Set<String>,
    ): LosslessAudioStream? {
        val addonClient = AddonClient(customUrl, httpClient)
        val queries = LosslessMusicApi.buildCandidateQueries(title, artist, expectedAlbum).ifEmpty {
            listOf("$title $artist".trim())
        }
        val qualityParam = when (qualityKbps) {
            96 -> "96"
            160 -> "160"
            else -> "320"
        }
        for (query in queries.take(3)) {
            currentCoroutineContext().ensureActive()
            val tracks = addonClient.search(query, qualityParam, atmos = false).getOrNull().orEmpty()
            val best = tracks.mapNotNull { track ->
                val score = LosslessMusicApi.scoreTrackMatch(
                    candidateTitle = track.title,
                    candidateArtist = track.artist,
                    candidateAlbum = track.album,
                    candidateDurationSec = track.duration.toInt(),
                    targetTitle = title,
                    targetArtist = artist,
                    expectedDurationSeconds = expectedDurationSeconds,
                    expectedAlbum = expectedAlbum,
                ) ?: return@mapNotNull null
                track to score
            }.sortedByDescending { it.second }.map { it.first }

            for (candidate in best.take(2)) {
                val direct = candidate.directStreamUrl?.takeIf { it.isNotBlank() && it !in excludedUrls }
                val streamUrl = direct ?: addonClient.stream(candidate.id, qualityParam, atmos = false)
                    .getOrNull()
                    ?.effectiveStreamUrl
                    ?.takeIf { it.isNotBlank() && it !in excludedUrls }
                    ?: continue
                consecutiveFailures = 0
                cooldownUntilMs = 0L
                return buildGatewayStream(
                    url = streamUrl,
                    qualityKbps = qualityKbps,
                    trackId = candidate.id.toLongOrNull() ?: candidate.id.hashCode().toLong(),
                    durationSec = candidate.duration.toInt(),
                )
            }
        }
        return null
    }

    private suspend fun resolveBuiltIn(
        title: String,
        artist: String,
        expectedDurationSeconds: Int?,
        expectedAlbum: String?,
        qualityKbps: Int,
        excludedUrls: Set<String>,
    ): LosslessAudioStream? {
        val queries = LosslessMusicApi.buildCandidateQueries(title, artist, expectedAlbum).ifEmpty {
            listOf("$title $artist".trim())
        }
        var anyNetworkResponse = false
        for (query in queries.take(3)) {
            currentCoroutineContext().ensureActive()
            val candidates = try {
                queryBuiltInCatalog(query, qualityKbps = qualityKbps, limit = 15).also {
                    anyNetworkResponse = true
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: IOException) {
                Log.w(TAG, "Gateway built-in lookup error for '$query': ${e.message}")
                emptyList()
            }
            if (candidates.isEmpty()) continue

            val ranked = candidates.mapNotNull { candidate ->
                val score = LosslessMusicApi.scoreTrackMatch(
                    candidateTitle = candidate.title,
                    candidateArtist = candidate.artist,
                    candidateAlbum = candidate.album,
                    candidateDurationSec = candidate.durationSec,
                    targetTitle = title,
                    targetArtist = artist,
                    expectedDurationSeconds = expectedDurationSeconds,
                    expectedAlbum = expectedAlbum,
                ) ?: return@mapNotNull null
                candidate to score
            }.sortedByDescending { it.second }.map { it.first }

            for (best in ranked.take(3)) {
                val basePair = if (!best.rawDecryptedUrl.isNullOrBlank()) {
                    best.rawDecryptedUrl to best.supports320
                } else {
                    fetchDetailsStreamPair(best.id)
                }
                val selected = selectPlayableUrl(
                    directUrl = best.streamUrl,
                    rawDecryptedUrl = basePair?.first,
                    preferredQualityKbps = qualityKbps,
                    supports320 = basePair?.second ?: best.supports320,
                    excludedUrls = excludedUrls,
                ) ?: continue
                consecutiveFailures = 0
                cooldownUntilMs = 0L
                Log.i(TAG, "Gateway resolved '${best.title}' (${selected.second}k AAC) for '$title'")
                return buildGatewayStream(
                    url = selected.first,
                    qualityKbps = selected.second,
                    trackId = best.id.hashCode().toLong(),
                    durationSec = best.durationSec,
                )
            }
        }

        if (!anyNetworkResponse) {
            val fails = ++consecutiveFailures
            if (fails >= 3) {
                cooldownUntilMs = System.currentTimeMillis() + COOLDOWN_MS
            }
            Log.w(TAG, "Gateway exhausted all queries with no network response for '$title' (fails=$consecutiveFailures)")
        } else {
            Log.i(TAG, "Gateway found no matching JioSaavn candidate for '$title' by '$artist'")
        }
        return null
    }

    private data class GatewayCandidate(
        val id: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationSec: Int,
        val streamUrl: String?,
        val rawDecryptedUrl: String? = null,
        val supports320: Boolean = true,
    )

    private fun queryBuiltInCatalog(
        query: String,
        qualityKbps: Int,
        limit: Int,
    ): List<GatewayCandidate> {
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return emptyList()
        val normalizedQ = if (cleanQ.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "") == "9lane") {
            "9lana"
        } else {
            cleanQ
        }
        val url = JIOSAAVN_ENDPOINT.toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("__call", "search.getResults")
            ?.addQueryParameter("_format", "json")
            ?.addQueryParameter("_marker", "0")
            ?.addQueryParameter("api_version", "4")
            ?.addQueryParameter("ctx", "web6dot0")
            ?.addQueryParameter("p", "1")
            ?.addQueryParameter("n", limit.toString())
            ?.addQueryParameter("q", normalizedQ)
            ?.build()
            ?: return emptyList()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "application/json, text/plain, */*")
            .get()
            .build()

        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return emptyList()
            val body = res.body?.string().orEmpty()
            val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
            val results = root.optJSONArray("results") ?: return emptyList()
            return parseTrackArray(results, qualityKbps)
        }
    }

    private fun selectPlayableUrl(
        directUrl: String?,
        rawDecryptedUrl: String?,
        preferredQualityKbps: Int,
        supports320: Boolean,
        excludedUrls: Set<String>,
    ): Pair<String, Int>? {
        val cappedPreferred = if (!supports320 && preferredQualityKbps > 160) {
            160
        } else {
            JioSaavnDecipher.normalizeQualityKbps(preferredQualityKbps)
        }
        val sourceUrl = rawDecryptedUrl?.takeIf { it.isNotBlank() } ?: directUrl?.takeIf { it.isNotBlank() } ?: return null
        val tiers = listOf(320, 160, 96).filter { it <= cappedPreferred }
        for (q in tiers) {
            val candidateUrl = JioSaavnDecipher.applyQualityToCdnUrl(sourceUrl, q)
            if (candidateUrl !in excludedUrls) {
                return candidateUrl to q
            }
        }
        return null
    }

    private fun fetchDetailsStreamPair(songId: String): Pair<String, Boolean>? {
        val cleanId = songId.trim()
        if (cleanId.isBlank()) return null
        val url = JIOSAAVN_ENDPOINT.toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("__call", "song.getDetails")
            ?.addQueryParameter("_format", "json")
            ?.addQueryParameter("_marker", "0")
            ?.addQueryParameter("api_version", "4")
            ?.addQueryParameter("ctx", "web6dot0")
            ?.addQueryParameter("pids", cleanId)
            ?.build()
            ?: return null

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "application/json, text/plain, */*")
            .get()
            .build()

        return runCatching {
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val root = JSONObject(res.body?.string().orEmpty())
                val songObj = root.optJSONArray("songs")?.optJSONObject(0)
                    ?: root.optJSONObject(cleanId)
                    ?: return@use null
                val more = songObj.optJSONObject("more_info")
                val encrypted = more
                    ?.optString("encrypted_media_url")
                    ?.takeIf { it.isNotBlank() }
                    ?: return@use null
                val supports320 = !more.optString("320kbps").equals("false", ignoreCase = true)
                val plain = JioSaavnDecipher.decryptUrl(encrypted)
                plain.takeIf { it.isNotBlank() }?.let { it to supports320 }
            }
        }.getOrNull()
    }

    private fun parseTrackArray(results: JSONArray, qualityKbps: Int): List<GatewayCandidate> {
        val out = ArrayList<GatewayCandidate>(results.length())
        for (i in 0 until results.length()) {
            val obj = results.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val title = JioSaavnDecipher.sanitizeText(obj.optString("title"))
            if (id.isBlank() || title.isBlank()) continue
            val more = obj.optJSONObject("more_info")
            val primaryArtists = more?.optJSONObject("artistMap")
                ?.optJSONArray("primary_artists")
                ?.let { arr ->
                    (0 until arr.length())
                        .mapNotNull { idx -> JioSaavnDecipher.sanitizeText(arr.optJSONObject(idx)?.optString("name")).takeIf { it.isNotBlank() } }
                        .joinToString(", ")
                }
                .orEmpty()
            val fallbackArtist = JioSaavnDecipher.sanitizeText(
                obj.optString("subtitle").substringBefore(" - ").ifBlank {
                    more?.optString("singers").orEmpty().ifBlank { more?.optString("music").orEmpty() }
                },
            )
            val artist = primaryArtists.ifBlank { fallbackArtist }.ifBlank { "Unknown Artist" }
            val album = JioSaavnDecipher.sanitizeText(more?.optString("album"))
            val durationSec = more?.optString("duration")?.toDoubleOrNull()?.toInt() ?: 0
            val supports320 = !more?.optString("320kbps").equals("false", ignoreCase = true)
            val effectiveQuality = if (!supports320 && qualityKbps > 160) 160 else qualityKbps
            val encrypted = more?.optString("encrypted_media_url").orEmpty()
            val rawDecrypted = if (encrypted.isNotBlank()) {
                JioSaavnDecipher.decryptUrl(encrypted).takeIf { it.isNotBlank() }
            } else {
                null
            }
            val streamUrl = rawDecrypted?.let { JioSaavnDecipher.applyQualityToCdnUrl(it, effectiveQuality) }
            out += GatewayCandidate(
                id = id,
                title = title,
                artist = artist,
                album = album,
                durationSec = durationSec,
                streamUrl = streamUrl,
                rawDecryptedUrl = rawDecrypted,
                supports320 = supports320,
            )
        }
        return out
    }

    private fun buildGatewayStream(
        url: String,
        qualityKbps: Int,
        trackId: Long,
        durationSec: Int,
    ): LosslessAudioStream {
        val q = JioSaavnDecipher.normalizeQualityKbps(qualityKbps)
        return LosslessAudioStream(
            url = url,
            mimeType = "audio/mp4",
            bitDepth = 0,
            samplingRate = 44.1,
            formatId = if (q <= 96) LosslessMusicApi.QUALITY_DATA_SAVER else LosslessMusicApi.QUALITY_MP3_320,
            bitrateKbps = q,
            trackId = trackId,
            durationSeconds = durationSec,
            audioCodecOverride = "${q}k AAC",
        )
    }

    companion object {
        private const val TAG = "NeonAudioGateway"
        private const val JIOSAAVN_ENDPOINT = "https://www.jiosaavn.com/api.php"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
        private const val POSITIVE_TTL_MS = 15 * 60_000L
        private const val NEGATIVE_TTL_MS = 60_000L
        private const val COOLDOWN_MS = 30_000L
        private const val MAX_CACHE_ENTRIES = 64
    }
}
