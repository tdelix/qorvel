package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.EffectiveListUpkeep
import io.github.zimbrel.qorvel.core.db.closedSources
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.sync.FakeStorage
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import io.github.zimbrel.qorvel.core.sync.SyncBench
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** What the devices write of the sources of the children, with a list for each source. Fictive values only. */
class ChildSourceAnswersTest : SyncBench() {
    private val secret = PinSecret(ByteArray(32) { 1 }, ByteArray(16) { 2 })

    /** Two devices of one vault, each with an adult; [before] is what the television has as it makes it. */
    private fun household(before: suspend () -> Unit = {}, body: suspend CoroutineScope.() -> Unit) = test({
        listOf(tv, phone).forEach { it.profiles.ensureDefault() }
        before()
    }, body)

    /** One device without a vault. */
    private fun alone(body: suspend CoroutineScope.() -> Unit) = scope.runTest {
        tv = JournalBench.launch(driver(), clock, io)
        tv.profiles.ensureDefault()
        body()
    }

    private fun JournalBench.source(vararg ids: String) =
        ids.forEach { database.sourceQueries.insert(it, SourceType.M3U, "Source $it", null, "http", "", null, 0, 1) }

    private suspend fun JournalBench.receive(record: String, vararg fields: Pair<String, OverlayValue>, at: Long = 1_000) =
        receiver.receive(ReceivedRecords(fields.map { (field, value) -> OverlayField(record, field, value, Hlc(at, 0, "other")) }, emptyList()))

    private suspend fun JournalBench.child(id: String) =
        receive("profile/$id", "name" to OverlayValue.Text(id), "is_child" to OverlayValue.Integer(1), "created_at" to OverlayValue.Integer(YOUNG))

    private fun JournalBench.answers(isListPerSource: Boolean = true) = ChildSourceAnswers(database, clock, { hlc }, { guard }, io, isListPerSource)

    /** Each field of the answers, its value, and whether it has a clock value. */
    private fun JournalBench.said() =
        texts("SELECT record_id || ' ' || field || '=' || coalesce(value_text, value_integer) || CASE hlc_time WHEN 0 THEN ' at no time' ELSE '' END FROM overlay_field WHERE record_id LIKE 'child_sources/%' ORDER BY 1")

    private fun JournalBench.held() = texts("SELECT key || '=' || value FROM device_setting WHERE key LIKE '%_before' ORDER BY 1")

    private fun JournalBench.closed(child: String = CHILD) = database.transactionWithResult { database.closedSources(child, isListPerSource = true).let { closed -> database.sourceQueries.selectAll().executeAsList().map { it.id }.filterTo(HashSet()) { it in closed } } }

    /** What the app does before any list is made. */
    private suspend fun JournalBench.start(isListPerSource: Boolean = true) =
        EffectiveListUpkeep(database, EffectiveListStore(database, secrets, io, isListPerSource = isListPerSource), io).computeDue()

    private suspend fun CoroutineScope.exchangeOf(device: JournalBench, isListPerSource: Boolean = true) {
        val app = launch { device.engine(storage, isListPerSource = isListPerSource).run() }
        delay(5.seconds)
        app.cancelAndJoin()
    }

    /** The one device: a child who saw both sources goes on, and a source that comes later waits for a parent. */
    @Test
    fun aDeviceWithoutAVaultSettlesItsChildrenAtOnceWithWhatTheySaw() = alone {
        tv.child(CHILD)
        tv.source("t", "s")
        tv.start()
        assertEquals(listOf("children_before=$CHILD", "sources_before=s/t"), tv.held())
        assertEquals(listOf("child_sources/$CHILD sources_set=s/t at no time"), tv.said())

        tv.source("later")
        tv.child("younger")
        tv.start()
        assertEquals(listOf("children_before=$CHILD", "sources_before=s/t"), tv.held(), "noted once")
        assertEquals(listOf("child_sources/$CHILD sources_set=s/t at no time"), tv.said())
        assertEquals(setOf("later"), tv.closed())
        assertEquals(setOf("s", "t", "later"), tv.closed("younger"), "one that an older app made waits for a parent")
        assertEquals(emptySet(), tv.closed(tv.profiles.current().id))
    }

    @Test
    fun aDeviceWithNoChildOrNoSourceNotesSoOnceAndSaysNothing() = alone {
        tv.start()
        assertEquals(listOf("children_before=", "sources_before="), tv.held())
        tv.source("s")
        tv.child(CHILD)
        tv.start()
        assertEquals(listOf("children_before=", "sources_before="), tv.held())
        assertEquals(emptyList(), tv.said())
        assertEquals(setOf("s"), tv.closed())
    }

