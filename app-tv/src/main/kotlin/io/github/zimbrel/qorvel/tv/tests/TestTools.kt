package io.github.zimbrel.qorvel.tv.tests

import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.crash.CrashReports
import io.github.zimbrel.qorvel.tv.player.FilmOpening
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the tools of the trial period do with the files of the app's folder, and where those files are as a computer shows them. */
class TestTools(
    /** Writes the buttons in use in their file. */
    val exportRemote: (pass: PinPass?) -> Deferred<SettingEnd>,
    /** What that file holds now. */
    val remoteInFile: suspend () -> RemoteFileRead,
    val remoteFilePath: String,
    /** Puts the buttons that file held in service. */
    val importRemote: (mapping: RemoteMapping, pass: PinPass?) -> Deferred<SettingEnd>,
    /** Writes the channels of every source in their file, then tells how many. */
    val exportChannels: (pass: PinPass?, onWritten: (Int) -> Unit) -> Deferred<SettingEnd>,
    val channelsFilePath: String,
    /** Copies the crash reports the app kept to their file, to read by hand, then tells what that came to. */
    val exportCrash: (pass: PinPass?, onEnded: (CrashExport) -> Unit) -> Deferred<SettingEnd>,
    val crashFilePath: String,
    /** How long the last film chosen took to open, null when that is not known. */
    val lastOpening: StateFlow<FilmOpening?>,
) {
    companion object {
        /**
         * The tools writing and reading their files in [folder], the one a computer sees of the app [appId]. [settingTheDevice] makes a
         * change of the device the way the settings do, with the PIN a child's profile is asked for.
         *
         * @param buttons the buttons in use.
         * @param crashReports the reports the app kept of its crashes.
         * @param channels writes the channels of every source in what it is given, then tells how many.
         * @param lastOpening how long the last film chosen took to open.
         */
        internal fun inFolder(
            appId: String,
            folder: () -> File?,
            ioDispatcher: CoroutineDispatcher,
            settingTheDevice: (what: String, pass: PinPass?, change: suspend () -> Boolean) -> Deferred<SettingEnd>,
            buttons: () -> RemoteMapping,
            importRemote: (mapping: RemoteMapping, pass: PinPass?) -> Deferred<SettingEnd>,
            channels: suspend (Appendable) -> Int,
            crashReports: CrashReports,
            lastOpening: StateFlow<FilmOpening?>,
        ): TestTools {
            val remoteFile = RemoteFile(appId, folder)
            val channelsFile = ChannelsFile(appId, folder)
            val crashFile = CrashFile(appId, folder, crashReports)
            // Two exports in a row would write the same file together.
            val exportingChannels = Mutex()
            return TestTools(
                exportRemote = { pass ->
                    settingTheDevice("remote file", pass) {
                        withContext(ioDispatcher) { remoteFile.write(buttons()) }
                        true
                    }
                },
                // Nothing is changed by reading it.
                remoteInFile = { withContext(ioDispatcher) { remoteFile.read() } },
                remoteFilePath = remoteFile.shownPath,
                importRemote = importRemote,
                exportChannels = { pass, onWritten ->
                    settingTheDevice("channel file", pass) {
                        val count = exportingChannels.withLock { withContext(ioDispatcher) { channelsFile.write(channels) } }
                        onWritten(count)
                        true
                    }
                },
                channelsFilePath = channelsFile.shownPath,
                exportCrash = { pass, onEnded ->
                    settingTheDevice("crash file", pass) {
                        onEnded(withContext(ioDispatcher) { crashFile.export() })
                        // What failed is told by what it came to.
                        true
                    }
                },
                crashFilePath = crashFile.shownPath,
                lastOpening = lastOpening,
            )
        }
    }
}
