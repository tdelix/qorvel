package io.github.zimbrel.qorvel.core.refresh

import kotlin.test.Test
import kotlin.test.assertEquals

/** Two hosts that may be of one provider. Fictive names only. */
class GuideHostsTest {
    @Test
    fun inDoubtTwoHostsAreOfOneProvider() {
        val shared = listOf(
            "tv.example" to "TV.Example",
            "epg.provider.example" to "line.provider.example",
            "provider.example." to "provider.example",
            "guide.example" to "192.0.2.10",
            "192.0.2.10" to "192.0.2.10",
            "[2001:db8::1]" to "2001:db8::1",
            "tv.example:8080" to "tv.example",
            "192.0.2.10:8080" to "192.0.2.10:2095",
            "[2001:db8::1]:8080" to "2001:db8::1",
        )
        val apart = listOf("guide.example" to "guide.invalid", "192.0.2.10" to "192.0.2.11", "192.0.2.10:8080" to "192.0.2.11:8080", "localhost" to "guide.example")
        shared.forEach { (one, other) -> assertEquals(true, maySharePanel(one, other), "$one $other") }
        apart.forEach { (one, other) -> assertEquals(false, maySharePanel(one, other), "$one $other") }
    }

    /** What is written as the address of an account is one, whatever its host. */
    @Test
    fun anAddressThatNamesAnAccountIsTold() {
        val told = listOf(
            "http://guide.invalid/xmltv.php",
            "http://guide.invalid/XMLTV.PHP?user=a",
            "http://guide.invalid/xmltv%2ephp",
            "http://guide.invalid/get?Username=a",
            "http://guide.invalid/get?a=b&password=c",
            "http://guide.invalid/get?%75sername%3da",
            "http://guide.invalid/to?at=http%253A%252F%252Fa.invalid%252F%253Fpassword%253Dc",
        )
        val others = listOf("http://guide.invalid/guide.xml", "http://guide.invalid/xmltv.xml.gz?days=7", "http://guide.invalid/%zz%2", "http://guide.invalid/username/password.xml")
        told.forEach { assertEquals(true, mayCarryAnAccount(it), it) }
        others.forEach { assertEquals(false, mayCarryAnAccount(it), it) }
    }
}
