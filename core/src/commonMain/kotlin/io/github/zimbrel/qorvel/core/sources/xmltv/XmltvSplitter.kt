package io.github.zimbrel.qorvel.core.sources.xmltv

/**
 * Cuts a guide into its `<channel>` and `<programme>` elements while it arrives, byte by byte, so
 * that a guide of hundreds of megabytes is never held whole: only the element in progress is kept,
 * up to `maxElementBytes`.
 *
 * Structure only is followed here: tags (quoted attribute values included), comments, CDATA sections,
 * declarations and processing instructions, so that none of them can open or close an element by
 * mistake. Each element is read by the caller. Works on bytes: in UTF-8, no byte of a multi-byte
 * character can be mistaken for `<`, `>` or a quote.
 *
 * Tolerance: an element never closed before the next `<channel>` or `<programme>` (or `</tv>`), or one
 * larger than the bound, is counted in [skipped] and the reading goes on.
 */
internal class XmltvSplitter(private val maxElementBytes: Int) {

    private enum class Mode { TEXT, TAG, BANG, COMMENT, CDATA, DECLARATION, INSTRUCTION }

    private var mode = Mode.TEXT

    // The element in progress, or the tag that may open one.
    private var part = ByteArray(minOf(INITIAL_PART_SIZE, maxElementBytes))
    private var partLength = 0
    private var overflow = false

    // Index in part of the '<' of the current tag, -1 once that tag was dropped by an overflow.
    private var tagStart = 0
    private var capturing: ByteArray? = null

    // The current tag: its name (only short names matter), whether it closes, the quote it is in.
    private val name = ByteArray(MAX_NAME)
    private var nameLength = 0
    private var nameDone = false
    private var closing = false
    private var quote: Byte = 0
    private var previous: Byte = 0

    // After "<!": what follows decides between a comment, a CDATA section and a declaration.
    private val bang = ByteArray(CDATA_OPEN.size)
    private var bangLength = 0

    // Markers seen in a row: '-' in a comment, ']' in a CDATA section.
    private var run = 0
    private var bracketDepth = 0

    private var rootSeen = false
    private var ended = false

    /** Elements skipped so far (never closed, or over the bound). */
    var skipped = 0
        private set

    /** Reads [byte]; true when it completes an element, then available from [takeElement]. */
    fun accept(byte: Byte): Boolean {
        if (ended) return false
        if (capturing != null || mode == Mode.TAG || mode == Mode.BANG) append(byte)
        return when (mode) {
            Mode.TEXT -> {
                if (byte == LT) openTag()
                false
            }
            Mode.TAG -> acceptInTag(byte)
            Mode.BANG -> {
                acceptAfterBang(byte)
                false
            }
            Mode.COMMENT -> {
                endsAfter(byte, DASH, 2)
                false
            }
            Mode.CDATA -> {
                endsAfter(byte, CLOSE_BRACKET, 2)
                false
            }
            Mode.DECLARATION -> {
                acceptInDeclaration(byte)
                false
            }
            Mode.INSTRUCTION -> {
                acceptInInstruction(byte)
                false
            }
        }
    }

    /** The element just completed, as text (malformed UTF-8 replaced). */
    fun takeElement(): String = part.decodeToString(0, partLength).also { partLength = 0 }

    /** Checks the end of the body: a `<tv>` root was opened, and closed. */
    fun finish() {
        if (!rootSeen) throw XmltvException.NotXmltv()
        if (!ended) throw XmltvException.Truncated()
    }

    private fun openTag() {
        if (capturing == null || overflow) {
            // Outside an element only the tag is kept; in an overflowing one, nothing else is.
            partLength = 0
            if (capturing == null) overflow = false
        } else {
            partLength-- // the '<' was appended already: the tag starts on it
        }
        tagStart = partLength
        append(LT)
        mode = Mode.TAG
        nameLength = 0
        nameDone = false
        closing = false
        quote = 0
        previous = 0
    }

    private fun acceptInTag(byte: Byte): Boolean {
        if (quote != 0.toByte()) {
            if (byte == quote) quote = 0
            previous = byte
            return false
        }
        if (!nameDone) {
            when {
                nameLength == 0 && !closing && byte == SLASH -> closing = true
                nameLength == 0 && !closing && byte == BANG -> {
                    mode = Mode.BANG
                    bangLength = 0
                }
                nameLength == 0 && !closing && byte == QUESTION -> {
                    mode = Mode.INSTRUCTION
                    previous = 0
                }
                byte.isWhitespace() || byte == SLASH || byte == GT -> nameDone = true
                else -> {
                    if (nameLength < MAX_NAME) name[nameLength] = byte
                    nameLength++
                }
            }
            if (!nameDone) return false
        }
        when (byte) {
            QUOTE, APOSTROPHE -> quote = byte
            GT -> return tagComplete(selfClosing = previous == SLASH)
        }
        previous = byte
        return false
    }

