package com.neonsong.app.ui.navigation

import com.neonsong.app.ui.common.NeonLivingCanvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.runtime.remember
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.data.model.AuthState
import com.neonsong.app.ui.auth.AuthViewModel
import com.neonsong.app.ui.auth.LoginScreen
import com.neonsong.app.ui.settings.SettingsScreen
import com.neonsong.app.ui.search.SearchScreen
import com.neonsong.app.ui.discover.DiscoverScreen
import com.neonsong.app.ui.genres.GenresScreen
import com.neonsong.app.ui.shell.MainShell
import com.neonsong.app.ui.common.PredictiveBackScreen
import com.neonsong.app.ui.common.ExpressiveLoadingIndicator
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.genres.GenreExplorer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.stateIn

/** Thin bridge so NeonSongNavHost (a plain composable, no direct Hilt
 *  singleton access) can observe GenreExplorer's pending genre and
 *  navigate — same reasoning as MainShellViewModel's bridge to
 *  MixLauncher. */
@HiltViewModel
class GenreExplorerNavBridge @Inject constructor(genreExplorer: GenreExplorer) : ViewModel() {
    val pendingGenre = genreExplorer.pendingGenre
}

@HiltViewModel
class MixLauncherNavBridge @Inject constructor(val mixLauncher: com.neonsong.app.ui.generate.MixLauncher) : ViewModel()

@HiltViewModel
class ArtistAlbumNavBridge @Inject constructor(val navigator: ArtistAlbumNavigator) : ViewModel()

@HiltViewModel
class AppRouteNavBridge @Inject constructor(val routeNavigator: AppRouteNavigator) : ViewModel()

/**
 * Splash / onboarding gate for the YouTube Music-first flow.
 *
 * Routes to MainShell when ANY onboarding signal is present:
 *  - a Last.fm session (legacy [AuthState.SignedIn]), OR
 *  - a YouTube Music connection (cookies captured via YtMusicAuthManager), OR
 *  - a previously-selected guest mode (account-free).
 * Otherwise routes to Login, which now shows only "Login with YouTube Music"
 * and "Continue as Guest".
 */
@HiltViewModel
class LaunchGateViewModel @Inject constructor(
    authRepository: com.neonsong.app.data.repository.AuthRepository,
    sessionPreferences: com.neonsong.app.data.local.SessionPreferences,
    ytAuthManager: com.neonsong.app.data.ytmusic.YtMusicAuthManager,
) : ViewModel() {
    sealed interface GateTarget {
        data object Loading : GateTarget
        data object Login : GateTarget
        data object MainShell : GateTarget
    }

    val gateTarget: kotlinx.coroutines.flow.StateFlow<GateTarget> =
        kotlinx.coroutines.flow.combine(
            authRepository.authState,
            sessionPreferences.session,
            sessionPreferences.guestMode,
            ytAuthManager.connection,
        ) { authState, session, guestMode, ytConnection ->
            // Wait for DataStore to load before deciding; otherwise every
            // cold start would flash Login.
            if (!session.isLoaded) {
                GateTarget.Loading
            } else if (authState is AuthState.Unknown) {
                GateTarget.Loading
            } else if (authState is AuthState.SignedIn) {
                GateTarget.MainShell
            } else if (guestMode) {
                GateTarget.MainShell
            } else if (ytConnection.isConnected) {
                GateTarget.MainShell
            } else {
                GateTarget.Login
            }
        }.stateIn(
            scope = viewModelScope,
            started = kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000),
            initialValue = GateTarget.Loading,
        )
}

