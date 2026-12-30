package io.github.zimbrel.qorvel.tv.ui.language

import android.icu.text.DateFormat
import android.icu.text.NumberFormat
import android.icu.util.TimeZone
import android.text.format.DateFormat.is24HourFormat
import androidx.compose.runtime.compositionLocalWithComputedDefaultOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Date
import java.util.Locale
import kotlin.time.Instant

/**
 * Numbers, dates and times as [locale] writes them. The ICU formatters are kept, being slow to build, and are
 * not thread-safe: for the composition only. Plurals are the texts' own (`pluralStringResource`).
 *
 * @param is24Hour whether times count 24 hours: the clock of Android, not the language, decides.
 * @param timeZone asked at each use: the device may change it while the app runs.
 */
class LocaleFormats(private val locale: Locale, is24Hour: Boolean, private val timeZone: () -> TimeZone = TimeZone::getDefault) {
    private val numbers = NumberFormat.getInstance(locale)
    private val percents = NumberFormat.getPercentInstance(locale)
    private val times = DateFormat.getInstanceForSkeleton(if (is24Hour) DateFormat.HOUR24_MINUTE else HOUR12_MINUTE, locale)
    private val dates = mutableMapOf<String, DateFormat>()

    fun number(value: Number): String = numbers.format(value)

    fun percent(value: Int): String = percents.format(value / 100.0)

    /** The fields of [skeleton], an ICU one such as `MMMEd`, in the order and with the marks of the language. */
    fun date(at: Instant, skeleton: String = DateFormat.YEAR_ABBR_MONTH_DAY): String =
        dates.getOrPut(skeleton) { DateFormat.getInstanceForSkeleton(skeleton, locale) }.write(at)

    /** Hours and minutes, on the clock of the device, with the marks of the language. */
    fun time(at: Instant): String = times.write(at)

    /** A time as long as any gets, for each mark it may have: what to measure for [time] to fit. */
    fun longestTimes(): List<String> = List(24) { time(Instant.fromEpochSeconds(it * 3_600L)) }
        .groupBy { time -> time.filterNot(Char::isDigit) }.values.map { times -> times.maxBy(String::length) }

    private fun DateFormat.write(at: Instant): String {
        timeZone = this@LocaleFormats.timeZone()
        return format(Date(at.toEpochMilliseconds()))
    }
}

/** ICU names no constant for it: its HOUR_MINUTE takes the clock of the locale. */
private const val HOUR12_MINUTE = "hm"

/** The formats of the interface language, given by [InterfaceLanguage]; those of the configuration without it. */
val LocalFormats = compositionLocalWithComputedDefaultOf {
    LocaleFormats(LocalConfiguration.currentValue.locales[0], is24HourFormat(LocalContext.currentValue))
}
