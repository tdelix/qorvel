package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.backup.ExportOutcome
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.core.db.CategoryArrangementStore
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.RecordingDriver
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.device.SearchHistoryStore
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.DEFAULT_PROFILE_NAME
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.io.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Two devices changed apart, then put together: both hold the same in the end, whichever talks first. */
class SyncConvergenceTest : SyncBench() {
    private lateinit var viewer: String
    private lateinit var other: String
    private lateinit var source: String
    private lateinit var guide: String
    private val one get() = Channel(source, "one")
    private val delivered get() = Delivered(one, "One")

    /** What a household has, on the television. */
    private suspend fun furnish() {
        tv.profiles.ensureDefault()
        viewer = tv.profiles.current().id
        other = tv.profiles.create("Other")!!
        source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        guide = tv.guides.add("https://example.invalid/fictive-guide.xml")
        tv.guides.link(source, guide, GuideOrigin.MANUAL)
        tv.history.add(viewer, one, 1.minutes)
        tv.movies.write(viewer, source, "m/1", 5_000, 60_000)
        tv.episodes.writeSeen(viewer, source, "s/1", "e/1")
        tv.episodes.write(viewer, source, "s/1", "e/2", 5_000, 60_000)
        tv.editor.profile(viewer).addFavourite(delivered).issued()
        assertEquals(ReminderEnd.DONE, tv.reminders.add(viewer, one, film))
    }

    /** It is on from 10 to 12 hours after the tests begin. */
    private val film = ListedProgramme(FIXED_INSTANT + 10.hours, FIXED_INSTANT + 12.hours, "The Film")

    private suspend fun JournalBench.reminded() = reminders.follow(viewer, "en").first()

    private suspend fun secretsOf(device: JournalBench): List<String>? = (device.registry.open(source)!!.secrets as SourceSecrets.Xtream?)?.let { listOf(it.username, it.password) }

    private fun shared(body: suspend () -> Unit) = test(::furnish) {
        exchange()
        assertSame()
        assertTrue(phone.content().size >= 7)
        clock.instant += 1.seconds
        body()
    }

    /** Whatever the order they come back in. */
    private suspend fun converge(vararg order: JournalBench) {
        order.forEach { open(it) }
        exchange()
        assertSame()
    }

    @Test
    fun aDeviceThatJoinsGetsEverything() = shared {
        assertEquals(listOf("fictive-user", "fictive-pass"), secretsOf(phone))
        assertEquals("https://example.invalid/fictive-guide.xml", phone.guides.get(guide)?.url)
        assertEquals(listOf(one), phone.history.latest(viewer).first())
        assertEquals(5_000L, phone.movies.read(viewer, source, "m/1")?.positionMs)
        assertEquals(setOf(one), phone.editor.profile(viewer).favourites())
        assertEquals(5_000L, phone.episodes.read(viewer, source, "s/1", "e/2")?.positionMs)
        assertEquals("e/2", phone.episodes.last(viewer, source, "s/1"))
        assertEquals(setOf("e/1"), phone.episodes.seenOf(viewer, source, "s/1").first())
        listOf(tv, phone).forEach { assertHidden(it, "fictive") }
        assertNothingReadableIn(storage, "fictive")
    }

    @Test
    fun differentFieldsChangedApartAreAllKept() = shared {
        tv.registry.update(source, "Renamed", SourceAddress("example.invalid"), null)
        phone.registry.setOffset(source, 60)
        tv.profiles.rename(viewer, "Zoé")
        phone.profiles.setColors(viewer, "#102030", "night")
        tv.guides.update(guide, 30, 86_400_000)
        tv.editor.profile(viewer).setRanking(ChannelRanking.entries.last()).issued()
        phone.editor.profile(viewer).correctChannel(delivered, ChannelCorrection.Logo("https://example.invalid/fictive.png"))!!.issued()
        converge(tv, phone)

        val row = phone.registry.open(source)!!.source
        assertEquals("Renamed" to 60L, row.name to row.offset_minutes)
        assertEquals("Zoé" to "#102030", tv.profiles.all().first { it.id == viewer }.let { it.name to it.accent })
        assertEquals(30, phone.guides.all().single().offsetMinutes)
        listOf(tv, phone).forEach { assertHidden(it, "fictive") }
    }

    /** Of the same field, the last write stays, even if it is the first to be told. */
    @Test
    fun theLastWriteOfAFieldStaysWhicheverIsToldFirst() = shared {
        var round = 0
        for ((first, last) in listOf(tv to phone, phone to tv)) {
            for (order in listOf(listOf(tv, phone), listOf(phone, tv))) {
                round++
                clock.instant += 1.minutes
                change(first, "early$round", 10 + round)
                clock.instant += 1.minutes
                change(last, "late$round", 20 + round)
                clock.instant += 1.minutes
                converge(*order.toTypedArray())
                assertEquals("late$round", tv.registry.open(source)!!.source.name)
                assertEquals(listOf("late$round", "fictive-late$round"), secretsOf(tv))
                assertEquals("late$round", tv.profiles.all().first { it.id == viewer }.name)
                assertEquals("https://example.invalid/late$round.xml", tv.guides.all().single().url)
                assertEquals(20 + round, tv.guides.all().single().offsetMinutes)
                assertEquals(OverlayValue.Text("late$round"), tv.overlay.read("channel_meta/$source/one")["name"]?.value)
                assertEquals(20L + round, tv.movies.read(viewer, source, "m/1")?.positionMs)
            }
        }
    }

