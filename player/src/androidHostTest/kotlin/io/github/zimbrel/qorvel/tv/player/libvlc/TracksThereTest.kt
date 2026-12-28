package io.github.zimbrel.qorvel.tv.player.libvlc

import io.github.zimbrel.qorvel.tv.player.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the stream says of a track goes to the track the player has, whichever way libVLC numbers them. */
class TracksThereTest {
    private fun sound(id: Int, language: String?) = VlcTrack(id, TrackKind.AUDIO, language, null, channels = 2)

    private val broadcast = listOf(VlcTrack(0, null, null, null), sound(1, "fra"), sound(2, "eng"), VlcTrack(3, TrackKind.SUBTITLE, "fra", "DVB subtitles"))

    @Test
    fun theTracksOfABroadcastGoByTheirNumberInTheStream() {
        assertEquals(listOf(sound(257, "fra"), sound(258, "eng")), tracksThere(TrackKind.AUDIO, listOf(257, 258), broadcast))
        assertEquals(listOf(VlcTrack(272, TrackKind.SUBTITLE, "fra", "DVB subtitles")), tracksThere(TrackKind.SUBTITLE, listOf(272), broadcast))
        assertEquals(listOf(VlcTrack(256, null, null, null)), tracksThere(null, listOf(256), broadcast))
    }

    @Test
    fun aNumberSharedWithAnotherTrackDoesNotMislead() {
        assertEquals(listOf(sound(2, "fra"), sound(3, "eng")), tracksThere(TrackKind.AUDIO, listOf(2, 3), broadcast))
    }

    @Test
    fun theTracksThatAreGoneAreNoMoreOffered() {
        val told = listOf(sound(1, ""), sound(4, "fra"), sound(5, "eng"))
        assertEquals(listOf(sound(4, "fra"), sound(5, "eng")), tracksThere(TrackKind.AUDIO, listOf(4, 5), told))
        // The broadcast changed its sounds: the last told are those there.
        val changed = listOf(sound(1, "fra"), sound(4, "deu"), sound(5, "eng"))
        assertEquals(listOf(sound(300, "deu"), sound(301, "eng")), tracksThere(TrackKind.AUDIO, listOf(300, 301), changed))
        assertEquals(emptyList<VlcTrack>(), tracksThere(TrackKind.AUDIO, emptyList(), told))
    }

    @Test
    fun aTrackNothingIsToldOfYetIsThereAllTheSame() {
        assertEquals(listOf(VlcTrack(257, TrackKind.AUDIO, null, null)), tracksThere(TrackKind.AUDIO, listOf(257), emptyList()))
    }
}
