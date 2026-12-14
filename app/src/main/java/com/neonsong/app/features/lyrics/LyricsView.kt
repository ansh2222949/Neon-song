package com.neonsong.app.features.lyrics

import com.neonsong.app.ui.player.AnimatedPlayPauseIcon
import com.neonsong.app.ui.player.PlayerProgressSlider
import com.neonsong.app.ui.player.formatTime
import com.neonsong.app.ui.player.WavySeekBar


import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material3.Slider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SyncDisabled
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.LiquidGlassSurface
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassContainerColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.local.LyricsAnimation
import com.neonsong.app.data.local.LyricsTextStyle
import com.neonsong.app.data.local.LyricsUiVersion
import com.neonsong.app.data.lyrics.LyricLine
import com.neonsong.app.data.lyrics.LyricsTranslationUiState
import com.neonsong.app.data.lyrics.isRtlText
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlaybackProgressState
import com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.flow.StateFlow

sealed interface LyricsUiState {
    data object Idle : LyricsUiState
    data object Loading : LyricsUiState
    data class Success(
        val lines: List<LyricLine>,
        val isSynced: Boolean,
        val isWordSynced: Boolean = false,
        val plainLyrics: String? = null,
        val isInstrumental: Boolean = false,
        val source: String? = null,
    ) : LyricsUiState {
        val isRtl: Boolean get() = lines.any { it.isRtl } || isRtlText(plainLyrics)
    }
    data object Empty : LyricsUiState
    data class Error(val message: String) : LyricsUiState
}

@Composable
fun LyricsPanel(
    state: MusicPlayerState,
    player: MusicPlayer,
    lyricsState: LyricsUiState,
    progressState: StateFlow<PlaybackProgressState>? = null,
    lyricsAnimation: LyricsAnimation = LyricsAnimation.APPLE_FLUID,
    wavySeekbarEnabled: Boolean = true,
    onRetry: () -> Unit,
    onToggleFullscreen: (() -> Unit)? = null,
    isFullscreen: Boolean = false,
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
    /** Manual sync correction (ms, + = lyrics earlier). Applies to lyric
     *  focus/highlight only — the seekbar below keeps true position. */
    lyricsOffsetMs: Long = 0L,
    lyricsTextStyle: LyricsTextStyle = LyricsTextStyle.MATCH_DESIGN,
    reactiveBounceEnabled: Boolean = true,
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
) {
    val track = state.current ?: return
    val liquidGlass = LocalLiquidGlass.current
    val effectiveProgressFlow = progressState ?: player.progressState
    val beatBounceState = com.neonsong.app.ui.common.rememberMusicBeatState(
        player = player,
        enabled = reactiveBounceEnabled && state.isPlaying && !state.isBuffering,
    )

    Column(
        modifier = modifier.fillMaxSize(),
    ) {
        // Weighted layout only: deliberately no card, background, border, or shadow.
        AnimatedContent(
            targetState = lyricsState,
            transitionSpec = {
                (fadeIn(tween(ExpressiveMotion.Quick)) +
                    androidx.compose.animation.scaleIn(ExpressiveMotion.spatialSpring(), initialScale = 0.96f)) togetherWith
                    (fadeOut(tween(ExpressiveMotion.Quick)) +
                        androidx.compose.animation.scaleOut(tween(ExpressiveMotion.Quick), targetScale = 0.96f))
            },
            label = "lyricsStateContent",
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) { targetState ->
            when (targetState) {
                    is LyricsUiState.Loading -> LyricsLoading(MaterialTheme.colorScheme.onSurface)

                    is LyricsUiState.Empty -> {
                        EmptyLyricsView(
                            isInstrumental = false,
                            onRetry = onRetry,
                        )
                    }

                    is LyricsUiState.Error -> {
                        ErrorLyricsView(
                            message = targetState.message,
                            onRetry = onRetry,
                        )
                    }

                    is LyricsUiState.Success -> {
                        if (targetState.isInstrumental) {
                            EmptyLyricsView(
                                isInstrumental = true,
                                onRetry = onRetry,
                            )
                        } else if (targetState.isSynced && targetState.lines.isNotEmpty()) {
                            val classicFramePosMs = remember(targetState.lines) {
                                mutableLongStateOf(effectiveProgressFlow.value.positionMs)
                            }
                            val classicSpeed by rememberUpdatedState(state.speed.coerceIn(0.5f, 2f))
                            val classicOffset by rememberUpdatedState(lyricsOffsetMs)
                            LaunchedEffect(effectiveProgressFlow, state.isPlaying, targetState.lines) {
                                if (!state.isPlaying || targetState.lines.isEmpty()) {
                                    effectiveProgressFlow.collect { classicFramePosMs.longValue = it.positionMs }
                                    return@LaunchedEffect
                                }
                                var latestSampleMs = effectiveProgressFlow.value.positionMs
                                val collectorJob = launch {
                                    effectiveProgressFlow.collect { latestSampleMs = it.positionMs }
                                }
                                try {
                                    var lastSample = latestSampleMs
                                    var sampleFrameNanos = -1L
                                    var lastFrameNanos = -1L
                                    var display = latestSampleMs.toDouble()
                                    while (true) {
                                        withFrameNanos { now ->
                                            val sample = latestSampleMs
                                            val spd = classicSpeed.toDouble()
                                            if (sample != lastSample || sampleFrameNanos < 0L) {
                                                lastSample = sample
                                                sampleFrameNanos = now
                                            }
                                            val target = sample + (((now - sampleFrameNanos) / 1_000_000.0) * spd).coerceAtMost(240.0)
                                            val frameDt = if (lastFrameNanos < 0L) 0.0 else ((now - lastFrameNanos) / 1_000_000.0) * spd
                                            lastFrameNanos = now
                                            val predicted = display + frameDt
                                            val err = target - predicted
                                            display = if (kotlin.math.abs(err) > 180.0) target else (predicted + err * 0.22)
                                            classicFramePosMs.longValue = display.toLong()
                                        }
                                    }
                                } finally {
                                    collectorJob.cancel()
                                }
                            }
                            SyncedLyricsList(
                                lines = targetState.lines,
                                currentPositionMs = { classicFramePosMs.longValue + classicOffset },
                                lyricsOffsetMs = lyricsOffsetMs,
                                lyricsFontScale = lyricsFontScale,
                                lyricsTextStyle = lyricsTextStyle,
                                translationState = translationState,
                                accentColor = primaryColor,
                                isPlaying = state.isPlaying,
                                beatBounceState = beatBounceState,
                                reactiveBounceEnabled = reactiveBounceEnabled,
                                onSeek = player::seekTo,
                                animationStyle = lyricsAnimation,
                                liquidGlass = liquidGlass,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else if (!targetState.plainLyrics.isNullOrBlank()) {
                            PlainLyricsView(
                                plainLyrics = targetState.plainLyrics,
                                accentColor = primaryColor,
                                lyricsFontScale = lyricsFontScale,
                                lyricsTextStyle = lyricsTextStyle,
                                translationState = translationState,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            EmptyLyricsView(
                                isInstrumental = false,
                                onRetry = onRetry,
                            )
                        }
                    }

                    is LyricsUiState.Idle -> {
                        Box(Modifier.fillMaxSize())
                    }
            }
        }

        // Transparent playback controls; isolated so playback ticks don't recompose LyricsPanel; hidden in fullscreen
        AnimatedVisibility(
            visible = !isFullscreen,
            enter = fadeIn(tween(220)) + expandVertically(tween(260)),
            exit = fadeOut(tween(180)) + shrinkVertically(tween(220)),
        ) {
            LyricsPlaybackControlsHost(
                progressFlow = effectiveProgressFlow,
                state = state,
                player = player,
                wavySeekbarEnabled = wavySeekbarEnabled,
                onToggleFullscreen = onToggleFullscreen,
                isFullscreen = isFullscreen,
                lyricsOffsetMs = lyricsOffsetMs,
                onOpenLyricsOffset = onOpenLyricsOffset,
                lyricsFontScale = lyricsFontScale,
                onLyricsFontScaleChange = onLyricsFontScaleChange,
                translationState = translationState,
                onToggleTranslation = onToggleTranslation,
                onTogglePronunciation = onTogglePronunciation,
                onSelectTranslationLang = onSelectTranslationLang,
                onDisableLyricsAssist = onDisableLyricsAssist,
                onRetryTranslation = onRetryTranslation,
                primaryColor = primaryColor,
                secondaryColor = secondaryColor,
                tertiaryColor = tertiaryColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 14.dp, top = 4.dp),
            )
        }
    }
}

@Composable
private fun LyricsPlaybackControlsHost(
    progressFlow: StateFlow<PlaybackProgressState>,
    state: MusicPlayerState,
    player: MusicPlayer,
    wavySeekbarEnabled: Boolean,
    onToggleFullscreen: (() -> Unit)?,
    isFullscreen: Boolean,
    lyricsOffsetMs: Long,
    onOpenLyricsOffset: (() -> Unit)?,
    lyricsFontScale: Float,
    onLyricsFontScaleChange: (Float) -> Unit,
    translationState: LyricsTranslationUiState,
    onToggleTranslation: () -> Unit,
    onTogglePronunciation: () -> Unit,
    onSelectTranslationLang: (String) -> Unit,
    onDisableLyricsAssist: () -> Unit,
    onRetryTranslation: () -> Unit,
    primaryColor: Color,
    secondaryColor: Color,
    tertiaryColor: Color,
    modifier: Modifier = Modifier,
) {
    val progress by progressFlow.collectAsStateWithLifecycle(
        initialValue = PlaybackProgressState(positionMs = state.positionMs, durationMs = state.durationMs),
    )
    LyricsPlaybackControls(
        state = state,
        currentPositionMs = progress.positionMs,
        totalDurationMs = if (progress.durationMs > 0) progress.durationMs else state.durationMs,
        player = player,
        wavySeekbarEnabled = wavySeekbarEnabled,
        onToggleFullscreen = onToggleFullscreen,
        isFullscreen = isFullscreen,
        lyricsOffsetMs = lyricsOffsetMs,
        onOpenLyricsOffset = onOpenLyricsOffset,
        lyricsFontScale = lyricsFontScale,
        onLyricsFontScaleChange = onLyricsFontScaleChange,
        translationState = translationState,
        onToggleTranslation = onToggleTranslation,
        onTogglePronunciation = onTogglePronunciation,
        onSelectTranslationLang = onSelectTranslationLang,
        onDisableLyricsAssist = onDisableLyricsAssist,
        onRetryTranslation = onRetryTranslation,
        primaryColor = primaryColor,
        secondaryColor = secondaryColor,
        tertiaryColor = tertiaryColor,
        modifier = modifier,
    )
}

internal fun activeLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
    var low = 0
    var high = lines.size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (lines[middle].timeMs <= positionMs) low = middle + 1 else high = middle
    }
    return low - 1
}

