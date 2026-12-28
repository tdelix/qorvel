package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.RequestKind
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadEpisode
import io.github.zimbrel.qorvel.core.sources.ReadSeries
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.TitleFacts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

// Fictive provider answers only (resources/xtream/series*.json), served by a local MockWebServer.
class XtreamSeriesReaderTest {

    private val server = MockWebServer()
    private val secrets = SourceSecrets.Xtream(FICTIVE_USER, FICTIVE_PASSWORD)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() = server.close()

    // --- the catalogue

    @Test
    fun theCategoriesComeInDeliveryOrderWithoutThoseThatHaveNoKey() = runBlocking<Unit> {
        serve("series_categories.json")

        assertEquals(listOf(ReadCategory("31", "Fictive Drama Series", 0), ReadCategory("32", "Fictive Comedy Series", 1)), reader().seriesCategories(secrets))
        assertEquals("get_series_categories", server.takeRequest().url.queryParameter("action"))
    }

    @Test
    fun aSeriesCarriesItsIdentifierNameCategoryAndPosterAndTheUnusableOnesAreCounted() = runBlocking<Unit> {
        serve("series.json")
        var skipped = -1

        val series = reader().series(secrets) { skipped = it }.toList()

        assertEquals(
            listOf(
                ReadSeries("3001", "Fictive Series One", "31", "http://posters.fictive.example/s1.jpg", "Fictive plot.", TitleFacts(Instant.fromEpochSeconds(1_700_000_000))),
                ReadSeries("3002", "Fictive Series Two", "32", "https://posters.fictive.example/s2.jpg"),
                ReadSeries("3003", "Fictive Series Three é", null, null),
                ReadSeries("3004", "Fictive Series Four", "31", null),
                ReadSeries("3005", "", null, null),
            ),
            series,
        )
        assertEquals(2, skipped)
        assertEquals("get_series", server.takeRequest().url.queryParameter("action"))
    }

    /** Reading the catalogue asks for no episode: two requests, whatever the series are. */
    @Test
    fun theCatalogueTakesTwoRequestsAndNoneForASeries() = runBlocking<Unit> {
        serve("series_categories.json")
        serve("series.json")
        val reader = reader()

        reader.seriesCategories(secrets)
        reader.series(secrets).toList()

        assertEquals(2, server.requestCount)
    }

    // --- the episodes

    @Test
    fun theEpisodesComeBySeasonThenByNumber() = runBlocking<Unit> {
        serve("series_info.json")

        val episodes = reader().episodes(StreamRef.ProviderId("3001"), secrets)

        assertEquals(
            listOf(
                EpisodeEntry("4001", 0, 1, "Special", null, "mkv"),
                EpisodeEntry("4011", 1, 1, "First", 2_490_000, "mkv"),
                EpisodeEntry("4012", 1, 2, "Second", 2_400_000, "mkv"),
                EpisodeEntry("4013", 1, 3, "", null, "mkv"),
                EpisodeEntry("4016", 1, null, "Numberless", null, "mkv"),
                EpisodeEntry("4020", 2, 1, "Fictive Series One - S02E01 - Return", 2_520_000, "mp4"),
            ),
            episodes.map { it.entry },
        )
        assertEquals(mapOf("4011" to "http://posters.fictive.example/e1.jpg", "4012" to "https://posters.fictive.example/e2.jpg"), episodes.filter { it.imageUrl != null }.associate { it.entry.key to it.imageUrl })
        val request = server.takeRequest()
        assertEquals("get_series_info", request.url.queryParameter("action"))
        assertEquals("3001", request.url.queryParameter("series_id"))
    }

    @Test
    fun theOtherFormsOfTheEpisodesAreReadToo() = runBlocking<Unit> {
        fun episode(id: Int, season: String) = """{"id":$id,"episode_num":$id,"title":"T$id","container_extension":"mkv"$season}"""
        val one = episode(1, ""","season":1""")
        val two = episode(2, ""","season":2""")
        val expected = listOf(EpisodeEntry("1", 1, 1, "T1", null, "mkv"), EpisodeEntry("2", 2, 2, "T2", null, "mkv"))
        val forms = listOf(
            "[$one,$two]", "[[$one],[$two]]", """{"1":{"0":$one},"2":{"5":$two}}""",
            // The season of a key, for an episode that does not tell its own.
            """{"1":[${episode(1, "")}],"2":[${episode(2, "")}]}""",
        )

        for (form in forms) {
            answer("""{"info":{},"episodes":$form}""")
            assertEquals(expected.map { ReadEpisode(it) }, reader().episodes(StreamRef.ProviderId("3001"), secrets).toList(), form)
        }
    }

