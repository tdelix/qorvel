package io.github.zimbrel.qorvel.core.secret

import kotlin.test.Test
import kotlin.test.assertEquals

class SecretRedactorTest {

    private fun redactor(vararg secrets: String) = SecretRedactor { secrets.toList() }

    @Test
    fun everyOccurrenceOfEachKnownSecretIsReplaced() {
        val redactor = redactor("fake-user", "fake-pass", "00:1A:79:00:00:01")
        assertEquals(
            "login *** / *** from ***, again ***",
            redactor.redact("login fake-user / fake-pass from 00:1A:79:00:00:01, again fake-user"),
        )
    }

    @Test
    fun fullM3uAddressIsOneTokenEvenWhenItContainsAnotherSecret() {
        val address = "http://list.invalid/get.php?username=fake-user&password=fake-pass&type=m3u"
        val redactor = redactor("fake-user", address)
        assertEquals("loading *** failed", redactor.redact("loading $address failed"))
    }

    @Test
    fun xtreamPathSegmentsAreMaskedWhenTheyAreQorveLalues() {
        val redactor = redactor("fake-user", "fake-pass")
        assertEquals(
            "http://host.invalid/live/***/***/1.ts",
            redactor.redact("http://host.invalid/live/fake-user/fake-pass/1.ts"),
        )
    }

    @Test
    fun xtreamPathIsLeftIntactWhenItsSegmentsAreNotQorveLalues() {
        val redactor = redactor("other-user", "other-pass")
        val url = "http://host.invalid/live/fake-user/fake-pass/1.ts"
        assertEquals(url, redactor.redact(url))
    }

    @Test
    fun shortSecretIsMaskedOnlyAsAWholeSegment() {
        val redactor = redactor("ab")
        assertEquals("/live/***/x", redactor.redact("/live/ab/x"))
        assertEquals("?u=***&p=1", redactor.redact("?u=ab&p=1"))
        assertEquals("user ***", redactor.redact("user ab"))
        assertEquals("tableau abc", redactor.redact("tableau abc"))
    }

    @Test
    fun emptySecretOrMessageWithoutSecretChangesNothing() {
        assertEquals("nothing to hide", redactor("").redact("nothing to hide"))
        assertEquals("nothing to hide", redactor("fake-pass").redact("nothing to hide"))
    }

    @Test
    fun shortSecretNextToPunctuationIsMasked() {
        val redactor = redactor("ab")
        assertEquals("{\"p\":\"***\"}", redactor.redact("{\"p\":\"ab\"}"))
        assertEquals("user ***.", redactor.redact("user ab."))
        assertEquals("(***) [***] x-***|", redactor.redact("(ab) [ab] x-ab|"))
        assertEquals("ab1 xab", redactor.redact("ab1 xab"))
    }

    @Test
    fun overlappingSecretsLeaveNoClearRemainder() {
        val redactor = redactor("fake-user", "user-pass")
        assertEquals("login ***", redactor.redact("login fake-user-pass"))
    }

    @Test
    fun secretIsMaskedWhateverItsCase() {
        val redactor = redactor("00:1A:79:00:00:0B")
        assertEquals("mac ***", redactor.redact("mac 00:1a:79:00:00:0b"))
    }

    @Test
    fun aSecretWrittenPercentEncodedIsMaskedWhateverTheCaseOfItsHex() {
        val redactor = redactor("fake-p@ss")
        assertEquals("pass=*** ok", redactor.redact("pass=fake-p%40ss ok"))
        assertEquals("pass=*** ok", redactor.redact("pass=%66ake-p%40ss ok"))
        assertEquals("a=*** b=***", redactor.redact("a=fake-p%40ss b=fake%2Dp%40SS"))
    }

    @Test
    fun anEncodedSecretWithNonAsciiAndSpaceCharactersIsMasked() {
        val redactor = redactor("fake pàss")
        assertEquals("p=***", redactor.redact("p=fake%20p%C3%A0ss"))
        assertEquals("p=***", redactor.redact("p=fake+p%c3%a0ss"))
    }

    @Test
    fun anEncodedAddressKeepsTheTextAroundTheMaskedRun() {
        val redactor = redactor("fake-user", "fake-p@ss")
        assertEquals(
            "http://host.invalid/live/***/***/1.ts?x=1",
            redactor.redact("http://host.invalid/live/fake-user/fake-p%40ss/1.ts?x=1"),
        )
    }

    @Test
    fun anEscapeThatIsNoSecretNorWellFormedLeavesTheMessageAlone() {
        val redactor = redactor("fake-p@ss")
        assertEquals("50% of 100%4 and %zz and %", redactor.redact("50% of 100%4 and %zz and %"))
        assertEquals("a%40b", redactor.redact("a%40b"))
    }

    @Test
    fun aShortSecretStaysBoundToWholeSegmentsInTheEncodedView() {
        val redactor = redactor("a@")
        assertEquals("tableau%40", redactor.redact("tableau%40"))
        assertEquals("x=***&", redactor.redact("x=a%40&"))
    }
}
