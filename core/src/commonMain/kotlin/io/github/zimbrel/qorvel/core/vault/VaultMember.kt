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
