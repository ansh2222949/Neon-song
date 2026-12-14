package com.neonsong.app.playback.cast

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.music.SyncedVideoStreamBundle
import com.neonsong.app.data.music.YouTubeVideoStream
import com.neonsong.app.data.watch.WatchAudioStream
import com.neonsong.app.data.watch.WatchAudioTrackKind
import com.neonsong.app.data.watch.WatchPlaybackSelection
import com.neonsong.app.data.watch.WatchStreamBundle
import com.neonsong.app.data.watch.WatchVideoStream
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.playback.UsbDacMonitor
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class CastSyncAndStreamSelectionTest {

    private val playerJob = kotlinx.coroutines.SupervisorJob()

    @org.junit.After
    fun stopPlayer() {
        playerJob.cancel()
    }

    private fun createTestMusicPlayer(): MusicPlayer {
        val context = RuntimeEnvironment.getApplication()
        return MusicPlayer(
            context = context,
            innerTube = mockk(relaxed = true),
            losslessMusicApi = mockk(relaxed = true),
            moduleDrmFactory = mockk(relaxed = true),
            moduleManager = mockk(relaxed = true),
            offlineLicense = mockk(relaxed = true),
            segBridge = mockk(relaxed = true),
            settingsPreferences = mockk(relaxed = true),
            equalizerPreferences = mockk(relaxed = true),
            discoverRepository = mockk<com.neonsong.app.data.discover.DiscoverRepository>(relaxed = true).apply {
                io.mockk.every { feed } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
            },
            nativeAudioEngine = dagger.Lazy { mockk(relaxed = true) },
            audioEffectsEngine = mockk(relaxed = true),
            applicationScope = CoroutineScope(playerJob + Dispatchers.Unconfined),
            downloadedTrackDao = dagger.Lazy { mockk(relaxed = true) },
            usbDacMonitor = mockk<UsbDacMonitor>(relaxed = true).apply {
                every { state } returns MutableStateFlow(UsbDacMonitor.State())
            },
            exclusiveUsbOutput = mockk(relaxed = true),
            songPlayStatsRepository = dagger.Lazy { mockk(relaxed = true) },
            nativeAutoMixEngine = dagger.Lazy { mockk(relaxed = true) },
            autoDJController = dagger.Lazy { mockk(relaxed = true) },
            autoEqController = mockk(relaxed = true),
            networkMonitor = mockk(relaxed = true),
            loudnessPrefs = mockk(relaxed = true),
            neonAudioGatewayClient = mockk(relaxed = true),
        )
    }

    @Test
    fun musicPlayer_castPlayhead_extrapolatesSmoothlyWithoutResettingToZero() {
        val player = createTestMusicPlayer()
        val track = PlayableTrack(title = "Sync Song", artist = "Tester", videoId = "abc123", durationMs = 200_000L)

        // Regression test: previously prepareForCast() stopped/cleared ExoPlayer (making
        // playerDelegate.isInitialized() == true && STATE_IDLE), causing advancePlayhead() to
        // overwrite Cast progress with 0L on every ticker tick.
        player.seedCastStateForTesting(
            deviceName = "Living Room TV",
            track = track,
            isPlaying = true,
            isBuffering = false,
            positionMs = 45_000L,
            durationMs = 200_000L,
            speed = 1.5f,
            nowElapsedMs = 1_000L,
        )

        // Advance wall clock by 2,000ms at 1.5x -> +3,000ms = 48,000ms
        val advanced = player.advancePlayheadForTesting(playing = true, nowElapsedMs = 3_000L)
        assertThat(advanced).isEqualTo(48_000L)

        // Buffering or pausing freezes clock safely instead of running ahead
        player.castBuffering(playing = true, nowElapsedMs = 3_000L)
        val whileBuffering = player.advancePlayheadForTesting(playing = true, nowElapsedMs = 4_000L)
        assertThat(whileBuffering).isEqualTo(48_000L)
    }

    @Test
    fun formatMusicAudioQualityBadge_formatsHiResFlacAndDolbyAtmos() {
        val flacState = MusicPlayerState(
            isLossless = true,
            audioCodec = "flac",
            bitDepth = 24,
            samplingRateKHz = 96.0,
        )
        assertThat(CastMediaHelpers.formatMusicAudioQualityBadge(flacState))
            .isEqualTo("24-bit • 96 kHz • FLAC Hi-Res")

        val atmosState = MusicPlayerState(
            audioCodec = "ec-3 atmos",
            bitrateKbps = 768,
        )
        assertThat(CastMediaHelpers.formatMusicAudioQualityBadge(atmosState))
            .isEqualTo("DOLBY ATMOS • 768 kbps")
    }

    @Test
    fun selectCastWatchMediaForChromecast_prefersMuxedMp4OverVideoOnlyDash() {
        val dash1080 = WatchVideoStream(
            url = "https://cdn.example/video-1080-only",
            height = 1080,
            fps = 60,
            bitrate = 4_500_000,
            mimeType = "video/mp4",
            codecs = "avc1.64002a",
            isVideoOnly = true,
        )
        val muxed720 = WatchVideoStream(
            url = "https://cdn.example/muxed-720",
            height = 720,
            fps = 30,
            bitrate = 1_800_000,
            mimeType = "video/mp4",
            codecs = "avc1.64001f",
            isVideoOnly = false,
        )
        val aacAudio = WatchAudioStream(
            url = "https://cdn.example/audio-aac",
            mimeType = "audio/mp4",
            bitrate = 128_000,
            isOpus = false,
            trackKind = WatchAudioTrackKind.ORIGINAL,
        )
        val bundle = WatchStreamBundle(
            videoId = "watch1",
            title = "Test Watch",
            channelName = "Channel",
            videoStreams = listOf(dash1080, muxed720),
            audioStreams = listOf(aacAudio),
        )

        val chromecastChoice = CastMediaHelpers.selectCastWatchMediaForChromecast(bundle)
        assertThat(chromecastChoice).isNotNull()
        assertThat(chromecastChoice!!.primaryUrl).isEqualTo(muxed720.url)
        assertThat(chromecastChoice.isVideo).isTrue()
        assertThat(chromecastChoice.qualityBadge).contains("720p")

        // Meanwhile TV Web Display can pair the 1080p60 stream + AAC audio cleanly
        val tvChoice = CastMediaHelpers.selectCastWatchMediaForTvWeb(
            bundle = bundle,
            selection = WatchPlaybackSelection(videoStream = dash1080, audioStream = aacAudio),
        )
        assertThat(tvChoice.videoStream?.url).isEqualTo(dash1080.url)
        assertThat(tvChoice.pairedAudioStream?.url).isEqualTo(aacAudio.url)
        assertThat(tvChoice.qualityBadge).contains("1080p60")
    }

    @Test
    fun upgradeArtworkUrl_upgradesLowResThumbnails() {
        assertThat(
            CastMediaHelpers.upgradeArtworkUrl("https://lh3.googleusercontent.com/abc=w60-h60-l90-rj"),
        ).isEqualTo("https://lh3.googleusercontent.com/abc=w1200-h1200-l90-rj")

        assertThat(
            CastMediaHelpers.upgradeArtworkUrl("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"),
        ).isEqualTo("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg")
    }

    @Test
    fun selectCastMusicVideoForChromecast_picksMuxedAudioVideoNeverSilentVideoOnly() {
        val silent1080 = YouTubeVideoStream(
            videoId = "mv1",
            url = "https://cdn.example/mv-1080-silent",
            height = 1080,
            mimeType = "video/mp4",
            codec = "avc1.640028",
            hasAudio = false,
        )
        val muxed720 = YouTubeVideoStream(
            videoId = "mv1",
            url = "https://cdn.example/mv-720-muxed",
            height = 720,
            mimeType = "video/mp4",
            codec = "avc1.64001f",
            hasAudio = true,
        )
        val bundleWithMuxed = SyncedVideoStreamBundle(
            videoId = "mv1",
            defaultStream = silent1080,
            availableStreams = listOf(silent1080),
            muxedCastStreams = listOf(muxed720),
        )

        val chosen = CastMediaHelpers.selectCastMusicVideoForChromecast(bundleWithMuxed, MusicPlayerState())
        assertThat(chosen).isNotNull()
        assertThat(chosen!!.primaryUrl).isEqualTo(muxed720.url)
        assertThat(chosen.qualityBadge).contains("Audio+Video")

        // When no muxed streams or HLS exist at all, never send silent videoOnly to Chromecast
        val bundleSilentOnly = SyncedVideoStreamBundle(
            videoId = "mv2",
            defaultStream = silent1080,
            availableStreams = listOf(silent1080),
            muxedCastStreams = emptyList(),
            hlsUrl = null,
        )
        assertThat(CastMediaHelpers.selectCastMusicVideoForChromecast(bundleSilentOnly, MusicPlayerState())).isNull()

        // Ranked candidates keep preferred H.264 muxed first, alternate muxed second, and HLS fallback last
        val muxed360 = YouTubeVideoStream(
            videoId = "mv1",
            url = "https://cdn.example/mv-360-muxed",
            height = 360,
            mimeType = "video/mp4",
            codec = "avc1.42001e",
            hasAudio = true,
        )
        val multiCandidateBundle = SyncedVideoStreamBundle(
            videoId = "mv1",
            defaultStream = silent1080,
            availableStreams = listOf(silent1080),
            muxedCastStreams = listOf(muxed360, muxed720),
            hlsUrl = "https://cdn.example/master.m3u8",
        )
        val candidates = CastMediaHelpers.selectCastMusicVideoCandidatesForChromecast(multiCandidateBundle, MusicPlayerState())
        assertThat(candidates.map { it.primaryUrl }).containsExactly(
            muxed720.url,
            muxed360.url,
            "https://cdn.example/master.m3u8",
        ).inOrder()
    }

    @Test
    fun castStreamServer_selectPreferredLanIpv4_prefersWifiAndHotspotOverUsbTetherAndCellular() {
        val hotspotVsUsb = listOf(
            CastStreamServer.InterfaceIpCandidate("rmnet_data7", "192.0.0.8", isSiteLocal = false),
            CastStreamServer.InterfaceIpCandidate("tun0", "10.0.0.2", isSiteLocal = true),
            CastStreamServer.InterfaceIpCandidate("rndis0", "10.166.70.225", isEthernetTransport = true, isSiteLocal = true),
            CastStreamServer.InterfaceIpCandidate("swlan0", "10.181.0.209", isSiteLocal = true),
        )
        assertThat(CastStreamServer.selectPreferredLanIpv4(hotspotVsUsb)).isEqualTo("10.181.0.209")

        val wifiVsHotspotAndUsb = hotspotVsUsb + CastStreamServer.InterfaceIpCandidate(
            interfaceName = "wlan0",
            ipAddress = "192.168.1.44",
            isWifiTransport = true,
            isSiteLocal = true,
        )
        assertThat(CastStreamServer.selectPreferredLanIpv4(wifiVsHotspotAndUsb)).isEqualTo("192.168.1.44")

        val onlyCellularAndVpn = listOf(
            CastStreamServer.InterfaceIpCandidate("rmnet_data7", "192.0.0.8", isSiteLocal = false),
            CastStreamServer.InterfaceIpCandidate("tun0", "10.0.0.2", isSiteLocal = true),
            CastStreamServer.InterfaceIpCandidate("dummy0", "192.168.99.1", isSiteLocal = true),
        )
        assertThat(CastStreamServer.selectPreferredLanIpv4(onlyCellularAndVpn)).isNull()
    }
}
