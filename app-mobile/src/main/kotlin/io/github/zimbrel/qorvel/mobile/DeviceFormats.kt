package io.github.zimbrel.qorvel.mobile

import android.icu.text.DateTimePatternGenerator
import android.text.format.DateFormat.is24HourFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.UiFormats
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow

/**
 * Gives [content] the formats of the language, with the hours on the clock of Android, as on the TV. `java.text` alone would not do: Android
 * 7 has it write 12 hours as long as the viewer chose neither clock, whatever the language. Read again each time the app comes in front:
 * both are chosen in the settings of the device.
 */
@Composable
fun DeviceFormats(inFront: StateFlow<Boolean>, content: @Composable () -> Unit) {
    val front by inFront.collectAsState()
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = remember(front, locale) { is24HourFormat(context) }
    CompositionLocalProvider(LocalUiFormats provides remember(locale, is24Hour) { deviceFormats(locale, is24Hour) }, content = content)
}

private fun deviceFormats(locale: Locale, is24Hour: Boolean) =
    UiFormats(locale, SimpleDateFormat(DateTimePatternGenerator.getInstance(locale).getBestPattern(if (is24Hour) "Hm" else "hm"), locale))