@Composable
fun NeonSongNavHost(
    navController: NavHostController = rememberNavController(),
) {
    val mixNavBridge: MixLauncherNavBridge = hiltViewModel()
    LaunchedEffect(navController, mixNavBridge) {
        mixNavBridge.mixLauncher.pendingSeed.collect { seed ->
            if (seed != null) {
                navController.navigate(Screen.Create.route) {
                    launchSingleTop = true
                }
            }
        }
    }

    val appRouteBridge: AppRouteNavBridge = hiltViewModel()
    LaunchedEffect(navController, appRouteBridge) {
        kotlinx.coroutines.flow.combine(
            appRouteBridge.routeNavigator.pendingRoute,
            navController.currentBackStackEntryFlow,
        ) { pending, entry -> pending to entry.destination.route }
            .collect { (route, currentRoute) ->
                if (route != null && currentRoute != null &&
                    currentRoute != Screen.Splash.route && currentRoute != Screen.Login.route
                ) {
                    if (currentRoute != route) {
                        try {
                            navController.navigate(route) { launchSingleTop = true }
                        } catch (error: IllegalArgumentException) {
                            android.util.Log.w("NavGraph", "Ignoring an unrecognized navigation destination")
                        }
                    }
                    appRouteBridge.routeNavigator.consumeRoute()
                }
            }
    }

    val genreExplorerBridge: GenreExplorerNavBridge = hiltViewModel()
    LaunchedEffect(navController, genreExplorerBridge) {
        genreExplorerBridge.pendingGenre.collect { genre ->
            if (genre != null) {
                navController.navigate(Screen.Genres.route) {
                    launchSingleTop = true
                }
            }
        }
    }

    val navBridge: ArtistAlbumNavBridge = hiltViewModel()
    LaunchedEffect(Unit) {
        navBridge.navigator.events.collect { target ->
            // Drill-down destinations MUST push a fresh back-stack entry every
            // time: launchSingleTop would collapse Artist A -> Artist B (or
            // Album X -> Album Y) into the top entry since they share one
            // destination node, leaving taps on similar artists / more-by
            // albums visibly dead and the detail ViewModel showing stale data.
            // Rapid double-tap dedup already lives in ArtistAlbumNavigator.
            when (target) {
                is ArtistAlbumNavTarget.Artist -> {
                    navController.navigate(Screen.ArtistDetail.createRoute(target.name, target.browseId))
                }
                is ArtistAlbumNavTarget.Album -> {
                    navController.navigate(Screen.AlbumDetail.createRoute(target.title, target.artist, target.browseId))
                }
            }
        }
    }

    val pageEnter = ExpressiveMotion.rememberPageEnter()
    NavHost(
        navController = navController,
        startDestination = Screen.Splash.route,
        enterTransition = { pageEnter },
        exitTransition = { ExpressiveMotion.forwardExit() },
        popEnterTransition = { ExpressiveMotion.backEnter() },
        popExitTransition = { ExpressiveMotion.backExit() },
    ) {

        // Resolves the persisted session BEFORE showing any interactive UI.
        // YouTube Music-first gate: MainShell when Last.fm signed in OR
        // YouTube Music connected OR guest mode was previously selected.
        // This keeps login persistent without flashing Login on cold start.
        composable(
            route = Screen.Splash.route,
            exitTransition = {
                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(210)) +
                    androidx.compose.animation.scaleOut(
                        animationSpec = androidx.compose.animation.core.tween(260, easing = ExpressiveMotion.AppleEaseOut),
                        targetScale = 1.035f,
                    )
            },
        ) {
            val gateViewModel: LaunchGateViewModel = hiltViewModel()
            val gateTarget by gateViewModel.gateTarget.collectAsStateWithLifecycle()

            LaunchedEffect(gateTarget) {
                when (gateTarget) {
                    LaunchGateViewModel.GateTarget.MainShell -> navController.navigate(Screen.MainShell.route) {
                        popUpTo(Screen.Splash.route) { inclusive = true }
                    }
                    LaunchGateViewModel.GateTarget.Login -> navController.navigate(Screen.Login.route) {
                        popUpTo(Screen.Splash.route) { inclusive = true }
                    }
                    LaunchGateViewModel.GateTarget.Loading -> Unit // keep waiting
                }
            }

            LaunchGate()
        }

        composable(
            route = Screen.Login.route,
        ) {
            val authViewModel: AuthViewModel = hiltViewModel()
            val gateViewModel: LaunchGateViewModel = hiltViewModel()
            val gateTarget by gateViewModel.gateTarget.collectAsStateWithLifecycle()
            val webAuthState by authViewModel.webAuthState.collectAsStateWithLifecycle()

            // YouTube Music-first onboarding: any onboarded signal (Last.fm
            // session, YT connection, or guest flag) skips straight to
            // MainShell. YT login returns here via YouTubeLogin's onConnected
            // pop, then this effect immediately forwards to MainShell.
            LaunchedEffect(gateTarget, webAuthState) {
                if (gateTarget == LaunchGateViewModel.GateTarget.MainShell &&
                    webAuthState == com.neonsong.app.ui.auth.WebAuthState.Idle
                ) {
                    navController.navigate(Screen.MainShell.route) {
                        popUpTo(Screen.Login.route) { inclusive = true }
                    }
                }
            }

            val restoreError = (webAuthState as? com.neonsong.app.ui.auth.WebAuthState.Error)?.message
            val restoring = webAuthState == com.neonsong.app.ui.auth.WebAuthState.RestoringBackup
            LoginScreen(
                onLoginWithYouTube = {
                    navController.navigate(Screen.YouTubeLogin.route)
                },
                onContinueAsGuest = {
                    authViewModel.continueAsGuest()
                },
                onRestoreBackupAndSignIn = authViewModel::restoreBackupOnly,
                onDismissError = authViewModel::dismissError,
                errorMessage = restoreError,
                isBusy = restoring,
                onOpenDownloads = {
                    navController.navigate(Screen.Downloads.route)
                },
            )
        }

        // Post-login container: Material3 bottom nav with Home/Generate/
        // Playlists as swipeable tabs. Settings, Search, and Discover are
        // NOT tabs — they're pushed screens reached from Home's top app bar
        // (profile icon / search icon / discover icon), on this same root
        // nav controller, so they can pop back cleanly and (on log out /
        // clear session) return all the way to Login.
        composable(
            route = Screen.MainShell.route,
        ) {
            MainShell(
                onOpenSettings = {
                    navController.navigate(Screen.Settings.route) { launchSingleTop = true }
                },
                onOpenSettingsSection = { section ->
                    navController.navigate("${Screen.Settings.route}?section=$section") { launchSingleTop = true }
                },
                onOpenSearch = {
                    navController.navigate(Screen.Search.route) { launchSingleTop = true }
                },
                onOpenDiscover = { navController.navigate(Screen.Discover.route) },
                onOpenGenres = { navController.navigate(Screen.Genres.route) },
                onOpenFriends = { navController.navigate(Screen.Friends.route) },
                onOpenFriendProfile = { username, displayName, avatarUrl ->
                    navController.navigate(Screen.FriendProfile.createRoute(username, displayName, avatarUrl))
                },
                onOpenPlaylist = { playlistId ->
                    navController.navigate(Screen.PlaylistDetail.createRoute(playlistId))
                },
                onOpenFeedPlaylist = { playlistId, title ->
                    navController.navigate(Screen.FeedPlaylistDetail.createRoute(playlistId, title))
                },
                onOpenGenerator = {
                    navController.navigate(Screen.Create.route) { launchSingleTop = true }
                },
                onOpenNewReleases = {
                    navController.navigate(Screen.NewReleases.route)
                },
                onOpenDownloads = {
                    navController.navigate(Screen.Downloads.route)
                },
                onOpenWatchVideo = { videoId, title, channel, thumb ->
                    navController.navigate(Screen.WatchPlayer.createRoute(videoId, title, channel, thumb))
                },
                onOpenWatchShort = { videoId, title, channel, thumb ->
                    navController.navigate(Screen.WatchShorts.createRoute(videoId, title, channel, thumb))
                },
                onOpenWatchChannel = { channelIdOrUrl, name, avatar ->
                    if (channelIdOrUrl.isNotBlank()) {
                        navController.navigate(Screen.WatchChannel.createRoute(channelIdOrUrl, name, avatar))
                    }
                },
                onOpenWatchPlaylist = { playlistId, title ->
                    if (playlistId.isNotBlank()) {
                        navController.navigate(Screen.WatchPlaylist.createRoute(playlistId, title))
                    }
                },
                onOpenYouTubeLogin = {
                    navController.navigate(Screen.YouTubeLogin.route)
                },
            )
        }

        composable(Screen.Create.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.generate.GenerateScreen(
                    onNavigateToPlaylist = { playlistId ->
                        navController.popBackStack()
                        if (playlistId != null) {
                            navController.navigate(Screen.PlaylistDetail.createRoute(playlistId))
                        }
                    },
                    onBack = { navController.popBackStack() },
                )
            }
        }

        // Friends is a real pushed screen (not a Dialog/ModalBottomSheet) —
        // both of those were tried first and both had the same underlying
        // problem: getting a Compose overlay to genuinely claim the full
        // real window (not just "as tall as its own content measured
        // itself to be", which is all either API reliably guarantees
        // without extra low-level workarounds) turned out to be fragile
        // enough, even after direct fixes, that it kept regressing. A
        // normal NavHost destination gets full-screen sizing for free —
        // every other pushed screen here (Settings, Search, Discover,
        // Genres) already renders correctly edge-to-edge —
        // so Friends now works exactly like those instead of being a
        // special case. It shares Home's own HomeViewModel (scoped to
        // MainShell's back stack entry) rather than getting a fresh one,
        // since the friends list / switch-profile state already lives
        // there and switching profile needs to affect the Home tab
        // underneath once you pop back.
        composable(Screen.Friends.route) { backStackEntry ->
            val parentEntry = remember(backStackEntry) {
                navController.getBackStackEntry(Screen.MainShell.route)
            }
            val homeViewModel: com.neonsong.app.ui.home.HomeViewModel = hiltViewModel(parentEntry)
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.home.FriendsScreen(
                    viewModel = homeViewModel,
                    onBack = { navController.popBackStack() },
                    onOpenFriendProfile = { username, displayName, avatarUrl ->
                        navController.navigate(Screen.FriendProfile.createRoute(username, displayName, avatarUrl))
                    },
                )
            }
        }

        composable(
            route = Screen.FriendProfile.route,
            arguments = listOf(
                androidx.navigation.navArgument("username") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("displayName") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
                androidx.navigation.navArgument("avatarUrl") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val username = backStackEntry.arguments?.getString("username").orEmpty()
            val displayName = backStackEntry.arguments?.getString("displayName")?.takeIf(String::isNotBlank)
            val avatarUrl = backStackEntry.arguments?.getString("avatarUrl")?.takeIf(String::isNotBlank)
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.home.FriendProfileScreen(
                    username = username,
                    initialDisplayName = displayName,
                    initialAvatarUrl = avatarUrl,
                    onBack = { navController.popBackStack() },
                    onOpenArtist = { artistName ->
                        navController.navigate(Screen.ArtistDetail.createRoute(artistName))
                    },
                    onOpenAlbum = { albumTitle, artistName ->
                        navController.navigate(Screen.AlbumDetail.createRoute(albumTitle, artistName))
                    },
                )
            }
        }

        // Every pushed-on-top destination below is wrapped in
        // PredictiveBackScreen so Android's predictive back gesture (drag
        // in from the edge) scales/rounds/dims the screen in real time
        // instead of using a canned pop transition — see its doc comment
        // for exactly what it does and does not animate. The screen's own
        // onBack (its toolbar back button) still pops directly; the wrap
        // only adds the gesture-driven path, it doesn't replace the
        // button's.
        composable(Screen.Genres.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                GenresScreen(
                    onBack = { navController.popBackStack() },
                    onNavigateToPlaylist = {
                        navController.popBackStack()
                        // Playlist tab already re-reads on resume (PlaylistViewModel's
                        // LifecycleResumeEffect), so popping back to MainShell is
                        // sufficient — no separate "switch tab" signal is needed here
                        // since MainShell always shows Playlists as one of its tabs
                        // and the user lands back wherever they left MainShell.
                    },
                )
            }
        }

        composable(
            route = "${Screen.Settings.route}?section={section}",
            arguments = listOf(
                androidx.navigation.navArgument("section") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val initialSection = backStackEntry.arguments?.getString("section")?.takeIf(String::isNotBlank)
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                SettingsScreen(
                    initialSection = initialSection,
                    onBack = { navController.popBackStack() },
                    onLoggedOut = {
                        navController.navigate(Screen.Login.route) {
                            popUpTo(Screen.MainShell.route) { inclusive = true }
                        }
                    },
                    onOpenDownloads = { navController.navigate(Screen.Downloads.route) },
                    onOpenModules = { navController.navigate(Screen.ProviderModules.route) },
                    onOpenDesktop = { navController.navigate(Screen.DesktopRemote.route) },
                    onOpenTelevision = { navController.navigate(Screen.TvRemote.route) },
                    onOpenHomeSections = { navController.navigate(Screen.HomeSections.route) },
                    onOpenExcludedSongs = { navController.navigate(Screen.ExcludedSongs.route) },
                    onOpenYouTubeImport = { navController.navigate(Screen.YouTubeImport.route) },
                    onOpenYouTubeLogin = { navController.navigate(Screen.YouTubeLogin.route) },
                    onOpenExternalImport = { navController.navigate(Screen.ExternalPlaylistImport.route) },
                )
            }
        }

        composable(Screen.YouTubeImport.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.settings.YouTubePlaylistImportScreen(
                    onBack = { navController.popBackStack() },
                    onImportSuccess = {
                        navController.popBackStack()
                    },
                )
            }
        }

        composable(Screen.YouTubeLogin.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.settings.YouTubeLoginScreen(
                    onBack = { navController.popBackStack() },
                    onConnected = { navController.popBackStack() },
                )
            }
        }

        composable(Screen.ExternalPlaylistImport.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.settings.ExternalPlaylistImportScreen(
                    onBack = { navController.popBackStack() },
                    onImportSuccess = { saved ->
                        navController.navigate(Screen.PlaylistDetail.createRoute(saved.id)) {
                            popUpTo(Screen.ExternalPlaylistImport.route) { inclusive = true }
                        }
                    },
                )
            }
        }

        composable(Screen.TvRemote.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.desktop.DesktopRemoteScreen(onBack = { navController.popBackStack() }, tv = true)
            }
        }

        composable(Screen.DesktopRemote.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.desktop.DesktopRemoteScreen(onBack = { navController.popBackStack() })
            }
        }

        composable(Screen.Downloads.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.settings.DownloadsScreen(onBack = { navController.popBackStack() })
            }
        }

        composable(Screen.ProviderModules.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.settings.ModulesScreen(onBack = { navController.popBackStack() })
            }
        }

        composable(Screen.HomeSections.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.settings.HomeSectionsScreen(onBack = { navController.popBackStack() })
            }
        }

        composable(Screen.ExcludedSongs.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.settings.ExcludedSongsScreen(onBack = { navController.popBackStack() })
            }
        }


        composable(Screen.Search.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                SearchScreen(
                    onBack = { navController.popBackStack() },
                    onOpenArtist = { name, browseId ->
                        navController.navigate(Screen.ArtistDetail.createRoute(name, browseId))
                    },
                    onOpenAlbum = { title, artist, browseId ->
                        navController.navigate(Screen.AlbumDetail.createRoute(title, artist, browseId))
                    },
                    onOpenPlaylist = { playlistId ->
                        navController.navigate(Screen.FeedPlaylistDetail.createRoute(playlistId))
                    },
                    onOpenWatchVideo = { videoId, title, channel, thumb ->
                        navController.navigate(Screen.WatchPlayer.createRoute(videoId, title, channel, thumb))
                    },
                )
            }
        }

        composable(Screen.YouTubeWatch.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.watch.YouTubeWatchScreen(
                    onOpenVideo = { videoId, title, channel, thumb ->
                        navController.navigate(Screen.WatchPlayer.createRoute(videoId, title, channel, thumb))
                    },
                    onOpenShort = { videoId, title, channel, thumb ->
                        navController.navigate(Screen.WatchShorts.createRoute(videoId, title, channel, thumb))
                    },
                    onOpenChannel = { channelIdOrUrl, name, avatar ->
                        if (channelIdOrUrl.isNotBlank()) {
                            navController.navigate(Screen.WatchChannel.createRoute(channelIdOrUrl, name, avatar))
                        }
                    },
                    onOpenPlaylist = { playlistId, title ->
                        if (playlistId.isNotBlank()) {
                            navController.navigate(Screen.WatchPlaylist.createRoute(playlistId, title))
                        }
                    },
                    onOpenYouTubeLogin = {
                        navController.navigate(Screen.YouTubeLogin.route)
                    },
                    onBack = { navController.popBackStack() },
                )
            }
        }

        composable(
            route = Screen.WatchPlayer.route,
            arguments = listOf(
                androidx.navigation.navArgument("videoId") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("title") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
                androidx.navigation.navArgument("channel") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
                androidx.navigation.navArgument("thumb") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val videoId = backStackEntry.arguments?.getString("videoId").orEmpty()
            val title = backStackEntry.arguments?.getString("title").orEmpty()
            val channel = backStackEntry.arguments?.getString("channel").orEmpty()
            val thumb = backStackEntry.arguments?.getString("thumb")?.takeIf(String::isNotBlank)
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.watch.WatchPlayerScreen(
                    videoId = videoId,
                    initialTitle = title,
                    initialChannel = channel,
                    initialThumbnailUrl = thumb,
                    onBack = { navController.popBackStack() },
                    onOpenChannel = { channelIdOrUrl, name, avatar ->
                        if (channelIdOrUrl.isNotBlank()) {
                            navController.navigate(Screen.WatchChannel.createRoute(channelIdOrUrl, name, avatar))
                        }
                    },
                )
            }
        }

        composable(
            route = Screen.WatchShorts.route,
            arguments = listOf(
                androidx.navigation.navArgument("videoId") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("title") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
                androidx.navigation.navArgument("channel") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
                androidx.navigation.navArgument("thumb") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val videoId = backStackEntry.arguments?.getString("videoId").orEmpty()
            val title = backStackEntry.arguments?.getString("title").orEmpty()
            val channel = backStackEntry.arguments?.getString("channel").orEmpty()
            val thumb = backStackEntry.arguments?.getString("thumb")?.takeIf(String::isNotBlank)
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.watch.WatchShortsScreen(
                    videoId = videoId,
                    initialTitle = title,
                    initialChannel = channel,
                    initialThumbnailUrl = thumb,
                    onBack = { navController.popBackStack() },
                    onOpenChannel = { channelIdOrUrl, name, avatar ->
                        if (channelIdOrUrl.isNotBlank()) {
                            navController.navigate(Screen.WatchChannel.createRoute(channelIdOrUrl, name, avatar))
                        }
                    },
                    onOpenInStandardPlayer = { vidId, vTitle, vChannel, vThumb ->
                        navController.navigate(Screen.WatchPlayer.createRoute(vidId, vTitle, vChannel, vThumb))
                    },
                )
            }
        }

        composable(
            route = Screen.WatchChannel.route,
            arguments = listOf(
                androidx.navigation.navArgument("channelId") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("name") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
                androidx.navigation.navArgument("avatar") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val channelId = backStackEntry.arguments?.getString("channelId").orEmpty()
            val name = backStackEntry.arguments?.getString("name").orEmpty()
            val avatar = backStackEntry.arguments?.getString("avatar")?.takeIf(String::isNotBlank)
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.watch.ChannelDetailScreen(
                    channelIdOrUrl = channelId,
                    initialName = name,
                    initialAvatarUrl = avatar,
                    onBack = { navController.popBackStack() },
                    onOpenVideo = { video ->
                        val route = if (video.isShort) {
                            Screen.WatchShorts.createRoute(video.videoId, video.title, video.channelName, video.thumbnailUrl)
                        } else {
                            Screen.WatchPlayer.createRoute(video.videoId, video.title, video.channelName, video.thumbnailUrl)
                        }
                        navController.navigate(route)
                    },
                    onOpenShort = { shortVideo ->
                        navController.navigate(
                            Screen.WatchShorts.createRoute(
                                videoId = shortVideo.videoId,
                                title = shortVideo.title,
                                channel = shortVideo.channelName,
                                thumbnailUrl = shortVideo.thumbnailUrl,
                            ),
                        )
                    },
                    onOpenPlaylist = { playlist ->
                        if (playlist.playlistId.isNotBlank()) {
                            navController.navigate(
                                Screen.WatchPlaylist.createRoute(
                                    playlistId = playlist.playlistId,
                                    title = playlist.title,
                                ),
                            )
                        }
                    },
                )
            }
        }

        composable(
            route = Screen.WatchPlaylist.route,
            arguments = listOf(
                androidx.navigation.navArgument("playlistId") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("title") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val playlistId = backStackEntry.arguments?.getString("playlistId").orEmpty()
            val title = backStackEntry.arguments?.getString("title").orEmpty()
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.watch.WatchPlaylistDetailScreen(
                    playlistId = playlistId,
                    initialTitle = title,
                    onBack = { navController.popBackStack() },
                    onOpenVideo = { video ->
                        val route = if (video.isShort) {
                            Screen.WatchShorts.createRoute(
                                videoId = video.videoId,
                                title = video.title,
                                channel = video.channelName,
                                thumbnailUrl = video.thumbnailUrl,
                            )
                        } else {
                            Screen.WatchPlayer.createRoute(
                                videoId = video.videoId,
                                title = video.title,
                                channel = video.channelName,
                                thumbnailUrl = video.thumbnailUrl,
                            )
                        }
                        navController.navigate(route)
                    },
                    onOpenChannel = { channelId, channelName ->
                        if (channelId.isNotBlank()) {
                            navController.navigate(Screen.WatchChannel.createRoute(channelId, channelName))
                        }
                    },
                )
            }
        }

        composable(Screen.Discover.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                DiscoverScreen(onBack = { navController.popBackStack() })
            }
        }

        composable(Screen.NewReleases.route) {
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.newreleases.NewReleasesScreen(
                    onBack = { navController.popBackStack() },
                )
            }
        }

        composable(
            route = Screen.FeedPlaylistDetail.route,
            arguments = listOf(
                androidx.navigation.navArgument("playlistId") {
                    type = androidx.navigation.NavType.StringType
                },
                androidx.navigation.navArgument("title") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val playlistId = backStackEntry.arguments?.getString("playlistId").orEmpty()
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.feed.FeedPlaylistDetailScreen(
                    playlistId = playlistId,
                    initialTitle = backStackEntry.arguments?.getString("title").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
        }

        composable(
            route = Screen.PlaylistDetail.route,
            arguments = listOf(
                androidx.navigation.navArgument("playlistId") {
                    type = androidx.navigation.NavType.LongType
                },
            ),
        ) { backStackEntry ->
            val playlistId = backStackEntry.arguments?.getLong("playlistId") ?: return@composable
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.playlist.PlaylistDetailScreen(
                    playlistId = playlistId,
                    onBack = { navController.popBackStack() },
                    onOpenPlaylist = { newId ->
                        navController.navigate(Screen.PlaylistDetail.createRoute(newId))
                    },
                )
            }
        }

        composable(
            route = Screen.ArtistDetail.route,
            arguments = listOf(
                androidx.navigation.navArgument("artistName") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("browseId") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val artistName = backStackEntry.arguments?.getString("artistName").orEmpty()
            val browseId = backStackEntry.arguments?.getString("browseId")?.takeIf(String::isNotBlank)
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.artist.ArtistDetailScreen(
                    artistName = artistName,
                    browseId = browseId,
                    onBack = { navController.popBackStack() },
                    onOpenAlbum = { title, artist, id ->
                        navController.navigate(Screen.AlbumDetail.createRoute(title, artist, id))
                    },
                    onOpenArtist = { name, id ->
                        navController.navigate(Screen.ArtistDetail.createRoute(name, id))
                    },
                )
            }
        }

        composable(
            route = Screen.AlbumDetail.route,
            arguments = listOf(
                androidx.navigation.navArgument("albumTitle") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("artistName") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
                androidx.navigation.navArgument("browseId") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { backStackEntry ->
            val albumTitle = backStackEntry.arguments?.getString("albumTitle").orEmpty()
            val artistName = backStackEntry.arguments?.getString("artistName").orEmpty()
            val browseId = backStackEntry.arguments?.getString("browseId")?.takeIf(String::isNotBlank)
            PredictiveBackScreen(onBack = { navController.popBackStack() }) {
                com.neonsong.app.ui.album.AlbumDetailScreen(
                    albumTitle = albumTitle,
                    artistName = artistName,
                    browseId = browseId,
                    onBack = { navController.popBackStack() },
                    onOpenArtist = { name, id ->
                        navController.navigate(Screen.ArtistDetail.createRoute(name, id))
                    },
                    onOpenAlbum = { title, artist, id ->
                        navController.navigate(Screen.AlbumDetail.createRoute(title, artist, id))
                    },
                )
            }
        }
    }
}

@Composable
private fun LaunchGate() {
    NeonLivingCanvas(isPlaying = false) {
        ExpressiveLoadingIndicator(modifier = Modifier.align(Alignment.Center))
    }
}
