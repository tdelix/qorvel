package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The profiles and their PINs, asked for by the screens of the app. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class PinsTogetherTest : OpenedAppTest() {
    private val viewers get() = graph.data.viewers

    override suspend fun SourceRegistry.addList(): String {
        val lines = listOf("News" to "Alpha", "News" to "Mike", "Adult XXX" to "Zulu XXX").withIndex()
        server.enqueue(MockResponse.Builder().body(lines.joinToString("\n", "#EXTM3U\n") { (at, it) -> "#EXTINF:-1 group-title=\"${it.first}\",${it.second}\nhttp://stream.invalid/$at" }).build())
        server.start()
        return add("Secret source", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
    }

    /** Everything written, the questions over the window included. */
    private fun everything(): String = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().joinToString("\n") {
        (it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } + it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()).joinToString(" ")
    }

    private fun shows(text: String) = text in everything()

    private fun press(text: String) {
        waitFor("$text to press") { compose.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(text) and hasClickAction()).onLast().performClick()
        compose.waitForIdle()
    }

    private fun openProfiles() {
        goTo("Settings")
        press("Profiles and sources")
        press("Profiles")
        waitFor("the profiles") { shows("Add a profile") }
    }

    /** Behind another app, and back. */
    private fun leaveAndComeBack() {
        controller.pause().stop()
        controller.restart().resume()
        compose.waitForIdle()
    }

    /** The app is opened on the profile of a child, whose PIN is [PIN]. */
    private fun watchAsAChild() {
        runBlocking {
            assertTrue(viewers.source.create("Tim", PIN, null).await().isMade)
            assertTrue(viewers.use(viewers.all.first().single { it.isChild }.id).await())
        }
        watch()
        waitFor("the list") { shows("Mike") }
    }

    @Test
    fun theAdultChannelsShowOnceThePinIsMadeThenGivenAndGoWithTheApp() {
        watch()
        waitFor("the list") { shows("Mike") }
        assertFalse(everything(), shows("Zulu"))
        openProfiles()
        press("Show the adult channels")
        waitFor("a PIN is made first") { shows("Make a PIN for this profile") }
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("1379")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("1379")
        press("Save")
        waitFor("they show") { viewers.current.value?.adults != null }
        goTo("TV")
        waitFor("they are listed") { shows("Zulu XXX") }

        leaveAndComeBack()
        assertNull(viewers.current.value?.adults)
        waitFor("the list") { shows("Mike") }
        moment()
        listOf("TV", "Guide", "Search").forEach { goTo(it); moment(); assertFalse("$it ${everything()}", shows("Zulu")) }

        openProfiles()
        press("Show the adult channels")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        typePin("2468")
        waitFor("a wrong one") { isAsked("That is not the PIN.") }
        assertNull(viewers.current.value?.adults)
        typePin("1379")
        waitFor("they show again") { viewers.current.value?.adults != null }
        openProfiles()
        press("Hide the adult channels")
        waitFor("hidden") { viewers.current.value?.adults == null }
    }

    /** Else its first one would be made freely, and would then give the other adult another one. */
    @Test
    fun anAdultWithoutAPinMakesItsFirstWithThatOfTheAdultWhoHasOne() {
        val kim = runBlocking {
            assertTrue(viewers.source.create("Kim", null, null).await().isMade)
            viewers.all.first { all -> all.any { it.name == "Kim" } }.single { it.name == "Kim" }.id.also { assertTrue(viewers.source.setPin(it, PIN, emptyList()).await()) }
        }
        watch()
        openProfiles()
        press("Show the adult channels")
        waitFor("that of the other one is asked for") { isAsked("PIN of “Kim”") }
        assertNull(runBlocking { viewers.createPin(checkNotNull(Pin.of("2468"))).await() })
        assertFalse(runBlocking { viewers.source.setPin(kim, checkNotNull(Pin.of("2468")), emptyList()).await() })
        typePin("1379")
        waitFor("its own is made then") { shows("Make a PIN for this profile") }
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("2468")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("2468")
        press("Save")
        waitFor("they show") { viewers.current.value?.adults != null }
        assertTrue(checkNotNull(viewers.current.value).profile.hasPin)
    }

    /** Typed or not, the question goes with the app: whoever comes back may be the child. */
    @Test
    fun aQuestionLeftOpenIsGoneOnceTheAppIsBack() {
        runBlocking { checkNotNull(viewers.createPin(PIN).await()) }
        watch()
        openProfiles()
        press("Show the adult channels")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        compose.onNode(hasSetTextAction()).performTextInput("1379")
        leaveAndComeBack()
        moment()
        assertFalse(everything(), isAsked("The PIN of this profile"))
        assertNull(viewers.current.value?.adults)
    }

    /** As for one channel: a child hides, and shows again with the PIN alone. */
    @Test
    fun whatAChildHidTogetherComesBackWithItsPin() {
        watchAsAChild()
        openMenuOf("Mike")
        press("Select several")
        waitFor("it is ticked") { shows("1 channel ticked") }
        compose.onNode(hasContentDescription("Hide") and hasClickAction()).performClick()
        waitFor("it is gone") { shows("Channel hidden") && !shows("Actions for \u2068Mike") && !shows("Actions for Mike") }
        press("Undo")
        waitFor("the PIN is asked for") { isAsked("The PIN of this profile") }
        typePin("1379")
        waitFor("it is back") { shows("Undone") && shows("Mike") }
    }

    /** There is no vault here. */
    @Test
    fun aChildWhosePinIsForgottenIsOfferedNoWords() {
        watchAsAChild()
        openProfiles()
        press("Main profile")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        press("Forgotten?")
        waitFor("what is left") { shows("erase the data of the app") }
        assertFalse(everything(), shows("24 words"))
    }

    @Test
    fun theSourcesOfAChildAreBehindItsPin() {
        watchAsAChild()
        goTo("Settings")
        waitFor("the settings") { shows("Profiles") }
        assertFalse(everything(), shows("Secret source"))
        press("Profiles and sources")
        press("Sources and guides")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        assertFalse(everything(), shows("Secret source"))
        press("Cancel")
        moment()
        assertFalse(everything(), shows("Secret source"))
        press("Sources and guides")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        typePin("1379")
        waitFor("the sources") { shows("Secret source") }
        leaveAndComeBack()
        waitFor("the settings") { shows("Profiles") }
        assertFalse(everything(), shows("Secret source"))
    }

    /** The PIN is still being looked at as the app is left: it is found right once nobody waits for it any more. */
    @Test
    fun aPinFoundRightOnceTheAppIsLeftOpensNoSources() {
        watchAsAChild()
        goTo("Settings")
        press("Profiles and sources")
        press("Sources and guides")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        compose.onNode(hasSetTextAction()).performTextInput("1379")
        compose.mainClock.autoAdvance = false
        compose.onNode(hasText("OK") and hasClickAction()).performClick()
        controller.pause().stop()
        moment()
        controller.restart().resume()
        compose.mainClock.autoAdvance = true
        waitFor("the settings") { shows("Profiles") }
        moment()
        assertFalse(everything(), shows("Secret source"))
    }

    @Test
    fun aSettingOfTheDeviceIsNotChangedByAChildWithoutThePin() {
        watchAsAChild()
        goTo("Settings")
        press("Playback")
        press("Automatic stop")
        waitFor("they are read") { shows("4 h") }
        fun never() = runBlocking { graph.data.idleStop().first() } == null
        fun chooseNever() = compose.onNode(hasText("Off") and isSelectable()).performClick()
        chooseNever()
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        press("Cancel")
        moment()
        assertFalse(never())
        assertFalse("given up is no failure: ${everything()}", shows("Nothing was saved"))
        chooseNever()
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        leaveAndComeBack()
        waitFor("the question went with the app") { !isAsked("The PIN of this profile") }
        assertFalse(never())
        chooseNever()
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        typePin("1379")
        waitFor("it is changed") { never() }
    }

    @Test
    fun whatAChildHidesComesBackWithThePin() {
        watchAsAChild()
        openMenuOf("Mike")
        compose.onNode(hasText("Hide", substring = true) and hasText("Mike", substring = true)).performClick()
        waitFor("it is gone") { shows("Channel hidden") }
        press("Undo")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        typePin("1379")
        waitFor("it is back") { shows("Undone") }
    }

    @Test
    fun aChildIsOfferedNoAdultChannelAndLeavesWithItsPin() {
        watchAsAChild()
        openProfiles()
        assertFalse(everything(), shows("adult channels"))
        press("Main profile")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        assertTrue(viewers.current.value!!.profile.isChild)
        typePin("1379")
        waitFor("the other profile") { !viewers.current.value!!.profile.isChild }
        goTo("TV")
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        assertNull(viewers.current.value?.adults)
    }

    /** The provider sent nothing else: that there are some is not said. */
    @Test
    fun nothingSaysThatAdultChannelsAreLeftOut() {
        watch()
        runBlocking { listOf("Alpha", "Mike").forEach { name -> graph.data.liveGroups().first { it != null }!!.flatMap { it.channels }.first { it.name == name } } }
        waitFor("the list") { shows("Mike") }
        moment()
        assertFalse(everything(), shows("adults"))
        assertEquals("", graph.live.names.values.filter { "Zulu" in it }.joinToString())
    }

    /** None of the three has a guide: the adult one is named with the PIN alone, the hidden one never. */
    @Test
    fun theChannelsToMatchWithTheGuideAreThoseTheViewerMaySee() {
        runBlocking {
            val data = graph.data
            val source = data.sources.await().all().single().id
            fun at(hours: Long) = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC).format(Instant.now().plusSeconds(hours * 3_600))
            // Without a programme, a guide is not taken.
            val content = """
                <?xml version="1.0" encoding="UTF-8"?>
                <tv>
                  <channel id="quebec.invalid"><display-name>Quebec Network</display-name></channel>
                  <programme start="${at(-1)}" stop="${at(1)}" channel="quebec.invalid"><title>Show</title></programme>
                </tv>
            """.trimIndent()
            server.enqueue(MockResponse.Builder().body(content).build())
            val guide = data.guides.await().add(server.url("/g.xml").toString())
            data.guides.await().link(source, guide, GuideOrigin.MANUAL)
            data.guideImporter.await().import(guide)
            val mike = Channel(source, data.channels.await().names(source).single { it.name == "Mike" }.key)
            data.overlayEditor.await().profile(data.profileId()).hide(data.effectiveLists.await().delivered(listOf(mike)).values.toList())
            checkNotNull(viewers.createPin(PIN).await())
        }
        watch()
        fun openGaps() {
            openGuide()
            waitFor("a line without a guide") { shows("No programme in the guide") }
            compose.onAllNodes(hasText("No programme in the guide")).onFirst().performClick()
            waitFor("the channels to match") { shows("Channels without a guide") }
        }
        // Of the data as well: Alpha is written below the screens too, as it plays.
        fun named() = runBlocking {
            val gaps = graph.data.guideGaps().first().unmatched
            val names = gaps.map { it.sourceId }.distinct().flatMap { graph.data.channelNames(it).entries }.associate { it.key to it.value.first }
            assertEquals(names.keys, gaps.map { it.key }.toSet())
            names.values.sorted()
        }
        openGaps()
        waitFor("the one that is shown") { shows("Alpha") }
        moment()
        assertFalse(everything(), shows("Zulu") || shows("Mike"))
        assertEquals(listOf("Alpha"), named())

        openProfiles()
        press("Show the adult channels")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        typePin("1379")
        waitFor("they show") { viewers.current.value?.adults != null }
        openGaps()
        waitFor("the adult one too") { shows("Zulu") }
        assertFalse(everything(), shows("Mike"))
        assertEquals(listOf("Alpha", "Zulu XXX"), named())

        leaveAndComeBack()
        openGaps()
        waitFor("the one that is shown") { shows("Alpha") }
        moment()
        assertFalse(everything(), shows("Zulu") || shows("Mike"))
        assertEquals(listOf("Alpha"), named())
    }

    private companion object {
        val PIN = checkNotNull(Pin.of("1379"))
    }
}
