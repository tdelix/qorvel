package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.GuideDay
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.profile.ChildSourceAnswers
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.Unlocked
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.profiles.ProfileCreation
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.tv.vault.clockGuard
import io.github.zimbrel.qorvel.ui.live.ItemAction
import io.github.zimbrel.qorvel.ui.live.ItemMenu
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.live.gesture
import io.github.zimbrel.qorvel.ui.live.ratingGate
import io.github.zimbrel.qorvel.ui.live.rememberWatched
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** What each profile sees and changes, and what its PIN shows, over a real list and a real guide. Fictive values only. */
class ViewersAppDataTest {
    private val now = Instant.parse("2026-12-23T19:47:00Z")
    private val reads = AtomicInteger()

    /** It moves at each read: the profile in use at first is the oldest one, and no two have the same age. */
    private val support = TestAppData(object : Clock { override fun now() = now + reads.incrementAndGet().milliseconds })
    private val data get() = support.data
    private val viewers get() = data.viewers
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(when (request.url.encodedPath) { "/g.xml" -> GUIDE; "/q.m3u" -> QUALITIES; "/m.m3u" -> MIXED; "/r.m3u" -> refreshed; else -> LIST }).build()
        }
        start()
    }
    private lateinit var sourceId: String

    /** What the list of [importRefreshed] holds as it is imported. */
    @Volatile private var refreshed = ""

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend () -> Unit) = runBlocking {
        withTimeout(60_000) {
            sourceId = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
            data.importer.await().import(sourceId)
            val guide = data.guides.await().add(server.url("/g.xml").toString())
            data.guides.await().link(sourceId, guide, GuideOrigin.MANUAL)
            data.guideImporter.await().import(guide)
            names(setOf("Alpha", "Mike"))
            body()
        }
    }

    /** Waits for the list to be of [expected]. */
    private suspend fun names(expected: Set<String>) {
        data.liveGroups().first { groups -> groups != null && groups.flatMap { it.channels }.map { it.name }.toSet() == expected }
    }

    private suspend fun channel(name: String): Channel = data.liveGroups().first { it != null }!!.flatMap { it.channels }.first { it.name == name }.channel

    private suspend fun found() = data.foundProgrammes(SearchQuery.of("evening")!!, "en", 10).let { it.onAir + it.past + it.coming }.map { it.title }.toSet()

    private suspend fun using() = checkNotNull(viewers.current.value).profile

    private suspend fun unlockAdults(): PinPass = assertNotNull(viewers.createPin(PIN).await()).also(viewers::showAdults)

    /** Adds a child's profile and uses it; its id. */
    private suspend fun child(): String {
        assertTrue(viewers.source.create("Child", PIN, null).await().isMade)
        val child = viewers.all.first().single { it.isChild }.id
        assertTrue(viewers.use(child).await())
        return child
    }

    /** With a list for each source, what a parent says of a child is dated: a time that is wrong is told as such, not as any failure. */
    @Test
    fun whyAChildIsNotCreatedUnderAWrongClockIsTold() = test {
        val database = data.database.await()
        val clock = Clock.System
        val guard = clockGuard(database, clock, Dispatchers.IO).also { it.observe(clock.now() + 1.days) }
        val answers = ChildSourceAnswers(database, clock, { data.overlayClock.await() }, { guard }, Dispatchers.IO, isListPerSource = true)
        val lit = Viewers(CoroutineScope(currentCoroutineContext()), Dispatchers.IO, clock, { Duration.ZERO }, Mutex(), warn = {}, answers = { answers }) { database }

        assertEquals(ProfileCreation.WRONG_CLOCK, lit.source.create("Child", PIN, null).await())
        assertEquals(1, lit.all.first().size)
        assertEquals(ProfileCreation.MADE, lit.source.create("Adult", null, null).await(), "nothing of it is dated")
        guard.observe(clock.now())
        assertEquals(ProfileCreation.MADE, lit.source.create("Child", PIN, null).await())
    }

    /** Another device may have told of it to a version that did not know of it: the row was kept, and no list made again. */
    @Test
    fun aRefusalKeptByAFormerVersionTakesTheListOfTheChildAwayBeforeAnyScreenReadsIt() = test {
        val child = child()
        names(setOf("Alpha", "Mike"))
        val database = data.database.await()
        suspend fun listOf(profile: String, of: AppData = data) = of.database.await().effectiveListQueries.selectLists(profile).executeAsList().single().list_id
        val former = assertNotNull(listOf(child))
        val source = database.sourceQueries.selectAll().executeAsList().first().id
        database.overlayFieldQueries.replace("child_sources/$child", "allowed/$source", null, 0, 1, 0, "parent", null, null)
        data.close()
        TestAppData(former = support).use { next -> assertNotEquals(former, listOf(child, next.data)) }
    }

    private suspend fun passOf(id: String, pin: Pin = PIN) = (viewers.pin(id).attempt(pin) as PinAttempt.Right).pass

    @Test
    fun theAdultChannelsShowNowhereBeforeThePinThenEverywhere() = test {
        assertTrue(data.hidesAdults().first())
        assertEquals(setOf("Evening News"), found())
        unlockAdults()
        names(setOf("Alpha", "Mike", "Zulu XXX"))
        for (grouping in ListGrouping.entries) {
            val list = data.effectiveList(grouping).first { it != null && it.groups.isNotEmpty() }!!
            assertTrue(list.channels.values.any { it.name == "Zulu XXX" }, "in $grouping")
        }
        assertEquals(setOf("Evening News", "Evening Secret"), found())
        assertFalse(data.hidesAdults().first())
    }

    @Test
    fun aHiddenAdultChannelIsNamedWithThePinAlone() = test {
        unlockAdults()
        names(setOf("Alpha", "Mike", "Zulu XXX"))
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.HideChannel(channel("Zulu XXX"))).await())
        assertEquals(listOf("Zulu XXX"), data.hiddenItems().first { it.isNotEmpty() }.map { it.name })
        viewers.hideAdults()
        assertEquals(emptyList(), data.hiddenItems().first())
    }

    /** What was looked for with them tells as much as they do. */
    @Test
    fun aSearchDoneWithTheAdultChannelsIsThereWithThePinAlone() = test {
        suspend fun shown(count: Int) = data.searchHistory().recent.first { it.size == count }
        data.searchHistory().add("evening")
        assertEquals(listOf("evening"), shown(1))
        unlockAdults()
        data.searchHistory().add("secret")
        assertEquals(listOf("secret", "evening"), shown(2))
        viewers.hideAdults()
        assertEquals(listOf("evening"), data.searchHistory().recent.first())
        // All of them, whatever is shown.
        data.searchHistory().clear()
        shown(0)
        viewers.showAdults(passOf(using().id))
        assertEquals(emptyList(), data.searchHistory().recent.first())
    }

    @Test
    fun eachProfileHasItsSearchesThatGoWithIt() = test {
        val first = using().id
        data.searchHistory().add("evening")
        data.searchHistory().recent.first { it.isNotEmpty() }
        assertTrue(viewers.source.create("Second", null, null).await().isMade)
        val second = viewers.all.first().single { it.id != first }.id
        assertTrue(viewers.use(second).await())
        assertEquals(emptyList(), data.searchHistory().recent.first())
        data.searchHistory().add("cartoons")
        data.searchHistory().recent.first { it.isNotEmpty() }
        assertTrue(viewers.use(first).await())
        assertEquals(listOf("evening"), data.searchHistory().recent.first())
        assertTrue(viewers.delete(second).await())
        val kept = data.database.await().deviceSettingQueries.selectBetween("search_history:", "search_history;").executeAsList().map { it.key }
        assertEquals(listOf("search_history:$first"), kept)
    }

    /** The warnings are the lines of the journal, which a crash report takes. */
    @Test
    fun whatCannotBeKeptOfASearchIsToldWithoutIt() = test {
        support.refuses = { "device_setting" in it }
        data.searchHistory().add("zebrafilm")
        data.searchHistory().remove("zebrafilm")
        fun warned() = synchronized(support.warnings) { support.warnings.toList() }
        while (warned().count { "search history" in it } < 2) delay(10)
        assertEquals(emptyList(), data.searchHistory().recent.first())
        support.refuses = { false }
        assertTrue(warned().none { "zebrafilm" in it }, "${warned()}")
    }

    /** What a screen that stays holds: neither the name nor the number of channels is left for the time the list is read again. */
    @Test
    fun hidingThemAgainEmptiesAListThatIsFollowedBeforeItIsReadAgain() = test {
        unlockAdults()
        val seen = CopyOnWriteArrayList<Set<String>?>()
        kotlinx.coroutines.coroutineScope {
            val following = launch { data.liveGroups().collect { groups -> seen += groups?.flatMap { it.channels }?.map { it.name }?.toSet() } }
            while (seen.lastOrNull()?.contains("Zulu XXX") != true) delay(10)
            val before = seen.size
            viewers.hideAdults()
            while (seen.lastOrNull() != setOf("Alpha", "Mike")) delay(10)
            assertNull(seen[before], "nothing of the list before")
            following.cancel()
        }
    }

    @Test
    fun aChildIsShownNoAdultChannelEvenWithItsPin() = test {
        val child = child()
        viewers.showAdults(passOf(child))
        assertNull(viewers.current.value?.adults)
        names(setOf("Alpha", "Mike"))
        assertEquals(setOf("Evening News"), found())
    }

    @Test
    fun thePinOfAnotherProfileShowsNothing() = test {
        val first = using().id
        assertNotNull(viewers.createPin(PIN).await())
        assertTrue(viewers.source.create("Second", null, null).await().isMade)
        val second = viewers.all.first().single { it.id != first }.id
        assertTrue(viewers.use(second).await())
        viewers.showAdults(passOf(first))
        assertNull(viewers.current.value?.adults)
    }

    @Test
    fun anotherProfileFindsThemHiddenAndSoDoesTheOneThatComesBack() = test {
        val first = using().id
        unlockAdults()
        assertTrue(viewers.source.create("Second", null, null).await().isMade)
        assertNotNull(viewers.current.value?.adults, "another change of the profiles leaves them as they are")
        val second = viewers.all.first().single { it.id != first }.id
        assertTrue(viewers.use(second).await())
        assertNull(viewers.current.value?.adults)
        assertTrue(viewers.use(first).await())
        assertNull(viewers.current.value?.adults)
    }

    @Test
    fun aChangeOfProfileThatFailsHidesThemToo() = test {
        unlockAdults()
        assertFalse(viewers.use("gone").await())
        assertNull(viewers.current.value?.adults)
    }

    @Test
    fun aChildsProfileIsLeftWithItsPinAlone() = test {
        val adult = using().id
        val child = child()
        assertFalse(viewers.use(adult).await())
        assertEquals(child, using().id)
        assertFalse(viewers.source.rename(adult, "Other", null).await())
        assertFalse(viewers.delete(child).await())
        assertTrue(viewers.use(adult, passOf(child)).await())
        assertEquals(adult, using().id)
    }

    /** As the merge of what another device says leaves the database. */
    private suspend fun deletedElsewhere(id: String, leavesNobody: Boolean) = data.database.await().let { database ->
        database.transaction {
            if (leavesNobody) database.deviceSettingQueries.replace("profile_in_use", "@choose", now.toEpochMilliseconds())
            database.profileQueries.deleteById(id)
        }
    }

    @Test
    fun aChildsProfileDeletedElsewhereIsLeftAtOnceForNobodyUntilOneIsChosen() = test {
        val adult = using().id
        val child = child()
        deletedElsewhere(child, leavesNobody = true)
        viewers.nobody.first { it != null }
        assertNull(viewers.current.first { it == null })
        assertTrue(viewers.use(adult).await())
        assertNull(viewers.nobody.value)
        assertEquals(adult, using().id)
    }

    @Test
    fun anAdultsProfileDeletedElsewhereIsLeftAtOnceForTheOldestOneItsAdultChannelsHidden() = test {
        val first = using().id
        assertTrue(viewers.source.create("Second", null, null).await().isMade)
        val second = viewers.all.first().single { it.id != first }.id
        assertTrue(viewers.use(second).await())
        unlockAdults()
        deletedElsewhere(second, leavesNobody = false)
        assertEquals(first, viewers.current.first { it?.profile?.id != second }?.profile?.id)
        assertNull(viewers.current.value?.adults)
        assertNull(viewers.nobody.value)
    }

    @Test
    fun aWrongPinOpensNothingAndCostsAWaitInTheEnd() = test {
        assertNotNull(viewers.createPin(PIN).await())
        val pin = viewers.pin(using().id)
        repeat(5) { assertTrue(pin.attempt(OTHER_PIN) is PinAttempt.Wrong) }
        assertTrue(pin.attempt(PIN) is PinAttempt.Waiting, "the right one waits too")
        assertTrue(pin.waitLeft().isPositive())
    }

    /** The PIN is there: to say that it is not would have it asked for again, and refused. */
    @Test
    fun aPinCreatedCountsThoughTheProfileCannotBeReadAgain() = test {
        val pin = viewers.pin(using().id)
        assertFalse(pin.waitLeft().isPositive())
        val isWritten = AtomicBoolean()
        support.refuses = { sql ->
            if ("SET pin_hash = ?" in sql) isWritten.set(true)
            isWritten.get() && "AS has_pin" in sql
        }
        val pass = viewers.createPin(PIN).await()
        support.refuses = { false }
        assertTrue(isWritten.get())
        assertNotNull(pass)
        assertTrue(pin.attempt(PIN) is PinAttempt.Right)
    }

    @Test
    fun theLastProfileOfAnAdultStays() = test {
        assertFalse(viewers.delete(using().id).await())
        assertEquals(1, viewers.all.first().size)
    }

    @Test
    fun aRatingCapNeedsAPinAndIsKnownAtOnce() = test {
        val id = using().id
        assertFalse(viewers.source.cap(id, 12, null).await())
        val pass = assertNotNull(viewers.createPin(PIN).await())
        assertTrue(viewers.source.cap(id, 12, null).await())
        assertEquals(12, using().ratingCap)
        assertFalse(viewers.source.cap(id, null, null).await(), "not taken away without the PIN")
        assertTrue(viewers.source.cap(id, null, pass).await())
        assertNull(using().ratingCap)
    }

    /** Set by a parent from another device, it is not to wait for the next launch; whoever watches and what the PIN showed stay as they are. */
    @Test
    fun aRatingCapSetElsewhereIsHeldToAtOnce() = test {
        val id = using().id
        unlockAdults()
        val adults = assertNotNull(viewers.current.value?.adults)
        for (cap in listOf(16, 12, 18, null)) {
            data.database.await().profileQueries.setRatingCap(cap?.toLong(), now.toEpochMilliseconds(), id)
            viewers.current.first { it?.profile?.ratingCap == cap }
            assertEquals(id, using().id)
            assertEquals(adults, viewers.current.value?.adults)
        }
    }

    /** A parent gives it one on another device: it is asked for here from then on, and not from the next launch. */
    @Test
    fun aPinSetElsewhereIsAskedForAtOnce() = test {
        val id = using().id
        data.database.await().profileQueries.setPin(ByteArray(32), ByteArray(16), now.toEpochMilliseconds(), id)
        assertEquals(id, viewers.current.first { it?.profile?.hasPin == true }?.profile?.id)
    }

    @Test
    fun aProfileThatBecomesAChildsElsewhereIsOneAtOnceAndItsAdultChannelsAreHidden() = test {
        val id = using().id
        unlockAdults()
        val profiles = data.database.await().profileQueries
        val was = profiles.selectById(id).executeAsOne()
        profiles.receive(
            was.name, true, was.rating_cap, was.ui_language, was.audio_languages, was.subtitle_languages, was.accent, was.background, was.created_at, now.toEpochMilliseconds(), id,
        )
        assertNull(viewers.current.first { it?.profile?.isChild == true }?.adults)
    }

    /** The database may be locked just then: nothing says it again, and what is not known may be a parent's. */
    @Test
    fun aRatingCapThatCannotBeReadIsTriedAgainAndTheLowestHoldsMeanwhile() = test {
        val id = using().id
        unlockAdults()
        suspend fun capElsewhere(years: Long) = data.database.await().profileQueries.setRatingCap(years, now.toEpochMilliseconds(), id)
        support.refuses = { sql -> "AS has_pin" in sql }
        capElsewhere(12)
        delay(100)
        support.refuses = { false }
        withTimeout(5.seconds) { viewers.current.first { it?.profile?.ratingCap == 12 } }

        support.refuses = { sql -> "AS has_pin" in sql }
        capElsewhere(16)
        // What plays is not stopped for a database that is held for a moment.
        delay(3.seconds)
        assertEquals(12, using().ratingCap)
        withTimeout(10.seconds) { viewers.current.first { it?.profile?.ratingCap == 0 } }
        assertEquals(id, using().id)
        support.refuses = { false }
        withTimeout(10.seconds) { viewers.current.first { it?.profile?.ratingCap == 16 } }
    }

    @Test
    fun whatIsRatedIsWhatTheGuideSaysOfNow() = test {
        assertEquals(16, data.rated(channel("Alpha"), start = null).first { it.start != null }.age)
        unlockAdults()
        names(setOf("Alpha", "Mike", "Zulu XXX"))
        assertTrue(data.rated(channel("Zulu XXX"), start = null).first { it.start != null }.isAbove(18), "an adult channel without a rating is above any cap")
    }

    /** Six days later as on the day itself. */
    @Test
    fun aProgrammeOfSixDaysAgoIsReplayedByAChildUnderTheCapAlone() = test {
        val (lima, _) = importRefreshed("Lima", "tvg-id=\"old.invalid\" catchup=\"default\" catchup-days=\"7\" catchup-source=\"http://s.invalid/{utc}\" group-title=\"News\",Lima")
        val child = child()
        names(setOf("Alpha", "Mike", "Lima"))
        data.database.await().profileQueries.setRatingCap(12, now.toEpochMilliseconds(), child)
        viewers.current.first { it?.profile?.ratingCap == 12 }

        val day = GuideDay(Instant.parse("2026-12-17T00:00:00Z"), Instant.parse("2026-12-18T00:00:00Z"))
        val (film, cartoon) = data.programmesOn(lima, flowOf(day), "en").first().programmes
        assertEquals(listOf<String?>("Old Film", "Old Cartoon"), listOf(film.title, cartoon.title))
        val gate = assertNotNull(data.ratingGate())
        suspend fun blocked(programme: ListedProgramme) = gate.of(lima, LiveReplay(ReplaySlot(programme.start, programme.stop), programme.title)).first()
        assertEquals(16, blocked(film)?.age)
        assertNull(blocked(cartoon))
    }

    /** The line of two qualities, the second of which alone has a guide. */
    private suspend fun qualities(): Channel {
        val source = data.sources.await().add("Qualities", null, SourceSecrets.M3u(server.url("/q.m3u").toString()))
        data.importer.await().import(source)
        val guide = data.guides.await().plans().single().id
        data.guides.await().link(source, guide, GuideOrigin.MANUAL)
        data.guideImporter.await().import(guide)
        names(setOf("Alpha", "Mike", "Kilo"))
        val kilo = channel("Kilo")
        assertEquals("Kilo HD", data.channels.await().names(source).single { it.key == kilo.key }.name)
        data.effectiveLists.await().follow(using().id).first { it?.get(ListGrouping.PROVIDER)?.channels?.get(kilo)?.guideFrom != null }
        return kilo
    }

    /** Its first quality has no guide of its own. Hidden while it plays, it plays on, and is rated all the same. */
    @Test
    fun aLineIsRatedByTheGuideOfTheQualityThatHasOneWhateverTheScreenShown() = test {
        val kilo = qualities()
        val told = CopyOnWriteArrayList<Int?>()
        coroutineScope {
            val following = launch { data.rated(kilo, start = null).collect { told += it.age } }
            while (told.isEmpty()) delay(20)
            assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.HideChannel(kilo)).await())
            names(setOf("Alpha", "Mike"))
            delay(300)
            following.cancel()
        }
        assertEquals(listOf<Int?>(16), told.toList())
    }

    /** Its own channel is an ordinary one: what stays over the other apps goes by the line. */
    @Test
    fun aLineIsForAdultsOnceOneOfItsQualitiesIs() = test {
        val source = data.sources.await().add("Mixed", null, SourceSecrets.M3u(server.url("/m.m3u").toString()))
        data.importer.await().import(source)
        names(setOf("Alpha", "Mike"))
        unlockAdults()
        names(setOf("Alpha", "Mike", "Zulu XXX", "Lima"))
        val lima = channel("Lima")
        assertEquals(2, data.effectiveLists.await().follow(using().id, viewers.current.value!!.adults).first { it != null }!!.getValue(ListGrouping.PROVIDER).channels.getValue(lima).variants.size)
        assertTrue(data.rated(lima, start = null).first().isOnAdultChannel, "a programme without a rating is asked the PIN for")
        assertTrue(data.isAdult(lima).first())
        assertFalse(data.isAdult(channel("Mike")).first())
    }

    private val adults get() = viewers.current.value!!.adults

    /** Imports a list of these [channels], each with what tells its group and its guide; the channel called [name], and what imports it again. */
    private suspend fun importRefreshed(name: String, vararg channels: String): Pair<Channel, suspend (List<String>) -> Unit> {
        fun listOf(channels: List<String>) = "#EXTM3U\n" + channels.joinToString("") { "#EXTINF:-1 $it\nhttp://s.invalid/${it.substringAfter(',').replace(' ', '-')}\n" }
        refreshed = listOf(channels.toList())
        val source = data.sources.await().add("Refreshed", null, SourceSecrets.M3u(server.url("/r.m3u").toString()))
        data.importer.await().import(source)
        val guide = data.guides.await().plans().single().id
        data.guides.await().link(source, guide, GuideOrigin.MANUAL)
        data.guideImporter.await().import(guide)
        return Channel(source, data.channels.await().names(source).single { it.name == name }.key) to { others ->
            refreshed = listOf(others)
            data.importer.await().import(source)
        }
    }

    /** Waits until the line of [channel] is led by another of its [count] qualities. */
    private suspend fun leadsNoMore(channel: Channel, count: Int) {
        data.effectiveLists.await().follow(using().id, adults).first { lists ->
            lists?.get(ListGrouping.PROVIDER)?.channels.orEmpty().any { (lead, its) -> lead != channel && its.variants.size == count && its.variants.any { it.channel == channel } }
        }
    }

    /** Waits for the channels watched last, as the list and the guide have them, to be [expected]. */
    private suspend fun recent(vararg expected: Channel) {
        data.groupsWithRecent(ListGrouping.PROVIDER).first { groups -> groups?.firstOrNull { it.key == RECENT }?.channels.orEmpty().map { it.channel } == expected.toList() && groups != null }
        data.listWithRecent(ListGrouping.PROVIDER).first { list -> list?.groups?.firstOrNull { it.key == RECENT }?.channels.orEmpty() == expected.toList() && list != null }
    }

    @Test
    fun theChannelsWatchedLastAreAGroupOfTheirOwnThatOneIsTakenOutOfUntilItIsWatchedAgain() = test {
        val alpha = channel("Alpha")
        val mike = channel("Mike")
        val id = using().id
        recent()
        data.watched(id, alpha, 5.seconds).join()
        data.watched(id, mike, 5.seconds).join()
        data.readRecentAgain()
        recent(mike, alpha)
        assertEquals(RECENT, data.groupsWithRecent(ListGrouping.COUNTRY).first { it != null }!!.first().key)
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.AddFavourite(alpha)).await())
        data.groupsWithRecent(ListGrouping.COUNTRY).first { groups -> groups?.take(2)?.map { it.key } == listOf(OrderContainer.Favourites.encode(), RECENT) }
        assertTrue(data.liveGroups().first { it != null }!!.none { it.key == RECENT }, "nor is it where a channel is looked for")

        val take = OrganizeGesture.RemoveFromRecent(setOf(mike))
        assertEquals(GestureEnd.Done, data.organize(take).await())
        recent(alpha)
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.Undo(take)).await())
        recent(mike, alpha)
        assertEquals(GestureEnd.Done, data.organize(take).await())
        recent(alpha)
        data.watchedAgain(id, mike).join()
        recent(mike, alpha)
        assertEquals(GestureEnd.Done, data.organize(take).await())
        data.clearRecent().await()
        recent()
        data.watched(id, mike, 5.seconds).join()
        data.readRecentAgain()
        recent(mike)
    }

    /** What the app watches of what plays: seconds pass before a channel counts. */
    @Test
    fun aChannelTakenOutOfThemComesBackOnceItPlaysForAWhile() = test {
        val alpha = channel("Alpha")
        val id = using().id
        data.watched(id, alpha, 5.seconds).join()
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.RemoveFromRecent(setOf(alpha))).await())
        recent()
        coroutineScope {
            val session = LiveSession(this, FakePlaybackEngine<Any>(), MutableStateFlow(listOf(alpha)), alpha) { PlaybackItem("http://stream.invalid/live") }
            session.start()
            val watching = launch { data.rememberWatched(flowOf(session), flowOf(alpha)) }
            recent(alpha)
            watching.cancel()
            session.close()
            coroutineContext.cancelChildren()
        }
    }

    /** With one list of all the sources: what is shown beside it reads other tables than that list. */
    @Test
    fun aSourceRefusedToAChildIsNeitherInItsRecentChannelsNorInWhatWasRenamedNorInItsReminders() = test {
        val (lima, import) = importRefreshed("Lima", "group-title=\"News\",Lima", "tvg-id=\"alpha.invalid\" group-title=\"News\",Oscar")
        val refused = lima.sourceId
        val child = child()
        names(setOf("Alpha", "Mike", "Lima", "Oscar"))
        listOf(channel("Alpha"), channel("Oscar")).forEach {
            data.watched(child, it, 5.seconds).join()
            assertEquals(ReminderEnd.DONE, data.remind(it, LATER).await())
        }
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.AddFavourite(lima)).await())
        import(listOf("group-title=\"News\",Lima HD", "tvg-id=\"alpha.invalid\" group-title=\"News\",Oscar"))
        data.renames().first { !it.isNullOrEmpty() }

        /** The sources of what the groups, the list, the renamed channels and the reminders show. */
        suspend fun AppData.told(): List<Set<String>> = listOf(
            groupsWithRecent(ListGrouping.PROVIDER).first { groups -> groups?.any { it.key == RECENT } == true }!!.flatMap { it.channels }.map { it.channel },
            listWithRecent(ListGrouping.PROVIDER).first { list -> list?.groups?.any { it.key == RECENT } == true }!!.let { list -> list.channels.keys + list.groups.flatMap { it.channels } },
            renames().first { it != null }!!.flatMap { listOf(it.gone, it.new) }.map { it as Channel },
            reminders("en").first().map { it.channel },
        ).map { channels -> channels.map { it.sourceId }.toSet() }
        val both = setOf(sourceId, refused)
        assertEquals(listOf(both, both, setOf(refused), both), data.told())

        data.database.await().overlayFieldQueries.replace("child_sources/$child", "allowed/$refused", null, 0, 1, 0, "parent", null, null)
        data.close()
        TestAppData(support.clock, former = support).use { next ->
            assertEquals(child, next.data.profileId())
            assertEquals(listOf(setOf(sourceId), setOf(sourceId), emptySet(), setOf(sourceId)), next.data.told())
        }
    }

    /** A favourite its provider renamed: what it had is proposed for the new name, for every profile, so that a child gives its PIN. */
    @Test
    fun whatAFavouriteHadGoesToItsNewNameOnceItIsConfirmed() = test {
        assertEquals(emptyList(), data.renames().first { it != null })
        val (lima, import) = importRefreshed("Lima", "group-title=\"News\",Lima", "group-title=\"News\",Oscar")
        names(setOf("Alpha", "Mike", "Lima", "Oscar"))
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.AddFavourite(lima)).await())
        import(listOf("group-title=\"News\",Lima HD", "group-title=\"News\",Oscar"))
        val proposal = data.renames().first { !it.isNullOrEmpty() }!!.single()
        assertEquals(Triple<Any, String, String>(lima, "Lima", "Lima HD"), Triple(proposal.gone, proposal.goneName, proposal.newName))
        val main = using().id
        val take = OrganizeGesture.TakeRenamed(proposal.gone, proposal.new)
        val child = child()
        assertEquals(GestureEnd.Locked, data.organize(take).await())
        assertEquals(GestureEnd.Done, data.organize(Unlocked(take, passOf(child))).await())
        assertEquals(emptyList(), data.renames().first { it?.isEmpty() == true })
        assertTrue(viewers.use(main, passOf(child)).await())
        data.liveGroups().first { groups -> groups?.firstOrNull { it.key == OrderContainer.Favourites.encode() }?.channels?.singleOrNull()?.channel == proposal.new }
    }

    @Test
    fun aNewNameThatIsRefusedIsNotProposedAgain() = test {
        val (lima, import) = importRefreshed("Lima", "group-title=\"News\",Lima", "group-title=\"News\",Oscar")
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.AddFavourite(lima)).await())
        import(listOf("group-title=\"News\",Lima HD", "group-title=\"News\",Oscar"))
        val proposal = data.renames().first { !it.isNullOrEmpty() }!!.single()
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.RefuseRenamed(proposal.gone, proposal.new)).await())
        data.renames().first { it?.isEmpty() == true }
    }

    /** The list was refreshed, and has a better quality since: that which plays leads its line no more, and is an ordinary one by itself. */
    @Test
    fun aQualityStaysForAdultsOnceAnotherOneLeadsItsLine() = test {
        unlockAdults()
        val before = arrayOf("group-title=\"News\",Lima HD", "group-title=\"Adult XXX\",Lima SD")
        val (lima, import) = importRefreshed("Lima HD", *before)
        names(setOf("Alpha", "Mike", "Zulu XXX", "Lima"))
        assertEquals(lima, channel("Lima"))
        val told = CopyOnWriteArrayList<Boolean>()
        lateinit var hide: OrganizeGesture.HideChannel<Channel>
        coroutineScope {
            val following = launch { data.isAdult(lima).collect { told += it } }
            while (told.isEmpty()) delay(20)
            import(listOf("group-title=\"News\",Lima 4K", *before))
            leadsNoMore(lima, count = 3)
            hide = OrganizeGesture.HideChannel(channel("Lima"))
            assertEquals(GestureEnd.Done, data.organize(hide).await())
            names(setOf("Alpha", "Mike", "Zulu XXX"))
            delay(300)
            following.cancel()
        }
        assertEquals(listOf(true), told.toList(), "as it plays, hidden or not")
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.Undo(hide)).await())
        names(setOf("Alpha", "Mike", "Zulu XXX", "Lima"))
        assertTrue(data.isAdult(lima).first(), "as it is opened again")
        assertTrue(data.rated(lima, start = null).first { !it.isAwaited }.isAbove(18))
    }

    /** Its line left the lists while it played: what opens it again, once the app is back, still knows what it was. Alone in the list, it is ordinary. */
    @Test
    fun aQualityOfAnAdultLineHiddenWhileItPlaysIsStillOneAsItIsOpenedAgainUntilItIsSetAlone() = test {
        unlockAdults()
        val (lima, _) = importRefreshed("Lima HD", "group-title=\"News\",Lima HD", "group-title=\"Adult XXX\",Lima SD")
        names(setOf("Alpha", "Mike", "Zulu XXX", "Lima"))
        assertTrue(data.isAdult(lima).first(), "as it plays")
        val hide = OrganizeGesture.HideChannel(lima)
        assertEquals(GestureEnd.Done, data.organize(hide).await())
        names(setOf("Alpha", "Mike", "Zulu XXX"))
        viewers.hideAdults()
        names(setOf("Alpha", "Mike"))
        assertTrue(data.isAdult(lima).first(), "opened again")
        assertTrue(data.rated(lima, start = null).first { !it.isAwaited }.isAbove(18), "for a cap too")
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.Undo(hide)).await())
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.SetAlone(lima, isAlone = true)).await())
        names(setOf("Alpha", "Mike", "Lima"))
        assertFalse(data.isAdult(lima).first(), "alone in the list")
    }

    /** The line it came into is left out of the list with the other adult ones: nothing there tells what it is. */
    @Test
    fun aQualityWhoseLineBecameAnAdultOneIsAboveTheCapWhileTheAdultChannelsAreHidden() = test {
        val (lima, import) = importRefreshed("Lima HD", "group-title=\"News\",Lima HD")
        names(setOf("Alpha", "Mike", "Lima"))
        assertFalse(data.rated(lima, start = null).first { !it.isAwaited }.isAbove(18))
        import(listOf("group-title=\"Adult XXX\",Lima 4K", "group-title=\"News\",Lima HD"))
        names(setOf("Alpha", "Mike"))
        assertTrue(data.rated(lima, start = null).first { !it.isAwaited }.isAbove(18))
        assertTrue(data.isAdult(lima).first())
    }

    /** The guide is that of another of its qualities, before and after. */
    @Test
    fun aQualityKeepsTheRatingOfItsLineOnceAnotherOneLeadsIt() = test {
        val before = arrayOf("group-title=\"News\",Kilo HD", "tvg-id=\"alpha.invalid\" group-title=\"News\",Kilo SD")
        val (kilo, import) = importRefreshed("Kilo HD", *before)
        names(setOf("Alpha", "Mike", "Kilo"))
        assertEquals(kilo, channel("Kilo"))
        assertEquals(16, data.rated(kilo, start = null).first { it.start != null }.age)
        import(listOf("group-title=\"News\",Kilo 4K", *before))
        leadsNoMore(kilo, count = 3)
        assertEquals(16, withTimeoutOrNull(5_000) { data.rated(kilo, start = null).first { it.start != null } }?.age)
    }

    @Test
    fun aLineShowsTheProgrammesOfTheQualityThatHasAGuideInTheListAloneToo() = test {
        val kilo = qualities()
        coroutineScope {
            val list = launch { data.liveGroups().collect {} }
            assertEquals("Evening News", withTimeoutOrNull(5_000) { data.onAir(kilo, "en").first { it.current != null } }?.current?.title)
            assertEquals(listOf("Evening News"), withTimeoutOrNull(5_000) { data.programmes(kilo, "en").first { it.isNotEmpty() } }?.map { it.title })
            list.cancel()
        }
    }

    @Test
    fun aProfileHidesForItselfAndTakesItBack() = test {
        val first = using().id
        val hide = OrganizeGesture.HideChannel(channel("Mike"))
        assertEquals(GestureEnd.Done, data.organize(hide).await())
        names(setOf("Alpha"))
        assertTrue(viewers.source.create("Second", null, null).await().isMade)
        assertTrue(viewers.use(viewers.all.first().single { it.id != first }.id).await())
        names(setOf("Alpha", "Mike"))
        assertTrue(viewers.use(first).await())
        names(setOf("Alpha"))
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.Undo(hide)).await())
        names(setOf("Alpha", "Mike"))
    }

    @Test
    fun aGroupOfTheViewerShowsWhileItIsEmptyAndComesBackOnceDeleted() = test {
        val made = data.organize(Given(OrganizeGesture.NewGroup(null), "Mine")).await() as GestureEnd.GroupMade
        suspend fun mine() = data.liveGroups().first { groups -> groups != null && groups.any { OrderContainer.decode(it.key) is PersonalGroup } }!!.single { it.key == made.group }
        assertEquals("Mine" to emptyList(), mine().let { it.name to it.channels })
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.AddToGroup(made.group, channel("Mike"))).await())
        data.liveGroups().first { groups -> groups?.firstOrNull { it.key == made.group }?.channels?.map { it.name } == listOf("Mike") }
        val delete = OrganizeGesture.DeleteGroup(made.group)
        assertEquals(GestureEnd.Done, data.organize(delete).await())
        data.liveGroups().first { groups -> groups != null && groups.none { it.key == made.group } }
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.Undo(delete)).await())
        assertEquals("Mine", mine().name)
    }

    /** In the ranking of the provider, where the groups are its own. */
    @Test
    fun aGroupOfTheProviderIsRenamedAndHiddenAndComesBack() = test {
        suspend fun groups(expected: Set<String?>) = data.liveGroups(ListGrouping.PROVIDER).first { groups -> groups?.map { it.name }?.toSet() == expected }!!
        val news = ItemMenu(groups(setOf("Sport", "News")).single { it.name == "News" })
        assertEquals(GestureEnd.Done, data.organize(Given(news.gesture(ItemAction.RENAME) as OrganizeGesture.Asking<Channel>, "Mine")).await())
        groups(setOf("Sport", "Mine"))
        val hide = news.gesture(ItemAction.HIDE_GROUP) as OrganizeGesture.Undoable<Channel>
        assertEquals(GestureEnd.Done, data.organize(hide).await())
        groups(setOf("Sport"))
        assertEquals(GestureEnd.Done, data.organize(OrganizeGesture.Undo(hide)).await())
        groups(setOf("Sport", "Mine"))
    }

    @Test
    fun aNameGivenIsShownAndTheOneOfTheProviderComesBack() = test {
        val alpha = channel("Alpha")
        assertEquals(GestureEnd.Done, data.organize(Given(OrganizeGesture.RenameChannel(alpha), "Mine")).await())
        names(setOf("Mine", "Mike"))
        assertEquals("Mine" to "Alpha", data.correctionsOf(alpha)?.let { it.name to it.deliveredName })
        assertEquals(GestureEnd.Done, data.organize(Given(OrganizeGesture.RenameChannel(alpha), null)).await())
        names(setOf("Alpha", "Mike"))
    }

    @Test
    fun aLogoGivenIsShownAtOnceAndTheOneOfTheProviderComesBack() = test {
        val alpha = channel("Alpha")
        names(setOf("Alpha", "Mike"))
        val scope = CoroutineScope(Dispatchers.Default)
        val list = scope.launch { data.liveGroups().collect { } }
        try {
            val delivered = data.logoUrl(alpha)
            data.logoChanges.first { it > 0 }
            val before = data.logoChanges.value
            assertEquals(GestureEnd.Done, data.organize(Given(OrganizeGesture.ChangeLogo(alpha), LOGO)).await())
            assertEquals(LOGO, data.logoUrl(alpha))
            withTimeout(5.seconds) { data.logoChanges.first { it > before } }
            assertEquals(LOGO, data.correctionsOf(alpha)?.logoUrl)
            assertEquals(GestureEnd.Done, data.organize(Given(OrganizeGesture.ChangeLogo(alpha), null)).await())
            assertEquals(delivered, data.logoUrl(alpha))
        } finally {
            list.cancel()
        }
    }

    @Test
    fun aChildHidesFreelyButShowsAgainWithItsPinAlone() = test {
        val child = child()
        val hide = OrganizeGesture.HideChannel(channel("Mike"))
        assertEquals(GestureEnd.Done, data.organize(hide).await())
        names(setOf("Alpha"))
        val undo = OrganizeGesture.Undo(hide)
        assertEquals(GestureEnd.Locked, data.organize(undo).await())
        assertEquals(GestureEnd.Done, data.organize(Unlocked(undo, passOf(child))).await())
        names(setOf("Alpha", "Mike"))
    }

    private companion object {
        val RECENT = OrderContainer.Recent.encode()
        const val LOGO = "https://pictures.example.invalid/alpha.png"
        val PIN = Pin.of("1379")!!
        val OTHER_PIN = Pin.of("8642")!!
        val LIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="alpha.invalid" group-title="Sport",Alpha
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/2
            #EXTINF:-1 tvg-id="night.invalid" group-title="Adult XXX",Zulu XXX
            http://s.invalid/3
        """.trimIndent() + "\n"
        val QUALITIES = """
            #EXTM3U
            #EXTINF:-1 group-title="News",Kilo HD
            http://s.invalid/4
            #EXTINF:-1 tvg-id="alpha.invalid" group-title="News",Kilo SD
            http://s.invalid/5
        """.trimIndent() + "\n"
        val MIXED = """
            #EXTM3U
            #EXTINF:-1 group-title="News",Lima HD
            http://s.invalid/6
            #EXTINF:-1 group-title="Adult XXX",Lima SD
            http://s.invalid/7
        """.trimIndent() + "\n"
        val LATER = ListedProgramme(Instant.parse("2026-12-23T22:00:00Z"), Instant.parse("2026-12-23T23:00:00Z"), "Late Film")
        val GUIDE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="alpha.invalid"><display-name>Alpha</display-name></channel>
              <channel id="night.invalid"><display-name>Night</display-name></channel>
              <programme start="20261223193000 +0000" stop="20261223203000 +0000" channel="alpha.invalid"><title>Evening News</title><rating system="CSA"><value>-16</value></rating></programme>
              <channel id="old.invalid"><display-name>Old</display-name></channel>
              <programme start="20261217200000 +0000" stop="20261217210000 +0000" channel="old.invalid"><title>Old Film</title><rating system="CSA"><value>-16</value></rating></programme>
              <programme start="20261217210000 +0000" stop="20261217220000 +0000" channel="old.invalid"><title>Old Cartoon</title><rating system="CSA"><value>-10</value></rating></programme>
              <programme start="20261223193000 +0000" stop="20261223223000 +0000" channel="night.invalid"><title>Evening Secret</title></programme>
            </tv>
        """.trimIndent()
    }
}
