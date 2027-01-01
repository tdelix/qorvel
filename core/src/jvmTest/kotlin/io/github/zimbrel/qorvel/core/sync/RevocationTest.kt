package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** A device that is lost is taken out of the vault from another one. Fictive values only. */
class RevocationTest : SyncBench() {
    private suspend fun JournalBench.name(channel: String, name: String) = overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()

    private suspend fun JournalBench.nameOf(channel: String) = (overlay.read("channel_meta/S/$channel")["name"]?.value as? OverlayValue.Text)?.value

    private suspend fun JournalBench.revoke(other: JournalBench) = engine(storage).revoke(setOf(other.id))

    private suspend fun JournalBench.leaving() = engine(storage).leaving.first()

    private suspend fun JournalBench.keyring() = household.open()!!.use { vault ->
        vault.keyring.version to vault.keyring.body.devices.associate { "${it.identifier}" to it.isActive }
    }

    private suspend fun JournalBench.epoch() = household.open()!!.use { it.keyring.epoch }

    private suspend fun third() = JournalBench.launch(driver(), clock, io, THIRD, "Kitchen")

    @Test
    fun aDeviceThatIsOutReadsNothingMore() = test {
        phone.name("one", "One")
        exchange()
        // Changed before, and not sent yet.
        tv.name("two", "Two")
        val before = storage.entries.size
        val asked = mutableListOf<String>()
        storage.before = { asked += it }
        tv.revoke(phone)
        assertEquals(setOf(phone.id), tv.leaving())
        open(tv)
        assertEquals(emptySet(), tv.leaving())
        assertEquals(listOf(phone.id), storage.dropped)
        assertEquals(FakeStorage.DROP, asked.first(), "it could put anything in the place of the keyring")
        assertEquals(3L to mapOf(tv.id to true, phone.id to false), tv.keyring())
        tv.household.open()!!.use { vault ->
            val seen = vault.keyring.body.devices.single { !it.isActive }.seen
            assertEquals(JournalCounters(tv.database).held().getValue(Identifier.parse(phone.id)!!), seen)
        }
        assertEquals(listOf(2L), storage.entries.drop(before).map(::signedEpoch))
        assertEquals(listOf(2L), storage.snapshots.map { signedEpoch(it.header) }, "what stands for the rest is under the new key at once")

        storage.before = {}
        val behind = phone.engine(storage)
        withTimeoutOrNull(1.seconds) { behind.run() }
        assertNull(phone.nameOf("two"))
        assertFalse(phone.household.follow(storage.keyrings.getValue(3).single()))
        phone.household.open()!!.use { assertNull(it.keyring.vaultKeyOf(2)) }
    }

    /** As what waits is about to leave, then between two sendings: what is on its way when it is asked is gone, and nothing more. */
    @Test
    fun aDeviceTakenOutDuringAnExchangeReadsNothingSentAfterThat() = test {
        exchange()
        val steps = listOf(FakeStorage.READ to 0, FakeStorage.KEYRING to 0, FakeStorage.APPEND to SyncEngine.ENTRIES_AT_ONCE)
        for ((index, stepAndGone) in steps.withIndex()) {
            val (step, gone) = stepAndGone
            val other = JournalBench.launch(driver(), clock, io, "00000000-0000-4000-8000-0000000000f$index", step)
            tv.admit(other)
            storage.learnFrom(tv)
            open(tv)
            val former = tv.epoch()
            repeat(SyncEngine.ENTRIES_AT_ONCE + 1) {
                tv.name("$step$it", "One")
                tv.seal()
            }
            val before = storage.entries.size
            var isAsked = false
            var hasRead = false
            storage.before = {
                // The keyring is looked at before the reading too.
                if (!isAsked && it == step && (step != FakeStorage.KEYRING || hasRead)) {
                    isAsked = true
                    tv.revoke(other)
                }
                if (it == FakeStorage.READ) hasRead = true
            }
            open(tv)
            storage.before = {}
            assertTrue(isAsked, step)
            assertEquals(emptySet(), tv.leaving(), step)
            assertEquals(List(gone) { former } + List(SyncEngine.ENTRIES_AT_ONCE + 1 - gone) { former + 1 }, storage.entries.drop(before).map(::signedEpoch), step)
        }
    }

