package io.github.zimbrel.qorvel.spec.store

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.Duration

/**
 * The cases every storage of a vault must pass, whatever it is made of. A storage extends this class and gives its [subject]
 * (a fresh vault each time); the cases its [Capability] set does not allow are skipped.
 *
 * Only what `spec/api/sync-v1.yaml` and `spec/crypto/format-v1.md` already fix is here. The change of recovery code is in
 * [RecoveryConformance], apart.
 */
abstract class StoreConformance {
    /** A new storage with one vault whose first keyring is in force. */
    protected abstract fun subject(): Subject

    private lateinit var s: Subject
    private val store get() = s.store

    @Before
    fun open() {
        s = subject()
    }

    private fun needs(vararg capabilities: Capability) = assumeTrue("not supported: ${capabilities.toList()}", s.capabilities.containsAll(capabilities.toList()))

    private suspend fun expect(error: StoreError, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: StoreException) {
            assertEquals(error, e.error)
            return
        }
        fail("expected ${error.code}")
    }

    private suspend fun SyncStore.readAll(from: Cursor? = null, limit: Int = Limits.PAGE): List<ByteArray> {
        val all = ArrayList<ByteArray>()
        var cursor = from
        while (true) {
            val page = readSince(cursor, limit)
            all += page.entries
            cursor = page.cursor
            if (!page.more) return all
        }
    }

    private fun ids(entries: List<ByteArray>) = entries.map { checkNotNull(EntryFraming.parse(it)).id }

    // ---- Journal ----

    @Test
    fun anEmptyJournalReadsNothingAndGivesACursorToComeBackWith() = runBlocking {
        needs(Capability.Journal)
        val page = store.readSince(null)
        assertTrue(page.entries.isEmpty())
        assertFalse(page.more)
        assertNull(page.snapshot)
        val entry = Sealed.entry()
        store.append(listOf(entry))
        val later = store.readSince(page.cursor)
        assertEquals(1, later.entries.size)
        assertArrayEquals(entry, later.entries[0])
    }

    @Test
    fun entriesComeBackInTheOrderTheStorageReceivedThem() = runBlocking {
        needs(Capability.Journal)
        val sent = (1..5).map { Sealed.entry() }
        store.append(sent.take(2))
        store.append(sent.drop(2))
        assertEquals(ids(sent), ids(store.readAll()))
    }

    @Test
    fun readingFromACursorGivesOnlyWhatCameAfterIt() = runBlocking {
        needs(Capability.Journal)
        val first = (1..3).map { Sealed.entry() }
        store.append(first)
        val cursor = store.readSince(null).cursor
        assertTrue("reading again from the cursor gives nothing", store.readSince(cursor).entries.isEmpty())
        val second = (1..2).map { Sealed.entry() }
        store.append(second)
        assertEquals(ids(second), ids(store.readSince(cursor).entries))
        assertEquals("a cursor does not move what a read from the start sees", ids(first + second), ids(store.readAll()))
    }

    @Test
    fun theCursorOfAnAppendReachesTheEntryItStored() = runBlocking {
        needs(Capability.Journal)
        store.append(listOf(Sealed.entry()))
        val cursor = store.append(listOf(Sealed.entry()))
        val later = Sealed.entry()
        store.append(listOf(later))
        assertEquals("what comes after the cursor of the append is what was stored later", ids(listOf(later)), ids(store.readSince(cursor).entries))
    }

    @Test
    fun pagesAreCutByTheLimitAndTogetherGiveEverythingOnce() = runBlocking {
        needs(Capability.Journal)
        val sent = (1..7).map { Sealed.entry() }
        store.append(sent)
        val first = store.readSince(null, 3)
        assertEquals(3, first.entries.size)
        assertTrue(first.more)
        assertEquals(ids(sent), ids(store.readAll(limit = 3)))
        assertEquals(ids(sent), ids(store.readAll(limit = 1)))
    }

    @Test
    fun anUnknownCursorIsRefused() = runBlocking {
        needs(Capability.Journal)
        expect(StoreError.CursorInvalid) { store.readSince(Cursor("no such position")) }
    }

    @Test
    fun anEntryAlreadyThereWithTheSameBytesIsNotStoredTwice() = runBlocking {
        needs(Capability.Journal)
        val entry = Sealed.entry()
        store.append(listOf(entry))
        store.append(listOf(entry))
        store.append(listOf(entry, Sealed.entry()))
        assertEquals(2, store.readAll().size)
    }

    @Test
    fun anIdentifierWithOtherBytesIsRefusedAndTheWholeBatchStoresNothing() = runBlocking {
        needs(Capability.Journal)
        val id = Sealed.id()
        val original = Sealed.entry(id)
        store.append(listOf(original))
        val fresh = Sealed.entry()
        expect(StoreError.EntryExists) { store.append(listOf(fresh, Sealed.entry(id))) }
        val stored = store.readAll()
        assertEquals(listOf(id), ids(stored))
        assertArrayEquals(original, stored[0])
        // The same batch, corrected, is accepted: nothing was kept of the first try.
        store.append(listOf(fresh))
        assertEquals(2, store.readAll().size)
    }

    @Test
    fun aBatchThatIsEmptyOrTooBigOrBadlyFramedIsRefused() = runBlocking {
        needs(Capability.Journal)
        expect(StoreError.Malformed) { store.append(emptyList()) }
        expect(StoreError.Malformed) { store.append((1..Limits.BATCH + 1).map { Sealed.entry() }) }
        expect(StoreError.Malformed) { store.append(listOf(Sealed.entry(), "garbage".toByteArray())) }
        expect(StoreError.Malformed) { store.append(listOf(Sealed.entry().also { it[0] = 2 })) }
        assertTrue(store.readAll().isEmpty())
        store.append((1..Limits.BATCH).map { Sealed.entry() })
        assertEquals(Limits.BATCH, store.readAll().size)
    }

    @Test
    fun anEntryOverOneMebibyteIsRefused() = runBlocking {
        needs(Capability.Journal)
        expect(StoreError.TooLarge) { store.append(listOf(Sealed.entry(tier = Limits.ENTRY_BYTES))) }
        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun twoDevicesAppendingAtOnceLoseNothingAndEveryoneReadsTheSameOrder() = runBlocking {
        needs(Capability.Journal)
        val a = (1..40).map { Sealed.entry() }
        val b = (1..40).map { Sealed.entry() }
        listOf(
            async(Dispatchers.Default) { a.forEach { store.append(listOf(it)) } },
            async(Dispatchers.Default) { b.chunked(4).forEach { store.append(it) } },
        ).awaitAll()
        val first = ids(store.readAll())
        val second = ids(store.readAll(limit = 7))
        assertEquals(80, first.size)
        assertEquals("no entry twice", 80, first.toSet().size)
        assertEquals((ids(a) + ids(b)).toSet(), first.toSet())
        assertEquals("two readers see one order", first, second)
        assertEquals("a device's own entries keep their order", ids(a), first.filter { it in ids(a).toSet() })
        assertEquals(ids(b), first.filter { it in ids(b).toSet() })
    }

    @Test
    fun aLostAnswerIsAnsweredByTheSameSendWithoutDuplicates() = runBlocking {
        needs(Capability.Journal)
        val batch = (1..5).map { Sealed.entry() }
        store.append(batch)
        // The client never saw the answer and sends again, with one entry more.
        val extra = Sealed.entry()
        store.append(batch + extra)
        assertEquals(ids(batch + extra), ids(store.readAll()))
    }

    @Test
    fun aReaderThatStoppedGoesOnFromItsCursorAndMissesNothing() = runBlocking {
        needs(Capability.Journal)
        val before = (1..4).map { Sealed.entry() }
        store.append(before)
        val saved = store.readSince(null, 2).cursor
        val after = (1..3).map { Sealed.entry() }
        store.append(after)
        // A reader restarted with the cursor it had written down.
        assertEquals(ids(before.drop(2) + after), ids(store.readAll(from = saved)))
    }

    // ---- Attachments ----

    @Test
    fun anAttachmentOfFiveMebibytesComesBackIdenticalAndTheSameBytesAgainAreAccepted() = runBlocking {
        needs(Capability.Blobs)
        val id = Sealed.id()
        val bytes = Sealed.blob(5 * 1024 * 1024)
        store.putBlob(id, bytes)
        assertArrayEquals(bytes, store.getBlob(id))
        store.putBlob(id, bytes)
        expect(StoreError.BlobExists) { store.putBlob(id, Sealed.blob(10)) }
        assertArrayEquals("the first bytes are kept", bytes, store.getBlob(id))
        assertNull(store.getBlob(Sealed.id()))
    }

    @Test
    fun anAttachmentCutShortLeavesNothingVisibleAndCanBeSentAgain() = runBlocking {
        needs(Capability.Blobs)
        val id = Sealed.id()
        val bytes = Sealed.blob(300_000)
        val cut = sequence {
            yield(bytes.copyOfRange(0, 100_000))
            yield(bytes.copyOfRange(100_000, 200_000))
            error("connection lost")
        }
        try {
            store.putBlob(id, bytes.size.toLong(), cut)
            fail("a cut upload must fail")
        } catch (e: IllegalStateException) {
            assertEquals("connection lost", e.message)
        }
        assertNull("nothing is visible before the last byte", store.getBlob(id))
        store.putBlob(id, bytes)
        assertArrayEquals(bytes, store.getBlob(id))
    }

    @Test
    fun anAttachmentWhoseLengthIsNotTheDeclaredOneIsDropped() = runBlocking {
        needs(Capability.Blobs)
        val id = Sealed.id()
        expect(StoreError.Malformed) { store.putBlob(id, 100, sequenceOf(ByteArray(60))) }
        expect(StoreError.Malformed) { store.putBlob(id, 100, sequenceOf(ByteArray(60), ByteArray(60))) }
        assertNull(store.getBlob(id))
    }

    @Test
    fun anAttachmentAboveTheLimitIsRefusedWithoutReadingIt() = runBlocking {
        needs(Capability.Blobs)
        val id = Sealed.id()
        expect(StoreError.TooLarge) {
            store.putBlob(id, Limits.BLOB_BYTES + 1, sequence<ByteArray> { error("must not be read") })
        }
        assertNull(store.getBlob(id))
    }

    @Test
    fun aBatchThatNamesAnAttachmentThatIsNotThereStoresNothingAndPassesOnceItIs() = runBlocking {
        needs(Capability.Journal, Capability.Blobs)
        val (there, later) = List(2) { Sealed.id() }
        store.putBlob(there, 500, sequenceOf(Sealed.blob(500)), forEntry = true)
        val batch = listOf(Sealed.entry(), Sealed.entry())
        expect(StoreError.BlobMissing) { store.append(batch, listOf(there, later)) }
        assertTrue(store.readAll().isEmpty())
        store.putBlob(later, 500, sequenceOf(Sealed.blob(500)), forEntry = true)
        // The second time is a lost answer.
        repeat(2) { store.append(batch, listOf(there, later)) }
        assertEquals(ids(batch), ids(store.readAll()))
        expect(StoreError.Malformed) { store.append(listOf(Sealed.entry()), List(Limits.BATCH + 1) { there }) }
    }

    /** What a device sent and never named, its page closed in between: nobody else can tell that it is of no use. */
    @Test
    fun anAttachmentThatNoEntryNamedGoesAfterThirtyDaysAndNoOther() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.ControlledClock)
        suspend fun put(forEntry: Boolean) = Sealed.id().also { store.putBlob(it, 500, sequenceOf(Sealed.blob(500)), forEntry) }
        val alone = put(forEntry = true)
        val named = put(forEntry = true)
        val plain = put(forEntry = false)
        store.append(listOf(Sealed.entry()), listOf(named))
        s.advance(Duration.ofDays(Limits.PENDING_DAYS - 1))
        put(forEntry = true)
        assertNotNull("not before its time", store.getBlob(alone))
        s.advance(Duration.ofDays(2))
        put(forEntry = true)
        assertNull(store.getBlob(alone))
        assertNotNull("an entry names it", store.getBlob(named))
        assertNotNull("sent for nothing in particular", store.getBlob(plain))
    }

    /** Whoever sent it was without a network for longer than it waits: its entries, sealed since, are refused, then taken as they are once the file alone was sent again. */
    @Test
    fun aDeviceBackAfterThirtyDaysSendsItsFileAgainThenTheSameEntriesAndLosesNothing() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.ControlledClock)
        val file = Sealed.id()
        val bytes = Sealed.blob(3_000)
        val waiting = (1..3).map { Sealed.entry() }
        store.putBlob(file, 3_000, sequenceOf(bytes), forEntry = true)
        s.advance(Duration.ofDays(Limits.PENDING_DAYS + 5))
        // Another device sends a file of its own meanwhile, and tells of something.
        val other = Sealed.id()
        store.putBlob(other, 500, sequenceOf(Sealed.blob(500)), forEntry = true)
        val said = Sealed.entry()
        store.append(listOf(said), listOf(other))
        assertNull(store.getBlob(file))
        expect(StoreError.BlobMissing) { store.append(waiting, listOf(file)) }
        store.putBlob(file, 3_000, sequenceOf(bytes), forEntry = true)
        store.append(waiting, listOf(file))
        assertEquals(ids(listOf(said) + waiting), ids(store.readAll()))
        s.advance(Duration.ofDays(Limits.PENDING_DAYS + 5))
        store.putBlob(Sealed.id(), 500, sequenceOf(Sealed.blob(500)), forEntry = true)
        assertArrayEquals("an entry names it now", bytes, store.getBlob(file))
    }

    // ---- Snapshots and purge ----

    private suspend fun publish(covers: Cursor): SnapshotRef {
        val blob = Sealed.id()
        store.putBlob(blob, Sealed.blob(2_000))
        return SnapshotRef(blob, Sealed.header(blob), covers).also { store.putSnapshot(it) }
    }

    @Test
    fun aSnapshotNeedsItsAttachmentAndIsGivenBackWithTheReads() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.Snapshots)
        store.append((1..3).map { Sealed.entry() })
        val covers = store.readSince(null).cursor
        expect(StoreError.BlobMissing) { Sealed.id().let { store.putSnapshot(SnapshotRef(it, Sealed.header(it), covers)) } }
        assertNull(store.readSince(null).snapshot)
        val ref = publish(covers)
        val seen = checkNotNull(store.readSince(null).snapshot)
        assertEquals(ref.blob, seen.blob)
        assertArrayEquals(ref.header, seen.header)
        assertEquals(ref.covers, seen.covers)
        assertArrayEquals("its attachment is there to read", store.getBlob(ref.blob), store.getBlob(seen.blob))
    }

    @Test
    fun aSnapshotThatCoversLessThanTheLatestOneIsRefused() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.Snapshots)
        store.append(listOf(Sealed.entry()))
        val low = store.readSince(null).cursor
        store.append(listOf(Sealed.entry()))
        val high = store.readSince(null).cursor
        val newest = publish(high)
        val blob = Sealed.id()
        store.putBlob(blob, Sealed.blob(500))
        expect(StoreError.SnapshotOlder) { store.putSnapshot(SnapshotRef(blob, Sealed.header(blob), low)) }
        assertEquals(newest.blob, store.readSince(null).snapshot?.blob)
    }

    /** The storage cannot tell which ones can be read: whoever cannot read the latest one needs those before it. */
    @Test
    fun theSnapshotsBeforeTheLatestOneAreGivenTooUntilWhatTheyStandForIsDeleted() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.Snapshots, Capability.ControlledClock)
        assertEquals(emptyList<SnapshotRef>(), store.snapshots().all)
        val published = (1..3).map {
            store.append(listOf(Sealed.entry()))
            publish(store.readSince(null).cursor)
        }
        val kept = store.snapshots()
        assertEquals("the newest first", published.reversed().map { it.blob }, kept.all.map { it.blob })
        assertEquals(published.reversed().map { it.covers }, kept.all.map { it.covers })
        published.reversed().zip(kept.all).forEach { (ref, seen) -> assertArrayEquals(ref.header, seen.header) }
        assertEquals("nothing is deleted yet", true, kept.isWhole)
        s.advance(Duration.ofDays(Limits.SNAPSHOT_PURGE_DAYS + 1))
        val left = store.snapshots()
        assertEquals(listOf(published.last().blob), left.all.map { it.blob })
        assertEquals(false, left.isWhole)
        assertNull("its attachment went with it", store.getBlob(published.first().blob))
    }

    /** One that nobody reads may be sent again and again: it neither fills the storage nor takes the place of those that were there before. */
    @Test
    fun soManySnapshotsAreKeptAndTheOldestIsAlwaysOneOfThem() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.Snapshots)
        val entries = ArrayList<ByteArray>()
        val published = (1..Limits.SNAPSHOTS + 5).map {
            entries += Sealed.entry().also { entry -> store.append(listOf(entry)) }
            publish(store.readSince(null).cursor)
        }
        val kept = store.snapshots().all.map { it.blob }
        assertEquals(Limits.SNAPSHOTS, kept.size)
        assertEquals(published.last().blob, kept.first())
        assertEquals(published.first().blob, kept.last())
        assertEquals("the journal still has all that came after it", ids(entries), ids(store.readAll()))
        published.filter { it.blob !in kept }.forEach { assertNull(store.getBlob(it.blob)) }
    }

    /** It says what it said: whoever has the header and the state of a former one could have it stand for what came since. */
    @Test
    fun aSnapshotSentAgainStandsForNoMoreThanItDid() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.Snapshots, Capability.ControlledClock)
        store.append(listOf(Sealed.entry()))
        val first = publish(store.readSince(null).cursor)
        val state = checkNotNull(store.getBlob(first.blob))
        store.putSnapshot(first)
        assertEquals("the same, after a lost answer, is there once", 1, store.snapshots().all.size)
        store.append(listOf(Sealed.entry()))
        val further = SnapshotRef(first.blob, first.header, store.readSince(null).cursor)
        expect(StoreError.SnapshotOlder) { store.putSnapshot(further) }
        publish(further.covers)
        s.advance(Duration.ofDays(Limits.SNAPSHOT_PURGE_DAYS + 1))
        store.readSince(null)
        store.putBlob(first.blob, state)
        expect(StoreError.SnapshotOlder) { store.putSnapshot(further) }
        assertEquals(1, store.snapshots().all.size)
    }

    @Test
    fun anEntrySealedUnderAnOlderEpochThanTheKeyringInForceIsRefusedAndNothingIsStored() = runBlocking {
        needs(Capability.Journal, Capability.KeyringSwap)
        val before = Sealed.entry(epoch = 1)
        store.append(listOf(before))
        assertTrue(store.swapKeyring(1, Sealed.next(s.vault, s.firstKeyring, epoch = 2)))
        val late = Sealed.entry(epoch = 1)
        expect(StoreError.EpochOlder) { store.append(listOf(late)) }
        expect(StoreError.EpochOlder) { store.append(listOf(Sealed.entry(epoch = 2), Sealed.entry(epoch = 1))) }
        assertEquals("what was there stays readable, nothing else was stored", ids(listOf(before)), ids(store.readAll()))
        store.append(listOf(Sealed.entry(epoch = 2)))
        assertEquals(2, store.readAll().size)
    }

    /** The epoch is in clear: anybody who writes may say any. A device that changes the key puts the keyring in force first, so that its entries come after it. */
    @Test
    fun anEntryOfALaterEpochThanTheKeyringInForceIsRefusedUntilThatKeyringIsThere() = runBlocking {
        needs(Capability.Journal, Capability.KeyringSwap)
        val later = Sealed.entry(epoch = 2)
        expect(StoreError.EpochNewer) { store.append(listOf(later)) }
        expect(StoreError.EpochNewer) { store.append(listOf(Sealed.entry(epoch = 1), later)) }
        assertEquals(0, store.readAll().size)
        assertTrue(store.swapKeyring(1, Sealed.next(s.vault, s.firstKeyring, epoch = 2)))
        store.append(listOf(later))
        assertEquals(ids(listOf(later)), ids(store.readAll()))
    }

    @Test
    fun anEntryAlreadyStoredIsAcceptedAgainAfterTheEpochMovedOnWithoutADuplicate() = runBlocking {
        needs(Capability.Journal, Capability.KeyringSwap)
        val old = Sealed.entry(epoch = 1)
        store.append(listOf(old))
        assertTrue(store.swapKeyring(1, Sealed.next(s.vault, s.firstKeyring, epoch = 2)))
        store.append(listOf(old))
        val fresh = Sealed.entry(epoch = 2)
        store.append(listOf(old, fresh))
        assertEquals("one copy of each", ids(listOf(old, fresh)), ids(store.readAll()))
    }

    @Test
    fun aKeyringOfTheSameEpochDoesNotRefuseTheEntriesOfThatEpoch() = runBlocking {
        needs(Capability.Journal, Capability.KeyringSwap)
        assertTrue(store.swapKeyring(1, Sealed.next(s.vault, s.firstKeyring, epoch = 1)))
        store.append(listOf(Sealed.entry(epoch = 1)))
        assertEquals(1, store.readAll().size)
    }

    @Test
    fun aSnapshotSealedUnderAnotherEpochThanTheKeyringInForceIsRefused() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.Snapshots, Capability.KeyringSwap)
        store.append(listOf(Sealed.entry()))
        val covers = store.readSince(null).cursor
        assertTrue(store.swapKeyring(1, Sealed.next(s.vault, s.firstKeyring, epoch = 2)))
        val blob = Sealed.id()
        store.putBlob(blob, Sealed.blob(500))
        expect(StoreError.EpochOlder) { store.putSnapshot(SnapshotRef(blob, Sealed.header(blob, epoch = 1), covers)) }
        expect(StoreError.EpochNewer) { store.putSnapshot(SnapshotRef(blob, Sealed.header(blob, epoch = 3), covers)) }
        assertNull(store.readSince(null).snapshot)
        store.putSnapshot(SnapshotRef(blob, Sealed.header(blob, epoch = 2), covers))
        assertEquals(blob, store.readSince(null).snapshot?.blob)
    }

    @Test
    fun whatASnapshotCoversIsKeptThirtyDaysAndThenDeleted() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.Snapshots, Capability.ControlledClock)
        val covered = (1..4).map { Sealed.entry() }
        store.append(covered)
        val covers = store.readSince(null).cursor
        val after = (1..2).map { Sealed.entry() }
        store.append(after)
        publish(covers)
        assertEquals("at once, nothing is deleted", ids(covered + after), ids(store.readAll()))
        s.advance(Duration.ofDays(Limits.SNAPSHOT_PURGE_DAYS - 1))
        assertEquals("a day short of thirty", ids(covered + after), ids(store.readAll()))
        s.advance(Duration.ofDays(2))
        assertEquals("what the snapshot covers is gone, what came after stays", ids(after), ids(store.readAll()))
        assertNotNull(store.readSince(null).snapshot)
    }

    @Test
    fun aReaderWithAnOldCursorStillReadsAfterThePurgeAndIsGivenTheSnapshot() = runBlocking {
        needs(Capability.Journal, Capability.Blobs, Capability.Snapshots, Capability.ControlledClock)
        store.append((1..3).map { Sealed.entry() })
        val old = store.readSince(null, 1).cursor
        val covers = store.readSince(null).cursor
        val after = (1..2).map { Sealed.entry() }
        store.append(after)
        val ref = publish(covers)
        s.advance(Duration.ofDays(Limits.SNAPSHOT_PURGE_DAYS + 1))
        val page = store.readSince(old)
        assertEquals(ids(after), ids(page.entries))
        assertEquals("the reader learns that a snapshot replaces what it missed", ref.blob, page.snapshot?.blob)
    }

    // ---- Keyring ----

    @Test
    fun theFirstKeyringIsInForceAndKept() = runBlocking {
        needs(Capability.KeyringRead)
        val inForce = store.keyring()
        assertEquals(1L, inForce.version)
        assertArrayEquals(s.firstKeyring, inForce.value)
        assertArrayEquals(s.firstKeyring, store.keyringVersion(1))
        assertNull(store.keyringVersion(2))
    }

    @Test
    fun aKeyringThatFollowsTheOneInForceTakesItsPlaceAndEveryVersionIsKept() = runBlocking {
        needs(Capability.KeyringRead, Capability.KeyringSwap)
        val second = Sealed.next(s.vault, s.firstKeyring)
        assertTrue(store.swapKeyring(1, second))
        val third = Sealed.next(s.vault, second, epoch = 2)
        assertTrue(store.swapKeyring(2, third))
        assertEquals(3L, store.keyring().version)
        assertArrayEquals(third, store.keyring().value)
        assertArrayEquals(s.firstKeyring, store.keyringVersion(1))
        assertArrayEquals(second, store.keyringVersion(2))
        assertArrayEquals(third, store.keyringVersion(3))
    }

    @Test
    fun aKeyringThatDoesNotFollowTheChainIsRefusedAndNothingChanges() = runBlocking {
        needs(Capability.KeyringRead, Capability.KeyringSwap)
        val wrongPrevious = Sealed.keyring(s.vault, 2, previous = Sealed.hash())
        val skipsAVersion = Sealed.keyring(s.vault, 3, previous = sha256(s.firstKeyring))
        val otherVault = Sealed.keyring(Sealed.id(), 2, previous = sha256(s.firstKeyring))
        listOf(wrongPrevious, skipsAVersion, otherVault, "garbage".toByteArray()).forEach {
            expect(StoreError.Malformed) { store.swapKeyring(1, it) }
        }
        assertEquals(1L, store.keyring().version)
        assertArrayEquals(s.firstKeyring, store.keyring().value)
    }

    /** Under a later epoch entries would be let in that nobody reads; each device named beyond what a vault holds would have to be cut off for nothing. */
    @Test
    fun theEpochOfAKeyringGoesUpByOneAtMostAndItNamesNoMoreThanAVaultHolds() = runBlocking {
        needs(Capability.KeyringRead, Capability.KeyringSwap)
        listOf(Sealed.next(s.vault, s.firstKeyring, epoch = 3), Sealed.next(s.vault, s.firstKeyring, epoch = 4_294_967_295L), Sealed.next(s.vault, s.firstKeyring, envelopes = 258)).forEach {
            expect(StoreError.Malformed) { store.swapKeyring(1, it) }
        }
        assertArrayEquals(s.firstKeyring, store.keyring().value)
        val second = Sealed.next(s.vault, s.firstKeyring, epoch = 2, envelopes = 257)
        assertTrue(store.swapKeyring(1, second))
        expect(StoreError.Malformed) { store.swapKeyring(2, Sealed.next(s.vault, second, epoch = 1)) }
        assertArrayEquals(second, store.keyring().value)
    }

    @Test
    fun aSwapFromAVersionThatIsNoLongerInForceIsRefused() = runBlocking {
        needs(Capability.KeyringRead, Capability.KeyringSwap, Capability.ConditionalKeyring)
        val second = Sealed.next(s.vault, s.firstKeyring)
        assertTrue(store.swapKeyring(1, second))
        val late = Sealed.next(s.vault, s.firstKeyring)
        assertFalse("the second device found version 1 already replaced", store.swapKeyring(1, late))
        assertArrayEquals(second, store.keyring().value)
        assertEquals(listOf(second.toList()), store.keyringBranches(2).map { it.toList() })
    }

    @Test
    fun twoSwapsFromTheSameVersionAtOnceLetExactlyOneWin() = runBlocking {
        needs(Capability.KeyringRead, Capability.KeyringSwap, Capability.ConditionalKeyring)
        val candidates = (1..8).map { Sealed.next(s.vault, s.firstKeyring) }
        val results = candidates.map { async(Dispatchers.Default) { store.swapKeyring(1, it) } }.awaitAll()
        assertEquals(1, results.count { it })
        val winner = candidates[results.indexOf(true)]
        assertEquals(2L, store.keyring().version)
        assertArrayEquals(winner, store.keyring().value)
        assertEquals(1, store.keyringBranches(2).size)
    }

    /** The variant of the concurrent swap for a storage without compare-and-swap (a synchronised folder). */
    @Test
    fun withoutCompareAndSwapAForkKeepsBothBranchesForTheSignedRuleToResolve() = runBlocking {
        needs(Capability.KeyringRead, Capability.KeyringSwap)
        assumeTrue("the storage has compare-and-swap", Capability.ConditionalKeyring !in s.capabilities)
        val a = Sealed.next(s.vault, s.firstKeyring)
        val b = Sealed.next(s.vault, s.firstKeyring)
        assertTrue(store.swapKeyring(1, a))
        assertTrue("no write is refused for being late", store.swapKeyring(1, b))
        val branches = store.keyringBranches(2).map { it.toList() }.toSet()
        assertEquals("both are kept: choosing is for the devices, by the rule of format-v1 § 10", setOf(a.toList(), b.toList()), branches)
        assertEquals(2L, store.keyring().version)
        assertArrayEquals(s.firstKeyring, store.keyringVersion(1))
    }
}
