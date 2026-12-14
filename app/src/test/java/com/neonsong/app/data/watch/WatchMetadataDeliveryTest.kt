package com.neonsong.app.data.watch

import com.neonsong.app.ui.watch.WatchEngineState
import com.neonsong.app.ui.watch.WatchPlayerLoadState
import com.neonsong.app.ui.watch.withMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class WatchMetadataDeliveryTest {
    @Test fun lateMetadataKeepsSelectedQualityAudioAndResumePositionAndIgnoresStaleVideo() {
        val streams = WatchStreamBundle("id", "Title", "Artist")
        val selection = WatchPlaybackSelection(null, null, "live", "original")
        val ready = WatchPlayerLoadState.Ready(streams, selection, 720)
        val playing = WatchEngineState(videoId = "id", loadState = ready, isPlaying = true,
            preferredAudioTrackKey = "original", positionMs = 16_384)
        val metadata = WatchMetadata(WatchInnerTubeParser.ParsedNextMetadata(channelAvatarUrl = "avatar"))
        val enriched = playing.withMetadata("id", metadata)
        assertSame(selection, (enriched.loadState as WatchPlayerLoadState.Ready).selection)
        assertEquals(playing.copy(loadState = ready.copy(bundle = streams.copy(channelAvatarUrl = "avatar"))), enriched)
        assertSame(playing, playing.withMetadata("previous-video", metadata))
    }

    @Test fun playbackIsAvailableBeforeEitherOptionalProviderAndEachUpdateIsCached() = runTest {
        val next = CompletableDeferred<WatchInnerTubeParser.ParsedNextMetadata?>()
        val sponsors = CompletableDeferred<List<SponsorSegment>>()
        val base = WatchStreamBundle("id", "Title", "Artist", hlsUrl = "https://example.test/live",
            chapters = listOf(WatchChapter("Start", 0)), initialLikeStatus = WatchLikeStatus.LIKE)
        val entry = PlayableWatchBundle(base, WatchMetadataRequests(this, { next.await() }, { sponsors.await() }), { true }, { false })
        val delivered = CompletableDeferred<Unit>()
        val ready = entry.current
        assertEquals(base.hlsUrl, ready.hlsUrl)
        assertTrue(ready.initialIsInWatchLater)
        val updates = launch {
            entry.enrich { patch ->
                if (patch.merge(ready).sponsorSegments.isNotEmpty()) delivered.complete(Unit)
            }
        }
        val segment = SponsorSegment("s", 1_000, 2_000, "sponsor")
        sponsors.complete(listOf(segment))
        delivered.await()
        assertEquals(listOf(segment), entry.current.sponsorSegments)
        assertFalse(next.isCompleted)
        val related = WatchVideoItem("other", "Other", "Artist")
        next.complete(WatchInnerTubeParser.ParsedNextMetadata(channelAvatarUrl = "avatar",
            chapters = listOf(WatchChapter("Second", 2_000)), relatedVideos = listOf(related)))
        updates.join()
        val enriched = entry.current
        assertEquals(listOf("Start", "Second"), enriched.chapters.map { it.title })
        assertEquals(listOf(related), enriched.relatedVideos)
        assertEquals("avatar", enriched.channelAvatarUrl)
        assertEquals(ready.initialLikeStatus, enriched.initialLikeStatus)
        assertEquals(ready.hlsUrl, enriched.hlsUrl)
        assertEquals(listOf(segment), enriched.sponsorSegments)
    }

    @Test fun metadataFailurePreservesPlayableBundle() = runTest {
        val streams = WatchStreamBundle("id", "Title", "Artist")
        val entry = PlayableWatchBundle(streams, WatchMetadataRequests(this, { error("offline") }, { error("timeout") }), { false }, { false })
        entry.enrich {}
        assertEquals(streams, entry.current)
    }
}
