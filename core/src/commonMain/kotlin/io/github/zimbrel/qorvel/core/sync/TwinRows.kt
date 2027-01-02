package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.Reminder
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.dropLink
import io.github.zimbrel.qorvel.core.db.outdateList
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.device.LastPlaylistStore
import io.github.zimbrel.qorvel.core.device.ShownSourceStore
import io.github.zimbrel.qorvel.core.overlay.ANNOUNCED_BY
import io.github.zimbrel.qorvel.core.overlay.APART_PREFIX
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EpisodesSeenContent
import io.github.zimbrel.qorvel.core.overlay.GUIDE_FIELDS
import io.github.zimbrel.qorvel.core.overlay.GUIDE_ID
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.InSource
import io.github.zimbrel.qorvel.core.overlay.LAST_EPISODE
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.MoviesSeenContent
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayPath
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.POSITION_MS
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderItem
import io.github.zimbrel.qorvel.core.overlay.REFUSAL
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SAID
import io.github.zimbrel.qorvel.core.overlay.START
import io.github.zimbrel.qorvel.core.overlay.STOPPED_AT
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.SourceField
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.WATCHED_AT
import io.github.zimbrel.qorvel.core.overlay.apartFrom
import io.github.zimbrel.qorvel.core.overlay.content
import io.github.zimbrel.qorvel.core.overlay.hasTable
import io.github.zimbrel.qorvel.core.overlay.inOrder
import io.github.zimbrel.qorvel.core.overlay.insert
import io.github.zimbrel.qorvel.core.overlay.playlistsOf
import io.github.zimbrel.qorvel.core.overlay.record
import io.github.zimbrel.qorvel.core.overlay.recordOf
import io.github.zimbrel.qorvel.core.overlay.sourcesOf
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import kotlin.time.Instant

/**
 * Gives a source, or a profile, what is of another one that its caller deletes next, in the same transaction. Of what both have, the last write stays, be it
 * one that cleared or took out: whatever moves keeps the clock value it had, so that devices that merge the same two write the same, and none undoes what another one
 * did since.
 *
 * @param atMillis when they are merged.
 * @param earliest the time of the device, or an earlier one when the storage gives it: a reminder that is over by then moves without a word.
 * @param isReceived when another device merged them, what it gave being written already: only what it could not know of moves, what is of this device alone
 * and what came later.
 * @param passing the sources and the profiles deleted already that something came of since: it is moved as well.
 * @param stayingProfiles where the profiles that go go, each by itself: one that is deleted already is told by the other one to be a child's or not.
 */
