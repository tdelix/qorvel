package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.text.folded
import kotlin.test.Test
import kotlin.test.assertEquals

/** The keywords of a label looked for by their first letter are those a search of each of them, one after the other, finds. */
class ThemeKeywordsTest {
    private val dictionaries = ClassifyDictionaries.bundled
    private val detector = ThemeDetector(dictionaries)
    private val table = dictionaries.themes.themes.flatMap { (theme, byLanguage) -> byLanguage.values.flatten().map { it.folded() to theme } }.distinctBy { it.first }

    @Test
    fun theNamesOfTheDatabaseHaveTheSameThemes() {
        Csv.records(readBundledChannelDatabase(ChannelDatabase.CHANNELS)).drop(1).mapNotNull { it.getOrNull(1) }.forEach(::assertSame)
    }

    /** Alone, side by side, at the start of a longer word and inside one. */
    @Test
    fun everyKeywordGivesTheSameTheme() {
        table.forEachIndexed { index, (keyword, _) ->
            val other = table[(index * 7 + 3) % table.size].first
            listOf(keyword, keyword.uppercase(), "$keyword $other", "${keyword}x $other", "x$keyword $other", "($other)-$keyword", "$keyword$other").forEach(::assertSame)
        }
    }

    private fun assertSame(label: String) {
        val hits = hits(label)
        assertEquals(hits.minByOrNull { it.first }?.third, detector.ofGroupOrName(label, null), "first theme of <$label>")
        assertEquals(hits(label.replace(DELIMITED, " ").replace(QUALITY, " ")).map { it.third }.distinct().singleOrNull(), detector.ofSection(label), "theme of <$label>")
    }

    /** Position, length and theme. */
    private fun hits(label: String): List<Triple<Int, Int, String>> {
        val text = label.folded().takeIf { it.isNotBlank() } ?: return emptyList()
        val all = table.mapNotNull { (keyword, theme) ->
            text.indices.firstOrNull { at ->
                val end = at + keyword.length
                text.startsWith(keyword, at) && (at == 0 || !text[at - 1].isLetterOrDigit()) && (keyword.length > 3 || end == text.length || !text[end].isLetterOrDigit())
            }?.let { Triple(it, keyword.length, theme) }
        }
        return all.filter { hit -> all.none { it.first == hit.first && it.second > hit.second } }
    }

    private companion object {
        val DELIMITED = Regex("\\|[^|\\s]{1,8}\\||\\[[^\\]]{1,12}]")
    }
}
