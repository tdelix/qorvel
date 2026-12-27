package io.github.zimbrel.qorvel.core.sources.xtream

/**
 * Leaves out of a JSON text, as it arrives, the members of its objects that [rule] refuses, whatever they hold: what is left is passed on
 * to [sink], and is JSON as long as the text was. Texts no one reads, such as the plots, are thus never held, however many they are.
 *
 * It works on bytes, as [JsonArrayStream] does, and leaves to it to find what is malformed: an unfinished text stays so.
 */
internal class JsonMembers(private val rule: Rule, private val sink: suspend (Byte) -> Unit) {

    /**
     * What becomes of a member, given its name and how many brackets it is within, 1 for those of a top-level object; a name with an escape is
     * given as it is written.
     */
    fun interface Rule {
        fun keeps(name: String, depth: Int): Boolean

        /** The size in bytes at which a text held by a member that is kept is cut, between two characters; null leaves it whole. */
        fun longest(name: String, depth: Int): Int? = null

        /** A text that [longest] bounds has come to its end, [size] bytes of it being kept. */
        fun onBounded(size: Int) = Unit
    }

    private class Level(val isObject: Boolean) {
        var hasMember = false
        var isAtName = isObject
    }

    private val levels = ArrayList<Level>()
    private val name = ArrayList<Byte>()
    private var inString = false
    private var inName = false
    private var escaped = false

    /** The value being read is left out; [skipped] counts the brackets open in it. */
    private var isSkipping = false
    private var skipped = 0

    /** The size at which a text of the member being read is cut, null for none; [isCut] once it is, [kept] being the size of what was passed on. */
    private var room: Int? = null
    private var isCut = false
    private var kept = 0

    /** The digits still to come of an escape as `\u00e9`. */
    private var digits = 0

    suspend fun accept(byte: Byte) {
        if (inString) return inString(byte)
        val level = levels.lastOrNull()
        when (byte) {
            QUOTE -> {
                inString = true
                inName = !isSkipping && level?.isAtName == true
                isCut = false
                kept = 0
                if (inName) name.clear()
                pass(byte)
            }
            OPEN_BRACE, OPEN_BRACKET -> if (isSkipping) {
                skipped++
            } else {
                levels += Level(isObject = byte == OPEN_BRACE)
                sink(byte)
            }
            CLOSE_BRACE, CLOSE_BRACKET -> if (isSkipping && skipped > 0) {
                skipped--
            } else {
                isSkipping = false
                levels.removeLastOrNull()
                sink(byte)
            }
            COMMA -> if (isSkipping && skipped > 0) {
                Unit
            } else if (level?.isObject == true) {
                // Written before the next member that is kept.
                isSkipping = false
                level.isAtName = true
            } else {
                sink(byte)
            }
            COLON -> if (!isSkipping && level?.isAtName == true) named(level) else pass(byte)
            SPACE, TAB, LF, CR -> if (level?.isAtName != true) pass(byte)
            else -> pass(byte)
        }
    }

    private suspend fun inString(byte: Byte) {
        val isWithin = escaped || digits > 0 || byte in CONTINUED
        when {
            escaped -> {
                escaped = false
                if (byte == UNICODE) digits = 4
            }
            digits > 0 -> digits--
            byte == BACKSLASH -> escaped = true
            byte == QUOTE -> inString = false
        }
        val most = room
        if (most != null && !inName && !isSkipping) {
            if (kept >= most && !isWithin) isCut = true
            when {
                !inString -> rule.onBounded(kept)
                isCut -> return
                else -> kept++
            }
        }
        // One too long to be of any use is cut: it is refused all the same.
        if (inName) { if (inString && name.size < LONGEST_NAME) name += byte } else pass(byte)
        if (!inString) inName = false
    }

    private suspend fun named(level: Level) {
        level.isAtName = false
        val told = name.toByteArray().decodeToString()
        room = null
        if (!rule.keeps(told, levels.size)) {
            isSkipping = true
            skipped = 0
            return
        }
        room = rule.longest(told, levels.size)
        if (level.hasMember) sink(COMMA)
        level.hasMember = true
        sink(QUOTE)
        name.forEach { sink(it) }
        sink(QUOTE)
        sink(COLON)
    }

    private suspend fun pass(byte: Byte) {
        if (!isSkipping && !inName) sink(byte)
    }

    private companion object {
        const val LONGEST_NAME = 256
        const val UNICODE = 'u'.code.toByte()

        /** The bytes of a character after its first one: 0x80 to 0xBF. */
        val CONTINUED = Byte.MIN_VALUE..0xBF.toByte()
        const val QUOTE = '"'.code.toByte()
        const val BACKSLASH = '\\'.code.toByte()
        const val OPEN_BRACE = '{'.code.toByte()
        const val CLOSE_BRACE = '}'.code.toByte()
        const val OPEN_BRACKET = '['.code.toByte()
        const val CLOSE_BRACKET = ']'.code.toByte()
        const val COMMA = ','.code.toByte()
        const val COLON = ':'.code.toByte()
        const val SPACE = ' '.code.toByte()
        const val TAB = '\t'.code.toByte()
        const val LF = '\n'.code.toByte()
        const val CR = '\r'.code.toByte()
    }
}
