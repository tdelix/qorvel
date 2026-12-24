package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.StoredGuideChannel
import io.github.zimbrel.qorvel.core.epg.StoredProgramme
import io.github.zimbrel.qorvel.core.epg.StoredText
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The reminders of a profile, and what they become when the guide changes. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReminderStoreTest {

    private val driver = inMemoryDriver()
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
    private val reminders = ReminderStore(database, clock, buildTime = FIXED_INSTANT - 1.days, io)
    private val household by lazy {
        val hlc = HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io))
        OverlayEditor(database, vault, hlc, io).household
    }
    private val profile = ProfileStore(database, clock).apply { ensureDefault() }.current().id

    private lateinit var source: String
    private lateinit var guideId: String

    @AfterTest
    fun closeDriver() = driver.close()

    /** Channels `one` and `two`, of which the first alone is in the guide, with a film from 20 to 22 hours and what is around it. */
    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(
            source, channels = listOf("one", "two").map { ReadChannel(key = it, name = "Channel $it", tvgId = "$it.fr", stream = StreamRef.ProviderId(it)) },
        )
        guideId = guides.add("http://example.invalid/guide.xml")
        guides.link(source, guideId, GuideOrigin.MANUAL)
        import(NEWS, FILM, TALK)
        body()
    }

    private class Aired(val start: Duration, val stop: Duration?, vararg val titles: Pair<String, String>)

    private suspend fun import(vararg programmes: Aired) {
        val staged = GuideImport(guideId, database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher, offsetMinutes = 0)
        content.stageChannels(staged, listOf(StoredGuideChannel("one.fr", "one")))
        val id = content.channelIds(staged).getValue("one.fr")
        fun at(time: Duration) = (FIXED_INSTANT + time).toEpochMilliseconds()
        content.stageProgrammes(
            staged,
            programmes.map { StagedProgramme(id, StoredProgramme(at(it.start), it.stop?.let(::at), null, null, it.titles.map { (lang, title) -> StoredText(lang, title, null, null) })) },
        )
        assertTrue(matches.putInPlace(staged, emptyMap(), anyway = true) { content.swap(staged, clock.now(), Validators.NONE) } is GuideSwap.Done)
    }

    private fun listed(from: Duration, to: Duration, title: String?) = ListedProgramme(FIXED_INSTANT + from, FIXED_INSTANT + to, title)

    private suspend fun remind(from: Duration = 10.hours, to: Duration = 12.hours, title: String? = "The Film", key: String = "one", profile: String = this@ReminderStoreTest.profile) =
        reminders.add(profile, Channel(source, key), listed(from, to, title))

    private suspend fun all(profile: String = this@ReminderStoreTest.profile, language: String = "en") = reminders.follow(profile, language).first()

    private fun ShownReminder.told() = "$state $title ${(start - FIXED_INSTANT).inWholeMinutes}-${(stop - FIXED_INSTANT).inWholeMinutes}"

    @Test
    fun aReminderIsKeptAsItWasSetUntilItIsTakenOff() = test {
        assertEquals(ReminderEnd.DONE, remind())
        assertEquals(ReminderEnd.DONE, remind(13.hours, 14.hours, "Talk"))
        assertEquals(ReminderEnd.DONE to 2, remind() to all().size, "once for a programme")

        val (film, talk) = all()
        assertEquals(listOf("KEPT The Film 600-720", "KEPT Talk 780-840"), listOf(film, talk).map { it.told() })
        assertEquals(Triple(Channel(source, "one"), FIXED_INSTANT + 10.hours, "The Film"), Triple(film.channel, film.wantedStart, film.wantedTitle))

        reminders.remove(profile, film.id)
        assertEquals(listOf(talk), all())
    }

    /** Even of a programme the guide has no more, which nothing could set again. */
    @Test
    fun aReminderTakenOffComesBackAsItWas() = test {
        remind()
        remind(key = "two")
        import(NEWS, TALK)
        val before = all()
        assertEquals(setOf("GONE The Film 600-720", "KEPT The Film 600-720"), before.map { it.told() }.toSet())
        before.forEach { reminders.remove(profile, it.id) }
        assertEquals(emptyList(), all())
        repeat(2) { before.forEach { assertEquals(ReminderEnd.DONE, reminders.restore(profile, it)) } }
        assertEquals(before.toSet(), all().toSet())
        // Still followed in the guide, or left alone there, as before.
        import(NEWS, FILM, TALK)
        assertEquals(listOf("KEPT The Film 600-720", "KEPT The Film 600-720"), all().map { it.told() })
        import(NEWS, TALK)
        assertEquals(before.toSet(), all().toSet())
    }

    @Test
    fun noReminderComesBackToASourceThatIsDeleted() = test {
        remind()
        val gone = all().single()
        reminders.remove(profile, gone.id)
        sources.delete(source)
        assertEquals(ReminderEnd.FAILED, reminders.restore(profile, gone))
        assertEquals(emptyList(), all())
    }

    @Test
    fun eachProfileHasItsOwn() = test {
        val other = checkNotNull(ProfileStore(database, clock).create("Other"))
        remind()
        assertEquals(emptyList(), all(other))
        remind(13.hours, 14.hours, "Talk", profile = other)
        reminders.remove(other, all().single().id)
        assertEquals(listOf("The Film") to listOf("Talk"), all().map { it.title } to all(other).map { it.title })
    }

    @Test
    fun aProgrammeThatLeftTheGuideIsSaidToBeGone() = test {
        remind()
        import(NEWS, TALK)
        assertEquals("GONE The Film 600-720", all().single().told())
        // It comes back with the next import.
        import(NEWS, FILM, TALK)
        assertEquals("KEPT The Film 600-720", all().single().told())
        guides.unlink(source, guideId)
        assertEquals("KEPT The Film 600-720", all().single().told(), "without a guide nothing can tell")
    }

    @Test
    fun aProgrammeAtAnotherTimeIsFollowedThere() = test {
        remind()
        import(NEWS, Aired(10.hours, 10.hours + 25.minutes, "en" to "Special report"), Aired(10.hours + 25.minutes, 12.hours, "en" to "THE  FILM"))
        assertEquals("MOVED THE  FILM 625-720", all().single().told())
        assertEquals(FIXED_INSTANT + 10.hours to "The Film", all().single().run { wantedStart to wantedTitle })
        import(Aired(8.hours, 9.hours + 30.minutes, "en" to "The Film"), TALK)
        assertEquals("MOVED The Film 480-570", all().single().told(), "the hour it left is empty")
        // The one nearest to its time, and none of another day.
        import(Aired(8.hours, 9.hours, "en" to "The Film"), Aired(11.hours, 12.hours, "en" to "The Film"))
        assertEquals("MOVED The Film 660-720", all().single().told())
        import(Aired(2.hours, 4.hours, "en" to "The Film"), Aired(34.hours, 36.hours, "en" to "The Film"))
        assertEquals("GONE The Film 600-720", all().single().told())
    }

    @Test
    fun anotherProgrammeAtItsTimeIsTold() = test {
        remind()
        import(NEWS, Aired(10.hours, 11.hours, "en" to "Football"), TALK)
        assertEquals("REPLACED Football 600-660", all().single().told())
        assertEquals("The Film", all().single().wantedTitle)
    }

    /** The viewer may have set it in another language than the one shown now. */
    /** The hour it was set for is free for another one. */
    @Test
    fun whatTookTheTimeOfAProgrammeThatMovedHasItsOwnReminder() = test {
        remind()
        import(NEWS, Aired(10.hours, 10.hours + 25.minutes, "en" to "Special report"), Aired(10.hours + 25.minutes, 12.hours, "en" to "The Film"))
        assertEquals(ReminderEnd.DONE, remind(10.hours, 10.hours + 25.minutes, "Special report"))
        assertEquals(setOf("MOVED The Film 625-720", "KEPT Special report 600-625"), all().map { it.told() }.toSet())
    }

    @Test
    fun aProgrammeWithoutATitleHasOneReminderToo() = test {
        repeat(2) { assertEquals(ReminderEnd.DONE, remind(15.hours, 16.hours, title = null)) }
        assertEquals(1, all().size)
    }

    @Test
    fun itsTitleIsLookedForInEveryLanguage() = test {
        import(Aired(10.hours, 12.hours, "fr" to "Le film", "en" to "The Film"))
        remind(title = "Le Film")
        assertEquals("KEPT The Film 600-720", all().single().told())
        assertEquals("KEPT Le film 600-720", all(language = "fr-BE").single().told())
    }

    @Test
    fun aProgrammeWithoutAnEndStopsWhereTheNextStarts() = test {
        import(Aired(10.hours, null, "en" to "The Film"), TALK)
        remind()
        assertEquals("KEPT The Film 600-780", all().single().told())
        import(Aired(10.hours, null, "en" to "The Film"))
        assertEquals("KEPT The Film 600-960", all().single().told())
    }

    /** The provider alone gave it: its programmes are not kept. */
    @Test
    fun aProgrammeThatNoGuideHadIsTakenAsItWas() = test {
        remind(key = "two")
        assertEquals("KEPT The Film 600-720", all().single().told())
        import(NEWS)
        assertEquals("KEPT The Film 600-720", all().single().told())
    }

    @Test
    fun theOffsetOfTheSourceMovesItToo() = test {
        remind()
        sources.setOffset(source, 60)
        assertEquals("MOVED The Film 660-780", all().single().told())
        remind(14.hours, 15.hours, "Talk")
        assertEquals("KEPT Talk 840-900", all().last().told())
    }

    @Test
    fun theyAreToldAgainWhenTheyOrTheGuideChange() = test {
        val told = mutableListOf<List<String>>()
        backgroundScope.launch { reminders.follow(profile, "en").collect { all -> told += all.map { it.told() } } }
        runCurrent()
        remind()
        runCurrent()
        import(NEWS, FILM)
        runCurrent()
        import(NEWS)
        runCurrent()
        assertEquals(listOf(emptyList(), listOf("KEPT The Film 600-720"), listOf("GONE The Film 600-720")), told)
    }

    @Test
    fun aDeviceWithoutTheTimeSetsNone() = test {
        clock.instant = FIXED_INSTANT - 2.days
        assertEquals(ReminderEnd.WRONG_TIME, remind())
        assertEquals(emptyList(), all())
    }

    @Test
    fun aDeletedSourceTakesItsRemindersWithIt() = test {
        val other = checkNotNull(ProfileStore(database, clock).create("Other"))
        remind()
        remind(profile = other)
        sources.delete(source)
        assertEquals(emptyList<ShownReminder>() to emptyList<ShownReminder>(), all() to all(other))
        assertEquals(ReminderEnd.FAILED, remind())
        assertEquals(emptyList(), all())
    }

    private companion object {
        val NEWS = Aired(9.hours, 10.hours, "en" to "News")
        val FILM = Aired(10.hours, 12.hours, "en" to "The Film")
        val TALK = Aired(13.hours, 14.hours, "en" to "Talk")
    }

    /** Follows what is due, [told] as it comes. */
    private fun TestScope.watchDue(told: MutableList<List<String>>, profile: String = this@ReminderStoreTest.profile) {
        backgroundScope.launch { reminders.due(profile, "en").collect { due -> told += due.map { it.told() } } }
        runCurrent()
    }

    /** It is [time] after the start of the test; the store looks at the clock now and then. */
    private fun TestScope.at(time: Duration) {
        clock.instant = FIXED_INSTANT + time
        advanceTimeBy(1.minutes)
    }

    @Test
    fun aReminderIsDueWhileItsProgrammeIsOnThenGoes() = test {
        remind()
        remind(13.hours, 14.hours, "Talk")
        val told = mutableListOf<List<String>>()
        watchDue(told)
        at(10.hours - 1.minutes)
        assertEquals(listOf(emptyList()), told)
        at(10.hours)
        assertEquals(listOf("KEPT The Film 600-720"), told.last())
        at(12.hours)
        assertEquals(listOf(emptyList(), listOf("KEPT The Film 600-720"), emptyList()), told)
        assertEquals(listOf("Talk"), all().map { it.title })
    }

    @Test
    fun itIsDueAtTheTimeItsProgrammeMovedTo() = test {
        remind()
        import(NEWS, Aired(10.hours, 10.hours + 25.minutes, "en" to "Special report"), Aired(10.hours + 25.minutes, 13.hours, "en" to "The Film"))
        val told = mutableListOf<List<String>>()
        watchDue(told)
        at(10.hours + 5.minutes)
        assertEquals(listOf(emptyList()), told)
        at(10.hours + 25.minutes)
        assertEquals(listOf("MOVED The Film 625-780"), told.last())
    }

    /** Its programme was over before its time: it is told all the same, as long as it would have been on. */
    @Test
    fun whatBecameOfAProgrammeIsToldAtTheTimeItWasSetFor() = test {
        remind()
        import(Aired(8.hours, 9.hours, "en" to "The Film"), TALK)
        val told = mutableListOf<List<String>>()
        at(11.hours)
        watchDue(told)
        assertEquals(listOf("MOVED The Film 480-540"), told.single())
        reminders.remove(profile, all().single().id)
        runCurrent()
        import(NEWS, FILM, TALK)
        remind()
        import(NEWS, TALK)
        advanceTimeBy(1.minutes)
        assertEquals(listOf("GONE The Film 600-720"), told.last())
    }

    /** The app may be opened, or come back in front, at any time. */
    @Test
    fun oneFoundInTheMiddleIsDueAndOneThatIsOverGoes() = test {
        remind(0.hours, 1.hours, "News")
        remind()
        at(11.hours)
        val told = mutableListOf<List<String>>()
        watchDue(told)
        assertEquals(listOf("KEPT The Film 600-720"), told.single())
        assertEquals(listOf("The Film"), all().map { it.title })
    }

    /** As that of a box that starts before the network tells it the time. */
    @Test
    fun aClockThatWasAheadForAWhileCostsNone() = test {
        remind()
        val told = mutableListOf<List<String>>()
        val listed = mutableListOf<List<String>>()
        backgroundScope.launch { reminders.follow(profile, "en").collect { all -> listed += all.map { it.told() } } }
        at(20.days)
        watchDue(told)
        assertEquals(listOf(emptyList<String>()) to emptyList<String>(), told to listed.last())
        at(9.hours)
        assertEquals(listOf("KEPT The Film 600-720"), listed.last())
        at(10.hours)
        assertEquals(listOf("KEPT The Film 600-720"), told.last())
    }

    @Test
    fun oneThatHasBeenOverForLongIsNotKept() = test {
        remind()
        fun rows() = database.reminderQueries.selectByProfile(profile).executeAsList().size
        at(20.days)
        watchDue(mutableListOf())
        assertEquals(1, rows())
        at(31.days)
        assertEquals(0, rows())
    }

    @Test
    fun oneThatTheGuideShortenedIsOverWithIt() = test {
        remind()
        import(NEWS, Aired(10.hours, 11.hours, "en" to "The Film"), TALK)
        at(11.hours + 30.minutes)
        val told = mutableListOf<List<String>>()
        watchDue(told)
        assertEquals(listOf(emptyList()), told)
        assertEquals(emptyList(), all())
    }

    @Test
    fun noneIsDueForAnotherProfileNorOnADeviceWithoutTheTime() = test {
        remind()
        val other = checkNotNull(ProfileStore(database, clock).create("Other"))
        val (told, theirs) = mutableListOf<List<String>>() to mutableListOf<List<String>>()
        at((-400).days)
        watchDue(told)
        watchDue(theirs, other)
        assertEquals(listOf(emptyList()), told)
        at(10.hours)
        assertEquals(listOf("KEPT The Film 600-720"), told.last())
        assertEquals(listOf(emptyList()), theirs)
    }

    /** The screens that list them have no other way to name a channel their list lacks. */
    @Test
    fun itsChannelIsNamedEvenGoneButNeverAnAdultOne() = test {
        fun list(vararg names: Pair<String, String>) = names.map { (key, name) -> ReadChannel(key = key, name = name, tvgId = null, stream = StreamRef.ProviderId(key)) }
        channels.replaceCache(source, channels = list("one" to "Channel one", "two" to "Channel two", "night" to "Night XXX"))
        listOf("one", "two", "night", "unknown").forEach { remind(key = it) }
        suspend fun named() = all().associate { it.channel.key to it.channelName }
        val both = mapOf("one" to "Channel one", "two" to "Channel two", "night" to null, "unknown" to null)
        assertEquals(both, named())

        channels.replaceCache(source, channels = list("two" to "Channel two"))
        assertEquals(both, named())
        household.correctChannel(Delivered(Channel(source, "two"), "Channel two"), GroupCorrection.Name("Mine"))
        household.correctChannel(Delivered(Channel(source, "night"), "Night XXX"), GroupCorrection.Name("Other"))
        assertEquals(both + ("two" to "Mine"), named())
    }

    /** Other words to tell adults by: no new list comes with them. */
    @Test
    fun aChannelToldToBeForAdultsSinceIsNoLongerNamed() = test {
        remind()
        val told = mutableListOf<String?>()
        backgroundScope.launch { reminders.follow(profile, "en").collect { all -> told += all.single().channelName } }
        runCurrent()
        assertEquals(listOf<String?>("Channel one"), told)
        driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE key = 'one'", 0)
        database.outdateList(profile)
        runCurrent()
        assertEquals(listOf("Channel one", null), told)
    }
}
