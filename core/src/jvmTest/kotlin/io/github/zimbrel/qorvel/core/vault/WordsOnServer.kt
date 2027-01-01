package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.rig.RIG_CREATION_CODE
import io.github.zimbrel.qorvel.server.RunningServer
import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpRecoveryStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.nio.ByteBuffer
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Devices that reach the real server with the 24 words. Fictive words and tokens only. */
internal abstract class WordsOnServer {
    protected val data = Files.createTempDirectory("qorvel-words-")
    private val server: RunningServer = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = data, creationCode = RIG_CREATION_CODE), host = "127.0.0.1")
    protected val base = "http://127.0.0.1:${runBlocking { server.port() }}"
    protected val client = HttpClient(OkHttp)
    protected val real = HttpRecoveryStorage(client, base)
    protected val clock = SettableClock(Clock.System.now())
    private val ticking = thread(isDaemon = true) {
        while (true) {
            clock.instant = Clock.System.now()
            Thread.sleep(50)
        }
    }
    private val drivers = mutableListOf<app.cash.sqldelight.db.SqlDriver>()

    @AfterTest
    fun stop() {
        ticking.interrupt()
        client.close()
        server.stop()
        drivers.forEach { it.close() }
        data.toFile().deleteRecursively()
    }

    protected fun run(body: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(120_000) { body() } }

    /** One thread at a time: a database in memory has a single connection, where two transactions would be nested. */
    protected suspend fun device(id: String, name: String) = JournalBench.launch(inMemoryDriver().also { drivers += it }, clock, Dispatchers.IO.limitedParallelism(1), id, name)

    protected suspend fun reading(device: JournalBench, words: String, storage: RecoveryStorage = real, isInPlace: Boolean = false) =
        JoinByWords(device.database, device.household, clock, Dispatchers.IO).read(storage, base, words, isInPlace)

    protected suspend fun read(device: JournalBench, words: String, storage: RecoveryStorage = real, isInPlace: Boolean = false) =
        assertIs<JoinReading.Found>(reading(device, words, storage, isInPlace)).vault

    protected suspend fun tablet() = device("00000000-0000-4000-8000-0000000000d4", "Bedroom")

    protected suspend fun JoinableVault.joinWithout(vararg names: String) =
        use { it.join(DeviceDescription("Bedroom", "fire-tv"), it.devices.filter { device -> device.name in names }.map { device -> device.id }.toSet()) }

    protected suspend fun JournalBench.name(channel: String, name: String) {
        overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()
    }

    protected suspend fun JournalBench.nameOf(channel: String) = overlay.read("channel_meta/S/$channel")["name"]?.value

    /**
     * What the storage takes for a keyring, and no device does: it follows [previous], and names whoever put it there. The first byte of its envelopes, that the
     * storage does not look at, may claim another format. With [ofNewKey] it says a new vault key.
     */
    protected fun noise(vault: String, previous: ByteArray, recipients: List<String>, envelopeFormat: Int = 1, ofNewKey: Boolean = false): ByteArray {
        val before = ByteBuffer.wrap(previous)
        val privatePart = 272
        return ByteBuffer.allocate(59 + 121 * recipients.size + 24 + 4 + privatePart + 64).apply {
            put(1)
            put(vault.hexToByteArray())
            putInt(before.getInt(17) + 1)
            putInt(before.getInt(21) + if (ofNewKey) 1 else 0)
            put(sha256(previous))
            putShort(recipients.size.toShort())
            recipients.forEach { put(it.hexToByteArray()).put(envelopeFormat.toByte()).put(Random.nextBytes(104)) }
            put(Random.nextBytes(24))
            putInt(privatePart)
            put(Random.nextBytes(privatePart + 64))
        }.array()
    }

    /** Runs the exchange of [device] until it has sent and read all. */
    protected suspend fun CoroutineScope.settle(device: JournalBench, storage: HttpJournalStorage) {
        val engine = device.engine(storage)
        val job = launch { engine.run() }
        var calm = 0
        while (calm < 3) {
            calm = if (engine.state.value == SyncState.UP_TO_DATE && device.waiting().isEmpty()) calm + 1 else 0
            delay(300)
        }
        job.cancel()
        job.join()
    }

    /** [device] makes a snapshot of all it knows, and that is then all the storage has: the entries that a snapshot stands for are deleted 30 days later. */
    protected suspend fun CoroutineScope.leaveASnapshotAlone(device: JournalBench, storage: HttpJournalStorage) {
        settle(device, storage)
        device.sql("UPDATE snapshot_read SET entry_count = 100000")
        device.name("two", "Two")
        settle(device, storage)
        assertNotNull(storage.readSince(null, 1).snapshot)
        DriverManager.getConnection("jdbc:sqlite:${data.resolve("qorvel.db")}").use { database ->
            assertTrue(database.createStatement().use { it.executeUpdate("DELETE FROM entry") } > 0)
        }
    }

    protected suspend fun CoroutineScope.assertBothNamesReach(device: JournalBench, vault: String, token: String) {
        settle(device, HttpJournalStorage(client, base, vault, token))
        assertEquals(listOf("One", "Two").map { OverlayValue.Text(it) }, listOf("one", "two").map { device.nameOf(it) })
    }
}
