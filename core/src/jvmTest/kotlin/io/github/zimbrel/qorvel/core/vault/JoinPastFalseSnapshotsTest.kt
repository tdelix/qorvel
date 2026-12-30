package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.StoredSnapshot
import io.github.zimbrel.qorvel.core.sync.rig.RigVault
import io.github.zimbrel.qorvel.core.sync.rig.makeVaultOn
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpSyncStore
import java.nio.ByteBuffer
import java.sql.DriverManager
import java.time.Duration
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope

/**
 * The 24 words against the real server, once whoever stole the one device of a household put there, with its token, snapshots that nobody reads and that say they stand for the whole
 * journal.
 */
internal class JoinPastFalseSnapshotsTest : WordsOnServer() {
    /** A television alone, and what its token gives to whoever has it. */
    private inner class Home(val tv: JournalBench, val made: RigVault) {
        val storage = HttpJournalStorage(client, base, made.vault, made.deviceToken)

        /** Puts a keyring there that no device reads and that says a new vault key. */
        suspend fun putNoise() {
            val store = HttpSyncStore(client, base, made.vault, made.deviceToken)
            val last = store.keyring()
            assertTrue(store.swapKeyring(last.version, noise(made.vault, last.value, listOf(tv.household.deviceName), ofNewKey = true)))
        }

        /** Puts one there, framed as a snapshot and that no device reads; its attachment. */
        suspend fun putFalse(epoch: Int = 1): String {
            val id = Random.nextBytes(16).toHexString()
            val header = ByteBuffer.allocate(45 + 256 + 16).put(1).putInt(epoch).put(id.hexToByteArray()).put(Random.nextBytes(24 + 256 + 16)).array()
            assertTrue(storage.publishSnapshot(StoredSnapshot(header, end()), id, Random.nextBytes(1_000)))
            return id
        }

        /** The last position of the journal. */
        suspend fun end(): String {
            var page = storage.readSince(null, 100)
            while (page.hasMore) page = storage.readSince(page.position, 100)
            return page.position
        }

        suspend fun join(device: JournalBench): String = assertIs<JoinOutcome.Done>(read(device, made.words).joinWithout("Living room")).deviceToken
    }

    /** The name "One" is in the journal alone. */
    private suspend fun CoroutineScope.homeWithAJournal(): Home {
        val tv = device(DEVICE, "Living room")
        return Home(tv, tv.makeVaultOn(client, base)).also {
            tv.name("one", "One")
            tv.name("two", "Two")
            settle(tv, it.storage)
        }
    }

    /** The name "One" is in a snapshot alone, and the name "Two" came after it. */
    private suspend fun CoroutineScope.homeWithASnapshot(): Home {
        val tv = device(DEVICE, "Living room")
        return Home(tv, tv.makeVaultOn(client, base)).also {
            tv.name("one", "One")
            leaveASnapshotAlone(tv, it.storage)
            tv.name("two", "Two")
            settle(tv, it.storage)
        }
    }

    private fun <T> inDatabase(ask: (java.sql.Statement) -> T): T =
        DriverManager.getConnection("jdbc:sqlite:${data.resolve("qorvel.db")}").use { database -> database.createStatement().use(ask) }

    private fun count(table: String) = inDatabase { it.executeQuery("SELECT count(*) FROM $table").getInt(1) }

    /** What is on the storage is as old as if [days] had gone by. */
    private fun letDaysGoBy(days: Long) = inDatabase {
        val millis = Duration.ofDays(days).toMillis()
        it.executeUpdate("UPDATE snapshot SET created_at = created_at - $millis, purge_after = purge_after - $millis")
    }

    private suspend fun CoroutineScope.assertTheWordsGiveEverythingBack(home: Home) {
        val tablet = tablet()
        assertBothNamesReach(tablet, home.made.vault, home.join(tablet))
    }

    @Test
    fun whatALostDeviceHadToldIsFoundPastAFalseSnapshot() = run {
        val home = homeWithASnapshot()
        home.putFalse()
        assertTheWordsGiveEverythingBack(home)
    }

    @Test
    fun soItIsPastTwentyOfThem() = run {
        val home = homeWithASnapshot()
        repeat(20) { home.putFalse() }
        assertTheWordsGiveEverythingBack(home)
        assertTrue(count("snapshot") < 10, "they do not fill the storage")
    }

    /** Two keyrings that nobody reads have the storage take an epoch above the one that the words give. */
    @Test
    fun soItIsPastOneThatSaysALaterKeyThanThatOfTheWords() = run {
        val home = homeWithASnapshot()
        repeat(2) { home.putNoise() }
        home.putFalse(epoch = 3)
        val tablet = tablet()
        val token = home.join(tablet)
        assertBothNamesReach(tablet, home.made.vault, token)
        val left = HttpJournalStorage(client, base, home.made.vault, token).snapshots().all
        assertTrue(left.none { signedEpoch(it.header) == 3L }, "nobody will ever have that key")
    }

