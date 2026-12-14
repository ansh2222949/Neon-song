package com.neonsong.app.data.lyrics

import com.neonsong.app.ui.player.splitKaraokeToFit
import com.neonsong.app.ui.player.splitLineSyncToFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuetLyricsParsingTest {

    @Test
    fun `ttml parser maps primary and secondary agents to left and right vocalists`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <head>
                <metadata>
                  <ttm:agent xml:id="v1" type="person" />
                  <ttm:agent xml:id="v2" type="person" />
                  <ttm:agent xml:id="v1000" type="group" />
                </metadata>
              </head>
              <body>
                <div>
                  <p begin="1.0s" end="3.0s" ttm:agent="v1">
                    <span begin="1.0s" end="2.0s">First</span>
                    <span begin="2.0s" end="3.0s">singer</span>
                  </p>
                  <p begin="3.5s" end="5.5s" ttm:agent="v2">
                    <span begin="3.5s" end="4.5s">Second</span>
                    <span begin="4.5s" end="5.5s">singer</span>
                  </p>
                  <p begin="6.0s" end="8.0s" ttm:agent="v1000">
                    <span begin="6.0s" end="8.0s">Together</span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val lines = TtmlParser.parse(ttml)
        assertEquals(3, lines.size)
        assertEquals(0, lines[0].vocalist)
        assertEquals(1, lines[1].vocalist)
        assertEquals(0, lines[2].vocalist)
    }

    @Test
    fun `ttml parser handles headerless v2 before v1 correctly`() {
        val ttml = """
            <tt>
              <body>
                <div>
                  <p begin="1s" end="3s" ttm:agent="v2">Starts with partner</p>
                  <p begin="4s" end="6s" ttm:agent="v1">Lead joins next</p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val lines = TtmlParser.parse(ttml)
        assertEquals(listOf(1, 0), lines.map { it.vocalist })
    }

    @Test
    fun `better lyrics fallback ttml parser preserves duet agents`() {
        val brokenDomTtml = """
            <p begin="1.0s" end="2.5s" ttm:agent="v1">Left line</p>
            <p begin="3.0s" end="4.5s" ttm:agent="v2">Right line</p>
        """.trimIndent()

        val lines = BetterLyricsApi.parseTtml(brokenDomTtml)
        assertEquals(2, lines.size)
        assertEquals(0, lines[0].vocalist)
        assertEquals(1, lines[1].vocalist)
    }

    @Test
    fun `lrc parser supports explicit voice tags and strips prefix cleanly`() {
        val lrc = """
            [00:05.00]v1: First verse line
            [00:09.00][v2:] Reply verse line
            [00:13.00]<v Alice>Custom tag left
            [00:17.00]<v Bob>Custom tag right
        """.trimIndent()

        val lines = LyricsRepository.parseLrc(lrc)
        assertEquals(4, lines.size)
        assertEquals(listOf(0, 1, 0, 1), lines.map { it.vocalist })
        assertEquals("First verse line", lines[0].text)
        assertEquals("Reply verse line", lines[1].text)
        assertEquals("Custom tag left", lines[2].text)
        assertEquals("Custom tag right", lines[3].text)
    }

    @Test
    fun `lrc parser handles recurring speaker labels while ignoring single colons`() {
        val duetLrc = """
            [00:02.00]Justin: Is it too late now
            [00:05.00]Taylor: Never too late
            [00:08.00]Justin: Say it again
            [00:11.00]Taylor: One more time
        """.trimIndent()

        val duetLines = LyricsRepository.parseLrc(duetLrc)
        assertEquals(listOf(0, 1, 0, 1), duetLines.map { it.vocalist })
        assertEquals(listOf("Is it too late now", "Never too late", "Say it again", "One more time"), duetLines.map { it.text })

        val soloLrc = """
            [00:02.00]Note: this line has one colon
            [00:06.00]Just normal lyrics afterwards
        """.trimIndent()

        val soloLines = LyricsRepository.parseLrc(soloLrc)
        assertEquals(listOf(0, 0), soloLines.map { it.vocalist })
    }

    @Test
    fun `mergeContinuationLines never merges different vocalists`() {
        val lines = listOf(
            LyricLine(timeMs = 1_000L, durationMs = 1_500L, text = "Hello there", vocalist = 0),
            LyricLine(timeMs = 2_600L, durationMs = 1_500L, text = "Right back at you", vocalist = 1),
        )
        val merged = LyricsRepository.mergeContinuationLines(lines)
        assertEquals(2, merged.size)
        assertEquals(0, merged[0].vocalist)
        assertEquals(1, merged[1].vocalist)
    }

    @Test
    fun `karaoke and line splitters preserve duet vocalist slot`() {
        val wordLine = LyricLine(
            timeMs = 1_000L,
            durationMs = 4_000L,
            text = "Super long duet line to wrap",
            syllables = listOf(
                LyricSyllable(1_000L, 600L, "Super"),
                LyricSyllable(1_600L, 600L, "long"),
                LyricSyllable(2_200L, 600L, "duet"),
                LyricSyllable(2_800L, 600L, "line"),
                LyricSyllable(3_400L, 600L, "to"),
                LyricSyllable(4_000L, 800L, "wrap"),
            ),
            vocalist = 1,
        )
        val splitWord = wordLine.splitKaraokeToFit(maxWidthPx = 80f) { it.length * 10f }
        assertTrue(splitWord.size >= 2)
        assertTrue(splitWord.all { it.vocalist == 1 })

        val lineSync = LyricLine(
            timeMs = 5_000L,
            durationMs = 4_000L,
            text = "Another very long secondary singer line",
            vocalist = 1,
        )
        val splitSync = lineSync.splitLineSyncToFit(maxWidthPx = 80f) { it.length * 10f }
        assertTrue(splitSync.size >= 2)
        assertTrue(splitSync.all { it.vocalist == 1 })
    }
}
