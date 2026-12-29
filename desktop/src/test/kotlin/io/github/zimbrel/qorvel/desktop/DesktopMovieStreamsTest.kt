package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.mpv.FakeMpvCore
import io.github.zimbrel.qorvel.tv.player.mpv.MpvPlaybackEngine
import io.github.zimbrel.qorvel.ui.movies.MovieScreenState
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A channel, then a movie, then the channel, through the relay: their provider allows one connection. */
class DesktopMovieStreamsTest {
    private val provider = MovieProvider()
    private val engines = DesktopEngines { streams, main -> MpvPlaybackEngine(streams, main) { FakeMpvCore(it).apply { isLasting = true } } }
    private val window = WindowOnScene(engines::make)

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    private val session get() = window.session
    private val movie get() = session.playing.movie

    private fun someMovie(): MovieTitle = runBlocking {
        val movies = session.data.movieData.shownTo(session.data.viewers.current.first { it != null }!!)
        withTimeout(20_000) { movies.shown.first { it.categories.isNotEmpty() }.let { movies.inCategory(it.categories.first(), 1, null).first() } }
    }

    @Test
    fun neverTwoConnectionsFromAChannelToAMovieARefreshAndBack() {
        val source = window.launch(provider.source)!!
        window.waitFor("a channel plays") { session.playing.live.session?.playback?.value == LivePlayback.Playing }
        window.menu(2)
        window.waitFor("the catalogue") { "get_vod_streams" in provider.asked }
        val title = someMovie()
        window.onUi { movie.open(title, 0) }
        window.waitFor("the movie plays") { movie.session?.state?.value == MovieScreenState.PLAYING }

        // What the viewer asks for of its source has the connection, then the movie has it again.
        val before = provider.asked.size
        session.data.sourceManager.refreshSource(source, null)
        window.waitFor("the list, then the movie") { provider.streams.size == 3 && movie.session?.state?.value == MovieScreenState.PLAYING }
        assertEquals("2001.mkv", provider.asked.last())
        assertTrue("get_live_streams" in provider.asked.drop(before))

        window.onUi { session.inFront(false) }
        window.moment()
        window.onUi { session.inFront(true) }
        window.waitFor("the movie again") { provider.streams.size == 4 && movie.session?.state?.value == MovieScreenState.PLAYING }

        window.menu(0)
        window.waitFor("the channel again") { session.playing.live.session?.playback?.value == LivePlayback.Playing }
        window.moment()
        assertEquals(listOf("7.ts", "2001.mkv", "2001.mkv", "2001.mkv", "7.ts"), provider.streams)
        assertEquals(1, provider.most(), "at once, of ${provider.asked}")
    }
}
