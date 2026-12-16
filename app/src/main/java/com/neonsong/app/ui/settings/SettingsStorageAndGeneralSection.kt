package com.neonsong.app.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.Whatshot
import com.neonsong.app.ui.common.GlassAlertDialog as AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.neonsong.app.R
import com.neonsong.app.core.designsystem.components.settingHighlightGlow
import com.neonsong.app.data.local.AccentMode
import com.neonsong.app.data.local.AppLanguage
import com.neonsong.app.data.local.CanvasStyle
import com.neonsong.app.data.local.HomeSection
import com.neonsong.app.data.local.LyricsUiVersion
import com.neonsong.app.data.local.PlayerFaceStyle
import com.neonsong.app.data.local.nativeDisplayName
import com.neonsong.app.features.settings.about.AboutCard
import com.neonsong.app.features.settings.appearance.AccentPresetGrid
import com.neonsong.app.features.settings.appearance.AppearanceContent
import com.neonsong.app.features.settings.appearance.ColorWheelSheet
import com.neonsong.app.features.settings.library.LyricsAnimationSheet
import com.neonsong.app.features.settings.library.LyricsProviderDialog
import com.neonsong.app.ui.common.ConnectedButtonGroup
import com.neonsong.app.ui.common.ConnectedButtonItem
import com.neonsong.app.ui.common.ExpressiveGroup
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.GroupPosition
import com.neonsong.app.ui.common.LocalInSettingsGroup
import com.neonsong.app.ui.common.NeonBrand
import com.neonsong.app.ui.common.NeonGlassSection
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.common.expressivePressScale
import com.neonsong.app.ui.common.groupShape
import com.neonsong.app.ui.common.revealOnFirstVisible
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ripple
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import com.neonsong.app.features.settings.SettingsFullNamePopup
import com.neonsong.app.features.settings.SettingsBrandBadge
import com.neonsong.app.features.settings.SettingsBrandLogo
import com.neonsong.app.ui.theme.LocalLiquidGlass
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.player.LyricsOffsetDialog
import com.neonsong.app.ui.player.LyricsSizeDialog
import com.neonsong.app.ui.theme.bounceClick
import com.neonsong.app.ui.theme.GlassActionButton as Button
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.common.ArtworkPaletteCache
import com.neonsong.app.util.LocalHapticManager
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.LazyListScope

// Bridge extension so GroupPosition cleanly maps to core components
internal fun GroupPosition.toCore(): com.neonsong.app.core.designsystem.components.GroupPosition =
    com.neonsong.app.core.designsystem.components.GroupPosition.valueOf(this.name)

internal val SettingsHeroShape = SquircleShape(28.dp)
internal val SettingsBentoTileShape = SquircleShape(22.dp)

