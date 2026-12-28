package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.GuideCorrections
import io.github.zimbrel.qorvel.core.db.Overlay_field
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.outdateList
import io.github.zimbrel.qorvel.core.db.outdateLists
import io.github.zimbrel.qorvel.core.db.outdateOverlays

/**
 * The rows of the overlay, in its two tables. Every call is to run in a transaction of its caller: the rows are read in the
 * one that replaces them, so that no other write comes between.
 *
 * No row about a deleted source stays or comes back, whoever wrote it and whenever. The lists of the profiles a change shows in
 * are outdated along with it, and the guide chosen for a channel takes its place ([GuideCorrections]).
 */
internal class OverlayRows(private val database: QorvelDatabase) {
    private val fields = database.overlayFieldQueries
    private val sets = database.overlaySetQueries

    /** Merges [writes] with the rows. */
    fun keepFields(writes: Collection<OverlayField>) {
        val deleted = deletedSources()
        val outdated = OutdatedLists()
        val guideChanges = mutableSetOf<String>()
        writes.filterNot { deleted.covers(it.recordId, it.field) || it.mainOfVariant()?.sourceId in deleted }.forEach { write ->
            val stored = fields.selectField(write.recordId, write.field).executeAsOneOrNull()?.toField()
            val kept = if (stored == null) write else latestOf(stored, write)
            if (kept != stored) {
                kept.replaceRow()
                outdated.by(stored, kept)
                if (kept.field in GUIDE_FIELDS) guideChanges += kept.recordId
            }
        }
        outdated.note()
        // Once every field is written: a guide and its channel go together.
        guideChanges.forEach { (OverlayRecord.decode(it) as? OverlayRecord.ChannelMeta)?.let { record -> GuideCorrections(database).follow(record.channel) } }
    }

    /** An encrypted text is there because it wins over any other of its clock value. */
    private fun latestOf(stored: OverlayField, write: OverlayField): OverlayField =
        if (write.value is OverlayValue.Sealed && write.hlc == stored.hlc && write.value != stored.value) write else stored.mergedWith(write)

    /** Merges [entries] with the rows. A deleted source among them takes its rows away, wherever it comes in [entries]. */
    fun keepEntries(entries: Collection<OverlaySetEntry>) {
        val (deletions, others) = entries.partition { it.recordId == DELETED_SOURCES }
        // There is no way back: a removal, which only a fault can have written, would undo the deletion everywhere.
        deletions.forEach { keep(it.copy(removedAtMillis = null)) }
        deletions.mapNotNull { OverlayRecord.DeletedSources.sourceOf(it.element) }.distinct().forEach(::deleteSource)
        val deleted = deletedSources()
        val kept = others.filterNot { deleted.covers(it.recordId, it.element) }
        kept.forEach(::keep)
        OutdatedLists().apply { kept.forEach { by(it.recordId) } }.note()
    }

    /** Removes [elements] from the set [recordId], at [removedAtMillis]: every addition of them held here. */
    fun remove(recordId: String, elements: Collection<String>, removedAtMillis: Long) {
        require(recordId != DELETED_SOURCES) { "A deletion of a source is for good" }
        val removed = elements.sumOf { sets.removeStanding(removedAtMillis, recordId, it).value }
        if (removed > 0L) OutdatedLists().apply { by(recordId) }.note()
    }

