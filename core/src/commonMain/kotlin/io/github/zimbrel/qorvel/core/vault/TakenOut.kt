package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeyringBody
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice

/**
 * This device lost its place in the vault by the hand of the one named [by], which may be in the wrong ones: [suspects] are those that still have theirs among it, when [isByThere], and
 * those that it let in, itself or by another one. [addedBy] is who had let it in, when that is known.
 *
 * [letInBy] is the first one that still has its place among those it owes its own to, whoever let it in and lost its place since being looked past: it may have used the one named to
 * be out of sight. It may as well be a device of the home, whose guest was stolen: it is no suspect, and is for the user to answer for.
 */
data class TakenOut(val by: String, val isByThere: Boolean, val suspects: Set<String>, val addedBy: AddedBy? = null, val letInBy: String? = null)

/**
 * What this body says of how [own] was taken out by [remover]. Null when the 24 words did, whom nobody else has, or a device that it does not name. Nothing is
 * looked for past [own]: neither those that it let in itself, nor who let it in.
 */
internal fun KeyringBody.takenOut(own: Identifier, remover: Identifier): TakenOut? {
    val by = devices.find { it.identifier == remover } ?: return null
    val letIn = members(own).filterNot { it.isThisOne }.letInBy(setOf("$remover")).map { it.id }
    val suspects = if (by.isActive) setOf("$remover") + letIn else letIn.toSet()
    return TakenOut(by.name, by.isActive, suspects, addedByOf(by), activeBehind(by, own)?.let { "${it.identifier}" }?.takeIf { it !in suspects })
}

/** The first active one of those that [device] owes its place to, up to [own]. */
private fun KeyringBody.activeBehind(device: KeyringDevice, own: Identifier): KeyringDevice? {
    val looked = mutableSetOf(device.identifier, own)
    var next = devices.find { it.identifier == device.addedBy }
    // Nothing keeps a storage from showing devices that let each other in.
    while (next != null && looked.add(next.identifier)) {
        if (next.isActive) return next
        next = next.addedBy.let { by -> devices.find { it.identifier == by } }
    }
    return null
}

private fun KeyringBody.addedByOf(device: KeyringDevice): AddedBy? =
    if (device.addedBy == Identifier.RECOVERY) AddedBy.Words else devices.find { it.identifier == device.addedBy }?.let { AddedBy.Device(it.name) }

/** The devices of this body, [own] being this one. */
internal fun KeyringBody.members(own: Identifier): List<VaultMember> = devices.map {
    VaultMember("${it.identifier}", it.name, it.platform, it.isActive, isThisOne = it.identifier == own, addedBy = "${it.addedBy}".takeIf { _ -> it.addedBy != Identifier.RECOVERY })
}

/** [device], one of this body, as it is shown to the user. */
internal fun KeyringBody.shown(device: KeyringDevice) = VaultDevice("${device.identifier}", device.name, device.platform, addedByOf(device))