    @Test
    fun anEpisodeWithoutAnySeasonIsOfTheFirst() = runBlocking<Unit> {
        answer("""{"episodes":[{"id":1,"container_extension":"mkv"}]}""")

        assertEquals(listOf(ReadEpisode(EpisodeEntry("1", 1, null, "", null, "mkv"))), reader().episodes(StreamRef.ProviderId("3001"), secrets).toList())
    }

    @Test
    fun aSeriesWithoutEpisodesHasNone() = runBlocking<Unit> {
        for (body in listOf("[]", """{"info":[],"episodes":[]}""", """{"info":{"name":"x"},"episodes":null}""", """{"seasons":[],"info":{}}""")) {
            answer(body)
            assertTrue(reader().episodes(StreamRef.ProviderId("3001"), secrets).isEmpty(), body)
        }
    }

    /** Some panels tell the account in every answer: it refuses only in the place of what was asked. */
    @Test
    fun theAccountBesideTheEpisodesIsNoRefusal() = runBlocking<Unit> {
        val active = """"user_info":{"auth":1,"status":"Active"}"""
        answer("""{$active,"episodes":{"1":[{"id":1,"container_extension":"mkv"}]}}""")
        assertEquals(1, reader().episodes(StreamRef.ProviderId("3001"), secrets).size)
        answer("""{$active,"info":{},"episodes":[]}""")
        assertTrue(reader().episodes(StreamRef.ProviderId("3001"), secrets).isEmpty())
        answer("""{$active}""")
        assertFailsWith<XtreamException.InvalidResponse> { reader().episodes(StreamRef.ProviderId("3001"), secrets) }
        // Refused, whatever comes empty beside it: it is not a series without episodes.
        answer("""{"user_info":{"auth":0},"episodes":[]}""")
        assertFailsWith<XtreamException.AuthRefused> { reader().episodes(StreamRef.ProviderId("3001"), secrets) }
    }

    @Test
    fun anAnswerThatTellsOfNoSeriesIsAFailure() = runBlocking<Unit> {
        serve("user_info_refused.json")
        assertFailsWith<XtreamException.AuthRefused> { reader().episodes(StreamRef.ProviderId("3001"), secrets) }
        serve("user_info_expired_status.json")
        assertFailsWith<XtreamException.AccountExpired> { reader().episodes(StreamRef.ProviderId("3001"), secrets) }
        for (body in listOf("""{"fictive":1}""", "maintenance", """{"episodes":{"1":[""")) {
            answer(body)
            assertNoCredentials(assertFailsWith<XtreamException.InvalidResponse>(body) { reader().episodes(StreamRef.ProviderId("3001"), secrets) })
        }
        server.enqueue(MockResponse(code = 403))
        assertFailsWith<XtreamException.AuthRefused> { reader().episodes(StreamRef.ProviderId("3001"), secrets) }
    }

    @Test
    fun theSummariesOfTheSeriesAndOfItsEpisodesComeWithThem() = runBlocking<Unit> {
        serve("series_info.json")

        val episodes = reader().episodes(StreamRef.ProviderId("3001"), secrets)

        assertEquals("Fictive plot.", episodes.summary)
        assertEquals(mapOf("4011" to "Fictive \"first\" plot é.", "4012" to "Fictive second plot."), episodes.filter { it.summary != null }.associate { it.entry.key to it.summary })
        assertEquals(1, server.requestCount)
    }

    /** The episodes are there all the same. */
    @Test
    fun aSummaryThatIsMissingOrUnreadableIsNone() = runBlocking<Unit> {
        for (info in listOf("null", "[]", "{}", "\"x\"", """{"plot":null}""", """{"plot":""}""", """{"plot":" "}""", """{"plot":"N/A"}""", """{"plot":["x"]}""", """{"plot":{"plot":"x"}}""")) {
            answer("""{"info":$info,"episodes":{"1":[{"id":1,"container_extension":"mkv","info":$info}]}}""")
            val episodes = reader().episodes(StreamRef.ProviderId("3001"), secrets)
            assertEquals(null, episodes.summary, info)
            assertEquals(listOf(ReadEpisode(EpisodeEntry("1", 1, null, "", null, "mkv"))), episodes.toList(), info)
        }
    }

