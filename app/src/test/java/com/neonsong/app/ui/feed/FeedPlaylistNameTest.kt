package com.neonsong.app.ui.feed

import com.neonsong.app.ui.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedPlaylistNameTest {
    @Test
    fun titleStaysOnScreenDuringProgressiveLoading() {
        assertEquals("Night Drive", feedPlaylistName("", "Night Drive"))
        assertEquals("Night Drive", feedPlaylistName("Playlist", "Night Drive"))
        assertEquals("Night Drive 2", feedPlaylistName("Night Drive 2", "Night Drive"))
        assertEquals("Playlist", feedPlaylistName("", ""))
    }

    @Test
    fun titleAndPlaylistIdAreSeparateEncodedArguments() {
        assertEquals("feed_playlist/abc", Screen.FeedPlaylistDetail.createRoute("abc"))
        assertEquals(
            "feed_playlist/abc%2Fd?title=Pop%20%26%20Rock%20%231%3F",
            Screen.FeedPlaylistDetail.createRoute("abc/d", "Pop & Rock #1?"),
        )
    }
}
