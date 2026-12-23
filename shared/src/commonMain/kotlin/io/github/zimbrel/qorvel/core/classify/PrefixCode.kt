package io.github.zimbrel.qorvel.core.classify

/** The code before the name of a channel, as its provider delivers it. */
object PrefixCode {
    private const val MAX_LENGTH = 6

    /**
     * The code of the delimited prefix of [name] (`ARG` of `|ARG| Beta`, `BE` of `[BE] Beta`), what tells two lines of the same name in
     * one group apart; null without one. Read without an expression, as it is for each such line of a list.
     */
    fun of(name: String): String? {
        val start = name.indexOfFirst { it != ' ' }.takeIf { it >= 0 } ?: return null
        val closing = when (name[start]) {
            '|' -> '|'
            '[' -> ']'
            '(' -> ')'
            else -> null
        }
        val end = if (closing != null) {
            name.indexOf(closing, start + 1)
        } else {
            listOf(name.indexOf(':', start), name.indexOf(" - ", start), name.indexOf('|', start)).filter { it > start }.minOrNull() ?: -1
        }
        if (end < 0) return null
        return within(name.substring(if (closing != null) start + 1 else start, end))
    }

    /** What [prefix] holds once its delimiters are gone, when it is short enough to be a code. */
    fun within(prefix: String): String? =
        prefix.trim(' ', '|', '[', ']', '(', ')', ':', '-').trim().takeIf { it.isNotEmpty() && it.length <= MAX_LENGTH && ' ' !in it }
}