    @Test
    fun aLongSummaryIsCut() = runBlocking<Unit> {
        for (character in listOf("a", "é", "\u20ac", "\\u20ac")) {
            val plot = character.repeat(9_000)
            answer("""{"info":{"plot":"$plot"},"episodes":{"1":[{"id":1,"container_extension":"mkv","info":{"plot":"$plot"}}]}}""")
            val episodes = reader().episodes(StreamRef.ProviderId("3001"), secrets)
            val expected = if (character.startsWith("\\")) "\u20ac" else character
            assertEquals(expected.repeat(4_000), episodes.summary)
            assertEquals(expected.repeat(500), episodes.single().summary)
        }
    }

    /** A daily series has thousands of them, each with its plot, in one object. */
    @Test
    fun aVeryLongSeriesIsReadWhole() = runBlocking<Unit> {
        val plot = "p".repeat(1_000)
        val all = (1..8_000).joinToString(",") {
            """{"id":"$it", "episode_num":$it, "title":"T, {\"$it\"}", "container_extension":"mkv", "season":1,
                "info":{"plot":"$plot \" ] }", "duration_secs":60, "video":{"tags":[{"id":"x"},["{"]]}, "bitrate":-1}, "added":"1", "direct_source":""}"""
        }
        assertTrue(all.length > 8 * JsonArrayStream.MAX_PART_SIZE)
        answer("""{"seasons":[{"id":1,"overview":"$plot"}],"info":{"plot":"$plot"},"episodes":{"Season 1":[$all]}}""")

        val episodes = reader().episodes(StreamRef.ProviderId("3001"), secrets)

        assertEquals(8_000, episodes.size)
        assertEquals(EpisodeEntry("8000", 1, 8_000, "T, {\"8000\"}", 60_000, "mkv"), episodes.last().entry)
        // The first ones have theirs, as long as there is room for them all.
        assertEquals(plot.take(500), episodes.first().summary)
        assertNull(episodes.last().summary)
        assertTrue(episodes.sumOf { it.summary.orEmpty().length } <= SeriesMembers.SUMMARIES_SIZE)
    }

    /** Its tree takes some eight times its size: Android 7 gives an app no room for more. */
    @Test
    fun aSeriesOverThreeMegabytesIsSaidTooLarge() = runBlocking<Unit> {
        fun series(size: Int): String {
            val (start, end) = """{"episodes":{"1":[{"id":1,"container_extension":"mkv","title":"""" to """"}]}}"""
            return start + "t".repeat(size - start.length - end.length) + end
        }
        answer(series(3 * 1024 * 1024))
        assertEquals(1, reader().episodes(StreamRef.ProviderId("3001"), secrets).size)
        answer(series(3 * 1024 * 1024 + 1))
        assertNoCredentials(assertFailsWith<XtreamException.SeriesTooLarge> { reader().episodes(StreamRef.ProviderId("3001"), secrets) })
    }

    /** The time of the test, which passes at once: that of the server does not count. */
    @Test
    fun aServerThatDoesNotAnswerIsGivenUpAfterTenSeconds() = runTest {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        assertFailsWith<NetException.RequestTimeout> { reader().episodes(StreamRef.ProviderId("3001"), secrets) }
        assertEquals(10_000, testScheduler.currentTime)
    }

    @Test
    fun aServerThatRestsAfterAFailureIsNotAskedForSeries() = runBlocking<Unit> {
        val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
        val reader = XtreamReader(server.url("/").toString(), net, Clock.System)
        server.enqueue(MockResponse(code = 503))
        assertFailsWith<NetException.HttpStatus> { net.get(server.url("/player_api.php").toString()) { } }

        assertFailsWith<NetException.Resting> { reader.seriesCategories(secrets) }
        assertFailsWith<NetException.Resting> { reader.series(secrets).toList() }
        assertFailsWith<NetException.Resting> { reader.episodes(StreamRef.ProviderId("1"), secrets) }

        assertEquals(1, server.requestCount)
        net.close()
    }

