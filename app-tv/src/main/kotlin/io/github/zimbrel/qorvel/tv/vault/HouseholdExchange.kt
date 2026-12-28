package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.settings.DeviceSettingExchange
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.sync.AttachmentStorage
import io.github.zimbrel.qorvel.core.sync.ChangeJournal
import io.github.zimbrel.qorvel.core.sync.DepositedSources
import io.github.zimbrel.qorvel.core.sync.HouseholdSources
import io.github.zimbrel.qorvel.core.sync.JournalStorage
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.sync.SourceIndexPublisher
import io.github.zimbrel.qorvel.core.sync.SourceNews
import io.github.zimbrel.qorvel.core.sync.SyncEngine
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.sync.whileInFront
import io.github.zimbrel.qorvel.core.vault.CreationStorage
import io.github.zimbrel.qorvel.core.vault.GuestStorage
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.RecoveryStorage
import io.github.zimbrel.qorvel.core.vault.StoragePlace
import io.github.zimbrel.qorvel.syncclient.HttpAttachmentStorage
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpPairedStorage
import io.github.zimbrel.qorvel.syncclient.HttpRecoveryStorage
import io.github.zimbrel.qorvel.syncclient.HttpSyncStore
import io.github.zimbrel.qorvel.syncclient.StoragePace
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import kotlinx.io.Sink
import okhttp3.OkHttpClient

/** What the exchange reads and writes on this device: the very ones of the app, where there is to be one alone. */
internal class ExchangeParts(
    val database: QorvelDatabase,
    val secrets: CipherSecretVault,
    val registry: SourceRegistry,
    val matcher: EpgMatchStore,
    val guides: GuideStore,
    val records: HybridLogicalClock,
    val guard: AuthorClockGuard,
    /** What has the settings of this device follow the others and tells them its own. */
    val settings: DeviceSettingExchange,
    /** What imports the sources of the household and tells their lists; nothing does without it. Opened once an exchange runs, which does not wait for it. */
    val sources: (suspend () -> SourceWork)? = null,
)

/**
 * What the app does of the sources of the household beside the exchange, by its one importer and as what plays allows.
 *
 * @param attachments where the lists are told.
 * @param onArrived told of what became of them, as are the next ones ([SourceNews]).
 */
internal class SourceWork(
    val importer: SourceImporter,
    val classifier: ChannelClassifier,
    val attachments: AttachmentStorage,
    val unlessPlaying: suspend (suspend () -> Unit) -> Boolean,
    val plays: Flow<Boolean>,
    val onArrived: suspend (sourceId: String) -> Unit,
    val onMoved: suspend (sourceId: String) -> Unit,
    val onGone: suspend (sourceId: String) -> Unit,
    val onChanged: suspend () -> Unit,
)

/**
 * What talks to the storages of vaults over the client of the app, [okHttp]: one for all that asks something of them, made with the first request. A storage is no
 * provider: it has none of the limits and of the times that these are given. An address that is no storage is left alone by all that asks it, until the end of its time or [networkChanges].
 */
internal class StorageClient(private val okHttp: OkHttpClient, private val networkChanges: Flow<Unit>) {
    private val client by lazy {
        val patient = okHttp.newBuilder().readTimeout(LONGEST_SILENCE.toJavaDuration()).build()
        HttpClient(OkHttp) { engine { preconfigured = patient } }
    }

    private val paces = ConcurrentHashMap<String, StoragePace>()

    private fun paceAt(origin: String) = paces.getOrPut(origin) { StoragePace(SinceBoot) }

    fun creationAt(origin: String): CreationStorage = HttpRecoveryStorage(client, origin, pace = paceAt(origin))

    fun recoveryAt(origin: String): RecoveryStorage = HttpRecoveryStorage(client, origin, pace = paceAt(origin))

    fun guestAt(origin: String): GuestStorage = HttpPairedStorage(client, origin, paceAt(origin))

    fun storeAt(place: StoragePlace) = HttpSyncStore(client, place.origin, place.vault, place.deviceToken, pace = paceAt(place.origin))

