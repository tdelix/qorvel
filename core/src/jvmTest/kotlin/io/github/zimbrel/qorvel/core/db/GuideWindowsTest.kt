package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.StoredGuideChannel
import io.github.zimbrel.qorvel.core.epg.StoredProgramme
import io.github.zimbrel.qorvel.core.epg.StoredText
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.ListLines
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** What a grid reads of the guide, a window at a time. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class GuideWindowsTest {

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
    private val content = GuideContentStore(database, io)
    private val windows = GuideWindows(database, clock, io)

    private lateinit var source: String
    private lateinit var guideId: String

    @AfterTest
    fun closeDriver() = driver.close()

    /** Channels `0` to `11`, each matched to `<key>.fr`; nothing of the guide is imported. */
    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(
            source,
            channels = (0..11).map { ReadChannel(key = "$it", name = "Channel $it", tvgId = "$it.fr", stream = StreamRef.ProviderId("$it")) },
        )
        guideId = guides.add("http://example.invalid/guide.xml")
        guides.link(source, guideId, GuideOrigin.MANUAL)
        body()
    }

    private fun programme(start: Duration, stop: Duration?, title: String, vararg texts: StoredText) = StoredProgramme(
        start = (FIXED_INSTANT + start).toEpochMilliseconds(),
        stop = stop?.let { (FIXED_INSTANT + it).toEpochMilliseconds() },
        categories = null,
        ratings = null,
        texts = texts.toList().ifEmpty { listOf(StoredText("", title, null, "Description")) },
    )

    private suspend fun import(programmes: Map<String, List<StoredProgramme>>) {
        val staged = GuideImport(guideId, database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher, offsetMinutes = 0)
        content.stageChannels(staged, programmes.keys.map { StoredGuideChannel(it, it) })
        val ids = content.channelIds(staged)
        content.stageProgrammes(staged, programmes.flatMap { (id, list) -> list.map { StagedProgramme(ids.getValue(id), it) } })
        assertTrue(matches.putInPlace(staged, emptyMap(), anyway = true) { content.swap(staged, clock.now(), Validators.NONE) } is GuideSwap.Done)
    }

    /** One programme an hour, two days before and after the instant of the test, named after the hour it starts at. */
    private suspend fun importHours(prefix: String = "") = import(
        (0..11).associate { key -> "$key.fr" to (-48..48).map { programme(it.hours, (it + 1).hours, "$prefix$key at $it") } },
    )

    private fun window(keys: List<String>, from: Duration, until: Duration) =
        GuideWindow(keys.map { Channel(source, it) }, FIXED_INSTANT + from, FIXED_INSTANT + until)

    private fun window(keys: IntRange, from: Duration) = window(keys.map { "$it" }, from, from + 3.hours)

    private suspend fun row(from: Duration, until: Duration, key: String = "0", language: String = "fr") =
        windows.follow(flowOf(window(listOf(key), from, until)), language).first().rows.single()

    private fun ListedProgramme.told() = Triple(title, start - FIXED_INSTANT, stop - FIXED_INSTANT)

    /** The rows followed as [asked] changes, and what was read for the last change. */
    private inner class Followed(private val scope: TestScope, first: GuideWindow) {
        private val asked = MutableStateFlow(first)
        val seen = mutableListOf<GuideRows>()
        var reads = 0
        var programmes = 0

        init {
            driver.onRow = { if ("title" in it) programmes++ }
            driver.beforeRead = { if ("title" in it) reads++ }
            scope.backgroundScope.launch { windows.follow(asked, "fr").collect { seen += it } }
            scope.runCurrent()
        }

        fun ask(window: GuideWindow): GuideRows {
            reads = 0
            programmes = 0
            asked.value = window
            scope.runCurrent()
            assertEquals(window, seen.last().window)
            return seen.last()
        }
    }

    @Test
    fun theProgrammesOfTheWindowAndTheNearestOneOnEachSide() = test {
        import(
            mapOf(
                "0.fr" to listOf(
                    programme((-30).hours, (-29).hours, "Far before"),
                    programme((-20).hours, (-19).hours, "Before"),
                    programme((-1).hours, 1.hours, "On the left edge"),
                    programme(1.hours, 2.hours, "Inside"),
                    programme(150.minutes, 4.hours, "On the right edge"),
                    programme(19.hours, 20.hours, "After"),
                    programme(30.hours, 31.hours, "Far after"),
                ),
            ),
        )

        assertEquals(
            listOf("Before", "On the left edge", "Inside", "On the right edge", "After"),
            row(0.hours, 3.hours).map { it.title },
        )
        assertEquals(Triple("On the left edge", (-1).hours, 1.hours), row(0.hours, 3.hours)[1].told())
        // The window starts and ends with a programme.
        assertEquals(listOf("On the left edge", "Inside", "On the right edge"), row(1.hours, 2.hours).map { it.title })
        // In a hole of the guide, then past its ends.
        assertEquals(listOf("Inside", "On the right edge", "After"), row(8.hours, 11.hours).map { it.title })
        assertEquals(listOf("After", "Far after"), row(60.hours, 63.hours).map { it.title })
        assertEquals(listOf<String?>("Far before"), row((-90).hours, (-87).hours).map { it.title })
    }

    /** The channel list goes by the last one started too: one that runs under two others is bad data, not worth a longer read. */
    @Test
    fun aProgrammeUnderTwoOthersStartedSinceIsLeftOut() = test {
        import(
            mapOf(
                "0.fr" to listOf(
                    programme((-60).minutes, 120.minutes, "Under"), programme((-30).minutes, 0.minutes, "Then"), programme(0.minutes, 30.minutes, "Last started"),
                ),
            ),
        )

        assertEquals(listOf("Under", "Then", "Last started"), row((-15).minutes, 3.hours).map { it.title })
        assertEquals(listOf("Then", "Last started"), row(15.minutes, 3.hours).map { it.title })
    }

    @Test
    fun theWindowIsInTheTimesShown() = test {
        importHours()
        guides.update(guideId, offsetMinutes = 180, refreshIntervalMs = 1L)
        sources.setOffset(source, -60)

        val row = row(0.hours, 1.hours)

        assertEquals(listOf("0 at -3", "0 at -2", "0 at -1"), row.map { it.title })
        assertEquals(Triple("0 at -2", 0.hours, 1.hours), row[1].told())
    }

    @Test
    fun theLinesOfTheListTheFavouritesFirstAndAChannelOnBothItsLines() = test {
        importHours()
        val profile = ProfileStore(database, clock).also { it.ensureDefault() }.current().id
        val hlc = HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io))
        OverlayEditor(database, vault, hlc, io).profile(profile).addFavourite(Delivered(Channel(source, "3"), "Channel 3"))
        val lists = EffectiveListStore(database, vault, io)
        assertTrue(lists.compute(profile))
        val lines = ListLines(lists.read(profile, ListGrouping.COUNTRY)!!.groups).take(9)
        assertEquals(OrderContainer.Favourites, lines.first().container)

        val shown = windows.follow(flowOf(GuideWindow(lines.map { it.channel }, FIXED_INSTANT, FIXED_INSTANT + 3.hours)), "fr").first()

        assertEquals(listOf("3", "0", "1", "2", "3", "4", "5", "6", "7"), shown.window.channels.map { it.key })
        assertEquals(shown.window.channels.map { "${it.key} at 0" }, shown.rows.map { row -> row.single { it.start == FIXED_INSTANT }.title })
        assertEquals(shown.rows[0], shown.rows[4])
    }

    @Test
    fun aChannelWithoutGuideHasAnEmptyRow() = test {
        import(mapOf("0.fr" to listOf(programme(0.hours, 1.hours, "Now")), "1.fr" to emptyList()))

        val rows = windows.follow(flowOf(window(listOf("2", "0", "1", "gone"), 0.hours, 3.hours)), "fr").first().rows

        assertEquals(listOf(emptyList(), listOf<String?>("Now"), emptyList(), emptyList()), rows.map { row -> row.map { it.title } })
    }

    /** A guide may give no end at all: each lasts until the next one, the nearest after the window too, whose next is out of it. */
    @Test
    fun aProgrammeWithoutEndLastsUntilTheNextOne() = test {
        import(mapOf("0.fr" to listOf((-2).hours, 0.hours, 2.hours, 5.hours, 9.hours).map { programme(it, null, "At $it") }))

        assertEquals(
            listOf((-2).hours to 0.hours, 0.hours to 2.hours, 2.hours to 5.hours, 5.hours to 9.hours),
            row(1.hours, 3.hours).map { it.told().second to it.told().third },
        )
        assertEquals(9.hours to 15.hours, row(8.hours, 11.hours).last().let { it.told().second to it.told().third })

        // Nobody knows when it ended: it is not there to see again.
        clock.instant = FIXED_INSTANT + 15.hours
        assertEquals(5.hours, row(8.hours, 11.hours).last().told().second)
    }

    /** Without a key pressed either. */
    @Test
    fun theLastProgrammeWithoutEndGoesInTime() = test {
        import(mapOf("0.fr" to listOf(programme((-1).hours, 0.hours, "Over"), programme(0.hours, null, "Last"))))
        val followed = Followed(this, window(0..0, 0.hours))
        assertEquals(listOf("Over", "Last"), followed.seen.single().rows.single().map { it.title })

        clock.instant = FIXED_INSTANT + 6.hours
        advanceTimeBy(1.minutes)

        assertEquals(listOf<String?>("Over"), followed.seen.last().rows.single().map { it.title })
        assertEquals(2, followed.seen.size)
    }

    @Test
    fun theTitleIsInTheLanguageElseTheFirstOfTheGuide() = test {
        import(
            mapOf(
                "0.fr" to listOf(
                    programme(0.hours, 1.hours, "", StoredText("en", "News", null, null), StoredText("FR_fr", "Journal", null, null)),
                    programme(1.hours, 2.hours, "", StoredText("en", "Weather", null, null), StoredText("fr", null, "Sans titre", null)),
                    programme(2.hours, 3.hours, "", StoredText("fr", null, "Sans titre", null)),
                ),
            ),
        )

        assertEquals(listOf("Journal", "Weather", null), row(0.hours, 3.hours, language = "fr-BE").map { it.title })
        assertEquals(listOf("News", "Weather", null), row(0.hours, 3.hours, language = "de").map { it.title })
    }

    @Test
    fun aMoveReadsOnlyWhatComesIn() = test {
        importHours()
        val followed = Followed(this, window(0..8, 0.hours))
        assertEquals(9, followed.reads)

        // Down one line: its channel alone.
        val down = followed.ask(window(1..9, 0.hours))
        assertEquals(1, followed.reads)
        assertEquals(5, down.rows.last().size)
        assertEquals(5, followed.programmes)

        // Half an hour later, the next programme of each line was known as the nearest after the window, and one more is read.
        val later = followed.ask(window(1..9, 30.minutes))
        assertEquals(9, followed.programmes)
        assertEquals((-1..4).map { "5 at $it" }, later.rows[4].map { it.title })

        // The second half of the same hour: the next programme is already there.
        followed.ask(window(1..9, 1.hours))
        assertEquals(0, followed.programmes)

        // Back into the past, the same way.
        val back = followed.ask(window(1..9, (-1).hours))
        assertEquals(2 * 9, followed.programmes)
        assertEquals((-2..2).map { "1 at $it" }, back.rows.first().map { it.title })

        // Far away: nothing in between is read.
        val far = followed.ask(window(1..9, 30.hours))
        assertEquals(9 * 5, followed.programmes)
        assertEquals((29..33).map { "9 at $it" }, far.rows.last().map { it.title })

        // The same lines over the same hours, asked for again.
        followed.ask(window(2..9, 30.hours))
        assertEquals(0, followed.reads)
    }

    /** Going from window to window gives what each would give read alone, holes, ends of the guide and missing ends included. */
    @Test
    fun theRowsAreTheSameHoweverTheWindowCameThere() = test {
        val starts = listOf(-47, -30, -29, -28, -20, -19, -9, -8, -7, -6, -2, 0, 1, 2, 3, 7, 8, 20, 21, 22, 23, 40)
        import(mapOf("0.fr" to starts.mapIndexed { index, at -> programme(at.hours, if (index % 3 == 0) null else at.hours + 50.minutes, "At $at") }))
        val moves = listOf(0, 1, 2, 3, 5, 8, 12, 19, 25, 60, 59, 41, 38, 30, 21, 20, 6, 4, 2, -1, -4, -5, -7, -12, -26, -33, -48, -70, -45, -28, 0)
        val followed = Followed(this, window(0..0, 200.hours))

        moves.forEach { at ->
            val window = window(0..0, at.hours)
            assertEquals(row(at.hours, (at + 3).hours), followed.ask(window).rows.single(), "window at $at")
        }
    }

    @Test
    fun theRowsFollowTheGuideItsOffsetsAndItsLinks() = test {
        val followed = Followed(this, window(0..1, 0.hours))
        assertEquals(listOf(emptyList(), emptyList()), followed.seen.single().rows)

        importHours()
        runCurrent()
        assertEquals("1 at 0", followed.seen.last().rows[1][1].title)
        val told = followed.seen.size

        importHours("New ")
        runCurrent()
        assertEquals("New 1 at 0", followed.seen.last().rows[1][1].title)

        guides.update(guideId, offsetMinutes = 60, refreshIntervalMs = 1L)
        runCurrent()
        assertEquals("New 1 at -1", followed.seen.last().rows[1][1].title)
        assertTrue(followed.seen.size <= told + 2, "nothing is said again of what did not change")

        guides.unlink(source, guideId)
        runCurrent()
        assertEquals(listOf(emptyList(), emptyList()), followed.seen.last().rows)
    }

    /** An import writes for minutes beside the content in place: what is shown is not read again each time. */
    @Test
    fun whatIsShownIsNotReadAgainWhileAnotherGuideIsWritten() = test {
        importHours()
        val followed = Followed(this, window(0..8, 0.hours))
        followed.reads = 0
        val told = followed.seen.size

        val staged = GuideImport(guideId, database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher, offsetMinutes = 0)
        content.stageChannels(staged, listOf(StoredGuideChannel("0.fr", "0.fr")))
        runCurrent()

        assertEquals(0, followed.reads)
        assertEquals(told, followed.seen.size)
    }

    @Test
    fun theReadsGoThroughTheKeys() = test {
        importHours()
        driver.statements.clear()
        assertEquals(5, row(0.hours, 3.hours).size)

        val reads = driver.statements.filter { it.trimStart().startsWith("SELECT") }.distinct()
        assertEquals(2, reads.size)
        reads.forEach { sql ->
            val plan = driver.planOf(sql)
            assertTrue(plan.none { FULL_SCAN.containsMatchIn(it) }, "$sql\n$plan")
        }
        val range = driver.planOf(reads.single { "title" in it }).first { it.startsWith("SEARCH programme") }
        assertTrue("start>? AND start<?" in range, range)
    }

    /** A channel without a guide shows that of another one, as soon as that is known; the window told is the one asked for. */
    @Test
    fun aChannelShowsTheGuideOfTheOneThatStandsInForIt() = test {
        importHours()
        val window = window(listOf("gone", "1"), 0.hours, 1.hours)
        val standIns = MutableStateFlow(emptyMap<Channel, Channel>())
        val seen = mutableListOf<GuideRows>()
        backgroundScope.launch { windows.follow(flowOf(window), "fr", standIns).collect { seen += it } }
        runCurrent()
        assertEquals(listOf(false, true), seen.single().rows.map { it.isNotEmpty() })

        standIns.value = mapOf(Channel(source, "gone") to Channel(source, "1"))
        runCurrent()

        assertEquals(window, seen.last().window)
        assertEquals(List(2) { seen.first().rows.last() }, seen.last().rows)
    }

    private val channel get() = Channel(source, "0")

    private fun day(from: Int, length: Duration = 24.hours) = (FIXED_INSTANT + from.days).let { GuideDay(it, it + length) }

    private suspend fun ofDay(day: GuideDay) = windows.ofDays(channel, flowOf(day), "fr").first()

    /** One that goes over midnight is of both days; the nearest ones of a window are of none. */
    @Test
    fun aDayHasWhatIsOnInItAndNothingElse() = test {
        import(
            mapOf(
                "0.fr" to listOf(
                    programme((-27).hours, (-25).hours, "The day before"),
                    programme((-25).hours, (-23).hours, "Over midnight"),
                    programme((-12).hours, (-11).hours, "Noon"),
                    programme((-1).hours, 1.hours, "Over the next midnight"),
                    programme(1.hours, 2.hours, "The day after"),
                ),
            ),
        )

        assertEquals(day(-1), ofDay(day(-1)).day)
        assertEquals(listOf("Over midnight", "Noon", "Over the next midnight"), ofDay(day(-1)).programmes.map { it.title })
        assertEquals(listOf("Over the next midnight", "The day after"), ofDay(day(0)).programmes.map { it.title })
        assertEquals(emptyList(), ofDay(day(-5)).programmes, "its provider sent nothing that far")
    }

    /** What ends as the day starts is not of it, nor what starts as it ends, whatever its length. */
    @Test
    fun aDayOfAChangeOfTheClocksHasItsOwnProgrammes() = test {
        importHours()
        for (length in listOf(23.hours, 24.hours, 25.hours)) {
            val titles = ofDay(day(-1, length)).programmes.map { it.title }
            assertEquals(List(length.inWholeHours.toInt()) { "0 at ${it - 24}" }, titles)
        }
    }

    @Test
    fun aDayIsInTheTimesShown() = test {
        importHours()
        guides.update(guideId, offsetMinutes = 180, refreshIntervalMs = 1L)
        sources.setOffset(source, -60)

        assertEquals(List(24) { "0 at ${it - 26}" }, ofDay(day(-1)).programmes.map { it.title })
    }

    @Test
    fun theDaysGoneThroughAreNotRead() = test {
        importHours()
        val asked = MutableStateFlow(day(0))
        val seen = mutableListOf<DayProgrammes>()
        var reads = 0
        driver.beforeRead = { if ("title" in it) reads++ }
        backgroundScope.launch { windows.ofDays(channel, asked, "fr").collect { seen += it } }
        runCurrent()
        assertEquals(listOf(day(0)), seen.map { it.day }, "the first at once")

        reads = 0
        for (back in 1..10) {
            asked.value = day(-back)
            advanceTimeBy(40.milliseconds)
        }
        assertEquals(0, reads)
        asked.value = day(-1)
        advanceTimeBy(200.milliseconds)
        runCurrent()

        assertEquals(listOf(day(0), day(-1)), seen.map { it.day })
        assertEquals(24, seen.last().programmes.size)
        assertTrue(reads <= 2, "$reads reads for one day")
    }

    @Test
    fun aGuideThatStoppedComingIsCompletedForToday() {
        fun at(from: Int, to: Int) = ListedProgramme(FIXED_INSTANT + from.hours, FIXED_INSTANT + to.hours, "$from")
        val now = FIXED_INSTANT + 12.hours
        val late = DayProgrammes(day(0), listOf(at(-1, 1), at(9, 10)))
        assertTrue(late.isBehind(now))
        assertEquals(listOf("-1", "9", "11", "13"), late.followedBy(listOf(at(8, 11), at(11, 13), at(13, 14))).programmes.map { it.title })
        assertEquals(listOf("-1", "11"), DayProgrammes(day(0), emptyList()).followedBy(listOf(at(-3, 0), at(-1, 1), at(11, 13))).programmes.map { it.title })
        for (known in listOf(emptyList(), listOf(at(9, 10)))) {
            val ended = DayProgrammes(day(0), known).followedBy(listOf(at(22, 23), at(23, 25), at(24, 26))).programmes
            assertEquals(known.map { it.title } + listOf("22", "23"), ended.map { it.title }, "what starts at midnight is of tomorrow")
        }
        assertFalse(DayProgrammes(day(0), listOf(at(11, 13))).isBehind(now))
        assertFalse(DayProgrammes(day(-1), emptyList()).isBehind(now), "what is over is not asked for")
        assertFalse(DayProgrammes(day(1), emptyList()).isBehind(now))
    }

    /** A screen left open as the guide runs out. */
    @Test
    fun whatIsLeftOfTodayIsAskedForOnceTheGuideStopsAndNotBefore() = test {
        fun at(from: Int, to: Int) = ListedProgramme(FIXED_INSTANT + from.hours, FIXED_INSTANT + to.hours, "$from")
        val time = MutableStateFlow(FIXED_INSTANT + 9.hours)
        val seen = mutableListOf<List<String?>>()
        var asked = 0
        backgroundScope.launch {
            flowOf(DayProgrammes(day(0), listOf(at(8, 10)))).completedBy(time) { asked++; flowOf(listOf(at(9, 10), at(10, 12))) }.collect { read -> seen += read.programmes.map { it.title } }
        }
        runCurrent()
        assertEquals(0, asked)
        for (later in 1..3) {
            time.value = FIXED_INSTANT + 9.hours + 30.minutes * (later + 1)
            runCurrent()
        }
        assertEquals(1, asked, "once, however long it stays")
        assertEquals(listOf(listOf<String?>("8"), listOf("8", "10")), seen)
    }
}
