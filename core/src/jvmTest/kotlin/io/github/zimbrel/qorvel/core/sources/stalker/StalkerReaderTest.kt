package io.github.zimbrel.qorvel.core.sources.stalker

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.RedirectingInterceptor
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.ShortProgramme
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

// Fictive portal answers only (resources/stalker/), served by a local MockWebServer.
class StalkerReaderTest {

    private val server = MockWebServer()
    private val secrets = SourceSecrets.Stalker(FICTIVE_MAC, FICTIVE_SERIAL)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() = server.close()

    @Test
    fun sessionOpensWithHandshakeThenProfileCarryingMacSerialAndToken() = runBlocking<Unit> {
        serve("handshake.json", "profile.json", "genres.json")

        reader().categories(secrets)

        val handshake = server.next()
        assertEquals("/portal.php", handshake.url.encodedPath)
        assertEquals("stb", handshake.url.queryParameter("type"))
        assertEquals("handshake", handshake.url.queryParameter("action"))
        assertEquals(FICTIVE_MAC, cookie(handshake, "mac"))
        assertNull(handshake.headers["Authorization"])

        val profile = server.next()
        assertEquals("get_profile", profile.url.queryParameter("action"))
        assertEquals(FICTIVE_SERIAL, profile.url.queryParameter("sn"))
        assertEquals("Bearer $TOKEN_ONE", profile.headers["Authorization"])
        assertEquals(FICTIVE_MAC, cookie(profile, "mac"))
    }

    @Test
    fun connectingAsksForTheSessionAlone() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")

        reader().connect(secrets)

