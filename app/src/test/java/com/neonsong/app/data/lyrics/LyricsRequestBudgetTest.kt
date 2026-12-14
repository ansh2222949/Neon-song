package com.neonsong.app.data.lyrics

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.local.LyricsProvider
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.local.db.DownloadedTrackDao
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class LyricsRequestBudgetTest {
    @Test
    fun autoMissIsBoundedAndProviderChoiceIsExclusive() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests.add(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(404).message("Mock").body("{}".toResponseBody()).build()
        }.build()
        val options = MutableStateFlow(MiscSettings(lyricsProvider = LyricsProvider.AUTO))
        val settings = mockk<SettingsPreferences>()
        every { settings.settings } returns options
        val dao = mockk<DownloadedTrackDao>(relaxed = true)
        coEvery { dao.findByTitleAndArtist(any(), any()) } returns null
        coEvery { dao.findByTrackKey(any()) } returns null
        val repo = LyricsRepository(BetterLyricsApi(client), KugouLyricsApi(client), LrclibLyricsApi(client),
            AppleMusicLyricsApi(client), NeonSongLyricsApi(client), BiniLyricsApi(client),
            SimpMusicLyricsApi(client), MusixmatchLyricsApi(client), settings, dagger.Lazy { dao })

        suspend fun lookup(refresh: Boolean = false) = repo.getLyrics(
            "Sample Song", "Test Artist", durationSeconds = 180, wordByWord = true,
            videoId = "ExampleId01", forceRefresh = refresh,
        )
        lookup()
        assertThat(requests.map { it.url.host }).containsExactly(
            "itunes.apple.com", "api-lyrics.simpmusic.org", "lrclib.net", "lrclib.net",
        )
        assertThat(requests.all { it.url.isHttps && it.header("Authorization") == null && it.header("Cookie") == null }).isTrue()
        assertThat(requests.map { it.url }.distinct()).hasSize(4)
        requests.clear()
        lookup()
        assertThat(requests).isEmpty()
        lookup(refresh = true)
        assertThat(requests).hasSize(4)
        requests.clear()
        options.value = MiscSettings(lyricsProvider = LyricsProvider.LOCAL)
        lookup(refresh = true)
        assertThat(requests).isEmpty()
        options.value = MiscSettings(lyricsProvider = LyricsProvider.KUGOU)
        lookup()
        assertThat(requests.map { it.url.host }).containsExactly("lyrics.kugou.com")
        requests.clear()
        options.value = MiscSettings(lyricsProvider = LyricsProvider.LRCLIB)
        lookup(refresh = true)
        assertThat(requests.map { it.url.host }).containsExactly("lrclib.net", "lrclib.net").inOrder()
    }
}
