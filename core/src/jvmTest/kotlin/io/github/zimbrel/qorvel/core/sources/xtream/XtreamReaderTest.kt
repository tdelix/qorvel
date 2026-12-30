package io.github.zimbrel.qorvel.core.sources.xtream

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
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.BufferedSink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

// Fictive provider answers only (resources/xtream/), served by a local MockWebServer.
class XtreamReaderTest {

    private val server = MockWebServer()
    private val secrets = SourceSecrets.Xtream(FICTIVE_USER, FICTIVE_PASSWORD)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() = server.close()

    @Test
    fun accountInfoReadsStatusExpiryAndConnections() = runBlocking<Unit> {
        serve("user_info_active.json")

        val account = reader().accountInfo(secrets)

        val formats = setOf(XtreamStreamFormat.HLS, XtreamStreamFormat.TS)
        assertEquals(XtreamAccount("Active", Instant.fromEpochSeconds(1_830_297_600), 2, 1, "Europe/Brussels", formats), account)
    }

    @Test
    fun accountInfoReadsTheFormatsItKnowsWhateverTheirCase() = runBlocking<Unit> {
        val answers = listOf(
            """["M3U8","rtmp"]""" to setOf(XtreamStreamFormat.HLS),
            """[" Ts "]""" to setOf(XtreamStreamFormat.TS),
            """["rtmp",null,7,{"a":1}]""" to emptySet(),
            "[]" to emptySet(),
            "null" to emptySet(),
            """"ts"""" to emptySet(),
        )
        answers.forEach { (formats, _) ->
            server.enqueue(MockResponse.Builder().body("""{"user_info":{"auth":1,"allowed_output_formats":$formats}}""").build())
        }

        assertEquals(answers.map { it.second }, answers.map { reader().accountInfo(secrets).outputFormats })
    }

    @Test
    fun accountInfoReadsTheZoneOfTheServerWhenItTellsOne() = runBlocking<Unit> {
        val user = """"user_info":{"auth":1,"status":"Active"}"""
        listOf("""{$user,"server_info":{"timezone":"Europe/Brussels"}}""", """{$user,"server_info":{"timezone":""}}""", "{$user}")
            .forEach { server.enqueue(MockResponse.Builder().body(it).build()) }

        val zones = List(3) { reader().accountInfo(secrets).serverTimeZone }

        assertEquals(listOf("Europe/Brussels", null, null), zones)
    }

    @Test
    fun requestCarriesUrlEncodedCredentialsIntact() = runBlocking<Unit> {
        serve("user_info_active.json")

        reader().accountInfo(secrets)

        val url = server.takeRequest().url
        assertEquals("/player_api.php", url.encodedPath)
        assertEquals(FICTIVE_USER, url.queryParameter("username"))
        assertEquals(FICTIVE_PASSWORD, url.queryParameter("password"))
        assertNull(url.queryParameter("action"))
    }

    @Test
    fun numbersAsNumbersOrStringsAndNullExpiryAreTolerated() = runBlocking<Unit> {
        serve("user_info_numbers.json")

        val account = reader().accountInfo(secrets)

        assertEquals(XtreamAccount("Active", null, 2, 0), account)
    }

    @Test
    fun accountWithoutStatusNorExpiryIsUsable() = runBlocking<Unit> {
        serve("user_info_minimal.json")

        assertEquals(XtreamAccount(null, null, null, null), reader().accountInfo(secrets))
    }

    @Test
    fun refusedAccountFailsWithAuthRefused() = runBlocking<Unit> {
        serve("user_info_refused.json")

        assertNoCredentials(assertFailsWith<XtreamException.AuthRefused> { reader().accountInfo(secrets) })
    }

    @Test
    fun expiredStatusFailsWithAccountExpired() = runBlocking<Unit> {
        serve("user_info_expired_status.json")

        val failure = assertFailsWith<XtreamException.AccountExpired> { reader().accountInfo(secrets) }

        assertEquals(Instant.fromEpochSeconds(1_767_225_600), failure.expiresAt)
        assertNoCredentials(failure)
    }

