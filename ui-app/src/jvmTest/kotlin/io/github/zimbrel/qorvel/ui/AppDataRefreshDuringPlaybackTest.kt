package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.GuideChange
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceState
import java.net.InetAddress
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf

/** What plays goes before the scheduled refreshes of the lists and the guides, as on the TV: an account may allow one connection. Fictive values only. */
class AppDataRefreshDuringPlaybackTest {
    private class SettableClock(@Volatile var instant: Instant) : Clock {
        override fun now(): Instant = instant
    }

    private val clock = SettableClock(Instant.fromEpochMilliseconds(1_797_069_600_000))
    private val support = TestAppData(clock)
    private val data get() = support.data
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val release = CountDownLatch(1)

    @Volatile
    private var isGuideHeld = false

    @Volatile
    private var guideStatus = 200

    @Volatile
    private var moreChannels = ""

    @Volatile
    private var stream = "http://stream.invalid/one"

    @BeforeTest
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                asked += path
                if (!path.endsWith(".xml")) return MockResponse(body = "#EXTM3U\n#EXTINF:-1 tvg-id=\"one\",One\n$stream\n$moreChannels")
                if (isGuideHeld) release.await(30, TimeUnit.SECONDS)
                return if (guideStatus == 200) MockResponse(body = guide()) else MockResponse(code = guideStatus)
            }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        release.countDown()
        support.close()
        server.close()
    }

    /** Its programme is still to come at the next import: a guide without any gives way to nothing. */
    private fun guide(): String {
        val start = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC).format((clock.instant + 40.hours).toJavaInstant())
        return "<tv><channel id=\"one\"/><programme channel=\"one\" start=\"$start\"><title>Film</title></programme></tv>"
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun until(what: String, condition: suspend () -> Boolean) {
        if (!comes({ delay(50) }) { condition() }) error("never: $what; asked $asked")
    }

    /** A source with its list, which allows two connections, and its guide to be imported by the schedule. */
    private suspend fun addGuide(): String {
        val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url(LIST).toString()))
        data.sources.await().setMaxConnections(source, 2)
        data.importer.await().import(source)
        data.open()
        val guides = data.guides.await()
        return guides.add(server.url(GUIDE).toString()).also { guides.link(source, it, GuideOrigin.MANUAL) }
    }

    /** A guide in place, of which nothing is late. */
    private suspend fun addImportedGuide(): String {
        val id = addGuide()
        until("the guide in place") { data.guides.await().hasProgrammes(id) && !isLate(id) && data.guideImporter.await().downloadingNow.value == null }
        asked.clear()
        return id
    }

    private suspend fun isLate(guide: String, after: Duration = Duration.ZERO) = data.guides.await().plans().single { it.id == guide }.isDue(clock.instant + after)

    private suspend fun CoroutineScope.watch(): Job = launch { data.whilePlaying() }.also { until("something plays") { data.priority.isPlaying } }

    @Test
    fun aLateGuideWaitsForTheEndOfWhatPlaysHoweverLong() = test {
        val id = addImportedGuide()
        val playback = watch()
        repeat(3) {
            clock.instant += 7.hours
            data.open()
            delay(700)
        }

        assertFalse(GUIDE in asked, "no guide is asked for while something plays")
        assertTrue(isLate(id), "it stays late, no failure is counted")
        playback.cancelAndJoin()
        until("the guide asked for once nothing plays") { GUIDE in asked }
        until("the guide renewed") { !isLate(id) }
    }

    @Test
    fun aPlaybackStopsTheDownloadOfAGuideAndWaitsForItsEnd() = test {
        val id = addImportedGuide()
        isGuideHeld = true
        clock.instant += 12.hours
        data.open()
        until("the download") { GUIDE in asked }

        val playback = watch()
        data.beforePlaying()

        assertEquals(null, data.guideImporter.await().downloadingNow.value, "the download is over before the stream is asked for")
        assertTrue(data.guides.await().hasProgrammes(id), "the guide of before stays")
        assertTrue(isLate(id), "no failure is counted")
        isGuideHeld = false
        release.countDown()
        asked.clear()
        playback.cancelAndJoin()
        until("the guide asked for again") { GUIDE in asked }
    }

    /** It would never come to a viewer who always watches something. */
    @Test
    fun aGuideWithoutAnyProgrammeIsImportedWhateverPlaysWhereTheAccountAllowsIt() = test {
        watch().also { addImportedGuide() }.cancelAndJoin()
        val id = runOut()
        val playback = watch()

        data.open()

        until("the guide that ran out") { data.guides.await().hasProgrammes(id) }
        playback.cancelAndJoin()
    }

    /** Its programmes are all over. */
    private suspend fun runOut(): String {
        val id = data.guides.await().plans().single().id
        clock.instant += 12.days
        data.guideImporter.await().purgeOrphans()
        assertFalse(data.guides.await().hasProgrammes(id))
        asked.clear()
        return id
    }

    /** What plays would be refused, or would have it refused, as if another device used the account. */
    @Test
    fun aGuideWithoutAnyProgrammeWaitsForTheEndOfWhatPlaysWhereASingleConnectionIsAllowed() = test {
        watch().also { addImportedGuide() }.cancelAndJoin()
        data.sources.await().run { setMaxConnections(all().single().id, 1) }
        val playback = watch()
        val id = runOut()

        data.open()
        delay(700)
        assertFalse(GUIDE in asked, "beside what plays")

        playback.cancelAndJoin()
        until("the guide that ran out") { data.guides.await().hasProgrammes(id) }
    }

    /** Nothing else would tell that what plays is above the cap: it comes whatever the account allows, one that gave way to a channel before too. */
    @Test
    fun aGuideWithoutAnyProgrammeIsImportedWhateverPlaysForAProfileWithARatingCap() = test {
        watch().also { addImportedGuide() }.cancelAndJoin()
        data.sources.await().run { setMaxConnections(all().single().id, 1) }
        val playback = watch()
        val id = runOut()
        data.open()
        delay(700)
        assertFalse(GUIDE in asked, "beside what plays, for whoever may watch all of it")

        data.database.await().profileQueries.run { setRatingCap(12, clock.instant.toEpochMilliseconds(), selectAll().executeAsList().first().id) }
        val source = data.sources.await().all().single().id
        val channel = Channel(source, data.guideMatches.await().matches(source).keys.single())
        // It was put off for long: the channel that waits for it does not.
        assertTrue(data.rated(channel, start = null).first().isAwaited)

        until("the guide that ran out") { data.guides.await().hasProgrammes(id) }
        assertTrue(data.priority.isPlaying)
        playback.cancelAndJoin()
    }

    /** It takes no connection of the account, late or without any programme. */
    @Test
    fun aGuideFromElsewhereComesBesideWhatPlaysWhateverTheAccountAllows() = test {
        MockWebServer().use { elsewhere ->
            val guideAsked = AtomicInteger()
            elsewhere.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse(body = guide()).also { guideAsked.incrementAndGet() }
            }
            elsewhere.start(InetAddress.getByName("127.0.1.1"), 0)
            val port = server.port
            stream = "http://127.0.0.1:$port/one"
            val source = data.sources.await().add("List", null, SourceSecrets.M3u("http://127.0.0.1:$port$LIST"))
            data.importer.await().import(source)
            val playback = watch()
            data.open()
            val guides = data.guides.await()
            val id = guides.add("http://127.0.1.1:${elsewhere.port}$GUIDE").also { guides.link(source, it, GuideOrigin.MANUAL) }
            until("the new guide") { guides.hasProgrammes(id) && !isLate(id) && data.guideImporter.await().downloadingNow.value == null }

            clock.instant += 13.hours
            data.open()
            until("the late guide") { guideAsked.get() == 2 && !isLate(id) }
            assertEquals(emptySet(), data.openingRefreshes.begin(), "nothing to wait for")
            assertTrue(data.priority.isPlaying)
            playback.cancelAndJoin()
        }
    }

    /** A guide at [address] of another server than the source's, which answers [answer], while a channel plays. Returns what was asked there, once something was where it [isAsked]. */
    private suspend fun CoroutineScope.besideAChannel(address: (at: String) -> String, answer: () -> MockResponse = { MockResponse(body = guide()) }, isAsked: Boolean = false, before: suspend (at: String) -> Unit = {}): List<String> =
        MockWebServer().use { elsewhere ->
            val there = CopyOnWriteArrayList<String>()
            elsewhere.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = answer().also { there += request.url.encodedPath }
            }
            elsewhere.start(InetAddress.getByName("127.0.1.1"), 0)
            val at = "http://127.0.1.1:${elsewhere.port}"
            if (stream.endsWith(".invalid/one")) stream = "http://127.0.0.1:${server.port}/one"
            val source = data.sources.await().add("List", null, SourceSecrets.M3u("http://127.0.0.1:${server.port}$LIST"))
            data.importer.await().import(source)
            before(at)
            val playback = watch()
            data.open()
            val guides = data.guides.await()
            val id = guides.add(address(at)).also { guides.link(source, it, GuideOrigin.MANUAL) }
            if (isAsked) until("the guide is asked for") { there.isNotEmpty() }
            delay(1_500)
            assertFalse(guides.hasProgrammes(id), "beside the channel")
            there.toList().also { playback.cancelAndJoin() }
        }

    /** Another host is not another provider: what the address says of an account goes before it. */
    @Test
    fun aGuideWhoseAddressNamesAnAccountWaitsForTheEndOfWhatPlays() = test {
        assertEquals(emptyList(), besideAChannel({ "$it/XMLTV.php" }))
    }

    /** It is that of another source, which it is not linked to. */
    @Test
    fun aGuideFromTheHostOfAnySourceWaitsForTheEndOfWhatPlays() = test {
        assertEquals(emptyList(), besideAChannel({ "$it$GUIDE" }, answer = { MockResponse(body = "#EXTM3U\n#EXTINF:-1,Two\nhttp://127.0.0.1/two\n") }) { at ->
            data.importer.await().import(data.sources.await().add("Other", null, SourceSecrets.M3u("$at$LIST")))
        } - LIST)
    }

    /**
     * Each guide is linked to a source that allows two connections. Another one, that nothing links to them, allows a single one: the guide that comes from
     * its host may take it, and the guide of the first source may not, though its address names an account.
     */
    @Test
    fun aGuideThatMayTakeTheOnlyConnectionOfASourceItIsNotLinkedToWaitsForTheEndOfWhatPlays() = test {
        MockWebServer().use { elsewhere ->
            val there = CopyOnWriteArrayList<String>()
            elsewhere.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    there += request.url.encodedPath
                    return MockResponse(body = if (request.url.encodedPath == LIST) "#EXTM3U\n#EXTINF:-1,Two\nhttp://127.0.1.1/two\n" else guide())
                }
            }
            elsewhere.start(InetAddress.getByName("127.0.1.1"), 0)
            val (own, other) = listOf("http://127.0.0.1:${server.port}", "http://127.0.1.1:${elsewhere.port}")
            stream = "$own/one"
            val sources = data.sources.await()
            val source = sources.add("List", null, SourceSecrets.M3u("$own$LIST")).also { sources.setMaxConnections(it, 2) }
            sources.add("Other", null, SourceSecrets.M3u("$other$LIST")).let { data.importer.await().import(it) }
            data.importer.await().import(source)
            val playback = watch()
            data.open()
            val guides = data.guides.await()
            suspend fun linked(address: String) = guides.add(address).also { guides.link(source, it, GuideOrigin.MANUAL) }

            val doubtful = linked("$other$GUIDE")
            val mine = linked("$own/xmltv.php/guide.xml")
            until("the guide of the source itself") { guides.hasProgrammes(mine) }
            delay(700)
            assertEquals(listOf(LIST), there.toList(), "beside what may use the only connection there")
            assertFalse(guides.hasProgrammes(doubtful))

            playback.cancelAndJoin()
            until("the other one, once nothing plays") { guides.hasProgrammes(doubtful) }
        }
    }

    /** Its programmes seen again come from there. */
    @Test
    fun aGuideFromTheHostOfTheReplaysWaitsForTheEndOfWhatPlays() = test {
        moreChannels = "#EXTINF:-1 catchup=\"default\" catchup-days=\"3\" catchup-source=\"http://127.0.1.1/replay/{utc}.ts\",Two\nhttp://127.0.0.1/two\n"
        assertEquals(emptyList(), besideAChannel({ "$it$GUIDE" }))
    }

    @Test
    fun aGuideLedToTheAddressOfAnAccountIsNotAskedForThereBesideWhatPlays() = test {
        MockWebServer().use { account ->
            account.start(InetAddress.getByName("127.0.2.1"), 0)
            val there = besideAChannel({ "$it$GUIDE" }, answer = { MockResponse(code = 302, headers = headersOf("Location", "http://127.0.2.1:${account.port}/get?%75sername=a")) }, isAsked = true)
            assertEquals(listOf(GUIDE), there)
            assertEquals(0, account.requestCount)
        }
    }

    /** The channel may hold the only connection of the account: the guide would be let in later. */
    @Test
    fun aGuideRefusedWhileSomethingPlaysIsTriedAgainSoon() = test {
        guideStatus = 403
        val playback = watch()
        val id = addGuide()

        until("the refusal") { GUIDE in asked && !isLate(id) }

        assertTrue(isLate(id, after = 15.minutes), "tried again as any failure, not half a day later")
        playback.cancelAndJoin()
    }

    /** The match of a new list failed. What plays does not hold it back: nothing is asked of the provider. */
    @Test
    fun aListLeftUnmatchedIsMatchedOnceTheFirstScreenIsShown() = test {
        addUnmatchedList()
        val playback = watch()

        data.firstScreenShown()

        until("its channels matched") { data.areMatched() }
        assertEquals(setOf<String?>("one"), data.guideMatches.await().matches(data.sources.await().all().single().id).values.map { it.xmltvId }.toSet())
        assertEquals(emptyList<String>(), asked.toList())
        playback.cancelAndJoin()
    }

    /** One that opens while the importer itself does, which may take long, is waited for as well. */
    @Test
    fun aListLeftUnmatchedWaitsForAChannelThatOpens() = test {
        addUnmatchedList()
        data.close()
        TestAppData(clock, former = support).use { next ->
            val (begun, goesOn) = List(2) { CountDownLatch(1) }
            next.refuses = { if ("FROM channel_import" in it) { begun.countDown(); goesOn.await(30, TimeUnit.SECONDS) }; false }
            next.data.firstScreenShown()
            until("the importer opens") { begun.count == 0L }
            val opening = launch { next.data.priority.opening() }
            until("the opening") { next.data.priority.viewing.first() == Viewing.OPENING }

            goesOn.countDown()
            next.data.importer.await()
            delay(700)
            assertFalse(next.data.areMatched(), "beside the opening")

            opening.cancelAndJoin()
            until("its channels matched") { next.data.areMatched() }
        }
    }

    private suspend fun AppData.areMatched() = sources.await().all().single().last_checked_at != null

    /** With a guide in place. */
    private suspend fun addUnmatchedList() {
        addImportedGuide()
        val source = data.sources.await().all().single().id
        support.refuses = { "INTO epg_match" in it }
        moreChannels = "#EXTINF:-1 tvg-id=\"two\",Two\nhttp://stream.invalid/two\n"
        data.importer.await().import(source)
        assertFalse(data.areMatched(), "the match failed")
        assertTrue(synchronized(support.warnings) { support.warnings.any { "not matched" in it } }, "it is told")
        support.refuses = { false }
        asked.clear()
    }

    /** What the viewer asks for is done at once, as on the TV. */
    @Test
    fun aGuideTheViewerAsksForIsNotPutOff() = test {
        val id = addImportedGuide()
        val playback = watch()

        assertEquals(SettingEnd.DONE, data.sourceManager.refreshGuide(id, null).await())

        until("the guide asked for") { GUIDE in asked }
        playback.cancelAndJoin()
    }

    /** The app that plays is told which sources a download is for: those that use the guide. */
    @Test
    fun aRefreshTheViewerAsksForIsRunByTheAppThatPlays() = test {
        addImportedGuide()
        val source = data.sources.await().all().single().id
        val guide = data.guides.await().plans().single().id

        assertEquals(SettingEnd.DONE, data.sourceManager.refreshGuide(guide, null).await())
        until("the guide") { GUIDE in asked && data.sourceManager.refreshing.first().isEmpty() }
        assertEquals(SettingEnd.DONE, data.sourceManager.refreshSource(source, null).await())
        until("the list") { LIST in asked && data.sourceManager.refreshing.first().isEmpty() }

        assertEquals(listOf(setOf(guide, source), setOf(source)), support.refreshed.toList())
    }

    /** So is all that a gesture downloads: another address of a guide, one taken away, one linked, the account of a source typed again. */
    @Test
    fun whateverAGestureDownloadsIsRunByTheAppThatPlays() = test {
        addImportedGuide()
        val source = data.sources.await().all().single().id
        val guide = data.guides.await().plans().single().id
        suspend fun runs(what: String, vararg sources: String, gesture: suspend () -> Unit) {
            support.refreshed.clear()
            gesture()
            until(what) { support.refreshed.isNotEmpty() && data.sourceManager.refreshing.first().isEmpty() }
            assertEquals(setOf(setOf(*sources)), support.refreshed.toSet(), what)
        }
        suspend fun change(id: String, change: GuideChange) = assertEquals(SettingEnd.DONE, data.sourceManager.changeGuide(id, change, null).await())

        runs("its address", guide, source) { change(guide, GuideChange.Address(server.url("/other.xml").toString())) }
        val second = data.guides.await().add(server.url(GUIDE).toString())
        runs("another one linked", second, source) { change(second, GuideChange.Link(source)) }
        runs("the first one taken away", second, source) { change(guide, GuideChange.Unlink(source)) }

        support.refreshed.clear()
        data.sourceFlow.start("")
        until("the flow opened") { data.sourceFlow.state.value is SourceState.Watching }
        assertEquals(emptyList(), support.refreshed.toList(), "a list that is there is not asked for")
        data.sourceFlow.renew(source)
        until("the form") { (data.sourceFlow.state.value as? SourceState.Editing)?.progress == null && data.sourceFlow.state.value is SourceState.Editing }
        (data.sourceFlow.state.value as SourceState.Editing).form[SourceField.LIST_URL].setTextAndPlaceCursorAtEnd(server.url(LIST).toString())
        data.sourceFlow.submit()
        until("the source again") { data.sourceFlow.state.value is SourceState.Watching }
        assertEquals(setOf(setOf(source)), support.refreshed.toSet(), "its account")
    }

    @Test
    fun aLateListWaitsForTheEndOfWhatPlays() = test {
        addImportedGuide()
        val playback = watch()
        clock.instant += 25.hours
        data.open()
        delay(700)
        assertEquals(emptyList<String>(), asked.toList(), "nothing is asked of the provider while something plays")

        playback.cancelAndJoin()

        until("the list and the guide asked for once nothing plays") { LIST in asked && GUIDE in asked }
    }

    /** The player stops without waiting: the end of what plays is not the end of its stream. */
    @Test
    fun aLateListWaitsForTheStreamThatPlayedToBeClosed() = test {
        addImportedGuide()
        val ticket = data.streamGate.ticket()
        data.streamGate.enter(ticket)
        val playback = watch()
        clock.instant += 25.hours
        data.open()
        playback.cancelAndJoin()
        delay(1_000)
        assertEquals(emptyList<String>(), asked.toList(), "beside a stream that is still open")

        data.streamGate.leave(ticket)
        until("the list and the guide asked for once it is closed") { LIST in asked && GUIDE in asked }
        delay(1_000)
        assertEquals(listOf(GUIDE, LIST), asked.sorted(), "each once")
    }

    private companion object {
        const val LIST = "/list.m3u"
        const val GUIDE = "/guide.xml"
    }
}
