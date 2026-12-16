package com.neonsong.app.ui.artist

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.neonsong.app.R
import com.neonsong.app.ui.common.BindSmoothModalBottomSheet
import com.neonsong.app.ui.theme.LocalLiquidGlass
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neonsong.app.data.model.ArtistExternalLink
import com.neonsong.app.data.model.ArtistLinkPlatform
import com.neonsong.app.data.model.ArtistPageData
import com.neonsong.app.ui.common.ArtworkImage
import com.neonsong.app.ui.common.profileReveal
import com.neonsong.app.ui.common.rememberProfileEntrance
import com.neonsong.app.ui.common.revealOnFirstVisible

internal object OfficialBrandVectorPaths {
    const val X_LOGO_SVG =
        "M 18.244 2.25 h 3.308 l -7.227 8.26 l 8.502 11.24 H 16.17 l -5.214 -6.817 L 4.99 21.75 H 1.68 l 7.73 -8.835 L 1.254 2.25 H 8.08 l 4.713 6.231 z m -1.161 17.52 h 1.833 L 7.084 4.126 H 5.117 z"
    const val SPOTIFY_WAVES_SVG =
        "M 17.9 10.9 C 14.7 9 9.35 8.8 6.3 9.75 c -0.5 0.15 -1 -0.15 -1.15 -0.6 c -0.15 -0.5 0.15 -1 0.6 -1.15 c 3.55 -1.05 9.4 -0.85 13.1 1.35 c 0.45 0.25 0.6 0.85 0.35 1.3 c -0.25 0.35 -0.85 0.5 -1.3 0.25 z m -0.1 2.8 c -0.25 0.35 -0.7 0.5 -1.05 0.25 c -2.7 -1.65 -6.8 -2.15 -9.95 -1.15 c -0.4 0.1 -0.85 -0.1 -0.95 -0.5 c -0.1 -0.4 0.1 -0.85 0.5 -0.95 c 3.65 -1.1 8.15 -0.55 11.25 1.35 c 0.3 0.15 0.45 0.65 0.2 1 z m -1.2 2.75 c -0.2 0.3 -0.55 0.4 -0.85 0.2 c -2.35 -1.45 -5.3 -1.75 -8.8 -0.95 c -0.35 0.1 -0.65 -0.15 -0.75 -0.45 c -0.1 -0.35 0.15 -0.65 0.45 -0.75 c 3.8 -0.85 7.1 -0.5 9.7 1.1 c 0.35 0.15 0.4 0.55 0.25 0.85 z"
    const val TIKTOK_LOGO_SVG =
        "M 19.59 6.69 a 4.83 4.83 0 0 1 -3.77 -4.25 V 2 h -3.45 v 13.67 a 2.89 2.89 0 0 1 -5.2 1.74 a 2.89 2.89 0 0 1 2.31 -4.64 a 2.93 2.93 0 0 1 0.88 0.13 V 9.4 a 6.84 6.84 0 0 0 -1 -0.05 A 6.33 6.33 0 0 0 5 20.1 a 6.34 6.34 0 0 0 10.86 -4.43 v -7 a 8.16 8.16 0 0 0 4.77 1.52 v -3.4 a 4.85 4.85 0 0 1 -1 -0.1 z"
    const val FACEBOOK_LOGO_SVG =
        "M 14 13.5 h 2.5 l 1 -4 H 14 v -2 c 0 -1.03 0 -2 2 -2 h 1.5 V 2.14 c -0.326 -0.043 -1.557 -0.14 -2.857 -0.14 C 11.928 2 10 3.657 10 6.7 v 2.8 H 7 v 4 h 3 V 22 h 4 z"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ArtistAboutSheet(
    data: ArtistPageData,
    accentColor: Color,
    onDismiss: () -> Unit,
    onExploreTag: (String) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    val glass = LocalLiquidGlass.current
    val accent = if (accentColor.isSpecified && accentColor.alpha > 0f) accentColor else colors.primary
    val artistName = data.name
    val artwork = data.artworkUrl?.takeIf(String::isNotBlank) ?: data.bannerUrl?.takeIf(String::isNotBlank) ?: data.fallbackArtworkUrl
    val facts = remember(data.artistType, data.originCountry, data.activeYears) {
        listOfNotNull(data.artistType, data.originCountry, data.activeYears)
            .filter(String::isNotBlank).joinToString(" · ")
    }
    val listeners = data.monthlyListeners?.takeIf(String::isNotBlank) ?: data.subscribers?.takeIf(String::isNotBlank)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    BindSmoothModalBottomSheet(sheetState)

    fun openExternalUrl(rawUrl: String) {
        if (!rawUrl.startsWith("https://", ignoreCase = true) &&
            !rawUrl.startsWith("http://", ignoreCase = true)
        ) {
            return
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = 600.dp,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = colors.surface,
        contentColor = colors.onSurface,
        tonalElevation = 0.dp,
        dragHandle = null,
    ) {
        val entrance = rememberProfileEntrance(artistName)
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (glass) Modifier.background(
                            Brush.verticalGradient(listOf(accent.copy(alpha = 0.10f), Color.Transparent)),
                        ) else Modifier,
                    )
                    .padding(horizontal = 24.dp),
            ) {
                Spacer(
                    Modifier.align(Alignment.CenterHorizontally)
                        .padding(top = 9.dp).size(width = 34.dp, height = 4.dp)
                        .background(colors.onSurfaceVariant.copy(alpha = 0.34f), CircleShape),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().profileReveal(entrance),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.artist_about_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Close, stringResource(R.string.common_close), modifier = Modifier.size(20.dp))
                    }
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .profileReveal(entrance, 0.18f)
                        .liquidGlassSurface(shape = SquircleShape(22.dp), accentTint = accent, borderWidth = 0.8.dp)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ArtworkImage(
                        name = artistName,
                        artist = "",
                        embeddedUrl = artwork,
                        fallbackIcon = Icons.Filled.Person,
                        decodeSizePx = 192,
                        crossfade = false,
                        enable3DGlass = false,
                        modifier = Modifier.size(76.dp).clip(CircleShape)
                            .border(2.dp, accent.copy(alpha = 0.55f), CircleShape),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            artistName,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() },
                        )
                        if (facts.isNotEmpty()) {
                            Text(facts, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                        if (listeners != null) {
                            Text(listeners, style = MaterialTheme.typography.labelLarge, color = colors.primary)
                        }
                    }
                }

