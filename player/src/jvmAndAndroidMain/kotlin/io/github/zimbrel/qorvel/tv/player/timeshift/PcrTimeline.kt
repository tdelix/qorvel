package io.github.zimbrel.qorvel.tv.player.timeshift

import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The time of a recorded MPEG-TS stream, read from its program clock reference (PCR), the clock of the encoder.
 *
 * The bytes are read in the order they are recorded, in reads of any size: a packet cut between two reads is kept until it is
 * whole. The clock is the PCR of the first PID that carries one. The first PCR is time zero; each next one moves the time on by
 * its distance from the one before, taken modulo the 33 bits of the PCR base so that the wrap of the counter goes unnoticed.
 *
 * Discontinuity: a PCR that goes back, that jumps more than [MAX_STEP] ahead (a stream carries one every 100 ms at most), that is
 * flagged as discontinuous, or that is the first one after [restart], neither takes the time back nor makes it jump: the time moves
 * on by the last regular step (nothing before the first one), and that PCR is the reference from then on. The time thus only goes
 * forward, whatever the encoder of the provider does.
 *
 * Read by one thread, the one that records.
 *
 * @param spacing the least time between two marks: a mark per PCR would be 25 a second.
 */
class PcrTimeline(spacing: Duration = 1.seconds) {
    private val spacingTicks = spacing.toTicks()
    private val pending = ByteArray(PACKET_SIZE)
    private var pendingSize = 0
    private var pendingPosition = 0L
    private var position = 0L
    private var clockPid: Int? = null
    private var reference: Long? = null
    private var regularStep = 0L
    private var ticks = 0L
    private var lastMark: Long? = null
    private var restarted = false

    /** The time of the last PCR read, zero before the first one. */
    val now: Duration get() = ticks.toDuration()

    /** Reads the stream's next bytes, from [from] to [until] in [bytes], and gives a mark for the PCRs at least the spacing apart. */
    fun read(bytes: ByteArray, from: Int = 0, until: Int = bytes.size): List<TimeMark> {
        val marks = mutableListOf<TimeMark>()
        var index = from
        while (index < until) {
            if (pendingSize == 0 && bytes[index] != SYNC_BYTE) {
                // Out of step: the next packet starts at the next sync byte.
                index++
                position++
                continue
            }
            if (pendingSize == 0 && until - index >= PACKET_SIZE) {
                packet(bytes, index, position)?.let(marks::add)
                index += PACKET_SIZE
                position += PACKET_SIZE
                continue
            }
            if (pendingSize == 0) pendingPosition = position
            val taken = minOf(PACKET_SIZE - pendingSize, until - index)
            bytes.copyInto(pending, pendingSize, index, index + taken)
            pendingSize += taken
            index += taken
            position += taken
            if (pendingSize == PACKET_SIZE) {
                pendingSize = 0
                packet(pending, 0, pendingPosition)?.let(marks::add)
            }
        }
        return marks
    }

    /** The stream goes on over a new connection: the packet left half read is dropped, and the next PCR is a discontinuity. */
    fun restart() {
        pendingSize = 0
        restarted = true
    }

    /** Moves the time on by the PCR the packet at [at] carries, if it is the clock's, and gives its mark if one is due. */
    private fun packet(bytes: ByteArray, at: Int, position: Long): TimeMark? {
        val pcr = readPcr(bytes, at) ?: return null
        val pid = (bytes.u8(at + PID_HIGH) and PID_HIGH_MASK shl Byte.SIZE_BITS) or bytes.u8(at + PID_LOW)
        if (clockPid == null) clockPid = pid
        if (pid != clockPid) return null
        reference?.let { previous ->
            val step = Math.floorMod(pcr - previous, PCR_WRAP)
            val discontinuous = restarted || bytes.u8(at + FLAGS) and DISCONTINUITY_FLAG != 0 || step > MAX_STEP_TICKS
            if (discontinuous) {
                ticks += regularStep
            } else {
                ticks += step
                regularStep = step
            }
        }
        reference = pcr
        restarted = false
        if (lastMark?.let { ticks - it < spacingTicks } == true) return null
        lastMark = ticks
        return TimeMark(position, ticks.toDuration())
    }

    private companion object {
        const val PACKET_SIZE = 188
        const val SYNC_BYTE: Byte = 0x47
        const val PID_HIGH_MASK = 0x1F
        const val ADAPTATION_FIELD_BIT = 0x20
        // Places in a packet: the PID over two bytes, the control byte, then the adaptation field (length, flags, PCR).
        const val PID_HIGH = 1
        const val PID_LOW = 2
        const val CONTROL = 3
        const val ADAPTATION_LENGTH = 4
        const val FLAGS = 5
        const val PCR = 6
        const val DISCONTINUITY_FLAG = 0x80
        const val PCR_FLAG = 0x10

        /** The flags byte and the six bytes of the PCR. */
        const val PCR_FIELD_LENGTH = 7

        /** The PCR counts at 27 MHz: a 33-bit base at 90 kHz, times 300, plus a 9-bit extension. */
        const val TICKS_PER_SECOND = 27_000_000L
        const val BASE_TO_TICKS = 300L
        const val PCR_WRAP = (1L shl 33) * BASE_TO_TICKS
        val MAX_STEP: Duration = 1.seconds
        val MAX_STEP_TICKS = MAX_STEP.toTicks()

        fun ByteArray.u8(index: Int): Int = this[index].toInt() and 0xFF

        /** The PCR the adaptation field of the packet at [at] carries, in ticks of 27 MHz, or null. */
        fun readPcr(bytes: ByteArray, at: Int): Long? {
            if (bytes.u8(at + CONTROL) and ADAPTATION_FIELD_BIT == 0) return null
            if (bytes.u8(at + ADAPTATION_LENGTH) < PCR_FIELD_LENGTH || bytes.u8(at + FLAGS) and PCR_FLAG == 0) return null
            val pcr = at + PCR
            // 33 bits of base over four bytes and one bit, six reserved bits, then 9 bits of extension.
            val base = (bytes.u8(pcr).toLong() shl 25) or (bytes.u8(pcr + 1).toLong() shl 17) or
                (bytes.u8(pcr + 2).toLong() shl 9) or (bytes.u8(pcr + 3).toLong() shl 1) or (bytes.u8(pcr + 4).toLong() shr 7)
            val extension = ((bytes.u8(pcr + 4) and 1) shl Byte.SIZE_BITS) or bytes.u8(pcr + 5)
            return base * BASE_TO_TICKS + extension
        }

        fun Duration.toTicks(): Long = inWholeNanoseconds * (TICKS_PER_SECOND / 1_000_000) / 1_000

        fun Long.toDuration(): Duration = (this * 1_000 / (TICKS_PER_SECOND / 1_000_000)).nanoseconds
    }
}
