package io.github.zimbrel.qorvel.tv.screenshot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.movies.SampleOwnLists
import io.github.zimbrel.qorvel.tv.movies.SampleSorting
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.series.NEXT_EPISODE_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_CARD_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_LIST_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_PAGE_TAG
import io.github.zimbrel.qorvel.tv.series.SERIES_PLAY_TAG
import io.github.zimbrel.qorvel.tv.series.SampleSeries
import io.github.zimbrel.qorvel.tv.series.SeriesHost
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import kotlinx.coroutines.flow.flowOf
import org.junit.Test

/** The wall of the series and the page of one, over fictive series. */
@OptIn(ExperimentalTestApi::class)
class SeriesScreenshotTest : ScreenshotTest() {

    private val posters = object : LogoLoader {
        override fun cached(logo: Logo, px: Int): ImageBitmap? = null

        override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = logo.address.substringAfterLast('/').toInt().let { if ("still" in logo.address) picture(it, 320, 180) else picture(it, 200, 300) }
    }

    private fun picture(seed: Int, width: Int, height: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.HSVToColor(floatArrayOf(seed * 47f % 360, 0.55f, 0.55f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(floatArrayOf((seed * 47f + 160) % 360, 0.45f, 0.85f)) }
        canvas.drawCircle(width * 0.5f, height * 0.4f, width * 0.25f, paint)
        return bitmap.asImageBitmap()
    }

    private fun sample() = SampleSeries(MoviePosters({ posters }) { Logo.of("http://poster.invalid/${it.key}").takeIf { _ -> it.key != "12" } }).apply {
        all = listOf(alpha, beta) + listOf("Gamma et les siens", "Delta", "Epsilon", "Zeta au loin", "Eta", "Thêta").mapIndexed { at, name -> MovieEntry("${13 + at}", name, "1", "") }
        begun = listOf(BegunMovie(alpha, MovieResume(1_500_000, 2_400_000, 2)), BegunMovie(beta, MovieResume(0, null, 1)))
        resumes.value = mapOf("102" to MovieResume(1_500_000, 2_400_000, 1))
        last = "102"
        seen.value = setOf("101")
        images = mapOf("101" to "http://still.invalid/101", "201" to "http://still.invalid/201")
    }

    /** Twelve seasons, a long title, and an episode in three without a title or without an image. */
    private fun longSample() = sample().apply {
        all = listOf(alpha.copy(name = "Chroniques de la vallée perdue, et de ceux qui avaient promis de ne jamais y revenir"), beta)
        begun = listOf(BegunMovie(all.first(), MovieResume(1_100_000, 2_400_000, 1)))
        val titles = listOf("La brèche", "Un hiver sans lune", "", "Cendres et sel", "Le retour d’Ambroise", "Quatre portes", "Ce que le vieux Gabriel avait caché sous la pierre du puits, et pourquoi personne ne devait le savoir")
        episodes = (1..12).flatMap { season ->
            (1..listOf(10, 12, 13, 12, 10, 8, 14, 12, 9, 10, 11, 6)[season - 1]).map { EpisodeEntry("$season${it + 100}", season, it, titles[(season + it) % titles.size], (40 + it % 4 * 10) * 60_000L, "mkv") }
        } + EpisodeEntry("s1", 0, 1, "Les coulisses", null, "mkv")
        images = episodes.filter { it.title.isNotEmpty() && it.number != 5 }.associate { it.key to "http://still.invalid/${it.key.filter(Char::isDigit)}" }
        last = "2104"
        seen.value = setOf("2101", "2102", "2103")
        resumes.value = mapOf("2104" to MovieResume(1_100_000, 2_400_000, 1))
    }

    @Composable
    private fun Series(made: SampleSeries, language: String = "fr", level: RenderLevel = RenderLevel.STANDARD, direction: LayoutDirection? = null, fontScale: Float = 1f) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalLayoutDirection provides (direction ?: LocalLayoutDirection.current), LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            AppScreen { SeriesHost(remember { made.source() }, level, remember { MoviesPlace() }, onTop = {}, onPlaying = {}) }
        }
    }

    private fun press(key: Key) {
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(key) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
    }

    private fun theWall() {
        compose.waitUntil(5_000) { compose.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() && compose.onAllNodes(hasTestTag("movies-list")).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun awaitTag(tag: String) = compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun theCard() {
        theWall()
        press(Key.DirectionCenter)
        press(Key.DirectionCenter)
        awaitTag(SERIES_CARD_TAG)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    /** The episodes, from the card. */
    private fun thePage() {
        theCard()
        awaitTag(SERIES_LIST_TAG)
        if (compose.onAllNodes(hasTestTag(SERIES_PLAY_TAG)).fetchSemanticsNodes().isNotEmpty()) press(Key.DirectionDown)
        press(Key.DirectionCenter)
        awaitTag(SERIES_PAGE_TAG)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun told(language: String) = when (language) {
        "fr" -> "Trente ans après la crue qui a vidé la vallée, une institutrice y revient avec sa fille et une carte dessinée par son père. Les maisons sont intactes, les horloges arrêtées à la même heure, et quelqu’un entretient encore les jardins. De saison en saison, les anciens habitants reviennent un à un, chacun avec sa version de la dernière nuit."
        "nl" -> "Dertig jaar na de overstroming die de vallei leegmaakte, keert een onderwijzeres terug met haar dochter en een door haar vader getekende kaart. De huizen zijn ongeschonden en iemand onderhoudt nog steeds de tuinen."
        "de" -> "Dreißig Jahre nach der Flut, die das Tal leerte, kehrt eine Lehrerin mit ihrer Tochter und einer von ihrem Vater gezeichneten Karte zurück. Die Häuser sind unversehrt, die Uhren zur selben Stunde stehen geblieben, und jemand pflegt noch immer die Gärten. Staffel für Staffel kehren die früheren Bewohner einzeln zurück, jeder mit seiner eigenen Fassung der letzten Nacht."
        "es" -> "Treinta años después de la crecida que vació el valle, una maestra vuelve con su hija y un mapa dibujado por su padre. Las casas están intactas, los relojes parados a la misma hora, y alguien cuida todavía los jardines."
        else -> "Thirty years after the flood that emptied the valley, a schoolteacher comes back with her daughter and a map drawn by her father. The houses are untouched, the clocks stopped at the same hour, and someone still tends the gardens."
    }

    private fun SampleSeries.told(language: String = "fr") = apply { summaries = mapOf("11" to this@SeriesScreenshotTest.told(language)) }

    private fun SampleSeries.neverBegun() = apply { last = null; seen.value = emptySet(); resumes.value = emptyMap(); begun = emptyList() }

    @Test
    fun theCardInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("series-card-$language", then = ::theCard) { Series(sample().told(language), language) } }

    /** The texts that take the most room. */
    @Test
    fun theCardInLargerTexts() {
        screenshot("series-card-large", then = ::theCard) { Series(sample().told("de"), "de", fontScale = 2f) }
        screenshot("series-card-large-long", then = ::theCard) { Series(longSample().told("de"), "de", fontScale = 2f) }
    }

    /** An episode without a number is told by its name, which gives its end up for where it stopped. */
    @Test
    fun theCardOfAnEpisodeWithALongName() {
        fun made(language: String) = sample().told(language).apply {
            episodes = listOf(EpisodeEntry("n1", 1, null, "Ce que le vieux Gabriel avait caché sous la pierre du puits, et pourquoi personne ne devait le savoir", 7_200_000, "mkv"))
            last = "n1"
            resumes.value = mapOf("n1" to MovieResume(4_845_000, 7_200_000, 1))
        }
        screenshot("series-card-named", then = ::theCard) { Series(made("fr")) }
        screenshot("series-card-named-large", then = ::theCard) { Series(made("fr"), fontScale = 2f) }
        screenshot("series-card-named-large-de", then = ::theCard) { Series(made("de"), "de", fontScale = 2f) }
        screenshot("series-card-named-rtl", then = ::theCard) { Series(made("fr"), direction = LayoutDirection.Rtl) }
    }

    @Test
    fun theCardOtherwise() {
        screenshot("series-card-rtl", then = ::theCard) { Series(sample().told(), direction = LayoutDirection.Rtl) }
        screenshot("series-card-long", then = ::theCard) { Series(longSample().told()) }
        screenshot("series-card-never", then = ::theCard) { Series(sample().told().neverBegun()) }
        screenshot("series-card-over", then = ::theCard) { Series(overSample().told()) }
        screenshot("series-card-without", then = ::theCard) { Series(sample()) }
        screenshot("series-card-episodes", then = { theCard(); press(Key.DirectionDown) }) { Series(sample().told()) }
    }

    private fun SampleSeries.withLists() = apply { lists = SampleOwnLists(emptyList(), "Soirée" to listOf(beta), "Avec les enfants, le dimanche après-midi" to emptyList()) }

    private fun onTheFavourite() { theCard(); repeat(2) { press(Key.DirectionDown) } }

    /** What its page does with the lists of the profile, as that of a movie. */
    @Test
    fun theListsOnTheCard() {
        screenshot("series-card-lists", then = ::theCard) { Series(sample().told().withLists()) }
        screenshot("series-card-lists-large", then = ::onTheFavourite) { Series(longSample().told().withLists(), fontScale = 2f) }
        screenshot("series-card-lists-rtl", then = ::onTheFavourite) { Series(sample().told().withLists(), direction = LayoutDirection.Rtl) }
        screenshot("series-card-playlists", then = { onTheFavourite(); press(Key.DirectionRight); press(Key.DirectionCenter) }) { Series(sample().told().withLists()) }
    }

    @Test
    fun theWallOfACategory() = screenshot("series-wall", then = { theWall(); press(Key.DirectionDown) }) { Series(sample()) }

    /** Above it, what the catalogue told of the series that has the remote. */
    @Test
    fun whatIsToldAboveTheWall() {
        fun onTheFirst() { theWall(); press(Key.DirectionCenter) }
        screenshot("series-wall-told", then = ::onTheFirst) { Series(sample().told().neverBegun()) }
        screenshot("series-wall-told-large", then = ::onTheFirst) { Series(longSample().told("de").neverBegun(), "de", fontScale = 2f) }
    }

    /** The best rated are said of series, and not of movies. */
    @Test
    fun howTheSeriesAreSorted() = screenshot("series-sort-menu", then = {
        theWall()
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
    }) { Series(sample().apply { sorts = SampleSorting(TitleSort(TitleOrder.RATING)) }) }

    /** The latest are not only the new ones: it is said beside them, on two lines. */
    @Test
    fun whatTheLatestSeriesAre() {
        fun theOrders() { theWall(); press(Key.DirectionDown); press(Key.DirectionRight); press(Key.DirectionUp); press(Key.DirectionCenter) }
        fun latest() = sample().apply { sorts = SampleSorting(TitleSort(TitleOrder.ADDED)) }
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("series-sort-added-$language", then = ::theOrders) { Series(latest(), language) } }
        screenshot("series-sort-added-large", then = ::theOrders) { Series(latest(), "de", fontScale = 2f) }
    }

    @Test
    fun theSeriesBegun() = screenshot("series-begun", then = ::theWall) { Series(sample()) }

    /** What its line says is of the series, not of the movies. */
    @Test
    fun noFavouriteYet() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("series-favourites-empty-$language", then = { theWall(); press(Key.DirectionDown) }) { Series(sample().apply { lists = SampleOwnLists() }, language) }
    }

    @Test
    fun thePageAtEachLevel() = screenshots("series-page", then = ::thePage) { Series(sample(), level = it) }

    @Test
    fun theSeasonUnderTheRemote() = screenshot("series-page-season", then = { thePage(); press(Key.DirectionLeft); press(Key.DirectionDown) }) { Series(sample()) }

    @Test
    fun aLongSeriesOfManySeasons() = screenshot("series-page-long", then = ::thePage) { Series(longSample()) }

    @Test
    fun aSingleSeason() = screenshot("series-page-single", then = ::thePage) { Series(longSample().apply { episodes = episodes.filter { it.season == 2 } }) }

    /** The last episode of all was seen. */
    private fun overSample() = sample().apply { last = "202"; seen.value = episodes.map { it.key }.toSet(); resumes.value = emptyMap() }

    @Test
    fun aSeriesThatIsOver() {
        val made = overSample()
        screenshot("series-page-over", then = ::thePage) { Series(made) }
    }

    @Test
    fun aSeriesOverInEachLanguage() = TRANSLATED_LANGUAGES.filter { it != "fr" }.forEach { language ->
        val made = overSample()
        screenshot("series-page-over-$language", then = ::thePage) { Series(made, language) }
    }

    @Test
    fun thePageInEachLanguage() = TRANSLATED_LANGUAGES.filter { it != "fr" }.forEach { language -> screenshot("series-page-$language", then = ::thePage) { Series(sample(), language) } }

    @Test
    fun thePageFromRightToLeft() = screenshot("series-page-rtl", then = ::thePage) { Series(sample(), direction = LayoutDirection.Rtl) }

    @Test
    fun thePageInLargerTexts() = screenshot("series-page-large", then = ::thePage) { Series(sample(), fontScale = 2f) }

    /** The episode under the remote has ended. */
    private fun theNextOne(made: SampleSeries) {
        thePage()
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { made.engine.state.value == PlaybackState.Playing }
        compose.runOnIdle { made.engine.stop() }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(NEXT_EPISODE_TAG)).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    @Test
    fun theNextEpisodeInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        val made = sample()
        screenshot("series-next-$language", then = { theNextOne(made) }) { Series(made, language) }
    }

    @Test
    fun theNextEpisodeOtherwise() {
        val large = sample()
        screenshot("series-next-large", then = { theNextOne(large) }) { Series(large, "de", fontScale = 2f) }
        val begun = sample().apply { resumes.value += "103" to MovieResume(1_200_000, 2_460_000, 1) }
        screenshot("series-next-begun", then = { theNextOne(begun) }) { Series(begun) }
        val swapped = sample()
        screenshot("series-next-rtl", then = { theNextOne(swapped) }) { Series(swapped, direction = LayoutDirection.Rtl) }
    }

    @Test
    fun theEpisodesThatFail() {
        screenshot("series-card-failed", then = ::theCard) { Series(sample().told().apply { answers += flowOf(SeriesEpisodes.Known(null, isReading = false, hasFailed = true)) }) }
        screenshot("series-card-wait", then = ::theCard) { Series(sample().told().apply { answers += flowOf(SeriesEpisodes.Known(null, isReading = false, hasFailed = true, mustWait = true)) }) }
        screenshot("series-card-stale", then = ::theCard) { Series(sample().told().apply { answers += flowOf(SeriesEpisodes.Known(episodes, isReading = false, hasFailed = true)) }) }
        screenshot("series-page-stale", then = ::thePage) { Series(sample().apply { answers += flowOf(SeriesEpisodes.Known(episodes, isReading = false, hasFailed = true)) }) }
    }

    @Test
    fun theEpisodesOnTheirWay() = screenshot("series-card-loading", then = ::theCard) { Series(sample().told().apply { answers += flowOf(SeriesEpisodes.Known(null, isReading = true)) }) }
}
