package io.github.zimbrel.qorvel.tv.crash

import java.io.File
import java.io.IOException

/**
 * The crash reports kept in [folder], the [maxReports] newest at most, each of at most [maxChars] characters. The first one kept here stays whatever
 * comes after it: where the app outlives a failure, those that follow often come of it. They are read by hand, copied or handed over on request;
 * nothing here leaves the device.
 */
class CrashReports(private val folder: File, private val maxReports: Int = MAX_REPORTS, private val maxChars: Int = MAX_CHARS) {

    /** The first one kept by this launch of the app. */
    private var first: File? = null

    /** When the last one of this launch is said to be of. */
    private var lastMillis = -1L

    /** Keeps [text] as the report of [atMillis], or of right after where there is one already, and forgets the oldest ones beyond [maxReports], the first of this launch aside. */
    @Throws(IOException::class)
    fun keep(text: String, atMillis: Long) {
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) throw IOException("no folder for the reports")
        val millis = generateSequence(maxOf(atMillis, lastMillis + 1)) { it + 1 }.first { !fileOf(it).exists() }
        val kept = fileOf(millis)
        val partial = File(folder, "${kept.name}.new")
        try {
            partial.writeText(text.take(maxChars))
            if (!partial.renameTo(kept)) throw IOException("the report could not be put in its place")
        } finally {
            partial.delete()
        }
        lastMillis = millis
        if (first == null) first = kept
        files().filter { it != first }.drop(maxReports - 1).forEach { it.delete() }
    }

    private fun fileOf(millis: Long) = File(folder, "$PREFIX${millis.toString().padStart(DIGITS, '0')}$SUFFIX")

    /** The reports, the newest first. */
    fun files(): List<File> =
        folder.listFiles { file -> file.isFile && file.name.startsWith(PREFIX) && file.name.endsWith(SUFFIX) }.orEmpty().sortedByDescending { it.name }

    /** Every report in one text, the newest first, or null when none was kept. */
    fun all(): String? = files().map { it.readText() }.takeIf { it.isNotEmpty() }?.joinToString("\n----\n")

    companion object {
        const val MAX_REPORTS = 5
        const val MAX_CHARS = 24_000
        private const val PREFIX = "crash-"
        private const val SUFFIX = ".txt"
        private const val DIGITS = 14
    }
}
