package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.profile.Pin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The country and the theme of the channels, corrected from the settings. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class GroupFixesTogetherTest : OpenedAppTest() {
    override val providerGroup = "FR| News"

    private fun press(text: String, isPart: Boolean = false) {
        val asked = hasText(text, substring = isPart) and hasClickAction()
        waitFor(text) { compose.onAllNodes(asked).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(asked).performClick()
        compose.waitForIdle()
    }

    /** One that is further down a long list. */
    private fun pick(text: String) {
        waitFor("what there is to choose") { compose.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
        press(text)
    }

    /** The words on the screen, without the marks that set the names of the provider apart. */
    private fun said() = words().map { text -> text.filterNot { it in "\u2068\u2069" } }

    private fun openTheGroups() {
        awaitInTheMenu("Settings")
        goTo("Settings")
        press("Organise")
        press("Correct the groups")
        waitFor("the groups") { "By country" in words() && "France" in words() }
    }

    private fun placeOf(name: String) = runBlocking { graph.data.liveGroups(ListGrouping.PROVIDER).first { it != null } }!!.flatMap { it.channels }.first { it.name == name }.place

    @Test
    fun theCountryOfAChannelIsCorrectedThenLeftToTheApp() {
        watch()
        openTheGroups()
        press("France")
        press("News", isPart = true)
        press("Channel 2")
        press("Country")
        waitFor("nothing was chosen yet") { "Country of Channel 2" in said() && "Let QorveL choose" !in words() }
        pick("Germany")
        waitFor("it is told") { "Choice saved for Channel 2." in said() }
        waitFor("it is there") { placeOf("Channel 2")?.country == "DE" }
        assertEquals("the others stay", "FR", placeOf("Channel 1")?.country)

        // Back from the channels, then from the themes, to the countries.
        back()
        back()
        waitFor("its country is one of the groups") { "Germany" in words() }
        press("Germany")
        press("News", isPart = true)
        waitFor("what tells it") { words().any { "Germany: chosen by hand" in it } }
        press("Channel 2")
        press("Country")
        press("Let QorveL choose")
        waitFor("it is told") { "Choice removed for Channel 2." in said() }
        waitFor("it is back") { placeOf("Channel 2")?.country == "FR" }
        assertEquals("the channel that plays was left alone", 1, engine.preparations)
    }

    @Test
    fun aGroupOfTheProviderIsRenamedThenAllItsChannelsAreGivenATheme() {
        watch()
        openTheGroups()
        press("Provider")
        waitFor("as delivered") { providerGroup in words() }
        openMenuOf(providerGroup)
        press("Rename")
        waitFor("its name is asked for") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextReplacement("Evening")
        press("Save")
        waitFor("its new name") { "Evening" in words() }

        openMenuOf("Evening")
        waitFor("the one of the provider") { "Name given by the provider: $providerGroup" in said() }
        press("Theme")
        pick("Sport")
        waitFor("all have it") { (1..3).all { placeOf("Channel $it")?.theme == "sport" } }
        assertEquals("it is found again as it was looked at", GroupMode.PROVIDER, runBlocking { graph.data.groupMode() })

        openMenuOf("Evening")
        press("Rename")
        press("Original name")
        waitFor("the name of before") { providerGroup in words() }
    }

    /** It is the same for every profile: a child gives its PIN each time, and nothing changes without it. */
    @Test
    fun aChildGivesItsPin() {
        runBlocking {
            assertTrue(graph.data.viewers.source.create("Tim", checkNotNull(Pin.of("4826")), null).await().isMade)
            assertTrue(graph.data.viewers.use(graph.data.viewers.all.first().single { it.isChild }.id).await())
        }
        open()
        openTheGroups()
        press("France")
        press("News", isPart = true)
        press("Channel 2")
        press("Theme")
        pick("Sport")
        waitFor("its PIN is asked for") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("news", placeOf("Channel 2")?.theme)
        typePin("4826")
        waitFor("it is made") { placeOf("Channel 2")?.theme == "sport" }
    }
}
