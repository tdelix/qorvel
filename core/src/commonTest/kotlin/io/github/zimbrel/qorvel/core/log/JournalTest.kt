package io.github.zimbrel.qorvel.core.log

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.time.Instant

class JournalTest {

    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(0)
    }

    private fun journal(vararg secrets: String) = Journal({ secrets.toList() }, clock)

    private fun Journal.said(): String = lines().joinToString("\n")

    @Test
    fun aStreamAddressNeverEntersTheJournalOnlyItsHost() {
        val journal = journal()
        journal.add("player", "opening http://user:fake-pass@host.invalid:8080/live/fake-user/fake-pass/1.ts?token=abc#x failed")
        val said = journal.said()
        assertTrue("http://host.invalid:8080" in said, said)
        assertFalse("fake-user" in said || "fake-pass" in said || "/live/" in said || "token" in said || "1.ts" in said, said)
    }

    @Test
    fun aListAddressOfAnotherSchemeIsCutDownToo() {
        val journal = journal()
        journal.add("list", "got https://lists.invalid/get.php?username=fake-user&password=fake-pass&type=m3u and rtsp://cam.invalid/stream1")
        val said = journal.said()
        assertTrue("https://lists.invalid" in said && "rtsp://cam.invalid" in said, said)
        assertFalse("get.php" in said || "fake-user" in said || "fake-pass" in said || "stream1" in said, said)
    }

    @Test
    fun anAddressThatIsItselfPercentEncodedIsReplacedWhole() {
        val journal = journal()
        journal.add("player", "redirect=http%3A%2F%2Fhost.invalid%2Flive%2Ffake-user%2Ffake-pass%2F1.ts end")
        val said = journal.said()
        assertFalse("fake-user" in said || "fake-pass" in said || "host.invalid" in said, said)
        assertTrue("<address> end" in said, said)
    }

    @Test
    fun aPasswordPercentEncodedForTheAddressIsMaskedNotOnlyItsPlainForm() {
        val journal = journal("fake-p@ss")
        journal.add("sources", "login fake-p@ss then query pass=fake-p%40ss and pass=fake-p%40SS")
        val said = journal.said()
        assertFalse("fake-p" in said, said)
        assertTrue(said.endsWith("login *** then query pass=*** and pass=***"), said)
    }

    @Test
    fun aCredentialBeingTriedIsMaskedBeforeItIsInTheVaultAndKnownOnlyWhileTried() = runTest {
        val journal = journal()
        journal.trying(listOf("fake-user", "fake-p@ss")) {
            journal.add("sources", "trying fake-user / fake-p@ss / fake-p%40ss")
        }
        journal.add("sources", "after: fake-user")
        assertEquals(
            listOf("1970-01-01T00:00:00Z sources trying *** / *** / ***", "1970-01-01T00:00:00Z sources after: fake-user"),
            journal.lines(),
        )
    }

    @Test
    fun aCredentialTriedThatFailsIsForgottenAndTheTrialsOverlapWithoutLosingOneAnother() = runTest {
        val journal = journal()
        runCatching {
            journal.trying(listOf("fake-one")) { error("closed") }
        }
        journal.trying(listOf("fake-two")) {
            journal.trying(listOf("fake-three")) { journal.add("t", "fake-two fake-three") }
            journal.add("t", "fake-two fake-three fake-one")
        }
        assertEquals(
            listOf("1970-01-01T00:00:00Z t *** ***", "1970-01-01T00:00:00Z t *** fake-three fake-one"),
            journal.lines(),
        )
    }

    @Test
    fun aLineIsOneLineOfBoundedLengthAndTheJournalKeepsTheLastOnes() {
        val journal = journal()
        journal.add("a b!", "first\nsecond\r\nthird fourth " + "x".repeat(1000))
        assertEquals(1, journal.lines().size)
        val line = journal.lines().single()
        assertFalse('\n' in line || '\r' in line || ' ' in line)
        assertTrue(line.startsWith("1970-01-01T00:00:00Z ab first second"), line)
        assertTrue(line.length <= Journal.MAX_LINE + 40, line.length.toString())
        repeat(Journal.CAPACITY + 50) { journal.add("n", "line $it") }
        assertEquals(Journal.CAPACITY, journal.lines().size)
        assertTrue(journal.lines().last().endsWith("line ${Journal.CAPACITY + 49}"))
    }
}
