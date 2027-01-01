package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.tv.crash.CrashHandler
import io.github.zimbrel.qorvel.tv.crash.CrashReports
import io.github.zimbrel.qorvel.tv.crash.codeLines
import java.nio.file.Path
import kotlin.time.Clock

/**
 * A failure that ends a thread leaves a report in a file of the data [folder], from [install] on; then its classes and lines of code are
 * said to whoever began the app in a terminal, without the messages, which may quote an address. It is read by hand and never sent. [session] is known once the window is made: what comes before has neither a level nor a journal.
 */
internal class DesktopCrashes(private val folder: Path, private val version: String, private val clock: Clock = Clock.System) {
    @Volatile
    var session: DesktopSession? = null

    fun install() {
        // Java would say it by itself, messages included, as long as nothing else is there to hear of it.
        if (Thread.getDefaultUncaughtExceptionHandler() == null) {
            Thread.setDefaultUncaughtExceptionHandler { _, failure -> System.err.println(failure.codeLines().joinToString(System.lineSeparator())) }
        }
        CrashHandler.install(
            reports = reportsIn(folder),
            journal = { session?.journal?.lines },
            clock = clock,
            app = { version },
            level = { session?.lastRenderLevel?.value?.code },
            device = listOf("os.name", "os.version", "os.arch", "java.version").joinToString(" ") { System.getProperty(it) ?: "?" },
        )
    }

    companion object {
        fun reportsIn(folder: Path): CrashReports = CrashReports(folder.resolve("crash").toFile())
    }
}
