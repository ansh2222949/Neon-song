package com.neonsong.app.features.settings.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lyrics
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.neonsong.app.R
import com.neonsong.app.data.local.LyricsAnimation
import com.neonsong.app.data.local.LyricsProvider
import com.neonsong.app.data.local.LyricsTextStyle
import com.neonsong.app.data.local.LyricsUiVersion
import com.neonsong.app.features.lyrics.previewSpecimenStyle
import com.neonsong.app.features.lyrics.resolveLyricsTypography
import com.neonsong.app.ui.common.EdgeToEdgeDialogWindow
import com.neonsong.app.ui.common.LiquidGlassCard
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.settings.SettingsToggleCard
import com.neonsong.app.ui.theme.GlassActionButton
import androidx.compose.foundation.shape.CornerSize
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.LocalLiquidGlassOverlayBackdrop
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.LiquidGlassFilterChip
import com.neonsong.app.ui.theme.LiquidGlassIconButton
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSurface

@Composable
fun LyricsProviderDialog(
    current: LyricsProvider,
    onSelect: (LyricsProvider) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    com.neonsong.app.ui.common.NeonPopupCardDialog(
        onDismissRequest = onDismiss,
    ) {
        val rowShape = remember { SquircleShape(16.dp) }

        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_lyrics_provider),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.settings_lyrics_provider_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LiquidGlassIconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(36.dp),
                            shape = CircleShape,
                            contentDescription = "Close",
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 400.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (provider in LyricsProvider.entries) {
                            val selected = provider == current
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(
                                        shape = rowShape,
                                        borderWidth = if (selected) 1.25.dp else 0.75.dp,
                                        accentTint = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                        alphaScale = if (selected) 1.25f else 0.92f,
                                    )
                                    .clip(rowShape)
                                    .clickable {
                                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                        onSelect(provider)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.06f),
                                            )
                                            .border(
                                                1.5.dp,
                                                if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.35f),
                                                CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }

                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            provider.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            provider.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    GlassActionButton(
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth(),
                        shape = SquircleShape(16.dp),
                    ) {
                        Text(stringResource(R.string.common_done), fontWeight = FontWeight.Bold)
                    }
                }
    }
}