    fun journalAt(place: StoragePlace): JournalStorage = HttpJournalStorage(client, place.origin, place.vault, place.deviceToken, pace = paceAt(place.origin))

    /** Has [engine] ask its storage at once each time that this device is on another network. */
    suspend fun askAgainOnAnotherNetwork(engine: SyncEngine) = networkChanges.collect {
        paces.values.forEach(StoragePace::askAgain)
        engine.askAgain()
    }
}

/**
 * The exchange of the vault that [household] opens with its storage while the app is [inFront], giving way to what is watched, [viewing]. Neither [parts] nor a client is asked for before this
 * device has a place on a storage.
 *
 * @param storages what talks to that one.
 * @param ioContext where it reads and writes the database, which nobody waits for.
 * @param deviceName what the others call this device.
 * @param appVersion the one that runs: what another version could not read is read again after an update.
 */
internal fun householdExchange(
    household: suspend () -> HouseholdVault,
    parts: suspend () -> ExchangeParts,
    storages: StorageClient,
    inFront: Flow<Boolean>,
    viewing: Flow<Viewing>,
    clock: Clock,
    ioContext: CoroutineContext,
    deviceName: () -> String,
    appVersion: String,
    onFailed: (Exception) -> Unit,
): VaultExchange = VaultExchange(
    household, inFront, { opened, place -> parts().engine(opened, storages.journalAt(place), viewing, clock, ioContext, deviceName(), appVersion) },
    beside = { engine ->
        coroutineScope {
            launch { storages.askAgainOnAnotherNetwork(engine) }
            parts().sourcesOf(household(), clock, ioContext, onFailed)?.follow(engine)
        }
    },
    onFailed = onFailed,
)

/** The files that the storage of [household] keeps, asked for while the app is [inFront] alone. Nothing is made before the first of them. */
internal fun attachmentsOf(household: suspend () -> HouseholdVault, storages: StorageClient, inFront: Flow<Boolean>): AttachmentStorage {
    suspend fun stored(): AttachmentStorage {
        val place = household().place() ?: throw IOException("no storage")
        return HttpAttachmentStorage(storages.storeAt(place))
    }
    return object : AttachmentStorage {
        override suspend fun put(id: String, sealed: ByteArray) = stored().put(id, sealed)

        override suspend fun read(id: String, to: Sink, most: Long): Boolean = stored().read(id, to, most)

        override suspend fun keyring(): ByteArray = stored().keyring()
    }.whileInFront(inFront)
}

private suspend fun ExchangeParts.sourcesOf(household: HouseholdVault, clock: Clock, ioContext: CoroutineContext, onFailed: (Exception) -> Unit): HouseholdSources? {
    val work = sources?.invoke() ?: return null
    val publisher = SourceIndexPublisher(database, household, work.attachments, secrets, records, guard, clock, DeviceSettingStore(database, clock), ioContext)
    val deposited = DepositedSources(registry, work.importer, work.classifier, publisher, clock, work.unlessPlaying)
    return HouseholdSources(
        database, household, registry, guides, deposited, work.classifier, publisher, clock, ioContext, work.unlessPlaying, work.plays,
        SourceNews(work.onArrived, work.onMoved, work.onGone, work.onChanged), onFailed,
    )
}

internal fun ExchangeParts.engine(
    household: HouseholdVault,
    storage: JournalStorage,
    viewing: Flow<Viewing>,
    clock: Clock,
    ioContext: CoroutineContext,
    deviceName: String,
    appVersion: String,
) = SyncEngine(
    database, household, storage,
    ChangeJournal(database, household, secrets, records, guard, OwnSettingStore(DeviceSettingStore(database, clock)), deviceName, ioContext),
    RecordReceiver(database, secrets, registry, SourceStore(database, clock), ProfileStore(database, clock), matcher, records, guard, ioContext),
    guides, guard, secrets, clock, ioContext, appVersion, device = settings, viewing = viewing,
)

/** The storage is heard from every 25 s while its announcements are listened to: past the 10 s of OkHttp, they would be cut all the time. */
private val LONGEST_SILENCE = 90.seconds
