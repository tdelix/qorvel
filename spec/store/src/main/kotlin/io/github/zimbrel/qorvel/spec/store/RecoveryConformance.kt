package io.github.zimbrel.qorvel.spec.store

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * What a storage that answers in one request (the Docker server, the Worker) does for whoever has the 24 words: the change of the code, and the keyring that gets past those that no device takes.
 *
 * The change of the code is TO BE REVIEWED once the security review of the protocol is done: what a new code replaces, who may ask for it and what the old token
 * still opens are being settled there. Until then these cases state only what the user decided: the vault stays, the pointer from the
 * new words replaces the old one and the old one is erased, in one step, and every keyring version is kept.
 */
abstract class RecoveryConformance {
    protected abstract fun subject(): Subject

    private lateinit var s: Subject
    private lateinit var recovery: RecoveryStore

    @Before
    fun open() {
        s = subject()
        assumeTrue("no change of recovery code", s.recovery != null && s.recoveryHash != null)
        recovery = checkNotNull(s.recovery)
    }

    private val first get() = checkNotNull(s.recoveryHash)

    @Test
    fun theFirstPointerLeadsToTheVault() = runBlocking {
        assertEquals(s.vault, recovery.findVault(first))
        assertNull(recovery.findVault(Sealed.hash()))
    }

    @Test
    fun aNewCodeKeepsTheSameVaultAndReplacesThePointerAtOnce() = runBlocking {
        val next = Sealed.next(s.vault, s.firstKeyring, epoch = 2)
        val newHash = Sealed.hash()
        assertEquals(RecoveryOutcome.Changed, recovery.changeRecovery(1, next, newHash))
        assertEquals("the same vault", s.vault, recovery.findVault(newHash))
        assertNull("the old pointer is erased", recovery.findVault(first))
        assertEquals(2L, s.store.keyring().version)
        assertArrayEquals(next, s.store.keyring().value)
        assertArrayEquals("every version is kept", s.firstKeyring, s.store.keyringVersion(1))
    }

    @Test
    fun aKeyringThatDoesNotFollowChangesNothing() = runBlocking {
        val newHash = Sealed.hash()
        val stale = Sealed.next(s.vault, s.firstKeyring)
        assertEquals(RecoveryOutcome.KeyringChanged, recovery.changeRecovery(7, stale, newHash))
        val wrongChain = Sealed.keyring(s.vault, 2, previous = Sealed.hash())
        assertEquals(RecoveryOutcome.KeyringChanged, recovery.changeRecovery(1, wrongChain, newHash))
        assertEquals(RecoveryOutcome.KeyringChanged, recovery.changeRecovery(1, "garbage".toByteArray(), newHash))
        assertEquals("the old pointer still leads to the vault", s.vault, recovery.findVault(first))
        assertNull(recovery.findVault(newHash))
        assertEquals(1L, s.store.keyring().version)
    }

    @Test
    fun theChangeCanBeFollowedByAnother() = runBlocking {
        val second = Sealed.next(s.vault, s.firstKeyring, epoch = 2)
        val hash2 = Sealed.hash()
        assertEquals(RecoveryOutcome.Changed, recovery.changeRecovery(1, second, hash2))
        val third = Sealed.next(s.vault, second, epoch = 3)
        val hash3 = Sealed.hash()
        assertEquals(RecoveryOutcome.Changed, recovery.changeRecovery(2, third, hash3))
        assertEquals(s.vault, recovery.findVault(hash3))
        assertNull(recovery.findVault(hash2))
        assertNull(recovery.findVault(first))
        assertEquals(3L, s.store.keyring().version)
    }

    private suspend fun swapped(previous: ByteArray, expected: Long, epoch: Long = 1): ByteArray =
        Sealed.next(s.vault, previous, epoch).also { assertTrue(s.store.swapKeyring(expected, it)) }

    private suspend fun refused(block: suspend () -> Unit) = assertEquals(StoreError.Malformed, runCatching { block() }.exceptionOrNull().let { it as? StoreException }?.error)

    @Test
    fun theWordsFollowAnyVersionThatIsServedAndSetAsideWhatCameSince() = runBlocking {
        val second = swapped(s.firstKeyring, 1)
        val noise = swapped(swapped(second, 2), 3)
        val ofTheWords = Sealed.next(s.vault, second, epoch = 2)
        assertTrue(recovery.swapByWords(2, sha256(noise), ofTheWords))
        assertEquals(3L, s.store.keyring().version)
        assertArrayEquals(ofTheWords, s.store.keyring().value)
        assertArrayEquals(ofTheWords, s.store.keyringVersion(3))
        assertNull("what was set aside is not served", s.store.keyringVersion(4))
        assertArrayEquals(second, s.store.keyringVersion(2))
        assertTrue("and the vault goes on", s.store.swapKeyring(3, Sealed.next(s.vault, ofTheWords, epoch = 2)))
    }

