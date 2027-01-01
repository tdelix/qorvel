package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.EffectiveListUpkeep
import io.github.zimbrel.qorvel.core.db.closedSources
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the profile of a child is shown while a device reads its vault for the first time, and never again after. Fictive values only. */
class HeldChildrenTest : SyncBench() {
    /** The phone has two sources with its lists in place, for an adult and a child; the television, a refusal that the phone does not know. */
    private fun held(body: suspend CoroutineScope.() -> Unit) = test {
        profile(ADULT, isChild = 0)
        profile(CHILD, isChild = 1)
        listOf(S, T).forEachIndexed { rank, id ->
            phone.database.sourceQueries.insert(id, SourceType.M3U, "Source $id", null, "http", "", null, rank.toLong(), 1)
            ChannelStore(phone.database, phone.secrets, io).replaceCache(id, listOf(ReadCategory("g", "Group $id", 0)), listOf(ReadChannel("$id-1", "Name $id", groupKey = "g", stream = StreamRef.ProviderId("1"))))
        }
        phone.sql("DELETE FROM classification_due")
        phone.sql("DELETE FROM outbox")
        make()
        assertEquals(BOTH, shown(CHILD))
        refuse(T)
        open(tv)
        body()
    }

    private suspend fun profile(id: String, isChild: Long) {
        val hlc = Hlc(1_000, 0, "parent")
        val fields = mapOf("name" to OverlayValue.Text(id), "is_child" to OverlayValue.Integer(isChild), "created_at" to OverlayValue.Integer(1))
        phone.receiver.receive(ReceivedRecords(fields.map { (field, value) -> OverlayField("profile/$id", field, value, hlc) }, emptyList()))
    }

    private suspend fun refuse(source: String) = tv.overlay.write("child_sources/$CHILD", mapOf("allowed/$source" to OverlayValue.Integer(0))).issued()

    private suspend fun make() = EffectiveListUpkeep(phone.database, phone.lists, io).computeDue()

    /** Null for no list at all, which the screens tell as one that is being prepared. */
    private suspend fun shown(profile: String): Set<String>? = phone.lists.read(profile, ListGrouping.PROVIDER)?.groups?.flatMap { it.channels }?.map { it.key }?.toSet()

    private fun closed(profile: String) = phone.database.transactionWithResult { phone.database.closedSources(profile, isListPerSource = false).let { closed -> phone.database.sourceQueries.selectAll().executeAsList().map { it.id }.filterTo(HashSet()) { it in closed } } }

    /** The app of the phone is open, and its reading never gets an answer. */
    private suspend fun CoroutineScope.openWithoutAnAnswer() {
        val former = storage.before
        storage.before = { if (it == FakeStorage.READ) awaitCancellation() }
        val app = launch { phone.engine(storage).run() }
        delay(5.seconds)
        app.cancelAndJoin()
        storage.before = former
    }

    @Test
    fun aChildHasNoListUntilTheVaultIsReadToItsEndOnceAndAnAdultHas() = held {
        openWithoutAnAnswer()
        assertNull(shown(CHILD))
        assertEquals(setOf(S, T), closed(CHILD))
        make()
        assertNull(shown(CHILD), "none is made in the meantime")
        assertEquals(BOTH, shown(ADULT))
        assertEquals(emptySet(), closed(ADULT))
        assertEquals(emptyList(), phone.lists.outdated())

        // The next launch is offline.
        openWithoutAnAnswer()
        make()
        assertNull(shown(CHILD))

        open(phone)
        make()
        assertEquals(setOf("$S-1"), shown(CHILD), "what the parent refused is known")
        assertEquals(BOTH, shown(ADULT))
    }

