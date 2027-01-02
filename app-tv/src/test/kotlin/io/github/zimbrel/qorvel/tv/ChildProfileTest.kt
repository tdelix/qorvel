package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.organize.PANEL_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A child's profile with the remote alone, over the whole app: what its PIN locks. */
@OptIn(ExperimentalTestApi::class)
class ChildProfileTest : ProfilesAppTest() {

    private fun shown(child: String) {
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
    }

    private fun hidden(child: String): Set<ListItem> = runBlocking { of(child).hidden() }

    @Test
    fun aChildsProfileIsMadeWithItsPinAlone() {
        graph = app.start()
        showPortal()
        openProfiles("Profil principal")
        press(Remote.DOWN, Remote.DOWN)
        awaitFocus("Ajouter un profil enfant")
        press(Remote.OK)
        type("Léa")
        pin("12")
        pin("12", field = 1)
        await("Le code compte de 4 à 8 chiffres.")
        pin(CODE)
        pin("4712", field = 1)
        await("Les deux codes sont différents.")
        assertEquals(1, runBlocking { graph.profiles().first { it.isNotEmpty() } }.size)
        pin(CODE, field = 1)
        await("Profil enfant")

        val made = runBlocking { graph.profiles().first { it.size == 2 } }.last()
        assertEquals("Léa" to true, made.name to made.isChild)
        assertTrue(runBlocking { graph.pin(made.id).attempt(Pin.of(CODE)!!) } is PinAttempt.Right)
    }

    /** What a parent said on another device, as a version that knows nothing of it keeps it: no list is made again. */
    private fun refused(child: String) = runBlocking {
        graph.database.await().overlayFieldQueries.replace("child_sources/$child", "allowed/$source", null, 0, 1, 0, "parent", null, null)
    }

    private fun listOf(child: String) = runBlocking { graph.database.await().effectiveListQueries.selectLists(child).executeAsList().single().list_id }

