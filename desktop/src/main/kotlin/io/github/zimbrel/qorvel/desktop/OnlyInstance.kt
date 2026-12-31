package io.github.zimbrel.qorvel.desktop

import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What became of a launch of the app. Only [First] may open what the data folder holds. */
sealed interface Launch {
    class First(val instance: OnlyInstance) : Launch

    /** Another run has the data, and has shown its window. */
    data object Shown : Launch

    /** Another run has the data, and did not say that its window is shown. */
    data object Unanswered : Launch

    /** Nothing tells whether another run has the data: the folder cannot be written, or its disk has no locks. */
    data object Impossible : Launch
}

/**
 * The one run of the app that has the data of [folder]: the database, the key and the streams are for the process that holds this. Two of
 * them would each read a stream, refuse each other's writes and make a key each.
 *
 * What makes it the only one is a lock of the system on a file that is never erased: it goes with the process, however that ends. The
 * socket another launch calls through is worth nothing by itself: what a dead run left of it is replaced by the next holder of the lock.
 */
class OnlyInstance private constructor(val folder: Path, private val file: FileChannel, private val lock: FileLock) : AutoCloseable {

    /**
     * Has [show] bring the window to the front each time the app is launched again, until what is returned is closed. A call is a
     * connection and nothing more: nothing is read from it, and [show] is all it can do. The answer leaves once [show] has said true, so
     * that a window that no longer moves is not taken for a shown one.
     *
     * Where the socket cannot be made (a path too long for one, a system without them), another launch gets no answer, and says so.
     */
    fun answer(show: () -> Boolean): AutoCloseable {
        val socket = folder.resolve(CALLS).resolve(SOCKET)
        val server = try {
            privateFolder(socket.parent)
            Files.deleteIfExists(socket)
            ServerSocketChannel.open(StandardProtocolFamily.UNIX).also { opened ->
                try {
                    opened.bind(UnixDomainSocketAddress.of(socket))
                } catch (e: Exception) {
                    opened.close()
                    throw e
                }
            }
        } catch (_: IOException) {
            return AutoCloseable {}
        } catch (_: UnsupportedOperationException) {
            return AutoCloseable {}
        }
        thread(isDaemon = true, name = "qorvel-launches") {
            while (server.isOpen) {
                try {
                    server.accept().use { caller -> if (show() && server.isOpen) caller.write(ByteBuffer.wrap(byteArrayOf(SHOWN))) }
                } catch (_: IOException) {
                    // The caller gave up, or this is closed. A system short of files is given a moment.
                    if (server.isOpen) Thread.sleep(RETRY.inWholeMilliseconds)
                }
            }
        }
        return AutoCloseable {
            server.close()
            try {
                Files.deleteIfExists(socket)
            } catch (_: IOException) {
                // Replaced at the next launch.
            }
        }
    }

    /** The app has no need of it: the lock goes with the process, after its last write. */
    override fun close() {
        lock.release()
        file.close()
    }

    companion object {
        const val LOCK_FILE = "qorvel.lock"
        const val CALLS = "launches"
        const val SOCKET = "show"

        /** As long as a slow PC takes to show its first window, or to close it. */
        val PATIENCE = 10.seconds
        private val RETRY = 100.milliseconds
        private const val SHOWN: Byte = 1

        /**
         * The data of [folder] for this process, or its window shown by the run that has them. To be called before anything of [folder] is
         * opened. A run that is starting or closing is waited for, no longer than [patience].
         *
         * Without a lock the app does not open: a disk that has none would not let the database open either, which needs them.
         */
        fun take(folder: Path, patience: Duration = PATIENCE): Launch = take(folder, patience, ::onlyForItsUser)

        /** @param restrict gives a file or a folder these permissions. */
        internal fun take(folder: Path, patience: Duration, restrict: (Path, String) -> Unit): Launch {
            val since = TimeSource.Monotonic.markNow()
            var file: FileChannel? = null
            // A disk without permissions, or whose files are all of another user, opens all the same.
            val restrictIfPossible = { path: Path, permissions: String ->
                try {
                    restrict(path, permissions)
                } catch (_: IOException) {
                } catch (_: UnsupportedOperationException) {
                }
            }
            try {
                Files.createDirectories(folder)
                // At each launch: that of an app of before could be read by the others of this computer, and what it holds says what is watched.
                restrictIfPossible(folder, "rwx------")
                val opened = FileChannel.open(folder.resolve(LOCK_FILE), CREATE, WRITE).also { file = it }
                restrictIfPossible(folder.resolve(LOCK_FILE), "rw-------")
                while (true) {
                    lockOf(opened)?.let { lock ->
                        file = null
                        return Launch.First(OnlyInstance(folder, opened, lock))
                    }
                    if (hasShown(folder.resolve(CALLS).resolve(SOCKET), patience - since.elapsedNow())) return Launch.Shown
                    if (since.elapsedNow() >= patience) return Launch.Unanswered
                    Thread.sleep(RETRY.inWholeMilliseconds)
                }
            } catch (_: IOException) {
                return Launch.Impossible
            } finally {
                file?.close()
            }
        }

        /** Null when another run has it. */
        private fun lockOf(file: FileChannel): FileLock? = try {
            file.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        }

        /** False when nobody is there, or no answer came [within] that time. */
        private fun hasShown(socket: Path, within: Duration): Boolean {
            val answer = CompletableFuture<Boolean>()
            val caller = try {
                SocketChannel.open(StandardProtocolFamily.UNIX)
            } catch (_: IOException) {
                return false
            } catch (_: UnsupportedOperationException) {
                return false
            }
            return caller.use {
                // Apart: neither a connection nor a reading has a time limit of its own.
                thread(isDaemon = true, name = "qorvel-launch") {
                    try {
                        caller.connect(UnixDomainSocketAddress.of(socket))
                        val said = ByteBuffer.allocate(1)
                        answer.complete(caller.read(said) == 1 && said.get(0) == SHOWN)
                    } catch (e: Exception) {
                        answer.completeExceptionally(e)
                    }
                }
                try {
                    answer.get(within.inWholeMilliseconds.coerceAtLeast(0), TimeUnit.MILLISECONDS)
                } catch (_: TimeoutException) {
                    false
                } catch (_: ExecutionException) {
                    false
                }
            }
        }

        private fun privateFolder(folder: Path) {
            Files.createDirectories(folder)
            onlyForItsUser(folder, "rwx------")
        }

        /** Where the system has permissions as files; elsewhere (Windows) the folder of the user's own profile does the same. */
        private fun onlyForItsUser(path: Path, permissions: String) {
            Files.getFileAttributeView(path, PosixFileAttributeView::class.java)?.setPermissions(PosixFilePermissions.fromString(permissions))
        }
    }
}
