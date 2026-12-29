package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.tv.live.TracksLeft
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.ui.live.LiveHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A movie or an episode that came to its end at [positionMs] of a stream of [durationMs], and whether it had the whole window. */
data class EndedTitle(val movie: MovieTitle, val positionMs: Long, val durationMs: Long?, val wasFullscreen: Boolean)

/**
 * What a movie plays on while the app is in front, as [LiveHolder] is for a channel: one engine and one session, made by [open] and given up
 * by [release] as the app goes behind another; [resume] opens the movie again where it was. [close] is for one the viewer is done with.
 *
 * @param playerOf what plays a movie for the profile in use, null when nobody watches.
 * @param whilePlaying keeps the connections of the providers for what plays, until cancelled.
 * @param beforeOpening closes whatever else plays: one stream at a time.
 */
class MovieHolder<S : Any>(
    private val scope: CoroutineScope,
    private val engineFactory: () -> PlaybackEngine<S>,
    private val playerOf: (MovieTitle) -> MoviePlayerSource?,
    private val whilePlaying: suspend () -> Nothing,
    private val beforeOpening: () -> Unit,
) {
    private class Left(val movie: MovieTitle, val atMs: Long?, val wasFullscreen: Boolean, val tracks: TracksLeft, val hasPlayed: Boolean, val known: MovieKnown?, val chosen: MovieKnown?)

    private var surface: S? = null
    private var owner: Any? = null
    private var holding: Job? = null

    /** What played as the app went behind another. */
    private var left: Left? = null

    /** Whether there is one to [resume]. */
    val isLeft: Boolean get() = left != null

    /** The engine in use, null while nothing is open. */
    var engine: PlaybackEngine<S>? = null
        private set

    private val mutableOpened = MutableStateFlow<MovieSession?>(null)

    /** The movie that plays, null when none does. */
    val opened: StateFlow<MovieSession?> = mutableOpened.asStateFlow()
    val session: MovieSession? get() = mutableOpened.value

    private val mutableEnded = MutableStateFlow<EndedTitle?>(null)

    /** The one that came to its end, until another opens or the viewer is done with it. */
    val ended: StateFlow<EndedTitle?> = mutableEnded.asStateFlow()

    /** Plays [movie] from [startMs], null when nothing is known of where it was stopped, in the place of whatever plays. An episode has the whole window if the one of its series that has just ended had it. */
    fun open(movie: MovieTitle, startMs: Long?) {
        val before = mutableEnded.value?.takeIf { movie.seriesKey != null && it.movie.sourceId == movie.sourceId && it.movie.seriesKey == movie.seriesKey }
        open(movie, startMs, isFullscreen = before?.wasFullscreen == true, tracks = null, hasPlayed = false, known = null, chosen = null)
    }

    /** The movie came to its end: it gives its place back, and is told as [ended]. */
    fun end() {
        val over = session ?: return
        val told = over.progress.value.let { EndedTitle(over.movie, it.positionMs, it.durationMs, over.fullscreen.value) }
        close()
        mutableEnded.value = told
    }

    /** The viewer goes to the movies, or to the [series]: what plays, played or ended among the others is done with. */
    fun closeOther(series: Boolean) {
        val all = listOfNotNull(session?.movie, left?.movie, mutableEnded.value?.movie)
        if (all.any { (it.seriesKey != null) != series }) close()
    }

    private fun open(movie: MovieTitle, startMs: Long?, isFullscreen: Boolean, tracks: TracksLeft?, hasPlayed: Boolean, known: MovieKnown?, chosen: MovieKnown?) {
        close()
        val player = playerOf(movie) ?: return
        beforeOpening()
        val made = engineFactory()
        surface?.let(made::setSurface)
        engine = made
        val opened = MovieSession(scope, made, player, movie, startMs, isFullscreen, tracksLeft = tracks, hasPlayed = hasPlayed, known = known, chosen = chosen)
        mutableOpened.value = opened
        holding = scope.launch { whilePlaying() }
        opened.start()
    }

    /** The movie that [release] stopped plays again, from where it was and with the tracks chosen of it. */
    fun resume() {
        val before = left ?: return
        if (session == null) open(before.movie, before.atMs, before.wasFullscreen, before.tracks, before.hasPlayed, before.known, before.chosen)
    }

    /** As [LiveHolder.bind]. */
    fun bind(owner: Any, surface: S) {
        this.owner = owner
        this.surface = surface
        engine?.setSurface(surface)
    }

    /** As [LiveHolder.unbind]. */
    fun unbind(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        surface = null
        engine?.setSurface(null)
    }

    /**
     * The app goes behind another: the stream stops, where it was is written, the engine and the connections are given back. One that waited
     * for the viewer to say whether it plays here is asked for again: it does not open by itself once the other device is silent.
     */
    fun release() {
        val opened = session ?: return
        val isAsked = opened.state.value == MovieScreenState.ELSEWHERE
        opened.close()
        left = if (isAsked) null else Left(opened.movie, opened.leftAt, opened.fullscreen.value, opened.tracks.left, opened.hasPlayed, opened.known, opened.chosen.takeIf { opened.known == null })
        holding?.cancel()
        engine?.setSurface(null)
        engine?.release()
        engine = null
        mutableOpened.value = null
    }

    /** The viewer is done with the movie, or is not to see it any more: it does not come back by itself. */
    fun close() {
        release()
        left = null
        mutableEnded.value = null
    }

    /** The source [sourceId] is gone for good. */
    fun forget(sourceId: String) {
        if (session?.movie?.sourceId == sourceId || left?.movie?.sourceId == sourceId || mutableEnded.value?.movie?.sourceId == sourceId) close()
    }
}
