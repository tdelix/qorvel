package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.backup.AutomaticBackup
import io.github.zimbrel.qorvel.core.backup.BackupFiles
import io.github.zimbrel.qorvel.core.backup.VaultBackup
import io.github.zimbrel.qorvel.core.backup.VaultRestore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.DeviceIdStore
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.refresh.KeptRefusals
import io.github.zimbrel.qorvel.core.resume.HeardElsewhere
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingExchange
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.sync.ChangeJournal
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.sync.SyncEngine
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.sync.followNames
import io.github.zimbrel.qorvel.core.vault.CopyableWords
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.DevicesOfHousehold
import io.github.zimbrel.qorvel.core.vault.HostsInQuestion
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.JoinByShortCode
import io.github.zimbrel.qorvel.core.vault.JoinByShownCode
import io.github.zimbrel.qorvel.core.vault.JoinByWords
import io.github.zimbrel.qorvel.core.vault.StoragePlace
import io.github.zimbrel.qorvel.core.vault.VaultOnStorage
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.core.vault.WordsForPin
import io.github.zimbrel.qorvel.tv.Opening
import io.github.zimbrel.qorvel.tv.profiles.PinWords
import io.github.zimbrel.qorvel.tv.vault.BackupNews
import io.github.zimbrel.qorvel.tv.vault.KeptKeys
import io.github.zimbrel.qorvel.tv.vault.LateDevices
import io.github.zimbrel.qorvel.tv.vault.ReceivedSources
import io.github.zimbrel.qorvel.tv.vault.StorageClient
import io.github.zimbrel.qorvel.tv.vault.Storages
import io.github.zimbrel.qorvel.tv.vault.Untold
import io.github.zimbrel.qorvel.tv.vault.asPinWords
import io.github.zimbrel.qorvel.tv.vault.attachmentsOf
import io.github.zimbrel.qorvel.tv.vault.clockGuard
import io.github.zimbrel.qorvel.tv.vault.deviceStorages
import io.github.zimbrel.qorvel.tv.vault.givenBy
import io.github.zimbrel.qorvel.tv.vault.guarded
import io.github.zimbrel.qorvel.tv.vault.settingExchange
import io.github.zimbrel.qorvel.ui.SecretClipboard
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the vault and its exchange read and write on this device: the very ones of the app, where there is to be one alone. Each is opened as it is asked for. */
internal class HouseholdParts(
    val database: suspend () -> QorvelDatabase,
    val secrets: suspend () -> CipherSecretVault,
    val identity: suspend () -> DeviceIdentity,
    val records: suspend () -> HybridLogicalClock,
    val registry: suspend () -> SourceRegistry,
    val matcher: suspend () -> EpgMatchStore,
    val guides: suspend () -> GuideStore,
    val names: suspend () -> WatchedNames,
)

/**
 * The vault of the household on a phone, a tablet or a PC, and its exchange with the storage while the app is [inFront], giving way to what is watched, [viewing]:
 * nothing goes on without the app. Nothing is opened, nor asked, before it is asked for or [follow]ed; nothing is asked of a storage by a device that
 * has no place on one.
 *
 * The sources that come by it are read here as those typed here, and for this device alone: to read them for the others is for the televisions.
 *
 * @param storageClient what talks to the storages: the only one of the app.
 * @param ioDispatcher that of the database, where there is to be one thread alone.
 * @param description what the others see of this device.
 * @param card the settings of this device that the others may change; null where they are told of none. [onSettings] gets the keys of those they changed.
 * @param foldersOf where the backups go; null where the app writes none.
 * @param heard is told what the others play, and where they stopped it.
 * @param onBackupFailed is told of what nobody foresaw of the automatic backups, and [onBackupStopped] why they stopped otherwise: once each, until one is written again.
 * @param elapsed as [KeptKeys] has it, and [WordsForPin]: the time since the device started.
 * @param screens the thread of the screens, for as long as the app is there.
 * @param clipboard null where the words are neither copied nor pasted by a button.
 * @param mayUseLocalNetwork whether the system lets the app reach the devices of the home. Without that, the address of the storage is shown at once to whoever adds a device by its QR code.
 * @param keyIsInFile as [io.github.zimbrel.qorvel.core.secret.DeviceKey.isInFile].
 */
