package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.zimbrel.qorvel.tv.ui.language.interfaceLocale
import java.util.Locale

/** The language of the screens, as [ViewerLanguage] gives it. Static: all that is under it is composed again with another one. */
val LocalViewerLocale = staticCompositionLocalOf<Locale> { Locale.getDefault() }

/**
 * Shows [content] in the language [tag] a profile chose, or in the first one of the [device] they are translated in without one: see [interfaceLocale]. The texts are looked for in the language of
 * the process, so it is set before any of them is composed; what waits in the [content] goes on, its state as it was. [turns] is a state that
 * changes each time the system may have given the process its own language back: it is looked at again then.
 */
@Composable
fun ViewerLanguage(tag: String?, device: List<Locale>, turns: () -> Int = { 0 }, content: @Composable (Locale) -> Unit) {
    val locale = remember(tag, device) { interfaceLocale(tag, device) }
    turns()
    // What was composed since the system took it back is in that one: it is composed again.
    val set = remember { arrayOf(Any()) }
    if (Locale.getDefault() != locale) {
        Locale.setDefault(locale)
        set[0] = Any()
    }
    CompositionLocalProvider(LocalViewerLocale provides locale, LocalSet provides set[0]) { content(locale) }
}

/** Another one each time the language of the process was set. */
private val LocalSet = staticCompositionLocalOf<Any?> { null }
