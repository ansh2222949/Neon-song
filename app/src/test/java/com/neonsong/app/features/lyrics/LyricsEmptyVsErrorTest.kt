package com.neonsong.app.features.lyrics

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LyricsEmptyVsErrorTest {

    @Test
    fun unavailableCopy_distinguishesEmptyFromRetryableError() {
        val emptyCopy = LyricsUiState.Empty.unavailableCopy()
        val errorCopy = LyricsUiState.Error("Unable to reach lyrics service").unavailableCopy()
        val blankErrorCopy = LyricsUiState.Error("   ").unavailableCopy()
        val instrumentalCopy = LyricsUiState.Success(
            lines = emptyList(),
            isSynced = false,
            isInstrumental = true,
        ).unavailableCopy()

        assertThat(emptyCopy).isNotNull()
        assertThat(emptyCopy!!.isError).isFalse()
        assertThat(emptyCopy.title).isEqualTo("No lyrics")

        assertThat(errorCopy).isNotNull()
        assertThat(errorCopy!!.isError).isTrue()
        assertThat(errorCopy.showRetry).isTrue()
        assertThat(errorCopy.title).isEqualTo("Couldn't load lyrics")
        assertThat(errorCopy.subtitle).isEqualTo("Unable to reach lyrics service")

        assertThat(blankErrorCopy!!.isError).isTrue()
        assertThat(blankErrorCopy.subtitle).isEqualTo("Check your connection and try again.")

        assertThat(instrumentalCopy!!.isError).isFalse()
        assertThat(instrumentalCopy.showRetry).isFalse()
    }
}
