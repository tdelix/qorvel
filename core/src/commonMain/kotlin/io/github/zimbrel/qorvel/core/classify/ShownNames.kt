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
        val code = prefix?.let { PrefixCode.within(text.substring(0, it)) }
        if (prefix != null) text = text.substring(prefix)
        while (true) text = NameScan.endOfLeadingBars(text)?.let { text.substring(it) } ?: break
        if ('(' in text) text = text.replace(SOUND_TAGS, " ")
        text = NameScan.singleSpaced(NameScan.withoutEmptyBrackets(NameScan.withoutQualities(NameScan.withoutStreamWords(text)))).trim(*EDGES)
        if (code != null) {
            NameScan.trailing(text)?.takeIf { it.token.trim().equals(code, ignoreCase = true) }?.let { text = text.removeRange(it.start, it.end).trim(*EDGES) }
        }
        return if (text.any { it.isLetterOrDigit() }) text else name
    }
}
