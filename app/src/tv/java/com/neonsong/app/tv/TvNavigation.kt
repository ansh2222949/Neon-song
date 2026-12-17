package com.neonsong.app.tv

import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.ui.common.ArtworkImage
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.NeonAppLogo
import com.neonsong.app.ui.common.NeonBrand
import com.neonsong.app.ui.theme.LocalFullDarkAmoled
import com.neonsong.app.ui.theme.LocalNeonCorners
import com.neonsong.app.ui.theme.SquircleShape
import kotlinx.coroutines.delay
import java.util.Calendar

internal enum class Destination(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Rounded.Home),
    Search("Search", Icons.Rounded.Search),
    Library("Library", Icons.Rounded.LibraryMusic),
    Player("Now playing", Icons.Rounded.PlayCircle),
    Queue("Queue", Icons.AutoMirrored.Rounded.QueueMusic),
    Lyrics("Lyrics", Icons.Rounded.Lyrics),
    Sound("Sound & color", Icons.Rounded.GraphicEq),
    Desktop("Desktop sync", Icons.Rounded.DesktopWindows),
    Phone("Pair phone", Icons.Rounded.PhoneAndroid),
}

@Composable
internal fun Modifier.tvEntrance(delayMs: Int = 0): Modifier {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(reveal) {
        reveal.animateTo(1f, tween(ExpressiveMotion.Emphasized, delayMs, ExpressiveMotion.AppleEaseOut))
    }
    return graphicsLayer {
        alpha = reveal.value
        translationY = (1f - reveal.value) * 12.dp.toPx()
    }
}

@Composable
internal fun TvRail(
    page: Destination,
    active: FocusRequester,
    onFocus: (Boolean) -> Unit,
    navigate: (Destination) -> Unit,
) {
    val short = LocalConfiguration.current.screenHeightDp < 450
    Column(Modifier.width(if (short) 158.dp else 176.dp)) {
        Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            NeonAppLogo(size = if (short) 32.dp else 38.dp)
            Text(NeonBrand.AppName, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Spacer(Modifier.height(if (short) 8.dp else 22.dp))
        Column(Modifier.onFocusChanged { onFocus(it.hasFocus) }.focusGroup()
            .verticalScroll(rememberScrollState()).padding(5.dp),
            verticalArrangement = Arrangement.spacedBy(if (short) 2.dp else 5.dp)) {
            Destination.entries.forEach { tab ->
                if (tab == Destination.Player || tab == Destination.Sound) {
                    Spacer(Modifier.height(if (short) 2.dp else 8.dp))
                }
                RemoteButton(tab.label, Modifier.fillMaxWidth().then(
                    if (tab == page) Modifier.focusRequester(active) else Modifier
                ), selected = tab == page, compact = true, icon = tab.icon) { navigate(tab) }
            }
        }
    }
}

@Composable
internal fun TvHeading(page: Destination) {
    val context = LocalContext.current
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000L - value % 60_000L)
        }
    }
    val title = if (page != Destination.Home) page.label else when (
        Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
    ) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp, maxLines = 1)
        Text(DateFormat.getTimeFormat(context).format(java.util.Date(now)),
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun RemoteButton(
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    detail: String? = null,
    compact: Boolean = false,
    icon: ImageVector? = null,
    artwork: PlayableTrack? = null,
    iconOnly: Boolean = false,
    click: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(when {
        pressed -> .965f
        focused && detail != null -> 1.012f
        focused -> 1.035f
        else -> 1f
    }, ExpressiveMotion.appleTactileSpring(), label = "TV focus")
    val colors = MaterialTheme.colorScheme
    val shape = if (iconOnly) SquircleShape(24.dp) else LocalNeonCorners.current.trackRow
    val fill by animateColorAsState(when {
        focused -> colors.onSurface
        selected -> colors.primaryContainer
        compact -> Color.Transparent
        LocalFullDarkAmoled.current -> Color.Black
        else -> colors.onSurface.copy(alpha = .085f)
    }, tween(ExpressiveMotion.Quick), label = "TV highlight")
    val ink by animateColorAsState(when {
        focused -> colors.surface
        selected -> colors.onPrimaryContainer
        else -> colors.onSurface
    }, tween(ExpressiveMotion.Quick), label = "TV label")
    val short = LocalConfiguration.current.screenHeightDp < 450
    Row(
        modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clip(shape).background(fill)
            .border(1.dp, if (focused) colors.primary else if (compact) Color.Transparent
                else colors.onSurface.copy(.12f), shape)
            .semantics { this.selected = selected }
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = click)
            .heightIn(min = if (compact && short) 30.dp else if (compact) 39.dp else 42.dp)
            .padding(horizontal = if (iconOnly) 0.dp else 13.dp, vertical = if (compact) 3.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp, if (iconOnly) Alignment.CenterHorizontally else Alignment.Start),
    ) {
        if (artwork != null) {
            ArtworkImage(artwork.title, artwork.artist, artwork.artworkUrl, Icons.Rounded.MusicNote,
                Modifier.size(39.dp).clip(SquircleShape(10.dp)), decodeSizePx = 144, enable3DGlass = false)
        } else if (icon != null) {
            Icon(icon, if (iconOnly) label else null, Modifier.size(if (iconOnly) 25.dp else 19.dp), tint = ink)
        }
        if (!iconOnly) Column {
            Text(label, color = ink, style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrBlank()) Text(detail, color = ink.copy(alpha = .77f),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
