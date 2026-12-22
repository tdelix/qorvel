package io.github.zimbrel.qorvel.tv.secret

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The vault's device key: an AES-256 GCM key of the Android Keystore, kept under [alias] and never
 * exported. It encrypts the vault's data key only: each use is a slow call to another process. Blocking;
 * the vault uses it on its I/O dispatcher. Some Android 7 boxes have an unstable Keystore: the vault falls
 * back to memory, and decides when a missing key is created (`openSecretVault`).
 */
class KeystoreCipher(private val alias: String = ALIAS) : DeviceKey {

    override fun existing(): VaultCipher? = (keyStore().getKey(alias, null) as? SecretKey)?.let(::AesGcmCipher)

    override fun create(): VaultCipher = AesGcmCipher(generate())

    /** Forgets the key; what it encrypted can no longer be read. */
    fun delete() = keyStore().deleteEntry(alias)

    private fun generate(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    companion object {
        const val ALIAS = "qorvel-secret-vault"
        private const val PROVIDER = "AndroidKeyStore"
    }
}
