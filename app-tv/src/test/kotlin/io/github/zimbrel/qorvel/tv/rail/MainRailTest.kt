package io.github.zimbrel.qorvel.tv.rail

import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The rail alone and its pages, with the remote: what each press leads to, and that it leads there once. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class MainRailTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var activity: ComponentActivity
    private val led = mutableListOf<String>()

    private fun show(on: RailEntry = RailEntry.TV, direction: LayoutDirection = LayoutDirection.Ltr) = content(direction) {
        MainRail(on, "Léa", RenderLevel.STANDARD, onOpen = { led += it.name }, onScreen = { led += "screen" }, onQuit = { led += "quit" })
    }

    private fun content(direction: LayoutDirection, shown: @Composable () -> Unit) {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            InterfaceLanguage("fr") { QorvelTheme { CompositionLocalProvider(LocalLayoutDirection provides direction) { shown() } } }
        }
        compose.waitForIdle()
    }

    private fun press(key: Key, millis: Long = 50) = press(listOf(key), millis)

    private fun press(keys: List<Key>, millis: Long = 50) = keys.forEach { key ->
        focused().performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    /** The screens shown before are still there. */
    private fun focused() = compose.onAllNodes(isFocused()).onLast()

    private fun spoken() = focused().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()

    private fun assertLed(vararg expected: String) {
        assertEquals(expected.toList(), led)
        led.clear()
    }

    @Test
    fun theEntriesAreInTheirOrderAndGoRound() {
        show()
        val read = List(7) { spoken().also { press(Key.DirectionDown) } }
        assertEquals(
            listOf("TV, 1 sur 6", "Films, 2 sur 6", "Séries, 3 sur 6", "Rechercher, 4 sur 6", "Profil, Léa, 5 sur 6", "Réglages, 6 sur 6", "TV, 1 sur 6"),
            read,
        )
        press(listOf(Key.DirectionUp, Key.DirectionUp))
        assertEquals("Réglages, 6 sur 6", spoken())
        assertLed()
    }

    /** An entry that is not there is neither counted nor stopped on. */
    @Test
    fun withoutTheMoviesTheOthersFollowEachOther() {
        content(LayoutDirection.Ltr) {
            MainRail(RailEntry.TV, "Léa", RenderLevel.STANDARD, onOpen = { led += it.name }, onScreen = {}, onQuit = {}, entries = RailEntry.entries - RailEntry.MOVIES)
        }
        val read = List(6) { spoken().also { press(Key.DirectionDown) } }
        assertEquals(listOf("TV, 1 sur 5", "Séries, 2 sur 5", "Rechercher, 3 sur 5", "Profil, Léa, 4 sur 5", "Réglages, 5 sur 5", "TV, 1 sur 5"), read)
        press(Key.DirectionCenter)
        assertLed("SERIES")
    }

    /** Held, a key goes through them quickly: it stops at the end, where one more press goes round. */
    @Test
    fun heldTheArrowsStopAtTheEnds() {
        show(on = RailEntry.MOVIES)
        press(Key.DirectionDown, millis = 2_000)
        assertEquals("Réglages, 6 sur 6", spoken())
        press(Key.DirectionUp, millis = 2_000)
        assertEquals("TV, 1 sur 6", spoken())
        press(Key.DirectionUp)
        assertEquals("Réglages, 6 sur 6", spoken())
    }

    @Test
    fun itOpensOnTheEntryOfTheScreenUnderItWhichStaysMarked() {
        show(on = RailEntry.SEARCH)
        assertEquals("Rechercher, 4 sur 6", spoken())
        press(Key.DirectionDown)
        compose.onNode(isSelected()).assert(hasContentDescription("Rechercher, 4 sur 6"))
        assertEquals("Profil, Léa, 5 sur 6", spoken())
    }

    @Test
    fun eachKeyLeadsOnceHoweverLongItIsHeld() {
        for (millis in listOf(50L, 1_500L)) {
            show()
            press(Key.DirectionUp)
            press(Key.DirectionCenter, millis = millis)
            assertLed("SETTINGS")
            press(Key.DirectionRight, millis = millis)
            assertLed("screen")
            press(Key.DirectionLeft, millis = millis)
            assertLed("quit")
            press(Key.Back)
            assertLed("quit")
        }
    }

    /** The key that opened the rail is still down: what is left of its press does nothing in it. */
    @Test
    fun theRestOfAPressThatBeganElsewhereDoesNothing() {
        show()
        listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter, Key.DirectionDown).forEach { key ->
            compose.runOnIdle {
                val at = SystemClock.uptimeMillis()
                val code = key.nativeKeyCode
                for (repeat in 1..5) activity.window.decorView.dispatchKeyEvent(KeyEvent(at, at + 400 + 50 * repeat, KeyEvent.ACTION_DOWN, code, repeat))
                activity.window.decorView.dispatchKeyEvent(KeyEvent(at, at + 700, KeyEvent.ACTION_UP, code, 0))
            }
            compose.waitForIdle()
            assertLed()
            assertEquals("TV, 1 sur 6", spoken())
        }
    }

    /** The rail is on the right: the arrow that points there leaves, the other one gives the screen back; the help names them so. */
    @Test
    fun rightToLeftTheArrowsAreSwapped() {
        show(direction = LayoutDirection.Rtl)
        compose.onNodeWithText("OK : ouvrir · Droite : quitter · Gauche : revenir à l’écran").assertIsDisplayed()
        press(Key.DirectionLeft)
        assertLed("screen")
        press(Key.DirectionRight)
        assertLed("quit")
    }

    /** What reads the screen moves the focus and presses by itself. */
    @Test
    fun anEntryIsReachedAndPressedWithoutTheRemote() {
        show()
        val settings = compose.onNode(hasContentDescription("Réglages, 6 sur 6"))
        settings.performSemanticsAction(SemanticsActions.RequestFocus)
        settings.assertIsFocused()
        settings.performSemanticsAction(SemanticsActions.OnClick)
        assertLed("SETTINGS")
        press(Key.DirectionUp)
        assertEquals("Profil, Léa, 5 sur 6", spoken())
    }

    @Test
    fun aPageToComeSaysSoAndLeadsToTheRailAlone() {
        for ((direction, edge, other, name) in listOf(Way(LayoutDirection.Ltr, Key.DirectionLeft, Key.DirectionRight, "Gauche"), Way(LayoutDirection.Rtl, Key.DirectionRight, Key.DirectionLeft, "Droite"))) {
            content(direction) { SoonScreen(onTop = { led += "top" }) }
            focused().assert(hasText("Les séries arrivent dans une prochaine version."))
            compose.onAllNodesWithText("$name ou Retour : menu principal").onLast().assertIsDisplayed()
            press(listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionCenter, other))
            assertLed()
            press(edge, millis = 1_500)
            assertLed("top")
            press(Key.Back)
            assertLed("top")
        }
    }

    /** Under the rail, a page gives the remote up, and takes it again as the rail goes. */
    @Test
    fun aPageUnderTheRailTakesTheRemoteAgain() {
        var hasRemote by mutableStateOf(true)
        content(LayoutDirection.Ltr) {
            SoonScreen(onTop = { hasRemote = false }, hasRemote = hasRemote)
            if (!hasRemote) MainRail(RailEntry.SERIES, "Léa", RenderLevel.LIGHT, onOpen = {}, onScreen = { hasRemote = true }, onQuit = {})
        }
        press(Key.DirectionLeft)
        assertEquals("Séries, 3 sur 6", spoken())
        press(Key.DirectionRight)
        compose.onNodeWithTag(RAIL_TAG).assertDoesNotExist()
        focused().assert(hasText("Séries"))
    }

    private data class Way(val direction: LayoutDirection, val edge: Key, val other: Key, val name: String)
}
