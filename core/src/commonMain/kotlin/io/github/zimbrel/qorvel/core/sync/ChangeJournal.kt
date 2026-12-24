package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.entryBody
import io.github.zimbrel.qorvel.core.crypto.entryPlace
import io.github.zimbrel.qorvel.core.crypto.openEntry
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sealSigned
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.listFileOf
import io.github.zimbrel.qorvel.core.overlay.AuthorClock
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.AuthoredStamp
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcStep
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySecrets
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SOURCE_ACCESS
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.SourceAccess
import io.github.zimbrel.qorvel.core.overlay.forgetPastReminders
import io.github.zimbrel.qorvel.core.overlay.sourcesOf
import io.github.zimbrel.qorvel.core.overlay.stampAsAuthor
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext

/** What became of the changes that wait. */
enum class SealOutcome {
    /** They are sealed, but for those held back until their source is imported. */
    DONE,

    /** There is no vault, or this device cannot open it: nothing was signed. */
    NO_VAULT,

    /** The clock of the device is wrong, by itself or by that of the storage at the last contact ([AuthorClockGuard]): the rest waits. */
    CLOCK_REFUSED,
}

/** An entry of this device, numbered [counter], as the storage is to receive it. */
internal class SealedEntry(val id: Long, val counter: Long, val identifier: Identifier, val bytes: ByteArray)

/**
 * Makes the entries of the journal of what waits in the [Outbox]: each is signed by this device, encrypted under the key of the vault, and has the
 * number that follows the last one, all in the transaction that takes its changes out of the outbox. An entry is made once, and sent again as it is.
 *
 * The value of a change is read as its entry is made. What the tables hold has no clock value of its own: it is given that of the date of its
 * change ([HlcStep.ofFormerWrite]), which is kept in the rows of the overlay, for the next change to come after it.
 *
 * An entry that was not sent when the key of the vault changed is sealed again with the new one: the same signed bytes, number included, so that whoever
 * has both takes them for one.
 *
 * Nobody calls it by itself: an entry is made when there is a storage to send it to.
 *
 * @param deviceName what the others call this device.
 */
