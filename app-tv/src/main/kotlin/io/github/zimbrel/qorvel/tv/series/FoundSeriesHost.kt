package io.github.zimbrel.qorvel.tv.series

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.tv.material3.MaterialTheme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.RemoteRest
import io.github.zimbrel.qorvel.tv.movies.SeenPosters
import io.github.zimbrel.qorvel.tv.movies.ShelvedMovie
import io.github.zimbrel.qorvel.tv.movies.rememberPosters
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack

/**
 * The page of one series that was found, on the whole screen, and the episode that plays over it. Unlike the page of a movie, it has nothing
 * to show without its provider: nothing else is to play under it, for its episodes to be asked for.
 *
 * @param onBack Back, or the arrow to the start, on the page.
 * @param onPlaying as that of [SeriesHost].
 */
@Composable
internal fun FoundSeriesHost(source: SeriesTitles, found: ShelvedMovie, level: RenderLevel, onBack: () -> Unit, onPlaying: (Boolean) -> Unit) {
    val seen = remember { SeenPosters() }
    val rest = remember { RemoteRest() }
    EpisodesOver(source, level, onPlaying) { page ->
        BackHandler(onBack = onBack)
        val stepBack = rememberStepBack(onBack)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag(FOUND_SERIES_TAG).onPreviewKeyEvent { rest.onKey(it); false }.onKeyEvent(stepBack::onKey)) {
            page(found.movie, found.category?.let { MovieCategory(found.movie.categoryKey, it) }, rememberPosters(source, level, seen, rest))
        }
    }
}

internal const val FOUND_SERIES_TAG = "found-series"
