package com.neonsong.app.features.lyrics

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neonsong.app.data.lyrics.LyricLine
import com.neonsong.app.data.lyrics.LyricsTranslationService
import com.neonsong.app.data.lyrics.LyricsTranslationUiState
import com.neonsong.app.data.lyrics.isRtlText
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.neonSpecularRim

/**
 * Apple Music-inspired Lyrics Translate & Pronounce pill button in Liquid Glass.
 */
@Composable
internal fun LyricsTranslateButton(
    translationState: LyricsTranslationUiState,
    isExpanded: Boolean,
    onClick: () -> Unit,
    accentColor: Color,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 40.dp,
    iconSize: Dp = 20.dp,
) {
    val active = translationState.isAssistActive
    val highlighted = isExpanded || active
    Box(
        modifier = modifier
            .size(buttonSize)
            .semantics {
                stateDescription = when {
                    translationState.showTranslation && translationState.showPronunciation ->
                        "Translation and pronunciation active"
                    translationState.showTranslation -> "Translation active"
                    translationState.showPronunciation -> "Pronunciation active"
                    else -> "Off"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassIconButton(
            onClick = onClick,
            modifier = Modifier
                .size(buttonSize)
                .then(
                    if (highlighted) {
                        Modifier.neonSpecularRim(
                            cornerRadiusDp = 999.dp,
                            topHighlightAlpha = 0.28f,
                            accentGlow = accentColor,
                        )
                    } else {
                        Modifier
                    },
                ),
            shape = CircleShape,
            accentTint = if (highlighted) accentColor else Color.Unspecified,
            contentDescription = "Translate and pronounce lyrics",
        ) {
            if (translationState.isTranslating) {
                CircularProgressIndicator(
                    modifier = Modifier.size(iconSize - 2.dp),
                    strokeWidth = 2.dp,
                    color = accentColor,
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Translate,
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                    tint = if (highlighted) lerp(accentColor, Color.White, 0.35f) else Color.White.copy(alpha = 0.88f),
                )
            }
        }

        if (active && !isExpanded && !translationState.isTranslating) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 3.dp, end = 3.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(lerp(accentColor, Color.White, 0.25f)),
            )
        }
    }
}

/**
 * Frosted dark Liquid Glass control sheet offering Pronounce (romanization),
 * Translate, and target-language selection cleanly above lyrics controls.
 */
