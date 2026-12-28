package io.github.zimbrel.qorvel.core.catchup

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import kotlin.time.Instant

private const val GMT = "GMT"

internal actual fun wallTimeAt(instant: Instant, zone: String): WallTime? {
    val timeZone = TimeZone.getTimeZone(zone)
    // What getTimeZone gives for a name it does not know.
    if (timeZone.id == GMT && zone != GMT) return null
    return GregorianCalendar(timeZone, Locale.ROOT).run {
        timeInMillis = instant.toEpochMilliseconds()
        WallTime(
            year = get(Calendar.YEAR),
            month = get(Calendar.MONTH) + 1,
            day = get(Calendar.DAY_OF_MONTH),
            hour = get(Calendar.HOUR_OF_DAY),
            minute = get(Calendar.MINUTE),
            second = get(Calendar.SECOND),
        )
    }
}

internal actual fun deviceTimeZone(): String = TimeZone.getDefault().id
