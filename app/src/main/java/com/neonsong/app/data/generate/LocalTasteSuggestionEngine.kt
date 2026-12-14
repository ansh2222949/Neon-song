package com.neonsong.app.data.generate

import com.neonsong.app.data.local.db.RecommendationExclusionDao
import com.neonsong.app.data.local.db.SongPlayStatsDao
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.playlist.PlaylistRepository
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

private const val MAX_SUGGESTIONS = 50

/** Pick distinct seeds from local listening history and request bounded related-song pages. */
@Singleton
class LocalTasteSuggestionEngine @Inject constructor(
    private val songPlayStatsDao: SongPlayStatsDao,
    private val recommendationExclusionDao: RecommendationExclusionDao,
    private val playlistRepository: PlaylistRepository,
    private val innerTube: InnerTubeMusicApi,
) {
    private fun YouTubeMusicTrack.toGeneratedTrack() = GeneratedTrack(
        name = title,
        artist = artist,
        artworkUrl = artworkUrl,
        url = "https://music.youtube.com/watch?v=$videoId",
        album = album,
    )

    private fun isJunkTitle(titleLower: String): Boolean {
        val keywords = listOf(
            "mashup", "mash up", "mash-up", "jukebox", "mega mix", "megamix",
            "non stop", "nonstop", "audio jukebox", "full album", "full songs", "compilation",
            "slowed + reverb", "slowed reverb", "slowed & reverb", "bass boosted", "8d audio",
            "karaoke", "ringtone", "instrumental", "1 hour", "10 hour", "clean version", "sped up",
        )
        return keywords.any { titleLower.contains(it) }
    }

    /**
     * Build the local "For You" suggestion list. [total] caps the result.
     * Scores tracks on real listening behavior (play duration, skips, liked,
     * recency, time-of-day), seeded via YouTube Music related songs with
     * fallback to liked and recently played songs.
     */
    suspend fun run(total: Int = MAX_SUGGESTIONS): List<GeneratedTrack> {
        val blacklist = recommendationExclusionDao.getAll().map { it.trackKey }.toSet()
        if (total <= 0) return emptyList()

        val recentStats = songPlayStatsDao.mostPlayedSince(
            sinceMillis = System.currentTimeMillis() - 30L * 86_400_000L,
            limit = 100,
        ).ifEmpty {
            songPlayStatsDao.recentlyPlayed(50)
        }

        val likedSongs = runCatching { playlistRepository.getLikedSongs()?.tracks.orEmpty() }
            .getOrDefault(emptyList())
        val likedKeys = likedSongs.map { it.key }.toSet()
        val recentKeys = songPlayStatsDao.recentlyPlayed(20).map { it.trackKey }.toSet()

        val pattern = ListeningPattern(recentStats)
        val likedSeeds = likedSongs.filterNot { pattern.skipped(it.name, it.artist) || it.key in blacklist }.shuffled()
        val scored = recentStats
            .filter { it.trackKey !in blacklist && !pattern.skipped(it.title, it.artist) && it.totalPlayTimeMs > 0L }
            .map { row ->
                val bonus = (if (row.trackKey in likedKeys) 6.0 else 0.0) + (if (row.trackKey in recentKeys) 2.0 else 0.0)
                row to (pattern.score(row.title, row.artist) + bonus)
            }.sortedByDescending { it.second }
            .map { it.first }.distinctBy { it.artist.trim().lowercase() }

        val seedVideoIds = mutableListOf<String>()
        for (item in scored.take(8)) {
            val vid = item.videoId?.takeIf(String::isNotBlank)
                ?: innerTube.findBestMatchOrNull(item.title, item.artist, prefetchStreams = false)?.videoId
            if (vid != null && vid !in seedVideoIds) {
                seedVideoIds.add(vid)
            }
            if (seedVideoIds.size >= 5) break
        }

        if (seedVideoIds.isEmpty()) {
            for (liked in likedSeeds.take(5)) {
                val vid = liked.youtubeVideoIdOrNull()
                    ?: innerTube.findBestMatchOrNull(liked.name, liked.artist, prefetchStreams = false)?.videoId
                if (vid != null && vid !in seedVideoIds) {
                    seedVideoIds.add(vid)
                }
            }
        }

        if (seedVideoIds.isEmpty()) return emptyList()

        val suggestions = mutableListOf<GeneratedTrack>()
        val seenKeys = mutableSetOf<String>()
        val artistCounts = mutableMapOf<String, Int>()

        // Keep a fixed network budget even for a large library. Apply the cap as each
        // track is accepted, so one result page cannot fill the mix with the same artist.
        val seeds = (seedVideoIds.asSequence() + likedSeeds.asSequence().mapNotNull { it.youtubeVideoIdOrNull() })
            .distinct().take(8)
        for (id in seeds) {
            if (suggestions.size >= total) break
            val related = try {
                innerTube.fetchRelatedSongs(id, limit = 40, prefetchStreams = false)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                continue
            }
            var added = 0
            for (item in related.shuffled()) {
                if (added >= 10 || suggestions.size >= total) break
                val track = item.toGeneratedTrack()
                val artist = track.artist.trim().lowercase()
                val count = artistCounts[artist] ?: 0
                if (artist.isBlank() || count >= 3 || track.name.isBlank() || isJunkTitle(track.name.lowercase()) ||
                    pattern.skipped(track.name, track.artist) || track.key in blacklist || !seenKeys.add(track.key)
                ) continue
                suggestions += track
                artistCounts[artist] = count + 1
                added++
            }
        }
        return suggestions
    }
}