/**
 * Guarantees proper spacing between words across all providers.
 * If provider syllable tokens stripped whitespace, restores spaces using line.text as ground truth.
 */
internal fun resolveSyllableDisplayTexts(line: LyricLine): List<String> {
    val syllables = line.syllables
    if (syllables.isEmpty()) return emptyList()

    val fullText = line.text
    if (fullText.contains(' ') || fullText.contains('\u00A0')) {
        val result = mutableListOf<String>()
        var cursor = 0

        for (i in syllables.indices) {
            val syl = syllables[i]
            val cleanSyl = syl.text.trim()
            if (cleanSyl.isEmpty()) {
                result.add(syl.text)
                continue
            }

            val idx = fullText.indexOf(cleanSyl, startIndex = cursor, ignoreCase = true)
            if (idx >= 0) {
                val endIdx = idx + cleanSyl.length
                val hasTrailingSpace = endIdx < fullText.length && (fullText[endIdx] == ' ' || fullText[endIdx] == '\u00A0')
                if (hasTrailingSpace && i < syllables.size - 1) {
                    result.add("$cleanSyl ")
                    cursor = endIdx + 1
                } else {
                    result.add(cleanSyl)
                    cursor = endIdx
                }
            } else {
                if (i < syllables.size - 1) {
                    result.add("$cleanSyl ")
                } else {
                    result.add(cleanSyl)
                }
            }
        }
        return result
    }

    return syllables.map { it.text }
}

