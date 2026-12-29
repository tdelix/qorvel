package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.live.StreamServer
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Where a channel of another source would be asked for in place of one that fell, over the whole app. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
class StandInSourcesTest {

    @get:Rule
    val app = SourceTestApp()

    private lateinit var graph: AppGraph

    private suspend fun add(entry: SourceEntry): String {
        val resolved = entry.resolve()
        return graph.sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets).also { graph.importer.await().import(it) }
    }

    /** The only channel of [sourceId] whose name starts with [name]. */
    private suspend fun channel(sourceId: String, name: String = "") =
        Channel(sourceId, graph.channels.await().names(sourceId).single { it.name.startsWith(name) }.key)

    private fun test(body: suspend () -> Unit) = runBlocking {
        app.serveXtream()
        app.answer("/list.m3u", listOf("Gamma" to "one.invalid", "Alpha" to "two.invalid", "Beta" to "one.invalid:8080").joinToString("", "#EXTM3U\n") { (name, host) -> "#EXTINF:-1,$name\nhttp://$host/$name\n" })
        app.answer("/other.m3u", "#EXTM3U\n#EXTINF:-1,Gamma\n${app.address("/direct/gamma.ts")}\n#EXTINF:-1,Delta\nudp://239.0.0.1:1234\n")
        graph = app.start()
        body()
    }

    private suspend fun watching(): SourceState.Watching {
        graph.sourceFlow.start("")
        return withTimeout(TIMEOUT_MS) { graph.sourceFlow.state.first { it is SourceState.Watching } } as SourceState.Watching
    }

    @Test
    fun theServerOfEachIsToldAndNoneIsAskedForIt() = test {
        val panel = add(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        val list = add(SourceEntry.M3u(app.address("/list.m3u")))
        val direct = add(SourceEntry.M3u(app.address("/other.m3u")))
        val source = watching().let { liveSource(graph, it, graph.shortGuides(it.playbacks), checkNotNull(graph.profile.value)) }
        app.routes()

        val gamma = channel(panel)
        val elsewhere = channel(list, "Gamma")
        val sameServer = channel(direct, "Gamma")
        val panelServer = checkNotNull(source.serverOf(gamma))
        assertNotNull(panelServer.host)
        assertEquals("another source of the same server", panelServer, source.serverOf(sameServer))
        assertEquals(StreamServer("one.invalid"), source.serverOf(elsewhere))
        assertEquals("one server of a list, whatever its port", StreamServer("one.invalid"), source.serverOf(channel(list, "Beta")))
        assertEquals("another one of the same list", StreamServer("two.invalid"), source.serverOf(channel(list, "Alpha")))
        assertEquals("nothing tells its server", StreamServer(host = null), source.serverOf(channel(direct, "Delta")))
        assertNull("gone", source.serverOf(Channel(list, "unknown")))
        assertEquals("nothing asked", emptyList<String>(), app.routes().filterNot { "xmltv" in it })

        graph.streamGate.pacer.failed("ONE.invalid", 80, 503)
        assertEquals(StreamServer("one.invalid", isResting = true), source.serverOf(elsewhere))
        assertEquals(StreamServer("two.invalid"), source.serverOf(channel(list, "Alpha")))
    }

    /** Its connection is that of the refresh: another channel would have it given up. */
    @Test
    fun aSourceBeingRefreshedIsLeftAlone() = test {
        val refreshed = add(SourceEntry.M3u(app.address("/list.m3u")))
        val other = add(SourceEntry.M3u(app.address("/other.m3u")))
        val source = watching().let { liveSource(graph, it, graph.shortGuides(it.playbacks), checkNotNull(graph.profile.value)) }
        val channel = channel(refreshed, "Gamma")
        graph.aside.during(setOf(refreshed)) {
            assertEquals(StreamServer("one.invalid", isResting = true), source.serverOf(channel))
            assertEquals(false, source.serverOf(channel(other, "Gamma"))?.isResting)
        }
        assertEquals(StreamServer("one.invalid"), source.serverOf(channel))
    }

    /** Two sources have a channel of one name: it is said by someone or it is nothing. */
    @Test
    fun nothingStandsInUntilItIsAccepted() = test {
        val panel = add(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        val list = add(SourceEntry.M3u(app.address("/list.m3u")))
        val source = watching().let { liveSource(graph, it, graph.shortGuides(it.playbacks), checkNotNull(graph.profile.value)) }
        assertTrue(source.variants.first().isEmpty())

        val both = listOf(channel(panel), channel(list, "Gamma"))
        val accepted = graph.overlayEditor.await().profile(checkNotNull(graph.profile.value).id).variants.accept(both.map { Delivered(it, "Gamma") })
        assertTrue(accepted is HlcResult.Issued)
        assertEquals(both, withTimeout(TIMEOUT_MS) { source.variants.first { it.isNotEmpty() } }.single().channels)
    }
}