internal class TwinRows(
    private val database: QorvelDatabase,
    private val settings: DeviceSettingStore,
    private val atMillis: Long,
    private val earliest: Instant,
    private val isReceived: Boolean = false,
    private val passing: Set<String> = emptySet(),
    private val stayingProfiles: Map<String, String> = emptyMap(),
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
        moveOverlay(goneId, { recordId, key -> goneId in sourcesOf(recordId, key) && !isTwinHidden(recordId, key, goneId) }, moved::place, moved::value)
        profileIds().forEach { moveWatched(it, goneId, it, keptId) }
        moveEnded(goneId) { it.placedIn({ profile -> profile }, { keptId }) }
        moveGuides(goneId, keptId, announced)
        EngineChoiceStore(settings).moveSource(goneId, keptId)
    }

    /**
     * Gives what a former version left behind when it merged source [goneId]: what a profile says of it alone, which it did not know. It is told, under the clock value it had: a
     * snapshot of such a version, which has it where it was, would otherwise take it away from here after a long absence.
     */
    fun moveLeftParts(goneId: String, keptId: String) {
        val moved = MovedSource(goneId, keptId, AnnouncedGuides(goneId, keptId))
        moveOverlay(goneId, { recordId, key -> isPart(recordId, key, goneId) && !isTwinHidden(recordId, key, goneId) }, moved::place, moved::value)
    }

    /** Whether [key] is what a profile says of source [sourceId] alone. */
    private fun isPart(recordId: String, key: String, sourceId: String): Boolean =
        (ListItem.decode(key) as? InSource)?.sourceId == sourceId || OverlayRecord.decode(recordId)?.let { SourceField.of(it, key) }?.sourceId == sourceId

    /**
     * Whether [key] is a channel, a group or a category of source [goneId] that an adult hid, or a country or a theme in it. It was there twice, and the other one is to be seen still. What
     * a child does not see, it does not see either once the source is gone; nor does a profile that is told of further on. What was shown there in spite of all is so there alone, for everyone.
     */
    private fun isTwinHidden(recordId: String, key: String, goneId: String): Boolean {
        val profileId = OverlayRecord.decode(recordId)?.takeIf { it is OverlayRecord.Hidden || it is OverlayRecord.HiddenCategories }?.profileId ?: return false
        val item = ListItem.decode(key)
        if (item is InSource && item.isShown) return item.sourceId == goneId
        val sourceId = (item as? ProviderItem)?.sourceId ?: (item as? TitleCategory)?.sourceId ?: (item as? InSource)?.sourceId
        return sourceId == goneId && (isChild(profileId) ?: stayingProfiles[profileId]?.let(::isChild)) == false
    }

    /** Null for a profile that has no row here. */
    private fun isChild(profileId: String): Boolean? = database.profileQueries.selectIsChild(profileId).executeAsOneOrNull()

    fun moveProfile(goneId: String, keptId: String) {
        moveOverlay(goneId, { recordId, _ -> OverlayRecord.decode(recordId)?.profileId == goneId }, { record, key -> record.ofProfile(keptId)?.let { it to key } }, { it.value })
        moveLastPlaylist(goneId, keptId)
        settings.move(from = ShownSourceStore.key(goneId), to = ShownSourceStore.key(keptId))
        watchedSources(goneId).forEach { moveWatched(goneId, it, keptId, it) }
        moveEnded(goneId) { it.placedIn({ keptId }, { source -> source }) }
        OwnSettingStore(settings).moveProfile(goneId, keptId)
        // Its list is made from some of them.
        database.outdateList(keptId)
    }

    /** Those that profile [profileId] watched something of: one may have no row yet. */
    private fun watchedSources(profileId: String): Set<String> =
        (database.historyQueries.selectLatest(profileId, Long.MAX_VALUE).executeAsList().map { it.source_id } +
            database.movieResumeQueries.selectLatest(profileId, Long.MAX_VALUE).executeAsList().map { it.source_id } +
            database.episodeResumeQueries.selectByProfile(profileId).executeAsList().map { it.source_id } +
            database.seriesWatchedQueries.selectByProfile(profileId).executeAsList().map { it.source_id } +
            database.episodeSeenQueries.selectByProfile(profileId).executeAsList().map { it.source_id } +
            database.movieSeenQueries.selectByProfile(profileId).executeAsList().map { it.source_id } +
            database.reminderQueries.selectByProfile(profileId).executeAsList().map { it.source_id }).toSet()

    private fun profileIds() = database.profileQueries.selectAll().executeAsList().map { it.id }

    /** Writes the rows that [isMoved] tells, among those that mention [goneId], under the record and the key they are to have. What is null stays behind. */
    private fun moveOverlay(
        goneId: String,
        isMoved: (String, String) -> Boolean,
        placeOf: (OverlayRecord, String) -> Pair<OverlayRecord, String>?,
        valueOf: (OverlayField) -> OverlayValue?,
    ) {
        val text = OverlayPath.encode(goneId)
        fun moved(recordId: String, key: String) =
            if (isMoved(recordId, key)) OverlayRecord.decode(recordId)?.let { placeOf(it, key) }?.let { (to, toKey) -> to.encode() to toKey } else null

        val writes = fields.selectMentioning(text).executeAsList().mapNotNull { row ->
            val (to, toField) = moved(row.record_id, row.field_) ?: return@mapNotNull null
            val former = fields.selectField(row.record_id, row.field_).executeAsOne().toField()
            valueOf(former)?.let { OverlayField(to, toField, it, former.hlc) }
        }
        rows.keepFields(writes, isOwn = true, passing)
        val entries = sets.selectMentioning(text).executeAsList().flatMap { row ->
            moved(row.record_id, row.element)?.let { (to, toElement) -> entriesFor(to, toElement, row.record_id, row.element) }.orEmpty()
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
            if (lastOf(to) >= row.updated_at) return@forEach
            movingStop(SharedRecord.Resume(profileId, ResumeTarget.Movie(sourceId, row.movie_key)), to, row.updated_at) {
                movies.write(toProfile, toSource, row.movie_key, row.position_ms, row.duration_ms, row.updated_at)
            }
        }
        moveMoviesSeen(profileId, sourceId, toProfile, toSource)
        moveSeries(profileId, sourceId, toProfile, toSource)
        moveReminders(profileId, sourceId, toProfile, toSource)
    }

    /**
     * Runs [write], which gives [to] where [from] was stopped at [stoppedAt]. When that was told already, by whichever device, it moves as it was told: with the name
     * of the device that stopped it, and its clock values. It is of this device otherwise.
     */
    private fun movingStop(from: SharedRecord.Resume, to: SharedRecord.Resume, stoppedAt: Long, write: () -> Unit) {
        val told = fields.selectByRecord(from.encode()).executeAsList().map { it.toField() }
        val moved = told.map { it.copy(recordId = to.encode()) }
        val isWhole = moved.any { it.field == STOPPED_AT && it.value == OverlayValue.Integer(stoppedAt) } && moved.all { field ->
            fields.selectField(field.recordId, field.field).executeAsOneOrNull()?.toField().let { it == null || it.hlc < field.hlc }
        }
        if (!isWhole) return outbox.noting(to, atMillis = stoppedAt, change = write)
        write()
        rows.keepFields(moved, isOwn = false, passing)
        outbox.noteDated(moved)
    }

    /** One seen on either side is seen, when it was last. */
    private fun moveMoviesSeen(profileId: String, sourceId: String, toProfile: String, toSource: String) {
        val seen = database.movieSeenQueries
        val to = SharedRecord.MoviesSeen(toProfile, toSource)
        seen.selectBySource(profileId, sourceId).executeAsList().forEach { row ->
            val field = MoviesSeenContent.fieldOf(row.movie_key)
            if (maxOf(seen.selectOne(toProfile, toSource, row.movie_key).executeAsOneOrNull() ?: 0, toldAt(to, field)) >= row.seen_at) return@forEach
            seen.write(toProfile, toSource, row.movie_key, row.seen_at)
            outbox.note(listOf(to.encode() to field), emptyList(), row.seen_at)
        }
    }

    /** As [moveWatched], for the series: each episode is where it was stopped last, one seen on either side is seen, and the last one watched is that of the side that watched last. */
    private fun moveSeries(profileId: String, sourceId: String, toProfile: String, toSource: String) {
        val episodes = database.episodeResumeQueries
        episodes.selectByProfile(profileId).executeAsList().filter { it.source_id == sourceId }.forEach { row ->
            val to = SharedRecord.Resume(toProfile, ResumeTarget.Episode(toSource, row.series_key, row.episode_key))
            if (lastOf(to) >= row.updated_at) return@forEach
            movingStop(SharedRecord.Resume(profileId, ResumeTarget.Episode(sourceId, row.series_key, row.episode_key)), to, row.updated_at) {
                episodes.write(toProfile, toSource, row.series_key, row.episode_key, row.position_ms, row.duration_ms, row.updated_at)
            }
        }
        val watched = database.seriesWatchedQueries
        watched.selectByProfile(profileId).executeAsList().filter { it.source_id == sourceId }.forEach { row ->
            val to = SharedRecord.SeriesWatched(toProfile, toSource, row.series_key)
            if (lastOf(to) >= row.updated_at) return@forEach
            outbox.noting(to, atMillis = row.updated_at) { watched.write(toProfile, toSource, row.series_key, row.episode_key, row.updated_at) }
        }
        val seen = database.episodeSeenQueries
        val held = seen.selectByProfile(toProfile).executeAsList().filter { it.source_id == toSource }.associate { (it.series_key to it.episode_key) to it.seen_at }
        seen.selectByProfile(profileId).executeAsList().filter { it.source_id == sourceId }.forEach { row ->
            val to = SharedRecord.EpisodesSeen(toProfile, toSource, row.series_key)
            val field = EpisodesSeenContent.fieldOf(row.episode_key)
            if (maxOf(held[row.series_key to row.episode_key] ?: 0, toldAt(to, field)) >= row.seen_at) return@forEach
            seen.write(toProfile, toSource, row.series_key, row.episode_key, row.seen_at)
            // Its own field alone: the record holds all those seen of the series.
            outbox.note(listOf(to.encode() to field), emptyList(), row.seen_at)
        }
    }

    /** As [moveWatched], for the programmes to be told of. The source is in the name of each: it takes another one with it. */
    private fun moveReminders(profileId: String, sourceId: String, toProfile: String, toSource: String) {
        val reminders = database.reminderQueries
        val held = reminders.selectByProfile(toProfile).executeAsList().filter { it.source_id == toSource }
        // One that was taken off there since is taken off here.
        held.forEach { row ->
            val at = endedAt(row.content().recordOf(profileId, sourceId)) ?: return@forEach
            val to = row.record()
            if (maxOf(row.created_at, toldAt(to, START)) < at) row.telling(to, at) { reminders.deleteOne(toProfile, row.id) }
        }
        val wanted = held.mapTo(HashSet()) { it.channel_key to it.start }
        reminders.selectByProfile(profileId).executeAsList().filter { it.source_id == sourceId && wanted.add(it.channel_key to it.start) }.forEach { row ->
            val to = row.content().recordOf(toProfile, toSource)
            // What nobody told there gives no moment: it takes nothing off, however old the reminder is.
            maxOf(endedAt(to) ?: 0, toldAt(to, START)).let { if (it > 0 && it >= row.created_at) return@forEach }
            row.telling(to, row.created_at) {
                reminders.deleteOne(profileId, row.id)
                database.insert(row.copy(profile_id = toProfile, source_id = toSource))
            }
        }
    }

    /** The others forget what is over a day after its end, long before its row goes here: they are not to hear of it again. */
    private fun Reminder.telling(to: SharedRecord, atMillis: Long, change: () -> Unit) =
        if (earliest >= Instant.fromEpochMilliseconds(stop)) change() else outbox.noting(to, atMillis = atMillis, change = change)

    /** When [toProfile] forgot what it watched, if that is after [profileId] was merged into it: what was of the latter went as well. 0 otherwise. */
    private fun forgottenSince(profileId: String, toProfile: String): Long {
        val erasedAt = clocks.erasureOf(toProfile) ?: return 0
        val mergedAt = fields.selectMentioning(OverlayPath.encode(profileId)).executeAsList().filter { SharedRecord.mergedOf(it.field_) == profileId }
            .mapNotNull { fields.selectField(it.record_id, it.field_).executeAsOneOrNull()?.toField() }.filter { it.value == SAID }.minOfOrNull { it.hlc }
        return if (mergedAt != null && mergedAt < erasedAt) erasedAt.physicalMillis else 0
    }

    /** When [field] of [record] was last told to be what it is, 0 when it never was: its row may be missing still. */
    private fun toldAt(record: SharedRecord, field: String): Long = fields.selectField(record.encode(), field).executeAsOneOrNull()?.hlc_time ?: 0

    /**
     * The movies and the episodes of what goes that were watched to their end are so for what stays, and the series that were taken out of those begun are out, by the
     * record that [toKept] makes, unless one was started again there since.
     */
    private fun moveEnded(goneId: String, toKept: (SharedRecord) -> SharedRecord?) {
        val text = OverlayPath.encode(goneId)
        val told = fields.selectMentioning(text).executeAsList().filter { it.field_ in ENDS }.map { it.record_id }
        // One that was just moved here, with a source, only waits to be told.
        val waiting = database.outboxQueries.selectWaitingMentioning(text).executeAsList().filter { it.item in ENDS }.mapNotNull { it.record_id }
        // What was seen before there was a vault says it by itself.
        val seen = profileIds().flatMap { profileId ->
            database.episodeSeenQueries.selectByProfile(profileId).executeAsList().map { SharedRecord.Resume(profileId, ResumeTarget.Episode(it.source_id, it.series_key, it.episode_key)) } +
                database.movieSeenQueries.selectByProfile(profileId).executeAsList().map { SharedRecord.Resume(profileId, ResumeTarget.Movie(it.source_id, it.movie_key)) }
        }.filter { it.profileId == goneId || it.sourceId == goneId }
        val records = (told + waiting).distinct().mapNotNull { OverlayRecord.decode(it) as? SharedRecord }
            .filter { isEnding(it) && (it.profileId == goneId || it.sourceId == goneId) } + seen
        records.distinct().forEach { record ->
            val at = endedAt(record) ?: return@forEach
            val to = toKept(record) ?: return@forEach
            // That it was seen is there already, just moved: it does not tell the end.
            if (maxOf(rowAt(to) ?: 0, endToldAt(to) ?: 0, tables.removalField(to)?.let { toldAt(to, it) } ?: 0) >= at) return@forEach
            deleteRow(to)
            // Told even without a row here: another device may have given it one.
            outbox.note(listOf(to.encode() to checkNotNull(tables.removalField(to))), emptyList(), at)
        }
    }

    private fun isEnding(record: SharedRecord) = (record is SharedRecord.Resume && record.target.hasTable) || record is SharedRecord.SeriesWatched

    /** When [record] last became what it is, a row or its end: here, or as it was told. 0 when nothing says. */
    private fun lastOf(record: SharedRecord): Long =
        maxOf(rowAt(record) ?: 0, endedAt(record) ?: 0, tables.removalField(record)?.let { toldAt(record, it) } ?: 0)

    /** The date of the row of [record], null without any. */
    private fun rowAt(record: SharedRecord): Long? = when (record) {
        is SharedRecord.SeriesWatched -> database.seriesWatchedQueries.selectOne(record.profileId, record.sourceId, record.series).executeAsOneOrNull()?.updated_at
        is SharedRecord.Resume -> when (val target = record.target) {
            is ResumeTarget.Movie -> database.movieResumeQueries.selectOne(record.profileId, target.sourceId, target.key).executeAsOneOrNull()?.updated_at
            is ResumeTarget.Episode -> database.episodeResumeQueries.selectOne(record.profileId, target.sourceId, target.series, target.key).executeAsOneOrNull()?.updated_at
            is ResumeTarget.Replay, is ResumeTarget.Recording -> null
        }
        else -> null
    }

    private fun deleteRow(record: SharedRecord) {
        when (record) {
            is SharedRecord.SeriesWatched -> database.seriesWatchedQueries.deleteOne(record.profileId, record.sourceId, record.series)
            is SharedRecord.Resume -> when (val target = record.target) {
                is ResumeTarget.Movie -> database.movieResumeQueries.deleteOne(record.profileId, target.sourceId, target.key)
                is ResumeTarget.Episode -> database.episodeResumeQueries.deleteOne(record.profileId, target.sourceId, target.series, target.key)
                is ResumeTarget.Replay, is ResumeTarget.Recording -> Unit
            }
            else -> Unit
        }
    }

    /**
     * When [record] came to its end, which takes its row away: a movie or an episode watched to it, a series or a programme that is not wanted any more. Told, or
     * waiting to be. Null when it did not, as far as is known.
     */
    private fun endedAt(record: SharedRecord): Long? = if (tables.fields(record) != null) null else {
        listOfNotNull(endToldAt(record), (record as? SharedRecord.Resume)?.let { seenAt(it.profileId, it.target) }).maxOrNull()
    }

    /** As [endedAt], but for what only the movies and the episodes seen say. */
    private fun endToldAt(record: SharedRecord): Long? {
        val field = tables.removalField(record) ?: return null
        if (tables.fields(record) != null) return null
        val waiting = database.outboxQueries.selectWaitingItem(record.encode(), false, field, ::Waiting).executeAsOneOrNull()?.takeUnless { it.isDated }
        return waiting?.changedAt ?: fields.selectField(record.encode(), field).executeAsOneOrNull()?.toField()?.takeIf { it.value == OverlayValue.Cleared }?.hlc?.physicalMillis
    }

    /** When [target] was last seen to its end, null when it was not. */
    private fun seenAt(profileId: String, target: ResumeTarget): Long? = when (target) {
        is ResumeTarget.Movie -> database.movieSeenQueries.selectOne(profileId, target.sourceId, target.key).executeAsOneOrNull()
        is ResumeTarget.Episode ->
            database.episodeSeenQueries.selectDates(profileId, target.sourceId, target.series).executeAsList().firstOrNull { it.episode_key == target.key }?.seen_at
        is ResumeTarget.Replay, is ResumeTarget.Recording -> null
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

    /**
     * Profile [keptId] keeps the playlist it watched last on this device, or else takes that of [goneId]; one that is deleted is none. To be called once the
     * playlists are moved: they keep their identifiers.
     */
    private fun moveLastPlaylist(goneId: String, keptId: String) {
        val last = LastPlaylistStore(settings)
        val taken = last.of(goneId) ?: return
        last.clear(goneId)
        val playlists = database.playlistsOf(keptId)
        if (taken in playlists && last.of(keptId) !in playlists) last.save(keptId, taken)
    }

    /** The names of what is of source [goneId], in source [keptId]. */
    private inner class MovedSource(private val goneId: String, private val keptId: String, private val guides: AnnouncedGuides) {
        /** The record and the key of [key] in [record], null for what stays behind. */
        fun place(record: OverlayRecord, key: String): Pair<OverlayRecord, String>? {
            val to = record(record) ?: return null
            val other = if (to is OverlayRecord.ChannelMeta) apartFrom(key) else null
            if (to !is OverlayRecord.ChannelMeta || other == null) return to to (partOf(record, key) ?: key(key))
            // Two that are not one are written in the record of the first of them. Of the two sources that are one, they were the same.
            val (first, second) = inOrder(to.channel, moved(other) as Channel)
            return if (first == second) null else OverlayRecord.ChannelMeta(first) to APART_PREFIX + second.encode()
        }

        /** Null for what describes the source itself, and for what the tables hold: [moveWatched] and [moveGuides] see to it. */
        private fun record(record: OverlayRecord): OverlayRecord? = when (record) {
            is OverlayRecord.ChannelMeta -> OverlayRecord.ChannelMeta(moved(record.channel) as Channel)
            is OverlayRecord.GroupMeta -> OverlayRecord.GroupMeta(moved(record.group) as ProviderGroup)
            is OverlayRecord.CategoryMeta -> OverlayRecord.CategoryMeta(moved(record.category) as TitleCategory)
            is OverlayRecord.TitleMeta -> OverlayRecord.TitleMeta(moved(record.title) as Title)
            is OverlayRecord.Order -> record.copy(container = (record.container as? ProviderGroup)?.let { moved(it) as OrderContainer } ?: record.container)
            is SharedRecord.Resume -> if (record.target is ResumeTarget.Replay) record.placedIn({ it }, { keptId }) else null
            // But for what [isTwinHidden] says.
            is OverlayRecord.Hidden, is OverlayRecord.HiddenCategories -> record
            is OverlayRecord.Layout, is OverlayRecord.PersonalGroupMeta, is OverlayRecord.Favourites, is SharedRecord.Variant, is SharedRecord.Playlist -> record
            is OverlayRecord.TitleFavourites, is OverlayRecord.TitlePlaylist -> record
            // Whatever was merged into it goes where it goes.
            is SharedRecord.SourceTwins -> record.copy(sourceId = keptId)
            is SharedRecord.History, is SharedRecord.SeriesWatched, is SharedRecord.EpisodesSeen, is SharedRecord.MoviesSeen, is SharedRecord.Reminder -> null
            // The one that stays has its own.
            is SharedRecord.Source, is SharedRecord.SourceIndex, is SharedRecord.SourceFile -> null
            // Each device says again what it keeps of the channels, as [EngineChoiceStore.moveSource] leaves it.
            is SharedRecord.Device -> null
            // It stays as it was said, whatever becomes of the source.
            is OverlayRecord.ChildAnswers -> null
            // Of no source.
            is OverlayRecord.Deletions, is SharedRecord.Guide, is SharedRecord.Profile, is SharedRecord.ProfileTwins, is SharedRecord.HistoryErasure, is SharedRecord.Setting -> null
        }

        /** The field that the source that stays has of its own, for one of the other. */
        private fun partOf(record: OverlayRecord, key: String): String? = SourceField.of(record, key)?.takeIf { it.sourceId == goneId }?.copy(sourceId = keptId)?.encode()

        private fun key(key: String): String {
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
            item is TitleCategory && item.sourceId == goneId -> item.copy(sourceId = keptId)
            item is Title && item.sourceId == goneId -> item.copy(sourceId = keptId)
            item is InSource && item.sourceId == goneId -> item.copy(sourceId = keptId)
            else -> item
        }
    }
}

