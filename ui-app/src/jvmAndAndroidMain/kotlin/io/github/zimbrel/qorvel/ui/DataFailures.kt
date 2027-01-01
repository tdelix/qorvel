package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.NewerDatabaseException
import io.github.zimbrel.qorvel.core.db.SetAsideException
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.ui.text.causes
import io.github.zimbrel.qorvel.tv.ui.text.isDamagedDatabase
import io.github.zimbrel.qorvel.tv.ui.text.isOfClass

/** Why the data did not open, as the TV tells it; [isDatabaseOpen]: the file did, what is on it failed. */
internal fun dataFailure(failure: Throwable, isDatabaseOpen: Boolean, freeSpace: () -> Long): DataFailure = when {
    failure.causes().any { it is SetAsideException } -> DataFailure.NOT_SET_ASIDE
    failure.causes().any { it is NewerDatabaseException } -> DataFailure.NEWER
    failure.isDamagedDatabase() -> if (isDatabaseOpen) DataFailure.DAMAGED_IN_USE else DataFailure.DAMAGED
    failure.isStorageFull(freeSpace) -> DataFailure.STORAGE_FULL
    else -> DataFailure.OTHER
}

private fun Throwable.isStorageFull(freeSpace: () -> Long): Boolean =
    causes().any { it.isOfClass("SQLiteFullException") || "SQLITE_FULL" in it.message.orEmpty() } ||
        // A journal that finds no room is an input or output error, or a file that does not open.
        (causes().any { it.isOfClass("SQLiteException") || it.isOfClass("SQLException") } && freeSpace() < OPENING_SPACE)

/** What an empty database, its journal and the first writes take, with a margin. */
private const val OPENING_SPACE = 1L shl 20
