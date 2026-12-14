package com.neonsong.app.data.canvas

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.SyncedVideoStreamBundle
import com.neonsong.app.data.music.YOUTUBE_ANDROID_VR_STREAM_USER_AGENT
import com.neonsong.app.data.music.YOUTUBE_IOS_STREAM_USER_AGENT
import com.neonsong.app.data.music.YOUTUBE_ORIGIN
import com.neonsong.app.data.music.YOUTUBE_WEB_USER_AGENT
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.music.YouTubeStreamExtractor
import com.neonsong.app.data.music.YouTubeVideoStream
import com.neonsong.app.data.network.NetworkMonitor
import com.neonsong.app.data.video.SyncedVideoRepository
import com.neonsong.app.data.video.VideoMatchCandidate
import com.neonsong.app.data.video.VideoTitleMatcher
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.player.resolveCanvasPlaybackHeaders
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeCanvasFallbackAndHeadersTest {

    @Test
    fun canvasPrefersStandardFrameRateHdInBothOrientations() {
        val hd = YouTubeVideoStream("id", "hd", width = 1280, height = 720, fps = 30)
        val fullHd = hd.copy(url = "full-hd", width = 1920, height = 1080)
        val fast = hd.copy(url = "fast", fps = 60)
        val portrait = hd.copy(width = 720, height = 1280)
        org.junit.Assert.assertEquals(hd, listOf(fullHd, fast, hd).standardHdCanvasStream())
        org.junit.Assert.assertEquals(portrait, listOf(fullHd, fast, portrait).standardHdCanvasStream())
        org.junit.Assert.assertNull(listOf(fullHd, fast).standardHdCanvasStream())
    }

    private fun offlineHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(404)
                .message("Not Found")
                .body("".toResponseBody())
                .build()
        }
        .build()

    @Test
    fun mvFallback_survivesSlowShortsTimeoutWithoutBlacklistAndPopulatesFallbackUrl() = runTest {
        val mockNetwork = mockk<NetworkMonitor> {
            every { isOnCellular() } returns false
        }
        val mockVideoRepo = mockk<SyncedVideoRepository>()
        val mv1080 = YouTubeVideoStream(
            videoId = "mv_propose_id",
            url = "https://rr1.googlevideo.com/videoplayback?c=VISIONOS&itag=137",
            width = 1920,
            height = 1080,
            codec = "avc1.640028",
            durationMs = 195_000L,
            requestHeaders = mapOf("User-Agent" to YOUTUBE_IOS_STREAM_USER_AGENT),
        )
        val mv480 = YouTubeVideoStream(
            videoId = "mv_propose_id",
            url = "https://rr1.googlevideo.com/videoplayback?c=VISIONOS&itag=135",
            width = 854,
            height = 480,
            codec = "avc1.4d401f",
            durationMs = 195_000L,
            requestHeaders = mapOf("User-Agent" to YOUTUBE_IOS_STREAM_USER_AGENT),
        )

        // Track 1: Shorts hangs past SHORTS_FALLBACK_TIMEOUT_MS, MV must STILL run and succeed
        coEvery {
            mockVideoRepo.resolveShortCanvas("Propose", "9Lana", null, "atv_propose", false)
        } coAnswers {
            delay(CanvasRepository.SHORTS_FALLBACK_TIMEOUT_MS + 1_500L)
            null
        }
        coEvery {
            mockVideoRepo.resolveVideo("Propose", "9Lana", "atv_propose", null, null)
        } returns Result.success(
            SyncedVideoStreamBundle(
                videoId = "mv_propose_id",
                defaultStream = mv1080,
                availableStreams = listOf(mv1080, mv480),
                uploaderName = "9Lana",
                isUploaderVerified = true,
            ),
        )

        // Track 2 right after: proves YouTube fallback is NOT blacklisted in ProviderHealth
        coEvery {
            mockVideoRepo.resolveShortCanvas("Brain", "Kanaria", null, "atv_brain_1", false)
        } returns null
        coEvery {
            mockVideoRepo.resolveVideo("Brain", "Kanaria", "atv_brain_1", null, null)
        } returns Result.success(
            SyncedVideoStreamBundle(
                videoId = "mv_brain_id",
                defaultStream = mv480,
                availableStreams = listOf(mv480),
                uploaderName = "Kanaria",
                isUploaderVerified = true,
            ),
        )

        val repo = CanvasRepository(offlineHttpClient(), mockNetwork, mockVideoRepo)
        val first = repo.canvasFor(
            track = PlayableTrack(title = "Propose", artist = "9Lana", videoId = "atv_propose"),
            preferSpotify = true,
        )
        val second = repo.canvasFor(
            track = PlayableTrack(title = "Brain", artist = "Kanaria", videoId = "atv_brain_1"),
            preferSpotify = true,
        )

        assertThat(first).isNotNull()
        assertThat(first?.source).isEqualTo(CanvasSource.YOUTUBE_MV)
        assertThat(first?.url).isEqualTo(mv1080.url)
        assertThat(first?.fallbackUrl).isEqualTo(mv480.url)
        assertThat(first?.clipStartMs).isEqualTo(25_000L)
        assertThat(first?.clipEndMs).isEqualTo(43_000L)
        assertThat(first?.requestHeaders).containsEntry("User-Agent", YOUTUBE_IOS_STREAM_USER_AGENT)

        assertThat(second).isNotNull()
        assertThat(second?.source).isEqualTo(CanvasSource.YOUTUBE_MV)
        assertThat(second?.url).isEqualTo(mv480.url)
        coVerify(exactly = 1) { mockVideoRepo.resolveVideo("Brain", "Kanaria", "atv_brain_1", null, null) }
    }

    @Test
    fun mvFallback_acceptsVerifiedArtistSearchResultEvenWhenBundleVerifiedFlagFalse() = runTest {
        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val extractor = mockk<YouTubeStreamExtractor>()
        val mvStream = YouTubeVideoStream(
            videoId = "official_mv_1",
            url = "https://rr2.googlevideo.com/videoplayback?c=WEB&itag=136",
            width = 1280,
            height = 720,
            codec = "avc1.4d401f",
            durationMs = 200_000L,
        )

        coEvery { innerTube.searchArtists("Kanaria", limit = 3) } returns emptyList()
        coEvery { innerTube.searchShorts(any(), any()) } returns emptyList()
        coEvery { innerTube.searchVideos(any(), any()) } returns listOf(
            YouTubeMusicTrack(
                videoId = "official_mv_1",
                title = "【Kanaria】BRAIN",
                artist = "Kanaria",
                durationSeconds = 200,
                isVerifiedArtistChannel = true,
                channelId = "UC_kanaria_official",
            ),
        )
        // NewPipe StreamInfo occasionally omits badge -> isUploaderVerified = false
        coEvery { extractor.resolveVideoStreamBundle("official_mv_1") } returns SyncedVideoStreamBundle(
            videoId = "official_mv_1",
            defaultStream = mvStream,
            availableStreams = listOf(mvStream),
            videoTitle = "【Kanaria】BRAIN",
            uploaderName = "Kanaria",
            uploaderChannelId = "UC_kanaria_official",
            isUploaderVerified = false,
            isOfficialMusicVideo = false,
        )

        val videoRepo = SyncedVideoRepository(innerTube, extractor)
        val mockNetwork = mockk<NetworkMonitor> { every { isOnCellular() } returns false }
        val canvasRepo = CanvasRepository(offlineHttpClient(), mockNetwork, videoRepo)

        val artwork = canvasRepo.canvasFor(
            track = PlayableTrack(title = "BRAIN", artist = "Kanaria"),
            preferSpotify = true,
        )

        assertThat(artwork).isNotNull()
        assertThat(artwork?.source).isEqualTo(CanvasSource.YOUTUBE_MV)
        assertThat(artwork?.url).isEqualTo(mvStream.url)
    }

    @Test
    fun resolveCanvasPlaybackHeaders_populatesClientMatchedHeadersForAllYtFlavors() {
        val visionOs = resolveCanvasPlaybackHeaders(
            canvas = CanvasArtwork(
                url = "https://rr4.googlevideo.com/videoplayback?c=VISIONOS&itag=134",
                source = CanvasSource.YOUTUBE_SHORTS,
            ),
            activeUrl = "https://rr4.googlevideo.com/videoplayback?c=VISIONOS&itag=134",
        )
        assertThat(visionOs).containsEntry("User-Agent", YOUTUBE_IOS_STREAM_USER_AGENT)
        assertThat(visionOs).doesNotContainKey("Origin")

        val androidVr = resolveCanvasPlaybackHeaders(
            canvas = CanvasArtwork(
                url = "https://rr4.googlevideo.com/videoplayback?c=ANDROID_VR&itag=136",
                source = CanvasSource.YOUTUBE_MV,
            ),
            activeUrl = "https://rr4.googlevideo.com/videoplayback?c=ANDROID_VR&itag=136",
        )
        assertThat(androidVr).containsEntry("User-Agent", YOUTUBE_ANDROID_VR_STREAM_USER_AGENT)
        assertThat(androidVr).doesNotContainKey("Origin")

        val web = resolveCanvasPlaybackHeaders(
            canvas = CanvasArtwork(
                url = "https://rr4.googlevideo.com/videoplayback?c=WEB&itag=137",
                source = CanvasSource.YOUTUBE_MV,
            ),
            activeUrl = "https://rr4.googlevideo.com/videoplayback?c=WEB&itag=137",
        )
        assertThat(web).containsEntry("User-Agent", YOUTUBE_WEB_USER_AGENT)
        assertThat(web).containsEntry("Origin", YOUTUBE_ORIGIN)

        val community = resolveCanvasPlaybackHeaders(
            canvas = CanvasArtwork(
                url = "https://cdn.example/canvas.mp4",
                source = CanvasSource.COMMUNITY,
                requestHeaders = mapOf("X-Custom" to "1"),
            ),
            activeUrl = "https://cdn.example/canvas.mp4",
        )
        assertThat(community).containsExactly("X-Custom", "1")
    }

    @Test
    fun bilingualNativeEnglishTitle_matchesOfficialMvWithSingleScript() {
        val scored = VideoTitleMatcher.scoreMusicVideoCandidate(
            trackTitle = "プロポーズ - propose",
            trackArtist = "9Lana",
            candidate = VideoMatchCandidate(
                videoId = "propose_mv_id",
                title = "【9Lana】プロポーズ (Official Music Video)",
                artist = "9Lana",
                durationSeconds = 234,
                isVerifiedArtistChannel = true,
            ),
        )
        assertThat(scored).isNotNull()
        assertThat(scored?.exactCoreTitleMatch).isTrue()
    }

    @Test
    fun resolveVideo_advancesPastDirectAndSquareCandidateToRealMv() = runTest {
        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val extractor = mockk<YouTubeStreamExtractor>()
        val squareArtStream = YouTubeVideoStream(
            videoId = "atv_track_id",
            url = "https://rr1.googlevideo.com/art",
            width = 720,
            height = 720,
            durationMs = 193_000L,
        )
        val squareSecond = YouTubeVideoStream(
            videoId = "op_square_id",
            url = "https://rr1.googlevideo.com/op_square",
            width = 720,
            height = 720,
            durationMs = 87_000L,
        )
        val officialMvStream = YouTubeVideoStream(
            videoId = "kick_back_mv",
            url = "https://rr1.googlevideo.com/kick_back_720p",
            width = 1280,
            height = 720,
            codec = "avc1.4d401f",
            durationMs = 193_000L,
        )

        coEvery { innerTube.fetchCounterpartMusicVideo("atv_track_id") } returns null
        coEvery { innerTube.searchArtists("Kenshi Yonezu", limit = 3) } returns emptyList()
        coEvery { innerTube.searchVideos(any(), any()) } returns listOf(
            YouTubeMusicTrack(
                videoId = "atv_track_id",
                title = "KICK BACK",
                artist = "Kenshi Yonezu",
                durationSeconds = 193,
            ),
            YouTubeMusicTrack(
                videoId = "op_square_id",
                title = "KICK BACK",
                artist = "Kenshi Yonezu",
                durationSeconds = 87,
                isVerifiedArtistChannel = true,
            ),
            YouTubeMusicTrack(
                videoId = "kick_back_mv",
                title = "米津玄師 Kenshi Yonezu - KICK BACK",
                artist = "Kenshi Yonezu",
                durationSeconds = 193,
                isVerifiedArtistChannel = true,
            ),
        )
        coEvery { extractor.resolveVideoStreamBundle("atv_track_id") } returns SyncedVideoStreamBundle(
            videoId = "atv_track_id",
            defaultStream = squareArtStream,
            availableStreams = listOf(squareArtStream),
            uploaderName = "Kenshi Yonezu - Topic",
        )
        coEvery { extractor.resolveVideoStreamBundle("op_square_id") } returns SyncedVideoStreamBundle(
            videoId = "op_square_id",
            defaultStream = squareSecond,
            availableStreams = listOf(squareSecond),
            uploaderName = "Kenshi Yonezu",
            isUploaderVerified = true,
        )
        coEvery { extractor.resolveVideoStreamBundle("kick_back_mv") } returns SyncedVideoStreamBundle(
            videoId = "kick_back_mv",
            defaultStream = officialMvStream,
            availableStreams = listOf(officialMvStream),
            uploaderName = "Kenshi Yonezu",
            isUploaderVerified = true,
        )

        val repo = SyncedVideoRepository(innerTube, extractor)
        val result = repo.resolveVideo("KICK BACK", "Kenshi Yonezu", "atv_track_id")

        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()?.videoId).isEqualTo("kick_back_mv")
    }
}
