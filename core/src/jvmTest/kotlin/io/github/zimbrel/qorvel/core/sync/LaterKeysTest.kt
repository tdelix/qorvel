package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.CryptoVectors
import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/** What says that it is sealed under a key that no keyring has: it neither stops the exchange nor is lost. Fictive values only. */
class LaterKeysTest : SyncBench() {
    private suspend fun JournalBench.name(channel: String, name: String) = overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()

    private suspend fun JournalBench.nameOf(channel: String) = (overlay.read("channel_meta/S/$channel")["name"]?.value as? OverlayValue.Text)?.value

    private fun JournalBench.waits() = texts("SELECT value FROM device_setting WHERE key LIKE 'vault_later_key%'")

    private suspend fun engineOf(device: JournalBench): Pair<SyncState, Set<JournalWarning>> = coroutineScope {
        val engine = device.engine(storage)
        val app = launch { engine.run() }
        delay(3.seconds)
        (engine.state.value to engine.warnings.value).also { app.cancelAndJoin() }
    }

    @Test
    fun theSharedCasesAreReadAlike() = test {
        val life = CryptoVectors.shared.keyring
        val vault = Identifier(life.first().vault.hexToByteArray())
        val cases = CryptoVectors.shared.laterKey
        assertTrue(cases.isNotEmpty())
        cases.forEachIndexed { at, case ->
            val storageId = "case $at"
            val device = JournalBench.launch(driver(), clock, io)
            val author = Identifier(case.reader.hexToByteArray())
            fun seen() = device.texts("SELECT lower(hex(author)) || ' ' || counter FROM entry_seen").toSet()
            for (step in case.steps) {
                val label = "${case.name}, version ${step.held}"
                val sealed = life[step.held - 1].sealed.hexToByteArray()
                val reader = KeyringReader(author, SecretBytes(case.x25519Private.hexToByteArray()))
                val keyring = Keyring.reopen(sealed, sha256(sealed), vault, reader)
                OpenedVault(author, keyring, DevicePairStore(device.secrets, io).loadOrCreate()).use { opened ->
                    val reception = device.reception()
                    val before = seen()
                    reception.takeUp(storageId, opened, isAway = false)
                    val from = reception.position(storageId)?.toInt() ?: 0
                    assertEquals(step.from, from, label)
                    for (page in from..case.pages.lastIndex) {
                        val entries = case.pages[page].map { it.hexToByteArray() }
                        assertEquals(Reception.DONE, reception.receive(entries, storageId, "${page + 1}", opened, isKeyringLast = true), label)
                    }
                    reception.noteEnd(storageId, opened)
                    assertEquals(step.read.map { "${it.author} ${it.counter}" }.toSet(), seen() - before, label)
                    val warnings = reception.warnings.value
                    assertEquals(step.refused to (step.waits != null), (JournalWarning.REFUSED_ENTRY in warnings) to (JournalWarning.LATER_KEY in warnings), label)
                    val waiting = LaterKeys(device.database).of(storageId)
                    assertEquals(step.waits?.let { it.page to it.epoch }, waiting?.let { (it.position?.toInt() ?: 0) to it.epoch }, label)
                }
            }
        }
    }

    /** The entry is there before the keyring that has its key, as on a folder that is copied file after file. */
    private suspend fun anEntryComesBeforeItsKeyring() {
        phone.changeCode(words)
        phone.name("one", "One")
        phone.seal()
        storage.entries += phone.journal.sealed(1).single().bytes
    }

    @Test
    fun theExchangeGoesOnAndTheEntryIsReadOnceItsKeyIsThere() = test {
        anEntryComesBeforeItsKeyring()
        tv.name("two", "Two")
        assertEquals(SyncState.UP_TO_DATE to setOf(JournalWarning.LATER_KEY), engineOf(tv))
        assertNull(tv.nameOf("one"))
        assertEquals(listOf(2L, 1L), storage.entries.map(::signedEpoch))
        assertEquals(listOf("2"), tv.waits(), "from the beginning, for epoch 2")
        assertEquals(SyncState.UP_TO_DATE to setOf(JournalWarning.LATER_KEY), engineOf(tv), "it is said by the next launch too")

        storage.learnFrom(phone)
        assertEquals(SyncState.UP_TO_DATE to emptySet(), engineOf(tv))
        assertEquals(listOf("One", "Two"), listOf(tv.nameOf("one"), tv.nameOf("two")))
        assertEquals(emptyList(), tv.waits())
    }

