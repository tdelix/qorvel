package io.github.zimbrel.qorvel.core.classify

/**
 * The name a list shows of a channel, made from the one its provider delivers, which stays as it is for whatever compares channels.
 *
 * Without what the rest of the list already tells: the country prefix (`|FR| Alpha`, or `FR: Alpha` when the code is a place), the same
 * place repeated at the end (`(FR)`), the quality marks and the tags of the stream (`HDR`, `(DD+ 5.1)`). What tells two channels of a group
 * apart stays: another place at the end (`(Senegal)`, `| RS`), the tag of a platform (`[X.TV]`), another schedule (`+1`), an offer (`HD+`).
 */
object ShownNames {
    /** Beyond, a text is no name of a channel: it is shown as delivered. */
    private const val MAX_LENGTH = 256

    private val SOUND_TAGS = Regex(SOUND_TAG, RegexOption.IGNORE_CASE)
    private val EDGES = charArrayOf(' ', '|', ':', '-', '·')

    /**
     * The name shown for [name], [prefixPlace] being the place its delimited prefix names ([CountryDetector.namePrefix]); [name] itself when
     * nothing but marks would be left of it.
     */
    fun of(name: String, prefixPlace: DetectedPlace?): String {
        if (name.length > MAX_LENGTH) return name
        var text = name
        val prefix = NameScan.endOfLeadingBars(text) ?: if (prefixPlace != null) NameScan.leading(text)?.end else null
        val code = prefix?.let { codeOf(text.substring(0, it)) }
        if (prefix != null) text = text.substring(prefix)
        while (true) text = NameScan.endOfLeadingBars(text)?.let { text.substring(it) } ?: break
        if ('(' in text) text = text.replace(SOUND_TAGS, " ")
        text = NameScan.singleSpaced(NameScan.withoutEmptyBrackets(NameScan.withoutQualities(NameScan.withoutStreamWords(text)))).trim(*EDGES)
        if (code != null) {
            NameScan.trailing(text)?.takeIf { it.token.trim().equals(code, ignoreCase = true) }?.let { text = text.removeRange(it.start, it.end).trim(*EDGES) }
        }
        return if (text.any { it.isLetterOrDigit() }) text else name
    }

    /**
     * The code of the delimited prefix of [name] (`ARG` of `|ARG| Beta`, `BE` of `[BE] Beta`), what tells two lines of the same name in
     * one group apart; null without one. Read without an expression, as it is for each such line of a list.
     */
    fun prefixCode(name: String): String? {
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
        return codeOf(name.substring(if (closing != null) start + 1 else start, end))
    }

    /** What a prefix holds once its delimiters are gone, when it is short enough to be a code. */
    private fun codeOf(prefix: String): String? =
        prefix.trim(' ', '|', '[', ']', '(', ')', ':', '-').trim().takeIf { it.isNotEmpty() && it.length <= MAX_CODE && ' ' !in it }

    private const val MAX_CODE = 6
}
