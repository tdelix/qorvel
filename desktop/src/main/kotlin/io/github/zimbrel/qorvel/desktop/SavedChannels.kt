package io.github.zimbrel.qorvel.desktop

import java.awt.EventQueue
import java.io.File
import java.io.IOException
import java.io.StringWriter
import java.io.Writer
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * The list of the channels, saved in a folder the viewer chooses, under the first name that is free there: no file is written over.
 *
 * @param disk where the file is written.
 * @param pick asks for a folder, under the title it is given, on the thread of the windows; null when none is chosen.
 */
internal class SavedChannels(private val disk: CoroutineDispatcher, private val pick: (title: String) -> File?) {
    /** Kept until it is saved: nothing of it is left behind where no folder is chosen. */
    @Volatile
    private var written: StringWriter? = null

    /** Where it was saved the last time it was asked for; null when it was not. */
    @Volatile
    var savedAs: String? = null
        private set

    fun open(): Writer = StringWriter().also { written = it }

    /** False when no folder can be asked for, or when it does not take it; none chosen is no failure. */
    suspend fun save(title: String): Boolean {
        savedAs = null
        val text = written?.toString() ?: return false
        written = null
        val folder = picked(title).getOrElse { return false } ?: return true
        return withContext(disk) {
            try {
                savedAs = create(folder.toPath(), text).toString()
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
    }

    private fun create(folder: Path, text: String): Path {
        for (file in names().map { folder.resolve(it) }) {
            // Made here or not at all: nothing that is there already is touched, be it put there meanwhile.
            val writer = try {
                Files.newBufferedWriter(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            } catch (_: FileAlreadyExistsException) {
                continue
            }
            try {
                writer.use { it.write(text) }
            } catch (e: Exception) {
                Files.deleteIfExists(file)
                throw e
            }
            return file
        }
        error("the names have no end")
    }

    private fun names() = generateSequence(1) { it + 1 }.map { if (it == 1) "$NAME.csv" else "$NAME-$it.csv" }

    /** After the touch that asked for it: the window goes on drawing itself under it. */
    private suspend fun picked(title: String): Result<File?> = suspendCancellableCoroutine { chosen -> EventQueue.invokeLater { chosen.resume(runCatching { pick(title) }) } }

    companion object {
        const val NAME = "qorvel-channels"
    }
}
