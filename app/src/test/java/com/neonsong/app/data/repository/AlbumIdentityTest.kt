package com.neonsong.app.data.repository

import com.neonsong.app.data.model.AlbumPageData
import com.neonsong.app.data.music.InnerTubeResponseParsers
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.playback.PlayableTrack
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumIdentityTest {
    private val title = "Blue (Original Motion Picture Soundtrack)"
    private val playing = PlayableTrack("Chiggy Wiggy", "Sonu Nigam", album = title, videoId = "song-id")
    private val lookup = AlbumIdentity(title, playing.artist, playing)

    @Test fun rejectsUnrelatedAlbumByTheSameSinger() {
        assertFalse(lookup.matches(AlbumPageData("Adwitiya (From \"Boomerang\")", playing.artist)))
    }

    @Test fun rejectsTitleCollisionFromAnotherArtist() {
        assertFalse(lookup.matches(AlbumPageData("Blue", "Joni Mitchell")))
    }

    @Test fun prefersRecordingAlbumLinkOverTheFirstSearchResult() {
        val page = Json.parseToJsonElement(
            """{"musicResponsiveListItemRenderer":{
                "navigationEndpoint":{"watchEndpoint":{"videoId":"song-id"}},
                "title":{"simpleText":"Chiggy Wiggy"},
                "subtitle":{"runs":[
                    {"text":"A.R. Rahman","navigationEndpoint":{"browseEndpoint":{"browseId":"UCcomposer"}}},
                    {"text":"Blue","navigationEndpoint":{"browseEndpoint":{"browseId":"MPREblue"}}}
                ]}
            }}""",
        )
        val song = InnerTubeResponseParsers.parseSongRenderers(page).single()
        val other = YouTubeMusicTrack("other", "Other track", "Sonu Nigam", title, albumBrowseId = "MPREother")
        assertEquals("Blue", song.album)
        assertEquals("MPREblue", lookup.linkedAlbum(listOf(other, song)))
    }

    @Test fun ignoresOtherReleasesDuringSongLookup() {
        val other = YouTubeMusicTrack("other", "Song", "Other artist", "Blue", albumBrowseId = "MPREother")
        assertNull(lookup.linkedAlbum(listOf(other, other.copy(artist = playing.artist, album = "Boomerang"))))
    }

    @Test fun acceptsSoundtrackWithComposerCreditAndSameRecording() {
        val track = playing.copy(title = "Chiggy Wiggy (Audio)", artist = "A.R. Rahman")
        assertTrue(lookup.matches(AlbumPageData("Blue", "A.R. Rahman", tracks = listOf(track))))
    }

    @Test fun playingTrackFromAnotherReleaseCannotOverrideTheArtist() {
        val wrongAnchor = AlbumIdentity(title, playing.artist, playing.copy(album = "Unrelated"))
        val track = playing.copy(artist = "Another artist")
        assertFalse(wrongAnchor.matches(AlbumPageData("Blue", track.artist, tracks = listOf(track))))
    }

    @Test fun preservesNonLatinCharactersAndVowelMarks() {
        val identity = AlbumIdentity("दिल", "अरिजीत सिंह")
        assertTrue(identity.matches(AlbumPageData("दिल!", "अरिजीत सिंह")))
        assertFalse(identity.sameTitle("दल"))
        assertFalse(identity.sameTitle("心"))
    }
}
