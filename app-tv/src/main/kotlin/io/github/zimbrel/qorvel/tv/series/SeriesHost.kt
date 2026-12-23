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
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.movies.CatalogueWords
import io.github.zimbrel.qorvel.tv.movies.LocalCatalogueWords
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.movies.PlayingOver
import io.github.zimbrel.qorvel.tv.movies.TitleCard
import io.github.zimbrel.qorvel.tv.movies.TitlesScreen
import io.github.zimbrel.qorvel.tv.movies.title

/** An episode chosen in the page of its series, to play from [startMs]. */
internal class ChosenEpisode(val series: MovieEntry, val episode: EpisodeEntry, val startMs: Long)

/**
 * The series of the source on the whole screen, and the episode that plays over them, as [io.github.zimbrel.qorvel.tv.movies.MoviesHost] is
 * for the movies. Its end leads back to the episodes, on the one that played: no other one starts by itself.
 */
@Composable
internal fun SeriesHost(source: SeriesTitles, level: RenderLevel, place: MoviesPlace, onTop: () -> Unit, onSearch: () -> Unit, onPlaying: (Boolean) -> Unit, modifier: Modifier = Modifier, hasRemote: Boolean = true) {
    EpisodesOver(source, level, onPlaying) { page ->
        Box(modifier.testTag(SERIES_TAG)) { TitlesScreen(source, level, place, onTop, onSearch, hasRemote = hasRemote, card = page) }
    }
}

/** [screen], which shows the page of a series it is given, and the episode chosen there in its place while it plays. */
@Composable
internal fun EpisodesOver(source: SeriesTitles, level: RenderLevel, onPlaying: (Boolean) -> Unit, screen: @Composable (page: TitleCard) -> Unit) {
    var playing by remember { mutableStateOf<ChosenEpisode?>(null) }
    // The page of its series opens on it again.
    var left by remember { mutableStateOf<ChosenEpisode?>(null) }
    val current = playing
    CompositionLocalProvider(LocalCatalogueWords provides CatalogueWords.SERIES) {
        if (current == null) {
            screen { series, category, posters ->
                SeriesCard(series, source, category, posters, level, left?.takeIf { it.series.key == series.key }?.episode?.key) {
                    left = it
                    playing = it
                }
            }
        } else {
            PlayingOver(remember(source, current) { source.player(current.series) }, remember(current) { current.asMovie() }, current.startMs, level, onPlaying) { playing = null }
        }
    }
}

/** It is played as a movie is, named after its series. */
private fun ChosenEpisode.asMovie(): MovieEntry {
    val place = "S${episode.season}" + episode.number?.let { " E$it" }.orEmpty()
    return MovieEntry(episode.key, listOf(series.title, place, EpisodeTitles.shown(episode.title, series.name)).filter { it.isNotEmpty() }.joinToString(" · "), null, episode.extension)
}

internal const val SERIES_TAG = "series"
