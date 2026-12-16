package com.neonsong.app.ui.generate

import com.neonsong.app.ui.common.rememberColumnHeader
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.neonsong.app.data.generate.MixBalance
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.generate.RECOMMENDATION_TRACK_COUNT
import com.neonsong.app.ui.common.ExpressiveGroup
import com.neonsong.app.ui.common.ExpressiveGroupSelectRow
import com.neonsong.app.ui.common.ExpressiveHeader
import com.neonsong.app.ui.common.rememberExpressiveHeaderBackdrop
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.wobbleOverscroll
import com.neonsong.app.ui.shell.FloatingNavDefaults
import com.neonsong.app.ui.common.NeonLivingCanvas
import com.neonsong.app.ui.player.LocalMusicPlayer
import com.neonsong.app.ui.theme.ExpressivePillShape
import com.neonsong.app.ui.theme.LiquidGlassButton
import com.neonsong.app.ui.theme.LiquidGlassChip
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.liquidGlassSurface

// Local expressive shape scale, matching the Settings screen's redesign so
// Generator feels like part of the same premium visual language.
private val GeneratorCardShape = SquircleShape(20.dp)
private val GeneratorOuterCardShape = SquircleShape(24.dp)
private val IconBadgeShape = SquircleShape(14.dp)

/**
 * Playlist generation itself (GenerateViewModel: mode selection, options,
 * track count, the generate call) is completely untouched here — this file
 * only changes how it's presented: expressive mode cards with icon badges
 * and press feedback, a cleaner options card, and Material 3 Expressive
 * typography/spacing throughout.
 */
