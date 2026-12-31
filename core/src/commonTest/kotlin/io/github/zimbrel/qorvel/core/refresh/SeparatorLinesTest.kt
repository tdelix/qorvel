package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The decoration lines of a list, never channels, and the section each one without a group opens. Fictive names only. */
class SeparatorLinesTest {

    private fun line(name: String, group: String? = null, tvgId: String? = null, key: String = name) =
        ReadChannel(key = key, name = name, groupKey = group, tvgId = tvgId, stream = StreamRef.ProviderId("1"))

    @Test
    fun aLineDecoratedAtBothEndsOrWithoutLetterNorDigitIsASeparator() {
        listOf(
            "•●★-----|FR| FRANCE |FR|-----★●•",
            "♣♦♣-----|NL| NEDERLANDS |NL|--♣♦♣",
            "•●★-|FR| INFO |FR|-★●•",
            "===== SPORTS =====",
            "#### FRANCE ####",
            "----------",
            "★★★",
            "  ===== SPORTS =====  ",
            "📺📺📺 CINEMA 📺📺📺",
        ).forEach { assertTrue(SeparatorLines.isSeparator(it, tvgId = null), it) }
    }

    /** Decoration on one side, or too short, or a name made of marks a channel may have: a channel. */
    @Test
    fun aChannelIsNeverASeparator() {
        listOf("TF1 +1", "M6 ★", "Canal+ 4K", "RMC Sport 1 (FR)", "|FR| TF1 FHD", "24/7 ---", "- TF1 -", "", "  ", "🇫🇷 TF1 🇫🇷", "🇫🇷🇧🇪 TV5 🇫🇷🇧🇪", "🔥🔥 TF1 🔥🔥")
            .forEach { assertFalse(SeparatorLines.isSeparator(it, tvgId = null), it) }
        assertFalse(SeparatorLines.isSeparator("===== SPORTS =====", tvgId = "Sports.fr"), "a guide makes it a channel")
        assertTrue(SeparatorLines.isSeparator("===== SPORTS =====", tvgId = " "))
    }

    @Test
    fun theLabelOfASeparatorIsItsTextWithoutDecoration() {
        assertEquals("|FR| FRANCE |FR|", SeparatorLines.label("•●★-----|FR| FRANCE |FR|-----★●•"))
        assertEquals("|NL| NEDERLANDS |NL|", SeparatorLines.label("♣♦♣-----|NL| NEDERLANDS |NL|--♣♦♣"))
        assertEquals("SPORTS", SeparatorLines.label(" ===== SPORTS ===== "))
        assertEquals("", SeparatorLines.label("----------"))
        assertEquals("CINEMA", SeparatorLines.label("📺📺📺 CINEMA 📺📺📺"))
    }

    @Test
    fun aSeparatorWithoutGroupGivesItsSectionToTheChannelsWithoutGroupThatFollow() {
        val sections = Sections()
        assertNull(sections.place(line("•●★-----|BE| BELGIQUE |BE|-----★●•")))
        val section = sections.place(line("Alpha"))!!.groupKey!!
        // A line feed: no M3U title holds one, and the readers of the APIs trim their keys.
        assertTrue(section.startsWith(SeparatorLines.SECTION), "a key no provider gives")
        assertEquals(section, sections.place(line("Beta"))?.groupKey)
        assertEquals("News", sections.place(line("Gamma", group = "News"))?.groupKey, "its own group stays")
        assertEquals("|BE| BELGIQUE |BE|", sections.nameOf(section))

        // The next one closes it, with a group or without.
        assertNull(sections.place(line("===== MUSIC =====", group = "Music")))
        assertNull(sections.place(line("Delta"))?.groupKey, "a separator with a group opens none")
        assertNull(sections.place(line("•●★-----|BE| BELGIQUE |BE|-----★●•")))
        assertEquals(section, sections.place(line("Epsilon"))?.groupKey, "the same label, the same group")
        assertNull(sections.place(line("----------")))
        assertNull(sections.place(line("Zeta"))?.groupKey, "without a label, no section")

        assertEquals(listOf(section to "|BE| BELGIQUE |BE|"), sections.used().map { it.key to it.name })
    }

    @Test
    fun aSeparatorOpensASectionOnlyForChannelsThatComeAfterIt() {
        val sections = Sections()
        assertNull(sections.place(line("Alpha"))?.groupKey)
        assertNull(sections.place(line("===== EMPTY =====")))
        assertNull(sections.place(line("===== FULL =====")))
        assertEquals("FULL", sections.place(line("Beta"))?.groupKey?.let(sections::nameOf))
        assertEquals(listOf("FULL"), sections.used().map { it.name }, "a section without channel is no group")
    }

    @Test
    fun aSeparatorInAGroupGivesItsLabelToTheChannelsOfThatGroupUntilTheNextSeparatorOfTheSameGroup() {
        val sections = Sections()
        assertNull(sections.place(line("•●★----- ENFANCE -----★●•", group = "Fictive FHD")))
        assertNull(sections.place(line("•●★----- ENFANCE -----★●•", group = "Junior HD")))
        assertEquals("ENFANCE", sections.place(line("Alpha", group = "Fictive FHD"))?.section)
        // Interleaved: the other group opens its own, which closes nothing here.
        assertNull(sections.place(line("===== SPORT =====", group = "Junior HD")))
        val beta = sections.place(line("Beta", group = "Fictive FHD"))!!
        assertEquals("ENFANCE", beta.section)
        assertEquals("Fictive FHD", beta.groupKey, "its own group stays")
        assertEquals("SPORT", sections.place(line("Gamma", group = "Junior HD"))?.section)
        assertNull(sections.place(line("Delta", group = "Elsewhere"))?.section, "a group without separator has no section")

        // Closed by the next one of its group: by another label, or by a line without one.
        assertNull(sections.place(line("•●★-|FR| INFO |FR|-★●•", group = "Fictive FHD")))
        assertEquals("|FR| INFO |FR|", sections.place(line("Epsilon", group = "Fictive FHD"))?.section, "its label without decoration")
        assertNull(sections.place(line("----------", group = "Fictive FHD")))
        assertNull(sections.place(line("Zeta", group = "Fictive FHD"))?.section)
        assertEquals("SPORT", sections.place(line("Eta", group = "Junior HD"))?.section)
        assertEquals(emptyList(), sections.used(), "no group is made for them")
    }

    @Test
    fun aSectionWithoutGroupGivesItsLabelAsWellAsItsGroup() {
        val sections = Sections()
        assertNull(sections.place(line("•●★-----|BE| RADIOS |BE|-----★●•")))
        val alpha = sections.place(line("Alpha"))!!
        assertEquals("|BE| RADIOS |BE|", alpha.section)
        assertEquals(SeparatorLines.SECTION + "|BE| RADIOS |BE|", alpha.groupKey)
    }
}
