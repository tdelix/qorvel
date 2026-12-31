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

    /**
     * The journal goes on after an entry that is not there, or does not hold all that a device was known to have written when it was revoked: the storage,
     * or whoever writes to it, left something out. It holds until the entry comes, by itself or in a snapshot or a backup. So it does of an entry that this
     * device left out of the journal of a former storage: the one it is on now does not have it.
     */
    MISSING_ENTRY,

    /** The latest snapshot was left out, as an entry may be, or its state is missing. What it stood for may be gone from the journal. */
    REFUSED_SNAPSHOT,

    /** An entry or the latest snapshot says that it is of a later vault key, and no keyring has one. It is read once one has; the rest is read meanwhile. */
    LATER_KEY,

    /** This device had read nothing for so long that it started again from a snapshot. What it had still to tell is told. */
    AWAY_TOO_LONG,

    /** The storage has no room for what this device has to tell, which waits. */
    STORAGE_FULL,

    /** The shared state is larger than a snapshot holds: none can be published, and the storage deletes nothing of the journal any more. */
    STATE_TOO_LARGE,

    /** It soon will be. */
    STATE_NEARLY_TOO_LARGE,
}

internal class JournalWarnings {
    private val _all = MutableStateFlow(emptySet<JournalWarning>())
    val all: StateFlow<Set<JournalWarning>> = _all.asStateFlow()

    fun add(warning: JournalWarning) = set(warning, holds = true)

    fun set(warning: JournalWarning, holds: Boolean) = _all.update { if (holds) it + warning else it - warning }
}