@Composable
private fun SyncedLyricsList(
    lines: List<LyricLine>,
    currentPositionMs: () -> Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    animationStyle: LyricsAnimation,
    liquidGlass: Boolean,
    modifier: Modifier = Modifier,
    lyricsOffsetMs: Long = 0L,
    lyricsFontScale: Float = 1.0f,
    lyricsTextStyle: LyricsTextStyle = LyricsTextStyle.MATCH_DESIGN,
    translationState: LyricsTranslationUiState = LyricsTranslationUiState(),
    accentColor: Color = Color.White,
    beatBounceState: androidx.compose.runtime.State<Float>? = null,
    reactiveBounceEnabled: Boolean = false,
) {
    val typography = remember(lyricsTextStyle) {
        resolveLyricsTypography(LyricsUiVersion.CLASSIC, lyricsTextStyle)
    }
    val listState = rememberLazyListState()
    var userScrolledTime by remember { mutableLongStateOf(0L) }
    val currentPositionMsState by rememberUpdatedState(currentPositionMs)

    val isOverallRtl = remember(lines) {
        val meaningfulLines = lines.filter { it.text.isNotBlank() && it.text != "♪" }
        if (meaningfulLines.isEmpty()) false
        else meaningfulLines.count { it.isRtl } > meaningfulLines.size / 2
    }

    // Cheap binary search per progress tick matching desktop client.
    // Row composables below isolate recomposition so only the active line re-reads positionMs.
    val activeIndex by remember(lines) {
        derivedStateOf {
            activeLineIndex(lines, currentPositionMsState())
        }
    }

    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    if (isDragged) {
        userScrolledTime = System.currentTimeMillis()
    }

    LaunchedEffect(activeIndex, isPlaying) {
        val timeSinceUserScroll = System.currentTimeMillis() - userScrolledTime
        if (timeSinceUserScroll > 2200L && activeIndex in lines.indices) {
            runCatching {
                val layoutInfo = listState.layoutInfo
                val viewportHeight = layoutInfo.viewportSize.height
                val targetItem = layoutInfo.visibleItemsInfo.find { it.index == activeIndex }
                if (targetItem != null && viewportHeight > 0) {
                    val targetY = viewportHeight / 3
                    val delta = targetItem.offset - targetY
                    listState.animateScrollBy(delta.toFloat())
                } else {
                    val targetIndex = (activeIndex - 1).coerceAtLeast(0)
                    listState.animateScrollToItem(index = targetIndex, scrollOffset = 0)
                }
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(
            top = 20.dp,
            bottom = 112.dp,
            start = 20.dp,
            end = 20.dp,
        ),
        // Small base gap; each row appends its own trailing gap below so
        // a lead row followed by backing vocals groups tight instead of
        // sitting at the same constant distance as full phrases.
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val fullRowGap = when (animationStyle) {
            LyricsAnimation.APPLE_ZOOM -> 22.dp
            LyricsAnimation.CARD_POP -> 16.dp
            else -> 18.dp
        }
        itemsIndexed(
            items = lines,
            key = { index, line -> "$index:${line.timeMs}" },
            contentType = { _, _ -> "classic_lyric_line" },
        ) { index, line ->
            val isActive = index == activeIndex
            val isPast = activeIndex >= 0 && index < activeIndex
            val distance = kotlin.math.abs(index - activeIndex)
            val rowPronunciation = resolveRowPronunciation(line, index, translationState)
                ?.takeIf { translationState.showPronunciation || isActive }
            val rowTranslation = resolveRowTranslation(line, index, translationState)
            // Backing-vocal rows (every syllable flagged background) render
            // dim and slightly smaller, grouped tight under their lead row.
            val isBgRow = line.syllables.isNotEmpty() && line.syllables.all { it.isBackground }
            val tightAfter = lines.getOrNull(index + 1)?.let { next ->
                next.syllables.isNotEmpty() && next.syllables.all { it.isBackground }
            } == true
            val isLineRtl = remember(line, isOverallRtl) {
                line.isRtl || (isOverallRtl && (line.text.isBlank() || line.text == "♪"))
            }

            // Each profile gets a distinct motion signature. These targets only
            // change when focus changes (except the short onset pulse below), so
            // off-screen/inactive rows never run a permanent animation loop.
            val scaleTarget = when (animationStyle) {
                LyricsAnimation.APPLE_FLUID -> if (isActive) 1.085f else if (distance == 1) 0.99f else 0.975f
                LyricsAnimation.KARAOKE_PULSE -> if (isActive) 1.10f else if (distance == 1) 0.99f else 0.97f
                LyricsAnimation.KINETIC_SLIDE -> if (isActive) 1.045f else if (isPast) 0.99f else 0.975f
                LyricsAnimation.CINEMATIC_BLUR -> if (isActive) 1.065f else if (distance == 1) 0.96f else 0.93f
                LyricsAnimation.LOSSLESS_GLOW -> if (isActive) 1.075f else if (distance == 1) 0.99f else 0.97f
                LyricsAnimation.CARD_POP -> if (isActive) 1.065f else 0.985f
                LyricsAnimation.APPLE_ZOOM -> when {
                    isActive -> 1.18f
                    distance == 1 -> 0.94f
                    else -> 0.88f
                }
                LyricsAnimation.MINIMAL_WAVE -> 1f
            }

            val scaleSpec: AnimationSpec<Float> = when (animationStyle) {
                LyricsAnimation.MINIMAL_WAVE -> tween(100)
                else -> tween(200, easing = FastOutSlowInEasing)
            }

            val scale = animateFloatAsState(
                targetValue = scaleTarget,
                animationSpec = scaleSpec,
                label = "lyricScale_$index",
            )

            // Direct non-bouncy scale (clean scroll without wobbling or bouncy pops)
            val pulseScale = 1f

            // Horizontal focus tracking / directional entry and exit.
            // Inverted for RTL so lyrics smoothly glide along reading orientation.
            val rawTranslationXTarget = when (animationStyle) {
                LyricsAnimation.APPLE_FLUID -> when {
                    isActive -> 4f
                    isPast -> 0f
                    else -> -5f
                }
                LyricsAnimation.KARAOKE_PULSE -> if (isActive) 3f else 0f
                LyricsAnimation.KINETIC_SLIDE -> when {
                    isActive -> 0f
                    isPast -> 12f
                    else -> -24f
                }
                LyricsAnimation.LOSSLESS_GLOW -> if (isActive) 2f else 0f
                LyricsAnimation.MINIMAL_WAVE -> when {
                    isActive -> 2f
                    isPast -> 0f
                    else -> -2f
                }
                else -> 0f
            }
            val translationXTarget = if (isLineRtl) -rawTranslationXTarget else rawTranslationXTarget
            val translationX = animateFloatAsState(
                targetValue = translationXTarget,
                animationSpec = when (animationStyle) {
                    LyricsAnimation.MINIMAL_WAVE -> tween(110)
                    else -> tween(200, easing = FastOutSlowInEasing)
                },
                label = "lyricTransX_$index",
            )

            // Vertical depth drift gives past/future lines a readable direction.
            val translationYTarget = when (animationStyle) {
                LyricsAnimation.APPLE_FLUID -> when {
                    isActive -> -2f
                    isPast -> -1f
                    else -> 3f
                }
                LyricsAnimation.KARAOKE_PULSE -> if (isActive) -2f else 1f
                LyricsAnimation.KINETIC_SLIDE -> if (isActive) -1f else 1f
                LyricsAnimation.CINEMATIC_BLUR -> when {
                    isActive -> 0f
                    isPast -> -10f
                    else -> 10f
                }
                LyricsAnimation.LOSSLESS_GLOW -> if (isActive) -2f else 1f
                LyricsAnimation.CARD_POP -> if (isActive) -4f else 2f
                LyricsAnimation.APPLE_ZOOM -> when {
                    isActive -> -3f
                    isPast -> -1f
                    else -> 2f
                }
                LyricsAnimation.MINIMAL_WAVE -> if (isPast) -1f else if (isActive) 0f else 1f
            }
            val translationY = animateFloatAsState(
                targetValue = translationYTarget,
                animationSpec = when (animationStyle) {
                    LyricsAnimation.MINIMAL_WAVE -> tween(100)
                    else -> tween(200, easing = FastOutSlowInEasing)
                },
                label = "lyricTransY_$index",
            )

            val rawRotationTarget = when (animationStyle) {
                LyricsAnimation.KINETIC_SLIDE -> when {
                    isActive -> 0f
                    isPast -> 0.35f
                    else -> -0.65f
                }
                LyricsAnimation.CARD_POP -> when {
                    isActive -> 0f
                    isPast -> -0.35f
                    else -> 0.55f
                }
                else -> 0f
            }
            val rotationTarget = if (isLineRtl) -rawRotationTarget else rawRotationTarget
            val rotation = animateFloatAsState(
                targetValue = rotationTarget,
                animationSpec = tween(200, easing = FastOutSlowInEasing),
                label = "lyricRotation_$index",
            )
            val depthRotationTarget = when (animationStyle) {
                LyricsAnimation.CINEMATIC_BLUR -> when {
                    isActive -> 0f
                    isPast -> -1.25f
                    else -> 1.25f
                }
                LyricsAnimation.CARD_POP -> when {
                    isActive -> 0f
                    isPast -> -0.6f
                    else -> 0.8f
                }
                else -> 0f
            }
            val depthRotation = animateFloatAsState(
                targetValue = depthRotationTarget,
                animationSpec = tween(200, easing = FastOutSlowInEasing),
                label = "lyricDepth_$index",
            )

            // Alpha Floor
            val alphaTarget = when (animationStyle) {
                LyricsAnimation.APPLE_FLUID -> if (isActive) 1f else if (distance == 1) 0.64f else if (isPast) 0.50f else 0.43f
                LyricsAnimation.KARAOKE_PULSE -> if (isActive) 1f else if (isPast) 0.62f else 0.49f
                LyricsAnimation.KINETIC_SLIDE -> if (isActive) 1f else if (isPast) 0.54f else 0.42f
                LyricsAnimation.CINEMATIC_BLUR -> if (isActive) 1f else if (distance <= 1) 0.58f else 0.28f
                LyricsAnimation.LOSSLESS_GLOW -> if (isActive) 1f else if (distance == 1) 0.66f else 0.46f
                LyricsAnimation.CARD_POP -> if (isActive) 1f else if (isPast) 0.62f else 0.48f
                LyricsAnimation.APPLE_ZOOM -> if (isActive) 1f else if (distance == 1) 0.55f else 0.32f
                LyricsAnimation.MINIMAL_WAVE -> if (isActive) 1f else if (distance == 1) 0.58f else 0.38f
            }
            val alpha = animateFloatAsState(
                targetValue = alphaTarget,
                animationSpec = tween(if (animationStyle == LyricsAnimation.MINIMAL_WAVE) 90 else 160),
                label = "lyricAlpha_$index",
            )

            val alignEnd = (line.vocalist == 1) || isBgRow
            val lineLayoutDirection = if (isLineRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
            val pivotX = if (isLineRtl xor alignEnd) 1f else 0f
            CompositionLocalProvider(LocalLayoutDirection provides lineLayoutDirection) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val activeBeat = if (isActive && reactiveBounceEnabled && isPlaying) {
                                beatBounceState?.value?.coerceIn(0f, 1f) ?: 0f
                            } else 0f
                            val bounceScale = 1f + activeBeat * 0.042f
                            scaleX = scale.value * pulseScale * bounceScale
                            scaleY = scale.value * pulseScale * bounceScale
                            transformOrigin = TransformOrigin(pivotX, 0.5f)
                            this.alpha = alpha.value * if (isBgRow) (if (isActive) 0.85f else 0.55f) else 1f
                            this.translationX = (if (alignEnd) -translationX.value else translationX.value) * density
                            this.translationY = translationY.value * density - (activeBeat * 2.5.dp.toPx())
                            rotationZ = rotation.value
                            rotationX = depthRotation.value
                            if (depthRotation.value != 0f) cameraDistance = 24f * density
                        }
                        .clickable {
                            onSeek((line.timeMs - lyricsOffsetMs).coerceAtLeast(0L))
                        }
                        .heightIn(min = 48.dp)
                        .padding(
                            horizontal = if (animationStyle == LyricsAnimation.CARD_POP) 16.dp else 12.dp,
                            vertical = if (isActive) 8.dp else 6.dp,
                        ),
                    contentAlignment = if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    // Compact type: lineHeight leaves room for the focus zoom
                    // (up to 1.18x) so scaled rows neither overlap neighbours
                    // nor clip at the list edges — without the old oversized
                    // leading that stretched the gaps between rows. Backing
                    // rows stay smaller and never take the lead weight.
                    val fontStyle = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = typography.fontFamily,
                        fontStyle = if (isBgRow) typography.accompanimentFontStyle else typography.fontStyle,
                        fontSize = ((if (isBgRow) 21f else 28f) * lyricsFontScale).sp,
                        fontWeight = if (isBgRow) {
                            typography.accompanimentWeight
                        } else if (isActive) {
                            if (animationStyle == LyricsAnimation.APPLE_ZOOM) FontWeight.Black else typography.primaryWeight
                        } else typography.accompanimentWeight,
                        letterSpacing = typography.letterSpacingSp.sp,
                        lineHeight = ((if (isBgRow) 32f else 42f) * lyricsFontScale).sp,
                    )

                    WordByWordLyricLine(
                        line = line,
                        nextLineTimeMs = lines.getOrNull(index + 1)?.timeMs,
                        currentPositionMs = currentPositionMs,
                        isActive = isActive,
                        activeColor = Color.White,
                        inactiveColor = Color.White.copy(alpha = 0.82f),
                        liquidGlass = liquidGlass,
                        accentColor = accentColor,
                        animationStyle = animationStyle,
                        fontStyle = fontStyle,
                        isRtl = isLineRtl,
                        isAlignedEnd = alignEnd,
                        pronunciation = rowPronunciation,
                        translation = rowTranslation,
                        assistFontFamily = typography.assistFontFamily,
                        lyricsFontScale = lyricsFontScale,
                        modifier = Modifier.padding(
                            start = if (isBgRow && !alignEnd) 14.dp else 0.dp,
                            end = if (isBgRow && alignEnd) 14.dp else 0.dp,
                        ),
                    )
                }
            }
            if (!tightAfter) {
                Spacer(modifier = Modifier.height(fullRowGap - 4.dp))
            }
        }
    }
}

