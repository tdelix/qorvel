package io.github.zimbrel.qorvel.ui.search

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.FoundProgramme
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.organize_favourite_added
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.guide.SampleGuide
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import io.github.zimbrel.qorvel.ui.live.WITHOUT_TITLES
import io.github.zimbrel.qorvel.ui.movies.FoundMovies
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.SampleOwnTitles
import io.github.zimbrel.qorvel.ui.movies.TitleTold
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import org.jetbrains.compose.resources.stringResource

/** The search in the frame of the app, in French, at the widths of a phone and of tablets, held upright and sideways. */
class SearchCaptureTest {
    private val language = Locale.getDefault()
    private val zone = TimeZone.getDefault()
    private val sample = SampleGuide()

    @BeforeTest
    fun inFrance() {
        Locale.setDefault(Locale.FRANCE)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels"))
    }

    @AfterTest
    fun restore() {
        Locale.setDefault(language)
        TimeZone.setDefault(zone)
    }

    private fun found(channel: Int, start: kotlin.time.Instant, title: String) = FoundProgramme(listOf(sample.channel(channel)), start, start + 90.minutes, title)

    private val source = SearchSource(sample.source(), programmes = { query, _ ->
        if ("ch" !in query.words.first()) FoundProgrammes.NONE
        else FoundProgrammes(
            onAir = listOf(found(1, sample.now - 20.minutes, "Chasseurs de tempêtes")),
            past = listOf(found(0, sample.now - 20.hours, "Le Chat botté"), found(1, sample.now - 30.hours, "Sans replay : pas montré")),
            coming = listOf(found(3, sample.now + 40.minutes, "La Grande Évasion du chat, version longue restaurée avec les scènes coupées"), found(5, sample.now + 26.hours, "Chansons du soir")),
        )
    })

    private fun shown(name: String, width: Int, height: Int, typed: String, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, source: SearchSource = this.source) {
        val held = HeldSearch().also { it.text.setTextAndPlaceCursorAtEnd(typed) }
        capture(name, width, height, fontScale, direction) {
            MainFrame(MainEntry.SEARCH, {}, reduced = { ReducedBar("Hexa", {}) }, entries = WITHOUT_TITLES) {
                SearchScreen(source, held, { _, _ -> }, { _, _, _ -> })
            }
        }
    }

    /** Each movie and each series found has its menu, beside what was just done. */
    private fun withLists(name: String, width: Int, height: Int, fontScale: Float = 1f) {
        fun found(vararg names: String) = FoundMovies(names.map { MovieTitle("source", MovieEntry(it, it, null, "mkv")) })
        val movies = SearchMovies({ _, _ -> found("Le Chat du phare", "Le Chemin des écluses, version longue restaurée avec les scènes coupées") }, {}, {}, SampleOwnTitles())
        val series = SearchMovies({ _, _ -> found("Chroniques du canal") }, {}, {}, SampleOwnTitles())
        val held = HeldSearch().also { it.text.setTextAndPlaceCursorAtEnd("zzch"); it.told.value = TitleTold { stringResource(Res.string.organize_favourite_added, "Le Chat du phare") } }
        capture(name, width, height, fontScale) {
            MainFrame(MainEntry.SEARCH, {}, reduced = { ReducedBar("Hexa", {}) }) { SearchScreen(source, held, { _, _ -> }, { _, _, _ -> }, movies = movies, series = series) }
        }
    }

    /** Ten of them, one on two lines, before anything is typed. */
    private fun recent(name: String, width: Int, height: Int, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) = shown(
        name, width, height, "", fontScale, direction,
        SearchSource(
            sample.source(), programmes = { _, _ -> FoundProgrammes.NONE },
            history = SampleSearches("rugby", "météo", "le grand débat du mercredi soir sur les régions", "cuisine", "info", "chat", "orage", "documentaire", "quiz", "voisins").history,
        ),
    )

    @Test fun recent360() = recent("search-recent-360", 360, 740)

    @Test fun recentText200() = recent("search-recent-360-text200", 360, 740, fontScale = 2f)

    @Test fun recentRightToLeft() = recent("search-recent-360-rtl", 360, 740, direction = LayoutDirection.Rtl)

    /** What the keyboard leaves. */
    @Test fun recentAboveTheKeyboard() = recent("search-recent-360x440", 360, 440)

    @Test fun recentOnATablet() = recent("search-recent-600", 600, 960)

    @Test fun recentOnAComputer() = recent("search-recent-1280x800", 1280, 800)

    /** What is asked before they all go. */
    private fun asked(name: String, width: Int, height: Int, fontScale: Float = 1f) = capture(name, width, height, fontScale) {
        AroundRecentSearches(SampleSearches().history, remember { RecentPlace(FocusRequester()).also { it.asksToClear = true } })
    }

    @Test fun clearing360() = asked("search-recent-ask-360", 360, 740)

    @Test fun clearingText200() = asked("search-recent-ask-360-text200", 360, 740, fontScale = 2f)

    @Test fun clearingOnAComputer() = asked("search-recent-ask-1280x800", 1280, 800)

    /** The longest words of the five languages. */
    @Test fun recentInGermanText200() {
        Locale.setDefault(Locale.GERMANY)
        recent("search-recent-360-de-text200", 360, 740, fontScale = 2f)
    }

    @Test fun recentInDutch() {
        Locale.setDefault(Locale.forLanguageTag("nl-BE"))
        recent("search-recent-360-nl", 360, 740)
    }

    @Test fun titlesWithLists360() = withLists("search-lists-360", 360, 740)

    @Test fun titlesWithLists600() = withLists("search-lists-600", 600, 960)

    @Test fun titlesWithLists1280() = withLists("search-lists-1280x800", 1280, 800)

    @Test fun titlesWithListsText200() = withLists("search-lists-360-text200", 360, 740, fontScale = 2f)

    @Test fun found360() = shown("search-found-360", 360, 740, "ch")

    @Test fun foundSideways740() = shown("search-found-740x360", 740, 360, "ch")

    @Test fun found600() = shown("search-found-600", 600, 960, "ch")

    @Test fun found960() = shown("search-found-960x600", 960, 600, "ch")

    @Test fun programmes360() = shown("search-programmes-360", 360, 740, "chan")

    @Test fun tooShort360() = shown("search-too-short-360", 360, 740, "c")

    @Test fun nothing360() = shown("search-nothing-360", 360, 740, "zzz")

    /** What the keyboard leaves of a phone held upright. */
    @Test fun aboveTheKeyboard360() = shown("search-found-360x440", 360, 440, "ch")

    @Test fun largeText360() = shown("search-found-360-text130", 360, 740, "ch", fontScale = 1.3f)

    @Test fun rightToLeft360() = shown("search-found-360-rtl", 360, 740, "ch", direction = LayoutDirection.Rtl)
}
