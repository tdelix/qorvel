package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.resources.vault_file_damaged
import io.github.zimbrel.qorvel.resources.vault_keys_not_kept
import io.github.zimbrel.qorvel.resources.vault_restore_has_vault
import io.github.zimbrel.qorvel.resources.vault_restore_known_device
import io.github.zimbrel.qorvel.resources.vault_restore_not_published
import io.github.zimbrel.qorvel.resources.vault_restore_pin_needed
import io.github.zimbrel.qorvel.resources.vault_storage_others_may_be_out
import io.github.zimbrel.qorvel.resources.vault_storage_others_out
import io.github.zimbrel.qorvel.resources.vault_storage_too_old
import org.jetbrains.compose.resources.StringResource

/** A vault read from a backup or a storage: it holds its keys until it is closed. */
interface FoundVault : AutoCloseable {
    /** Its identifier. */
    val vault: String
    val devices: List<VaultDevice>

    /** Every device that the vault names, for who let another one in; empty where that is not known. */
    val members: List<VaultMember> get() = emptyList()

    /** Where these were read. */
    val from: DevicesFrom

    /** Those of [devices] that lost their place already, as this device knew: they are not given it back unless the user says so. */
    val returning: Set<String> get() = emptySet()

    /** Those of [devices] that the storage refuses for good: with their place or not, they exchange nothing until they are added again. */
    val cut: Set<String> get() = emptySet()

    /** Those of [devices] that it was asked to refuse, and did not answer for. */
    val mayBeCut: Set<String> get() = emptySet()

    /** Which device took this one out of the vault: it loses its place, with those that it let in, unless the user says otherwise. */
    val takenOut: TakenOut? get() = null

    /** What the user said by a former try, which came to nothing: those that it was to take out may have no access already, and lose their place unless the user says otherwise. */
    val formerChoice: PlacesChosen? get() = null

    /** Those that the user took out in the place that this device lost there, whether they are among [devices] still or not. */
    val wanted: Set<String> get() = emptySet()

    /** Those of [devices] that came by one that the user took out by that try, whoever took it out in the end: they lose their place unless the user says otherwise. */
    val cameBy: Set<String> get() = emptySet()

    /** What came last where they were read is read by no device: one that was taken out may be in [devices] again. */
    val isEndUnreadable: Boolean get() = false

    /** What this device last knew of the vault is not there. */
    val isUnlikeHeld: Boolean get() = false

    /**
     * Makes this device one of it; those named in [without] lose their place, those of them that are [along] for the only reason that whoever let them in does, and [confirmed] keep it by
     * the answer to a question about them alone. [isInPlace]: this device leaves the vault that it cannot read any more.
     */
    suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean): RestoreOutcome
}

/** What a backup and the 24 words give on a device without a vault, or that lost the keys of its own. */
sealed interface FoundReading {
    /** The caller closes [vault]. */
    class Found(val vault: FoundVault) : FoundReading

    class Refused(val why: Opening) : FoundReading
}

/** Why this device was not made one of a vault; null when it was. */
fun RestoreOutcome.asRefusal(): StringResource? = when (this) {
    RestoreOutcome.RESTORED -> null
    RestoreOutcome.HAS_VAULT -> Res.string.vault_restore_has_vault
    RestoreOutcome.KNOWN_DEVICE -> Res.string.vault_restore_known_device
    RestoreOutcome.NOT_PUBLISHED -> Res.string.vault_restore_not_published
    RestoreOutcome.OTHERS_OUT -> Res.string.vault_storage_others_out
    RestoreOutcome.OTHERS_MAY_BE_OUT -> Res.string.vault_storage_others_may_be_out
    RestoreOutcome.STORAGE_TOO_OLD -> Res.string.vault_storage_too_old
    RestoreOutcome.KEYS_NOT_KEPT -> Res.string.vault_keys_not_kept
    RestoreOutcome.PIN_NEEDED -> Res.string.vault_restore_pin_needed
    RestoreOutcome.CLOCK_REFUSED -> Res.string.vault_backup_clock
    RestoreOutcome.DAMAGED -> Res.string.vault_file_damaged
}
