package com.neonsong.app.ui.feed

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import com.neonsong.app.ui.common.ExpressiveMotion
import androidx.compose.ui.res.stringResource
import com.neonsong.app.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.neonsong.app.ui.theme.LocalBottomChromePadding
import com.neonsong.app.ui.theme.NeonSpacing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.map
import coil.compose.AsyncImage
import com.kyant.backdrop.Backdrop
import com.neonsong.app.data.music.HomeChip
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.ui.common.liquidHeaderEntrance
import com.neonsong.app.ui.common.safeHorizontalContentPadding
import com.neonsong.app.ui.common.NeonType
import com.neonsong.app.ui.theme.GlassActionButton as Button
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.util.LocalHapticManager
import com.neonsong.app.ui.common.makeRoomForHomeLogo
import com.neonsong.app.ui.common.profileReveal
import com.neonsong.app.ui.common.NeonGlassSection
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Download

@Composable
internal fun InfiniteRadioHero(
    preview: List<YouTubeMusicTrack>,
    onPlay: () -> Unit,
    onShuffle: () -> Unit = onPlay,
) {
    val haptics = LocalHapticManager.current
    val enabled = preview.isNotEmpty()
    val covers = remember(preview) {
        preview.mapNotNull { it.artworkUrl?.takeIf(String::isNotBlank) }.distinct().take(3)
    }
    val artists = remember(preview) {
        preview.map { com.neonsong.app.util.ArtistHelper.primaryArtist(it.artist) }
            .filter(String::isNotBlank).distinctBy { it.lowercase() }.take(3).joinToString(" · ")
    }
    val colors = MaterialTheme.colorScheme
    val glass = LocalLiquidGlass.current
    val shape = SquircleShape(26.dp)

    Surface(
        onClick = {
            haptics.click()
            onPlay()
        },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(horizontal = NeonSpacing.ScreenHorizontal),
        shape = shape,
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = if (glass) 0.55f else 0.32f)),
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.linearGradient(
                        listOf(colors.primary.copy(alpha = if (glass) 0.19f else 0.12f),
                            Color.Transparent, colors.tertiary.copy(alpha = 0.13f)),
                    ),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.feed_infinite_radio),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        if (artists.isEmpty()) stringResource(R.string.feed_jump_sub) else artists,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (covers.isNotEmpty() && LocalDensity.current.fontScale < 1.5f) {
                    RadioCoverStack(covers)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .background(if (enabled) colors.primary else colors.surfaceContainerHighest, CircleShape)
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ink = if (enabled) colors.onPrimary else colors.onSurfaceVariant
                    Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(20.dp), tint = ink)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.start_station), style = MaterialTheme.typography.labelLarge, color = ink)
                }
                Surface(
                    onClick = {
                        haptics.click()
                        onShuffle()
                    },
                    enabled = enabled,
                    shape = CircleShape,
                    color = colors.surfaceContainerHighest,
                    modifier = Modifier.size(48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Shuffle, stringResource(R.string.shuffle_station), modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RadioCoverStack(covers: List<String>) {
    // A lazy item may leave composition and come back during a single scroll.
    var opened by rememberSaveable { mutableStateOf(false) }
    val spread = remember { Animatable(if (opened) 1f else 0f) }
    LaunchedEffect(Unit) {
        opened = true
        spread.animateTo(1f, tween(ExpressiveMotion.Emphasized, easing = ExpressiveMotion.AppleEaseOut))
    }
    val shape = SquircleShape(14.dp)
    Box(
        modifier = Modifier.size(width = (72 + 18 * covers.lastIndex).dp, height = 80.dp),
        contentAlignment = Alignment.Center,
    ) {
        for (index in covers.indices.reversed()) {
            val position = index - covers.lastIndex / 2f
            AsyncImage(
                model = covers[index],
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(68.dp)
                    .graphicsLayer {
                        rotationZ = position * 11f * spread.value
                        translationX = position * 18.dp.toPx() * spread.value
                        translationY = index * -2.dp.toPx() * spread.value
                    }
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(1.dp, Color.White.copy(alpha = 0.42f), shape),
            )
        }
    }
}

@Composable
internal fun TasteStrip(
    tags: List<String>,
    launching: String?,
    onTagClick: (String) -> Unit,
) {
    val hapticManager = LocalHapticManager.current
    val neonAccents = remember {
        listOf(
            Color(0xFF00E5FF),
            Color(0xFFB388FF),
            Color(0xFFFF4081),
            Color(0xFF00E676),
            Color(0xFFFFAB00),
            Color(0xFF7C4DFF),
            Color(0xFFFF5252),
            Color(0xFF40C4FF),
        )
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        FeedSectionHeader(
            title = "Your Sound",
            subtitle = "Tap a vibe to start instant radio",
        )
        val tagKeys = remember(tags) { buildStableChipKeys(tags) { "tag_$it" } }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(top = 10.dp),
        ) {
            itemsIndexed(tags, key = { index, _ -> tagKeys[index] }) { index, tag ->
                val displayTag = remember(tag) { tag.displayName() }
                val isLoading = launching?.equals(displayTag, ignoreCase = true) == true
                val accentColor = neonAccents[index % neonAccents.size]
                Box(
                    modifier = Modifier
                        .liquidGlassSurface(
                            shape = SquircleShape(16.dp),
                            borderWidth = 1.dp,
                            accentTint = accentColor.copy(alpha = if (isLoading) 0.75f else 0.32f),
                            interactive = true,
                            onClick = {
                                hapticManager.click()
                                onTagClick(tag)
                            },
                        ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accentColor),
                        )
                        Text(
                            displayTag,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (isLoading) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = "Starting radio",
                                tint = accentColor,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FeedLoadingSkeleton() {
    val bottomPadding = LocalBottomChromePadding.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = 12.dp,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(NeonSpacing.SectionGap),
        userScrollEnabled = false,
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(208.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
        }
        item {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(2) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(64.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainer),
                            )
                        }
                    }
                }
            }
        }
        items(3, contentType = { "skeletonRow" }) { row ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 18.dp)
                        .width((140 + row * 30).dp)
                        .height(20.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    userScrollEnabled = false,
                ) {
                    items(4, contentType = { "skeletonCard" }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(148.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            )
                            Box(
                                modifier = Modifier
                                    .width(110.dp)
                                    .height(12.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FeedFooter(lastUpdatedMillis: Long) {
    val label = remember(lastUpdatedMillis) {
        if (lastUpdatedMillis <= 0L) "Made for you from your taste"
        else try {
            val time = java.time.Instant.ofEpochMilli(lastUpdatedMillis)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
            "Updated $time · Made for you from your taste"
        } catch (_: Exception) {
            "Made for you from your taste"
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            textAlign = TextAlign.Center,
        )
    }
}


@Composable
internal fun FeedSectionHeader(
    title: String,
    subtitle: String? = null,
    actionText: String? = null,
    actionIcon: ImageVector? = null,
    onActionClick: (() -> Unit)? = null,
    onShuffleClick: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .then(
                    if (onActionClick != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onActionClick,
                        )
                    } else Modifier,
                ),
        ) {
            Text(
                title,
                style = NeonType.SectionTitle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .semantics { heading() }
                    .padding(start = 2.dp),
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 2.dp),
                )
            }
        }
        if (onShuffleClick != null) {
            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onShuffleClick()
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.75f),
                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.12f)),
            ) {
                Box(
                    modifier = Modifier.padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = "Shuffle $title",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        if (actionText != null && onActionClick != null) {
            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onActionClick()
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    actionIcon?.let { icon ->
                        Icon(
                            if (icon == Icons.Filled.PlayArrow) Icons.Filled.PlayCircle else icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Text(
                        actionText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
internal fun FeedEmptyState(
    message: String,
    onRetry: () -> Unit,
    onOpenSearch: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeHorizontalContentPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = LocalBottomChromePadding.current)
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
            modifier = Modifier.size(72.dp),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = "Find your next favorite",
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onOpenSearch,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Search music", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
            Surface(
                onClick = onRetry,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Try again",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
internal fun LiquidGlassHomeHeader(
    backdrop: Backdrop?,
    title: String,
    avatarUrl: String?,
    customPhotoUri: String?,
    chips: List<HomeChip>,
    selectedChip: HomeChip?,
    onChipClick: (HomeChip) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccount: () -> Unit,
    scrollFraction: () -> Float,
    modifier: Modifier = Modifier,
    chipThumbnails: Map<String, String> = emptyMap(),
) {
    val liquidGlass = LocalLiquidGlass.current
    val isGlassActive = liquidGlass && backdrop != null && isLiquidGlassBackdropSupported()
    val isDark = LocalIsDarkTheme.current
    val borderBrush = remember(isDark) {
        Brush.verticalGradient(
            0.0f to Color.White.copy(alpha = if (isDark) 0.32f else 0.50f),
            0.45f to Color.White.copy(alpha = if (isDark) 0.08f else 0.15f),
            1.0f to Color.White.copy(alpha = if (isDark) 0.20f else 0.35f),
        )
    }

    Surface(
        shape = FeedHeaderShape,
        color = if (isGlassActive) {
            Color.Transparent
        } else {
            MaterialTheme.colorScheme.surface
        },
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = if (isGlassActive || com.neonsong.app.ui.theme.LocalFullDarkAmoled.current) null else BorderStroke(width = 1.dp, brush = borderBrush),
        modifier = modifier
            .fillMaxWidth()
            .liquidHeaderEntrance()
            .liquidGlassChrome(
                shape = FeedHeaderShape,
                enabled = isGlassActive,
                preset = LiquidGlassPreset.Header,
                backdrop = backdrop,
                accentTint = Color.Unspecified,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .padding(bottom = if (chips.isNotEmpty()) 10.dp else 14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                com.neonsong.app.ui.common.HomeHeaderLogo()
                Spacer(Modifier.width(8.dp))
                val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
                Text(
                    text = title,
                    modifier = Modifier.weight(1f).makeRoomForHomeLogo().graphicsLayer {
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (rtl) 1f else 0f, 0.5f)
                        scaleX = 1f - 0.15f * scrollFraction()
                        scaleY = scaleX
                    }.semantics { heading() },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                    ),
                    color = if (isDark) Color.White else MaterialTheme.colorScheme.onSurface,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    LiquidGlassActionIcon(
                        icon = Icons.Filled.Search,
                        contentDescription = "Search",
                        onClick = onOpenSearch,
                    )
                    LiquidGlassActionIcon(
                        icon = Icons.Filled.Download,
                        contentDescription = "Downloads",
                        onClick = onOpenDownloads,
                    )
                    LiquidGlassProfileButton(
                        avatarUrl = avatarUrl,
                        customPhotoUri = customPhotoUri,
                        onClick = onOpenAccount,
                    )
                }
            }

            if (chips.isNotEmpty()) {
                LiquidGlassChipsRow(
                    chips = chips,
                    selectedChip = selectedChip,
                    onChipClick = onChipClick,
                    chipThumbnails = chipThumbnails,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun LiquidGlassActionIcon(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticManager = LocalHapticManager.current

    Box(
        modifier = modifier
            .size(48.dp)
            .liquidGlassSurface(
                shape = CircleShape,
                borderWidth = 0.9.dp,
                interactive = true,
                onClick = {
                    hapticManager.click()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun LiquidGlassProfileButton(
    avatarUrl: String?,
    customPhotoUri: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticManager = LocalHapticManager.current

    Box(
        modifier = modifier
            .size(48.dp)
            .liquidGlassSurface(
                shape = CircleShape,
                borderWidth = 0.9.dp,
                interactive = true,
                onClick = {
                    hapticManager.click()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        com.neonsong.app.ui.home.ProfileAvatar(
            avatarUrl = avatarUrl,
            customPhotoUri = customPhotoUri,
            modifier = Modifier.size(38.dp),
        )
    }
}

@Composable
fun LiquidGlassChipsRow(
    chips: List<HomeChip>,
    selectedChip: HomeChip?,
    onChipClick: (HomeChip) -> Unit,
    modifier: Modifier = Modifier,
    chipThumbnails: Map<String, String> = emptyMap(),
) {
    if (chips.isEmpty()) return
    val hapticManager = LocalHapticManager.current
    val colors = MaterialTheme.colorScheme
    val chipKeys = remember(chips) {
        buildStableChipKeys(chips) { chip ->
            "chip_${chip.title}_${chip.browseId.orEmpty()}_${chip.params.orEmpty()}"
        }
    }

    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        itemsIndexed(
            items = chips,
            key = { index, _ -> chipKeys[index] },
            contentType = { _, _ -> "home_chip" },
        ) { _, chip ->
            val isSelected = chip == selectedChip
            val thumb = chipThumbnails[MoodChipArtworkResolver.chipKey(chip)]
            val fill by animateColorAsState(
                if (isSelected) colors.primary else colors.surfaceContainer,
                tween(ExpressiveMotion.Quick), label = "filter fill",
            )
            val ink by animateColorAsState(
                if (isSelected) colors.onPrimary else colors.onSurfaceVariant,
                tween(ExpressiveMotion.Quick), label = "filter content",
            )
            Surface(
                selected = isSelected,
                onClick = {
                    hapticManager.click()
                    onChipClick(chip)
                },
                shape = CircleShape,
                color = fill,
                contentColor = ink,
                border = BorderStroke(1.dp, if (isSelected) colors.secondary.copy(alpha = 0.46f) else colors.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.heightIn(min = 48.dp).padding(start = if (thumb == null) 14.dp else 8.dp, end = 14.dp),
                ) {
                    if (isSelected && thumb != null) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(24.dp))
                    } else if (thumb != null) {
                        AsyncImage(
                            model = thumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(24.dp).clip(CircleShape),
                        )
                    }
                    Text(chip.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun HomeChipsRow(
    chips: List<HomeChip>,
    selectedChip: HomeChip?,
    onChipClick: (HomeChip) -> Unit,
    modifier: Modifier = Modifier,
    chipThumbnails: Map<String, String> = emptyMap(),
) {
    LiquidGlassChipsRow(
        chips = chips,
        selectedChip = selectedChip,
        onChipClick = onChipClick,
        modifier = modifier,
        chipThumbnails = chipThumbnails,
    )
}


@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AppleAccountModalSheet(
    avatarUrl: String?,
    displayName: String?,
    customPhotoUri: String?,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenLastFm: () -> Unit,
    onOpenGenerator: () -> Unit,
    onOpenDiscover: () -> Unit = {},
    onOpenAudioQuality: () -> Unit,
    onOpenEqualizer: () -> Unit,
) {
    val haptics = LocalHapticManager.current
    val colors = MaterialTheme.colorScheme
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(entrance) {
        entrance.animateTo(1f, tween(280, easing = ExpressiveMotion.AppleEaseOut))
    }
    fun open(action: () -> Unit) {
        haptics.click()
        onDismiss()
        action()
    }
    com.neonsong.app.ui.common.NeonPopupCardSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Your space", Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                androidx.compose.material3.IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Close, "Close", tint = colors.onSurfaceVariant)
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth().profileReveal(entrance, 0f),
                shape = SquircleShape(26.dp),
                color = colors.surfaceContainerHigh,
                onClick = { open(onOpenSettings) },
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.18f), Color.Transparent)))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    com.neonsong.app.ui.home.ProfileAvatar(
                        avatarUrl = avatarUrl, customPhotoUri = customPhotoUri, modifier = Modifier.size(62.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(displayName?.takeIf { it.isNotBlank() } ?: "Profile & settings", style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold, color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("All app settings · Account and sync", style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant)
                    }
                    Icon(Icons.Rounded.Tune, null, tint = colors.primary, modifier = Modifier.size(24.dp))
                }
            }
            Row(
                Modifier.fillMaxWidth().profileReveal(entrance, 0.13f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AccountShortcut("Downloads", Icons.Rounded.Download, Modifier.weight(1f)) { open(onOpenDownloads) }
                AccountShortcut("Discover", Icons.Rounded.AutoAwesome, Modifier.weight(1f)) { open(onOpenDiscover) }
            }
            NeonGlassSection(horizontalMargin = 0.dp, verticalPadding = 4.dp,
                modifier = Modifier.profileReveal(entrance, 0.24f)) {
                AccountAction(Icons.Rounded.Headphones, "Audio quality", "Dolby Atmos and haptics", colors.primary) {
                    open(onOpenAudioQuality)
                }
                AccountAction(Icons.Rounded.GraphicEq, "Equalizer", "Sound tuning and AutoEQ", colors.tertiary) {
                    open(onOpenEqualizer)
                }
                AccountAction(Icons.Rounded.Person, "Last.fm & friends", "Scrobbling and listening activity", colors.secondary) {
                    open(onOpenLastFm)
                }
            }
            androidx.compose.material3.FilledTonalButton(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).profileReveal(entrance, 0.33f),
                onClick = { open(onOpenGenerator) },
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Open Mix Studio")
            }
        }
    }
}

@Composable
private fun AccountShortcut(title: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = modifier, shape = SquircleShape(20.dp), color = colors.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, Modifier.size(24.dp), tint = colors.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun AccountAction(icon: ImageVector, title: String, detail: String, accent: Color, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).background(accent.copy(alpha = 0.14f), SquircleShape(14.dp)),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = accent)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.ArrowForwardIos, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
    }
}

internal fun <T> buildStableChipKeys(
    items: List<T>,
    baseKey: (T) -> String,
): List<String> {
    val seen = HashMap<String, Int>(items.size)
    return items.map { item ->
        val raw = baseKey(item)
        val count = seen.getOrDefault(raw, 0)
        seen[raw] = count + 1
        if (count == 0) raw else "$raw#$count"
    }
}
