package io.github.zimbrel.qorvel.core.overlay

/**
 * A hybrid logical clock value, which dates every write of the overlay: physical UTC milliseconds, a counter that
 * orders events within one millisecond, and the device that issued it. Ordered by time, then counter,
 * then device (plain code-unit order, as [OrderPosition] orders devices), so the order is total.
 */
data class Hlc(val physicalMillis: Long, val counter: Int, val deviceId: String) : Comparable<Hlc> {
    init {
        require(physicalMillis in 0..MAX_PHYSICAL_MILLIS) { "Physical time out of range" }
        require(counter >= 0) { "Negative counter" }
    }

    override fun compareTo(other: Hlc): Int = compareValuesBy(this, other, Hlc::physicalMillis, Hlc::counter, Hlc::deviceId)

    /**
     * A text whose plain string order is the order of the clocks: time and counter left-padded with
     * zeros to a fixed width, then the device, which may itself contain the separator.
     */
    fun encode(): String =
        physicalMillis.toString().padStart(PHYSICAL_DIGITS, '0') + SEPARATOR +
            counter.toString().padStart(COUNTER_DIGITS, '0') + SEPARATOR + deviceId

    companion object {
        /** The largest physical time [encode] can write at its fixed width (year 33658). */
        const val MAX_PHYSICAL_MILLIS = 999_999_999_999_999L

        private const val SEPARATOR = ':'
        private const val PHYSICAL_DIGITS = 15
        private const val COUNTER_DIGITS = 10

        /** The clock [encode] wrote, or `null` if [text] is not in that exact format. */
        fun decode(text: String): Hlc? {
            val parts = text.split(SEPARATOR, limit = 3)
            if (parts.size != 3) return null
            val (physical, counter, device) = parts
            if (!physical.isFixedWidthNumber(PHYSICAL_DIGITS) || !counter.isFixedWidthNumber(COUNTER_DIGITS)) return null
            val counterValue = counter.toLongOrNull()?.takeIf { it <= Int.MAX_VALUE } ?: return null
            return Hlc(physical.toLong(), counterValue.toInt(), device)
        }

        private fun String.isFixedWidthNumber(width: Int) = length == width && all { it in '0'..'9' }
    }
}
