package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.groundOf
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.HIDDEN_ITEMS_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import org.robolectric.annotation.GraphicsMode

/** The menus over the list of the channels. */
@OptIn(ExperimentalTestApi::class)
internal class ChannelListMenuTest : OrganizedListTest() {

    @Test
    fun okHeldOnAChannelOpensItsMenuWhichBackCloses() {
        show()
        holdOk()
        compose.onNode(hasText("Hexa") and hasAnyAncestor(hasTestTag(MENU_TAG))).assertIsDisplayed()
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        compose.onNodeWithText("OK : choisir · Gauche ou Retour : fermer").assertIsDisplayed()
        assertEquals("the channel was played", emptyList<String>(), events)
        press(Key.Back)
        assertTrue(!isMenuShown())
        assertEquals("the list was closed", emptyList<String>(), events)
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
        press(Key.DirectionDown)
        assertTrue("12 Stade" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals(emptyList<OrganizeGesture<Channel>>(), gestures)
    }

    /** One line alone is filled: the one the remote is on. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theGroupOfAnOpenMenuIsOutlined() {
        show(2, ChannelRanking.COUNTRY_THEME, CountryTheme("BE", "sport").encode())
        press(Key.DirectionLeft)
        assertEquals(CadranColors.DefaultAccent, compose.groundOf(compose.onNodeWithTag(LIST_CURSOR_TAG)))
        holdOk()
        assertEquals(CadranColors.SurfaceActive, compose.groundOf(compose.onNodeWithTag(LIST_CURSOR_TAG)))
        assertEquals(CadranColors.DefaultAccent, compose.groundOf(compose.onNodeWithTag(MENU_CURSOR_TAG)))
        press(Key.Back)
        assertEquals(CadranColors.DefaultAccent, compose.groundOf(compose.onNodeWithTag(LIST_CURSOR_TAG)))
    }

    /** The arrow named is the one that closes. */
    @Test
    fun rightToLeftTheMenuClosesWithTheRightArrow() {
        show(direction = LayoutDirection.Rtl)
        holdOk()
        compose.onNodeWithText("OK : choisir · Droite ou Retour : fermer").assertIsDisplayed()
        press(Key.DirectionRight)
        assertFalse(isMenuShown())
        assertEquals(emptyList<String>(), events)
    }

    /** The key given to closing the list closes it from wherever the remote is in it, on what it was on. */
    @Test
    fun theKeyThatClosesTheListClosesItAtOnce() {
        show(remote = CLOSING)
        press(Key.ProgramRed)
        press(Key.DirectionLeft, Key.ProgramRed)
        assertEquals(listOf("close", "close"), events)
    }

    /** What Back would take back or give up is not lost with the list: the key is then Back. */
    @Test
    fun theKeyThatClosesTheListIsBackOverIt() {
        show(remote = CLOSING)
        holdOk()
        press(Key.ProgramRed)
        assertFalse("the menu", isMenuShown())
        holdOk()
        choose("Déplacer dans la liste")
        press(Key.DirectionDown, Key.ProgramRed)
        assertEquals("the move", emptyList<OrganizeGesture<Channel>>(), gestures)
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
        holdOk()
        choose("Éléments masqués…")
        compose.onNodeWithTag(HIDDEN_ITEMS_TAG).assertExists()
        press(Key.ProgramRed)
        compose.onNodeWithTag(HIDDEN_ITEMS_TAG).assertDoesNotExist()
        holdOk()
        choose("Masquer Hexa")
        press(Key.ProgramRed)
        val hiding = OrganizeGesture.HideChannel(channel(11))
        assertEquals("the hiding", listOf(hiding, OrganizeGesture.Undo(hiding)), gestures)
        assertEquals(emptyList<String>(), events)
        press(Key.ProgramRed)
        assertEquals(listOf("close"), events)
    }

    /** Held, it closes the menu alone: the groups are another press away. */
    @Test
    fun leftClosesTheMenuAndStaysOnItsChannel() {
        show()
        holdOk()
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionLeft, pressDurationMillis = 1_500) }
        compose.waitForIdle()
        assertTrue(!isMenuShown())
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals("the list was closed", emptyList<String>(), events)
        assertEquals(emptyList<OrganizeGesture<Channel>>(), gestures)
    }

    @Test
    fun theMenuOfAChannelSaysWhatEachEntryDoes() {
        show()
        holdOk()
        assertEquals(
            listOf(
                "Ajouter aux favoris", "Ajouter à une playlist…", "Ajouter à « Soir »", "Ajouter à « Nuit »", "Nouveau groupe avec cette chaîne", "Renommer", "Changer le logo",
                "Déplacer dans la liste", "Masquer…", "Moteur de lecture…", "Sélectionner plusieurs", "Éléments masqués…",
            ),
            entries(),
        )
    }

    /** All of it behind one line, the channel first; Back and Left go back to that line, and the help says so. */
    @Test
    fun whatMayBeHiddenIsBehindOneLine() {
        show()
        for (back in listOf(Key.Back, Key.DirectionLeft)) {
            holdOk()
            choose("Masquer…")
            assertEquals("Masquer Hexa", textsOf(MENU_CURSOR_TAG).single())
            compose.onNodeWithText("OK : masquer · Gauche ou Retour : menu").assertIsDisplayed()
            assertEquals(listOf("Masquer Hexa", "Masquer le groupe « France »", "Masquer le thème « Autres »"), entries())
            press(back)
            assertEquals("Masquer…", textsOf(MENU_CURSOR_TAG).single())
            compose.onNodeWithText("OK : choisir · Gauche ou Retour : fermer").assertIsDisplayed()
            press(back)
            assertTrue(!isMenuShown())
        }
        assertEquals(emptyList<OrganizeGesture<Channel>>(), gestures)
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun aFavouriteInAPersonalGroupIsTakenOutOfEither() {
        show(12, ChannelRanking.THEME, PersonalGroup("Soir").encode())
        holdOk()
        assertEquals(
            listOf(
                "Retirer des favoris", "Ajouter à une playlist…", "Ajouter à « Nuit »", "Retirer du groupe", "Nouveau groupe avec cette chaîne", "Renommer", "Changer le logo",
                "Déplacer dans la liste", "Masquer…", "Moteur de lecture…", "Sélectionner plusieurs", "Éléments masqués…",
            ),
            entries(),
        )
    }

    @Test
    fun theMenuOfAGroupIsItsOwn() {
        show(2, ChannelRanking.COUNTRY_THEME, CountryTheme("BE", "sport").encode())
        press(Key.DirectionLeft)
        holdOk()
        compose.onNode(hasText("Belgique · Sport") and hasAnyAncestor(hasTestTag(MENU_TAG))).assertIsDisplayed()
        assertEquals(listOf("Déplacer dans la liste", "Masquer le groupe « Belgique · Sport »", "Nouveau groupe", "Nouvelle playlist", "Sélectionner plusieurs", "Éléments masqués…"), entries())
        press(Key.Back)
        // Out of the country, then up to the group under what makes a playlist.
        press(Key.DirectionLeft)
        repeat(9) { if ("Soir" !in textsOf(LIST_CURSOR_TAG).single()) press(Key.DirectionUp) }
        holdOk()
        assertEquals(listOf("Renommer", "Déplacer dans la liste", "Supprimer « Soir »", "Nouveau groupe", "Nouvelle playlist", "Sélectionner plusieurs", "Éléments masqués…"), entries())
    }

    /** By country then theme, a country folded has a menu of its own: what it says and does is of the whole country. */
    @Test
    fun theMenuOfACountryFoldedIsOfAllOfIt() {
        show(2, ChannelRanking.COUNTRY_THEME, CountryTheme("BE", "sport").encode())
        press(Key.DirectionLeft, Key.DirectionLeft)
        holdOk()
        compose.onNode(hasText("Belgique") and hasAnyAncestor(hasTestTag(MENU_TAG))).assertIsDisplayed()
        assertEquals(listOf("Masquer le pays « Belgique »", "Nouveau groupe", "Nouvelle playlist", "Sélectionner plusieurs", "Éléments masqués…"), entries())
        press(Key.Back)
        assertTrue("still on it", "Belgique" in textsOf(LIST_CURSOR_TAG).single())
        holdOk()
        choose("Masquer le pays « Belgique »")
        assertTold("Pays masqué : Belgique", offersUndo = true)
        assertTrue("on the next country", "France" in textsOf(LIST_CURSOR_TAG).single())
        press(Key.Back)
        assertTrue("Belgique" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals(OrganizeGesture.HideCountry("BE").let { listOf(it, OrganizeGesture.Undo(it)) }, gestures)
    }

    @Test
    fun eachEntryAsksForItsGestureAndTheListStaysOpen() {
        show()
        holdOk()
        choose("Ajouter aux favoris")
        assertTrue(!isMenuShown())
        assertTrue("the cursor moved", "11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
        holdOk()
        choose("Ajouter à « Nuit »")
        press(Key.ChannelDown, Key.ChannelDown)
        assertTrue("12 Stade" in textsOf(LIST_CURSOR_TAG).single())
        holdOk()
        choose("Retirer du groupe")
        assertTrue("2 Arena" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals(
            listOf(
                OrganizeGesture.AddFavourite(channel(11)), OrganizeGesture.AddToGroup(PersonalGroup("Nuit").encode(), channel(11)),
                OrganizeGesture.RemoveFromGroup(PersonalGroup("Soir").encode(), channel(12)),
            ),
            gestures,
        )
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun withoutAnythingToOfferNoMenuOpens() {
        show(actions = setOf(MenuAction.ADD_FAVOURITE))
        press(Key.DirectionLeft)
        holdOk()
        assertTrue(!isMenuShown())
        press(Key.DirectionRight)
        holdOk()
        assertEquals(listOf("Ajouter aux favoris", "Ajouter à « Soir »", "Ajouter à « Nuit »"), entries())
    }

    /** More personal groups than the screen has room for. */
    @Test
    fun aLongMenuFollowsItsCursor() {
        lists = listsOf(samples, personal = (1..40).associate { "Groupe $it" to emptyList() })
        show()
        holdOk()
        repeat(41) { press(Key.DirectionDown) }
        assertEquals("Ajouter à « Groupe 40 »", textsOf(MENU_CURSOR_TAG).single())
        compose.onNodeWithTag(MENU_CURSOR_TAG).assertIsDisplayed()
    }

    /** Another list came under it, without the channel it is of. */
    @Test
    fun aMenuWhoseChannelIsGoneCloses() {
        show()
        holdOk()
        lists = listsOf(samples.filter { it.number != 11 })
        compose.waitForIdle()
        assertTrue(!isMenuShown())
        press(Key.DirectionCenter)
        assertEquals("OK fell on what took its place", emptyList<String>(), events)
        assertEquals(emptyList<OrganizeGesture<Channel>>(), gestures)
    }

    @Test
    fun whatTheRemoteReachesInAMenuIsReadAloud() {
        show()
        holdOk()
        compose.onNode(hasContentDescription("Ajouter aux favoris")).assertExists()
        press(Key.DirectionDown)
        compose.onNode(hasContentDescription("Ajouter à une playlist…")).assertExists()
    }

    /** Without a key to press, as a screen reader asks for it, the system's focus being on the list itself. */
    @Test
    fun theMenuOpensAndItsLinesActForAScreenReader() {
        show()
        compose.onNodeWithTag(LIST_CURSOR_TAG).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertTrue(isMenuShown())
        press(Key.DirectionDown)
        // Not the line the remote is on.
        compose.onNode(hasText("Ajouter aux favoris") and hasAnyAncestor(hasTestTag(MENU_TAG))).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue(!isMenuShown())
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.AddFavourite(channel(11))), gestures)
        assertEquals("nothing plays", emptyList<String>(), events)
    }

    @Test
    fun aFavouriteAddedThenRemovedIsConfirmedOnceWritten() {
        show()
        for ((entry, text) in listOf("Ajouter aux favoris" to "Ajouté aux favoris : Hexa", "Retirer des favoris" to "Retiré des favoris : Hexa")) {
            end = CompletableDeferred()
            holdOk()
            choose(entry)
            compose.onNodeWithText(text).assertDoesNotExist()
            end.complete(GestureEnd.Done)
            compose.waitForIdle()
            compose.onNodeWithText(text).assertIsDisplayed()
            compose.mainClock.advanceTimeBy(6_000)
            compose.waitForIdle()
            compose.onNodeWithText(text).assertDoesNotExist()
            lists = listsOf(samples, favourites = listOf(12, 11))
            compose.waitForIdle()
        }
    }

    /** One after the other, without going back to their group each time. */
    @Test
    fun favouritesAreRemovedInARowFromTheirGroup() {
        lists = listsOf(samples, favourites = listOf(12, 1, 2))
        show(1, group = lists.of(ChannelRanking.COUNTRY).groups.first().key)
        fun remove(left: List<Int>) {
            holdOk()
            choose("Retirer des favoris")
            lists = listsOf(samples, favourites = left)
            compose.waitForIdle()
        }
        remove(left = listOf(12, 2))
        assertTrue("2 Arena" in textsOf(LIST_CURSOR_TAG).single())
        remove(left = listOf(12))
        assertTrue("12 Stade" in textsOf(LIST_CURSOR_TAG).single())
        remove(left = emptyList())
        assertTrue("the list goes on without them", "1 Canal Meuse" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals(listOf(1, 2, 12).map { OrganizeGesture.RemoveFavourite(channel(it)) }, gestures)
    }

    @Test
    fun aGestureThatWasNotWrittenIsSaid() {
        val told = mapOf(
            GestureEnd.WrongTime to "Rien n’a été modifié : la date et l’heure de cet appareil sont fausses.",
            GestureEnd.NotKept to "Rien n’a été modifié : cet appareil ne peut pas enregistrer l’adresse d’un logo pour le moment. Redémarrez QorveL, puis réessayez.",
            GestureEnd.Failed to "La modification n’a pas pu être enregistrée.",
        )
        show()
        told.forEach { (result, text) ->
            end = CompletableDeferred()
            holdOk()
            choose("Ajouter aux favoris")
            compose.onNodeWithText(text).assertDoesNotExist()
            end.complete(result)
            compose.waitForIdle()
            compose.onNodeWithText(text).assertIsDisplayed()
            press(Key.DirectionDown)
            compose.onNodeWithText(text).assertDoesNotExist()
            press(Key.DirectionUp)
        }
    }

    @Test
    fun whatIsHiddenIsToldAndBackTakesItBackAtOnce() {
        val cases = listOf(
            Triple("Masquer Hexa", "Chaîne masquée : Hexa", OrganizeGesture.HideChannel(channel(11))),
            Triple("Masquer le groupe « France · Autres »", "Groupe masqué : France · Autres", OrganizeGesture.HideGroup(CountryTheme("FR", null).encode())),
            Triple("Masquer le pays « France »", "Pays masqué : France", OrganizeGesture.HideCountry("FR")),
            Triple("Masquer le thème « Autres »", "Thème masqué : Autres", OrganizeGesture.HideTheme(null)),
        )
        show(ranking = ChannelRanking.COUNTRY_THEME, group = CountryTheme("FR", null).encode())
        for ((entry, text, gesture) in cases) {
            gestures.clear()
            holdOk()
            choose(entry)
            assertTold(text, offersUndo = true)
            assertTrue("still on $entry", "11 Hexa" !in textsOf(LIST_CURSOR_TAG).single())
            press(Key.Back)
            assertEquals(listOf(gesture, OrganizeGesture.Undo(gesture)), gestures)
            assertTold("Annulé", offersUndo = false)
            assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
            assertEquals("the list was closed", emptyList<String>(), events)
        }
    }

    /** The group of a country, in the ranking by country, is the country itself, which leaves every ranking. */
    @Test
    fun aCountryHiddenFromItsGroupIsToldAsACountry() {
        show()
        press(Key.DirectionLeft)
        compose.onNodeWithText("Droite : chaînes · OK long : menu · Gauche : menu principal").assertIsDisplayed()
        holdOk()
        choose("Masquer le groupe « France »")
        assertTold("Pays masqué : France", offersUndo = true)
        assertTrue("on the group before", "Belgique" in textsOf(LIST_CURSOR_TAG).single())
        press(Key.Back)
        assertTrue("France" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals(OrganizeGesture.HideGroup(Country("FR").encode()).let { listOf(it, OrganizeGesture.Undo(it)) }, gestures)
    }

    @Test
    fun backClosesTheListOnceTheOfferIsGone() {
        show()
        holdOk()
        choose("Masquer Hexa")
        assertTold("Chaîne masquée : Hexa", offersUndo = true)
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        assertTold("Chaîne masquée : Hexa", offersUndo = true)
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        compose.onNodeWithText("Chaîne masquée : Hexa", substring = true).assertDoesNotExist()
        press(Key.Back, Key.Back)
        assertEquals(listOf("close"), events)
        assertEquals(listOf(OrganizeGesture.HideChannel(channel(11))), gestures)
    }

    /** A voice first reads the next channel: the offer stays as long as the system says its user needs. */
    @Test
    fun theOfferStaysAsLongAsTheSystemRecommends() {
        show(
            accessibility = object : AccessibilityManager {
                override fun calculateRecommendedTimeoutMillis(originalTimeoutMillis: Long, containsIcons: Boolean, containsText: Boolean, containsControls: Boolean) =
                    if (containsText && containsControls) 30_000L else originalTimeoutMillis
            },
        )
        holdOk()
        choose("Masquer Hexa")
        compose.mainClock.advanceTimeBy(25_000)
        compose.waitForIdle()
        assertTold("Chaîne masquée : Hexa", offersUndo = true)
        compose.mainClock.advanceTimeBy(10_000)
        compose.waitForIdle()
        compose.onNodeWithText("Chaîne masquée : Hexa", substring = true).assertDoesNotExist()
    }

    @Test
    fun anotherKeyTakesTheOfferAway() {
        show()
        holdOk()
        choose("Masquer Hexa")
        press(Key.DirectionUp)
        compose.onNodeWithText(UNDO, substring = true).assertDoesNotExist()
        press(Key.Back, Key.Back)
        assertEquals(listOf("close"), events)
    }

    /** The database is slow: what Back did at once is not offered late, when it would close the list. */
    @Test
    fun aHidingWrittenAfterAnotherKeyOffersNothing() {
        show()
        end = CompletableDeferred()
        holdOk()
        choose("Masquer Hexa")
        press(Key.DirectionUp)
        end.complete(GestureEnd.Done)
        compose.waitForIdle()
        assertTold("Chaîne masquée : Hexa", offersUndo = false)
        press(Key.Back, Key.Back)
        assertEquals(listOf("close"), events)
    }

    @Test
    fun aHidingThatWasNotWrittenGivesTheRowBackAndOffersNothing() {
        show()
        end = CompletableDeferred()
        holdOk()
        choose("Masquer Hexa")
        assertTrue("12 Stade" in textsOf(LIST_CURSOR_TAG).single())
        end.complete(GestureEnd.WrongTime)
        compose.waitForIdle()
        assertTold("Rien n’a été modifié", offersUndo = false)
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
        press(Key.Back, Key.Back)
        assertEquals(listOf("close"), events)
        assertEquals("nothing to take back", listOf(OrganizeGesture.HideChannel(channel(11))), gestures)
    }

    @Test
    fun aHidingNotWrittenAfterAnotherKeyLeavesTheRemoteWhereItWent() {
        show()
        end = CompletableDeferred()
        holdOk()
        choose("Masquer Hexa")
        press(Key.DirectionUp, Key.DirectionUp)
        val reached = textsOf(LIST_CURSOR_TAG).single()
        end.complete(GestureEnd.Failed)
        compose.waitForIdle()
        assertTold("La modification n’a pas pu être enregistrée.", offersUndo = false)
        assertEquals(reached, textsOf(LIST_CURSOR_TAG).single())
    }

    /** It is still hidden: Back can take it back once more. */
    @Test
    fun anUndoThatWasNotWrittenIsOfferedAgain() {
        show()
        holdOk()
        choose("Masquer Hexa")
        end = CompletableDeferred<GestureEnd>(GestureEnd.Failed)
        press(Key.Back)
        assertTold("La modification n’a pas pu être enregistrée.", offersUndo = true)
        assertTrue("12 Stade" in textsOf(LIST_CURSOR_TAG).single())
        end = CompletableDeferred<GestureEnd>(GestureEnd.Done)
        press(Key.Back)
        assertTold("Annulé", offersUndo = false)
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
        val hide = OrganizeGesture.HideChannel(channel(11))
        assertEquals(listOf(hide, OrganizeGesture.Undo(hide), OrganizeGesture.Undo(hide)), gestures)
        assertEquals("the list was closed", emptyList<String>(), events)
    }

    /** A favourite shows on after its country and its theme are hidden. */
    @Test
    fun whatIsHiddenAlreadyIsNotOfferedAgain() {
        hidden.value = listOf(Country("FR"), Theme("sport")).map { HiddenItem(it) }
        show(12, ChannelRanking.COUNTRY_THEME, OrderContainer.Favourites.encode())
        holdOk()
        choose("Masquer…")
        assertEquals(listOf("Masquer Stade"), entries())
        hidden.value = listOf(HiddenItem(Theme("sport")))
        compose.waitForIdle()
        press(Key.Back, Key.Back)
        holdOk()
        choose("Masquer…")
        assertEquals(listOf("Masquer Stade", "Masquer le pays « France »"), entries())
    }

    private fun ask(line: String) {
        compose.onNode(hasTestTag(LIST_CURSOR_TAG) and hasText(line, substring = true)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** OK leaves there the one that moves: it does not play it. */
    @Test
    fun aChannelOnItsWayIsLeftThereByAScreenReader() {
        lists = listsOf(samples + ListedSample(13, "Orion", "FR", null))
        show()
        holdOk()
        choose("Déplacer dans la liste")
        press(Key.DirectionDown)
        ask("Hexa")
        assertEquals("nothing plays", emptyList<String>(), events)
        assertTrue("$gestures", gestures.single() is OrganizeGesture.MoveChannel)
        ask("Hexa")
        assertEquals("the next one plays it", listOf("play 11"), events)
    }

    /** As a key does, it takes the offer to go back away. */
    @Test
    fun aChannelPlayedByAScreenReaderEndsTheOfferToGoBack() {
        show()
        holdOk()
        choose("Masquer Hexa")
        assertTold("Chaîne masquée : Hexa", offersUndo = true)
        ask("Stade")
        assertEquals("it plays", listOf("play 12"), events)
        compose.onNodeWithText("Chaîne masquée : Hexa", substring = true).assertDoesNotExist()
        press(Key.Back)
        assertEquals("nothing is taken back", listOf<OrganizeGesture<Channel>>(OrganizeGesture.HideChannel(channel(11))), gestures)
    }

    /** Asked for again before the screen is drawn: the channel under the menu is not played for it. */
    @Test
    fun aLineOfTheMenuAskedForTwiceActsOnce() {
        show()
        holdOk()
        val line = compose.onNode(hasText("Ajouter aux favoris") and hasAnyAncestor(hasTestTag(MENU_TAG))).fetchSemanticsNode()
        val act = checkNotNull(line.config[SemanticsActions.OnClick].action)
        compose.runOnUiThread { repeat(2) { act() } }
        compose.waitForIdle()
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.AddFavourite(channel(11))), gestures)
        assertEquals("nothing plays", emptyList<String>(), events)
    }
}
