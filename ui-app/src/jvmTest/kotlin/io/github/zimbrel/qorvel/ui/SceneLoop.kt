package io.github.zimbrel.qorvel.ui

import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentLinkedQueue
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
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

    /**
     * Nothing interrupts that thread: a test that goes round in circles, or that fills the memory, ends the process. It says so in the log of the build, and leaves in the results what it was
     * at. The memory is first that which the test adds, as what the ones before it left is not its doing; all that the process holds is bounded too, for the machine not to be the one that ends it.
     */
    private fun guarded(name: String, test: () -> Unit) {
        val began = TimeSource.Monotonic.markNow()
        val bytesBefore = residentBytes()
        val guard = thread(isDaemon = true) {
            val bound = try {
                generateSequence { boundReached(began.elapsedNow(), bytesBefore).orEmpty() }.onEach { if (it.isEmpty()) Thread.sleep(500) }.first(String::isNotEmpty)
            } catch (_: InterruptedException) {
                return@thread
            }
            val why = "Stopped by its guard: $name: $bound; after ${began.elapsedNow()}, from ${bytesBefore / MEGABYTE} MB to ${residentBytes() / MEGABYTE} MB\n"
            // Past what Gradle puts in the place of the output of the tests, which is lost with the process.
            FileOutputStream(FileDescriptor.err).write(why.toByteArray())
            val at = Thread.getAllStackTraces().entries.joinToString("\n\n") { (thread, stack) -> "${thread.name}\n" + stack.joinToString("\n") { "    $it" } }
            File("build/test-results/jvmTest/stopped.txt").apply { parentFile.mkdirs() }.writeText("$why\n$at\n")
            Runtime.getRuntime().halt(1)
        }
        try {
            test()
        } finally {
            guard.interrupt()
        }
    }

    private fun boundReached(elapsed: Duration, bytesBefore: Long): String? {
        val held = residentBytes()
        return when {
            elapsed >= LONGEST -> "it lasted more than $LONGEST"
            held - bytesBefore >= MOST_ADDED_BYTES -> "it added more than ${MOST_ADDED_BYTES / MEGABYTE} MB"
            held >= MOST_BYTES -> "the process holds more than ${MOST_BYTES / MEGABYTE} MB, all tests taken together"
            else -> null
        }
    }

    /** What the process holds of the memory of the computer, that of the pictures included; 0 where the system does not tell. */
    private fun residentBytes(): Long = File("/proc/self/status").takeIf { it.canRead() }?.useLines { lines -> lines.firstOrNull { it.startsWith("VmRSS:") } }
        ?.filter(Char::isDigit)?.toLong()?.times(1024) ?: 0

    private companion object {
        val LONGEST = 5.minutes
        const val MEGABYTE = 1024L * 1024
        const val MOST_ADDED_BYTES = 1024 * MEGABYTE
        const val MOST_BYTES = 4096 * MEGABYTE
    }
}
