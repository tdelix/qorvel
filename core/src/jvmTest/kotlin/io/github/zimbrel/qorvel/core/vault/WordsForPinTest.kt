package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.secret.FakeDeviceKey
import io.github.zimbrel.qorvel.core.sync.FirstReading
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.LaterKeys
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt.NotAsked
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt.Right
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt.Waiting
import io.github.zimbrel.qorvel.core.vault.WordsForPinAttempt.Wrong
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The 24 words of the vault in place of a forgotten PIN. Fictive values only. */
class WordsForPinTest {
    private val drivers = List(2) { inMemoryDriver() }
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private var uptime = 1.hours
    private lateinit var tv: JournalBench
    private lateinit var words: String
    private lateinit var parents: String
    private lateinit var child: String

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    /** Of the only adult, whose PIN is [FORMER], and of a child, whose profile is in use. */
    private fun test(hasVault: Boolean = true, body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(drivers[0], clock, io)
        tv.profiles.ensureDefault()
        parents = tv.profiles.current().id
        tv.profiles.setPin(parents, secretOf(FORMER))
        child = assertNotNull(tv.profiles.createChild("Child", secretOf(FORMER)))
        tv.profiles.use(child)
        if (hasVault) words = tv.makeVault()
        body()
    }

    private suspend fun secretOf(digits: String) = tv.pins.secretOf(assertNotNull(Pin.of(digits)))

    /** As the next launch of the app would have it as well. */
    private fun asked() = WordsForPin(tv.database, tv.household, clock, { uptime }, io)

    private suspend fun attempt(typed: String = words, of: String = parents) = asked().attempt(of, typed)

    private suspend fun pass(of: String = parents): WordsPass = assertIs<Right>(attempt(of = of)).pass

    private suspend fun fail(times: Int): WordsForPinAttempt = List(times) { attempt(STRANGE) }.last()

    private suspend fun opens(id: String, digits: String) = tv.pins.attempt(id, assertNotNull(Pin.of(digits))) == PinAttempt.Right(PinPass(id))

    /** The vault, what waits for the others and all the rest but the settings of the device, where the tries are. */
    private fun everything() = tv.everything(isWithSettings = false)

    @Test
    fun theWordsGiveTheProfileAnotherPin() = test {
        val before = everything()
        assertEquals(WordsForPinState.ASKED, asked().state())
        val pass = pass()
        assertEquals(before, everything(), "nothing changes by the words alone, of the vault least of all")
        assertEquals("WordsPass(hidden)", "$pass")
        assertEquals(child, tv.profiles.current().id)

        assertEquals(ProfileChange.DONE, tv.profiles.setPin(parents, secretOf(NEW), pass))
        assertEquals(child, tv.profiles.current().id, "no profile is left nor opened by them")
        assertEquals(before.getValue("vault") to before.getValue("keyring"), everything().let { it.getValue("vault") to it.getValue("keyring") })
        assertTrue(opens(parents, NEW))
        assertFalse(opens(parents, FORMER))
        // The words are the same ones after.
        assertIs<Right>(attempt())
    }

    @Test
    fun theyAreForOneProfileAndForOneTime() = test {
        val pass = pass()
        assertEquals(ProfileChange.LOCKED, tv.profiles.setPin(child, secretOf(NEW), pass))
        assertEquals(ProfileChange.GONE, tv.profiles.setPin("gone", secretOf(NEW), pass))
        assertEquals(ProfileChange.DONE, tv.profiles.setPin(parents, secretOf(NEW), pass))
        assertEquals(ProfileChange.LOCKED, tv.profiles.setPin(parents, secretOf(FORMER), pass))
        assertTrue(opens(parents, NEW))
        assertTrue(opens(child, FORMER))
        assertEquals(ProfileChange.DONE, tv.profiles.setPin(child, secretOf(NEW), pass(of = child)))
    }

    /** A first PIN is given from the profiles, and one that was taken away meanwhile is no more forgotten. */
    @Test
    fun aProfileWithoutAPinIsGivenNoneByThem() = test {
        val other = tv.profiles.create("Other", PinPass(child))!!
        assertEquals(ProfileChange.LOCKED, tv.profiles.setPin(other, secretOf(NEW), pass(of = other)))
    }

    @Test
    fun wrongWordsAreAllAnsweredAlike() = test {
        val before = everything()
        val last = words.substringAfterLast(' ')
        val oneWrong = words.substringBeforeLast(' ') + if (last == "zoo") " abandon" else " zoo"
        for (typed in listOf(oneWrong, "abandon ".repeat(24), STRANGE, "")) assertEquals(Wrong(Duration.ZERO), attempt(typed))
        assertEquals(before, everything())
        assertTrue(opens(parents, FORMER))
    }

    @Test
    fun wordsThatWereGivenUpGiveNothing() = test {
        val pass = pass()
        val new = tv.changeCode(words)
        assertEquals(ProfileChange.LOCKED, tv.profiles.setPin(parents, secretOf(NEW), pass), "they were in force as they were typed")
        assertEquals(Wrong(Duration.ZERO), attempt())
        words = new
        assertEquals(ProfileChange.DONE, tv.profiles.setPin(parents, secretOf(NEW), pass()))
    }

