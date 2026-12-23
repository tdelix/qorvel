package io.github.zimbrel.qorvel.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The fake engine the screen tests drive keeps the promises of [PlaybackEngine]. */
class FakePlaybackEngineTest {

    private val engine = FakePlaybackEngine<String>()
    private val item = PlaybackItem("http://127.0.0.1/a.m3u8", mapOf("User-Agent" to "test-agent"))
    private val other = PlaybackItem("http://127.0.0.1/b.ts")
    private val french = PlaybackTrack("a1", TrackKind.AUDIO, "fra", "Français")
    private val english = PlaybackTrack("a2", TrackKind.AUDIO, "eng", "English")

    @Test
    fun aNewEngineIsIdleWithNothingLoaded() {
        assertEquals(PlaybackState.Idle, engine.state.value)
        assertNull(engine.item)
        assertEquals(0L, engine.positionMs)
        assertEquals(emptyList<PlaybackTrack>(), engine.tracks.value)
        assertNull(engine.surface)
    }

    @Test
    fun prepareThenPlayAndPause() {
        engine.prepare(item)
        assertEquals(PlaybackState.Preparing, engine.state.value)
        assertEquals(item, engine.item)

        engine.play()
        assertEquals(PlaybackState.Playing, engine.state.value)
        engine.pause()
        assertEquals(PlaybackState.Paused, engine.state.value)
        engine.play()
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun playWithoutAPreparedItemFails() {
        assertThrows(IllegalStateException::class.java) { engine.play() }
    }

    @Test
    fun stopKeepsTheItemButNeedsANewPrepare() {
        engine.prepare(item)
        engine.play()
        engine.positionMs = 5_000

        engine.stop()

        assertEquals(PlaybackState.Idle, engine.state.value)
        assertEquals(item, engine.item)
        assertEquals(0L, engine.positionMs)
        assertThrows(IllegalStateException::class.java) { engine.play() }
        engine.prepare(item)
        engine.play()
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun aTypedErrorIsReportedAndANewPrepareLeavesIt() {
        engine.prepare(item)
        engine.play()

        engine.fail(PlaybackError.LIMIT_REACHED)
        assertEquals(PlaybackState.Failed(PlaybackError.LIMIT_REACHED), engine.state.value)

        engine.prepare(other)
        assertEquals(PlaybackState.Preparing, engine.state.value)
    }

    @Test
    fun preparingAnotherItemResetsPositionAndTracks() {
        engine.prepare(item)
        engine.offerTracks(listOf(french, english))
        engine.positionMs = 12_000

        engine.prepare(other)

        assertEquals(0L, engine.positionMs)
        assertEquals(emptyList<PlaybackTrack>(), engine.tracks.value)
    }

    @Test
    fun onlyAnOfferedTrackCanBeSelected() {
        engine.prepare(item)
        engine.offerTracks(listOf(french, english))
        assertEquals(listOf(french, english), engine.tracks.value)

        engine.selectTrack(english)
        assertEquals(english, engine.selectedTracks[TrackKind.AUDIO])

        val absent = PlaybackTrack("s1", TrackKind.SUBTITLE, "deu", null)
        assertThrows(IllegalArgumentException::class.java) { engine.selectTrack(absent) }
    }

    @Test
    fun preferredLanguagesAreKeptInOrder() {
        engine.setPreferredLanguages(audio = listOf("fra", "eng"), subtitles = listOf("nld"))

        assertEquals(listOf("fra", "eng"), engine.preferredAudioLanguages)
        assertEquals(listOf("nld"), engine.preferredSubtitleLanguages)
    }

    @Test
    fun theSurfaceFollowsItsSetter() {
        engine.setSurface("surface-1")
        assertEquals("surface-1", engine.surface)
        engine.setSurface(null)
        assertNull(engine.surface)
    }

    @Test
    fun releaseGivesTheSurfaceBackAndEndsTheEngine() {
        engine.setSurface("surface-1")
        engine.prepare(item)
        engine.play()

        engine.release()

        assertEquals(PlaybackState.Idle, engine.state.value)
        assertNull(engine.surface)
        val calls: List<() -> Unit> = listOf(
            { engine.prepare(item) },
            { engine.play() },
            { engine.pause() },
            { engine.stop() },
            { engine.selectTrack(french) },
            { engine.setPreferredLanguages(listOf("fra"), emptyList()) },
            { engine.setSurface("surface-2") },
            { engine.release() },
            { engine.offerTracks(listOf(french)) },
            { engine.fail(PlaybackError.NETWORK) },
        )
        calls.forEach { call -> assertThrows(IllegalStateException::class.java) { call() } }
    }
}
