package com.neonsong.app.data.video

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.canvas.CanvasArtwork
import com.neonsong.app.data.canvas.CanvasRepository
import com.neonsong.app.data.canvas.CanvasSource
import com.neonsong.app.data.music.CounterpartVideoInfo
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.SyncedVideoStreamBundle
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.music.YouTubeStreamExtractor
import com.neonsong.app.data.music.YouTubeVideoStream
import com.neonsong.app.data.network.NetworkMonitor
import com.neonsong.app.data.search.SearchRepository
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.player.SyncedVideoClockSync
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class SmartVideoAndShortsMatcherTest {

    @Test
    fun decomposeTitle_handlesCurlySquareJapaneseBracketsAndShortTitles() {
        val curly = VideoTitleMatcher.decomposeTitle("{Ado} 0", expectedArtist = "Ado", expectedTitle = "0")
        assertThat(curly.coreTitle).isEqualTo("0")
        assertThat(curly.artistConfirmedInTitle).isTrue()

        val cjk = VideoTitleMatcher.decomposeTitle("【Ado】「0」 (Official Music Video)", expectedArtist = "Ado", expectedTitle = "0")
        assertThat(cjk.coreTitle).isEqualTo("0")
        assertThat(cjk.quotedTitles).contains("0")
        assertThat(cjk.artistConfirmedInTitle).isTrue()
        assertThat(cjk.hasExplicitOfficialMvCue).isTrue()

        val kanaArtist = VideoTitleMatcher.decomposeTitle("【アド】ゼロ", expectedArtist = "Ado", expectedTitle = "0")
        assertThat(kanaArtist.artistConfirmedInTitle).isTrue()
        assertThat(kanaArtist.coreTitle).isEqualTo("ゼロ")
    }

    @Test
    fun scoreMusicVideoCandidate_beatsNumericYearTrapAndMatchesAdoZero() {
        val yearTrapCandidate = VideoMatchCandidate(
            videoId = "trap_2024",
            title = "Ado - Show (Official Video 2024)",
            artist = "Ado",
            durationSeconds = 190,
            isVerifiedArtistChannel = true,
        )
        val adoZeroCurly = VideoMatchCandidate(
            videoId = "ado_0_mv",
            title = "{Ado} 0",
            artist = "Ado",
            durationSeconds = 180,
            isVerifiedArtistChannel = true,
        )

        val trapScore = VideoTitleMatcher.scoreMusicVideoCandidate(
            trackTitle = "0",
            trackArtist = "Ado",
            candidate = yearTrapCandidate,
            targetDurationMs = 179_000L,
        )
        val zeroScore = VideoTitleMatcher.scoreMusicVideoCandidate(
            trackTitle = "0",
            trackArtist = "Ado",
            candidate = adoZeroCurly,
            targetDurationMs = 179_000L,
        )

        assertThat(trapScore).isNull()
        assertThat(zeroScore).isNotNull()
        assertThat(zeroScore!!.exactCoreTitleMatch).isTrue()
    }

    @Test
    fun searchRepository_findMusicVideo_picksCurlyBracketAdoZeroOver2024Trap() = runTest {
        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        coEvery { innerTube.searchVideos(any(), any()) } returns listOf(
            YouTubeMusicTrack(
                videoId = "wrong_2024",
                title = "Ado - Episode X 2024 Official Music Video",
                artist = "Ado",
                durationSeconds = 182,
                isVerifiedArtistChannel = true,
            ),
            YouTubeMusicTrack(
                videoId = "correct_ado_0",
                title = "{Ado} 0",
                artist = "Ado",
                durationSeconds = 180,
                isVerifiedArtistChannel = true,
            ),
        )

        val searchRepo = SearchRepository(
            api = mockk(relaxed = true),
            sessionPreferences = mockk(relaxed = true),
            innerTube = innerTube,
            watchRepository = mockk(relaxed = true),
            http = mockk(relaxed = true),
        )
        val picked = searchRepo.findMusicVideo("0", "Ado", targetDurationMs = 179_000L)
        assertThat(picked).isEqualTo("correct_ado_0")
    }

    @Test
    fun syncedVideoRepository_usesYoutubeMusicCounterpartOmvWhenTrackIsArtTrack() = runTest {
        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val extractor = mockk<YouTubeStreamExtractor>(relaxed = true)

        coEvery { innerTube.fetchCounterpartMusicVideo("atv_track_id") } returns CounterpartVideoInfo(
            videoId = "omv_real_id",
            isOfficialMusicVideo = true,
            artistChannelId = "UC123456",
        )
        val omvStream = YouTubeVideoStream(
            videoId = "omv_real_id",
            url = "https://googlevideo.example/omv_720.mp4",
            width = 1280,
            height = 720,
            bitrate = 1_600_000,
            durationMs = 185_000L,
        )
        coEvery { extractor.resolveVideoStreamBundle("omv_real_id") } returns SyncedVideoStreamBundle(
            videoId = "omv_real_id",
            defaultStream = omvStream,
            availableStreams = listOf(omvStream),
            videoTitle = "{Ado} 0",
            uploaderName = "Ado",
        )

        val repo = SyncedVideoRepository(innerTube, extractor)
        val result = repo.resolveVideo("0", "Ado", "atv_track_id", targetDurationMs = 180_000L)

        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()?.videoId).isEqualTo("omv_real_id")
    }

    @Test
    fun syncedVideoRepository_attachesSponsorBlockIntroOffsetAndClockSyncHonorsIt() = runTest {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val json = if (url.contains("sponsor.ajay.app")) {
                    """[{"segment":[0.0,22.4],"category":"music_offtopic"}]"""
                } else {
                    "{}"
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(json.toResponseBody())
                    .build()
            }
            .build()

        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val extractor = mockk<YouTubeStreamExtractor>(relaxed = true)
        val mvStream = YouTubeVideoStream(
            videoId = "story_mv_1",
            url = "https://googlevideo.example/story_720.mp4",
            width = 1280,
            height = 720,
            bitrate = 1_800_000,
            durationMs = 222_400L,
        )
        coEvery { extractor.resolveVideoStreamBundle("story_mv_1") } returns SyncedVideoStreamBundle(
            videoId = "story_mv_1",
            defaultStream = mvStream,
            availableStreams = listOf(mvStream),
            videoTitle = "Story Music Video",
            uploaderName = "Artist Official",
        )

        val repo = SyncedVideoRepository(innerTube, extractor, mockHttp, context = null)
        val bundle = repo.resolveVideo("Story", "Artist", "story_mv_1", targetDurationMs = 200_000L).getOrThrow()

        assertThat(bundle.detectedIntroOffsetMs).isEqualTo(22_400L)
        assertThat(
            SyncedVideoClockSync.estimateIntroOffsetMs(
                audioDurationMs = 200_000L,
                videoDurationMs = 222_400L,
                manualOffsetMs = 0L,
                detectedIntroOffsetMs = bundle.detectedIntroOffsetMs,
            ),
        ).isEqualTo(22_400L)
        assertThat(
            SyncedVideoClockSync.estimateIntroOffsetMs(
                audioDurationMs = 200_000L,
                videoDurationMs = 222_400L,
                manualOffsetMs = -1_200L,
                detectedIntroOffsetMs = bundle.detectedIntroOffsetMs,
            ),
        ).isEqualTo(-1_200L)
    }

    @Test
    fun shortMotionAnalyzer_distinguishesStaticPhotoWithOverlayFromRealVideoMotion() {
        val cols = 6
        val rows = 6
        val n = cols * rows

        // 1. Static album cover photo
        val stillFrames = List(4) { FloatArray(n) { idx -> (idx % 7) * 0.1f } }
        assertThat(ShortMotionAnalyzer.evaluateLumaFrameGrid(stillFrames, cols, rows).verdict)
            .isEqualTo(ShortMotionVerdict.STATIC_IMAGE)

        // 2. Static photo with a tiny animated lyrics bar only in the bottom row (4 of 36 cells = 11%)
        val baseFrame = FloatArray(n) { 0.45f }
        val overlayFrames = (0 until 4).map { step ->
            baseFrame.copyOf().also { arr ->
                for (c in 0 until 4) {
                    arr[(rows - 1) * cols + c] = if (step % 2 == 0) 0.15f else 0.90f
                }
            }
        }
        assertThat(ShortMotionAnalyzer.evaluateLumaFrameGrid(overlayFrames, cols, rows).verdict)
            .isEqualTo(ShortMotionVerdict.STATIC_IMAGE)

        // 3. Real camera/video motion across scene blocks
        val realMotionFrames = (0 until 4).map { step ->
            FloatArray(n) { idx -> ((idx + step * 3) % 10) * 0.1f }
        }
        assertThat(ShortMotionAnalyzer.evaluateLumaFrameGrid(realMotionFrames, cols, rows).verdict)
            .isEqualTo(ShortMotionVerdict.REAL_MOTION)
    }

    @Test
    fun resolveShortCanvas_skipsStaticCoverShortAndSelectsRealMotionPortraitShort() = runTest {
        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val extractor = mockk<YouTubeStreamExtractor>(relaxed = true)

        coEvery { innerTube.searchShorts(any(), any()) } returns listOf(
            YouTubeMusicTrack(
                videoId = "fan_lockup_short",
                title = "{Ado} 0 Official Canvas #shorts",
                artist = "",
                durationSeconds = 15,
                isVerifiedArtistChannel = false,
                isShortForm = true,
            ),
            YouTubeMusicTrack(
                videoId = "static_short_id",
                title = "{Ado} 0 Official Canvas #shorts",
                artist = "Ado",
                durationSeconds = 15,
                isVerifiedArtistChannel = true,
                isShortForm = true,
            ),
            YouTubeMusicTrack(
                videoId = "moving_short_id",
                title = "【Ado】0 Visual Loop #shorts",
                artist = "Ado",
                durationSeconds = 14,
                isVerifiedArtistChannel = true,
                isShortForm = true,
            ),
        )

        val fanStream = YouTubeVideoStream(
            videoId = "fan_lockup_short",
            url = "https://googlevideo.example/fan_short.mp4",
            width = 1080,
            height = 1920,
            fps = 30,
            bitrate = 2_200_000,
            codec = "avc1.64002a",
            durationMs = 15_000L,
        )
        coEvery { extractor.resolveVideoStreamBundle("fan_lockup_short") } returns SyncedVideoStreamBundle(
            videoId = "fan_lockup_short",
            defaultStream = fanStream,
            availableStreams = listOf(fanStream),
            uploaderName = "Ado Fan Edits",
            isShortForm = true,
            isUploaderVerified = false,
        )

        // Ultra-low bitrate density on 1080x1920 exposes static album-cover Short
        val staticStream = YouTubeVideoStream(
            videoId = "static_short_id",
            url = "https://googlevideo.example/static_short.mp4",
            width = 1080,
            height = 1920,
            fps = 30,
            bitrate = 95_000,
            codec = "avc1.64002a",
            durationMs = 15_000L,
        )
        coEvery { extractor.resolveVideoStreamBundle("static_short_id") } returns SyncedVideoStreamBundle(
            videoId = "static_short_id",
            defaultStream = staticStream,
            availableStreams = listOf(staticStream),
            uploaderName = "Ado",
            isShortForm = true,
            isUploaderVerified = true,
        )

        // Healthy bitrate on 720x1280 indicates genuine moving visual Short
        val motionStream = YouTubeVideoStream(
            videoId = "moving_short_id",
            url = "https://googlevideo.example/moving_short.mp4",
            width = 720,
            height = 1280,
            fps = 30,
            bitrate = 1_450_000,
            codec = "avc1.4d401f",
            durationMs = 14_000L,
        )
        coEvery { extractor.resolveVideoStreamBundle("moving_short_id") } returns SyncedVideoStreamBundle(
            videoId = "moving_short_id",
            defaultStream = motionStream,
            availableStreams = listOf(motionStream),
            uploaderName = "Ado",
            isShortForm = true,
            isUploaderVerified = true,
        )

        val repo = SyncedVideoRepository(innerTube, extractor)
        val offlineClient = OkHttpClient.Builder()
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
        val mockNetwork = mockk<NetworkMonitor> { every { isOnCellular() } returns false }
        val canvasRepo = CanvasRepository(offlineClient, mockNetwork, repo)

        val artwork = canvasRepo.canvasFor(
            track = PlayableTrack(
                title = "0",
                artist = "Ado",
                videoId = "atv_ado_0_id",
                playbackUrl = "https://music.youtube.com/watch?v=atv_ado_0_id",
            ),
            preferSpotify = true,
        )

        assertThat(artwork).isNotNull()
        assertThat(artwork?.source).isEqualTo(CanvasSource.YOUTUBE_SHORTS)
        assertThat(artwork?.tallUrl).isEqualTo("https://googlevideo.example/moving_short.mp4")
        assertThat(artwork?.clipStartMs).isEqualTo(0L)
        assertThat(artwork?.clipEndMs).isEqualTo(14_000L)
    }

    @Test
    fun isOfficialAccountForArtist_strictlyBlocksFanAndUnverifiedChannels() {
        assertThat(
            VideoTitleMatcher.isOfficialAccountForArtist(
                channelName = "Ado",
                channelId = "UC_real_ado",
                isVerifiedChannel = true,
                expectedArtist = "Ado",
            ),
        ).isTrue()

        assertThat(
            VideoTitleMatcher.isOfficialAccountForArtist(
                channelName = "Universal Music Japan",
                channelId = "UC_umg",
                isVerifiedChannel = true,
                expectedArtist = "Ado",
            ),
        ).isTrue()

        assertThat(
            VideoTitleMatcher.isOfficialAccountForArtist(
                channelName = "Random Uploader",
                channelId = "UC_exact_artist",
                isVerifiedChannel = false,
                expectedArtist = "Ado",
                expectedArtistChannelId = "UC_exact_artist",
            ),
        ).isTrue()

        // Unverified channel even with exact name MUST be blocked unless channelId matches
        assertThat(
            VideoTitleMatcher.isOfficialAccountForArtist(
                channelName = "Ado",
                channelId = "UC_fake_clone",
                isVerifiedChannel = false,
                expectedArtist = "Ado",
            ),
        ).isFalse()

        // Fan / edits / clips / archive channels even if verified MUST be blocked
        assertThat(
            VideoTitleMatcher.isOfficialAccountForArtist(
                channelName = "Ado Fan Edits",
                channelId = "UC_fan",
                isVerifiedChannel = true,
                expectedArtist = "Ado",
            ),
        ).isFalse()
    }

    @Test
    fun resolveShortCanvas_returnsNullWhenOnlyFanOrUnverifiedChannelsExist() = runTest {
        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val extractor = mockk<YouTubeStreamExtractor>(relaxed = true)

        coEvery { innerTube.searchShorts(any(), any()) } returns listOf(
            YouTubeMusicTrack(
                videoId = "fan_named_short",
                title = "{Ado} 0 Official Canvas #shorts",
                artist = "Ado Edits",
                durationSeconds = 12,
                isVerifiedArtistChannel = true,
                isShortForm = true,
            ),
            YouTubeMusicTrack(
                videoId = "unverified_clone_short",
                title = "【Ado】0 #shorts",
                artist = "Ado",
                durationSeconds = 12,
                isVerifiedArtistChannel = false,
                isShortForm = true,
            ),
        )

        val repo = SyncedVideoRepository(innerTube, extractor)
        val result = repo.resolveShortCanvas(trackTitle = "0", trackArtist = "Ado")
        assertThat(result).isNull()
    }

    @Test
    fun nineLanaBilingualBraveTheUnknown_picksVerifiedOfficialMvOverFanArtAndVietsub() = runTest {
        val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
        val extractor = mockk<YouTubeStreamExtractor>(relaxed = true)

        coEvery { innerTube.searchVideos(any(), any()) } returns listOf(
            YouTubeMusicTrack(
                videoId = "SSykTKp_kpg",
                title = "(Romaji/Vietsub) 9Lana - Ashiato(足跡) - Brave the unknown",
                artist = "TWD Team Vietsub Music",
                durationSeconds = 255,
                isVerifiedArtistChannel = false,
            ),
            YouTubeMusicTrack(
                videoId = "fan_art_123",
                title = "【手描き / Fan Art】足跡 - Brave the unknown / 9Lana",
                artist = "AnimeFanEdits",
                durationSeconds = 254,
                isVerifiedArtistChannel = false,
            ),
            YouTubeMusicTrack(
                videoId = "5UAeVyBuxnA",
                title = "【MV】Ashiato - Brave the unknown - / 9Lana",
                artist = "9Lana",
                durationSeconds = 254,
                isVerifiedArtistChannel = true,
            ),
        )
        val officialStream = YouTubeVideoStream(
            videoId = "5UAeVyBuxnA",
            url = "https://googlevideo.example/9lana_5UAeVyBuxnA.mp4",
            width = 1920,
            height = 1080,
            bitrate = 2_400_000,
            codec = "avc1.640028",
            durationMs = 254_000L,
        )
        coEvery { extractor.resolveVideoStreamBundle("5UAeVyBuxnA") } returns SyncedVideoStreamBundle(
            videoId = "5UAeVyBuxnA",
            defaultStream = officialStream,
            availableStreams = listOf(officialStream),
            videoTitle = "【MV】Ashiato - Brave the unknown - / 9Lana",
            uploaderName = "9Lana",
            isUploaderVerified = true,
        )

        val repo = SyncedVideoRepository(innerTube, extractor)
        val result = repo.resolveVideo(
            trackTitle = "足跡 - Brave the unknown - - Ashiato - Brave the unknown -",
            trackArtist = "9Lana",
            videoId = null,
            targetDurationMs = 254_000L,
        )
        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()?.videoId).isEqualTo("5UAeVyBuxnA")
    }

    @Test
    fun canvasRepository_rejectsUnofficialFanMvFallbackWhenChannelIsUnverified() = runTest {
        val offlineClient = OkHttpClient.Builder()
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
        val mockNetwork = mockk<NetworkMonitor> { every { isOnCellular() } returns false }
        val mockVideoRepo = mockk<SyncedVideoRepository>()
        val fanStream = YouTubeVideoStream(
            videoId = "fan_mv_xyz",
            url = "https://googlevideo.example/fan_art.mp4",
            width = 1280,
            height = 720,
            codec = "avc1.4d401f",
            durationMs = 254_000L,
        )
        coEvery { mockVideoRepo.resolveShortCanvas(any(), any(), any(), any(), any()) } returns null
        coEvery { mockVideoRepo.resolveVideo(any(), any(), any(), any(), any()) } returns Result.success(
            SyncedVideoStreamBundle(
                videoId = "fan_mv_xyz",
                defaultStream = fanStream,
                availableStreams = listOf(fanStream),
                videoTitle = "9Lana - Brave the unknown",
                uploaderName = "Fan Animator",
                isUploaderVerified = false,
                isOfficialMusicVideo = false,
            ),
        )

        val canvasRepo = CanvasRepository(offlineClient, mockNetwork, mockVideoRepo)
        val result = canvasRepo.canvasFor(
            track = PlayableTrack(
                title = "Brave the unknown",
                artist = "9Lana",
                videoId = "track_1234567",
            ),
            preferSpotify = true,
        )
        assertThat(result).isNull()
    }

    @Test
    fun canvasArtwork_matchesCurlyAndJapaneseBracketTitlesForShortTitleSongs() {
        val canvas = CanvasArtwork(
            url = "https://example.com/0.mp4",
            title = "{Ado} 0",
            artist = "Ado",
            source = CanvasSource.COMMUNITY,
        )
        assertThat(canvas.matches(wantTitle = "0", wantArtist = "Ado", wantAlbum = null)).isTrue()
        assertThat(canvas.matches(wantTitle = "Episode X", wantArtist = "Ado", wantAlbum = null)).isFalse()
    }
}