    private suspend fun change(device: JournalBench, to: String, number: Int) {
        device.registry.update(source, to, SourceAddress("$to.invalid"), null, SourceSecrets.Xtream(to, "fictive-$to"))
        device.profiles.rename(viewer, to)
        device.guides.update(guide, number, 86_400_000, newUrl = "https://example.invalid/$to.xml")
        device.overlay.write("channel_meta/$source/one", mapOf("name" to OverlayValue.Text(to))).issued()
        device.history.add(viewer, one, number.seconds)
        device.movies.write(viewer, source, "m/1", number.toLong(), 60_000)
    }

    @Test
    fun setsAreMergedAdditionByAddition() = shared {
        val channels = List(3) { Delivered(Channel(source, "new$it"), "New $it") }
        tv.editor.profile(viewer).addFavourites(channels.take(2)).issued()
        phone.editor.profile(viewer).addFavourites(channels.drop(1)).issued()
        phone.editor.profile(viewer).removeFavourite(one).issued()
        tv.guides.unlink(source, guide)
        val added = phone.guides.add("https://other.invalid/guide.xml")
        phone.guides.link(source, added, GuideOrigin.MANUAL)
        converge(phone, tv)
        assertEquals(channels.map { it.item }.toSet(), tv.editor.profile(viewer).favourites())
        assertEquals(listOf(added), tv.guides.guidesOf(source).map { it.guideId })
        // Taken away here, added again there.
        tv.editor.profile(viewer).removeFavourite(channels[0].item).issued()
        phone.editor.profile(viewer).addFavourite(channels[0]).issued()
        converge(tv, phone)
    }

    @Test
    fun aDeletionStandsWhateverTheOtherDeviceChanged() = shared {
        tv.registry.delete(source)
        tv.guides.delete(guide)
        assertEquals(ProfileChange.DONE, tv.profiles.delete(other))
        clock.instant += 1.minutes
        phone.registry.update(source, "Late", SourceAddress("late.invalid"), null, SourceSecrets.Xtream("late", "late"))
        phone.profiles.rename(other, "Late")
        phone.history.add(other, one, 1.minutes)
        phone.editor.profile(other).addFavourite(delivered).issued()
        converge(phone, tv)
        for (device in listOf(tv, phone)) {
            assertEquals(emptyList(), device.registry.all())
            assertEquals(listOf(viewer), device.profiles.all().map { it.id })
            assertEquals(emptyList(), device.texts("SELECT source_id FROM source_secret WHERE source_id = '$source'"))
        }
        val told = storage.entries.size
        exchange()
        assertEquals(told, storage.entries.size, "nobody is told again of what was heard")
    }

    @Test
    fun whatWasWatchedIsForgottenEverywhereButWhatCameAfter() = shared {
        val late = Channel(source, "late")
        phone.history.add(viewer, Channel(source, "early"), 1.minutes)
        clock.instant += 1.minutes
        tv.history.clear(viewer)
        clock.instant += 1.minutes
        phone.history.add(viewer, late, 1.minutes)
        converge(phone, tv)
        listOf(tv, phone).forEach { assertEquals(listOf(late), it.history.latest(viewer).first()) }
        clock.instant += 1.minutes
        listOf(tv, phone).forEach { it.history.clear(viewer) }
        converge(tv, phone)
        listOf(tv, phone).forEach { assertEquals(emptyList(), it.history.latest(viewer).first()) }
    }

    @Test
    fun aMovieEndedOnOneDeviceIsNotResumedOnTheOther() = shared {
        phone.movies.writeSeen(viewer, source, "m/1")
        converge(phone, tv)
        assertNull(tv.movies.read(viewer, source, "m/1"))
    }

    /** Each saw one of its own, and both a third: all are, when each was last. */
    @Test
    fun theMoviesSeenOnEitherDeviceAreSeenOnBoth() = shared {
        phone.movies.writeSeen(viewer, source, "phone")
        phone.movies.writeSeen(viewer, source, "both")
        clock.instant += 1.minutes
        tv.movies.writeSeen(viewer, source, "tv")
        tv.movies.writeSeen(viewer, source, "both")
        val last = clock.instant.toEpochMilliseconds()
        converge(phone, tv)
        listOf(tv, phone).forEach { device ->
            val seen = device.database.movieSeenQueries.selectBySource(viewer, source).executeAsList().associate { it.movie_key to it.seen_at }
            assertEquals(mapOf("phone" to last - 60_000, "tv" to last, "both" to last), seen)
        }
        // Begun again and taken out, it was seen all the same.
        tv.movies.write(viewer, source, "both", 5_000, 60_000)
        clock.instant += 1.minutes
        tv.movies.take(viewer, source, "both")
        converge(tv, phone)
        assertEquals(last, phone.database.movieSeenQueries.selectOne(viewer, source, "both").executeAsOneOrNull())
    }

