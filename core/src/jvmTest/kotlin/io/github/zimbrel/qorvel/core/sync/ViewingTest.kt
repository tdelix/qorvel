package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the exchanges leave to what the viewer watches. */
class ViewingTest : SyncBench() {
    private lateinit var engine: SyncEngine
    private val asked = mutableListOf<String>()

    private fun CoroutineScope.launch(device: JournalBench): Job {
        storage.before = { asked += it }
        val launched = device.engine(storage)
        engine = launched
        return launch { launched.run() }
    }

    private suspend fun JournalBench.name(channel: String, name: String) = overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()

    private suspend fun JournalBench.nameOf(channel: String) = (overlay.read("channel_meta/S/$channel")["name"]?.value as? OverlayValue.Text)?.value

    @Test
    fun nothingIsAskedWhileAChannelOpens() = test {
        val app = launch(tv)
        delay(2.seconds)
        tv.viewing.value = Viewing.OPENING
        asked.clear()
        tv.name("one", "One")
        delay(20.seconds)
        assertEquals(emptyList(), asked)
        assertEquals(1, storage.listeners, "what is connected stays")
        tv.viewing.value = Viewing.PLAYING
        delay(1.seconds)
        assertEquals(emptySet(), tv.waiting())
        assertEquals(1, storage.entries.size)
        app.cancelAndJoin()
    }

    @Test
    fun whatIsUnderWayAsAChannelOpensIsCutAndAskedAgain() = test {
        val app = launch(tv)
        delay(2.seconds)
        storage.before = { asked += it; if (it == FakeStorage.APPEND && tv.viewing.value == Viewing.NOTHING) awaitCancellation() }
        tv.name("one", "One")
        delay(5.seconds)
        assertEquals(1, storage.atOnce)
        tv.viewing.value = Viewing.OPENING
        delay(1.milliseconds)
        assertEquals(0, storage.atOnce)
        asked.clear()
        delay(20.seconds)
        assertEquals(emptyList(), asked)
        tv.viewing.value = Viewing.PLAYING
        delay(1.seconds)
        assertEquals(1, storage.entries.size)
        assertEquals(emptySet(), tv.waiting())
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
    }

    /** The app opens on a channel. */
    @Test
    fun anExchangeThatStartsUnderAnOpeningWaitsAndIsConnectedToAfterIt() = test {
        tv.viewing.value = Viewing.OPENING
        val app = launch(tv)
        delay(20.seconds)
        assertEquals(emptyList(), asked)
        assertEquals(0, storage.listeners)
        tv.viewing.value = Viewing.NOTHING
        delay(1.seconds)
        assertEquals(1, storage.listeners)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
    }

    @Test
    fun aGestureLeavesWhileSomethingPlays() = test {
        val app = launch(tv)
        delay(2.seconds)
        tv.viewing.value = Viewing.PLAYING
        tv.name("one", "One")
        delay(1.seconds)
        assertEquals(1, storage.entries.size)
        assertEquals(emptySet(), tv.waiting())
        app.cancelAndJoin()
    }

    @Test
    fun aSnapshotIsPublishedOnceNothingPlaysAndNotBefore() = test {
        open(tv)
        tv.name("one", "One")
        open(tv)
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        tv.viewing.value = Viewing.PLAYING
        val app = launch(tv)
        tv.name("one", "Two")
        delay(1.hours)
        assertEquals(2, storage.entries.size, "what is short goes on")
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        assertEquals(0, storage.snapshots.size)
        assertTrue(FakeStorage.PUBLISH !in asked)
        tv.viewing.value = Viewing.NOTHING
        delay(3.seconds)
        assertEquals(1, storage.snapshots.size)
        app.cancelAndJoin()
    }

    @Test
    fun aSnapshotThatIsBeingPublishedGivesWayAndIsPublishedAfter() = test {
        open(tv)
        tv.name("one", "One")
        open(tv)
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        var tries = 0
        val app = launch(tv)
        storage.before = { if (it == FakeStorage.PUBLISH && ++tries == 1) awaitCancellation() }
        delay(3.seconds)
        assertEquals(1, storage.atOnce)
        tv.viewing.value = Viewing.OPENING
        delay(1.seconds)
        assertEquals(0, storage.atOnce)
        tv.viewing.value = Viewing.PLAYING
        delay(1.hours)
        assertEquals(1, tries)
        tv.viewing.value = Viewing.NOTHING
        delay(3.seconds)
        assertEquals(1, storage.snapshots.size)
        app.cancelAndJoin()
    }

    private suspend fun fillTheJournal(size: Int = ENTRIES) {
        repeat(size) {
            tv.name("$it", "One")
            tv.seal()
        }
        open(tv)
        assertEquals(size, storage.entries.size)
    }

