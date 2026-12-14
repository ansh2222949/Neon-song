package com.neonsong.app.playback.cast

import com.neonsong.app.data.lyrics.LyricLine
import com.neonsong.app.features.lyrics.LyricsUiState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * Formats [LyricsUiState] into:
 * 1. WebVTT captions (`text/vtt`) for Chromecast Default Media Receiver (`CC1AD845`) subtitle tracks.
 * 2. Full syllable + duet + transliteration JSON for the Neon Song TV Web Display (`/tv`)
 *    and Google Cast Custom Web Receiver (`urn:x-cast:com.neonsong.app`).
 */
internal object CastLyricsFormatter {

    fun buildWebVtt(
        lyricsState: LyricsUiState,
        trackDurationMs: Long = 0L,
        offsetMs: Long = 0L,
    ): String {
        val success = lyricsState as? LyricsUiState.Success ?: return EMPTY_VTT
        if (success.isInstrumental) {
            val endMs = trackDurationMs.takeIf { it > 0L } ?: 12_000L
            return buildString {
                append("WEBVTT\n\n")
                append("00:00:00.000 --> ").append(formatVttTimestamp(endMs.coerceAtLeast(3_000L))).append('\n')
                append("♪ Instrumental ♪\n\n")
            }
        }
        val lines = success.lines
        if (!success.isSynced || lines.isEmpty()) {
            val plain = success.plainLyrics?.trim().orEmpty()
            if (plain.isEmpty()) return EMPTY_VTT
            val preview = plain.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(4)
                .joinToString("\n")
            val endMs = trackDurationMs.takeIf { it > 0L } ?: 30_000L
            return buildString {
                append("WEBVTT\n\n")
                append("00:00:00.000 --> ").append(formatVttTimestamp(endMs.coerceAtLeast(4_000L))).append('\n')
                append(escapeVttText(preview)).append("\n\n")
            }
        }

        val hasDuet = lines.any { it.vocalist > 0 }
        val sorted = lines.sortedBy { it.timeMs }
        val sb = StringBuilder(sorted.size * 64 + 32)
        sb.append("WEBVTT\n\n")
        var cueNum = 1

        for (i in sorted.indices) {
            val line = sorted[i]
            val cleanText = line.text.trim()
            if (cleanText.isEmpty()) continue

            // `offsetMs` shifts lyrics earlier when positive (`pos + offsetMs >= line.timeMs`),
            // which corresponds to shifting WebVTT cue start times earlier by `-offsetMs`.
            val startMs = (line.timeMs - offsetMs).coerceAtLeast(0L)
            val nextStartMs = sorted.getOrNull(i + 1)?.let { (it.timeMs - offsetMs).coerceAtLeast(0L) }
            val explicitEndMs = if (line.durationMs > 0L) startMs + line.durationMs else startMs + 6_500L
            var endMs = when {
                nextStartMs != null && nextStartMs > startMs + 120L ->
                    minOf(explicitEndMs, nextStartMs - 40L)
                trackDurationMs > startMs + 250L ->
                    minOf(explicitEndMs, trackDurationMs)
                else -> explicitEndMs
            }
            if (endMs <= startMs) {
                endMs = startMs + 1_200L
            }

            sb.append(cueNum++).append('\n')
            sb.append(formatVttTimestamp(startMs))
                .append(" --> ")
                .append(formatVttTimestamp(endMs))
                .append('\n')

            val voiceTag = if (hasDuet && line.vocalist > 0) "<v Vocal 2>" else ""
            sb.append(voiceTag).append(escapeVttText(cleanText))
            val translit = line.transliteration?.trim()?.takeIf { it.isNotEmpty() && !it.equals(cleanText, ignoreCase = true) }
            if (translit != null) {
                sb.append('\n').append(escapeVttText(translit))
            }
            sb.append("\n\n")
        }

        return if (cueNum == 1) EMPTY_VTT else sb.toString()
    }

    fun buildLyricsJson(
        lyricsState: LyricsUiState,
        trackKey: String,
        offsetMs: Long = 0L,
        version: Long = 0L,
    ): String = buildLyricsJsonObject(lyricsState, trackKey, offsetMs, version).toString()

    fun buildLyricsJsonObject(
        lyricsState: LyricsUiState,
        trackKey: String,
        offsetMs: Long = 0L,
        version: Long = 0L,
    ): JsonObject {
        val status = when (lyricsState) {
            LyricsUiState.Idle -> "idle"
            LyricsUiState.Loading -> "loading"
            is LyricsUiState.Success -> "ready"
            LyricsUiState.Empty -> "empty"
            is LyricsUiState.Error -> "error"
        }
        val success = lyricsState as? LyricsUiState.Success
        return buildJsonObject {
            put("type", "lyrics")
            put("status", status)
            put("trackKey", trackKey)
            put("version", version)
            put("offsetMs", offsetMs)
            put("isSynced", success?.isSynced == true)
            put("isWordSynced", success?.isWordSynced == true)
            put("isInstrumental", success?.isInstrumental == true)
            put("isRtl", success?.isRtl == true)
            put("source", success?.source.orEmpty())
            put("plainLyrics", success?.plainLyrics.orEmpty())
            put("lines", buildLinesJsonArray(success?.lines.orEmpty()))
        }
    }

    private fun buildLinesJsonArray(lines: List<LyricLine>): JsonArray = buildJsonArray {
        for (line in lines) {
            add(
                buildJsonObject {
                    put("timeMs", line.timeMs)
                    put("durationMs", line.durationMs)
                    put("text", line.text)
                    if (!line.transliteration.isNullOrBlank()) {
                        put("transliteration", line.transliteration)
                    }
                    put("vocalist", line.vocalist)
                    put("isRtl", line.isRtl)
                    if (line.syllables.isNotEmpty()) {
                        put(
                            "syllables",
                            buildJsonArray {
                                for (syl in line.syllables) {
                                    add(
                                        buildJsonObject {
                                            put("timeMs", syl.timeMs)
                                            put("durationMs", syl.durationMs)
                                            put("text", syl.text)
                                            if (syl.isBackground) put("isBackground", true)
                                            if (syl.appendToPrevious) put("append", true)
                                        },
                                    )
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    internal fun formatVttTimestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val minutes = (safe % 3_600_000L) / 60_000L
        val seconds = (safe % 60_000L) / 1_000L
        val millis = safe % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
    }

    private fun escapeVttText(text: String): String =
        text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

    private const val EMPTY_VTT = "WEBVTT\n\n"
}