/** The fields whose clearing tells that a movie, an episode or a series came to its end. */
private val ENDS = setOf(POSITION_MS, LAST_EPISODE)

/** This record, of a profile, as one of profile [profileId]; null for what the tables hold and for what is of the former one alone. */
private fun OverlayRecord.ofProfile(profileId: String): OverlayRecord? = when (this) {
    is OverlayRecord.Layout -> copy(profileId = profileId)
    is OverlayRecord.Hidden -> copy(profileId = profileId)
    is OverlayRecord.HiddenCategories -> copy(profileId = profileId)
    is OverlayRecord.Order -> copy(profileId = profileId)
    is OverlayRecord.PersonalGroupMeta -> copy(profileId = profileId)
    is OverlayRecord.Favourites -> copy(profileId = profileId)
    is SharedRecord.Playlist -> copy(profileId = profileId)
    is OverlayRecord.TitleFavourites -> copy(profileId = profileId)
    is OverlayRecord.TitlePlaylist -> copy(profileId = profileId)
    is SharedRecord.Setting -> copy(profileId = profileId)
    is SharedRecord.ProfileTwins -> copy(profileId = profileId)
    is SharedRecord.Resume -> if (target.hasTable) null else copy(profileId = profileId)
    is SharedRecord.History, is SharedRecord.SeriesWatched, is SharedRecord.EpisodesSeen, is SharedRecord.MoviesSeen, is SharedRecord.Reminder -> null
    // It would take away what the other one watched.
    is SharedRecord.HistoryErasure -> null
    // The one that stays has its own.
    is SharedRecord.Profile -> null
    // Of no profile.
    is OverlayRecord.ChannelMeta, is OverlayRecord.GroupMeta, is OverlayRecord.CategoryMeta, is OverlayRecord.TitleMeta, is OverlayRecord.Deletions -> null
    is OverlayRecord.ChildAnswers -> null
    is SharedRecord.Source, is SharedRecord.SourceIndex, is SharedRecord.SourceFile, is SharedRecord.SourceTwins, is SharedRecord.Guide, is SharedRecord.Variant -> null
    is SharedRecord.Device -> null
}

