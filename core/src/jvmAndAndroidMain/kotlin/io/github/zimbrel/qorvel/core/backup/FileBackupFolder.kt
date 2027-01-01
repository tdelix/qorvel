package io.github.zimbrel.qorvel.core.backup

import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlin.time.Instant

/** The files of [folder], which is made when it is missing, as that of the app is. */
class FileBackupFolder(private val folder: File) : BackupFolder {
    override val key: Any get() = folder.absolutePath
    override val isOfTheApp get() = true

    override fun files(): Map<String, Instant> {
        make()
        val files = folder.listFiles() ?: throw IOException("the folder cannot be read")
        return files.filter { it.isFile }.associate { it.name to Instant.fromEpochMilliseconds(it.lastModified()) }
    }

    private fun make() {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("no folder")
    }

    override fun write(name: String, content: Source) {
        make()
        FileOutputStream(File(folder, name)).use { it.keep(content) }
    }

    override fun rename(from: String, to: String) = File(folder, from).replace(File(folder, to))

    override fun read(name: String): Source = FileInputStream(File(folder, name)).asSource().buffered()

    override fun delete(name: String) {
        val file = File(folder, name)
        if (!file.delete() && file.exists()) throw IOException("a file could not be deleted")
    }
}

/**
 * Writes [content], which is on the storage once this returns: without that, a power cut after the renaming could leave the name on an empty file. It goes there
 * part by part, for a slow storage to be seen to go on.
 */
fun FileOutputStream.keep(content: Source) {
    val sink = asSink()
    val part = Buffer()
    do {
        val isOver = content.readAtMostTo(part, PART_BYTES - part.size) == -1L
        if (isOver || part.size == PART_BYTES) {
            sink.write(part, part.size)
            fd.sync()
        }
    } while (!isOver)
}

private const val PART_BYTES = 1024L * 1024

/** Gives this file the name [other], in the place of any other of that name, in one step. Throws [IOException] when it cannot. */
internal expect fun File.replace(other: File)