    /** The keyring comes between the reading of the page and the question. */
    @Test
    fun theKeyringIsAskedForOnceMoreBeforeAnythingWaits() = test {
        anEntryComesBeforeItsKeyring()
        storage.after = { if (it == FakeStorage.READ) storage.learnFrom(phone) }
        assertEquals(SyncState.UP_TO_DATE to emptySet(), engineOf(tv))
        assertEquals("One", tv.nameOf("one"))
    }

    /** A snapshot would have the storage delete what waits. */
    @Test
    fun noSnapshotIsPublishedWhileSomethingWaits() = test {
        anEntryComesBeforeItsKeyring()
        open(tv)
        tv.sql("UPDATE snapshot_read SET entry_count = 100000")
        open(tv)
        assertEquals(0, storage.snapshots.size)
        storage.learnFrom(phone)
        open(tv)
        assertEquals(1, storage.snapshots.size)
        assertEquals("One", tv.nameOf("one"))
    }

    /** Whoever writes to a storage that compares nothing may say any epoch, in an entry as in a snapshot. */
    @Test
    fun anEpochThatNobodyEverHadHoldsTheSnapshotsBackForThirtyDaysAndNoMore() = test {
        anEntryComesBeforeItsKeyring()
        val forged = storage.entries.single().copyOf().also { it.fill(-1, 1, 5) }
        storage.entries[0] = forged
        open(tv)
        tv.sql("UPDATE snapshot_read SET entry_count = 100000")
        clock.instant += LaterKeys.LONGEST - 1.days
        // Another one, of a lower epoch, does not have it start again.
        storage.entries += forged.copyOf().also { it[4] = -2 }
        assertEquals(SyncState.UP_TO_DATE to setOf(JournalWarning.LATER_KEY), engineOf(tv))
        assertEquals(0, storage.snapshots.size)
        clock.instant += 1.days
        assertEquals(SyncState.UP_TO_DATE to emptySet(), engineOf(tv))
        assertEquals(1, storage.snapshots.size)

        val published = storage.snapshots.single()
        storage.snapshots[0] = StoredSnapshot(published.header.copyOf().also { it.fill(-1, 1, 5) }, published.position)
        open(tv)
        open(tv)
        assertEquals(1L, signedEpoch(storage.snapshots.last().header), "one takes the place of it")
    }

    /** The storage has the snapshot of a key whose keyring it does not give. */
    @Test
    fun aSnapshotOfALaterKeyWaitsAndIsTakenOnceItsKeyIsThere() = test {
        phone.name("one", "One")
        phone.changeCode(words)
        val former = storage.keyrings.toMap()
        storage.learnFrom(phone)
        open(phone)
        assertEquals(2L, signedEpoch(storage.snapshots.single().header))
        // What it stands for is gone.
        storage.purged = storage.entries.size
        storage.keyrings.clear()
        storage.keyrings += former

        tv.name("two", "Two")
        val (state, warnings) = engineOf(tv)
        assertEquals(SyncState.UP_TO_DATE, state)
        assertTrue(JournalWarning.LATER_KEY in warnings && JournalWarning.REFUSED_SNAPSHOT !in warnings, "$warnings")
        assertEquals(1, storage.snapshots.size)
        assertEquals(1L, signedEpoch(storage.entries.last()))
        storage.learnFrom(phone)
        assertEquals(SyncState.UP_TO_DATE to emptySet(), engineOf(tv))
        assertEquals(listOf("One", "Two"), listOf(tv.nameOf("one"), tv.nameOf("two")))
    }

    /** The phone tells "One" in a snapshot that stands for all there was, then somebody puts one there of a key that the household does not have. */
    private suspend fun aFalseOneComesOnTopOfTheSnapshot() {
        phone.name("one", "One")
        open(phone)
        phone.sql("UPDATE snapshot_read SET entry_count = 100000")
        open(phone)
        val last = storage.snapshots.single()
        storage.purged = storage.entries.size
        storage.snapshots += StoredSnapshot(last.header.copyOf().also { it.fill(-1, 1, 5) }, last.position)
    }

    /** Whoever has the token of a device may have put it there: what comes before it is all that a new device can start from. */
    @Test
    fun whoeverStartsTakesTheSnapshotBeforeOneOfALaterKey() = test {
        aFalseOneComesOnTopOfTheSnapshot()
        assertEquals(SyncState.UP_TO_DATE to setOf(JournalWarning.LATER_KEY), engineOf(tv))
        assertEquals("One", tv.nameOf("one"))
        assertEquals(listOf("1"), tv.texts("SELECT is_whole || '' FROM snapshot_read"))
        val asked = storage.requests.size
        assertEquals(SyncState.UP_TO_DATE to setOf(JournalWarning.LATER_KEY), engineOf(tv))
        assertTrue(storage.requests.size - asked < 6, "the ones before it are not asked for by each exchange")
        assertEquals(2, storage.snapshots.size, "nothing is published while it waits")
    }

