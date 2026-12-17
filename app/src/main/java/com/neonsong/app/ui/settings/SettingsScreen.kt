package com.neonsong.app.ui.settings

import com.neonsong.app.ui.common.rememberOverlayHeader
import com.neonsong.app.ui.common.scrollHeaderBody
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.R
import com.neonsong.app.data.local.AppLanguage
import com.neonsong.app.data.local.HomeSection
import com.neonsong.app.data.local.ThemeMode
import com.neonsong.app.data.spotify.SpotifyAuthState
import com.neonsong.app.features.settings.SettingsBrandBadge
import com.neonsong.app.features.settings.SettingsBrandLogo
import com.neonsong.app.ui.common.ExpressiveHeader
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.revealingItem
import com.neonsong.app.ui.common.GroupPosition
import com.neonsong.app.ui.common.HeaderActionIcon
import com.neonsong.app.ui.common.NeonLivingCanvas
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.common.safeDrawingBottomPadding
import com.neonsong.app.ui.common.safeHorizontalContentPadding
import com.neonsong.app.ui.player.LocalMiniPlayerScrollClearance
import com.neonsong.app.ui.player.LocalMusicPlayer
import com.neonsong.app.ui.theme.ExpressivePillShape
import com.neonsong.app.ui.theme.LayerBackdrop
import com.neonsong.app.ui.theme.LocalBottomChromePadding
import com.neonsong.app.ui.theme.NeonSpacing
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.isLiquidGlassBackdropSupported
import com.neonsong.app.ui.theme.liquidGlassSource
import com.neonsong.app.ui.theme.rememberLayerBackdrop
import com.neonsong.app.util.BatteryOptimizationHelper
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal fun com.neonsong.app.core.designsystem.components.GroupPosition.toCommon(): GroupPosition =
    GroupPosition.valueOf(this.name)

internal val SettingsChipShape = SquircleShape(12.dp)

private val AppleSearchEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Settings Navigation Tabs for the Sub-Page ("Page inside page") architecture.
 */
enum class SettingsTab(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val eyebrow: String,
    val heroSummary: String,
) {
    AUDIO(
        title = "Audio & Playback",
        subtitle = "Quality, Equalizer, Output & DSP",
        icon = Icons.Filled.GraphicEq,
        eyebrow = "AUDIO ENGINE",
        heroSummary = "Lossless • 16-Band EQ • Spatial Studio",
    ),
    APPEARANCE(
        title = "Appearance",
        subtitle = "Theme, Glass, Lyrics & Canvas",
        icon = Icons.Filled.Palette,
        eyebrow = "APPEARANCE",
        heroSummary = "Theme • Liquid Glass • Lyrics • Canvas",
    ),
    YOUTUBE(
        title = "YouTube Music",
        subtitle = "Account, Sync & Shelves",
        icon = Icons.Filled.CloudSync,
        eyebrow = "YOUTUBE MUSIC",
        heroSummary = "Account • 24/7 Library Mirroring",
    ),
    LAST_FM(
        title = "Last.fm",
        subtitle = "Scrobbling & Profile",
        icon = Icons.Filled.Album,
        eyebrow = "SCROBBLER",
        heroSummary = "Scrobble Synchronization",
    ),
    DISCORD(
        title = "Discord",
        subtitle = "Rich Presence & Status",
        icon = Icons.Filled.Headphones,
        eyebrow = "DISCORD RPC",
        heroSummary = "Live Listening Activity",
    ),
    LIBRARY(
        title = "Library & Content",
        subtitle = "Home layout, Imports & Modules",
        icon = Icons.AutoMirrored.Filled.QueueMusic,
        eyebrow = "LIBRARY",
        heroSummary = "Feed Layout • Imports • Exclusions",
    ),
    HOME_SECTIONS(
        title = "Home Feed Layout",
        subtitle = "Sections & Shelves",
        icon = Icons.Filled.Dashboard,
        eyebrow = "FEED LAYOUT",
        heroSummary = "Home Sections & Shelves",
    ),
    DATA_BACKUP(
        title = "Data & Storage",
        subtitle = "Storage, Backups & Reset",
        icon = Icons.Filled.Backup,
        eyebrow = "STORAGE",
        heroSummary = "Storage • Cache • Backups",
    ),
    ABOUT(
        title = "About",
        subtitle = "Language, Diagnostics & Updates",
        icon = Icons.Filled.AutoAwesome,
        eyebrow = "NEON SONG",
        heroSummary = "Language • Diagnostics • Updates",
    ),
}

private sealed interface SettingsQualityRoute {
    data object Overview : SettingsQualityRoute
    data class Picker(val target: AudioQualityTarget) : SettingsQualityRoute
}

private sealed interface SettingsMainPane {
    data object Search : SettingsMainPane
    data object Root : SettingsMainPane
    data class Tab(val tab: SettingsTab) : SettingsMainPane
}

/** Determines target LazyColumn item index (section) for a searchable setting. */
internal fun getTargetSectionIndex(settingId: String?): Int {
    if (settingId == null) return 0
    val entry = SettingsSearchIndex.allEntries.firstOrNull { it.id == settingId } ?: return 0
    return when (entry.parentTab) {
        SettingsTab.AUDIO, SettingsTab.APPEARANCE -> settingsSectionIndex(entry.parentTab, entry.section)
        SettingsTab.LIBRARY -> when (entry.section) {
            "Playlist Importers", "Imports", "Imports & Addons" -> 1
            "Provider Modules & Addons", "Modules & Addons" -> 2
            else -> 0
        }
        SettingsTab.HOME_SECTIONS -> if (entry.section.contains("YouTube")) 1 else 0
        SettingsTab.DATA_BACKUP -> when {
            entry.id == "backup.clear_all" -> 2
            entry.section == "Backup & Restore" -> 1
            else -> 0
        }
        SettingsTab.ABOUT -> when {
            entry.id == "about.language" -> 1
            entry.id == "about.diagnostics" -> 2
            else -> 0
        }
        SettingsTab.YOUTUBE -> if (entry.section.contains("Shelf", ignoreCase = true) || entry.section.contains("Shelves", ignoreCase = true)) 1 else 0
        else -> 0
    }
}

