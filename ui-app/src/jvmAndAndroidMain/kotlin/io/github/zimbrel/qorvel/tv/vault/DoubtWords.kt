package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_device_cut
import io.github.zimbrel.qorvel.resources.vault_device_guest
import io.github.zimbrel.qorvel.resources.vault_device_maybe_cut
import io.github.zimbrel.qorvel.resources.vault_device_put_back_about
import io.github.zimbrel.qorvel.resources.vault_device_put_back_by_remover
import io.github.zimbrel.qorvel.resources.vault_device_put_back_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back_let_in
import io.github.zimbrel.qorvel.resources.vault_device_put_back_remover
import io.github.zimbrel.qorvel.resources.vault_devices_cut
import io.github.zimbrel.qorvel.resources.vault_devices_maybe_cut_after
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_by
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_let_in
import org.jetbrains.compose.resources.StringResource

/** All that is doubted of [device], for whoever is about to keep it: the answer holds for what was told alone. What is to be done of it once it is kept comes last. */
fun DevicePlaces.whyAsked(device: VaultDevice): List<StringResource> = doubtsOf(device).map {
    when (it) {
        Doubt.RETURNING -> Res.string.vault_device_put_back_about
        Doubt.REMOVER -> Res.string.vault_device_put_back_remover
        Doubt.SUSPECT -> Res.string.vault_device_put_back_by_remover
        // The user is not told of a choice that was only proposed.
        Doubt.GUEST -> if (device.id in guests) Res.string.vault_device_put_back_guest else Res.string.vault_device_guest
        Doubt.LET_IN_BY -> Res.string.vault_device_put_back_let_in
    }
} + listOfNotNull(accessOf(device))

/** What is to be said of the access of [device] to the storage, should it keep its place; null as long as nothing is known against it. */
fun DevicePlaces.accessOf(device: VaultDevice): StringResource? = when {
    isToAddAgain(device) -> Res.string.vault_device_cut
    mayBeToAddAgain(device) -> Res.string.vault_device_maybe_cut
    else -> null
}

/** Those of [devices] that keep their place and exchange nothing until they are added again, then those of which that is not sure, for whoever has just agreed; nothing when there is none. */
fun DevicePlaces.toAddAgain(devices: List<VaultDevice>): List<Said> =
    listOf(Res.string.vault_devices_cut to devices.filter(::isToAddAgain), Res.string.vault_devices_maybe_cut_after to devices.filter(::mayBeToAddAgain))
        .filter { (_, those) -> those.isNotEmpty() }.map { (text, those) -> Said(text, those.joinToString { it.name }) }

/** How the [takenOut] of this device is told: that some lose their place for it is said as long as all of them do. */
fun DevicePlaces.words(takenOut: TakenOut): StringResource {
    val others = takenOut.suspects - setOfNotNull(takenOut.byId)
    return when {
        takenOut.isByThere && without.containsAll(takenOut.suspects) -> Res.string.vault_storage_taken_out
        others.isNotEmpty() && without.containsAll(others) -> Res.string.vault_storage_taken_out_let_in
        else -> Res.string.vault_storage_taken_out_by
    }
}
