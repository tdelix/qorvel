package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.organize.PANEL_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.settings.GUIDE_GAPS_TAG
import io.github.zimbrel.qorvel.tv.settings.REMINDERS_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The reminders and the channels without a guide in the settings, with the remote alone, over the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class ListSettingsTest : ProfilesAppTest() {

    private lateinit var guide: String

    private fun programme(channel: String, from: Int, to: Int, title: String): String {
        fun at(minutes: Int) = XMLTV.format(Instant.ofEpochMilli((app.clock.now() + minutes.minutes).toEpochMilliseconds()).atOffset(ZoneOffset.UTC))
        return "<programme start=\"${at(from)}\" stop=\"${at(to)}\" channel=\"$channel\"><title>$title</title></programme>"
    }

    /** A guide that has none of the channels of the portal. */
    private fun addGuide(vararg programmes: String) = runBlocking {
        app.answer(
            "/guide.xml",
            "<tv><channel id=\"one.fr\"><display-name>Un</display-name></channel><channel id=\"two.fr\"><display-name>Deux</display-name></channel>" +
                "<channel id=\"night.fr\"><display-name>Nuit XXX</display-name></channel>${programmes.joinToString("")}</tv>",
        )
        guide = graph.guides.await().add(app.address("/guide.xml"))
        assertTrue(graph.guides.await().link(source, guide, GuideOrigin.MANUAL))
        graph.guideImporter.await().import(guide)
    }

    private fun awaitLine(vararg texts: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(texts.fold(hasTestTag(PANEL_CURSOR_TAG)) { found, text -> found.and(hasText(text, substring = true)) }).fetchSemanticsNodes().size == 1 }

    private fun awaitEntry(title: String, value: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText(title) and hasText(value)).fetchSemanticsNodes().isNotEmpty() }

    private fun assertNone(text: String) = compose.onNode(hasText(text, substring = true)).assertDoesNotExist()

    private fun openGaps(count: String) {
        openSettings("Guide et liste")
        press(Remote.RIGHT, Remote.DOWN, Remote.DOWN)
        awaitEntry("Chaînes à rapprocher du guide", count)
        press(Remote.OK)
        await("Chaînes à rapprocher du guide")
    }

    private fun openReminders(count: String) {
        openSettings("Guide et liste")
        press(Remote.RIGHT, Remote.DOWN)
        awaitEntry("Rappels", count)
        press(Remote.OK)
        compose.onNode(hasTestTag(REMINDERS_TAG)).assertExists()
    }

    private fun match(key: String) = runBlocking { graph.guideMatches.await().matches(source)[key] }

    private fun item(name: String): Channel = runBlocking { graph.channelLists().filterNotNull().first { lists -> lists.channels.values.any { it.name == name } } }.channels.entries.first { it.value.name == name }.key

    @Test
    fun aChannelIsGivenAGuideThenTheOneFoundAgain() {
        graph = app.start()
        showPortal()
        addGuide(programme("two.fr", -10, 50, "Film du soir"))
        openGaps("2")
        awaitLine("Delta", "OK : choisir")
        press(Remote.OK)
        // The channels of the guide, the adult one left out.
        awaitFocus("Deux")
        compose.onNode(hasText("Un")).assertExists()
        assertNone("Nuit")
        press(Remote.UP)
        compose.onNode(hasSetTextAction()).performTextReplacement("two")
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Un")).fetchSemanticsNodes().isEmpty() }
        press(Remote.DOWN)
        awaitFocus("Deux")
        press(Remote.OK)
        awaitNoDialog()
        await("Guide choisi pour Delta. Ses programmes arrivent une fois le guide relu.")
        assertEquals("two.fr" to GuideMatchMethod.MANUAL, match("1")?.let { it.xmltvId to it.method })

        // It left those to match, and shows after them.
        awaitLine("Epsilon")
        press(Remote.DOWN)
        awaitLine("Delta", "Guide choisi : Deux", "OK : changer")
        back()
        awaitEntry("Chaînes à rapprocher du guide", "1")
        press(Remote.OK, Remote.DOWN)
        awaitLine("Delta")
        press(Remote.OK)
        awaitFocus("Deux")
        downTo("Laisser QorveL choisir")
        press(Remote.OK)
        awaitNoDialog()
        await("Choix retiré pour Delta.")
        assertEquals(null, match("1"))
        // Back among the others, above the remote.
        awaitLine("Epsilon")
        press(Remote.UP)
        awaitLine("Delta", "OK : choisir")
        back()
        awaitEntry("Chaînes à rapprocher du guide", "2")
    }

    @Test
    fun aChildChoosesAGuideWithThePinAlone() {
        graph = app.start()
        showPortal()
        addGuide(programme("two.fr", -10, 50, "Film"))
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        openGaps("2")
        press(Remote.OK)
        awaitFocus("Deux")
        press(Remote.OK)
        awaitPin()
        assertEquals(null, match("1"))
        pin(CODE)
        await("Guide choisi pour Delta. Ses programmes arrivent une fois le guide relu.")
        assertEquals("two.fr", match("1")?.xmltvId)
        // For everyone: asked for again by the next one.
        awaitLine("Epsilon")
        press(Remote.OK)
        awaitFocus("Deux")
        press(Remote.OK)
        awaitPin()
        assertEquals(null, match("2"))
    }

    @Test
    fun anAdultChannelWithoutAGuideIsNotNamed() {
        graph = app.start()
        showPortal("Delta", "Zeta XXX")
        addGuide(programme("two.fr", -10, 50, "Film"))
        openGaps("1")
        awaitLine("Delta")
        press(Remote.DOWN)
        awaitLine("Delta")
        assertNone("Zeta")
        runBlocking { graph.showAdults(checkNotNull(graph.createPin(inUse(), Pin.of(CODE)!!).await())) }
        awaitCursor("Delta")
        openGaps("2")
        press(Remote.DOWN)
        awaitLine("Zeta XXX")
        press(Remote.OK)
        await("Nuit XXX")
    }

    @Test
    fun withoutAGuideThereIsNothingToMatch() {
        graph = app.start()
        showPortal()
        openGaps("0")
        compose.onNode(hasText("Aucune chaîne à rapprocher.")).assertExists()
        press(Remote.OK)
        awaitNoDialog()
        compose.onNode(hasTestTag(GUIDE_GAPS_TAG)).assertExists()
    }

    /** [from] in minutes; a title the guide may know. */
    private fun remind(channel: Channel, from: Int, title: String) = runBlocking {
        val start = app.clock.now() + from.minutes
        assertEquals(ReminderEnd.DONE, graph.reminders(inUse()).set(channel, ListedProgramme(start, start + 1.hours, title)).await())
    }

    private fun reminders() = runBlocking { graph.reminders(inUse()).all("fr").first() }

    /** Those no other screen shows among them: of a channel that left the list, and of one that is locked. */
    @Test
    fun allTheRemindersAreListedAndTakenOff() {
        graph = app.start()
        showPortal("Delta", "Epsilon", "Zeta XXX")
        remind(item("Delta"), 60, "Film")
        remind(item("Epsilon"), 120, "Match")
        remind(Channel(source, "3"), 180, "Interdit")
        remind(Channel(source, "gone"), 240, "Perdu")
        openReminders("4")
        awaitLine("Film", "Delta", "OK : supprimer")
        press(Remote.DOWN)
        awaitLine("Match", "Epsilon")
        press(Remote.DOWN)
        awaitLine("Chaîne absente de la liste")
        press(Remote.DOWN)
        awaitLine("Chaîne absente de la liste")
        listOf("Zeta", "Interdit", "Perdu").forEach(::assertNone)

        // Taken off, its line stays under the remote, then goes with it.
        press(Remote.OK)
        awaitLine("Chaîne absente de la liste", "Rappel supprimé", "OK : annuler")
        press(Remote.UP)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Chaîne absente de la liste")).fetchSemanticsNodes().size == 1 }
        awaitLine("Chaîne absente de la liste")
        press(Remote.UP, Remote.UP, Remote.OK)
        awaitLine("Film", "Rappel supprimé")
        compose.waitUntil(TIMEOUT_MS) { reminders().size == 2 }
        press(Remote.OK)
        awaitLine("Film", "OK : supprimer")
        compose.waitUntil(TIMEOUT_MS) { reminders().size == 3 }
        press(Remote.OK)
        awaitLine("Film", "Rappel supprimé")
        back()
        awaitEntry("Rappels", "2")
    }

    private companion object {
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss '+0000'")
    }
}
