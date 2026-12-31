package io.github.zimbrel.qorvel.core.crypto

/** [value] in 4 bytes, the strongest first. */
internal fun u32(value: Long): ByteArray {
    require(value in 0..0xffff_ffffL) { "$value does not fit in 32 bits" }
    return ByteArray(Int.SIZE_BYTES) { (value shr 24 - 8 * it).toByte() }
}

/** The number that [u32] wrote at [index] of [bytes]. */
internal fun readU32(bytes: ByteArray, index: Int): Long =
    (index until index + Int.SIZE_BYTES).fold(0L) { value, at -> value shl 8 or (bytes[at].toLong() and 0xff) }

internal fun u16(value: Int): ByteArray {
    require(value in 0..0xffff) { "$value does not fit in 16 bits" }
    return byteArrayOf((value shr 8).toByte(), value.toByte())
}

/** The number that [u16] wrote at [index] of [bytes]. */
internal fun readU16(bytes: ByteArray, index: Int): Int = (bytes[index].toInt() and 0xff shl 8) or (bytes[index + 1].toInt() and 0xff)
