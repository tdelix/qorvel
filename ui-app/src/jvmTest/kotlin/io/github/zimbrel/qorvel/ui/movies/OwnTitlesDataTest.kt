package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.OwnList
import io.github.zimbrel.qorvel.tv.movies.OwnLists
import io.github.zimbrel.qorvel.tv.movies.addOnce
import io.github.zimbrel.qorvel.tv.movies.isFavourite
import io.github.zimbrel.qorvel.tv.movies.playlists
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.Viewer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** What a viewer makes of the movies and of the series of the phone and of the PC, by what the TV writes it with, over a fictive panel. */
class OwnTitlesDataTest {
    private val support = TestAppData()
    private val data get() = support.data
    private val panel = MoviePanel()

    @AfterTest
    fun stop() {
        support.close()
        panel.close()
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun add(): String {
        val resolved = panel.source.resolve()
        return data.sources.await().add("Panel", resolved.addresses.single(), resolved.secrets)
    }

    private suspend fun viewer(): Viewer = data.viewers.id().let { checkNotNull(data.viewers.current.value) }

    private suspend fun MoviesSource.whole(): MoviesShown = shown.first { it.notice != MoviesNotice.LOADING && it.notice != MoviesNotice.COMING }

    private suspend fun MoviesSource.named(): List<String?> = whole().categories.map { it.name }

    private suspend fun MoviesSource.one(title: String): MovieEntry = whole().categories.flatMap { inCategory(it, null, null) }.first { it.title == title }.entry

    private suspend fun OwnLists.now(): List<OwnList> = all.first()

    private suspend fun OwnLists.told(): List<String> = now().map { list -> "${list.name}[${list.titles.joinToString(" ") { it.key }}]${if (list.isAway) " away" else ""}" }

    private fun GestureEnd.done() = assertEquals(GestureEnd.Done, this)

    /** The same from the first gesture to the last, [lists] being those of the movies or of the series. */
    private suspend fun theyAreMade(lists: OwnLists, first: MovieEntry, second: MovieEntry) {
        assertEquals(listOf("[]"), lists.told())
        lists.setFavourite(second, isFavourite = true).done()
        lists.setFavourite(first, isFavourite = true).done()
        assertEquals(listOf("[${second.key} ${first.key}]"), lists.told())
        assertTrue(lists.now().isFavourite(first))
        lists.setFavourite(second, isFavourite = false).done()
        assertFalse(lists.now().isFavourite(second))

        val made = lists.make("Soirée", first).also { it.end.done() }.line
        lists.addOnce(lists.now().playlists.single(), second).done()
        val full = lists.now().playlists.single()
        assertTrue(full.has(second))
        lists.addOnce(full, second).done()
        assertEquals("Soirée[${first.key} ${second.key}]", lists.told().last())
        lists.remove(made, first).done()
        assertEquals("Soirée[${second.key}]", lists.told().last())
        lists.putBack(made, first).done()
        lists.rename(made, "Hiver").done()
        assertEquals("Hiver[${first.key} ${second.key}]", lists.told().last(), "back where it was")
        lists.delete(made).done()
        assertEquals(emptyList(), lists.now().playlists)
        assertEquals(GestureEnd.Failed, lists.add(made, first), "it is there no more")
        lists.rename(made, "Hiver").done()
        assertEquals("Hiver[${first.key} ${second.key}]", lists.told().last())
    }

    @Test
    fun theMoviesAreFavouritesAndPutInPlaylists() = test {
        val id = add()
        val movies = data.movieData.shownTo(viewer())
        theyAreMade(assertNotNull(data.movieData.listsOf(viewer(), id)), movies.one("Alpha Road"), movies.one("Delta"))
        assertEquals(listOf("[]"), assertNotNull(data.seriesData.listsOf(viewer(), id)).told(), "none of them is of the series")
    }

    @Test
    fun theSeriesAreFavouritesAndPutInPlaylists() = test {
        val id = add()
        val series = assertNotNull(data.seriesData.shownTo(viewer())).titles
        theyAreMade(assertNotNull(data.seriesData.listsOf(viewer(), id)), series.one("Alpha Harbour"), series.one("Delta"))
        assertEquals(listOf("[]"), assertNotNull(data.movieData.listsOf(viewer(), id)).told(), "none of them is of the movies")
    }

    private suspend fun theyAreArranged(organizer: CategoryOrganizer, named: suspend () -> List<String?>, first: Pair<String, String>, last: Pair<String, String>) {
        val before = named()
        assertFalse(organizer.hidesSome())
        organizer.move(last.first, after = null, before = first.first).done()
        assertEquals(listOf(last.second, first.second), named().take(2))
        assertEquals(GestureEnd.Failed, organizer.move(last.first, after = "none", before = null), "next to one that is not there")
        organizer.hide(mapOf(last)).done()
        assertEquals(before - last.second, named())
        assertTrue(organizer.hidesSome())
        organizer.show(setOf(last.first)).done()
        assertFalse(organizer.hidesSome())
        assertEquals(listOf(last.second, first.second), named().take(2), "where it was moved")
    }

    @Test
    fun theCategoriesAreMovedHiddenAndShownAgain() = test {
        val id = add()
        val movies = data.movieData.shownTo(viewer())
        theyAreArranged(assertNotNull(data.movieData.organizerOf(viewer(), id)), { movies.named() }, "21" to "Action", "23" to "Drama")
        val series = assertNotNull(data.seriesData.shownTo(viewer())).titles
        theyAreArranged(assertNotNull(data.seriesData.organizerOf(viewer(), id)), { series.named() }, "31" to "Police", "33" to "Drama")
    }

    /** What is hidden is hidden there too, and what is for adults. */
    @Test
    fun onlyTheTitlesTheViewerIsShownAreInItsLists() = test {
        val id = add()
        val movies = data.movieData.shownTo(viewer())
        val lists = assertNotNull(data.movieData.listsOf(viewer(), id))
        val delta = movies.one("Delta")
        lists.setFavourite(delta, isFavourite = true).done()
        lists.setFavourite(checkNotNull(data.movies.await().movie(id, "2003")), isFavourite = true).done()
        assertEquals(listOf("[${delta.key}]"), lists.told())
        assertNotNull(data.movieData.organizerOf(viewer(), id)).hide(mapOf("23" to "Drama")).done()
        assertEquals(listOf("[]"), lists.told())
    }

    /** Without being asked for again. */
    @Test
    fun whatIsFollowedChangesAsACategoryIsHidden() = test {
        val id = add()
        val delta = data.movieData.shownTo(viewer()).one("Delta")
        val lists = assertNotNull(data.movieData.listsOf(viewer(), id))
        val organizer = assertNotNull(data.movieData.organizerOf(viewer(), id))
        lists.setFavourite(delta, isFavourite = true).done()
        following(lists.all) { until ->
            until { it.isFavourite(delta) }
            organizer.hide(mapOf("23" to "Drama")).done()
            until { !it.isFavourite(delta) }
            organizer.show(setOf("23")).done()
            until { it.isFavourite(delta) }
        }
    }

    @Test
    fun aChildAndAProfileWithAnAgeCapHaveNone() = test {
        val id = add()
        val adult = viewer()
        for (viewer in listOf(adult.copy(profile = adult.profile.copy(isChild = true)), adult.copy(profile = adult.profile.copy(ratingCap = 12)))) {
            assertNull(data.movieData.listsOf(viewer, id))
            assertNull(data.seriesData.listsOf(viewer, id))
            assertNull(data.movieData.organizerOf(viewer, id))
            assertNull(data.seriesData.organizerOf(viewer, id))
        }
    }

    /** One that is open as its source goes may still ask for more: nothing is said to be done of it. The list that it was in stays, and is changed as any other. */
    @Test
    fun aTitleGoesWithItsSource() = test {
        val id = add()
        val movie = data.movieData.shownTo(viewer()).one("Delta")
        val lists = assertNotNull(data.movieData.listsOf(viewer(), id))
        lists.setFavourite(movie, isFavourite = true).done()
        val made = lists.make("Soirée", movie).also { it.end.done() }.line
        assertEquals(listOf("[${movie.key}]", "Soirée[${movie.key}]"), lists.told())

        data.sources.await().delete(id)
        assertEquals(listOf("[]", "Soirée[]"), lists.told(), "gone, and not only away")
        for (isFavourite in listOf(true, false)) assertEquals(GestureEnd.Failed, lists.setFavourite(movie, isFavourite))
        assertEquals(GestureEnd.Failed, lists.make("Hiver", movie).end)
        assertEquals(listOf(GestureEnd.Failed, GestureEnd.Failed, GestureEnd.Failed), listOf(lists.add(made, movie), lists.remove(made, movie), lists.putBack(made, movie)))
        assertEquals(GestureEnd.Failed, assertNotNull(data.movieData.organizerOf(viewer(), id)).hide(mapOf("23" to "Drama")))
        assertEquals(listOf("[]", "Soirée[]"), lists.told())
        lists.rename(made, "Hiver").done()
        lists.rename(made, "Soirée").done()
        assertEquals(made, lists.now().playlists.single().line)
    }

    /** The lists are read, and the catalogue is not asked for. */
    @Test
    fun aCatalogueThatWasNeverReadHasThemAway() = test {
        val id = add()
        val lists = assertNotNull(data.movieData.listsOf(viewer(), id))
        lists.setFavourite(MovieEntry("2005", "Delta", "23", "mp4"), isFavourite = true).done()
        assertEquals(listOf("[] away"), lists.told())
        assertEquals(emptyList(), panel.moviesAsked())
        data.movieData.shownTo(viewer()).whole()
        assertEquals(listOf("[2005]"), lists.told())
    }
}
