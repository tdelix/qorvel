package io.github.zimbrel.qorvel.ui.series

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.PreparingScreen
import io.github.zimbrel.qorvel.ui.keys.MousePress
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.movies.Catalogue
import io.github.zimbrel.qorvel.ui.movies.CatalogueSteps
import io.github.zimbrel.qorvel.ui.movies.LeaveGone
import io.github.zimbrel.qorvel.ui.movies.LocalMoviePosters
import io.github.zimbrel.qorvel.ui.movies.LocalTitleWords
import io.github.zimbrel.qorvel.ui.movies.MoviePlaying
import io.github.zimbrel.qorvel.ui.movies.MoviePosters
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.TitleWords
import io.github.zimbrel.qorvel.ui.movies.TitlesTabs
import io.github.zimbrel.qorvel.ui.movies.WithGestures
import io.github.zimbrel.qorvel.ui.movies.rememberTitleGestures

/**
 * The series, as the movies are: those the viewer began, a row for each category, a category whole, and the page of a series over them, where
 * its episodes play. The search of the app finds them, there is none here.
 *
 * @param playing what plays, and what opens an episode.
 * @param onAddSource where no source has series.
 * @param tabs null where the movies have an entry of their own.
 * @param editing shows again the categories that were hidden, null where that is not offered.
 */
@Composable
fun SeriesScreen(source: SeriesTitles, held: HeldSeries, playing: MoviePlaying, onAddSource: () -> Unit, modifier: Modifier = Modifier, tabs: TitlesTabs? = null, editing: ListEditing? = null) =
    CompositionLocalProvider(LocalTitleWords provides TitleWords.SERIES, LocalMoviePosters provides postersOf(source)) {
        val titles = held.titles
        val close = { playing.dismiss(); titles.closeSheet() }
        LaunchedEffect(source.titles, titles) { titles.enter() }
        LeaveGone(source.titles, titles, close)
        val press = remember { MousePress() }
        val gestures = rememberTitleGestures(source.titles, titles, press)
        CatalogueSteps(titles)
        BackStep(titles.sheet != null, close)
        // The one that plays has the screen, or the one it was of, wherever the viewer was as it was opened.
        val episode = (playing.session?.movie ?: playing.ended?.movie)?.takeIf { it.seriesKey != null }
        val series = titles.sheet?.takeIf { episode == null || it.isOf(episode) }
        if (episode != null && series == null) LaunchedEffect(episode) { source.seriesOf(episode)?.let { titles.open(it) } ?: playing.close() }
        WithGestures(gestures, titles, press, isToldShown = playing.session == null, modifier) { m ->
            when {
                series != null -> key(series) { SeriesSheet(source, series, held.placeIn(series), playing, close, gestures, m) }
                episode != null -> PreparingScreen(m)
                else -> Catalogue(source.titles, titles, gestures, editing, onAddSource, m, tabs)
            }
        }
    }

/** Those of the app, for the series and their episodes. */
@Composable
private fun postersOf(source: SeriesTitles): MoviePosters? {
    val posters = LocalMoviePosters.current
    return remember(posters, source) { posters?.at(source.posterOf) }
}

private fun MovieTitle.isOf(episode: MovieTitle) = sourceId == episode.sourceId && entry.key == episode.seriesKey