    /**
     * A false snapshot of a later key had the true one and the journal deleted before the words took it away: the storage has nothing left of what the television told, which keeps its
     * place and still knows it. [isTvFirst]: it comes back before the tablet reads anything.
     */
    private fun theOneThatKnowsBringsEverythingBack(isTvFirst: Boolean, isFromSnapshot: Boolean) = run {
        val home = if (isFromSnapshot) homeWithASnapshot() else homeWithAJournal()
        repeat(2) { home.putNoise() }
        home.putFalse(epoch = 3)
        letDaysGoBy(31)
        home.end()
        assertEquals(0, count("entry"))
        val tablet = tablet()
        val storage = HttpJournalStorage(client, base, home.made.vault, assertIs<JoinOutcome.Done>(read(tablet, home.made.words).joinWithout()).deviceToken)
        assertEquals(0, count("snapshot"))
        if (!isTvFirst) {
            settle(tablet, storage)
            assertEquals(0, count("snapshot"), "whoever has not everything publishes nothing")
        }
        settle(home.tv, home.storage)
        assertTheTabletHas(tablet, home, storage)
        assertBothNamesReach(home.tv, home.made.vault, home.made.deviceToken)
    }

    private suspend fun CoroutineScope.assertTheTabletHas(tablet: JournalBench, home: Home, storage: HttpJournalStorage) {
        settle(tablet, storage)
        assertEquals(listOf("One", "Two"), listOf(tablet.textOf("one"), tablet.textOf("two")))
        assertEquals(1, count("snapshot"))
        val next = device("00000000-0000-4000-8000-0000000000e5", "Kitchen")
        assertBothNamesReach(next, home.made.vault, assertIs<JoinOutcome.Done>(read(next, home.made.words).joinWithout()).deviceToken)
    }

    @Test
    fun whatTheStorageLostComesBackWhenTheTabletIsFirst() = theOneThatKnowsBringsEverythingBack(isTvFirst = false, isFromSnapshot = true)

    @Test
    fun soItDoesWhenTheTelevisionIsFirst() = theOneThatKnowsBringsEverythingBack(isTvFirst = true, isFromSnapshot = true)

    @Test
    fun soItDoesFromATelevisionThatNeverTookASnapshot() = theOneThatKnowsBringsEverythingBack(isTvFirst = false, isFromSnapshot = false)

    @Test
    fun soItDoesFromSuchATelevisionWhenItIsFirst() = theOneThatKnowsBringsEverythingBack(isTvFirst = true, isFromSnapshot = false)

    @Test
    fun aJournalThatNoSnapshotStoodForIsReadFromItsBeginning() = run {
        val home = homeWithAJournal()
        repeat(2) { home.putFalse() }
        assertTheWordsGiveEverythingBack(home)
    }

    /** Whoever has the token saved the header and the attachment of the true one: they say what they said, and not that they stand for what came since. */
    @Test
    fun aTrueSnapshotSentAgainForMoreThanItStandsForHidesNothing() = run {
        val home = homeWithASnapshot()
        val before = assertNotNull(home.storage.readSince(null, 1).snapshot)
        val id = before.header.copyOfRange(5, 21).toHexString()
        home.tv.name("two", "Second")
        settle(home.tv, home.storage)
        home.storage.publishSnapshot(StoredSnapshot(before.header, home.end()), id, home.storage.readAttachment(id)!!)
        val tablet = tablet()
        settle(tablet, HttpJournalStorage(client, base, home.made.vault, home.join(tablet)))
        assertEquals("Second", tablet.textOf("two"))
    }

    /** It is not the last word of a device that was cut off that has the journal deleted. */
    @Test
    fun nothingIsDeletedOnTheWordOfADeviceThatIsOut() = run {
        val home = homeWithASnapshot()
        home.putFalse()
        letDaysGoBy(29)
        val first = tablet()
        // It is cut before it reads anything, and never comes back.
        home.join(first)
        letDaysGoBy(2)
        val entries = count("entry")
        val second = device("00000000-0000-4000-8000-0000000000e5", "Kitchen")
        val token = assertIs<JoinOutcome.Done>(read(second, home.made.words).joinWithout()).deviceToken
        settle(second, HttpJournalStorage(client, base, home.made.vault, token))
        assertTrue(count("entry") >= entries, "${count("entry")} of $entries")
        assertEquals("Two", second.textOf("two"))
    }

    /** Nobody asked anything of the storage for a month. */
    @Test
    fun theWordsComeInTimeAfterAMonthToo() = run {
        val home = homeWithASnapshot()
        home.putFalse()
        letDaysGoBy(31)
        assertTheWordsGiveEverythingBack(home)
    }

    @Test
    fun whoeverJoinedPublishesAgainAndTheFalseOnesGo() = run {
        for (home in listOf(homeWithASnapshot(), homeWithAJournal())) {
            val false3 = List(3) { home.putFalse() }
            val tablet = tablet()
            val storage = HttpJournalStorage(client, base, home.made.vault, home.join(tablet))
            settle(tablet, storage)
            val published = assertNotNull(storage.readSince(null, 1).snapshot).header.copyOfRange(5, 21).toHexString()
            assertTrue(published !in false3, "another one is there")
            letDaysGoBy(31)
            assertContentEquals(emptyList(), storage.readSince(null, 100).entries)
            false3.forEach { assertNull(storage.readAttachment(it)) }
            val next = device("00000000-0000-4000-8000-0000000000e5", "Kitchen")
            assertBothNamesReach(next, home.made.vault, assertIs<JoinOutcome.Done>(read(next, home.made.words).joinWithout()).deviceToken)
        }
    }

    private suspend fun JournalBench.textOf(channel: String) = (nameOf(channel) as? io.github.zimbrel.qorvel.core.overlay.OverlayValue.Text)?.value
}