internal fun LazyListScope.settingsAppearanceItems(
    viewModel: SettingsViewModel,
    theme: com.neonsong.app.data.repository.ThemeUiState?,
    misc: com.neonsong.app.data.local.MiscSettings,
    highlightedSettingId: String?,
    onOpenHomeSections: () -> Unit,
    onPickAppLogo: () -> Unit,
    onPickSettingsPhoto: () -> Unit,
    onOpenPlayerFaceStyleSheet: () -> Unit,
    onOpenLyricsAnimationSheet: () -> Unit,
    onOpenLyricsProviderDialog: () -> Unit,
    onOpenLyricsOffsetDialog: () -> Unit,
    onOpenLyricsSizeDialog: () -> Unit,
) {
    item(key = "appearance_modes_section", contentType = "settings_section") {
        AppearanceContent(
            themeUiState = theme,
            miscSettings = misc,
            highlightedSettingId = highlightedSettingId,
            onSelectThemeMode = { mode -> viewModel.setThemeMode(mode) },
            onSelectPageBackgroundStyle = viewModel::setPageBackgroundStyle,
            onSetAmoled = viewModel::setAmoled,
            onSetFullDarkAmoled = viewModel::setFullDarkAmoled,
            onSetLiquidGlass = viewModel::setLiquidGlass,
            onSetCornerScale = viewModel::setCornerScale,
            onSetDynamicColor = { enabled ->
                viewModel.setAccentMode(if (enabled) AccentMode.DYNAMIC else AccentMode.MANUAL)
            },
            onSetDynamicNowPlaying = viewModel::setDynamicNowPlaying,
            onSetUseCustomFont = viewModel::setUseCustomFont,
            onOpenHomeSections = onOpenHomeSections,
            onPickSettingsPhoto = onPickSettingsPhoto,
            onRemoveSettingsPhoto = { viewModel.setSettingsPhoto(null) },
        )
    }
    item(key = "appearance_accent_section", contentType = "accent_grid") {
        SettingsGlassSection(title = stringResource(R.string.settings_section_accent)) {
            AccentPresetGrid(
                currentMode = theme?.mode ?: AccentMode.MANUAL,
                selectedHex = theme?.accentColorHex,
                onPickPreset = { hex -> viewModel.setManualAccent(Color(android.graphics.Color.parseColor(hex))) },
                onPickMono = { viewModel.setAccentMode(AccentMode.MONOCHROME) },
                onPickCustom = viewModel::openColorWheel,
            )
        }
    }
    item(key = "appearance_brand_icon_section", contentType = "icon_selector") {
        SettingsGlassSection(title = "App Icon", edgeToEdge = true) {
            LauncherIconPicker(viewModel::showToast)
            SettingsHairlineDivider(startIndent = 16.dp, endIndent = 16.dp)
            Text(
                androidx.compose.ui.res.stringResource(R.string.in_app_logo),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 18.dp, top = 16.dp, bottom = 4.dp),
            )
            AppIconShowcaseSelector(
                selectedIconRes = if (NeonBrand.isPhoto(misc.appIconKey) && NeonBrand.photo != null) {
                    null
                } else NeonBrand.resForKey(misc.appIconKey),
                onSelectIcon = viewModel::setAppIcon,
            )
            SettingsHairlineDivider(startIndent = 68.dp, endIndent = 16.dp)
            PhotoLogoRow(misc.appIconKey, onPickAppLogo, viewModel::showToast)
        }
    }
    item(key = "appearance_player_section", contentType = "settings_group") {
        SettingsGlassSection(title = "Player & Controls", edgeToEdge = true) {
            SettingsGroup(rowCount = 6) { index, position ->
                when (index) {
                    0 -> SettingsActionCard(
                        icon = Icons.Filled.Dashboard,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = "Player layout style",
                        subtitle = misc.playerFaceStyle.subtitle,
                        trailingValue = misc.playerFaceStyle.title,
                        onClick = onOpenPlayerFaceStyleSheet,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.player_face_style"),
                    )
                    1 -> SettingsToggleCard(
                        icon = if (misc.autoHidePlayerControlsEnabled) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "Auto-hide top & status bar",
                        subtitle = if (misc.autoHidePlayerControlsEnabled) {
                            "Top & status bar fade after 4s • 2x tap hides dock • 3x tap hides all"
                        } else {
                            "2x tap hides dock • 3x tap hides full controls"
                        },
                        checked = misc.autoHidePlayerControlsEnabled,
                        onCheckedChange = viewModel::setAutoHidePlayerControlsEnabled,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.auto_hide_player_controls"),
                    )
                    2 -> SettingsToggleCard(
                        icon = Icons.Filled.PlayCircle,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "Button Now Playing",
                        subtitle = if (misc.buttonNowPlayingEnabled) "Compact floating controls" else "Standard mini player bar",
                        checked = misc.buttonNowPlayingEnabled,
                        onCheckedChange = viewModel::setButtonNowPlayingEnabled,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.button_now_playing"),
                    )
                    3 -> SettingsToggleCard(
                        icon = Icons.Filled.Waves,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.settings_wavy_seekbar),
                        subtitle = if (misc.wavySeekbarEnabled) stringResource(R.string.settings_wavy_seekbar_on) else stringResource(R.string.settings_wavy_seekbar_off),
                        checked = misc.wavySeekbarEnabled,
                        onCheckedChange = viewModel::setWavySeekbarEnabled,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.wavy_seekbar"),
                    )
                    4 -> SettingsToggleCard(
                        icon = Icons.Filled.RestartAlt,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.settings_rotating_background),
                        subtitle = if (misc.rotatingBackgroundEnabled) stringResource(R.string.settings_rotating_background_on) else stringResource(R.string.settings_rotating_background_off),
                        checked = misc.rotatingBackgroundEnabled,
                        onCheckedChange = viewModel::setRotatingBackgroundEnabled,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.rotating_background"),
                    )
                    else -> SettingsToggleCard(
                        icon = Icons.Filled.SmartDisplay,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = "General YouTube Watch",
                        subtitle = if (misc.generalYouTubeVideosEnabled) "Show Watch tab & video search" else "Music-only feed & search",
                        checked = misc.generalYouTubeVideosEnabled,
                        onCheckedChange = viewModel::setGeneralYouTubeVideosEnabled,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.general_youtube_videos"),
                    )
                }
            }
        }
    }
    item(key = "appearance_lyrics_section", contentType = "settings_group") {
        SettingsGlassSection(title = "Lyrics Studio", edgeToEdge = true) {
            SettingsGroup(rowCount = 6) { index, position ->
                when (index) {
                    0 -> SettingsActionCard(
                        icon = Icons.Filled.Lyrics,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.settings_lyrics_animation),
                        subtitle = if (misc.lyricsUiVersion == LyricsUiVersion.CLASSIC) {
                            misc.lyricsAnimation.title
                        } else {
                            misc.lyricsUiVersion.title
                        },
                        trailingValue = if (misc.lyricsTextStyle != com.neonsong.app.data.local.LyricsTextStyle.MATCH_DESIGN) {
                            misc.lyricsTextStyle.title
                        } else null,
                        onClick = onOpenLyricsAnimationSheet,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.lyrics_animation"),
                    )
                    1 -> SettingsToggleCard(
                        icon = Icons.Filled.AutoAwesome,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = "Bouncing lyrics",
                        subtitle = if (misc.reactiveLyricsBounceEnabled) {
                            "Active line pulses smoothly to playing song"
                        } else {
                            "Calm static scale on active line"
                        },
                        checked = misc.reactiveLyricsBounceEnabled,
                        onCheckedChange = viewModel::setReactiveLyricsBounceEnabled,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.reactive_lyrics_bounce"),
                    )
                    2 -> SettingsActionCard(
                        icon = Icons.Filled.Lyrics,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.settings_lyrics_provider),
                        subtitle = misc.lyricsProvider.subtitle,
                        trailingValue = misc.lyricsProvider.title,
                        onClick = onOpenLyricsProviderDialog,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.lyrics_provider"),
                    )
                    3 -> SettingsActionCard(
                        icon = Icons.Filled.Timer,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "Lyrics sync offset",
                        subtitle = if (misc.lyricsOffsetMs == 0L) "Follows audio clock" else "Manual timing offset",
                        trailingValue = if (misc.lyricsOffsetMs == 0L) "Off" else "${if (misc.lyricsOffsetMs > 0) "+" else ""}${misc.lyricsOffsetMs} ms",
                        onClick = onOpenLyricsOffsetDialog,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.lyrics_offset"),
                    )
                    4 -> SettingsActionCard(
                        icon = Icons.Filled.FormatSize,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = "Lyrics text size",
                        subtitle = when {
                            misc.lyricsFontScale < 0.85f -> "Compact"
                            misc.lyricsFontScale in 0.85f..1.15f -> "Standard"
                            else -> "Large"
                        },
                        trailingValue = "${(misc.lyricsFontScale * 100).roundToInt()}%",
                        onClick = onOpenLyricsSizeDialog,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.lyrics_size"),
                    )
                    else -> SettingsToggleCard(
                        icon = Icons.Filled.Lyrics,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = "Inline lyrics in player",
                        subtitle = if (misc.inlinePlayerLyricsEnabled) "Live line inside player view" else "Full lyrics tab only",
                        checked = misc.inlinePlayerLyricsEnabled,
                        onCheckedChange = viewModel::setInlinePlayerLyricsEnabled,
                        position = position,
                        isHighlighted = (highlightedSettingId == "appearance.inline_player_lyrics"),
                    )
                }
            }
        }
    }
    item(key = "appearance_canvas_section", contentType = "settings_group") {
        SettingsGlassSection(
            title = stringResource(R.string.settings_canvas_enabled),
            edgeToEdge = true,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleCard(
                    icon = Icons.Filled.SmartDisplay,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = stringResource(R.string.settings_canvas_enabled),
                    subtitle = stringResource(R.string.settings_canvas_enabled_sub),
                    checked = misc.canvasEnabled,
                    onCheckedChange = viewModel::setCanvasEnabled,
                    position = if (misc.canvasEnabled) GroupPosition.TOP else GroupPosition.SINGLE,
                    isHighlighted = (highlightedSettingId == "appearance.canvas_enabled"),
                )
                AnimatedVisibility(
                    visible = misc.canvasEnabled,
                    enter = fadeIn(tween(220)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                    exit = fadeOut(tween(180)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        CanvasStyleSelectorCard(
                            currentStyle = misc.canvasStyle,
                            onSelectStyle = viewModel::setCanvasStyle,
                            position = GroupPosition.MIDDLE,
                            isHighlighted = (highlightedSettingId == "appearance.canvas_style"),
                        )
                        SettingsToggleCard(
                            icon = Icons.Filled.Visibility,
                            iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                            title = stringResource(R.string.settings_canvas_full_bleed),
                            subtitle = stringResource(R.string.settings_canvas_full_bleed_sub),
                            checked = misc.canvasFullBleed,
                            onCheckedChange = viewModel::setCanvasFullBleed,
                            position = GroupPosition.MIDDLE,
                            isHighlighted = (highlightedSettingId == "appearance.canvas_full_bleed"),
                        )
                        SettingsToggleCard(
                            icon = Icons.Filled.CloudDownload,
                            iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                            title = stringResource(R.string.settings_canvas_cellular),
                            subtitle = stringResource(R.string.settings_canvas_cellular_sub),
                            checked = misc.canvasOverCellular,
                            onCheckedChange = viewModel::setCanvasOverCellular,
                            position = GroupPosition.BOTTOM,
                            isHighlighted = (highlightedSettingId == "appearance.canvas_cellular"),
                        )
                    }
                }
            }
        }
    }
}

