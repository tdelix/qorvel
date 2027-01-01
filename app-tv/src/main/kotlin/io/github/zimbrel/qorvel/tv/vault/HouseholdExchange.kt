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
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.core.resume.HeardElsewhere
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.settings.DeviceSettingExchange
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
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
import io.github.zimbrel.qorvel.core.sync.followNames
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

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
    /** Told of what the other devices play. */
    val heard: HeardElsewhere? = null,
    /** What names for the others what was watched here. Opened as [sources] are. */
    val names: (suspend () -> WatchedNames)? = null,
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
 * @param storages what talks to that one.
 * @param ioContext where it reads and writes the database, which nobody waits for.
 * @param journal the only one there is ([changeJournal]).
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
    journal: suspend () -> ChangeJournal,
    appVersion: String,
    isListPerSource: Boolean = IS_LIST_PER_SOURCE,
    onFailed: (Exception) -> Unit,
): VaultExchange = VaultExchange(
    household, inFront, { opened, place -> parts().engine(opened, storages.journalAt(place), viewing, clock, ioContext, journal(), appVersion, isListPerSource) },
    beside = { engine -> besideExchange(engine, household, parts, storages, viewing, clock, ioContext, onFailed) },
    onFailed = onFailed,
)

/** What goes on beside the exchange of [engine], each beside the others, with the same as [householdExchange]: the names of what was watched stop nothing, whatever becomes of them. */
internal suspend fun besideExchange(
    engine: SyncEngine,
    household: suspend () -> HouseholdVault,
    parts: suspend () -> ExchangeParts,
    storages: StorageClient,
    viewing: Flow<Viewing>,
    clock: Clock,
    ioContext: CoroutineContext,
    onFailed: (Exception) -> Unit,
) {
    coroutineScope {
        launch { storages.askAgainOnAnotherNetwork(engine) }
        val opened = parts()
        opened.names?.let { names -> launch { followNames(names, engine, viewing, onFailed) } }
        opened.sourcesOf(household(), clock, ioContext, onFailed)?.follow(engine)
    }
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
    journal: ChangeJournal,
    appVersion: String,
    isListPerSource: Boolean = IS_LIST_PER_SOURCE,
): SyncEngine {
    lateinit var engine: SyncEngine
    engine = SyncEngine(
        database, household, storage, journal,
        recordReceiver(
            database, secrets, registry, matcher, records, guard, clock, ioContext, isListPerSource,
            onStopped = { record, at -> heard?.stopped(record, at, engine.isHearingNews) },
            onTold = { record, stop -> heard?.told(record, stop) },
        ),
        guides, guard, secrets, clock, ioContext, appVersion, device = settings, viewing = viewing, isListPerSource = isListPerSource,
    )
    return engine
}

/** What dates and seals the changes of this device, [deviceName] for the others: there is to be one, as the exchange and the backups do the same, one after the other. */
internal fun changeJournal(
    database: QorvelDatabase,
    household: HouseholdVault,
    secrets: CipherSecretVault,
    records: HybridLogicalClock,
    guard: AuthorClockGuard,
    clock: Clock,
    deviceName: String,
    ioContext: CoroutineContext,
) = ChangeJournal(database, household, secrets, records, guard, OwnSettingStore(DeviceSettingStore(database, clock)), deviceName, ioContext)

/** What merges here what comes of the household, by an exchange or by a backup, on the one clock of the [records] of the database and its [guard]. [onStopped] and [onTold] as there. */
internal fun recordReceiver(
    database: QorvelDatabase,
    secrets: CipherSecretVault,
    registry: SourceRegistry,
    matcher: EpgMatchStore,
    records: HybridLogicalClock,
    guard: AuthorClockGuard,
    clock: Clock,
    ioContext: CoroutineContext,
    isListPerSource: Boolean = IS_LIST_PER_SOURCE,
    onStopped: (record: SharedRecord.Resume, stoppedAt: Long) -> Unit = { _, _ -> },
    onTold: (record: SharedRecord.Resume, stop: ResumePoint?) -> Unit = { _, _ -> },
) = RecordReceiver(
    database, secrets, registry, SourceStore(database, clock), ProfileStore(database, clock), matcher, records, guard, ioContext, isListPerSource = isListPerSource, onStopped = onStopped, onTold = onTold,
)
