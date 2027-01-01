package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.AcceptedGuest
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.MAX_DEVICES_BY_DEVICE
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.MOST_STATE_BYTES
import io.github.zimbrel.qorvel.core.crypto.PairingKeys
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.publicKeys
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.CorrectedTime
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.profile.ChildrenHeldBefore
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.DeviceSettingExchange
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import io.github.zimbrel.qorvel.core.vault.WordsFault
import io.github.zimbrel.qorvel.core.vault.fault
import kotlinx.coroutines.awaitCancellation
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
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

    /** What is left to read is long, and comes once nothing plays. What is done here is sent meanwhile. */
    YIELDING,

    /** All that was to be sent and read is. */
    UP_TO_DATE,

    /** The storage does not answer, or refuses: it is asked again later. What waits is kept. */
    WAITING,

    /** The clock of this device and that of the storage are too far apart, and nothing tells which one is wrong: nothing is written until they agree. */
    WRONG_CLOCK,

    /**
     * The devices or the key of the vault changed, and this device has not the keyring that says so: it did not come, does not follow from the one held
     * here, or leaves this device out ([SyncEngine.issue]). Nothing is read or written until it is there.
     */
    KEYRING_BEHIND,

    /**
     * The storage does not know this device any more, as it said several times in a row. It is not asked again before the next [SyncEngine.run], and nothing else
     * is done by itself: what this device holds stays, and it takes a place in the vault again if its user says so.
     */
    REFUSED,
}

/**
 * Exchanges the changes of this device with those of the others, through a storage that reads none of them.
 *
 * It works only as long as someone is in [run], in the coroutine that called it: nothing is left once that one is cancelled, and nothing starts by
 * itself. Everything is done in turn, one request at a time. What stops in the middle is done again: an entry sent twice is there once, and one read
 * twice changes nothing.
 *
 * @param appVersion another one may read what this one refuses: the journal is then read again, once.
 * @param device what tells the settings of this device to the others and applies theirs; without one, they stay as they are.
 * @param viewing what the viewer watches, now then as it changes, without an end: nothing is asked of the storage while it opens, nor what is long while it plays ([YieldingStorage]), but for the first reading of the storage, which its user waits for ([FirstReading]).
 * @param ioContext where the database is read and written and the entries are opened: never the main thread, nor what the viewer waits for.
 */
