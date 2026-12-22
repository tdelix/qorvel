package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentDialog
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TITLE_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.menu.SHORT_MENU_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/** The short menu with the remote alone, over the whole app. */
@OptIn(ExperimentalTestApi::class)
class ShortMenuTest : ProfilesAppTest() {

    private fun openShortMenu() {
        isMenuShort = true
        graph = app.start()
        showPortal()
        awaitFocus("Regarder")
    }

    /** From a channel of the list to its group, then out of the list. */
    private fun backFromTheChannel() = leaveTheListForTheShortMenu(compose) { back() }

    private fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    /** Nothing of the app sets the flag yet. */
    @Test
    fun theListIsTheMenuByDefault() {
        graph = app.start()
        showPortal()
        compose.onNode(hasTestTag(SHORT_MENU_TAG)).assertDoesNotExist()
        leaveTheList(compose) { back() }
        awaitTag(QUIT_DIALOG_TAG)
        compose.onNode(hasTestTag(SHORT_MENU_TAG)).assertDoesNotExist()
    }

    @Test
    fun theShortMenuLeadsToTheListAndBack() {
        openShortMenu()
        listOf("Guide", "Rechercher", "Profils").forEach {
            press(Remote.DOWN)
            awaitFocus(it)
        }
        press(Remote.DOWN)
        awaitFocus("Profils")
        compose.onNode(hasText("Réglages")).assertDoesNotExist()
        press(Remote.UP, Remote.UP, Remote.UP, Remote.OK)
        awaitCursor("Delta")
        backFromTheChannel()
        awaitFocus("Regarder")

        // What plays has the list under it, and the menu once nothing plays.
        press(Remote.OK)
        awaitCursor("Delta")
        watchFullScreen { press(Remote.OK) }
        awaitTag(PLAYER_TAG)
        press(Remote.LEFT)
        awaitCursor("Delta")
        backFromTheChannel()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(INSET_TAG)).fetchSemanticsNodes().isEmpty() }
        compose.onNode(hasTestTag(PLAYER_TAG)).assertExists()
        compose.onNode(hasTestTag(SHORT_MENU_TAG)).assertDoesNotExist()
        repeat(2) { back() }
        awaitCursor("Delta")
        backFromTheChannel()
        awaitFocus("Regarder")
    }

    /** On its channel and by the ranking chosen in the settings, the remote having gone by the groups to leave it. */
    @Test
    fun theListOpensAgainAsItWasLeft() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        // The settings are not reached from the short menu: the ranking is chosen before it.
        rankBy("Thème")
        awaitCursor("Delta")
        close()

        isMenuShort = true
        graph = app.start(key)
        show()
        awaitFocus("Regarder")
        press(Remote.OK)
        awaitCursor("Delta")
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        backFromTheChannel()
        awaitFocus("Regarder")
        press(Remote.OK)
        awaitCursor("Epsilon")
        press(Remote.LEFT)
        awaitCursor("Infos")
    }

    @Test
    fun theShortMenuLeadsToTheGuideAndBackOnItsEntry() {
        openShortMenu()
        press(Remote.DOWN, Remote.OK)
        awaitTag(GUIDE_TAG)
        compose.onNode(hasTestTag(SHORT_MENU_TAG)).assertDoesNotExist()
        // To its groups, then out.
        repeat(2) { back() }
        awaitFocus("Guide")
    }

    /** Watched on the whole screen from the guide the menu led to, a channel has nothing over it: the menu went with the guide. */
    @Test
    fun aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu() {
        openShortMenu()
        press(Remote.DOWN, Remote.OK)
        // Read, and not only open: until then nothing is under the remote, and the key pressed is lost.
        compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_TITLE_TAG) and hasText("Delta"), TIMEOUT_MS)
        press(Remote.OK)
        awaitTag(PLAYER_TAG)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(GUIDE_TAG)).fetchSemanticsNodes().isEmpty() }
        compose.onNode(hasTestTag(SHORT_MENU_TAG)).assertDoesNotExist()
        compose.onNode(hasTestTag(PLAYER_TAG)).assertIsFocused()
    }

    @Test
    fun theShortMenuLeadsToTheSearchAndBackOnItsEntry() {
        openShortMenu()
        press(Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitTag(SEARCH_TAG)
        back()
        awaitFocus("Rechercher")
    }

    @Test
    fun theShortMenuChangesTheProfile() {
        openShortMenu()
        val second = create("Léa")
        press(Remote.DOWN, Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitFocus("Profil principal")
        compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        awaitNoDialog()
        awaitFocus("Profils")
        press(Remote.OK)
        awaitFocus("Profil principal")
        press(Remote.DOWN)
        awaitFocus("Léa")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == second }
        // The screens of the new profile open as the first ones did.
        awaitFocus("Regarder")
        assertEquals(second, inUse())
    }

    /** As from the list: Back asks to leave the app, a child's profile without its PIN. */
    @Test
    fun theShortMenuAsksToLeaveTheApp() {
        isMenuShort = true
        graph = app.start()
        val child = child()
        runBlocking { graph.useProfile(child).await() }
        showPortal()
        awaitFocus("Regarder")
        back()
        awaitTag(QUIT_DIALOG_TAG)
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        awaitNoDialog()
        awaitFocus("Regarder")
    }

    @Test
    fun again01() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again02() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again03() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again04() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again05() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again06() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again07() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again08() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again09() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again10() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again11() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again12() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again13() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again14() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again15() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again16() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again17() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again18() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again19() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()

    @Test
    fun again20() = aChannelOnTheWholeScreenFromTheGuideOfTheMenuIsNotUnderTheMenu()
}
