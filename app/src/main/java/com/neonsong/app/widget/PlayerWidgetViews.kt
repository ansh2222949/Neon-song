package com.neonsong.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.widget.RemoteViews
import com.neonsong.app.R

/** The three fixed designs use the same view IDs and the same transport bindings. */
internal object PlayerWidgetViews {
    private const val MAX = 1000

    private fun layout(widget: PlayerWidget) = when (widget) {
        PlayerWidget.VINYL -> R.layout.widget_vinyl
        PlayerWidget.MIDNIGHT -> R.layout.widget_midnight
        PlayerWidget.PULSE -> R.layout.widget_pulse
        else -> error("Unexpected widget $widget")
    }

    fun progress(context: Context, widget: PlayerWidget, fraction: Float) =
        RemoteViews(context.packageName, layout(widget)).apply {
            setProgressBar(R.id.widget_progress, MAX, (fraction.coerceIn(0f, 1f) * MAX).toInt(), false)
        }

    fun build(context: Context, widget: PlayerWidget, fraction: Float?, memoryArt: Bitmap?): RemoteViews {
        val resolved = WidgetViews.resolve(context)
        val track = resolved.snapshot
        val usable = resolved.usableSession
        val playing = usable && track.isPlaying
        val position = if (usable) fraction ?: track.progress else 0f
        return progress(context, widget, position).apply {
            val open = WidgetActions.openAppPending(context)
            setOnClickPendingIntent(R.id.widget_root, open)
            val needsAccess = !usable && !resolved.hasAccess
            val idle = if (needsAccess) R.string.widget_allow_access else R.string.widget_open_player
            setTextViewText(R.id.widget_title, track.title.takeIf { usable && it.isNotBlank() }
                ?: context.getString(R.string.app_name))
            setTextViewText(R.id.widget_artist, if (usable) track.artist.ifBlank { track.sourceApp } else context.getString(idle))
            setOnClickPendingIntent(R.id.widget_artist, if (needsAccess) WidgetActions.openAccessPending(context) else open)
            val receiver = widget.provider
            setImageViewResource(R.id.widget_btn_play_pause, if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
            setContentDescription(R.id.widget_btn_play_pause, context.getString(when {
                !usable -> R.string.widget_open_player
                playing -> R.string.widget_pause
                else -> R.string.widget_play
            }))
            setOnClickPendingIntent(R.id.widget_btn_play_pause, if (usable) WidgetActions.togglePending(context, receiver) else open)
            setOnClickPendingIntent(R.id.widget_btn_prev, if (usable) WidgetActions.prevPending(context, receiver) else open)
            setOnClickPendingIntent(R.id.widget_btn_next, if (usable) WidgetActions.nextPending(context, receiver) else open)
            // Explicitly restore the illustration when a launcher reuses a view without artwork.
            val art = if (usable) {
                memoryArt?.takeUnless { it.isRecycled }
                    ?: track.artPath?.let { WidgetGlassRenderer.decodeScaledArt(it) }
            } else null
            if (art != null) {
                setImageViewBitmap(R.id.widget_art, cover(art, widget))
            } else {
                setImageViewResource(R.id.widget_art, when (widget) {
                    PlayerWidget.MIDNIGHT -> R.drawable.widget_midnight_art
                    PlayerWidget.PULSE -> R.drawable.ic_widget_logo_mark
                    else -> 0
                })
            }
        }
    }

    // Never send the full album bitmap over Binder. Crop from the center without stretching.
    private fun cover(art: Bitmap, widget: PlayerWidget): Bitmap {
        val size = if (widget == PlayerWidget.MIDNIGHT) 320 else 144
        val source = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
        val scale = size.toFloat() / minOf(source.width, source.height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((size - source.width * scale) / 2f, (size - source.height * scale) / 2f)
                })
            }
        }
        val radius = size * (if (widget == PlayerWidget.VINYL) 0.5f else 0.16f)
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), radius, radius, paint)
        }
    }
}
