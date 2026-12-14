package com.neonsong.app.data.generate

import com.neonsong.app.data.local.db.SongPlayStatsEntity
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class ListeningPatternTest {
    private val now = Instant.parse("2026-12-14T00:30:00Z").toEpochMilli()
    private fun history(artist: String, hours: Int, plays: Int = 3, skips: Int = 0) =
        SongPlayStatsEntity("song|$artist", "Song", artist, playCount = plays, skipCount = skips,
            totalPlayTimeMs = 260_000L, lastPlayedAtMillis = now - hours * 3_600_000L)

    @Test fun matchesNearbyLocalHoursAcrossMidnightWithoutElevatingRepeatedSkips() {
        val pattern = ListeningPattern(listOf(history("Late", 25), history("Day", 12),
            history("Skip", 22, 0, 5)), now, ZoneOffset.UTC)
        assertTrue(pattern.score("New", "Late") > pattern.score("New", "Day"))
        assertTrue(pattern.skipped(" song ", "SKIP"))
        assertTrue(pattern.score("song", "Skip") < pattern.score("New", "Unknown"))
        assertFalse(pattern.skipped("New", "Skip"))
    }

    @Test fun balanceControlsFamiliarityWithoutChangingMembership() {
        val pattern = ListeningPattern(listOf(history("Known", 24)), now, ZoneOffset.UTC)
        val known = GeneratedTrack("Song", "Known")
        val saved = GeneratedTrack("Liked", "Saved")
        val discovery = GeneratedTrack("Song", "New")
        val input = listOf(discovery, known, saved)
        val library = setOf(saved.key)
        assertEquals(discovery, pattern.mix(input, MixBalance.EXPLORE, library).first())
        assertEquals(discovery, pattern.mix(input, MixBalance.FAMILIAR, library).last())
    }

    @Test fun spacesArtistsAndRetainsSparseAlternatives() {
        val pattern = ListeningPattern(emptyList(), now, ZoneOffset.UTC)
        val input = listOf("A", "A", "A", "B", "C", "B").mapIndexed { i, artist -> GeneratedTrack("S$i", artist) }
        val result = pattern.mix(input + input.first())
        assertEquals(listOf("A", "B", "C"), result.take(3).map { it.artist })
        assertEquals(input.size, result.size)
        assertEquals(input.toSet(), result.toSet())
        assertEquals(0.0, pattern.score("A", "B"), 0.0)
    }
}