    /**
     * Deletes every row about source [sourceId], of the household and of every profile, tombstones included, and what no longer means anything without
     * it. It outdates every list: whoever
     * deletes the source with its channels does so in the same transaction.
     */
    fun deleteSource(sourceId: String) {
        // The query finds the text anywhere in the row; only its parts tell whether it is the source.
        val text = OverlayRecord.DeletedSources.elementOf(sourceId)
        fields.selectMentioning(text).executeAsList().filter { sourceId in sourcesOf(it.record_id, it.field_) }
            .forEach { fields.deleteField(it.record_id, it.field_) }
        val elements = sets.selectMentioning(text).executeAsList().filter { sourceId in sourcesOf(it.record_id, it.element) }
        elements.forEach { sets.deleteElement(it.record_id, it.element) }
        database.fieldsByRecord(OverlayRecord.VARIANTS_PREFIX).values.flatMap { it.values }.filter { it.mainOfVariant()?.sourceId == sourceId }
            .forEach { fields.deleteField(it.recordId, it.field) }
        elements.map { it.record_id }.distinct().filter { OverlayRecord.decode(it) is OverlayRecord.Variant }.forEach(::deleteVariantOfOne)
        database.outdateLists()
    }

    /** Deletes the variant [recordId] once a single channel is left of it, which stands for nothing. What was removed from it stays removed: a tombstone outlives it. */
    private fun deleteVariantOfOne(recordId: String) {
        val members = sets.selectElements(recordId).executeAsList()
        if (members.size > 1) return
        members.forEach { sets.deleteElement(recordId, it) }
        fields.selectByRecord(recordId).executeAsList().forEach { fields.deleteField(recordId, it.field_) }
    }

    /** Deletes every row of profile [profileId], tombstones included; those of the household stay. */
    fun deleteProfile(profileId: String) {
        val text = OverlayPath.encode(profileId)
        fields.selectMentioning(text).executeAsList().filter { OverlayRecord.decode(it.record_id)?.profileId == profileId }
            .forEach { fields.deleteField(it.record_id, it.field_) }
        sets.selectMentioning(text).executeAsList().filter { OverlayRecord.decode(it.record_id)?.profileId == profileId }
            .forEach { sets.deleteElement(it.record_id, it.element) }
    }

    /**
     * Notes that source [sourceId] is deleted, for this device and the others. No clock is asked, so that a device with a
     * wrong time deletes its sources too: the set only grows, and one addition is as good as another. All of them have the
     * same tag, on every device.
     */
    fun markDeleted(sourceId: String) = keep(
        OverlaySetEntry(DELETED_SOURCES, OverlayRecord.DeletedSources.elementOf(sourceId), NO_CLOCK, removedAtMillis = null),
    )

    private fun deletedSources(): Set<String> =
        sets.selectElements(DELETED_SOURCES).executeAsList().mapNotNull(OverlayRecord.DeletedSources::sourceOf).toSet()

    private fun Set<String>.covers(recordId: String, key: String) = isNotEmpty() && sourcesOf(recordId, key).any { it in this }

    private fun keep(entry: OverlaySetEntry) {
        val tag = entry.tag.encode()
        val stored = sets.selectEntry(entry.recordId, entry.element, tag).executeAsOneOrNull()
            ?.let { entry.copy(removedAtMillis = it.removed_at) }
        val kept = stored?.mergedWith(entry) ?: entry
        if (kept != stored) sets.replace(kept.recordId, kept.element, tag, kept.removedAtMillis)
    }

    private fun OverlayField.replaceRow() {
        check(value !is OverlayValue.Text || field !in SECRET_FIELDS) { "The address of a logo in clear" }
        val sealed = value as? OverlayValue.Sealed
        fields.replace(
            recordId,
            field,
            (value as? OverlayValue.Text)?.value,
            (value as? OverlayValue.Integer)?.value,
            hlc.physicalMillis,
            hlc.counter.toLong(),
            hlc.deviceId,
            sealed?.cipher,
            sealed?.digest,
        )
    }

