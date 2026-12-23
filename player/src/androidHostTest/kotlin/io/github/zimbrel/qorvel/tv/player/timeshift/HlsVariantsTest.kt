package io.github.zimbrel.qorvel.tv.player.timeshift

import io.github.zimbrel.qorvel.core.device.RenderLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The recorder takes one variant of an HLS stream: the best the device's level can show, else the lightest. */
class HlsVariantsTest {

    private fun variant(name: String, bandwidth: Long, width: Int? = null, height: Int? = null) =
        HlsVariant(name, bandwidth, if (width != null && height != null) width.toLong() * height else null, audioGroup = null)

    private val sd = variant("sd", 1_000_000, 720, 576)
    private val hd = variant("hd", 4_000_000, 1920, 1080)
    private val uhd = variant("uhd", 15_000_000, 3840, 2160)

    @Test
    fun theRichestVariantThatFitsIsTaken() {
        assertEquals(hd, chooseVariant(listOf(sd, uhd, hd), maxPixels = 1920L * 1088))
    }

    @Test
    fun withNoneThatFitsTheLightestIsTaken() {
        assertEquals(sd, chooseVariant(listOf(uhd, sd, hd), maxPixels = 640L * 360))
    }

    @Test
    fun withoutABoundTheRichestIsTaken() {
        assertEquals(uhd, chooseVariant(listOf(sd, uhd, hd), maxPixels = null))
    }

    @Test
    fun aVariantWithoutResolutionFits() {
        val unknown = variant("unknown", 20_000_000)

        assertEquals(unknown, chooseVariant(listOf(sd, unknown, uhd), maxPixels = 1920L * 1088))
    }

    @Test
    fun onlyTheLightLevelBoundsThePicture() {
        assertEquals(1920L * 1088, recordingPixels(RenderLevel.LIGHT))
        assertNull(recordingPixels(RenderLevel.STANDARD))
        assertNull(recordingPixels(RenderLevel.RICH))
    }

    @Test
    fun aMultivariantPlaylistGivesItsVariantsAndItsSeparateSounds() {
        val text = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",LANGUAGE="fr",NAME="fr",URI="audio/fr.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="inline",NAME="main"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.42C01E,mp4a.40.2",AUDIO="aac"
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,CODECS="avc1.640028,mp4a.40.2"
            high/index.m3u8
        """.trimIndent()

        val playlist = HlsPlaylist.parse(text) as HlsPlaylist.Multivariant

        assertEquals(
            listOf(HlsVariant("low/index.m3u8", 800_000, 640L * 360, "aac"), HlsVariant("high/index.m3u8", 3_000_000, null, null)),
            playlist.variants,
        )
        assertEquals(setOf("aac"), playlist.separateSounds)
    }
}
