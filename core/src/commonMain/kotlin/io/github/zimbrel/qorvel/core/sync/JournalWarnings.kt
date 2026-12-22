package io.github.zimbrel.qorvel.core.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What is wrong with a journal that is read all the same. */
enum class JournalWarning {
    /** An entry was left out: no device of the household wrote it, it was changed since, or it describes what no device can hold. */
    REFUSED_ENTRY,

    /** An author gave one number to two entries: the first one read counts alone. */
    TWO_ENTRIES_OF_ONE_NUMBER,

    /** The latest snapshot was left out, as an entry may be, or its state is missing. What it stood for may be gone from the journal. */
    REFUSED_SNAPSHOT,

    /** This device had read nothing for so long that it started again from a snapshot. What it had still to tell is told. */
    AWAY_TOO_LONG,
}

internal class JournalWarnings {
    private val _all = MutableStateFlow(emptySet<JournalWarning>())
    val all: StateFlow<Set<JournalWarning>> = _all.asStateFlow()

    fun add(warning: JournalWarning) = set(warning, holds = true)

    fun set(warning: JournalWarning, holds: Boolean) = _all.update { if (holds) it + warning else it - warning }
}
