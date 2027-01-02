package io.github.zimbrel.qorvel.core.sources.stalker

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

// A fictive portal: its guide by day, ten programmes a page, and links for the programmes of its archive.
class StalkerReplayUrlTest {

    private val server = MockWebServer()
    private val portal = Portal()
    private val secrets = SourceSecrets.Stalker(FICTIVE_MAC, FICTIVE_SERIAL)

    // The link of the live stream differs from the identifier the guide knows the channel by.
    private val channel = ReadChannel(key = "102", name = "Fictive Two", catchup = Catchup(days = 7), stream = StreamRef.ProviderId("9102"))
    private val evening = slot("2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z")

    @BeforeTest
    fun startServer() {
        server.dispatcher = portal
        server.start()
    }

    @AfterTest
    fun stopServer() = server.close()

    @Test
    fun theProgrammeOfTheGuideOfThePortalIsAskedFromItsArchive() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = listOf(
            programme("500", "2026-12-14T18:00:00Z", "2026-12-14T19:30:00Z"),
            programme("501", "2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z"),
            programme("502", "2026-12-14T21:00:00Z", "2026-12-14T22:00:00Z"),
        )

        val replay = reader().replayUrl(channel, evening, secrets)
        assertEquals(REPLAY_URL, replay?.url)
        assertEquals(evening.start, replay?.startsAt)
        assertEquals(ReplayStarts.AT_THE_BEGINNING, reader().replayStarts(channel))

