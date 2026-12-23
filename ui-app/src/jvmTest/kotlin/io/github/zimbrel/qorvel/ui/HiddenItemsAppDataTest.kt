package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** What the profile hid, as the app reads it. Fictive values only. */
class HiddenItemsAppDataTest {
    private val server = MockWebServer().apply { enqueue(MockResponse.Builder().body(LIST).build()); start() }
    private val support = TestAppData()
    private val data get() = support.data

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun import() = data.importer.await().import(data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())))

    /** The adult channel is not in the list; told by its key, the third of the source. */
    @Test
    fun aHiddenAdultChannelIsNotEvenNamed() = test {
        import()
        val lists = data.effectiveLists.await()
        val overlay = data.overlayEditor.await().profile(data.profileId())
        // Its adult channels are left out once they are classified.
        val shown = data.liveGroups().first { groups -> groups != null && groups.flatMap { it.channels }.map { it.name }.toSet() == setOf("Alpha", "Mike") }!!.flatMap { it.channels }
        val all = data.channels.await().names(shown.first().channel.sourceId).map { Channel(shown.first().channel.sourceId, it.key) }
        assertEquals(3, all.size)
        overlay.hide(lists.delivered(all).values.toList())
        assertEquals(setOf("Alpha", "Mike"), data.hiddenItems().first { it.size >= 2 }.map { it.name }.toSet())
        assertTrue(data.liveGroups().first { it != null && it.isEmpty() }!!.isEmpty())
    }

    @Test
    fun aThemeHiddenIsListedAndItsChannelsLeaveTheList() = test {
        import()
        val sport = data.liveGroups(ListGrouping.THEME).first { groups -> groups?.any { it.key == Theme("sport").encode() } == true }!!.first { it.key == Theme("sport").encode() }
        assertEquals(listOf("Alpha"), sport.channels.map { it.name })
        data.overlayEditor.await().profile(data.profileId()).hide(Theme("sport"))
        assertEquals(listOf(Theme("sport")), data.hiddenItems().first { it.isNotEmpty() }.map { it.item })
        data.liveGroups(ListGrouping.THEME).first { groups -> groups != null && groups.flatMap { it.channels }.none { it.name == "Alpha" } }
    }

    private companion object {
        val LIST = """
            #EXTM3U
            #EXTINF:-1 group-title="Sport",Alpha
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/2
            #EXTINF:-1 group-title="Adult XXX",Zulu XXX
            http://s.invalid/3
        """.trimIndent() + "\n"
    }
}
