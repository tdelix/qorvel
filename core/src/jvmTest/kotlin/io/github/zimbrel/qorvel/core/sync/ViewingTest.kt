package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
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

    private suspend fun fillTheJournal() {
        repeat(ENTRIES) {
            tv.name("$it", "One")
            tv.seal()
        }
        open(tv)
        assertEquals(ENTRIES, storage.entries.size)
    }

    /** What stands for the beginning of the journal as well. */
    @Test
    fun theJournalIsReadFromItsBeginningOnceNothingPlays() = test {
        fillTheJournal()
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(tv)
        storage.purged = storage.entries.size
        phone.viewing.value = Viewing.PLAYING
        storage.readFrom.clear()
        val app = launch(phone)
        delay(1.hours)
        assertEquals(emptyList(), storage.readFrom)
        assertTrue(FakeStorage.ATTACHMENT !in asked)
        assertEquals(SyncState.EXCHANGING, engine.state.value)
        phone.viewing.value = Viewing.NOTHING
        delay(5.seconds)
        assertEquals("One", phone.nameOf("${ENTRIES - 1}"))
        assertTrue(FakeStorage.ATTACHMENT in asked)
        app.cancelAndJoin()
    }

    @Test
    fun aLongReadingGivesWayAndGoesOnFromThere() = test {
        fillTheJournal()
        storage.readFrom.clear()
        val app = launch(phone)
        storage.before = { if (it == FakeStorage.READ && storage.readFrom.size == 1 && phone.viewing.value == Viewing.NOTHING) awaitCancellation() }
        delay(3.seconds)
        phone.viewing.value = Viewing.OPENING
        delay(1.seconds)
        phone.viewing.value = Viewing.PLAYING
        delay(1.hours)
        assertEquals(listOf<String?>(null), storage.readFrom)
        assertEquals(0, storage.atOnce)
        assertEquals("One", phone.nameOf("0"), "what was read is here")
        storage.before = {}
        phone.viewing.value = Viewing.NOTHING
        delay(5.seconds)
        assertEquals(listOf(null, "20", "40"), storage.readFrom.take(3))
        assertEquals("One", phone.nameOf("${ENTRIES - 1}"))
        app.cancelAndJoin()
    }

    private companion object {
        const val ENTRIES = 45
    }
}
