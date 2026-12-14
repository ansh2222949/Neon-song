package com.neonsong.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.neonsong.app.R
import com.neonsong.app.features.settings.SettingsFullNamePopup
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.GroupPosition
import com.neonsong.app.ui.common.NeonGlassSection
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.common.expressivePressScale
import com.neonsong.app.ui.common.groupPositionFor
import com.neonsong.app.ui.common.groupShape
import com.neonsong.app.ui.common.safeHorizontalContentPadding
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.LocalBottomChromePadding
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.NeonSpacing
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.util.LocalHapticManager

private val SettingsSearchBarShape = SquircleShape(22.dp)

/**
 * Minimalist, flat-plane profile header row on the root Settings screen.
 * Preserves full call-site signature compatibility while removing continuous tilt polling and badge clutter.
 */
@Composable
internal fun SettingsProfileHero(
    displayName: String,
    effectiveDp: String?,
    isYtConnected: Boolean,
    isLastFmConnected: Boolean,
    isSpotifyConnected: Boolean = false,
    downloadCount: Int,
    appVersion: String,
    @Suppress("UNUSED_PARAMETER") currentTrackTitle: String?,
    @Suppress("UNUSED_PARAMETER") currentTrackArtist: String?,
    @Suppress("UNUSED_PARAMETER") isPlaying: Boolean,
    onAvatarClick: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenDownloads: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenYouTube: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenLastFm: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenSpotify: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val hapticManager = LocalHapticManager.current
    val primary = MaterialTheme.colorScheme.primary
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }

    val statusSummary = remember(isYtConnected, isLastFmConnected, isSpotifyConnected, downloadCount, appVersion) {
        val active = buildList {
            if (isYtConnected) add("YouTube")
            if (isSpotifyConnected) add("Spotify")
            if (isLastFmConnected) add("Last.fm")
            if (downloadCount > 0) add("$downloadCount offline")
        }
        if (active.isEmpty()) "v$appVersion • Customize avatar" else active.joinToString(" • ")
    }

    NeonGlassSection(
        modifier = modifier,
        horizontalMargin = 0.dp,
        verticalPadding = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .expressivePressScale(interactionSource, targetScale = 0.985f)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(),
                    role = Role.Button,
                    onClickLabel = "Change settings photo",
                ) {
                    hapticManager.click()
                    onAvatarClick()
                }
                .heightIn(min = 72.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(52.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!effectiveDp.isNullOrBlank()) {
                        val cleanPath = effectiveDp.substringBefore('?')
                        val model = remember(effectiveDp) {
                            if (cleanPath.startsWith("http://") || cleanPath.startsWith("https://") || cleanPath.startsWith("content://")) {
                                effectiveDp
                            } else {
                                java.io.File(cleanPath)
                            }
                        }
                        AsyncImage(
                            model = remember(context, model, effectiveDp) {
                                coil.request.ImageRequest.Builder(context)
                                    .data(model)
                                    .memoryCacheKey(effectiveDp)
                                    .diskCacheKey(effectiveDp)
                                    .crossfade(true)
                                    .build()
                            },
                            contentDescription = "Profile picture",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            Icons.Filled.AccountCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(primary)
                        .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.PhotoCamera,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = statusSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Quiet minimalist search trigger pill shown directly on the root Settings screen. */
@Composable
internal fun SettingsSearchPromptBar(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isGlass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val hapticManager = LocalHapticManager.current
    val containerColor = if (isGlass) {
        if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.56f)
        else MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.84f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    Surface(
        onClick = {
            hapticManager.click()
            onClick()
        },
        shape = SettingsSearchBarShape,
        color = containerColor,
        border = if (isGlass) {
            BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f))
        } else {
            null
        },
        tonalElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.settings_search_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal val settingsShortcuts = listOf(
    "audio.equalizer" to "Equalizer",
    "appearance.player_face_style" to "Player layout",
    "appearance.reactive_lyrics_bounce" to "Bouncing lyrics",
    "audio.automix" to "Automix",
    "audio.neon_gateway" to "Gateway",
    "appearance.auto_hide_player_controls" to "Auto-hide bar",
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsQuickShortcutsRow(
    onShortcutClick: (SettingsEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isGlass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val hapticManager = LocalHapticManager.current
    val pillBg = if (isGlass) {
        if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.50f)
        else MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.80f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        settingsShortcuts.forEach { (id, label) ->
            val entry = remember(id) { SettingsSearchIndex.allEntries.firstOrNull { it.id == id } }
                ?: return@forEach
            var showFullNamePopup by remember(id) { mutableStateOf(false) }
            val interactionSource = remember { MutableInteractionSource() }
            Box {
                Surface(
                    shape = CircleShape,
                    color = pillBg,
                    border = if (isGlass) {
                        BorderStroke(0.65.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f))
                    } else null,
                    tonalElevation = 0.dp,
                    modifier = Modifier
                        .expressivePressScale(interactionSource)
                        .clip(CircleShape)
                        .combinedClickable(
                            interactionSource = interactionSource,
                            indication = ripple(),
                            role = Role.Button,
                            onClick = {
                                hapticManager.click()
                                onShortcutClick(entry)
                            },
                            onLongClick = {
                                hapticManager.click()
                                showFullNamePopup = true
                            },
                        ),
                ) {
                    Row(
                        modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(entry.icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                SettingsFullNamePopup(
                    visible = showFullNamePopup,
                    title = entry.title,
                    subtitle = entry.subtitle,
                    icon = entry.icon,
                    onDismiss = { showFullNamePopup = false },
                )
            }
        }
    }
}

// =========================================================================
// SEARCH & FUZZY MATCHING UI
// =========================================================================

private fun buildHighlightedText(
    text: String,
    ranges: List<IntRange>,
    highlightColor: Color,
): AnnotatedString {
    if (ranges.isEmpty() || text.isEmpty()) {
        return AnnotatedString(text)
    }
    return buildAnnotatedString {
        var lastIndex = 0
        for (range in ranges) {
            val start = range.first.coerceIn(0, text.length)
            val end = (range.last + 1).coerceIn(0, text.length)
            if (start > lastIndex) {
                append(text.substring(lastIndex, start))
            }
            if (end > start) {
                withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.Bold)) {
                    append(text.substring(start, end))
                }
                lastIndex = end
            }
        }
        if (lastIndex < text.length) {
            append(text.substring(lastIndex))
        }
    }
}

@Composable
internal fun SettingsSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val primary = MaterialTheme.colorScheme.primary
    val isGlass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val surfaceColor = if (isGlass) {
        if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
        else MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    Surface(
        shape = SettingsSearchBarShape,
        color = surfaceColor,
        border = BorderStroke(
            0.75.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isGlass) 0.34f else 0.22f),
        ),
        tonalElevation = 0.dp,
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            shape = SettingsSearchBarShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
            ),
            placeholder = {
                Text(
                    stringResource(R.string.settings_search_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            },
            leadingIcon = {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = null,
                    tint = primary,
                )
            },
            trailingIcon = {
                AnimatedVisibility(
                    visible = query.isNotEmpty(),
                    enter = fadeIn(tween(150)) + scaleIn(
                        initialScale = 0.78f,
                        animationSpec = ExpressiveMotion.appleTactileSpring(),
                    ),
                    exit = fadeOut(tween(110)) + scaleOut(
                        targetScale = 0.78f,
                        animationSpec = tween(110),
                    ),
                ) {
                    IconButton(onClick = onClear) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.settings_search_clear),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontFeatureSettings = "tnum",
            ),
        )
    }
}

@Composable
internal fun SettingsSearchResultsList(
    query: String,
    results: List<MatchResult>,
    onResultClick: (SettingsEntry) -> Unit,
    topPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val bottomPadding = LocalBottomChromePadding.current
    LazyColumn(
        contentPadding = PaddingValues(
            start = NeonSpacing.ScreenHorizontal,
            end = NeonSpacing.ScreenHorizontal,
            top = topPadding + 8.dp,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
        modifier = modifier
            .fillMaxSize()
            .safeHorizontalContentPadding(),
    ) {
        if (results.isEmpty()) {
            item(key = "search_empty", contentType = "search_empty") {
                SettingsSearchEmptyState(query = query)
            }
        } else {
            item(key = "search_header", contentType = "search_header") {
                Text(
                    text = "${results.size} setting${if (results.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 6.dp, end = 6.dp, bottom = 10.dp),
                )
            }
            itemsIndexed(
                items = results,
                key = { _, r -> r.entry.id },
                contentType = { _, _ -> "search_result" },
            ) { index, result ->
                val position = groupPositionFor(index, results.size)
                SearchResultRow(
                    result = result,
                    position = position,
                    onClick = { onResultClick(result.entry) },
                    modifier = Modifier.animateItem(
                        fadeInSpec = tween(180),
                        fadeOutSpec = tween(140),
                        placementSpec = ExpressiveMotion.appleFluidSpring(),
                    ),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchResultRow(
    result: MatchResult,
    position: GroupPosition,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val highlightColor = MaterialTheme.colorScheme.primary
    val hapticManager = LocalHapticManager.current
    val isGlass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val interactionSource = remember { MutableInteractionSource() }
    var showFullNamePopup by remember { mutableStateOf(false) }
    val shape = remember(position) {
        groupShape(
            position = position,
            outerRadius = NeonSpacing.SectionRadius,
            innerRadius = 0.dp,
        )
    }
    val rowBg = if (!isGlass) {
        MaterialTheme.colorScheme.surfaceContainer
    } else if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.56f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.84f)
    }

    val annotatedTitle = remember(result.entry.title, result.titleMatchedRanges, highlightColor) {
        buildHighlightedText(result.entry.title, result.titleMatchedRanges, highlightColor)
    }
    val annotatedSubtitle = remember(result.entry.subtitle, result.subtitleMatchedRanges, highlightColor) {
        buildHighlightedText(result.entry.subtitle, result.subtitleMatchedRanges, highlightColor)
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Surface(
            shape = shape,
            color = rowBg,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = ripple(),
                    onClick = {
                        hapticManager.click()
                        onClick()
                    },
                    onLongClick = {
                        hapticManager.click()
                        showFullNamePopup = true
                    },
                ),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GroupIconBadge(
                        icon = result.entry.icon,
                        container = result.entry.iconContainer(),
                        tint = result.entry.iconTint(),
                        size = 34.dp,
                        iconSize = 18.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "${result.entry.parentTab.title} / ${result.entry.section}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = annotatedTitle,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (result.entry.subtitle.isNotBlank()) {
                            Text(
                                text = annotatedSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (position == GroupPosition.TOP || position == GroupPosition.MIDDLE) {
                    SettingsHairlineDivider(startIndent = 62.dp, endIndent = 16.dp)
                }
            }
        }
        SettingsFullNamePopup(
            visible = showFullNamePopup,
            title = result.entry.title,
            subtitle = result.entry.subtitle,
            value = "${result.entry.parentTab.title} / ${result.entry.section}",
            icon = result.entry.icon,
            iconContainer = result.entry.iconContainer(),
            iconTint = result.entry.iconTint(),
            onDismiss = { showFullNamePopup = false },
        )
    }
}

@Composable
private fun SettingsSearchEmptyState(query: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.size(64.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.SearchOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Text(
                text = stringResource(R.string.settings_search_no_results, query),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.settings_search_no_results_sub),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
