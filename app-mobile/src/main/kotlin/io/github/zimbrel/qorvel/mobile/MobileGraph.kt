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
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.SwitchingEngine
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.ui.AppData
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

    /** At each opening, what is late is refreshed before the first channel, for a short time. */
    private val opening: OpeningTurn = OpeningTurn(scope, { data.openingRefreshes.begin() }, { data.openingRefreshes.settled(it) })

    /** What plays leaves its connection to a refresh of its source the viewer asks for. */
    private val aside: AsideForRefresh = AsideForRefresh(scope, { live.session }, { data.beforePlaying() })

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
            aside.before(channel)
            // Said before the address is asked for: no refresh starts any more.
            data.priority.plays.first { it }
            // Before the address: a portal opens a session for it, and no stream is open beside it.
            data.beforePlaying()
            data.playbackItem(channel)
        },
        whilePlaying = { opening.over(); data.whilePlaying() },
        replayOf = { channel, slot, seen -> opening.skip(); aside.before(channel); data.replayItem(channel, slot, seen) },
    )

    /** Media3 first; libVLC only for what Media3 cannot read and once the viewer asks for it. Both share the one gate of the streams. */
    private fun engine(): PlaybackEngine<Surface> = SwitchingEngine(
        Media3PlaybackEngine(application, okHttp, data.net.defaultUserAgent, data.streamGate),
        { LibVlcPlaybackEngine(application, okHttp, data.net.defaultUserAgent, data.streamGate) },
    )

    /** The app came in front, or went behind another: what plays stops at once, and the refreshes stop with it. */
    fun inFront(isFront: Boolean) {
        front.value = isFront
        if (isFront) opening.opened() else opening.left()
        if (!isFront) live.release()
    }

    /** The viewer asks for a channel, be it the one that is about to play: it goes at once. */
    fun asked() = opening.skip()

    /** Back, with nothing left to close: the app goes behind. Set by the activity. */
    var leave: () -> Unit = {}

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
