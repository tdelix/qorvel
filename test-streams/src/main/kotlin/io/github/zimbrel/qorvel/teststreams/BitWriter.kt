package io.github.zimbrel.qorvel.teststreams

import java.io.ByteArrayOutputStream

/** MSB-first bit writer with the Exp-Golomb codes of H.264, shared by every generated header. */
internal class BitWriter {
    private val out = ByteArrayOutputStream()
    private var current = 0
    private var count = 0

    fun bits(value: Long, width: Int): BitWriter {
        for (shift in width - 1 downTo 0) {
            current = (current shl 1) or ((value shr shift).toInt() and 1)
            if (++count == 8) {
                out.write(current)
                current = 0
                count = 0
            }
        }
        return this
    }

    fun bits(value: Int, width: Int): BitWriter = bits(value.toLong(), width)

    fun flag(set: Boolean): BitWriter = bits(if (set) 1 else 0, 1)

    /** Unsigned Exp-Golomb, ue(v). */
    fun ue(value: Int): BitWriter {
        val coded = value + 1
        val length = 32 - Integer.numberOfLeadingZeros(coded)
        return bits(0, length - 1).bits(coded, length)
    }

    /** Signed Exp-Golomb, se(v). */
    fun se(value: Int): BitWriter = ue(if (value > 0) 2 * value - 1 else -2 * value)

    fun bytes(values: ByteArray): BitWriter {
        values.forEach { bits(it.toInt() and 0xFF, 8) }
        return this
    }

    fun alignWithZeros(): BitWriter {
        while (count != 0) bits(0, 1)
        return this
    }

    /** rbsp_trailing_bits: a stop bit, then zeros to the byte boundary. */
    fun trailingBits(): BitWriter = bits(1, 1).alignWithZeros()

    fun toByteArray(): ByteArray {
        check(count == 0) { "not byte-aligned" }
        return out.toByteArray()
    }
}
