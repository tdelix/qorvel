package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.db.ChannelLimits
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.Reminder
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.dropGuide
import io.github.zimbrel.qorvel.core.db.dropLink
import io.github.zimbrel.qorvel.core.db.guideHostOf
import io.github.zimbrel.qorvel.core.db.isGone
import io.github.zimbrel.qorvel.core.db.listFileOf
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.AuthorClock
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EpisodesSeenContent
import io.github.zimbrel.qorvel.core.overlay.MoviesSeenContent
import io.github.zimbrel.qorvel.core.overlay.GUIDE_URL
import io.github.zimbrel.qorvel.core.overlay.GuideContent
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.LastEpisode
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySecrets
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.POSITION_MS
import io.github.zimbrel.qorvel.core.overlay.ProfileContent
import io.github.zimbrel.qorvel.core.overlay.ReminderContent
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SAID
import io.github.zimbrel.qorvel.core.overlay.SOURCE_ACCESS
import io.github.zimbrel.qorvel.core.overlay.STOP
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.SourceAccess
import io.github.zimbrel.qorvel.core.overlay.SourceContent
import io.github.zimbrel.qorvel.core.overlay.WATCHED_AT
import io.github.zimbrel.qorvel.core.overlay.WatchedChannel
import io.github.zimbrel.qorvel.core.overlay.content
import io.github.zimbrel.qorvel.core.overlay.insert
import io.github.zimbrel.qorvel.core.overlay.isLongOver
import io.github.zimbrel.qorvel.core.overlay.recordOf
import io.github.zimbrel.qorvel.core.overlay.reminderOf
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.overlay.hasTable
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.keepAnAdult
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import io.github.zimbrel.qorvel.core.refresh.isGuideAddress
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.sources.SecretField
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/**
 * Merges what other devices, or a backup, say with what this device holds: of each field the latest write stays, wherever it was made. The rows of the
 * overlay take it with its clock value, then the tables of the sources, the guides, the profiles and what these watched. All of it in one transaction, or
 * nothing. What was changed here and is still to be told goes on waiting, unless something later came.
 *
 * The address of a source and what opens it are one field, which wins or loses whole. One with a part missing, or that this version cannot read, is kept
 * as it came but opens nothing: the source keeps the whole it had, or is not there until a whole one comes. One that never had any is there once its list
 * came as a file, in whatever order the two are told.
 *
 * @param onStopped told of where something was stopped, as it is written.
 * @param isListPerSource whether there is a page for a parent to answer about a source on: none is brought back before, a child would never see it again.
 * @param onTold told of where another device stopped something, whether it is written or a later change of this one stays; null once that device ended it.
 */
