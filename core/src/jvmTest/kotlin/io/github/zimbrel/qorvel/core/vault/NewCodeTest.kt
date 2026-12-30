package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.backup.ExportOutcome
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.core.backup.RestoreReading
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.PendingRemovals
import io.github.zimbrel.qorvel.core.sync.SealOutcome
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The 24 words of a vault, given up for others. Fictive values only. */
class NewCodeTest {
    private val drivers = List(3) { inMemoryDriver() }
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var tv: JournalBench
    private lateinit var words: String

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(drivers[0], clock, io)
        tv.profiles.ensureDefault()
        words = tv.makeVault()
        tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        clock.instant += 1.minutes
        body()
    }

    private suspend fun JournalBench.prepared(typed: String = words) = assertIs<NewCodeReading.Ready>(household.prepareNewCode(typed, storage = null)).code.withdrawing(emptySet())

    private fun NewVault.answer() = asked.map { words[it - 1] }

    /** Returns the new words. */
    private suspend fun JournalBench.change(typed: String = words): String = prepared(typed).use { code ->
        code.words.joinToString(" ").also { assertEquals(WordsCheck.MADE, code.confirm(code.answer())); assertNull(code.takeKeys(), "the vault may have other devices, and a storage") }
    }

    private suspend fun JournalBench.export() = Buffer().also { assertEquals(ExportOutcome.Done(emptyList()), backup.export(it)) }.readByteArray()

    private suspend fun JournalBench.import(file: ByteArray, typed: String) = backup.import(Buffer().apply { write(file) }, typed)

    private suspend fun <T> withKeys(typed: String, block: suspend (RecoveryKeys) -> T): T =
        assertIs<RecoveryCode.Reading.Valid>(RecoveryCode.read(typed)).entropy.use(RecoveryKeys::of).use { block(it) }

    @Test
    fun theVaultGoesOnWithNewWordsAndANewKey() = test {
        val formerKey = tv.household.open()!!.use { vault -> vault.keyring.vaultKey.read { it.toHexString() } }
        val changed = tv.change()
        assertFalse(changed == words)

        val next = JournalBench.launch(drivers[0], clock, io)
        assertEquals(VaultState.OPEN, next.household.state())
        next.household.open()!!.use { vault ->
            assertEquals(listOf(2L, 2L), listOf(vault.keyring.version, vault.keyring.epoch))
            assertEquals(Identifier.RECOVERY, vault.keyring.body.signer)
            assertFalse(formerKey == vault.keyring.vaultKey.read { it.toHexString() })
            assertEquals(formerKey, vault.keyring.vaultKeyOf(1)!!.use { key -> key.read { it.toHexString() } }, "what was written before is still read")
            withKeys(words) { former -> assertContentEquals(former.newVaultId().toByteArray(), vault.keyring.vault.toByteArray(), "the vault stays") }
            // The new words alone are enough to start from this keyring; the former ones open nothing of it.
            withKeys(changed) { keys -> Keyring.openWithWords(vault.keyring.bytes, vault.keyring.vault, keys).close() }
            assertFailsWith<RefusedBytesException> { withKeys(words) { keys -> Keyring.openWithWords(vault.keyring.bytes, vault.keyring.vault, keys) } }
            val row = next.database.vaultQueries.selectOne().executeAsOne()
            assertContentEquals(vault.keyring.body.recovery.sealingKey, row.recovery_x25519)
            assertContentEquals(vault.keyring.body.recovery.signingKey, row.recovery_ed25519)
        }
        assertEquals("Panel", next.rows.all().single().name)
        assertEquals(SealOutcome.DONE, next.seal())
        assertTrue(next.entries().isNotEmpty())
    }

    /** Whoever holds them gives the new key to all that keep their place: there are no words before these were looked at. */
    @Test
    fun theDevicesAreLookedAtBeforeThereAreWords() = test {
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        tv.admit(other)
        val code = assertIs<NewCodeReading.Ready>(tv.household.prepareNewCode(words, storage = null)).code
        assertEquals(listOf("Bedroom" to "fire-tv"), code.devices.map { it.name to it.platform })
        assertEquals(emptySet(), code.leaving)
        assertFailsWith<IllegalArgumentException> { code.withdrawing(setOf(tv.device.replace("-", ""))) }
        code.withdrawing(setOf(code.devices.single().id)).use { assertEquals(WordsCheck.MADE, it.confirm(it.answer())) }
        code.close()
        tv.household.open()!!.use { mine ->
            assertEquals(listOf(tv.device.replace("-", "")), mine.keyring.body.devices.filter { it.isActive }.map { "${it.identifier}" })
            other.household.open()!!.use { theirs ->
                assertFailsWith<RefusedBytesException>("it has no key of what comes next") {
                    theirs.keyring.openNext(mine.keyring.bytes, KeyringReader(theirs.author, theirs.pairs.sealing.privateKey))
                }
            }
        }
    }

    /** The user takes it out already, and nobody did it yet. */
    @Test
    fun aDeviceThatIsBeingTakenOutLeavesWithTheFormerWords() = test {
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        tv.admit(other)
        val leaving = tv.household.members().single { !it.isThisOne }.id
        PendingRemovals(tv.database, clock, io).add(setOf(Identifier.parse(leaving)!!))
        val code = assertIs<NewCodeReading.Ready>(tv.household.prepareNewCode(words, storage = null)).code
        assertEquals(setOf(leaving), code.leaving)
        code.withdrawing(emptySet()).use { assertEquals(WordsCheck.MADE, it.confirm(it.answer())) }
        assertEquals(listOf(false), tv.household.members().filter { !it.isThisOne }.map { it.isActive })
    }

    /** Whoever has it may have let them in to stay when it goes. */
    @Test
    fun thoseThatADeviceBeingTakenOutLetInAreToBeAskedAbout() = test {
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        val guest = JournalBench.launch(drivers[2], clock, io, "00000000-0000-4000-8000-0000000000e5")
        tv.admit(other)
        assertEquals(emptySet(), assertIs<NewCodeReading.Ready>(tv.household.prepareNewCode(words, storage = null)).code.use { it.cameBy })
        other.admit(guest)
        val (sealed, epoch) = other.household.open()!!.use { it.keyring.bytes to it.keyring.epoch }
        tv.accept(sealed, epoch)
        val (leaving, let) = listOf(other, guest).map { "${it.household.nameOf(it.device)}" }
        PendingRemovals(tv.database, clock, io).add(setOf(Identifier.parse(leaving)!!))
        val code = assertIs<NewCodeReading.Ready>(tv.household.prepareNewCode(words, storage = null)).code
        assertEquals(setOf(leaving) to setOf(let), code.leaving to code.cameBy)
        code.withdrawing(code.cameBy).use { assertEquals(WordsCheck.MADE, it.confirm(it.answer())) }
        assertEquals(1, tv.household.members().count { it.isActive })
    }

    @Test
    fun theOtherDevicesTakeItAsWhatComesNext() = test {
        val other = JournalBench.launch(drivers[1], clock, io, OTHER)
        tv.admit(other)
        tv.change()
        tv.household.open()!!.use { mine ->
            other.household.open()!!.use { theirs ->
                theirs.keyring.openNext(mine.keyring.bytes, KeyringReader(theirs.author, theirs.pairs.sealing.privateKey))!!.use { next ->
                    assertEquals(2, next.body.devices.count { it.isActive })
                    assertContentEquals(mine.keyring.hash, next.hash)
                }
            }
        }
    }

    @Test
    fun theFormerWordsOpenOnlyTheBackupsOfBefore() = test {
        val before = tv.export()
        val changed = tv.change()
        val after = tv.export()
        assertEquals(ImportOutcome.NOT_OPENED, tv.import(after, words))
        assertEquals(ImportOutcome.DONE, tv.import(after, changed))
        assertEquals(ImportOutcome.DONE, tv.import(before, words))
        assertEquals(ImportOutcome.NOT_OPENED, tv.import(before, changed))
        // Nor do they give the vault back from it.
        val blank = JournalBench.launch(drivers[1], clock, io, OTHER)
        assertEquals(RestoreReading.Refused(ImportOutcome.NOT_OPENED), blank.restore.read(Buffer().apply { write(after) }, words))
        val found = assertIs<RestoreReading.Found>(blank.restore.read(Buffer().apply { write(after) }, changed)).vault
        assertEquals(RestoreOutcome.RESTORED, found.use { it.restore(DeviceDescription("Bedroom", "fire-tv")) })
    }

    @Test
    fun withoutTheWordsInForceNothingChanges() = test {
        val before = tv.everything()
        suspend fun read(typed: String) = tv.household.prepareNewCode(typed, storage = null)
        assertEquals(NewCodeReading.WrongWords(WordsFault.WrongCount(0)), read(""))
        assertEquals(NewCodeReading.WrongWords(WordsFault.UnknownWord(1)), read("fictive " + words.substringAfter(" ")))
        assertEquals(NewCodeReading.WrongWords(WordsFault.WrongChecksum), read("abandon ".repeat(24)))
        assertEquals(NewCodeReading.OtherWords, read("abandon ".repeat(23) + "art"))
        assertEquals(before, tv.everything())

        val changed = tv.change()
        assertEquals(NewCodeReading.OtherWords, read(words), "they were given up")
        tv.change(changed)
        val blank = JournalBench.launch(drivers[1], clock, io, OTHER)
        assertEquals(NewCodeReading.NoVault, blank.household.prepareNewCode(words, storage = null))
    }

    @Test
    fun wordsThatAreShownThenLeftChangeNothing() = test {
        val before = tv.everything()
        val code = tv.prepared()
        assertEquals("NewVault(hidden)", "$code")
        assertFalse(code.words.joinToString(" ") == words)
        val answer = code.answer()
        assertEquals(WordsCheck.WRONG, code.confirm(listOf("fictive")))
        code.close()
        assertEquals(WordsCheck.REFUSED, code.confirm(answer))
        assertEquals(before, tv.everything())
        assertEquals(ImportOutcome.DONE, tv.import(tv.export(), words))
    }

    /** One of them was confirmed first: what the other showed is no code of the vault. */
    @Test
    fun ofTwoChangesOneIsMade() = test {
        val (first, second) = List(2) { tv.prepared() }
        val kept = first.words.joinToString(" ")
        assertEquals(WordsCheck.MADE, first.confirm(first.answer()))
        assertEquals(WordsCheck.REFUSED, second.confirm(second.answer()))
        second.close()
        assertIs<NewCodeReading.Ready>(tv.household.prepareNewCode(kept, storage = null)).code.close()
        assertEquals(listOf("1", "2"), tv.texts("SELECT version || '' FROM keyring ORDER BY version"))
    }

    /** Whoever knows the former words could read what is written under the former key. */
    @Test
    fun theWordsDoNotChangeWhileSomethingIsWrittenForTheFormerOnes() = test {
        val versions = "SELECT max(version) || '' FROM keyring"
        suspend fun during(write: suspend () -> Unit) {
            val code = tv.prepared(words)
            words = code.words.joinToString(" ")
            tv.registry.update(tv.rows.all().single().id, "Panel", SourceAddress("example.invalid"), null, SourceSecrets.Xtream("fictive-user", "later-pass"))
            val version = tv.texts(versions)
            var change: Deferred<WordsCheck>? = null
            tv.meanwhile = {
                change = testScope.async(io) { code.confirm(code.answer()) }
                repeat(50) { yield() }
                assertEquals(version, tv.texts(versions))
            }
            write()
            assertEquals(WordsCheck.MADE, change!!.await())
        }
        during { assertEquals(SealOutcome.DONE, tv.seal()) }
        during { tv.export() }
        assertEquals("3", tv.texts(versions).single())
    }

    /** The new words are the only ones by then: whoever leaves meanwhile is still told so. */
    @Test
    fun aChangeThatIsMadeIsSaidEvenToWhoLeaves() = test {
        val code = tv.prepared()
        var said: WordsCheck? = null
        val job = testScope.launch { said = code.confirm(code.answer()) }
        while (tv.texts("SELECT max(version) || '' FROM keyring") == listOf("1")) yield()
        job.cancel()
        job.join()
        assertEquals(WordsCheck.MADE, said)
        assertEquals(emptyList(), code.words)
    }

    @Test
    fun aFailureLeavesTheFormerWordsInForce() = test {
        val before = tv.everything()
        val code = tv.prepared()
        tv.sql("CREATE TRIGGER fail_here BEFORE UPDATE ON vault BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        val failure = assertFailsWith<Exception> { code.confirm(code.answer()) }.stackTraceToString()
        assertFalse(code.words.take(2).joinToString(" ") in failure || words.substringBeforeLast(" ") in failure)
        tv.sql("DROP TRIGGER fail_here")
        assertEquals(before, tv.everything())
        assertEquals(WordsCheck.MADE, code.confirm(code.answer()), "the same words, which may be written down already")
    }

    private companion object {
        const val OTHER = "00000000-0000-4000-8000-0000000000b2"
    }
}
