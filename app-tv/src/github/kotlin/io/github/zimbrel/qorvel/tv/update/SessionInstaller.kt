package io.github.zimbrel.qorvel.tv.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * [UpdateInstaller] over a [PackageInstaller] session, the same from Android 7 to today: the APK is copied
 * into the session, then the system answers through [InstallStatusReceiver], which calls [onStatus].
 * The user always confirms: `STATUS_PENDING_USER_ACTION` is the normal first answer.
 *
 * Any end but the system's own drops the session. A self-update seldom sees its success: the system kills
 * the process it replaces.
 *
 * @param ioContext where the APK is copied.
 */
class SessionInstaller(context: Context, private val ioContext: CoroutineContext) : UpdateInstaller {
    private val appContext = context.applicationContext
    private val packageInstaller: PackageInstaller get() = appContext.packageManager.packageInstaller
    private val statuses = ConcurrentHashMap<Int, Channel<Intent>>()

    override suspend fun install(file: File, onConfirmation: (Intent) -> Unit): InstallOutcome = withContext(ioContext) {
        // Opened before the session: once open, the file stays readable even if the system clears the cache.
        val apk = try {
            file.inputStream()
        } catch (_: FileNotFoundException) {
            return@withContext InstallOutcome.FILE_MISSING
        }
        var sessionId: Int? = null
        var ended = false
        try {
            val id = apk.use { input ->
                val size = input.channel.size()
                createSession(size).also {
                    sessionId = it
                    commit(input, size, it)
                }
            }
            val end = awaitEnd(statuses.getValue(id), onConfirmation)
            ended = end != null
            end ?: InstallOutcome.FAILED
        } catch (e: CancellationException) {
            // An IllegalStateException too: rethrown before the general case.
            throw e
        } catch (_: IOException) {
            // The session keeps its own copy, its room taken when it opens: the device is full, as for the download.
            InstallOutcome.NO_SPACE
        } catch (_: Exception) {
            // Too many sessions, an unreadable APK, a restriction of the device: the user can do nothing of it.
            InstallOutcome.FAILED
        } finally {
            sessionId?.let {
                statuses.remove(it)
                if (!ended) abandon(it)
            }
        }
    }

    override suspend fun abandonStale(): Unit = withContext(ioContext) {
        packageInstaller.mySessions.forEach { abandon(it.sessionId) }
    }

    /** A status of the system for one of the sessions; ignored when nothing waits for it any more. */
    fun onStatus(intent: Intent) {
        statuses[intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)]?.trySend(intent)
    }

    private fun createSession(size: Long): Int {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(appContext.packageName)
            setSize(size)
        }
        return packageInstaller.createSession(params).also { statuses[it] = Channel(Channel.UNLIMITED) }
    }

    private suspend fun commit(apk: FileInputStream, size: Long, sessionId: Int) {
        packageInstaller.openSession(sessionId).use { session ->
            session.openWrite(ENTRY_NAME, 0, size).use { out ->
                copy(apk, out)
                session.fsync(out)
            }
            session.commit(statusSender(sessionId))
        }
    }

    private suspend fun copy(apk: FileInputStream, out: OutputStream) {
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = try {
                apk.read(buffer)
            } catch (e: IOException) {
                // Not a lack of room, which the other storage faults are taken for.
                throw IllegalStateException(e)
            }
            if (read < 0) return
            out.write(buffer, 0, read)
        }
    }

    // The end the system gives, or null when it asks for a confirmation without saying which.
    private suspend fun awaitEnd(inbox: Channel<Intent>, onConfirmation: (Intent) -> Unit): InstallOutcome? {
        while (true) {
            val status = inbox.receive()
            when (status.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> onConfirmation(confirmationOf(status) ?: return null)
                PackageInstaller.STATUS_SUCCESS -> return InstallOutcome.INSTALLED
                PackageInstaller.STATUS_FAILURE_ABORTED -> return InstallOutcome.CANCELLED
                PackageInstaller.STATUS_FAILURE_STORAGE -> return InstallOutcome.NO_SPACE
                else -> return InstallOutcome.FAILED
            }
        }
    }

    // The typed getParcelableExtra is API 33, and faulty there.
    @Suppress("DEPRECATION")
    private fun confirmationOf(status: Intent): Intent? = status.getParcelableExtra(Intent.EXTRA_INTENT)

    // Mutable, for the system adds its extras; hence an explicit, unexported receiver.
    private fun statusSender(sessionId: Int): IntentSender {
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(appContext, InstallStatusReceiver::class.java)
        return PendingIntent.getBroadcast(appContext, sessionId, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender
    }

    private fun abandon(sessionId: Int) {
        try {
            packageInstaller.abandonSession(sessionId)
        } catch (_: RuntimeException) {
            // Already ended by the system: nothing left to drop.
        }
    }

    private companion object {
        const val ENTRY_NAME = "qorvel.apk"
        const val BUFFER_BYTES = 64 * 1024
    }
}
