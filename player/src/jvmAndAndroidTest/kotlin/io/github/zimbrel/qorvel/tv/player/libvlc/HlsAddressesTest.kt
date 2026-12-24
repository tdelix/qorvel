package io.github.zimbrel.qorvel.tv.player.libvlc

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

/** No address of a playlist is left for libVLC to open by itself. */
class HlsAddressesTest {
    private val base = "http://cdn.test/live/1/index.m3u8?token=fake".toHttpUrl()

    private fun rewritten(vararg lines: String) = withLocalAddresses(lines.joinToString("\n"), base) { "local(${it ?: "none"})" }.split("\n")

    @Test
    fun theSegmentsAndTheVariantsAreAskedLocally() {
        assertEquals(
            listOf("#EXTM3U", "#EXTINF:2.0,A title", "local(http://cdn.test/live/1/a.ts)", "", "local(http://cdn.test/b.ts?x=1)", "local(https://other.test/c.ts)", ""),
            rewritten("#EXTM3U", "#EXTINF:2.0,A title", "a.ts", "", "/b.ts?x=1", "https://other.test/c.ts\r", ""),
        )
    }

    @Test
    fun theAddressesInTheTagsToo() {
        assertEquals(
            listOf(
                """#EXT-X-KEY:METHOD=AES-128,URI="local(https://keys.test/k)",IV=0x01""",
                """#EXT-X-MAP:URI="local(http://cdn.test/live/1/init.mp4)"""",
                """#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="URI, or so",URI="local(http://cdn.test/live/1/fr/index.m3u8)"""",
            ),
            rewritten(
                """#EXT-X-KEY:METHOD=AES-128,URI="https://keys.test/k",IV=0x01""",
                """#EXT-X-MAP:URI="init.mp4"""",
                """#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="URI, or so",URI="fr/index.m3u8"""",
            ),
        )
    }

    /** Whatever libVLC reads as an address, which is more than the standard allows. */
    @Test
    fun theAddressesOfTagsWrittenAnotherWayToo() {
        assertEquals(
            listOf(
                "#EXT-X-KEY:METHOD=AES-128,URI=\"local(https://keys.test/k)\",IV=0x01",
                "#EXT-X-MAP:URI=\"local(http://cdn.test/live/1/init.mp4)\"",
                "#EXT-X-KEY:METHOD=\"AES-128\"URI=\"local(https://keys.test/k)\"",
                "#EXT-X-KEY:METHOD=AES-128, URI =\"local(https://keys.test/k)\"",
                "#EXT-X-KEY:METHOD=AES-128;URI=https://keys.test/k,uURI=\"local(https://keys.test/k)\"",
                "#EXT-X-MEDIA:NAME=\"a\\\",URI=b\",URI=\"local(http://cdn.test/live/1/fr.m3u8)\"",
                "#EXT-X-KEY:METHOD=AES-128,URI=\"local(https://keys.test/k)\"",
                "#EXT-X-KEY:METHOD=AES-128,URI=\"local(https://keys.test/k)\"",
            ),
            rewritten(
                "#EXT-X-KEY:METHOD=AES-128,URI=https://keys.test/k,IV=0x01",
                "#EXT-X-MAP:URI=init.mp4",
                "#EXT-X-KEY:METHOD=\"AES-128\"URI=\"https://keys.test/k\"",
                "#EXT-X-KEY:METHOD=AES-128, URI =\"https://keys.test/k\"",
                "#EXT-X-KEY:METHOD=AES-128;URI=https://keys.test/k,uURI=https://keys.test/k",
                "#EXT-X-MEDIA:NAME=\"a\\\",URI=b\",URI=fr.m3u8",
                "#EXT-X-KEY:METHOD=AES-128,URI=\"https://keys.test/k",
                "#EXT-X-KEY:METHOD=AES-128,URI=http\"s://keys.test/k\"",
            ),
        )
    }

    /** libVLC ends a line at a carriage return alone too. */
    @Test
    fun aCarriageReturnAloneEndsALine() {
        assertEquals(listOf("#EXTM3U", "#EXTINF:2.0,", "local(http://other.test/a.ts)", ""), rewritten("#EXTM3U\r#EXTINF:2.0,\rhttp://other.test/a.ts\r"))
    }

    @Test
    fun anEmptyAddressNamesNothing() {
        val tag = "#EXT-X-MEDIA:TYPE=AUDIO,URI=\"\",GROUP-ID=\"a\""
        assertEquals(listOf(tag), rewritten(tag))
    }

    /** A key in the playlist itself asks nothing of the network; any other scheme would escape the relay. */
    @Test
    fun whatIsNotOverHttpGoesNowhere() {
        assertEquals(
            listOf("""#EXT-X-KEY:METHOD=AES-128,URI="data:text/plain;base64,AAAA"""", "local(none)", """#EXT-X-MAP:URI="local(none)""""),
            rewritten("""#EXT-X-KEY:METHOD=AES-128,URI="data:text/plain;base64,AAAA"""", "rtsp://other.test/a", """#EXT-X-MAP:URI="file:///a""""),
        )
    }
}
