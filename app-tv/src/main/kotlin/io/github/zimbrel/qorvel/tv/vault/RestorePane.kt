package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_title
import io.github.zimbrel.qorvel.resources.vault_device_added_by
import io.github.zimbrel.qorvel.resources.vault_device_added_with_words
import io.github.zimbrel.qorvel.resources.vault_device_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back
import io.github.zimbrel.qorvel.resources.vault_device_put_back_about
import io.github.zimbrel.qorvel.resources.vault_device_put_back_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back_let_in
import io.github.zimbrel.qorvel.resources.vault_device_put_back_no
import io.github.zimbrel.qorvel.resources.vault_device_put_back_suspect
import io.github.zimbrel.qorvel.resources.vault_device_put_back_yes
import io.github.zimbrel.qorvel.resources.vault_device_returning
import io.github.zimbrel.qorvel.resources.vault_device_same_name
import io.github.zimbrel.qorvel.resources.vault_device_unanswered
import io.github.zimbrel.qorvel.resources.vault_restore_about
import io.github.zimbrel.qorvel.resources.vault_restore_devices
import io.github.zimbrel.qorvel.resources.vault_restore_folder_ask
import io.github.zimbrel.qorvel.resources.vault_restore_folder_no
import io.github.zimbrel.qorvel.resources.vault_restore_folder_yes
import io.github.zimbrel.qorvel.resources.vault_restore_go
import io.github.zimbrel.qorvel.resources.vault_restore_in_place
import io.github.zimbrel.qorvel.resources.vault_restore_kept
import io.github.zimbrel.qorvel.resources.vault_restore_leave_about
import io.github.zimbrel.qorvel.resources.vault_restore_leave_ask
import io.github.zimbrel.qorvel.resources.vault_restore_removed
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The step [flow] is at. The remote is on what goes on from there; Back and Left are the screen's. */
@Composable
internal fun RestorePane(flow: RestoreFlow, onPick: () -> Unit) {
    val found = flow.found
    when {
        flow.isLeaving -> Leaving(Res.string.vault_restore_leave_ask, Res.string.vault_restore_leave_about, flow::stay, flow::close)
        flow.isRestoring -> Busy()
        found != null -> VaultDevices(found.devices, flow.places, flow.work, flow::answer, Res.string.vault_restore_go, flow::restore) {
            if (flow.isInPlace) Text(stringResource(Res.string.vault_restore_in_place), color = CadranColors.Text, style = cadranText(15.sp))
            Help(stringResource(Res.string.vault_restore_about))
        }
        else -> BackupOpeningPane(flow.opening, onPick)
    }
}

/** Asks whether the backups go to [folder] from now on; what it answers is [said][WhatIsSaid] by [work]. */
@Composable
internal fun FolderToKeepPane(folder: FolderToKeep, work: BackupWork, onKeep: () -> Unit, onLeave: () -> Unit) =
    Lines(Modifier.padding(start = 235.dp, top = 60.dp).widthIn(max = 620.dp)) {
        Text(stringResource(Res.string.vault_backup_title), color = CadranColors.Text, style = cadranTitle(30.sp))
        WhatIsSaid(work)
        // Above: under the question, it would pass for the folder that is asked about.
        FolderLine(folder.now)
        Text(stringResource(Res.string.vault_restore_folder_ask, folder.name), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
        Buttons {
            Button(onKeep, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_restore_folder_yes)) }
            Button(onLeave, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_restore_folder_no)) }
        }
    }

/**
 * The [devices] that a vault is said to have, with their [places] in it: the user knows which ones are still there. [about] tells what is at stake. One that was taken
 * out already is given its place back once that is confirmed, in the place of the others.
 */
@Composable
internal fun VaultDevices(
    devices: List<VaultDevice>,
    places: DevicePlaces,
    work: BackupWork,
    onAnswer: (VaultDevice, isKept: Boolean) -> Unit,
    go: StringResource,
    onGo: () -> Unit,
    about: @Composable ColumnScope.() -> Unit,
) {
    val toConfirm = places.toConfirm
    // The remote starts again on the careful answer for each: one question may follow another.
    if (toConfirm != null) key(toConfirm.id) { PutBack(toConfirm, places.whyConfirm(toConfirm), devices.any { it.id != toConfirm.id && it.name.isLike(toConfirm.name) }) { onAnswer(toConfirm, it) } } else DeviceList(devices, places, work, onAnswer, go, onGo, about)
}

private fun DevicePlaces.whyConfirm(device: VaultDevice) = when (device.id) {
    in returning -> Res.string.vault_device_put_back_about
    in suspects -> Res.string.vault_device_put_back_suspect
    in letInBy - cameBy -> Res.string.vault_device_put_back_let_in
    else -> Res.string.vault_device_put_back_guest
}

/** Whether they would be taken for one another at a glance. */
private fun String.isLike(other: String) = trim().equals(other.trim(), ignoreCase = true)

