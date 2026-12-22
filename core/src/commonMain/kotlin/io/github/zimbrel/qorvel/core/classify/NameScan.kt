package io.github.zimbrel.qorvel.core.classify

/** A part of a label at one of its ends ([start] to [end], excluded), delimiters included, and the [token] it holds. */
internal class LabelEdge(val start: Int, val end: Int, val token: String)

/**
 * The expressions every name of a list is read with, several times each. An expression costs a native object per use on Android, tens of
 * thousands for a large list, which its collector then runs after: a [plain][isPlain] text is read by hand instead, with the same result.
 * Any other goes through the expression: the engines of Android and of the desktop do not agree on all there is beyond.
 */
internal object NameScan {
    val SPACES = Regex("\\s+")
    val EMPTY_BRACKETS = Regex("""[\[(]\s*[\])]""")
    val LEADING = Regex("""^[\s|\[(]*([^|:\[\]()]+?)\s*(?:[|:\])]|\s-\s)""")
    val TRAILING = Regex("""(?:[|:\[(]|\s-\s)\s*([^|:\[\]()]+?)[\s|\])]*$""")

    /** A short prefix between bars at the start, a place or not: `|FR|`, `|TNT|`, `|EX-YU|`. */
    val LEADING_BARS = Regex("""^\s*\|[^|]{1,6}\|""")

