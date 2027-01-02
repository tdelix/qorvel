package io.github.zimbrel.qorvel.ui.guide

import io.github.zimbrel.qorvel.core.catchup.replayedDaysBefore
import io.github.zimbrel.qorvel.core.db.GuideDay
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The first day the guide always shows, counted from today, and the last one. A replay that goes further back shows them all. */
private const val FIRST_DAY = -3
private const val LAST_DAY = 6

/** The hour the evening is shown from. */
private const val EVENING = 21

/** How long before now the grid starts, for what is on to be seen begun. */
private val BEFORE_NOW = 17.minutes

/** How long before now a grid that was moved may start, for it to be still at what is on. */
private val MOVED_A_LITTLE = 60.minutes

private val HALF_HOUR = 30.minutes

/** The start of the day of [at], [days] later, in [zone]: a day of a change of the clocks has not 24 hours. */
internal fun dayStart(at: Instant, days: Int = 0, zone: TimeZone = TimeZone.getDefault()): Instant = at.onCalendar(zone) {
    // The day first: from one whose midnight the change of the clocks skips, the others would start an hour late too.
    add(Calendar.DAY_OF_MONTH, days)
    atHour(0)
}

/** The first day, counted from today, of a guide whose deepest replay is of [kept] days. */
private fun firstDay(now: Instant, kept: Int, zone: TimeZone): Int = minOf(FIRST_DAY, -replayedDaysBefore(now, kept) { dayStart(now, it, zone) })

/** The days the guide shows at [now], each by its start; [kept] are the days of the deepest replay of its channels. */
internal fun guideDays(now: Instant, zone: TimeZone = TimeZone.getDefault(), kept: Int = 0): List<Instant> = (firstDay(now, kept, zone)..LAST_DAY).map { dayStart(now, it, zone) }

/** All the time the guide shows at [now]: its days, whole. */
internal fun guideSpan(now: Instant, zone: TimeZone = TimeZone.getDefault(), kept: Int = 0): ClosedRange<Instant> = dayStart(now, firstDay(now, kept, zone), zone)..dayStart(now, LAST_DAY + 1, zone)

/** The days that one channel has at [now]: those of its replay of [kept] days, none of them without replay, today and those to come. */
internal fun channelDays(now: Instant, kept: Int, zone: TimeZone = TimeZone.getDefault()): List<GuideDay> =
    (-replayedDaysBefore(now, kept) { dayStart(now, it, zone) }..LAST_DAY + 1).map { dayStart(now, it, zone) }.zipWithNext(::GuideDay)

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

/** Whether a grid that starts at this time is still at what is on at [now], from a little before it, or moved a little. */
private fun Instant.isAbout(now: Instant): Boolean = now - this in Duration.ZERO..MOVED_A_LITTLE

/** The day a grid that starts at [from] shows, null for what is on at [now]: that of now where it is about it, though it may start the day before. */
internal fun dayShown(from: Instant?, now: Instant, zone: TimeZone = TimeZone.getDefault()): Instant =
    dayStart(from?.takeUnless { it.isAbout(now) } ?: now, zone = zone)

/** Where a grid that starts at [from] does on the day that starts at [day], null for what is on at [now]: at the same time, never on the day before. */
internal fun startOn(day: Instant, from: Instant?, now: Instant, zone: TimeZone = TimeZone.getDefault()): Instant {
    val start = from ?: startFor(now)
    return if (start.isAbout(now)) maxOf(day, sameTimeOn(day, now, zone) - (now - start)) else sameTimeOn(day, start, zone)
}

/** The half hour that is under way at [at], on the clock of [zone]. */
internal fun halfHourOf(at: Instant, zone: TimeZone = TimeZone.getDefault()): Instant = at - (at.toEpochMilliseconds() + zone.pastTheHour(at)).mod(HALF_HOUR.inWholeMilliseconds).milliseconds

/** The number of the [half] hour, even for a whole hour on the clock of [zone]. */
internal fun numberOf(half: Instant, zone: TimeZone = TimeZone.getDefault()): Long =
    (half.toEpochMilliseconds() + zone.pastTheHour(half)).floorDiv(HALF_HOUR.inWholeMilliseconds)

/** How far the hours of this clock are from those of the others, in milliseconds: three quarters of an hour in Nepal, nothing in most places. */
private fun TimeZone.pastTheHour(at: Instant): Int = getOffset(at.toEpochMilliseconds()).mod(60 * 60_000)

private fun Calendar.atHour(hour: Int) {
    set(Calendar.HOUR_OF_DAY, hour)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}

private fun Instant.onCalendar(zone: TimeZone, change: GregorianCalendar.() -> Unit): Instant =
    Instant.fromEpochMilliseconds(GregorianCalendar(zone, Locale.ROOT).also { it.timeInMillis = toEpochMilliseconds() }.apply(change).timeInMillis)
