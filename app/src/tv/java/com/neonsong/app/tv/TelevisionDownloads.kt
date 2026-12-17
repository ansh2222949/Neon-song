package com.neonsong.app.tv

import com.neonsong.app.data.download.TrackDownloadManager
import com.neonsong.app.playback.PlayableTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

internal sealed interface OfflineState {
    data object Available : OfflineState
    data object Ready : OfflineState
    data object Failed : OfflineState
    data class Saving(val percent: Int, val waiting: Boolean) : OfflineState
}

internal class TelevisionDownloads @Inject constructor(private val manager: TrackDownloadManager) {
    fun observe(track: PlayableTrack): Flow<OfflineState> = flow {
        if (track.playbackUrl != null || manager.isTrackDownloaded(track.title, track.artist)) {
            emit(OfflineState.Available)
            return@flow
        }
        val key = TrackDownloadManager.makeDownloadKey(track.title, track.artist)
        emitAll(manager.downloads.map { jobs ->
            val job = jobs[key]
            when {
                job == null -> OfflineState.Ready
                job.error != null -> OfflineState.Failed
                job.isFinished -> OfflineState.Available
                else -> OfflineState.Saving(job.progressPercent.coerceIn(0, 100), job.isWaitingForConnection)
            }
        }.distinctUntilChanged())
    }

    fun select(track: PlayableTrack, state: OfflineState) {
        if (track.playbackUrl != null) return
        when (state) {
            OfflineState.Ready, OfflineState.Failed -> manager.downloadTrack(
                title = track.title, artist = track.artist, album = track.album, artworkUrl = track.artworkUrl,
                videoId = track.videoId, durationMs = track.durationMs,
            )
            is OfflineState.Saving -> manager.cancelDownload(track.title, track.artist)
            OfflineState.Available -> Unit
        }
    }
}