    /** What stands for the journal holds all that the household has. */
    @Test
    fun noSnapshotLeavesUnderTheKeyOfADeviceThatIsToBeOut() = test {
        exchange()
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        var reads = 0
        // The state is read and sealed: what remains is to look at the latest snapshot.
        storage.before = { if (it == FakeStorage.READ && ++reads == 2) tv.revoke(phone) }
        open(tv)
        assertEquals(emptySet(), tv.leaving())
        assertEquals(listOf(2L), storage.snapshots.map { signedEpoch(it.header) })
    }

    @Test
    fun aDeviceThatComesAfterTwoRemovalsReadsWhatIsOlder() = test {
        tv.name("one", "One")
        open(tv)
        tv.revoke(phone)
        open(tv)
        val other = third()
        tv.admit(other)
        storage.learnFrom(tv)
        tv.revoke(other)
        open(tv)
        tv.name("two", "Two")
        open(tv)
        val last = JournalBench.launch(driver(), clock, io, FOURTH, "Office")
        tv.admit(last)
        storage.learnFrom(tv)
        storage.snapshots.clear()
        val engine = open(last)
        assertEquals(listOf("One", "Two"), listOf(last.nameOf("one"), last.nameOf("two")))
        assertEquals(setOf(1L, 3L), storage.entries.map(::signedEpoch).toSet())
        assertEquals(emptySet(), engine.warnings.value)
    }

    /** A device is added elsewhere at the very same time. */
    @Test
    fun aRemovalThatComesSecondStartsAgainFromTheOther() = test {
        exchange()
        val other = third()
        var isLate = true
        storage.before = {
            if (it == FakeStorage.REPLACE && isLate) {
                isLate = false
                phone.admit(other)
                storage.learnFrom(phone)
            }
        }
        tv.revoke(phone)
        open(tv)
        assertEquals(4L to mapOf(tv.id to true, phone.id to false, other.id to true), tv.keyring())
        assertEquals(emptySet(), tv.leaving())
        assertEquals(1, storage.dropped.size)
        tv.name("one", "One")
        open(tv)
        open(other)
        assertEquals("One", other.nameOf("one"))
    }

    /** The storage refuses, then the answer is lost, and the app is closed each time. */
    @Test
    fun aRemovalIsNeitherForgottenNorTakenForDone() = test {
        tv.revoke(phone)
        val asked = mutableListOf<String>()
        storage.before = {
            asked += it
            if (it == FakeStorage.DROP) error("down")
        }
        open(tv)
        assertEquals(setOf(phone.id), tv.leaving())
        assertEquals(setOf(FakeStorage.DROP), asked.toSet(), "no keyring before the storage refuses the device")
        storage.before = {}
        storage.after = { if (it == FakeStorage.REPLACE) error("cut") }
        open(tv, 1.seconds)
        assertEquals(setOf(phone.id), tv.leaving())
        assertEquals(2L, tv.keyring().first)
        storage.after = {}
        open(tv)
        assertEquals(emptySet(), tv.leaving())
        assertEquals(3L, tv.keyring().first)
        assertEquals(3L, storage.keyrings.lastKey())
    }

    @Test
    fun aDeviceDoesNotTakeItselfOut() = test {
        tv.revoke(tv)
        open(tv)
        assertEquals(2L to mapOf(tv.id to true, phone.id to true), tv.keyring())
        assertEquals(emptyList(), storage.dropped)
        assertFailsWith<IllegalArgumentException> { tv.engine(storage).revoke(setOf("fictive")) }
    }

    private companion object {
        const val THIRD = "00000000-0000-4000-8000-0000000000d4"
        const val FOURTH = "00000000-0000-4000-8000-0000000000e5"
    }
}
