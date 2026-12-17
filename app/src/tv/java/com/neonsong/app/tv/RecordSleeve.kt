package com.neonsong.app.tv

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.common.ArtworkImage
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.NeonAppLogo
import com.neonsong.app.ui.theme.LocalFullDarkAmoled
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.SquircleShape
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun RecordSleeve(song: PlayableTrack?, playing: Boolean, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val edge = SquircleShape(19.dp)
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(reveal) {
        reveal.animateTo(1f, tween(720, easing = ExpressiveMotion.AppleEaseOut))
    }
    val turn = if (playing) {
        rememberInfiniteTransition(label = "Turntable").animateFloat(
            0f, 360f, infiniteRepeatable(tween(14500, easing = LinearEasing)), label = "Record label",
        )
    } else null
    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val side = minOf(maxHeight, maxWidth * .73f)
        val black = Color(0xFF0B0B12)
        Canvas(Modifier.size(side * .97f).graphicsLayer {
            translationX = side.toPx() * .39f * reveal.value
        }) {
            val radius = size.minDimension / 2f
            val gleam = Color(0xFF464654)
            drawCircle(Brush.sweepGradient(listOf(black, gleam, black, black, gleam, black, black)))
            repeat(27) { n ->
                drawCircle(Color.White.copy(if (n % 6 == 0) .19f else .08f),
                    radius * (.43f + n * .021f), style = Stroke(.65.dp.toPx()))
            }
            drawCircle(accent, radius * .385f)
            drawCircle(black, radius * .06f)
            drawCircle(Color.White.copy(.35f), radius - 1f, style = Stroke(1f))
        }
        Canvas(Modifier.size(side * .97f).graphicsLayer {
            translationX = side.toPx() * .39f * reveal.value
            rotationZ = turn?.value ?: 0f
        }) {
            drawArc(black.copy(.65f), -34f, 68f, false, topLeft = Offset(size.width * .35f, size.height * .35f),
                size = size * .30f, style = Stroke(2.dp.toPx()))
        }
        Box(Modifier.size(side).graphicsLayer {
            rotationZ = -6f * reveal.value
            scaleX = .93f + .07f * reveal.value
            scaleY = scaleX
        }.shadow(14.dp, edge).clip(edge).background(black).border(1.dp, Color.White.copy(.28f), edge)) {
            if (song == null) NeonAppLogo(size = side, shape = edge, contentDescription = null)
            else ArtworkImage(song.title, song.artist, song.artworkUrl, Icons.Rounded.MusicNote,
                Modifier.fillMaxSize(), decodeSizePx = 768, enable3DGlass = false)
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(
                listOf(Color.White.copy(.18f), Color.Transparent, Color.Transparent, black.copy(.18f)))))
        }
    }
}

@Composable
internal fun MusicSpotlight(
    model: TelevisionLibrary,
    navigate: (Destination) -> Unit,
    emptyTitle: String = "Music on your TV",
) {
    val state = model.playback.state
    val live by remember(state) { state.map { it.current to it.isPlaying }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(state.value.current to state.value.isPlaying)
    val song = live.first
    val colors = MaterialTheme.colorScheme
    val short = LocalConfiguration.current.screenHeightDp < 450
    val card = SquircleShape(28.dp)
    val background = when {
        LocalFullDarkAmoled.current -> Brush.horizontalGradient(listOf(Color.Black, Color.Black))
        !LocalLiquidGlass.current -> Brush.horizontalGradient(listOf(colors.surfaceContainer, colors.surfaceContainerHigh))
        else -> Brush.linearGradient(listOf(colors.primaryContainer.copy(.76f), colors.surface.copy(.55f),
            colors.tertiaryContainer.copy(.8f)))
    }
    Row(Modifier.fillMaxWidth().heightIn(min = if (short) 202.dp else 242.dp)
        .clip(card).background(background).border(1.dp, colors.onSurface.copy(.13f), card)
        .padding(horizontal = if (short) 20.dp else 26.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (short) 7.dp else 11.dp)) {
            Text(when {
                song == null -> "NEON SONG"
                live.second -> "NOW PLAYING"
                else -> "ON PAUSE"
            }, color = colors.primary, style = MaterialTheme.typography.labelMedium, letterSpacing = 2.sp,
                fontWeight = FontWeight.Bold)
            Text(song?.title ?: emptyTitle, fontSize = if (short) 27.sp else 34.sp,
                lineHeight = if (short) 30.sp else 37.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(song?.artist ?: "Search for a song or play one from your phone.",
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (song == null) {
                    RemoteButton("Find music", selected = true, icon = Icons.Rounded.Search) { navigate(Destination.Search) }
                    RemoteButton("Pair phone", icon = Icons.Rounded.PhoneAndroid) { navigate(Destination.Phone) }
                } else {
                    RemoteButton(if (live.second) "Pause" else "Play", selected = true,
                        icon = if (live.second) Icons.Rounded.Pause else Icons.Rounded.PlayArrow) {
                        model.playback.togglePlayPause()
                    }
                    RemoteButton("Open player", icon = Destination.Player.icon) { navigate(Destination.Player) }
                }
            }
        }
        key(song?.stableId) {
            RecordSleeve(song, live.second, Modifier.fillMaxWidth(.41f).height(if (short) 152.dp else 188.dp))
        }
    }
}

@Composable
internal fun QuickAccess(navigate: (Destination) -> Unit) {
    Column(Modifier.tvEntrance(80), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Quick access", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(Destination.Library, Destination.Sound, Destination.Desktop).forEach { tab ->
                RemoteButton(tab.label, Modifier.weight(1f).height(62.dp), icon = tab.icon) { navigate(tab) }
            }
        }
    }
}
