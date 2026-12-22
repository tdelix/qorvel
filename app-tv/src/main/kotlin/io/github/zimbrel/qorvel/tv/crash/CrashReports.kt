package io.github.zimbrel.qorvel.tv.crash

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * The crash reports kept in [folder], the [maxReports] newest at most, each of at most [maxChars] characters. They are read by
 * hand, copied to the shared folder on request; nothing here leaves the device.
 */
internal class CrashReports(private val folder: File, private val maxReports: Int = MAX_REPORTS, private val maxChars: Int = MAX_CHARS) {

    /** Keeps [text] as the report of [atMillis], and forgets the oldest ones beyond [maxReports]. */
    @Throws(IOException::class)
    fun keep(text: String, atMillis: Long) {
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) throw IOException("no folder for the reports")
        val name = "$PREFIX${atMillis.coerceAtLeast(0).toString().padStart(DIGITS, '0')}$SUFFIX"
        val partial = File(folder, "$name.new")
        try {
            partial.writeText(text.take(maxChars))
            if (!partial.renameTo(File(folder, name))) throw IOException("the report could not be put in its place")
        } finally {
            partial.delete()
        }
        files().drop(maxReports).forEach { it.delete() }
    }

    /** The reports, the newest first. */
    fun files(): List<File> =
        folder.listFiles { file -> file.isFile && file.name.startsWith(PREFIX) && file.name.endsWith(SUFFIX) }.orEmpty().sortedByDescending { it.name }

    /** Every report in one text, the newest first, or null when none was kept. */
    fun all(): String? = files().map { it.readText() }.takeIf { it.isNotEmpty() }?.joinToString("\n----\n")

    companion object {
        /** The reports of this app, in its folder kept out of the backups. */
        fun of(context: Context): CrashReports = CrashReports(File(context.noBackupFilesDir, "crash"))

        const val MAX_REPORTS = 5
        const val MAX_CHARS = 24_000
        private const val PREFIX = "crash-"
        private const val SUFFIX = ".txt"
        private const val DIGITS = 14
    }
}