    /** The device that ends it was not told yet of where the other one stopped it. */
    @Test
    fun aMovieEndedAfterAStopNotHeardOfYetIsNotResumed() = shared {
        val endings = mapOf<String, suspend (movie: String) -> Unit>(
            "ended" to {
                tv.movies.write(viewer, source, it, 50_000, 60_000)
                tv.movies.writeSeen(viewer, source, it)
            },
            "ended at once" to { tv.movies.writeSeen(viewer, source, it) },
            "taken out" to {
                tv.movies.write(viewer, source, it, 50_000, 60_000)
                tv.movies.take(viewer, source, it)
            },
        )
        for ((name, end) in endings) for (order in listOf(listOf(tv, phone), listOf(phone, tv))) {
            val movie = "$name ${order.first().device}"
            phone.movies.write(viewer, source, movie, 5_000, 60_000)
            clock.instant += 1.minutes
            end(movie)
            clock.instant += 1.minutes
            converge(*order.toTypedArray())
            listOf(tv, phone).forEach { assertNull(it.movies.read(viewer, source, movie), movie) }
        }
    }

    @Test
    fun aMovieBegunAgainAfterItsEndElsewhereIsResumed() = shared {
        for (order in listOf(listOf(tv, phone), listOf(phone, tv))) {
            val movie = "again ${order.first().device}"
            tv.movies.writeSeen(viewer, source, movie)
            clock.instant += 1.minutes
            phone.movies.write(viewer, source, movie, 5_000, 60_000)
            clock.instant += 1.minutes
            converge(*order.toTypedArray())
            listOf(tv, phone).forEach { assertEquals(5_000L, it.movies.read(viewer, source, movie)?.positionMs, movie) }
        }
    }

    /** Taken out of those begun, then put back, as its undoing does. */
    @Test
    fun aMovieTakenOutOfThoseBegunIsSoEverywhereUntilItIsPutBack() = shared {
        val taken = phone.movies.take(viewer, source, "m/1")!!
        converge(phone, tv)
        assertNull(tv.movies.read(viewer, source, "m/1"))
        clock.instant += 1.minutes
        phone.movies.putBack(viewer, source, "m/1", taken)
        converge(phone, tv)
        assertEquals(taken.copy(stoppedOn = "Phone"), tv.movies.read(viewer, source, "m/1"))
    }

    /** Whoever goes on with what another device began is the one that stopped it last. */
    @Test
    fun whatWasStoppedIsSaidToBeOfTheDeviceThatDidItLast() = shared {
        val movie = SharedRecord.Resume(viewer, ResumeTarget.Movie(source, "m/1")).encode()
        val episode = SharedRecord.Resume(viewer, ResumeTarget.Episode(source, "s/1", "e/2")).encode()
        suspend fun assertOf(name: String) = listOf(tv, phone).forEach { device ->
            listOf(movie, episode).forEach { assertEquals(OverlayValue.Text(name), device.overlay.read(it)["device_name"]?.value, "$it on ${device.device}") }
        }
        assertOf("Living room")
        // Further, then at the same place again.
        for ((device, name, position) in listOf(Triple(phone, "Phone", 9_000L), Triple(tv, "Living room", 9_000L))) {
            clock.instant += 1.minutes
            device.movies.write(viewer, source, "m/1", position, 60_000)
            device.episodes.write(viewer, source, "s/1", "e/2", position, 60_000)
            converge(phone, tv)
            assertOf(name)
        }
    }

    /** What this device stopped itself is of no other, even before the household heard of it. */
    @Test
    fun aMovieIsResumedWithTheNameOfTheOtherDeviceThatStoppedIt() = shared {
        suspend fun JournalBench.stoppedOn() = movies.read(viewer, source, "m/1")!!.also { assertEquals(it, movies.follow(viewer, source, "m/1").first()) }.stoppedOn
        assertEquals(listOf(null, "Living room"), listOf(tv, phone).map { it.stoppedOn() })

        clock.instant += 1.minutes
        phone.movies.write(viewer, source, "m/1", 9_000, 60_000)
        assertNull(phone.stoppedOn())
        converge(phone, tv)
        assertEquals(listOf("Phone", null), listOf(tv, phone).map { it.stoppedOn() })
        assertEquals(9_000, tv.movies.read(viewer, source, "m/1")!!.positionMs)

        // At the same place, by the one that hears of it.
        clock.instant += 1.minutes
        tv.movies.write(viewer, source, "m/1", 9_000, 60_000)
        assertNull(tv.stoppedOn())
    }

