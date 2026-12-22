package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException
import org.robolectric.Robolectric

/** What another app shows as a folder, kept in a folder of the computer; it refuses to do what [refused] names. */
internal class FakeDocuments : DocumentsProvider() {
    lateinit var root: File
    val refused = mutableSetOf<String>()

    /** What stops after so many renames, as a power cut would. */
    var renamesLeft = Int.MAX_VALUE
    var addsAnExtension = false

    private fun File.id() = if (this == root) ROOT else "$ROOT/$name"

    private fun fileOf(id: String) = if (id == ROOT) root else File(root, id.removePrefix("$ROOT/"))

    private fun asked(what: String) {
        if (what in refused) throw SecurityException("fictive refusal")
    }

    private fun rows(files: List<File>) = MatrixCursor(COLUMNS).apply {
        for (file in files) addRow(arrayOf<Any>(file.id(), file.name, if (file.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream", file.lastModified(), FLAGS))
    }

    override fun onCreate() = true

    /** As Android gives it, from its version 8 on; Robolectric does not. */
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?, signal: CancellationSignal?): Cursor? =
        query(uri, projection, Bundle.EMPTY, signal)

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? =
        query(uri, projection, Bundle.EMPTY, null)

    override fun queryRoots(projection: Array<String>?): Cursor = MatrixCursor(emptyArray())

    override fun queryDocument(documentId: String, projection: Array<String>?): Cursor {
        val row = rows(listOf(fileOf(documentId).also { if (!it.exists()) throw FileNotFoundException("fictive") }))
        row.moveToFirst()
        return MatrixCursor(projection ?: COLUMNS).apply { addRow((projection ?: COLUMNS).map { row.getString(row.getColumnIndexOrThrow(it)) }) }
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<String>?, sortOrder: String?): Cursor {
        asked("list")
        return MatrixCursor(projection ?: COLUMNS).apply {
            val all = rows(root.listFiles().orEmpty().toList())
            while (all.moveToNext()) addRow((projection ?: COLUMNS).map { all.getString(all.getColumnIndexOrThrow(it)) })
        }
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        asked("create")
        val name = if (addsAnExtension) "$displayName.bin" else displayName
        val free = generateSequence(0) { it + 1 }.map { File(root, if (it == 0) name else "$name ($it)") }.first { !it.exists() }
        free.createNewFile()
        return free.id()
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        asked("rename")
        if (renamesLeft-- <= 0) throw IllegalStateException("fictive power cut")
        val to = File(root, displayName)
        // As the folders of the device do: it never takes the place of another.
        check(!to.exists()) { "fictive: there is one" }
        check(fileOf(documentId).renameTo(to))
        return to.id()
    }

    override fun deleteDocument(documentId: String) {
        asked("delete")
        fileOf(documentId).delete()
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String) = documentId.startsWith(parentDocumentId)

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        asked("open")
        return ParcelFileDescriptor.open(fileOf(documentId), ParcelFileDescriptor.parseMode(mode))
    }

    companion object {
        private const val AUTHORITY = "io.github.zimbrel.fictive.documents"
        private const val ROOT = "root"
        private const val FLAGS = Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_WRITE
        private val COLUMNS =
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

        fun tree(authority: String = AUTHORITY): Uri = DocumentsContract.buildTreeDocumentUri(authority, ROOT)

        fun install(context: Context, root: File, authority: String = AUTHORITY): FakeDocuments {
            val info = ProviderInfo().apply {
                this.authority = authority
                packageName = context.packageName
                name = FakeDocuments::class.java.name
                exported = true
                grantUriPermissions = true
                readPermission = "android.permission.MANAGE_DOCUMENTS"
                writePermission = "android.permission.MANAGE_DOCUMENTS"
            }
            return Robolectric.buildContentProvider(FakeDocuments::class.java).create(info).get().also { it.root = root }
        }
    }
}
