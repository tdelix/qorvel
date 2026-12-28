package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.ChannelLimits
import io.github.zimbrel.qorvel.core.overlay.GuideAddresses
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The addresses of guides that the site takes, against those that the app does: one that the site alone takes would have the app refuse what it publishes. */
class GuideAddressesTest {
    @Test
    fun theAppTakesAllThatTheSiteDoes() {
        assertEquals(ChannelLimits.MAX_ADDRESS_LENGTH, GuideAddresses.MAX_LENGTH)
        val parts = listOf("http", "HTTPS", "ftp", ":", "//", "/", "?", "#", "@", "a", "example.invalid", ":80", ":0", ":70000", "[", "]", "::1", "%", "%20", "%zz", "%ff", " ", "\\", "é", "&", "=", "\n", "..", "")
        val random = Random(1)
        var taken = 0
        repeat(200_000) {
            val address = (if (it % 2 == 0) "http://" else "") + List(random.nextInt(1, 9)) { parts.random(random) }.joinToString("")
            if (GuideAddresses.isOne(address)) {
                taken++
                assertTrue(isGuideAddress(address), address)
            }
        }
        assertTrue(taken > 10_000, "$taken")
    }

    @Test
    fun bothTakeTheUsualOnes() = listOf(
        "http://example.invalid/xmltv.php?username=u&password=p", "https://example.invalid:8443/guide.xml.gz", "http://192.0.2.1/epg", "https://u:p@example.invalid/a%20b?x=[1]|2", "http://example.invalid?x",
    ).forEach { assertTrue(isGuideAddress(it) && GuideAddresses.isOne(it), it) }
}
