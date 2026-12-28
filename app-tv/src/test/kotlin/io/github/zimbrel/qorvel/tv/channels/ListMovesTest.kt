package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A channel moved in its group, and a group among the others, over a list that follows later. */
@OptIn(ExperimentalTestApi::class)
internal class ListMovesTest : OrganizedListTest() {

    private val france = listOf(ListedSample(11, "Hexa", "FR", null), ListedSample(12, "Stade", "FR", "sport"), ListedSample(13, "Rive", "FR", "movies"))
    private val belgium = listOf(ListedSample(1, "Canal Meuse", "BE", null), ListedSample(2, "Arena", "BE", "sport"))
    private val fr = Country("FR").encode()

    private fun showAll() {
        lists = listsOf(belgium + france)
        show()
    }

    private fun startMoving() {
        holdOk()
        choose("Déplacer dans la liste")
    }

    /** The titles and the channels of the list, down the screen; [isGroups] for the column of the groups. */
    private fun column(isGroups: Boolean = false): List<String> = compose
        .onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG)).let { if (isGroups) it else !it }, useUnmergedTree = true,
        )
        .fetchSemanticsNodes().filter { it.boundsInRoot.left < CHANNELS_END }.sortedBy { it.boundsInRoot.top }
        .mapNotNull { node -> node.config[SemanticsProperties.Text].firstNotNullOfOrNull { text -> NAMES.firstOrNull { it == text.text } } }.distinct()

    private fun channels() = column().filter { it !in COUNTRIES }

    private fun groups() = column(isGroups = true)

    @Test
    fun upAndDownMoveTheChannelAndOkAsksForItOnce() {
        showAll()
        startMoving()
        assertTrue(!isMenuShown())
        compose.onNodeWithText(HELP).assertIsDisplayed()
        assertEquals(listOf("Hexa", "Stade", "Rive"), channels())
        press(Key.DirectionDown)
        assertEquals(listOf("Stade", "Hexa", "Rive"), channels())
        press(Key.DirectionDown, Key.DirectionDown)
        assertEquals("it stays in its group", listOf("Stade", "Rive", "Hexa"), channels())
        press(Key.DirectionUp)
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals(emptyList<Any>(), gestures)

        press(Key.DirectionCenter)
        assertEquals(listOf(OrganizeGesture.MoveChannel(fr, channel(11), after = channel(12), before = channel(13))), gestures)
        assertTold("Nouvel ordre enregistré", offersUndo = false)
        compose.onNodeWithText(HELP).assertDoesNotExist()
        press(Key.DirectionDown)
        assertTrue("the remote moves again", "13 Rive" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals("nothing played nor closed", emptyList<String>(), events)
    }

    @Test
    fun backGivesTheOrderBackAndAsksForNothing() {
        showAll()
        startMoving()
        press(Key.DirectionDown, Key.DirectionDown, Key.Back)
        assertEquals(listOf("Hexa", "Stade", "Rive"), channels())
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
        compose.onNodeWithText(HELP).assertDoesNotExist()
        assertEquals(emptyList<Any>(), gestures)
        assertEquals("the list was closed", emptyList<String>(), events)
    }

    /** The list is made again after the writing, which may take a while: nothing goes back and forth. */
    @Test
    fun theNewOrderStaysUntilTheListHasIt() {
        showAll()
        startMoving()
        end = CompletableDeferred()
        press(Key.DirectionDown, Key.DirectionCenter)
        val moved = listOf("Stade", "Hexa", "Rive")
        assertEquals("not written yet", moved, channels())
        lists = listsOf(belgium + france)
        compose.waitForIdle()
        assertEquals("a list made before", moved, channels())
        val late = listsOf(belgium + france)
        end.complete(GestureEnd.Done)
        compose.waitForIdle()
        lists = late
        compose.waitForIdle()
        assertEquals("a list read before, which comes after", moved, channels())
        lists = listsOf(belgium + france, isCurrent = false)
        compose.waitForIdle()
        assertEquals("a list to be made again", moved, channels())
        lists = listsOf(belgium + france[1] + france[0] + france[2])
        compose.waitForIdle()
        assertEquals(moved, channels())
        lists = listsOf(belgium + france)
        compose.waitForIdle()
        assertEquals("the next ones are as they come", listOf("Hexa", "Stade", "Rive"), channels())
    }

    @Test
    fun severalMovesInARowAddUpBeforeTheListFollows() {
        showAll()
        startMoving()
        press(Key.DirectionDown, Key.DirectionCenter, Key.DirectionDown)
        assertTrue("13 Rive" in textsOf(LIST_CURSOR_TAG).single())
        startMoving()
        press(Key.DirectionUp, Key.DirectionUp, Key.DirectionCenter)
        assertEquals(listOf("Rive", "Stade", "Hexa"), channels())
        assertEquals(OrganizeGesture.MoveChannel(fr, channel(13), after = null, before = channel(12)), gestures.last())
    }

    /** The list with the first of two moves comes once the second is written: that one is not undone for a while. */
    @Test
    fun aListThatHasOnlyTheFirstMoveDoesNotUndoTheSecond() {
        showAll()
        startMoving()
        press(Key.DirectionDown, Key.DirectionCenter)
        val withTheFirst = listsOf(belgium + france[1] + france[0] + france[2])
        startMoving()
        press(Key.DirectionDown, Key.DirectionCenter)
        val both = listOf("Stade", "Rive", "Hexa")
        assertEquals(both, channels())
        lists = withTheFirst
        compose.waitForIdle()
        assertEquals(both, channels())
    }

    /** The first and the last one ask for the same: they are two moves all the same. */
    @Test
    fun aMoveAskedForAgainOutlivesTheFirstOne() {
        showAll()
        val ends = List(3) { CompletableDeferred<GestureEnd>() }
        listOf(Key.DirectionDown, Key.DirectionUp, Key.DirectionDown).zip(ends) { key, its ->
            startMoving()
            end = its
            press(key, Key.DirectionCenter)
        }
        assertEquals(gestures[0], gestures[2])
        ends[0].complete(GestureEnd.Failed)
        compose.waitForIdle()
        assertEquals(listOf("Stade", "Hexa", "Rive"), channels())
    }

    @Test
    fun aMoveThatWasNotWrittenGivesTheOrderBack() {
        showAll()
        startMoving()
        end = CompletableDeferred<GestureEnd>(GestureEnd.WrongTime)
        press(Key.DirectionDown, Key.DirectionCenter)
        assertTold("Rien n’a été modifié", offersUndo = false)
        assertEquals(listOf("Hexa", "Stade", "Rive"), channels())
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
    }

    @Test
    fun upAndDownMoveTheGroupWithItsChannelsAndOkAsksForItOnce() {
        lists = listsOf(belgium + france + ListedSample(21, "Duna", "HU", null))
        show()
        press(Key.DirectionLeft)
        assertEquals(listOf("Belgique", "France", "Hongrie"), groups())
        startMoving()
        assertTrue(!isMenuShown())
        compose.onNodeWithText(GROUP_HELP).assertIsDisplayed()
        press(Key.DirectionUp)
        assertEquals(listOf("France", "Belgique", "Hongrie"), groups())
        assertEquals("its channels alone", listOf("Hexa", "Stade", "Rive"), channels())
        assertTrue("France" in textsOf(LIST_CURSOR_TAG).single())
        press(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown)
        assertEquals("as far as the last one", listOf("Belgique", "Hongrie", "France"), groups())
        assertEquals(emptyList<Any>(), gestures)

        press(Key.DirectionCenter)
        assertEquals(listOf(OrganizeGesture.MoveGroup(fr, after = Country("HU").encode(), before = null)), gestures)
        assertTold("Nouvel ordre enregistré", offersUndo = false)
        compose.onNodeWithText(GROUP_HELP).assertDoesNotExist()
        press(Key.DirectionUp)
        assertTrue("the remote moves again", "Hongrie" in textsOf(LIST_CURSOR_TAG).single())

        end = CompletableDeferred<GestureEnd>(GestureEnd.Failed)
        startMoving()
        press(Key.DirectionUp, Key.DirectionCenter)
        assertTold("La modification n’a pas pu être enregistrée.", offersUndo = false)
        assertEquals("as before the last one only", listOf("Belgique", "Hongrie", "France"), groups())
        assertEquals("the list was closed", emptyList<String>(), events)
    }

    @Test
    fun backGivesTheGroupsTheirOrderBack() {
        showAll()
        press(Key.DirectionLeft)
        startMoving()
        press(Key.DirectionUp, Key.Back)
        assertEquals(listOf("Belgique", "France"), groups())
        assertTrue("France" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals(emptyList<Any>(), gestures)
        assertEquals("the list was closed", emptyList<String>(), events)
    }

    @Test
    fun whereTheGroupGoesIsReadAloud() {
        showAll()
        press(Key.DirectionLeft)
        startMoving()
        compose.onNode(hasContentDescription("France, 2 sur 2")).assertExists()
        press(Key.DirectionUp)
        compose.onNode(hasContentDescription("France, 1 sur 2")).assertExists()
        press(Key.DirectionCenter)
        compose.onNode(hasContentDescription("France")).assertExists()
    }

    /** Among the themes of its country, which is told. */
    @Test
    fun whereAThemeGoesInItsCountryIsReadAloud() {
        lists = listsOf(belgium + france)
        show(12, ChannelRanking.COUNTRY_THEME)
        press(Key.DirectionLeft)
        startMoving()
        compose.onNode(hasContentDescription("France, Sport, 1 sur 3")).assertExists()
    }

    /** Its place there is another one: it does not move in its country. */
    @Test
    fun aFavouriteMovesAmongTheFavourites() {
        lists = listsOf(belgium + france, favourites = listOf(2, 11))
        show(2, group = OrderContainer.Favourites.encode())
        startMoving()
        press(Key.DirectionDown, Key.DirectionCenter)
        assertEquals(listOf(OrganizeGesture.MoveChannel(OrderContainer.Favourites.encode(), channel(2), after = channel(11), before = null)), gestures)
        press(Key.DirectionDown)
        assertTrue("round the favourites", "11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
    }

    @Test
    fun whereTheChannelGoesIsReadAloud() {
        showAll()
        startMoving()
        compose.onNode(hasContentDescription("Hexa, 1 sur 3")).assertExists()
        press(Key.DirectionDown)
        compose.onNode(hasContentDescription("Hexa, 2 sur 3")).assertExists()
        press(Key.DirectionCenter)
        compose.onNode(hasContentDescription("11 Hexa")).assertExists()
    }

    private companion object {
        const val HELP = "Haut et bas : déplacer la chaîne · OK : valider · Retour : annuler"
        const val GROUP_HELP = "Haut et bas : déplacer le groupe · OK : valider · Retour : annuler"
        val COUNTRIES = listOf("Belgique", "France", "Hongrie")
        val NAMES = COUNTRIES + listOf("Hexa", "Stade", "Rive", "Duna")

        /** In pixels, before the programmes. */
        const val CHANNELS_END = 560f
    }
}