    /** What stands for the beginning of the journal as well. */
    @Test
    fun theJournalIsReadAgainFromItsBeginningOnceNothingPlays() = test {
        open(phone)
        fillTheJournal()
        // As once an update of the app reads what the former one refused.
        phone.sql("DELETE FROM sync_cursor")
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(tv)
        storage.purged = storage.entries.size
        phone.viewing.value = Viewing.PLAYING
        storage.readFrom.clear()
        val app = launch(phone)
        delay(1.hours)
        assertEquals(emptyList(), storage.readFrom)
        assertTrue(FakeStorage.ATTACHMENT !in asked)
        assertEquals(SyncState.YIELDING, engine.state.value, "it is told that it waits, and for what")
        phone.viewing.value = Viewing.NOTHING
        delay(5.seconds)
        assertEquals("One", phone.nameOf("${ENTRIES - 1}"))
        assertTrue(FakeStorage.ATTACHMENT in asked)
        app.cancelAndJoin()
    }

    @Test
    fun aLongReadingGivesWayAndGoesOnFromThere() = test {
        open(phone)
        fillTheJournal(LONG)
        storage.readFrom.clear()
        val app = launch(phone)
        storage.before = { if (it == FakeStorage.READ && storage.readFrom.size == 2 && phone.viewing.value == Viewing.NOTHING) awaitCancellation() }
        delay(3.seconds)
        phone.viewing.value = Viewing.OPENING
        delay(1.seconds)
        phone.viewing.value = Viewing.PLAYING
        delay(1.hours)
        assertEquals(listOf<String?>("0", "20"), storage.readFrom)
        assertEquals(0, storage.atOnce)
        assertEquals("One", phone.nameOf("0"), "what was read is here")
        assertEquals(SyncState.YIELDING, engine.state.value)
        storage.before = {}
        phone.viewing.value = Viewing.NOTHING
        delay(5.seconds)
        assertEquals(listOf<String?>("0", "20", "40"), storage.readFrom.take(3))
        assertEquals("One", phone.nameOf("${LONG - 1}"))
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
    }

    /** A screen that opens nothing before it heard of the others gets all that they told, however long. */
    @Test
    fun aLongReadingGoesToItsEndWhileAScreenAwaitsWhatItTells() = test {
        open(phone)
        fillTheJournal(LONG)
        val priority = PlaybackPriority()
        val following = launch { priority.viewing.collect { phone.viewing.value = it } }
        val screen = launch { launch { priority.playing() }; priority.awaitingNews() }
        delay(1.milliseconds)
        assertTrue(priority.isPlaying)
        val app = launch(phone)
        delay(5.seconds)
        assertEquals("One", phone.nameOf("${LONG - 1}"))
        listOf(app, screen, following).forEach { it.cancelAndJoin() }
    }

    /** The app was stopped in the middle of it: nothing but the length of what is left tells that it is one. */
    @Test
    fun aLongReadingGivesWayAfterTheAppStartsAgainToo() = test {
        open(phone)
        fillTheJournal(LONG)
        val before = launch(phone)
        storage.before = { if (it == FakeStorage.READ && phone.reception().position(storage.id) == "20") awaitCancellation() }
        delay(3.seconds)
        before.cancelAndJoin()
        storage.readFrom.clear()

        phone.viewing.value = Viewing.PLAYING
        val app = launch(phone)
        delay(1.hours)
        assertEquals(listOf<String?>("20", "40"), storage.readFrom)
        phone.viewing.value = Viewing.NOTHING
        delay(5.seconds)
        assertEquals(listOf<String?>("60", "80"), storage.readFrom.drop(2).take(2))
        assertEquals("One", phone.nameOf("${LONG - 1}"))
        app.cancelAndJoin()
    }

    /** Whoever joins a vault while a channel plays looks for what is in it: neither the channel nor its end is waited for, and what this device had goes to the others. */
    @Test
    fun theFirstReadingGoesToItsEndWhileAChannelPlays() = test {
        fillTheJournal(LONG)
        phone.name("mine", "Mine")
        phone.viewing.value = Viewing.PLAYING
        val read = mutableListOf<Duration>()
        val app = launch(phone)
        storage.before = { if (it == FakeStorage.READ) read += storage.now() }
        delay(10.seconds)
        assertEquals("One", phone.nameOf("${LONG - 1}"))
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        assertEquals(emptySet(), phone.waiting())
        assertEquals(LONG + 1, storage.entries.size, "what this device had is told")
        assertTrue(read.zipWithNext { one, next -> next - one }.take(LONG / 20).all { it >= SyncEngine.BREATH }, "$read")
        assertEquals(1, storage.mostAtOnce)
        app.cancelAndJoin()
        open(tv)
        assertEquals("Mine", tv.nameOf("mine"))

        // The next long one is none that anybody waits for.
        repeat(LONG) {
            tv.name("$it", "Two")
            tv.seal()
        }
        open(tv)
        val later = launch(phone)
        delay(1.hours)
        assertEquals("One", phone.nameOf("${LONG - 1}"))
        assertEquals(SyncState.YIELDING, engine.state.value)
        later.cancelAndJoin()
    }