internal fun LazyListScope.settingsLibraryItems(
    viewModel: SettingsViewModel,
    misc: com.neonsong.app.data.local.MiscSettings,
    state: SettingsScreenState,
    isSpotifyConnected: Boolean,
    highlightedSettingId: String?,
    onOpenHomeSections: () -> Unit,
    onOpenExcludedSongs: () -> Unit,
    onOpenSpotifySheet: () -> Unit,
    onOpenYouTubeImport: () -> Unit,
    onOpenExternalImport: () -> Unit,
    onLaunchCsvPicker: () -> Unit,
    onOpenModules: () -> Unit,
) {
    item(key = "library_home_section", contentType = "settings_group") {
        SettingsGlassSection(title = "Home & Filters", edgeToEdge = true) {
            SettingsGroup(rowCount = 2) { index, position ->
                when (index) {
                    0 -> SettingsActionCard(
                        icon = Icons.Filled.Dashboard,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.settings_home_sections),
                        subtitle = run {
                            val total = HomeSection.entries.size
                            val visible = total - misc.hiddenHomeSections.size
                            stringResource(R.string.home_sections_visible, visible, total)
                        },
                        onClick = onOpenHomeSections,
                        position = position,
                        isHighlighted = (highlightedSettingId == "library.home_sections"),
                    )
                    else -> SettingsActionCard(
                        icon = Icons.Filled.RestartAlt,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.settings_excluded_songs),
                        subtitle = "Songs hidden from recommendations",
                        trailingValue = "${state.recommendationExclusionCount}",
                        onClick = onOpenExcludedSongs,
                        position = position,
                        isHighlighted = (highlightedSettingId == "library.excluded_songs"),
                    )
                }
            }
        }
    }
    item(key = "library_imports_section", contentType = "settings_group") {
        SettingsGlassSection(title = stringResource(R.string.settings_section_imports), edgeToEdge = true) {
            SettingsGroup(rowCount = 4) { index, position ->
                when (index) {
                    0 -> SettingsActionCard(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        iconContainer = Color(0xFF1DB954).copy(alpha = 0.16f),
                        iconTint = Color(0xFF1DB954),
                        iconContent = { SettingsBrandBadge(SettingsBrandLogo.SPOTIFY) },
                        title = "Spotify Library Sync",
                        subtitle = if (isSpotifyConnected) "Sync Liked Songs & playlists" else "Connect account via PKCE",
                        trailingValue = if (isSpotifyConnected) "Connected" else null,
                        onClick = onOpenSpotifySheet,
                        position = position,
                        isHighlighted = (highlightedSettingId == "library.spotify_import"),
                    )
                    1 -> SettingsActionCard(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        iconContent = { SettingsBrandBadge(SettingsBrandLogo.YOUTUBE_MUSIC) },
                        title = "Import from YouTube Music",
                        subtitle = "Search, browse, or paste playlist links",
                        onClick = onOpenYouTubeImport,
                        position = position,
                        isHighlighted = (highlightedSettingId == "library.import_yt"),
                    )
                    2 -> SettingsActionCard(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "Import from Spotify / Apple Music",
                        subtitle = "Paste a public playlist link",
                        onClick = onOpenExternalImport,
                        position = position,
                        isHighlighted = (highlightedSettingId == "library.import_external"),
                    )
                    else -> SettingsActionCard(
                        icon = Icons.Filled.FileDownload,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = stringResource(R.string.settings_import_file),
                        subtitle = stringResource(R.string.settings_import_file_sub),
                        onClick = onLaunchCsvPicker,
                        position = position,
                        isHighlighted = (highlightedSettingId == "library.import_file"),
                    )
                }
            }
        }
    }
    item(key = "library_modules_section", contentType = "settings_group") {
        SettingsGlassSection(title = "Provider Modules", edgeToEdge = true) {
            SettingsGroup(rowCount = 2) { index, position ->
                when (index) {
                    0 -> SettingsActionCard(
                        icon = Icons.Filled.Extension,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = "Manage Modules",
                        subtitle = "Install or configure providers",
                        onClick = onOpenModules,
                        position = position,
                        isHighlighted = highlightedSettingId == "library.modules",
                    )
                    else -> SettingsToggleCard(
                        icon = Icons.Filled.Bolt,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = "Prefer Provider Modules",
                        subtitle = if (misc.preferProviderModules) "Use installed modules first" else "Standard resolution order",
                        checked = misc.preferProviderModules,
                        onCheckedChange = viewModel::setPreferProviderModules,
                        position = position,
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.settingsHomeSectionsItems(
    viewModel: SettingsViewModel,
    misc: com.neonsong.app.data.local.MiscSettings,
) {
    item(key = "home_sections_toggles", contentType = "settings_group") {
        val totalSections = HomeSection.entries.size
        val visibleCount = totalSections - misc.hiddenHomeSections.size
        SettingsGlassSection(
            title = "Home Feed Sections ($visibleCount / $totalSections)",
            trailingBadge = {
                TextButton(onClick = viewModel::showAllHomeSections) {
                    Text("Show all", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
            },
            edgeToEdge = true,
        ) {
            SettingsGroup(rowCount = HomeSection.entries.size) { index, position ->
                val section = HomeSection.entries[index]
                val isHidden = section.id in misc.hiddenHomeSections
                val sectionIcon = when (section) {
                    HomeSection.HERO -> Icons.Filled.Home
                    HomeSection.QUICK_TILES -> Icons.Filled.Dashboard
                    HomeSection.TASTE_STRIP -> Icons.Filled.Sell
                    HomeSection.QUICK_PICKS -> Icons.Filled.Bolt
                    HomeSection.BECAUSE_YOU_LISTEN_TO -> Icons.Filled.History
                    HomeSection.FRESH_FINDS -> Icons.Filled.Whatshot
                    HomeSection.JUMP_BACK_IN -> Icons.Filled.Replay
                    HomeSection.MIXES -> Icons.Filled.Shuffle
                    HomeSection.SPOTLIGHT -> Icons.Filled.Star
                    HomeSection.TOP_ARTISTS -> Icons.Filled.Group
                    HomeSection.HEAVY_ROTATION -> Icons.Filled.Favorite
                    HomeSection.ALBUMS -> Icons.Filled.Album
                    HomeSection.CHARTS -> Icons.AutoMirrored.Filled.TrendingUp
                    HomeSection.NEW_RELEASES -> Icons.Filled.NewReleases
                    HomeSection.FRIENDS -> Icons.Filled.Group
                }
                SettingsToggleCard(
                    icon = sectionIcon,
                    iconContainer = if (!isHidden) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                    iconTint = if (!isHidden) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    title = stringResource(section.titleRes),
                    subtitle = stringResource(section.subtitleRes),
                    checked = !isHidden,
                    onCheckedChange = { isVisible ->
                        viewModel.setHomeSectionVisible(section.id, isVisible)
                    },
                    position = position,
                )
            }
        }
    }
    item(key = "home_yt_shelves", contentType = "shelves_editor") {
        SettingsGlassSection(title = "YouTube Music Shelves") {
            YouTubeMusicShelvesEditor(
                order = misc.ytMusicSectionsOrder,
                hidden = misc.ytMusicHiddenSections,
                onSave = viewModel::saveYtMusicSections,
                onReset = viewModel::resetYtMusicSections,
            )
        }
    }
}

internal fun LazyListScope.settingsDataBackupItems(
    viewModel: SettingsViewModel,
    exclusionCount: Int,
    highlightedSettingId: String?,
    onLaunchBackup: () -> Unit,
    onLaunchRestore: () -> Unit,
) {
    item(key = "storage_breakdown_section", contentType = "storage_card") {
        SettingsStorageSection(
            viewModel = viewModel,
            exclusionCount = exclusionCount,
        )
    }
    item(key = "backup_restore_section", contentType = "settings_group") {
        SettingsGlassSection(title = stringResource(R.string.settings_section_backup), edgeToEdge = true) {
            SettingsGroup(rowCount = 2) { index, position ->
                when (index) {
                    0 -> SettingsActionCard(
                        icon = Icons.Filled.Backup,
                        iconContainer = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        title = stringResource(R.string.settings_backup),
                        subtitle = stringResource(R.string.settings_backup_sub),
                        onClick = onLaunchBackup,
                        position = position,
                        isHighlighted = (highlightedSettingId == "backup.create"),
                    )
                    else -> SettingsActionCard(
                        icon = Icons.Filled.CloudDownload,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = stringResource(R.string.settings_restore),
                        subtitle = stringResource(R.string.settings_restore_sub),
                        onClick = onLaunchRestore,
                        position = position,
                        isHighlighted = (highlightedSettingId == "backup.restore"),
                    )
                }
            }
        }
    }
    item(key = "backup_danger_section", contentType = "settings_group") {
        SettingsGlassSection(title = stringResource(R.string.settings_section_data), edgeToEdge = true) {
            SettingsActionCard(
                icon = Icons.Filled.Delete,
                iconContainer = MaterialTheme.colorScheme.errorContainer,
                iconTint = MaterialTheme.colorScheme.onErrorContainer,
                title = stringResource(R.string.settings_clear_all),
                subtitle = stringResource(R.string.settings_clear_all_sub),
                danger = true,
                onClick = viewModel::requestClearAllData,
                position = GroupPosition.SINGLE,
                isHighlighted = (highlightedSettingId == "backup.clear_all"),
            )
        }
    }
}

internal fun LazyListScope.settingsAboutItems(
    viewModel: SettingsViewModel,
    currentLanguage: AppLanguage,
    highlightedSettingId: String?,
    context: android.content.Context,
    onOpenLanguageDialog: () -> Unit,
    onOpenUpdateUrlDialog: () -> Unit,
) {
    item(key = "about_card_section", contentType = "about_card") {
        val updateInfo by viewModel.updateInfo.collectAsStateWithLifecycle()
        AboutCard(
            versionName = appVersionName(context),
            updateInfo = updateInfo,
            onCheckForUpdates = viewModel::checkForUpdates,
            onDownloadAndInstall = { viewModel.downloadAndInstallUpdate(context) },
            onOpenReleaseUrl = { viewModel.openUpdate(context) },
            onConfigureSource = onOpenUpdateUrlDialog,
        )
    }
    item(key = "about_language_section", contentType = "settings_group") {
        SettingsGlassSection(title = stringResource(R.string.settings_section_language), edgeToEdge = true) {
            SettingsActionCard(
                icon = Icons.Filled.Language,
                iconContainer = MaterialTheme.colorScheme.primaryContainer,
                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                title = stringResource(R.string.settings_language_title),
                subtitle = "",
                trailingValue = currentLanguage.nativeDisplayName(),
                onClick = onOpenLanguageDialog,
                position = GroupPosition.SINGLE,
                isHighlighted = (highlightedSettingId == "about.language"),
            )
        }
    }
    item(key = "about_diagnostics_section", contentType = "settings_group") {
        SettingsGlassSection(title = stringResource(R.string.settings_diagnostics), edgeToEdge = true) {
            SettingsActionCard(
                icon = Icons.Filled.Code,
                iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                title = stringResource(R.string.settings_diagnostics),
                subtitle = stringResource(R.string.settings_diagnostics_sub),
                onClick = { viewModel.exportDiagnostics() },
                position = GroupPosition.SINGLE,
                isHighlighted = (highlightedSettingId == "about.diagnostics"),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsGeneralDialogsAndSheets(
    viewModel: SettingsViewModel,
    state: SettingsScreenState,
    misc: com.neonsong.app.data.local.MiscSettings,
    currentLanguage: AppLanguage,
    onBack: () -> Unit,
    onLoggedOut: () -> Unit,
    showUpdateUrlDialog: Boolean,
    onDismissUpdateUrlDialog: () -> Unit,
    showLanguageDialog: Boolean,
    onDismissLanguageDialog: () -> Unit,
    showPlayerFaceStyleSheet: Boolean,
    onDismissPlayerFaceStyleSheet: () -> Unit,
    showLyricsAnimationSheet: Boolean,
    onDismissLyricsAnimationSheet: () -> Unit,
    showLyricsProviderDialog: Boolean,
    onDismissLyricsProviderDialog: () -> Unit,
    showLyricsOffsetDialog: Boolean,
    onDismissLyricsOffsetDialog: () -> Unit,
    showLyricsSizeDialog: Boolean,
    onDismissLyricsSizeDialog: () -> Unit,
) {
    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = state.showColorWheel, exitDurationMs = 240L) {
        ColorWheelSheet(onDismiss = viewModel::dismissColorWheel, onApply = viewModel::applyCustomColor)
    }

    if (showUpdateUrlDialog) {
        var tempUrl by remember { mutableStateOf(viewModel.getCustomUpdateUrl()) }
        AlertDialog(
            onDismissRequest = { onDismissUpdateUrlDialog() },
            title = { Text("Update Source URL") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Set a custom update manifest JSON or GitHub API URL to push in-app updates to your users in the future:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = tempUrl,
                        onValueChange = { tempUrl = it },
                        label = { Text("Update URL") },
                        placeholder = { Text("https://raw.githubusercontent.com/.../version.json") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setCustomUpdateUrl(tempUrl)
                    onDismissUpdateUrlDialog()
                }) {
                    Text("Save & Check")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.setCustomUpdateUrl("")
                    onDismissUpdateUrlDialog()
                }) {
                    Text("Reset Default")
                }
            },
        )
    }

    if (state.showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = viewModel::dismissClearAllConfirm,
            title = { Text(stringResource(R.string.dialog_clear_all_title)) },
            text = { Text(stringResource(R.string.dialog_clear_all_text)) },
            confirmButton = { TextButton(onClick = { viewModel.confirmClearAllData(onLoggedOut) }) { Text(stringResource(R.string.dialog_clear_all_confirm)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissClearAllConfirm) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    if (state.showRestoreConfirm) {
        val isPlaylistMirror = state.pendingRestoreKind == PendingRestoreKind.PLAYLIST_MIRROR
        AlertDialog(
            onDismissRequest = viewModel::dismissRestoreConfirm,
            title = { Text(if (isPlaylistMirror) "Sync playlist JSON?" else "Restore backup?") },
            text = {
                Text(
                    if (isPlaylistMirror) {
                        "This will merge ${state.pendingRestorePlaylistCount ?: 0} playlist(s) from the local JSON file and reconnect automatic syncing."
                    } else {
                        "This will replace your current data with ${state.pendingRestorePlaylistCount ?: 0} playlist(s) and all settings from the backup file."
                    },
                )
            },
            confirmButton = { TextButton(onClick = { viewModel.confirmRestore(onBack) }) { Text(if (isPlaylistMirror) stringResource(R.string.common_sync) else stringResource(R.string.common_restore)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissRestoreConfirm) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { onDismissLanguageDialog() },
            title = { Text(stringResource(R.string.settings_language_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    AppLanguage.SELECTABLE.forEach { language ->
                        val selected = language == currentLanguage
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .bounceClick {
                                    viewModel.setAppLanguage(language)
                                    onDismissLanguageDialog()
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    language.nativeDisplayName(),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                )
                                if (language == AppLanguage.SYSTEM) {
                                    Text(
                                        stringResource(R.string.settings_language_system_sub),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (selected) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = stringResource(R.string.common_selected),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onDismissLanguageDialog() }) {
                    Text(stringResource(R.string.common_done))
                }
            },
        )
    }

    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = showPlayerFaceStyleSheet, exitDurationMs = 240L) {
        val hapticManager = LocalHapticManager.current
        val faceSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        com.neonsong.app.ui.common.BindSmoothModalBottomSheet(faceSheetState)
        ModalBottomSheet(
            onDismissRequest = { onDismissPlayerFaceStyleSheet() },
            sheetState = faceSheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = SquircleShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .navigationBarsPadding(),
            ) {
                Text(
                    text = "Player Layout Style",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Choose how the full-screen player looks and behaves",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(18.dp))

                // Interactive Live Preview Box
                PlayerLayoutPreview(
                    style = misc.playerFaceStyle,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )

                Spacer(Modifier.height(14.dp))

                // Direct Motion Video Artwork toggle inside Player Layout Style sheet
                Surface(
                    onClick = {
                        hapticManager.toggle(!misc.canvasEnabled)
                        viewModel.setCanvasEnabled(!misc.canvasEnabled)
                    },
                    shape = SquircleShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
                    border = BorderStroke(
                        1.dp,
                        if (misc.canvasEnabled) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_canvas_enabled),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (misc.canvasEnabled) {
                                    "On • ${misc.canvasStyle.title}: ${misc.canvasStyle.subtitle}"
                                } else {
                                    "Off • Keep album artwork completely static"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = misc.canvasEnabled,
                            onCheckedChange = { enabled ->
                                hapticManager.toggle(enabled)
                                viewModel.setCanvasEnabled(enabled)
                            },
                        )
                    }
                }

                if (misc.canvasEnabled) {
                    Spacer(Modifier.height(10.dp))
                    ConnectedButtonGroup(
                        items = listOf(
                            ConnectedButtonItem("Apple Music"),
                            ConnectedButtonItem("Spotify Canvas"),
                        ),
                        selectedIndex = if (misc.canvasStyle == CanvasStyle.APPLE_MUSIC) 0 else 1,
                        onSelect = { idx ->
                            hapticManager.click()
                            viewModel.setCanvasStyle(
                                if (idx == 0) CanvasStyle.APPLE_MUSIC else CanvasStyle.SPOTIFY,
                            )
                        },
                    )
                }

                Spacer(Modifier.height(14.dp))

                // Options List with Haptic feedback on tap
                PlayerFaceStyle.entries.forEach { style ->
                    val isSelected = misc.playerFaceStyle == style
                    Surface(
                        onClick = {
                            hapticManager.click()
                            viewModel.setPlayerFaceStyle(style)
                        },
                        shape = SquircleShape(16.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent,
                        border = if (isSelected) BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = null,
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = style.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = style.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = showLyricsAnimationSheet, exitDurationMs = 240L) {
        LyricsAnimationSheet(
            version = misc.lyricsUiVersion,
            wordByWord = misc.wordByWordLyrics,
            onWordByWordChange = viewModel::setWordByWordLyrics,
            reactiveBounce = misc.reactiveLyricsBounceEnabled,
            onReactiveBounceChange = viewModel::setReactiveLyricsBounceEnabled,
            onSelectVersion = viewModel::setLyricsUiVersion,
            textStyle = misc.lyricsTextStyle,
            onSelectTextStyle = viewModel::setLyricsTextStyle,
            current = misc.lyricsAnimation,
            onSelect = {
                viewModel.setLyricsAnimation(it)
                onDismissLyricsAnimationSheet()
            },
            onDismiss = { onDismissLyricsAnimationSheet() },
        )
    }

    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = showLyricsProviderDialog, exitDurationMs = 210L) {
        LyricsProviderDialog(
            current = misc.lyricsProvider,
            onSelect = {
                viewModel.setLyricsProvider(it)
                onDismissLyricsProviderDialog()
            },
            onDismiss = { onDismissLyricsProviderDialog() },
        )
    }

    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = showLyricsOffsetDialog, exitDurationMs = 210L) {
        LyricsOffsetDialog(
            currentMs = misc.lyricsOffsetMs,
            onSelect = { viewModel.setLyricsOffsetMs(it) },
            onDismiss = { onDismissLyricsOffsetDialog() },
        )
    }

    com.neonsong.app.ui.common.SmoothOverlayVisibility(visible = showLyricsSizeDialog, exitDurationMs = 210L) {
        LyricsSizeDialog(
            currentScale = misc.lyricsFontScale,
            onSelect = { viewModel.setLyricsFontScale(it) },
            onDismiss = { onDismissLyricsSizeDialog() },
        )
    }
}

// =========================================================================
// 3-LAYER LIQUID GLASS COMPONENTS & HERO SUITES
// =========================================================================

/**
 * Directional Outer Glass Section matching FeedGlassSection in FeedScreen.kt.
 */
@Composable
internal fun SettingsGlassSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    trailingBadge: (@Composable () -> Unit)? = null,
    edgeToEdge: Boolean = false,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth().revealOnFirstVisible(0.18f)) {
        if (title != null || trailingBadge != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (title != null) {
                        Text(
                            text = title,
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        )
                    }
                }
                if (trailingBadge != null) {
                    Spacer(Modifier.width(8.dp))
                    trailingBadge()
                }
            }
        }

        NeonGlassSection(
            horizontalMargin = 0.dp,
            verticalPadding = if (edgeToEdge) 2.dp else 14.dp,
        ) {
            CompositionLocalProvider(LocalInSettingsGroup provides true) {
                if (edgeToEdge) {
                    content()
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

// =========================================================================
// CONTINUOUS SCULPTED SETTING ROWS & CONTROLS
// =========================================================================

@Composable
private fun settingsRowHighlightColor(highlighted: Boolean): Color {
    val colors = MaterialTheme.colorScheme
    return when {
        highlighted -> colors.primaryContainer.copy(alpha = 0.34f)
        LocalInSettingsGroup.current -> Color.Transparent
        LocalLiquidGlass.current -> colors.surfaceContainerHighest.copy(alpha = 0.52f)
        else -> colors.surfaceContainerHigh
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsActionCard(
    icon: ImageVector,
    iconContainer: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    danger: Boolean = false,
    onClick: () -> Unit,
    position: GroupPosition = GroupPosition.SINGLE,
    isHighlighted: Boolean = false,
    trailingValue: String? = null,
    trailingBadge: (@Composable () -> Unit)? = null,
    iconContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val hapticManager = LocalHapticManager.current
    val inGroup = LocalInSettingsGroup.current
    val titleColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val shape = remember(position) { groupShape(position) }
    val interactionSource = remember { MutableInteractionSource() }
    var showFullNamePopup by remember { mutableStateOf(false) }

    val rowBody: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            interactionSource = interactionSource,
                            indication = ripple(),
                            role = Role.Button,
                            onClick = {
                                hapticManager.click()
                                onClick()
                            },
                            onLongClick = {
                                hapticManager.click()
                                showFullNamePopup = true
                            },
                        )
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (iconContent != null) {
                        iconContent()
                    } else {
                        GroupIconBadge(
                            icon = icon,
                            container = iconContainer,
                            tint = iconTint,
                            size = 34.dp,
                            iconSize = 18.dp,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!trailingValue.isNullOrBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = trailingValue,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 112.dp),
                        )
                    }
                    if (trailingBadge != null) {
                        Spacer(Modifier.width(8.dp))
                        trailingBadge()
                    }
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = if (danger) MaterialTheme.colorScheme.error.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (inGroup && (position == GroupPosition.TOP || position == GroupPosition.MIDDLE)) {
                    SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
                }
            }
            SettingsFullNamePopup(
                visible = showFullNamePopup,
                title = title,
                subtitle = subtitle,
                value = trailingValue,
                icon = icon,
                iconContainer = iconContainer,
                iconTint = iconTint,
                iconContent = iconContent,
                onDismiss = { showFullNamePopup = false },
            )
        }
    }

    if (inGroup) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .background(settingsRowHighlightColor(isHighlighted))
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            rowBody()
        }
    } else {
        Surface(
            shape = shape,
            color = settingsRowHighlightColor(isHighlighted),
            tonalElevation = 0.dp,
            modifier = modifier
                .fillMaxWidth()
                .expressivePressScale(interactionSource, targetScale = 0.985f)
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            rowBody()
        }
    }
}

@Composable
internal fun CanvasStyleSelectorCard(
    currentStyle: CanvasStyle,
    onSelectStyle: (CanvasStyle) -> Unit,
    position: GroupPosition = GroupPosition.SINGLE,
    isHighlighted: Boolean = false,
) {
    val hapticManager = LocalHapticManager.current
    val inGroup = LocalInSettingsGroup.current
    val shape = remember(position) { groupShape(position) }

    val content: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GroupIconBadge(
                        icon = Icons.Filled.AutoAwesome,
                        container = MaterialTheme.colorScheme.secondaryContainer,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        size = 34.dp,
                        iconSize = 18.dp,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_canvas_style),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = currentStyle.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                ConnectedButtonGroup(
                    items = listOf(
                        ConnectedButtonItem("Apple Music"),
                        ConnectedButtonItem("Spotify Canvas"),
                    ),
                    selectedIndex = if (currentStyle == CanvasStyle.APPLE_MUSIC) 0 else 1,
                    onSelect = { idx ->
                        hapticManager.click()
                        onSelectStyle(if (idx == 0) CanvasStyle.APPLE_MUSIC else CanvasStyle.SPOTIFY)
                    },
                )
            }
            if (inGroup && (position == GroupPosition.TOP || position == GroupPosition.MIDDLE)) {
                SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
            }
        }
    }

    if (inGroup) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(settingsRowHighlightColor(isHighlighted))
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            content()
        }
    } else {
        Surface(
            shape = shape,
            color = settingsRowHighlightColor(isHighlighted),
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            content()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsToggleCard(
    icon: ImageVector,
    iconContainer: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    position: GroupPosition = GroupPosition.SINGLE,
    isHighlighted: Boolean = false,
    iconContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val hapticManager = LocalHapticManager.current
    val inGroup = LocalInSettingsGroup.current
    val shape = remember(position) { groupShape(position) }
    val interactionSource = remember { MutableInteractionSource() }
    var showFullNamePopup by remember { mutableStateOf(false) }

    val rowBody: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            toggleableState = ToggleableState(checked)
                        }
                        .combinedClickable(
                            interactionSource = interactionSource,
                            indication = ripple(),
                            enabled = enabled,
                            role = Role.Switch,
                            onClick = {
                                val next = !checked
                                hapticManager.toggle(next)
                                onCheckedChange(next)
                            },
                            onLongClick = {
                                hapticManager.click()
                                showFullNamePopup = true
                            },
                        )
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (iconContent != null) {
                        iconContent()
                    } else {
                        GroupIconBadge(
                            icon = icon,
                            container = iconContainer,
                            tint = iconTint,
                            size = 34.dp,
                            iconSize = 18.dp,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = checked,
                        enabled = enabled,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ),
                    )
                }
                if (inGroup && (position == GroupPosition.TOP || position == GroupPosition.MIDDLE)) {
                    SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
                }
            }
            SettingsFullNamePopup(
                visible = showFullNamePopup,
                title = title,
                subtitle = subtitle,
                value = if (checked) "Enabled" else "Off",
                icon = icon,
                iconContainer = iconContainer,
                iconTint = iconTint,
                iconContent = iconContent,
                onDismiss = { showFullNamePopup = false },
            )
        }
    }

    if (inGroup) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .background(settingsRowHighlightColor(isHighlighted))
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            rowBody()
        }
    } else {
        Surface(
            shape = shape,
            color = settingsRowHighlightColor(isHighlighted),
            tonalElevation = 0.dp,
            modifier = modifier
                .fillMaxWidth()
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            rowBody()
        }
    }
}

@Composable
internal fun SettingsActionCard(
    icon: ImageVector,
    iconContainer: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    position: com.neonsong.app.core.designsystem.components.GroupPosition,
    danger: Boolean = false,
    isHighlighted: Boolean = false,
    trailingValue: String? = null,
    trailingBadge: (@Composable () -> Unit)? = null,
    iconContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    SettingsActionCard(
        icon = icon,
        iconContainer = iconContainer,
        iconTint = iconTint,
        title = title,
        subtitle = subtitle,
        danger = danger,
        onClick = onClick,
        position = position.toCommon(),
        isHighlighted = isHighlighted,
        trailingValue = trailingValue,
        trailingBadge = trailingBadge,
        iconContent = iconContent,
        modifier = modifier,
    )
}

@Composable
internal fun SettingsToggleCard(
    icon: ImageVector,
    iconContainer: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    position: com.neonsong.app.core.designsystem.components.GroupPosition,
    enabled: Boolean = true,
    isHighlighted: Boolean = false,
    iconContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    SettingsToggleCard(
        icon = icon,
        iconContainer = iconContainer,
        iconTint = iconTint,
        title = title,
        subtitle = subtitle,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        position = position.toCommon(),
        isHighlighted = isHighlighted,
        iconContent = iconContent,
        modifier = modifier,
    )
}

@Composable
internal fun SettingsPhotoCard(
    photoUri: String,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    position: com.neonsong.app.core.designsystem.components.GroupPosition = com.neonsong.app.core.designsystem.components.GroupPosition.SINGLE,
    isHighlighted: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val hapticManager = LocalHapticManager.current
    val inGroup = LocalInSettingsGroup.current
    val commonPos = position.toCommon()
    val shape = remember(commonPos) { groupShape(commonPos) }
    val hasPhoto = photoUri.isNotBlank()

    val rowBody: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) {
                        hapticManager.click()
                        onClick()
                    }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasPhoto) {
                    val context = LocalContext.current
                    val cleanPath = photoUri.substringBefore('?')
                    val model = remember(photoUri) {
                        if (cleanPath.startsWith("http://") || cleanPath.startsWith("https://") || cleanPath.startsWith("content://")) {
                            photoUri
                        } else {
                            java.io.File(cleanPath)
                        }
                    }
                    AsyncImage(
                        model = remember(context, model, photoUri) {
                            coil.request.ImageRequest.Builder(context)
                                .data(model)
                                .memoryCacheKey(photoUri)
                                .diskCacheKey(photoUri)
                                .crossfade(true)
                                .build()
                        },
                        contentDescription = "Selected settings photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(SquircleShape(10.dp)),
                    )
                } else {
                    GroupIconBadge(
                        icon = Icons.Filled.PhotoCamera,
                        container = MaterialTheme.colorScheme.primaryContainer,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        size = 34.dp,
                        iconSize = 18.dp,
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Settings photo",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (hasPhoto) "Selected • Tap to change" else "Add a personal photo",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hasPhoto) {
                    IconButton(onClick = {
                        hapticManager.click()
                        onRemove()
                    }) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Remove settings photo",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (inGroup && (commonPos == GroupPosition.TOP || commonPos == GroupPosition.MIDDLE)) {
                SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
            }
        }
    }

    if (inGroup) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .background(settingsRowHighlightColor(isHighlighted))
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            rowBody()
        }
    } else {
        Surface(
            shape = shape,
            color = settingsRowHighlightColor(isHighlighted),
            tonalElevation = 0.dp,
            modifier = modifier
                .fillMaxWidth()
                .settingHighlightGlow(isHighlighted = isHighlighted, shape = shape),
        ) {
            rowBody()
        }
    }
}