    @Test
    fun anEpisodeIsResumedWithTheNameOfTheOtherDeviceThatStoppedIt() = shared {
        suspend fun JournalBench.stoppedOn() = episodes.ofSeries(viewer, source, "s/1").first().mapValues { it.value.stoppedOn }
            .also { all -> all.forEach { (key, name) -> assertEquals(name, episodes.read(viewer, source, "s/1", key)!!.stoppedOn) } }
        assertEquals(listOf(mapOf("e/2" to null), mapOf("e/2" to "Living room")), listOf(tv, phone).map { it.stoppedOn() })
        clock.instant += 1.minutes
        phone.episodes.write(viewer, source, "s/1", "e/2", 9_000, 60_000)
        tv.episodes.write(viewer, source, "s/1", "e/3", 7_000, null)
        assertEquals(mapOf("e/2" to null), phone.stoppedOn())
        converge(phone, tv)
        assertEquals(listOf(mapOf("e/2" to "Phone", "e/3" to null), mapOf("e/2" to null, "e/3" to "Living room")), listOf(tv, phone).map { it.stoppedOn() })
    }

    @Test
    fun aMovieOnTheScreenHearsOfTheOtherDevice() = shared { coroutineScope {
        val heard = mutableListOf<MovieResume?>()
        val screen = launch { tv.movies.follow(viewer, source, "m/1").collect { heard += it } }
        yield()
        clock.instant += 1.minutes
        phone.movies.write(viewer, source, "m/1", 9_000, 60_000)
        converge(phone, tv)
        phone.movies.writeSeen(viewer, source, "m/1")
        clock.instant += 1.minutes
        converge(phone, tv)
        screen.cancelAndJoin()
        assertEquals(listOf(5_000L to null, 9_000L to "Phone", null), heard.map { it?.run { positionMs to stoppedOn } })
    } }

    @Test
    fun whatWasWatchedOfASeriesIsTheSameEverywhere() = shared {
        phone.episodes.writeSeen(viewer, source, "s/1", "e/2")
        clock.instant += 1.minutes
        tv.episodes.write(viewer, source, "s/1", "e/3", 7_000, null)
        tv.episodes.writeSeen(viewer, source, "s/2", "e/1")
        converge(phone, tv)
        for (device in listOf(tv, phone)) {
            assertEquals(mapOf("e/3" to 7_000L), device.episodes.ofSeries(viewer, source, "s/1").first().mapValues { it.value.positionMs })
            assertEquals(setOf("e/1", "e/2"), device.episodes.seenOf(viewer, source, "s/1").first())
            assertEquals(listOf("e/3", "e/1"), listOf("s/1", "s/2").map { device.episodes.last(viewer, source, it) })
        }
    }

    /** The device that ends it was not told yet of where the other one stopped it. */
    @Test
    fun anEpisodeEndedAfterAStopNotHeardOfYetIsNotResumed() = shared {
        for (order in listOf(listOf(tv, phone), listOf(phone, tv))) {
            val series = "told by ${order.first().device} first"
            phone.episodes.write(viewer, source, series, "e", 5_000, 60_000)
            clock.instant += 1.minutes
            tv.episodes.writeSeen(viewer, source, series, "e")
            clock.instant += 1.minutes
            converge(*order.toTypedArray())
            listOf(tv, phone).forEach { assertNull(it.episodes.read(viewer, source, series, "e"), series) }
        }
    }

    /** Taken out of those begun, then put back, as its undoing does; its episodes stay as they are. */
    @Test
    fun aSeriesTakenOutOfThoseBegunIsSoEverywhereUntilItIsPutBack() = shared {
        val taken = phone.episodes.take(viewer, source, "s/1")!!
        converge(phone, tv)
        assertNull(tv.episodes.last(viewer, source, "s/1"))
        assertEquals(5_000L, tv.episodes.read(viewer, source, "s/1", "e/2")?.positionMs)
        clock.instant += 1.minutes
        phone.episodes.putBack(viewer, source, "s/1", taken)
        converge(phone, tv)
        assertEquals("e/2", tv.episodes.last(viewer, source, "s/1"))
        assertEquals(taken, tv.episodes.take(viewer, source, "s/1"))
    }

    /** Each device has a row of its own, with another identifier. */
    @Test
    fun aReminderTakenOffIsSoEverywhereUntilItIsSetAgain() = shared {
        phone.reminders.remove(viewer, phone.reminded().single().id)
        converge(phone, tv)
        assertEquals(emptyList(), tv.reminded())
        clock.instant += 1.minutes
        tv.reminders.add(viewer, one, film)
        converge(phone, tv)
        for (device in listOf(tv, phone)) assertEquals(listOf("The Film" to film.start), device.reminded().map { it.title to it.start })
        // Set on both before either was told of the other: it is one.
        val talk = ListedProgramme(FIXED_INSTANT + 13.hours, FIXED_INSTANT + 14.hours, title = null)
        listOf(tv, phone).forEach { it.reminders.add(viewer, one, talk) }
        converge(tv, phone)
        for (device in listOf(tv, phone)) assertEquals(listOf("The Film", null), device.reminded().map { it.title })
    }

