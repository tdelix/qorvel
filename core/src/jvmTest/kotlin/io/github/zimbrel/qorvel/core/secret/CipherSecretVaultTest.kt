package io.github.zimbrel.qorvel.core.secret

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The vault opened as the app does, on its data key and `source_secret`, passes the shared contract. */
class CipherSecretVaultTest : SecretVaultContract() {

    private val drivers = mutableListOf<app.cash.sqldelight.db.SqlDriver>()

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    override fun newVault(): SecretVault = runBlocking {
        val driver = inMemoryDriver().also(drivers::add)
        val database = createDatabase(driver)
        val clock = FixedClock(FIXED_INSTANT)
        openSecretVault(FakeDeviceKey(), AesGcmCipher, SourceStore(database, clock), DeviceSettingStore(database, clock), EmptyCoroutineContext)
            .also { assertEquals(VaultStorage.ENCRYPTED_ROWS, it.storage) }
    }
}

/** How the vault lays its values out in `source_secret`, under a given key. */
class CipherSecretVaultRowsTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val rows = SourceStore(database, FixedClock(FIXED_INSTANT))
    private val dataKey = AesGcmCipher.sessionKey()

    @AfterTest
    fun closeDriver() = driver.close()

    private suspend fun openVault(cipher: DataCipher = dataKey) = CipherSecretVault.open(cipher, rows, EmptyCoroutineContext)

    @Test
    fun fieldsOfTwoSourcesMakeOneEncryptedRowPerSource() = runTest {
        val vault = openVault()
        vault.put("src-1/user", "fake-user")
        vault.put("src-1/pass", "fake-pass")
        vault.put("src-2/mac", "00:1A:79:00:00:02")

        val stored = rows.allSecrets()
        assertEquals(setOf("src-1", "src-2"), stored.keys)
        for (cipher in stored.values) {
            for (plain in listOf("fake-user", "fake-pass", "00:1A:79:00:00:02")) {
                assertFalse(cipher.containsSequence(plain.encodeToByteArray()))
            }
        }
        assertEquals(VaultStorage.ENCRYPTED_ROWS, vault.storage)
    }

    @Test
    fun reopenedVaultReadsTheStoredValuesBack() = runTest {
        val first = openVault()
        first.put("src-1/user", "fake-user")
        first.put("src-1/pass", "fake-pass")
        first.put("src-2/mac", "00:1A:79:00:00:02")

        val second = openVault()
        assertEquals("fake-user", second.get("src-1/user"))
        assertEquals("fake-pass", second.get("src-1/pass"))
        assertEquals(setOf("fake-user", "fake-pass", "00:1A:79:00:00:02"), second.knownValues())
    }

    @Test
    fun removingTheLastFieldOfASourceDeletesItsRow() = runTest {
        val vault = openVault()
        vault.put("src-1/user", "fake-user")
        vault.put("src-1/pass", "fake-pass")

        vault.remove("src-1/pass")
        assertEquals(setOf("src-1"), rows.allSecrets().keys)
        assertEquals("fake-user", openVault().get("src-1/user"))
        assertNull(openVault().get("src-1/pass"))

        vault.remove("src-1/user")
        assertEquals(emptySet(), rows.allSecrets().keys)
    }

    @Test
    fun rowTheKeyCannotOpenIsSkippedOnOpen() = runTest {
        openVault().put("src-1/user", "fake-user")
        openVault(AesGcmCipher.sessionKey()).put("src-2/user", "other-fake-user")

        val vault = openVault()
        assertNull(vault.get("src-2/user"))
        assertEquals("fake-user", vault.get("src-1/user"))
        assertEquals(setOf("fake-user"), vault.knownValues())
    }

    @Test
    fun memoryOnlyVaultWritesNoRowAndForgetsEverythingOnRestart() = runTest {
        val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), EmptyCoroutineContext)
        vault.put("src-1/pass", "fake-pass")
        val column = vault.encrypt("http://stream.invalid/live/fake/fake/1.ts")

        assertEquals(VaultStorage.MEMORY_ONLY, vault.storage)
        assertEquals(emptySet(), rows.allSecrets().keys)
        assertFalse(column.containsSequence("fake/fake".encodeToByteArray()))
        assertEquals("http://stream.invalid/live/fake/fake/1.ts", vault.decrypt(column))

        val restarted = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), EmptyCoroutineContext)
        assertNull(restarted.get("src-1/pass"))
        assertEquals(emptySet(), restarted.knownValues())
        assertFailsWith<Exception> { restarted.decrypt(column) }
    }

    @Test
    fun aWriteWhoseCallerIsCancelledStillReachesTheCache() = runTest {
        // Cancels the caller while the row is being written: the row stays, so must the cached value.
        var caller: Job? = null
        val cancelling = object : SecretRows by rows {
            override fun putSecret(sourceId: String, cipher: ByteArray) {
                rows.putSecret(sourceId, cipher)
                caller?.cancel()
            }

            override fun deleteSecret(sourceId: String) {
                rows.deleteSecret(sourceId)
                caller?.cancel()
            }
        }
        val vault = CipherSecretVault.open(dataKey, cancelling, StandardTestDispatcher(testScheduler))

        val putting = launch { vault.put("src-1/user", "fake-user") }
        caller = putting
        putting.join()
        assertTrue(putting.isCancelled)
        assertEquals("fake-user", vault.get("src-1/user"))
        assertEquals(setOf("fake-user"), vault.knownValues())
        caller = null
        vault.put("src-1/pass", "fake-pass")
        assertEquals("fake-user", openVault().get("src-1/user"))

        vault.remove("src-1/pass")
        val removing = launch { vault.remove("src-1/user") }
        caller = removing
        removing.join()
        assertTrue(removing.isCancelled)
        assertNull(vault.get("src-1/user"))
        assertEquals(emptySet(), rows.allSecrets().keys)
    }

    private fun ByteArray.containsSequence(part: ByteArray): Boolean =
        (0..size - part.size).any { start -> part.indices.all { this[start + it] == part[it] } }
}
