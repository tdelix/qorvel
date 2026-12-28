package io.github.zimbrel.qorvel.server

import io.github.zimbrel.qorvel.server.sync.Backup
import io.github.zimbrel.qorvel.server.sync.CreationCode
import io.github.zimbrel.qorvel.server.sync.FailureLimiter
import io.github.zimbrel.qorvel.server.sync.RequestLimiter
import io.github.zimbrel.qorvel.server.sync.StorageLock
import io.github.zimbrel.qorvel.server.sync.SyncDatabase
import io.github.zimbrel.qorvel.server.sync.SyncService
import io.github.zimbrel.qorvel.server.sync.SyncStore
import io.github.zimbrel.qorvel.server.sync.TrustedProxies
import io.github.zimbrel.qorvel.server.sync.dropUnfinishedUploads
import io.github.zimbrel.qorvel.server.sync.renewIfCopy
import io.github.zimbrel.qorvel.server.sync.renewJournals
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.SecureRandom

private const val DEFAULT_PORT = 8080
private const val DEFAULT_DATA = "/data"
private const val WRONG_CODES = 10
private const val WRONG_CODES_WINDOW_MILLIS = 60_000L

/** Well within the ten seconds that `docker stop` leaves, and enough for a write on a slow disk. */
private const val SHUTDOWN_GRACE_MILLIS = 3_000L

/** What the environment says: `QORVEL_MODULES`, `QORVEL_PORT` (8080), `QORVEL_DATA` (/data), `QORVEL_CREATION_CODE` (12 characters at least; without it, `QORVEL_CREATION_CODE_FILE`, a file that holds it, and without that a code is drawn at the first start and written to `creation-code` in the data directory, mode 0600, never to the log), `QORVEL_QUOTA_MIB` (1024 per vault), `QORVEL_MAX_VAULTS` (20), `QORVEL_MIN_FREE_MIB` (512: what is to stay free on the disk of the data directory), `QORVEL_RATE_PER_MINUTE` (600 per device token), `QORVEL_TRUSTED_PROXIES` (none: addresses or ranges, separated by commas). */
class ServerConfig(
    val modules: Set<ServerModule>,
    val port: Int = DEFAULT_PORT,
    val dataDirectory: Path = Paths.get(DEFAULT_DATA),
    val creationCode: String? = null,
    val creationCodeFile: Path? = null,
    val quotaBytes: Long = SyncService.DEFAULT_QUOTA_BYTES,
    val deviceRatePerMinute: Int = SyncService.DEFAULT_DEVICE_PER_MINUTE,
    val trustedProxies: TrustedProxies = TrustedProxies.NONE,
    val maxVaults: Long = SyncService.DEFAULT_MAX_VAULTS,
    val reservedBytes: Long = SyncService.DEFAULT_RESERVED_BYTES,
) {
    companion object {
        fun fromEnvironment(env: Map<String, String>) = ServerConfig(
            modules = ServerModule.parse(env["QORVEL_MODULES"]),
            port = env["QORVEL_PORT"]?.toIntOrNull() ?: DEFAULT_PORT,
            dataDirectory = Paths.get(env["QORVEL_DATA"] ?: DEFAULT_DATA),
            creationCode = env["QORVEL_CREATION_CODE"],
            creationCodeFile = env["QORVEL_CREATION_CODE_FILE"]?.takeIf { it.isNotBlank() }?.let { Paths.get(it) },
            quotaBytes = (env["QORVEL_QUOTA_MIB"]?.toLongOrNull()?.takeIf { it > 0 } ?: (SyncService.DEFAULT_QUOTA_BYTES shr 20)) shl 20,
            deviceRatePerMinute = env["QORVEL_RATE_PER_MINUTE"]?.toIntOrNull()?.takeIf { it > 0 } ?: SyncService.DEFAULT_DEVICE_PER_MINUTE,
            trustedProxies = TrustedProxies.parse(env["QORVEL_TRUSTED_PROXIES"]),
            maxVaults = env["QORVEL_MAX_VAULTS"]?.toLongOrNull()?.takeIf { it > 0 } ?: SyncService.DEFAULT_MAX_VAULTS,
            reservedBytes = (env["QORVEL_MIN_FREE_MIB"]?.toLongOrNull()?.takeIf { it >= 0 } ?: (SyncService.DEFAULT_RESERVED_BYTES shr 20)) shl 20,
        )
    }
}

/** A running server and what to close with it. */
class RunningServer(val engine: EmbeddedServer<*, *>, private val database: SyncDatabase?, private val lock: AutoCloseable?) {
    /** The port really bound (useful when the configuration asked for 0). */
    suspend fun port(): Int = engine.engine.resolvedConnectors().first().port