    @Test
    fun soDoesWhoeverWasAwayForLong() = test {
        open(tv)
        clock.instant += 181.days
        aFalseOneComesOnTopOfTheSnapshot()
        engineOf(tv)
        assertEquals("One", tv.nameOf("one"))
        assertEquals(listOf("1"), tv.texts("SELECT is_whole || '' FROM snapshot_read"))
    }

    /** Nothing was taken: the next exchange is to try again, and nothing is to be published by a device that has not everything. */
    @Test
    fun aClockBeforeTheBuildDoesNotHaveTheSnapshotsBeforeAFalseOneForgotten() = test {
        aFalseOneComesOnTopOfTheSnapshot()
        val other = JournalBench.launch(driver(), clock, io, "00000000-0000-4000-8000-0000000000b2", "Bedroom")
        phone.admit(other)
        storage.learnFrom(phone)
        for ((device, epoch) in listOf(other to 1, tv to 9)) {
            storage.snapshots[1].header.also { it.fill(0, 1, 4) }[4] = epoch.toByte()
            storage.snapshots[1].header[60]++
            clock.instant = kotlin.time.Instant.fromEpochMilliseconds(5)
            val engine = device.engine(storage)
            val app = launch { engine.run() }
            delay(1.seconds)
            assertEquals(SyncState.WRONG_CLOCK, engine.state.value)
            clock.instant = FIXED_INSTANT
            delay(5.seconds)
            assertEquals(SyncState.UP_TO_DATE, engine.state.value)
            assertEquals("One", device.nameOf("one"), "of the epoch $epoch")
            assertEquals(listOf("1"), device.texts("SELECT is_whole || '' FROM snapshot_read"))
            app.cancelAndJoin()
        }
    }

    /** One question, by whoever has read nothing yet, and never again: a new vault goes on as it did. */
    @Test
    fun aStorageWithoutAnySnapshotIsAskedOnceWhetherItsJournalIsWhole() = test {
        phone.name("one", "One")
        open(phone)
        assertEquals(SyncState.UP_TO_DATE to emptySet(), engineOf(tv))
        assertEquals("One", tv.nameOf("one"))
        val asked = storage.askedForSnapshots
        assertEquals(2, asked, "once by each device")
        repeat(2) { assertEquals(SyncState.UP_TO_DATE to emptySet(), engineOf(tv)) }
        assertEquals(asked, storage.askedForSnapshots)
        assertEquals(0, storage.snapshots.size)
        tv.sql("UPDATE snapshot_read SET entry_count = 100000")
        open(tv)
        assertEquals(1, storage.snapshots.size)
    }

    /** Nothing gives what is gone: it is said, and nothing is published that would pass for everything. */
    @Test
    fun whoeverStartsFromAJournalWithoutItsBeginningSaysSoAndPublishesNothing() = test {
        phone.name("one", "One")
        open(phone)
        storage.purged = storage.entries.size
        repeat(2) { assertEquals(SyncState.UP_TO_DATE to setOf(JournalWarning.MISSING_ENTRY), engineOf(tv)) }
        tv.sql("UPDATE snapshot_read SET entry_count = 100000")
        open(tv)
        assertEquals(0, storage.snapshots.size)
        phone.sql("UPDATE snapshot_read SET entry_count = 100000")
        open(phone)
        assertEquals(1, storage.snapshots.size)
        assertEquals(SyncState.UP_TO_DATE to emptySet(), engineOf(tv))
        assertEquals("One", tv.nameOf("one"))
        assertEquals(listOf("1"), tv.texts("SELECT is_whole || '' FROM snapshot_read"))
    }

    /** A storage that is too old to say it never takes a snapshot away. */
    @Test
    fun aStorageThatDoesNotSayItIsTakenForWhole() = test {
        phone.name("one", "One")
        open(phone)
        storage.saysWhole = false
        assertEquals(SyncState.UP_TO_DATE to emptySet(), engineOf(tv))
        assertEquals(listOf("1"), tv.texts("SELECT is_whole || '' FROM snapshot_read"))
    }
}
