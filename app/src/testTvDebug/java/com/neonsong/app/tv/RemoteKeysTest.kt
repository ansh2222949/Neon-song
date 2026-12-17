package com.neonsong.app.tv

import android.view.KeyEvent
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.core.contracts.PlaybackController
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlayableTrack
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test

class RemoteKeysTest {
    @Test
    fun keepsNavigationKeysForComposeAndConsumesMediaButtonsOnce() {
        val player = mockk<PlaybackController>(relaxed = true)
        for (key in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ENTER)) {
            assertThat(handleTransport(player, key, KeyEvent.ACTION_DOWN, 0)).isFalse()
        }
        val key = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        assertThat(handleTransport(player, key, KeyEvent.ACTION_DOWN, 0)).isTrue()
        assertThat(handleTransport(player, key, KeyEvent.ACTION_DOWN, 1)).isTrue()
        assertThat(handleTransport(player, key, KeyEvent.ACTION_UP, 0)).isTrue()
        verify(exactly = 1) { player.togglePlayPause() }
        handleTransport(player, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.ACTION_DOWN, 0)
        verify(exactly = 1) { player.next() }
    }

    @Test
    fun repeatedSeekStopsAtTrackBoundaries() {
        val player = mockk<PlaybackController>(relaxed = true)
        every { player.state } returns MutableStateFlow(
            MusicPlayerState(current = PlayableTrack("Track", "Artist"), positionMs = 3000, durationMs = 8000),
        )
        handleTransport(player, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.ACTION_DOWN, 1)
        handleTransport(player, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.ACTION_DOWN, 1)
        verify(exactly = 1) { player.seekTo(0) }
        verify(exactly = 1) { player.seekTo(8000) }
    }
}
