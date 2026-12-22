package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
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

    /**
     * The devices or the key of the vault changed, and this device has not the keyring that says so: it did not come, does not follow from the one held
     * here, or leaves this device out. Nothing is read or written until it is there.
     */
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
    storage: JournalStorage,
    private val journal: ChangeJournal,
    receiver: RecordReceiver,
    guides: GuideStore,
    guard: AuthorClockGuard,
    secrets: SecretVault,
    wall: Clock,
    private val ioContext: CoroutineContext,
    settings: SettingRegistry = SettingRegistry.ALL,
) {
    private val storage = MeasuringStorage(storage, guard)
    private val noted = JournalWarnings()
    private val reception = JournalReception(database, receiver, guides, wall, ioContext, noted)
    private val snapshots = Snapshots(database, this.storage, receiver, SharedStateReader(database, secrets, settings, ioContext), noted, wall, ioContext)
    private val follower = KeyringFollower(household, this.storage)
    private val removals = PendingRemovals(database, wall, ioContext)
    private val running = Mutex()

    /** Those that the storage refuses from now on. */
    private val dropped = mutableSetOf<Identifier>()

    /** False once a snapshot could not be published: it is for the next time that the app runs. */
    private var isPublishing = true

    private val _state = MutableStateFlow(SyncState.STOPPED)
    val state: StateFlow<SyncState> = _state.asStateFlow()
    val warnings: StateFlow<Set<JournalWarning>> = reception.warnings

    /** The devices that [revoke] was asked for and that still have their place, named as in the list of the devices. */
    val leaving: Flow<Set<String>> = removals.all.map { devices -> devices.mapTo(LinkedHashSet()) { "$it" } }

    /**
     * Takes [devices] out of the vault, named as in the list of its devices: they read nothing of what is sent from then on, whether it was changed before
     * or after. It is done by the exchanges that follow, as soon as the storage answers, by the next launches of the app if need be: [leaving] tells
     * those that are still in it. This device does not take itself out.
     */
    suspend fun revoke(devices: Set<String>) = removals.add(devices.mapTo(LinkedHashSet()) { requireNotNull(Identifier.parse(it)) { "not a device" } })

    /** How an exchange ended, and how long the storage asked to be left alone. */
    private class Outcome(val state: SyncState, val retryAfter: Duration = Duration.ZERO)

    /**
     * Exchanges with the storage at once, then each time something changes here or there, until it is cancelled; returns only when there is no vault to
     * open. Changes made together are sent together: they wait for [GROUPING]. After a failure it waits for [FIRST_WAIT], twice as long each time up
     * to [LONGEST_WAIT], whatever changes meanwhile. A second call waits for the end of the first.
     */
    suspend fun run(): Unit = running.withLock {
        isPublishing = true
        try {
            coroutineScope {
                val wakes = Channel<Unit>(Channel.CONFLATED)
                launch { storage.changes().collect { wakes.trySend(Unit) } }
                launch { toTell().collect { wakes.trySend(Unit) } }
                launch { removals.all.filter { it.isNotEmpty() }.collect { wakes.trySend(Unit) } }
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
        Outcome(SyncState.WAITING, (e as? StorageException)?.retryAfter ?: Duration.ZERO)
    }

    /** The keyring that the exchange is made with is not in force any more: what was read stays, and the rest is to be done with the next one. */
    private class KeyringChanged : Exception()

    private suspend fun exchange(): SyncState {
        repeat(KEYRINGS_AT_ONCE) {
            try {
                return exchangeUnderOneKeyring()
            } catch (_: KeyringChanged) {
                // Again, from the one that came.
            }
        }
        return SyncState.WAITING
    }

    /** Reads first: what is sent then comes after what the others did, and loses its place when it is older. */
    private suspend fun exchangeUnderOneKeyring(): SyncState {
        val vault = household.open() ?: return SyncState.STOPPED
        return vault.use {
            val removed = removals.current()
            drop(removed - it.author)
            when (follower.follow(it.keyring)) {
                Following.IN_FORCE -> Unit
                Following.MOVED -> throw KeyringChanged()
                Following.APART -> return SyncState.KEYRING_BEHIND
            }
            readAll(it)?.let { stopped -> return stopped }
            reception.settle()
            if (remove(removed, it)) throw KeyringChanged()
            val outcome = journal.sealWaiting()
            sendSealed(it)
            if (outcome == SealOutcome.DONE) publishSnapshot(it)
            when (outcome) {
                SealOutcome.DONE -> SyncState.UP_TO_DATE
                SealOutcome.CLOCK_REFUSED -> SyncState.WRONG_CLOCK
                SealOutcome.NO_VAULT -> SyncState.STOPPED
            }
        }
    }

    /** Has the storage refuse [devices] at once: one that still writes there could put anything in the place of the keyring that is to come. */
    private suspend fun drop(devices: Set<Identifier>) = (devices - dropped).forEach {
        storage.dropDevice("$it")
        dropped += it
    }

    /**
     * Takes [devices] out of the vault, once all that they told is read, and before anything more is sent. False when none of them is in it any more. The
     * storage has the new keyring before this device does: whatever stops the app between the two, the next exchange takes it from there.
     */
    private suspend fun remove(devices: Set<Identifier>, vault: OpenedVault): Boolean {
        val leaving = vault.keyring.body.devices.filter { it.isActive && it.identifier != vault.author }.mapTo(HashSet()) { it.identifier }.also { it.retainAll(devices) }
        if (leaving.isEmpty()) {
            if (devices.isNotEmpty()) removals.remove(devices)
            return false
        }
        val next = household.without(leaving, vault.keyring) ?: return true
        if (storage.replaceKeyring(vault.keyring.version, next) && household.follow(next)) {
            // What stands for the journal is to be under the new key at once.
            isPublishing = true
        }
        return true
    }

    /**
     * Null once everything is read; what prevents it otherwise. The latest snapshot goes first when nothing is read yet, or nothing was for long: the
     * journal then goes on from it. It otherwise comes last, for what it stands for may be gone from the journal.
     */
    private suspend fun readAll(vault: OpenedVault): SyncState? {
        val isAway = snapshots.wasAway()
        var isForgotten = false
        while (true) {
            val position = reception.position(storage.id)
            val page = try {
                storage.readSince(position, ENTRIES_AT_ONCE)
            } catch (e: StorageException) {
                // Once: the position of its snapshot may be unknown too.
                if (!e.isPositionUnknown || position == null || isForgotten) throw e
                isForgotten = true
                reception.forgetPosition(storage.id)
                continue
            }
            if (position == null || isAway) {
                when (val use = take(page.snapshot, vault, isAway)) {
                    SnapshotUse.DONE -> Unit
                    SnapshotUse.STARTED_FROM -> continue
                    else -> return use.stopped()
                }
            }
            if (page.position != position) {
                receive(page, vault).stopped()?.let { return it }
            } else if (page.hasMore) {
                // It would be asked the same thing again and again.
                throw StorageException()
            }
            if (page.hasMore) continue
            take(page.snapshot, vault, isAway).stopped()?.let { return it }
            reception.noteEnd(storage.id, vault)
            return null
        }
    }

    private suspend fun receive(page: JournalPage, vault: OpenedVault): Reception {
        val received = reception.receive(page.entries, storage.id, page.position, vault, isKeyringLast = false)
        if (received != Reception.KEYRING_BEHIND) return received
        checkInForce(vault)
        // Nobody has a later one: whoever wrote it is not of the household.
        return reception.receive(page.entries, storage.id, page.position, vault, isKeyringLast = true)
    }

    private suspend fun take(snapshot: StoredSnapshot?, vault: OpenedVault, isAway: Boolean): SnapshotUse {
        if (snapshot == null) return SnapshotUse.DONE
        val use = snapshots.take(snapshot, vault, isAway, isKeyringLast = false)
        if (use != SnapshotUse.KEYRING_BEHIND) return use
        checkInForce(vault)
        return snapshots.take(snapshot, vault, isAway, isKeyringLast = true)
    }

    private fun Reception.stopped(): SyncState? = when (this) {
        Reception.DONE -> null
        Reception.KEYRING_BEHIND -> SyncState.KEYRING_BEHIND
        Reception.CLOCK_REFUSED -> SyncState.WRONG_CLOCK
    }

    private fun SnapshotUse.stopped(): SyncState? = when (this) {
        SnapshotUse.DONE, SnapshotUse.STARTED_FROM -> null
        SnapshotUse.KEYRING_BEHIND -> SyncState.KEYRING_BEHIND
        SnapshotUse.CLOCK_REFUSED -> SyncState.WRONG_CLOCK
    }

    /** Everything is exchanged already: a failure here is none of the exchange. */
    private suspend fun publishSnapshot(vault: OpenedVault) {
        if (!isPublishing) return
        try {
            snapshots.publishIfDue(vault) { checkInForce(vault) }
        } catch (e: KeyringChanged) {
            throw e
        } catch (_: Exception) {
            // A request that took too long is a failure like another.
            currentCoroutineContext().ensureActive()
            isPublishing = false
        }
    }

    private suspend fun checkInForce(vault: OpenedVault) {
        if (!follower.isInForce(vault.keyring)) throw KeyringChanged()
    }

    private suspend fun sendSealed(vault: OpenedVault) {
        while (true) {
            val entries = journal.sealed(ENTRIES_AT_ONCE.toLong())
            if (entries.isEmpty()) return
            // Whoever lost its place since the reading knows the key of these.
            checkInForce(vault)
            storage.append(entries.map { it.bytes })
            journal.forget(entries)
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

        /** How often an exchange starts again at once for a keyring that came during it. */
        const val KEYRINGS_AT_ONCE = 3

        /** 20 of the longest ones hold in a request, and in the memory of a small box. */
        const val ENTRIES_AT_ONCE = 20
    }
}

/** Has the clock of this device measured by each answer of [storage], a refusal included. */
private class MeasuringStorage(private val storage: JournalStorage, private val guard: AuthorClockGuard) : JournalStorage by storage {
    override suspend fun append(entries: List<ByteArray>) = asking { storage.append(entries) }

    override suspend fun readSince(position: String?, limit: Int) = asking { storage.readSince(position, limit) }

    override suspend fun readAttachment(id: String) = asking { storage.readAttachment(id) }

    override suspend fun publishSnapshot(snapshot: StoredSnapshot, id: String, attachment: ByteArray) = asking { storage.publishSnapshot(snapshot, id, attachment) }

    override suspend fun keyring() = asking { storage.keyring() }

    override suspend fun keyringsOf(version: Long) = asking { storage.keyringsOf(version) }

    override suspend fun replaceKeyring(expected: Long, next: ByteArray) = asking { storage.replaceKeyring(expected, next) }

    override suspend fun dropDevice(id: String) = asking { storage.dropDevice(id) }

    private suspend fun <T> asking(request: suspend () -> T): T {
        val before = storage.lastContact
        try {
            return request()
        } finally {
            storage.lastContact?.takeIf { it !== before }?.let { guard.observe(it.date, it.receivedAt) }
        }
    }
}
