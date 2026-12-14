package com.neonsong.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import com.neonsong.app.data.local.LyricsTextStyle
import com.neonsong.app.data.local.LyricsUiVersion
import com.neonsong.app.data.lyrics.LyricsTranslationUiState
import com.neonsong.app.features.lyrics.LyricsUiState
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlaybackProgressState
import kotlinx.coroutines.flow.StateFlow

@Composable
fun ModernLyricsPanel(
    state: MusicPlayerState,
    player: MusicPlayer,
    lyricsState: LyricsUiState,
    progressState: StateFlow<PlaybackProgressState>? = null,
    wavySeekbarEnabled: Boolean = true,
    onToggleFullscreen: (() -> Unit)? = null,
    isFullscreen: Boolean = false,
    onRetry: () -> Unit = {},
    onOpenLyricsOffset: (() -> Unit)? = null,
    lyricsFontScale: Float = 1.0f,
    onLyricsFontScaleChange: (Float) -> Unit = {},
    translationState: LyricsTranslationUiState = LyricsTranslationUiState(),
    onToggleTranslation: () -> Unit = {},
    onTogglePronunciation: () -> Unit = {},
    onSelectTranslationLang: (String) -> Unit = {},
    onDisableLyricsAssist: () -> Unit = {},
    onRetryTranslation: () -> Unit = {},
    modifier: Modifier = Modifier,
    lyricsOffsetMs: Long = 0L,
    lyricsStyle: LyricsUiVersion = LyricsUiVersion.MODERN,
    lyricsTextStyle: LyricsTextStyle = LyricsTextStyle.MATCH_DESIGN,
    reactiveBounceEnabled: Boolean = true,
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
) {
    com.neonsong.app.features.lyrics.ModernLyricsPanel(
        state = state,
        player = player,
        lyricsState = lyricsState,
        progressState = progressState,
        wavySeekbarEnabled = wavySeekbarEnabled,
        onToggleFullscreen = onToggleFullscreen,
        isFullscreen = isFullscreen,
        onRetry = onRetry,
        onOpenLyricsOffset = onOpenLyricsOffset,
        lyricsFontScale = lyricsFontScale,
        onLyricsFontScaleChange = onLyricsFontScaleChange,
        translationState = translationState,
        onToggleTranslation = onToggleTranslation,
        onTogglePronunciation = onTogglePronunciation,
        onSelectTranslationLang = onSelectTranslationLang,
        onDisableLyricsAssist = onDisableLyricsAssist,
        onRetryTranslation = onRetryTranslation,
        modifier = modifier,
        lyricsOffsetMs = lyricsOffsetMs,
        lyricsStyle = lyricsStyle,
        lyricsTextStyle = lyricsTextStyle,
        reactiveBounceEnabled = reactiveBounceEnabled,
        primaryColor = primaryColor,
        secondaryColor = secondaryColor,
        tertiaryColor = tertiaryColor,
    )
}
