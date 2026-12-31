package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The logos and the posters in the window of the PC, from a fictive panel. */
class DesktopPicturesTest {
    private val provider = MovieProvider()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } })

    private fun asked(name: String) = provider.asked.count { it == name }

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    @Test
    fun theLogosAndThePostersAreShownOnceReadAndAskedForOnce() {
        window.launch(provider.source)
        window.waitFor("the logo in the list") { window.seen(MovieProvider.GREEN) > 50 }
        assertEquals(PlaybackState.Playing, engines.single().state.value)
        window.waitFor("the other is asked for") { asked("missing-channel.png") == 1 }
        window.capture("logos-1280")
        assertEquals(0, asked("movie.png"), "no poster beside a stream")
        window.menu(1)
        window.waitFor("the logo in the guide") { window.seen(MovieProvider.GREEN) > 50 }
        window.capture("logos-guide-1280")
        window.menu(2)
        window.waitFor("the poster") { window.seen(MovieProvider.GREEN) > 1_000 }
        window.capture("posters-1280")
        window.menu(0)
        window.waitFor("the logo again") { window.seen(MovieProvider.GREEN) > 50 }

        window.quit()
        window.launch()
        window.waitFor("the logo, kept") { window.seen(MovieProvider.GREEN) > 50 }
        assertEquals(listOf(1, 1), listOf(asked("channel.png"), asked("movie.png")))
        assertTrue(asked("missing-channel.png") <= 2, "once a launch")
        window.quit()
        val names = window.folder.toFile().walk().map { it.name }.toList()
        assertTrue(names.any { it == "logos" })
        assertFalse(names.any { "channel" in it }, "no address among $names")
    }
}
