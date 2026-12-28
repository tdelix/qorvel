package io.github.zimbrel.qorvel.tv.ui.language

import android.icu.text.PluralRules
import android.icu.util.TimeZone
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.channels_received
import io.github.zimbrel.qorvel.resources.list_replay_days
import io.github.zimbrel.qorvel.resources.channels_skipped
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getSystemResourceEnvironment
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.time.Instant

/** Dates, times, numbers and plurals of the five languages. */
@RunWith(RobolectricTestRunner::class)
class LocaleFormatsTest {

    private fun formats(language: String, is24Hour: Boolean = true) =
        LocaleFormats(Locale.forLanguageTag(language), is24Hour) { TimeZone.getTimeZone("Europe/Brussels") }

    /** The kinds of space ICU writes change with its version: they are all read as one. */
    private fun String.plainSpaces() = replace(Regex("[\\u00A0\\u202F\\u2009]"), " ")

    private fun assertEach(expected: Map<String, String>, is24Hour: Boolean = true, format: LocaleFormats.() -> String) =
        assertEquals(expected, expected.mapValues { (language, _) -> formats(language, is24Hour).format().plainSpaces() })

    @Test
    fun datesFollowTheLanguage() = assertEach(
        mapOf("en" to "Dec 3, 2026", "fr" to "3 déc. 2026", "nl" to "3 dec 2026", "de" to "3. Dez. 2026", "es" to "3 dic 2026"),
    ) { date(AT) }

    @Test
    fun aScreenChoosesTheFieldsOfItsDates() = assertEach(
        mapOf("en" to "Thu, Dec 3", "fr" to "jeu. 3 déc.", "nl" to "do 3 dec", "de" to "Do., 3. Dez.", "es" to "jue, 3 dic"),
    ) { date(AT, "MMMEd") }

    @Test
    fun timesFollowTheClockOfTheDeviceInItsTimeZone() {
        assertEach(
            mapOf("en" to "20:05", "fr" to "20:05", "nl" to "20:05", "de" to "20:05", "es" to "20:05", "en-GB" to "20:05"),
        ) { time(AT) }
        assertEach(
            mapOf("en" to "8:05 PM", "fr" to "8:05 PM", "nl" to "8:05 p.m.", "de" to "8:05 PM", "es" to "8:05 p. m.", "en-GB" to "8:05 pm"),
            is24Hour = false,
        ) { time(AT) }
    }

    @Test
    fun numbersFollowTheLanguage() {
        assertEach(
            mapOf("en" to "12,345", "fr" to "12 345", "nl" to "12.345", "de" to "12.345", "es" to "12.345"),
        ) { number(12_345) }
        assertEach(
            mapOf("en" to "1.5", "fr" to "1,5", "nl" to "1,5", "de" to "1,5", "es" to "1,5"),
        ) { number(1.5) }
    }

    @Test
    fun pluralsTakeTheFormOfTheLanguage() = runTest {
        TRANSLATED_LANGUAGES.forEach { language ->
            RuntimeEnvironment.setQualifiers("+$language")
            val rules = PluralRules.forLocale(Locale.forLanguageTag(language))
            val environment = getSystemResourceEnvironment()
            listOf(Res.plurals.list_replay_days, Res.plurals.channels_received, Res.plurals.channels_skipped).forEach { plural ->
                val forms = forms(language, plural.key)
                listOf(0, 1, 2, 5, 1_000, 1_000_000).forEach { count ->
                    val form = forms.getValue(rules.select(count.toDouble()))
                    assertEquals("$language $count", form.replace("%1\$d", "#"), getPluralString(environment, plural, count, "#"))
                }
            }
        }
        assertEquals("every language was read", 5, TRANSLATED_LANGUAGES.size)
    }

    /** The forms of the plural [name] by quantity, from the translation itself. */
    private fun forms(language: String, name: String): Map<String, String> {
        val folder = if (language == "en") "values" else "values-$language"
        val file = File(checkNotNull(System.getProperty("qorvel.composeResources")), "$folder/strings.xml")
        val plurals = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("plurals")
        val plural = (0 until plurals.length).map { plurals.item(it) as Element }.single { it.getAttribute("name") == name }
        val items = plural.getElementsByTagName("item")
        return (0 until items.length).map { items.item(it) as Element }.associate { it.getAttribute("quantity") to it.textContent }
    }

    private companion object {
        val AT = Instant.parse("2026-12-03T19:05:00Z")
    }
}
