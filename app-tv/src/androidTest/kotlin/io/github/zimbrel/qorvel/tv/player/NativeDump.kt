package io.github.zimbrel.qorvel.tv.player

import android.os.Process
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * What the process is doing below Java, asked of the shell of the device (it may read a debuggable app): the native stack of every thread, what each waits
 * on in the kernel, and what the system logged of the process. For a diagnosis only: it says nothing when the shell refuses.
 */
internal object NativeDump {
    private const val TAG = "QorvelDiag"
    private const val LIMIT_MS = 20_000L
    private var done = false

    /** The part of the dump that tells where libVLC waits; all of it goes to the log, in pieces. Once per process; never waits more than [LIMIT_MS]. */
    fun once(why: String): String {
        synchronized(this) {
            if (done) return "(native dump given already)"
            done = true
        }
        val pid = Process.myPid()
        val script = "P=$pid; echo '== backtraces'; debuggerd -b \$P 2>&1 | head -c 400000; " +
            "echo '== kernel waits'; for t in /proc/\$P/task/*; do echo \"\$(basename \$t) \$(cat \$t/comm 2>&1) wchan=\$(cat \$t/wchan 2>&1) sys=\$(cut -c1-40 \$t/syscall 2>&1)\"; done; " +
            "echo '== log of the process'; logcat -d -t 400 --pid=\$P -v threadtime 2>&1 | grep -v 'VLC-std' | tail -n 250\nexit\n"
        val out = StringBuffer()
        // The shell is read on a thread of its own: a dump that hangs must cost the test 20 seconds, not the run.
        val reader = thread(isDaemon = true, name = "native-dump") {
            try {
                val pipes = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommandRw("sh")
                FileOutputStream(pipes[1].fileDescriptor).use { it.write(script.toByteArray()) }
                FileInputStream(pipes[0].fileDescriptor).bufferedReader().use { r ->
                    val buffer = CharArray(8192)
                    while (true) {
                        val n = r.read(buffer)
                        if (n < 0) break
                        out.append(buffer, 0, n)
                    }
                }
            } catch (e: Exception) {
                out.append("the shell does not answer: ${e.javaClass.simpleName}")
            }
        }
        reader.join(LIMIT_MS)
        val text = out.toString() + if (reader.isAlive) "\n(cut after $LIMIT_MS ms)" else ""
        Log.w(TAG, "native dump begins ($why), ${text.length} chars")
        text.chunked(3000).forEachIndexed { i, piece -> Log.w(TAG, "native dump $i: $piece") }
        return summary(text)
    }

    private fun summary(text: String): String {
        val waits = text.substringAfter("== kernel waits", "").substringBefore("== log of the process")
            .lines().filter { line -> VLC_THREAD.containsMatchIn(line) }.joinToString("\n")
        val blocks = text.substringBefore("== kernel waits").split(Regex("(?m)^(?=\")"))
            .filter { it.startsWith("\"") && (it.contains("libvlc") || it.contains("nativeStop") || VLC_THREAD.containsMatchIn(it.lineSequence().first())) }
            .joinToString("\n") { block -> block.lines().take(26).joinToString("\n") }
        return "KERNEL WAITS OF THE THREADS OF LIBVLC\n$waits\nNATIVE STACKS\n${blocks.take(9000)}"
    }

    private val VLC_THREAD = Regex("vlc|VLC|Codec|AudioTrack|opensl|aaudio|Looper", RegexOption.IGNORE_CASE)
}
