package io.github.zimbrel.qorvel.core.secret

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The data key of the vault under the device key: when it is made, kept, waited for and replaced. */
class DataKeyTest {

    private val driver: SqlDriver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val rows = SourceStore(database, FixedClock(FIXED_INSTANT))
    private val settings = DeviceSettingStore(database, FixedClock(FIXED_INSTANT))

    /** Every data key drawn, as bytes the vault cannot erase. */
    private val drawn = mutableListOf<ByteArray>()
    private val recordingKeys = object : DataKeys by AesGcmCipher.Companion {
        override fun draw(): ByteArray = AesGcmCipher.draw().also { drawn += it.copyOf() }
    }

    @AfterTest
    fun closeDriver() = driver.close()

    /** One launch of the app on the same database. */
    private suspend fun launch(key: DeviceKey, on: SecretRows = rows, dataKeys: DataKeys = recordingKeys) =
        openSecretVault(key, dataKeys, on, settings, EmptyCoroutineContext)

    private fun envelope(): String? = settings.get(DataKeyEnvelope.SETTING_KEY)

    private fun noted(): Boolean = MissingKeyNote(settings).isSet

    /** A device key that has kept "fake-user" for src-1 at a first launch. */
    private suspend fun usedKey() = FakeDeviceKey().also { launch(it).put("src-1/user", "fake-user") }

    // --- the ordinary launches

    @Test
    fun theFirstLaunchKeepsADataKeyThatTheNextOnesReadBack() = runTest {
        val key = FakeDeviceKey()
        val first = launch(key)
        first.put("src-1/user", "fake-user")
        val column = first.encrypt("http://stream.invalid/live/fake/fake/1.ts")
        val kept = envelope()

        val second = launch(key)

        assertEquals(VaultStorage.ENCRYPTED_ROWS, second.storage)
        assertEquals("fake-user", second.get("src-1/user"))
        assertEquals("http://stream.invalid/live/fake/fake/1.ts", second.decrypt(column))
        assertEquals(1, key.created)
        assertEquals(1, drawn.size)
        assertEquals(kept, envelope())
        assertNull(settings.get(MissingKeyNote.SETTING_KEY), "an ordinary launch writes no note")
    }

    @Test
    fun openingAKeptDataKeyTakesOneCallToTheDeviceKey() = runTest {
        val key = CountingDeviceKey()
        launch(key)
        val before = key.calls
        val vault = launch(key)
        repeat(50) { vault.decrypt(vault.encrypt("fake-$it")) }
        vault.put("src-1/user", "fake-user")
        assertEquals(1, key.calls - before)
    }

    @Test
    fun theDataKeyIsNeverStoredInClearNorPrinted() = runTest {
        val vault = launch(FakeDeviceKey())
        vault.put("src-1/user", "fake-user")

        val dataKey = drawn.single()
        val sealed = Base64.decode(assertNotNull(envelope()))
        assertFalse(sealed.containsSequence(dataKey))
        assertFalse(rows.allSecrets().getValue("src-1").containsSequence(dataKey))
        val printed = "$vault ${AesGcmCipher.cipher(dataKey)} ${UnreadableCipherTextException()}"
        for (text in listOf(Base64.encode(dataKey), dataKey.toHexString())) {
            assertFalse(text in printed)
            assertFalse(text in envelope()!!)
        }
    }

    @Test
    fun theEnvelopeIsStoredBeforeTheKeyEncryptsARow() = runTest {
        val key = FakeDeviceKey()
        var envelopeAtFirstRow: String? = null
        val watching = object : SecretRows by rows {
            override fun putSecret(sourceId: String, cipher: ByteArray) {
                envelopeAtFirstRow = envelope()
                rows.putSecret(sourceId, cipher)
            }
        }
        launch(key, watching).put("src-1/user", "fake-user")
        assertNotNull(envelopeAtFirstRow)
        assertEquals(envelopeAtFirstRow, envelope())
    }

    // --- a process killed, or a write that fails, while the data key is made

    @Test
    fun aDeviceKeyWhoseEnvelopeWasNeverWrittenIsUsedAtTheNextLaunch() = runTest {
        val key = FakeDeviceKey(AesGcmCipher.sessionKey())
        assertEquals(VaultStorage.ENCRYPTED_ROWS, launch(key).storage)
        assertEquals(0, key.created)
    }

