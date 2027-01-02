package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.input.key.Key
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.ui.live.Touch
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** What the app of the PC opens on, and comes back to after a while, as it was chosen for it. Over simulated engines and a fictive list. */
class DesktopStartScreenTest {
    private val server = MockWebServer()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } })
    private val engine get() = engines.last()
    private val live get() = window.session.playing.live
    private lateinit var channels: List<Channel>

    @AfterTest
    fun stop() {
        window.close()
        server.close()
    }

    /** The app is launched for the first time, on [choice] if one is made, and plays the second channel of its list. */
    private fun watch(choice: StartScreen?) {
        window.launch()
        server.enqueue(MockResponse.Builder().body(listOf("Alpha", "Mike", "Oscar").withIndex().joinToString("\n", "#EXTM3U\n") { (at, name) -> "#EXTINF:-1 group-title=\"News\",$name\nhttp://stream.invalid/${at + 1}" }).build())
        server.start()
        val data = window.session.data
        channels = runBlocking {
            withTimeout(60_000) {
                if (choice != null) assertEquals(SettingEnd.DONE, data.chooseStartScreen(choice).await())
                data.importer.await().import(data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())))
                data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!.groups.first().channels
            }
        }
        window.moment()
        window.onUi { window.session.playing.watch(channels[1], channels) }
        window.waitFor("it plays") { plays(2) }
        // Known to be one the PIN did not open.
        window.moment()
    }

    private fun plays(at: Int) = engine.state.value == PlaybackState.Playing && engine.item?.url == "http://stream.invalid/$at"

    /** The window is closed, and the app launched again: nothing of it plays, for as long as it takes. */
    private fun opensSilent(what: String, condition: () -> Boolean) {
        window.quit()
        val before = engines.size
        window.launch()
        window.waitFor(what, condition)
        window.moment()
        assertEquals(before, engines.size, "nothing plays")
        assertNull(live.session)
    }

    private fun minimised(time: Duration) {
        window.onUi { window.session.inFront(false) }
        window.ahead += time
        window.onUi { window.session.inFront(true) }
    }

    @Test
    fun withoutAChoiceItComesBackAsItWasLeft() {
        watch(choice = null)
        window.menu(1)
        window.waitFor("the guide") { window.shows("Ce soir") }
        minimised(60.minutes)
        window.moment()
        assertTrue(window.onUi { window.shows("Ce soir") }, "still the guide")
        window.quit()
        val before = engines.size
        window.launch()
        window.waitFor("a channel plays") { engines.size == before + 1 && engine.state.value == PlaybackState.Playing }
    }

    @Test
    fun itOpensOnTheListAndPlaysTheChannelThatIsClicked() {
        watch(StartScreen.LIST)
        opensSilent("the list") { window.shows("Pays inconnu") }
        window.capture("start-list-1280")
        window.click("Pays inconnu")
        window.click("Oscar")
        window.waitFor("the one that is clicked") { plays(3) }
    }

    @Test
    fun itOpensOnTheGuide() {
        watch(StartScreen.GUIDE)
        opensSilent("the guide") { window.shows("Ce soir") && window.shows("Mike") }
        window.capture("start-guide-1280")
    }

    @Test
    fun theLastChannelIsGoneBackToAfterFiveMinutesAndNotBefore() {
        watch(StartScreen.LAST_CHANNEL)
        window.menu(1)
        window.waitFor("the guide") { window.shows("Ce soir") }
        minimised(4.minutes)
        window.moment()
        assertTrue(window.onUi { window.shows("Ce soir") }, "as it was left")
        minimised(5.minutes)
        window.waitFor("the channel") { !window.shows("Ce soir") && plays(2) }
    }

    private fun hidden(choice: StartScreen?, time: Duration) {
        watch(choice)
        assertEquals(GestureEnd.Done, runBlocking { window.session.data.organize(OrganizeGesture.HideChannel(channels[1])).await() })
        window.moment()
        assertTrue(plays(2), "it plays on until it is left")
        val before = engines.size
        minimised(time)
        window.waitFor("the list") { window.shows("Pays inconnu") && live.session == null }
        window.moment()
        assertEquals(before, engines.size, "nothing is asked for")
    }

    @Test
    fun aChannelHiddenMeanwhileDoesNotComeBackThoughNothingIsChosen() = hidden(choice = null, 1.minutes)

    /** It is hidden for the one who watched, not for the next one. */
    @Test
    fun anotherProfilePlaysAChannelAfterOneWasHidden() {
        hidden(choice = null, 1.minutes)
        val viewers = window.session.data.viewers
        val before = engines.size
        runBlocking {
            assertTrue(viewers.source.create("Sam", null, null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.id != viewers.current.value!!.profile.id }.id).await())
        }
        window.waitFor("a channel of its list") { engines.size > before && engine.state.value == PlaybackState.Playing }
    }

    @Test
    fun theLastChannelHiddenMeanwhileDoesNotComeBack() = hidden(StartScreen.LAST_CHANNEL, 5.minutes)

    @Test
    fun theLastChannelIsGoneBackToLiveThoughItWasPaused() {
        watch(StartScreen.LAST_CHANNEL)
        window.onUi { live.session!!.togglePause() }
        window.waitFor("paused") { engine.state.value == PlaybackState.Paused }
        minimised(5.minutes)
        window.waitFor("it plays") { plays(2) && live.session?.state?.value?.paused == false }
    }

    @Test
    fun aKeyThatLeadsSomewhereGoesBeforeWhatWasChosen() {
        watch(StartScreen.LIST)
        // Between the return and the screen that was chosen.
        window.onUi { window.session.inFront(false) }
        window.ahead += 5.minutes
        window.onUi { window.session.inFront(true) }
        window.press(Key.G, 'g')
        window.waitFor("the guide") { window.shows("Ce soir") }
        window.moment()
        assertTrue(window.onUi { window.shows("Ce soir") }, "still the guide")
    }

    @Test
    fun theGuideWithoutAnySourceLeadsToOne() {
        window.launch()
        assertEquals(SettingEnd.DONE, runBlocking { window.session.data.chooseStartScreen(StartScreen.GUIDE).await() })
        window.quit()
        window.launch()
        window.waitFor("a way to add one") { window.shows("Ajouter une source") }
    }

    /** What the system says of the time since it started, its sleep included. */
    @Test
    fun theTimeSinceTheStartIsThatOfTheSystem() {
        val file = Files.createTempFile("uptime", null)
        try {
            Files.writeString(file, "350735.47 234388.90\n")
            assertEquals(350_735.47.seconds, sinceStart(file))
            Files.writeString(file, "?")
            assertTrue(sinceStart(file) > Duration.ZERO, "the clock of Java")
        } finally {
            Files.delete(file)
        }
        assertTrue(sinceStart(file) > Duration.ZERO, "another system")
    }

    @Test
    fun itOpensWhereItWasAsTheWindowWasClosed() {
        watch(StartScreen.WHERE_I_WAS)
        window.menu(1)
        window.waitFor("the guide") { window.shows("Ce soir") }
        window.quit()
        window.launch()
        window.waitFor("the guide, over what played") { window.shows("Ce soir") && plays(2) }
        window.menu(0)
        window.moment()
        window.onUi { live.session!!.touched(Touch.ENTER_FULLSCREEN) }
        window.quit()
        window.launch()
        window.waitFor("the picture alone") { plays(2) && live.session?.touch?.value?.fullscreen == true && window.isWhole }
    }

    @Test
    fun itIsChosenInTheSettings() {
        watch(choice = null)
        window.menu(5)
        window.click("Lecture")
        window.click("Écran au démarrage")
        window.waitFor("the choices") { window.shows("Là où j’en étais") }
        window.capture("settings-start-screen-1280")
        window.click("Là où j’en étais", last = true)
        window.waitFor("it is chosen") { runBlocking { window.session.data.startScreen().first() } == StartScreen.WHERE_I_WAS }
    }
}