    /** The viewer opened the series: a panel that guards its images still tells its episodes. */
    @Test
    fun refusedPostersDoNotHoldBackTheEpisodes() = runBlocking<Unit> {
        val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
        val reader = XtreamReader(server.url("/").toString(), net, Clock.System)
        suspend fun poster() = net.get(server.url("/poster.jpg").toString(), kind = RequestKind.PICTURE) { }
        server.enqueue(MockResponse(code = 403))
        assertFailsWith<NetException.HttpStatus> { poster() }
        repeat(3) { assertFailsWith<NetException.Resting> { poster() } }

        serve("series_info.json")
        assertEquals(6, reader.episodes(StreamRef.ProviderId("3001"), secrets).size)

        // Asked too much, the server is left alone, by the episodes as well.
        server.enqueue(MockResponse(code = 429))
        assertFailsWith<NetException.HttpStatus> { reader.episodes(StreamRef.ProviderId("3001"), secrets) }
        assertFailsWith<NetException.Resting> { reader.episodes(StreamRef.ProviderId("3002"), secrets) }
        assertEquals(3, server.requestCount)
        net.close()
    }

    /** One that is refused says nothing of the catalogue, nor of the posters. */
    @Test
    fun refusedEpisodesHoldBackNothingElse() = runBlocking<Unit> {
        val reader = reader()
        server.enqueue(MockResponse(code = 500))
        assertFailsWith<NetException.HttpStatus> { reader.episodes(StreamRef.ProviderId("3001"), secrets) }

        serve("series_categories.json")
        assertEquals(2, reader.seriesCategories(secrets).size)
    }

    /** The viewer asks again: it goes, but not to a server that is asked too much. */
    @Test
    fun oneMoreRequestGoesAfterARefusalWhenTheViewerInsists() = runBlocking<Unit> {
        val reader = reader()
        val series = StreamRef.ProviderId("3001")
        server.enqueue(MockResponse(code = 500))
        assertFailsWith<NetException.HttpStatus> { reader.episodes(series, secrets) }
        assertFailsWith<NetException.Resting> { reader.episodes(series, secrets) }
        server.enqueue(MockResponse(code = 429))
        assertFailsWith<NetException.HttpStatus> { reader.episodes(series, secrets, isInsisted = true) }
        assertFailsWith<NetException.Resting> { reader.episodes(series, secrets, isInsisted = true) }
        assertEquals(2, server.requestCount)
    }

    // --- the address of an episode

    @Test
    fun theAddressOfAnEpisodeHasTheSeriesSegmentsAndItsFile() = runBlocking<Unit> {
        val tricky = SourceSecrets.Xtream("u/s er", "a/b@c&d#e?f")

        val url = reader().episodeUrl(StreamRef.ProviderId("4011"), "mkv", tricky).toHttpUrl()

        assertEquals(listOf("series", "u/s er", "a/b@c&d#e?f", "4011.mkv"), url.pathSegments)
        assertEquals(null, url.query)
        assertEquals(0, server.requestCount)
        assertNoCredentials(assertFailsWith<IllegalArgumentException> { reader().episodeUrl(StreamRef.ProviderId("4011"), "a/b", secrets) })
    }

    // --- the account

    @Test
    fun noTextTellsAnAddressNorTheAccount() = runBlocking<Unit> {
        serve("series.json")
        serve("series_info.json")
        val texts = reader().series(secrets).toList().map { it.toString() } + reader().episodes(StreamRef.ProviderId("3001"), secrets).map { it.toString() }

        texts.forEach { text ->
            listOf(FICTIVE_USER, FICTIVE_PASSWORD, "direct.fictive.example", "posters.fictive.example", "://").forEach { assertFalse(text.contains(it), "$it in $text") }
        }
        val other = SourceSecrets.M3u("http://fictive.example/get.php?username=$FICTIVE_USER")
        assertNoCredentials(assertFailsWith<IllegalArgumentException> { reader().seriesCategories(other) })
        assertNoCredentials(assertFailsWith<IllegalArgumentException> { reader().series(other) })
        assertNoCredentials(assertFailsWith<IllegalArgumentException> { reader().episodes(StreamRef.ProviderId("1"), other) })
    }

    private fun reader() = XtreamReader(
        baseUrl = server.url("/").toString(),
        net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO),
        clock = Clock.System,
    )

    private fun serve(resource: String) = answer(checkNotNull(javaClass.getResource("/xtream/$resource")) { resource }.readText())

    private fun answer(body: String) = server.enqueue(MockResponse(body = body))

    private fun assertNoCredentials(failure: Throwable) {
        val text = failure.message.orEmpty() + failure
        listOf(FICTIVE_USER, FICTIVE_PASSWORD, "p%40ss").forEach { assertFalse(text.contains(it), "leaks a credential") }
    }

    private companion object {
        const val FICTIVE_USER = "fictive-user"
        const val FICTIVE_PASSWORD = "p@ss&x#1"
    }
}
