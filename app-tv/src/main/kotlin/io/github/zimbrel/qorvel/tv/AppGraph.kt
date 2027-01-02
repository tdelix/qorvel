package io.github.zimbrel.qorvel.tv

import android.content.Context
import android.content.pm.PackageInfo
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.BegunSeries
import io.github.zimbrel.qorvel.core.db.CategoryArrangementStore
import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelGuide
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.EpisodeResumeStore
import io.github.zimbrel.qorvel.core.db.KeptTitles
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.db.TitleListStore
import io.github.zimbrel.qorvel.core.db.TitleLists
import io.github.zimbrel.qorvel.core.net.askedOnlyIf
import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import io.github.zimbrel.qorvel.core.refresh.KeptRefusals
import io.github.zimbrel.qorvel.core.resume.HeardElsewhere
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.SeriesEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.source_gone
import io.github.zimbrel.qorvel.resources.twins_done_profiles
import io.github.zimbrel.qorvel.resources.twins_done_sources
import io.github.zimbrel.qorvel.tv.live.StreamServer
import io.github.zimbrel.qorvel.tv.profiles.AskedPin
import io.github.zimbrel.qorvel.tv.profiles.PinWords
import io.github.zimbrel.qorvel.tv.profiles.Wanted
import io.github.zimbrel.qorvel.tv.profiles.pinToAsk
import io.github.zimbrel.qorvel.tv.vault.ExchangeParts
import io.github.zimbrel.qorvel.tv.vault.SourceWork
import io.github.zimbrel.qorvel.tv.vault.StorageClient
import io.github.zimbrel.qorvel.tv.vault.changeJournal
import io.github.zimbrel.qorvel.tv.vault.clockGuard
import io.github.zimbrel.qorvel.tv.vault.householdExchange
import io.github.zimbrel.qorvel.tv.vault.recordReceiver
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.ComparableTimeMark
import io.github.zimbrel.qorvel.core.epg.VariantProposal
import io.github.zimbrel.qorvel.tv.organize.SameChannels
import kotlinx.coroutines.flow.catch
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.EffectiveListUpkeep
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.core.db.GuideContentStore
import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideSearch
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.GuideWindows
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderStore
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.db.RenameProposalStore
import io.github.zimbrel.qorvel.core.db.SetAsideCopy
import io.github.zimbrel.qorvel.core.db.SetAsideException
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.SubscriptionNotices
import io.github.zimbrel.qorvel.core.db.VariantStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.WatchHistoryStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.withdrawClosedLists
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.core.device.LastPlaylistStore
import io.github.zimbrel.qorvel.core.device.RecentRemovals
import io.github.zimbrel.qorvel.core.device.ResumePlace
import io.github.zimbrel.qorvel.core.device.ResumeStore
import io.github.zimbrel.qorvel.core.device.ScreenMarginStore
import io.github.zimbrel.qorvel.core.device.SearchHistories
import io.github.zimbrel.qorvel.core.device.SearchHistory
import io.github.zimbrel.qorvel.core.device.SearchHistoryStore
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.device.StartScreenStore
import io.github.zimbrel.qorvel.core.epg.ShortGuides
import io.github.zimbrel.qorvel.core.device.LevelProposals
import io.github.zimbrel.qorvel.core.device.ShownSource
import io.github.zimbrel.qorvel.core.device.ShownSourceStore
import io.github.zimbrel.qorvel.core.device.ofLine
import io.github.zimbrel.qorvel.core.log.Journal
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.net.HostPacer
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.Online
import io.github.zimbrel.qorvel.core.overlay.AUDIO_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
import io.github.zimbrel.qorvel.core.overlay.DeviceIdStore
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.ListLayout
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.OverlaySecrets
import io.github.zimbrel.qorvel.core.overlay.OverlaySetStore
import io.github.zimbrel.qorvel.core.overlay.OverlayStore
import io.github.zimbrel.qorvel.core.overlay.SUBTITLE_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.UI_LANGUAGE
import io.github.zimbrel.qorvel.core.profile.ChildSourceAnswers
import io.github.zimbrel.qorvel.core.profile.NobodyInUse
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.profile.ProfilePins
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.profile.WhoWatches
import io.github.zimbrel.qorvel.core.profile.WhoWatchesStore
import io.github.zimbrel.qorvel.core.refresh.AnnouncedGuides
import io.github.zimbrel.qorvel.core.refresh.GuideHosts
import io.github.zimbrel.qorvel.core.refresh.GuideImportResult
import io.github.zimbrel.qorvel.core.refresh.GuideImporter
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import io.github.zimbrel.qorvel.core.refresh.SourceFailures
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.core.refresh.refreshPlan
import io.github.zimbrel.qorvel.core.remote.MappingImport
import io.github.zimbrel.qorvel.core.remote.RemoteStore
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.KeystoreCipher
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingExchange
import io.github.zimbrel.qorvel.core.settings.DeviceSettingForm
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.settings.OwnSettings
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.ReadEpisodes
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvException
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReader
import io.github.zimbrel.qorvel.core.update.UpdateChannelStore
import io.github.zimbrel.qorvel.core.update.UpdateChecker
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.ListsBySource
import io.github.zimbrel.qorvel.tv.channels.ListSections
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.device.AndroidHardwareSources
import io.github.zimbrel.qorvel.tv.device.HardwareProbe
import io.github.zimbrel.qorvel.tv.device.Preparation
import io.github.zimbrel.qorvel.tv.device.RenderLevelSetup
import io.github.zimbrel.qorvel.tv.groups.GroupsSource
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logos
import io.github.zimbrel.qorvel.tv.movies.MovieCatalogues
import io.github.zimbrel.qorvel.tv.movies.TakeBack
import io.github.zimbrel.qorvel.tv.movies.posterBudget
import io.github.zimbrel.qorvel.tv.movies.posterGate
import io.github.zimbrel.qorvel.tv.organize.ACTIONS
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.FromList
import io.github.zimbrel.qorvel.tv.organize.GestureWriter
import io.github.zimbrel.qorvel.tv.organize.GestureWriters
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.Unlocked
import io.github.zimbrel.qorvel.tv.organize.asked
import io.github.zimbrel.qorvel.tv.player.AsideForRefresh
import io.github.zimbrel.qorvel.tv.player.FilmOpenings
import io.github.zimbrel.qorvel.tv.player.KeptName
import io.github.zimbrel.qorvel.tv.player.KeptOpenings
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.timeshift.SegmentRing
import io.github.zimbrel.qorvel.tv.profiles.ForgottenPin
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.profiles.PinWay
import io.github.zimbrel.qorvel.tv.profiles.ProfileCreation
import io.github.zimbrel.qorvel.tv.profiles.end
import io.github.zimbrel.qorvel.tv.profiles.wayPast
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.core.export.ChannelListExport
import io.github.zimbrel.qorvel.core.movies.BrowsedMovieDetails
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSortStore
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.overlay.SourceListOverlay
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.tv.remote.RemoteTouches
import io.github.zimbrel.qorvel.tv.remote.controls
import io.github.zimbrel.qorvel.tv.remote.save
import io.github.zimbrel.qorvel.tv.series.toldHeldBack
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.AccountParts
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceAccounts
import io.github.zimbrel.qorvel.tv.sources.SourceFlow
import io.github.zimbrel.qorvel.tv.sources.SourceParts
import io.github.zimbrel.qorvel.tv.sources.SourcePlaybacks
import io.github.zimbrel.qorvel.tv.sources.SourcesEntry
import io.github.zimbrel.qorvel.tv.sources.localDay
import io.github.zimbrel.qorvel.tv.crash.crashReportsOf
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.tests.TestTools
import io.github.zimbrel.qorvel.tv.ui.language.ProfileLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.update.DeviceUpdates
import io.github.zimbrel.qorvel.tv.update.SelfUpdate
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.versionCodeOf
import io.github.zimbrel.qorvel.tv.work.AwaitedGuides
import io.github.zimbrel.qorvel.tv.work.BehindTheScreen
import io.github.zimbrel.qorvel.tv.work.ForegroundRefreshTasks
import io.github.zimbrel.qorvel.tv.work.IdleConnections
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import io.github.zimbrel.qorvel.tv.work.RefreshEnd
import io.github.zimbrel.qorvel.tv.work.RefreshSchedule
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import io.github.zimbrel.qorvel.tv.work.Refreshed
import io.github.zimbrel.qorvel.tv.work.androidEndOf
import io.github.zimbrel.qorvel.tv.vault.SinceBoot
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import io.github.zimbrel.qorvel.tv.vault.DeviceTwins
import io.github.zimbrel.qorvel.tv.vault.HouseholdTwins
import io.github.zimbrel.qorvel.tv.vault.TwinParts
import io.github.zimbrel.qorvel.tv.vault.TwinsInTheApp
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import io.github.zimbrel.qorvel.tv.vault.deviceVault
import io.github.zimbrel.qorvel.tv.vault.networkChanges
import io.github.zimbrel.qorvel.tv.vault.settingExchange
import io.github.zimbrel.qorvel.tv.vault.twinsEntry
import io.github.zimbrel.qorvel.ui.LateContents
import io.github.zimbrel.qorvel.ui.OpeningRefreshes
import io.github.zimbrel.qorvel.ui.mayFirstComeBesideAStream
import io.github.zimbrel.qorvel.ui.live.OpeningTurn
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

/**
 * The app's long-lived dependencies, built once by [QorvelApplication].
 *
 * @param ioDispatcher where the network and the database run; never the main thread.
 * @param buildTime the build's fixed date ([BuildInfo]), floor of the clock guards.
 * @param openDriver opens the file of the database; replaced in tests by one that fails.
 * @param deviceKey the vault's device key; the Keystore one, replaced in tests by one that fails.
 * @param updateApiUrl where releases are read, asked at each check; the GitHub API, a local server in tests, none in a build a store
 *   updates.
 * @param refreshTasks keeps the tasks that refresh the sources, and those of the guides; null for those of this process, which run
 *   while the app is in front.
 * @param startsInFront whether the app counts as in front before a screen says so; not in the app, whose process may start
 *   without one.
 * @param elapsed the time since the device started, sleep included; never its hour, which may be changed.
 * @param offersVault whether the settings offer the vault of the household; the tests alone say otherwise than the app.
 * @param vaultOf the vault that is asked, given that of the device: the tests alone take another, as the native library that draws its words is not on the JVM.
 * @param interfaces the choice of the interface of the device; null where there is none.
 * @param isListPerSource whether a profile is shown the list of one source at a time rather than one of them all; the tests alone say otherwise than the app.
 */