    @Test
    fun pastExpiryDateFailsWithAccountExpiredEvenWhenStatusIsActive() = runBlocking<Unit> {
        serve("user_info_expired_date.json")

        val failure = assertFailsWith<XtreamException.AccountExpired> { reader().accountInfo(secrets) }

        assertEquals(Instant.fromEpochSeconds(1_767_225_600), failure.expiresAt)
    }

    @Test
    fun bannedAccountFailsWithAccountDisabled() = runBlocking<Unit> {
        serve("user_info_banned.json")

        assertNoCredentials(assertFailsWith<XtreamException.AccountDisabled> { reader().accountInfo(secrets) })
    }

    @Test
    fun unreadableAnswerEchoingCredentialsFailsWithoutThem() = runBlocking<Unit> {
        serve("user_info_broken.json")

        assertNoCredentials(assertFailsWith<XtreamException.InvalidResponse> { reader().accountInfo(secrets) })
    }

    @Test
    fun serverErrorFailsWithoutCredentials() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().code(500).build())

        assertNoCredentials(assertFailsWith<NetException.HttpStatus> { reader().accountInfo(secrets) })
    }

    // A panel refusing the credentials by status is a refusal, not a network failure.
    @Test
    fun unauthorizedOrForbiddenStatusFailsWithAuthRefusedOnEveryCall() = runBlocking<Unit> {
        val calls: List<suspend (XtreamReader) -> Unit> = listOf(
            { it.accountInfo(secrets) },
            { it.categories(secrets) },
            { it.channels(secrets).toList() },
        )
        for (code in listOf(401, 403)) {
            for (call in calls) {
                server.enqueue(MockResponse.Builder().code(code).body("""{"user_info":{"username":"$FICTIVE_USER"}}""").build())

                val failure = assertFailsWith<XtreamException.AuthRefused>("status $code") { call(reader()) }

                // Leaving channelFlow, the coroutines' stack trace recovery (tests run with assertions on)
                // copies the exception and chains the original: same class, same fixed message.
                val original = failure.cause
                if (original != null) assertIs<XtreamException.AuthRefused>(original)
                assertNoCredentials(original ?: failure)
                assertFalse(failure.toString().contains(FICTIVE_USER), "status $code")
            }
        }
    }

    @Test
    fun notFoundStaysAnHttpStatusFailure() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().code(404).build())

        val failure = assertFailsWith<NetException.HttpStatus> { reader().accountInfo(secrets) }

        assertEquals(404, failure.code)
    }

    @Test
    fun secretsOfAnotherKindAreRefusedWithoutTheirValue() = runBlocking<Unit> {
        val failure = assertFailsWith<IllegalArgumentException> {
            reader().categories(SourceSecrets.M3u("http://fictive.example/get.php?username=$FICTIVE_USER"))
        }

        assertNoCredentials(failure)
    }

    @Test
    fun categoriesComeInDeliveryOrder() = runBlocking<Unit> {
        serve("live_categories.json")

        val categories = reader().categories(secrets)

        assertEquals(
            listOf(
                ReadCategory("12", "Fictive News", 0),
                ReadCategory("7", "Fictive Sports", 1),
                ReadCategory("30", "Fictive Kids", 2),
            ),
            categories,
        )
        assertEquals("get_live_categories", server.takeRequest().url.queryParameter("action"))
    }

    @Test
    fun aPanelUpgradingToHttpsOnTheSameHostIsFollowed() = runBlocking<Unit> {
        val upgrade = RedirectingInterceptor.upgradingToHttps(server)
        serve("live_categories.json")
        val reader = XtreamReader(
            baseUrl = "http://panel.example",
            net = NetClient(OkHttpClient.Builder().addInterceptor(upgrade).build(), NetConfig(appVersion = "1.0"), Dispatchers.IO),
            clock = FixedClock(NOW),
        )

        assertEquals(3, reader.categories(secrets).size)
        assertEquals(listOf("http", "https"), upgrade.seen.map { it.scheme })
        assertEquals(FICTIVE_USER, server.takeRequest().url.queryParameter("username"))
    }

    @Test
    fun categoriesPastTenThousandAreIgnored() = runBlocking<Unit> {
        val body = (0 until 10_005).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"C$it"}""" }
        server.enqueue(MockResponse.Builder().body(body).build())

        val categories = reader().categories(secrets)

        assertEquals(10_000, categories.size)
        assertEquals(ReadCategory("9999", "C9999", 9_999), categories.last())
    }

    @Test
    fun categoriesAnsweredByARefusalFailWithAuthRefused() = runBlocking<Unit> {
        serve("user_info_refused.json")

        assertFailsWith<XtreamException.AuthRefused> { reader().categories(secrets) }
    }

    /** Some panels answer the list of an expired account with its account alone: the end it gives is not lost. */
    @Test
    fun aListAnsweredByAnExpiredAccountFailsWithItsEnd() = runBlocking<Unit> {
        listOf("user_info_expired_status.json", "user_info_expired_date.json").forEach { resource ->
            serve(resource)

            val failure = assertFailsWith<XtreamException.AccountExpired>(resource) { reader().categories(secrets) }

            assertEquals(Instant.fromEpochSeconds(1_767_225_600), failure.expiresAt, resource)
            assertNoCredentials(failure)
        }
    }

    @Test
    fun channelsCarryEveryLiveStreamField() = runBlocking<Unit> {
        serve("live_streams.json")

        val channels = reader().channels(secrets).toList()

        assertEquals(
            listOf(
                ReadChannel(
                    key = "1001",
                    name = "Fictive One HD",
                    number = 1,
                    groupKey = "12",
                    logoUrl = "http://logos.fictive.example/one.png",
                    tvgId = "one.fictive",
                    catchup = Catchup(days = 7),
                    stream = StreamRef.ProviderId("1001"),
                    adult = false,
                ),
                ReadChannel(
                    key = "1002",
                    name = "Fictive Two",
                    number = 2,
                    groupKey = "7",
                    stream = StreamRef.ProviderId("1002"),
                    adult = true,
                ),
            ),
            channels,
        )
        assertEquals("get_live_streams", server.takeRequest().url.queryParameter("action"))
    }

    @Test
    fun channelVariantsAreToleratedAndEntriesWithoutValidIdSkipped() = runBlocking<Unit> {
        serve("live_streams_variants.json")

        val channels = reader().channels(secrets).toList()

        assertEquals(
            listOf(
                ReadChannel(
                    key = "1003",
                    name = "Fictive Three",
                    number = 3,
                    groupKey = "30",
                    catchup = Catchup(days = 3),
                    stream = StreamRef.ProviderId("1003"),
                    adult = true,
                ),
                ReadChannel(
                    key = "1005",
                    name = "Fictive \"Five\" é",
                    catchup = Catchup(days = null),
                    stream = StreamRef.ProviderId("1005"),
                ),
            ),
            channels,
        )
    }

    @Test
    fun channelsAnsweredByARefusalFailWithAuthRefused() = runBlocking<Unit> {
        serve("user_info_refused.json")

        assertFailsWith<XtreamException.AuthRefused> { reader().channels(secrets).toList() }
    }

    @Test
    fun oversizedEntryFailsWithInvalidResponseInsteadOfGrowingWithoutBound() = runBlocking<Unit> {
        val name = "x".repeat(JsonArrayStream.MAX_PART_SIZE)
        server.enqueue(MockResponse.Builder().body("""[{"stream_id":1,"name":"$name"}]""").build())

        assertFailsWith<XtreamException.InvalidResponse> { reader().channels(secrets).toList() }
    }

    @Test
    fun firstChannelArrivesBeforeTheServerHasSentTheWholeList() = runBlocking<Unit> {
        val firstChannelReceived = CountDownLatch(1)
        val serverWaitedInVain = AtomicBoolean(false)
        val head = """[{"num":1,"name":"Fictive One","stream_id":1001},"""
        val tail = """{"num":2,"name":"Fictive Two","stream_id":1002}]"""
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = (head + tail).encodeToByteArray().size.toLong()

            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8(head)
                sink.flush()
                // A reader that waits for the whole array never signals here.
                if (!firstChannelReceived.await(10, TimeUnit.SECONDS)) serverWaitedInVain.set(true)
                sink.writeUtf8(tail)
                sink.flush()
            }
        }).build())

        val names = mutableListOf<String>()
        withTimeout(20_000) {
            reader().channels(secrets).collect {
                names += it.name
                firstChannelReceived.countDown()
            }
        }

        assertEquals(listOf("Fictive One", "Fictive Two"), names)
        assertFalse(serverWaitedInVain.get(), "the first channel only arrived with the whole list")
    }

    @Test
    fun bodyCutMidListFailsAsANetworkFailure() = runBlocking<Unit> {
        val sent = """[{"num":1,"name":"Fictive One","stream_id":1001},{"num":2,"name":"Fic"""
        // The announced length is never reached: the connection closes in the middle of the list.
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = 4096L

            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8(sent)
                sink.flush()
            }
        }).onResponseEnd(SocketEffect.ShutdownConnection).build())

        val failure = assertFails { reader().channels(secrets).toList() }

        assertIs<NetException>(failure)
    }

    @Test
    fun stoppingTheCollectionEarlyRaisesNothing() = runBlocking<Unit> {
        serve("live_streams.json")

        val first = reader().channels(secrets).take(1).toList()

        assertEquals(listOf("1001"), first.map { it.key })
    }

    @Test
    fun invalidBaseAddressFailsWithoutQuotingIt() {
        val failure = assertFailsWith<IllegalArgumentException> {
            XtreamReader(INVALID_BASE, NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO), FixedClock(NOW))
        }

        assertFalse(failure.toString().contains("private-prefix"), "quotes the address: $failure")
        assertNull(failure.cause)
    }

    @Test
    fun iconWithASchemeOtherThanHttpIsDropped() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(ICON_SCHEMES).build())

        val channels = reader().channels(secrets).toList()

        assertEquals(
            listOf("https://logos.fictive.example/1.png", null, null, null),
            channels.map { it.logoUrl },
        )
    }

    @Test
    fun readerNamesItsHostOnly() {
        val text = reader().toString()

        assertTrue(text.contains(server.hostName), text)
        assertFalse(text.contains(FICTIVE_USER), text)
    }

    // --- what is on now

    private fun answer(body: String) = server.enqueue(MockResponse.Builder().body(body).build())

    /** One listing around its [title], as the panels encode it. */
    private fun listing(title: String) = """{"epg_listings":[{"title":"$title","start_timestamp":"1797249600","stop_timestamp":"1797253200"}]}"""

    @Test
    fun theShortGuideOfAChannelIsRead() = runBlocking<Unit> {
        serve("short_epg.json")

        val programmes = reader().shortGuide("7", secrets)

        // By the timestamps: the texts of the times are those of the server, two hours later here.
        assertEquals(
            listOf(
                ShortProgramme(Instant.fromEpochSeconds(1_797_249_600), Instant.fromEpochSeconds(1_797_253_200), "Météo fictive", "Toute la journée"),
                ShortProgramme(Instant.fromEpochSeconds(1_797_253_200), Instant.fromEpochSeconds(1_797_256_800), "Film", null),
            ),
            programmes,
        )
        val request = server.takeRequest()
        assertEquals(listOf("get_short_epg", "7", "4"), listOf("action", "stream_id", "limit").map { request.url.queryParameter(it) })
    }

    @Test
    fun aTitleOfTheShortGuideIsReadEncodedOrNot() = runBlocking<Unit> {
        val reader = reader()
        // Padded, not padded, and three that are not base64 of a text.
        for ((sent, read) in listOf("Rmlsbcipe" to "Rmlsbcipe", "TmV3cw==" to "News", "TmV3cw" to "News", "Le film !" to "Le film !", "////" to "////")) {
            answer(listing(sent))
            assertEquals(read, reader.shortGuide("7", secrets)?.single()?.title, sent)
        }
    }

    /** `Film` and `Kids` are base64 as well: the others of the answer, or what they would read as, tell them apart. */
    @Test
    fun plainTitlesThatLookEncodedAreReadAsTheyAre() = runBlocking<Unit> {
        fun listings(vararg titles: String) = titles.joinToString(",", """{"epg_listings":[""", "]}") {
            """{"title":"$it","start_timestamp":"1797249600","stop_timestamp":"1797253200"}"""
        }
        val reader = reader()
        for (titles in listOf(listOf("Film"), listOf("Kids", "Le film !"))) {
            answer(listings(*titles.toTypedArray()))
            assertEquals(titles, reader.shortGuide("7", secrets)?.map { it.title })
        }
    }

    /** `Q2luw6ltYQ==` is "Cinéma", `Q2lu6W1h` the same in another encoding: it does not leave the others encoded. */
    @Test
    fun anUnreadableTitleDoesNotSpoilTheOthers() = runBlocking<Unit> {
        fun listing(title: String) = """{"title":"$title","start_timestamp":"1797249600","stop_timestamp":"1797253200"}"""
        answer("""{"epg_listings":[${listing("Q2luw6ltYQ==")},${listing("Q2lu6W1h")}]}""")

        val titles = reader().shortGuide("7", secrets)?.map { it.title }

        assertEquals(listOf("Cinéma", "Cin\uFFFDma"), titles)
    }

    @Test
    fun aShortGuideWithoutListingsHoldsNothing() = runBlocking<Unit> {
        val reader = reader()
        for (body in listOf("""{"epg_listings":[]}""", """{"epg_listings":null}""", "{}", "[]")) {
            answer(body)
            assertEquals(emptyList(), reader.shortGuide("7", secrets), body)
        }
    }

    @Test
    fun aShortGuideRefusedOrUnreadableFailsWithoutCredentials() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().code(403).build())
        assertNoCredentials(assertFails { reader().shortGuide("7", secrets) }.also { assertTrue(it is XtreamException.AuthRefused) })
        answer("""{"epg_listings":[ fictive-user""")
        assertNoCredentials(assertFails { reader().shortGuide("7", secrets) }.also { assertTrue(it is XtreamException.InvalidResponse) })
    }

    private fun reader() = XtreamReader(
        baseUrl = server.url("/").toString(),
        net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO),
        clock = FixedClock(NOW),
    )

    private fun serve(resource: String) {
        val text = checkNotNull(javaClass.getResource("/xtream/$resource")) { resource }.readText()
        server.enqueue(MockResponse.Builder().body(text).build())
    }

    private suspend fun assertFails(block: suspend () -> Unit): Throwable =
        runCatching { block() }.exceptionOrNull() ?: throw AssertionError("expected a failure")

    private fun assertNoCredentials(failure: Throwable) {
        val texts = listOf(failure.message.orEmpty(), failure.toString())
        val forms = listOf(FICTIVE_USER, FICTIVE_PASSWORD, "p%40ss", "p@ss")
        texts.forEach { text -> forms.forEach { assertFalse(text.contains(it), "leaks a credential: $text") } }
        if (failure !is IllegalArgumentException) assertNull(failure.cause)
    }

    private class FixedClock(private val instant: Instant) : Clock {
        override fun now(): Instant = instant
    }

    private companion object {
        const val FICTIVE_USER = "fictive-user"
        const val FICTIVE_PASSWORD = "p@ss&x#1"
        const val INVALID_BASE = "http://fictive.example:notaport/private-prefix/"
        const val ICON_SCHEMES = """[
            {"stream_id":1,"name":"A","stream_icon":"https://logos.fictive.example/1.png"},
            {"stream_id":2,"name":"B","stream_icon":"file:///data/fictive.png"},
            {"stream_id":3,"name":"C","stream_icon":"javascript:alert(1)"},
            {"stream_id":4,"name":"D","stream_icon":"/relative/4.png"}]"""

        // 2026-12-12T10:00:00Z: after the fictive expired date, before the active one.
        val NOW: Instant = Instant.fromEpochMilliseconds(1_797_069_600_000)
    }
}
