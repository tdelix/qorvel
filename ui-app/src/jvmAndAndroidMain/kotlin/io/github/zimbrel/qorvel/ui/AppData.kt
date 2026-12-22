package io.github.zimbrel.qorvel.ui

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideContentStore
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.net.HostPacer
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.refresh.AnnouncedGuides
import io.github.zimbrel.qorvel.core.refresh.GuideImporter
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.AccountParts
import io.github.zimbrel.qorvel.tv.sources.SourceAccounts
import io.github.zimbrel.qorvel.tv.sources.SourceFlow
import io.github.zimbrel.qorvel.tv.sources.SourceManager
import io.github.zimbrel.qorvel.tv.sources.SourceParts
import io.github.zimbrel.qorvel.core.refresh.refreshPlan
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReader
import io.github.zimbrel.qorvel.tv.Opening
import io.github.zimbrel.qorvel.tv.work.ForegroundRefreshTasks
import io.github.zimbrel.qorvel.tv.work.RefreshEnd
import io.github.zimbrel.qorvel.tv.work.RefreshSchedule
import io.github.zimbrel.qorvel.tv.work.endOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.io.files.Path
import okhttp3.OkHttpClient
import kotlin.time.Clock

/**
 * What the phone and the desktop app keep: the local database, the vault, the sources and their lists, the guides, and the
 * refreshes of both while the app is open. Nothing runs once [close] is called, and no task outlives the app (no service, no alarm).
 * What depends on the platform comes in: the driver, the device key, the network client, the folders, the dispatcher, the clock.
 *
 * @param ioDispatcher where everything runs, the database included: one thread at a time (`limitedParallelism(1)`), so that two
 *   connections of the database file never write at once; SQLite refuses at once, not after the wait, a transaction whose read is out of date.
 * @param inFront whether the app is in front: nothing is asked of a provider otherwise.
 * @param mayUpdate whether the refreshes may run: in front, and not in a small window, which shows but updates nothing.
 * @param storageMayPass whether a failure of the platform's database may pass on a new try (locked) and not stay (damaged, full).
 */