class AppGraph(
    context: Context,
    internal val ioDispatcher: CoroutineDispatcher,
    val clock: Clock,
    val buildTime: Instant,
    private val databaseName: String = DriverFactory.DATABASE_NAME,
    private val openDriver: (DriverFactory) -> SqlDriver = DriverFactory::createDriver,
    private val deviceKey: DeviceKey = KeystoreCipher(),
    private val updateApiUrl: () -> String? = { UpdateChecker.GITHUB_API },
    private val refreshTasks: (Context, Refreshed) -> RefreshTasks? = { _, _ -> null },
    startsInFront: Boolean = true,
    val elapsed: () -> Duration = { SystemClock.elapsedRealtime().milliseconds },
    offersVault: Boolean = IS_VAULT_OFFERED,
    vaultOf: (VaultAccess) -> VaultAccess = { it },
    val interfaces: InterfaceChoices? = null,
    val isListPerSource: Boolean = IS_LIST_PER_SOURCE,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    // The vault's values once it is open: until then the journal knows no secret, and is told no address either.
    @Volatile
    private var vaultValues: () -> Set<String> = { emptySet() }

    /** What the app writes of itself, kept in memory for a crash report: hosts and ids of channels, never an address nor a credential. */
    val journal = Journal({ vaultValues() }, clock)

    // Whether a screen is in front, whatever it shows; read from any thread.
    @Volatile
    private var isShown = startsInFront

    private val front = MutableStateFlow(startsInFront)

    /**
     * Whether a screen of the app is in front. Behind another app, which may use the same accounts, nothing is asked of a provider:
     * no request starts, those under way stop, and so do the refreshes; no connection is kept for a next one. So it is behind the question of
     * [who] watches.
     */
    val inFront: StateFlow<Boolean> = front

    /** Activities started and not yet stopped: the old one may be stopped after the new one started, and the app is still in front. */
    private var started = 0

    /** The activity started: the app is in front. */
    fun activityStarted() {
        started++
        setInFront(true)
    }

    /** The activity stopped: the app is behind unless another started meanwhile. */
    fun activityStopped() {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) setInFront(false)
    }

    /** A screen of the app came in front, or went behind another app. */
    fun setInFront(isInFront: Boolean) {
        isShown = isInFront
        followFront()
        if (!isInFront) openingTurn.left()
        // Off the main thread: closing one may write to it.
        if (!isInFront) scope.launch { orElse("idle connections", Unit) { connections.evictAll() } }
    }

    private val nobodyInUse = MutableStateFlow<NobodyInUse?>(null)

    /** Not null while no profile is in use, and [profile] is null for it: that of a child was, and was deleted elsewhere. */
    val nobody: StateFlow<NobodyInUse?> = nobodyInUse.asStateFlow()

    private val asksWho = MutableStateFlow<Boolean?>(null)

    /** Whether the app asks who watches, null until it is read. */
    val asksWhoWatches: StateFlow<Boolean?> = asksWho.asStateFlow()

    /** Who watches, asked before the screens. */
    val who: WhoWatches = WhoWatches(scope, elapsed, asksWho, profiles = { database.await(); withContext(ioDispatcher) { profileStore().all().size } }, isNobody = { nobody.value != null }, onChange = ::followFront)

    // From the screens and from what reads the option. Not before it is known whether the question is to be asked.
    @Synchronized
    private fun followFront() {
        front.value = isShown && who.isAsked.value == false
    }

    /** From a child's profile, not without its [pass]. */
    fun askWhoWatches(isOn: Boolean, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice("who watches", pass) {
        asksWho.value = withContext(ioDispatcher) {
            WhoWatchesStore(DeviceSettingStore(database.await(), clock)).run {
                save(isOn)
                load()
            }
        }
        true
    }

    /**
     * Where the guides are read, stored and matched, and the channels classified: nobody waits for it, and it may run while something
     * plays.
     */
    private val behind = BehindTheScreen(ioDispatcher)

    /** Spares each server a burst, of requests and streams together. */
    private val pacer = HostPacer()

    private val connections = ConnectionPool()

    /**
     * The one OkHttp of the app, built after Conscrypt was installed. Ktor derives its engine's client
     * from it (same pool and dispatcher), which the logos go through; the streams of Media3 too, with a pool of their own. Never
     * shut down here. Once a request is done, it keeps no connection to the server of the stream while something plays, nor any behind another app.
     */
    val okHttp: OkHttpClient =
        OkHttpClient.Builder().connectionPool(connections).eventListener(IdleConnections(connections) { !front.value || isBesideTheStream(it) }).build()

    private fun isBesideTheStream(host: String) = priority.isPlaying && pacer.isStreaming(host)

    /** Shared by every engine: one stream at a time, app-wide, and none beside a connection that waits idle in the pool of [okHttp]. */
    val streamGate = StreamGate(pacer, closeIdle = connections::evictAll)

    /**
     * Quitting ends the process too when a stream may still be open that nobody could close, and the app was not opened again meanwhile, be it on
     * the question of who watches.
     */
    fun quitProcess() {
        scope.launch {
            QuitProcess(streamGate, isInFront = { isShown }) { android.os.Process.killProcess(android.os.Process.myPid()) }
                .afterQuit { settleWrites() }
        }
    }

    /** What was written before ends before the process does: a write waits for those in front of it, and the wait is cut short after a while. */
    internal suspend fun settleWrites() {
        orElse("writes before the process ends", Unit) {
            val write = scope.async { database.await().transaction { } }
            withTimeoutOrNull(WRITES_LIMIT_MS) { write.await() }
            Unit
        }
    }

    /** The shared HTTP client; its [NetClient.close] releases Ktor only, never [okHttp]. */
    val net: NetClient = NetClient(okHttp, NetConfig(appVersion = versionName()), ioDispatcher, inFront, pacer)

    /** The languages of the profile in use, read each time the database opens: known before any screen that waits for it. */
    val language: ProfileLanguage = ProfileLanguage()

    private val inUse = MutableStateFlow<ViewerProfile?>(null)

    /** The profile in use, null until the database is open, and while there is [nobody]. */
    val profile: StateFlow<ViewerProfile?> = inUse.asStateFlow()

    private val colorsInUse = MutableStateFlow(ChosenColors())

    /** The colours of the profile in use; the original ones until the database is open. */
    val colors: StateFlow<ChosenColors> = colorsInUse.asStateFlow()

    private val adultsOpen = MutableStateFlow<PinPass?>(null)

    /**
     * What shows the adult channels of the profile in use, null as long as they are hidden: from each start, and again once the profile or
     * the app is left. Kept nowhere. The screens that show channels are to be made again each time it changes.
     */
    val adults: StateFlow<PinPass?> = adultsOpen.asStateFlow()

    fun showAdults(pass: PinPass) {
        adultsOpen.value = pass
    }

    fun hideAdults() {
        adultsOpen.value = null
    }

    private fun take(profiles: ProfileStore) {
        language.read(profiles)
        val current = profiles.currentOrNull()
        // Before the next one shows; nor are they to be found open when coming back to the one before.
        if (inUse.value?.id != current?.id) hideAdults()
        nobodyInUse.value = profiles.nobody()
        inUse.value = current
        colorsInUse.value = ChosenColors.of(current?.accent, current?.background)
    }

    /** The languages of the tracks that the profile in use wants to be played. */
    fun trackLanguages(): TrackLanguages = language.tracks(deviceLanguages())

    /** The same, now and each time they change, for what plays already. */
    val trackLanguagesInUse: Flow<TrackLanguages> = language.followTracks(::deviceLanguages)

    /**
     * The local database, opened by [start] on [ioDispatcher] with the default profile in it. Whatever
     * needs it is an [Opening] too: after a failure, the next to ask tries again, down to the database.
     */
    val database: Opening<QorvelDatabase> = Opening(scope) {
        val driver = openDriver(DriverFactory(appContext, databaseName))
        try {
            createDatabase(driver).also {
                val profiles = ProfileStore(it, clock)
                profiles.ensureDefault()
                take(profiles)
                it.withdrawClosedLists(isListPerSource)
                marginInUse.value = ScreenMarginStore(DeviceSettingStore(it, clock)).load()
                idleStopInUse.value = IdleStopStore(DeviceSettingStore(it, clock)).load()
                enginesInUse.value = EngineChoiceStore(DeviceSettingStore(it, clock)).all()
                asksWho.value = WhoWatchesStore(DeviceSettingStore(it, clock)).load()
                startInUse.value = StartScreenStore(DeviceSettingStore(it, clock)).load()
                RemoteStore(DeviceSettingStore(it, clock)).let { store ->
                    remoteInUse.value = store.controls()
                    remoteTroubleToTell.value = store.trouble()
                }
            }
        } catch (e: Exception) {
            // The next try opens the file anew: this connection must not stay on it.
            driver.close()
            throw e
        }
    }

    /**
     * The secret vault, opened by [start] after the database. Its [CipherSecretVault.storage] says
     * whether the Keystore opened the vault's data key: in MEMORY_ONLY, the app says so and asks secrets again.
     */
    val vault: Opening<CipherSecretVault> = Opening(scope) {
        val database = database.await()
        openSecretVault(deviceKey, AesGcmCipher, SourceStore(database, clock), DeviceSettingStore(database, clock), ioDispatcher).also { vault ->
            vaultValues = vault::knownValues
            // Left for another launch rather than lost with the key of this one; they read in clear as well.
            if (vault.storage == VaultStorage.ENCRYPTED_ROWS) {
                orElse("encryption of the logos", Unit) { OverlaySecrets(database, vault, ioDispatcher).sealStored() }
            }
        }
    }

    /** The one way to add, change and delete sources: imports rely on there being no other. */
    val sources: Opening<SourceRegistry> = Opening(scope) {
        val store = SourceStore(database.await(), clock)
        // What another device wrote is no address typed here: it opens nothing unless it could have been.
        heldVault?.let { SourceRegistry(store, vault.await(), ioDispatcher, it.received::isRefused) } ?: SourceRegistry(store, vault.await(), ioDispatcher)
    }

    /** The cached groups and channels of the sources. */
    val channels: Opening<ChannelStore> = Opening(scope) {
        ChannelStore(database.await(), vault.await(), ioDispatcher)
    }

    /** The cached movie catalogues of the sources; nothing reads them from a provider before the movies are asked for. */
    val movies: Opening<MovieStore> = Opening(scope) {
        MovieStore(database.await(), vault.await(), clock, ioDispatcher)
    }

    /** The same of their series, with the episodes of those that were opened. */
    val series: Opening<SeriesStore> = Opening(scope) {
        SeriesStore(database.await(), vault.await(), clock, ioDispatcher)
    }

    /** Where the lists and the guides are downloaded, before they are read. */
    private val listFolder get() = Path(File(appContext.cacheDir, LIST_FOLDER).path)

    /**
     * The one factory of readers: its folder admits no other. Internal cache, never the external one: a list
     * is written there with its credentials in clear.
     */
    private val readers by lazy { SourceReaders(net, listFolder, clock, ioDispatcher, heldVault?.received?.files) }

    /** As long as the process, whatever the screens and the app going behind another. */
    private val sourceFailures = SourceFailures()

    /**
     * Imports the sources. Opening it deletes the lists a killed process left, then reads again those stored by older rules, without
     * any request.
     */
    val importer: Opening<SourceImporter> = Opening(scope) {
        val received = heldVault?.received
        // A source that another device added is asked for by the app itself: what its provider refused is not to be asked again by each launch.
        if (received != null) database.await().let { withContext(ioDispatcher) { sourceFailures.takeUp(KeptRefusals(it, clock)) } }
        SourceImporter(
            sources.await(), channels.await(), guideMatches.await(), announcedGuides.await(), readers, clock, ioDispatcher, versionName(), sourceFailures, received?.deposits(),
            onUnmatched = { logFailure("channels matched to the guides", it) },
        ).also {
            it.purgeOrphans()
            it.replayStoredLists()
        }
    }

    /**
     * The folder of the pause buffer, emptied of what a killed process left: its segments would hold the storage until the next
     * pause. A ring is built there only once it is open.
     */
    internal val timeshiftFolder: Opening<File> = Opening(scope) {
        File(appContext.cacheDir, TIMESHIFT_FOLDER).also { SegmentRing.purge(it) }
    }

    /** Plans the refreshes of the sources. Opening it follows them from then on. */
    private val refreshes: Opening<RefreshSchedule> = Opening(scope) {
        schedule(tasksOf(Refreshed.SOURCE), sources.await().observe().combine(sourceFailures.all) { sources, failed -> sources.map { it.refreshPlan(failed[it.id]) } })
    }

    /** Plans those of the guides, in the same way. */
    private val guideRefreshes: Opening<RefreshSchedule> = Opening(scope) {
        schedule(guideTasks, guides.await().observePlans())
    }

    private val guideHosts: Opening<GuideHosts> = Opening(scope) {
        GuideHosts(guides.await(), sources.await(), channels.await(), DeviceSettingStore(database.await(), clock), ioDispatcher)
    }

    private val guideTasks by lazy { tasksOf(Refreshed.GUIDE) }

    private fun tasksOf(kind: Refreshed) = refreshTasks(appContext, kind) ?: ForegroundRefreshTasks(scope, inFront, clock) { refresh(kind, it) }

    private fun schedule(tasks: RefreshTasks, plans: Flow<List<RefreshPlan>>) =
        RefreshSchedule(plans, tasks, clock, { Log.w("QorvelWork", it) }).also { scope.launch { it.follow() } }

    internal val priority = PlaybackPriority(::awaitClosed, streamGate.isUnknown)

    /** Those that play, or that will once the wait for a guide is over: what was held until then is not to be asked for beside them. */
    private val screensToPlay = MutableStateFlow(0)

    /** Those the channel the app opens on waits for. */
    private val awaitedGuides = AwaitedGuides(screensToPlay)

    /** Whether the channel the app opens on waits for a guide. */
    val isGuideAwaited: Flow<Boolean> = awaitedGuides.isAwaited

    private val openingRefreshes by lazy {
        OpeningRefreshes(
            listOf(LateContents({ guides.await().plans() }, ::isWorthAWait, { guideRefreshes.await() }, guideTasks, isLeftToItsTask = { !guides.await().hasProgrammes(it) })),
            settings = { DeviceSettingStore(database.await(), clock) }, clock, ioDispatcher, leastBetween = BETWEEN_AWAITED_GUIDES, againAfter = AGAIN_AFTER_A_KEY,
        )
    }

    /** Whether half of the lines of guide [id] are empty, or all of them, and nothing brings it beside a channel. */
    private suspend fun isWorthAWait(id: String): Boolean {
        val guides = guides.await()
        val isWorthIt = guides.hasEnded(id, clock.now()) || (!guides.hasProgrammes(id) && !comesBeside(id))
        // Asked last: it may take long to read.
        return isWorthIt && !guideHosts.await().isApart(id)
    }

    /** Whether guide [id] is imported whatever plays, having no programme yet. */
    private suspend fun comesBeside(id: String) = mayFirstComeBesideAStream(id, guideHosts.await(), guides.await(), sources.await()) {
        withContext(ioDispatcher) { ProfileStore(database.await(), clock).currentOrNull()?.ratingCap != null }
    }

    /** What the first channel waits for. A turn that a key cut short, or the app being left, is given back a while later. */
    private val openingTurn = OpeningTurn(scope + Dispatchers.Main.immediate, ::beginOpening, ::awaitGuides, { openingRefreshes.giveBack(it) })

    /**
     * The app opens on a channel, or is about to: a guide that is late and has nothing left for half of its channels, or never came, is downloaded before the
     * channel plays, for a few seconds at most and until a key is pressed, those of the volume aside. On the main thread, before [whilePlaying] and [beforePlaying].
     */
    fun opensOnAChannel() {
        demandsAtOpening = touches.demands.value
        openingTurn.opened()
        opens.value = false
    }

    /** How many keys had asked something as the app opened: one pressed since, before the guides to wait for are known too, ends the wait. */
    private var demandsAtOpening = 0L

    private suspend fun awaitGuides(ids: Set<String>) = awaitedGuides.during(ids) {
        val isCut = merge(flow { openingRefreshes.settled(ids); emit(false) }, touches.demands.filter { it != demandsAtOpening }.map { true }).first()
        if (isCut) orElse("guides given back", Unit) { openingRefreshes.giveBack(ids) }
    }

    /** A key ends the wait while what is late is still being read too. */
    private suspend fun beginOpening(): Set<String> = coroutineScope {
        val keys = launch { touches.demands.first { it != demandsAtOpening }; openingTurn.skip() }
        try {
            openingRefreshes.begin()
        } finally {
            keys.cancel()
        }
    }

    private val opens = MutableStateFlow(false)

    /**
     * The app opens, or may at its return, on a screen that is not known yet: the scheduled refreshes ask for nothing until [opensOnAChannel], [startChosen] or
     * [releaseRefreshes]. A list asked for at once would hold the one connection the guide awaited is to have.
     */
    fun holdRefreshes() {
        opens.value = true
    }

    /** What opens waits for no guide. */
    fun releaseRefreshes() {
        opens.value = false
    }

    /** Returns once it is known whether a channel waits for a guide, and for which. Not for ever: the screens may be a while in coming, behind a question. */
    private suspend fun awaitOpening() {
        withTimeoutOrNull(LONGEST_HOLD) {
            opens.first { !it }
            merge(flow { emit(openingTurn.over()) }, awaitedGuides.isAwaited.filter { it }.map { }).first()
        }
    }

    /** Runs [ask] for [id] once what opens is known, as long as no channel waits for another one, and ends its import otherwise. */
    private suspend fun unlessGuideAwaited(id: String, ask: suspend () -> Unit) {
        awaitOpening()
        if (!awaitedGuides.run(id, ask)) throw GaveWay()
    }

    /**
     * The scheduled refresh of [sourceId], through the one [importer]. It asks nothing of a source that is not late, and gives
     * way to what plays, and to a guide awaited as the app opens: planned again, it is done, not failed, as its tries are counted. An M3U list that is downloaded already goes on
     * being read and put in place beside what plays, rather than asked for again; the lists of the panels are read as they come.
     */
    suspend fun refreshSource(sourceId: String): RefreshEnd = androidEndOf {
        val ran = !priority.isPlaying && try {
            importer.await().importIfDue(sourceId) { ask -> unlessGuideAwaited(sourceId) { unlessPlaying(sourceId, ask) } }
            true
        } catch (_: GaveWay) {
            false
        }
        if (!ran) refreshes.await().postpone(sourceId)
        // What it leaves for what plays, the list that changed has asked for: [classifyPaced] goes on with it.
        priority.unlessPlaying(asksNothing = true) { classifyDue() }
        findRenames()
    }

    /** Runs [ask] for [id] as long as nothing plays, nor is about to but for what waits for it, and ends its import otherwise. */
    private suspend fun unlessPlaying(id: String, ask: suspend () -> Unit) {
        val isKept = screensToPlay.value > 0 && !awaitedGuides.hasTurn(id)
        if (isKept || !priority.unlessPlaying(refresh = ask)) throw GaveWay()
    }

    /**
     * The scheduled import of [guideId], through the one [guideImporter], in the same way; the screens ask for it too, when
     * they show a source. A guide that holds no programme, a new one above all, is imported whatever plays where its accounts are known to allow
     * more than one connection, as it would never come to a viewer who always watches something, or where the profile has a rating cap, and so is any that comes from none of the sources; elsewhere it waits for the end of what plays, as any other. What the provider or the file made fail waits as its [RefreshPlan] tells, counted with the guide:
     * the tries of its task would double that. One given another address meanwhile is late still, however the import of the
     * previous one ended: it comes back as one that gave way. One the viewer just asked for is left to that download first, which
     * sets the channel aside: given up for another channel, it comes in this way.
     */
    suspend fun refreshGuide(guideId: String): RefreshEnd = androidEndOf(waitsByItself = ::isCountedWithTheGuide) {
        var isUnreadable = false
        try {
            val import: suspend (Online) -> Unit = { online ->
                isUnreadable = guideImporter.await().importIfDue(guideId, priority::isPlaying, online) == GuideImportResult.MissingAddress
            }
            val besideAChannel: suspend (Online) -> Unit = { beside ->
                try {
                    import { ask -> unlessGuideAwaited(guideId) { beside(ask) } }
                } catch (_: GaveWay) {
                    // It comes beside the channel, once the one awaited is there or given up.
                    awaitedGuides.over()
                    import(beside)
                }
            }
            if (!guides.await().hasProgrammes(guideId) || guideHosts.await().isApart(guideId)) awaitAsked(guideId)
            if (guideHosts.await().importApart(guideId, besideAChannel)) {
                // Its server counts nothing for the accounts.
            } else if (comesBeside(guideId)) {
                besideAChannel { ask -> ask() }
            } else {
                val onceNothingPlays = suspend {
                    !priority.isPlaying && try {
                        // The download alone gives way: what is downloaded is written beside what plays, rather than asked for again.
                        import { ask -> unlessGuideAwaited(guideId) { unlessPlaying(guideId, ask) } }
                        true
                    } catch (_: GaveWay) {
                        false
                    }
                }
                // One that another guide was awaited before comes after it, the app being on a list that plays nothing.
                val ran = onceNothingPlays() || run { awaitedGuides.over(); onceNothingPlays() }
                // A profile with a rating cap may have come meanwhile, whose channel waits for it. Any other is planned again below, as one that is done.
                if (!ran && comesBeside(guideId)) besideAChannel { ask -> ask() }
            }
            priority.unlessPlaying(asksNothing = true) { classifyDue() }
        } catch (e: Exception) {
            if (isCountedWithTheGuide(e)) guideRefreshes.await().postpone(guideId)
            throw e
        }
        // Late until the user gives its address again: nothing would come of another run.
        if (!isUnreadable) guideRefreshes.await().postpone(guideId)
    }

    /** Ends an import whose download gave way to what plays: neither a failure nor the end of who asked for it. */
    private class GaveWay : CancellationException("gave way to what plays")

    /** Waits for the end of what the viewer has asked for of [guideId], or of a source that uses it. */
    private suspend fun awaitAsked(guideId: String) {
        val asked = guides.await().sourcesUsing(guideId).map { it.sourceId }.toSet() + guideId
        sourceManager.refreshing.first { now -> now.none { it in asked } }
    }

    /** Not a stop behind another app: the task stays due for the return, as that of a source. */
    private fun isCountedWithTheGuide(failure: Exception) = (failure is NetException && failure !is NetException.Behind) || failure is XmltvException

    /** What a task of refresh runs. */
    suspend fun refresh(kind: Refreshed, id: String): RefreshEnd = when (kind) {
        Refreshed.SOURCE -> refreshSource(id)
        Refreshed.GUIDE -> refreshGuide(id)
    }

    /**
     * Keeps the scheduled refreshes from the providers until cancelled: held by each screen that plays, as long as it is in
     * front, paused or not. What is late is then asked for.
     */
    suspend fun whilePlaying(): Nothing {
        screensToPlay.update { it + 1 }
        try {
            openingTurn.over()
            priority.playing()
        } finally {
            screensToPlay.update { it - 1 }
            refreshLate()
        }
    }

    /** Holds what plays of a source while the viewer refreshes it. */
    internal val aside = AsideForRefresh({ streamGate.lastTicket }, ::awaitClosed)

    /** Waits until no stream is open, up to the one of ticket [upTo]. */
    private suspend fun awaitClosed(upTo: Long) = runInterruptible(ioDispatcher) { streamGate.awaitClosed(upTo) }

    private suspend fun awaitClosed() = awaitClosed(Long.MAX_VALUE)

    /** Waits, briefly, for the refresh that gives way to let go of its connection: a provider that allows one would refuse the stream. */
    suspend fun awaitYield() = priority.awaitYield()

    /**
     * What a stream is not to be asked for without: the end of the wait for a guide as the app opens, the connection of the refreshes given back, that of
     * the stream before closed (the player stops it without waiting), and [lastRenderLevel] for its decoder.
     */
    suspend fun beforePlaying() {
        holdingStream.first { !it }
        openingTurn.over()
        awaitYield()
        awaitClosed()
        if (lastRenderLevel == null) renderLevel()
    }

    /** Refreshes in the background the sources and the guides that are late: the app came in front. Nothing is told of a failure, the tasks stay. */
    fun refreshLate(): Job = scope.launch {
        if (hasShown) scope.launch { matchLeft() }
        listOf(refreshes, guideRefreshes).forEach { androidEndOf { it.await().catchUp() } }
        classifyPaced()
        findRenames()
        // One that failed is tried again: nothing that changes may ask for it.
        androidEndOf { listUpkeep.await().computeDue() }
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

    /**
     * Keeps the country and the theme of the channels. Opening it classifies what is due, what a killed process left first, then
     * each time an import or a guide that changes asks for it.
     */
    private val classifier: Opening<ChannelClassifier> = Opening(scope) {
        // Behind the screen, as the guides: on a box of few cores, the picture goes first.
        ChannelClassifier(database.await(), DeviceSettingStore(database.await(), clock), behind)
            .also {
                scope.launch {
                    it.asked().collect {
                        classifyPaced()
                        // A list that changed asks for both, whoever asked for that list.
                        findRenames()
                    }
                }
            }
    }

    /** Waited for by the refreshes: once their task is over, the process may not last. */
    private suspend fun classifyDue() = classifier.await().classifyDue()

    /**
     * It asks nothing of the providers: it goes on while something plays, which may last for hours, behind the screen and a page of
     * channels at a time with a pause in between, so as to leave the processor to the stream. Stopped there, the names, countries and
     * themes of a list stored by older rules would stay as they were for as long as something plays.
     */
    private suspend fun classifyPaced() {
        androidEndOf { classifier.await().classifyDue(betweenPages = { if (priority.isPlaying) delay(PAUSE_WHILE_PLAYING) }) }
    }

    /** What the sources may have renamed of what was organised. */
    private val renameProposals: Opening<RenameProposalStore> = Opening(scope) { RenameProposalStore(database.await(), vault.await(), ioDispatcher, isListPerSource) }

    /** After a refresh; it gives way to what plays, and starts again at [refreshLate]. Not a failure of the refresh when it fails. */
    private suspend fun findRenames() = orElse("renamed channels", Unit) { priority.unlessPlaying(asksNothing = true) { renameProposals.await().computeDue() } }

    /** What there is to propose to the profile in use, as it may see it, then each time it changes. */
    fun renames(): Flow<List<RenameProposal>> = ofTheViewer("renamed channels", emptyList()) { id, pass -> renameProposals.await().follow(id, pass) }

    /** The guide kept for each channel: the only one of the database, as it matches one list at a time. */
    val guideMatches: Opening<EpgMatchStore> = Opening(scope) {
        EpgMatchStore(database.await(), behind, isListPerSource = isListPerSource)
    }

    /** The channels without a guide and those the user gave one, whoever may see them, then each time they change. The names are those the profile in use may see. */
    fun guideGaps(): Flow<GuideGaps> =
        ofTheViewer("channels without a guide", GuideGaps(emptyList(), emptyMap())) { id, pass -> guideMatches.await().gaps(id, showsAdults = pass?.profileId == id) }

    /** What a channel of the source [sourceId] can be given, as the profile in use may see it. */
    suspend fun guideOffers(sourceId: String): List<GuideOffer> = orElse("channels of the guides", emptyList()) { guideMatches.await().offers(sourceId, showsAdults = adults.value != null) }

    /** The guides of the user and their links to the sources. */
    val guides: Opening<GuideStore> = Opening(scope) {
        GuideStore(database.await(), vault.await(), guideMatches.await(), clock, ioDispatcher)
    }

    /** The id of the profile whose lists the screens show: [profile], not the stored choice, which a change that failed half way may be ahead of. */
    private suspend fun profileId(): String {
        database.await()
        return checkNotNull(inUse.value).id
    }

    /** What [read] gives for the profile in use, anew each time it is another one, or its adult channels are shown or hidden. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> ofTheViewer(what: String, onFailure: T, read: suspend (profileId: String, pass: PinPass?) -> Flow<T>): Flow<T> = retried(what, onFailure) {
        database.await()
        // Read in this order: what a PIN showed is hidden before another profile is in use.
        combine(inUse, adults) { _, _ -> inUse.value?.id to adults.value }.distinctUntilChanged()
            .flatMapLatest { (id, pass) -> if (id == null) emptyFlow() else retried(what, onFailure) { read(id, pass) } }
    }

    private suspend fun profileStore() = ProfileStore(database.await(), clock)

    /**
     * The channels as the profile in use organises them, null until they are for the first time, then each time they change. Where each source has its list, those of the sources that are not
     * shown are read once [areOthersAsked]: none of them is to hold back the first one to show.
     */
    fun channelLists(areOthersAsked: Flow<Boolean> = flowOf(true)): Flow<ChannelLists?> = retried("channel list", onFailure = null) {
        (if (isListPerSource) listsBySource(profileId(), adults.value, areOthersAsked) else effectiveLists.await().follow(profileId(), adults.value).map { read -> read?.let { ListSections.traced(ListSections.OF) { ChannelLists.of(it) } } })
            .onEach { lists -> takeGuides(lists?.ofEverySource.orEmpty()) }
    }.flowOn(Dispatchers.Default)

    /** All those the profile may be shown are kept at hand: another source is then shown at once, and a reminder, a playlist or a channel that stands in for another is found in its own. */
    private suspend fun listsBySource(profileId: String, pass: PinPass?, areOthersAsked: Flow<Boolean>): Flow<ChannelLists?> {
        val made = ListsBySource()
        return effectiveLists.await().followEach(profileId, pass, shownSources.await().follow(profileId), areOthersAsked).map { read -> ListSections.traced(ListSections.OF) { made.of(read) } }.distinctUntilChanged()
    }

    /** What each of [lists] says of the guides of its channels. */
    private fun takeGuides(lists: List<ChannelLists>) {
        guideStandIns.value = buildMap { lists.forEach { its -> its.channels.forEach { (channel, shown) -> shown.guideFrom?.let { put(channel, it) } } } }
        if (lists.isNotEmpty()) ratingGuides.update { known -> known.filterKeys { channel -> lists.none { channel in it.channels } } + lists.flatMap { ratingGuidesOf(it).entries }.associate { it.toPair() } }
    }

    /** The source whose list profile [profileId] is shown; null without one, or as long as there is one list of them all. */
    private suspend fun sourceShown(profileId: String): String? = if (isListPerSource) shownSources.await().shown(profileId).sourceId else null

    /** How the profile in use has the list that it is shown. */
    private suspend fun layoutShown(): ListLayout {
        val profile = profileId()
        val its = overlayEditor.await().profile(profile)
        return sourceShown(profile)?.let { its.inListOf(it).layout() } ?: its.layout()
    }

    /** Changes that list, [all] when there is one list of all the sources; nothing when it is no longer that of the source [from], which the screen showed as it was asked for. */
    private suspend fun changeLayoutShown(from: String?, all: suspend ProfileOverlay.() -> Unit, ofSource: suspend SourceListOverlay.() -> Unit) {
        val profile = profileId()
        val its = overlayEditor.await().profile(profile)
        val source = sourceShown(profile)
        when {
            !isListPerSource -> its.all()
            source != null && source == from -> its.inListOf(source).ofSource()
        }
    }

    /** The quality whose guide each line shows, its own having none, as the last list read tells. */
    private val guideStandIns = MutableStateFlow<Map<Channel, Channel>>(emptyMap())

    /**
     * The qualities whose guides rate what a channel shows, for those that are not rated by their own alone. A line may be led by another quality
     * than the one that plays since the list was made again: both count then. Kept for what left the lists, as a line hidden while it plays.
     */
    private val ratingGuides = MutableStateFlow<Map<Channel, Set<Channel>>>(emptyMap())

    private fun ratingGuidesOf(lists: ChannelLists): Map<Channel, Set<Channel>> = buildMap {
        lists.channels.forEach { (lead, its) ->
            val ofLine = its.guideFrom ?: lead
            if (ofLine != lead) put(lead, setOf(ofLine))
            its.variants.forEach { if (it.channel != lead) put(it.channel, setOf(ofLine, it.channel)) }
        }
    }

    /** Where the programmes of [channel] are read. */
    private fun guideOf(channel: Channel): Channel = guideStandIns.value[channel] ?: channel

    /** What [read] gives there, from another quality as soon as the line takes its programmes from that one. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> followingGuide(channel: Channel, read: (Channel) -> Flow<T>): Flow<T> =
        guideStandIns.map { it[channel] ?: channel }.distinctUntilChanged().flatMapLatest { read(it) }

    /** Whether the profile in use shows the qualities of a channel as one line; they are by default. */
    suspend fun groupsVariants(): Boolean = orElse("qualities as one line", true) { overlayEditor.await().profile(profileId()).layout().groupsVariants }

    /** Keeps whether the profile in use shows the qualities of a channel as one line, whatever becomes of the screen. */
    fun groupVariants(isGrouped: Boolean): Deferred<SettingEnd> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        withContext(ioDispatcher) {
            orElse("qualities as one line", SettingEnd.FAILED) {
                if (overlayEditor.await().profile(profileId()).setVariantsGrouped(isGrouped) is HlcResult.Issued) SettingEnd.DONE else SettingEnd.FAILED
            }
        }
    }

    /** Whether the lists of the profile in use show the names without their country prefix nor their quality marks; they do by default. */
    suspend fun simplifiesNames(): Boolean = orElse("simplified names", true) { overlayEditor.await().profile(profileId()).layout().simplifiesNames }

    /** Keeps whether the lists of the profile in use show the names simplified, whatever becomes of the screen. */
    fun simplifyNames(isSimplified: Boolean): Deferred<SettingEnd> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        withContext(ioDispatcher) {
            orElse("simplified names", SettingEnd.FAILED) {
                if (overlayEditor.await().profile(profileId()).setNamesSimplified(isSimplified) is HlcResult.Issued) SettingEnd.DONE else SettingEnd.FAILED
            }
        }
    }

    /** Whether the screens show the profile in use the numbers of the channels; the lists it follows tell it too. */
    suspend fun showsNumbers(): Boolean = orElse("numbers of the channels", ListLayout(null, null).showsNumbers) { overlayEditor.await().profile(profileId()).layout().showsNumbers }

    /** Keeps whether the profile in use is shown the numbers of the channels, whatever becomes of the screen. */
    fun showNumbers(isShown: Boolean): Deferred<SettingEnd> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        withContext(ioDispatcher) {
            orElse("numbers of the channels", SettingEnd.FAILED) {
                if (overlayEditor.await().profile(profileId()).setNumbersShown(isShown) is HlcResult.Issued) SettingEnd.DONE else SettingEnd.FAILED
            }
        }
    }

    /** Whether this device keeps its own value of each setting of the profile in use that may be shared, by key; null while there is no vault to share it in. */
    fun ownSettings(): Flow<Map<String, Boolean>?> =
        retried("settings of its own", onFailure = null) { OwnSettings(database.await(), clock).follow(profileId()) }.flowOn(ioDispatcher)

    /** Has this device keep the settings [keys] of the profile in use for itself, or take again those the devices share, whatever becomes of the screen. */
    fun setOwn(keys: Set<String>, isOwn: Boolean): Deferred<SettingEnd> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        // Before any wait, as for its colours.
        val profile = orElse("profile to share", null) { profileId() } ?: return@async SettingEnd.FAILED
        val changed = changingProfiles("settings of its own") {
            choosing.withLock { OwnSettings(database.await(), clock).setOwn(profile, keys, isOwn) }
            true
        }
        if (!changed.await()) return@async SettingEnd.FAILED
        // The languages of the others may lack in the guides.
        if (!isOwn && keys.any { it in LANGUAGE_SETTINGS }) scope.launch { orElse("guides in the language", Unit) { guideImporter.await().followLanguages() } }
        SettingEnd.DONE
    }

    /** Tells to read again the settings of the profile in use: now, then each time one of them, or of the device, may have changed, for as long as there is a vault. */
    fun settingsChanged(): Flow<Unit> = retried("settings that changed", onFailure = Unit) { OwnSettings(database.await(), clock).changes(profileId()) }.flowOn(ioDispatcher)

    /** As [ranking], once those that were asked for are kept; null when it cannot be read. */
    suspend fun rankingKept(): ChannelRanking? = orElse("ranking", null) { choosing.withLock { layoutShown().ranking ?: DEFAULT_RANKING } }

    /** How the profile in use last ranked its channels. */
    suspend fun ranking(): ChannelRanking = orElse("ranking", DEFAULT_RANKING) {
        layoutShown().ranking ?: DEFAULT_RANKING
    }

    private val choosing = Mutex()

    /**
     * Keeps [ranking] for the profile in use, in the list of the source [from] that shows, null when there is one list of them all; whatever becomes of the screen. The last one asked for wins:
     * each waits for the one before.
     */
    fun chooseRanking(ranking: ChannelRanking, from: String? = null): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        choosing.withLock {
            withContext(ioDispatcher) {
                orElse("ranking", Unit) { changeLayoutShown(from, { setRanking(ranking) }, { setRanking(ranking) }) }
            }
        }
    }

    /** The groups as the profile in use looks at them, and what tells the country and the theme of their channels. */
    val groups: GroupsSource = GroupsSource(
        mode = { orElse("mode of the groups", GroupMode.COUNTRY) { layoutShown().groupMode ?: GroupMode.COUNTRY } },
        chooseMode = { mode, from ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                choosing.withLock { withContext(ioDispatcher) { orElse("mode of the groups", Unit) { changeLayoutShown(from, { setGroupMode(mode) }, { setGroupMode(mode) }) } } }
            }
        },
        origins = { orElse("origins of the groups", emptyMap()) { effectiveLists.await().origins(profileId()) } },
        corrections = { group -> orElse("corrections of a group", null) { overlayEditor.await().household.group(group) } },
    )

    private val organizing = Mutex()

    /** The last one can take back what it deleted. */
    private val writers = GestureWriters(isListPerSource)

    /** Changes the list of the profile in use. */
    val organizer: ListOrganizer = ListOrganizer(
        GestureWriter.ACTIONS + MenuAction.CHOOSE_ENGINE,
        hidden = retried("hidden items", onFailure = emptyList()) { effectiveLists.await().followHidden(profileId(), adults.value) },
        corrections = { channel -> orElse("corrections of a channel", null) { overlayEditor.await().household.channel(channel) } },
        pin = PinSource({ pin(profileId()).attempt(it) }, { pin(profileId()).waitLeft() }, ForgottenPin({ wayPast(profileId()) }, { wordsFor(profileId()) }, ::leave)),
        engineOf = { line -> enginesInUse.value.ofLine(line) },
        same = flow { emitAll(sameChannels()) },
        proposals = flow { emitAll(sameProposals()) },
    ) { gesture ->
        val asked = gesture.asked
        if (asked is OrganizeGesture.ChooseEngine) chooseEngine(asked, ((gesture as? FromList)?.gesture ?: gesture).let { it as? Unlocked }?.pass) else scope.async(start = CoroutineStart.UNDISPATCHED) {
            organizing.withLock {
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
    }

    private val categoryArrangements: Opening<CategoryArrangementStore> = Opening(scope) { CategoryArrangementStore(database.await(), ioDispatcher) }

    /** How [profileId] arranged the categories of [kind] of [sourceId]; as the provider has them when it cannot be read. */
    suspend fun categoryArrangement(profileId: String, kind: TitleKind, sourceId: String): CategoryArrangement =
        orElse("categories", CategoryArrangement()) { categoryArrangements.await().read(profileId, kind, sourceId) }

    /** Runs [write] over how [profileId] organises what it is shown, after the gestures before it, and to its end though the screen that asked goes. */
    internal suspend fun arrange(profileId: String, write: suspend ProfileOverlay.() -> GestureEnd): GestureEnd = scope.async(start = CoroutineStart.UNDISPATCHED) {
        organizing.withLock { orElse("change of the categories", GestureEnd.Failed) { overlayEditor.await().profile(profileId).write() } }
    }.await()

    /** The PINs of the profiles, their waits counted in the time the device is on, its sleep included. */
    private val pins: Opening<ProfilePins> = Opening(scope) {
        ProfilePins(database.await(), clock, elapsed = { SystemClock.elapsedRealtime().milliseconds }, ioDispatcher)
    }

    /** How the PIN of profile [profileId] is asked for. */
    fun pin(profileId: String) = PinSource(
        attempt = { pin -> orElse("PIN", null) { pins.await().attempt(profileId, pin) } },
        waitLeft = { orElse("PIN", Duration.ZERO) { pins.await().waitLeft(profileId) } },
        ForgottenPin({ wayPast(profileId) }, { wordsFor(profileId) }, ::leave),
    )

    private suspend fun wayPast(profileId: String): PinWay? = orElse("profiles", null) {
        val all = withContext(ioDispatcher) { profileStore().all() }
        wayPast(profileId, if (nobody.value != null) null else all.first { it.id == profileId() }, all, ::pin)
    }

    private suspend fun wordsFor(profileId: String): PinWords? = orElse("words", null) {
        val asked = householdVault?.pinWords ?: return@orElse PinWords.NoVault
        asked(profileId) { pin, pass -> changingProfiles("PIN by the words") { it.setPin(profileId, pins.await().secretOf(pin), pass) == ProfileChange.DONE }.await() }
    }

    private val leaving = MutableSharedFlow<LeftProfile>(extraBufferCapacity = 1)

    /** Asked for from the window of a forgotten PIN, wherever it is: the profile in use is to be left for another one, its screens first. */
    internal val left: SharedFlow<LeftProfile> = leaving.asSharedFlow()

    private fun leave(id: String, pass: PinPass) {
        leaving.tryEmit(LeftProfile(id, pass))
    }

    /**
     * Gives the profile [profileId] its first PIN, which then counts as given; null when it could not be, one that it has already among others, or
     * when that of another adult's is to be among [passes]. The one in use is known to have it at once: whoever watches next is asked for it, with or without the list of the profiles.
     */
    fun createPin(profileId: String, pin: Pin, passes: List<PinPass> = emptyList()): Deferred<PinPass?> = scope.async {
        orElse("new PIN", null) { pins.await().create(profileId, pin, passes) }?.also { _ ->
            orElse("profile in use", Unit) { withContext(ioDispatcher) { changing.withLock { take(profileStore()) } } }
        }
    }

    /**
     * Gives the profile [id] the PIN [pin], whatever it had; false when it could not be, as without the pass of one of those that give it (`whoGivesPin`) among [passes].
     */
    fun setPin(id: String, pin: Pin, passes: List<PinPass> = emptyList()): Deferred<Boolean> = changingProfiles("PIN to change") { it.setPin(id, pins.await().secretOf(pin), passes) == ProfileChange.DONE }

    /** Takes the PIN of the profile [id] away, with its [pass]; false when it could not be, for a child's and for one with a rating cap among others. */
    fun clearPin(id: String, pass: PinPass? = null): Deferred<Boolean> = changingProfiles("PIN to remove") { it.clearPin(id, pass) == ProfileChange.DONE }

    /** The profiles of the viewers, the oldest first. */
    fun profiles(): Flow<List<ViewerProfile>> = retried("profiles", onFailure = emptyList()) { profileStore().follow() }.flowOn(ioDispatcher)

    /**
     * Profile [id] is the one in use from then on. What was asked for the one before is written first, for it. The screens
     * of the list, which show the former one, are to be left before, and made again after. False when nothing changed: from a
     * child's profile, each of these needs [pass], that of its PIN.
     */
    fun useProfile(id: String, pass: PinPass? = null): Deferred<Boolean> {
        // Even when it fails: whoever asked for it was done with them.
        hideAdults()
        return changingProfiles("profile to use") { choosing.withLock { organizing.withLock { it.use(id, pass) == ProfileChange.DONE } } }
    }

    /** What the parents answer of the sources of a child. */
    val childSources: Opening<ChildSourceAnswers> = Opening(scope) { ChildSourceAnswers(database.await(), clock, { overlayClock.await() }, { authorClock.await() }, ioDispatcher, isListPerSource) }

    /** Adds a profile called [name], a child's when it is given a [childPin]. */
    fun createProfile(name: String, childPin: Pin? = null, pass: PinPass? = null): Deferred<ProfileCreation> = changingProfiles("new profile", ProfileCreation.FAILED, { it.isMade }) {
        if (childPin == null) return@changingProfiles if (it.create(name, pass) != null) ProfileCreation.MADE else ProfileCreation.FAILED
        childSources.await().createChild(name, pins.await().secretOf(childPin), pass).end()
    }

    /**
     * Deletes the profile [id] with all that is its own; false when it could not be, the last one of an adult among others. [passes] are
     * that of the profile in use when it is a child's, and that of this one when it has a PIN. What was asked for it is written first, and
     * nothing after: when it is the one in use, its screens are to be left before.
     */
    fun deleteProfile(id: String, passes: List<PinPass> = emptyList()): Deferred<Boolean> = changingProfiles("profile to delete") { profiles ->
        choosing.withLock {
            organizing.withLock {
                // Before anything else is written for the one in use, whichever it is from then on.
                (profiles.delete(id, *passes.toTypedArray()) == ProfileChange.DONE).also {
                    if (it) {
                        take(profiles)
                        forgetPlace(profileId = id)
                    }
                }
            }
        }
    }

    /** Calls the profile [id] [name]; false when it could not be. */
    fun renameProfile(id: String, name: String, pass: PinPass? = null): Deferred<Boolean> = changingProfiles("name of a profile") { it.rename(id, name, pass) == ProfileChange.DONE }

    /**
     * Profile [id] watches nothing meant for more than [cap] years without its PIN from then on, everything when null; false when nothing changed.
     * One without a PIN is to be given one first. [pass] is that of the profile in use, when it is a child's or has a cap itself. The screens that
     * play are to be made again after.
     */
    fun capRating(id: String, cap: Int?, pass: PinPass? = null): Deferred<Boolean> = changingProfiles("rating cap") { it.setRatingCap(id, cap, pass) == ProfileChange.DONE }

    /** The language of the interface for the profile in use, null for that of the device; the guides that lack it are taken again. */
    fun chooseLanguage(tag: String?): Deferred<SettingEnd> = choosingLanguage { setUiLanguage(it.id, tag) }

    /** The language of the audio for the profile in use, null for that of its interface, then of the device. */
    fun chooseAudio(tag: String?): Deferred<SettingEnd> = choosingLanguage { setTrackLanguages(it.id, tag?.let(::listOf), it.subtitleLanguages) }

    /** The language of the subtitles for the profile in use: none of them when empty, what the device says when null. */
    fun chooseSubtitles(tags: List<String>?): Deferred<SettingEnd> = choosingLanguage { setTrackLanguages(it.id, it.audioLanguages, tags) }

    private fun choosingLanguage(change: ProfileStore.(ViewerProfile) -> Unit): Deferred<SettingEnd> {
        val changed = changingProfiles("language") { profiles ->
            // As in [profileId], which is not always the stored choice.
            val id = profileId()
            profiles.all().firstOrNull { it.id == id }?.also { profiles.change(it) } != null
        }
        return scope.async {
            if (!changed.await()) return@async SettingEnd.FAILED
            // An import may run for long, and the language shows already.
            scope.launch { orElse("guides in the language", Unit) { guideImporter.await().followLanguages() } }
            SettingEnd.DONE
        }
    }

    private val coloring = Mutex()

    /** Draws the screens of the profile in use in [colors]. The last ones asked for win, however fast the remote went through the others. */
    fun chooseColors(colors: ChosenColors): Deferred<SettingEnd> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        // Before any wait: another one may be in use by the time they are stored.
        val profile = orElse("profile to colour", null) { profileId() } ?: return@async SettingEnd.FAILED
        coloring.withLock {
            val changed = changingProfiles("colours") {
                it.setColors(profile, colors.accentCode, colors.backgroundCode)
                true
            }
            if (changed.await()) SettingEnd.DONE else SettingEnd.FAILED
        }
    }

    /** One at a time: what the first reads is not to be shown after what the second does. */
    private val takingSettings = Mutex()

    /** Shows in [inUse] what [read] finds in the database, once it changed it if it is to. */
    private suspend fun <T> takingSetting(inUse: MutableStateFlow<T>, read: suspend () -> T) = takingSettings.withLock { inUse.value = withContext(ioDispatcher) { read() } }

    /** Shows the settings [keys] of this device, which another one just wrote. It asks for no PIN: whoever is in the vault is no child of this device. */
    private suspend fun takeApplied(keys: Set<String>) = orElse("settings from elsewhere", Unit) {
        val settings = DeviceSettingStore(database.await(), clock)
        if (ScreenMarginStore.SETTING_KEY in keys) takingSetting(marginInUse) { ScreenMarginStore(settings).load() }
        if (IdleStopStore.SETTING_KEY in keys) {
            // Somebody is there, though not at the remote: a shorter delay is not to stop what plays for the time before.
            touches.touch()
            takingSetting(idleStopInUse) { IdleStopStore(settings).load() }
        }
        if (StartScreenStore.SETTING_KEY in keys) takingSetting(startInUse) { StartScreenStore(settings).load().also { forgetPlaceUnder(it, settings) } }
        if (RemoteStore.MAPPING_KEY in keys || RemoteStore.DOUBLE_PRESS_KEY in keys) {
            val store = RemoteStore(settings)
            withContext(ioDispatcher) {
                remoting.withLock {
                    remoteInUse.value = store.controls()
                    remoteTroubleToTell.value = store.trouble()
                }
            }
        }
        takeEngines(settings)
    }

    /** Opened by what merges the records of others: an exchange, or a backup where there is no storage. A device with neither follows nothing. */
    private val profileFollowed: Opening<Job> = Opening(scope) { scope.launch { followProfile() } }

    /**
     * Shows what another device makes of the languages, of the colours, of the rating cap and of the lock of the profile in use, as they change: of nothing else of it,
     * and of no other profile. A cap counts at once, for what plays too, as one set here does, and a PIN is asked for from then on; who watches does not change.
     */
    private suspend fun followProfile() = withContext(ioDispatcher) {
        retried("profile from elsewhere", onFailure = null) { profileStore().follow() }.filterNotNull().collect {
            // One that cannot be read is not to end it: the next change is taken with what this one made.
            orElse("profile from elsewhere", Unit) { changing.withLock { takeLooks() } }
        }
    }

    private suspend fun takeLooks() {
        val profiles = profileStore()
        val nobody = profiles.nobody()
        if (nobody != null) return leaveToNobody(nobody)
        val former = inUse.value ?: return
        val now = profiles.current()
        if (now.id != former.id) return leaveToTheFirst(former, profiles)
        val taken = former.copy(
            uiLanguage = now.uiLanguage, audioLanguages = now.audioLanguages, subtitleLanguages = now.subtitleLanguages, accent = now.accent, background = now.background,
            ratingCap = now.ratingCap, isChild = now.isChild, hasPin = now.hasPin,
        )
        if (taken == former) return
        language.read(profiles)
        if (taken.isChild && !former.isChild) hideAdults()
        inUse.value = taken
        colorsInUse.value = ChosenColors.of(taken.accent, taken.background)
        // Neither a colour, a cap nor a lock is to have a guide that waits to be read again asked for once more.
        if (taken.copy(accent = former.accent, background = former.background, ratingCap = former.ratingCap, isChild = former.isChild, hasPin = former.hasPin) == former) return
        scope.launch { orElse("guides in the language", Unit) { guideImporter.await().followLanguages() } }
    }

    /** The profile in use, [former], was an adult's, and was deleted elsewhere: as [deleteProfile] does here, but that its screens go as the next one shows. */
    private suspend fun leaveToTheFirst(former: ViewerProfile, profiles: ProfileStore) {
        choosing.withLock {
            organizing.withLock {
                take(profiles)
                forgetPlace(profileId = former.id)
            }
        }
    }

    /** The profile in use was a child's, and was deleted elsewhere. What was asked for it is written first, and its screens are left at once: nothing plays under the question. */
    private suspend fun leaveToNobody(nobody: NobodyInUse) {
        choosing.withLock {
            organizing.withLock {
                hideAdults()
                nobodyInUse.value = nobody
                inUse.value?.let { former ->
                    who.lost()
                    inUse.value = null
                    forgetPlace(profileId = former.id)
                }
            }
        }
    }

    private val marginInUse = MutableStateFlow(0)

    /** The margin of the screens of this device, in percent: read as the database opens, before any screen that waits for it; none until then. */
    val screenMargin: StateFlow<Int> = marginInUse.asStateFlow()

    fun chooseScreenMargin(percent: Int, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice("screen margin", pass) {
        val store = ScreenMarginStore(DeviceSettingStore(database.await(), clock))
        takingSetting(marginInUse) {
            store.save(percent)
            store.load()
        }
        true
    }

    /** Each key of the remote that reaches the app. */
    val touches = RemoteTouches(elapsed)

    private val idleStopInUse = MutableStateFlow<Int?>(null)

    /**
     * After how many hours of play with nobody at the remote playback stops on this device, null for never: read as the database
     * opens, never until then.
     */
    val idleStop: StateFlow<Int?> = idleStopInUse.asStateFlow()

    fun chooseIdleStop(hours: Int?, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice("idle stop", pass) {
        val store = IdleStopStore(DeviceSettingStore(database.await(), clock))
        takingSetting(idleStopInUse) {
            store.save(hours)
            store.load()
        }
        true
    }

    private val enginesInUse = MutableStateFlow<Map<Channel, EngineChoice>>(emptyMap())

    /** What reads the channels on this device, where something was chosen: read as the database opens, before any channel plays. */
    val engines: StateFlow<Map<Channel, EngineChoice>> = enginesInUse.asStateFlow()

    private val choosingEngine = Mutex()

    /** The channels whose last choice came from another device. */
    private val enginesFromElsewhere = MutableStateFlow<Set<Channel>>(emptySet())

    /** [engines], told again when a choice from elsewhere is made here too: what plays then takes it. */
    val enginesToPlay: Flow<Map<Channel, EngineChoice>> = engines.combine(enginesFromElsewhere) { chosen, _ -> chosen }

    /** Whether what reads [line] was chosen on another device: it leaves what plays as it is. */
    fun isEngineFromElsewhere(line: List<Channel>): Boolean = enginesFromElsewhere.value.let { from -> line.any { it in from } }

    private suspend fun saveEngine(line: List<Channel>, engine: EngineChoice) = choosingEngine.withLock {
        val store = EngineChoiceStore(DeviceSettingStore(database.await(), clock))
        enginesInUse.value = withContext(ioDispatcher) {
            store.save(line, engine)
            store.all()
        }
        // After: the former choice of another device is not to be taken for one made here.
        enginesFromElsewhere.update { it - line.toSet() }
    }

    private suspend fun takeEngines(settings: DeviceSettingStore) = choosingEngine.withLock {
        val former = enginesInUse.value
        val now = withContext(ioDispatcher) { EngineChoiceStore(settings).all() }
        // Before: what plays is not to take them for choices made here.
        enginesFromElsewhere.update { from -> from + (former.keys + now.keys).filter { former[it] != now[it] } }
        enginesInUse.value = now
    }

    /** As any setting of the device, a child's profile asks for its PIN. */
    private fun chooseEngine(gesture: OrganizeGesture.ChooseEngine<Channel>, pass: PinPass?): Deferred<GestureEnd> {
        val saved = settingTheDevice("engine", pass) {
            saveEngine(gesture.channels, gesture.engine)
            true
        }
        return scope.async {
            when (saved.await()) {
                SettingEnd.DONE -> GestureEnd.Done
                SettingEnd.LOCKED -> GestureEnd.Locked
                SettingEnd.FAILED -> GestureEnd.Failed
            }
        }
    }

    /** Has libVLC read a [line] that Media3 could not, as proposed over it: without a PIN, for it changes nothing but that it plays. */
    fun useLibVlc(line: List<Channel>): Job = scope.launch { orElse("engine", Unit) { saveEngine(line, EngineChoice.LIBVLC) } }

    private val choosingStart = MutableStateFlow(false)

    /**
     * The app came back after a long absence and the screens that open are not known yet: no stream is asked for until [startChosen],
     * so that the channel that played before is not asked for again.
     */
    fun holdForStart() {
        choosingStart.value = true
    }

    fun startChosen() {
        choosingStart.value = false
        releaseRefreshes()
    }

    private val offerShown = MutableStateFlow(false)

    /** A message about the update is on the screen and waits for an answer: no stream is asked for until it is gone. */
    fun holdForOffer(isShown: Boolean) {
        offerShown.value = isShown
    }

    private val holdingStream = combine(choosingStart, offerShown, who.isAsked) { start, offer, asked -> start || offer || asked != false }

    private val startInUse = MutableStateFlow(StartScreen.DEFAULT)

    /** What the app opens on, now and each time it changes: read as the database opens, the default until then. */
    val startScreen: StateFlow<StartScreen> = startInUse.asStateFlow()

    fun chooseStartScreen(choice: StartScreen, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice("start screen", pass) {
        val settings = DeviceSettingStore(database.await(), clock)
        takingSetting(startInUse) {
            StartScreenStore(settings).save(choice)
            forgetPlaceUnder(choice, settings)
            StartScreenStore(settings).load()
        }
        true
    }

    /** What was kept goes with the choice: nothing is written for another one, and it would be stale if this one came back. */
    private suspend fun forgetPlaceUnder(choice: StartScreen, settings: DeviceSettingStore) {
        if (choice != StartScreen.WHERE_I_WAS) resuming.withLock { ResumeStore(settings).clear() }
    }

    private val resuming = Mutex()

    /** Where the profile [profileId] was when the app was left, null for nowhere. */
    suspend fun resumePlace(profileId: String): ResumePlace? = orElse("place kept", null) {
        withContext(ioDispatcher) { resuming.withLock { ResumeStore(DeviceSettingStore(database.await(), clock)).load(profileId) } }
    }

    /** Keeps where the viewer is, once "where I was" is what the app opens on and not before. */
    fun keepPlace(place: ResumePlace): Job = scope.launch {
        if (startInUse.value != StartScreen.WHERE_I_WAS) return@launch
        orElse("place to keep", Unit) { withContext(ioDispatcher) { resuming.withLock { ResumeStore(DeviceSettingStore(database.await(), clock)).save(place) } } }
    }

    /** Keeps how far the replay of the place was seen. */
    fun keepPosition(position: Duration): Job = scope.launch {
        if (startInUse.value != StartScreen.WHERE_I_WAS) return@launch
        orElse("position to keep", Unit) { withContext(ioDispatcher) { resuming.withLock { ResumeStore(DeviceSettingStore(database.await(), clock)).savePosition(position) } } }
    }

    /** The profile or the source is gone: what was kept of it goes with it. */
    private fun forgetPlace(profileId: String? = null, sourceId: String? = null): Job = scope.launch {
        orElse("place to forget", Unit) {
            withContext(ioDispatcher) {
                resuming.withLock {
                    val settings = DeviceSettingStore(database.await(), clock)
                    val store = ResumeStore(settings)
                    profileId?.let(store::clearOfProfile)
                    profileId?.let(LastPlaylistStore(settings)::clear)
                    profileId?.let(RecentRemovals(settings)::clear)
                    sourceId?.let(store::clearOfSource)
                    sourceId?.let(RecentRemovals(settings)::clearOfSource)
                }
            }
        }
    }

    private val remoteInUse = MutableStateFlow(RemoteControls())

    /** What the keys of the remote do on this device; the defaults until the database is open. */
    val remote: StateFlow<RemoteControls> = remoteInUse.asStateFlow()

    private val remoting = Mutex()

    /** Makes of the remote in use what [change] makes of it, one change after the other. */
    fun changeRemote(change: (RemoteControls) -> RemoteControls, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice("remote", pass) {
        withContext(ioDispatcher) {
            remoting.withLock {
                val store = RemoteStore(DeviceSettingStore(database.await(), clock))
                // As it is kept: another device may have changed it a moment ago.
                val former = store.controls()
                val changed = change(former)
                store.save(changed, former)
                remoteInUse.value = changed
            }
        }
        true
    }

    private val remoteTroubleToTell = MutableStateFlow<MappingImport?>(null)

    /** What could not be taken back of the buttons kept on this device, until the viewer knows; null for nothing. */
    val remoteTrouble: StateFlow<MappingImport?> = remoteTroubleToTell.asStateFlow()

    fun remoteTroubleTold() {
        remoteTroubleToTell.value = null
        scope.launch { orElse("remote", Unit) { withContext(ioDispatcher) { RemoteStore(DeviceSettingStore(database.await(), clock)).told() } } }
    }

    /** How long the last film chosen took to open. */
    val filmOpenings = FilmOpenings()

    /** The tools of the trial period, which write and read files of the folder of the app. */
    val testTools: TestTools = TestTools.inFolder(
        appContext.packageName, { appContext.getExternalFilesDir(null) }, ioDispatcher, ::settingTheDevice,
        buttons = { remoteInUse.value.mapping },
        importRemote = { mapping, pass -> changeRemote({ it.copy(mapping = mapping) }, pass) },
        // With what the profile in use hides of them.
        channels = { out -> ChannelListExport(database.await(), ioDispatcher, isListPerSource = isListPerSource).write(checkNotNull(inUse.value).id, adults.value, out) },
        crashReports = crashReportsOf(appContext),
        lastOpening = filmOpenings.last,
    )

    private val changing = Mutex()

    /** Changes the profiles, whatever becomes of the screen, then takes what that makes of the one in use; false when it failed. */
    private fun changingProfiles(what: String, change: suspend (ProfileStore) -> Boolean): Deferred<Boolean> = changingProfiles(what, false, { it }, change)

    private fun <T> changingProfiles(what: String, onFailure: T, isDone: (T) -> Boolean, change: suspend (ProfileStore) -> T): Deferred<T> = scope.async {
        withContext(ioDispatcher) {
            orElse(what, onFailure) {
                val store = profileStore()
                // One at a time: what the first reads is not to be shown after what the second does.
                changing.withLock { change(store).also { if (isDone(it)) take(store) } }
            }
        }
    }

    private val movieResumes: Opening<MovieResumeStore> = Opening(scope) { MovieResumeStore(database.await(), clock, ioDispatcher, deviceIdentity.await()) }

    /** Where [profileId] stopped the movie [key] of [sourceId]; null when it did not, or when that cannot be read. */
    suspend fun movieResume(profileId: String, sourceId: String, key: String): MovieResume? = orElse("movie resume", null) { movieResumes.await().read(profileId, sourceId, key) }

    /** When it was last seen to its end, on any device. */
    suspend fun movieSeenAt(profileId: String, sourceId: String, key: String): Long? = orElse("movie resume", null) { movieResumes.await().seenAt(profileId, sourceId, key) }

    /** As [movieResume], then each time that changes. */
    fun movieResumes(profileId: String, sourceId: String, key: String): Flow<MovieResume?> = retried("movie resume", null) { movieResumes.await().follow(profileId, sourceId, key) }

    /** Keeps where [profileId] stopped the movie [key]; nothing is told of a failure, the screen of the movie goes on. */
    suspend fun keepMovieResume(profileId: String, sourceId: String, key: String, positionMs: Long, durationMs: Long?) {
        orElse("movie resume", Unit) { movieResumes.await().write(profileId, sourceId, key, positionMs, durationMs) }
        orElse("name of a movie", Unit) { watchedNames.await().movieWatched(profileId, sourceId, key) }
    }

    /** The movie was seen to its end: it is no longer one of those begun. */
    suspend fun keepMovieSeen(profileId: String, sourceId: String, key: String) {
        orElse("movie resume", Unit) { movieResumes.await().writeSeen(profileId, sourceId, key) }
        orElse("name of a movie", Unit) { watchedNames.await().movieWatched(profileId, sourceId, key) }
        forgetOpening(movieKept(sourceId, key))
    }

    /**
     * What opens the films played, for one that is resumed to ask its provider for less. Cleared of a film once it is seen or taken out of
     * those begun, whichever profile does it: the next one to open it asks for everything.
     */
    val keptOpenings = KeptOpenings(File(appContext.cacheDir, OPENING_FOLDER), scope, ioDispatcher)

    fun movieKept(sourceId: String, key: String) = KeptName(sourceId, "movie $key")

    fun episodeKept(sourceId: String, seriesKey: String, key: String) = KeptName(sourceId, "series $seriesKey", key)

    private suspend fun forgetOpening(of: KeptName) = withContext(ioDispatcher) { of.part?.let { keptOpenings.forget(of) } ?: keptOpenings.forget(of.source, of.title) }

    /** Takes the movie out of those [profileId] began, which forgets where it stopped; returns what puts it back, null when nothing could be written. */
    suspend fun leaveBegunMovie(profileId: String, sourceId: String, key: String): TakeBack? = orElse("movie resume", null) {
        val store = movieResumes.await()
        val taken = store.take(profileId, sourceId, key)
        forgetOpening(movieKept(sourceId, key))
        takeBack("movie resume") { taken?.let { store.putBack(profileId, sourceId, key, it) } }
    }

    private fun takeBack(what: String, putBack: suspend () -> Unit): TakeBack = { orElse(what, false) { putBack().let { true } } }

    /** The movies of [sourceId] that [profileId] began, the last one first, then each time that changes. */
    fun begunMovies(profileId: String, sourceId: String): Flow<List<BegunMovie>> = retried("movie resume", emptyList()) { movieResumes.await().begun(profileId, sourceId) }

    private val titleLists: Opening<TitleListStore> = Opening(scope) { TitleListStore(database.await(), ioDispatcher) }

    /** The movies of [sourceId] that [profileId] made favourites or put in its lists, then each time these or the catalogue change. */
    internal fun keptMovies(profileId: String, sourceId: String): Flow<TitleLists<MovieEntry>> =
        retried("lists of movies", noTitles()) { titleLists.await().movies(profileId, sourceId) }

    /** The same for the series. */
    internal fun keptSeries(profileId: String, sourceId: String): Flow<TitleLists<SeriesEntry>> =
        retried("lists of series", noTitles()) { titleLists.await().series(profileId, sourceId) }

    private fun <T> noTitles() = TitleLists<T>(KeptTitles(emptyList(), isAway = false), emptyList())

    /** The poster of the movie [key] of [sourceId], its address decrypted now: to be asked for a movie that shows. */
    suspend fun poster(sourceId: String, key: String): Logo? = orElse("poster", null) { Logo.of(movies.await().poster(sourceId, key)) }

    private val episodeResumes: Opening<EpisodeResumeStore> = Opening(scope) { EpisodeResumeStore(database.await(), clock, ioDispatcher, deviceIdentity.await()) }

    /** As [movieResume], for an episode of [seriesKey]. */
    suspend fun episodeResume(profileId: String, sourceId: String, seriesKey: String, key: String): MovieResume? =
        orElse("episode resume", null) { episodeResumes.await().read(profileId, sourceId, seriesKey, key) }

    /** Where [profileId] stopped the episodes of [seriesKey], by their keys, then each time that changes. */
    fun episodeResumes(profileId: String, sourceId: String, seriesKey: String): Flow<Map<String, MovieResume>> =
        retried("episode resume", emptyMap()) { episodeResumes.await().ofSeries(profileId, sourceId, seriesKey) }

    /** The key of the episode of [seriesKey] that [profileId] watched last, null when it watched none. */
    suspend fun lastEpisode(profileId: String, sourceId: String, seriesKey: String): String? =
        orElse("episode resume", null) { episodeResumes.await().last(profileId, sourceId, seriesKey) }

    /** As [movieSeenAt], for an episode. */
    suspend fun episodeSeenAt(profileId: String, sourceId: String, seriesKey: String, key: String): Long? =
        orElse("episode resume", null) { episodeResumes.await().seenAt(profileId, sourceId, seriesKey, key) }

    /** As [keepMovieResume], for an episode. */
    suspend fun keepEpisodeResume(profileId: String, sourceId: String, seriesKey: String, key: String, positionMs: Long, durationMs: Long?) {
        orElse("episode resume", Unit) { episodeResumes.await().write(profileId, sourceId, seriesKey, key, positionMs, durationMs) }
        orElse("name of an episode", Unit) { watchedNames.await().episodeWatched(profileId, sourceId, seriesKey, key) }
    }

    /** The episode was seen to its end. */
    suspend fun keepEpisodeSeen(profileId: String, sourceId: String, seriesKey: String, key: String) {
        orElse("episode resume", Unit) { episodeResumes.await().writeSeen(profileId, sourceId, seriesKey, key) }
        orElse("name of an episode", Unit) { watchedNames.await().episodeWatched(profileId, sourceId, seriesKey, key) }
        forgetOpening(episodeKept(sourceId, seriesKey, key))
    }

    /** The keys of the episodes of [seriesKey] that [profileId] saw to their end, then each time that changes. */
    fun episodesSeen(profileId: String, sourceId: String, seriesKey: String): Flow<Set<String>> =
        retried("episode resume", emptySet()) { episodeResumes.await().seenOf(profileId, sourceId, seriesKey) }

    /** The series of [sourceId] that [profileId] began, as [begunMovies]. */
    fun begunSeries(profileId: String, sourceId: String): Flow<List<BegunSeries>> = retried("episode resume", emptyList()) { episodeResumes.await().begun(profileId, sourceId) }

    /** How the profile [profileId] has the titles of [kind] sorted, where they can be by what [sortable] tells. */
    internal fun titleSorting(profileId: String, kind: TitleKind, sortable: suspend () -> Flow<Set<TitleOrder>>): TitleSorting {
        suspend fun sorts() = TitleSortStore(DeviceSettingStore(database.await(), clock))
        return TitleSorting(
            shown = retried("title sort", onFailure = ShownSort.of(null, emptySet())) { combine(sorts().follow(profileId, kind), sortable(), ShownSort::of).distinctUntilChanged() }.flowOn(ioDispatcher),
            choose = { sort -> orElse("title sort", false) { withContext(ioDispatcher) { sorts().save(profileId, kind, sort) }.let { true } } },
        )
    }

    /** As [leaveBegunMovie], for a series: what was seen of its episodes stays, and where they stopped. */
    suspend fun leaveBegunSeries(profileId: String, sourceId: String, key: String): TakeBack? = orElse("episode resume", null) {
        val store = episodeResumes.await()
        val taken = store.take(profileId, sourceId, key)
        withContext(ioDispatcher) { keptOpenings.forget(sourceId, "series $key") }
        takeBack("episode resume") { taken?.let { store.putBack(profileId, sourceId, key, it) } }
    }

    /** The poster of the series [key], as [poster]. */
    suspend fun seriesPoster(sourceId: String, key: String): Logo? = orElse("poster", null) { Logo.of(series.await().poster(sourceId, key)) }

    /** The image of the episode [key] of [seriesKey], as [poster]. */
    suspend fun episodeImage(sourceId: String, seriesKey: String, key: String): Logo? = orElse("poster", null) { Logo.of(series.await().episodeImage(sourceId, seriesKey, key)) }

    /** What is told of the series [key], null for nothing. */
    suspend fun seriesSummary(sourceId: String, key: String): String? = orElse("series", null) { series.await().summary(sourceId, key) }

    private val seriesEpisodes: Opening<SeriesEpisodes> = Opening(scope) { SeriesEpisodes(series.await(), clock) { logFailure("episodes", it) } }

    /**
     * The episodes of [seriesKey] as they are kept, then as [ask] reads them from the provider if they are due: beside neither what plays nor
     * the catalogue being read, as [MovieCatalogues.aside] does. [isAskedAgain] as in [SeriesEpisodes.of].
     */
    internal fun episodes(sourceId: String, seriesKey: String, isAskedAgain: Boolean, ask: suspend (isInsisted: Boolean) -> ReadEpisodes): Flow<SeriesEpisodes.Known> =
        priority.toldHeldBack { onStillOpen -> flow { emitAll(seriesEpisodes.await().of(sourceId, seriesKey, isAskedAgain) { isInsisted -> seriesCatalogues.aside(onStillOpen) { ask(isInsisted) } }) } }
            .catch { logFailure("episodes", it); emit(SeriesEpisodes.Known(null, isReading = false, hasFailed = true)) }

    private val posterLoaders = Logos(appContext, net, ioDispatcher, File(appContext.cacheDir, POSTER_FOLDER), ::posterBudget, posterGate(priority))

    /** The posters of the movies, as [logos]. */
    suspend fun posters(): LogoLoader = posterLoaders.at(renderLevel())

    /** The memory of the posters goes to what is to play, a movie or a channel. They come again from the disk. */
    fun clearPosters() = posterLoaders.clearMemory()

    /** Reads the catalogues of [movies] from their providers. */
    internal val movieCatalogues: MovieCatalogues by lazy { MovieCatalogues(scope, { movies.await().held(it) }, priority, inFront, clock, { logFailure("movies", it) }, readingCatalogue) }

    /** The same for [series]. */
    internal val seriesCatalogues: MovieCatalogues by lazy { MovieCatalogues(scope, { series.await().held(it) }, priority, inFront, clock, { logFailure("series", it) }, readingCatalogue) }

    /** Held while a catalogue is read, of the movies or of the series: a provider sends one at a time. */
    private val readingCatalogue = Mutex()

    /** What the provider of [sourceId] tells of its movie [key], through [playbacks], for the page of it that is open: null when it tells nothing. */
    internal suspend fun movieDetails(playbacks: SourcePlaybacks, sourceId: String, key: String): MovieDetails? = playbacks.movieDetails(sourceId, key, ::askedAside)

    /** The same for a movie the remote only rests on, as seldom as [BrowsedMovieDetails] wants it. */
    internal suspend fun browsedMovieDetails(playbacks: SourcePlaybacks, sourceId: String, key: String): MovieDetails? = playbacks.browsedMovieDetails(browsedMovies, sourceId, key, ::askedAside)

    private val browsedMovies = BrowsedMovieDetails()

    private suspend fun askedAside(ask: suspend () -> MovieDetails): MovieDetails =
        try {
            movieCatalogues.aside(ask = ask)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logFailure("movie details", e)
            throw e
        }

    /** What [read] finds in the movies or the series that are there, as [what] names them, off the main thread, [onFailure] standing for what cannot be read. */
    internal suspend fun <T> readingTitles(what: String, onFailure: T, read: suspend () -> T): T = orElse(what, onFailure) { withContext(ioDispatcher) { read() } }

    private val history: Opening<WatchHistoryStore> = Opening(scope) { WatchHistoryStore(database.await(), clock, ioDispatcher) }

    private val remembering = Mutex()

    /**
     * Adds [time] to what the profile [profileId] watched of [channel], whatever becomes of the screen: one after the other, the
     * last one stays so. A screen that is left tells its last time late: another profile may be in use by then.
     */
    fun watched(profileId: String, channel: Channel, time: Duration): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        remembering.withLock { orElse("history", Unit) { history.await().add(profileId, channel, time) } }
    }

    /** Forgets the channels the profile [profileId] watched, whatever becomes of the screen. They are the profile's own: no PIN is asked. */
    fun clearWatched(profileId: String): Deferred<SettingEnd> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        remembering.withLock { orElse("history", SettingEnd.FAILED) { history.await().clear(profileId); lastPlaylists { it.clear(profileId) }; recentRemovals { it.clear(profileId) }; SettingEnd.DONE } }
    }

    private suspend fun <T> recentRemovals(step: suspend (RecentRemovals) -> T): T =
        withContext(ioDispatcher) { step(RecentRemovals(DeviceSettingStore(database.await(), clock))) }

    /** The channels the profile [profileId] took out of those it watched last, which [latestWatched] still has. */
    fun removedFromRecent(profileId: String): Flow<Set<Channel>> =
        retried("channels taken out of the recent ones", onFailure = emptySet()) { recentRemovals { it.follow(profileId) } }.flowOn(ioDispatcher)

    /** The profile [profileId] starts to watch [channel]: taken out of those watched last before, it is one of them again, with the qualities of its line. */
    fun watchedAgain(profileId: String, channel: Channel): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        remembering.withLock {
            orElse("recent channel", Unit) {
                recentRemovals { removals ->
                    val removed = removals.of(profileId)
                    if (removed.isEmpty()) return@recentRemovals
                    val line = effectiveLists.await().variantsOf(profileId, channel) + channel
                    if (line.any { it in removed }) removals.remove(profileId, line)
                }
            }
        }
    }

    private suspend fun <T> lastPlaylists(step: (LastPlaylistStore) -> T): T =
        withContext(ioDispatcher) { step(LastPlaylistStore(DeviceSettingStore(database.await(), clock))) }

    /** The playlist the profile [profileId] watched last, null for none. */
    fun lastPlaylist(profileId: String): Flow<String?> = retried("last playlist", onFailure = null) { lastPlaylists { it.follow(profileId) } }.flowOn(ioDispatcher)

    /** The profile [profileId] watches [playlist]. */
    fun playlistWatched(profileId: String, playlist: String): Job = scope.launch {
        remembering.withLock { orElse("last playlist", Unit) { lastPlaylists { it.save(profileId, playlist) } } }
    }

    /** The channels the profile [profileId] watched, the last one first. */
    fun latestWatched(profileId: String): Flow<List<Channel>> = retried("history", onFailure = emptyList()) { history.await().latest(profileId) }

    private val reminderStore: Opening<ReminderStore> = Opening(scope) { ReminderStore(database.await(), clock, buildTime, ioDispatcher, earliest = earliest(), isListPerSource = isListPerSource) }

    /** The time of the device, or an earlier one when the storage of the vault gives it: what is lost if it is taken for over is not to be on a clock that is ahead. */
    internal suspend fun earliest(): () -> Instant = if (heldVault == null) clock::now else authorClock.await()::earliest

    /** The reminders of the profile [profileId], whichever is in use by the time one is written. */
    fun reminders(profileId: String) = ReminderSource(
        all = { language -> retried("reminders", emptyList()) { reminderStore.await().follow(profileId, language) } },
        set = { channel, programme -> changingReminders { it.add(profileId, channel, programme) } },
        remove = { gone ->
            changingReminders { store ->
                gone.forEach { store.remove(profileId, it.id) }
                ReminderEnd.DONE
            }
        },
        due = { language -> retried("reminders", emptyList()) { reminderStore.await().due(profileId, language) } },
        restore = { gone -> changingReminders { it.restore(profileId, gone) } },
    )

    private val remindersLock = Mutex()

    /** Started at once, in the order asked for, whatever becomes of the screen. */
    private fun changingReminders(change: suspend (ReminderStore) -> ReminderEnd): Deferred<ReminderEnd> =
        scope.async(start = CoroutineStart.UNDISPATCHED) { remindersLock.withLock { orElse("change of a reminder", ReminderEnd.FAILED) { change(reminderStore.await()) } } }

    /** The address of the logo of [channel], which may hold credentials; null when it cannot be read. */
    suspend fun logoUrl(channel: Channel): String? = orElse("logo", null) { effectiveLists.await().logoUrl(channel) }

    private val channelGuide: Opening<ChannelGuide> = Opening(scope) {
        ChannelGuide(database.await(), clock, ioDispatcher)
    }

    /** What the providers say is on, asked through [playbacks], for the channels no guide covers. To be kept as long as they are. One of a source that [mayAsk] denies waits. */
    fun shortGuides(playbacks: SourcePlaybacks, mayAsk: (sourceId: String) -> Boolean = { true }) = ShortGuides(scope, clock) { channel ->
        if (!mayAsk(channel.sourceId)) return@ShortGuides null
        // Logged, and thrown on: a provider that fails is left alone for a while.
        try {
            // Again as it leaves: it may wait for its turn, and the profile become a child's meanwhile.
            askedOnlyIf({ mayAsk(channel.sourceId) }) { playbacks.shortGuide(channel) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: NetException.Withheld) {
            null
        } catch (e: Exception) {
            logFailure("short guide", e)
            throw e
        }
    }

    /** What [channel] shows, completed by [short]. A guide that cannot be read shows nothing, until it is tried again. */
    fun onAir(short: ShortGuides, channel: Channel, language: String): Flow<OnAir> =
        retried("guide", OnAir.NOTHING) { channelGuide.await().let { guide -> short.onAir(channel, followingGuide(channel) { guide.onAir(it.sourceId, it.key, language) }) } }

    /** The programmes of [channel] over the last hours and the next ones, in the same way. */
    fun programmes(short: ShortGuides, channel: Channel, language: String): Flow<List<ListedProgramme>> = retried("programmes", emptyList()) {
        val guide = channelGuide.await()
        short.around(channel, followingGuide(channel) { guide.onAir(it.sourceId, it.key, language) }, followingGuide(channel) { guide.around(it.sourceId, it.key, language) })
    }

    /**
     * What the line of [channel], any of its qualities, shows, or showed from [start] on, for a rating cap: the highest age of
     * its guides. One that cannot be read is above any, until it is tried again.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun rated(channel: Channel, start: Instant?): Flow<RatedProgramme> = retried("rating", RatedProgramme(start = null, age = null, isOnAdultChannel = true)) {
        val profile = profileId()
        val guide = channelGuide.await()
        ratingGuides.map { it[channel] ?: setOf(channel) }.distinctUntilChanged().flatMapLatest { guides ->
            combine(guides.map { guide.ratedLine(profile, channel, guideFrom = it, start) }) { read ->
                read.maxWith(compareBy({ it.age ?: -1 }, { it.start != null })).copy(isAwaited = read.any { it.isAwaited })
            }
        }.onEach { if (it.isAwaited) hastenGuides() }
    }

    /** A channel waits for its first guide to be known below a rating cap, and not for long: one that is late is asked for now, put off or not. */
    private fun hastenGuides() = scope.launch { orElse("guides awaited", Unit) { guideRefreshes.await().catchUp() } }

    private val windows: Opening<GuideWindows> = Opening(scope) { GuideWindows(database.await(), clock, ioDispatcher) }

    /** What each of [shown] holds of the guide. One that cannot be read is tried again. */
    fun guideWindows(shown: Flow<GuideWindow>, language: String): Flow<GuideRows> =
        retried<GuideRows?>("guide window", onFailure = null) { windows.await().follow(shown, language, guideStandIns) }.filterNotNull()

    /** All that its guide says of the programme [channel] shows from [start] on. */
    suspend fun programme(channel: Channel, start: Instant, language: String): ShownProgramme? =
        orElse("programme", null) { guideOf(channel).let { channelGuide.await().programme(it.sourceId, it.key, start, language) } }

    private val guideSearch: Opening<GuideSearch> = Opening(scope) { GuideSearch(database.await(), clock, ioDispatcher) }

    /** What [query] finds in the guide for the profile in use, at most [count] programmes to come and [count] to see again. */
    suspend fun foundProgrammes(query: SearchQuery, language: String, count: Int): FoundProgrammes =
        orElse("search", FoundProgrammes.NONE) { guideSearch.await().programmes(profileId(), query, language, count, adults.value) }

    private val searchHistories = SearchHistories(scope, ioDispatcher, { SearchHistoryStore(DeviceSettingStore(database.await(), clock)) }) { logFailure("search history", it) }

    /** The last searches of [profileId], on this device alone: those done with its adult channels are there while it is shown them. To be made again with the screens. */
    fun searchHistory(profileId: String): SearchHistory = searchHistories.of(profileId, showsAdults = adults.value != null)

    /** The names of the sources, by their identifiers. */
    val sourceNames: Flow<Map<String, String>> =
        retried("names of the sources", onFailure = emptyMap()) { sources.await().observe().map { all -> all.associate { it.id to it.name } }.distinctUntilChanged() }

    /** Follows [read], [onFailure] standing for what it cannot give, until it is tried again. */
    private fun <T> retried(what: String, onFailure: T, read: suspend () -> Flow<T>): Flow<T> = flow { emitAll(read()) }.retryWhen { e, _ ->
        logFailure(what, e)
        emit(onFailure)
        delay(READ_RETRY)
        true
    }

    private suspend fun <T> orElse(what: String, onFailure: T, step: suspend () -> T): T = try {
        step()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logFailure(what, e)
        onFailure
    }

    private fun logFailure(what: String, e: Throwable) {
        Log.w(LOG_TAG, "$what not available: ${e.logged()}")
        journal.add("graph", "$what not available: ${e.logged()}")
    }

    private fun logStopped(what: String, why: String) {
        Log.w(LOG_TAG, "$what stopped: $why")
        journal.add("graph", "$what stopped: $why")
    }

    /** The guides the sources announce, added by [sourceFlow] for a new source. It does not wait for [guideImporter], slow to purge. */
    val announcedGuides: Opening<AnnouncedGuides> = Opening(scope) {
        AnnouncedGuides(
            sources.await(), channels.await(), guides.await(),
            // Accepted by the viewer.
            importGuide = { id -> guideImporter.await().import(id) { ask -> setAside(setOf(id), ask) } },
            importDue = { refreshGuide(it) },
        )
    }

    /** Imports the guides. Opening it deletes what a killed process left of one. */
    val guideImporter: Opening<GuideImporter> = Opening(scope) {
        GuideImporter(
            guides.await(),
            GuideContentStore(database.await(), behind),
            guideMatches.await(),
            ProfileStore(database.await(), clock),
            XmltvReader(net, listFolder, behind),
            clock,
            behind,
            deviceLanguages = ::deviceLanguages,
            // The folder: the file itself is not always there to be measured.
            freeSpace = { appContext.getDatabasePath(databaseName).parentFile?.usableSpace ?: 0L },
            appVersion = versionName(),
        ).also { it.purgeOrphans() }
    }

    /** What names this device: the clock of its records and its vault are to share this very one, as the vault may change it. */
    private val deviceIdentity: Opening<DeviceIdentity> = Opening(scope) { DeviceIdStore(DeviceSettingStore(database.await(), clock), ioDispatcher).loadOrCreate() }

    /** Null as long as it is not offered: nothing of it is then made. */
    private val heldVault = if (offersVault) {
        deviceVault(scope, appContext, { database.await() }, { vault.await() }, { deviceIdentity.await() }, ::isVaultOpenTo, ::pinToEnterVault, clock, ioDispatcher, vaultOf, StorageClient(okHttp, networkChanges(appContext), SinceBoot), inFront,
            receiver = { profileFollowed.await(); recordReceiver(database.await(), vault.await(), sources.await(), guideMatches.await(), overlayClock.await(), authorClock.await(), clock, ioDispatcher, isListPerSource) },
            guard = { authorClock.await() }, behind, priority.viewing, onBackupFailed = { logFailure("backup", it) }, onBackupStopped = { why -> logStopped("backup", why) },
            journalOf = { household, deviceName -> changeJournal(database.await(), household, vault.await(), overlayClock.await(), authorClock.await(), clock, deviceName, behind) },
        ) { household, client, journal ->
            householdExchange(
                household, ::exchangeParts, client, inFront, priority.viewing, clock, behind, journal, versionName(), isListPerSource,
                onFailed = { logFailure("exchange", it) },
            )
        }
    } else {
        null
    }

    /** The vault of the household, for the settings to open; null as long as it is not offered. Its screen reads it as it opens. */
    internal val householdVault: VaultAccess? = heldVault?.access

    internal suspend fun exchangeParts(): ExchangeParts = ExchangeParts(
        // First of all: what an exchange changes is told by what there was before it.
        database.await().also { heldVault?.received?.deposits()?.takeStock() }, vault.await(), sources.await(), guideMatches.await(), guides.await(), overlayClock.await(), authorClock.await(), deviceSettings.await(),
        sources = heldVault?.received?.let { received ->
            {
                SourceWork(
                    importer.await(), classifier.await(), received.attachments, unlessPlaying = { priority.unlessPlaying(refresh = it) }, priority.plays,
                    onArrived = { sourceFlow.arrived(it) }, onMoved = { sourceFlow.reopened(it) }, onGone = { sourceManager.gone(it) }, onChanged = { sourceFlow.savedChanged() },
                )
            }
        },
        heard = heard,
        names = watchedNames::await,
    )

    /** What the other devices of the household may be playing. */
    internal val heard = HeardElsewhere(clock)

    /** Waits a moment for what they did last, before something that they may have gone on with is opened; null as long as nothing of theirs comes here. */
    internal val untilHeard: (suspend () -> Unit)? = heldVault?.exchange?.let { exchange -> { orElse("news of the household", Unit) { exchange.awaitNews(atMost = HEARD_WITHIN) } } }

    private val isFollowed = AtomicBoolean()

    /**
     * The first screen of the process is there, and the start is over: what the viewer did not wait for goes on from here. From then on the vault is exchanged with
     * its storage while the app is in front, if it is offered and has one, and so is a backup of it kept.
     */
    fun firstScreenShown() {
        if (!hasShown) {
            hasShown = true
            scope.launch { matchLeft() }
        }
        val held = heldVault ?: return
        if (isFollowed.getAndSet(true)) return
        scope.launch { held.exchange.follow() }
        scope.launch { held.backup.follow() }
    }

    /** What tells whether the time of the device is right: the only one of the database, as whatever writes for the other devices is to be told the same. */
    private val authorClock = Opening(scope) { clockGuard(database.await(), clock, ioDispatcher) }

    /**
     * The clock of the records of this device: the only one of the database, as it alone knows the last value issued.
     * It refuses to issue any while the device reads a time before [buildTime].
     */
    private val overlayClock: Opening<HybridLogicalClock> = Opening(scope) {
        val settings = DeviceSettingStore(database.await(), clock)
        HybridLogicalClock(deviceIdentity.await(), clock, buildTime, DeviceSettingHlcStore(settings, ioDispatcher))
    }

    /** The user's changes over the lists of the sources. No screen writes there yet. */
    val overlay: Opening<OverlayStore> = Opening(scope) {
        OverlayStore(database.await(), vault.await(), overlayClock.await(), ioDispatcher)
    }

    /** The sets of the overlay, favourites and hidden elements, on the same clock. No screen writes there yet. */
    val overlaySets: Opening<OverlaySetStore> = Opening(scope) {
        OverlaySetStore(database.await(), overlayClock.await(), ioDispatcher)
    }

    /** The user's gestures over the lists: what the screens call, on the same clock. */
    val overlayEditor: Opening<OverlayEditor> = Opening(scope) {
        OverlayEditor(database.await(), vault.await(), overlayClock.await(), ioDispatcher)
    }

    /** What names what the profiles watch for the devices without its catalogue: the only one there is. */
    internal val watchedNames: Opening<WatchedNames> = Opening(scope) {
        // All the names of a source are looked at after its catalogue is read, which nobody waits for.
        WatchedNames(database.await(), overlayEditor.await(), DeviceSettingStore(database.await(), clock), behind)
    }

    /**
     * Tells the other devices the settings of this one, and applies here what they write of them. The exchange with the storage of the vault opens it, and nothing
     * else does: without a place there nothing is told. Opening it follows from then on what they make of the profile in use ([profileFollowed]).
     */
    val deviceSettings: Opening<DeviceSettingExchange> = Opening(scope) {
        val forms = DeviceSettingForm.OF_A_TV.filter { it.key != UpdateChannelStore.SETTING_KEY || updates != null }
        settingExchange(
            database.await(), deviceIdentity.await(), overlayClock.await(), authorClock.await(), DeviceCard(Build.MODEL, versionName(), forms), ioDispatcher,
            // Even when who asked for it stops there.
            onApplied = { keys -> scope.launch { takeApplied(keys) }.join() },
        ).also { profileFollowed.await() }
    }

    /** The channels as each profile organises them: the only one of the database, as it makes one list at a time. */
    val effectiveLists: Opening<EffectiveListStore> = Opening(scope) {
        EffectiveListStore(database.await(), vault.await(), ioDispatcher, isListPerSource = isListPerSource)
    }

    private val shownSources: Opening<ShownSourceStore> = Opening(scope) { ShownSourceStore(database.await(), clock, ioDispatcher, isListPerSource) }

    /** The source whose list the profile in use is shown, and those it may choose, then each time they change; null as long as there is one list of them all. */
    fun shownSource(): Flow<ShownSource?> =
        if (isListPerSource) ofTheViewer<ShownSource?>("source shown", onFailure = null) { id, _ -> shownSources.await().follow(id) }.flowOn(ioDispatcher) else flowOf(null)

    /** Has the profile in use shown the list of [sourceId]; it fails for one that it may not be shown. */
    fun chooseSource(sourceId: String): Deferred<SettingEnd> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        // After what was asked of the list that shows, in either way.
        choosing.withLock {
            organizing.withLock { orElse("source to show", SettingEnd.FAILED) { if (shownSources.await().choose(profileId(), sourceId)) SettingEnd.DONE else SettingEnd.FAILED } }
        }
    }

    /** What they keep in memory only not to read it again goes. Nothing is opened for it. */
    fun clearLists() {
        if (effectiveLists.isOpen) scope.launch { effectiveLists.await().giveMemoryBack() }
    }

    /** The channels of several sources that stand for one another. */
    private val variantStore: Opening<VariantStore> = Opening(scope) { VariantStore(database.await(), effectiveLists.await(), ioDispatcher) }

    /** Those the household accepted, now and each time they change. */
    fun variants(): Flow<List<ChannelVariant>> = retried("variants", emptyList()) { variantStore.await().follow() }

    /** What someone said the sources have in common; null with a single one. */
    private fun sameChannels(): Flow<SameChannels?> = combine(variants(), sourceNames) { variants, names -> if (names.size < 2) null else SameChannels(variants, names) }

    /** What they may have in common, as the profile in use may be told: looked for as long as it is collected, in what the device holds. */
    private fun sameProposals(): Flow<List<VariantProposal>> =
        ofTheViewer("channels of several sources", emptyList()) { id, pass -> variantStore.await().followProposals(id, pass) }

    /** The server of [channel] and whether it is to be left alone now; null for a channel that is gone. No server is asked anything for it. */
    suspend fun streamServer(playbacks: SourcePlaybacks, channel: Channel): StreamServer? = orElse("server of a channel", null) {
        val server = playbacks.serverOf(channel)
        StreamServer(server?.host, isResting = aside.isRefreshing(channel.sourceId) || (server != null && pacer.resting(server.host, server.port)))
    }

    /** When each channel was last tried in place of another one: held for as long as the app is there, by the live screens alone. */
    val triedChannels: MutableMap<Channel, ComparableTimeMark> = HashMap()

    /**
     * Keeps [effectiveLists] as what they are made from. Opening it makes those that are due, then each as soon as it no longer
     * holds. It does not give way to what plays: it asks nothing of the providers, and the viewer waits for what it makes.
     */
    private val listUpkeep: Opening<EffectiveListUpkeep> = Opening(scope) {
        EffectiveListUpkeep(database.await(), effectiveLists.await(), ioDispatcher)
            .also { scope.launch { it.asked().collect { _ -> androidEndOf { it.computeDue() } } } }
            // The light level plays other qualities of a channel first: its lines may stand for another one.
            .also { scope.launch { renderLevelInUse.collect { level -> orElse("order of the qualities", Unit) { effectiveLists.await().usePlayOrder(level) } } } }
    }

    /** The sources as the screens add and open them; its imports outlive the activity. */
    val sourceFlow: SourceFlow = SourceFlow(
        scope,
        failureOf = { dataFailure(it, database.isOpen) { appContext.dataDir.usableSpace } },
        setAside = { database.reopen { DriverFactory(appContext, databaseName).setAside() } },
        addGuides = { announcedGuides.await().addDue(it) },
        journal = journal,
        onChanged = { seriesEpisodes.await().forget(it) },
        closed = ::awaitClosed,
        main = Dispatchers.Main.immediate,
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
            // Not opened by [start] when the data was not: it is by now.
            refreshes.start()
            guideRefreshes.start()
            classifier.start()
            listUpkeep.start()
        }
    }

    /** The sources and the guides, for the screen that manages them. */
    val sourceManager: SourceAccounts = SourceAccounts(
        scope, sourceFlow,
        retried = { read -> retried("sources", onFailure = null, read) },
        write = { pass, change -> settingTheDevice("sources", pass, change) },
        onDeleted = { id ->
            forgetPlace(sourceId = id)
            scope.launch { keptOpenings.forget(id) }
        },
        onRefresh = { id ->
            sourceFlow.forgetMovieDetails(id)
            movies.await().expire(id)
            series.await().expire(id)
            seriesEpisodes.await().forget(id)
        },
        refreshed = ::setAside,
    ) {
        AccountParts(
            sources.await(), channels.await(), importer.await(), guides.await(), guideImporter.await(), announcedGuides.await(),
            memoryOnly = vault.await().storage == VaultStorage.MEMORY_ONLY, clock = clock,
        )
    }

    /** What the household has twice; null as long as the vault is not offered. */
    internal val householdTwins: HouseholdTwins? = heldVault?.let { held ->
        DeviceTwins(scope, TwinsHere(), { inUse.value }, clock, ioDispatcher, synced = held::awaitUpToDate) {
            TwinParts(database.await(), vault.await(), sources.await(), guideMatches.await(), overlayClock.await(), authorClock.await())
        }
    }

    /** The line of the sources that leads there. */
    internal val twins: SourcesEntry? = householdTwins?.let(::twinsEntry)

    /** What is to be said whatever screen shows: the one it was done from is gone with it. */
    internal val passing = MutableSharedFlow<Said>(extraBufferCapacity = 1)

    /** Says that the source whose list showed was deleted, and which one shows in its place: once, whatever screens come after. */
    internal suspend fun sayDeletedSources(): Unit = shownSource().collect { its ->
        val deleted = its?.deleted ?: return@collect
        val shown = sourceNames.first()[its.sourceId] ?: return@collect
        if (shownSources.await().sayDeleted(profileId(), deleted)) passing.emit(Said(Res.string.source_gone, listOf(deleted, shown)))
    }

    private inner class TwinsHere : TwinsInTheApp {
        override fun pin(profileId: String) = this@AppGraph.pin(profileId)

        override suspend fun aside(sources: Set<String>, merge: suspend () -> Unit) = setAside(sources, merge)

        override suspend fun merged(keptId: String, goneId: String) = orElse("sources merged", Unit) {
            val isWatched = (sourceFlow.state.value as? SourceState.Watching)?.source?.id == goneId
            forgetPlace(sourceId = goneId)
            scope.launch { listOf(keptId, goneId).forEach { keptOpenings.forget(it) } }
            // What opens it may have changed.
            sourceFlow.reopened(keptId)
            sourceFlow.merged(goneId, into = keptId)
            if (isWatched) passing.emit(Said(Res.string.twins_done_sources))
            guideImporter.await().purgeOrphans()
        }

        override suspend fun mergingProfiles(goneId: String, merge: suspend () -> Boolean) {
            changingProfiles("profiles to merge") { profiles ->
                choosing.withLock {
                    organizing.withLock {
                        val wasInUse = inUse.value?.id == goneId
                        merge().also {
                            if (it) {
                                take(profiles)
                                if (wasInUse) passing.emit(Said(Res.string.twins_done_profiles))
                                forgetPlace(profileId = goneId)
                            }
                        }
                    }
                }
            }.await()
        }
    }

    /** Runs [ask], asked of the providers of the sources or of the guides [ids], once what plays of these sources, or of those that use these guides, is closed. */
    private suspend fun setAside(ids: Set<String>, ask: suspend () -> Unit) =
        aside.during(ids + ids.flatMap { id -> guides.await().sourcesUsing(id).map { it.sourceId } }, ask)

    /** Reads the device hardware on [ioDispatcher]. */
    val hardwareProbe: HardwareProbe = HardwareProbe(AndroidHardwareSources(appContext), ioDispatcher)

    /** The render level and its first-launch bench, opened by [start] after the database. */
    val renderLevels: Opening<RenderLevelSetup> = Opening(scope) {
        val store = RenderLevelStore(DeviceSettingStore(database.await(), clock), ioDispatcher)
        RenderLevelSetup(hardwareProbe, store, versionCodeOf(packageInfo(), Build.VERSION.SDK_INT))
    }

    private suspend fun subscriptionNotices() = SubscriptionNotices(DeviceSettingStore(database.await(), clock), ::localDay)

    /**
     * The subscriptions that end soon, to tell of as the app opens: none when told already today on this device, or on a failure. Read from what
     * the accounts said when last read, nothing being asked of a provider for it.
     */
    suspend fun subscriptionsToTell(): List<EndingSubscription> = orElse("end of the subscriptions", emptyList()) {
        val all = sources.await().all()
        withContext(ioDispatcher) { subscriptionNotices().take(all, clock.now()) }
    }

    /** They were shown: not again today on this device. */
    fun subscriptionsTold(): Job = scope.launch { orElse("end of the subscriptions told", Unit) { subscriptionNotices().told(clock.now()) } }

    private val deviceUpdates = DeviceUpdates(appContext, net, ioDispatcher, updateApiUrl) { DeviceSettingStore(database.await(), clock) }

    /** The in-app update: none in a build its store updates ([Distribution]). */
    val selfUpdate: SelfUpdate? = Distribution.selfUpdate(appContext, scope, net, ioDispatcher, deviceUpdates::check)

    /** What the screens start once shown and follow, without [selfUpdate] nothing. */
    internal var updatesIn: UpdateFlow? = null
    val updates: UpdateFlow? get() = updatesIn ?: selfUpdate?.flow

    /** What plays in place of the engine of the app: a test has no decoder for a stream to go by. */
    internal var engineIn: ((Context) -> PlaybackEngine<Surface>)? = null

    /** Whether this device is offered the test versions too. */
    suspend fun takesTestVersions(): Boolean = orElse("update channel", false) { deviceUpdates.takesTestVersions() }

    /** Offers them to this device, or the stable ones alone, from the next check on. */
    fun takeTestVersions(takes: Boolean, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice("update channel", pass) {
        deviceUpdates.takeTestVersions(takes)
        true
    }

    /** The copy kept of a database that was damaged, null without one. */
    suspend fun damagedCopy(): SetAsideCopy? = withContext(ioDispatcher) { orElse("copy of the database", null) { DriverFactory(appContext, databaseName).copy() } }

    fun deleteDamagedCopy(pass: PinPass? = null): Deferred<SettingEnd> =
        settingTheDevice("copy of the database", pass) { DriverFactory(appContext, databaseName).deleteCopy() }

    /** Changes what holds for every profile, whatever becomes of the screen: from a child's, not without its [pass]. [change] says whether it was made. */
    private fun settingTheDevice(what: String, pass: PinPass?, change: suspend () -> Boolean): Deferred<SettingEnd> = scope.async {
        orElse(what, SettingEnd.FAILED) {
            val viewer = checkNotNull(storedInUse())
            when {
                !viewer.isOpenWith(pass) -> SettingEnd.LOCKED
                change() -> SettingEnd.DONE
                else -> SettingEnd.FAILED
            }
        }
    }

    /**
     * Whether the profile in use opens the vault, with [pass] or without. Where there is a child, who may have the remote, an adult who has a PIN gives it too. That of any adult opens it, whoever is
     * in use: it is what a vault asks for before it comes to this device.
     */
    internal suspend fun isVaultOpenTo(pass: PinPass?): Boolean {
        return orElse("profiles", false) {
            val viewer = storedInUse() ?: return@orElse false
            val all = withContext(ioDispatcher) { profileStore().all() }
            all.any { it.id == pass?.profileId && it.isWayOut } ||
                viewer.isOpenWith(pass) && (!viewer.hasPin || viewer.id == pass?.profileId || all.none { it.isChild })
        }
    }

    /** Whose PIN is to be asked for before a vault comes to this device, where that of [pass] is not enough; null when nobody's is. What writes the vault looks at it again. */
    private suspend fun pinToEnterVault(pass: PinPass?): AskedPin? = orElse("profiles", null) {
        val viewer = storedInUse() ?: return@orElse null
        val all = withContext(ioDispatcher) { profileStore().all() }
        pinToAsk(Wanted.EnterVault, viewer, all, setOfNotNull(pass?.profileId))?.let { AskedPin(it, pin(it.id)) }
    }

    /** [profile] with the lock that the database has for it: another device may have written one that is not shown yet. Null when nobody is, or once it is gone. */
    private suspend fun storedInUse(): ViewerProfile? {
        database.await()
        val id = inUse.value?.id ?: return null
        return withContext(ioDispatcher) { profileStore().all() }.firstOrNull { it.id == id }
    }

    private fun ViewerProfile.isOpenWith(pass: PinPass?) = !isChild || id == pass?.profileId

    /** Opens the database, then the vault, the importers and the render level, and empties the folder of the pause buffer, in the background; returns at once. */
    fun start() {
        database.start()
        who.ask()
        vault.start()
        importer.start()
        guideImporter.start()
        refreshes.start()
        guideRefreshes.start()
        classifier.start()
        listUpkeep.start()
        renderLevels.start()
        timeshiftFolder.start()
    }

    /**
     * Whether the first-launch bench is to run; not when the database cannot be read, its result
     * having nowhere to go. The bench is an extra: its failures are logged, never thrown at the screens.
     */
    suspend fun benchDue(): Boolean = benchStep(false) { it.benchDue() }

    /**
     * Stores the bench result in the graph's scope: it outlives the activity that ran the bench. After a
     * failure (a hardware source, the database) nothing is stored and the bench runs again at the next launch.
     */
    fun recordBench(slowFrameShare: Double?): Job = scope.launch {
        benchStep(Unit) { it.record(slowFrameShare) }
    }

    /** The preparation of the first launch, over the screens until its `step` is `DONE` ([QorvelApplication] may skip it). */
    val preparation: Preparation = Preparation(::benchDue) { recordBench(it) }

    /** The level the screens draw at; the middle one when it cannot be read. */
    suspend fun renderLevel(): RenderLevel = benchStep(RenderLevel.STANDARD) { setup ->
        setup.level().also { lastRenderLevel = it }
    }

    /** [renderLevel] now, then each time it changes: what the screens follow. */
    val renderLevelInUse: Flow<RenderLevel> =
        retried("render level", RenderLevel.STANDARD) { renderLevels.await().levels().onEach { lastRenderLevel = it } }

    /** How the level is chosen, null while it cannot be read. */
    val renderSetting: Flow<RenderSetting?> = retried("render setting", null) { renderLevels.await().settings() }

    /** Opens the interface [wanted] from now on, null for the one this device is recognised for: the app starts again where it is another one. */
    fun chooseInterface(wanted: AppInterface?, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice("interface", pass) { interfaces?.choose(wanted) == true }

    /** Draws at the level of [setting] from now on, on this device alone. */
    fun chooseRendering(setting: RenderSetting, pass: PinPass? = null): Deferred<SettingEnd> = settingTheDevice("render setting", pass) {
        renderLevels.await().choose(setting)
        // For the next stream, whatever screen is open.
        renderLevel()
        true
    }

    /**
     * Proposes a lighter level when the interface keeps stuttering; the screens show the proposal over what is not playing, and
     * answer by [acceptLevelProposal] or [refuseLevelProposal].
     */
    val levelProposals = LevelProposals(clock)

    /**
     * Tells [levelProposals] the level in use and the refusal kept for a later launch, for as long as the caller (the screen) runs:
     * nothing follows the level, nor reads the database again and again, while no screen is there.
     */
    suspend fun followLevelProposals() {
        orElse("level proposals", Unit) { levelProposals.sleepUntil(renderLevels.await().proposalSleep()) }
        renderLevelInUse.collect { levelProposals.setLevel(it) }
    }

    /** The viewer agreed to the proposal: the level in use goes down, and every screen follows it as it follows the setting. */
    fun acceptLevelProposal() {
        val proposal = levelProposals.accept() ?: return
        scope.launch { orElse("render level", Unit) { renderLevels.await().lowerTo(proposal.to) } }
    }

    /** The viewer refused: nothing is proposed again for a week, a restart included. */
    fun refuseLevelProposal() {
        val until = levelProposals.refuse()
        scope.launch { orElse("render level", Unit) { renderLevels.await().sleepProposals(until) } }
    }

    /** What [renderLevel] last read, for the threads that cannot wait for it; null until it could. */
    @Volatile
    var lastRenderLevel: RenderLevel? = null
        private set

    private val logoLoaders = Logos(appContext, net, ioDispatcher, File(appContext.cacheDir, LOGO_FOLDER))

    /** The logos of the channels, within the bounds of [renderLevel]: to be asked for again when it changes, as the former ones are then closed. */
    suspend fun logos(): LogoLoader = logoLoaders.at(renderLevel())

    private suspend fun <T> benchStep(onFailure: T, step: suspend (RenderLevelSetup) -> T): T =
        orElse("render level or bench", onFailure) { step(renderLevels.await()) }

    override fun close() {
        logoLoaders.close()
        posterLoaders.close()
        net.close()
        scope.cancel()
    }

    /** The languages set on the device, the preferred one first. */
    private fun deviceLanguages(): List<String> {
        val locales = appContext.resources.configuration.locales
        return List(locales.size()) { locales[it].toLanguageTag() }
    }

    private fun versionName(): String = packageInfo().versionName.orEmpty()

    /** The version installed as the settings show it: its name, then its code. */
    fun versionShown(): String = "${versionName()} (${versionCodeOf(packageInfo(), Build.VERSION.SDK_INT)})"

    private fun packageInfo(): PackageInfo = appContext.packageManager.getPackageInfo(appContext.packageName, 0)

    private companion object {
        const val LOG_TAG = "QorvelGraph"

        /** Until the user chooses another one. */
        val DEFAULT_RANKING = ChannelRanking.COUNTRY

        /** Those that say which texts the guides keep. */
        val LANGUAGE_SETTINGS = setOf(UI_LANGUAGE, AUDIO_LANGUAGES, SUBTITLE_LANGUAGES)

        /** Between two pages of the classification while something plays: shorter than the wait of [EffectiveListUpkeep.QUIET]. */
        val PAUSE_WHILE_PLAYING = 1.seconds

        /** Between two waits for a guide as the app opens, whatever became of the first and however often the guide is refreshed. */
        val BETWEEN_AWAITED_GUIDES = 12.hours

        /** The viewer who cuts each wait short is not to have one at each opening. */
        val AGAIN_AFTER_A_KEY = 1.hours

        /** What opens is known long before, once the database is open. */
        val LONGEST_HOLD = 10.seconds

        /** Between two tries of what a screen follows and could not be read. */
        val READ_RETRY = 1.minutes

        /** In the cache folder, holds an M3U list or a guide while it is imported; emptied of its orphans at startup. */
        const val LIST_FOLDER = "lists"

        /** In the cache folder, the logos as received; Coil alone writes there. */
        const val LOGO_FOLDER = "logos"

        /** As [LOGO_FOLDER], the posters of the movies. */
        const val POSTER_FOLDER = "posters"

        /** In the cache folder, what opens the films played. */
        const val OPENING_FOLDER = "openings"

        /** In the cache folder, the segments of the pause buffer; emptied at startup. */
        const val TIMESHIFT_FOLDER = "timeshift"
    }
}

/** The profile to use in place of a child's, and the [pass] that allows it. */
internal class LeftProfile(val id: String, val pass: PinPass)

/** Why the data did not open; [databaseOpen]: the file did, what is on it failed. */
internal fun dataFailure(failure: Throwable, databaseOpen: Boolean, freeSpace: () -> Long): DataFailure {
    val causes = generateSequence(failure) { it.cause }
    return when {
        causes.any { it is SetAsideException } -> DataFailure.NOT_SET_ASIDE
        causes.any { it is SQLiteDatabaseCorruptException } -> if (databaseOpen) DataFailure.DAMAGED_IN_USE else DataFailure.DAMAGED
        isStorageFull(failure, freeSpace) -> DataFailure.STORAGE_FULL
        else -> DataFailure.OTHER
    }
}

/** Whether [failure] of the database comes from a full storage, [freeSpace] being what is left of it in bytes. */
internal fun isStorageFull(failure: Throwable, freeSpace: () -> Long): Boolean {
    val causes = generateSequence(failure) { it.cause }
    // A journal that finds no room is an input or output error, or a file that does not open.
    return causes.any { it is SQLiteFullException } || (causes.any { it is SQLiteException } && freeSpace() < OPENING_SPACE)
}

/** What an empty database, its journal and the first writes take, with a margin. */
private const val OPENING_SPACE = 1L shl 20

/** The longest the writes of the database are waited for before the process ends. */
private const val WRITES_LIMIT_MS = 3_000L

/** How long a movie waits for what the other devices did last. */
private val HEARD_WITHIN = 2_500.milliseconds
