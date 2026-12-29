package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.crypto.ForkEnd
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.endOfFork
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.members
import io.github.zimbrel.qorvel.core.vault.owedTo
import io.github.zimbrel.qorvel.core.vault.shown
import io.github.zimbrel.qorvel.core.vault.takenOut
import io.github.zimbrel.qorvel.core.vault.wantedOut

/**
 * The [devices] that keep their place in a [vault] taken back with its words unless the user says otherwise: those of the last keyring that this device and the storage have in common,
 * but for this one. [from] is what that list is worth. This device had taken those [returning] out since. [takenOut] is by whom it was taken out itself, when a device did.
 * Those [addedSince] lose their place whatever the user says, as the words sign on top of that keyring; it [may leave others out][mayLeaveOthersOut] that this device cannot name.
 * Those that are [cut] exchange nothing any more, even if they keep their place: the storage refuses them for good, since this device had it do so or, for one that was out, whoever took it out. Those that [mayBeCut] are those that it was asked to refuse, and did not answer for.
 * [members] are all those that the vault names, for who let another one in. Those [leaving] are taken out by the user already, the ones that lost their place there meanwhile included, and those that [cameBy] them are to be asked about.
 */
class DevicesAtStake internal constructor(
    val vault: String,
    val devices: List<VaultDevice>,
    val from: DevicesFrom,
    val returning: Set<String>,
    val takenOut: TakenOut?,
    val addedSince: List<VaultDevice>,
    val mayLeaveOthersOut: Boolean,
    val members: List<VaultMember>,
    val leaving: Set<String>,
    val cameBy: Set<String>,
    val cut: Set<String>,
    val mayBeCut: Set<String>,
    internal val common: ByteArray,
    internal val inForce: ByteArray,
) {
    /** For whoever shows them without a storage. */
    constructor(
        vault: String,
        devices: List<VaultDevice>,
        from: DevicesFrom,
        returning: Set<String> = emptySet(),
        takenOut: TakenOut? = null,
        addedSince: List<VaultDevice> = emptyList(),
        mayLeaveOthersOut: Boolean = false,
        members: List<VaultMember> = emptyList(),
        leaving: Set<String> = emptySet(),
        cameBy: Set<String> = emptySet(),
        cut: Set<String> = emptySet(),
        mayBeCut: Set<String> = emptySet(),
    ) : this(vault, devices, from, returning, takenOut, addedSince, mayLeaveOthersOut, members, leaving, cameBy, cut, mayBeCut, ByteArray(0), ByteArray(0))
}

/** What the 24 words find to take back. */
sealed interface TakeBackReading {
    /** [formerChoice] is what the user said of the devices, or of those of another vault, by the last try that came to nothing. */
    class Found(val devices: DevicesAtStake, val formerChoice: PlacesChosen? = null) : TakeBackReading

    /** Never [TakeBackOutcome.Taken]. */
    data class Refused(val why: TakeBackOutcome) : TakeBackReading
}

/** [inForce] is the hash of the keyring that the storage has in force. The user takes out those of [removing], which the storage has yet to hear of, and took out those of [takenOut] before; this device had the storage refuse those of [cut], and maybe those of [mayBeCut]. */
internal fun KeyringFork.atStake(vault: OpenedVault, inForce: ByteArray, removing: Set<Identifier>, takenOut: Set<String>, cut: Set<String>, mayBeCut: Set<String>): DevicesAtStake {
    val body = common.body
    val gone = vault.keyring.body.devices.filterNot { it.isActive }.mapTo(HashSet()) { it.identifier }
    val shown = body.devices.filter { it.isActive && it.identifier != vault.author }
    val members = body.members(vault.author)
    val ids = shown.mapTo(HashSet()) { "${it.identifier}" }
    val out = members.wantedOut(removing.mapTo(HashSet()) { "$it" }, takenOut)
    val returning = shown.filter { it.identifier in gone }.mapTo(LinkedHashSet()) { "${it.identifier}" }
    val remover = theirs?.takeIf { vault.author in it.revoked }?.author
    return DevicesAtStake(
        "${common.vault}", shown.map(body::shown), worth(vault, remover), returning,
        remover?.takeIf { it != Identifier.RECOVERY }?.let { body.takenOut(vault.author, it) },
        addedSince(vault), mayLeaveOthersOut = theirChain.isNotEmpty() && theirs?.last == null, members, leaving = out, cameBy = members.owedTo(out) intersect ids, cut = returning + (cut intersect ids), mayBeCut = (mayBeCut intersect ids) - returning, common.hash, inForce,
    )
}

/** Those that have their place in what this device holds or in what the storage has, and that the last keyring of both does not know. */
private fun KeyringFork.addedSince(vault: OpenedVault): List<VaultDevice> {
    val known = common.body.devices.mapTo(HashSet()) { it.identifier }
    return listOfNotNull(vault.keyring.body, theirs?.last?.body)
        .flatMap { body -> body.devices.filter { it.isActive && it.identifier !in known }.map(body::shown) }
        .distinctBy { it.id }
}

/** Nothing is proposed where nothing tells whom to believe: the words that somebody else has, two branches of the same weight, or what no device wrote. */
private fun KeyringFork.worth(vault: OpenedVault, remover: Identifier?): DevicesFrom {
    val isTold = when {
        // The storage is only behind.
        theirChain.isEmpty() -> true
        theirs == null -> false
        ours != null && endOfFork(ours, theirs) != ForkEnd.THEIRS -> false
        // It took out the one that this device followed, and still has its place: it is as likely to be in the wrong hands as if it had taken this one out, which it did not do.
        vault.author !in theirs.revoked && ours != null && ours.author in theirs.revoked -> false
        else -> remover != Identifier.RECOVERY
    }
    return if (isTold) DevicesFrom.STORAGE else DevicesFrom.SPOILED_STORAGE
}