class ChangeJournal(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val secrets: SecretVault,
    private val clock: HybridLogicalClock,
    private val guard: AuthorClockGuard,
    private val settings: OwnSettingStore,
    private val deviceName: String,
    private val ioContext: CoroutineContext,
) {
    private val queries = database.outboxQueries
    private val tables = SharedTables(database)
    private val rows = OverlayRows(database)
    private val clocks = ChangeClocks(database)
    private val unshared = UnsharedClocks(database)
    private val sealing = Mutex()
    private val overlaySecrets = OverlaySecrets(database, secrets, ioContext)

    /**
     * Gives what waits its clock values, as [sealWaiting] does, but makes no entry of it: it goes on waiting. All the shared state is then in the rows of
     * the overlay, for a backup to be made of it, but for the sources that are not to be told of yet ([SharedTables.isUntold]) and those whose secrets cannot be read.
     */
    internal suspend fun dateWaiting(): SealOutcome = sealing.withLock {
        settle(vault = null).also { if (it == SealOutcome.DONE) withContext(ioContext) { database.transaction { unshared.noteAllShared() } } }
    }

    /** Seals what waits, a few changes an entry, and again what was sealed with a former key. @throws IllegalStateException if the last clock value cannot be read; any error of the database. */
    suspend fun sealWaiting(): SealOutcome = household.writing { vault ->
        sealing.withLock {
            sealAgain(vault)
            settle(vault)
        }
    } ?: SealOutcome.NO_VAULT

    /** Whoever gave the former key up does not want it to open what is sent from then on. */
    private suspend fun sealAgain(vault: OpenedVault) = withContext(ioContext) {
        val keyring = vault.keyring
        var last = 0L
        while (true) {
            val page = queries.selectSealedAfter(last, SEALED_AT_ONCE) { id, counter, _, sealed -> Triple(id, counter!!, sealed!!) }.executeAsList()
            if (page.isEmpty()) return@withContext
            last = page.last().second
            page.filter { (_, _, sealed) -> signedEpoch(sealed) != keyring.epoch }.forEach { (id, _, sealed) ->
                val former = checkNotNull(keyring.vaultKeyOf(signedEpoch(sealed))).use { openEntry(sealed, keyring.vault, it) { vault.pairs.signing.publicKey } }
                val (identifier, entry) = seal(former.body, vault)
                queries.updateSealed(identifier.toByteArray(), entry, id)
            }
        }
    }

    /** Takes everything that waits, a few changes at a time, into entries of [vault]; null only gives them their clock values. */
    private suspend fun settle(vault: OpenedVault?): SealOutcome {
        var last = 0L
        bringBack()
        withContext(ioContext) { database.transaction { database.forgetPastReminders(guard.earliest()) } }
        while (withContext(ioContext) { waiting(last, 1, vault).isNotEmpty() }) {
            val now = (clock.stampAsAuthor(guard) as? AuthoredStamp.Stamped)?.hlc ?: return SealOutcome.CLOCK_REFUSED
            val read = withContext(ioContext) { database.transactionWithResult { read(last, now, vault) } }
            if (read == null) {
                bringBack(isEvenBehind = true)
                continue
            }
            val batch = decrypted(read)
            // Changed meanwhile: read again, rather than tell half of it.
            if (keep(batch, vault, now)) last = batch.last
        }
        return SealOutcome.DONE
    }

    /**
     * Brings back to the time of the device what was written here while it was ahead ([UnsharedClocks]), if it is not known to be wrong now. Looked for
     * when the clock itself is ahead; [isEvenBehind] looks anyway, for what was written since the clock was brought back, with a value issued before.
     */
    private suspend fun bringBack(isEvenBehind: Boolean = false) {
        if (guard.check() is AuthorClock.Wrong) return
        clock.bringBack { last, nowMillis, deviceId ->
            val latest = nowMillis + guard.limit.inWholeMilliseconds
            withContext(ioContext) {
                database.transactionWithResult {
                    val isAhead = last != null && unshared.isAhead(last, latest)
                    if (!isAhead && !isEvenBehind) return@transactionWithResult null
                    unshared.bringBack(nowMillis, latest, deviceId).let { if (isAhead || last == null) it else maxOf(it, last) }
                }
            }
        }
    }

    /** Whether [entry] is one that this device sealed with a key later than that of [epoch]. */
    internal fun isOwnAfter(epoch: Long, entry: ByteArray, vault: OpenedVault): Boolean = try {
        signedEpoch(entry) > epoch && ownEntry(entry, vault.keyring, vault) != null
    } catch (_: RefusedBytesException) {
        false
    }

    /** [entry] as this device wrote it under a key of [keyring]; null for one of another device. */
    private fun ownEntry(entry: ByteArray, keyring: Keyring, vault: OpenedVault) = keyring.vaultKeyOf(signedEpoch(entry))?.use { key ->
        var isOwn = false
        try {
            openEntry(entry, keyring.vault, key) { author -> vault.pairs.signing.publicKey.takeIf { author == vault.author }.also { isOwn = it != null } }
        } catch (e: RefusedBytesException) {
            if (isOwn) throw e
            null
        }
    }

    /**
     * Seals again under [vault] what was sealed with the keys of [former] that are not among its own, those later than [epoch]: another branch of the keyring
     * takes the place of [former]. That is what waits, then [sent], which the storage has. The signed bytes stay. In a transaction.
     */
    internal fun sealElsewhere(former: Keyring, vault: OpenedVault, epoch: Long, sent: List<ByteArray>) {
        val waiting = queries.selectSealedAfter(0, Long.MAX_VALUE) { id, counter, _, sealed -> Triple(id, counter!!, sealed!!) }.executeAsList()
        waiting.filter { (_, _, sealed) -> signedEpoch(sealed) > epoch }.forEach { (id, _, sealed) ->
            val (identifier, entry) = seal(checkNotNull(ownEntry(sealed, former, vault)).body, vault)
            queries.updateSealed(identifier.toByteArray(), entry, id)
        }
        val counters = waiting.mapTo(HashSet()) { it.second }
        sent.mapNotNull { ownEntry(it, former, vault) }.filter { counters.add(it.counter) }.forEach {
            val (identifier, entry) = seal(it.body, vault)
            queries.insertSealed(it.counter, identifier.toByteArray(), entry, 0)
        }
    }

    private fun waiting(after: Long, limit: Long, vault: OpenedVault?): List<Waiting> =
        if (vault == null) queries.selectUndated(after, limit, ::Waiting).executeAsList() else queries.selectWaiting(after, limit, ::Waiting).executeAsList()

    /** The entries to send, the oldest first. */
    internal suspend fun sealed(limit: Long): List<SealedEntry> = withContext(ioContext) {
        queries.selectSealed(limit) { id, counter, entry, sealed -> SealedEntry(id, counter!!, Identifier(entry!!), sealed!!) }.executeAsList()
    }

    /** Forgets [entries], which the storage has. */
    internal suspend fun forget(entries: List<SealedEntry>): Unit = withContext(ioContext) { queries.deleteAmong(entries.map { it.id }) }

    /** What is to be told of [waiting], nothing when it does not hold any more. [isOfTable]: its clock values are kept once it is, each after [floor]. */
    private class Told(val waiting: Waiting, val field: OverlayField? = null, val entries: List<OverlaySetEntry> = emptyList(), val isOfTable: Boolean = false, val floor: Hlc? = null) {
        /** Its clock values, the time of a removal being one. */
        fun clocks(): List<Hlc> = listOfNotNull(field?.hlc) + entries.flatMap { entry -> listOfNotNull(entry.tag, entry.removedAtMillis?.let { Hlc(it, 0, "") }) }

        /** The highest that whoever reads it goes on from. */
        fun latest(): Hlc? = (listOfNotNull(field?.hlc) + entries.map { it.latestClock() }).maxOrNull()
    }

    /** Changes for one entry; the next one starts after [last]. */
    private class Batch(val told: List<Told>, val last: Long)

    /** Null when another device was heard since [now] was issued, with a later value, or when something is there with one that is ahead: to be read again. */
    private fun read(after: Long, now: Hlc, vault: OpenedVault?): Batch? {
        val page = waiting(after, CHANGES_AT_ONCE, vault)
        // What a profile watched since it forgot everything is to be told after it, with a later clock value.
        val erasure = page.indexOfFirst { OverlayRecord.decode(it.recordId) is SharedRecord.HistoryErasure }
        val taken = if (erasure < 0) page else page.take(erasure + 1)
        // All that changed of a source goes together.
        val sources = taken.map { it.recordId }.distinct().filter { OverlayRecord.decode(it) is SharedRecord.Source }
            .flatMap { queries.selectWaitingOf(it, ::Waiting).executeAsList() }
        val held = HashMap<String, Boolean>()
        val read = HashMap<String, Map<String, OverlayValue>?>()
        val told = (taken + sources).distinctBy { it.id }
            .filterNot { waiting -> sourcesOf(waiting).any { held.getOrPut(it) { tables.isUntold(it) } } }
            .map { if (it.isElement) elementOf(it, now) else fieldOf(it, now) { record -> read.getOrPut(record.encode()) { tables.fields(record, deviceName) } } }
        if (told.any { it.field != null && it.isOfTable && it.floor != null && it.field.hlc <= it.floor }) return null
        val latest = now.physicalMillis + guard.limit.inWholeMilliseconds
        if (told.any { change -> change.clocks().any { unshared.isAhead(it, latest) } }) return null
        return Batch(told, taken.maxOfOrNull { it.id } ?: Long.MAX_VALUE)
    }

    /** The sources a change is about, that which announced a guide included: its address holds the account. */
    private fun sourcesOf(waiting: Waiting): List<String> {
        val guide = OverlayRecord.decode(waiting.recordId) as? SharedRecord.Guide
        val announcedBy = guide?.let { database.epgSourceQueries.selectById(it.guideId).executeAsOneOrNull()?.announced_by }
        return sourcesOf(waiting.recordId, waiting.item) + listOfNotNull(announcedBy)
    }

    private fun fieldOf(waiting: Waiting, now: Hlc, fields: (OverlayRecord) -> Map<String, OverlayValue>?): Told {
        if (!settings.isPublished(waiting.recordId, waiting.item)) return Told(waiting)
        val stored = database.overlayFieldQueries.selectField(waiting.recordId, waiting.item).executeAsOneOrNull()?.toField()
        val record = OverlayRecord.decode(waiting.recordId)
        if (record == null || !tables.holds(record) || waiting.isDated) return Told(waiting, stored)
        val held = fields(record)
        val value = (if (held == null && waiting.item == tables.removalField(record)) OverlayValue.Cleared else held?.get(waiting.item)) ?: return Told(waiting)
        val floor = clocks.floorOf(record, stored)
        return Told(waiting, OverlayField(waiting.recordId, waiting.item, value, clocks.valueOf(record, waiting, floor, now)), isOfTable = true, floor = floor)
    }

    private fun elementOf(waiting: Waiting, now: Hlc): Told {
        val additions = database.overlaySetQueries.selectByElement(waiting.recordId, waiting.item).executeAsList()
            .mapNotNull { row -> Hlc.decode(row.tag)?.let { OverlaySetEntry(row.record_id, row.element, it, row.removed_at) } }
        val source = OverlayRecord.decode(waiting.recordId) as? SharedRecord.Source
        if (source == null || waiting.isDated) return Told(waiting, entries = additions)
        // A link, whose table says neither when it was made nor that it is gone.
        val guideId = SharedRecord.Source.guideOf(waiting.item) ?: return Told(waiting)
        val standing = additions.filter { it.removedAtMillis == null }
        val entries = when {
            !tables.isLinked(source.sourceId, guideId) -> standing.map { it.copy(removedAtMillis = now.physicalMillis) }
            standing.isEmpty() -> listOf(OverlaySetEntry(waiting.recordId, waiting.item, now, removedAtMillis = null))
            else -> emptyList()
        }
        return Told(waiting, entries = entries, isOfTable = true)
    }

    /** [batch] with its secrets in clear. One that this device cannot read is left out: it stays as it is elsewhere. */
    private suspend fun decrypted(batch: Batch): Batch {
        val unreadable = batch.told.mapNotNull { told -> told.waiting.takeUnless { it.isElement }?.let { OverlayRecord.decode(it.recordId) as? SharedRecord.Source } }
            .distinct().filter { hasNoSecrets(it.sourceId) }.mapTo(HashSet()) { it.encode() }
        // Between its new address and what opens it, or without the latter: there is nothing whole to tell.
        val told = batch.told.filterNot { it.waiting.recordId in unreadable && !it.waiting.isElement }
        return Batch(told.map { if (it.field?.value is OverlayValue.Sealed) Told(it.waiting, opened(it), it.entries, it.isOfTable, it.floor) else it }, batch.last)
    }

    /** Whether what opens the source cannot be read any more. A file has nothing of the kind, and is told of by itself. */
    internal suspend fun hasNoSecrets(sourceId: String): Boolean {
        val source = withContext(ioContext) { database.sourceQueries.selectById(sourceId).executeAsOneOrNull() } ?: return false
        return accessOf(source) == null && withContext(ioContext) { database.listFileOf(sourceId) } == null
    }

    private suspend fun accessOf(source: Source): SourceAccess? {
        val held = SecretField.entries.mapNotNull { field -> secrets.get(field.keyOf(source.id))?.let { field to it } }.toMap()
        val opening = SourceSecrets.of(source.type, held)?.fields() ?: return null
        return SourceAccess.of(source.type, source.host, source.scheme, source.base_path, opening.mapKeys { it.key.fieldName })
    }

    private suspend fun opened(told: Told): OverlayField? {
        val field = told.field!!
        val source = (OverlayRecord.decode(field.recordId) as? SharedRecord.Source)?.takeIf { told.isOfTable && field.field == SOURCE_ACCESS }
        val text = if (source != null) {
            withContext(ioContext) { database.sourceQueries.selectById(source.sourceId).executeAsOneOrNull() }?.let { accessOf(it) }?.encode()
        } else {
            secrets.decryptOrNull((field.value as OverlayValue.Sealed).cipher)
        }
        return text?.let { field.copy(value = OverlayValue.Text(it)) }
    }

    /** False, and nothing written, when one of the changes of [batch] is not waiting any more, or waits anew. */
    private suspend fun keep(batch: Batch, vault: OpenedVault?, now: Hlc): Boolean {
        val records = LinkedHashMap<String, MutableList<JsonObject>>()
        val kept = mutableListOf<OverlayField>()
        val links = mutableListOf<OverlaySetEntry>()
        batch.told.forEach { told ->
            // The fields of a source are not to be parted.
            val group = records.getOrPut(if (OverlayRecord.decode(told.waiting.recordId) is SharedRecord.Source) told.waiting.recordId else "${told.waiting.id}") { mutableListOf() }
            told.field?.let { group += it.toJson() }
            told.entries.mapTo(group) { it.toJson() }
            if (told.isOfTable) {
                kept += listOfNotNull(told.field)
                links += told.entries
            }
        }
        // Encrypting cannot be done in a transaction.
        val sealedHere = overlaySecrets.seal(kept)
        val ids = batch.told.map { it.waiting.id }
        return withContext(ioContext) {
            database.transactionWithResult {
                if (queries.countAmong(ids).executeAsOne() != ids.size.toLong()) return@transactionWithResult false
                if (vault == null) {
                    queries.markDated(ids)
                } else {
                    entriesOf(records.values).forEach { append(it, vault, now) }
                    unshared.noteShared(batch.told.mapNotNull { it.latest() }.plus(now).max())
                    queries.deleteAmong(ids)
                }
                // The erasure stands for them from now on.
                kept.mapNotNull { OverlayRecord.decode(it.recordId) as? SharedRecord.HistoryErasure }.flatMap { database.historyTold(it.profileId) }
                    .forEach { database.overlayFieldQueries.deleteField(it.recordId, it.field) }
                rows.keepFields(sealedHere, isOwn = false)
                rows.keepEntries(links, isOwn = false)
                true
            }
        }
    }

    /** One entry, but for the few changes too long for it; none of [groups] is parted. */
    private fun entriesOf(groups: Collection<List<JsonObject>>): List<List<JsonObject>> = buildList<MutableList<JsonObject>> {
        var size = 0
        groups.filter { it.isNotEmpty() }.forEach { group ->
            val length = group.sumOf { it.toString().encodeToByteArray().size + 1 }
            if (isEmpty() || size + length > MOST_BYTES) {
                add(mutableListOf())
                size = 0
            }
            last() += group
            size += length
        }
    }

    private fun append(records: List<JsonObject>, vault: OpenedVault, now: Hlc) {
        val counter = database.vaultQueries.selectOne().executeAsOne().last_counter + 1
        val (identifier, entry) = seal(entryBody(vault.author, counter, JsonArray(records)), vault)
        queries.insertSealed(counter, identifier.toByteArray(), entry, now.physicalMillis)
        database.vaultQueries.updateLastCounter(counter)
    }

    /** [body] in an entry of its own, under the key in force. */
    private fun seal(body: ByteArray, vault: OpenedVault): Pair<Identifier, ByteArray> {
        val place = entryPlace(vault.keyring.vault, Identifier(randomBytes(Identifier.SIZE)), vault.keyring.epoch)
        return place.identifier to sealSigned(body, place, vault.keyring.vaultKey, vault.pairs.signing.privateKey)
    }

    private companion object {
        const val CHANGES_AT_ONCE = 64L

        /** Of the longest ones, in the memory of a small box. */
        const val SEALED_AT_ONCE = 20L

        /** Well below the largest entry, 512 KiB with its padding; no change comes near what is left. */
        const val MOST_BYTES = 384 * 1024
    }
}
