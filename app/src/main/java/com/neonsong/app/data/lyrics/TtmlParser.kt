package com.neonsong.app.data.lyrics

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * Shared TTML document parser producing word-timed lyric lines.
 *
 * Handles attribute order variations, nested spans, background vocals and
 * translation tracks, plus the clock formats encountered in the wild
 * (seconds float, mm:ss.mmm, hh:mm:ss.mmm, ms/s suffixes).
 */
object TtmlParser {
    private const val ROLE_TRANSLATION = "x-translation"
    private const val ROLE_ROMAN = "x-roman"
    private val SKIPPED_ROLES = setOf(ROLE_TRANSLATION, ROLE_ROMAN)
    private const val BACKGROUND_ROLE = "x-bg"

    fun parse(ttml: String): List<LyricLine> {
        if (ttml.isBlank() || "<p" !in ttml.lowercase()) return emptyList()
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { isExpandEntityReferences = false }
            }
            val document = factory.newDocumentBuilder().parse(InputSource(StringReader(ttml)))
            // Global clock correction (Metrolist parity): Apple TTML exports
            // carry <head><metadata><audio lyricOffset="…"/> shifting every
            // timestamp. Ignoring it offsets the whole song's sync.
            val offsetMs = readLyricOffset(document)
            val agentTypes = readAgentTypes(document)
            val metadataRomans = readKeyedMetadataText(document, "transliteration")
            val metadataTranslations = readKeyedMetadataText(document, "translation")
            val primaryAgents = mutableListOf<String>()
            agentTypes.entries.firstOrNull { (_, t) -> t == "person" }?.key?.let {
                primaryAgents += it
            }
            val paragraphs = document.getElementsByTagName("p")
            val sung = ArrayList<LyricLine>(paragraphs.length)
            for (i in 0 until paragraphs.length) {
                val paragraph = paragraphs.item(i) as? Element ?: continue
                lineFrom(
                    paragraph = paragraph,
                    agentTypes = agentTypes,
                    primaryAgents = primaryAgents,
                    metadataRomans = metadataRomans,
                    metadataTranslations = metadataTranslations,
                )?.let { sung += it.shiftTimes(offsetMs) }
            }
            sung.sortedBy { it.timeMs }
        }.getOrDefault(emptyList())
    }

    fun parseTime(value: String?): Long? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.endsWith("ms", ignoreCase = true)) return raw.dropLast(2).toDoubleOrNull()?.toLong()
        val stripped = if (raw.endsWith("s", ignoreCase = true) && ":" !in raw) raw.dropLast(1) else raw
        val parts = stripped.split(':')
        val seconds = when (parts.size) {
            1 -> parts[0].toDoubleOrNull()
            2 -> parts[0].toDoubleOrNull()?.let { m -> parts[1].toDoubleOrNull()?.let { m * 60 + it } }
            3 -> parts[0].toDoubleOrNull()?.let { h ->
                parts[1].toDoubleOrNull()?.let { m ->
                    parts[2].toDoubleOrNull()?.let { h * 3600 + m * 60 + it }
                }
            }
            else -> null
        } ?: return null
        return (seconds * 1000).toLong()
    }

    private fun readLyricOffset(document: org.w3c.dom.Document): Long {
        return runCatching {
            val candidates = ArrayList<Element>()
            for (tag in listOf("audio", "*")) {
                val nodes = document.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as? Element ?: continue
                    if (tag == "*" && el.tagName.substringAfter(':') != "audio") continue
                    candidates += el
                }
                if (candidates.isNotEmpty()) break
            }
            for (el in candidates) {
                val attrs = el.attributes ?: continue
                for (i in 0 until attrs.length) {
                    val attr = attrs.item(i) ?: continue
                    if (attr.nodeName.substringAfter(':') == "lyricOffset") {
                        val seconds = attr.nodeValue?.toDoubleOrNull()
                        if (seconds != null && seconds.isFinite()) {
                            return (seconds * 1000).toLong()
                        }
                    }
                }
            }
            0L
        }.getOrDefault(0L)
    }

    private fun LyricLine.shiftTimes(offsetMs: Long): LyricLine {
        if (offsetMs == 0L) return this
        return copy(
            timeMs = (timeMs + offsetMs).coerceAtLeast(0L),
            syllables = syllables.map { it.copy(timeMs = (it.timeMs + offsetMs).coerceAtLeast(0L)) },
        )
    }

    private fun readAgentTypes(document: org.w3c.dom.Document): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        runCatching {
            val nodes = document.getElementsByTagName("*")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                if (el.tagName.substringAfter(':').equals("agent", ignoreCase = true)) {
                    val id = qualified(el, "xml:id").ifEmpty { el.getAttribute("id") }.trim()
                    if (id.isNotEmpty()) {
                        map[id] = el.getAttribute("type").orEmpty().lowercase().trim()
                    }
                }
            }
        }
        return map
    }

    private fun lineFrom(
        paragraph: Element,
        agentTypes: Map<String, String>,
        primaryAgents: MutableList<String>,
        metadataRomans: Map<String, String> = emptyMap(),
        metadataTranslations: Map<String, String> = emptyMap(),
    ): LyricLine? {
        val rawAgent = qualified(paragraph, "ttm:agent").ifEmpty { paragraph.getAttribute("agent") }
        val lineKey = qualified(paragraph, "itunes:key").ifEmpty { qualified(paragraph, "xml:id") }.trim()
        val vocalist = DuetVocalistHelper.resolveAgentSlot(rawAgent, agentTypes, primaryAgents)
        val pieces = mutableListOf<Piece>()
        val backingPieces = mutableListOf<Piece>()
        val inlineRomans = mutableListOf<String>()
        val inlineTranslations = mutableListOf<String>()
        collect(paragraph, pieces, backingPieces, inlineRomans, inlineTranslations)
        val resolvedRoman = inlineRomans.joinToString(" ").trim().takeIf { it.isNotEmpty() }
            ?: lineKey.takeIf { it.isNotEmpty() }?.let { metadataRomans[it] }
        val resolvedTranslation = inlineTranslations.joinToString(" ").trim().takeIf { it.isNotEmpty() }
            ?: lineKey.takeIf { it.isNotEmpty() }?.let { metadataTranslations[it] }
        val words = mergeIntoWords(pieces)
        val backingWords = mergeIntoWords(backingPieces)
        if (words.isEmpty()) {
            val text = paragraph.textContent?.trim().orEmpty()
            val begin = attrTime(paragraph, "begin") ?: return null
            if (text.isEmpty()) return null
            val end = attrTime(paragraph, "end")?.takeIf { it > begin }
                ?: attrDuration(paragraph, begin)
            val duration = if (end != null && end > begin) end - begin else 0L
            return LyricLine(
                timeMs = begin,
                durationMs = duration,
                text = text,
                transliteration = resolvedRoman,
                translation = resolvedTranslation,
                vocalist = vocalist,
            )
        }
        val begin = attrTime(paragraph, "begin") ?: words.first().timeMs
        val paraEnd = attrTime(paragraph, "end")
        val lineDuration = if (paraEnd != null && paraEnd > begin) paraEnd - begin else {
            val lastEnd = words.maxOfOrNull { it.timeMs + it.durationMs } ?: begin
            (lastEnd - begin).coerceAtLeast(0L)
        }
        val backingLine = backingWords.takeIf { it.isNotEmpty() }?.let {
            LyricLine(
                timeMs = it.first().timeMs,
                durationMs = 0L,
                text = it.joinToString(" ") { w -> w.text },
                syllables = it.map { w -> w.copy(isBackground = true) },
                vocalist = vocalist,
            )
        }
        val syllables = buildList {
            addAll(words)
            backingLine?.syllables?.let { addAll(it) }
        }.sortedBy { it.timeMs }
        return LyricLine(
            timeMs = minOf(begin, words.first().timeMs),
            durationMs = lineDuration,
            text = words.joinToString(" ") { it.text },
            syllables = syllables,
            transliteration = resolvedRoman,
            translation = resolvedTranslation,
            vocalist = vocalist,
        )
    }

    private fun readKeyedMetadataText(document: org.w3c.dom.Document, containerLocalName: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        runCatching {
            val nodes = document.getElementsByTagName("*")
            for (i in 0 until nodes.length) {
                val container = nodes.item(i) as? Element ?: continue
                if (!container.tagName.substringAfter(':').equals(containerLocalName, ignoreCase = true)) continue
                val children = container.getElementsByTagName("*")
                for (j in 0 until children.length) {
                    val child = children.item(j) as? Element ?: continue
                    if (!child.tagName.substringAfter(':').equals("text", ignoreCase = true)) continue
                    val targetKey = child.getAttribute("for").trim()
                    val value = child.textContent?.trim().orEmpty()
                    if (targetKey.isNotEmpty() && value.isNotEmpty() && !map.containsKey(targetKey)) {
                        map[targetKey] = value
                    }
                }
            }
        }
        return map
    }

    private fun collect(
        node: Node,
        out: MutableList<Piece>,
        backing: MutableList<Piece>,
        romans: MutableList<String>,
        translations: MutableList<String>,
    ) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            when (val child = children.item(i)) {
                is Element -> {
                    val role = qualified(child, "ttm:role")
                    if (role in SKIPPED_ROLES) {
                        val content = child.textContent?.trim().orEmpty()
                        if (content.isNotEmpty()) {
                            when (role) {
                                ROLE_ROMAN -> romans += content
                                ROLE_TRANSLATION -> translations += content
                            }
                        }
                        continue
                    }
                    val sink = if (role == BACKGROUND_ROLE) backing else out
                    val begin = attrTime(child, "begin")
                    val end = attrTime(child, "end") ?: (begin?.let { attrDuration(child, it) })
                    if (begin != null && end != null && !hasTimedChild(child)) {
                        sink += Piece.Timed(child.textContent.orEmpty(), begin, end)
                    } else {
                        collect(child, sink, backing, romans, translations)
                    }
                }
                else -> if (child.nodeType == Node.TEXT_NODE) {
                    val text = child.textContent.orEmpty()
                    if (text.isNotEmpty()) out += Piece.Text(text)
                }
            }
        }
    }

    private fun hasTimedChild(element: Element): Boolean {
        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if (child.getAttribute("begin")?.isNotEmpty() == true || hasTimedChild(child)) return true
        }
        return false
    }

    private fun mergeIntoWords(pieces: List<Piece>): List<LyricSyllable> {
        val words = mutableListOf<LyricSyllable>()
        val current = StringBuilder()
        var start = 0L
        var end = 0L
        var timed = false
        fun flush() {
            val text = current.toString().trim()
            current.setLength(0)
            if (text.isNotEmpty() && timed) {
                words += LyricSyllable(timeMs = start, durationMs = (end - start).coerceAtLeast(0L), text = text)
            }
            timed = false
        }
        pieces.forEach { piece ->
            when (piece) {
                is Piece.Text -> when {
                    piece.text.isBlank() -> flush()
                    timed -> current.append(piece.text)
                    else -> Unit
                }
                is Piece.Timed -> {
                    if (piece.text.isBlank()) return@forEach
                    if (piece.text.first().isWhitespace()) flush()
                    if (current.isEmpty()) start = piece.start
                    current.append(piece.text.trim())
                    end = piece.end
                    timed = true
                    if (piece.text.last().isWhitespace()) flush()
                }
            }
        }
        flush()
        return words
    }

    private fun attrTime(element: Element, name: String): Long? {
        parseTime(element.getAttribute(name))?.let { return it }
        val local = name.substringAfter(':')
        val attrs = element.attributes ?: return null
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i) ?: continue
            if (attr.nodeName == name || attr.nodeName == local || attr.localName == local) {
                parseTime(attr.nodeValue)?.let { return it }
            }
        }
        return null
    }

    private fun attrDuration(element: Element, begin: Long): Long? {
        val durRaw = element.getAttribute("dur")?.takeIf { it.isNotBlank() }
            ?: run {
                val attrs = element.attributes ?: return null
                var found: String? = null
                for (i in 0 until attrs.length) {
                    val attr = attrs.item(i) ?: continue
                    if (attr.nodeName == "dur" || attr.localName == "dur") {
                        found = attr.nodeValue
                        break
                    }
                }
                found?.takeIf { it.isNotBlank() } ?: return null
            }
        val durMs = parseTime(durRaw) ?: durRaw.trim().toDoubleOrNull()?.let { (it * 1000).toLong() }
        return durMs?.let { begin + it }
    }

    private fun qualified(element: Element, name: String): String {
        element.getAttribute(name)?.takeIf { it.isNotEmpty() }?.let { return it }
        val local = name.substringAfter(':')
        val attrs = element.attributes ?: return ""
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i) ?: continue
            if (attr.nodeName == name || attr.nodeName == local || attr.localName == local) {
                return attr.nodeValue.orEmpty()
            }
        }
        return ""
    }

    private sealed interface Piece {
        data class Text(val text: String) : Piece
        data class Timed(val text: String, val start: Long, val end: Long) : Piece
    }
}
