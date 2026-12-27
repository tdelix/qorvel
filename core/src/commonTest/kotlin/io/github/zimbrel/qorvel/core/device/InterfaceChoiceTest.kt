package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.device.AppInterface.TOUCH
import io.github.zimbrel.qorvel.core.device.AppInterface.TV
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which interface each start of the app opens, from the choice of the user to the end of its trial. */
class InterfaceChoiceTest {
    /** Keeps what is written alone, as a file does: nothing else goes from one start to the next. */
    private class Disk(state: InterfaceState) : InterfaceStore {
        var written = state.values()
        var isFull = false

        override fun load() = InterfaceState.of(written)
        override fun save(state: InterfaceState): Boolean {
            if (!isFull) written = state.values()
            return !isFull
        }

        fun change(by: InterfaceState.() -> InterfaceState) = save(load().by())
    }

    private val disk = Disk(InterfaceState(detected = TV))

    @Test
    fun anInterfaceThatIsKeptIsOpenedAtEachStartThatFollows() {
        disk.change { choose(TOUCH) }
        val tried = disk.start()
        assertEquals(TOUCH, tried.opened)
        assertTrue(tried.isTried, "the user is asked")

        disk.change { keep() }

        repeat(2) {
            val start = disk.start()
            assertEquals(TOUCH, start.opened)
            assertFalse(start.isTried)
        }
        assertEquals(InterfaceState(detected = TV, choice = TOUCH), disk.load())
    }

    @Test
    fun anAppKilledDuringTheTrialOpensTheInterfaceBefore() {
        disk.change { choose(TOUCH) }
        disk.start()

        val next = disk.start()

        assertEquals(TV, next.opened)
        assertFalse(next.isTried)
        assertEquals(InterfaceState(detected = TV), disk.load(), "the trial is over")
    }

    @Test
    fun anAppKilledBeforeItStartedAgainHasItsTrialOnce() {
        disk.change { choose(TOUCH) }
        assertEquals(TV, disk.load().opened, "until the app starts again, the interface is the same")

        assertEquals(listOf<AppInterface?>(TOUCH, TV, TV), List(3) { disk.start().opened })
    }

    @Test
    fun anInterfaceThatIsNotKeptGivesItsPlaceBack() {
        val chosen = InterfaceState(detected = TOUCH, choice = TV)
        assertEquals(chosen, chosen.choose(TOUCH).atStart().giveUp())
    }

    @Test
    fun theInterfaceAlreadyOpenedIsNotTried() {
        assertEquals(InterfaceState(detected = TV, choice = TV), InterfaceState(detected = TV).choose(TV))
        assertEquals(InterfaceState(detected = TV), InterfaceState(detected = TV, choice = TV).choose(null, recognised = TV), "automatic, which gives the same")
    }

    @Test
    fun automaticIsKeptAsAutomatic() {
        val tried = InterfaceState(detected = TV, choice = TV).choose(null, recognised = TOUCH).atStart()
        assertEquals(TOUCH, tried.opened)
        assertEquals(InterfaceState(detected = TOUCH), tried.keep())
        assertEquals(InterfaceState(detected = TV, choice = TV), tried.giveUp(), "what the device was recognised as before is not lost")
    }

    /** A box that says nothing of what it is: the answer the user gave at the first start still stands. */
    @Test
    fun automaticOnADeviceThatIsNotRecognisedOpensWhatWasAnswered() {
        assertEquals(TV, InterfaceState(detected = TV, choice = TOUCH).choose(null).atStart().opened)
    }

    @Test
    fun aSecondChoiceTakesThePlaceOfATrialThatHasNotStarted() {
        val state = InterfaceState(detected = TV).choose(TOUCH)
        assertEquals(InterfaceState(detected = TV, choice = TV), state.choose(TV))
    }

    @Test
    fun withoutATrialThereIsNothingToStartKeepOrGiveUp() {
        val state = InterfaceState(detected = TV, choice = TOUCH)
        assertEquals(listOf(state, state, state), listOf(state.atStart(), state.keep(), state.giveUp()))
    }

    @Test
    fun aTrialThatCannotBeWrittenIsNotBegun() {
        disk.change { choose(TOUCH) }
        disk.isFull = true
        assertEquals(TV, disk.start().opened)
    }

    @Test
    fun theSettingsShowTheChoiceAndWhatAutomaticGives() {
        assertEquals(InterfaceSetting(null, TV), InterfaceState(detected = TV).setting(TV))
        assertEquals(InterfaceSetting(TOUCH, TV), InterfaceState(TV, TOUCH).setting(TV))
        assertEquals(InterfaceSetting(null, TOUCH), InterfaceState(detected = TOUCH).setting(null), "the answer of the user stands for what is not recognised")
        assertEquals(InterfaceSetting(TV, TOUCH), InterfaceState(detected = TV).setting(TOUCH), "the app of a TV, already there on a phone")
        val chosen = InterfaceState(detected = TV).choose(TOUCH)
        assertEquals(listOf(null, TOUCH), listOf(chosen, chosen.atStart()).map { it.setting(TV).chosen }, "tried, it is the one on the screen")
    }

    @Test
    fun whatIsWrittenIsReadBack() {
        val states = listOf(InterfaceState(), InterfaceState(detected = TOUCH), InterfaceState(TV, TOUCH)) +
            listOf(true, false).flatMap { automatic -> listOf(true, false).map { InterfaceState(TV, trial = InterfaceTrial(TOUCH, automatic, it)) } }
        assertEquals(states, states.map { InterfaceState.of(it.values()) })
    }

    @Test
    fun anUnknownValueCountsAsAbsent() {
        assertNull(InterfaceState.of(mapOf("detected" to "watch", "choice" to "", "trial" to "TV", "trialStarted" to "true")).opened)
        assertEquals(InterfaceState(detected = TV), InterfaceState.of(mapOf("detected" to "tv", "choice" to "watch", "trial" to "watch")))
        assertEquals(InterfaceState(TV, trial = InterfaceTrial(TOUCH)), InterfaceState.of(mapOf("detected" to "tv", "trial" to "touch", "trialStarted" to "maybe")))
    }
}
