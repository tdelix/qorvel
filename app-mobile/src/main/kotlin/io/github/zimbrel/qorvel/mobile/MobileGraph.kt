package io.github.zimbrel.qorvel.mobile

import android.app.ActivityManager
import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.device.HardwareProfile
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelPolicy
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.WhoWatches
import io.github.zimbrel.qorvel.core.profile.WhoWatchesStore
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.KeystoreCipher
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.tv.crash.crashReportsOf
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.logo.Logos
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.SwitchingEngine
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.remote.RemoteTouches
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.update.DeviceUpdates
import io.github.zimbrel.qorvel.tv.update.SelfUpdate
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import io.github.zimbrel.qorvel.ui.AndroidClipboard
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.AppJournal
import io.github.zimbrel.qorvel.ui.ChannelLogos
import io.github.zimbrel.qorvel.ui.DamagedCopies
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.live.AppStart
import io.github.zimbrel.qorvel.ui.live.AsideForRefresh
import io.github.zimbrel.qorvel.ui.live.LiveEngines
import io.github.zimbrel.qorvel.ui.live.LiveHolder
import io.github.zimbrel.qorvel.ui.live.LiveStandIns
import io.github.zimbrel.qorvel.ui.live.OpeningTurn
import io.github.zimbrel.qorvel.ui.live.ZapRing
import io.github.zimbrel.qorvel.ui.live.isAbove
import io.github.zimbrel.qorvel.ui.live.isAdult
import io.github.zimbrel.qorvel.ui.live.onScreen
import io.github.zimbrel.qorvel.ui.live.ratingGate
import io.github.zimbrel.qorvel.ui.live.rememberWatched
import io.github.zimbrel.qorvel.ui.live.reopenWhereListed
import io.github.zimbrel.qorvel.ui.live.want
import io.github.zimbrel.qorvel.ui.movies.MoviePosters
import io.github.zimbrel.qorvel.ui.movies.MovieScreenState
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.posterBudget
import io.github.zimbrel.qorvel.ui.movies.posterGate
import io.github.zimbrel.qorvel.ui.settings.ChannelExport
import io.github.zimbrel.qorvel.ui.settings.CrashReportExport
import io.github.zimbrel.qorvel.ui.settings.UpdateSettings
import io.github.zimbrel.qorvel.ui.vault.DeviceBackupFolders
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import okhttp3.OkHttpClient

/**
 * What the app is made of, assembled here and nowhere else: the data, the one engine of the live screen and whether the app is in front.
 * As long as the vault of the household is not offered, none is made nor synchronised: the secrets of the sources stay on the device, under its Keystore.
 *
 * @param buildTime when the app was built: the floor of the clock guards.
 * @param interfaces the choice of the interface of the device; null for an app that has this one alone.
 * @param engineIn replaces the engines in the tests.
 * @param updates the in-app update; null where there is none.
 * @param offersVault whether the settings offer the vault of the household; the tests alone say otherwise than the app.
 * @param backupFolders where the backups of that vault go; null where none is written.
 * @param networkChanges as [AppData] has them.
 * @param mayUseLocalNetwork as [AppData] has it.
 * @param storageTime as [AppData] has it.
 */
