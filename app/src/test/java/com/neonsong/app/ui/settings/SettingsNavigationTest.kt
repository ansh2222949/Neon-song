package com.neonsong.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavigationTest {
    @Test
    fun eachShortcutHasOneSearchEntryAndAScrollTarget() {
        settingsShortcuts.forEach { (id, _) ->
            assertEquals(id, 1, SettingsSearchIndex.allEntries.count { it.id == id })
            assertTrue(id, getTargetSectionIndex(id) in 1..6)
        }
    }

    @Test
    fun playerAndLyricsHaveSeparateTargets() {
        assertEquals(3, getTargetSectionIndex("appearance.app_icon"))
        listOf("player_face_style", "button_now_playing", "auto_hide_player_controls",
            "wavy_seekbar", "rotating_background", "general_youtube_videos").forEach {
            assertEquals(it, 4, getTargetSectionIndex("appearance.$it"))
        }
        assertEquals(5, getTargetSectionIndex("appearance.reactive_lyrics_bounce"))
        assertEquals(3, getTargetSectionIndex("audio.equalizer"))
        assertEquals(3, getTargetSectionIndex("audio.other_app_effects"))
        assertEquals(6, getTargetSectionIndex("audio.automix"))
        assertEquals(1, getTargetSectionIndex("library.spotify_import"))
        assertEquals(2, getTargetSectionIndex("library.modules"))
    }
}
