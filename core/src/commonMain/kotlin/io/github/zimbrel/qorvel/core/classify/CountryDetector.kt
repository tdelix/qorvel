package io.github.zimbrel.qorvel.core.classify

/**
 * Where a detected country comes from; shown on the Groups screen. Stored by name: values are added, never renamed.
 * [IPTV_ORG] is the channel database, [QORVEL_LIST] the app's own list where it corrects it.
 */
enum class CountryOrigin { TVG_COUNTRY, EPG_ID_SUFFIX, GROUP_OR_NAME, TVG_LANGUAGE, UNDETERMINED, IPTV_ORG, QORVEL_LIST }

/** A country (ISO 3166-1 alpha-2), a region of `regions.json` (`EX-YU`, `ARAB`, `LATAM`, `AFRICA`…) or nothing. */
sealed interface DetectedPlace {
    data class Country(val code: String) : DetectedPlace

    data class Region(val code: String) : DetectedPlace

    data object Undetermined : DetectedPlace
}

/** The detected place and the hint it was read from. */
data class CountryDetection(val place: DetectedPlace, val origin: CountryOrigin)

/**
 * Detects a channel's country from its hints, by order of confidence:
 * `tvg-country`, a delimited prefix of the name, suffix of the guide identifier, prefix or suffix of the group then of the name,
 * `tvg-language`, otherwise undetermined. Pure and without state: safe off the main thread.
 *
 * Providers reuse the guide of a channel of another country, while the prefix they write before the name is theirs: it wins
 * over a guide identifier of another place, which is kept when it is the same place or a country of the region of the prefix,
 * being the more precise. Labels are read with what providers mean by their codes (`AR` for Arabic channels) and, between
 * delimiters, with three-letter codes (`|MEX|`).
 */
class CountryDetector(dictionaries: ClassifyDictionaries) {
    private val codes = dictionaries.countries.codes.toSet()
    private val countryAliases = dictionaries.countries.aliases
    private val alpha3 = dictionaries.countries.alpha3
    private val regions = dictionaries.regions.regions
    private val regionAliases = dictionaries.regions.aliases.mapKeys { (alias, _) -> alias.normalized() }
    private val labels = dictionaries.regions.labels.mapKeys { (label, _) -> label.normalized() }
    private val languages = dictionaries.languages.languages

    /** [epgId] is the `tvg-id` of the channel; [guideId], the XMLTV identifier it was matched to, is read after it. */
    fun detect(
        tvgCountry: String?,
        epgId: String?,
        group: String?,
        name: String?,
        tvgLanguage: String?,
        guideId: String? = null,
    ): CountryDetection =
        fromTvgCountry(tvgCountry)?.let { CountryDetection(it, CountryOrigin.TVG_COUNTRY) }
            ?: fromPrefixOrGuide(namePrefix(name), fromEpgId(epgId) ?: fromEpgId(guideId))
            ?: (fromLabel(group) ?: fromLabel(name))?.let { CountryDetection(it, CountryOrigin.GROUP_OR_NAME) }
            ?: fromLanguage(tvgLanguage)?.let { CountryDetection(it, CountryOrigin.TVG_LANGUAGE) }
            ?: UNDETERMINED

    /** The place of a delimited prefix of [name] (`|DE| X`, `[DE] X`, `DE: X`, `DE - X`), or null. */
    fun namePrefix(name: String?): DetectedPlace? =
        name?.cleaned()?.let { LEADING.find(it) }?.let { labelPlace(it.groupValues[1], isDelimited = true) }

    /** Whether two places are apart: neither the same nor a region and one of its countries. */
    fun opposes(one: DetectedPlace, other: DetectedPlace): Boolean = one != other && !one.includes(other) && !other.includes(one)

    private fun fromPrefixOrGuide(prefix: DetectedPlace?, guide: DetectedPlace?): CountryDetection? = when {
        guide != null && (prefix == null || guide == prefix || prefix.includes(guide)) -> CountryDetection(guide, CountryOrigin.EPG_ID_SUFFIX)
        else -> prefix?.let { CountryDetection(it, CountryOrigin.GROUP_OR_NAME) }
    }

    private fun DetectedPlace.includes(other: DetectedPlace): Boolean =
        this is DetectedPlace.Region && other is DetectedPlace.Country && other.code in regions[code].orEmpty()

    /** `FR`, `be`, `UK`, `INT;FR`: the first value that names a place, `TV` and `SD` included. */
    private fun fromTvgCountry(value: String?): DetectedPlace? =
        value?.split(LIST_SEPARATORS)?.firstNotNullOfOrNull { place(it, notPlaces = emptySet()) }

    /**
     * `TF1.fr`, `BBCOne.uk`, `TF1.fr@SD`: the two letters after the last dot. A quality mark in capitals is one
     * (`TF1.SD`): guides write countries in lower case (`SudanTV.sd`).
     */
    private fun fromEpgId(value: String?): DetectedPlace? {
        val suffix = value?.substringBefore('@')?.substringAfterLast('.', missingDelimiterValue = "") ?: return null
        return if (suffix.length == 2 && suffix !in QUALITY_MARKS) place(suffix, COMMON_WORDS) else null
    }

