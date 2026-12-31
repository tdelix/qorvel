package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.PairingCase
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.ShownLink
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.AuthorClock
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.CutOffDevices
import io.github.zimbrel.qorvel.core.sync.DevicesAtStake
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.PendingRemovals
import io.github.zimbrel.qorvel.core.sync.SyncEngine
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.TakeBackOutcome
import io.github.zimbrel.qorvel.core.sync.TakeBackReading
import io.github.zimbrel.qorvel.core.sync.TakenOutHere
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * The devices of the vault, as this one knows them.
 *
 * @property members those that lost their place included; empty without a vault that this device opens.
 * @property leaving those that the user takes out, and that have their place until the storage and this device spoke.
 * @property origin that of the storage by which they are changed, null when this device has none.
 * @property isRefused the storage does not know this device any more.
 * @property issue what the user has to settle before anything is exchanged or changed.
 * @property isClockAhead the time of this device is later than that of the storage, by more than is taken.
 * @property guests those that came in by one that was taken out from here, asked about until the user answers, whenever that is.
 * @property hosts those that let this device in after the user had asked from here that they leave, asked about until the user answers, by [HouseholdDevices.keepHost] or [HouseholdDevices.remove].
 * @property cut those that have their place, and that the storage refuses for good: they exchange nothing until they are added again.
 * @property mayBeCut those that it was asked to refuse, and did not answer for.
 */
data class DevicesShown(
    val members: List<VaultMember>,
    val leaving: Set<String> = emptySet(),
    val origin: String? = null,
    val isRefused: Boolean = false,
    val issue: KeyringIssue? = null,
    val isClockAhead: Boolean = false,
    val guests: List<DeviceGuests> = emptyList(),
    val cut: Set<String> = emptySet(),
    val mayBeCut: Set<String> = emptySet(),
    val hosts: List<VaultMember> = emptyList(),
)

/** The devices of the vault, for the user to look at and to change. */
interface HouseholdDevices {
    /** Now, then each time something changes. */
    val shown: Flow<DevicesShown>

    /** Takes [device], named as in the list, out of the vault: by the exchanges that follow, the next launches of the app included. Never this one. */
    suspend fun remove(device: String)

    /** The user keeps [devices], of the [DevicesShown.guests]. */
    suspend fun keepGuests(devices: Set<String>)

    /** The user keeps [host], one of the [DevicesShown.hosts]. */
    suspend fun keepHost(host: String)

    /**
     * The user agrees with a [KeyringIssue.Kind.RETURNED]. It is another device in the vault, as by [invite]: [by] is to give the PIN of an adult once one has a PIN here, and a
     * [PinNeededToInviteException] is thrown without it.
     */
    suspend fun allow(issue: KeyringIssue, by: List<PinPass> = emptyList())

    /** What the 24 [words] would take back, for the user to look at first. It throws what the storage throws. */
    suspend fun lookBeforeTakingBack(words: String): TakeBackReading

    /**
     * Takes the vault back, to the end even for a caller that is cancelled, without the devices [without] of those [seen]. [confirmed] are those that keep their place by the answer to a question about them alone, and [along] those of
     * [without] that nothing was said of. It throws what the storage throws.
     */
    suspend fun takeBack(words: String, seen: DevicesAtStake, without: Set<String>, confirmed: Confirmed = emptyMap(), along: Set<String> = emptySet()): TakeBackOutcome

    /**
     * A code for one device to add; [isTyped] when it has no camera. It throws what the storage throws, and a [PairingUnderWayException] while another one is awaited.
     *
     * That device brings its own adults in the vault, with a PIN that whoever has it may know, and by which another is given to each. Once an adult has a PIN here, [by] is to give that of one:
     * a [PinNeededToInviteException] is thrown without it, before anything is asked of the storage, and it is looked at again as the device is let in.
     */
    suspend fun invite(isTyped: Boolean, by: List<PinPass> = emptyList()): DeviceInvitation

    /** What was read by the camera: [qrCode], that a device to add shows, as [invite] has it for [by]. Nothing is asked of the storage yet. */
    suspend fun answer(qrCode: String, by: List<PinPass> = emptyList()): QrReading
}

