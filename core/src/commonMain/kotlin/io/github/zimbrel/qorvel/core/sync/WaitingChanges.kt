package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.SelectWaiting
import io.github.zimbrel.qorvel.core.db.SelectWaitingOf
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcStep
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.WatchedChannel
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore

/** One change that waits in the [Outbox]. */
internal class Waiting(val id: Long, val recordId: String, val item: String, val isElement: Boolean, val changedAt: Long) {
    constructor(row: SelectWaiting) : this(row.id, row.record_id!!, row.item!!, row.is_element!!, row.created_at)
    constructor(row: SelectWaitingOf) : this(row.id, row.record_id!!, row.item!!, row.is_element!!, row.created_at)
}

/** What is to be told of [waiting], nothing when it does not hold any more. [isOfTable]: its clock values are kept once it is, each after [floor]. */
internal class Told(val waiting: Waiting, val field: OverlayField? = null, val entries: List<OverlaySetEntry> = emptyList(), val isOfTable: Boolean = false, val floor: Hlc? = null)

/** The changes that wait, with the clock value each would be told with. Every call is to run in a transaction of its caller. */
internal class WaitingChanges(private val database: QorvelDatabase, private val settings: OwnSettingStore) {
    private val tables = SharedTables(database)

    /** Those of the fields of [record]. */
    fun of(record: OverlayRecord): List<Waiting> =
        database.outboxQueries.selectWaitingOf(record.encode()).executeAsList().map(::Waiting).filterNot { it.isElement }

    /** What [waiting], the change of a field, says, [fields] being those of the tables and [now] a value this device just issued. */
    fun fieldOf(waiting: Waiting, now: Hlc, fields: (OverlayRecord) -> Map<String, OverlayValue>?): Told {
        if (!settings.isPublished(waiting.recordId, waiting.item)) return Told(waiting)
        val record = OverlayRecord.decode(waiting.recordId)
        if (record == null || !tables.holds(record)) return Told(waiting, database.overlayFieldQueries.selectField(waiting.recordId, waiting.item).executeAsOneOrNull()?.toField())
        val held = fields(record)
        val value = (if (held == null && waiting.item == tables.removalField(record)) OverlayValue.Cleared else held?.get(waiting.item)) ?: return Told(waiting)
        val floor = floorOf(waiting, record)
        return Told(waiting, OverlayField(waiting.recordId, waiting.item, value, clockOf(waiting, floor, now)), isOfTable = true, floor = floor)
    }

    /** When [waiting], the change of a field of the tables, was made, by the clock of the household. */
    fun clockOf(waiting: Waiting, record: OverlayRecord, now: Hlc): Hlc = clockOf(waiting, floorOf(waiting, record), now)

    private fun clockOf(waiting: Waiting, floor: Hlc?, now: Hlc): Hlc =
        HlcStep.ofFormerWrite(waiting.changedAt, now).let { if (floor != null && it <= floor) now else it }

    private fun floorOf(waiting: Waiting, record: OverlayRecord): Hlc? {
        val stored = database.overlayFieldQueries.selectField(waiting.recordId, waiting.item).executeAsOneOrNull()?.toField()
        return (listOfNotNull(stored?.hlc, (record as? SharedRecord.History)?.let { database.erasureOf(it.profileId) }) + watchedBefore(record)).maxOrNull()
    }

    /**
     * The clock values an erasure is to come after: a clock set back since would leave there what they were given to. Forgetting it cleared their
     * fields; one that holds something came from another device since.
     */
    private fun watchedBefore(record: OverlayRecord): List<Hlc> = (record as? SharedRecord.HistoryErasure)
        ?.let { erasure -> database.historyTold(erasure.profileId).filter { it.value == OverlayValue.Cleared }.map(OverlayField::hlc) }.orEmpty()
}

/** When [profileId] last forgot what it watched, as the devices told it. */
internal fun QorvelDatabase.erasureOf(profileId: String): Hlc? = WatchedChannel.erasureOf(
    overlayFieldQueries.selectByRecord(SharedRecord.HistoryErasure(profileId).encode()).executeAsList().associate { it.field_ to it.toField() },
)

/** Forgets what was told of what [profileId] watched up to [erasedAt], which stands for it. */
internal fun QorvelDatabase.forgetHistoryTold(profileId: String, erasedAt: Hlc) =
    historyTold(profileId).filter { it.hlc <= erasedAt }.forEach { overlayFieldQueries.deleteField(it.recordId, it.field) }