    /** Whether the others heard of its being taken off or not, and once when one of them set it again meanwhile. */
    @Test
    fun aReminderSetAgainAsItWasIsSoEverywhere() = shared {
        val gone = phone.reminded().single()
        phone.reminders.remove(viewer, gone.id)
        converge(phone, tv)
        assertEquals(emptyList(), tv.reminded())
        clock.instant += 1.minutes
        phone.reminders.restore(viewer, gone)
        converge(phone, tv)
        for (device in listOf(phone, tv)) assertEquals(listOf("The Film" to film.start), device.reminded().map { it.title to it.start })

        clock.instant += 1.minutes
        phone.reminders.remove(viewer, gone.id)
        phone.reminders.restore(viewer, gone)
        converge(phone, tv)
        for (device in listOf(phone, tv)) assertEquals(listOf("The Film" to film.start), device.reminded().map { it.title to it.start })

        clock.instant += 1.minutes
        phone.reminders.remove(viewer, gone.id)
        converge(phone, tv)
        tv.reminders.add(viewer, one, film)
        converge(tv, phone)
        phone.reminders.restore(viewer, gone)
        converge(phone, tv)
        for (device in listOf(phone, tv)) assertEquals(listOf("The Film" to film.start), device.reminded().map { it.title to it.start })
    }

    /** The time alone takes it off, for each device by its own clock: nobody is told. */
    @Test
    fun aReminderThatIsOverIsForgottenWithoutAWord() = shared {
        val now = clock.instant
        val told = storage.entries.size
        for (over in listOf(13.hours, 43.days)) {
            clock.instant = FIXED_INSTANT + over
            withTimeoutOrNull(1.seconds) { tv.reminders.due(viewer, "en").collect {} }
            assertEquals(emptyList(), tv.reminded())
            assertEquals(emptySet(), tv.waiting())
        }
        clock.instant = now + 1.minutes
        exchange()
        assertEquals(told, storage.entries.size)
        assertEquals(1, phone.reminded().size)
        assertEquals(emptyList(), tv.reminded(), "nor does it come back")

        // A viewer who takes it off tells so.
        phone.reminders.remove(viewer, phone.reminded().single().id)
        assertEquals(1, phone.waiting().size)
    }

    /** One set and over before anybody was told of it is nobody's business either. */
    @Test
    fun aReminderOverBeforeItWasToldLeavesNothingToTell() = shared {
        tv.reminders.add(viewer, one, ListedProgramme(clock.instant + 1.minutes, clock.instant + 2.minutes, "News"))
        assertTrue(tv.waiting().isNotEmpty())
        clock.instant += 3.minutes
        withTimeoutOrNull(1.seconds) { tv.reminders.due(viewer, "en").collect {} }
        assertEquals(emptySet(), tv.waiting())
        assertEquals(1, tv.reminded().size)
    }

    /** The storage said that this clock is ahead: nothing is over by it alone. */
    @Test
    fun aReminderToComeIsStillToBeToldWhateverTheClockSays() = shared {
        val now = clock.instant
        tv.reminders.add(viewer, one, ListedProgramme(now + 1.hours, now + 2.hours, "News"))
        val waiting = tv.waiting()
        assertTrue(waiting.isNotEmpty())
        tv.guard.observe(serverDate = now, receivedAt = now + 10.days)
        clock.instant = now + 10.days
        withTimeoutOrNull(1.seconds) { tv.reminders.due(viewer, "en").collect {} }
        assertEquals(waiting, tv.waiting())
    }

    /** A day after its end, nothing is left of it but on a device that is not opened. */
    @Test
    fun aReminderOfAnotherDayLeavesTheJournalAsWell() = shared {
        fun JournalBench.kept() = texts("SELECT record_id FROM overlay_field WHERE record_id LIKE 'reminder/%'")
        clock.instant = FIXED_INSTANT + 35.hours
        exchange()
        assertTrue(tv.kept().isNotEmpty(), "less than a day after its end")
        clock.instant = FIXED_INSTANT + 37.hours
        exchange()
        assertEquals(emptyList(), tv.kept() + phone.kept())
        // Whoever reads the journal from its beginning is not to be told of it.
        val third = JournalBench.launch(driver(), clock, io, "11111111-2222-4333-8444-555555555555", "Third")
        tv.admit(third)
        storage.learnFrom(tv)
        open(third)
        assertEquals(1, third.registry.all().size)
        assertEquals(emptyList(), third.kept() + third.texts("SELECT id FROM reminder"))
    }

