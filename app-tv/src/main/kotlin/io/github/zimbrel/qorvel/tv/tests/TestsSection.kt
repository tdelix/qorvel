/**
 * The tools that only serve the trial period: what they write or read is a file in the app's folder, for moving a setup from one device
 * to another or attaching it to a report. They are kept together so that the whole package goes in one go once the trial is over.
 */
package io.github.zimbrel.qorvel.tv.tests

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_channels_export
import io.github.zimbrel.qorvel.resources.settings_channels_export_about
import io.github.zimbrel.qorvel.resources.settings_channels_export_done
import io.github.zimbrel.qorvel.resources.settings_crash_export
import io.github.zimbrel.qorvel.resources.settings_crash_export_about
import io.github.zimbrel.qorvel.resources.settings_crash_export_done
import io.github.zimbrel.qorvel.resources.settings_crash_export_failed
import io.github.zimbrel.qorvel.resources.settings_crash_export_none
import io.github.zimbrel.qorvel.resources.settings_film_opening
import io.github.zimbrel.qorvel.resources.settings_film_opening_beginning
import io.github.zimbrel.qorvel.resources.settings_film_opening_index
import io.github.zimbrel.qorvel.resources.settings_film_opening_network
import io.github.zimbrel.qorvel.resources.settings_film_opening_none
import io.github.zimbrel.qorvel.resources.settings_film_opening_other
import io.github.zimbrel.qorvel.resources.settings_film_opening_picture
import io.github.zimbrel.qorvel.resources.settings_film_opening_requests
import io.github.zimbrel.qorvel.resources.settings_film_opening_return
import io.github.zimbrel.qorvel.resources.settings_remote_export
import io.github.zimbrel.qorvel.resources.settings_remote_export_about
import io.github.zimbrel.qorvel.resources.settings_remote_export_ask
import io.github.zimbrel.qorvel.resources.settings_remote_export_ask_message
import io.github.zimbrel.qorvel.resources.settings_remote_export_confirm
import io.github.zimbrel.qorvel.resources.settings_remote_export_done
import io.github.zimbrel.qorvel.resources.settings_remote_import
import io.github.zimbrel.qorvel.resources.settings_remote_import_about
import io.github.zimbrel.qorvel.resources.settings_remote_import_ask
import io.github.zimbrel.qorvel.resources.settings_remote_import_ask_message
import io.github.zimbrel.qorvel.resources.settings_remote_import_confirm
import io.github.zimbrel.qorvel.resources.settings_remote_import_done
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.player.FilmKind
import io.github.zimbrel.qorvel.tv.player.FilmOpening
import io.github.zimbrel.qorvel.tv.settings.ConfirmDialog
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** One line of the section: what it does, and what OK on it does. */
internal class TestEntry(val title: StringResource, val about: String, val onOpen: () -> Unit)

/**
 * Makes a change of the device the way the settings do: [change] is given the PIN a child's profile is asked for, and [onDone]
 * runs once it was made.
 */
internal typealias TestWrite = (change: (PinPass?) -> Deferred<SettingEnd>, onDone: () -> Unit) -> Unit

/** What is over the section, drawn by [testEntries] itself. */
private sealed interface Window {
    /** The buttons of the file wait for a yes. */
    class Importing(val mapping: RemoteMapping) : Window

    data object Replacing : Window

    class NotImported(val read: RemoteFileRead) : Window
}

/**
 * The lines of the section, and the windows they open, drawn here as well.
 *
 * @param isFree nothing else is over the settings.
 */
@Composable
internal fun testEntries(tools: TestTools, notice: ListNotice, isFree: () -> Boolean, write: TestWrite): List<TestEntry> {
    val scope = rememberCoroutineScope()
    val formats = LocalFormats.current
    var window by remember { mutableStateOf<Window?>(null) }

    fun exportRemote() = write(tools.exportRemote) { notice.show(Said(Res.string.settings_remote_export_done)) }

    when (val at = window) {
        null -> Unit
        is Window.Importing -> ConfirmDialog(
            Res.string.settings_remote_import_ask, Res.string.settings_remote_import_ask_message, Res.string.settings_remote_import_confirm,
            onCancel = { window = null },
            onConfirm = {
                window = null
                write({ pass -> tools.importRemote(at.mapping, pass) }) { notice.show(Said(Res.string.settings_remote_import_done)) }
            },
        )
        Window.Replacing -> ConfirmDialog(
            Res.string.settings_remote_export_ask, Res.string.settings_remote_export_ask_message, Res.string.settings_remote_export_confirm,
            onCancel = { window = null },
            onConfirm = {
                window = null
                exportRemote()
            },
        )
        is Window.NotImported -> NotImportedDialog(at.read, tools.remoteFilePath, onClose = { window = null })
    }

    val opening by tools.lastOpening.collectAsState()

    return listOf(
        TestEntry(Res.string.settings_channels_export, stringResource(Res.string.settings_channels_export_about, tools.channelsFilePath)) {
            var written = 0
            write({ pass -> tools.exportChannels(pass) { written = it } }) {
                notice.show(Said(Res.string.settings_channels_export_done, listOf(tools.channelsFilePath, formats.number(written))), isLong = true)
            }
        },
        TestEntry(Res.string.settings_remote_export, stringResource(Res.string.settings_remote_export_about, tools.remoteFilePath)) {
            // The file there may have come from another device.
            scope.launch { if (tools.remoteInFile() == RemoteFileRead.Missing) exportRemote() else if (isFree() && window == null) window = Window.Replacing }
        },
        TestEntry(Res.string.settings_remote_import, stringResource(Res.string.settings_remote_import_about)) {
            scope.launch {
                val read = tools.remoteInFile()
                // Nothing else was opened meanwhile.
                if (isFree() && window == null) window = if (read is RemoteFileRead.Found) Window.Importing(read.mapping) else Window.NotImported(read)
            }
        },
        TestEntry(Res.string.settings_crash_export, stringResource(Res.string.settings_crash_export_about, tools.crashFilePath)) {
            scope.launch {
                notice.show(
                    when (tools.exportCrash()) {
                        CrashExport.Done -> Said(Res.string.settings_crash_export_done, listOf(tools.crashFilePath))
                        CrashExport.None -> Said(Res.string.settings_crash_export_none)
                        CrashExport.Failed -> Said(Res.string.settings_crash_export_failed)
                    },
                    isLong = true,
                )
            }
        },
        // Nothing to do there.
        TestEntry(Res.string.settings_film_opening, opening?.text() ?: stringResource(Res.string.settings_film_opening_none)) {},
    )
}

/** The kind of the file, the requests, then each step in its order: those that did not take place are left out. */
@Composable
private fun FilmOpening.text(): String {
    val formats = LocalFormats.current
    val steps = listOf(
        Res.string.settings_film_opening_network to beforeNetworkMs, Res.string.settings_film_opening_beginning to beginningMs,
        Res.string.settings_film_opening_index to indexMs, Res.string.settings_film_opening_return to returnMs,
        Res.string.settings_film_opening_picture to pictureMs,
    )
    val told = listOf(
        if (kind == FilmKind.OTHER) stringResource(Res.string.settings_film_opening_other) else kind.name,
        stringResource(Res.string.settings_film_opening_requests, formats.number(requests)),
    ) + steps.mapNotNull { (step, ms) -> ms?.let { stringResource(step, formats.number(it)) } }
    return told.joinToString(" · ")
}
