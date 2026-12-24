package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.HIDDEN_ITEMS_TAG
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.PANEL_CURSOR_TAG
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** The hidden items over the list of the channels. */
@OptIn(ExperimentalTestApi::class)
internal class HiddenItemsTest : OrganizedListTest() {

    private val ofEachKind = listOf(
        HiddenItem(channel(2), "Arena"), HiddenItem(ProviderGroup("s", "g"), "Hiver"), HiddenItem(CountryTheme("BE", "sport")),
        HiddenItem(Country("FR")), HiddenItem(Theme(null)),
    )

    private fun open() {
        holdOk()
        choose("Éléments masqués…")
    }

    /** On what is ticked. */
    private fun act(entry: String) {
        holdOk()
        choose(entry)
    }

    private fun selected() = textsOf(PANEL_CURSOR_TAG).single()

    @Test
    fun eachHiddenItemIsListedWithItsKindAndShownAgainWithOk() {
        hidden.value = ofEachKind
        show()
        open()
        compose.onNode(hasText("Éléments masqués") and hasAnyAncestor(hasTestTag(HIDDEN_ITEMS_TAG))).assertIsDisplayed()
        compose.onNodeWithText("Haut et bas : choisir · OK long : sélectionner plusieurs · Retour : fermer").assertIsDisplayed()
        val told = listOf("Chaîne Arena", "Groupe Hiver", "Groupe Belgique · Sport", "Pays France", "Thème Autres")
        told.forEachIndexed { index, text ->
            if (index > 0) press(Key.DirectionDown)
            assertEquals("$text OK : réafficher", selected())
        }
        press(Key.DirectionDown)
        assertEquals("the last one", "Thème Autres OK : réafficher", selected())
        assertEquals("on one line only", 1, compose.onAllNodesWithText("OK : réafficher").fetchSemanticsNodes().size)
        press(Key.DirectionCenter)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.Show(Theme(null))), gestures)
    }

    /** The others are cut on their line, and the last one still ends in the panel. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theItemUnderTheRemoteIsNamedInFull() {
        RuntimeEnvironment.setFontScale(2f)
        hidden.value = List(20) { HiddenItem(channel(it + 1), "France Télévisions Grand Est Alsace Champagne-Ardenne Lorraine $it", isGone = it % 2 == 0) }
        show()
        open()
        press(*Array(9) { Key.DirectionDown })
        val name = hidden.value[9].name.orEmpty()
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag(PANEL_CURSOR_TAG)), useUnmergedTree = true).fetchSemanticsNode()
        compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
        assertFalse(results.single().let { it.hasVisualOverflow || it.isLineEllipsized(it.lineCount - 1) })
        val panel = compose.onNodeWithTag(HIDDEN_ITEMS_TAG).fetchSemanticsNode()
        val lines = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and hasAnyAncestor(hasTestTag(HIDDEN_ITEMS_TAG))).fetchSemanticsNodes()
        assertTrue("${lines.size} lines", lines.size > 3)
        val end = lines.maxOf { it.positionInRoot.y + it.size.height }
        assertTrue("$end in a panel that ends at ${panel.positionInRoot.y + panel.size.height}", end <= panel.positionInRoot.y + panel.size.height)
        assertTrue("whole lines", lines.minOf { it.size.height } > 30)
    }

    @Test
    fun oneShownAgainIsToldAndTheNextTakesItsPlace() {
        hidden.value = ofEachKind
        show()
        open()
        press(Key.DirectionDown, Key.DirectionCenter)
        hidden.value = ofEachKind - ofEachKind[1]
        compose.waitForIdle()
        assertTold("Réaffiché : Hiver", offersUndo = false)
        assertEquals("Groupe Belgique · Sport OK : réafficher", selected())
        press(Key.DirectionUp, Key.DirectionCenter)
        assertTold("Réaffiché : Arena", offersUndo = false)
        press(Key.Back)
        compose.onNodeWithTag(HIDDEN_ITEMS_TAG).assertDoesNotExist()
        assertEquals("the list was closed", emptyList<String>(), events)
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
    }

    /** It is no longer there to be shown: what is deleted is what is kept of it. */
    @Test
    fun aChannelGoneForLongIsMarkedAndDeletedByHand() {
        hidden.value = listOf(HiddenItem(channel(99), "Neige TV", isGone = true), HiddenItem(Country("FR")))
        show()
        open()
        assertEquals("Chaîne Neige TV Absente depuis plus de 90 jours OK : supprimer", selected())
        compose.onNode(hasContentDescription("Chaîne : Neige TV, Absente depuis plus de 90 jours, OK : supprimer")).assertExists()
        press(Key.DirectionCenter)
        assertTold("Supprimé : Neige TV", offersUndo = false)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.Show(channel(99))), gestures)
    }

    /** Nothing tells that it was no adult one: it can be deleted all the same. */
    @Test
    fun aChannelThatMayNotBeNamedSaysSo() {
        hidden.value = listOf(HiddenItem(channel(99), isGone = true), HiddenItem(channel(98), qualities = 2))
        show()
        open()
        assertEquals("Chaîne Chaîne sans nom Absente depuis plus de 90 jours OK : supprimer", selected())
        press(Key.DirectionCenter)
        assertTold("Supprimé : Chaîne sans nom", offersUndo = false)
    }

    @Test
    fun oneNotShownAgainIsSaidAndStays() {
        hidden.value = ofEachKind
        end = CompletableDeferred<GestureEnd>(GestureEnd.WrongTime)
        show()
        open()
        press(Key.DirectionCenter)
        assertTold("Rien n’a été modifié", offersUndo = false)
        assertEquals("Chaîne Arena OK : réafficher", selected())
    }

    @Test
    fun withNothingHiddenThePanelSaysSo() {
        show()
        open()
        compose.onNode(hasText("Rien n’est masqué.") and hasAnyAncestor(hasTestTag(HIDDEN_ITEMS_TAG))).assertIsDisplayed()
        compose.onNode(hasContentDescription("Rien n’est masqué.")).assertExists()
        press(Key.DirectionCenter, Key.Back)
        compose.onNodeWithTag(HIDDEN_ITEMS_TAG).assertDoesNotExist()
        assertEquals(emptyList<OrganizeGesture<Channel>>(), gestures)
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun whatTheRemoteReachesIsReadAloud() {
        hidden.value = ofEachKind
        show()
        open()
        compose.onNode(hasContentDescription("Chaîne : Arena, OK : réafficher")).assertExists()
        press(Key.DirectionDown)
        compose.onNode(hasContentDescription("Groupe : Hiver")).assertExists()
        press(Key.DirectionUp)
        compose.onNode(hasContentDescription("Chaîne : Arena")).assertExists()
    }

    /** What OK does is said as the panel opens, then where it does something else. */
    @Test
    fun whatOkDoesIsReadAgainOnlyWhereItChanges() {
        hidden.value = listOf(HiddenItem(channel(2), "Arena"), HiddenItem(Country("FR")), HiddenItem(channel(99), "Neige TV", isGone = true))
        show()
        open()
        compose.onNode(hasContentDescription("Chaîne : Arena, OK : réafficher")).assertExists()
        press(Key.DirectionDown)
        compose.onNode(hasContentDescription("Pays : France")).assertExists()
        press(Key.DirectionDown)
        compose.onNode(hasContentDescription("Chaîne : Neige TV, Absente depuis plus de 90 jours, OK : supprimer")).assertExists()
        press(Key.DirectionUp)
        compose.onNode(hasContentDescription("Pays : France, OK : réafficher")).assertExists()
    }

    /** Without a key to press, as a screen reader asks for it. */
    @Test
    fun theLinesActForAScreenReader() {
        hidden.value = ofEachKind
        show()
        open()
        fun line(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(HIDDEN_ITEMS_TAG)))
        // Three lines under the remote.
        line("France").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.Show(Country("FR"))), gestures)
        line("France").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        compose.onNodeWithText("1 élément coché").assertIsDisplayed()
    }

    /** Hundreds of them come back as they were hidden: at once. */
    @Test
    fun severalAreTickedAndShownAgainAtOnce() {
        hidden.value = ofEachKind
        show()
        open()
        holdOk()
        compose.onNodeWithText("OK : cocher ou décocher · OK long : actions · Retour : terminer").assertIsDisplayed()
        compose.onNode(hasText("1 élément coché") and hasAnyAncestor(hasTestTag(HIDDEN_ITEMS_TAG))).assertIsDisplayed()
        act("Tout cocher")
        press(Key.DirectionDown, Key.DirectionCenter)
        compose.onNodeWithText("4 éléments cochés").assertIsDisplayed()
        act("Réafficher")
        compose.onNodeWithText("Réafficher 4 éléments ?").assertExists()
        backInDialog()
        assertTrue("not without a yes", gestures.isEmpty())
        compose.onNodeWithText("4 éléments cochés").assertIsDisplayed()
        act("Réafficher")
        pressInDialog(Key.DirectionLeft, Key.DirectionCenter)
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.ShowAll((ofEachKind - ofEachKind[1]).map { it.item }.toSet())), gestures)
        hidden.value = listOf(ofEachKind[1])
        compose.waitForIdle()
        assertTold("4 éléments réaffichés", offersUndo = false)
        assertEquals("OK shows one again as before", "Groupe Hiver OK : réafficher", selected())
        press(Key.Back)
        compose.onNodeWithTag(HIDDEN_ITEMS_TAG).assertDoesNotExist()
    }

    @Test
    fun backAsksBeforeGivingUpSeveralTickedHiddenItems() {
        hidden.value = ofEachKind
        show()
        open()
        holdOk()
        press(Key.Back)
        assertEquals("one is given up at once", "Chaîne Arena OK : réafficher", selected())
        holdOk()
        press(Key.DirectionDown, Key.DirectionCenter, Key.Back)
        compose.onNodeWithText("Abandonner la sélection ?").assertExists()
        backInDialog()
        compose.onNodeWithText("2 éléments cochés").assertIsDisplayed()
        press(Key.Back)
        pressInDialog(Key.DirectionLeft, Key.DirectionCenter)
        assertEquals("Groupe Hiver OK : réafficher", selected())
        assertTrue(gestures.isEmpty())
    }

    /** The actions first, then what is ticked, and the panel last: one level for each press, however long. */
    @Test
    fun leftGoesBackOneLevelForEachPress() {
        hidden.value = ofEachKind
        show()
        open()
        holdOk()
        holdOk()
        compose.onNodeWithText("Tout cocher").assertExists()
        press(Key.DirectionLeft)
        compose.onNodeWithText("Tout cocher").assertDoesNotExist()
        compose.onNodeWithText("1 élément coché").assertIsDisplayed()
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionLeft, pressDurationMillis = 2_000) }
        compose.waitForIdle()
        assertEquals("Chaîne Arena OK : réafficher", selected())
        press(Key.DirectionRight)
        compose.onNodeWithTag(HIDDEN_ITEMS_TAG).assertExists()
        press(Key.DirectionLeft)
        compose.onNodeWithTag(HIDDEN_ITEMS_TAG).assertDoesNotExist()
        assertTrue("on the same channel", "11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
    }

    /** One alone is told by its own line. */
    @Test
    fun oneTickedIsShownAgainWithoutAQuestion() {
        hidden.value = ofEachKind
        show()
        open()
        holdOk()
        act("Réafficher")
        assertEquals(listOf<OrganizeGesture<Channel>>(OrganizeGesture.ShowAll(setOf(channel(2)))), gestures)
        assertTold("1 élément réaffiché", offersUndo = false)
    }

    /** From a child's profile that is while its PIN is asked for: given up, nothing has to be ticked again. */
    @Test
    fun thoseNotShownAgainStayTicked() {
        hidden.value = ofEachKind
        end = CompletableDeferred<GestureEnd>(GestureEnd.WrongTime)
        show()
        open()
        holdOk()
        press(Key.DirectionDown, Key.DirectionCenter)
        act("Réafficher")
        pressInDialog(Key.DirectionLeft, Key.DirectionCenter)
        assertTold("Rien n’a été modifié", offersUndo = false)
        compose.onNodeWithText("2 éléments cochés").assertIsDisplayed()
    }

    @Test
    fun aLongListFollowsItsCursor() {
        hidden.value = (1..60).map { HiddenItem(channel(it), "Chaîne $it") }
        show()
        open()
        repeat(59) { press(Key.DirectionDown) }
        assertTrue(selected().startsWith("Chaîne Chaîne 60"))
        compose.onNodeWithTag(PANEL_CURSOR_TAG).assertIsDisplayed()
    }

    /** No row to hold OK on: without this, nothing would bring the list back. */
    @Test
    fun onceEverythingIsHiddenTheMenuKeyLeadsToTheHiddenItems() {
        hidden.value = listOf(HiddenItem(Country("BE")), HiddenItem(Country("FR")))
        val whole = lists
        lists = listsOf(emptyList())
        show()
        compose.onNodeWithText("Tout est masqué · OK long : éléments masqués · Gauche : menu principal").assertIsDisplayed()
        holdOk()
        assertEquals("Pays Belgique OK : réafficher", selected())
        press(Key.DirectionCenter)
        hidden.value = listOf(HiddenItem(Country("FR")))
        lists = whole
        compose.waitForIdle()
        press(Key.Back)
        assertTrue(textsOf(LIST_CURSOR_TAG).isNotEmpty())
        assertEquals(emptyList<String>(), events)
    }

    /** The group is there still, but no channel to hold OK on, nor a way to the group from where the remote was. */
    @Test
    fun anEmptyGroupOfTheUserLeavesTheWayToTheHiddenItems() {
        hidden.value = listOf(HiddenItem(Country("BE")), HiddenItem(Country("FR")))
        lists = listsOf(emptyList(), personal = mapOf("Nuit" to emptyList()))
        val night = PersonalGroup("Nuit").encode()
        for (group in listOf(null, night)) {
            show(group = group)
            compose.onNodeWithText("Tout est masqué · OK long : éléments masqués · Gauche : menu principal").assertIsDisplayed()
            compose.onNode(hasContentDescription("Tout est masqué · OK long : éléments masqués · Gauche : menu principal")).assertExists()
            holdOk()
            assertEquals("from $group", "Pays Belgique OK : réafficher", selected())
            press(Key.Back)
            if (group == null) activity.destroy()
        }
        press(Key.DirectionLeft)
        compose.onNodeWithText("Tout est masqué", substring = true).assertDoesNotExist()
        holdOk()
        assertTrue("the group has its own menu", isMenuShown())
    }

    /** Nothing was hidden: the sources just have no channel. */
    @Test
    fun anEmptyListWithNothingHiddenHasNoMenu() {
        lists = listsOf(emptyList())
        show()
        compose.onNodeWithText("Tout est masqué", substring = true).assertDoesNotExist()
        holdOk()
        compose.onNodeWithTag(HIDDEN_ITEMS_TAG).assertDoesNotExist()
    }
}
