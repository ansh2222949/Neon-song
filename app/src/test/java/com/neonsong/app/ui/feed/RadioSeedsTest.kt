package com.neonsong.app.ui.feed

import com.neonsong.app.data.feed.FeedData
import com.neonsong.app.data.music.HomeShelf
import com.neonsong.app.data.music.HomeShelfItem
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.music.YouTubePlaylistSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RadioSeedsTest {
    private fun track(id: String) = YouTubeMusicTrack(id, "Song", "Artist")

    @Test
    fun playlistsAndBlankIdsCannotStartRadio() {
        val playlist = HomeShelfItem.Playlist(YouTubePlaylistSummary("id", "Favorites"))
        val feed = FeedData(
            quickPicks = listOf(track(" ")),
            nativeShelves = listOf(HomeShelf("Playlists", items = listOf(playlist))),
        )
        assertFalse(feed.radioSeeds().any())
    }

    @Test
    fun keepsQuickPickOrderAndIncludesUniqueShelfTracks() {
        val feed = FeedData(
            quickPicks = listOf(track("a"), track("b")),
            ytLikedSongs = listOf(track("a"), track("c")),
            nativeShelves = listOf(HomeShelf("Songs", items = listOf(HomeShelfItem.Track(track("d"))))),
        )
        assertEquals(listOf("a", "b", "c", "d"), feed.radioSeeds().map { it.videoId }.toList())
    }
}
