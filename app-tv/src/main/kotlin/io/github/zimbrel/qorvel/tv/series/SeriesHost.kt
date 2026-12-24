package io.github.zimbrel.qorvel.tv.series

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.zimbrel.qorvel.core.classify.EpisodeTitles
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.resume.ResumeRule
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.movies.CatalogueWords
import io.github.zimbrel.qorvel.tv.movies.LocalCatalogueWords
import io.github.zimbrel.qorvel.tv.movies.MovieProgress
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.movies.PlayingOver
import io.github.zimbrel.qorvel.tv.movies.TitleCard
import io.github.zimbrel.qorvel.tv.movies.TitlesScreen
import io.github.zimbrel.qorvel.tv.movies.title

/** An episode chosen in the page of its series, to play from [startMs], and the [episodes] of that series, among which is the one that follows. */
internal class ChosenEpisode(val series: MovieEntry, val episode: EpisodeEntry, val startMs: Long, val episodes: List<EpisodeEntry>)

/**
 * The series of the source on the whole screen, and the episode that plays over them, as [io.github.zimbrel.qorvel.tv.movies.MoviesHost] is
 * for the movies. At its end the next one is proposed, and does not start by itself; the end of the last one leads back to the episodes, as
 * does a stream that stops before the end of its episode.
 */
@Composable
internal fun SeriesHost(source: SeriesTitles, level: RenderLevel, place: MoviesPlace, onTop: () -> Unit, onPlaying: (Boolean) -> Unit, modifier: Modifier = Modifier, hasRemote: Boolean = true) {
    EpisodesOver(source, level, onPlaying, hasRemote) { page ->
        Box(modifier.testTag(SERIES_TAG)) { TitlesScreen(source, level, place, onTop, hasRemote = hasRemote, card = page) }
    }
}

/** [screen], which shows the page of a series it is given, and the episode chosen there in its place while it plays, then the next one proposed. */
@Composable
internal fun EpisodesOver(source: SeriesTitles, level: RenderLevel, onPlaying: (Boolean) -> Unit, hasRemote: Boolean = true, screen: @Composable (page: TitleCard) -> Unit) {
    var playing by remember { mutableStateOf<ChosenEpisode?>(null) }
    // The one the page of its series opens on again.
    var left by remember { mutableStateOf<ChosenEpisode?>(null) }
    // The series whose episodes are listed over its page.
    var listed by remember { mutableStateOf<String?>(null) }
    // The one that has ended, while the next one is proposed.
    var over by remember { mutableStateOf<ChosenEpisode?>(null) }
    fun play(chosen: ChosenEpisode) {
        left = chosen
        over = null
        playing = chosen
    }
    val current = playing
    val ended = over
    val next = remember(ended) { ended?.next() }
    CompositionLocalProvider(LocalCatalogueWords provides CatalogueWords.SERIES) {
        if (current != null) {
            PlayingOver(
                remember(source, current) { source.player(current.series) }, remember(current) { current.asMovie() }, current.startMs, level, onPlaying,
                announcedMs = current.episode.durationMs,
                onEnd = { at ->
                    if (current.isOver(at)) over = current
                    playing = null
                },
            ) { at ->
                // Left during its last words, it is seen.
                if (current.isSeen(at)) left = current.next() ?: current
                playing = null
            }
        } else if (ended != null && next != null) {
            NextEpisode(ended, next, resumeOf = { source.player(it.series).resumeOf(it.asMovie())?.positionMs }, onBack = { left = next; listed = next.series.key; over = null }, onPlay = ::play)
        } else {
            screen { series, category, posters ->
                SeriesCard(
                    series, source, category, posters, level, left?.takeIf { it.series.key == series.key }?.episode?.key,
                    isListed = listed == series.key, onListed = { listed = if (it) series.key else null }, hasRemote, ::play,
                )
            }
        }
    }
}

/** Whether it was seen, left at [at]. */
private fun ChosenEpisode.isSeen(at: MovieProgress) = !ResumeRule.isStandIn(at.durationMs, episode.durationMs) && ResumeRule.isSeen(at.positionMs, at.durationMs)

/** Whether it is over, its stream having come to its end at [at]: a stream that is cut does too, and only its length tells them apart. */
private fun ChosenEpisode.isOver(at: MovieProgress) = isSeen(at) || (at.durationMs ?: 0) <= 0

/** It is played as a movie is, named after its series. */
private fun ChosenEpisode.asMovie(): MovieEntry {
    return MovieEntry(episode.key, listOf(series.title, episode.place, EpisodeTitles.shown(episode.title, series.name)).filter { it.isNotEmpty() }.joinToString(" · "), null, episode.extension)
}

internal const val SERIES_TAG = "series"
