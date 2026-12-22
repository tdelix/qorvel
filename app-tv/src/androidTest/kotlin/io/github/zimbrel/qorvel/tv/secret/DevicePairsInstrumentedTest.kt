package io.github.zimbrel.qorvel.tv.secret

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.DevicePairs
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.ed25519Sign
import io.github.zimbrel.qorvel.core.crypto.ed25519Verify
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.x25519
import io.github.zimbrel.qorvel.core.crypto.x25519PublicKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The pairs of this device under the real Keystore of Android 7, which knows neither of their two curves. */
@RunWith(AndroidJUnit4::class)
class DevicePairsInstrumentedTest {

    private val support = KeystoreVaultTestSupport()

    @After
    fun cleanUp() = support.close()

    /** One launch of the app; what it wrote for the device comes with the pairs. */
    private suspend fun launch(): Pair<DevicePairs, ByteArray> {
        val (_, store) = support.store(DB_NAME)
        val pairs = DevicePairStore(support.openVault(store), Dispatchers.IO).loadOrCreate()
        val written = store.allSecrets().getValue(DevicePairStore.OWNER)
        support.closeDatabases()
        return pairs to written
    }

    @Test
    fun bothPairsComeBackAtTheNextLaunchAndServe() = runBlocking {
        val (first, written) = launch()
        val (second, _) = launch()
        assertTrue(first.kept && second.kept)

        listOf(first.sealing to second.sealing, first.signing to second.signing).forEach { (before, after) ->
            val private = before.privateKey.read { it.copyOf() }
            assertArrayEquals(before.publicKey, after.publicKey)
            assertArrayEquals(private, after.privateKey.read { it.copyOf() })
            assertFalse(written.containsSequence(private))
            assertFalse(written.containsSequence(private.toHexString().encodeToByteArray()))
        }

        val other = SecretBytes(randomBytes(32))
        assertArrayEquals(
            x25519(other, first.sealing.publicKey).read { it.copyOf() },
            x25519(second.sealing.privateKey, x25519PublicKey(other)).read { it.copyOf() },
        )
        val message = "written by this device".encodeToByteArray()
        assertTrue(ed25519Verify(first.signing.publicKey, message, ed25519Sign(second.signing.privateKey, message)))
    }

    private fun ByteArray.containsSequence(part: ByteArray): Boolean =
        (0..size - part.size).any { start -> part.indices.all { this[start + it] == part[it] } }

    private companion object {
        const val DB_NAME = "device-pairs.db"
    }
}
