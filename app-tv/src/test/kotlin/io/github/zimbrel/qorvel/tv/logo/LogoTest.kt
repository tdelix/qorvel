package io.github.zimbrel.qorvel.tv.logo

import io.github.zimbrel.qorvel.core.db.ChannelLimits
import org.junit.Assert.assertEquals
import org.junit.Test

/** The address of a logo as a user types it. Fictive addresses only. */
class LogoTest {

    @Test
    fun aTypedAddressIsCompletedAndAnythingElseRefused() {
        val cases = mapOf(
            " https://logos.invalid/a.png " to "https://logos.invalid/a.png",
            "Http://logos.invalid/a.png" to "http://logos.invalid/a.png",
            "logos.invalid/a b.png" to "http://logos.invalid/a%20b.png",
            "nas:8080/a.png?size=2" to "http://nas:8080/a.png?size=2",
            "https://user:pass@logos.invalid/a.png" to "https://user:pass@logos.invalid/a.png",
            "https://logos.invalid/?id=2" to "https://logos.invalid/?id=2",
            "img.invalid/?url=https://logos.invalid/a.png" to "http://img.invalid/?url=https://logos.invalid/a.png",
            "https:/logos.invalid/a.png" to "https://logos.invalid/a.png",
            "https://logos.invalid//images/a.png" to "https://logos.invalid//images/a.png",
            "http//logos.invalid/a.png" to null, "//logos.invalid/a.png" to null, "/sdcard/a.png" to null, "file:/sdcard/a.png" to null, "mailto:x@logos.invalid/a" to null,
            "" to null, "hexa" to null, "https://logos.invalid" to null, "https://logos.invalid//" to null, "https://" to null,
            "ftp://logos.invalid/a.png" to null, "file:///sdcard/a.png" to null, "content://logos/a.png" to null, "data:image/png;base64,AA" to null,
        )
        cases.forEach { (typed, address) -> assertEquals(typed, address, Logo.typed(typed)?.address) }
    }

    /** As it is written in a request: a letter may take six characters there. */
    @Test
    fun anAddressTooLongToBeKeptIsRefused() {
        val start = "https://logos.invalid/"
        val room = ChannelLimits.MAX_ADDRESS_LENGTH - start.length
        assertEquals(ChannelLimits.MAX_ADDRESS_LENGTH, Logo.typed(start + "a".repeat(room))?.address?.length)
        assertEquals(null, Logo.typed(start + "a".repeat(room + 1)))
        assertEquals(null, Logo.typed(start + "é".repeat(room / 2)))
    }
}
