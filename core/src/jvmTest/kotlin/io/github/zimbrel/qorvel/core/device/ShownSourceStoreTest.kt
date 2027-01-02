package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.EffectiveListUpkeep
import io.github.zimbrel.qorvel.core.db.withdrawLists
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.sync.FakeStorage
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import io.github.zimbrel.qorvel.core.sync.SyncBench
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** The source each profile is shown on a device, and what takes its place. Fictive values only. */
class ShownSourceStoreTest : SyncBench() {
    private lateinit var adult: String

    /** One device without a vault, with an adult and the sources "s", "t" and "u", added in that order. */
    private fun alone(body: suspend CoroutineScope.() -> Unit) = scope.runTest {
        tv = JournalBench.launch(driver(), clock, io)
        tv.profiles.ensureDefault()
        adult = tv.profiles.current().id
        tv.source("s", "t", "u")
        body()
    }

    private fun JournalBench.source(vararg ids: String) =
        ids.forEach { database.sourceQueries.insert(it, SourceType.M3U, "Source $it", null, "http", "", null, it.first().code.toLong(), 1) }

    private suspend fun JournalBench.receive(record: String, vararg said: Pair<String, OverlayValue>, at: Long = 1_000, deleted: List<String> = emptyList()) =
        receiver.receive(ReceivedRecords(
            said.map { (field, value) -> OverlayField(record, field, value, Hlc(at, 0, "other")) },
            deleted.map { OverlaySetEntry(OverlayRecord.DeletedSources.encode(), OverlayRecord.DeletedSources.elementOf(it), Hlc(at, 0, "other"), null) },
        ))

    private suspend fun JournalBench.child(id: String, vararg allowed: String) {
        receive("profile/$id", "name" to OverlayValue.Text(id), "is_child" to OverlayValue.Integer(1), "created_at" to OverlayValue.Integer(1))
        allowed.forEach { allow(id, it, true) }
    }

    private suspend fun JournalBench.allow(child: String, source: String, isAllowed: Boolean, at: Long = 1_000) =
        receive("child_sources/$child", "allowed/$source" to OverlayValue.Integer(if (isAllowed) 1 else 0), at = at)

    private suspend fun JournalBench.merged(gone: String, kept: String) = receive("source_twins/$kept", "merged/$gone" to OverlayValue.Integer(1), at = 2_000, deleted = listOf(gone))

    private fun JournalBench.shown() = ShownSourceStore(database, clock, io, isListPerSource = true)

    private suspend fun JournalBench.now(profile: String) = shown().follow(profile).first()

    private fun JournalBench.kept() = texts("SELECT key || '=' || value FROM device_setting WHERE key LIKE 'source_shown%' ORDER BY 1")

    /** What [profile] is shown, one after the other, while [body] runs. */
    private suspend fun CoroutineScope.seen(profile: String, device: JournalBench = tv, body: suspend (MutableList<ShownSource>) -> Unit): List<Pair<String?, String?>> {
        val all = mutableListOf<ShownSource>()
        val screen = launch { device.shown().follow(profile).collect { all += it } }
        delay(1.seconds)
        body(all)
        delay(1.seconds)
        screen.cancelAndJoin()
        return all.map { it.sourceId to it.deleted }
    }

    @Test
    fun theFirstSourceIsShownUntilOneIsChosenAndNothingIsWrittenForThat() = alone {
        assertEquals(ShownSource("s", listOf("s", "t", "u")), tv.now(adult))
        assertEquals(emptyList(), tv.kept())
        assertTrue(tv.shown().choose(adult, "t"))
        assertEquals(ShownSource("t", listOf("s", "t", "u")), tv.now(adult))
        assertFalse(tv.shown().choose(adult, "nowhere"))
        assertEquals("t", tv.now(adult).sourceId)
    }

    @Test
    fun eachProfileHasItsOwnUntilItIsDeleted() = alone {
        val other = assertNotNull(tv.profiles.create("Second"))
        tv.shown().choose(adult, "t")
        tv.shown().choose(other, "u")
        assertEquals(listOf("t", "u"), listOf(adult, other).map { tv.now(it).sourceId })
        assertEquals(ProfileChange.DONE, tv.profiles.delete(other))
        assertEquals(listOf("source_shown:$adult=t"), tv.kept())
    }

    @Test
    fun eachDeviceHasItsOwnAndTellsNobody() = test({
        listOf(tv, phone).forEach { it.profiles.ensureDefault() }
        adult = tv.profiles.current().id
        tv.source("s", "t")
    }) {
        exchange()
        phone.source("s", "t")
        tv.shown().choose(adult, "t")
        phone.shown().choose(adult, "s")
        exchange()
        assertEquals(listOf("t", "s"), listOf(tv, phone).map { it.now(adult).sourceId })
        listOf(tv, phone).forEach { device ->
            assertEquals(emptyList(), device.texts("SELECT record_id FROM overlay_field WHERE instr(record_id || field, 'source_shown') > 0"))
            assertEquals(emptyList(), device.texts("SELECT record_id FROM outbox WHERE instr(record_id || item, 'source_shown') > 0"))
        }
    }

