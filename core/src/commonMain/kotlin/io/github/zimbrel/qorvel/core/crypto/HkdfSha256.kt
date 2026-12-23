@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.zimbrel.qorvel.core.crypto

import com.ionspin.kotlin.crypto.hash.Hash
import kotlin.experimental.xor

private const val HASH_BYTES = 32
private const val BLOCK_BYTES = 64

/**
 * HMAC-SHA256 (RFC 2104) of the pieces of [message] put end to end, under a [key] of any length. The binding's own HMAC reads exactly
 * 32 bytes of key, and it has no HKDF.
 */
internal fun hmacSha256(key: ByteArray, vararg message: ByteArray): ByteArray {
    val block = ByteArray(BLOCK_BYTES)
    if (key.size > BLOCK_BYTES) {
        val hashed = sha256(key)
        hashed.copyInto(block)
        hashed.fill(0)
    } else {
        key.copyInto(block)
    }
    val innerPad = block.xorEach(0x36)
    val outerPad = block.xorEach(0x5c)
    val inner = sha256(innerPad, *message)
    return sha256(outerPad, inner).also {
        listOf(block, innerPad, outerPad, inner).forEach { it.fill(0) }
    }
}

/** First step of HKDF (RFC 5869): a key of even strength out of [ikm]. An empty [salt] counts as 32 zero bytes. */
internal fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray = hmacSha256(salt, ikm)

/** Second step of HKDF: [length] bytes out of [prk], bound to [info]. */
internal fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
    require(length in 1..255 * HASH_BYTES) { "HKDF-SHA256 gives 1 to ${255 * HASH_BYTES} bytes, not $length" }
    val output = ByteArray(length)
    var previous = ByteArray(0)
    var written = 0
    var counter = 1
    while (written < length) {
        val next = hmacSha256(prk, previous, info, byteArrayOf(counter.toByte()))
        previous.fill(0)
        previous = next
        val taken = minOf(HASH_BYTES, length - written)
        next.copyInto(output, written, endIndex = taken)
        written += taken
        counter++
    }
    previous.fill(0)
    return output
}

/** HKDF-SHA256: [length] bytes derived from [ikm] for the one use that [info] names. */
internal fun hkdfSha256(ikm: SecretBytes, info: ByteArray, length: Int, salt: ByteArray = ByteArray(0)): SecretBytes {
    val prk = ikm.read { hkdfExtract(salt, it) }
    try {
        return SecretBytes(hkdfExpand(prk, info, length))
    } finally {
        prk.fill(0)
    }
}

/** SHA-256 of the [pieces] put end to end. */
internal fun sha256(vararg pieces: ByteArray): ByteArray = Sha256().apply { pieces.forEach(::update) }.finish()

/** SHA-256 of what [update] receives, in any number of pieces. [finish] wipes the native state, which may have seen a key. */
internal class Sha256 {
    private val state = Hash.sha256Init()

    fun update(piece: ByteArray) {
        if (piece.isNotEmpty()) Hash.sha256Update(state, piece.asUByteArray())
    }

    /** To be called once. */
    fun finish(): ByteArray = Hash.sha256Final(state).asByteArray()
}

private fun ByteArray.xorEach(value: Byte) = ByteArray(size) { this[it] xor value }
