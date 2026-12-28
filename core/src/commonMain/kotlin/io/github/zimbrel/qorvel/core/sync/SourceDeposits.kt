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

    /** What the household calls this device. */
    internal val own: String get() = household.deviceName

    /** [isRead]: its list is here, and nobody was told of it. [isToldElsewhere]: another device told the list of what the source is now. */
    internal class Deposit(val isRead: Boolean, val isToldElsewhere: Boolean, val importer: String?, val addedAt: Instant)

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
            isToldElsewhere = told != null && !told.isOwn(),
            importer = (fieldsOf(SharedRecord.Source(source.id))[SOURCE_IMPORTER]?.value as? OverlayValue.Text)?.value,
            addedAt = Instant.fromEpochMilliseconds(addedAt.physicalMillis),
        )
    }

    /** Whether [source] is one that [DepositedSources] alone imports here for now: its list was neither read on this television nor told by another device. */
    internal suspend fun awaitsItsTurn(source: Source): Boolean {
        val deposit = of(source) ?: return false
        return !deposit.isRead && !deposit.isToldElsewhere && televisions() != null
    }

    /** Whether [source] came from another device, is not read here as it is now, and is either for [DepositedSources] or refused: it is not for a launch to ask for it. */
    internal suspend fun isLeftAlone(source: Source): Boolean {
        if (source.last_refreshed_at != null || !withContext(ioContext) { database.transactionWithResult { receivedAt(source.id) != null } }) return false
        return source.failure != null || source.shrunk_to != null || awaitsItsTurn(source)
    }

    /** Whether what came of the source [opened] is not what this device would have made of something typed, or lacks a part. Its provider is not to be asked. */
    suspend fun isRefused(opened: OpenedSource): Boolean =
        withContext(ioContext) { database.transactionWithResult { receivedAt(opened.source.id) != null } } && !opened.isAsTyped()

    /** When another device gave the source its address or its file of now, null when this one did. */
    private fun receivedAt(sourceId: String): Hlc? {
        val file = if (database.listFileOf(sourceId) != null) fieldsOf(SharedRecord.SourceFile(sourceId)).values.maxOfOrNull { it.hlc } else null
        return listOfNotNull(fieldsOf(SharedRecord.Source(sourceId))[SOURCE_ACCESS]?.hlc, file).maxOrNull()?.takeIf { !it.isOwn() }
    }

    private fun fieldsOf(record: SharedRecord): Map<String, OverlayField> =
        database.overlayFieldQueries.selectByRecord(record.encode()).executeAsList().map { it.toField() }.associateBy { it.field }

    /** A clock names its device by a UUID, a keyring by the same digits alone. */
    private fun Hlc.isOwn() = deviceId.replace("-", "") == own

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
