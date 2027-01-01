package io.github.zimbrel.qorvel.ui.settings

import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SetAsideCopy
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.ui.DamagedCopies
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.comes
import java.io.StringWriter
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlinx.coroutines.CoroutineScope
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

/** What the pages of the settings keep, and what a provider hears of it. Fictive values only. */
class SettingsDataTest {
    /** It moves at each read: the first profile is the oldest one, and no two have the same age. */
    private val now = Instant.fromEpochMilliseconds(1_797_069_600_000)
    private val reads = AtomicInteger()
    private var copy: SetAsideCopy? = SetAsideCopy(now, 5)
    private val support = TestAppData(
        object : Clock { override fun now() = now + reads.incrementAndGet().milliseconds }, deviceLanguages = { listOf("fr-BE") },
        damagedCopies = DamagedCopies({ copy }, { copy = null; true }),
    )
    private val data get() = support.data
    private val viewers get() = data.viewers
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val underWay = AtomicInteger()
    private val mostAtOnce = AtomicInteger()

    @BeforeTest
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                asked += path
                if (!path.endsWith(".xml")) return MockResponse(body = LIST)
                mostAtOnce.accumulateAndGet(underWay.incrementAndGet(), ::maxOf)
                Thread.sleep(300)
                underWay.decrementAndGet()
                return MockResponse(body = guide(if (path == GUIDES[0]) "one" else "two"))
            }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun guide(channel: String): String {
        val start = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC).format((now + 40.hours).toJavaInstant())
        return "<tv><channel id=\"$channel\"/><programme channel=\"$channel\" start=\"$start\"><title lang=\"fr\">Film</title><title lang=\"nl\">De film</title></programme></tv>"
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun until(what: String, condition: suspend () -> Boolean) {
        if (!comes({ delay(50) }) { condition() }) error("never: $what; asked $asked, warned ${support.warnings}")
    }

    /** A list and two guides in place, of which nothing is late. */
    private suspend fun addAll() {
        val source = data.sources.await().add("Salon", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))
        data.importer.await().import(source)
        data.open()
        val guides = data.guides.await()
        GUIDES.forEach { guides.link(source, guides.add(server.url(it).toString()), GuideOrigin.MANUAL) }
        until("the guides in place") { guides.plans().let { all -> all.size == 2 && all.all { guides.hasProgrammes(it.id) && !it.isDue(now + 1.minutes) } } && data.guideImporter.await().downloadingNow.value == null }
        asked.clear()
        mostAtOnce.set(0)
    }

    private fun colors() = viewers.current.value!!.profile.let { ChosenColors.of(it.accent, it.background) }

    private suspend fun useANewProfile(): String {
        val before = viewers.current.value!!.profile.id
        assertTrue(viewers.source.create("Alix", null, null).await().isMade)
        assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.id != before }.id).await())
        return before
    }

    @Test
    fun eachProfileHasItsColoursAndTheProviderHearsNothing() = test {
        addAll()
        assertTrue(viewers.changeColors { it.copy(accent = ACCENTS[3], background = CadranBackground.INK) }.await())
        assertEquals(ChosenColors(ACCENTS[3], CadranBackground.INK), colors())
        val first = useANewProfile()
        assertEquals(ChosenColors(), colors())
        assertTrue(viewers.use(first).await())
        assertEquals(ChosenColors(ACCENTS[3], CadranBackground.INK), colors())
        assertTrue(viewers.changeColors { ChosenColors() }.await())
        assertNull(viewers.current.value!!.profile.accent)
        delay(500)
        assertEquals(emptyList<String>(), asked.toList())
    }

    /** Two touches in a row: the second one does not take the first one back. */
    @Test
    fun coloursChosenOneAfterTheOtherAddUp() = test {
        data.database.await()
        val accent = viewers.changeColors { it.copy(accent = ACCENTS[1]) }
        val background = viewers.changeColors { it.copy(background = CadranBackground.BLACK) }
        val last = viewers.changeColors { it.copy(accent = ACCENTS[2]) }
        assertTrue(accent.await() && background.await() && last.await())
        assertEquals(ChosenColors(ACCENTS[2], CadranBackground.BLACK), colors())
    }

    /** That of the profile who watched as it was asked for, even if another one does by the time it is written. */
    @Test
    fun aColourIsForTheProfileThatAskedForIt() = test {
        data.database.await()
        val second = useANewProfile().let { first -> viewers.current.value!!.profile.id.also { viewers.use(first).await() } }
        val written = CountDownLatch(1)
        support.refuses = { written.await(); false }
        val left = viewers.use(second)
        val asked = viewers.changeColors { it.copy(background = CadranBackground.SLATE) }
        written.countDown()
        assertTrue(asked.await() && left.await())
        assertEquals(ChosenColors(), colors())
        assertEquals("slate", viewers.all.first().single { it.id != second }.background)
    }

    @Test
    fun aLanguageTheGuidesKeptAsksForNothing() = test {
        addAll()
        listOf("fr", "en-GB", null).forEach { tag ->
            assertTrue(data.chooseLanguage(tag).await())
            assertEquals(tag, viewers.current.value!!.profile.uiLanguage)
        }
        delay(1_000)
        assertEquals(emptyList<String>(), asked.toList())
    }

    @Test
    fun aNewLanguageHasEachGuideReadOnceMoreOneAtATime() = test {
        addAll()
        assertTrue(data.chooseLanguage("nl").await())
        until("both guides") { asked.toSet() == GUIDES.toSet() }
        until("both in place") { data.guides.await().plans().none { it.isDue(now + 1.minutes) } && data.guideImporter.await().downloadingNow.value == null }
        // Chosen again, and left for the one before: what is kept covers both.
        assertTrue(data.chooseLanguage(null).await())
        assertTrue(data.chooseLanguage("nl").await())
        delay(1_000)
        assertEquals(GUIDES, asked.sorted(), "each guide once, and no list")
        assertEquals(1, mostAtOnce.get())
    }

    /** The account may allow one connection: the channel has it. */
    @Test
    fun aNewLanguageWaitsForTheEndOfWhatPlays() = test {
        addAll()
        val playback = launch { data.whilePlaying() }
        until("something plays") { data.priority.isPlaying }
        assertTrue(data.chooseLanguage("nl").await())
        until("the guides are late") { data.guides.await().plans().all { it.isDue(now + 1.minutes) } }
        delay(1_000)
        assertEquals(emptyList<String>(), asked.toList(), "nothing is asked for while something plays")
        playback.cancelAndJoin()
        until("both guides once nothing plays") { asked.toSet() == GUIDES.toSet() }
        assertEquals(1, mostAtOnce.get())
    }

    @Test
    fun theRecentChannelsOfTheProfileInUseAloneAreForgotten() = test {
        addAll()
        val channel = data.effectiveList(ListGrouping.PROVIDER).first { !it?.channels.isNullOrEmpty() }!!.channels.keys.first()
        val first = viewers.current.value!!.profile.id
        data.watched(first, channel, 1.minutes).join()
        useANewProfile()
        data.watched(viewers.current.value!!.profile.id, channel, 1.minutes).join()
        assertEquals(listOf(channel), data.lastWatched())
        assertEquals(SettingEnd.DONE, data.clearRecent().await())
        assertEquals(emptyList<Channel>(), data.lastWatched())
        assertTrue(viewers.use(first).await())
        assertEquals(listOf(channel), data.lastWatched())
    }

    @Test
    fun theNumbersShowForTheProfileThatWantsThem() = test {
        addAll()
        assertFalse(data.showsNumbers())
        assertFalse(data.liveGroups().first { !it.isNullOrEmpty() }!!.first().channels.first().showsNumber)
        assertEquals(SettingEnd.DONE, data.showNumbers(true).await())
        assertTrue(data.showsNumbers())
        data.liveGroups().first { groups -> groups?.firstOrNull()?.channels?.firstOrNull()?.showsNumber == true }
        useANewProfile()
        assertFalse(data.showsNumbers())
    }

    @Test
    fun theListIsWrittenWithoutAnAddressAndFromAChildWithItsPinAlone() = test {
        addAll()
        val pin = Pin.of("1379")!!
        val written = StringWriter()
        assertEquals(SettingEnd.DONE, data.exportChannels(null) { written }.await())
        assertTrue("One" in "$written", "$written")
        assertFalse("Hot" in "$written", "the adult ones are hidden: $written")
        listOf("http", "stream.invalid", "logo.invalid", server.hostName, "secret").forEach { assertFalse(it in "$written", it) }

        assertTrue(viewers.source.create("Tim", pin, null).await().isMade)
        assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await())
        assertEquals(SettingEnd.LOCKED, data.exportChannels(null) { error("nothing is written") }.await())
        assertEquals(SettingEnd.LOCKED, data.deleteDamagedCopy(null).await())
        assertNotEquals(null, data.damagedCopy())
        val pass = (viewers.pin(viewers.current.value!!.profile.id).attempt(pin) as PinAttempt.Right).pass
        assertEquals(SettingEnd.DONE, data.exportChannels(pass) { StringWriter() }.await())
        assertEquals(SettingEnd.DONE, data.deleteDamagedCopy(pass).await())
        assertNull(data.damagedCopy())
    }

    private companion object {
        val GUIDES = listOf("/a.xml", "/b.xml")
        const val LIST = "#EXTM3U\n#EXTINF:-1 tvg-id=\"one\" tvg-logo=\"http://logo.invalid/1.png\" group-title=\"News\",One\nhttp://stream.invalid/secret/1\n" +
            "#EXTINF:-1 tvg-id=\"two\" group-title=\"News\",Two\nhttp://stream.invalid/secret/3\n" +
            "#EXTINF:-1 group-title=\"Adult XXX\",Hot XXX\nhttp://stream.invalid/secret/2\n"
    }
}
