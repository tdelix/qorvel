package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.epg.ChannelNames
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * ISO 3166-1 alpha-2 codes known to the country detection (`core/dictionaries/countries.json`),
 * the non-ISO spellings providers use for some of them (`UK` → `GB`), and their alpha-3 codes (`MEX` → `MX`),
 * read between delimiters of a label only: bare, three letters are a word as often as a country.
 */
@Serializable
data class CountryDictionary(
    val version: Int,
    val codes: List<String>,
    val aliases: Map<String, String> = emptyMap(),
    val alpha3: Map<String, String> = emptyMap(),
)

/**
 * Regional aliases (`EX-YU`, `ARAB`, `LATAM`…) and the countries they group (`regions.json`),
 * the free spellings of those regions (`EXYU`, `ARABIC`), and the [labels]: what providers mean by a code in the
 * names of their channels and groups only (`AR` for Arabic channels, while `tvg-country` `AR` stays Argentina).
 */
@Serializable
data class RegionDictionary(
    val version: Int,
    val regions: Map<String, List<String>>,
    val aliases: Map<String, String> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
)

/**
 * Language (lowercase ISO 639 code, English or native name) → country or region it points to
 * (`languages.json`): the last resort of the country detection, `tvg-language`.
 */
@Serializable
data class LanguageDictionary(val version: Int, val languages: Map<String, String>)

/**
 * Theme → language → detection keywords (`themes.json`), in the five app languages at least; those of [WITHOUT_KEYWORD] have none, as
 * only what makes a channel a radio, a video on demand or one of a platform gives them. [guide] are the keywords of the categories and texts of the guides only (theme → keywords), never read in
 * a name; and [categories] the theme each category of the iptv-org database leads to, or [ADULT] for the one that makes a channel
 * adult rather than giving it a theme.
 */
@Serializable
data class ThemeDictionary(
    val version: Int,
    val themes: Map<String, Map<String, List<String>>>,
    val guide: Map<String, List<String>> = emptyMap(),
    val categories: Map<String, String> = emptyMap(),
) {
    companion object {
        const val ADULT = "adult"
        const val RADIO = "radio"
        const val REGIONAL = ThemeCodes.REGIONAL
        const val VOD_ENTERTAINMENT = ThemeCodes.VOD_ENTERTAINMENT
        const val VOD_KIDS = ThemeCodes.VOD_KIDS

        /** The platforms of free channels, each a theme of its own. */
        val PLATFORMS = ThemeCodes.PLATFORMS

        /** The themes no keyword leads to. */
        val WITHOUT_KEYWORD = setOf(RADIO, VOD_ENTERTAINMENT, VOD_KIDS) + PLATFORMS
    }
}

/**
 * What tells an adult channel or group by its name (`adult.json`, [AdultDetector]): [words], whole ones or runs of them, and
 * [stems], the beginnings of words. The [exceptions], runs of words too, are taken out of the name first.
 */
@Serializable
data class AdultDictionary(val version: Int, val words: List<String>, val stems: List<String>, val exceptions: List<String> = emptyList())

/** The one that tells by [dictionary]. */
fun AdultDetector(dictionary: AdultDictionary): AdultDetector = AdultDetector(dictionary.words, dictionary.stems, dictionary.exceptions)

/**
 * The large general channels, country by country (`generalists.json`): [names] whole, and [families], the name of a channel
 * followed by that of a region (`France 3 Alpes`, `NDR Niedersachsen`) or alone; [GeneralistNamesOf.regional] are the families whose channels of a region are
 * regional ones.
 */
@Serializable
data class GeneralistDictionary(val version: Int, val countries: Map<String, GeneralistNamesOf> = emptyMap())

/** Those of one country. */
@Serializable
data class GeneralistNamesOf(val names: List<String> = emptyList(), val families: List<String> = emptyList(), val regional: List<String> = emptyList())

/**
 * The house list of how words are written in the names of channels (`casing.json`, [TitleCase]): each form whole (`XTV`, `XyZ`), found
 * whatever its case. It corrects the copy of the database, which writes some words otherwise.
 */
@Serializable
data class CasingDictionary(val version: Int, val forms: List<String> = emptyList())

/** A bundled dictionary that cannot be read or breaks a rule: a build or test failure, never a runtime state. */
class DictionaryException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/** The classification dictionaries, versioned data files open to contributions. */
class ClassifyDictionaries(
    val countries: CountryDictionary,
    val regions: RegionDictionary,
    val themes: ThemeDictionary,
    val languages: LanguageDictionary,
    val adult: AdultDictionary,
    val generalists: GeneralistDictionary = GeneralistDictionary(version = 1),
    val casing: CasingDictionary = CasingDictionary(version = 1),
) {
    /** The one reader of the names: all that is told of a channel reads the same name, which it then reads once. */
    internal val names: ChannelNames by lazy { ChannelNames(this) }

    companion object {
        /** The dictionaries compiled into core from `core/dictionaries` (generated sources). */
        val bundled: ClassifyDictionaries by lazy {
            val files = BundledDictionarySources.files
            fun source(name: String) = files[name] ?: throw DictionaryException("$name: not bundled")
            val countries = DictionaryParser.countries(source(DictionaryParser.COUNTRIES))
            val regions = DictionaryParser.regions(source(DictionaryParser.REGIONS), countries)
            ClassifyDictionaries(
                countries = countries,
                regions = regions,
                themes = DictionaryParser.themes(source(DictionaryParser.THEMES)),
                languages = DictionaryParser.languages(source(DictionaryParser.LANGUAGES_FILE), countries, regions),
                adult = DictionaryParser.adult(source(DictionaryParser.ADULT)),
                generalists = DictionaryParser.generalists(source(DictionaryParser.GENERALISTS), countries),
                casing = DictionaryParser.casing(source(DictionaryParser.CASING)),
            )
        }
    }
}