@Composable
fun GenerateScreen(
    onNavigateToPlaylist: (Long?) -> Unit = {},
    onBack: (() -> Unit)? = null,
    viewModel: GenerateViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val headerBackdrop = rememberExpressiveHeaderBackdrop()
    val musicPlayer = LocalMusicPlayer.current
    val playbackState by musicPlayer.chromeState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    LaunchedEffect(state.selectedMode, state.isGenerating) {
        when {
            state.isGenerating -> listState.animateScrollToItem(0)
            state.selectedMode != null -> listState.animateScrollToItem(2)
        }
    }
    val isScrolling by remember(listState) { derivedStateOf { listState.isScrollInProgress } }

    LaunchedEffect(Unit) {
        viewModel.navEvents.collect { event ->
            when (event) {
                is GenerateNavEvent.NavigateToPlaylistLoading -> runCatching { onNavigateToPlaylist(event.playlistId) }
            }
        }
    }

    NeonLivingCanvas(
        currentTrack = playbackState.current,
        isPlaying = playbackState.isPlaying,
        isScrolling = isScrolling,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val headerMotion = rememberColumnHeader()
            Column(
                modifier = Modifier
                    .nestedScroll(headerMotion)
                    .fillMaxSize()
                    .adaptiveContentWidth(maxWidth = 760.dp)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            ) {
        ExpressiveHeader(
            motion = headerMotion,
            title = "Mix Studio",
            subtitle = "Start with a song, artist or mood",
            onBack = onBack,
            backdrop = headerBackdrop,
        )

        com.neonsong.app.ui.common.WithoutPlatformOverscroll {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = com.neonsong.app.ui.theme.NeonSpacing.ScreenHorizontal,
                end = com.neonsong.app.ui.theme.NeonSpacing.ScreenHorizontal,
                top = 16.dp,
                bottom = com.neonsong.app.ui.theme.LocalBottomChromePadding.current,
            ),
            verticalArrangement = Arrangement.spacedBy(com.neonsong.app.ui.theme.NeonSpacing.CardGap),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipToBounds()
                .liquidGlassSource(headerBackdrop)
                .wobbleOverscroll(),
        ) {
            item(key = "generator_intro") {
                GeneratorWelcomeCard(selectedMode = state.selectedMode)
            }

            if (state.isGenerating) {
                item(key = "loadingOverlay") {
                    com.neonsong.app.ui.common.GenerationProgressCard(message = state.loadingMessage)
                }
            }

            item(key = "modeGroup") {
                val modes = GenerateMode.entries.toList()
                ExpressiveGroup(rowCount = modes.size) { index, position ->
                    val mode = modes[index]
                    val (badgeContainer, badgeTint) = badgeColorsFor(iconFor(mode))
                    ExpressiveGroupSelectRow(
                        icon = iconFor(mode),
                        title = mode.label,
                        subtitle = mode.description,
                        selected = state.selectedMode == mode,
                        position = position,
                        onClick = { if (!state.isGenerating) viewModel.selectMode(mode) },
                        badgeContainer = badgeContainer,
                        badgeTint = badgeTint,
                    )
                }
            }

            state.selectedMode?.let { mode ->
                if (!state.isGenerating) {
                    item(key = "options") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    shape = GeneratorOuterCardShape,
                                    borderWidth = 0.9.dp,
                                    alphaScale = 1.08f,
                                ),
                        ) {
                            Column(Modifier.padding(20.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier
                                            .size(36.dp)
                                            .clip(IconBadgeShape)
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Filled.Tune,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Text("Options", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.height(16.dp))

                                when (mode) {
                                    GenerateMode.TOP, GenerateMode.LIBRARY -> PeriodOptions(state.period, viewModel::setPeriod)
                                    GenerateMode.RECENT -> HintText("Uses your most recent scrobbles")
                                    GenerateMode.SIMILAR_TRACKS -> SimilarTrackSeedOptions(state, viewModel)
                                    GenerateMode.SIMILAR_ARTISTS -> SimilarArtistSeedOptions(state, viewModel)
                                    GenerateMode.TAG -> TagOptions(state.tagInput, viewModel::setTagInput, viewModel::setGenreChip)
                                    GenerateMode.MIX -> {
                                        Text("Mix balance", style = MaterialTheme.typography.titleSmall)
                                        Spacer(Modifier.height(8.dp))
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            items(MixBalance.entries, key = { it.name }) { balance ->
                                                val active = state.balance == balance
                                                Surface(
                                                    selected = active,
                                                    onClick = { viewModel.setBalance(balance) },
                                                    shape = androidx.compose.foundation.shape.CircleShape,
                                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                                                    contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                                ) {
                                                    Box(Modifier.height(48.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                                        Text(balance.label, style = MaterialTheme.typography.labelLarge)
                                                    }
                                                }
                                            }
                                        }
                                        HintText(when (state.balance) {
                                            MixBalance.FAMILIAR -> "Start with songs you’ve played or saved."
                                            MixBalance.BALANCED -> "Mix returning favourites with new songs."
                                            MixBalance.EXPLORE -> "Give songs outside your recent plays and playlists priority."
                                        })
                                    }
                                    GenerateMode.RECOMMENDATIONS -> RecommendationModeCard()
                                    GenerateMode.NEVER_HEARD -> HintText(
                                        "Fresh discoveries tailored to your taste, strictly excluding songs you've heard before across listening history, library, and likes.",
                                    )
                                }

                                Spacer(Modifier.height(20.dp))
                                if (mode == GenerateMode.RECOMMENDATIONS) {
                                    Text(
                                        "Track count: $RECOMMENDATION_TRACK_COUNT (fixed)",
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.Medium,
                                    )
                                } else {
                                    Text(
                                        "Track count: ${state.trackCount}",
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Slider(
                                        value = state.trackCount.toFloat(),
                                        onValueChange = { viewModel.setTrackCount(it.toInt()) },
                                        valueRange = 5f..35f,
                                        steps = 29,
                                        enabled = !state.isGenerating,
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                LiquidGlassButton(
                                    onClick = viewModel::generate,
                                    enabled = !state.isGenerating,
                                    shape = ExpressivePillShape,
                                    modifier = Modifier.fillMaxWidth().height(52.dp),
                                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (mode == GenerateMode.SIMILAR_TRACKS) "Build Song Radio" else "Create mix",
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            state.error?.let { error ->
                item(key = "error") {
                    Card(
                        shape = GeneratorCardShape,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(16.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                                Spacer(Modifier.width(10.dp))
                                Text(error, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                            }
                            LiquidGlassButton(
                                onClick = viewModel::dismissError,
                                shape = ExpressivePillShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) { Text("Dismiss") }
                        }
                    }
                }
            }
        }
    }
    }
    }
    }
}

@Composable
private fun GeneratorWelcomeCard(selectedMode: GenerateMode?) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = GeneratorOuterCardShape,
                borderWidth = 0.95.dp,
                accentTint = MaterialTheme.colorScheme.primary,
                alphaScale = 1.12f,
            ),
    ) {
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.23f),
                            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.12f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
        Row(
            Modifier.padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(SquircleShape(16.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(27.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    selectedMode?.label ?: "What do you want to hear?",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    selectedMode?.description ?: "Try My Mix for familiar artists or Fresh Picks for something new.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RecommendationModeCard() {
    Surface(
        shape = SquircleShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Explore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(22.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    "$RECOMMENDATION_TRACK_COUNT fresh picks",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    "Based on your listening and skips. Excluded songs stay out.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
                )
            }
        }
    }
}


private fun iconFor(mode: GenerateMode): ImageVector = when (mode) {
    GenerateMode.TOP -> Icons.Filled.ThumbUp
    GenerateMode.RECENT -> Icons.Filled.History
    GenerateMode.SIMILAR_TRACKS -> Icons.Filled.MusicNote
    GenerateMode.SIMILAR_ARTISTS -> Icons.Filled.People
    GenerateMode.TAG -> Icons.Filled.Sell
    GenerateMode.MIX -> Icons.Filled.Shuffle
    GenerateMode.RECOMMENDATIONS -> Icons.Filled.AutoAwesome
    GenerateMode.NEVER_HEARD -> Icons.Filled.Explore
    GenerateMode.LIBRARY -> Icons.Filled.LibraryMusic
}

/** Rotates through a few tonal container/content pairs so the mode list
 *  doesn't read as one flat column of identical badges — purely a visual
 *  rhythm device, no meaning attached to which mode gets which tone. */
@Composable
private fun badgeColorsFor(mode: ImageVector): Pair<Color, Color> {
    val palette = listOf(
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer,
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer,
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer,
    )
    val index = Math.floorMod(mode.name.hashCode(), palette.size)
    return palette[index]
}

@Composable
private fun HintText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PeriodOptions(period: String, onPeriodChange: (String) -> Unit) {
    Text("Time Period", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(8.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(GENERATE_PERIODS, key = { it.first }) { (value, label) ->
            LiquidGlassChip(
                selected = period == value,
                onClick = { onPeriodChange(value) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun TagOptions(tag: String, onTagChange: (String) -> Unit, onChipPick: (String) -> Unit) {
    Text("Genre or Tag", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = tag,
        onValueChange = onTagChange,
        placeholder = { Text("e.g. rock, lofi, jazz\u2026") },
        shape = SquircleShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(10.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(GENRE_QUICK_CHIPS, key = { it }) { chip ->
            LiquidGlassChip(
                selected = tag == chip,
                onClick = { onChipPick(chip) },
                label = { Text(chip) },
            )
        }
    }
}

@Composable
private fun SimilarTrackSeedOptions(state: GenerateUiState, viewModel: GenerateViewModel) {
    Text("Seed Track", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
    Text(
        "Pick any song; its accountless YouTube radio is blended with Last.fm similarity.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = state.seedTrackName,
            onValueChange = viewModel::setSeedTrackName,
            placeholder = { Text("Track name\u2026") },
            singleLine = true,
            shape = SquircleShape(16.dp),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        LiquidGlassButton(
            onClick = viewModel::searchSeedTrack,
            shape = ExpressivePillShape,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        ) { Text("Search") }
    }
    Spacer(Modifier.height(10.dp))
    Text("Seed Artist", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = state.seedArtistName,
        onValueChange = viewModel::setSeedArtistName,
        placeholder = { Text("Artist name\u2026") },
        singleLine = true,
        shape = SquircleShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(10.dp))
    LiquidGlassButton(
        onClick = viewModel::loadTopTracksForSeed,
        shape = ExpressivePillShape,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) { Text("Load My Top Tracks") }
    if (state.seedTrackResults.isNotEmpty()) {
        Column(Modifier.height(160.dp)) {
            LazyColumn {
                itemsIndexed(state.seedTrackResults, key = { index, t -> "${t.key}_$index" }) { _, t ->
                    TextButton(
                        onClick = { viewModel.pickSeedTrack(t) },
                        modifier = Modifier.fillMaxWidth().animateItem(),
                    ) {
                        Text("${t.name} \u2014 ${t.artist}", modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SimilarArtistSeedOptions(state: GenerateUiState, viewModel: GenerateViewModel) {
    Text("Seed Artist", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = state.seedArtistQuery,
            onValueChange = viewModel::setSeedArtistQuery,
            placeholder = { Text("Artist name\u2026") },
            singleLine = true,
            shape = SquircleShape(16.dp),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        LiquidGlassButton(
            onClick = viewModel::searchSeedArtist,
            shape = ExpressivePillShape,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        ) { Text("Search") }
    }
    Spacer(Modifier.height(10.dp))
    LiquidGlassButton(
        onClick = viewModel::loadTopArtistsForSeed,
        shape = ExpressivePillShape,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) { Text("Load My Top Artists") }
    if (state.seedArtistResults.isNotEmpty()) {
        Column(Modifier.height(160.dp)) {
            LazyColumn {
                itemsIndexed(state.seedArtistResults, key = { index, name -> "${name}_$index" }) { _, name ->
                    TextButton(
                        onClick = { viewModel.pickSeedArtist(name) },
                        modifier = Modifier.fillMaxWidth().animateItem(),
                    ) {
                        Text(name, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
