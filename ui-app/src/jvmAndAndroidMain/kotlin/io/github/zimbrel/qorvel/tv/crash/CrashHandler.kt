package io.github.zimbrel.qorvel.tv.crash

import io.github.zimbrel.qorvel.core.log.CrashReport
import io.github.zimbrel.qorvel.core.log.Journal
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Clock

/**
 * Writes a report of the failure that ends a thread, then hands it over to [previous], the handler the system had: the app dies as it
 * would have, whatever happens here. It runs once at a time, reads no file and opens no connection, and nothing it throws, an
 * [OutOfMemoryError] included, goes further than itself. Where the app outlives the thread, a failure that was written already, of the same classes at the
 * same lines, is not written again.
 *
 * @param journal the journal of the app, null while it is not made yet.
 */
class CrashHandler(
    private val reports: CrashReports,
    private val journal: () -> Journal?,
    private val clock: Clock,
    private val app: () -> String,
    private val level: () -> String?,
    private val device: String,
    private val previous: Thread.UncaughtExceptionHandler?,
) : Thread.UncaughtExceptionHandler {

    private val writing = AtomicBoolean(false)

    /** The failures written so far. Touched by whoever holds [writing] alone. */
    private val written = HashSet<List<String>>()

    /** Cleans what is written when the journal of the app is not there yet: addresses are cut down all the same. */
    private val bare = Journal({ emptySet() }, clock)

    override fun uncaughtException(thread: Thread, failure: Throwable) {
        try {
            // A failure met while this one is written is not written: it would only ask the same to the same disk.
            if (writing.compareAndSet(false, true)) {
                try {
                    write(thread, failure)
                } finally {
                    writing.set(false)
                }
            }
        } catch (_: Throwable) {
            // Nothing: the report is a courtesy, the death of the thread is not.
        } finally {
            previous?.uncaughtException(thread, failure)
        }
    }

    private fun write(thread: Thread, failure: Throwable) {
        val code = failure.codeLines()
        if (code in written) return
        val journal = journal()
        val now = clock.now()
        val text = CrashReport.render(
            failure = failure,
            thread = thread.name,
            at = now,
            app = attempt(UNKNOWN) { app() },
            level = attempt(null) { level() },
            system = device,
            journal = attempt(emptyList()) { journal?.lines().orEmpty() },
            clean = (journal ?: bare)::clean,
        )
        reports.keep(text, now.toEpochMilliseconds())
        written += code
    }

    private inline fun <T> attempt(otherwise: T, read: () -> T): T = try {
        read()
    } catch (_: Exception) {
        otherwise
    }

    companion object {
        private const val UNKNOWN = "unknown"

        /** Puts a handler in the place of the default one; one set before by this class is replaced, not stacked. */
        fun install(
            reports: CrashReports,
            journal: () -> Journal?,
            clock: Clock,
            app: () -> String,
            level: () -> String?,
            device: String,
        ) {
            val current = Thread.getDefaultUncaughtExceptionHandler()
            val former = (current as? CrashHandler)?.previous ?: current
            Thread.setDefaultUncaughtExceptionHandler(CrashHandler(reports, journal, clock, app, level, device, former))
        }
    }
}