    /** What stands for a journal that is gone is long to read as well. */
    @Test
    fun theFirstReadingTakesTheSnapshotWhileAChannelPlays() = test {
        fillTheJournal()
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(tv)
        storage.purged = storage.entries.size
        phone.viewing.value = Viewing.PLAYING
        val app = launch(phone)
        delay(5.seconds)
        assertTrue(FakeStorage.ATTACHMENT in asked)
        assertEquals("One", phone.nameOf("${ENTRIES - 1}"))
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
    }

    /** What opens goes before all the rest, the first reading as well. */
    @Test
    fun theFirstReadingGivesWayToAChannelThatOpens() = test {
        fillTheJournal(LONG)
        phone.viewing.value = Viewing.PLAYING
        storage.readFrom.clear()
        val app = launch(phone)
        storage.before = { if (it == FakeStorage.READ && storage.readFrom.lastOrNull() == "20" && phone.viewing.value == Viewing.PLAYING) awaitCancellation() }
        delay(5.seconds)
        assertEquals(1, storage.atOnce)
        phone.viewing.value = Viewing.OPENING
        delay(1.milliseconds)
        assertEquals(0, storage.atOnce)
        val requests = storage.requests.size
        delay(20.seconds)
        assertEquals(requests, storage.requests.size)
        storage.before = {}
        phone.viewing.value = Viewing.PLAYING
        delay(5.seconds)
        assertEquals("One", phone.nameOf("${LONG - 1}"))
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
    }

    /** Joined, looked at, and the app closed before the end: the next launch goes on beside what plays then. */
    @Test
    fun theFirstReadingGoesOnWithTheNextLaunchOfTheApp() = test {
        fillTheJournal(LONG)
        phone.viewing.value = Viewing.PLAYING
        storage.readFrom.clear()
        val before = launch(phone)
        storage.before = { if (it == FakeStorage.READ && storage.readFrom.lastOrNull() == "20") awaitCancellation() }
        delay(5.seconds)
        before.cancelAndJoin()
        assertNull(phone.nameOf("${LONG - 1}"))

        val app = launch(phone)
        delay(5.seconds)
        assertEquals("One", phone.nameOf("${LONG - 1}"))
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        assertEquals(emptyList(), phone.texts("SELECT key FROM device_setting WHERE key LIKE 'vault_first_reading%'"))
        app.cancelAndJoin()
    }

    /** The phone was up to date; a snapshot then takes the place of what the television wrote since. */
    private suspend fun leaveASnapshotToTake() {
        exchange()
        tv.name("one", "One")
        open(tv)
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(tv)
        assertEquals(1, storage.snapshots.size)
        storage.purged = storage.entries.size
    }

    @Test
    fun aGestureLeavesThoughASnapshotWaitsForTheEndOfWhatPlays() = test {
        leaveASnapshotToTake()
        val told = storage.entries.size
        phone.viewing.value = Viewing.PLAYING
        phone.name("two", "Two")
        val app = launch(phone)
        delay(5.seconds)
        assertEquals(told + 1, storage.entries.size, "what waited as the app started")
        phone.name("three", "Three")
        delay(5.seconds)
        assertEquals(told + 2, storage.entries.size, "what is done meanwhile")
        assertEquals(emptySet(), phone.waiting())
        val requests = storage.requests.size
        delay(1.hours)
        assertEquals(requests, storage.requests.size, "it is not asked again and again")
        assertTrue(FakeStorage.ATTACHMENT !in asked)
        assertNull(phone.nameOf("one"))

        phone.viewing.value = Viewing.NOTHING
        delay(5.seconds)
        assertEquals("One", phone.nameOf("one"))
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
        exchange()
        assertSame()
    }

    /** What is sent before a device is out is read by it. */
    @Test
    fun aGestureWaitsForWhoeverIsToLeaveTheVault() = test {
        leaveASnapshotToTake()
        val told = storage.entries.size
        phone.viewing.value = Viewing.PLAYING
        phone.name("two", "Two")
        val app = launch(phone)
        engine.revoke(setOf(tv.id))
        delay(1.minutes)
        assertEquals(told, storage.entries.size)
        phone.viewing.value = Viewing.NOTHING
        delay(1.minutes)
        assertEquals(told + 1, storage.entries.size)
        assertEquals(emptySet(), phone.waiting())
        app.cancelAndJoin()
    }

    private companion object {
        const val ENTRIES = 45

        /** More than what is short. */
        const val LONG = 85
    }
}
