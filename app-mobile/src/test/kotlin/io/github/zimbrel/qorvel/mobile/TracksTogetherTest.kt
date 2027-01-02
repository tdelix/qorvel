package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.media3.common.text.Cue
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.SUBTITLES_TAG
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.player.media3.Media3Subtitles
import io.github.zimbrel.qorvel.ui.live.Touch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The languages a viewer chooses for the audio and the subtitles, and the subtitles over the picture, through the app. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class TracksTogetherTest : OpenedAppTest() {
    private val profile get() = graph.data.viewers.current.value!!.profile

    private fun press(text: String) {
        waitFor("$text to press") { compose.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(text) and hasClickAction()).onLast().performClick()
        compose.waitForIdle()
    }

    /** What the engine that plays was told: the sound, then the subtitles. */
    private fun told() = engine.preferredAudioLanguages to engine.preferredSubtitleLanguages

    private fun toPlayback() {
        goTo("Settings")
        press("Playback")
    }

    private fun say(text: String = "Good evening") {
        engine.subtitle(Media3Subtitles(listOf(Cue.Builder().setText(text).build())))
        compose.waitForIdle()
    }

    private fun layer() = compose.onNodeWithTag(SUBTITLES_TAG)

    @Test
    fun theLanguagesAreChosenWhileTheChannelPlaysAndItsStreamStays() {
        watch()
        assertEquals("those of the device", listOf("en-GB") to null, told())
        toPlayback()
        press("Audio language")
        press("Dutch")
        waitFor("the sound") { told() == listOf("nl") to null }
        compose.onNode(hasText("Dutch") and isSelected()).assertExists()
        back()
        press("Subtitles")
        press("Off")
        waitFor("none of them") { told() == listOf("nl") to emptyList<String>() }
        press("French")
        waitFor("in French") { told() == listOf("nl") to listOf("fr") }
        back()
        waitFor("both are said") { "Dutch" in words() && "French" in words() }
        press("Subtitles")
        press("Same as the device")
        waitFor("those of the device") { told() == listOf("nl") to null }
        assertEquals(listOf("nl") to null, profile.audioLanguages to profile.subtitleLanguages)
        assertEquals("one stream", 1, engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(1, application.engines.size)
    }

    @Test
    fun theyAreToldToTheEngineOfTheNextLaunch() {
        watch()
        runBlocking {
            assertTrue(graph.data.chooseAudio("de").await())
            assertTrue(graph.data.chooseSubtitles(listOf("fr")).await())
        }
        openOnceKilled()
        graph.inFront(true)
        waitFor("it plays") { application.engines.size > 1 && engine.state.value == PlaybackState.Playing }
        assertEquals(listOf("de") to listOf("fr"), told())
    }

    /** They are those of its own profile alone. */
    @Test
    fun aChildChoosesItsOwnWithoutThePin() {
        runBlocking {
            val viewers = graph.data.viewers
            assertTrue(viewers.source.create("Tim", Pin.of("1379"), null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await())
        }
        watch()
        toPlayback()
        press("Audio language")
        press("German")
        waitFor("it is told") { told().first == listOf("de") }
        val all = runBlocking { graph.data.viewers.all.first() }
        assertEquals(listOf(null, listOf("de")), all.sortedBy { it.isChild }.map { it.audioLanguages })
    }

    private val sound = PlaybackTrack("audio:1", TrackKind.AUDIO, "en", null)
    private val french = PlaybackTrack("audio:2", TrackKind.AUDIO, "fr", null)
    private val dutch = PlaybackTrack("subtitle:3", TrackKind.SUBTITLE, "nl", null)

    private fun offer(vararg tracks: PlaybackTrack) {
        engine.offerTracks(tracks.toList())
        compose.waitForIdle()
    }

    private fun way(name: String) = compose.onNode(hasContentDescription(name) and hasClickAction())

    private fun choose(name: String) {
        press(name)
        assertFalse("the question is gone", isAsked("Off"))
    }

    /** For the channel that plays: neither the profile nor the next channel hears of it. */
    @Test
    fun theTracksOfTheChannelAreChosenByAButtonAndItsStreamStays() {
        watch()
        offer(sound)
        way("Audio track").assertDoesNotExist()
        offer(sound, french)
        way("Audio track").assertExists()
        offer(sound, french, dutch)
        way(BOTH).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("English") and isSelected()).assertExists()
        compose.onNode(hasText("Off") and isSelected()).assertExists()
        choose("French")
        way(BOTH).performClick()
        choose("Dutch")
        assertEquals(mapOf(TrackKind.AUDIO to french, TrackKind.SUBTITLE to dutch), engine.playing.value)
        way(BOTH).performClick()
        compose.onNode(hasText("French") and isSelected()).assertExists()
        choose("Off")
        assertEquals(mapOf(TrackKind.AUDIO to french), engine.playing.value)
        assertEquals("one stream", 1, engine.preparations)
        assertEquals(null to null, profile.audioLanguages to profile.subtitleLanguages)

        graph.live.session!!.zap(forward = true)
        waitFor("the next channel") { engine.preparations == 2 && engine.state.value == PlaybackState.Playing }
        way(BOTH).assertDoesNotExist()
        offer(sound, french, dutch)
        assertEquals(sound, engine.playing.value[TrackKind.AUDIO])
    }

    /** Sideways and in fullscreen, where the controls go away by themselves: the question stays. */
    @Test
    @Config(qualifiers = "en-rGB-w740dp-h360dp-land")
    fun theyAreChosenOverThePictureToo() {
        watch()
        offer(sound, french, dutch)
        graph.live.session!!.touched(Touch.CONTROLS_TIMEOUT)
        graph.live.session!!.touched(Touch.TAP)
        compose.waitForIdle()
        way(BOTH).performClick()
        graph.live.session!!.touched(Touch.CONTROLS_TIMEOUT)
        choose("French")
        assertEquals(french, engine.playing.value[TrackKind.AUDIO])
        offer(sound, french, dutch)
        graph.live.session!!.touched(Touch.TAP)
        compose.waitForIdle()
        way(BOTH).performClick()
        assertTrue(isAsked("Off"))
        // Those of the stream are no longer these.
        offer(sound, dutch)
        assertFalse(isAsked("Off"))
    }

    @Test
    fun theSubtitlesAreOnThePictureUntilTheNextChannel() {
        watch()
        layer().assertDoesNotExist()
        say()
        val place = layer().getUnclippedBoundsInRoot()
        assertEquals("on the picture, in its proportions", 768f / 576, (place.right - place.left) / (place.bottom - place.top), 0.02f)
        graph.live.session!!.zap(forward = true)
        compose.waitForIdle()
        layer().assertDoesNotExist()
        waitFor("the next channel") { engine.preparations == 2 && engine.state.value == PlaybackState.Playing }
        say("Of the next one")
        layer().assertExists()
        openGuide()
        layer().assertExists()
    }

    @Test
    @Config(qualifiers = "en-rGB-w740dp-h360dp-land")
    fun theyKeepAboveTheControlsAndComeBack() {
        watch()
        val touch = graph.live.session!!
        touch.touched(Touch.CONTROLS_TIMEOUT)
        say()
        val alone = layer().getUnclippedBoundsInRoot().bottom
        touch.touched(Touch.TAP)
        compose.waitForIdle()
        assertAbove("Channels")
        touch.touched(Touch.CONTROLS_TIMEOUT)
        compose.waitForIdle()
        assertEquals(alone, layer().getUnclippedBoundsInRoot().bottom)
    }

    @Test
    fun theyKeepAboveTheControlsOfTheFullscreen() {
        watch()
        say()
        val touch = graph.live.session!!
        touch.touched(Touch.ENTER_FULLSCREEN)
        touch.touched(Touch.TAP)
        // The picture as high as the window, so that the controls are over it.
        engine.offerVideoSize(VideoSize(360, 1200))
        compose.waitForIdle()
        assertAbove("Pause")
    }

    private fun assertAbove(control: String) {
        val controls = compose.onNode(hasContentDescription(control) and hasClickAction()).getUnclippedBoundsInRoot().top
        val bottom = layer().getUnclippedBoundsInRoot().bottom
        assertTrue("$bottom above $controls", bottom <= controls)
    }

    private companion object {
        const val BOTH = "Audio track, Subtitles"
    }
}
