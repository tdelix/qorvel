package io.github.zimbrel.qorvel.core.search

import io.github.zimbrel.qorvel.core.text.searchable

/**
 * Finds the movies of a catalogue, or its series, by their names, as [ChannelSearch] finds the channels: the accents and the case do not count, and the words
 * may come in any order. The names are made ready once, whole: to be made off the main thread, and kept no longer than the search is open.
 */
class MovieNames internal constructor(names: List<Name>) {

    /** The name of the movie [key], a space before each word: where one begins is where a space and it are. */
    internal class Name(val key: String, name: String) {
        val words: String = " " + name.searchable()
    }

    private val names: List<Name> = names.sortedBy(Name::words)

    /** The keys of the movies [query] finds, looked for as they are taken: those whose name begins with its first word first, each time by name. */
    internal fun find(query: SearchQuery): Sequence<String> {
        val beginnings = query.words.map { " $it" }
        val first = beginnings.first()
        fun named(isFirst: Boolean) = names.asSequence().filter { name -> name.words.startsWith(first) == isFirst && beginnings.all { it in name.words } }
        return (named(isFirst = true) + named(isFirst = false)).map(Name::key)
    }
}
