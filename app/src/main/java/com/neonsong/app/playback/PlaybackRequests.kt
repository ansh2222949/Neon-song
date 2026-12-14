package com.neonsong.app.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

/** A Binder round trip within this process preserves object identity. A different
 * process cannot manufacture this instance by copying the action or extra name. */
internal object PlaybackRequests {
    private const val KEY = "com.neonsong.app.playback.INTERNAL"
    private val capability = Binder()

    fun create(context: Context, action: String? = null) =
        Intent(context, MusicPlaybackService::class.java).setAction(action)
            .putExtras(Bundle().apply { putBinder(KEY, capability) })

    fun trusted(intent: Intent): Boolean = try {
        intent.extras?.getBinder(KEY) === capability
    } catch (_: RuntimeException) {
        false
    }
}

/** The media session and Android can deliver media keys to this private receiver. */
class PlaybackMediaButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MEDIA_BUTTON) return
        val event = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return
        val command = PlaybackRequests.create(context, Intent.ACTION_MEDIA_BUTTON)
            .putExtra(Intent.EXTRA_KEY_EVENT, event)
        runCatching { ContextCompat.startForegroundService(context, command) }
    }
}
