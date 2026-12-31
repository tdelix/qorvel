package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.sync.CreateResult
import io.github.zimbrel.qorvel.server.sync.FailureLimiter
import io.github.zimbrel.qorvel.server.sync.SyncDatabase
import io.github.zimbrel.qorvel.server.sync.SyncService
import io.github.zimbrel.qorvel.server.sync.SyncStore as ServerStore
import io.github.zimbrel.qorvel.server.sync.encodeBase64Url
import io.github.zimbrel.qorvel.server.sync.newToken
import io.github.zimbrel.qorvel.server.sync.sha256
import io.github.zimbrel.qorvel.server.qorvelServer
import io.github.zimbrel.qorvel.spec.store.Sealed
import io.ktor.server.testing.TestApplication
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** A clock that only moves when told to. */
class ManualClock(private var now: Long = 1_800_000_000_000L) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = Instant.ofEpochMilli(now)

    fun advance(by: Duration) {
        now += by.toMillis()
    }
}

/** The real server of the Docker image in the test host of Ktor, with one vault whose first keyring is in force. */
class TestServer(folder: Path, heartbeatMillis: Long = 25_000, quotaBytes: Long = SyncService.DEFAULT_QUOTA_BYTES) {
    val clock = ManualClock()
    private val database = SyncDatabase.open(folder)
    val store = ServerStore(database.database, clock)
    val service = SyncService(store, sha256("code".toByteArray()), FailureLimiter(10, 60_000), quotaBytes = quotaBytes, heartbeatMillis = heartbeatMillis, mailboxes = io.github.zimbrel.qorvel.server.sync.Mailboxes(clock))
    val vault = Sealed.id()
    val device = Sealed.id()
    val first = Sealed.keyring(vault, 1)
    private val random = SecureRandom()
    private val deviceTokenBytes = newToken(random)
    val deviceToken = encodeBase64Url(deviceTokenBytes)

    private val application = TestApplication { application { qorvelServer(setOf(ServerModule.Sync), sync = service) } }

    init {
        check(store.createVault(vault, device, sha256(newToken(random)), first, 1, sha256(deviceTokenBytes)) == CreateResult.Created)
        runBlocking { application.start() }
    }

    val client get() = application.client

    fun store(token: String = deviceToken, idleTimeoutMillis: Long = 70_000, reconnectMillis: Long = 2_000) =
        HttpSyncStore(client, "http://localhost", vault, token, idleTimeoutMillis, reconnectMillis, maxReconnectMillis = reconnectMillis * 4)

    suspend fun stop() {
        application.stop()
        // Open, it would hold the room of its files once they are deleted.
        database.close()
    }
}

/** The servers of one test, each on a new folder: stopped, and their folders deleted, at its end whether it passed or not. */
class TestServers : ExternalResource() {
    private val folders = mutableListOf<Path>()
    private val servers = mutableListOf<TestServer>()

    operator fun invoke(heartbeatMillis: Long = 25_000, quotaBytes: Long = SyncService.DEFAULT_QUOTA_BYTES): TestServer =
        TestServer(Files.createTempDirectory("qorvel-client-test").also(folders::add), heartbeatMillis, quotaBytes).also(servers::add)

    override fun after() = try {
        runBlocking { servers.forEach { it.stop() } }
    } finally {
        folders.forEach { it.toFile().deleteRecursively() }
    }
}
