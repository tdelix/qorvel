package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.epg.ChannelNames

/**
 * Tells a large general channel by its name (`generalists.json`), its key as the guide match reads it: without case, accents,
 * punctuation, delimited country nor quality, and without a final time shift (`Das Erste +1`). A family covers its name
 * alone or followed by other words (`France 3 Alpes`), never another name that starts with the same letters (`France 24`).
 * Among them, some families name a channel per region ([isRegional]).
 * Built once: the keys are checked here, as they need the other dictionaries; every fault names the file.
 */
class GeneralistNames(dictionaries: ClassifyDictionaries) {
    private val names = ChannelNames(dictionaries)
    private val exact = HashMap<String, String>()
    private val families = HashMap<String, String>()
    private val regional = HashSet<String>()

    init {
        dictionaries.generalists.countries.forEach { (country, of) ->
            of.names.forEach { add(exact, it, country) }
            of.families.forEach { add(families, it, country) }
            of.regional.forEach { regional += keyOf(it)?.takeIf(families::containsKey) ?: throw DictionaryException("${DictionaryParser.GENERALISTS}: '$it' is no family") }
        }
    }

    private fun add(into: MutableMap<String, String>, name: String, country: String) {
        val key = keyOf(name) ?: throw DictionaryException("${DictionaryParser.GENERALISTS}: '$name' has no letter")
        if (key in exact || key in families) throw DictionaryException("${DictionaryParser.GENERALISTS}: '$name' is listed twice")
        into[key] = country
    }

    /** The country of the entry [name] is in, or null when it is in none. */
    fun countryOf(name: String?): String? {
        val words = name?.let { names.compared(it) }?.words?.let(::withoutShift) ?: return null
        exact[names.keyOf(words)]?.let { return it }
        return (words.size downTo 1).firstNotNullOfOrNull { size -> families[names.keyOf(words.take(size))] }
    }

    /** Whether [name] is that of a regional family followed by a region (`France 3 Alpes`), not by what only tells its stream apart. */
    fun isRegional(name: String?): Boolean {
        val words = name?.let { names.compared(withoutStreamMarks(it)) }?.words?.let(::withoutShift) ?: return false
        return (words.size - 1 downTo 1).any { size -> names.keyOf(words.take(size)) in regional && words.drop(size).any { it !in NO_REGION && it.length > 1 && it.all(Char::isLetter) } }
    }

    private fun keyOf(name: String): String? = names.compared(name)?.words?.let(::withoutShift)?.takeIf { it.isNotEmpty() }?.let(names::keyOf)

    /** `+1`, `+24`: the same channel later. `Canal+` keeps its `plus`. */
    private fun withoutShift(words: List<String>): List<String> =
        if (words.size > 2 && words[words.size - 2] == PLUS && words.last().all { it.isDigit() }) words.dropLast(2) else words

    private companion object {
        const val PLUS = "plus"

        /** Words after the name of a family that name no region. */
        val NO_REGION = setOf("secours", "backup", "national", "nationale", "france", "tv", "full", "ultra", "low", "raw", "dolby", "vision", PLUS)
    }
}
