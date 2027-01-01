package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_about
import io.github.zimbrel.qorvel.resources.vault_backup_auto_failed
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.resources.vault_backup_choose
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.resources.vault_backup_export
import io.github.zimbrel.qorvel.resources.vault_backup_exported
import io.github.zimbrel.qorvel.resources.vault_backup_failed
import io.github.zimbrel.qorvel.resources.vault_backup_folder
import io.github.zimbrel.qorvel.resources.vault_backup_folder_full
import io.github.zimbrel.qorvel.resources.vault_backup_folder_gone
import io.github.zimbrel.qorvel.resources.vault_backup_folder_own
import io.github.zimbrel.qorvel.resources.vault_backup_former
import io.github.zimbrel.qorvel.resources.vault_backup_former_ask
import io.github.zimbrel.qorvel.resources.vault_backup_former_delete
import io.github.zimbrel.qorvel.resources.vault_backup_former_deleted
import io.github.zimbrel.qorvel.resources.vault_backup_former_keep
import io.github.zimbrel.qorvel.resources.vault_backup_given_up
import io.github.zimbrel.qorvel.resources.vault_backup_import
import io.github.zimbrel.qorvel.resources.vault_backup_last
import io.github.zimbrel.qorvel.resources.vault_backup_left_out
import io.github.zimbrel.qorvel.resources.vault_backup_never
import io.github.zimbrel.qorvel.resources.vault_backup_no_vault
import io.github.zimbrel.qorvel.resources.vault_backup_own
import io.github.zimbrel.qorvel.resources.vault_backup_too_large
import io.github.zimbrel.qorvel.resources.vault_folder_none
import io.github.zimbrel.qorvel.resources.vault_folder_refused
import io.github.zimbrel.qorvel.tv.vault.BackupWork
import io.github.zimbrel.qorvel.tv.vault.Said
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.stringResource

/** The backups of the vault, as the user has them written. [asked] is there while the user is asked whether to delete them. */
@Stable
internal class BackupFlow(scope: CoroutineScope, val backups: VaultBackups) {
    val work = BackupWork(scope)

    /** Null until it is known. */
    var place: BackupPlace? by mutableStateOf(null)
        private set

    /** Known before [place] is, which may be long: the way back to that of the app is there meanwhile. */
    var isElsewhere by mutableStateOf(false)
        private set

    /** Those that the words of before still open, null when there is none. */
    var former: FormerBackups? by mutableStateOf(null)
        private set
    var asked: FormerBackups? by mutableStateOf(null)
        private set

    /** Whether what is there could not all be looked at: the database may be locked. */
    var isUnread by mutableStateOf(false)
        private set

