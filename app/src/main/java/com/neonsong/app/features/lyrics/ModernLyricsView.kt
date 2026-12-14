package com.neonsong.app.features.lyrics

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.neonsong.app.ui.theme.SquircleShape
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SyncDisabled
import com.neonsong.app.data.lyrics.LyricsTranslationUiState
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.local.LyricsTextStyle
import com.neonsong.app.data.local.LyricsUiVersion
import com.neonsong.app.data.lyrics.LyricLine
import com.neonsong.app.data.lyrics.isRtlText
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.playback.MusicPlayerState
import com.neonsong.app.playback.PlaybackProgressState
import com.neonsong.app.ui.common.ExpressiveInlineLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.LiquidGlassCard
import com.neonsong.app.ui.player.AnimatedPlayPauseIcon
import com.neonsong.app.ui.player.PlayerProgressSlider
import com.neonsong.app.ui.player.WavySeekBar
import com.neonsong.app.ui.player.formatTime
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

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
    state.current ?: return

    val progressFlow = progressState ?: player.progressState
    val progressInitial = PlaybackProgressState(positionMs = state.positionMs, durationMs = state.durationMs)
    var showFontSlider by rememberSaveable { mutableStateOf(false) }
    var showAssistTray by rememberSaveable { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = lyricsState,
            transitionSpec = {
                (fadeIn(tween(ExpressiveMotion.Quick)) +
                    scaleIn(ExpressiveMotion.spatialSpring(), initialScale = 0.96f)) togetherWith
                    (fadeOut(tween(ExpressiveMotion.Quick)) +
                        scaleOut(tween(ExpressiveMotion.Quick), targetScale = 0.96f))
            },
            label = "modernLyricsStateContent",
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) { targetState ->
            when (targetState) {
                is LyricsUiState.Loading -> LyricsLoading(Color.White)

                is LyricsUiState.Empty, is LyricsUiState.Error -> {
                    ModernEmptyLyricsView(
                        isInstrumental = false,
                        onRetry = onRetry,
                        loadFailed = targetState is LyricsUiState.Error,
                    )
                }

                is LyricsUiState.Success -> {
                    if (targetState.isInstrumental) {
                        ModernEmptyLyricsView(
                            isInstrumental = true,
                            onRetry = onRetry,
                        )
                    } else if (targetState.isSynced && targetState.lines.isNotEmpty()) {
                        val isWordSynced = targetState.isWordSynced ||
                            remember(targetState.lines) { targetState.lines.any { it.hasSyllables } }
                        val isOverallRtl = remember(targetState.lines) {
                            val meaningful = targetState.lines.filter { it.text.isNotBlank() && it.text != "♪" }
                            if (meaningful.isEmpty()) false
                            else meaningful.count { it.isRtl } > meaningful.size / 2
                        }
                        val isAppleMusic = remember(targetState.source) {
                            targetState.source?.contains("Apple Music", ignoreCase = true) == true
                        }
                        val currentTextStyle = LocalTextStyle.current
                        val isEditorialStage = lyricsStyle == LyricsUiVersion.EDITORIAL_STAGE
                        val typography = remember(lyricsStyle, lyricsTextStyle) {
                            resolveLyricsTypography(lyricsStyle, lyricsTextStyle)
                        }
                        val karaokeNormalStyle = remember(
                            currentTextStyle,
                            isAppleMusic,
                            isWordSynced,
                            lyricsFontScale,
                            isEditorialStage,
                            typography,
                        ) {
                            val baseSize = (if (isEditorialStage) 30f else if (isAppleMusic) 28f else if (isWordSynced) 30f else 28f) * lyricsFontScale
                            currentTextStyle.copy(
                                fontFamily = typography.fontFamily,
                                fontSize = baseSize.sp,
                                lineHeight = (baseSize * 1.32f).sp,
                                fontWeight = typography.primaryWeight,
                                fontStyle = typography.fontStyle,
                                letterSpacing = typography.letterSpacingSp.sp,
                                textMotion = TextMotion.Static,
                            )
                        }
                        val karaokeAccompanimentStyle = remember(
                            currentTextStyle,
                            isAppleMusic,
                            isWordSynced,
                            lyricsFontScale,
                            isEditorialStage,
                            typography,
                        ) {
                            val baseSize = (if (isEditorialStage) 21f else if (isAppleMusic) 20f else if (isWordSynced) 22f else 20f) * lyricsFontScale
                            currentTextStyle.copy(
                                fontFamily = typography.fontFamily,
                                fontSize = baseSize.sp,
                                lineHeight = (baseSize * 1.30f).sp,
                                fontWeight = typography.accompanimentWeight,
                                fontStyle = typography.accompanimentFontStyle,
                                letterSpacing = typography.letterSpacingSp.sp,
                                textMotion = TextMotion.Static,
                            )
                        }

                        val layoutDirection = if (isOverallRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                            SyncedLyricsProgressHost(
                                lines = targetState.lines,
                                isOverallRtl = isOverallRtl,
                                normalStyle = karaokeNormalStyle,
                                accompanimentStyle = karaokeAccompanimentStyle,
                                progressFlow = progressFlow,
                                progressInitial = progressInitial,
                                state = state,
                                player = player,
                                lyricsOffsetMs = lyricsOffsetMs,
                                lyricsStyle = lyricsStyle,
                                assistFontFamily = typography.assistFontFamily,
                                translationState = translationState,
                                lyricsFontScale = lyricsFontScale,
                                reactiveBounceEnabled = reactiveBounceEnabled,
                                primaryColor = primaryColor,
                                secondaryColor = secondaryColor,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else if (!targetState.plainLyrics.isNullOrBlank()) {
                        ModernPlainLyricsView(
                            plainLyrics = targetState.plainLyrics,
                            lyricsFontScale = lyricsFontScale,
                            lyricsStyle = lyricsStyle,
                            lyricsTextStyle = lyricsTextStyle,
                            translationState = translationState,
                            accentColor = primaryColor,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        ModernEmptyLyricsView(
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

        AnimatedVisibility(
            visible = !isFullscreen,
            enter = fadeIn(tween(220)) + expandVertically(tween(260)),
            exit = fadeOut(tween(180)) + shrinkVertically(tween(220)),
        ) {
            ModernLyricsControlsHost(
                state = state,
                progressFlow = progressFlow,
                progressInitial = progressInitial,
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
                showFontSlider = showFontSlider,
                onToggleFontSlider = {
                    showFontSlider = !showFontSlider
                    if (showFontSlider) showAssistTray = false
                },
                showAssistTray = showAssistTray,
                onToggleAssistTray = {
                    showAssistTray = !showAssistTray
                    if (showAssistTray) showFontSlider = false
                },
                onDismissAssistTray = { showAssistTray = false },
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

/**
 * Draw-phase leaf for vocal intro/interlude countdown dots.
 * Reads [currentPositionMs] exclusively inside `drawBehind` so zero 60/120Hz
 * compositions occur during instrumental gaps.
 */
@Composable
private fun VocalCountdownSlot(
    lineTimeMs: Long,
    currentPositionMs: () -> Long,
    primaryColor: Color,
    modifier: Modifier = Modifier,
) {
    val accentDotColor = remember(primaryColor) { lerp(Color.White, primaryColor, 0.38f) }
    val dimDotColor = remember { Color.White.copy(alpha = 0.22f) }

    Box(
        modifier = modifier
            .padding(vertical = 4.dp)
            .width(56.dp)
            .height(18.dp)
            .drawBehind {
                val remainingMs = lineTimeMs - currentPositionMs()
                if (remainingMs !in 1L..3500L) return@drawBehind
                val dotStep = (remainingMs.toFloat() / 1166f).coerceIn(0f, 3f)
                val baseRadius = 4.5.dp.toPx()
                val spacing = 16.dp.toPx()
                val centerY = size.height * 0.5f
                val fadeEnvelope = ((3500f - remainingMs) / 350f).coerceIn(0f, 1f) *
                    (remainingMs / 250f).coerceIn(0f, 1f)

                for (i in 0 until 3) {
                    val dotThreshold = (3 - i).toFloat()
                    val dotActive = dotStep <= dotThreshold
                    val pulse = if (dotActive && dotStep in (dotThreshold - 1f)..dotThreshold) {
                        0.90f + 0.30f * sin((dotThreshold - dotStep) * Math.PI.toFloat())
                    } else 1.0f
                    val color = if (dotActive) accentDotColor else dimDotColor
                    val alpha = (if (dotActive) 0.92f else 0.28f) * fadeEnvelope
                    drawCircle(
                        color = color,
                        radius = baseRadius * pulse,
                        center = Offset(x = baseRadius * 1.4f + i * spacing, y = centerY),
                        alpha = alpha,
                    )
                }
            },
    )
}

@Composable
private fun ModernSyncedLyricsList(
    lines: List<LyricLine>,
    isOverallRtl: Boolean,
    normalStyle: TextStyle,
    accompanimentStyle: TextStyle,
    currentPositionMs: () -> Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    lyricsStyle: LyricsUiVersion = LyricsUiVersion.MODERN,
    assistFontFamily: FontFamily = FontFamily.Default,
    translationState: LyricsTranslationUiState = LyricsTranslationUiState(),
    lyricsFontScale: Float = 1f,
    primaryColor: Color,
    secondaryColor: Color,
    reactiveBounceEnabled: Boolean = true,
    beatBounceState: androidx.compose.runtime.State<Float>? = null,
    modifier: Modifier = Modifier,
) {
    val isAuroraPill = lyricsStyle == LyricsUiVersion.AURORA_PILL
    val isEditorialStage = lyricsStyle == LyricsUiVersion.EDITORIAL_STAGE
    val isFocus = lyricsStyle == LyricsUiVersion.FOCUS_GLASS
    val glass = LocalLiquidGlass.current
    val targetYRatio = if (isEditorialStage || isFocus) 0.34f else 0.28f
    val sideInset = when {
        isAuroraPill -> 16.dp
        isFocus -> 26.dp
        else -> 24.dp
    }

    val listState = rememberLazyListState()
    var userScrolledTime by remember { mutableLongStateOf(0L) }
    val currentPositionMsState by rememberUpdatedState(currentPositionMs)

    val activeIndex by remember(lines) {
        derivedStateOf { activeLineIndex(lines, currentPositionMsState()) }
    }

    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(isDragged) {
        if (isDragged) {
            userScrolledTime = System.currentTimeMillis()
        }
    }

    val scrollEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    LaunchedEffect(activeIndex, isPlaying, targetYRatio) {
        val timeSinceUserScroll = System.currentTimeMillis() - userScrolledTime
        if (timeSinceUserScroll > 2200L && activeIndex in lines.indices) {
            runCatching {
                val layoutInfo = listState.layoutInfo
                val viewportHeight = layoutInfo.viewportSize.height
                val targetItem = layoutInfo.visibleItemsInfo.find { it.index == activeIndex }
                if (targetItem != null && viewportHeight > 0) {
                    val targetY = (viewportHeight * targetYRatio).toInt()
                    val delta = (targetItem.offset - targetY).toFloat()
                    if (abs(delta) > 3f) {
                        listState.animateScrollBy(
                            value = delta,
                            animationSpec = tween(durationMillis = 520, easing = scrollEasing),
                        )
                    }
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
            top = if (isEditorialStage) 22.dp else 18.dp,
            bottom = 112.dp,
            start = sideInset,
            end = sideInset,
        ),
        verticalArrangement = Arrangement.spacedBy(if (isAuroraPill || isFocus) 6.dp else if (isEditorialStage) 16.dp else 10.dp),
    ) {
        itemsIndexed(
            items = lines,
            key = { index, line -> "$index:${line.timeMs}" },
            contentType = { _, _ -> "modern_lyric_line" },
        ) { index, line ->
            val isActive = index == activeIndex
            val isPast = activeIndex >= 0 && index < activeIndex
            val distance = abs(index - activeIndex)
            val isBgRow = line.syllables.isNotEmpty() && line.syllables.all { it.isBackground }
            val isDuetRight = line.vocalist == 1 && !isBgRow
            val alignEnd = !isEditorialStage && (isDuetRight || isBgRow)
            val rowPronunciation = resolveRowPronunciation(line, index, translationState)
                ?.takeIf { translationState.showPronunciation || isActive }
            val rowTranslation = resolveRowTranslation(line, index, translationState)
            val nextLineTimeMs = lines.getOrNull(index + 1)?.timeMs
            val isLineRtl = remember(line, isOverallRtl) {
                line.isRtl || (isOverallRtl && (line.text.isBlank() || line.text == "♪"))
            }

            val scaleTarget = when {
                isFocus -> 1f
                isEditorialStage -> if (isActive) 1.025f else 0.99f
                isAuroraPill -> if (isActive) 1.02f else 0.99f
                else -> if (isActive) 1.02f else 1f
            }
            val scale = animateFloatAsState(
                targetValue = scaleTarget,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 320f),
                label = "modernLyricScale_$index",
            )
            val alphaTarget = if (isEditorialStage) {
                if (isActive) 1f else if (distance == 1) 0.76f else 0.60f
            } else {
                if (isActive) 1f else if (distance == 1) 0.82f else if (isPast) 0.61f else 0.65f
            }
            val alpha = animateFloatAsState(
                targetValue = alphaTarget,
                animationSpec = tween(240, easing = FastOutSlowInEasing),
                label = "modernLyricAlpha_$index",
            )
            // Check gap statically (without reading currentPositionMs() here!)
            val isUpcoming = (activeIndex < 0 && index == 0) || (index == activeIndex + 1)
            val prevEndMs = if (index > 0) {
                val prev = lines[index - 1]
                prev.timeMs + prev.durationMs.coerceAtLeast(0L)
            } else 0L
            val gapMs = line.timeMs - prevEndMs

            if (isUpcoming && isPlaying && gapMs >= 4500L) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = if (isEditorialStage) Alignment.Center else if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    VocalCountdownSlot(
                        lineTimeMs = line.timeMs,
                        currentPositionMs = currentPositionMs,
                        primaryColor = if (isDuetRight) secondaryColor else primaryColor,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
            }

            val lineLayoutDirection = if (isLineRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
            val pivotX = if (isEditorialStage) 0.5f else if (isLineRtl xor alignEnd) 1f else 0f
            val rowAccentColor = if (isDuetRight) secondaryColor else primaryColor
            CompositionLocalProvider(LocalLayoutDirection provides lineLayoutDirection) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val activeBeat = if (isActive && reactiveBounceEnabled && isPlaying) {
                                beatBounceState?.value?.coerceIn(0f, 1f) ?: 0f
                            } else 0f
                            val bounceScale = 1f + activeBeat * 0.042f
                            transformOrigin = TransformOrigin(pivotX, 0.5f)
                            scaleX = scale.value * bounceScale
                            scaleY = scale.value * bounceScale
                            translationY = -(activeBeat * 2.5.dp.toPx())
                            this.alpha = alpha.value * if (isBgRow) (if (isActive) 0.88f else 0.55f) else 1f
                        }
                        .then(
                            if (isAuroraPill) {
                                Modifier.auroraSpotlight(isActive, rowAccentColor, secondaryColor, glass)
                            } else if (isFocus && isActive) {
                                Modifier.focusVerseMarker(rowAccentColor, alignEnd, glass)
                            } else Modifier,
                        )
                        .clickable { onSeek(line.timeMs) }
                        .heightIn(min = 48.dp)
                        .padding(
                            horizontal = if (isAuroraPill || isFocus) 16.dp else 0.dp,
                            vertical = if (isAuroraPill) 11.dp else 2.dp,
                        ),
                    contentAlignment = if (isEditorialStage) Alignment.Center else if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    val fontStyle = if (isBgRow) accompanimentStyle else normalStyle
                    ModernWordByWordLine(
                        line = line,
                        nextLineTimeMs = nextLineTimeMs,
                        currentPositionMs = currentPositionMs,
                        isActive = isActive,
                        activeColor = Color.White,
                        inactiveColor = Color.White.copy(alpha = 0.52f),
                        accentGlowColor = rowAccentColor,
                        fontStyle = fontStyle,
                        isRtl = isLineRtl,
                        isAlignedEnd = alignEnd,
                        isCentered = isEditorialStage,
                        showProgressBeam = isEditorialStage,
                        wholeLineFocus = isFocus,
                        pronunciation = rowPronunciation,
                        translation = rowTranslation,
                        assistFontFamily = assistFontFamily,
                        fontScale = lyricsFontScale,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModernWordByWordLine(
    line: LyricLine,
    nextLineTimeMs: Long? = null,
    currentPositionMs: () -> Long,
    isActive: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    accentGlowColor: Color,
    fontStyle: TextStyle,
    isRtl: Boolean = false,
    isAlignedEnd: Boolean = false,
    isCentered: Boolean = false,
    showProgressBeam: Boolean = false,
    wholeLineFocus: Boolean = false,
    pronunciation: String? = null,
    translation: String? = null,
    assistFontFamily: FontFamily = FontFamily.Default,
    fontScale: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val lineLayoutDirection = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val rowTextAlign = when {
        isCentered -> TextAlign.Center
        isAlignedEnd -> TextAlign.End
        else -> TextAlign.Start
    }
    val columnHorizAlign = when {
        isCentered -> Alignment.CenterHorizontally
        isAlignedEnd -> Alignment.End
        else -> Alignment.Start
    }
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

    val density = LocalDensity.current
    val featherPx = remember(density) { with(density) { 18.dp.toPx() } }
    val activeGlassBrush = rememberLiquidGlassActiveInkBrush(accentGlowColor, fontStyle.lineHeight)
    val restingGlassBrush = rememberLiquidGlassRestingInkBrush(accentGlowColor, fontStyle.lineHeight)
    val focusMix by animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "lyricFocusMix",
    )

    CompositionLocalProvider(LocalLayoutDirection provides lineLayoutDirection) {
        if (!line.hasSyllables) {
            val lineText = remember(line.text) { line.text.ifBlank { "♪" } }
            var lineLayout by remember(lineText) { mutableStateOf<TextLayoutResult?>(null) }
            Column(
                modifier = modifier.fillMaxWidth(),
                horizontalAlignment = columnHorizAlign,
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    LyricInkText(
                        text = lineText,
                        style = fontStyle.copy(
                            brush = if (wholeLineFocus && isActive) activeGlassBrush else restingGlassBrush,
                            alpha = if (wholeLineFocus) 1f else 0.86f + 0.14f * focusMix,
                        ),
                        textAlign = rowTextAlign,
                        onTextLayout = { if (!wholeLineFocus) lineLayout = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!wholeLineFocus && (activeProgressProvider != null || focusMix > 0.01f)) {
                        LyricInkText(
                            text = lineText,
                            style = fontStyle.copy(
                                brush = activeGlassBrush,
                                alpha = focusMix,
                            ),
                            textAlign = rowTextAlign,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                .drawWithCache {
                                    val fWidth = featherPx.coerceAtLeast(1f)
                                    val featherBrush = Brush.horizontalGradient(
                                        colorStops = if (isRtl) {
                                            arrayOf(0f to Color.Transparent, 1f to Color.Black)
                                        } else {
                                            arrayOf(0f to Color.Black, 1f to Color.Transparent)
                                        },
                                        startX = 0f,
                                        endX = fWidth,
                                    )
                                    onDrawWithContent {
                                        val l = lineLayout ?: return@onDrawWithContent
                                        val raw = activeProgressProvider?.invoke()?.coerceIn(0f, 1f) ?: 1f
                                        if (raw <= 0f) return@onDrawWithContent
                                        val p = (raw * raw * (3f - 2f * raw)).coerceIn(0f, 1f)
                                        if (p >= 0.995f) {
                                            drawContent()
                                            return@onDrawWithContent
                                        }
                                        val lc = l.lineCount
                                        if (lc <= 0) return@onDrawWithContent
                                        var totalSpan = 0f
                                        for (i in 0 until lc) {
                                            totalSpan += (l.getLineRight(i) - l.getLineLeft(i)).coerceAtLeast(1f)
                                        }
                                        if (totalSpan <= 0f) return@onDrawWithContent
                                        var rem = p * totalSpan
                                        for (i in 0 until lc) {
                                            val left = l.getLineLeft(i)
                                            val right = l.getLineRight(i)
                                            val span = (right - left).coerceAtLeast(1f)
                                            val top = l.getLineTop(i)
                                            val bottom = l.getLineBottom(i)
                                            val lh = (bottom - top).coerceAtLeast(1f)
                                            if (rem >= span) {
                                                clipRect(0f, top, size.width, bottom) {
                                                    this@onDrawWithContent.drawContent()
                                                }
                                                rem -= span
                                            } else {
                                                val frac = (rem / span).coerceIn(0f, 1f)
                                                if (frac > 0f) {
                                                    if (isRtl) {
                                                        val wipeLeft = (right - span * frac).coerceIn(0f, size.width)
                                                        val solidStart = (wipeLeft + fWidth).coerceAtMost(size.width)
                                                        clipRect(wipeLeft, top, size.width, bottom) {
                                                            this@onDrawWithContent.drawContent()
                                                        }
                                                        if (solidStart > wipeLeft) {
                                                            translate(left = wipeLeft, top = top) {
                                                                drawRect(
                                                                    brush = featherBrush,
                                                                    topLeft = Offset.Zero,
                                                                    size = Size((solidStart - wipeLeft).coerceAtMost(fWidth), lh),
                                                                    blendMode = BlendMode.DstIn,
                                                                )
                                                            }
                                                        }
                                                    } else {
                                                        val wipeRight = (left + span * frac).coerceIn(0f, size.width)
                                                        val featherStart = (wipeRight - fWidth).coerceAtLeast(0f)
                                                        clipRect(0f, top, wipeRight, bottom) {
                                                            this@onDrawWithContent.drawContent()
                                                        }
                                                        if (wipeRight > featherStart) {
                                                            translate(left = featherStart, top = top) {
                                                                drawRect(
                                                                    brush = featherBrush,
                                                                    topLeft = Offset.Zero,
                                                                    size = Size((wipeRight - featherStart).coerceAtMost(fWidth), lh),
                                                                    blendMode = BlendMode.DstIn,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                                break
                                            }
                                        }
                                    }
                                },
                        )
                    }
                }
                LyricAssistSubLines(
                    pronunciation = pronunciation,
                    translation = translation,
                    isActive = isActive,
                    isBgRow = false,
                    alignVisualRight = isRtl xor isAlignedEnd,
                    alignCenter = isCentered,
                    fontScale = fontScale,
                    accentColor = accentGlowColor,
                    fontFamily = assistFontFamily,
                    lineProgressProvider = if (wholeLineFocus) null else activeProgressProvider,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showProgressBeam && (isActive || focusMix > 0.02f)) {
                    EditorialStageProgressBeam(
                        focusMix = focusMix,
                        isRtl = isRtl,
                        accentColor = accentGlowColor,
                        progressProvider = activeProgressProvider,
                    )
                }
            }
            return@CompositionLocalProvider
        }

        if (!isActive) {
            val lineText = remember(line.text) { line.text.ifBlank { "♪" } }
            Column(
                modifier = modifier.fillMaxWidth(),
                horizontalAlignment = columnHorizAlign,
            ) {
                LyricInkText(
                    text = lineText,
                    style = fontStyle.copy(brush = restingGlassBrush, alpha = 0.90f),
                    textAlign = rowTextAlign,
                    modifier = Modifier.fillMaxWidth(),
                )
                LyricAssistSubLines(
                    pronunciation = pronunciation,
                    translation = translation,
                    isActive = false,
                    isBgRow = false,
                    alignVisualRight = isRtl xor isAlignedEnd,
                    alignCenter = isCentered,
                    fontScale = fontScale,
                    accentColor = accentGlowColor,
                    fontFamily = assistFontFamily,
                    lineProgressProvider = null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            return@CompositionLocalProvider
        }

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
            horizontalAlignment = columnHorizAlign,
        ) {
            // Smooth Feathered Single-Pass GPU Ink Wipe (Zero per-frame Brush allocations!)
            Box(modifier = Modifier.fillMaxWidth()) {
                LyricInkText(
                    text = fullText,
                    style = fontStyle.copy(brush = restingGlassBrush, alpha = 0.80f),
                    textAlign = rowTextAlign,
                    onTextLayout = { layout = it },
                    modifier = Modifier.fillMaxWidth(),
                )
                LyricInkText(
                    text = fullText,
                    style = fontStyle.copy(brush = activeGlassBrush, alpha = 1f),
                    textAlign = rowTextAlign,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithCache {
                            val fWidth = featherPx.coerceAtLeast(1f)
                            val featherBrush = Brush.horizontalGradient(
                                colorStops = if (isRtl) {
                                    arrayOf(0f to Color.Transparent, 1f to Color.Black)
                                } else {
                                    arrayOf(0f to Color.Black, 1f to Color.Transparent)
                                },
                                startX = 0f,
                                endX = fWidth,
                            )
                            onDrawWithContent {
                                val l = layout ?: return@onDrawWithContent
                                val textLength = fullText.length
                                if (textLength == 0) return@onDrawWithContent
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
                                    val p = (linear * linear * (3f - 2f * linear)).coerceIn(0f, 1f)
                                    fill = cs + (ce - cs) * p
                                    sylIdx = i
                                    sylP = p
                                    if (p < 1f) break
                                }
                                if (fill <= 0f) return@onDrawWithContent
                                if (fill >= textLength) {
                                    drawContent()
                                    return@onDrawWithContent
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
                                val lineHeight = (lineBottom - lineTop).coerceAtLeast(1f)

                                if (lineTop > 0f) {
                                    clipRect(left = 0f, top = 0f, right = size.width, bottom = lineTop) {
                                        this@onDrawWithContent.drawContent()
                                    }
                                }

                                if (isRtl) {
                                    val clampedLeft = wipeX.coerceIn(0f, size.width)
                                    val solidStart = (clampedLeft + fWidth).coerceAtMost(size.width)
                                    clipRect(left = clampedLeft, top = lineTop, right = size.width, bottom = lineBottom) {
                                        this@onDrawWithContent.drawContent()
                                    }
                                    if (solidStart > clampedLeft) {
                                        translate(left = clampedLeft, top = lineTop) {
                                            drawRect(
                                                brush = featherBrush,
                                                topLeft = Offset.Zero,
                                                size = Size((solidStart - clampedLeft).coerceAtMost(fWidth), lineHeight),
                                                blendMode = BlendMode.DstIn,
                                            )
                                        }
                                    }
                                } else {
                                    val clampedRight = wipeX.coerceIn(0f, size.width)
                                    val featherStart = (clampedRight - fWidth).coerceAtLeast(0f)
                                    clipRect(left = 0f, top = lineTop, right = clampedRight, bottom = lineBottom) {
                                        this@onDrawWithContent.drawContent()
                                    }
                                    if (clampedRight > featherStart) {
                                        translate(left = featherStart, top = lineTop) {
                                            drawRect(
                                                brush = featherBrush,
                                                topLeft = Offset.Zero,
                                                size = Size((clampedRight - featherStart).coerceAtMost(fWidth), lineHeight),
                                                blendMode = BlendMode.DstIn,
                                            )
                                        }
                                    }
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
                alignCenter = isCentered,
                fontScale = fontScale,
                accentColor = accentGlowColor,
                fontFamily = assistFontFamily,
                lineProgressProvider = activeProgressProvider,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showProgressBeam && (isActive || focusMix > 0.02f)) {
                EditorialStageProgressBeam(
                    focusMix = focusMix,
                    isRtl = isRtl,
                    accentColor = accentGlowColor,
                    progressProvider = activeProgressProvider,
                )
            }
        }
    }
}

/**
 * Draw-phase accent tempo beam for [LyricsUiVersion.EDITORIAL_STAGE].
 * Reads [progressProvider] only inside [drawBehind] with remembered gradient brushes.
 */
@Composable
private fun EditorialStageProgressBeam(
    focusMix: Float,
    isRtl: Boolean,
    accentColor: Color,
    progressProvider: (() -> Float)?,
) {
    val beamBrush = remember(accentColor) {
        Brush.horizontalGradient(
            listOf(
                lerp(Color.White, accentColor, 0.35f),
                accentColor,
            ),
        )
    }
    val trackColor = remember { Color.White }
    Box(
        modifier = Modifier
            .padding(top = 10.dp)
            .fillMaxWidth(0.52f)
            .height(3.dp)
            .drawBehind {
                val r = size.height * 0.5f
                val corner = CornerRadius(r, r)
                drawRoundRect(
                    color = trackColor,
                    cornerRadius = corner,
                    alpha = 0.14f * focusMix,
                )
                val raw = progressProvider?.invoke()?.coerceIn(0f, 1f) ?: 1f
                if (raw <= 0f) return@drawBehind
                val eased = (raw * raw * (3f - 2f * raw)).coerceIn(0f, 1f)
                val fillW = (size.width * eased).coerceAtLeast(size.height)
                val startX = if (isRtl) size.width - fillW else 0f
                drawRoundRect(
                    brush = beamBrush,
                    topLeft = Offset(startX, 0f),
                    size = Size(fillW, size.height),
                    cornerRadius = corner,
                    alpha = 0.92f * focusMix,
                )
            },
    )
}

@Composable
private fun Modifier.auroraSpotlight(active: Boolean, accent: Color, secondary: Color, glass: Boolean): Modifier {
    val opacity = animateFloatAsState(if (active) 1f else 0f, tween(220), label = "auroraSpotlight")
    return drawWithCache {
        val radius = CornerRadius(22.dp.toPx())
        val fill = if (glass) Brush.linearGradient(
            listOf(accent.copy(alpha = 0.17f), secondary.copy(alpha = 0.10f), Color.White.copy(alpha = 0.04f)),
        ) else null
        val edge = lerp(Color.White, accent, 0.35f).copy(alpha = 0.25f)
        val stroke = Stroke(width = 0.75.dp.toPx())
        onDrawBehind {
            val alpha = opacity.value
            if (alpha > 0f) {
                if (fill != null) {
                    drawRoundRect(fill, cornerRadius = radius, alpha = alpha)
                    drawRoundRect(edge, cornerRadius = radius, alpha = alpha, style = stroke)
                } else {
                    drawRoundRect(Color(0xFF292C33), cornerRadius = radius, alpha = alpha)
                }
            }
        }
    }
}

private fun Modifier.focusVerseMarker(accent: Color, alignEnd: Boolean, glass: Boolean) = drawBehind {
    if (glass) {
        drawRoundRect(accent.copy(alpha = 0.07f), cornerRadius = CornerRadius(12.dp.toPx()))
    }
    val width = 3.dp.toPx()
    val height = 26.dp.toPx().coerceAtMost(size.height)
    val right = (layoutDirection == LayoutDirection.Rtl) xor alignEnd
    drawRoundRect(
        color = lerp(Color.White, accent, 0.42f),
        topLeft = Offset(if (right) size.width - width else 0f, (size.height - height) / 2f),
        size = Size(width, height),
        cornerRadius = CornerRadius(width / 2f),
    )
}

@Composable
private fun ModernPlainLyricsView(
    plainLyrics: String,
    lyricsFontScale: Float = 1f,
    lyricsStyle: LyricsUiVersion = LyricsUiVersion.MODERN,
    lyricsTextStyle: LyricsTextStyle = LyricsTextStyle.MATCH_DESIGN,
    translationState: LyricsTranslationUiState = LyricsTranslationUiState(),
    accentColor: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    val isRtl = remember(plainLyrics) { isRtlText(plainLyrics) }
    val isEditorialStage = lyricsStyle == LyricsUiVersion.EDITORIAL_STAGE
    val isFocus = lyricsStyle == LyricsUiVersion.FOCUS_GLASS
    val isAuroraPill = lyricsStyle == LyricsUiVersion.AURORA_PILL
    val typography = remember(lyricsStyle, lyricsTextStyle) {
        resolveLyricsTypography(lyricsStyle, lyricsTextStyle)
    }
    val layoutDirection = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val showPlainAssist = (translationState.showPronunciation && !translationState.plainPronunciation.isNullOrBlank()) ||
        (translationState.showTranslation && !translationState.plainTranslation.isNullOrBlank())
    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        val scrollState = rememberScrollState()
        Column(
            modifier = modifier
                .verticalScroll(scrollState)
                .padding(vertical = 18.dp, horizontal = if (isFocus) 32.dp else 24.dp)
                .padding(bottom = 78.dp)
                .then(
                    if (isAuroraPill) {
                        Modifier
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp))
                            .padding(horizontal = 18.dp, vertical = 18.dp)
                    } else Modifier,
                ),
            horizontalAlignment = if (isEditorialStage) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text(
                text = "Unsynced lyrics",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.54f),
                textAlign = if (isEditorialStage) TextAlign.Center else TextAlign.Start,
                modifier = Modifier.padding(bottom = 14.dp),
            )

            if (showPlainAssist) {
                AssistPlainLyricsColumn(
                    plainLyrics = plainLyrics,
                    translationState = translationState,
                    fontScale = lyricsFontScale,
                    alignCenter = isEditorialStage,
                    accentColor = accentColor,
                    fontFamily = typography.fontFamily,
                    fontStyle = typography.fontStyle,
                    letterSpacingSp = typography.letterSpacingSp,
                    assistFontFamily = typography.assistFontFamily,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                val lineHeight = (38f * lyricsFontScale).sp
                val plainGlassBrush = rememberLiquidGlassActiveInkBrush(accentColor, lineHeight, tintMix = 0.12f)
                LyricInkText(
                    text = plainLyrics,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = typography.fontFamily,
                        fontStyle = typography.fontStyle,
                        fontSize = ((if (isFocus) 22f else 24f) * lyricsFontScale).sp,
                        lineHeight = lineHeight,
                        fontWeight = typography.plainWeight,
                        letterSpacing = typography.letterSpacingSp.sp,
                        brush = plainGlassBrush,
                        alpha = 0.96f,
                    ),
                    textAlign = if (isEditorialStage) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun LyricsLoading(ink: Color) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(420)) }
    Box(Modifier.fillMaxSize().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveInlineLoadingIndicator(size = 20.dp, strokeWidth = 2.dp, color = ink)
                Text("Finding lyrics…", color = ink, style = MaterialTheme.typography.titleMedium)
            }
            listOf(0.84f, 0.6f, 0.92f, 0.72f).forEachIndexed { index, fraction ->
                Box(
                    Modifier.fillMaxWidth(fraction).height(18.dp)
                        .graphicsLayer {
                            alpha = (reveal.value * 1.6f - index * 0.2f).coerceIn(0f, 1f)
                            translationY = (1f - alpha) * 8.dp.toPx()
                        }
                        .background(ink.copy(alpha = 0.19f - index * 0.035f), CircleShape),
                )
            }
        }
    }
}

@Composable
private fun ModernEmptyLyricsView(
    isInstrumental: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    loadFailed: Boolean = false,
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
                text = when {
                    loadFailed -> "Couldn’t load lyrics"
                    isInstrumental -> "Instrumental"
                    else -> "No lyrics"
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )

            Text(
                text = when {
                    loadFailed -> "Check your connection and try again."
                    isInstrumental -> "This track has no vocal lyrics."
                    else -> "No lyrics found for this track."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.70f),
                textAlign = TextAlign.Center,
            )

            if (!isInstrumental) {
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onRetry) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Try again")
                }
            }
        }
    }
}

@Composable
private fun SyncedLyricsProgressHost(
    lines: List<LyricLine>,
    isOverallRtl: Boolean,
    normalStyle: TextStyle,
    accompanimentStyle: TextStyle,
    progressFlow: StateFlow<PlaybackProgressState>,
    progressInitial: PlaybackProgressState,
    state: MusicPlayerState,
    player: MusicPlayer,
    lyricsOffsetMs: Long = 0L,
    lyricsStyle: LyricsUiVersion = LyricsUiVersion.MODERN,
    assistFontFamily: FontFamily = FontFamily.Default,
    primaryColor: Color,
    secondaryColor: Color,
    translationState: LyricsTranslationUiState = LyricsTranslationUiState(),
    lyricsFontScale: Float = 1f,
    reactiveBounceEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val offsetState by rememberUpdatedState(lyricsOffsetMs)
    val speedState by rememberUpdatedState(state.speed.coerceIn(0.5f, 2f))
    val framePositionMs = remember { mutableLongStateOf(progressInitial.positionMs) }
    val hasAnySyllables = remember(lines) { lines.any { it.hasSyllables } }
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val isResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)

    val needsInterpolatedClock = lyricsStyle != LyricsUiVersion.FOCUS_GLASS || hasAnySyllables
    LaunchedEffect(progressFlow, state.isPlaying, lines, isResumed, needsInterpolatedClock) {
        if (!isResumed) return@LaunchedEffect

        if (!state.isPlaying || lines.isEmpty() || !needsInterpolatedClock) {
            progressFlow.collect { framePositionMs.longValue = it.positionMs }
            return@LaunchedEffect
        }

        var latestSampleMs = progressFlow.value.positionMs
        val collectorJob = launch {
            progressFlow.collect { latestSampleMs = it.positionMs }
        }
        try {
            var lastSample = latestSampleMs
            var sampleFrameNanos = -1L
            var lastFrameNanos = -1L
            var display = latestSampleMs.toDouble()
            while (true) {
                withFrameNanos { now ->
                    val sample = latestSampleMs
                    val spd = speedState.toDouble()
                    if (sample != lastSample || sampleFrameNanos < 0L) {
                        lastSample = sample
                        sampleFrameNanos = now
                    }
                    val target = sample + (((now - sampleFrameNanos) / 1_000_000.0) * spd).coerceAtMost(240.0)
                    val frameDt = if (lastFrameNanos < 0L) 0.0 else ((now - lastFrameNanos) / 1_000_000.0) * spd
                    lastFrameNanos = now
                    val predicted = display + frameDt
                    val err = target - predicted
                    display = if (abs(err) > 180.0) target else (predicted + err * 0.22)
                    framePositionMs.longValue = display.toLong()
                }
            }
        } finally {
            collectorJob.cancel()
        }
    }

    val currentPosition: () -> Long = remember {
        { framePositionMs.longValue + offsetState }
    }
    val onSeekLine = remember(player) {
        { lineTimeMs: Long ->
            player.seekTo((lineTimeMs - offsetState).coerceAtLeast(0L))
        }
    }
    val beatBounceState = com.neonsong.app.ui.common.rememberMusicBeatState(
        player = player,
        enabled = reactiveBounceEnabled && state.isPlaying && !state.isBuffering && isResumed,
    )

    ModernSyncedLyricsList(
        lines = lines,
        isOverallRtl = isOverallRtl,
        normalStyle = normalStyle,
        accompanimentStyle = accompanimentStyle,
        currentPositionMs = currentPosition,
        isPlaying = state.isPlaying,
        onSeek = onSeekLine,
        lyricsStyle = lyricsStyle,
        assistFontFamily = assistFontFamily,
        translationState = translationState,
        lyricsFontScale = lyricsFontScale,
        primaryColor = primaryColor,
        secondaryColor = secondaryColor,
        reactiveBounceEnabled = reactiveBounceEnabled,
        beatBounceState = beatBounceState,
        modifier = modifier,
    )
}

private fun karaokeAccompanimentStyleOr(style: TextStyle): TextStyle = style

@Composable
private fun ModernLyricsControlsHost(
    state: MusicPlayerState,
    progressFlow: StateFlow<PlaybackProgressState>,
    progressInitial: PlaybackProgressState,
    player: MusicPlayer,
    wavySeekbarEnabled: Boolean = true,
    onToggleFullscreen: (() -> Unit)? = null,
    isFullscreen: Boolean = false,
    lyricsOffsetMs: Long = 0L,
    onOpenLyricsOffset: (() -> Unit)? = null,
    lyricsFontScale: Float = 1f,
    onLyricsFontScaleChange: (Float) -> Unit = {},
    translationState: LyricsTranslationUiState = LyricsTranslationUiState(),
    onToggleTranslation: () -> Unit = {},
    onTogglePronunciation: () -> Unit = {},
    onSelectTranslationLang: (String) -> Unit = {},
    onDisableLyricsAssist: () -> Unit = {},
    onRetryTranslation: () -> Unit = {},
    showFontSlider: Boolean = false,
    onToggleFontSlider: () -> Unit = {},
    showAssistTray: Boolean = false,
    onToggleAssistTray: () -> Unit = {},
    onDismissAssistTray: () -> Unit = {},
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
    modifier: Modifier = Modifier,
) {
    ModernLyricsControls(
        state = state,
        progressFlow = progressFlow,
        progressInitial = progressInitial,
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
        showFontSlider = showFontSlider,
        onToggleFontSlider = onToggleFontSlider,
        showAssistTray = showAssistTray,
        onToggleAssistTray = onToggleAssistTray,
        onDismissAssistTray = onDismissAssistTray,
        primaryColor = primaryColor,
        secondaryColor = secondaryColor,
        tertiaryColor = tertiaryColor,
        modifier = modifier,
    )
}

@Composable
private fun ModernLyricsControls(
    state: MusicPlayerState,
    progressFlow: StateFlow<PlaybackProgressState>,
    progressInitial: PlaybackProgressState,
    player: MusicPlayer,
    wavySeekbarEnabled: Boolean = true,
    onToggleFullscreen: (() -> Unit)? = null,
    isFullscreen: Boolean = false,
    lyricsOffsetMs: Long = 0L,
    onOpenLyricsOffset: (() -> Unit)? = null,
    lyricsFontScale: Float = 1f,
    onLyricsFontScaleChange: (Float) -> Unit = {},
    translationState: LyricsTranslationUiState = LyricsTranslationUiState(),
    onToggleTranslation: () -> Unit = {},
    onTogglePronunciation: () -> Unit = {},
    onSelectTranslationLang: (String) -> Unit = {},
    onDisableLyricsAssist: () -> Unit = {},
    onRetryTranslation: () -> Unit = {},
    showFontSlider: Boolean = false,
    onToggleFontSlider: () -> Unit = {},
    showAssistTray: Boolean = false,
    onToggleAssistTray: () -> Unit = {},
    onDismissAssistTray: () -> Unit = {},
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
    modifier: Modifier = Modifier,
) {

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimatedVisibility(
            visible = showAssistTray,
            enter = fadeIn(tween(180)) + expandVertically(spring(dampingRatio = 0.86f, stiffness = 360f)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(180)),
        ) {
            LyricsAssistTray(
                translationState = translationState,
                accentColor = primaryColor,
                onToggleTranslation = onToggleTranslation,
                onTogglePronunciation = onTogglePronunciation,
                onSelectTargetLang = onSelectTranslationLang,
                onDisableAssist = {
                    onDisableLyricsAssist()
                    onDismissAssistTray()
                },
                onRetryTranslation = onRetryTranslation,
                onDismiss = onDismissAssistTray,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        AnimatedVisibility(
            visible = showFontSlider,
            enter = fadeIn(tween(150)) + expandVertically(tween(200)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(200)),
        ) {
            LiquidGlassCard(
                shape = SquircleShape(20.dp),
                accentTint = primaryColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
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
                                    color = primaryColor,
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

        if (isFullscreen) {
            return@Column
        }

        val lyricsTrackKey = state.current?.let { it.videoId ?: "${it.artist}|${it.title}" }

        // Compact Apple-style Translate button neatly anchored directly above the Wavy Seekbar.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LyricsTranslateButton(
                translationState = translationState,
                isExpanded = showAssistTray,
                onClick = onToggleAssistTray,
                accentColor = primaryColor,
                buttonSize = 34.dp,
                iconSize = 17.dp,
            )
        }

        LyricsSeekbarSlot(
            progressFlow = progressFlow,
            progressInitial = progressInitial,
            fallbackDurationMs = state.durationMs,
            isPlaying = state.isPlaying,
            wavySeekbarEnabled = wavySeekbarEnabled,
            trackKey = lyricsTrackKey,
            onSeek = player::seekTo,
            primaryColor = primaryColor,
            secondaryColor = secondaryColor,
            tertiaryColor = tertiaryColor,
        )

        // Balanced symmetrical bottom row: Font Size left | Prev / Play / Next center | Fullscreen right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val isCustomFont = lyricsFontScale != 1.0f
            LiquidGlassIconButton(
                onClick = onToggleFontSlider,
                modifier = Modifier.size(40.dp),
                shape = CircleShape,
                accentTint = if (showFontSlider || isCustomFont) primaryColor else Color.Unspecified,
                contentDescription = "Adjust lyrics text size",
            ) {
                Icon(
                    Icons.Filled.FormatSize,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = if (showFontSlider || isCustomFont) primaryColor else Color.White.copy(alpha = 0.90f),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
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
                        null,
                        Modifier.size(21.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }

                LiquidGlassIconButton(
                    onClick = player::togglePlayPause,
                    modifier = Modifier.size(54.dp),
                    shape = CircleShape,
                    accentTint = primaryColor,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                ) {
                    if (state.isBuffering) {
                        ExpressiveInlineLoadingIndicator(
                            size = 22.dp,
                            color = MaterialTheme.colorScheme.onSurface,
                            strokeWidth = 2.4.dp,
                        )
                    } else {
                        AnimatedPlayPauseIcon(state.isPlaying, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                LiquidGlassIconButton(
                    onClick = player::next,
                    modifier = Modifier.size(48.dp),
                    shape = CircleShape,
                    accentTint = primaryColor,
                    contentDescription = "Next",
                ) {
                    Icon(
                        Icons.Filled.SkipNext,
                        null,
                        Modifier.size(21.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            if (onToggleFullscreen != null) {
                LiquidGlassIconButton(
                    onClick = onToggleFullscreen,
                    modifier = Modifier.size(40.dp),
                    shape = CircleShape,
                    contentDescription = "Fullscreen lyrics",
                ) {
                    Icon(
                        Icons.Filled.Fullscreen,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = Color.White.copy(alpha = 0.90f),
                    )
                }
            } else if (onOpenLyricsOffset != null) {
                val isOffsetActive = lyricsOffsetMs != 0L
                LiquidGlassIconButton(
                    onClick = onOpenLyricsOffset,
                    modifier = Modifier.size(40.dp),
                    shape = CircleShape,
                    accentTint = if (isOffsetActive) primaryColor else Color.Unspecified,
                    contentDescription = "Sync offset",
                ) {
                    Icon(
                        Icons.Filled.Timer,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                        tint = if (isOffsetActive) primaryColor else Color.White.copy(alpha = 0.90f),
                    )
                }
            } else {
                Spacer(Modifier.size(40.dp))
            }
        }
    }
}

@Composable
private fun LyricsSeekbarSlot(
    progressFlow: StateFlow<PlaybackProgressState>,
    progressInitial: PlaybackProgressState,
    fallbackDurationMs: Long,
    isPlaying: Boolean,
    wavySeekbarEnabled: Boolean,
    trackKey: String?,
    onSeek: (Long) -> Unit,
    primaryColor: Color,
    secondaryColor: Color,
    tertiaryColor: Color,
) {
    val progress by progressFlow.collectAsStateWithLifecycle(initialValue = progressInitial)
    val currentPositionMs = progress.positionMs
    val totalDurationMs = if (progress.durationMs > 0) progress.durationMs else fallbackDurationMs

    if (wavySeekbarEnabled) {
        WavySeekBar(
            positionMs = currentPositionMs,
            durationMs = totalDurationMs,
            isPlaying = isPlaying,
            onSeek = onSeek,
            isTranslucent = true,
            trackKey = trackKey,
            showTimeLabels = true,
            modifier = Modifier.fillMaxWidth(),
            primaryColor = primaryColor,
            secondaryColor = secondaryColor,
            tertiaryColor = tertiaryColor,
        )
    } else {
        val seekInteraction = remember(trackKey) { MutableInteractionSource() }
        var isInteracting by remember(trackKey) { mutableStateOf(false) }
        LaunchedEffect(seekInteraction, trackKey) {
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
        var dragValue by remember(trackKey) { mutableStateOf<Float?>(null) }
        var lastSeekValue by remember(trackKey) { mutableStateOf<Float?>(null) }
        LaunchedEffect(isInteracting, trackKey) {
            if (!isInteracting) {
                delay(120L)
                dragValue = null
                lastSeekValue = null
            }
        }
        val end = totalDurationMs.coerceAtLeast(1).toFloat()
        val shown = (dragValue ?: currentPositionMs.coerceIn(0, totalDurationMs.coerceAtLeast(0)).toFloat())
            .coerceIn(0f, end)

        PlayerProgressSlider(
            value = shown,
            onValueChange = {
                dragValue = it
                lastSeekValue = it
            },
            onValueChangeFinished = {
                val target = (lastSeekValue ?: dragValue)?.toLong()
                dragValue = null
                lastSeekValue = null
                if (target != null) onSeek(target)
            },
            valueRange = 0f..end,
            enabled = totalDurationMs > 0,
            modifier = Modifier.fillMaxWidth(),
            interactionSource = seekInteraction,
            primaryColor = primaryColor,
            tertiaryColor = tertiaryColor,
        )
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
                color = Color.White.copy(alpha = 0.82f),
            )
            Text(
                "−${formatTime((totalDurationMs - shown.toLong()).coerceAtLeast(0))}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.82f),
            )
        }
    }
}


