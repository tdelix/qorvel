package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.GuideCorrections
import io.github.zimbrel.qorvel.core.db.Overlay_field
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.outdateList
import io.github.zimbrel.qorvel.core.db.outdateLists
import io.github.zimbrel.qorvel.core.db.outdateOverlays
import io.github.zimbrel.qorvel.core.sync.Outbox

/**
 * The rows of the overlay, in its two tables. Every call is to run in a transaction of its caller: the rows are read in the
 * one that replaces them, so that no other write comes between.
 *
 * No row about a deleted source or profile stays or comes back, whoever wrote it and whenever. The lists of the profiles a change shows in
 * are outdated along with it, and the guide chosen for a channel takes its place ([GuideCorrections]).
 */
internal class OverlayRows(private val database: QorvelDatabase) {
    private val fields = database.overlayFieldQueries
    private val sets = database.overlaySetQueries
    private val outbox = Outbox(database)

    /**
     * Merges [writes] with the rows. Those this device made, [isOwn], wait to be told to the others. What is of [passing], deleted sources and profiles, is written
     * all the same: the caller takes it elsewhere, then deletes them again.
     */
    fun keepFields(writes: Collection<OverlayField>, isOwn: Boolean, passing: Set<String> = emptySet()) {
        val deleted = Deleted(passing)
        val outdated = OutdatedLists()
        val guideChanges = mutableSetOf<String>()
        writes.filterNot { deleted.covers(it.recordId, it.field) }.forEach { write ->
            val stored = fields.selectField(write.recordId, write.field).executeAsOneOrNull()?.toField()
            val kept = if (stored == null) write else latestOf(stored, write)
            if (kept != stored) {
                kept.replaceRow()
                if (isOwn) outbox.note(listOf(kept.recordId to kept.field), emptyList(), kept.hlc.physicalMillis)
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

    /** Merges [entries] with the rows, [isOwn] and [passing] as in [keepFields]. A deleted source or profile among them takes its rows away, wherever it comes in [entries]. */
    fun keepEntries(entries: Collection<OverlaySetEntry>, isOwn: Boolean, passing: Set<String> = emptySet()) {
        val (deletions, others) = entries.partition { it.recordId in DELETIONS }
        // There is no way back: a removal, which only a fault can have written, would undo the deletion everywhere.
        deletions.forEach { keep(it.copy(removedAtMillis = null)) }
        deletions.groupBy({ DELETIONS.getValue(it.recordId) }, { it.element }).forEach { (record, elements) ->
            elements.mapNotNull(record::idOf).distinct().forEach { id ->
                when (record) {
                    OverlayRecord.DeletedSources -> deleteSource(id)
                    OverlayRecord.DeletedProfiles -> deleteProfile(id)
                }
            }
        }
        if (isOwn) deletions.forEach { outbox.note(emptyList(), listOf(it.recordId to it.element), it.tag.physicalMillis) }
        val deleted = Deleted(passing)
        val kept = others.filterNot { deleted.covers(it.recordId, it.element) }
        kept.forEach(::keep)
        if (isOwn) kept.forEach { outbox.note(emptyList(), listOf(it.recordId to it.element), it.tag.physicalMillis) }
        OutdatedLists().apply { kept.forEach { by(it.recordId) } }.note()
    }

    /** Removes [elements] from the set [recordId], at [removedAtMillis]: every addition of them held here. */
    fun remove(recordId: String, elements: Collection<String>, removedAtMillis: Long) {
        require(recordId !in DELETIONS) { "A deletion is for good" }
        val removed = elements.filter { sets.removeStanding(removedAtMillis, recordId, it).value > 0L }
        if (removed.isEmpty()) return
        outbox.note(emptyList(), removed.map { recordId to it }, removedAtMillis)
        OutdatedLists().apply { by(recordId) }.note()
    }

    /**
     * Deletes every row about source [sourceId], of the household and of every profile, tombstones included. It outdates every list: whoever
     * deletes the source with its channels does so in the same transaction.
     *
     * What is left of a variant stays, be it a single channel, which stands for nothing: another device may have put one with it that is not known here yet.
     */
    fun deleteSource(sourceId: String) {
        // The query finds the text anywhere in the row; only its parts tell whether it is the source.
        val text = OverlayRecord.DeletedSources.elementOf(sourceId)
        fields.selectMentioning(text).executeAsList().filter { sourceId in sourcesOf(it.record_id, it.field_) }
            .forEach { fields.deleteField(it.record_id, it.field_) }
        val elements = sets.selectMentioning(text).executeAsList().filter { sourceId in sourcesOf(it.record_id, it.element) }
        elements.forEach { sets.deleteElement(it.record_id, it.element) }
        outbox.forget(OverlayRecord.DeletedSources, sourceId)
        database.outdateLists()
    }

    /** Deletes every row of profile [profileId], tombstones included, and those that describe it; the others of the household stay. It outdates its list. */
    fun deleteProfile(profileId: String) {
        val text = OverlayRecord.DeletedProfiles.elementOf(profileId)
        fields.selectMentioning(text).executeAsList().filter { profileId in profilesOf(it.record_id, it.field_) }.forEach { fields.deleteField(it.record_id, it.field_) }
        sets.selectMentioning(text).executeAsList().filter { profileId in profilesOf(it.record_id, it.element) }.forEach { sets.deleteElement(it.record_id, it.element) }
        outbox.forget(OverlayRecord.DeletedProfiles, profileId)
        database.outdateList(profileId)
    }

    /**
     * Notes that the source or the profile [id] is deleted, as [record] says, for this device and the others. No clock is asked, so that a device with a
     * wrong time deletes too: the set only grows, and one addition is as good as another. All of them have the
     * same tag, on every device. [atMillis] is only when it waits from, to be told.
     */
    fun markDeleted(record: OverlayRecord.Deletions, id: String, atMillis: Long) {
        keep(OverlaySetEntry(record.encode(), record.elementOf(id), NO_CLOCK, removedAtMillis = null))
        outbox.note(emptyList(), listOf(record.encode() to record.elementOf(id)), atMillis)
    }

    /** What is deleted by now, but for [passing]. */
    private inner class Deleted(passing: Set<String>) {
        private val ids = DELETIONS.values.map { record -> record to sets.selectElements(record.encode()).executeAsList().mapNotNull(record::idOf).toSet() - passing }
            .filter { (_, ids) -> ids.isNotEmpty() }

        fun covers(recordId: String, key: String) = ids.any { (record, ids) -> record.namedIn(recordId, key).any { it in ids } }
    }

    private fun keep(entry: OverlaySetEntry) {
        val tag = entry.tag.encode()
        val stored = sets.selectEntry(entry.recordId, entry.element, tag).executeAsOneOrNull()
            ?.let { entry.copy(removedAtMillis = it.removed_at) }
        val kept = stored?.mergedWith(entry) ?: entry
        if (kept != stored) sets.replace(kept.recordId, kept.element, tag, kept.removedAtMillis)
    }

    private fun OverlayField.replaceRow() {
        check(value !is OverlayValue.Text || !isSecretField(field)) { "A secret in clear" }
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
            val record = OverlayRecord.decode(recordId) ?: return
            if (!record.isOfTitles && (record !is SharedRecord || record is SharedRecord.Playlist)) record.profileId?.let(profiles::add)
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
                is SharedRecord.Playlist -> profiles += record.profileId
                // None of the others makes a list yet.
                is SharedRecord -> Unit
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
        val DELETIONS = listOf(OverlayRecord.DeletedSources, OverlayRecord.DeletedProfiles).associateBy { it.encode() }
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
