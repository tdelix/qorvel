package io.github.zimbrel.qorvel.core.log

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.time.Instant

class CrashReportTest {

    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(0)
    }

    private val journal = Journal({ listOf("fake-user", "fake-p@ss") }, clock)

    private fun report(failure: Throwable, level: String? = "light", lines: List<String> = journal.lines()) = CrashReport.render(
        failure, "main", Instant.fromEpochSeconds(86_400), "0.0.13 (130)", level, "Android 7.0 (API 24)", lines, journal::clean,
    )

    @Test
    fun theReportHoldsTheStackTheVersionAndTheLevel() {
        val text = report(IllegalStateException("boom", java.io.IOException("inner")))
        assertTrue("version: 0.0.13 (130)" in text, text)
        assertTrue("level: light" in text, text)
        assertTrue("time: 1970-01-02T00:00:00Z" in text, text)
        assertTrue("failure: java.lang.IllegalStateException" in text, text)
        assertTrue("caused by: java.io.IOException" in text, text)
        assertTrue("  at io.github.zimbrel.qorvel.core.log.CrashReportTest" in text, text)
        assertTrue("level: unknown" in report(RuntimeException(), level = null))
    }

    @Test
    fun aFailureMessageThatQuotesAStreamAddressNeverReachesTheReport() {
        val text = report(RuntimeException("cannot open http://host.invalid/live/fake-user/fake-p@ss/1.ts"))
        assertFalse("fake-user" in text || "fake-p" in text || "/live/" in text || "cannot open" in text, text)
    }

    @Test
    fun theJournalOfTheReportKeepsNoAddressNorEncodedCredential() = runTest {
        journal.add("player", "get http://u:p@host.invalid:80/live/fake-user/fake-p%40ss/1.ts")
        journal.add("sources", "next=http%3A%2F%2Fhost.invalid%2Flist.m3u")
        journal.trying(listOf("tried-name", "tried-p@ss")) { journal.add("sources", "tried-name tried-p%40ss") }
        val text = report(RuntimeException())
        assertTrue("http://host.invalid:80" in text, text)
        assertFalse("fake-user" in text || "fake-p" in text || "/live/" in text || "list.m3u" in text, text)
        assertFalse("tried-name" in text || "tried-p" in text, text)
    }

    @Test
    fun theJournalLinesGivenAsTheyAreAreCleanedAgain() {
        val text = report(RuntimeException(), lines = listOf("raw https://host.invalid/get.php?password=fake-p%40ss"))
        assertFalse("get.php" in text || "fake-p" in text, text)
    }

    @Test
    fun theReportIsBoundedAndKeepsTheNewestJournalLines() {
        val many = (1..500).map { "line-$it " + "y".repeat(200) }
        val text = report(StackOverflowError(), lines = many)
        assertTrue(text.length <= CrashReport.MAX_CHARS, text.length.toString())
        assertTrue("line-500 " in text)
        assertFalse("line-1 " in text)
    }

    @Test
    fun aChainOfCausesThatLoopsEndsAndTheStackIsCut() {
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)
        val deep = (1..200).fold(null as Throwable?) { cause, _ -> RuntimeException(cause) }
        assertEquals(2, report(b).lines().count { it.startsWith("failure: ") || it.startsWith("caused by: ") })
        val text = report(deep!!)
        val named = text.lines().count { it.startsWith("failure: ") || it.startsWith("caused by: ") }
        // The frames of the first ones may use the room of the last ones: the chain is cut, never longer than the bound.
        assertTrue(named in 2..CrashReport.MAX_CAUSES, named.toString())
        assertTrue(text.length <= CrashReport.MAX_CHARS)
    }
}
