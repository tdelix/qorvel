package io.github.zimbrel.qorvel.tv.ui.language

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.Locale

/** Which language the interface takes. */
class InterfaceLocaleTest {

    private fun locale(chosen: String?, vararg system: String) = interfaceLocale(chosen, system.map(Locale::forLanguageTag)).toLanguageTag()

    @Test
    fun theProfilesChoiceWinsOverTheSystem() {
        assertEquals("de", locale("de", "fr-BE"))
        assertEquals("en-GB", locale("en-GB", "fr-BE"))
    }

    @Test
    fun withoutAChoiceTheSystemsFirstTranslatedLanguageKeepsItsRegion() {
        assertEquals("fr-BE", locale(null, "fr-BE", "de-DE"))
        assertEquals("nl-BE", locale(null, "it-IT", "nl-BE", "fr-FR"))
    }

    @Test
    fun withoutAnyTranslatedLanguageTheInterfaceIsInEnglish() {
        assertEquals("en", locale(null, "it-IT", "ar"))
        assertEquals("en", locale(null))
    }

    @Test
    fun aChoiceThisVersionDoesNotTranslateCountsAsNone() {
        assertEquals("es-ES", locale("it", "es-ES"))
        assertEquals("es-ES", locale("not a tag", "es-ES"))
        assertEquals("es-ES", locale("", "es-ES"))
    }

    @Test
    fun theTranslatedLanguagesAreThoseOfTheResources() {
        val folders = File(checkNotNull(System.getProperty("qorvel.composeResources"))).list().orEmpty().filter { it.startsWith("values") }
        assertEquals(folders.map { if (it == "values") "en" else it.removePrefix("values-") }.toSet(), TRANSLATED_LANGUAGES)
    }
}