    /** A device was taken out while its user looked at the list: that is not undone unseen. A number may come back, a hash does not. */
    @Test
    fun theWordsSetNothingAsideButWhatTheySaw() = runBlocking {
        val second = swapped(s.firstKeyring, 1)
        val meanwhile = swapped(second, 2)
        val ofTheWords = Sealed.next(s.vault, second, epoch = 2)
        for (seen in listOf(sha256(second), Sealed.hash(), sha256(s.firstKeyring))) assertFalse(recovery.swapByWords(2, seen, ofTheWords))
        assertArrayEquals(meanwhile, s.store.keyring().value)
        assertTrue(recovery.swapByWords(2, sha256(meanwhile), ofTheWords))
        assertFalse("the one that had this number", recovery.swapByWords(3, sha256(meanwhile), Sealed.next(s.vault, ofTheWords, epoch = 2)))
        assertArrayEquals(ofTheWords, s.store.keyring().value)
    }

    @Test
    fun aKeyringOfTheWordsIsHeldToTheSameRules() = runBlocking {
        val seen = sha256(s.firstKeyring)
        refused { recovery.swapByWords(1, seen, Sealed.next(s.vault, s.firstKeyring, epoch = 3)) }
        refused { recovery.swapByWords(1, seen, Sealed.keyring(s.vault, 2, previous = Sealed.hash())) }
        assertFalse("a version that is not served", recovery.swapByWords(7, seen, Sealed.next(s.vault, s.firstKeyring)))
        assertEquals(RecoveryOutcome.KeyringChanged, recovery.changeRecovery(1, Sealed.next(s.vault, s.firstKeyring, epoch = 3), Sealed.hash()))
        assertArrayEquals(s.firstKeyring, s.store.keyring().value)
    }

    @Test
    fun theStorageSaysWhichVersionTheWordsSignedLast() = runBlocking {
        assertEquals(1L, recovery.wordsVersion())
        val second = swapped(s.firstKeyring, 1)
        assertEquals("a device signed the second one", 1L, recovery.wordsVersion())
        val third = Sealed.next(s.vault, second, epoch = 2)
        assertTrue(recovery.swapByWords(2, sha256(second), third))
        assertEquals(3L, recovery.wordsVersion())
        val fourth = Sealed.next(s.vault, third, epoch = 3)
        assertEquals(RecoveryOutcome.Changed, recovery.changeRecovery(3, fourth, Sealed.hash()))
        assertEquals(4L, recovery.wordsVersion())
        assertTrue(recovery.swapByWords(1, sha256(fourth), Sealed.next(s.vault, s.firstKeyring, epoch = 2)))
        assertEquals("the later ones are set aside", 2L, recovery.wordsVersion())
    }

    private suspend fun admitted(vararg devices: String): List<Boolean> = devices.map { recovery.isAdmitted(it) }

    @Test
    fun theWordsCutEveryoneOffButThoseTheyKeepAtOnce() = runBlocking {
        val (stays, leaves, unknown) = List(3) { Sealed.id() }
        recovery.admit(stays)
        recovery.admit(leaves)
        val first = sha256(s.firstKeyring)
        repeat(2) {
            assertArrayEquals("the same when it is asked again, its answer being lost", first, recovery.keepOnly(setOf(stays, unknown), 1, first, noise = null))
            assertEquals(listOf(true, false, false), admitted(stays, leaves, unknown))
        }
        val noise = swapped(s.firstKeyring, 1)
        val more = swapped(noise, 2)
        assertArrayEquals("what is on top of a keyring that nobody takes is set aside with it", sha256(more), recovery.keepOnly(emptySet(), 1, first, sha256(noise)))
        assertEquals(listOf(false, false, false), admitted(stays, leaves, unknown))
        assertArrayEquals("no keyring is touched", more, s.store.keyring().value)
    }

    @Test
    fun theWordsCutNobodyOffWhereAnythingElseCameMeanwhile() = runBlocking {
        val device = Sealed.id()
        recovery.admit(device)
        val first = sha256(s.firstKeyring)
        assertNull("another one of that number", recovery.keepOnly(emptySet(), 1, Sealed.hash(), noise = null))
        assertNull("nothing follows it", recovery.keepOnly(emptySet(), 1, first, Sealed.hash()))
        val second = swapped(s.firstKeyring, 1)
        assertNull("one that may hold came", recovery.keepOnly(emptySet(), 1, first, noise = null))
        assertNull("in the place of the noise too", recovery.keepOnly(emptySet(), 1, first, Sealed.hash()))
        assertNull("a version that is not served", recovery.keepOnly(emptySet(), 3, sha256(second), noise = null))
        assertEquals(listOf(true), admitted(device))
    }
}
