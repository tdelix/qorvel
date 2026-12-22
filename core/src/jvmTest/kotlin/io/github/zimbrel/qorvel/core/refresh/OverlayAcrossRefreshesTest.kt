package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.RenameProposalStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.db.rows
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.RedirectingInterceptor
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.FractionalIndex
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/**
 * What the user made of a list, across the refreshes of its source: whole imports of each type from a local server, then the
 * list the screens read. Real sockets and files: real time. Fictive values only.
 */
class OverlayAcrossRefreshesTest {

    private val server = MockWebServer()
    private val spoolDir: File = Files.createTempDirectory("overlay-across-refreshes-test").toFile()

    // One thread: the in-memory driver has one connection, which transactions of two threads would share.
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val net = NetClient(
        OkHttpClient.Builder().addInterceptor(RedirectingInterceptor(server) { null }).build(), NetConfig(appVersion = "1.0"), Dispatchers.IO,
    )
    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val clock = SettableClock()
    private val settings = DeviceSettingStore(database, clock)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val registry = SourceRegistry(SourceStore(database, clock), vault, io)
    private val channels = ChannelStore(database, vault, io)
    private val matches = EpgMatchStore(database, io)
    private val guides = GuideStore(database, vault, matches, clock, io)
    private val importer = SourceImporter(
        registry, channels, matches,
        AnnouncedGuides(registry, channels, guides, importGuide = { GuideImportResult.Empty }, importDue = {}),
        SourceReaders(net, Path(spoolDir.path), clock, io), clock, io, appVersion = "1.0",
    )
    private val classifier = ChannelClassifier(database, settings, io)
    private val lists = EffectiveListStore(database, vault, io)
    private val editor = OverlayEditor(
        database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(settings, io)), io,
    )
    private val mine = editor.profile(ME)

    /** What the provider delivers, whatever the type of the source: it is told in the words of each. */
    private var delivered = emptyList<Entry>()

    /**
     * [group] is the key of one of [groupNames]. An M3U entry has the identifier [id], unless [hasId] says otherwise, and the channel
     * [number] the list gives it, if any.
     */
    private data class Entry(val id: Int, val name: String, val group: Int, val hasId: Boolean = true, val number: Int? = null)

    private var groupNames = mapOf(1 to "Sport", 2 to "News")

    @BeforeTest
    fun start() {
        database.profileQueries.insertIfEmpty(ME, "Me", 1L, 1L)
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(answerTo(request)).build()
        }
    }

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
        driver.close()
        spoolDir.deleteRecursively()
    }

    private fun answerTo(request: RecordedRequest): String = when (request.url.queryParameter("action")) {
        null -> delivered.joinToString("\n", "#EXTM3U\n", "\n") {
            val id = if (it.hasId) " tvg-id=\"${it.id}\"" else ""
            val number = it.number?.let { number -> " tvg-chno=\"$number\"" }.orEmpty()
            "#EXTINF:-1$id$number group-title=\"${groupNames[it.group]}\",${it.name}\nhttp://stream.example.invalid/fictive-pass/${it.id}"
        }
        "get_live_categories" -> groupNames.entries.joinToString(",", "[", "]") { """{"category_id":"${it.key}","category_name":"${it.value}"}""" }
        "get_live_streams" -> delivered.withIndex().joinToString(",", "[", "]") { (rank, it) ->
            """{"num":${rank + 1},"stream_id":${it.id},"name":"${it.name}","category_id":"${it.group}"}"""
        }
        "handshake" -> """{"js":{"token":"FICTIVE"}}"""
        "get_profile" -> """{"js":{"id":"7","status":0}}"""
        "get_genres" -> groupNames.entries.joinToString(",", """{"js":[""", "]}") { """{"id":"${it.key}","title":"${it.value}"}""" }
        "get_ordered_list" -> delivered.joinToString(",", """{"js":{"total_items":"${delivered.size}","max_page_items":${delivered.size},"data":[""", "]}}") {
            // The link is not the identifier of the channel, on a real portal either.
            """{"id":"${it.id}","name":"${it.name}","cmd":"ffmpeg http://localhost/ch/${it.id + 9000}_","tv_genre_id":"${it.group}"}"""
        }
        else -> "{}"
    }

    /** [body] on a source of each type, alone in the database. */
    private fun onEachType(body: suspend (Organised) -> Unit) = test {
        SourceType.entries.forEach { type ->
            delivered = USUAL
            groupNames = mapOf(1 to "Sport", 2 to "News")
            val source = Organised(type, add(type))
            refresh(source.id)
            source.organise()
            body(source)
            registry.delete(source.id)
        }
    }

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60.seconds) { body() } }

    private suspend fun add(type: SourceType): String = when (type) {
        SourceType.M3U -> registry.add("List", null, SourceSecrets.M3u("http://list.example.invalid/list.m3u"))
        SourceType.XTREAM -> registry.add("Panel", SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        SourceType.STALKER -> registry.add(
            "Portal", SourceAddress("portal.example.invalid", basePath = "/server/load.php"), SourceSecrets.Stalker("00:1A:79:00:00:01", "FICTIVESERIAL"),
        )
    }

    /** A refresh as the app does one: the list in place, its channels classified, the list of the profile made again. */
    private suspend fun refresh(source: String, after: Int = 1): ImportResult {
        clock.instant += after.days
        return importer.import(source).also { make() }
    }

    private suspend fun make() {
        classifier.classifyDue()
        assertTrue(lists.compute(ME))
    }

    /** A source of [type] whose list the user organised. */
    private inner class Organised(val type: SourceType, val id: String) {
        val sport = group(1)
        private lateinit var evening: PersonalGroup

        fun channel(number: Int) = Channel(id, if (type == SourceType.M3U) "t:$number" else "$number")

        fun group(number: Int) = ProviderGroup(id, if (type == SourceType.M3U) groupNames.getValue(number) else "$number")

        private fun told(number: Int) = Delivered(channel(number), USUAL.single { it.id == number }.name)

        suspend fun organise() {
            editor.household.correctChannel(told(1), GroupCorrection.Name("Mine"), GroupCorrection.InCountry("BE")).later()
            mine.addFavourite(told(2)).later()
            mine.addFavourite(told(1)).later()
            mine.addFavourite(told(4)).later()
            mine.place(OrderContainer.Favourites, channel(4), before(OrderContainer.Favourites, channel(2))).later()
            mine.createGroup("Evening", "V", listOf(told(3))).also { it.result.later(); evening = it.group }
            mine.addMembers(evening, listOf(told(1))).later()
            mine.hide(told(5)).later()
            mine.place(sport, channel(6), before(sport, channel(1))).later()
            mine.place(Country("FR"), channel(6), before(Country("FR"), channel(2))).later()
            make()
            assertEquals(ORGANISED, organisation(), "$type")
        }

        private suspend fun before(container: OrderContainer, item: ListItem) = FractionalIndex.between(null, assertNotNull(lists.positionOf(ME, container, item)))

        /** The numbers shown, by channel; the hidden one is not shown. */
        suspend fun shownNumbers(): Map<Int, Int> =
            read(ListGrouping.PROVIDER).channels.entries.associate { (channel, shown) -> number(channel) to shown.number }.filterKeys { it != 5 }

        /** The channels of the provider's group [key], in the order shown. */
        suspend fun inGroup(key: Int): String = numbers(read(ListGrouping.PROVIDER).groups.single { it.container == group(key) }.channels)

        suspend fun names(): Map<Int, String> = read(ListGrouping.PROVIDER).channels.entries.associate { (channel, shown) -> number(channel) to shown.name }

        suspend fun sportName(): String? = read(ListGrouping.PROVIDER).groups.single { it.container == sport }.name

        /** What the user made, as it shows: the groups by name with the numbers of their channels. */
        suspend fun organisation(): List<String> {
            val ofProvider = read(ListGrouping.PROVIDER)
            val ofCountries = read(ListGrouping.COUNTRY)
            fun group(container: OrderContainer) = numbers(ofProvider.groups.firstOrNull { it.container == container }?.channels.orEmpty())
            return listOf(
                "favourites ${group(OrderContainer.Favourites)}",
                "evening ${group(evening)}",
                "sport ${group(sport)}",
                "hidden ${numbers(lists.hidden(ME).filterIsInstance<Channel>())}",
                "BE ${numbers(ofCountries.groups.firstOrNull { it.container == Country("BE") }?.channels.orEmpty())}",
                "FR ${numbers(ofCountries.groups.firstOrNull { it.container == Country("FR") }?.channels.orEmpty())}",
                "1 is ${names()[1]}",
            )
        }

        private suspend fun read(grouping: ListGrouping) = assertNotNull(lists.read(ME, grouping)).also { assertTrue(it.isCurrent) }

        private fun number(channel: Channel) = channel.key.removePrefix("t:").toInt()

        private fun numbers(channels: List<Channel>) = channels.joinToString("") { number(it).toString() }
    }

    private fun HlcResult.later() = issued().also { clock.instant += 1.seconds }

    private fun overlay() = listOf("overlay_field", "overlay_set").map { driver.rows("SELECT * FROM $it") }

    private fun channelRows() = driver.rows("SELECT key FROM channel").size

    /**
     * The lists show names without their prefix, but the import compares those delivered: the same list again changes nothing, and
     * nothing is offered as renamed, though `FR| Alpha` and `BE| Alpha` show alike.
     */
    @Test
    fun theNamesShownChangeNothingOfWhatAnImportCompares() = test {
        delivered = USUAL + Entry(7, "BE| Alpha", 2)
        val id = add(SourceType.XTREAM)
        refresh(id)
        // Organised, as only those are looked for among what was renamed.
        mine.addFavourite(Delivered(Channel(id, "1"), "FR| Alpha")).later()
        mine.addFavourite(Delivered(Channel(id, "7"), "BE| Alpha")).later()
        val stored = driver.rows("SELECT key, name, fingerprint FROM channel ORDER BY key")
        assertEquals(listOf("Alpha", "Alpha"), driver.rows("SELECT shown_name FROM channel WHERE key IN ('1', '7') ORDER BY key").map { it.single() })
        val written = overlay()

        refresh(id)
        RenameProposalStore(database, vault, io).computeDue()
        assertEquals(stored, driver.rows("SELECT key, name, fingerprint FROM channel ORDER BY key"))
        assertEquals(emptyList(), driver.rows("SELECT gone FROM rename_proposal"))
        assertEquals(written, overlay())
    }

    @Test
    fun channelsTheProviderRenamesAndMovesKeepTheirOrganisation() = onEachType { source ->
        val written = overlay()

        delivered = USUAL.map { it.copy(name = "${it.name} HD") }.asReversed()
        assertIs<ImportResult.Imported>(refresh(source.id))
        // Only what nobody placed follows the new order of the provider.
        assertEquals(ORGANISED.map { mapOf("sport 612" to "sport 621", "FR 6234" to "FR 6432")[it] ?: it }, source.organisation(), "${source.type}, renamed")
        assertEquals("Bravo", source.names()[2], "what was not corrected is shown as delivered, without its prefix nor its quality")

        delivered = USUAL
        refresh(source.id)
        assertEquals(ORGANISED, source.organisation(), "${source.type}, in their former order")

        delivered = USUAL.map { it.copy(group = 3 - it.group) }
        assertIs<ImportResult.Imported>(refresh(source.id))
        assertEquals(ORGANISED.map { if (it.startsWith("sport")) "sport 34" else it }, source.organisation(), "${source.type}, in other groups")

        delivered = USUAL
        refresh(source.id)
        assertEquals(ORGANISED, source.organisation(), "${source.type}, back in their groups")
        assertEquals(written, overlay())
    }

    /** A panel and a portal number their groups; the name of an M3U group is all there is to know it by. */
    @Test
    fun aGroupRenamedByAPanelOrAPortalKeepsItsOrganisation() = onEachType { source ->
        if (source.type == SourceType.M3U) return@onEachType
        val written = overlay()
        assertEquals("Sport", source.sportName())
        groupNames = mapOf(1 to "Sport HD", 2 to "News HD")

        assertIs<ImportResult.Imported>(refresh(source.id))

        assertEquals("Sport HD", source.sportName(), "${source.type}")
        assertEquals(ORGANISED, source.organisation(), "${source.type}")
        assertEquals(written, overlay())
    }

    @Test
    fun channelsThatLeaveAndComeBackFindTheirOrganisationAgain() = onEachType { source ->
        val written = overlay()

        delivered = USUAL.filter { it.id == 2 }
        assertEquals(ImportResult.Imported(channels = 1, skipped = 0), refresh(source.id))
        assertEquals(
            listOf("favourites 2", "evening ", "sport 2", "hidden 5", "BE ", "FR 2", "1 is null"), source.organisation(), "${source.type}, without them",
        )

        // Renamed meanwhile.
        delivered = USUAL.map { it.copy(name = "${it.name} HD") }
        refresh(source.id)
        assertEquals(ORGANISED, source.organisation(), "${source.type}, back")
        assertEquals(written, overlay())
    }

    @Test
    fun channelsForgottenAfterTheirTimeFindTheirOrganisationAgain() = onEachType { source ->
        val written = overlay()
        delivered = USUAL.filter { it.id == 2 }
        refresh(source.id)
        assertEquals(6, channelRows(), "${source.type}, kept for a time")

        refresh(source.id, after = 91)
        assertEquals(1, channelRows(), "${source.type}, forgotten")
        assertEquals(written, overlay(), "${source.type}")

        delivered = USUAL
        refresh(source.id)
        assertEquals(ORGANISED, source.organisation(), "${source.type}, back")
        assertEquals(written, overlay())
    }

    /** A list that loses most of its channels is not believed at once; once it is, they are gone as any other. */
    @Test
    fun aListCutDownTakesNothingFromTheOrganisation() = onEachType { source ->
        val many = (100..200).map { Entry(it, "BE| Filler $it", 2) }
        delivered = USUAL + many
        refresh(source.id)
        val organised = source.organisation()
        assertEquals(ORGANISED.filterNot { it.startsWith("BE") }, organised.filterNot { it.startsWith("BE") })
        val written = overlay()

        delivered = many.take(10)
        assertEquals(ImportResult.Shrunk(channels = 10), refresh(source.id))
        assertEquals(organised, source.organisation(), "${source.type}, not believed yet")
        assertIs<ImportResult.Imported>(refresh(source.id, after = 2))
        assertEquals("favourites ", source.organisation().first())

        delivered = USUAL + many
        refresh(source.id)
        assertEquals(organised, source.organisation(), "${source.type}, back")
        assertEquals(written, overlay())
    }

    /** A list that starts to number its channels, then numbers them otherwise, changes nothing of what the user made of it. */
    @Test
    fun m3uChannelNumbersThatComeAndChangeKeepTheOrganisationAndTheOrder() = test {
        delivered = USUAL
        groupNames = mapOf(1 to "Sport", 2 to "News")
        val source = Organised(SourceType.M3U, add(SourceType.M3U))
        refresh(source.id)
        source.organise()
        val written = overlay()
        assertEquals(mapOf(1 to 1, 2 to 2, 3 to 3, 4 to 4, 6 to 6), source.shownNumbers(), "their ranks")
        val ofProvider = source.inGroup(2)

        // Some numbered, others not: those keep their rank.
        delivered = USUAL.map { if (it.id == 3) it else it.copy(number = 100 + it.id) }
        assertIs<ImportResult.Imported>(refresh(source.id))
        assertEquals(mapOf(1 to 101, 2 to 102, 3 to 3, 4 to 104, 6 to 106), source.shownNumbers())
        assertEquals(ORGANISED, source.organisation())
        assertEquals(written, overlay())

        // Numbered against the order of the list, which stays that of the provider.
        delivered = USUAL.map { it.copy(number = 10 - it.id) }
        assertIs<ImportResult.Imported>(refresh(source.id))
        assertEquals(mapOf(1 to 9, 2 to 8, 3 to 7, 4 to 6, 6 to 4), source.shownNumbers())
        assertEquals(ORGANISED, source.organisation())
        assertEquals(ofProvider, source.inGroup(2))
        assertEquals(written, overlay())
    }

    @Test
    fun whetherTheNumbersAreShownOutlivesARefresh() = test {
        delivered = listOf(Entry(7, "FR| Alpha", 1), Entry(8, "FR| Bravo", 1))
        val id = add(SourceType.M3U)
        refresh(id)
        mine.setNumbersShown(false).later()
        delivered = delivered.asReversed()
        assertIs<ImportResult.Imported>(refresh(id))
        make()
        assertEquals(false, assertNotNull(lists.read(ME, ListGrouping.PROVIDER)).showsNumbers)
    }

    /** Without an identifier, or with one that several share, a channel is known by its name and its group: in any order. */
    @Test
    fun m3uChannelsWithoutAnIdentifierOfTheirOwnKeepTheirOrganisationInAnyOrder() = test {
        delivered = listOf(Entry(7, "FR| Alpha", 1), Entry(7, "FR| Alpha HD", 1), Entry(8, "FR| Bravo", 1, hasId = false), Entry(9, "FR| Charlie", 1, hasId = false))
        val id = add(SourceType.M3U)
        refresh(id)
        // Each its own line, though the two first are qualities of one channel: what they are given is to follow each.
        mine.setVariantsGrouped(false).later()
        // By the names delivered, which tell the four apart.
        mine.setNamesSimplified(false).later()
        make()
        suspend fun shown() = assertNotNull(lists.read(ME, ListGrouping.PROVIDER))
        suspend fun named(name: String) = shown().channels.entries.single { it.value.name == name }.key
        mine.addFavourite(Delivered(named("FR| Alpha HD"), "FR| Alpha HD")).later()
        mine.addFavourite(Delivered(named("FR| Bravo"), "FR| Bravo")).later()
        editor.household.correctChannel(Delivered(named("FR| Alpha"), "FR| Alpha"), GroupCorrection.Name("Mine")).later()
        mine.hide(Delivered(named("FR| Charlie"), "FR| Charlie")).later()
        suspend fun told() = shown().let { list ->
            list.groups.single { it.container == OrderContainer.Favourites }.channels.map { list.channels.getValue(it).name } to
                list.channels.values.map { it.name }.toSet()
        }
        make()
        val organised = listOf("FR| Alpha HD", "FR| Bravo") to setOf("Mine", "FR| Alpha HD", "FR| Bravo")
        assertEquals(organised, told())
        val written = overlay()

        delivered = delivered.asReversed()
        assertIs<ImportResult.Imported>(refresh(id))
        assertEquals(organised, told())
        assertEquals(written, overlay())
    }

    private companion object {
        const val ME = "me"

        val USUAL = listOf(
            Entry(1, "FR| Alpha", 1), Entry(2, "FR| Bravo", 1), Entry(3, "FR| Charlie", 2),
            Entry(4, "FR| Delta", 2), Entry(5, "FR| Echo", 1), Entry(6, "FR| Foxtrot", 1),
        )

        /** What [Organised.organise] makes of [USUAL]. */
        val ORGANISED = listOf("favourites 421", "evening 31", "sport 612", "hidden 5", "BE 1", "FR 6234", "1 is Mine")
    }
}
