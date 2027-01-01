package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingForm
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.desktopStorageMayPass
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.WhoWatches
import io.github.zimbrel.qorvel.core.profile.WhoWatchesStore
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logos
import io.github.zimbrel.qorvel.tv.logo.logosOf
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.AppJournal
import io.github.zimbrel.qorvel.ui.DesktopClipboard
import io.github.zimbrel.qorvel.ui.ChannelLogos
import io.github.zimbrel.qorvel.ui.DamagedCopies
import io.github.zimbrel.qorvel.ui.movies.MoviePosters
import io.github.zimbrel.qorvel.ui.movies.posterBudget
import io.github.zimbrel.qorvel.ui.movies.posterGate
import io.github.zimbrel.qorvel.ui.settings.ChannelExport
import io.github.zimbrel.qorvel.ui.settings.CrashReportExport
import io.github.zimbrel.qorvel.ui.vault.FileBackupFolders
import io.github.zimbrel.qorvel.ui.vault.networkChanges
import io.github.zimbrel.qorvel.ui.vault.pickFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
 * @param pick asks the viewer for a folder, under the title it is given.
 */
class DesktopSession(
    instance: OnlyInstance,
    build: BuildDate,
    warn: (String) -> Unit = {},
    private val okHttp: OkHttpClient = OkHttpClient(),
    keyring: Keyring = NoKeyring,
    private val clock: Clock = Clock.System,
    engineIn: (AppData) -> PlaybackEngine<PictureOutput> = { NoEngine() },
    private val scope: CoroutineScope = MainScope(),
    offersVault: Boolean = IS_VAULT_OFFERED,
    elapsed: () -> Duration = ::sinceStart,
    isListPerSource: Boolean = IS_LIST_PER_SOURCE,
    pick: (title: String) -> File? = ::pickFolder,
) : AutoCloseable {
    val folder: Path = instance.folder

    private val front = MutableStateFlow(true)
    private var isShown = false
    private var isAsleep = false

    /** Whether the window showed, on a computer that was awake, as it was looked at last. */
    private var isThere = false

    /** Whether the window was already opened, then whether somebody was already watching in it. */
    private var isOpened = false
    private var hasBegun = false

    /** Whether the window shows, somebody watching, on a computer that is awake: nothing is asked of a provider, nothing plays, otherwise, nor while it asks who watches. */
    val inFront: StateFlow<Boolean> = front

    /** The channel or the movie in the window, and what stops it. */
    val playing: DesktopPlaying = DesktopPlaying(scope, { data }, engineIn, elapsed)

    /** The language of the device, as the app starts: a profile may then have the process in another. */
    val deviceLocale: Locale = Locale.getDefault()

    val key = KeyringDeviceKey(folder, keyring)

    val keyNotice = KeyNotice(folder.resolve(KEY_NOTICE_FILE))

    val windowMemory = WindowMemory(folder.resolve(WINDOW_FILE))

    /** What the app writes of itself, kept in memory for a crash report. */
    val journal: AppJournal = AppJournal(clock, warn)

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
        warn = journal::warn,
        journal = journal,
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
        isListPerSource = isListPerSource,
        // Nothing is measured on a PC: it has what it always had, until its viewer chooses.
        automaticLevel = RenderLevel.STANDARD,
    )

    /** The logos and the posters, as the phone has them: each kept in a folder of its own. */
    private val pictures = listOf(
        logosOf(data.net, Dispatchers.IO, folder.resolve(LOGO_FOLDER).toFile()),
        logosOf(data.net, Dispatchers.IO, folder.resolve(POSTER_FOLDER).toFile(), ::posterBudget, posterGate(data.onceClosed)),
    )

    /** Made anew as the level of the device changes, which closes what loaded them: no screen is to keep it. */
    val logos: StateFlow<ChannelLogos> = atEachLevel { ChannelLogos(data::logoUrl, { loaderOf(pictures[0]) }, data.logoChanges) }

    /** As the logos, but asked for while nothing plays only. */
    val posters: StateFlow<MoviePosters> = atEachLevel { MoviePosters(data.movieData::posterUrl) { loaderOf(pictures[1]) } }

    private fun <T> atEachLevel(make: () -> T): StateFlow<T> = data.renderLevel().map { make() }.stateIn(scope, SharingStarted.Eagerly, make())

    private val savedChannels = SavedFile("qorvel-channels", ".csv", Dispatchers.IO, pick)
    private val savedCrashes = SavedFile("qorvel-crash", ".txt", Dispatchers.IO, pick)

    /** The list of the channels, for the settings; the folder it goes to is asked for under [title]. */
    fun channelExport(title: String): ChannelExport = ChannelExport({ pass -> data.exportChannels(pass, savedChannels::open) }, { savedChannels.save(title) }, savedChannels::savedAs)

    /** The reports of the crashes, saved as the list of the channels is, and nowhere without being asked. */
    fun crashExport(title: String): CrashReportExport =
        CrashReportExport(DesktopCrashes.reportsIn(folder), data::settingTheDevice, savedCrashes::open, { savedCrashes.save(title) }, savedCrashes::savedAs)

    /** The level the PC is used at, as it was read last; null before. */
    val lastRenderLevel: StateFlow<RenderLevel?> = data.renderLevel().stateIn(scope, SharingStarted.Eagerly, null)

    private val asksWho = MutableStateFlow<Boolean?>(null)

    /** Whether the app asks who watches, null until it is read. */
    val asksWhoWatches: StateFlow<Boolean?> = asksWho

    /** Who watches, asked before the screens: until it is answered, the window counts as minimised. */
    val who: WhoWatches = WhoWatches(
        scope, elapsed, asksWho,
        profiles = {
            val database = data.database.await()
            withContext(Dispatchers.IO) {
                asksWho.value = WhoWatchesStore(DeviceSettingStore(database, clock)).load()
                ProfileStore(database, clock).all().size
            }
        },
        isNobody = { data.viewers.nobody.value != null },
        onChange = ::tell,
    )

    /** From a child's profile, not without its [pass]. */
    fun askWhoWatches(isOn: Boolean, pass: PinPass?): Deferred<SettingEnd> = data.settingTheDevice(pass) {
        val settings = data.database.await().let { WhoWatchesStore(DeviceSettingStore(it, clock)) }
        settings.save(isOn)
        asksWho.value = settings.load()
        true
    }

    private suspend fun loaderOf(all: Logos): LogoLoader = withContext(Dispatchers.IO) { all.at(data.renderLevel().first()) }

    init {
        playing.start()
        scope.launch { data.viewers.nobody.collect { tell() } }
    }

    /** The window shows, or is minimised. On the thread of the windows, as [close]. */
    fun inFront(isFront: Boolean) {
        isShown = isFront
        follow()
    }

    /** The computer goes to sleep, or woke: as the window that is minimised, then shown again. On the same thread. */
    fun asleep(sleeps: Boolean) {
        if (isAsleep == sleeps) return
        isAsleep = sleeps
        follow()
    }

    private fun follow() {
        val was = isThere
        isThere = isShown && !isAsleep
        when {
            isThere == was -> Unit
            !isThere -> {
                who.left()
                if (!front.value) playing.departs()
            }
            isOpened -> who.back()
            // The window opens, be it minimised until then.
            else -> {
                isOpened = true
                who.opened()
            }
        }
        if (isOpened) tell() else front.value = false
    }

    /** Says whether somebody watches, once the window was opened: whoever is there may still be asked who it is. */
    private fun tell() {
        if (!isOpened) return
        val isWatched = isThere && who.isAsked.value == false && data.viewers.nobody.value == null
        if (!hasBegun) {
            // Nothing was open to be left.
            front.value = isWatched
            if (!isWatched) return
            hasBegun = true
        } else {
            if (front.value == isWatched) return
            if (isWatched) playing.opensOn.comesBack() else playing.opensOn.leaves()
            front.value = isWatched
        }
        playing.inFront(isWatched)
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
