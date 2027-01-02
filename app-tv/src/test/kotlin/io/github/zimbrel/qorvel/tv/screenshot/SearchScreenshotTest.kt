package io.github.zimbrel.qorvel.tv.screenshot

import android.view.Surface
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.guide.GuideSamples
import io.github.zimbrel.qorvel.tv.guide.listed
import io.github.zimbrel.qorvel.tv.live.LiveScreen
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.live.NOTHING_WATCHED
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ON_AIR
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.movies.SampleOwnLists
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.rail.RestingRail
import io.github.zimbrel.qorvel.tv.search.FakeMovieSearch
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.search.SampleSearches
import io.github.zimbrel.qorvel.tv.search.SearchPlace
import io.github.zimbrel.qorvel.tv.search.SearchScreen
import io.github.zimbrel.qorvel.tv.search.SearchSource
import io.github.zimbrel.qorvel.tv.search.foundTitle
import io.github.zimbrel.qorvel.tv.search.searchSource
import io.github.zimbrel.qorvel.tv.search.twelveOfEach
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import kotlin.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The search and what it finds, with a fictive list and a fictive guide. */
@OptIn(ExperimentalTestApi::class)
class SearchScreenshotTest : ScreenshotTest() {

    private var engine: FakePlaybackEngine<Surface>? = null
    private val clock = object : Clock { override fun now() = SAMPLE_TIME }
    private val more = GuideSamples.channels + listOf(ListedSample(31, "Le Grand Large", "FR", null), ListedSample(32, "Lemon TV", "GB", "music"))

