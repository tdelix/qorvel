package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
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

/** The app keeps the channel list of the profile by itself, whatever plays. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
class ListUpkeepTest {

    @get:Rule
    val app = SourceTestApp()

    private val screens = CoroutineScope(Dispatchers.IO)

    @After
    fun tearDown() = screens.cancel()

    private suspend fun import(graph: AppGraph) {
        app.serveList()
        graph.importer.await().import(graph.sources.await().add("List", null, SourceSecrets.M3u(app.address("/list.m3u"))))
    }

    private suspend fun awaitList(graph: AppGraph, condition: (EffectiveList) -> Boolean): EffectiveList = withTimeout(TIMEOUT_MS) {
        val profile = graph.database.await().profileQueries.selectAll().executeAsList().single().id
        while (true) {
            graph.effectiveLists.await().read(profile, ListGrouping.THEME)?.takeIf { it.isCurrent && condition(it) }?.let { return@withTimeout it }
            delay(20)
        }
        error("never")
    }

    @Test
    fun anImportedSourceIsInTheListOnceClassified(): Unit = runBlocking {
        val graph = app.start().also { it.start() }

        import(graph)

        val list = awaitList(graph) { list -> list.channels.values.map { it.place.theme } == listOf("news", "news") }
        assertEquals(listOf("theme/news"), list.groups.map { it.key })
    }

    /** Playback holds back neither the classification nor the list. */
    @Test
    fun aSourceAddedWhileSomethingPlaysIsInTheListAllTheSame(): Unit = runBlocking {
        val graph = app.start().also { it.start() }
        screens.launch(start = CoroutineStart.UNDISPATCHED) { graph.whilePlaying() }

        import(graph)

        val list = awaitList(graph) { list -> list.channels.values.map { it.place.theme } == listOf("news", "news") }
        assertEquals(listOf("theme/news"), list.groups.map { it.key })
    }
}
