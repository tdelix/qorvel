package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.text.folded

/**
 * The title shown of a movie, made from the name its provider delivers, which stays as it is for whatever searches or compares movies.
 *
 * Only a label it begins with goes, for the language or the country of the version: `|FR| Alpha`, `FR| Alpha`, `[FR] Alpha`, `(FR) Alpha`,
 * `FR: Alpha`, `FR - Alpha`. A title is never cut on a doubt: `24: Alpha`, `It - Alpha` and `US` are titles.
 */
object MovieTitles {
    /** Beyond, a text is no title: it is shown as delivered. */
    private const val MAX_LENGTH = 512

    /** What tells a version and is no place, whatever its delimiter. */
    private val VERSIONS = setOf("EN", "ENG", "FRE", "GER", "SPA", "MULTI", "MULTISUB", "VF", "VFF", "VFQ", "VO", "VOST", "VOSTFR", "SUB", "DUB", "QC")

    /**
     * The places read before a colon or a dash, which titles have too. Those that are a word or a title as well are not among them, be they
     * in capitals: `IT - Alpha`, `US: Alpha`, `PS: Alpha`, `IO`, `MA`, `NO`, `CHE`.
     */
    private val PLACES = setOf(
        "FR", "BE", "CH", "CA", "UK", "GB", "DE", "AT", "ES", "PT", "BR", "NL", "PL", "CZ", "SK", "HU", "RO", "BG", "GR", "TR", "RU", "UA", "AL", "HR", "RS", "BA", "MK",
        "SE", "DK", "FI", "AR", "IL", "IR", "JP", "KR", "CN", "MX", "FRA", "ESP", "ITA", "DEU", "POR", "USA", "LAT", "LATAM", "EX-YU", "EXYU", "ARABIC",
    )

    private val places by lazy { CountryDetector(ClassifyDictionaries.bundled) }

    /** The title shown for [name]; [name] itself without a label, or when nothing would be left of it. */
    fun shown(name: String): String {
        if (name.length > MAX_LENGTH) return name
        var text = name
        while (true) {
            val end = endOfLabel(text) ?: break
            val rest = text.substring(end).trim(' ', '|').removePrefix("- ").removePrefix(": ").trimStart()
            if (rest.none { it.isLetterOrDigit() }) break
            text = rest
        }
        return text
    }

    /**
     * What the movie [name] is sorted by: the title shown for it, without its case, its Latin accents, nor what comes before its first letter or digit.
     * `|FR| Été` is among the `e`, `(500) Alpha` among the `5`; an article counts. [name] itself when it has neither letter nor digit.
     */
    fun sortKey(name: String): String = shown(name).folded().dropWhile { !it.isLetterOrDigit() }.ifEmpty { name }

    /** Where the label [text] begins with ends, null without one. */
    private fun endOfLabel(text: String): Int? {
        NameScan.endOfLeadingBars(text)?.let { return it }
        val edge = NameScan.leading(text) ?: return null
        val label = edge.token
        // A label is in capitals; `It`, `Us` and `En` begin a title.
        if (label != label.uppercase()) return null
        val isLabel = when (text[edge.end - 1]) {
            '|', ']', ')' -> label in VERSIONS || label in QUALITY_MARKS || places.placeOf(label) != null
            else -> label in VERSIONS || label in PLACES
        }
        return edge.end.takeIf { isLabel }
    }
}
