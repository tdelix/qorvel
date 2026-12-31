package io.github.zimbrel.qorvel.tv.tests

import io.github.zimbrel.qorvel.tv.crash.CrashReports
import java.io.File
import java.io.IOException

/** What exporting the crash reports came to. */
sealed interface CrashExport {
    /** No crash was kept: there is nothing to export. */
    data object None : CrashExport

    data object Done : CrashExport

    /** The file could not be written, or the shared storage is not there. */
    data object Failed : CrashExport
}

/** The crash reports kept by the app, in one file of [folder], the one a computer sees of the app [appId]. */
internal class CrashFile(appId: String, private val folder: () -> File?, private val reports: CrashReports) {

    /** Where it is, as a computer shows it. */
    val shownPath: String = "Android/data/$appId/files/$NAME"

    /** Writes the reports in place of the former file, which stays whole when this fails. */
    fun export(): CrashExport {
        val text = try {
            reports.all() ?: return CrashExport.None
        } catch (_: IOException) {
            return CrashExport.Failed
        }
        val folder = folder() ?: return CrashExport.Failed
        val written = File(folder, "$NAME.new")
        return try {
            written.writeText(text)
            if (written.renameTo(File(folder, NAME))) CrashExport.Done else CrashExport.Failed
        } catch (_: IOException) {
            CrashExport.Failed
        } finally {
            written.delete()
        }
    }

    companion object {
        const val NAME = "qorvel-crash.txt"
    }
}
