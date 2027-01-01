package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_cannot_move
import io.github.zimbrel.qorvel.resources.movies_count
import io.github.zimbrel.qorvel.resources.movies_empty
import io.github.zimbrel.qorvel.resources.movies_failed
import io.github.zimbrel.qorvel.resources.movies_list_empty
import io.github.zimbrel.qorvel.resources.movies_loading
import io.github.zimbrel.qorvel.resources.movies_more_coming
import io.github.zimbrel.qorvel.resources.movies_opening
import io.github.zimbrel.qorvel.resources.movies_own_away_all
import io.github.zimbrel.qorvel.resources.movies_own_empty_touch
import io.github.zimbrel.qorvel.resources.movies_play_failed
import io.github.zimbrel.qorvel.resources.movies_playlist_delete_what
import io.github.zimbrel.qorvel.resources.movies_rest_failed
import io.github.zimbrel.qorvel.resources.movies_show
import io.github.zimbrel.qorvel.resources.movies_stopped_at
import io.github.zimbrel.qorvel.resources.movies_unsupported
import io.github.zimbrel.qorvel.resources.series_cannot_move
import io.github.zimbrel.qorvel.resources.series_count
import io.github.zimbrel.qorvel.resources.series_empty
import io.github.zimbrel.qorvel.resources.series_failed
import io.github.zimbrel.qorvel.resources.series_list_empty
import io.github.zimbrel.qorvel.resources.series_loading
import io.github.zimbrel.qorvel.resources.series_more_coming
import io.github.zimbrel.qorvel.resources.series_opening
import io.github.zimbrel.qorvel.resources.series_own_away_all
import io.github.zimbrel.qorvel.resources.series_own_empty_touch
import io.github.zimbrel.qorvel.resources.series_play_failed
import io.github.zimbrel.qorvel.resources.series_playlist_delete_what
import io.github.zimbrel.qorvel.resources.series_rest_failed
import io.github.zimbrel.qorvel.resources.series_show
import io.github.zimbrel.qorvel.resources.series_stopped_at
import io.github.zimbrel.qorvel.resources.series_unsupported
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource

/** What the screens of a catalogue say of its titles, movies or series, and the player of what plays. What does not name them is not here. */
internal class TitleWords(
    val loading: StringResource,
    val empty: StringResource,
    val failed: StringResource,
    val unsupported: StringResource,
    val show: StringResource,
    val stoppedAt: StringResource,
    val listEmpty: StringResource,
    val moreComing: StringResource,
    val restFailed: StringResource,
    val opening: StringResource,
    val playFailed: StringResource,
    val cannotMove: StringResource,
    val kind: TitleKind,
    val count: PluralStringResource,
    /** That a list of the viewer has no title, and how one is added. */
    val ownEmpty: StringResource,
    /** That it has some, and that no catalogue has any of them now. */
    val ownAway: StringResource,
    /** What becomes of the titles of a playlist that goes. */
    val deletedList: StringResource,
) {
    companion object {
        val MOVIES = TitleWords(
            Res.string.movies_loading, Res.string.movies_empty, Res.string.movies_failed, Res.string.movies_unsupported, Res.string.movies_show, Res.string.movies_stopped_at,
            Res.string.movies_list_empty, Res.string.movies_more_coming, Res.string.movies_rest_failed, Res.string.movies_opening, Res.string.movies_play_failed, Res.string.movies_cannot_move,
            TitleKind.MOVIES, Res.plurals.movies_count, Res.string.movies_own_empty_touch, Res.string.movies_own_away_all, Res.string.movies_playlist_delete_what,
        )

        val SERIES = TitleWords(
            Res.string.series_loading, Res.string.series_empty, Res.string.series_failed, Res.string.series_unsupported, Res.string.series_show, Res.string.series_stopped_at,
            Res.string.series_list_empty, Res.string.series_more_coming, Res.string.series_rest_failed, Res.string.series_opening, Res.string.series_play_failed, Res.string.series_cannot_move,
            TitleKind.SERIES, Res.plurals.series_count, Res.string.series_own_empty_touch, Res.string.series_own_away_all, Res.string.series_playlist_delete_what,
        )
    }
}

internal val LocalTitleWords = staticCompositionLocalOf { TitleWords.MOVIES }

/** Those of what plays, whatever the screen around. */
internal val MovieTitle.words: TitleWords get() = if (seriesKey == null) TitleWords.MOVIES else TitleWords.SERIES
