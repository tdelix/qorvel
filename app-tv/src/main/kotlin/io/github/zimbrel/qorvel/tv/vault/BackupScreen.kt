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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_about
import io.github.zimbrel.qorvel.resources.vault_backup_auto_failed
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.resources.vault_backup_export
import io.github.zimbrel.qorvel.resources.vault_backup_exported
import io.github.zimbrel.qorvel.resources.vault_backup_failed
import io.github.zimbrel.qorvel.resources.vault_backup_folder_full
import io.github.zimbrel.qorvel.resources.vault_backup_former
import io.github.zimbrel.qorvel.resources.vault_backup_former_ask
import io.github.zimbrel.qorvel.resources.vault_backup_former_delete
import io.github.zimbrel.qorvel.resources.vault_backup_former_deleted
import io.github.zimbrel.qorvel.resources.vault_backup_former_keep
import io.github.zimbrel.qorvel.resources.vault_backup_import
import io.github.zimbrel.qorvel.resources.vault_backup_given_up
import io.github.zimbrel.qorvel.resources.vault_backup_imported
import io.github.zimbrel.qorvel.resources.vault_backup_last
import io.github.zimbrel.qorvel.resources.vault_backup_leave_ask
import io.github.zimbrel.qorvel.resources.vault_backup_left_out
import io.github.zimbrel.qorvel.resources.vault_backup_never
import io.github.zimbrel.qorvel.resources.vault_backup_no_vault
import io.github.zimbrel.qorvel.resources.vault_backup_title
import io.github.zimbrel.qorvel.resources.vault_backup_too_large
import io.github.zimbrel.qorvel.resources.vault_restore_leave_about
import io.github.zimbrel.qorvel.tv.remote.AsksBeforeLongBack
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

/** The backups of the vault. [opening] is there while one is read back, [asked] while the user is asked whether to delete them. */
@Stable
internal class BackupFlow(scope: CoroutineScope, private val backups: Backups) {
    val work = BackupWork(scope)
    val folder = ShownFolder(backups, work)
    var opening: BackupOpening? by mutableStateOf(null)
        private set

    /** The way out was asked for while there are words to lose. */
    var isLeaving by mutableStateOf(false)
        private set

    /** Those that the words of before still open, null when there is none. */
    var former: FormerBackups? by mutableStateOf(null)
        private set
    var asked: FormerBackups? by mutableStateOf(null)
        private set

    suspend fun lookForFormer() {
        former = try {
            backups.ofFormerWords()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // What the screen looks at beside says that it failed.
            null
        }
    }

    fun askToDelete() {
        asked = former
    }

    fun delete() {
        val files = asked ?: return
        asked = null
        work.start(ifGivenUp = Said(Res.string.vault_backup_failed)) { listOf(if (backups.delete(files)) Said(Res.string.vault_backup_former_deleted, isFault = false) else Said(Res.string.vault_backup_failed)) }
    }

    fun export() = work.start(ifGivenUp = Said(Res.string.vault_backup_given_up)) {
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
        if (asked != null) {
            asked = null
            return true
        }
        val at = opening ?: return false
        when {
            isLeaving -> stay()
            !at.back() && !askToLeave() -> close()
        }
        return true
    }

    /** The way out was asked for at once. False without words to lose: the screen is to be left. */
    fun askToLeave(): Boolean {
        if (opening?.words?.isStarted != true) return false
        // What is being read or written is to be known first.
        if (!work.isBusy) isLeaving = true
        return true
    }

    /** On with what was typed. */
    fun stay() {
        isLeaving = false
    }

    /** Whoever comes back to the app may be somebody else. */
    fun forget() {
        isLeaving = false
        opening?.forget()
    }

    fun close() {
        opening?.close()
        opening = null
        isLeaving = false
        asked = null
        work.said = emptyList()
    }
}

/**
 * The backups of the vault, for whoever decides in the household: a restricted profile is not to be led here. [VaultScreen] alone leads here, and it is
 * hidden from screenshots: the words of the recovery code are typed in it.
 *
 * @param mayChoose whether a folder is chosen: it is in another app, on the way back from which whoever gave a PIN would have to give it again.
 * @param onTop Back, or the arrow to the start, once there is no step to go back to.
 */
