package io.github.zimbrel.qorvel.tv.update

import android.content.IntentSender
import android.content.pm.PackageInstaller
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/** What the shadows below saw; Robolectric's own keep neither the bytes nor the status receiver. */
internal object RecordingSessions {
    class Session(val mode: Int, val packageName: String?) {
        val bytes = ByteArrayOutputStream()
        var announcedSize = -1L
        var streamOpen = false
        var closed = false
        var receiver: IntentSender? = null
        var abandoned = false
    }

    val sessions = linkedMapOf<Int, Session>()
    var failCreation: Exception? = null
    var failWrite: IOException? = null
    var failCommit: Exception? = null

    val last: Int get() = sessions.keys.last()

    fun reset() {
        sessions.clear()
        failCreation = null
        failWrite = null
        failCommit = null
    }
}

@Implements(PackageInstaller::class)
class RecordingPackageInstaller {
    @Implementation
    protected fun createSession(params: PackageInstaller.SessionParams): Int {
        RecordingSessions.failCreation?.let { throw it }
        val id = RecordingSessions.sessions.size + 1
        RecordingSessions.sessions[id] = RecordingSessions.Session(
            ReflectionHelpers.getField(params, "mode"),
            ReflectionHelpers.getField(params, "appPackageName"),
        )
        return id
    }

    @Implementation
    protected fun openSession(sessionId: Int): PackageInstaller.Session {
        val session = Shadow.newInstanceOf(PackageInstaller.Session::class.java)
        Shadow.extract<RecordingSession>(session).record = RecordingSessions.sessions.getValue(sessionId)
        return session
    }

    @Implementation
    protected fun abandonSession(sessionId: Int) {
        RecordingSessions.sessions.getValue(sessionId).abandoned = true
    }

    @Implementation
    protected fun getMySessions(): List<PackageInstaller.SessionInfo> = RecordingSessions.sessions.keys.map { id ->
        Shadow.newInstanceOf(PackageInstaller.SessionInfo::class.java).also { ReflectionHelpers.setField(it, "sessionId", id) }
    }
}

@Implements(PackageInstaller.Session::class)
class RecordingSession {
    internal lateinit var record: RecordingSessions.Session

    @Implementation
    protected fun openWrite(name: String, offsetBytes: Long, lengthBytes: Long): OutputStream {
        record.announcedSize = lengthBytes
        record.streamOpen = true
        return object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                RecordingSessions.failWrite?.let { throw it }
                record.bytes.write(b, off, len)
            }

            override fun close() {
                record.streamOpen = false
            }
        }
    }

    @Implementation
    protected fun fsync(out: OutputStream) = Unit

    @Implementation
    protected fun commit(statusReceiver: IntentSender) {
        // The system refuses a commit while a stream is open.
        if (record.streamOpen) throw SecurityException("Files still open")
        RecordingSessions.failCommit?.let { throw it }
        record.receiver = statusReceiver
    }

    @Implementation
    protected fun close() {
        record.closed = true
    }
}
