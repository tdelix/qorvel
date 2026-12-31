package io.github.zimbrel.qorvel.core.epg

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class BannerTimesTest {

    private val start = Instant.parse("2026-07-10T18:30:00Z")
    private val stop = start + 30.minutes

    @Test
    fun theShareLeftIsWholeAtTheStartHalfMidwayAndNothingAtTheEnd() {
        assertEquals(1f, remainingShare(start, stop, start))
        assertEquals(0.5f, remainingShare(start, stop, start + 15.minutes))
        assertEquals(0f, remainingShare(start, stop, stop))
    }

    /** A guide a little off, or a clock: the ring neither overflows nor turns back. */
    @Test
    fun outsideTheProgrammeTheShareIsBounded() {
        assertEquals(1f, remainingShare(start, stop, start - 5.minutes))
        assertEquals(0f, remainingShare(start, stop, stop + 5.minutes))
    }

    @Test
    fun withoutAnEndThereIsNoShare() {
        assertNull(remainingShare(start, null, start + 1.minutes))
        assertNull(remainingShare(start, start, start), "a programme that lasts nothing")
    }

    private val title = MarqueeTimeline(distance = 100f)

    /** The title stays still for a while, so that its start is read first. */
    @Test
    fun theTitleWaitsTwoSecondsBeforeMoving() {
        assertEquals(0f, title.offsetAt(Duration.ZERO))
        assertEquals(0f, title.offsetAt(1_999.milliseconds))
        assertEquals(0f, title.offsetAt(2.seconds))
    }

    @Test
    fun itMovesAtFiftyDpASecondUpToItsEnd() {
        assertEquals(25f, title.offsetAt(2_500.milliseconds))
        assertEquals(50f, title.offsetAt(3.seconds))
        assertEquals(100f, title.offsetAt(4.seconds))
    }

    /** Its end is read, then the start comes back for good: it moves once. */
    @Test
    fun itHoldsOnItsEndThenGoesBackToItsStartForGood() {
        assertEquals(100f, title.offsetAt(5.seconds))
        assertEquals(100f, title.offsetAt(5_499.milliseconds))
        assertEquals(0f, title.offsetAt(5_500.milliseconds))
        assertEquals(0f, title.offsetAt(10.minutes))
        assertEquals(5_500.milliseconds, title.end)
    }

    @Test
    fun aTitleThatFitsNeverMoves() {
        for (fits in listOf(MarqueeTimeline(0f), MarqueeTimeline(-12f))) {
            assertEquals(Duration.ZERO, fits.end)
            listOf(Duration.ZERO, 2.seconds, 3.seconds, 10.seconds).forEach { assertEquals(0f, fits.offsetAt(it)) }
        }
    }

    private val closing = OpenedBannerClosing()

    @Test
    fun theOpenedBannerFoldsFifteenSecondsAfterItsLastKey() {
        assertEquals(15.seconds, closing.left(Duration.ZERO))
        assertEquals(1.seconds, closing.left(14.seconds))
        assertEquals(Duration.ZERO, closing.left(15.seconds))
        assertEquals(Duration.ZERO, closing.left(1.minutes))
    }

    /** Counted from the last key it took: each one gives it its fifteen seconds again. */
    @Test
    fun eachKeyGivesItItsFifteenSecondsAgain() {
        // Opened at 0, a key at 10 s: at 20 s, 5 s are left, where none would be without the key.
        val key = 10.seconds
        val now = 20.seconds
        assertEquals(5.seconds, closing.left(sinceKey = now - key))
        assertEquals(Duration.ZERO, closing.left(sinceKey = now))
    }

    /** Nothing but a key holds it: under a pause too, it folds, the closed banner staying for the pause. */
    @Test
    fun aPauseDoesNotHoldIt() {
        assertEquals(Duration.ZERO, OpenedBannerClosing().left(sinceKey = 15.seconds))
    }
}
