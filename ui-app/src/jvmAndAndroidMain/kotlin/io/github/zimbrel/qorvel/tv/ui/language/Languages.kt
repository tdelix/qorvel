package io.github.zimbrel.qorvel.tv.ui.language

import io.github.zimbrel.qorvel.core.settings.ProfileLanguages
import java.util.Locale

/** The languages :resources has texts in. */
val TRANSLATED_LANGUAGES = setOf("en", "fr", "nl", "de", "es")

/** Those to choose from, as they are kept: the dates of English are those of Europe. */
val OFFERED_LANGUAGES = ProfileLanguages.INTERFACE

/** The name of the language [tag] in that language, as its reader looks for it. */
fun languageName(tag: String): String {
    val locale = Locale.forLanguageTag(tag)
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

/**
 * The locale of the texts and of their formats alike: the [chosen] BCP 47 tag, else the first language of the
 * [system] that is translated, else English. A choice this version does not translate counts as none.
 */
fun interfaceLocale(chosen: String?, system: List<Locale>): Locale =
    (listOfNotNull(chosen?.let(Locale::forLanguageTag)) + system).firstOrNull { it.language in TRANSLATED_LANGUAGES } ?: Locale.ENGLISH

/** [tag] as it is offered, whatever its region; null when the app has no texts in it, as it then follows the device. */
fun offeredLanguage(tag: String?): String? = tag?.let { its -> OFFERED_LANGUAGES.firstOrNull { it.substringBefore('-') == its.substringBefore('-') } }
