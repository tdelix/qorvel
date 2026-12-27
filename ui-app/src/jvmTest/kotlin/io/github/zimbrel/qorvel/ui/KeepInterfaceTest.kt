package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.device.AppInterface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** An interface to be tried comes with a question of fifteen seconds, whose silence is a no. */
@OptIn(ExperimentalCoroutinesApi::class)
class KeepInterfaceTest {
    private val answers = mutableListOf<Boolean>()
    private var asleep = 0.seconds

    private fun TestScope.question(before: AppInterface = AppInterface.TV) =
        InterfaceQuestion(before, { testScheduler.currentTime.milliseconds + asleep }, this) { answers += it }

    @Test
    fun withoutAnAnswerTheFormerOneIsAskedForOnceAfterFifteenSeconds() = runTest {
        val question = question()
        question.shown()
        assertEquals(15, question.left)
        advanceTimeBy(3_001)
        assertEquals(12, question.left)
        assertEquals(0.8f, question.share)
        advanceTimeBy(11_900)
        assertTrue(question.isOpen && answers.isEmpty(), "${testScheduler.currentTime}")
        advanceUntilIdle()
        assertEquals(listOf(false), answers)
        assertEquals(15_000, testScheduler.currentTime)
        question.answer(isKept = true)
        assertEquals(listOf(false), answers, "too late")
    }

    /** Before it is drawn, the user has nothing to answer. */
    @Test
    fun theTimeStartsWithTheFirstScreenThatShowsItAndNotAgainWithTheNext() = runTest {
        val question = question()
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(15, question.left)
        question.shown()
        advanceTimeBy(10_001)
        question.shown()
        assertEquals(5, question.left)
        advanceTimeBy(5_000)
        assertEquals(listOf(false), answers)
    }

    @Test
    fun anAnswerIsTheOnlyOneAndStopsTheTime() = runTest {
        val question = question()
        question.shown()
        advanceTimeBy(4_000)
        question.answer(isKept = true)
        question.answer(isKept = false)
        advanceUntilIdle()
        assertEquals(listOf(true), answers)
        assertFalse(question.isOpen)
        assertTrue(testScheduler.currentTime < 6_000, "nothing counts any more")
    }

    /** The device slept meanwhile: its waits did not go on, the time did. */
    @Test
    fun theTimeSleptCounts() = runTest {
        val question = question()
        question.shown()
        advanceTimeBy(2_500)
        asleep = 60.seconds
        advanceTimeBy(1_000)
        assertEquals(listOf(false), answers)
    }

    private fun shown(before: AppInterface) = InterfaceQuestion(before, { 0.seconds }, CoroutineScope(Dispatchers.Default)) {}

    @Test fun at360() = capture("keep-interface-360", 360) { KeepInterfacePanel(shown(AppInterface.TV)) }

    @Test fun at600() = capture("keep-interface-600", 600, 960) { KeepInterfacePanel(shown(AppInterface.TV)) }

    @Test fun at840() = capture("keep-interface-840", 840, 600) { KeepInterfacePanel(shown(AppInterface.TV)) }

    @Test fun at360InTextsTwiceAsLarge() = capture("keep-interface-360-text200", 360, fontScale = 2f) { KeepInterfacePanel(shown(AppInterface.TV)) }

    /** The button is reached by scrolling: a phone held sideways. */
    @Test fun sidewaysInTextsTwiceAsLarge() = capture("keep-interface-640-text200", 640, 360, fontScale = 2f) { KeepInterfacePanel(shown(AppInterface.TV)) }
}
