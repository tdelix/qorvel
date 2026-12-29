package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeyringBody
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice

/**
 * This device lost its place in the vault by the hand of the one named [by], [byId] in the vault, which may be in the wrong ones: [suspects] are those that still have theirs among it, when [isByThere], and
 * those that it let in, itself or by another one. [addedBy] is who had let it in, when that is known.
 *
 * [letInBy] are those that still have their place among those it owes its own to, the nearest first, whoever let it in and lost its place since being looked past: any of them may
 * have used the others to be out of sight. It may as well be a device of the home, whose guest was stolen: none is a suspect, and each is for the user to answer for.
 */
data class TakenOut(val by: String, val isByThere: Boolean, val suspects: Set<String>, val addedBy: AddedBy? = null, val letInBy: List<String> = emptyList(), val byId: String? = null)

/**
 * What this body says of how [own] was taken out by [remover]. Null when the 24 words did, whom nobody else has, or a device that it does not name. Nothing is
 * looked for past [own]: neither those that it let in itself, nor who let it in.
 */
internal fun KeyringBody.takenOut(own: Identifier, remover: Identifier): TakenOut? {
    val by = devices.find { it.identifier == remover } ?: return null
    val letIn = members(own).filterNot { it.isThisOne }.letInBy(setOf("$remover")).map { it.id }
    val suspects = if (by.isActive) setOf("$remover") + letIn else letIn.toSet()
    return TakenOut(by.name.unquoted(), by.isActive, suspects, addedByOf(by), activeBehind(by, own).map { "${it.identifier}" }.filter { it !in suspects }, "$remover")
}

/** The active ones of those that [device] owes its place to, the nearest first, up to [own]. */
private fun KeyringBody.activeBehind(device: KeyringDevice, own: Identifier): List<KeyringDevice> {
    // Nothing keeps a storage from showing devices that let each other in.
    val looked = mutableSetOf(device.identifier, own)
    return generateSequence(device) { from -> devices.find { it.identifier == from.addedBy }?.takeIf { looked.add(it.identifier) } }.drop(1).filter { it.isActive }.toList()
}

private fun KeyringBody.addedByOf(device: KeyringDevice): AddedBy? =
    if (device.addedBy == Identifier.RECOVERY) AddedBy.Words else devices.find { it.identifier == device.addedBy }?.let { AddedBy.Device(it.name.unquoted()) }

/** The devices of this body, [own] being this one, null when it was never one of them. */
internal fun KeyringBody.members(own: Identifier?): List<VaultMember> = devices.map {
    VaultMember("${it.identifier}", it.name, it.platform, it.isActive, isThisOne = it.identifier == own, addedBy = "${it.addedBy}".takeIf { _ -> it.addedBy != Identifier.RECOVERY })
}

/**
 * This name without the marks that the app puts around names: whoever chose it could otherwise end its own there, and go on with what passes for words of the app.
 */
internal fun String.unquoted() = replace(QUOTES, "'")

private val QUOTES = Regex("[\"\u00ab\u00bb\u201c-\u201f\u2039\u203a\u300c-\u300f\u301d-\u301f\uff02]")

/** [device], one of this body, as it is shown to the user. */
internal fun KeyringBody.shown(device: KeyringDevice) = VaultDevice("${device.identifier}", device.name.unquoted(), device.platform, addedByOf(device))
