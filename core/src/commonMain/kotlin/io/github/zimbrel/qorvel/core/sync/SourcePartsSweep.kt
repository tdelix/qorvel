package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.SAID
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.toField
import kotlin.time.Clock

/**
 * Puts right, once, what a version that did not know what a profile says of one source alone left of a source that it merged or deleted: it kept all of it where it was. It goes to the
 * source that stays, or goes. What is moved is told, as whoever merges tells it.
 */
internal fun QorvelDatabase.sweepSourceParts(clock: Clock) {
    if (deviceSettingQueries.selectByKey(SWEPT).executeAsOneOrNull() != null) return
    transaction {
        val settings = DeviceSettingStore(this@sweepSourceParts, clock)
        if (settings.get(SWEPT) != null) return@transaction
        val gone = overlaySetQueries.selectElements(OverlayRecord.DeletedSources.encode()).executeAsList().mapNotNullTo(LinkedHashSet(), OverlayRecord.DeletedSources::idOf)
        if (gone.isNotEmpty()) {
            val merged = overlayFieldQueries.selectAll().executeAsList().map { it.toField() }.filter { it.value == SAID }
                .mapNotNull { said -> SharedRecord.mergedOf(said.field)?.let { id -> (OverlayRecord.decode(said.recordId) as? SharedRecord.SourceTwins)?.let { id to it.sourceId } } }
                .groupBy({ it.first }, { it.second })
            val now = clock.now()
            val twins = TwinRows(this@sweepSourceParts, settings, now.toEpochMilliseconds(), now)
            gone.forEach { id ->
                stayingFor(id, gone) { merged[it].orEmpty() }?.let { twins.moveLeftParts(id, it) }
                OverlayRows(this@sweepSourceParts).deleteSource(id, isKnown = true)
            }
        }
        settings.put(SWEPT, "1")
    }
}

private const val SWEPT = "source_parts_swept"