    @Test
    fun anEnvelopeThatCannotBeWrittenLeavesNoRowUnderItsKey() = runTest {
        refuseSetting(DataKeyEnvelope.SETTING_KEY)
        val key = FakeDeviceKey()
        // Memory for the whole session would be a lasting answer to a passing failure: the opening can be made again.
        assertFails { launch(key) }
        assertEquals(emptyMap(), rows.allSecrets())

        acceptSettings()
        assertEquals(VaultStorage.ENCRYPTED_ROWS, launch(key).storage)
    }

    /** Killed after the new device key, before the new envelope: the old one no longer opens, and the note is still there. */
    @Test
    fun aReplacementCutShortIsTakenUpAtTheNextLaunch() = runTest {
        val key = usedKey()
        key.stored = null
        launch(key)
        val old = envelope()
        refuseSetting(DataKeyEnvelope.SETTING_KEY)
        assertFails { launch(key) }
        assertEquals(old, envelope())
        assertTrue(noted())

        acceptSettings()
        val vault = launch(key)
        assertEquals(VaultStorage.ENCRYPTED_ROWS, vault.storage)
        assertFalse(noted())
        vault.put("src-1/user", "fake-user-again")
        assertEquals("fake-user-again", launch(key).get("src-1/user"))
        assertEquals(2, key.created, "the device key made by the launch cut short is used")
    }

    /** Killed between the new envelope and the end of the note: the envelope opens, the note goes. */
    @Test
    fun aNoteLeftBehindByAKilledProcessGoesAtTheNextLaunch() = runTest {
        val key = usedKey()
        MissingKeyNote(settings).set()
        assertEquals("fake-user", launch(key).get("src-1/user"))
        assertFalse(noted())
    }

    @Test
    fun aKeyThatTheStoreDoesNotKeepEncryptsNothing() = runTest {
        val forgetful = object : DeviceKey {
            override fun existing(): VaultCipher? = null
            override fun create(): VaultCipher = AesGcmCipher.sessionKey()
        }
        assertEquals(VaultStorage.MEMORY_ONLY, launch(forgetful).storage)
        assertNull(envelope())
    }

    // --- the device key is missing

    @Test
    fun aMissingKeyStaysInMemoryForTheSessionAndIsNoted() = runTest {
        val key = usedKey()
        key.stored = null
        val row = rows.allSecrets().getValue("src-1")
        val kept = envelope()

        val vault = launch(key)
        vault.put("src-1/user", "other-fake-user")

        assertEquals(VaultStorage.MEMORY_ONLY, vault.storage)
        assertEquals(1, key.created, "no second key yet")
        assertContentEquals(row, rows.allSecrets().getValue("src-1"))
        assertEquals(kept, envelope())
        assertEquals("true", settings.get(MissingKeyNote.SETTING_KEY))
    }

    @Test
    fun aMissingKeyIsWaitedForEvenWithoutAnyRow() = runTest {
        val key = FakeDeviceKey()
        launch(key)
        key.stored = null
        assertEquals(VaultStorage.MEMORY_ONLY, launch(key).storage, "columns may be encrypted without a row")
        assertTrue(noted())
    }

    @Test
    fun rowsWithoutAnyEnvelopeAreWaitedForToo() = runTest {
        rows.putSecret("src-1", byteArrayOf(1, 2, 3))
        val key = FakeDeviceKey(AesGcmCipher.sessionKey())
        assertEquals(VaultStorage.MEMORY_ONLY, launch(key).storage)
        assertEquals(VaultStorage.ENCRYPTED_ROWS, launch(key).storage)
    }

    @Test
    fun aKeyFoundAgainReadsTheRowsAndClearsTheNote() = runTest {
        val key = usedKey()
        val stored = key.stored
        key.stored = null
        launch(key)

        key.stored = stored
        val vault = launch(key)
        assertEquals(VaultStorage.ENCRYPTED_ROWS, vault.storage)
        assertEquals("fake-user", vault.get("src-1/user"))

        // The next absence is a first one again.
        key.stored = null
        assertEquals(VaultStorage.MEMORY_ONLY, launch(key).storage)
        assertEquals(1, key.created)
    }

