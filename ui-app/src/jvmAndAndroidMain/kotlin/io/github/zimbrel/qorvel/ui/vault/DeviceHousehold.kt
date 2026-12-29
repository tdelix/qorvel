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
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.refresh.KeptRefusals
import io.github.zimbrel.qorvel.core.resume.HeardElsewhere
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingExchange
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.sync.ChangeJournal
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.sync.SyncEngine
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.HostsInQuestion
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.JoinByShortCode
import io.github.zimbrel.qorvel.core.vault.JoinByWords
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.StoragePlace
import io.github.zimbrel.qorvel.core.vault.VaultOnStorage
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.Opening
import io.github.zimbrel.qorvel.tv.vault.BackupNews
import io.github.zimbrel.qorvel.tv.vault.KeptKeys
import io.github.zimbrel.qorvel.tv.vault.ReceivedSources
import io.github.zimbrel.qorvel.tv.vault.StorageClient
import io.github.zimbrel.qorvel.tv.vault.Storages
import io.github.zimbrel.qorvel.tv.vault.attachmentsOf
import io.github.zimbrel.qorvel.tv.vault.clockGuard
import io.github.zimbrel.qorvel.tv.vault.deviceStorages
import io.github.zimbrel.qorvel.tv.vault.settingExchange
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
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
 * @param elapsed as [KeptKeys] has it.
 * @param keyIsInFile as [io.github.zimbrel.qorvel.core.secret.DeviceKey.isInFile].
 */
internal class DeviceHousehold(
    private val scope: CoroutineScope,
    private val parts: HouseholdParts,
    private val storageClient: StorageClient,
    private val inFront: Flow<Boolean>,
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
    private val onFailed: (Exception) -> Unit,
    private val onBackupFailed: (Exception) -> Unit = onFailed,
    private val onBackupStopped: (why: String) -> Unit = {},
    val elapsed: () -> Duration = { System.nanoTime().nanoseconds },
) {
    val vault: Opening<HouseholdVault> = Opening(scope) { HouseholdVault(parts.database(), parts.secrets(), parts.identity(), clock, ioDispatcher) }

    /** What tells whether the time of the device is right: the only one of the database, as whatever writes for the other devices is to be told the same. */
    private val authorClock: Opening<AuthorClockGuard> = Opening(scope) { clockGuard(parts.database(), clock, ioDispatcher) }

    private val exchange = VaultExchange(vault::await, inFront, ::engine, beside = storageClient::askAgainOnAnotherNetwork, onFailed = onFailed)

    /** How the exchange goes, [SyncState.STOPPED] when there is none. */
    val exchangeState: StateFlow<SyncState> get() = exchange.state

    val received: ReceivedSources = ReceivedSources(scope, parts.database, vault::await, parts.secrets, attachmentsOf(vault::await, storageClient, inFront), ioDispatcher)

    /** Whether the page of the vault is on the screen, of which no picture is to be taken then. */
    val isOnScreen = MutableStateFlow(false)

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

    /** The way back from a backup; null where the app writes and reads none. */
    suspend fun restores(): Restores? = backups()?.let { made ->
        val database = parts.database()
        val folder = ReadFolder(made.folders)
        restoresHere(exchange, folder, BackupFiles(database, made.id, clock, ioDispatcher, folder::current, calls = made.folders.calls), VaultRestore(vault.await(), receiver.await(), ioDispatcher), description())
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

    suspend fun state(): VaultState = vault.await().state()

    /** The origin of the storage that this device has a token of, null without one. */
    suspend fun storage(): String? = vault.await().place()?.origin

    /**
     * The words of a new vault, of which nothing is written yet; null when none can be made, or by whoever [isAllowed] tells is not to. That is asked again once
     * they are typed back: the app may have been left meanwhile.
     */
    suspend fun prepare(isAllowed: () -> Boolean): ShownWords? =
        if (isAllowed()) vault.await().prepare(description())?.let { AllowedWords(it, isAllowed) } else null

    private class AllowedWords(private val prepared: ShownWords, private val isAllowed: () -> Boolean) : ShownWords by prepared {
        override suspend fun confirm(typed: List<String>): WordsCheck = if (isAllowed()) prepared.confirm(typed) else WordsCheck.REFUSED
    }

    /** The storages as this device reaches them: none writes anything of the vault before the exchange under way is over. */
    suspend fun storages(): Storages {
        val household = vault.await()
        val database = parts.database()
        return deviceStorages(
            exchange, VaultOnStorage(household, ioDispatcher), JoinByWords(database, household, clock, ioDispatcher), JoinByShortCode(database, household, clock, ioDispatcher),
            HostsInQuestion(database, household, clock, ioDispatcher) { exchange.engine.value?.askAgain() }, description(),
            storageClient::creationAt, storageClient::recoveryAt, storageClient::guestAt,
        )
    }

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
            database, parts.secrets(), parts.registry(), SourceStore(database, clock), ProfileStore(database, clock), parts.matcher(), parts.records(), authorClock.await(), ioDispatcher,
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
            journal.await(), receiver.await(), parts.guides(), authorClock.await(), parts.secrets(), clock, ioDispatcher, appVersion, device = settingsHere.await(), viewing = viewing,
        ).also { current = it }
    }

    private companion object {
        const val ANDROID = "android"
        val BACKUP_RETRY = 5.minutes

        /** How long a movie waits for them at most. */
        val HEARD_WITHIN = 2_500.milliseconds
    }
}
