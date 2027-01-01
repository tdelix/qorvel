package io.github.zimbrel.qorvel.tv.player.libvlc

import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.SoundFormat
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.TrackSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** libVLC chooses among the tracks as Media3 does. */
@RunWith(RobolectricTestRunner::class)
class TrackChoicesTest {
    private var device = emptyList<String>()
    private val choices = TrackChoices { device }

    private fun sound(id: Int, language: String?, label: String? = null) = PlaybackTrack("audio:$id", TrackKind.AUDIO, language, label)
    private fun text(id: Int, language: String?) = PlaybackTrack("subtitle:$id", TrackKind.SUBTITLE, language, null)

    private val french = sound(1, "fr")
    private val english = sound(2, "en")
    private val frenchText = text(3, "fr")
    private val brazilianText = text(4, "pt-br")
    private val tracks = listOf(frenchText, french, english, brazilianText)

    @Test
    fun theFirstLanguageWantedThatTheStreamHasPlays() {
        choices.want(audio = listOf("de", "en-GB", "fr"), subtitles = listOf("pt-PT"))
        assertEquals(english, choices.audioAmong(tracks, french.id))
        assertEquals("the same language of another region", brazilianText, choices.subtitleAmong(tracks))
    }

    @Test
    fun withoutALanguageWantedTheSoundIsThatOfTheStreamAndNoSubtitlesShow() {
        assertEquals(english, choices.audioAmong(tracks, english.id))
        assertEquals("none said to play", french, choices.audioAmong(tracks, null))
        choices.want(audio = listOf("de"), subtitles = listOf("de"))
        assertEquals(english, choices.audioAmong(tracks, english.id))
        assertNull(choices.subtitleAmong(tracks))
        assertNull(choices.audioAmong(emptyList(), null))
    }

    @Test
    fun theSubtitlesLeftToTheDeviceFollowItsCaptions() {
        choices.want(audio = emptyList(), subtitles = null)
        assertNull(choices.subtitleAmong(tracks))
        device = listOf("fr-FR")
        assertEquals(frenchText, choices.subtitleAmong(tracks))
        choices.want(audio = emptyList(), subtitles = emptyList())
        assertNull(choices.subtitleAmong(tracks))
    }

    /** libVLC says how many channels a track has once it is decoded. */
    @Test
    fun aTrackSelectedHoldsOnceMoreIsKnownOfItsSound() {
        choices.want(audio = listOf("fr"), subtitles = emptyList())
        choices.select(english)
        val known = english.copy(sound = TrackSound(6, SoundFormat.DTS))
        assertEquals(known, choices.audioAmong(listOf(french, known), french.id))
    }

    @Test
    fun aTrackSelectedHoldsWhereTheStreamHasTheVerySame() {
        choices.want(audio = listOf("fr"), subtitles = emptyList())
        choices.select(english)
        choices.select(brazilianText)
        assertEquals(english, choices.audioAmong(tracks, french.id))
        assertEquals(brazilianText, choices.subtitleAmong(tracks))
        assertEquals("another track in English", french, choices.audioAmong(listOf(french, sound(9, "en")), french.id))
        choices.forget()
        assertEquals(french, choices.audioAmong(tracks, english.id))
        assertNull(choices.subtitleAmong(tracks))
    }

    @Test
    fun theSubtitlesTurnedOffStayOffUntilOneIsSelectedOrTheChoiceForgotten() {
        choices.want(audio = emptyList(), subtitles = listOf("fr"))
        choices.turnSubtitlesOff()
        assertNull(choices.subtitleAmong(tracks))
        choices.select(brazilianText)
        assertEquals(brazilianText, choices.subtitleAmong(tracks))
        choices.turnSubtitlesOff()
        choices.forget()
        assertEquals(frenchText, choices.subtitleAmong(tracks))
    }

    @Test
    fun theLanguagesAreNamedAsMedia3NamesThem() {
        assertEquals(listOf("fr", "fr", "de", "en", null, null, null), listOf("fra", "fre", "ger", "EN", "und", "", null).map(::normalLanguage))
    }
}
