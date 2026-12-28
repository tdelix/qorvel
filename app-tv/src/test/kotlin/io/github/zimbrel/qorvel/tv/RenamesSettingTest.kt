package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.settings.RENAMES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The channels a provider renamed, in the settings: from a portal, with the keys of the remote. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class RenamesSettingTest : ProfilesAppTest() {

    private fun of(id: Int) = Channel(source, "$id")

    /** Two favourites of the first profile and one for adults, then the list in which all three have another name and another key. */
    private fun showRenamed() {
        graph = app.start()
        showPortal("Delta", "Epsilon", "Zeta XXX", "Stays")
        runBlocking {
            val lists = graph.effectiveLists.await()
            for (id in 1..3) of(inUse()).addFavourite(checkNotNull(lists.delivered(of(id))))
            val rows = listOf(11 to "Delta HD", 12 to "Epsilon HD", 13 to "Zeta XXX HD", 4 to "Stays").map { (id, name) ->
                """{"id":"$id","name":"$name","cmd":"ffmpeg http://localhost/ch/${id}_","tv_genre_id":"10"}"""
            }
            app.answer("/portal.php#get_ordered_list", """{"js":{"total_items":"${rows.size}","max_page_items":14,"data":$rows}}""")
            graph.importer.await().import(source)
        }
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.channelLists().filterNotNull().first() }.channels.values.any { "Delta HD" in listOf(it.name, it.deliveredName) } }
    }

    private fun openRenames(count: String) {
        openSettings("Rangement")
        press(Remote.RIGHT)
        downTo("Changements de nom")
        compose.waitUntilExactlyOneExists(hasText("Changements de nom") and hasText(count), TIMEOUT_MS)
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(RENAMES_TAG), TIMEOUT_MS)
    }

    private fun favourites() = runBlocking { of(inUse()).favourites() }

    @Test
    fun oneIsTakenAndAnotherRefused() {
        showRenamed()
        val before = favourites()
        openRenames("2 à voir")
        await("Delta")
        compose.onNode(hasText("Devenu Delta HD ?", substring = true)).assertIsDisplayed()
        // What is for adults is not named.
        compose.onNode(hasText("Zeta", substring = true)).assertDoesNotExist()
        assertEquals("nothing by itself", before, favourites())

        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.UP, Remote.UP)
        awaitFocus("Oui, garder ce qu’il y avait")
        press(Remote.OK)
        await("Delta HD garde ce qu’avait Delta.")
        assertEquals(setOf(of(11), of(2), of(3)), favourites())
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Devenu Delta HD ?", substring = true)).fetchSemanticsNodes().isEmpty() }

        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.UP, Remote.UP)
        awaitFocus("Oui, garder ce qu’il y avait")
        press(Remote.DOWN)
        awaitFocus("Non, rien à voir")
        press(Remote.OK)
        await("Aucun changement de nom à confirmer.")
        assertEquals(setOf(of(11), of(2), of(3)), favourites())
    }

    /** The question comes once OK is let go: its release would answer it. It starts on the answer that changes nothing. */
    @Test
    fun okHeldOnOneOnlyAsks() {
        showRenamed()
        val before = favourites()
        openRenames("2 à voir")
        await("Delta")
        val line = compose.onAllNodes(isFocused()).onLast()
        line.performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(1_000)
        }
        compose.waitForIdle()
        awaitNoDialog()
        line.performKeyInput { keyUp(Key.DirectionCenter) }
        awaitFocus("Annuler")
        assertEquals(before, favourites())
        press(Remote.OK)
        awaitNoDialog()
        assertEquals(before, favourites())
        compose.onNode(hasText("Devenu Delta HD ?", substring = true)).assertIsDisplayed()
    }

    /** It changes the lists of everyone. */
    @Test
    fun aChildAnswersWithThePinAlone() {
        showRenamed()
        val main = inUse()
        runBlocking { assertTrue(graph.useProfile(child()).await()) }
        // Shown without its quality mark.
        awaitCursor("Delta")
        openRenames("2 à voir")
        compose.onNode(hasText("Zeta", substring = true)).assertDoesNotExist()
        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.UP, Remote.UP)
        awaitFocus("Oui, garder ce qu’il y avait")
        press(Remote.OK)
        awaitPin()
        assertEquals(setOf(of(1), of(2), of(3)), runBlocking { of(main).favourites() })
        pin(CODE)
        awaitNoDialog()
        await("Delta HD garde ce qu’avait Delta.")
        assertEquals(setOf(of(11), of(2), of(3)), runBlocking { of(main).favourites() })
    }
}
