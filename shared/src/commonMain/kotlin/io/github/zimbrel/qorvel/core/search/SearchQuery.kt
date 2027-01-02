package io.github.zimbrel.qorvel.core.search

import io.github.zimbrel.qorvel.core.text.searchable

/** A name as a [SearchQuery] looks for it, made once for all that is asked. */
class FindableName(name: String) {
    internal val words = " " + name.searchable()
}

/** What the user asked for: [words], each the beginning of a word of what is found, in any order. Equal as long as it finds the same. */
data class SearchQuery private constructor(val words: List<String>) {

    /** The FTS4 expression of [words]: they hold no character that means something in it, and its operators are in upper case. */
    val match: String get() = words.joinToString(" ") { "$it*" }

    /** How many letters and digits it is made of. */
    val letters: Int get() = words.sumOf { it.length }

    /** Whether [name] is found: null when it is not, true when it begins with the first word, which has it come before the others. */
    fun isFirst(name: FindableName): Boolean? = if (words.any { " $it" !in name.words }) null else name.words.startsWith(" ${words.first()}")

    companion object {
        /** Beyond, the words are left out: nobody types that many with a remote, and SQLite refuses an expression too deep. */
        const val MOST_WORDS = 8

        /** One letter would find half of the guide: below, nothing is looked for. */
        const val SHORTEST = 2

        /** What [text] asks for; null when it holds no letter and no digit. */
        fun of(text: String): SearchQuery? =
            text.searchable().split(' ').filter { it.isNotEmpty() }.distinct().take(MOST_WORDS).takeIf { it.isNotEmpty() }?.let(::SearchQuery)

        /** The same; null too when it is shorter than [SHORTEST]. */
        fun ofEnough(text: String): SearchQuery? = of(text)?.takeIf { it.letters >= SHORTEST }
    }
}
