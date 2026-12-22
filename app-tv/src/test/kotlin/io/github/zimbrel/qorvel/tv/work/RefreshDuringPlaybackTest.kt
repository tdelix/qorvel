package io.github.zimbrel.qorvel.tv.work

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.QorvelApp
import io.github.zimbrel.qorvel.tv.leaveLive
import io.github.zimbrel.qorvel.tv.watchFullScreen
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The live screen stops the refreshes. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class RefreshDuringPlaybackTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val clock = TestClock(Instant.fromEpochMilliseconds(1_797_069_600_000))
    private val tasks = FakeRefreshTasks()
    private val worker = CoroutineScope(Dispatchers.IO)
    private val release = CountDownLatch(1)
    private lateinit var graph: AppGraph
    private lateinit var activity: ActivityController<ComponentActivity>
    private lateinit var id: String

    /** The lists on their way when the stream was asked for. */
    @Volatile
    private var listsAtStream: Int? = null

    @After
    fun tearDown() {
        release.countDown()
        worker.cancel()
    }

    private fun refresh(): Deferred<RefreshEnd> = worker.async { graph.refreshSource(id) }

    private fun awaitNext(at: Instant) = compose.waitUntil(TIMEOUT_MS) { tasks.next(id) == at }

    /** The channel starts while the list, a day old, is downloaded again. */
    private fun watchDuringARefresh() {
        app.answer(LIST, "#EXTM3U\n#EXTINF:-1,Alpha\n${app.address(STREAM)}\n")
        app.answer(STREAM) {
            if (listsAtStream == null) listsAtStream = app.lists().size
            app.heldStream()
        }
        app.clock = clock
        app.refreshTasks = tasks
        graph = app.start()
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { QorvelTheme { QorvelApp(graph, app.address(LIST)) } }
        compose.waitUntilExactlyOneExists(hasText("Alpha"), TIMEOUT_MS)
        id = runBlocking { graph.sources.await().all().single().id }
        clock.instant += 30.hours
        app.holdList(LIST, release)
        val refresh = refresh()
        compose.waitUntil(TIMEOUT_MS) { app.lists().isNotEmpty() }

        // In the window, then on the whole screen.
        watchFullScreen {
            compose.onNodeWithText("Alpha").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }

        compose.waitUntil(TIMEOUT_MS) { listsAtStream != null }
        assertEquals("the stream waited for the connection", 0, listsAtStream)
        assertEquals(RefreshEnd.DONE, runBlocking { refresh.await() })
        assertEquals(clock.instant + 30.minutes, tasks.next(id))
        clock.instant += 1.minutes
        app.routes()
    }

    /** Whether the provider is asked for the list now. */
    private fun assertRefreshes(expected: Boolean) {
        release.countDown()
        app.serveList(LIST)
        runBlocking { refresh().await() }
        assertEquals(expected, LIST in app.routes())
    }

    @Test
    fun theListWaitsUntilTheViewerLeavesTheChannel() {
        watchDuringARefresh()
        assertRefreshes(false)
        clock.instant += 1.minutes

        // The list over the channel, which plays on.
        val back = { activity.get().onBackPressedDispatcher.onBackPressed() }
        leaveLive(compose, back)
        compose.waitUntilExactlyOneExists(hasText("Alpha"), TIMEOUT_MS)
        assertRefreshes(false)
        clock.instant += 1.minutes

        // The whole screen again, then twice at once.
        compose.onNodeWithText("Alpha").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        repeat(2) { back() }
        compose.waitUntilExactlyOneExists(hasText("Alpha"), TIMEOUT_MS)

        awaitNext(clock.instant)
        assertRefreshes(true)
    }

    /** The live screen stops there, its channel staying chosen. */
    @Test
    fun theListWaitsUntilTheAppGoesBehind() {
        watchDuringARefresh()

        activity.pause().stop()
        compose.waitForIdle()
        awaitNext(clock.instant)
        assertRefreshes(true)

        clock.instant += 30.hours
        activity.start().resume()
        compose.waitForIdle()
        awaitNext(clock.instant)
        assertRefreshes(false)
    }

    private companion object {
        const val LIST = "/list.m3u"
        const val STREAM = "/alpha.ts"
    }
}
