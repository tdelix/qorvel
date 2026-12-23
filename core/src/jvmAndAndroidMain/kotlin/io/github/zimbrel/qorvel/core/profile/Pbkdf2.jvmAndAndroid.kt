package io.github.zimbrel.qorvel.core.profile

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

private const val HMAC = "HmacSHA256"

/** The number of the only block. */
private val FIRST_BLOCK = byteArrayOf(0, 0, 0, 1)

/** Written on [Mac]: `SecretKeyFactory` has PBKDF2WithHmacSHA256 from Android 8 only. */
internal actual fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
    val mac = Mac.getInstance(HMAC).apply { init(SecretKeySpec(password, HMAC)) }
    mac.update(salt)
    val round = mac.doFinal(FIRST_BLOCK)
    val result = round.copyOf()
    repeat(iterations - 1) {
        mac.update(round)
        mac.doFinal(round, 0)
        for (i in result.indices) result[i] = result[i] xor round[i]
    }
    return result
}
