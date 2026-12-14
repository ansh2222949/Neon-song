package com.neonsong.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.generate.GenerateRepository
import com.neonsong.app.data.local.db.RecommendationExclusionEntity
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.GroupPosition
import com.neonsong.app.ui.common.NeonGlassSection
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.groupPositionFor
import com.neonsong.app.ui.common.groupShape
import com.neonsong.app.ui.theme.GlassTonalActionButton as FilledTonalButton
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.NeonSpacing
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

private val ExcludedDateFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
}

@HiltViewModel
class ExcludedSongsViewModel @Inject constructor(
    private val generateRepository: GenerateRepository,
) : ViewModel() {
    val exclusions = generateRepository.observeRecommendationExclusions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun allowAgain(trackKey: String) {
        viewModelScope.launch {
            generateRepository.removeRecommendationExclusion(trackKey)
        }
    }
}

/**
 * Minimalist Excluded Songs screen using virtualized unified hairline cards.
 */
@Composable
fun ExcludedSongsScreen(
    onBack: () -> Unit,
    viewModel: ExcludedSongsViewModel = hiltViewModel(),
) {
    val exclusions by viewModel.exclusions.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    SettingsGlassScaffold(
        title = "Excluded Songs",
        subtitle = "${exclusions.size} hidden from recommendations",
        onBack = onBack,
        listState = listState,
    ) { contentPadding, _ ->
        if (exclusions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .adaptiveContentWidth(maxWidth = 780.dp)
                    .padding(contentPadding)
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                NeonGlassSection(horizontalMargin = 0.dp, verticalPadding = 28.dp) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(64.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.Block,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                        }
                        Text(
                            text = "No Excluded Songs",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Tracks hidden from recommendations will appear here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .adaptiveContentWidth(maxWidth = 780.dp),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                item(key = "excluded_songs_header", contentType = "section_header") {
                    Text(
                        text = "Excluded Tracks",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp),
                    )
                }

                itemsIndexed(
                    items = exclusions,
                    key = { _, item -> item.trackKey },
                    contentType = { _, _ -> "excluded_song" },
                ) { index, exclusion ->
                    ExcludedSongRow(
                        exclusion = exclusion,
                        position = groupPositionFor(index, exclusions.size),
                        onAllowAgain = { viewModel.allowAgain(exclusion.trackKey) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ExcludedSongRow(
    exclusion: RecommendationExclusionEntity,
    position: GroupPosition,
    onAllowAgain: () -> Unit,
) {
    val isGlass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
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

    val legacyParts = remember(exclusion.trackKey) { exclusion.trackKey.split('|', limit = 2) }
    val title = remember(exclusion.trackName, legacyParts) {
        exclusion.trackName.ifBlank { legacyParts.firstOrNull().orEmpty().legacyDisplayName("Unknown song") }
    }
    val artist = remember(exclusion.artistName, legacyParts) {
        exclusion.artistName.ifBlank { legacyParts.getOrNull(1).orEmpty().legacyDisplayName("Unknown artist") }
    }
    val date = remember(exclusion.excludedAtMillis) {
        ExcludedDateFormatter.get()?.format(Date(exclusion.excludedAtMillis)).orEmpty()
    }

    Surface(
        shape = shape,
        color = rowBg,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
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
                    icon = Icons.Filled.Block,
                    container = MaterialTheme.colorScheme.errorContainer,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    size = 34.dp,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$artist • $date",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                FilledTonalButton(
                    onClick = onAllowAgain,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "Restore",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (position == GroupPosition.TOP || position == GroupPosition.MIDDLE) {
                SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
            }
        }
    }
}

private fun String.legacyDisplayName(fallback: String): String =
    trim().takeIf(String::isNotEmpty)
        ?.replaceFirstChar { if (it.isLowerCase()) it.uppercaseChar() else it }
        ?: fallback
