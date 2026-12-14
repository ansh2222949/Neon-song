package com.neonsong.app.ui.settings

import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.local.SessionPreferences
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.YtAccountInfo
import com.neonsong.app.data.ytmusic.YtConnection
import com.neonsong.app.data.ytmusic.YtMusicAuthManager
import com.neonsong.app.data.ytmusic.YtMusicPreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeLoginVerificationTest {
    private val prefs = mockk<YtMusicPreferences>(relaxed = true)
    private val session = mockk<SessionPreferences>(relaxed = true)
    private val api = mockk<InnerTubeMusicApi>()
    private val header = "SAPISID=sample; LOGIN_INFO=example"
    private lateinit var auth: YtMusicAuthManager
    private lateinit var model: YouTubeLoginViewModel

    @Before fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        every { prefs.connection } returns flowOf(YtConnection.DISCONNECTED)
        auth = YtMusicAuthManager(prefs)
        model = YouTubeLoginViewModel(auth, api, mockk(relaxed = true), session, prefs)
    }

    @After fun tearDown() {
        model.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test fun rejectsPartialNamesAndEmptyValues() {
        assertThat(auth.loginCandidate("OTHER_SAPISID=test; LOGIN_INFO=yes")).isNull()
        assertThat(auth.loginCandidate("SAPISID=test; OTHER_LOGIN_INFO=yes")).isNull()
        assertThat(auth.loginCandidate("SAPISID=; LOGIN_INFO=yes")).isNull()
        assertThat(auth.loginCandidate("SAPISID=x\n; LOGIN_INFO=yes")).isNull()
        assertThat(auth.loginCandidate("__Secure-3PAPISID=x; LOGIN_INFO=yes")).isNotNull()
    }

    @Test fun cancelledVerificationLeavesGuestAndAccountUntouched() = runTest {
        coEvery { api.verifyLoginAccount(any()) } coAnswers { awaitCancellation() }
        model.attemptConnect(header)
        runCurrent()
        assertThat(model.uiState.value.verifying).isTrue()
        model.viewModelScope.cancel()
        runCurrent()
        coVerify(exactly = 0) { prefs.saveConnection(any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { session.exitGuestMode() }
    }

    @Test fun failedCheckDoesNotExposeNetworkErrorOrSaveLogin() = runTest {
        coEvery { api.verifyLoginAccount(any()) } throws java.io.IOException("private network details")
        model.attemptConnect(header)
        runCurrent()
        assertThat(model.uiState.value.errorMessage).doesNotContain("private")
        assertThat(model.uiState.value.verifying).isFalse()
        coVerify(exactly = 0) { prefs.saveConnection(any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { session.exitGuestMode() }
    }

    @Test fun successfulVerificationPersistsOnlyOnce() = runTest {
        coEvery { api.verifyLoginAccount(any()) } returns YtAccountInfo("Listener")
        model.attemptConnect(header)
        model.attemptConnect(header)
        runCurrent()
        assertThat(model.uiState.value.connectedName).isEqualTo("Listener")
        coVerify(exactly = 1) { prefs.saveConnection(mapOf("SAPISID" to "sample", "LOGIN_INFO" to "example"),
            "Listener", null, null, null, null, "") }
        coVerify(exactly = 1) { session.exitGuestMode() }
    }
}
