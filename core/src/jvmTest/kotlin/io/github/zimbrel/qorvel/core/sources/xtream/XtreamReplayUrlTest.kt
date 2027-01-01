package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.catchup.ReplayAddress
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.epg.shownAt
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Instant

// Fictive credentials and answers only. Addresses are compared by their decoded parts, never printed.
class XtreamReplayUrlTest {

    private val server = MockWebServer()
    private val secrets = SourceSecrets.Xtream(FICTIVE_USER, FICTIVE_PASSWORD)
    private val channel = ReadChannel(key = "1001", name = "Fictive One", catchup = Catchup(days = 7), stream = StreamRef.ProviderId("1001"))
    private val evening = slot("2026-12-14T19:30:00Z", "2026-12-14T21:00:00Z")

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun stopServer() = server.close()

    @Test
    fun theStartIsWrittenInTheZoneOfTheServer() = runBlocking<Unit> {
        serveZone("Europe/Brussels")

        val url = replay(evening)

        assertEquals(listOf("timeshift", FICTIVE_USER, FICTIVE_PASSWORD, "90", "2026-12-14:20-30", "1001.ts"), url.pathSegments)
        assertNull(url.query)
        // Panels split the start on its colon: it must not be sent as %3A.
        assertEquals("2026-12-14:20-30", url.encodedPathSegments[4])
    }

    @Test
    fun theStartFollowsTheSummerTimeOfTheServer() = runBlocking<Unit> {
        serveZone("Europe/Brussels")

        val url = replay(slot("2026-07-14T22:30:00Z", "2026-07-14T23:30:00Z"))

        assertEquals("2026-07-15:00-30", url.pathSegments[4])
    }

    @Test
    fun aPathPrefixAndReservedCharactersAreKept() = runBlocking<Unit> {
        serveZone("UTC")

        val url = reader("/panel/").replayUrl(channel, evening, SourceSecrets.Xtream(FICTIVE_USER, "a/b@c&d#e?f")).toUrl()

        assertEquals(listOf("panel", "timeshift", FICTIVE_USER, "a/b@c&d#e?f", "90", "2026-12-14:19-30", "1001.ts"), url.pathSegments)
    }

    // An account may be served HLS only.
    @Test
    fun theReplayIsAskedInTheFormatOfTheSource() = runBlocking<Unit> {
        serveZone("UTC")

        val url = reader(format = XtreamStreamFormat.HLS).replayUrl(channel, evening, secrets).toUrl()

        assertEquals("1001.m3u8", url.pathSegments.last())
    }

    @Test
    fun theOffsetsOfTheGuideAndOfTheSourceMoveTheStart() = runBlocking<Unit> {
        serveZone("UTC")
        val shown = { at: String -> shownAt(Instant.parse(at).toEpochMilliseconds(), guideOffsetMinutes = 60, sourceOffsetMinutes = -15) }

        val url = replay(ReplaySlot(shown("2026-12-14T19:30:00Z"), shown("2026-12-14T21:00:00Z")))

        assertEquals(listOf("90", "2026-12-14:20-15"), url.pathSegments.subList(3, 5))
    }

    // The start has no seconds: the programme is whole only if its length is counted from the minute written.
    @Test
    fun theLengthRunsFromTheMinuteWrittenAndIsRoundedUp() = runBlocking<Unit> {
        serveZone("UTC")

        val url = replay(slot("2026-12-14T20:30:40Z", "2026-12-14T21:30:20Z"))

        assertEquals(listOf("61", "2026-12-14:20-30"), url.pathSegments.subList(3, 5))
    }

    @Test
    fun theStartToldIsThatOfTheMinuteWritten() = runBlocking<Unit> {
        serveZone("UTC")
        serveZone("UTC")

        val late = assertNotNull(reader().replayUrl(channel, slot("2026-12-14T20:40:37Z", "2026-12-14T21:30:00Z"), secrets))
        val onTime = assertNotNull(reader().replayUrl(channel, evening, secrets))

        assertEquals(Instant.parse("2026-12-14T20:40:00Z"), late.startsAt)
        assertEquals(evening.start, onTime.startsAt)
        assertEquals(ReplayStarts.ON_THE_MINUTE, reader().replayStarts(channel))
        assertFalse(FICTIVE_PASSWORD in late.toString(), "leaks a credential")
    }

