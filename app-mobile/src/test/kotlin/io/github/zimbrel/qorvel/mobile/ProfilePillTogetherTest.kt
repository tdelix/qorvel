package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The profile in use, at the top of the screens of the phone, and the way to another one in two touches. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class ProfilePillTogetherTest : OpenedAppTest() {
    private val viewers get() = graph.data.viewers
    private val inUse get() = checkNotNull(viewers.current.value).profile

    private fun create(name: String, childPin: Pin? = null) = runBlocking {
        assertTrue(viewers.source.create(name, childPin, null).await().isMade)
        viewers.all.first().single { it.name == name }.id
    }

    private fun hasPill() = compose.onAllNodes(hasContentDescription("Profile, ", substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun openThem() {
        waitFor("the pill") { hasPill() }
        compose.onNode(hasContentDescription("Profile, ", substring = true)).performClick()
        waitFor("the profiles") { isAsked("Manage profiles") }
    }

    private fun choose(name: String) {
        compose.onNode(hasText(name) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
    }

    @Test
    fun twoTouchesChangeTheProfileAndWhatPlayedStops() {
        create("Kim")
        watch()
        val before = engine
        openThem()
        choose("Kim")
        waitFor("Kim watches") { inUse.name == "Kim" }
        waitFor("its engine is released") { runCatching { before.stop() }.isFailure }
        waitFor("it plays for Kim") { engine !== before && engine.state.value == PlaybackState.Playing }
        assertFalse("the list is closed", isAsked("Manage profiles"))
        waitFor("the pill says so") { compose.onAllNodes(hasContentDescription("Profile, Kim")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theOneInUseIsKeptWithoutStoppingAnything() {
        create("Kim")
        watch()
        val before = engine
        openThem()
        choose("Main profile")
        waitFor("the list is closed") { !isAsked("Manage profiles") }
        moment()
        assertTrue(engine === before && engine.state.value == PlaybackState.Playing)
    }

    @Test
    fun aSingleProfileHasNoPillUntilThereAreTwo() {
        watch()
        moment()
        assertFalse(hasPill())
        create("Kim")
        waitFor("the pill") { hasPill() }
    }

    @Test
    fun theyAreManagedInTheSettingsFromAnyEntry() {
        create("Kim")
        watch()
        listOf("TV", "Settings").forEach {
            goTo(it)
            openThem()
            choose("Manage profiles")
            waitFor("their screen, from $it") { words().any { word -> word == "Add a profile" } }
        }
    }

    @Test
    fun aChildIsLeftWithItsPinAlone() {
        val child = create("Tim", PIN)
        runBlocking { assertTrue(viewers.use(child).await()) }
        watch()
        openThem()
        choose("Main profile")
        waitFor("its PIN") { isAsked("The PIN of this profile") }
        typePin("2468")
        waitFor("a wrong one") { isAsked("That is not the PIN.") }
        assertEquals(child, inUse.id)
        typePin("1379")
        waitFor("it is left") { inUse.id != child }
    }

    @Test
    fun nothingOfItIsInTheSmallWindow() {
        create("Kim")
        watch()
        waitFor("the pill, and the window may open") { hasPill() && opensByItself }
        goSmall()
        assertFalse(words().any { it.startsWith("Profile, ") })
    }

    private companion object {
        val PIN = checkNotNull(Pin.of("1379"))
    }
}
