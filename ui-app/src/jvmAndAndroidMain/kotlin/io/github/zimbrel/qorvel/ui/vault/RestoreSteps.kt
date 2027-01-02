package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.resources.vault_backup_choose
import io.github.zimbrel.qorvel.resources.vault_backup_import
import io.github.zimbrel.qorvel.resources.vault_backup_leave_ask
import io.github.zimbrel.qorvel.resources.vault_backup_own
import io.github.zimbrel.qorvel.resources.vault_backup_title
import io.github.zimbrel.qorvel.resources.vault_files_empty
import io.github.zimbrel.qorvel.resources.vault_files_title
import io.github.zimbrel.qorvel.resources.vault_files_unread
import io.github.zimbrel.qorvel.resources.vault_restore_about
import io.github.zimbrel.qorvel.resources.vault_restore_folder_ask
import io.github.zimbrel.qorvel.resources.vault_restore_folder_no
import io.github.zimbrel.qorvel.resources.vault_restore_folder_yes
import io.github.zimbrel.qorvel.resources.vault_restore_go
import io.github.zimbrel.qorvel.resources.vault_restore_in_place
import io.github.zimbrel.qorvel.resources.vault_restore_leave_about
import io.github.zimbrel.qorvel.resources.vault_restore_leave_ask
import io.github.zimbrel.qorvel.resources.vault_title
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.settings.ROUND
import io.github.zimbrel.qorvel.ui.settings.SettingsPage
import org.jetbrains.compose.resources.stringResource

/** The taking back of a vault, or the import of a backup into the one that is here, over the page of the vault for as long as [flow] is shown. */
@Composable
internal fun RestorePage(flow: RestoreFlow, isChild: Boolean) {
    // Each step starts at its top.
    key(listOf(flow.file, flow.found, flow.places.toConfirm?.id, flow.isLeaving, flow.words.isComplete)) {
        SettingsPage(stringResource(if (flow.isImport) Res.string.vault_backup_import else Res.string.vault_title), onClose = flow::back) {
            Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(12.dp)) { RestoreSteps(flow, isChild) }
        }
    }
}

@Composable
private fun RestoreSteps(flow: RestoreFlow, isChild: Boolean) {
    val found = flow.found
    when {
        flow.isLeaving -> Leaving(if (flow.isImport) Res.string.vault_backup_leave_ask else Res.string.vault_restore_leave_ask, Res.string.vault_restore_leave_about, flow::stay, flow::close)
        flow.isRestoring || flow.isImporting || found != null && flow.work.isBusy -> Busy()
        found != null -> VaultDevices(found.devices, flow.places, flow.work, flow::answer, Res.string.vault_restore_go, flow::restore) {
            if (flow.isInPlace) Told(stringResource(Res.string.vault_restore_in_place))
            Help(stringResource(Res.string.vault_restore_about))
        }
        flow.file == null -> Files(flow, isChild)
        !flow.words.isComplete -> WordsTyping(flow.words, flow.work, flow::choose, flow::paste)
        flow.work.isBusy -> Busy()
        else -> WordsReview(flow.words, flow.work, flow::attempt, flow::paste)
    }
}

@Composable
private fun Files(flow: RestoreFlow, isChild: Boolean) {
    val folders = flow.restores.folders
    val pick = folders.rememberPicker(flow::chooseFolder)
    BasicText(stringResource(Res.string.vault_files_title), Modifier.semantics { heading() }, style = text(18, CadranColors.Text, FontWeight.Bold))
    if (flow.work.isBusy) Going(Res.string.vault_backup_busy)
    WhatIsSaid(flow.work)
    val place = flow.place
    val files = flow.files
    FolderLine(place)
    if (files.isNullOrEmpty() && place != null && place != BackupPlace.Gone) Help(stringResource(if (files == null) Res.string.vault_files_unread else Res.string.vault_files_empty))
    // Above the files, which may be many.
    Choices {
        if (folders.mayChoose(isChild)) GuideButton(stringResource(Res.string.vault_backup_choose), isMain = files.isNullOrEmpty(), pick)
        if (flow.isElsewhere) GuideButton(stringResource(Res.string.vault_backup_own), isMain = false, flow::useOwnFolder)
    }
    files.orEmpty().forEach { FileLine(it) { flow.choose(it) } }
}

@Composable
private fun FileLine(file: BackupFile, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ROUND).border(1.dp, CadranColors.HairlineStrong, ROUND).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    Arrangement.Center,
) {
    BasicText(LocalUiFormats.current.run { "${date(file.writtenAt)}, ${time(file.writtenAt)}" }, style = text(15, CadranColors.Text, FontWeight.Bold))
    BasicText(file.name, style = text(13, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Asks whether the backups go to [folder] from now on. */
@Composable
internal fun FolderToKeepPage(folder: FolderToKeep, flow: RestoreFlow) = SettingsPage(stringResource(Res.string.vault_backup_title), onClose = flow::back) {
    Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(12.dp)) {
        WhatIsSaid(flow.work)
        // Above: under the question, it would pass for the folder that is asked about.
        FolderLine(folder.now)
        Told(stringResource(Res.string.vault_restore_folder_ask, folder.name))
        Choices {
            GuideButton(stringResource(Res.string.vault_restore_folder_no), isMain = true, flow::leaveFolder)
            GuideButton(stringResource(Res.string.vault_restore_folder_yes), isMain = false) { flow.keepFolder() }
        }
    }
}
