package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.groundOf
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.robolectric.annotation.GraphicsMode

/** The categories of the movies hidden and moved from their column, as the groups of the list are: the keys, the notices, and where the remote is. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class CategoryOrganizingTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var all = listOf("Action", "Drame", "Humour").mapIndexed { index, name -> MovieCategory("$index", name) }
    private val hidden = mutableSetOf<String>()
    private var hasUncategorised = false
    private val begun = MutableStateFlow(emptyList<BegunMovie>())
    private val written = mutableListOf<String>()
    private var tops = 0
    private var end: GestureEnd = GestureEnd.Done

    /** What is written waits for it. */
    private var gate: CompletableDeferred<Unit>? = null
    private lateinit var activity: ActivityController<ComponentActivity>

    private val organizer = object : CategoryOrganizer {
        private suspend fun ended(what: String, change: () -> Unit): GestureEnd {
            written += what
            gate?.await()
            if (end == GestureEnd.Done) change()
            return end
        }

        override suspend fun hidesSome() = hidden.isNotEmpty()
        override suspend fun hide(names: Map<String, String>) = ended("hide ${names.values.joinToString()}") { hidden += names.keys }
        override suspend fun show(keys: Set<String>) = ended("show ${keys.joinToString()}") { hidden -= keys }
        override suspend fun move(key: String, after: String?, before: String?) = ended("move $key $after $before") {
            val moved = all.first { it.key == key }
            val others = all - moved
            val at = after?.let { wanted -> others.indexOfFirst { it.key == wanted } + 1 } ?: 0
            all = others.take(at) + moved + others.drop(at)
        }
    }

    private object NoPoster : LogoLoader {
        override fun cached(logo: Logo, px: Int): ImageBitmap? = null
        override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = awaitCancellation()
    }

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr, organizer: CategoryOrganizer? = this.organizer) {
        val source = MoviesSource(
            catalogue = flowOf(CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)),
            categories = { all.filter { it.key !in hidden } + if (hasUncategorised) listOf(MovieCategory(null, "Sans catégorie")) else emptyList() },
            inCategory = { key, _ -> flowOf(MoviePage(listOf(MovieEntry("f$key", "Film de $key", key, "mkv")), isWhole = true)) },
            begun = begun,
            leaveBegun = { movie ->
                gate?.await()
                begun.value = begun.value.filter { it.movie != movie }
                suspend { true }
            },
            resumeOf = { null },
            posters = MoviePosters({ NoPoster }) { null },
            detailsOf = { null },
            player = MoviePlayerSource({ FakePlaybackEngine() }, { _, _ -> error("no stream here") }, { _, _, _ -> }, {}, { null }, emptyFlow()),
            organizer = organizer,
        )
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) { MoviesScreen(source, RenderLevel.STANDARD, MoviesPlace(), onTop = { tops++ }, onPlay = { _, _ -> }) }
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    private fun press(key: Key, millis: Long = 50) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun pressAll(keys: List<Key>) = keys.forEach { press(it) }

    private fun back() {
        compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun on() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    private fun awaitOn(text: String) = try {
        compose.waitUntil(5_000) { on() == listOf(text) }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("on ${on()}, not on $text", e)
    }

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text), 5_000)

    private fun hasMenu() = compose.onAllNodes(hasTestTag(MENU_TAG)).fetchSemanticsNodes().isNotEmpty()

    /** The lines of the column, from top to bottom. */
    private fun column(): List<String> = (all.map { it.name } + "À reprendre" + "Sans catégorie").mapNotNull { name ->
        compose.onAllNodes(hasText(name)).fetchSemanticsNodes().firstOrNull { it.boundsInRoot.left < ScreenBand.WIDTH.value }?.let { name to it.boundsInRoot.top }
    }.sortedBy { it.second }.map { it.first }

    /** The menu of the category [name], reached with [downs]. */
    private fun openMenu(name: String, downs: Int = 0) {
        repeat(downs) { press(Key.DirectionDown) }
        awaitOn(name)
        press(Key.DirectionCenter, HELD)
        await("Masquer la catégorie « $name »")
    }

    /** One line alone is filled: the one the remote is on. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theCategoryOfAnOpenMenuIsOutlined() {
        show()
        awaitOn("Action")
        assertEquals(CadranColors.DefaultAccent, compose.groundOf(compose.onNode(isFocused())))
        openMenu("Action")
        assertEquals(CadranColors.SurfaceActive, compose.groundOf(compose.onNode(isFocused())))
        assertEquals(CadranColors.DefaultAccent, compose.groundOf(compose.onNodeWithTag(MENU_CURSOR_TAG)))
        back()
        assertEquals(CadranColors.DefaultAccent, compose.groundOf(compose.onNode(isFocused())))
    }

    private fun hide(name: String, downs: Int = 0) {
        openMenu(name, downs)
        pressAll(listOf(Key.DirectionDown, Key.DirectionCenter))
        await("Catégorie masquée : $name")
    }

    @Test
    fun aCategoryIsHiddenByItsMenuAndBackShowsItAgain() {
        show()
        openMenu("Drame", downs = 1)
        assertTrue(exists("Déplacer dans la liste"))
        assertEquals("the remote stays where it is", listOf("Drame"), on())
        pressAll(listOf(Key.DirectionDown, Key.DirectionCenter))
        await("Catégorie masquée : Drame")
        awaitOn("Humour")
        assertEquals(listOf("Action", "Humour"), column())
        await("Film de 2")

        back()
        awaitOn("Drame")
        assertEquals(listOf("Action", "Drame", "Humour"), column())
        assertEquals(listOf("hide Drame", "show 1"), written)
        await("Film de 1")
    }

    @Test
    fun afterTheLastCategoryTheRemoteGoesToTheOneBefore() {
        show()
        hide("Humour", downs = 2)
        awaitOn("Drame")
        press(Key.DirectionUp)
        awaitOn("Action")
        // A key took the offer away: Back is for the screen.
        back()
        assertEquals(listOf("hide Humour"), written)
    }

    @Test
    fun whatIsBegunStaysOnceEveryCategoryIsHiddenAndHasNoSuchMenu() {
        begun.value = listOf(BegunMovie(MovieEntry("f0", "Film de 0", "0", "mkv"), MovieResume(60_000, 600_000, 1)))
        all = all.take(1)
        show()
        awaitOn("À reprendre")
        press(Key.DirectionCenter, HELD)
        assertFalse(hasMenu())
        awaitOn("Film de 0")
        press(Key.DirectionLeft)
        awaitOn("À reprendre")
        press(Key.DirectionDown)
        awaitOn("Action")
        press(Key.DirectionCenter, HELD)
        await("Masquer la catégorie « Action »")
        assertFalse("there is nowhere to move it", exists("Déplacer dans la liste"))
        press(Key.DirectionCenter)
        awaitOn("À reprendre")
        await("Film de 0")
    }

    /** Said, with what shows them again; and Back still takes it back. */
    @Test
    fun onceTheyAreAllHiddenTheScreenSaysSo() {
        all = all.take(1)
        show()
        awaitOn("Action")
        press(Key.DirectionCenter, HELD)
        await("Masquer la catégorie « Action »")
        press(Key.DirectionCenter)
        await("Toutes les catégories sont masquées. « Éléments masqués », dans les réglages, permet de les afficher de nouveau.")
        back()
        awaitOn("Action")
        await("Film de 0")
    }

    @Test
    fun theLineOfNoCategoryStaysLastAndHasNoMenu() {
        hasUncategorised = true
        show()
        repeat(3) { press(Key.DirectionDown) }
        awaitOn("Sans catégorie")
        assertTrue(exists("Droite ou OK : films · Gauche ou Retour : menu principal"))
        press(Key.DirectionUp)
        awaitOn("Humour")
        assertTrue(exists("Droite ou OK : films · OK long : menu · Gauche ou Retour : menu principal"))
        move("Humour")
        pressAll(listOf(Key.DirectionDown, Key.DirectionDown))
        assertEquals(listOf("Action", "Drame", "Humour", "Sans catégorie"), column())
    }

    /** From the menu of the category the remote is on. */
    private fun move(name: String) {
        openMenu(name)
        press(Key.DirectionCenter)
        await("Haut et bas : déplacer la catégorie · OK : valider · Retour : annuler")
    }

    @Test
    fun aCategoryIsMovedByTheArrowsAndStaysWhereOkLeavesIt() {
        begun.value = listOf(BegunMovie(MovieEntry("f0", "Film de 0", "0", "mkv"), MovieResume(60_000, 600_000, 1)))
        show()
        pressAll(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown))
        awaitOn("Humour")
        move("Humour")
        press(Key.DirectionUp)
        compose.waitUntilExactlyOneExists(hasContentDescription("Humour, 2 sur 3"), 5_000)
        assertEquals(listOf("À reprendre", "Action", "Humour", "Drame"), column())
        // No further than the first of them, and the sides are not for the screen.
        pressAll(listOf(Key.DirectionUp, Key.DirectionUp, Key.DirectionRight, Key.DirectionLeft))
        assertEquals(listOf("À reprendre", "Humour", "Action", "Drame"), column())
        assertEquals(emptyList<String>(), written)
        press(Key.DirectionCenter)
        await("Nouvel ordre enregistré")
        awaitOn("Humour")
        assertEquals(listOf("move 2 null 0"), written)
        assertEquals(listOf("À reprendre", "Humour", "Action", "Drame"), column())
        press(Key.DirectionDown)
        awaitOn("Action")
    }

    @Test
    fun backGivesItsPlaceBackToACategoryOnItsWay() {
        show()
        awaitOn("Action")
        move("Action")
        pressAll(listOf(Key.DirectionDown, Key.DirectionDown))
        assertEquals(listOf("Drame", "Humour", "Action"), column())
        back()
        assertEquals(listOf("Action", "Drame", "Humour"), column())
        awaitOn("Action")
        assertTrue(exists("Droite ou OK : films · OK long : menu · Gauche ou Retour : menu principal"))
        // Where it was already: nothing to write.
        move("Action")
        pressAll(listOf(Key.DirectionDown, Key.DirectionUp, Key.DirectionCenter))
        assertEquals(emptyList<String>(), written)
        press(Key.DirectionDown)
        awaitOn("Drame")
    }

    @Test
    fun whatCannotBeWrittenIsSaidAndChangesNothing() {
        end = GestureEnd.WrongTime
        show()
        awaitOn("Action")
        openMenu("Action")
        pressAll(listOf(Key.DirectionDown, Key.DirectionCenter))
        await(WRONG_TIME)
        assertEquals(listOf("Action", "Drame", "Humour"), column())
        awaitOn("Action")
        end = GestureEnd.Failed
        move("Action")
        pressAll(listOf(Key.DirectionDown, Key.DirectionCenter))
        compose.waitUntil(5_000) { written.size == 2 && column() == listOf("Action", "Drame", "Humour") }
        assertFalse(exists("Nouvel ordre enregistré"))
    }

    /** Hides Drame, from its line, which takes until [written]. */
    private fun hideSlowly(): CompletableDeferred<Unit> {
        show()
        openMenu("Drame", downs = 1)
        return CompletableDeferred<Unit>().also {
            gate = it
            pressAll(listOf(Key.DirectionDown, Key.DirectionCenter))
        }
    }

    private fun CompletableDeferred<Unit>.end(notice: String = "Catégorie masquée : Drame") {
        complete(Unit)
        await(notice)
    }

    @Test
    fun theRemoteStaysInTheMoviesItWentToWhileTheirCategoryWasBeingHidden() {
        val written = hideSlowly()
        press(Key.DirectionRight)
        awaitOn("Film de 1")
        written.end()
        awaitOn("Film de 1")
        press(Key.DirectionLeft)
        awaitOn("Action")
        assertEquals(listOf("Action", "Humour"), column())
        await("Film de 0")
    }

    @Test
    fun theCardOpenedWhileItsCategoryWasBeingHiddenStaysOpen() {
        val written = hideSlowly()
        press(Key.DirectionRight)
        awaitOn("Film de 1")
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(hasTestTag(MOVIES_CARD_TAG), 5_000)
        written.end()
        assertTrue(compose.onAllNodes(hasTestTag(MOVIES_CARD_TAG)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theRemoteStaysOnTheCategoryItWentToWhileAnotherWasBeingHidden() {
        val written = hideSlowly()
        press(Key.DirectionUp)
        awaitOn("Action")
        written.end()
        awaitOn("Action")
        assertEquals(listOf("Action", "Humour"), column())
    }

    /** As any other key, Back pressed before anything is offered takes the offer away: the next one is for the screen too. */
    @Test
    fun backPressedWhileACategoryIsBeingHiddenLeavesNothingToTakeBack() {
        val written = hideSlowly()
        back()
        assertEquals(1, tops)
        written.end()
        assertFalse(exists("Retour : annuler"))
        back()
        assertEquals(2, tops)
        assertEquals(listOf("hide Drame"), this.written)
    }

    /** Nothing is left to stay on: not even the way back up from it. */
    @Test
    fun theOnlyCategoryHiddenWhileTheRemoteIsInItsMoviesLeavesTheScreenSayingSo() {
        all = all.take(1)
        show()
        awaitOn("Action")
        press(Key.DirectionCenter, HELD)
        await("Masquer la catégorie « Action »")
        val written = CompletableDeferred<Unit>().also { gate = it }
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        awaitOn("Film de 0")
        written.end("Toutes les catégories sont masquées. « Éléments masqués », dans les réglages, permet de les afficher de nouveau.")
        back()
        assertEquals("one key leaves", 1, tops)
    }

    /** With every category hidden, the last title begun leaves nothing for its card to be over. */
    @Test
    fun theLastTitleBegunTakenOutUnderItsCardLeavesTheScreenSayingSo() {
        begun.value = listOf(BegunMovie(MovieEntry("f0", "Film de 0", "0", "mkv"), MovieResume(60_000, 600_000, 1)))
        hidden += all.mapNotNull { it.key }
        show()
        awaitOn("À reprendre")
        press(Key.DirectionRight)
        awaitOn("Film de 0")
        press(Key.DirectionCenter, HELD)
        await("Retirer de « À reprendre »")
        val written = CompletableDeferred<Unit>().also { gate = it }
        press(Key.DirectionCenter)
        press(Key.DirectionCenter)
        compose.waitUntilExactlyOneExists(hasTestTag(MOVIES_CARD_TAG), 5_000)
        written.end("Toutes les catégories sont masquées. « Éléments masqués », dans les réglages, permet de les afficher de nouveau.")
        back()
        assertEquals("one key leaves", 1, tops)
    }

    @Test
    fun theRemoteStaysWhereItWentWhileACategoryWasComingBack() {
        show()
        hide("Drame", downs = 1)
        awaitOn("Humour")
        val shown = CompletableDeferred<Unit>().also { gate = it }
        back()
        press(Key.DirectionUp)
        awaitOn("Action")
        shown.end("Annulé")
        awaitOn("Action")
        assertEquals(listOf("Action", "Drame", "Humour"), column())
    }

    /** In a long column, the category on its way stays in sight. */
    @Test
    fun theColumnFollowsTheCategoryThatMoves() {
        all = (0..29).map { MovieCategory("$it", "Genre ${it.toString().padStart(2, '0')}") }
        show()
        awaitOn("Genre 00")
        move("Genre 00")
        fun assertInSight() = compose.onNode(isFocused()).getBoundsInRoot().let { assertTrue("$it", it.top >= 0.dp && it.bottom <= 510.dp) }
        repeat(29) {
            press(Key.DirectionDown)
            assertInSight()
        }
        back()
        awaitOn("Genre 00")
        assertInSight()
    }

    @Test
    fun aShortOkStillOpensTheMoviesAndTheMenuClosesWithoutAnythingDone() {
        show(LayoutDirection.Rtl)
        openMenu("Action")
        press(Key.DirectionRight)
        assertFalse(hasMenu())
        awaitOn("Action")
        openMenu("Action")
        back()
        assertFalse(hasMenu())
        press(Key.DirectionCenter)
        awaitOn("Film de 0")
        assertEquals(emptyList<String>(), written)
    }

    /** Ticks [name], which the remote is on, from its menu: its last line. */
    private fun startTicking(name: String) {
        openMenu(name)
        chooseLine("Masquer plusieurs…")
        await("1 catégorie cochée")
        assertFalse(hasMenu())
        assertEquals(listOf(name), on())
    }

    /** That line of the menu that is open, from its first one. */
    private fun chooseLine(name: String) {
        val on = hasTestTag(MENU_CURSOR_TAG) and hasText(name)
        repeat(4) { if (compose.onAllNodes(on).fetchSemanticsNodes().isEmpty()) press(Key.DirectionDown) }
        compose.onNode(on).assertExists()
        press(Key.DirectionCenter)
    }

    private fun choose(action: String) {
        press(Key.DirectionCenter, HELD)
        assertTrue(hasMenu())
        chooseLine(action)
    }

    /** Hundreds of them, but a few: one gesture hides them, and one Back shows them again, ticked as they were. */
    @Test
    fun almostEveryCategoryIsHiddenAtOnceAndBackShowsThemAllAgain() {
        all = (0..299).map { MovieCategory("$it", "Genre ${it.toString().padStart(3, '0')}") }
        hasUncategorised = true
        show()
        awaitOn("Genre 000")
        startTicking("Genre 000")
        choose("Tout cocher")
        await("300 catégories cochées")
        press(Key.DirectionCenter, HELD)
        assertFalse("they all are", exists("Tout cocher"))
        back()
        assertFalse(hasMenu())
        pressAll(listOf(Key.DirectionDown, Key.DirectionCenter, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter, Key.DirectionUp))
        awaitOn("Genre 002")
        await("298 catégories cochées")
        assertEquals("nothing is written before", emptyList<String>(), written)
        choose("Masquer")
        await("298 catégories masquées")
        awaitOn("Genre 003")
        assertFalse(exists("298 catégories cochées"))
        assertEquals(listOf("Genre 001", "Genre 003"), listOf("Genre 000", "Genre 001", "Genre 002", "Genre 003", "Genre 004").filter(::exists))
        assertEquals(1, written.size)

        back()
        awaitOn("Genre 002")
        await("298 catégories cochées")
        assertEquals(2, written.size)
        assertEquals(emptySet<String>(), hidden)
        assertEquals(0, tops)
    }

    @Test
    fun okTicksTheCategoriesAndNeitherItNorRightOpensThem() {
        hasUncategorised = true
        show()
        awaitOn("Action")
        startTicking("Action")
        assertTrue(exists("OK : cocher ou décocher · OK long : actions · Retour : terminer"))
        compose.onNode(isFocused()).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "coché"))
        press(Key.DirectionCenter)
        await("Aucun élément coché")
        compose.onNode(isFocused()).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "non coché"))
        press(Key.DirectionRight)
        assertEquals(listOf("Action"), on())
        pressAll(List(3) { Key.DirectionDown })
        awaitOn("Sans catégorie")
        press(Key.DirectionCenter)
        assertTrue("it cannot be hidden", exists("Aucun élément coché"))
        press(Key.DirectionCenter, HELD)
        assertFalse(hasMenu() && exists("Masquer"))
        back()
        back()
        assertFalse(exists("Aucun élément coché"))
        assertEquals("Back ended the ticks alone", 0, tops)
        press(Key.DirectionCenter)
        awaitOn("Film de null")
    }

    @Test
    fun backAsksBeforeGivingUpSeveralTicked() {
        show()
        awaitOn("Action")
        startTicking("Action")
        pressAll(listOf(Key.DirectionDown, Key.DirectionCenter))
        await("2 catégories cochées")
        back()
        await("Abandonner la sélection ?")
        compose.onNode(hasText("Continuer")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertFalse(exists("Abandonner la sélection ?"))
        assertTrue(exists("2 catégories cochées"))
        back()
        await("Abandonner la sélection ?")
        compose.onNode(hasText("Abandonner")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertFalse(exists("2 catégories cochées"))
        awaitOn("Drame")
        assertEquals(emptyList<String>(), written)
        assertEquals(0, tops)
    }

    @Test
    fun whatCouldNotBeHiddenStaysTicked() {
        end = GestureEnd.WrongTime
        show()
        awaitOn("Action")
        startTicking("Action")
        pressAll(listOf(Key.DirectionDown, Key.DirectionCenter))
        choose("Masquer")
        await(WRONG_TIME)
        await("2 catégories cochées")
        assertEquals(listOf("Action", "Drame", "Humour"), column())
        awaitOn("Drame")
    }

    /** The titles begun are left: the screen still says how the categories come back. */
    @Test
    fun onceTheyAreAllHiddenBesideWhatIsBegunTheScreenSaysHowToShowThemAgain() {
        begun.value = listOf(BegunMovie(MovieEntry("f0", "Film de 0", "0", "mkv"), MovieResume(60_000, 600_000, 1)))
        show()
        press(Key.DirectionDown)
        awaitOn("Action")
        startTicking("Action")
        choose("Tout cocher")
        choose("Masquer")
        await("3 catégories masquées")
        awaitOn("À reprendre")
        await("Toutes les catégories sont masquées. « Éléments masqués », dans les réglages, permet de les afficher de nouveau.")
        back()
        awaitOn("Action")
        assertFalse(exists("Toutes les catégories sont masquées."))
        assertEquals(listOf("hide Action, Drame, Humour", "show 0, 1, 2"), written)
    }

    @Test
    fun theOnlyCategoryIsNotHiddenWithOthers() {
        all = all.take(1)
        show()
        awaitOn("Action")
        press(Key.DirectionCenter, HELD)
        await("Masquer la catégorie « Action »")
        assertFalse(exists("Masquer plusieurs…"))
    }

    /** Without a key to hold, as a screen reader asks for it. */
    @Test
    fun theMenuOpensForAScreenReader() {
        show()
        awaitOn("Action")
        compose.onNode(isFocused()).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitUntilExactlyOneExists(hasContentDescription("Action, Déplacer dans la liste"), 5_000)
        // The name of the category is said as its menu opens, not at each line.
        press(Key.DirectionDown)
        compose.waitUntilDoesNotExist(hasContentDescription("Action, ", substring = true), 5_000)
    }

    @Test
    fun aProfileThatCannotArrangeThemHasNoMenu() {
        show(organizer = null)
        awaitOn("Action")
        press(Key.DirectionCenter, HELD)
        assertFalse(hasMenu())
    }

    private fun ask(line: String) {
        compose.onNode(hasText(line) and isFocused()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** OK leaves there the one that moves: it does not open it. */
    @Test
    fun aCategoryOnItsWayIsLeftThereByAScreenReader() {
        show()
        awaitOn("Action")
        move("Action")
        press(Key.DirectionDown)
        ask("Action")
        await("Nouvel ordre enregistré")
        awaitOn("Action")
        assertEquals(listOf("move 0 1 2"), written)
        assertEquals(listOf("Drame", "Action", "Humour"), column())
    }

    /** As a key does, it takes the offer to go back away: Back then leaves the titles. */
    @Test
    fun aCategoryOpenedByAScreenReaderEndsTheOfferToGoBack() {
        show()
        hide("Action")
        awaitOn("Drame")
        ask("Drame")
        awaitOn("Film de 1")
        assertFalse(exists("Catégorie masquée : Action"))
        back()
        awaitOn("Drame")
        assertEquals("nothing is taken back", listOf("hide Action"), written)
    }

    /** Asked for again before the screen is drawn. */
    @Test
    fun aLineOfTheMenuAskedForTwiceActsOnce() {
        show()
        openMenu("Action")
        press(Key.DirectionDown)
        val line = compose.onNode(hasText("Masquer la catégorie « Action »")).fetchSemanticsNode()
        val act = checkNotNull(line.config[SemanticsActions.OnClick].action)
        compose.runOnUiThread { repeat(2) { act() } }
        await("Catégorie masquée : Action")
        assertEquals(listOf("hide Action"), written)
    }

    private companion object {
        const val HELD = 800L
        const val WRONG_TIME = "Rien n’a été modifié : la date et l’heure de cet appareil sont fausses."
    }
}
