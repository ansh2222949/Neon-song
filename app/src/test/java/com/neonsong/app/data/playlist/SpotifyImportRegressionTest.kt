package com.neonsong.app.data.playlist

import com.neonsong.app.data.spotify.SpotifyPlaylistItemDto
import com.neonsong.app.data.spotify.SpotifyTrackContainerDto
import com.neonsong.app.data.spotify.SpotifyAuthManager
import com.neonsong.app.data.spotify.SpotifyLibraryManager
import android.content.Context
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class SpotifyImportRegressionTest {
    private val json = Json { ignoreUnknownKeys = true }
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun signedInImportGetsEveryPageAndEmitsOnlyOnceOnRepeat() = runTest {
        val context = mockk<Context>()
        every { context.cacheDir } returns temporaryFolder.root
        val auth = mockk<SpotifyAuthManager>()
        coEvery { auth.getValidAccessToken() } returns "test-token"
        val offsets = mutableListOf<Int>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/v1/playlists/example/items", request.url.encodedPath)
            val offset = request.url.queryParameter("offset")!!.toInt()
            offsets += offset
            val end = if (offset == 0) 50 else 53
            val rows = (offset until end).joinToString(",") { """{"item":{"name":"Song $it"}}""" }
            val next = if (end == 50) "\"next-page\"" else "null"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"items":[$rows],"next":$next}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val library = SpotifyLibraryManager(context, auth, client)
        repeat(2) {
            val tracks = library.getPlaylistTracks("example", "Mix").single().getOrThrow().tracks
            assertEquals((0 until 53).map { "Song $it" }, tracks.map { it.name })
        }
        assertEquals(listOf(0, 50, 0, 50), offsets)
    }

    @Test
    fun readsCurrentPlaylistItemsAndLegacyLikedTracks() {
        for (key in listOf("item", "track")) {
            val row = json.decodeFromString<SpotifyTrackContainerDto>("""{"$key":{"name":"First"}}""")
            assertEquals("First", row.track?.name)
        }
        for (key in listOf("items", "tracks")) {
            val row = json.decodeFromString<SpotifyPlaylistItemDto>("""{"id":"id","name":"Mix","$key":{"total":2}}""")
            assertEquals(2, row.tracks?.total)
        }
    }

    @Test
    fun localizedShareLinkAndEmbedKeepPlaylistOrder() {
        val link = "https://open.spotify.com/intl-de/playlist/abc123?si=example"
        assertEquals("abc123", ExternalPlaylistLink.extractId(link, ExternalPlaylistSource.SPOTIFY))
        val html = """<script id="__NEXT_DATA__">{"props":{"pageProps":{"state":{"data":{"entity":{"uri":"spotify:playlist:abc123","title":"Mix","trackList":[
            {"uri":"spotify:track:a","title":"First","subtitle":"Artist A"},
            {"uri":"spotify:track:b","title":"Second","subtitle":"Artist B"},
            {"uri":"spotify:track:a","title":"First","subtitle":"Artist A"}]}}}}}}</script>"""
        val playlist = SpotifyPlaylistImporter(OkHttpClient(), mockk()).parseEmbedPage(html)
        assertEquals("Mix", playlist.title)
        assertEquals(listOf("First", "Second", "First"), playlist.rows.map { it.title })
    }

    @Test
    fun bothExistingImportFormatsAppearInFeed() {
        val playlist = SavedPlaylist(1, "Mix", "2 tracks • Imported from Spotify", "custom", emptyList(), 0)
        assertTrue(playlist.isSpotifyImport)
        assertTrue(playlist.copy(subtitle = "Spotify Import • 2 imported, 0 skipped").isSpotifyImport)
        assertFalse(playlist.copy(title = "Spotify", subtitle = "My playlist").isSpotifyImport)
    }
}
