package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest

/** HMAC-SHA256 and HKDF-SHA256 against the published cases of RFC 4231 and RFC 5869. */
class HkdfSha256Test {

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun hmacGivesThePublishedCodes() {
        val cases = CryptoVectors.shared.hmacSha256
        assertEquals(listOf(20, 4, 20, 25, 20, 131, 131), cases.map { it.key.length / 2 }, "key sizes of the seven cases")
        cases.forEach { case ->
            val mac = hmacSha256(case.key.hexToByteArray(), case.data.hexToByteArray())
            assertEquals(32, mac.size, case.name)
            assertEquals(case.mac, mac.toHexString().take(case.mac.length), case.name)
        }
    }

    @Test
    fun aMessageInPiecesGivesTheCodeOfTheWhole() {
        val case = CryptoVectors.shared.hmacSha256.last()
        val data = case.data.hexToByteArray()
        val pieces = arrayOf(data.copyOfRange(0, 1), ByteArray(0), data.copyOfRange(1, 70), data.copyOfRange(70, data.size))
        assertEquals(case.mac, hmacSha256(case.key.hexToByteArray(), *pieces).toHexString())
    }

    @Test
    fun hmacLeavesTheKeyOfItsCallerAsItWas() {
        val key = ByteArray(131) { 0x5a }
        hmacSha256(key, ByteArray(3))
        assertContentEquals(ByteArray(131) { 0x5a }, key)
    }

    @Test
    fun hkdfGivesThePublishedKeys() {
        val cases = CryptoVectors.shared.hkdfSha256
        assertEquals(listOf(42, 82, 42), cases.map { it.length }, "lengths of the three cases")
        cases.forEach { case ->
            assertEquals(case.prk, hkdfExtract(case.salt.hexToByteArray(), case.ikm.hexToByteArray()).toHexString(), case.name)
            val okm = SecretBytes(case.ikm.hexToByteArray()).use { ikm ->
                hkdfSha256(ikm, case.info.hexToByteArray(), case.length, case.salt.hexToByteArray())
            }
            assertEquals(case.okm, okm.read { it.toHexString() }, case.name)
        }
    }

    @Test
    fun noSaltIsThirtyTwoZeroBytes() {
        val ikm = SecretBytes(ByteArray(32) { it.toByte() })
        val info = "info".encodeToByteArray()
        val without = hkdfSha256(ikm, info, 32).read { it.toHexString() }
        assertEquals(hkdfSha256(ikm, info, 32, ByteArray(32)).read { it.toHexString() }, without)
    }

    @Test
    fun aLengthHkdfCannotGiveIsRefused() {
        val ikm = SecretBytes(ByteArray(32))
        assertFailsWith<IllegalArgumentException> { hkdfSha256(ikm, ByteArray(0), 0) }
        assertFailsWith<IllegalArgumentException> { hkdfSha256(ikm, ByteArray(0), 255 * 32 + 1) }
        assertEquals(255 * 32, hkdfSha256(ikm, ByteArray(0), 255 * 32).size)
    }
}