    /** Words of the picture of a stream, no names: `HDR`, `50FPS`. */
    val STREAM_WORDS = Regex("""(?<![\p{L}\p{N}])(?:HDR10|HDR|\d*FPS)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

    /** Which feed of a stream it is, which a list shows as it tells two of one channel apart: `RAW`, `BACKUP`. */
    val FEED_WORDS = Regex("""(?<![\p{L}\p{N}])(?:RAW|BACKUP)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

    val WORD_SEPARATORS = Regex("[\\s|:\\[\\]()]+")

    private val MARKS = QUALITY_MARKS.toTypedArray()

    /** Letters that are an ASCII one in another case. */
    private const val TWINS = "ſİı"
    private const val MAX_BARS = 6

    /**
     * Whether every character is a printable ASCII one or an accented Latin letter: the only blank is then the space, the only digits
     * those of ASCII, and no letter but `a` to `z` is one of them in another case (`ſ` is an `s`, `ı` an `i`).
     */
    fun isPlain(text: String): Boolean {
        for (char in text) {
            if (char in ' '..'~') continue
            if (char !in 'À'..'ɏ' || char == '×' || char == '÷' || char in TWINS) return false
        }
        return true
    }

    /** Whether [text] may hold [word], in any case: true too when it is not [plain][isPlain], for an expression to tell. */
    fun mayHold(text: String, word: String): Boolean = text.contains(word, ignoreCase = true) || !isPlain(text)

    /** Whether [text] may begin with [word], in the same way. */
    fun mayBeginWith(text: String, word: String): Boolean = text.startsWith(word, ignoreCase = true) || !isPlain(text)

    /** [text] with a single space for each run of blanks. */
    fun singleSpaced(text: String): String = when {
        !isPlain(text) -> text.replace(SPACES, " ")
        "  " !in text -> text
        else -> buildString(text.length) {
            var before = '|'
            text.forEach { char ->
                if (char != ' ' || before != ' ') append(char)
                before = char
            }
        }
    }

    /** [text] with a space for each of its quality marks ([QUALITY]). */
    fun withoutQualities(text: String): String =
        if (isPlain(text)) replaceWords(text) { start, end -> qualityAt(text, start, end) != null } else text.replace(QUALITY, " ")

    /** The quality marks of [text], in capitals. */
    fun qualitiesOf(text: String): Set<String> {
        if (!isPlain(text)) return QUALITY.findAll(text).map { it.value.uppercase() }.toSet()
        var found: MutableSet<String>? = null
        forEachWord(text) { start, end -> qualityAt(text, start, end)?.let { mark -> (found ?: LinkedHashSet<String>().also { found = it }) += mark } }
        return found.orEmpty()
    }

    /** The quality mark the word from [start] to [end] of a plain text is, null for none; one before a `+` names an offer. */
    private fun qualityAt(text: String, start: Int, end: Int): String? {
        val mark = MARKS.firstOrNull { it.length == end - start && text.startsWith(it, start, ignoreCase = true) } ?: return null
        var next = end
        while (next < text.length && text[next] == ' ') next++
        val isOffer = next < text.length && text[next] == '+' && text.getOrNull(next + 1)?.isAsciiDigit() != true
        return mark.takeUnless { isOffer }
    }

    /** [text] with a space for each pair of brackets around nothing. */
    fun withoutEmptyBrackets(text: String): String {
        if ('[' !in text && '(' !in text) return text
        return if (isPlain(text) && !hasEmptyBrackets(text)) text else text.replace(EMPTY_BRACKETS, " ")
    }

    private fun hasEmptyBrackets(text: String): Boolean {
        for (index in text.indices) {
            if (text[index] != '[' && text[index] != '(') continue
            var next = index + 1
            while (next < text.length && text[next] == ' ') next++
            if (next < text.length && (text[next] == ']' || text[next] == ')')) return true
        }
        return false
    }

    /** [text] with a space for each word of the picture of a stream ([STREAM_WORDS]). */
    fun withoutStreamWords(text: String): String =
        if (isPlain(text)) replaceWords(text) { start, end -> isStreamWord(text, start, end) } else text.replace(STREAM_WORDS, " ")

    private fun isStreamWord(text: String, start: Int, end: Int): Boolean {
        if (text.isWord("HDR", start, end) || text.isWord("HDR10", start, end)) return true
        var letters = start
        while (letters < end && text[letters].isAsciiDigit()) letters++
        return text.isWord("FPS", letters, end)
    }

    /** [text] with a space for each word that tells its feed ([FEED_WORDS]). */
    fun withoutFeedWords(text: String): String = if (isPlain(text)) {
        replaceWords(text) { start, end -> text.isWord("RAW", start, end) || text.isWord("BACKUP", start, end) }
    } else {
        text.replace(FEED_WORDS, " ")
    }

    /** Where the prefix between bars [text] begins with ends ([LEADING_BARS]), null without one. */
    fun endOfLeadingBars(text: String): Int? {
        if (!isPlain(text)) return LEADING_BARS.find(text)?.let { it.range.last + 1 }
        var bar = 0
        while (bar < text.length && text[bar] == ' ') bar++
        if (bar == text.length || text[bar] != '|') return null
        val closing = text.indexOf('|', bar + 1)
        return if (closing - bar - 1 in 1..MAX_BARS) closing + 1 else null
    }

    /** The delimited token [text] begins with ([LEADING]): `FR` of `|FR| Alpha`, of `[FR] Alpha`, of `FR: Alpha` and of `FR - Alpha`. */
    fun leading(text: String): LabelEdge? {
        if (!isPlain(text)) return leadingByExpression(text)
        var start = 0
        var hasSpace = false
        while (start < text.length && text[start] in OPENING) hasSpace = hasSpace or (text[start++] == ' ')
        var at = start
        while (at < text.length) {
            val char = text[at]
            val isDash = char == '-' && at > start && text[at - 1] == ' ' && text.getOrNull(at + 1) == ' '
            if (at > start && (isDash || char in CLOSING)) return LabelEdge(0, if (isDash) at + 2 else at + 1, text.substring(start, at).trimEnd(' '))
            if (char in DELIMITERS) break
            at++
        }
        // The expression may still take one of the spaces before the token for one.
        return if (hasSpace) leadingByExpression(text) else null
    }

    /** The delimited token [text] ends with ([TRAILING]): `FR` of `Alpha (FR)`, of `Alpha | FR` and of `Alpha - FR`. */
    fun trailing(text: String): LabelEdge? {
        if (!isPlain(text)) return trailingByExpression(text)
        val last = text.indexOfLast { it !in ENDING }
        if (endsWithNothing(text, last)) return trailingByExpression(text)
        var delimiter = last
        while (delimiter >= 0 && text[delimiter] !in DELIMITERS) delimiter--
        if (delimiter >= 0 && text[delimiter] in OPENERS) return edgeAfter(text, delimiter, delimiter + 1, last)
        for (dash in delimiter + 2..last - 2) {
            if (text[dash] == '-' && text[dash - 1] == ' ' && text[dash + 1] == ' ') return edgeAfter(text, dash - 1, dash + 2, last)
        }
        return null
    }

    /** Whether what ends [text], after [last], begins with a delimiter: the expression may take the space that follows for a token. */
    private fun endsWithNothing(text: String, last: Int): Boolean =
        text.indexOf(' ', last + 1) >= 0 && (last < 0 || text[last] == '-' || text[last] in OPENERS || text.indexOf('|', last + 1) >= 0)

    /** The edge of a plain [text] from [start], whose token is between [from] and [last]; null when that is nothing. */
    private fun edgeAfter(text: String, start: Int, from: Int, last: Int): LabelEdge? {
        var token = from
        while (token <= last && text[token] == ' ') token++
        return if (token > last) null else LabelEdge(start, text.length, text.substring(token, last + 1))
    }

    /** The last word of [text] between blanks and delimiters ([WORD_SEPARATORS]), null without any. */
    fun lastWord(text: String): String? {
        if (!isPlain(text)) return text.split(WORD_SEPARATORS).lastOrNull { it.isNotEmpty() }
        val last = text.indexOfLast { it != ' ' && it !in DELIMITERS }
        if (last < 0) return null
        var start = last
        while (start > 0 && text[start - 1] != ' ' && text[start - 1] !in DELIMITERS) start--
        return text.substring(start, last + 1)
    }

    private fun leadingByExpression(text: String) = LEADING.find(text)?.toEdge()

    private fun trailingByExpression(text: String) = TRAILING.find(text)?.toEdge()

    private fun MatchResult.toEdge() = LabelEdge(range.first, range.last + 1, groupValues[1])

    /** Each run of letters and digits of a plain [text], from its start to its end, excluded. */
    private inline fun forEachWord(text: String, read: (Int, Int) -> Unit) {
        var start = 0
        while (start < text.length) {
            if (!text[start].isPlainWord()) {
                start++
                continue
            }
            var end = start + 1
            while (end < text.length && text[end].isPlainWord()) end++
            read(start, end)
            start = end
        }
    }

    /** The plain [text] with a space for each of its words that is [taken] out; [text] itself when none is. */
    private inline fun replaceWords(text: String, taken: (Int, Int) -> Boolean): String {
        var result: StringBuilder? = null
        var copied = 0
        forEachWord(text) { start, end ->
            if (taken(start, end)) {
                val into = result ?: StringBuilder(text.length).also { result = it }
                into.append(text, copied, start).append(' ')
                copied = end
            }
        }
        return result?.append(text, copied, text.length)?.toString() ?: text
    }

    private fun String.isWord(word: String, start: Int, end: Int): Boolean = end - start == word.length && startsWith(word, start, ignoreCase = true)

    private fun Char.isPlainWord(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || isAsciiDigit() || this >= 'À'

    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

    private const val OPENING = " |[("
    private const val OPENERS = "|:[("
    private const val CLOSING = "|:])"
    private const val ENDING = " |])"
    private const val DELIMITERS = "|:[]()"
}
