package io.github.zimbrel.qorvel.desktop

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What is left of the failures of threads the app outlives, and what is said of them where it was begun. Fictive values only. */
class DesktopFailuresTest {
    private val folder: File = Files.createTempDirectory("desktop-failures").toFile()
    private val said = ByteArrayOutputStream()
    private val formerError = System.err
    private val former = Thread.getDefaultUncaughtExceptionHandler()

    @BeforeTest
    fun install() {
        Thread.setDefaultUncaughtExceptionHandler(null)
        System.setErr(PrintStream(said, true))
        DesktopCrashes(folder.toPath(), "0.0.15").install()
    }

    @AfterTest
    fun stop() {
        System.setErr(formerError)
        Thread.setDefaultUncaughtExceptionHandler(former)
        folder.deleteRecursively()
    }

    private fun fail(failure: Throwable, thread: String = "a thread that fails") = Thread({ throw failure }, thread).run { start(); join() }

    private fun kept() = DesktopCrashes.reportsIn(folder.toPath()).files().map { it.readText() }

    @Test
    fun theFirstFailureStaysWhateverFollowsIt() {
        fail(IllegalStateException())
        listOf(IOException(), ArithmeticException(), NoSuchElementException(), IndexOutOfBoundsException(), ClassCastException(), NumberFormatException()).forEach { fail(it) }
        val kept = kept()
        assertEquals(5, kept.size)
        assertTrue("failure: java.lang.IllegalStateException" in kept.last(), kept.last())
        assertTrue("failure: java.lang.NumberFormatException" in kept.first(), kept.first())
    }

    @Test
    fun theSameFailureIsWrittenOnce() {
        repeat(6) { fail(IllegalStateException("number $it"), thread = "thread $it") }
        assertEquals(1, kept().size)
        // The same class at another line is another failure.
        fail(IllegalStateException())
        assertEquals(2, kept().size)
    }

    @Test
    fun theTerminalIsToldTheClassesAndTheLinesAndNoMessage() {
        val address = "http://host.invalid/live/someone/1.ts"
        fail(IllegalStateException("at $address", IOException(address)), thread = "reading $address")
        val text = said.toString()
        listOf("java.lang.IllegalStateException", "caused by: java.io.IOException", "DesktopFailuresTest.kt:").forEach { assertTrue(it in text, "$it in $text") }
        listOf("host.invalid", "someone", "/live/").forEach { assertFalse(it in text, "$it in $text") }
    }
}
