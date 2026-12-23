package io.github.zimbrel.qorvel.tv.player.timeshift

import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.timeshift.TestStreamBytes.pcrPacket
import io.github.zimbrel.qorvel.tv.player.timeshift.TestStreamBytes.plainPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The clock of a TS stream is its PCR: read in order, whatever the size of the reads, it gives a time that only goes forward, even
 * when the provider's encoder starts again or the clock wraps.
 */
class PcrTimelineTest {

    private val red get() = TestStreamBytes.get(TestStreams.ts[0].path)
    private val green get() = TestStreamBytes.get(TestStreams.ts[1].path)

    /** Reads [bytes] in chunks that do not fall on packet boundaries, as a network read does. */
    private fun PcrTimeline.readInChunks(bytes: ByteArray, chunk: Int = 1_000): List<TimeMark> =
        (bytes.indices step chunk).flatMap { from -> read(bytes, from, minOf(from + chunk, bytes.size)) }

    @Test
    fun everyPcrOfATestStreamGivesAMarkFortyMillisecondsAfterTheLast() {
        val timeline = PcrTimeline(spacing = Duration.ZERO)
        val bytes = red

        val marks = timeline.readInChunks(bytes)

        assertEquals(100, marks.size)
        assertEquals(Duration.ZERO, marks.first().time)
        marks.zipWithNext().forEach { (before, after) ->
            assertEquals(40.milliseconds, after.time - before.time)
            assertTrue(after.position > before.position)
        }
        marks.forEach { mark ->
            assertEquals(0, mark.position % TestStreamBytes.PACKET_SIZE)
            assertEquals(0x47.toByte(), bytes[mark.position.toInt()])
            // An adaptation field that carries a PCR.
            assertEquals(0x20, bytes[mark.position.toInt() + 3].toInt() and 0x20)
            assertEquals(0x10, bytes[mark.position.toInt() + 5].toInt() and 0x10)
        }
        assertEquals(3_960.milliseconds, timeline.now)
    }

    @Test
    fun marksAreKeptASecondApartByDefault() {
        val marks = PcrTimeline().readInChunks(red)

        assertEquals(listOf(0.seconds, 1.seconds, 2.seconds, 3.seconds), marks.map { it.time })
    }

    @Test
    fun aPcrThatGoesBackwardsMovesTheTimeOnByTheLastRegularStep() {
        val timeline = PcrTimeline(spacing = Duration.ZERO)

        val marks = timeline.readInChunks(red + green)

        assertEquals(200, marks.size)
        marks.zipWithNext().forEach { (before, after) -> assertEquals(40.milliseconds, after.time - before.time) }
        assertEquals(7_960.milliseconds, timeline.now)
    }

    @Test
    fun aPcrThatJumpsMoreThanASecondForwardIsADiscontinuity() {
        val timeline = PcrTimeline(spacing = Duration.ZERO)

        val later = 3_600 + 2 * CLOCK_HZ

        timeline.read(pcrPacket(PID, 0) + pcrPacket(PID, 3_600) + pcrPacket(PID, later) + pcrPacket(PID, later + 3_600))

        assertEquals(120.milliseconds, timeline.now)
    }

    @Test
    fun aPcrFlaggedAsDiscontinuousMovesTheTimeOnByTheLastRegularStep() {
        val timeline = PcrTimeline(spacing = Duration.ZERO)

        timeline.read(pcrPacket(PID, 0) + pcrPacket(PID, 3_600) + pcrPacket(PID, 5_000, discontinuity = true) + pcrPacket(PID, 8_600))

        assertEquals(120.milliseconds, timeline.now)
    }

    @Test
    fun aDiscontinuityBeforeAnyRegularStepMovesTheTimeOnByNothing() {
        val timeline = PcrTimeline(spacing = Duration.ZERO)

        val marks = timeline.read(pcrPacket(PID, 50 * CLOCK_HZ) + pcrPacket(PID, 0) + pcrPacket(PID, 3_600))

        assertEquals(listOf(Duration.ZERO, Duration.ZERO, 40.milliseconds), marks.map { it.time })
    }

    @Test
    fun aPcrThatWrapsAroundItsThirtyThreeBitsGoesOnByItsRealStep() {
        val timeline = PcrTimeline(spacing = Duration.ZERO)
        // A step of 20 ms over the wrap, unlike the regular 40 ms: taken as a discontinuity, it would give 80 ms.
        val last = (1L shl 33) - 900

        timeline.read(pcrPacket(PID, last - 3_600) + pcrPacket(PID, last) + pcrPacket(PID, 900))

        assertEquals(60.milliseconds, timeline.now)
    }

    @Test
    fun theExtensionAddsTicksOfTheTwentySevenMegahertzClock() {
        val timeline = PcrTimeline(spacing = Duration.ZERO)

        timeline.read(pcrPacket(PID, 0) + pcrPacket(PID, 0, extension = 270))

        assertEquals(10.0, timeline.now.inWholeNanoseconds / 1_000.0, 0.001)
    }

    @Test
    fun onlyTheFirstPidThatCarriesAPcrIsTheClock() {
        val timeline = PcrTimeline(spacing = Duration.ZERO)

        val marks = timeline.read(pcrPacket(PID, 0) + pcrPacket(OTHER_PID, 90 * CLOCK_HZ) + pcrPacket(PID, 3_600))

        assertEquals(listOf(0L, 2L * TestStreamBytes.PACKET_SIZE), marks.map { it.position })
        assertEquals(40.milliseconds, timeline.now)
    }

    @Test
    fun aRestartDropsThePacketLeftHalfReadAndTakesTheNextPcrAsADiscontinuity() {
        val timeline = PcrTimeline(spacing = Duration.ZERO)
        val half = pcrPacket(PID, 7_200).copyOf(TestStreamBytes.PACKET_SIZE / 2)
        timeline.read(pcrPacket(PID, 0) + pcrPacket(PID, 3_600) + half)

        timeline.restart()
        // 20 ms after the last PCR, a regular step otherwise: after the restart, it moves the time on by the last regular 40 ms.
        val marks = timeline.read(plainPacket(PID) + pcrPacket(PID, 3_600 + 1_800))

        val position = 2L * TestStreamBytes.PACKET_SIZE + half.size + TestStreamBytes.PACKET_SIZE
        assertEquals(listOf(TimeMark(position, 80.milliseconds)), marks)
    }

    private companion object {
        const val PID = 0x100
        const val OTHER_PID = 0x200
        const val CLOCK_HZ = 90_000L
    }
}
