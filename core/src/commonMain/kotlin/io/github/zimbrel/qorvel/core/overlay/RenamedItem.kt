package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase

// What the overlay holds of an item under a key its provider no longer gives, and under which other key it is to go.
// Every call is to run in a transaction of its caller.

/** A field of the overlay that goes from a record to another one, or from a name to another one in its record. */
internal data class MovedField(val from: OverlayRecord, val field: String, val to: OverlayRecord, val newField: String, val value: OverlayValue)

/** The channels and the groups of [sourceId] that someone hid, put in order, corrected or chose, whether they are still there or not. */
internal fun QorvelDatabase.organizedItems(sourceId: String): Set<ProviderItem> = buildSet {
    val text = OverlayPath.encode(sourceId)
    overlayFieldQueries.selectGivenMentioning(text).executeAsList().forEach { row ->
        when (val record = OverlayRecord.decode(row.record_id)) {
            is OverlayRecord.ChannelMeta -> if (row.field_ in CORRECTION_FIELDS) add(record.channel)
            is OverlayRecord.GroupMeta -> if (row.field_ in CORRECTION_FIELDS) add(record.group)
            is OverlayRecord.Order -> {
                (record.container as? ProviderItem)?.let(::add)
                (ListItem.decode(row.field_) as? ProviderItem)?.let(::add)
            }
            else -> Unit
        }
    }
    overlaySetQueries.selectStandingMentioning(text).executeAsList().forEach { (ListItem.decode(it.element) as? ProviderItem)?.let(::add) }
}.filterTo(HashSet()) { it.sourceId == sourceId }

/** The fields given to [gone], of the household and of every profile, as [new] is to have them; those [new] was given already are its own. */
internal fun QorvelDatabase.fieldsToMove(gone: ProviderItem, new: ProviderItem): List<MovedField> {
    fun renamed(record: OverlayRecord): OverlayRecord = when {
        record == metaOf(gone) -> metaOf(new)
        record is OverlayRecord.Order && record.container == gone -> record.copy(container = new as OrderContainer)
        else -> record
    }
    val fields = overlayFieldQueries
    return fields.selectGivenMentioning(OverlayPath.encode(gone.sourceId, gone.key)).executeAsList().mapNotNull { row ->
        val from = OverlayRecord.decode(row.record_id) ?: return@mapNotNull null
        val to = renamed(from)
        val field = if (ListItem.decode(row.field_) == gone) new.encode() else row.field_
        val isMoved = if (from == metaOf(gone)) row.field_ in CORRECTION_FIELDS else to != from || field != row.field_
        if (!isMoved) return@mapNotNull null
        val held = fields.selectField(to.encode(), field).executeAsOneOrNull()?.toField()?.value
        val value = fields.selectField(row.record_id, row.field_).executeAsOne().toField().value
        MovedField(from, row.field_, to, field, if (held == null || held == OverlayValue.Cleared) value else held)
    }
}

/** The sets that hold [item], of every profile. */
internal fun QorvelDatabase.setsOf(item: ProviderItem): List<OverlayRecord> =
    overlaySetQueries.selectStandingMentioning(item.encode()).executeAsList().filter { it.element == item.encode() }.mapNotNull { OverlayRecord.decode(it.record_id) }.filter { it !is OverlayRecord.Playlist }

/** Whether someone said that [gone] did not become [new]. */
internal fun QorvelDatabase.isRefused(gone: ProviderItem, new: ProviderItem): Boolean =
    overlayFieldQueries.selectField(metaOf(gone).encode(), refusalOf(new)).executeAsOneOrNull()?.toField()?.value == OverlayValue.Integer(1)

/** What someone said that [gone] did not become. */
internal fun QorvelDatabase.refusedFor(gone: ProviderItem): Set<ProviderItem> =
    overlayFieldQueries.selectByRecord(metaOf(gone).encode()).executeAsList().filter { it.field_.startsWith(REFUSAL) && it.toField().value == OverlayValue.Integer(1) }
        .mapNotNullTo(HashSet()) { ListItem.decode(it.field_.removePrefix(REFUSAL)) as? ProviderItem }

internal fun metaOf(item: ProviderItem): OverlayRecord = when (item) {
    is Channel -> OverlayRecord.ChannelMeta(item)
    is ProviderGroup -> OverlayRecord.GroupMeta(item)
}

/** The field of the record of an item that is gone which tells that it did not become [new]. */
internal fun refusalOf(new: ProviderItem): String = REFUSAL + new.encode()

private const val REFUSAL = "not/"