    /** One that another device added before is first from then on: the list does not change under the viewer. */
    @Test
    fun aSourceThatArrivesDoesNotTakeThePlaceOfTheOneThatIsShown() = alone {
        assertEquals(listOf<Pair<String?, String?>>("s" to null, "s" to null), seen(adult) { tv.source("a") })
    }

    @Test
    fun aDeletedSourceGivesWayToTheFirstOneWithItsNameAndForGood() = alone {
        tv.shown().choose(adult, "t")
        val seen = seen(adult) {
            tv.database.sourceQueries.update("Horizon", null, "http", "", null, 2, "t")
            delay(1.seconds)
            tv.rows.delete("t")
            delay(1.seconds)
            tv.source("a")
        }
        assertEquals(listOf("t" to null, "s" to "Horizon", "s" to "Horizon"), seen)
        assertEquals(listOf("source_shown:$adult=s"), tv.kept())
        assertEquals(ShownSource("s", listOf("a", "s", "u")), tv.now(adult), "it is told once")
    }

    @Test
    fun theNameOfADeletedSourceIsNotToldAnyMoreOnceAnotherOneIsChosen() = alone {
        tv.shown().choose(adult, "t")
        val seen = seen(adult) {
            tv.rows.delete("t")
            delay(1.seconds)
            listOf("u", "s").forEach { tv.shown().choose(adult, it); delay(1.seconds) }
        }
        assertEquals(listOf("t" to null, "s" to "Source t", "u" to null, "s" to null), seen)
    }

    /** What a gesture is written in is asked for apart from what the screen follows. */
    @Test
    fun allWhoAskAreShownTheSameWhileNobodyChose() = alone {
        val store = tv.shown()
        assertEquals("s", store.follow(adult).first().sourceId)
        tv.merged(gone = "s", kept = "u")
        assertEquals("u", store.follow(adult).first().sourceId)
        assertEquals("u", store.shown(adult).sourceId)
    }

    /** The app was closed: nothing of it is kept to be told. */
    @Test
    fun aSourceDeletedWhileNobodyLookedGivesWayWithoutAWord() = alone {
        tv.shown().choose(adult, "t")
        tv.rows.delete("t")
        assertEquals(ShownSource("s", listOf("s", "u")), tv.now(adult))
        assertEquals(listOf("source_shown:$adult=s"), tv.kept())
    }

    /** Nobody chose: the source that took the place of the one that was shown is kept all the same, or an older one that comes would take it. */
    @Test
    fun theSourceThatTakesThePlaceOfTheFirstOneIsKeptThoughNobodyChose() = alone {
        val seen = seen(adult) {
            tv.rows.delete("s")
            delay(1.seconds)
            assertEquals(listOf("source_shown:$adult=t"), tv.kept())
            tv.source("a")
        }
        assertEquals(listOf("s" to null, "t" to "Source s", "t" to "Source s"), seen)
        assertEquals("t", tv.now(adult).sourceId)
    }

    /** Each screen asks again what is shown: the one that says it says so for those after it. */
    @Test
    fun aSourceDeletedIsToBeSaidOnce() = alone {
        val shown = tv.shown()
        shown.shown(adult)
        tv.rows.delete("s")
        assertEquals("Source s", shown.shown(adult).deleted)
        assertFalse(shown.sayDeleted(adult, "Source t"))
        assertTrue(shown.sayDeleted(adult, "Source s"))
        assertFalse(shown.sayDeleted(adult, "Source s"))
        assertEquals("t" to null, shown.shown(adult).let { it.sourceId to it.deleted })
        assertEquals("t" to null, shown.follow(adult).first().let { it.sourceId to it.deleted })
    }

    /** The child was told that it went: once a parent refuses it, its name goes from what is told. */
    @Test
    fun aSourceDeletedThenRefusedToAChildIsNotNamedAnyMore() = alone {
        tv.child("lea", "s", "t")
        tv.shown().choose("lea", "t")
        val seen = seen("lea") {
            tv.receive("child_sources/lea", deleted = listOf("t"))
            delay(1.seconds)
            tv.allow("lea", "t", false, at = 2_000)
        }
        assertEquals(listOf("t" to null, "s" to "Source t", "s" to null), seen)
    }

    /** One after the other, up to the one that is still there. */
    @Test
    fun aMergedSourceGivesWayToTheOneThatStaysWithoutAWord() = alone {
        tv.shown().choose(adult, "s")
        val seen = seen(adult) {
            tv.merged("s", "t")
            tv.merged("t", "u")
            delay(1.seconds)
        }
        assertEquals("u" to null, seen.last())
        assertTrue(seen.all { it.second == null }, "$seen")
        assertEquals(listOf("source_shown:$adult=u"), tv.kept())
    }

    @Test
    fun aSourceMergedWhileNobodyLookedGivesWayToTheOneThatStays() = alone {
        tv.source("v")
        tv.shown().choose(adult, "t")
        tv.merged("t", "u")
        tv.merged("u", "v")
        assertEquals(ShownSource("v", listOf("s", "v")), tv.now(adult))
    }

