package io.github.zimbrel.qorvel.tv.guide

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/** What a key down of an arrow does in the grid, [NOTHING] until the next day is due. */
internal enum class ArrowMove { PROGRAMME, DAY, NOTHING }

/**
 * Left or Right kept down: from programme to programme first, then from day to day. Told by the times of the events and not by their
 * count, as each device repeats a key at its own pace.
 */
internal class HeldArrow {
    private var jumpedAt: Long? = null

    /** A key down at [eventTime] of an arrow that is down since [downTime], in milliseconds. */
    fun moveOf(downTime: Long, eventTime: Long): ArrowMove {
        if (eventTime - downTime < DAYS_AFTER_MS) {
            jumpedAt = null
            return ArrowMove.PROGRAMME
        }
        if (jumpedAt?.let { eventTime - it < DAY_EVERY_MS } == true) return ArrowMove.NOTHING
        jumpedAt = eventTime
        return ArrowMove.DAY
    }

    private companion object {
        const val DAYS_AFTER_MS = 1_500L

        /** Long enough to read the day that comes in. */
        const val DAY_EVERY_MS = 700L
    }
}

/** The same time of the day, [days] later, in [zone]: a day of a change of the clocks has not 24 hours. */
internal fun daysFrom(time: Long, days: Int, zone: TimeZone = TimeZone.getDefault()): Long =
    GregorianCalendar(zone, Locale.ROOT).apply {
        timeInMillis = time
        add(Calendar.DAY_OF_MONTH, days)
    }.timeInMillis
