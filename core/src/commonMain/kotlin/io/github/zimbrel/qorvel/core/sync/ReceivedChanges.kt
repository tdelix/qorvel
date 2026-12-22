package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.GUIDE_URL
import io.github.zimbrel.qorvel.core.overlay.GuideContent
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySecrets
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.POSITION_MS
import io.github.zimbrel.qorvel.core.overlay.ProfileContent
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SOURCE_SECRETS
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.SourceContent
import io.github.zimbrel.qorvel.core.overlay.WatchedChannel
import io.github.zimbrel.qorvel.core.overlay.fieldsByRecord
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.keepAnAdult
import io.github.zimbrel.qorvel.core.refresh.GuideAddress
import io.github.zimbrel.qorvel.core.secret.SecretKey
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Applies what the other devices tell. Of a field, the last write stays, one that waits here to be told included: that one loses its place in the
 * outbox when it is the earlier. The rows of the overlay keep every clock value; the tables of the app are then given what those rows say, and the
 * lists of the profiles are outdated along with them.
 *
 * All of it is in one transaction, but the sources, whose secrets go through the vault: they follow it, from the same rows. The app may be
 * stopped in between: [settle] is to be called at each start.
 */
internal class ReceivedChanges(
    private val database: QorvelDatabase,
    private val secrets: SecretVault,
    private val registry: SourceRegistry,
    private val guides: GuideStore,
    private val profiles: ProfileStore,
    settings: OwnSettingStore,
    private val deviceName: String,
    private val ioContext: CoroutineContext,
) {
    private val fields = database.overlayFieldQueries
    private val sets = database.overlaySetQueries
    private val outbox = database.outboxQueries
    private val rows = OverlayRows(database)
    private val tables = SharedTables(database)
    private val waiting = WaitingChanges(database, settings)
    private val overlaySecrets = OverlaySecrets(database, secrets, ioContext)

    /** What is left to do once the transaction is over. */
    private class Rest(val sources: Set<String>, val rematched: Set<String>, val hasNewGuides: Boolean)

    /** Applies [records], [now] being a clock value issued after all of theirs. [alongside] runs in the same transaction. */
    suspend fun apply(records: JournalRecords, now: Hlc, alongside: () -> Unit) {
        // The keys of this device are where the secrets of a source are: no source has that name.
        val received = records.fields.filterNot { OverlayRecord.decode(it.recordId) == KEYS_OF_THIS_DEVICE }
        val elements = records.elements.filterNot { OverlayRecord.decode(it.recordId) == KEYS_OF_THIS_DEVICE }
        // Neither encrypting nor decrypting can be done in a transaction.
        val sealed = overlaySecrets.sealReceived(received)
        val clear = clearTexts(received)
        val rest = withContext(ioContext) {
            database.transactionWithResult { applyRows(sealed, elements, clear, now).also { alongside() } }
        }
        rest.sources.forEach { followSource(it) }
        guides.rematch(rest.rematched)
        if (rest.hasNewGuides) dropTwins()
    }

    /** Ends what the app was stopped in the middle of. Changes nothing otherwise. */
    suspend fun settle() {
        val known = withContext(ioContext) {
            database.fieldsByRecord(SharedRecord.Source("").encode()).keys.filterIsInstance<SharedRecord.Source>().map { it.sourceId } +
                sets.selectElements(OverlayRecord.DeletedSources.encode()).executeAsList().mapNotNull(OverlayRecord.DeletedSources::idOf)
        }
        known.toSet().forEach { followSource(it) }
        dropTwins()
    }

    /** The texts of the guides and the profiles that [received] tells of, by record and field: those of the rows and the received ones, the latest of each. */
    private suspend fun clearTexts(received: List<OverlayField>): Map<Pair<String, String>, OverlayField> {
        val records = received.map { it.recordId }.distinct().filter { OverlayRecord.decode(it).let { record -> record is SharedRecord.Guide || record is SharedRecord.Profile } }
        val stored = records.flatMap { rowsInClear(it).values }
        return (stored + received.filter { it.recordId in records }).groupBy { it.recordId to it.field }.mapValues { it.value.reduce(OverlayField::mergedWith) }
    }

    private suspend fun rowsInClear(recordId: String): Map<String, OverlayField> =
        overlaySecrets.open(withContext(ioContext) { fields.selectByRecord(recordId).executeAsList() }.associate { it.field_ to it.toField() })

    private fun applyRows(received: List<OverlayField>, elements: List<OverlaySetEntry>, clear: Map<Pair<String, String>, OverlayField>, now: Hlc): Rest {
        val kept = received.filterNot { isForgottenHere(it, now) }
        val touched = LinkedHashSet<OverlayRecord>()
        kept.mapNotNullTo(touched) { field -> OverlayRecord.decode(field.recordId)?.takeIf { tables.holds(it) } }
        val erased = touched.filterIsInstance<SharedRecord.HistoryErasure>().map { it.profileId }
        val forgotten = erased.flatMapTo(HashSet()) { watchedBy(it) }
        touched += forgotten
        // Before the rows say anything new: the clock value of what waits here depends on them.
        val lost = lostHere(touched, kept, now)

        rows.keepEntries(elements, isOwn = false)
        val taken = rows.keepFields(kept, isOwn = false)
        lost.chunked(IDS_AT_ONCE).forEach { outbox.deleteAmong(it) }
        taken.filterNot { tables.holds(OverlayRecord.decode(it.recordId)) }.forEach { outbox.deleteField(it.recordId, it.field) }
        erased.forEach { profileId -> database.erasureOf(profileId)?.let { database.forgetHistoryTold(profileId, it) } }

        val changed = taken.groupBy({ it.recordId }, { it.field })
        val rematched = HashSet<String>()
        val newGuides = HashSet<String>()
        // An entry read again, or one of this device, changes nothing: nobody who follows the tables is told of it.
        val followed = touched.filter { it.encode() in changed || it in forgotten }
        followed.forEach { record ->
            when (record) {
                is SharedRecord.Guide -> rematched += followGuide(record, clear, isMoved = GUIDE_URL in changed[record.encode()].orEmpty(), now) { newGuides += record.guideId }
                is SharedRecord.Profile -> followProfile(record, clear, now)
                is SharedRecord.History -> followHistory(record, now)
                is SharedRecord.Resume -> followResume(record, now)
                else -> Unit
            }
        }
        rematched += followLinks(elements, newGuides)
        followDeletedProfiles(elements, now)
        return Rest(sources = sourcesOf(followed, elements), rematched, hasNewGuides = newGuides.isNotEmpty())
    }

    private fun sourcesOf(records: List<OverlayRecord>, elements: List<OverlaySetEntry>): Set<String> =
        records.filterIsInstance<SharedRecord.Source>().mapTo(LinkedHashSet()) { it.sourceId } +
            elements.filter { it.recordId == OverlayRecord.DeletedSources.encode() }.mapNotNull { OverlayRecord.DeletedSources.idOf(it.element) }

    /** Whether [field] says what a profile watched before it forgot it here, which no other device was told of yet. */
    private fun isForgottenHere(field: OverlayField, now: Hlc): Boolean {
        val history = OverlayRecord.decode(field.recordId) as? SharedRecord.History ?: return false
        val erasure = SharedRecord.HistoryErasure(history.profileId)
        return waiting.of(erasure).any { field.hlc <= waiting.clockOf(it, erasure, now) }
    }

    /** Every record of what [profileId] watched, told or not. */
    private fun watchedBy(profileId: String): List<OverlayRecord> =
        database.historyQueries.selectLatest(profileId, Long.MAX_VALUE).executeAsList().map { SharedRecord.History(profileId, Channel(it.source_id, it.channel_key)) } +
            database.historyTold(profileId).mapNotNull { OverlayRecord.decode(it.recordId) }

    /** The changes of [records] that wait here and were made before those of [received], or before what the profile watched was forgotten. */
    private fun lostHere(records: Set<OverlayRecord>, received: List<OverlayField>, now: Hlc): List<Long> {
        val latest = received.groupBy { it.recordId to it.field }.mapValues { (_, writes) -> writes.maxOf { it.hlc } }
        val erasures = received.mapNotNull { field -> (OverlayRecord.decode(field.recordId) as? SharedRecord.HistoryErasure)?.let { it.profileId to field.hlc } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
        return records.flatMap { record ->
            waiting.of(record).filter { change ->
                val later = listOfNotNull(latest[change.recordId to change.item], (record as? SharedRecord.History)?.let { erasures[it.profileId] }).maxOrNull()
                later != null && waiting.clockOf(change, record, now) < later
            }.map { it.id }
        }
    }

    /**
     * The fields of [record] once merged: those of the rows of the overlay, and in the place of some, what waits here to be told, which stands. Null
     * when a secret among them cannot be read.
     */
    private fun merged(record: OverlayRecord, now: Hlc, clear: Map<Pair<String, String>, OverlayField> = emptyMap()): Map<String, OverlayField>? {
        val recordId = record.encode()
        val told = fields.selectByRecord(recordId).executeAsList().associate { it.field_ to it.toField() }
            .mapValues { (name, field) ->
                if (field.value is OverlayValue.Sealed) clear[recordId to name]?.takeIf { it.hlc == field.hlc } ?: return null else field
            }.toMutableMap()
        val changes = waiting.of(record)
        if (changes.isEmpty()) return told
        val held = tables.fields(record, deviceName)
        changes.forEach { change ->
            val value = held?.get(change.item) ?: OverlayValue.Cleared.takeIf { held == null && change.item == tables.removalField(record) }
            if (value == null) told -= change.item else told[change.item] = OverlayField(recordId, change.item, value, now)
        }
        return told
    }

    /** Returns the sources whose channels are to be matched again. */
    private fun followGuide(record: SharedRecord.Guide, clear: Map<Pair<String, String>, OverlayField>, isMoved: Boolean, now: Hlc, onNew: () -> Unit): List<String> {
        val merged = merged(record, now, clear) ?: return emptyList()
        val exists = database.epgSourceQueries.selectById(record.guideId).executeAsOneOrNull() != null
        if (merged[GUIDE_URL]?.value == OverlayValue.Cleared) return if (exists) guides.followDeletion(record.guideId) else emptyList()
        val content = GuideContent.of(merged) ?: return emptyList()
        val address = fields.selectField(record.encode(), GUIDE_URL).executeAsOneOrNull()?.value_cipher
        // Its own address, not told yet, stands: it is in its row already, encrypted.
        val isOwnAddress = merged[GUIDE_URL]?.value is OverlayValue.Sealed
        guides.follow(record.guideId, content, address.takeIf { !isOwnAddress && (isMoved || !exists) })
        if (!exists) onNew()
        return emptyList()
    }

    private fun followProfile(record: SharedRecord.Profile, clear: Map<Pair<String, String>, OverlayField>, now: Hlc) {
        val content = merged(record, now, clear)?.let(ProfileContent::of) ?: return
        val pin = content.pin?.let { digest -> digest.hash.hexToBytesOrNull() to digest.salt.hexToBytesOrNull() }
        // A PIN that cannot be read is not none: the profile stays as it is.
        if (pin != null && (pin.first == null || pin.second == null)) return
        val queries = database.profileQueries
        val held = queries.selectPin(record.id) { hash, salt, _, _ -> hash to salt }.executeAsOneOrNull()
        if (held == null) queries.insert(record.id, content.name, content.createdAt, now.physicalMillis)
        queries.updateShared(
            content.name, content.isChild, content.ratingCap?.toLong(), content.uiLanguage, content.audioLanguages, content.subtitleLanguages,
            content.accent, content.background, content.createdAt, now.physicalMillis, record.id,
        )
        // The tries of the same PIN go on.
        val isSame = held != null && held.first.contentEquals(pin?.first) && held.second.contentEquals(pin?.second)
        if (!isSame) queries.setPin(pin?.first, pin?.second, now.physicalMillis, record.id)
    }

    private fun followHistory(record: SharedRecord.History, now: Hlc) {
        val watched = merged(record, now)?.let { WatchedChannel.of(it, database.erasureOf(record.profileId)) }
        val channel = record.channel
        if (watched == null) {
            database.historyQueries.deleteOne(record.profileId, channel.sourceId, channel.key)
        } else {
            database.historyQueries.write(record.profileId, channel.sourceId, channel.key, watched.watchedAt, watched.watchedMs)
        }
    }

    private fun followResume(record: SharedRecord.Resume, now: Hlc) {
        val movie = record.target as? ResumeTarget.Movie ?: return
        val merged = merged(record, now) ?: return
        val point = ResumePoint.of(merged)
        if (point != null) {
            database.movieResumeQueries.write(record.profileId, movie.sourceId, movie.key, point.positionMs, point.durationMs, point.stoppedAt)
        } else if (merged[POSITION_MS]?.value == OverlayValue.Cleared) {
            database.movieResumeQueries.deleteOne(record.profileId, movie.sourceId, movie.key)
        }
    }

    /** Gives the sources the guides that [elements] link to them, or that were linked to them before they came, [newGuides]. Returns those that changed. */
    private fun followLinks(elements: List<OverlaySetEntry>, newGuides: Set<String>): Set<String> {
        val told = elements.map { it.recordId to it.element }
        val before = newGuides.flatMap { sets.selectStandingMentioning(SharedRecord.Source.elementOf(it)).executeAsList() }.map { it.record_id to it.element }
        return (told + before).distinct().mapNotNullTo(HashSet()) { (recordId, element) ->
            val source = OverlayRecord.decode(recordId) as? SharedRecord.Source ?: return@mapNotNullTo null
            val guideId = SharedRecord.Source.guideOf(element) ?: return@mapNotNullTo null
            // What was done of it here is still to be told, and stands.
            if (outbox.selectWaitingOf(recordId).executeAsList().any { it.is_element == true && it.item == element }) return@mapNotNullTo null
            val additions = sets.selectByElement(recordId, element).executeAsList()
            if (additions.isEmpty()) return@mapNotNullTo null
            source.sourceId.takeIf { guides.followLink(it, guideId, isLinked = additions.any { addition -> addition.removed_at == null }) }
        }
    }

    private fun followDeletedProfiles(elements: List<OverlaySetEntry>, now: Hlc) {
        val deleted = elements.filter { it.recordId == OverlayRecord.DeletedProfiles.encode() }.mapNotNull { OverlayRecord.DeletedProfiles.idOf(it.element) }
        if (deleted.isEmpty()) return
        deleted.distinct().forEach(profiles::deleteRows)
        database.keepAnAdult(now.physicalMillis)
    }

    private suspend fun followSource(id: String) {
        val (isDeleted, exists) = withContext(ioContext) {
            sets.selectElements(OverlayRecord.DeletedSources.encode()).executeAsList().any { OverlayRecord.DeletedSources.idOf(it) == id } to
                (database.sourceQueries.selectById(id).executeAsOneOrNull() != null)
        }
        // The mark is there already: nobody is told of it again.
        if (isDeleted) {
            if (exists) registry.discard(id)
        } else {
            registry.follow(id) { sourceContent(id) }
        }
    }

    /** What the devices say of source [id], this one included. */
    private suspend fun sourceContent(id: String): SourceContent? {
        val record = SharedRecord.Source(id)
        val told = rowsInClear(record.encode()).toMutableMap()
        if (told.isEmpty()) return null
        val (changes, held) = withContext(ioContext) { database.transactionWithResult { waiting.of(record) to tables.fields(record).orEmpty() } }
        changes.forEach { change ->
            val value = if (change.item in SOURCE_SECRETS) secrets.get(SecretKey.of(id, change.item))?.let(OverlayValue::Text) else held[change.item]
            // A secret that was taken away here, and not given again, is to be asked: the former one is not for the address there is now.
            if (value == null) told -= change.item else told[change.item] = OverlayField(record.encode(), change.item, value, Hlc(0, 0, ""))
        }
        return SourceContent.of(told)
    }

    /**
     * Each device adds the guides a source announces: when two did before they heard of one another, one of the two stays, the same on every device.
     */
    private suspend fun dropTwins() {
        guides.all().mapNotNull { guide -> guide.announcedBy?.let { source -> guide.url?.let(GuideAddress::parse)?.let { (source to it) to guide.id } } }
            .groupBy({ it.first }, { it.second }).values.filter { it.size > 1 }.forEach { twins ->
                val kept = twins.min()
                (twins - kept).forEach { twin ->
                    guides.sourcesUsing(twin).forEach { guides.link(it.sourceId, kept, it.origin) }
                    guides.delete(twin)
                }
            }
    }

    private companion object {
        val KEYS_OF_THIS_DEVICE = SharedRecord.Source(DevicePairStore.OWNER)
    }
}

private fun String.hexToBytesOrNull(): ByteArray? = try {
    hexToByteArray()
} catch (_: IllegalArgumentException) {
    null
}
