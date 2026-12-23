package io.github.zimbrel.qorvel.tv.ui.text

internal enum class TokenKind { NAME, NUMBER, SYMBOL, STRING, CHAR }

/**
 * @property text the source text; for a string, what stands between its quotes.
 * @property fixedText for a string, its text without templates nor escape sequences; empty otherwise.
 */
internal data class Token(
    val kind: TokenKind,
    val text: String,
    val line: Int,
    val lastLine: Int = line,
    val fixedText: String = "",
) {
    fun isSymbol(vararg symbols: String) = kind == TokenKind.SYMBOL && text in symbols

    fun isName(vararg names: String) = kind == TokenKind.NAME && text in names
}

/**
 * Splits a Kotlin source that compiles into tokens, without its comments. The code of a string template
 * follows its string, between a [TEMPLATE_OPEN] and a `}` symbol. Read by [HardcodedText].
 */
internal class KotlinLexer(private val source: String) {
    private val tokens = mutableListOf<Token>()
    private var at = 0
    private var line = 1

    fun tokens(): List<Token> {
        while (at < source.length) readToken()
        return tokens
    }

    private fun readToken() {
        val char = source[at]
        when {
            char.isWhitespace() -> advance(1)
            source.startsWith("//", at) -> advanceTo(source.indexOf('\n', at))
            source.startsWith("/*", at) -> skipBlockComment()
            char == '"' -> readString()
            char == '\'' -> readWhole(TokenKind.CHAR, CHARACTER)
            char == '`' -> readWhole(TokenKind.NAME, QUOTED_NAME)
            char.isDigit() -> readWhole(TokenKind.NUMBER, WORD)
            char.isLetter() || char == '_' -> readWhole(TokenKind.NAME, WORD)
            else -> readSymbol()
        }
    }

    private fun readWhole(kind: TokenKind, pattern: Regex) {
        val text = pattern.matchAt(source, at)?.value ?: source.substring(at, at + 1)
        tokens += Token(kind, text.trim('`'), line)
        advance(text.length)
    }

    private fun readSymbol() {
        val text = LONG_SYMBOLS.firstOrNull { source.startsWith(it, at) } ?: source.substring(at, at + 1)
        tokens += Token(TokenKind.SYMBOL, text, line)
        advance(text.length)
    }

    private fun skipBlockComment() {
        var depth = 0
        do {
            when {
                source.startsWith("/*", at) -> { depth++; advance(2) }
                source.startsWith("*/", at) -> { depth--; advance(2) }
                else -> advance(1)
            }
        } while (depth > 0 && at < source.length)
    }

    private fun readString() {
        val raw = source.startsWith(RAW_QUOTE, at)
        val quote = if (raw) RAW_QUOTE else "\""
        val firstLine = line
        val position = tokens.size
        advance(quote.length)
        val start = at
        val fixed = StringBuilder()
        while (at < source.length && !source.startsWith(quote, at)) {
            when {
                source.startsWith(TEMPLATE_OPEN, at) -> readTemplate()
                !raw && source[at] == '\\' -> fixed.append(readEscape())
                else -> {
                    val name = TEMPLATE_NAME.matchAt(source, at)?.value
                    if (name == null) fixed.append(source[at])
                    advance(name?.length ?: 1)
                }
            }
        }
        // A raw string may end with quotes of its own: the last three close it.
        while (raw && source.startsWith("\"", at + RAW_QUOTE.length)) advance(1)
        val text = source.substring(start, at)
        tokens.add(position, Token(TokenKind.STRING, text, firstLine, line, fixed.toString()))
        advance(quote.length)
    }

    private fun readTemplate() {
        tokens += Token(TokenKind.SYMBOL, TEMPLATE_OPEN, line)
        advance(TEMPLATE_OPEN.length)
        var depth = 1
        while (depth > 0 && at < source.length) {
            // A nested string adds its own tokens, braces included, always in pairs.
            if (source[at] == '{') depth++ else if (source[at] == '}') depth--
            readToken()
        }
    }

    private fun readEscape(): String {
        val unicode = UNICODE_ESCAPE.matchAt(source, at)
        advance(unicode?.value?.length ?: 2)
        return unicode?.groupValues?.get(1)?.toInt(16)?.toChar()?.toString().orEmpty()
    }

    private fun advance(count: Int) = advanceTo(at + count)

    /** Moves to [end], the end of the source when it is missing or beyond. */
    private fun advanceTo(end: Int) {
        val target = if (end < 0) source.length else minOf(end, source.length)
        line += source.substring(at, target).count { it == '\n' }
        at = target
    }

    companion object {
        const val TEMPLATE_OPEN = "\${"
        private const val RAW_QUOTE = "\"\"\""
        private val LONG_SYMBOLS = listOf("===", "!==", "==", "!=", "->", "?:", "?.", "&&", "||", "::")
        private val WORD = Regex("""\w+""")
        private val QUOTED_NAME = Regex("""`[^`]+`""")
        private val CHARACTER = Regex("""'(?:\\.|[^'\\])[^']*'""")
        private val TEMPLATE_NAME = Regex("""\$(?:[\p{L}_]\w*|`[^`]+`)""")
        private val UNICODE_ESCAPE = Regex("""\\u([0-9a-fA-F]{4})""")
    }
}
