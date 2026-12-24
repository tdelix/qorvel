package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.net.NetClient
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable

/**
 * Cuts a JSON answer into its top-level parts while it arrives, so that a list of 100 000 entries is
 * never held whole: each element of a top-level array goes to `onElement`, a top-level object to
 * `onObject`, as text. Structure only is checked here; each part is decoded by the caller.
 *
 * Works on bytes: no byte of a multi-byte UTF-8 character can be mistaken for `"`, `\`, a bracket
 * or a comma. A malformed or incomplete document, or a part over its limit unless told otherwise, fails with
 * [XtreamException.InvalidResponse]; a connection cut before its end fails the read itself, as the
 * body of a [NetClient] does.
 */
internal class JsonArrayStream private constructor(
    private val maxPartSize: Int,
    private val onObject: suspend (String) -> Unit,
    private val onElement: suspend (String) -> Unit,
    private val tooLarge: () -> XtreamException,
) {
    private var part = ByteArray(INITIAL_PART_SIZE)
    private var partLength = 0
    private var depth = 0
    private var inString = false
    private var escaped = false
    private var topLevelArray = false
    private var finished = false

    private suspend fun accept(byte: Byte) {
        if (finished) {
            if (!byte.isWhitespace()) throw XtreamException.InvalidResponse()
            return
        }
        if (depth == 0) return start(byte)
        if (inString) {
            append(byte)
            when {
                escaped -> escaped = false
                byte == BACKSLASH -> escaped = true
                byte == QUOTE -> inString = false
            }
            return
        }
        when (byte) {
            CLOSE_BRACE, CLOSE_BRACKET -> close(byte)
            COMMA -> if (topLevelArray && depth == 1) flushElement(required = true) else append(byte)
            else -> {
                if (byte == QUOTE) inString = true
                if (byte == OPEN_BRACE || byte == OPEN_BRACKET) depth++
                append(byte)
            }
        }
    }

    private fun start(byte: Byte) {
        when (byte) {
            OPEN_BRACKET -> topLevelArray = true
            OPEN_BRACE -> append(byte)
            else -> {
                if (!byte.isWhitespace()) throw XtreamException.InvalidResponse()
                return
            }
        }
        depth = 1
    }

    private suspend fun close(byte: Byte) {
        depth--
        if (depth > 0) return append(byte)
        if (topLevelArray) {
            if (byte != CLOSE_BRACKET) throw XtreamException.InvalidResponse()
            flushElement(required = false)
        } else {
            if (byte != CLOSE_BRACE) throw XtreamException.InvalidResponse()
            append(byte)
            onObject(takePart())
        }
        finished = true
    }

    private suspend fun flushElement(required: Boolean) {
        val text = takePart().trim()
        if (text.isEmpty()) {
            if (required) throw XtreamException.InvalidResponse()
            return
        }
        onElement(text)
    }

    private fun append(byte: Byte) {
        if (partLength == part.size) {
            // A channel entry or an account object is a few KiB: past the bound, the answer is not one.
            if (part.size >= maxPartSize) throw tooLarge()
            part = part.copyOf(minOf(part.size * 2, maxPartSize))
        }
        part[partLength++] = byte
    }

    private fun takePart(): String = part.decodeToString(0, partLength).also { partLength = 0 }

    private fun Byte.isWhitespace() = this == SPACE || this == TAB || this == LF || this == CR

    companion object {
        private const val INITIAL_PART_SIZE = 1024

        /** Largest top-level part kept, in bytes. */
        internal const val MAX_PART_SIZE = 1024 * 1024
        private const val READ_SIZE = 8192
        private const val QUOTE = '"'.code.toByte()
        private const val BACKSLASH = '\\'.code.toByte()
        private const val OPEN_BRACE = '{'.code.toByte()
        private const val CLOSE_BRACE = '}'.code.toByte()
        private const val OPEN_BRACKET = '['.code.toByte()
        private const val CLOSE_BRACKET = ']'.code.toByte()
        private const val COMMA = ','.code.toByte()
        private const val SPACE = ' '.code.toByte()
        private const val TAB = '\t'.code.toByte()
        private const val LF = '\n'.code.toByte()
        private const val CR = '\r'.code.toByte()

        /**
         * Reads [body] to its end; see the class. For an answer that is one large object, [maxPartSize], as [MAX_PART_SIZE], bounds what is
         * left of it once the members that [rule] refuses are out, as [JsonMembers] does; null keeps them all. A larger one fails with [tooLarge].
         */
        suspend fun read(
            body: ByteReadChannel,
            onObject: suspend (String) -> Unit,
            onElement: suspend (String) -> Unit,
            maxPartSize: Int = MAX_PART_SIZE,
            rule: JsonMembers.Rule? = null,
            tooLarge: () -> XtreamException = { XtreamException.InvalidResponse() },
        ) {
            val stream = JsonArrayStream(maxPartSize, onObject, onElement, tooLarge)
            val members = rule?.let { JsonMembers(it, stream::accept) }
            val buffer = ByteArray(READ_SIZE)
            while (true) {
                val count = body.readAvailable(buffer)
                if (count < 0) break
                for (index in 0 until count) if (members == null) stream.accept(buffer[index]) else members.accept(buffer[index])
            }
            if (!stream.finished) throw XtreamException.InvalidResponse()
        }
    }
}
