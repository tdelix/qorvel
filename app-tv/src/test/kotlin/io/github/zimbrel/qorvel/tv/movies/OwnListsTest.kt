package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** The favourites and the playlists of the movies in their column, and the menu of a poster: the keys, the notices, and where the remote is. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class OwnListsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val films = listOf("Alpha", "Beta", "Gamma", "Delta").mapIndexed { index, name -> MovieEntry("$index", name, "a", "mkv") }
    private val alpha = films[0]
    private val beta = films[1]
    private val gamma = films[2]
    private var begun = emptyList<BegunMovie>()
    private var tops = 0
    private lateinit var activity: ActivityController<ComponentActivity>

    private object NoPoster : LogoLoader {
        override fun cached(logo: Logo, px: Int): ImageBitmap? = null
        override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = awaitCancellation()
    }

    private fun show(lists: OwnLists?) {
        val source = MoviesSource(
            catalogue = flowOf(CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)),
            categories = { listOf(MovieCategory("a", "Action"), MovieCategory(null, "Sans catégorie")) },
            inCategory = { key, _ -> flowOf(MoviePage(films.filter { it.categoryKey == key }, isWhole = true)) },
            begun = flowOf(begun),
            resumeOf = { null },
            posters = MoviePosters({ NoPoster }) { null },
            detailsOf = { null },
            player = MoviePlayerSource({ FakePlaybackEngine() }, { _, _ -> error("no stream here") }, { _, _, _ -> }, {}, { null }, emptyFlow()),
            leaveBegun = { suspend { true } },
            lists = lists,
        )
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { MoviesScreen(source, RenderLevel.STANDARD, MoviesPlace(), onTop = { tops++ }, onPlay = { _, _ -> }) } }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    /** What is under a dialog keeps its focus. */
    private fun inFront() = if (compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()) isFocused() else isFocused() and hasAnyAncestor(isDialog())

    private fun press(first: Key, second: Key? = null, third: Key? = null, millis: Long = 50) = listOfNotNull(first, second, third).forEach { key ->
        compose.onAllNodes(inFront()).onLast().performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun on() = compose.onAllNodes(inFront()).fetchSemanticsNodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    private fun awaitOn(text: String) = try {
        compose.waitUntil(5_000) { on() == listOf(text) }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("on ${on()}, not on $text", e)
    }

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) = try {
        compose.waitUntilAtLeastOneExists(hasText(text), 5_000)
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("no $text", e)
    }

    private fun column(vararg names: String): List<String> = names.mapNotNull { name ->
        compose.onAllNodes(hasText(name)).fetchSemanticsNodes().firstOrNull { it.boundsInRoot.left < ScreenBand.WIDTH.value }?.let { name to it.boundsInRoot.top }
    }.sortedBy { it.second }.map { it.first }

    /** The menu of what the remote is on, which is on its line [entry] once it is reached. */
    private fun choose(entry: String) {
        press(Key.DirectionCenter, millis = HELD)
        compose.waitUntilExactlyOneExists(hasTestTag(MENU_TAG), 5_000)
        reach(entry)
    }

    private fun reach(entry: String) {
        val on = hasTestTag(MENU_CURSOR_TAG) and hasText(entry)
        repeat(10) { if (compose.onAllNodes(on).fetchSemanticsNodes().isEmpty()) press(Key.DirectionDown) }
        compose.onNode(on).assertExists()
        press(Key.DirectionCenter)
    }

    private fun name(text: String) {
        val field = hasSetTextAction() and hasAnyAncestor(isDialog())
        compose.waitUntilExactlyOneExists(field, 5_000)
        compose.onNode(field).performTextReplacement(text)
        compose.onNode(field).performImeAction()
        compose.waitUntil(5_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun theLinesOfTheProfileComeBeforeTheCategories() {
        begun = listOf(BegunMovie(alpha, MovieResume(60_000, 600_000, 1)))
        show(SampleOwnLists(listOf(beta), "Soirée" to listOf(gamma), "Hiver" to emptyList()))
        await("Soirée")
        assertEquals(
            listOf("À reprendre", "Favoris", "Soirée", "Hiver", "+ Nouvelle playlist", "Action", "Sans catégorie"),
            column("Action", "Sans catégorie", "Favoris", "Hiver", "Soirée", "+ Nouvelle playlist", "À reprendre"),
        )
        awaitOn("À reprendre")
        press(Key.DirectionDown)
        awaitOn("Favoris")
        await("Beta")
        press(Key.DirectionDown)
        awaitOn("Soirée")
        await("Gamma")
        press(Key.DirectionRight)
        awaitOn("Gamma")
        press(Key.DirectionLeft)
        awaitOn("Soirée")
    }

    @Test
    fun withoutFavouritesTheScreenOpensOnTheFirstCategory() {
        show(SampleOwnLists(emptyList(), "Soirée" to listOf(gamma)))
        awaitOn("Action")
        await("Delta")
    }

    @Test
    fun withFavouritesTheScreenOpensOnThem() {
        show(SampleOwnLists(listOf(beta)))
        awaitOn("Favoris")
        await("Beta")
        assertFalse(exists("Delta"))
    }

    /** Neither OK nor the arrow leaves the line, and nothing is on its way. */
    @Test
    fun anEmptyLineSaysHowToFillIt() {
        show(SampleOwnLists())
        awaitOn("Action")
        press(Key.DirectionUp, Key.DirectionUp)
        awaitOn("Favoris")
        await("Aucun film ici. Pour en ajouter un : OK long sur son affiche.")
        await("Gauche ou Retour : menu principal")
        press(Key.DirectionRight, Key.DirectionCenter)
        awaitOn("Favoris")
        press(Key.DirectionLeft)
        assertEquals(1, tops)
    }

    @Test
    fun aListTheCatalogueHasNothingOfSaysSo() {
        val lists = SampleOwnLists()
        lists.all.value = listOf(OwnList(OwnLine.Favourites, "", emptyList(), isAway = true))
        show(lists)
        awaitOn("Action")
        press(Key.DirectionUp, Key.DirectionUp)
        await("Aucun de ces films n’est dans le catalogue de cette source. Ils réapparaîtront dès qu’ils y seront.")
    }

    @Test
    fun aPosterIsMadeAFavouriteAndTakenOut() {
        val lists = SampleOwnLists()
        show(lists)
        press(Key.DirectionRight, Key.DirectionRight)
        awaitOn("Beta")
        choose("Ajouter aux favoris")
        await("Ajouté aux favoris : Beta")
        awaitOn("Beta")
        assertEquals("[Beta]", lists.told)
        choose("Retirer des favoris")
        await("Retiré des favoris : Beta")
        awaitOn("Beta")
        assertEquals("[]", lists.told)
        assertFalse("as for a channel", exists("Retour : annuler"))
    }

    /** To the next one, to the one before, then to the line, which says how to fill it. */
    @Test
    fun inTheFavouritesTheRemoteGoesToTheNeighbourOfTheOneTakenOut() {
        show(SampleOwnLists(listOf(alpha, beta, gamma)))
        awaitOn("Favoris")
        press(Key.DirectionRight, Key.DirectionRight)
        awaitOn("Beta")
        choose("Retirer des favoris")
        awaitOn("Gamma")
        choose("Retirer des favoris")
        awaitOn("Alpha")
        choose("Retirer des favoris")
        awaitOn("Favoris")
        await("Aucun film ici. Pour en ajouter un : OK long sur son affiche.")
    }

    @Test
    fun aPosterGoesInAPlaylistOnce() {
        val lists = SampleOwnLists(emptyList(), "Soirée" to listOf(gamma), "Hiver" to emptyList())
        show(lists)
        press(Key.DirectionRight)
        awaitOn("Alpha")
        choose("Ajouter à une playlist…")
        await("Ajouter « Alpha » à…")
        assertTrue(exists("1 film"))
        reach("Hiver")
        await("Ajouté à « Hiver » : Alpha")
        awaitOn("Alpha")
        assertEquals("[], Soirée[Gamma], Hiver[Alpha]", lists.told)
        choose("Ajouter à une playlist…")
        await("déjà dedans")
        reach("Hiver")
        await("Déjà dans « Hiver » : Alpha")
        assertEquals(listOf("add 1 Alpha"), lists.written)
    }

    @Test
    fun aPlaylistIsMadeFromAPosterWhichKeepsTheRemote() {
        val lists = SampleOwnLists()
        show(lists)
        press(Key.DirectionRight)
        awaitOn("Alpha")
        choose("Ajouter à une playlist…")
        reach("Nouvelle playlist")
        name("Soirée")
        await("Playlist créée : Soirée")
        awaitOn("Alpha")
        assertEquals("[], Soirée[Alpha]", lists.told)
        assertEquals(listOf("Favoris", "Soirée", "+ Nouvelle playlist", "Action"), column("Favoris", "Soirée", "+ Nouvelle playlist", "Action"))
    }

    @Test
    fun aPlaylistIsMadeFromItsLineAndTheRemoteGoesToIt() {
        show(SampleOwnLists())
        press(Key.DirectionUp)
        awaitOn("+ Nouvelle playlist")
        await("OK : la nommer et la créer · Gauche : menu principal")
        press(Key.DirectionRight)
        awaitOn("+ Nouvelle playlist")
        press(Key.DirectionCenter)
        name("Soirée")
        await("Playlist créée : Soirée")
        awaitOn("Soirée")
        await("Aucun film ici. Pour en ajouter un : OK long sur son affiche.")
    }

    @Test
    fun aRemovalFromAPlaylistIsTakenBackByBack() {
        val lists = SampleOwnLists(emptyList(), "Soirée" to listOf(alpha, beta))
        show(lists)
        awaitOn("Action")
        press(Key.DirectionUp, Key.DirectionUp)
        awaitOn("Soirée")
        press(Key.DirectionRight)
        awaitOn("Alpha")
        choose("Retirer de la playlist")
        await("Retiré de « Soirée » : Alpha")
        awaitOn("Beta")
        back()
        awaitOn("Alpha")
        assertEquals("[], Soirée[Alpha Beta]", lists.told)
        // To the last one: its line takes the remote, and Back gives it back.
        choose("Retirer de la playlist")
        awaitOn("Beta")
        choose("Retirer de la playlist")
        awaitOn("Soirée")
        back()
        awaitOn("Beta")
        assertEquals("[], Soirée[Beta]", lists.told)
        press(Key.DirectionLeft)
        awaitOn("Soirée")
    }

    @Test
    fun aPlaylistIsRenamedUnderTheRemote() {
        val lists = SampleOwnLists(emptyList(), "Soirée" to listOf(alpha), "Hiver" to emptyList())
        show(lists)
        awaitOn("Action")
        press(Key.DirectionUp, Key.DirectionUp, Key.DirectionUp)
        awaitOn("Soirée")
        choose("Renommer la playlist")
        compose.waitUntilExactlyOneExists(hasSetTextAction() and hasAnyAncestor(isDialog()), 5_000)
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("hiver")
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performImeAction()
        await("Une autre playlist porte déjà ce nom.")
        name("Été")
        await("Playlist renommée : Été")
        awaitOn("Été")
        await("Alpha")
        assertEquals(listOf("rename 0 Été"), lists.written)
    }

    @Test
    fun aDeletedPlaylistLeavesTheRemoteToTheNextOneUntilBack() {
        val lists = SampleOwnLists(emptyList(), "Soirée" to listOf(alpha), "Hiver" to emptyList())
        show(lists)
        awaitOn("Action")
        press(Key.DirectionUp, Key.DirectionUp, Key.DirectionUp)
        awaitOn("Soirée")
        choose("Supprimer la playlist")
        await("Ses films restent dans le catalogue et dans vos favoris.")
        press(Key.DirectionLeft, Key.DirectionCenter)
        await("Playlist supprimée : Soirée")
        awaitOn("Hiver")
        back()
        awaitOn("Soirée")
        await("Alpha")
        assertEquals("[], Soirée[Alpha], Hiver[]", lists.told)
        choose("Supprimer la playlist")
        press(Key.DirectionCenter)
        awaitOn("Soirée")
        assertEquals("kept", 2, lists.written.size)
    }

    @Test
    fun whatCannotBeWrittenIsSaidAndMovesNothing() {
        val lists = SampleOwnLists(listOf(alpha, beta))
        lists.end = GestureEnd.WrongTime
        show(lists)
        awaitOn("Favoris")
        press(Key.DirectionRight)
        choose("Retirer des favoris")
        await("Rien n’a été modifié : la date et l’heure de cet appareil sont fausses.")
        awaitOn("Alpha")
        assertEquals("[Alpha Beta]", lists.told)
    }

    @Test
    fun aProfileWithoutListsHasNeitherTheLinesNorTheMenu() {
        show(lists = null)
        awaitOn("Action")
        assertFalse(exists("Favoris") || exists("+ Nouvelle playlist"))
        press(Key.DirectionRight)
        awaitOn("Alpha")
        press(Key.DirectionCenter, millis = HELD)
        assertTrue(compose.onAllNodes(hasTestTag(MENU_TAG)).fetchSemanticsNodes().isEmpty())
    }

    private companion object {
        /** A long OK. */
        const val HELD = 800L
    }
}
