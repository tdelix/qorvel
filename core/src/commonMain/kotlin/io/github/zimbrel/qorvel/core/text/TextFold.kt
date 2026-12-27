package io.github.zimbrel.qorvel.core.text

/**
 * This text in locale-invariant lower case without its Latin accents, to compare what two sources wrote:
 * `Fußball` and `FUSSBALL` read the same. `java.text.Normalizer` is not in common code.
 *
 * Never for a key that tells what a stored row is: the M3U keys have a table of their own (`M3uKey`), which is part of their format. `sort_name`, of the
 * movies and of the series, is made with this one: it only sorts them, and is written anew each time their catalogue is read.
 */
internal fun String.folded(): String = buildString(length) {
    this@folded.lowercase().forEach { char ->
        if (char < FIRST_ACCENT) append(char) else if (char !in COMBINING_ACCENTS) append(FOLDS[char] ?: char)
    }
}

/** Nothing below is folded, and most of a name is. */
private const val FIRST_ACCENT = '\u0080'

/** Accents written as characters of their own. The marks of other scripts are vowels, not accents. */
private val COMBINING_ACCENTS = '\u0300'..'\u036F'

private val FOLDS: Map<Char, String> = buildMap {
    fun fold(letters: String, to: String) = letters.forEach { put(it, to) }
    fold("àáâãäåāăą", "a")
    fold("æ", "ae")
    fold("çćĉċč", "c")
    fold("ďđ", "d")
    fold("èéêëēĕėęě", "e")
    fold("ĝğġģ", "g")
    fold("ĥħ", "h")
    fold("ìíîïĩīĭįı", "i")
    fold("ĵ", "j")
    fold("ķ", "k")
    fold("ĺļľŀł", "l")
    fold("ñńņňŉ", "n")
    fold("òóôõöøōŏő", "o")
    fold("œ", "oe")
    fold("ŕŗř", "r")
    fold("śŝşšș", "s")
    fold("ß", "ss")
    fold("ţťŧț", "t")
    fold("ùúûüũūŭůűų", "u")
    fold("ŵ", "w")
    fold("ýÿŷ", "y")
    fold("źżž", "z")
}
