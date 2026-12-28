package io.github.zimbrel.qorvel.ui

import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentLinkedQueue
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** What the effects of a scene under test resume: run by the test between two frames, on its own thread, as on a device. */
internal class SceneLoop : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        waiting += block
    }

    fun run() {
        while (true) (waiting.poll() ?: return).run()
    }
}

/** Runs each test on the main thread of the desktop, where Compose applies the changes of state: from another one, both go through the scene at once. */
internal class OnMainThread : TestRule {
    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() = guarded("$description") {
            try {
                SwingUtilities.invokeAndWait { base.evaluate() }
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        }
    }

    /** Nothing interrupts that thread: a test that goes round in circles, or that fills the memory, ends the process, and leaves in the results what it was at. */
    private fun guarded(name: String, test: () -> Unit) {
        val began = TimeSource.Monotonic.markNow()
        val guard = thread(isDaemon = true) {
            try {
                while (began.elapsedNow() < LONGEST && residentBytes() < MOST_BYTES) Thread.sleep(500)
            } catch (_: InterruptedException) {
                return@thread
            }
            val at = Thread.getAllStackTraces().entries.joinToString("\n\n") { (thread, stack) -> "${thread.name}\n" + stack.joinToString("\n") { "    $it" } }
            File("build/test-results/jvmTest/stopped.txt").apply { parentFile.mkdirs() }.writeText("$name, after ${began.elapsedNow()} with ${residentBytes() / MEGABYTE} MB\n\n$at\n")
            Runtime.getRuntime().halt(1)
        }
        try {
            test()
        } finally {
            guard.interrupt()
        }
    }

    /** What the process holds of the memory of the computer, that of the pictures included; 0 where the system does not tell. */
    private fun residentBytes(): Long = File("/proc/self/status").takeIf { it.canRead() }?.useLines { lines -> lines.firstOrNull { it.startsWith("VmRSS:") } }
        ?.filter(Char::isDigit)?.toLong()?.times(1024) ?: 0

    private companion object {
        val LONGEST = 5.minutes
        const val MEGABYTE = 1024L * 1024
        const val MOST_BYTES = 4096 * MEGABYTE
    }
}
