package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.CountryDetector
import io.github.zimbrel.qorvel.core.classify.DetectedPlace
import io.github.zimbrel.qorvel.core.classify.NameScan
import io.github.zimbrel.qorvel.core.text.folded
import kotlin.concurrent.Volatile

/**
 * A channel name reduced to what tells channels apart.
 *
 * @property key its words without case, accents, punctuation, spaces, country nor quality.
 * @property looseKey [key] without the plural of its words (`sports1` and `sport1`).
 * @property qualities the quality marks it had (`HD`).
 * @property words what [key] is made of.
 */
internal class ComparedName(val key: String, val looseKey: String, val qualities: Set<String>, val words: List<String>)

/** What two places say of each other; [UNKNOWN] when a country is missing or belongs to the region of the other. */
internal enum class PlaceRelation { SAME, UNKNOWN, OPPOSED }

/** Reads the names and the countries of channels, from a list or from a guide. */
internal class ChannelNames(dictionaries: ClassifyDictionaries) {
    private val countries = CountryDetector(dictionaries)
    private val regions = dictionaries.regions.regions

    private class Read(val name: String, val compared: ComparedName?)

    /** The last name read: whatever looks at a channel asks for the same one in a row. Replaced whole, for any thread to read it. */
    @Volatile
    private var last: Read? = null

    /** Null when [name] has no letter left to compare (`12`, `FR| HD`), or is no name at all. */
    fun compared(name: String): ComparedName? {
        last?.let { if (it.name == name) return it.compared }
        return read(name).also { last = Read(name, it) }
    }

    private fun read(name: String): ComparedName? {
        if (name.length > MAX_LENGTH) return null
        val spaced = name.readable()
        val words = words(countries.withoutPlace(NameScan.withoutQualities(spaced)))
        if (words.none { word -> word.any { it.isLetter() } }) return null
        return ComparedName(
            key = words.joined(),
            looseKey = words.map { it.withoutPlural() }.joined(),
            qualities = NameScan.qualitiesOf(spaced),
            words = words,
        )
    }

    /** The key [words] make, as [compared] joins them. */
    fun keyOf(words: List<String>): String = words.joined()

    /** The place an identifier of a guide ends with. */
    fun placeOfId(epgId: String?): DetectedPlace = detect(epgId = epgId)

    /** The place the name of a channel or of a group gives. */
    fun placeOfLabel(label: String?): DetectedPlace =
        detect(label = label?.takeIf { it.length <= MAX_LENGTH }?.readable())

    /** The place all of [hints] agree on, the country rather than its region; null when they disagree. */
    fun agreed(hints: List<DetectedPlace>): DetectedPlace? {
        val places = hints.filter { it != DetectedPlace.Undetermined }.distinct()
        return when {
            disagree(places) -> null
            else -> places.find { it is DetectedPlace.Country } ?: places.firstOrNull() ?: DetectedPlace.Undetermined
        }
    }

    fun disagree(places: List<DetectedPlace>): Boolean =
        places.indices.any { i -> (0 until i).any { j -> relation(places[i], places[j]) == PlaceRelation.OPPOSED } }

    private fun detect(epgId: String? = null, label: String? = null): DetectedPlace =
        countries.detect(tvgCountry = null, epgId = epgId, group = null, name = label, tvgLanguage = null).place

    /** A region facing nothing is opposed: `France 24 (Arabic)` is not `France 24`. */
    fun relation(one: DetectedPlace, other: DetectedPlace): PlaceRelation = when {
        one == other -> if (one == DetectedPlace.Undetermined) PlaceRelation.UNKNOWN else PlaceRelation.SAME
        one is DetectedPlace.Country && other == DetectedPlace.Undetermined -> PlaceRelation.UNKNOWN
        other is DetectedPlace.Country && one == DetectedPlace.Undetermined -> PlaceRelation.UNKNOWN
        one.includes(other) || other.includes(one) -> PlaceRelation.UNKNOWN
        else -> PlaceRelation.OPPOSED
    }

    private fun DetectedPlace.includes(other: DetectedPlace): Boolean =
        this is DetectedPlace.Region && other is DetectedPlace.Country && other.code in regions[code].orEmpty()

    /** Single spaces, and one `+` however it is written (`TF1⁺¹`). */
    private fun String.readable(): String {
        val spaced = NameScan.singleSpaced(this)
        return if (spaced.any { it in PLUS }) spaced.map { if (it in PLUS) '+' else it }.joinToString("") else spaced
    }

    /** `+` is a word: `Canal+` is not `Canal`, nor `ITV +1` the same schedule as `ITV`. */
    private fun words(text: String): List<String> = buildString {
        text.folded().forEach { char ->
            when {
                char in EMOJI_SELECTORS -> append(' ')
                char.isLetterOrDigit() -> append(char)
                char == '+' -> append(" plus ")
                // No mark of a script among them, and most of a name: their category is not asked for.
                char <= '~' -> append(' ')
                char.category in WORD_CATEGORIES -> append(char)
                else -> append(' ')
            }
        }
    }.split(' ').filter { it.isNotEmpty() }

    /** Without spaces (`TV5 Monde`, `TV 5 Monde`), except between two numbers (`Sport 1 2`, `Sport 12`). */
    private fun List<String>.joined(): String = buildString {
        this@joined.forEach { word ->
            if (isNotEmpty() && last().isDigit() && word.first().isDigit()) append(' ')
            append(word)
        }
    }

    private fun String.withoutPlural(): String = if (length >= MIN_PLURAL && endsWith('s')) dropLast(1) else this

    private companion object {
        /** Beyond, a text is no name of a channel. */
        const val MAX_LENGTH = 256
        const val MIN_PLURAL = 4
        const val PLUS = "⁺＋﹢"

        /** Say how the symbol before them is drawn; marks to Unicode, but of no script. */
        val EMOJI_SELECTORS = '\uFE00'..'\uFE0F'

        /** The vowel signs of the Indian and Arabic scripts, and the raised digits. */
        val WORD_CATEGORIES =
            setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.OTHER_NUMBER)
    }
}