    @Composable
    private fun Search(
        level: RenderLevel = RenderLevel.STANDARD,
        language: String = "fr",
        samples: List<ListedSample> = more,
        source: () -> SearchSource = { searchSource(level, samples = samples) },
        isPlaying: Boolean = false,
        direction: LayoutDirection = LayoutDirection.Ltr,
        isUnderTheRail: Boolean = false,
        showsNumbers: Boolean = true,
    ) = InterfaceLanguage(language) {
        AppScreen {
            Box {
                val lists = remember { listsOf(samples, showsNumbers = showsNumbers) }
                if (isPlaying) {
                    LiveScreen(
                        lists, ChannelRanking.COUNTRY, remember { MutableStateFlow(openLive(GuideSamples.channel(11)).copy(bannerVisible = false)) },
                        LiveSource(
                            itemOf = { PlaybackItem("http://stream.invalid/1") },
                            onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) },
                            clock, renderLevel = flowOf(level),
                            engine = { FakePlaybackEngine<Surface>().also { engine = it } },
                            watched = NOTHING_WATCHED,
                        ),
                        onList = {}, onLeave = {}, inset = GUIDE_INSET,
                    )
                }
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    SearchScreen(lists, ChannelRanking.COUNTRY, remember { source() }, onPlay = {}, onReplay = { _, _ -> }, onTop = {}, inset = GUIDE_INSET.takeIf { isPlaying }, hasRemote = !isUnderTheRail, place = remember { SearchPlace() }, band = { RestingRail(RailEntry.SEARCH, "Léa", it) })
                    if (isUnderTheRail) MainRail(RailEntry.SEARCH, "Léa", level, onOpen = {}, onScreen = {}, onQuit = {}, isInBand = true)
                }
            }
        }
    }

    private fun settled() {
        engine?.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
    }

    /** The screens of the former levels and languages are still there. */
    private fun typed(text: String, keys: List<Key> = emptyList()) {
        compose.onAllNodesWithTag(SEARCH_TEXT_TAG).onLast().performTextReplacement(text)
        settled()
        keys.forEach {
            compose.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag(SEARCH_TAG))).onLast().performKeyInput { pressKey(it) }
            settled()
        }
    }

    @Test
    fun atFirst() = screenshot("search-empty", ::settled) { Search() }

    @Test
    fun underTheRail() = screenshot("rail-over-search", ::settled) { Search(isPlaying = true, isUnderTheRail = true) }

    @Test
    fun asItIsTyped() = screenshot("search-typing", then = { typed("le") }) { Search() }

    @Test
    fun onAProgramme() = screenshots("search", then = { typed("le", listOf(Key.DirectionDown, Key.DirectionDown)) }) { level -> Search(level) }

    /** For a profile that wants no number: neither beside the hours nor on the channels. */
    @Test
    fun withoutTheNumbers() = screenshots("search-no-numbers", then = { typed("le", listOf(Key.DirectionDown, Key.DirectionDown)) }) { level -> Search(level, showsNumbers = false) }

    /** A few in each tab, the remote on the tabs. */
    @Test
    fun theThreeParts() = screenshots("search-parts", then = { typed("quiz", listOf(Key.DirectionDown)) }) { level ->
        Search(level, source = { searchSource(level, samples = more, programmesOf = ::quizzes) })
    }

    private fun quizzes(sample: ListedSample) = when (sample.number) {
        11 -> listOf(listed(-1_500, -1_470, "Le Quiz d'hier"), listed(-11, 19, "Le Quiz du soir"), listed(1_429, 1_459, "Le Quiz de demain"))
        12 -> listOf(listed(-101, -71, "Quiz de l'info"), listed(-41, 19, "Le Grand Quiz"), listed(49, 79, "Quiz de l'info"))
        else -> emptyList()
    }

    /** As much as each of the five tabs holds at most, in the widest texts. */
    @Test
    fun theFullTabs() {
        screenshot("search-tabs-full", then = { typed("quiz", listOf(Key.DirectionDown)) }) { Search(source = ::twelveOfEach) }
        screenshot("search-tabs-full-large", then = { typed("quiz", listOf(Key.DirectionDown)) }) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Search(source = ::twelveOfEach) }
        }
    }

    /** On and to come, nothing to see again: that tab is dimmed. */
    @Test
    fun aPartWithNothing() = screenshots("search-no-replay", then = { typed("journal", listOf(Key.DirectionDown)) }) { level -> Search(level) }

    @Test
    fun onAChannelOverWhatPlays() = screenshot("search-playing", then = { typed("le", listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionRight)) }) { Search(isPlaying = true) }

    /** Over what was found, beside the channel it is of. */
    @Test
    fun theMenuOfAChannel() = screenshots("search-menu", then = ::onItsMenu) { level -> Search(level, source = { menuSource(level) }) }

    @Test
    fun theMenuOfAChannelOverWhatPlays() = screenshot("search-menu-playing", then = ::onItsMenu) { Search(isPlaying = true, source = { menuSource() }) }

    @Test
    fun theMenuOfAChannelRightToLeft() = screenshot("search-menu-rtl", then = { onItsMenu(Key.DirectionLeft) }) { Search(direction = LayoutDirection.Rtl, source = { menuSource() }) }

    private fun menuSource(level: RenderLevel = RenderLevel.STANDARD) =
        searchSource(level, samples = more, organizer = ListOrganizer(MenuAction.entries.toSet(), flowOf(emptyList())) { CompletableDeferred(GestureEnd.Done) })

    private fun onItsMenu() = onItsMenu(Key.DirectionRight)

    private fun onItsMenu(toTheChannels: Key) {
        typed("le", listOf(Key.DirectionDown, Key.DirectionDown, toTheChannels))
        compose.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag(SEARCH_TAG))).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        settled()
    }

    private fun titlesSource(level: RenderLevel = RenderLevel.STANDARD) = searchSource(
        level, samples = more, programmesOf = ::quizzes,
        movies = FakeMovieSearch(
            listOf("Quiz sans fin", "Le Quiz de la nuit la plus longue du monde entier", "Quiz et le lendemain"),
            SampleOwnLists(listOf(foundTitle("Quiz et le lendemain")), "Soirée" to listOf(foundTitle("Quiz sans fin")), "Avec les enfants, le dimanche après-midi" to emptyList()),
        ),
    )

    /** On the second movie that was found. */
    private fun onATitle(toTheTab: Key = Key.DirectionRight) {
        typed("quiz", listOf(Key.DirectionDown) + List(3) { toTheTab } + listOf(Key.DirectionDown, Key.DirectionDown))
        compose.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag(SEARCH_TAG))).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        settled()
    }

    private fun onItsPlaylists(toTheTab: Key = Key.DirectionRight) {
        onATitle(toTheTab)
        listOf(Key.DirectionDown, Key.DirectionCenter).forEach { key ->
            compose.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag(SEARCH_TAG))).onLast().performKeyInput { pressKey(key) }
            settled()
        }
    }

    /** What a long OK opens on a movie, then the playlists it may go to: the movie stays in sight. */
    @Test
    fun theMenuOfAMovieAndItsPlaylists() = listOf<Pair<String, (Key) -> Unit>>("search-title-menu" to ::onATitle, "search-title-playlists" to ::onItsPlaylists).forEach { (name, open) ->
        screenshot(name, then = { open(Key.DirectionRight) }) { Search(source = { titlesSource() }) }
        screenshot("$name-rtl", then = { open(Key.DirectionLeft) }) { Search(direction = LayoutDirection.Rtl, source = { titlesSource() }) }
        screenshot("$name-large", then = { open(Key.DirectionRight) }) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Search(source = { titlesSource() }) }
        }
        screenshot("$name-playing", then = { open(Key.DirectionRight) }) { Search(isPlaying = true, source = { titlesSource() }) }
    }

    /** The line of the keys tells of the menu. */
    @Test
    fun aMovieThatHasAMenuInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("search-title-$language", then = { typed("quiz", listOf(Key.DirectionDown) + List(3) { Key.DirectionRight } + Key.DirectionDown) }) { Search(language = language, source = { titlesSource() }) }
    }

    @Test
    fun nothingFound() = screenshot("search-none", then = { typed("zzz") }) { Search() }

    @Test
    fun theSheetOfThePast() = screenshot("search-sheet", then = { typed("cuisine", listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter)) }) { Search() }

    @Test
    fun longTextsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("search-long-$language", then = { typed("le", listOf(Key.DirectionDown)) }) { Search(language = language, samples = LONG, source = ::longSource) }
    }

    @Test
    fun atFirstInEachLanguage() = TRANSLATED_LANGUAGES.filter { it != "fr" }.forEach { language -> screenshot("search-empty-$language", ::settled) { Search(language = language) } }

    @Test
    fun largerTexts() = screenshot("search-large", then = { typed("le", listOf(Key.DirectionDown, Key.DirectionDown)) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Search() }
    }

    @Test
    fun rightToLeft() = screenshot("search-rtl", then = { typed("le", listOf(Key.DirectionDown)) }) { Search(direction = LayoutDirection.Rtl) }

    private val movies = FakeMovieSearch(listOf("|FR| Le Quiz, le film", "Le long voyage de Gamma au bout de la nuit et du monde entier, version restaurée", "Quiz de minuit"))

    /** The remote on the tab of the movies, then on one of them. */
    @Test
    fun theMovies() = screenshots("search-movies", then = { typed("quiz", listOf(Key.DirectionDown) + List(3) { Key.DirectionRight } + Key.DirectionDown) }) { level ->
        Search(level, source = { searchSource(level, samples = more, movies = movies, programmesOf = ::quizzes) })
    }

    @Test
    fun theTabOfTheMoviesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("search-movies-$language", then = { typed("le", listOf(Key.DirectionDown) + List(3) { Key.DirectionRight }) }) { Search(language = language, source = { searchSource(samples = more, movies = movies) }) }
    }

    @Test
    fun theMoviesInLargerTexts() = screenshot("search-movies-large", then = { typed("quiz", listOf(Key.DirectionDown) + List(3) { Key.DirectionRight } + Key.DirectionDown) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Search(source = { searchSource(samples = more, movies = movies, programmesOf = ::quizzes) }) }
    }

    /** Their list was never read: nothing was looked for in it. */
    @Test
    fun theMoviesNeverRead() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("search-movies-unread-$language", then = { typed("zorgol", listOf(Key.DirectionDown, Key.DirectionDown)) }) { Search(language = language, source = { searchSource(samples = more, movies = FakeMovieSearch(null)) }) }
    }

    @Test
    fun atFirstWithMovies() = screenshot("search-empty-movies", ::settled) { Search(source = { searchSource(samples = more, movies = movies) }) }

    private val series = FakeMovieSearch(listOf("Le Quiz : la série", "La longue nuit", "|FR| Quiz et le lendemain"))

    /** The five tabs, the remote on the last one, then on a series. */
    @Test
    fun theSeries() = screenshots("search-series", then = { typed("quiz", listOf(Key.DirectionDown) + List(4) { Key.DirectionRight } + Key.DirectionDown) }) { level ->
        Search(level, source = { searchSource(level, samples = more, movies = movies, series = series, programmesOf = ::quizzes) })
    }

    @Test
    fun theTabOfTheSeriesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("search-series-$language", then = { typed("quiz", listOf(Key.DirectionDown) + List(4) { Key.DirectionRight }) }) {
            Search(language = language, source = { searchSource(samples = more, movies = movies, series = series, programmesOf = ::quizzes) })
        }
    }

    @Test
    fun theSeriesInLargerTexts() = screenshot("search-series-large", then = { typed("quiz", listOf(Key.DirectionDown) + List(4) { Key.DirectionRight } + Key.DirectionDown) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Search(source = { searchSource(samples = more, movies = movies, series = series, programmesOf = ::quizzes) }) }
    }

    /** Neither list was ever read; the remote on what offers the series. */
    @Test
    fun theSeriesNeverRead() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("search-series-unread-$language", then = { typed("zorgol", listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionDown)) }) {
            Search(language = language, source = { searchSource(samples = more, movies = FakeMovieSearch(null), series = FakeMovieSearch(null)) })
        }
    }

    @Test
    fun atFirstWithSeries() = screenshot("search-empty-series", ::settled) { Search(source = { searchSource(samples = more, movies = movies, series = series) }) }

    private fun recentSource(level: RenderLevel = RenderLevel.STANDARD) = searchSource(
        level, samples = more, history = SampleSearches("rugby", "météo", "le grand débat du mercredi soir sur les régions et leurs budgets", "cuisine", "info", "chat", "orage", "documentaire", "quiz", "voisins").history,
    )

    private fun pressed(key: Key, millis: Long = 50) = pressed(listOf(key), millis)

    private fun pressed(keys: List<Key>, millis: Long = 50) {
        settled()
        keys.forEach {
            compose.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag(SEARCH_TAG))).onLast().performKeyInput { pressKey(it, pressDurationMillis = millis) }
            settled()
        }
    }

    /** Ten of them, as the search opens, then with the remote on the second one. */
    @Test
    fun theLastSearches() {
        screenshot("search-recent-first", ::settled) { Search(source = { recentSource() }) }
        screenshots("search-recent", then = { pressed(listOf(Key.DirectionDown, Key.DirectionDown)) }) { level -> Search(level, source = { recentSource(level) }) }
    }

    @Test
    fun theLastSearchesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("search-recent-$language", then = { pressed(Key.DirectionDown) }) { Search(language = language, source = { recentSource() }) }
        screenshot("search-recent-clear-$language", then = { repeat(11) { pressed(Key.DirectionDown) } }) { Search(language = language, source = { recentSource() }) }
        screenshot("search-recent-menu-$language", then = ::onTheMenuOfASearch) { Search(language = language, source = { recentSource() }) }
    }

    /** What is asked before they all go. */
    @Test
    fun theQuestionOverTheLastSearches() = TRANSLATED_LANGUAGES.forEach { question(it, it) }

    /** A dialog takes the size of the texts of the device alone. */
    @Test
    fun theQuestionOverTheLastSearchesInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        question("large", "fr")
    }

    private fun question(name: String, language: String) {
        val ask = { repeat(11) { pressed(Key.DirectionDown) }; pressed(Key.DirectionCenter) }
        screenshot("search-recent-ask-$name", then = ask) { Search(language = language, source = { recentSource() }) }
        // Given up: it would stay over the next screen.
        compose.onNode(isFocused() and hasAnyAncestor(isDialog())).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
    }

    private fun onTheMenuOfASearch() {
        pressed(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown))
        pressed(Key.DirectionCenter, millis = 700)
    }

    @Test
    fun theLastSearchesInLargerTexts() = listOf<Pair<String, () -> Unit>>(
        "search-recent-large" to { pressed(Key.DirectionDown) },
        "search-recent-clear-large" to { repeat(11) { pressed(Key.DirectionDown) } },
        "search-recent-menu-large" to ::onTheMenuOfASearch,
    ).forEach { (name, then) ->
        screenshot(name, then = then) { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Search(source = { recentSource() }) } }
    }

    @Test
    fun theLastSearchesRightToLeft() {
        screenshot("search-recent-rtl", then = { pressed(Key.DirectionDown) }) { Search(direction = LayoutDirection.Rtl, source = { recentSource() }) }
        screenshot("search-recent-menu-rtl", then = ::onTheMenuOfASearch) { Search(direction = LayoutDirection.Rtl, source = { recentSource() }) }
    }

    @Test
    fun theLastSearchesOverWhatPlays() = screenshot("search-recent-playing", then = ::onTheMenuOfASearch) { Search(isPlaying = true, source = { recentSource() }) }

    private fun longSource() = searchSource(samples = LONG) { sample ->
        if (sample.number == 7) emptyList()
        else listOf(listed(-24 * 60, -60, "Le championnat du monde d'endurance : la course de vingt-quatre heures, résumé et analyses"), listed(-60, 3, "Le Journal"), listed(3 * 24 * 60, 3 * 24 * 60 + 90, "Le Grand Débat"))
    }

    private companion object {
        val LONG = listOf(
            ListedSample(12_345, "Le réseau France Télévisions Grand Est Alsace Champagne-Ardenne Lorraine HD", "FR", "documentary", replayDays = 14),
            ListedSample(7, "Lebensart rund um die Uhr", "DE", "news", replayDays = 7),
        )
    }
}
