package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.profile.Pin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The interface of the device in the settings of the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class InterfaceSettingTogetherTest : OpenedAppTest() {
    private fun press(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun openInterfaces() {
        goTo("Settings")
        press("Appearance")
        waitFor("what automatic gives") { "Automatic (Phone and tablet)" in words() }
        press("Interface")
        waitFor("the page") { "For the remote, from a distance." in words() }
    }

    @Test
    fun theOneInPlaceIsNotAskedForAndAnotherOneIs() {
        watch()
        openInterfaces()
        press("Automatic")
        moment()
        assertEquals(emptyList<AppInterface?>(), application.chosen)
        press("For the remote, from a distance.")
        waitFor("it is asked for") { application.chosen == listOf(AppInterface.TV) }
    }

    @Test
    fun aChildIsAskedForThePinBeforeAnythingChanges() {
        runBlocking {
            val viewers = graph.data.viewers
            assertTrue(viewers.source.create("Tim", checkNotNull(Pin.of("1379")), null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await())
        }
        watch()
        openInterfaces()
        press("For the remote, from a distance.")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        moment()
        assertEquals("nothing changes before it", emptyList<AppInterface?>(), application.chosen)
        typePin("1379")
        waitFor("it is made") { application.chosen == listOf(AppInterface.TV) }
    }
}
