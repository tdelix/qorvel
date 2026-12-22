package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The checks under the names that spec/crypto/vectors-v1.json gives them. */
private val checks = mapOf(
    "version" to RefusedBytesException.Check.VERSION,
    "length" to RefusedBytesException.Check.LENGTH,
    "publicKey" to RefusedBytesException.Check.PUBLIC_KEY,
    "decryption" to RefusedBytesException.Check.DECRYPTION,
    "padding" to RefusedBytesException.Check.PADDING,
    "tooLarge" to RefusedBytesException.Check.TOO_LARGE,
    "content" to RefusedBytesException.Check.CONTENT,
    "author" to RefusedBytesException.Check.AUTHOR,
    "signature" to RefusedBytesException.Check.SIGNATURE,
    "hash" to RefusedBytesException.Check.HASH,
)

/** Fails unless [block] is refused by the check that the vectors call [error], and by that one. */
internal fun assertRefused(error: String, name: String, block: () -> Unit) {
    assertEquals(checks.getValue(error), assertFailsWith<RefusedBytesException>(name) { block() }.check, name)
}
