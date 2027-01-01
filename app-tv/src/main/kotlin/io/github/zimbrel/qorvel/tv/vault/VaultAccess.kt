package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.zimbrel.qorvel.core.backup.AutomaticBackup
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.BackupFiles
import io.github.zimbrel.qorvel.core.backup.FolderCalls
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.core.backup.VaultBackup
import io.github.zimbrel.qorvel.core.backup.VaultRestore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sync.ChangeJournal
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.DevicesOfHousehold
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.HostsInQuestion
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.JoinByShortCode
import io.github.zimbrel.qorvel.core.vault.JoinByShownCode
import io.github.zimbrel.qorvel.core.vault.JoinByWords
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultOnStorage
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.core.vault.WordsForPin
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_file_unread
import io.github.zimbrel.qorvel.tv.Opening as LateOpening
import io.github.zimbrel.qorvel.tv.profiles.AskedPin
import io.github.zimbrel.qorvel.tv.profiles.PinDialog
import io.github.zimbrel.qorvel.tv.profiles.PinWords
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The vault of this device, as its screen needs it. Nothing is opened before the first call. */
interface VaultAccess {
    suspend fun state(): VaultState

    /**
     * The words of a new vault, of which nothing is written yet; null when none can be made, or by the profile in use without [pass], that of a child's.
     * Who may is looked at again as they are typed back.
     */
    suspend fun prepare(pass: PinPass?): ShownWords?

    /** Whose PIN is to be asked for before a vault comes to this device, made here, joined or taken back, or another device to the one that is here, be it back from having been taken out, where that of [pass] is not enough; null when nobody's is. */
    suspend fun pinToEnter(pass: PinPass?): AskedPin? = null

    /** Where it is exchanged with the other devices; null where nothing leads there. */
    val storage: HouseholdStorage? get() = null

    /** Where it is taken back from on a device that has none, or that cannot read its own any more; null where nothing leads there. */
    val backups: HouseholdBackups? get() = null

    /** Those of it, for whoever gave a PIN or none; null where nothing leads there. Nothing is opened before the first call. */
    val devices: ((PinPass?) -> HouseholdDevices)? get() = null

    /** What came of what was asked about them, for whoever opens their screen next; null where that one keeps it for itself. */
    val untold: Untold? get() = null

    /** That of the folder of the backups, for whoever closes the vault as the app is left ([ClosesAsTheAppIsLeft]); null where that one always does. */
    val folderChoice: FolderChoice? get() = null

    /** Whether its page is there, or one that it leads to: nothing is told over them. Null where nobody asks. */
    val isOnScreen: MutableStateFlow<Boolean>? get() = null

    /**
     * What the 24 words do for the forgotten PIN of a profile, which what is given then writes; null where nothing asks for them. Whoever is there may ask, a child too, and gets nothing without the
     * words.
     */
    val pinWords: (suspend (profileId: String, setPin: suspend (Pin, WordsPass) -> Boolean) -> PinWords)? get() = null
}

/**
 * The storage of the vault of this device, as its screen needs it: the one it exchanges through, at [origin], null when there is none, how that goes, [exchange], and
 * the way to any other, [storages], for whoever gave a PIN by then or none. Nothing is opened nor asked before the first call. [warnings]: what is wrong with what it gives.
 */
class HouseholdStorage internal constructor(
    internal val storages: (by: () -> PinPass?) -> Storages,
    internal val origin: suspend () -> String?,
    internal val exchange: StateFlow<SyncState>,
    internal val warnings: StateFlow<Set<JournalWarning>>,
)

/**
 * The backups that a vault is taken back from, by [restores], and those that are [kept] of the one that is here, for whoever gave a PIN or none; null where none is. Nothing is opened, nor any
 * folder made, before the first call.
 */
class HouseholdBackups internal constructor(internal val kept: ((PinPass?) -> Backups)? = null, internal val restores: (PinPass?) -> Restores)