    @Test
    fun theListsAProfileMadeAreTheSameEverywhere() = shared {
        phone.lists.compute(viewer)
        val channels = List(3) { Delivered(Channel(source, "new$it"), "New $it") }
        val id = tv.editor.profile(viewer).playlists.create("Evening", channels.take(1), firstNumber = 100).also { it.result.issued() }.id
        converge(tv, phone)
        assertEquals(listOf("Evening" to 100), phone.editor.profile(viewer).playlists.all().values.map { it.name to it.firstNumber })
        assertFalse(phone.lists.read(viewer, ListGrouping.PROVIDER)!!.isCurrent)
        clock.instant += 1.minutes
        tv.editor.profile(viewer).playlists.add(id, channels.subList(1, 2))!!.issued()
        phone.editor.profile(viewer).playlists.add(id, channels.subList(2, 3))!!.issued()
        phone.editor.profile(viewer).playlists.rename(id, "Night").issued()
        converge(phone, tv)
        for (device in listOf(tv, phone)) assertEquals("Night", device.editor.profile(viewer).playlists.all().getValue(id).name)
        val members = tv.editor.profile(viewer).playlists.members(id)
        assertEquals(channels.map { it.item }.toSet(), members.toSet())
        assertEquals(members, phone.editor.profile(viewer).playlists.members(id), "in one order")
        assertEquals(channels[0].item, members.first())
    }

    @Test
    fun theCategoriesOfTheMoviesAndTheSeriesAreArrangedAlikeEverywhere() = shared {
        fun category(kind: TitleKind, key: String) = TitleCategory(kind, source, key)
        suspend fun JournalBench.arranged(kind: TitleKind) = CategoryArrangementStore(database, io).read(viewer, kind, source)
            .let { arrangement -> arrangement.hidden to arrangement.places.mapValues { it.value.key } }
        phone.lists.compute(viewer)
        tv.editor.profile(viewer).hide(mapOf(category(TitleKind.MOVIES, "7") to "Action")).issued()
        tv.editor.profile(viewer).place(OrderContainer.TitleCategories(TitleKind.SERIES), category(TitleKind.SERIES, "21"), "V").issued()
        phone.editor.profile(viewer).hide(mapOf(category(TitleKind.SERIES, "a/b") to "Drama")).issued()
        phone.editor.profile(viewer).place(OrderContainer.TitleCategories(TitleKind.MOVIES), category(TitleKind.MOVIES, "8"), "W").issued()
        converge(tv, phone)
        for (device in listOf(tv, phone)) {
            assertEquals(setOf("7") to mapOf("8" to "W"), device.arranged(TitleKind.MOVIES))
            assertEquals(setOf("a/b") to mapOf("21" to "V"), device.arranged(TitleKind.SERIES))
            assertEquals(OverlayValue.Text("Drama"), device.overlay.read("series_category_meta/$source/a%2Fb")["delivered_name"]?.value)
        }
        assertTrue(phone.lists.read(viewer, ListGrouping.PROVIDER)!!.isCurrent, "no channel changed")

        clock.instant += 1.minutes
        phone.editor.profile(viewer).show(category(TitleKind.MOVIES, "7"))!!.issued()
        converge(phone, tv)
        assertEquals(emptySet(), tv.arranged(TitleKind.MOVIES).first)

        tv.registry.delete(source)
        converge(tv, phone)
        for (device in listOf(tv, phone)) {
            val left = device.texts("SELECT record_id || ' ' || field FROM overlay_field") + device.texts("SELECT record_id || ' ' || element FROM overlay_set")
            assertEquals(emptyList(), left.filter { "category" in it || "categories" in it })
        }
    }

    @Test
    fun aPinGoesWithItsProfile() = shared {
        val secret = tv.pins.secretOf(Pin.of("1234")!!)
        assertEquals(ProfileChange.DONE, tv.profiles.setPin(viewer, secret))
        val child = tv.profiles.createChild("Kid", secret)
        converge(tv, phone)
        assertTrue(phone.pins.isSet(viewer))
        assertTrue(phone.profiles.all().first { it.id == child }.let { it.isChild && it.hasPin })
    }

    /** Each allowed, neither knowing of the other. */
    @Test
    fun twoDevicesThatDeleteTheAdultOfOneAnotherKeepTheSameNewOne() = shared {
        val child = tv.profiles.createChild("Kid", tv.pins.secretOf(Pin.of("1234")!!))!!
        converge(tv, phone)
        assertEquals(ProfileChange.DONE, tv.profiles.delete(viewer))
        assertEquals(ProfileChange.DONE, phone.profiles.delete(other))
        converge(tv, phone)
        val adult = tv.profiles.all().single { !it.isChild }
        assertEquals(DEFAULT_PROFILE_NAME, adult.name)
        assertFalse(adult.hasPin || adult.id in setOf(viewer, other))
        for (device in listOf(tv, phone)) assertEquals(setOf(adult.id, child), device.profiles.all().map { it.id }.toSet())
        // It is a profile like another.
        assertEquals(ProfileChange.DONE, phone.profiles.rename(adult.id, "Zoé", PinPass(child)))
        converge(phone, tv)
        assertEquals("Zoé", tv.profiles.all().single { !it.isChild }.name)
    }

