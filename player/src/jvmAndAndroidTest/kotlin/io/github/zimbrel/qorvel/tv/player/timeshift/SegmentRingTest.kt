package io.github.zimbrel.qorvel.tv.player.timeshift

import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.teststreams.TestStreams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The pause buffer keeps the last stretch of a stream on internal storage: never longer than the level allows, never more than a
 * quarter of the free space, and nothing of a previous run.
 */
class SegmentRingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val folder: File get() = File(tmp.root, "timeshift")

    /** Plenty of room: only the duration bounds the ring. */
    private fun ring(maxDuration: Duration = 2.hours, freeSpace: () -> Long = { Long.MAX_VALUE / 8 }) =
        SegmentRing(folder, maxDuration, freeSpace)

    private fun SegmentRing.write(bytes: Int, duration: Duration, vararg marks: TimeMark): Segment {
        nextFile().writeBytes(ByteArray(bytes))
        return commit(duration, marks.toList())
    }

    @Test
    fun committedSegmentsAreKeptInOrderWithTheirSizeAndDuration() {
        val ring = ring()

        val first = ring.write(100, 2.seconds)
        val second = ring.write(200, 3.seconds)
        val third = ring.write(300, 4.seconds)

        assertEquals(listOf(first, second, third), ring.segments)
        assertEquals(listOf(100L, 200L, 300L), ring.segments.map { it.bytes })
        assertEquals(listOf(2.seconds, 3.seconds, 4.seconds), ring.segments.map { it.duration })
        assertTrue(ring.segments.all { it.file.isFile })
        assertEquals(600L, ring.bytes)
        assertEquals(9.seconds, ring.duration)
    }

    @Test
    fun theSegmentUnderWayKeepsItsFileUntilItIsCommitted() {
        val ring = ring()

        val file = ring.nextFile()
        assertEquals(file, ring.nextFile())
        file.writeBytes(ByteArray(10))
        val committed = ring.commit(1.seconds)

        val next = ring.nextFile()
        assertEquals(file, committed.file)
        assertNotEquals(file, next)
        assertTrue(ring.write(10, 1.seconds).sequence > committed.sequence)
    }

    @Test
    fun theOldestSegmentGoesOnceTheDurationIsReached() {
        val ring = ring(maxDuration = 10.seconds)

        val oldest = ring.write(10, 4.seconds)
        ring.write(10, 4.seconds)
        ring.write(10, 4.seconds)

        assertFalse(oldest.file.exists())
        assertFalse(oldest in ring.segments)
        assertEquals(2, ring.segments.size)
        assertTrue(ring.duration <= 10.seconds)
    }

    @Test
    fun aQuarterOfTheFreeSpaceBoundsTheRingBeforeItsDuration() {
        // The space the ring takes is no longer free: it settles at a fifth of the space free at the start (2 000 of 10 000 bytes),
        // not at a quarter, and stays there.
        val freeAtStart = 10_000L
        lateinit var ring: SegmentRing
        ring = ring(maxDuration = 2.hours, freeSpace = { freeAtStart - ring.diskBytes() })

        val oldest = ring.write(500, 2.seconds)
        repeat(3) { ring.write(500, 2.seconds) }
        assertTrue(oldest.file.exists())
        ring.write(500, 2.seconds)

        assertFalse(oldest.file.exists())
        assertEquals(4, ring.segments.size)
        repeat(20) {
            ring.write(500, 2.seconds)
            assertEquals(2_000L, ring.bytes)
        }
    }

    @Test
    fun theNewestSegmentStaysEvenAboveTheBounds() {
        // It is the edge of the live picture, which the player reads.
        val ring = ring(maxDuration = 1.seconds, freeSpace = { 100L })

        ring.write(1_000, 2.seconds)
        val newest = ring.write(1_000, 2.seconds)

        assertEquals(listOf(newest), ring.segments)
        assertTrue(newest.file.exists())
    }

    @Test
    fun aFolderEmptiedByTheSystemIsMadeAgainAndTheRingGoesOn() {
        val ring = ring(maxDuration = 2.seconds)
        val lost = ring.write(10, 1.seconds)

        folder.deleteRecursively()
        val next = ring.write(20, 1.seconds)
        val last = ring.write(30, 1.seconds)

        assertTrue(next.file.exists())
        assertEquals(20L, next.bytes)
        assertEquals(listOf(next, last), ring.segments)
        assertFalse(lost in ring.segments)
        assertEquals(50L, ring.bytes)
    }

    @Test
    fun aRingLeftByAPreviousRunIsDeletedWhenANewOneOpens() {
        val leftover = File(folder, "00000000000000000007.seg").apply { parentFile!!.mkdirs(); writeText("old") }
        val stray = File(folder, "partial.tmp").apply { writeText("old") }

        val ring = ring()

        assertFalse(leftover.exists())
        assertFalse(stray.exists())
        assertTrue(ring.segments.isEmpty())
        assertTrue(folder.isDirectory)
    }

    @Test
    fun closingTheRingDeletesItsSegments() {
        val ring = ring()
        val segment = ring.write(10, 1.seconds)
        val underWay = ring.nextFile().apply { writeText("x") }

        ring.close()

        assertFalse(segment.file.exists())
        assertFalse(underWay.exists())
        assertTrue(ring.segments.isEmpty())
    }

    @Test
    fun eachLevelHasItsBufferDuration() {
        assertEquals(15.minutes, bufferDuration(RenderLevel.LIGHT))
        assertEquals(60.minutes, bufferDuration(RenderLevel.STANDARD))
        assertEquals(120.minutes, bufferDuration(RenderLevel.RICH))
    }

    @Test
    fun eachSegmentStartsWhereThePreviousOneEndsInTimeAndInBytes() {
        val ring = ring(maxDuration = 5.seconds)

        val first = ring.write(100, 2.seconds)
        val second = ring.write(200, 3.seconds)
        val third = ring.write(300, 4.seconds)

        assertEquals(Duration.ZERO to 0L, first.start to first.position)
        assertEquals(2.seconds to 100L, second.start to second.position)
        // The rotation dropped the first two: the stream's time and bytes go on all the same.
        assertEquals(listOf(third), ring.segments)
        assertEquals(5.seconds to 300L, third.start to third.position)
    }

    @Test
    fun aTimeIsFoundAtTheLastMarkBeforeItInItsSegment() {
        val ring = ring()
        val first = ring.write(1_000, 2.seconds, TimeMark(400, 1.seconds), TimeMark(700, 1.5.seconds))
        val second = ring.write(1_000, 2.seconds, TimeMark(1_500, 3.seconds))

        assertEquals(RingPosition(first, 0, Duration.ZERO), ring.positionAt(0.5.seconds))
        assertEquals(RingPosition(first, 400, 1.seconds), ring.positionAt(1.seconds))
        assertEquals(RingPosition(first, 700, 1.5.seconds), ring.positionAt(1.9.seconds))
        assertEquals(RingPosition(second, 0, 2.seconds), ring.positionAt(2.5.seconds))
        assertEquals(RingPosition(second, 500, 3.seconds), ring.positionAt(3.2.seconds))
    }

    @Test
    fun aMarkOutsideItsSegmentIsLeftOut() {
        val ring = ring()
        ring.write(1_000, 2.seconds)

        val segment = ring.write(
            1_000, 2.seconds,
            TimeMark(900, 2.5.seconds), // before the segment's first byte: a packet cut by the previous segment
            TimeMark(1_200, 1.seconds), // before the segment's start
            TimeMark(1_300, 2.5.seconds),
            TimeMark(1_600, 4.seconds), // at its end: kept, the last PCR before the cut
            TimeMark(1_700, 4.5.seconds), // after its end
            TimeMark(2_000, 3.5.seconds), // past its last byte
        )

        assertEquals(listOf(TimeMark(1_300, 2.5.seconds), TimeMark(1_600, 4.seconds)), segment.marks)
    }

    @Test
    fun theDurationsOfTheSegmentsOfAnHlsStreamIndexIt() {
        val directory = TestStreams.hls[0].path.substringBeforeLast('/') + "/video"
        val playlist = TestStreamBytes.get("$directory/index.m3u8").toString(Charsets.UTF_8).lines()
        val durations = playlist.filter { it.startsWith(EXTINF) }.map { it.removePrefix(EXTINF).substringBefore(',').toDouble().seconds }
        val names = playlist.filter { it.isNotBlank() && !it.startsWith("#") }
        val ring = ring()

        val segments = names.zip(durations).map { (name, duration) ->
            ring.nextFile().writeBytes(TestStreamBytes.get("$directory/$name"))
            ring.commit(duration)
        }

        assertEquals(3, segments.size)
        assertEquals(RingPosition(segments[0], 0, Duration.ZERO), ring.positionAt(Duration.ZERO))
        assertEquals(RingPosition(segments[1], 0, 2.seconds), ring.positionAt(3.seconds))
        assertEquals(RingPosition(segments[2], 0, 4.seconds), ring.positionAt(5.9.seconds))
    }

    @Test
    fun aTimeOutsideTheRingIsFoundAtItsEdges() {
        val ring = ring(maxDuration = 4.seconds)
        ring.write(1_000, 2.seconds)
        val kept = ring.write(1_000, 2.seconds, TimeMark(1_200, 2.5.seconds))
        val newest = ring.write(1_000, 2.seconds, TimeMark(2_300, 4.5.seconds), TimeMark(2_600, 5.seconds))

        assertEquals(listOf(kept, newest), ring.segments)
        // Gone with the rotation: the oldest kept instead.
        assertEquals(RingPosition(kept, 0, 2.seconds), ring.positionAt(1.seconds))
        assertEquals(RingPosition(newest, 600, 5.seconds), ring.positionAt(1.hours))
    }

    @Test
    fun anEmptyRingHasNoPosition() {
        assertNull(ring().positionAt(Duration.ZERO))
    }

    @Test
    fun aSegmentKeepsWhatWasLostBeforeIt() {
        val ring = ring()
        ring.nextFile().writeBytes(ByteArray(10))

        val segment = ring.commit(2.seconds, gapBefore = 30.seconds)

        assertEquals(30.seconds, segment.gapBefore)
        assertEquals(Duration.ZERO, ring.write(10, 2.seconds).gapBefore)
    }

    /** What the ring's files take on the disk, the segment under way included. */
    private fun SegmentRing.diskBytes(): Long = folder.listFiles().orEmpty().sumOf { it.length() }

    private companion object {
        const val EXTINF = "#EXTINF:"
    }
}