class SyncEngine(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    storage: JournalStorage,
    private val journal: ChangeJournal,
    receiver: RecordReceiver,
    guides: GuideStore,
    private val guard: AuthorClockGuard,
    secrets: SecretVault,
    wall: Clock,
    private val ioContext: CoroutineContext,
    appVersion: String,
    settings: SettingRegistry = SettingRegistry.ALL,
    private val device: DeviceSettingExchange? = null,
    private val viewing: Flow<Viewing> = MutableStateFlow(Viewing.NOTHING),
    private val isListPerSource: Boolean = IS_LIST_PER_SOURCE,
) {
    private val yielding = YieldingStorage(storage, viewing)
    private val storage = MeasuringStorage(yielding, guard)
    private val noted = JournalWarnings()
    private val time = CorrectedTime(wall, guard)
    private val readAgain = ReadAgain(database, storage.id)
    private val refusals = RefusedEntries(database, appVersion)
    private val firstReading = FirstReading(database, storage.id)
    private val reception = JournalReception(database, receiver, guides, time, ioContext, noted, readAgain, refusals)
    private val snapshots = Snapshots(database, this.storage, receiver, SharedStateReader(database, secrets, settings, ioContext), noted, time, readAgain, refusals, ioContext)
    private val follower = KeyringFollower(household, this.storage, journal)
    private val removals = PendingRemovals(database, wall, ioContext)
    private val cutOff = CutOffDevices(database, wall)
    private val takenOutHere = TakenOutHere(database, wall)
    private val running = Mutex()

    /** Those that the storage refuses from now on. */
    private val dropped = mutableSetOf<Identifier>()

    /** False once a snapshot could not be published: it is for the next time that the app runs. */
    private var isPublishing = true

    /** Whether this launch of the app told how large the shared state is. */
    private var isWeighed = false

    /** How large it was when no snapshot could hold it, null when one can or none was tried. */
    private var tooLarge: Long? = null

    /** A snapshot is due, and waits until nothing plays. */
    private val isPublicationDue = MutableStateFlow(false)

    /** The journal is being read from its beginning, on from a snapshot, or by more than a few pages, which takes long: it goes on when nothing plays. */
    private var isReadingAll = false

    /** Whether the last exchange left nothing to read. */
    private var hasCaughtUp = false

    /** What is received now was told since the last exchange, which is not long ago; not what was waiting, however much of it there is. */
    @Volatile
    var isHearingNews = false
        private set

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
    suspend fun revoke(devices: Set<String>) {
        removals.add(devices.mapTo(LinkedHashSet()) { requireNotNull(Identifier.parse(it)) { "not a device" } })
        // The storage may be there again since it was left alone.
        askAgain()
    }

    private val _issue = MutableStateFlow<KeyringIssue?>(null)

    /** What the user has to settle for the exchanges to go on, as the last one found it. */
    val issue: StateFlow<KeyringIssue?> = _issue.asStateFlow()

    /** One at a time: what runs there talks to the storage. */
    private val exchanging = Mutex()

    /** The user settled an [issue], or [askAgain]: whatever the exchanges wait for, they go on. */
    private val settled = Channel<Unit>(Channel.CONFLATED)

    /** Whatever the storage failed for may be over, this device being on another network for instance: it is asked at once, not at the end of the wait. */
    fun askAgain() {
        storage.askAgain()
        settled.trySend(Unit)
    }

    /** The user agrees that the devices of [issue], a [KeyringIssue.Kind.RETURNED], are back in the vault: `HouseholdDevices.allow` asks first who does. */
    internal fun allow(issue: KeyringIssue) {
        follower.allowed = requireNotNull(issue.keyring) { "nothing to agree to" }
        settled.trySend(Unit)
    }

    /**
     * Takes the vault back with its 24 [words], as typed, whatever a device in the wrong hands wrote in it: they sign, on top of the last keyring that this
     * device and the storage have in common, one that sets the others aside, with a new key. Whoever wrote these loses its place if it took that of this
     * device or of another one, and those it let in are gone with it. The devices [without] lose theirs too, named as in the list. With what [lookBeforeTakingBack]
     * has [seen], those alone lose theirs, and nothing is done when the storage or this device has other keyrings since.
     *
     * [publish] gives the storage the keyring to put in force after that of a version, with the right that the words give: it alone may set aside those that
     * came since. The one it is to find in force is that of the hash it is given: another one that came meanwhile is not set aside unseen. False from it, or anything it throws, changes nothing here, but the storage may refuse already those that were to leave: one that still wrote there could put its own keyring in the place of this one. A device taken back is out for those that took the other branch, until their user agrees.
     */
    suspend fun takeBack(words: String, without: Set<String> = emptySet(), seen: DevicesAtStake? = null, publish: suspend (expected: Long, inForce: ByteArray, next: ByteArray) -> Boolean): TakeBackOutcome {
        val typed = RecoveryCode.read(words)
        if (typed !is RecoveryCode.Reading.Valid) return TakeBackOutcome.WrongWords(checkNotNull(typed.fault()))
        return keysOf(typed).use { exchanging.withLock { takeBack(it, without, seen, publish) } }.also { if (it == TakeBackOutcome.Taken) settled.trySend(Unit) }
    }

    /** What [takeBack] would do with the same [words], for the user to look at the devices first. Nothing is written, here nor on the storage. */
    suspend fun lookBeforeTakingBack(words: String): TakeBackReading {
        val typed = RecoveryCode.read(words)
        if (typed !is RecoveryCode.Reading.Valid) return TakeBackReading.Refused(TakeBackOutcome.WrongWords(checkNotNull(typed.fault())))
        return keysOf(typed).use { keys ->
            exchanging.withLock {
                // The user is there, and waits.
                storage.askAgain()
                val vault = household.open() ?: return TakeBackReading.Refused(TakeBackOutcome.NoVault)
                vault.use {
                    val last = storage.keyring()
                    if (last.bytes.contentEquals(vault.keyring.bytes)) return TakeBackReading.Refused(TakeBackOutcome.NothingToTake)
                    follower.forkOf(vault, last).use { fork ->
                        if (keys.publicKeys().sameAs(fork.common.body.recovery)) TakeBackReading.Found(atStake(vault, fork, last)) else TakeBackReading.Refused(TakeBackOutcome.OtherWords)
                    }
                }
            }
        }
    }

    private suspend fun atStake(vault: OpenedVault, fork: KeyringFork, last: StoredKeyring): DevicesAtStake {
        val id = "${fork.common.vault}"
        val (cut, mayBeCut, takenOut) = withContext(ioContext) { Triple(cutOff.of(id), cutOff.doubtful(id), takenOutHere.of(id).keys) }
        return fork.atStake(vault, sha256(last.bytes), removals.current(), takenOut, cut, mayBeCut)
    }

    private suspend fun keysOf(typed: RecoveryCode.Reading.Valid): RecoveryKeys = withContext(ioContext) {
        Libsodium.load()
        typed.entropy.use(RecoveryKeys::of)
    }

    private suspend fun takeBack(words: RecoveryKeys, without: Set<String>, seen: DevicesAtStake?, publish: suspend (Long, ByteArray, ByteArray) -> Boolean): TakeBackOutcome {
        storage.askAgain()
        val vault = household.open() ?: return TakeBackOutcome.NoVault
        return vault.use {
            val last = storage.keyring()
            if (last.bytes.contentEquals(vault.keyring.bytes)) return TakeBackOutcome.NothingToTake
            follower.forkOf(vault, last).use { fork ->
                if (!words.publicKeys().sameAs(fork.common.body.recovery)) return TakeBackOutcome.OtherWords
                // Other devices than those that the user looked at: they are to be looked at first.
                if (seen != null && !(seen.common.contentEquals(fork.common.hash) && seen.inForce.contentEquals(sha256(last.bytes)))) return TakeBackOutcome.Refused
                val theirs = fork.theirs
                // Whoever looked at the devices had the answer to give for that one too.
                val isHostile = seen == null && theirs != null && (vault.author in theirs.revoked || fork.ours?.author in theirs.revoked)
                val leaving = without.mapNotNull(Identifier::parse) + listOfNotNull(theirs?.author.takeIf { isHostile })
                val expelled = fork.common.body.devices.filter { it.isActive && it.identifier in leaving && it.identifier != vault.author }.mapTo(LinkedHashSet()) { it.identifier }
                drop(fork.common.vault, expelled)
                val counters = withContext(ioContext) { database.transactionWithResult { JournalCounters(database).held() } }
                val devices = fork.common.body.devices.map { if (it.identifier in expelled) it.revoked(counters[it.identifier] ?: SeenCounters(0)) else it }
                val next = withContext(ioContext) { words.signingPair().use { fork.common.next(KeyringSigner(Identifier.RECOVERY, it.privateKey), devices, isKeyDoubtful = true) } }
                if (!publish(fork.common.version, sha256(last.bytes), next)) return TakeBackOutcome.Refused
                // Stopped before this, the next exchange takes it from the storage: what the words signed wins.
                follower.take(vault, fork, listOf(next))
                isPublishing = true
                TakeBackOutcome.Taken
            }
        }
    }

    /**
     * Lets [guest] in the vault, once the user said that both devices show the same code: it is in the keyring first, then [approve] has the storage give it
     * a token, against the hash of the one that it will show. It throws what the storage throws. Called again after that, it goes on from where it stopped: the
     * answer that was lost may be that of a storage that did what it was asked. [by] gives the PIN of an adult of this device, once one has any.
     */
    internal suspend fun admit(guest: AcceptedGuest, by: List<PinPass> = emptyList(), approve: suspend (device: String, enrolmentTokenHash: ByteArray) -> Unit): AdmitOutcome = exchanging.withLock {
        repeat(KEYRINGS_AT_ONCE) {
            val outcome = letIn(guest.device, by) ?: return@repeat
            if (outcome == AdmitOutcome.ADMITTED) approve("${guest.device.identifier}", guest.enrolmentTokenHash)
            return outcome
        }
        AdmitOutcome.CHANGED
    }

    /** Null when the keyring changed meanwhile. */
    private suspend fun letIn(guest: KeyringDevice, by: List<PinPass>): AdmitOutcome? {
        val vault = household.open() ?: return AdmitOutcome.NO_VAULT
        return vault.use {
            when (val following = follower.follow(it)) {
                Following.InForce -> Unit
                Following.Moved -> return null
                is Following.Apart -> {
                    _issue.value = following.issue
                    return AdmitOutcome.KEYRING_BEHIND
                }
            }
            val devices = it.keyring.body.devices
            if (devices.any { known -> known.isActive && known.isSameAs(guest) }) return AdmitOutcome.ADMITTED
            val keys = PairingKeys(guest.identifier, guest.sealingKey, guest.signingKey)
            if (devices.any { known -> keys.overlaps(known.identifier, known.sealingKey, known.signingKey) }) return AdmitOutcome.KNOWN
            if (devices.size >= MAX_DEVICES_BY_DEVICE) return AdmitOutcome.FULL
            val next = household.including(guest, it.keyring) ?: return null
            // An adult may have got a PIN since the code was shown.
            if (!household.isInvitingGivenBy(by)) return AdmitOutcome.PIN_NEEDED
            // The storage has it before this device does, as for a removal.
            if (storage.replaceKeyring(it.keyring.version, next) && household.follow(next)) AdmitOutcome.ADMITTED else null
        }
    }

    private fun KeyringDevice.isSameAs(other: KeyringDevice) =
        identifier == other.identifier && addedBy == other.addedBy && sealingKey.contentEquals(other.sealingKey) && signingKey.contentEquals(other.signingKey)

    /** How many times someone asked for a whole exchange, and which of them the last one that ended well came after. */
    private val asked = MutableStateFlow(0L)
    private val answered = MutableStateFlow(0L)

    /** What the storage exchanged with is called. */
    internal val storageId: String get() = storage.id

    /**
     * Waits for an exchange that begins from now on and leaves nothing to send nor to read. One is asked for, but what the storage does not answer is asked again no
     * sooner for it: this waits for as long as it takes, or for ever once nobody is in [run].
     */
    suspend fun bringUpToDate() {
        val own = asked.updateAndGet { it + 1 }
        answered.first { it >= own }
    }

    /** How an exchange ended, and how long the storage asked to be left alone. */
    private class Outcome(val state: SyncState, val retryAfter: Duration = Duration.ZERO)

    /**
     * Exchanges with the storage at once, then each time something changes here or there, until it is cancelled; returns only when there is no vault to
     * open. Changes made together are sent together: they wait for [GROUPING]. After a failure it waits for [FIRST_WAIT], twice as long each time up
     * to [LONGEST_WAIT], whatever changes meanwhile. Once [SyncState.REFUSED] it asks for nothing more. A second call waits for the end of the first.
     */
    suspend fun run(): Unit = running.withLock {
        if (isListPerSource) onChildrenHeldBefore { note(it) }
        isPublishing = true
        isWeighed = false
        hasCaughtUp = false
        try {
            coroutineScope {
                val wakes = Channel<Unit>(Channel.CONFLATED)
                launch { storage.changes().collect { wakes.trySend(Unit) } }
                launch { storage.answersAgain.collect { settled.trySend(Unit) } }
                launch { toTell().collect { wakes.trySend(Unit) } }
                launch { asked.filter { it > answered.value }.collect { wakes.trySend(Unit) } }
                device?.let { launch { it.changes().collect { wakes.trySend(Unit) } } }
                launch { merge(removals.all.filter { it.isNotEmpty() }, removals.choices).collect { wakes.trySend(Unit) } }
                launch {
                    combine(viewing, isPublicationDue) { viewing, isDue -> isDue && viewing == Viewing.NOTHING }.filter { it }.collect {
                        isPublicationDue.value = false
                        wakes.trySend(Unit)
                    }
                }
                exchangeUntilClosed(wakes)
                coroutineContext.job.cancelChildren()
                if (_state.value == SyncState.REFUSED) awaitCancellation()
            }
        } finally {
            _state.value = SyncState.STOPPED
        }
    }

    private suspend fun exchangeUntilClosed(wakes: ReceiveChannel<Unit>) {
        var wait = FIRST_WAIT
        val kept = household.storage()
        var wasRefused = kept?.isRefused == true
        // The storage may have been put right since: it is asked once.
        storage.refusals = if (wasRefused) REFUSALS - 1 else 0
        while (true) {
            // What is left waits still, whatever is told meanwhile.
            if (!wasRefused && !(_state.value == SyncState.YIELDING && yielding.isAnythingPlaying())) _state.value = SyncState.EXCHANGING
            // Before the vault is opened: its keys would wait as well.
            yielding.awaitOpened()
            val askedBefore = asked.value
            val outcome = exchangeOrFail()
            hasCaughtUp = outcome?.state == SyncState.UP_TO_DATE
            if (outcome == null) {
                if (!wasRefused) _state.value = SyncState.YIELDING
                // What is done meanwhile is told all the same.
                val isNews = merge(viewing.filter { it == Viewing.NOTHING }.map { false }, wakes.receiveAsFlow().map { true }).first()
                if (isNews) delay(GROUPING)
                continue
            }
            if (outcome.state == SyncState.WAITING) {
                if (storage.refusals >= REFUSALS) {
                    kept?.let { household.noteTokenRefused(it.deviceToken, isRefused = true) }
                    _state.value = SyncState.REFUSED
                    return
                }
            } else if (outcome.state != SyncState.STOPPED) {
                wasRefused = false
                kept?.let { household.noteTokenRefused(it.deviceToken, isRefused = false) }
            }
            _state.value = if (wasRefused && outcome.state == SyncState.WAITING) SyncState.REFUSED else outcome.state
            when (outcome.state) {
                SyncState.STOPPED -> return
                SyncState.UP_TO_DATE -> {
                    answered.value = askedBefore
                    wait = FIRST_WAIT
                    wakes.receive()
                    delay(GROUPING)
                    wakes.tryReceive()
                }
                else -> {
                    val isSettled = withTimeoutOrNull(maxOf(wait, outcome.retryAfter)) { settled.receive() } != null
                    wait = if (isSettled) FIRST_WAIT else minOf(wait * 2, LONGEST_WAIT)
                }
            }
        }
    }

    /** Null when what is left is long, and something plays. */
    private suspend fun exchangeOrFail(): Outcome? = try {
        Outcome(exchanging.withLock { exchange() })
    } catch (e: CancellationException) {
        // A request that took too long is a failure like another.
        currentCoroutineContext().ensureActive()
        Outcome(SyncState.WAITING)
    } catch (_: GivesWay) {
        null
    } catch (e: Exception) {
        Outcome(SyncState.WAITING, (e as? StorageException)?.retryAfter ?: Duration.ZERO)
    }

    /** The keyring that the exchange is made with is not in force any more, or is not to be: what was read stays, and the rest is to be done with the next one. */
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
            drop(it.keyring.vault, removed - it.author)
            val following = follower.follow(it)
            _issue.value = (following as? Following.Apart)?.issue
            when (following) {
                // What was said of the devices to take the vault back, or to join it again, holds from here on whatever became of that.
                Following.InForce -> if (removals.settle(it::activeAmong)) throw KeyringChanged()
                Following.Moved -> throw KeyringChanged()
                is Following.Apart -> return SyncState.KEYRING_BEHIND
            }
            val stopped = try {
                readAll(it)
            } catch (e: GivesWay) {
                tellMeanwhile(it, removed)
                throw e
            }
            if (stopped != null) return stopped
            reception.settle()
            if (isListPerSource) onChildrenHeldBefore { settle(it) }
            device?.settle()
            // The user may have said since to keep one of them.
            if (remove(removed intersect removals.current(), it)) throw KeyringChanged()
            val outcome = journal.sealWaiting()
            sendSealed(it)
            weigh()
            if (outcome == SealOutcome.DONE) publishSnapshot(it)
            when (outcome) {
                SealOutcome.DONE -> SyncState.UP_TO_DATE
                SealOutcome.CLOCK_REFUSED -> SyncState.WRONG_CLOCK
                SealOutcome.NO_VAULT -> SyncState.STOPPED
            }
        }
    }

    /**
     * What is left to read waits for the end of what plays, and what was done here does not. It does all the same when it is to come after something else: a device of [removed] would read
     * it, and a device that has yet to start from a snapshot, or that starts from one again, tells by it what was taken out while it did not listen.
     */
    private suspend fun tellMeanwhile(vault: OpenedVault, removed: Set<Identifier>) {
        if (removed.isNotEmpty() || reception.position(storage.id) == null || snapshots.wasAway()) return
        journal.sealWaiting()
        sendSealed(vault)
    }

    /** Has the storage refuse [devices] of [vault] at once: one that still writes there could put anything in the place of the keyring that is to come. */
    private suspend fun drop(vault: Identifier, devices: Set<Identifier>) {
        val leaving = devices - dropped
        if (leaving.isEmpty()) return
        leaving.forEach {
            withContext(ioContext) { cutOff.doubt("$vault", setOf("$it")) }
            storage.dropDevice("$it")
            withContext(ioContext) { cutOff.note("$vault", setOf("$it")) }
            dropped += it
        }
    }

    /**
     * Takes [devices] out of the vault, once all that they told is read, and before anything more is sent. False when none of them is in it any more. The
     * storage has the new keyring before this device does: whatever stops the app between the two, the next exchange takes it from there.
     */
    private suspend fun remove(devices: Set<Identifier>, vault: OpenedVault): Boolean {
        val leaving = vault.activeAmong(devices)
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

    private suspend fun onChildrenHeldBefore(change: ChildrenHeldBefore.(now: Long) -> Unit) = withContext(ioContext) {
        database.transaction { ChildrenHeldBefore(database).change(time.now().toEpochMilliseconds()) }
    }

    /** As [readOn]. The first time that this device reads the storage, what plays does not stop it: whoever joined a vault looks for what is in it. */
    private suspend fun readAll(vault: OpenedVault): SyncState? = try {
        yielding.isAwaited = withContext(ioContext) { database.transactionWithResult { firstReading.isUnderWay(time.now().toEpochMilliseconds()) } }
        readOn(vault).also { stopped -> if (stopped == null) withContext(ioContext) { database.transaction { firstReading.end(time.now().toEpochMilliseconds()) } } }
    } finally {
        yielding.isAwaited = false
    }

    /**
     * Null once everything is read; what prevents it otherwise. The latest snapshot goes first when nothing is read yet, or nothing was for long: the
     * journal then goes on from it. It otherwise comes last, for what it stands for may be gone from the journal.
     */
    private suspend fun readOn(vault: OpenedVault): SyncState? {
        // What was measured by a former launch counts until the storage says the time again.
        guard.check()
        reception.resumeReadingAgain()
        val isAway = snapshots.wasAway()
        if (isAway) isReadingAll = true
        reception.takeUp(storage.id, vault, isAway)
        var isForgotten = false
        var pagesBeforeOthers = 0
        var isFirstPage = true
        while (true) {
            // What plays has the network, and the box, in between.
            if (!isFirstPage && yielding.isAwaited && yielding.isAnythingPlaying()) delay(BREATH)
            isFirstPage = false
            val position = reception.position(storage.id)
            if (position == null) isReadingAll = true
            val page = try {
                if (isReadingAll) storage.readAlone(position, ENTRIES_AT_ONCE) else storage.readSince(position, ENTRIES_AT_ONCE)
            } catch (e: StorageException) {
                // Once: the position of its snapshot may be unknown too.
                if (!e.isPositionUnknown || position == null || isForgotten) throw e
                isForgotten = true
                reception.startAgain()
                // What it lost is to be brought back at once.
                isPublishing = true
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
                isHearingNews = hasCaughtUp && !isReadingAll && !page.hasMore && pagesBeforeOthers == 0
                val received = try { receive(page, vault) } finally { isHearingNews = false }
                received.stopped()?.let { return it }
            } else if (page.hasMore) {
                // It would be asked the same thing again and again.
                throw StorageException()
            }
            if (page.hasMore) {
                // It tells itself how long it is, whatever it was started for, and by which launch of the app.
                if (++pagesBeforeOthers == SHORT_PAGES) isReadingAll = true
                continue
            }
            take(page.snapshot, vault, isAway).stopped()?.let { return it }
            reception.noteEnd(storage.id, vault)
            isReadingAll = false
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
        if (snapshot == null) {
            snapshots.takeNone()
            return SnapshotUse.DONE
        }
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

    /** Tells whether the shared state is too large for a snapshot, or nearly. It is looked at once by each launch of the app, then after each change as long as it is. */
    private suspend fun weigh() {
        if (isWeighed && noted.all.value.none { it == JournalWarning.STATE_TOO_LARGE || it == JournalWarning.STATE_NEARLY_TOO_LARGE }) return
        val bytes = stateBytes()
        isWeighed = true
        tooLarge?.let {
            if (bytes < it) {
                tooLarge = null
                isPublishing = true
            }
        }
        val isTooLarge = tooLarge != null || bytes > MOST_STATE_BYTES
        noted.set(JournalWarning.STATE_TOO_LARGE, isTooLarge)
        noted.set(JournalWarning.STATE_NEARLY_TOO_LARGE, !isTooLarge && bytes > HEAVY_STATE_BYTES)
    }

    private suspend fun stateBytes(): Long = withContext(ioContext) { database.transactionWithResult { database.stateBytes() } }

    /** Everything is exchanged already: a failure here is none of the exchange. */
    private suspend fun publishSnapshot(vault: OpenedVault, isStorageFull: Boolean = false) {
        if (!isPublishing) return
        try {
            snapshots.publishIfDue(vault, isStorageFull, mayStart = { if (yielding.isAnythingPlaying()) throw GivesWay() }) { checkMaySend(vault) }
        } catch (e: KeyringChanged) {
            throw e
        } catch (_: GivesWay) {
            isPublicationDue.value = true
        } catch (e: Exception) {
            // A request that took too long is a failure like another.
            currentCoroutineContext().ensureActive()
            isPublishing = false
            if (e is RefusedBytesException && e.check == RefusedBytesException.Check.TOO_LARGE) {
                tooLarge = stateBytes()
                noted.set(JournalWarning.STATE_TOO_LARGE, holds = true)
                noted.set(JournalWarning.STATE_NEARLY_TOO_LARGE, holds = false)
            }
        }
    }

    private suspend fun checkInForce(vault: OpenedVault) {
        if (!follower.isInForce(vault.keyring)) throw KeyringChanged()
    }

    /** Whoever lost its place, or is to since the exchange began, knows the key of what is about to leave. */
    private suspend fun checkMaySend(vault: OpenedVault) {
        checkInForce(vault)
        // After the storage answered: it takes as long as the network does.
        if (removals.leaving(vault).isNotEmpty()) throw KeyringChanged()
    }

    private suspend fun sendSealed(vault: OpenedVault) {
        while (true) {
            val entries = journal.sealed(ENTRIES_AT_ONCE.toLong())
            if (entries.isEmpty()) return
            checkMaySend(vault)
            try {
                storage.append(entries.map { it.bytes })
            } catch (e: StorageException) {
                if (e.isFull) {
                    noted.add(JournalWarning.STORAGE_FULL)
                    // It holds all that waits here: the storage can then delete what it stands for.
                    publishSnapshot(vault, isStorageFull = true)
                }
                throw e
            }
            noted.set(JournalWarning.STORAGE_FULL, holds = false)
            entries.forEach { readAgain.note(vault.author, it.counter) }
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

        /** How often in a row the storage says that it does not know the token of this device before it is believed. */
        const val REFUSALS = 3

        /** How often an exchange starts again at once for a keyring that came during it. */
        const val KEYRINGS_AT_ONCE = 3

        /** How many pages of the journal are read while something plays, when each says that there are more. */
        const val SHORT_PAGES = 2

        /** Between two pages that are read while something plays. */
        val BREATH = 300.milliseconds

        /** 20 of the longest ones hold in a request, and in the memory of a small box. */
        const val ENTRIES_AT_ONCE = 20
    }
}

/** What became of a device to let in. But for [ADMITTED], it has no place in the vault. */
internal enum class AdmitOutcome {
    ADMITTED,

    /** The vault has, or had, a device of the same identifier or keys. */
    KNOWN,

    /** The vault had as many devices as they add between them, those revoked included: the guest comes in with the 24 words. */
    FULL,

    /** The user has something to settle first ([SyncEngine.issue]). */
    KEYRING_BEHIND,

    /** An adult of this device has a PIN, and none was given. */
    PIN_NEEDED,

    /** The others change the vault again and again: it is to be asked once more. */
    CHANGED,

    /** There is no vault, or this device cannot open it. */
    NO_VAULT,
}

/** What became of a vault that the 24 words were to take back. But for [Taken], nothing changed in it. */
sealed interface TakeBackOutcome {
    data object Taken : TakeBackOutcome

    data class WrongWords(val fault: WordsFault) : TakeBackOutcome

    /** They are 24 words that go together, but not those of this vault. */
    data object OtherWords : TakeBackOutcome

    /** The storage has the keyring that this device has: whoever is to leave is taken out as usual ([SyncEngine.revoke]). */
    data object NothingToTake : TakeBackOutcome

    /** The storage did not take it. */
    data object Refused : TakeBackOutcome

    /** There is no vault, or this device cannot open it. */
    data object NoVault : TakeBackOutcome
}

/** Has the clock of this device measured by each answer of [storage], a refusal included, and counts how often it refused the token since it last took it. */
private class MeasuringStorage(private val storage: YieldingStorage, private val guard: AuthorClockGuard) : JournalStorage by storage {
    @Volatile
    var refusals = 0

    override suspend fun append(entries: List<ByteArray>) = asking { storage.append(entries) }

    override suspend fun readSince(position: String?, limit: Int) = asking { storage.readSince(position, limit) }

    /** As [readSince], when nothing plays. */
    suspend fun readAlone(position: String?, limit: Int) = asking { storage.long { storage.readSince(position, limit) } }

    override suspend fun snapshots() = asking { storage.snapshots() }

    override suspend fun readAttachment(id: String) = asking { storage.readAttachment(id) }

    override suspend fun publishSnapshot(snapshot: StoredSnapshot, id: String, attachment: ByteArray) = asking { storage.publishSnapshot(snapshot, id, attachment) }

    override suspend fun keyring() = asking { storage.keyring() }

    override suspend fun keyringsOf(version: Long) = asking { storage.keyringsOf(version) }

    override suspend fun replaceKeyring(expected: Long, next: ByteArray) = asking { storage.replaceKeyring(expected, next) }

    override suspend fun dropDevice(id: String) = asking { storage.dropDevice(id) }

    private suspend fun <T> asking(request: suspend () -> T): T {
        val before = storage.lastContact
        try {
            return request().also { refusals = 0 }
        } catch (e: StorageException) {
            if (e.isTokenRefused) refusals++
            throw e
        } finally {
            storage.lastContact?.takeIf { it !== before }?.let { guard.observe(it.date, it.receivedAt) }
        }
    }
}
