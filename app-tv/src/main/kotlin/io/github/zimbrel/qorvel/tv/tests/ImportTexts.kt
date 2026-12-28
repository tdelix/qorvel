package io.github.zimbrel.qorvel.tv.tests

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.remote.MappingFileError
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_remote_import_duplicate
import io.github.zimbrel.qorvel.resources.settings_remote_import_format
import io.github.zimbrel.qorvel.resources.settings_remote_import_missing
import io.github.zimbrel.qorvel.resources.settings_remote_import_name
import io.github.zimbrel.qorvel.resources.settings_remote_import_not
import io.github.zimbrel.qorvel.resources.settings_remote_import_protected
import io.github.zimbrel.qorvel.resources.settings_remote_import_unreadable
import io.github.zimbrel.qorvel.tv.settings.MessageDialog
import io.github.zimbrel.qorvel.tv.settings.keyName
import io.github.zimbrel.qorvel.tv.settings.named
import io.github.zimbrel.qorvel.tv.settings.title
import org.jetbrains.compose.resources.stringResource

/** Says why nothing was imported from the file at [path], which stays as it is. */
@Composable
internal fun NotImportedDialog(read: RemoteFileRead, path: String, onClose: () -> Unit) = MessageDialog(stringResource(Res.string.settings_remote_import_not), read.reason(path), onClose)

@Composable
internal fun RemoteFileRead.reason(path: String): String = when (this) {
    is RemoteFileRead.Found -> ""
    RemoteFileRead.Missing -> stringResource(Res.string.settings_remote_import_missing, path)
    is RemoteFileRead.Refused -> when (val error = error) {
        // What the reader of JSON says of it is for nobody here, and may quote the file.
        null, is MappingFileError.Malformed -> stringResource(Res.string.settings_remote_import_unreadable)
        is MappingFileError.UnsupportedFormat -> stringResource(Res.string.settings_remote_import_format, error.format)
        is MappingFileError.UnknownName -> stringResource(Res.string.settings_remote_import_name, error.value.filterNot(Char::isISOControl).take(MAX_NAME))
        is MappingFileError.Duplicate ->
            stringResource(Res.string.settings_remote_import_duplicate, keyName(error.keyCode), stringResource(contextOf(error.contextId).title), stringResource(error.gesture.title))
        is MappingFileError.Protected -> stringResource(Res.string.settings_remote_import_protected, error.binding.named())
    }
}

private fun contextOf(id: String?): RemoteContext? = RemoteContext.entries.firstOrNull { it.id == id }

private const val MAX_NAME = 40