@Composable
fun LyricsAnimationSheet(
    wordByWord: Boolean,
    onWordByWordChange: (Boolean) -> Unit,
    reactiveBounce: Boolean = true,
    onReactiveBounceChange: (Boolean) -> Unit = {},
    version: LyricsUiVersion,
    onSelectVersion: (LyricsUiVersion) -> Unit,
    textStyle: LyricsTextStyle,
    onSelectTextStyle: (LyricsTextStyle) -> Unit,
    current: LyricsAnimation,
    onSelect: (LyricsAnimation) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current

    com.neonsong.app.ui.common.NeonPopupCardSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)),
                        modifier = Modifier.size(42.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Lyrics,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.settings_lyrics_animation),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Choose a reading style and typeface",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                LiquidGlassIconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp),
                    shape = CircleShape,
                    contentDescription = "Close",
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            SettingsToggleCard(
                icon = Icons.Filled.Lyrics,
                iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                title = "Word-by-word lyrics",
                subtitle = "Synced karaoke timing for supported tracks",
                checked = wordByWord,
                onCheckedChange = onWordByWordChange,
            )

            SettingsToggleCard(
                icon = Icons.Filled.Lyrics,
                iconContainer = MaterialTheme.colorScheme.primaryContainer,
                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                title = "Bouncing lyrics animation",
                subtitle = "Active lyrics gently bounce to playing music beats",
                checked = reactiveBounce,
                onCheckedChange = onReactiveBounceChange,
            )

            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LyricsUiVersion.entries.forEach { ver ->
                    val isVerSelected = ver == version
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SquircleShape(18.dp))
                            .selectable(selected = isVerSelected, role = Role.RadioButton) {
                                if (!isVerSelected) {
                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                    onSelectVersion(ver)
                                }
                            },
                        shape = SquircleShape(18.dp),
                        color = if (isVerSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f)
                        },
                        border = BorderStroke(
                            width = if (isVerSelected) 1.dp else 0.75.dp,
                            color = if (isVerSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.56f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            val verTypeProfile = remember(ver, textStyle) {
                                resolveLyricsTypography(ver, textStyle)
                            }
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        Brush.linearGradient(
                                            when (ver) {
                                                LyricsUiVersion.FOCUS_GLASS -> listOf(Color(0xFF28313D), Color(0xFF161B24))
                                                LyricsUiVersion.MODERN -> listOf(
                                                    Color(0xFF1A2236),
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
                                                )
                                                LyricsUiVersion.AURORA_PILL -> listOf(
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.32f),
                                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.30f),
                                                )
                                                LyricsUiVersion.EDITORIAL_STAGE -> listOf(
                                                    Color(0xFF10131C),
                                                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.36f),
                                                )
                                                LyricsUiVersion.CLASSIC -> listOf(
                                                    MaterialTheme.colorScheme.surfaceVariant,
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                                                )
                                            },
                                        ),
                                    )
                                    .border(
                                        0.75.dp,
                                        Color.White.copy(alpha = if (isVerSelected) 0.28f else 0.14f),
                                        RoundedCornerShape(12.dp),
                                    )
                                    .padding(horizontal = 5.dp, vertical = 5.dp),
                                contentAlignment = when (ver) {
                                    LyricsUiVersion.EDITORIAL_STAGE -> Alignment.Center
                                    else -> Alignment.CenterStart
                                },
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    horizontalAlignment = when (ver) {
                                        LyricsUiVersion.EDITORIAL_STAGE -> Alignment.CenterHorizontally
                                        else -> Alignment.Start
                                    },
                                ) {
                                    when (ver) {
                                        LyricsUiVersion.FOCUS_GLASS -> Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Box(Modifier.width(2.dp).height(17.dp).background(Color.White, CircleShape))
                                            Text("Aa", style = verTypeProfile.previewSpecimenStyle(14f), color = Color.White)
                                        }
                                        LyricsUiVersion.MODERN -> {
                                            Text(
                                                text = "Aa",
                                                style = verTypeProfile.previewSpecimenStyle(15f),
                                                color = Color.White,
                                            )
                                            Box(Modifier.width(20.dp).height(2.5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.38f)))
                                        }
                                        LyricsUiVersion.AURORA_PILL -> {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color.White.copy(alpha = 0.20f))
                                                    .border(0.6.dp, Color.White.copy(alpha = 0.44f), RoundedCornerShape(6.dp))
                                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    text = "Aa",
                                                    style = verTypeProfile.previewSpecimenStyle(14f),
                                                    color = Color.White,
                                                )
                                            }
                                            Box(Modifier.width(18.dp).height(2.5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.30f)))
                                        }
                                        LyricsUiVersion.EDITORIAL_STAGE -> {
                                            Text(
                                                text = "Aa",
                                                style = verTypeProfile.previewSpecimenStyle(15f),
                                                color = Color.White,
                                            )
                                            Box(Modifier.width(22.dp).height(2.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                                        }
                                        LyricsUiVersion.CLASSIC -> {
                                            Text(
                                                text = "Aa",
                                                style = verTypeProfile.previewSpecimenStyle(14.5f),
                                                color = Color.White.copy(alpha = 0.92f),
                                            )
                                            Box(Modifier.width(22.dp).height(2.5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.42f)))
                                        }
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = ver.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = ver.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isVerSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isVerSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    )
                                    .border(
                                        width = if (isVerSelected) 0.dp else 1.5.dp,
                                        color = if (isVerSelected) Color.Transparent else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                                        shape = CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isVerSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Text(
                text = "Typeface",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 0.8.sp,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp),
            )

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(LyricsTextStyle.entries, key = { it.id }) { styleOption ->
                    val isStyleSelected = styleOption == textStyle
                    val sampleProfile = remember(styleOption, version) {
                        resolveLyricsTypography(version, styleOption)
                    }
                    Surface(
                        modifier = Modifier
                            .clip(SquircleShape(16.dp))
                            .clickable {
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                onSelectTextStyle(styleOption)
                            },
                        shape = SquircleShape(16.dp),
                        color = if (isStyleSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f)
                        },
                        border = BorderStroke(
                            width = if (isStyleSelected) 1.4.dp else 0.75.dp,
                            color = if (isStyleSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.90f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                            },
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = "Aa",
                                style = sampleProfile.previewSpecimenStyle(18f),
                                color = if (isStyleSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                            Text(
                                text = styleOption.title,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isStyleSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isStyleSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Text(
                text = "ANIMATION STYLES",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 0.8.sp,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp),
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (anim in LyricsAnimation.entries) {
                    val isSelected = anim == current
                    val cardShape = remember { SquircleShape(18.dp) }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                shape = cardShape,
                                borderWidth = if (isSelected) 1.25.dp else 0.75.dp,
                                accentTint = if (isSelected) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                alphaScale = if (isSelected) 1.28f else 0.92f,
                            )
                            .clip(cardShape)
                            .clickable {
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                onSelect(anim)
                                if (version != LyricsUiVersion.CLASSIC) {
                                    onSelectVersion(LyricsUiVersion.CLASSIC)
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    )
                                    .border(
                                        1.5.dp,
                                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = anim.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = anim.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