class MobileGraph(
    context: Context,
    buildTime: Instant,
    private val clock: Clock = Clock.System,
    deviceKey: DeviceKey = KeystoreCipher(),
    private val engineIn: ((Context, OkHttpClient, AppData) -> PlaybackEngine<Surface>)? = null,
    private val scope: CoroutineScope = MainScope(),
    internal val interfaces: InterfaceChoices? = null,
    updates: UpdateParts? = null,
    offersVault: Boolean = IS_VAULT_OFFERED,
    backupFolders: ((DeviceSettingStore, CoroutineDispatcher) -> DeviceBackupFolders)? = null,
    networkChanges: Flow<Unit> = emptyFlow(),
    mayUseLocalNetwork: () -> Boolean = { true },
    storageTime: TimeSource = TimeSource.Monotonic,
    isListPerSource: Boolean = IS_LIST_PER_SOURCE,
) {
    private val application = context.applicationContext
    private val okHttp = OkHttpClient()
    private val front = MutableStateFlow(false)

    /** Whether the app is in front: nothing is asked of a provider, nothing plays, otherwise. */
    val inFront: StateFlow<Boolean> = front

    private val small = MutableStateFlow(false)

    /** Whether the picture is alone in the small window of the system, the app being in front all the same: it plays, and updates nothing. */
    val inSmallWindow: StateFlow<Boolean> = small

    private val left = MutableStateFlow(0)

    /** How many times the app was left for another one, its picture staying or not. */
    internal val departures: StateFlow<Int> = left

    /** At each opening, what is late is refreshed before the first channel, for a short time. */
    private val opening: OpeningTurn = OpeningTurn(scope, { data.openingRefreshes.begin() }, { data.openingRefreshes.settled(it) }, { data.openingRefreshes.giveBack(it) })

    /** What plays leaves its connection to a refresh of its source the viewer asks for. */
    private val aside: AsideForRefresh = AsideForRefresh(scope, { live.session }, { data.lastStream }, { data.closedUpTo(it) }, { movie.session })

    /** Whether the lists and the guides may be refreshed. */
    internal val mayUpdate: StateFlow<Boolean> = opening.mayUpdate

    /** What the app writes of itself, kept in memory for a crash report. */
    val journal: AppJournal = AppJournal(clock) { Log.w(LOG_TAG, it) }

    val data: AppData = AppData(
        openDriver = { DriverFactory(application).createDriver() },
        deviceKey = deviceKey,
        okHttp = okHttp,
        cacheFolder = Path(application.cacheDir.resolve("lists").also { it.mkdirs() }.path),
        ioDispatcher = Dispatchers.IO.limitedParallelism(1),
        clock = clock,
        appVersion = appVersion(application),
        storageMayPass = ::storageMayPass,
        inFront = front,
        mayUpdate = opening.mayUpdate,
        // Not that of the process, which a profile may have changed.
        deviceLanguages = { application.resources.configuration.locales.let { all -> List(all.size()) { all[it].toLanguageTag() } } },
        elapsed = { SystemClock.elapsedRealtime().milliseconds },
        freeSpace = { application.filesDir.usableSpace },
        warn = journal::warn,
        journal = journal,
        buildTime = buildTime,
        refreshing = { sources, download -> aside.during(sources, download) },
        onSourceDeleted = { id -> scope.launch { live.forget(id); movie.forget(id) } },
        onSourceMerging = { id -> scope.launch { live.leave(id); movie.forget(id) } },
        setDatabaseAside = { DriverFactory(application).setAside() },
        damagedCopies = DamagedCopies({ DriverFactory(application).copy() }, { DriverFactory(application).deleteCopy() }),
        automaticLevel = renderLevelOf(application),
        seenInHousehold = if (offersVault) { { seenInHousehold(application) } } else null,
        backupFolders = backupFolders,
        networkChanges = networkChanges,
        mayUseLocalNetwork = mayUseLocalNetwork,
        storageTime = storageTime,
        deviceCard = { settableFromElsewhere(application, appVersion(application), updatesItself = selfUpdate != null) },
        onIdleStopFromElsewhere = { touches.touch() },
        clipboard = AndroidClipboard(application),
        screens = scope,
        isListPerSource = isListPerSource,
    )

    /** The list of the channels, handed over to the app the viewer chooses. */
    internal val channelExport: ChannelExport = SharedFile(application, "qorvel-channels.csv", "text/csv").let { shared -> ChannelExport({ pass -> data.exportChannels(pass, shared::open) }, shared::share) }

    /** The reports of the crashes, handed over to the app the viewer chooses, and to none without being asked. */
    internal val crashExport: CrashReportExport =
        SharedFile(application, "qorvel-crash.txt", "text/plain").let { shared -> CrashReportExport(crashReportsOf(application), data::settingTheDevice, shared::open, { shared.share() }) }

    /** The level the device is used at, as it was read last; null before. */
    val lastRenderLevel: StateFlow<RenderLevel?> = data.renderLevel().stateIn(scope, SharingStarted.Eagerly, null)

    /** The touches of the screen, and the commands of the small window: whether somebody is still there. */
    internal val touches = RemoteTouches { SystemClock.elapsedRealtime().milliseconds }

    /** Whether the viewer wants the small window; not before that is known, for one who does not. */
    internal val wantsSmallWindow: StateFlow<Boolean> = data.smallWindow().stateIn(scope, SharingStarted.Eagerly, false)

    private val logoLoaders = Logos(application, data.net, Dispatchers.IO, application.cacheDir.resolve(LOGO_FOLDER))

    /**
     * The logos, as the TV loads them: within the budget of the device, those that failed left alone. Made anew as its level changes, which
     * closes what loaded them: no screen is to keep it.
     */
    val logos: StateFlow<ChannelLogos> = atEachLevel { ChannelLogos(data::logoUrl, { withContext(Dispatchers.IO) { logoLoaders.at(data.renderLevel().first()) } }, data.logoChanges) }

    private val posterLoaders = Logos(application, data.net, Dispatchers.IO, application.cacheDir.resolve(POSTER_FOLDER), ::posterBudget, posterGate(data.onceClosed))

    /** The posters of the movies, apart from the logos, and asked for while nothing plays only. */
    val posters: StateFlow<MoviePosters> = atEachLevel { MoviePosters(data.movieData::posterUrl) { withContext(Dispatchers.IO) { posterLoaders.at(data.renderLevel().first()) } } }

    private fun <T> atEachLevel(make: () -> T): StateFlow<T> = data.renderLevel().map { make() }.stateIn(scope, SharingStarted.Eagerly, make())

    /** The level the stream that plays was opened at: one chosen meanwhile is for the next stream, its decoders being chosen as it goes. */
    @Volatile
    internal var streamLevel: RenderLevel? = null
        private set

    /** The movie that plays, in the place of the channel: neither is open beside the other. */
    val movie: MobileMovie = MobileMovie(
        scope,
        engineFactory = { posterLoaders.clearMemory(); newEngine() },
        playerOf = { title ->
            data.viewers.current.value?.let { data.playerOf(it, title) }?.let { player ->
                player.playing { entry, startMs ->
                    aside.before(Channel(title.sourceId, entry.key))
                    streamLevel = data.renderLevel().first()
                    player.itemOf(entry, startMs)
                }
            }
        },
        whilePlaying = { data.whilePlaying() },
        beforeOpening = { playsNow(); live.release() },
    )

    /** Told before its first stream which languages the profile in use wants. */
    private fun newEngine() = (engineIn?.invoke(application, data.streamHttp, data) ?: engine()).also { it.want(data.trackLanguages()) }

    /** The live screen's engine and session, closed whenever the app goes behind another. */
    val live: LiveHolder<Surface> = LiveHolder(
        scope,
        engineFactory = { movie.close(); newEngine() },
        itemOf = { channel ->
            opening.before(channel)
            alone(channel)
            data.playbackItem(channel)
        },
        whilePlaying = { data.whileChannelPlays(opening::over) },
        replayOf = { channel, slot, seen ->
            opening.skip()
            alone(channel)
            data.replayItem(channel, slot, seen)
        },
        gateOf = { data.ratingGate() },
        engines = LiveEngines(data.engines::engineOf) { data.useLibVlc(it) },
        standIns = LiveStandIns(data::standInsOf, { it.sourceId }, { data.streamServer(it, aside::isRefreshing) }, data::qualitiesOf, data::followStandInsOf),
    )

    private val versions = DeviceUpdates(application, data.net, Dispatchers.IO, { updates?.apiUrl?.invoke() }) { DeviceSettingStore(data.database.await(), clock) }

    /** The in-app update: none in a build its store updates. */
    val selfUpdate: SelfUpdate? = updates?.make?.invoke(scope, data.net, versions::check)

    /** When its messages show: not over what plays, nor over a movie that is about to go on. */
    internal val updates: MobileUpdates? = selfUpdate?.let { own ->
        MobileUpdates(own.flow, scope, isPlaying = { live.session != null || movie.session != null || movie.isLeft || small.value }, played = merge(live.opened, movie.opened))
    }

    /** What the settings show of it. */
    internal val updateSettings: UpdateSettings? = this.updates?.settings(versions, data)

    /** The group the next and the previous channels are found in, on every screen and in the small window. */
    val zaps = ZapRing()

    /** Before the address of [channel] is asked for, live or seen again: nothing of its provider is open beside it. */
    private suspend fun alone(channel: Channel) {
        aside.before(channel)
        // Said before the address is asked for: no refresh starts any more.
        data.priority.plays.first { it }
        // Before the address: a portal opens a session for it.
        data.beforePlaying()
        // No other stream is open any more.
        streamLevel = data.renderLevel().first()
    }

    /** What plays, [channel], and whether it, or the one in its place, is an adult one or above the cap of the profile; null until that is known. */
    private class Shown(val channel: Channel?, val isAdult: Boolean?, val isAboveCap: Boolean?)

    /** Neither is asked for where it cannot be: no adult channel plays while they are hidden, and nothing is above a cap that is not set. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val shown: StateFlow<Shown?> = combine(
        live.opened.onScreen(),
        data.viewers.current.map { (it?.adults != null) to it?.profile?.ratingCap }.distinctUntilChanged(), ::Pair,
    ).transformLatest { (played, viewer) ->
        val (showsAdults, cap) = viewer
        emit(Shown(played?.channel, if (showsAdults) null else false, if (cap != null) null else false))
        if (played == null || (!showsAdults && cap == null)) return@transformLatest
        emitAll(
            combine(
                if (showsAdults) data.isAdult(played) else flowOf(false),
                if (cap != null) data.isAbove(played, cap) else flowOf(false),
            ) { isAdult, isAboveCap -> Shown(played.channel, isAdult, isAboveCap) },
        )
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * The channel that plays, once it is known that leaving the app may leave it over the other ones: never an adult one, nor a programme above
     * the cap of the profile, which its PIN opened.
     */
    internal val mayStayOver: StateFlow<Channel?> =
        shown.map { now -> now?.channel.takeIf { now?.isAdult == false && now.isAboveCap == false } }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Whether what the PIN opened is on the screen: the adult channels, or a programme above the cap. The recent apps are not to show it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val showsWhatThePinOpened: StateFlow<Boolean> = combine(
        data.viewers.current, shown, live.opened.flatMapLatest { it?.playback ?: flowOf(null) },
    ) { viewer, now, playback ->
        viewer?.adults != null || (now?.channel != null && now.isAboveCap == true && playback != null && playback !is LivePlayback.Blocked)
    }.stateIn(scope, SharingStarted.Eagerly, false)

    /** The movie that plays, once it is known that it may stay over the other apps: never one for adults. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val movieMayStayOver: StateFlow<MovieTitle?> = movie.opened.transformLatest { session ->
        emit(null)
        if (session != null && data.isOrdinary(session.movie)) emit(session.movie)
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** What the app opens on, and comes back to after a while. */
    internal val start = AppStart(scope, { data }, { live }, { SystemClock.elapsedRealtime().milliseconds }) { this.updates?.isShown?.value != true }

    init {
        start.follow(mayStayOver)
        // Over, a movie gives its place back to its sheet; in the small window there is nothing left to show.
        scope.launch {
            movie.opened.collectLatest { session ->
                session?.state?.first { it == MovieScreenState.ENDED } ?: return@collectLatest
                movie.end()
                if (small.value) leave()
            }
        }
        this.updates?.let { own -> scope.launch { own.flow.state.collect { askWhoIfDue() } } }
        // As on the TV, whose screens are made again: what plays stops when another profile watches, or when what it may see changes.
        scope.launch {
            var before: Viewer? = null
            data.viewers.current.collect { viewer ->
                val former = before
                before = viewer
                when {
                    former == null -> Unit
                    viewer == null || former.profile.id != viewer.profile.id -> {
                        live.forgetAll()
                        zaps.forget()
                        movie.close()
                        // It was deleted elsewhere: nobody answers in the small window.
                        if (viewer == null) {
                            who.lost()
                            if (small.value) leave()
                        }
                    }
                    former.adults != null && viewer.adults == null -> {
                        // A cap that was set at the same time is told with it, and holds in the small window too.
                        val isCapped = former.profile.ratingCap != viewer.profile.ratingCap
                        if (!small.value || isCapped) {
                            live.lock()
                            movie.close()
                            if (small.value) leave()
                        }
                    }
                    former.adults != viewer.adults || former.profile.ratingCap != viewer.profile.ratingCap -> {
                        live.release()
                        movie.close()
                        // The cap was set elsewhere: nothing is asked in the small window, where the picture is gone.
                        if (small.value) leave()
                    }
                }
                // Made a child's elsewhere, it is shown no movie any more. An ordinary channel plays on, in the small window too.
                if (former?.profile?.isChild == false && viewer?.profile?.isChild == true) {
                    // Under a dark screen, the movie is only left to be opened again: the window was its own all the same.
                    val isLosingItsPicture = small.value && (movie.session != null || movie.isLeft)
                    movie.close()
                    if (isLosingItsPicture) leave()
                }
            }
        }
        scope.launch { data.rememberWatched(live.opened, mayStayOver) }
        scope.launch { data.yieldToOpenings(live, movie) }
        // What plays goes on in another language: its stream has them all.
        scope.launch { data.followTrackLanguages().collect { tracks -> live.engine?.want(tracks); movie.engine?.want(tracks) } }
    }

    /** Media3 reads the channels but those the viewer chose libVLC for, which [SwitchingEngine] makes only then. Both share the one gate of the streams. */
    private fun engine(): PlaybackEngine<Surface> = SwitchingEngine(
        Media3PlaybackEngine(application, data.streamHttp, data.net.defaultUserAgent, data.streamGate) { player(it) { streamLevel == RenderLevel.LIGHT } },
        isLibVlcSpent = { data.streamGate.stuckEngines >= MOST_STUCK },
        libVlc = { LibVlcPlaybackEngine(application, data.streamHttp, data.net.defaultUserAgent, data.streamGate) },
    )

    /** The app came in front, or went behind another: what plays stops at once, and the refreshes stop with it. */
    fun inFront(isFront: Boolean) {
        if (front.value && !isFront) start.leaves()
        if (!front.value && isFront && !small.value) start.comesBack()
        // At both ends: a PIN that was being looked at may be found right once the app is left.
        if (data.viewers.current.value?.adults != null) {
            live.lock(ordinary = mayStayOver.value)
            movie.close()
        }
        data.viewers.hideAdults()
        if (front.value && !isFront) left.update { it + 1 }
        if (isFront) updates?.comesInFront()
        front.value = isFront
        if (isFront) opening.opened() else opening.left()
        if (!isFront) {
            live.release()
            movie.release()
        }
        // The screen went dark over the small window, then came back: no other screen than that of the TV opens a channel by itself,
        // and that of the movies has its own go on.
        else if (small.value && !movie.isLeft) reopenInSmallWindow()
    }

    private var reopening: Job? = null

    /** The channel plays again in the small window, unless it was hidden since: there is then nothing left to show in it, and it closes. */
    private fun reopenInSmallWindow() {
        reopening?.cancel()
        reopening = scope.launch {
            live.reopenWhereListed(data.listOfAll(ListGrouping.COUNTRY), isAwaited = { front.value && small.value && !movie.isLeft }) {
                live.release()
                start.leavesHidden()
                leave()
            }
        }
    }

    /** What was written before ends before the process does: a write waits for those in front of it, and the wait is cut short after a while. */
    suspend fun settleWrites() {
        val write = scope.async(Dispatchers.IO) { runCatching { data.database.await().transaction { } } }
        withTimeoutOrNull(WRITES_LIMIT) { write.await() }?.onFailure { Log.w(LOG_TAG, "writes before the process ends", it) }
    }

    /** The activity in front: one that finishes may be stopped once the next one is there already. */
    private var host: Any? = null

    /** The activity [by] is in front. The app is, once it is known that nobody is asked who watches, or who does. */
    fun cameInFront(by: Any) {
        host = by
        who.back(canAsk = mayAskWho)
        if (who.isAsked.value == false) inFront(true)
    }

    /** In the small window of the system what plays was never left, whatever the screen did meanwhile; an update under way stays where it was. */
    private val mayAskWho get() = !small.value && updates?.isUnderWay != true

    /** Who watches, put off until what showed may be left: asked now if it may, in front only. */
    private fun askWhoIfDue() {
        if (host != null && mayAskWho) who.askIfDue()
    }

    private val asksWho = MutableStateFlow<Boolean?>(null)

    /** Whether the app asks who watches, null until it is read. */
    internal val asksWhoWatches: StateFlow<Boolean?> = asksWho

    /** Who watches, asked before the screens: until it is answered, the app counts as behind another. */
    internal val who: WhoWatches = WhoWatches(
        scope, { SystemClock.elapsedRealtime().milliseconds }, asksWho,
        profiles = {
            val database = data.database.await()
            withContext(Dispatchers.IO) {
                asksWho.value = WhoWatchesStore(DeviceSettingStore(database, clock)).load()
                ProfileStore(database, clock).all().size
            }
        },
        isNobody = { data.viewers.nobody.value != null },
        onChange = ::followWho,
    )

    private fun followWho() {
        if (host == null) return
        val isFront = who.isAsked.value == false
        if (front.value != isFront) inFront(isFront)
    }

    /** From a child's profile, not without its [pass]. */
    internal fun askWhoWatches(isOn: Boolean, pass: PinPass?): Deferred<SettingEnd> = data.settingTheDevice(pass) {
        val settings = data.database.await().let { WhoWatchesStore(DeviceSettingStore(it, clock)) }
        asksWho.value = withContext(Dispatchers.IO) { settings.save(isOn); settings.load() }
        true
    }

    /** It no longer is. */
    fun wentBehind(by: Any) {
        if (host !== by) return
        host = null
        who.left()
        // While it is asked who watches, too: whoever comes back may not be the one who was there.
        if (!front.value) left.update { it + 1 }
        inFront(false)
    }

    /**
     * The viewer is gone, or asked to leave, and the system keeps the app on the screen: it is left all the same. Nothing plays by itself any
     * more, and what the PIN opened is locked.
     */
    fun leftOnTheScreen() {
        left.update { it + 1 }
        data.leftOnTheScreen()
        val isOpenedByThePin = showsWhatThePinOpened.value
        live.session?.takeIf { !it.state.value.paused }?.togglePause()
        movie.session?.play(isWanted = false)
        if (data.viewers.current.value?.adults != null) {
            live.lock(ordinary = mayStayOver.value, staysPaused = true)
            movie.close()
            data.viewers.hideAdults()
        } else if (isOpenedByThePin) {
            live.release()
        }
    }

    /** The viewer asks for a channel, be it the one that is about to play: it goes at once. */
    fun playsNow() {
        start.skip()
        opening.skip()
    }

    /** The viewer asks for [channel] from another screen than its own: on the session that plays, if any, among the channels of [group]. */
    fun watch(channel: Channel, group: List<Channel>) {
        playsNow()
        live.open(channel, group).tune(channel)
    }

    /** The same for a programme to see again. */
    fun watch(channel: Channel, replay: LiveReplay, group: List<Channel>) {
        playsNow()
        live.open(channel, group).tuneReplay(channel, replay)
    }

    /**
     * The picture went into the small window of the system, or came back from it: what plays is left as it is. The app is left all the same: the
     * adult channels are locked, and were one of them to play, or a programme the PIN opened, it would stop and the window close.
     */
    fun inSmallWindow(isSmall: Boolean) {
        if (isSmall && !small.value) left.update { it + 1 }
        small.value = isSmall
        opening.alone(isSmall)
        // The window may be closed at any time, and the app with it.
        if (isSmall) movie.session?.keep()
        // The screen went dark over it for long, and what played there had stopped: somebody else may have opened it.
        else askWhoIfDue()
        val viewer = data.viewers.current.value ?: return
        if (!isSmall || (viewer.adults == null && viewer.profile.ratingCap == null)) return
        movie.session?.let {
            if (viewer.adults != null) lockAround(it.movie)
            return
        }
        val playing = live.session?.state?.value?.channel
        val ordinary = playing?.takeIf { it == mayStayOver.value }
        // Nothing plays, back from the dark: what opens then is held to the cap again.
        val stays = ordinary != null || (playing == null && viewer.adults == null)
        when {
            viewer.adults == null -> if (!stays) live.release()
            ordinary != null -> live.lockAround(ordinary)
            else -> live.lock()
        }
        data.viewers.hideAdults()
        if (!stays) leave()
    }

    /** The same while [film] plays, the adult ones being shown. No movie is above a cap: a profile that has one is shown none. */
    private fun lockAround(film: MovieTitle) {
        val stays = film == movieMayStayOver.value
        live.lock()
        if (!stays) movie.close()
        data.viewers.hideAdults()
        if (!stays) leave()
    }

    /**
     * The viewer is done, or gone: what plays stops, the app goes behind and its small window closes. Back with nothing left to close asks for
     * it, and so may whatever stops a channel nobody watches any more. Set by the activity.
     */
    var leave: () -> Unit = {}

    /** What the viewer asks from the small window, on the channel or the movie that plays. */
    internal fun pauseOrPlay() {
        touches.touch()
        movie.session?.toggle() ?: live.session?.togglePause()
    }

    private companion object {
        const val LOG_TAG = "QorvelMobile"

        /** As on the TV. */
        val WRITES_LIMIT = 3.seconds

        /** Each engine of libVLC that is left stuck keeps its threads and its memory until the process ends: past this many, none is built again, as on the TV. */
        const val MOST_STUCK = 2

        /** In the cache of the app, the logos of the channels. */
        const val LOGO_FOLDER = "logos"

        /** The same for the posters of the movies. */
        const val POSTER_FOLDER = "posters"

        /** The level the hardware gives, as on the TV before it measures its screens. What the policy does not read is not measured. */
        fun renderLevelOf(context: Context): RenderLevel {
            val system = context.getSystemService(ActivityManager::class.java)
            val memory = ActivityManager.MemoryInfo().also(system::getMemoryInfo)
            return RenderLevelPolicy.choose(
                HardwareProfile(
                    memory.totalMem, system.isLowRamDevice, Runtime.getRuntime().availableProcessors(), cpuMaxFrequencyKhz = null, Build.VERSION.SDK_INT,
                    hardwareDecoders = emptySet(), displayHdr = false,
                ),
            )
        }

        fun appVersion(context: Context): String = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

        /** Whether a failure of the Android database may pass (locked, busy), and not stay (damaged, full). */
        fun storageMayPass(failure: Throwable): Boolean {
            val causes = generateSequence(failure) { it.cause }
            return causes.any { it is SQLiteException } && causes.none { it is SQLiteDatabaseCorruptException || it is SQLiteFullException }
        }
    }
}