    /** The list is asked for again by the end itself: nobody has to touch anything. */
    @Test
    fun theListOfTheChildIsToBeMadeAsSoonAsTheReadingEnds() = held {
        openWithoutAnAnswer()
        val upkeep = EffectiveListUpkeep(phone.database, phone.lists, io)
        val maker = launch { upkeep.asked().collect { upkeep.computeDue() } }
        delay(100)
        assertNull(shown(CHILD))
        open(phone)
        assertEquals(setOf("$S-1"), shown(CHILD))
        maker.cancelAndJoin()
    }

    @Test
    fun aDeviceThatReadItsVaultOnceKeepsTheListOfItsChildOfflineAsReadAgain() = held {
        open(phone)
        make()
        val whole = setOf("$S-1")

        openWithoutAnAnswer()
        assertEquals(whole, shown(CHILD))

        phone.sql("DELETE FROM sync_cursor")
        phone.sql("DELETE FROM snapshot_read")
        openWithoutAnAnswer()
        assertEquals(1, phone.texts("SELECT key FROM device_setting WHERE key LIKE 'vault_first_reading%'").size, "it is a first reading for what plays")
        make()
        assertEquals(whole, shown(CHILD))
        assertEquals(setOf(T), closed(CHILD))
    }

    /** It has more of the vault than anybody. */
    @Test
    fun soDoesTheDeviceThatPutsItsVaultOnAStorage() = held {
        phone.household.noteBareStorage()
        openWithoutAnAnswer()
        make()
        assertEquals(BOTH, shown(CHILD))
    }

    @Test
    fun aProfileThatComesWithTheVaultOrBecomesAChildMeanwhileWaitsAsWell() = held {
        openWithoutAnAnswer()
        profile("new", isChild = 1)
        val hlc = Hlc(2_000, 0, "parent")
        phone.receiver.receive(ReceivedRecords(listOf(OverlayField("profile/$ADULT", "is_child", OverlayValue.Integer(1), hlc)), emptyList()))
        make()
        assertNull(shown("new"))
        assertNull(shown(ADULT))
        open(phone)
        make()
        assertEquals(BOTH, shown("new"))
        assertEquals(BOTH, shown(ADULT))
    }

    /** Its refusals may be in what this device cannot open yet. */
    @Test
    fun whatWaitsForALaterKeyIsNotReadUntilNobodyEverHadThatKey() = held {
        tv.changeCode(words)
        refuse(S)
        tv.seal()
        storage.entries += tv.journal.sealed(1).single().bytes
        open(phone)
        make()
        assertEquals(1, phone.texts("SELECT value FROM device_setting WHERE key LIKE 'vault_later_key%'").size)
        assertNull(shown(CHILD))

        clock.instant += LaterKeys.LONGEST
        open(phone)
        make()
        assertEquals(setOf("$S-1"), shown(CHILD))
    }

    @Test
    fun andIsReadWithThatKeyOnceItIsThere() = held {
        tv.changeCode(words)
        refuse(S)
        tv.seal()
        storage.entries += tv.journal.sealed(1).single().bytes
        open(phone)
        clock.instant += 1.days
        storage.learnFrom(tv)
        open(phone)
        make()
        assertEquals(emptySet(), shown(CHILD))
        assertEquals(setOf(S, T), closed(CHILD))
    }

    /** Whoever gives a vault up that was read in part waits for nothing any more; whoever takes a place again in one that was read whole neither. */
    @Test
    fun aVaultThatIsGivenUpHoldsNobody() = held {
        openWithoutAnAnswer()
        HeldChildren(phone.database).run { phone.database.transaction { giveUp() } }
        make()
        assertEquals(BOTH, shown(CHILD))

        open(phone)
        HeldChildren(phone.database).run { phone.database.transaction { giveUp() } }
        phone.sql("DELETE FROM sync_cursor")
        phone.sql("DELETE FROM snapshot_read")
        openWithoutAnAnswer()
        make()
        assertEquals(setOf("$S-1"), shown(CHILD))
    }

    private companion object {
        const val ADULT = "adult"
        const val CHILD = "child"
        const val S = "s"
        const val T = "t"
        val BOTH = setOf("$S-1", "$T-1")
    }
}
