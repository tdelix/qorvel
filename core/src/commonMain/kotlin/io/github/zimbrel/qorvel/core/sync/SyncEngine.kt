package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Where the exchange with the storage stands. */
enum class SyncState {
    /** Nobody runs it, or there is no vault that this device can open. */
    STOPPED,
    EXCHANGING,

    /** All that was to be sent and read is. */
    UP_TO_DATE,

    /** The storage does not answer, or refuses: it is asked again later. What waits is kept. */
    WAITING,

    /** The clock of this device is wrong: nothing is written until it is set. */
    WRONG_CLOCK,

    /** The devices of the vault changed: nothing goes on until this one has read the new keyring. */
    KEYRING_BEHIND,
}

/**
 * Exchanges the changes of this device with those of the others, through a storage that reads none of them.
 *
 * It works only as long as someone is in [run], in the coroutine that called it: nothing is left once that one is cancelled, and nothing starts by
 * itself. Everything is done in turn, one request at a time. What stops in the middle is done again: an entry sent twice is there once, and one read
 * twice changes nothing.
 *
 * @param ioContext where the database is read and written and the entries are opened: never the main thread, nor what the viewer waits for.
 */
class SyncEngine(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val storage: JournalStorage,
    secrets: SecretVault,
    registry: SourceRegistry,
    guides: GuideStore,
    clock: HybridLogicalClock,
    private val guard: AuthorClockGuard,
    settings: OwnSettingStore,
    deviceName: String,
    wall: Clock,
    private val ioContext: CoroutineContext,
) {
    private val journal = ChangeJournal(database, household, secrets, clock, guard, settings, deviceName, ioContext)
    private val changes = ReceivedChanges(database, secrets, registry, guides, ProfileStore(database, wall), settings, deviceName, ioContext)
    private val reception = JournalReception(database, changes, clock, wall, ioContext)
    private val running = Mutex()
    private var isSettled = false
    private val _state = MutableStateFlow(SyncState.STOPPED)
    val state: StateFlow<SyncState> = _state.asStateFlow()
    val warnings: StateFlow<Set<JournalWarning>> = reception.warnings

    /** How an exchange ended, and how long the storage asked to be left alone. */
    private class Outcome(val state: SyncState, val retryAfter: Duration = Duration.ZERO)

    /**
     * Exchanges with the storage at once, then each time something changes here or there, until it is cancelled; returns only when there is no vault to
     * open. Changes made together are sent together: they wait for [GROUPING]. After a failure it waits for [FIRST_WAIT], twice as long each time up
     * to [LONGEST_WAIT], whatever changes meanwhile. A second call waits for the end of the first.
     */
    suspend fun run(): Unit = running.withLock {
        try {
            coroutineScope {
                val wakes = Channel<Unit>(Channel.CONFLATED)
                launch { storage.changes().collect { wakes.trySend(Unit) } }
                launch { toTell().collect { wakes.trySend(Unit) } }
                exchangeUntilClosed(wakes)
                coroutineContext.job.cancelChildren()
            }
        } finally {
            _state.value = SyncState.STOPPED
        }
    }

    private suspend fun exchangeUntilClosed(wakes: ReceiveChannel<Unit>) {
        var wait = FIRST_WAIT
        while (true) {
            _state.value = SyncState.EXCHANGING
            val outcome = exchangeOrFail()
            _state.value = outcome.state
            when (outcome.state) {
                SyncState.STOPPED -> return
                SyncState.UP_TO_DATE -> {
                    wait = FIRST_WAIT
                    wakes.receive()
                    delay(GROUPING)
                    wakes.tryReceive()
                }
                else -> {
                    delay(maxOf(wait, outcome.retryAfter))
                    wait = minOf(wait * 2, LONGEST_WAIT)
                }
            }
        }
    }

    private suspend fun exchangeOrFail(): Outcome = try {
        Outcome(exchange())
    } catch (e: CancellationException) {
        // A request that took too long is a failure like another.
        currentCoroutineContext().ensureActive()
        Outcome(SyncState.WAITING)
    } catch (e: Exception) {
        isSettled = false
        Outcome(SyncState.WAITING, (e as? StorageException)?.retryAfter ?: Duration.ZERO)
    }

    /** Reads first: what is sent then comes after what the others did, and loses its place when it is older. */
    private suspend fun exchange(): SyncState {
        val vault = household.open() ?: return SyncState.STOPPED
        return vault.use {
            if (!isSettled) {
                changes.settle()
                isSettled = true
            }
            readAll(it)?.let { stopped -> return stopped }
            val outcome = journal.sealWaiting()
            sendSealed()
            when (outcome) {
                SealOutcome.DONE -> SyncState.UP_TO_DATE
                SealOutcome.CLOCK_REFUSED -> SyncState.WRONG_CLOCK
                SealOutcome.NO_VAULT -> SyncState.STOPPED
            }
        }
    }

    /** Null once everything is read; what prevents it otherwise. */
    private suspend fun readAll(vault: OpenedVault): SyncState? {
        do {
            val position = reception.position(storage.id)
            val page = try {
                asking { storage.readSince(position, ENTRIES_AT_ONCE) }
            } catch (e: StorageException) {
                if (!e.isPositionUnknown || position == null) throw e
                reception.forgetPosition(storage.id)
                asking { storage.readSince(null, ENTRIES_AT_ONCE) }
            }
            if (page.position == position) {
                // It would be asked the same thing again and again.
                if (page.hasMore) throw StorageException()
                return null
            }
            when (receive(page, vault)) {
                Reception.DONE -> Unit
                Reception.KEYRING_BEHIND -> return SyncState.KEYRING_BEHIND
                Reception.CLOCK_REFUSED -> return SyncState.WRONG_CLOCK
            }
        } while (page.hasMore)
        return null
    }

    private suspend fun receive(page: JournalPage, vault: OpenedVault): Reception {
        val received = reception.receive(page.entries, storage.id, page.position, vault, isKeyringLast = false)
        if (received != Reception.KEYRING_BEHIND || asking { storage.keyringVersion() } > vault.keyring.version) return received
        return reception.receive(page.entries, storage.id, page.position, vault, isKeyringLast = true)
    }

    private suspend fun sendSealed() {
        while (true) {
            val entries = journal.sealed(ENTRIES_AT_ONCE.toLong())
            if (entries.isEmpty()) return
            asking { storage.append(entries.map { it.bytes }) }
            journal.forget(entries)
        }
    }

    /** Runs [request], and has the clock of this device measured by the answer, a refusal included. */
    private suspend fun <T> asking(request: suspend () -> T): T {
        val before = storage.lastContact
        try {
            return request()
        } finally {
            storage.lastContact?.takeIf { it !== before }?.let { guard.observe(it.date, it.receivedAt) }
        }
    }

    /** Emits when there is something new to tell: a change, or the first import of a source, whose changes wait for it. */
    private fun toTell(): Flow<Unit> {
        val last = database.outboxQueries.selectLastWaiting()
        val sources = database.sourceQueries.selectAll()
        val tables = SharedTables(database)
        return merge(last.changes(), sources.changes()).map {
            last.executeAsOneOrNull()?.let { id -> id to sources.executeAsList().map { it.id }.filter(tables::isUntold) }
        }.distinctUntilChanged().filter { it != null }.map { }.flowOn(ioContext)
    }

    internal companion object {
        val GROUPING = 500.milliseconds
        val FIRST_WAIT = 2.seconds
        val LONGEST_WAIT = 120.seconds

        /** 20 of the longest ones hold in a request, and in the memory of a small box. */
        const val ENTRIES_AT_ONCE = 20
    }
}