/**
 * Main Settings Destination of Neon Song.
 * Minimalist Liquid Glass Hierarchy + Zero-Backwards-Write SubcomposeLayout + Smooth Transitions.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    initialSection: String? = null,
    onBack: () -> Unit = {},
    onLoggedOut: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenModules: () -> Unit = {},
    onOpenDesktop: () -> Unit = {},
    onOpenTelevision: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenHomeSections: () -> Unit = {},
    onOpenExcludedSongs: () -> Unit = {},
    onOpenYouTubeImport: () -> Unit = {},
    onOpenYouTubeLogin: () -> Unit = {},
    onOpenExternalImport: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val avatarUrl by viewModel.avatarUrl.collectAsStateWithLifecycle()
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val misc by viewModel.misc.collectAsStateWithLifecycle()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ytAccountSummary by remember(viewModel) {
        viewModel.ytConnection
            .map { it.isConnected to it.accountName }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = viewModel.ytConnection.value.let { it.isConnected to it.accountName },
    )
    val updateInfo by viewModel.updateInfo.collectAsStateWithLifecycle()
    val isLastFmConnected by viewModel.isLastFmConnected.collectAsStateWithLifecycle()
    val discordEnabled by viewModel.discordPresenceEnabled.collectAsStateWithLifecycle()
    val discordStatus by viewModel.discordConnectionStatus.collectAsStateWithLifecycle()
    val hasApiKey by viewModel.hasApiKey.collectAsStateWithLifecycle()
    val lastFmAuthUrl by viewModel.lastFmAuthUrl.collectAsStateWithLifecycle()
    val lastFmConnecting by viewModel.lastFmConnecting.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isBatteryOptimizationIgnored by remember(context) {
        mutableStateOf(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBatteryOptimizationIgnored = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val musicPlayer = LocalMusicPlayer.current
    val scrollScope = rememberCoroutineScope()
    val rotatingBackgroundEnabled = misc.rotatingBackgroundEnabled

    val settingsBackdrop = rememberLayerBackdrop { drawContent() }
    val isGlassSupported = isLiquidGlassBackdropSupported()

    LaunchedEffect(lastFmAuthUrl) {
        lastFmAuthUrl?.let { url ->
            runCatching {
                androidx.browser.customtabs.CustomTabsIntent.Builder().build()
                    .launchUrl(context, Uri.parse(url))
            }.onFailure {
                viewModel.showToast("No browser available to connect Last.fm")
                viewModel.cancelLastFmConnect()
            }
        }
    }

    var showAudioQualityScreen by rememberSaveable { mutableStateOf(false) }
    var qualityPickerTarget by rememberSaveable { mutableStateOf<AudioQualityTarget?>(null) }
    var showEqSheet by rememberSaveable { mutableStateOf(false) }
    var showAutoEq by rememberSaveable { mutableStateOf(false) }
    var showPlayerFaceStyleSheet by rememberSaveable { mutableStateOf(false) }
    var showLyricsAnimationSheet by rememberSaveable { mutableStateOf(false) }
    var showLyricsProviderDialog by rememberSaveable { mutableStateOf(false) }
    var showLyricsOffsetDialog by rememberSaveable { mutableStateOf(false) }
    var showLyricsSizeDialog by rememberSaveable { mutableStateOf(false) }
    var showWorkerEndpoint by rememberSaveable { mutableStateOf(false) }
    var showLoudnessDialog by rememberSaveable { mutableStateOf(false) }
    var showClarityPresetDialog by rememberSaveable { mutableStateOf(false) }
    var showSyncPlaylistsSheet by rememberSaveable { mutableStateOf(false) }
    var showYtLibraryVisibilitySheet by rememberSaveable { mutableStateOf(false) }
    var showYtChannelSheet by rememberSaveable { mutableStateOf(false) }
    var showYtDisconnectConfirm by rememberSaveable { mutableStateOf(false) }
    var showLanguageDialog by rememberSaveable { mutableStateOf(false) }
    var showUpdateUrlDialog by rememberSaveable { mutableStateOf(false) }
    var showYouTubeImportSheet by remember { mutableStateOf(false) }
    var showSpotifySheet by remember { mutableStateOf(false) }
    val isSpotifyConnected by remember(viewModel) {
        viewModel.spotifyAuthState
            .map { it is SpotifyAuthState.Authenticated }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = viewModel.spotifyAuthState.value is SpotifyAuthState.Authenticated,
    )
    val currentLanguage = remember(misc.appLanguageTag) { AppLanguage.fromTag(misc.appLanguageTag) }

    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.handleRestorePicked(uri)
    }
    val csvPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.handleCsvPicked(uri)
    }
    val pickAppLogo = rememberLogoPicker(viewModel)
    val settingsPhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.setSettingsPhoto(uri)
    }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.exportBackup(uri, appVersionName(context))
    }

    var activeTab by rememberSaveable { mutableStateOf<SettingsTab?>(null) }
    var isolateSongPalette by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(initialSection) {
        when (initialSection) {
            "audio_quality" -> showAudioQualityScreen = true
            "equalizer" -> {
                activeTab = SettingsTab.AUDIO
                showEqSheet = true
            }
        }
    }
    var isSearchBarVisible by rememberSaveable { mutableStateOf(false) }
    var highlightedSettingId by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current

    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()

    val mainSettingsListState = rememberLazyListState()
    val tabListStates = remember { mutableMapOf<SettingsTab, LazyListState>() }

    LaunchedEffect(highlightedSettingId) {
        if (highlightedSettingId != null) {
            delay(3200L)
            highlightedSettingId = null
        }
    }

    BackHandler(
        enabled = showEqSheet ||
            qualityPickerTarget != null ||
            showAudioQualityScreen ||
            searchQuery.isNotBlank() ||
            isSearchBarVisible ||
            activeTab != null,
    ) {
        when {
            showEqSheet -> showEqSheet = false
            qualityPickerTarget != null -> qualityPickerTarget = null
            showAudioQualityScreen -> showAudioQualityScreen = false
            searchQuery.isNotBlank() || isSearchBarVisible -> {
                viewModel.clearSearch()
                isSearchBarVisible = false
            }
            activeTab != null -> activeTab = null
        }
    }

    val pageEnter = ExpressiveMotion.rememberPageEnter()
    val qualityDestination: SettingsQualityRoute? = when {
        qualityPickerTarget != null -> SettingsQualityRoute.Picker(qualityPickerTarget!!)
        showAudioQualityScreen -> SettingsQualityRoute.Overview
        else -> null
    }

    CompositionLocalProvider(
        androidx.compose.foundation.LocalOverscrollFactory provides null,
    ) {
        AnimatedContent(
            targetState = qualityDestination,
            transitionSpec = {
                val isForward = when {
                    initialState == null && targetState != null -> true
                    initialState is SettingsQualityRoute.Overview && targetState is SettingsQualityRoute.Picker -> true
                    else -> false
                }
                if (isForward) {
                    pageEnter togetherWith ExpressiveMotion.forwardExit()
                } else {
                    ExpressiveMotion.backEnter() togetherWith ExpressiveMotion.backExit()
                }
            },
            label = "SettingsQualityTransition",
            modifier = Modifier.fillMaxSize(),
        ) { qualityRoute ->
            when (qualityRoute) {
                is SettingsQualityRoute.Picker -> {
                    val target = qualityRoute.target
                    AppleAudioQualityPickerScreen(
                        target = target,
                        preferLossless = misc.preferLosslessStreaming,
                        selectedQualityId = when (target) {
                            AudioQualityTarget.CELLULAR_STREAMING -> misc.cellularStreamingQuality
                            AudioQualityTarget.WIFI_STREAMING -> misc.wifiStreamingQuality
                            AudioQualityTarget.DOWNLOADS -> misc.downloadQuality
                        },
                        dolbyAtmosMode = misc.dolbyAtmosMode,
                        onSelectTier = { tier ->
                            when (target) {
                                AudioQualityTarget.CELLULAR_STREAMING -> viewModel.setCellularStreamingQuality(tier.qualityId)
                                AudioQualityTarget.WIFI_STREAMING -> viewModel.setWifiStreamingQuality(tier.qualityId)
                                AudioQualityTarget.DOWNLOADS -> viewModel.setDownloadQuality(tier.qualityId)
                            }
                        },
                        onBack = { qualityPickerTarget = null },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                SettingsQualityRoute.Overview -> {
                    AppleAudioQualityScreen(
                        preferLossless = misc.preferLosslessStreaming,
                        cellularQuality = misc.cellularStreamingQuality,
                        wifiQuality = misc.wifiStreamingQuality,
                        downloadQuality = misc.downloadQuality,
                        dolbyAtmosMode = misc.dolbyAtmosMode,
                        onToggleLossless = { viewModel.setPreferLosslessStreaming(it) },
                        onNavigateToTarget = { target -> qualityPickerTarget = target },
                        onSelectDolbyAtmos = { viewModel.setDolbyAtmosMode(it) },
                        onBack = { showAudioQualityScreen = false },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                null -> {
                    val activeListState = remember(activeTab, searchQuery) {
                        when {
                            searchQuery.isNotBlank() -> null
                            activeTab == null -> mainSettingsListState
                            else -> tabListStates.getOrPut(activeTab!!) { LazyListState() }
                        }
                    }
                    val headerMotion = rememberOverlayHeader(if (isSearchBarVisible) null else activeListState)
                    val bottomPadding = LocalBottomChromePadding.current
                    val backdrop = if (isGlassSupported) settingsBackdrop else null

                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        SubcomposeLayout(
                            modifier = Modifier
                                .adaptiveContentWidth(maxWidth = 780.dp)
                                .fillMaxSize(),
                        ) { constraints ->
                            val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
                            val headerTitle = if (searchQuery.isNotBlank()) {
                                context.getString(R.string.settings_search_title)
                            } else {
                                activeTab?.title ?: context.getString(R.string.settings)
                            }
                            val headerSubtitle = if (searchQuery.isNotBlank()) {
                                "${searchResults.size} result${if (searchResults.size == 1) "" else "s"}"
                            } else {
                                when (activeTab) {
                                    null -> null
                                    SettingsTab.YOUTUBE -> if (ytAccountSummary.first) ytAccountSummary.second else activeTab?.subtitle
                                    SettingsTab.LAST_FM -> if (isLastFmConnected) session.username else activeTab?.subtitle
                                    SettingsTab.DISCORD -> if (discordEnabled) discordStatus.detail else "Rich Presence paused"
                                    else -> activeTab?.subtitle
                                }
                            }

                            val headerPlaceables = subcompose("settings_header") {
                                ExpressiveHeader(
                                    motion = headerMotion,
                                    title = headerTitle,
                                    subtitle = headerSubtitle,
                                    backdrop = backdrop,
                                    onBack = {
                                        if (searchQuery.isNotBlank() || isSearchBarVisible) {
                                            viewModel.clearSearch()
                                            isSearchBarVisible = false
                                        } else if (activeTab != null) {
                                            activeTab = null
                                        } else {
                                            onBack()
                                        }
                                    },
                                    actions = {
                                        HeaderActionIcon(
                                            icon = if (isSearchBarVisible || searchQuery.isNotBlank()) Icons.Filled.Close else Icons.Filled.Search,
                                            contentDescription = if (isSearchBarVisible || searchQuery.isNotBlank()) {
                                                stringResource(R.string.settings_search_clear)
                                            } else {
                                                stringResource(R.string.settings_search_title)
                                            },
                                            onClick = {
                                                if (isSearchBarVisible || searchQuery.isNotBlank()) {
                                                    viewModel.clearSearch()
                                                    isSearchBarVisible = false
                                                } else {
                                                    isSearchBarVisible = true
                                                }
                                            },
                                        )
                                    },
                                )
                            }.map { it.measure(looseConstraints) }

                            val headerHeightDp = (headerPlaceables.maxOfOrNull { it.height } ?: 0).toDp()

                            val searchBarPlaceables = subcompose("settings_search_overlay") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = headerHeightDp + 4.dp),
                                ) {
                                    AnimatedVisibility(
                                        visible = isSearchBarVisible,
                                        enter = fadeIn(tween(200, easing = AppleSearchEaseOut)) +
                                            slideInVertically(tween(220, easing = AppleSearchEaseOut)) { -(it * 0.25f).toInt() } +
                                            scaleIn(tween(220, easing = AppleSearchEaseOut), initialScale = 0.98f),
                                        exit = fadeOut(tween(150, easing = AppleSearchEaseOut)) +
                                            slideOutVertically(tween(170, easing = AppleSearchEaseOut)) { -(it * 0.25f).toInt() },
                                    ) {
                                        SettingsSearchBar(
                                            query = searchQuery,
                                            onQueryChange = viewModel::onSearchQueryChange,
                                            onClear = {
                                                if (searchQuery.isNotBlank()) {
                                                    viewModel.clearSearch()
                                                } else {
                                                    isSearchBarVisible = false
                                                }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = NeonSpacing.ScreenHorizontal),
                                        )
                                    }
                                }
                            }.map { it.measure(looseConstraints) }

                            val bodyPlaceables = subcompose("settings_body") {
                                SettingsMainCanvasHost(
                                    musicPlayer = musicPlayer,
                                    listState = activeListState,
                                    rotatingBackgroundEnabled = rotatingBackgroundEnabled,
                                    backdrop = backdrop,
                                ) {
                                    val targetPane: SettingsMainPane = when {
                                        searchQuery.isNotBlank() -> SettingsMainPane.Search
                                        activeTab != null -> SettingsMainPane.Tab(activeTab!!)
                                        else -> SettingsMainPane.Root
                                    }

                                    AnimatedContent(
                                        targetState = targetPane,
                                        transitionSpec = {
                                            when {
                                                initialState is SettingsMainPane.Search || targetState is SettingsMainPane.Search -> {
                                                    fadeIn(tween(180, easing = AppleSearchEaseOut)) togetherWith
                                                        fadeOut(tween(140, easing = AppleSearchEaseOut))
                                                }
                                                initialState is SettingsMainPane.Root && targetState is SettingsMainPane.Tab -> {
                                                    pageEnter togetherWith ExpressiveMotion.forwardExit()
                                                }
                                                initialState is SettingsMainPane.Tab && targetState is SettingsMainPane.Root -> {
                                                    ExpressiveMotion.backEnter() togetherWith ExpressiveMotion.backExit()
                                                }
                                                else -> {
                                                    pageEnter togetherWith ExpressiveMotion.forwardExit()
                                                }
                                            }
                                        },
                                        label = "SettingsMainPaneTransition",
                                        modifier = Modifier.fillMaxSize().scrollHeaderBody(headerMotion),
                                    ) { pane ->
                                        when (pane) {
                                            SettingsMainPane.Search -> {
                                                SettingsSearchResultsList(
                                                    query = searchQuery,
                                                    topPadding = headerHeightDp + if (isSearchBarVisible) 74.dp else 10.dp,
                                                    results = searchResults,
                                                    onResultClick = { entry ->
                                                        focusManager.clearFocus()
                                                        viewModel.clearSearch()
                                                        isSearchBarVisible = false
                                                        if (entry.id == "services.tv") onOpenTelevision()
                                                        else if (entry.id == "services.desktop") onOpenDesktop() else {
                                                            activeTab = entry.parentTab
                                                            highlightedSettingId = entry.id
                                                        }
                                                    },
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            }

                                            SettingsMainPane.Root,
                                            is SettingsMainPane.Tab -> {
                                                val tab = (pane as? SettingsMainPane.Tab)?.tab
                                                val listState = if (tab == null) {
                                                    mainSettingsListState
                                                } else {
                                                    tabListStates.getOrPut(tab) { LazyListState() }
                                                }

                                                LaunchedEffect(highlightedSettingId, tab) {
                                                    if (highlightedSettingId != null && tab != null) {
                                                        val targetIndex = getTargetSectionIndex(highlightedSettingId)
                                                        if (targetIndex > 0) {
                                                            delay(80L)
                                                            listState.animateScrollToItem(targetIndex)
                                                        } else if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                                                            delay(80L)
                                                            listState.animateScrollToItem(0)
                                                        }
                                                    }
                                                }

                                                LazyColumn(
                                                    state = listState,
                                                    contentPadding = PaddingValues(
                                                        start = NeonSpacing.ScreenHorizontal,
                                                        end = NeonSpacing.ScreenHorizontal,
                                                        top = headerHeightDp + 16.dp,
                                                        bottom = bottomPadding,
                                                    ),
                                                    verticalArrangement = Arrangement.spacedBy(20.dp),
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .safeHorizontalContentPadding(),
                                                ) {
                                                    when (tab) {
                                                        null -> {
                                                            revealingItem(key = "root_profile_hero", contentType = "hero") {
                                                                val downloadCount by viewModel.downloadCount.collectAsStateWithLifecycle()
                                                                val (ytConnected, ytAccountName) = ytAccountSummary
                                                                val displayName = when {
                                                                    session.username.isNotBlank() -> session.username
                                                                    ytConnected && ytAccountName.isNotBlank() -> ytAccountName
                                                                    else -> "Neon Song"
                                                                }
                                                                val effectiveDp = misc.settingsPhotoUri.takeIf { it.isNotBlank() }
                                                                    ?: avatarUrl?.takeIf { it.isNotBlank() }

                                                                SettingsProfileHero(
                                                                    displayName = displayName,
                                                                    effectiveDp = effectiveDp,
                                                                    isYtConnected = ytConnected,
                                                                    isLastFmConnected = isLastFmConnected,
                                                                    isSpotifyConnected = isSpotifyConnected,
                                                                    downloadCount = downloadCount,
                                                                    appVersion = appVersionName(context),
                                                                    currentTrackTitle = null,
                                                                    currentTrackArtist = null,
                                                                    isPlaying = false,
                                                                    onAvatarClick = {
                                                                        settingsPhotoLauncher.launch(
                                                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                                                        )
                                                                    },
                                                                    onOpenDownloads = onOpenDownloads,
                                                                    onOpenYouTube = { activeTab = SettingsTab.YOUTUBE },
                                                                    onOpenLastFm = { activeTab = SettingsTab.LAST_FM },
                                                                    onOpenSpotify = { showSpotifySheet = true },
                                                                )
                                                            }

                                                            revealingItem(key = "root_search_prompt", contentType = "search_prompt", start = 0.18f) {
                                                                SettingsSearchPromptBar(
                                                                    onClick = { isSearchBarVisible = true },
                                                                )
                                                            }

                                                            revealingItem(key = "root_overview_tiles", contentType = "settings_group", start = 0.32f) {
                                                                val downloadCount by viewModel.downloadCount.collectAsStateWithLifecycle()
                                                                val audioTrailing = if (misc.preferLosslessStreaming && (misc.wifiStreamingQuality in listOf(6, 7, 27, 28) || misc.cellularStreamingQuality in listOf(6, 7, 27, 28))) {
                                                                    "Lossless"
                                                                } else {
                                                                    "Standard"
                                                                }
                                                                val themeTrailing = if (theme.fullDarkAmoled) "Full Dark AMOLED" else when (theme.themeMode) {
                                                                    ThemeMode.AMOLED -> "AMOLED"
                                                                    ThemeMode.DARK -> "Dark"
                                                                    ThemeMode.LIGHT -> "Light"
                                                                    ThemeMode.SYSTEM -> "System"
                                                                }

                                                                SettingsOverviewTiles(
                                                                    audioQuality = audioTrailing,
                                                                    themeName = themeTrailing,
                                                                    downloadCount = downloadCount,
                                                                    onOpenTab = { activeTab = it },
                                                                    onDownloads = onOpenDownloads,
                                                                )
                                                            }

                                                            revealingItem(key = "root_quick_shortcuts", contentType = "quick_shortcuts", start = 0.44f) {
                                                                SettingsQuickShortcutsRow(
                                                                    onShortcutClick = { entry ->
                                                                        activeTab = entry.parentTab
                                                                        highlightedSettingId = entry.id
                                                                    },
                                                                )
                                                            }

                                                            item(key = "root_library_services_section", contentType = "settings_group") {
                                                                val (ytConnected, ytAccountName) = ytAccountSummary
                                                                SettingsGlassSection(title = "Services & modules", edgeToEdge = true) {
                                                                    SettingsGroup(rowCount = 7) { index, position ->
                                                                        when (index) {
                                                                            6 -> SettingsActionCard(
                                                                                icon = Icons.Filled.Tv,
                                                                                iconContainer = MaterialTheme.colorScheme.primaryContainer,
                                                                                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                                title = "TV remote",
                                                                                subtitle = "Send music to Neon Song TV and control the queue",
                                                                                onClick = onOpenTelevision,
                                                                                position = position,
                                                                                isHighlighted = highlightedSettingId == "services.tv",
                                                                            )
                                                                            5 -> SettingsActionCard(
                                                                                icon = Icons.Filled.CloudSync,
                                                                                iconContainer = MaterialTheme.colorScheme.primaryContainer,
                                                                                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                                title = "Desktop sync",
                                                                                subtitle = "Pair on Wi-Fi, control playback and merge libraries",
                                                                                onClick = onOpenDesktop,
                                                                                position = position,
                                                                                isHighlighted = highlightedSettingId == "services.desktop",
                                                                            )
                                                                            0 -> SettingsActionCard(
                                                                                icon = Icons.Filled.Extension,
                                                                                iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                                                                                iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                                                title = stringResource(R.string.settings_modules_title),
                                                                                subtitle = stringResource(R.string.settings_modules_sub),
                                                                                onClick = onOpenModules,
                                                                                position = position,
                                                                                isHighlighted = (highlightedSettingId == "services.modules" || highlightedSettingId == "library.modules"),
                                                                            )
                                                                            1 -> SettingsActionCard(
                                                                                icon = Icons.AutoMirrored.Filled.QueueMusic,
                                                                                iconContainer = Color(0xFF1DB954).copy(alpha = 0.16f),
                                                                                iconTint = Color(0xFF1DB954),
                                                                                iconContent = { SettingsBrandBadge(SettingsBrandLogo.SPOTIFY) },
                                                                                title = "Spotify",
                                                                                subtitle = "Liked Songs & playlists sync",
                                                                                trailingValue = if (isSpotifyConnected) "Connected" else null,
                                                                                onClick = { showSpotifySheet = true },
                                                                                position = position,
                                                                                isHighlighted = (highlightedSettingId == "services.spotify"),
                                                                            )
                                                                            2 -> SettingsActionCard(
                                                                                icon = Icons.Filled.CloudSync,
                                                                                iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                                                                                iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                                                iconContent = { SettingsBrandBadge(SettingsBrandLogo.YOUTUBE_MUSIC) },
                                                                                title = "YouTube Music",
                                                                                subtitle = if (ytConnected) ytAccountName else "Connect account & mirror library",
                                                                                trailingValue = if (ytConnected) "Synced" else null,
                                                                                onClick = { activeTab = SettingsTab.YOUTUBE },
                                                                                position = position,
                                                                            )
                                                                            3 -> SettingsActionCard(
                                                                                icon = Icons.Filled.Album,
                                                                                iconContainer = MaterialTheme.colorScheme.primaryContainer,
                                                                                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                                iconContent = { SettingsBrandBadge(SettingsBrandLogo.LAST_FM) },
                                                                                title = "Last.fm",
                                                                                subtitle = if (isLastFmConnected) session.username else "Scrobbling & listening stats",
                                                                                trailingValue = if (isLastFmConnected) "Active" else null,
                                                                                onClick = { activeTab = SettingsTab.LAST_FM },
                                                                                position = position,
                                                                            )
                                                                            else -> SettingsActionCard(
                                                                                icon = Icons.Filled.Headphones,
                                                                                iconContainer = Color(0xFF5865F2).copy(alpha = 0.16f),
                                                                                iconTint = Color(0xFF5865F2),
                                                                                iconContent = { SettingsBrandBadge(SettingsBrandLogo.DISCORD) },
                                                                                title = "Discord",
                                                                                subtitle = if (discordEnabled) discordStatus.detail else "Rich Presence paused",
                                                                                trailingValue = when {
                                                                                    !discordEnabled -> "Off"
                                                                                    discordStatus.phase == com.neonsong.app.presence.DiscordConnectionPhase.CONNECTED -> "Live"
                                                                                    else -> "On"
                                                                                },
                                                                                onClick = { activeTab = SettingsTab.DISCORD },
                                                                                position = position,
                                                                                isHighlighted = (highlightedSettingId == "services.discord" || highlightedSettingId == "services.discord_status"),
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                            }

                                                            item(key = "root_system_section", contentType = "settings_group") {
                                                                SettingsGlassSection(title = "System", edgeToEdge = true) {
                                                                    SettingsGroup(rowCount = 2) { index, position ->
                                                                        when (index) {
                                                                            0 -> SettingsActionCard(
                                                                                icon = Icons.Filled.Backup,
                                                                                iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                                                                                iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                                                title = "Data & Storage",
                                                                                subtitle = "Backup, restore, cache & reset",
                                                                                onClick = { activeTab = SettingsTab.DATA_BACKUP },
                                                                                position = position,
                                                                            )
                                                                            else -> SettingsActionCard(
                                                                                icon = Icons.Filled.AutoAwesome,
                                                                                iconContainer = MaterialTheme.colorScheme.primaryContainer,
                                                                                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                                iconContent = { SettingsBrandBadge(SettingsBrandLogo.NEON_SONG) },
                                                                                title = "About",
                                                                                subtitle = "Language, diagnostics & updates",
                                                                                trailingValue = if (updateInfo.isUpdateAvailable) {
                                                                                    "Update"
                                                                                } else {
                                                                                    "v${appVersionName(context)}"
                                                                                },
                                                                                onClick = { activeTab = SettingsTab.ABOUT },
                                                                                position = position,
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }

                                                        SettingsTab.AUDIO -> {
                                                            item(key = "audio_live_preview", contentType = "live_preview") {
                                                                SettingsLivePreviewHost(
                                                                    previewTab = SettingsTab.AUDIO,
                                                                    viewModel = viewModel,
                                                                    musicPlayer = musicPlayer,
                                                                    themeUiState = theme,
                                                                    misc = misc,
                                                                    isolateSongPalette = isolateSongPalette,
                                                                    onToggleIsolateSongPalette = { isolateSongPalette = !isolateSongPalette },
                                                                    onOpenEqualizer = { showEqSheet = true },
                                                                    backdrop = null,
                                                                )
                                                                SettingsSectionTiles(SettingsTab.AUDIO) { index ->
                                                                    scrollScope.launch { listState.animateScrollToItem(index) }
                                                                }
                                                            }
                                                            settingsAudioItems(
                                                                viewModel = viewModel,
                                                                misc = misc,
                                                                highlightedSettingId = highlightedSettingId,
                                                                isBatteryOptimizationIgnored = isBatteryOptimizationIgnored,
                                                                context = context,
                                                                onOpenAudioQuality = { showAudioQualityScreen = true },
                                                                onOpenWorkerEndpoint = { showWorkerEndpoint = true },
                                                                onOpenLoudnessDialog = { showLoudnessDialog = true },
                                                                onOpenEqSheet = { showEqSheet = true },
                                                                onOpenClarityPresetDialog = { showClarityPresetDialog = true },
                                                                onOpenAutoEq = { showAutoEq = true },
                                                            )
                                                        }

                                                        SettingsTab.APPEARANCE -> {
                                                            item(key = "appearance_live_preview", contentType = "live_preview") {
                                                                SettingsLivePreviewHost(
                                                                    previewTab = SettingsTab.APPEARANCE,
                                                                    viewModel = viewModel,
                                                                    musicPlayer = musicPlayer,
                                                                    themeUiState = theme,
                                                                    misc = misc,
                                                                    isolateSongPalette = isolateSongPalette,
                                                                    onToggleIsolateSongPalette = { isolateSongPalette = !isolateSongPalette },
                                                                    onOpenEqualizer = { showEqSheet = true },
                                                                    backdrop = null,
                                                                )
                                                                SettingsSectionTiles(SettingsTab.APPEARANCE) { index ->
                                                                    scrollScope.launch { listState.animateScrollToItem(index) }
                                                                }
                                                            }
                                                            settingsAppearanceItems(
                                                                viewModel = viewModel,
                                                                theme = theme,
                                                                misc = misc,
                                                                highlightedSettingId = highlightedSettingId,
                                                                onOpenHomeSections = { activeTab = SettingsTab.HOME_SECTIONS },
                                                                onPickAppLogo = pickAppLogo,
                                                                onPickSettingsPhoto = {
                                                                    runCatching {
                                                                        settingsPhotoLauncher.launch(
                                                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                                                        )
                                                                    }.onFailure { viewModel.showToast("No image picker is available") }
                                                                },
                                                                onOpenPlayerFaceStyleSheet = { showPlayerFaceStyleSheet = true },
                                                                onOpenLyricsAnimationSheet = { showLyricsAnimationSheet = true },
                                                                onOpenLyricsProviderDialog = { showLyricsProviderDialog = true },
                                                                onOpenLyricsOffsetDialog = { showLyricsOffsetDialog = true },
                                                                onOpenLyricsSizeDialog = { showLyricsSizeDialog = true },
                                                            )
                                                        }

                                                        SettingsTab.YOUTUBE -> settingsYouTubeItems(
                                                            viewModel = viewModel,
                                                            misc = misc,
                                                            highlightedSettingId = highlightedSettingId,
                                                            onOpenYouTubeLogin = onOpenYouTubeLogin,
                                                            onDisconnectConfirm = { showYtDisconnectConfirm = true },
                                                            onOpenYtChannelSheet = {
                                                                viewModel.loadYtChannels()
                                                                showYtChannelSheet = true
                                                            },
                                                            onOpenYouTubeImport = onOpenYouTubeImport,
                                                            onOpenSyncPlaylistsSheet = { showSyncPlaylistsSheet = true },
                                                            onOpenYtLibraryVisibilitySheet = { showYtLibraryVisibilitySheet = true },
                                                        )

                                                        SettingsTab.LAST_FM -> settingsLastFmItems(
                                                            viewModel = viewModel,
                                                            session = session,
                                                            avatarUrl = avatarUrl,
                                                            isLastFmConnected = isLastFmConnected,
                                                            lastFmConnecting = lastFmConnecting,
                                                            lastFmAuthUrl = lastFmAuthUrl,
                                                            hasApiKey = hasApiKey,
                                                            highlightedSettingId = highlightedSettingId,
                                                            context = context,
                                                        )

                                                        SettingsTab.DISCORD -> settingsDiscordItems(
                                                            viewModel = viewModel,
                                                            highlightedSettingId = highlightedSettingId,
                                                            context = context,
                                                        )

                                                        SettingsTab.LIBRARY -> settingsLibraryItems(
                                                            viewModel = viewModel,
                                                            misc = misc,
                                                            state = state,
                                                            isSpotifyConnected = isSpotifyConnected,
                                                            highlightedSettingId = highlightedSettingId,
                                                            onOpenHomeSections = { activeTab = SettingsTab.HOME_SECTIONS },
                                                            onOpenExcludedSongs = onOpenExcludedSongs,
                                                            onOpenSpotifySheet = { showSpotifySheet = true },
                                                            onOpenYouTubeImport = onOpenYouTubeImport,
                                                            onOpenExternalImport = onOpenExternalImport,
                                                            onLaunchCsvPicker = {
                                                                runCatching {
                                                                    csvPickerLauncher.launch(
                                                                        arrayOf(
                                                                            "text/*",
                                                                            "text/csv",
                                                                            "application/csv",
                                                                            "audio/x-mpegurl",
                                                                            "application/x-mpegurl",
                                                                            "application/vnd.apple.mpegurl",
                                                                            "*/*",
                                                                        ),
                                                                    )
                                                                }.onFailure { viewModel.showToast("No file picker is available") }
                                                            },
                                                            onOpenModules = onOpenModules,
                                                        )

                                                        SettingsTab.HOME_SECTIONS -> settingsHomeSectionsItems(
                                                            viewModel = viewModel,
                                                            misc = misc,
                                                        )

                                                        SettingsTab.DATA_BACKUP -> settingsDataBackupItems(
                                                            viewModel = viewModel,
                                                            exclusionCount = state.recommendationExclusionCount,
                                                            highlightedSettingId = highlightedSettingId,
                                                            onLaunchBackup = {
                                                                runCatching { backupLauncher.launch("neonsong-backup-${System.currentTimeMillis()}.json") }
                                                                    .onFailure { viewModel.showToast("No file picker is available") }
                                                            },
                                                            onLaunchRestore = {
                                                                runCatching { restoreLauncher.launch(arrayOf("*/*")) }
                                                                    .onFailure { viewModel.showToast("No file picker is available") }
                                                            },
                                                        )

                                                        SettingsTab.ABOUT -> settingsAboutItems(
                                                            viewModel = viewModel,
                                                            currentLanguage = currentLanguage,
                                                            highlightedSettingId = highlightedSettingId,
                                                            context = context,
                                                            onOpenLanguageDialog = { showLanguageDialog = true },
                                                            onOpenUpdateUrlDialog = { showUpdateUrlDialog = true },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }.map { it.measure(constraints) }

                            layout(constraints.maxWidth, constraints.maxHeight) {
                                bodyPlaceables.forEach { it.placeRelative(0, 0) }
                                searchBarPlaceables.forEach { it.placeRelative(0, 0) }
                                headerPlaceables.forEach { it.placeRelative(0, 0) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showWorkerEndpoint) {
        WorkerEndpointDialog(
            initialUrl = misc.neonGatewayCustomUrl,
            onSave = {
                viewModel.setNeonGatewayCustomUrl(it)
                showWorkerEndpoint = false
            },
            onDismiss = { showWorkerEndpoint = false },
        )
    }

    SettingsAudioDialogsAndSheets(
        viewModel = viewModel,
        misc = misc,
        showEqSheet = showEqSheet,
        onDismissEqSheet = { showEqSheet = false },
        onOpenAutoEqFromEq = { showAutoEq = true },
        showAutoEq = showAutoEq,
        onDismissAutoEq = { showAutoEq = false },
        showLoudnessDialog = showLoudnessDialog,
        onDismissLoudnessDialog = { showLoudnessDialog = false },
        showClarityPresetDialog = showClarityPresetDialog,
        onDismissClarityPresetDialog = { showClarityPresetDialog = false },
    )

    SettingsAccountSyncDialogsAndSheets(
        viewModel = viewModel,
        state = state,
        showYtDisconnectConfirm = showYtDisconnectConfirm,
        onDismissYtDisconnectConfirm = { showYtDisconnectConfirm = false },
        showSyncPlaylistsSheet = showSyncPlaylistsSheet,
        onDismissSyncPlaylistsSheet = { showSyncPlaylistsSheet = false },
        showYtLibraryVisibilitySheet = showYtLibraryVisibilitySheet,
        onDismissYtLibraryVisibilitySheet = { showYtLibraryVisibilitySheet = false },
        showYtChannelSheet = showYtChannelSheet,
        onDismissYtChannelSheet = { showYtChannelSheet = false },
        showYouTubeImportSheet = showYouTubeImportSheet,
        onDismissYouTubeImportSheet = { showYouTubeImportSheet = false },
        showSpotifySheet = showSpotifySheet,
        onDismissSpotifySheet = { showSpotifySheet = false },
        onOpenExternalImport = onOpenExternalImport,
    )

    SettingsGeneralDialogsAndSheets(
        viewModel = viewModel,
        state = state,
        misc = misc,
        currentLanguage = currentLanguage,
        onBack = onBack,
        onLoggedOut = onLoggedOut,
        showUpdateUrlDialog = showUpdateUrlDialog,
        onDismissUpdateUrlDialog = { showUpdateUrlDialog = false },
        showLanguageDialog = showLanguageDialog,
        onDismissLanguageDialog = { showLanguageDialog = false },
        showPlayerFaceStyleSheet = showPlayerFaceStyleSheet,
        onDismissPlayerFaceStyleSheet = { showPlayerFaceStyleSheet = false },
        showLyricsAnimationSheet = showLyricsAnimationSheet,
        onDismissLyricsAnimationSheet = { showLyricsAnimationSheet = false },
        showLyricsProviderDialog = showLyricsProviderDialog,
        onDismissLyricsProviderDialog = { showLyricsProviderDialog = false },
        showLyricsOffsetDialog = showLyricsOffsetDialog,
        onDismissLyricsOffsetDialog = { showLyricsOffsetDialog = false },
        showLyricsSizeDialog = showLyricsSizeDialog,
        onDismissLyricsSizeDialog = { showLyricsSizeDialog = false },
    )

    var lastToast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.toastMessage) {
        val current = state.toastMessage
        if (current != null) {
            lastToast = current
            delay(2800L)
            viewModel.dismissToast()
        }
    }

    AnimatedVisibility(
        visible = state.toastMessage != null,
        enter = fadeIn(tween(180, easing = AppleSearchEaseOut)) +
            slideInVertically(tween(220, easing = AppleSearchEaseOut)) { (it * 0.4f).toInt() },
        exit = fadeOut(tween(160, easing = AppleSearchEaseOut)) +
            slideOutVertically(tween(180, easing = AppleSearchEaseOut)) { (it * 0.4f).toInt() },
        modifier = Modifier
            .fillMaxSize()
            .safeHorizontalContentPadding()
            .padding(
                bottom = 24.dp +
                    LocalMiniPlayerScrollClearance.current +
                    safeDrawingBottomPadding(),
            ),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Surface(
                shape = ExpressivePillShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                tonalElevation = 4.dp,
            ) {
                Text(
                    text = lastToast.orEmpty(),
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun SettingsMainCanvasHost(
    musicPlayer: com.neonsong.app.playback.MusicPlayer,
    listState: LazyListState?,
    rotatingBackgroundEnabled: Boolean,
    backdrop: LayerBackdrop?,
    content: @Composable () -> Unit,
) {
    val playbackState by musicPlayer.chromeState.collectAsStateWithLifecycle()
    val isScrolling by remember(listState) {
        derivedStateOf { listState?.isScrollInProgress == true }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .liquidGlassSource(backdrop),
        contentAlignment = Alignment.TopCenter,
    ) {
        NeonLivingCanvas(
            currentTrack = playbackState.current,
            isPlaying = playbackState.isPlaying,
            isScrolling = isScrolling,
            rotatingBackgroundEnabled = rotatingBackgroundEnabled,
        ) {
            content()
        }
    }
}