    @Test
    fun whatAProfileLookedForGoesAsItIsDeletedElsewhere() = shared {
        val searches = SearchHistoryStore(tv.settings)
        for (profile in listOf(viewer, other)) searches.add(profile, "rugby", showsAdults = true)
        assertEquals(ProfileChange.DONE, phone.profiles.delete(other))
        converge(phone, tv)
        assertEquals(listOf("search_history:$viewer"), tv.texts("SELECT key FROM device_setting WHERE instr(key, 'search_history') > 0"))
    }

    /** They heard of both deletions at once, a third device having told them: still one. */
    @Test
    fun aDeviceThatHeardOfBothDeletionsAddsTheSameAdult() = shared {
        phone.profiles.create("Third")
        converge(phone, tv)
        val third = tv.profiles.all().single { it.name == "Third" }.id
        tv.profiles.delete(viewer)
        tv.profiles.delete(other)
        phone.profiles.delete(third)
        converge(tv, phone)
        assertEquals(1, tv.profiles.all().size)
    }

    @Test
    fun theGuideThatBothAddedForOneSourceIsOne() = shared {
        val address = "https://example.invalid/announced.xml?username=fictive-user"
        phone.sql("UPDATE source SET last_refreshed_at = 1")
        val added = listOf(tv, phone).associateWith { it.guides.addAnnounced(source, address)!! }
        added.forEach { (device, id) -> device.guides.link(source, id, GuideOrigin.ANNOUNCED) }
        // What the user set on the one that goes.
        val gone = added.entries.maxBy { it.value }
        gone.key.guides.update(gone.value, 30, 86_400_000)
        converge(tv, phone)
        for (device in listOf(tv, phone)) assertEquals(listOf(30 to 86_400_000L), device.guides.all().filter { it.url == address }.map { it.offsetMinutes to it.refreshIntervalMs })
        for (device in listOf(tv, phone)) assertEquals(1, device.guides.all().count { it.url == address })
        assertEquals(GuideOrigin.ANNOUNCED, phone.guides.guidesOf(source).single { it.guideId != guide }.origin)
    }

