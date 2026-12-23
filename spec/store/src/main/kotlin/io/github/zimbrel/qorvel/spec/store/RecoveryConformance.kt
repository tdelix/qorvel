package io.github.zimbrel.qorvel.spec.store

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * The change of recovery code of a storage that answers it in one request (the Docker server, the Worker).
 *
 * TO BE REVIEWED once the security review of the protocol is done: what a new code replaces, who may ask for it and what the old token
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
}
