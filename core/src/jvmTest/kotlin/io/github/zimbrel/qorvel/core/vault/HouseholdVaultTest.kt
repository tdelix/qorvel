package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.FailingDeviceKey
import io.github.zimbrel.qorvel.core.secret.FakeDeviceKey
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A vault made on demand, once its words were typed back, and opened again at each launch. */
class HouseholdVaultTest {
    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val clock = FixedClock(FIXED_INSTANT)
    private val rows = SourceStore(database, clock)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val key = FakeDeviceKey()

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest(testBody = body)

    /** One launch of the app on the same database. */
    private suspend fun launch(key: DeviceKey = this.key) =
        HouseholdVault(database, openSecretVault(key, AesGcmCipher, rows, DeviceSettingStore(database, clock), io), DeviceIdentity(DEVICE), clock, io)

    private fun NewVault.answer() = asked.map { words[it - 1] }

    private fun written() = database.vaultQueries.selectOne().executeAsOneOrNull() to database.keyringQueries.selectLatest().executeAsOneOrNull()

    /** Its keyring would be refused by the others otherwise. */
    @Test
    fun aDeviceShortensItsNameBeforeItWritesIt() = test {
        val household = launch()
        val new = assertNotNull(household.prepare(DeviceDescription("x".repeat(62) + "\ud83d\udcfa\u0000", "android-tv" + "x".repeat(80))))
        assertEquals(WordsCheck.MADE, new.confirm(new.answer()))
        assertEquals(listOf("x".repeat(62), "android-tv" + "x".repeat(54)), household.members().single().let { listOf(it.name, it.platform) })
    }

    @Test
    fun aVaultIsMadeOnceTheWordsAskedForAreTyped() = test {
        val household = launch()
        assertEquals(VaultState.NONE, household.state())
        val new = assertNotNull(household.prepare(TV))
        val words = new.words
        assertEquals(24, words.size)
        assertEquals(3, new.asked.toSet().size)
        assertTrue(new.asked.all { it in 1..24 } && new.asked == new.asked.sorted())

        assertEquals(WordsCheck.MADE, new.confirm(new.answer().map { " ${it.uppercase()} " }))

        assertEquals(emptyList(), new.words, "they are not shown again")
        assertEquals(VaultState.OPEN, household.state())
        // Its first keyring opens with the words alone, and says what the vault is made of.
        val (vault, keyring) = written()
        val entropy = assertIs<RecoveryCode.Reading.Valid>(RecoveryCode.read(words.joinToString(" "))).entropy
        RecoveryKeys.of(entropy).use { keys ->
            assertContentEquals(keys.newVaultId().toByteArray(), vault!!.vault_id)
            assertContentEquals(keys.sealingPair().publicKey, vault.recovery_x25519)
            assertContentEquals(keys.signingPair().publicKey, vault.recovery_ed25519)
            Keyring.openWithWords(keyring!!.sealed_, Identifier(vault.vault_id), keys).use { read ->
                assertEquals(listOf(1L, 1L, 1L, 1L), listOf(read.version, read.epoch, keyring.version, keyring.epoch))
                assertContentEquals(read.hash, keyring.sha256)
                val device = read.body.devices.single()
                assertEquals(listOf(DEVICE.replace("-", ""), "Living room", "android-tv"), listOf(device.identifier.toString(), device.name, device.platform))
            }
        }
        assertEquals(listOf(0L, FIXED_INSTANT.toEpochMilliseconds()), listOf(vault!!.last_counter, vault.created_at))
    }

    @Test
    fun theNextLaunchOpensIt() = test {
        launch().prepare(TV)!!.run { confirm(answer()) }

        val household = launch()
        assertEquals(VaultState.OPEN, household.state())
        household.open()!!.use { opened ->
            assertEquals(DEVICE.replace("-", ""), opened.author.toString())
            assertContentEquals(opened.pairs.signing.publicKey, opened.keyring.signingKeyOf(opened.author))
        }
        assertNull(household.prepare(TV), "one vault for a device")
    }