    // 2:30 comes twice that night in Brussels: written the same, the second time is an hour later.
    @Test
    fun theStartToldIsRightWhenTheClocksGoBack() = runBlocking<Unit> {
        serveZone("Europe/Brussels")
        val reader = reader()

        val starts = listOf("2026-10-25T00:30:20Z", "2026-10-25T01:30:20Z").map { start ->
            val replay = assertNotNull(reader.replayUrl(channel, slot(start, "2026-10-25T03:00:00Z"), secrets))
            replay.toUrl().pathSegments[4] to replay.startsAt
        }

        assertEquals(listOf("2026-10-25:02-30" to Instant.parse("2026-10-25T00:30:00Z"), "2026-10-25:02-30" to Instant.parse("2026-10-25T01:30:00Z")), starts)
    }

    @Test
    fun theZoneIsAskedOnceForSeveralReplays() = runBlocking<Unit> {
        serveZone("UTC")
        val reader = reader()

        repeat(3) { assertNotNull(reader.replayUrl(channel, evening, secrets)) }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun aChannelWithoutReplayGivesNoneAndAsksNothing() = runBlocking<Unit> {
        assertNull(reader().replayUrl(channel.copy(catchup = null), evening, secrets))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun anExpiredAccountIsSaid() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body("""{"user_info":{"auth":1,"status":"Expired"},"server_info":{"timezone":"UTC"}}""").build())

        val failure = assertFailsWith<XtreamException.AccountExpired> { reader().replayUrl(channel, evening, secrets) }

        assertNoCredentials(failure)
    }

    // A guessed zone would play another programme.
    @Test
    fun aServerWithoutAKnownZoneFails() = runBlocking<Unit> {
        listOf("", ""","server_info":{}""", ""","server_info":{"timezone":"Fictive/Nowhere"}""").forEach { serverInfo ->
            server.enqueue(MockResponse.Builder().body("""{"user_info":{"auth":1,"status":"Active"}$serverInfo}""").build())

            val failure = assertFailsWith<XtreamException.InvalidResponse>(serverInfo) { reader().replayUrl(channel, evening, secrets) }

            assertNoCredentials(failure)
        }
    }

    @Test
    fun anAddressOrSecretsOfAnotherKindAreRefusedWithoutTheirValue() = runBlocking<Unit> {
        val address = channel.copy(stream = StreamRef.Address("http://fictive.example/$FICTIVE_USER/$FICTIVE_PASSWORD/1.ts"))

        assertNoCredentials(assertFailsWith<IllegalArgumentException> { reader().replayUrl(address, evening, secrets) })
        assertNoCredentials(
            assertFailsWith<IllegalArgumentException> { reader().replayUrl(channel, evening, SourceSecrets.Stalker(FICTIVE_USER, FICTIVE_PASSWORD)) },
        )
        assertEquals(0, server.requestCount)
    }

    private suspend fun replay(slot: ReplaySlot): HttpUrl = reader().replayUrl(channel, slot, secrets).toUrl()

    private fun ReplayAddress?.toUrl(): HttpUrl = assertNotNull(this, "no replay").url.toHttpUrl()

    private fun serveZone(zone: String) =
        server.enqueue(MockResponse.Builder().body("""{"user_info":{"auth":1,"status":"Active"},"server_info":{"timezone":"$zone"}}""").build())

    private fun reader(path: String = "/", format: XtreamStreamFormat = XtreamStreamFormat.TS) = XtreamReader(
        server.url(path).toString(),
        NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO),
        object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-15T08:00:00Z")
        },
        format,
    )

    private fun assertNoCredentials(failure: Throwable) {
        val text = failure.toString() + failure.cause
        assertFalse(text.contains(FICTIVE_USER) || text.contains(FICTIVE_PASSWORD), "leaks a credential")
    }

    private companion object {
        const val FICTIVE_USER = "fictive-user"
        const val FICTIVE_PASSWORD = "fictive-pass"

        fun slot(start: String, end: String) = ReplaySlot(Instant.parse(start), Instant.parse(end))
    }
}
