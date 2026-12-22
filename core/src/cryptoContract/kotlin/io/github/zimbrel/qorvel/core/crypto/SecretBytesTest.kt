package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SecretBytesTest {

    @Test
    fun closingWipesTheArrayItWasGiven() {
        val bytes = byteArrayOf(1, 2, 3)
        SecretBytes(bytes).close()
        assertContentEquals(ByteArray(3), bytes)
    }

    @Test
    fun aWipedSecretIsNeverReadAsZeros() {
        val secret = SecretBytes(byteArrayOf(1, 2, 3))
        secret.close()
        secret.close()
        assertFailsWith<IllegalStateException> { secret.read { it.size } }
    }

    @Test
    fun itsTextTellsNothing() {
        assertEquals("SecretBytes(hidden)", SecretBytes(byteArrayOf(17, 34)).toString())
    }
}