@Composable
internal fun LyricsAssistTray(
    translationState: LyricsTranslationUiState,
    accentColor: Color,
    onToggleTranslation: () -> Unit,
    onTogglePronunciation: () -> Unit,
    onSelectTargetLang: (String) -> Unit,
    onDisableAssist: () -> Unit,
    onRetryTranslation: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = SquircleShape(22.dp)
    val languages = remember { LyricsTranslationService.SupportedLanguages }
    val selectedLang = remember(translationState.targetLang) {
        languages.firstOrNull { it.code.equals(translationState.targetLang, ignoreCase = true) }
            ?: languages.first()
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = Color(0xFF0E1018).copy(alpha = 0.90f),
        border = BorderStroke(
            width = 0.55.dp,
            color = if (translationState.isAssistActive) {
                accentColor.copy(alpha = 0.30f)
            } else {
                Color.White.copy(alpha = 0.12f)
            },
        ),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Aligned header: title, spinner, quick Off pill, and circular close target.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Translate,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                    tint = lerp(accentColor, Color.White, 0.25f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Lyrics Assist",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (translationState.isTranslating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = accentColor,
                    )
                    Spacer(Modifier.width(8.dp))
                }

                if (translationState.isAssistActive) {
                    Surface(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onDisableAssist),
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.08f),
                    ) {
                        Text(
                            text = "Off",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }

                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.07f))
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = "Close translation controls" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = Color.White.copy(alpha = 0.82f),
                    )
                }
            }

            // Primary mode toggles: Pronounce + Translate side-by-side in equal-height minimalist cards.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssistModeToggleChip(
                    title = "Pronounce",
                    subtitle = when {
                        translationState.showPronunciation && !translationState.pronunciationSupported -> "Latin track"
                        translationState.showPronunciation -> "On"
                        translationState.pronunciationSupported -> "Romanized"
                        else -> "Auto"
                    },
                    icon = Icons.Filled.RecordVoiceOver,
                    selected = translationState.showPronunciation,
                    accentColor = accentColor,
                    onClick = onTogglePronunciation,
                    modifier = Modifier.weight(1f),
                )
                AssistModeToggleChip(
                    title = "Translate",
                    subtitle = if (translationState.showTranslation) {
                        selectedLang.shortCode
                    } else {
                        "To ${selectedLang.shortCode}"
                    },
                    icon = Icons.Filled.Translate,
                    selected = translationState.showTranslation,
                    accentColor = accentColor,
                    onClick = onToggleTranslation,
                    modifier = Modifier.weight(1f),
                )
            }

            if (translationState.showPronunciation && !translationState.pronunciationSupported) {
                Text(
                    text = "This track uses Latin script. Pronunciation activates automatically for non-Latin lyrics.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.56f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Clean language selector header + whisper-quiet pills.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Language",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.58f),
                    )
                    Text(
                        text = selectedLang.label.substringBefore(" ("),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = lerp(accentColor, Color.White, 0.35f),
                    )
                }
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(end = 4.dp),
                ) {
                    items(
                        items = languages,
                        key = { it.code },
                        contentType = { "lang_chip" },
                    ) { lang ->
                        val isSelected = lang.code.equals(selectedLang.code, ignoreCase = true)
                        val active = isSelected && translationState.showTranslation
                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { onSelectTargetLang(lang.code) },
                            shape = CircleShape,
                            color = when {
                                active -> accentColor.copy(alpha = 0.24f)
                                isSelected -> Color.White.copy(alpha = 0.13f)
                                else -> Color.White.copy(alpha = 0.06f)
                            },
                            border = if (active) {
                                BorderStroke(0.75.dp, accentColor.copy(alpha = 0.72f))
                            } else {
                                null
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = lang.label.substringBefore(" ("),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active || isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (active) Color.White else Color.White.copy(alpha = 0.76f),
                                    maxLines = 1,
                                )
                                if (active) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp),
                                        tint = lerp(accentColor, Color.White, 0.32f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Inline retry bar when network translation fails.
            val err = translationState.error
            if (err != null && translationState.showTranslation) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = SquircleShape(14.dp),
                    color = Color(0xFFFF6B6B).copy(alpha = 0.14f),
                    border = BorderStroke(0.5.dp, Color(0xFFFF6B6B).copy(alpha = 0.32f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFFB4B4),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onRetryTranslation),
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.10f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = Color.White,
                                )
                                Text(
                                    text = "Retry",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistModeToggleChip(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = SquircleShape(14.dp)
    Surface(
        modifier = modifier
            .clip(shape)
            .clickable(role = Role.Switch, onClick = onClick),
        shape = shape,
        color = if (selected) accentColor.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.06f),
        border = if (selected) {
            BorderStroke(0.75.dp, accentColor.copy(alpha = 0.72f))
        } else {
            null
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (selected) lerp(accentColor, Color.White, 0.30f) else Color.White.copy(alpha = 0.76f),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) lerp(accentColor, Color.White, 0.42f) else Color.White.copy(alpha = 0.54f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = lerp(accentColor, Color.White, 0.35f),
                )
            }
        }
    }
}

/**
 * Shared inline sub-lines rendered beneath a synced lyric row for pronunciation (romanization)
 * and translated lyrics. When active with [lineProgressProvider], performs a zero-recomposition
 * GPU Draw-phase progressive sweep synchronized with the running lyric line.
 */
