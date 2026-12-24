package io.github.zimbrel.qorvel.tv.ui.language

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.text.format.DateFormat.is24HourFormat
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.zimbrel.qorvel.core.settings.ProfileLanguages
import java.util.Locale

/** The languages :resources has texts in. */
internal val TRANSLATED_LANGUAGES = setOf("en", "fr", "nl", "de", "es")

/** Those to choose from, as they are kept. */
internal val OFFERED_LANGUAGES = ProfileLanguages.INTERFACE

/** The name of the language [tag] in that language, as its reader looks for it. */
internal fun languageName(tag: String): String {
    val locale = Locale.forLanguageTag(tag)
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

/**
 * The locale of the texts and of their formats alike: the [chosen] BCP 47 tag, else the first language of the
 * [system] that is translated, else English. A choice this version does not translate counts as none.
 */
internal fun interfaceLocale(chosen: String?, system: List<Locale>): Locale =
    (listOfNotNull(chosen?.let(Locale::forLanguageTag)) + system).firstOrNull { it.language in TRANSLATED_LANGUAGES } ?: Locale.ENGLISH

/**
 * Shows [content] in the language [tag], null for the system's. A new language redraws the texts in place:
 * the activity, the focus and whatever [content] remembers stay.
 */
// The process default is read only to be set: what is shown takes its locale from [LocalConfiguration].
@SuppressLint("NonObservableLocale")
@Composable
fun InterfaceLanguage(tag: String?, content: @Composable () -> Unit) {
    // The activity's, which the app never changes: the process default below no longer tells the system's language.
    val system = LocalConfiguration.current
    val locale = remember(system, tag) { interfaceLocale(tag, List(system.locales.size()) { system.locales[it] }) }
    // Compose Resources reads its language from the process default, so it is set before [content] is composed, not
    // in an effect. Android resets it at each configuration change, even one the activity absorbs: `system`, read
    // above, brings this composable back here then.
    if (Locale.getDefault() != locale) Locale.setDefault(locale)
    // Its texts are read again when the configuration changes.
    val localized = remember(system, locale) { Configuration(system).apply { setLocale(locale) } }
    val is24Hour = deviceClockIs24Hour(system)
    CompositionLocalProvider(
        LocalConfiguration provides localized,
        LocalLayoutDirection provides if (localized.layoutDirection == View.LAYOUT_DIRECTION_RTL) LayoutDirection.Rtl else LayoutDirection.Ltr,
        LocalFormats provides remember(locale, is24Hour) { LocaleFormats(locale, is24Hour) },
        content = content,
    )
}

/** The "24-hour format" of Android, read again each time the app comes back in front: its settings cover the app. */
@Composable
private fun deviceClockIs24Hour(system: Configuration): Boolean {
    val context = LocalContext.current
    // Without a choice of the user, it follows the language of the device.
    var is24Hour by remember(system) { mutableStateOf(is24HourFormat(context)) }
    LifecycleResumeEffect(context, system) {
        is24Hour = is24HourFormat(context)
        onPauseOrDispose {}
    }
    return is24Hour
}
