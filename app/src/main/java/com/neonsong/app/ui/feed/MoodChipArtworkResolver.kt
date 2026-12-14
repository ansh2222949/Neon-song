package com.neonsong.app.ui.feed

import com.neonsong.app.data.artwork.ArtworkNormalizer
import com.neonsong.app.data.feed.FeedData
import com.neonsong.app.data.music.HomeChip
import com.neonsong.app.data.music.HomeShelf
import com.neonsong.app.data.music.HomeShelfItem

internal object MoodChipArtworkResolver {
    private val moodKeywordMap: Map<String, List<String>> = mapOf(
        "podcast" to listOf("podcast", "podcasts", "episode", "episodes", "talk", "show"),
        "podcasts" to listOf("podcast", "podcasts", "episode", "episodes", "talk", "show"),
        "romance" to listOf("romance", "romantic", "love", "heart", "ishq", "pyaar", "mohabbat"),
        "romantic" to listOf("romance", "romantic", "love", "heart", "ishq", "pyaar", "mohabbat"),
        "workout" to listOf("workout", "gym", "fitness", "cardio", "run", "running", "beast", "pump"),
        "relax" to listOf("relax", "chill", "calm", "unplugged", "acoustic", "lofi", "lo-fi", "peace"),
        "energize" to listOf("energize", "energy", "hype", "upbeat", "boost", "power"),
        "feel good" to listOf("feel good", "happy", "uplifting", "good vibes", "sunshine"),
        "focus" to listOf("focus", "study", "instrumental", "concentration", "ambient"),
        "party" to listOf("party", "dance", "club", "dj", "edm"),
        "commute" to listOf("commute", "drive", "driving", "road", "highway"),
        "sleep" to listOf("sleep", "night", "meditation", "dream", "slumber"),
        "sad" to listOf("sad", "heartbreak", "melancholy", "broken"),
    )

    fun chipKey(chip: HomeChip): String = chip.title.trim().lowercase()

    fun extractFirstShelfArtwork(shelves: List<HomeShelf>): String? {
        for (shelf in shelves) {
            for (item in shelf.items) {
                val url = when (item) {
                    is HomeShelfItem.Track -> item.track.artworkUrl
                    is HomeShelfItem.Playlist -> {
                        item.playlist.artworkUrl?.takeIf(ArtworkNormalizer::isRealImage)
                            ?: item.collageArtworkUrls.firstOrNull { ArtworkNormalizer.isRealImage(it) }
                    }
                }
                if (ArtworkNormalizer.isRealImage(url)) return url
            }
        }
        return null
    }

    fun matchChipArtworkFromFeed(chips: List<HomeChip>, feedData: FeedData): Map<String, String> {
        if (chips.isEmpty()) return emptyMap()
        val candidates = collectFeedArtworkCandidates(feedData)
        if (candidates.isEmpty()) return emptyMap()

        val result = LinkedHashMap<String, String>()
        for (chip in chips) {
            val key = chipKey(chip)
            if (key.isEmpty()) continue
            val keywords = keywordsForChip(key)
            val matchedUrl = candidates.firstOrNull { (text, _) ->
                keywords.any { kw -> text.contains(kw) }
            }?.second
            if (matchedUrl != null) {
                result[key] = matchedUrl
            }
        }
        return result
    }

    private fun keywordsForChip(normalizedKey: String): List<String> {
        moodKeywordMap[normalizedKey]?.let { return it }
        val tokens = normalizedKey.split(Regex("[^\\p{Alnum}]+"))
            .filter { it.length >= 3 }
        return if (tokens.isEmpty()) listOf(normalizedKey) else (listOf(normalizedKey) + tokens).distinct()
    }

    private fun collectFeedArtworkCandidates(feedData: FeedData): List<Pair<String, String>> {
        val candidates = mutableListOf<Pair<String, String>>()
        for (shelf in feedData.nativeShelves) {
            val shelfArtwork = extractFirstShelfArtwork(listOf(shelf))
            val shelfText = "${shelf.title} ${shelf.subtitle.orEmpty()} ${shelf.strapline.orEmpty()}".lowercase()
            if (shelfArtwork != null) {
                candidates += shelfText to shelfArtwork
            }
            for (item in shelf.items) {
                when (item) {
                    is HomeShelfItem.Playlist -> {
                        val art = item.playlist.artworkUrl?.takeIf(ArtworkNormalizer::isRealImage)
                            ?: item.collageArtworkUrls.firstOrNull { ArtworkNormalizer.isRealImage(it) }
                        if (art != null) {
                            candidates += "${item.playlist.title} ${item.caption.orEmpty()} $shelfText".lowercase() to art
                        }
                    }
                    is HomeShelfItem.Track -> {
                        val art = item.track.artworkUrl?.takeIf(ArtworkNormalizer::isRealImage)
                        if (art != null) {
                            candidates += "${item.track.title} ${item.track.album.orEmpty()} ${item.caption.orEmpty()} $shelfText".lowercase() to art
                        }
                    }
                }
            }
        }
        for (tile in feedData.quickTiles) {
            val art = tile.artworkUrl?.takeIf(ArtworkNormalizer::isRealImage) ?: continue
            candidates += "${tile.title} ${tile.subtitle.orEmpty()}".lowercase() to art
        }
        for (mix in feedData.mixes) {
            val art = mix.seed.artworkUrl?.takeIf(ArtworkNormalizer::isRealImage) ?: continue
            candidates += "${mix.title} ${mix.seed.title}".lowercase() to art
        }
        for (playlist in feedData.ytSuggestedPlaylists + feedData.newReleases) {
            val art = playlist.artworkUrl?.takeIf(ArtworkNormalizer::isRealImage) ?: continue
            candidates += "${playlist.title} ${playlist.author.orEmpty()}".lowercase() to art
        }
        return candidates
    }
}