@Composable
internal fun LyricAssistSubLines(
    pronunciation: String?,
    translation: String?,
    isActive: Boolean,
    isBgRow: Boolean,
    alignVisualRight: Boolean,
    alignCenter: Boolean = false,
    fontScale: Float,
    modifier: Modifier = Modifier,
    accentColor: Color = Color.White,
    fontFamily: FontFamily = FontFamily.Default,
    lineProgressProvider: (() -> Float)? = null,
) {
    val cleanPron = pronunciation?.trim()?.takeIf { it.isNotEmpty() }
    val cleanTrans = translation?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanPron == null && cleanTrans == null) return

    val align = when {
        alignCenter -> TextAlign.Center
        alignVisualRight -> TextAlign.Right
        else -> TextAlign.Left
    }
    val focusMix by animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "assistFocusMix",
    )

    Column(
        modifier = modifier.padding(top = 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (cleanPron != null) {
            val pronStyle = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = fontFamily,
                fontSize = ((if (isBgRow) 12.5f else 14.5f) * fontScale).sp,
                lineHeight = ((if (isBgRow) 17f else 20f) * fontScale).sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                fontStyle = FontStyle.Italic,
                letterSpacing = 0.15.sp,
            )
            // Romanized pronunciation uses Latin script and always flows LTR.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                ProgressiveAssistLineText(
                    text = cleanPron,
                    style = pronStyle,
                    baseColor = Color.White.copy(alpha = 0.36f + 0.06f * (1f - focusMix)),
                    activeBrush = rememberLiquidGlassActiveInkBrush(accentColor, pronStyle.lineHeight, tintMix = 0.10f),
                    activeAlpha = 0.92f * focusMix,
                    textAlign = align,
                    isRtl = false,
                    isActive = isActive,
                    progressProvider = lineProgressProvider,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (cleanTrans != null) {
            val isTransRtl = isRtlText(cleanTrans)
            val transDirection = if (isTransRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
            val transStyle = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = fontFamily,
                fontSize = ((if (isBgRow) 13f else 15f) * fontScale).sp,
                lineHeight = ((if (isBgRow) 18f else 21f) * fontScale).sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
            )
            CompositionLocalProvider(LocalLayoutDirection provides transDirection) {
                ProgressiveAssistLineText(
                    text = cleanTrans,
                    style = transStyle,
                    baseColor = Color(0xFFDCEBFF).copy(alpha = 0.44f - 0.08f * focusMix),
                    activeBrush = rememberLiquidGlassActiveInkBrush(accentColor, transStyle.lineHeight, tintMix = 0.22f),
                    activeAlpha = 0.95f * focusMix,
                    textAlign = align,
                    isRtl = isTransRtl,
                    isActive = isActive,
                    progressProvider = lineProgressProvider,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Draw-phase feathered GPU progressive highlight wipe for pronunciation and translation lines.
 * Zero recompositions per frame and zero object allocations in the draw loop.
 */
@Composable
private fun ProgressiveAssistLineText(
    text: String,
    style: TextStyle,
    baseColor: Color,
    textAlign: TextAlign,
    isRtl: Boolean,
    isActive: Boolean,
    progressProvider: (() -> Float)?,
    modifier: Modifier = Modifier,
    activeBrush: Brush,
    activeAlpha: Float = 1f,
) {
    var layoutResult by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val density = LocalDensity.current
    val featherPx = remember(density) { with(density) { 18.dp.toPx() } }

    Box(modifier = modifier) {
        LyricInkText(
            text = text,
            style = if (isActive && progressProvider == null) style.copy(brush = activeBrush, alpha = activeAlpha) else style.copy(color = baseColor),
            textAlign = textAlign,
            onTextLayout = { layoutResult = it },
            modifier = Modifier.fillMaxWidth(),
        )
        if (isActive && progressProvider != null) {
            LyricInkText(
                text = text,
                style = style.copy(brush = activeBrush, alpha = activeAlpha),
                textAlign = textAlign,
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
                            val l = layoutResult ?: return@onDrawWithContent
                            val raw = progressProvider().coerceIn(0f, 1f)
                            if (raw <= 0f) return@onDrawWithContent
                            val p = (raw * raw * (3f - 2f * raw)).coerceIn(0f, 1f)
                            if (p >= 0.995f) {
                                drawContent()
                                return@onDrawWithContent
                            }

                            val lineCount = l.lineCount
                            if (lineCount <= 0) return@onDrawWithContent

                            var totalSpan = 0f
                            for (i in 0 until lineCount) {
                                totalSpan += (l.getLineRight(i) - l.getLineLeft(i)).coerceAtLeast(1f)
                            }
                            if (totalSpan <= 0f) return@onDrawWithContent

                            var remaining = p * totalSpan
                            for (i in 0 until lineCount) {
                                val lineLeft = l.getLineLeft(i)
                                val lineRight = l.getLineRight(i)
                                val span = (lineRight - lineLeft).coerceAtLeast(1f)
                                val lineTop = l.getLineTop(i)
                                val lineBottom = l.getLineBottom(i)
                                val lineHeight = (lineBottom - lineTop).coerceAtLeast(1f)
                                if (remaining >= span) {
                                    clipRect(0f, lineTop, size.width, lineBottom) {
                                        this@onDrawWithContent.drawContent()
                                    }
                                    remaining -= span
                                } else {
                                    val lineFrac = (remaining / span).coerceIn(0f, 1f)
                                    if (lineFrac > 0f) {
                                        if (isRtl) {
                                            val wipeLeft = (lineRight - span * lineFrac).coerceIn(0f, size.width)
                                            val solidStart = (wipeLeft + fWidth).coerceAtMost(size.width)
                                            clipRect(wipeLeft, lineTop, size.width, lineBottom) {
                                                this@onDrawWithContent.drawContent()
                                            }
                                            if (solidStart > wipeLeft) {
                                                translate(left = wipeLeft, top = lineTop) {
                                                    drawRect(
                                                        brush = featherBrush,
                                                        topLeft = Offset.Zero,
                                                        size = Size((solidStart - wipeLeft).coerceAtMost(fWidth), lineHeight),
                                                        blendMode = BlendMode.DstIn,
                                                    )
                                                }
                                            }
                                        } else {
                                            val wipeRight = (lineLeft + span * lineFrac).coerceIn(0f, size.width)
                                            val featherStart = (wipeRight - fWidth).coerceAtLeast(0f)
                                            clipRect(0f, lineTop, wipeRight, lineBottom) {
                                                this@onDrawWithContent.drawContent()
                                            }
                                            if (wipeRight > featherStart) {
                                                translate(left = featherStart, top = lineTop) {
                                                    drawRect(
                                                        brush = featherBrush,
                                                        topLeft = Offset.Zero,
                                                        size = Size((wipeRight - featherStart).coerceAtMost(fWidth), lineHeight),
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
}

/**
 * Shared plain-lyrics column when Pronunciation and/or Translation is enabled.
 */
@Composable
internal fun AssistPlainLyricsColumn(
    plainLyrics: String,
    translationState: LyricsTranslationUiState,
    fontScale: Float,
    modifier: Modifier = Modifier,
    alignCenter: Boolean = false,
    accentColor: Color = Color.White,
    fontFamily: FontFamily = FontFamily.Default,
    fontStyle: FontStyle = FontStyle.Normal,
    letterSpacingSp: Float = 0f,
    assistFontFamily: FontFamily = fontFamily,
) {
    val lineHeight = (28f * fontScale).sp
    val plainGlassBrush = rememberLiquidGlassActiveInkBrush(accentColor, lineHeight, tintMix = 0.12f)
    val origLines = remember(plainLyrics) { plainLyrics.lines() }
    val pronLines = remember(translationState.plainPronunciation) {
        translationState.plainPronunciation?.lines().orEmpty()
    }
    val transLines = remember(translationState.plainTranslation) {
        translationState.plainTranslation?.lines().orEmpty()
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        origLines.forEachIndexed { idx, line ->
            if (line.isBlank()) {
                Spacer(Modifier.height(6.dp))
            } else {
                val origDir = if (isRtlText(line)) LayoutDirection.Rtl else LayoutDirection.Ltr
                val pron = if (translationState.showPronunciation) {
                    pronLines.getOrNull(idx)?.takeIf { it.isNotBlank() && !it.equals(line, ignoreCase = true) }
                } else null
                val trans = if (translationState.showTranslation) {
                    transLines.getOrNull(idx)?.takeIf { it.isNotBlank() && !it.equals(line, ignoreCase = true) }
                } else null

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    CompositionLocalProvider(LocalLayoutDirection provides origDir) {
                        LyricInkText(
                            text = line,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = fontFamily,
                                fontStyle = fontStyle,
                                fontSize = (20f * fontScale).sp,
                                lineHeight = lineHeight,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = letterSpacingSp.sp,
                                brush = plainGlassBrush,
                                alpha = 0.96f,
                            ),
                            textAlign = if (alignCenter) TextAlign.Center else TextAlign.Start,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    LyricAssistSubLines(
                        pronunciation = pron,
                        translation = trans,
                        isActive = true,
                        isBgRow = false,
                        alignVisualRight = origDir == LayoutDirection.Rtl,
                        alignCenter = alignCenter,
                        fontScale = fontScale,
                        accentColor = accentColor,
                        fontFamily = assistFontFamily,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

internal fun resolveRowPronunciation(
    line: LyricLine,
    index: Int,
    translationState: LyricsTranslationUiState,
): String? {
    if (translationState.showPronunciation) {
        return translationState.pronunciationsByIndex[index]
            ?: line.transliteration?.trim()?.takeIf { it.isNotEmpty() }
    }
    return line.transliteration?.trim()?.takeIf { it.isNotEmpty() }
}

internal fun resolveRowTranslation(
    line: LyricLine,
    index: Int,
    translationState: LyricsTranslationUiState,
): String? {
    if (!translationState.showTranslation) return null
    return translationState.translationsByIndex[index]
        ?.takeIf { !it.equals(line.text.trim(), ignoreCase = true) }
        ?: if (translationState.targetLang.equals("en", ignoreCase = true)) {
            line.translation?.trim()?.takeIf { it.isNotEmpty() }
        } else null
}
