package com.neonsong.app.playback.cast

import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.lyrics.LyricLine
import com.neonsong.app.data.lyrics.LyricSyllable
import com.neonsong.app.features.lyrics.LyricsUiState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Test

class CastLyricsFormatterAndVttTest {

    @Test
    fun buildWebVtt_syncedDuetLines_formatsVoiceTagsNonOverlappingCuesAndOffset() {
        val state = LyricsUiState.Success(
            lines = listOf(
                LyricLine(timeMs = 10_000L, durationMs = 4_000L, text = "First line", vocalist = 0),
                LyricLine(
                    timeMs = 12_500L,
                    durationMs = 3_000L,
                    text = "Reply line",
                    transliteration = "Translit line",
                    vocalist = 1,
                ),
            ),
            isSynced = true,
            isWordSynced = false,
        )

        // offsetMs = +500 makes lyrics show 500ms earlier -> VTT cues shift -500ms
        val vtt = CastLyricsFormatter.buildWebVtt(
            lyricsState = state,
            trackDurationMs = 30_000L,
            offsetMs = 500L,
        )

        assertThat(vtt).startsWith("WEBVTT")
        // Cue 1 starts at 09.500 and ends before Cue 2 (12.000 - 40ms = 11.960)
        assertThat(vtt).contains("00:00:09.500 --> 00:00:11.960\nFirst line")
        // Cue 2 starts at 12.000, ends at 15.000, includes duet <v Vocal 2> and transliteration
        assertThat(vtt).contains("00:00:12.000 --> 00:00:15.000\n<v Vocal 2>Reply line\nTranslit line")
    }

    @Test
    fun buildWebVtt_instrumental_outputsMusicCue() {
        val vtt = CastLyricsFormatter.buildWebVtt(
            lyricsState = LyricsUiState.Success(
                lines = emptyList(),
                isSynced = false,
                isInstrumental = true,
            ),
            trackDurationMs = 20_000L,
        )
        assertThat(vtt).contains("00:00:00.000 --> 00:00:20.000")
        assertThat(vtt).contains("♪ Instrumental ♪")
    }

    @Test
    fun buildLyricsJson_preservesSyllablesDuetAndAppendFlag() {
        val state = LyricsUiState.Success(
            lines = listOf(
                LyricLine(
                    timeMs = 5_000L,
                    durationMs = 2_000L,
                    text = "Withdrawals (oh)",
                    vocalist = 1,
                    syllables = listOf(
                        LyricSyllable(timeMs = 5_000L, durationMs = 300L, text = "With"),
                        LyricSyllable(timeMs = 5_300L, durationMs = 500L, text = "drawals", appendToPrevious = true),
                        LyricSyllable(timeMs = 5_900L, durationMs = 400L, text = "(oh)", isBackground = true),
                    ),
                ),
            ),
            isSynced = true,
            isWordSynced = true,
            source = "AppleMusic",
        )

        val jsonText = CastLyricsFormatter.buildLyricsJson(
            lyricsState = state,
            trackKey = "song-1",
            offsetMs = -250L,
            version = 7L,
        )
        val obj = Json.parseToJsonElement(jsonText).jsonObject
        assertThat(obj["status"]?.jsonPrimitive?.content).isEqualTo("ready")
        assertThat(obj["isWordSynced"]?.jsonPrimitive?.boolean).isTrue()
        assertThat(obj["offsetMs"]?.jsonPrimitive?.long).isEqualTo(-250L)
        assertThat(obj["version"]?.jsonPrimitive?.long).isEqualTo(7L)

        val line = obj["lines"]!!.jsonArray[0].jsonObject
        assertThat(line["vocalist"]?.jsonPrimitive?.int).isEqualTo(1)
        val syls = line["syllables"]!!.jsonArray
        assertThat(syls).hasSize(3)
        assertThat(syls[1].jsonObject["append"]?.jsonPrimitive?.boolean).isTrue()
        assertThat(syls[2].jsonObject["isBackground"]?.jsonPrimitive?.boolean).isTrue()
    }
}
