package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_title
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
        found != null -> VaultDevices(found.devices, flow.without, flow.work, flow::toggle, Res.string.vault_restore_go, flow::restore) {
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

/** The [devices] that a vault is said to have, those named in [without] losing their place: the user knows which ones are still there. [about] tells what is at stake. */
@Composable
internal fun VaultDevices(
    devices: List<VaultDevice>,
    without: Set<String>,
    work: BackupWork,
    onToggle: (VaultDevice) -> Unit,
    go: StringResource,
    onGo: () -> Unit,
    about: @Composable ColumnScope.() -> Unit,
) = Lines(Modifier.padding(start = 235.dp, top = 60.dp).widthIn(max = 620.dp)) {
    Text(stringResource(Res.string.vault_restore_devices), color = CadranColors.Text, style = cadranTitle(30.sp))
    WhatIsSaid(work)
    about()
    devices.forEachIndexed { index, device ->
        val isLeaving = device.id in without
        Button({ onToggle(device) }, (if (index == 0) Modifier.focusedFirst() else Modifier).widthIn(min = 420.dp), colors = cadranButtonColors()) {
            Column {
                Text("${device.name} · ${device.platform}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = cadranText(15.sp))
                Text(stringResource(if (isLeaving) Res.string.vault_restore_removed else Res.string.vault_restore_kept), style = cadranText(12.sp))
            }
        }
    }
    Button(onGo, if (devices.isEmpty()) Modifier.focusedFirst() else Modifier, colors = cadranButtonColors()) {
        Text(stringResource(go))
    }
}
