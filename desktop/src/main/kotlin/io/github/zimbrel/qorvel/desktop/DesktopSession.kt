package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.desktopStorageMayPass
import io.github.zimbrel.qorvel.ui.AppData
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.io.files.Path as IoPath
import okhttp3.OkHttpClient

/**
 * What the PC keeps while its window is open: the database and the key in [folder], the data of the app over them. Closing it stops every
 * request, every refresh and every thread of the network: nothing runs once the window is gone.
 *
 * @param warn what is told of a failure: names, never what a source holds.
 */
class DesktopSession(val folder: Path, build: BuildDate, warn: (String) -> Unit = {}, private val okHttp: OkHttpClient = OkHttpClient()) : AutoCloseable {
    /** Whether the window shows: nothing is asked of a provider while it is minimised. */
    val inFront = MutableStateFlow(true)

    val key = FileDeviceKey(folder.resolve(KEY_FILE))

    val windowMemory = WindowMemory(folder.resolve(WINDOW_FILE))

    private val use = DataUse(Files.createDirectories(folder).resolve(LOCK_FILE))

    val data: AppData = Files.createDirectories(folder).let {
        AppData(
            openDriver = { DriverFactory(folder.resolve(DATABASE_FILE).toString(), warn).createDriver() },
            deviceKey = key,
            okHttp = okHttp,
            cacheFolder = IoPath(Files.createDirectories(folder.resolve("lists")).toString()),
            // One thread at a time: two connections of the file never write together.
            ioDispatcher = Dispatchers.IO.limitedParallelism(1),
            clock = Clock.System,
            appVersion = build.version,
            storageMayPass = ::desktopStorageMayPass,
            inFront = inFront,
            mayUpdate = inFront,
            deviceLanguages = { listOf(Locale.getDefault().toLanguageTag()) },
            freeSpace = { folder.toFile().usableSpace },
            warn = warn,
            buildTime = build.time,
            setDatabaseAside = { use.alone { DriverFactory(folder.resolve(DATABASE_FILE).toString()).setAside() } },
        )
    }

    override fun close() {
        data.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
        use.close()
    }

    companion object {
        const val DATABASE_FILE = "qorvel.db"
        const val KEY_FILE = "device.key"
        const val LOCK_FILE = "qorvel.lock"
        const val WINDOW_FILE = "window.properties"
    }
}
