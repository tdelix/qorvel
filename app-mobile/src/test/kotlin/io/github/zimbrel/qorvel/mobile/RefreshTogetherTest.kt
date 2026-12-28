package io.github.zimbrel.qorvel.mobile

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.organize.SameGesture
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The refreshes, late ones as the app opens and those the viewer asks for, beside the guide, the search and the small window. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class RefreshTogetherTest : OpenedAppTest() {
    private val downloads = AtomicInteger()

    /** What the downloads of the list wait for. */
    @Volatile
    private var gate = CountDownLatch(0)
    private lateinit var source: String

    /** Whether the list announces a guide, and how many times that one was asked for. */
    @Volatile
    private var announces = false
    private val guides = AtomicInteger()

    override suspend fun SourceRegistry.addList(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == "/b.m3u") return MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1 group-title=\"News\",Channel 1\nhttp://other.invalid/1").build()
                val isGuide = request.url.encodedPath == "/g.xml"
                (if (isGuide) guides else downloads).incrementAndGet()
                gate.await()
                if (isGuide) return MockResponse.Builder().body("<tv></tv>").build()
                val header = if (announces) "#EXTM3U url-tvg=\"${server.url("/g.xml")}\"\n" else "#EXTM3U\n"
                return MockResponse.Builder().body((1..3).joinToString("\n", header) { "#EXTINF:-1 group-title=\"News\",Channel $it\nhttp://stream.invalid/$it" }).build()
            }
        }
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())).also { source = it }
    }

    @After
    fun letGo() = gate.countDown()

    /** The app is opened on a list that is late, and that its provider is slow to give. */
    private fun openLate(): Long {
        application.ahead = 10.days
        gate = CountDownLatch(1)
        val opened = SystemClock.uptimeMillis()
        open()
        waitFor("the list is asked for, a channel too") { downloads.get() == 2 && application.engines.isNotEmpty() }
        moment()
        assertEquals("the channel waits", 0, application.engines.sumOf { it.preparations })
        return opened
    }

    private fun assertPlaysBeforeTheEndOfTheWait(opened: Long, url: String) {
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        assertTrue("well before the 8 seconds: ${SystemClock.uptimeMillis() - opened} ms", SystemClock.uptimeMillis() - opened < 7_500)
        assertEquals(url, engine.item?.url)
        assertEquals("one engine, one stream", 1 to 1, application.engines.size to engine.preparations)
    }

    /** The name and the address of the channel the app opens on, or of another one. */
    private fun channel(isFirst: Boolean): Pair<String, String> = runBlocking {
        val list = graph.data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!
        val first = graph.live.session!!.state.value.channel
        list.channels.entries.first { (it.key == first) == isFirst }.value.name.let { it to "http://stream.invalid/${it.last()}" }
    }

    @Test
    fun aChannelTouchedInTheGuidePlaysWithoutWaitingForWhatIsLate() {
        val opened = openLate()
        val (name, url) = channel(isFirst = true)
        openGuide()
        val cell = SemanticsMatcher("it plays the channel") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Watch" }
        waitFor("its line") { compose.onAllNodes(hasText(name, substring = true) and cell).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(name, substring = true) and cell).performClick()
        assertPlaysBeforeTheEndOfTheWait(opened, url)
    }

    @Test
    fun aChannelFoundPlaysWithoutWaitingForWhatIsLate() {
        val opened = openLate()
        val (name, url) = channel(isFirst = true)
        goTo("Search")
        waitFor("the field") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput(name)
        val found = hasText(name, substring = true) and hasClickAction() and !hasSetTextAction() and !hasText("Back", substring = true)
        waitFor("it is found") { passes(); compose.onAllNodes(found).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(found).performClick()
        assertPlaysBeforeTheEndOfTheWait(opened, url)
    }

    /** The wait is over without the list, which is still late: neither the small window nor a screen switched off for a moment starts another one. */
    @Test
    fun theWaitIsForTheOpeningOnly() {
        openLate()
        waitFor("it plays all the same") { application.engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
        gate.countDown()
        gate = CountDownLatch(1)
        waitFor("the picture is there") { opensByItself }
        val asked = downloads.get()

        goSmall()
        comeBack()
        moment()
        assertEquals("nothing is asked for again", asked, downloads.get())
        assertEquals("the stream went on", 1 to 1, application.engines.size to engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)

        controller.pause().stop()
        val back = SystemClock.uptimeMillis()
        controller.restart().resume()
        waitFor("it plays again") { application.engines.size == 2 && engine.state.value == PlaybackState.Playing }
        assertTrue("at once: ${SystemClock.uptimeMillis() - back} ms", SystemClock.uptimeMillis() - back < 5_000)
        assertEquals(1, engine.preparations)
        assertEquals(asked, downloads.get())
    }

    /** The screen goes dark over the small window, the list gets late, then the window is made large again: the channel plays, and what is late waits for the next opening. */
    @Test
    fun theSmallWindowMadeLargeAgainSpendsNoTurn() {
        watch()
        goSmall()
        controller.stop()
        application.ahead = 10.days
        controller.restart()
        waitFor("it plays again") { application.engines.size == 2 && engine.state.value == PlaybackState.Playing }
        comeBack()
        moment()
        moment()
        assertEquals("nothing is asked for beside what plays", 1, downloads.get())
        assertEquals("the stream went on", 1 to PlaybackState.Playing, engine.preparations to engine.state.value)

        controller.pause().stop()
        controller.restart().resume()
        waitFor("the list has its turn") { downloads.get() == 2 }
        waitFor("then the channel plays") { application.engines.size == 3 && engine.state.value == PlaybackState.Playing }
    }

    /** What takes the place of a channel its provider refused is known before the late list is there: that provider is not asked again. */
    @Test
    fun anotherSourceKeepsItsPlaceWhenTheAppComesBackToALateList() {
        runBlocking {
            val data = graph.data
            val second = data.sources.await().add("Travel", null, SourceSecrets.M3u(server.url("/b.m3u").toString()))
            data.importer.await().import(second)
            data.organize(SameGesture.Take(listOf(source, second).map { from -> Channel(from, data.channels.await().names(from).first { it.name == "Channel 1" }.key) }, "Channel 1")).await()
        }
        watch()
        engine.fail(PlaybackError.NETWORK, httpStatus = 403)
        waitFor("the other source plays") { engine.item?.url == "http://other.invalid/1" && engine.state.value == PlaybackState.Playing }

        controller.pause().stop()
        application.ahead = 10.days
        gate = CountDownLatch(1)
        controller.restart().resume()
        waitFor("the list has its turn") { downloads.get() == 2 }
        waitFor("it plays without the list") { application.engines.size == 2 && engine.state.value == PlaybackState.Playing }
        assertEquals("http://other.invalid/1", engine.item?.url)
        assertEquals(1, engine.preparations)
    }

    /** The viewer refreshes the source of what plays, [pictures] showing it: it stops for the download, then plays again, once. */
    private fun refreshes(where: String, pictures: Int) {
        val session = graph.live.session
        val before = engine.preparations
        val asked = downloads.get()
        gate = CountDownLatch(1)
        graph.data.sourceManager.refreshSource(source, null)
        waitFor("$where: the list is asked for") { downloads.get() == asked + 1 }
        assertEquals("$where: closed before", PlaybackState.Idle, engine.state.value)
        moment()
        assertEquals("$where: nothing opened meanwhile", before, engine.preparations)

        gate.countDown()
        waitFor("$where: it plays again") { engine.state.value == PlaybackState.Playing }
        moment()
        moment()
        assertEquals("$where: once", before + 1, engine.preparations)
        assertSame(session, graph.live.session)
        assertEquals("$where: engines", 1, application.engines.size)
        assertEquals("$where: pictures", pictures, surfaces.size)
        assertEquals("$where: downloads", asked + 1, downloads.get())
    }

    @Test
    fun aRefreshAskedForStopsTheChannelThenPlaysItOnceMoreWhateverTheScreen() {
        watch()
        openGuide()
        refreshes("guide", pictures = 1)
        goTo("Settings")
        refreshes("settings", pictures = 0)
    }

    /** The one the list announces, which the viewer takes: it comes from the same provider. */
    @Test
    fun aGuideTheViewerAcceptsStopsTheChannelForItsDownloadThenPlaysItAgain() {
        runBlocking {
            // Its guides were added once: one announced from now on is left to the viewer.
            graph.data.announcedGuides.await().addOnce(source)
            announces = true
            graph.data.importer.await().import(source)
        }
        watch()
        val offered = runBlocking { graph.data.sourceManager.offered(source) }.single()
        val before = engine.preparations
        assertEquals("only offered", 0, guides.get())
        gate = CountDownLatch(1)
        offered.accept(null, null)
        waitFor("the guide is asked for") { guides.get() == 1 }
        assertEquals("closed before", PlaybackState.Idle, engine.state.value)
        moment()
        assertEquals("nothing opened meanwhile", before, engine.preparations)

        gate.countDown()
        waitFor("it plays again") { engine.state.value == PlaybackState.Playing }
        moment()
        assertEquals("once", before + 1, engine.preparations)
    }

    @Test
    fun aRefreshAskedForDoesTheSameUnderTheSmallWindow() {
        watch()
        goSmall()
        refreshes("small window", pictures = 1)
        assertEquals("the picture alone", emptyList<String>(), words())
    }
}