class RecordReceiver(
    private val database: QorvelDatabase,
    private val secrets: CipherSecretVault,
    private val registry: SourceRegistry,
    private val sources: SourceStore,
    private val profiles: ProfileStore,
    private val matcher: EpgMatchStore,
    private val clock: HybridLogicalClock,
    private val guard: AuthorClockGuard,
    private val ioContext: CoroutineContext,
    private val settings: SettingRegistry = SettingRegistry.ALL,
    private val longestGuideAddress: Int = ChannelLimits.MAX_ADDRESS_LENGTH,
    private val onStopped: (record: SharedRecord.Resume, stoppedAt: Long) -> Unit = { _, _ -> },
    private val onTold: (record: SharedRecord.Resume, stop: ResumePoint?) -> Unit = { _, _ -> },
    private val isListPerSource: Boolean = IS_LIST_PER_SOURCE,
) {
    private val outbox = database.outboxQueries
    private val fields = database.overlayFieldQueries
    private val sets = database.overlaySetQueries
    private val guides = database.epgSourceQueries
    private val links = database.sourceEpgQueries
    private val tables = SharedTables(database)
    private val rows = OverlayRows(database)
    private val clocks = ChangeClocks(database)
    private val unshared = UnsharedClocks(database)
    private val overlaySecrets = OverlaySecrets(database, secrets, ioContext)

    /**
     * Merges [records], in any order and however often. False, and nothing written, when the clock of this device is wrong.
     *
     * [isWhole] tells that nothing is left to read: an adult's profile may otherwise be on its way, and none is added for lack of one, unless there is no profile at
     * all. Not even then when more of the same is to follow at once, this not being the [isLast] part of it.
     * Nobody is told of it again, but with [isToBeTold]: what it changed here then waits to be told, with the clock values it has. [first] writes in the
     * same transaction, before the merge and more than once: only its last run counts. [alongside] writes there after it.
     * With [bringsBack], they are what a backup holds, that someone asked for: a source of theirs that was deleted since comes back ([BroughtBack]).
     *
     * @throws RefusedBytesException if they describe what no device can hold; any error of the database. Nothing is written either.
     */
    internal suspend fun receive(
        records: ReceivedRecords,
        isToBeTold: Boolean = false,
        isWhole: Boolean = true,
        isLast: Boolean = true,
        first: (() -> Unit)? = null,
        bringsBack: Boolean = false,
        alongside: () -> Unit = {},
    ): Boolean = withContext(NonCancellable) {
        val latest = records.latest
        if (latest == null && first == null) {
            withContext(ioContext) { database.transaction { alongside() } }
            return@withContext true
        }
        // With no bound, as every merge: otherwise the next change made here would lose to it in silence. A time that is known to be wrong stays out of it.
        val isTimeWrong = guard.check() is AuthorClock.Wrong
        suspend fun next(after: Hlc? = null) = (if (isTimeWrong) clock.follow(after) else if (after != null) clock.receive(after) else clock.now()) as? HlcResult.Issued
        val erasedAt = next(latest)?.hlc ?: return@withContext false
        val now = next()?.hlc ?: return@withContext false
        val toMatch = registry.alone {
            // No source is deleted until this is done.
            val all = if (bringsBack && isListPerSource) broughtBack(records, now) else records
            val writes = all.fields.filter { settings.isPublishable(it.recordId, it.field) }.latestOfEach().withoutPastReminders()
            var done: Set<String>? = null
            while (done == null) done = attempt(writes, all.entries, erasedAt, now, isToBeTold, isWhole, isLast, first ?: {}, alongside)
            done
        }
        // The merge is done, whatever becomes of this: they are matched when their guide is next read.
        runCatching { toMatch.forEach { matcher.rematch(it) } }
        true
    }

    private suspend fun broughtBack(backup: ReceivedRecords, now: Hlc): ReceivedRecords = withContext(ioContext) {
        database.transactionWithResult {
            val merged = (fields.selectAll().executeAsList().map { it.toField() } + backup.fields).filter { it.value == SAID }.mapNotNull { said ->
                val staying = (OverlayRecord.decode(said.recordId) as? SharedRecord.SourceTwins)?.sourceId
                SharedRecord.mergedOf(said.field)?.let { id -> staying?.let { id to it } }
            }.groupBy({ it.first }, { it.second })
            val children = database.profileQueries.selectAll().executeAsList().filter { it.is_child }.mapTo(HashSet()) { it.id }
            BroughtBack(backup, deletedBy(OverlayRecord.DeletedSources), { merged[it].orEmpty() }, children, ::newRecordId).records(now)
        }
    }

    /** Those long over are not to come back from a journal read from its beginning, nor from a file. */
    private fun List<OverlayField>.withoutPastReminders(): List<OverlayField> {
        val now = guard.earliest()
        val past = filter { write ->
            write.field == STOP && OverlayRecord.decode(write.recordId) is SharedRecord.Reminder && (write.value as? OverlayValue.Integer)?.let { isLongOver(it.value, now) } == true
        }.mapTo(HashSet()) { it.recordId }
        return if (past.isEmpty()) this else filterNot { it.recordId in past }
    }

    /** The sources to match again to their guides, null when what is held changed meanwhile: nothing is written then. */
    private suspend fun attempt(
        writes: List<OverlayField>,
        entries: List<OverlaySetEntry>,
        erasedAt: Hlc,
        now: Hlc,
        isToBeTold: Boolean,
        isWhole: Boolean,
        isLast: Boolean,
        first: () -> Unit,
        alongside: () -> Unit,
    ): Set<String>? {
        // Encrypting cannot be done in a transaction.
        val sealed = overlaySecrets.sealReceived(writes)
        val clear = writes.associateBy { it.recordId to it.field }
        val opening: Opening = withContext(ioContext) {
            database.transactionWithResult {
                first()
                rollback(openingWon(sealed, clear, entries, now))
            }
        }
        val addresses = opening.addresses.mapNotNull { (guideId, cipher) -> secrets.decryptOrNull(cipher.cipher)?.let { guideId to KeptAddress(it, cipher) } }.toMap()
        val accesses = opening.won.mapNotNull { (sourceId, won) -> accessOf(won, clear[SharedRecord.Source(sourceId).encode() to SOURCE_ACCESS])?.let { sourceId to it } }.toMap()
        val changed = (opening.deleted.associateWith { emptyMap<String, String>() } + accesses.mapValues { it.value.secrets }).filter { (sourceId, next) ->
            next != SecretField.entries.mapNotNull { field -> secrets.get(field.keyOf(sourceId))?.let { field.fieldName to it } }.toMap()
        }
        var toMatch: Set<String>? = null
        secrets.replacing(changed) { ciphers ->
            database.transactionWithResult {
                first()
                if (openingWon(sealed, clear, entries, now) != opening) rollback(false)
                writes.map { it.hlc }.plus(entries.map { it.latestClock() }).maxOrNull()?.let(unshared::noteShared)
                toMatch = Merge(sealed, clear, entries, accesses, addresses, ciphers, erasedAt, now, isToBeTold, isWhole, isLast).run()
                alongside()
                true
            }
        }
        return toMatch
    }

    /**
     * What is to open each source from now on, as its row holds it, by source and with the type of those there are; those of this device that are deleted;
     * the address of each guide that is not there yet, when a former merge kept it.
     */
    private data class Opening(val won: Map<String, WonAccess>, val deleted: Set<String>, val addresses: Map<String, OverlayValue.Sealed>)

    /** The address of a guide, in clear and as its row holds it. */
    private class KeptAddress(val text: String, val value: OverlayValue.Sealed)

    /** [write] is of this very merge when [isNew], and was otherwise kept by a former one, before there was a source to write. */
    private data class WonAccess(val value: OverlayValue, val type: SourceType?, val isNew: Boolean)

    private fun openingWon(writes: List<OverlayField>, clear: Map<Pair<String, String>, OverlayField>, entries: List<OverlaySetEntry>, now: Hlc): Opening {
        val deleted = entries.filter { it.recordId == OverlayRecord.DeletedSources.encode() }.mapNotNull { OverlayRecord.DeletedSources.idOf(it.element) }
        val gone = deleted + deletedBy(OverlayRecord.DeletedSources)
        val won = writes.mapNotNull { write -> (OverlayRecord.decode(write.recordId) as? SharedRecord.Source)?.let { it to write } }
            .filter { (source, write) -> source.sourceId !in gone && wins(source, write, now) }.groupBy({ it.first }, { it.second })
        val opening = won.mapNotNull { (source, fields) ->
            val row = sources.get(source.sourceId)
            val access = fields.firstOrNull { it.field == SOURCE_ACCESS }
            // Nothing opens a source that is not going to be there.
            val isThere = row != null || SourceContent.of(told(source.encode()) + fields.associate { it.field to clear.getValue(it.recordId to it.field) }) != null
            val value = access ?: if (row == null) stored(source.encode(), SOURCE_ACCESS) else null
            if (isThere && value != null) source.sourceId to WonAccess(value.value, row?.type, isNew = access != null) else null
        }
        val addresses = writes.mapNotNullTo(LinkedHashSet()) { OverlayRecord.decode(it.recordId) as? SharedRecord.Guide }.filter { guides.selectById(it.guideId).executeAsOneOrNull() == null }
            .mapNotNull { guide -> (stored(guide.encode(), GUIDE_URL)?.value as? OverlayValue.Sealed)?.let { guide.guideId to it } }
        return Opening(opening.toMap(), deleted.filterTo(HashSet()) { sources.get(it) != null }, addresses.toMap())
    }

    /** What [won] says, null when it cannot be read whole or is of another type than the source; [write] is what this merge brings, in clear. */
    private suspend fun accessOf(won: WonAccess, write: OverlayField?): SourceAccess? {
        val text = if (won.isNew) (write?.value as? OverlayValue.Text)?.value else (won.value as? OverlayValue.Sealed)?.let { secrets.decryptOrNull(it.cipher) }
        return text?.let(SourceAccess::decode)?.takeIf { won.type == null || it.type == won.type }
    }

    private fun told(recordId: String): Map<String, OverlayField> = fields.selectByRecord(recordId).executeAsList().associate { it.field_ to it.toField() }

    private fun deletedBy(record: OverlayRecord.Deletions): Set<String> = sets.selectElements(record.encode()).executeAsList().mapNotNull(record::idOf).toSet()

    private fun stored(recordId: String, field: String): OverlayField? = fields.selectField(recordId, field).executeAsOneOrNull()?.toField()

    /** The clock value of what this device holds of the [field] of [record], a row of the tables; null when it never held any. */
    private fun clockOf(record: OverlayRecord, field: String, now: Hlc): Hlc? {
        val recordId = record.encode()
        val stored = stored(recordId, field)
        return clocks.undated(recordId, field)?.let { clocks.valueOf(record, it, clocks.floorOf(record, stored), now) } ?: stored?.hlc
    }

    /** Whether [write], of a [record] of the tables, takes the place of what this device holds. */
    private fun wins(record: OverlayRecord, write: OverlayField, now: Hlc): Boolean {
        val held = clockOf(record, write.field, now) ?: return true
        if (write.hlc != held) return write.hlc > held
        val stored = stored(write.recordId, write.field) ?: return false
        // Of two texts with one clock value, OverlaySecrets kept the encrypted one only if it wins.
        return if (write.value is OverlayValue.Sealed) write.value != stored.value else stored.mergedWith(write) != stored
    }

    /**
     * One merge, in its transaction. [received] are encrypted where they have to be, [receivedInClear] are the same in clear; [accesses] are those the sources take,
     * [addresses] those kept for guides that are not there yet and
     * [ciphers] the rows of the secrets that change with them. What waits here takes [now] when its own date does not do, but an erasure of the history takes [lateErasure], just before.
     */
    private inner class Merge(
        private val received: List<OverlayField>,
        private val receivedInClear: Map<Pair<String, String>, OverlayField>,
        private val entries: List<OverlaySetEntry>,
        private val accesses: Map<String, SourceAccess>,
        private val addresses: Map<String, KeptAddress>,
        private val ciphers: Map<String, ByteArray?>,
        private val lateErasure: Hlc,
        private val now: Hlc,
        private val isToBeTold: Boolean,
        private val isWhole: Boolean,
        private val isLast: Boolean,
    ) {
        private val toMatch = linkedSetOf<String>()
        private val newGuides = mutableListOf<String>()
        private val devices = DeviceSettingStore(database, Clock.System)
        private val goneSources = goneAfter(OverlayRecord.DeletedSources)
        private val goneProfiles = goneAfter(OverlayRecord.DeletedProfiles)

        /**
         * Where went the merged sources and profiles that something received is still of: a backup made before, or a device that did not know. It follows them there,
         * on every device that reads it, whether its author comes back or not.
         */
        private val followedSources = stayingOnes(named(OverlayRecord.DeletedSources, goneSources), goneSources, ::sourceOf)
        private val followedProfiles = stayingOnes(named(OverlayRecord.DeletedProfiles, goneProfiles), goneProfiles, ::profileOf)
        private val followed = followedSources.keys + followedProfiles.keys

        /** Where the sources and the profiles of this device that others merged go, each before it is deleted; those that are gone too, for what came of them. */
        private val sourcesAfter = followedSources + stayingOnes(goneSources.filter { sources.get(it) != null }, goneSources, ::sourceOf)
        private val profilesAfter = followedProfiles + stayingOnes(goneProfiles.filter(::isProfile), goneProfiles, ::profileOf)
        private val recent = if (sourcesAfter.isEmpty() && profilesAfter.isEmpty()) null else RecentOnes(database, devices)

        /**
         * What was watched goes by itself; the rows of the overlay do with [StayingOnes]. It is told again: whoever merged it gave it a clock value of its own, and
         * may have read it before.
         */
        private val watchedFollowed = if (followed.isEmpty()) emptyMap() else watchedFollowed()
        private val writes = if (followed.isEmpty()) received else (received.filterNot { isOfFollowed(OverlayRecord.decode(it.recordId)) } + watchedFollowed.values).latestOfEach()
        private val clear = receivedInClear + writes.filter { it.recordId to it.field in watchedFollowed }.associateBy { it.recordId to it.field }

        fun run(): Set<String> {
            dateWatched()
            dateUnlinked()
            val formerOwners = owners()
            val formerEntries = entries.distinct().associateWith(::rowOf)
            val (ofTables, others) = writes.map { OverlayRecord.decode(it.recordId) to it }.partition { (record, _) -> tables.holds(record) }
            val (deletions, additions) = entries.partition { it.recordId in DELETIONS }
            val deletedNow = deletions.filter { it.recordId == OverlayRecord.DeletedSources.encode() }.mapNotNullTo(HashSet()) { OverlayRecord.DeletedSources.idOf(it.element) } - deletedBy(OverlayRecord.DeletedSources)
            val former = others.map { (_, write) -> write to stored(write.recordId, write.field) }
            val formerFiles = others.mapNotNull { (record, _) -> (record as? SharedRecord.SourceFile)?.sourceId }.distinct().associateWith(database::listFileOf)
            rows.keepFields(former.map { it.first }, isOwn = false, passing = followed)
            former.filter { (write, before) -> stored(write.recordId, write.field) != before }.forEach { (write, _) -> takePlaceOfWaiting(write) }
            rows.keepEntries(additions, isOwn = false, passing = followed)
            val standing = ofTables.map { (record, write) -> record!! to write }.filter { (_, write) ->
                OverlayRecord.DeletedSources.namedIn(write.recordId, write.field).none { it in goneSources } &&
                    OverlayRecord.DeletedProfiles.namedIn(write.recordId, write.field).none { it in goneProfiles }
            }
            // What a profile forgot first: no write of before counts.
            val (erasures, rest) = standing.partition { (record, _) -> record is SharedRecord.HistoryErasure }
            keep(erasures).keys.forEach { erase((it as SharedRecord.HistoryErasure).profileId) }
            val won = keep(rest)
            tellStops(rest)
            // Each after what it refers to.
            val (ofOwners, ofOthers) = won.entries.partition { (record, _) -> record is SharedRecord.Source || record is SharedRecord.Profile }
            ofOwners.forEach { (record, fields) -> write(record, fields) }
            formerFiles.forEach { (sourceId, before) -> takeFile(sourceId, before) }
            val stays = StayingOnes()
            stays.standIn()
            ofOthers.sortedBy { (record, _) -> if (record is SharedRecord.Guide) 0 else 1 }.forEach { (record, fields) -> write(record, fields) }
            val newOwners = owners() - formerOwners
            writeWatchedOf(newOwners, except = won.keys)
            // Before anything is deleted: a guide goes with the source that announced it, unless it serves another one.
            link(newOwners.filterIsInstance<SharedRecord.Source>())
            // Once all that came is written: what stays may have come just now, and only what the others did not know of is to be told.
            stays.giveWhatWasMerged()
            rows.keepEntries(deletions, isOwn = false)
            // One that never came may have been given something.
            goneSources.filter { sources.get(it) != null || it in deletedNow || it in followed }.forEach(sources::deleteReceived)
            profiles.deleteReceived(goneProfiles.filter { isProfile(it) || it in followed })
            if (isToBeTold) formerEntries.filter { (entry, before) -> rowOf(entry) != before }.keys.forEach(::tell)
            // Two devices may have deleted each the adult that the other kept. The app never goes without any profile at all.
            if (isLast && (isWhole || database.profileQueries.selectAll().executeAsList().isEmpty())) database.keepAnAdult(now.physicalMillis)
            return toMatch
        }

        /** The file of a source may have come after the rest of it, or be another one than [before]. */
        private fun takeFile(sourceId: String, before: String?) {
            val file = database.listFileOf(sourceId)
            if (file == null || file == before || sourceId in goneSources) return
            if (sources.get(sourceId) == null) write(SharedRecord.Source(sourceId), emptyMap()) else sources.receiveFile(sourceId)
        }

        private fun goneAfter(record: OverlayRecord.Deletions): Set<String> =
            deletedBy(record) + entries.filter { it.recordId == record.encode() }.mapNotNull { record.idOf(it.element) }

        /** Those of [gone] that something received is of. What tells what was merged into one is kept here already, once read: it is nothing more to give. */
        private fun named(record: OverlayRecord.Deletions, gone: Set<String>): List<String> = if (gone.isEmpty()) emptyList() else {
            (received.filterNot { SharedRecord.mergedOf(it.field) != null && stored(it.recordId, it.field) == it }.map { it.recordId to it.field } + entries.filter { it.recordId !in DELETIONS }.map { it.recordId to it.element })
                .flatMapTo(LinkedHashSet()) { (recordId, key) -> record.namedIn(recordId, key) }.filter { it in gone }
        }

        /** Whether [record] is of what someone watched, in a profile or of a source that is followed. */
        private fun isOfFollowed(record: OverlayRecord?): Boolean = when (record) {
            is SharedRecord.History, is SharedRecord.SeriesWatched, is SharedRecord.EpisodesSeen, is SharedRecord.MoviesSeen, is SharedRecord.Reminder -> isNamingFollowed(record)
            is SharedRecord.Resume -> record.target.hasTable && isNamingFollowed(record)
            else -> false
        }

        private fun isNamingFollowed(record: SharedRecord) = record.profileId in followed || record.sourceId in followed

        /** What was watched, where it is from now on. */
        private fun watchedFollowed(): Map<Pair<String, String>, OverlayField> {
            // What a profile forgot before it went is not given.
            val erasures = received.mapNotNull { write -> (OverlayRecord.decode(write.recordId) as? SharedRecord.HistoryErasure)?.let { it.profileId to write.hlc } }
                .filter { (profileId, _) -> profileId in followed }
            val reminderPlaces = reminderPlaces()
            return received.mapNotNull { write ->
                val record = OverlayRecord.decode(write.recordId).takeIf(::isOfFollowed) as? SharedRecord ?: return@mapNotNull null
                if (record is SharedRecord.History && erasures.any { (profileId, at) -> profileId == record.profileId && write.hlc <= at }) return@mapNotNull null
                (if (record is SharedRecord.Reminder) reminderPlaces[record] else record.placedIn(::profileAfter, ::sourceAfter))?.let { write.copy(recordId = it.encode()) }
            }.latestOfEach().associateBy { it.recordId to it.field }
        }

        /**
         * What the reminders that are followed are called from now on: the source is in what their name is made from. Of one that was taken off, only the programme that
         * is still wanted here tells which one it was; without any there is nothing to take off.
         */
        private fun reminderPlaces(): Map<SharedRecord.Reminder, SharedRecord.Reminder> = buildMap {
            val told = received.groupBy { OverlayRecord.decode(it.recordId) as? SharedRecord.Reminder }
            // Those of this very merge are not in the table yet.
            fun wanted(profileId: String, sourceId: String): List<ReminderContent> =
                database.reminderQueries.selectByProfile(profileId).executeAsList().filter { it.source_id == sourceId }.map { it.content() } +
                    told.filterKeys { it?.profileId == profileId && it.sourceId == sourceId }.values.mapNotNull { writes -> ReminderContent.of(writes.associateBy { it.field }) }
            told.forEach { (record, writes) ->
                if (record == null || !isOfFollowed(record)) return@forEach
                val profileId = profileAfter(record.profileId)
                val sourceId = sourceAfter(record.sourceId)
                val place = if (sourceId == record.sourceId) record.copy(profileId = profileId) else {
                    ReminderContent.of(writes.associateBy { it.field })?.recordOf(profileId, sourceId)
                        ?: wanted(profileId, sourceId).firstOrNull { it.recordOf(record.profileId, record.sourceId) == record }?.recordOf(profileId, sourceId)
                }
                if (place != null) put(record, place)
            }
        }

        private fun sourceAfter(id: String) = followedSources[id] ?: id

        private fun profileAfter(id: String) = followedProfiles[id] ?: id

        private fun isProfile(id: String) = database.profileQueries.selectIsChild(id).executeAsOneOrNull() != null

        /** Gives what is of [sourcesAfter] and of [profilesAfter]. */
        private inner class StayingOnes {
            private val moves = TwinRows(database, devices, now.physicalMillis, guard.earliest(), isReceived = true, passing = followed, stayingProfiles = profilesAfter)

            /**
             * A profile that is told of further on than the merge is as the one that goes until then: a child does not come upon an adult's, nor the app upon none.
             * Nobody is told of it.
             */
            fun standIn() = profilesAfter.filterValues { !isProfile(it) }.forEach { (gone, staying) ->
                val held = tables.fields(SharedRecord.Profile(gone)).orEmpty()
                ProfileContent.of(held.mapValues { (field, value) -> OverlayField(gone, field, value, now) })?.let { profiles.receive(staying, it) }
            }

            fun giveWhatWasMerged() {
                sourcesAfter.forEach { (gone, staying) -> moves.moveSource(gone, staying) }
                profilesAfter.forEach { (gone, staying) -> moves.moveProfile(gone, staying) }
                recent?.follow(sourcesAfter, profilesAfter)
                profilesAfter.forEach { (gone, staying) -> profiles.giveWay(gone, staying) }
            }
        }

        private fun sourceOf(record: OverlayRecord?): String? = (record as? SharedRecord.SourceTwins)?.sourceId

        private fun profileOf(record: OverlayRecord?): String? = (record as? SharedRecord.ProfileTwins)?.profileId

        /** Where each of [leaving] went in the end, those only that were merged into one that is not [gone]. [idOf] tells which one a record is of. */
        private fun stayingOnes(leaving: List<String>, gone: Set<String>, idOf: (OverlayRecord?) -> String?): Map<String, String> {
            if (leaving.isEmpty()) return emptyMap()
            // Those just received count even when that one is gone, and left no row.
            val merged = (fields.selectAll().executeAsList().map { it.toField() } + received).filter { it.value == SAID }
                .mapNotNull { said -> SharedRecord.mergedOf(said.field)?.let { id -> idOf(OverlayRecord.decode(said.recordId))?.let { id to it } } }
                .groupBy({ it.first }, { it.second })
            return leaving.mapNotNull { id -> stayingFor(id, merged, gone)?.let { id to it } }.toMap()
        }

        private fun stayingFor(id: String, merged: Map<String, List<String>>, gone: Set<String>): String? = stayingFor(id, gone) { merged[it].orEmpty() }

        /** Those of [writes] that win are kept with their clock value, in the place of a change that waits. Returned in clear, by record. */
        private fun keep(writes: List<Pair<OverlayRecord, OverlayField>>): Map<OverlayRecord, Map<String, Won>> {
            val won = writes.filter { (record, write) -> !isErased(record, write.hlc) && wins(record, write, now) }
            return won.map { (record, write) ->
                val isNew = clocks.undated(write.recordId, write.field) != null || stored(write.recordId, write.field)?.value != write.value
                record to Won(clear.getValue(write.recordId to write.field), write.value, isNew)
            }.also { _ ->
                rows.keepFields(won.map { it.second }, isOwn = false)
                won.forEach { (_, write) -> takePlaceOfWaiting(write) }
            }.groupBy({ it.first }, { it.second }).mapValues { (_, fields) -> fields.associateBy { it.field.field } }
        }

        private fun tellStops(writes: List<Pair<OverlayRecord, OverlayField>>) = writes.groupBy({ it.first }, { it.second }).forEach { (record, told) ->
            if (record !is SharedRecord.Resume) return@forEach
            val fields = told.associateBy { it.field }
            // One that tells neither is of a later version.
            val position = fields[POSITION_MS]?.takeIf { it.hlc.deviceId != now.deviceId } ?: return@forEach
            val stop = ResumePoint.of(fields)
            if (stop != null || position.value == OverlayValue.Cleared) onTold(record, stop)
        }

        /** The change that [write] took the place of has nothing to tell any more, but that [write] itself is to be told. */
        private fun takePlaceOfWaiting(write: OverlayField) {
            if (isToBeTold || write.recordId to write.field in watchedFollowed) {
                outbox.noteDated(write.recordId, write.field, false)
            } else {
                val waiting = outbox.selectWaitingItem(write.recordId, false, write.field, ::Waiting).executeAsOneOrNull() ?: return
                // That something was merged is told before its deletion all the same, which waits as well: a device may read that one without the other.
                if (SharedRecord.mergedOf(write.field) != null) outbox.markDated(listOf(waiting.id)) else outbox.deleteAmong(listOf(waiting.id))
            }
        }

        /** The row of [entry], null without any. */
        private fun rowOf(entry: OverlaySetEntry) = sets.selectEntry(entry.recordId, entry.element, entry.tag.encode()).executeAsOneOrNull()

        /** A link made here and not told yet has no addition of its own: it goes on waiting as it was, if none came to stand for it. */
        private fun tell(entry: OverlaySetEntry) {
            val isStanding = sets.selectByElement(entry.recordId, entry.element).executeAsList().any { it.removed_at == null }
            if (isStanding || clocks.undated(entry.recordId, entry.element, isElement = true) == null) outbox.noteDated(entry.recordId, entry.element, true)
        }

        /**
         * Gives what was watched and forgotten here its clock values before anything else comes in: an erasure and what it erases are told by them alone, and
         * neither is to come after what others did later.
         */
        private fun dateWatched() {
            val waiting = outbox.selectUndated(0, Long.MAX_VALUE, ::Waiting).executeAsList().groupBy { OverlayRecord.decode(it.recordId) }
            waiting.filterKeys { it is SharedRecord.HistoryErasure }.forEach { (record, changes) ->
                val dated = changes.mapNotNull { dated(record!!, it, lateErasure) }
                database.historyTold((record as SharedRecord.HistoryErasure).profileId).forEach { fields.deleteField(it.recordId, it.field) }
                rows.keepFields(dated, isOwn = false)
                outbox.markDated(changes.map { it.id })
            }
            waiting.filterKeys { it is SharedRecord.History }.forEach { (record, changes) ->
                rows.keepFields(changes.mapNotNull { dated(record!!, it, now) }, isOwn = false)
                outbox.markDated(changes.map { it.id })
            }
        }

        private fun dated(record: OverlayRecord, waiting: Waiting, now: Hlc): OverlayField? {
            val held = tables.fields(record)
            val value = (if (held == null && waiting.item == tables.removalField(record)) OverlayValue.Cleared else held?.get(waiting.item)) ?: return null
            return OverlayField(waiting.recordId, waiting.item, value, clocks.valueOf(record, waiting, clocks.floorOf(record, stored(waiting.recordId, waiting.item)), now))
        }

        /** The sources and the profiles there are, which what was watched refers to. */
        private fun owners(): Set<OverlayRecord> =
            sources.all().map { SharedRecord.Source(it.id) }.toSet() + database.profileQueries.selectAll().executeAsList().map { SharedRecord.Profile(it.id) }

        /** What was watched may have come before the source or the profile it is about. */
        private fun writeWatchedOf(newOwners: Set<OverlayRecord>, except: Set<OverlayRecord>) {
            if (newOwners.isEmpty()) return
            val watched = fields.selectAll().executeAsList().mapNotNullTo(LinkedHashSet()) { OverlayRecord.decode(it.record_id) }.filter { tables.holds(it) } - except
            watched.forEach { record ->
                val profileId = record.profileId ?: return@forEach
                val sourceId = (record as? SharedRecord)?.sourceId ?: return@forEach
                if (SharedRecord.Profile(profileId) in newOwners || SharedRecord.Source(sourceId) in newOwners) write(record, emptyMap())
            }
        }

        private fun isErased(record: OverlayRecord, at: Hlc): Boolean {
            val erasure = SharedRecord.HistoryErasure((record as? SharedRecord.History)?.profileId ?: return false)
            return WatchedChannel.erasure().keys.any { field -> clockOf(erasure, field, now)?.let { at <= it } == true }
        }

        /** Forgets what [profileId] watched until its last erasure, just kept. None may be there: a later version may tell something else in that record. */
        private fun erase(profileId: String) {
            val erasedAt = clocks.erasureOf(profileId) ?: return
            val history = database.historyQueries
            history.selectLatest(profileId, Long.MAX_VALUE).executeAsList().map { SharedRecord.History(profileId, Channel(it.source_id, it.channel_key)) }
                .filter { record -> clockOf(record, WATCHED_AT, now)?.let { isErased(record, it) } ?: true }
                .forEach { record ->
                    history.deleteOne(profileId, record.channel.sourceId, record.channel.key)
                    outbox.deleteAmong(outbox.selectWaitingOf(record.encode(), ::Waiting).executeAsList().map { it.id })
                }
            database.historyTold(profileId).filter { it.hlc <= erasedAt }.forEach { fields.deleteField(it.recordId, it.field) }
        }

        /** Writes in its table what [record] is now, some [won] fields of it having changed. */
        private fun write(record: OverlayRecord, won: Map<String, Won>) {
            val content = contentOf(record, won)
            when (record) {
                is SharedRecord.Source -> SourceContent.of(content)?.let { source ->
                    val id = record.sourceId
                    val isFile = content[SOURCE_ACCESS]?.value.let { it == null || it == OverlayValue.Cleared } && database.listFileOf(id) != null
                    fit { sources.receive(id, source.copy(access = accesses[id]), if (id in ciphers) SourceStore.ReceivedSecret(ciphers[id]) else null, isFile) }
                }
                is SharedRecord.Profile -> ProfileContent.of(content)?.let { profile ->
                    fit { profile.pin?.run { require(HEXADECIMAL.matches(hash) && HEXADECIMAL.matches(salt)) { "not the digest of a PIN" } } }
                    profiles.receive(record.id, profile)
                }
                is SharedRecord.Guide -> writeGuide(record.guideId, GuideContent.of(content), won[GUIDE_URL])
                is SharedRecord.History -> writeHistory(record, WatchedChannel.of(content))
                is SharedRecord.Resume -> ResumePoint.of(content).let {
                    writeResume(record.profileId, record.target, it)
                    if (it != null) onStopped(record, it.stoppedAt)
                }
                is SharedRecord.SeriesWatched -> writeLast(record, LastEpisode.of(content))
                is SharedRecord.Reminder -> writeReminder(record, ReminderContent.of(content))
                is SharedRecord.EpisodesSeen -> writeSeen(record, if (won.isEmpty()) content else content.filterKeys { it in won })
                is SharedRecord.MoviesSeen -> writeSeen(record, if (won.isEmpty()) content else content.filterKeys { it in won })
                else -> Unit
            }
        }

        /** The fields of [record] as they are now: those told once, those its row holds, then those that [won]. */
        private fun contentOf(record: OverlayRecord, won: Map<String, Won>): Map<String, OverlayField> {
            val recordId = record.encode()
            val told = told(recordId)
            // Without a row, that it was deleted here may still wait to be told.
            val held = tables.fields(record) ?: listOfNotNull(tables.removalField(record)?.takeIf { clocks.undated(recordId, it) != null }).associateWith { OverlayValue.Cleared }
            return told + held.mapValues { (field, value) -> OverlayField(recordId, field, value, told[field]?.hlc ?: now) } + won.mapValues { it.value.field }
        }

        private fun writeGuide(id: String, content: GuideContent?, url: Won?) {
            // Even before the rest of the guide came: once kept, nothing would tell that it is to be read again.
            (url?.field?.value as? OverlayValue.Text)?.let { checkGuideAddress(it.value) }
            val former = guides.selectById(id).executeAsOneOrNull()
            if (content == null) {
                if (former != null) toMatch += database.dropGuide(id)
                return
            }
            val interval = content.refreshIntervalMs.coerceAtLeast(RefreshPlan.MIN_INTERVAL.inWholeMilliseconds)
            val offset = content.offsetMinutes.toLong()
            // It may have come before the rest, and is then encrypted in what was told.
            val kept = if (former == null && url == null) addresses[id] else null
            val address = (kept?.text ?: content.url)?.let { text ->
                checkGuideAddress(text)
                guideHostOf(text)
            }
            val cipher = ((url?.value ?: kept?.value) as? OverlayValue.Sealed)?.cipher
            if (former == null) {
                // Without an address there is nothing to keep: whoever wrote it could not read it.
                if (cipher == null) return
                guides.insert(id, address, cipher, offset, interval, content.createdAt, now.physicalMillis, content.announcedBy)
                newGuides += id
            } else {
                if (former.offset_minutes != offset) guides.expire(id)
                guides.updateSettings(offset, interval, now.physicalMillis, id)
                if (cipher != null && url?.isNew == true) guides.replaceAddress(address, cipher, content.announcedBy, id) else guides.updateAnnouncedBy(content.announcedBy, id)
            }
        }

        private fun checkGuideAddress(address: String) = fit { require(address.length <= longestGuideAddress && isGuideAddress(address)) { "not the address of a guide" } }

        private fun writeHistory(record: SharedRecord.History, content: WatchedChannel?) {
            val (sourceId, key) = record.channel
            if (content == null) {
                database.historyQueries.deleteOne(record.profileId, sourceId, key)
            } else if (!database.isGone(record.profileId, sourceId)) {
                database.historyQueries.replace(record.profileId, sourceId, key, content.watchedAt, content.watchedMs)
            }
        }

        private fun writeResume(profileId: String, target: ResumeTarget, content: ResumePoint?) {
            val movies = database.movieResumeQueries
            val episodes = database.episodeResumeQueries
            if (content != null && target.sourceId?.let { database.isGone(profileId, it) } != false) return
            when (target) {
                is ResumeTarget.Movie ->
                    if (content == null) movies.deleteOne(profileId, target.sourceId, target.key)
                    else movies.write(profileId, target.sourceId, target.key, content.positionMs, content.durationMs, content.stoppedAt)
                is ResumeTarget.Episode ->
                    if (content == null) episodes.deleteOne(profileId, target.sourceId, target.series, target.key)
                    else episodes.write(profileId, target.sourceId, target.series, target.key, content.positionMs, content.durationMs, content.stoppedAt)
                is ResumeTarget.Replay, is ResumeTarget.Recording -> Unit
            }
        }

        private fun writeLast(record: SharedRecord.SeriesWatched, content: LastEpisode?) {
            val watched = database.seriesWatchedQueries
            if (content == null) {
                watched.deleteOne(record.profileId, record.sourceId, record.series)
            } else if (!database.isGone(record.profileId, record.sourceId)) {
                watched.write(record.profileId, record.sourceId, record.series, content.episode, content.watchedAt)
            }
        }

        /** It keeps the identifier it has here. */
        private fun writeReminder(record: SharedRecord.Reminder, content: ReminderContent?) {
            val former = database.reminderOf(record)
            if (former != null) database.reminderQueries.deleteOne(former.profile_id, former.id)
            if (content == null || database.isGone(record.profileId, record.sourceId) || isLongOver(content.stop, guard.earliest())) return
            // Under another name than its own, it would be written again with each change.
            if (content.recordOf(record.profileId, record.sourceId) != record) return
            database.insert(
                Reminder(
                    former?.id ?: newRecordId(), record.profileId, record.sourceId, content.channelKey, content.start, content.stop, content.title, content.isInGuide, content.createdAt,
                ),
            )
        }

        /** [content] is what changed of it, or all of it. */
        private fun writeSeen(record: SharedRecord.EpisodesSeen, content: Map<String, OverlayField>) {
            if (database.isGone(record.profileId, record.sourceId)) return
            val dates = EpisodesSeenContent.of(content)
            content.keys.mapNotNull(EpisodesSeenContent::episodeOf).forEach { episode ->
                val seenAt = dates[episode]
                if (seenAt == null) database.episodeSeenQueries.deleteOne(record.profileId, record.sourceId, record.series, episode)
                else database.episodeSeenQueries.write(record.profileId, record.sourceId, record.series, episode, seenAt)
            }
        }

        /** As for the episodes. */
        private fun writeSeen(record: SharedRecord.MoviesSeen, content: Map<String, OverlayField>) {
            if (database.isGone(record.profileId, record.sourceId)) return
            val dates = MoviesSeenContent.of(content)
            content.keys.mapNotNull(MoviesSeenContent::movieOf).forEach { movie ->
                val seenAt = dates[movie]
                if (seenAt == null) database.movieSeenQueries.deleteOne(record.profileId, record.sourceId, movie)
                else database.movieSeenQueries.write(record.profileId, record.sourceId, movie, seenAt)
            }
        }

        /** The links that [entries] are about, as sources and guides. */
        private val linked = entries.mapNotNull { entry ->
            val source = OverlayRecord.decode(entry.recordId) as? SharedRecord.Source
            SharedRecord.Source.guideOf(entry.element)?.let { guideId -> source?.let { it.sourceId to guideId } }
        }.distinct()

        /** A link that was undone here takes back the additions known by now, not those made elsewhere since. */
        private fun dateUnlinked() = linked.forEach { (sourceId, guideId) -> clocks.dateUnlinked(sourceId, guideId, now.physicalMillis) }

        /** A link may have come before the source or the guide that it is about. */
        private fun link(newSources: List<SharedRecord.Source>) {
            val ofNewGuides = newGuides.flatMap { guideId -> sources.all().map { it.id to guideId } }
            val ofNewSources = newSources.flatMap { source ->
                sets.selectElements(source.encode()).executeAsList().mapNotNull(SharedRecord.Source::guideOf).map { source.sourceId to it }
            }
            (linked + ofNewGuides + ofNewSources).distinct().forEach { (sourceId, guideId) ->
                val recordId = SharedRecord.Source(sourceId).encode()
                val element = SharedRecord.Source.elementOf(guideId)
                val isLinked = tables.isLinked(sourceId, guideId)
                if (sets.selectByElement(recordId, element).executeAsList().any { it.removed_at == null }) {
                    val guide = guides.selectById(guideId).executeAsOneOrNull()
                    if (isLinked || guide == null || sources.get(sourceId) == null) return@forEach
                    guides.expireNow(guideId)
                    links.replace(sourceId, guideId, if (guide.announced_by == sourceId) GuideOrigin.ANNOUNCED else GuideOrigin.MANUAL)
                    toMatch += sourceId
                } else if (isLinked && clocks.undated(recordId, element, isElement = true) == null) {
                    database.dropLink(sourceId, guideId)
                    toMatch += sourceId
                }
            }
        }
    }

    /** A field that won: in clear, then as its row holds it. [isNew] is false when only its clock value changed. */
    private class Won(val field: OverlayField, val value: OverlayValue, val isNew: Boolean)

    private companion object {
        val DELETIONS = setOf(OverlayRecord.DeletedSources.encode(), OverlayRecord.DeletedProfiles.encode())
        val HEXADECIMAL = Regex("([0-9a-f]{2})+")

        /** One write of each field. */
        fun List<OverlayField>.latestOfEach(): List<OverlayField> = groupBy { it.recordId to it.field }.values.map { it.reduce(OverlayField::mergedWith) }

        /** What does not fit refuses the whole: nothing of it stays. */
        fun <T> fit(write: () -> T): T = try {
            write()
        } catch (_: IllegalArgumentException) {
            throw RefusedBytesException(RefusedBytesException.Check.CONTENT)
        }
    }
}

/**
 * Where [id] went in the end, through others that are [gone] too, [mergedInto] telling what each was merged into; null when it was only deleted, or went into one that was. When several stay,
 * it is the first of them all by its identifier: every device finds the same, whichever it read of first.
 */
internal fun stayingFor(id: String, gone: Set<String>, mergedInto: (String) -> List<String>): String? {
    val seen = linkedSetOf(id)
    val left = ArrayDeque(seen)
    val staying = mutableListOf<String>()
    while (left.isNotEmpty()) mergedInto(left.removeFirst()).forEach { next -> if (next !in gone) staying += next else if (seen.add(next)) left += next }
    return staying.minOrNull()
}