@Composable
internal fun BackupScreen(backups: Backups, onTop: () -> Unit, modifier: Modifier = Modifier, mayChoose: Boolean = true) {
    val scope = rememberCoroutineScope()
    val flow = remember(backups) { BackupFlow(scope, backups) }
    val automatic by backups.automatic.collectAsState()
    val pick = rememberFolderPicker(flow.folder::choose)
    // They may come after they were waited for: the folder is looked at again as they do, once whatever runs is over.
    LaunchedEffect(flow, automatic) {
        snapshotFlow { flow.work.isBusy }.first { !it }
        if (flow.folder.place == null) flow.folder.look()
    }
    // Whatever ended may have written one, or changed the folder.
    LaunchedEffect(flow, automatic, flow.work.ended) { flow.lookForFormer() }
    DisposableEffect(flow) { onDispose(flow::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { flow.forget() }
    AsksBeforeLongBack(flow::askToLeave)
    VaultFrame({ if (!flow.back()) onTop() }, modifier) {
        val opening = flow.opening
        val asked = flow.asked
        when {
            flow.isLeaving -> Leaving(Res.string.vault_backup_leave_ask, Res.string.vault_restore_leave_about, flow::stay, flow::close)
            opening != null -> BackupOpeningPane(opening, pick.takeIf { mayChoose })
            asked != null -> ToDelete(asked, onKeep = { flow.back() }, flow::delete)
            else -> Home(flow, automatic, pick.takeIf { mayChoose })
        }
    }
}

@Composable
private fun Home(flow: BackupFlow, automatic: AutomaticBackupState, onPick: (() -> Unit)?) = Lines(Modifier.padding(start = 235.dp, top = 60.dp).widthIn(max = 620.dp)) {
    val place = flow.folder.place
    Text(stringResource(Res.string.vault_backup_title), color = CadranColors.Text, style = cadranTitle(30.sp))
    // It is told below, with what to do about it: nothing that comes of it is.
    val isGone = place == BackupPlace.Gone
    WhatIsSaid(flow.work, if (isGone) flow.work.said.filter { it.text != Res.string.vault_backup_folder_full } else flow.work.said)
    Help(stringResource(Res.string.vault_backup_about))
    Text(
        automatic.writtenAt?.let { at -> LocalFormats.current.run { stringResource(Res.string.vault_backup_last, date(at), time(at)) } }
            ?: stringResource(Res.string.vault_backup_never),
        color = CadranColors.Text,
    )
    automatic.failure?.takeUnless { isGone && it == AutomaticBackupState.Failure.FOLDER }?.let { failure ->
        Fault(stringResource(Res.string.vault_backup_auto_failed))
        when (failure) {
            AutomaticBackupState.Failure.FOLDER -> Res.string.vault_backup_folder_full
            AutomaticBackupState.Failure.CLOCK -> Res.string.vault_backup_clock
            AutomaticBackupState.Failure.TOO_LARGE -> Res.string.vault_backup_too_large
            AutomaticBackupState.Failure.UNREADABLE -> Res.string.vault_backup_no_vault
            // There is nothing to do about it here, and it is tried again.
            AutomaticBackupState.Failure.OTHER -> null
        }?.let { Fault(stringResource(it)) }
    }
    FolderLine(place)
    Buttons {
        // The button that goes back to the folder of the app goes with it, and would take the remote away.
        Button(flow::export, Modifier.focusedFirst(place == BackupPlace.Own), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_export)) }
        Button(flow::import, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_import)) }
    }
    FolderButtons(flow.folder, onPick)
    flow.former?.let { former ->
        Text(stringResource(Res.string.vault_backup_former, former.files.size), Modifier.said(), color = CadranColors.Text)
        // They are all there is until another one is written.
        if (former.isReplaced) Button(flow::askToDelete, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_former_delete)) }
    }
}

@Composable
private fun ToDelete(former: FormerBackups, onKeep: () -> Unit, onDelete: () -> Unit) = Lines(Modifier.padding(start = 235.dp, top = 60.dp).widthIn(max = 620.dp)) {
    Text(stringResource(Res.string.vault_backup_title), color = CadranColors.Text, style = cadranTitle(30.sp))
    Text(stringResource(Res.string.vault_backup_former_ask, former.files.size), Modifier.said(), color = CadranColors.Text)
    Buttons {
        Button(onKeep, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_former_keep)) }
        Button(onDelete, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_former_delete)) }
    }
}