    @Test
    fun aSourceMergedIntoOneThatTheChildIsRefusedGivesWayToTheFirstOneItIsAllowed() = alone {
        tv.child("lea", "s", "t")
        tv.allow("lea", "u", false)
        tv.shown().choose("lea", "t")
        val seen = seen("lea") { tv.merged("t", "u") }
        assertEquals(listOf<Pair<String?, String?>>("t" to null, "s" to null), seen)
        assertEquals(listOf("s"), tv.now("lea").choices)
    }

    /** It is not to know that there was one: nothing is said, and nothing of it is among the choices. */
    @Test
    fun aSourceThatAChildIsRefusedGivesWayWithoutAWordAndDoesNotComeBackByItself() = alone {
        tv.child("lea", "s", "t")
        tv.shown().choose("lea", "t")
        val seen = seen("lea") {
            tv.allow("lea", "t", false, at = 2_000)
            delay(1.seconds)
            tv.allow("lea", "t", true, at = 3_000)
        }
        assertEquals(listOf<Pair<String?, String?>>("t" to null, "s" to null, "s" to null), seen)
        assertEquals(listOf("source_shown:lea=s"), tv.kept())
        assertFalse(tv.shown().choose("lea", "u"), "nobody answered about that one")
    }

    @Test
    fun aSourceRefusedToAChildThenDeletedIsNotNamed() = alone {
        tv.child("lea", "s", "t")
        tv.shown().choose("lea", "t")
        val seen = seen("lea") {
            tv.receive("child_sources/lea", "allowed/t" to OverlayValue.Integer(0), at = 2_000, deleted = listOf("t"))
        }
        assertEquals(listOf<Pair<String?, String?>>("t" to null, "s" to null), seen)
    }

    @Test
    fun aChildWhoIsRefusedEverySourceIsShownNoneAndFindsItsOwnAgain() = alone {
        tv.child("lea", "s", "t")
        tv.shown().choose("lea", "t")
        listOf("s", "t").forEach { tv.allow("lea", it, false, at = 2_000) }
        assertEquals(ShownSource(null, emptyList()), tv.now("lea"))
        assertEquals(listOf("source_shown:lea=t"), tv.kept())
        listOf("s", "t").forEach { tv.allow("lea", it, true, at = 3_000) }
        assertEquals("t", tv.now("lea").sourceId)
    }

    @Test
    fun aListThatIsNotReadyChangesNothing() = alone {
        tv.shown().choose(adult, "t")
        EffectiveListUpkeep(tv.database, tv.lists, io).computeDue()
        tv.database.transaction { tv.database.withdrawLists(adult) }
        assertEquals("t", tv.now(adult).sourceId)
        assertEquals(listOf("source_shown:$adult=t"), tv.kept())
    }

    @Test
    fun aDatabaseWithoutAnySourceOrWithoutTheProfileChangesNothing() = alone {
        tv.shown().choose(adult, "t")
        tv.sql("DELETE FROM source")
        assertEquals(ShownSource(null, emptyList()), tv.now(adult))
        tv.source("s", "t")
        tv.sql("UPDATE profile SET id = 'away'")
        assertEquals(ShownSource(null, emptyList()), tv.now(adult), "whether it is a child's is not known")
        assertEquals(listOf("source_shown:$adult=t"), tv.kept())
    }

    /** What is still to come may tell where the source went, or what a child is refused. */
    @Test
    fun aVaultThatIsBeingReadChangesNothingUntilItsEnd() = test({
        tv.profiles.ensureDefault()
        adult = tv.profiles.current().id
    }) {
        open(tv)
        phone.receive("profile/$adult", "name" to OverlayValue.Text("Adult"), "is_child" to OverlayValue.Integer(0), "created_at" to OverlayValue.Integer(1))
        phone.child("lea", "s", "t")
        phone.source("s", "u")
        phone.sql("INSERT INTO device_setting VALUES ('source_shown:$adult', 't', 1), ('source_shown:lea', 't', 1)")
        storage.before = { if (it == FakeStorage.READ) awaitCancellation() }
        open(phone)
        assertEquals(listOf("s", null), listOf(adult, "lea").map { phone.now(it).sourceId })
        assertEquals(listOf("source_shown:$adult=t", "source_shown:lea=t"), phone.kept())

        storage.before = {}
        open(phone)
        assertEquals(listOf("s", "s"), listOf(adult, "lea").map { phone.now(it).sourceId })
        assertEquals(listOf("source_shown:$adult=s", "source_shown:lea=s"), phone.kept())
    }

    /** The one that stays is told of later than the merge. */
    @Test
    fun aSourceMergedIntoOneThatIsStillToComeIsWaitedFor() = alone {
        tv.shown().choose(adult, "t")
        tv.merged("t", "later")
        assertEquals("s", tv.now(adult).sourceId)
        assertEquals(listOf("source_shown:$adult=t"), tv.kept())
        tv.source("later")
        assertEquals("later", tv.now(adult).sourceId)
    }
}
