package com.neonsong.app.tv

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.core.contracts.AudioSettingsRepository
import com.neonsong.app.core.contracts.LyricsProvider
import com.neonsong.app.core.contracts.PlaybackController
import com.neonsong.app.core.contracts.QueueController
import com.neonsong.app.core.contracts.ThemeProvider
import com.neonsong.app.data.generate.GeneratedTrack
import com.neonsong.app.data.local.db.DownloadedTrackDao
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.playlist.LikedSongsManager
import com.neonsong.app.data.playlist.PlaylistRepository
import com.neonsong.app.playback.PlayableTrack
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltViewModel
internal class TelevisionLibrary @Inject constructor(
    val playback: PlaybackController,
    val queue: QueueController,
    val theme: ThemeProvider,
    val audio: AudioSettingsRepository,
    val lyrics: LyricsProvider,
    val likes: LikedSongsManager,
    val transfers: TelevisionDownloads,
    private val catalog: InnerTubeMusicApi,
    private val repository: PlaylistRepository,
    downloads: DownloadedTrackDao,
) : ViewModel() {
    private val visible = SharingStarted.WhileSubscribed(5000)
    val playlists = repository.playlists.stateIn(viewModelScope, visible, emptyList())
    val offline = downloads.getAll().map { saved ->
        saved.map {
            PlayableTrack(
                title = it.title, artist = it.artist, artworkUrl = it.artworkUrl, album = it.album,
                playbackUrl = it.mediaStoreUri?.takeIf(String::isNotBlank) ?: Uri.fromFile(File(it.filePath)).toString(),
                durationMs = it.durationMs.takeIf { ms -> ms > 0 },
            )
        }
    }.stateIn(viewModelScope, visible, emptyList())

    var home by mutableStateOf<List<PlayableTrack>>(emptyList())
        private set
    var results by mutableStateOf<List<PlayableTrack>>(emptyList())
        private set
    var query by mutableStateOf("")
    var loading by mutableStateOf(false)
        private set
    var browsingHome by mutableStateOf(true)
        private set
    var message by mutableStateOf("")
        private set
    private var lookup: Job? = null

    init { browse() }

    fun browse(search: String? = null) {
        lookup?.cancel()
        lookup = viewModelScope.launch {
            loading = true
            browsingHome = search == null
            message = ""
            if (search != null) results = emptyList()
            try {
                val rows = if (search == null) {
                    catalog.fetchHomeSongs().ifEmpty { catalog.fetchCharts() }
                } else {
                    catalog.searchSongs(search.trim(), throwOnError = true)
                }
                val tracks = rows.distinctBy { it.videoId }.map { it.playable() }
                if (search == null) home = tracks else results = tracks
                if (search != null && tracks.isEmpty()) message = "No songs found."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (search != null) message = "Could not reach the music catalog."
            } finally {
                loading = false
            }
        }
    }

    fun edit(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                message = ""
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Unable to save that change."
            }
        }
    }

    fun saveResults(title: String) = edit {
        val tracks = results.map { it.generated() }
        repository.save(title.trim(), "", "custom", tracks)
        message = "Saved to your TV library."
    }

    fun reorder(id: Long, from: Int, to: Int) = edit { repository.moveTrack(id, from, to) }

    private fun YouTubeMusicTrack.playable() = PlayableTrack(
        title = title, artist = artist, album = album, artworkUrl = artworkUrl,
        videoId = videoId, durationMs = durationSeconds?.times(1000L),
    )
}

internal fun PlayableTrack.generated() = GeneratedTrack(title, artist, artworkUrl, videoId.orEmpty(), album = album)
