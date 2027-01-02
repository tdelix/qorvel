package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.classify.ChannelDatabase
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.db.CategoryArrangementStore
import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.core.db.FoundStandIns
import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderStore
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.db.RenameProposalStore
import io.github.zimbrel.qorvel.core.db.SetAsideCopy
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.db.SubscriptionNotices
import io.github.zimbrel.qorvel.core.db.VariantStore
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.epg.VariantProposal
import io.github.zimbrel.qorvel.core.export.ChannelListExport
import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.core.device.RecentRemovals
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelPolicy
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.LastCatalogueStore
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.device.ResumePlace
import io.github.zimbrel.qorvel.core.device.ResumeStore
import io.github.zimbrel.qorvel.core.device.SearchHistories
import io.github.zimbrel.qorvel.core.device.SearchHistory
import io.github.zimbrel.qorvel.core.device.SearchHistoryStore
import io.github.zimbrel.qorvel.core.device.ShownSource
import io.github.zimbrel.qorvel.core.device.ShownSourceStore
import io.github.zimbrel.qorvel.core.device.SmallWindowStore
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.device.StartScreenStore
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.movies.TitleSortStore
import io.github.zimbrel.qorvel.core.overlay.AUDIO_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.DeviceIdStore
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.overlay.RecentChannels
import io.github.zimbrel.qorvel.core.overlay.SUBTITLE_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.db.ALL_SOURCES
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideContentStore
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.EpisodeResumeStore
import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.TitleListStore
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.WatchHistoryStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.withdrawClosedLists
import io.github.zimbrel.qorvel.core.net.HostPacer
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.Online
import io.github.zimbrel.qorvel.core.overlay.UI_LANGUAGE
import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.ChildSourceAnswers
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.refresh.AnnouncedGuides
import io.github.zimbrel.qorvel.core.refresh.GuideHosts
import io.github.zimbrel.qorvel.core.refresh.GuideImportResult
import io.github.zimbrel.qorvel.core.refresh.GuideImporter
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import io.github.zimbrel.qorvel.core.refresh.SourceFailures
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.core.settings.OwnSettings
import io.github.zimbrel.qorvel.tv.groups.GroupsSource
import io.github.zimbrel.qorvel.tv.live.StreamServer
import io.github.zimbrel.qorvel.tv.organize.SameChannels
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.organize.shownIn
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.tv.profiles.PinWords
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
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvException
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReader
import io.github.zimbrel.qorvel.tv.Opening
import io.github.zimbrel.qorvel.core.db.EffectiveListUpkeep
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.playbackHeaders
import io.github.zimbrel.qorvel.tv.sources.SourcePlayback
import io.github.zimbrel.qorvel.tv.sources.localDay
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import io.github.zimbrel.qorvel.tv.ui.language.trackLanguages
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import io.github.zimbrel.qorvel.ui.groups.GroupLists
import io.github.zimbrel.qorvel.ui.live.RecentlyWatched
import io.github.zimbrel.qorvel.ui.live.withRecent
import io.github.zimbrel.qorvel.ui.movies.MovieData
import io.github.zimbrel.qorvel.ui.live.LiveHolder
import io.github.zimbrel.qorvel.ui.live.whileOpening
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.movies.MovieHolder
import io.github.zimbrel.qorvel.ui.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.TitleParts
import io.github.zimbrel.qorvel.ui.series.SeriesData
import io.github.zimbrel.qorvel.ui.vault.DeviceBackupFolders
import io.github.zimbrel.qorvel.tv.vault.DeviceTwins
import io.github.zimbrel.qorvel.tv.vault.HouseholdTwins
import io.github.zimbrel.qorvel.tv.vault.StorageClient
import io.github.zimbrel.qorvel.tv.vault.TwinParts
import io.github.zimbrel.qorvel.tv.vault.TwinsInTheApp
import io.github.zimbrel.qorvel.ui.vault.DeviceHousehold
import io.github.zimbrel.qorvel.ui.vault.HouseholdParts
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.ChannelGuide
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.completedBy
import io.github.zimbrel.qorvel.core.db.ofDays
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.epg.ShortGuides
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.FromList
import io.github.zimbrel.qorvel.tv.organize.GestureWriter
import io.github.zimbrel.qorvel.tv.organize.GestureWriters
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.Unlocked
import io.github.zimbrel.qorvel.tv.organize.asked
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import io.github.zimbrel.qorvel.tv.work.ForegroundRefreshTasks
import io.github.zimbrel.qorvel.tv.work.RefreshEnd
import io.github.zimbrel.qorvel.tv.work.RefreshSchedule
import io.github.zimbrel.qorvel.tv.work.endOf
import io.github.zimbrel.qorvel.tv.vault.clockGuard
import java.io.Writer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.io.files.Path
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideSearch
import io.github.zimbrel.qorvel.core.db.DayProgrammes
import io.github.zimbrel.qorvel.core.db.GuideDay
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.GuideWindows
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.resume.HeardElsewhere
import io.github.zimbrel.qorvel.core.search.SearchQuery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TimeSource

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
@OptIn(ExperimentalCoroutinesApi::class)
class AppData(
    private val openDriver: () -> SqlDriver,
    private val deviceKey: DeviceKey,
    okHttp: OkHttpClient,
    private val cacheFolder: Path,
    private val ioDispatcher: CoroutineDispatcher,
    val clock: Clock,
    val appVersion: String,
    private val storageMayPass: (Throwable) -> Boolean,
    internal val inFront: StateFlow<Boolean>,
    mayUpdate: StateFlow<Boolean>,
    private val deviceLanguages: () -> List<String> = { emptyList() },
    /** The time since the device started, its sleep included, which nobody can set: the waits after a wrong PIN are counted in it. */
    elapsed: () -> Duration = { System.nanoTime().nanoseconds },
    private val freeSpace: () -> Long = { Long.MAX_VALUE },
    private val warn: (String) -> Unit = {},
    /** What the app writes of itself, told here what it is never to hold; null where nothing is kept of it. */
    private val journal: AppJournal? = null,
    /** The build's fixed date: the user's gestures are refused while the device reads an earlier time. */
    private val buildTime: Instant = Instant.fromEpochMilliseconds(0),
    /** A source is gone for good: what plays of it is to stop. Called off the main thread. */
    private val onSourceDeleted: (String) -> Unit = {},
    /** A source is about to be merged with another one: what plays of it is to stop for good, but what plays in the place of a channel of another source, which [refreshing] stops meanwhile. Called as above. */
    private val onSourceMerging: (String) -> Unit = onSourceDeleted,
    /** Runs a download a gesture of the viewer brings, of these sources or of a guide of theirs: what plays of them is to leave them its connection. */
    private val refreshing: suspend (sources: Set<String>, download: suspend () -> Unit) -> Unit = { _, download -> download() },
    /** Keeps the files of a damaged database apart, once the viewer agreed; null where the platform cannot. */
    private val setDatabaseAside: (() -> Unit)? = null,
    /** What was kept so, null where the platform cannot tell. */
    private val damagedCopies: DamagedCopies? = null,
    /** The level the hardware gives; null where the app has none to choose from, and plays the qualities of a channel in their full order. */
    val automaticLevel: RenderLevel? = null,
    /** What the other devices of the household see of this one; null where the app offers no vault: nothing of it is then made. */
    seenInHousehold: (() -> DeviceDescription)? = null,
    /** Where the backups of the vault go; null where the app writes none. */
    backupFolders: ((DeviceSettingStore, CoroutineDispatcher) -> DeviceBackupFolders)? = null,
    /** Each time that this device goes on with another network: a storage that was left alone is asked again. Heard for the vault alone. */
    networkChanges: Flow<Unit> = emptyFlow(),
    /** Whether the system lets the app reach the other devices of the home, looked at each time: a newer one asks the user first. */
    mayUseLocalNetwork: () -> Boolean = { true },
    /** What a storage is left alone in the time of: the sleep of the device counts as well where the platform tells it. */
    storageTime: TimeSource = TimeSource.Monotonic,
    /** What this device says of itself to those that set it from elsewhere, with the settings that it has; null where it is told nothing. */
    deviceCard: (() -> DeviceCard)? = null,
    /** When nothing plays any more was changed elsewhere: somebody is there, though not here, and a shorter delay is not to count the time before. */
    private val onIdleStopFromElsewhere: () -> Unit = {},
    /** Where the words of a vault are copied and pasted; null where no button does. */
    clipboard: SecretClipboard? = null,
    /** The thread of the screens, for as long as the app is there: what the page of the vault holds outlives its screens. That of the database where there are none. */
    screens: CoroutineScope? = null,
    /** Whether a profile is shown the list of one source at a time rather than one of them all; the tests alone say otherwise than the app. */
    internal val isListPerSource: Boolean = IS_LIST_PER_SOURCE,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /** Spares each server a burst, of requests and streams together. */
    private val pacer = HostPacer()

    /** One stream of a provider at a time, whichever engine opens it, and none beside a connection that waits idle: the same pacer as the requests. */
    val streamGate = StreamGate(pacer, closeIdle = okHttp.connectionPool::evictAll)

    /** What plays has the connections of the providers: the scheduled refreshes give way to it. */
    val priority = PlaybackPriority()

    /** The same for what is asked as a stream ends: once it is closed. */
    val onceClosed = OnceClosed(priority, ::streamsClosed)

    /** The servers of the last stream: the one its address was composed for, and those it was led to since, by a redirect or a playlist. */
    private val streaming: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val besideTheStream = NoIdleBeside(okHttp.connectionPool) { host -> !inFront.value || (priority.isPlaying && host in streaming) }

    init {
        // Behind another app, which may use the same account, none waits for the next request either.
        scope.launch { inFront.collect { isFront -> if (!isFront) besideTheStream.empty() } }
    }

    /** The client the engines ask for the streams through: it tells which servers they come from. */
    val streamHttp: OkHttpClient = okHttp.newBuilder().addNetworkInterceptor { chain ->
        streaming += chain.request().url.host
        chain.proceed(chain.request())
    }.build()

    private fun streamsFrom(address: String) {
        streaming.clear()
        address.toHttpUrlOrNull()?.let { streaming += it.host }
    }

    /** On the pool of the client given: while something plays, no connection to its servers waits there for the next request. */
    val net: NetClient = NetClient(okHttp.newBuilder().eventListener(besideTheStream).build(), NetConfig(appVersion = appVersion), ioDispatcher, inFront, pacer)

    val database: Opening<QorvelDatabase> = Opening(scope) {
        val driver = openDriver()
        try {
            createDatabase(driver).also { opened ->
                engines.read(DeviceSettingStore(opened, clock))
                ProfileStore(opened, clock).let { it.ensureDefault(); viewers.take(it) }
                opened.withdrawClosedLists(isListPerSource)
                scope.launch { viewers.followElsewhere(onLanguages = ::followLanguages) }
            }
        } catch (e: Exception) {
            driver.close()
            throw e
        }
    }

    /** Held by what is written for the profile in use, one change after the other. */
    private val organizing = Mutex()

    /** Who watches: the profile in use, its PIN and what it shows. */
    val viewers: Viewers = Viewers(scope, ioDispatcher, clock, elapsed, organizing, warn, ::wordsForPin, ::childAnswers) { database.await() }

    /** The vault is made after those who watch. */
    private suspend fun wordsForPin(id: String, setPin: suspend (Pin, WordsPass) -> Boolean): PinWords = household?.pinWords(id, setPin) ?: PinWords.NoVault

    internal suspend fun childAnswers() =
        ChildSourceAnswers(database.await(), clock, { overlayClock.await() }, { household?.guardOfTheClock() ?: clockGuard(database.await(), clock, ioDispatcher) }, ioDispatcher, isListPerSource)

    /** What [read] gives for the one who watches, anew each time it is another profile, or its adult channels are shown or hidden. */
    private fun <T> ofTheViewer(what: String, read: suspend (profileId: String, adults: PinPass?) -> Flow<T>): Flow<T> =
        // At both ends: the one who watches may change while what could not be read waits, and is not to wait for it.
        followingTheViewer { id, adults -> flow { emitAll(read(id, adults)) }.triedAgain(what) }.triedAgain(what)

    /** The same, a failure being for whoever asks. */
    private fun <T> followingTheViewer(read: suspend (profileId: String, adults: PinPass?) -> Flow<T>): Flow<T> = flow {
        database.await()
        emitAll(
            viewers.current.filterNotNull().map { it.profile.id to it.adults }.distinctUntilChanged()
                .flatMapLatest { (id, adults) -> flow { emitAll(read(id, adults)) } },
        )
    }

    /** What [read] gives for the profile in use, its adult channels shown or not: what plays is not looked at anew as its PIN is given. */
    private fun <T> followingTheProfile(read: suspend (profileId: String) -> Flow<T>): Flow<T> = flow {
        database.await()
        emitAll(viewers.current.filterNotNull().map { it.profile.id }.distinctUntilChanged().flatMapLatest { id -> flow { emitAll(read(id)) } })
    }

    /** The same for a list: none of it, not a name, is left once the viewer changes until it is read for the next one. */
    private fun <T : Any> listOfTheViewer(what: String, read: suspend (profileId: String, adults: PinPass?) -> Flow<T?>): Flow<T?> = flow {
        var last: Pair<String, PinPass?>? = null
        emitAll(ofTheViewer(what) { id, adults -> flow { if (last != null && last != id to adults) emit(null); last = id to adults; emitAll(read(id, adults)) } })
    }

    /** What cannot be read is tried again, and stays as it was meanwhile, or as [onFailure] says. */
    private fun <T> Flow<T>.triedAgain(what: String, onFailure: (suspend FlowCollector<T>.() -> Unit)? = null): Flow<T> = retryWhen { e, _ ->
        warn("$what could not be read: ${e::class.simpleName}")
        onFailure?.invoke(this)
        delay(READ_RETRY)
        true
    }

    val vault: Opening<CipherSecretVault> = Opening(scope) {
        val database = database.await()
        openSecretVault(deviceKey, AesGcmCipher, SourceStore(database, clock), DeviceSettingStore(database, clock), ioDispatcher).also { journal?.knows(it::knownValues) }
    }

    /** What the other devices of the household play, as they tell it. */
    private val heard = HeardElsewhere(clock)

    /** The vault of the household on this device, null as long as it is not offered. */
    internal val household: DeviceHousehold? = seenInHousehold?.let { description ->
        DeviceHousehold(
            scope,
            HouseholdParts({ database.await() }, { vault.await() }, { deviceIdentity.await() }, { overlayClock.await() }, { sources.await() }, { guideMatches.await() }, { guides.await() }, { watchedNames.await() }),
            // As for the sources: nothing waits for the next request once the app is left.
            StorageClient(okHttp.newBuilder().eventListener(besideTheStream).build(), networkChanges, storageTime), inFront, priority.viewing, clock, ioDispatcher, description, appVersion, heard,
            deviceCard, onSettings = ::takeSettings, foldersOf = backupFolders?.let { folders -> { settings -> folders(settings, ioDispatcher) } }, keyIsInFile = { deviceKey.isInFile },
            onFailed = { warn("exchange: ${it::class.simpleName}") }, onBackupFailed = { warn("backup: ${it::class.simpleName}") }, onBackupStopped = { why -> warn("backup stopped: $why") }, elapsed = elapsed,
            screens = screens ?: scope, clipboard = clipboard, mayUseLocalNetwork = mayUseLocalNetwork, isListPerSource = isListPerSource,
        ).also { made -> (screens ?: scope).launch { viewers.current.filterNotNull().collect { made.usedBy(it.profile.id) } } }
    }

    /** Whoever was there is gone, and the app stays on the screen: the words of a vault do not. */
    fun leftOnTheScreen() {
        household?.forgetWords()
    }

    /** Another device wrote the settings under [keys], which are in use at once even when who asked stops there. The others are followed where they are used. */
    private suspend fun takeSettings(keys: Set<String>) = scope.launch {
        if (IdleStopStore.SETTING_KEY in keys) onIdleStopFromElsewhere()
        if (keys.any { it.startsWith(EngineChoiceStore.KEY_PREFIX) }) orElse("engines from elsewhere", Unit) { engines.readAgain() }
    }.join()

    /** Whether what is on the screen is never to be in a picture of it: the words and the codes of the vault. */
    val hidesFromPictures: StateFlow<Boolean> = household?.isOnScreen ?: MutableStateFlow(false)

    /** The one way to add, change and delete sources: imports rely on there being no other. */
    val sources: Opening<SourceRegistry> = Opening(scope) {
        val store = SourceStore(database.await(), clock)
        // What another device wrote is no address typed here: it opens nothing unless it could have been.
        household?.let { SourceRegistry(store, vault.await(), ioDispatcher, it.received::isRefused) } ?: SourceRegistry(store, vault.await(), ioDispatcher)
    }

    private suspend fun subscriptionNotices() = SubscriptionNotices(DeviceSettingStore(database.await(), clock), ::localDay)

    /** The subscriptions that end soon, as their accounts were last read: no provider is asked. None once they were told of today on this device, or when they cannot be read. */
    suspend fun subscriptionsToTell(): List<EndingSubscription> = orElse("end of the subscriptions", emptyList()) {
        val all = sources.await().all()
        withContext(ioDispatcher) { subscriptionNotices().take(all, clock.now()) }
    }

    /** Those that are being told of. */
    val subscriptionsHeld = HeldSubscriptions()

    /** They were shown: not again today on this device. */
    fun subscriptionsTold(): Job = scope.launch { orElse("end of the subscriptions told", Unit) { subscriptionNotices().told(clock.now()) } }

    val channels: Opening<ChannelStore> = Opening(scope) { ChannelStore(database.await(), vault.await(), ioDispatcher) }

    val movies: Opening<MovieStore> = Opening(scope) { MovieStore(database.await(), vault.await(), clock, ioDispatcher) }

    val series: Opening<SeriesStore> = Opening(scope) { SeriesStore(database.await(), vault.await(), clock, ioDispatcher) }

    val guideMatches: Opening<EpgMatchStore> = Opening(scope) { EpgMatchStore(database.await(), ioDispatcher, computing = Dispatchers.Default, isListPerSource = isListPerSource) }

    val guides: Opening<GuideStore> = Opening(scope) { GuideStore(database.await(), vault.await(), guideMatches.await(), clock, ioDispatcher) }

    /** The channels as each profile organises them, made from the lists the importers wrote. */
    val effectiveLists: Opening<EffectiveListStore> = Opening(scope) {
        EffectiveListStore(database.await(), vault.await(), ioDispatcher, isListPerSource = isListPerSource).also { lists ->
            // As on the TV: the light level plays the heavy qualities of a channel last. The lists are made again from what is kept.
            if (automaticLevel != null) scope.launch { renderLevel().onEach(lists::usePlayOrder).triedAgain("order of the qualities").collect() }
        }
    }

    private val shownSources: Opening<ShownSourceStore> = Opening(scope) { ShownSourceStore(database.await(), clock, ioDispatcher, isListPerSource) }

    /** The source whose list the profile in use is shown, and those it may choose, then each time they change; null as long as there is one list of them all. */
    fun shownSource(): Flow<ShownSource?> = if (isListPerSource) ofTheViewer("source shown") { id, _ -> shownSources.await().follow(id) } else flowOf(null)

    /** The source whose list profile [profileId] is shown; null without one, or as long as there is one list of them all. */
    private suspend fun sourceShown(profileId: String): String? = if (isListPerSource) shownSources.await().shown(profileId).sourceId else null

    /** All are kept at hand: another source is then shown at once, and what is in the others is found there. None of these holds back the first one to show. */
    private val sharedLists = SharedLists(scope) { id, adults, areOthersAsked ->
        effectiveLists.await().followEach(id, adults, shownSources.await().follow(id), areOthersAsked).onEach { its -> keepGuideStandIns(its.lists.values.mapNotNull { it?.get(ListGrouping.PROVIDER) }) }
    }

    /** The lists of the other sources than the one shown are read as well, as long as this runs: once the first one shows, or for a channel that may be in one of them. */
    suspend fun whileOtherListsAreRead(): Nothing = sharedLists.askForOthers()

    /** The list that profile [id] is shown, in every grouping: null until it is made, and without a source to show. */
    private suspend fun listShown(id: String, adults: PinPass?): Flow<Map<ListGrouping, EffectiveList>?> =
        if (isListPerSource) sharedLists.follow(id, adults).map { its -> its.shown.sourceId?.let(its.lists::get) }.distinctUntilChanged { former, next -> former === next }
        else effectiveLists.await().follow(id, adults)

    /** That where [channel] is, whichever is shown; nothing until it is made, nor for a source that the profile is not to be shown. */
    private suspend fun listWith(channel: Channel, id: String, adults: PinPass?): Flow<Map<ListGrouping, EffectiveList>> =
        if (isListPerSource) sharedLists.follow(id, adults) { it.shown.sourceId != channel.sourceId }.mapNotNull { it.lists[channel.sourceId] }.distinctUntilChanged { former, next -> former === next }
        else effectiveLists.await().follow(id, adults).filterNotNull()

    /** The channels of every source that profile [id] may be shown; null until all its lists are read, and as long as none is made. */
    private suspend fun channelsOfAll(id: String, adults: PinPass?): Flow<Map<Channel, EffectiveChannel>?> =
        if (isListPerSource) sharedLists.follow(id, adults) { true }.map { its -> its.takeIf { it.lists.keys.containsAll(it.shown.choices) }?.whole(ListGrouping.PROVIDER)?.channels } else effectiveLists.await().follow(id, adults).map { it?.get(ListGrouping.PROVIDER)?.channels }

    /**
     * [channel] opens with the list of its source, which is then the one the profile in use chose: a reminder it said yes to, what the app opens on. The others that play leave the list as it is.
     * It fails where the profile is not to be shown it.
     */
    suspend fun showSourceOf(channel: Channel): SettingEnd = if (!isListPerSource || shownSource().first()?.sourceId == channel.sourceId) SettingEnd.DONE else chooseSource(channel.sourceId).await()

    /** The same without waiting, for what opens at once. */
    fun opensWithItsSource(channel: Channel): Job = scope.launch { showSourceOf(channel) }

    /** Has the profile in use shown the list of [sourceId]; it fails for one that it may not be shown. */
    fun chooseSource(sourceId: String): Deferred<SettingEnd> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        organizing.withLock { orElse("source to show", SettingEnd.FAILED) { if (shownSources.await().choose(profileId(), sourceId)) SettingEnd.DONE else SettingEnd.FAILED } }
    }

    /** What they keep in memory only not to read it again goes. Nothing is opened for it. */
    fun clearLists() {
        if (effectiveLists.isOpen) scope.launch { effectiveLists.await().giveMemoryBack() }
    }

    private val readers = SourceReaders(net, cacheFolder, clock, ioDispatcher, household?.received?.files)

    val announcedGuides: Opening<AnnouncedGuides> = Opening(scope) {
        AnnouncedGuides(
            sources.await(), channels.await(), guides.await(),
            importGuide = { id -> guideImporter.await().import(id) { ask -> refreshing(withSourcesOf(setOf(id)), ask) } },
            importDue = { refreshGuide(it) },
        )
    }

    /** As long as the process, whatever the screens and the app going behind another: one for the importer and all that plans its refreshes. */
    private val sourceFailures = SourceFailures()

    /** Imports the sources, every one through [pacer]: two of the same host never go at once. */
    val importer: Opening<SourceImporter> = Opening(scope) {
        household?.keptRefusals()?.let { withContext(ioDispatcher) { sourceFailures.takeUp(it) } }
        SourceImporter(sources.await(), channels.await(), guideMatches.await(), announcedGuides.await(), readers, clock, ioDispatcher, appVersion, sourceFailures, household?.received?.deposits(),
            onUnmatched = { warn("channels not matched to the guides: ${it::class.simpleName}") })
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

    private val guideHosts: Opening<GuideHosts> = Opening(scope) {
        GuideHosts(guides.await(), sources.await(), channels.await(), DeviceSettingStore(database.await(), clock), ioDispatcher)
    }

    private val refreshes: Opening<RefreshSchedule> = Opening(scope) {
        schedule(sources.await().observe().combine(sourceFailures.all) { sources, failed -> sources.map { it.refreshPlan(failed[it.id]) } }, sourceTasks)
    }

    private val guideRefreshes: Opening<RefreshSchedule> = Opening(scope) { schedule(guides.await().observePlans(), guideTasks) }

    private val sourceTasks = ForegroundRefreshTasks(scope, mayUpdate, clock, ::refreshSource)
    private val guideTasks = ForegroundRefreshTasks(scope, mayUpdate, clock, ::refreshGuide)

    private fun schedule(plans: Flow<List<RefreshPlan>>, tasks: ForegroundRefreshTasks) =
        RefreshSchedule(plans, tasks, clock, warn).also { scope.launch { it.follow() } }

    /** For an app that plays as soon as it opens: what is late has its turn before. Without it, what plays goes first. */
    val openingRefreshes = OpeningRefreshes(
        listOf(
            LateContents({ sources.await().all().map { it.refreshPlan(sourceFailures.all.value[it.id]) } }, { channels.await().count(it) > 0 }, { refreshes.await() }, sourceTasks),
            LateContents({ guides.await().plans() }, { !comesWhateverPlays(it) }, { guideRefreshes.await() }, guideTasks),
        ),
        settings = { DeviceSettingStore(database.await(), clock) }, clock, ioDispatcher,
    )

    private suspend fun refreshSource(sourceId: String): RefreshEnd = endOf(storageMayPass = storageMayPass, warn = warn) {
        // Gives way to what plays: planned again, it is done, not failed.
        val ran = unlessStreaming { importer.await().importIfDue(sourceId) }
        if (!ran) refreshes.await().postpone(sourceId)
        findRenames()
    }

    /**
     * In the same way, as the TV does: a guide that holds no programme is imported whatever plays where its accounts allow it, as it would never
     * come to a viewer who always watches something, or where the profile has a rating cap; so is one that comes from none of the sources. What the provider or the file made fail waits as its [RefreshPlan] tells, counted with the guide.
     */
    private suspend fun refreshGuide(guideId: String): RefreshEnd = endOf(::isCountedWithTheGuide, storageMayPass, warn) {
        var isUnreadable = false
        try {
            val import: suspend (Online) -> Unit = { online ->
                isUnreadable = guideImporter.await().importIfDue(guideId, priority::isPlaying, online) == GuideImportResult.MissingAddress
            }
            if (!guideHosts.await().importApart(guideId, import)) {
                // Looked at again once it gave way: a profile with a rating cap may have come meanwhile, whose channel waits for it.
                if (comesWhateverPlays(guideId) || (!unlessStreaming { import { it() } } && comesWhateverPlays(guideId))) import { it() }
            }
        } catch (e: Exception) {
            if (isCountedWithTheGuide(e)) guideRefreshes.await().postpone(guideId)
            throw e
        }
        // Late until the user gives its address again: nothing would come of another run.
        if (!isUnreadable) guideRefreshes.await().postpone(guideId)
    }

    private suspend fun comesWhateverPlays(guideId: String) = comesWhateverPlays(guideId, guideHosts.await(), guides.await(), sources.await()) {
        withContext(ioDispatcher) { ProfileStore(database.await(), clock).currentOrNull()?.ratingCap != null }
    }

    /** A channel waits for its first guide to be known below a rating cap, and not for long: one that is late is asked for now, put off or not. */
    private fun hastenGuides() = scope.launch { orElse("guides awaited", Unit) { guideRefreshes.await().catchUp() } }

    /** Not a stop behind another app: the task stays due for the return, as that of a source. */
    private fun isCountedWithTheGuide(failure: Exception) = (failure is NetException && failure !is NetException.Behind) || failure is XmltvException

    /** The sources as the screens add and open them, the TV's flow: its imports outlive the screen that started them. */
    val sourceFlow: SourceFlow = SourceFlow(
        scope,
        failureOf = ::dataFailure,
        // Once nothing has it open: those that ask for it meanwhile wait for the empty one.
        setAside = { setDatabaseAside?.let { aside -> database.reopen { aside() } } },
        addGuides = { announcedGuides.await().addDue(it) },
        onChanged = { forgetPlayback(it) },
        refreshed = { id, download -> refreshing(setOf(id), download) },
        journal = journal?.lines,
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
            classifier.start()
        }
    }

    /** The sources and the guides, for the screens that manage them: the TV's own, over the same stores. */
    val sourceManager: SourceManager = SourceAccounts(
        scope, sourceFlow,
        retried = { read -> flow { emitAll(read()) }.triedAgain("sources") { emit(null) } },
        write = ::settingTheDevice,
        onDeleted = { id -> engines.forget(id); scope.launch { inPlace("place to forget", Unit) { it.clearOfSource(id) } }; onSourceDeleted(id) },
        onRefresh = { movieData.expire(it); seriesData.expire(it) },
        refreshed = { ids, ask -> refreshing(withSourcesOf(ids), ask) },
    ) {
        AccountParts(
            sources.await(), channels.await(), importer.await(), guides.await(), guideImporter.await(), announcedGuides.await(),
            memoryOnly = vault.await().storage == VaultStorage.MEMORY_ONLY, clock = clock,
        )
    }

    /** What the household has twice; null where the app offers no vault. */
    val twins: HouseholdTwins? = household?.let { vaulted ->
        DeviceTwins(scope, TwinsHere(), { viewers.current.value?.profile }, clock, ioDispatcher, synced = vaulted::awaitUpToDate) {
            TwinParts(database.await(), vault.await(), sources.await(), guideMatches.await(), overlayClock.await(), vaulted.guardOfTheClock())
        }
    }

    private val mutableMergedProfiles = MutableStateFlow(false)

    /** Whether the profile that was in use was just merged into another one: the screens are made again for that one, which are to say why. */
    val hasMergedProfiles: StateFlow<Boolean> = mutableMergedProfiles.asStateFlow()

    fun mergedProfilesTold() {
        mutableMergedProfiles.value = false
    }

    private inner class TwinsHere : TwinsInTheApp {
        override fun pin(profileId: String) = viewers.pin(profileId)

        /** What plays of them is left for good: which of the two opens is about to change, and one of them is gone then. One in the place of a channel of another source is only stopped meanwhile. */
        override suspend fun aside(sources: Set<String>, merge: suspend () -> Unit) {
            sources.forEach(onSourceMerging)
            refreshing(withSourcesOf(sources), merge)
        }

        override suspend fun merged(keptId: String, goneId: String) = orElse("sources merged", Unit) {
            inPlace("place to forget", Unit) { it.clearOfSource(goneId) }
            withContext(ioDispatcher) { RecentRemovals(DeviceSettingStore(database.await(), clock)).clearOfSource(goneId) }
            // Those of the channels that moved.
            engines.readAgain()
            sourceFlow.reopened(keptId)
            sourceFlow.merged(goneId, into = keptId)
            guideImporter.await().purgeOrphans()
        }

        override suspend fun mergingProfiles(goneId: String, merge: suspend () -> Boolean) {
            val wasInUse = viewers.current.value?.profile?.id == goneId
            var isDone = false
            viewers.merging { merge().also { isDone = it } }
            if (!isDone) return
            if (wasInUse) {
                mutableMergedProfiles.value = true
                followLanguages()
            }
            inPlace("place to forget", Unit) { it.clearOfProfile(goneId) }
            orElse("removals to forget", Unit) { withContext(ioDispatcher) { RecentRemovals(DeviceSettingStore(database.await(), clock)).clear(goneId) } }
        }
    }

    /** The sources and the guides [ids], with the sources that use these guides. */
    private suspend fun withSourcesOf(ids: Set<String>): Set<String> = ids + ids.flatMap { id -> guides.await().sourcesUsing(id).map { it.sourceId } }

    /** Changes what holds for every profile: from a child's, not without its [pass]. [change] says whether it was made. */
    fun settingTheDevice(pass: PinPass?, change: suspend () -> Boolean): Deferred<SettingEnd> = scope.async {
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

    private fun dataFailure(failure: Exception): DataFailure = dataFailure(failure, isDatabaseOpen = database.isOpen, freeSpace)

    /** Whether the viewer can go on without a damaged database, which is kept apart. */
    val canStartOver: Boolean = setDatabaseAside != null

    /**
     * Opens the database and follows the sources and the guides from now on: each is refreshed when it is late, as the app opens,
     * then every period while [mayUpdate] holds. Called once, as the app opens.
     */
    suspend fun open() = refreshLate()

    private suspend fun refreshLate() {
        if (hasShown) scope.launch { matchLeft() }
        listOf(refreshes, guideRefreshes).forEach { schedule ->
            val ended = endOf(storageMayPass = storageMayPass, warn = warn) { schedule.await().catchUp() }
            if (ended == RefreshEnd.TRY_AGAIN) warn("late refreshes to be tried again")
        }
        findRenames()
    }

    /** Whether [firstScreenShown] was called: nothing the viewer waits for is held back from then on. */
    @Volatile
    private var hasShown = false

    /**
     * What an import that was killed, or that failed, left to match. It asks nothing of a provider: it waits for a channel that opens, not for what plays,
     * and once the importer is there, which may take long: a channel opened meanwhile is waited for.
     */
    private suspend fun matchLeft() = orElse("channels matched to the guides", Unit) {
        val importer = importer.await()
        priority.awaitOpened()
        importer.matchLeft()
    }

    /** What names this device: the clock of its records and its vault are to share this very one, as the vault may change it. */
    private val deviceIdentity: Opening<DeviceIdentity> = Opening(scope) { DeviceIdStore(DeviceSettingStore(database.await(), clock), ioDispatcher).loadOrCreate() }

    /** The clock of the user's changes: the same on every screen, and the device's own id. */
    internal val overlayClock: Opening<HybridLogicalClock> = Opening(scope) {
        val settings = DeviceSettingStore(database.await(), clock)
        HybridLogicalClock(deviceIdentity.await(), clock, buildTime, DeviceSettingHlcStore(settings, ioDispatcher))
    }

    /** The user's gestures over the lists. */
    val overlayEditor: Opening<OverlayEditor> = Opening(scope) { OverlayEditor(database.await(), vault.await(), overlayClock.await(), ioDispatcher) }

    /** What names what the profiles watch for the devices without its catalogue: the only one there is. */
    private val watchedNames: Opening<WatchedNames> = Opening(scope) { WatchedNames(database.await(), overlayEditor.await(), DeviceSettingStore(database.await(), clock), ioDispatcher) }

    /** The last one takes back the last deletion, or the last gesture on a line, which it keeps nowhere else. */
    private val writers = GestureWriters(isListPerSource)

    /**
     * Changes the list of the profile in use as [gesture] says, whole or not at all, after what was asked for before it and whatever becomes of
     * the screen. A child's profile answers some of them with [GestureEnd.Locked]: made again once its PIN is given, by an [Unlocked] one.
     */
    fun organize(gesture: OrganizeGesture<Channel>): Deferred<GestureEnd> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        val asked = gesture.asked
        if (asked is OrganizeGesture.ChooseEngine) chooseEngine(asked, ((gesture as? FromList)?.gesture ?: gesture).let { it as? Unlocked }?.pass) else organizing.withLock {
            withContext(ioDispatcher) {
                orElse("change of the list", GestureEnd.Failed) {
                    val profile = profileId()
                    val source = sourceShown(profile)
                    writers.write(gesture, profile, source) {
                        GestureWriter(
                            overlayEditor.await().profile(profile), effectiveLists.await(), RecentRemovals(DeviceSettingStore(database.await(), clock)),
                            keepsSecrets = vault.await().storage == VaultStorage.ENCRYPTED_ROWS, source,
                        )
                    }
                }
            }
        }
    }

    /** What reads each channel on this device. */
    val engines: ChannelEngines = ChannelEngines({ DeviceSettingStore(database.await(), clock) }, ioDispatcher, warn) { effectiveLists.await().variantsOf(profileId(), it) }

    /** As any setting of the device, a child's profile asks for its PIN. */
    private suspend fun chooseEngine(gesture: OrganizeGesture.ChooseEngine<Channel>, pass: PinPass?): GestureEnd =
        when (settingTheDevice(pass) { engines.choose(gesture.channels, gesture.engine); true }.await()) {
            SettingEnd.DONE -> GestureEnd.Done
            SettingEnd.LOCKED -> GestureEnd.Locked
            SettingEnd.FAILED -> GestureEnd.Failed
        }

    /** Has libVLC read [channel], which Media3 could not, as proposed over it: without a PIN, for it changes nothing but that it plays. */
    fun useLibVlc(channel: Channel): Job = scope.launch { orElse("engine", Unit) { engines.choose(listOf(channel), EngineChoice.LIBVLC) } }

    /** What the household gave [channel]: its name and that of its provider, to be typed again; null when it cannot be read. */
    suspend fun correctionsOf(channel: Channel): ChannelCorrections? = orElse("corrections of a channel", null) { overlayEditor.await().household.channel(channel) }

    /**
     * The channels without a guide and those the user gave one, now and each time they change: those of the list of the profile alone. One it
     * hides, or an adult one while they are, is not to be named. Nothing is told until the list is read.
     */
    fun guideGaps(): Flow<GuideGaps> = ofTheViewer("channels to match") { id, adults ->
        classifier.start()
        listUpkeep.await()
        val shown = channelsOfAll(id, adults).filterNotNull()
        combine(guideMatches.await().gaps(id, showsAdults = adults != null), shown) { gaps, channels ->
            GuideGaps(gaps.unmatched.filter { it in channels }, gaps.chosen.filterKeys { it in channels })
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    /** What a channel of the source [sourceId] can be given by the guides. */
    suspend fun guideOffers(sourceId: String): List<GuideOffer> = orElse("channels of the guides", emptyList()) {
        guideMatches.await().offers(sourceId, showsAdults = viewers.current.value?.adults != null)
    }

    /**
     * The name and the provider's number of each channel of the source [sourceId] the list of the profile shows, by key: the others are not
     * named, and none is before the list is made. One the provider gave no name is called by the number the list shows of it: a line is never empty.
     */
    suspend fun channelNames(sourceId: String): Map<String, Pair<String, Int?>> = orElse("names of the channels", emptyMap()) {
        val named = channels.await().names(sourceId)
        val shown = effectiveLists.await().read(profileId(), ListGrouping.PROVIDER, viewers.current.value?.adults, if (isListPerSource) sourceId else ALL_SOURCES)?.channels.orEmpty()
        named.mapNotNull {
            val details = shown[Channel(sourceId, it.key)] ?: return@mapNotNull null
            it.key to if (it.name.isNotBlank()) it.name to it.number else details.number.toString() to null
        }.toMap()
    }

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
    suspend fun groupMode(): GroupMode = viewing("mode of the groups", GroupMode.COUNTRY) { (sourceShown(it.profileId)?.let { source -> it.inListOf(source).layout() } ?: it.layout()).groupMode ?: GroupMode.COUNTRY }

    /**
     * Keeps [mode] for the profile in use, in the list of the source [from] that shows, null when there is one list of them all; it fails once another one shows. It is its own look at the
     * lists: no PIN is asked of a child.
     */
    fun chooseGroupMode(mode: GroupMode, from: String? = null): Deferred<SettingEnd> = changingView("mode of the groups") { its ->
        organizing.withLock {
            val source = sourceShown(its.profileId)
            when {
                !isListPerSource -> its.setGroupMode(mode)
                source != null && source == from -> its.inListOf(source).setGroupMode(mode).result
                else -> null
            }
        }
    }

    /** The list of the profile in use, as the groups are corrected from: null until it is made, then each time it changes. */
    fun groupLists(): Flow<GroupLists?> = readInFront("groups to correct") {
        classifier.start()
        listUpkeep.await()
        listOfTheViewer("groups to correct") { id, adults -> listShown(id, adults).map { it?.let(GroupLists::of) } }
    }

    /** What the groups are corrected from, the channels aside. */
    val groupsSource: GroupsSource = GroupsSource(
        mode = ::groupMode,
        chooseMode = { mode, from -> chooseGroupMode(mode, from) },
        origins = { orElse("origins of the places", emptyMap()) { effectiveLists.await().origins(profileId()) } },
        corrections = { group -> orElse("corrections of a group", null) { overlayEditor.await().household.group(group) } },
    )

    /** Whether the profile in use shows the qualities of a channel as one line; they are by default. */
    suspend fun groupsVariants(): Boolean = viewing("qualities as one line", true) { it.layout().groupsVariants }

    fun groupVariants(isGrouped: Boolean): Deferred<SettingEnd> = changingView("qualities as one line") { it.setVariantsGrouped(isGrouped) }

    /** Whether the lists of the profile in use show the names without their country prefix nor their quality marks; they do by default. */
    suspend fun simplifiesNames(): Boolean = viewing("simplified names", true) { it.layout().simplifiesNames }

    fun simplifyNames(isSimplified: Boolean): Deferred<SettingEnd> = changingView("simplified names") { it.setNamesSimplified(isSimplified) }

    /** Whether the lists of the profile in use show the numbers of the channels; they do not by default. */
    suspend fun showsNumbers(): Boolean = viewing("numbers of the channels", false) { it.layout().showsNumbers }

    fun showNumbers(isShown: Boolean): Deferred<SettingEnd> = changingView("numbers of the channels") { it.setNumbersShown(isShown) }

    /**
     * Has the screens of the profile in use, and the titles of its guide, in the language [tag], null for that of the device. The guides kept
     * without it are late from then on: they are read again as any late one is, one at a time, and not while something plays.
     */
    fun chooseLanguage(tag: String?): Deferred<Boolean> {
        val kept = viewers.chooseLanguage(tag)
        return scope.async {
            kept.await().also { if (it) followLanguages() }
        }
    }

    private fun followLanguages() {
        scope.launch { orElse("languages of the guides", Unit) { guideImporter.await().followLanguages() } }
    }

    /** Whether this device keeps its own value of each setting the devices share, by key, for the profile in use; null while there is nobody to share them with. */
    fun ownSettings(): Flow<Map<String, Boolean>?> =
        followingTheProfile { id -> OwnSettings(database.await(), clock).follow(id) }.triedAgain("settings of its own") { emit(null) }.flowOn(ioDispatcher)

    /** Has this device keep the settings [keys] of the profile in use for itself, or take again those the devices share, whatever becomes of the screen. */
    fun setOwn(keys: Set<String>, isOwn: Boolean): Deferred<SettingEnd> {
        val changed = viewers.setOwn(keys, isOwn)
        return scope.async {
            if (!changed.await()) return@async SettingEnd.FAILED
            // The languages of the others may lack in the guides.
            if (!isOwn && keys.any { it in LANGUAGE_SETTINGS }) followLanguages()
            SettingEnd.DONE
        }
    }

    /** Tells to read again the settings of the profile in use: now, then each time one of them, or of the device, may have changed, for as long as there is a vault. */
    fun settingsChanged(): Flow<Unit> = followingTheProfile { id -> OwnSettings(database.await(), clock).changes(id) }.triedAgain("settings that changed") { emit(Unit) }.flowOn(ioDispatcher)

    /** The languages of the audio and of the subtitles that the profile in use wants. */
    fun trackLanguages(): TrackLanguages = viewers.current.value?.profile.trackLanguages(deviceLanguages())

    /** The same, now and each time they change, for what plays already. */
    fun followTrackLanguages(): Flow<TrackLanguages> = viewers.current.map { trackLanguages() }.distinctUntilChanged()

    /** For the profile in use, a child's too: it is its own. What plays goes on, in another language if it has it. */
    fun chooseAudio(tag: String?): Deferred<Boolean> = viewers.chooseAudio(tag)

    /** The same for the subtitles: none of them when empty, what the device says when null. */
    fun chooseSubtitles(tags: List<String>?): Deferred<Boolean> = viewers.chooseSubtitles(tags)

    /** The database that was damaged and kept apart, null without one. */
    suspend fun damagedCopy(): SetAsideCopy? = orElse("damaged copy", null) { withContext(ioDispatcher) { damagedCopies?.read?.invoke() } }

    /** Deletes it for good: it was of every profile, so from a child's not without its [pass]. */
    fun deleteDamagedCopy(pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice(pass) { damagedCopies?.delete?.invoke() == true }

    /**
     * Writes the channels as lines of a table into what [open] gives, which is closed: no address, nor anything of an account. They are of every
     * source, so from a child's profile not without its [pass]; the adult ones are there as the screens show them.
     */
    fun exportChannels(pass: PinPass?, open: () -> Writer): Deferred<SettingEnd> = settingTheDevice(pass) {
        val export = ChannelListExport(database.await(), ioDispatcher, isListPerSource = isListPerSource)
        open().use { export.write(profileId(), viewers.current.value?.adults, it) }
        true
    }

    /** After how many hours of play that nobody touched playback stops on this device, null for never; then each time it changes. */
    fun idleStop(): Flow<Int?> = flow {
        val settings = DeviceSettingStore(database.await(), clock)
        // Nothing kept is not what the store gives for never.
        emitAll(settings.follow(IdleStopStore.SETTING_KEY).map { kept -> if (kept == null) IDLE_STOP_AT_FIRST else IdleStopStore(settings).load() })
    }.orWhenUnreadable("idle stop", IDLE_STOP_AT_FIRST)

    /** Keeps [hours] for the device, null for never: for every profile, so from a child's not without its [pass]. */
    fun chooseIdleStop(hours: Int?, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice(pass) {
        IdleStopStore(DeviceSettingStore(database.await(), clock)).save(hours)
        true
    }

    /** What was chosen to open on, on this device, null until something is; then each time it changes, from another device too. */
    fun startScreen(): Flow<StartScreen?> = flow {
        val settings = DeviceSettingStore(database.await(), clock)
        emitAll(settings.follow(StartScreenStore.SETTING_KEY).map { StartScreenStore(settings).choice() })
    }.orWhenUnreadable("start screen", null)

    /** Keeps [choice] for the device, null for none: from a child's profile, not without its [pass]. */
    fun chooseStartScreen(choice: StartScreen?, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice(pass) {
        StartScreenStore(DeviceSettingStore(database.await(), clock)).run { if (choice == null) forget() else save(choice) }
        true
    }

    /** Where the profile in use was as the app was left, null for nowhere. */
    internal suspend fun resumePlace(): ResumePlace? = profileId().let { id -> inPlace("place kept", null) { it.load(id) } }

    /** Keeps [place], and how far the replay it may have was seen. */
    internal suspend fun keepPlace(place: ResumePlace) = inPlace("place to keep", Unit) { store ->
        store.save(place)
        place.replay?.let { store.savePosition(it.positionMs.milliseconds) }
    }

    /** What was kept goes with the choice: it would be stale if that one came back. */
    internal suspend fun forgetPlace() = inPlace("place to forget", Unit) { it.clear() }

    /** One after the other: each reads what is kept before it writes. */
    private val resuming = Mutex()

    private suspend fun <T> inPlace(what: String, onFailure: T, use: (ResumeStore) -> T): T =
        orElse(what, onFailure) { withContext(ioDispatcher) { resuming.withLock { use(ResumeStore(DeviceSettingStore(database.await(), clock))) } } }

    private val history: Opening<WatchHistoryStore> = Opening(scope) { WatchHistoryStore(database.await(), clock, ioDispatcher) }

    /** Adds [time] to what the profile [profileId] watched of [channel], now its last one. Never of what the PIN alone shows: the caller sees to it. */
    fun watched(profileId: String, channel: Channel, time: Duration): Job = scope.launch { orElse("history", Unit) { history.await().add(profileId, channel, time) } }

    /** The channels the profile in use watched, the last one first. Some may be gone from its list. */
    suspend fun lastWatched(): List<Channel> = orElse("history", emptyList()) { history.await().latest(profileId()).first() }

    /** Forgets the channels the profile in use watched, as it is asked for; the others keep theirs. */
    fun clearRecent(): Deferred<SettingEnd> {
        val id = viewers.current.value?.profile?.id ?: return CompletableDeferred(SettingEnd.FAILED)
        return scope.async { orElse("history", SettingEnd.FAILED) { history.await().clear(id); recentRemovals { it.clear(id) }; SettingEnd.DONE } }
    }

    private suspend fun <T> recentRemovals(step: suspend (RecentRemovals) -> T): T = withContext(ioDispatcher) { step(RecentRemovals(DeviceSettingStore(database.await(), clock))) }

    /** The profile [profileId] starts to watch [channel]: taken out of those watched last before, it is one of them again, with the qualities of its line. */
    fun watchedAgain(profileId: String, channel: Channel): Job = scope.launch {
        orElse("recent channel", Unit) {
            recentRemovals { removals ->
                val removed = removals.of(profileId)
                if (removed.isEmpty()) return@recentRemovals
                val line = effectiveLists.await().variantsOf(profileId, channel) + channel
                if (line.any { it in removed }) removals.remove(profileId, line)
            }
        }
    }

    private val recentlyWatched = RecentlyWatched(
        latest = { id -> flow { emitAll(history.await().latest(id)) }.triedAgain("history") { emit(emptyList()) } },
        removed = { id -> flow { emitAll(recentRemovals { it.follow(id) }) }.triedAgain("channels taken out of the recent ones") { emit(emptySet()) }.flowOn(ioDispatcher) },
    )

    /** The list or the guide opens: the channels watched last are shown in their order of now, which is kept until this is told again. */
    fun readRecentAgain() = recentlyWatched.readAgain()

    /** Whether what plays goes on in a small window once the app is left, on this device; then each time it changes. */
    fun smallWindow(): Flow<Boolean> = flow {
        val settings = DeviceSettingStore(database.await(), clock)
        emitAll(settings.follow(SmallWindowStore.SETTING_KEY).map { SmallWindowStore(settings).load() })
    }.orWhenUnreadable("small window", false)

    private fun <T> Flow<T>.orWhenUnreadable(what: String, value: T): Flow<T> = triedAgain(what) { emit(value) }.flowOn(ioDispatcher)

    /** Keeps that for the device: from a child's profile, not without its [pass]. */
    fun chooseSmallWindow(on: Boolean, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice(pass) {
        SmallWindowStore(DeviceSettingStore(database.await(), clock)).save(on)
        true
    }

    /** The movies or the series, whichever the viewer chose last on this device. */
    suspend fun lastCatalogue(): MainEntry = orElse(warn, "last catalogue", MainEntry.MOVIES) {
        withContext(ioDispatcher) { if (LastCatalogueStore(DeviceSettingStore(database.await(), clock)).load() == TitleKind.SERIES) MainEntry.SERIES else MainEntry.MOVIES }
    }

    suspend fun keepLastCatalogue(entry: MainEntry) = orElse(warn, "last catalogue", Unit) {
        withContext(ioDispatcher) { LastCatalogueStore(DeviceSettingStore(database.await(), clock)).save(if (entry == MainEntry.SERIES) TitleKind.SERIES else TitleKind.MOVIES) }
    }

    /** The level the viewer chose for this device, or that it is left to the app; then each time it changes. */
    fun renderSetting(): Flow<RenderSetting> =
        flow { emitAll(RenderLevelStore(DeviceSettingStore(database.await(), clock), ioDispatcher).followSetting()) }.orWhenUnreadable("render level", RenderSetting.AUTOMATIC)

    /** The level in use, that of the hardware unless the viewer chose one; then each time it changes. */
    fun renderLevel(): Flow<RenderLevel> =
        renderSetting().map { RenderLevelPolicy.resolve(it, automaticLevel ?: RenderLevel.STANDARD) }.distinctUntilChanged()

    /** Keeps [setting] for the device: from a child's profile, not without its [pass]. What plays goes on as it is. */
    fun chooseRendering(setting: RenderSetting, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice(pass) {
        RenderLevelStore(DeviceSettingStore(database.await(), clock), ioDispatcher).saveSetting(setting)
        true
    }

    /** Whether [channel] is an adult one, as its line is once one of its qualities is; one that cannot be read, or that is not known, is. */
    fun isAdult(channel: Channel): Flow<Boolean> = followingTheProfile { id -> lineOf(channel).flatMapLatest { isAdult(id, it) } }
        .orWhenUnreadable("adult channel", true).distinctUntilChanged()

    private suspend fun isAdult(id: String, line: PlayedLine): Flow<Boolean> =
        channelGuide.await().let { guide -> combine(line.qualities.map { guide.isAdultLine(id, it) }) { read -> read.any { it } } }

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

    /**
     * Keeps the connections of the providers for the screen that plays, until cancelled: the scheduled refreshes give way meanwhile.
     * The screen that plays holds it as long as it is in front, paused or not. What is late is then asked for.
     */
    suspend fun whilePlaying(): Nothing = try {
        priority.playing()
    } finally {
        scope.launch { refreshLate() }
    }

    /** The same for a channel, once it has its [turn]: what may take its place is known all along, and before. */
    suspend fun whileChannelPlays(turn: suspend () -> Unit = {}): Nothing = coroutineScope {
        launch { followStandIns() }
        turn()
        whilePlaying()
    }

    /**
     * What a stream is not to be asked for without: the connection of a refresh under way given back, and that of the stream before
     * closed (the player stops it without waiting). Asked before the address, which a portal opens a session for.
     */
    suspend fun beforePlaying() = closedUpTo(Long.MAX_VALUE)

    /** The same, for the streams up to [stream] alone, one that [lastStream] gave. */
    suspend fun closedUpTo(stream: Long) {
        priority.awaitYield()
        streamsClosed(stream)
    }

    /** The last stream asked for so far. */
    val lastStream: Long get() = streamGate.lastTicket

    /** It may take seconds: not on the one thread of the database. */
    private suspend fun streamsClosed(upTo: Long = Long.MAX_VALUE) = runInterruptible(Dispatchers.IO) { streamGate.awaitClosed(upTo) }

    /** Runs a scheduled [refresh], put off when something plays as when a stream stays open: false then. */
    private suspend fun unlessStreaming(refresh: suspend () -> Unit): Boolean = try {
        onceClosed.unlessPlaying(refresh)
    } catch (_: StreamGate.StillOpenException) {
        false
    }

    private val playbackOpening = Mutex()
    private val playbacks = mutableMapOf<String, SourcePlayback>()

    private suspend fun playbackOf(sourceId: String): SourcePlayback = playbackOpening.withLock {
        playbacks[sourceId] ?: run {
            val opened = sources.await().open(sourceId) ?: throw io.github.zimbrel.qorvel.tv.sources.ChannelUnavailable()
            val secrets = opened.secrets ?: throw io.github.zimbrel.qorvel.tv.sources.ChannelUnavailable()
            SourcePlayback(sourceId, opened.source.offset_minutes.minutes, readers.of(opened.source), secrets, channels.await(), movies.await(), series.await(), opened.source.address())
                .also { playbacks[sourceId] = it }
        }
    }

    /** The channel of a source with its address composed now, never kept: one reader per source, as a portal's token lives in it. */
    suspend fun playbackItem(channel: Channel): PlaybackItem {
        val played = playbackOf(channel.sourceId).channel(channel.key)
        streamsFrom(played.streamUrl)
        return PlaybackItem(played.streamUrl, playbackHeaders(played.attributes))
    }

    /** What [channel] showed over [slot], past what was [seen] of it, its address composed now; null when its provider does not have it. */
    suspend fun replayItem(channel: Channel, slot: ReplaySlot, seen: Duration): ReplayItem? =
        playbackOf(channel.sourceId).replay(channel.key, slot, seen)?.let {
            streamsFrom(it.channel.streamUrl)
            ReplayItem(PlaybackItem(it.channel.streamUrl, playbackHeaders(it.channel.attributes), isRecording = true), it.from, it.starts)
        }

    /** The channels of several sources that stand for one another. */
    private val variantStore: Opening<VariantStore> = Opening(scope) { VariantStore(database.await(), effectiveLists.await(), ioDispatcher) }

    /** What the sources may have renamed of what was organised. */
    private val renameProposals: Opening<RenameProposalStore> = Opening(scope) { RenameProposalStore(database.await(), vault.await(), ioDispatcher, isListPerSource) }

    /** After a refresh; it gives way to what plays, and starts again at [refreshLate]. Not a failure of the refresh when it fails. */
    private suspend fun findRenames() = orElse("renamed channels", Unit) { priority.unlessPlaying(asksNothing = true) { renameProposals.await().computeDue() } }

    /** What there is to propose to the profile in use, as it may see it, then each time it changes; null until it is read. */
    fun renames(): Flow<List<RenameProposal>?> = readInFront("renamed channels") { listOfTheViewer("renamed channels") { id, adults -> renameProposals.await().follow(id, adults) } }

    /** The names of the sources, by their identifiers. */
    fun sourceNames(): Flow<Map<String, String>> =
        flow { emitAll(sources.await().observe()) }.triedAgain("names of the sources").map { all -> all.associate { it.id to it.name } }.distinctUntilChanged()

    /**
     * What several sources have in common, as the profile in use may be told: what someone said, and what there is to confirm, looked for in what the
     * device holds as long as this is collected. Null with a single source, and until the lists are made.
     */
    fun sameChannels(): Flow<SameList?> = readInFront("channels of several sources") {
        classifier.start()
        listUpkeep.await()
        sourceNames().flatMapLatest { names ->
            if (names.size < 2) flowOf(null)
            else combine(
                variantStore.await().follow(),
                listOfTheViewer("list") { id, adults -> channelsOfAll(id, adults) },
                ofTheViewer("channels of several sources") { id, adults -> variantStore.await().followProposals(id, adults) }.map<_, List<VariantProposal>?> { it }.onStart { emit(null) },
            ) { variants, lines, proposals -> lines?.let { SameChannels(variants, names).shownIn(it, proposals) } }
        }
    }

    /** What may play in place of each line that [viewer] is shown, a profile and the pass its adult channels show for. */
    private class KnownStandIns(val viewer: Pair<String, PinPass?>, val found: FoundStandIns)

    /** Kept as long as a channel plays: one that breaks off is told at once what takes its place, however slow the storage is. Null until it is known. */
    private val knownStandIns = MutableStateFlow<KnownStandIns?>(null)

    private suspend fun followStandIns() {
        var last: KnownStandIns? = null
        // What was known the time before may no longer hold.
        knownStandIns.value = null
        try {
            ofTheViewer("channels of other sources") { id, adults -> variantStore.await().followStandIns(id, adults).map { KnownStandIns(id to adults, it) } }.collect {
                last = it
                knownStandIns.value = it
            }
        } finally {
            knownStandIns.compareAndSet(last, null)
        }
    }

    /**
     * The channels of other sources that may play in place of the line of [channel], someone having said they are the same, with all their qualities in
     * the order they are tried: those alone that the list of the profile in use shows. Known as long as [whileChannelPlays] runs; in doubt, none. Those of a list still to come are waited for
     * a moment.
     */
    suspend fun standInsOf(channel: Channel): List<Channel> = withTimeoutOrNull(STAND_INS_AWAITED_FOR) {
        // Those of the one who watches now, not of whoever did just before.
        knownStandIns.first { known -> known?.ifOfTheViewer()?.let { channel !in it.found.awaited } == true }
    }.let { (it ?: knownStandIns.value)?.ifOfTheViewer() }?.found?.byChannel?.get(channel).orEmpty()

    private fun KnownStandIns.ifOfTheViewer(): KnownStandIns? = takeIf { viewer == viewers.current.value?.let { it.profile.id to it.adults } }

    /** The same as they change, without waiting: null until they are known, which none is not. */
    fun followStandInsOf(channel: Channel): Flow<List<Channel>?> = combine(knownStandIns, viewers.current) { known, viewer ->
        known?.takeIf { it.viewer == viewer?.let { its -> its.profile.id to its.adults } }?.let { it.found.byChannel[channel].orEmpty() }
    }.distinctUntilChanged()

    /** The qualities of the line of [channel] in the list of the profile in use, in the order they are played, as they change; null until they are known, none for a channel alone. */
    fun qualitiesOf(channel: Channel): Flow<List<Channel>?> =
        ofTheViewer("qualities of a channel") { id, _ -> effectiveLists.await().followLine(id, channel).map<_, List<Channel>?> { it }.onStart { emit(null) } }.distinctUntilChanged()

    /** The server of [channel] and whether it is to be left alone now, as while its source [isRefreshed]; null for a channel that is gone. No server is asked anything for it. */
    suspend fun streamServer(channel: Channel, isRefreshed: (sourceId: String) -> Boolean): StreamServer? = orElse("server of a channel", null) {
        val server = playbackOf(channel.sourceId).serverOf(channel.key)
        StreamServer(server?.host, isResting = isRefreshed(channel.sourceId) || (server != null && pacer.resting(server.host, server.port)))
    }

    private val channelGuide: Opening<ChannelGuide> = Opening(scope) { ChannelGuide(database.await(), clock, ioDispatcher) }

    /** What the providers themselves say is on, for the channels no guide covers: a few requests at a time, none of a provider that failed one. */
    private val shortGuides = ShortGuides(scope, clock) { channel -> playbackOf(channel.sourceId).shortGuide(channel.key) }

    /** Lets the providers be asked for the programmes no guide has, until cancelled: as long as a screen that shows them is in front. */
    suspend fun whileProgrammesShown(): Nothing = shortGuides.whileShown()

    /** What [channel] shows now and next, in [language]: the guide of its line, else its provider's word; it follows both and the clock. */
    fun onAir(channel: Channel, language: String): Flow<OnAir> = flow { emitAll(shortGuides.onAir(channel, guideOf(channel, language))) }.triedAgain("guide") { emit(OnAir.NOTHING) }

    private suspend fun guideOf(channel: Channel, language: String): Flow<OnAir> =
        channelGuide.await().let { guide -> followingGuide(channel) { guide.onAir(it.sourceId, it.key, language) } }

    /** The programmes of [channel] over the last hours and the next ones, in [language], completed in the same way. */
    fun programmes(channel: Channel, language: String): Flow<List<ListedProgramme>> = flow {
        val guide = channelGuide.await()
        emitAll(shortGuides.around(channel, guideOf(channel, language), followingGuide(channel) { guide.around(it.sourceId, it.key, language) }))
    }.triedAgain("programmes") { emit(emptyList()) }

    /** The quality whose guide each line shows, its own having none, as the last list read tells. */
    private val guideStandIns = MutableStateFlow<Map<Channel, Channel>>(emptyMap())

    /** With a list for each source, all of them tell it together ([sharedLists]). */
    private fun keepGuidesOfTheList(list: EffectiveList?) {
        if (!isListPerSource) keepGuideStandIns(listOfNotNull(list))
    }

    private fun keepGuideStandIns(lists: List<EffectiveList>) {
        guideStandIns.value = buildMap {
            lists.forEach { list ->
                list.channels.forEach { (lead, its) ->
                    val guide = its.guideFrom ?: lead
                    its.guideFrom?.let { put(lead, it) }
                    // One that led the line may play on: it shows what the line does.
                    its.variants.forEach { if (it.channel != lead && it.channel != guide) put(it.channel, guide) }
                }
            }
        }
    }

    /** What [read] gives of the quality whose guide the line of [channel] shows, from another one as soon as the line takes its programmes from it. */
    private fun <T> followingGuide(channel: Channel, read: (Channel) -> Flow<T>): Flow<T> =
        guideStandIns.map { it[channel] ?: channel }.distinctUntilChanged().flatMapLatest { read(it) }

    /**
     * The channels of the profile in use in [grouping], as it organises them; null until the lists are made. What it hides is not there,
     * nor are the adult channels, but for the one whose PIN was given.
     */
    fun effectiveList(grouping: ListGrouping): Flow<EffectiveList?> = listInFront { id, adults -> listShown(id, adults).map { it?.get(grouping) } }

    /** The same with what the other sources show after it, for what is looked for wherever it is: current once the list of none of them is still to come. */
    fun listOfAll(grouping: ListGrouping): Flow<EffectiveList?> =
        if (isListPerSource) listInFront { id, adults -> sharedLists.follow(id, adults) { true }.map { it.whole(grouping) } } else effectiveList(grouping)

    /** The same with the channels watched last as a group, for the screens that show the groups and what goes round them. */
    fun listWithRecent(grouping: ListGrouping): Flow<EffectiveList?> = listInFront { id, adults ->
        combine(listShown(id, adults).map { it?.get(grouping) }, recentlyWatched.follow(id)) { list, latest -> list?.withRecent(latest) }
    }

    private fun listInFront(read: suspend (profileId: String, adults: PinPass?) -> Flow<EffectiveList?>): Flow<EffectiveList?> = readInFront("list") {
        classifier.start()
        listUpkeep.await()
        listOfTheViewer("list", read).onEach(::keepGuidesOfTheList)
    }

    private val guideWindows: Opening<GuideWindows> = Opening(scope) { GuideWindows(database.await(), clock, ioDispatcher) }

    /** What each of [shown] holds of the guides kept, the titles in [language]: from one to the next only what comes in is read, no provider is asked. */
    fun guideWindows(shown: Flow<GuideWindow>, language: String): Flow<GuideRows> =
        readInFront("guide window") { guideWindows.await().follow(shown, language, guideStandIns) }

    /**
     * What [channel] shows on each of [days], in [language], from the guides kept: no provider is asked. For today alone, where they say nothing of what is on
     * and next, it is completed by [programmes], which asks nothing more than the line of the channel in the list does. A day that cannot be read is told so,
     * then read again after a while; another one asked meanwhile is read at once.
     */
    fun programmesOn(channel: Channel, days: Flow<GuideDay>, language: String): Flow<DayProgrammes> = readInFront("day of a channel") {
        var asked: GuideDay? = null
        var told: GuideDay? = null
        flow { emitAll(guideWindows.await().ofDays(channel, days.onEach { asked = it }, language, guideStandIns)) }
            .completedBy(time()) { programmes(channel, language) }
            .onEach { told = it.day }
            .retryWhen { e, _ ->
                warn("day of a channel could not be read: ${e::class.simpleName}")
                val failed = asked ?: days.first()
                // What was read of it stays.
                if (told != failed) {
                    told = null
                    emit(DayProgrammes(failed, emptyList(), isUnread = true))
                }
                withTimeoutOrNull(READ_RETRY) { days.firstOrNull { it != failed } ?: awaitCancellation() }
                true
            }
    }

    /** All that its guide says of the programme [channel] shows from [start] on; null when nothing does. */
    suspend fun programme(channel: Channel, start: Instant, language: String): ShownProgramme? = orElse("programme", null) {
        (guideStandIns.value[channel] ?: channel).let { channelGuide.await().programme(it.sourceId, it.key, start, language) }
    }

    /**
     * The qualities of the line of [channel] in the lists of the profile [id], the one that leads it first; [channel] alone without any other.
     * Asked of the database: what the lists show leaves the adult lines out before the PIN.
     */
    private suspend fun lineInPlace(id: String, channel: Channel): List<Channel> {
        val db = database.await()
        val lead = withContext(ioDispatcher) { db.effectiveListQueries.selectLeaders(id, channel.sourceId, listOf(channel.key)).executeAsOneOrNull() }
            ?.let { Channel(channel.sourceId, it.channel_key) } ?: return listOf(channel)
        return (listOf(lead) + effectiveLists.await().variantsOf(id, lead)).distinct()
    }

    /** What a channel that plays is held to: the [qualities] of its line, any of which may make it an adult one, and those whose [guides] tell its age. */
    private data class PlayedLine(val qualities: Set<Channel>, val guides: Set<Channel>)

    /** The last line known of each channel a profile played: hidden meanwhile, it is in no list any more as the app comes back to it. */
    private val playedLines = ConcurrentHashMap<Pair<String, Channel>, PlayedLine>()

    /**
     * The line of [channel], whichever of its qualities that is, as the lists tell whatever the screens read: nothing until they do. It stays when
     * the line leaves the lists, as one that is hidden while it plays. Of a quality that does not lead its line, its own guide counts too.
     */
    private fun lineOf(channel: Channel): Flow<PlayedLine> = flow {
        classifier.start()
        listUpkeep.await()
        emitAll(
            followingTheViewer { id, adults ->
                listWith(channel, id, adults).map { lists ->
                    val qualities = lineInPlace(id, channel)
                    val before = playedLines[id to channel]
                    val line = lists[ListGrouping.PROVIDER]?.channels?.get(qualities.first())
                    PlayedLine(
                        if (qualities.size == 1 && line == null && before != null) before.qualities else qualities.toSet() + channel,
                        if (line == null) before?.guides ?: setOf(channel) else setOfNotNull(line.guideFrom ?: qualities.first(), channel.takeIf { it != qualities.first() }),
                    ).also { playedLines[id to channel] = it }
                }
            },
        )
    }.distinctUntilChanged()

    /**
     * What [channel] shows, or showed from [start] on, for the rating cap of a profile. One that cannot be read is above any, until it is tried
     * again. A line is an adult one once one of its qualities is, whichever its guide is of.
     */
    fun rated(channel: Channel, start: Instant?): Flow<RatedProgramme> = followingTheProfile { id ->
        val guide = channelGuide.await()
        lineOf(channel).flatMapLatest { line ->
            val programme = combine(line.guides.map { guide.ratedLine(id, channel, guideFrom = it, start) }) { read ->
                read.maxWith(compareBy({ it.age ?: -1 }, { it.start != null })).copy(isAwaited = read.any { it.isAwaited })
            }
            combine(programme, isAdult(id, line)) { it, isAdult -> it.copy(isOnAdultChannel = it.isOnAdultChannel || isAdult) }
        }
    }.distinctUntilChanged()
        .onEach { if (it.isAwaited) hastenGuides() }
        .triedAgain("rating") { emit(RatedProgramme(start = null, age = null, isOnAdultChannel = true)) }

    private val mutableLogoChanges = MutableStateFlow(0)

    /** Another number each time a logo may be another one, here or from another device: the names of the lists may say nothing of it. */
    val logoChanges: StateFlow<Int> = mutableLogoChanges.asStateFlow()

    /** The address of the logo of [channel], the one the viewer gave it first; null when it has none. It may bear the account: for the loader alone. */
    suspend fun logoUrl(channel: Channel): String? = orElse("logo", null) { effectiveLists.await().logoUrl(channel) }

    private val guideSearch: Opening<GuideSearch> = Opening(scope) { GuideSearch(database.await(), clock, ioDispatcher) }

    /**
     * What [query] finds in the guides kept for the profile in use, at most [count] programmes on, [count] to come and [count] to see again;
     * no provider is asked. The adult channels are not among them, but for the one whose PIN was given.
     */
    suspend fun foundProgrammes(query: SearchQuery, language: String, count: Int): FoundProgrammes = orElse("search", FoundProgrammes.NONE) {
        withContext(ioDispatcher) { guideSearch.await().programmes(profileId(), query, language, count, viewers.current.value?.adults) }
    }

    private val searchHistories = SearchHistories(scope, ioDispatcher, { SearchHistoryStore(DeviceSettingStore(database.await(), clock)) }) { warn("search history failed: ${it::class.simpleName}") }

    /**
     * The last searches of the profile in use, on this device alone: those done with its adult channels are there while it is shown them. To be made
     * again with the screens, for another viewer.
     */
    fun searchHistory(): SearchHistory = viewers.current.value?.let { searchHistories.of(it.profile.id, showsAdults = it.adults != null) } ?: SearchHistory.NONE

    private val reminderStore: Opening<ReminderStore> = Opening(scope) { ReminderStore(database.await(), clock, buildTime, ioDispatcher, earliest = household?.earliest() ?: clock::now, isListPerSource = isListPerSource) }

    /** The reminders of the profile in use, their titles in [language]; followed while the app is in front. */
    fun reminders(language: String): Flow<List<ShownReminder>> = readInFront("reminders") { ofTheViewer("reminders") { id, _ -> reminderStore.await().follow(id, language) } }

    /** Those whose programme is on: nothing looks for them while the app is behind another, and no alarm of the system wakes it. */
    fun dueReminders(language: String): Flow<List<ShownReminder>> = readInFront("reminders") { ofTheViewer("reminders") { id, _ -> reminderStore.await().due(id, language) } }

    /** The profile in use is to be told of [programme] of [channel] when it starts, if the app is open by then. */
    fun remind(channel: Channel, programme: ListedProgramme): Deferred<ReminderEnd> = changingReminders { it.add(profileId(), channel, programme) }

    fun forgetReminders(gone: List<ShownReminder>): Deferred<ReminderEnd> = changingReminders { store ->
        gone.forEach { store.remove(profileId(), it.id) }
        ReminderEnd.DONE
    }

    /** Sets [gone], just taken off, again as it was, whatever became of its programme. */
    fun restoreReminder(gone: ShownReminder): Deferred<ReminderEnd> = changingReminders { it.restore(profileId(), gone) }

    private val remindersLock = Mutex()

    /** Put in line at once, in the order asked for, whatever becomes of the screen; the database is not read by the thread that asks. */
    private fun changingReminders(change: suspend (ReminderStore) -> ReminderEnd): Deferred<ReminderEnd> =
        scope.async(start = CoroutineStart.UNDISPATCHED) { remindersLock.withLock { orElse("change of a reminder", ReminderEnd.FAILED) { withContext(ioDispatcher) { change(reminderStore.await()) } } } }

    /** The time it is, again every few seconds: nothing counts it while the app is behind another. */
    fun time(): Flow<Instant> = readInFront("time") {
        flow {
            while (true) {
                emit(clock.now())
                delay(CLOCK_STEP)
            }
        }
    }

    /** Follows what is read of the database while the app is in front, and only then; what cannot be read is tried again. */
    private fun <T> readInFront(what: String, read: suspend () -> Flow<T>): Flow<T> = inFront.flatMapLatest { isFront ->
        if (!isFront) emptyFlow()
        else flow { emitAll(read()) }.triedAgain(what)
    }.flowOn(Dispatchers.Default)

    private suspend fun <T> orElse(what: String, onFailure: T, read: suspend () -> T): T = orElse(warn, what, onFailure, read)

    /** The source is opened again at the next address asked of it: what it was opened with changed. What plays goes on. */
    private suspend fun forgetPlayback(sourceId: String) {
        playbackOpening.withLock { playbacks.remove(sourceId) }
        movieData.forget(sourceId)
        seriesData.forget(sourceId)
    }

    private val titleParts = TitleParts(
        scope, ioDispatcher, clock, onceClosed, inFront, warn,
        sources = { flow { emitAll(sources.await().observe()) }.triedAgain("sources").map { all -> all.map { it.id to it.name } } },
        playbackOf = ::playbackOf,
        streamsFrom = ::streamsFrom,
        beforePlaying = ::beforePlaying,
        viewer = viewers.current,
        hasSource = { id -> sources.await().all().any { it.id == id } },
        lists = { TitleListStore(database.await(), ioDispatcher) },
        arrange = ::arrange,
        heard = heard,
        untilHeard = household?.let { it::awaitNews },
        awaitingNews = priority::awaitingNews,
    )

    /** Runs [write] over how [profileId] organises what it is shown, after the gestures before it, and to its end though the screen that asked goes. */
    private suspend fun arrange(profileId: String, write: suspend ProfileOverlay.() -> GestureEnd): GestureEnd = scope.async(start = CoroutineStart.UNDISPATCHED) {
        organizing.withLock { withContext(ioDispatcher) { orElse("change of the titles", GestureEnd.Failed) { overlayEditor.await().profile(profileId).write() } } }
    }.await()

    private fun arrangements(profileId: String, sourceId: String, kind: TitleKind) = flow { emitAll(CategoryArrangementStore(database.await(), ioDispatcher).follow(profileId, kind, sourceId)) }

    private suspend fun titleSorts() = TitleSortStore(DeviceSettingStore(database.await(), clock))

    /** The movies of the sources, as each viewer is shown them. */
    val movieData: MovieData = MovieData(
        titleParts,
        store = movies::await,
        names = { watchedNames.await() },
        resumes = { MovieResumeStore(database.await(), clock, ioDispatcher, deviceIdentity.await()) },
        arrangements = { profileId, sourceId -> arrangements(profileId, sourceId, TitleKind.MOVIES) },
        sorts = ::titleSorts,
    )

    /** The same for the series. */
    val seriesData: SeriesData = SeriesData(
        titleParts,
        store = series::await,
        names = { watchedNames.await() },
        resumes = { EpisodeResumeStore(database.await(), clock, ioDispatcher, deviceIdentity.await()) },
        arrangements = { profileId, sourceId -> arrangements(profileId, sourceId, TitleKind.SERIES) },
        sorts = ::titleSorts,
    )

    /** What plays [title], a movie or an episode, for [viewer]. */
    fun playerOf(viewer: Viewer, title: MovieTitle): MoviePlayerSource =
        title.seriesKey?.let { seriesData.player(viewer, title.sourceId, it) } ?: movieData.player(viewer, title.sourceId)

    /** Whether [title], a movie or an episode, may stay over the other apps. */
    suspend fun isOrdinary(title: MovieTitle): Boolean = if (title.seriesKey == null) movieData.isOrdinary(title) else seriesData.isOrdinary(title)

    /**
     * Keeps the country, the theme and the shown name of the channels, and which ones are for adults: at once for what is due, then each
     * time an import or a guide asks for it. It asks nothing of the providers, so it goes on while something plays, a page at a time.
     */
    private val classifier: Opening<ChannelClassifier> = Opening(scope) {
        // Large to read: not on the one thread the screens wait for.
        withContext(Dispatchers.Default) { ChannelDatabase.bundled }
        ChannelClassifier(database.await(), DeviceSettingStore(database.await(), clock), ioDispatcher)
            .also { scope.launch { askedOrBack(it.asked()).collect { _ -> endOf(storageMayPass = storageMayPass, warn = warn) { it.classifyDue(::betweenPages) }; findRenames() } } }
    }

    /** Each time [asked] says so, and each time the app is back in front: nothing that changes asks again for what failed. Nothing is written, nor asked of a provider, when all of it is made. */
    private fun askedOrBack(asked: Flow<Unit>): Flow<Unit> = merge(asked, inFront.drop(1).filter { it }.map { }).conflate()

    /** Leaves the one thread of the database to the screens, and the processor to what plays. */
    private suspend fun betweenPages() = if (priority.isPlaying) delay(PAUSE_WHILE_PLAYING) else yield()

    private val listUpkeep: Opening<EffectiveListUpkeep> = Opening(scope) {
        EffectiveListUpkeep(database.await(), effectiveLists.await(), ioDispatcher)
            .also { scope.launch { askedOrBack(it.asked()).collect { _ -> endOf(storageMayPass = storageMayPass, warn = warn) { it.computeDue() } } } }
    }

    /**
     * The groups of the profile in use with the names of their channels, those it did not make left out while they are empty; null until the
     * lists are made. It keeps the lists made as the sources change. The adult channels stay out, but for the one whose PIN was given.
     */
    fun liveGroups(grouping: ListGrouping = ListGrouping.PROVIDER): Flow<List<LiveGroup>?> = groupsOfTheViewer { id, adults -> shownLists(id, adults, grouping).map { it?.groups } }

    /** The groups of every source, those of the one shown first, for what is said of a channel wherever it is; null until one is read. It does not ask for the others: [whileOtherListsAreRead] does. Only where each source has its list. */
    internal fun groupsOfAll(): Flow<KnownGroups?> = flow {
        classifier.start()
        listUpkeep.await()
        emitAll(listOfTheViewer("list") { id, adults ->
            // By source, as long as its list is the same: they are long.
            var made = emptyMap<String, Pair<EffectiveList, List<LiveGroup>>>()
            sharedLists.follow(id, adults).map { its ->
                made = its.lists.mapNotNull { (source, list) -> list?.get(ListGrouping.PROVIDER)?.let { read -> source to (made[source]?.takeIf { it.first === read } ?: (read to read.groups.map(read::live))) } }.toMap()
                val first = its.shown.sourceId
                if (made.isEmpty()) null else KnownGroups(made[first]?.second.orEmpty() + made.filterKeys { it != first }.values.flatMap { it.second }, its.awaited)
            }
        })
    }.triedAgain("list").flowOn(Dispatchers.Default)

    /** The same with that of the channels watched last, as [listWithRecent]. */
    fun groupsWithRecent(grouping: ListGrouping): Flow<List<LiveGroup>?> = groupsOfTheViewer { id, adults ->
        combine(shownLists(id, adults, grouping), recentlyWatched.follow(id)) { shown, latest ->
            shown?.groups?.withRecent(RecentChannels.group(latest, shown.list.channels)?.let(shown.list::live))
        }
    }

    private fun groupsOfTheViewer(read: suspend (profileId: String, adults: PinPass?) -> Flow<List<LiveGroup>?>): Flow<List<LiveGroup>?> = flow {
        classifier.start()
        listUpkeep.await()
        emitAll(listOfTheViewer("list", read))
    }.triedAgain("list")

    private class ShownList(val list: EffectiveList, val groups: List<LiveGroup>)

    private suspend fun shownLists(profileId: String, adults: PinPass?, grouping: ListGrouping): Flow<ShownList?> =
        listShown(profileId, adults).onEach { mutableLogoChanges.update { it + 1 } }.map { read ->
            read?.get(grouping).also(::keepGuidesOfTheList)?.let { list -> ShownList(list, list.groups.filter { it.channels.isNotEmpty() || it.container is PersonalGroup }.map(list::live)) }
        }

    /**
     * Whether some channels are left out of [liveGroups] because they are adult ones: a screen that cannot ask for the PIN says so, and
     * nothing in the list leads to them. Read again each time the lists change.
     */
    fun hidesAdults(): Flow<Boolean> = flow {
        classifier.start()
        listUpkeep.await()
        val db = database.await()
        emitAll(
            ofTheViewer("adult channels") { id, adults ->
                if (adults != null) flowOf(false)
                else listShown(id, adults = null).map { withContext(ioDispatcher) { db.channelQueries.selectAnyAdult().executeAsOne() } }
            }.distinctUntilChanged(),
        )
    }.triedAgain("adult channels")

    /**
     * What the profile in use hid, then each time it changes: at once, the list following later. The adult channels and groups are left out,
     * even their names, as they are of [liveGroups], and as long.
     */
    fun hiddenItems(): Flow<List<HiddenItem>> = listOfTheViewer("hidden items") { id, adults -> effectiveLists.await().followHidden(id, adults) }.map { it.orEmpty() }

    /** The id of the profile whose lists are shown. */
    suspend fun profileId(): String = viewers.id()

    /** The first screen over the data is there: from then on the vault is exchanged with its storage while the app is in front, if it is offered and has one. */
    internal fun firstScreenShown() {
        if (!hasShown) {
            hasShown = true
            scope.launch { matchLeft() }
        }
        household?.follow()
    }

    /** Has the exchange of the vault wait for the first picture of what opens, until cancelled; returns at once where no vault is offered. */
    suspend fun yieldToOpenings(live: LiveHolder<*>, movie: MovieHolder<*>) {
        if (household != null) whileOpening(live, movie, priority::opening)
    }

    override fun close() {
        scope.cancel()
        net.close()
    }

    private companion object {
        val READ_RETRY = 1.minutes
        val CLOCK_STEP = 15.seconds

        /** Those the guides are read in. */
        val LANGUAGE_SETTINGS = setOf(UI_LANGUAGE, AUDIO_LANGUAGES, SUBTITLE_LANGUAGES)

        /** As on the TV: a channel that fails is not to wait longer to know what may take its place. */
        val STAND_INS_AWAITED_FOR = 2.seconds

        /** Shorter than the wait of [EffectiveListUpkeep.QUIET], past which the lists are made without the rest of the channels. */
        val PAUSE_WHILE_PLAYING = 1.seconds
    }
}

/** The hours of [AppData.idleStop] until the viewer chooses: a phone or a tablet left playing is not to play all night. */
const val IDLE_STOP_AT_FIRST = 4

/** A line of the live list, known by its [id] as the list is made again. */
sealed interface LiveRow {
    val id: Any
    val name: String?
}

/** A group of the live list: [name] is null for what the app names itself. */
data class LiveGroup(val key: String, override val name: String?, val channels: List<LiveChannel>) : LiveRow {
    override val id get() = key
}

/** A channel of the live list: what identifies it, its name as the list shows it, and whether its number goes with it. */
data class LiveChannel(
    val channel: Channel, override val name: String, val number: Int = 0, val hasReplay: Boolean = false, val replayDays: Int? = null, val place: CountryTheme? = null,
    val showsNumber: Boolean = false,
    /** The qualities the line stands for, [channel] being the one played first; empty for a channel alone. */
    val qualities: Set<Channel> = emptySet(),
    /** The line as the list has it, null where only what is above is known. */
    val line: EffectiveChannel? = null,
) : LiveRow {
    override val id get() = channel

    /** Whether the line is that of [other], whichever of its qualities that is. */
    fun has(other: Channel?): Boolean = channel == other || other in qualities
}

/** Whether one of the lines is that of [channel]. One hidden or gone has none. */
fun List<LiveGroup>.show(channel: Channel): Boolean = any { group -> group.channels.any { it.has(channel) } }

/** The source of these groups, which are of one alone; null without a channel. */
internal fun List<LiveGroup>.sourceId(): String? = firstNotNullOfOrNull { it.channels.firstOrNull() }?.channel?.sourceId

/** The source whose list [groups] are, null where there is one list of them all, and where none is shown. Where they have no channel left, it is the one shown. */
@Composable
fun listSource(data: AppData, groups: List<LiveGroup>?): String? {
    val shown = remember(data) { data.shownSource() }.collectAsState(null).value?.sourceId ?: return null
    return groups?.sourceId() ?: shown
}

/** What [to] is told by where it is another quality of the line of [channel]; null where it is not. */
fun List<LiveGroup>.qualityName(channel: Channel, to: Channel): String? = firstNotNullOfOrNull { group -> group.channels.firstOrNull { it.has(channel) } }?.line?.variants?.firstOrNull { it.channel == to }?.let { it.quality ?: it.name }

/** The channels of the group, that of the line of [current] being the quality that plays. */
fun LiveGroup.around(current: Channel?): List<Channel> = channels.map { if (current != null && it.has(current)) current else it.channel }

/** The database kept apart once it was damaged: what is known of it, and its deletion, false when it could not be. Both block on the storage. */
class DamagedCopies(val read: () -> SetAsideCopy?, val delete: () -> Boolean)

private fun EffectiveList.live(group: EffectiveGroup) = LiveGroup(
    group.key, group.name,
    // One the provider gave no name shows its number: a line is never empty.
    group.channels.mapNotNull { channel -> channels[channel]?.let { LiveChannel(channel, it.name.ifBlank { it.number.toString() }, it.number, it.hasReplay, it.replayDays, it.place, showsNumbers, it.variants.mapTo(HashSet()) { quality -> quality.channel }, it) } },
)
