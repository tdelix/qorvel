package io.github.zimbrel.qorvel.core.backup

import kotlinx.io.Source
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlin.time.Instant

/** The files of [folder], which is made when it is missing. */
class FileBackupFolder(private val folder: File) : BackupFolder {

    override fun files(): Map<String, Instant> {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("no folder")
        val files = folder.listFiles() ?: throw IOException("the folder cannot be read")
        return files.filter { it.isFile }.associate { it.name to Instant.fromEpochMilliseconds(it.lastModified()) }
    }

    override fun write(name: String, content: Source) {
        FileOutputStream(File(folder, name)).use { out ->
            content.transferTo(out.asSink())
            out.flush()
            // Without it, a power cut after the renaming could leave the name on an empty file.
            out.fd.sync()
        }
    }

    override fun rename(from: String, to: String) {
        if (!File(folder, from).renameTo(File(folder, to))) throw IOException("a file could not be put in its place")
    }

    override fun read(name: String): Source = FileInputStream(File(folder, name)).asSource().buffered()

    override fun delete(name: String) {
        val file = File(folder, name)
        if (!file.delete() && file.exists()) throw IOException("a file could not be deleted")
    }
}
