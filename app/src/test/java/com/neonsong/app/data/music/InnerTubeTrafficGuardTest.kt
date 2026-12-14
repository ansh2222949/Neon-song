package com.neonsong.app.data.music

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.watch.WatchInnerTubeXBridge
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class InnerTubeTrafficGuardTest {

    @Test
    fun rateLimitPropagatesCooldownAndLowPriorityRecoveryBuffer() {
        var clockMs = 1_000_000L
        val bridge = mockk<WatchInnerTubeXBridge>(relaxed = true)
        val guard = InnerTubeTrafficGuard(
            appContext = null,
            watchBridge = bridge,
            nowMs = { clockMs },
            registerNetworkCallback = false,
        )

        guard.updateMusicVisitorData("music_vd_1")
        guard.updateWebVisitorData("web_vd_1")
        assertThat(guard.isRateLimited()).isFalse()
        assertThat(guard.shouldAllowLowPriorityWork()).isTrue()

        // Trigger standard 3-minute cooldown
        guard.recordRateLimit("YouTubeWatchRepository", "HTTP 429", durationMs = 180_000L)

        assertThat(guard.isRateLimited()).isTrue()
        assertThat(guard.shouldAllowLowPriorityWork()).isFalse()
        assertThat(guard.getMusicVisitorData()).isNull()
        assertThat(guard.getWebVisitorData()).isNull()
        verify(exactly = 1) { bridge.invalidateSession() }

        // After 3 minutes + 1ms: cooldown is lifted for foreground playback,
        // but low-priority work remains paused during the 5-minute P2 recovery buffer.
        clockMs += 180_001L
        assertThat(guard.isRateLimited()).isFalse()
        assertThat(guard.shouldAllowLowPriorityWork()).isFalse()

        // Just before 5-minute P2 buffer finishes -> still paused
        clockMs += 300_000L - 10L
        assertThat(guard.shouldAllowLowPriorityWork()).isFalse()

        // After cooldown + 5-minute P2 buffer -> low-priority work resumes
        clockMs += 10L
        assertThat(guard.shouldAllowLowPriorityWork()).isTrue()
    }

    @Test
    fun musicAndWebVisitorDataSlotsRemainStrictlyIsolated() {
        val guard = InnerTubeTrafficGuard.createForTest()

        guard.updateMusicVisitorData("CgtMusicToken123")
        assertThat(guard.getMusicVisitorData()).isEqualTo("CgtMusicToken123")
        assertThat(guard.getWebVisitorData()).isNull()

        guard.updateWebVisitorData("CgtWebToken456")
        assertThat(guard.getWebVisitorData()).isEqualTo("CgtWebToken456")
        assertThat(guard.getMusicVisitorData()).isEqualTo("CgtMusicToken123")

        // Blank updates do not clobber valid visitor tokens
        guard.updateMusicVisitorData("  ")
        guard.updateWebVisitorData("")
        assertThat(guard.getMusicVisitorData()).isEqualTo("CgtMusicToken123")
        assertThat(guard.getWebVisitorData()).isEqualTo("CgtWebToken456")
    }

    @Test
    fun onNetworkChangedResetsCooldownVisitorDataBridgeAndListeners() {
        var clockMs = 5_000_000L
        val bridge = mockk<WatchInnerTubeXBridge>(relaxed = true)
        val guard = InnerTubeTrafficGuard(
            appContext = null,
            watchBridge = bridge,
            nowMs = { clockMs },
            registerNetworkCallback = false,
        )
        var listenerCalls = 0
        guard.addSessionResetListener { listenerCalls++ }

        guard.recordRateLimit("InnerTubeMusicApi", "HTTP 429")
        guard.updateMusicVisitorData("stale_music_vd")
        guard.updateWebVisitorData("stale_web_vd")

        assertThat(guard.isRateLimited()).isTrue()
        assertThat(guard.shouldAllowLowPriorityWork()).isFalse()

        guard.onNetworkChanged("wifi -> cellular")

        assertThat(guard.isRateLimited()).isFalse()
        assertThat(guard.shouldAllowLowPriorityWork()).isTrue()
        assertThat(guard.getMusicVisitorData()).isNull()
        assertThat(guard.getWebVisitorData()).isNull()
        assertThat(listenerCalls).isEqualTo(1)
        verify(exactly = 2) { bridge.invalidateSession() }
    }

    @Test
    fun newPipeVisitorIdCacheReusesPerClientAndClearsOnNetworkChange() {
        NewPipeVisitorIdCache.clear()
        val url = "https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false"
        val body = """{"context":{"client":{"clientName":"WEB"}}}""".toByteArray()
        val otherClientBody = """{"context":{"client":{"clientName":"ANDROID"}}}""".toByteArray()

        assertThat(NewPipeVisitorIdCache.getIfPresent(url, "POST", body, nowMs = 1_000L)).isNull()

        NewPipeVisitorIdCache.putIfValid(
            url = url,
            method = "POST",
            data = body,
            code = 200,
            headers = emptyMap(),
            body = """{"responseContext":{"visitorData":"CgTest123"}}""",
            latestUrl = url,
            nowMs = 1_000L,
        )

        val hit = NewPipeVisitorIdCache.getIfPresent(url, "POST", body, nowMs = 2_000L)
        assertThat(hit).isNotNull()
        assertThat(hit?.body).contains("CgTest123")
        assertThat(NewPipeVisitorIdCache.getIfPresent(url, "POST", otherClientBody, nowMs = 2_000L)).isNull()

        val guard = InnerTubeTrafficGuard.createForTest()
        guard.onNetworkChanged("wifi -> cellular")
        assertThat(NewPipeVisitorIdCache.getIfPresent(url, "POST", body, nowMs = 2_000L)).isNull()
    }
}
