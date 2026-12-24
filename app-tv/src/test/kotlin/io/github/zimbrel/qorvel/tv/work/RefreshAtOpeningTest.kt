package io.github.zimbrel.qorvel.tv.work

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.QorvelApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Opening the app refreshes what is late, each time it comes in front: its process lives for days on a box. */
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class RefreshAtOpeningTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val clock = TestClock(Instant.fromEpochMilliseconds(1_797_069_600_000))
    private val tasks = FakeRefreshTasks()

    @Test
    fun theLateSourcesAreAskedForEachTimeTheAppComesInFront() {
        app.serveList()
        app.clock = clock
        app.refreshTasks = tasks
        val graph = app.start()
        graph.start()
        val id = runBlocking {
            graph.sources.await().add("List", null, SourceSecrets.M3u(app.address("/list.m3u"))).also { graph.importer.await().import(it) }
        }
        compose.waitUntil(SourceTestApp.TIMEOUT_MS) { tasks.next(id) == clock.instant + 24.hours }

        clock.instant += 30.hours
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { QorvelTheme { QorvelApp(graph, "") } }
        compose.waitUntil(SourceTestApp.TIMEOUT_MS) { tasks.next(id) == clock.instant }

        activity.pause().stop()
        compose.waitForIdle()
        clock.instant += 1.hours
        activity.start().resume()
        compose.waitUntil(SourceTestApp.TIMEOUT_MS) { tasks.next(id) == clock.instant }
    }
}
