package io.github.zimbrel.qorvel.core.vault

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.PHONE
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
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A vault made on a device goes on the real server, for another one to join it there. Fictive words, code and tokens only. */
class VaultOnStorageTest {
    private val data = Files.createTempDirectory("qorvel-put-")
    private val server: RunningServer = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = data, creationCode = RIG_CREATION_CODE), host = "127.0.0.1")
    private val base = "http://127.0.0.1:${runBlocking { server.port() }}"
    private val client = HttpClient(OkHttp)
    private val clock = SettableClock(Clock.System.now())
    private val drivers = mutableListOf<SqlDriver>()
    private val storage = HttpRecoveryStorage(client, base)

    @AfterTest
    fun stop() {
        client.close()
        server.stop()
        drivers.forEach { it.close() }
        data.toFile().deleteRecursively()
    }

    private fun run(body: suspend () -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(60_000) { body() } }

    private suspend fun device(id: String = DEVICE, name: String = "Living room") = JournalBench.launch(inMemoryDriver().also { drivers += it }, clock, Dispatchers.IO, id, name)

    private suspend fun JournalBench.put(words: String, code: String = RIG_CREATION_CODE, origin: String = base, storage: CreationStorage = this@VaultOnStorageTest.storage) =
        VaultOnStorage(household, Dispatchers.IO).put(storage, origin, code, words)

    private suspend fun JournalBench.read(words: String, isInPlace: Boolean = false, origin: String = base) =
        JoinByWords(database, household, clock, Dispatchers.IO).read(HttpRecoveryStorage(client, origin), origin, words, isInPlace)

    /** A vault whose keyring in force is signed by the device that let another one in, with that other one and the words. */
    private suspend fun letIn(): Triple<JournalBench, JournalBench, String> {
        val tv = device()
        val words = tv.makeVault()
        val bedroom = device(PHONE, "Bedroom")
        tv.admit(bedroom)
        return Triple(tv, bedroom, words)
    }

    private suspend fun JournalBench.keyring() = household.open()!!.use { it.keyring.version to it.keyring.bytes }

    private suspend fun JournalBench.activeNames() = household.members().filter { it.isActive }.map { it.name }

    /** Exchanges with the storage it has its place on, until all is sent and read. */
    private suspend fun JournalBench.settle() = coroutineScope {
        val kept = household.storage()!!
        val engine = engine(HttpJournalStorage(client, kept.origin, household.open()!!.use { "${it.keyring.vault}" }, kept.deviceToken))
        val job = launch { engine.run() }
        var calm = 0
        while (calm < 3) {
            calm = if (engine.state.value == SyncState.UP_TO_DATE && waiting().isEmpty()) calm + 1 else 0
            delay(300)
        }
        job.cancelAndJoin()
    }

    @Test
    fun aVaultPutOnAStorageIsJoinedThere() = run {
        val tv = device()
        val words = tv.makeVault()
        assertEquals(PutOutcome.CodeRefused, tv.put(words, code = "another code"))
        assertNull(tv.household.storage())
        assertEquals(PutOutcome.Done, tv.put(words, code = " $RIG_CREATION_CODE "))

        val next = JournalBench.launch(tv.driver, clock, Dispatchers.IO, tv.device)
        val kept = next.household.storage()!!
        assertEquals(base, kept.origin)
        val vault = next.household.open()!!.use { "${it.keyring.vault}" }
        assertEquals(1L, HttpJournalStorage(client, kept.origin, vault, kept.deviceToken).keyring().version)
        assertEquals(PutOutcome.HasStorage, next.put(words))

        val found = (device(PHONE, "Phone").read(words) as JoinReading.Found).vault
        assertEquals(listOf("Living room"), found.devices.map { it.name })
        assertTrue(found.use { it.join(DeviceDescription("Phone", "android")) } is JoinOutcome.Done)
    }

    @Test
    fun nothingIsAskedOfAStorageWithoutAVaultItsWordsAndAnAddress() = run {
        val untouched = object : CreationStorage {
            override suspend fun createVault(code: String, vault: String, device: String, recoveryTokenHash: ByteArray, keyring: ByteArray): VaultCreation = error("asked")
        }
        val tv = device()
        val others = device(PHONE).makeVault()
        assertEquals(PutOutcome.NoVault, tv.put(others, storage = untouched))
        val words = tv.makeVault()
        assertEquals(PutOutcome.OtherWords, tv.put(others, storage = untouched))
        assertEquals(PutOutcome.WrongWords(WordsFault.WrongCount(2)), tv.put("only two", storage = untouched))
        assertEquals(PutOutcome.UnusableOrigin, tv.put(words, origin = "http://192.168.1.20:8080", storage = untouched))
    }

    /** The storage took the vault, and the token it gives once is lost with its answer. */
    @Test
    fun aLostAnswerLeavesAWayInThatOfANewDevice() = run {
        val tv = device()
        val words = tv.makeVault()
        val cut = object : CreationStorage {
            override suspend fun createVault(code: String, vault: String, device: String, recoveryTokenHash: ByteArray, keyring: ByteArray): VaultCreation {
                storage.createVault(code, vault, device, recoveryTokenHash, keyring)
                throw IOException("cut")
            }
        }
        assertEquals(PutOutcome.NoAnswer, tv.put(words, storage = cut))
        assertEquals(VaultState.OPEN, tv.household.state())
        assertEquals(PutOutcome.Exists, tv.put(words))
        val found = (tv.read(words, isInPlace = true) as JoinReading.Found).vault
        assertEquals(emptyList(), found.devices, "nobody but this very device")
        assertTrue(found.use { it.join(DeviceDescription("Living room", "android-tv")) } is JoinOutcome.Done)
        assertEquals(listOf(false, true), tv.household.members().map { it.isActive })
        assertEquals(base, tv.household.storage()?.origin)
    }

    /** The storage gave its token, and this device could not write it down. */
    @Test
    fun aTokenThatCouldNotBeKeptIsMadeUpForByANewPlace() = run {
        val tv = device()
        val words = tv.makeVault()
        tv.sql("CREATE TRIGGER fail_here BEFORE INSERT ON source_secret BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        assertTrue(runCatching { tv.put(words) }.isFailure)
        tv.sql("DROP TRIGGER fail_here")
        assertNull(tv.household.storage())
        assertEquals(VaultState.OPEN, tv.household.state())

        assertEquals(PutOutcome.Exists, tv.put(words))
        val found = (tv.read(words, isInPlace = true) as JoinReading.Found).vault
        assertEquals(emptyList(), found.devices, "it is not shown its former self as one that it does not know")
        assertTrue(found.use { it.join(DeviceDescription("Living room", "android-tv")) } is JoinOutcome.Done)
        assertEquals(base, tv.household.storage()?.origin)
        assertEquals(VaultState.OPEN, JournalBench.launch(tv.driver, clock, Dispatchers.IO, tv.device).household.state())
        // Nor is it to another device.
        val phone = (device(PHONE, "Phone").read(words) as JoinReading.Found).vault
        assertEquals(listOf("Living room"), phone.use { it.devices.map { device -> device.name } })
    }

    @Test
    fun theWordsOpenThereAVaultWhoseLastKeyringADeviceSigned() = run {
        val (tv, bedroom, words) = letIn()
        val (_, former) = tv.keyring()
        assertEquals(PutOutcome.Done, tv.put(words))

        val found = (device(OFFICE, "Phone").read(words) as JoinReading.Found).vault
        assertEquals(listOf("Living room", "Bedroom"), found.use { it.devices.map { device -> device.name } })
        // What the words signed follows from what the devices hold, and takes nobody out: whoever stayed behind goes on with it.
        val (version, inForce) = tv.keyring()
        assertEquals(3L, version)
        assertContentEquals(former, tv.household.keyringOf(2))
        assertEquals(listOf("Living room", "Bedroom"), tv.activeNames())
        assertTrue(bedroom.household.follow(inForce))
        assertEquals(listOf("Living room", "Bedroom"), bedroom.activeNames())
    }

    /** Whoever signed the keyring in force, the words or a device. */
    @Test
    fun aVaultGoesFromAStorageThatRefusesItToAnotherWithAllItHolds() = run {
        for (isSignedByADevice in listOf(false, true)) {
            onAnotherServer { there ->
                val tv = device()
                val words = tv.makeVault()
                val vault = tv.household.open()!!.use { "${it.keyring.vault}" }
                assertEquals(PutOutcome.Done, tv.put(words))
                tv.overlay.write("channel_meta/S/one", mapOf("name" to OverlayValue.Text("One"))).issued()
                tv.settle()
                val former = tv.household.storage()!!
                if (isSignedByADevice) tv.admit(device(PHONE, "Bedroom"))
                val next = HttpRecoveryStorage(client, there)
                assertEquals(PutOutcome.HasStorage, tv.put(words, origin = there, storage = next))

                tv.household.noteTokenRefused(former.deviceToken, isRefused = true)
                assertEquals(PutOutcome.Done, tv.put(words, origin = there, storage = next))
                assertEquals(there, tv.household.storage()?.origin)
                tv.settle()
                assertEquals(1L, HttpJournalStorage(client, base, vault, former.deviceToken).keyring().version, "the former storage hears of nothing")

                val phone = device(OFFICE, "Phone")
                val found = (phone.read(words, origin = there) as JoinReading.Found).vault
                assertTrue(found.use { it.join(DeviceDescription("Phone", "android")) } is JoinOutcome.Done)
                phone.settle()
                assertEquals(OverlayValue.Text("One"), phone.overlay.read("channel_meta/S/one")["name"]?.value, "signed by a device: $isSignedByADevice")
            }
        }
    }

    private suspend fun onAnotherServer(body: suspend (origin: String) -> Unit) {
        val folder = Files.createTempDirectory("qorvel-put-other-")
        val other = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = folder, creationCode = RIG_CREATION_CODE), host = "127.0.0.1")
        try {
            body("http://127.0.0.1:${other.port()}")
        } finally {
            other.stop()
            folder.toFile().deleteRecursively()
        }
    }

    /** Whatever stops it once the words signed, this device goes on with the keyring it had until the storage has the next one and its token is written down. */
    @Test
    fun aVaultSignedAnewThatDoesNotGetThereLeavesTheDeviceAsItWas() = run {
        val (tv, _, words) = letIn()
        val former = tv.everything()
        val cut = object : CreationStorage {
            override suspend fun createVault(code: String, vault: String, device: String, recoveryTokenHash: ByteArray, keyring: ByteArray): VaultCreation = throw IOException("cut")
        }
        assertEquals(PutOutcome.NoAnswer, tv.put(words, storage = cut))
        assertEquals(PutOutcome.CodeRefused, tv.put(words, code = "another code"))
        assertEquals(former, tv.everything())

        val taken = object : CreationStorage {
            override suspend fun createVault(code: String, vault: String, device: String, recoveryTokenHash: ByteArray, keyring: ByteArray) = VaultCreation.Exists
        }
        assertEquals(PutOutcome.Exists, tv.put(words, storage = taken))
        assertEquals(former, tv.everything())

        tv.sql("CREATE TRIGGER fail_here BEFORE INSERT ON source_secret BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        assertTrue(runCatching { tv.put(words) }.isFailure)
        tv.sql("DROP TRIGGER fail_here")
        assertEquals(former, tv.everything(), "neither the token nor the keyring without the other")
    }

    /** The storage has the keyring that the words signed, and this device never heard of it: the words let it in again. */
    @Test
    fun aLostAnswerToAVaultSignedAnewLeavesAWayIn() = run {
        val (tv, _, words) = letIn()
        val cut = object : CreationStorage {
            override suspend fun createVault(code: String, vault: String, device: String, recoveryTokenHash: ByteArray, keyring: ByteArray): VaultCreation {
                storage.createVault(code, vault, device, recoveryTokenHash, keyring)
                throw IOException("cut")
            }
        }
        assertEquals(PutOutcome.NoAnswer, tv.put(words, storage = cut))
        assertEquals(2L, tv.keyring().first)
        assertEquals(PutOutcome.Exists, tv.put(words))
        val found = (tv.read(words, isInPlace = true) as JoinReading.Found).vault
        assertEquals(listOf("Bedroom"), found.devices.map { it.name })
        assertTrue(found.use { it.join(DeviceDescription("Living room", "android-tv")) } is JoinOutcome.Done)
        assertEquals(setOf("Living room", "Bedroom"), tv.activeNames().toSet())
        assertEquals(base, tv.household.storage()?.origin)
    }

    @Test
    fun anAddressIsReadAsABrowserReadsIt() {
        val read = mapOf(
            "vault.example.org" to "https://vault.example.org", " Vault.Example.org/ " to "https://vault.example.org", "https://vault.example.org:443" to "https://vault.example.org",
            "vault.example.org:8443" to "https://vault.example.org:8443", "http://127.0.0.1:8080/" to "http://127.0.0.1:8080", "http://192.168.1.20" to null,
            "https://vault.example.org/there" to null, "" to null, "vault example" to null,
        )
        assertEquals(read, read.mapValues { storageOriginOf(it.key) })
    }

    private companion object {
        const val OFFICE = "00000000-0000-4000-8000-0000000000e5"
    }
}
