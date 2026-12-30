package io.github.zimbrel.qorvel.desktop.trial

/**
 * A short transport stream that goes on for as long as it is watched: each [loop] is the same packets, their clocks and their counters
 * going on from the loop before. It has to last a whole number of pictures and of frames of sound, [ticks] in all at 90 kHz.
 */
class LoopedStream(private val packets: ByteArray, val ticks: Long) {
    /** How many packets of a loop count, by their PID. */
    private val counted = IntArray(PIDS)

    init {
        require(packets.isNotEmpty() && packets.size % PACKET == 0) { "not whole packets" }
        for (at in packets.indices step PACKET) {
            require(packets[at] == SYNC) { "no packet at $at" }
            if (packets.hasPayload(at)) counted[packets.pid(at)]++
        }
    }

    val bytes: Int get() = packets.size

    fun loop(number: Int): ByteArray {
        val shifted = packets.copyOf()
        val later = number * ticks
        for (at in shifted.indices step PACKET) {
            val counter = (shifted[at + 3] + number * counted[shifted.pid(at)]) and 0xF
            shifted[at + 3] = (shifted[at + 3].toInt() and 0xF0 or counter).toByte()
            shifted.delayPcr(at, later)
            shifted.delayPes(at, later)
        }
        return shifted
    }

    private fun ByteArray.delayPcr(at: Int, later: Long) {
        if (!hasAdaptation(at) || unsigned(at + 4) == 0 || unsigned(at + 5) and PCR_FLAG == 0) return
        // 33 bits of 90 kHz, 6 reserved, 9 of 27 MHz.
        val field = at + 6
        var base = 0L
        for (index in 0 until 4) base = base shl 8 or unsigned(field + index).toLong()
        base = base shl 1 or (unsigned(field + 4) shr 7).toLong()
        base = (base + later) and CLOCK
        for (index in 0 until 4) this[field + index] = (base shr (25 - 8 * index)).toByte()
        this[field + 4] = (((base and 1) shl 7).toInt() or (unsigned(field + 4) and 0x7F)).toByte()
    }

    private fun ByteArray.delayPes(at: Int, later: Long) {
        if (unsigned(at + 1) and START_FLAG == 0 || !hasPayload(at)) return
        val pes = at + 4 + if (hasAdaptation(at)) 1 + unsigned(at + 4) else 0
        if (pes + PES_HEADER > at + PACKET) return
        // A table starts otherwise.
        if (unsigned(pes) != 0 || unsigned(pes + 1) != 0 || unsigned(pes + 2) != 1) return
        val flags = unsigned(pes + 7)
        if (flags and PTS_FLAG != 0) delayStamp(pes + 9, later)
        if (flags and DTS_FLAG != 0) delayStamp(pes + 14, later)
    }

    /** 33 bits in 5 bytes, each part followed by a 1. */
    private fun ByteArray.delayStamp(at: Int, later: Long) {
        val stamp = (stampAt(at) + later) and CLOCK
        this[at] = (unsigned(at) and 0xF0 or ((stamp shr 30).toInt() and 0x7 shl 1) or 1).toByte()
        this[at + 1] = (stamp shr 22).toByte()
        this[at + 2] = ((stamp shr 15).toInt() and 0x7F shl 1 or 1).toByte()
        this[at + 3] = (stamp shr 7).toByte()
        this[at + 4] = (stamp.toInt() and 0x7F shl 1 or 1).toByte()
    }

    companion object {
        const val PACKET = 188
        private const val SYNC: Byte = 0x47
        private const val PIDS = 0x2000
        private const val START_FLAG = 0x40
        private const val PCR_FLAG = 0x10
        private const val PTS_FLAG = 0x80
        private const val DTS_FLAG = 0x40

        /** Up to the end of both stamps. */
        private const val PES_HEADER = 19
        private const val CLOCK = (1L shl 33) - 1

        private fun ByteArray.unsigned(at: Int) = this[at].toInt() and 0xFF

        fun ByteArray.pid(at: Int) = unsigned(at + 1) and 0x1F shl 8 or unsigned(at + 2)

        fun ByteArray.hasPayload(at: Int) = unsigned(at + 3) and 0x10 != 0

        private fun ByteArray.hasAdaptation(at: Int) = unsigned(at + 3) and 0x20 != 0

        fun ByteArray.stampAt(at: Int): Long =
            (unsigned(at) shr 1 and 0x7).toLong() shl 30 or (unsigned(at + 1).toLong() shl 22) or
                ((unsigned(at + 2) shr 1).toLong() shl 15) or (unsigned(at + 3).toLong() shl 7) or (unsigned(at + 4) shr 1).toLong()
    }
}
