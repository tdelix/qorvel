package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** What the 24 words give, against values computed by another implementation. */
class RecoveryKeysTest {

    private val cases = CryptoVectors.shared.recoveryKeys

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun theTwoPairsAreThoseOfTheWords() {
        assertEquals(2, cases.size)
        cases.forEach { case ->
            keysOf(case).use { keys ->
                keys.sealingPair().use { pair ->
                    assertEquals(case.x25519Private, pair.privateKey.hex(), case.name)
                    assertEquals(case.x25519Public, pair.publicKey.toHexString(), case.name)
                }
                keys.signingPair().use { pair ->
                    assertEquals(case.ed25519Seed, pair.privateKey.hex(), case.name)
                    assertEquals(case.ed25519Public, pair.publicKey.toHexString(), case.name)
                }
            }
        }
    }

    @Test
    fun theVaultAndItsLocatorAreThoseOfTheWords() = cases.forEach { case ->
        keysOf(case).use { keys ->
            assertEquals(case.vaultId, keys.newVaultId().toString(), case.name)
            assertEquals(case.locator, keys.locator().toHexString(), case.name)
        }
    }

    @Test
    fun eachStorageHasItsOwnToken() = cases.forEach { case ->
        assertEquals(7, case.tokens.size)
        keysOf(case).use { keys ->
            val tokens = case.tokens.map { expected ->
                keys.storeToken(StorageOrigin(expected.origin)).use { token ->
                    assertEquals(expected.token, token.hex(), expected.origin)
                    assertEquals(expected.sha256, token.read { sha256(it) }.toHexString(), expected.origin)
                    token.hex()
                }
            }
            assertEquals(tokens.size, tokens.toSet().size, "one token per origin")
        }
    }

    /** Another spelling of the same address would give another token, found out only on the day of a restore. */
    @Test
    fun anOriginOfAnotherFormIsRefused() {
        assertEquals(44, CryptoVectors.shared.originsRefused.size)
        CryptoVectors.shared.originsRefused.forEach { assertFailsWith<IllegalArgumentException>(it) { StorageOrigin(it) } }
    }

    @Test
    fun closingWipesTheMasterKeyAndThePairs() {
        val keys = keysOf(cases.first())
        val pairs = listOf(keys.sealingPair(), keys.signingPair())
        keys.close()
        assertFailsWith<IllegalStateException> { keys.locator() }
        pairs.forEach { pair ->
            val bytes = pair.privateKey.read { it }
            pair.close()
            assertContentEquals(ByteArray(bytes.size), bytes)
            assertFailsWith<IllegalStateException> { pair.privateKey.read { } }
        }
    }

    @Test
    fun theEntropyStaysItsOwners() {
        val entropy = SecretBytes(cases.first().entropy.hexToByteArray())
        RecoveryKeys.of(entropy).close()
        assertEquals(cases.first().entropy, entropy.hex())
        assertFailsWith<IllegalArgumentException> { RecoveryKeys.of(SecretBytes(ByteArray(16))) }
    }

    @Test
    fun noTextHoldsAKey() {
        val case = cases.first()
        val keys = keysOf(case)
        val texts = listOf(keys, keys.sealingPair(), keys.signingPair(), keys.storeToken(StorageOrigin(case.tokens.first().origin))).map { it.toString() }
        val secrets = listOf(case.masterKey, case.x25519Private, case.ed25519Seed, case.tokens.first().token)
        texts.forEach { text ->
            secrets.forEach { assertFalse(it in text, "a key in a text") }
            assertTrue("hidden" in text, text)
        }
    }

    private fun keysOf(case: CryptoVectors.RecoveryKeysCase) = SecretBytes(case.entropy.hexToByteArray()).use { RecoveryKeys.of(it) }

    private fun SecretBytes.hex() = read { it.toHexString() }
}
