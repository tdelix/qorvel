package io.github.zimbrel.qorvel.server.sync

import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom

internal fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

internal fun unhex(value: String) = ByteArray(value.length / 2) { value.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

internal fun tempDirectory(): Path = Files.createTempDirectory("qorvel-test")

private val random = SecureRandom()

internal fun randomId() = hex(ByteArray(16).also(random::nextBytes))

internal fun randomHash() = ByteArray(32).also(random::nextBytes)

/** A keyring framed as the format says (two envelopes, a private part of 272 bytes), with opaque random content. The first envelopes are for [devices]. */
internal fun fakeKeyring(
    vault: String,
    version: Long,
    epoch: Long = 1,
    previous: ByteArray = ByteArray(32),
    envelopes: Int = 2,
    devices: List<String> = emptyList(),
): ByteArray {
    val privatePart = 272
    val size = 59 + 121 * envelopes + 24 + 4 + privatePart + 64
    val out = ByteBuffer.allocate(size)
    out.put(1)
    out.put(unhex(vault))
    out.putInt(version.toInt())
    out.putInt(epoch.toInt())
    out.put(previous)
    out.putShort(envelopes.toShort())
    out.put(ByteArray(121 * envelopes).also(random::nextBytes).also { all -> devices.forEachIndexed { at, device -> unhex(device).copyInto(all, 121 * at) } })
    out.put(ByteArray(24).also(random::nextBytes))
    out.putInt(privatePart)
    out.put(ByteArray(privatePart).also(random::nextBytes))
    out.put(ByteArray(64).also(random::nextBytes))
    return out.array()
}
