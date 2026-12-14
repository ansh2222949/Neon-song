package com.neonsong.app.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningSessionTest {
    @Test fun excludesPauseBufferAndSeekDistance() {
        val session = ListeningSession()
        val a = PlayableTrack("A", "Artist")
        val b = PlayableTrack("B", "Artist")
        session.sample(a, true, 0)
        session.sample(a.copy(album = "Release"), false, 4_000)
        session.sample(a, true, 95_000)
        assertEquals(5_000L, session.finish(a, 96_000))
        session.sample(b, true, 97_000)
        assertEquals(1_500L, session.finish(b, 98_500))
        assertEquals(0L, session.finish(b, 99_000))
    }
}
