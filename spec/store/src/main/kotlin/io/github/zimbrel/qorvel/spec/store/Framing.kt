package io.github.zimbrel.qorvel.spec.store

import java.security.MessageDigest

fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

fun unhex(value: String) = ByteArray(value.length / 2) { value.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

private fun u16(bytes: ByteArray, at: Int) = ((bytes[at].toInt() and 0xff) shl 8) or (bytes[at + 1].toInt() and 0xff)

private fun u32(bytes: ByteArray, at: Int): Long = (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (bytes[at + i].toLong() and 0xff) }

/** The clear part of a sealed entry (format-v1 § 7). */
class EntryFraming(val id: String, val epoch: Long) {
    companion object {
        private const val MIN_SIZE = 45 + 256 + 16

        fun parse(bytes: ByteArray): EntryFraming? {
            if (bytes.size < MIN_SIZE || bytes[0] != 1.toByte()) return null
            val epoch = u32(bytes, 1)
            if (epoch < 1) return null
            return EntryFraming(hex(bytes.copyOfRange(5, 21)), epoch)
        }
    }
}

/** The clear part of a sealed keyring (format-v1 § 10). */
class KeyringFraming(val vault: String, val version: Long, val epoch: Long, val previousHash: ByteArray) {
    companion object {
        fun parse(bytes: ByteArray): KeyringFraming? {
            if (bytes.size < 59 || bytes[0] != 1.toByte()) return null
            val envelopes = u16(bytes, 57)
            if (envelopes == 0) return null
            val lengthAt = 59 + 121 * envelopes + 24
            if (bytes.size < lengthAt + 4) return null
            val privateSize = u32(bytes, lengthAt)
            if (privateSize < 16 + 256) return null
            val signedEnd = lengthAt + 4L + privateSize + 64
            if (bytes.size.toLong() != signedEnd && bytes.size.toLong() != signedEnd + 64) return null
            val version = u32(bytes, 17)
            val epoch = u32(bytes, 21)
            val previous = bytes.copyOfRange(25, 57)
            if (version < 1 || epoch < 1) return null
            if (version == 1L && previous.any { it != 0.toByte() }) return null
            return KeyringFraming(hex(bytes.copyOfRange(1, 17)), version, epoch, previous)
        }
    }
}
