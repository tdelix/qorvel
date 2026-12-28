package io.github.zimbrel.qorvel.spec.store

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.time.Duration

/** What a storage can do. A case that needs a capability the subject does not have is skipped, not failed. */
enum class Capability {
    /** `append` and `readSince`. */
    Journal,

    /** Attachments and `putSnapshot`. */
    Blobs,
    Snapshots,

    /** `keyring`, `keyringVersion`, `keyringBranches`. */
    KeyringRead,

    /** `swapKeyring`. */
    KeyringSwap,

    /** Compare-and-swap on the keyring: a stale `expected` is refused. Without it, the fork variant of the case is played. */
    ConditionalKeyring,

    /** The subject can move its clock forward, for what happens after 30 days. */
    ControlledClock,
}

/**
 * A storage to test, with a vault created and its first keyring in force. [advance] moves its clock forward when it has
 * [Capability.ControlledClock]. [recovery] is set when the storage can change the recovery code, with [recoveryHash] its first pointer.
 */
class Subject(
    val store: SyncStore,
    val vault: String,
    val firstKeyring: ByteArray,
    val capabilities: Set<Capability>,
    val advance: (Duration) -> Unit = {},
    val recovery: RecoveryStore? = null,
    val recoveryHash: ByteArray? = null,
)

/** Builders of the sealed bytes the cases send; the contents are random, only the clear framing is real. */
object Sealed {
    private val random = SecureRandom()

    fun id() = hex(ByteArray(16).also(random::nextBytes))

    fun hash() = ByteArray(32).also(random::nextBytes)

    /** An entry as `format-v1` § 7 frames it, of [tier] bytes of padded content. */
    fun entry(id: String = id(), epoch: Long = 1, tier: Int = 256): ByteArray {
        val out = ByteBuffer.allocate(45 + tier + 16)
        out.put(1)
        out.putInt(epoch.toInt())
        out.put(unhex(id))
        out.put(ByteArray(24 + tier + 16).also(random::nextBytes))
        return out.array()
    }

    /** A keyring as § 10 frames it (two envelopes, a private part of 272 bytes). */
    fun keyring(vault: String, version: Long, epoch: Long = 1, previous: ByteArray = ByteArray(32), envelopes: Int = 2): ByteArray {
        val privatePart = 272
        val out = ByteBuffer.allocate(59 + 121 * envelopes + 24 + 4 + privatePart + 64)
        out.put(1)
        out.put(unhex(vault))
        out.putInt(version.toInt())
        out.putInt(epoch.toInt())
        out.put(previous)
        out.putShort(envelopes.toShort())
        out.put(ByteArray(121 * envelopes).also(random::nextBytes))
        out.put(ByteArray(24).also(random::nextBytes))
        out.putInt(privatePart)
        out.put(ByteArray(privatePart).also(random::nextBytes))
        out.put(ByteArray(64).also(random::nextBytes))
        return out.array()
    }

    /** The keyring that follows [current] in the chain of `vault`. */
    fun next(vault: String, current: ByteArray, epoch: Long = 1, envelopes: Int = 2): ByteArray {
        val framing = checkNotNull(KeyringFraming.parse(current))
        return keyring(vault, framing.version + 1, epoch, sha256(current), envelopes)
    }

    /** A snapshot header as § 9 frames it: the epoch (1 unless told), the attachment it names, then 300 sealed bytes. */
    fun header(blob: String = id(), epoch: Long = 1): ByteArray {
        val out = ByteBuffer.allocate(45 + 256 + 16)
        out.put(1)
        out.putInt(epoch.toInt())
        out.put(unhex(blob))
        out.put(ByteArray(24 + 256 + 16).also(random::nextBytes))
        return out.array()
    }

    fun blob(size: Int) = ByteArray(size).also(random::nextBytes)
}
