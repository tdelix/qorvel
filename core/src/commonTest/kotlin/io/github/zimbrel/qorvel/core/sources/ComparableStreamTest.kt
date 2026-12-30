package io.github.zimbrel.qorvel.core.sources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Fictive values only. */
class ComparableStreamTest {

    private fun assertSame(one: String, other: String) = assertEquals(assertNotNull(comparableStream(one), one), comparableStream(other), "$one, $other")

    private fun assertOther(one: String, other: String) = assertNotEquals(assertNotNull(comparableStream(one), one), comparableStream(other), "$one, $other")

    @Test
    fun theSameStreamIsFoundWhateverCarriesTheAccount() {
        assertSame("http://s.invalid/live/one.m3u8?token=a", "https://S.invalid/live/one.m3u8?token=b")
        assertSame("http://user:one@s.invalid/12.ts", "http://user:two@s.invalid/12.ts")
        assertSame("http://s.invalid/play?id=12&Token=a&expires=1", "http://s.invalid/play?expires=2&id=12")
        assertSame("http://s.invalid/play?b=1&a=2", "http://s.invalid/play?a=2&b=1")
        assertSame("http://s.invalid/12.ts#one", " http://s.invalid/12.ts ")
        assertSame("udp://@239.0.0.1:1234", "udp://239.0.0.1:1234")
    }

    @Test
    fun anotherStreamIsAnother() {
        assertOther("http://s.invalid/fictive-user/fictive-pass/12.ts", "http://s.invalid/fictive-user/fictive-pass/13.ts")
        assertOther("http://s.invalid/play?id=12", "http://s.invalid/play?id=13")
        assertOther("http://s.invalid/12.ts", "http://s.invalid:8080/12.ts")
        assertOther("http://s.invalid/One.ts", "http://s.invalid/one.ts")
        assertOther("udp://239.0.0.1:1234", "udp://239.0.0.2:1234")
    }

    /** The token alone tells the channel there: without it, all of them would be one. */
    @Test
    fun anAddressWithNothingElseThanAnAccountNamesNoStream() {
        assertNull(comparableStream("http://s.invalid/play.php?token=a"))
        assertNull(comparableStream("http://s.invalid/play?token=a"))
        assertNull(comparableStream("http://s.invalid/?username=a&password=b"))
        assertNull(comparableStream("s.invalid/12.ts"))
        assertNull(comparableStream(""))
    }
}
