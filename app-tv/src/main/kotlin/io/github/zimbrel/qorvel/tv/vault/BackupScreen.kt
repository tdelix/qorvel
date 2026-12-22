package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_about
import io.github.zimbrel.qorvel.resources.vault_backup_auto_failed
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.resources.vault_backup_export
import io.github.zimbrel.qorvel.resources.vault_backup_exported
import io.github.zimbrel.qorvel.resources.vault_backup_folder_full
import io.github.zimbrel.qorvel.resources.vault_backup_import
import io.github.zimbrel.qorvel.resources.vault_backup_imported
import io.github.zimbrel.qorvel.resources.vault_backup_last
import io.github.zimbrel.qorvel.resources.vault_backup_left_out
import io.github.zimbrel.qorvel.resources.vault_backup_never
import io.github.zimbrel.qorvel.resources.vault_backup_no_vault
import io.github.zimbrel.qorvel.resources.vault_backup_title
import io.github.zimbrel.qorvel.resources.vault_backup_too_large
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.stringResource

/** The backups of the vault. [opening] is there while one is read back. */
@Stable
internal class BackupFlow(scope: CoroutineScope, private val backups: Backups) {
    val work = BackupWork(scope)
    val folder = ShownFolder(backups, work)
    var opening: BackupOpening? by mutableStateOf(null)
        private set

    fun export() = work.start {
        when (val outcome = backups.export()) {
            is ExportedFile.Written -> listOfNotNull(
                Said(Res.string.vault_backup_exported, outcome.name, isFault = false),
                outcome.leftOut.takeIf { it.isNotEmpty() }?.let { Said(Res.string.vault_backup_left_out, it.joinToString()) },
            )
            ExportedFile.NoVault -> listOf(Said(Res.string.vault_backup_no_vault))
            ExportedFile.ClockRefused -> listOf(Said(Res.string.vault_backup_clock))
            ExportedFile.TooLarge -> listOf(Said(Res.string.vault_backup_too_large))
            ExportedFile.FolderRefused -> listOf(Said(Res.string.vault_backup_folder_full))
        }
    }

    fun import() {
        if (work.isBusy) return
        opening = BackupOpening(folder, work) { file, words ->
            backups.import(file, words).asRefusal() ?: Opening.Opened(listOf(Said(Res.string.vault_backup_imported, isFault = false))).also { opening = null }
        }
        // One of today may just have been written.
        folder.look()
    }

    /** One step back; false when there is none, and the screen is to be left. */
    fun back(): Boolean {
        val at = opening ?: return false
        if (!at.back()) close()
        return true
    }

    fun close() {
        opening?.words?.clear()
        opening = null
        work.said = emptyList()
    }
}

/**
 * The backups of the vault, for whoever decides in the household: a restricted profile is not to be led here. As [VaultScreen], nothing opens it, and it is
 * hidden from screenshots: the words of the recovery code are typed in it.
 *
 * @param onTop Back, or the arrow to the start, once there is no step to go back to.
 */
@Composable
internal fun BackupScreen(backups: Backups, onTop: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val flow = remember(backups) { BackupFlow(scope, backups) }
    val automatic by backups.automatic.collectAsState()
    val pick = rememberFolderPicker(flow.folder::choose)
    LaunchedEffect(flow) { flow.folder.look() }
    DisposableEffect(flow) { onDispose(flow::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { flow.opening?.forget() }
    VaultFrame({ if (!flow.back()) onTop() }, modifier) {
        flow.opening?.let { BackupOpeningPane(it, pick) } ?: Home(flow, automatic, pick)
    }
}

@Composable
private fun Home(flow: BackupFlow, automatic: AutomaticBackupState, onPick: () -> Unit) = Lines(Modifier.padding(start = 235.dp, top = 60.dp).widthIn(max = 620.dp)) {
    val place = flow.folder.place
    Text(stringResource(Res.string.vault_backup_title), color = CadranColors.Text, style = cadranTitle(30.sp))
    Help(stringResource(Res.string.vault_backup_about))
    Text(
        automatic.writtenAt?.let { at -> LocalFormats.current.run { stringResource(Res.string.vault_backup_last, date(at), time(at)) } }
            ?: stringResource(Res.string.vault_backup_never),
        color = CadranColors.Text,
    )
    automatic.failure?.let { failure ->
        Fault(stringResource(Res.string.vault_backup_auto_failed))
        Fault(
            stringResource(
                when (failure) {
                    AutomaticBackupState.Failure.FOLDER -> Res.string.vault_backup_folder_full
                    AutomaticBackupState.Failure.CLOCK -> Res.string.vault_backup_clock
                    AutomaticBackupState.Failure.TOO_LARGE -> Res.string.vault_backup_too_large
                },
            ),
        )
    }
    FolderLine(place)
    Buttons {
        // The button that goes back to the folder of the app goes with it, and would take the remote away.
        Button(flow::export, Modifier.focusedFirst(place == BackupPlace.Own), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_export)) }
        Button(flow::import, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_import)) }
    }
    FolderButtons(flow.folder, onPick)
    WhatIsSaid(flow.work)
}