        assertEquals(listOf("handshake", "get_profile"), server.requests().map { it.url.queryParameter("action") })
    }

    @Test
    fun categoriesComeInDeliveryOrderWithoutTheAllGenre() = runBlocking<Unit> {
        serve("handshake.json", "profile.json", "genres.json")

        val categories = reader().categories(secrets)

        assertEquals(listOf(ReadCategory("10", "News", 0), ReadCategory("11", "Sport", 1), ReadCategory("12", "Night", 2, adult = true)), categories)
        val genres = server.requests().last()
        assertEquals("itv", genres.url.queryParameter("type"))
        assertEquals("get_genres", genres.url.queryParameter("action"))
        assertEquals("Bearer $TOKEN_ONE", genres.headers["Authorization"])
    }

    @Test
    fun channelsReadEveryPageWithASingleHandshake() = runBlocking<Unit> {
        serve("handshake.json", "profile.json", "channels_page1.json", "channels_page2.json", "channels_page3.json")

        val channels = reader().channels(secrets).toList()

        assertEquals(listOf("101", "102", "103", "104", "106", "107"), channels.map { it.key })
        val requests = server.requests()
        assertEquals(5, requests.size)
        assertEquals(1, requests.count { it.url.queryParameter("action") == "handshake" })
        val pages = requests.filter { it.url.queryParameter("action") == "get_ordered_list" }
        assertEquals(listOf("1", "2", "3"), pages.map { it.url.queryParameter("p") })
        pages.forEach { assertEquals("Bearer $TOKEN_ONE", it.headers["Authorization"]) }
    }

    @Test
    fun anEmptyPageEndsAnOverstatedList() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")
        server.enqueue(MockResponse.Builder().body(LIST_OVERSTATED).build())
        server.enqueue(MockResponse.Builder().body(EMPTY_PAGE).build())

        val channels = reader().channels(secrets).toList()

        assertEquals(listOf("101"), channels.map { it.key })
        assertEquals(2, server.requests().count { it.isPage() })
    }

    @Test
    fun channelsCarryEveryListField() = runBlocking<Unit> {
        serve("handshake.json", "profile.json", "channels_page1.json", "channels_page2.json", "channels_page3.json")

        val channels = reader().channels(secrets).toList()

        assertEquals(
            ReadChannel(
                key = "101",
                name = "Fictive One",
                number = 1,
                groupKey = "10",
                logoUrl = "http://logos.example.invalid/101.png",
                tvgId = "fictive.one",
                catchup = Catchup(days = 7),
                stream = StreamRef.ProviderId("101"),
                adult = false,
            ),
            channels[0],
        )
        // Link id read from the command, not the channel id; relative logo and empty guide id dropped.
        assertEquals(
            ReadChannel(key = "102", name = "Fictive Two", number = 2, groupKey = "11", stream = StreamRef.ProviderId("9102"), adult = true),
            channels[1],
        )
        assertTrue(channels[2].adult, "is_adult marks a channel adult too")
    }

    // Portals count the archive in hours. A day begun counts: the portal itself refuses what it no longer has.
    @Test
    fun theDepthOfTheReplayIsReadInHours() = runBlocking<Unit> {
        val depths = mapOf("\"72\"" to 3, "25" to 2, "\"1\"" to 1, "0" to null, "\"\"" to null, "-5" to null)

        depths.forEach { (hours, days) ->
            assertEquals(Catchup(days = days), catchupOf(""""tv_archive":1,"tv_archive_duration":$hours"""), hours)
        }
        assertEquals(Catchup(), catchupOf(""""tv_archive":"1""""))
    }

    @Test
    fun theArchiveFlagGoesByEitherName() = runBlocking<Unit> {
        assertEquals(Catchup(days = 1), catchupOf(""""archive":1,"tv_archive_duration":"24""""))
        assertNull(catchupOf(""""archive":0,"tv_archive_duration":"24""""))
    }

    private suspend fun catchupOf(fields: String): Catchup? {
        serve("handshake.json", "profile.json")
        val entry = """{"id":"1","name":"Fictive","cmd":"ffmpeg http://localhost/ch/1_",$fields}"""
        server.enqueue(MockResponse.Builder().body("""{"js":{"total_items":1,"max_page_items":14,"data":[$entry]}}""").build())
        return reader().channels(secrets).toList().single().catchup
    }

    @Test
    fun playbackUrlCreatesALinkOnEveryCall() = runBlocking<Unit> {
        serve("handshake.json", "profile.json", "create_link.json", "create_link.json")
        val reader = reader()

        val first = reader.playbackUrl(StreamRef.ProviderId("9102"), secrets)
        val second = reader.playbackUrl(StreamRef.ProviderId("9102"), secrets)

        assertEquals(PLAY_URL, first)
        assertEquals(PLAY_URL, second)
        val links = server.requests().filter { it.url.queryParameter("action") == "create_link" }
        assertEquals(2, links.size)
        links.forEach {
            assertEquals("itv", it.url.queryParameter("type"))
            assertEquals("ffmpeg http://localhost/ch/9102_", it.url.queryParameter("cmd"))
            assertEquals("Bearer $TOKEN_ONE", it.headers["Authorization"])
        }
    }

    @Test
    fun refusedTokenHandshakesAgainAndResumesTheSamePage() = runBlocking<Unit> {
        serve("handshake.json", "profile.json", "channels_page1.json")
        server.enqueue(MockResponse.Builder().code(401).build())
        serve("handshake_second.json", "profile.json", "channels_page2.json", "channels_page3.json")

        val channels = reader().channels(secrets).toList()

        assertEquals(listOf("101", "102", "103", "104", "106", "107"), channels.map { it.key })
        val requests = server.requests()
        assertEquals(listOf("1", "2", "2", "3"), requests.filter { it.isPage() }.map { it.url.queryParameter("p") })
        assertEquals(2, requests.count { it.url.queryParameter("action") == "handshake" })
        assertEquals("Bearer $TOKEN_TWO", requests.last().headers["Authorization"])
    }

    @Test
    fun authorizationFailedBodyReadsAsARefusedToken() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")
        server.enqueue(MockResponse.Builder().body("Authorization failed.").build())
        serve("handshake_second.json", "profile.json", "genres.json")

        val categories = reader().categories(secrets)

        assertEquals(3, categories.size)
        assertEquals(2, server.requests().count { it.url.queryParameter("action") == "handshake" })
    }

    @Test
    fun secondRefusalAfterANewHandshakeFailsWithAuthRefused() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")
        server.enqueue(MockResponse.Builder().code(401).build())
        serve("handshake_second.json", "profile.json")
        server.enqueue(MockResponse.Builder().code(401).build())

        val failure = assertFails { reader().categories(secrets) }

        assertIs<StalkerException.AuthRefused>(failure)
        assertNoSecrets(failure)
        assertEquals(6, server.requestCount)
    }

    /** The provider's limit of connections answers so: it is no refusal of the device. */
    @Test
    fun aLinkRefusedForAnotherReasonKeepsItsStatus() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")
        val reader = reader()
        for ((index, status) in listOf(403, 509).withIndex()) {
            server.enqueue(MockResponse.Builder().code(status).build())

            val failure = assertFails { reader.playbackUrl(StreamRef.ProviderId("9102"), secrets) }

            assertEquals(status, assertIs<NetException.HttpStatus>(failure).code)
            assertEquals(3 + index, server.requestCount, "the session is kept")
        }
    }

    @Test
    fun handshakeWithoutTokenFailsWithAuthRefused() = runBlocking<Unit> {
        serve("handshake_without_token.json")

        val failure = assertFails { reader().categories(secrets) }

        assertIs<StalkerException.AuthRefused>(failure)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun unreadableProfileEchoingSecretsFailsWithoutThem() = runBlocking<Unit> {
        serve("handshake.json", "profile_broken.json")

        val failure = assertFails { reader().categories(secrets) }

        assertIs<StalkerException.InvalidResponse>(failure)
        assertNoSecrets(failure)
    }

    @Test
    fun serverErrorFailsWithoutSecretsNorAddress() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")
        server.enqueue(MockResponse.Builder().code(500).build())

        val failure = assertFails { reader().categories(secrets) }

        assertNoSecrets(failure)
    }

    @Test
    fun secretsOfAnotherKindAreRefusedWithoutTheirValue() = runBlocking<Unit> {
        val failure = assertFails { reader().categories(SourceSecrets.Xtream(FICTIVE_MAC, FICTIVE_SERIAL)) }

        assertIs<IllegalArgumentException>(failure)
        assertNoSecrets(failure)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun playbackOfAnAddressIsRefused() = runBlocking<Unit> {
        val failure = assertFails { reader().playbackUrl(StreamRef.Address("http://stream.example.invalid/1.ts"), secrets) }

        assertIs<IllegalArgumentException>(failure)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun invalidPortalAddressFailsWithoutQuotingIt() {
        val failure = assertFailsWith<IllegalArgumentException> {
            StalkerReader("http://portal.example.invalid:notaport/private-prefix/portal.php", net())
        }

        assertFalse(failure.toString().contains("private-prefix"), "quotes the address: $failure")
        assertNull(failure.cause)
    }

    @Test
    fun aRedirectToAnotherHostIsRefusedAndTheCookieNeverLeaves() = runBlocking<Unit> {
        MockWebServer().use { other ->
            other.start()
            val host = if (other.hostName == "localhost") "127.0.0.1" else "localhost"
            val elsewhere = other.url("/portal.php").newBuilder().host(host).build()
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", elsewhere.toString()).build())

            val failure = assertFails { reader().categories(secrets) }

            assertIs<NetException.CrossHostRedirect>(failure)
            assertEquals(0, other.requestCount)
            assertNoSecrets(failure)
        }
    }

    @Test
    fun aListLongerThanThePageCapStopsWithTooManyPages() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")
        // Every page differs: only the cap ends a list whose count is overstated.
        (1..4).forEach { server.enqueue(MockResponse.Builder().body(overstatedPage(100 + it)).build()) }

        val failure = assertFails { reader(maxPages = 3).channels(secrets).toList() }

        assertIs<StalkerException.TooManyPages>(failure)
        assertEquals(3, server.requests().count { it.isPage() })
        assertNoSecrets(failure)
    }

    @Test
    fun aPortalUpgradingToHttpsOnTheSameHostIsFollowedWithItsCookie() = runBlocking<Unit> {
        val upgrade = RedirectingInterceptor.upgradingToHttps(server)
        serve("handshake.json", "profile.json", "genres.json")
        val reader = StalkerReader(
            apiUrl = "http://portal.example/portal.php",
            net = NetClient(OkHttpClient.Builder().addInterceptor(upgrade).build(), NetConfig(appVersion = "1.0"), Dispatchers.IO),
        )

        assertTrue(reader.categories(secrets).isNotEmpty())
        assertTrue(upgrade.seen.any { it.scheme == "https" })
        server.requests().forEach { assertEquals(FICTIVE_MAC, cookie(it, "mac")) }
    }

    @Test
    fun aPageRepeatingThePreviousOneEndsTheList() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")
        // A portal ignoring `p` repeats the same non-empty page for ever.
        repeat(4) { server.enqueue(MockResponse.Builder().body(LIST_OVERSTATED).build()) }

        val channels = reader().channels(secrets).toList()

        assertEquals(listOf("101"), channels.map { it.key })
        assertEquals(2, server.requests().count { it.isPage() })
    }

    // --- what is on now

    private fun answer(body: String) = server.enqueue(MockResponse.Builder().body(body).build())

    private fun refuse() = server.enqueue(MockResponse.Builder().code(401).build())

    private fun actions() = server.requests().map { it.url.queryParameter("action") }

    @Test
    fun theShortGuideOfAChannelIsRead() = runBlocking<Unit> {
        serve("handshake.json", "profile.json", "short_epg.json")

        val programmes = reader().also { it.connect(secrets) }.shortGuide("101", secrets)

        assertEquals(
            listOf(
                ShortProgramme(Instant.fromEpochSeconds(1_797_249_600), Instant.fromEpochSeconds(1_797_253_200), "Fictive News", "All of the day"),
                ShortProgramme(Instant.fromEpochSeconds(1_797_253_200), Instant.fromEpochSeconds(1_797_256_800), "Fictive Film", null),
            ),
            programmes,
        )
        val request = server.requests().last()
        assertEquals(
            listOf("itv", "get_short_epg", "101", "4"),
            listOf("type", "action", "ch_id", "size").map { request.url.queryParameter(it) },
        )
    }

    @Test
    fun aShortGuideThatIsNoListHoldsNothing() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")
        listOf("""{"js":[]}""", """{"js":false}""", """{"js":{"data":1}}""").forEach(::answer)
        val reader = reader()
        reader.connect(secrets)

        repeat(3) { assertEquals(emptyList(), reader.shortGuide("101", secrets)) }
    }

    @Test
    fun theShortGuideOpensNoSession() = runBlocking<Unit> {
        val reader = reader()
        assertNull(reader.shortGuide("101", secrets))
        assertEquals(0, server.requestCount)
        serve("handshake.json", "profile.json", "create_link.json", "short_epg.json")
        reader.playbackUrl(StreamRef.ProviderId("101"), secrets)

        assertEquals(2, reader.shortGuide("101", secrets)?.size)

        assertEquals(listOf("handshake", "get_profile", "create_link", "get_short_epg"), actions())
    }

    /** It would end the session of another device; nor is the same token sent again each time. */
    @Test
    fun aTokenRefusedToTheShortGuideIsLeftToThePlayback() = runBlocking<Unit> {
        serve("handshake.json", "profile.json")
        val reader = reader()
        reader.connect(secrets)
        refuse()
        assertNull(reader.shortGuide("101", secrets))
        assertNull(reader.shortGuide("101", secrets))
        assertEquals(3, server.requestCount)

        serve("handshake_second.json", "profile.json", "create_link.json", "short_epg.json")
        reader.playbackUrl(StreamRef.ProviderId("101"), secrets)
        assertEquals(2, reader.shortGuide("101", secrets)?.size)

        val requests = server.requests()
        assertEquals(
            listOf("handshake", "get_profile", "get_short_epg", "handshake", "get_profile", "create_link", "get_short_epg"),
            requests.map { it.url.queryParameter("action") },
        )
        assertEquals("Bearer $TOKEN_TWO", requests.last().headers["Authorization"])
    }

    /** Nor does it wait for the session the channel opens, which may take long. */
    @Test
    fun theShortGuideDoesNotWaitForASessionBeingOpened() = runBlocking<Unit> {
        val opened = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                opened.await(5, TimeUnit.SECONDS)
                return MockResponse(body = """{"js":{"token":"$TOKEN_ONE"}}""")
            }
        }
        val reader = reader()
        val channel = async(Dispatchers.IO) { reader.connect(secrets) }
        server.next()

        assertNull(withTimeout(2_000) { reader.shortGuide("101", secrets) })

        opened.countDown()
        channel.await()
    }

    /** Another channel may open a session while the request is on its way: its token serves at once. */
    @Test
    fun aTokenChangedMeanwhileServesTheShortGuide() = runBlocking<Unit> {
        val reader = reader()
        serve("handshake.json", "profile.json")
        reader.connect(secrets)
        val asked = CountDownLatch(1)
        val opened = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.queryParameter("action")) {
                "get_short_epg" -> if (request.headers["Authorization"] == "Bearer $TOKEN_ONE") {
                    asked.countDown()
                    opened.await(5, TimeUnit.SECONDS)
                    MockResponse(code = 401)
                } else {
                    MockResponse(body = """{"js":[{"name":"News","start_timestamp":"1","stop_timestamp":"2"}]}""")
                }
                "create_link" -> if (request.headers["Authorization"] == "Bearer $TOKEN_ONE") MockResponse(code = 401) else MockResponse(body = """{"js":{"cmd":"ffmpeg http://stream.invalid/play"}}""")
                "handshake" -> MockResponse(body = """{"js":{"token":"$TOKEN_TWO"}}""")
                else -> MockResponse(body = """{"js":{}}""")
            }
        }
        val guide = async(Dispatchers.IO) { reader.shortGuide("101", secrets) }
        withContext(Dispatchers.IO) { asked.await(5, TimeUnit.SECONDS) }

        reader.playbackUrl(StreamRef.ProviderId("101"), secrets)
        opened.countDown()

        assertEquals(listOf("News"), guide.await()?.map { it.title })
    }

    @Test
    fun thePageCapIsTwoThousandPages() {
        assertEquals(2_000, StalkerReader.MAX_PAGES)
    }

    @Test
    fun readerNamesItsHostOnly() {
        val text = reader().toString()

        assertTrue(text.contains(server.hostName), text)
        assertFalse(text.contains("portal.php"), text)
    }

    private fun reader(maxPages: Int = StalkerReader.MAX_PAGES) =
        StalkerReader(apiUrl = server.url("/portal.php").toString(), net = net(), maxPages = maxPages)

    private fun net() = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)

    private fun serve(vararg resources: String) = resources.forEach { resource ->
        val text = checkNotNull(javaClass.getResource("/stalker/$resource")) { resource }.readText()
        server.enqueue(MockResponse.Builder().body(text).build())
    }

    private fun MockWebServer.requests(): List<RecordedRequest> = List(requestCount) { next() }

    // Bounded: a request never sent fails the test instead of blocking it.
    private fun MockWebServer.next(): RecordedRequest = checkNotNull(takeRequest(5, TimeUnit.SECONDS)) { "no request" }

    private fun RecordedRequest.isPage() = url.queryParameter("action") == "get_ordered_list"

    private fun cookie(request: RecordedRequest, name: String): String? =
        request.headers["Cookie"]?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8) }

    private suspend fun assertFails(block: suspend () -> Unit): Throwable =
        runCatching { block() }.exceptionOrNull() ?: throw AssertionError("expected a failure")

    private fun assertNoSecrets(failure: Throwable) {
        val texts = listOf(failure.message.orEmpty(), failure.toString())
        val forms = listOf(FICTIVE_MAC, "00%3A1A%3A79", FICTIVE_SERIAL, TOKEN_ONE, TOKEN_TWO, "portal.php", server.hostName + ":")
        texts.forEach { text -> forms.forEach { assertFalse(text.contains(it), "leaks a secret: $text") } }
        if (failure !is IllegalArgumentException) assertNull(failure.cause)
    }

    private companion object {
        const val FICTIVE_MAC = "00:1A:79:0F:1C:7E"
        const val FICTIVE_SERIAL = "FICTIVE0SERIAL"
        const val TOKEN_ONE = "FICTIVE0TOKEN0ONE"
        const val TOKEN_TWO = "FICTIVE0TOKEN0TWO"
        const val PLAY_URL = "http://stream.example.invalid/play/live.php?stream=101&play_token=FICTIVE0PLAY"

        // A portal claiming 3000 pages of one channel, whose second page is already empty.
        const val LIST_OVERSTATED = """{"js":{"total_items":"3000","max_page_items":1,"data":[
            {"id":"101","name":"Fictive One","number":"1","cmd":"ffmpeg http://localhost/ch/101_"}]}}"""
        fun overstatedPage(id: Int) = """{"js":{"total_items":"3000","max_page_items":1,"data":[
            {"id":"$id","name":"Fictive $id","number":"$id","cmd":"ffmpeg http://localhost/ch/${id}_"}]}}"""

        const val EMPTY_PAGE = """{"js":{"total_items":"3000","max_page_items":1,"data":[]}}"""
    }
}
