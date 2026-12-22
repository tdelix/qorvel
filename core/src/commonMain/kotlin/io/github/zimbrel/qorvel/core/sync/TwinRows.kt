package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayPath
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.REFUSAL
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.sourcesOf
import io.github.zimbrel.qorvel.core.overlay.toField

/**
 * Gives a source, or a profile, what is of another one that its caller deletes next, in the same transaction. What the one that stays was given already is
 * its own. The writes are of this device, at [now].
 */
internal class TwinRows(private val database: QorvelDatabase, private val settings: DeviceSettingStore, private val now: Hlc) {
    private val fields = database.overlayFieldQueries
    private val sets = database.overlaySetQueries
    private val rows = OverlayRows(database)
    private val outbox = Outbox(database)

    /** Both list the same account: a channel has the same key in each. */
    fun moveSource(goneId: String, keptId: String) {
        val moved = MovedSource(goneId, keptId)
        moveOverlay(goneId, { recordId, key -> goneId in sourcesOf(recordId, key) }, moved::record, moved::key)
        profileIds().forEach { profile -> moveWatched(profile, goneId, profile, keptId) }
        moveGuides(goneId, keptId)
        moveEngines(goneId, keptId)
    }

    fun moveProfile(goneId: String, keptId: String) {
        moveOverlay(goneId, { recordId, _ -> OverlayRecord.decode(recordId)?.profileId == goneId }, { it.ofProfile(keptId) }, { it })
        database.sourceQueries.selectAll().executeAsList().forEach { moveWatched(goneId, it.id, keptId, it.id) }
    }

    private fun profileIds() = database.profileQueries.selectAll().executeAsList().map { it.id }

    /** Writes the rows that [isMoved] tells, among those that mention [goneId], under the record and the key they are to have. A null record stays behind. */
    private fun moveOverlay(goneId: String, isMoved: (String, String) -> Boolean, recordOf: (OverlayRecord) -> OverlayRecord?, keyOf: (String) -> String) {
        val text = OverlayPath.encode(goneId)
        fun moved(recordId: String, key: String) = if (isMoved(recordId, key)) OverlayRecord.decode(recordId)?.let(recordOf)?.encode() else null

        val writes = fields.selectGivenMentioning(text).executeAsList().mapNotNull { row ->
            val to = moved(row.record_id, row.field_) ?: return@mapNotNull null
            val key = keyOf(row.field_)
            val held = fields.selectField(to, key).executeAsOneOrNull()?.toField()?.value
            if (held != null && held != OverlayValue.Cleared) return@mapNotNull null
            OverlayField(to, key, fields.selectField(row.record_id, row.field_).executeAsOne().toField().value, now)
        }
        rows.keepFields(writes, isOwn = true)
        val entries = sets.selectStandingMentioning(text).executeAsList().mapNotNull { row ->
            val to = moved(row.record_id, row.element) ?: return@mapNotNull null
            val element = keyOf(row.element)
            if (sets.selectByElement(to, element).executeAsList().any { it.removed_at == null }) null else OverlaySetEntry(to, element, now, removedAtMillis = null)
        }
        rows.keepEntries(entries, isOwn = true)
    }

    /** What profile [profileId] watched of source [sourceId] is what [toProfile] watched of [toSource] from then on. The rows left behind go with their owner. */
    private fun moveWatched(profileId: String, sourceId: String, toProfile: String, toSource: String) {
        val at = now.physicalMillis
        val history = database.historyQueries
        history.selectLatest(profileId, Long.MAX_VALUE).executeAsList().filter { it.source_id == sourceId }.forEach { row ->
            val held = history.selectRow(toProfile, toSource, row.channel_key).executeAsOneOrNull()
            outbox.noting(SharedRecord.History(toProfile, Channel(toSource, row.channel_key)), atMillis = at) {
                history.replace(toProfile, toSource, row.channel_key, maxOf(row.watched_at, held?.watched_at ?: 0), row.watched_ms + (held?.watched_ms ?: 0))
            }
        }
        val movies = database.movieResumeQueries
        movies.selectLatest(profileId, Long.MAX_VALUE).executeAsList().filter { it.source_id == sourceId }.forEach { row ->
            val held = movies.selectRow(toProfile, toSource, row.movie_key).executeAsOneOrNull()
            if (held != null && held.updated_at >= row.updated_at) return@forEach
            outbox.noting(SharedRecord.Resume(toProfile, ResumeTarget.Movie(toSource, row.movie_key)), atMillis = at) {
                movies.write(toProfile, toSource, row.movie_key, row.position_ms, row.duration_ms, row.updated_at)
            }
        }
        val reminders = database.reminderQueries
        val wanted = reminders.selectByProfile(toProfile).executeAsList().filter { it.source_id == toSource }.mapTo(HashSet()) { it.channel_key to it.start }
        reminders.selectByProfile(profileId).executeAsList().filter { it.source_id == sourceId && wanted.add(it.channel_key to it.start) }.forEach { row ->
            reminders.deleteOne(profileId, row.id)
            reminders.insert(row.id, toProfile, toSource, row.channel_key, row.start, row.stop, row.title, row.in_guide, row.created_at)
        }
    }

    /** The guides that the user linked. One that the source announced copies its account and goes with it: the one that stays announces its own. */
    private fun moveGuides(goneId: String, keptId: String) {
        val links = database.sourceEpgQueries
        val served = links.selectBySource(keptId).executeAsList().map { it.epg_source_id }.toSet()
        links.selectBySource(goneId).executeAsList().filter { it.origin == GuideOrigin.MANUAL && it.epg_source_id !in served }.forEach {
            // It may hold nothing of the channels that this source alone has.
            database.epgSourceQueries.expireNow(it.epg_source_id)
            links.replace(keptId, it.epg_source_id, GuideOrigin.MANUAL)
            outbox.noteLink(keptId, it.epg_source_id, now.physicalMillis)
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
    private class MovedSource(private val goneId: String, private val keptId: String) {
        /** Null for what describes the source itself, and for what the tables hold: [moveWatched] and [moveGuides] see to it. */
        fun record(record: OverlayRecord): OverlayRecord? = when (record) {
            is OverlayRecord.ChannelMeta -> OverlayRecord.ChannelMeta(moved(record.channel) as Channel)
            is OverlayRecord.GroupMeta -> OverlayRecord.GroupMeta(moved(record.group) as ProviderGroup)
            is OverlayRecord.Order -> record.copy(container = (record.container as? ProviderGroup)?.let { moved(it) as OrderContainer } ?: record.container)
            is SharedRecord.Resume -> (record.target as? ResumeTarget.Replay)?.let { record.copy(target = it.copy(channel = moved(it.channel) as Channel)) }
            is SharedRecord.Variant, is SharedRecord.Playlist -> record
            is SharedRecord -> null
            else -> record
        }

        fun key(key: String): String {
            // What someone said that an item did not become is an item of the same source.
            val prefix = if (key.startsWith(REFUSAL)) REFUSAL else ""
            return ListItem.decode(key.removePrefix(prefix))?.let { prefix + moved(it).encode() } ?: key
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
    // The movies are in their table. An erasure would take away what the other one watched.
    is SharedRecord.Resume -> if (target is ResumeTarget.Replay) copy(profileId = profileId) else null
    else -> null
}
