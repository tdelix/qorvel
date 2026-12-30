package io.github.zimbrel.qorvel.core.crypto

/**
 * What the 24 words of a vault give. It holds the master key, which is never stored: it lives as long as a restore, the creation of the
 * vault, up to its storage when that one comes at once, or a change of code, and [close] wipes it. Whatever it gives is the caller's to close.
 */
internal class RecoveryKeys private constructor(private val masterKey: SecretBytes) : AutoCloseable {

    /** X25519, to which the vault keys and the backups are sealed. */
    fun sealingPair(): KeyPair {
        val privateKey = derive("recovery-x25519", 32)
        return KeyPair(x25519PublicKey(privateKey), privateKey)
    }

    /** Ed25519, whose signature takes the vault back whatever the devices did. The private key is the seed. */
    fun signingPair(): KeyPair {
        val seed = derive("recovery-ed25519", 32)
        return KeyPair(ed25519PublicKey(seed), seed)
    }

    /** The identifier of a vault created with these words. A vault keeps its own when its words change: restoring never uses this one. */
    fun newVaultId(): Identifier = derive("vault-id", Identifier.SIZE).use { id -> id.read { Identifier(it) } }

    /** Name of the file that leads from these words to their vault, on a storage made of files. */
    fun locator(): ByteArray = derive("locator", 16).use { id -> id.read { it.copyOf() } }

    /** Shown to the storage at [origin], and to no other: one storage cannot pass for the user before another. */
    fun storeToken(origin: StorageOrigin): SecretBytes = derive("store-auth" + origin.value, 32)

    /** The same, in memory of its own: each is closed by itself. */
    fun copy(): RecoveryKeys = RecoveryKeys(SecretBytes(masterKey.read { it.copyOf() }))

    override fun close() = masterKey.close()

    override fun toString(): String = "RecoveryKeys(hidden)"

    private fun derive(use: String, length: Int): SecretBytes = hkdfSha256(masterKey, label(use), length)

    companion object {
        /** From the 32 bytes of the words, which stay the caller's to close. */
        fun of(entropy: SecretBytes): RecoveryKeys {
            require(entropy.size == 32) { "a recovery code holds 32 bytes, not ${entropy.size}" }
            return RecoveryKeys(hkdfSha256(entropy, label("mk"), 32, salt = sha256(label("mk-salt"))))
        }

        private fun label(use: String): ByteArray = "qorvel/v1/$use".encodeToByteArray()
    }
}

/** A public key and its private one, wiped by [close]. */
internal class KeyPair(val publicKey: ByteArray, val privateKey: SecretBytes) : AutoCloseable {
    override fun close() = privateKey.close()

    override fun toString(): String = "KeyPair(hidden)"
}

/**
 * Scheme, host and port of a storage as RFC 6454 writes them: small ASCII letters, no default port, no path. Any other form is refused, for
 * it would give another token for the same storage. In clear, `http`, it is this very device alone: elsewhere, whoever stands between would read the tokens.
 */
internal class StorageOrigin(val value: String) {
    init {
        val parts = FORM.matchEntire(value)
        val port = parts?.groupValues?.get(4).orEmpty()
        val default = if (parts?.groupValues?.get(1) == "https") "443" else "80"
        val host = parts?.groupValues?.get(2).orEmpty()
        val isSafe = parts?.groupValues?.get(1) == "https" || host in THIS_DEVICE
        val hostInOneForm = when {
            host.startsWith("[") -> host.removeSurrounding("[", "]").let { it == shortestIpv6(it) }
            // Which of these names are right depends on the browser.
            INTERNATIONAL.containsMatchIn(host) -> false
            // A browser reads such a host as an IPv4 address, whatever the way it is written.
            ENDS_IN_NUMBER.containsMatchIn(host) -> IPV4.matches(host)
            else -> true
        }
        require(parts != null && isSafe && hostInOneForm && port != default && (port.isEmpty() || port.toInt() <= 65535)) { "not the origin of a storage" }
    }

    private companion object {
        val FORM = Regex("(https?)://([a-z0-9]([a-z0-9.-]*[a-z0-9])?|\\[[0-9a-f:]+])(?::([1-9][0-9]{0,4}))?")
        val THIS_DEVICE = setOf("localhost", "127.0.0.1", "[::1]")
        val INTERNATIONAL = Regex("(^|\\.)xn--")
        val ENDS_IN_NUMBER = Regex("(^|\\.)([0-9]+|0x[0-9a-f]*)$")
        val IPV4 = Regex("((25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])(\\.(?!$)|$)){4}")
        const val IPV6_GROUPS = 8

        /** The one way to write [address] (RFC 5952): no leading zero, `::` for the first of the longest runs of zeros. Null when it is none. */
        fun shortestIpv6(address: String): String? {
            val sides = address.split("::").map { side -> if (side.isEmpty()) emptyList() else side.split(":") }
            val given = sides.sumOf { it.size }
            val complete = if (sides.size == 2) given < IPV6_GROUPS else sides.size == 1 && given == IPV6_GROUPS
            if (!complete || sides.flatten().any { it.length !in 1..4 }) return null
            val zeros = List(IPV6_GROUPS - given) { "0" }
            val groups = (sides.first() + zeros + sides.drop(1).flatten()).map { it.toInt(16).toString(16) }
            val runs = groups.indices.associateWith { start -> groups.drop(start).takeWhile { it == "0" }.size }
            val (start, length) = runs.maxBy { it.value }
            if (length < 2) return groups.joinToString(":")
            return groups.take(start).joinToString(":") + "::" + groups.drop(start + length).joinToString(":")
        }
    }
}

/** Whether [text] is the address of a storage that a token may be shown to: its scheme, host and port in the one way to write them. */
fun isStorageOrigin(text: String): Boolean = try {
    StorageOrigin(text)
    true
} catch (_: IllegalArgumentException) {
    false
}
