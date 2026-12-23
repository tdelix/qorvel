package io.github.zimbrel.qorvel.core.classify

/**
 * The age from which a programme rated [value] by [system] is meant to be seen, 0 for everyone: one scale for all the systems. Null when
 * it has no rating that can be read: a system that is not known or not told, another value than its own, or one that says it is not rated.
 * Case, spaces and signs are ignored, as guides write them in many ways: `-12`, `PG-13`, `TV-MA`, `ab 12`.
 */
fun ageOf(system: String?, value: String): Int? {
    val rules = system?.letters()?.let(SYSTEMS::get) ?: return null
    return rules.named[value.letters().removePrefix("RATED")]
        ?: if (rules.writesAges) value.highestAge() else TELEVISION.find(value.uppercase())?.let { rules.named[it.value.letters()] }
}

/**
 * The same for the ratings of a programme as its row keeps them: one per line, the system, a tab, the value. The highest age of those that
 * can be read; null without any.
 */
fun ageOf(ratings: String?): Int? =
    ratings?.lines()?.mapNotNull { line -> ageOf(line.substringBefore('\t', missingDelimiterValue = ""), line.substringAfter('\t')) }?.maxOrNull()

/** How a system writes its ratings: the [named] ones, then, when it [writesAges], the age itself, whatever is around it. */
private class RatingRules(val writesAges: Boolean, vararg named: Pair<String, Int>) {
    val named = named.toMap()
}

/** Those of a cinema and of a TV channel: the guides mix them under one system. */
private val UNITED_STATES = RatingRules(
    writesAges = false,
    "G" to 0, "PG" to 10, "PG13" to 13, "R" to 17, "NC17" to 18, "X" to 18,
    "TVY" to 0, "TVG" to 0, "TVY7" to 7, "TVY7FV" to 7, "TVPG" to 10, "TV14" to 14, "TVMA" to 17,
)
private val FRANCE = RatingRules(writesAges = true, "TP" to 0, "TOUTPUBLIC" to 0, "TOUSPUBLICS" to 0)
private val GERMANY = RatingRules(writesAges = true)
private val GAMES = RatingRules(writesAges = true)
private val NETHERLANDS = RatingRules(writesAges = true, "AL" to 0, "ALLELEEFTIJDEN" to 0)
private val SPAIN = RatingRules(writesAges = true, "A" to 0, "TP" to 0, "APTA" to 0, "X" to 18)
private val UNITED_KINGDOM = RatingRules(writesAges = true, "U" to 0, "UC" to 0, "PG" to 8)

/** By name, as [letters] reads it. */
private val SYSTEMS = mapOf(
    "CSA" to FRANCE, "ARCOM" to FRANCE,
    "FSK" to GERMANY,
    "MPAA" to UNITED_STATES, "MPA" to UNITED_STATES, "VCHIP" to UNITED_STATES, "TVPARENTALGUIDELINES" to UNITED_STATES,
    "MOTIONPICTUREASSOCIATIONOFAMERICA" to UNITED_STATES, "USAPARENTALRATING" to UNITED_STATES,
    "PEGI" to GAMES,
    "KIJKWIJZER" to NETHERLANDS, "NICAM" to NETHERLANDS,
    "ICAA" to SPAIN,
    "BBFC" to UNITED_KINGDOM,
)

/** Above, it is a year or a score. */
private val AGES = 0..21

private val NUMBER = Regex("\\d+")

/** An American one of television, what it warns of left out: `TV-MA-LSV`. */
private val TELEVISION = Regex("^TV-?(Y7|Y|G|PG|14|MA)\\b")

private fun String.letters() = uppercase().filter { it.isLetterOrDigit() }

/** Null when there is none. Nothing tells which one of several is the age: the highest lets the fewest see it. */
private fun String.highestAge(): Int? = NUMBER.findAll(this).mapNotNull { it.value.toIntOrNull() }.filter { it in AGES }.maxOrNull()