class AppData(
    private val openDriver: () -> SqlDriver,
    private val deviceKey: DeviceKey,
    okHttp: OkHttpClient,
    private val cacheFolder: Path,
    private val ioDispatcher: CoroutineDispatcher,
    val clock: Clock,
    private val appVersion: String,
    private val storageMayPass: (Throwable) -> Boolean,
    inFront: StateFlow<Boolean>,
    private val mayUpdate: StateFlow<Boolean>,
    private val deviceLanguages: () -> List<String> = { emptyList() },
    private val freeSpace: () -> Long = { Long.MAX_VALUE },
    private val warn: (String) -> Unit = {},
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /** Spares each server a burst, of requests and streams together. */
    private val pacer = HostPacer()

    val net: NetClient = NetClient(okHttp, NetConfig(appVersion = appVersion), ioDispatcher, inFront, pacer)

    val database: Opening<QorvelDatabase> = Opening(scope) {
        val driver = openDriver()
        try {
            createDatabase(driver).also { ProfileStore(it, clock).ensureDefault() }
        } catch (e: Exception) {
            driver.close()
            throw e
        }
    }

    val vault: Opening<CipherSecretVault> = Opening(scope) {
        val database = database.await()
        openSecretVault(deviceKey, AesGcmCipher, SourceStore(database, clock), DeviceSettingStore(database, clock), ioDispatcher)
    }

    /** The one way to add, change and delete sources: imports rely on there being no other. */
    val sources: Opening<SourceRegistry> = Opening(scope) { SourceRegistry(SourceStore(database.await(), clock), vault.await(), ioDispatcher) }

    val channels: Opening<ChannelStore> = Opening(scope) { ChannelStore(database.await(), vault.await(), ioDispatcher) }

    val movies: Opening<MovieStore> = Opening(scope) { MovieStore(database.await(), vault.await(), ioDispatcher) }

    val guideMatches: Opening<EpgMatchStore> = Opening(scope) { EpgMatchStore(database.await(), ioDispatcher) }

    val guides: Opening<GuideStore> = Opening(scope) { GuideStore(database.await(), vault.await(), guideMatches.await(), clock, ioDispatcher) }

    /** The channels as each profile organises them, made from the lists the importers wrote. */
    val effectiveLists: Opening<EffectiveListStore> = Opening(scope) { EffectiveListStore(database.await(), vault.await(), ioDispatcher) }

    private val readers = SourceReaders(net, cacheFolder, clock, ioDispatcher)

    val announcedGuides: Opening<AnnouncedGuides> = Opening(scope) {
        AnnouncedGuides(
            sources.await(), channels.await(), guides.await(),
            importGuide = { guideImporter.await().import(it) },
            importDue = { refreshGuide(it) },
        )
    }

    /** Imports the sources, every one through [pacer]: two of the same host never go at once. */
    val importer: Opening<SourceImporter> = Opening(scope) {
        SourceImporter(sources.await(), channels.await(), guideMatches.await(), announcedGuides.await(), readers, clock, ioDispatcher, appVersion)
            .also {
                it.purgeOrphans()
                it.replayStoredLists()
            }
    }

    val guideImporter: Opening<GuideImporter> = Opening(scope) {
        GuideImporter(
            guides.await(),
            GuideContentStore(database.await(), ioDispatcher),
            guideMatches.await(),
            ProfileStore(database.await(), clock),
            XmltvReader(net, ioDispatcher),
            clock,
            ioDispatcher,
            deviceLanguages = deviceLanguages,
            freeSpace = freeSpace,
            appVersion = appVersion,
        ).also { it.purgeOrphans() }
    }

    private val refreshes: Opening<RefreshSchedule> = Opening(scope) {
        schedule(sources.await().observe().map { sources -> sources.map { it.refreshPlan() } }, ::refreshSource)
    }

    private val guideRefreshes: Opening<RefreshSchedule> = Opening(scope) { schedule(guides.await().observePlans(), ::refreshGuide) }

    private fun schedule(plans: Flow<List<RefreshPlan>>, refresh: suspend (String) -> RefreshEnd) =
        RefreshSchedule(plans, ForegroundRefreshTasks(scope, mayUpdate, clock, refresh), clock, warn).also { scope.launch { it.follow() } }

    private suspend fun refreshSource(sourceId: String): RefreshEnd = endOf(storageMayPass = storageMayPass, warn = warn) {
        importer.await().importIfDue(sourceId)
    }

    private suspend fun refreshGuide(guideId: String): RefreshEnd = endOf(storageMayPass = storageMayPass, warn = warn) {
        guideImporter.await().importIfDue(guideId)
    }

    /** The sources as the screens add and open them, the TV's flow: its imports outlive the screen that started them. */
    val sourceFlow: SourceFlow = SourceFlow(
        scope,
        failureOf = ::dataFailure,
        addGuides = { announcedGuides.await().addDue(it) },
    ) {
        SourceParts(
            registry = sources.await(),
            setup = SourceSetup(sources.await(), readers),
            importer = importer.await(),
            channels = channels.await(),
            movies = movies.await(),
            readers = readers,
            memoryOnly = vault.await().storage == VaultStorage.MEMORY_ONLY,
        ).also {
            refreshes.start()
            guideRefreshes.start()
        }
    }

    /** The sources and the guides, for the screens that manage them: the TV's own, over the same stores. */
    val sourceManager: SourceManager = SourceAccounts(
        scope, sourceFlow,
        retried = { read -> flow { emitAll(read()) } },
        write = ::settingTheDevice,
    ) {
        AccountParts(
            sources.await(), channels.await(), importer.await(), guides.await(), guideImporter.await(), announcedGuides.await(),
            memoryOnly = vault.await().storage == VaultStorage.MEMORY_ONLY, clock = clock,
        )
    }

    /** Changes what holds for every profile: from a child's, not without its [pass]. [change] says whether it was made. */
    private fun settingTheDevice(pass: PinPass?, change: suspend () -> Boolean): Deferred<SettingEnd> = scope.async {
        try {
            val viewer = ProfileStore(database.await(), clock).current()
            when {
                viewer.isChild && viewer.id != pass?.profileId -> SettingEnd.LOCKED
                change() -> SettingEnd.DONE
                else -> SettingEnd.FAILED
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("a change of the sources failed: ${e::class.simpleName}")
            SettingEnd.FAILED
        }
    }

    private fun dataFailure(failure: Exception): DataFailure {
        val said = generateSequence<Throwable>(failure) { it.cause }.joinToString(" ") { it.message.orEmpty() }
        return when {
            said.contains("SQLITE_CORRUPT") -> DataFailure.DAMAGED
            said.contains("SQLITE_FULL") -> DataFailure.STORAGE_FULL
            else -> DataFailure.OTHER
        }
    }

    /**
     * Opens the database and follows the sources and the guides from now on: each is refreshed when it is late, as the app opens,
     * then every period while [mayUpdate] holds. Called once, as the app opens.
     */
    suspend fun open() {
        database.await()
        listOf(refreshes, guideRefreshes).forEach { schedule ->
            val ended = endOf(storageMayPass = storageMayPass, warn = warn) { schedule.await().catchUp() }
            if (ended == RefreshEnd.TRY_AGAIN) warn("refreshes at opening to be tried again")
        }
    }

    /** The id of the profile whose lists are shown. */
    suspend fun profileId(): String = ProfileStore(database.await(), clock).current().id

    override fun close() {
        scope.cancel()
        net.close()
    }
}
