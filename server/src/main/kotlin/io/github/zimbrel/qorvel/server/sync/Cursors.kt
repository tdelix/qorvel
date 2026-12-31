package io.github.zimbrel.qorvel.server.sync

/**
 * A position in the journal of a vault, as clients hold it: `<generation>.<number>`, the generation being that of the run of the server that wrote the entry there.
 * Two journals that go apart from one position, as after a copy of the database was put back, never have a later position in common.
 */
private val CURSOR = Regex("^([0-9a-f]{16})\\.([0-9]{1,18})$")

/** The text of the position [seq] of [vault]. */
internal fun SyncStore.cursorOf(vault: String, seq: Long): String = "${database.journalGenerationQueries.generationAt(vault, seq).executeAsOneOrNull().orEmpty()}.$seq"

/** The position that [cursor] says, null when it is not one of this journal as it is now. To be called with what then reads or writes there, in its transaction. */
internal fun SyncStore.positionOf(vault: String, cursor: String): Long? {
    val seq = CURSOR.matchEntire(cursor)?.groupValues?.get(2)?.toLong() ?: return null
    return seq.takeIf { it <= lastSeq(vault) && cursorOf(vault, it) == cursor }
}

/** Says that the next entry of [vault] is of this run of the server. In the transaction that adds it. */
internal fun SyncStore.noteGeneration(vault: String) {
    val last = lastSeq(vault)
    val mine = generationOf(vault)
    if (database.journalGenerationQueries.generationAt(vault, last).executeAsOneOrNull() != mine) database.journalGenerationQueries.putGeneration(vault, last + 1, mine)
}

/**
 * Has every position given so far be unknown, so that each device reads again from the snapshot and tells what is missing. After a copy was put back: the
 * generations alone refuse what a device read past the copy, but not what it sent and had not read again. No attachment waits for an entry any more: the one that
 * named it may have come after the copy, and is not sent again but told of in a snapshot, that the server cannot read. The delay of the snapshots starts again: that
 * of an old copy has passed, and the devices have had no time to look at what is there now.
 */
fun SyncStore.renewJournals() = writing<Unit> {
    database.journalGenerationQueries.deleteGenerations()
    database.vaultQueries.vaultIds().executeAsList().forEach { database.journalGenerationQueries.putGeneration(it, 0, generationOf(it)) }
    database.attachmentQueries.stopEveryWaiting()
    database.snapshotQueries.postponePurges(now + StorageLimits.SNAPSHOT_PURGE_DAYS * 86_400_000L)
    database.settingQueries.deleteSetting(COPY)
}

/** Renews the journals when this database is a copy that [Backup] made, and that is opened for the first time. */
fun SyncStore.renewIfCopy() {
    if (setting(COPY) != null) renewJournals()
}

/** The mark of a copy, in the copy only. */
internal const val COPY = "copy"
