package io.github.zimbrel.qorvel.mobile

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.WindowRecomposerFactory
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.VideoSize
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowApplication
import org.robolectric.shadows.ShadowLooper

/**
 * The app closed, by each way out: no stream, no request, no connection, and nothing the system would run for it; then what was cut is found
 * again. The process stays: Android keeps it as long as it likes. Fictive values only.
 */
@OptIn(InternalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class NothingRunsClosedTest : OpenedAppTest() {
    private val downloads = AtomicInteger()

    /** What the downloads of the list wait for. */
    @Volatile
    private var gate = CountDownLatch(0)
    private val panel = MockWebServer()
    private var ofTheRule: WindowRecomposerFactory? = null
    private lateinit var before: Set<Any>

    /** The screens follow the life of the activity as on a device: the rule of the tests has them go on as if it were always in front. */
    override fun beforeTheProcess() {
        ofTheRule = use(WindowRecomposerFactory.LifecycleAware)
        before = receivers()
    }

    /** The rule wants its own back, and only this says which it was; Kotlin does not see it. */
    private fun use(factory: WindowRecomposerFactory) =
        WindowRecomposerPolicy::class.java.getMethod("getAndSetFactory", WindowRecomposerFactory::class.java).invoke(WindowRecomposerPolicy, factory) as WindowRecomposerFactory

    override suspend fun SourceRegistry.addList(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                downloads.incrementAndGet()
                gate.await(30, TimeUnit.SECONDS)
                return MockResponse.Builder().body((1..3).joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1 group-title=\"News\",Channel $it\nhttp://stream.invalid/$it" }).build()
            }
        }
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
    }

    @After
    fun giveBack() {
        gate.countDown()
        ofTheRule?.let(::use)
        panel.close()
    }

    /** Asked by its name: the type it gives belongs to a library the tests do not see. */
    private fun receivers(): Set<Any> = (ShadowApplication::class.java.getMethod("getRegisteredReceivers").invoke(shadowOf(application)) as List<*>)
        .map { (it as ShadowApplication.Wrapper).broadcastReceiver }.toSet()

    /** All that still runs, or that the system would run. */
    private fun running(): List<String> = buildList {
        application.getSystemService(JobScheduler::class.java).allPendingJobs.forEach { add("task of ${it.service.className}") }
        shadowOf(application.getSystemService(AlarmManager::class.java)).scheduledAlarms.forEach { _ -> add("alarm") }
        shadowOf(application).peekNextStartedService()?.let { add("service $it") }
        shadowOf(application.getSystemService(NotificationManager::class.java)).allNotifications.forEach { add("notification $it") }
        (receivers() - before).forEach { add("receiver ${it.javaClass.name}") }
        if (graph.live.session != null) add("session")
        if (graph.movie.session != null) add("movie")
        application.engines.filter { engine -> runCatching { engine.stop() }.isSuccess }.forEach { _ -> add("engine") }
        if (connections() > 0) add("${connections()} connections")
    }

    /** Those open, idle or not: the pool is that of the requests too. */
    private fun connections() = graph.data.streamHttp.connectionPool.connectionCount()

    /** Nothing runs, at once and an hour later, however late the lists are by then. */
    private fun assertNothingRuns() {
        comesWithin(100, { ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS); Thread.sleep(20) }) { running().isEmpty() }
        assertEquals("as it closes", emptyList<String>(), running())
        val asked = downloads.get()
        val opened = application.engines.sumOf { it.preparations }
        repeat(60) { ShadowLooper.idleMainLooper(1, TimeUnit.MINUTES) }
        moment()
        assertEquals("an hour later", emptyList<String>(), running())
        assertEquals("requests meanwhile", asked, downloads.get())
        assertEquals("streams meanwhile", opened, application.engines.sumOf { it.preparations })
    }

    /** The app comes back as [how] says, and plays, on one more engine. */
    private fun playsOnce(how: () -> Unit) {
        val former = application.engines.size
        how()
        waitFor("it plays again") { application.engines.size == former + 1 && engine.state.value == PlaybackState.Playing }
        moment()
        assertEquals("one more engine", former + 1, application.engines.size)
        assertEquals("one stream", 1, engine.preparations)
    }

    private fun reopened() = playsOnce { controller.restart().resume() }

    /** A second source, which has a movie: it plays in the place of the channel. */
    private fun watchAMovie() {
        panel.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                downloads.incrementAndGet()
                return MockResponse(
                    body = when (request.url.queryParameter("action") ?: "user") {
                        "user" -> """{"user_info":{"auth":1,"status":"Active"},"server_info":{}}"""
                        "get_live_categories" -> """[{"category_id":"1","category_name":"News"}]"""
                        "get_live_streams" -> """[{"stream_id":7,"name":"Gamma","category_id":"1"}]"""
                        "get_vod_categories" -> """[{"category_id":"21","category_name":"Action"}]"""
                        "get_vod_streams" -> """[{"stream_id":2001,"name":"Alpha Road","category_id":"21","container_extension":"mkv"}]"""
                        "get_vod_info" -> """{"info":{"plot":"A fictive story.","duration_secs":7200}}"""
                        else -> "[]"
                    },
                )
            }
        }
        panel.start()
        runBlocking {
            val entry = SourceEntry.Xtream(panel.url("/").toString(), "fictive-user", "fictive-word").resolve()
            graph.data.importer.await().import(graph.data.sources.await().add("Panel", entry.addresses.single(), entry.secrets))
        }
        watch()
        goTo("Movies")
        waitFor("the catalogue") { words().any { "Alpha Road" in it } }
        touchOnScreen("Alpha Road")
        waitFor("its sheet") { words().any { "A fictive story." in it } }
        touchOnScreen("Play")
        waitFor("the movie plays") { graph.movie.session != null && engine.state.value == PlaybackState.Playing }
        engine.durationMs = 7_200_000
        engine.isSeekable = true
        engine.positionMs = 600_000
        // Its place is read twice a second: the test alone moves it by ten minutes at once.
        waitFor("where it is") { graph.movie.session?.leftAt == 600_000L }
        engine.offerVideoSize(VideoSize(1920, 1080))
        waitFor("it stays over the other apps") { opensByItself }
    }

    private fun touchOnScreen(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun assertTheMovieGoesOn() {
        assertEquals(600_000L, engine.item?.startMs)
        assertNull("the channel stays closed", graph.live.session)
        assertEquals("one stream is open", 1, application.engines.count { it.state.value != PlaybackState.Idle })
    }

    @Test
    @Config(qualifiers = UPRIGHT)
    fun aMovieLeftWithoutTheSmallWindow() {
        watchAMovie()
        controller.pause().stop()
        assertNothingRuns()
        reopened()
        assertTheMovieGoesOn()
    }

    @Test
    @Config(qualifiers = UPRIGHT)
    fun aMovieWhoseSmallWindowIsClosed() {
        watchAMovie()
        goSmall()
        controller.stop()
        system.isSmall = false
        activity.onPictureInPictureModeChanged(false, Configuration(activity.resources.configuration))
        compose.waitForIdle()
        assertNothingRuns()
        controller.destroy()
        assertNothingRuns()
    }

    /** Then switched on, the window still there: the movie goes on, not the channel that played before it. */
    @Test
    @Config(qualifiers = UPRIGHT)
    fun theScreenOffOverTheSmallWindowOfAMovie() {
        watchAMovie()
        goSmall()
        controller.stop()
        assertNothingRuns()
        playsOnce { controller.restart() }
        assertTheMovieGoesOn()
    }

    @Test
    fun theSmallWindowClosed() {
        watch()
        assertEquals("that of the list, which waits for another request", 1, connections())
        goSmall()
        application.ahead = 10.days
        // In the order of the system: stopped, then told that the window is gone, then done with.
        controller.stop()
        system.isSmall = false
        activity.onPictureInPictureModeChanged(false, Configuration(activity.resources.configuration))
        compose.waitForIdle()
        assertNothingRuns()
        controller.destroy()
        assertNothingRuns()
    }

    /** Then switched on, the window still there: the picture at once, and nothing refreshed beside it. */
    @Test
    fun theScreenOffOverTheSmallWindow() {
        watch()
        goSmall()
        application.ahead = 10.days
        controller.stop()
        assertNothingRuns()

        val asked = downloads.get()
        val back = SystemClock.uptimeMillis()
        playsOnce { controller.restart() }
        assertTrue("nothing is waited for: ${SystemClock.uptimeMillis() - back} ms", SystemClock.uptimeMillis() - back < 5_000)
        assertEquals(asked, downloads.get())
    }

    @Test
    fun theAppLeftWithoutTheSmallWindow() {
        watch()
        application.ahead = 10.days
        controller.pause().stop()
        assertNothingRuns()
    }

    /** Opened anew from its own screen, which stays in front until the next process has it: nothing plays there any more, whatever is touched. */
    @Test
    fun theAppThatIsToBeOpenedAnew() {
        watch()
        application.ahead = 10.days
        activity.restart()
        activity.restart()
        compose.waitForIdle()
        assertEquals("once", 1, application.restarts)
        assertEquals("no screen is left to touch", emptyList<String>(), words())
        // The screen in front hears of the commands of its window, and of nothing else.
        assertEquals(1, running().size)

        controller.pause().stop()
        assertNothingRuns()
        val asked = downloads.get()
        controller.restart().resume()
        moment()
        assertNull("come back to, it plays nothing", graph.live.session)
        assertEquals(asked, downloads.get())
    }

    @Test
    fun aDownloadCutAsTheAppIsLeftIsMadeOnceMoreAtTheNextOpening() {
        application.ahead = 10.days
        gate = CountDownLatch(1)
        open()
        waitFor("the late list is asked for") { downloads.get() == 2 }
        controller.pause().stop()
        assertNothingRuns()
        gate.countDown()
        moment()
        assertEquals("cut, and not asked for again", 2, downloads.get())

        reopened()
        assertEquals("once more", 3, downloads.get())

        controller.pause().stop()
        reopened()
        assertEquals("up to date", 3, downloads.get())
    }

    /** A programme of the second channel, in two hours by the clock of the app. */
    private fun remind() {
        val start = Clock.System.now() + 2.hours
        runBlocking {
            val list = graph.data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!
            val channel = list.channels.entries.single { it.value.name == "Channel 2" }.key
            graph.data.remind(channel, ListedProgramme(start, start + 2.hours, "Night Film")).await()
        }
    }

    private fun isTold() = words().any { "Night Film" in it }

    @Test
    fun aReminderWhoseTimeComesWhileTheAppIsClosedIsToldByNothingUntilItIsBack() {
        remind()
        watch()
        controller.pause().stop()
        application.ahead = 2.hours + 1.minutes
        assertNothingRuns()
        assertFalse("${words()}", isTold())

        controller.restart().resume()
        waitFor("told once back") { isTold() }
    }

    /** It is told for a minute without an answer: one that nobody could see does not count. */
    @Test
    fun aReminderBeingToldAsTheAppIsLeftIsToldAgain() {
        remind()
        application.ahead = 2.hours + 1.minutes
        watch()
        waitFor("it is told") { isTold() }
        controller.pause().stop()
        assertNothingRuns()

        controller.restart().resume()
        waitFor("told again") { isTold() }
    }

    /** The count of the hours nobody touched the screen ends with the app: past them, it would send behind an app just opened. */
    @Test
    fun theHoursWithoutATouchAreNotCountedOnceTheAppIsLeft() {
        watch()
        controller.pause().stop()
        compose.waitForIdle()
        repeat(5 * 60) { ShadowLooper.idleMainLooper(1, TimeUnit.MINUTES) }
        assertFalse(system.wentBehind)
    }

    private companion object {
        /** The menu, by which the movies are opened, is on the screen of a phone held so. */
        const val UPRIGHT = "w360dp-h740dp"
    }
}