/** Reads and validates one dictionary file; every fault names the file and what is wrong. */
object DictionaryParser {
    const val COUNTRIES = "countries.json"
    const val REGIONS = "regions.json"
    const val THEMES = "themes.json"
    const val LANGUAGES_FILE = "languages.json"
    const val ADULT = "adult.json"
    const val GENERALISTS = "generalists.json"
    const val CASING = "casing.json"

    /** The app languages every theme needs keywords in (resources of `:resources`). */
    val LANGUAGES = listOf("fr", "en", "nl", "de", "es")

    private val countryCode = Regex("[A-Z]{2}")
    private val alpha3Code = Regex("[A-Z]{3}")

    fun countries(text: String): CountryDictionary {
        val dictionary = decode<CountryDictionary>(COUNTRIES, text)
        requireVersion(COUNTRIES, dictionary.version)
        dictionary.codes.forEach { code ->
            ensure(COUNTRIES, countryCode.matches(code)) { "'$code' is not an ISO 3166-1 alpha-2 code" }
        }
        dictionary.codes.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.firstOrNull()?.let { code ->
            throw DictionaryException("$COUNTRIES: '$code' is listed twice")
        }
        val codes = dictionary.codes.toSet()
        dictionary.aliases.forEach { (alias, code) ->
            ensure(COUNTRIES, countryCode.matches(alias) && alias !in codes) {
                "alias '$alias' must be two uppercase letters that are not a code"
            }
            ensure(COUNTRIES, code in codes) { "alias '$alias' points to '$code', not a code" }
        }
        dictionary.alpha3.forEach { (alpha3, code) ->
            ensure(COUNTRIES, alpha3Code.matches(alpha3)) { "'$alpha3' is not an ISO 3166-1 alpha-3 code" }
            ensure(COUNTRIES, code in codes) { "alpha-3 '$alpha3' points to '$code', not a code" }
        }
        return dictionary
    }

    fun regions(text: String, countries: CountryDictionary): RegionDictionary {
        val dictionary = decode<RegionDictionary>(REGIONS, text)
        requireVersion(REGIONS, dictionary.version)
        val known = countries.codes.toSet()
        dictionary.regions.forEach { (region, members) ->
            ensure(REGIONS, members.isNotEmpty()) { "region '$region' has no country" }
            members.forEach { member ->
                ensure(REGIONS, member in known) { "region '$region' lists '$member', absent from $COUNTRIES" }
            }
        }
        dictionary.aliases.forEach { (alias, region) ->
            ensure(REGIONS, region in dictionary.regions) { "alias '$alias' points to '$region', not a region" }
        }
        dictionary.labels.forEach { (label, region) ->
            ensure(REGIONS, region in dictionary.regions) { "label '$label' points to '$region', not a region" }
        }
        return dictionary
    }

    fun themes(text: String): ThemeDictionary {
        val dictionary = decode<ThemeDictionary>(THEMES, text)
        requireVersion(THEMES, dictionary.version)
        dictionary.themes.forEach { (theme, byLanguage) ->
            if (theme in ThemeDictionary.WITHOUT_KEYWORD) {
                ensure(THEMES, byLanguage.values.all { it.isEmpty() }) { "theme '$theme' takes no keyword" }
                return@forEach
            }
            LANGUAGES.forEach { language ->
                val keywords = byLanguage[language].orEmpty()
                ensure(THEMES, keywords.isNotEmpty()) { "theme '$theme' has no keyword in '$language'" }
                ensure(THEMES, keywords.none { it.isBlank() }) { "theme '$theme' has a blank keyword in '$language'" }
            }
        }
        dictionary.guide.forEach { (theme, keywords) ->
            ensure(THEMES, theme in dictionary.themes && theme !in ThemeDictionary.WITHOUT_KEYWORD) { "guide keywords lead to '$theme', no theme" }
            ensure(THEMES, keywords.none { it.isBlank() }) { "theme '$theme' has a blank guide keyword" }
        }
        dictionary.categories.forEach { (category, theme) ->
            ensure(THEMES, theme == ThemeDictionary.ADULT || theme in dictionary.themes) {
                "category '$category' leads to '$theme', neither a theme nor '${ThemeDictionary.ADULT}'"
            }
        }
        return dictionary
    }

