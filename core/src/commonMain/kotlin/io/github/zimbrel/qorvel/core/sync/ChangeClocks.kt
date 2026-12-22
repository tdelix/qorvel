package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcStep
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.WatchedChannel
import io.github.zimbrel.qorvel.core.overlay.toField

/** One change that waits in the [Outbox]: the field [item] of a record, or the element [item] of its set. */
internal class Waiting(val id: Long, recordId: String?, item: String?, isElement: Boolean?, val changedAt: Long) {
    val recordId = recordId!!
    val item = item!!
    val isElement = isElement!!

    /** Whether its clock value is among the rows of the overlay already. */
    val isDated: Boolean get() = changedAt < 0
}

/** The clock values of what the tables hold, which have none of their own. Every call is to run in a transaction of its caller. */
internal class ChangeClocks(private val database: QorvelDatabase) {

    /** What a change of a field of [record] is to come after, [stored] being what was told of that field. */
    fun floorOf(record: OverlayRecord, stored: OverlayField?): Hlc? =
        (listOfNotNull(stored?.hlc, (record as? SharedRecord.History)?.let { erasureOf(it.profileId) }) + watchedBefore(record)).maxOrNull()

    /** The clock value of [waiting], first told at [now]: that of its date, or [now] if this is not after [floor]. */
    fun valueOf(waiting: Waiting, floor: Hlc?, now: Hlc): Hlc =
        HlcStep.ofFormerWrite(waiting.changedAt, now).let { if (floor != null && it <= floor) now else it }

    /** When profile [profileId] last forgot what it watched, as it was told. */
    fun erasureOf(profileId: String): Hlc? = WatchedChannel.erasureOf(
        database.overlayFieldQueries.selectByRecord(SharedRecord.HistoryErasure(profileId).encode()).executeAsList().associate { it.field_ to it.toField() },
    )

    /** The clock values an erasure is to come after: a clock set back since would leave there what they were given to. */
    private fun watchedBefore(record: OverlayRecord): List<Hlc> =
        (record as? SharedRecord.HistoryErasure)?.let { database.historyTold(it.profileId).map(OverlayField::hlc) }.orEmpty()
}