    /** An empty mark would close what another device allows. */
    @Test
    fun aChildWithoutAnySourceIsNotSettled() = alone {
        tv.child(CHILD)
        tv.start()
        assertEquals(listOf("children_before=$CHILD", "sources_before="), tv.held())
        assertEquals(emptyList(), tv.said())
    }

    /** What they had is noted before anything is read; it is told once all is. */
    @Test
    fun aDeviceOfAVaultSettlesItsChildrenOnceItReadAllThatTheOthersToldAndTellsThem() = household({
        tv.child(CHILD)
        tv.source("s", "t")
    }) {
        storage.before = { if (it == FakeStorage.READ) awaitCancellation() }
        exchangeOf(tv)
        assertEquals(listOf("children_before=$CHILD", "sources_before=s/t"), tv.held())
        tv.start()
        assertEquals(emptyList(), tv.said(), "nothing yet")
        assertEquals(emptySet(), tv.closed(tv.profiles.current().id))

        storage.before = {}
        exchangeOf(tv)
        assertEquals(listOf("child_sources/$CHILD sources_set=s/t at no time"), tv.said())
        exchangeOf(phone)
        assertEquals(tv.said(), phone.said())
        assertEquals(emptyList(), phone.texts("SELECT record_id FROM outbox WHERE record_id LIKE 'child_sources/%'"))
        assertEquals(emptySet(), phone.closed())
    }

    /** The next merge would close it again otherwise. What was refused to another child, or of one that is still there, stays. */
    @Test
    fun aYesAlsoLiftsWhatWasRefusedOfTheDeletedSourcesMergedIntoThatOne() = alone {
        tv.source("s", "still")
        listOf(CHILD, "other").forEach { child ->
            tv.child(child)
            tv.receive("child_sources/$child", "allowed/s" to OverlayValue.Integer(1), "allowed/gone" to OverlayValue.Integer(0), "allowed/still" to OverlayValue.Integer(0), "sources_set" to OverlayValue.Text(""))
        }
        tv.receive("source_twins/s", "merged/gone" to OverlayValue.Integer(1), "merged/still" to OverlayValue.Integer(1), at = 2_000)
        val deletion = OverlaySetEntry(OverlayRecord.DeletedSources.encode(), OverlayRecord.DeletedSources.elementOf("gone"), Hlc(2_000, 1, "other"), null)
        tv.receiver.receive(ReceivedRecords(emptyList(), listOf(deletion)))

        assertEquals(ChildAnswer.DONE, tv.answers().answer(CHILD, "s", isAllowed = true))
        val refused = listOf(CHILD, "other").associateWith { child -> tv.said().filter { it.startsWith("child_sources/$child allowed/") && it.endsWith("=0") }.map { it.substringAfter("allowed/") } }
        assertEquals(mapOf(CHILD to listOf("still=0"), "other" to listOf("gone=0", "still=0")), refused)
    }

    /** One device merged what was refused into the first, another one into the second: nobody was asked about that one. */
    @Test
    fun aYesOpensNoOtherSourceThatTheRefusedOneWentIntoToo() = alone {
        tv.source("s", "u")
        tv.child(CHILD)
        tv.receive("child_sources/$CHILD", "allowed/gone" to OverlayValue.Integer(0), "sources_set" to OverlayValue.Text(""))
        listOf("s", "u").forEach { tv.receive("source_twins/$it", "merged/gone" to OverlayValue.Integer(1), at = 2_000) }
        val deletion = OverlaySetEntry(OverlayRecord.DeletedSources.encode(), OverlayRecord.DeletedSources.elementOf("gone"), Hlc(2_000, 1, "other"), null)
        tv.receiver.receive(ReceivedRecords(emptyList(), listOf(deletion)))
        assertEquals(setOf("s", "u"), tv.closed())

        assertEquals(ChildAnswer.DONE, tv.answers().answer(CHILD, "s", isAllowed = true))
        assertEquals(setOf("u"), tv.closed())
        assertEquals(ChildAnswer.DONE, tv.answers().answer(CHILD, "u", isAllowed = true))
        assertEquals(emptySet(), tv.closed())
        // Nothing is left to open: the next merge does not close them again.
        assertTrue("child_sources/$CHILD allowed/gone=1" in tv.said())
    }