/**
 * Those of the vault of [household], changed through its storage by what [exchange] runs. Nothing is asked of the storage before the user does.
 *
 * @param guard the one of the exchange.
 * @param network by which a device that shows a QR code is told where the storage is; null where there is none to use.
 * @param hostAt makes what talks to the storage at a place to add a device, [recoveryAt] what does with the 24 words. Both bound the time of each request.
 */
class DevicesOfHousehold(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val exchange: VaultExchange,
    private val guard: AuthorClockGuard,
    clock: Clock,
    private val ioContext: CoroutineContext,
    private val hostAt: (StoragePlace) -> HostStorage,
    private val recoveryAt: (StoragePlace) -> RecoveryStorage,
    time: TimeSource = TimeSource.Monotonic,
    private val network: LocalNetwork? = null,
) : HouseholdDevices {
    private val removals = PendingRemovals(database, clock, ioContext)
    private val takenOut = TakenOutHere(database, clock)
    private val cutOff = CutOffDevices(database, clock)
    private val hosts = HostsInQuestion(database, household, clock, ioContext) {
        // The storage may be there again since it was left alone.
        exchange.engine.value?.askAgain()
    }
    private val tries = JoinTries(database, clock, ioContext)
    private val invitations = LetInByPairing(household, ioContext, time)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val shown: Flow<DevicesShown> = combine(
        household.memberChanges(), removals.all, exchange.engine.flatMapLatest { it?.issue ?: flowOf(null) }, exchange.state,
        combine(hosts.all, merge(takenOut.changes, cutOff.changes)) { inQuestion, _ -> inQuestion },
    ) { _, leaving, issue, state, inQuestion ->
        val kept = household.storage()
        val members = household.members().map { it.copy(name = it.name.unquoted()) }
        val onTheirWayOut = members.leavingAmong(leaving)
        val vault = household.place()?.vault
        fun staying(devices: Set<String>) = members.filter { it.isActive && !it.isThisOne && it.id in devices && it.id !in onTheirWayOut }.mapTo(LinkedHashSet()) { it.id }
        DevicesShown(
            members, onTheirWayOut, kept?.origin,
            isRefused = kept != null && (state == SyncState.REFUSED || state == SyncState.STOPPED && kept.isRefused), issue = issue.takeIf { kept != null },
            isClockAhead = (guard.check() as? AuthorClock.Wrong)?.let { it.skewMillis < 0 } == true,
            guests = vault?.let { members.guestsOf(takenOut.of(it), onTheirWayOut) }.orEmpty(),
            cut = staying(vault?.let(cutOff::of).orEmpty()), mayBeCut = staying(vault?.let(cutOff::doubtful).orEmpty()), hosts = inQuestion,
        )
    }.distinctUntilChanged().flowOn(ioContext)

    override suspend fun remove(device: String) = hosts.remove(device)

    override suspend fun keepGuests(devices: Set<String>): Unit = withContext(ioContext) {
        val vault = place().vault
        val members = household.members()
        val onTheirWayOut = members.leavingAmong(removals.current())
        database.transaction {
            takenOut.answer(vault, members.guestsOf(takenOut.of(vault), onTheirWayOut).associate { asked -> asked.from.id to asked.devices.map { it.id }.filterTo(HashSet()) { it in devices } })
        }
    }

    override suspend fun keepHost(host: String) = hosts.keep(host)

    private fun List<VaultMember>.leavingAmong(devices: Set<Identifier>): Set<String> = filter { it.isActive && !it.isThisOne }.map { it.id }.filterTo(LinkedHashSet()) { Identifier.parse(it) in devices }

    override suspend fun allow(issue: KeyringIssue, by: List<PinPass>) {
        checkGivenBy(by)
        engine().allow(issue)
    }

    override suspend fun lookBeforeTakingBack(words: String): TakeBackReading = withContext(ioContext) {
        val reading = engine().lookBeforeTakingBack(words)
        // It was taken back already: what was said of the devices for that is done as usual.
        if (reading is TakeBackReading.Refused && reading.why == TakeBackOutcome.NothingToTake) removals.settle { it }
        if (reading !is TakeBackReading.Found) return@withContext reading
        val seen = reading.devices
        TakeBackReading.Found(seen, tries.chosen().answeredFor(seen.vault, seen.members, seen.leaving, takenOut.of(seen.vault)))
    }

    override suspend fun takeBack(words: String, seen: DevicesAtStake, without: Set<String>, confirmed: Confirmed, along: Set<String>): TakeBackOutcome = untilDone(ioContext) {
        val place = place()
        val token = tokenOf(words, place.origin) ?: return@untilDone engine().takeBack(words, without, seen) { _, _, _ -> false }
        val storage = StorageAccess(recoveryAt(place), place.vault, place.deviceToken, token)
        val shown = seen.devices.mapTo(HashSet()) { it.id }
        // The storage refuses them before the words sign: whatever stops it there, the next try is to take them out too.
        val chosen = tries.chosen().then(seen.vault, shown, without, confirmed, along)
        tries.note(chosen)
        database.transaction {
            takenOut.note(seen.vault, without, kept = confirmed.of(Doubt.GUEST), about = seen.leaving + chosen.leaving)
            // Whoever took them out had the storage refuse them.
            cutOff.note(seen.vault, seen.returning - without)
        }
        try {
            engine().takeBack(words, without, seen, storage::publish).also {
                // The words took out those that were to leave, or there was nothing to take back and they are to leave as usual.
                if (it == TakeBackOutcome.Taken) removals.settle { emptySet() } else if (it == TakeBackOutcome.NothingToTake) removals.settle { leaving -> leaving }
            }
        } finally {
            storage.wipe()
        }
    }

    /** That by which the storage knows whoever holds [words]; null when they are not 24 words that go together. */
    private suspend fun tokenOf(words: String, origin: String): ByteArray? {
        Libsodium.load()
        return (RecoveryCode.read(words) as? RecoveryCode.Reading.Valid)?.entropy?.use(RecoveryKeys::of)?.use { keys ->
            keys.storeToken(StorageOrigin(origin)).use { secret -> secret.read { it.copyOf() } }
        }
    }

    override suspend fun invite(isTyped: Boolean, by: List<PinPass>): DeviceInvitation {
        checkGivenBy(by)
        val place = place()
        val engine = engine()
        return invitations.invite(hostAt(place), StorageOrigin(place.origin), isTyped, engine::bringUpToDate) { guest, approve -> engine.admit(guest, by, approve) }
    }

    private suspend fun checkGivenBy(passes: List<PinPass>) {
        if (!household.isInvitingGivenBy(passes)) throw PinNeededToInviteException()
    }

    override suspend fun answer(qrCode: String, by: List<PinPass>): QrReading {
        checkGivenBy(by)
        var read: ShownLink? = null
        var isGiven = false
        try {
            val link = try {
                withContext(ioContext) {
                    Libsodium.load()
                    ShownLink.parse(qrCode).also { read = it }
                }
            } catch (e: RefusedBytesException) {
                return QrReading.Wrong(wrongQr(qrCode, e, other = PairingCase.HOST_SHOWS_QR))
            }
            // It would have this device speak to everybody there.
            if (link.at?.let { withContext(ioContext) { network?.isBroadcast(it.address) } } == true) return QrReading.Wrong(WrongQr.FOREIGN)
            val place = place()
            val engine = engine()
            val code = invitations.answer(hostAt(place), StorageOrigin(place.origin), link, network, engine::bringUpToDate) { guest, approve -> engine.admit(guest, by, approve) }
            return QrReading.Read(code).also { isGiven = true }
        } finally {
            // It holds the secret of the other device.
            if (!isGiven) read?.close()
        }
    }

    private fun engine(): SyncEngine = checkNotNull(exchange.engine.value) { "nothing is exchanged" }

    private suspend fun place(): StoragePlace = checkNotNull(household.place()) { "no storage" }
}
