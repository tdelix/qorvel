package io.github.zimbrel.qorvel.core.secret

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Behaviour every [SecretVault] implementation must share; subclasses only provide the vault.
 *
 * Lives in its own source directory, compiled by the commonTest of :core and by the androidTest of
 * :app-tv, which runs it against the Keystore vault on API 24.
 */
abstract class SecretVaultContract {

    abstract fun newVault(): SecretVault

    @Test
    fun storedValueReadsBackAndUnknownKeyReadsNull() = runTest {
        val vault = newVault()
        vault.put("src-1/user", "fake-user")
        assertEquals("fake-user", vault.get("src-1/user"))
        assertNull(vault.get("src-2/user"))
    }

    @Test
    fun secondPutReplacesTheFirstValue() = runTest {
        val vault = newVault()
        vault.put("src-1/pass", "old-fake-pass")
        vault.put("src-1/pass", "new-fake-pass")
        assertEquals("new-fake-pass", vault.get("src-1/pass"))
        assertEquals(setOf("new-fake-pass"), vault.knownValues())
    }

    @Test
    fun removedKeyReadsNullAndLeavesKnownValues() = runTest {
        val vault = newVault()
        vault.put("src-1/mac", "00:1A:79:00:00:01")
        vault.remove("src-1/mac")
        vault.remove("src-9/never-written")
        assertNull(vault.get("src-1/mac"))
        assertEquals(emptySet(), vault.knownValues())
    }

    @Test
    fun knownValuesAreExactlyTheStoredOnes() = runTest {
        val vault = newVault()
        vault.put("src-a/user", "fake-one")
        vault.put("src-a/pass", "fake-two")
        vault.put("src-b/mac", "fake-three")
        vault.remove("src-a/pass")
        assertEquals(setOf("fake-one", "fake-three"), vault.knownValues())
    }

    @Test
    fun encryptedValueDecryptsBack() = runTest {
        val vault = newVault()
        for (value in listOf("", "http://list.invalid/get.php?u=x", "Ünïcødé ✓ 東京")) {
            assertEquals(value, vault.decrypt(vault.encrypt(value)))
        }
    }

    @Test
    fun cipherTextDoesNotContainThePlainBytes() = runTest {
        val vault = newVault()
        val plain = "http://stream.invalid/live/fake/fake/1.ts".encodeToByteArray()
        val cipher = vault.encrypt(plain.decodeToString())
        assertFalse(cipher.containsSequence(plain))
    }

    @Test
    fun twoEncryptionsOfTheSameValueDiffer() = runTest {
        val vault = newVault()
        val first = vault.encrypt("same-fake-value")
        val second = vault.encrypt("same-fake-value")
        assertFalse(first.contentEquals(second))
        assertContentEquals("same-fake-value".encodeToByteArray(), vault.decrypt(second).encodeToByteArray())
    }

    @Test
    fun manyValuesAtOnceEachReadBackUnderAnIvOfTheirOwn() = runTest {
        val vault = newVault()
        val values = List(400) { "http://stream.invalid/live/fake/fake/${it % 50}.ts" }
        val expected = values.map { vault.digest(it) }
        val sealed = withContext(Dispatchers.Default) {
            values.chunked(50).map { some -> async { some.map { vault.encrypt(it) to vault.digest(it) } } }.awaitAll().flatten()
        }
        assertEquals(values, sealed.map { vault.decrypt(it.first) })
        assertEquals(expected, sealed.map { it.second })
        assertEquals(values.size, sealed.map { it.first.take(IV_SIZE) }.toSet().size)
    }

    @Test
    fun aDigestIsTheSameForTheSameValueUnderTheSameKeyOnly() = runTest {
        val vault = newVault()
        val value = "http://stream.invalid/live/fake/fake/1.ts"
        val digest = vault.digest(value)
        assertEquals(digest, vault.digest(value))
        assertNotEquals(digest, vault.digest("$value?"))
        assertNotEquals(vault.digest(""), digest)
        assertNotEquals(digest, newVault().digest(value), "nobody can try values on it without the key")
        assertTrue(digest.length in 16..64, "short enough to be stored with each channel")
    }

    @Test
    fun keyWithoutSourceOrFieldIsRejected() = runTest {
        val vault = newVault()
        for (key in listOf("no-separator", "/field-only", "source-only/", "")) {
            assertFailsWith<IllegalArgumentException> { vault.put(key, "fake-value") }
            assertFailsWith<IllegalArgumentException> { vault.get(key) }
            assertFailsWith<IllegalArgumentException> { vault.remove(key) }
        }
        assertEquals(emptySet(), vault.knownValues())
    }

    private companion object {
        /** The bytes a cipher text begins with, never twice the same under one key. */
        const val IV_SIZE = 12
    }

    private fun ByteArray.containsSequence(part: ByteArray): Boolean =
        (0..size - part.size).any { start -> part.indices.all { this[start + it] == part[it] } }
}