    /** Nor to another child, whose profile was merged with this one. */
    @Test
    fun aYesOpensNothingToAnotherChildEither() = alone {
        tv.source("s")
        listOf(CHILD, "other").forEach { tv.child(it) }
        tv.receive("child_sources/$CHILD", "allowed/gone" to OverlayValue.Integer(0), "sources_set" to OverlayValue.Text(""))
        tv.receive("child_sources/other", "allowed/s" to OverlayValue.Integer(1), "sources_set" to OverlayValue.Text(""))
        tv.receive("source_twins/s", "merged/gone" to OverlayValue.Integer(1), at = 2_000)
        tv.receive("profile_twins/other", "merged/$CHILD" to OverlayValue.Integer(1), at = 2_000)
        val deletion = OverlaySetEntry(OverlayRecord.DeletedSources.encode(), OverlayRecord.DeletedSources.elementOf("gone"), Hlc(2_000, 1, "other"), null)
        tv.receiver.receive(ReceivedRecords(emptyList(), listOf(deletion)))
        assertEquals(setOf("s"), tv.closed("other"))
        assertEquals(ChildAnswer.DONE, tv.answers().answer(CHILD, "s", isAllowed = true))
        assertEquals(emptySet(), tv.closed())
        assertEquals(setOf("s"), tv.closed("other"))
    }

    @Test
    fun aChildThatAnotherDeviceSettledOrRefusedStaysSo() = household({
        tv.child(CHILD)
        tv.source("s", "t")
    }) {
        tv.start()
        // The phone was first, and knows one source; the parent took it back since.
        phone.child(CHILD)
        phone.source("s")
        phone.start()
        exchangeOf(phone)
        phone.answers().answer(CHILD, "s", isAllowed = false)
        exchangeOf(phone)
        exchangeOf(tv)
        assertEquals(phone.said(), tv.said())
        assertEquals(setOf("s", "t"), tv.closed())
    }

    @Test
    fun aChildMergedWithOneThatIsSettledIsNotSettledAgain() = alone {
        tv.child(CHILD)
        tv.source("s")
        tv.receive("child_sources/twin", "sources_set" to OverlayValue.Text(""))
        tv.receive("profile_twins/$CHILD", "merged/twin" to OverlayValue.Integer(1))
        tv.start()
        assertEquals(listOf("child_sources/twin sources_set="), tv.said())
    }

    /** One tick says one thing, and says it again: only a later yes stands against the no of before a merge. */
    @Test
    fun anAnswerIsWrittenAloneThoughItIsTheSame() = alone {
        tv.child(CHILD)
        tv.source("s", "t")
        tv.start()
        assertEquals(ChildAnswer.DONE, tv.answers().answer(CHILD, "s", isAllowed = true))
        fun at() = tv.texts("SELECT hlc_time || ' ' || hlc_counter FROM overlay_field WHERE field = 'allowed/s'").single()
        val first = at()
        assertEquals(listOf("child_sources/$CHILD allowed/s=1", "child_sources/$CHILD sources_set=s/t at no time"), tv.said())

        assertEquals(ChildAnswer.DONE, tv.answers().answer(CHILD, "s", isAllowed = true))
        assertTrue(at() != first)
        assertEquals(ChildAnswer.DONE, tv.answers().answer(CHILD, "t", isAllowed = false))
        assertEquals(setOf("t"), tv.closed())
    }

    @Test
    fun anAnswerSettlesTheChildWithWhatItIsShownAtThatTime() = household({
        tv.child(CHILD)
        tv.source("s", "t")
    }) {
        // Nothing was read yet: nobody but this answer settles it.
        tv.answers().answer(CHILD, "t", isAllowed = false)
        assertEquals(listOf("child_sources/$CHILD allowed/t=0", "child_sources/$CHILD sources_set=s/t at no time"), tv.said())
        assertEquals(setOf("t"), tv.closed())

        // One that nobody here saw is shown nothing: what waits stays so.
        tv.child("younger")
        tv.answers().answer("younger", "s", isAllowed = true)
        assertEquals(listOf("child_sources/younger allowed/s=1", "child_sources/younger sources_set="), tv.said().filter { "younger" in it })
        assertEquals(setOf("t"), tv.closed("younger"))
    }

    /** Another device may have settled it: an empty mark here would undo that. */
    @Test
    fun anAnswerBeforeTheVaultIsReadSaysNothingElse() = household {
        phone.child(CHILD)
        phone.source("s", "t")
        storage.before = { if (it == FakeStorage.READ) awaitCancellation() }
        exchangeOf(phone)
        assertEquals(ChildAnswer.DONE, phone.answers().answer(CHILD, "s", isAllowed = true))
        assertEquals(listOf("child_sources/$CHILD allowed/s=1"), phone.said())
        assertEquals(setOf("s", "t"), phone.closed())
    }

