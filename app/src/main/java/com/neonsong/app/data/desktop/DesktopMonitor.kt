package com.neonsong.app.data.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException
import javax.net.ssl.SSLException

internal enum class LinkState { Connecting, Online, Retrying, Revoked, Untrusted, Invalid, Offline }

internal suspend fun monitorDesktop(
    open: () -> DesktopSession,
    release: () -> Unit,
    waitForChange: suspend (Long) -> Unit = { delay(it) },
    publish: (LinkState, RemotePlayer?, DesktopSession?) -> Unit,
) {
    var waitMs = 1_000L
    while (true) {
        try {
            val session = open()
            var player: RemotePlayer? = null
            while (true) {
                player = session.player(player)
                waitMs = 1_000L
                publish(LinkState.Online, player, session)
                waitForChange(if (player.isPlaying || player.isBuffering) 1000 else 2000)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            val status = when {
                error is SSLException -> LinkState.Untrusted
                error is DesktopStatus && error.code == 401 -> LinkState.Revoked
                error is IOException -> LinkState.Retrying
                else -> LinkState.Invalid
            }
            publish(status, null, null)
            if (status != LinkState.Retrying) return
        } finally {
            release()
        }
        delay(waitMs)
        waitMs = (waitMs * 2).coerceAtMost(30_000L)
    }
}
