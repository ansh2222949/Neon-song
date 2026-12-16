package com.neonsong.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.launch

class NowPlayingWidgetReceiver : PlayerWidgetReceiver()
class ObsidianGlassWidgetReceiver : PlayerWidgetReceiver()
class AuraWidgetReceiver : PlayerWidgetReceiver()
class VinylWidgetReceiver : PlayerWidgetReceiver()
class MidnightWidgetReceiver : PlayerWidgetReceiver()
class PulseWidgetReceiver : PlayerWidgetReceiver()

internal enum class PlayerWidget(val provider: Class<out PlayerWidgetReceiver>) {
    STANDARD(NowPlayingWidgetReceiver::class.java),
    OBSIDIAN(ObsidianGlassWidgetReceiver::class.java),
    AURA(AuraWidgetReceiver::class.java),
    VINYL(VinylWidgetReceiver::class.java),
    MIDNIGHT(MidnightWidgetReceiver::class.java),
    PULSE(PulseWidgetReceiver::class.java),
}

abstract class PlayerWidgetReceiver : AppWidgetProvider() {
    private val widget get() = PlayerWidget.entries.first { it.provider == javaClass }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        WidgetUpdater.scope.launch {
            try {
                WidgetUpdater.updateWidgetIds(app, manager, ids, widget)
                val snapshot = WidgetSnapshot.read(app)
                if (snapshot.hasSession && snapshot.isPlaying) {
                    WidgetUpdater.startWaveAnimation(app)
                }
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?,
    ) {
        onUpdate(context, manager, intArrayOf(appWidgetId))
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            WidgetActions.ACTION_TOGGLE,
            WidgetActions.ACTION_NEXT,
            WidgetActions.ACTION_PREV,
            -> {
                val action = intent.action ?: return
                val pending = goAsync()
                val app = context.applicationContext
                WidgetUpdater.scope.launch {
                    try {
                        when (action) {
                            WidgetActions.ACTION_TOGGLE -> WidgetActions.performToggle(app)
                            WidgetActions.ACTION_NEXT -> WidgetActions.performSkip(app, next = true)
                            WidgetActions.ACTION_PREV -> WidgetActions.performSkip(app, next = false)
                        }
                    } finally {
                        runCatching { pending.finish() }
                    }
                }
                return
            }
            else -> super.onReceive(context, intent)
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        val pending = goAsync()
        val app = context.applicationContext
        WidgetUpdater.scope.launch {
            try {
                runCatching { WidgetUpdater.sync(app) }
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetUpdater.stopIfNoWidgets(context.applicationContext)
    }
}
