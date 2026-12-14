package com.neonsong.app.ui.common

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.playback.MusicPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val ZeroBeatFlow: StateFlow<Float> = MutableStateFlow(0f)

@Stable
data class MusicKineticMotion(
    val beatLevel: State<Float>,
    val beatPhase: State<Float>,
)

internal fun Modifier.beatZoom(beat: State<Float>, strength: Float = 0.065f) = graphicsLayer {
    val zoom = 1f + strength * beat.value.coerceIn(0f, 1f)
    scaleX = zoom
    scaleY = zoom
}

/**
 * Observes [MusicPlayer.visualBeatLevel] strictly while [enabled] is true and
 * the UI lifecycle is RESUMED, returning spring-smoothed [beatLevel] + beat-driven
 * [beatPhase] states read inside Draw/GraphicsLayer lambdas so recomposition stays 0.
 * When paused or idle, no phase ticks run (0% idle CPU).
 */
@Composable
fun rememberMusicKineticMotion(
    player: MusicPlayer,
    enabled: Boolean,
): MusicKineticMotion {
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val active = enabled && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val flow = remember(player, active) {
        if (active) player.visualBeatLevel else ZeroBeatFlow
    }
    val rawBeat by flow.collectAsStateWithLifecycle(initialValue = 0f)
    var phaseTarget by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(flow, active) {
        if (!active) return@LaunchedEffect
        flow.collect { level ->
            if (level > 0.03f) {
                phaseTarget += 0.34f + level * 0.88f
            }
        }
    }

    val zeroState = remember { mutableFloatStateOf(0f) }
    val beatLevelState = if (active) {
        animateFloatAsState(
            targetValue = rawBeat.coerceIn(0f, 1f),
            animationSpec = spring(
                dampingRatio = 0.72f,
                stiffness = 460f,
                visibilityThreshold = 0.004f,
            ),
            label = "musicKineticBeatLevel",
        )
    } else {
        zeroState
    }
    val beatPhaseState = if (active) {
        animateFloatAsState(
            targetValue = phaseTarget,
            animationSpec = spring(
                dampingRatio = 0.90f,
                stiffness = 115f,
                visibilityThreshold = 0.01f,
            ),
            label = "musicKineticBeatPhase",
        )
    } else {
        zeroState
    }
    return remember(beatLevelState, beatPhaseState) {
        MusicKineticMotion(beatLevel = beatLevelState, beatPhase = beatPhaseState)
    }
}

/**
 * Observes [MusicPlayer.visualBeatLevel] strictly while [enabled] is true and
 * the UI lifecycle is RESUMED, returning a spring-smoothed [State] that callers
 * read inside Draw/GraphicsLayer lambdas so recomposition overhead stays 0.
 */
@Composable
fun rememberMusicBeatState(
    player: MusicPlayer,
    enabled: Boolean,
): State<Float> = rememberMusicKineticMotion(player, enabled).beatLevel
