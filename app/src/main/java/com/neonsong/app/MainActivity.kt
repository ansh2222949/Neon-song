package com.neonsong.app

import android.Manifest
import android.animation.ValueAnimator
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.animation.doOnEnd
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.neonsong.app.playback.OtherAppEffectsMonitor
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.util.AppLocaleManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.neonsong.app.data.repository.LastFmAuthCallbackCoordinator
import com.neonsong.app.ui.navigation.NeonSongNavHost
import com.neonsong.app.ui.navigation.Screen
import com.neonsong.app.ui.player.PlayerHost
import com.neonsong.app.ui.theme.NeonSongTheme
import com.neonsong.app.ui.theme.ThemeViewModel
import com.neonsong.app.data.spotify.SpotifyAuthManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

// Last.fm redirects its Custom Tab to this Activity after approval.
@AndroidEntryPoint
class MainActivity : androidx.fragment.app.FragmentActivity() {

    @Inject
    lateinit var lastFmAuthCallback: LastFmAuthCallbackCoordinator

    @Inject
    lateinit var spotifyAuthManager: SpotifyAuthManager

    @Inject
    lateinit var linkPlaybackResolver: dagger.Lazy<com.neonsong.app.playback.LinkPlaybackResolver>

    @Inject
    lateinit var appRouteNavigator: dagger.Lazy<com.neonsong.app.ui.navigation.AppRouteNavigator>

    @Inject
    lateinit var settingsPreferences: com.neonsong.app.data.local.SettingsPreferences

    @Inject
    lateinit var otherAppEffects: OtherAppEffectsMonitor

    @Inject
    lateinit var appLocaleManager: AppLocaleManager

    @Inject
    lateinit var ytMusicLibraryManager: dagger.Lazy<com.neonsong.app.data.ytmusic.YtMusicLibraryManager>