/** Those that [made] gives, once one is asked for something. */
private class LateStorages(private val made: LateOpening<Storages>) : Storages {
    override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>) = made.await().connect(origin, code, words, seen, without)

    override suspend fun connect(origin: String, code: String, keys: FreshKeys) = made.await().connect(origin, code, keys)

    override suspend fun find(origin: String, words: String, isInPlace: Boolean) = made.await().find(origin, words, isInPlace)

    override suspend fun meet(origin: String, code: String, isInPlace: Boolean) = made.await().meet(origin, code, isInPlace)

    override suspend fun originOf(qrCode: String) = made.await().originOf(qrCode)

    override suspend fun scan(qrCode: String, isInPlace: Boolean) = made.await().scan(qrCode, isInPlace)

    override suspend fun showCode(isInPlace: Boolean) = made.await().showCode(isInPlace)

    override val hosts: Flow<List<VaultMember>> = flow { emitAll(made.await().hosts) }

    override suspend fun settleHost(host: String, isToLeave: Boolean) = made.await().settleHost(host, isToLeave)
}

/** Those that [made] gives, once one is asked for something. */
private class LateRestores(private val made: LateOpening<Restores>) : Restores {
    override suspend fun isOwn() = made.await().isOwn()

    override suspend fun place() = made.await().place()

    override suspend fun choose(folder: Uri) = made.await().choose(folder)

    override suspend fun useOwn() = made.await().useOwn()

    override suspend fun files() = made.await().files()

    override suspend fun backupPlace() = made.await().backupPlace()

    override suspend fun read(name: String, words: String) = made.await().read(name, words)

    override suspend fun toKeep() = made.await().toKeep()

    override suspend fun keep() = made.await().keep()
}

/**
 * Those that are [kept] under the identifier of the moment, once they are: they come with the vault. [automatic] is how the last ones went, whatever the identifier.
 * They are not waited for once something stopped them from coming, nor for longer than it takes: whoever asks is told that it failed.
 */
internal class LateBackups(private val kept: Flow<DeviceBackups?>, override val automatic: StateFlow<AutomaticBackupState>) : Backups {
    private suspend fun made(): DeviceBackups = withTimeoutOrNull(LONGEST_OPENING) {
        combine(kept, automatic) { made, state -> made to state.failure }.first { (made, failure) -> made != null || failure == AutomaticBackupState.Failure.OTHER }.first
    } ?: throw IOException("the backups did not come")

    override suspend fun isOwn() = made().isOwn()

    override suspend fun place() = made().place()

    override suspend fun choose(folder: Uri) = made().choose(folder)

    override suspend fun useOwn() = made().useOwn()

    override suspend fun files() = made().files()

    override suspend fun export() = made().export()

    override suspend fun import(name: String, words: String) = made().import(name, words)

    override suspend fun ofFormerWords() = made().ofFormerWords()

    override suspend fun delete(former: FormerBackups) = made().delete(former)

    private companion object {
        /** The database and the keys are opened meanwhile, by a slow device too. */
        val LONGEST_OPENING = 15.seconds
    }
}

/** That of [household], in which the other devices see this one as [description]. Whoever asks gets its words, its storages, its backups and its devices: [GuardedVault] says who may. */
private class DeviceVault(
    private val household: LateOpening<HouseholdVault>,
    override val storage: HouseholdStorage,
    override val backups: HouseholdBackups,
    override val devices: (PinPass?) -> HouseholdDevices,
    private val wordsForPin: LateOpening<WordsForPin>,
    private val asked: suspend (PinPass?) -> AskedPin?,
    private val description: () -> DeviceDescription,
) : VaultAccess {
    override val untold = Untold()
    override val folderChoice = FolderChoice()
    override val isOnScreen = MutableStateFlow(false)

    override val pinWords: suspend (String, suspend (Pin, WordsPass) -> Boolean) -> PinWords = { profileId, setPin ->
        wordsForPin.await().asPinWords(setPin) { onRight, onClose -> ForgottenPinWords(wordsForPin::await, profileId, onRight, onClose) }
    }

    override suspend fun state(): VaultState = household.await().state()

    override suspend fun prepare(pass: PinPass?): ShownWords? = household.await().prepare(description(), listOfNotNull(pass))

    override suspend fun pinToEnter(pass: PinPass?): AskedPin? = asked(pass)
}

/** [vault], of which only the profiles that may make one get words, or reach a storage, a backup or a device. [isOpenTo]: whether the one in use does. */
private class GuardedVault(private val vault: VaultAccess, private val isOpenTo: suspend (PinPass?) -> Boolean) : VaultAccess by vault {
    override val storage = vault.storage?.run { HouseholdStorage({ by -> storages(by).guarded { isOpenTo(by()) } }, origin, exchange, warnings) }

