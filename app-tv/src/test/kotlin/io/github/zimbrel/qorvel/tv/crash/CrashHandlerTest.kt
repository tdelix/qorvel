package io.github.zimbrel.qorvel.tv.crash

import io.github.zimbrel.qorvel.core.log.Journal
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.time.Clock
import kotlin.time.Instant

class CrashHandlerTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(86_400)
    }

    private val journal = Journal({ listOf("fake-user", "fake-p@ss") }, clock)

    private val handedOver = mutableListOf<Pair<Thread, Throwable>>()
    private val system = Thread.UncaughtExceptionHandler { thread, failure -> handedOver += thread to failure }

    private val reports get() = CrashReports(File(temporary.root, "crash"))

    private var formerDefault: Thread.UncaughtExceptionHandler? = null

    @Before
    fun rememberTheDefault() {
        formerDefault = Thread.getDefaultUncaughtExceptionHandler()
    }

    @After
    fun putTheDefaultBack() = Thread.setDefaultUncaughtExceptionHandler(formerDefault)

    private fun handler(
        reports: CrashReports = this.reports,
        journal: () -> Journal? = { this.journal },
        app: () -> String = { "0.0.13 (130)" },
        level: () -> String? = { "standard" },
    ) = CrashHandler(reports, journal, clock, app, level, "Android 7.0 (API 24)", system)

    @Test
    fun aCrashWritesAReportThenHandsOverToTheHandlerOfTheSystem() {
        val failure = IllegalStateException("boom")

        handler().uncaughtException(Thread.currentThread(), failure)

        val text = reports.files().single().readText()
        assertTrue(text, "version: 0.0.13 (130)" in text && "level: standard" in text && "java.lang.IllegalStateException" in text)
        assertEquals(1, handedOver.size)
        assertSame(failure, handedOver.single().second)
        assertSame(Thread.currentThread(), handedOver.single().first)
    }

    @Test
    fun theReportHoldsNoAddressNorCredentialNorOnesBeingTried() = runBlocking<Unit> {
        journal.add("player", "open http://user:fake-p%40ss@host.invalid/live/fake-user/fake-p%40ss/1.ts")
        journal.add("sources", "back=https%3A%2F%2Fhost.invalid%2Fget.php%3Fusername%3Dfake-user")
        journal.trying(listOf("tried-user", "tried-p@ss")) {
            journal.add("sources", "login tried-user tried-p%40ss")
            handler().uncaughtException(Thread.currentThread(), RuntimeException("login tried-user at http://host.invalid/x?p=tried-p@ss"))
        }

        val text = reports.files().single().readText()
        assertTrue(text, "http://host.invalid" in text)
        listOf("fake-user", "fake-p", "tried-user", "tried-p", "/live/", "get.php", "/x?").forEach { assertFalse("$it in $text", it in text) }
    }

    @Test
    fun aFolderThatCannotBeWrittenStillHandsOver() {
        val blocked = CrashReports(File(temporary.newFile("blocked"), "crash"))

        handler(reports = blocked).uncaughtException(Thread.currentThread(), RuntimeException())

        assertEquals(1, handedOver.size)
    }

    @Test
    fun whateverTheReadsOfTheReportThrowTheSystemHandlerIsStillGivenTheFailure() {
        val failure = RuntimeException("x")
        val boom = { throw OutOfMemoryError("no room") }

        handler(app = { boom() }, level = { boom() }, journal = { boom() }).uncaughtException(Thread.currentThread(), failure)
        assertEquals(1, handedOver.size)
        assertSame(failure, handedOver.single().second)
    }

    @Test
    fun aFailureThatComesWhileTheReportIsWrittenIsHandedOverButNotWrittenAgain() {
        val asked = AtomicInteger()
        lateinit var handler: CrashHandler
        handler = handler(app = {
            // A crash in the very handler, met on the same thread.
            if (asked.incrementAndGet() == 1) handler.uncaughtException(Thread.currentThread(), RuntimeException("second"))
            "0.0.13 (130)"
        })

        handler.uncaughtException(Thread.currentThread(), RuntimeException("first"))

        assertEquals(1, asked.get())
        assertEquals(1, reports.files().size)
        assertEquals(listOf("second", "first"), handedOver.map { it.second.message })
    }

    @Test
    fun withoutAJournalYetTheReportStillHasTheStackAndNoAddress() {
        handler(journal = { null }).uncaughtException(Thread.currentThread(), RuntimeException("see http://host.invalid/live/u/p/1.ts"))

        val text = reports.files().single().readText()
        assertTrue(text, "failure: java.lang.RuntimeException" in text)
        assertFalse(text, "/live/" in text)
    }

    @Test
    fun installingTwiceDoesNotStackTheHandlers() {
        Thread.setDefaultUncaughtExceptionHandler(system)
        repeat(2) { CrashHandler.install(reports, { journal }, clock, { "v" }, { null }, "d") }

        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), RuntimeException())

        assertEquals(1, handedOver.size)
        assertEquals(1, reports.files().size)
    }
}
