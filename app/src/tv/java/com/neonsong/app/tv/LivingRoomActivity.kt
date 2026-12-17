package com.neonsong.app.tv

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.core.contracts.PlaybackController
import com.neonsong.app.ui.theme.NeonSongTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class LivingRoomActivity : ComponentActivity() {
    private val library by viewModels<TelevisionLibrary>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            val colors by library.theme.uiState.collectAsStateWithLifecycle()
            NeonSongTheme(colors) { TelevisionHome(library) }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        handleTransport(library.playback, event.keyCode, event.action, event.repeatCount) ||
            super.dispatchKeyEvent(event)
}

internal fun handleTransport(player: PlaybackController, key: Int, action: Int, repeat: Int): Boolean {
    val perform = action == KeyEvent.ACTION_DOWN && repeat == 0
    when (key) {
        KeyEvent.KEYCODE_MEDIA_PLAY -> if (perform) player.resume()
        KeyEvent.KEYCODE_MEDIA_PAUSE -> if (perform) player.pause()
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_BUTTON_START -> if (perform) player.togglePlayPause()
        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_BUTTON_R1 -> if (perform) player.next()
        KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_BUTTON_L1 -> if (perform) player.previous()
        KeyEvent.KEYCODE_MEDIA_STOP -> if (perform) player.stopAndClear()
        KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
            if (action == KeyEvent.ACTION_DOWN) {
                player.skipBy(if (key == KeyEvent.KEYCODE_MEDIA_REWIND) -10_000 else 10_000)
            }
        }
        else -> return false
    }
    return true
}

internal fun PlaybackController.skipBy(offset: Long) {
    val now = state.value
    if (now.current != null) {
        val limit = now.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((now.positionMs + offset).coerceIn(0L, limit))
    }
}