    override val backups = vault.backups?.run {
        HouseholdBackups(kept?.let { of -> { pass -> of(pass).guarded { isOpenTo(pass) } } }) { pass -> restores(pass).guarded { isOpenTo(pass) } }
    }

    override val devices = vault.devices?.let { of -> { pass: PinPass? -> of(pass).guarded { isOpenTo(pass) } } }

    override suspend fun prepare(pass: PinPass?): ShownWords? =
        if (isOpenTo(pass)) vault.prepare(pass)?.let { prepared -> GuardedWords(prepared) { isOpenTo(pass) } } else null
}

/** Those [prepared], that make nothing once whoever types them may not: [isOpen]. */
private class GuardedWords(private val prepared: ShownWords, private val isOpen: suspend () -> Boolean) : ShownWords by prepared {
    override suspend fun confirm(typed: List<String>): WordsCheck = if (isOpen()) prepared.confirm(typed) else WordsCheck.REFUSED
}

/**
 * [identity] is the very one that dates the records of the device. [isOpenTo]: whether the profile in use makes a vault, with its PIN or without. [pinToEnter] is as [VaultAccess] has it.
 * [vaultOf] gives what is asked in the place of the one of the device. [client] talks to the storages, for the files as the app is [inFront] alone, and [exchangeOf] makes the
 * exchange over it, given what opens the vault and the one journal of it, which [journalOf] makes. [receiver] is what merges what comes of the household, and [guard] tells whether the clock is right. [behind] is where what nobody
 * waits for reads and writes the database, and [viewing] what the automatic backup gives way to. [onBackupStopped] is told why each time that one starts to fail, and nothing of where.
 */
internal fun deviceVault(
    scope: CoroutineScope,
    context: Context,
    database: suspend () -> QorvelDatabase,
    secrets: suspend () -> CipherSecretVault,
    identity: suspend () -> DeviceIdentity,
    isOpenTo: suspend (PinPass?) -> Boolean,
    pinToEnter: suspend (PinPass?) -> AskedPin?,
    clock: Clock,
    ioContext: CoroutineContext,
    vaultOf: (VaultAccess) -> VaultAccess,
    client: StorageClient,
    inFront: Flow<Boolean>,
    receiver: suspend () -> RecordReceiver,
    guard: suspend () -> AuthorClockGuard,
    behind: CoroutineContext,
    viewing: Flow<Viewing>,
    onBackupFailed: (Exception) -> Unit,
    onBackupStopped: (why: String) -> Unit,
    journalOf: suspend (household: HouseholdVault, deviceName: String) -> ChangeJournal,
    exchangeOf: (household: suspend () -> HouseholdVault, client: StorageClient, journal: suspend () -> ChangeJournal) -> VaultExchange,
): HeldVault {
    val household = LateOpening(scope) { HouseholdVault(database(), secrets(), identity(), clock, ioContext) }
    val journal = LateOpening(scope) { journalOf(household.await(), descriptionOf(context).name) }
    val exchange = exchangeOf(household::await, client, journal::await)
    val network = client.localNetwork { mayUseLocalNetwork(context) }
    val storages: (() -> PinPass?) -> Storages = { by ->
        LateStorages(
            LateOpening(scope) {
                val opened = household.await()
                deviceStorages(
                    exchange, VaultOnStorage(opened, ioContext), JoinByWords(database(), opened, clock, ioContext), JoinByShortCode(database(), opened, clock, ioContext),
                    JoinByShownCode(database(), opened, clock, ioContext, network, client::toldGuestAt, SinceBoot),
                    HostsInQuestion(database(), opened, clock, ioContext) { exchange.engine.value?.askAgain() },
                    descriptionOf(context), client::creationAt, client::recoveryAt, client::guestAt, client::toldGuestAt, by = { listOfNotNull(by()) },
                )
            },
        )
    }
    val storage = HouseholdStorage(storages, { household.await().place()?.origin }, exchange.state, exchange.warnings)
    // One for all that asks the folders: what one of them is silent to is not asked of it again beside.
    val calls by lazy { FolderCalls(Dispatchers.IO.limitedParallelism(FolderCalls.THREADS)) }
    val kept = LateOpening(scope) { BackupFolders(context, DeviceSettingStore(database(), clock), ioContext, calls) }
    // One for whichever PIN was given: the folder that was chosen stays chosen.
    val read = LateOpening(scope) { ReadFolder(context, kept.await(), ioContext) }
    val restores = { pass: PinPass? ->
        LateRestores(
            LateOpening(scope) {
                val folder = read.await()
                val files = BackupFiles(database(), identity().id, clock, ioContext, folder::current, calls)
                deviceRestores(exchange, kept.await(), folder, files, VaultRestore(household.await(), receiver(), ioContext), descriptionOf(context), by = { listOfNotNull(pass) })
            },
        )
    }
    val keptBackups = MutableStateFlow<DeviceBackups?>(null)
    val news = BackupNews(onBackupFailed, onBackupStopped)
    val lateBackups = LateBackups(keptBackups, news.state)
    val backup = KeptBackup(inFront, { household.await().keptAs() }, news::failed) { id ->
        val failure = news.lastOf(id)
        val folders = kept.await()
        val backup = VaultBackup(database(), household.await(), journal.await(), receiver(), secrets(), behind)
        val isPlaying = viewing.map { it != Viewing.NOTHING }
        val made = DeviceBackups(
            folders, BackupFiles(database(), id, clock, ioContext, folders::current, calls), backup,
            AutomaticBackup(database(), backup, DeviceSettingStore(database(), clock), id, clock, behind, folders::current, calls, isPlaying, failure),
        )
        keptBackups.value = made
        coroutineScope {
            launch { news.follow(made.automatic) }
            made.run()
        }
    }
    val devices = LateDevices(
        LateOpening(scope) { DevicesOfHousehold(database(), household.await(), exchange, guard(), clock, ioContext, client::hostAt, { place -> client.recoveryAt(place.origin) }, network = network) }::await,
    )
    val wordsForPin = LateOpening(scope) { WordsForPin(database(), household.await(), clock, { SystemClock.elapsedRealtime().milliseconds }, ioContext) }
    return HeldVault(
        GuardedVault(vaultOf(DeviceVault(household, storage, HouseholdBackups({ lateBackups }, restores), { pass -> devices.givenBy { listOfNotNull(pass) } }, wordsForPin, pinToEnter) { descriptionOf(context) }), isOpenTo), exchange,
        ReceivedSources(scope, database, household::await, secrets, attachmentsOf(household::await, client, inFront), ioContext), backup,
    )
}

