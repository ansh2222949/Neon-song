package com.neonsong.app.data.repository

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

const val LAST_FM_AUTH_CALLBACK_URI = "neonsong://auth-callback"

/** Carries the browser redirect safely into the login ViewModel. */
@Singleton
class LastFmAuthCallbackCoordinator @Inject constructor() {
    private val _pendingToken = MutableStateFlow<String?>(null)
    val pendingToken: StateFlow<String?> = _pendingToken.asStateFlow()

    private var callbackPath: String? = null
    private var startedAt = 0L

    @Synchronized
    fun begin(): String {
        val path = "/" + java.util.UUID.randomUUID()
        _pendingToken.value = null
        callbackPath = path
        startedAt = android.os.SystemClock.elapsedRealtime()
        return LAST_FM_AUTH_CALLBACK_URI + path
    }

    @Synchronized
    fun cancel() {
        callbackPath = null
        _pendingToken.value = null
    }

    @Synchronized
    fun capture(intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        val expected = callbackPath ?: return false
        if (intent.action != Intent.ACTION_VIEW || uri.scheme != "neonsong" ||
            uri.encodedAuthority != "auth-callback" || uri.encodedPath != expected ||
            uri.fragment != null || android.os.SystemClock.elapsedRealtime() - startedAt !in 0L..600_000L) return false
        val token = uri.getQueryParameters("token").singleOrNull()?.trim().orEmpty()
        if (token.length !in 1..512) return false
        callbackPath = null
        _pendingToken.value = token
        return true
    }

    @Synchronized
    fun consume(token: String): Boolean {
        if (_pendingToken.value != token) return false
        _pendingToken.value = null
        return true
    }
}
