package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_device_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back_about
import io.github.zimbrel.qorvel.resources.vault_device_put_back_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back_let_in
import io.github.zimbrel.qorvel.resources.vault_device_put_back_suspect
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_by
import io.github.zimbrel.qorvel.resources.vault_storage_taken_out_let_in
import org.jetbrains.compose.resources.StringResource

/** All that is doubted of [device], for whoever is about to keep it: the answer holds for what was told alone. */
fun DevicePlaces.whyAsked(device: VaultDevice): List<StringResource> = doubtsOf(device).map {
    when (it) {
        Doubt.RETURNING -> Res.string.vault_device_put_back_about
        Doubt.SUSPECT -> Res.string.vault_device_put_back_suspect
        // The user is not told of a choice that was only proposed.
        Doubt.GUEST -> if (device.id in guests) Res.string.vault_device_put_back_guest else Res.string.vault_device_guest
        Doubt.LET_IN_BY -> Res.string.vault_device_put_back_let_in
    }
}

/** How the [takenOut] of this device is told: that some lose their place for it is said as long as all of them do. */
fun DevicePlaces.words(takenOut: TakenOut): StringResource {
    val others = takenOut.suspects - setOfNotNull(takenOut.byId)
    return when {
        takenOut.isByThere && without.containsAll(takenOut.suspects) -> Res.string.vault_storage_taken_out
        others.isNotEmpty() && without.containsAll(others) -> Res.string.vault_storage_taken_out_let_in
        else -> Res.string.vault_storage_taken_out_by
    }
}
