package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.tv.movies.OwnLine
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

/** What a viewer makes of the titles of two panels at once, which give the same keys to theirs. */
class OwnTitlesOfAllDataTest {
    private val support = TestAppData()
    private val data get() = support.data
    private val panels = listOf(MoviePanel(), MoviePanel())
    private lateinit var a: String
    private lateinit var b: String

    @AfterTest
    fun stop() {
        support.close()
        panels.forEach { it.close() }
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking {
        withTimeout(60_000) {
            val (first, second) = panels.zip(listOf("A", "B")).map { (panel, name) -> panel.source.resolve().let { data.sources.await().add(name, it.addresses.single(), it.secrets) } }
            a = first
            b = second
            body()
        }
    }

    private suspend fun viewer(): Viewer = data.viewers.id().let { checkNotNull(data.viewers.current.value) }

    private suspend fun MoviesSource.one(source: String, title: String): MovieTitle =
        shown.first { it.notice == null }.categories.filter { it.sourceId == source }.flatMap { inCategory(it, null, null) }.first { it.title == title }

    private suspend fun movie(source: String, title: String) = data.movieData.shownTo(viewer()).one(source, title)

    private fun OwnTitleList.told() = titles.joinToString(" ", "$name[", "]") { (if (it.sourceId == a) "A" else "B") + it.entry.key } + if (isAway) " away" else ""

    private suspend fun OwnTitles.told(): List<String>? = all.first()?.map { it.told() }

    private fun GestureEnd.done() = assertEquals(GestureEnd.Done, this)

    /** What another device says of the profile in use. */
    private suspend fun becomes(isChild: Boolean, ratingCap: Long? = null) {
        val id = viewer().profile.id
        val profiles = data.database.await().profileQueries
        val was = profiles.selectById(id).executeAsOne()
        profiles.receive(was.name, isChild, ratingCap, was.ui_language, was.audio_languages, was.subtitle_languages, was.accent, was.background, was.created_at, 1L, id)
        data.viewers.current.first { it?.profile?.isChild == isChild && (it.profile.ratingCap != null) == (ratingCap != null) }
    }

    /** The first title of both panels, and another one of the first, in the order of the gestures. */
    private suspend fun theyAreTold(own: OwnTitles, a1: MovieTitle, b1: MovieTitle, a2: MovieTitle) {
        val (one, two) = a1.entry.key to a2.entry.key
        assertEquals(one, b1.entry.key)
        for (title in listOf(a1, b1, a2)) own.setFavourite(title, isFavourite = true).done()
        assertEquals(listOf("[A$one B$one A$two]"), own.told())
        own.setFavourite(b1, isFavourite = false).done()
        val favourites = assertNotNull(own.all.first()).single()
        assertEquals(listOf(true, false, true), listOf(a1, b1, a2).map(favourites::has))

        val evening = own.make("Soirée", a1).also { it.end.done() }.line
        own.add(evening, b1).done()
        own.add(evening, a2).done()
        own.add(evening, a1).done()
        own.make("Nuit", b1).end.done()
        own.make("Vide", null).end.done()
        assertEquals(listOf("[A$one A$two]", "Soirée[A$one B$one A$two]", "Nuit[B$one]", "Vide[]"), own.told())

        own.remove(evening, b1).done()
        assertEquals("Soirée[A$one A$two]", own.told()?.get(1))
        own.putBack(evening, b1).done()
        own.rename(evening, "Hiver").done()
        assertEquals("Hiver[A$one B$one A$two]", own.told()?.get(1))
        own.delete(evening).done()
        assertEquals(listOf("[A$one A$two]", "Nuit[B$one]", "Vide[]"), own.told())
        own.rename(evening, "Hiver").done()
        assertEquals("Hiver[A$one B$one A$two]", own.told()?.get(1))
    }

    @Test
    fun theMoviesOfTwoSourcesAreInOneOrder() = test {
        theyAreTold(data.movieData.ownTitles(viewer()), movie(a, "Alpha Road"), movie(b, "Alpha Road"), movie(a, "Delta"))
    }

    @Test
    fun theSeriesOfTwoSourcesAreInOneOrder() = test {
        val series = assertNotNull(data.seriesData.shownTo(viewer())).titles
        theyAreTold(data.seriesData.ownTitles(viewer()), series.one(a, "Alpha Harbour"), series.one(b, "Alpha Harbour"), series.one(a, "Delta"))
    }

    /** What is hidden of a source is not of the other one. */
    @Test
    fun eachSourceHidesItsOwn() = test {
        val own = data.movieData.ownTitles(viewer())
        for (title in listOf(movie(a, "Delta"), movie(b, "Delta"))) own.setFavourite(title, isFavourite = true).done()
        own.setFavourite(MovieTitle(a, checkNotNull(data.movies.await().movie(a, "2003"))), isFavourite = true).done()
        assertEquals(listOf("[A2005 B2005]"), own.told(), "without the adult one")
        following(own.all) { until ->
            until { it?.single()?.titles?.size == 2 }
            assertNotNull(data.movieData.organizerOf(viewer(), a)).hide(mapOf("23" to "Drama")).done()
            assertEquals("[B2005]", until { it?.single()?.titles?.size == 1 }?.single()?.told())
        }
    }

    /** What the screen shows follows what is done with the categories of one of them, and nothing is hidden before. */
    @Test
    fun theCategoriesShownFollowWhatIsDoneWithThoseOfEachSource() = test {
        val source = data.movieData.shownTo(viewer())
        assertEquals(mapOf(a to "A", b to "B"), source.names.first())
        fun MoviesShown.of(id: String) = categories.filter { it.sourceId == id }.mapNotNull { it.key }
        following(source.shown) { until ->
            val before = until { it.notice == null }
            val (first, second) = before.of(b)
            assertEquals(before.of(a), before.of(b))
            assertFalse(source.hidesSome())
            val organizer = assertNotNull(source.organizerOf(b))
            organizer.hide(mapOf(first to "Hidden")).done()
            val after = until { first !in it.of(b) }
            assertEquals(before.of(a), after.of(a))
            assertTrue(source.hidesSome(), "the other source is asked too")
            organizer.show(setOf(first)).done()
            assertEquals(before.of(b), until { first in it.of(b) }.of(b))
            organizer.move(second, after = null, before = first).done()
            assertEquals(listOf(second, first), until { it.of(b).first() == second }.of(b).take(2))
        }
    }

    @Test
    fun whatGoesWithASourceIsNotSaidToBeDone() = test {
        val own = data.movieData.ownTitles(viewer())
        val gone = movie(a, "Alpha Road")
        val stays = movie(b, "Alpha Road")
        for (title in listOf(gone, stays)) own.setFavourite(title, isFavourite = true).done()
        val evening = own.make("Soirée", gone).line
        own.add(evening, stays).done()
        val alone = own.make("Seule", gone).line

        data.sources.await().delete(a)
        val left = listOf("[B2001]", "Soirée[B2001]", "Seule[]")
        assertEquals(left, own.told())
        val ends = listOf(
            own.setFavourite(gone, isFavourite = true), own.setFavourite(gone, isFavourite = false), own.make("Hiver", gone).end, own.add(alone, gone), own.remove(evening, gone), own.putBack(evening, gone),
        )
        assertEquals(List(ends.size) { GestureEnd.Failed }, ends)
        assertEquals(left, own.told(), "and no list was made")
        own.add(alone, stays).done()
        own.rename(alone, "Seule encore").done()
        assertEquals("Seule encore[B2001]", own.told()?.last())
    }

    /** None of its sources has any of them now. */
    @Test
    fun aListIsAwayInAllTheSourcesAlone() = test {
        val own = data.movieData.ownTitles(viewer())
        movie(a, "Delta")
        val away = MovieTitle(b, movie(b, "Delta").entry.copy(key = "gone"))
        val evening = own.make("Soirée", away).line
        assertEquals("Soirée[] away", own.told()?.last())
        own.add(evening, movie(a, "Delta")).done()
        assertEquals("Soirée[A2005]", own.told()?.last())
    }

    /** What is followed is emptied at once, what was made before is neither shown nor changed by it, and all of it is there again after. */
    @Test
    fun aProfileThatBecomesAChildsIsShownNoneOfItAnyMore() = test {
        val movie = movie(a, "Delta")
        val own = data.movieData.ownTitles(viewer())
        val ofOne = assertNotNull(data.movieData.listsOf(viewer(), a))
        own.setFavourite(movie, isFavourite = true).done()
        val evening = own.make("Soirée", movie).line
        following(own.all) { until ->
            assertTrue(until { it?.size == 2 }.orEmpty().all { it.has(movie) })
            becomes(isChild = true)
            until { it == null }
            assertNull(own.told())
            assertNull(data.movieData.ownTitles(viewer()).told())
            assertTrue(ofOne.all.first().all { it.titles.isEmpty() })
            val ends = listOf(
                own.setFavourite(movie, isFavourite = false), own.remove(evening, movie), own.make("Hiver", null).end, own.rename(evening, "Hiver"), own.delete(evening),
                ofOne.setFavourite(movie.entry, isFavourite = false),
            )
            assertEquals(List(ends.size) { GestureEnd.Failed }, ends)
            becomes(isChild = false)
            assertEquals(listOf("[A2005]", "Soirée[A2005]"), until { it != null }?.map { it.told() })
        }
    }

    /** An adult's profile may be given an age limit under the screen too. */
    @Test
    fun aProfileGivenAnAgeLimitIsShownNoneOfItAnyMore() = test {
        val movie = movie(a, "Delta")
        val own = data.movieData.ownTitles(viewer())
        own.setFavourite(movie, isFavourite = true).done()
        following(own.all) { until ->
            until { it?.single()?.has(movie) == true }
            becomes(isChild = false, ratingCap = 12)
            until { it == null }
            assertEquals(GestureEnd.Failed, own.setFavourite(movie, isFavourite = false))
            becomes(isChild = false)
            assertEquals(listOf("[A2005]"), until { it != null }?.map { it.told() })
        }
    }

    /** What is left open of another profile is not for the one in use, and the lists are not the same. */
    @Test
    fun theListsOfAProfileAreNotShownToAnother() = test {
        val movie = movie(a, "Delta")
        val own = data.movieData.ownTitles(viewer())
        own.setFavourite(movie, isFavourite = true).done()
        val former = viewer().profile.id
        assertTrue(data.viewers.source.create("Zoé", null, null).await().isMade)
        val other = data.viewers.all.first { it.size == 2 }.single { it.id != former }.id
        assertTrue(data.viewers.use(other).await())
        assertNull(own.told())
        assertEquals(GestureEnd.Failed, own.setFavourite(movie, isFavourite = false))
        val theirs = data.movieData.ownTitles(viewer())
        assertEquals(listOf("[]"), theirs.told())
        assertFalse(assertNotNull(theirs.all.first()).any { it.line != OwnLine.Favourites })
        assertTrue(data.viewers.use(former).await())
        assertEquals(listOf("[A2005]"), own.told())
    }
}
