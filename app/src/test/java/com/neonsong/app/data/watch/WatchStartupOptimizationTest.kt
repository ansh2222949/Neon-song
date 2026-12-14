package com.neonsong.app.data.watch

import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.music.potoken.BotGuardTokenGenerator
import com.neonsong.app.ui.watch.WatchPlaybackEngine
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

@OptIn(UnstableApi::class)
class WatchStartupOptimizationTest {

    @Test
    fun `BotGuard HTTP client enforces tight 2s timeout`() {
        assertThat(BotGuardTokenGenerator.BOTGUARD_HTTP_TIMEOUT_MS).isEqualTo(2_000L)
        assertThat(BotGuardTokenGenerator.httpClient.callTimeoutMillis).isEqualTo(2_000)
        assertThat(BotGuardTokenGenerator.httpClient.connectTimeoutMillis).isEqualTo(2_000)
        assertThat(BotGuardTokenGenerator.httpClient.readTimeoutMillis).isEqualTo(2_000)
    }

    @Test
    fun `WatchClientCooldownTracker skips failing 403 clients for 10 min and resets on network change`() {
        val now = AtomicLong(1_000_000L)
        val tracker = WatchClientCooldownTracker(nowMs = { now.get() })

        val allClients = listOf("ANDROID_VR", "TVHTML5", "WEB")
        assertThat(tracker.partitionActive(allClients, emptySet()) { it }.first)
            .containsExactly("ANDROID_VR", "TVHTML5", "WEB")
            .inOrder()

        tracker.recordFailure("ANDROID_VR")
        assertThat(tracker.isBlocked("ANDROID_VR")).isTrue()
        val (healthy, cooled) = tracker.partitionActive(allClients, emptySet()) { it }
        assertThat(healthy).containsExactly("TVHTML5", "WEB").inOrder()
        assertThat(cooled).containsExactly("ANDROID_VR")

        // Still cooled at 9m59s
        now.addAndGet(WatchClientCooldownTracker.DEFAULT_COOLDOWN_MS - 1_000L)
        assertThat(tracker.isBlocked("ANDROID_VR")).isTrue()

        // Network switch resets cooldown immediately
        tracker.reset()
        assertThat(tracker.isBlocked("ANDROID_VR")).isFalse()
    }

    @Test
    fun `WatchStreamCache requests small 512 KiB initial chunk at offset 0 and 2 MiB afterward`() {
        assertThat(WatchStreamCache.chunkLengthForPosition(0L)).isEqualTo(512L * 1024L)
        assertThat(WatchStreamCache.chunkLengthForPosition(512L * 1024L)).isEqualTo(2L * 1024L * 1024L)
    }

    @Test
    fun `WatchPlaybackEngine builds fast-start 600ms LoadControl thresholds`() {
        val loadControl = WatchPlaybackEngine.buildWatchLoadControl()
        assertThat(WatchPlaybackEngine.WATCH_MIN_BUFFER_MS).isEqualTo(15_000)
        assertThat(WatchPlaybackEngine.WATCH_MAX_BUFFER_MS).isEqualTo(45_000)
        assertThat(WatchPlaybackEngine.WATCH_BUFFER_FOR_PLAYBACK_MS).isEqualTo(600)
        assertThat(WatchPlaybackEngine.WATCH_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS).isEqualTo(1_500)

        // Verify LoadControl accepts playback start at 600ms buffered (600_000 us) and rebuffer at 1500ms.
        val timeline = androidx.media3.exoplayer.source.SinglePeriodTimeline(
            180_000_000L, true, false, false, null, androidx.media3.common.MediaItem.EMPTY,
        )
        val periodId = androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(timeline.getUidOfPeriod(0))
        val playerId = androidx.media3.exoplayer.analytics.PlayerId.UNSET
        loadControl.onPrepared(playerId)
        fun ready(bufferedUs: Long, rebuffering: Boolean) = loadControl.shouldStartPlayback(
            androidx.media3.exoplayer.LoadControl.Parameters(
                playerId, timeline, periodId,
                0L, bufferedUs, 1.0f, true, rebuffering,
                androidx.media3.common.C.TIME_UNSET, androidx.media3.common.C.TIME_UNSET,
            ),
        )
        assertThat(ready(550_000L, false)).isFalse()
        assertThat(ready(600_000L, false)).isTrue()
        assertThat(ready(1_450_000L, true)).isFalse()
        assertThat(ready(1_500_000L, true)).isTrue()
        loadControl.onReleased(playerId)
    }

