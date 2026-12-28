package io.github.zimbrel.qorvel.ui.guide

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The first day the guide shows, counted from today, and the last one. */
private const val FIRST_DAY = -3
private const val LAST_DAY = 6

/** The hour the evening is shown from. */
private const val EVENING = 21

/** How long before now the grid starts, for what is on to be seen begun. */
private val BEFORE_NOW = 17.minutes

private val HALF_HOUR = 30.minutes

/** The start of the day of [at], [days] later, in [zone]: a day of a change of the clocks has not 24 hours. */
internal fun dayStart(at: Instant, days: Int = 0, zone: TimeZone = TimeZone.getDefault()): Instant = at.onCalendar(zone) {
    // The day first: from one whose midnight the change of the clocks skips, the others would start an hour late too.
    add(Calendar.DAY_OF_MONTH, days)
    atHour(0)
}

/** The days the guide shows at [now], each by its start. */
internal fun guideDays(now: Instant, zone: TimeZone = TimeZone.getDefault()): List<Instant> = (FIRST_DAY..LAST_DAY).map { dayStart(now, it, zone) }

/** All the time the guide shows at [now]: its days, whole. */
internal fun guideSpan(now: Instant, zone: TimeZone = TimeZone.getDefault()): ClosedRange<Instant> = dayStart(now, FIRST_DAY, zone)..dayStart(now, LAST_DAY + 1, zone)

/** The evening of the day of [now]. */
internal fun evening(now: Instant, zone: TimeZone = TimeZone.getDefault()): Instant = now.onCalendar(zone) { atHour(EVENING) }

/** The time of the day of [at] on the day that starts at [day]. */
internal fun sameTimeOn(day: Instant, at: Instant, zone: TimeZone = TimeZone.getDefault()): Instant {
    val time = GregorianCalendar(zone, Locale.ROOT).apply { timeInMillis = at.toEpochMilliseconds() }
    return day.onCalendar(zone) {
        set(Calendar.HOUR_OF_DAY, time.get(Calendar.HOUR_OF_DAY))
        set(Calendar.MINUTE, time.get(Calendar.MINUTE))
    }
}

/** Where the grid starts to show what is on at [now]. */
internal fun startFor(now: Instant): Instant = now - BEFORE_NOW

/** The half hour that is under way at [at]. */
internal fun halfHourOf(at: Instant): Instant = at.toEpochMilliseconds().let { Instant.fromEpochMilliseconds(it - it.mod(HALF_HOUR.inWholeMilliseconds)) }

private fun Calendar.atHour(hour: Int) {
    set(Calendar.HOUR_OF_DAY, hour)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}

private fun Instant.onCalendar(zone: TimeZone, change: GregorianCalendar.() -> Unit): Instant =
    Instant.fromEpochMilliseconds(GregorianCalendar(zone, Locale.ROOT).also { it.timeInMillis = toEpochMilliseconds() }.apply(change).timeInMillis)
