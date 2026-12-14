package com.neonsong.app.data.generate

import com.neonsong.app.data.local.db.SongPlayStatsDao
import com.neonsong.app.data.local.db.SongPlayStatsEntity
import com.neonsong.app.util.ArtistHelper
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ln1p
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class MixBalance(val label: String) {
    FAMILIAR("Familiar"),
    BALANCED("Balanced"),
    EXPLORE("Explore"),
}

/** Small, per-refresh view of Room history. No raw listening history leaves the device. */
internal class ListeningPattern(
    rows: List<SongPlayStatsEntity>,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    private val tracks = HashMap<String, Double>()
    private val artists = HashMap<String, Double>()
    private val avoided = HashSet<String>()
    val hasHistory: Boolean get() = tracks.isNotEmpty()

    init {
        val hour = Instant.ofEpochMilli(nowMs).atZone(zone).hour
        for (row in rows) {
            if (row.title.isBlank() || row.artist.isBlank()) continue
            val age = (nowMs - row.lastPlayedAtMillis).coerceAtLeast(0L) / 86_400_000.0
            if (age > 90.0) continue
            val key = key(row.title, row.artist)
            val artist = primary(row.artist)
            val plays = row.playCount.coerceAtLeast(0)
            val skips = row.skipCount.coerceAtLeast(0)
            val minutes = row.totalPlayTimeMs.coerceAtLeast(0L) / 60_000.0
            val lastHour = Instant.ofEpochMilli(row.lastPlayedAtMillis).atZone(zone).hour
            val diff = abs(hour - lastHour)
            // Last-play hour is one weak signal. Require several tracks to lift a whole artist.
            val similarHour = minOf(diff, 24 - diff) <= 2
            val weight = 1.0 / (1.0 + age / 14.0)
            val engaged = (ln1p(minutes) * 4.0 + ln1p(plays.toDouble()) * 6.0).coerceAtMost(24.0)
            val affinity = (engaged * (if (similarHour) 1.22 else 1.0) - 24.0 * skips / (plays + skips + 1.0)) * weight
            val repeatedSkip = skips >= 2 && skips > plays * 2 && age <= 21.0
            if (repeatedSkip) avoided.add(key)
            tracks[key] = if (repeatedSkip) -56.0 else affinity - if (age < 0.04) 12.0 else 0.0
            if (artist.isNotBlank()) {
                artists[artist] = (artists[artist] ?: 0.0) + affinity.coerceIn(-6.0, 16.0) * 0.55
            }
        }
    }

    private fun key(title: String, artist: String) =
        "${title.normalizeTrackText()}|${artist.normalizeTrackText()}".lowercase()

    private fun primary(artist: String) = ArtistHelper.primaryArtist(artist).normalizeTrackText().lowercase()

    fun skipped(title: String, artist: String) = avoided.isNotEmpty() && key(title, artist) in avoided

    fun score(title: String, artist: String): Double {
        if (tracks.isEmpty()) return 0.0
        return (tracks[key(title, artist)] ?: 0.0) + (artists[primary(artist)] ?: 0.0).coerceIn(-12.0, 24.0)
    }

    /** Retain provider order as a prior, then space repeat artists without dropping scarce tracks. */
    fun mix(
        tracks: List<GeneratedTrack>,
        balance: MixBalance = MixBalance.BALANCED,
        saved: Set<String> = emptySet(),
    ): List<GeneratedTrack> {
        val pool = tracks.distinctBy { it.key }.mapIndexed { index, track ->
            val known = track.key in saved || key(track.name, track.artist) in this.tracks
            val bias = when {
                skipped(track.name, track.artist) -> -120.0
                balance == MixBalance.EXPLORE && known -> -72.0
                balance == MixBalance.FAMILIAR && known -> 72.0
                else -> 0.0
            }
            track to (score(track.name, track.artist) + bias + 22.0 / (1.0 + index / 9.0))
        }.sortedByDescending { it.second }.map { it.first }.toMutableList()
        val result = ArrayList<GeneratedTrack>(pool.size)
        val recent = ArrayDeque<String>()
        val artists = pool.associate { it.artist to primary(it.artist) }
        while (pool.isNotEmpty()) {
            val pick = (0 until minOf(pool.size, 12)).firstOrNull {
                artists.getValue(pool[it].artist) !in recent && !skipped(pool[it].name, pool[it].artist)
            } ?: 0
            val track = pool.removeAt(pick)
            result += track
            recent.addLast(artists.getValue(track.artist))
            if (recent.size > 2) recent.removeFirst()
        }
        return result
    }
}

internal suspend fun SongPlayStatsDao.listeningPattern(): ListeningPattern = withContext(Dispatchers.Default) {
    try {
        ListeningPattern(recentlyPlayed(240))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        ListeningPattern(emptyList())
    }
}
