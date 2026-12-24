package io.github.zimbrel.qorvel.server.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What whoever has the token of a device may put in the place of the keyring, and what is left to whoever has the 24 words. */
class KeyringNoiseTest {
    private val vault = randomId()
    private val device = randomId()
    private val tokenHash = randomHash()
    private val recoveryHash = randomHash()
    private val first = fakeKeyring(vault, 1, devices = listOf(device))

    private fun withStore(body: (SyncStore) -> Unit) = SyncDatabase.open(tempDirectory()).use { db ->
        val store = SyncStore(db.database, ManualClock())
        assertEquals(CreateResult.Created, store.createVault(vault, device, recoveryHash, first, 1, tokenHash))
        body(store)
    }

    private fun SyncStore.swap(expected: Long, next: ByteArray, isOfTheWords: Boolean = false, maxBytes: Long = Long.MAX_VALUE) =
        swapKeyring(vault, expected, next, anyKept = isOfTheWords, maxBytes = maxBytes)

    private fun after(previous: ByteArray, version: Long, epoch: Long = 1, envelopes: Int = 2) =
        fakeKeyring(vault, version, epoch, sha256(previous), envelopes, devices = listOf(device))

    @Test
    fun aFullVaultStillTakesTheKeyringOfTheWords() = withStore { store ->
        val noise = after(first, 2)
        store.swap(1, noise)
        // Whoever put the noise there filled all that a device may fill.
        val maxBytes = store.usageBytes(vault) - StorageLimits.KEYRING_RESERVE
        assertEquals(SwapResult.QuotaExceeded, store.swap(2, after(noise, 3), maxBytes = maxBytes))
        val ofTheWords = after(first, 2, epoch = 2)
        assertEquals(2L, (store.swap(1, ofTheWords, isOfTheWords = true, maxBytes = maxBytes) as SwapResult.Swapped).version)
        assertEquals("what is set aside takes no room", (first.size + ofTheWords.size).toLong(), store.usageBytes(vault))
    }

    @Test
    fun aFullVaultStillTakesNewWords() = withStore { store ->
        val maxBytes = store.usageBytes(vault) - StorageLimits.KEYRING_RESERVE
        val newHash = randomHash()
        assertEquals(ChangeRecoveryResult.Changed, store.changeRecovery(vault, 1, after(first, 2, epoch = 2), newHash, maxBytes))
        assertEquals(vault, store.findVault(newHash))
    }

    @Test
    fun theEpochGoesUpByOneAtMost() = withStore { store ->
        for (epoch in listOf(3L, 4_294_967_295L)) {
            assertEquals("$epoch", SwapResult.Malformed, store.swap(1, after(first, 2, epoch)))
            assertEquals("$epoch", ChangeRecoveryResult.Malformed, store.changeRecovery(vault, 1, after(first, 2, epoch), randomHash()))
        }
        val second = after(first, 2, epoch = 2)
        assertTrue(store.swap(1, second) is SwapResult.Swapped)
        assertEquals("nor down", SwapResult.Malformed, store.swap(2, after(second, 3, epoch = 1)))
    }

    /** 256 devices and the 24 words: each one more would have to be cut off by a request of its own. */
    @Test
    fun aKeyringNamesNoMoreThanAVaultHolds() = withStore { store ->
        assertEquals(SwapResult.Malformed, store.swap(1, after(first, 2, envelopes = 258)))
        assertTrue(store.swap(1, after(first, 2, envelopes = 257)) is SwapResult.Swapped)
    }

    /** Whoever put the noise there may have had tokens made that no keyring names. */
    @Test
    fun theKeyringOfTheWordsThatSetsOthersAsideLeavesNoTokenToWhoeverItDoesNotName() = withStore { store ->
        val hidden = randomHash()
        store.addDevice(vault, randomId(), hidden)
        store.swap(1, after(first, 2))
        assertNotNull(store.authenticateDevice(hidden))
        store.swap(1, after(first, 2, epoch = 2), isOfTheWords = true)
        assertNull(store.authenticateDevice(hidden))
        assertNotNull(store.authenticateDevice(tokenHash))
    }
}