    @Test
    fun nothingIsAnsweredWithoutThePinOrUnderAWrongClockNorOfWhatIsGone() = alone {
        tv.source("s")
        val adult = tv.profiles.current().id
        val child = assertIs<ChildCreation.Created>(tv.answers().createChild("Léa", secret)).id
        val before = tv.said()
        tv.profiles.use(child)
        assertEquals(ChildAnswer.LOCKED, tv.answers().answer(child, "s", isAllowed = false))
        assertEquals(ChildAnswer.LOCKED, tv.answers().answer(child, "s", isAllowed = false, PinPass(adult)))
        assertEquals(ChildCreation.Locked, tv.answers().createChild("Zoé", secret))
        assertEquals(before, tv.said())
        assertEquals(ChildAnswer.DONE, tv.answers().answer(child, "s", isAllowed = false, PinPass(child)))
        assertEquals(setOf("s"), tv.closed(child))

        val refused = tv.said()
        assertEquals(ChildAnswer.GONE, tv.answers().answer(child, "gone", isAllowed = true, PinPass(child)))
        assertEquals(ChildAnswer.GONE, tv.answers().answer(adult, "s", isAllowed = true, PinPass(child)))
        tv.guard.observe(clock.now() + 1.days)
        assertEquals(ChildAnswer.WRONG_CLOCK, tv.answers().answer(child, "s", isAllowed = true, PinPass(child)))
        assertEquals(refused, tv.said())
    }

    /** No device is to have the child without what it is shown: it would take the child for one that an older app made. */
    @Test
    fun aChildIsCreatedWithWhatThereIsAndToldAfterItEvenInTwoEntries() = household({ tv.source(*Array(70) { "s$it" }) }) {
        tv.start()
        exchangeOf(tv)
        val child = assertIs<ChildCreation.Created>(tv.answers().createChild("Léa", secret)).id
        assertEquals(70, tv.said().count { "=1" in it })
        assertTrue("child_sources/$child sources_set=" in tv.said())
        assertEquals(emptySet(), tv.closed(child))
        val waiting = tv.texts("SELECT record_id FROM outbox WHERE record_id LIKE '%/' || '$child' ORDER BY id")
        assertEquals(listOf("child_sources/$child", "profile/$child"), waiting.distinct())

        val known = storage.entries.size
        exchangeOf(tv)
        assertTrue(storage.entries.size > known + 1, "it is told in two")
        val last = storage.entries.removeLast()
        exchangeOf(phone)
        assertTrue("child_sources/$child sources_set=" in phone.said())
        assertTrue(phone.profiles.all().none { it.id == child })
        storage.entries += last
        exchangeOf(phone)
        assertEquals(emptySet(), phone.closed(child))
        phone.source("new")
        assertEquals(setOf("new"), phone.closed(child))
    }

    @Test
    fun aChildIsNotCreatedUnderAWrongClock() = alone {
        tv.source("s")
        tv.guard.observe(clock.now() + 1.days)
        val before = tv.profiles.all()
        assertEquals(ChildCreation.WrongClock, tv.answers().createChild("Léa", secret))
        assertEquals(before, tv.profiles.all())
        assertEquals(emptyList(), tv.said())
    }

    /** They are of the vault: a device without one has them made for nothing. */
    @Test
    fun withOneListAChildIsCreatedWithoutAskingForAnyClock() = alone {
        val answers = ChildSourceAnswers(tv.database, clock, { error("The shared clock") }, { error("The time of the storage") }, io, isListPerSource = false)
        assertIs<ChildCreation.Created>(answers.createChild("Léa", secret))
    }

    /** All that this version does as it goes out. */
    @Test
    fun asLongAsThereIsOneListNothingOfItIsWritten() = household({
        tv.child(CHILD)
        tv.source("s", "t")
    }) {
        tv.guard.observe(clock.now() + 1.days)
        assertIs<ChildCreation.Created>(tv.answers(isListPerSource = false).createChild("Léa", secret), "as before, whatever the clock")
        tv.guard.observe(clock.now())
        listOf(tv, phone, tv).forEach {
            it.start(isListPerSource = false)
            exchangeOf(it, isListPerSource = false)
        }
        assertEquals(2, phone.profiles.all().count { it.isChild })
        listOf(tv, phone).forEach { assertEquals(emptyList(), it.held() + it.said()) }
    }

    private companion object {
        const val CHILD = "child"

        /** The oldest profile is the one in use. */
        const val YOUNG = 9_000_000_000_000
    }
}
