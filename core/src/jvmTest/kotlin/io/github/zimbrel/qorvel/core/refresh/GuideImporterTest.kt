package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FULL_SCAN
import io.github.zimbrel.qorvel.core.db.GuideContentStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.RecordingDriver
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.db.planOf
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.db.rows
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.m3u.M3uReader
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvException
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.BufferedSink
import java.util.concurrent.CopyOnWriteArrayList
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
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Whole imports of guides from a local server into an in-memory database. Real sockets: real time,
 * but a fixed clock. Fictive values only.
 */
class GuideImporterTest {

    private val server = MockWebServer()

    // One thread: the in-memory driver has one connection, which transactions of two threads would share.
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private var now = FIXED_INSTANT
    private val clock = object : Clock {
        override fun now(): Instant = this@GuideImporterTest.now
    }
    private val sources = SourceStore(database, clock)
    private val vault = sessionVault()
    private val channels = ChannelStore(database, vault, io)
    private val matches = EpgMatchStore(database, io)
    private val guides = GuideStore(database, vault, matches, clock, io)
    private val profiles = ProfileStore(database, clock)
    private var freeSpace = { Long.MAX_VALUE }
    private var spaceChecks = 0
    private var deviceLanguages = listOf("nl-BE")
    private val importer = importer(guides)