@Composable
private fun WordByWordLyricLine(
    line: LyricLine,
    nextLineTimeMs: Long? = null,
    currentPositionMs: () -> Long,
    isActive: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    liquidGlass: Boolean,
    accentColor: Color,
    animationStyle: LyricsAnimation,
    fontStyle: TextStyle,
    isRtl: Boolean = false,
    isAlignedEnd: Boolean = false,
    pronunciation: String? = null,
    translation: String? = null,
    assistFontFamily: FontFamily = FontFamily.Default,
    lyricsFontScale: Float = 1.0f,
    modifier: Modifier = Modifier,
) {
    val lineLayoutDirection = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val lineEndMs = remember(line.timeMs, line.durationMs, line.syllables, nextLineTimeMs) {
        val sylEnd = line.syllables.lastOrNull()?.let { it.timeMs + it.durationMs.coerceAtLeast(180L) }
        val ownEnd = if (line.durationMs > 0L) line.timeMs + line.durationMs else null
        (sylEnd ?: ownEnd ?: nextLineTimeMs ?: (line.timeMs + 3200L)).coerceAtLeast(line.timeMs + 450L)
    }
    val activeProgressProvider: (() -> Float)? = if (isActive) {
        remember(line.timeMs, lineEndMs, currentPositionMs) {
            {
                val span = (lineEndMs - line.timeMs).coerceAtLeast(450L).toFloat()
                ((currentPositionMs() - line.timeMs).toFloat() / span).coerceIn(0f, 1f)
            }
        }
    } else null

    val lineColor by animateColorAsState(
        targetValue = if (isActive) activeColor else inactiveColor,
        animationSpec = tween(220),
        label = "lineColor",
    )
    val activeGlassBrush = rememberLiquidGlassActiveInkBrush(
        accentColor = accentColor,
        lineHeight = fontStyle.lineHeight,
        tintMix = if (liquidGlass) 0.16f else 0.10f,
    )
    val restingGlassBrush = rememberLiquidGlassRestingInkBrush(accentColor, fontStyle.lineHeight)
    CompositionLocalProvider(LocalLayoutDirection provides lineLayoutDirection) {
        if (!line.hasSyllables || !isActive) {
            val lineText = remember(line.text) { line.text.ifBlank { "♪" } }
            val align = if (isAlignedEnd) TextAlign.End else TextAlign.Start
            Column(
                modifier = modifier.fillMaxWidth(),
                horizontalAlignment = if (isAlignedEnd) Alignment.End else Alignment.Start,
            ) {
                if (isActive && activeProgressProvider != null) {
                    var lineLayout by remember(lineText) { mutableStateOf<TextLayoutResult?>(null) }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        LyricInkText(
                            text = lineText,
                            style = fontStyle.copy(brush = restingGlassBrush, alpha = 0.96f),
                            textAlign = align,
                            onTextLayout = { lineLayout = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        LyricInkText(
                            text = lineText,
                            style = fontStyle.copy(brush = activeGlassBrush, alpha = 1f),
                            textAlign = align,
                            modifier = Modifier
                                .fillMaxWidth()
                                .drawWithContent {
                                    val l = lineLayout ?: return@drawWithContent
                                    val raw = activeProgressProvider().coerceIn(0f, 1f)
                                    if (raw <= 0f) return@drawWithContent
                                    val inv = 1f - raw
                                    val p = (1f - inv * inv * (0.7f + 0.3f * inv)).coerceIn(0f, 1f)
                                    if (p >= 0.995f) {
                                        drawContent()
                                        return@drawWithContent
                                    }
                                    val lc = l.lineCount
                                    if (lc <= 0) return@drawWithContent
                                    var totalSpan = 0f
                                    for (i in 0 until lc) {
                                        totalSpan += (l.getLineRight(i) - l.getLineLeft(i)).coerceAtLeast(1f)
                                    }
                                    if (totalSpan <= 0f) return@drawWithContent
                                    var rem = p * totalSpan
                                    for (i in 0 until lc) {
                                        val left = l.getLineLeft(i)
                                        val right = l.getLineRight(i)
                                        val span = (right - left).coerceAtLeast(1f)
                                        val top = l.getLineTop(i)
                                        val bottom = l.getLineBottom(i)
                                        if (rem >= span) {
                                            clipRect(0f, top, size.width, bottom) {
                                                this@drawWithContent.drawContent()
                                            }
                                            rem -= span
                                        } else {
                                            val frac = (rem / span).coerceIn(0f, 1f)
                                            if (frac > 0f) {
                                                if (isRtl) {
                                                    clipRect((right - span * frac).coerceIn(0f, size.width), top, size.width, bottom) {
                                                        this@drawWithContent.drawContent()
                                                    }
                                                } else {
                                                    clipRect(0f, top, (left + span * frac).coerceIn(0f, size.width), bottom) {
                                                        this@drawWithContent.drawContent()
                                                    }
                                                }
                                            }
                                            break
                                        }
                                    }
                                },
                        )
                    }
                } else {
                    LyricInkText(
                        text = lineText,
                        style = if (liquidGlass) fontStyle.copy(brush = restingGlassBrush, alpha = lineColor.alpha) else fontStyle.copy(color = lineColor),
                        textAlign = align,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                LyricAssistSubLines(
                    pronunciation = pronunciation,
                    translation = translation,
                    isActive = isActive,
                    isBgRow = false,
                    alignVisualRight = isRtl xor isAlignedEnd,
                    fontScale = lyricsFontScale,
                    accentColor = accentColor,
                    fontFamily = assistFontFamily,
                    lineProgressProvider = activeProgressProvider,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            return@CompositionLocalProvider
        }

        // Draw-phase GPU single-pass clip wipe (Zero AnnotatedString allocations / zero 120Hz recompositions!)
        val displayTexts = remember(line) { resolveSyllableDisplayTexts(line) }
        val fullText = remember(line, displayTexts) {
            line.syllables.indices.joinToString("") { displayTexts.getOrElse(it) { line.syllables[it].text } }
        }
        val charRanges = remember(line, displayTexts) {
            var offset = 0
            line.syllables.indices.map { i ->
                val start = offset
                offset += displayTexts.getOrElse(i) { line.syllables[i].text }.length
                start to offset
            }
        }
        var layout by remember(fullText) { mutableStateOf<TextLayoutResult?>(null) }

        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = if (isAlignedEnd) Alignment.End else Alignment.Start,
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                LyricInkText(
                    text = fullText,
                    style = fontStyle.copy(brush = restingGlassBrush, alpha = 0.88f),
                    textAlign = if (isAlignedEnd) TextAlign.End else TextAlign.Start,
                    onTextLayout = { layout = it },
                    modifier = Modifier.fillMaxWidth(),
                )
                LyricInkText(
                    text = fullText,
                    style = fontStyle.copy(brush = activeGlassBrush, alpha = 1f),
                    textAlign = if (isAlignedEnd) TextAlign.End else TextAlign.Start,
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawWithContent {
                            val l = layout ?: return@drawWithContent
                            val textLength = fullText.length
                            if (textLength == 0) return@drawWithContent
                            val pos = currentPositionMs()
                            var fill = 0f
                            var sylIdx = -1
                            var sylP = 0f
                            for (i in line.syllables.indices) {
                                val syl = line.syllables[i]
                                if (pos < syl.timeMs) break
                                val (cs, ce) = charRanges[i]
                                val linear = if (syl.durationMs <= 0L) 1f
                                else ((pos - syl.timeMs).toFloat() / syl.durationMs).coerceIn(0f, 1f)
                                val inv = 1f - linear
                                val p = 1f - inv * inv * (0.65f + 0.35f * inv)
                                fill = cs + (ce - cs) * p
                                sylIdx = i
                                sylP = p
                                if (p < 1f) break
                            }
                            if (fill <= 0f) return@drawWithContent
                            if (fill >= textLength) {
                                drawContent()
                                return@drawWithContent
                            }

                            val (sCs, sCe) = charRanges[sylIdx]
                            val startIdx = sCs.coerceIn(0, textLength - 1)
                            val lastIdx = (sCe - 1).coerceIn(startIdx, textLength - 1)
                            val sameLine = l.getLineForOffset(startIdx) == l.getLineForOffset(lastIdx)
                            val activeLineIdx: Int
                            val wipeX: Float
                            if (sameLine) {
                                activeLineIdx = l.getLineForOffset(startIdx)
                                val xs = l.getHorizontalPosition(startIdx, true)
                                val xe = if (sCe < textLength && l.getLineForOffset(sCe) == activeLineIdx) {
                                    l.getHorizontalPosition(sCe, true)
                                } else if (isRtl) l.getLineLeft(activeLineIdx) else l.getLineRight(activeLineIdx)
                                wipeX = xs + (xe - xs) * sylP
                            } else {
                                val charIdx = fill.toInt().coerceIn(0, textLength - 1)
                                val frac = fill - charIdx
                                activeLineIdx = l.getLineForOffset(charIdx)
                                val x0 = l.getHorizontalPosition(charIdx, true)
                                val x1 = if (charIdx + 1 < textLength && l.getLineForOffset(charIdx + 1) == activeLineIdx) {
                                    l.getHorizontalPosition(charIdx + 1, true)
                                } else if (isRtl) l.getLineLeft(activeLineIdx) else l.getLineRight(activeLineIdx)
                                wipeX = x0 + (x1 - x0) * frac
                            }

                            val lineTop = l.getLineTop(activeLineIdx)
                            val lineBottom = l.getLineBottom(activeLineIdx)

                            if (lineTop > 0f) {
                                clipRect(left = 0f, top = 0f, right = size.width, bottom = lineTop) {
                                    this@drawWithContent.drawContent()
                                }
                            }
                            if (isRtl) {
                                clipRect(left = wipeX.coerceIn(0f, size.width), top = lineTop, right = size.width, bottom = lineBottom) {
                                    this@drawWithContent.drawContent()
                                }
                            } else {
                                clipRect(left = 0f, top = lineTop, right = wipeX.coerceIn(0f, size.width), bottom = lineBottom) {
                                    this@drawWithContent.drawContent()
                                }
                            }
                        },
                )
            }

            LyricAssistSubLines(
                pronunciation = pronunciation,
                translation = translation,
                isActive = true,
                isBgRow = false,
                alignVisualRight = isRtl xor isAlignedEnd,
                fontScale = lyricsFontScale,
                accentColor = accentColor,
                fontFamily = assistFontFamily,
                lineProgressProvider = activeProgressProvider,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PlainLyricsView(
    plainLyrics: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    lyricsFontScale: Float = 1.0f,
    lyricsTextStyle: LyricsTextStyle = LyricsTextStyle.MATCH_DESIGN,
    translationState: LyricsTranslationUiState = LyricsTranslationUiState(),
) {
    val isRtl = remember(plainLyrics) { isRtlText(plainLyrics) }
    val typography = remember(lyricsTextStyle) {
        resolveLyricsTypography(LyricsUiVersion.CLASSIC, lyricsTextStyle)
    }
    val layoutDirection = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val showPlainAssist = (translationState.showPronunciation && !translationState.plainPronunciation.isNullOrBlank()) ||
        (translationState.showTranslation && !translationState.plainTranslation.isNullOrBlank())
    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        val scrollState = rememberScrollState()
        Column(
            modifier = modifier
                .verticalScroll(scrollState)
                .padding(top = 18.dp, bottom = 96.dp, start = 20.dp, end = 20.dp),
        ) {
            Row(
                modifier = Modifier.padding(bottom = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Filled.SyncDisabled,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = Color.White.copy(alpha = 0.90f),
                )
                Text(
                    "Unsynced lyrics",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.70f),
                )
            }

            if (showPlainAssist) {
                AssistPlainLyricsColumn(
                    plainLyrics = plainLyrics,
                    translationState = translationState,
                    fontScale = lyricsFontScale,
                    accentColor = accentColor,
                    fontFamily = typography.fontFamily,
                    fontStyle = typography.fontStyle,
                    letterSpacingSp = typography.letterSpacingSp,
                    assistFontFamily = typography.assistFontFamily,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                val lineHeight = (36f * lyricsFontScale).sp
                val plainGlassBrush = rememberLiquidGlassActiveInkBrush(
                    lineHeight = lineHeight,
                    accentColor = accentColor,
                    tintMix = 0.12f,
                )
                LyricInkText(
                    text = plainLyrics,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = typography.fontFamily,
                        fontStyle = typography.fontStyle,
                        fontSize = (22f * lyricsFontScale).sp,
                        lineHeight = lineHeight,
                        fontWeight = typography.plainWeight,
                        letterSpacing = typography.letterSpacingSp.sp,
                        brush = plainGlassBrush,
                        alpha = 0.96f,
                    ),
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun EmptyLyricsView(
    isInstrumental: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            Icon(
                imageVector = if (isInstrumental) Icons.Filled.MusicOff else Icons.Filled.Lyrics,
                contentDescription = null,
                modifier = Modifier.size(42.dp),
                tint = Color.White.copy(alpha = 0.90f),
            )

            Text(
                text = if (isInstrumental) "Instrumental" else "No lyrics",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )

            Text(
                text = if (isInstrumental) {
                    "This track has no vocal lyrics."
                } else {
                    "No synced lyrics found for this track."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.70f),
                textAlign = TextAlign.Center,
            )

            if (!isInstrumental) {
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = onRetry,
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Try again")
                }
            }
        }
    }
}

internal data class LyricsUnavailableCopy(
    val title: String,
    val subtitle: String,
    val isError: Boolean,
    val showRetry: Boolean,
)

internal fun LyricsUiState.unavailableCopy(): LyricsUnavailableCopy? = when (this) {
    is LyricsUiState.Empty -> LyricsUnavailableCopy(
        title = "No lyrics",
        subtitle = "No synced lyrics found for this track.",
        isError = false,
        showRetry = true,
    )
    is LyricsUiState.Error -> LyricsUnavailableCopy(
        title = "Couldn't load lyrics",
        subtitle = message.trim().ifEmpty { "Check your connection and try again." },
        isError = true,
        showRetry = true,
    )
    is LyricsUiState.Success -> if (isInstrumental) {
        LyricsUnavailableCopy(
            title = "Instrumental",
            subtitle = "This track has no vocal lyrics.",
            isError = false,
            showRetry = false,
        )
    } else null
    LyricsUiState.Idle, LyricsUiState.Loading -> null
}

@Composable
private fun ErrorLyricsView(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val copy = LyricsUiState.Error(message).unavailableCopy() ?: return
    val errorTint = MaterialTheme.colorScheme.error
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .padding(horizontal = 28.dp)
                .liquidGlassSurface(
                    shape = SquircleShape(24.dp),
                    borderWidth = 0.85.dp,
                    accentTint = errorTint,
                )
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = errorTint,
            )

            Text(
                text = copy.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center,
            )

            Text(
                text = copy.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .liquidGlassSurface(
                        shape = CircleShape,
                        borderWidth = 0.85.dp,
                        accentTint = MaterialTheme.colorScheme.primary,
                        interactive = true,
                        onClick = onRetry,
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Retry",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun LyricsPlaybackControls(
    state: MusicPlayerState,
    currentPositionMs: Long,
    totalDurationMs: Long,
    player: MusicPlayer,
    wavySeekbarEnabled: Boolean = true,
    onToggleFullscreen: (() -> Unit)? = null,
    isFullscreen: Boolean = false,
    lyricsOffsetMs: Long = 0L,
    onOpenLyricsOffset: (() -> Unit)? = null,
    lyricsFontScale: Float = 1.0f,
    onLyricsFontScaleChange: (Float) -> Unit = {},
    translationState: LyricsTranslationUiState = LyricsTranslationUiState(),
    onToggleTranslation: () -> Unit = {},
    onTogglePronunciation: () -> Unit = {},
    onSelectTranslationLang: (String) -> Unit = {},
    onDisableLyricsAssist: () -> Unit = {},
    onRetryTranslation: () -> Unit = {},
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
    modifier: Modifier = Modifier,
) {
    var showFontSlider by rememberSaveable { mutableStateOf(false) }
    var showAssistTray by rememberSaveable { mutableStateOf(false) }

    // This Column performs layout only. It intentionally draws no container.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimatedVisibility(
            visible = showAssistTray,
            enter = fadeIn(tween(150)) + expandVertically(tween(200)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(200)),
        ) {
            LyricsAssistTray(
                translationState = translationState,
                accentColor = primaryColor,
                onToggleTranslation = onToggleTranslation,
                onTogglePronunciation = onTogglePronunciation,
                onSelectTargetLang = onSelectTranslationLang,
                onDisableAssist = {
                    onDisableLyricsAssist()
                    showAssistTray = false
                },
                onRetryTranslation = onRetryTranslation,
                onDismiss = { showAssistTray = false },
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        AnimatedVisibility(
            visible = showFontSlider,
            enter = fadeIn(tween(150)) + expandVertically(tween(200)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(200)),
        ) {
            val fontSliderShape = remember { SquircleShape(20.dp) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .liquidGlassSurface(
                        shape = fontSliderShape,
                        borderWidth = 0.85.dp,
                        accentTint = primaryColor,
                        alphaScale = 1.15f,
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Lyrics size: ${(lyricsFontScale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.90f),
                        )
                        if (lyricsFontScale != 1.0f) {
                            TextButton(
                                onClick = { onLyricsFontScaleChange(1.0f) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(26.dp),
                            ) {
                                Text(
                                    "Reset",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "A",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.70f),
                        )
                        Slider(
                            value = lyricsFontScale,
                            onValueChange = onLyricsFontScaleChange,
                            valueRange = 0.7f..1.5f,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "A",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White.copy(alpha = 0.95f),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenLyricsOffset != null) {
                val isOffsetActive = lyricsOffsetMs != 0L
                LiquidGlassIconButton(
                    onClick = onOpenLyricsOffset,
                    modifier = Modifier.size(44.dp),
                    shape = CircleShape,
                    accentTint = if (isOffsetActive) MaterialTheme.colorScheme.primary else Color.Unspecified,
                    contentDescription = "Sync offset",
                ) {
                    Icon(
                        Icons.Filled.Timer,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (isOffsetActive) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.90f),
                    )
                }

                Spacer(Modifier.width(10.dp))
            }

            LyricsTranslateButton(
                translationState = translationState,
                isExpanded = showAssistTray,
                onClick = {
                    showAssistTray = !showAssistTray
                    if (showAssistTray) showFontSlider = false
                },
                accentColor = MaterialTheme.colorScheme.primary,
                buttonSize = 44.dp,
                iconSize = 21.dp,
            )

            Spacer(Modifier.width(10.dp))

            // Lyrics Font Scale toggle button placed immediately to the LEFT of Full Screen
            val isCustomFont = lyricsFontScale != 1.0f
            LiquidGlassIconButton(
                onClick = {
                    showFontSlider = !showFontSlider
                    if (showFontSlider) showAssistTray = false
                },
                modifier = Modifier.size(44.dp),
                shape = CircleShape,
                accentTint = if (showFontSlider || isCustomFont) MaterialTheme.colorScheme.primary else Color.Unspecified,
                contentDescription = "Adjust lyrics text size",
            ) {
                Icon(
                    Icons.Filled.FormatSize,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = if (showFontSlider || isCustomFont) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.90f),
                )
            }

            if (onToggleFullscreen != null) {
                Spacer(Modifier.width(10.dp))

                LiquidGlassIconButton(
                    onClick = onToggleFullscreen,
                    modifier = Modifier.size(44.dp),
                    shape = CircleShape,
                    accentTint = if (isFullscreen) MaterialTheme.colorScheme.primary else Color.Unspecified,
                    contentDescription = if (isFullscreen) "Exit fullscreen lyrics" else "Fullscreen lyrics",
                ) {
                    Icon(
                        if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = if (isFullscreen) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.90f),
                    )
                }
            }
        }

        if (isFullscreen) return@Column

        // Current-gesture value only; null = finger off, show live position.
        // Keyed by track so a previous song's drag can never leak into this
        // one, and nullable so a press without movement seeks nowhere while a
        // gesture that ends without onValueChangeFinished can't pin the bar.
        val lyricsTrackKey = state.current?.let { it.videoId ?: "${it.artist}|${it.title}" }
        val seekInteraction = remember(lyricsTrackKey) { MutableInteractionSource() }
        var isInteracting by remember(lyricsTrackKey) { mutableStateOf(false) }
        LaunchedEffect(seekInteraction, lyricsTrackKey) {
            var dragCount = 0
            var pressCount = 0
            seekInteraction.interactions.collect { interaction ->
                when (interaction) {
                    is DragInteraction.Start -> dragCount++
                    is DragInteraction.Stop, is DragInteraction.Cancel -> dragCount = maxOf(0, dragCount - 1)
                    is PressInteraction.Press -> pressCount++
                    is PressInteraction.Release, is PressInteraction.Cancel -> pressCount = maxOf(0, pressCount - 1)
                }
                isInteracting = dragCount > 0 || pressCount > 0
            }
        }
        var dragValue by remember(lyricsTrackKey) { mutableStateOf<Float?>(null) }
        var lastSeekValue by remember(lyricsTrackKey) { mutableStateOf<Float?>(null) }
        LaunchedEffect(isInteracting, lyricsTrackKey) {
            if (!isInteracting) {
                delay(120L)
                dragValue = null
                lastSeekValue = null
            }
        }
        LaunchedEffect(dragValue, isInteracting, lyricsTrackKey) {
            if (dragValue != null && !isInteracting) {
                delay(250L)
                dragValue = null
                lastSeekValue = null
            }
        }
        val end = totalDurationMs.coerceAtLeast(1).toFloat()
        val shown = (dragValue ?: currentPositionMs.coerceIn(0, totalDurationMs.coerceAtLeast(0)).toFloat())
            .coerceIn(0f, end)

        if (wavySeekbarEnabled) {
            WavySeekBar(
                positionMs = currentPositionMs,
                durationMs = totalDurationMs,
                isPlaying = state.isPlaying,
                onSeek = player::seekTo,
                isTranslucent = true,
                trackKey = state.current?.let { it.videoId ?: "${it.artist}|${it.title}" },
                showTimeLabels = false,
                modifier = Modifier.fillMaxWidth(),
                primaryColor = primaryColor,
                secondaryColor = secondaryColor,
                tertiaryColor = tertiaryColor,
            )
        } else {
            PlayerProgressSlider(
                value = shown,
                onValueChange = {
                    dragValue = it
                    lastSeekValue = it
                },
                onValueChangeFinished = {
                    // Commit only this gesture's value; no value = no seek.
                    val target = (lastSeekValue ?: dragValue)?.toLong()
                    dragValue = null
                    lastSeekValue = null
                    if (target != null) player.seekTo(target)
                },
                valueRange = 0f..end,
                enabled = totalDurationMs > 0,
                modifier = Modifier.fillMaxWidth(),
                interactionSource = seekInteraction,
                primaryColor = primaryColor,
                tertiaryColor = tertiaryColor,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                formatTime(shown.toLong()),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.85f),
            )
            Text(
                "−${formatTime((totalDurationMs - shown.toLong()).coerceAtLeast(0))}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.85f),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiquidGlassIconButton(
                onClick = player::previous,
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                accentTint = primaryColor,
                contentDescription = "Previous",
            ) {
                Icon(
                    Icons.Filled.SkipPrevious,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }

            Spacer(Modifier.width(28.dp))

            LiquidGlassIconButton(
                onClick = player::togglePlayPause,
                modifier = Modifier.size(56.dp),
                shape = CircleShape,
                accentTint = primaryColor,
                contentDescription = if (state.isPlaying) "Pause" else "Play",
            ) {
                if (state.isBuffering) {
                    ExpressiveInlineLoadingIndicator(
                        size = 24.dp,
                        color = MaterialTheme.colorScheme.onSurface,
                        strokeWidth = 2.5.dp,
                    )
                } else {
                    AnimatedPlayPauseIcon(state.isPlaying, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurface)
                }
            }

            Spacer(Modifier.width(28.dp))

            LiquidGlassIconButton(
                onClick = player::next,
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                accentTint = primaryColor,
                contentDescription = "Next",
            ) {
                Icon(
                    Icons.Filled.SkipNext,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/**
 * Animated pixel scroll for [LazyListState], which only ships instant
 * [LazyListState.scrollBy] and indexed [LazyListState.animateScrollToItem].
 * Ease-out-cubic frame loop so the active-line follow stays smooth instead
 * of jumping. Callers already guard with runCatching.
 */
private suspend fun LazyListState.animateScrollBy(pixels: Float) {
    if (pixels == 0f) return
    var consumed = 0f
    var startNanos = -1L
    var done = false
    while (!done) {
        val target = withFrameNanos { now ->
            if (startNanos < 0L) startNanos = now
            val t = ((now - startNanos) / 350_000_000f).coerceIn(0f, 1f)
            done = t >= 1f
            val eased = 1f - (1f - t) * (1f - t) * (1f - t)
            pixels * eased
        }
        val delta = target - consumed
        val scrolled = scrollBy(delta)
        consumed += scrolled
        if (scrolled == 0f && delta != 0f) {
            break
        }
    }
}
