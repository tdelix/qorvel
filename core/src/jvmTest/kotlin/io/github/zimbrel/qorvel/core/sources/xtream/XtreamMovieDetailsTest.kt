package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient

/** What `get_vod_info` tells of a movie, however badly it does. Fictive answers only, served by a local server. */
class XtreamMovieDetailsTest {

    private val server = MockWebServer()
    private val secrets = SourceSecrets.Xtream(FICTIVE_USER, FICTIVE_PASSWORD)
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() {
        net.close()
        server.close()
    }

    private suspend fun details(body: String): MovieDetails {
        server.enqueue(MockResponse(body = body))
        return XtreamReader(server.url("/").toString(), net, Clock.System).movieDetails(StreamRef.ProviderId("2001"), secrets)
    }

    /** What an `info` with those fields gives. No server: hundreds of forms, and one request every 250 ms. */
    private fun read(fields: String): MovieDetails =
        (Json.parseToJsonElement("{$fields}") as JsonObject).toMovieDetails()

    @Test
    fun aMovieIsAskedForByItsIdentifierAlone() = runBlocking<Unit> {
        val body = """{"info":{"name":"Fictive Film","plot":"A <b>fictive</b> story &amp; more.\nIts end.","duration_secs":6720,"duration":"01:52:00",
            "releasedate":"2019-05-12","youtube_trailer":"fictive","cast":"Nobody","tmdb_id":1},"movie_data":{"stream_id":2001,"container_extension":"mkv"}}"""
        assertEquals(MovieDetails("A <b>fictive</b> story &amp; more.\nIts end.", 112.minutes, 2019), details(body))
        val url = server.takeRequest().url
        assertEquals("get_vod_info", url.queryParameter("action"))
        assertEquals("2001", url.queryParameter("vod_id"))
        assertNull(server.takeRequest(100, TimeUnit.MILLISECONDS), "one request")
    }

    @Test
    fun aMovieOfWhichNothingIsToldHasNoDetails() = runBlocking<Unit> {
        listOf("""{"info":[],"movie_data":[]}""", """{"info":null}""", """{"info":"none"}""", """{"info":{}}""", """{"movie_data":{"stream_id":2001}}""", "[]", "{}").forEach {
            assertEquals(MovieDetails.NONE, details(it), it)
        }
    }