    fun languages(text: String, countries: CountryDictionary, regions: RegionDictionary): LanguageDictionary {
        val dictionary = decode<LanguageDictionary>(LANGUAGES_FILE, text)
        requireVersion(LANGUAGES_FILE, dictionary.version)
        ensure(LANGUAGES_FILE, dictionary.languages.isNotEmpty()) { "no language" }
        val places = countries.codes.toSet() + regions.regions.keys
        dictionary.languages.forEach { (language, place) ->
            // The detection looks languages up in lowercase: another spelling would never match.
            ensure(LANGUAGES_FILE, language.isNotBlank() && language == language.trim().lowercase()) {
                "language '$language' must be lowercase, without surrounding spaces"
            }
            ensure(LANGUAGES_FILE, place in places) { "language '$language' points to '$place', unknown" }
        }
        return dictionary
    }

    fun adult(text: String): AdultDictionary {
        val dictionary = decode<AdultDictionary>(ADULT, text)
        requireVersion(ADULT, dictionary.version)
        ensure(ADULT, dictionary.words.isNotEmpty() && dictionary.stems.isNotEmpty()) { "no word or no stem" }
        (dictionary.words + dictionary.exceptions).forEach { entry ->
            ensure(ADULT, entry.labelWords().isNotEmpty()) { "'$entry' has no word" }
        }
        dictionary.stems.forEach { stem ->
            ensure(ADULT, stem.labelWords() == listOf(stem)) { "stem '$stem' must be one word, lowercase and without accents" }
        }
        return dictionary
    }

    /** The form only: the keys of the names need the other dictionaries, [GeneralistNames] checks them. */
    fun generalists(text: String, countries: CountryDictionary): GeneralistDictionary {
        val dictionary = decode<GeneralistDictionary>(GENERALISTS, text)
        requireVersion(GENERALISTS, dictionary.version)
        val codes = countries.codes.toSet()
        dictionary.countries.forEach { (country, names) ->
            ensure(GENERALISTS, country in codes) { "'$country' is not a code of $COUNTRIES" }
            ensure(GENERALISTS, names.names.isNotEmpty() || names.families.isNotEmpty()) { "'$country' has no name" }
            (names.names + names.families).forEach { name ->
                ensure(GENERALISTS, name.isNotBlank()) { "'$country' has a blank name" }
            }
        }
        return dictionary
    }

    fun casing(text: String): CasingDictionary {
        val dictionary = decode<CasingDictionary>(CASING, text)
        requireVersion(CASING, dictionary.version)
        val seen = HashSet<String>()
        dictionary.forms.forEach { form ->
            ensure(CASING, form.isNotEmpty() && form.none { it.isWhitespace() } && form.any { it.isLetter() }) { "'$form' is not one word with a letter" }
            ensure(CASING, seen.add(form.uppercase())) { "'$form' is given twice" }
        }
        return dictionary
    }

    private inline fun <reified T> decode(file: String, text: String): T {
        // Decoding into a Map keeps the last of two equal keys: a repeated region or theme would vanish.
        duplicateKey(text)?.let { key -> throw DictionaryException("$file: key '$key' is repeated in one object") }
        return try {
            Json.decodeFromString<T>(text)
        } catch (e: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException: malformed JSON and wrong shapes alike.
            throw DictionaryException("$file: ${e.message}", e)
        }
    }

    /**
     * The first key written twice in the same JSON object, or null. Malformed text is left to the
     * decoder, which names the fault; this only walks strings, brackets and the key position.
     */
    private fun duplicateKey(text: String): String? {
        // One entry per open container: the keys seen for an object, null for an array.
        val containers = ArrayDeque<MutableSet<String>?>()
        var expectsKey = false
        var index = 0
        while (index < text.length) {
            when (text[index]) {
                '{' -> { containers.addLast(mutableSetOf()); expectsKey = true }
                '[' -> containers.addLast(null)
                '}', ']' -> { containers.removeLastOrNull(); expectsKey = false }
                ',' -> expectsKey = containers.lastOrNull() != null
                '"' -> {
                    val end = text.stringEnd(index)
                    if (expectsKey) {
                        // Unescaped by the decoder itself: "AB" and "\u0041B" are the same key.
                        val key = unescape(text.substring(index, minOf(end + 1, text.length))) ?: return null
                        if (containers.lastOrNull()?.add(key) == false) return key
                        expectsKey = false
                    }
                    index = end
                }
            }
            index++
        }
        return null
    }

    /** Index of the quote closing the string opened at [start], escapes skipped; [length] if unclosed. */
    private fun String.stringEnd(start: Int): Int {
        var index = start + 1
        while (index < length && this[index] != '"') index += if (this[index] == '\\') 2 else 1
        return minOf(index, length)
    }

    /** The value of a quoted JSON string, or null when malformed: the decoder then names the fault. */
    private fun unescape(quoted: String): String? =
        try {
            Json.decodeFromString<String>(quoted)
        } catch (e: IllegalArgumentException) {
            null
        }

    private fun requireVersion(file: String, version: Int) =
        ensure(file, version >= 1) { "version must be 1 or more, found $version" }

    private inline fun ensure(file: String, condition: Boolean, message: () -> String) {
        if (!condition) throw DictionaryException("$file: ${message()}")
    }
}