                val bio = data.bio?.trim()?.takeIf(String::isNotEmpty)
                Text(
                    text = bio ?: stringResource(R.string.artist_about_bio_missing, artistName),
                    modifier = Modifier.profileReveal(entrance, 0.32f),
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                    color = if (bio == null) colors.onSurfaceVariant else colors.onSurface,
                )

                if (data.tags.isNotEmpty()) {
                    Column(Modifier.revealOnFirstVisible(0.44f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.artist_about_genres),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.semantics { heading() },
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            data.tags.take(8).forEach { tag ->
                                Surface(
                                    onClick = { onExploreTag(tag) },
                                    shape = CircleShape,
                                    color = colors.primaryContainer,
                                    contentColor = colors.onPrimaryContainer,
                                ) {
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelLarge,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (data.externalLinks.isNotEmpty()) {
                    Column(Modifier.revealOnFirstVisible(0.50f)) {
                        Text(
                            stringResource(R.string.artist_about_links),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(bottom = 6.dp).semantics { heading() },
                        )
                        Column(
                            Modifier.fillMaxWidth()
                                .liquidGlassSurface(shape = SquircleShape(20.dp), borderWidth = 0.8.dp)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            data.externalLinks.forEach { link ->
                                ArtistLinkRow(link, onClick = { openExternalUrl(link.url) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistLinkRow(link: ArtistExternalLink, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val detail = link.handleOrDomain?.takeIf { it.isNotBlank() && !it.equals(link.platform.label, ignoreCase = true) }
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OfficialPlatformLogo(link.platform, tint = colors.primary)
        Column(Modifier.weight(1f)) {
            Text(link.platform.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun OfficialPlatformLogo(
    platform: ArtistLinkPlatform,
    tint: Color,
) {
    val badgeShape = remember { RoundedCornerShape(9.dp) }

    when (platform) {
        ArtistLinkPlatform.INSTAGRAM -> {
            val igGradient = remember {
                Brush.linearGradient(
                    0.0f to Color(0xFFFCAF45),
                    0.35f to Color(0xFFFD1D1D),
                    0.70f to Color(0xFFE1306C),
                    1.0f to Color(0xFF833AB4),
                )
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(badgeShape)
                    .background(igGradient, badgeShape)
                    .drawWithCache {
                        val stroke = Stroke(width = 1.7.dp.toPx())
                        val inset = 7.dp.toPx()
                        val boxSize = size.width - inset * 2f
                        onDrawBehind {
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(inset, inset),
                                size = Size(boxSize, boxSize),
                                cornerRadius = CornerRadius(4.5.dp.toPx(), 4.5.dp.toPx()),
                                style = stroke,
                            )
                            drawCircle(
                                color = Color.White,
                                radius = boxSize * 0.26f,
                                center = Offset(size.width * 0.5f, size.height * 0.5f),
                                style = stroke,
                            )
                            drawCircle(
                                color = Color.White,
                                radius = 1.25.dp.toPx(),
                                center = Offset(size.width * 0.67f, size.height * 0.33f),
                            )
                        }
                    },
            )
        }
        ArtistLinkPlatform.X -> {
            val xPath = remember { PathParser().parsePathString(OfficialBrandVectorPaths.X_LOGO_SVG).toPath() }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF000000), CircleShape)
                    .border(0.9.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                    .drawWithCache {
                        val pad = 7.dp.toPx()
                        val iconSize = (size.minDimension - pad * 2f).coerceAtLeast(1f)
                        onDrawBehind {
                            withTransform({
                                translate(pad, pad)
                                scale(iconSize / 24f, iconSize / 24f, pivot = Offset.Zero)
                            }) {
                                drawPath(path = xPath, color = Color.White)
                            }
                        }
                    },
            )
        }
        ArtistLinkPlatform.YOUTUBE -> {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(badgeShape)
                    .background(Color(0xFF1A0709), badgeShape)
                    .border(0.75.dp, Color(0xFFFF0000).copy(alpha = 0.40f), badgeShape)
                    .drawWithCache {
                        val w = 24.dp.toPx()
                        val h = 17.dp.toPx()
                        val left = (size.width - w) * 0.5f
                        val top = (size.height - h) * 0.5f
                        val triangle = Path().apply {
                            moveTo(size.width * 0.43f, size.height * 0.36f)
                            lineTo(size.width * 0.65f, size.height * 0.50f)
                            lineTo(size.width * 0.43f, size.height * 0.64f)
                            close()
                        }
                        onDrawBehind {
                            drawRoundRect(
                                color = Color(0xFFFF0000),
                                topLeft = Offset(left, top),
                                size = Size(w, h),
                                cornerRadius = CornerRadius(4.8.dp.toPx(), 4.8.dp.toPx()),
                            )
                            drawPath(path = triangle, color = Color.White)
                        }
                    },
            )
        }
        ArtistLinkPlatform.SPOTIFY -> {
            val spotifyPath = remember { PathParser().parsePathString(OfficialBrandVectorPaths.SPOTIFY_WAVES_SVG).toPath() }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1DB954), CircleShape)
                    .drawWithCache {
                        val s = size.minDimension
                        onDrawBehind {
                            withTransform({
                                scale(s / 24f, s / 24f, pivot = Offset.Zero)
                            }) {
                                drawPath(path = spotifyPath, color = Color(0xFF06130A))
                            }
                        }
                    },
            )
        }
        ArtistLinkPlatform.APPLE_MUSIC -> {
            val appleBrush = remember {
                Brush.verticalGradient(listOf(Color(0xFFFA586A), Color(0xFFFA233B)))
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(badgeShape)
                    .background(appleBrush, badgeShape)
                    .drawWithCache {
                        val notePath = Path().apply {
                            val w = size.width
                            val h = size.height
                            moveTo(w * 0.40f, h * 0.66f)
                            lineTo(w * 0.40f, h * 0.30f)
                            lineTo(w * 0.72f, h * 0.23f)
                            lineTo(w * 0.72f, h * 0.60f)
                        }
                        val beamPath = Path().apply {
                            val w = size.width
                            val h = size.height
                            moveTo(w * 0.38f, h * 0.32f)
                            lineTo(w * 0.74f, h * 0.24f)
                            lineTo(w * 0.74f, h * 0.34f)
                            lineTo(w * 0.38f, h * 0.42f)
                            close()
                        }
                        onDrawBehind {
                            drawPath(
                                path = notePath,
                                color = Color.White,
                                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                            )
                            drawPath(path = beamPath, color = Color.White)
                            drawOval(
                                color = Color.White,
                                topLeft = Offset(size.width * 0.24f, size.height * 0.60f),
                                size = Size(size.width * 0.20f, size.height * 0.16f),
                            )
                            drawOval(
                                color = Color.White,
                                topLeft = Offset(size.width * 0.56f, size.height * 0.54f),
                                size = Size(size.width * 0.20f, size.height * 0.16f),
                            )
                        }
                    },
            )
        }
        ArtistLinkPlatform.TIKTOK -> {
            val tiktokPath = remember { PathParser().parsePathString(OfficialBrandVectorPaths.TIKTOK_LOGO_SVG).toPath() }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(badgeShape)
                    .background(Color(0xFF000000), badgeShape)
                    .border(0.85.dp, Color(0xFF25F4EE).copy(alpha = 0.42f), badgeShape)
                    .drawWithCache {
                        val pad = 6.dp.toPx()
                        val dx = 0.8.dp.toPx()
                        val dy = 0.6.dp.toPx()
                        val iconSize = (size.minDimension - pad * 2f).coerceAtLeast(1f)
                        onDrawBehind {
                            withTransform({
                                translate(pad - dx, pad - dy)
                                scale(iconSize / 24f, iconSize / 24f, pivot = Offset.Zero)
                            }) {
                                drawPath(path = tiktokPath, color = Color(0xFF25F4EE))
                            }
                            withTransform({
                                translate(pad + dx, pad + dy)
                                scale(iconSize / 24f, iconSize / 24f, pivot = Offset.Zero)
                            }) {
                                drawPath(path = tiktokPath, color = Color(0xFFFE2C55))
                            }
                            withTransform({
                                translate(pad, pad)
                                scale(iconSize / 24f, iconSize / 24f, pivot = Offset.Zero)
                            }) {
                                drawPath(path = tiktokPath, color = Color.White)
                            }
                        }
                    },
            )
        }
        ArtistLinkPlatform.FACEBOOK -> {
            val facebookPath = remember { PathParser().parsePathString(OfficialBrandVectorPaths.FACEBOOK_LOGO_SVG).toPath() }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1877F2), CircleShape)
                    .drawWithCache {
                        val pad = 4.dp.toPx()
                        val iconSize = (size.minDimension - pad * 2f).coerceAtLeast(1f)
                        onDrawBehind {
                            withTransform({
                                translate(pad, pad)
                                scale(iconSize / 24f, iconSize / 24f, pivot = Offset.Zero)
                            }) {
                                drawPath(path = facebookPath, color = Color.White)
                            }
                        }
                    },
            )
        }
        ArtistLinkPlatform.SOUNDCLOUD -> {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(badgeShape)
                    .background(Color(0xFFFF5500), badgeShape)
                    .drawWithCache {
                        val stroke = 2.dp.toPx()
                        onDrawBehind {
                            val yBase = size.height * 0.68f
                            val heights = floatArrayOf(0.18f, 0.28f, 0.36f, 0.24f, 0.32f)
                            heights.forEachIndexed { idx, hRatio ->
                                val x = size.width * (0.22f + idx * 0.14f)
                                drawLine(
                                    color = Color.White,
                                    start = Offset(x, yBase),
                                    end = Offset(x, yBase - size.height * hRatio),
                                    strokeWidth = stroke,
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                    },
            )
        }
        ArtistLinkPlatform.WEBSITE -> {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.22f), CircleShape)
                    .border(0.85.dp, tint.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Language,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        ArtistLinkPlatform.WIKIPEDIA -> {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1F232C), CircleShape)
                    .border(0.85.dp, Color.White.copy(alpha = 0.34f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "W",
                    fontSize = 15.sp,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
    }
}
