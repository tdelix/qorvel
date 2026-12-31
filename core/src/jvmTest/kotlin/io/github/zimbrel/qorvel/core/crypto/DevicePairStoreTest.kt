package io.github.zimbrel.qorvel.core.crypto

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.FailingDeviceKey
import io.github.zimbrel.qorvel.core.secret.FakeDeviceKey
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The two pairs of this device: drawn once, found again at each launch, and never written in clear. */
class DevicePairStoreTest {

    private val driver: SqlDriver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val rows = SourceStore(database, FixedClock(FIXED_INSTANT))
    private val settings = DeviceSettingStore(database, FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    /** One launch of the app on the same database. */
    private suspend fun launch(key: DeviceKey): CipherSecretVault = openSecretVault(key, AesGcmCipher, rows, settings, EmptyCoroutineContext)

    private suspend fun CipherSecretVault.pairs(): DevicePairs = DevicePairStore(this, EmptyCoroutineContext).loadOrCreate()

    private fun DevicePairs.publicKeys() = sealing.publicKey.toHexString() to signing.publicKey.toHexString()

    @Test
    fun theNextLaunchFindsThePairsAgain() = runTest {
        val key = FakeDeviceKey()
        val first = launch(key).pairs()
        val second = launch(key).pairs()
        assertTrue(first.kept && second.kept)
        assertEquals(first.publicKeys(), second.publicKeys())
        listOf(first.sealing to second.sealing, first.signing to second.signing).forEach { (before, after) ->
            assertContentEquals(before.privateKey.read { it.copyOf() }, after.privateKey.read { it.copyOf() })
        }
        assertFalse(first.sealing.privateKey.read { it.copyOf() }.contentEquals(first.signing.privateKey.read { it.copyOf() }))
    }

    @Test
    fun thePairsFoundAgainOpenAndSign() = runTest {
        val key = FakeDeviceKey()
        launch(key).pairs().close()
        val pairs = launch(key).pairs()
        val other = SecretBytes(randomBytes(KEY_BYTES))
        assertContentEquals(
            x25519(other, pairs.sealing.publicKey).read { it.copyOf() },
            x25519(pairs.sealing.privateKey, x25519PublicKey(other)).read { it.copyOf() },
        )
        val message = "written by this device".encodeToByteArray()
        assertTrue(ed25519Verify(pairs.signing.publicKey, message, ed25519Sign(pairs.signing.privateKey, message)))
    }

    @Test
    fun noPrivateKeyIsWrittenInClear() = runTest {
        val pairs = launch(FakeDeviceKey()).pairs()
        val written = rows.allSecrets().getValue(DevicePairStore.OWNER)
        listOf(pairs.sealing, pairs.signing).forEach { pair ->
            val private = pair.privateKey.read { it.copyOf() }
            assertFalse(written.containsSequence(private))
            assertFalse(written.containsSequence(private.toHexString().encodeToByteArray()))
        }
        assertEquals(setOf(DevicePairStore.OWNER), rows.allSecrets().keys)
        assertEquals("DevicePairs(hidden)", pairs.toString())
    }

    @Test
    fun theJournalMasksThePrivateKeys() = runTest {
        val vault = launch(FakeDeviceKey())
        val pairs = vault.pairs()
        assertEquals(
            setOf(pairs.sealing, pairs.signing).map { pair -> pair.privateKey.read { it.toHexString() } }.toSet(),
            vault.knownValues(),
        )
    }

    @Test
    fun aKeystoreThatFailsLeavesThePairsInMemoryAndSaysSo() = runTest {
        val vault = launch(FailingDeviceKey)
        val pairs = vault.pairs()
        assertFalse(pairs.kept)
        assertEquals(pairs.publicKeys(), vault.pairs().publicKeys(), "the same for the whole session")
        assertEquals(emptyMap(), rows.allSecrets())
        assertNotEquals(pairs.publicKeys(), launch(FailingDeviceKey).pairs().publicKeys())
    }

    /** An unstable Keystore that misses once must not cost the device its place in the vault. */
    @Test
    fun theOnesOfAnUnstableSessionNeverReplaceThoseKept() = runTest {
        val key = FakeDeviceKey()
        val kept = launch(key).pairs()
        val stored = key.stored

        key.stored = null
        val session = launch(key).pairs()
        assertFalse(session.kept)
        assertNotEquals(kept.publicKeys(), session.publicKeys())

        key.stored = stored
        assertEquals(kept.publicKeys(), launch(key).pairs().publicKeys())
    }

    @Test
    fun oneKeyWithoutTheOtherIsDrawnAgainWithIt() = runTest {
        val key = FakeDeviceKey()
        val half = "11".repeat(KEY_BYTES)
        launch(key).put(DevicePairStore.SEALING, half)
        val drawn = launch(key).pairs()
        assertNotEquals(half, drawn.sealing.privateKey.read { it.toHexString() })
        assertEquals(drawn.publicKeys(), launch(key).pairs().publicKeys())
    }

    @Test
    fun askingWhetherThePairsAreKeptDrawsNone() = runTest {
        val key = FakeDeviceKey()
        val before = DevicePairStore(launch(key), EmptyCoroutineContext)
        assertFalse(before.areKept())
        assertEquals(emptyMap(), rows.allSecrets())
        val pairs = before.loadOrCreate()
        assertTrue(before.areKept())

        val after = DevicePairStore(launch(key), EmptyCoroutineContext)
        assertTrue(after.areKept())
        assertEquals(pairs.publicKeys(), after.loadOrCreate().publicKeys())
    }

    @Test
    fun halfOfThePairsOrThoseOfASessionAreNotKept() = runTest {
        val half = launch(FakeDeviceKey()).also { it.put(DevicePairStore.SEALING, "11".repeat(KEY_BYTES)) }
        assertFalse(DevicePairStore(half, EmptyCoroutineContext).areKept())

        val session = DevicePairStore(launch(FailingDeviceKey), EmptyCoroutineContext)
        session.loadOrCreate()
        assertFalse(session.areKept())
    }

    @Test
    fun twoCallersAtOnceGetTheSamePairs() = runTest {
        // Each read and write gives way to the other callers.
        val io = StandardTestDispatcher(testScheduler)
        val store = DevicePairStore(openSecretVault(FakeDeviceKey(), AesGcmCipher, rows, settings, io), io)
        val found = List(4) { async { store.loadOrCreate().publicKeys() } }.awaitAll()
        assertEquals(1, found.toSet().size)
    }

    @Test
    fun closingWipesBothPrivateKeys() = runTest {
        val pairs = launch(FakeDeviceKey()).pairs()
        pairs.close()
        listOf(pairs.sealing, pairs.signing).forEach { pair -> assertFailsWith<IllegalStateException> { pair.privateKey.read { } } }
    }

    private fun ByteArray.containsSequence(part: ByteArray): Boolean =
        (0..size - part.size).any { start -> part.indices.all { this[start + it] == part[it] } }
}
