package io.github.zimbrel.qorvel.core.vault

/** A device of the vault, [id] being what names it there. [addedBy] is the one that let it in, null for the 24 words. */
data class VaultMember(val id: String, val name: String, val platform: String, val isActive: Boolean, val isThisOne: Boolean, val addedBy: String?)

/**
 * Those that still have their place and owe it to one of [devices], or to one that these let in: when a device was in the wrong hands, whoever takes it out
 * is to look at them too.
 */
fun List<VaultMember>.letInBy(devices: Set<String>): List<VaultMember> {
    val from = devices.toMutableSet()
    while (from.addAll(filter { it.addedBy in from }.map { it.id })) Unit
    return filter { it.isActive && it.id in from && it.id !in devices }
}

/** Those that keep a place that they owe to one of [devices], but for this device and those that it let in itself. */
fun List<VaultMember>.owedTo(devices: Set<String>): Set<String> {
    val others = filterNot { it.isThisOne }
    return devices.flatMapTo(LinkedHashSet()) { one -> others.letInBy(setOf(one)).map { it.id } }
}

/** Those that [from], which the user took out, had let in, even by way of others, and that the user has yet to say anything of. */
data class DeviceGuests(val from: VaultMember, val devices: List<VaultMember>)

/**
 * The guests of each of those [takenOut] by the user, with those of them that are kept already, whether it is out or [leaving]. One that has its place again was put back since: nothing is asked
 * of its guests. One guest may be in more than one of them.
 */
fun List<VaultMember>.guestsOf(takenOut: Map<String, Set<String>>, leaving: Set<String>): List<DeviceGuests> =
    filter { it.id in takenOut && (!it.isActive || it.id in leaving) }
        .map { from -> DeviceGuests(from, letInBy(setOf(from.id)).filterNot { it.isThisOne || it.id in leaving || it.id in takenOut.getValue(from.id) }) }
        .filter { it.devices.isNotEmpty() }
