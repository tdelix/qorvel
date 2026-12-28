package io.github.zimbrel.qorvel.desktop

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import org.junit.Assume

/** The sleep of the computer, told by a bus of the test's own or by the clock alone. */
class ComputerSleepTest {
    private val told = CopyOnWriteArrayList<String>()
    private val processes = mutableListOf<Process>()
    private var sleep: ComputerSleep? = null

    @Volatile
    private var slept = Duration.ZERO
    private val clock = object : Clock {
        override fun now(): Instant = Clock.System.now() + slept
    }

    @AfterTest
    fun stop() {
        sleep?.close()
        processes.forEach { it.destroyForcibly() }
    }

    private fun follow(bus: String, manager: String? = "org.freedesktop.login1") = ComputerSleep({ Thread.sleep(200); told += "sleeps" }, { told += "wakes" }, clock, bus, manager).also { sleep = it }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val since = TimeSource.Monotonic.markNow()
        while (!condition()) {
            if (since.elapsedNow() > 15.seconds) throw AssertionError("never: $what; told $told")
            Thread.sleep(20)
        }
    }

    private fun run(vararg command: String) = ProcessBuilder(*command).redirectErrorStream(true).start().also { processes += it }

    /** The address of a bus that this test alone uses; the test is skipped where one cannot be had, or without these [others]. */
    private fun bus(vararg others: String): String {
        val missing = (listOf("dbus-daemon", "dbus-send") + others).filter { name -> System.getenv("PATH").split(File.pathSeparator).none { File(it, name).canExecute() } }
        Assume.assumeTrue("not here: $missing", missing.isEmpty())
        Assume.assumeTrue("no GIO here", runCatching { com.sun.jna.NativeLibrary.getInstance("libgio-2.0.so.0") }.isSuccess)
        return run("dbus-daemon", "--session", "--nofork", "--print-address").inputStream.bufferedReader().readLine()
    }

    private fun say(bus: String, sleeps: Boolean) = assertTrue(
        run("dbus-send", "--bus=$bus", "--type=signal", "/org/freedesktop/login1", "org.freedesktop.login1.Manager.PrepareForSleep", "boolean:$sleeps").waitFor(10, TimeUnit.SECONDS),
    )

    @Test
    fun withoutASessionManagerTheClockSaysThatTheComputerSlept() {
        follow("unix:path=/nonexistent/bus")
        Thread.sleep(1_500)
        assertEquals(emptyList(), told)
        slept = 2.hours
        waitFor("it is known") { told.size == 2 }
        Thread.sleep(1_500)
        assertEquals(listOf("sleeps", "wakes"), told, "once")
    }

    @Test
    fun theBusSaysItBeforeAndAfterAndTheClockNothingMore() {
        val bus = bus()
        val its = follow(bus, manager = null)
        waitFor("it hears") { told.isNotEmpty() || true.also { say(bus, sleeps = true); Thread.sleep(500) } && told.isNotEmpty() }
        assertEquals(listOf("sleeps"), told)
        assertFalse(its.isAwaited)
        slept = 10.minutes
        Thread.sleep(1_500)
        assertEquals(listOf("sleeps"), told)
        say(bus, sleeps = false)
        waitFor("it wakes") { told.size == 2 }
        Thread.sleep(1_500)
        assertEquals(listOf("sleeps", "wakes"), told)
    }

    /** One that waits for whoever asked it to. */
    @Test
    fun theSessionManagerWaitsUntilTheStreamIsClosed() {
        val bus = bus("python3")
        Assume.assumeTrue("no GIO for Python here", run("python3", "-c", "import gi").waitFor() == 0)
        val script = File(checkNotNull(javaClass.getResource("/session-manager.py")).toURI()).path
        val manager = run("python3", script, bus)
        val said = manager.inputStream.bufferedReader()
        val asks = manager.outputStream.bufferedWriter()
        assertEquals("ready", said.readLine())
        val its = follow(bus)
        waitFor("it is awaited") { its.isAwaited }
        assertEquals("held sleep delay", said.readLine())
        repeat(2) {
            asks.write("sleep\n")
            asks.flush()
            assertEquals("let go", said.readLine())
            assertEquals("sleeps", told.lastOrNull(), "closed before")
            asks.write("wake\n")
            asks.flush()
            assertEquals("held sleep delay", said.readLine(), "for the next time")
        }
        assertEquals(listOf("sleeps", "wakes", "sleeps", "wakes"), told)
        its.close()
        assertEquals("let go", said.readLine())
    }
}
