package com.neonsong.app.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.R
import com.neonsong.app.features.player.domain.formatTime
import com.neonsong.app.playback.AutoMixCurve
import com.neonsong.app.playback.AutoMixCurveType
import com.neonsong.app.playback.AutoMixPreview
import com.neonsong.app.playback.AutoMixState
import com.neonsong.app.playback.MixWaveform
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.StudioChoices
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.LocalFullDarkAmoled
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.neonSpecularRim
import com.neonsong.app.util.LocalHapticManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class MixVisualSample(
    val outgoing: Float,
    val incoming: Float,
)

private val HUD_PILL_SHAPE = SquircleShape(22.dp)
private val SCOPE_CARD_SHAPE = SquircleShape(18.dp)
private val DECK_BADGE_SHAPE = SquircleShape(14.dp)

internal fun autoMixCurveDisplayName(curve: AutoMixCurveType): String = when (curve) {
    AutoMixCurveType.EQUAL_POWER -> "Equal power"
    AutoMixCurveType.SMOOTH_S_CURVE -> "Smooth S"
    AutoMixCurveType.LINEAR -> "Linear"
    AutoMixCurveType.BASS_SWAP_CLUB -> "Bass swap"
    AutoMixCurveType.FAST_DROP -> "Fast drop"
}

private fun sampleWaveformSlice(waveform: MixWaveform?, barIndex: Int, barCount: Int): Float? {
    if (waveform == null || barCount <= 0) return null
    val startBin = (barIndex * MixWaveform.BARS) / barCount
    val endBin = (((barIndex + 1) * MixWaveform.BARS) / barCount).coerceAtLeast(startBin + 1).coerceAtMost(MixWaveform.BARS)
    var maxPeak = -1f
    for (bin in startBin until endBin) {
        val peak = waveform.peak(bin) ?: continue
        if (peak > maxPeak) maxPeak = peak
    }
    return maxPeak.takeIf { it >= 0f }?.coerceIn(0f, 1f)
}

private fun sampleAnalyzedPeak(
    peaks: List<Int>,
    cueMs: Long,
    startMs: Long,
    elapsedMs: Float,
    rateScale: Float,
): Float? {
    if (peaks.isEmpty()) return null
    val sampleMs = cueMs + elapsedMs * rateScale
    val bin = ((sampleMs - startMs) / 50f).roundToInt()
    if (bin !in peaks.indices) return null
    return (peaks[bin].coerceIn(0, 255) / 255f)
}

private fun seededPreviewAmplitude(seed: Int, barIndex: Int, barCount: Int): Float {
    val phase = ((barIndex + 0.5f) / barCount.coerceAtLeast(1)) * 6.2831855f
    val s1 = ((seed and 0xFF) / 255f) * 3.14f
    val s2 = (((seed shr 8) and 0xFF) / 255f) * 6.28f
    val wave = 0.54f +
        0.22f * kotlin.math.sin(phase * 3.2f + s1) +
        0.14f * kotlin.math.cos(phase * 7.5f + s2) +
        0.09f * kotlin.math.sin(phase * 13.0f + s1 * 1.7f)
    return wave.coerceIn(0.24f, 0.96f)
}

internal fun sampleMixVisualBars(
    mix: AutoMixPreview?,
    outgoingWaveform: MixWaveform?,
    incomingWaveform: MixWaveform?,
    barCount: Int,
): List<MixVisualSample> {
    if (barCount <= 0) return emptyList()
    val safeOverlapMs = mix?.overlapMs?.coerceAtLeast(1L) ?: 0L
    val safeSpeed = mix?.speed?.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeTempoRatio = mix?.tempoRatio?.takeIf { it.isFinite() && it > 0f } ?: 1f
    val outSeed = mix?.fromTitle?.hashCode() ?: 0x2F4A
    val inSeed = mix?.toTitle?.hashCode() ?: 0x7C91
    return List(barCount) { index ->
        val t = (index + 0.5f) / barCount
        val elapsedMs = t * safeOverlapMs
        val rawOut = sampleWaveformSlice(outgoingWaveform, index, barCount)
            ?: mix?.let { sampleAnalyzedPeak(it.outgoingPeaks, it.cueOutMs, it.outgoingStartMs, elapsedMs, safeSpeed) }
        val rawIn = sampleWaveformSlice(incomingWaveform, index, barCount)
            ?: mix?.let { sampleAnalyzedPeak(it.incomingPeaks, it.cueInMs, it.incomingStartMs, elapsedMs, safeSpeed * safeTempoRatio) }
        val outLevel = rawOut?.let { sqrt(it).coerceIn(0.08f, 1f) }
            ?: if (mix != null) seededPreviewAmplitude(outSeed, index, barCount) else 0.16f
        val inLevel = rawIn?.let { sqrt(it).coerceIn(0.08f, 1f) }
            ?: if (mix != null) seededPreviewAmplitude(inSeed, index, barCount) else 0.16f
        MixVisualSample(outgoing = outLevel, incoming = inLevel)
    }
}