    @Test
    fun wrongWordsWriteNothingAndOthersAreAskedFor() = test {
        val new = launch().prepare(TV)!!
        val asked = mutableSetOf(new.asked)
        repeat(5) {
            // No word of the list: that would be the right one now and then.
            assertEquals(WordsCheck.WRONG, new.confirm(new.answer().dropLast(1) + "fictive"))
            asked += new.asked
        }
        assertEquals(WordsCheck.WRONG, new.confirm(emptyList()))
        assertTrue(asked.size > 1)
        assertEquals(null to null, written())
        assertEquals(WordsCheck.MADE, new.confirm(new.answer()))
    }

    /** The database is that of a device that never heard of a vault. */
    @Test
    fun wordsThatWereCopiedMakeTheVaultWithoutBeingTyped() = test {
        val household = launch()
        val new = assertNotNull(household.prepareToCopy(TV))
        val words = new.words
        assertEquals(24, words.size)
        assertEquals(null to null, written())
        assertEquals("NewVault(hidden)", "$new")
        assertEquals(WordsCheck.MADE, new.confirmKept())
        assertEquals(emptyList(), new.words, "they are not shown again")
        assertEquals(VaultState.OPEN, household.state())
        assertNotNull(new.takeKeys()).close()
        val entropy = assertIs<RecoveryCode.Reading.Valid>(RecoveryCode.read(words.joinToString(" "))).entropy
        RecoveryKeys.of(entropy).use { keys -> assertContentEquals(keys.newVaultId().toByteArray(), written().first!!.vault_id) }
        assertEquals(WordsCheck.REFUSED, new.confirmKept())
    }

    @Test
    fun wordsThatWereCopiedThenLeftMakeNothing() = test {
        val household = launch()
        val new = household.prepareToCopy(TV)!!
        new.close()
        assertEquals(WordsCheck.REFUSED, new.confirmKept())
        assertEquals(VaultState.NONE, household.state())
    }

    /** Only the apps that give a copy of the words make a vault without having any typed. */
    @Test
    fun wordsThatCannotBeCopiedAreTyped() = test {
        assertFalse((launch().prepare(TV) as ShownWords) is CopyableWords)
    }

    @Test
    fun wordsThatAreShownThenLeftWriteNothing() = test {
        val before = rows.allSecrets().keys
        val new = launch().prepare(TV)!!
        val answer = new.answer()
        new.close()
        assertEquals(WordsCheck.REFUSED, new.confirm(answer))
        assertEquals(null to null, written())
        assertEquals(before, rows.allSecrets().keys)
    }

    @Test
    fun keysThatAreNotKeptMakeNoVault() = test {
        val household = launch(FailingDeviceKey)
        assertEquals(VaultState.KEYS_NOT_KEPT, household.state())
        assertNull(household.prepare(TV))
        assertEquals(null to null, written())
    }

    /** A Keystore that misses once does not tell that the vault is lost, nor signs anything under other keys. */
    @Test
    fun aVaultIsNotOpenedWithTheKeysOfASession() = test {
        launch().prepare(TV)!!.run { confirm(answer()) }
        val session = launch(FailingDeviceKey)
        assertEquals(VaultState.KEYS_NOT_KEPT, session.state())
        assertNull(session.open())
        assertEquals(VaultState.OPEN, launch().state())
    }

