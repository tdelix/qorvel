package io.github.zimbrel.qorvel.ui

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import io.github.zimbrel.qorvel.core.backup.FolderCalls
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.desktopStorageMayPass
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.ui.vault.FileBackupFolders
import java.io.File
import java.nio.file.Files
import java.sql.SQLException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.io.files.Path
import okhttp3.OkHttpClient

/** The data of the desktop apps on a database in a new folder, or on that of [former], closed since, for the tests of the screens that stand on it. */
internal class TestAppData(val clock: Clock = Clock.System, inFront: MutableStateFlow<Boolean> = MutableStateFlow(true), mayUpdate: MutableStateFlow<Boolean> = MutableStateFlow(true), deviceLanguages: () -> List<String> = { emptyList() }, damagedCopies: DamagedCopies? = null, opened: (SqlDriver) -> SqlDriver = { it }, former: TestAppData? = null, automaticLevel: RenderLevel? = null, seenInHousehold: (() -> DeviceDescription)? = null, pickedFolder: () -> File? = { null }, deviceCard: DeviceCard? = null, onIdleStopFromElsewhere: () -> Unit = {}, isKeyInFile: Boolean = false, networkChanges: Flow<Unit> = emptyFlow(), storageTime: TimeSource = TimeSource.Monotonic, elapsed: () -> Duration = { System.nanoTime().nanoseconds }, clipboard: SecretClipboard? = null, screens: CoroutineScope? = null, isListPerSource: Boolean = IS_LIST_PER_SOURCE, journal: AppJournal? = null) : AutoCloseable {
    @Volatile
    var freeSpace = Long.MAX_VALUE

    @Volatile
    var setsAside = 0

    /** The statements the database refuses, as a locked one does. */
    @Volatile
    var refuses: (sql: String) -> Boolean = { false }

    val folder: File = former?.folder ?: Files.createTempDirectory("app-data-support").toFile()
    private val key: DeviceKey = former?.key ?: object : DeviceKey {
        private var stored: VaultCipher? = null
        override val isInFile = isKeyInFile
        override fun existing(): VaultCipher? = stored
        override fun create(): VaultCipher = AesGcmCipher.sessionKey().also { stored = it }
    }
    val okHttp = OkHttpClient()
    val warnings = mutableListOf<String>()

    /** The sources of each download the viewer asked for. */
    val refreshed = java.util.concurrent.CopyOnWriteArrayList<Set<String>>()

    /** The sources told to be gone for good, and those about to be merged. */
    val deleted = java.util.concurrent.CopyOnWriteArrayList<String>()
    val merging = java.util.concurrent.CopyOnWriteArrayList<String>()
    val data = AppData(
        openDriver = { RefusingDriver(opened(DriverFactory(File(folder, "qorvel.db").path).createDriver())) { refuses(it) } },
        deviceKey = key,
        okHttp = okHttp,
        cacheFolder = Path(File(folder, "lists").also { it.mkdirs() }.path),
        ioDispatcher = Dispatchers.IO.limitedParallelism(1),
        clock = clock,
        appVersion = "1.0",
        storageMayPass = ::desktopStorageMayPass,
        inFront = inFront,
        mayUpdate = mayUpdate,
        deviceLanguages = deviceLanguages,
        damagedCopies = damagedCopies,
        warn = { synchronized(warnings) { warnings += it } },
        refreshing = { sources, download -> refreshed += sources; download() },
        onSourceDeleted = { deleted += it },
        onSourceMerging = { merging += it },
        freeSpace = { freeSpace },
        setDatabaseAside = { setsAside++; File(folder, "qorvel.db").renameTo(File(folder, "aside.db")) },
        automaticLevel = automaticLevel,
        seenInHousehold = seenInHousehold,
        backupFolders = { settings, io -> FileBackupFolders(File(folder, "backups"), settings, io, FolderCalls(Dispatchers.IO.limitedParallelism(FolderCalls.THREADS))) { pickedFolder() } },
        deviceCard = deviceCard?.let { { it } },
        onIdleStopFromElsewhere = onIdleStopFromElsewhere,
        networkChanges = networkChanges,
        storageTime = storageTime,
        elapsed = elapsed,
        clipboard = clipboard,
        screens = screens,
        isListPerSource = isListPerSource,
        journal = journal,
    )

    override fun close() {
        data.close()
        folder.deleteRecursively()
    }
}

private class RefusingDriver(private val delegate: SqlDriver, private val refuses: (String) -> Boolean) : SqlDriver by delegate {
    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> =
        tried(sql) { delegate.execute(identifier, sql, parameters, binders) }

    override fun <R> executeQuery(identifier: Int?, sql: String, mapper: (SqlCursor) -> QueryResult<R>, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<R> =
        tried(sql) { delegate.executeQuery(identifier, sql, mapper, parameters, binders) }

    private fun <T> tried(sql: String, run: () -> T): T = if (refuses(sql)) throw SQLException("[SQLITE_BUSY] The database file is locked") else run()
}
