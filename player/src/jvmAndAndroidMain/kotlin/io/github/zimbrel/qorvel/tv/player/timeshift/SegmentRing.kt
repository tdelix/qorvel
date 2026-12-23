package io.github.zimbrel.qorvel.tv.player.timeshift

import java.io.File
import kotlin.time.Duration

/**
 * A stretch of the stream written whole: [file] holds its [bytes], which play for [duration]; [sequence] grows with each one. It
 * starts at [start] in the stream's time and [position] bytes after the first byte recorded; [marks] place times inside it.
 * [gapBefore] is what a cut of the network lost just before it, by the clock: the stream's time does not count it.
 */
data class Segment(
    val sequence: Long,
    val file: File,
    val bytes: Long,
    val duration: Duration,
    val start: Duration = Duration.ZERO,
    val position: Long = 0L,
    val marks: List<TimeMark> = emptyList(),
    val gapBefore: Duration = Duration.ZERO,
)

/**
 * The pause buffer on internal storage: segments written one after the other, the oldest deleted once the ring plays longer than
 * [maxDuration] or takes more than a quarter of the free space. The newest stays whatever the bounds: it is the edge of the live
 * picture. Opening deletes what the folder holds, a ring left by a previous run included; one ring at a time owns [folder].
 *
 * @param freeSpace the bytes still free where [folder] is, read after each write: what the ring takes is no longer free.
 */
class SegmentRing(
    private val folder: File,
    private val maxDuration: Duration,
    private val freeSpace: () -> Long = folder::getUsableSpace,
) : AutoCloseable {
    private val kept = ArrayDeque<Segment>()
    private var next = 0L
    private var keptBytes = 0L
    private var keptDuration = Duration.ZERO
    private var streamTime = Duration.ZERO
    private var streamBytes = 0L

    init {
        purge(folder)
        folder.mkdirs()
    }

    /** The segments kept, the oldest first. */
    val segments: List<Segment>
        @Synchronized get() = kept.toList()

    /** What the kept segments take. */
    val bytes: Long
        @Synchronized get() = keptBytes

    /** How long the kept segments play. */
    val duration: Duration
        @Synchronized get() = keptDuration

    /**
     * The file of the segment under way, the same until [commit]. Its folder is made again if the system emptied the cache
     * meanwhile: the free space of a missing folder reads as none.
     */
    @Synchronized
    fun nextFile(): File {
        folder.mkdirs()
        return File(folder, SEGMENT_NAME.format(next))
    }

    /**
     * Keeps the segment written to [nextFile], which plays for [duration], then deletes the oldest ones over the bounds. It starts
     * where the one before ends, in time and in bytes. Of [marks], in order, only those inside it stay: their position among its
     * bytes, their time from its start to its end, both included. [gapBefore]: what a cut lost before it.
     */
    @Synchronized
    fun commit(duration: Duration, marks: List<TimeMark> = emptyList(), gapBefore: Duration = Duration.ZERO): Segment {
        val file = nextFile()
        val bytes = file.length()
        val end = streamTime + duration
        val inside = marks.filter { it.position in streamBytes until streamBytes + bytes && it.time in streamTime..end }
        val segment = Segment(next++, file, bytes, duration, streamTime, streamBytes, inside, gapBefore)
        streamTime = end
        streamBytes += bytes
        keep(segment)
        rotate()
        return segment
    }

    private fun keep(segment: Segment) {
        kept.addLast(segment)
        keptBytes += segment.bytes
        keptDuration += segment.duration
    }

    /** The free space is read again after each deletion, which gives it back. A file the system already deleted is skipped. */
    private fun rotate() {
        while (kept.size > 1 && (keptDuration > maxDuration || keptBytes > freeSpace() * MAX_FREE_SHARE)) {
            val oldest = kept.removeFirst()
            keptBytes -= oldest.bytes
            keptDuration -= oldest.duration
            oldest.file.delete()
        }
    }

    /**
     * Where [time] is: in the last segment that starts by then, at its last mark by then, else at its start. A time before the
     * oldest segment kept is found at its start, a time past the end at the newest mark of the newest segment. Null while empty.
     */
    @Synchronized
    fun positionAt(time: Duration): RingPosition? {
        val segment = kept.lastOrNull { it.start <= time } ?: kept.firstOrNull() ?: return null
        val mark = segment.marks.lastOrNull { it.time <= time } ?: TimeMark(segment.position, segment.start)
        return RingPosition(segment, mark.position - segment.position, mark.time)
    }

    /** Deletes every segment, the one under way included. */
    @Synchronized
    override fun close() {
        kept.clear()
        keptBytes = 0L
        keptDuration = Duration.ZERO
        purge(folder)
    }

    companion object {
        /** The share of the free space the ring may take. */
        const val MAX_FREE_SHARE = 0.25

        private const val SEGMENT_NAME = "%020d.seg"

        /** Deletes what [folder] holds, and keeps the folder. */
        fun purge(folder: File) {
            folder.listFiles()?.forEach { it.deleteRecursively() }
        }
    }
}
