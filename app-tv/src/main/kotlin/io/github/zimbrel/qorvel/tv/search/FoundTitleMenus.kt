package io.github.zimbrel.qorvel.tv.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.movies.CatalogueWords
import io.github.zimbrel.qorvel.tv.movies.LocalCatalogueWords
import io.github.zimbrel.qorvel.tv.movies.OwnListGestures
import io.github.zimbrel.qorvel.tv.movies.TitlesMenu
import io.github.zimbrel.qorvel.tv.movies.TitlesMenuSide
import io.github.zimbrel.qorvel.tv.movies.TitlesMenus
import io.github.zimbrel.qorvel.tv.movies.arrowTowardsStart
import io.github.zimbrel.qorvel.tv.movies.rememberListGestures
import io.github.zimbrel.qorvel.tv.movies.rememberTitlesMenus

/** What a long OK opens on a movie or a series that was found: what the menu of the wall does with the lists of the profile, at the end of the screen for the line to stay in sight. */
@Stable
internal class FoundTitleMenus(private val menus: TitlesMenus, private val movies: OwnListGestures, private val series: OwnListGestures, private val towardsStart: Key) {

    /** What is open, or was last, is of a series. */
    private var isOfSeries by mutableStateOf(false)

    /** The key that went down last, and the one that opened the menu, until another goes down: the end of its press is for what took it as a long one. */
    private var pressed: Key? = null
    private var opener: Key? = null

    val isOpen: Boolean get() = menus.isOpen

    private fun menuOf(item: FoundItem?): TitlesMenu? = when (item) {
        is FoundMovie -> movies.menuOf(item.found.movie, TitlesMenuSide.AT_THE_END)
        is FoundSeries -> series.menuOf(item.found.movie, TitlesMenuSide.AT_THE_END)
        is FoundLine, UnreadMovies, UnreadSeries, null -> null
    }

    /** Whether there is something to do with [item]. */
    fun isOn(item: FoundItem?): Boolean = menuOf(item) != null

    /** Opens the menu of [item]; false when it has none. */
    fun open(item: FoundItem?): Boolean {
        val menu = menuOf(item) ?: return false
        isOfSeries = item is FoundSeries
        show(menu)
        return true
    }

    /** Opens [menu], of something else than a title. */
    fun show(menu: TitlesMenu) {
        opener = pressed
        menus.open(menu)
    }

    /** As that of [TitlesMenus]. */
    fun onBack(): Boolean = menus.onBack()

    /** For the screen, before anything else has the key: true for a key of the menu. */
    fun onKey(event: KeyEvent): Boolean {
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
            pressed = event.key
            opener = null
        }
        return event.key != opener && menus.onKey(event, towardsStart)
    }

    @Composable
    fun Content(level: RenderLevel, top: Dp, noticeBottom: Dp) = CompositionLocalProvider(LocalCatalogueWords provides if (isOfSeries) CatalogueWords.SERIES else CatalogueWords.MOVIES) {
        menus.Content(level, noticeBottom, top)
        movies.Content()
        series.Content()
    }
}

/** Those of what [source] finds. */
@Composable
internal fun rememberFoundTitleMenus(source: SearchSource): FoundTitleMenus {
    val menus = rememberTitlesMenus()
    val movies = rememberListGestures(source.movies.lists, menus)
    val series = rememberListGestures(source.series.lists, menus)
    val towardsStart = arrowTowardsStart()
    return remember(menus, movies, series, towardsStart) { FoundTitleMenus(menus, movies, series, towardsStart) }
}
