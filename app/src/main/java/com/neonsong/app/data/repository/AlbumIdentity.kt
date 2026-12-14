package com.neonsong.app.data.repository

import com.neonsong.app.data.model.AlbumPageData
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.util.ArtistHelper
import java.text.Normalizer

private val punctuation = Regex("[^\\p{L}\\p{N}\\p{M}]+")
private val soundtrack = Regex(" (?:original (?:motion picture |film )?soundtrack|ost)$")
private fun words(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
    .lowercase().replace(punctuation, " ").trim()

/** A soundtrack can be credited to its composer while the queue names a singer. */
internal class AlbumIdentity(title: String, artist: String, playing: PlayableTrack? = null) {
    private val exact = words(title)
    private val base = exact.replace(soundtrack, "").ifEmpty { exact }
    private val artists = ArtistHelper.splitArtists(artist).map(::words).filter(String::isNotEmpty).toSet()
    private val anchor = playing?.takeIf { sameTitle(it.album) && sameArtist(it.artist) }
    val isSoundtrack = base != exact

    fun sameTitle(value: String?): Boolean {
        val candidate = words(value.orEmpty())
        return exact.isNotEmpty() && (candidate == exact || candidate.replace(soundtrack, "") == base)
    }

    fun sameArtist(value: String?): Boolean =
        artists.isEmpty() || ArtistHelper.splitArtists(value).any { words(it) in artists }

    /** Follow the album link from a verified song so the complete release keeps its original order. */
    fun linkedAlbum(songs: List<YouTubeMusicTrack>): String? {
        val candidates = songs.filter { it.albumBrowseId?.startsWith("MPRE") == true && sameTitle(it.album) }
        val recording = anchor?.videoId?.takeIf { it.isNotBlank() }
        return (candidates.firstOrNull { it.videoId == recording }
            ?: candidates.firstOrNull { sameArtist(it.artist) })?.albumBrowseId
    }

    fun matches(page: AlbumPageData): Boolean {
        if (!sameTitle(page.title)) return false
        if (sameArtist(page.artist) || page.tracks.any { sameArtist(it.artist) }) return true
        return anchor != null && page.tracks.any {
            (!anchor.videoId.isNullOrBlank() && it.videoId == anchor.videoId) ||
                (it.title.isNotBlank() && words(it.title) == words(anchor.title))
        }
    }
}
