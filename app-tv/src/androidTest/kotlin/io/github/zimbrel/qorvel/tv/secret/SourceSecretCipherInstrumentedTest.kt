package io.github.zimbrel.qorvel.tv.secret

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** What the Keystore vault writes to `source_secret` holds no clear value, and outlives the vault. */
@RunWith(AndroidJUnit4::class)
class SourceSecretCipherInstrumentedTest {

    private val support = KeystoreVaultTestSupport()

    @After
    fun cleanUp() = support.close()

    @Test
    fun storedRowHoldsNoClearValueAndReadsBackAfterReopening() = runBlocking {
        val (driver, store) = support.store(DB_NAME)
        val vault = support.openVault(store)
        vault.put("src-1/user", FAKE_USER)
        vault.put("src-1/pass", FAKE_PASS)

        val row = createDatabase(driver).sourceQueries.selectSecret("src-1").executeAsOneOrNull()
        assertNotNull(row)
        for (plain in listOf(FAKE_USER, FAKE_PASS)) {
            assertFalse(row!!.containsSequence(plain.encodeToByteArray()))
        }

        val (_, sameStore) = support.store(DB_NAME)
        val reopened = support.openVault(sameStore)
        assertEquals(FAKE_USER, reopened.get("src-1/user"))
        assertEquals(FAKE_PASS, reopened.get("src-1/pass"))
    }

    /** The real Keystore answers null for a key that is gone: waited for once, then created again. */
    @Test
    fun aKeyGoneFromTheKeystoreIsCreatedAgainAtTheSecondLaunchOnly() = runBlocking {
        val (_, store) = support.store(DB_NAME)
        support.openVault(store).put("src-1/user", FAKE_USER)
        support.deleteKey()

        assertEquals(VaultStorage.MEMORY_ONLY, support.openVault(store).storage)

        val recreated = support.openVault(store)
        assertEquals(VaultStorage.ENCRYPTED_ROWS, recreated.storage)
        assertNull(recreated.get("src-1/user"))
    }

    /** Open, close, open again: the data key comes back from its envelope, columns included. */
    @Test
    fun theDataKeyOpensTheColumnsOfAnEarlierLaunch() = runBlocking {
        val (_, store) = support.store(DB_NAME)
        val first = support.openVault(store)
        assertEquals(VaultStorage.ENCRYPTED_ROWS, first.storage)
        first.put("src-1/user", FAKE_USER)
        val column = first.encrypt(FAKE_URL)
        support.closeDatabases()

        repeat(2) {
            val (_, sameStore) = support.store(DB_NAME)
            val reopened = support.openVault(sameStore)
            assertEquals(VaultStorage.ENCRYPTED_ROWS, reopened.storage)
            assertEquals(FAKE_USER, reopened.get("src-1/user"))
            assertEquals(FAKE_URL, reopened.decrypt(column))
            support.closeDatabases()
        }
    }

    /** The real Keystore refuses the envelope of another key with a bad tag, told from a failure. */
    @Test
    fun anEnvelopeOfAnotherKeyIsReplacedAtTheSecondLaunchOnly() = runBlocking {
        val (_, store) = support.store(DB_NAME)
        support.openVault(store).put("src-1/user", FAKE_USER)
        support.replaceKey()

        assertEquals(VaultStorage.MEMORY_ONLY, support.openVault(store).storage)

        val renewed = support.openVault(store)
        assertEquals(VaultStorage.ENCRYPTED_ROWS, renewed.storage)
        assertNull(renewed.get("src-1/user"))
        renewed.put("src-1/user", FAKE_USER)
        assertEquals(FAKE_USER, support.openVault(store).get("src-1/user"))
    }

    private fun ByteArray.containsSequence(part: ByteArray): Boolean =
        (0..size - part.size).any { start -> part.indices.all { this[start + it] == part[it] } }

    private companion object {
        const val DB_NAME = "source-secret-cipher.db"
        const val FAKE_USER = "fake-vault-user"
        const val FAKE_PASS = "fake-vault-pass"
        const val FAKE_URL = "http://stream.invalid/live/fake/fake/1.ts"
    }
}