    @Test
    fun aFieldThatCannotBeReadLeavesTheOthers() {
        listOf("", """"plot":null,""", """"plot":"",""", """"plot":"  ",""", """"plot":[],""", """"plot":{"fr":"x"},""").forEach {
            assertEquals(MovieDetails(null, 90.minutes, 2001), read("""$it"duration_secs":"5400","releasedate":2001"""), it)
        }
        listOf(""""duration_secs":[],""", """"duration_secs":"soon","duration":"long",""", """"duration":{},""").forEach {
            assertEquals(MovieDetails("Story", null, 2001), read("""$it"plot":"Story","releasedate":"2001""""), it)
        }
        listOf(""""releasedate":"",""", """"releasedate":"0000-00-00",""", """"releasedate":[2001],""", """"releasedate":"soon",""").forEach {
            assertEquals(MovieDetails("Story", 90.minutes, null), read("""$it"plot":"Story","duration_secs":5400"""), it)
        }
    }

    @Test
    fun theSummaryIsThePlotElseTheDescription() {
        assertEquals("Plot", read(""""plot":" Plot ","description":"Other"""").summary)
        assertEquals("Other", read(""""plot":"","description":"Other"""").summary)
    }

    @Test
    fun aSummaryIsBoundedWithoutCuttingACharacter() {
        assertEquals("a".repeat(4_000), read(""""plot":"${"a".repeat(5_000)}"""").summary)
        assertEquals("a".repeat(4_000), read(""""plot":"${"a".repeat(4_000)}"""").summary)
        assertEquals("a".repeat(3_999), read(""""plot":"${"a".repeat(3_999)}😀b"""").summary)
    }

    @Test
    fun aDurationIsThatOfTheFileElseTheOneTold() {
        assertEquals(112.minutes, read(""""duration_secs":0,"duration":"1:52:00"""").duration)
        assertEquals(95.minutes, read(""""duration_secs":"","duration":"00:00:00","episode_run_time":"95"""").duration)
        assertEquals(100.minutes, read(""""duration_secs":6000,"duration":"01:52:00","episode_run_time":95""").duration)
        listOf(
            """"duration_secs":59""", """"duration_secs":-5400""", """"duration_secs":86401""", """"duration_secs":99999999999999999999""", """"duration":"01:52"""",
            """"duration":"01:72:00"""", """"duration":"25:00:00"""", """"episode_run_time":0""", """"episode_run_time":1441""", """"episode_run_time":9223372036854775807""",
        ).forEach { assertNull(read(it).duration, it) }
    }

    @Test
    fun aDurationIsReadInTheFormsItIsWrittenIn() {
        listOf(
            """"duration":"01:52:00"""", """"duration":"112 min"""", """"duration":"112min"""", """"duration":"112 mins."""", """"duration":"112 Minutes"""", """"duration":"1h 52min"""",
            """"duration":"1 h 52 min"""", """"duration":"1h52m"""", """"duration_secs":"6720"""", """"duration_secs":6720.0,"duration":"112 min"""", """"duration_secs":null,"duration":"112 min"""",
        ).forEach { assertEquals(112.minutes, read(it).duration, it) }
        assertEquals(120.minutes, read(""""duration":"2h"""").duration)
        listOf("", " ", "112", "6720", "min", "h", "0 min", "9999 min", "about 112 min", "112 min 30 max", "N/A").forEach { assertNull(read(""""duration":"$it"""").duration, it) }
    }

    /** As they are: tags and entities are text like any other, and nothing of them is acted upon. */
    @Test
    fun aSummaryWithTagsOrEntitiesIsKeptAsItIsWritten() {
        listOf("<p>A story</p>", "L&#39;histoire &amp; la suite", "One<br/>two", "<script>x</script>", "a < b > c &", "&nbsp;").forEach {
            assertEquals(it, read(""""description":"$it"""").summary)
        }
    }

    /** All at once null, all of a wrong type, or beside fields that nobody knows. */
    @Test
    fun anInfoWithoutAnythingToReadIsNone() {
        val fields = listOf("plot", "description", "duration_secs", "duration", "episode_run_time", "releasedate", "release_date", "year")
        listOf("null", "\"\"", "[]", "{}", "[null]", "false", "\"null\"", "\"N/A\"").forEach { value ->
            assertEquals(MovieDetails.NONE, read(fields.joinToString(",") { "\"$it\":$value" } + ""","bitrate":0,"video":[]"""), value)
        }
    }

    @Test
    fun aYearIsFoundInWhateverDateItIsIn() {
        mapOf("2019-05-12" to 2019, "12/05/2019" to 2019, "May 2019" to 2019, "2019" to 2019, "1888" to 1888, "0000-00-00 1999" to 1999).forEach { (date, year) ->
            assertEquals(year, read(""""releasedate":"$date"""").year, date)
        }
        listOf("20190512", "1700", "3000", "19", "12-05-19").forEach { assertNull(read(""""releasedate":"$it"""").year, it) }
        assertEquals(2019, read(""""releasedate":"unknown","release_date":"2019-05-12"""").year)
        assertEquals(2019, read(""""year":2019""").year)
    }

    @Test
    fun anAccountInPlaceOfTheMovieIsARefusal() = runBlocking<Unit> {
        assertFailsWith<XtreamException.AuthRefused> { details("""{"user_info":{"auth":0}}""") }
        assertFailsWith<XtreamException.AccountExpired> { details("""{"user_info":{"auth":1,"status":"Expired"}}""") }
        assertFailsWith<XtreamException.InvalidResponse> { details("""{"user_info":{"auth":1,"status":"Active"}}""") }
        // One that comes with the movie refuses nothing.
        assertEquals("Story", details("""{"user_info":{"auth":0},"info":{"plot":"Story"}}""").summary)
    }

    @Test
    fun anAnswerThatIsNoMovieFailsWithoutTheAccount() = runBlocking<Unit> {
        listOf("<html>$FICTIVE_USER</html>", """[{"plot":"$FICTIVE_USER"}]""", """{"info":{"plot":"$FICTIVE_PASSWORD""", "").forEach { body ->
            val failure = assertFailsWith<Exception>(body) { details(body) }
            assertFalse(listOf(FICTIVE_USER, FICTIVE_PASSWORD).any { it in "$failure ${failure.cause}" }, "$failure")
        }
    }

    /** Its server refused something a moment ago: what is only read waits. */
    @Test
    fun aServerThatRestsIsNotAsked() = runBlocking<Unit> {
        server.enqueue(MockResponse(code = 503))
        assertFailsWith<NetException.HttpStatus> { net.get(server.url("/fictive").toString()) { } }
        val before = server.requestCount
        assertFailsWith<NetException.Resting> { details("{}") }
        assertEquals(before, server.requestCount)
    }

    /** Those of one movie: a panel may have trouble with it alone. */
    @Test
    fun refusedDetailsLeaveTheGuidesAndTheCatalogue() = runBlocking<Unit> {
        val reader = XtreamReader(server.url("/").toString(), net, Clock.System)
        server.enqueue(MockResponse(code = 500))
        assertFailsWith<NetException.HttpStatus> { reader.movieDetails(StreamRef.ProviderId("2001"), secrets) }
        assertFailsWith<NetException.Resting> { reader.movieDetails(StreamRef.ProviderId("2002"), secrets) }
        repeat(2) { server.enqueue(MockResponse(body = "[]")) }
        assertEquals(emptyList(), reader.shortGuide("1", secrets))
        assertEquals(emptyList(), reader.movieCategories(secrets))
        assertEquals(3, server.requestCount)
    }

    /** The time of the test, which passes at once: that of the server does not count. */
    @Test
    fun aServerThatDoesNotAnswerIsGivenUpAfterTenSeconds() = runTest {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val reader = XtreamReader(server.url("/").toString(), net, Clock.System)
        assertFailsWith<NetException.RequestTimeout> { reader.movieDetails(StreamRef.ProviderId("2001"), secrets) }
        assertEquals(10_000, testScheduler.currentTime)
    }

    private companion object {
        const val FICTIVE_USER = "fictive-user"
        const val FICTIVE_PASSWORD = "fictive-word"
    }
}
