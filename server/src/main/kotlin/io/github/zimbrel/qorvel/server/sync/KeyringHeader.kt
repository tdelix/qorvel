package io.github.zimbrel.qorvel.server.sync

/**
 * The part of a keyring that a storage can read: format, vault, version, epoch, hash of the previous keyring, whom the vault key is sealed to, and the
 * sizes that frame the rest. The envelopes themselves, the private part and the signatures are opaque to it.
 */
class KeyringHeader(
    val vault: String,
    val version: Long,
    val epoch: Long,
    val previousHash: ByteArray,

    /** The active devices, and [RECOVERY_DEVICE_ID]: whoever holds no envelope reads nothing of the vault. */
    val recipients: Set<String>,

    /** How many envelopes there are, those of a same recipient included. */
    private val envelopes: Int,
) {
    /**
     * Whether it may come after [base], the header of a keyring of hash [hash]: the next version of the same vault, under the same epoch or the next one, as a device
     * writes it. A later epoch would let entries in that nobody reads, and that no snapshot stands for.
     */
    fun follows(base: KeyringHeader, hash: ByteArray): Boolean = vault == base.vault && version == base.version + 1 && constantTimeEquals(previousHash, hash) &&
        epoch in base.epoch..base.epoch + 1 && envelopes <= MAX_ENVELOPES

    companion object {
        /** 256 devices and the 24 words. */
        const val MAX_ENVELOPES = 257
        private const val ENVELOPES_AT = 57
        private const val ENVELOPE_SIZE = 121
        private const val SIGNATURE_SIZE = 64
        private const val MIN_PRIVATE = 16 + 256

        /** The header of [bytes], or null when they are not framed like a keyring. */
        fun parse(bytes: ByteArray): KeyringHeader? {
            if (bytes.size < ENVELOPES_AT + 2 || bytes[0] != 1.toByte()) return null
            val envelopes = u16(bytes, ENVELOPES_AT)
            if (envelopes == 0) return null
            val lengthAt = ENVELOPES_AT + 2 + ENVELOPE_SIZE * envelopes + 24
            if (bytes.size < lengthAt + 4) return null
            val privateSize = u32(bytes, lengthAt)
            if (privateSize < MIN_PRIVATE) return null
            val signedEnd = lengthAt + 4L + privateSize + SIGNATURE_SIZE
            if (bytes.size.toLong() != signedEnd && bytes.size.toLong() != signedEnd + SIGNATURE_SIZE) return null
            val version = u32(bytes, 17)
            val epoch = u32(bytes, 21)
            val previous = bytes.copyOfRange(25, 57)
            if (version < 1 || epoch < 1) return null
            if (version == 1L && previous.any { it != 0.toByte() }) return null
            val vault = bytes.copyOfRange(1, 17).joinToString("") { "%02x".format(it) }
            val recipients = (0 until envelopes).mapTo(HashSet()) { at -> (ENVELOPES_AT + 2 + ENVELOPE_SIZE * at).let { bytes.copyOfRange(it, it + 16) }.joinToString("") { "%02x".format(it) } }
            return KeyringHeader(vault, version, epoch, previous, recipients, envelopes)
        }

        private fun u16(bytes: ByteArray, at: Int) = ((bytes[at].toInt() and 0xff) shl 8) or (bytes[at + 1].toInt() and 0xff)

        private fun u32(bytes: ByteArray, at: Int): Long =
            (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (bytes[at + i].toLong() and 0xff) }
    }
}
