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
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.device.HardwareProfile
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelPolicy
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.KeystoreCipher
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.RatingGate
import io.github.zimbrel.qorvel.tv.logo.Logos
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.SwitchingEngine
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.remote.RemoteTouches
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.ChannelLogos
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.live.isWatched
import io.github.zimbrel.qorvel.ui.live.ZapRing
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import okhttp3.OkHttpClient

/**
 * What the app is made of, assembled here and nowhere else: the data, the one engine of the live screen and whether the app is in front.
 * No vault of the household and no synchronisation is made: the secrets of the sources stay on the device, under its Keystore.
 *
 * @param engineIn replaces the engines in the tests.
 */
class MobileGraph(
    context: Context,
    clock: Clock = Clock.System,
    deviceKey: DeviceKey = KeystoreCipher(),
    private val engineIn: ((Context, OkHttpClient, AppData) -> PlaybackEngine<Surface>)? = null,
    scope: CoroutineScope = MainScope(),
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
    private val aside: AsideForRefresh = AsideForRefresh(scope, { live.session }, { data.beforePlaying() })

    /** Whether the lists and the guides may be refreshed. */
    internal val mayUpdate: StateFlow<Boolean> = opening.mayUpdate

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
        deviceLanguages = { listOf(Locale.getDefault().language) },
        elapsed = { SystemClock.elapsedRealtime().milliseconds },
        freeSpace = { application.filesDir.usableSpace },
        warn = { Log.w(LOG_TAG, it) },
        buildTime = Instant.fromEpochSeconds(MobileBuildInfo.BUILD_TIME_EPOCH_SECONDS),
        refreshing = { sources, download -> aside.during(sources, download) },
        onSourceDeleted = { id -> scope.launch { live.forget(id) } },
        setDatabaseAside = { DriverFactory(application).setAside() },
    )

    /** The touches of the screen, and the commands of the small window: whether somebody is still there. */
    internal val touches = RemoteTouches { SystemClock.elapsedRealtime().milliseconds }

    /** Whether the viewer wants the small window; not before that is known, for one who does not. */
    internal val wantsSmallWindow: StateFlow<Boolean> = data.smallWindow().stateIn(scope, SharingStarted.Eagerly, false)

    private val logoLoaders = Logos(application, data.net, Dispatchers.IO, application.cacheDir.resolve(LOGO_FOLDER))

    /** The logos, as the TV loads them: within the budget of the device, those that failed left alone. */
    val logos: ChannelLogos = ChannelLogos(data::logoUrl) { withContext(Dispatchers.IO) { logoLoaders.at(renderLevelOf(application)) } }

    /** The live screen's engine and session, closed whenever the app goes behind another. */
    val live = MobileLive(
        scope,
        engineFactory = { engineIn?.invoke(application, data.streamHttp, data) ?: engine() },
        itemOf = { channel ->
            opening.before(channel)
            alone(channel)
            data.playbackItem(channel)
        },
        whilePlaying = { opening.over(); data.whilePlaying() },
        replayOf = { channel, slot, seen ->
            opening.skip()
            alone(channel)
            data.replayItem(channel, slot, seen)
        },
        gateOf = {
            data.viewers.current.value?.profile?.let { viewer ->
                viewer.ratingCap?.let { cap -> RatingGate(viewer.id, cap) { channel, replay -> data.rated(channel, replay?.slot?.start) } }
            }
        },
    )

    /** The group the next and the previous channels are found in, on every screen and in the small window. */
    val zaps = ZapRing()

    /** Before the address of [channel] is asked for, live or seen again: nothing of its provider is open beside it. */
    private suspend fun alone(channel: Channel) {
        aside.before(channel)
        // Said before the address is asked for: no refresh starts any more.
        data.priority.plays.first { it }
        // Before the address: a portal opens a session for it.
        data.beforePlaying()
    }

    /** What plays, [channel], and whether it is an adult one or above the cap of the profile; null until that is known. */
    private class Shown(val channel: Channel?, val isAdult: Boolean?, val isAboveCap: Boolean?)

    /** Neither is asked for where it cannot be: no adult channel plays while they are hidden, and nothing is above a cap that is not set. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val shown: StateFlow<Shown?> = combine(
        live.opened.flatMapLatest { session -> session?.state?.map { it.channel to it.replay?.slot?.start } ?: flowOf(null) }.distinctUntilChanged(),
        data.viewers.current.map { (it?.adults != null) to it?.profile?.ratingCap }.distinctUntilChanged(), ::Pair,
    ).transformLatest { (played, viewer) ->
        val (showsAdults, cap) = viewer
        emit(Shown(played?.first, if (showsAdults) null else false, if (cap != null) null else false))
        if (played == null || (!showsAdults && cap == null)) return@transformLatest
        val (channel, start) = played
        emitAll(
            combine(
                if (showsAdults) data.isAdult(channel) else flowOf(false),
                if (cap != null) data.rated(channel, start).map { it.isAwaited || it.isAbove(cap) } else flowOf(false),
            ) { isAdult, isAboveCap -> Shown(channel, isAdult, isAboveCap) },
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

    init {
        // As on the TV, whose screens are made again: what plays stops when another profile watches, or when what it may see changes.
        scope.launch {
            var before: Viewer? = null
            data.viewers.current.collect { viewer ->
                val former = before
                before = viewer
                when {
                    former == null || viewer == null -> Unit
                    former.profile.id != viewer.profile.id -> {
                        live.forgetAll()
                        zaps.forget()
                    }
                    former.adults != null && viewer.adults == null -> if (!small.value) live.lock()
                    former.adults != viewer.adults || former.profile.ratingCap != viewer.profile.ratingCap -> live.release()
                }
            }
        }
        scope.launch { rememberWatched() }
    }

    /** What plays, for the profile it plays for, as long as its picture moves; null for what the PIN opened. */
    private data class Watched(val profileId: String, val channel: Channel)

    /** Keeps the channel each profile watched last, to come back to it once the app was closed: not one only passed by a zap. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun rememberWatched() {
        val moving = live.opened.flatMapLatest { session ->
            if (session == null) flowOf<Channel?>(null)
            else combine(session.state, session.playback) { state, playback -> state.channel.takeIf { isWatched(state, playback) } }
        }
        combine(data.viewers.current, moving, mayStayOver) { viewer, channel, ordinary ->
            if (viewer == null || channel == null || channel != ordinary) null else Watched(viewer.profile.id, channel)
        }.distinctUntilChanged().collectLatest { watched ->
            if (watched == null) return@collectLatest
            var time = WATCHED_FROM
            while (true) {
                delay(time)
                data.watched(watched.profileId, watched.channel, time)
                time = TOLD_EVERY
            }
        }
    }

    /** Media3 reads every channel: nothing on the phone asks for libVLC yet, which [SwitchingEngine] makes only then. Both share the one gate of the streams. */
    private fun engine(): PlaybackEngine<Surface> = SwitchingEngine(
        Media3PlaybackEngine(application, data.streamHttp, data.net.defaultUserAgent, data.streamGate),
        { LibVlcPlaybackEngine(application, data.streamHttp, data.net.defaultUserAgent, data.streamGate) },
    )

    /** The app came in front, or went behind another: what plays stops at once, and the refreshes stop with it. */
    fun inFront(isFront: Boolean) {
        // At both ends: a PIN that was being looked at may be found right once the app is left.
        if (data.viewers.current.value?.adults != null) live.lock(ordinary = mayStayOver.value)
        data.viewers.hideAdults()
        if (front.value && !isFront) left.update { it + 1 }
        front.value = isFront
        if (isFront) opening.opened() else opening.left()
        if (!isFront) live.release()
        // The screen went dark over the small window, then came back: no other screen than that of the TV opens a channel by itself.
        else if (small.value) live.reopen()
    }

    /** The activity in front: one that finishes may be stopped once the next one is there already. */
    private var host: Any? = null

    /** The activity [by] is in front. */
    fun cameInFront(by: Any) {
        host = by
        inFront(true)
    }

    /** It no longer is. */
    fun wentBehind(by: Any) {
        if (host !== by) return
        host = null
        inFront(false)
    }

    /**
     * The viewer is gone, or asked to leave, and the system keeps the app on the screen: it is left all the same. Nothing plays by itself any
     * more, and what the PIN opened is locked.
     */
    fun leftOnTheScreen() {
        left.update { it + 1 }
        val isOpenedByThePin = showsWhatThePinOpened.value
        live.session?.takeIf { !it.state.value.paused }?.togglePause()
        if (data.viewers.current.value?.adults != null) {
            live.lock(ordinary = mayStayOver.value, staysPaused = true)
            data.viewers.hideAdults()
        } else if (isOpenedByThePin) {
            live.release()
        }
    }

    /** The viewer asks for a channel, be it the one that is about to play: it goes at once. */
    fun playsNow() = opening.skip()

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
        val viewer = data.viewers.current.value ?: return
        if (!isSmall || (viewer.adults == null && viewer.profile.ratingCap == null)) return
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

    /**
     * The viewer is done, or gone: what plays stops, the app goes behind and its small window closes. Back with nothing left to close asks for
     * it, and so may whatever stops a channel nobody watches any more. Set by the activity.
     */
    var leave: () -> Unit = {}

    /** What the viewer asks from the small window, on the channel that plays. */
    internal fun pauseOrPlay() {
        touches.touch()
        live.session?.togglePause()
    }

    private companion object {
        const val LOG_TAG = "QorvelMobile"

        /** As on the TV: how long a channel plays before it is one the viewer watched, then how often its time is written. */
        val WATCHED_FROM = 5.seconds
        val TOLD_EVERY = 1.minutes

        /** In the cache of the app, the logos of the channels. */
        const val LOGO_FOLDER = "logos"

        /** The level the hardware gives, as on the TV. What the policy does not read is not measured. */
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
