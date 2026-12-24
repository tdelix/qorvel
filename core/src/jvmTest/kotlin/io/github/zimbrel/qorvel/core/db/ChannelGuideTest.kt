package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.epg.StoredGuideChannel
import io.github.zimbrel.qorvel.core.epg.StoredProgramme
import io.github.zimbrel.qorvel.core.epg.StoredText
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The current programme of a channel and the two that follow, as the live banner shows them. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelGuideTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)

    /** Moves with the delays of the test, and jumps when the test says so. */
    private val clock = object : Clock {
        var jump = Duration.ZERO
        override fun now(): Instant = FIXED_INSTANT + testScope.testScheduler.currentTime.milliseconds + jump
    }
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val sources = SourceStore(database, clock)
    private val matches = EpgMatchStore(database, io)
    private val guides = GuideStore(database, vault, matches, clock, io)
    private val channels = ChannelStore(database, vault, io)
    private val content = GuideContentStore(database, io)
    private val guide = ChannelGuide(database, clock, io)

    private lateinit var source: String
    private lateinit var guideId: String

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(
            source,
            channels = listOf("7" to "one.fr", "8" to null).map { (key, tvgId) ->
                ReadChannel(key = key, name = "Channel $key", tvgId = tvgId, stream = StreamRef.ProviderId(key))
            },
        )
        guideId = guides.add("http://example.invalid/guide.xml")
        guides.link(source, guideId, GuideOrigin.MANUAL)
        body()
    }

    /** A programme that starts [start] after the instant the test starts at. */
    private fun programme(start: Duration, stop: Duration?, title: String, vararg texts: StoredText, ratings: String? = null) = StoredProgramme(
        start = (FIXED_INSTANT + start).toEpochMilliseconds(),
        stop = stop?.let { (FIXED_INSTANT + it).toEpochMilliseconds() },
        categories = null,
        ratings = ratings,
        texts = texts.toList().ifEmpty { listOf(StoredText("", title, null, null)) },
    )

    /** Imports [list] as the programmes of `one.fr`, as [io.github.zimbrel.qorvel.core.refresh.GuideImporter] does. */
    private suspend fun import(vararg list: StoredProgramme) {
        val staged = GuideImport(guideId, database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher, offsetMinutes = 0)
        content.stageChannels(staged, listOf(StoredGuideChannel("one.fr", "One")))
        val id = content.channelIds(staged).getValue("one.fr")
        content.stageProgrammes(staged, list.map { StagedProgramme(id, it) })
        assertTrue(matches.putInPlace(staged, emptyMap(), anyway = true) { content.swap(staged, clock.now(), Validators.NONE) } is GuideSwap.Done)
    }

    private suspend fun onAir(key: String = "7", language: String = "fr") = guide.onAir(source, key, language).first()

    private val OnAir.titles get() = current?.title to next.map { it.title }

    @Test
    fun theCurrentProgrammeAndTheTwoThatFollow() = test {
        import(
            programme((-90).minutes, (-30).minutes, "Over"),
            programme((-30).minutes, 30.minutes, "Now"),
            programme(30.minutes, 60.minutes, "Next"),
            programme(60.minutes, 90.minutes, "Then"),
            programme(90.minutes, 120.minutes, "Later"),
        )

        val shown = onAir()

        assertEquals("Now" to listOf<String?>("Next", "Then"), shown.titles)
        assertEquals("one.fr", shown.guideChannel)
        assertEquals(FIXED_INSTANT - 30.minutes to FIXED_INSTANT + 30.minutes, shown.current!!.start to shown.current!!.stop)
        assertEquals(listOf(FIXED_INSTANT + 30.minutes, FIXED_INSTANT + 60.minutes), shown.next.map { it.start })
    }

    /** Asked for by the time it is shown at, the offsets added. */
    @Test
    fun whatTheGuideSaysOfTheProgrammeThatStartsThen() = test {
        import(
            programme((-30).minutes, 30.minutes, "Now", StoredText("en", "Now", null, "In short."), StoredText("fr", "Maintenant", null, " En\n  bref. ")),
            programme(30.minutes, null, "Without an end"),
            programme(60.minutes, 90.minutes, "Last"),
        )
        guides.update(guideId, offsetMinutes = 60, refreshIntervalMs = 1L)
        suspend fun at(start: Duration, key: String = "7") = guide.programme(source, key, FIXED_INSTANT + start, "fr-BE")

        assertEquals(ShownProgramme(FIXED_INSTANT + 30.minutes, FIXED_INSTANT + 90.minutes, "Maintenant", "En bref.", emptyList()), at(30.minutes))
        assertEquals(FIXED_INSTANT + 120.minutes, at(90.minutes)?.stop)
        assertNull(at(31.minutes), "none starts then")
        assertNull(at((-30).minutes), "its time in the guide")
        assertNull(at(30.minutes, key = "8"), "no guide")
    }

    @Test
    fun theOffsetsOfTheGuideAndOfTheSourceMoveTheTimesAndWhatIsOn() = test {
        import(
            programme((-30).minutes, 30.minutes, "On without offset"),
            programme((-150).minutes, (-30).minutes, "On once shifted"),
        )
        guides.update(guideId, offsetMinutes = 180, refreshIntervalMs = 1L)
        sources.setOffset(source, -60)

        val shown = onAir()

        assertEquals("On once shifted" to listOf<String?>("On without offset"), shown.titles)
        assertEquals(FIXED_INSTANT - 30.minutes to FIXED_INSTANT + 90.minutes, shown.current!!.start to shown.current!!.stop)
        assertEquals(FIXED_INSTANT + 90.minutes, shown.next.single().start)
    }

    @Test
    fun aProgrammeWithoutEndStopsWhereTheNextStarts() = test {
        import(programme((-30).minutes, null, "Now"), programme(45.minutes, null, "Last"))

        val shown = onAir()

        assertEquals(FIXED_INSTANT + 45.minutes, shown.current!!.stop)
        assertNull(shown.next.single().stop)
    }

    @Test
    fun theLastProgrammeOfAGuideWithoutEndsLeavesAfterAWhile() = test {
        import(programme((-5).hours, null, "Last"))
        assertEquals("Last", onAir().current?.title)
        assertNull(onAir().current!!.stop)

        clock.jump = 1.hours

        assertNull(onAir().current)
    }

    @Test
    fun aHoleInTheGuideShowsNoCurrentProgramme() = test {
        import(programme((-60).minutes, (-10).minutes, "Over"), programme(10.minutes, 20.minutes, "Next"), programme(20.minutes, 30.minutes, "Then"))

        assertEquals(null to listOf<String?>("Next", "Then"), onAir().titles)
    }

    @Test
    fun theTextsAreThoseOfTheLanguageElseTheFirstOfTheGuide() = test {
        val texts = arrayOf(
            StoredText("en", "News", "Evening", "The day,\n  in short"),
            StoredText("fr-BE", "Journal", "Du soir", null),
            StoredText("nl", "Nieuws", "Avond", null),
        )
        import(programme((-1).minutes, 1.minutes, "", *texts))

        assertEquals("Journal" to "The day, in short", onAir(language = "fr").current!!.let { it.title to it.summary })
        assertEquals("News", onAir(language = "de").current!!.title)

        import(programme((-1).minutes, 1.minutes, "", StoredText("fr", "Journal", "Du soir", " ")))
        assertEquals("Du soir", onAir().current!!.summary)
    }

    /** The time goes by with the test: nothing else tells that a programme starts. */
    @Test
    fun whatIsOnIsRatedAnewAsEachProgrammeStarts() = test {
        import(
            programme((-30).minutes, 30.minutes, "For all", ratings = "CSA\tTout public"),
            programme(30.minutes, 60.minutes, "Film", ratings = "CSA\t-12\nMPAA\tR"),
            programme(60.minutes, 90.minutes, "Unrated"),
        )
        val seen = mutableListOf<RatedProgramme>()
        backgroundScope.launch { guide.rated(source, "7").collect { seen += it } }

        advanceTimeBy(95.minutes)

        val starts = listOf((-30).minutes, 30.minutes, 60.minutes).map { FIXED_INSTANT + it } + null
        assertEquals(starts.zip(listOf(0, 17, null, null)) { start, age -> RatedProgramme(start, age, isOnAdultChannel = false) }, seen)
    }

    private val awaited = RatedProgramme(null, null, isOnAdultChannel = false, isAwaited = true)
    private val unknown = awaited.copy(isAwaited = false)

    /** Those told of channel "7", in their order. */
    private fun TestScope.ratedOf(start: Instant? = null) = mutableListOf<RatedProgramme>().also { seen ->
        backgroundScope.launch { guide.rated(source, "7", start).collect { seen += it } }
        runCurrent()
    }

    @Test
    fun aProgrammeIsAwaitedUntilTheFirstContentOfAGuide() = test {
        val live = ratedOf()
        val replay = ratedOf(FIXED_INSTANT - 90.minutes)
        advanceTimeBy(20.seconds)
        assertEquals(listOf(awaited, awaited), live + replay)

        import(programme((-90).minutes, (-30).minutes, "Before", ratings = "FSK\t12"), programme((-30).minutes, 30.minutes, "Film", ratings = "FSK\t16"))
        runCurrent()

        assertEquals(listOf(awaited, RatedProgramme(FIXED_INSTANT - 30.minutes, 16, isOnAdultChannel = false)), live, "never unrated before")
        assertEquals(listOf(awaited, RatedProgramme(FIXED_INSTANT - 90.minutes, 12, isOnAdultChannel = false)), replay)
    }

    @Test
    fun aGuideTooLongToComeIsWaitedForNoMoreThanItShould() = test {
        val seen = ratedOf()
        advanceTimeBy(ChannelGuide.FIRST_GUIDE_WAIT + 1.seconds)
        assertEquals(listOf(awaited, unknown), seen)

        import(programme((-30).minutes, 30.minutes, "Film", ratings = "FSK\t16"))
        runCurrent()
        assertEquals(16, seen.last().age, "it counts all the same once it comes")
    }

    @Test
    fun aGuideThatFailedIsNotWaitedFor() = test {
        val seen = ratedOf()
        val cipher = database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher
        content.fail(GuideImport(guideId, cipher, offsetMinutes = 0), clock.now(), RefreshFailure.EMPTY, hopeless = false)
        runCurrent()
        assertEquals(listOf(awaited, unknown), seen)
    }

    private suspend fun failGuide() {
        val cipher = database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher
        content.fail(GuideImport(guideId, cipher, offsetMinutes = 0), clock.now(), RefreshFailure.EMPTY, hopeless = false)
    }

    /** Tried again when it is due: what it has is still to come, and is waited for. */
    @Test
    fun aGuideThatFailedOnceIsWaitedForAgainWhenItIsDue() = test {
        failGuide()
        advanceTimeBy(1.hours)
        assertEquals(listOf(awaited), ratedOf())
    }

    @Test
    fun aGuideThatFailedTwiceInARowIsNotWaitedForAnyMore() = test {
        failGuide()
        failGuide()
        advanceTimeBy(2.hours)
        assertEquals(listOf(unknown), ratedOf())
    }

    /** Its guides are added just after its first import: until then, it only seems to have none. */
    @Test
    fun aSourceWithoutAGuideIsToldSoOnceThoseItAnnouncesWereAdded() = test {
        guides.unlink(source, guideId)
        val seen = ratedOf()
        assertEquals(listOf(awaited), seen)

        sources.noteGuidesAdded(source)
        runCurrent()
        assertEquals(listOf(awaited, unknown), seen)
        assertEquals(listOf(unknown), ratedOf(), "at once from then on")
    }

    @Test
    fun aProgrammeOfThePastIsRatedAsItWas() = test {
        import(programme((-90).minutes, (-30).minutes, "Film", ratings = "FSK\t16"), programme((-30).minutes, 30.minutes, "Now", ratings = "FSK\t0"))

        assertEquals(RatedProgramme(FIXED_INSTANT - 90.minutes, 16, isOnAdultChannel = false), guide.rated(source, "7", FIXED_INSTANT - 90.minutes).first())
        assertEquals(RatedProgramme(null, null, isOnAdultChannel = false), guide.rated(source, "7", FIXED_INSTANT - 80.minutes).first(), "none started then")

        val seen = mutableListOf<Int?>()
        backgroundScope.launch { guide.rated(source, "7", FIXED_INSTANT - 90.minutes).collect { seen += it.age } }
        runCurrent()
        import(programme((-30).minutes, 30.minutes, "Now"))
        runCurrent()
        assertEquals(listOf<Int?>(16), seen, "gone from the guide as it plays")
    }

    /** As it is classified while it plays; one that is not known is taken for one. */
    @Test
    fun anAdultChannelIsToldWithItsProgramme() = test {
        import(programme((-1).minutes, 1.minutes, "Now"))
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { guide.rated(source, "8").collect { seen += it.isOnAdultChannel } }
        runCurrent()
        driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE key = '8'", 0)
        driver.notifyListeners("channel")
        runCurrent()

        assertEquals(listOf(false, true), seen)
        assertTrue(guide.rated(source, "unknown").first().isOnAdultChannel)
    }

    @Test
    fun aChannelWithoutAGuideShowsNothing() = test {
        import(programme((-1).minutes, 1.minutes, "Now"))

        assertEquals(OnAir.NOTHING, onAir(key = "8"))
        assertEquals(OnAir.NOTHING, onAir(key = "unknown"))
    }

    @Test
    fun aGuideThatComesIsReplacedOrShiftedShowsByItself() = test {
        val seen = mutableListOf<OnAir>()
        backgroundScope.launch { guide.onAir(source, "7", "fr").collect { seen += it } }
        runCurrent()
        assertEquals(listOf(OnAir.NOTHING), seen)

        import(programme((-30).minutes, 30.minutes, "First"))
        runCurrent()
        assertEquals("First", seen.last().current?.title)

        import(programme((-30).minutes, 30.minutes, "Second"))
        runCurrent()
        assertEquals("Second", seen.last().current?.title)

        guides.update(guideId, offsetMinutes = 10, refreshIntervalMs = 1L)
        runCurrent()
        assertEquals(FIXED_INSTANT - 20.minutes, seen.last().current?.start)

        guides.delete(guideId)
        runCurrent()
        assertEquals(OnAir.NOTHING, seen.last())
    }

    @Test
    fun theNextProgrammeTakesOverAtItsTimeAndWhenTheClockIsSet() = test {
        import(programme((-30).minutes, 30.minutes, "Now"), programme(30.minutes, 60.minutes, "Next"), programme(24.hours, 25.hours, "Tomorrow"))
        val seen = mutableListOf<String?>()
        backgroundScope.launch { guide.onAir(source, "7", "fr").collect { seen += it.current?.title } }
        advanceTimeBy(30.minutes - 1.milliseconds)
        assertEquals(listOf<String?>("Now"), seen)
        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertEquals(listOf<String?>("Now", "Next"), seen)

        // The box learns the date: no programme ended, none started meanwhile.
        clock.jump = 24.hours - 30.minutes
        advanceTimeBy(31.minutes)
        assertEquals("Tomorrow", seen.last())
        clock.jump = (-60).minutes
        advanceTimeBy(1.minutes)
        assertEquals("Now", seen.last())
    }

    private suspend fun around(key: String = "7", language: String = "fr") = guide.around(source, key, language).first()

    private fun ListedProgramme.told() = Triple(title, start - FIXED_INSTANT, stop - FIXED_INSTANT)

    @Test
    fun theProgrammesAroundGoFromThreeHoursAgoToFourAhead() = test {
        import(
            programme((-260).minutes, (-180).minutes, "Over just then"),
            programme((-180).minutes - 1.milliseconds, (-170).minutes, "Across the first bound"),
            programme((-170).minutes, (-10).minutes, "Past"),
            programme(10.minutes, 30.minutes, "After a hole"),
            programme(239.minutes, 300.minutes, "Across the last bound"),
            programme(240.minutes, 300.minutes, "Too far"),
        )

        assertEquals(
            listOf(
                Triple("Across the first bound", (-180).minutes - 1.milliseconds, (-170).minutes),
                Triple("Past", (-170).minutes, (-10).minutes),
                Triple("After a hole", 10.minutes, 30.minutes),
                Triple("Across the last bound", 239.minutes, 300.minutes),
            ),
            around().map { it.told() },
        )
        assertEquals(emptyList(), around(key = "8"))
        assertEquals(emptyList(), around(key = "unknown"))
    }

    @Test
    fun aProgrammeAroundWithoutEndStopsAtTheNextEvenBeyondTheWindow() = test {
        import(programme((-200).minutes, null, "Long"), programme((-100).minutes, null, "Open"), programme(300.minutes, null, "Beyond"))

        assertEquals(
            listOf(Triple("Long", (-200).minutes, (-100).minutes), Triple("Open", (-100).minutes, 300.minutes)),
            around().map { it.told() },
        )
    }

    @Test
    fun theLastProgrammeAroundWithoutEndIsNeverSaidToBeOver() = test {
        import(programme((-100).minutes, (-50).minutes, "Past"), programme((-50).minutes, null, "Last"))
        assertEquals(listOf(Triple("Past", (-100).minutes, (-50).minutes), Triple("Last", (-50).minutes, 310.minutes)), around().map { it.told() })

        // The guide was not refreshed since: nobody knows when it ended.
        clock.jump = 6.hours - 50.minutes

        assertEquals(emptyList(), around())
    }

    /** It goes when its supposed end comes, not at the next read planned. */
    @Test
    fun theLastProgrammeAroundWithoutEndGoesInTime() = test {
        import(programme((-50).minutes, null, "Last"))
        // Ten minutes before that end, so that the reads planned do not fall on it.
        clock.jump = 300.minutes
        val seen = mutableListOf<List<String?>>()
        backgroundScope.launch { guide.around(source, "7", "fr").collect { list -> seen += list.map { it.title } } }
        runCurrent()
        assertEquals(listOf(listOf<String?>("Last")), seen)

        advanceTimeBy(10.minutes + 1.seconds)
        assertEquals(emptyList(), seen.last())
    }

    @Test
    fun theProgrammesAroundAreShiftedAndInTheLanguage() = test {
        import(programme((-30).minutes, 30.minutes, "", StoredText("en", "News", null, null), StoredText("fr-BE", "Journal", null, null), StoredText("nl", null, "Avond", null)))
        guides.update(guideId, offsetMinutes = 120, refreshIntervalMs = 1L)
        sources.setOffset(source, -60)

        assertEquals(listOf(Triple("Journal", 30.minutes, 90.minutes)), around().map { it.told() })
        assertEquals("News", around(language = "de").single().title)
        assertEquals("News", around(language = "nl").single().title)
    }

    @Test
    fun theProgrammesAroundFollowTheTimeTheClockAndTheGuide() = test {
        val seen = mutableListOf<List<String?>>()
        backgroundScope.launch { guide.around(source, "7", "fr").collect { list -> seen += list.map { it.title } } }
        runCurrent()
        assertEquals(listOf(emptyList()), seen)

        import(programme((-30).minutes, 30.minutes, "Now"), programme(250.minutes, 260.minutes, "Later"), programme(24.hours, 25.hours, "Tomorrow"))
        runCurrent()
        assertEquals(listOf<String?>("Now"), seen.last())

        advanceTimeBy(31.minutes)
        assertEquals(listOf<String?>("Now", "Later"), seen.last())
        assertEquals(3, seen.size, "nothing is said again of what did not change")

        clock.jump = 24.hours
        advanceTimeBy(1.minutes)
        assertEquals(listOf<String?>("Tomorrow"), seen.last())
        clock.jump = Duration.ZERO
        advanceTimeBy(1.minutes)
        assertEquals(listOf<String?>("Now", "Later"), seen.last())
    }

    @Test
    fun theReadsGoThroughTheKeys() = test {
        import(programme((-30).minutes, 30.minutes, "Now"))
        driver.statements.clear()
        assertNotNull(onAir().current)
        assertEquals(1, around().size)

        val reads = driver.statements.filter { it.trimStart().startsWith("SELECT") }.distinct()
        assertEquals(4, reads.size)
        reads.forEach { sql ->
            val plan = driver.planOf(sql)
            assertTrue(plan.none { FULL_SCAN.containsMatchIn(it) }, "$sql\n$plan")
        }
    }
}
