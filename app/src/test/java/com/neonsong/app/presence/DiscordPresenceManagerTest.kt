package com.neonsong.app.presence

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscordPresenceManagerTest {

    @Test
    fun steadyPlaybackTicksStayOffTheWireUntilIntervalOrSeek() {
        assertFalse(
            DiscordPresenceManager.shouldPushSameSignature(
                sameTrackAndPlaying = true,
                isPlaying = true,
                positionMs = 65_000L,
                lastPushedPosMs = 60_000L,
                lastPushedWallMs = 1_000L,
                lastPushedPlaying = true,
                lastPushedSpeed = 1.0f,
                lastPushMs = 1_000L,
                nowMs = 6_000L,
            ),
        )
    }

    @Test
    fun userSeekDuringPlaybackTriggersSyncAfterDebounceGap() {
        // Seek of +30s while only 200ms elapsed: debounced until 400ms gap elapses.
        assertFalse(
            DiscordPresenceManager.shouldPushSameSignature(
                sameTrackAndPlaying = true,
                isPlaying = true,
                positionMs = 90_200L,
                lastPushedPosMs = 60_000L,
                lastPushedWallMs = 1_000L,
                lastPushedPlaying = true,
                lastPushedSpeed = 1.0f,
                lastPushMs = 1_000L,
                nowMs = 1_200L,
            ),
        )
        // Once >= 400ms since last push, the seek pushes immediately.
        assertTrue(
            DiscordPresenceManager.shouldPushSameSignature(
                sameTrackAndPlaying = true,
                isPlaying = true,
                positionMs = 90_500L,
                lastPushedPosMs = 60_000L,
                lastPushedWallMs = 1_000L,
                lastPushedPlaying = true,
                lastPushedSpeed = 1.0f,
                lastPushMs = 1_000L,
                nowMs = 1_500L,
            ),
        )
    }

    @Test
    fun nonUnitSpeedDoesNotSpamBeforeIntervalButResyncsOnHeartbeat() {
        // Playing at 2.0x for 5s: position is 70s vs 60s + 10s expected = 0 drift on song clock.
        assertFalse(
            DiscordPresenceManager.shouldPushSameSignature(
                sameTrackAndPlaying = true,
                isPlaying = true,
                positionMs = 70_000L,
                lastPushedPosMs = 60_000L,
                lastPushedWallMs = 1_000L,
                lastPushedPlaying = true,
                lastPushedSpeed = 2.0f,
                lastPushMs = 1_000L,
                nowMs = 6_000L,
            ),
        )
        // After the 15s push interval, 2.0x playback is at 90s while Discord's 1.0x bar is at 75s (+15s drift) -> resync.
        assertTrue(
            DiscordPresenceManager.shouldPushSameSignature(
                sameTrackAndPlaying = true,
                isPlaying = true,
                positionMs = 90_000L,
                lastPushedPosMs = 60_000L,
                lastPushedWallMs = 1_000L,
                lastPushedPlaying = true,
                lastPushedSpeed = 2.0f,
                lastPushMs = 1_000L,
                nowMs = 16_000L,
            ),
        )
    }

    @Test
    fun pausedHeartbeatRefreshesAtPushIntervalEvenWithoutMovement() {
        assertFalse(
            DiscordPresenceManager.shouldPushSameSignature(
                sameTrackAndPlaying = true,
                isPlaying = false,
                positionMs = 45_000L,
                lastPushedPosMs = 45_000L,
                lastPushedWallMs = 1_000L,
                lastPushedPlaying = false,
                lastPushedSpeed = 1.0f,
                lastPushMs = 1_000L,
                nowMs = 10_000L,
            ),
        )
        assertTrue(
            DiscordPresenceManager.shouldPushSameSignature(
                sameTrackAndPlaying = true,
                isPlaying = false,
                positionMs = 45_000L,
                lastPushedPosMs = 45_000L,
                lastPushedWallMs = 1_000L,
                lastPushedPlaying = false,
                lastPushedSpeed = 1.0f,
                lastPushMs = 1_000L,
                nowMs = 16_000L,
            ),
        )
    }
}
