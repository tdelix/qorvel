package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.db.SetAsideException
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE

/**
 * Says to the other windows of the app that this one has the data open, by a lock they share on [file], which the system gives up with the
 * process. What moves the files of the database waits for nobody: it is refused while another window may be writing in them.
 */
internal class DataUse(file: Path) : AutoCloseable {
    private val channel: FileChannel? = try {
        FileChannel.open(file, CREATE, READ, WRITE)
    } catch (_: IOException) {
        null
    }
    private var shared: FileLock? = share()

    /** Waits for a window that is moving the files, for that time only. */
    private fun share(): FileLock? = locked { it.lock(0, Long.MAX_VALUE, true) }

    /** Runs [move] while no other window has the data open; fails with [SetAsideException], nothing being done, when one has. */
    @Synchronized
    fun alone(move: () -> Unit) {
        shared?.release()
        val own = locked { it.tryLock() }
        try {
            if (own == null) throw SetAsideException()
            move()
        } finally {
            own?.release()
            shared = share()
        }
    }

    private fun locked(take: (FileChannel) -> FileLock?): FileLock? = try {
        channel?.let(take)
    } catch (_: IOException) {
        null
    } catch (_: OverlappingFileLockException) {
        null
    }

    override fun close() {
        channel?.close()
    }
}
