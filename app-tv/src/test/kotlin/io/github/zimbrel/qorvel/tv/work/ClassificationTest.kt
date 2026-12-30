package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The app classifies the channels by itself, and goes on, paced, while something plays. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
class ClassificationTest {

    @get:Rule
    val app = SourceTestApp()

    private val screens = CoroutineScope(Dispatchers.IO)

    @After
    fun tearDown() = screens.cancel()

    private fun play(graph: AppGraph): Job = screens.launch(start = CoroutineStart.UNDISPATCHED) { graph.whilePlaying() }

    /** A list whose group tells the theme. */
    private suspend fun import(graph: AppGraph) {
        app.serveList()
        graph.importer.await().import(graph.sources.await().add("List", null, SourceSecrets.M3u(app.address("/list.m3u"))))
    }

    private suspend fun themes(graph: AppGraph): List<String?> {
        val id = graph.sources.await().all().single().id
        return graph.database.await().channelQueries.selectByGroup(id, "News").executeAsList().map { it.theme }
    }

    private suspend fun awaitThemes(graph: AppGraph) = withTimeout(TIMEOUT_MS) { while (themes(graph) != CLASSIFIED) delay(20) }

    @Test
    fun anImportedSourceIsClassifiedWithoutBeingAskedFor(): Unit = runBlocking {
        val graph = app.start().also { it.start() }

        import(graph)

        awaitThemes(graph)
    }

    /** It asks nothing of the providers: what plays, for hours maybe, only slows it down. */
    @Test
    fun itGoesOnWhileSomethingPlays(): Unit = runBlocking {
        val graph = app.start().also { it.start() }
        play(graph)

        import(graph)

        awaitThemes(graph)
    }

    /** Killed before the classifier was even opened: the import alone asked for it. */
    @Test
    fun whatAKilledProcessLeftIsDoneAtTheNextStart(): Unit = runBlocking {
        val killed = app.start()
        import(killed)
        delay(QUIET_MS)
        assertEquals(listOf(null, null), themes(killed))

        val graph = app.start().also { it.start() }

        awaitThemes(graph)
    }

    private companion object {
        val CLASSIFIED = listOf<String?>("news", "news")

        /** Enough for two channels to be classified, were anything to classify them. */
        const val QUIET_MS = 500L
    }
}
