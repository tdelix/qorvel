package io.github.zimbrel.qorvel.ui

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.desktopStorageMayPass
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import java.io.File
import java.nio.file.Files
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.io.files.Path
import okhttp3.OkHttpClient

/** The data of the desktop apps on a database in a new folder, for the tests of the screens that stand on it. */
internal class TestAppData(val clock: Clock = Clock.System, inFront: MutableStateFlow<Boolean> = MutableStateFlow(true), mayUpdate: MutableStateFlow<Boolean> = MutableStateFlow(true), opened: (SqlDriver) -> SqlDriver = { it }) : AutoCloseable {
    val folder: File = Files.createTempDirectory("app-data-support").toFile()
    private val key = object : DeviceKey {
        private var stored: VaultCipher? = null
        override fun existing(): VaultCipher? = stored
        override fun create(): VaultCipher = AesGcmCipher.sessionKey().also { stored = it }
    }
    val warnings = mutableListOf<String>()

    /** The sources of each download the viewer asked for. */
    val refreshed = java.util.concurrent.CopyOnWriteArrayList<Set<String>>()
    val data = AppData(
        openDriver = { opened(DriverFactory(File(folder, "qorvel.db").path).createDriver()) },
        deviceKey = key,
        okHttp = OkHttpClient(),
        cacheFolder = Path(File(folder, "lists").also { it.mkdirs() }.path),
        ioDispatcher = Dispatchers.IO.limitedParallelism(1),
        clock = clock,
        appVersion = "1.0",
        storageMayPass = ::desktopStorageMayPass,
        inFront = inFront,
        mayUpdate = mayUpdate,
        warn = { synchronized(warnings) { warnings += it } },
        refreshing = { sources, download -> refreshed += sources; download() },
    )

    override fun close() {
        data.close()
        folder.deleteRecursively()
    }
}
