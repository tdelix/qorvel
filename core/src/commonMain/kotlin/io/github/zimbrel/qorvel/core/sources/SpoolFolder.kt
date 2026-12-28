package io.github.zimbrel.qorvel.core.sources

import io.github.zimbrel.qorvel.core.sources.m3u.M3uReader
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSink
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlin.random.Random

/**
 * Where what a provider sends is written before it is read, so that its connection is closed by then. The files hold it as served,
 * credentials included: [dir] must be private to the app (internal cache), never external storage. Several kinds of files may share it, told
 * apart by their [prefix].
 *
 * @param freeSpace usable bytes of the folder it is given.
 * @param noSpace the failure of a file that would leave the device less than [M3uReader.SPACE_MARGIN].
 */
internal class SpoolFolder(private val dir: Path, private val prefix: String, private val freeSpace: (Path) -> Long, private val noSpace: () -> Exception) {

    /** A file to be written, then deleted by its caller whatever happens; not there yet. */
    fun newFile(): SpoolFile {
        // Created before it is measured: a folder not there yet has no free space.
        SystemFileSystem.createDirectories(dir)
        val room = freeSpace(dir) - M3uReader.SPACE_MARGIN
        if (room <= 0) throw noSpace()
        return SpoolFile(Path(dir, "$prefix${Random.nextLong().toULong().toString(16)}$SUFFIX"), room, noSpace)
    }

    /** Deletes the files of this kind that killed processes left. Only while none is in use: it would go too. */
    fun deleteOrphans() {
        if (!SystemFileSystem.exists(dir)) return
        SystemFileSystem.list(dir)
            .filter { it.name.startsWith(prefix) && it.name.endsWith(SUFFIX) }
            .forEach { SystemFileSystem.delete(it, mustExist = false) }
    }

    private companion object {
        const val SUFFIX = ".tmp"
    }
}

/** One file of a [SpoolFolder], of [room] bytes at most. */
internal class SpoolFile(private val path: Path, private val room: Long, private val noSpace: () -> Exception) {

    /**
     * Writes [body] to its end, and tells [onRead] of the bytes read so far before those are written.
     *
     * @param length the bytes the server announced, when it did: a file that would not fit is not begun.
     * @param compressBelow with less room than that, what does not come compressed is so as it is written: a text takes a few times less.
     */
    suspend fun write(body: ByteReadChannel, length: Long? = null, compressBelow: Long = 0, onRead: (read: Long) -> Unit = {}) {
        val chunk = ByteArray(CHUNK_BYTES)
        var count = body.readAvailable(chunk, 0, chunk.size)
        // One byte does not tell an archive.
        if (count == 1) count += body.readAvailable(chunk, 1, chunk.size - 1).coerceAtLeast(0)
        val compresses = room < compressBelow && !(count >= 2 && chunk.beginsAnArchive())
        // What is announced is not always told, nor always the truth: the room is watched below too.
        if (!compresses && length != null && length > room) throw noSpace()
        // Closed by itself too: an archive that cannot be ended may leave it open.
        Bounded(SystemFileSystem.sink(path)).use { file ->
            (if (compresses) file.gzipping() else file).buffered().use { sink ->
                var read = 0L
                while (count >= 0) {
                    read += count
                    onRead(read)
                    sink.write(chunk, 0, count)
                    count = body.readAvailable(chunk, 0, chunk.size)
                }
            }
        }
    }

    /** Never lets the file go past [room], and tells a storage that is full as one. */
    private inner class Bounded(private val file: RawSink) : RawSink by file {
        private var written = 0L

        override fun write(source: Buffer, byteCount: Long) {
            written += byteCount
            if (written > room) throw noSpace()
            try {
                file.write(source, byteCount)
            } catch (_: IOException) {
                // Something else took the room since it was measured.
                throw noSpace()
            }
        }
    }

    inline fun <T> read(block: (Source) -> T): T = source().use(block)

    fun source(): Source = SystemFileSystem.source(path).buffered()

    fun delete() = SystemFileSystem.delete(path, mustExist = false)

    private companion object {
        const val CHUNK_BYTES = 64 * 1024
    }
}

private fun ByteArray.beginsAnArchive() = this[0] == GZIP_START[0] && this[1] == GZIP_START[1]

/** Whether this is a gzip archive, told by its bytes: neither its name nor what a server says of it is always right. */
internal fun Source.isGzip(): Boolean = request(2) && peek().readByteArray(2).beginsAnArchive()

/** The two bytes a gzip archive begins with; no text does. */
private val GZIP_START = byteArrayOf(0x1f, 0x8b.toByte())

/** What this gzip archive holds, all its parts one after the other. Reading it fails with an [IOException] where it is damaged. */
internal expect fun Source.gunzipped(): Source

/** Compresses what is written to it into this one, as fast as can be: closing it ends the archive, and closes this one. */
internal expect fun RawSink.gzipping(): RawSink