internal class DeviceHousehold(
    private val scope: CoroutineScope,
    private val parts: HouseholdParts,
    private val storageClient: StorageClient,
    val inFront: StateFlow<Boolean>,
    private val viewing: Flow<Viewing>,
    private val clock: Clock,
    private val ioDispatcher: CoroutineDispatcher,
    private val description: () -> DeviceDescription,
    private val appVersion: String,
    private val heard: HeardElsewhere,
    private val card: (() -> DeviceCard)? = null,
    private val onSettings: suspend (keys: Set<String>) -> Unit = {},
    private val foldersOf: ((DeviceSettingStore) -> DeviceBackupFolders)? = null,
    private val keyIsInFile: () -> Boolean = { false },
    private val isListPerSource: Boolean = IS_LIST_PER_SOURCE,
    private val onFailed: (Exception) -> Unit,
    private val onBackupFailed: (Exception) -> Unit = onFailed,
    private val onBackupStopped: (why: String) -> Unit = {},
    private val elapsed: () -> Duration = { System.nanoTime().nanoseconds },
    private val screens: CoroutineScope = scope,
    val clipboard: SecretClipboard? = null,
    mayUseLocalNetwork: () -> Boolean = { true },
) {
    val vault: Opening<HouseholdVault> = Opening(scope) { HouseholdVault(parts.database(), parts.secrets(), parts.identity(), clock, ioDispatcher) }

    /** What tells whether the time of the device is right: the only one of the database, as whatever writes for the other devices is to be told the same. */
    private val authorClock: Opening<AuthorClockGuard> = Opening(scope) { clockGuard(parts.database(), clock, ioDispatcher) }

    /** By which a device that shows a QR code is told where the storage is. */
    private val network = storageClient.localNetwork(mayUseLocalNetwork)

    private val exchange = VaultExchange(vault::await, inFront, ::engine, beside = ::besideExchange, onFailed = onFailed)

    private suspend fun besideExchange(engine: SyncEngine) = coroutineScope {
        launch { storageClient.askAgainOnAnotherNetwork(engine) }
        followNames(parts.names, engine, viewing, onFailed)
    }

    /** How the exchange goes, [SyncState.STOPPED] when there is none. */
    val exchangeState: StateFlow<SyncState> get() = exchange.state

    /** What is wrong with it all the same. */
    val warnings: StateFlow<Set<JournalWarning>> get() = exchange.warnings

    /** Returns once all that was to be sent to the others and read from them is. */
    suspend fun awaitUpToDate() {
        exchangeState.first { it == SyncState.UP_TO_DATE }
    }

    val received: ReceivedSources = ReceivedSources(scope, parts.database, vault::await, parts.secrets, attachmentsOf(vault::await, storageClient, inFront), ioDispatcher)

    /** Whether the page of the vault is on the screen, of which no picture is to be taken then. */
    val isOnScreen = MutableStateFlow(false)

    private val copied = clipboard?.let { CopiedWords(screens, it, inFront, elapsed) }
    private var visit: QorveLisit? = null

    /** What [profile] is at on the page of the vault: as it was left with the app, or from the start. On the thread of the screens, as the next ones. */
    fun visitOf(profile: String?): QorveLisit = visit?.takeIf { it.profile == profile } ?: run {
        visit?.let(::end)
        QorveLisit(profile, screens, inFront, elapsed, copied, ::devices, untold, untoldImport, showsCode = isOnAComputer, ::prepare).also { visit = it }
    }

    fun end(of: QorveLisit) {
        if (visit === of) visit = null
        of.close()
    }

    /** What another profile was at is gone. */
    fun usedBy(profile: String) {
        visit?.let { if (it.profile != profile) end(it) }
    }

    /** Whoever was there is gone, the app still on the screen. */
    fun forgetWords() {
        visit?.forget()
    }

    /** A computer has a keychain of its own to keep the keys of the vault. */
    val isOnAComputer: Boolean get() = description().platform != ANDROID

    /** Whether what protects the keys of the vault is in a file of this device. */
    suspend fun isKeyInFile(): Boolean {
        // It is not known before the keys are asked for.
        parts.secrets()
        return keyIsInFile()
    }

    private val isFollowed = AtomicBoolean()

    /** From now on the vault is exchanged with its storage whenever the app is in front, if it has one. The next calls change nothing. */
    fun follow() {
        if (!isFollowed.getAndSet(true)) {
            scope.launch { exchange.follow() }
            if (foldersOf != null) scope.launch { inFront.collectLatest { if (it) keepBackup() } }
        }
    }

    private val news = BackupNews(onBackupFailed, onBackupStopped)

    private suspend fun keepBackup() {
        while (true) {
            try {
                // As the vault comes and goes, whoever looks at its page: without one, no folder is made for nothing.
                vault.await().keptAs().collectLatest { id ->
                    if (id != null) backups(id)?.let { kept ->
                        coroutineScope {
                            launch { news.follow(kept.automatic) }
                            kept.run()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                news.failed(e)
                delay(BACKUP_RETRY)
            }
        }
    }

    private val making = Mutex()
    private var made: DeviceBackups? = null

    /** The backups of the vault, null where the app writes none. Another device has others: this one may have become another one by joining a vault. */
    suspend fun backups(): DeviceBackups? {
        if (foldersOf == null) return null
        val database = parts.database()
        // As it is written down: [HouseholdParts.identity] may be about to say another one.
        return backups(withContext(ioDispatcher) { DeviceSettingStore(database, clock).get(DeviceIdStore.KEY) } ?: parts.identity().id)
    }

    private suspend fun backups(id: String): DeviceBackups? {
        val folders = foldersOf ?: return null
        val database = parts.database()
        return making.withLock {
            made?.takeIf { it.id == id } ?: run {
                val settings = DeviceSettingStore(database, clock)
                val of = made?.folders ?: folders(settings)
                val backup = VaultBackup(database, vault.await(), journal.await(), receiver.await(), parts.secrets(), ioDispatcher)
                val automatic = AutomaticBackup(database, backup, settings, id, clock, ioDispatcher, of::current, isPlaying = viewing.map { it != Viewing.NOTHING }, calls = of.calls, failure = news.lastOf(id))
                DeviceBackups(id, of, BackupFiles(database, id, clock, ioDispatcher, of::current, calls = of.calls), backup, automatic).also { made = it }
            }
        }
    }

    /** The way back from a backup, by the PINs that [by] gives, for whoever [isAllowed] tells may; null where the app writes and reads none. */
    suspend fun restores(by: () -> List<PinPass> = { emptyList() }, isAllowed: () -> Boolean): Restores? = backups()?.let { made ->
        val database = parts.database()
        val folder = ReadFolder(made.folders)
        restoresHere(exchange, folder, BackupFiles(database, made.id, clock, ioDispatcher, folder::current, calls = made.folders.calls), VaultRestore(vault.await(), receiver.await(), ioDispatcher), description(), by, isAllowed)
    }

    /** The way into the vault for what a backup of it has, to whoever [isAllowed] tells may; null where the app writes and reads none. */
    suspend fun imports(isAllowed: () -> Boolean): Restores? = backups()?.let { made ->
        val folder = ReadFolder(made.folders)
        val files = BackupFiles(parts.database(), made.id, clock, ioDispatcher, folder::current, calls = made.folders.calls)
        // This device may have joined another vault since.
        importsHere(folder, files, isAllowed) { name, words -> backups()?.import(files, name, words) }
    }

    /**
     * Waits for what the other devices told to be here, for a moment at most: what is about to be played may have gone on elsewhere. At once where this device has
     * no place on a storage.
     */
    suspend fun awaitNews() {
        try {
            exchange.awaitNews(atMost = HEARD_WITHIN)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailed(e)
        }
    }

    /** Held for as long as a vault is being made of the words that were shown, until that is noted: what is read meanwhile would say that they are worth nothing. */
    private val confirming = Mutex()

    /** Whether a vault is being made of them, whatever became of the page that asked for it. */
    val isConfirming = MutableStateFlow(false)

    /** Once the vault that is being made is there, or is not to be. */
    suspend fun state(): VaultState {
        confirming.withLock { }
        return vault.await().state()
    }

    private val wordsForPin: Opening<WordsForPin> = Opening(scope) { WordsForPin(parts.database(), vault.await(), clock, elapsed, ioDispatcher) }

    /** What the 24 words do for the forgotten PIN of [profileId], which [setPin] writes. */
    suspend fun pinWords(profileId: String, setPin: suspend (Pin, WordsPass) -> Boolean): PinWords =
        wordsForPin.await().asPinWords(setPin) { onRight, onClose -> ForgottenPinWords(wordsForPin::await, profileId, isOnScreen, clipboard, onRight, onClose, isOnAComputer) }

    /** The origin of the storage that this device has a token of, null without one. */
    suspend fun storage(): String? = vault.await().place()?.origin

    /**
     * The words of a new vault, of which nothing is written yet; null when none can be made, or by whoever [isAllowed] tells is not to. That is asked again once
     * they are kept: the app may have been left meanwhile. [by] are the PINs that were given.
     */
    suspend fun prepare(by: List<PinPass> = emptyList(), isAllowed: () -> Boolean): CopyableWords? {
        if (!isAllowed()) return null
        val prepared = vault.await().prepareToCopy(description(), by) ?: return null
        val round = shown.incrementAndGet()
        // Before they show: the process may end at any time.
        try {
            noting.withLock { note(areShown = true) }
        } catch (e: Exception) {
            prepared.close()
            throw e
        }
        return AllowedWords(prepared, isAllowed, confirming, isConfirming) { forgetNote(round) }
    }

    private class AllowedWords(
        private val prepared: CopyableWords, private val isAllowed: () -> Boolean, private val confirming: Mutex, private val isConfirming: MutableStateFlow<Boolean>,
        private val onMade: suspend () -> Unit,
    ) : CopyableWords by prepared {
        override suspend fun confirm(typed: List<String>): WordsCheck = made { prepared.confirm(typed) }

        override suspend fun confirmKept(): WordsCheck = made { prepared.confirmKept() }

        /** To its end, though the page is left meanwhile: a vault that is made is noted as such. */
        private suspend fun made(confirm: suspend () -> WordsCheck): WordsCheck = confirming.withLock {
            if (!isAllowed()) return@withLock WordsCheck.REFUSED
            isConfirming.value = true
            try {
                withContext(NonCancellable) { confirm().also { if (it == WordsCheck.MADE) onMade() } }
            } finally {
                isConfirming.value = false
            }
        }
    }

    /** How many times words were to show: what is noted of those before is not to go over what is of the last ones. */
    private val shown = AtomicInteger()
    private val noting = Mutex()

    /** That words were shown, never which, until a vault is made of them or the user knows that they are worth nothing. */
    private suspend fun note(areShown: Boolean) {
        val database = parts.database()
        withContext(ioDispatcher) { DeviceSettingStore(database, clock).run { if (areShown) put(WORDS_SHOWN_KEY, "1") else remove(WORDS_SHOWN_KEY) } }
    }

    private suspend fun forgetNote(round: Int) = try {
        noting.withLock { if (round == shown.get()) note(areShown = false) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // It is told once more at worst.
    }

    /** The user reads that the words shown before are worth nothing. */
    suspend fun lossIsTold() = forgetNote(shown.get())

    /** Whether words were shown that no vault was made of, whatever became of the page or of the app: they are worth nothing. Not while there are some. */
    suspend fun lostWords(): Boolean {
        confirming.withLock { }
        if (visit?.making?.words?.isNotEmpty() == true) return false
        return try {
            val database = parts.database()
            withContext(ioDispatcher) { DeviceSettingStore(database, clock).get(WORDS_SHOWN_KEY) != null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /** The storages as this device reaches them: none writes anything of the vault before the exchange under way is over, and [by] gives the PINs that were given. */
    suspend fun storages(by: () -> List<PinPass> = { emptyList() }): Storages {
        val household = vault.await()
        val database = parts.database()
        return deviceStorages(
            exchange, VaultOnStorage(household, ioDispatcher), JoinByWords(database, household, clock, ioDispatcher), JoinByShortCode(database, household, clock, ioDispatcher),
            JoinByShownCode(database, household, clock, ioDispatcher, network, storageClient::toldGuestAt),
            HostsInQuestion(database, household, clock, ioDispatcher) { exchange.engine.value?.askAgain() }, description(),
            storageClient::creationAt, storageClient::recoveryAt, storageClient::guestAt, storageClient::toldGuestAt, by,
        )
    }

    /** One for all that opens its page: a code that is left makes way for the next one there. */
    private val members: Opening<HouseholdDevices> = Opening(scope) {
        DevicesOfHousehold(parts.database(), vault.await(), exchange, authorClock.await(), clock, ioDispatcher, storageClient::hostAt, { place -> storageClient.recoveryAt(place.origin) }, network = network)
    }

    /**
     * The devices of the vault, none of which is changed, nor another one added, by whoever [isAllowed] tells is not to: that is asked at each step. [by] gives the PINs that were given, for
     * another one to be added. Nothing is opened before the first call.
     */
    fun devices(by: () -> List<PinPass> = { emptyList() }, isAllowed: () -> Boolean): HouseholdDevices = LateDevices(members::await).guarded { isAllowed() }.givenBy(by)

    /** What came of the last device that was to be added, for whoever opens the page of the vault next. */
    val untold = Untold()

    /** The same of a backup that was being taken into the vault. */
    private val untoldImport = Untold()

    /** What tells whether the time of the device is right, for what else writes for the other devices. */
    suspend fun guardOfTheClock(): AuthorClockGuard = authorClock.await()

    /** What the storage makes of the time of this device: no earlier than what it reads. */
    suspend fun earliest(): () -> Instant = authorClock.await()::earliest

    /** What the providers refused to a former launch: a source that another device added is asked for by the app itself, and is not to be by each launch. */
    suspend fun keptRefusals(): KeptRefusals = KeptRefusals(parts.database(), clock)

    /** The only one there is: the exchange and the backups date and seal the same changes, one after the other. */
    private val journal: Opening<ChangeJournal> = Opening(scope) {
        val database = parts.database()
        ChangeJournal(database, vault.await(), parts.secrets(), parts.records(), authorClock.await(), OwnSettingStore(DeviceSettingStore(database, clock)), description().name, ioDispatcher)
    }

    private val receiver: Opening<RecordReceiver> = Opening(scope) {
        val database = parts.database()
        RecordReceiver(
            database, parts.secrets(), parts.registry(), SourceStore(database, clock), ProfileStore(database, clock), parts.matcher(), parts.records(), authorClock.await(), ioDispatcher, isListPerSource = isListPerSource,
            onStopped = { record, at -> heard.stopped(record, at, isNews = current?.isHearingNews == true) }, onTold = { record, stop -> heard.told(record, stop) },
        )
    }

    /** The exchange in use, null before the first: it knows whether what is received was told just now. */
    @Volatile
    private var current: SyncEngine? = null

    /** Opened, it tells the settings of this device to the others: the exchange alone asks for it. */
    private val settingsHere: Opening<DeviceSettingExchange?> = Opening(scope) {
        card?.let { settingExchange(parts.database(), parts.identity(), parts.records(), authorClock.await(), it(), ioDispatcher, onSettings) }
    }

    private suspend fun engine(household: HouseholdVault, place: StoragePlace): SyncEngine {
        val database = parts.database()
        return SyncEngine(
            database, household, storageClient.journalAt(place),
            journal.await(), receiver.await(), parts.guides(), authorClock.await(), parts.secrets(), clock, ioDispatcher, appVersion, device = settingsHere.await(), viewing = viewing, isListPerSource = isListPerSource,
        ).also { current = it }
    }

    private companion object {
        const val ANDROID = "android"
        const val WORDS_SHOWN_KEY = "vault_words_shown"
        val BACKUP_RETRY = 5.minutes

        /** How long a movie waits for them at most. */
        val HEARD_WITHIN = 2_500.milliseconds
    }
}
