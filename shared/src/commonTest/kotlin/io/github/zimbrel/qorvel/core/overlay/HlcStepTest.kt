package io.github.zimbrel.qorvel.core.overlay

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HlcStepTest {

    private fun next(now: Long, vararg seen: Hlc) = HlcStep.next(now, seen.toList(), "me")

    @Test
    fun aNewTimeStartsTheCounterAgain() {
        assertEquals(HlcResult.Issued(Hlc(10, 0, "me")), next(10))
        assertEquals(HlcResult.Issued(Hlc(10, 0, "me")), next(10, Hlc(9, 5, "me"), Hlc(8, 7, "other")))
    }

    @Test
    fun theCounterGoesPastTheHighestOneSeenAtThatTimeAlone() {
        assertEquals(HlcResult.Issued(Hlc(10, 6, "me")), next(10, Hlc(10, 2, "me"), Hlc(10, 5, "other"), Hlc(9, 8, "other")))
        assertEquals(HlcResult.Issued(Hlc(20, 4, "me")), next(10, Hlc(20, 3, "other")))
    }

    @Test
    fun aFullCounterStepsTheTimeUntilTheFormatEnds() {
        assertEquals(HlcResult.Issued(Hlc(11, 0, "me")), next(10, Hlc(10, Int.MAX_VALUE, "me")))
        assertEquals(HlcResult.Exhausted, next(10, Hlc(Hlc.MAX_PHYSICAL_MILLIS, Int.MAX_VALUE, "other")))
    }

    @Test
    fun aTimeBeforeTheBuildOrBeyondTheFormatIsRefused() {
        assertEquals(HlcResult.ClockBeforeBuild(4, 5), HlcStep.refusal(4, 5))
        assertNull(HlcStep.refusal(5, 5))
        assertNull(HlcStep.refusal(Hlc.MAX_PHYSICAL_MILLIS, 5))
        assertEquals(HlcResult.Exhausted, HlcStep.refusal(Hlc.MAX_PHYSICAL_MILLIS + 1, 5))
    }

    @Test
    fun whatIsIssuedIsGreaterThanAllThatWasSeenWhateverTheOrder() {
        val random = Random(SEED)
        repeat(20_000) {
            val seen = List(random.nextInt(4)) { random.nextHlc() }
            val now = random.nextLong(4)
            val issued = assertIs<HlcResult.Issued>(HlcStep.next(now, seen, "me")).hlc
            assertTrue(seen.all { it < issued } && issued.physicalMillis >= now, "$issued at $now after $seen")
            assertEquals(HlcResult.Issued(issued), HlcStep.next(now, seen.shuffled(random), "me"))
        }
    }

    @Test
    fun theOrderIsTotalAndThatOfTheTexts() {
        val random = Random(SEED)
        repeat(20_000) {
            val (a, b, c) = List(3) { random.nextHlc() }
            assertEquals(a.compareTo(b), -b.compareTo(a), "$a, $b")
            assertEquals(a == b, a.compareTo(b) == 0, "$a, $b")
            if (a <= b && b <= c) assertTrue(a <= c, "$a, $b, $c")
            assertEquals(a < b, a.encode() < b.encode(), "$a, $b")
            assertEquals(a, Hlc.decode(a.encode()))
        }
    }

    private companion object {
        const val SEED = 3

        /** The last two sort one way by UTF-16 code unit, the other by code point. */
        val DEVICES = listOf("", "a", "a:b", "b", "📺", "Ａ")

        fun Random.nextHlc() = Hlc(
            // Past 32 bits too, where the integers of JavaScript would wrap.
            if (nextInt(4) == 0) Hlc.MAX_PHYSICAL_MILLIS - 1 - nextLong(2) else nextLong(4),
            if (nextInt(4) == 0) Int.MAX_VALUE - nextInt(2) else nextInt(3),
            DEVICES.random(this),
        )
    }
}
