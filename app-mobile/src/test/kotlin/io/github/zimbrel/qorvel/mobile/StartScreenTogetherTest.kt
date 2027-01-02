package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.device.ResumeStore
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.device.StartScreenStore
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.ui.live.Touch
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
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
import org.robolectric.shadows.ShadowSystemClock

/** What the app opens on, and comes back to after a while, as it was chosen for this device. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class StartScreenTogetherTest : OpenedAppTest() {
    override suspend fun SourceRegistry.addList(): String {
        val replays = """catchup="default" catchup-days="3" catchup-source="http://stream.invalid/replay/{utc}.ts""""
        val lines = listOf("News" to "Alpha", "News" to "Mike", "News" to "Oscar", "Adult XXX" to "Zulu XXX").withIndex()
        server.enqueue(MockResponse.Builder().body(lines.joinToString("\n", "#EXTM3U\n") { (at, it) -> "#EXTINF:-1 $replays group-title=\"${it.first}\",${it.second}\nhttp://stream.invalid/${at + 1}" }).build())
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
    }

    private val channels: List<Channel> by lazy { runBlocking { graph.data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!.groups.first().channels } }

    private fun choose(screen: StartScreen?) = assertEquals(SettingEnd.DONE, runBlocking { graph.data.chooseStartScreen(screen).await() })

    private fun kept(key: String) = runBlocking { DeviceSettingStore(graph.data.database.await(), Clock.System).get(key) }

    private fun plays(address: String) = application.engines.isNotEmpty() && engine.state.value == PlaybackState.Playing && engine.item?.url == "http://stream.invalid/$address"

    private fun watches(at: Int) {
        graph.watch(channels[at], channels)
        waitFor("it plays") { plays("${at + 1}") }
    }

    private fun isOn(entry: String) = compose.onAllNodes(hasText(entry) and isSelected()).fetchSemanticsNodes().isNotEmpty()

    /** Behind another app for [minutes], and back. */
    private fun away(minutes: Long) {
        controller.pause().stop()
        ShadowSystemClock.advanceBy(minutes, TimeUnit.MINUTES)
        controller.restart().resume()
        compose.waitForIdle()
    }

    /** The app was closed by the system, and is opened: nothing plays, for as long as it takes. */
    private fun opensSilent(what: String, condition: () -> Boolean) {
        val engines = application.engines.size
        openOnceKilled()
        waitFor(what, condition)
        moment()
        assertEquals("nothing plays", engines, application.engines.size)
        assertNull(graph.live.session)
    }

    @Test
    fun withoutAChoiceNothingChanges() {
        watch()
        watches(1)
        keepsAsWatched(channels[1])
        goTo("Guide")
        away(minutes = 60)
        waitFor("the guide, as it was left") { isOn("Guide") }
        goTo("TV")
        waitFor("the channel, as it was left") { plays("2") }
        openOnceKilled()
        waitFor("the last channel") { isOn("TV") && plays("2") }
        assertNull("nothing is chosen for the viewer", kept(StartScreenStore.SETTING_KEY))
        assertNull("nor is where he was kept", kept(ResumeStore.SETTING_KEY))
    }

    @Test
    fun theListOpensWithNothingPlayingUntilAChannelIsTouched() {
        choose(StartScreen.LIST)
        open()
        waitFor("the list") { GROUP in words() }
        moment()
        assertEquals("nothing plays", 0, application.engines.size)
        compose.onAllNodes(hasText(GROUP)).onFirst().performClick()
        waitFor("its channels") { "Mike" in words() }
        compose.onAllNodes(hasText("Mike")).onFirst().performClick()
        waitFor("the one that is touched") { plays("2") }
        assertEquals("no other was opened before it", 1 to 1, application.engines.size to engine.preparations)

        opensSilent("the list again") { isOn("TV") && GROUP in words() }
    }

    @Test
    fun theGuideOpensOnTheLineOfTheLastChannelWithNothingPlaying() {
        watch()
        watches(2)
        keepsAsWatched(channels[2])
        choose(StartScreen.GUIDE)
        opensSilent("the guide") { isOn("Guide") && words().any { it.startsWith("Group, ") } }
        goTo("TV")
        moment()
        assertNull("the list is there, nothing plays", graph.live.session)
        waitFor("the list") { GROUP in words() }
    }

    @Test
    fun theLastChannelIsGoneBackToAfterFiveMinutesAndNotBefore() {
        choose(StartScreen.LAST_CHANNEL)
        watch()
        watches(1)
        goTo("Guide")
        away(minutes = 4)
        moment()
        assertTrue("as it was left", isOn("Guide"))
        away(minutes = 5)
        waitFor("the channel") { isOn("TV") && plays("2") }
    }

    /** As a parent does, on this device or on another one. */
    private fun hide(channel: Channel) = assertEquals(GestureEnd.Done, runBlocking { graph.data.organize(OrganizeGesture.HideChannel(channel)).await() })

    private fun assertDoesNotComeBack(minutes: Long) {
        val engines = application.engines.size
        away(minutes)
        waitFor("the list") { isOn("TV") && GROUP in words() }
        moment()
        assertEquals("nothing is asked for", engines, application.engines.size)
        assertNull(graph.live.session)
    }

    @Test
    fun aChannelHiddenMeanwhileDoesNotComeBackThoughNothingIsChosen() {
        watch()
        watches(1)
        hide(channels[1])
        moment()
        assertTrue("it plays on until it is left", plays("2"))
        assertDoesNotComeBack(minutes = 1)
        watches(2)
        assertTrue("another one plays as ever", plays("3"))
    }

    /** The list with nothing playing, the channel that played being hidden since. */
    private fun quietOnceHidden() {
        watches(1)
        hide(channels[1])
        moment()
        assertDoesNotComeBack(minutes = 1)
    }

    /** It is hidden for the one who watched, not for the next one. */
    @Test
    fun anotherProfileComesBackToItsOwnLastChannelAfterOneWasHidden() {
        val viewers = graph.data.viewers
        assertTrue(runBlocking { viewers.source.create("Sam", null, null).await().isMade })
        val main = viewers.current.value!!.profile.id
        val other = runBlocking { viewers.all.first { it.size == 2 } }.single { it.id != main }.id
        watch()
        watches(2)
        keepsAsWatched(channels[2])
        val engines = application.engines.size
        runBlocking { assertTrue(viewers.use(other).await()) }
        waitFor("the first channel, for the other one") { application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        quietOnceHidden()

        runBlocking { assertTrue(viewers.use(main).await()) }

        waitFor("its own") { plays("3") }
    }

    @Test
    fun openedAgainWithoutAChoiceAChannelPlaysThoughOneWasHiddenBefore() {
        watch()
        watches(2)
        keepsAsWatched(channels[2])
        quietOnceHidden()

        controller.pause().stop().destroy()
        open()

        waitFor("the one before") { plays("3") }
    }

    @Test
    fun aChannelPlaysAgainOnceNoScreenIsChosenAnyMore() {
        choose(StartScreen.LIST)
        open()
        waitFor("the list") { GROUP in words() }
        moment()
        assertEquals("nothing plays", 0, application.engines.size)
        choose(null)
        waitFor("a channel") { application.engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
    }

    @Test
    fun theLastChannelHiddenMeanwhileDoesNotComeBack() {
        choose(StartScreen.LAST_CHANNEL)
        watch()
        watches(1)
        hide(channels[1])
        moment()
        assertDoesNotComeBack(minutes = 5)
    }

    @Test
    fun whereTheViewerWasIsNoChannelHiddenSince() {
        choose(StartScreen.WHERE_I_WAS)
        watch()
        watches(1)
        waitFor("it is known to be an ordinary one") { graph.mayStayOver.value == channels[1] }
        moment()
        killed()
        hide(channels[1])
        val engines = application.engines.size
        open()
        waitFor("the list") { isOn("TV") && GROUP in words() }
        moment()
        assertEquals("nothing is asked for", engines, application.engines.size)
    }

    @Test
    fun theLastChannelIsGoneBackToLiveThoughItWasPausedOrSeenAgain() {
        choose(StartScreen.LAST_CHANNEL)
        watch()
        watches(1)
        graph.live.session!!.togglePause()
        waitFor("paused") { engine.state.value == PlaybackState.Paused }
        away(minutes = 4)
        waitFor("as it was left") { graph.live.session?.state?.value?.paused == true }
        away(minutes = 5)
        waitFor("it plays") { plays("2") && graph.live.session?.state?.value?.paused == false }

        val start = Instant.fromEpochSeconds((Clock.System.now() - 3.hours).epochSeconds)
        graph.watch(channels[1], LiveReplay(ReplaySlot(start, start + 60.minutes), null, 20.minutes), channels)
        waitFor("what was on") { engine.item?.url?.contains("/replay/") == true && engine.state.value == PlaybackState.Playing }
        away(minutes = 5)
        waitFor("the channel itself") { plays("2") && graph.live.session?.state?.value?.replay == null }
    }

    /** The system keeps the process of an app that was closed: opened again soon after, it opens all the same. Turned, it was not closed. */
    @Test
    fun itOpensOnWhatWasChosenInAProcessThatWasKeptToo() {
        choose(StartScreen.GUIDE)
        open()
        waitFor("the guide") { isOn("Guide") }
        goTo("TV")
        controller.recreate()
        moment()
        assertTrue("where it was", isOn("TV"))
        controller.pause().stop().destroy()
        open()
        waitFor("the guide") { isOn("Guide") && words().any { it.startsWith("Group, ") } }
    }

    @Test
    fun theGuideWithoutAnySourceLeadsToOne() {
        choose(StartScreen.GUIDE)
        runBlocking { graph.data.sources.await().run { all().forEach { delete(it.id) } } }
        open()
        waitFor("a way to add one") { isOn("Guide") && "Add a source" in words() }
    }

    @Test
    fun theListComesBackAfterFiveMinutesButNotOverTheSettings() {
        choose(StartScreen.LIST)
        open()
        waitFor("the list") { GROUP in words() }
        watches(1)
        away(minutes = 5)
        waitFor("the list") { GROUP in words() }
        moment()
        assertNull("nothing plays", graph.live.session)
        goTo("Settings")
        away(minutes = 5)
        moment()
        assertTrue("what was being set is not taken away", isOn("Settings"))
    }

    @Test
    fun whereTheViewerWasIsTheChannelInThePlaceItHad() {
        choose(StartScreen.WHERE_I_WAS)
        watch()
        watches(1)
        waitFor("it is known to be an ordinary one") { graph.mayStayOver.value == channels[1] }
        openGuide()
        moment()
        openOnceKilled()
        waitFor("the guide, over what played") { isOn("Guide") && plays("2") }

        goTo("TV")
        waitFor("the picture") { graph.live.session != null }
        graph.live.session!!.touched(Touch.ENTER_FULLSCREEN)
        moment()
        openOnceKilled()
        waitFor("the picture alone") { plays("2") && graph.live.session?.touch?.value?.fullscreen == true }
    }

    @Test
    fun aProgrammeSeenAgainGoesOnFromWhereItWas() {
        choose(StartScreen.WHERE_I_WAS)
        watch()
        val start = Instant.fromEpochSeconds((Clock.System.now() - 3.hours).epochSeconds)
        graph.watch(channels[1], LiveReplay(ReplaySlot(start, start + 60.minutes), null, 20.minutes), channels)
        waitFor("it plays") { engine.item?.url?.contains("/replay/") == true && engine.state.value == PlaybackState.Playing }
        waitFor("it is known to be an ordinary one") { graph.mayStayOver.value == channels[1] }
        openOnceKilled()
        waitFor("it goes on") { graph.live.session?.state?.value?.replay != null && engine.state.value == PlaybackState.Playing }
        val replay = graph.live.session!!.state.value.replay!!
        assertEquals(start to start + 60.minutes, replay.slot.start to replay.slot.end)
        assertTrue("from ${replay.startAt}", replay.startAt >= 20.minutes && replay.startAt < 22.minutes)
    }

    @Test
    fun whatThePinOpenedIsNeverKept() {
        choose(StartScreen.WHERE_I_WAS)
        watch()
        watches(1)
        waitFor("it is known to be an ordinary one") { graph.mayStayOver.value == channels[1] }
        moment()
        runBlocking { graph.data.viewers.showAdults(checkNotNull(graph.data.viewers.createPin(checkNotNull(Pin.of("1379"))).await())) }
        // The screens are made again, and what plays with them.
        waitFor("it plays among them") { application.engines.size == 2 && plays("2") }
        moment()
        val adult = runBlocking { graph.data.effectiveList(ListGrouping.PROVIDER).first { list -> list?.channels?.values?.any { it.name.startsWith("Zulu") } == true }!! }.channels.entries.first { it.value.name.startsWith("Zulu") }.key
        graph.watch(adult, listOf(adult))
        waitFor("it plays") { plays("4") }
        moment()
        assertFalse("${kept(ResumeStore.SETTING_KEY)}", kept(ResumeStore.SETTING_KEY).orEmpty().contains(adult.key))
        openOnceKilled()
        waitFor("the one before it") { plays("2") }
        assertFalse(kept(ResumeStore.SETTING_KEY).orEmpty().contains(adult.key))
    }

    @Test
    fun whatWasKeptGoesWithTheChoice() {
        choose(StartScreen.WHERE_I_WAS)
        watch()
        waitFor("it is kept") { !kept(ResumeStore.SETTING_KEY).isNullOrEmpty() }
        choose(StartScreen.LIST)
        waitFor("it is forgotten") { kept(ResumeStore.SETTING_KEY).isNullOrEmpty() }
    }

    @Test
    fun itIsChosenInTheSettingsAsOnTheTv() {
        watch()
        goTo("Settings")
        fun press(text: String) {
            waitFor(text) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(hasText(text)).onFirst().performClick()
            compose.waitForIdle()
        }
        press("Playback")
        press("Screen at start")
        waitFor("the choices") { listOf("Channel list", "Last channel watched", "Where I left off").all { it in words() } }
        fun isChosen(text: String) = compose.onAllNodes(hasText(text) and isSelected()).fetchSemanticsNodes().isNotEmpty()
        waitFor("what it does until something is chosen, and nothing else") { isChosen("As before") && !isChosen("Last channel watched") }
        press("Where I left off")
        waitFor("it is chosen") { kept(StartScreenStore.SETTING_KEY) == "where_i_was" && isChosen("Where I left off") }
        press("As before")
        waitFor("nothing is") { kept(StartScreenStore.SETTING_KEY) == null && isChosen("As before") }
    }

    private companion object {
        /** That of the channels no country is known of. */
        const val GROUP = "Unknown country"
    }
}
