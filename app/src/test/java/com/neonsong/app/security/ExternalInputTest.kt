package com.neonsong.app.security

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.repository.LastFmAuthCallbackCoordinator
import com.neonsong.app.data.spotify.SpotifyAuthConfig
import com.neonsong.app.data.spotify.SpotifyAuthManager
import com.neonsong.app.playback.MediaBrowserAccess
import com.neonsong.app.playback.playbackHost
import android.content.pm.PackageManager
import io.mockk.every
import io.mockk.mockk
import com.neonsong.app.ui.settings.allowedLoginPage
import com.neonsong.app.ui.player.isVideoEmbed
import com.neonsong.app.data.watch.WatchUrlAndTimeUtils
import com.neonsong.app.util.confinedExportFile
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class ExternalInputTest {
    @Test
    fun lastFmRejectsUnsolicitedStaleAndReplayedCallbacks() {
        val login = LastFmAuthCallbackCoordinator()
        fun callback(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse("$url?token=example"))
        assertThat(login.capture(callback("neonsong://auth-callback"))).isFalse()
        val first = login.begin()
        val active = login.begin()
        val intent = callback(active)
        assertThat(login.capture(callback(first))).isFalse()
        assertThat(login.capture(callback(active + "/other"))).isFalse()
        assertThat(login.capture(callback(active).setAction(Intent.ACTION_SEND))).isFalse()
        assertThat(login.capture(intent)).isTrue()
        assertThat(login.capture(intent)).isFalse()
        assertThat(login.consume("wrong")).isFalse()
        assertThat(login.consume("example")).isTrue()
        assertThat(login.consume("example")).isFalse()
        val cancelled = callback(login.begin())
        login.cancel()
        assertThat(login.capture(cancelled)).isFalse()
    }

    @Test
    fun spotifyRequiresExactRedirectAndConsumesStateOnceAcrossRestarts() = runBlocking {
        val store = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                transform(data.value).also { data.value = it }
        }
        val attempts = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            attempts.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(400).message("Test").body("{}".toResponseBody()).build()
        }.build()
        fun manager() = SpotifyAuthManager(RuntimeEnvironment.getApplication(), store, client)
        val target = SpotifyAuthConfig.REDIRECT_URI
        val state = requireNotNull(manager().createAuthorizationUri().getQueryParameter("state"))
        val restarted = manager()
        val valid = Uri.parse("$target?code=test&state=$state")
        for (url in listOf("$target?code=test", "$target?code=test&state=other",
            "$target/other?code=test&state=$state", "$valid#extra", "$valid&state=$state")) {
            assertThat(restarted.handleAuthRedirect(Uri.parse(url)).isFailure).isTrue()
        }
        assertThat(attempts.get()).isEqualTo(0)
        restarted.handleAuthRedirect(valid)
        assertThat(attempts.get()).isEqualTo(1)
        assertThat(manager().handleAuthRedirect(valid).isFailure).isTrue()
        assertThat(attempts.get()).isEqualTo(1)
    }

    @Test
    fun exactHostsAndSchemesRequiredForLogin() {
        assertThat(allowedLoginPage(Uri.parse("https://music.youtube.com/path"))).isTrue()
        assertThat(allowedLoginPage(Uri.parse("https://accounts.google.com:443/path"))).isTrue()
        for (url in listOf("http://music.youtube.com/", "https://music.youtube.com.example.org",
            "https://music.youtube.com:bad/", "https://music%2Eyoutube.com", "https://music.youtube.com:/",
            "https://example.org/music.youtube.com", "https://user@music.youtube.com",
            "https://music.youtube.com:444/", "file:///music.youtube.com")) {
            assertThat(allowedLoginPage(Uri.parse(url))).isFalse()
        }
        assertThat(playbackHost("https://example.org/?q=music.youtube.com")).isEqualTo("example.org")
        assertThat(playbackHost("https://example.org@music.youtube.com")).isNull()
        assertThat(playbackHost("https://open.spotify.com:444/")).isNull()
    }

    @Test
    fun backupReaderChecksActualBytesAndClosesTheStream() {
        val bytes = "नमस्ते".toByteArray()
        val stream = object : java.io.ByteArrayInputStream(bytes) {
            var closed = false
            override fun close() { closed = true }
        }
        assertThat(com.neonsong.app.ui.auth.readLoginBackup(stream, bytes.size - 1L)).isNull()
        assertThat(stream.closed).isTrue()
        assertThat(com.neonsong.app.ui.auth.readLoginBackup(bytes.inputStream(), bytes.size.toLong())).isEqualTo("नमस्ते")
    }

    @Test
    fun mediaBrowsingFailsClosedWhenIdentityIsUnknownOrCannotBeVerified() {
        val pm = mockk<PackageManager>()
        val name = "com.google.android.projection.gearhead"
        val uid = 78123
        every { pm.getPackagesForUid(uid) } returns arrayOf("other.app")
        assertThat(MediaBrowserAccess.allowed(pm, "other.app", uid)).isFalse()
        assertThat(MediaBrowserAccess.allowed(pm, name, uid)).isFalse()
        every { pm.getPackagesForUid(uid) } returns arrayOf(name)
        every { pm.getPackageInfo("com.google.android.gms", any<Int>()) } throws PackageManager.NameNotFoundException()
        assertThat(MediaBrowserAccess.allowed(pm, name, uid)).isFalse()
    }

    @Test
    fun videoNavigationRequiresExactEmbedAndSingleValidId() {
        val id = "abcDEF12345"
        for (origin in listOf("https://www.youtube.com", "https://www.youtube-nocookie.com:443")) {
            assertThat(isVideoEmbed(Uri.parse("$origin/embed/$id?autoplay=1"))).isTrue()
        }
        for (url in listOf("tel:123", "intent://video", "https://www.youtube.com.evil.invalid/embed/$id",
            "http://www.youtube.com/embed/$id", "https://www.youtube.com:444/embed/$id",
            "https://user@www.youtube.com/embed/$id", "https://www.youtube.com/embedded/$id",
            "https://www.youtube.com/embed/../other")) assertThat(isVideoEmbed(Uri.parse(url))).isFalse()
        for (url in listOf("https://youtu.be/short", "https://youtu.be/$id/extra",
            "https://youtube.com/watch?v=$id&v=$id", "https://youtube.com/watch?v=${id}extra",
            "https://example.invalid/youtu.be/$id", "https://youtube.com/watch?other=v=$id")) {
            assertThat(WatchUrlAndTimeUtils.parseYouTubeVideoLink(url)).isNull()
        }
        val parsed = WatchUrlAndTimeUtils.parseYouTubeVideoLink("https://youtube.com/watch?v=$id&note=music.youtube.com")
        assertThat(parsed?.isYouTubeMusicHost).isFalse()
        assertThat(parsed?.videoId).isEqualTo(id)
    }

    @Test
    fun exportCannotEscapeDocuments() {
        val base = RuntimeEnvironment.getApplication().cacheDir.canonicalFile
        assertThat(confinedExportFile(base, "tracks.txt")).isEqualTo(File(base, "tracks.txt"))
        for (name in listOf("", ".", "..", "../other.txt", "subdir/file", "subdir\\file", "/file")) {
            assertThat(runCatching { confinedExportFile(base, name) }.isFailure).isTrue()
        }
    }
}