    /** The profiles whose list does not hold once the rows are written. */
    private inner class OutdatedLists {
        private val profiles = mutableSetOf<String>()
        private var isEvery = false

        /** A set changed: those of the household make no list. */
        fun by(recordId: String) {
            OverlayRecord.decode(recordId)?.takeUnless { it.isOfTitles }?.profileId?.let(profiles::add)
        }

        fun by(stored: OverlayField?, kept: OverlayField) {
            when (val record = OverlayRecord.decode(kept.recordId)) {
                // The names and the logos are read as they are, and every gesture writes down those that were delivered.
                is OverlayRecord.ChannelMeta, is OverlayRecord.GroupMeta -> if (kept.field in PLACE_FIELDS || kept.field == VARIANT_ALONE) isEvery = true
                // A group is there as long as it has a name, whichever it is.
                is OverlayRecord.PersonalGroupMeta ->
                    if (kept.field != NAME || stored?.value !is OverlayValue.Text || kept.value !is OverlayValue.Text) profiles += record.profileId
                // The ranking only picks one of the lists, which are made for each.
                is OverlayRecord.Layout -> if (kept.field == GROUP_VARIANTS) profiles += record.profileId
                is OverlayRecord.Order -> if (record.container !is OrderContainer.TitleCategories) profiles += record.profileId
                else -> record?.takeUnless { it.isOfTitles }?.profileId?.let(profiles::add)
            }
        }

        /** Whether it is about the movies and the series alone, which no list of channels is made from. */
        private val OverlayRecord.isOfTitles: Boolean
            get() = this is OverlayRecord.HiddenCategories || this is OverlayRecord.TitleFavourites || this is OverlayRecord.TitlePlaylist

        fun note() = if (isEvery) database.outdateOverlays() else profiles.forEach(database::outdateList)
    }

    private companion object {
        val DELETED_SOURCES = OverlayRecord.DeletedSources.encode()
        val NO_CLOCK = Hlc(physicalMillis = 0, counter = 0, deviceId = "")
    }
}

/** The fields of the records whose identifier starts with [prefix], by record; those this version does not know are left out. */
internal fun QorvelDatabase.fieldsByRecord(prefix: String): Map<OverlayRecord, Map<String, OverlayField>> = buildMap {
    overlayFieldQueries.selectBetween(prefix, prefix.pastEvery()).executeAsList().map { it.toField() }
        .groupBy { it.recordId }
        .forEach { (recordId, fields) -> OverlayRecord.decode(recordId)?.let { put(it, fields.associateBy(OverlayField::field)) } }
}

/** Every text that starts with this prefix, and no other, sorts before the same one with its last character one further. */
private fun String.pastEvery(): String = dropLast(1) + (last() + 1)

/** The items of each set whose record starts with [prefix], read at once. */
internal fun QorvelDatabase.itemsByRecord(prefix: String): Map<OverlayRecord, Set<ListItem>> = buildMap {
    overlaySetQueries.selectAdditionsBetween(prefix, prefix.pastEvery()).executeAsList().groupBy { it.record_id }
        .forEach { (recordId, rows) -> OverlayRecord.decode(recordId)?.let { put(it, rows.mapNotNullTo(LinkedHashSet()) { row -> ListItem.decode(row.element) }) } }
}

/** The items of the set [record], each with its oldest addition that stands: one added twice stays where it was. */
internal fun QorvelDatabase.additionsOf(record: OverlayRecord): Map<ListItem, Hlc?> = buildMap {
    overlaySetQueries.selectAdditions(record.encode()).executeAsList().forEach { (element, tag) ->
        val item = ListItem.decode(element) ?: return@forEach
        val at = Hlc.decode(tag)
        val known = get(item)
        if (known == null || (at != null && at < known)) put(item, at)
    }
}

internal fun Overlay_field.toField(): OverlayField {
    val text = value_text
    val integer = value_integer
    val cipher = value_cipher
    val value = when {
        cipher != null -> OverlayValue.Sealed(cipher, value_digest.orEmpty())
        text != null -> OverlayValue.Text(text)
        integer != null -> OverlayValue.Integer(integer)
        else -> OverlayValue.Cleared
    }
    return OverlayField(record_id, field_, value, Hlc(hlc_time, hlc_counter.toInt(), device_id))
}