    /** A Keystore that has no key at one launch, or not the right one, may have it at the next: until then nothing takes the place of the vault. */
    @Test
    fun aKeystoreThatMissesOnceDoesNotHaveTheVaultReplaced() = test {
        val new = launch().prepare(TV)!!
        val typed = new.words.joinToString(" ")
        new.confirm(new.answer())
        val before = written().second!!.sha256
        for (missed in listOf(FakeDeviceKey(), FakeDeviceKey(AesGcmCipher.sessionKey()), FailingDeviceKey)) {
            val session = launch(missed)
            assertEquals(VaultState.KEYS_NOT_KEPT, session.state())
            (RecoveryCode.read(typed) as RecoveryCode.Reading.Valid).entropy.use(RecoveryKeys::of).use { words ->
                launch().open()!!.use { vault ->
                    val outcome = session.restore(vault.keyring, words, TV, emptyMap(), emptySet(), isInPlace = true) { error("it would be replaced") }
                    assertEquals(RestoreOutcome.HAS_VAULT, outcome)
                }
            }
            assertContentEquals(before, written().second!!.sha256)
            assertEquals(VaultState.OPEN, launch().state())
        }
    }

    @Test
    fun aDeviceThatLostItsKeysSaysSoAndErasesNothing() = test {
        launch().prepare(TV)!!.run { confirm(answer()) }
        val kept = written().second!!.sealed_
        rows.deleteSecret(DevicePairStore.OWNER)

        val household = launch()
        assertEquals(VaultState.UNREADABLE, household.state())
        assertNull(household.prepare(TV))
        assertContentEquals(kept, written().second!!.sealed_)
        assertEquals(emptySet(), rows.allSecrets().keys, "no other keys are drawn in their place")
    }

    @Test
    fun twoVaultsAtOnceMakeOne() = test {
        val household = launch()
        val both = List(2) { household.prepare(TV)!! }
        val ends = both.map { async { it.confirm(it.answer()) } }.awaitAll()
        assertEquals(setOf(WordsCheck.MADE, WordsCheck.REFUSED), ends.toSet())
        assertEquals(VaultState.OPEN, household.state())
    }

    @Test
    fun aFailureLeavesNothing() = test {
        driver.execute(null, "CREATE TRIGGER fail_here BEFORE INSERT ON keyring BEGIN SELECT RAISE(ABORT, 'fictive'); END", 0)
        val household = launch()
        val new = household.prepare(TV)!!
        assertFailsWith<Exception> { new.confirm(new.answer()) }
        assertEquals(null to null, written())
        driver.execute(null, "DROP TRIGGER fail_here", 0)
        assertEquals(WordsCheck.MADE, new.confirm(new.answer()), "the same words, which may be written down already")
    }

    /** Neither a word, nor what they come from, nor a private key is in a row or in a text. */
    @Test
    fun noSecretIsWrittenNorTold() = test {
        val secrets = openSecretVault(key, AesGcmCipher, rows, DeviceSettingStore(database, clock), io)
        val household = HouseholdVault(database, secrets, DeviceIdentity(DEVICE), clock, io)
        val new = household.prepare(TV)!!
        val words = new.words
        assertEquals("NewVault(hidden)", "$new")
        new.confirm(new.answer())

        val entropy = assertIs<RecoveryCode.Reading.Valid>(RecoveryCode.read(words.joinToString(" "))).entropy.read { it.copyOf() }
        val opened = household.open()!!
        val keys = listOf(entropy) + listOf(opened.keyring.vaultKey, opened.pairs.sealing.privateKey, opened.pairs.signing.privateKey).map { secret -> secret.read { it.copyOf() } }
        assertEquals("OpenedVault(hidden)", "$opened")
        val (vault, keyring) = written()
        val stored = listOf(vault!!.vault_id, vault.recovery_x25519, vault.recovery_ed25519, keyring!!.sha256, keyring.sealed_) + rows.allSecrets().values
        for (secret in keys) for (row in stored) {
            assertFalse(row.toHexString().contains(secret.toHexString()))
            assertFalse(row.decodeToString().contains(secret.toHexString()))
        }
        assertFalse(stored.any { row -> words.any { word -> word.length > 5 && word in row.decodeToString() } })
    }

    private companion object {
        const val DEVICE = "3f0c7a52-9d1e-4b7c-8a06-5e2d41b9c7f3"
        val TV = DeviceDescription("Living room", "android-tv")
    }
}
