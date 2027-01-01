package io.github.zimbrel.qorvel.tv.crash

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.work.endOf
import io.github.zimbrel.qorvel.ui.AppJournal
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.orElse
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** What the report of a crash of the phone, the tablet or the PC never holds, whatever failed and whatever the app said before. Fictive values only. */
class CrashMaskingTest {
    private val folder: File = Files.createTempDirectory("crash-masking").toFile()
    private val told = CopyOnWriteArrayList<String>()
    private val journal = AppJournal(Clock.System) { told += it }
    private val reports = CrashReports(folder)
    private val app = lazy { TestAppData(journal = journal) }

    @AfterTest
    fun stop() {
        if (app.isInitialized()) app.value.close()
        folder.deleteRecursively()
    }

    /** The report of [failure], met on [thread], as the handler of the app writes it. */
    private fun reportOf(failure: Throwable, thread: String = "main"): String {
        val handler = CrashHandler(reports, { journal.lines }, Clock.System, { "0.0.1" }, { "standard" }, "a device", previous = null)
        handler.uncaughtException(Thread({}, thread), failure)
        return reports.files().first().readText().also { assertTrue("failure: ${failure.javaClass.name}" in it, it) }
    }

    private fun assertHoldsNone(report: String, vararg values: String) = values.forEach { assertFalse(it in report, "$it in $report") }

    /** What the message of a failure quotes, and that of its cause. */
    private fun quoting(what: String) = IllegalStateException(what, IOException(what)).apply { addSuppressed(IOException(what)) }

    /**
     * The report of a failure that quotes [what], after the app met it where it goes on without what it asked for, and as it refreshed: the lines it writes of
     * itself then are in the report too. Nothing there tells [what] from any other word.
     */
    private fun reportQuoting(what: String): String {
        runBlocking {
            orElse(journal::warn, "channel list", Unit) { throw quoting(what) }
            endOf(warn = journal::warn) { throw quoting(what) }
        }
        val report = reportOf(quoting(what))
        listOf("channel list failed: IllegalStateException", "not refreshed: IllegalStateException", "caused by: java.io.IOException").forEach { assertTrue(it in report, "$it in $report") }
        told.forEach { assertHoldsNone(it, what) }
        return report
    }

    @Test
    fun noAddressOfASource() {
        journal.warn("list not read: http://host.invalid/get.php?username=someone&type=m3u")
        journal.warn("back=https%3A%2F%2Fhost.invalid%2Flive%2Fsomeone%2F1.ts")
        val report = reportOf(quoting("http://host.invalid/live/someone/1.ts"), thread = "OkHttp http://host.invalid/live/someone/1.ts")
        assertTrue("list not read" in report, report)
        assertHoldsNone(report, "get.php", "/live/", "someone", "%2Flive")
    }

    /** As they are stored, and as an address writes them. */
    @Test
    fun noUserNorPasswordOfASource() {
        runBlocking { app.value.data.sources.await().add("Panel", SourceAddress("host.invalid"), SourceSecrets.Xtream("fake-user", "fake p@ss")) }
        journal.warn("refused: fake-user, fake p@ss, fake%20p%40ss")
        val report = reportOf(quoting("login fake-user fake p@ss"), thread = "login fake-user")
        assertTrue("refused:" in report, report)
        assertHoldsNone(report, "fake-user", "fake p@ss", "fake%20p%40ss")
    }

    /** They are no value of the vault yet, and may never be: the app fails as it tries them. */
    @Test
    fun noUserNorPasswordBeingTyped() {
        var during: String? = null
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (during == null) {
                    journal.warn("refused: typed-user, typed p@ss, typed%20p%40ss")
                    during = reportOf(quoting("login typed-user"), thread = "login typed-user")
                }
                return MockResponse.Builder().code(403).build()
            }
        }
        server.start()
        try {
            val flow = app.value.data.sourceFlow
            flow.start("")
            await("the form") { (flow.state.value as? SourceState.Editing)?.progress == null && flow.state.value is SourceState.Editing }
            val form = (flow.state.value as SourceState.Editing).form
            form.choose(SourceType.XTREAM)
            form[SourceField.SERVER].setTextAndPlaceCursorAtEnd(server.url("/").toString())
            form[SourceField.USERNAME].setTextAndPlaceCursorAtEnd("typed-user")
            form[SourceField.PASSWORD].setTextAndPlaceCursorAtEnd("typed p@ss")
            flow.submit()
            await("they are tried") { during != null }
        } finally {
            server.close()
        }
        assertTrue("refused:" in during!!, during)
        assertHoldsNone(during!!, "typed-user", "typed p@ss", "typed%20p%40ss")
    }

    @Test
    fun noNameOfAChannel() = assertHoldsNone(reportQuoting("nothing plays on Azur Première"), "Azur Première")

    @Test
    fun noNameOfAProfile() = assertHoldsNone(reportQuoting("no profile Capucine"), "Capucine")

    @Test
    fun noWordOfTheVault() = assertHoldsNone(reportQuoting("not a word: abandon ability able about above"), "abandon", "ability", "above")

    @Test
    fun noKeyOfTheVault() = assertHoldsNone(reportQuoting("key 9f86d081884c7d659a2feaa0c55ad015"), "9f86d081")

    /** What the app says of itself is told where it always was, as well. */
    @Test
    fun whatTheAppSaidIsInTheReportAndStillTold() {
        journal.warn("the guide could not be read: IOException")
        assertTrue("the guide could not be read: IOException" in reportOf(RuntimeException()))
        assertEquals(listOf("the guide could not be read: IOException"), told.toList())
    }

    private fun await(what: String, condition: () -> Boolean) {
        val since = TimeSource.Monotonic.markNow()
        while (!condition()) {
            check(since.elapsedNow() < 30.seconds) { "never: $what" }
            Thread.sleep(10)
        }
    }
}
