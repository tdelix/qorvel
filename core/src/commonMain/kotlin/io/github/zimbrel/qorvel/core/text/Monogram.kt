package io.github.zimbrel.qorvel.core.text

import io.github.zimbrel.qorvel.core.classify.QUALITY

/**
 * What stands for a channel without a logo: the first letter of each word of its [name], a word with a digit whole,
 * [LENGTH] characters in all. `France 24` gives `F24`. The quality and the country prefix
 * (`FR| `) are left out, unless the name has nothing else; null without any letter or digit.
 *
 * The prefix is told by its shape alone: the countries are in dictionaries, too slow to read for a row being drawn.
 */
fun monogram(name: String): String? {
    val letters = name.replace(QUALITY, " ").replace(COUNTRY_PREFIX, "").initials().ifEmpty { name.initials() }
    return letters.joinToString("").uppercase().ifEmpty { null }
}

/** Letters or digits, each with its marks. */
private fun String.initials(): List<String> = WORD.findAll(this)
    .map { it.value }
    .flatMap { word ->
        val letters = LETTER.findAll(word).map { it.value }
        if (word.any { it.isDigit() }) letters else letters.take(1)
    }
    .take(LENGTH)
    .toList()

private const val LENGTH = 3

private val LETTER = Regex("""[\p{L}\p{N}]\p{M}*""")
private val WORD = Regex("""(?:[\p{L}\p{N}]\p{M}*)+""")

/** `FR| `, `|FR| `, `[FR] `, `FR: `. */
private val COUNTRY_PREFIX = Regex("""^\s*[|\[(]?\s*\p{Lu}{2,3}\s*[|\])❘┃:]\s*""")
