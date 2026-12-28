package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcStep
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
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

    /**
     * The clock value of [waiting], a change of [record] first told at [now]: that of its date, or [now] if this is not after [floor]. What was watched before an
     * erasure that did not know of it comes just after that one: at [now], it would win over what was watched since.
     */
    fun valueOf(record: OverlayRecord, waiting: Waiting, floor: Hlc?, now: Hlc): Hlc {
        val dated = HlcStep.ofFormerWrite(waiting.changedAt, now)
        if (floor == null || dated > floor) return dated
        val erasure = (record as? SharedRecord.History)?.let { erasureOf(it.profileId) }
        return if (erasure?.physicalMillis == floor.physicalMillis && floor.counter < Int.MAX_VALUE) Hlc(floor.physicalMillis, floor.counter + 1, now.deviceId) else now
    }

    /**
     * Takes out of the overlay, at its date or [now] at the latest, the additions of the guide [guideId] to the source [sourceId] known by now, when it was unlinked
     * here and that is not told yet: those made elsewhere since stay.
     */
    fun dateUnlinked(sourceId: String, guideId: String, now: Long) {
        val waiting = undated(SharedRecord.Source(sourceId).encode(), SharedRecord.Source.elementOf(guideId), isElement = true) ?: return
        if (SharedTables(database).isLinked(sourceId, guideId)) return
        database.overlaySetQueries.removeStanding(minOf(waiting.changedAt, now), waiting.recordId, waiting.item)
        database.outboxQueries.markDated(listOf(waiting.id))
    }

    /** The field or the element [item] of [recordId] changed here, and without a clock value yet; null when there is no such change. */
    fun undated(recordId: String, item: String, isElement: Boolean = false): Waiting? =
        database.outboxQueries.selectWaitingItem(recordId, isElement, item, ::Waiting).executeAsOneOrNull()?.takeUnless { it.isDated }

    /** When profile [profileId] last forgot what it watched, as it was told. */
    fun erasureOf(profileId: String): Hlc? = WatchedChannel.erasureOf(
        database.overlayFieldQueries.selectByRecord(SharedRecord.HistoryErasure(profileId).encode()).executeAsList().associate { it.field_ to it.toField() },
    )

    /** The clock values an erasure is to come after: a clock set back since would leave there what they were given to. */
    private fun watchedBefore(record: OverlayRecord): List<Hlc> =
        (record as? SharedRecord.HistoryErasure)?.let { database.historyTold(it.profileId).map(OverlayField::hlc) }.orEmpty()
}