    @Test
    fun wordsOfAVaultThatWasReplacedGiveNothing() = test {
        val pass = pass()
        val former = words
        for (table in listOf("vault", "keyring", "outbox")) tv.sql("DELETE FROM $table")
        assertEquals(ProfileChange.LOCKED, tv.profiles.setPin(parents, secretOf(NEW), pass))
        words = tv.makeVault()
        assertEquals(ProfileChange.LOCKED, tv.profiles.setPin(parents, secretOf(NEW), pass))
        assertEquals(Wrong(Duration.ZERO), attempt(former))
        assertIs<Right>(attempt())
    }

    @Test
    fun wrongWordsCostAWaitThatGrows() = test {
        assertEquals(Wrong(Duration.ZERO), fail(4))
        assertEquals(Wrong(1.minutes), fail(1))
        uptime += 59.seconds
        assertEquals(1.seconds, asked().waitLeft())
        assertEquals(Waiting(1.seconds), attempt(), "right or wrong, and of any profile")
        assertEquals(Waiting(1.seconds), attempt(of = child))
        clock.instant += 365.days
        assertEquals(Waiting(1.seconds), attempt())
        uptime += 1.seconds
        assertEquals(Wrong(2.minutes), fail(1))
        uptime += 2.minutes
        assertIs<Right>(attempt())
        assertEquals(Wrong(Duration.ZERO), fail(4))
        assertEquals(Wrong(1.minutes), fail(1))
        // The PIN has a wait of its own.
        assertTrue(opens(parents, FORMER))
    }

    @Test
    fun theWaitOutlivesARestartOfTheDevice() = test {
        assertEquals(Wrong(1.minutes), fail(5))
        uptime += 1.minutes
        assertEquals(Wrong(2.minutes), fail(1))
        uptime = 20.seconds
        assertEquals(Waiting(100.seconds), attempt())
        uptime += 100.seconds
        assertEquals(Duration.ZERO, asked().waitLeft())
        uptime = 1.seconds
        assertEquals(Duration.ZERO, asked().waitLeft(), "once over, it does not come back")
        assertEquals(Wrong(4.minutes), fail(1))
    }

    @Test
    fun withoutAVaultTheyAreNotAskedFor() = test(hasVault = false) {
        assertEquals(WordsForPinState.NO_VAULT, asked().state())
        assertEquals(NotAsked(WordsForPinState.NO_VAULT), attempt(STRANGE))
        assertEquals(Duration.ZERO, asked().waitLeft())
    }

    @Test
    fun aDeviceThatDoesNotOpenItsVaultAsksForNone() = test {
        tv.sql("DELETE FROM keyring")
        assertEquals(WordsForPinState.UNREADABLE, asked().state())
        assertEquals(NotAsked(WordsForPinState.UNREADABLE), attempt())
    }

    @Test
    fun aDeviceThatLostItsPlaceAsksForNone() = test {
        tv.household.keepingStorage(KeptStorage("https://storage.invalid", "fictive-token"), tv.device) { true }
        assertEquals(WordsForPinState.ASKED, asked().state())
        tv.household.noteTokenRefused("fictive-token", isRefused = true)
        assertEquals(NotAsked(WordsForPinState.REMOVED), attempt())
        assertEquals(Duration.ZERO, asked().waitLeft())
        tv.household.noteTokenRefused("fictive-token", isRefused = false)
        assertIs<Right>(attempt())
    }

    @Test
    fun aStorageThatIsReadInPartHasNoneAskedFor() = test {
        val now = clock.now().toEpochMilliseconds()
        val pass = pass()
        FirstReading(tv.database, STORAGE).isUnderWay(now)
        assertEquals(NotAsked(WordsForPinState.IN_PART), attempt())
        assertEquals(ProfileChange.LOCKED, tv.profiles.setPin(parents, secretOf(NEW), pass), "it is looked at again as the PIN is written")
        FirstReading(tv.database, STORAGE).end(now)
        assertIs<Right>(attempt())

        LaterKeys(tv.database).note(STORAGE, epoch = 7, now)
        assertEquals(NotAsked(WordsForPinState.IN_PART), attempt())
        // It is waited for no more, and may have come with other words all the same.
        clock.instant += LaterKeys.LONGEST
        assertEquals(NotAsked(WordsForPinState.IN_PART), attempt())
        assertEquals(ProfileChange.LOCKED, tv.profiles.setPin(parents, secretOf(NEW), pass))
    }

    /** Once it starts again the device may have its keys: nothing tells that its vault is lost. */
    @Test
    fun aDeviceThatKeepsNoKeyThisTimeAsksForNoneAndLosesNothing() = test {
        val session = JournalBench.launch(drivers[0], clock, io, key = FakeDeviceKey())
        assertEquals(WordsForPinState.KEYS_NOT_KEPT, WordsForPin(session.database, session.household, clock, { uptime }, io).state())
        assertIs<Right>(attempt())
    }

    private companion object {
        const val FORMER = "1379"
        const val NEW = "86420"
        const val STORAGE = "storage"

        /** They go together, and are those of no vault here. */
        val STRANGE = "abandon ".repeat(23) + "art"
    }
}