    private fun sessionVault(): SecretVault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)

    private fun importer(guides: GuideStore, appVersion: String = "1.0") = GuideImporter(
        guides, GuideContentStore(database, io), matches, profiles, XmltvReader(net), clock, io,
        deviceLanguages = { deviceLanguages }, freeSpace = { freeSpace() }, appVersion = appVersion,
    )

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
        driver.close()
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60.seconds) { body() } }

    // --- what is kept

    @Test
    fun everyChannelIsWrittenAndTheProgrammesOfTheMatchedOnesOnly() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"), channel("2", "Nobody"))
        val guide = addGuide(source)
        serve(guide(channelXml("one.fr", "One"), channelXml("two.fr", "Two", "Deux"), programme("one.fr"), programme("two.fr"), programme("ghost")))

        assertEquals(GuideImportResult.Imported(channels = 2, programmes = 1, skipped = 0), importer.import(guide))

        assertEquals(
            listOf(listOf("one.fr", "One"), listOf("two.fr", "Two\nDeux")),
            driver.rows("SELECT xmltv_id, display_names FROM epg_channel WHERE epg_source_id = '$guide' ORDER BY id"),
        )
        assertEquals(listOf("one.fr"), programmeChannels())
        assertEquals(mapOf("1" to "one.fr"), matches.matches(source).mapValues { it.value.xmltvId })
        assertEquals(listOf("2"), matches.toMatch(source).map { it.key })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun theTitlesOfAnImportAreIndexedInEveryLanguageKept() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one")))
        val titles = "<title lang=\"nl\">Het Débat</title><title lang=\"en\">The Debate</title>"
        serve(guide(channelXml("one"), programme("one", content = titles), programme("one", 1.hours, content = "<desc>No title</desc>")))
        deviceLanguages = listOf("nl", "en")

        importer.import(guide)

        assertEquals(listOf(listOf("het debat the debate")), driver.rows("SELECT titles FROM programme_fts"))
        assertIndexed()
    }

    /** As a former version left them, its titles in no index. A start that is stopped goes on at the next one. */
    @Test
    fun theTitlesOfAFormerVersionAreIndexedAtTheStartInSmallSteps() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr")))
        serve(longGuide())
        importer.import(guide)
        driver.execute(null, "DELETE FROM programme_fts WHERE docid > 3", 0)
        importer.purgeOrphans()
        assertEquals(3L, count("programme_fts"), "nothing is looked for once all is indexed")
        driver.execute(null, "INSERT INTO device_setting VALUES ('titles_indexed_until', '0', 0)", 0)

        var steps = 0
        driver.beforeExecute = { if ("titles_indexed_until" !in it && "REPLACE INTO device_setting" in it && ++steps == 2) throw CancellationException("stopped") }
        assertFailsWith<CancellationException> { importer.purgeOrphans() }
        driver.beforeExecute = null
        assertEquals(GuideImporter.BATCH.toLong(), count("programme_fts"))
        // Before the rest is: those of an import are there at once.
        serve(guide(channelXml("one.fr"), programme("one.fr", title = "Next")))

        importer.purgeOrphans()

        assertIndexed()
        assertEquals(0L, count("device_setting WHERE key = 'titles_indexed_until'"))
    }

    /** It is for the search alone: a guide is imported all the same. */
    @Test
    fun anIndexThatFailsDoesNotFailTheStart() = test {
        addImportedGuide()
        driver.execute(null, "DELETE FROM programme_fts", 0)
        driver.execute(null, "INSERT INTO device_setting VALUES ('titles_indexed_until', '0', 0)", 0)
        driver.beforeExecute = { check("INTO programme_fts" !in it) { "fictive" } }

        importer.purgeOrphans()

        driver.beforeExecute = null
        importer.purgeOrphans()
        assertIndexed()
    }

    @Test
    fun theProgrammesOfAnImportTellTheThemeOfTheirChannel() = test {
        val source = addSource(channel("1", "One", tvgId = "one"))
        val guide = addGuide(source)
        val classifier = ChannelClassifier(database, DeviceSettingStore(database, clock), io)
        fun theme() = driver.rows("SELECT theme, theme_origin FROM channel").single()
        fun content(category: String) =
            guide(channelXml("one"), programme("one", content = "<title>A</title><category>Magazine</category><category>$category</category>"))

        serve(content("Sport"))
        importer.import(guide)
        classifier.classifyDue()
        assertEquals(listOf("sport", "GUIDE_CATEGORY"), theme())

        serve(content("News"))
        importer.import(guide)
        classifier.classifyDue()
        assertEquals(listOf("news", "GUIDE_CATEGORY"), theme())
    }

    @Test
    fun aGuideSharedByTwoSourcesKeepsWhatEitherMatches() = test {
        val a = addSource(channel("1", "One", tvgId = "one.fr"))
        val b = addSource(channel("1", "Two", tvgId = "two.fr"))
        val guide = addGuide(a, b)
        serve(guide(channelXml("one.fr"), channelXml("two.fr"), programme("one.fr"), programme("two.fr")))

        importer.import(guide)

        assertEquals(listOf("one.fr", "two.fr"), programmeChannels())
    }

    /** What was found under the choice is kept too: taken back, it shows at once. */
    @Test
    fun theProgrammesOfTheGuideChosenAreKept() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"), channel("2", "Nobody"))
        val guide = addGuide(source)
        serve(guide(channelXml("one.fr"), channelXml("two.fr"), channelXml("three.fr"), channelXml("four.fr"), *listOf("one.fr", "two.fr", "three.fr", "four.fr").map { programme(it) }.toTypedArray()))
        importer.import(guide)
        assertEquals(listOf("one.fr"), programmeChannels())

        choose(source, "1", GuideChannel(guide, "two.fr"))
        choose(source, "2", GuideChannel(guide, "three.fr"))
        assertEquals(GuideImportResult.Imported(channels = 4, programmes = 3, skipped = 0), importer.importIfDue(guide))

        assertEquals(listOf("one.fr", "three.fr", "two.fr"), programmeChannels())
        assertEquals(mapOf("1" to "two.fr", "2" to "three.fr"), matches.matches(source).mapValues { it.value.xmltvId })
    }

    @Test
    fun thePastOfTheGuideFoundUnderTheChoiceIsNotPurged() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr", catchup = Catchup(days = 5)))
        val guide = addGuide(source)
        serve(guide(channelXml("one.fr"), channelXml("two.fr"), programme("one.fr", (-48).hours), programme("one.fr"), programme("two.fr")))
        importer.import(guide)
        choose(source, "1", GuideChannel(guide, "two.fr"))

        importer.purgeOrphans()

        assertEquals(listOf((-48).hours, 0.hours), starts("one.fr"))
    }

    /** The guide is read again when something was chosen while it was downloaded. */
    @Test
    fun aGuideChosenDuringTheDownloadHasItsProgrammes() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"))
        val guide = addGuide(source)
        val body = guide(channelXml("one.fr"), channelXml("two.fr"), programme("one.fr"), programme("two.fr"))
        serve(body)
        importer.import(guide)
        val release = CountDownLatch(1)
        val padded = guide(channelXml("one.fr"), channelXml("two.fr"), programme("one.fr"), programme("two.fr"), PADDING)
        val held = heldAfter(padded.length - PADDING.length, padded, release)
        var requests = 0
        serve { if (requests++ == 0) held else MockResponse(body = body) }

        val running = async { importer.import(guide) }
        awaitUntil { count("epg_channel") == 4L }
        choose(source, "1", GuideChannel(guide, "two.fr"))
        release.countDown()
        assertIs<GuideImportResult.Imported>(running.await())

        assertEquals(listOf("one.fr", "two.fr"), programmeChannels())
        assertEquals(listOf("two.fr"), matches.matches(source).values.map { it.xmltvId })
    }

    /** The guide is read again when channels that follow programmes change what is to be kept. */
    @Test
    fun channelsAfterTheirProgrammesGiveTheSameGuideInTwoReads() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"), channel("2", "Late", tvgId = "late.fr"))
        val guide = addGuide(source)
        serve(guide(channelXml("one.fr"), programme("one.fr"), programme("late.fr"), channelXml("late.fr"), programme("late.fr", 1.hours)))

        assertEquals(GuideImportResult.Imported(channels = 2, programmes = 3, skipped = 0), importer.import(guide))

        assertEquals(listOf("late.fr", "late.fr", "one.fr"), programmeChannels())
        assertEquals(2, server.requestCount)
        assertNothingLeft()
    }

    /** What plays may do so again between the two, and as soon as the last one ends. */
    @Test
    fun eachReadIsDownloadedWithinWhatRunsItAndTheGuideIsPutInPlaceAfterIt() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr"), channel("2", "Late", tvgId = "late.fr")))
        val body = guide(channelXml("one.fr"), programme("one.fr"), programme("late.fr"), channelXml("late.fr"), programme("late.fr", 1.hours))
        var isOnline = false
        val seen = CopyOnWriteArrayList<Boolean>()
        serve { seen += isOnline; MockResponse(body = body) }
        val refreshed = mutableListOf<Long?>()

        importer.import(guide) { ask ->
            isOnline = true
            ask()
            isOnline = false
            refreshed += guides.get(guide)!!.lastRefreshedAt
        }

        assertEquals(listOf(true, true), seen)
        assertEquals(listOf<Long?>(null, null), refreshed, "not in place yet")
        assertEquals(listOf("late.fr", "late.fr", "one.fr"), programmeChannels())
    }

    /** What was set aside for the download plays again before anything is written. */
    @Test
    fun theGuideIsDownloadedOnceWithinWhatRunsItAndWrittenAfterIt() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr"), channel("2", "Late", tvgId = "late.fr")))
        val body = guide(channelXml("one.fr"), programme("one.fr"), programme("late.fr"), channelXml("late.fr"), programme("late.fr", 1.hours))
        var isOnline = false
        val seen = CopyOnWriteArrayList<Boolean>()
        serve { seen += isOnline; MockResponse(body = body) }
        val written = mutableListOf<Long>()

        importer.import(guide) { ask ->
            isOnline = true
            ask()
            isOnline = false
            written += count("epg_channel") + count("programme")
        }

        assertEquals(listOf(true), seen)
        assertEquals(listOf(0L), written, "nothing yet")
        assertEquals(listOf("late.fr", "late.fr", "one.fr"), programmeChannels())
    }

    /** Read twice, the file is the same: what its server says of it holds. */
    @Test
    fun aGuideReadTwiceIsAskedForOnce() = test {
        val guide = addGuide(addSource(channel("1", "Late", tvgId = "late.fr")))
        val served = ServedGuide(guide(channelXml("one.fr"), programme("late.fr"), channelXml("late.fr"), programme("late.fr", 1.hours)))
        assertTrue(importer.import(guide) is GuideImportResult.Imported)
        assertEquals("\"v1\"", etag(guide))
        assertEquals(GuideImportResult.Unchanged, importer.import(guide))
        assertEquals(listOf(null, "\"v1\""), served.conditions)
    }

    @Test
    fun lateChannelsThatChangeNothingAreReadOnce() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr")))
        serve(guide(channelXml("one.fr"), programme("one.fr"), channelXml("late.fr")))

        assertEquals(GuideImportResult.Imported(channels = 2, programmes = 1, skipped = 0), importer.import(guide))

        assertEquals(1, server.requestCount)
    }

    /** The name alone is enough for one channel of the guide, not for two. */
    @Test
    fun aMatchUndoneByALateChannelLeavesNoProgramme() = test {
        val source = addSource(channel("1", "One"))
        val guide = addGuide(source)
        serve(guide(channelXml("a", "One"), programme("a"), channelXml("b", "One")))

        assertEquals(GuideImportResult.Imported(channels = 2, programmes = 0, skipped = 0), importer.import(guide))

        assertEquals(emptyMap(), matches.matches(source))
        assertEquals(emptyList(), programmeChannels())
        assertEquals(1, server.requestCount, "nothing is missing")
    }

    @Test
    fun aChannelTheSourceGainsDuringTheDownloadGetsItsProgrammes() = test {
        val one = channel("1", "One", tvgId = "one.fr")
        val source = addSource(one)
        val guide = addGuide(source)
        val release = CountDownLatch(1)
        val body = guide(channelXml("one.fr"), channelXml("two.fr"), programme("one.fr"), programme("two.fr"), PADDING)
        val held = heldAfter(body.length - PADDING.length, body, release)
        serve { held }

        val running = async { importer.import(guide) }
        awaitUntil { count("epg_channel") == 2L }
        serve(body)
        channels.replaceCache(source, channels = listOf(one, channel("2", "Two", tvgId = "two.fr")))
        matches.rematch(source)
        release.countDown()
        running.await()

        assertEquals(listOf("one.fr", "two.fr"), programmeChannels())
    }

    @Test
    fun theWindowGoesFromTheReplayDepthToSevenDays() = test {
        val source = addSource(
            channel("0", "None", tvgId = "none"),
            channel("3", "Three", tvgId = "three", catchup = Catchup(days = 3)),
            channel("30", "Thirty", tvgId = "thirty", catchup = Catchup(days = 30)),
            channel("u", "Untold", tvgId = "untold", catchup = Catchup()),
            channel("3b", "Three again", tvgId = "three", catchup = Catchup(days = 1)),
        )
        val guide = addGuide(source)
        val ids = listOf("none", "three", "thirty", "untold")
        val starts = listOf((-7).days - 2.hours, (-7).days - 30.minutes, (-3).days - 2.hours, (-3).days - 30.minutes, (-2).hours, (-1).hours, (-30).minutes, 7.days - 1.seconds, 7.days)
        serve(guide(*(ids.map { channelXml(it) } + ids.flatMap { id -> starts.map { programme(id, it) } }).toTypedArray()))

        importer.import(guide)

        val current = listOf((-30).minutes, 7.days - 1.seconds)
        assertEquals(current, starts("none"), "what is over is out, what starts after the seventh day too")
        assertEquals(listOf((-3).days - 30.minutes, (-2).hours, (-1).hours) + current, starts("three"))
        assertEquals(starts.drop(1).dropLast(1), starts("thirty"))
        assertEquals(starts("thirty"), starts("untold"))
    }

    @Test
    fun aProgrammeWithoutAnEndLastsADayAtMost() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr")))
        serve(guide(channelXml("one.fr"), *listOf((-25).hours, (-23).hours, (-1).hours).map { programme("one.fr", it, length = null) }.toTypedArray()))

        importer.import(guide)

        assertEquals(listOf((-23).hours, (-1).hours), starts("one.fr"))
        assertEquals(listOf(null, null), driver.rows("SELECT stop FROM programme").map { it.single() })
    }

    /** Shown two hours later than written: what ended an hour ago is on the air. */
    @Test
    fun theWindowIsThatOfTheTimesShown() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"))
        val guide = addGuide(source, offsetMinutes = 120)
        serve(guide(channelXml("one.fr"), *listOf((-4).hours, (-2).hours, 7.days - 3.hours, 7.days - 1.hours).map { programme("one.fr", it) }.toTypedArray()))

        importer.import(guide)

        assertEquals(listOf((-2).hours, 7.days - 3.hours), starts("one.fr"))
    }

    /** The offset of the source adds to that of the guide, also in what is kept. */
    @Test
    fun theWindowCountsTheOffsetOfTheSource() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"), offsetMinutes = 90)
        val guide = addGuide(source, offsetMinutes = 30)
        serve(guide(channelXml("one.fr"), *listOf((-4).hours, (-2).hours, 7.days - 3.hours, 7.days - 1.hours).map { programme("one.fr", it) }.toTypedArray()))

        importer.import(guide)

        assertEquals(listOf((-2).hours, 7.days - 3.hours), starts("one.fr"))
    }

    /** Shown two hours earlier than written: what ends within the hour is over, the seventh day ends two hours later. */
    @Test
    fun aNegativeOffsetMovesTheWindowLater() = test {
        val source = addSource(
            channel("1", "One", tvgId = "one.fr"),
            channel("2", "Two", tvgId = "two.fr", catchup = Catchup(days = 1)),
            offsetMinutes = -120,
        )
        val guide = addGuide(source)
        val starts = listOf(30.minutes - 1.days, 90.minutes - 1.days, (-30).minutes, 90.minutes, 7.days + 1.hours, 7.days + 2.hours)
        serve(guide(channelXml("one.fr"), channelXml("two.fr"), *listOf("one.fr", "two.fr").flatMap { id -> starts.map { programme(id, it) } }.toTypedArray()))

        importer.import(guide)

        assertEquals(listOf(90.minutes, 7.days + 1.hours), starts("one.fr"))
        assertEquals(starts.drop(1).dropLast(1), starts("two.fr"), "a day of replay, counted in the times shown")
    }

    @Test
    fun aGuideSharedByShiftedSourcesKeepsWhatEitherShows() = test {
        val late = addSource(channel("1", "One", tvgId = "one.fr"), channel("2", "Two", tvgId = "two.fr"), offsetMinutes = 120)
        val early = addSource(channel("1", "One", tvgId = "one.fr"), offsetMinutes = -120)
        val guide = addGuide(late, early)
        val starts = listOf((-4).hours, (-2).hours, 7.days - 3.hours, 7.days + 1.hours, 7.days + 2.hours)
        serve(guide(channelXml("one.fr"), channelXml("two.fr"), *listOf("one.fr", "two.fr").flatMap { id -> starts.map { programme(id, it) } }.toTypedArray()))

        importer.import(guide)

        assertEquals(starts.drop(1).dropLast(1), starts("one.fr"))
        assertEquals(listOf((-2).hours, 7.days - 3.hours), starts("two.fr"), "only the source that has the channel counts")
    }

    @Test
    fun anOffsetChangedDuringTheDownloadCountsAtOnce() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"))
        val guide = addGuide(source)
        val release = CountDownLatch(1)
        val body = guide(channelXml("one.fr"), programme("one.fr", (-2).hours), programme("one.fr"), PADDING)
        val held = heldAfter(body.length - PADDING.length, body, release)
        serve { held }

        val running = async { importer.import(guide) }
        awaitUntil { count("epg_channel") == 1L }
        serve(body)
        withContext(io) { sources.setOffset(source, 120) }
        release.countDown()
        running.await()

        assertEquals(listOf((-2).hours, 0.hours), starts("one.fr"))
    }

    /** They only move what is shown: the content stays as imported, in UTC. */
    @Test
    fun anOffsetChangedLaterLeavesTheContentAlone() = test {
        val (source, guide) = addImportedGuide()
        val before = snapshot()

        withContext(io) { sources.setOffset(source, -75) }
        guides.update(guide, 45, GuideStore.DEFAULT_REFRESH_INTERVAL_MS)

        assertEquals(before, snapshot())
        assertEquals(listOf(0.hours), starts("one.fr"))
    }

    @Test
    fun onlyTheLanguagesOfTheProfilesEnglishAndTheFirstOfTheFileAreKept() = test {
        profiles.ensureDefault()
        driver.execute(null, "UPDATE profile SET ui_language = 'fr-BE', audio_languages = 'es,pt-BR', subtitle_languages = NULL", 0)
        driver.execute(null, "INSERT INTO profile (id, name, ui_language, audio_languages, subtitle_languages, created_at, updated_at) VALUES ('p', 'Kid', 'it', 'it', 'it', 1, 1)", 0)
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr")))
        val titles = listOf("pl", "de", "en", "fr", "FR_fr", "es", "pt", "nl", "it", "ru").joinToString("") { "<title lang=\"$it\">T $it</title>" }
        // The first language is that of the file, not of the first programme kept.
        serve(guide(channelXml("one.fr"), programme("ghost", content = "<title>None</title><title lang=\"pl\">P</title>"), programme("one.fr", content = "<title>Untold</title>$titles<desc lang=\"ru\">D</desc><desc lang=\"fr\">D fr</desc>")))

        importer.import(guide)

        assertEquals(
            listOf("", "FR_fr", "en", "es", "fr", "it", "nl", "pl", "pt"),
            driver.rows("SELECT lang FROM programme_text ORDER BY lang").map { it.single() },
        )
        assertEquals(listOf(listOf("T fr", null, "D fr")), driver.rows("SELECT title, sub_title, description FROM programme_text WHERE lang = 'fr'"))
    }

    @Test
    fun whatTheGuideRepeatsIsKeptOnce() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr")))
        serve(
            guide(
                channelXml("one.fr", "One"), channelXml("one.fr", "Other"),
                programme("one.fr", content = "<title lang=\"en\">First</title><title lang=\"en\">Again</title>"),
                programme("one.fr", content = "<title lang=\"en\">Second</title><title lang=\"fr\">Deux</title>"),
            ),
        )

        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 0), importer.import(guide))

        assertEquals(listOf(listOf("One")), driver.rows("SELECT display_names FROM epg_channel"))
        assertEquals(listOf(listOf("en", "First")), driver.rows("SELECT lang, title FROM programme_text"))
    }

    @Test
    fun listsKeepOneValuePerLineAndOversizedTextsAreCut() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr")))
        val long = "x".repeat(70_000)
        serve(
            guide(
                "<channel id=\"one.fr\"><display-name>On&#10;e&#9;!</display-name><icon src=\"http://i.invalid/c\"/></channel>",
                channelXml(long),
                programme(
                    "one.fr",
                    content = "<title lang=\"en\">$long</title><desc lang=\"en\">$long</desc><category>Ne&#10;ws</category><category>Sport</category>" +
                        "<icon src=\"http://i.invalid/p\"/><rating system=\"C&#9;SA\"><value>-&#10;12</value></rating><rating><value>U</value></rating>",
                ),
            ),
        )

        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 1), importer.import(guide))

        assertEquals(listOf(listOf("On e !", null)), driver.rows("SELECT display_names, icon_url FROM epg_channel"))
        assertEquals(
            // A panel may serve a picture under the account too, and nothing shows it yet.
            listOf(listOf("Ne ws\nSport", "C SA\t- 12\n\tU", null)),
            driver.rows("SELECT categories, ratings, icon_url FROM programme"),
        )
        val lengths = driver.rows("SELECT length(title), length(description) FROM programme_text").single().map { it!!.toInt() }
        assertTrue(lengths.all { it in 100..10_000 }, "$lengths")
    }

    // --- all or nothing

    @Test
    fun aSecondImportReplacesTheFirstAndLeavesTheOtherGuides() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"), channel("2", "Two", tvgId = "two.fr"))
        val (other, guide) = addGuide(source) to addGuide(source)
        serve(guide(channelXml("two.fr"), programme("two.fr")))
        importer.import(other)
        serve(guide(channelXml("one.fr"), channelXml("old.fr"), programme("one.fr"), programme("one.fr", 2.hours)))
        importer.import(guide)

        serve(guide(channelXml("one.fr"), channelXml("new.fr"), programme("one.fr", 1.hours, title = "New")))
        importer.import(guide)

        assertEquals(setOf("one.fr" to guide, "new.fr" to guide, "two.fr" to other), driver.rows("SELECT xmltv_id, epg_source_id FROM epg_channel").map { it[0] to it[1] }.toSet())
        assertEquals(listOf(1.hours), starts("one.fr"))
        assertEquals(setOf("New", "Programme"), driver.rows("SELECT title FROM programme_text").map { it.single() }.toSet())
        assertEquals(mapOf("1" to guide, "2" to other), matches.matches(source).mapValues { it.value.guideId })
        assertNothingLeft()
    }

    @Test
    fun aFailureAfterSeveralBatchesLeavesThePreviousGuide() = test {
        val (source, guide) = addImportedGuide()
        val before = snapshot()
        val long = longGuide()

        serve(long.dropLast(long.length / 4))
        assertFailsWith<XmltvException.Truncated> { importer.import(guide) }
        assertEquals(before, snapshot())

        serve { MockResponse(code = 500) }
        assertFailsWith<NetException.HttpStatus> { importer.import(guide) }
        assertEquals(before, snapshot())

        serve(long)
        // Enough to start, then for some batches only: the first check, the channels and one batch of programmes.
        listOf(0, 3).forEach { enoughFor ->
            spaceChecks = 0
            freeSpace = { if (spaceChecks++ < enoughFor) M3uReader.SPACE_MARGIN else M3uReader.SPACE_MARGIN - 1 }
            assertFailsWith<XmltvException.NoSpace> { importer.import(guide) }
            assertEquals(enoughFor + 1, spaceChecks)
            assertEquals(before, snapshot())
        }
        assertEquals("one.fr", matches.matches(source).getValue("1").xmltvId)
    }

    @Test
    fun aCancelledImportLeavesThePreviousGuideAndItsRestGoesAtTheNextPurge() = test {
        val (source, guide) = addImportedGuide()
        val before = snapshot()
        val unmatched = matches.toMatch(source)
        val release = CountDownLatch(1)
        val long = longGuide()
        val held = heldAfter(long.length * 3 / 4, long, release)
        serve { held }

        val running = launch { importer.import(guide) }
        awaitUntil { count("programme") > 2 * GuideImporter.BATCH }
        assertEquals(unmatched, matches.toMatch(source), "what is being written shows nowhere")
        running.cancel()
        release.countDown()
        running.join()

        importer.purgeOrphans()
        assertEquals(before, snapshot())
    }

    /** Given up with its batches written already, none of which shows, before its rest is purged or after. */
    @Test
    fun anImportGivenUpAfterItsBatchesLeavesTheWholeGuide() = test {
        val (source, guide) = addImportedGuide()
        val before = snapshot()
        fun shown() = driver.rows("SELECT programme.* FROM programme JOIN epg_channel ON epg_channel.id = programme.epg_channel_id WHERE epg_channel.epg_source_id = '$guide' ORDER BY 1")
        val programmes = shown()
        val matched = matches.matches(source)
        serve(longGuide())

        assertFailsWith<CancellationException> {
            importer.import(guide) { ask ->
                ask()
                throw CancellationException("given up")
            }
        }

        assertTrue(count("programme") > 2 * GuideImporter.BATCH, "written beside")
        assertEquals(programmes, shown())
        assertEquals(matched, matches.matches(source))
        assertEquals(null, guides.get(guide)!!.failure)
        importer.purgeOrphans()
        assertEquals(before, snapshot())
    }

    // --- the guide that downloads

    @Test
    fun theGuideThatDownloadsIsToldWhileItDownloadsAndNoMore() = test {
        val (_, guide) = addImportedGuide()
        assertEquals(null, importer.downloadingNow.value)
        val release = CountDownLatch(1)
        val long = longGuide()
        val held = heldAfter(long.length * 3 / 4, long, release)
        serve { held }

        val running = async { importer.import(guide) }
        awaitUntil { count("programme") > 2 * GuideImporter.BATCH }
        assertEquals(guide, importer.downloadingNow.value)
        release.countDown()
        running.await()
        assertEquals(null, importer.downloadingNow.value)
    }

    @Test
    fun aFailureOrACancelEndsTheDownloadOfTheGuideThatWasTold() = test {
        val (_, guide) = addImportedGuide()
        serve { MockResponse(code = 500) }
        assertTrue(runCatching { importer.import(guide) }.isFailure)
        assertEquals(null, importer.downloadingNow.value)

        val release = CountDownLatch(1)
        val long = longGuide()
        val held = heldAfter(long.length * 3 / 4, long, release)
        serve { held }
        val running = launch { importer.import(guide) }
        awaitUntil { importer.downloadingNow.value == guide }
        running.cancel()
        release.countDown()
        running.join()
        assertEquals(null, importer.downloadingNow.value)
    }

    @Test
    fun anImportAskedWhileTheSameGuideDownloadsWaitsForItAndDownloadsAgain() = test {
        val (_, first) = addImportedGuide()
        val release = CountDownLatch(1)
        val long = longGuide()
        val held = heldAfter(long.length * 3 / 4, long, release)
        var requests = 0
        serve { requests++; held }

        val running = async { importer.import(first) }
        awaitUntil { importer.downloadingNow.value == first }
        // import() is for what changed meanwhile (a link, an accepted proposal): it queues behind the lock and downloads in its turn.
        val other = async { importer.import(first) }
        assertEquals(first, importer.downloadingNow.value)
        release.countDown()
        running.await()
        other.await()
        assertEquals(2, requests, "an import() always downloads: it is the screens' choice not to ask while one runs")
        assertEquals(null, importer.downloadingNow.value)
    }

    @Test
    fun aGuideWithoutChannelsOrProgrammesLeavesThePreviousOne() = test {
        val (_, guide) = addImportedGuide()
        val before = snapshot()

        listOf(guide(), guide(programme("one.fr")), guide(channelXml("one.fr"), channelXml("two.fr"))).forEach { body ->
            serve(body)
            assertEquals(GuideImportResult.Empty, importer.import(guide), body)
            assertEquals(before, snapshot(), body)
        }
    }

    /** A provider that limits close downloads may answer the second with nothing. */
    @Test
    fun aSecondReadWithoutProgrammesLeavesThePreviousGuide() = test {
        val (_, guide) = addImportedGuide()
        val before = snapshot()
        val answers = ArrayDeque(listOf(guide(programme("one.fr"), channelXml("one.fr")), guide()))
        serve { MockResponse(body = answers.removeFirst()) }

        assertEquals(GuideImportResult.Empty, importer.import(guide))

        assertEquals(0, answers.size)
        assertEquals(before, snapshot())
    }

    @Test
    fun aGuideThatMatchesNothingIsImported() = test {
        val source = addSource(channel("1", "Nobody"))
        val guide = addGuide(source)
        serve(guide(channelXml("one.fr"), programme("one.fr")))

        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 0, skipped = 0), importer.import(guide))

        assertEquals(listOf("1"), matches.toMatch(source).map { it.key })
    }

    @Test
    fun aGuideDeletedOrGivenAnotherAddressMeanwhileIsNotStored() = test {
        val changes = listOf<suspend (String) -> Unit>(
            { guides.delete(it) },
            { guides.update(it, 0, GuideStore.DEFAULT_REFRESH_INTERVAL_MS, newUrl = server.url("/moved.xml").toString()) },
        )
        changes.forEach { change ->
            val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr")))
            // Held before the end, with no programme left to write: the swap alone can tell.
            val release = CountDownLatch(1)
            val body = guide(channelXml("one.fr"), programme("ghost"), PADDING)
            val held = heldAfter(body.length - PADDING.length, body, release)
            serve { held }

            val running = async { importer.import(guide) }
            awaitUntil { count("epg_channel") == 1L }
            change(guide)
            release.countDown()

            assertEquals(GuideImportResult.Superseded, running.await())
            assertEquals(listOf(0L, 0L, 0L), CONTENT.map { count(it) })
            assertEquals(0L, count("epg_match"))
        }
        assertEquals(GuideImportResult.Superseded, importer.import("deleted"))
    }

    /** The end of the file, cut here, is never reached. */
    @Test
    fun theDownloadOfAGuideDeletedMeanwhileStopsAtTheNextBatch() = test {
        val (_, guide) = addImportedGuide()
        val release = CountDownLatch(1)
        val body = longGuide().substringBeforeLast("</tv>")
        val held = heldAfter(body.length / 2, body, release)
        serve { held }

        val running = async { importer.import(guide) }
        awaitUntil { count("programme") > GuideImporter.BATCH }
        guides.delete(guide)
        release.countDown()

        assertEquals(GuideImportResult.Superseded, running.await())
        assertEquals(listOf(0L, 0L, 0L), CONTENT.map { count(it) })
    }

    @Test
    fun onlyTheSettingsChangedMeanwhileDoNotVoidTheImport() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr")))
        val release = CountDownLatch(1)
        val body = guide(channelXml("one.fr"), programme("one.fr"), PADDING)
        val held = heldAfter(body.length - PADDING.length, body, release)
        serve { held }

        val running = async { importer.import(guide) }
        awaitUntil { count("epg_channel") == 1L }
        guides.update(guide, 60, GuideStore.DEFAULT_REFRESH_INTERVAL_MS)
        release.countDown()

        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 0), running.await())
    }

    @Test
    fun anAddressThatNoLongerDecryptsStopsTheImportBeforeAnyRequest() = test {
        val (_, guide) = addImportedGuide()
        val before = snapshot()
        val requests = server.requestCount
        val restarted = importer(GuideStore(database, sessionVault(), matches, clock, io))

        assertEquals(GuideImportResult.MissingAddress, restarted.import(guide))

        assertEquals(requests, server.requestCount)
        assertEquals(before, snapshot())
    }

    /** What a killed process left of an import: no guide owns it. */
    @Test
    fun orphansGoInSmallStepsAndNothingElse() = test {
        addImportedGuide()
        val before = snapshot()
        driver.execute(null, "INSERT INTO epg_channel (id, epg_source_id, xmltv_id, display_names) VALUES (900, 'nobody', 'x', 'X'), (901, 'nobody', 'y', 'Y')", 0)
        repeat(1_200) { n ->
            driver.execute(null, "INSERT INTO programme (id, epg_channel_id, start) VALUES (${5_000 + n}, 900, $n)", 0)
            driver.execute(null, "INSERT INTO programme_text (programme_id, lang, title) VALUES (${5_000 + n}, 'fr', 'T')", 0)
        }

        driver.execute(null, "INSERT INTO programme_fts (docid, titles) SELECT programme_id, 't' FROM programme_text WHERE programme_id >= 5000", 0)

        val largest = largestTransactionOf("programme") { importer.purgeOrphans() }

        assertEquals(before, snapshot())
        assertIndexed()
        assertTrue(largest <= GuideImporter.BATCH, "$largest programmes in one transaction")
    }

    /** The deletion of the source does not wait for it. */
    @Test
    fun theContentOfAGuideGoneWithItsSourceIsPurged() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"))
        val guide = guides.addAnnounced(source, server.url("/guide.xml").toString())!!
        serve(guide(channelXml("one.fr"), programme("one.fr")))
        importer.import(guide)
        assertEquals(listOf(1L, 1L, 1L), CONTENT.map { count(it) })

        withContext(io) { sources.delete(source) }
        importer.purgeOrphans()

        assertEquals(listOf(0L, 0L, 0L), CONTENT.map { count(it) })
    }

    /** The guide is in place by then, and the caller would keep it for failed. */
    @Test
    fun aCleaningThatFailsOnceTheGuideIsInPlaceDoesNotFailTheImport() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"), channel("2", "Twice"))
        val guide = addGuide(source)
        serve(guide(channelXml("one.fr"), programme("one.fr", title = "Previous")))
        importer.import(guide)
        driver.execute(null, "CREATE TRIGGER no_delete BEFORE DELETE ON programme BEGIN SELECT RAISE(ABORT, 'full'); END", 0)
        // The second "Twice" undoes the match of the first, whose programme is then to be deleted.
        serve(guide(channelXml("one.fr"), channelXml("a", "Twice"), programme("one.fr", 1.hours), programme("a"), channelXml("b", "Twice")))

        assertEquals(GuideImportResult.Imported(channels = 3, programmes = 2, skipped = 0), importer.import(guide))
        assertEquals(setOf("1"), matches.matches(source).keys)

        driver.execute(null, "DROP TRIGGER no_delete", 0)
        importer.purgeOrphans()
        assertNothingLeft()
        assertEquals(listOf("a", "one.fr"), programmeChannels())
    }

    /** One transaction would hold every other write back, and put the whole guide in the journal. */
    @Test
    fun aDeletedGuideGoesInSmallSteps() = test {
        val (_, guide) = addImportedGuide()
        serve(longGuide())
        importer.import(guide)

        val largest = largestTransactionOf("programme") {
            guides.delete(guide)
            importer.purgeOrphans()
        }

        assertEquals(listOf(0L, 0L, 0L), CONTENT.map { count(it) })
        assertEquals(GuideImporter.BATCH, largest)
    }

    @Test
    fun noTransactionOfAnImportHoldsMoreThanABatch() = test {
        val (_, guide) = addImportedGuide()
        serve(longGuide())
        importer.import(guide)
        assertEquals(LONG, starts("one.fr").size)
        serve(longGuide())

        val largest = largestTransactionOf("programme") { importer.import(guide) }

        assertEquals(LONG, starts("one.fr").size)
        assertEquals(GuideImporter.BATCH, largest)
    }

    @Test
    fun twoImportsRunOneAfterTheOther() = test {
        val both = List(2) { addGuide(addSource(channel("1", "One", tvgId = "one.fr"))) }
        serve(guide(channelXml("one.fr"), programme("one.fr")))

        val results = both.map { async(Dispatchers.Default) { importer.import(it) } }.map { it.await() }

        assertEquals(List(2) { GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 0) }, results)
        assertEquals(listOf(2L, 2L, 2L), CONTENT.map { count(it) })
    }

    // --- when it is imported again

    /** The dates of the last good import and of the last one, after the clock of the test, and the failures since. */
    private fun fetches(guide: String): List<Any?> =
        driver.rows("SELECT last_refreshed_at, last_checked_at, failures FROM epg_source WHERE id = '$guide'").single().let { (good, last, failures) ->
            listOf(good, last).map { date -> date?.let { Instant.fromEpochMilliseconds(it.toLong()) - FIXED_INSTANT } } + failures?.toInt()
        }

    @Test
    fun anImportIsDatedAndAFailureCounted() = test {
        val (_, guide) = addImportedGuide(length = 6.hours)
        assertEquals(listOf(0.minutes, 0.minutes, 0), fetches(guide))
        val before = snapshot()

        now = FIXED_INSTANT + 1.hours
        serve { MockResponse(code = 503) }
        assertFailsWith<NetException.HttpStatus> { importer.import(guide) }
        assertEquals(listOf(0.minutes, 1.hours, 1), fetches(guide))
        assertEquals(RefreshFailure.SERVER, guides.get(guide)?.failure)
        now = FIXED_INSTANT + 2.hours
        serve(guide())
        assertEquals(GuideImportResult.Empty, importer.import(guide))
        assertEquals(listOf(0.minutes, 2.hours, 2), fetches(guide))
        assertEquals(RefreshFailure.EMPTY, guides.get(guide)?.failure)
        assertEquals(before, snapshot())

        now = FIXED_INSTANT + 3.hours
        serve(guide(channelXml("one.fr"), programme("one.fr")))
        importer.import(guide)
        assertEquals(listOf(3.hours, 3.hours, 0), fetches(guide))
        assertNull(guides.get(guide)?.failure)
    }

    /** Asking again soon may have the account blocked, and a full storage would have the guide downloaded for nothing. */
    @Test
    fun whatWillNotPassSoonWaitsForAWholeInterval() = test {
        val (_, guide) = addImportedGuide()
        suspend fun assertWaits() = assertEquals(now + 12.hours, guides.plans().single().dueAt(now))

        serve { MockResponse(code = 403) }
        assertFailsWith<NetException.HttpStatus> { importer.import(guide) }
        assertWaits()

        serve(longGuide())
        freeSpace = { 0 }
        assertFailsWith<XmltvException.NoSpace> { importer.import(guide) }
        assertWaits()
    }

    @Test
    fun whatWasStoppedChangedOrNeverAskedForIsNoFailure() = test {
        val (_, guide) = addImportedGuide()
        val before = fetches(guide)
        val release = CountDownLatch(1)
        val body = longGuide()

        val held = heldAfter(body.length * 3 / 4, body, release)
        serve { held }
        val running = launch { importer.import(guide) }
        awaitUntil { count("programme") > 2 * GuideImporter.BATCH }
        running.cancel()
        release.countDown()
        running.join()
        assertEquals(before, fetches(guide))

        // Refused at the address it no longer has.
        serve { runBlocking { guides.update(guide, 0, 1, server.url("/moved.xml").toString()) }; MockResponse(code = 403) }
        runCatching { importer.import(guide) }
        assertEquals(listOf(null, null, 0), fetches(guide))

        val restarted = GuideStore(database, sessionVault(), matches, clock, io)
        assertEquals(GuideImportResult.MissingAddress, importer(restarted).import(guide))
        assertEquals(listOf(null, null, 0), fetches(guide))
    }

    @Test
    fun onlyAGuideThatIsDueIsDownloadedByItsTask() = test {
        val (_, guide) = addImportedGuide()
        val asked = server.requestCount

        now = FIXED_INSTANT + 12.hours - 1.minutes
        assertEquals(null, importer.importIfDue(guide))
        assertEquals(asked, server.requestCount)
        now += 1.minutes
        assertTrue(importer.importIfDue(guide) is GuideImportResult.Imported)

        serve { MockResponse(code = 503) }
        now += 12.hours
        assertFailsWith<NetException.HttpStatus> { importer.importIfDue(guide) }
        assertEquals(null, importer.importIfDue(guide), "it waits for its next try")
        assertFailsWith<NetException.HttpStatus>("asked for by the user") { importer.import(guide) }
    }

    @Test
    fun aGuideNoSourceUsesIsNotDownloaded() = test {
        val guide = addGuide()
        serve(guide(channelXml("one.fr"), programme("one.fr")))

        assertEquals(null, importer.importIfDue(guide))
        assertEquals(null, importer.importIfDue("gone"))

        assertEquals(0, server.requestCount)
    }

    /** The screen and the task ask for the same guide. */
    @Test
    fun aTaskThatWaitedForAnotherImportFindsTheGuideThere() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one.fr")))
        val release = CountDownLatch(1)
        val body = guide(channelXml("one.fr"), programme("one.fr"), PADDING)
        val held = heldAfter(body.length - PADDING.length, body, release)
        serve { held }

        val first = async { importer.importIfDue(guide) }
        awaitUntil { count("epg_channel") == 1L }
        val second = async { importer.importIfDue(guide) }
        delay(50)
        release.countDown()

        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 0), first.await())
        assertEquals(null, second.await())
        assertEquals(1, server.requestCount)
    }

    // --- asked again only if changed

    /** A guide served with its validators, and what it was asked with. */
    private inner class ServedGuide(var body: String, var etag: String? = "\"v1\"") {
        val conditions = mutableListOf<String?>()
        var onAsked: () -> Unit = {}

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val condition = request.headers["If-None-Match"]
                    synchronized(conditions) { conditions += condition }
                    onAsked()
                    if (condition != null && condition == etag) return MockResponse(code = 304)
                    return MockResponse.Builder().body(body).apply { etag?.let { addHeader("ETag", it) } }.build()
                }
            }
        }

        /** How many times it was asked whole. */
        val whole get() = synchronized(conditions) { conditions.count { it == null } }
    }

    private suspend fun etag(guide: String) = guides.get(guide)!!.etag

    /** A source, its guide of two programmes to come, imported. */
    private suspend fun addServedGuide(vararg more: String = emptyArray(), offsetMinutes: Int = 0): Triple<String, String, ServedGuide> {
        val source = addSource(channel("1", "One", tvgId = "one.fr"))
        val guide = addGuide(source, offsetMinutes = offsetMinutes)
        val served = ServedGuide(guide(channelXml("one.fr"), channelXml("two.fr"), programme("one.fr"), programme("one.fr", 2.days), *more))
        assertTrue(importer.import(guide) is GuideImportResult.Imported)
        return Triple(source, guide, served)
    }

    @Test
    fun aGuideThatDidNotChangeKeepsItsContentAndCountsAsImported() = test {
        val (_, guide, served) = addServedGuide()
        assertEquals("\"v1\"", etag(guide))
        val etag = served.etag
        now += 1.hours
        served.etag = null
        served.body = guide()
        assertEquals(GuideImportResult.Empty, importer.import(guide))
        assertEquals(listOf(0.hours, 1.hours, 1), fetches(guide))
        assertEquals(etag, etag(guide), "that of the content in place")
        assertEquals(listOf(2.days), starts("one.fr"), "but what is over")
        val before = snapshot()

        served.etag = etag
        now = FIXED_INSTANT + 12.hours
        assertEquals(GuideImportResult.Unchanged, importer.importIfDue(guide))

        assertEquals(before, snapshot())
        assertEquals(listOf(12.hours, 12.hours, 0), fetches(guide))
        assertEquals(now + 12.hours, guides.plans().single().dueAt(now))
        assertEquals(listOf(null, etag, etag), served.conditions)
    }

    @Test
    fun aServerThatSaysNothingOfItsGuideGivesItWholeEachTime() = test {
        val (_, guide, served) = addServedGuide()
        served.etag = null

        repeat(2) { assertTrue(importer.import(guide) is GuideImportResult.Imported) }

        assertEquals(listOf(null, "\"v1\"", null), served.conditions)
        assertEquals(null, etag(guide))
    }

    /** What follows the seventh day was left out: the same file has more to give each day. */
    @Test
    fun aGuideThatGoesFurtherThanWhatIsKeptIsAlwaysAskedWhole() = test {
        val (_, guide, served) = addServedGuide(programme("one.fr", 8.days))
        assertEquals(null, etag(guide))

        now += 2.days
        importer.import(guide)

        assertEquals(listOf(0.hours, 2.days, 8.days).drop(1), starts("one.fr"))
        assertEquals("\"v1\"", etag(guide), "nothing is left out any more")
        assertEquals(GuideImportResult.Unchanged, importer.import(guide))
        assertEquals(2, served.whole)
    }

    @Test
    fun whatIsLeftOutForAChannelNobodyWatchesDoesNotCount() = test {
        val (_, guide) = addServedGuide(programme("two.fr", 8.days))

        assertEquals("\"v1\"", etag(guide))
    }

    /** A server may be wrong, for good. */
    @Test
    fun aGuideWithNothingLeftToComeIsAskedWhole() = test {
        val (_, guide, served) = addServedGuide()

        now += 2.days - 1.minutes
        assertEquals(GuideImportResult.Unchanged, importer.import(guide))
        now += 1.minutes
        assertTrue(importer.import(guide) is GuideImportResult.Imported)
        assertEquals(2, served.whole)
    }

    /** What was over for a clock ahead of time is not. */
    @Test
    fun aGuideImportedInTheFutureIsAskedWhole() = test {
        val (_, guide, served) = addServedGuide()

        now -= 1.hours
        assertTrue(importer.import(guide) is GuideImportResult.Imported)
        assertEquals(2, served.whole)
    }

    @Test
    fun aGuideIsAskedWholeForOtherLanguagesAndByAnUpdateOfTheApp() = test {
        withContext(io) { profiles.ensureDefault() }
        val (_, guide, served) = addServedGuide()
        suspend fun GuideImporter.assertWholeThenUnchanged(why: String) {
            val asked = served.whole
            assertTrue(import(guide) is GuideImportResult.Imported, why)
            assertEquals(GuideImportResult.Unchanged, import(guide), why)
            assertEquals(asked + 1, served.whole, why)
        }

        deviceLanguages = listOf("de-DE")
        importer.assertWholeThenUnchanged("language of the device")
        withContext(io) { profiles.setUiLanguage(profiles.current().id, "es") }
        importer.assertWholeThenUnchanged("language of a profile")
        importer(guides, appVersion = "1.1").assertWholeThenUnchanged("update")
    }

    @Test
    fun theGuidesAreTakenAgainAtOnceForALanguageTheyWereReadWithout() = test {
        withContext(io) { profiles.ensureDefault() }
        val (_, guide, served) = addServedGuide()
        suspend fun choose(tag: String?) {
            withContext(io) { profiles.setUiLanguage(profiles.current().id, tag) }
            importer.followLanguages()
        }
        suspend fun isDue() = guides.plans().single { it.id == guide }.isDue(now)
        // Kept from the start: the language of the device, whatever its region, and English.
        for (tag in listOf("nl", "en-GB", null)) {
            choose(tag)
            assertFalse(isDue(), "$tag")
        }

        choose("de")
        assertTrue(isDue(), "without the hour after the last import")
        assertTrue(starts("one.fr").isNotEmpty(), "what it shows stays meanwhile")
        val asked = served.whole
        assertTrue(importer.importIfDue(guide) is GuideImportResult.Imported)
        assertEquals(asked + 1, served.whole)
        choose("de-AT")
        assertFalse(isDue())
    }

    /** Another guide may be imported first, with the language: what the rest was read by is then no longer known. */
    @Test
    fun anImportWithANewLanguageHasTheOtherGuidesTakenAgainAtOnce() = test {
        withContext(io) { profiles.ensureDefault() }
        val (source, guide, _) = addServedGuide()
        val other = addGuide(source)
        withContext(io) { profiles.setUiLanguage(profiles.current().id, "de") }
        assertTrue(importer.import(other) is GuideImportResult.Imported)
        importer.followLanguages()

        assertTrue(guides.plans().single { it.id == guide }.isDue(now))
        assertFalse(guides.plans().single { it.id == other }.isDue(now))
        assertTrue(importer.importIfDue(guide) is GuideImportResult.Imported)
        assertFalse(guides.plans().single { it.id == other }.isDue(now), "each is taken once")
    }

    /** It began without the language, and ends after it was chosen. */
    @Test
    fun aLanguageChosenDuringAnImportHasTheGuideTakenAgainAfterIt() = test {
        withContext(io) { profiles.ensureDefault() }
        val (_, guide, served) = addServedGuide()
        served.etag = "\"v2\""
        var following: Job? = null
        served.onAsked = {
            profiles.setUiLanguage(profiles.current().id, "de")
            following = launch { importer.followLanguages() }
        }
        importer.import(guide)
        checkNotNull(following).join()

        assertTrue(guides.plans().single { it.id == guide }.isDue(now))
    }

    /** The texts in the new language were left out, the same file has them. */
    @Test
    fun aLanguageChangedDuringTheImportIsAskedForByTheNext() = test {
        withContext(io) { profiles.ensureDefault() }
        val (_, guide, served) = addServedGuide()
        served.etag = "\"v2\""
        served.onAsked = { deviceLanguages = listOf("de-DE") }
        importer.import(guide)

        assertTrue(importer.import(guide) is GuideImportResult.Imported)
        assertEquals(GuideImportResult.Unchanged, importer.import(guide))
    }

    @Test
    fun anOffsetThatChangesAsksForTheGuideWhole() = test {
        val (source, guide, served) = addServedGuide()

        guides.update(guide, 0, 2 * GuideStore.DEFAULT_REFRESH_INTERVAL_MS)
        assertEquals("\"v1\"", etag(guide), "its interval alone")
        guides.update(guide, 60, GuideStore.DEFAULT_REFRESH_INTERVAL_MS)
        assertEquals(null, etag(guide))
        importer.import(guide)
        assertEquals("\"v1\"", etag(guide))
        withContext(io) { sources.setOffset(source, 60) }
        assertEquals(null, etag(guide))

        importer.import(guide)
        served.etag = "\"v2\""
        served.onAsked = { runBlocking { guides.update(guide, 120, GuideStore.DEFAULT_REFRESH_INTERVAL_MS) } }
        assertTrue(importer.import(guide) is GuideImportResult.Imported)
        assertEquals(null, etag(guide), "imported for the previous one")
    }

    /** It was asked for before the channel came: the answer holds, not the content. */
    @Test
    fun aGuideThatLacksSomethingMeanwhileIsReadWhole() = test {
        val (source, guide, served) = addServedGuide(programme("two.fr"))
        served.onAsked = {
            served.onAsked = {}
            runBlocking {
                val before = matches.shownBy(source)
                channels.replaceCache(source, channels = listOf(channel("1", "One", tvgId = "one.fr"), channel("2", "Two", tvgId = "two.fr")))
                matches.rematch(source, before)
            }
        }

        assertTrue(importer.import(guide) is GuideImportResult.Imported)

        assertEquals(listOf("one.fr", "one.fr", "two.fr"), programmeChannels())
        assertEquals(listOf(null, "\"v1\"", null), served.conditions)
        assertEquals("\"v1\"", etag(guide))
        assertEquals(listOf(0.hours, 0.hours, 0), fetches(guide))
    }

    @Test
    fun anAnswerAboutThePreviousAddressCountsForNothing() = test {
        val (_, guide, served) = addServedGuide()
        served.onAsked = { runBlocking { guides.update(guide, 0, GuideStore.DEFAULT_REFRESH_INTERVAL_MS, server.url("/moved.xml").toString()) } }

        assertEquals(GuideImportResult.Superseded, importer.import(guide))

        assertEquals(listOf(null, null, 0), fetches(guide))
    }

    /** The list is put in place first, its channels matched next, which an app killed in between never does. */
    @Test
    fun aListWhoseChannelsAreNotMatchedYetHasTheGuideAskedWhole() = test {
        val one = channel("1", "One", tvgId = "one.fr")
        val (source, guide, served) = addServedGuide(programme("one.fr", (-30).hours))
        channels.replaceCache(source, channels = listOf(one.copy(catchup = Catchup(days = 2))))
        // Its channels are matched again for another reason, which does not see the deeper replay.
        guides.link(source, guide, GuideOrigin.MANUAL)

        assertTrue(importer.import(guide) is GuideImportResult.Imported)
        assertEquals(listOf<String?>(null, null), served.conditions)
        assertEquals(listOf((-30).hours, 0.hours, 48.hours), starts("one.fr"))

        matches.rematch(source, matches.shownBy(source))
        assertEquals(GuideImportResult.Unchanged, importer.import(guide), "the others ask as before")

        // The list comes again, its channels now matched: what it shows more than the one before last is not seen.
        channels.replaceCache(source, channels = listOf(one.copy(catchup = Catchup(days = 4))))
        val before = matches.shownBy(source)
        channels.replaceCache(source, channels = listOf(one.copy(catchup = Catchup(days = 4))))
        matches.rematch(source, before)
        assertTrue(importer.import(guide) is GuideImportResult.Imported)

        channels.replaceCache(source, channels = listOf(one.copy(catchup = Catchup(days = 6))))
        withContext(io) { sources.update(source, "Moved", SourceAddress("moved.invalid"), streamFormatOverride = null) }
        assertEquals(null, etag(guide), "the list it lacked something for is forgotten")
    }

    @Test
    fun anImportStoppedOrCutShortLeavesWhatIsKnownOfTheGuide() = test {
        val (_, guide) = addServedGuide()
        val release = CountDownLatch(1)
        val long = longGuide()
        val held = heldAfter(long.length * 3 / 4, long, release).newBuilder().addHeader("ETag", "\"v2\"").build()
        serve { held }
        val running = launch { importer.import(guide) }
        awaitUntil { count("programme") > 2 * GuideImporter.BATCH }
        running.cancel()
        release.countDown()
        running.join()
        assertEquals("\"v1\"", etag(guide), "stopped")

        serve { MockResponse.Builder().addHeader("ETag", "\"v3\"").body(long.dropLast(20)).build() }
        assertFailsWith<XmltvException.Truncated> { importer.import(guide) }
        assertEquals("\"v1\"", etag(guide), "cut short")
    }

    /** Its channels are then matched again outside that write, which an app killed in between never does. */
    @Test
    fun aGuideLostBySourceHasTheOthersAskedWhole() = test {
        val (source, guide) = addServedGuide()
        for (lose in listOf<suspend (String) -> Unit>({ guides.unlink(source, it) }, { guides.delete(it) })) {
            importer.import(guide)
            assertEquals("\"v1\"", etag(guide))
            lose(addGuide(source))
            assertEquals(null, etag(guide))
        }
    }

    /** Read twice, the file may have changed in between: neither answer speaks of all that was kept. */
    @Test
    fun aGuideReadTwiceKeepsWhatBothAnswersSay() = test {
        val guide = addGuide(addSource(channel("1", "Late", tvgId = "late.fr")))
        val served = ServedGuide(guide(channelXml("one.fr"), programme("late.fr"), channelXml("late.fr"), programme("late.fr", 1.hours)))
        var version = 0
        served.onAsked = { served.etag = "\"${++version}\"" }
        assertTrue(importer.import(guide) is GuideImportResult.Imported)
        assertEquals(null, etag(guide))

        served.onAsked = {}
        assertTrue(importer.import(guide) is GuideImportResult.Imported)
        assertEquals("\"2\"", etag(guide))
        assertEquals(listOf<String?>(null, null, null, null), served.conditions)
    }

    /** Linked while the matches were made, a source has none of its programmes in it. */
    @Test
    fun aGuideLinkedWhileItIsPutInPlaceIsDueAgain() = test {
        val (_, guide, served) = addServedGuide()
        val other = addSource(channel("2", "Two", tvgId = "two.fr"))
        served.etag = "\"v2\""
        driver.execute(null, "CREATE TRIGGER no_match BEFORE INSERT ON epg_match WHEN NEW.source_id = '$other' BEGIN SELECT RAISE(ABORT, 'full'); END", 0)
        driver.execute(null, "CREATE TRIGGER late_link AFTER UPDATE OF etag ON epg_source WHEN NEW.etag IS NOT NULL BEGIN " +
            "INSERT OR REPLACE INTO source_epg VALUES ('$other', NEW.id, 'MANUAL'); END", 0)

        importer.import(guide)

        assertEquals(null, etag(guide))
        assertEquals(listOf(guide), awaited())
    }

    // --- what is over

    /** What a guide that gives nothing new any more shows: its content only gets older. */
    @Test
    fun aGuideWhoseImportsFailLosesWhatIsOver() = test {
        val source = addSource(
            channel("0", "None", tvgId = "none"),
            channel("2", "Two", tvgId = "two", catchup = Catchup(days = 2)),
            channel("2b", "Two again", tvgId = "two", catchup = Catchup(days = 1)),
            channel("30", "Thirty", tvgId = "thirty", catchup = Catchup(days = 30)),
        )
        val guide = addGuide(source)
        val ids = listOf("none", "two", "thirty")
        val days = (-6..6).map { it.days }
        serve(guide(*(ids.map { channelXml(it) } + ids.flatMap { id -> days.map { programme(id, it) } }).toTypedArray()))
        importer.import(guide)
        assertEquals(days.filter { it >= 0.days }, starts("none"))
        serve { MockResponse(code = 503) }

        now += 4.days
        assertFailsWith<NetException> { importer.import(guide) }

        assertEquals(days.filter { it >= 4.days }, starts("none"))
        assertEquals(days.filter { it >= 2.days }, starts("two"), "the deepest replay of those that show it")
        assertEquals(days.filter { it >= (-3).days }, starts("thirty"), "seven days at most")
        assertEquals(count("programme"), count("programme_text"), "their texts went with them")
        assertNothingLeft()

        now += 30.days
        assertFailsWith<NetException> { importer.import(guide) }
        assertEquals(0L, count("programme"))
        assertEquals(0L, count("programme_text"))
        assertEquals(3L, count("epg_channel"), "what the channels are matched to stays")
        assertEquals(setOf("0", "2", "2b", "30"), matches.matches(source).keys)
    }

    @Test
    fun aGuideThatDidNotChangeLosesWhatIsOver() = test {
        val (_, guide, served) = addServedGuide()
        assertEquals(listOf(0.hours, 2.days), starts("one.fr"))

        now += 12.hours
        assertEquals(GuideImportResult.Unchanged, importer.import(guide))

        assertEquals(listOf(2.days), starts("one.fr"))
        assertEquals(1, served.whole)
    }

    /** To the minute, in the times shown, as an import keeps them. */
    @Test
    fun whatIsOverIsToldByTheTimesShown() = test {
        val source = addSource(channel("1", "One", tvgId = "one"), channel("2", "Two", tvgId = "two", catchup = Catchup(days = 1)), offsetMinutes = 90)
        val early = addSource(channel("1", "One", tvgId = "early"), offsetMinutes = -120)
        val guide = addGuide(source, early, offsetMinutes = 30)
        val ids = listOf("one", "two", "early")
        serve(guide(*(ids.map { channelXml(it) } + ids.flatMap { id -> (0..60).map { programme(id, it.hours) } }).toTypedArray()))
        importer.import(guide)
        serve { MockResponse(code = 503) }

        now += 48.hours
        assertFailsWith<NetException> { importer.import(guide) }

        assertEquals(46.hours, starts("one").first(), "shown two hours later: ends in an hour")
        assertEquals(22.hours, starts("two").first(), "with a day of replay")
        assertEquals(49.hours, starts("early").first(), "shown an hour and a half earlier")
        assertEquals(60.hours, starts("one").last())
    }

    @Test
    fun aProgrammeWithoutAnEndIsOverAfterADay() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one")))
        serve(guide(channelXml("one"), *listOf(0.hours, 2.hours, 30.hours).map { programme("one", it, length = null) }.toTypedArray()))
        importer.import(guide)
        serve { MockResponse(code = 503) }

        now += 25.hours
        assertFailsWith<NetException> { importer.import(guide) }

        assertEquals(listOf(2.hours, 30.hours), starts("one"))
    }

    /** A guide found unchanged, one no source uses any more, one whose address is lost: none is written anew. */
    @Test
    fun anyImportPurgesEveryGuide() = test {
        val source = addSource(channel("1", "One", tvgId = "one", catchup = Catchup(days = 7)))
        val (first, alone, unreadable) = List(3) { addGuide(source) }
        ServedGuide(guide(channelXml("one"), programme("one"), programme("one", 4.days)))
        listOf(unreadable, alone).forEach {
            importer.import(it)
            guides.unlink(source, it)
        }
        importer.import(first)
        driver.execute(null, "UPDATE epg_source SET url_cipher = X'00' WHERE id = '$unreadable'", 0)
        fun startsOf(guide: String) = driver.rows("SELECT start FROM programme JOIN epg_channel ON epg_channel.id = epg_channel_id WHERE epg_source_id = '$guide' ORDER BY start").size
        // Nobody sees what the last two hold, the replay of the channel being of no use to them.
        assertEquals(listOf(2, 2, 2), listOf(first, alone, unreadable).map { startsOf(it) })

        now += 2.hours
        assertEquals(GuideImportResult.Unchanged, importer.import(first))
        assertEquals(listOf(2, 1, 1), listOf(first, alone, unreadable).map { startsOf(it) })

        now += 5.days
        assertEquals(GuideImportResult.MissingAddress, importer.import(unreadable))
        assertEquals(listOf(2, 0, 0), listOf(first, alone, unreadable).map { startsOf(it) })

        // The clock of a box at rest for long: nothing is imported, and the start purges.
        now += 30.days
        importer.purgeOrphans()
        assertEquals(0L, count("programme"))
        assertNothingLeft()
    }

    @Test
    fun whatIsOverGoesInSmallSteps() = test {
        val ids = (1..40).map { "c$it" }
        val guide = addGuide(addSource(*ids.map { channel(it, it, tvgId = it) }.toTypedArray()))
        serve(guide(*(ids.map { channelXml(it) } + ids.flatMap { id -> (0 until 30).map { programme(id, it.minutes, length = 1.minutes) } }).toTypedArray()))
        importer.import(guide)
        assertEquals(1_200L, count("programme"))
        assertIndexed()
        now += 1.days

        driver.statements.clear()
        val largest = largestTransactionOf("programme") { importer.purgeOrphans() }
        val purge = driver.statements.filter { "programme" in it && "coalesce" in it }.distinct()
        assertEquals(4, purge.size)
        purge.forEach { sql -> assertEquals(emptyList(), driver.planOf(sql).filter { FULL_SCAN in it }, sql) }

        assertEquals(0L, count("programme"))
        assertIndexed()
        assertEquals(GuideImporter.BATCH, largest, "neither a transaction per channel nor a single one")
    }

    @Test
    fun aPurgeThatFailsDoesNotFailTheImport() = test {
        val (_, guide) = addImportedGuide()
        now += 3.hours
        driver.execute(null, "CREATE TRIGGER fail_here BEFORE DELETE ON programme WHEN OLD.stop < ${now.toEpochMilliseconds()} BEGIN SELECT RAISE(ABORT, 'fictive'); END", 0)

        importer.purgeOrphans()
        serve(guide(channelXml("one.fr"), programme("one.fr", 3.hours)))
        // The former content cannot go either: it is nobody's.
        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 0), importer.import(guide).also { driver.execute(null, "DROP TRIGGER fail_here", 0) })
    }

    /** A clock ahead has deleted what is still to come: once it is right again, the same file is to be read whole. */
    @Test
    fun whatAClockAheadPurgedIsAskedForAgain() = test {
        val guide = addGuide(addSource(channel("1", "One", tvgId = "one")))
        val served = ServedGuide(guide(channelXml("one"), *(0..5).map { programme("one", it.days) }.toTypedArray()))
        importer.import(guide)

        now += 3.days
        importer.purgeOrphans()
        assertEquals(listOf(3.days, 4.days, 5.days), starts("one"))
        now -= 3.days - 1.hours
        importer.import(guide)
        assertEquals((1..5).map { it.days }, starts("one").filter { it > 0.days })
        importer.import(guide)
        assertEquals(listOf(null, null, "\"v1\""), served.conditions, "once")
    }

    // --- when it lacks what a channel shows

    private suspend fun awaited() = guides.plans().filter { it.isAwaited }.map { it.id }

    @Test
    fun aGuideIsAskedAgainWhenItsSourceGainsAChannelOrReplay() = test {
        val one = channel("1", "One", tvgId = "one.fr")
        val (source, guide) = addImportedGuide()
        suspend fun import(vararg list: ReadChannel) {
            val before = matches.shownBy(source)
            channels.replaceCache(source, channels = list.toList())
            matches.rematch(source, before)
        }

        import(one, channel("2", "Nobody"), channel("3", "One again", tvgId = "one.fr"))
        assertEquals(emptyList(), awaited(), "nothing more to show")
        import(one, channel("2", "Two", tvgId = "two.fr"))
        assertEquals(listOf(guide), awaited())
        importer.import(guide)
        assertEquals(emptyList(), awaited())

        import(one.copy(catchup = Catchup(days = 2)), channel("2", "Two", tvgId = "two.fr"))
        assertEquals(listOf(guide), awaited())
        assertEquals(clock.now() + 1.hours, guides.plans().single().dueAt(clock.now()))
        importer.import(guide)

        import(one.copy(catchup = Catchup(days = 1)))
        assertEquals(emptyList(), awaited(), "less to show")
    }

    @Test
    fun aGuideGivenTheChannelsOfAnotherIsAskedAgain() = test {
        val source = addSource(channel("1", "One", tvgId = "one.fr"))
        val (first, second) = List(2) { addGuide(source) }
        serve(guide(channelXml("one.fr"), programme("one.fr")))
        importer.import(second)
        importer.import(first)
        assertEquals(first, matches.matches(source).getValue("1").guideId)
        assertEquals(emptyList(), awaited())

        // The first one loses the channel.
        serve(guide(channelXml("other.fr"), programme("other.fr")))
        importer.import(first)
        assertEquals(second, matches.matches(source).getValue("1").guideId)
        assertEquals(listOf(second), awaited())

        serve(guide(channelXml("one.fr"), programme("one.fr")))
        importer.import(second)
        importer.import(first)
        assertEquals(emptyList(), awaited())
        guides.unlink(source, first)
        assertEquals(listOf(second), awaited(), "its programmes went to the guide that was unlinked")
    }

    @Test
    fun aGuideLinkedToAnotherSourceIsDueAtOnceUnlessItFails() = test {
        val (_, guide) = addImportedGuide()
        val other = addSource(channel("1", "Two", tvgId = "two.fr"))

        guides.link(other, guide, GuideOrigin.MANUAL)
        assertTrue(guides.plans().single().isDue(clock.now()))
        importer.import(guide)
        guides.link(other, guide, GuideOrigin.ANNOUNCED)
        assertEquals(emptyList(), awaited(), "linked already")

        guides.unlink(other, guide)
        serve { MockResponse(code = 503) }
        runCatching { importer.import(guide) }
        guides.link(other, guide, GuideOrigin.MANUAL)
        assertEquals(clock.now() + 15.minutes, guides.plans().single().dueAt(clock.now()))
    }

    // --- helpers

    private suspend fun addSource(vararg list: ReadChannel, offsetMinutes: Int = 0): String = withContext(io) {
        val id = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        if (offsetMinutes != 0) sources.setOffset(id, offsetMinutes)
        channels.replaceCache(id, channels = list.toList())
        matches.rematch(id, before = emptyMap())
        id
    }

    private fun channel(key: String, name: String, tvgId: String? = null, catchup: Catchup? = null) =
        ReadChannel(key = key, name = name, tvgId = tvgId, catchup = catchup, stream = StreamRef.ProviderId(key))

    private suspend fun choose(source: String, key: String, guideChannel: GuideChannel) = withContext(io) {
        val hlc = HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io))
        OverlayEditor(database, vault, hlc, io).household.correctChannel(Delivered(Channel(source, key), key), ChannelCorrection.Guide(guideChannel))
    }

    private suspend fun addGuide(vararg users: String, offsetMinutes: Int = 0): String {
        val id = guides.add(server.url("/guide.xml").toString(), offsetMinutes)
        users.forEach { assertTrue(guides.link(it, id, GuideOrigin.MANUAL)) }
        return id
    }

    /** A source and its guide, imported with two channels and one programme. */
    private suspend fun addImportedGuide(length: Duration = 1.hours): Pair<String, String> {
        val source = addSource(channel("1", "One", tvgId = "one.fr"), channel("2", "Nobody"))
        val guide = addGuide(source)
        serve(guide(channelXml("one.fr"), channelXml("two.fr"), programme("one.fr", length = length, title = "Previous")))
        importer.import(guide)
        return source to guide
    }

    /** [LONG] programmes of one matched channel, each with a text. */
    private fun longGuide() = guide(channelXml("one.fr"), *Array(LONG) { programme("one.fr", it.minutes) })

    private fun guide(vararg elements: String) = elements.joinToString("\n", "<?xml version=\"1.0\"?>\n<tv>\n", "\n</tv>\n")

    private fun channelXml(id: String, vararg names: String = arrayOf(id)) =
        names.joinToString("", "<channel id=\"$id\">", "</channel>") { "<display-name>$it</display-name>" }

    /** A programme that starts [start] after the clock of the test. */
    private fun programme(
        channel: String,
        start: Duration = 0.seconds,
        length: Duration? = 1.hours,
        title: String = "Programme",
        content: String = "<title lang=\"fr\">$title</title>",
    ): String {
        val stop = length?.let { " stop=\"${xmltvTime(FIXED_INSTANT + start + it)}\"" }.orEmpty()
        return "<programme channel=\"$channel\" start=\"${xmltvTime(FIXED_INSTANT + start)}\"$stop>$content</programme>"
    }

    private fun xmltvTime(instant: Instant) = instant.toString().filter { it.isDigit() } + " +0000"

    private fun programmeChannels(): List<String?> =
        driver.rows("SELECT xmltv_id FROM programme JOIN epg_channel ON epg_channel.id = epg_channel_id ORDER BY xmltv_id").map { it.single() }

    private fun starts(xmltvId: String): List<Duration> =
        driver.rows("SELECT start FROM programme JOIN epg_channel ON epg_channel.id = epg_channel_id WHERE xmltv_id = '$xmltvId' ORDER BY start")
            .map { Instant.fromEpochMilliseconds(it.single()!!.toLong()) - FIXED_INSTANT }

    private fun snapshot() = (CONTENT + "epg_match").map { driver.rows("SELECT * FROM $it ORDER BY 1, 2") }

    private suspend fun count(table: String): Long = withContext(io) { driver.rows("SELECT count(*) FROM $table").single().single()!!.toLong() }

    private suspend fun awaitUntil(condition: suspend () -> Boolean) {
        while (!condition()) delay(5)
    }

    private suspend fun assertNothingLeft() {
        assertEquals(0L, count("epg_channel WHERE epg_source_id NOT IN (SELECT id FROM epg_source)"))
        assertEquals(0L, count("programme WHERE epg_channel_id NOT IN (SELECT id FROM epg_channel)"))
        assertEquals(0L, count("programme_text WHERE programme_id NOT IN (SELECT id FROM programme)"))
        assertIndexed()
    }

    /** The titles of every programme are there to be searched, and no other. */
    private fun assertIndexed() = assertEquals(
        driver.rows("SELECT DISTINCT programme_id FROM programme_text WHERE title IS NOT NULL ORDER BY 1"),
        driver.rows("SELECT docid FROM programme_fts ORDER BY 1"),
    )

    /** The most rows of [table] one transaction inserted or deleted during [block]. */
    private suspend fun largestTransactionOf(table: String, block: suspend () -> Unit): Int {
        driver.execute(null, "CREATE TEMP TABLE touched (n INTEGER)", 0)
        listOf("INSERT", "DELETE").forEach { event ->
            driver.execute(null, "CREATE TEMP TRIGGER touched_$event AFTER $event ON main.$table BEGIN INSERT INTO touched VALUES (1); END", 0)
        }
        var largest = 0
        var seen = 0
        driver.beforeTransaction = {
            val now = driver.rows("SELECT count(*) FROM touched").single().single()!!.toInt()
            largest = maxOf(largest, now - seen)
            seen = now
        }
        block()
        driver.beforeTransaction!!.invoke()
        driver.beforeTransaction = null
        return largest
    }

    private fun serve(body: String) = serve { MockResponse(body = body) }

    private fun serve(answer: () -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer()
        }
    }

    /** [body], held after its first [length] characters until [release]. */
    private fun heldAfter(length: Int, body: String, release: CountDownLatch) = MockResponse.Builder().body(object : MockResponseBody {
        override val contentLength = body.length.toLong()
        override fun writeTo(sink: BufferedSink) {
            sink.writeUtf8(body.take(length)).flush()
            release.await(30, TimeUnit.SECONDS)
            sink.writeUtf8(body.drop(length))
        }
    }).build()

    private companion object {
        val CONTENT = listOf("epg_channel", "programme", "programme_text")
        const val LONG = 4 * GuideImporter.BATCH + 10
        const val PADDING = "<!-- the rest of the guide -->"
    }
}
