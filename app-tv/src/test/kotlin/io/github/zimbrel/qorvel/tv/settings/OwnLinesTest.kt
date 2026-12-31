package io.github.zimbrel.qorvel.tv.settings

import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.settings.takes
import io.github.zimbrel.qorvel.tv.ui.language.OFFERED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lines of the settings that the devices share. */
class OwnLinesTest {

    /** A setting that a device may keep for itself, added later, is to be given a line, or this fails. */
    @Test
    fun everySettingThatMayBeKeptHasOneLine() {
        assertEquals(SettingRegistry.ALL.settings.filter { it.isDetachable }.map { it.key }.sorted(), OWN_LINES.values.flatten().sorted())
    }

    @Test
    fun aLineIsOfTheDeviceAsSoonAsOneOfItsSettingsIs() {
        val own = ownLines(mapOf("background" to true, "accent" to false, "ranking" to false)).filter { it.isOwn }
        assertEquals(listOf(setOf("accent", "background")), own.map { it.keys })
    }

    /** A colour or a language offered later is to be taken when it comes from elsewhere too. */
    @Test
    fun whatTheSettingsOfferIsTakenFromElsewhere() {
        fun takes(key: String, text: String) = checkNotNull(SettingRegistry.ALL.find(key)).takes(OverlayValue.Text(text))
        ACCENTS.mapNotNull { ChosenColors(it).accentCode }.forEach { assertTrue(it, takes("accent", it)) }
        CadranBackground.entries.forEach { assertTrue(it.code, takes("background", it.code)) }
        OFFERED_LANGUAGES.forEach { assertTrue(it, takes("ui_language", it) && takes("audio_languages", it)) }
        assertFalse(takes("background", "sepia"))
    }
}
