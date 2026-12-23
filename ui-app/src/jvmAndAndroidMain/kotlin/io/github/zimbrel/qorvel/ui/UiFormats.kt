package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.compositionLocalOf
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import kotlin.time.Instant

/**
 * Numbers, dates and times as [locale] writes them, for the composition only: the formatters are not thread-safe. Plurals are the
 * texts' own (`pluralStringResource`).
 *
 * @param times writes hours and minutes: the clock of the platform, 12 or 24 hours, decides, not the language alone.
 */
class UiFormats(private val locale: Locale = Locale.getDefault(), private val times: DateFormat = DateFormat.getTimeInstance(DateFormat.SHORT, locale)) {
    private val numbers = NumberFormat.getInstance(locale)
    private val dates = DateFormat.getDateInstance(DateFormat.MEDIUM, locale)

    fun number(value: Number): String = numbers.format(value)

    fun date(at: Instant): String = dates.format(Date(at.toEpochMilliseconds()))

    fun time(at: Instant): String = times.format(Date(at.toEpochMilliseconds()))
}

/** The formats of the language of the device, unless [UiAppTheme] is given others. */
val LocalUiFormats = compositionLocalOf { UiFormats() }
