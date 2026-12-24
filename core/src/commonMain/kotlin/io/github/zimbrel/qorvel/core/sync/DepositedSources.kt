package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.OpenedSource
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.listFileOf
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SOURCE_ACCESS
import io.github.zimbrel.qorvel.core.overlay.SOURCE_IMPORTER
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.refresh.ImportResult
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.core.sources.InvalidEntry
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** What became of a source that another device added. */
enum class DepositOutcome {
    /** Its list is here, and the household is told of it. */
    PUBLISHED,

    /** Another device read and told it: this one asked nothing. */
    PUBLISHED_ELSEWHERE,

    /** Another television may be at it now. */
    WAITS_ITS_TURN,

    /** Something plays, which comes first. The other sources wait too. */
    GIVES_WAY,

    /** What came is not what this device would have made of something typed, or a part is missing: nothing was asked. */
    REFUSED,

    /** It gave no list and is left alone for now, or gave none this time. The source keeps why, as for any other. */
    NOT_IMPORTED,

    /** Its list is here, but not told yet: the next call tells it, without asking the provider again. */
    NOT_PUBLISHED,
}

/** The [outcomes] by source, and [again], when this device has its turn for one of those that wait; null when none does. */
class DepositedRun(val outcomes: Map<String, DepositOutcome>, val again: Instant?)

/**
 * Imports, on a television, the sources that were added on another device, a site that may not ask a provider above all, then publishes their lists.
 *
 * Nothing starts it but its caller, in the coroutine of an open app, and nothing calls it as long as nothing is exchanged. The provider is asked through
 * the one [importer] of the app, with its limits and its pauses, one source at a time, and only once what came passed the checks of what is typed here.
 *
 * One television does it for the household ([ImportTurns]), and the others ask nothing once its list was told. They have the names of the channels then, not
 * their addresses, which no published list has: each reads the source for itself at its regular refresh, or when the viewer asks for it.
 *
 * @param unlessPlaying runs what it is given unless something plays here, and stops it as soon as something does: false then.
 * @param ioContext where the database is read, which nobody waits for: behind the screen.
 */
class DepositedSources(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val registry: SourceRegistry,
    private val importer: SourceImporter,
    private val classifier: ChannelClassifier,
    private val publisher: SourceIndexPublisher,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val unlessPlaying: suspend (suspend () -> Unit) -> Boolean,
) {
    private val tables = SharedTables(database)
    private val alone = Mutex()

    /** Does what this device may do now. A source that fails does not keep the next one from its turn; only the app going behind another ends the call. */
    suspend fun importWaiting(): DepositedRun = alone.withLock {
        val outcomes = LinkedHashMap<String, DepositOutcome>()
        var again: Instant? = null
        val (own, televisions) = household.open()?.use { vault ->
            "${vault.author}" to vault.keyring.body.devices.filter { it.isActive && it.platform in TELEVISIONS }.mapTo(HashSet()) { "${it.identifier}" }
        } ?: return@withLock DepositedRun(outcomes, again)
        if (own !in televisions) return@withLock DepositedRun(outcomes, again)
        for (source in registry.all()) {
            val deposit = withContext(ioContext) { database.transactionWithResult { depositOf(source, own) } } ?: continue
            val outcome = if (deposit.isRead) publishRead(source.id) else {
                val now = clock.now()
                val turn = ImportTurns(own, televisions, deposit.importer).next(deposit.addedAt, now)
                if (deposit.isToldElsewhere) {
                    DepositOutcome.PUBLISHED_ELSEWHERE
                } else if (turn > now) {
                    again = listOfNotNull(again, turn).min()
                    DepositOutcome.WAITS_ITS_TURN
                } else {
                    import(source.id)
                }
            }
            outcomes[source.id] = outcome
            if (outcome == DepositOutcome.GIVES_WAY) break
        }
        DepositedRun(outcomes, again)
    }

    /** [isRead]: its list is here, and nobody was told of it. [isToldElsewhere]: another device told the list of what the source is now. */
    private class Deposit(val isRead: Boolean, val isToldElsewhere: Boolean, val importer: String?, val addedAt: Instant)

    /** Null for a source that this device added or changed itself, which its screens import, and for one with nothing left to do. */
    private fun depositOf(source: Source, own: String): Deposit? {
        if (tables.isUntold(source.id)) return null
        val fields = fieldsOf(SharedRecord.Source(source.id))
        val file = if (database.listFileOf(source.id) != null) fieldsOf(SharedRecord.SourceFile(source.id)).values.maxOfOrNull { it.hlc } else null
        val addedAt = listOfNotNull(fields[SOURCE_ACCESS]?.hlc, file).maxOrNull() ?: return null
        if (addedAt.isOf(own)) return null
        // Told before the source had its address of now, a list is that of another one. A new address that gives the same list is not told again: each
        // television then asks once.
        val told = fieldsOf(SharedRecord.SourceIndex(source.id)).values.maxOfOrNull { it.hlc }?.takeIf { it > addedAt }
        if (source.last_refreshed_at != null && told != null) return null
        return Deposit(
            isRead = source.last_refreshed_at != null,
            isToldElsewhere = told != null && !told.isOf(own),
            importer = (fields[SOURCE_IMPORTER]?.value as? OverlayValue.Text)?.value,
            addedAt = Instant.fromEpochMilliseconds(addedAt.physicalMillis),
        )
    }

    private fun fieldsOf(record: SharedRecord): Map<String, OverlayField> =
        database.overlayFieldQueries.selectByRecord(record.encode()).executeAsList().map { it.toField() }.associateBy { it.field }

    /** A clock names its device by a UUID, a keyring by the same digits alone. */
    private fun Hlc.isOf(device: String) = deviceId.replace("-", "") == device

    private suspend fun import(sourceId: String): DepositOutcome {
        if (registry.open(sourceId)?.isAsTyped() != true) return DepositOutcome.REFUSED
        var outcome = DepositOutcome.NOT_IMPORTED
        val ran = unlessPlaying {
            val result = attempt { importer.importFirst(sourceId) }
            if (result is ImportResult.Imported) outcome = publish(sourceId)
        }
        return if (ran) outcome else DepositOutcome.GIVES_WAY
    }

    /** The storage failed, or something played, right after the import. */
    private suspend fun publishRead(sourceId: String): DepositOutcome {
        var outcome = DepositOutcome.NOT_PUBLISHED
        return if (unlessPlaying { outcome = publish(sourceId) }) outcome else DepositOutcome.GIVES_WAY
    }

    private suspend fun publish(sourceId: String): DepositOutcome {
        val told = attempt {
            classifier.classifyDue()
            publisher.publish(sourceId)
        }
        return if (told == IndexOutcome.PUBLISHED || told == IndexOutcome.UNCHANGED) DepositOutcome.PUBLISHED else DepositOutcome.NOT_PUBLISHED
    }

    /** Null when [step] failed, which the importer keeps the reason of. Nothing of the failure goes further: it may be of another source than the next one. */
    private suspend fun <T : Any> attempt(step: suspend () -> T?): T? = try {
        step()
    } catch (e: CancellationException) {
        throw e
    } catch (e: NetException.Behind) {
        throw e
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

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
