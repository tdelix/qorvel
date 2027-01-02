package io.github.zimbrel.qorvel.tv.settings

import io.github.zimbrel.qorvel.ui.settings.Setting
import io.github.zimbrel.qorvel.ui.settings.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Test

/** The blocks of the panel are only titles among the settings: none is lost, doubled or moved by them. */
class SettingsBlockTest {

    @Test
    fun eachSectionKeepsItsSettingsInTheirOrder() = SettingsSection.entries.forEach { section ->
        assertEquals(section.name, section.settings, blocksOf(section.settings).flatMap { it.second })
    }

    @Test
    fun aBlockIsOfOneSectionAndShowsOnce() {
        val blocks = SettingsSection.entries.flatMap { section -> blocksOf(section.settings).map { it.first } }
        assertEquals(blocks.distinct(), blocks)
        assertEquals(SettingsBlock.entries.toSet(), blocks.toSet())
    }

    /** But that of the original buttons, which goes with the line before it. */
    @Test
    fun everySettingHasItsBlock() {
        assertEquals(setOf(Setting.RESET_BUTTONS), Setting.entries.toSet() - SettingsBlock.entries.flatMap { it.settings }.toSet())
        assertEquals(Setting.entries.size - 1, SettingsBlock.entries.sumOf { it.settings.size })
    }

    @Test
    fun theOriginalButtonsStayWithTheRemoteWhereThereIsNoFile() {
        val shown = SettingsSection.BUTTONS.settings - Setting.EXPORT_BUTTONS - Setting.IMPORT_BUTTONS
        assertEquals(listOf(SettingsBlock.REMOTE to shown), blocksOf(shown))
    }

    @Test
    fun aBlockWithoutAnythingToShowIsNotThere() {
        assertEquals(listOf(SettingsBlock.PROFILES, SettingsBlock.SOURCES), blocksOf(listOf(Setting.PROFILES, Setting.SOURCES)).map { it.first })
    }
}
