package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.closedSources
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.InSource
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.SAID
import io.github.zimbrel.qorvel.core.profile.ChildAnswer
import io.github.zimbrel.qorvel.core.profile.ChildCreation
import io.github.zimbrel.qorvel.core.profile.ChildSourceAnswers
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The sources deleted since a backup was made, that it brings back once there is a list for each. Fictive values only. */
class BroughtBackTest {
    private val drivers = List(2) { inMemoryDriver() }
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var tv: JournalBench
    private lateinit var words: String
    private lateinit var child: String

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(drivers[0], clock, io)
        tv.profiles.ensureDefault()
        words = tv.makeVault()
        // The adult is the first one, whoever watches being asked for no PIN.
        later()
        child = assertIs<ChildCreation.Created>(tv.answers().createChild("Zoé", tv.pins.secretOf(Pin.of("1234")!!))).id
        body()
    }

    private fun later() {
        clock.instant += 1.minutes
    }

    private fun JournalBench.answers() = ChildSourceAnswers(database, clock, { hlc }, { guard }, io, isListPerSource = true)

    private suspend fun JournalBench.answer(source: String, isAllowed: Boolean) = later().also { assertEquals(ChildAnswer.DONE, answers().answer(child, source, isAllowed)) }

    private suspend fun JournalBench.panel(name: String): String {
        val id = registry.add(name, SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "pass of $name"))
        // One never read is left out of a backup.
        sql("UPDATE source SET last_refreshed_at = 1 WHERE id = '$id'")
        later()
        return id
    }

    private suspend fun JournalBench.delete(source: String) = later().also { registry.delete(source) }.also { later() }

    private suspend fun JournalBench.export() = later().let { Buffer().also { assertEquals(ExportOutcome.Done(emptyList()), backup.export(it)) }.readByteArray() }

    private suspend fun JournalBench.import(file: ByteArray) = assertEquals(ImportOutcome.DONE, backupOfLists.import(Buffer().apply { write(file) }, words))

    /** The sources of the device by their name, and whether the child is shown each. */
    private fun JournalBench.shown(): Map<String, Boolean> = database.transactionWithResult {
        val closed = database.closedSources(child, isListPerSource = true)
        database.sourceQueries.selectAll().executeAsList().associate { it.name to (it.id !in closed) }
    }

    private suspend fun JournalBench.only() = registry.all().single().id

    @Test
    fun aRefusedSourceComesBackClosedUntilAParentSaysYes() = test {
        val source = tv.panel("Panel")
        tv.answer(source, isAllowed = false)
        val file = tv.export()
        tv.delete(source)
        tv.import(file)

        val back = tv.only()
        assertNotEquals(source, back, "a deletion is for good")
        assertEquals("pass of Panel", tv.secrets.get(SecretField.PASSWORD.keyOf(back)))
        assertEquals(mapOf("Panel" to false), tv.shown())
        tv.answer(back, isAllowed = true)
        assertEquals(mapOf("Panel" to true), tv.shown())
    }

    /** Nobody answered about it since. */
    @Test
    fun anAllowedSourceIsReviewedToo() = test {
        val source = tv.panel("Panel")
        tv.answer(source, isAllowed = true)
        assertEquals(mapOf("Panel" to true), tv.shown())
        val file = tv.export()
        tv.delete(source)
        tv.import(file)
        assertEquals(mapOf("Panel" to false), tv.shown())
        assertEquals(listOf("0"), tv.texts("SELECT value_integer || '' FROM overlay_field WHERE record_id = 'child_sources/$child' AND field = 'allowed/${tv.only()}'"))
    }

    @Test
    fun whatWasOfItFollows() = test {
        val source = tv.panel("Panel")
        val viewer = tv.profiles.current().id
        val one = Channel(source, "one")
        tv.editor.profile(viewer).addFavourite(Delivered(one, "One"))
        tv.editor.profile(viewer).hide(Delivered(Channel(source, "two"), "Two"))
        val at = tv.stamp()
        tv.database.transaction {
            OverlayRows(tv.database).keepEntries(listOf(OverlaySetEntry("hidden/$viewer", InSource(source, Country("BE")).encode(), at, null)), isOwn = true)
        }
        tv.history.add(viewer, one, 5.minutes)
        tv.movies.write(viewer, source, "m1", 5_000, 90_000)
        tv.episodes.writeSeen(viewer, source, "s1", "e1")
        val file = tv.export()
        tv.delete(source)
        assertEquals(emptyList(), tv.texts("SELECT channel_key FROM history"))
        tv.import(file)

        val back = tv.only()
        assertEquals(setOf(Channel(back, "one")), tv.editor.profile(viewer).favourites())
        assertEquals(setOf(Channel(back, "two").encode(), InSource(back, Country("BE")).encode()), tv.texts("SELECT element FROM overlay_set WHERE record_id = 'hidden/$viewer' AND removed_at IS NULL").toSet())
        assertEquals(listOf("$back one"), tv.texts("SELECT source_id || ' ' || channel_key FROM history"))
        assertEquals(listOf("$back m1"), tv.texts("SELECT source_id || ' ' || movie_key FROM movie_resume"))
        assertEquals(listOf("$back e1"), tv.texts("SELECT source_id || ' ' || episode_key FROM episode_seen"))
    }

    @Test
    fun theSameFileBringsItBackOnce() = test {
        val source = tv.panel("Panel")
        val file = tv.export()
        tv.delete(source)
        tv.import(file)
        val back = tv.only()
        tv.answer(back, isAllowed = true)
        later()
        tv.import(file)
        assertEquals(back, tv.only())
        assertEquals(mapOf("Panel" to true), tv.shown(), "what was answered since stands")

        tv.delete(back)
        tv.import(file)
        assertTrue(tv.only() !in setOf(source, back))
        assertEquals(mapOf("Panel" to false), tv.shown())
    }

    /** Before, the merge of a source that is allowed with it had it closed: so it is once it comes back, until a parent answers about them both. */
    @Test
    fun aSourceComesBackWithWhatWasRefusedOfThoseMergedIntoIt() = test {
        val refused = tv.panel("Refused")
        val source = tv.panel("Panel")
        tv.answer(source, isAllowed = true)
        tv.answer(refused, isAllowed = false)
        val before = tv.export()
        later()
        tv.receiver.receive(
            ReceivedRecords(
                listOf(OverlayField("source_twins/$source", "merged/$refused", SAID, tv.stamp())),
                listOf(OverlaySetEntry(OverlayRecord.DeletedSources.encode(), OverlayRecord.DeletedSources.elementOf(refused), tv.stamp(), null)),
            ),
        )
        assertEquals(mapOf("Panel" to false), tv.shown())
        tv.delete(source)
        tv.import(before)

        assertEquals(mapOf("Panel" to false), tv.shown(), "one that went into another does not come back beside it")
        tv.answer(tv.only(), isAllowed = true)
        assertEquals(mapOf("Panel" to true), tv.shown())
        // What was refused of them no longer stands: another merge does not close it again.
        val said = tv.texts("SELECT DISTINCT value_integer || '' FROM overlay_field WHERE record_id = 'child_sources/$child' AND field IN ('allowed/$refused', 'allowed/${tv.only()}')")
        assertEquals(listOf("1"), said)
    }

    /** The file knows a child that the device does not have yet. */
    @Test
    fun aVaultTakenBackBringsBackWhatWasDeletedOnTheDevice() = test {
        val source = tv.panel("Panel")
        tv.answer(source, isAllowed = true)
        val file = tv.export()
        val blank = JournalBench.launch(drivers[1], clock, io, "8d1f4b20-6c3e-4f5a-9b77-1c2d3e4f5a6b")
        blank.profiles.ensureDefault()
        val at = blank.stamp()
        blank.database.transaction {
            OverlayRows(blank.database).keepEntries(listOf(OverlaySetEntry(OverlayRecord.DeletedSources.encode(), OverlayRecord.DeletedSources.elementOf(source), at, null)), isOwn = true)
        }
        later()
        assertIs<RestoreReading.Found>(blank.restoreOfLists.read(Buffer().apply { write(file) }, words)).vault.use {
            assertEquals(RestoreOutcome.RESTORED, it.restore(DeviceDescription("Bedroom", "android-tv")))
        }
        assertNotEquals(source, blank.only())
        assertEquals(mapOf("Panel" to false), blank.shown())
    }

    private suspend fun JournalBench.stamp() = hlc.now().let { it as HlcResult.Issued }.hlc
}