/**
 * The vault of the device, as its screen needs it by [access], its [exchange] with the storage, of which nothing runs before it is followed, and the sources
 * [received] by it, and its [backup], of which nothing runs either before it is followed.
 */
internal class HeldVault(val access: VaultAccess, val exchange: VaultExchange, val received: ReceivedSources, val backup: KeptBackup) {
    /** Returns once all that was to be sent to the others and read from them is, as its screen says it. */
    suspend fun awaitUpToDate() {
        access.storage?.exchange?.first { it == SyncState.UP_TO_DATE } ?: awaitCancellation()
    }
}

/** The name its owner gave the device, or else its model. */
private fun descriptionOf(context: Context) = DeviceDescription(
    Settings.Global.getString(context.contentResolver, DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL,
    if (Build.MANUFACTURER.equals("Amazon", ignoreCase = true)) "fire-tv" else "android-tv",
)

/** `Settings.Global.DEVICE_NAME`, which Android 7.0 has no name for. */
private const val DEVICE_NAME = "device_name"

/** The [pin] that is asked for, on the way [to] somewhere. */
private class ToEnter(val pin: AskedPin, val to: Way)

private enum class Way {
    /** To a vault, made here, joined or taken back. */
    VAULT,

    /** To the storage alone, which is then not opened without it, nor stays open. */
    STORAGE,

    /** To another device. */
    ADDING,

    /** To one that was taken out and is let back in: it is said yes to again, on the list of the devices. */
    RETURN,
}

/** No vault is taken back from here. */
internal object NoRestores : Restores {
    override suspend fun read(name: String, words: String): FoundReading = FoundReading.Refused(Opening.Refused(Res.string.vault_file_unread))

    override suspend fun isOwn(): Boolean = true

    override suspend fun place(): BackupPlace = BackupPlace.Own

    override suspend fun choose(folder: Uri): Boolean = false

    override suspend fun useOwn() = Unit

    override suspend fun files(): List<BackupFile>? = null

    override suspend fun backupPlace(): BackupPlace = BackupPlace.Own

    override suspend fun toKeep(): String? = null

    override suspend fun keep(): Boolean = false
}

/**
 * The screen of [vault], and those of its storage, of its backups and of its devices behind it. What there is is read as it opens, then again once a vault or a storage came. [pass] is the PIN that the profile in use gave.
 * Before a vault comes to this device, or another device to the one that is here, that of an adult who has one is asked for, and takes its place here until the app is left.
 * [elapsed] is as [KeptKeys] has it.
 * [onFailed]: it cannot be read; [onTop], the screen is left.
 */
@Composable
internal fun VaultHost(vault: VaultAccess, pass: PinPass?, onFailed: () -> Unit, onTop: () -> Unit, elapsed: () -> Duration = { SystemClock.elapsedRealtime().milliseconds }) {
    var ofAnAdult by remember(vault, pass) { mutableStateOf<PinPass?>(null) }
    val given = ofAnAdult ?: pass
    val currentOnFailed by rememberUpdatedState(onFailed)
    DisposableEffect(vault) {
        vault.isOnScreen?.value = true
        onDispose { vault.isOnScreen?.value = false }
    }
    var state by remember(vault) { mutableStateOf<VaultState?>(null) }
    var origin by remember(vault) { mutableStateOf<String?>(null) }
    // The devices lead to the storage as well, which goes back to them.
    val path = remember(vault) { mutableStateListOf<VaultDoor>() }
    val untold = remember(vault) { vault.untold ?: Untold() }
    val choice = remember(vault) { vault.folderChoice ?: FolderChoice() }
    var cameFrom by remember(vault) { mutableStateOf<VaultDoor?>(null) }
    val back = { cameFrom = path.removeAt(path.lastIndex) }
    ClosesAsTheAppIsLeft(choice, isOpenByPin = ofAnAdult != null) { ofAnAdult = null }
    var asked by remember(vault) { mutableStateOf<ToEnter?>(null) }
    // The storage leads to them to add one: back to them where they led to it, for the way back not to grow.
    var isToAdd by remember(vault) { mutableStateOf(false) }
    val toAdding: () -> Unit = {
        isToAdd = true
        if (path.lastOrNull() != VaultDoor.DEVICES) {
            if (path.getOrNull(path.lastIndex - 1) == VaultDoor.DEVICES) path.removeAt(path.lastIndex) else path += VaultDoor.DEVICES
        }
    }
    val scope = rememberCoroutineScope()
    // Another device brings its own adults, whose PIN whoever has it may know.
    val askFirst: (Way, () -> Unit) -> Unit = { to, goOn ->
        scope.launch {
            val pin = vault.pinToEnter(given)
            if (pin != null) asked = ToEnter(pin, to) else goOn()
        }
    }
    val addDevice: () -> Unit = { askFirst(Way.ADDING, toAdding) }
    // From the last word typed back to the storage, and on no other way.
    val kept = remember(vault, pass) { KeptKeys(scope, elapsed) }
    DisposableEffect(kept) { onDispose(kept::forget) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { kept.forget() }
    val storage = vault.storage
    val restores = remember(vault, given) { vault.backups?.restores?.invoke(given) ?: NoRestores }
    val backups = remember(vault, given) { vault.backups?.kept?.invoke(given) }
    val devices = remember(vault, given) { vault.devices?.invoke(given) }
    // What came of the last thing that was asked there is told first, be it once this is open.
    val isToBeTold = devices != null && untold.said.isNotEmpty() && path.isEmpty()
    LaunchedEffect(vault, isToBeTold) { if (isToBeTold && path.isEmpty()) path += VaultDoor.DEVICES }
    var made by remember(vault) { mutableIntStateOf(0) }
    var hasFailed by remember(vault) { mutableStateOf(false) }
    LaunchedEffect(vault, made, given) {
        try {
            val read = vault.state()
            origin = storage?.origin()
            // Before any way to a vault shows. On the way to the storage, that is to one in the place of the one this device was put out of.
            val isToStorage = path.lastOrNull() == VaultDoor.STORAGE && storage?.exchange?.value == SyncState.REFUSED
            val isToCome = isToStorage || read == VaultState.NONE || read == VaultState.UNREADABLE
            asked = if (isToCome) vault.pinToEnter(given)?.let { ToEnter(it, if (isToStorage) Way.STORAGE else Way.VAULT) } else null
            state = read
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // What it says is not told: it is about secrets. Once one is made, the screen says so without it.
            if (made == 0) hasFailed = true
        }
    }
    if (hasFailed) {
        // Once the screen is gone: it takes the remote as it comes up, maybe after this was found, and would leave with it.
        LaunchedEffect(vault) { currentOnFailed() }
        return
    }
    val toStorage: () -> Unit = {
        if (storage?.exchange?.value != SyncState.REFUSED) {
            path += VaultDoor.STORAGE
        } else {
            scope.launch {
                val pin = vault.pinToEnter(given)
                if (pin != null) asked = ToEnter(pin, Way.STORAGE) else if (path.lastOrNull() != VaultDoor.STORAGE) path += VaultDoor.STORAGE
            }
        }
    }
    asked?.let { question ->
        PinDialog(
            question.pin.source,
            onRight = {
                ofAnAdult = it
                when (question.to) {
                    Way.VAULT -> Unit
                    // On the same question again.
                    Way.RETURN -> untold.said = listOf(PIN_RIGHT)
                    Way.STORAGE -> if (path.lastOrNull() != VaultDoor.STORAGE) path += VaultDoor.STORAGE
                    Way.ADDING -> toAdding()
                }
                asked = null
            },
            onCancel = {
                when (question.to) {
                    Way.VAULT -> onTop()
                    Way.STORAGE -> if (path.lastOrNull() == VaultDoor.STORAGE) back()
                    Way.ADDING, Way.RETURN -> Unit
                }
                asked = null
            },
            whose = profileDisplayName(question.pin.profile.name),
        )
    }
    val at = path.lastOrNull()
    LaunchedEffect(kept, at) { if (at != null && at != VaultDoor.STORAGE && at != VaultDoor.GUIDE) kept.forget() }
    if (storage != null && at == VaultDoor.STORAGE) {
        val exchange by storage.exchange.collectAsState()
        // The same once a PIN is given on the way: what was typed there stays.
        val storages = remember(vault, storage, pass) { storage.storages { ofAnAdult ?: pass } }
        StorageScreen(
            state, origin?.let { UsedStorage(it, exchange) }, storages, onChanged = { made++ }, onTop = back, onAddDevice = addDevice.takeIf { devices != null }, kept = kept,
            onThereAlready = { scope.launch { vault.pinToEnter(given)?.let { asked = ToEnter(it, Way.STORAGE) } } },
        )
    } else if (backups != null && at == VaultDoor.BACKUPS) {
        BackupScreen(backups, onTop = back, choice = choice)
    } else if (devices != null && at == VaultDoor.DEVICES) {
        DevicesScreen(devices, onStorage = toStorage, onTop = back, untold = untold, isToAdd = isToAdd, onAdding = { isToAdd = false }, onAdd = { askFirst(Way.ADDING, it) }, onReturn = { askFirst(Way.RETURN, it) })
    } else if (at == VaultDoor.GUIDE) {
        LinkGuideScreen(origin, onTop = back)
    } else {
        val isSettled = storage?.exchange?.collectAsState()?.value.let { it != SyncState.REFUSED && it != SyncState.KEYRING_BEHIND }
        val warnings = storage?.warnings?.collectAsState()?.value.orEmpty()
        val automatic = backups?.automatic?.collectAsState()?.value
        VaultScreen(
            state, { vault.prepare(given) }, restores, onMade = { made++ }, onTop = onTop, warnings = warnings, onStorage = toStorage.takeIf { storage != null },
            onBackups = { path += VaultDoor.BACKUPS }.takeIf { backups != null }, isBackupStopped = automatic?.failure != null, onDevices = { path += VaultDoor.DEVICES }.takeIf { devices != null },
            cameFrom = cameFrom, isOnNoStorage = storage != null && origin == null, kept = kept.takeIf { storage != null },
            onAddDevice = addDevice.takeIf { devices != null && origin != null && isSettled }, onGuide = { path += VaultDoor.GUIDE }.takeIf { storage != null }, address = origin?.removePrefix("https://"), choice = choice,
        )
    }
}
