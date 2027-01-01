package io.github.zimbrel.qorvel.tv.sync

import android.os.Bundle
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.device.ScreenMarginStore
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.device.StartScreenStore
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.FractionalIndex
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.measureTime

/**
 * Two emulators of one household and a real storage server between them: `.github/scripts/run-two-emulators.sh` starts this class on both at once, each with
 * its role, and the two play the same tests side by side, meeting at each step ([Meeting]). Run in any other way it has nobody to talk to: the runner then
 * leaves it out of the whole suite, and it fails when it is asked for by its name.
 * Fictive values only.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class TwoDevicesInstrumentedTest {
    /** The first makes the vault, the second joins it with the 24 words. */
    private enum class Role(val label: String) { FIRST("first"), SECOND("second") }

    private lateinit var role: Role
    private lateinit var origin: String
    private lateinit var code: String
    private var meetingPort = 0

    @Before
    fun readWhatTheScriptSays() {
        val arguments: Bundle = InstrumentationRegistry.getArguments()
        val said = Role.entries.firstOrNull { it.label == arguments.getString("qorvelRole") }
        // Never skipped: whoever asked for this class would take it for played.
        role = checkNotNull(said) { "needs a second emulator and a storage: run-two-emulators.sh" }
        origin = "http://127.0.0.1:${checkNotNull(arguments.getString("qorvelStoragePort"))}"
        meetingPort = checkNotNull(arguments.getString("qorvelMeetingPort")).toInt()
        code = checkNotNull(arguments.getString("qorvelCode"))
    }

    /** What the household has from the start, by its identifiers. [first] is what the vault calls the device that made it. */
    private class Home(val viewer: String, val source: String, val guide: String, val first: String) {
        val one = Channel(source, "one")
        val two = Channel(source, "two")
        val group = Delivered(ProviderGroup(source, "news"), "News")
        val movie = Title(TitleKind.MOVIES, source, "m/1")

        /** The same on both devices, whatever their clocks: written once by the device that asks for it. */
        fun film(start: Instant) = ListedProgramme(start, start + 2.hours, FILM)

        fun toText() = listOf(viewer, source, guide, first).joinToString("\n")

        companion object {
            fun of(text: String) = text.split("\n").let { Home(it[0], it[1], it[2], it[3]) }
        }
    }

    /** One of the two in a test: [me] with its [device], its exchange running unless it is stopped, in the household [home]. */
    private inner class Side(val scope: CoroutineScope, val meeting: Meeting, val device: SyncedDevice, val home: Home) {
        val isFirst = role == Role.FIRST
        val other = if (isFirst) Role.SECOND else Role.FIRST

        /** Both have come to [step]. */
        suspend fun meet(step: String) {
            meeting.say("$step-${role.label}")
            meeting.hear("$step-${other.label}", 3.minutes)
        }

        /** Both hold the same once the exchange has nothing more to do, clock values included. */
        suspend fun assertSame() {
            var mine = emptySet<String>()
            var theirs = emptySet<String>()
            // One may be calm while an answer of the other is on its way.
            for (round in 1..ROUNDS) {
                device.settle(1.minutes)
                mine = device.shared().toSet()
                meeting.say("state-$round-${role.label}", mine.joinToString("\n"))
                theirs = meeting.hear("state-$round-${other.label}", 2.minutes).text.split("\n").toSet()
                if (mine == theirs) break
            }
            assertEquals("only on the ${role.label} device", emptySet<String>(), mine - theirs)
            assertEquals("only on the ${other.label} device", emptySet<String>(), theirs - mine)
            assertTrue("a household holds more than ${mine.size} lines", mine.size > 10)
        }
    }

    /**
     * Plays [body] on both sides, under the name [scene]: the first with a new household, [before] being what it does on it before anyone is told; the
     * second in the vault of that one, which it joined with the 24 words. Whatever fails here fails there at once.
     */
    private fun play(scene: String, isJoiningLater: Boolean = false, before: suspend SyncedDevice.(Home) -> Unit = {}, body: suspend Side.() -> Unit): Unit = runBlocking(Dispatchers.Default) {
        val meeting = Meeting(meetingPort, scene)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var opened: SyncedDevice? = null
        try {
            withTimeout(8.minutes) {
                val device = SyncedDevice.open(context, if (role == Role.FIRST) "Living room" else "Bedroom", origin).also { opened = it }
                val home = if (role == Role.FIRST) {
                    val home = device.furnish()
                    device.before(home)
                    val words = device.makeVault(code)
                    device.start(this)
                    // The other one then finds everything on the storage at once.
                    if (isJoiningLater) device.settle(4.minutes)
                    meeting.say("words", words)
                    home.also { meeting.say("home", it.toText()) }
                } else {
                    val words = meeting.hear("words", 6.minutes).text
                    device.join(words)
                    Home.of(meeting.hear("home", 1.minutes).text)
                }
                Side(this, meeting, device, home).body()
                device.stop()
            }
        } catch (e: Throwable) {
            // The one that was told of a failure has nothing to add.
            runCatching { meeting.say(Meeting.FAILED, role.label) }
            throw e
        } finally {
            opened?.close()
        }
    }

    /** What a household has. */
    private suspend fun SyncedDevice.furnish(): Home {
        profiles.ensureDefault()
        val viewer = profiles.current().id
        val source = registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        // A source is told of once its list was imported.
        sql("UPDATE source SET last_refreshed_at = 1")
        val guide = guides.add("https://example.invalid/fictive-guide.xml")
        guides.link(source, guide, GuideOrigin.MANUAL)
        history.add(viewer, Channel(source, "one"), 1.minutes)
        return Home(viewer, source, guide, nameInVault)
    }

    private fun HlcResult?.done() = check(this is HlcResult.Issued) { "nothing was written: $this" }

    private suspend fun SyncedDevice.accountOf(home: Home) = (registry.open(home.source)?.secrets as? SourceSecrets.Xtream)?.let { it.username to it.password }

    /** A change that one of the two makes and the other waits for. */
    private class Step(val name: String, val by: Role, val change: suspend SyncedDevice.(Home) -> Unit, val isSeen: suspend SyncedDevice.(Home) -> Boolean)

    private val soon = Clock.System.now() + 10.hours

    /** Every type of change that a screen of the app writes. Each is made with what the ones above left. */
    private val steps = listOf(
        Step("source", Role.FIRST, { registry.update(it.source, "Renamed", SourceAddress("renamed.invalid"), null, SourceSecrets.Xtream("later-user", "later-pass")) }) { home ->
            registry.all().single().name == "Renamed" && accountOf(home) == ("later-user" to "later-pass")
        },
        Step("source-offset", Role.SECOND, { registry.setOffset(it.source, 60) }) { registry.all().single().offset_minutes == 60L },
        Step("guide", Role.SECOND, { guides.update(it.guide, 30, 86_400_000, newUrl = "https://renamed.invalid/fictive-guide.xml") }) { home ->
            guides.get(home.guide)?.let { it.url == "https://renamed.invalid/fictive-guide.xml" && it.offsetMinutes == 30 } == true
        },
        Step("guide-link", Role.FIRST, { guides.link(it.source, guides.add("https://other.invalid/fictive-guide.xml"), GuideOrigin.MANUAL) }) { guides.guidesOf(it.source).size == 2 },
        Step("guide-link-taken", Role.SECOND, { guides.unlink(it.source, it.guide) }) { guides.guidesOf(it.source).size == 1 },
        Step("profile", Role.SECOND, { profiles.rename(it.viewer, "Zoe") }) { home -> profiles.all().any { it.id == home.viewer && it.name == "Zoe" } },
        Step("profile-new", Role.FIRST, { checkNotNull(profiles.create("Guest")) }) { profiles.all().any { it.name == "Guest" } },
        Step("profile-deleted", Role.SECOND, { check(profiles.delete(profiles.all().first { it.name == "Guest" }.id) == ProfileChange.DONE) }) { profiles.all().none { it.name == "Guest" } },
        Step("favourite", Role.FIRST, { editor.profile(it.viewer).addFavourite(Delivered(it.one, "One")).done() }) { it.one in editor.profile(it.viewer).favourites() },
        Step("favourite-place", Role.SECOND, { editor.profile(it.viewer).place(OrderContainer.Favourites, it.one, FractionalIndex.between(null, null)).done() }) {
            it.one in editor.profile(it.viewer).positions(OrderContainer.Favourites)
        },
        Step("favourite-taken", Role.SECOND, { editor.profile(it.viewer).removeFavourite(it.one).done() }) { editor.profile(it.viewer).favourites().isEmpty() },
        Step("hidden", Role.FIRST, { editor.profile(it.viewer).hide(Delivered(it.two, "Two")).done() }) { it.two in editor.profile(it.viewer).hidden() },
        Step("shown-again", Role.SECOND, { editor.profile(it.viewer).show(it.two).done() }) { editor.profile(it.viewer).hidden().isEmpty() },
        Step("channel", Role.SECOND, { editor.profile(it.viewer).correctChannel(Delivered(it.one, "One"), ChannelCorrection.Logo(LOGO)).done() }) {
            editor.household.channel(it.one).logoUrl == LOGO
        },
        Step("group", Role.FIRST, { editor.profile(it.viewer).correctGroup(it.group, GroupCorrection.Name("Fictive news")).done() }) { editor.household.group(it.group.item).name == "Fictive news" },
        Step("ranking", Role.FIRST, { editor.profile(it.viewer).setRanking(ChannelRanking.THEME).done() }) { editor.profile(it.viewer).layout().ranking == ChannelRanking.THEME },
        Step("own-group", Role.SECOND, { editor.profile(it.viewer).createGroup("Mine", null, listOf(Delivered(it.one, "One"))).result.done() }) { home ->
            val mine = editor.profile(home.viewer)
            mine.groups().any { (group, state) -> state.name == "Mine" && mine.members(group) == setOf(home.one) }
        },
        Step("playlist", Role.FIRST, { editor.profile(it.viewer).playlists.create("Evening", listOf(Delivered(it.two, "Two"))).result.done() }) { home ->
            val lists = editor.profile(home.viewer).playlists
            lists.all().any { (id, list) -> list.name == "Evening" && lists.members(id) == listOf(home.two) }
        },
        Step("title-favourite", Role.SECOND, { editor.profile(it.viewer).titles.addFavourite(it.movie, "The Film").done() }) { home ->
            home.movie.encode() in texts("SELECT element FROM overlay_set WHERE removed_at IS NULL")
        },
        Step("title-list", Role.FIRST, { editor.profile(it.viewer).titles.create(TitleKind.MOVIES, "To see", it.movie to "The Film").result.done() }) { home ->
            editor.profile(home.viewer).titles.playlists().any { it.name == "To see" && it.titles == listOf(home.movie) }
        },
        Step("history", Role.SECOND, { history.add(it.viewer, it.two, 1.minutes) }) { it.two in history.latest(it.viewer).first() },
        Step("history-cleared", Role.FIRST, { history.clear(it.viewer) }) { history.latest(it.viewer).first().isEmpty() },
        Step("movie", Role.SECOND, { movies.write(it.viewer, it.source, "m/1", 5_000, 60_000) }) { movies.read(it.viewer, it.source, "m/1")?.positionMs == 5_000L },
        Step("movie-ended", Role.FIRST, { movies.writeSeen(it.viewer, it.source, "m/1") }) { movies.read(it.viewer, it.source, "m/1") == null },
        Step("episode", Role.FIRST, { episodes.write(it.viewer, it.source, "s/1", "e/2", 7_000, 60_000) }) {
            episodes.read(it.viewer, it.source, "s/1", "e/2")?.positionMs == 7_000L && episodes.last(it.viewer, it.source, "s/1") == "e/2"
        },
        Step("episode-seen", Role.SECOND, { episodes.writeSeen(it.viewer, it.source, "s/1", "e/2") }) {
            episodes.seenOf(it.viewer, it.source, "s/1").first() == setOf("e/2") && episodes.read(it.viewer, it.source, "s/1", "e/2") == null
        },
        Step("series-taken-out", Role.FIRST, { checkNotNull(episodes.take(it.viewer, it.source, "s/1")) }) { episodes.last(it.viewer, it.source, "s/1") == null },
        Step("reminder", Role.FIRST, { check(reminders.add(it.viewer, it.one, it.film(soon)) == ReminderEnd.DONE) }) { home ->
            reminders.follow(home.viewer, "en").first().any { it.channel == home.one && it.wantedTitle == FILM }
        },
        Step("reminder-taken-off", Role.SECOND, { reminders.remove(it.viewer, reminders.follow(it.viewer, "en").first().single().id) }) { reminders.follow(it.viewer, "en").first().isEmpty() },
        // The one that is set from elsewhere uses the value from then on.
        Step("device-set-from-the-other", Role.SECOND, { overlay.write(SharedRecord.Device(it.first).encode(), mapOf("set/${StartScreenStore.SETTING_KEY}" to OverlayValue.Text(StartScreen.GUIDE.id))).done() }) {
            StartScreenStore(settings).load() == StartScreen.GUIDE
        },
        Step("device-setting", Role.FIRST, { ScreenMarginStore(settings).save(3) }) {
            overlay.read(SharedRecord.Device(it.first).encode())["set/${ScreenMarginStore.SETTING_KEY}"]?.value == OverlayValue.Integer(3)
        },
        Step("source-deleted", Role.FIRST, { registry.delete(it.source) }) { registry.all().isEmpty() },
    )

    /** From just before one device writes it to when the other one reads it, both told to one clock: what is measured is never less than the delay. */
    @Test
    fun aChangeOfEachTypeIsOnTheOtherDeviceWithinTwoSeconds() = play("each-type") {
        if (!isFirst) device.start(scope)
        val late = mutableListOf<String>()
        for (step in steps) {
            device.settle()
            val isMine = step.by == role
            if (!isMine) assertFalse("${step.name} is seen before it is made", step.isSeen(device, home))
            meet("ready-${step.name}")
            if (isMine) {
                meeting.say("made-${step.name}")
                step.change(device, home)
                meeting.hear("seen-${step.name}", GIVE_UP + 30.seconds)
            } else {
                val isSeen = device.await(GIVE_UP) { step.isSeen(this, home) }
                val delay = (meeting.say("seen-${step.name}") - meeting.hear("made-${step.name}", 10.seconds).at).toInt()
                Log.i(TAG, "two devices: ${step.name} ${if (isSeen) "seen after $delay ms" else "NOT SEEN after $delay ms"}")
                if (!isSeen || delay >= LIMIT_MS) late += "${step.name}: ${if (isSeen) "$delay ms" else "never"}"
            }
        }
        assertEquals("not on the ${role.label} device within $LIMIT_MS ms", emptyList<String>(), late)
        assertSame()
    }

    /** Both changed the same things and others while they were apart. */
    @Test
    fun whatBothChangedWhileApartIsTheSameOnBothOnceTheyExchange() = play("apart") {
        if (!isFirst) device.start(scope)
        assertSame()
        device.stop()
        meet("apart")
        // One after the other, each on its own: the later changes of a device then all come after those of the other one, though their clocks may differ a little.
        if (!isFirst) {
            meeting.hear("first-is-done", 2.minutes)
            delay(APART)
        }

        val mine = role.label
        val number = if (isFirst) 1 else 2
        val profile = device.editor.profile(home.viewer)
        with(device) {
            // The same fields, by both.
            registry.update(home.source, "Panel $mine", SourceAddress("$mine.invalid"), null, SourceSecrets.Xtream("$mine-user", "$mine-pass"))
            guides.update(home.guide, 30 * number, 86_400_000)
            profiles.rename(home.viewer, "Viewer $mine")
            profile.correctChannel(Delivered(home.one, "One"), ChannelCorrection.Logo("https://$mine.invalid/logo.png")).done()
            profile.setRanking(if (isFirst) ChannelRanking.THEME else ChannelRanking.COUNTRY).done()
            history.add(home.viewer, home.one, number.minutes)
            movies.write(home.viewer, home.source, "m/both", 1_000L * number, 60_000)
            episodes.write(home.viewer, home.source, "s/both", "e/$number", 1_000L * number, 60_000)
            check(reminders.add(home.viewer, home.one, home.film(Instant.fromEpochSeconds(FILM_TIME))) == ReminderEnd.DONE)
            // Of its own, by each.
            profile.addFavourite(Delivered(Channel(home.source, mine), mine)).done()
            profile.hide(Delivered(Channel(home.source, "hidden-$mine"), mine)).done()
            profile.createGroup("Group $mine", null, listOf(Delivered(home.one, "One"))).result.done()
            profile.playlists.create("List $mine", listOf(Delivered(home.two, "Two"))).result.done()
            profile.titles.addFavourite(Title(TitleKind.MOVIES, home.source, "m/$mine"), "Film $mine").done()
            checkNotNull(profiles.create("Guest $mine"))
            guides.link(home.source, guides.add("https://$mine.invalid/own-guide.xml"), GuideOrigin.MANUAL)
            movies.write(home.viewer, home.source, "m/$mine", 3_000, 60_000)
            episodes.writeSeen(home.viewer, home.source, "s/both", "e/seen-$mine")
            ScreenMarginStore(settings).save(number)
        }
        if (isFirst) meeting.say("first-is-done")
        meet("changed")

        device.start(scope)
        val time = measureTime { assertSame() }
        Log.i(TAG, "two devices: the same on both after both changed everything apart, $time with the wait for calm")
        val both = Role.entries.map { it.label }
        with(device) {
            assertEquals(both.map { Channel(home.source, it) }.toSet(), profile.favourites())
            assertEquals(both.map { Channel(home.source, "hidden-$it") }.toSet(), profile.hidden())
            assertEquals(both.map { "Group $it" }.toSet(), profile.groups().values.map { it.name }.toSet())
            assertEquals(both.map { "List $it" }.toSet(), profile.playlists.all().values.map { it.name }.toSet())
            assertEquals(both.map { "Guest $it" }.toSet(), profiles.all().map { it.name }.filter { it.startsWith("Guest") }.toSet())
            assertEquals(3, guides.guidesOf(home.source).size)
            both.forEach { assertEquals(3_000L, movies.read(home.viewer, home.source, "m/$it")?.positionMs) }
            assertEquals(both.map { "e/seen-$it" }.toSet(), episodes.seenOf(home.viewer, home.source, "s/both").first())
            // One and the same, asked for twice.
            assertEquals(1, reminders.follow(home.viewer, "en").first().size)
            // The name, the address and the account of one of the two, never of both.
            val winner = both.single { registry.all().single().name == "Panel $it" }
            assertEquals("$winner-user" to "$winner-pass", accountOf(home))
        }
    }

    /** The first loses the network in the middle of its entries, then once they are all there and before it is told. */
    @Test
    fun whatIsCutHalfWayIsThereOnceTheNetworkIsBack() = play("cut") {
        if (!isFirst) device.start(scope)
        assertSame()
        if (isFirst) device.cuts.next(Cuts.Cut.HALF_WAY, Cuts.Cut.BEFORE_THE_ANSWER)
        meet("cut")
        if (isFirst) {
            val channels = List(CUT_CHANNELS) { Delivered(Channel(home.source, "cut-$it"), "Channel $it", isLogoKnown = false) }
            device.editor.profile(home.viewer).correctChannels(channels, ChannelCorrection.Logo(LOGO)).done()
            device.profiles.rename(home.viewer, "After the cut")
            assertTrue("never cut", device.await(1.minutes) { cuts.count == 2 })
        }
        meet("was-cut")
        assertSame()
        assertEquals("After the cut", device.profiles.all().first { it.id == home.viewer }.name)
        assertEquals("$CUT_CHANNELS", device.texts("SELECT count(*) FROM overlay_field WHERE field = 'logo'").single())
        if (isFirst) assertEquals(2, device.cuts.count)
    }

    /** The second is a new device, and gets the ten thousand changes that the household made before it came. */
    @Test
    fun tenThousandRecordsAreOnANewDeviceWithinTheirBudget() = play(
        "ten-thousand",
        isJoiningLater = true,
        before = { home ->
            // Each of them two records of the journal: what the provider calls it, and its picture.
            val channels = List(RECORDS / 2) { Delivered(Channel(home.source, "many-$it"), "Channel $it", isLogoKnown = false) }
            editor.profile(home.viewer).correctChannels(channels, ChannelCorrection.Logo(LOGO)).done()
        },
    ) {
        if (isFirst) {
            meeting.hear("read", 4.minutes)
        } else {
            val time = measureTime {
                device.start(scope)
                device.caughtUp(3.minutes)
            }
            val held = device.texts("SELECT count(*) FROM overlay_field WHERE instr(record_id, '/many-') > 0").single().toInt()
            Log.i(TAG, "two devices: $held records on a new device in $time (budget $RECORDS_BUDGET on this emulator)")
            meeting.say("read")
            assertEquals(RECORDS, held)
            assertTrue("$held records took $time, budget $RECORDS_BUDGET", time < RECORDS_BUDGET)
        }
    }

    private companion object {
        /** The one run-two-emulators.sh keeps the measures of. */
        const val TAG = "QorvelBench"
        const val LOGO = "https://example.invalid/fictive.png"
        const val FILM = "The Film"

        /** 2099: still to come whenever the tests run. */
        const val FILM_TIME = 4_070_908_800L
        const val LIMIT_MS = 2_000
        const val CUT_CHANNELS = 300
        const val ROUNDS = 10
        const val RECORDS = 10_000

        /** 10 s on the slowest box, which is three times as slow as this emulator (CALIBRATION in benchmark/check-budgets.py). */
        val RECORDS_BUDGET = 10.seconds / 3
        val GIVE_UP = 20.seconds
        val APART = 3.seconds
    }
}