    @Test
    fun `cellular auto quality avoids oversized 1440p and high-bitrate streams while honoring manual override`() {
        val audio = WatchAudioStream(url = "https://a/m4a", mimeType = "audio/mp4", bitrate = 128_000, isOpus = false)

        val oversizedOnlyBundle = WatchStreamBundle(
            videoId = "v1",
            title = "4K Test",
            channelName = "Test",
            durationMs = 60_000L,
            videoStreams = listOf(
                WatchVideoStream("https://v/2160", height = 2160, fps = 60, bitrate = 15_000_000, codecs = "vp09", mimeType = "video/webm", isVideoOnly = true),
                WatchVideoStream("https://v/1440", height = 1440, fps = 60, bitrate = 9_000_000, codecs = "vp09", mimeType = "video/webm", isVideoOnly = true),
                WatchVideoStream("https://v/1080", height = 1080, fps = 30, bitrate = 3_000_000, codecs = "avc1", mimeType = "video/mp4", isVideoOnly = true),
            ),
            audioStreams = listOf(audio),
        )
        val cellularOversizedAuto = WatchPlaybackSourceSelector.selectStreamsForQuality(
            bundle = oversizedOnlyBundle,
            preferredHeight = null,
            preferMeteredAutoCap = true,
        )
        assertThat(cellularOversizedAuto.videoStream?.height).isEqualTo(1080)

        val mixedBundle = oversizedOnlyBundle.copy(
            videoStreams = oversizedOnlyBundle.videoStreams + listOf(
                WatchVideoStream("https://v/720hi", height = 720, fps = 60, bitrate = 4_200_000, codecs = "avc1", mimeType = "video/mp4", isVideoOnly = true),
                WatchVideoStream("https://v/480fast", height = 480, fps = 30, bitrate = 850_000, codecs = "avc1", mimeType = "video/mp4", isVideoOnly = true),
            ),
        )
        val cellularMixedAuto = WatchPlaybackSourceSelector.selectStreamsForQuality(
            bundle = mixedBundle,
            preferredHeight = null,
            preferMeteredAutoCap = true,
        )
        assertThat(cellularMixedAuto.videoStream?.height).isEqualTo(480)
        assertThat(cellularMixedAuto.videoStream?.bitrate).isEqualTo(850_000)

        // Manual override still selects 2160p on cellular.
        val manualOverride = WatchPlaybackSourceSelector.selectStreamsForQuality(
            bundle = mixedBundle,
            preferredHeight = 2160,
            preferMeteredAutoCap = true,
        )
        assertThat(manualOverride.videoStream?.height).isEqualTo(2160)
    }

    @Test
    fun `rolling lookahead computes Wi-Fi vs cellular byte horizons and tracks contiguous VBR disk frontiers`() {
        val mib = 1024L * 1024L
        val kib = 1024L
        assertThat(WatchStreamCache.computeLookaheadHorizonBytes(bitrateBps = 2_000_000, metered = false, isAudio = false))
            .isEqualTo(7_000_000L) // 250 KB/s * 28s clamped inside [4 MiB, 14 MiB]
        assertThat(WatchStreamCache.computeLookaheadHorizonBytes(bitrateBps = 8_000_000, metered = false, isAudio = false))
            .isEqualTo(14L * mib)
        assertThat(WatchStreamCache.computeLookaheadHorizonBytes(bitrateBps = 4_000_000, metered = true, isAudio = false))
            .isEqualTo(6L * mib)
        assertThat(WatchStreamCache.computeLookaheadHorizonBytes(bitrateBps = 128_000, metered = false, isAudio = true))
            .isEqualTo(1_536L * kib)
        assertThat(WatchStreamCache.computeLookaheadHorizonBytes(bitrateBps = 128_000, metered = true, isAudio = true))
            .isEqualTo(768L * kib)

        val horizon = 8L * mib
        // Contiguous cached span extends ahead of approxPlayByte -> advance start past frontier
        assertThat(
            WatchStreamCache.estimateLookaheadStartOffset(
                spans = listOf(0L to (26L * mib)),
                approxPlayByte = 20L * mib,
                horizonBytes = horizon,
            ),
        ).isEqualTo(26L * mib)

        // Disk cache already satisfies >= horizon ahead -> skip network pass (-1L)
        assertThat(
            WatchStreamCache.estimateLookaheadStartOffset(
                spans = listOf(0L to (29L * mib)),
                approxPlayByte = 20L * mib,
                horizonBytes = horizon,
            ),
        ).isEqualTo(-1L)

        // Sparse seek hole without local span -> align down to 512 KiB boundary
        assertThat(
            WatchStreamCache.estimateLookaheadStartOffset(
                spans = listOf(0L to (4L * mib)),
                approxPlayByte = (45L * mib) + 300L * kib,
                horizonBytes = horizon,
            ),
        ).isEqualTo(45L * mib)
    }

    @Test
    fun `stall stepdown moves 720p60 to 720p30 first and then cleanly descends without jumping to 144p`() {
        val stream720p60 = WatchVideoStream("https://v/720p60", height = 720, fps = 60, bitrate = 4_000_000, codecs = "vp09", mimeType = "video/webm", isVideoOnly = true)
        val stream720p30 = WatchVideoStream("https://v/720p30", height = 720, fps = 30, bitrate = 2_000_000, codecs = "vp09", mimeType = "video/webm", isVideoOnly = true)
        val stream480p30 = WatchVideoStream("https://v/480p30", height = 480, fps = 30, bitrate = 900_000, codecs = "avc1", mimeType = "video/mp4", isVideoOnly = true)
        val stream144p30 = WatchVideoStream("https://v/144p30", height = 144, fps = 30, bitrate = 120_000, codecs = "avc1", mimeType = "video/mp4", isVideoOnly = true)
        val all = listOf(stream720p60, stream720p30, stream480p30, stream144p30)

        val step1 = WatchPlaybackEngine.selectStallStepdownVideo(
            currentVideo = stream720p60,
            candidates = all,
            hasAudioStreams = true,
            excludedUrls = setOf(stream720p60.url),
        )
        assertThat(step1).isEqualTo(stream720p30)

        val step2 = WatchPlaybackEngine.selectStallStepdownVideo(
            currentVideo = stream720p30,
            candidates = all,
            hasAudioStreams = true,
            excludedUrls = setOf(stream720p60.url, stream720p30.url),
        )
        assertThat(step2).isEqualTo(stream480p30)
    }
}