/** [isNamedTwice]: another device that is shown has the same name. */
@Composable
private fun PutBack(device: VaultDevice, why: StringResource, isNamedTwice: Boolean, onAnswer: (isKept: Boolean) -> Unit) = Lines(Modifier.padding(start = 235.dp, top = 150.dp).widthIn(max = 520.dp)) {
    Text(stringResource(Res.string.vault_device_put_back, device.name), Modifier.said(), color = CadranColors.Text, style = cadranTitle(30.sp))
    Text(listOfNotNull(device.platform, device.addedBy?.text()).joinToString(" · "), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    if (isNamedTwice) Text(stringResource(Res.string.vault_device_same_name), Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    Text(stringResource(why), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(15.sp))
    Buttons {
        Button({ onAnswer(false) }, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_device_put_back_no)) }
        Button({ onAnswer(true) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_device_put_back_yes)) }
    }
}

@Composable
private fun DeviceList(
    devices: List<VaultDevice>,
    places: DevicePlaces,
    work: BackupWork,
    onAnswer: (VaultDevice, isKept: Boolean) -> Unit,
    go: StringResource,
    onGo: () -> Unit,
    about: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.padding(start = 235.dp, top = if (LocalDensity.current.fontScale > 1f) 22.dp else 60.dp).widthIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val first = remember(devices) { devices.firstOrNull { it.id == places.last } ?: devices.firstOrNull() }
    val guests = places.guests
    // Apart from what scrolls: the remote goes to the first answer, which may be further down than the screen is high.
    Text(stringResource(Res.string.vault_restore_devices), color = CadranColors.Text, style = cadranTitle(30.sp))
    Lines(Modifier) {
        WhatIsSaid(work)
        about()
        devices.forEach { device ->
            val focused = if (device == first) Modifier.focusedFirst() else Modifier
            if (places.isEachAnswered) DeviceChoices(device, places, onAnswer, focused)
            else Button({ onAnswer(device, device.id in places.without) }, focused.widthIn(min = 420.dp), colors = cadranButtonColors()) {
                Column {
                    Text("${device.name} · ${device.platform}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = cadranText(15.sp))
                    device.addedBy?.let { Text(it.text(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = cadranText(12.sp)) }
                    Text(stringResource(if (device.id in places.without) Res.string.vault_restore_removed else Res.string.vault_restore_kept), style = cadranText(12.sp))
                    if (device.id in places.returning) Text(stringResource(Res.string.vault_device_returning), style = cadranText(12.sp))
                    if (device.id in guests) Text(stringResource(Res.string.vault_device_guest), style = cadranText(12.sp))
                }
            }
        }
        Button(onGo, if (devices.isEmpty()) Modifier.focusedFirst() else Modifier, colors = cadranButtonColors()) {
            Text(stringResource(go))
        }
    }
}

@Composable
private fun AddedBy.text() = when (this) {
    AddedBy.Words -> stringResource(Res.string.vault_device_added_with_words)
    is AddedBy.Device -> stringResource(Res.string.vault_device_added_by, name)
}

/** The two answers for [device], none of them given at first: [focused] goes to the first one, by which nobody is kept by mistake. */
@Composable
private fun DeviceChoices(device: VaultDevice, places: DevicePlaces, onAnswer: (VaultDevice, isKept: Boolean) -> Unit, focused: Modifier) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val name = "${device.name} · ${device.platform}"
    val isAnswered = device.id !in places.unanswered
    Column {
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = CadranColors.Text, style = cadranText(15.sp))
        device.addedBy?.let { Text(it.text(), maxLines = 1, overflow = TextOverflow.Ellipsis, color = CadranColors.TextSecondary, style = cadranText(12.sp)) }
        if (device.id in places.returning) Text(stringResource(Res.string.vault_device_returning), color = CadranColors.TextSecondary, style = cadranText(12.sp))
        if (device.id in places.guests) Text(stringResource(Res.string.vault_device_guest), color = CadranColors.TextSecondary, style = cadranText(12.sp))
        if (!isAnswered) Text(stringResource(Res.string.vault_device_unanswered), color = CadranColors.TextSecondary, style = cadranText(12.sp))
    }
    Buttons {
        for (isKept in listOf(false, true)) {
            val isChosen = isAnswered && isKept == device.id !in places.without
            val answer = stringResource(if (isKept) Res.string.vault_restore_kept else Res.string.vault_restore_removed)
            // The remote goes from one line to the next: whose answer it is on is heard too.
            val said = Modifier.semantics { selected = isChosen; contentDescription = "$name, $answer" }
            Button({ onAnswer(device, isKept) }, (if (isKept) Modifier else focused).then(said), colors = cadranButtonColors()) {
                Text(if (isChosen) "$CHOSEN $answer" else answer, fontWeight = if (isChosen) FontWeight.Bold else null)
            }
        }
    }
}

private const val CHOSEN = "✓"