    suspend fun look() {
        isUnread = try {
            isElsewhere = !backups.folders.isOwn()
            place = backups.folders.place()
            former = backups.ofFormerWords()
            false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            true
        }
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

    /** [folder] is what the picker gave: null when nothing was chosen, or when there is no picker. */
    fun choose(folder: String?) {
        // Nothing is to be done, so that what runs goes on.
        if (folder == null) return work.start { listOf(Said(Res.string.vault_folder_none)) }
        work.start(isToCome = true, PATIENCE) { if (backups.folders.choose(folder)) emptyList() else listOf(Said(Res.string.vault_folder_refused)) }
    }

    fun useOwn() = work.start(isToCome = true, PATIENCE) {
        backups.folders.useOwn()
        emptyList()
    }

    fun askToDelete() {
        asked = former
    }

    fun keep() {
        asked = null
    }

    fun delete() {
        val files = asked ?: return
        asked = null
        work.start(ifGivenUp = Said(Res.string.vault_backup_failed)) { listOf(if (backups.delete(files)) Said(Res.string.vault_backup_former_deleted, isFault = false) else Said(Res.string.vault_backup_failed)) }
    }
}

/**
 * What is kept of the vault in a folder, and where.
 *
 * @param isChild whether the one in use is a child, whose PIN was given.
 * @param importing the way into the vault for what one of them has, null until it can be asked for.
 */
@Composable
internal fun BackupSection(flow: BackupFlow, isChild: Boolean, importing: RestoreFlow? = null) {
    val asked = flow.asked
    if (asked != null) return ToDelete(asked, flow::keep, flow::delete)
    val automatic by flow.backups.automatic.collectAsState()
    val pick = flow.backups.folders.rememberPicker(flow::choose)
    Help(stringResource(Res.string.vault_backup_about))
    if (flow.work.isBusy) Going(Res.string.vault_backup_busy)
    val place = flow.place
    // It is told below, with what to do about it: nothing that comes of it is.
    val isGone = place == BackupPlace.Gone
    WhatIsSaid(if (isGone) flow.work.said.filter { it.text != Res.string.vault_backup_folder_full } else flow.work.said)
    importing?.let { WhatIsSaid(it.said) }
    Told(automatic.writtenAt?.let { at -> LocalUiFormats.current.run { stringResource(Res.string.vault_backup_last, date(at), time(at)) } } ?: stringResource(Res.string.vault_backup_never))
    automatic.failure?.takeUnless { isGone && it == AutomaticBackupState.Failure.FOLDER }?.let {
        Fault(stringResource(Res.string.vault_backup_auto_failed))
        it.why?.let { why -> Fault(stringResource(why)) }
    }
    // Said once, by whichever failed.
    if (flow.isUnread && flow.work.said.none { it.text == Res.string.vault_backup_failed }) Fault(stringResource(Res.string.vault_backup_failed))
    FolderLine(place)
    Choices {
        GuideButton(stringResource(Res.string.vault_backup_export), isMain = true) {
            importing?.tellNoMore()
            flow.export()
        }
        if (importing != null) GuideButton(stringResource(Res.string.vault_backup_import), isMain = false) { importing.show(isInPlace = false) }
        if (flow.backups.folders.mayChoose(isChild)) GuideButton(stringResource(Res.string.vault_backup_choose), isMain = false, pick)
        if (flow.isElsewhere) GuideButton(stringResource(Res.string.vault_backup_own), isMain = false, flow::useOwn)
    }
    flow.former?.let { former ->
        Told(stringResource(Res.string.vault_backup_former, former.files.size))
        // They are all there is until another one is written.
        if (former.isReplaced) GuideButton(stringResource(Res.string.vault_backup_former_delete), isMain = false, flow::askToDelete)
    }
}

@Composable
internal fun FolderLine(place: BackupPlace?) = when (place) {
    null -> Unit
    BackupPlace.Own -> Help(stringResource(Res.string.vault_backup_folder_own))
    is BackupPlace.Chosen -> Help(stringResource(Res.string.vault_backup_folder, place.name))
    BackupPlace.Gone -> Fault(stringResource(Res.string.vault_backup_folder_gone))
}

private val AutomaticBackupState.Failure.why
    get() = when (this) {
        AutomaticBackupState.Failure.FOLDER -> Res.string.vault_backup_folder_full
        AutomaticBackupState.Failure.CLOCK -> Res.string.vault_backup_clock
        AutomaticBackupState.Failure.TOO_LARGE -> Res.string.vault_backup_too_large
        AutomaticBackupState.Failure.UNREADABLE -> Res.string.vault_backup_no_vault
        // There is nothing to do about it here, and it is tried again.
        AutomaticBackupState.Failure.OTHER -> null
    }

/** To keep them is what stands out. */
@Composable
private fun ToDelete(former: FormerBackups, onKeep: () -> Unit, onDelete: () -> Unit) {
    Told(stringResource(Res.string.vault_backup_former_ask, former.files.size))
    Choices {
        GuideButton(stringResource(Res.string.vault_backup_former_keep), isMain = true, onKeep)
        GuideButton(stringResource(Res.string.vault_backup_former_delete), isMain = false, onDelete)
    }
}
