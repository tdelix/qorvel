package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.dropLink
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.overlay.ANNOUNCED_BY
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.GUIDE_FIELDS
import io.github.zimbrel.qorvel.core.overlay.GUIDE_ID
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayPath
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.POSITION_MS
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.REFUSAL
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SAID
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.WATCHED_AT
import io.github.zimbrel.qorvel.core.overlay.sourcesOf
import io.github.zimbrel.qorvel.core.overlay.toField

/**
 * Gives a source, or a profile, what is of another one that its caller deletes next, in the same transaction. Of what both have, the last write stays, be it
 * one that cleared or took out: whatever moves keeps the clock value it had, so that devices that merge the same two write the same, and none undoes what another one
 * did since.
 *
 * @param atMillis when they are merged.
 * @param isReceived when another device merged them, what it gave being written already: only what it could not know of moves, what is of this device alone
 * and what came later.
 * @param passing the sources and the profiles deleted already that something came of since: it is moved as well.
 */
internal class TwinRows(
    private val database: QorvelDatabase,
    private val settings: DeviceSettingStore,
    private val atMillis: Long,
    private val isReceived: Boolean = false,
    private val passing: Set<String> = emptySet(),
) {
    private val fields = database.overlayFieldQueries
    private val sets = database.overlaySetQueries
    private val rows = OverlayRows(database)
    private val outbox = Outbox(database)
    private val tables = SharedTables(database)
    private val clocks = ChangeClocks(database)

    /**
     * Both list the same account: a channel has the same key in each. The one that stays may have no row here yet, when it is told of further on than the
     * merge: what is of it waits for it in the tables.
     */
    fun moveSource(goneId: String, keptId: String) {
        val announced = AnnouncedGuides(goneId, keptId)
        val moved = MovedSource(goneId, keptId, announced)
        moveOverlay(goneId, { recordId, key -> goneId in sourcesOf(recordId, key) }, moved::record, moved::key, moved::value)
        profileIds().forEach { profile -> moveWatched(profile, goneId, profile, keptId) }
        moveFinished(goneId) { it.copy(target = ResumeTarget.Movie(keptId, (it.target as ResumeTarget.Movie).key)) }
        moveGuides(goneId, keptId, announced)
        moveEngines(goneId, keptId)
    }

    fun moveProfile(goneId: String, keptId: String) {
        moveOverlay(goneId, { recordId, _ -> OverlayRecord.decode(recordId)?.profileId == goneId }, { it.ofProfile(keptId) }, { it }, { it.value })
        watchedSources(goneId).forEach { moveWatched(goneId, it, keptId, it) }
        moveFinished(goneId) { it.copy(profileId = keptId) }
    }

    /** Those that profile [profileId] watched something of: one may have no row yet. */
    private fun watchedSources(profileId: String): Set<String> =
        (database.historyQueries.selectLatest(profileId, Long.MAX_VALUE).executeAsList().map { it.source_id } +
            database.movieResumeQueries.selectLatest(profileId, Long.MAX_VALUE).executeAsList().map { it.source_id } +
            database.reminderQueries.selectByProfile(profileId).executeAsList().map { it.source_id }).toSet()

    private fun profileIds() = database.profileQueries.selectAll().executeAsList().map { it.id }

    /** Writes the rows that [isMoved] tells, among those that mention [goneId], under the record and the key they are to have. What is null stays behind. */
    private fun moveOverlay(
        goneId: String,
        isMoved: (String, String) -> Boolean,
        recordOf: (OverlayRecord) -> OverlayRecord?,
        keyOf: (String) -> String,
        valueOf: (OverlayField) -> OverlayValue?,
    ) {
        val text = OverlayPath.encode(goneId)
        fun moved(recordId: String, key: String) = if (isMoved(recordId, key)) OverlayRecord.decode(recordId)?.let(recordOf)?.encode() else null

        val writes = fields.selectMentioning(text).executeAsList().mapNotNull { row ->
            val to = moved(row.record_id, row.field_) ?: return@mapNotNull null
            val former = fields.selectField(row.record_id, row.field_).executeAsOne().toField()
            valueOf(former)?.let { OverlayField(to, keyOf(row.field_), it, former.hlc) }
        }
        rows.keepFields(writes, isOwn = true, passing)
        val entries = sets.selectMentioning(text).executeAsList().flatMap { row ->
            moved(row.record_id, row.element)?.let { entriesFor(it, keyOf(row.element), row.record_id, row.element) }.orEmpty()
        }
        rows.keepEntries(entries, isOwn = true, passing)
    }

    /** The additions of [element] to the set [recordId], as additions of [toElement] to [to]: those alone that say more than what is there. */
    private fun entriesFor(to: String, toElement: String, recordId: String, element: String): List<OverlaySetEntry> {
        val held = sets.selectByElement(to, toElement).executeAsList()
        val takenOutAt = takenOutAt(to, toElement)
        return sets.selectByElement(recordId, element).executeAsList().mapNotNull { former ->
            val tag = Hlc.decode(former.tag) ?: return@mapNotNull null
            // Taken out of the one that stays since, it is to stay out, whoever moves it there as well.
            OverlaySetEntry(to, toElement, tag, former.removed_at ?: takenOutAt.takeIf { it > tag.physicalMillis })
        }.filter { moved -> held.none { it.tag == moved.tag.encode() && (it.removed_at != null || moved.removedAtMillis == null) } }
    }

    /** When [element] was last taken out of the set [recordId], 0 when it never was. */
    private fun takenOutAt(recordId: String, element: String): Long = sets.selectByElement(recordId, element).executeAsList().maxOfOrNull { it.removed_at ?: 0 } ?: 0

    /** What profile [profileId] watched of source [sourceId] is what [toProfile] watched of [toSource] from then on. The rows left behind go with their owner. */
    private fun moveWatched(profileId: String, sourceId: String, toProfile: String, toSource: String) {
        val history = database.historyQueries
        val forgottenAt = if (isReceived && profileId != toProfile) forgottenSince(profileId, toProfile) else 0
        history.selectLatest(profileId, Long.MAX_VALUE).executeAsList().filter { it.source_id == sourceId && it.watched_at > forgottenAt }.forEach { row ->
            val to = SharedRecord.History(toProfile, Channel(toSource, row.channel_key))
            val held = history.selectRow(toProfile, toSource, row.channel_key).executeAsOneOrNull()
            val at = maxOf(row.watched_at, held?.watched_at ?: 0)
            if (isReceived && maxOf(held?.watched_at ?: 0, toldAt(to, WATCHED_AT)) >= row.watched_at) return@forEach
            // The other device may have counted a part of it already.
            val ms = (held?.watched_ms ?: 0).let { if (isReceived) maxOf(it, row.watched_ms) else it + row.watched_ms }
            outbox.noting(to, atMillis = at) { history.replace(toProfile, toSource, row.channel_key, at, ms) }
        }
        val movies = database.movieResumeQueries
        movies.selectLatest(profileId, Long.MAX_VALUE).executeAsList().filter { it.source_id == sourceId }.forEach { row ->
            val to = SharedRecord.Resume(toProfile, ResumeTarget.Movie(toSource, row.movie_key))
            val held = movies.selectOne(toProfile, toSource, row.movie_key).executeAsOneOrNull()
            if (maxOf(held?.updated_at ?: 0, finishedAt(to) ?: 0, toldAt(to, POSITION_MS)) >= row.updated_at) return@forEach
            outbox.noting(to, atMillis = row.updated_at) { movies.write(toProfile, toSource, row.movie_key, row.position_ms, row.duration_ms, row.updated_at) }
        }
        val reminders = database.reminderQueries
        val wanted = reminders.selectByProfile(toProfile).executeAsList().filter { it.source_id == toSource }.mapTo(HashSet()) { it.channel_key to it.start }
        reminders.selectByProfile(profileId).executeAsList().filter { it.source_id == sourceId && wanted.add(it.channel_key to it.start) }.forEach { row ->
            reminders.deleteOne(profileId, row.id)
            reminders.insert(row.id, toProfile, toSource, row.channel_key, row.start, row.stop, row.title, row.in_guide, row.created_at)
        }
    }

    /** When [toProfile] forgot what it watched, if that is after [profileId] was merged into it: what was of the latter went as well. 0 otherwise. */
    private fun forgottenSince(profileId: String, toProfile: String): Long {
        val erasedAt = clocks.erasureOf(toProfile) ?: return 0
        val mergedAt = fields.selectMentioning(OverlayPath.encode(profileId)).executeAsList().filter { SharedRecord.mergedOf(it.field_) == profileId }
            .mapNotNull { fields.selectField(it.record_id, it.field_).executeAsOneOrNull()?.toField() }.filter { it.value == SAID }.minOfOrNull { it.hlc }
        return if (mergedAt != null && mergedAt < erasedAt) erasedAt.physicalMillis else 0
    }

    /** When [field] of [record] was last told to be what it is, 0 when it never was: its row may be missing still. */
    private fun toldAt(record: SharedRecord, field: String): Long = fields.selectField(record.encode(), field).executeAsOneOrNull()?.hlc_time ?: 0

    /** The movies of what goes that were watched to their end are so for what stays, by the record that [toKept] makes, unless one was started again there since. */
    private fun moveFinished(goneId: String, toKept: (SharedRecord.Resume) -> SharedRecord.Resume) {
        val text = OverlayPath.encode(goneId)
        val told = fields.selectMentioning(text).executeAsList().filter { it.field_ == POSITION_MS }.map { it.record_id }
        // One that was just moved here, with a source, only waits to be told.
        val waiting = database.outboxQueries.selectWaitingMentioning(text).executeAsList().filter { it.item == POSITION_MS }.mapNotNull { it.record_id }
        val records = (told + waiting).distinct().mapNotNull { OverlayRecord.decode(it) as? SharedRecord.Resume }
            .filter { it.target is ResumeTarget.Movie && (it.profileId == goneId || it.sourceId == goneId) }
        records.forEach { record ->
            val at = finishedAt(record) ?: return@forEach
            val to = toKept(record)
            val movie = to.target as ResumeTarget.Movie
            val held = database.movieResumeQueries.selectOne(to.profileId, movie.sourceId, movie.key).executeAsOneOrNull()
            if (maxOf(held?.updated_at ?: 0, finishedAt(to) ?: 0, toldAt(to, POSITION_MS)) >= at) return@forEach
            database.movieResumeQueries.deleteOne(to.profileId, movie.sourceId, movie.key)
            // Told even without a row here: another device may have given it one.
            outbox.note(listOf(to.encode() to POSITION_MS), emptyList(), at)
        }
    }

    /** When the movie of [record] was watched to its end, which takes its row away: told, or waiting to be. Null when it was not, as far as is known. */
    private fun finishedAt(record: SharedRecord.Resume): Long? {
        val movie = record.target as ResumeTarget.Movie
        if (database.movieResumeQueries.selectOne(record.profileId, movie.sourceId, movie.key).executeAsOneOrNull() != null) return null
        val waiting = database.outboxQueries.selectWaitingItem(record.encode(), false, POSITION_MS, ::Waiting).executeAsOneOrNull()?.takeUnless { it.isDated }
        return waiting?.changedAt ?: fields.selectField(record.encode(), POSITION_MS).executeAsOneOrNull()?.toField()?.takeIf { it.value == OverlayValue.Cleared }?.hlc?.physicalMillis
    }

    /**
     * The guides that the user linked, and those that were unlinked, each with its clock value. One that the source announced copies its account and goes with it:
     * the one that stays announces its own.
     */
    private fun moveGuides(goneId: String, keptId: String, announced: AnnouncedGuides) {
        val links = database.sourceEpgQueries
        val from = SharedRecord.Source(goneId).encode()
        val to = SharedRecord.Source(keptId).encode()
        val told = sets.selectMentioning(OverlayPath.encode(goneId)).executeAsList().filter { it.record_id == from }.mapNotNull { SharedRecord.Source.guideOf(it.element) }
        (links.selectBySource(goneId).executeAsList().map { it.epg_source_id } + told).distinct().filter { it !in announced }.forEach { guideId ->
            val element = SharedRecord.Source.elementOf(guideId)
            listOf(goneId, keptId).forEach { clocks.dateUnlinked(it, guideId, atMillis) }
            // Linked here, and not told yet: it has no clock value to go with.
            val isUntold = tables.isLinked(goneId, guideId) && sets.selectByElement(from, element).executeAsList().none { it.removed_at == null }
            val linkedAt = clocks.undated(from, element, isElement = true)?.changedAt ?: atMillis
            val moved = entriesFor(to, element, from, element)
            rows.keepEntries(moved, isOwn = false, passing)
            val additions = sets.selectByElement(to, element).executeAsList()
            // They have their clock values. A link made here and not told yet has none, and goes on waiting for it when none of them stands for it.
            if (moved.isNotEmpty() && (additions.any { it.removed_at == null } || clocks.undated(to, element, isElement = true) == null)) {
                database.outboxQueries.noteDated(to, element, true)
            }
            val isWanted = additions.any { it.removed_at == null } || (isUntold && takenOutAt(to, element) <= linkedAt)
            if (tables.isLinked(keptId, guideId)) {
                if (!isWanted && additions.isNotEmpty() && clocks.undated(to, element, isElement = true) == null) database.dropLink(keptId, guideId)
                return@forEach
            }
            val guide = database.epgSourceQueries.selectById(guideId).executeAsOneOrNull()
            if (!isWanted || guide == null) return@forEach
            // It may hold nothing of the channels that this source alone has.
            database.epgSourceQueries.expireNow(guideId)
            links.replace(keptId, guideId, if (guide.announced_by == keptId) GuideOrigin.ANNOUNCED else GuideOrigin.MANUAL)
            if (additions.none { it.removed_at == null }) outbox.noteLink(keptId, guideId, linkedAt)
        }
    }

    /** The guides that source [goneId] alone announces, and the one of [keptId] that is the same. */
    private inner class AnnouncedGuides(private val goneId: String, keptId: String) {
        private val links = database.sourceEpgQueries
        private val kept = links.selectBySource(keptId).executeAsList()
        private val served = kept.map { it.epg_source_id }.toSet()
        private val linked = links.selectBySource(goneId).executeAsList().associate { it.epg_source_id to it.origin }

        // One whose address the user changed is theirs.
        private val announced = linked.filter { (guideId, origin) -> origin == GuideOrigin.ANNOUNCED && announcedBy(guideId) != null }.keys - served

        /** Null when nothing tells which one it is. */
        val same: String? = kept.filter { it.origin == GuideOrigin.ANNOUNCED }.singleOrNull()?.epg_source_id?.takeIf { announced.size <= 1 }

        operator fun contains(guideId: String): Boolean = guideId in announced || (guideId !in served && guideId !in linked && announcedBy(guideId) == goneId)

        /** The other device may have deleted it already, with the source: what was told of it says whose it was. */
        private fun announcedBy(guideId: String): String? = database.epgSourceQueries.selectById(guideId).executeAsOneOrNull().let { guide ->
            if (guide != null) guide.announced_by else fields.selectField(SharedRecord.Guide(guideId).encode(), ANNOUNCED_BY).executeAsOneOrNull()?.value_text
        }
    }

    /** What reads the channels on this device. */
    private fun moveEngines(goneId: String, keptId: String) {
        val engines = EngineChoiceStore(settings)
        val all = engines.all()
        all.filterKeys { it.sourceId == goneId }.mapKeys { (channel, _) -> Channel(keptId, channel.key) }.filterKeys { it !in all }.entries
            .groupBy({ it.value }, { it.key }).forEach { (choice, channels) -> engines.save(channels, choice) }
    }

    /** The names of what is of source [goneId], in source [keptId]. */
    private inner class MovedSource(private val goneId: String, private val keptId: String, private val guides: AnnouncedGuides) {
        /** Null for what describes the source itself, and for what the tables hold: [moveWatched] and [moveGuides] see to it. */
        fun record(record: OverlayRecord): OverlayRecord? = when (record) {
            is OverlayRecord.ChannelMeta -> OverlayRecord.ChannelMeta(moved(record.channel) as Channel)
            is OverlayRecord.GroupMeta -> OverlayRecord.GroupMeta(moved(record.group) as ProviderGroup)
            is OverlayRecord.Order -> record.copy(container = (record.container as? ProviderGroup)?.let { moved(it) as OrderContainer } ?: record.container)
            is SharedRecord.Resume -> (record.target as? ResumeTarget.Replay)?.let { record.copy(target = it.copy(channel = moved(it.channel) as Channel)) }
            is SharedRecord.Variant, is SharedRecord.Playlist -> record
            // Whatever was merged into it goes where it goes.
            is SharedRecord.SourceTwins -> record.copy(sourceId = keptId)
            is SharedRecord -> null
            // Hidden on the one that goes, a channel is hidden on the other. Null, and only what is hidden on the one that stays is.
            is OverlayRecord.Hidden -> record
            else -> record
        }

        fun key(key: String): String {
            // What someone said that an item did not become is an item of the same source.
            val prefix = if (key.startsWith(REFUSAL)) REFUSAL else ""
            return ListItem.decode(key.removePrefix(prefix))?.let { prefix + moved(it).encode() } ?: key
        }

        /** Null for a guide chosen for a channel, when it goes with the source and the one that stays has none for it. */
        fun value(field: OverlayField): OverlayValue? {
            if (field.field !in GUIDE_FIELDS) return field.value
            val guide = fields.selectField(field.recordId, GUIDE_ID).executeAsOneOrNull()?.value_text
            if (guide == null || guide !in guides) return field.value
            return guides.same?.let { if (field.field == GUIDE_ID) OverlayValue.Text(it) else field.value }
        }

        private fun moved(item: ListItem): ListItem = when {
            item is Channel && item.sourceId == goneId -> Channel(keptId, item.key)
            item is ProviderGroup && item.sourceId == goneId -> ProviderGroup(keptId, item.key)
            else -> item
        }
    }
}

/** This record, of a profile, as one of profile [profileId]; null for what the tables hold and for what is of the former one alone. */
private fun OverlayRecord.ofProfile(profileId: String): OverlayRecord? = when (this) {
    is OverlayRecord.Layout -> copy(profileId = profileId)
    is OverlayRecord.Hidden -> copy(profileId = profileId)
    is OverlayRecord.Order -> copy(profileId = profileId)
    is OverlayRecord.PersonalGroupMeta -> copy(profileId = profileId)
    is OverlayRecord.Favourites -> copy(profileId = profileId)
    is SharedRecord.Playlist -> copy(profileId = profileId)
    is SharedRecord.Setting -> copy(profileId = profileId)
    is SharedRecord.ProfileTwins -> copy(profileId = profileId)
    // The movies are in their table. An erasure would take away what the other one watched.
    is SharedRecord.Resume -> if (target is ResumeTarget.Replay) copy(profileId = profileId) else null
    else -> null
}
