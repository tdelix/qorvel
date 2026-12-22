package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.movies.MOVIES_TAG
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The movies reached from the rail, over the whole app, with a fictive Xtream panel. */
@OptIn(ExperimentalTestApi::class)
class MoviesAppTest : ProfilesAppTest() {

    private fun open() {
        graph = app.start()
        app.serveXtream()
        app.answer("/panel/player_api.php#get_vod_categories", """[{"category_id":"21","category_name":"Action"},{"category_id":"22","category_name":"Drame"}]""")
        app.answer(
            "/panel/player_api.php#get_vod_streams",
            """[{"stream_id":2001,"name":"Fictive Film","category_id":"21","container_extension":"mkv"},{"stream_id":2002,"name":"Autre Film","category_id":"22","container_extension":"mp4"}]""",
        )
        runBlocking {
            val resolved = SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD).resolve()
            val id = graph.sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets)
            graph.importer.await().import(id)
        }
        show()
        awaitCursor("Gamma")
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitOnTheRail(entry: String) = compose.waitUntilExactlyOneExists(isFocused() and hasText(entry) and hasAnyAncestor(hasTestTag(RAIL_TAG)), TIMEOUT_MS)

    private fun toTheMovies() {
        toTheRail()
        press(Remote.DOWN)
        awaitOnTheRail("Films")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { has(MOVIES_TAG) }
    }

    @Test
    fun theMoviesOfTheSourceAreReadOnceAndBackLeadsToTheRail() {
        open()
        app.routes()
        toTheMovies()
        await("Drame")
        // Its movies are there without a key.
        await("Fictive Film")
        assertEquals(listOf("get_vod_categories", "get_vod_streams"), app.routes().filter { "get_vod" in it }.map { it.substringAfter('#') })
        press(Remote.DOWN)
        await("Autre Film")
        press(Remote.UP)
        await("Fictive Film")
        press(Remote.RIGHT)
        awaitFocus("Fictive Film")
        // Back: up to the categories, then to the rail, which gives them back.
        back()
        compose.waitForIdle()
        awaitFocus("Action")
        back()
        awaitOnTheRail("Films")
        press(Remote.RIGHT)
        awaitFocus("Action")
        back()
        awaitOnTheRail("Films")
        // Again: the catalogue of the day is there, nothing is asked of the panel.
        app.routes()
        fromTheRailToTheList()
        awaitCursor("Gamma")
        toTheMovies()
        await("Drame")
        assertEquals(emptyList<String>(), app.routes().filter { "get_vod" in it })
    }

    /** Nothing plays: there is only the app to leave. */
    @Test
    fun aLongBackFromTheMoviesWithoutAChannelAsksWhetherToLeave() {
        open()
        toTheMovies()
        await("Drame")
        holdBack()
        compose.waitUntil(TIMEOUT_MS) { has(QUIT_DIALOG_TAG) }
        awaitFocus("Quitter")
        press(Remote.LEFT, Remote.OK)
        awaitNoDialog()
        awaitFocus("Action")
    }

    private fun assertNoMovies() {
        awaitCursor("Gamma")
        toTheRail()
        awaitOnTheRail("TV")
        listOf("Films", "Séries").forEach { assertTrue(it, compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isEmpty()) }
        press(Remote.DOWN)
        awaitOnTheRail("Rechercher")
    }

    @Test
    fun aChildProfileHasNoMovies() {
        open()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        assertNoMovies()
    }

    /** Capped while its movies are open under the rail, a profile is shown none from then on. */
    @Test
    fun aProfileWithAnAgeCapHasNoMovies() {
        open()
        toTheMovies()
        await("Drame")
        back()
        awaitOnTheRail("Films")
        runBlocking {
            val pass = graph.createPin(inUse(), checkNotNull(Pin.of("4826"))).await()
            assertTrue(graph.capRating(inUse(), 12, pass).await())
        }
        compose.waitUntil(TIMEOUT_MS) { !has(MOVIES_TAG) }
        assertNoMovies()
    }
}