    @Inject
    lateinit var ytMusicSyncManager: dagger.Lazy<com.neonsong.app.data.ytmusic.YtMusicSyncManager>

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun attachBaseContext(newBase: Context) {
        // FragmentActivity gets no AppCompat locale backport, so pin the
        // selected locale here on every creation (all API levels).
        super.attachBaseContext(AppLocaleManager.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        StartupTrail.mark("activity.onCreate.start")
        // Must be called before super.onCreate() and before setContent().
        val splashScreen = runCatching { installSplashScreen() }
            .onFailure { android.util.Log.e(STARTUP_TAG, "Splash compatibility layer unavailable", it) }
            .getOrNull()
        super.onCreate(savedInstanceState)
        // Start only from a visible activity. The service observes subsequent disable events too.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                settingsPreferences.settings.map { it.otherAppEffectsEnabled }
                    .distinctUntilChanged()
                    .collect { if (it) otherAppEffects.start(this@MainActivity) }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Adopt choices made via system Settings -> App languages so the
            // in-app picker shows the truth. The framework recreates us itself.
            lifecycleScope.launch {
                runCatching { appLocaleManager.syncFromSystemIfNeeded() }
            }
        } else {
            // No framework per-app locales here: recreate once per language
            // change so attachBaseContext re-wraps with the new locale.
            // drop(1) skips the initial emission — recreation never loops.
            lifecycleScope.launch {
                runCatching {
                    settingsPreferences.settings
                        .map { it.appLanguageTag }
                        .distinctUntilChanged()
                        .drop(1)
                        .collect { recreate() }
                }
            }
        }
        runCatching { lastFmAuthCallback.capture(intent) }
            .onFailure { android.util.Log.e(STARTUP_TAG, "Auth callback ignored during startup", it) }
        handleSpotifyAuthIntent(intent)
        handlePlaybackIntent(intent)
        handleNavigationIntent(intent)
        val logoFlight = com.neonsong.app.ui.common.HomeLogoFlight(
            enabled = savedInstanceState == null && splashScreen != null && ValueAnimator.areAnimatorsEnabled(),
        )
        runCatching {
            splashScreen?.setOnExitAnimationListener { provider ->
                runCatching {
                    val splash = provider.view
                    if (!ValueAnimator.areAnimatorsEnabled()) {
                        logoFlight.finished = true
                        provider.remove()
                        return@setOnExitAnimationListener
                    }
                    // Android can supply an icon-less splash after a task or package restart.
                    val icon = launchLogo(splash, runCatching { provider.iconView }.getOrNull())
                    if (icon == null) {
                        logoFlight.finished = true
                        provider.remove()
                        return@setOnExitAnimationListener
                    }
                    // Only the logo gets a temporary layer. Raise contrast as the colour
                    // drains out, then let the first ready screen show through.
                    val matrix = ColorMatrix()
                    val paint = Paint()
                    val canTint = icon.isHardwareAccelerated && icon !is android.view.SurfaceView
                    if (canTint) icon.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
                    ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 420L
                        interpolator = PathInterpolator(0.32f, 0f, 0.35f, 1f)
                        addUpdateListener { animator ->
                            val t = animator.animatedFraction
                            if (canTint) {
                                val ink = (t / 0.72f).coerceAtMost(1f)
                                matrix.setSaturation(1f - ink)
                                val values = matrix.array
                                val contrast = 1f + 1.35f * ink
                                for (row in 0..2) {
                                    val base = row * 5
                                    for (channel in 0..2) values[base + channel] *= contrast
                                    values[base + 4] = 116f * (1f - contrast)
                                }
                                paint.colorFilter = ColorMatrixColorFilter(matrix)
                                icon.setLayerPaint(paint)
                            }
                            val exit = ((t - 0.63f) / 0.37f).coerceIn(0f, 1f)
                            if (exit > 0f) logoFlight.exiting = true
                            icon.scaleX = if (logoFlight.destination.isEmpty) 1f - 0.10f * exit else 1f
                            icon.scaleY = icon.scaleX
                            splash.alpha = 1f - exit
                        }
                        doOnEnd {
                            runCatching { provider.remove() }
                            logoFlight.released = true
                        }
                        start()
                    }
                }.onFailure {
                    logoFlight.finished = true
                    android.util.Log.w(STARTUP_TAG, "Splash exit animation skipped", it)
                    runCatching { provider.remove() }
                }
            }
        }.onFailure {
            logoFlight.finished = true
            android.util.Log.w(STARTUP_TAG, "Splash exit listener unavailable", it)
        }
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = androidx.activity.SystemBarStyle.auto(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                ),
                navigationBarStyle = androidx.activity.SystemBarStyle.auto(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                ),
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                .onFailure { android.util.Log.w(STARTUP_TAG, "Notification permission request skipped", it) }
        }

        setContent {
            val themeViewModel: ThemeViewModel = hiltViewModel()
            val themeState by themeViewModel.uiState.collectAsStateWithLifecycle()

            NeonSongTheme(themeState = themeState) {
                val currentConfig = androidx.compose.ui.platform.LocalViewConfiguration.current
                val customViewConfig = androidx.compose.runtime.remember(currentConfig) {
                    object : androidx.compose.ui.platform.ViewConfiguration by currentConfig {
                        override val touchSlop: Float
                            get() = currentConfig.touchSlop * 1.5f
                        override val minimumTouchTargetSize: androidx.compose.ui.unit.DpSize
                            get() = androidx.compose.ui.unit.DpSize(48.dp, 48.dp)
                    }
                }
                androidx.compose.runtime.CompositionLocalProvider(
                    com.neonsong.app.ui.common.LocalHomeLogoFlight provides logoFlight,
                    androidx.compose.ui.platform.LocalViewConfiguration provides customViewConfig
                ) {
                    val navController = rememberNavController()
                    val backStackEntry by navController.currentBackStackEntryAsState()
                    val hasBottomNavigation = backStackEntry?.destination?.route == Screen.MainShell.route

                    com.neonsong.app.ui.common.HomeLogoHost(logoFlight) {
                        PlayerHost(hasBottomNavigation = hasBottomNavigation) {
                            NeonSongNavHost(navController)
                        }
                    }
                }
            }
        }
        StartupTrail.mark("activity.content.set")
        // First drawn frame: if the process dies between content.set and
        // here, the killer lives in first composition (theme/backdrop/mini
        // player init). Past this point the UI is alive.
        runCatching {
            window.decorView.viewTreeObserver.addOnPreDrawListener(
                object : android.view.ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        runCatching {
                            window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                        }
                        StartupTrail.mark("activity.firstFrame")
                        return true
                    }
                },
            )
        }
    }

    private fun launchLogo(splash: View, systemIcon: View?): View? {
        val brand = com.neonsong.app.ui.common.NeonBrand
        val photo = brand.photo
        if (systemIcon != null && photo == null && brand.AppIconRes == R.drawable.beru_icon_3d) return systemIcon
        val host = splash as? android.view.ViewGroup ?: return systemIcon
        val size = minOf(host.width, host.height, (192f * resources.displayMetrics.density).toInt())
        if (size <= 0) return systemIcon
        val view = android.widget.ImageView(this).apply {
            if (photo != null) setImageBitmap(photo) else setImageResource(brand.AppIconRes)
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setOval(0, 0, size, size)
                }
            }
            clipToOutline = true
            val left = (host.width - size) / 2
            val top = (host.height - size) / 2
            layout(left, top, left + size, top + size)
        }
        host.overlay.add(view)
        systemIcon?.alpha = 0f
        return view
    }

    override fun onStart() {
        super.onStart()
        runCatching { ytMusicLibraryManager.get().onForeground() }
        runCatching { ytMusicSyncManager.get().onForeground() }
    }

    override fun onResume() {
        super.onResume()
    }

    /**
     * Buffered log records are written on a 200ms cadence, so anything logged
     * just before the app leaves the foreground would otherwise sit unwritten
     * until the next launch.
     */
    override fun onStop() {
        super.onStop()
        runCatching { ytMusicSyncManager.get().onBackground() }
        com.neonsong.app.diagnostics.AppLog.flush()
    }

    /**
     * Marks the session as ended on purpose, so the next launch does not report
     * a phantom "ended without a clean-shutdown marker".
     *
     * `isFinishing` excludes configuration changes, which destroy and recreate
     * this activity while the session is plainly still alive.
     */
    override fun onDestroy() {
        if (isFinishing) {
            com.neonsong.app.diagnostics.Diagnostics.markCleanShutdown(this)
        }
        super.onDestroy()
    }

    private fun handlePlaybackIntent(intent: Intent?, newIntent: Boolean = false) {
        if (intent?.action == android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            // Never turn an unidentified external activity intent into a trusted service start.
            // System media-session voice searches also have a separate onPlayFromSearch path.
            if (Build.VERSION.SDK_INT < 35) return
            val source = if (newIntent) currentCaller else initialCaller
            val sourcePackage = source.getPackage() ?: return
            if (!com.neonsong.app.playback.MediaBrowserAccess.allowed(packageManager, sourcePackage, source.uid)) return
            val playbackIntent = com.neonsong.app.playback.PlaybackRequests.create(this, intent.action)
            for (key in listOf(android.app.SearchManager.QUERY, android.provider.MediaStore.EXTRA_MEDIA_TITLE,
                android.provider.MediaStore.EXTRA_MEDIA_ARTIST, android.provider.MediaStore.EXTRA_MEDIA_ALBUM)) {
                intent.getStringExtra(key)?.takeIf { it.length <= 512 }?.let { playbackIntent.putExtra(key, it) }
            }
            androidx.core.content.ContextCompat.startForegroundService(this, playbackIntent)
            return
        }
        val uri = intent?.data
        val host = uri?.host.orEmpty().lowercase()
        val isSupportedMusicLink = intent?.action == Intent.ACTION_VIEW &&
            (uri?.scheme == "http" || uri?.scheme == "https") &&
            (host == "youtube.com" || host == "www.youtube.com" ||
                host == "m.youtube.com" || host == "music.youtube.com" || host == "youtu.be" ||
                host == "open.spotify.com" || host == "spotify.link")
        val hasPlaybackTarget = isSupportedMusicLink || intent?.action == Intent.ACTION_SEND
        if (hasPlaybackTarget) {
            runCatching { linkPlaybackResolver.get().handleIntent(intent) }
        }
    }

    private fun handleNavigationIntent(intent: Intent?) {
        if (intent?.component?.className != "com.neonsong.app.NotificationEntry") return
        val route = when (intent.action) {
            com.neonsong.app.data.download.TrackDownloadManager.ACTION_VIEW_DOWNLOADS -> Screen.Downloads.route
            com.neonsong.app.playback.WatchPlaybackService.ACTION_OPEN_WATCH_PLAYER ->
                intent.getStringExtra(com.neonsong.app.data.download.TrackDownloadManager.EXTRA_NAVIGATE_TO)
                    ?.takeIf { it.length <= 8192 && it.matches(Regex("watch_player/[A-Za-z0-9_-]{11}\\?title=[^&#]*&channel=[^&#]*&thumb=[^&#]*")) }
            else -> null
        }
        if (route != null) appRouteNavigator.get().navigateTo(route)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runCatching { lastFmAuthCallback.capture(intent) }
        handleSpotifyAuthIntent(intent)
        handlePlaybackIntent(intent, newIntent = true)
        handleNavigationIntent(intent)
    }

    private fun handleSpotifyAuthIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW) return
        val isSpotifyScheme = (uri.scheme == "neonsong" && (uri.host == "spotify-auth-callback" || uri.host == "callback")) ||
            (uri.scheme == "com.neonsong.app")
        if (isSpotifyScheme) {
            lifecycleScope.launch {
                runCatching {
                    spotifyAuthManager.handleAuthRedirect(uri)
                }.onFailure {
                    android.util.Log.e(STARTUP_TAG, "Failed to handle Spotify auth redirect", it)
                }
            }
        }
    }

    private companion object {
        const val STARTUP_TAG = "NeonSongStartup"
    }
}
