package com.neonsong.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.ytmusic.YtMusicAuthManager
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.ytmusic.YtMusicSyncManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class YouTubeLoginUiState(
    val verifying: Boolean = false,
    val connectedName: String? = null,
    val errorMessage: String? = null,
)

@HiltViewModel
class YouTubeLoginViewModel @Inject constructor(
    private val ytAuthManager: YtMusicAuthManager,
    private val innerTube: InnerTubeMusicApi,
    private val syncManager: YtMusicSyncManager,
    private val sessionPreferences: com.neonsong.app.data.local.SessionPreferences,
    private val ytMusicPreferences: com.neonsong.app.data.ytmusic.YtMusicPreferences,
) : ViewModel() {

    private val _uiState = MutableStateFlow(YouTubeLoginUiState())
    val uiState: StateFlow<YouTubeLoginUiState> = _uiState.asStateFlow()

    /** Automatic attempts quietly wait until the WebView has finished signing in. */
    fun attemptConnect(rawCookieHeader: String?, automatic: Boolean = false) {
        if (_uiState.value.verifying || _uiState.value.connectedName != null) return
        val initial = ytAuthManager.loginCandidate(rawCookieHeader)
        if (initial == null) {
            if (!automatic) _uiState.update { it.copy(errorMessage = "Finish signing in, then check again.") }
            return
        }

        _uiState.update { it.copy(verifying = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                // Check the same cookies we will persist. Redirects can finish between attempts.
                var candidate: com.neonsong.app.data.ytmusic.YtConnection = initial
                for (waitMs in longArrayOf(0L, 1_200L, 2_500L, 4_000L)) {
                    if (waitMs > 0L) {
                        delay(waitMs)
                        candidate = ytAuthManager.loginCandidate(readYouTubeCookies()) ?: break
                    }
                    val verified = innerTube.verifyLoginAccount(candidate) ?: continue
                    ensureActive()
                    ytMusicPreferences.saveConnection(
                        candidate.cookies, verified.accountName, verified.channelHandle, verified.photoUrl,
                    )
                    sessionPreferences.exitGuestMode()
                    _uiState.update { it.copy(verifying = false, connectedName = verified.accountName) }
                    viewModelScope.launch { runCatching { syncManager.syncNow("connected") } }
                    return@launch
                }
                connectionFailed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                connectionFailed()
            } catch (_: LinkageError) {
                connectionFailed()
            }
        }
    }

    private fun connectionFailed() {
        _uiState.update {
            it.copy(verifying = false, errorMessage = "Could not verify your YouTube Music account. Try signing in again.")
        }
    }

    fun dismissError() = _uiState.update { it.copy(errorMessage = null) }
}
