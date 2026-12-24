package io.github.zimbrel.qorvel.core.export

import io.github.zimbrel.qorvel.core.classify.CountryOrigin
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.db.updateClassification
import io.github.zimbrel.qorvel.core.db.updateNameFacts
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem

/** The file of the channel list, made from a real database. Fictive values only. */
class ChannelListExportTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val sources = SourceStore(database, clock)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val channels = ChannelStore(database, vault, io)
    private val editor = OverlayEditor(
        database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io)), io,
    )
    private val lists = EffectiveListStore(database, vault, io)
    private val mine = editor.profile(ME)

    init {
        listOf(ME, OTHER).forEach { driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$it', '$it', 1, 1)", 0) }
    }

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private suspend fun export(profile: String = ME, pageSize: Int = 1_000, showsAdults: Boolean = true): Pair<Int, List<String>> {
        val pass = PinPass(profile).takeIf { showsAdults }
        val out = StringBuilder()
        val count = ChannelListExport(database, io, pageSize).write(profile, pass, out)
        return count to out.lines().dropLast(1)
    }

    /** A panel whose address, account and logos hold what must never be written. */
    private suspend fun addPanel(): String {
        clock.instant += 1.seconds
        val id = sources.add(SourceType.XTREAM, "Salon", SourceAddress("$HOST:8080", "http", "/$PATH"))
        vault.put("$id/username", USER)
        vault.put("$id/password", PASSWORD)
        channels.replaceCache(
            id,
            listOf(ReadCategory("10", "Sport", 0), ReadCategory("20", "Night", 1)),
            listOf(
                ReadChannel("2", "Sport 1", number = 2, groupKey = "10", logoUrl = "http://$HOST/$USER/$PASSWORD/2.png", tvgId = "sport1.fr", stream = StreamRef.ProviderId("2")),
                ReadChannel("1", "News, live", number = 1, groupKey = "10", logoUrl = "http://$HOST/1.png", stream = StreamRef.ProviderId("1")),
                ReadChannel("3", "Late", number = 3, groupKey = "20", stream = StreamRef.ProviderId("3")),
                ReadChannel("4", "Loose", stream = StreamRef.ProviderId("4")),
            ),
            refreshedAt = clock.now(),
        )
        database.transaction {
            database.channelQueries.updateClassification("FR", CountryOrigin.TVG_COUNTRY, "sport", ThemeOrigin.GROUP_OR_NAME, 0L, id, "2")
            database.channelQueries.updateClassification("BE", CountryOrigin.GROUP_OR_NAME, "news", ThemeOrigin.GUIDE_CATEGORY, 0L, id, "1")
        }
        driver.execute(null, "UPDATE provider_group SET adult_found = 1 WHERE source_id = '$id' AND key = '20'", 0)
        return id
    }

    /** A list whose channels are addresses with the account in them. */
    private suspend fun addList(): String {
        clock.instant += 1.seconds
        val id = sources.add(SourceType.M3U, "Chalet", null)
        // As an import of a list makes them: its groups are named by their key.
        channels.replaceCache(
            id,
            listOf(ReadCategory("Local", "Local", 0)),
            listOf(
                ReadChannel("a", "=Une", groupKey = "Local", stream = StreamRef.Address("http://$HOST/live/$USER/$PASSWORD/a.ts")),
                ReadChannel("b", "Gone", groupKey = "Local", stream = StreamRef.Address("http://$HOST/live/$USER/$PASSWORD/b.ts")),
            ),
            refreshedAt = clock.now(),
        )
        driver.execute(null, "UPDATE channel SET removed_at = 5 WHERE source_id = '$id' AND key = 'b'", 0)
        return id
    }

    @Test
    fun eachChannelOfEachSourceIsALineInTheOrderOfTheList() = test {
        addPanel()
        addList()

        val (count, lines) = export()

        assertEquals(5, count)
        assertEquals(
            listOf(
                "source,channel,group,number,tvg_id,country,country_origin,theme,theme_origin,adult,hidden,guide,programmes,programmes_with_category,guide_category,radio,shown_name",
                "Salon,Sport 1,Sport,2,sport1.fr,FR,TVG_COUNTRY,sport,GROUP_OR_NAME,no,,,,,,,Sport 1",
                "Salon,\"News, live\",Sport,1,,BE,GROUP_OR_NAME,news,GUIDE_CATEGORY,no,,,,,,,\"News, live\"",
                "Salon,Late,Night,3,,,,,,yes,,,,,,,Late",
                "Salon,Loose,,,,,,,,no,,,,,,,Loose",
                "Chalet,'=Une,Local,,,,,,,no,,,,,,,'=Une",
            ),
            lines,
        )
    }

    /** The name the lists show comes last; the channel stays named as delivered, what the export is compared by. */
    @Test
    fun theNameShownComesLastBesideTheDeliveredOne() = test {
        val panel = addPanel()
        database.channelQueries.updateNameFacts(null, 6L, "HD", "Sport", panel, "2")

        val line = export().second.single { it.startsWith("Salon,Sport 1,") }

        assertEquals(listOf("Sport 1", "Sport"), line.columns().let { listOf(it[1], it.last()) })
    }

    /** As on the screens: without the PIN of a profile that may see them, they are not there. */
    @Test
    fun theAdultChannelsAreLeftOutForWhoeverMayNotSeeThem() = test {
        addPanel()

        val (count, lines) = export(showsAdults = false)

        assertEquals(3, count)
        assertEquals(listOf("Sport 1", "\"News", "Loose"), lines.drop(1).map { it.split(',')[1] })
    }

    @Test
    fun aChildNeverWritesTheAdultChannelsEvenWithItsOwnPin() = test {
        driver.execute(null, "INSERT INTO profile (id, name, is_child, created_at, updated_at) VALUES ('$KID', '$KID', 1, 1, 1)", 0)
        addPanel()

        val (count, lines) = export(KID)

        assertEquals(3, count)
        assertFalse(lines.any { it.contains("Late") })
    }

    /** The file says what the provider gives and what was found in it, not what the household made of it. */
    @Test
    fun theCorrectionsOfTheHouseholdAreNotWritten() = test {
        val panel = addPanel()
        editor.household.correctChannel(
            Delivered(ChannelItem(panel, "2"), "Sport 1"),
            GroupCorrection.Name("Mine"),
            GroupCorrection.InCountry("BE"),
            GroupCorrection.WithTheme("news"),
        )

        assertEquals("Salon,Sport 1,Sport,2,sport1.fr,FR,TVG_COUNTRY,sport,GROUP_OR_NAME,no,,,,,,,Sport 1", export().second[1])
    }

    @Test
    fun aChannelHiddenByItsCountryIsSaidHidden() = test {
        addPanel()
        mine.hide(Country("FR"))
        assertTrue(lists.compute(ME))

        assertEquals(listOf("yes", "no", "no", "no"), export().second.drop(1).map { it.hidden() })
    }

    /** Another quality of a channel is in the line of that channel: it shows, though not on a line of its own. */
    @Test
    fun aQualityInTheLineOfAnotherIsNotSaidHidden() = test {
        val panel = addPanel()
        database.transaction {
            database.channelQueries.updateNameFacts("FR sport", 2L, "HD", null, panel, "2")
            database.channelQueries.updateNameFacts("FR sport", 4L, "SD", null, panel, "3")
        }
        assertTrue(lists.compute(ME))
        assertEquals(listOf("3"), lists.variantsOf(ME, ChannelItem(panel, "2")).drop(1).map { it.key })

        assertEquals(listOf("no", "no", "no", "no"), export().second.drop(1).map { it.hidden() })
    }

    @Test
    fun neitherAnAddressNorAnAccountNorALogoIsWritten() = test {
        addPanel()
        addList()

        val text = export().second.joinToString("\n")

        listOf(HOST, "8080", PATH, USER, PASSWORD, ".png", ".ts", "http").forEach { assertFalse(text.contains(it), it) }
    }

    @Test
    fun whatTheListInPlaceOfTheProfileHidesIsSaid() = test {
        val panel = addPanel()
        addList()
        assertEquals(listOf(""), export().second.drop(1).map { it.hidden() }.distinct(), "no list in place yet")

        mine.hide(Delivered(ChannelItem(panel, "2"), "Sport 1")).also { clock.instant += 1.seconds }
        mine.hide(Delivered(ProviderGroup(panel, "20"), "Night")).also { clock.instant += 1.seconds }
        mine.hide(Theme("news")).also { clock.instant += 1.seconds }
        // Shown by the favourites alone, its theme being hidden.
        mine.addFavourite(Delivered(ChannelItem(panel, "1"), "News, live")).also { clock.instant += 1.seconds }
        listOf(ME, OTHER).forEach { assertTrue(lists.compute(it)) }

        assertEquals(listOf("yes", "yes", "yes", "no", "no"), export().second.drop(1).map { it.hidden() })
        assertEquals(listOf("no", "no", "no", "no", "no"), export(OTHER).second.drop(1).map { it.hidden() }, "another profile hides nothing")

        // Came since the list was made: whether it shows is not known yet, nor whether those it does not hold are hidden.
        clock.instant += 1.seconds
        val later = sources.add(SourceType.XTREAM, "Later", SourceAddress("example.invalid"))
        channels.replaceCache(later, channels = listOf(ReadChannel("n", "New", stream = StreamRef.ProviderId("n"))), refreshedAt = clock.now())
        database.effectiveListQueries.outdate("later", ME)
        assertEquals(listOf("", "yes", "", "no", "no", ""), export().second.drop(1).map { it.hidden() })
    }

    @Test
    fun theChannelsComeOutWholeAPageAtATime() = test {
        clock.instant += 1.seconds
        val id = sources.add(SourceType.XTREAM, "Many", SourceAddress("example.invalid"))
        val many = 50_000
        channels.replaceCache(id, channels = List(many) { ReadChannel("k$it", "Channel $it", stream = StreamRef.ProviderId("$it")) }, refreshedAt = clock.now())

        val (count, lines) = export(pageSize = 1_000)

        assertEquals(many, count)
        assertEquals(List(many) { "Channel $it" }, lines.drop(1).map { it.split(',')[1] })
    }

    @Test
    fun aPageEndingWithinAGroupOfEqualPlacesLosesNoChannelNorRepeatsOne() = test {
        clock.instant += 1.seconds
        val id = sources.add(SourceType.XTREAM, "Few", SourceAddress("example.invalid"))
        channels.replaceCache(id, channels = List(10) { ReadChannel("k$it", "Channel $it", stream = StreamRef.ProviderId("$it")) }, refreshedAt = clock.now())
        // Places a provider may give twice: the key parts them.
        driver.execute(null, "UPDATE channel SET sort_order = sort_order / 4 WHERE source_id = '$id'", 0)

        val (count, lines) = export(pageSize = 3)

        assertEquals(10, count)
        assertEquals(List(10) { "Channel $it" }, lines.drop(1).map { it.split(',')[1] })
    }

    /** The column that says whether the list of the profile hides the channel. */
    private fun String.hidden(): String = columns()[10]

    /** The values of a line, those between quotes unquoted. */
    private fun String.columns(): List<String> = Regex("\"((?:[^\"]|\"\")*)\"|([^,]*)").findAll(this)
        .filter { it.range.first == 0 || this[it.range.first - 1] == ',' }
        .map { it.groups[1]?.value?.replace("\"\"", "\"") ?: it.value }.toList()

    @Test
    fun theGuideOfEachChannelAndWhatMadeItARadioAreTold() = test {
        val id = sources.add(SourceType.XTREAM, "Salon", SourceAddress("$HOST:8080", "http", "/$PATH"))
        channels.replaceCache(
            id,
            emptyList(),
            listOf(
                ReadChannel("1", "Alpha", tvgId = "alpha.fr", stream = StreamRef.ProviderId("1")),
                ReadChannel("2", "Beta", tvgId = "beta.fr", stream = StreamRef.ProviderId("2")),
                ReadChannel("3", "Gamma", isRadio = true, stream = StreamRef.ProviderId("3")),
                ReadChannel("4", "Radio Delta", stream = StreamRef.ProviderId("4")),
                ReadChannel("5", "Epsilon", stream = StreamRef.ProviderId("5")),
            ),
            refreshedAt = clock.now(),
        )
        val matches = EpgMatchStore(database, io)
        val guides = GuideStore(database, vault, matches, clock, io)
        val guide = guides.add("http://example.invalid/guide.xml")
        listOf("alpha.fr" to listOf("Série\nDrama", "Série", "Sport", null, null), "beta.fr" to emptyList()).forEach { (xmltvId, programmes) ->
            database.epgChannelQueries.insert(guide, xmltvId, xmltvId.substringBefore('.'))
            val channel = database.epgChannelQueries.selectIds(guide).executeAsList().single { it.xmltv_id == xmltvId }.id
            val first = (database.programmeQueries.selectLastId().executeAsOne().max ?: 0L) + 1
            programmes.forEachIndexed { index, categories -> database.programmeQueries.insert(first + index, channel, index.toLong(), null, categories, null) }
        }
        assertTrue(guides.link(id, guide, GuideOrigin.MANUAL))
        database.transaction {
            listOf("3", "4", "5").forEach { database.channelQueries.updateClassification(null, null, "radio", ThemeOrigin.RADIO, 0L, id, it) }
        }

        val rows = export().second.drop(1).map { it.columns().drop(11).take(5) }

        assertEquals(
            listOf(
                listOf("yes", "5", "3", "Série", ""),
                listOf("yes", "0", "0", "", ""),
                listOf("", "", "", "", "yes: provider"),
                listOf("", "", "", "", "yes: name"),
                listOf("", "", "", "", "yes: section"),
            ),
            rows,
        )
    }

    private companion object {
        const val ME = "me"
        const val OTHER = "other"
        const val KID = "kid"
        const val HOST = "panel.example.invalid"
        const val PATH = "hidden-prefix"
        const val USER = "fictive-user"
        const val PASSWORD = "fictive-pass"
    }
}
