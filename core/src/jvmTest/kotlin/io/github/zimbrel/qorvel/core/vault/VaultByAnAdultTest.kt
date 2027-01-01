package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.sync.JournalBench
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** No vault comes to a device where an adult has a PIN without that one, or that of another adult: its words would give each of them another. Fictive values only. */
class VaultByAnAdultTest {
    private val driver = inMemoryDriver()
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var tv: JournalBench
    private lateinit var granny: String
    private lateinit var child: String

    @AfterTest
    fun closeDriver() = driver.close()

    /** Of an adult and of a child: when [isLocked] the adult has a PIN, and the profile of the child is in use. */
    private fun test(isLocked: Boolean = true, body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(driver, clock, io)
        tv.profiles.ensureDefault()
        granny = tv.profiles.current().id
        // The clock stands still: the oldest one would be either of them.
        assertEquals(ProfileChange.DONE, tv.profiles.use(granny))
        child = assertNotNull(tv.profiles.createChild("Child", secret()))
        if (isLocked) {
            lock()
            assertEquals(ProfileChange.DONE, tv.profiles.use(child))
        }
        body()
    }

    private suspend fun secret() = tv.pins.secretOf(assertNotNull(Pin.of("1379")))

    private suspend fun lock() = assertEquals(ProfileChange.DONE, tv.profiles.setPin(granny, secret()))

    /** All that does not do. */
    private val others get() = listOf(emptyList(), listOf(PinPass(child)), listOf(PinPass("gone")))

    private fun ShownWords.answer() = asked.map { words[it - 1] }

    @Test
    fun noneIsMadeWithoutThePinOfAnAdult() = test {
        val before = tv.everything()
        for (passes in others) {
            assertNull(tv.household.prepare(HERE, passes), "$passes")
            assertNull(tv.household.prepareToCopy(HERE, passes), "$passes")
        }
        assertEquals(before, tv.everything())
        tv.household.prepare(HERE, listOf(PinPass(child), PinPass(granny)))!!.use { assertEquals(WordsCheck.MADE, it.confirm(it.answer())) }
        assertEquals(VaultState.OPEN, tv.household.state())
    }

    /** As the exchange of a former vault, or a backup, may bring one: the words were shown by then. */
    @Test
    fun aPinThatCameWhileTheWordsWereShownIsAskedForAsTheVaultIsWritten() = test(isLocked = false) {
        for (isCopied in listOf(false, true)) {
            val new = assertNotNull(tv.household.prepareToCopy(HERE))
            lock()
            assertEquals(WordsCheck.REFUSED, if (isCopied) new.confirmKept() else new.confirm(new.answer()))
            new.close()
            assertEquals(VaultState.NONE, tv.household.state())
            assertEquals(ProfileChange.DONE, tv.profiles.clearPin(granny, PinPass(granny)))
        }
    }

    @Test
    fun aDeviceWhereNoAdultHasOneIsFree() = test(isLocked = false) {
        assertNull(tv.household.whyNotJoin(isInPlace = false, emptyList()))
        tv.household.prepare(HERE)!!.use { assertEquals(WordsCheck.MADE, it.confirm(it.answer())) }
        assertEquals(RestoreOutcome.HAS_VAULT, tv.household.whyNotJoin(isInPlace = false, emptyList()))
    }

    /** Typed, read by the camera or shown here: no storage is asked for anything, nor is any key drawn for the other device to see. */
    @Test
    fun noCodeLeadsToOneWithoutThePinOfAnAdult() = test {
        val before = tv.everything()
        val showing = JoinByShownCode(tv.database, tv.household, clock, io, network = null, { error("asked") })
        for (passes in others) for (isInPlace in listOf(false, true)) {
            assertEquals(RestoreOutcome.PIN_NEEDED, tv.household.whyNotJoin(isInPlace, passes), "$passes")
            assertEquals(CodeToShow.Refused(RestoreOutcome.PIN_NEEDED), showing.show(HERE, isInPlace, passes), "$passes")
            assertNull(JoinByPairing(tv.database, tv.household, clock, io).present(HERE, isInPlace, by = passes), "$passes")
        }
        assertEquals(before, tv.everything())
        assertIs<CodeToShow.Shown>(showing.show(HERE, by = listOf(PinPass(granny)))).code.close()
    }

    @Test
    fun theWordsOfTheVaultChangeByThePinOfAnAdultAlone() = test {
        val words = tv.makeVault()
        for (passes in others) assertEquals(NewCodeReading.PinNeeded, tv.household.prepareNewCode(words, storage = null, passes), "$passes")
        val code = assertIs<NewCodeReading.Ready>(tv.household.prepareNewCode(words, storage = null, listOf(PinPass(granny)))).code.withdrawing(emptySet())
        code.use { assertEquals(WordsCheck.MADE, it.confirm(it.answer())) }
    }

    private companion object {
        val HERE = DeviceDescription("Living room", "android-tv")
    }
}
