package io.github.zimbrel.qorvel.tv.secret

import android.app.Application
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.core.app.ApplicationProvider
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.KeystoreCipher
import io.github.zimbrel.qorvel.core.secret.UnreadableCipherTextException
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import kotlin.time.Clock

/**
 * What the versions already installed wrote stays readable: the alias of the key and the bytes of the vault are those of a database one
 * of them left. The key store is a stand-in, which the key of that database was put in. Without the app of the other tests, whose graph
 * opens a vault of its own as it starts, on the same key store. Fictive values only.
 */
@Config(application = Application::class)
@RunWith(RobolectricTestRunner::class)
class KeystoreCipherTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val keyStore = FakeAndroidKeyStore()
    private lateinit var driver: SqlDriver

    @Before
    fun setUp() {
        Security.addProvider(keyStore)
        driver = DriverFactory(context, DB_NAME).createDriver()
    }

    @After
    fun tearDown() {
        Security.removeProvider(keyStore.name)
        driver.close()
        context.deleteDatabase(DB_NAME)
    }

    /** Written out rather than taken from the class: another alias would leave every installed app without its key. */
    @Test
    fun aVaultLeftByAnEarlierVersionOpensAsItIs() = runBlocking {
        keyStore.held["qorvel-secret-vault"] = FORMER_KEY
        val database = createDatabase(driver)
        val settings = DeviceSettingStore(database, Clock.System).apply { put("vault_data_key", FORMER_ENVELOPE) }
        val rows = SourceStore(database, Clock.System).apply { putSecret("src-1", Base64.decode(FORMER_ROW)) }
        ShadowLog.clear()

        val vault = openSecretVault(KeystoreCipher(), AesGcmCipher, rows, settings, Dispatchers.IO)

        assertEquals(VaultStorage.ENCRYPTED_ROWS, vault.storage)
        assertEquals(FAKE_USER, vault.get("src-1/user"))
        assertEquals(FAKE_PASS, vault.get("src-1/pass"))
        assertNull("no other key is made", keyStore.asked)
        assertEquals("nor is anything written again", FORMER_ENVELOPE, settings.get("vault_data_key"))
        assertArrayEquals(Base64.decode(FORMER_ROW), rows.allSecrets().getValue("src-1"))
        val logs = ShadowLog.getLogs().joinToString("\n") { "${it.msg} ${it.throwable?.stackTraceToString()}" }
        for (secret in listOf(FAKE_USER, FAKE_PASS, FORMER_ENVELOPE, FORMER_ROW)) assertTrue("nothing of it in the logs", secret !in logs)
    }

    @Test
    fun theKeyIsMadeForTheSameUseUnderTheSameAlias() {
        assertNull(KeystoreCipher().existing())
        val sealed = KeystoreCipher().create().seal(FAKE_PASS.encodeToByteArray())

        val asked = checkNotNull(keyStore.asked)
        assertEquals("qorvel-secret-vault", asked.keystoreAlias)
        assertEquals(KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT, asked.purposes)
        assertEquals(listOf("GCM"), asked.blockModes.toList())
        assertEquals(listOf("NoPadding"), asked.encryptionPaddings.toList())
        assertEquals(256, asked.keySize)
        // An IV of 12 bytes before, a tag of 16 after.
        assertEquals(12 + FAKE_PASS.length + 16, sealed.size)
        assertEquals(FAKE_PASS, KeystoreCipher().existing()!!.open(sealed).decodeToString())
        KeystoreCipher().delete()
        assertNull(KeystoreCipher().existing())
    }

    /** The error of another key goes to the logs: it is to tell nothing of what it could not open. */
    @Test
    fun whatAnotherKeySealedIsRefusedWithoutAWordOfIt() {
        keyStore.held["qorvel-secret-vault"] = SecretKeySpec(ByteArray(32) { 1 }, "AES")
        val refusal = assertThrows(UnreadableCipherTextException::class.java) { KeystoreCipher().existing()!!.open(Base64.decode(FORMER_ENVELOPE)) }
        assertEquals("cipher text not sealed under this key", refusal.message)
        assertNull(refusal.cause)
    }

    private companion object {
        const val DB_NAME = "keystore-cipher-test.db"
        const val FAKE_USER = "fake-user"
        const val FAKE_PASS = "fake-pass"

        /** What the vault left in the database under [FORMER_KEY], sealed by an earlier version of the app; never to be made again. */
        const val FORMER_ENVELOPE = "3aJ5HcQJVRwXTjHUAHxHdqDJNbvUdIGkvAotX+o6s2ZZfmp95d6M0FLRCpcRgL+huP/cDqhKeQob9HotdFgrStwO/E0a1mNTXrV5RAQ="
        const val FORMER_ROW = "xtc0SXAppDk6lzxBvW/9gg1KzmY/0yNE7YcSJ2OY2YYg5SJrxT3f4t+F5bvi0kSVMIzrSvMAIhZGGVZCc/MIFmfCVA=="
        val FORMER_KEY: SecretKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    }
}

/** Holds the keys [held] by their alias where the JVM has no key store of Android, and keeps what the last one was [asked] to be. */
@Suppress("DEPRECATION")
private class FakeAndroidKeyStore : Provider("AndroidKeyStore", 1.0, "A stand-in for tests") {
    val held = mutableMapOf<String, SecretKey>()
    var asked: KeyGenParameterSpec? = null
        private set

    init {
        putService(Made("KeyStore", "AndroidKeyStore") { Store() })
        putService(Made("KeyGenerator", "AES") { Generator() })
    }

    private inner class Made(type: String, algorithm: String, private val make: () -> Any) :
        Service(this@FakeAndroidKeyStore, type, algorithm, "none", null, null) {
        override fun newInstance(constructorParameter: Any?): Any = make()
    }

    private inner class Generator : KeyGeneratorSpi() {
        override fun engineInit(random: SecureRandom?) = error("not asked for")
        override fun engineInit(keysize: Int, random: SecureRandom?) = error("not asked for")

        override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
            asked = params as KeyGenParameterSpec
        }

        override fun engineGenerateKey(): SecretKey =
            SecretKeySpec(ByteArray(asked!!.keySize / 8).also(SecureRandom()::nextBytes), "AES").also { held[asked!!.keystoreAlias] = it }
    }

    private inner class Store : KeyStoreSpi() {
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineGetKey(alias: String?, password: CharArray?): Key? = held[alias]
        override fun engineDeleteEntry(alias: String?) {
            held.remove(alias)
        }

        override fun engineAliases(): Enumeration<String> = Collections.enumeration(held.keys)
        override fun engineContainsAlias(alias: String?) = alias in held
        override fun engineSize() = held.size
        override fun engineIsKeyEntry(alias: String?) = alias in held
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = error("not asked for")
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = error("not asked for")
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = error("not asked for")
        override fun engineStore(stream: OutputStream?, password: CharArray?) = error("not asked for")
    }
}
