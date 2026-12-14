package com.neonsong.app.data.lyrics

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class LyricsTranslationServiceTest {

    @Test
    fun ttmlParser_extractsInlineRomanAndTranslationWithoutCorruptingKaraokeSyllables() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body>
                <div>
                  <p begin="00:01.000" end="00:04.500">
                    <span begin="00:01.000" end="00:02.500">Mata </span><span begin="00:02.500" end="00:04.500">ashita</span>
                    <span ttm:role="x-roman">Mata ashita</span>
                    <span ttm:role="x-translation">See you tomorrow</span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val lines = TtmlParser.parse(ttml)
        assertThat(lines).hasSize(1)
        val line = lines.first()
        assertThat(line.text).isEqualTo("Mata ashita")
        assertThat(line.syllables).hasSize(2)
        assertThat(line.syllables.map { it.text }).containsExactly("Mata", "ashita").inOrder()
        assertThat(line.transliteration).isEqualTo("Mata ashita")
        assertThat(line.translation).isEqualTo("See you tomorrow")
    }

    @Test
    fun ttmlParser_extractsKeyedMetadataTransliterationsAndTranslations() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head>
                <metadata>
                  <iTunesMetadata xmlns="http://music.apple.com/lyric-ttml-internal">
                    <transliterations>
                      <transliteration lang="ja-Latn">
                        <text for="L1">Ashita mata ne</text>
                        <text for="L2">Kimi to</text>
                      </transliteration>
                    </transliterations>
                    <translations>
                      <translation lang="en">
                        <text for="L1">See you tomorrow</text>
                        <text for="L2">With you</text>
                      </translation>
                    </translations>
                  </iTunesMetadata>
                </metadata>
              </head>
              <body>
                <div>
                  <p begin="00:05.000" end="00:08.000" itunes:key="L1">明日またね</p>
                  <p begin="00:08.500" end="00:11.000" itunes:key="L2">君と</p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val lines = TtmlParser.parse(ttml)
        assertThat(lines).hasSize(2)
        assertThat(lines[0].text).isEqualTo("明日またね")
        assertThat(lines[0].transliteration).isEqualTo("Ashita mata ne")
        assertThat(lines[0].translation).isEqualTo("See you tomorrow")
        assertThat(lines[1].text).isEqualTo("君と")
        assertThat(lines[1].transliteration).isEqualTo("Kimi to")
        assertThat(lines[1].translation).isEqualTo("With you")
    }

    @Test
    fun romanizeLine_convertsHindiJapaneseKoreanAndSkipsPlainLatin() {
        val service = LyricsTranslationService(OkHttpClient())

        val hindiRoman = service.romanizeLine("मैं घर जा रहा हूँ")
        assertThat(hindiRoman).isEqualTo("Main ghar ja raha hun")

        val hindiLongVowel = service.romanizeLine("मेरा प्यार")
        assertThat(hindiLongVowel).isEqualTo("Mera pyar")

        val japaneseRoman = service.romanizeLine("さよなら また あした")
        assertThat(japaneseRoman).isNotNull()
        assertThat(japaneseRoman!!.lowercase()).contains("sayonara")
        assertThat(japaneseRoman.lowercase()).contains("ashita")

        val koreanRoman = service.romanizeLine("사랑해요")
        assertThat(koreanRoman).isNotNull()
        assertThat(koreanRoman!!.lowercase()).contains("salang")

        assertThat(service.romanizeLine("Dancing in the moonlight")).isNull()
        assertThat(service.romanizeLine("♪")).isNull()
        assertThat(service.romanizeLine("   ")).isNull()
    }

    @Test
    fun detectDominantLanguageCode_picksScriptOrAutodetect() {
        assertThat(
            LyricsTranslationService.detectDominantLanguageCode(listOf("तुम ही हो", "मेरी आशिकी")),
        ).isEqualTo("hi")
        assertThat(
            LyricsTranslationService.detectDominantLanguageCode(listOf("さよなら", "今日")),
        ).isEqualTo("ja")
        assertThat(
            LyricsTranslationService.detectDominantLanguageCode(listOf("사랑해요")),
        ).isEqualTo("ko")
        assertThat(
            LyricsTranslationService.detectDominantLanguageCode(listOf("مرحبا بك")),
        ).isEqualTo("ar")
        assertThat(
            LyricsTranslationService.detectDominantLanguageCode(listOf("Привет мир")),
        ).isEqualTo("ru")
        assertThat(
            LyricsTranslationService.detectDominantLanguageCode(listOf("Hola mi amor")),
        ).isEqualTo("Autodetect")
    }

    @Test
    fun parseMyMemoryResponse_splitsLinesUnescapesEntitiesAndRejectsMisalignedBatches() {
        val okJson = """
            {
              "responseStatus": 200,
              "responseData": {
                "translatedText": "I&#39;m going home\nIt&apos;s &quot;fine&quot;"
              }
            }
        """.trimIndent()
        val parsed = LyricsTranslationService.parseMyMemoryResponse(okJson, expectedLines = 2)
        assertThat(parsed).containsExactly("I'm going home", "It's \"fine\"").inOrder()

        val misaligned = LyricsTranslationService.parseMyMemoryResponse(okJson, expectedLines = 3)
        assertThat(misaligned).isNull()

        val errorJson = """{"responseStatus":429,"responseData":{"translatedText":"rate limit"}}"""
        assertThat(LyricsTranslationService.parseMyMemoryResponse(errorJson, expectedLines = 1)).isNull()
    }

    @Test
    fun translateLines_reusesNativeTranslationAndFallsBackToPerLineWhenBatchMisaligns() = runBlocking {
        val requestsMade = AtomicInteger(0)
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestsMade.incrementAndGet()
                val rawQuery = chain.request().url.queryParameter("q").orEmpty()
                val query = URLDecoder.decode(rawQuery, "UTF-8")
                // Simulate server stripping newline on multi-line batch so single-line fallback triggers
                val translatedText = if (query.contains("\n")) {
                    "collapsed single line"
                } else {
                    "Translated: $query"
                }
                val payload = """
                    {"responseStatus":200,"responseData":{"translatedText":"$translatedText"}}
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val service = LyricsTranslationService(fakeClient)
        val lines = listOf(
            LyricLine(timeMs = 1000L, text = "Hola", translation = "Native Hello"),
            LyricLine(timeMs = 2000L, text = "Buenos días"),
            LyricLine(timeMs = 3000L, text = "Buenas noches"),
        )

        val result = service.translateLines(
            trackKey = "test-track-1",
            lines = lines,
            targetLang = "en",
        )

        assertThat(result.isSuccess).isTrue()
        val map = result.getOrThrow()
        assertThat(map[0]).isEqualTo("Native Hello")
        assertThat(map[1]).isEqualTo("Translated: Buenos días")
        assertThat(map[2]).isEqualTo("Translated: Buenas noches")
        // 1 collapsed batch attempt + 2 fallback single-line calls (line 0 skipped HTTP due to native TTML)
        assertThat(requestsMade.get()).isEqualTo(3)

        // Second call serves directly from in-memory cache with zero extra requests
        val cached = service.translateLines("test-track-1", lines, "en").getOrThrow()
        assertThat(cached).isEqualTo(map)
        assertThat(requestsMade.get()).isEqualTo(3)
    }

    @Test
    fun buildBatches_packsMultipleHindiLinesUnderUtf8ByteCapToMinimizeHttpRequests() {
        val items = listOf(
            0 to "मैं घर जा रहा हूँ",
            1 to "तुम ही हो मेरी आशिकी",
            2 to "दिल की बात सुनो",
            3 to "रात के साये में",
            4 to "सपनों का जहां",
            5 to "मेरा प्यार अमर है",
        )
        val batches = LyricsTranslationService.buildBatches(items)
        // Raw UTF-8 is ~230 bytes, fitting all 6 lines into 1 request instead of 6 separate HTTPS handshakes.
        assertThat(batches).hasSize(1)
        assertThat(batches.first()).hasSize(6)
    }
}
