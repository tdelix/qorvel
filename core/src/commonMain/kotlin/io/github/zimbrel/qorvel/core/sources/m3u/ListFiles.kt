package io.github.zimbrel.qorvel.core.sources.m3u

import kotlinx.io.files.Path

/** The lists that came as files, from another device of the household. */
fun interface ListFiles {
    /**
     * Writes to [clear] the list that [attachment] holds, which is of source [sourceId]; [sealed] is a file to work in. The caller deletes both, whatever
     * happens, and no more than [room] bytes are written to the two together.
     *
     * @throws M3uException if the file is not to be had, or is not one to read. [clear] is then worth nothing.
     */
    suspend fun write(sourceId: String, attachment: String, sealed: Path, clear: Path, room: Long)
}
