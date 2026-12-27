package io.github.zimbrel.qorvel.core.profile

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class Pbkdf2Test {

    /** The vectors of RFC 7914, section 11, on their first 32 bytes. */
    @Test
    fun theVectorsOfTheRfc() {
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc", hex("passwd", "salt", 1))
        assertEquals("4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56", hex("Password", "NaCl", 80_000))
    }

    @Test
    fun theSameAsThePlatformWhereItHasOne() {
        val salt = ByteArray(16) { it.toByte() }
        val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec("0000".toCharArray(), salt, 10_000, 256)).encoded

        assertContentEquals(expected, pbkdf2("0000".encodeToByteArray(), salt, 10_000))
    }

    private fun hex(password: String, salt: String, iterations: Int) =
        pbkdf2(password.encodeToByteArray(), salt.encodeToByteArray(), iterations).joinToString("") { "%02x".format(it) }
}
