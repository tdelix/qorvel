package io.github.zimbrel.qorvel.tv.secret

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.SecretVaultContract
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith

/**
 * The Keystore vault passes the contract of every vault on API 24, Conscrypt first among the providers (the
 * app's own Application runs): the round trip succeeds and the rows are the real `source_secret`.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreSecretVaultInstrumentedTest : SecretVaultContract() {

    private val support = KeystoreVaultTestSupport()
    private var opened = 0

    @After
    fun cleanUp() = support.close()

    override fun newVault(): SecretVault = runBlocking {
        val (_, store) = support.store("keystore-vault-${opened++}.db")
        support.openVault(store).also { assertEquals(VaultStorage.ENCRYPTED_ROWS, it.storage) }
    }
}
