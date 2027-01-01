package io.github.zimbrel.qorvel.tv.tests

import io.github.zimbrel.qorvel.core.remote.MappingFileError
import io.github.zimbrel.qorvel.core.remote.MappingImport
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.RemoteMappingFile
import java.io.File
import java.io.IOException

/** What the file of the buttons holds. */
sealed interface RemoteFileRead {
    data class Found(val mapping: RemoteMapping) : RemoteFileRead

    /** There is no file. */
    data object Missing : RemoteFileRead

    /** @param error null when the file could not even be read. */
    data class Refused(val error: MappingFileError?) : RemoteFileRead
}

/** The buttons of the remote in a file of [folder], the one a computer sees of the app [appId]; null as long as its storage is not there. */
internal class RemoteFile(appId: String, private val folder: () -> File?) {

    /** Where it is, as a computer shows it. */
    val shownPath: String = "Android/data/$appId/files/$NAME"

    /** In the place of the former one, which stays whole when this fails. */
    @Throws(IOException::class)
    fun write(mapping: RemoteMapping) {
        val folder = folder() ?: throw IOException("no shared storage")
        val written = File(folder, "$NAME.new")
        try {
            written.writeText(RemoteMappingFile.encode(mapping))
            if (!written.renameTo(File(folder, NAME))) throw IOException("the file could not be put in its place")
        } finally {
            written.delete()
        }
    }

    fun read(): RemoteFileRead {
        val file = folder()?.let { File(it, NAME) }
        if (file == null || !file.exists()) return RemoteFileRead.Missing
        return try {
            // No mapping is that long: another file was given its name.
            if (file.length() > MAX_BYTES) return RemoteFileRead.Refused(null)
            when (val read = RemoteMappingFile.decode(file.readText())) {
                is MappingImport.Accepted -> RemoteFileRead.Found(read.mapping)
                is MappingImport.Refused -> RemoteFileRead.Refused(read.error)
            }
        } catch (_: IOException) {
            RemoteFileRead.Refused(null)
        }
    }

    companion object {
        const val NAME = "qorvel-remote.json"
        private const val MAX_BYTES = 1L shl 20
    }
}
