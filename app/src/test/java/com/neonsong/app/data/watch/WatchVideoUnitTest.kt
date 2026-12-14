package com.neonsong.app.data.watch

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.local.MiscSettings
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.music.InnerTubeMusicApi
import com.neonsong.app.data.music.YouTubeMusicTrack
import com.neonsong.app.data.music.YouTubePlaylistResult
import com.neonsong.app.playback.LinkPlaybackResolver
import com.neonsong.app.playback.MusicPlayer
import com.neonsong.app.ui.navigation.AppRouteNavigator
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.Test

class WatchVideoUnitTest {

    @Test
    fun defaultSettings_enablesGeneralYouTubeWatch() {
        val defaults = MiscSettings()
        assertThat(defaults.generalYouTubeVideosEnabled).isTrue()
    }

    @Test
    fun parseYouTubeVideoLink_distinguishesMusicVsGeneralAndParsesTimestamps() {
        val standard = WatchUrlAndTimeUtils.parseYouTubeVideoLink("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1m35s")
        assertThat(standard).isNotNull()
        assertThat(standard!!.videoId).isEqualTo("dQw4w9WgXcQ")
        assertThat(standard.isYouTubeMusicHost).isFalse()
        assertThat(standard.isShortFormUrl).isFalse()
        assertThat(standard.startPositionSeconds).isEqualTo(95L)

        val shortUrl = WatchUrlAndTimeUtils.parseYouTubeVideoLink("https://youtu.be/abcDEF12345?si=xyz")
        assertThat(shortUrl?.videoId).isEqualTo("abcDEF12345")
        assertThat(shortUrl?.isYouTubeMusicHost).isFalse()

        val shorts = WatchUrlAndTimeUtils.parseYouTubeVideoLink("https://youtube.com/shorts/ZxyWV123456?feature=share")
        assertThat(shorts?.videoId).isEqualTo("ZxyWV123456")
        assertThat(shorts?.isShortFormUrl).isTrue()

        val ytMusic = WatchUrlAndTimeUtils.parseYouTubeVideoLink("https://music.youtube.com/watch?v=dQw4w9WgXcQ")
        assertThat(ytMusic?.videoId).isEqualTo("dQw4w9WgXcQ")
        assertThat(ytMusic?.isYouTubeMusicHost).isTrue()

        assertThat(WatchUrlAndTimeUtils.parseYouTubeVideoLink("https://open.spotify.com/track/123")).isNull()
    }

    @Test
    fun sourceSelector_pairsAdaptive4kWithBestAudioAndCapsAutoAt1080p() {
        val bundle = WatchStreamBundle(
            videoId = "carry123456",
            title = "QNA Roast 2026",
            channelName = "CarryMinati",
            durationMs = 900_000L,
            videoStreams = listOf(
                WatchVideoStream(url = "https://v/2160av1", height = 2160, fps = 60, bitrate = 12_000_000, codecs = "av01.0.13M.08", mimeType = "video/mp4", isVideoOnly = true),
                WatchVideoStream(url = "https://v/1080h264", height = 1080, fps = 60, bitrate = 4_500_000, codecs = "avc1.64002a", mimeType = "video/mp4", isVideoOnly = true),
                WatchVideoStream(url = "https://v/720vp9", height = 720, fps = 30, bitrate = 2_000_000, codecs = "vp09.00.31", mimeType = "video/webm", isVideoOnly = true),
                WatchVideoStream(url = "https://v/360mux", height = 360, fps = 30, bitrate = 700_000, codecs = "avc1", mimeType = "video/mp4", isVideoOnly = false),
            ),
            audioStreams = listOf(
                WatchAudioStream(url = "https://a/opus", mimeType = "audio/webm", bitrate = 160_000, isOpus = true),
                WatchAudioStream(url = "https://a/m4a", mimeType = "audio/mp4", bitrate = 128_000, isOpus = false),
            ),
        )

        // Auto mode picks 1080p60 + pairs MP4 video with M4A audio via MergingMediaSource
        val autoSel = WatchPlaybackSourceSelector.selectStreamsForQuality(bundle, preferredHeight = null)
        assertThat(autoSel.videoStream?.height).isEqualTo(1080)
        assertThat(autoSel.isMergingDash).isTrue()
        assertThat(autoSel.audioStream?.url).isEqualTo("https://a/m4a")
        assertThat(autoSel.qualityLabel).isEqualTo("1080p60")

        // Explicit 2160p picks 4K + paired audio
        val sel4k = WatchPlaybackSourceSelector.selectStreamsForQuality(bundle, preferredHeight = 2160)
        assertThat(sel4k.videoStream?.height).isEqualTo(2160)
        assertThat(sel4k.isMergingDash).isTrue()

        // Explicit 360p muxed does not need separate audio merge
        val sel360 = WatchPlaybackSourceSelector.selectStreamsForQuality(bundle, preferredHeight = 360)
        assertThat(sel360.videoStream?.isVideoOnly).isFalse()
        assertThat(sel360.isMergingDash).isFalse()
    }

