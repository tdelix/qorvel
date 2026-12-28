package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.OpenedSource
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.listFileOf
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SOURCE_ACCESS
import io.github.zimbrel.qorvel.core.overlay.SOURCE_IMPORTER
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.refresh.SetAside
import io.github.zimbrel.qorvel.core.sources.InvalidEntry
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

/**
 * What this device knows of the sources that another one of the household added: it asks nothing and changes nothing.
 *
 * @param ioContext where the database is read, which nobody waits for: behind the screen.
 */
class SourceDeposits(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val ioContext: CoroutineContext,
) {
    private val tables = SharedTables(database)

    internal val notes = SourceNotes()

    /**
     * Notes the sources as they are, unless they were already: what an exchange then changes is known to be new, even done before anyone looks. To be called
     * before the first exchange.
     */
    suspend fun takeStock() {
        if (notes.known.value != null) return
        val all = withContext(ioContext) { database.sourceQueries.selectAll().executeAsList() }
        notes.known.compareAndSet(null, all.associate { it.id to (it.last_refreshed_at != null) })
    }

    /** What the household calls this device. */
    internal val own: String get() = household.deviceName

    /** [isRead]: its list is here, and nobody was told of it. [told]: another device told the list of what the source is now. */
    internal class Deposit(val isRead: Boolean, val told: Told?, val importer: String?, val addedAt: Instant)

    /** The [device] that told a list, as the household calls it, and when. */
    internal class Told(val device: String, val at: Instant)

    /** Those of the household that import, null when this device is none of them. */
    internal suspend fun televisions(): Set<String>? = household.open()?.use { vault ->
        vault.keyring.body.devices.filter { it.isActive && it.platform in TELEVISIONS }.mapTo(HashSet()) { "${it.identifier}" }
    }?.takeIf { own in it }

    /** Null for a source that this device added or changed itself, which its screens import, and for one with nothing left to do. */
    internal suspend fun of(source: Source): Deposit? = withContext(ioContext) { database.transactionWithResult { depositOf(source) } }

    private fun depositOf(source: Source): Deposit? {
        if (tables.isUntold(source.id)) return null
        val addedAt = receivedAt(source.id) ?: return null
        // Told before the source had its address of now, a list is that of another one. A new address that gives the same list is not told again: each
        // television then asks once.
        val told = fieldsOf(SharedRecord.SourceIndex(source.id)).values.maxOfOrNull { it.hlc }?.takeIf { it > addedAt }
        if (source.last_refreshed_at != null && told != null) return null
        return Deposit(
            isRead = source.last_refreshed_at != null,
            told = told?.takeIf { !it.isOwn() }?.let { Told(it.device(), Instant.fromEpochMilliseconds(it.physicalMillis)) },
            importer = (fieldsOf(SharedRecord.Source(source.id))[SOURCE_IMPORTER]?.value as? OverlayValue.Text)?.value,
            addedAt = Instant.fromEpochMilliseconds(addedAt.physicalMillis),
        )
    }

    /**
     * Whether [source] is one that [DepositedSources] alone imports here for now: its list was neither read on this television nor told by another device. Without a
     * storage, as once a vault was taken back from a backup, there are no turns, and nobody to tell of the list: the source is read as one that was typed here.
     */
    internal suspend fun awaitsItsTurn(source: Source): Boolean {
        val deposit = of(source) ?: return false
        return !deposit.isRead && deposit.told == null && household.place() != null && televisions() != null
    }

    /** Whether another device gave the source its address or its file of now. */
    internal suspend fun isReceived(sourceId: String): Boolean = withContext(ioContext) { database.transactionWithResult { receivedAt(sourceId) != null } }

    /** Why it is not for a launch to ask for [source], which came from another device and is not read here as it is now; null when nothing keeps it from it. */
    internal suspend fun asideOf(source: Source): SetAside? {
        if (source.last_refreshed_at != null || !isReceived(source.id)) return null
        val failure = source.failure
        return when {
            failure == RefreshFailure.UNREACHABLE && withContext(ioContext) { database.listFileOf(source.id) } != null -> SetAside.StorageAway
            failure != null -> SetAside.Failed(failure)
            source.shrunk_to != null -> SetAside.Shrunk
            !awaitsItsTurn(source) -> null
            notes.isStorageAway.value -> SetAside.StorageAway
            else -> SetAside.WaitsItsTurn
        }
    }

    /** Whether what came of the source [opened] is not what this device would have made of something typed, or lacks a part. Its provider is not to be asked. */
    suspend fun isRefused(opened: OpenedSource): Boolean = isReceived(opened.source.id) && !opened.isAsTyped()

    /** When another device gave the source its address or its file of now, null when this one did. */
    private fun receivedAt(sourceId: String): Hlc? {
        val file = if (database.listFileOf(sourceId) != null) fieldsOf(SharedRecord.SourceFile(sourceId)).values.maxOfOrNull { it.hlc } else null
        return listOfNotNull(fieldsOf(SharedRecord.Source(sourceId))[SOURCE_ACCESS]?.hlc, file).maxOrNull()?.takeIf { !it.isOwn() }
    }

    private fun fieldsOf(record: SharedRecord): Map<String, OverlayField> =
        database.overlayFieldQueries.selectByRecord(record.encode()).executeAsList().map { it.toField() }.associateBy { it.field }

    /** A clock names its device by a UUID, a keyring by the same digits alone. */
    private fun Hlc.device() = deviceId.replace("-", "")

    private fun Hlc.isOwn() = device() == own

    /** Whether it is what this device would have kept of the same words typed here. A file has no address: it is checked as it is opened. */
    private fun OpenedSource.isAsTyped(): Boolean {
        val address = source.address()
        val received = secrets
        return try {
            val typed = when (received) {
                null -> return false
                is SourceSecrets.ListFile -> return address == null
                is SourceSecrets.M3u -> SourceEntry.M3u(received.listUrl).resolveAsList()
                is SourceSecrets.Xtream -> SourceEntry.Xtream(address?.url ?: return false, received.username, received.password).resolve()
                is SourceSecrets.Stalker -> SourceEntry.Stalker(address?.url ?: return false, received.mac, received.serialNumber).resolve()
            }
            typed.secrets.fields() == received.fields() && (address == null || address in typed.addresses)
        } catch (_: InvalidEntry) {
            false
        }
    }

    internal companion object {
        /** What the televisions call their platform in the keyring. The other devices import nothing for the household. */
        val TELEVISIONS = setOf("android-tv", "fire-tv")
    }
}