    private fun tagComplete(selfClosing: Boolean): Boolean {
        mode = Mode.TEXT
        val element = elementName()
        val current = capturing
        if (current == null) {
            when {
                isName(TV) -> if (closing) ended = true else rootSeen = true
                element != null && !closing -> return startElement(element, selfClosing)
            }
            return false
        }
        return when {
            closing && element === current -> {
                capturing = null
                completeElement()
            }
            element != null && !closing -> {
                // The element in progress was never closed: skipped, the new one starts on this tag.
                skipped++
                restartOnTag()
                startElement(element, selfClosing)
            }
            closing && isName(TV) -> {
                skipped++
                capturing = null
                ended = true
                false
            }
            else -> false
        }
    }

    private fun startElement(element: ByteArray, selfClosing: Boolean): Boolean {
        if (selfClosing) return completeElement()
        capturing = element
        return false
    }

    private fun completeElement(): Boolean {
        if (!overflow) return true
        skipped++
        overflow = false
        partLength = 0
        return false
    }

    private fun restartOnTag() {
        if (tagStart < 0) {
            // This tag itself overflowed: the new element cannot be read either.
            overflow = true
            partLength = 0
            return
        }
        part.copyInto(part, 0, tagStart, partLength)
        partLength -= tagStart
        tagStart = 0
        overflow = false
    }

    private fun acceptAfterBang(byte: Byte) {
        if (bangLength < bang.size) bang[bangLength] = byte
        bangLength++
        val asComment = opens(COMMENT_OPEN)
        val asCdata = opens(CDATA_OPEN)
        when {
            asComment && bangLength == COMMENT_OPEN.size -> enter(Mode.COMMENT)
            asCdata && bangLength == CDATA_OPEN.size -> enter(Mode.CDATA)
            asComment || asCdata -> Unit
            else -> {
                mode = Mode.DECLARATION
                bracketDepth = 0
                acceptInDeclaration(byte)
            }
        }
    }

    // Whether the bytes after "<!" so far are a prefix of [marker].
    private fun opens(marker: ByteArray): Boolean {
        if (bangLength > marker.size) return false
        for (index in 0 until bangLength) if (bang[index] != marker[index]) return false
        return true
    }

    private fun enter(next: Mode) {
        mode = next
        run = 0
    }

    // Ends the comment or CDATA section on '>' after at least [count] [marker] bytes ("-->", "]]>").
    private fun endsAfter(byte: Byte, marker: Byte, count: Int) {
        if (byte == marker) {
            run++
            return
        }
        if (byte == GT && run >= count) mode = Mode.TEXT
        run = 0
    }

    // A processing instruction (the XML declaration included) ends on "?>" only: brackets mean nothing in it.
    private fun acceptInInstruction(byte: Byte) {
        if (byte == GT && previous == QUESTION) mode = Mode.TEXT
        previous = byte
    }

    // A DOCTYPE may carry an internal subset in brackets, with '>' inside it.
    private fun acceptInDeclaration(byte: Byte) {
        when (byte) {
            OPEN_BRACKET -> bracketDepth++
            CLOSE_BRACKET -> bracketDepth--
            GT -> if (bracketDepth <= 0) {
                mode = Mode.TEXT
                run = 0
            }
        }
    }

    private fun append(byte: Byte) {
        if (partLength == part.size) {
            if (part.size >= maxElementBytes) {
                // Over the bound: the element is dropped, only the next tags are still followed.
                overflow = true
                partLength = 0
                tagStart = -1
            } else {
                part = part.copyOf(minOf(part.size * 2, maxElementBytes))
            }
        }
        part[partLength++] = byte
    }

    private fun elementName(): ByteArray? = when {
        isName(CHANNEL) -> CHANNEL
        isName(PROGRAMME) -> PROGRAMME
        else -> null
    }

    private fun isName(expected: ByteArray): Boolean {
        if (nameLength != expected.size) return false
        for (index in expected.indices) if (name[index] != expected[index]) return false
        return true
    }

    private fun Byte.isWhitespace() = this == SPACE || this == TAB || this == LF || this == CR

    private companion object {
        const val INITIAL_PART_SIZE = 4096
        const val MAX_NAME = 16
        const val LT = '<'.code.toByte()
        const val GT = '>'.code.toByte()
        const val SLASH = '/'.code.toByte()
        const val BANG = '!'.code.toByte()
        const val QUESTION = '?'.code.toByte()
        const val QUOTE = '"'.code.toByte()
        const val APOSTROPHE = '\''.code.toByte()
        const val DASH = '-'.code.toByte()
        const val OPEN_BRACKET = '['.code.toByte()
        const val CLOSE_BRACKET = ']'.code.toByte()
        const val SPACE = ' '.code.toByte()
        const val TAB = '\t'.code.toByte()
        const val LF = '\n'.code.toByte()
        const val CR = '\r'.code.toByte()
        val TV = "tv".encodeToByteArray()
        val CHANNEL = "channel".encodeToByteArray()
        val PROGRAMME = "programme".encodeToByteArray()
        val COMMENT_OPEN = "--".encodeToByteArray()
        val CDATA_OPEN = "[CDATA[".encodeToByteArray()
    }
}
