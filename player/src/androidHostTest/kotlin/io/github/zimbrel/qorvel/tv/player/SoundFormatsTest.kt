package io.github.zimbrel.qorvel.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import io.github.zimbrel.qorvel.tv.player.libvlc.soundFormat as vlcFormat
import io.github.zimbrel.qorvel.tv.player.media3.sound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What each engine of Android says of a sound: what it does not know is not told. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class SoundFormatsTest {
    private fun media3(mimeType: String?, channels: Int = Format.NO_VALUE) = Format.Builder().setSampleMimeType(mimeType).setChannelCount(channels).build().sound()

    @Test
    fun media3TellsAtmosWhereTheStreamAnnouncesIt() {
        assertEquals(TrackSound(6, SoundFormat.DOLBY_DIGITAL_PLUS), media3(MimeTypes.AUDIO_E_AC3, 6))
        assertEquals(TrackSound(6, SoundFormat.DOLBY_DIGITAL_PLUS_ATMOS), media3("audio/eac3-joc", 6))
        assertEquals("it has no type for the Atmos of these", TrackSound(8, SoundFormat.DOLBY_TRUEHD), media3("audio/true-hd", 8))
    }

    @Test
    fun media3TellsTheKindsOfDtsApart() {
        val formats = listOf("audio/vnd.dts", "audio/vnd.dts.hd", "audio/vnd.dts.hd;profile=lbr", "audio/vnd.dts.uhd;profile=p2").map { media3(it)?.format }
        assertEquals(listOf(SoundFormat.DTS, SoundFormat.DTS_HD, SoundFormat.DTS_EXPRESS, SoundFormat.DTS_X), formats)
    }

    @Test
    fun whatMedia3DoesNotKnowIsNotTold() {
        assertNull(media3(null))
        assertNull(media3("audio/x-unknown"))
        assertEquals(TrackSound(2, null), media3("audio/x-unknown", 2))
        assertEquals(TrackSound(null, SoundFormat.AAC), media3(MimeTypes.AUDIO_AAC))
    }

    /** Mono for the format, stereo for whoever listens. */
    @Test
    fun theOneChannelOfAParametricStereoIsNotTold() {
        fun aac(codecs: String?, rate: Int, channels: Int = 1) =
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setCodecs(codecs).setSampleRate(rate).setChannelCount(channels).build().sound()?.channels
        assertNull(aac("mp4a.40.29", 48_000))
        assertNull("as a transport stream tells of it", aac("mp4a.40.2", 24_000))
        assertEquals(1, aac("mp4a.40.2", 48_000))
        assertEquals("a true mono", 1, aac("mp4a.40.5", 48_000))
        assertEquals(2, aac("mp4a.40.2", 24_000, channels = 2))
    }

    @Test
    fun libVlcTellsTheFamilyAlone() {
        val names = listOf("A52 Audio (aka AC3)", "A/52 B Audio (aka E-AC3)", "TrueHD Audio", "DTS Audio", "MPEG AAC Audio", "MPEG Audio layer 1/2", "", null)
        val formats = listOf(SoundFormat.DOLBY_DIGITAL, SoundFormat.DOLBY_DIGITAL_PLUS, SoundFormat.DOLBY_TRUEHD, SoundFormat.DTS, SoundFormat.AAC, null, null, null)
        assertEquals(formats, names.map(::vlcFormat))
    }
}
