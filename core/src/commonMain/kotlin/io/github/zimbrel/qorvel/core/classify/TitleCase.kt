package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.text.folded

/**
 * A name delivered all in Latin capitals (`ALPHA SPORT 2`), written as one writes it (`Alpha Sport 2`), its acronyms kept (`XTV`). Any other
 * name stays as delivered: the provider chose its case.
 *
 * In this order: the [house] list, word by word; the case of the whole name as the database writes it ([wholeName], letter for letter);
 * the form the database writes each word in most ([table], upper-case word → form); then [ofUnknown]. A word the database writes in
 * lowercase (`de`) is so but first. A word is made of letters and digits, with `.`, `&` and `-` inside and `+` at its end (`XYZ+`): an
 * apostrophe parts an elision (`L'ALPHA`). Case changes never depend on the language of the device.
 *
 * @param wholeName the name the database writes whole for a name in capitals, or null.
 */
class TitleCase(
    private val table: Map<String, String> = emptyMap(),
    house: List<String> = emptyList(),
    private val wholeName: (String) -> String? = { null },
) {
    private val house: Map<String, String> = house.associateBy { it.uppercase() }

    fun of(name: String): String {
        if (name.length > MAX_LENGTH || !isAllInLatinCapitals(name)) return name
        val whole = wholeName(name)?.let { sameLetters(name, it) }
        return when {
            whole == null -> replaceWords(name) { word, isFirst -> ofWord(word, isFirst) }
            house.isEmpty() -> whole
            else -> replaceWords(whole) { word, _ -> house[word.uppercase()] ?: word }
        }
    }

    /** Each word of [text], its `+` set aside, as [cased] writes it. */
    private fun replaceWords(text: String, cased: (String, Boolean) -> String): String {
        var isFirst = true
        return WORD.replace(text) { found ->
            val word = found.value.trimEnd('+')
            (cased(word, isFirst) + found.value.substring(word.length)).also { isFirst = false }
        }
    }

    private fun ofWord(word: String, isFirst: Boolean): String {
        val key = word.uppercase()
        house[key]?.let { return it }
        table[key]?.let { form -> return if (isFirst && form.none { it.isUpperCase() }) capitalized(form) else form }
        if (word.any { it in COMPOUND }) {
            var first = isFirst
            return PART.replace(word) { part -> ofWord(part.value, first).also { first = false } }
        }
        return ofUnknown(word)
    }

    /** [name] with the case of [cased] when both have the same letters, one for one; otherwise null. */
    private fun sameLetters(name: String, cased: String): String? {
        val letters = cased.filter { it.isLetter() }
        var at = 0
        val result = buildString(name.length) {
            name.forEach { char ->
                if (!char.isLetter()) {
                    append(char)
                } else {
                    val other = letters.getOrNull(at++) ?: return null
                    if (other.uppercaseChar() != char) return null
                    append(other)
                }
            }
        }
        return result.takeIf { at == letters.length }
    }

    companion object {
        /** Beyond, a text is no name of a channel: it is shown as delivered. */
        private const val MAX_LENGTH = 256

        /** A word as [TitleCase] reads it, and as [CasingTable] counts it. */
        internal val WORD = Regex("""[\p{L}\p{N}]+(?:[.&\-][\p{L}\p{N}]+)*\+*""")
        private val PART = Regex("""[\p{L}\p{N}]+""")
        /** What joins the parts of a word, each read on its own when the word is not known whole. */
        internal const val COMPOUND = "&-"
        private const val VOWELS = "aeiouy"

        /**
         * The little words of the languages of the lists that are never acronyms, though of two letters: `LA ALPHA` is `La Alpha`, while
         * `ALPHA EQ` keeps `EQ`.
         */
        private val FUNCTION_WORDS = setOf(
            "LA", "LE", "DE", "DU", "EL", "EN", "UN", "ET", "AL", "DI", "IL", "DA", "DO", "AU", "IN", "OF", "ON", "TO", "OU",
        )

        /**
         * A word the database does not know: kept in capitals with a digit, a point, no vowel (`X3`, `X.Y`, `XTV`), or two letters that are no
         * function word (`EQ`); otherwise in title case, each part of it (`Alpha-Gamma`).
         */
        fun ofUnknown(word: String): String {
            val keeps = word.any { it.isDigit() || it == '.' } ||
                word.folded().none { it in VOWELS } ||
                (word.length == 2 && word.all { it.isLetter() } && word.uppercase() !in FUNCTION_WORDS)
            return if (keeps) word else PART.replace(word) { capitalized(it.value.lowercase()) }
        }

        private fun capitalized(word: String): String = word.replaceFirstChar { it.uppercaseChar() }

        /** Every letter of [name] Latin and none in lowercase, with one at least. */
        fun isAllInLatinCapitals(name: String): Boolean {
            var any = false
            name.forEach { char ->
                if (char.isLetter()) {
                    if (!char.isLatin() || char.isLowerCase()) return false
                    any = true
                }
            }
            return any
        }

        private fun Char.isLatin(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this in 'À'..'ɏ' || this in 'Ḁ'..'ỿ'
    }
}