/** What was watched, in the profile and the source that these are now. Null for any other record, and for a reminder, which its source gives its name. */
internal fun SharedRecord.placedIn(profileAfter: (String) -> String, sourceAfter: (String) -> String): SharedRecord? = when (this) {
    is SharedRecord.History -> SharedRecord.History(profileAfter(profileId), channel.copy(sourceId = sourceAfter(channel.sourceId)))
    is SharedRecord.Resume -> SharedRecord.Resume(
        profileAfter(profileId),
        when (val target = target) {
            is ResumeTarget.Movie -> target.copy(sourceId = sourceAfter(target.sourceId))
            is ResumeTarget.Episode -> target.copy(sourceId = sourceAfter(target.sourceId))
            is ResumeTarget.Replay -> target.copy(channel = target.channel.copy(sourceId = sourceAfter(target.sourceId)))
            is ResumeTarget.Recording -> target
        },
    )
    is SharedRecord.SeriesWatched -> copy(profileId = profileAfter(profileId), sourceId = sourceAfter(sourceId))
    is SharedRecord.EpisodesSeen -> copy(profileId = profileAfter(profileId), sourceId = sourceAfter(sourceId))
    is SharedRecord.MoviesSeen -> copy(profileId = profileAfter(profileId), sourceId = sourceAfter(sourceId))
    else -> null
}
