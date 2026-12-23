package io.github.zimbrel.qorvel.core.sources.xmltv

/**
 * Dates of a guide (`xmltv.dtd`): `YYYYMMDDhhmm`, optionally followed by seconds, then an optional
 * zone. Without a zone the time is UTC, as `xmltv.dtd` states; a guide written in local time without
 * a zone is set right by the guide's offset, at display only.
 */
object XmltvTime {

    /**
     * [value] in UTC milliseconds, or null when it cannot be read: a date outside the calendar, or a
     * zone other than `±HHMM`, `±HH:MM`, `±HH`, `Z`, `UTC`, `GMT` (a named zone such as `CET` is
     * refused rather than guessed).
     */
    fun parseUtcMillis(value: String): Long? {
        val text = value.trim()
        val digits = text.takeWhile { it in '0'..'9' }
        if (digits.length != DATE_AND_MINUTES && digits.length != DATE_AND_SECONDS) return null
        val offsetMinutes = parseZone(text.substring(digits.length).trim()) ?: return null
        val year = digits.number(0, 4)
        val month = digits.number(4, 6)
        val day = digits.number(6, 8)
        val hour = digits.number(8, 10)
        val minute = digits.number(10, 12)
        val second = if (digits.length == DATE_AND_SECONDS) digits.number(12, 14) else 0
        if (month !in 1..12 || day !in 1..daysInMonth(year, month)) return null
        if (hour > 23 || minute > 59 || second > 59) return null
        val minutes = daysFromEpoch(year, month, day) * MINUTES_PER_DAY + hour * 60L + minute - offsetMinutes
        return (minutes * 60 + second) * 1000
    }

    // Offset in minutes east of UTC, or null when the zone is not one of the accepted forms.
    private fun parseZone(zone: String): Int? {
        if (zone.isEmpty() || zone == "Z" || zone == "UTC" || zone == "GMT") return 0
        val sign = when (zone[0]) {
            '+' -> 1
            '-' -> -1
            else -> return null
        }
        val digits = zone.substring(1).replace(":", "")
        if (digits.length != 2 && digits.length != 4 || digits.any { it !in '0'..'9' }) return null
        val hours = digits.number(0, 2)
        val minutes = if (digits.length == 4) digits.number(2, 4) else 0
        if (hours > MAX_OFFSET_HOURS || minutes > 59) return null
        return sign * (hours * 60 + minutes)
    }

    private fun String.number(from: Int, to: Int) = substring(from, to).toInt()

    private fun isLeap(year: Int) = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)

    private fun daysInMonth(year: Int, month: Int) = when (month) {
        2 -> if (isLeap(year)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    // Days from 1970-01-01 in the proleptic Gregorian calendar (H. Hinnant's days_from_civil).
    private fun daysFromEpoch(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yearOfEra = y - era * 400
        val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return era * 146_097L + dayOfEra - 719_468
    }

    private const val DATE_AND_MINUTES = 12
    private const val DATE_AND_SECONDS = 14
    private const val MINUTES_PER_DAY = 24 * 60L

    // Zones span UTC-12 to UTC+14.
    private const val MAX_OFFSET_HOURS = 14
}
