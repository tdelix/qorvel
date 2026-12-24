package io.github.zimbrel.qorvel.ui

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.DeviceIdStore
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideContentStore
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.SeriesStore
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
import io.github.zimbrel.qorvel.core.refresh.SourceFailures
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import okhttp3.OkHttpClient
import kotlin.time.Clock
import kotlin.time.Instant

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
    /** The build's fixed date: the user's gestures are refused while the device reads an earlier time. */
    private val buildTime: Instant = Instant.fromEpochMilliseconds(0),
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

    val movies: Opening<MovieStore> = Opening(scope) { MovieStore(database.await(), vault.await(), clock, ioDispatcher) }

    val series: Opening<SeriesStore> = Opening(scope) { SeriesStore(database.await(), vault.await(), clock, ioDispatcher) }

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

    private val sourceFailures = SourceFailures()

    /** Imports the sources, every one through [pacer]: two of the same host never go at once. */
    val importer: Opening<SourceImporter> = Opening(scope) {
        SourceImporter(sources.await(), channels.await(), guideMatches.await(), announcedGuides.await(), readers, clock, ioDispatcher, appVersion, sourceFailures)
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
            XmltvReader(net, cacheFolder, ioDispatcher),
            clock,
            ioDispatcher,
            deviceLanguages = deviceLanguages,
            freeSpace = freeSpace,
            appVersion = appVersion,
        ).also { it.purgeOrphans() }
    }

    private val refreshes: Opening<RefreshSchedule> = Opening(scope) {
        schedule(sources.await().observe().combine(sourceFailures.all) { sources, failed -> sources.map { it.refreshPlan(failed[it.id]) } }, ::refreshSource)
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
            series = series.await(),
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
        onRefresh = { id ->
            sourceFlow.forgetMovieDetails(id)
            movies.await().expire(id)
            series.await().expire(id)
        },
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

    /** What names this device: the clock of its records and its vault are to share this very one, as the vault may change it. */
    private val deviceIdentity: Opening<DeviceIdentity> = Opening(scope) { DeviceIdStore(DeviceSettingStore(database.await(), clock), ioDispatcher).loadOrCreate() }

    /** The clock of the user's changes: the same on every screen, and the device's own id. */
    private val overlayClock: Opening<HybridLogicalClock> = Opening(scope) {
        val settings = DeviceSettingStore(database.await(), clock)
        HybridLogicalClock(deviceIdentity.await(), clock, buildTime, DeviceSettingHlcStore(settings, ioDispatcher))
    }

    /** The user's gestures over the lists. */
    val overlayEditor: Opening<OverlayEditor> = Opening(scope) { OverlayEditor(database.await(), vault.await(), overlayClock.await(), ioDispatcher) }

    /**
     * The channels without a guide and those the user gave one, now and each time they change. The adult channels stay out until a
     * screen can ask for the PIN that shows them.
     */
    fun guideGaps(): Flow<GuideGaps> = flow {
        emitAll(guideMatches.await().gaps(showsAdults = false))
    }

    /** What a channel of the source [sourceId] can be given by the guides. */
    suspend fun guideOffers(sourceId: String): List<GuideOffer> = guideMatches.await().offers(sourceId, showsAdults = false)

    /** The name and the provider's number of each channel of the source [sourceId], by key. */
    suspend fun channelNames(sourceId: String): Map<String, Pair<String, Int?>> =
        channels.await().names(sourceId).associate { it.key to (it.name to it.number) }

    /**
     * Gives the channel the [guide] chosen, null for what QorveL finds by itself: for the whole household, so from a child's profile
     * not without its [pass]. As on the TV, it is written on each quality of the line of the channel.
     */
    fun chooseGuide(channel: Channel, guide: GuideChannel?, pass: PinPass?): Deferred<SettingEnd> = settingTheDevice(pass) {
        val lists = effectiveLists.await()
        val profile = profileId()
        val line = lists.variantsOf(profile, listOf(channel)).values.flatten().ifEmpty { listOf(channel) }.distinct()
        val delivered = lists.delivered(line)
        // One that its provider no longer delivers has no channel left to change.
        if (channel !in delivered) return@settingTheDevice false
        val qualities = line.mapNotNull(delivered::get).sortedByDescending { it.item == channel }
        overlayEditor.await().profile(profile).correctChannels(qualities, ChannelCorrection.Guide(guide), pass = pass) is HlcResult.Issued
    }

    /** How the profile in use looks at the groups; by country at first. */
    suspend fun groupMode(): GroupMode = viewing("mode of the groups", GroupMode.COUNTRY) { it.layout().groupMode ?: GroupMode.COUNTRY }

    /** Keeps [mode] for the profile in use. It is its own look at the lists: no PIN is asked of a child. */
    fun chooseGroupMode(mode: GroupMode): Deferred<SettingEnd> = changingView("mode of the groups") { it.setGroupMode(mode) }

    /** Whether the profile in use shows the qualities of a channel as one line; they are by default. */
    suspend fun groupsVariants(): Boolean = viewing("qualities as one line", true) { it.layout().groupsVariants }

    fun groupVariants(isGrouped: Boolean): Deferred<SettingEnd> = changingView("qualities as one line") { it.setVariantsGrouped(isGrouped) }

    /** Whether the lists of the profile in use show the names without their country prefix nor their quality marks; they do by default. */
    suspend fun simplifiesNames(): Boolean = viewing("simplified names", true) { it.layout().simplifiesNames }

    fun simplifyNames(isSimplified: Boolean): Deferred<SettingEnd> = changingView("simplified names") { it.setNamesSimplified(isSimplified) }

    /** Reads how the profile in use looks at the lists; [default] when it cannot be read. */
    private suspend fun <T> viewing(what: String, default: T, read: suspend (ProfileOverlay) -> T): T = try {
        withContext(ioDispatcher) { read(overlayEditor.await().profile(profileId())) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        warn("$what could not be read: ${e::class.simpleName}")
        default
    }

    private fun changingView(what: String, write: suspend (ProfileOverlay) -> HlcResult?): Deferred<SettingEnd> = scope.async {
        try {
            if (write(overlayEditor.await().profile(profileId())) is HlcResult.Issued) SettingEnd.DONE else SettingEnd.FAILED
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("$what could not be kept: ${e::class.simpleName}")
            SettingEnd.FAILED
        }
    }

    /** The id of the profile whose lists are shown. */
    suspend fun profileId(): String = ProfileStore(database.await(), clock).current().id

    override fun close() {
        scope.cancel()
        net.close()
    }
}