@Composable
internal fun SettingsGroup(
    rowCount: Int,
    content: @Composable (index: Int, position: com.neonsong.app.core.designsystem.components.GroupPosition) -> Unit
) {
    val inGroup = LocalInSettingsGroup.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (inGroup) 0.dp else 4.dp),
    ) {
        for (i in 0 until rowCount) {
            val position = when {
                rowCount == 1 -> com.neonsong.app.core.designsystem.components.GroupPosition.SINGLE
                i == 0 -> com.neonsong.app.core.designsystem.components.GroupPosition.TOP
                i == rowCount - 1 -> com.neonsong.app.core.designsystem.components.GroupPosition.BOTTOM
                else -> com.neonsong.app.core.designsystem.components.GroupPosition.MIDDLE
            }
            content(i, position)
        }
    }
}

// =========================================================================
// SUB-PAGE SPECIFIC CONTROLS & EDITORS
// =========================================================================

/**
 * Storage Breakdown Card with Multi-Segment Progress Bar and 1-Tap Purge Actions.
 */
@Composable
private fun SettingsStorageCard(
    downloadTotalBytes: Long,
    downloadCount: Int,
    exclusionCount: Int,
    onClearArtworkCache: () -> Unit,
    onClearExclusions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val downloadedMb = remember(downloadTotalBytes) {
        String.format(java.util.Locale.US, "%.1f MB", downloadTotalBytes / (1024f * 1024f))
    }
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        SettingsGlassSection(title = "Storage") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Offline audio",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "$downloadCount track${if (downloadCount == 1) "" else "s"}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = downloadedMb,
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = primary,
                    )
                }

                // Multi-Segment Storage Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    val audioWeight = if (downloadTotalBytes > 0) 0.45f else 0.15f
                    Box(Modifier.fillMaxHeight().weight(audioWeight).background(primary))
                    Box(Modifier.fillMaxHeight().weight(0.25f).background(secondary))
                    Box(Modifier.fillMaxHeight().weight(0.15f).background(tertiary))
                    Box(Modifier.fillMaxHeight().weight(1f - audioWeight - 0.25f - 0.15f).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    StorageLegendItem(color = primary, label = "Audio")
                    StorageLegendItem(color = secondary, label = "Artwork")
                    StorageLegendItem(color = tertiary, label = "Database")
                    StorageLegendItem(color = MaterialTheme.colorScheme.outlineVariant, label = "Free")
                }
            }
        }

        SettingsGlassSection(title = "Cleanup", edgeToEdge = true) {
            SettingsGroup(rowCount = 2) { index, position ->
                when (index) {
                    0 -> SettingsActionCard(
                        icon = Icons.Filled.Delete,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        title = "Clear Artwork & Image Cache",
                        subtitle = "Purge cached album art from disk",
                        onClick = onClearArtworkCache,
                        position = position,
                    )
                    else -> SettingsActionCard(
                        icon = Icons.Filled.RestartAlt,
                        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                        title = "Reset Excluded Recommendations",
                        subtitle = "Clear hidden recommendation tracks",
                        trailingValue = "$exclusionCount",
                        onClick = onClearExclusions,
                        position = position,
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageLegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Minimalist App Icon & Brand Emblem selector inside a unified hairline card. */
@Composable
private fun AppIconShowcaseSelector(
    selectedIconRes: Int?,
    onSelectIcon: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticManager = LocalHapticManager.current
    val primary = MaterialTheme.colorScheme.primary

    val icons = remember {
        listOf(
            Triple("Beru 3D Dynamic", "Sculpted dynamic emblem", R.drawable.beru_icon_3d),
            Triple("Monochrome", "Minimal contrast emblem", R.drawable.ic_launcher_beru_foreground),
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        icons.forEachIndexed { index, (name, description, resId) ->
            val isSelected = selectedIconRes == resId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.RadioButton) {
                        hapticManager.click()
                        onSelectIcon(resId)
                    }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.Image(
                    painter = painterResource(resId),
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, if (isSelected) primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f), CircleShape),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isSelected) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = "Active",
                        tint = primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (index < icons.lastIndex) {
                SettingsHairlineDivider(startIndent = 68.dp, endIndent = 16.dp)
            }
        }
    }
}

@Composable
internal fun PlayerLayoutPreview(
    style: PlayerFaceStyle,
    modifier: Modifier = Modifier,
) {
    val cardAlphaState = animateFloatAsState(
        targetValue = if (style == PlayerFaceStyle.BACKGROUND_ONLY || style == PlayerFaceStyle.FULLSCREEN_HERO) 0f else 1f,
        animationSpec = ExpressiveMotion.FloatFluidSpring,
        label = "cardAlpha",
    )
    val cardScaleState = animateFloatAsState(
        targetValue = if (style == PlayerFaceStyle.COMPACT) 0.72f else 1f,
        animationSpec = ExpressiveMotion.FloatFluidSpring,
        label = "cardScale",
    )
    val heroBannerProgressState = animateFloatAsState(
        targetValue = if (style == PlayerFaceStyle.FULLSCREEN_HERO) 1f else 0f,
        animationSpec = ExpressiveMotion.FloatFluidSpring,
        label = "heroBanner",
    )
    val hasAmbientGlow = style == PlayerFaceStyle.DEFAULT ||
        style == PlayerFaceStyle.BACKGROUND_ONLY ||
        style == PlayerFaceStyle.COMPACT

    val bgColor by animateColorAsState(
        targetValue = if (hasAmbientGlow) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
        animationSpec = tween(260),
        label = "bgColor",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(200.dp)
            .clip(SquircleShape(20.dp))
            .background(bgColor)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), SquircleShape(20.dp)),
    ) {
        // 1. Ambient Glow Simulation (GPU Draw phase only)
        androidx.compose.animation.AnimatedVisibility(
            visible = hasAmbientGlow,
            enter = fadeIn(tween(260)),
            exit = fadeOut(tween(220)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.42f),
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                                Color.Transparent,
                            ),
                            radius = 450f,
                        ),
                    ),
            )
        }

        // 2. Fullscreen Hero Banner (Scaled in Draw phase — zero per-frame layout pass)
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.52f)
                .graphicsLayer {
                    val p = heroBannerProgressState.value
                    scaleY = p
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    alpha = p
                }
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.70f),
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom,
        ) {
            // 3. Floating Artwork Card (Draw phase deferred)
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .graphicsLayer {
                        val a = cardAlphaState.value
                        alpha = a
                        val s = (0.88f + (0.12f * a)) * cardScaleState.value
                        scaleX = s
                        scaleY = s
                    }
                    .clip(SquircleShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.secondary,
                            ),
                        ),
                    ),
            )

            Spacer(modifier = Modifier.height(10.dp))

            androidx.compose.animation.AnimatedVisibility(
                visible = style == PlayerFaceStyle.COMPACT,
                enter = fadeIn(tween(200)) + expandVertically(ExpressiveMotion.appleFluidSpring()),
                exit = fadeOut(tween(160)) + shrinkVertically(ExpressiveMotion.appleFluidSpring()),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .width(126.dp)
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            // 4. Mock UI Controls (Title, Subtitle, Playback Buttons)
            Box(
                Modifier
                    .width(110.dp)
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)),
            )
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                Modifier
                    .width(70.dp)
                    .height(7.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f)),
            )
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)),
                )
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)),
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

internal fun appVersionName(context: android.content.Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: com.neonsong.app.BuildConfig.VERSION_NAME
} catch (error: Exception) {
    com.neonsong.app.BuildConfig.VERSION_NAME
}

@Composable
private fun SettingsStorageSection(
    viewModel: SettingsViewModel,
    exclusionCount: Int,
) {
    val context = LocalContext.current
    val downloadCount by viewModel.downloadCount.collectAsStateWithLifecycle()
    val downloadTotalBytes by viewModel.downloadTotalBytes.collectAsStateWithLifecycle()

    SettingsStorageCard(
        downloadTotalBytes = downloadTotalBytes ?: 0L,
        downloadCount = downloadCount,
        exclusionCount = exclusionCount,
        onClearArtworkCache = {
            runCatching {
                coil.Coil.imageLoader(context).diskCache?.clear()
                coil.Coil.imageLoader(context).memoryCache?.clear()
                viewModel.showToast("Artwork cache cleared successfully")
            }.onFailure {
                viewModel.showToast("Could not clear artwork cache")
            }
        },
        onClearExclusions = {
            viewModel.clearRecommendationExclusions()
            viewModel.showToast("Exclusions reset")
        },
    )
}
