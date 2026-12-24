package io.github.zimbrel.qorvel.tv.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Where the two emulators find each other, on the machine that runs them (`.github/scripts/meeting.py`): each says things there under a name, once, and
 * waits for those of the other. That machine dates what is said with its own clock, so that a time between two devices is never read from the clocks of both.
 * [scene] is the test that plays, the same on both sides.
 */
internal class Meeting(private val port: Int, private val scene: String) {

    /** Says [text] under [name]. Returns when it was said, in milliseconds of the meeting. */
    suspend fun say(name: String, text: String = ""): Long = withContext(Dispatchers.IO) {
        ask(name) { requestMethod = "POST"; doOutput = true; outputStream.use { it.write(text.encodeToByteArray()) } }.at
    }

    /** What is said under [name], by either side, waited for up to [limit]. It fails at once when the other side did. */
    suspend fun hear(name: String, limit: Duration): Said = withContext(Dispatchers.IO) {
        val since = TimeSource.Monotonic.markNow()
        while (since.elapsedNow() < limit) ask("$name?wait=$WAIT_SECONDS") { }.takeIf { it.isSaid }?.let { return@withContext it }
        throw AssertionError("the other device did not say $name within $limit")
    }

    private fun ask(path: String, prepare: HttpURLConnection.() -> Unit): Said {
        val connection = URL("http://127.0.0.1:$port/$scene/$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = (WAIT_SECONDS + 20) * 1_000
            connection.prepare()
            return when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> Said(connection.inputStream.use { it.readBytes() }.decodeToString(), connection.getHeaderField("X-At-Millis").toLong(), isSaid = true)
                HttpURLConnection.HTTP_NO_CONTENT -> Said("", 0, isSaid = false)
                HttpURLConnection.HTTP_GONE -> throw AssertionError("the other device failed: what it says of it is in its own output")
                else -> throw AssertionError("the meeting answered $code to ${path.substringBefore('?')}")
            }
        } finally {
            connection.disconnect()
        }
    }

    class Said(val text: String, val at: Long, val isSaid: Boolean)

    companion object {
        /** What a side says when its test fails: whoever waits for it stops there. */
        const val FAILED = "failed"

        private const val WAIT_SECONDS = 15
    }
}
