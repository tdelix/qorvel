package io.github.zimbrel.qorvel.tv.vault

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import io.github.zimbrel.qorvel.core.backup.BackupFolder
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlin.time.Instant
import kotlinx.io.Source
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered

/**
 * The folder [tree] that the user chose with the picker of Android, on the device or on whatever an app shows as one.
 *
 * Such a folder replaces no file in one step. What is replaced is therefore set aside under another name until the new one has its place, and is
 * found under its own name as long as nothing else is: whatever stops it, one whole file is there.
 */
internal class DocumentBackupFolder(private val resolver: ContentResolver, private val tree: Uri) : BackupFolder {
    override val key: Any get() = tree

    private class Entry(val uri: Uri, val name: String, val writtenAt: Instant)

    /** What Android calls the folder. */
    fun name(): String = nameOf(asking { parent() }) ?: throw IOException("no such folder")

    override fun files(): Map<String, Instant> = entries().run {
        val names = mapTo(HashSet()) { it.name }
        // The latest one, where the folder has several of a name.
        sortedBy { it.writtenAt }.mapNotNull { entry ->
            val own = entry.name.removeSuffix(ASIDE)
            if (own == entry.name || own !in names) own to entry.writtenAt else null
        }.toMap()
    }

    override fun write(name: String, content: Source) {
        entries().filter { it.name == name }.forEach { remove(it) }
        val made = asking { DocumentsContract.createDocument(resolver, parent(), TYPE, name) } ?: throw IOException("not created")
        try {
            if (nameOf(made) != name) throw IOException("given another name")
            asking { resolver.openFileDescriptor(made, "w") }?.use { descriptor ->
                FileOutputStream(descriptor.fileDescriptor).let { stream ->
                    val sink = stream.asSink().buffered()
                    content.transferTo(sink)
                    sink.flush()
                    stream.fd.sync()
                }
            } ?: throw IOException("not opened")
        } catch (e: IOException) {
            try {
                asking { DocumentsContract.deleteDocument(resolver, made) }
            } catch (_: IOException) {
                // What stopped the writing is what counts.
            }
            throw e
        }
    }

    override fun rename(from: String, to: String) {
        val entries = entries()
        val moved = entries.find(from) ?: throw IOException("no such file")
        val former = entries.filter { it.name == to }.maxByOrNull { it.writtenAt }
        var aside: Uri? = null
        if (former != null) {
            entries.filter { it !== former && (it.name == to || it.name == to + ASIDE) }.forEach { remove(it) }
            aside = giveName(former.uri, to + ASIDE)
        }
        try {
            giveName(moved.uri, to)
        } catch (e: IOException) {
            // It stays aside otherwise, where it is found as well.
            if (aside != null) {
                try {
                    giveName(aside, to)
                } catch (_: IOException) {
                    // As above.
                }
            }
            throw e
        }
        // The new one has its place: what could not be removed is not looked at any more.
        try {
            entries().filter { it.name == to + ASIDE }.forEach { remove(it) }
        } catch (_: IOException) {
            // As above.
        }
    }

    /** The one that was set aside first: it would come back in the place of the other. */
    override fun delete(name: String) = entries().filter { it.name == name || it.name == name + ASIDE }.sortedByDescending { it.name.length }.forEach { remove(it) }

    override fun read(name: String): Source {
        val uri = entries().find(name)?.uri ?: throw IOException("no such file")
        val descriptor = asking { resolver.openFileDescriptor(uri, "r") } ?: throw IOException("not opened")
        val stream = object : FileInputStream(descriptor.fileDescriptor) {
            override fun close() {
                super.close()
                descriptor.close()
            }
        }
        return stream.asSource().buffered()
    }

    private fun List<Entry>.find(name: String) = filter { it.name == name }.ifEmpty { filter { it.name == name + ASIDE } }.maxByOrNull { it.writtenAt }

    private fun parent() = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun entries(): List<Entry> = asking {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        resolver.query(children, COLUMNS, null, null, null, null)?.use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val name = rows.getString(1)
                    if (name == null || rows.getString(2) == Document.MIME_TYPE_DIR) continue
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0))
                    add(Entry(uri, name, Instant.fromEpochMilliseconds(rows.getLong(3))))
                }
            }
        }
    } ?: throw IOException("not listed")

    private fun nameOf(file: Uri): String? = asking {
        resolver.query(file, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }

    private fun giveName(file: Uri, name: String): Uri {
        val named = asking { DocumentsContract.renameDocument(resolver, file, name) } ?: file
        if (nameOf(named) != name) throw IOException("given another name")
        return named
    }

    private fun remove(entry: Entry) {
        if (!asking { DocumentsContract.deleteDocument(resolver, entry.uri) }) throw IOException("not deleted")
    }

    /** The app behind the folder throws what it wants: a permission taken back, a document that is gone, something it does not do. */
    private fun <T> asking(act: () -> T): T = try {
        act()
    } catch (e: RuntimeException) {
        throw IOException("refused by the folder", e)
    }

    private companion object {
        const val ASIDE = ".old"

        /** One without an extension of its own, for none to be added. */
        const val TYPE = "application/octet-stream"
        val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED)
    }
}
