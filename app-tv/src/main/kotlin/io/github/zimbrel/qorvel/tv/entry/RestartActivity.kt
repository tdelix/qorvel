package io.github.zimbrel.qorvel.tv.entry

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import java.io.File

/**
 * Opens the app anew, from a process of its own: it ends the former one, waits until it is gone, and only then opens the entry. What the former one
 * may still have held at a provider is closed by then, and one graph alone has the database. It draws nothing, and its process ends with it.
 */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val former = intent.getIntExtra(FORMER, 0)
        // Here, on the main thread: it takes some tens of milliseconds, during which nothing else is to happen to this screen.
        if (former > 0 && isGone(former)) startActivity(entryOf(this))
        finish()
        Process.killProcess(Process.myPid())
    }

    /** Ends the process [former], and whether it is no more. One that does not go is left alone, and the app closed: nothing opens beside it. */
    private fun isGone(former: Int): Boolean {
        Process.killProcess(former)
        // The processes of the app are those it sees there.
        val process = File("/proc/$former")
        val limit = SystemClock.elapsedRealtime() + GONE_WITHIN_MS
        while (process.exists()) {
            if (SystemClock.elapsedRealtime() > limit) return false
            SystemClock.sleep(STEP_MS)
        }
        return true
    }

    companion object {
        private const val FORMER = "former"
        private const val STEP_MS = 10L

        /** Shorter than Android waits for a screen before it says that the app does not answer. */
        private const val GONE_WITHIN_MS = 4_000L

        /** What asks for it, from a screen of the process [former]: nothing is left of the screens of that one. */
        fun after(former: Int, context: Context): Intent = Intent(context, RestartActivity::class.java)
            .putExtra(FORMER, former)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        /** The process it is in, as the manifest says, after the name of the package. */
        const val PROCESS = ":restart"
    }
}

/** The name of this process: that of the package but for the one of [RestartActivity]. */
internal fun nameOfThisProcess(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) android.app.Application.getProcessName()
    else File("/proc/self/cmdline").readText().substringBefore('\u0000')
