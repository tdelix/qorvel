package io.github.zimbrel.qorvel.core.log

import java.util.Collections
import java.util.IdentityHashMap
import kotlin.time.Instant

/**
 * The text of a crash report: when, which version, which render level, the stack of each failure of the chain, and the last lines of
 * the [Journal]. Written to a file of the app and read by hand: nothing here is ever sent.
 *
 * A failure is named by its class and its frames, never by its message, which may quote an address or an answer and with them the
 * account. Whatever the caller gave, [render] passes the whole text through [clean] and bounds it to [MAX_CHARS].
 */
object CrashReport {
    const val MAX_CHARS = 24_000
    const val MAX_CAUSES = 6
    const val MAX_FRAMES = 40

    /**
     * @param app version of the app, as the about screen says it.
     * @param level the render level in use, or null when it was not read yet.
     * @param system what is known of the device that cannot hold an identifier: the Android version, the model class.
     * @param clean masks what must not be written, one line at a time.
     */
    fun render(
        failure: Throwable,
        thread: String,
        at: Instant,
        app: String,
        level: String?,
        system: String,
        journal: List<String>,
        clean: (String) -> String,
    ): String {
        val out = StringBuilder()
        fun line(text: String) {
            out.append(clean(text)).append('\n')
        }
        line("QorveL crash report")
        line("time: $at")
        line("version: $app")
        line("level: ${level ?: "unknown"}")
        line("system: $system")
        line("thread: $thread")
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = failure
        var depth = 0
        while (current != null && seen.add(current) && depth < MAX_CAUSES) {
            line((if (depth == 0) "failure: " else "caused by: ") + current.javaClass.name)
            val frames = current.stackTrace
            frames.take(MAX_FRAMES).forEach { line("  at $it") }
            if (frames.size > MAX_FRAMES) line("  … ${frames.size - MAX_FRAMES} more")
            current = current.cause
            depth++
        }
        if (out.length > HEAD_CHARS) out.setLength(HEAD_CHARS - TRUNCATED.length).also { out.append(TRUNCATED) }
        // The last lines are the ones that matter: the oldest are left out when the budget is spent.
        val lines = journal.map { "  " + clean(it) + "\n" }
        var room = MAX_CHARS - out.length - JOURNAL_TITLE_CHARS
        val kept = lines.takeLastWhile { room -= it.length; room >= 0 }
        line("journal (${kept.size} of ${journal.size} lines):")
        kept.forEach { out.append(it) }
        return out.toString()
    }

    private const val HEAD_CHARS = 12_000
    private const val JOURNAL_TITLE_CHARS = 64
    private const val TRUNCATED = "\n… cut\n"
}