    /**
     * A delimited code at the start or the end (`FR| SPORTS`, `[BE] RTBF`, `LATAM - Deportes`,
     * `News | UK`), the whole label (`EX-YU`), or a bare uppercase code ending it
     * (`Sport FR`), quality marks aside wherever they stand (`TF1 (FR) [SD]`). A bare code leading a label is never read (`AL JAZEERA`).
     */
    private fun fromLabel(value: String?): DetectedPlace? {
        val label = value?.cleaned() ?: return null
        val delimited = sequenceOf(LEADING, TRAILING).mapNotNull { it.find(label)?.groupValues?.get(1) }
        return delimited.firstNotNullOfOrNull { labelPlace(it, isDelimited = true) }
            ?: labelPlace(label.trim(*LABEL_EDGES), isDelimited = false)
            ?: bareSuffix(label)
    }

    /** Without its quality marks and empty brackets; null when nothing is left. */
    private fun String.cleaned(): String? = replace(QUALITY, " ").replace(EMPTY_BRACKETS, " ").trim().takeIf { it.isNotEmpty() }

    /**
     * A token of a label: what providers mean by it before the ISO code (`AR`, Arabic channels), then [place]. Three letters
     * are a code between delimiters only (`|MEX|`, `|LAT|`), a word otherwise (`Canal ARG`, a channel named `GEO`).
     */
    private fun labelPlace(token: String, isDelimited: Boolean): DetectedPlace? {
        val key = token.normalized()
        val isCode = isDelimited || key.length == 2
        val label = labels[key]?.takeIf { isCode }
        return when {
            label != null -> DetectedPlace.Region(label)
            else -> place(key) ?: alpha3[key]?.takeIf { isDelimited }?.let { DetectedPlace.Country(it) }
        }
    }

    /**
     * [label] without the delimited place it starts or ends with (`FR| TF1`, `TF1 (FR)`): the name alone.
     * What may belong to the name stays: a bare code (`Discovery ID`), and a region at the end, which tells
     * the language of a channel (`Al Jazeera (Arabic)`, `France 24 (AR)`).
     */
    fun withoutPlace(label: String): String = label
        .without(LEADING) { it != null }
        .without(TRAILING) { it is DetectedPlace.Country }

    private fun String.without(edge: Regex, accepts: (DetectedPlace?) -> Boolean): String =
        edge.find(this)?.takeIf { accepts(labelPlace(it.groupValues[1], isDelimited = true)) }?.let { removeRange(it.range) } ?: this

    private fun bareSuffix(label: String): DetectedPlace? {
        val last = label.split(WORD_SEPARATORS).lastOrNull { it.isNotEmpty() } ?: return null
        // Lowercase words are words ("Canal de Historia"); only an uppercase token may be a code.
        return if (last == last.uppercase() && last.any { it.isLetter() }) labelPlace(last, isDelimited = false) else null
    }

    /** `French`, `fra`, `fr`, `French,English`: the first language the dictionary knows. */
    private fun fromLanguage(value: String?): DetectedPlace? =
        value?.split(LIST_SEPARATORS)?.firstNotNullOfOrNull { language ->
            languages[language.trim().lowercase()]?.let { target ->
                if (target in codes) DetectedPlace.Country(target) else DetectedPlace.Region(target)
            }
        }

    /** One token resolved against codes, country aliases, regions and region spellings, [notPlaces] left out. */
    private fun place(token: String, notPlaces: Set<String> = NOT_IN_LABELS): DetectedPlace? {
        val key = token.normalized()
        return when {
            key in notPlaces -> null
            key in codes -> DetectedPlace.Country(key)
            key in countryAliases -> DetectedPlace.Country(countryAliases.getValue(key))
            key in regions -> DetectedPlace.Region(key)
            key in regionAliases -> DetectedPlace.Region(regionAliases.getValue(key))
            else -> null
        }
    }

    private companion object {
        val UNDETERMINED = CountryDetection(DetectedPlace.Undetermined, CountryOrigin.UNDETERMINED)

        /**
         * Tuvalu, Micronesia and the Cocos Islands only in `tvg-country`: elsewhere a television (`TV Breizh`,
         * `CNN.tv`), a radio (`Nostalgie FM`) and closed captions.
         */
        val COMMON_WORDS = setOf("TV", "FM", "CC")
        val NOT_IN_LABELS = COMMON_WORDS + QUALITY_MARKS

        val LIST_SEPARATORS = Regex("[,;|/]")
        val WORD_SEPARATORS = Regex("[\\s|:\\[\\]()]+")
        val LEADING = Regex("""^[\s|\[(]*([^|:\[\]()]+?)\s*(?:[|:\])]|\s-\s)""")
        val TRAILING = Regex("""(?:[|:\[(]|\s-\s)\s*([^|:\[\]()]+?)[\s|\])]*$""")
        val EMPTY_BRACKETS = Regex("""[\[(]\s*[\])]""")
        val LABEL_EDGES = charArrayOf(' ', '|', '[', ']', '(', ')', ':')
        val SPACES = Regex("\\s+")

        fun String.normalized(): String = trim().replace(SPACES, " ").uppercase()
    }
}
