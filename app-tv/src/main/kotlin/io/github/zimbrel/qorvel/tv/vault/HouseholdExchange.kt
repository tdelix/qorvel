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
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.sync.SourceIndexPublisher
import io.github.zimbrel.qorvel.core.sync.SourceNews
import io.github.zimbrel.qorvel.core.sync.SyncEngine
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.sync.whileInFront
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.StoragePlace
import io.github.zimbrel.qorvel.syncclient.HttpAttachmentStorage
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpSyncStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import kotlinx.coroutines.flow.Flow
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
 * The exchange of the vault that [household] opens with its storage while the app is [inFront], giving way to what is watched, [viewing]. Neither [parts] nor a client is asked for before this
 * device has a place on a storage.
 *
 * @param okHttp the client of the app. The storage is no provider: it has none of the limits and of the times that these are given.
 * @param ioContext where it reads and writes the database, which nobody waits for.
 * @param deviceName what the others call this device.
 * @param appVersion the one that runs: what another version could not read is read again after an update.
 */
internal fun householdExchange(
    household: suspend () -> HouseholdVault,
    parts: suspend () -> ExchangeParts,
    okHttp: OkHttpClient,
    inFront: Flow<Boolean>,
    viewing: Flow<Viewing>,
    clock: Clock,
    ioContext: CoroutineContext,
    deviceName: () -> String,
    appVersion: String,
    onFailed: (Exception) -> Unit,
): VaultExchange {
    val client by lazy { okHttp.ofStorage() }
    return VaultExchange(
        household, inFront, { opened, place -> parts().engine(opened, client, place, viewing, clock, ioContext, deviceName(), appVersion) },
        beside = { engine -> parts().sourcesOf(household(), clock, ioContext, onFailed)?.follow(engine) }, onFailed = onFailed,
    )
}

private fun OkHttpClient.ofStorage(): HttpClient {
    val patient = newBuilder().readTimeout(LONGEST_SILENCE.toJavaDuration()).build()
    return HttpClient(OkHttp) { engine { preconfigured = patient } }
}

/** The files that the storage of [household] keeps, asked for while the app is [inFront] alone. No client is made before the first of them. */
internal fun attachmentsOf(household: suspend () -> HouseholdVault, okHttp: OkHttpClient, inFront: Flow<Boolean>): AttachmentStorage {
    val client by lazy { okHttp.ofStorage() }
    suspend fun stored(): AttachmentStorage {
        val place = household().place() ?: throw IOException("no storage")
        return HttpAttachmentStorage(HttpSyncStore(client, place.origin, place.vault, place.deviceToken))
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
    client: HttpClient,
    place: StoragePlace,
    viewing: Flow<Viewing>,
    clock: Clock,
    ioContext: CoroutineContext,
    deviceName: String,
    appVersion: String,
) = SyncEngine(
    database, household, HttpJournalStorage(client, place.origin, place.vault, place.deviceToken),
    ChangeJournal(database, household, secrets, records, guard, OwnSettingStore(DeviceSettingStore(database, clock)), deviceName, ioContext),
    RecordReceiver(database, secrets, registry, SourceStore(database, clock), ProfileStore(database, clock), matcher, records, guard, ioContext),
    guides, guard, secrets, clock, ioContext, appVersion, device = settings, viewing = viewing,
)

/** The storage is heard from every 25 s while its announcements are listened to: past the 10 s of OkHttp, they would be cut all the time. */
private val LONGEST_SILENCE = 90.seconds