        val table = portal.requests.single { it.queryParameter("action") == "get_simple_data_table" }
        assertEquals(listOf("epg", "102", "2026-12-14", "1"), listOf("type", "ch_id", "date", "p").map(table::queryParameter))
        val link = portal.requests.single { it.queryParameter("action") == "create_link" }
        assertEquals(listOf("tv_archive", "auto /media/501.mpg"), listOf("type", "cmd").map(link::queryParameter))
    }

    @Test
    fun aProgrammeOfALaterPageIsFound() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = hours(from = 0, count = 24)

        assertEquals(REPLAY_URL, reader().replayUrl(channel, slot("2026-12-14T15:00:00Z", "2026-12-14T16:00:00Z"), secrets)?.url)

        assertEquals("auto /media/115.mpg", portal.asked("create_link").single().queryParameter("cmd"))
        assertEquals(listOf("1", "2"), portal.asked("get_simple_data_table").map { it.queryParameter("p") })
    }

    // The portal has a guide of its own, rarely to the minute that of the user.
    @Test
    fun aGuideAFewMinutesOffGivesTheProgrammeInTheMiddle() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = listOf(
            programme("500", "2026-12-14T18:00:00Z", "2026-12-14T19:38:00Z"),
            programme("501", "2026-12-14T19:38:00Z", "2026-12-14T21:05:00Z"),
        )

        reader().replayUrl(channel, evening, secrets)

        assertEquals("auto /media/501.mpg", portal.asked("create_link").single().queryParameter("cmd"))
    }

    // The day is read in a zone the portal does not tell: near midnight the programme may be under the next one.
    @Test
    fun aLateProgrammeMissingFromItsDayIsSoughtInTheNextOne() = runBlocking<Unit> {
        portal.guide["2026-12-15"] = listOf(programme("501", "2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z"))

        assertEquals(REPLAY_URL, reader().replayUrl(channel, evening, secrets)?.url)

        assertEquals(listOf("2026-12-14", "2026-12-15"), portal.asked("get_simple_data_table").map { it.queryParameter("date") })
    }

    @Test
    fun anEarlyProgrammeMissingFromItsDayIsSoughtInThePreviousOne() = runBlocking<Unit> {
        portal.guide["2026-12-13"] = listOf(programme("501", "2026-12-14T02:00:00Z", "2026-12-14T03:00:00Z"))

        assertEquals(REPLAY_URL, reader().replayUrl(channel, slot("2026-12-14T02:00:00Z", "2026-12-14T03:00:00Z"), secrets)?.url)

        assertEquals(listOf("2026-12-14", "2026-12-13"), portal.asked("get_simple_data_table").map { it.queryParameter("date") })
    }

    @Test
    fun aProgrammeThePortalDoesNotHaveIsNoReplay() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = listOf(programme("500", "2026-12-14T18:00:00Z", "2026-12-14T19:30:00Z"))

        assertNull(reader().replayUrl(channel, evening, secrets))
        assertTrue(portal.asked("create_link").isEmpty())
    }

    @Test
    fun aProgrammeOutOfTheArchiveIsNoReplay() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = listOf(programme("501", "2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z", archived = 0))

        assertNull(reader().replayUrl(channel, evening, secrets))
        assertTrue(portal.asked("create_link").isEmpty())
    }

    // The identifier goes into the command sent back to the portal.
    @Test
    fun anIdentifierThatIsNotANumberIsIgnored() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = listOf(programme("../501", "2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z"))

        assertNull(reader().replayUrl(channel, evening, secrets))
    }

    @Test
    fun aGuideThatNeverEndsIsLeftAfterTwentyPages() = runBlocking<Unit> {
        portal.endless = true

        assertNull(reader().replayUrl(channel, evening, secrets))
        assertEquals(40, portal.asked("get_simple_data_table").size, "twenty pages of each of the two days")
    }

    // A portal may ignore the page, or count more of them than it has.
    @Test
    fun aRepeatedPageEndsTheDay() = runBlocking<Unit> {
        portal.repeated = programme("500", "2026-12-14T18:00:00Z", "2026-12-14T19:30:00Z")

        assertNull(reader().replayUrl(channel, evening, secrets))
        assertEquals(4, portal.asked("get_simple_data_table").size, "two pages of each of the two days")
    }

    @Test
    fun aDayAnsweredByNothingIsADayWithoutProgrammes() = runBlocking<Unit> {
        portal.emptyDay = """{"js":[]}"""
        portal.guide["2026-12-15"] = listOf(programme("501", "2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z"))

        assertEquals(REPLAY_URL, reader().replayUrl(channel, evening, secrets)?.url)
    }

    // A replay cut short is asked for again: its address is a new one, its programme the same.
    @Test
    fun aReplayAskedForAgainIsNotSoughtAgain() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = hours(from = 0, count = 24)
        val reader = reader()
        val afternoon = slot("2026-12-14T15:00:00Z", "2026-12-14T16:00:00Z")

        repeat(3) { assertEquals(REPLAY_URL, reader.replayUrl(channel, afternoon, secrets)?.url) }

        assertEquals(2, portal.asked("get_simple_data_table").size, "two pages, once")
        assertEquals(List(3) { "auto /media/115.mpg" }, portal.asked("create_link").map { it.queryParameter("cmd") })
    }

    @Test
    fun anotherReplayIsSoughtAndThatOfAnotherChannelToo() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = hours(from = 0, count = 9)
        val reader = reader()
        val early = slot("2026-12-14T05:00:00Z", "2026-12-14T06:00:00Z")

        reader.replayUrl(channel, early, secrets)
        reader.replayUrl(channel, slot("2026-12-14T06:00:00Z", "2026-12-14T07:00:00Z"), secrets)
        reader.replayUrl(channel.copy(key = "103"), slot("2026-12-14T06:00:00Z", "2026-12-14T07:00:00Z"), secrets)

        assertEquals(listOf("102", "102", "103"), portal.asked("get_simple_data_table").map { it.queryParameter("ch_id") })
        assertEquals(listOf("105", "106", "106"), portal.asked("create_link").map { it.queryParameter("cmd")!!.filter(Char::isDigit) })
    }

    // Gone from the archive meanwhile, or known under another number.
    @Test
    fun aProgrammeThePortalNoLongerGivesIsSoughtAgain() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = listOf(programme("501", "2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z"))
        val reader = reader()
        reader.replayUrl(channel, evening, secrets)
        val link = portal.link
        portal.link = """{"js":{}}"""
        assertFailsWith<StalkerException.InvalidResponse> { reader.replayUrl(channel, evening, secrets) }
        assertEquals(1, portal.asked("get_simple_data_table").size)

        portal.link = link
        assertEquals(REPLAY_URL, reader.replayUrl(channel, evening, secrets)?.url)

        assertEquals(2, portal.asked("get_simple_data_table").size)
    }

    @Test
    fun aChannelWithoutReplayGivesNoneAndAsksNothing() = runBlocking<Unit> {
        assertNull(reader().replayUrl(channel.copy(catchup = null), evening, secrets))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aRefusedTokenOpensANewSessionAndTheReplayGoesOn() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = listOf(programme("501", "2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z"))
        portal.refusals.set(1)

        assertEquals(REPLAY_URL, reader().replayUrl(channel, evening, secrets)?.url)
        assertEquals(2, portal.asked("handshake").size)
    }

    @Test
    fun anAnswerWithoutAnAddressFailsWithoutASecret() = runBlocking<Unit> {
        portal.guide["2026-12-14"] = listOf(programme("501", "2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z"))
        portal.link = """{"js":{"id":0,"cmd":"","error":"limit","echo":"$FICTIVE_MAC"}}"""

        val failure = assertFailsWith<StalkerException.InvalidResponse> { reader().replayUrl(channel, evening, secrets) }

        listOf(FICTIVE_MAC, FICTIVE_SERIAL, TOKEN, "portal.php").forEach { assertFalse(it in failure.toString(), "leaks a secret") }
        assertNull(failure.cause)
    }

    private fun reader() =
        StalkerReader(server.url("/portal.php").toString(), NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO))

    private class Portal : Dispatcher() {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val guide = mutableMapOf<String, List<String>>()
        val refusals = AtomicInteger()
        var endless = false
        var repeated: String? = null
        var emptyDay: String? = null
        var link = """{"js":{"id":501,"cmd":"ffmpeg $REPLAY_URL","error":""}}"""

        fun asked(action: String) = requests.filter { it.queryParameter("action") == action }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val url = request.url.also(requests::add)
            return when (url.queryParameter("action")) {
                "handshake" -> answer("""{"js":{"token":"$TOKEN"}}""")
                "get_profile" -> answer("""{"js":{"id":"1"}}""")
                "get_simple_data_table" -> if (refusals.getAndDecrement() > 0) MockResponse(code = 401) else answer(table(url))
                "create_link" -> answer(link)
                else -> MockResponse(code = 404)
            }
        }

        private fun table(url: HttpUrl): String {
            val page = checkNotNull(url.queryParameter("p")).toInt()
            if (endless) {
                val other = programme(page.toString(), "2026-12-14T0${page % 10}:00:00Z", "2026-12-14T0${page % 10}:30:00Z")
                return """{"js":{"total_items":"100000","max_page_items":1,"data":[$other]}}"""
            }
            repeated?.let { return """{"js":{"total_items":90,"max_page_items":1,"data":[$it]}}""" }
            if (guide[url.queryParameter("date")] == null) emptyDay?.let { return it }
            val day = guide[url.queryParameter("date")].orEmpty()
            return """{"js":{"total_items":${day.size},"max_page_items":10,"data":[${day.drop((page - 1) * 10).take(10).joinToString()}]}}"""
        }

        private fun answer(body: String) = MockResponse.Builder().body(body).build()
    }

    private companion object {
        const val FICTIVE_MAC = "00:1A:79:0F:1C:7E"
        const val FICTIVE_SERIAL = "FICTIVE0SERIAL"
        const val TOKEN = "FICTIVE0TOKEN"
        const val REPLAY_URL = "http://storage.example.invalid/get.php?filename=20261214-20.mpg&token=FICTIVE0PLAY&osd_title=One+%E2%80%94+Two"

        fun slot(start: String, end: String) = ReplaySlot(Instant.parse(start), Instant.parse(end))

        fun programme(id: String, start: String, end: String, archived: Int = 1) =
            """{"id":"$id","ch_id":"102","start_timestamp":"${Instant.parse(start).epochSeconds}",""" +
                """"stop_timestamp":${Instant.parse(end).epochSeconds},"mark_archive":$archived}"""

        /** One programme an hour on 14 December, numbered from 100. */
        fun hours(from: Int, count: Int) = (from until from + count).map { hour ->
            val start = Instant.parse("2026-12-14T00:00:00Z").epochSeconds + hour * 3600L
            programme("${100 + hour}", Instant.fromEpochSeconds(start).toString(), Instant.fromEpochSeconds(start + 3600).toString())
        }
    }
}
