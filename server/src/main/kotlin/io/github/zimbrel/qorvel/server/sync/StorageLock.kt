package io.github.zimbrel.qorvel.server.sync

import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * Held by the one that has a storage for itself, for as long as it does: the server, or a restore. The system gives it back when its process ends, however it ends,
 * so the file stays there and says nothing by itself. It needs of the file system what SQLite needs already.
 */
internal class StorageLock private constructor(private val channel: FileChannel) : AutoCloseable {
    override fun close() = channel.close()

    companion object {
        const val FILE_NAME = "qorvel.lock"

        /** The lock of [directory], or null when someone has it. */
        fun take(directory: Path): StorageLock? {
            Files.createDirectories(directory)
            val channel = FileChannel.open(directory.resolve(FILE_NAME), setOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE), *ownerOnly(directory))
            val isMine = try {
                channel.tryLock() != null
            } catch (_: OverlappingFileLockException) {
                // Someone of this very process, which has one server at the most outside the tests: the system may take the lock back from it as this channel closes.
                false
            } catch (e: Throwable) {
                channel.close()
                throw e
            }
            if (isMine) return StorageLock(channel)
            channel.close()
            return null
        }
    }
}
