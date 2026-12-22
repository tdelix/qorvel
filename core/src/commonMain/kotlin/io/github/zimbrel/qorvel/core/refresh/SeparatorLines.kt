package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel

/**
 * The decoration lines providers put between the parts of their lists (`•●★-----|FR| FRANCE |FR|-----★●•`): delivered as
 * channels, they play nothing. A line is one when it is decorated at both ends, or has neither letter nor digit; never when
 * it has a guide identifier, which only a channel has.
 */
internal object SeparatorLines {
    /** Opens the key of the group of a section: a line feed, which no M3U title holds and the readers of the APIs trim off. */
    const val SECTION = "\n"

    /** At each end: `- TF1 -` and `24/7 ---` are channels. */
    private const val MIN_DECORATION = 3

    /** What decorates no line: the delimiters and the marks of names (`|FR|`, `[BE]`, `(FR)`, `Canal+`). */
    private const val NOT_DECORATION = "|[]()+"

    fun isSeparator(name: String, tvgId: String?): Boolean {
        if (!tvgId.isNullOrBlank()) return false
        val text = name.trim()
        if (text.isEmpty()) return false
        if (text.none { it.isLetterOrDigit() }) return true
        return text.decoration(fromStart = true).symbols >= MIN_DECORATION && text.decoration(fromStart = false).symbols >= MIN_DECORATION
    }

    /** [name] without the decoration at its ends; empty for a line of decoration alone. */
    fun label(name: String): String {
        val text = name.trim()
        val start = text.decoration(fromStart = true).chars
        val end = text.length - text.decoration(fromStart = false).chars
        return if (start >= end) "" else text.substring(start, end).trim()
    }

    /** How long a run of decoration is: in symbols, for the rule (`🔥🔥` is two), and in [Char]s, to cut it off. */
    private data class Run(val symbols: Int, val chars: Int)

    /** The decoration at one end of [this]; the letters of a flag (`🇫🇷`) stop it, being a name's. */
    private fun String.decoration(fromStart: Boolean): Run {
        var symbols = 0
        var count = 0
        var index = if (fromStart) 0 else length - 1
        while (index in indices) {
            val char = this[index]
            val isPair = if (fromStart) char.isHighSurrogate() && index + 1 < length else char.isLowSurrogate() && index > 0
            val codePoint = when {
                !isPair -> char.code
                fromStart -> codePoint(char, this[index + 1])
                else -> codePoint(this[index - 1], char)
            }
            if (!isDecoration(codePoint)) break
            val width = if (isPair) 2 else 1
            symbols++
            count += width
            index += if (fromStart) width else -width
        }
        return Run(symbols, count)
    }

    private fun codePoint(high: Char, low: Char): Int = 0x10000 + ((high.code - 0xD800) shl 10) + (low.code - 0xDC00)

    private fun isDecoration(codePoint: Int): Boolean {
        if (codePoint in REGIONAL_INDICATORS) return false
        if (codePoint > Char.MAX_VALUE.code) return true
        val char = codePoint.toChar()
        return !char.isLetterOrDigit() && !char.isWhitespace() && char !in NOT_DECORATION
    }

    /** The letters of flags. */
    private val REGIONAL_INDICATORS = 0x1F1E6..0x1F1FF
}

/**
 * The sections of one import, in delivery order. A separator opens one, named by its label, until the next separator of the same group:
 * providers interleave their groups, each with its own separators. In a group, its channels keep their group and take the label of the
 * section. Without group, the channels that follow take the section for group too; any separator closes that one. Its groups keep their
 * place in the list, a section without channel making none.
 */
internal class Sections {
    /** The group of a channel and the label of its section, null outside any. */
    data class Placement(val groupKey: String?, val section: String?)

    private var open: String? = null
    private val openInGroup = HashMap<String, String>()
    private val used = LinkedHashMap<String, String>()

    /** [channel] in its section, or null when it is a separator. */
    fun place(channel: ReadChannel): ReadChannel? {
        val placed = placeOf(channel.name, channel.tvgId, channel.groupKey) ?: return null
        return if (placed.groupKey == channel.groupKey && placed.section == null) channel else channel.copy(groupKey = placed.groupKey, section = placed.section)
    }

    /** Where a line of the list goes, by its [name], its guide identifier and its group; null when it is a separator. */
    fun placeOf(name: String, tvgId: String?, groupKey: String?): Placement? {
        if (SeparatorLines.isSeparator(name, tvgId)) {
            val label = SeparatorLines.label(name).takeIf { it.isNotEmpty() }
            if (groupKey == null) {
                open = label
            } else {
                open = null
                if (label == null) openInGroup.remove(groupKey) else openInGroup[groupKey] = label
            }
            return null
        }
        if (groupKey != null) return Placement(groupKey, openInGroup[groupKey])
        val label = open ?: return Placement(null, null)
        val key = SeparatorLines.SECTION + label
        used.getOrPut(key) { label }
        return Placement(key, label)
    }

    /** The name of the group of section [key], null for a group the provider delivered. */
    fun nameOf(key: String): String? = used[key]

    /** The groups of the sections that have channels, in the order of their first one, numbered from 0. */
    fun used(): List<ReadCategory> = used.entries.mapIndexed { order, (key, name) -> ReadCategory(key, name, order) }
}
