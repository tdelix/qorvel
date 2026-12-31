package io.github.zimbrel.qorvel.core.refresh

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.db.CacheRead
import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.db.rows
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.Subscription
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.RedirectingInterceptor
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayStore
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.CountingDeviceKey
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.BufferedSink
import java.io.File
import java.nio.file.Files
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
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Whole imports from a local server into an in-memory database, under a real vault. Real
 * sockets and files: real time. Fictive values only.
 */
class SourceImporterTest {

    private val server = MockWebServer()
    private val asked = RedirectingInterceptor(server) { null }
    private val spoolDir: File = Files.createTempDirectory("source-importer-test").toFile()

    // One thread: the in-memory driver has one connection, which transactions of two threads would share.
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val net = NetClient(OkHttpClient.Builder().addInterceptor(asked).build(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val sources = SourceStore(database, FixedClock(FIXED_INSTANT))
    private val clock = SettableClock()
    private val session = Session()

    /** The app's objects on one vault; another one is the app after a restart without the Keystore. */
    private inner class Session(
        val vault: SecretVault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io),
        appVersion: String = "1.0",
    ) {
        val registry = SourceRegistry(sources, vault, io)
        val channels = ChannelStore(database, vault, io)
        val readers = SourceReaders(net, Path(spoolDir.path), FixedClock(FIXED_INSTANT), io)
        val matches = EpgMatchStore(database, io)
        val guides = GuideStore(database, vault, matches, FixedClock(FIXED_INSTANT), io)
        val announced = AnnouncedGuides(registry, channels, guides, importGuide = { GuideImportResult.Empty }, importDue = {})
        val importer = SourceImporter(registry, channels, matches, announced, readers, clock, io, appVersion)
    }

    private val registry get() = session.registry
    private val importer get() = session.importer

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
        driver.close()
        spoolDir.deleteRecursively()
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60.seconds) { body() } }

    // --- the three source types

    @Test
    fun anM3uListIsImportedInItsOwnOrderWithOneRequest() = test {
        serve { text(M3U_LIST) }
        val id = addM3u()

        assertEquals(ImportResult.Imported(channels = 4, skipped = 0), importer.import(id))

        assertEquals(listOf("Sport" to 0, "News" to 1), groups(id))
        assertEquals(listOf("Zulu", "Alpha"), names(id, "Sport"))
        assertEquals(listOf("Mike"), names(id, "News"))
        assertEquals(listOf("Ungrouped"), names(id, null))
        assertEquals(1, server.requestCount)
    }

    /** A Keystore call is slow on old hardware: the import of a list must not depend on it. */
    @Test
    fun anImportNeverCallsTheDeviceKeyWhateverTheNumberOfChannels() = test {
        val extinf = "#EXTINF:-1 catchup=\"default\" catchup-source=\"http://stream.example.invalid/fake/past\" group-title=\"G\","
        val list = (1..600).joinToString("\n", prefix = "#EXTM3U\n") { n ->
            "${extinf}Channel $n\n#EXTVLCOPT:http-user-agent=Fake\nhttp://stream.example.invalid/fake/$n"
        }
        serve { text(list) }
        val deviceKey = CountingDeviceKey()
        val settings = DeviceSettingStore(database, FixedClock(FIXED_INSTANT))
        val vault = openSecretVault(deviceKey, AesGcmCipher, sources, settings, io)
        assertEquals(VaultStorage.ENCRYPTED_ROWS, vault.storage)
        val opening = deviceKey.calls
        val kept = Session(vault)
        val id = kept.registry.add("List", null, M3U)

        assertEquals(ImportResult.Imported(channels = 600, skipped = 0), kept.importer.import(id))
        val read = assertIs<CacheRead.Readable<List<ReadChannel>>>(kept.channels.channelsInGroup(id, "G")).value

        assertEquals(600, read.count { it.headers.isNotEmpty() && it.catchup?.source != null }, "three encrypted columns each")
        assertEquals(CALLS_TO_CREATE, opening)
        assertEquals(opening, deviceKey.calls)
    }

    @Test
    fun anXtreamSourceInHttpsUnderAPathIsReadThereAndKeepsTheListOrder() = test {
        serveXtream(categories = categories("2" to "Second", "1" to "First"), streams = streams(30 to "2", 10 to "2", 20 to "1"))
        val id = addXtream()

        assertEquals(ImportResult.Imported(channels = 3, skipped = 0), importer.import(id))

        assertEquals(listOf("2" to 0, "1" to 1), groups(id))
        assertEquals(listOf("Channel 30", "Channel 10"), names(id, "2"), "the list order, not the numbers")
        assertEquals(setOf("https://panel.example.invalid/panel/player_api.php"), asked.seen.map { it.toString().substringBefore('?') }.toSet())
    }

    @Test
    fun aStalkerPortalIsImported() = test {
        serve { request ->
            when (request.url.queryParameter("action")) {
                "handshake" -> text(resource("stalker/handshake.json"))
                "get_profile" -> text(resource("stalker/profile.json"))
                "get_genres" -> text(resource("stalker/genres.json"))
                else -> text(resource("stalker/channels_page${request.url.queryParameter("p")}.json"))
            }
        }
        val address = SourceAddress("portal.example.invalid", basePath = "/stalker_portal/server/load.php")
        val id = registry.add("Portal", address, SourceSecrets.Stalker("00:1A:79:00:00:01", "FICTIVESERIAL"))

        assertEquals(ImportResult.Imported(channels = 6, skipped = 0), importer.import(id))
        assertEquals(6L, count("channel"))

        assertEquals(listOf("10" to 0, "11" to 1, "12" to 2), groups(id))
        assertEquals(listOf("Fictive One", "Fictive Three"), names(id, "10").take(2))
        assertEquals(setOf("/stalker_portal/server/load.php"), asked.seen.map { it.encodedPath }.toSet())
    }

    /** The overlay is the user's: the list comes and goes under it. */
    @Test
    fun theOverlayOfAChannelOutlivesTheImportsOfItsSource() = test {
        var streams = streams(1 to "1", 2 to "1")
        serveXtream({ categories("1" to "First") }, { streams })
        val id = addXtream()
        importer.import(id)
        val settings = DeviceSettingStore(database, FixedClock(FIXED_INSTANT))
        val clock = HybridLogicalClock("device", FixedClock(FIXED_INSTANT), FIXED_INSTANT, DeviceSettingHlcStore(settings, io))
        val overlay = OverlayStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), clock, io)
        overlay.write("$id/1", mapOf("name" to OverlayValue.Text("Mine")))
        val written = overlay.read("$id/1")
        assertEquals(1, written.size)

        importer.import(id)
        assertEquals(written, overlay.read("$id/1"), "the same list again")

        streams = streams(2 to "1")
        importer.import(id)
        assertEquals(listOf("Channel 2"), names(id, "1"))
        assertEquals(written, overlay.read("$id/1"), "its channel is gone")

        streams = streams(1 to "1", 2 to "1")
        importer.import(id)
        assertEquals(written, overlay.read("$id/1"), "its channel is back")
    }

    /** The guide follows the channels: a key may carry another channel than at the previous import. */
    @Test
    fun theChannelsOfAnImportAreMatchedToTheirGuideAgain() = test {
        var streams = """[{"num":1,"stream_id":1,"name":"One","epg_channel_id":"one.fr"},{"num":2,"stream_id":2,"name":"Two"}]"""
        serveXtream(categories = { "[]" }, streams = { streams })
        val id = addXtream()
        val matches = EpgMatchStore(database, io)
        val guides = GuideStore(database, session.vault, matches, FixedClock(FIXED_INSTANT), io)
        val guide = guides.add("http://guide.example.invalid/guide.xml")
        driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('$guide', 'one.fr', '1st'), ('$guide', 'new.fr', 'New')", 0)
        guides.link(id, guide, GuideOrigin.MANUAL)

        importer.import(id)
        assertEquals(mapOf("1" to "one.fr"), matches.matches(id).mapValues { it.value.xmltvId })

        streams = """[{"num":1,"stream_id":1,"name":"New","epg_channel_id":"new.fr"}]"""
        importer.import(id)
        assertEquals(mapOf("1" to "new.fr"), matches.matches(id).mapValues { it.value.xmltvId })

        driver.execute(null, "DELETE FROM epg_match", 0)
        streams = "[]"
        importer.import(id)
        assertEquals(emptyMap(), matches.matches(id), "the cache stayed: nothing to match")
    }

    /** The list tells the country once: it is kept for when the guide has the channel classified again. */
    @Test
    fun aChannelWhoseAttributeAloneTellsItsCountryKeepsIt() = test {
        serve { text("#EXTM3U\n#EXTINF:-1 tvg-id=\"one\" tvg-country=\"BE\",One\nhttp://s.invalid/1\n#EXTINF:-1,Two\nhttp://s.invalid/2") }
        val id = addM3u()
        val classifier = ChannelClassifier(database, DeviceSettingStore(database, clock), io)
        fun places() = driver.rows("SELECT country, country_origin FROM channel ORDER BY sort_order")
        val expected = listOf(listOf("BE", "TVG_COUNTRY"), listOf(null, "UNDETERMINED"))

        importer.import(id)
        classifier.classifyDue()
        assertEquals(expected, places())

        val guide = session.guides.add("http://guide.example.invalid/guide.xml")
        driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('$guide', 'one', 'One')", 0)
        session.guides.link(id, guide, GuideOrigin.MANUAL)
        classifier.classifyDue()
        assertEquals(expected, places())
    }

    /** Its past programmes were not kept: without replay nothing showed them. */
    @Test
    fun aGuideIsAskedAgainOnceItsSourceHasReplayOnAChannel() = test {
        val one = """"num":1,"stream_id":1,"name":"One","epg_channel_id":"one.fr""""
        var streams = "[{$one}]"
        serveXtream(categories = { "[]" }, streams = { streams })
        val id = addXtream()
        val guide = session.guides.add("http://guide.example.invalid/guide.xml")
        driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('$guide', 'one.fr', 'One')", 0)
        session.guides.link(id, guide, GuideOrigin.MANUAL)
        importer.import(id)
        assertTrue(session.guides.plans().single().isAwaited, "its channel came")
        driver.execute(null, "UPDATE epg_source SET last_refreshed_at = 1", 0)

        importer.import(id)
        assertFalse(session.guides.plans().single().isAwaited, "nothing more to show")

        streams = """[{$one,"tv_archive":1,"tv_archive_duration":"3"}]"""
        importer.import(id)
        assertTrue(session.guides.plans().single().isAwaited)
    }

    /** The list is in place by then: told as a failure, it would make the app forget the source just added. */
    @Test
    fun whatFailsOnceTheListIsInPlaceDoesNotFailTheImport() = test {
        serveXtream(categories = "[]", streams = """[{"num":1,"stream_id":1,"name":"One","epg_channel_id":"one.fr"}]""")
        val id = addXtream()
        importer.import(id)
        session.announced.accept(session.announced.proposals(id).single())
        val guide = session.guides.all().single()
        driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('${guide.id}', 'one.fr', 'One')", 0)
        registry.update(id, "Panel", ADDRESS, null, SourceSecrets.Xtream("renewed", "secret"))
        val list = """[{"num":1,"stream_id":1,"name":"One","epg_channel_id":"one.fr"},{"num":2,"stream_id":2,"name":"Two"}]"""
        serveXtream(categories = "[]", streams = list)

        // The matching fails: the address still follows.
        driver.execute(null, "CREATE TRIGGER no_match BEFORE INSERT ON epg_match BEGIN SELECT RAISE(ABORT, 'full'); END", 0)
        assertEquals(ImportResult.Imported(channels = 2, skipped = 0), importer.import(id))
        assertEquals(2L, count("channel"))
        assertEquals(0L, count("epg_match"))
        assertTrue("renewed" in session.guides.get(guide.id)!!.url!!)

        // The address does not follow: the channels are matched all the same.
        driver.execute(null, "DROP TRIGGER no_match", 0)
        driver.execute(null, "CREATE TRIGGER no_follow BEFORE UPDATE OF url_cipher ON epg_source BEGIN SELECT RAISE(ABORT, 'full'); END", 0)
        registry.update(id, "Panel", ADDRESS, null, SourceSecrets.Xtream("again", "secret"))
        assertEquals(ImportResult.Imported(channels = 2, skipped = 0), importer.import(id))
        assertEquals(1L, count("epg_match"))
    }

    // --- all or nothing

    @Test
    fun aListCutPastTheFirstBatchLeavesThePreviousImport() = test {
        var list = streams(1 to "1", 2 to "1")
        serveXtream(categories = { categories("1" to "First") }, streams = { list })
        val id = addXtream()
        importer.import(id)

        val long = streams(*Array(3 * SourceImporter.BATCH) { 100 + it to "1" })
        list = long.dropLast(long.length / 4)
        assertFailsWith<XtreamException.InvalidResponse> { importer.import(id) }

        assertEquals(listOf("Channel 1", "Channel 2"), names(id, "1"))
        assertEquals(0L, count("channel_import"))
    }

    @Test
    fun aCancelledImportLeavesThePreviousOneAndNothingStaged() = test {
        val release = CountDownLatch(1)
        val long = streams(*Array(3 * SourceImporter.BATCH) { 100 + it to "1" })
        var list = text(streams(1 to "1"))
        serve { request -> if (request.url.queryParameter("action") == "get_live_categories") text(categories("1" to "First")) else list }
        val id = addXtream()
        importer.import(id)

        list = heldAfter(long.length / 2, long, release)
        val importing = launch { importer.import(id) }
        importer.progress.first { (it[id] ?: 0) > 0 }
        assertEquals(SourceImporter.BATCH.toLong(), count("channel_import"))
        importing.cancelAndJoin()
        release.countDown()

        assertEquals(0L, count("channel_import"))
        assertEquals(listOf("Channel 1"), names(id, "1"))
        assertEquals(emptyMap(), importer.progress.value)
    }

    @Test
    fun whatTheSourceNoLongerDeliversIsRemoved() = test {
        var list = M3U_LIST
        serve { text(list) }
        val id = addM3u()
        importer.import(id)

        list = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Mike\nhttp://s.invalid/3\n"
        assertEquals(ImportResult.Imported(channels = 1, skipped = 0), importer.import(id))

        assertEquals(listOf("News" to 0), groups(id))
        assertEquals(listOf("Mike"), session.channels.names(id).map { it.name })
    }

    @Test
    fun aListWithoutAnyChannelKeepsTheCache() = test {
        var list = streams(1 to "1")
        serveXtream(categories = { categories("1" to "First") }, streams = { list })
        val id = addXtream()
        importer.import(id)

        list = "[]"
        assertEquals(ImportResult.Empty(skipped = 0), importer.import(id))

        assertEquals(listOf("Channel 1"), names(id, "1"))
        assertEquals(1, groups(id).size)
    }

    @Test
    fun aStreamDeliveredTwiceGivesTheLastOneAndIsCountedOnce() = test {
        serveXtream(
            categories = categories("1" to "First"),
            streams = """[{"stream_id":1,"name":"Old","category_id":"1"},{"stream_id":2,"name":"Two","category_id":"1"},{"stream_id":1,"name":"New","category_id":"1"}]""",
        )
        val id = addXtream()

        assertEquals(ImportResult.Imported(channels = 2, skipped = 0), importer.import(id))

        assertEquals(listOf("Two", "New"), names(id, "1"))
    }

    // --- decoration lines and sections

    private fun section(label: String) = SeparatorLines.SECTION + label

    /** Of the channels the source still delivers. */
    private fun keysAndGroups() = driver.rows("SELECT key, group_key, sort_order FROM channel WHERE removed_at IS NULL ORDER BY sort_order")

    @Test
    fun separatorsOfAnM3uListAreNoChannelsAndNameTheSectionOfThoseWithoutGroup() = test {
        serve { text(SECTIONED_M3U) }
        val id = addM3u()

        assertEquals(ImportResult.Imported(channels = 4, skipped = 0), importer.import(id))

        val belgium = section("|BE| BELGIQUE |BE|")
        // As at an import, any separator closes the section without group.
        assertEquals(listOf(belgium to 0, "News" to 1), groups(id))
        assertEquals("|BE| BELGIQUE |BE|", session.channels.groups(id).first().name)
        assertEquals(listOf("Alpha", "Beta"), names(id, belgium))
        assertEquals(listOf("Mike"), names(id, "News"))
        assertEquals(listOf("Gamma"), names(id, null), "after a separator with a group")
        assertEquals(listOf("0", "1", "2", "3"), keysAndGroups().map { it[2] }, "no gap where the separators were")
    }

    @Test
    fun separatorsOfAnXtreamListAreNoChannelsAndTheirSectionsComeAfterTheCategories() = test {
        val streams = """[{"num":1,"stream_id":1,"name":"===== NEWS ====="},{"num":2,"stream_id":2,"name":"Alpha"},""" +
            """{"num":3,"stream_id":3,"name":"Mike","category_id":"1"},{"num":4,"stream_id":4,"name":"Beta"},""" +
            """{"num":5,"stream_id":5,"name":"===== OTHER =====","category_id":"1"},{"num":6,"stream_id":6,"name":"Gamma"}]"""
        serveXtream(categories = categories("1" to "First"), streams = streams)
        val id = addXtream()

        assertEquals(ImportResult.Imported(channels = 4, skipped = 0), importer.import(id))

        assertEquals(listOf("1" to 0, section("NEWS") to 1), groups(id))
        assertEquals(listOf("Alpha", "Beta"), names(id, section("NEWS")))
        assertEquals(listOf("Mike"), names(id, "1"))
        assertEquals(listOf("Gamma"), names(id, null))
    }

    /** What the overlay holds of a channel goes by its key: a section changes its group, never its key. */
    @Test
    fun aRefreshTakesTheSeparatorsAwayAndGivesTheirSectionWithoutChangingAKey() = test {
        val separator = "#EXTINF:-1 tvg-id=\"sep\",•●★-----|BE| BELGIQUE |BE|-----★●•\nhttp://s.invalid/sep\n"
        var list = "#EXTM3U\n$separator#EXTINF:-1,Alpha\nhttp://s.invalid/1\n#EXTINF:-1,Beta\nhttp://s.invalid/2\n"
        serve { text(list) }
        val id = addM3u()
        assertEquals(ImportResult.Imported(channels = 3, skipped = 0), importer.import(id))
        val before = keysAndGroups().drop(1).map { it[0] }

        list = list.replace(" tvg-id=\"sep\"", "")
        assertEquals(ImportResult.Imported(channels = 2, skipped = 0), importer.import(id))

        assertEquals(before, keysAndGroups().map { it[0] })
        assertEquals(listOf<String?>("t:sep"), driver.rows("SELECT key FROM channel WHERE removed_at IS NOT NULL").map { it.single() }, "gone as a channel")
        assertEquals(List(2) { section("|BE| BELGIQUE |BE|") }, keysAndGroups().map { it[1] })
        assertEquals(listOf("Alpha", "Beta"), session.channels.names(id).map { it.name })
    }

    /** Section and radio flag of the channels the source still delivers, in its order. */
    private fun sectionsAndRadios() = driver.rows("SELECT key, section, is_radio FROM channel WHERE removed_at IS NULL ORDER BY sort_order")

    @Test
    fun eachChannelKeepsTheSectionOfItsOwnGroupInterleavedAsTheProviderDeliversThem() = test {
        serve {
            text(
                """
                #EXTM3U
                #EXTINF:-1 group-title="Fictive FHD",•●★----- ENFANCE -----★●•
                http://s.invalid/sep1
                #EXTINF:-1 group-title="Fictive FHD",Alpha
                http://s.invalid/1
                #EXTINF:-1 group-title="Junior HD",•●★----- SPORT -----★●•
                http://s.invalid/sep2
                #EXTINF:-1 group-title="Fictive FHD",Beta
                http://s.invalid/2
                #EXTINF:-1 group-title="Junior HD",Gamma
                http://s.invalid/3
                #EXTINF:-1,===== RADIOS =====
                http://s.invalid/sep3
                #EXTINF:-1 radio="true",Delta
                http://s.invalid/4
                """.trimIndent() + "\n",
            )
        }
        val id = addM3u()

        assertEquals(ImportResult.Imported(channels = 4, skipped = 0), importer.import(id))

        assertEquals(
            listOf(listOf("ENFANCE", "0"), listOf("ENFANCE", "0"), listOf("SPORT", "0"), listOf("RADIOS", "1")),
            sectionsAndRadios().map { it.drop(1) },
        )
    }

    @Test
    fun anXtreamRadioStreamIsMarkedARadio() = test {
        serveXtream(
            categories = categories("1" to "First"),
            streams = """[{"num":1,"stream_id":1,"name":"Alpha","category_id":"1","stream_type":"live"},""" +
                """{"num":2,"stream_id":2,"name":"Beta","category_id":"1","stream_type":"radio_streams"}]""",
        )
        val id = addXtream()

        importer.import(id)

        assertEquals(listOf("0", "1"), sectionsAndRadios().map { it[2] })
    }

    /** A list stored by a version that kept the separators as channels, as an import of the time left it. */
    private suspend fun storedByAnOlderVersion(id: String) {
        val channel = { key: String, name: String, group: String? -> ReadChannel(key = key, name = name, groupKey = group, stream = StreamRef.Address("http://s.invalid/$key")) }
        session.channels.replaceCache(
            id,
            groups = listOf(ReadCategory("News", "News", 0), ReadCategory("Sport", "Sport", 1)),
            channels = listOf(
                channel("s1", "•●★-----|BE| BELGIQUE |BE|-----★●•", null),
                channel("a", "Alpha", null),
                channel("s2", "===== INFO =====", "News"),
                channel("m", "Mike", "News"),
                channel("b", "Beta", null),
                channel("z", "Zulu", "Sport"),
            ),
        )
    }

    @Test
    fun aListStoredWithItsSeparatorsIsReplayedAtStartupWithoutAnyRequest() = test {
        val id = addM3u()
        storedByAnOlderVersion(id)

        importer.replayStoredLists()

        assertEquals(0, server.requestCount, "nothing is asked of the provider")
        assertEquals(listOf("s1", "s2"), driver.rows("SELECT key FROM channel WHERE removed_at IS NOT NULL ORDER BY key").map { it.single() })
        val belgium = section("|BE| BELGIQUE |BE|")
        assertEquals(
            listOf(listOf("a", belgium, "|BE| BELGIQUE |BE|"), listOf("m", "News", "INFO"), listOf("b", null, null), listOf("z", "Sport", null)),
            driver.rows("SELECT key, group_key, section FROM channel WHERE removed_at IS NULL ORDER BY sort_order"),
        )
        // As an import of an M3U list would order them: by their first channel.
        assertEquals(listOf(belgium to 0, "News" to 1, "Sport" to 2), groups(id))
        assertEquals(listOf<String?>(id), driver.rows("SELECT source_id FROM classification_due").map { it.single() })
        assertTrue(driver.rows("SELECT value FROM device_setting WHERE key = 'import_rules'").isNotEmpty())

        // Once only.
        driver.execute(null, "DELETE FROM classification_due", 0)
        importer.replayStoredLists()
        assertEquals(emptyList(), driver.rows("SELECT source_id FROM classification_due"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun theSectionsOfAnXtreamListComeAfterItsCategoriesWhenReplayed() = test {
        val id = addXtream()
        storedByAnOlderVersion(id)

        importer.replayStoredLists()

        assertEquals(listOf("News" to 0, "Sport" to 1, section("|BE| BELGIQUE |BE|") to 2), groups(id))
    }

    @Test
    fun anXtreamRefreshGivesTheSectionWithoutChangingAKey() = test {
        var streams = """[{"num":1,"stream_id":1,"name":"Alpha"},{"num":2,"stream_id":2,"name":"Beta"}]"""
        serveXtream(categories = { "[]" }, streams = { streams })
        val id = addXtream()
        importer.import(id)
        assertEquals(listOf(listOf("1", null), listOf("2", null)), keysAndGroups().map { it.take(2) })

        streams = streams.replace("[{", """[{"num":0,"stream_id":9,"name":"===== NEWS ====="},{""")
        assertEquals(ImportResult.Imported(channels = 2, skipped = 0), importer.import(id))

        assertEquals(listOf(listOf("1", section("NEWS")), listOf("2", section("NEWS"))), keysAndGroups().map { it.take(2) })
        // Stored before without it, each takes its section: it is part of what an import compares.
        assertEquals(listOf(listOf("1", "NEWS", "0"), listOf("2", "NEWS", "0")), sectionsAndRadios())
    }

    @Test
    fun anXtreamSeparatorInACategoryGivesItsLabelToTheChannelsOfThatCategory() = test {
        serveXtream(
            categories = categories("1" to "First"),
            streams = """[{"num":1,"stream_id":9,"name":"===== ENFANCE =====","category_id":"1"},""" +
                """{"num":2,"stream_id":1,"name":"Alpha","category_id":"1"}]""",
        )
        val id = addXtream()

        importer.import(id)

        assertEquals(listOf(listOf("1", "ENFANCE", "0")), sectionsAndRadios())
        assertEquals(listOf(listOf("1", "1")), keysAndGroups().map { it.take(2) })
    }

    @Test
    fun aLongListThatLosesItsSeparatorsIsNoShrunkList() = test {
        val channels = (1..120).joinToString("") { "#EXTINF:-1,Channel $it\nhttp://s.invalid/$it\n" }
        val separators = (1..50).joinToString("") { "#EXTINF:-1 tvg-id=\"s$it\",===== PART $it =====\nhttp://s.invalid/s$it\n" }
        var list = "#EXTM3U\n$separators$channels"
        serve { text(list) }
        val id = addM3u()
        assertEquals(ImportResult.Imported(channels = 170, skipped = 0), importer.import(id))

        list = list.replace(Regex(" tvg-id=\"s\\d+\""), "")
        assertEquals(ImportResult.Imported(channels = 120, skipped = 0), importer.import(id))
    }

    // --- secrets and changes meanwhile

    @Test
    fun aMissingSecretStopsTheImportBeforeAnyRequest() = test {
        serve { text(M3U_LIST) }
        val stalker = SourceSecrets.Stalker("00:1A:79:00:00:01", "FICTIVESERIAL")
        listOf(M3U, XTREAM, stalker).forEach { secrets ->
            val id = registry.add("Source", ADDRESS.takeIf { secrets != M3U }, secrets)
            secrets.fields().forEach { (field, value) ->
                session.vault.remove(field.keyOf(id))
                assertEquals(ImportResult.MissingSecrets, importer.import(id), "without $field")
                session.vault.put(field.keyOf(id), value)
            }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aSourceDeletedDuringItsImportLeavesNoRowBehind() = test {
        lateinit var id: String
        serveXtream(
            categories = { categories("1" to "First") },
            streams = { runBlocking { registry.delete(id) }; streams(1 to "1", 2 to "1") },
        )
        id = addXtream()

        assertEquals(ImportResult.Superseded, importer.import(id))
        assertEquals(ImportResult.Superseded, importer.import(id), "once it is gone")

        listOf("source", "source_secret", "channel", "provider_group", "channel_import", "source_guide").forEach {
            assertEquals(0L, count(it), it)
        }
    }

    @Test
    fun aSourceDeletedWhileItsListIsEmptyIsSupersededToo() = test {
        lateinit var id: String
        serveXtream(categories = { "[]" }, streams = { runBlocking { registry.delete(id) }; "[]" })
        id = addXtream()

        assertEquals(ImportResult.Superseded, importer.import(id))
    }

    @Test
    fun anXtreamReaderComposesItsAddressesInTheFormatOfTheSource() = test {
        val id = registry.add("Panel", ADDRESS, XTREAM, XtreamStreamFormat.HLS)

        val reader = session.readers.of(registry.open(id)!!.source)

        assertEquals(
            "https://panel.example.invalid/panel/live/fictive-user/fictive-pass/7.m3u8",
            reader.playbackUrl(StreamRef.ProviderId("7"), XTREAM),
        )
    }

    @Test
    fun theLimitAndTheFormatOfTheAccountAreStoredWithItsList() = test {
        var user = """"max_connections":"3","allowed_output_formats":["m3u8"]"""
        serveAccount { text("""{"user_info":{"auth":1,$user}}""") }
        val id = addXtream()

        assertIs<ImportResult.Imported>(importer.import(id))

        assertEquals(3L to XtreamStreamFormat.HLS, account(id))
        val stream = StreamRef.ProviderId("7")
        assertTrue(session.readers.of(sources.get(id)!!).playbackUrl(stream, XTREAM).endsWith("/7.m3u8"))
        registry.update(id, "Panel", ADDRESS, XtreamStreamFormat.TS)
        assertTrue(session.readers.of(sources.get(id)!!).playbackUrl(stream, XTREAM).endsWith("/7.ts"), "the user's choice first")

        user = """"max_connections":"1","allowed_output_formats":["m3u8","ts"]"""
        importer.import(id)
        assertEquals(1L to XtreamStreamFormat.TS, account(id))
    }

    /** The list is worth having without it, and fails by itself when the account is refused. */
    @Test
    fun anAccountThatDoesNotAnswerKeepsWhatItSaidAndFailsNoImport() = test {
        var answer = text("""{"user_info":{"auth":1,"max_connections":"3","allowed_output_formats":["m3u8"]}}""")
        serveAccount { answer }
        val id = addXtream()
        importer.import(id)

        listOf(MockResponse(code = 500), text("not json"), text("""{"user_info":{"auth":0}}""")).forEach {
            answer = it
            assertIs<ImportResult.Imported>(importer.import(id))
            assertEquals(3L to XtreamStreamFormat.HLS, account(id))
        }
    }

    private fun account(id: String) = sources.get(id)!!.let { it.max_connections to it.stream_format }

    @Test
    fun theEndOfTheSubscriptionIsReadAgainWithEachListAndKeptWhenTheAccountDoesNotAnswer() = test {
        var answer = text("""{"user_info":{"auth":1,"status":"Active","exp_date":"1830297600"}}""")
        serveAccount { answer }
        val id = addXtream()

        importer.import(id)
        assertEquals(Subscription.ENDS to 1_830_297_600_000L, subscription(id))

        answer = text("""{"user_info":{"auth":1,"status":"Active","exp_date":"1861920000"}}""")
        importer.import(id)
        assertEquals(Subscription.ENDS to 1_861_920_000_000L, subscription(id))

        listOf(MockResponse(code = 500), text("not json"), text("""{"user_info":{"auth":0}}""")).forEach {
            answer = it
            assertIs<ImportResult.Imported>(importer.import(id))
            assertEquals(Subscription.ENDS to 1_861_920_000_000L, subscription(id))
        }

        answer = text("""{"user_info":{"auth":1,"status":"Active","exp_date":null}}""")
        importer.import(id)
        assertEquals(Subscription.ENDLESS to null, subscription(id))
    }

    /** The list came: it is put in place all the same, and the screen says why the next ones will not. */
    @Test
    fun anAccountFoundExpiredAfterItsListKeepsTheEndItGave() = test {
        serveAccount { text("""{"user_info":{"auth":1,"status":"Expired","exp_date":"1767225600"}}""") }
        val id = addXtream()

        assertIs<ImportResult.Imported>(importer.import(id))

        assertEquals(Subscription.EXPIRED to 1_767_225_600_000L, subscription(id))
    }

    /** The refusal of the list tells the end: nothing more is asked of the panel. */
    @Test
    fun aListRefusedForAnExpiredAccountKeepsTheEndTheRefusalGave() = test {
        serve { text("""{"user_info":{"auth":1,"status":"Expired","exp_date":"1767225600"}}""") }
        val id = addXtream()

        assertFailsWith<XtreamException.AccountExpired> { importer.import(id) }

        assertEquals(RefreshFailure.ACCOUNT_EXPIRED to null, outcome(id))
        assertEquals(Subscription.EXPIRED to 1_767_225_600_000L, subscription(id))
        assertEquals(1, server.requestCount, "the account is not asked once more")
    }

    private fun subscription(id: String) = sources.get(id)!!.let { it.subscription to it.subscription_end }

    /** A panel with one channel, whose account gives [answer]. */
    private fun serveAccount(answer: () -> MockResponse) = serve { request ->
        when (request.url.queryParameter("action")) {
            null -> answer()
            "get_live_categories" -> text(categories("1" to "First"))
            else -> text(streams(1 to "1"))
        }
    }

    @Test
    fun anAddressOrSecretsChangedDuringTheImportVoidItARenameDoesNot() = test {
        var change: suspend (String) -> Unit = {}
        lateinit var id: String
        serveXtream(
            categories = { categories("1" to "First") },
            streams = { runBlocking { change(id) }; streams(1 to "1") },
        )
        id = addXtream()

        change = { registry.update(it, "Moved", SourceAddress("moved.example.invalid"), null) }
        assertEquals(ImportResult.Superseded, importer.import(id))
        change = { registry.update(it, "Moved", SourceAddress("moved.example.invalid"), null, SourceSecrets.Xtream("new-user", "new-pass")) }
        assertEquals(ImportResult.Superseded, importer.import(id))
        assertEquals(0L, count("channel") + count("channel_import") + count("provider_group"))
        assertNull(refreshedAt(id))

        change = { registry.update(it, "Renamed", SourceAddress("moved.example.invalid"), null) }
        assertIs<ImportResult.Imported>(importer.import(id))
    }

    @Test
    fun aCacheUnderALostKeyIsImportedAgainOnceTheSecretsAreBack() = test {
        serve { text(M3U_LIST) }
        val id = addM3u()
        importer.import(id)
        assertNull(importer.importIfUnreadable(id))
        assertEquals(1, server.requestCount)

        val restarted = Session()
        assertIs<CacheRead.Unreadable>(restarted.channels.channelsInGroup(id, "Sport"))
        assertEquals(ImportResult.MissingSecrets, restarted.importer.importIfUnreadable(id))
        assertEquals(1, server.requestCount)

        restarted.registry.update(id, "List", null, null, M3U)
        assertEquals(ImportResult.Imported(channels = 4, skipped = 0), restarted.importer.importIfUnreadable(id))
        assertEquals(listOf("Zulu", "Alpha"), restarted.names(id, "Sport"))
    }

    // --- what is kept

    @Test
    fun announcedGuidesAreKeptEncryptedAndReplacedByTheNextImport() = test {
        var header = "#EXTM3U url-tvg=\"$GUIDE,http://g.invalid/2.xml\""
        serve { text("$header\n$M3U_LIST") }
        val id = addM3u()
        importer.import(id)

        assertEquals(CacheRead.Readable(listOf(GUIDE, "http://g.invalid/2.xml")), session.channels.announcedGuides(id))
        val stored = driver.executeQuery(null, "SELECT url_cipher FROM source_guide ORDER BY position", { cursor ->
            cursor.next()
            QueryResult.Value(cursor.getBytes(0)!!.decodeToString())
        }, 0).value
        assertFalse("fictive-pass" in stored, "the guide address is in clear")

        header = "#EXTM3U"
        importer.import(id)
        assertEquals(CacheRead.Readable(emptyList()), session.channels.announcedGuides(id))
    }

    /** The address of the guide copies the credentials of the source. */
    @Test
    fun theImportAfterACredentialChangeGivesTheAnnouncedGuideItsNewAddress() = test {
        var guide = GUIDE
        serve { text("#EXTM3U url-tvg=\"$guide\"\n$M3U_LIST") }
        val id = addM3u()
        importer.import(id)
        session.announced.accept(session.announced.proposals(id).single())
        guide = GUIDE.replace("fictive-pass", "fictive-pass-2")
        registry.update(id, "List", null, null, SourceSecrets.M3u("http://example.invalid/fake/list-2.m3u"))

        importer.import(id)

        assertEquals(listOf<String?>(guide), session.guides.all().map { it.url })
        assertEquals(emptyList(), session.announced.proposals(id))
    }

    @Test
    fun oversizedChannelsAreSkippedAndCountedTheirNeighboursStayReadable() = test {
        val huge = "x".repeat(200_000)
        serve {
            text(
                """
                #EXTM3U
                #EXTINF:-1 group-title="G",Before
                http://s.invalid/1
                #EXTINF:-1 group-title="G",Long address
                http://s.invalid/$huge
                #EXTINF:-1 group-title="G",Long header
                #EXTVLCOPT:http-referrer=$huge
                http://s.invalid/2
                #EXTINF:-1 group-title="G" catchup="default" catchup-source="http://s.invalid/$huge",Long template
                http://s.invalid/3
                #EXTINF:-1 group-title="G",$huge
                http://s.invalid/4
                #EXTINF:-1 group-title="$huge",Long group
                http://s.invalid/5
                #EXTINF:-1 group-title="G" tvg-logo="data:image/png;base64,$huge",After
                http://s.invalid/6
                """.trimIndent(),
            )
        }
        val id = addM3u()

        assertEquals(ImportResult.Imported(channels = 2, skipped = 5), importer.import(id))

        assertEquals(listOf("G" to 0), groups(id))
        val kept = session.read(id, "G")
        assertEquals(listOf("Before", "After"), kept.map { it.name })
        assertNull(kept.last().logoUrl)
    }

    @Test
    fun anOversizedCategoryNameIsCut() = test {
        serveXtream(categories = categories("1" to "n".repeat(200_000)), streams = streams(1 to "1"))
        val id = addXtream()

        importer.import(id)

        assertTrue(session.channels.groups(id).single().name.length in 1..1_000)
    }

    // --- progress and concurrency

    @Test
    fun progressGoesFromZeroByBatchesAndEndsWithTheImport() = test {
        serveXtream(categories = categories("1" to "First"), streams = streams(*Array(2 * SourceImporter.BATCH + 1) { it + 1 to "1" }))
        val id = addXtream()
        val seen = mutableListOf<Int?>()
        val caller = Thread.currentThread()
        val onCaller = mutableListOf<Int>()
        // Unconfined: resumed on the thread that counts, hence the one the import runs on.
        val watching = launch(Dispatchers.Unconfined) {
            importer.progress.collect { counts ->
                seen += counts[id]
                if (Thread.currentThread() == caller) counts[id]?.let(onCaller::add)
            }
        }

        importer.import(id)
        watching.cancelAndJoin()

        assertNull(seen.last())
        assertEquals(emptyList(), onCaller, "the import runs on its caller's thread")
        val counts = seen.filterNotNull()
        assertEquals(0, counts.first())
        assertEquals(counts.sorted(), counts)
        assertTrue(counts.all { it % SourceImporter.BATCH <= 1 }, "$counts")

        server.dispatcher = dispatcher { MockResponse.Builder().code(500).build() }
        assertFailsWith<NetException.HttpStatus> { importer.import(id) }
        assertEquals(emptyMap(), importer.progress.value)
    }

    @Test
    fun orphanSpoolFilesGoWhenNoImportRuns() = test {
        serve { text(M3U_LIST) }
        val id = addM3u()
        val other = File(spoolDir, "kept.txt").apply { writeText("x") }
        val orphan = File(spoolDir, "m3u-1f.tmp").apply { writeText("x") }

        importer.purgeOrphans()
        assertFalse(orphan.exists())

        orphan.writeText("x")
        importer.import(id)
        assertEquals(listOf(other), spoolDir.listFiles()!!.toList())
    }

    @Test
    fun channelsStagedByAKilledProcessGoAtStartup() = test {
        val left = ReadChannel(key = "k", name = "Left", stream = StreamRef.Address("http://stream.invalid/1"))
        val id = addM3u()
        session.channels.stage(id, session.channels.seal(id, listOf(IndexedValue(0, left))))
        assertEquals(1L, count("channel_import"))

        importer.purgeOrphans()

        assertEquals(0L, count("channel_import"))
    }

    @Test
    fun aSecondImportLeavesTheFileOfTheFirstAlone() = test {
        val release = CountDownLatch(1)
        serve { request ->
            if (request.url.encodedPath == "/slow.m3u") {
                heldAfter(40, M3U_LIST, release)
            } else {
                text(M3U_LIST)
            }
        }
        val slow = registry.add("Slow", null, SourceSecrets.M3u("http://list.example.invalid/slow.m3u"))
        val fast = addM3u()

        val first = async { importer.import(slow) }
        while (spoolDir.listFiles()!!.isEmpty()) delay(10)
        val file = spoolDir.listFiles()!!.single()
        importer.purgeOrphans()
        assertIs<ImportResult.Imported>(importer.import(fast))

        assertTrue(file.exists(), "the file of the first import is gone")
        release.countDown()
        assertEquals(ImportResult.Imported(channels = 4, skipped = 0), first.await())
        assertEquals(0, spoolDir.listFiles()!!.size)
    }

    @Test
    fun twoImportsOfOneSourceRunOneAfterTheOther() = test {
        var running = 0
        var most = 0
        serveXtream(
            categories = { most = maxOf(most, ++running); categories("1" to "First") },
            streams = { Thread.sleep(50); running--; streams(1 to "1") },
        )
        val id = addXtream()
        // The one that waited for the first list of all has nothing more to ask.
        importer.import(id)

        val results = List(2) { async(Dispatchers.Default) { importer.import(id) } }.awaitAll()

        assertEquals(List(2) { ImportResult.Imported(channels = 1, skipped = 0) }, results)
        assertEquals(1, most)
        assertEquals(1L, count("channel"))
    }

    // --- refresh dates

    private fun refreshedAt(id: String) = sources.get(id)?.last_refreshed_at

    @Test
    fun onlyAnImportThatPutsItsListInPlaceDatesTheSource() = test {
        var answer = text(M3U_LIST)
        serve { answer }
        val id = addM3u()
        assertNull(refreshedAt(id))

        importer.import(id)
        assertEquals(clock.instant.toEpochMilliseconds(), refreshedAt(id))

        val first = refreshedAt(id)
        clock.instant += 1.hours
        answer = text("#EXTM3U\n")
        assertIs<ImportResult.Empty>(importer.import(id))
        assertEquals(first, refreshedAt(id), "empty")
        answer = MockResponse(code = 500)
        assertFailsWith<NetException.HttpStatus> { importer.import(id) }
        assertEquals(first, refreshedAt(id), "failed")
        val release = CountDownLatch(1)
        answer = heldAfter(40, M3U_LIST, release)
        val stopped = launch { importer.import(id) }
        while (spoolDir.listFiles()!!.isEmpty()) delay(10)
        stopped.cancelAndJoin()
        release.countDown()
        assertEquals(first, refreshedAt(id), "stopped")
    }

    @Test
    fun aSourceIsRefreshedOnlyOnceDue() = test {
        serve { text(M3U_LIST) }
        val id = addM3u()
        importer.import(id)

        clock.instant += 24.hours - 1.minutes
        assertNull(importer.importIfDue(id))
        assertEquals(1, server.requestCount)

        clock.instant += 1.minutes
        assertEquals(ImportResult.Imported(channels = 4, skipped = 0), importer.importIfDue(id))
        assertEquals(clock.instant.toEpochMilliseconds(), refreshedAt(id))
    }

    @Test
    fun aRefreshAskedForDuringTheImportOfItsSourceMakesNoSecondOne() = test {
        val release = CountDownLatch(1)
        serve { heldAfter(40, M3U_LIST, release) }
        val id = addM3u()
        clock.instant += 48.hours

        val shown = async { importer.import(id) }
        while (spoolDir.listFiles()!!.isEmpty()) delay(10)
        val refresh = async { importer.importIfDue(id) }
        delay(50)
        release.countDown()

        assertIs<ImportResult.Imported>(shown.await())
        assertNull(refresh.await())
        assertEquals(1, server.requestCount)
    }

    /** Whoever keeps the connection for something else has it back before the list is read. */
    @Test
    fun aRefreshAsksForItsListWithinWhatIsOnlineAlone() = test {
        serve { text(M3U_LIST) }
        val id = addM3u()
        clock.instant += 24.hours
        val left = mutableListOf<Pair<Int, Int>>()
        val result = importer.importIfDue(id) { ask ->
            ask()
            left += server.requestCount to (importer.progress.value[id] ?: -1)
        }
        assertEquals(ImportResult.Imported(channels = 4, skipped = 0), result)
        assertEquals(listOf(1 to 0), left, "downloaded, and nothing read of it yet")
    }

    @Test
    fun aRefreshOfADeletedSourceAsksNothing() = test {
        assertEquals(ImportResult.Superseded, importer.importIfDue("gone"))
        assertEquals(0, server.requestCount)
    }

    // --- asked again only if changed

    /** A list served with its validators, and how many times it was whole. */
    private inner class ServedList(var body: String = M3U_LIST, var etag: String? = "\"v1\"", var lastModified: String? = "Sat, 12 Dec 2026 09:00:00 GMT") {
        var whole = 0
        val conditions = mutableListOf<String?>()

        init {
            serve { request ->
                val condition = request.headers["If-None-Match"] ?: request.headers["If-Modified-Since"]
                conditions += condition
                if (condition != null && condition in listOf(etag, lastModified)) return@serve MockResponse(code = 304)
                whole++
                MockResponse.Builder().body(body).apply { etag?.let { addHeader("ETag", it) } }
                    .apply { lastModified?.let { addHeader("Last-Modified", it) } }.build()
            }
        }
    }

    private fun validators(id: String) = sources.get(id)!!.let { it.etag to it.last_modified }

    @Test
    fun aListThatDidNotChangeIsLeftAsItIsAndCountsAsRefreshed() = test {
        val list = ServedList()
        val id = addM3u()
        assertIs<ImportResult.Imported>(importer.import(id))
        assertEquals(list.etag to list.lastModified, validators(id))
        val imported = refreshedAt(id)
        driver.execute(null, "CREATE TRIGGER no_write BEFORE DELETE ON channel BEGIN SELECT RAISE(ABORT, 'written'); END", 0)

        clock.instant += 24.hours
        assertEquals(ImportResult.Unchanged, importer.importIfDue(id))

        assertEquals(1, list.whole)
        assertEquals(listOf("Zulu", "Alpha"), names(id, "Sport"))
        assertEquals(imported, refreshedAt(id), "the list is that of the first day")
        assertEquals(clock.instant.toEpochMilliseconds(), sources.get(id)!!.last_checked_at)
        assertNull(importer.importIfDue(id), "it is not late any more")
        assertEquals(clock.instant + 24.hours, sources.get(id)!!.refreshPlan(failed = null).dueAt(clock.instant))
        assertEquals(list.etag to list.lastModified, validators(id))
    }

    @Test
    fun aDateAloneIsEnoughToAsk() = test {
        val list = ServedList(etag = null)
        val id = addM3u()
        importer.import(id)

        assertEquals(ImportResult.Unchanged, importer.import(id))
        assertEquals(listOf(null, list.lastModified), list.conditions)
    }

    @Test
    fun aServerThatSaysNothingOfItsListGivesItWholeEachTime() = test {
        val list = ServedList()
        val id = addM3u()
        importer.import(id)
        list.etag = null
        list.lastModified = null

        repeat(2) { assertEquals(ImportResult.Imported(channels = 4, skipped = 0), importer.import(id)) }

        assertEquals(null to null, validators(id), "those of the previous list are gone")
        assertEquals(listOf(null, "\"v1\"", null), list.conditions)
    }

    @Test
    fun anEtagThatChangesEachTimeGivesTheListWhole() = test {
        val list = ServedList(lastModified = null)
        val id = addM3u()

        repeat(3) { n ->
            list.etag = "\"$n\""
            assertIs<ImportResult.Imported>(importer.import(id))
        }

        assertEquals(3, list.whole)
        assertEquals("\"2\"" to null, validators(id))
    }

    @Test
    fun theValidatorsAreThoseOfTheListInPlace() = test {
        val list = ServedList()
        val id = addM3u()
        importer.import(id)
        val known = validators(id)

        list.etag = "\"v2\""
        list.lastModified = null
        list.body = "#EXTM3U\n"
        assertIs<ImportResult.Empty>(importer.import(id))
        assertEquals(known, validators(id), "a list without a channel is not stored")
        serve { cut(M3U_LIST, "\"v3\"") }
        assertFailsWith<NetException> { importer.import(id) }
        assertEquals(known, validators(id), "a list cut short")
        val release = CountDownLatch(1)
        serve { heldAfter(40, M3U_LIST, release).newBuilder().addHeader("ETag", "\"v4\"").build() }
        val stopped = launch { importer.import(id) }
        while (spoolDir.listFiles()!!.isEmpty()) delay(10)
        stopped.cancelAndJoin()
        release.countDown()
        assertEquals(known, validators(id), "a list stopped")

        registry.update(id, "List", null, null, SourceSecrets.M3u("http://list.example.invalid/other.m3u"))
        assertEquals(null to null, validators(id), "another list")
    }

    @Test
    fun aListThatIsNotThereIsAskedWhole() = test {
        val list = ServedList()
        val id = addM3u()
        importer.import(id)

        driver.execute(null, "UPDATE channel SET stream_cipher = X'00'", 0)
        assertIs<ImportResult.Imported>(importer.importIfUnreadable(id))
        driver.execute(null, "DELETE FROM channel", 0)
        assertIs<ImportResult.Imported>(importer.import(id))
        assertEquals(listOf<String?>(null, null, null), list.conditions)
        assertEquals(listOf("Zulu", "Alpha"), names(id, "Sport"))
    }

    /** An update may read the same list otherwise. */
    @Test
    fun anUpdateOfTheAppAsksForTheListWhole() = test {
        val list = ServedList()
        val id = addM3u()
        importer.import(id)

        val updated = Session(session.vault, appVersion = "1.1").importer
        assertIs<ImportResult.Imported>(updated.import(id))
        assertEquals(ImportResult.Unchanged, updated.import(id))
        assertEquals(2, list.whole)
    }

    /** A list the provider did not change still gives the numbers of its channels to the version of the app that reads them. */
    @Test
    fun channelNumbersReadByAnUpdateComeWithTheFirstRefreshAfterIt() = test {
        val list = ServedList()
        val id = addM3u()
        importer.import(id)
        // What the former version read of the same list: no number.
        list.body = M3U_LIST.replace("#EXTINF:-1 group-title=\"Sport\",Zulu", "#EXTINF:-1 tvg-chno=\"7\" group-title=\"Sport\",Zulu")
            .replace("#EXTINF:-1 group-title=\"News\",Mike", "#EXTINF:-1 tvg-chno=\"012\" group-title=\"News\",Mike")
        assertEquals(ImportResult.Unchanged, importer.import(id))
        assertEquals(listOf<Int?>(null, null), session.read(id, "Sport").map { it.number })

        val updated = Session(session.vault, appVersion = "1.1")
        assertEquals(ImportResult.Imported(channels = 4, skipped = 0), updated.importer.import(id))

        assertEquals(listOf(7, null), updated.read(id, "Sport").map { it.number })
        assertEquals(listOf(12), updated.read(id, "News").map { it.number })
        assertEquals(listOf("Zulu", "Alpha"), updated.names(id, "Sport"))
    }

    /** A server may be wrong, for good. */
    @Test
    fun aListIsDownloadedWholeOnceAWeek() = test {
        val list = ServedList()
        val id = addM3u()
        importer.import(id)

        clock.instant += 7.days - 1.minutes
        assertEquals(ImportResult.Unchanged, importer.import(id))
        clock.instant += 1.minutes
        assertIs<ImportResult.Imported>(importer.import(id))
        clock.instant -= 1.days
        assertIs<ImportResult.Imported>(importer.import(id), "dated in the future")
        assertEquals(3, list.whole)
    }

    /** They are made after the list is in place: the next import is what makes up for a failure, or for an app killed meanwhile. */
    @Test
    fun aListWhoseChannelsWereNotMatchedIsAskedWhole() = test {
        val list = ServedList(body = "#EXTM3U\n#EXTINF:-1 tvg-id=\"one.fr\",One\nhttp://s.invalid/1\n")
        val id = addM3u()
        val guide = session.guides.add("http://g.invalid/guide.xml")
        session.guides.link(id, guide, GuideOrigin.MANUAL)
        driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('$guide', 'one.fr', 'One')", 0)

        driver.execute(null, "CREATE TRIGGER no_match BEFORE INSERT ON epg_match BEGIN SELECT RAISE(ABORT, 'full'); END", 0)
        assertIs<ImportResult.Imported>(importer.import(id))
        assertEquals(null to null, validators(id))
        assertNull(sources.get(id)!!.last_checked_at, "its guides may lack what the channels now show")

        driver.execute(null, "DROP TRIGGER no_match", 0)
        assertIs<ImportResult.Imported>(importer.import(id))
        assertEquals(1L, count("epg_match"))
        assertEquals(list.etag to list.lastModified, validators(id))
        assertEquals(refreshedAt(id), sources.get(id)!!.last_checked_at)
    }

    /** Their list comes in several answers, and a portal gives the same address for all of them. */
    @Test
    fun onlyAnM3uListIsAskedForIfItChanged() = test {
        val conditions = mutableListOf<String?>()
        serve { request ->
            conditions += request.headers["If-None-Match"]
            val body = if (request.url.queryParameter("action") == "get_live_categories") categories("1" to "First") else streams(1 to "1")
            MockResponse.Builder().addHeader("ETag", "\"v1\"").body(body).build()
        }
        val id = addXtream()

        repeat(2) { assertIs<ImportResult.Imported>(importer.import(id)) }

        assertEquals(null to null, validators(id))
        assertEquals(setOf<String?>(null), conditions.toSet())
    }

    @Test
    fun aListWhoseGuidesDidNotFollowIsAskedWhole() = test {
        val list = ServedList(body = "#EXTM3U url-tvg=\"http://g.invalid/xmltv?u=new\"\n" + M3U_LIST)
        val id = addM3u()
        val guide = session.guides.addAnnounced(id, "http://g.invalid/xmltv?u=old")!!

        driver.execute(null, "CREATE TRIGGER no_follow BEFORE UPDATE OF url_cipher ON epg_source BEGIN SELECT RAISE(ABORT, 'full'); END", 0)
        assertIs<ImportResult.Imported>(importer.import(id))
        assertEquals(null to null, validators(id))

        driver.execute(null, "DROP TRIGGER no_follow", 0)
        assertIs<ImportResult.Imported>(importer.import(id))
        assertEquals("http://g.invalid/xmltv?u=new", session.guides.get(guide)!!.url)
        assertEquals(list.etag to list.lastModified, validators(id))
    }

    /** Which guide an announcement names depends on the others too, not on the list alone. */
    @Test
    fun theGuidesFollowAListThatDidNotChange() = test {
        ServedList(body = "#EXTM3U url-tvg=\"http://g.invalid/xmltv?u=new\"\n" + M3U_LIST)
        val id = addM3u()
        val (kept, other) = listOf("a", "b").map { session.guides.addAnnounced(id, "http://g.invalid/xmltv?u=$it")!! }
        importer.import(id)
        assertEquals("http://g.invalid/xmltv?u=a", session.guides.get(kept)!!.url, "either may be the one")

        session.guides.delete(other)
        assertEquals(ImportResult.Unchanged, importer.import(id))
        assertEquals("http://g.invalid/xmltv?u=new", session.guides.get(kept)!!.url)
    }

    // --- only what differs

    /** Matching and classifying thousands of channels again would change nothing. */
    @Test
    fun aListDownloadedWholeThatIsTheSameLeavesAllAsItIs() = test {
        val list = ServedList(body = "#EXTM3U url-tvg=\"http://g.invalid/guide.xml\"\n#EXTINF:-1 tvg-id=\"one.fr\",One\nhttp://s.invalid/1\n")
        val id = addM3u()
        val guide = session.guides.add("http://g.invalid/guide.xml")
        driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('$guide', 'one.fr', 'One')", 0)
        session.guides.link(id, guide, GuideOrigin.MANUAL)
        importer.import(id)
        ChannelClassifier(database, DeviceSettingStore(database, clock), io).classifyDue()
        listOf("channel", "epg_match", "classification_due", "provider_group", "source_guide").forEach { table ->
            listOf("INSERT", "UPDATE", "DELETE").forEach {
                driver.execute(null, "CREATE TRIGGER no_${it}_$table BEFORE $it ON $table BEGIN SELECT RAISE(ABORT, '$table'); END", 0)
            }
        }

        clock.instant += 24.hours
        list.etag = "\"v2\""
        list.lastModified = null
        assertEquals(ImportResult.Imported(channels = 1, skipped = 0), importer.import(id))

        assertEquals(list.etag to null, validators(id))
        assertEquals(clock.instant.toEpochMilliseconds(), refreshedAt(id))
        assertEquals(refreshedAt(id), sources.get(id)!!.last_checked_at)
        assertEquals(1L, count("epg_match"))
    }

    @Test
    fun aListThatIsTheSameIsMatchedWhenItWasNot() = test {
        ServedList(body = "#EXTM3U\n#EXTINF:-1 tvg-id=\"one.fr\",One\nhttp://s.invalid/1\n", etag = null, lastModified = null)
        val id = addM3u()
        val guide = session.guides.add("http://g.invalid/guide.xml")
        session.guides.link(id, guide, GuideOrigin.MANUAL)
        driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('$guide', 'one.fr', 'One')", 0)
        driver.execute(null, "CREATE TRIGGER no_match BEFORE INSERT ON epg_match BEGIN SELECT RAISE(ABORT, 'full'); END", 0)
        importer.import(id)
        driver.execute(null, "DROP TRIGGER no_match", 0)
        assertEquals(0L, count("epg_match"))

        importer.import(id)

        assertEquals(1L, count("epg_match"))
        assertEquals(refreshedAt(id), sources.get(id)!!.last_checked_at)
    }

    /** The addresses of an M3U list hold the former account: they still decrypt, and would be refused. */
    @Test
    fun aListOfTheFormerSecretsIsToBeImportedAgainUntilItIs() = test {
        serve { text(M3U_LIST) }
        val lists = addM3u()
        val panel = addXtream()
        importer.import(lists)
        assertTrue(session.channels.isReadable(lists))
        assertTrue(session.channels.isReadable(panel), "nothing to read yet")

        registry.update(lists, "Renamed", null, null)
        assertTrue(session.channels.isReadable(lists), "the same account")
        registry.update(lists, "List", null, null, SourceSecrets.M3u("http://list.example.invalid/renewed.m3u"))
        assertFalse(session.channels.isReadable(lists))
        serve { MockResponse(code = 500) }
        assertFailsWith<NetException> { importer.importIfUnreadable(lists) }
        assertFalse(session.channels.isReadable(lists))
        assertFalse(Session(session.vault).channels.isReadable(lists), "after a restart")
        serve { text("#EXTM3U\n") }
        assertIs<ImportResult.Empty>(importer.importIfUnreadable(lists))
        assertFalse(session.channels.isReadable(lists))

        serve { text(M3U_LIST) }
        assertIs<ImportResult.Imported>(importer.importIfUnreadable(lists))
        assertTrue(session.channels.isReadable(lists))
    }

    // --- how it ended

    private fun outcome(id: String) = sources.get(id)!!.let { it.failure to it.shrunk_to }

    /** It is all the user can be told of a refresh that nobody watched. */
    @Test
    fun whyARefreshGaveNothingIsKeptUntilOneEndsWell() = test {
        val list = ServedList(body = m3u(120))
        val id = addM3u()
        importer.import(id)
        assertEquals(null to null, outcome(id))
        val (known, imported) = validators(id) to refreshedAt(id)

        serve { MockResponse(code = 503) }
        assertFailsWith<NetException.HttpStatus> { importer.import(id) }
        assertEquals(RefreshFailure.SERVER to null, outcome(id))
        serve { MockResponse(code = 403) }
        assertFailsWith<NetException.HttpStatus> { importer.import(id) }
        assertEquals(RefreshFailure.REFUSED to null, outcome(id))
        serve { text("#EXTM3U\n") }
        importer.import(id)
        assertEquals(RefreshFailure.EMPTY to null, outcome(id))
        assertEquals(known to imported, validators(id) to refreshedAt(id))

        serve { text(m3u(59)) }
        importer.import(id)
        assertEquals(null to 59L, outcome(id))
        serve { text(m3u(3)) }
        importer.import(id)
        assertEquals(null to 3L, outcome(id))
        // Nothing better came: the list in place is still the former one.
        serve { MockResponse(code = 503) }
        assertFailsWith<NetException.HttpStatus> { importer.import(id) }
        assertEquals(RefreshFailure.SERVER to 3L, outcome(id))
        serve { text(list.body) }
        importer.import(id)
        assertEquals(null to null, outcome(id))
    }

    @Test
    fun aListThatDidNotChangeEndsWellToo() = test {
        val list = ServedList(body = m3u(120))
        val id = addM3u()
        importer.import(id)
        database.sourceQueries.updateOutcome(RefreshFailure.UNREACHABLE, 4L, id)
        assertEquals(ImportResult.Unchanged, importer.import(id))
        assertEquals(null to null, outcome(id))
        assertEquals(120, session.channels.names(id).size, list.etag)
    }

    @Test
    fun anAccountThatEndedIsToldApart() = test {
        val id = addXtream()
        serve { text("""{"user_info":{"auth":0}}""") }
        assertFailsWith<XtreamException> { importer.import(id) }
        assertEquals(RefreshFailure.ACCOUNT_REFUSED to null, outcome(id))
        // It spoke of the former account.
        registry.update(id, "Panel", ADDRESS, null, SourceSecrets.Xtream("other", "secret"))
        assertEquals(null to null, outcome(id))
    }

    /** An import that is stopped did not fail, and what failed of a former address says nothing of the new one. */
    @Test
    fun aRefreshThatWasStoppedOrOvertakenTellsNothing() = test {
        val id = addM3u()
        val asked = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        serve { asked.complete(Unit); release.await(); text("#EXTM3U\n") }
        val stopped = launch { importer.import(id) }
        asked.await()
        stopped.cancelAndJoin()
        release.countDown()
        assertEquals(null to null, outcome(id))

        val again = CompletableDeferred<Unit>()
        val held = CountDownLatch(1)
        serve { again.complete(Unit); held.await(); MockResponse(code = 503) }
        val overtaken = async { runCatching { importer.import(id) } }
        again.await()
        registry.update(id, "List", null, null, SourceSecrets.M3u("http://other.invalid/list.m3u"))
        held.countDown()
        overtaken.await()
        assertEquals(null to null, outcome(id))
    }

    // --- a list cut down

    /** A provider in trouble, or an account that ended, may answer with next to nothing: that does not empty the screen at once. */
    @Test
    fun aListThatLosesMostOfItsChannelsIsBelievedOnlyIfItLasts() = test {
        val list = ServedList(body = m3u(120))
        val id = addM3u()
        importer.import(id)
        val (known, imported) = validators(id) to refreshedAt(id)

        list.body = m3u(59)
        list.etag = "\"cut\""
        clock.instant += 24.hours
        assertEquals(ImportResult.Shrunk(channels = 59), importer.import(id))
        assertEquals(120, session.channels.names(id).size)
        assertEquals(known to imported, validators(id) to refreshedAt(id))
        assertEquals(0L, count("channel_import"))
        clock.instant += 48.hours - 1.minutes
        assertIs<ImportResult.Shrunk>(importer.import(id))

        clock.instant += 1.minutes
        assertEquals(ImportResult.Imported(channels = 59, skipped = 0), importer.import(id))
        assertEquals(59, session.channels.names(id).size)
        assertEquals(120L, count("channel"), "the others are kept")
        assertEquals(clock.instant.toEpochMilliseconds(), refreshedAt(id))
    }

    @Test
    fun aListThatComesBackStartsTheWaitAgain() = test {
        val list = ServedList(body = m3u(120))
        val id = addM3u()
        importer.import(id)
        suspend fun cut() = run {
            list.body = m3u(3)
            list.etag = null
            list.lastModified = null
            importer.import(id)
        }
        assertIs<ImportResult.Shrunk>(cut())

        clock.instant += 24.hours
        list.body = m3u(60)
        assertEquals(ImportResult.Imported(channels = 60, skipped = 0), importer.import(id), "half of them stay")
        list.body = m3u(120)
        importer.import(id)
        clock.instant += 24.hours
        assertIs<ImportResult.Shrunk>(cut(), "another time")

        // The server says the list in place is the one it has.
        list.body = m3u(120)
        list.etag = "\"v1\""
        driver.execute(null, "UPDATE source SET etag = '\"v1\"'", 0)
        assertEquals(ImportResult.Unchanged, importer.import(id))
        clock.instant += 48.hours
        assertIs<ImportResult.Shrunk>(cut(), "yet another")

        clock.instant -= 24.hours
        assertIs<ImportResult.Shrunk>(cut(), "the clock was ahead")
        clock.instant += 48.hours
        assertIs<ImportResult.Imported>(cut())
    }

    @Test
    fun aShortListIsBelievedAtOnceAndSoIsThatOfAnotherAccount() = test {
        val list = ServedList(body = m3u(99), etag = null, lastModified = null)
        val short = addM3u()
        importer.import(short)
        list.body = m3u(1)
        assertIs<ImportResult.Imported>(importer.import(short))

        list.body = m3u(120)
        val id = addM3u()
        importer.import(id)
        list.body = m3u(2)
        assertIs<ImportResult.Shrunk>(importer.import(id))
        registry.update(id, "List", null, null, SourceSecrets.M3u("http://list.example.invalid/other.m3u"))
        assertIs<ImportResult.Imported>(importer.import(id))
        assertEquals(2, session.channels.names(id).size)

        registry.delete(id)
        assertEquals(emptyList(), driver.rows("SELECT key FROM device_setting WHERE key LIKE '%$id%'"))
    }

    private fun m3u(channels: Int) = (1..channels).joinToString("\n", "#EXTM3U\n", "\n") { "#EXTINF:-1 tvg-id=\"c$it\",Channel $it\nhttp://s.invalid/$it" }

    // --- what is asked of the provider

    /** What is asked outside of it would be so beside what plays again. The list is in place after it only. */
    @Test
    fun allIsAskedWithinWhatRunsItAndTheListIsPutInPlaceAfterIt() = test {
        var isOnline = false
        val beside = CopyOnWriteArrayList<String>()
        serve { request ->
            val action = request.url.queryParameter("action") ?: "account"
            if (!isOnline) beside += action
            text(if ("player_api" !in request.url.encodedPath) M3U_LIST else if (action == "get_live_categories") categories("1" to "First") else streams(1 to "1"))
        }
        for (id in listOf(addM3u(), addXtream())) {
            val before = count("channel")
            var inPlace = -1L
            assertIs<ImportResult.Imported>(importer.import(id) { ask ->
                isOnline = true
                ask()
                isOnline = false
                inPlace = count("channel")
            })
            assertEquals(before, inPlace)
            assertTrue(count("channel") > before)
        }
        assertEquals(emptyList(), beside)
    }

    /** Given up with batches written already: another list, longer, of which nothing shows. */
    @Test
    fun anImportGivenUpBetweenTwoBatchesIsNoFailureAndLeavesTheWholeList() = test {
        var list = M3U_LIST
        var streams = streams(1 to "1", 2 to "1")
        serve { request ->
            text(if ("player_api" !in request.url.encodedPath) list else if (request.url.queryParameter("action") == "get_live_categories") categories("1" to "First") else streams)
        }
        val ids = listOf(addM3u(), addXtream())
        ids.forEach { importer.import(it) }
        fun stored() = listOf("channel", "provider_group").map { driver.rows("SELECT * FROM $it ORDER BY 1, 2") } to ids.map { outcome(it) to refreshedAt(it) }
        val before = stored()
        list = m3u(3 * SourceImporter.BATCH)
        streams = streams(*Array(3 * SourceImporter.BATCH) { 100 + it to "2" })

        for (id in ids) {
            var written = -1L
            assertFailsWith<CancellationException> {
                importer.import(id) { ask ->
                    ask()
                    written = count("channel_import")
                    throw CancellationException("given up")
                }
            }
            if (id == ids.last()) assertEquals(3L * SourceImporter.BATCH, written)
            assertEquals(before, stored())
            assertEquals(0L, count("channel_import"))
            assertEquals(emptyMap(), importer.progress.value)
        }
    }

    // --- helpers

    private suspend fun addM3u() = registry.add("List", null, M3U)

    private suspend fun addXtream() = registry.add("Panel", ADDRESS, XTREAM)

    private suspend fun groups(id: String) = session.channels.groups(id).map { it: ReadCategory -> it.key to it.order }

    private suspend fun names(id: String, group: String?) = session.names(id, group)

    private suspend fun Session.names(id: String, group: String?) = read(id, group).map { it.name }

    private suspend fun Session.read(id: String, group: String?): List<ReadChannel> =
        assertIs<CacheRead.Readable<List<ReadChannel>>>(channels.channelsInGroup(id, group)).value

    private fun count(table: String): Long = driver.executeQuery(
        null, "SELECT count(*) FROM $table", { it.next(); QueryResult.Value(it.getLong(0)!!) }, 0,
    ).value

    private fun dispatcher(answer: (RecordedRequest) -> MockResponse) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest) = answer(request)
    }

    private fun serve(answer: (RecordedRequest) -> MockResponse) {
        server.dispatcher = dispatcher(answer)
    }

    private fun serveXtream(categories: String, streams: String) = serveXtream({ categories }, { streams })

    private fun serveXtream(categories: () -> String, streams: () -> String) = serve { request ->
        text(if (request.url.queryParameter("action") == "get_live_categories") categories() else streams())
    }

    private fun text(body: String) = MockResponse.Builder().body(body).build()

    /** [body], held after its first [length] characters until [release]. */
    private fun heldAfter(length: Int, body: String, release: CountDownLatch) = MockResponse.Builder().body(object : MockResponseBody {
        override val contentLength = body.length.toLong()
        override fun writeTo(sink: BufferedSink) {
            sink.writeUtf8(body.take(length)).flush()
            release.await(30, TimeUnit.SECONDS)
            sink.writeUtf8(body.drop(length))
        }
    }).build()

    /** A list whose end never comes. */
    private fun cut(body: String, etag: String) = MockResponse.Builder().addHeader("ETag", etag).body(object : MockResponseBody {
        override val contentLength = body.length + 100L
        override fun writeTo(sink: BufferedSink) {
            sink.writeUtf8(body)
        }
    }).build()

    private fun resource(name: String) = javaClass.classLoader.getResource(name)!!.readText()

    private fun categories(vararg entries: Pair<String, String>) =
        entries.joinToString(",", "[", "]") { (id, name) -> """{"category_id":"$id","category_name":"$name"}""" }

    /** Streams by number: `stream_id` and `num` are the number, so that the list order shows. */
    private fun streams(vararg entries: Pair<Int, String>) =
        entries.joinToString(",", "[", "]") { (number, group) ->
            """{"num":$number,"stream_id":$number,"name":"Channel $number","category_id":"$group"}"""
        }

    private companion object {
        val ADDRESS = SourceAddress("panel.example.invalid", "https", "/panel")
        val M3U = SourceSecrets.M3u("http://list.example.invalid/list.m3u")
        val XTREAM = SourceSecrets.Xtream("fictive-user", "fictive-pass")

        /** What opening the vault on a new device asks of the device key: seal the data key, open it again. */
        const val CALLS_TO_CREATE = 2
        const val GUIDE = "http://g.invalid/xmltv.php?username=fictive-user&password=fictive-pass"

        val SECTIONED_M3U = """
            #EXTM3U
            #EXTINF:-1,•●★-----|BE| BELGIQUE |BE|-----★●•
            http://s.invalid/sep1
            #EXTINF:-1,Alpha
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/2
            #EXTINF:-1,Beta
            http://s.invalid/3
            #EXTINF:-1 group-title="News",===== SPORTS =====
            http://s.invalid/sep2
            #EXTINF:-1,Gamma
            http://s.invalid/4
        """.trimIndent() + "\n"

        val M3U_LIST = """
            #EXTM3U
            #EXTINF:-1 group-title="Sport",Zulu
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/2
            #EXTINF:-1 group-title="Sport",Alpha
            http://s.invalid/3
            #EXTINF:-1,Ungrouped
            http://s.invalid/4
        """.trimIndent() + "\n"
    }
}
