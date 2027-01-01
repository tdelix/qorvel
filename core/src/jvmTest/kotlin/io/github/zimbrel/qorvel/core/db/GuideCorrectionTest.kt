package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.GuideMatch
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod.MANUAL
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod.TVG_ID
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayStore
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/** The guide the user chose for a channel comes before the one found for it, wherever a guide shows. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class GuideCorrectionTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val sources = SourceStore(database, clock)
    private val matches = EpgMatchStore(database, io)
    private val guides = GuideStore(database, vault, matches, clock, io)
    private val channels = ChannelStore(database, vault, io)
    private val hlc = HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io))
    private val household = OverlayEditor(database, vault, hlc, io).household
    private val guide = ChannelGuide(database, clock, io)
    private val windows = GuideWindows(database, clock, io)

    private lateinit var source: String
    private lateinit var first: String
    private lateinit var second: String

    @AfterTest
    fun closeDriver() = driver.close()

    /** Channel `1` found in the first guide, channel `2` in none; each guide has one programme on at the time of the test. */
    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        importList()
        first = addGuide("one.fr", "other.fr")
        second = addGuide("uno.it")
        guides.link(source, first, GuideOrigin.MANUAL)
        guides.link(source, second, GuideOrigin.MANUAL)
        listOf(first, second).forEach { refreshed(it) }
        body()
    }

    private suspend fun importList(catchup: Catchup? = null) {
        channels.replaceCache(
            source,
            channels = listOf(
                ReadChannel(key = "1", name = "One", tvgId = "one.fr", stream = StreamRef.ProviderId("1")),
                ReadChannel(key = "2", name = "Nobody", tvgId = null, stream = StreamRef.ProviderId("2"), catchup = catchup),
            ),
        )
        matches.rematch(source)
    }

    private suspend fun addGuide(vararg xmltvIds: String): String {
        val id = guides.add("http://example.invalid/guide.xml")
        xmltvIds.forEach { xmltvId ->
            driver.execute(null, "INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('$id', '$xmltvId', '$xmltvId')", 0)
            driver.execute(
                null,
                "INSERT INTO programme (epg_channel_id, start, stop) SELECT max(id), ${(FIXED_INSTANT - 1.hours).toEpochMilliseconds()}, " +
                    "${(FIXED_INSTANT + 1.hours).toEpochMilliseconds()} FROM epg_channel",
                0,
            )
            driver.execute(null, "INSERT INTO programme_text (programme_id, lang, title) SELECT max(id), '', 'On $xmltvId' FROM programme", 0)
        }
        return id
    }

    /** As an import of the guide that just ended. */
    private fun refreshed(guideId: String) = database.epgSourceQueries.updateRefreshed(clock.now().toEpochMilliseconds(), guideId)

    private fun isDue(guideId: String) = database.epgSourceQueries.selectById(guideId).executeAsOne().last_refreshed_at == null

    private fun item(key: String) = Channel(source, key)

    private suspend fun choose(key: String, guideId: String?, xmltvId: String = "") {
        val chosen = guideId?.let { GuideChannel(it, xmltvId) }
        assertIs<HlcResult.Issued>(household.correctChannel(Delivered(item(key), "Name $key"), ChannelCorrection.Guide(chosen)))
    }

    private suspend fun kept(key: String) = matches.matches(source)[key]?.let { Triple(it.guideId, it.xmltvId, it.method) }

    private suspend fun toMatch() = matches.toMatch(source).map { it.key }

    private suspend fun onAir(key: String) = guide.onAir(source, key, "fr").first().current?.title

    @Test
    fun theGuideChosenComesBeforeTheOneFoundAndLeavesNothingToMatch() = test {
        assertEquals(listOf("2"), toMatch())

        choose("1", second, "uno.it")
        choose("2", first, "other.fr")

        assertEquals(GuideMatch(second, "uno.it", MANUAL, 100), matches.matches(source)["1"])
        assertEquals(Triple(first, "other.fr", MANUAL), kept("2"))
        assertEquals(emptyList(), toMatch())
    }

    @Test
    fun allThatShowsAGuideFollowsTheChoiceAtOnce() = test {
        val banner = mutableListOf<String?>()
        val grid = mutableListOf<List<String?>>()
        val window = GuideWindow(listOf(item("1"), item("2")), FIXED_INSTANT, FIXED_INSTANT + 3.hours)
        backgroundScope.launch { guide.onAir(source, "2", "fr").collect { banner += it.current?.title } }
        backgroundScope.launch { windows.follow(flowOf(window), "fr").collect { rows -> grid += rows.rows.map { it.singleOrNull()?.title } } }
        runCurrent()
        assertEquals(listOf<String?>(null), banner)

        choose("2", second, "uno.it")
        runCurrent()

        assertEquals(listOf(null, "On uno.it"), banner)
        assertEquals(listOf("On one.fr", "On uno.it"), grid.last())
        assertEquals(listOf("On uno.it"), guide.around(source, "2", "fr").first().map { it.title })
    }

    @Test
    fun aChoiceTakenBackGivesTheOneFoundAgain() = test {
        choose("1", second, "uno.it")
        choose("2", second, "uno.it")

        choose("1", null)
        choose("2", null)

        assertEquals(Triple(first, "one.fr", TVG_ID), kept("1"))
        assertEquals("On one.fr", onAir("1"))
        assertNull(kept("2"))
        assertEquals(listOf("2"), toMatch())
    }

    @Test
    fun aChoiceOutlivesTheImportsAndTheMatchesMadeAgain() = test {
        choose("1", second, "uno.it")
        choose("2", first, "other.fr")
        val chosen = matches.matches(source)

        importList()
        assertEquals(chosen, matches.matches(source))

        guides.link(source, addGuide("one.fr", "Nobody"), GuideOrigin.MANUAL)
        assertEquals(chosen, matches.matches(source))

        // What was found under it is kept too.
        choose("1", null)
        assertEquals(Triple(first, "one.fr", TVG_ID), kept("1"))
    }

    /** The provider gives the channel another name and identifier, and the app is stopped before the channels are matched. */
    @Test
    fun aChoiceOutlivesAChannelRenamedAndTheMatchLeftToTheNextStart() = test {
        choose("1", second, "uno.it")

        channels.replaceCache(source, channels = listOf(ReadChannel(key = "1", name = "Renamed", tvgId = "other.fr", stream = StreamRef.ProviderId("1"))))
        assertEquals(Triple(second, "uno.it", MANUAL), kept("1"), "before the match")
        assertEquals("On uno.it", onAir("1"))

        matches.matchLeft(source)

        assertTrue(database.sourceQueries.selectById(source).executeAsOne().last_checked_at != null)
        assertEquals(Triple(second, "uno.it", MANUAL), kept("1"))
        choose("1", null)
        assertEquals(Triple(first, "other.fr", TVG_ID), kept("1"), "what was found under it is that of the channel as it is now")
    }

    /** It left with the source that announced it, or another device named one of its own. */
    @Test
    fun aGuideThatIsGoneIsNoCorrection() = test {
        choose("1", second, "uno.it")
        choose("2", second, "uno.it")

        guides.delete(second)

        assertEquals(Triple(first, "one.fr", TVG_ID), kept("1"))
        assertEquals(listOf("2"), toMatch())

        choose("1", "unknown", "uno.it")
        assertEquals(Triple(first, "one.fr", TVG_ID), kept("1"))
        importList()
        assertEquals(Triple(first, "one.fr", TVG_ID), kept("1"))
        assertEquals(GuideChannel("unknown", "uno.it"), household.channel(item("1")).guide)
    }

    /** It would show nothing, and nothing would say so: the channel is better left to match. */
    @Test
    fun aChoiceTheGuidesOfTheSourceDoNotCarryWaitsUntilTheyDo() = test {
        val third = addGuide("eins.de")
        choose("1", third, "eins.de")
        choose("2", first, "absent.fr")

        assertEquals(Triple(first, "one.fr", TVG_ID), kept("1"), "a guide the source does not use")
        assertEquals(listOf("2"), toMatch(), "a channel the guide does not have")

        guides.link(source, third, GuideOrigin.MANUAL)
        assertEquals(Triple(third, "eins.de", MANUAL), kept("1"))
        guides.unlink(source, third)
        assertEquals(Triple(first, "one.fr", TVG_ID), kept("1"))
    }

    /** An import keeps the programmes of what shows alone: those of another channel are to be fetched, without waiting for the next day. */
    @Test
    fun aGuideThatLacksTheProgrammesChosenIsDueAtOnce() = test {
        choose("1", first, "other.fr")
        assertTrue(isDue(first))
        assertNull(database.epgSourceQueries.selectById(first).executeAsOne().last_checked_at)

        refreshed(first)
        matches.rematch(source)
        choose("2", first, "other.fr")
        assertTrue(!isDue(first), "what channel 1 shows already")
        choose("1", null)
        assertTrue(!isDue(first), "what was found is kept in the guide")

        importList(catchup = Catchup(days = 5))
        refreshed(first)
        choose("2", null)
        choose("2", first, "other.fr")
        assertTrue(isDue(first), "deeper in the past")
    }

    /** The same replay is not enough: shown later, the programmes of the other source are over later. */
    @Test
    fun aGuideIsDueWhenTheOffsetOfTheSourceNeedsMoreOfIt() = test {
        val later = sources.add(SourceType.XTREAM, "Later", SourceAddress("example.invalid"))
        channels.replaceCache(later, channels = listOf(ReadChannel(key = "1", name = "Nobody", tvgId = null, stream = StreamRef.ProviderId("1"))))
        guides.link(later, first, GuideOrigin.MANUAL)
        sources.setOffset(later, 180)
        refreshed(first)

        household.correctChannel(Delivered(Channel(later, "1"), "Nobody"), ChannelCorrection.Guide(GuideChannel(first, "one.fr")))

        assertTrue(isDue(first))
    }

    /** Else it would have no programme once the choice is taken back. */
    @Test
    fun aGuideFoundUnderTheChoiceIsDueWhenItLacksProgrammesAsAnyOther() = test {
        choose("1", second, "uno.it")
        refreshed(first)

        channels.replaceCache(source, channels = listOf(ReadChannel(key = "1", name = "One", tvgId = "other.fr", stream = StreamRef.ProviderId("1"))))
        matches.rematch(source)
        assertTrue(isDue(first))

        refreshed(first)
        matches.rematch(source)
        assertTrue(!isDue(first), "nothing more is missing")
        choose("1", null)
        assertEquals(Triple(first, "other.fr", TVG_ID), kept("1"))
    }

    @Test
    fun aChoiceAsksForTheChannelsToBeClassifiedAgainAndNothingElseDoes() = test {
        val due = database.classificationDueQueries
        due.deleteBySource(source)
        household.correctChannel(Delivered(item("2"), "Name 2"), GroupCorrection.Name("Mine"))
        assertNull(due.selectBySource(source).executeAsOneOrNull())

        choose("2", second, "uno.it")

        assertTrue(due.selectBySource(source).executeAsOneOrNull() != null)
    }

    @Test
    fun aChoiceOfAnotherDeviceCountsTheSame() = test {
        val at = Hlc(FIXED_INSTANT.toEpochMilliseconds(), 0, "other")
        val record = OverlayRecord.ChannelMeta(item("2")).encode()

        OverlayStore(database, vault, hlc, io).merge(
            mapOf("epg_source_id" to second, "xmltv_id" to "uno.it").map { (field, value) -> OverlayField(record, field, OverlayValue.Text(value), at) },
        )

        assertEquals(Triple(second, "uno.it", MANUAL), kept("2"))
    }

    /** The choice is of the household: two sources that name a channel alike keep their own. */
    @Test
    fun onlyTheChannelCorrectedChanges() = test {
        val other = sources.add(SourceType.XTREAM, "Other", SourceAddress("example.invalid"))
        channels.replaceCache(other, channels = listOf(ReadChannel(key = "1", name = "One", tvgId = "one.fr", stream = StreamRef.ProviderId("1"))))
        guides.link(other, first, GuideOrigin.MANUAL)
        guides.link(other, second, GuideOrigin.MANUAL)

        choose("1", second, "uno.it")

        assertEquals(listOf("one.fr"), matches.matches(other).values.map { it.xmltvId })
        assertEquals(listOf(Triple(second, "uno.it", MANUAL)), listOf(kept("1")))
    }

    /** A channel the provider dropped has no guide; back, it has the one chosen. */
    @Test
    fun theChoiceWaitsForAChannelThatLeft() = test {
        choose("2", second, "uno.it")
        driver.execute(null, "UPDATE channel SET removed_at = 1 WHERE key = '2'", 0)
        matches.rematch(source)
        assertNull(kept("2"))

        importList()
        assertEquals(Triple(second, "uno.it", MANUAL), kept("2"))
    }

    /** Between a guide unlinked and the match that follows, the one found in it does not come back. */
    @Test
    fun theOneFoundInAGuideUnlinkedSinceDoesNotComeBack() = test {
        choose("1", second, "uno.it")
        database.sourceEpgQueries.delete(source, first)

        choose("1", null)

        assertNull(kept("1"))
    }

    @Test
    fun theChannelsWithoutAGuideAndThoseGivenOneAreFollowed() = test {
        val told = mutableListOf<GuideGaps>()
        backgroundScope.launch { matches.gaps("me", showsAdults = true).collect { told += it } }
        runCurrent()
        assertEquals(GuideGaps(listOf(item("2")), emptyMap()), told.single())

        choose("2", second, "uno.it")
        runCurrent()
        assertEquals(GuideGaps(emptyList(), mapOf(item("2") to listOf("uno.it"))), told.last())

        // Back to none, as it had.
        choose("2", null)
        runCurrent()
        assertEquals(GuideGaps(listOf(item("2")), emptyMap()), told.last())

        // A choice that does nothing is not said to be one.
        choose("2", second, "unknown.it")
        runCurrent()
        assertEquals(3, told.size)
    }

    @Test
    fun aSourceWhoseGuidesHoldNothingHasNothingToMatch() = test {
        val other = sources.add(SourceType.XTREAM, "Other", SourceAddress("example.invalid"))
        channels.replaceCache(other, channels = listOf(ReadChannel(key = "9", name = "Nine", tvgId = null, stream = StreamRef.ProviderId("9"))))
        guides.link(other, guides.add("http://example.invalid/empty.xml"), GuideOrigin.MANUAL)
        assertEquals(listOf(item("2")), matches.gaps("me", showsAdults = true).first().unmatched)

        guides.link(other, first, GuideOrigin.MANUAL)
        assertEquals(listOf(item("2"), Channel(other, "9")), matches.gaps("me", showsAdults = true).first().unmatched)
    }

    @Test
    fun theChannelsOfTheLinkedGuidesAreOffered() = test {
        addGuide("elsewhere.fr")
        driver.execute(null, "UPDATE epg_channel SET display_names = 'Uno\nUno HD' WHERE xmltv_id = 'uno.it'", 0)
        driver.execute(null, "UPDATE epg_channel SET display_names = 'Other XXX' WHERE xmltv_id = 'other.fr'", 0)

        val one = GuideOffer(GuideChannel(first, "one.fr"), listOf("one.fr"), host = "example.invalid")
        val uno = GuideOffer(GuideChannel(second, "uno.it"), listOf("Uno", "Uno HD"), host = "example.invalid")
        assertEquals(listOf(one, uno), matches.offers(source, showsAdults = false))
        assertEquals(setOf("one.fr", "other.fr", "uno.it"), matches.offers(source, showsAdults = true).map { it.channel.xmltvId }.toSet())
    }

    /** The port may identify the account. */
    @Test
    fun theGuideOfAnOfferIsNamedWithoutItsPort() = test {
        guides.update(first, offsetMinutes = 0, refreshIntervalMs = 1, newUrl = "http://example.invalid:8080/xmltv.php")
        assertEquals(setOf<String?>("example.invalid"), matches.offers(source, showsAdults = true).map { it.host }.toSet())
    }

    /** They are read whole, which takes long with long lists: nothing that is written meanwhile is to wait for it. */
    @Test
    fun theChannelsWithoutAGuideAreReadWithoutHoldingTheDatabase() = test {
        val held = mutableSetOf<String>()
        driver.beforeRead = { if (driver.currentTransaction() != null) held += it }
        assertEquals(listOf("2"), matches.gaps("me", showsAdults = false).first().unmatched.map { it.key })
        // Whether the profile is a child's, and those the user gave a guide, none here: nothing to look for the adult channels for.
        assertEquals(2, held.size, held.joinToString("\n"))
    }

    /** The provider tells by its group what the names do not: the same channel in a guide is for adults too, chosen or not. */
    @Test
    fun theGuideOfAnAdultChannelIsNotNamedOnceLocked() = test {
        driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE key = '1'", 0)
        choose("2", first, "one.fr")
        val named = GuideGaps(emptyList(), mapOf(item("2") to listOf("one.fr")))
        assertEquals(named, matches.gaps("me", showsAdults = true).first())
        assertEquals(GuideGaps(emptyList(), mapOf(item("2") to emptyList())), matches.gaps("me", showsAdults = false).first())
        assertFalse("one.fr" in matches.offers(source, showsAdults = false).map { it.channel.xmltvId })
        // Under another one the user chose, it is still the one found for it.
        choose("1", second, "uno.it")
        assertEquals(emptyList(), matches.offers(source, showsAdults = false).map { it.channel.xmltvId }.filter { it in listOf("one.fr", "uno.it") })
        assertTrue("one.fr" in matches.offers(source, showsAdults = true).map { it.channel.xmltvId })
    }

    @Test
    fun noStatementScansAGrowingTable() = test {
        driver.statements.clear()
        choose("1", second, "uno.it")
        choose("1", null)
        choose("2", second, "uno.it")
        matches.rematch(source)

        driver.statements.filterNot { it in OVERLAY_SCANS }.distinct().forEach { sql ->
            val plan = driver.planOf(sql)
            assertTrue(plan.none { FULL_SCAN.containsMatchIn(it) }, "$sql\n$plan")
        }
    }
}
