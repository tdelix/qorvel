package io.github.zimbrel.qorvel.ui.reminders

import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.ui.TestAppData
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** The reminders of the profile in use over a real list and a real guide, on a local server: fictive values only. */
class ReminderDataTest {
    @Volatile
    private var now = Instant.parse("2026-12-23T19:47:00Z")
    private val clock = object : Clock { override fun now() = this@ReminderDataTest.now }
    private val asked = CopyOnWriteArrayList<String>()
    private val server = MockWebServer()
    private val front = MutableStateFlow(true)
    private val support = TestAppData(clock, front)
    private val data get() = support.data
    private val film = ListedProgramme(Instant.parse("2026-12-23T20:30:00Z"), Instant.parse("2026-12-23T22:30:00Z"), "Night Film")

    @BeforeTest
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request.url.encodedPath
                return MockResponse.Builder().body(if (request.url.encodedPath.endsWith(".xml")) GUIDE else LIST).build()
            }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun imported(): Channel {
        val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
        data.importer.await().import(source)
        val guide = data.guides.await().add(server.url("/g.xml").toString())
        data.guides.await().link(source, guide, GuideOrigin.MANUAL)
        data.guideImporter.await().import(guide)
        return data.effectiveList(ListGrouping.PROVIDER).first { it != null && it.groups.isNotEmpty() }!!.channels.entries.single { it.value.name == "Alpha" }.key
    }

    @Test
    fun aReminderIsDueOnceItsProgrammeStartsAndNoProviderIsAsked() = test {
        val alpha = imported()
        val before = asked.toList()
        assertEquals(ReminderEnd.DONE, data.remind(alpha, film).await())
        assertEquals(listOf("Night Film" to ReminderState.KEPT), data.reminders("en").first().map { it.title to it.state })
        assertEquals(emptyList(), data.dueReminders("en").first())
        now = film.start
        assertEquals(listOf(alpha), data.dueReminders("en").first().map { it.channel })
        assertEquals(before, asked.toList())
    }

    @Test
    fun oneTakenOffIsNoLongerThere() = test {
        val alpha = imported()
        data.remind(alpha, film).await()
        assertEquals(ReminderEnd.DONE, data.forgetReminders(data.reminders("en").first()).await())
        assertEquals(emptyList(), data.reminders("en").first())
    }

    /** Its programme is on already: nobody could choose it in the guide any more. */
    @Test
    fun oneTakenOffIsSetAgainAsItWas() = test {
        val alpha = imported()
        data.remind(alpha, film).await()
        val set = data.reminders("en").first().single()
        data.forgetReminders(listOf(set)).await()
        now = film.start
        assertEquals(ReminderEnd.DONE, data.restoreReminder(set).await())
        assertEquals(listOf(set), data.reminders("en").first())
        assertEquals(ReminderEnd.DONE, data.restoreReminder(set).await())
        assertEquals(1, data.reminders("en").first().size)
    }

    @Test
    fun nothingLooksForWhatIsDueWhileTheAppIsBehindAnother() = test {
        val alpha = imported()
        data.remind(alpha, film).await()
        now = film.start
        front.value = false
        assertNull(withTimeoutOrNull(500) { data.dueReminders("en").first() })
        front.value = true
        assertEquals(1, data.dueReminders("en").first().size)
    }

    private companion object {
        val LIST = "#EXTM3U\n#EXTINF:-1 tvg-id=\"alpha.invalid\" group-title=\"Sport\",Alpha\nhttp://s.invalid/1\n"
        val GUIDE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="alpha.invalid"><display-name>Alpha</display-name></channel>
              <programme start="20261223193000 +0000" stop="20261223203000 +0000" channel="alpha.invalid"><title>Evening News</title></programme>
              <programme start="20261223203000 +0000" stop="20261223223000 +0000" channel="alpha.invalid"><title>Night Film</title></programme>
            </tv>
        """.trimIndent()
    }
}
