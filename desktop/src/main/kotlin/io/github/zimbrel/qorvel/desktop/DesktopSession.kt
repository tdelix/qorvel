package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingForm
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.desktopStorageMayPass
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logos
import io.github.zimbrel.qorvel.tv.logo.logosOf
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.DesktopClipboard
import io.github.zimbrel.qorvel.ui.ChannelLogos
import io.github.zimbrel.qorvel.ui.DamagedCopies
import io.github.zimbrel.qorvel.ui.movies.MoviePosters
import io.github.zimbrel.qorvel.ui.movies.posterBudget
import io.github.zimbrel.qorvel.ui.movies.posterGate
import io.github.zimbrel.qorvel.ui.vault.FileBackupFolders
import io.github.zimbrel.qorvel.ui.vault.networkChanges
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path as IoPath
import okhttp3.OkHttpClient

/**
 * What the PC keeps while its window is open: the database and the key in the folder of [instance], the data of the app over them. Closing
 * it stops every request, every refresh and every thread of the network: nothing runs once the window is gone.
 *
 * @param instance held by this process alone, and so the only one that opens, moves or writes any of it.
 * @param warn what is told of a failure: names, never what a source holds.
 * @param keyring where the key goes when it can; none unless one is given, so that no test reaches that of whoever runs it.
 * @param engineIn makes the engine of what plays; a [NoEngine] where this PC has none, which the window then says of each channel.
 * @param scope the thread of the windows, until this is closed.
 * @param offersVault whether the settings offer the vault of the household; the tests alone say otherwise than the app.
 * @param elapsed as [DesktopPlaying] has it.
 */
class DesktopSession(
    instance: OnlyInstance,
    build: BuildDate,
    warn: (String) -> Unit = {},
    private val okHttp: OkHttpClient = OkHttpClient(),
    keyring: Keyring = NoKeyring,
    clock: Clock = Clock.System,
    engineIn: (AppData) -> PlaybackEngine<PictureOutput> = { NoEngine() },
    private val scope: CoroutineScope = MainScope(),
    offersVault: Boolean = IS_VAULT_OFFERED,
    elapsed: () -> Duration = ::sinceStart,
) : AutoCloseable {
    val folder: Path = instance.folder

    private val front = MutableStateFlow(true)
    private var isShown = false
    private var isAsleep = false

    /** Whether the window shows, somebody watching, on a computer that is awake: nothing is asked of a provider, nothing plays, otherwise, nor while it asks who watches. */
    val inFront: StateFlow<Boolean> = front

    /** The channel or the movie in the window, and what stops it. */
    val playing: DesktopPlaying = DesktopPlaying(scope, { data }, engineIn, elapsed)

    /** The language of the device, as the app starts: a profile may then have the process in another. */
    val deviceLocale: Locale = Locale.getDefault()

    val key = KeyringDeviceKey(folder, keyring)

    val keyNotice = KeyNotice(folder.resolve(KEY_NOTICE_FILE))

    val windowMemory = WindowMemory(folder.resolve(WINDOW_FILE))

    val data: AppData = AppData(
        openDriver = { DriverFactory(folder.resolve(DATABASE_FILE).toString(), warn).createDriver() },
        deviceKey = key,
        okHttp = okHttp,
        cacheFolder = IoPath(Files.createDirectories(folder.resolve("lists")).toString()),
        // One thread at a time: two connections of the file never write together.
        ioDispatcher = Dispatchers.IO.limitedParallelism(1),
        clock = clock,
        appVersion = build.version,
        storageMayPass = ::desktopStorageMayPass,
        inFront = inFront,
        mayUpdate = playing.mayUpdate,
        deviceLanguages = { listOf(deviceLocale.toLanguageTag()) },
        freeSpace = { folder.toFile().usableSpace },
        warn = warn,
        buildTime = build.time,
        refreshing = playing::refreshing,
        onSourceDeleted = playing::forget,
        onSourceMerging = playing::leave,
        setDatabaseAside = { DriverFactory(folder.resolve(DATABASE_FILE).toString()).setAside() },
        damagedCopies = DriverFactory(folder.resolve(DATABASE_FILE).toString()).let { DamagedCopies(it::copy, it::deleteCopy) },
        seenInHousehold = if (offersVault) { { seenInHousehold() } } else null,
        backupFolders = { settings, io -> FileBackupFolders(folder.resolve(BACKUP_FOLDER).toFile(), settings, io, Dispatchers.IO) },
        networkChanges = networkChanges(),
        deviceCard = { DeviceCard(System.getProperty("os.name") ?: "PC", build.version, DeviceSettingForm.OF_A_COMPUTER) },
        onIdleStopFromElsewhere = { playing.touches.touch() },
        clipboard = DesktopClipboard(Dispatchers.IO),
        screens = scope,
    )

    /** The logos and the posters, as the phone has them, at the one level of a PC: each kept in a folder of its own. */
    private val pictures = listOf(
        logosOf(data.net, Dispatchers.IO, folder.resolve(LOGO_FOLDER).toFile()),
        logosOf(data.net, Dispatchers.IO, folder.resolve(POSTER_FOLDER).toFile(), ::posterBudget, posterGate(data.onceClosed)),
    )

    val logos: ChannelLogos = ChannelLogos(data::logoUrl, { loaderOf(pictures[0]) }, data.logoChanges)

    /** Asked for while nothing plays only. */
    val posters: MoviePosters = MoviePosters(data.movieData::posterUrl) { loaderOf(pictures[1]) }

    private suspend fun loaderOf(all: Logos): LogoLoader = withContext(Dispatchers.IO) { all.at(RenderLevel.STANDARD) }

    init {
        playing.start()
        scope.launch { data.viewers.nobody.collect { if (isShown && front.value != isWatched()) follow() } }
    }

    /** The window shows, or is minimised. On the thread of the windows, as [close]. */
    fun inFront(isFront: Boolean) {
        isShown = isFront
        if (!isAsleep) follow()
    }

    /** The computer goes to sleep, or woke: as the window that is minimised, then shown again. On the same thread. */
    fun asleep(sleeps: Boolean) {
        if (isAsleep == sleeps) return
        isAsleep = sleeps
        if (isShown) follow()
    }

    private fun isWatched() = isShown && !isAsleep && data.viewers.nobody.value == null

    private fun follow() {
        val isWatched = isWatched()
        if (front.value && !isWatched) playing.opensOn.leaves()
        if (!front.value && isWatched) playing.opensOn.comesBack()
        front.value = isWatched
        playing.inFront(front.value)
    }

    /** The stream first: nothing is left open once the window is gone. */
    override fun close() {
        // The window may draw itself once more: it opens the channel again where it shows.
        if (front.value) playing.opensOn.leaves()
        front.value = false
        playing.release()
        scope.cancel()
        data.close()
        pictures.forEach(Logos::close)
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    /** Waits, once this is closed and [atMost] that long, for what was still to be written: where a movie stopped. Not on the thread of the windows, which writes it. */
    fun awaitWrites(atMost: Duration) {
        runBlocking { withTimeoutOrNull(atMost) { scope.coroutineContext.job.join() } }
    }

    companion object {
        const val DATABASE_FILE = "qorvel.db"
        const val LOGO_FOLDER = "logos"
        const val POSTER_FOLDER = "posters"
        const val BACKUP_FOLDER = "backups"
        const val KEY_NOTICE_FILE = "device.key.told"
        const val WINDOW_FILE = "window.properties"
    }
}
