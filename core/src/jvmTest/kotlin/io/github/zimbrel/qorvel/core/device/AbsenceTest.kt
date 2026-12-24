package io.github.zimbrel.qorvel.core.device

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** How long the app was out of sight, told when it is back. */
class AbsenceTest {

    private var now = 10.hours
    private val absence = Absence({ now })

    private fun away(time: Duration): Boolean {
        absence.left()
        now += time
        return absence.isLongAtReturn()
    }

    @Test
    fun fiveMinutesOrMoreIsLongAndJustBeforeIsNot() {
        assertFalse(away(5.minutes - 1.milliseconds))
        assertTrue(away(5.minutes))
        assertTrue(away(5.minutes + 1.milliseconds))
        assertTrue(away(3.hours))
    }

    @Test
    fun aShortAbsenceIsShortWhateverTheOnesBefore() {
        assertTrue(away(1.hours))
        assertFalse(away(10.seconds))
        assertFalse(away(Duration.ZERO))
    }

    @Test
    fun anAbsenceIsToldOnceAndNothingIsToldOfOneThatWasNotLeft() {
        assertFalse(absence.isLongAtReturn())
        absence.left()
        now += 1.hours
        assertTrue(absence.isLongAtReturn())
        now += 1.hours
        assertFalse(absence.isLongAtReturn(), "not told again")
    }

    @Test
    fun theTimeIsCountedFromTheLastTimeTheAppWentBehind() {
        absence.left()
        now += 4.minutes
        // It was seen again meanwhile, and left once more.
        absence.left()
        now += 4.minutes
        assertFalse(absence.isLongAtReturn())
    }
}
