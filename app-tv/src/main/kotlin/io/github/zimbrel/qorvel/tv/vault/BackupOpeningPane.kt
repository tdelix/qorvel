package io.github.zimbrel.qorvel.tv.vault

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.resources.vault_backup_choose
import io.github.zimbrel.qorvel.resources.vault_backup_folder
import io.github.zimbrel.qorvel.resources.vault_backup_folder_gone
import io.github.zimbrel.qorvel.resources.vault_backup_folder_own
import io.github.zimbrel.qorvel.resources.vault_backup_own
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_check_erase
import io.github.zimbrel.qorvel.resources.vault_files_empty
import io.github.zimbrel.qorvel.resources.vault_files_title
import io.github.zimbrel.qorvel.resources.vault_files_unread
import io.github.zimbrel.qorvel.resources.vault_words_help
import io.github.zimbrel.qorvel.resources.vault_words_try
import io.github.zimbrel.qorvel.resources.vault_words_wrong
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/** Opens the picker of Android; [onChosen] gets null when nothing was chosen, or when the device has none, which many TVs do not. Not called once it is too late for [choice]. */
@Composable
internal fun rememberFolderPicker(choice: FolderChoice = remember { FolderChoice() }, onChosen: (Uri?) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (choice.ends()) onChosen(it) }
    return {
        choice.begins()
        try {
            launcher.launch(null)
        } catch (_: ActivityNotFoundException) {
            choice.ends()
            onChosen(null)
        }
    }
}

/** The step [opening] is at. The remote is on what goes on from there; Back and Left are the screen's. */
@Composable
internal fun BackupOpeningPane(opening: BackupOpening, onPick: (() -> Unit)?) {
    val words = opening.words
    when {
        opening.file == null -> Files(opening, onPick)
        !words.isComplete -> WordsTyping(words, opening::choose)
        opening.work.isBusy -> Busy()
        else -> WordsReview(words, opening.isCorrected, opening::attempt)
    }
}

@Composable
private fun Files(opening: BackupOpening, onPick: (() -> Unit)?) = Lines(Modifier.padding(start = 235.dp, top = 60.dp).widthIn(max = 620.dp)) {
    val folder = opening.folder
    val files = folder.files
    // The remote is somewhere even where there is nothing to press: Back is heard from there.
    val isBare = files.isNullOrEmpty() && onPick == null && !folder.isElsewhere
    Text(stringResource(Res.string.vault_files_title), if (isBare) Modifier.focusedFirst().focusable() else Modifier, color = CadranColors.Text, style = cadranTitle(30.sp))
    WhatIsSaid(opening.work)
    FolderLine(folder.place)
    // Above the files, which may be many: what is said of the folder stays in sight.
    FolderButtons(folder, onPick, if (files.isNullOrEmpty()) Modifier.focusedFirst(folder.place) else Modifier)
    files.orEmpty().forEachIndexed { index, file ->
        Button({ opening.choose(file) }, (if (index == 0) Modifier.focusedFirst(files) else Modifier).widthIn(min = 420.dp), colors = cadranButtonColors()) {
            Column {
                Text(writtenAt(file), style = cadranText(15.sp))
                Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = cadranText(12.sp))
            }
        }
    }
    if (files.isNullOrEmpty() && folder.place != null) Help(stringResource(if (files == null) Res.string.vault_files_unread else Res.string.vault_files_empty))
}

@Composable
private fun writtenAt(file: BackupFile): String = LocalFormats.current.run { "${date(file.writtenAt)}, ${time(file.writtenAt)}" }

@Composable
internal fun FolderLine(place: BackupPlace?) = when (place) {
    null -> Unit
    BackupPlace.Own -> Help(stringResource(Res.string.vault_backup_folder_own))
    is BackupPlace.Chosen -> Help(stringResource(Res.string.vault_backup_folder, place.name))
    BackupPlace.Gone -> Fault(stringResource(Res.string.vault_backup_folder_gone))
}

@Composable
internal fun FolderButtons(folder: ShownFolder, onPick: (() -> Unit)?, modifier: Modifier = Modifier) = Buttons {
    if (onPick != null) Button(onPick, modifier, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_choose)) }
    if (folder.isElsewhere) Button(folder::useOwn, if (onPick == null) modifier else Modifier, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_backup_own)) }
}

@Composable
internal fun WhatIsSaid(work: BackupWork, all: List<Said> = work.said) {
    if (work.isBusy) Text(stringResource(Res.string.vault_backup_busy), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(15.sp))
    for (said in all) {
        val text = stringResource(said.text, said.with)
        if (said.isFault) Fault(text) else Text(text, Modifier.said(), color = CadranColors.Text, style = cadranText(15.sp))
    }
}

@Composable
internal fun Fault(text: String) = Text(text, Modifier.said(), color = MaterialTheme.colorScheme.error, style = cadranText(15.sp))

@Composable
internal fun Busy() = Lines(Modifier.padding(start = 235.dp, top = 150.dp).widthIn(max = 480.dp)) {
    Text(stringResource(Res.string.vault_backup_busy), Modifier.said().focusedFirst().focusable(), color = CadranColors.Text, style = cadranTitle(30.sp))
}

/** The 24 words, one after the other. */
@Composable
internal fun WordsTyping(words: TypedWords, onChoose: (String) -> Unit) {
    BesideDial(words.place, isLit = words::isGiven) { WordToType(words, onChoose) }
}

/** The one of [words] that comes next, in the lines of whatever asks for it. */
@Composable
internal fun WordToType(words: TypedWords, onChoose: (String) -> Unit) {
    Text(stringResource(Res.string.vault_check_ask, words.place), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(18.sp))
    WordKeys(words.letters, turn = words.place, words::type, onChoose)
    Button(words::erase, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_check_erase)) }
    Help(stringResource(Res.string.vault_words_help), size = 13)
}

/** The 24 words as they were typed, for the one that is not as on the paper to be found. */
@Composable
internal fun WordsReview(words: TypedWords, isCorrected: Boolean, onAttempt: () -> Unit) = Lines(Modifier.padding(start = 64.dp, top = 60.dp, end = 24.dp)) {
    WordsToCorrect(words, isCorrected, stringResource(Res.string.vault_words_wrong), onAttempt)
}

/** The same in the lines of whatever shows them; [fault] is what is wrong with them, null when that is not known. */
@Composable
internal fun WordsToCorrect(words: TypedWords, isCorrected: Boolean, fault: String?, onAttempt: () -> Unit) {
    fault?.let { Fault(it) }
    val given = words.given
    given.indices.chunked(WORDS_IN_A_ROW).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { index ->
                Button({ words.correct(index + 1) }, (if (index == 0 && !isCorrected) Modifier.focusedFirst() else Modifier).weight(1f).secret(), colors = cadranButtonColors()) {
                    Text("${index + 1}. ${given[index]}", Modifier.secret(), maxLines = 1, style = cadranText(15.sp))
                }
            }
        }
    }
    Button(onAttempt, if (isCorrected) Modifier.focusedFirst() else Modifier, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_words_try)) }
}

private const val WORDS_IN_A_ROW = 4
