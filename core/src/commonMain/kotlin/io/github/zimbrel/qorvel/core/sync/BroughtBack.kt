package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChildSources
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.IS_CHILD
import io.github.zimbrel.qorvel.core.overlay.InSource
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.SAID
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SourceContent
import io.github.zimbrel.qorvel.core.overlay.TitleCategory

/**
 * What the [backup] tells of the sources that were deleted since, for them to come back: a deletion is for good, so each does under a [newId], that tells which one was merged into it. All
 * that was of the former one follows it there as it would after any merge, what a parent refused included. Each child waits besides for a parent to answer about it.
 *
 * @param mergedInto which ones another one was merged into: one that went to a source that is still there does not come back, nor does one that went to another that does.
 * @param children the profiles of a child that this device has.
 */
internal class BroughtBack(private val backup: ReceivedRecords, deleted: Set<String>, mergedInto: (String) -> List<String>, children: Set<String>, newId: () -> String) {
    private val children = children + backup.fields.filter { it.field == IS_CHILD && it.value == SAID }.mapNotNull { (OverlayRecord.decode(it.recordId) as? SharedRecord.Profile)?.id }

    /** The new identifier of each. */
    private val back: Map<String, String>

    init {
        val deletedThere = backup.entries.filter { it.recordId == OverlayRecord.DeletedSources.encode() }.mapNotNullTo(HashSet()) { OverlayRecord.DeletedSources.idOf(it.element) }
        val whole = backup.fields.groupBy { (OverlayRecord.decode(it.recordId) as? SharedRecord.Source)?.sourceId }
            .filter { (id, fields) -> id in deleted && id !in deletedThere && SourceContent.of(fields.associateBy { it.field }) != null }.keys.filterNotNull()
        fun isIn(id: String, other: String) = stayingFor(id, deleted + deletedThere - other, mergedInto) == other
        back = whole.filter { id ->
            stayingFor(id, deleted + deletedThere, mergedInto) == null && whole.none { other -> other != id && isIn(id, other) && (!isIn(other, id) || other < id) }
        }.associateWith { newId() }
    }

    /** All that the backup says, and what brings them back, said [now]. */
    fun records(now: Hlc): ReceivedRecords {
        if (back.isEmpty()) return backup
        val described = backup.fields.mapNotNull { field -> recordOf(field.recordId)?.let { field.copy(recordId = it) } }
        val links = backup.entries.mapNotNull { entry -> recordOf(entry.recordId)?.let { entry.copy(recordId = it) } }
        val said = back.flatMap { (former, id) ->
            val merged = OverlayField(SharedRecord.SourceTwins(id).encode(), SharedRecord.mergedKeyOf(former), SAID, now)
            listOf(merged) + children.map { OverlayField(OverlayRecord.ChildAnswers(it).encode(), ChildSources.fieldOf(id), OverlayValue.Integer(0), now) }
        }
        return ReceivedRecords(backup.fields + described + said, backup.entries + links + hidden())
    }

    private fun recordOf(recordId: String): String? = when (val record = OverlayRecord.decode(recordId)) {
        is SharedRecord.Source -> back[record.sourceId]?.let { SharedRecord.Source(it).encode() }
        is SharedRecord.SourceFile -> back[record.sourceId]?.let { SharedRecord.SourceFile(it).encode() }
        else -> null
    }

    /** What an adult hides of a source stays behind when it is merged, for the other one to be seen still: there is no other one here. */
    private fun hidden(): List<OverlaySetEntry> = backup.entries.mapNotNull { entry ->
        val record = OverlayRecord.decode(entry.recordId)
        if (record !is OverlayRecord.Hidden && record !is OverlayRecord.HiddenCategories) return@mapNotNull null
        val item: ListItem? = when (val item = ListItem.decode(entry.element)) {
            is Channel -> back[item.sourceId]?.let { item.copy(sourceId = it) }
            is ProviderGroup -> back[item.sourceId]?.let { item.copy(sourceId = it) }
            is TitleCategory -> back[item.sourceId]?.let { item.copy(sourceId = it) }
            is InSource -> back[item.sourceId]?.let { item.copy(sourceId = it) }
            else -> null
        }
        item?.let { entry.copy(element = it.encode()) }
    }
}