    /** Its address goes in with what opens it, or neither does. */
    @Test
    fun aSourceIsNeverLeftHalfway() = shared {
        tv.registry.update(source, "Panel", SourceAddress("new.invalid"), null, SourceSecrets.Xtream("fictive-new", "fictive-new"))
        open(tv)
        phone.sql("CREATE TRIGGER fail_here BEFORE INSERT ON source_secret WHEN (SELECT host FROM source) = 'new.invalid' BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        open(phone, 1.seconds)
        assertEquals("example.invalid", phone.registry.open(source)!!.source.host)
        assertEquals(listOf("fictive-user", "fictive-pass"), secretsOf(phone))
        phone.sql("DROP TRIGGER fail_here")
        open(phone)
        assertEquals(listOf("fictive-new", "fictive-new"), secretsOf(phone))
        exchange()
        assertSame()
    }

    @Test
    fun theListsOfTheProfilesAreMadeAgain() = shared {
        val channels = listOf("one", "two").map { ReadChannel(it, "Name $it", stream = StreamRef.ProviderId(it)) }
        ChannelStore(phone.database, phone.secrets, io).replaceCache(source, channels = channels)
        suspend fun list() = phone.lists.read(viewer, ListGrouping.PROVIDER)!!
        phone.lists.compute(viewer)
        assertTrue(list().isCurrent)
        open(phone)
        assertTrue(list().isCurrent, "nothing new, nothing to make again")
        tv.editor.profile(viewer).correctChannel(delivered, GroupCorrection.Name("Renamed"))!!.issued()
        tv.editor.profile(viewer).hide(Delivered(Channel(source, "two"), "Two")).issued()
        open(tv)
        open(phone)
        assertFalse(list().isCurrent)
        phone.lists.compute(viewer)
        assertEquals(listOf("Renamed"), list().channels.values.map { it.name })
    }

    /** The records that no table holds, by the calls that every gesture and every setting goes through. */
    @Test
    fun everyOtherRecordIsMergedAlike() = shared {
        val fields = listOf(
            "order/$viewer/favorites channel/$source/one", "order/$viewer/group/$source/g channel/$source/one", "personal_group_meta/$viewer/G name",
            "group_meta/$source/g name", "playlist/$viewer/L name", "resume/$viewer/replay/$source/one/12 position_ms", "variant/V main",
            "source_index/$source digest", "source_file/$source attachment_key", "layout/$viewer group_variants",
        ).map { it.substringBefore(' ') to it.substringAfter(' ') }
        val sets = listOf("hidden/$viewer", "personal_group/$viewer/G", "playlist/$viewer/L", "variant/V")
        val round = listOf(tv to "V", phone to "W")
        sets.forEach { tv.sets.add(it, listOf("channel/$source/one")) }
        converge(tv, phone)
        for ((device, value) in round) {
            clock.instant += 1.minutes
            fields.forEach { (record, field) -> device.overlay.write(record, mapOf(field to OverlayValue.Text(value), "of$value" to OverlayValue.Integer(1))).issued() }
            sets.forEach { device.sets.add(it, listOf("channel/$source/$value")) }
        }
        sets.forEach { phone.sets.remove(it, listOf("channel/$source/one")) }
        converge(tv, phone)
        for ((record, field) in fields) {
            val held = tv.overlay.read(record)
            assertEquals(OverlayValue.Text("W"), held[field]?.value, record)
            assertTrue("ofV" in held && "ofW" in held, record)
        }
        sets.forEach { record ->
            assertEquals(setOf("channel/$source/V", "channel/$source/W"), tv.texts("SELECT DISTINCT element FROM overlay_set WHERE record_id = '$record' AND removed_at IS NULL").toSet(), record)
        }
    }

    /** One device heard of the account of another provider, the other of a password changed at the first one. */
    @Test
    fun theAddressOfASourceKeepsItsOwnAccount() = shared {
        phone.registry.update(source, "Panel", SourceAddress("second.invalid"), null, SourceSecrets.Xtream("second", "fictive-second"))
        clock.instant += 1.minutes
        tv.registry.update(source, "Panel", SourceAddress("example.invalid"), null, SourceSecrets.Xtream("fictive-user", "fictive-later"))
        converge(phone, tv)
        for (device in listOf(tv, phone)) {
            assertEquals("example.invalid", device.registry.open(source)!!.source.host)
            assertEquals(listOf("fictive-user", "fictive-later"), secretsOf(device))
        }
    }

    /** The others have no other way to what the file alone still held. */
    @Test
    fun whatABackupBringsBackIsToldToTheOthers() = shared {
        val file = Buffer()
        tv.editor.profile(viewer).correctChannel(delivered, GroupCorrection.Name("Only here"))!!.issued()
        val added = tv.registry.add("Second", SourceAddress("second.invalid"), SourceSecrets.Xtream("second", "fictive-second"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        assertEquals(ExportOutcome.Done(emptyList()), tv.backup.export(file))
        // The television is lost before it told anything.
        clock.instant += 1.minutes
        assertEquals(ImportOutcome.DONE, phone.backup.import(file, words))
        assertTrue(phone.waiting().isNotEmpty())
        val third = JournalBench.launch(driver(), clock, io, "11111111-2222-4333-8444-555555555555", "Third")
        third.profiles.ensureDefault()
        phone.admit(third)
        storage.keyrings[3] = listOf(phone.database.keyringQueries.selectLatest().executeAsOne().sealed_)
        open(phone)
        open(third)
        assertEquals(OverlayValue.Text("Only here"), third.overlay.read("channel_meta/$source/one")["name"]?.value)
        assertEquals("second.invalid", third.rows.get(added)?.host)
        assertEquals("fictive-second", third.secrets.get(SecretField.PASSWORD.keyOf(added)))
        // With the clock values of the file, whoever tells it: the television has nothing to change.
        val before = tv.content()
        val told = storage.entries.size
        open(phone)
        assertEquals(told, storage.entries.size)
        open(tv)
        assertEquals(emptySet(), before - tv.content())
        converge(phone, tv)
    }

    /** A database read or written elsewhere would hold the screens, or what plays. */
    @Test
    fun theDatabaseIsOnlyUsedWhereItShouldBe() {
        val recorded = RecordingDriver(inMemoryDriver())
        try {
            test(::furnish) {
                open(tv)
                val third = JournalBench.launch(recorded, clock, WatchedDispatcher(io), "11111111-2222-4333-8444-555555555555", "Third")
                tv.admit(third)
                storage.learnFrom(tv)
                val elsewhere = mutableListOf<String>()
                val check = { sql: String -> if (!WatchedDispatcher.isIn.get()) elsewhere += sql }
                recorded.beforeRead = check
                recorded.beforeExecute = check
                recorded.beforeTransaction = { check("transaction") }
                open(third)
                recorded.beforeRead = null
                recorded.beforeExecute = null
                recorded.beforeTransaction = null
                assertEquals(emptyList(), elsewhere)
                assertEquals(1, third.registry.all().size)
            }
        } finally {
            recorded.close()
        }
    }

    /** It holds no erasure, and nothing of what comes with it is lost, nor of what is here without a date. */
    @Test
    fun anErasureWithAFieldThatNobodyKnowsErasesNothing() = test(::furnish) {
        tv.sql("DELETE FROM outbox")
        val at = Hlc(clock.instant.toEpochMilliseconds(), 1, PHONE)
        val fields = listOf(OverlayField("history_erasure/$viewer", "later", OverlayValue.Integer(1), at), OverlayField("channel_meta/$source/one", "name", OverlayValue.Text("One"), at))
        assertTrue(tv.receiver.receive(ReceivedRecords(fields, emptyList())))
        assertEquals("One", tv.editor.household.channel(one).name)
        assertEquals(listOf(one), tv.history.latest(viewer).first())
    }
}
