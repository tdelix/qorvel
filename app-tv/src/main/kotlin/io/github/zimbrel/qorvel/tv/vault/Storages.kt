package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.vault.CreationStorage
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.JoinByWords
import io.github.zimbrel.qorvel.core.vault.JoinOutcome
import io.github.zimbrel.qorvel.core.vault.JoinReading
import io.github.zimbrel.qorvel.core.vault.JoinableVault
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RecoveryStorage
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultOnStorage
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_storage_address_wrong
import io.github.zimbrel.qorvel.resources.vault_storage_no_answer
import io.github.zimbrel.qorvel.resources.vault_storage_not_the_vault
import io.github.zimbrel.qorvel.resources.vault_storage_unknown_words
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Duration.Companion.seconds

/** The storages of vaults, each at its origin (`https://host`). */
internal interface Storages {
    /** Puts the vault of this device on the one at [origin]. */
    suspend fun connect(origin: String, code: String, words: String): PutOutcome

    /** The vault that [words] find at [origin]. [isInPlace]: for a device that gives up the one it is cut off from. */
    suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading
}

/**
 * The [Storages] as this device, [description], reaches them. [creationAt] and [recoveryAt] give what talks to the one at an origin, which this package does not
 * know how to make; they bound the time of each request.
 */
internal class DeviceStorages(
    private val put: VaultOnStorage,
    private val join: JoinByWords,
    private val description: DeviceDescription,
    private val creationAt: (origin: String) -> CreationStorage,
    private val recoveryAt: (origin: String) -> RecoveryStorage,
) : Storages {
    override suspend fun connect(origin: String, code: String, words: String): PutOutcome = put.put(creationAt(origin), origin, code, words)

    override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading {
        var reading: JoinReading? = null
        try {
            withTimeout(READING_TIMEOUT) { reading = join.read(recoveryAt(origin), origin, words, isInPlace) }
        } catch (_: Exception) {
            // One that came as the time was up would keep its keys.
            (reading as? JoinReading.Found)?.vault?.close()
            currentCoroutineContext().ensureActive()
            return refused(Res.string.vault_storage_no_answer)
        }
        return when (val read = checkNotNull(reading)) {
            is JoinReading.Found -> FoundReading.Found(Found(read.vault))
            is JoinReading.WrongWords -> FoundReading.Refused(Opening.WrongWords)
            JoinReading.UnusableOrigin -> refused(Res.string.vault_storage_address_wrong)
            JoinReading.UnknownWords -> refused(Res.string.vault_storage_unknown_words)
            JoinReading.NotTheVault -> refused(Res.string.vault_storage_not_the_vault)
            is JoinReading.Refused -> refused(checkNotNull(read.why.asRefusalOfStorage()))
        }
    }

    private fun refused(why: StringResource) = FoundReading.Refused(Opening.Refused(why))

    private inner class Found(private val vault: JoinableVault) : FoundVault, AutoCloseable by vault {
        override val devices get() = vault.devices

        /** Whether it is in the place of another one was told as it was read. */
        override suspend fun restore(without: Set<String>, isInPlace: Boolean) = when (val outcome = vault.join(description, without)) {
            is JoinOutcome.Done -> RestoreOutcome.RESTORED
            is JoinOutcome.Refused -> outcome.why
            JoinOutcome.NotTheVault -> RestoreOutcome.DAMAGED
        }
    }

    private companion object {
        val READING_TIMEOUT = 60.seconds
    }
}

/** As [asRefusal], where there is no file. */
internal fun RestoreOutcome.asRefusalOfStorage() = if (this == RestoreOutcome.DAMAGED) Res.string.vault_storage_not_the_vault else asRefusal()
