package io.github.zimbrel.qorvel.core.sources.xtream

/**
 * Leaves out of a JSON text, as it arrives, the members of its objects that [keeps] refuses, whatever they hold: what is left is passed on
 * to [sink], and is JSON as long as the text was. Texts no one reads, such as the plots, are thus never held, however many they are.
 *
 * It works on bytes, as [JsonArrayStream] does, and leaves to it to find what is malformed: an unfinished text stays so. [keeps] is given
 * the name of a member and how many brackets it is within, 1 for those of a top-level object; a name with an escape is given as it is written.
 */
internal class JsonMembers(private val keeps: (name: String, depth: Int) -> Boolean, private val sink: suspend (Byte) -> Unit) {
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

    suspend fun accept(byte: Byte) {
        if (inString) return inString(byte)
        val level = levels.lastOrNull()
        when (byte) {
            QUOTE -> {
                inString = true
                inName = !isSkipping && level?.isAtName == true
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
        when {
            escaped -> escaped = false
            byte == BACKSLASH -> escaped = true
            byte == QUOTE -> inString = false
        }
        // One too long to be of any use is cut: it is refused all the same.
        if (inName) { if (inString && name.size < LONGEST_NAME) name += byte } else pass(byte)
        if (!inString) inName = false
    }

    private suspend fun named(level: Level) {
        level.isAtName = false
        if (!keeps(name.toByteArray().decodeToString(), levels.size)) {
            isSkipping = true
            skipped = 0
            return
        }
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