private fun AutoMixState.isBlendingPhase(): Boolean =
    this == AutoMixState.FADING_AUTO || this == AutoMixState.FADING_FAST

private fun AutoMixState.isArmedPhase(): Boolean =
    this == AutoMixState.ANALYZING || this == AutoMixState.PREBUFFERING_DECK_B || this == AutoMixState.MONITORING_OUTRO

@Composable
internal fun AutoMixTransitionButton(
    player: MusicPlayer,
    autoMixState: AutoMixState,
    isAutoMixEnabled: Boolean,
    hasMixPlan: Boolean,
    accentColor: Color = Color(0xFF8B5CF6),
    companionColor: Color = Color(0xFF22D3EE),
    onClick: () -> Unit,
) {
    val haptics = LocalHapticManager.current
    val liveProgressState = remember(player) {
        player.state
            .map { if (it.autoMixState.isBlendingPhase()) it.autoMixProgress.coerceIn(0f, 1f) else -1f }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = -1f)

    val liveProgress = liveProgressState.value
    val isBlending = liveProgress >= 0f || autoMixState.isBlendingPhase()
    val isReady = isAutoMixEnabled && (autoMixState.isArmedPhase() || hasMixPlan)
    val sweepProgressState = animateFloatAsState(
        targetValue = if (liveProgress >= 0f) liveProgress else 0f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f),
        label = "autoMixButtonSweep",
    )

    val orbAccent = when {
        isBlending -> companionColor
        isReady -> accentColor
        else -> Color.Unspecified
    }
    val iconTint = when {
        isBlending -> Color(0xFFE0F7FA)
        isReady -> Color(0xFFDDD6FE)
        isAutoMixEnabled -> Color.White.copy(alpha = 0.92f)
        else -> Color.White.copy(alpha = 0.66f)
    }

    LiquidGlassIconButton(
        onClick = {
            haptics.click()
            onClick()
        },
        modifier = Modifier
            .size(44.dp)
            .drawWithCache {
                val strokePx = 2.2.dp.toPx()
                val inset = strokePx * 0.5f + 1.dp.toPx()
                val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                val arcTopLeft = Offset(inset, inset)
                val sweepBrush = Brush.sweepGradient(
                    listOf(companionColor, accentColor, companionColor),
                )
                val dotRadius = 3.dp.toPx()
                val dotCenter = Offset(size.width - 7.dp.toPx(), 7.dp.toPx())
                onDrawWithContent {
                    drawContent()
                    val fadingNow = liveProgressState.value >= 0f || autoMixState.isBlendingPhase()
                    if (fadingNow) {
                        drawArc(
                            color = Color.White.copy(alpha = 0.16f),
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx),
                        )
                        val sweep = (sweepProgressState.value.coerceIn(0.03f, 1f)) * 360f
                        drawArc(
                            brush = sweepBrush,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round),
                        )
                    } else if (isReady) {
                        drawCircle(
                            color = companionColor,
                            radius = dotRadius,
                            center = dotCenter,
                        )
                    }
                }
            },
        shape = CircleShape,
        accentTint = orbAccent,
        contentDescription = stringResource(R.string.auto_mix_details),
    ) {
        Icon(
            imageVector = Icons.Filled.GraphicEq,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun AutoMixLiveBlendHud(
    player: MusicPlayer,
    visible: Boolean,
    autoMixState: AutoMixState,
    manualMixPending: Boolean,
    mix: AutoMixPreview?,
    keyPair: String?,
    fallbackNextTitle: String?,
    accentColor: Color = Color(0xFF8B5CF6),
    companionColor: Color = Color(0xFF22D3EE),
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticManager.current
    val fullDark = LocalFullDarkAmoled.current
    val isLiveHudNeeded = visible && (autoMixState.isBlendingPhase() || manualMixPending)

    AnimatedVisibility(
        visible = isLiveHudNeeded,
        enter = fadeIn(ExpressiveMotion.effectsFast()) +
            slideInVertically(ExpressiveMotion.appleFluidSpring()) { -it / 3 } +
            scaleIn(ExpressiveMotion.appleFluidSpring(), initialScale = 0.94f),
        exit = fadeOut(ExpressiveMotion.effectsFast()) +
            slideOutVertically(ExpressiveMotion.appleTactileSpring()) { -it / 4 } +
            scaleOut(ExpressiveMotion.appleTactileSpring(), targetScale = 0.95f),
        modifier = modifier,
    ) {
        val liveProgressState = remember(player) {
            player.state
                .map { if (it.autoMixState.isBlendingPhase()) it.autoMixProgress.coerceIn(0f, 1f) else -1f }
                .distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = -1f)

        val barSamples = remember(mix, mix?.fromTitle, mix?.toTitle, mix?.overlapMs) {
            sampleMixVisualBars(
                mix = mix,
                outgoingWaveform = player.outgoingWaveform,
                incomingWaveform = player.incomingWaveform,
                barCount = 16,
            )
        }
        val nextTitle = mix?.toTitle?.takeIf { it.isNotBlank() } ?: fallbackNextTitle.orEmpty()
        val pct by remember(liveProgressState) {
            derivedStateOf { (liveProgressState.value * 100f).roundToInt().coerceIn(0, 100) }
        }
        val mode = if (mix?.randomBeat == true) stringResource(R.string.auto_mix_preset_random).uppercase(Locale.ROOT) else "AUTOMIX"
        val statusHeadline = when {
            autoMixState.isBlendingPhase() -> "$mode · $pct%"
            else -> stringResource(R.string.auto_mix_preparing).uppercase(Locale.ROOT)
        }

        Surface(
            shape = HUD_PILL_SHAPE,
            color = if (fullDark) Color(0xE6000000) else Color(0xCC0D1119),
            border = BorderStroke(
                width = 0.85.dp,
                brush = Brush.horizontalGradient(
                    listOf(
                        companionColor.copy(alpha = 0.56f),
                        Color.White.copy(alpha = 0.24f),
                        accentColor.copy(alpha = 0.58f),
                    ),
                ),
            ),
            modifier = Modifier
                .widthIn(min = 216.dp, max = 336.dp)
                .neonSpecularRim(cornerRadiusDp = 22.dp, accentGlow = companionColor)
                .clip(HUD_PILL_SHAPE)
                .clickable(role = Role.Button) {
                    haptics.click()
                    onClick()
                },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 48.dp, height = 28.dp)
                        .drawWithCache {
                            val gapPx = 1.5.dp.toPx()
                            val count = 16
                            val barWidth = ((size.width - gapPx * (count - 1)) / count).coerceAtLeast(1.5.dp.toPx())
                            val cornerPx = CornerRadius(barWidth * 0.5f, barWidth * 0.5f)
                            onDrawBehind {
                                val currentOutWave = player.outgoingWaveform
                                val currentInWave = player.incomingWaveform
                                val p = liveProgressState.value
                                val fading = p >= 0f
                                val drawnProgress = if (fading) p.coerceIn(0f, 1f) else 0f
                                val centerY = size.height * 0.5f
                                val maxHalf = centerY - 1.dp.toPx()
                                val playheadX = drawnProgress * size.width
                                for (i in 0 until count) {
                                    val frac = (i + 0.5f) / count
                                    val liveOut = sampleWaveformSlice(currentOutWave, i, count)?.let { sqrt(it) }
                                    val liveIn = sampleWaveformSlice(currentInWave, i, count)?.let { sqrt(it) }
                                    val base = barSamples.getOrNull(i)
                                    val outAmp = (liveOut ?: base?.outgoing ?: 0.24f).coerceIn(0.14f, 1f)
                                    val inAmp = (liveIn ?: base?.incoming ?: 0.24f).coerceIn(0.14f, 1f)
                                    val x = i * (barWidth + gapPx)
                                    val blendedColor = lerp(companionColor, accentColor, frac)
                                    val isPassed = fading && x <= playheadX
                                    val alpha = if (isPassed) 0.96f else 0.42f
                                    val upH = (outAmp * maxHalf).coerceAtLeast(2f)
                                    val downH = (inAmp * maxHalf).coerceAtLeast(2f)
                                    drawRoundRect(
                                        color = companionColor.copy(alpha = alpha),
                                        topLeft = Offset(x, centerY - upH),
                                        size = Size(barWidth, upH),
                                        cornerRadius = cornerPx,
                                    )
                                    drawRoundRect(
                                        color = blendedColor.copy(alpha = alpha),
                                        topLeft = Offset(x, centerY),
                                        size = Size(barWidth, downH),
                                        cornerRadius = cornerPx,
                                    )
                                }
                                if (fading) {
                                    drawLine(
                                        color = Color.White.copy(alpha = 0.95f),
                                        start = Offset(playheadX, 0f),
                                        end = Offset(playheadX, size.height),
                                        strokeWidth = 1.5.dp.toPx(),
                                    )
                                }
                            }
                        },
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = statusHeadline,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.7.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            color = companionColor,
                            maxLines = 1,
                        )
                        mix?.beatSyncBpm?.takeIf { it.isFinite() && it > 0f }?.let { bpm ->
                            Text(
                                text = "${bpm.roundToInt()} BPM",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = Color.White.copy(alpha = 0.76f),
                                maxLines = 1,
                            )
                        }
                        if (!keyPair.isNullOrBlank()) {
                            Text(
                                text = keyPair,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                            )
                        }
                    }
                    if (nextTitle.isNotBlank()) {
                        Text(
                            text = "→ $nextTitle",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = Color.White.copy(alpha = 0.95f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (mix != null && autoMixState.isBlendingPhase()) {
                        MixCrossfader(mix, liveProgressState, companionColor, accentColor, Color.White)
                    }
                }

                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun MixCrossfader(
    mix: AutoMixPreview,
    progress: State<Float>,
    outgoing: Color,
    incoming: Color,
    thumb: Color,
) {
    // Follow the same curve as the mixer. The halo is driven by the measured tempo and
    // stops naturally with playback, without an extra animation clock.
    Spacer(
        Modifier.fillMaxWidth().height(14.dp).drawWithCache {
            val inset = 7.dp.toPx()
            val width = (size.width - 2 * inset).coerceAtLeast(0f)
            val rail = 2.dp.toPx()
            val beats = (mix.beatSyncBpm ?: 0f) * mix.overlapMs / 60_000f
            val gradient = Brush.horizontalGradient(listOf(outgoing, incoming))
            onDrawBehind {
                val p = progress.value.coerceIn(0f, 1f)
                val gains = AutoMixCurve.calculateGains(p, mix.curve)
                val balance = gains.deckBGain / (gains.deckAGain + gains.deckBGain).coerceAtLeast(0.001f)
                val knob = Offset(inset + width * balance, center.y)
                val pulse = if (beats > 0f) 1f - (p * beats % 1f) else 0f
                drawLine(gradient, Offset(inset, center.y), Offset(inset + width, center.y),
                    rail, cap = StrokeCap.Round, alpha = 0.72f)
                drawCircle(lerp(outgoing, incoming, balance), (5f + 2f * pulse * pulse).dp.toPx(), knob, 0.38f)
                drawCircle(thumb, 3.dp.toPx(), knob)
            }
        },
    )
}

@Composable
internal fun AutoMixDurationControl(player: MusicPlayer, duration: Int?) {
    var seconds by remember(duration) { mutableIntStateOf(duration ?: 5) }
    val autoLabel = stringResource(R.string.auto_mix_auto)
    val manualLabel = stringResource(R.string.auto_mix_manual)
    StudioChoices(
        stringResource(R.string.auto_mix_duration),
        listOf(false, true),
        duration != null,
        { manual -> if (manual) manualLabel else autoLabel },
        { manual -> player.setAutoMixDurationSeconds(if (manual) seconds else null) },
    )
    if (duration != null) {
        val timerLabel = stringResource(R.string.auto_mix_seconds, seconds)
        Text(timerLabel, style = MaterialTheme.typography.titleMedium)
        Slider(
            value = seconds.toFloat(),
            onValueChange = { seconds = it.roundToInt() },
            onValueChangeFinished = { player.setAutoMixDurationSeconds(seconds) },
            valueRange = 1f..12f,
            steps = 10,
            modifier = Modifier.semantics { contentDescription = timerLabel },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AutoMixGraph(
    player: MusicPlayer,
    mix: AutoMixPreview,
    keyPair: String? = null,
    vocalSafe: Boolean = true,
) {
    val liveProgressState = remember(player) {
        player.state
            .map { if (it.autoMixState.isBlendingPhase()) it.autoMixProgress.coerceIn(0f, 1f) else -1f }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = -1f)

    val liveProgress = liveProgressState.value
    val isBlending = liveProgress >= 0f
    val smoothProgressState = animateFloatAsState(
        targetValue = if (isBlending) liveProgress else 0f,
        animationSpec = spring(dampingRatio = 0.90f, stiffness = 420f),
        label = "autoMixScopePlayhead",
    )

    val outgoing = MaterialTheme.colorScheme.primary
    val incoming = MaterialTheme.colorScheme.tertiary
    val ink = MaterialTheme.colorScheme.onSurface
    val graphLabel = stringResource(if (mix.randomBeat) R.string.auto_mix_preset_random else R.string.auto_mix_graph)

    // Labels update with the player samples. Only the playhead interpolates between samples.
    val activeGains = if (isBlending) AutoMixCurve.calculateGains(liveProgress, mix.curve) else null
    val initialBars = remember(player, mix) {
        sampleMixVisualBars(
            mix = mix,
            outgoingWaveform = player.outgoingWaveform,
            incomingWaveform = player.incomingWaveform,
            barCount = 56,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(graphLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (isBlending) {
                val pct = (liveProgress * 100f).roundToInt().coerceIn(0, 100)
                val remainingSec = ((1f - liveProgress) * mix.overlapMs / 1000f).coerceAtLeast(0f)
                Surface(
                    shape = CircleShape,
                    color = outgoing.copy(alpha = 0.14f),
                    border = BorderStroke(0.75.dp, outgoing.copy(alpha = 0.36f)),
                ) {
                    Text(
                        text = "$pct% · ${String.format(Locale.US, "%.1fs left", remainingSec)}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = outgoing,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MixDeckSummaryCard(
                deckTag = "OUT",
                formatLabel = mix.fromFormat.label,
                title = mix.fromTitle,
                gainFraction = activeGains?.deckAGain,
                accent = outgoing,
                modifier = Modifier.weight(1f),
            )
            MixDeckSummaryCard(
                deckTag = "IN",
                formatLabel = mix.toFormat.label,
                title = mix.toTitle,
                gainFraction = activeGains?.deckBGain,
                accent = incoming,
                modifier = Modifier.weight(1f),
            )
        }

        if (isBlending) MixCrossfader(mix, smoothProgressState, outgoing, incoming, ink)
        Box(
            Modifier
                .fillMaxWidth()
                .height(164.dp)
                .semantics {
                    contentDescription = graphLabel
                    if (isBlending) progressBarRangeInfo = ProgressBarRangeInfo(liveProgress.coerceIn(0f, 1f), 0f..1f)
                }
                .background(ink.copy(alpha = 0.055f), SCOPE_CARD_SHAPE)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .drawWithCache {
                    val outPath = Path()
                    val inPath = Path()
                    val outFill = Path()
                    val inFill = Path()
                    val bassA = Path()
                    val bassB = Path()
                    val hasBassSwap = mix.curve == AutoMixCurveType.BASS_SWAP_CLUB
                    val curveStroke = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round)
                    val bassStroke = Stroke(
                        width = 1.4.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                    )
                    val beatGridColor = ink.copy(alpha = 0.09f)
                    val barGridColor = ink.copy(alpha = 0.19f)
                    val horizonColor = ink.copy(alpha = 0.18f)
                    val beatMs = mix.beatSyncBpm?.takeIf { it.isFinite() && it > 0f }?.let { 60_000f / it }
                    val centerY = size.height * 0.5f
                    val laneGap = 2.dp.toPx()
                    val laneHalfH = (centerY - laneGap - 2.dp.toPx()).coerceAtLeast(1f)
                    val curveTop = 4.dp.toPx()
                    val curveBottom = (size.height - 4.dp.toPx()).coerceAtLeast(curveTop + 1f)
                    val curveSpan = curveBottom - curveTop
                    val outFillBrush = Brush.verticalGradient(
                        listOf(outgoing.copy(alpha = 0.14f), outgoing.copy(alpha = 0.0f)),
                        startY = curveTop,
                        endY = curveBottom,
                    )
                    val inFillBrush = Brush.verticalGradient(
                        listOf(incoming.copy(alpha = 0.14f), incoming.copy(alpha = 0.0f)),
                        startY = curveTop,
                        endY = curveBottom,
                    )

                    for (i in 0..96) {
                        val t = i / 96f
                        val gains = AutoMixCurve.calculateGains(t, mix.curve)
                        val x = t * size.width
                        val yOut = curveTop + (1f - gains.deckAGain.coerceIn(0f, 1f)) * curveSpan
                        val yIn = curveTop + (1f - gains.deckBGain.coerceIn(0f, 1f)) * curveSpan
                        if (i == 0) {
                            outPath.moveTo(x, yOut)
                            inPath.moveTo(x, yIn)
                            outFill.moveTo(x, curveBottom)
                            outFill.lineTo(x, yOut)
                            inFill.moveTo(x, curveBottom)
                            inFill.lineTo(x, yIn)
                        } else {
                            outPath.lineTo(x, yOut)
                            inPath.lineTo(x, yIn)
                            outFill.lineTo(x, yOut)
                            inFill.lineTo(x, yIn)
                        }
                        if (hasBassSwap) {
                            val yBassA = curveTop + (1f - gains.bassDeckA.coerceIn(0f, 1f)) * curveSpan
                            val yBassB = curveTop + (1f - gains.bassDeckB.coerceIn(0f, 1f)) * curveSpan
                            if (i == 0) {
                                bassA.moveTo(x, yBassA)
                                bassB.moveTo(x, yBassB)
                            } else {
                                bassA.lineTo(x, yBassA)
                                bassB.lineTo(x, yBassB)
                            }
                        }
                    }
                    outFill.lineTo(size.width, curveBottom)
                    outFill.close()
                    inFill.lineTo(size.width, curveBottom)
                    inFill.close()

                    val count = 56
                    val barGains = Array(count) { AutoMixCurve.calculateGains((it + 0.5f) / count, mix.curve) }
                    val gapPx = 1.75.dp.toPx()
                    val barW = ((size.width - gapPx * (count - 1)) / count).coerceAtLeast(1.5.dp.toPx())
                    val barRadius = CornerRadius(barW * 0.5f, barW * 0.5f)

                    onDrawBehind {
                        if (beatMs != null && mix.overlapMs > 0L) {
                            val totalBeats = (mix.overlapMs / beatMs).toInt().coerceIn(0, 96)
                            for (beat in 0..totalBeats) {
                                val x = size.width * beat * beatMs / mix.overlapMs
                                val isBarDownbeat = beat % 4 == 0
                                drawLine(
                                    color = if (isBarDownbeat) barGridColor else beatGridColor,
                                    start = Offset(x, 0f),
                                    end = Offset(x, size.height),
                                    strokeWidth = if (isBarDownbeat) 1.2.dp.toPx() else 0.8.dp.toPx(),
                                )
                            }
                        }

                        drawPath(outFill, outFillBrush)
                        drawPath(inFill, inFillBrush)

                        drawLine(
                            color = horizonColor,
                            start = Offset(0f, centerY),
                            end = Offset(size.width, centerY),
                            strokeWidth = 1.dp.toPx(),
                        )

                        val currentOutWave = player.outgoingWaveform
                        val currentInWave = player.incomingWaveform
                        val fadingNow = liveProgressState.value >= 0f
                        val drawnProgress = smoothProgressState.value.coerceIn(0f, 1f)
                        val playheadX = if (fadingNow) drawnProgress * size.width else -1f

                        for (i in 0 until count) {
                            val gains = barGains[i]
                            val fallback = initialBars.getOrNull(i)
                            val liveOut = sampleWaveformSlice(currentOutWave, i, count)?.let { sqrt(it).coerceIn(0.08f, 1f) }
                            val liveIn = sampleWaveformSlice(currentInWave, i, count)?.let { sqrt(it).coerceIn(0.08f, 1f) }
                            val outAmp = (liveOut ?: fallback?.outgoing ?: 0.5f) * (0.20f + 0.80f * gains.deckAGain)
                            val inAmp = (liveIn ?: fallback?.incoming ?: 0.5f) * (0.20f + 0.80f * gains.deckBGain)
                            val x = i * (barW + gapPx)
                            val isActivePassed = playheadX >= 0f && x <= playheadX
                            val outAlpha = when {
                                !fadingNow -> 0.48f
                                isActivePassed -> 0.78f
                                else -> 0.34f
                            }
                            val inAlpha = when {
                                !fadingNow -> 0.48f
                                isActivePassed -> 0.82f
                                else -> 0.34f
                            }
                            val hUp = (outAmp * laneHalfH).coerceAtLeast(2.dp.toPx())
                            val hDown = (inAmp * laneHalfH).coerceAtLeast(2.dp.toPx())

                            drawRoundRect(
                                color = outgoing.copy(alpha = outAlpha),
                                topLeft = Offset(x, centerY - laneGap - hUp),
                                size = Size(barW, hUp),
                                cornerRadius = barRadius,
                            )
                            drawRoundRect(
                                color = incoming.copy(alpha = inAlpha),
                                topLeft = Offset(x, centerY + laneGap),
                                size = Size(barW, hDown),
                                cornerRadius = barRadius,
                            )
                        }

                        drawPath(outPath, outgoing, style = curveStroke)
                        drawPath(inPath, incoming, style = curveStroke)
                        if (hasBassSwap) {
                            drawPath(bassA, outgoing.copy(alpha = 0.65f), style = bassStroke)
                            drawPath(bassB, incoming.copy(alpha = 0.65f), style = bassStroke)
                        }

                        if (playheadX >= 0f) {
                            drawLine(
                                color = ink.copy(alpha = 0.20f),
                                start = Offset(playheadX, 0f),
                                end = Offset(playheadX, size.height),
                                strokeWidth = 6.dp.toPx(),
                            )
                            drawLine(
                                color = ink,
                                start = Offset(playheadX, 0f),
                                end = Offset(playheadX, size.height),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                            drawCircle(
                                color = ink,
                                radius = 3.5.dp.toPx(),
                                center = Offset(playheadX, centerY),
                            )
                        }
                    }
                },
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.auto_mix_axis_seconds, 0.0), style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = 0.68f))
            Text(
                stringResource(R.string.auto_mix_axis_seconds, (mix.overlapMs / 2000.0)),
                style = MaterialTheme.typography.labelSmall,
                color = ink.copy(alpha = 0.50f),
            )
            Text(stringResource(R.string.auto_mix_axis_seconds, mix.overlapMs / 1000.0), style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = 0.68f))
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MixTelemetryChip(label = autoMixCurveDisplayName(mix.curve), accent = outgoing)
            val bpm = mix.beatSyncBpm?.takeIf { it.isFinite() && it > 0f }
            if (bpm != null) {
                val tempoShiftPct = ((mix.tempoRatio - 1f) * 100f)
                val bpmText = buildString {
                    append(stringResource(R.string.auto_mix_beat_sync, bpm.roundToInt()))
                    if (abs(tempoShiftPct) >= 0.2f) {
                        val sign = if (tempoShiftPct > 0f) "+" else ""
                        append(String.format(Locale.US, " (%s%.1f%%)", sign, tempoShiftPct))
                    }
                }
                MixTelemetryChip(label = bpmText, accent = incoming)
            }
            if (!keyPair.isNullOrBlank()) {
                MixTelemetryChip(label = "Key $keyPair", accent = MaterialTheme.colorScheme.secondary)
            }
            // Random rejects known clashes. Unknown lyric timing is not evidence of vocals.
            if (!mix.randomBeat || vocalSafe) {
                MixTelemetryChip(
                    label = if (vocalSafe) "Vocal safe" else "Vocals active",
                    accent = if (vocalSafe) Color(0xFF10B981) else Color(0xFFF59E0B),
                )
            }
        }

        Text(mix.description, style = MaterialTheme.typography.labelLarge)
        Text(
            stringResource(R.string.auto_mix_timing, formatTime(mix.cueOutMs), formatTime(mix.cueInMs), mix.overlapMs / 1000.0),
            style = MaterialTheme.typography.bodySmall,
            color = ink.copy(alpha = 0.72f),
        )
    }
}

@Composable
private fun MixDeckSummaryCard(
    deckTag: String,
    formatLabel: String,
    title: String,
    gainFraction: Float?,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = DECK_BADGE_SHAPE,
        color = accent.copy(alpha = 0.085f),
        border = BorderStroke(0.75.dp, accent.copy(alpha = 0.28f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "$deckTag · $formatLabel",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                    ),
                    color = accent,
                    maxLines = 1,
                )
                if (gainFraction != null) {
                    Text(
                        text = "${(gainFraction.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = accent,
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MixTelemetryChip(
    label: String,
    accent: Color,
) {
    Surface(
        shape = CircleShape,
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(0.65.dp, accent.copy(alpha = 0.30f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
            color = accent,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}