    @Test
    fun sponsorBlock_parsesSkipsOnceAndRespectsUndo() {
        val raw = """
            [
              {"segment": [12.5, 48.2], "UUID": "u1", "category": "sponsor", "actionType": "skip"},
              {"segment": [300.0, 320.0], "UUID": "u2", "category": "selfpromo", "actionType": "skip"},
              {"segment": [60.0, 90.0], "UUID": "u3", "category": "sponsor", "actionType": "full"}
            ]
        """.trimIndent()

        val parsed = WatchPlaybackSourceSelector.parseSponsorBlockSegments(raw)
        assertThat(parsed).hasSize(2)
        assertThat(parsed[0].displayLabel).isEqualTo("Sponsor")

        val hit = WatchPlaybackSourceSelector.findActiveSponsorSegment(20_000L, parsed, emptySet())
        assertThat(hit?.uuid).isEqualTo("u1")

        // After marking skipped or undone in ignoredSponsorUuids, it will not re-skip in a loop
        val skippedAgain = WatchPlaybackSourceSelector.findActiveSponsorSegment(20_000L, parsed, setOf("u1"))
        assertThat(skippedAgain).isNull()
    }

    @Test
    fun parseDescriptionTimestamps_andInnerTubeSearchJson_workAccurately() {
        val timestamps = WatchUrlAndTimeUtils.parseDescriptionTimestamps(
            description = "00:00 Intro\n04:15 Roast Begins - Big Part\n1:02:10 Q&A Finale",
            maxDurationMs = 4_000_000L,
        )
        assertThat(timestamps).hasSize(3)
        assertThat(timestamps[1].timeMs).isEqualTo((4 * 60 + 15) * 1000L)
        assertThat(timestamps[1].contextTitle).isEqualTo("Roast Begins - Big Part")
        assertThat(timestamps[2].timeMs).isEqualTo((3600 + 2 * 60 + 10) * 1000L)

        val searchJson = """
            {
              "contents": {
                "itemSectionRenderer": {
                  "contents": [
                    {
                      "videoRenderer": {
                        "videoId": "vid12345678",
                        "title": {"runs": [{"text": "CarryMinati New Roast"}]},
                        "ownerText": {"runs": [{"text": "CarryMinati", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCj22tfcQrWG7EMEKS0qLeEg"}}}]},
                        "ownerBadges": [{"metadataBadgeRenderer": {"style": "BADGE_STYLE_TYPE_VERIFIED"}}],
                        "lengthText": {"simpleText": "14:22"},
                        "shortViewCountText": {"simpleText": "5.4M views"},
                        "publishedTimeText": {"simpleText": "2 days ago"}
                      }
                    }
                  ]
                }
              },
              "continuationCommand": {"token": "NEXT_PAGE_TOK"}
            }
        """.trimIndent()

        val page = WatchInnerTubeParser.parseWatchSearchPage(searchJson)
        assertThat(page.items).hasSize(1)
        assertThat(page.items[0].videoId).isEqualTo("vid12345678")
        assertThat(page.items[0].channelName).isEqualTo("CarryMinati")
        assertThat(page.items[0].isVerifiedChannel).isTrue()
        assertThat(page.items[0].durationSeconds).isEqualTo(14 * 60 + 22)
        assertThat(page.continuationToken).isEqualTo("NEXT_PAGE_TOK")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun linkResolver_routesGeneralYouTubeToWatchPlayerWithoutMusicPlaybackWhenEnabled() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val musicPlayer = mockk<MusicPlayer>(relaxed = true)
            val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
            val settingsPrefs = mockk<SettingsPreferences>()
            every { settingsPrefs.settings } returns MutableStateFlow(MiscSettings(generalYouTubeVideosEnabled = true))
            val navigator = AppRouteNavigator()

            val resolver = LinkPlaybackResolver(
                musicPlayer = musicPlayer,
                innerTube = innerTube,
                settingsPreferences = settingsPrefs,
                appRouteNavigator = navigator,
                http = OkHttpClient(),
            )

            resolver.resolveAndPlay("https://youtu.be/dQw4w9WgXcQ")

            val route = navigator.pendingRoute.value
            assertThat(route).startsWith("watch_player/dQw4w9WgXcQ")
            verify(exactly = 0) { musicPlayer.play(any(), any(), any()) }

            // General YouTube playlist link routes to WatchPlaylist instead of MusicPlayer queue
            navigator.consumeRoute()
            resolver.resolveAndPlay("https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf")
            assertThat(navigator.pendingRoute.value).startsWith("watch_playlist/PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf")
            verify(exactly = 0) { musicPlayer.playQueue(any(), any(), any()) }

            // General YouTube channel handle routes to WatchChannel
            navigator.consumeRoute()
            resolver.resolveAndPlay("https://www.youtube.com/@CarryMinati")
            assertThat(navigator.pendingRoute.value).startsWith("watch_channel/")
            assertThat(navigator.pendingRoute.value).contains("CarryMinati")

            // music.youtube.com playlist link still routes strictly to MusicPlayer
            coEvery {
                innerTube.fetchPlaylist("https://music.youtube.com/playlist?list=OLAK5uy_music123")
            } returns YouTubePlaylistResult(
                id = "OLAK5uy_music123",
                title = "Focus Mix",
                tracks = listOf(
                    YouTubeMusicTrack(
                        videoId = "mus12345678",
                        title = "Night Drive",
                        artist = "Artist X",
                    ),
                ),
            )
            navigator.consumeRoute()
            resolver.resolveAndPlay("https://music.youtube.com/playlist?list=OLAK5uy_music123")
            verify(exactly = 1) { musicPlayer.playQueue(any(), startIndex = 0, sourceLabel = "Focus Mix") }
            assertThat(navigator.pendingRoute.value).isNull()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun parseYouTubePlaylistId_andChannelTarget_coverHandlesChannelIdsAndIgnoredHosts() {
        assertThat(WatchUrlAndTimeUtils.parseYouTubePlaylistId("https://www.youtube.com/playlist?list=WL")).isEqualTo("WL")
        assertThat(WatchUrlAndTimeUtils.parseYouTubePlaylistId("https://www.youtube.com/playlist?list=PL_test-123")).isEqualTo("PL_test-123")
        // Video URLs carrying &list= prioritize direct video playback rather than opening a playlist page
        assertThat(WatchUrlAndTimeUtils.parseYouTubePlaylistId("https://youtu.be/abcDEF12345?list=PL_test-123")).isNull()
        assertThat(WatchUrlAndTimeUtils.parseYouTubePlaylistId("https://music.youtube.com/playlist?list=PL_music")).isNull()

        val handleTarget = WatchUrlAndTimeUtils.parseYouTubeChannelTarget("https://www.youtube.com/@CarryMinati/videos")
        assertThat(handleTarget).isEqualTo("@CarryMinati")
        assertThat(WatchUrlAndTimeUtils.normalizeChannelUrl(handleTarget!!)).isEqualTo("https://www.youtube.com/@CarryMinati")
        assertThat(WatchUrlAndTimeUtils.parseYouTubeChannelTarget("https://www.youtube.com/channel/UCj22tfcQrWG7EMEKS0qLeEg")).isEqualTo("UCj22tfcQrWG7EMEKS0qLeEg")
        assertThat(WatchUrlAndTimeUtils.parseYouTubeChannelTarget("https://music.youtube.com/@Artist")).isNull()

        assertThat(WatchUrlAndTimeUtils.formatUploadDateText("2025-10-24T04:00:07-07:00")).isEqualTo("Oct 24, 2025")
        assertThat(WatchUrlAndTimeUtils.formatUploadDateText("2 days ago")).isEqualTo("2 days ago")
    }

    @Test
    fun parseMixedSearch_subscriptionsFeed_andPlaylistBrowse_parseEntitiesAccurately() {
        val mixedJson = """
            {
              "contents": {
                "itemSectionRenderer": {
                  "contents": [
                    {
                      "channelRenderer": {
                        "channelId": "UC_chan_1",
                        "title": {"simpleText": "CarryMinati"},
                        "canonicalBaseUrl": "/@CarryMinati",
                        "subscriberCountText": {"simpleText": "45M subscribers"},
                        "ownerBadges": [{"metadataBadgeRenderer": {"style": "BADGE_STYLE_TYPE_VERIFIED"}}]
                      }
                    },
                    {
                      "playlistRenderer": {
                        "playlistId": "PL_watch_99",
                        "title": {"simpleText": "Best Podcasts"},
                        "videoCount": "18",
                        "shortBylineText": {"runs": [{"text": "Creator Hub", "navigationEndpoint": {"browseEndpoint": {"browseId": "UC_hub_1"}}}]}
                      }
                    },
                    {
                      "videoRenderer": {
                        "videoId": "vid_987654321",
                        "title": {"runs": [{"text": "Deep Dive Episode 1"}]},
                        "ownerText": {"runs": [{"text": "Creator Hub"}]},
                        "lengthText": {"simpleText": "25:10"}
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val mixed = WatchInnerTubeParser.parseMixedSearchPage(mixedJson)
        assertThat(mixed.entities).hasSize(3)
        val channelEntity = mixed.entities[0] as WatchSearchEntity.Channel
        assertThat(channelEntity.item.channelId).isEqualTo("UC_chan_1")
        assertThat(channelEntity.item.isVerified).isTrue()
        val playlistEntity = mixed.entities[1] as WatchSearchEntity.Playlist
        assertThat(playlistEntity.item.playlistId).isEqualTo("PL_watch_99")
        assertThat(playlistEntity.item.videoCount).isEqualTo(18)
        val videoEntity = mixed.entities[2] as WatchSearchEntity.Video
        assertThat(videoEntity.item.videoId).isEqualTo("vid_987654321")

        val subsJson = """
            {
              "contents": {
                "channelListSubMenuRenderer": {
                  "contents": [
                    {
                      "channelListSubMenuAvatarRenderer": {
                        "accessibility": {"accessibilityData": {"label": "MKBHD"}},
                        "navigationEndpoint": {"browseEndpoint": {"browseId": "UCBJycsmduvYEL83R_U4JriQ"}},
                        "thumbnail": {"thumbnails": [{"url": "https://img/mkbhd.jpg"}]}
                      }
                    }
                  ]
                },
                "richGridRenderer": {
                  "contents": [
                    {
                      "videoRenderer": {
                        "videoId": "mkbhd_vid_01",
                        "title": {"simpleText": "New Tech Review"},
                        "ownerText": {"runs": [{"text": "MKBHD"}]}
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val subs = WatchInnerTubeParser.parseSubscriptionsFeed(subsJson)
        assertThat(subs.channels).hasSize(1)
        assertThat(subs.channels[0].name).isEqualTo("MKBHD")
        assertThat(subs.channels[0].channelId).isEqualTo("UCBJycsmduvYEL83R_U4JriQ")
        assertThat(subs.videos).hasSize(1)
        assertThat(subs.videos[0].videoId).isEqualTo("mkbhd_vid_01")

        val playlistJson = """
            {
              "header": {
                "playlistHeaderRenderer": {
                  "playlistId": "WL",
                  "title": {"simpleText": "Watch later"},
                  "numVideosText": {"runs": [{"text": "2 videos"}]},
                  "ownerText": {"runs": [{"text": "Ansh", "navigationEndpoint": {"browseEndpoint": {"browseId": "UC_ansh"}}}]}
                }
              },
              "contents": {
                "playlistVideoListRenderer": {
                  "contents": [
                    {
                      "playlistVideoRenderer": {
                        "videoId": "wl_vid_1",
                        "title": {"runs": [{"text": "Saved Talk 1"}]},
                        "shortBylineText": {"runs": [{"text": "Speaker A", "navigationEndpoint": {"browseEndpoint": {"browseId": "UC_spk"}}}]},
                        "lengthSeconds": "620"
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val detail = WatchInnerTubeParser.parsePlaylistBrowse(playlistJson, fallbackPlaylistId = "WL")
        assertThat(detail).isNotNull()
        assertThat(detail!!.title).isEqualTo("Watch later")
        assertThat(detail.author).isEqualTo("Ansh")
        assertThat(detail.videos).hasSize(1)
        assertThat(detail.videos[0].videoId).isEqualTo("wl_vid_1")
        assertThat(detail.videos[0].durationSeconds).isEqualTo(620)
    }

    @Test
    fun watchQueueStore_supportsQueueNextPrevEnqueueNextAndAutoPlay() {
        val store = WatchQueueStore()
        val v1 = WatchVideoItem(videoId = "v1", title = "One", channelName = "C1")
        val v2 = WatchVideoItem(videoId = "v2", title = "Two", channelName = "C2")
        val v3 = WatchVideoItem(videoId = "v3", title = "Three", channelName = "C3")

        store.playQueue(listOf(v1, v3), startIndex = 0, sourceTitle = "Test Queue")
        assertThat(store.queueState.value.items).hasSize(2)
        assertThat(store.queueState.value.currentIndex).isEqualTo(0)

        store.enqueueNext(v2)
        assertThat(store.queueState.value.items.map { it.videoId }).containsExactly("v1", "v2", "v3").inOrder()

        val next = store.nextVideo()
        assertThat(next?.videoId).isEqualTo("v2")
        assertThat(store.queueState.value.currentIndex).isEqualTo(1)

        val prev = store.previousVideo()
        assertThat(prev?.videoId).isEqualTo("v1")
        assertThat(store.queueState.value.currentIndex).isEqualTo(0)

        val initialAuto = store.queueState.value.autoPlayNext
        store.toggleAutoPlayNext()
        assertThat(store.queueState.value.autoPlayNext).isEqualTo(!initialAuto)

        // Remove non-current item and clear upcoming queue
        store.removeAt(2)
        assertThat(store.queueState.value.items.map { it.videoId }).containsExactly("v1", "v2").inOrder()
        store.clearUpcoming()
        assertThat(store.queueState.value.items.map { it.videoId }).containsExactly("v1")
    }

    @Test
    fun parseViewCountNumber_andNestedLockupPlaylistThumbnail_workAccurately() {
        assertThat(WatchUrlAndTimeUtils.parseViewCountNumber("1.5M views")).isEqualTo(1_500_000L)
        assertThat(WatchUrlAndTimeUtils.parseViewCountNumber("320K views")).isEqualTo(320_000L)
        assertThat(WatchUrlAndTimeUtils.parseViewCountNumber("12,340")).isEqualTo(12_340L)

        val lockupJson = """
            {
              "contents": {
                "itemSectionRenderer": {
                  "contents": [
                    {
                      "lockupViewModel": {
                        "contentId": "PL_stack_test",
                        "contentType": "LOCKUP_CONTENT_TYPE_PLAYLIST",
                        "contentImage": {
                          "collectionThumbnailViewModel": {
                            "stackThumbnails": [
                              {
                                "thumbnailViewModel": {
                                  "image": {"sources": [{"url": "//i.ytimg.com/vi/abc12345678/hqdefault.jpg"}]}
                                }
                              }
                            ]
                          }
                        },
                        "metadata": {
                          "lockupMetadataViewModel": {
                            "title": {"content": "Curated Mix"},
                            "metadata": {
                              "contentMetadataViewModel": {
                                "metadataRows": [
                                  {"metadataParts": [{"text": {"content": "Ansh"}}]},
                                  {"metadataParts": [{"text": {"content": "14 videos"}}]}
                                ]
                              }
                            }
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val parsed = WatchInnerTubeParser.parseMixedSearchPage(lockupJson)
        assertThat(parsed.entities).hasSize(1)
        val pl = (parsed.entities[0] as WatchSearchEntity.Playlist).item
        assertThat(pl.playlistId).isEqualTo("PL_stack_test")
        assertThat(pl.thumbnailUrl).isEqualTo("https://i.ytimg.com/vi/abc12345678/hqdefault.jpg")
        assertThat(pl.videoCountText).isEqualTo("14 videos")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun portraitShortsQualitySelection_shortsLockupParser_andShortsDeepLink_workCorrectly() = runTest {
        // Vertical 1080x1920 Short has width=1080, height=1920; short edge 1080 <= 1080 keeps HD 1080p!
        val portraitBundle = WatchStreamBundle(
            videoId = "short123456",
            title = "Vertical Clip",
            channelName = "BeastBoyShub",
            durationMs = 45_000L,
            videoStreams = listOf(
                WatchVideoStream(url = "https://v/1080vert", width = 1080, height = 1920, fps = 60, bitrate = 4_000_000, codecs = "avc1", mimeType = "video/mp4", isVideoOnly = true),
                WatchVideoStream(url = "https://v/360vert", width = 360, height = 640, fps = 30, bitrate = 500_000, codecs = "avc1", mimeType = "video/mp4", isVideoOnly = false),
            ),
            audioStreams = listOf(
                WatchAudioStream(url = "https://a/m4a", mimeType = "audio/mp4", bitrate = 128_000, isOpus = false),
            ),
        )
        val selected = WatchPlaybackSourceSelector.selectStreamsForQuality(portraitBundle, preferredHeight = null)
        assertThat(selected.videoStream?.url).isEqualTo("https://v/1080vert")
        assertThat(selected.isMergingDash).isTrue()

        val shortsJson = """
            {
              "contents": {
                "shortsLockupViewModel": {
                  "onTap": {"innertubeCommand": {"reelWatchEndpoint": {"videoId": "sh_abc_1234"}}},
                  "overlayMetadata": {
                    "primaryText": {"content": "Crazy GTA 6 Stunt"},
                    "secondaryText": {"content": "1.2M views"}
                  },
                  "thumbnail": {"sources": [{"url": "//i.ytimg.com/vi/sh_abc_1234/oar2.jpg"}]}
                }
              }
            }
        """.trimIndent()
        val parsed = WatchInnerTubeParser.parseMixedSearchPage(shortsJson)
        assertThat(parsed.entities).hasSize(1)
        val shortItem = (parsed.entities[0] as WatchSearchEntity.Video).item
        assertThat(shortItem.videoId).isEqualTo("sh_abc_1234")
        assertThat(shortItem.isShort).isTrue()
        assertThat(shortItem.title).isEqualTo("Crazy GTA 6 Stunt")
        assertThat(shortItem.thumbnailUrl).isEqualTo("https://i.ytimg.com/vi/sh_abc_1234/oar2.jpg")

        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val musicPlayer = mockk<MusicPlayer>(relaxed = true)
            val innerTube = mockk<InnerTubeMusicApi>(relaxed = true)
            val settingsPrefs = mockk<SettingsPreferences>()
            every { settingsPrefs.settings } returns MutableStateFlow(MiscSettings(generalYouTubeVideosEnabled = true))
            val navigator = AppRouteNavigator()

            val resolver = LinkPlaybackResolver(
                musicPlayer = musicPlayer,
                innerTube = innerTube,
                settingsPreferences = settingsPrefs,
                appRouteNavigator = navigator,
                http = OkHttpClient(),
            )
            resolver.resolveAndPlay("https://youtube.com/shorts/ZxyWV123456")
            assertThat(navigator.pendingRoute.value).startsWith("watch_shorts/ZxyWV123456")
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun communityPostsParser_parsesPollsMultiImagesAndAttachedVideos() {
        val postFeedJson = """
            {
              "contents": {
                "richGridRenderer": {
                  "contents": [
                    {
                      "richItemRenderer": {
                        "content": {
                          "backstagePostThreadRenderer": {
                            "post": {
                              "backstagePostRenderer": {
                                "postId": "UgxPostPoll123",
                                "authorText": {
                                  "runs": [{
                                    "text": "CarryMinati",
                                    "navigationEndpoint": {"browseEndpoint": {"browseId": "UC_carry", "canonicalBaseUrl": "/@CarryMinati"}}
                                  }]
                                },
                                "authorThumbnail": {"thumbnails": [{"url": "//yt3.ggpht.com/carry_avatar.jpg"}]},
                                "publishedTimeText": {"runs": [{"text": "4 hours ago"}]},
                                "contentText": {"runs": [{"text": "Next roast kis topic pe aana chahiye?"}]},
                                "voteCount": {"simpleText": "84K"},
                                "actionButtons": {"commentActionButtonRenderer": {"replyCount": {"simpleText": "3.1K"}}},
                                "backstageAttachment": {
                                  "pollRenderer": {
                                    "totalVotes": {"simpleText": "210K votes"},
                                    "choices": [
                                      {"text": {"runs": [{"text": "Gaming Rage"}]}, "voteRatioIfNotSelected": 0.65, "votePercentageIfNotSelected": {"simpleText": "65%"}},
                                      {"text": {"runs": [{"text": "Reality Shows"}]}, "voteRatioIfNotSelected": 0.35, "votePercentageIfNotSelected": {"simpleText": "35%"}}
                                    ]
                                  }
                                }
                              }
                            }
                          }
                        }
                      }
                    },
                    {
                      "backstagePostRenderer": {
                        "postId": "UgxPostImgs456",
                        "authorText": {"runs": [{"text": "Tech Burner"}]},
                        "publishedTimeText": {"runs": [{"text": "1 day ago"}]},
                        "contentText": {"runs": [{"text": "Behind the scenes setup!"}]},
                        "backstageAttachment": {
                          "postMultiImageRenderer": {
                            "images": [
                              {"backstageImageRenderer": {"image": {"thumbnails": [{"url": "//yt3.ggpht.com/img1.jpg"}]}}},
                              {"backstageImageRenderer": {"image": {"thumbnails": [{"url": "//yt3.ggpht.com/img2.jpg"}]}}}
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val homePage = WatchInnerTubeParser.parseHomeFeedWithPosts(postFeedJson)
        assertThat(homePage.posts).hasSize(2)

        val pollPost = homePage.posts[0]
        assertThat(pollPost.postId).isEqualTo("UgxPostPoll123")
        assertThat(pollPost.authorName).isEqualTo("CarryMinati")
        assertThat(pollPost.authorChannelId).isEqualTo("UC_carry")
        assertThat(pollPost.authorAvatarUrl).isEqualTo("https://yt3.ggpht.com/carry_avatar.jpg")
        assertThat(pollPost.likeCountText).isEqualTo("84K")
        assertThat(pollPost.commentCountText).isEqualTo("3.1K")
        assertThat(pollPost.totalPollVotesText).isEqualTo("210K votes")
        assertThat(pollPost.pollChoices).hasSize(2)
        assertThat(pollPost.pollChoices[0].text).isEqualTo("Gaming Rage")
        assertThat(pollPost.pollChoices[0].votePercentageText).isEqualTo("65%")

        val imgPost = homePage.posts[1]
        assertThat(imgPost.postId).isEqualTo("UgxPostImgs456")
        assertThat(imgPost.images).containsExactly(
            "https://yt3.ggpht.com/img1.jpg",
            "https://yt3.ggpht.com/img2.jpg",
        ).inOrder()

        val channelTabsJson = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [
                    {"tabRenderer": {"title": "Videos", "endpoint": {"browseEndpoint": {"params": "EgZ2aWRlb3M"}}}},
                    {"tabRenderer": {"title": "Posts", "endpoint": {"browseEndpoint": {"params": "EgVwb3N0cw==", "canonicalBaseUrl": "/@CarryMinati/posts"}}}}
                  ]
                }
              }
            }
        """.trimIndent()
        assertThat(WatchInnerTubeParser.extractChannelPostsTabParams(channelTabsJson)).isEqualTo("EgVwb3N0cw==")
        assertThat(WatchInnerTubeParser.cleanHtmlDescription("Randy&apos;s car &amp; &quot;setup&quot;&nbsp;ok"))
            .isEqualTo("Randy's car & \"setup\" ok")
    }

    @Test
    fun watchSessionCoordinator_andQueueSeeding_handleBackgroundMiniPlayerAndAutoPlay() {
        val coordinator = com.neonsong.app.ui.watch.WatchSessionCoordinator()
        assertThat(coordinator.activeMediaSurface.value)
            .isEqualTo(com.neonsong.app.ui.watch.ActiveMediaSurface.NONE)

        coordinator.markWatchActivated("vid_1")
        assertThat(coordinator.activeMediaSurface.value)
            .isEqualTo(com.neonsong.app.ui.watch.ActiveMediaSurface.WATCH)
        assertThat(coordinator.currentVideoId.value).isEqualTo("vid_1")

        // Closing Watch restores MUSIC mini-player if a music track is loaded
        coordinator.markWatchCleared(hasActiveMusicTrack = true)
        assertThat(coordinator.activeMediaSurface.value)
            .isEqualTo(com.neonsong.app.ui.watch.ActiveMediaSurface.MUSIC)

        val store = WatchQueueStore()
        val first = WatchVideoItem(videoId = "v1", title = "First", channelName = "Creator")
        val rel1 = WatchVideoItem(videoId = "v2", title = "Related Next", channelName = "Creator")
        val rel2 = WatchVideoItem(videoId = "v3", title = "Related Two", channelName = "Creator")
        store.playSingle(first)
        assertThat(store.queueState.value.autoPlayNext).isTrue()
        assertThat(store.queueState.value.hasNext).isFalse()

        store.seedRelatedIfSingle(listOf(first, rel1, rel2))
        assertThat(store.queueState.value.hasNext).isTrue()
        assertThat(store.nextVideo()?.videoId).isEqualTo("v2")
    }

    @Test
    fun sourceSelector_prioritizesOriginalAudioOverDubbedAndProtectsZeroSecondStart() {
        val bundle = WatchStreamBundle(
            videoId = "orig_vs_dub",
            title = "Creator Video",
            channelName = "Creator",
            durationMs = 600_000L,
            videoStreams = listOf(
                WatchVideoStream(
                    url = "https://v/1080h264",
                    height = 1080,
                    fps = 30,
                    bitrate = 3_500_000,
                    codecs = "avc1",
                    mimeType = "video/mp4",
                    isVideoOnly = true,
                ),
            ),
            audioStreams = listOf(
                // Auto-dubbed track has higher bitrate — MUST NOT beat original track
                WatchAudioStream(
                    url = "https://a/dub_en",
                    mimeType = "audio/mp4",
                    bitrate = 256_000,
                    isOpus = false,
                    trackId = "en.10",
                    trackName = "English (auto-dubbed)",
                    localeTag = "en",
                    trackKind = WatchAudioTrackKind.DUBBED,
                ),
                WatchAudioStream(
                    url = "https://a/orig_hi",
                    mimeType = "audio/mp4",
                    bitrate = 128_000,
                    isOpus = false,
                    trackId = "hi.4",
                    trackName = "Hindi (original)",
                    localeTag = "hi",
                    trackKind = WatchAudioTrackKind.ORIGINAL,
                ),
            ),
        )

        val defaultSel = WatchPlaybackSourceSelector.selectStreamsForQuality(bundle, preferredHeight = null)
        assertThat(defaultSel.audioStream?.url).isEqualTo("https://a/orig_hi")
        assertThat(defaultSel.audioStream?.isExplicitlyOriginal).isTrue()

        // Manual override can still pick the other track if requested
        val availableTracks = WatchPlaybackSourceSelector.availableAudioTracks(bundle)
        assertThat(availableTracks).hasSize(2)
        assertThat(availableTracks.first().url).isEqualTo("https://a/orig_hi")
        val manualDub = WatchPlaybackSourceSelector.selectStreamsForQuality(
            bundle = bundle,
            preferredHeight = null,
            preferredAudioTrackKey = availableTracks.last().trackKey,
        )
        assertThat(manualDub.audioStream?.url).isEqualTo("https://a/dub_en")

        // SponsorBlock guard: non-sponsor intro at 0:00 must not silently jump ahead on start
        val introAtZero = SponsorSegment(uuid = "intro0", startMs = 0L, endMs = 14_000L, category = "intro")
        val midSponsor = SponsorSegment(uuid = "sp1", startMs = 60_000L, endMs = 95_000L, category = "sponsor")
        assertThat(
            WatchPlaybackSourceSelector.findActiveSponsorSegment(500L, listOf(introAtZero, midSponsor), emptySet()),
        ).isNull()
        assertThat(
            WatchPlaybackSourceSelector.findActiveSponsorSegment(65_000L, listOf(introAtZero, midSponsor), emptySet())?.uuid,
        ).isEqualTo("sp1")
    }

    @Test
    fun parsePlayerPayload_prefersOriginalAudioOverAutoDubbedEvenWhenDubbedMarkedDefault() {
        val playerJson = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {
                "videoId": "vr_test_1",
                "title": "Hindi Roast Video",
                "lengthSeconds": "900",
                "channelId": "UC_creator",
                "author": "CreatorName",
                "shortDescription": "00:00 Start\n02:10 Gameplay"
              },
              "streamingData": {
                "adaptiveFormats": [
                  {
                    "itag": 137,
                    "url": "https://rr1.googlevideo.com/v1080",
                    "mimeType": "video/mp4; codecs=\"avc1.640028\"",
                    "width": 1920,
                    "height": 1080,
                    "fps": 60,
                    "bitrate": 4500000
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1.googlevideo.com/a_dub_en",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 192000,
                    "audioTrack": {"displayName": "English (auto-dubbed)", "id": "en.10", "audioIsDefault": true}
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1.googlevideo.com/a_orig_hi",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 128000,
                    "audioTrack": {"displayName": "Hindi original", "id": "hi.4", "audioIsDefault": false}
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = WatchInnerTubeParser.parsePlayerPayload(
            rawJson = playerJson,
            videoId = "vr_test_1",
            streamHeaders = mapOf("User-Agent" to "VR"),
        )
        assertThat(parsed).isNotNull()
        assertThat(parsed!!.playabilityStatus).isEqualTo("OK")
        assertThat(parsed.videoStreams).hasSize(1)
        assertThat(parsed.audioStreams).hasSize(2)

        val bundle = WatchStreamBundle(
            videoId = "vr_test_1",
            title = parsed.title,
            channelName = parsed.channelName,
            durationMs = parsed.durationMs,
            videoStreams = parsed.videoStreams,
            audioStreams = parsed.audioStreams,
        )
        val sel = WatchPlaybackSourceSelector.selectStreamsForQuality(bundle, preferredHeight = null)
        assertThat(sel.audioStream?.url).isEqualTo("https://rr1.googlevideo.com/a_orig_hi")
        assertThat(sel.audioStream?.trackKind).isEqualTo(WatchAudioTrackKind.ORIGINAL)

        val nextJson = """
            {
              "contents": {
                "twoColumnWatchNextResults": {
                  "results": {
                    "results": {
                      "contents": [
                        {"videoPrimaryInfoRenderer": {"title": {"runs": [{"text": "Recovered Title"}]}, "dateText": {"simpleText": "Nov 26, 2026"}}},
                        {"videoSecondaryInfoRenderer": {"owner": {"videoOwnerRenderer": {"title": {"runs": [{"text": "Recovered Creator", "navigationEndpoint": {"browseEndpoint": {"browseId": "UC_rec"}}}]}, "subscriberCountText": {"simpleText": "152K subscribers"}}}}}
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val nextMeta = WatchInnerTubeParser.parseNextMetadata(nextJson, currentVideoId = "vr_test_1")
        assertThat(nextMeta.videoTitle).isEqualTo("Recovered Title")
        assertThat(nextMeta.channelName).isEqualTo("Recovered Creator")
        assertThat(nextMeta.channelId).isEqualTo("UC_rec")
        assertThat(nextMeta.subscriberCountText).isEqualTo("152K subscribers")
    }
}
