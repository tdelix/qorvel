package io.github.zimbrel.qorvel.core.secret

/** A key store holding [stored], or no key; [created] counts the keys made. */
open class FakeDeviceKey(var stored: VaultCipher? = null) : DeviceKey {
    var created = 0
        private set

    override fun existing(): VaultCipher? = stored

    override fun create(): VaultCipher = AesGcmCipher.sessionKey().also {
        stored = it
        created++
    }
}

/** Counts the uses of the key, encryptions and decryptions together. */
class CountingDeviceKey : FakeDeviceKey() {
    var calls = 0
        private set

    override fun existing(): VaultCipher? = super.existing()?.let(::Counting)

    override fun create(): VaultCipher = Counting(super.create())

    private inner class Counting(private val cipher: VaultCipher) : VaultCipher {
        override fun seal(plain: ByteArray): ByteArray = cipher.seal(plain).also { calls++ }
        override fun open(sealed: ByteArray): ByteArray = cipher.open(sealed).also { calls++ }
    }
}

/** A key store that fails at every call. */
object FailingDeviceKey : DeviceKey {
    override fun existing(): VaultCipher = throw IllegalStateException("keystore unavailable")
    override fun create(): VaultCipher = throw IllegalStateException("keystore unavailable")
}
