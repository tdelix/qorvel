package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.spec.store.Sealed
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The storage cannot tell a snapshot that nobody reads from another one. What it stands for, and those before it, are deleted on the word of a device that has its place, and of no other. */
class FalseSnapshotsTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val vault = randomId()
    private val television = randomId()
    private val phone = randomId()
    private val time = ManualClock()

    /** A television that made the vault, and a phone that the keyring names. */
    private fun household(block: SyncStore.() -> Unit) = SyncDatabase.open(tempDirectory()).use { db ->
        val store = SyncStore(db.database, time)
        val first = fakeKeyring(vault, 1, devices = listOf(television, phone))
        assertEquals(CreateResult.Created, store.createVault(vault, television, randomHash(), first, 1, randomHash()))
        assertEquals(AddDeviceResult.ADDED, store.addDevice(vault, phone, randomHash()))
        store.block()
    }

    private fun SyncStore.append(count: Int = 1, maxBytes: Long = Long.MAX_VALUE) = appendEntries(vault, television, List(count) { Sealed.entry() }, maxBytes)

    private fun SyncStore.publish(device: String, size: Int = 1_000, maxBytes: Long = Long.MAX_VALUE, epoch: Long = 1): String? {
        val state = randomId()
        if (putBlob(vault, state, ByteArray(size), maxBytes, isState = true) != BlobResult.Stored) return null
        return state.takeIf { putSnapshot(vault, device, state, Sealed.header(state, epoch), cursorOf(vault, lastSeq(vault)), maxBytes) == SnapshotResult.Stored }
    }

    private fun SyncStore.entries() = (readEntries(vault, null, 500) as ReadResult.Read).page.entries.size

    private fun SyncStore.kept() = readSnapshots(vault).snapshots.map { it.attachment }

    private fun SyncStore.cutOff(vararg devices: String) = devices.forEach { revokeDevice(vault, it) }

    @Test
    fun aHouseholdOfOneDeviceHasItsJournalDeletedAfterThirtyDays() = household {
        cutOff(phone)
        append(3)
        publish(television)
        append(1)
        val last = publish(television)
        time.advance(Duration.ofDays(29))
        assertEquals(4, entries())
        time.advance(Duration.ofDays(2))
        assertEquals(0, entries())
        assertEquals(listOf(last), kept())
    }

    @Test
    fun nothingIsDeletedOnTheWordOfADeviceThatIsOut() = household {
        append(3)
        val good = publish(television)
        append(2)
        val bad = publish(phone)
        cutOff(television, phone)
        time.advance(Duration.ofDays(400))
        assertEquals(5, entries())
        assertEquals(listOf(bad, good), kept())
        assertTrue(readSnapshots(vault).isWhole)
        assertNotNull(getBlob(vault, good!!))
    }

    /** One that was there before the storage noted who sends them. */
    @Test
    fun norOnThatOfNobodyKnowsWhom() = household {
        append(3)
        val state = randomId()
        putBlob(vault, state, ByteArray(10), Long.MAX_VALUE)
        writing<Unit> { database.snapshotQueries.insertSnapshot(vault, state, Sealed.header(state), 3, clock.millis(), clock.millis(), null) }
        time.advance(Duration.ofDays(31))
        assertEquals(3, entries())
        val next = publish(television)
        time.advance(Duration.ofDays(31))
        assertEquals(0, entries())
        assertEquals(listOf(next), kept())
    }

    @Test
    fun theOneOfADeviceThatStaysHasThemAllDeleted() = household {
        append(3)
        publish(phone)
        val bad = List(20) { publish(phone)!! }
        cutOff(phone)
        val next = publish(television)
        repeat(StorageLimits.SNAPSHOTS * 2) { publish(television) }
        assertTrue("what they took is given back as it is needed", kept().none { it in bad })
        time.advance(Duration.ofDays(31))
        assertEquals(0, entries())
        assertEquals(1, kept().size)
        assertNotNull(next)
        bad.forEach { assertNull(getBlob(vault, it)) }
    }

    @Test
    fun oneDeviceDoesNotCrowdOutTheOthers() = household {
        append(1)
        val before = publish(television)
        append(1)
        publish(phone)
        val good = publish(television)
        repeat(20) { publish(phone) }
        assertEquals(StorageLimits.SNAPSHOTS, kept().size)
        assertTrue(kept().containsAll(listOf(before, good)))
        cutOff(phone)
        assertTrue(kept().containsAll(listOf(before, good)))
    }

    /** The household writes again, and publishes what will have the rest deleted. */
    @Test
    fun aVaultThatTheyFilledTakesTheSnapshotOfADeviceThatStays() = household {
        val quota = 40L * 1_048_576
        val large = 31 * 1_048_576
        append(1)
        val good = publish(phone, maxBytes = quota)
        assertNotNull(publish(phone, large, quota))
        assertNotNull(publish(phone, large, quota))
        assertNull("there is no room for a third one", publish(phone, large, quota))
        assertEquals(AppendResult.QuotaExceeded, append(maxBytes = quota))
        cutOff(phone)
        assertTrue(append(maxBytes = quota) is AppendResult.Appended)
        val next = publish(television, large, quota)
        assertNotNull(next)
        assertEquals("the one before them is not deleted", listOf(good), kept().filter { it == good })
        time.advance(Duration.ofDays(31))
        assertEquals(0, entries())
        assertEquals(listOf(next), kept())
    }

    /** The one state that a full vault has room for may be that of the device that was lost: it stays until another one stands for what it holds. */
    @Test
    fun theStateOfALostDeviceDoesNotKeepOutTheNextOne() = household {
        val large = 50 * 1_048_576
        append(1)
        val lost = publish(phone, large, maxBytes = 10_000)
        assertNotNull(lost)
        assertNull(publish(television, large, maxBytes = 10_000))
        cutOff(phone)
        val next = publish(television, large, maxBytes = 10_000)
        assertEquals(listOf(next, lost), kept())
    }

    /** Keyrings that nobody reads have the storage take a later epoch than the one that the 24 words then give. */
    @Test
    fun theKeyringOfTheWordsTakesAwayTheSnapshotsOfALaterKeyThanItsOwn() = household {
        append(1)
        val good = publish(television)
        val first = keyringInForce(vault)!!.bytes
        val noise = fakeKeyring(vault, 2, 2, sha256(first), devices = listOf(phone))
        val more = fakeKeyring(vault, 3, 3, sha256(noise), devices = listOf(phone))
        assertTrue(swapKeyring(vault, 1, noise, anyKept = false, maxBytes = Long.MAX_VALUE) is SwapResult.Swapped)
        val asGood = publish(phone, epoch = 2)
        assertTrue(swapKeyring(vault, 2, more, anyKept = false, maxBytes = Long.MAX_VALUE) is SwapResult.Swapped)
        val bad = publish(phone, epoch = 3)
        assertEquals(listOf(bad, asGood, good), kept())
        val ofTheWords = fakeKeyring(vault, 2, 2, sha256(first), devices = listOf(television))
        assertTrue(swapKeyring(vault, 1, ofTheWords, anyKept = true, maxBytes = Long.MAX_VALUE) is SwapResult.Swapped)
        assertEquals(listOf(asGood, good), kept())
        assertNull(getBlob(vault, bad!!))
    }

    /** Whoever has a token could otherwise fill the storage by publishing for ever, and the quota would not say so. */
    @Test
    fun whatIsRememberedOfTheSnapshotsThatAreGoneIsCounted() = household {
        append(1)
        repeat(StorageLimits.SNAPSHOTS) { publish(phone) }
        val before = usageBytes(vault)
        repeat(20) { publish(phone) }
        val after = usageBytes(vault)
        assertEquals(StorageLimits.SNAPSHOTS, kept().size)
        assertTrue("$before then $after", after - before >= 20 * 70)
        val remembered = after - before
        val quota = after - StorageLimits.KEYRING_RESERVE
        val first = keyringInForce(vault)!!.bytes
        val next = fakeKeyring(vault, 2, 2, sha256(first), devices = listOf(television))
        assertTrue("a keyring of a new key has them forgotten, and takes their room", next.size <= remembered)
        assertTrue(swapKeyring(vault, 1, next, anyKept = false, maxBytes = quota) is SwapResult.Swapped)
        assertEquals(before + next.size, usageBytes(vault))
    }

    /** The delay of the copy may have passed long ago: what its devices would publish today, and what whoever has a stolen token put there, would be purged at the first read. */
    @Test
    fun aCopyThatIsPutBackStartsTheThirtyDaysAgain() = household {
        append(3)
        publish(television)
        time.advance(Duration.ofDays(200))
        renewJournals()
        assertEquals(3, entries())
        time.advance(Duration.ofDays(29))
        assertEquals(3, entries())
        time.advance(Duration.ofDays(2))
        assertEquals(0, entries())
        renewJournals()
        assertNull("what was purged waits no more", database.snapshotQueries.dueSnapshot(vault, Long.MAX_VALUE).executeAsOne().seq)
    }

    private fun assertNull(message: String, value: Any?) = assertEquals(message, null, value)
}
