package com.neonsong.app.ui.navigation

/**
 * Route constants for the whole app. Declaring the full set up front — even
 * though only [Login] has a screen behind it yet — means NavGraph.kt's
 * shape doesn't change on every future module; each module just adds its
 * composable() block under the route that's already named here.
 */
sealed class Screen(val route: String) {
    data object Splash : Screen("splash")
    data object Login : Screen("login")
    data object MainShell : Screen("main_shell")

    // Bottom-nav swipeable tabs (Home module wires these + the pager together)
    data object Home : Screen("home")
    data object Create : Screen("create")
    data object Playlist : Screen("playlist")

    // Pushed screens, slide-in from the right (matches PAGE_TRANSITIONS in nav.js)
    data object Discover : Screen("discover")
    data object Genres : Screen("genres")
    data object Search : Screen("search")
    data object Settings : Screen("settings")
    data object DesktopRemote : Screen("desktop_remote")
    data object TvRemote : Screen("tv_remote")
    data object Friends : Screen("friends")
    data object Downloads : Screen("downloads")
    data object ProviderModules : Screen("provider_modules")
    data object HomeSections : Screen("home_sections")
    data object ExcludedSongs : Screen("excluded_songs")
    data object YouTubeImport : Screen("youtube_import")
    data object YouTubeLogin : Screen("youtube_login")
    data object ExternalPlaylistImport : Screen("external_playlist_import")
    data object NewReleases : Screen("new_releases")
    data object YouTubeWatch : Screen("youtube_watch")
    data object WatchPlayer : Screen("watch_player/{videoId}?title={title}&channel={channel}&thumb={thumb}") {
        fun createRoute(
            videoId: String,
            title: String? = null,
            channel: String? = null,
            thumbnailUrl: String? = null,
        ): String {
            val encId = encodeArg(videoId)
            val encTitle = encodeArg(title.orEmpty())
            val encChannel = encodeArg(channel.orEmpty())
            val encThumb = encodeArg(thumbnailUrl.orEmpty())
            return "watch_player/$encId?title=$encTitle&channel=$encChannel&thumb=$encThumb"
        }
    }
    data object WatchShorts : Screen("watch_shorts/{videoId}?title={title}&channel={channel}&thumb={thumb}") {
        fun createRoute(
            videoId: String,
            title: String? = null,
            channel: String? = null,
            thumbnailUrl: String? = null,
        ): String {
            val encId = encodeArg(videoId)
            val encTitle = encodeArg(title.orEmpty())
            val encChannel = encodeArg(channel.orEmpty())
            val encThumb = encodeArg(thumbnailUrl.orEmpty())
            return "watch_shorts/$encId?title=$encTitle&channel=$encChannel&thumb=$encThumb"
        }
    }
    data object WatchChannel : Screen("watch_channel/{channelId}?name={name}&avatar={avatar}") {
        fun createRoute(
            channelIdOrUrl: String,
            name: String = "",
            avatarUrl: String? = null,
        ): String {
            val encId = encodeArg(channelIdOrUrl)
            val encName = encodeArg(name)
            val encAvatar = encodeArg(avatarUrl.orEmpty())
            return "watch_channel/$encId?name=$encName&avatar=$encAvatar"
        }
    }
    data object WatchPlaylist : Screen("watch_playlist/{playlistId}?title={title}") {
        fun createRoute(
            playlistId: String,
            title: String? = null,
        ): String {
            val encId = encodeArg(playlistId)
            val encTitle = encodeArg(title.orEmpty())
            return "watch_playlist/$encId?title=$encTitle"
        }
    }
    data object FeedPlaylistDetail : Screen("feed_playlist/{playlistId}?title={title}") {
        fun createRoute(playlistId: String, title: String = ""): String {
            val route = "feed_playlist/${encodeArg(playlistId)}"
            return if (title.isBlank()) route else "$route?title=${encodeArg(title)}"
        }
    }
    data object PlaylistDetail : Screen("playlist_detail/{playlistId}") {
        fun createRoute(playlistId: Long) = "playlist_detail/$playlistId"
    }
    data object ArtistDetail : Screen("artist_detail/{artistName}?browseId={browseId}") {
        fun createRoute(artistName: String, browseId: String? = null): String {
            val encName = encodeArg(artistName)
            val encBrowseId = if (!browseId.isNullOrBlank()) encodeArg(browseId) else ""
            return "artist_detail/$encName?browseId=$encBrowseId"
        }
    }
    data object AlbumDetail : Screen("album_detail/{albumTitle}?artistName={artistName}&browseId={browseId}") {
        fun createRoute(albumTitle: String, artistName: String = "", browseId: String? = null): String {
            val encTitle = encodeArg(albumTitle)
            val encArtist = encodeArg(artistName)
            val encBrowseId = if (!browseId.isNullOrBlank()) encodeArg(browseId) else ""
            return "album_detail/$encTitle?artistName=$encArtist&browseId=$encBrowseId"
        }
    }
    data object FriendProfile : Screen("friend_profile/{username}?displayName={displayName}&avatarUrl={avatarUrl}") {
        fun createRoute(username: String, displayName: String? = null, avatarUrl: String? = null): String {
            val encName = encodeArg(username)
            val encDisplay = if (!displayName.isNullOrBlank()) encodeArg(displayName) else ""
            val encAvatar = if (!avatarUrl.isNullOrBlank()) encodeArg(avatarUrl) else ""
            return "friend_profile/$encName?displayName=$encDisplay&avatarUrl=$encAvatar"
        }
    }

    companion object {
        /**
         * Encodes one route argument (path segment or query value) so names
         * with `/`, `?`, `&` or `#` — e.g. "AC/DC", "Simon & Garfunkel",
         * "What If...?" — can never split the route into extra segments /
         * params (which crashed navigation or opened the wrong page).
         * Navigation decodes the value once on read, so this round-trips.
         */
        fun encodeArg(raw: String): String {
            val encoded = runCatching { android.net.Uri.encode(raw) }.getOrNull()
                ?: java.net.URLEncoder.encode(raw, "UTF-8").replace("+", "%20")
            return encoded
                .replace("/", "%2F")
                .replace("?", "%3F")
                .replace("&", "%26")
                .replace("#", "%23")
        }
    }
}