    @Test
    fun aRefusalKeptByAFormerVersionTakesTheListOfTheChildAwayBeforeAnyScreenReadsIt() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        val child = child()
        shown(child)
        val former = listOf(child)
        assertNotNull(former)
        refused(child)
        close()
        graph = app.start(key)
        assertNotEquals(former, listOf(child))
        show()
    }

    /** The settings may stay on the screen as another profile comes in use. */
    @Test
    fun theChannelsWithoutAGuideAreThoseOfTheProfileInUse() {
        graph = app.start()
        showPortal()
        val child = child()
        refused(child)
        runBlocking {
            withTimeout(TIMEOUT_MS) {
                val guide = graph.guides.await().add("http://localhost/guide.xml")
                graph.guides.await().link(source, guide, GuideOrigin.MANUAL)
                graph.database.await().epgChannelQueries.insert(guide, "other", "Other")
                val told = MutableStateFlow<GuideGaps?>(null)
                val following = launch { graph.guideGaps().collect { told.value = it } }
                told.first { it?.unmatched?.size == 2 }
                assertTrue(graph.useProfile(child).await())
                told.first { it?.unmatched?.isEmpty() == true }
                following.cancel()
            }
        }
    }

    @Test
    fun aChildsProfileIsLeftWithItsPinAlone() {
        graph = app.start()
        showPortal()
        val main = inUse()
        val child = child()
        use("Léa")
        awaitCursor("Delta")

        openProfiles("Léa")
        press(Remote.UP, Remote.OK)
        awaitPin()
        listOf("47", "0000").forEach {
            pin(it)
            await("Ce n’est pas le bon code.")
        }
        assertEquals(child, inUse())
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        // Nor is what it opened left open with the app.
        press(Remote.DOWN)
        awaitFocus("Léa")
        press(Remote.RIGHT, Remote.OK)
        awaitFocus("Renommer")
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        await("Nom du profil")
        leaveAndComeBack()
        compose.onNode(hasText("Nom du profil")).assertDoesNotExist()
        press(Remote.LEFT)
        awaitFocus("Léa")
        // Every other way out of it asks too.
        press(Remote.UP)
        awaitFocus("Profil principal")
        press(Remote.DOWN, Remote.DOWN)
        awaitFocus("Ajouter un profil")
        press(Remote.OK)
        awaitPin()
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        runBlocking {
            assertFalse(graph.useProfile(main).await())
            assertFalse(graph.createProfile("Other").await().isMade)
            assertFalse(graph.renameProfile(child, "Other").await())
        }

        press(Remote.UP, Remote.UP)
        awaitFocus("Profil principal")
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { inUse() == main }
        awaitNoDialog()
        awaitCursor("Delta")
    }

    /** Leaving the app shows nothing the profile hides: no PIN for it, and the sources stay behind theirs. */
    @Test
    fun aChildsProfileLeavesTheAppWithoutItsPin() {
        graph = app.start()
        showPortal()
        shown(child())
        repeat(3) { back() }
        compose.waitUntilExactlyOneExists(hasTestTag(QUIT_DIALOG_TAG), TIMEOUT_MS)
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        compose.onNode(hasText("Ajouter une source")).assertDoesNotExist()
    }

    /** Held, Back asks to leave the app the same: no PIN for it. */
    @Test
    fun aLongBackLeavesTheAppFromAChildsProfileWithoutItsPin() {
        graph = app.start()
        showPortal()
        shown(child())
        holdBack()
        compose.waitUntilExactlyOneExists(hasTestTag(QUIT_DIALOG_TAG), TIMEOUT_MS)
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
    }

    /** The settings are as near for a child, without a PIN; what is for the whole device still asks for it. */
    @Test
    fun theSettingsOpenFromAChildsProfileWithoutItsPinAndTheSourcesAskForIt() {
        graph = app.start()
        showPortal()
        shown(child())
        toTheSettings()
        press(Remote.OK)
        awaitFocus("Lecture")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        toSection("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
        awaitPin()
    }

    /** The form comes by itself when a source can no longer be read. */
    @Test
    fun theFormThatComesByItselfAsksForThePinToo() {
        graph = app.start()
        showPortal()
        shown(child())
        compose.runOnIdle { graph.sourceFlow.edit() }
        awaitPin()
        compose.onNode(hasText("Ajouter une source")).assertDoesNotExist()
        pin(CODE)
        await("Ajouter une source")
    }

    @Test
    fun whatAChildsProfileHidesIsShownAgainWithItsPinAlone() {
        graph = app.start()
        showPortal()
        val child = child()
        shown(child)
        val (delta, epsilon) = listOf("1", "2").map { Channel(source, it) }
        choose("Masquer Delta")
        await("Chaîne masquée : Delta")
        assertEquals(setOf<ListItem>(delta), hidden(child))

        // Taken back, it would show again.
        back()
        awaitPin()
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        awaitNoDialog()
        assertEquals(setOf<ListItem>(delta), hidden(child))
        back()
        awaitPin()
        pin(CODE)
        await("Annulé")
        awaitCursor("Delta")
        assertEquals(emptySet<ListItem>(), hidden(child))

        choose("Masquer Delta")
        awaitCursor("Epsilon")
        choose("Masquer Epsilon")
        await("Tout est masqué · OK long : éléments masqués · Gauche : menu principal")
        holdOk()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PANEL_CURSOR_TAG)).fetchSemanticsNodes().isNotEmpty() }
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { hidden(child).size == 1 }
        // Once is enough for what is in there.
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { hidden(child).isEmpty() }
        assertNull(setOf(delta, epsilon).firstOrNull { it in hidden(child) })
        back()
        listOf("Epsilon", "Delta").forEach(::await)
        press(Remote.UP)
        awaitCursor("Delta")

        choose("Masquer Delta")
        await("Chaîne masquée : Delta")
        // It is told before the list is without it: Down would lead back to it, and its menu would close as it goes.
        compose.waitUntilDoesNotExist(hasText("Delta"), TIMEOUT_MS)
        press(Remote.DOWN)
        choose("Éléments masqués…")
        press(Remote.OK)
        awaitPin()
        assertEquals(setOf<ListItem>(delta), hidden(child))
    }

    /** As a group is: hidden at once, and shown again with the PIN. */
    @Test
    fun aCountryIsHiddenFreelyFromAChildsProfileAndShownAgainWithItsPinAlone() {
        graph = app.start()
        showPortal("FR| Delta", "BE| Epsilon", first = "Delta")
        val child = child()
        runBlocking { of(child).setRanking(ChannelRanking.COUNTRY_THEME) }
        shown(child)
        // A line of that ranking alone.
        await("Infos")
        press(Remote.LEFT)
        awaitCursor("Infos")
        press(Remote.LEFT)
        awaitCursor("France")
        choose("Masquer le pays « France »")
        await("Pays masqué : France")
        awaitCursor("Belgique")
        assertEquals(setOf<ListItem>(Country("FR")), hidden(child))

        back()
        awaitPin()
        pin(CODE)
        await("Annulé")
        awaitCursor("France")
        assertEquals(emptySet<ListItem>(), hidden(child))
    }

    /** From what the search finds as from the list: hiding is free, showing again and correcting ask for the PIN. */
    @Test
    fun theMenuOfAChannelFoundAsksForThePinAsInTheList() {
        graph = app.start()
        showPortal()
        val child = child()
        shown(child)
        val delta = Channel(source, "1")
        suspend fun corrections() = graph.overlayEditor.await().household.channel(delta).let { it.name to it.logoUrl }
        fun find(text: String) {
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.Search) }
            compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement(text)
            compose.waitUntil(TIMEOUT_MS) {
                compose.mainClock.advanceTimeBy(50)
                compose.onAllNodes(hasText("Delta") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).fetchSemanticsNodes().isNotEmpty()
            }
            press(Remote.DOWN)
            awaitCursor("Delta")
        }
        // The text of the search is still there under it.
        fun typeInDialog(text: String) {
            val field = hasSetTextAction() and hasAnyAncestor(isDialog())
            compose.waitUntilExactlyOneExists(field, TIMEOUT_MS)
            compose.onNode(field).performTextReplacement(text)
            compose.onNode(field).performImeAction()
            compose.waitForIdle()
        }
        find("delta")
        choose("Masquer Delta")
        await("Chaîne masquée : Delta")
        assertEquals(setOf<ListItem>(delta), hidden(child))
        await("Aucun résultat. Essayez un mot plus court.")

        back()
        awaitPin()
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        awaitNoDialog()
        assertEquals("not without it", setOf<ListItem>(delta), hidden(child))
        back()
        awaitPin()
        pin(CODE)
        await("Annulé")
        awaitCursor("Delta")
        assertEquals(emptySet<ListItem>(), hidden(child))

        choose("Renommer")
        typeInDialog("Delta mine")
        awaitPin()
        assertEquals(null to null, runBlocking { corrections() })
        pin(CODE)
        awaitCursor("Delta mine")
        choose("Changer le logo")
        typeInDialog("https://logos.invalid/mine.png")
        awaitPin()
        pin(CODE)
        await("Logo changé : Delta mine")
        assertEquals("Delta mine" to "https://logos.invalid/mine.png", runBlocking { corrections() })
    }

    /** What is ticked is hidden without the PIN; taken back, it would show again: the PIN, once for them all. */
    @Test
    fun whatIsTickedIsHiddenFreelyAndShownAgainWithThePinOnce() {
        graph = app.start()
        showPortal()
        val child = child()
        shown(child)
        val both = listOf("1", "2").map { Channel(source, it) }.toSet()
        choose("Sélectionner plusieurs")
        press(Remote.DOWN, Remote.OK)
        choose("Masquer")
        await("2 chaînes masquées")
        assertEquals(both, hidden(child))

        back()
        awaitPin()
        pin(CODE)
        await("Annulé")
        assertEquals(emptySet<ListItem>(), hidden(child))
        await("2 chaînes cochées")

        // Nothing shows again: no PIN.
        choose("Ajouter aux favoris")
        await("2 chaînes ajoutées aux favoris")
        assertEquals(both, runBlocking { of(child).favourites() })
        back()
        await("Annulé")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        assertEquals(emptySet<Channel>(), runBlocking { of(child).favourites() })
    }

    /** The name and the logo of a channel are those of everyone. */
    @Test
    fun aChannelIsCorrectedFromAChildsProfileWithItsPinAlone() {
        graph = app.start()
        showPortal()
        shown(child())
        val delta = Channel(source, "1")
        suspend fun corrections() = graph.overlayEditor.await().household.channel(delta).let { it.name to it.logoUrl }

        choose("Renommer")
        type("Mine")
        awaitPin()
        assertEquals(null to null, runBlocking { corrections() })
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        awaitNoDialog()
        awaitCursor("Delta")
        assertEquals(null to null, runBlocking { corrections() })

        choose("Renommer")
        type("Mine")
        awaitPin()
        pin(CODE)
        awaitCursor("Mine")

        // Asked for each time.
        choose("Changer le logo")
        type("https://logos.invalid/mine.png")
        awaitPin()
        pin(CODE)
        await("Logo changé : Mine")
        assertEquals("Mine" to "https://logos.invalid/mine.png", runBlocking { corrections() })
    }

    /** Whoever comes back would only have to press OK. */
    @Test
    fun aPinLeftInItsFieldOverTheListGoesWithTheApp() {
        graph = app.start()
        showPortal()
        shown(child())
        choose("Renommer")
        type("Mine")
        awaitPin()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement(CODE)
        leaveAndComeBack()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        awaitCursor("Delta")
    }

    /** Over the form that comes by itself. */
    @Test
    fun aPinLeftInItsFieldOnTheWayToTheSourcesGoesWithTheApp() {
        graph = app.start()
        showPortal()
        shown(child())
        compose.runOnIdle { graph.sourceFlow.edit() }
        awaitPin()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement(CODE)
        leaveAndComeBack()
        awaitPin()
        press(Remote.DOWN, Remote.OK)
        await("Ce n’est pas le bon code.")
        compose.onNode(hasText("Ajouter une source")).assertDoesNotExist()
    }

    @Test
    fun theHiddenItemsAskForThePinAgainOnceTheAppWasLeft() {
        graph = app.start()
        showPortal()
        val child = child()
        shown(child)
        choose("Masquer Delta")
        awaitCursor("Epsilon")
        choose("Masquer Epsilon")
        await("Tout est masqué · OK long : éléments masqués · Gauche : menu principal")
        holdOk()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PANEL_CURSOR_TAG)).fetchSemanticsNodes().isNotEmpty() }
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { hidden(child).size == 1 }

        leaveAndComeBack()
        press(Remote.OK)
        awaitPin()
        assertEquals(1, hidden(child).size)
    }
}
