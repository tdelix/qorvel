package io.github.zimbrel.qorvel.ui.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How the settings are arranged on every device. */
class SettingsSectionsTest {

    @Test
    fun noSectionHoldsMoreThanSixSettings() = SettingsSection.entries.forEach { assertTrue(it.settings.size in 1..6, "$it: ${it.settings.size}") }

    @Test
    fun everySettingIsInOneSectionAndOnlyOnce() {
        assertEquals(Setting.entries.toList(), SettingsSection.entries.flatMap { it.settings }.sorted())
        Setting.entries.forEach { assertTrue(it in SettingsSection.of(it).settings) }
    }

    @Test
    fun noTwoOfThemHaveTheSameName() {
        assertEquals(Setting.entries.size, Setting.entries.map { it.title }.toSet().size)
        assertEquals(SettingsSection.entries.size, SettingsSection.entries.map { it.title }.toSet().size)
    }

    /** The order the user chose. */
    @Test
    fun theSectionsAndTheirSettingsAreInTheOrderChosen() {
        assertEquals(
            listOf("PLAYBACK", "ORGANISE", "CHANNELS", "APPEARANCE", "BUTTONS", "PEOPLE", "APPLICATION"),
            SettingsSection.entries.map { it.name },
        )
        assertEquals(
            listOf(Setting.HIDDEN_ITEMS, Setting.GROUPS, Setting.NO_GUIDE, Setting.RENAMES, Setting.SAME_CHANNELS, Setting.CLEAR_RECENT),
            SettingsSection.ORGANISE.settings,
        )
    }
}
