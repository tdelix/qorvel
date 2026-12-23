package io.github.zimbrel.qorvel.mobile

import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.util.Log
import android.view.Surface
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.KeystoreCipher
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.SwitchingEngine
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.live.ZapRing
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

    /** At each opening, what is late is refreshed before the first channel, for a short time. */
    private val opening: OpeningTurn = OpeningTurn(scope, { data.openingRefreshes.begin() }, { data.openingRefreshes.settled(it) })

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
        freeSpace = { application.filesDir.usableSpace },
        warn = { Log.w(LOG_TAG, it) },
        buildTime = Instant.fromEpochSeconds(MobileBuildInfo.BUILD_TIME_EPOCH_SECONDS),
        refreshing = { sources, download -> aside.during(sources, download) },
        onSourceDeleted = { id -> scope.launch { live.forget(id) } },
    )

    /** The live screen's engine and session, closed whenever the app goes behind another. */
    val live = MobileLive(
        scope,
        engineFactory = { engineIn?.invoke(application, okHttp, data) ?: engine() },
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
    )

    /** Before the address of [channel] is asked for, live or seen again: nothing of its provider is open beside it. */
    private suspend fun alone(channel: Channel) {
        aside.before(channel)
        // Said before the address is asked for: no refresh starts any more.
        data.priority.plays.first { it }
        // Before the address: a portal opens a session for it.
        data.beforePlaying()
    }

    /** Media3 first; libVLC only for what Media3 cannot read and once the viewer asks for it. Both share the one gate of the streams. */
    private fun engine(): PlaybackEngine<Surface> = SwitchingEngine(
        Media3PlaybackEngine(application, okHttp, data.net.defaultUserAgent, data.streamGate),
        { LibVlcPlaybackEngine(application, okHttp, data.net.defaultUserAgent, data.streamGate) },
    )

    /** The group the next and the previous channels are found in, on every screen and in the small window. */
    val zaps = ZapRing()

    /** The app came in front, or went behind another: what plays stops at once, and the refreshes stop with it. */
    fun inFront(isFront: Boolean) {
        front.value = isFront
        if (isFront) opening.opened() else opening.left()
        if (!isFront) live.release()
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

    /** The picture went into the small window of the system, or came back from it: what plays is left as it is. */
    fun inSmallWindow(isSmall: Boolean) {
        small.value = isSmall
        opening.alone(isSmall)
    }

    /**
     * The viewer is done, or gone: what plays stops, the app goes behind and its small window closes. Back with nothing left to close asks for
     * it, and so may whatever stops a channel nobody watches any more. Set by the activity.
     */
    var leave: () -> Unit = {}

    /** What the viewer asks from the small window, on the channel that plays. */
    internal fun asked(command: SmallWindowCommand) {
        val session = live.session ?: return
        when (command) {
            SmallWindowCommand.PREVIOUS -> session.zap(forward = false)
            SmallWindowCommand.PLAY_PAUSE -> session.togglePause()
            SmallWindowCommand.NEXT -> session.zap(forward = true)
        }
    }

    private companion object {
        const val LOG_TAG = "QorvelMobile"

        fun appVersion(context: Context): String = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

        /** Whether a failure of the Android database may pass (locked, busy), and not stay (damaged, full). */
        fun storageMayPass(failure: Throwable): Boolean {
            val causes = generateSequence(failure) { it.cause }
            return causes.any { it is SQLiteException } && causes.none { it is SQLiteDatabaseCorruptException || it is SQLiteFullException }
        }
    }
}
