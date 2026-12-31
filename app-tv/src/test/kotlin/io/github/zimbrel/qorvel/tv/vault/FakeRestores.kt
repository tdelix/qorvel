package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.VaultMember
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation

/** A vault that is not there, in backups that are not there either. */
internal class FakeRestores(val places: FakeBackups = FakeBackups()) : Restores, BackupPlaces by places {
    /** What each reading gives before the vault does. */
    var refusals: List<Opening> = emptyList()
    var outcome = RestoreOutcome.RESTORED
    val readings = mutableListOf<Pair<String, String>>()
    val vaults = mutableListOf<Fake>()
    var isBroken = false
    var from = DevicesFrom.BACKUP
    var returning: Set<String> = emptySet()
    var cut: Set<String> = emptySet()
    var mayBeCut: Set<String> = emptySet()
    var formerChoice: PlacesChosen? = null
    var cameBy: Set<String> = emptySet()
    var takenOut: TakenOut? = null
    var vault = "v1"
    var devices = listOf(VaultDevice("a1", "Salon", "Android TV", AddedBy.Words), VaultDevice("b2", "Chambre", "Fire TV", AddedBy.Device("Salon")))
    /** Who let each of [devices] in. */
    var members: List<VaultMember> = emptyList()
    var isEndUnreadable = false
    var isUnlikeHeld = false

    /** What was chosen for the reading alone. */
    var toKeep: String? = null
    var isKept = false

    /** Has a reading wait for it, then a restoration. */
    var gate: CompletableDeferred<Unit>? = null

    inner class Fake : FoundVault {
        override val vault = this@FakeRestores.vault
        override val devices = this@FakeRestores.devices
        override val members get() = this@FakeRestores.members
        override val from get() = this@FakeRestores.from
        override val returning get() = this@FakeRestores.returning
        override val cut get() = this@FakeRestores.cut
        override val mayBeCut get() = this@FakeRestores.mayBeCut
        override val takenOut get() = this@FakeRestores.takenOut
        override val cameBy get() = this@FakeRestores.cameBy
        override val formerChoice get() = this@FakeRestores.formerChoice
        override val isEndUnreadable get() = this@FakeRestores.isEndUnreadable
        override val isUnlikeHeld get() = this@FakeRestores.isUnlikeHeld
        var without: Set<String>? = null
        var confirmed: Confirmed? = null
        var along: Set<String>? = null
        var isInPlace = false
        var isClosed = false

        override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean): RestoreOutcome {
            gate?.await()
            if (isBroken) throw IllegalStateException("fictive")
            this.without = without
            this.confirmed = confirmed
            this.along = along
            this.isInPlace = isInPlace
            return outcome
        }

        override fun close() {
            isClosed = true
        }
    }

    /** The bedroom came by the living room, and the office by the bedroom. */
    fun chain() {
        devices = listOf(VaultDevice("a1", "Salon", "Android TV", AddedBy.Words), VaultDevice("b2", "Chambre", "Fire TV", AddedBy.Device("Salon")), VaultDevice("c3", "Bureau", "Android TV", AddedBy.Device("Chambre")))
        members = listOf("a1" to null, "b2" to "a1", "c3" to "b2").map { (id, by) -> VaultMember(id, id, "tv", isActive = true, isThisOne = false, addedBy = by) }
    }

    override suspend fun backupPlace() = if (isKept) BackupPlace.Chosen(checkNotNull(toKeep)) else BackupPlace.Own

    /** Whether the folder that was chosen for the reading never answers. */
    var isSilent = false

    override suspend fun toKeep() = toKeep.also { if (isSilent) awaitCancellation() }

    override suspend fun keep(): Boolean {
        if (isSilent) awaitCancellation()
        if (places.isAccepting) isKept = true
        return places.isAccepting
    }

    override suspend fun read(name: String, words: String): FoundReading {
        readings += name to words
        gate?.await()
        return refusals.getOrNull(readings.size - 1)?.let(FoundReading::Refused) ?: FoundReading.Found(Fake().also { vaults += it })
    }
}
