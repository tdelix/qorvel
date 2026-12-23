package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

/** First byte of a padding, before its zeros. */
internal const val PADDING_MARK = 0x80.toByte()

/** The lengths that sealed data may have, in ascending order: the storage learns which one, not the length of the data. */
internal class PaddingTiers(private val tiers: List<Int>) {

    /** The smallest tier that holds [size] bytes and at least one of padding; null when none does. */
    fun above(size: Int): Int? = tiers.firstOrNull { it > size }

    operator fun contains(paddedSize: Int): Boolean = paddedSize in tiers

    companion object {
        /** Journal entries, headers of snapshots and private part of a keyring. */
        val ENTRY = PaddingTiers(listOf(256, 1_024) + (12..19).map { 1 shl it })

        /** Attachments: up to 1 MiB, then a tier for each MiB, 50 at most. */
        val ATTACHMENT = PaddingTiers((16..20).map { 1 shl it } + (2..50).map { it shl 20 })
    }
}

/** [data], the byte 80, then zeros up to a tier. Refused when it fits none. */
internal fun pad(data: ByteArray, tiers: PaddingTiers): ByteArray {
    val tier = tiers.above(data.size) ?: throw RefusedBytesException(Check.TOO_LARGE)
    return data.copyOf(tier).also { it[data.size] = PADDING_MARK }
}

/** What [pad] was given. Any other padding is refused, a tier larger than needed too: one content has one padded form. */
internal fun unpad(padded: ByteArray, tiers: PaddingTiers): ByteArray {
    val size = padded.indexOfLast { it != 0.toByte() }
    if (size < 0 || padded[size] != PADDING_MARK || tiers.above(size) != padded.size) throw RefusedBytesException(Check.PADDING)
    return padded.copyOf(size)
}
