package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.input.key.Key
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.mpv.FakeMpvCore
import io.github.zimbrel.qorvel.tv.player.mpv.MpvCore
import io.github.zimbrel.qorvel.tv.player.mpv.MpvLibrary
import io.github.zimbrel.qorvel.tv.player.mpv.MpvPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.mpv.nativeCore
import io.github.zimbrel.qorvel.ui.movies.MovieScreenState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Assume
import org.junit.BeforeClass

/** The sound and the subtitles of a movie, chosen in the window; what plays is asked of mpv itself. */
abstract class DesktopMovieTracksTest {
    internal abstract fun core(listener: MpvCore.Listener): MpvCore

    /** What the screen tells of each sound after its language, as that mpv knows it. */
    internal abstract val sound: String

    private val provider = MovieProvider(arePlayable = true)
    private val cores = CopyOnWriteArrayList<MpvCore>()
    private val engines = DesktopEngines { streams, main -> MpvPlaybackEngine(streams, main) { listener -> core(listener).also { cores += it } } }
    private val window = WindowOnScene(engines::make)

    private val session get() = window.session
    private val movie get() = session.playing.movie

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    private fun tracksAreKnown() = movie.session?.state?.value == MovieScreenState.PLAYING && movie.session!!.offeredTracks.value.size == 3
    private fun heard() = movie.session?.playingTracks?.value?.get(TrackKind.AUDIO)?.language
    private fun read() = movie.session?.playingTracks?.value?.get(TrackKind.SUBTITLE)?.language

    /** Once mpv plays them, and the screen says so. */
    private fun waitForTracks(sound: String, subtitles: String?) = window.waitFor("the sound in $sound, the subtitles in $subtitles") {
        tracksAreKnown() && heard() == sound && read() == subtitles &&
            (cores.last().get("aid") == "2") == (sound == "en") && cores.last().get("sid") == (if (subtitles == null) "no" else "1")
    }

    private fun play() {
        window.click("Alpha Road")
        window.waitFor("its details are asked for") { "get_vod_info" in provider.asked }
        window.click("Lire")
    }

    /** In the sheet, which is gone after. */
    private fun choose(track: String) {
        window.click(track)
        window.waitFor("the sheet is closed") { !window.has("Désactivés") }
        // It has the keys until it is gone from the scene.
        window.moment()
    }

    @Test
    fun chosenTheyHoldWhileTheMovieIsOpenAndAreForgottenOnceItIsClosed() {
        window.launch(provider.source)
        window.menu(2)
        play()
        waitForTracks("fr", null)
        val before = cores.size
        window.click(BUTTON)
        window.waitFor("what there is") { listOf("Anglais · $sound", "Français · $sound", "Français", "Désactivés").all(window::has) }
        window.capture("${javaClass.simpleName}-tracks-1280")
        choose("Anglais · $sound")
        waitForTracks("en", null)

        // Over the whole screen too.
        window.press(Key.F, 'f')
        window.waitFor("the whole screen") { window.isWhole }
        window.click(BUTTON)
        choose("Français")
        waitForTracks("en", "fr")
        window.capture("${javaClass.simpleName}-fullscreen-1280")
        assertEquals(before, cores.size, "on the same engine")

        // Minimised, then shown again: another engine.
        window.onUi { session.inFront(false) }
        window.moment()
        window.onUi { session.inFront(true) }
        window.waitFor("another engine") { cores.size > before }
        waitForTracks("en", "fr")
        window.press(Key.Escape)
        window.waitFor("back in the window") { !window.isWhole }

        window.click(BUTTON)
        choose("Désactivés")
        waitForTracks("en", null)

        window.press(Key.Escape)
        window.waitFor("its sheet") { movie.session == null }
        window.click("Lire")
        waitForTracks("fr", null)
        assertEquals(1, provider.most(), "at once, of ${provider.asked}")
    }

    private companion object {
        const val BUTTON = "Piste audio, Sous-titres"
    }
}

class FakeMpvMovieTracksTest : DesktopMovieTracksTest() {
    override fun core(listener: MpvCore.Listener): MpvCore = FakeMpvCore(listener).apply { isSubtitled = { true } }
    override val sound = "Mono"
}

/** With the libmpv of the system: skipped where there is none. */
class NativeMpvMovieTracksTest : DesktopMovieTracksTest() {
    override fun core(listener: MpvCore.Listener): MpvCore = nativeCore(listener)
    override val sound = "Mono · AAC"

    companion object {
        @BeforeClass
        @JvmStatic
        fun needsLibmpv() = Assume.assumeTrue("no libmpv here", runCatching { MpvLibrary.find() }.isSuccess)
    }
}
