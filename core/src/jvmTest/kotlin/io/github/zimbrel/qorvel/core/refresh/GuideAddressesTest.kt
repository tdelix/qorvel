package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.ChannelLimits
import io.github.zimbrel.qorvel.core.overlay.GuideAddresses
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The addresses of guides that the site takes, against those that the app does: what one alone takes would have the other refuse all that is published with it. */
class GuideAddressesTest {
    @Test
    fun bothTakeTheSameOnes() {
        assertEquals(ChannelLimits.MAX_ADDRESS_LENGTH, GuideAddresses.MAX_LENGTH)
        val parts = listOf(
            "http", "HTTPS", "ftp", ":", "//", "/", "?", "#", "@", "a", "example.invalid", ":80", ":0", ":70000", ":+8", ":-1", "[", "]", "::1", "%", "%20", "%zz", "%2", "%ff", " ", "\t", "\u00a0", "\u0001",
            "\\", "é", "&", "=", "+", "\n", "..", "",
        )
        val random = Random(1)
        var taken = 0
        val differing = LinkedHashSet<String>()
        repeat(400_000) {
            val address = listOf("", "http://", "https://u:p@example.invalid/", "http://example.invalid?")[it % 4] + List(random.nextInt(1, 9)) { parts.random(random) }.joinToString("")
            val isTaken = isGuideAddress(address)
            if (isTaken) taken++
            if (GuideAddresses.isOne(address) != isTaken && differing.size < 40) differing += "app=$isTaken $address"
        }
        assertEquals(emptySet<String>(), differing)
        assertTrue(taken > 10_000, "$taken")
    }

    @Test
    fun theUsualOnesAndThoseThatPeopleMistype() = listOf(
        "http://example.invalid/xmltv.php?username=u&password=p", "https://example.invalid:8443/guide.xml.gz", "http://192.0.2.1/epg", "https://u:p@example.invalid/a%20b?x=[1]|2", "http://example.invalid?x",
        "http://user@mail.invalid:p@example.invalid/epg", "http://example.invalid/100%/guide.xml", "http://example.invalid/%zz",
    ).forEach { assertTrue(isGuideAddress(it) && GuideAddresses.isOne(it), it) }
}
