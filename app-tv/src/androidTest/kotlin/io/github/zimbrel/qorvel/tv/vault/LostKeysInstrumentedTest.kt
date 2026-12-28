package io.github.zimbrel.qorvel.tv.vault

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.backup.ExportOutcome
import io.github.zimbrel.qorvel.core.backup.RestoreReading
import io.github.zimbrel.qorvel.core.backup.VaultBackup
import io.github.zimbrel.qorvel.core.backup.VaultRestore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.DeviceIdStore
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingClockSkewStore
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.ChangeJournal
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.secret.KeystoreVaultTestSupport
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.io.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A device whose Keystore loses the key that everything encrypted there depends on, as some players under Android 7 do, takes its vault back with a backup
 * and the 24 words. The key, the native library and the file of the database are those of the device. Fictive values only.
 */
@RunWith(AndroidJUnit4::class)
class LostKeysInstrumentedTest {
    private val support = KeystoreVaultTestSupport()

    @After
    fun cleanUp() = support.close()

    /** What the app opens at a launch, as far as the vault needs it, on what the launch before left. */
    private class Launch(driver: SqlDriver, val rows: SourceStore, val secrets: CipherSecretVault) {
        private val io = Dispatchers.IO
        private val clock = Clock.System
        private val database = createDatabase(driver)
        private val settings = DeviceSettingStore(database, clock)
        private val identity = runBlocking { DeviceIdStore(settings, io).loadOrCreate() }
        private val hlc = HybridLogicalClock(identity, clock, BUILT, DeviceSettingHlcStore(settings, io))
        private val guard = AuthorClockGuard(clock, DeviceSettingClockSkewStore(settings, io))
        private val profiles = ProfileStore(database, clock).also { it.ensureDefault() }
        val sources = SourceRegistry(rows, secrets, io)
        val household = HouseholdVault(database, secrets, identity, clock, io)
        private val receiver = RecordReceiver(database, secrets, sources, rows, profiles, EpgMatchStore(database, io), hlc, guard, io)
        private val journal = ChangeJournal(database, household, secrets, hlc, guard, OwnSettingStore(settings), "Television", io)
        val backup = VaultBackup(database, household, journal, receiver, secrets, io)
        val restore = VaultRestore(household, receiver, io)

        suspend fun password(source: String) = secrets.get(SecretField.PASSWORD.keyOf(source))
    }

    private suspend fun launch(): Launch {
        support.closeDatabases()
        val (driver, rows) = support.store(DATABASE)
        return Launch(driver, rows, support.openVault(rows)).also { last = driver }
    }

    private lateinit var last: SqlDriver

    @Test
    fun aDeviceThatLostItsKeysTakesItsVaultBack() = runBlocking<Unit> {
        val first = launch()
        val source = first.sources.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        // A source whose list was never read is not in a backup.
        last.execute(null, "UPDATE source SET last_refreshed_at = 1", 0)
        val words = checkNotNull(first.household.prepare(DeviceDescription("Television", "android-tv"))).use { new ->
            val shown = new.words
            assertEquals(WordsCheck.MADE, new.confirm(new.asked.map { shown[it - 1] }))
            shown.joinToString(" ")
        }
        val file = Buffer()
        assertEquals(ExportOutcome.Done(emptyList()), first.backup.export(file))
        val former = first.household.members().single()
        first.sources.setOffset(source, 60)

        support.deleteKey()
        // The first launch without it writes nothing: a Keystore may say so once and be wrong.
        val doubtful = launch()
        assertEquals(VaultStorage.MEMORY_ONLY, doubtful.secrets.storage)
        assertEquals(VaultState.KEYS_NOT_KEPT, doubtful.household.state())

        val next = launch()
        assertEquals(VaultStorage.ENCRYPTED_ROWS, next.secrets.storage)
        assertEquals(VaultState.UNREADABLE, next.household.state())
        assertNull(next.password(source))
        val outcome = (next.restore.read(file, words) as RestoreReading.Found).vault.use { vault ->
            assertEquals(listOf(former.id), vault.devices.map { it.id })
            vault.restore(DeviceDescription("Television", "android-tv"), without = emptySet(), isInPlace = true)
        }
        assertEquals(RestoreOutcome.RESTORED, outcome)

        val later = launch()
        assertEquals("at the next launch", VaultState.OPEN, later.household.state())
        val (gone, here) = later.household.members()
        assertEquals("the one it was", former.id, gone.id)
        assertTrue(!gone.isActive && !gone.isThisOne)
        assertTrue(here.isActive && here.isThisOne)
        assertNotEquals(former.id, here.id)
        assertEquals("from the backup", "fictive-pass", later.password(source))
        assertEquals("changed after the backup", 60L, later.rows.get(source)?.offset_minutes)
    }

    private companion object {
        const val DATABASE = "lost-keys-test.db"
        val BUILT = Instant.fromEpochSeconds(1_700_000_000L)
    }
}
