package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.live.BANNER_TAG
import io.github.zimbrel.qorvel.tv.live.NUMBER_ENTRY_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import org.junit.Test

/**
 * Whether the profile in use is shown the numbers of the channels, over the whole app; it is not by default. The other languages have the
 * same texts ([io.github.zimbrel.qorvel.tv.ui.text.ResourcesParityTest]). Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class NumbersSettingTest : ProfilesAppTest() {

    private fun toEntry() {
        openSettings("Guide et liste")
        press(Remote.RIGHT)
        repeat(14) { if (compose.onAllNodes(isFocused() and hasText(ENTRY)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus(ENTRY)
    }

    private fun awaitValue(value: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(ENTRY) and hasText(value), TIMEOUT_MS)

    /** The number of the channel under the remote, in the list then in the banner of the live. */
    private fun assertNumbers(shown: Boolean) {
        val numbered = if (shown) hasText("1") else !hasText("1")
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Delta") and numbered, TIMEOUT_MS)
        press(Remote.OK, Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(BANNER_TAG), TIMEOUT_MS)
        val inBanner = compose.onAllNodes(hasText("1") and hasAnyAncestor(hasTestTag(BANNER_TAG))).fetchSemanticsNodes().size
        check(inBanner == if (shown) 1 else 0) { "$inBanner in the banner, shown: $shown" }
    }

    private fun toTheList() {
        leaveLive(compose, ::back)
        press(Remote.RIGHT)
        awaitCursor("Delta")
    }

    @Test
    fun theNumbersShowWhereTheProfileWantsThemAndOneTypedWorksEitherWay() {
        graph = app.start()
        showPortal()
        assertNumbers(shown = false)
        toTheList()
        toEntry()
        awaitValue("Masqués")
        compose.onNode(hasText("Dans la liste, le guide et la recherche, pour ce profil. Taper un numéro à la télécommande marche toujours.")).assertExists()

        press(Remote.OK)
        awaitValue("Affichés")
        leaveSettings("Guide et liste")
        assertNumbers(shown = true)

        toTheList()
        toEntry()
        press(Remote.OK)
        awaitValue("Masqués")
        leaveSettings("Guide et liste")
        assertNumbers(shown = false)

        compose.onNode(isFocused()).performKeyInput { pressKey(Key(RemoteKeys.DIGITS[2])) }
        compose.waitUntilExactlyOneExists(hasTestTag(NUMBER_ENTRY_TAG) and hasText("2") and hasText("Epsilon"), TIMEOUT_MS)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Epsilon", ignoreCase = true) and hasAnyAncestor(hasTestTag(BANNER_TAG))).fetchSemanticsNodes().isNotEmpty() }
    }

    private companion object {
        const val ENTRY = "Numéros des chaînes"
    }
}
