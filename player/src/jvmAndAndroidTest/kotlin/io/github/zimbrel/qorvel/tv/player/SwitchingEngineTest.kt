package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.core.device.EngineChoice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** One engine at a time has a stream and the surface, and the second one exists only once a channel asks for it. */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchingEngineTest {
    private val calls = mutableListOf<String>()
    private val media3 = FakePlaybackEngine<String>()
    private val libVlc = FakePlaybackEngine<String>()
    private var built = 0

    /** What waits for libVLC to have closed its stream. */
    private val waiting = mutableListOf<() -> Unit>()

    private open inner class Told(private val name: String, private val fake: FakePlaybackEngine<String>) : PlaybackEngine<String> by fake {
        override fun prepare(item: PlaybackItem) {
            calls += "$name prepare"
            fake.prepare(item)
        }

        override fun stop() {
            calls += "$name stop"
            fake.stop()
        }

        override fun release() {
            calls += "$name release"
            fake.release()
        }

        override fun setSurface(surface: String?) {
            calls += "$name $surface"
            fake.setSurface(surface)
        }
    }

    private inner class ToldLate : Told("libVLC", libVlc), FreesSurfaceLater {
        override fun whenSurfaceFree(then: () -> Unit) {
            waiting += then
        }
    }

    private val engine = SwitchingEngine(Told("Media3", media3)) { built++; ToldLate() }

    private fun play(by: EngineChoice, url: String = "http://stream.invalid/1") {
        engine.prepare(PlaybackItem(url, engine = by))
        engine.play()
    }

    /** What was called since the last look. */
    private fun told() = calls.toList().also { calls.clear() }

    @Test
    fun libVlcIsBuiltOnceTheFirstTimeAChannelAsksForIt() {
        engine.setPreferredLanguages(listOf("nl"), listOf("fr"))
        engine.turnSubtitlesOff()
        play(EngineChoice.AUTOMATIC)
        play(EngineChoice.MEDIA3)
        media3.fail(PlaybackError.FORMAT)
        assertEquals("a failure asks nothing of the other engine", 0, built)
        assertEquals(PlaybackState.Failed(PlaybackError.FORMAT), engine.state.value)

        play(EngineChoice.LIBVLC)
        assertEquals(listOf("nl"), libVlc.preferredAudioLanguages)
        assertEquals(listOf("fr"), libVlc.preferredSubtitleLanguages)
        assertTrue(libVlc.subtitlesOff)
        play(EngineChoice.AUTOMATIC)
        play(EngineChoice.LIBVLC)
        assertEquals(1, built)
    }

    @Test
    fun oneIsStoppedBeforeTheOtherIsGivenItsStream() {
        play(EngineChoice.AUTOMATIC)
        told()
        play(EngineChoice.LIBVLC)
        assertEquals(listOf("Media3 stop", "Media3 null", "libVLC null", "libVLC prepare"), told())
        assertEquals(PlaybackState.Idle, media3.state.value)
        assertEquals(PlaybackState.Playing, libVlc.state.value)

        play(EngineChoice.LIBVLC, "http://stream.invalid/2")
        assertEquals("the same engine replaces its own stream", listOf("libVLC prepare"), told())

        play(EngineChoice.AUTOMATIC)
        assertEquals(listOf("libVLC stop", "Media3 prepare"), told())
        assertEquals(PlaybackState.Idle, libVlc.state.value)
        assertEquals(PlaybackState.Playing, media3.state.value)
    }

    @Test
    fun whatItSaysIsOfTheEngineThatPlaysAtOnce() = runTest {
        val states = mutableListOf<PlaybackState>()
        backgroundScope.launch { engine.state.collect { states += it } }
        play(EngineChoice.AUTOMATIC)
        media3.offerVideoSize(VideoSize(64, 64))
        media3.offerTracks(listOf(PlaybackTrack("a", TrackKind.AUDIO, "fr", null)))
        media3.fail(PlaybackError.FORMAT)
        runCurrent()

        engine.prepare(PlaybackItem("http://stream.invalid/1", engine = EngineChoice.LIBVLC))
        assertEquals(PlaybackState.Preparing, engine.state.value)
        assertNull(engine.videoSize.value)
        assertEquals(emptyList<PlaybackTrack>(), engine.tracks.value)
        states.clear()
        engine.play()
        runCurrent()
        assertEquals("nothing of the one before", listOf(PlaybackState.Playing), states)
        val shown = object : Subtitles { override val top: Float? = null }
        libVlc.subtitle(shown)
        assertSame(shown, engine.subtitles.value)
        libVlc.offerVideoSize(VideoSize(32, 32))
        assertEquals(VideoSize(32, 32), engine.videoSize.value)
        media3.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(listOf(PlaybackState.Playing), states)
    }

    /** A decoder cannot start on a surface another one still holds. */
    @Test
    fun media3HasTheSurfaceOnceLibVlcLetsItGo() {
        engine.setSurface("surface")
        play(EngineChoice.LIBVLC)
        assertNull(media3.surface)
        assertEquals("surface", libVlc.surface)

        play(EngineChoice.AUTOMATIC)
        assertNull("still drawn on", media3.surface)
        // The screen gives another one meanwhile.
        engine.setSurface("larger")
        assertNull(media3.surface)
        waiting.single()()
        assertNull(libVlc.surface)
        assertEquals("larger", media3.surface)
    }

    @Test
    fun aSurfaceHandedOverLateDoesNotLeaveTheEngineThatPlaysNow() {
        engine.setSurface("surface")
        play(EngineChoice.LIBVLC)
        play(EngineChoice.AUTOMATIC)
        play(EngineChoice.LIBVLC)
        waiting.removeAt(0)()
        assertEquals("surface", libVlc.surface)
        assertNull(media3.surface)

        play(EngineChoice.AUTOMATIC)
        play(EngineChoice.LIBVLC)
        play(EngineChoice.AUTOMATIC)
        waiting.removeAt(0)()
        assertNull("of the switch before", media3.surface)
        waiting.removeAt(0)()
        assertEquals("surface", media3.surface)
        assertNull(libVlc.surface)
    }

    @Test
    fun aSurfaceAboutToGoIsTakenFromBoth() {
        engine.setSurface("surface")
        play(EngineChoice.LIBVLC)
        play(EngineChoice.AUTOMATIC)
        engine.setSurface(null)
        assertNull(libVlc.surface)
        waiting.single()()
        assertNull(media3.surface)
        engine.setSurface("next")
        assertEquals("next", media3.surface)
    }

    /** One left alone would keep the choices of a channel for the next one. */
    @Test
    fun theChoicesOfTracksAreThoseOfBoth() {
        val french = PlaybackTrack("s", TrackKind.SUBTITLE, "fr", null)
        play(EngineChoice.LIBVLC)
        libVlc.offerTracks(listOf(french))
        engine.selectTrack(french)
        assertSame(french, libVlc.selectedTracks[TrackKind.SUBTITLE])
        play(EngineChoice.AUTOMATIC)
        engine.turnSubtitlesOff()
        assertTrue(media3.subtitlesOff && libVlc.subtitlesOff)
        engine.forgetChoices()
        assertTrue(!media3.subtitlesOff && !libVlc.subtitlesOff)
        engine.setPreferredLanguages(listOf("de"), null)
        assertEquals(listOf("de"), media3.preferredAudioLanguages)
        assertEquals(listOf("de"), libVlc.preferredAudioLanguages)
    }

    @Test
    fun whatWasBuiltIsReleasedOnce() {
        val alone = SwitchingEngine(Told("Media3", media3)) { error("never asked for") }
        alone.release()
        assertEquals(listOf("Media3 release"), told())
    }

    @Test
    fun bothAreReleasedAndNothingIsHandedOverAfter() {
        play(EngineChoice.LIBVLC)
        play(EngineChoice.AUTOMATIC)
        told()
        engine.release()
        waiting.single()()
        assertEquals(listOf("Media3 release", "libVLC release"), told())
    }

    @Test
    fun aMoveGoesToTheEngineThatPlays() {
        for ((choice, playing) in listOf(EngineChoice.LIBVLC to libVlc, EngineChoice.MEDIA3 to media3)) {
            play(choice)
            waiting.forEach { it() }
            waiting.clear()
            assertNull(engine.isSeekable)
            playing.isSeekable = true
            assertEquals(true, engine.isSeekable)
            engine.seekTo(5_000)
            assertEquals("$choice", listOf(5_000L), playing.seeks)
            assertEquals(5_000L, engine.positionMs)
        }
    }

    /** A libVLC whose stop never returned: its worker is stuck, so what is queued on it never runs. */
    private inner class Hung(val fake: FakePlaybackEngine<String> = FakePlaybackEngine()) : PlaybackEngine<String> by fake, FreesSurfaceLater, CanBeStuck {
        override var isStuck = false
        override var onStuck: (() -> Unit)? = null
        var isReleased = false
        var item: PlaybackItem? = null

        override fun prepare(item: PlaybackItem) {
            this.item = item
            fake.prepare(item)
        }

        override fun whenSurfaceFree(then: () -> Unit) = Unit

        override fun release() {
            isReleased = true
            fake.release()
        }

        override fun setSurface(surface: String?) {
            calls += "libVLC $surface"
            fake.setSurface(surface)
        }
    }

    @Test
    fun aStuckLibVlcIsLeftAndAnotherIsBuiltForTheNextChannel() {
        val made = mutableListOf<Hung>()
        val switching = SwitchingEngine(Told("Media3", media3)) { Hung().also(made::add) }
        switching.setPreferredLanguages(listOf("nl"), listOf("fr"))
        switching.turnSubtitlesOff()
        switching.prepare(PlaybackItem("http://stream.invalid/1", engine = EngineChoice.LIBVLC))
        made.single().isStuck = true

        switching.prepare(PlaybackItem("http://stream.invalid/2", engine = EngineChoice.LIBVLC))
        assertEquals("another one, with what the first knew", 2, made.size)
        assertTrue("the stuck one is let go without waiting for it", made[0].isReleased)
        assertEquals(listOf("nl"), made[1].fake.preferredAudioLanguages)
        assertTrue(made[1].fake.subtitlesOff)
        assertEquals("the new one has the item", "http://stream.invalid/2", made[1].item?.url)

        switching.prepare(PlaybackItem("http://stream.invalid/3", engine = EngineChoice.LIBVLC))
        assertEquals("one that answers is kept", 2, made.size)
    }

    @Test
    fun theSurfaceGoesToTheNextEngineAtOnceAndIsRenewedWhenLibVlcIsStuck() {
        val stuck = Hung()
        val switching = SwitchingEngine(Told("Media3", media3)) { stuck }
        switching.setSurface("one")
        switching.prepare(PlaybackItem("http://stream.invalid/1", engine = EngineChoice.LIBVLC))
        stuck.isStuck = true
        told()
        assertEquals(0, switching.surfaceRenewals.value)

        switching.prepare(PlaybackItem("http://stream.invalid/2", engine = EngineChoice.MEDIA3))
        val given = told()
        assertFalse("what libVLC may hold is not given to Media3", "Media3 one" in given)
        assertTrue("Media3 does not wait for libVLC: it has none until the screen gives the new one", "Media3 null" in given)
        assertEquals("the screen is told to make a new surface", 1, switching.surfaceRenewals.value)
    }

    @Test
    fun anEngineThatAnswersNeverRenewsTheSurface() {
        val ok = Hung()
        val switching = SwitchingEngine(Told("Media3", media3)) { ok }
        switching.setSurface("one")
        switching.prepare(PlaybackItem("http://stream.invalid/1", engine = EngineChoice.LIBVLC))
        switching.prepare(PlaybackItem("http://stream.invalid/2", engine = EngineChoice.MEDIA3))
        assertEquals(0, switching.surfaceRenewals.value)
    }

    @Test
    fun aSurfaceWaitedForIsGivenAsSoonAsTheEngineIsStuck() {
        val hung = Hung()
        val switching = SwitchingEngine(Told("Media3", media3)) { hung }
        switching.setSurface("one")
        switching.prepare(PlaybackItem("http://stream.invalid/1", engine = EngineChoice.LIBVLC))
        told()
        switching.prepare(PlaybackItem("http://stream.invalid/2", engine = EngineChoice.MEDIA3))
        assertEquals("libVLC has not freed it yet", emptyList<String>(), told().filter { it == "Media3 one" })
        assertEquals(0, switching.surfaceRenewals.value)

        hung.isStuck = true
        hung.onStuck?.invoke()
        val given = told()
        assertFalse("not the one libVLC may hold", "Media3 one" in given)
        assertTrue("Media3 does not wait any more", "Media3 null" in given)
        assertEquals(1, switching.surfaceRenewals.value)
    }

    @Test
    fun noEngineOfLibVlcIsBuiltOnceTooManyAreStuckInTheProcess() {
        var isSpent = false
        val made = mutableListOf<Hung>()
        val switching = SwitchingEngine(Told("Media3", media3), isLibVlcSpent = { isSpent }) { Hung().also(made::add) }
        switching.prepare(PlaybackItem("http://stream.invalid/1", engine = EngineChoice.LIBVLC))
        made[0].isStuck = true
        isSpent = true

        switching.prepare(PlaybackItem("http://stream.invalid/2", engine = EngineChoice.LIBVLC))
        assertEquals("no new try of libVLC: no thread, no instance", 1, made.size)
        assertEquals(PlaybackState.Failed(PlaybackError.STUCK_FOR_GOOD), switching.state.value)

        switching.prepare(PlaybackItem("http://stream.invalid/3", engine = EngineChoice.MEDIA3))
        assertEquals("Media3 stays usable", 1, made.size)
        assertTrue(switching.state.value !is PlaybackState.Failed)
    }

    @Test
    fun anEngineThatAnswersIsKeptWhenOthersOfTheProcessAreStuck() {
        var isSpent = false
        val made = mutableListOf<Hung>()
        val switching = SwitchingEngine(Told("Media3", media3), isLibVlcSpent = { isSpent }) { Hung().also(made::add) }
        switching.prepare(PlaybackItem("http://stream.invalid/1", engine = EngineChoice.LIBVLC))
        isSpent = true
        switching.prepare(PlaybackItem("http://stream.invalid/2", engine = EngineChoice.LIBVLC))
        assertEquals(1, made.size)
        assertEquals("http://stream.invalid/2", made[0].item?.url)
        assertTrue("it reads, it does not say it is spent", switching.state.value !is PlaybackState.Failed)
    }

    @Test
    fun aProcessThatIsSpentAlreadyBuildsNoLibVlcForANewScreen() {
        val made = mutableListOf<Hung>()
        val switching = SwitchingEngine(Told("Media3", media3), isLibVlcSpent = { true }) { Hung().also(made::add) }
        switching.prepare(PlaybackItem("http://stream.invalid/1", engine = EngineChoice.LIBVLC))
        assertEquals(0, made.size)
        assertEquals(PlaybackState.Failed(PlaybackError.STUCK_FOR_GOOD), switching.state.value)
        switching.release()
    }
}
