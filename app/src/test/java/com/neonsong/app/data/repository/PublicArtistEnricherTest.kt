package com.neonsong.app.data.repository

import androidx.compose.ui.graphics.vector.PathParser
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.model.ArtistLinkPlatform
import com.neonsong.app.ui.artist.OfficialBrandVectorPaths
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class PublicArtistEnricherTest {
    @Test
    fun parseMusicBrainzSearchPrefersExactNameAndExtractsMetadata() {
        val json = """
            {
              "artists": [
                {
                  "id": "mbid-wrong",
                  "name": "Arijit Singh Tribute Band",
                  "score": 96
                },
                {
                  "id": "mbid-real",
                  "name": "Arijit Singh",
                  "type": "Person",
                  "score": 92,
                  "country": "IN",
                  "area": { "name": "India" },
                  "begin-area": { "name": "Jiaganj" },
                  "life-span": { "begin": "1987-04-25", "ended": false }
                }
              ]
            }
        """.trimIndent()

        val match = PublicArtistEnricher.parseMusicBrainzSearch(json, "Arijit Singh")
        assertThat(match).isNotNull()
        assertThat(match!!.mbid).isEqualTo("mbid-real")
        assertThat(match.artistType).isEqualTo("Person")
        assertThat(match.originCountry).isEqualTo("Jiaganj, India")
        assertThat(match.activeYears).isEqualTo("Born 1987")
    }

    @Test
    fun parseMusicBrainzRelsAndWikidataClaimsPrefersPreferredRankAndMergesHandles() {
        val relsJson = """
            {
              "relations": [
                {
                  "type": "youtube",
                  "url": { "resource": "https://www.youtube.com/@Official_ArijitSingh" }
                },
                {
                  "type": "social network",
                  "url": { "resource": "https://twitter.com/arijitsingh" }
                },
                {
                  "type": "wikidata",
                  "url": { "resource": "https://www.wikidata.org/wiki/Q12345" }
                }
              ]
            }
        """.trimIndent()

        val rels = PublicArtistEnricher.parseMusicBrainzRels(relsJson)
        assertThat(rels.wikidataId).isEqualTo("Q12345")
        assertThat(rels.links.map { it.platform }).containsExactly(
            ArtistLinkPlatform.YOUTUBE,
            ArtistLinkPlatform.X,
        )

        val wikidataJson = """
            {
              "entities": {
                "Q12345": {
                  "claims": {
                    "P2003": [
                      {
                        "rank": "deprecated",
                        "mainsnak": { "datavalue": { "value": "oldhandle" } }
                      },
                      {
                        "rank": "normal",
                        "mainsnak": { "datavalue": { "value": "secondaryhandle" } }
                      },
                      {
                        "rank": "preferred",
                        "mainsnak": { "datavalue": { "value": "arijitsingh" } }
                      }
                    ],
                    "P1902": [
                      {
                        "rank": "normal",
                        "mainsnak": { "datavalue": { "value": "4YRxDV8wJFPHPTeXepOstw" } }
                      }
                    ],
                    "P2850": [
                      {
                        "rank": "normal",
                        "mainsnak": { "datavalue": { "value": "484568188" } }
                      }
                    ],
                    "P7085": [
                      {
                        "rank": "normal",
                        "mainsnak": { "datavalue": { "value": "arijitsingh" } }
                      }
                    ],
                    "P2013": [
                      {
                        "rank": "normal",
                        "mainsnak": { "datavalue": { "value": "ArijitSingh" } }
                      }
                    ]
                  },
                  "sitelinks": {
                    "enwiki": { "title": "Arijit Singh" }
                  }
                }
              }
            }
        """.trimIndent()

        val wd = PublicArtistEnricher.parseWikidataEntity(wikidataJson, "Q12345")
        assertThat(wd.enwikiTitle).isEqualTo("Arijit Singh")
        assertThat(wd.hasWebsiteClaim).isFalse()

        val merged = PublicArtistEnricher.mergeExternalLinks(
            wd.links,
            rels.links,
            listOfNotNull(PublicArtistEnricher.buildYouTubeChannelLink("UC1234567890")),
        )
        assertThat(merged.map { it.platform }).containsExactly(
            ArtistLinkPlatform.INSTAGRAM,
            ArtistLinkPlatform.X,
            ArtistLinkPlatform.YOUTUBE,
            ArtistLinkPlatform.SPOTIFY,
            ArtistLinkPlatform.APPLE_MUSIC,
            ArtistLinkPlatform.TIKTOK,
            ArtistLinkPlatform.FACEBOOK,
        ).inOrder()
        assertThat(merged.first { it.platform == ArtistLinkPlatform.INSTAGRAM }.handleOrDomain)
            .isEqualTo("@arijitsingh")
        assertThat(merged.first { it.platform == ArtistLinkPlatform.YOUTUBE }.handleOrDomain)
            .isEqualTo("@Official_ArijitSingh")
    }

    @Test
    fun parseWikidataSearchFiltersToMusicArtistsOnly() {
        val json = """
            {
              "search": [
                {
                  "id": "Q111",
                  "label": "Diljit",
                  "description": "Indian field hockey player"
                },
                {
                  "id": "Q222",
                  "label": "Diljit Dosanjh",
                  "description": "Indian singer, actor, and film producer"
                }
              ]
            }
        """.trimIndent()

        assertThat(PublicArtistEnricher.parseWikidataSearchForMusicQid(json, "Diljit Dosanjh"))
            .isEqualTo("Q222")
    }

    @Test
    fun parseWikipediaSummarySkipsDisambiguationPages() {
        val disambig = """{"type":"disambiguation","extract":"Arijit may refer to multiple people."}"""
        val normal = """{"type":"standard","extract":"Arijit Singh is an Indian playback singer and composer."}"""

        assertThat(PublicArtistEnricher.parseWikipediaSummary(disambig)).isNull()
        assertThat(PublicArtistEnricher.parseWikipediaSummary(normal))
            .isEqualTo("Arijit Singh is an Indian playback singer and composer.")
    }

    @Test
    fun officialBrandVectorPathsParseCleanly() {
        listOf(
            OfficialBrandVectorPaths.X_LOGO_SVG,
            OfficialBrandVectorPaths.SPOTIFY_WAVES_SVG,
            OfficialBrandVectorPaths.TIKTOK_LOGO_SVG,
            OfficialBrandVectorPaths.FACEBOOK_LOGO_SVG,
        ).forEach { svg ->
            val path = PathParser().parsePathString(svg).toPath()
            assertThat(path.getBounds().isEmpty).isFalse()
        }
    }
}
