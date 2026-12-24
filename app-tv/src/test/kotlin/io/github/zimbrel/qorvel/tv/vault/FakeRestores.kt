package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import kotlinx.coroutines.CompletableDeferred

/** A vault that is not there, in backups that are not there either. */
internal class FakeRestores(val places: FakeBackups = FakeBackups()) : Restores, BackupPlaces by places {
    /** What each reading gives before the vault does. */
    var refusals: List<Opening> = emptyList()
    var outcome = RestoreOutcome.RESTORED
    val readings = mutableListOf<Pair<String, String>>()
    val vaults = mutableListOf<Fake>()
    var isBroken = false

    /** What was chosen for the reading alone. */
    var toKeep: String? = null
    var isKept = false

    /** Has a reading wait for it, then a restoration. */
    var gate: CompletableDeferred<Unit>? = null

    inner class Fake : FoundVault {
        override val devices = listOf(VaultDevice("a1", "Salon", "Android TV"), VaultDevice("b2", "Chambre", "Fire TV"))
        var without: Set<String>? = null
        var isInPlace = false
        var isClosed = false

        override suspend fun restore(without: Set<String>, isInPlace: Boolean): RestoreOutcome {
            gate?.await()
            if (isBroken) throw IllegalStateException("fictive")
            this.without = without
            this.isInPlace = isInPlace
            return outcome
        }

        override fun close() {
            isClosed = true
        }
    }

    override suspend fun backupPlace() = if (isKept) BackupPlace.Chosen(checkNotNull(toKeep)) else BackupPlace.Own

    override suspend fun toKeep() = toKeep

    override suspend fun keep(): Boolean {
        if (places.isAccepting) isKept = true
        return places.isAccepting
    }

    override suspend fun read(name: String, words: String): FoundReading {
        readings += name to words
        gate?.await()
        return refusals.getOrNull(readings.size - 1)?.let(FoundReading::Refused) ?: FoundReading.Found(Fake().also { vaults += it })
    }
}
