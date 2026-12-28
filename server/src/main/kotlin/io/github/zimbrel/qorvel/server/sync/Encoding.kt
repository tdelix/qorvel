package io.github.zimbrel.qorvel.server.sync

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

private val ID_PATTERN = Regex("^[0-9a-f]{32}$")
private val BASE64URL_PATTERN = Regex("^[A-Za-z0-9_-]+$")

/** Identifiers cross the API as 32 lowercase hexadecimal characters (16 bytes). */
fun isId(value: String): Boolean = ID_PATTERN.matches(value)

/** The reserved identifier of the recovery pair, which no device may take. */
const val RECOVERY_DEVICE_ID = "00000000000000000000000000000000"

fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

/** Decodes base64url without padding, strictly; null when [value] is anything else. */
fun decodeBase64Url(value: String): ByteArray? =
    if (BASE64URL_PATTERN.matches(value) && value.length % 4 != 1) Base64.getUrlDecoder().decode(value) else null

fun encodeBase64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

/** True when both arrays are equal, in a time that does not depend on where they differ. */
fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

/** A device token: 32 random bytes. */
fun newToken(random: SecureRandom): ByteArray = ByteArray(32).also(random::nextBytes)
