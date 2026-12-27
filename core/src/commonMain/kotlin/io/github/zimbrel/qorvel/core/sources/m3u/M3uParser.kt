package io.github.zimbrel.qorvel.core.sources.m3u

import io.github.zimbrel.qorvel.core.model.Channel
import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.indexOf
import kotlinx.io.readByteArray
import kotlinx.io.writeString

/** Result of parsing an M3U/M3U8 playlist; [toString] gives counts only, never an address. */
data class M3uPlaylist(
    val channels: List<Channel>,
    /** Guide addresses announced in the header (`url-tvg`, `x-tvg-url`); they may carry credentials. */
    val guideUrls: List<String>,
) {
    override fun toString(): String = "M3uPlaylist(channels=${channels.size}, guideUrls=${guideUrls.size})"
}

/**
 * Lenient parser for IPTV playlists in the extended M3U format.
 *
 * Providers deviate from the format in many ways; the parser accepts a missing
 * `#EXTM3U` header, CRLF line ends, a UTF-8 BOM, unquoted attributes, commas in
 * quoted values, `#EXTGRP` groups and `#EXTVLCOPT` options before or after their
 * `#EXTINF`, and bare URL lines without `#EXTINF`. Read as a stream ([read]), it
 * also skips malformed UTF-8 (replaced), overlong lines and a truncated last entry.
 */
object M3uParser {

    /** Parses a playlist held in memory; [read] goes through the same line parser for a stream. */
    fun parse(text: String): M3uPlaylist {
        val reading = read(Buffer().apply { writeString(text) })
        val channels = reading.channels.toList()
        return M3uPlaylist(channels, reading.guideUrls)
    }

    /**
     * Reads a playlist line by line from [source], never holding more than one line: channels are
     * parsed as the returned sequence is iterated, once only. The caller owns and closes [source].
     */
    fun read(source: Source): M3uReading = M3uReading(source)

    internal fun parseExtInf(line: String, carried: PendingEntry?): PendingEntry {
        val body = line.substring("#EXTINF:".length)
        val titleStart = findTitleComma(body)
        val header = if (titleStart >= 0) body.substring(0, titleStart) else body
        val title = if (titleStart >= 0) body.substring(titleStart + 1).trim() else ""
        // The header starts with the duration (`-1`, `0`), followed by the attributes.
        val attributes = parseAttributes(header.trimStart().dropWhile { !it.isWhitespace() })
        // What came before this #EXTINF (#EXTGRP, #EXTVLCOPT) belongs to it; group-title wins.
        return PendingEntry(
            title = title,
            group = attributes["group-title"]?.takeIf { it.isNotBlank() } ?: carried?.group,
            attributes = carried?.attributes.orEmpty() + attributes,
            hasExtInf = true,
        )
    }

    /** Index of the comma that starts the title: the first one outside double quotes. */
    private fun findTitleComma(body: String): Int {
        var inQuotes = false
        for ((index, char) in body.withIndex()) {
            when {
                char == '"' -> inQuotes = !inQuotes
                char == ',' && !inQuotes -> return index
            }
        }
        return -1
    }

    /** Reads `key="value"` and `key=value` pairs; keys are lower-cased. */
    internal fun parseAttributes(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var index = 0
        while (index < text.length) {
            while (index < text.length && text[index].isWhitespace()) index++
            val keyStart = index
            while (index < text.length && text[index] != '=' && !text[index].isWhitespace()) index++
            val key = text.substring(keyStart, index).lowercase()
            if (index >= text.length || text[index] != '=') continue
            index++ // '='
            val value: String
            if (index < text.length && text[index] == '"') {
                val end = text.indexOf('"', index + 1).let { if (it < 0) text.length else it }
                value = text.substring(index + 1, end)
                index = end + 1
            } else {
                val valueStart = index
                while (index < text.length && !text[index].isWhitespace()) index++
                value = text.substring(valueStart, index)
            }
            if (key.isNotEmpty()) result[key] = value.trim()
        }
        return result
    }

    internal data class PendingEntry(
        val title: String = "",
        val group: String? = null,
        val attributes: Map<String, String> = emptyMap(),
        /** An #EXTINF opened this entry: a second #EXTINF replaces it instead of inheriting from it. */
        val hasExtInf: Boolean = false,
    ) {
        // Attribute values may be addresses (`catchup-source`, `tvg-logo`): their names only.
        override fun toString(): String =
            "PendingEntry(title=$title, group=$group, attributes=${attributes.keys}, hasExtInf=$hasExtInf)"

        fun toChannel(url: String): Channel = Channel(
            // Never the address: it may carry the provider's credentials. Empty: the screen names it.
            name = title.ifBlank { attributes["tvg-name"].orNullIfBlank() ?: attributes["tvg-id"].orNullIfBlank().orEmpty() },
            streamUrl = url,
            group = group,
            tvgId = attributes["tvg-id"].orNullIfBlank(),
            tvgName = attributes["tvg-name"].orNullIfBlank(),
            logoUrl = attributes["tvg-logo"].orNullIfBlank(),
            country = attributes["tvg-country"].orNullIfBlank(),
            language = attributes["tvg-language"].orNullIfBlank(),
            attributes = attributes,
        )
    }

    private fun String?.orNullIfBlank(): String? = this?.takeIf { it.isNotBlank() }

    internal const val BOM = "﻿"
    internal val GUIDE_KEYS = listOf("url-tvg", "x-tvg-url")
}

/** One streamed read of a playlist ([M3uParser.read]). */
class M3uReading internal constructor(source: Source) {
    private val parser = M3uLineParser()

    /** The channels, parsed while iterated; the sequence can be iterated once. */
    val channels: Sequence<Channel> = source.m3uLines().mapNotNull(parser::accept).constrainOnce()

    /** Guide addresses of the header read so far: complete once [channels] is consumed. May carry credentials. */
    val guideUrls: List<String> get() = parser.guideUrls
}

/** Parses one line at a time, keeping only the entry in progress and the header's guides. */
internal class M3uLineParser {
    private val guides = mutableListOf<String>()
    private var pending: M3uParser.PendingEntry? = null
    private var firstLine = true

    // #EXTVLCOPT options of the entry in progress, read after its last merge into [pending]: kept
    // apart so that each line costs one map insertion, never a copy of the entry's attributes.
    private val options = LinkedHashMap<String, String>()
    private var optionLines = 0

    val guideUrls: List<String> get() = guides.toList()

    /** Reads [rawLine]; returns the channel it completes, if any. */
    fun accept(rawLine: String): Channel? {
        val line = (if (firstLine) rawLine.removePrefix(M3uParser.BOM) else rawLine).trim()
        firstLine = false
        when {
            line.isEmpty() -> Unit
            line.startsWith("#EXTM3U", ignoreCase = true) -> readHeader(line)
            line.startsWith("#EXTINF:", ignoreCase = true) -> {
                val carried = pending?.takeUnless { it.hasExtInf }?.withOptions()
                // An entry left without address is replaced: its options go with it.
                if (carried == null) resetOptions()
                pending = M3uParser.parseExtInf(line, carried)
            }
            line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                val group = line.substringAfter(':').trim()
                pending = (pending ?: M3uParser.PendingEntry()).let { if (it.group == null) it.copy(group = group) else it }
            }
            line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                val option = line.substringAfter(':')
                val key = option.substringBefore('=').trim()
                val value = option.substringAfter('=', "").trim()
                if (key.isNotEmpty() && optionLines < MAX_OPTION_LINES) {
                    optionLines++
                    if (pending == null) pending = M3uParser.PendingEntry()
                    options["vlc:$key"] = value
                }
            }
            line.startsWith("#") -> Unit
            else -> return (pending ?: M3uParser.PendingEntry()).withOptions().toChannel(line).also {
                pending = null
                resetOptions()
            }
        }
        return null
    }

    // An option read after an attribute overrides it, as when it was merged line by line.
    private fun M3uParser.PendingEntry.withOptions(): M3uParser.PendingEntry =
        if (options.isEmpty()) this else copy(attributes = attributes + options).also { options.clear() }

    private fun resetOptions() {
        options.clear()
        optionLines = 0
    }

    private fun readHeader(line: String) {
        val attributes = M3uParser.parseAttributes(line.substring("#EXTM3U".length))
        M3uParser.GUIDE_KEYS.mapNotNull { attributes[it] }
            .flatMap { it.split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { if (guides.size < MAX_GUIDE_URLS && it !in guides) guides += it }
    }

    private companion object {
        /** `#EXTVLCOPT` lines read at most for one entry; later ones are ignored. */
        const val MAX_OPTION_LINES = 64

        /** Distinct guide addresses kept at most from the `#EXTM3U` lines; later ones are ignored. */
        const val MAX_GUIDE_URLS = 16
    }
}

/**
 * Splits [this] into lines ending with LF, CR or CRLF (the empty line between CR and LF is
 * ignored by the parser), decoded as UTF-8 with malformed bytes replaced. A line longer than
 * [maxLineBytes] is skipped without being held, so that a body without line ends cannot fill the
 * heap. A last line without line end is kept.
 */
internal fun Source.m3uLines(maxLineBytes: Int = MAX_LINE_BYTES): Sequence<String> = sequence {
    while (!exhausted()) {
        val end = lineEnd(maxLineBytes + 1L)
        when {
            end >= 0 -> {
                yield(readByteArray(end.toInt()).decodeToString())
                skip(1)
            }
            // Fewer bytes than the limit left, none a line end: the last line.
            !request(maxLineBytes + 1L) -> yield(readByteArray().decodeToString())
            else -> skipLine()
        }
    }
}

/** Index of the first LF or CR among the next [limit] bytes, or -1. */
private fun Source.lineEnd(limit: Long): Long {
    val lf = indexOf(LF, 0, limit)
    val cr = indexOf(CR, 0, if (lf >= 0) lf else limit)
    return if (cr >= 0) cr else lf
}

private fun Source.skipLine() {
    while (!exhausted()) {
        val end = lineEnd(SKIP_CHUNK)
        if (end >= 0) return skip(end + 1)
        if (request(SKIP_CHUNK)) skip(SKIP_CHUNK) else readByteArray()
    }
}

private const val LF = '\n'.code.toByte()
private const val CR = '\r'.code.toByte()
private const val MAX_LINE_BYTES = 1024 * 1024
private const val SKIP_CHUNK = 64L * 1024
