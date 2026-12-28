package io.github.zimbrel.qorvel.core.classify

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What is read by hand is what the expressions read, on the names of the channel database as lists write them and on random texts. */
class NameScanTest {

    @Test
    fun theNamesOfTheDatabaseAreReadAsTheExpressionsReadThem() {
        val names = Csv.records(readBundledChannelDatabase(ChannelDatabase.CHANNELS)).drop(1).mapNotNull { it.getOrNull(1)?.ifBlank { null } }
        assertTrue(names.size > 10_000, "${names.size} names")
        names.forEachIndexed { index, name -> assertRead(DECORATIONS[index % DECORATIONS.size](name)) }
    }

    @Test
    fun randomTextsAreReadAsTheExpressionsReadThem() {
        val random = Random(22)
        repeat(RANDOM_TEXTS) { assertRead(List(random.nextInt(MAX_PIECES)) { PIECES.random(random) }.joinToString("")) }
    }

    /** Short ones, all of them: the delimiters alone, with blanks around. */
    @Test
    fun everyShortRunOfDelimitersIsReadAsTheExpressionsReadIt() {
        var texts = listOf("")
        repeat(SHORT) {
            texts = texts.flatMap { text -> SHORT_PIECES.map { text + it } }
            texts.forEach(::assertRead)
        }
    }

    /** Where the engines of Android and of the desktop may differ, or a letter is another one in another case, the expressions read. */
    @Test
    fun aPlainTextHasOneBlankAndTheLettersOfTheExpressions() {
        val word = Regex("[\\p{L}\\p{N}]")
        for (char in Char.MIN_VALUE..Char.MAX_VALUE) {
            val text = char.toString()
            if (!NameScan.isPlain(text)) continue
            assertEquals(char == ' ', NameScan.SPACES.matches(text), "blank ${char.code}")
            // What follows a mark makes it another word when it is a letter or a digit; a `+` makes an offer of it.
            if (char != '+') assertEquals(word.matches(text), NameScan.withoutQualities("HD$text") == "HD$text", "letter ${char.code}")
            if (char.code >= FIRST_ACCENT) ('a'..'z').forEach { assertFalse(Regex("$it", RegexOption.IGNORE_CASE).matches(text), "$it is ${char.code}") }
        }
        listOf(" ", "\t", "ſ", "K", "中", "★", "🔥").forEach { assertFalse(NameScan.isPlain(it), "${it.first().code}") }
    }

    private fun assertRead(text: String) {
        fun <T> same(what: String, expected: T, read: T) = assertEquals(expected, read, "$what of <$text>")
        same("spaces", text.replace(NameScan.SPACES, " "), NameScan.singleSpaced(text))
        same("without qualities", text.replace(QUALITY, " "), NameScan.withoutQualities(text))
        same("qualities", QUALITY.findAll(text).map { it.value.uppercase() }.toSet(), NameScan.qualitiesOf(text))
        same("brackets", text.replace(NameScan.EMPTY_BRACKETS, " "), NameScan.withoutEmptyBrackets(text))
        same("stream words", text.replace(NameScan.STREAM_WORDS, " "), NameScan.withoutStreamWords(text))
        same("feed words", text.replace(NameScan.FEED_WORDS, " "), NameScan.withoutFeedWords(text))
        same("bars", NameScan.LEADING_BARS.find(text)?.let { it.range.last + 1 }, NameScan.endOfLeadingBars(text))
        same("leading", NameScan.LEADING.find(text)?.toList(), NameScan.leading(text)?.toList())
        same("trailing", NameScan.TRAILING.find(text)?.toList(), NameScan.trailing(text)?.toList())
        same("last word", text.split(NameScan.WORD_SEPARATORS).lastOrNull { it.isNotEmpty() }, NameScan.lastWord(text))
        listOf("HDR", "event").forEach { word ->
            if (Regex(word, RegexOption.IGNORE_CASE).containsMatchIn(text)) assertTrue(NameScan.mayHold(text, word), "$word in <$text>")
            if (Regex("^$word", RegexOption.IGNORE_CASE).containsMatchIn(text)) assertTrue(NameScan.mayBeginWith(text, word), "$word at the head of <$text>")
        }
    }

    private fun MatchResult.toList() = listOf(range.first, range.last + 1, assertNotNull(groups[1]).value)

    private fun LabelEdge.toList() = listOf(start, end, token)

    private companion object {
        const val RANDOM_TEXTS = 200_000
        const val MAX_PIECES = 12
        const val SHORT = 6
        const val FIRST_ACCENT = 0x80

        val DECORATIONS = listOf<(String) -> String>(
            { it }, { "FR: $it HD" }, { "|FR| $it FHD" }, { "[BE] $it (FR)" }, { "UK - $it 4K HDR" }, { "|AR| ${it.uppercase()} HEVC | RS" },
            { "$it HD+" }, { "|EX-YU| |RS| $it 50FPS (DD+ 5.1)" }, { "$it +1 SD (backup)" }, { "FR| $it [VOD] RAW" }, { "$it  -  DE " },
        )

        val PIECES = listOf(
            " ", " ", "  ", "|", "[", "]", "(", ")", ":", "-", " - ", "+", "+1", "/", ".", "FR", "de", "Alpha", "É", "ß", "ı", "İ", "7", "HD", "hd", "FHD", "UHD", "SD",
            "4K", "HEVC", "H265", "HDR", "HDR10", "50", "FPS", "RAW", "backup", "event", "ſ", "K", " ", "\t", "★", "🔥", "ع", "中", "²", "\n",
        )
        val SHORT_PIECES = listOf(" ", "|", "[", ")", ":", "-", "A", "HD")
    }
}