    @Test
    fun aKeyStillMissingAtTheNextLaunchIsReplacedAndTheSecretsAskedAgain() = runTest {
        val key = usedKey()
        key.stored = null
        launch(key)

        val vault = launch(key)

        assertEquals(VaultStorage.ENCRYPTED_ROWS, vault.storage)
        assertEquals(2, key.created)
        assertNull(vault.get("src-1/user"))
        vault.put("src-1/user", "fake-user-again")
        assertEquals("fake-user-again", launch(key).get("src-1/user"))
        assertFalse(noted())
    }

    // --- the envelope does not open

    @Test
    fun anEnvelopeUnreadableOnceIsKeptAndOpensAgain() = runTest {
        val key = usedKey()
        val stored = key.stored
        val kept = envelope()
        key.stored = AesGcmCipher.sessionKey()

        assertEquals(VaultStorage.MEMORY_ONLY, launch(key).storage)
        assertTrue(noted())
        assertEquals(kept, envelope())

        key.stored = stored
        assertEquals("fake-user", launch(key).get("src-1/user"))
        assertFalse(noted())
    }

    @Test
    fun anEnvelopeUnreadableTwiceIsReplacedUnderTheSameDeviceKey() = runTest {
        val key = usedKey()
        for (damaged in listOf("not base64 !", Base64.encode(ByteArray(80)), "")) {
            settings.put(DataKeyEnvelope.SETTING_KEY, damaged)
            assertEquals(VaultStorage.MEMORY_ONLY, launch(key).storage)
            assertEquals(damaged, envelope())
            assertEquals(VaultStorage.ENCRYPTED_ROWS, launch(key).storage)
        }
        assertEquals(1, key.created)
    }

    /** A wrong key accepted once would encrypt rows that the right one never opens. */
    @Test
    fun aKeyStoreThatReturnsGarbageIsNotTrustedWithAKey() = runTest {
        val key = usedKey()
        val good = assertNotNull(key.stored)
        val before = rows.allSecrets().getValue("src-1")
        key.stored = object : VaultCipher by good {
            override fun open(sealed: ByteArray) = ByteArray(good.open(sealed).size)
        }
        val vault = launch(key)
        vault.put("src-1/user", "other-fake-user")
        assertEquals(VaultStorage.MEMORY_ONLY, vault.storage)
        assertContentEquals(before, rows.allSecrets().getValue("src-1"))
    }

    // --- the database fails

    @Test
    fun aDatabaseThatCannotNoteAMissingKeyDoesNotCountAsAFirstAbsence() = runTest {
        val key = usedKey()
        val stored = key.stored
        key.stored = null
        refuseSetting(MissingKeyNote.SETTING_KEY)
        assertFails { launch(key) }
        acceptSettings()

        assertEquals(VaultStorage.MEMORY_ONLY, launch(key).storage)
        key.stored = stored
        assertEquals("fake-user", launch(key).get("src-1/user"))
    }

    // --- the key store fails

    @Test
    fun aKeyStoreThatFailsOpensAMemoryOnlyVault() = runTest {
        val vault = launch(FailingDeviceKey)
        vault.put("src-1/pass", "fake-pass")

        assertEquals(VaultStorage.MEMORY_ONLY, vault.storage)
        assertEquals(emptyMap(), rows.allSecrets())
        assertNull(envelope())
        assertEquals("fake-pass", vault.get("src-1/pass"))
    }

    @Test
    fun aFailureLeavesTheRowsAndTheEnvelopeUntouched() = runTest {
        val key = usedKey()
        val row = rows.allSecrets().getValue("src-1")
        val kept = envelope()

        val vault = launch(FailingDeviceKey)
        vault.put("src-1/user", "other-fake-user")
        vault.remove("src-1/user")

        assertNull(vault.get("src-1/user"))
        assertContentEquals(row, rows.allSecrets().getValue("src-1"))
        assertEquals(kept, envelope())
        assertEquals("fake-user", launch(key).get("src-1/user"))
    }

    @Test
    fun aKeyStoreThatFailsIsNeitherNotedNorTakenForAMissingKey() = runTest {
        val key = usedKey()
        assertEquals(VaultStorage.MEMORY_ONLY, launch(FailingDeviceKey).storage)
        assertFalse(noted())

        key.stored = null
        launch(key)
        launch(FailingDeviceKey)
        assertTrue(noted(), "a failure says nothing of the key")
        assertEquals(1, key.created)
    }

