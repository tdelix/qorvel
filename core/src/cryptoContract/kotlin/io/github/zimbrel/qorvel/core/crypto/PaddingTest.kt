package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class PaddingTest {

    private val entries = CryptoVectors.shared.padding.filter { it.tiers == "entry" }

    @Test
    fun dataGoesUpToTheTierAboveIt() {
        assertEquals(11, entries.size)
        entries.forEach { case ->
            val data = ByteArray(case.size) { 0x80.toByte() }
            val name = "${case.size} bytes"
            if (case.padded == null) {
                assertRefused("tooLarge", name) { pad(data, PaddingTiers.ENTRY) }
            } else {
                val padded = pad(data, PaddingTiers.ENTRY)
                assertEquals(case.padded, padded.size, name)
                assertContentEquals(data + 0x80.toByte() + ByteArray(case.padded - case.size - 1), padded, name)
                assertContentEquals(data, unpad(padded, PaddingTiers.ENTRY), name)
            }
        }
    }

    @Test
    fun dataThatEndsLikeAPaddingComesBackWhole() {
        val data = byteArrayOf(1, 0x80.toByte(), 0, 0)
        assertContentEquals(data, unpad(pad(data, PaddingTiers.ENTRY), PaddingTiers.ENTRY))
    }
}
