package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.settings.SAME_CHANNELS_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The channels two sources have in common, answered in the settings and in the menu of the list, with the keys of the remote. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class SameChannelsSettingTest : ProfilesAppTest() {

    private lateinit var other: String

    /** Delta and Epsilon of the portal, which a second source has too. */
    private fun showTwoSources() {
        graph = app.start()
        showPortal()
        app.answer("/list.m3u", listOf("Delta", "Epsilon").joinToString("", "#EXTM3U\n") { "#EXTINF:-1,$it\nhttp://two.invalid/$it\n" })
        runBlocking {
            val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
            other = graph.sources.await().add("Seconde", entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
        }
        compose.waitUntil(TIMEOUT_MS) { shown().any { it.sourceId == other } }
        compose.waitForIdle()
    }

    private fun shown() = runBlocking { graph.channelLists().filterNotNull().first() }.channels.keys

    private fun accepted(): List<List<Channel>> = runBlocking { graph.variants().first() }.map { it.channels }

    private fun openSame(count: String) {
        openSettings("Rangement")
        press(Remote.RIGHT)
        downTo("Chaînes en double")
        compose.waitUntilExactlyOneExists(hasText("Chaînes en double") and hasText(count), TIMEOUT_MS)
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(SAME_CHANNELS_TAG), TIMEOUT_MS)
    }

    /** The question starts on what changes nothing. */
    private fun climbTo(answer: String) {
        awaitFocus("Annuler")
        repeat(2) { if (compose.onAllNodes(hasText(answer) and isFocused()).fetchSemanticsNodes().isEmpty()) press(Remote.UP) }
        awaitFocus(answer)
    }

    @Test
    fun oneIsAcceptedAnotherRefusedThenTheFirstSeparated() {
        showTwoSources()
        openSame("2 à voir")
        compose.onNode(hasText("Delta (Portal)", substring = true) and hasText("Delta (Seconde)", substring = true)).assertIsDisplayed()
        assertTrue("nothing by itself", accepted().isEmpty())

        press(Remote.OK)
        climbTo("Oui, la même chaîne")
        press(Remote.OK)
        await("Delta : une source prend maintenant la suite de l’autre.")
        assertEquals(setOf(source, other), accepted().single().map { it.sourceId }.toSet())
        await("Liées")
        assertEquals("the list keeps both", 4, shown().size)

        press(Remote.OK)
        climbTo("Non, rien à voir")
        press(Remote.OK)
        await("Epsilon n’est plus proposée en double.")
        assertEquals(1, accepted().size)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("À confirmer")).fetchSemanticsNodes().isEmpty() }

        press(Remote.OK)
        climbTo("Séparer")
        press(Remote.OK)
        await("Aucune chaîne en double.")
        assertTrue(accepted().isEmpty())
    }

    /** What it was decided over never stayed the same: it is told, and may be asked again. */
    @Test
    fun anAnswerThatCannotBeWrittenIsTold() {
        showTwoSources()
        openSame("2 à voir")
        press(Remote.OK)
        climbTo("Oui, la même chaîne")
        app.beforeQuery = { if (Throwable().stackTrace.any { call -> "gestureOver" in call.className || "gestureOver" in call.methodName }) error("moved") }
        press(Remote.OK)
        await("La modification n’a pas pu être enregistrée.")
        app.beforeQuery = {}
        assertTrue(accepted().isEmpty())

        press(Remote.OK)
        climbTo("Oui, la même chaîne")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { accepted().size == 1 }
    }

    /** It changes what plays for everyone. */
    @Test
    fun aChildAnswersWithThePinAlone() {
        showTwoSources()
        runBlocking { assertTrue(graph.useProfile(child()).await()) }
        awaitCursor("Delta")
        openSame("2 à voir")
        press(Remote.OK)
        climbTo("Oui, la même chaîne")
        press(Remote.OK)
        awaitPin()
        assertTrue(accepted().isEmpty())
        pin(CODE)
        awaitNoDialog()
        compose.waitUntil(TIMEOUT_MS) { accepted().size == 1 }
    }

    /** What the menu offers only where there is something to say of the channel. */
    @Test
    fun theMenuOfALineSaysWhereElseItIs() {
        showTwoSources()
        val entry = hasText("Aussi chez Seconde…")
        fun openOnIt() {
            holdOk()
            compose.waitUntilAtLeastOneExists(entry, TIMEOUT_MS)
            repeat(15) { if (compose.onAllNodes(hasTestTag(MENU_CURSOR_TAG) and entry).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
            press(Remote.OK)
        }
        openOnIt()
        climbTo("Oui, la même chaîne")
        press(Remote.OK)
        await("Delta : une source prend maintenant la suite de l’autre.")
        assertEquals(1, accepted().size)

        openOnIt()
        await("Séparer ces chaînes ?")
        climbTo("Séparer")
        press(Remote.OK)
        await("Delta : les sources sont séparées.")
        assertTrue(accepted().isEmpty())

        holdOk()
        compose.waitUntilAtLeastOneExists(hasText("Masquer…"), TIMEOUT_MS)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(entry).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun oneSourceAloneHasNothingOfIt() {
        graph = app.start()
        showPortal("Delta", "Delta")
        holdOk()
        compose.waitUntilAtLeastOneExists(hasText("Masquer…"), TIMEOUT_MS)
        compose.onNode(hasText("Aussi chez", substring = true)).assertDoesNotExist()
        back()
        openSettings("Rangement")
        press(Remote.RIGHT)
        await("Changements de nom")
        compose.onNode(hasText("Chaînes en double")).assertDoesNotExist()
    }
}
