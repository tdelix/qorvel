package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.FoundVault
import io.github.zimbrel.qorvel.tv.vault.Opening
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation

/** Backups that are nowhere, of a vault that is not there: one folder, chosen, has them. */
internal class FakeRestores : Restores {
    override val folders = FakeBackups.Folders()
    val reads = mutableListOf<Pair<String, String>>()
    val devices = listOf(VaultDevice("a1", "Salon", "android-tv", AddedBy.Words), VaultDevice("b2", "Chambre", "fire-tv", AddedBy.Device("Salon")))
    var refusal: Opening? = null
    var outcome = RestoreOutcome.RESTORED
    var takesBackups = true

    /** Has what is asked wait for it. */
    var gate: CompletableDeferred<Unit>? = null
    var without: Set<String>? = null
    var isInPlace: Boolean? = null
    var closed = 0
    var returning = emptySet<String>()
    var members = emptyList<VaultMember>()
    var confirmed: Confirmed? = null
    private var chosen: String? = null

    /** The folder that never answers. */
    var dead: String? = null

    override suspend fun isOwn() = chosen == null

    override suspend fun place() = chosen?.let(BackupPlace::Chosen) ?: BackupPlace.Own

    override suspend fun choose(folder: String) {
        chosen = folder
    }

    override suspend fun useOwn() {
        chosen = null
    }

    override suspend fun files(): List<BackupFile> {
        if (chosen != null && chosen == dead) awaitCancellation()
        return if (chosen == null) emptyList() else FILES
    }

    override suspend fun toKeep() = chosen.also { if (it != null && it == dead) awaitCancellation() }

    override suspend fun keep() = takesBackups.also { if (chosen != null && chosen == dead) awaitCancellation() }

    override suspend fun read(name: String, words: String): FoundReading {
        reads += name to words
        gate?.await()
        refusal?.let { return FoundReading.Refused(it) }
        return FoundReading.Found(object : FoundVault {
            override val vault = "v1"
            override val devices = this@FakeRestores.devices
            override val from = DevicesFrom.BACKUP
            override val returning = this@FakeRestores.returning
            override val members = this@FakeRestores.members

            override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean): RestoreOutcome {
                this@FakeRestores.without = without
                this@FakeRestores.confirmed = confirmed
                this@FakeRestores.isInPlace = isInPlace
                return outcome
            }

            override fun close() {
                closed++
            }
        })
    }

    companion object {
        val FILES = listOf(
            BackupFile("qorvel-0a1b2c3d.qorvel", Instant.fromEpochSeconds(1_798_000_000)),
            BackupFile("qorvel-0a1b2c3d-export-2026-12-01.qorvel", Instant.fromEpochSeconds(1_796_100_000)),
        )
    }
}