    /** The requests under way have [graceMillis] to end. A connection that stays open, even idle, makes it last all of that. */
    fun stop(graceMillis: Long = 500) {
        engine.stop(gracePeriodMillis = graceMillis, timeoutMillis = graceMillis + 1_500)
        database?.close()
        lock?.close()
    }
}

/** Opens what the modules need, then starts the server on [host]. Refused while another server, or a restore, has the storage. */
fun startServer(config: ServerConfig, host: String = "0.0.0.0", wait: Boolean = false): RunningServer {
    val lock = if (ServerModule.Sync in config.modules) {
        checkNotNull(StorageLock.take(config.dataDirectory)) { "Another server, or a restore, is at work on ${config.dataDirectory}" }
    } else {
        null
    }
    try {
        return startServer(config, host, wait, lock)
    } catch (e: Throwable) {
        lock?.close()
        throw e
    }
}

private fun startServer(config: ServerConfig, host: String, wait: Boolean, lock: AutoCloseable?): RunningServer {
    val database = if (ServerModule.Sync in config.modules) SyncDatabase.open(config.dataDirectory) else null
    val sync = database?.let {
        val store = SyncStore(it.database)
        store.renewIfCopy()
        // The sendings under way when the last server stopped are dead: their room is not to count for ever.
        store.dropUnfinishedUploads()
        val hash = CreationCode.resolve(
            config.creationCode,
            config.creationCodeFile,
            store,
            LoggerFactory.getLogger("qorvel.setup"),
            SecureRandom(),
            config.dataDirectory.resolve(CreationCode.FILE_NAME),
        )
        SyncService(
            store,
            hash,
            FailureLimiter(WRONG_CODES, WRONG_CODES_WINDOW_MILLIS),
            deviceRate = RequestLimiter(config.deviceRatePerMinute, 60_000),
            proxies = config.trustedProxies,
            quotaBytes = config.quotaBytes,
            freeBytes = { Files.getFileStore(config.dataDirectory).usableSpace },
            reservedBytes = config.reservedBytes,
            maxVaults = config.maxVaults,
        )
    }
    if (sync != null && config.trustedProxies.isEmpty) {
        LoggerFactory.getLogger("qorvel.setup").warn("QORVEL_TRUSTED_PROXIES is not set: behind a proxy, every visitor counts as one address, and shares its limits")
    }
    val engine = embeddedServer(CIO, port = config.port, host = host) { qorvelServer(config.modules, sync = sync) }
    engine.start(wait = wait)
    return RunningServer(engine, database, lock)
}

/**
 * Runs the server, or one of its commands: `backup <file>` copies the database of the data directory, the server running or not; `restore <file>`, the server stopped, puts a
 * copy back; `restored`, the server stopped too, is for a copy that was put back by hand and that `backup` did not write.
 *
 * Stops on SIGTERM as `docker stop` sends it: the requests under way end, then the database is closed, its log written back.
 */
fun main(args: Array<String>) {
    val config = ServerConfig.fromEnvironment(System.getenv())
    if (args.isNotEmpty()) return runCommand(args.toList(), config.dataDirectory)
    // Ktor stops the server as well when the process ends, and leaves the requests one second: only the stop below is to do it.
    System.setProperty("io.ktor.server.engine.ShutdownHook", "false")
    val running = startServer(config)
    Runtime.getRuntime().addShutdownHook(Thread({ running.stop(SHUTDOWN_GRACE_MILLIS) }, "qorvel-shutdown"))
    Thread.currentThread().join()
}

/** Does [body] while no server, and no other command that changes the storage, is at work on [dataDirectory]. */
private fun <T> alone(dataDirectory: Path, body: () -> T): T {
    val lock = checkNotNull(StorageLock.take(dataDirectory)) { "A server, or another command, is at work on $dataDirectory: stop it first. Nothing was changed" }
    return lock.use { body() }
}

internal fun runCommand(args: List<String>, dataDirectory: Path) {
    when {
        args.size == 2 && args[0] == "backup" -> Backup.write(dataDirectory, Paths.get(args[1]))
        args.size == 2 && args[0] == "restore" -> {
            val done = alone(dataDirectory) { Backup.restore(dataDirectory, Paths.get(args[1])) }
            println("${args[1]} is in place.")
            done.aside?.let { println("What was there is in $it: delete it once all is well.") }
            if (done.isCodeAside) println("The creation code is that of the copy: its file is not here, set QORVEL_CREATION_CODE for another.")
        }
        args == listOf("restored") -> alone(dataDirectory) { SyncDatabase.open(dataDirectory).use { SyncStore(it.database).renewJournals() } }
        else -> throw IllegalArgumentException("Unknown command. There are: backup <file>, restore <file>, restored")
    }
}