    /** The key is found, its use fails: no answer about the envelope, however often. */
    @Test
    fun aDeviceKeyThatCannotBeUsedNeverCostsTheEnvelope() = runTest {
        val key = usedKey()
        val stored = key.stored
        val kept = envelope()
        key.stored = object : VaultCipher {
            override fun seal(plain: ByteArray) = throw IllegalStateException("keystore unavailable")
            override fun open(sealed: ByteArray) = throw IllegalStateException("keystore unavailable")
        }
        repeat(3) { assertEquals(VaultStorage.MEMORY_ONLY, launch(key).storage) }
        assertFalse(noted())
        assertEquals(kept, envelope())

        key.stored = stored
        assertEquals("fake-user", launch(key).get("src-1/user"))
    }

    @Test
    fun aKeyStoreWhoseRoundTripDiffersKeepsNoEnvelope() = runTest {
        val broken = object : VaultCipher {
            override fun seal(plain: ByteArray) = plain.copyOf()
            override fun open(sealed: ByteArray) = ByteArray(sealed.size)
        }
        assertEquals(VaultStorage.MEMORY_ONLY, launch(FakeDeviceKey(broken)).storage)
        assertNull(envelope())
    }

    @Test
    fun aKeyStoreThatGivesAnotherKeyBackKeepsNoEnvelope() = runTest {
        val good = AesGcmCipher.sessionKey()
        val altering = object : VaultCipher by good {
            override fun open(sealed: ByteArray) = good.open(sealed).also { it[it.lastIndex] = (it.last() + 1).toByte() }
        }
        assertEquals(VaultStorage.MEMORY_ONLY, launch(FakeDeviceKey(altering)).storage)
        assertNull(envelope())
    }

    /** The data key is checked by a round trip of its own, when it is made and at each launch. */
    @Test
    fun aDataKeyWhoseRoundTripDiffersIsNotUsed() = runTest {
        val failing = object : DataKeys {
            override fun draw() = AesGcmCipher.draw()
            override fun sessionKey() = AesGcmCipher.sessionKey()
            override fun cipher(key: ByteArray) = object : DataCipher by AesGcmCipher.sessionKey() {
                override fun seal(plain: ByteArray) = plain.copyOf()
                override fun open(sealed: ByteArray) = ByteArray(sealed.size)
            }
        }
        assertEquals(VaultStorage.MEMORY_ONLY, launch(FakeDeviceKey(), dataKeys = failing).storage)
        assertNull(envelope())

        val key = usedKey()
        val kept = envelope()
        assertEquals(VaultStorage.MEMORY_ONLY, launch(key, dataKeys = failing).storage)
        assertEquals(kept, envelope())
        assertEquals("fake-user", launch(key).get("src-1/user"))
    }

    /** What is stored under it is compared at another launch; another data key makes it another. */
    @Test
    fun aDigestOutlivesTheProcessAsLongAsTheDataKeyDoes() = runTest {
        val key = usedKey()
        val digest = launch(key).digest("http://stream.invalid/fake")
        assertEquals(digest, launch(key).digest("http://stream.invalid/fake"))
        assertNotEquals(digest, launch(FailingDeviceKey).digest("http://stream.invalid/fake"))
    }

    // --- the cipher

    @Test
    fun aCipherTextOfAnotherKeyOrTooShortIsUnreadable() {
        val sealed = AesGcmCipher.sessionKey().seal("fake".encodeToByteArray())
        assertFailsWith<UnreadableCipherTextException> { AesGcmCipher.sessionKey().open(sealed) }
        assertFailsWith<UnreadableCipherTextException> { AesGcmCipher.sessionKey().open(ByteArray(5)) }
    }

    private fun refuseSetting(key: String) {
        driver.execute(
            identifier = null,
            sql = "CREATE TRIGGER refuse BEFORE INSERT ON device_setting WHEN NEW.key = '$key' BEGIN SELECT RAISE(ABORT, 'disk full'); END",
            parameters = 0,
        )
    }

    private fun acceptSettings() {
        driver.execute(identifier = null, sql = "DROP TRIGGER refuse", parameters = 0)
    }

    private fun ByteArray.containsSequence(part: ByteArray): Boolean =
        (0..size - part.size).any { start -> part.indices.all { this[start + it] == part[it] } }
}
