package com.neonsong.app.ui.feed

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.feed.FeedData
import com.neonsong.app.data.feed.FeedMix
import com.neonsong.app.data.feed.FeedQuickTile
import com.neonsong.app.data.music.HomeChip
import com.neonsong.app.data.music.HomeShelf
import com.neonsong.app.data.music.HomeShelfItem
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.music.YouTubePlaylistSummary
import org.junit.Test

class MoodChipArtworkResolverTest {
    private val romanceArt = "https://lh3.googleusercontent.com/romance-cover-art"
    private val workoutArt = "https://lh3.googleusercontent.com/workout-cover-art"
    private val podcastArt = "https://lh3.googleusercontent.com/podcast-cover-art"

    @Test
    fun extractFirstShelfArtworkSkipsPlaceholdersAndReturnsRealArtwork() {
        val shelves = listOf(
            HomeShelf(
                title = "Romantic Essentials",
                items = listOf(
                    HomeShelfItem.Track(
                        YouTubeMusicTrack(
                            videoId = "v1",
                            title = "No Art",
                            artist = "Artist",
                            artworkUrl = "",
                        ),
                    ),
                    HomeShelfItem.Playlist(
                        YouTubePlaylistSummary(
                            id = "PL1",
                            title = "Love Ballads",
                            artworkUrl = romanceArt,
                        ),
                    ),
                ),
            ),
        )

        assertThat(MoodChipArtworkResolver.extractFirstShelfArtwork(shelves)).isEqualTo(romanceArt)
    }

    @Test
    fun matchChipArtworkFromFeedMatchesPodcastsRomanticAndWorkoutChips() {
        val chips = listOf(
            HomeChip(title = "Podcasts"),
            HomeChip(title = "Romance"),
            HomeChip(title = "Workout"),
            HomeChip(title = "Focus"),
        )
        val feedData = FeedData(
            nativeShelves = listOf(
                HomeShelf(
                    title = "Top Podcasts for You",
                    items = listOf(
                        HomeShelfItem.Playlist(
                            YouTubePlaylistSummary(
                                id = "PL_POD",
                                title = "Tech Talk Daily Podcast",
                                artworkUrl = podcastArt,
                            ),
                        ),
                    ),
                ),
            ),
            quickTiles = listOf(
                FeedQuickTile(title = "Gym & Workout Pump", artworkUrl = workoutArt),
            ),
            mixes = listOf(
                FeedMix(
                    title = "Romantic Late Night",
                    seed = YouTubeMusicTrack(
                        videoId = "v2",
                        title = "Tum Hi Ho",
                        artist = "Arijit Singh",
                        artworkUrl = romanceArt,
                    ),
                ),
            ),
        )

        val matched = MoodChipArtworkResolver.matchChipArtworkFromFeed(chips, feedData)
        assertThat(matched["podcasts"]).isEqualTo(podcastArt)
        assertThat(matched["romance"]).isEqualTo(romanceArt)
        assertThat(matched["workout"]).isEqualTo(workoutArt)
        assertThat(matched).doesNotContainKey("focus")
    }
}
