package io.github.zimbrel.qorvel.core.profile

/** PBKDF2-HMAC-SHA256 (RFC 8018) of [password], on its first block: 32 bytes. */
internal expect fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray
