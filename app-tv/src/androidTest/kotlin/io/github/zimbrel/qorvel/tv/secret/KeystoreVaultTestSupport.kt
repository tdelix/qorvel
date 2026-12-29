package io.github.zimbrel.qorvel.tv.secret

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.KeystoreCipher
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import kotlinx.coroutines.Dispatchers
import kotlin.time.Clock

/** Databases and Keystore alias of the vault tests, removed by [close]; never the app's own. */
internal class KeystoreVaultTestSupport : AutoCloseable {
    val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val drivers = mutableListOf<SqlDriver>()
    private val deviceKey = KeystoreCipher(ALIAS)
    private lateinit var settings: DeviceSettingStore
    private val names = mutableListOf<String>()

    fun store(name: String): Pair<SqlDriver, SourceStore> {
        if (name !in names) {
            context.deleteDatabase(name)
            names += name
        }
        val driver = DriverFactory(context, name).createDriver().also(drivers::add)
        val database = createDatabase(driver)
        settings = DeviceSettingStore(database, Clock.System)
        return driver to SourceStore(database, Clock.System)
    }

    /** One launch of the app on the last [store]. */
    suspend fun openVault(store: SourceStore): CipherSecretVault =
        openSecretVault(deviceKey, AesGcmCipher, store, settings, Dispatchers.IO)

    fun deleteKey() = deviceKey.delete()

    /** Another key under the same alias: the envelope of the data key no longer opens. */
    fun replaceKey() {
        deviceKey.create()
    }

    /** Closes every database, as the end of the process does; the files and the key stay. */
    fun closeDatabases() {
        drivers.forEach { it.close() }
        drivers.clear()
    }

    override fun close() {
        closeDatabases()
        names.forEach { context.deleteDatabase(it) }
        deleteKey()
    }

    companion object {
        const val ALIAS = "qorvel-secret-vault-test"
    }
}
