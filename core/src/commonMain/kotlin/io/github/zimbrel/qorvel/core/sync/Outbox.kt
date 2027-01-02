package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.DEVICE_NAME
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.POSITION_MS
import io.github.zimbrel.qorvel.core.overlay.STOPPED_AT
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.UnreadableField
import io.github.zimbrel.qorvel.core.overlay.WatchedChannel
import io.github.zimbrel.qorvel.core.overlay.fieldsByRecord

/**
 * The changes of this device that its journal is still to tell, noted by the transaction that makes them: both stay, or neither. Every call is to
 * run in it. A note names what changed, never its value.
 *
 * Without a vault nothing is noted: the device tells nobody. Making one notes all there is ([noteEverything]).
 */
internal class Outbox(private val database: QorvelDatabase) {
    private val queries = database.outboxQueries
    private val tables = SharedTables(database)

    private val isKept: Boolean get() = database.vaultQueries.selectOne().executeAsOneOrNull() != null

    /** Notes the fields, by record, and the elements, by set, that this device wrote at [atMillis]. */
    fun note(fields: Collection<Pair<String, String>>, elements: Collection<Pair<String, String>>, atMillis: Long) {
        if ((fields.isEmpty() && elements.isEmpty()) || !isKept) return
        fields.forEach { (record, field) -> queries.note(record, field, false, atMillis) }
        elements.forEach { (record, element) -> queries.note(record, element, true, atMillis) }
    }

    /** Notes [writes], kept in the overlay already: they are told with the clock values they have there. */
    fun noteDated(writes: Collection<OverlayField>) {
        if (isKept) writes.forEach { queries.noteDated(it.recordId, it.field, false) }
    }

    /** Notes that a guide was linked to a source, or no longer is. */
    fun noteLink(sourceId: String, guideId: String, atMillis: Long) =
        note(emptyList(), listOf(SharedRecord.Source(sourceId).encode() to SharedRecord.Source.elementOf(guideId)), atMillis)

    /** Runs [change] and notes what it changed of the rows of [records], at [atMillis]. */
    fun <T> noting(vararg records: SharedRecord, atMillis: Long, change: () -> T): T {
        if (!isKept) return change()
        val before = records.map { tables.fields(it) }
        val result = change()
        records.forEachIndexed { index, record ->
            val after = tables.fields(record)
            if (after != null) {
                val changed = after.filter { (field, value) -> before[index]?.get(field) != value }.keys.toMutableSet()
                // The rows do not say which device stopped there: whoever writes them did.
                if (POSITION_MS in changed || STOPPED_AT in changed) changed += DEVICE_NAME
                note(changed.map { record.encode() to it }, emptyList(), atMillis)
                // Taken out of the row, as the secrets of a source are before others are given.
                note((before[index].orEmpty().keys - after.keys).map { record.encode() to it }, emptyList(), atMillis)
            } else if (before[index] != null || isNamedAlike(record)) {
                forgetRecord(record.encode())
                val removal = tables.removalField(record)
                if (removal != null && (isNamedAlike(record) || wasTold(record))) note(listOf(record.encode() to removal), emptyList(), atMillis)
            }
        }
        return result
    }

    /**
     * Whether another device may hold [record] that this one never told, nor heard of: it goes by what was watched, not by an identifier that was drawn. Its
     * removal is then always told. A channel is not concerned: what was watched of it is forgotten by [noteErasure].
     */
    private fun isNamedAlike(record: SharedRecord) = record is SharedRecord.Resume || record is SharedRecord.SeriesWatched || record is SharedRecord.Reminder

    /** Notes that profile [profileId] forgot what it watched, in the place of what waited of it. */
    fun noteErasure(profileId: String, atMillis: Long) {
        if (!isKept) return
        val erasure = SharedRecord.HistoryErasure(profileId)
        val isHistory = { recordId: String -> (OverlayRecord.decode(recordId) as? SharedRecord.History)?.profileId == profileId }
        val text = OverlayRecord.DeletedProfiles.elementOf(profileId)
        queries.selectWaitingMentioning(text).executeAsList().filter { isHistory(it.record_id!!) }.map { it.id }.delete()
        // Of what was told, the clock values alone are left: the erasure is to have a later one than all of them.
        database.historyTold(profileId).forEach {
            database.overlayFieldQueries.replace(it.recordId, it.field, null, null, it.hlc.physicalMillis, it.hlc.counter.toLong(), it.hlc.deviceId, null, null)
        }
        note(WatchedChannel.erasure().keys.map { erasure.encode() to it }, emptyList(), atMillis)
    }

    /** Forgets what waits about the source or the profile [id], deleted as [deletions] says: that it is so tells everything, but for what was merged into it. */
    fun forget(deletions: OverlayRecord.Deletions, id: String) = queries.selectWaitingMentioning(deletions.elementOf(id)).executeAsList()
        .filter { id in deletions.takingAway(it.record_id!!, it.item!!) }.map { it.id }.delete()

    fun wasTold(record: SharedRecord): Boolean = tables.wasTold(record)

    /**
     * Notes all this device holds, for the vault made or taken back at [atMillis] in the same transaction. What has a clock value keeps it: said again as
     * of now, it would win over what the others changed since. The date of its row is for what never had one. [unreadable] is not told.
     */
    fun noteEverything(atMillis: Long, unreadable: List<UnreadableField> = emptyList()) {
        queries.noteOverlayFields()
        queries.noteOverlaySets()
        tables.forEach(
            note = { record, field, changedAt -> queries.noteMissing(record.encode(), field, false, changedAt) },
            noteLink = { sourceId, guideId -> queries.noteMissing(SharedRecord.Source(sourceId).encode(), SharedRecord.Source.elementOf(guideId), true, atMillis) },
        )
        unreadable.mapNotNull { queries.selectWaitingItem(it.recordId, false, it.field).executeAsOneOrNull()?.id }.delete()
    }

    /** Forgets what waits of [record], which is not to be told any more. */
    fun forget(record: SharedRecord) = forgetRecord(record.encode())

    private fun forgetRecord(recordId: String) = queries.selectWaitingOf(recordId).executeAsList().filter { it.is_element == false }.map { it.id }.delete()

    private fun List<Long>.delete() = chunked(IDS_AT_ONCE).forEach { queries.deleteAmong(it) }
}

/** What was told of what [profileId] watched, as the overlay keeps it. */
internal fun QorvelDatabase.historyTold(profileId: String): List<OverlayField> =
    fieldsByRecord(SharedRecord.History.prefixOf(profileId)).values.flatMap { it.values }

/** SQLite takes 999 parameters. */
internal const val IDS_AT_ONCE = 500
