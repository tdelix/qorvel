package io.github.zimbrel.qorvel.tv.search

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.said
import io.github.zimbrel.qorvel.tv.guide.GUIDE_SHEET_TAG
import io.github.zimbrel.qorvel.tv.guide.GuideSamples
import io.github.zimbrel.qorvel.tv.guide.listed
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.ui.REMINDER_SIGN_TAG
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the search shows as a text is typed and what its keys lead to, with fictive channels at 20:41. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class SearchScreenTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val led = mutableListOf<String>()
    private val asked = mutableListOf<List<String>>()
    private var time = SAMPLE_TIME
    private val reminders = FakeReminders()

    /** How many times the keyboard of the device was asked for. */
    private var keyboards = 0
    private var lists by mutableStateOf(listsOf(GuideSamples.channels))
    private var place = SearchPlace()

    /** False once the search is left for the page of a movie or of a series. */
    private var isShown by mutableStateOf(true)

    private fun show(
        source: SearchSource = searchSource(clock = object : Clock { override fun now() = time }, asked = { asked += it }, reminders = reminders.source),
        direction: LayoutDirection = LayoutDirection.Ltr,
        fontScale: Float = 1f,
        language: String = "fr",
    ) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterceptPlatformTextInput({ request, next -> keyboards++; next.startInputMethod(request) }) { InterfaceLanguage(language) {
                QorvelTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        if (isShown) SearchScreen(
                            lists, ChannelRanking.COUNTRY, source,
                            onPlay = { led += "play ${it.key}" },
                            onReplay = { channel, programme -> led += "replay ${channel.key} ${programme.title}" },
                            onTop = { led += "close" },
                            place = place,
                            onMovie = {
                                led += "movie ${it.movie.name}"
                                isShown = false
                            },
                            onMovies = { led += "movies" },
                            onSeries = {
                                led += "series ${it.movie.name}"
                                isShown = false
                            },
                            onAllSeries = { led += "all series" },
                        )
                    }
                }
            } }
        }
        // As on a device: a text has a keyboard.
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    private val field get() = compose.onNodeWithTag(SEARCH_TEXT_TAG)
    private val sheet get() = compose.onNodeWithTag(GUIDE_SHEET_TAG)

    private fun rest() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun search(text: String) {
        field.performTextReplacement(text)
        rest()
    }

    private fun press(key: Key) = press(listOf(key))

    private fun press(keys: List<Key>) = keys.forEach {
        compose.onNode(isFocused()).performKeyInput { pressKey(it) }
        compose.waitForIdle()
    }

    private fun exists(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun selected() = compose.onNodeWithTag(LIST_CURSOR_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    private fun spoken() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .single { SemanticsProperties.ContentDescription in it.config }.config[SemanticsProperties.ContentDescription].single()

    private fun top(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().first().boundsInRoot

    /** The loader of the former level is closed: it would give nothing any more. */
    @Test
    fun aNewLevelBringsItsOwnLogos() {
        val levels = MutableStateFlow(RenderLevel.STANDARD)
        var loaders = 0
        show(source = searchSource(levels = levels, logos = { FakeLogoLoader().also { loaders++ } }))
        assertEquals(1, loaders)

        levels.value = RenderLevel.LIGHT
        compose.waitForIdle()
        assertEquals(2, loaders)
    }

    @Test
    fun itOpensOnTheTextWhichSaysWhatToType() {
        show()
        field.assertIsFocused()
        assertTrue(exists("au moins deux lettres"))
        search("j")
        assertTrue(exists("au moins deux lettres"))
        assertEquals(emptyList<List<String>>(), asked)
    }

    @Test
    fun programmesAndChannelsAreFoundApartAsTheTextIsTyped() {
        show()
        search("info")
        assertEquals("nothing in the guide, two channels", listOf(true, true), listOf(exists("Bruxelles Info"), exists("Info 24")))
        search("quiz")
        compose.onNodeWithText("Bruxelles Info").assertDoesNotExist()
        search("jour")
        assertTrue(exists("Le Journal"))
        assertTrue("its hours and its channel", exists("20:00 – 21:00 · 12"))
        assertTrue(top("Aucun résultat").left > top("Le Journal").left)
        search("zzz")
        assertEquals(1, compose.onAllNodesWithText("Aucun résultat").fetchSemanticsNodes().size)
        assertEquals("Aucun résultat", spoken())
    }

    /** Each letter would otherwise go through the whole guide. */
    @Test
    fun itWaitsForTheTextToRest() {
        show()
        "jour".forEach {
            field.performTextInput(it.toString())
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(100)
        }
        rest()
        assertEquals(listOf(listOf("jour")), asked)
        search("jour ")
        assertEquals("the same words", 1, asked.size)
    }

    @Test
    fun whatIsTypedCannotBreakTheSearch() {
        show()
        listOf("\"jour", "jour*(", "jour OR -", "title:jour", "'; --", "jo NEAR/2").forEach(::search)
        search("jour")
        assertTrue(exists("Le Journal"))
    }

    @Test
    fun okOnAChannelWatchesIt() {
        show()
        search("info")
        press(Key.DirectionDown)
        assertEquals("its name begins so", "Info 24", selected().last())
        press(listOf(Key.DirectionDown, Key.DirectionCenter))
        assertEquals(listOf("play 2"), led)
    }

    @Test
    fun okOnAProgrammeOpensItsSheetThenWatchesIt() {
        show()
        search("quiz")
        press(Key.DirectionDown)
        assertEquals("the tabs first", listOf("En cours (1)"), selected())
        press(Key.DirectionDown)
        assertTrue("${selected()}", selected().first() == "Le Quiz du soir" && "En direct" in selected())
        press(Key.DirectionCenter)
        rest()
        sheet.assertExists()
        compose.onNode(hasText("11 · Hexa · France") and hasAnyAncestor(hasTestTag(GUIDE_SHEET_TAG))).assertExists()
        assertTrue(exists(GuideSamples.SUMMARY))
        assertTrue(exists("Regarder"))
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionCenter)
        assertEquals(listOf("play 11"), led)
    }

    @Test
    fun aProgrammeOfThePastIsSeenAgainAndOneToComeHasOnlyItsSheet() {
        show()
        search("orbitale cuisine")
        assertTrue(exists("Aucun résultat"))
        search("cuisine")
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        assertTrue("a sign, which has a name", "Revoir" in compose.onNodeWithTag(LIST_CURSOR_TAG).fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
        assertTrue("${selected()}", "Revoir" !in selected())
        press(listOf(Key.DirectionCenter, Key.DirectionCenter))
        assertEquals(listOf("replay 11 Cuisine à quatre"), led)
        press(Key.Back)
        search("voisins")
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))
        assertTrue(exists("Fermer"))
        press(listOf(Key.DirectionRight, Key.DirectionCenter))
        sheet.assertDoesNotExist()
        assertEquals(1, led.size)
    }

    @Test
    fun aProgrammeToComeHasItsReminderSetFromItsSheetThenTakenOff() {
        show()
        search("voisins")
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))
        assertTrue(spoken().endsWith(", Me le rappeler"))
        press(Key.DirectionCenter)
        assertEquals(listOf("set 11 Les Voisins"), reminders.written)
        assertTrue(exists("Il ne s’affiche que si QorveL est ouvert"))
        assertTrue("${selected()}", "Rappel mis" in selected())
        compose.onNodeWithTag(REMINDER_SIGN_TAG, useUnmergedTree = true).assertExists()
        press(Key.DirectionCenter)
        assertTrue(spoken().endsWith(", Retirer le rappel"))
        press(Key.DirectionCenter)
        assertEquals("remove 11 Les Voisins", reminders.written.last())
        assertTrue("${selected()}", "Rappel mis" !in selected())
    }

    /** The sheet, the list, its tab, the text: four times Back, and the search is left. */
    @Test
    fun backGoesUpFromTheSheetToTheTopInFourPresses() {
        show()
        search("journal")
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter, Key.Back))
        sheet.assertDoesNotExist()
        assertEquals("Le Journal", selected().first())
        press(Key.Back)
        assertTrue(spoken(), spoken().startsWith("En cours, onglet, "))
        press(Key.Back)
        field.assertIsFocused()
        assertEquals(emptyList<String>(), led)
        press(Key.Back)
        assertEquals(listOf("close"), led)
    }

    @Test
    fun backGoesUpFromAChannelToTheTopInThreePresses() {
        lists = listsOf(GuideSamples.channels + ListedSample(40, "Le Grand Large", "FR", null))
        show()
        search("grand")
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionRight))
        assertEquals("Le Grand Large", selected().last())
        press(Key.Back)
        assertTrue(spoken(), ", onglet, " in spoken())
        press(Key.Back)
        field.assertIsFocused()
        assertEquals(emptyList<String>(), led)
        press(Key.Back)
        assertEquals(listOf("close"), led)
    }

    @Test
    fun theArrowsOnTheSideChangeColumnUnderTheText() {
        lists = listsOf(GuideSamples.channels + ListedSample(40, "Le Grand Large", "FR", null))
        show()
        search("le")
        press(Key.DirectionRight)
        field.assertIsFocused()
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionRight))
        assertEquals("Le Grand Large", selected().last())
        press(Key.DirectionLeft)
        assertTrue("${selected()}", selected().last() != "Le Grand Large")
        assertEquals(emptyList<String>(), led)
    }

    /** From the text, then from the first tab, then from its list. */
    @Test
    fun leftAtTheEdgeLeaves() {
        show()
        search("quiz")
        listOf(emptyList(), listOf(Key.DirectionDown), listOf(Key.DirectionDown)).forEachIndexed { index, keys ->
            press(keys + Key.DirectionLeft)
            assertEquals(List(index + 1) { "close" }, led)
        }
    }

    @Test
    fun rightToLeftTheEdgeIsOnTheRight() {
        show(direction = LayoutDirection.Rtl)
        press(Key.DirectionLeft)
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionRight)
        assertEquals(listOf("close"), led)
    }

    /** What is under the search would go on with the key: it is left as the key is let go, and by a press of its own. */
    @Test
    fun leftHeldDownLeavesNothingUnderItToTheNextScreen() {
        show()
        search("quiz")
        press(Key.DirectionDown)
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.DirectionLeft); advanceEventTime(1_000) }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), led)
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.DirectionLeft) }
        compose.waitForIdle()
        assertEquals(listOf("close"), led)
    }

    /** Each level says what its keys do. */
    @Test
    fun theHelpFollowsTheRemote() {
        lists = listsOf(GuideSamples.channels + ListedSample(40, "Le Grand Large", "FR", null))
        show()
        search("grand")
        assertTrue(exists("Bas : résultats"))
        press(Key.DirectionDown)
        assertTrue(exists("Gauche et droite : onglets"))
        press(Key.DirectionDown)
        assertTrue(exists("Droite : chaînes · Retour : onglets"))
        press(Key.DirectionRight)
        assertTrue(exists("Gauche : programmes · Retour : onglets"))
        press(listOf(Key.Back, Key.Back))
        search("info")
        press(Key.DirectionDown)
        assertTrue("no programme to go to", exists("Retour : modifier le texte") && !exists("Gauche : programmes"))
    }

    @Test
    fun rightToLeftTheChannelsAreOnTheLeft() {
        lists = listsOf(GuideSamples.channels + ListedSample(40, "Le Grand Large", "FR", null))
        show(direction = LayoutDirection.Rtl)
        search("grand")
        assertTrue(top("Le Grand Large").left < top("Le Grand Débat").left)
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionLeft))
        assertEquals("Le Grand Large", selected().last())
        press(Key.DirectionRight)
        assertTrue(selected().first().startsWith("Le Grand") || selected().first().startsWith("Grand"))
    }

    /** The key of the keyboard that ends the text. */
    @Test
    fun theSearchKeyOfTheKeyboardGoesToWhatWasFound() {
        show()
        search("journal")
        field.performImeAction()
        compose.waitForIdle()
        assertEquals("Le Journal", selected().first())
    }

    /** Whoever types fast ends the text before the guide has answered. */
    @Test
    fun whatIsFoundAfterTheEndOfTheTextIsGoneToAsItComes() {
        val answer = CompletableDeferred<Unit>()
        show(searchSource(asked = { answer.await() }))
        field.performTextReplacement("journal")
        field.performImeAction()
        rest()
        field.assertIsFocused()
        answer.complete(Unit)
        rest()
        assertEquals("Le Journal", selected().first())
    }

    /** What the former text found is still there as the new one ends: the remote waits for what it finds itself, whatever tab the former one was in. */
    @Test
    fun aNewTextEndedAtOnceIsNotTakenToWhatTheFormerOneFound() {
        place = SearchPlace(opensOn = SearchPart.MOVIES)
        lists = listsOf(evening)
        show(searchSource(samples = evening, movies = FakeMovieSearch(listOf("Zorgol un")), series = FakeMovieSearch(null)) { emptyList() })
        search("zorgol")
        field.performTextReplacement("canal")
        field.performImeAction()
        rest()
        assertTrue("${selected()}", "Canal un" in selected())
    }

    /** The same, a programme found before. */
    @Test
    fun aNewTextEndedAtOnceIsNotTakenToWhatTheFormerOneFoundInTheGuide() {
        lists = listsOf(evening)
        show(searchSource(samples = evening, movies = FakeMovieSearch(null)) { listOf(listed(-10, 5, "Zorgol")) })
        search("zorgol")
        field.performTextReplacement("canal")
        field.performImeAction()
        rest()
        assertTrue("${selected()}", "Canal un" in selected())
    }

    /** With a real keyboard, nothing is pressed between the end of a text that finds nothing and the rest of it. */
    @Test
    fun aTextThatGoesOnAfterItsEndKeepsTheRemote() {
        show()
        search("zzz")
        field.performImeAction()
        search("journal")
        field.assertIsFocused()
        assertTrue(exists("Le Journal"))
    }

    /** The answer to the former text never comes over that of the new one. */
    @Test
    fun aSlowAnswerIsForgottenOnceTheTextChanged() {
        val answer = CompletableDeferred<Unit>()
        show(searchSource(asked = { if (it == listOf("journal")) answer.await() }))
        search("journal")
        assertTrue("nothing is said meanwhile", !exists("au moins deux lettres") && !exists("Aucun résultat"))
        search("quiz")
        answer.complete(Unit)
        rest()
        assertTrue(exists("Le Quiz du soir"))
        assertTrue(!exists("Le Journal"))
    }

    @Test
    fun theKeyboardComesAtFirstThenWhenItIsAskedFor() {
        show()
        assertEquals(1, keyboards)
        search("journal")
        press(listOf(Key.DirectionDown, Key.Back))
        field.assertIsFocused()
        assertEquals("the arrows are left to the remote", 1, keyboards)
        press(Key.DirectionCenter)
        assertEquals(2, keyboards)
    }

    /** The OK of some remotes. */
    @Test
    fun enterDoesWhatOkDoesUnderTheText() {
        show()
        search("quiz")
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.Enter))
        sheet.assertExists()
        press(Key.NumPadEnter)
        assertEquals(listOf("play 11"), led)
    }

    /** What the profile hides meanwhile goes at once, and the remote stays somewhere. */
    @Test
    fun anotherListIsLookedThroughAgain() {
        show()
        search("info")
        press(Key.DirectionDown)
        lists = listsOf(GuideSamples.channels.filter { it.number != 2 })
        rest()
        assertTrue(!exists("Bruxelles Info"))
        assertEquals("Info 24", selected().last())
        lists = listsOf(GuideSamples.channels.filter { "Info" !in it.name })
        rest()
        field.assertIsFocused()
    }

    /** A programme shown by several channels is found once, on the first of the list. */
    @Test
    fun aProgrammeIsOnTheFirstChannelOfTheListThatShowsIt() {
        val samples = listOf(ListedSample(9, "Nine", "FR", null), ListedSample(4, "Four", "FR", null), ListedSample(7, "Seven", "FR", null))
        lists = listsOf(samples)
        show(searchSource(samples = samples, programmesOf = { listOf(listed(-5, 60, "Finale")) }))
        search("finale")
        assertEquals(1, compose.onAllNodesWithText("Finale").fetchSemanticsNodes().size)
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        assertTrue("${selected()}", selected()[1].endsWith("· 4") && "Four" in selected())
    }

    /** The sheet was opened on what was on; it is over by the time OK is pressed. */
    @Test
    fun okDoesWhatTheProgrammeAllowsWhenItIsPressed() {
        show()
        search("quiz")
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))
        time += 1.hours
        press(Key.DirectionCenter)
        assertEquals(listOf("replay 11 Le Quiz du soir"), led)
    }

    /** It starts while its sheet is open: watching it does not come under the remote in the place of closing. */
    @Test
    fun theSheetOfWhatStartsKeepsItsWayOutUnderTheRemote() {
        show()
        search("voisins")
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter, Key.DirectionRight))
        assertTrue(spoken(), spoken().endsWith("Fermer"))
        time += 30.minutes
        press(Key.DirectionCenter)
        sheet.assertDoesNotExist()
        assertEquals(emptyList<String>(), led)

        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertEquals("its tab left empty, the remote is on the one it went to", listOf("En cours (1)"), selected())
        press(listOf(Key.DirectionCenter, Key.DirectionDown, Key.DirectionCenter))
        assertTrue(spoken(), spoken().endsWith("Regarder"))
        press(Key.DirectionCenter)
        assertEquals(listOf("play 11"), led)
    }

    @Test
    fun whatTheRemoteReachesIsTold() {
        show()
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Rechercher")))
        search("info")
        assertEquals("Programmes : 0, chaînes : 2", spoken())
        press(Key.DirectionDown)
        assertEquals("12 Info 24", spoken())
        press(Key.Back)
        search("quiz")
        press(Key.DirectionDown)
        assertEquals("En cours, onglet, 1 programme, sélectionné", spoken())
        press(Key.DirectionDown)
        assertEquals("its tab is not told again", "Le Quiz du soir, 20:30 – 21:00, 11 Hexa", spoken())
        press(Key.DirectionCenter)
        assertTrue(spoken(), spoken().endsWith("11 Hexa, Regarder"))
    }

    /** Beside the hours of a programme, on a channel and on the sheet, and for who listens. */
    @Test
    fun aProfileThatWantsNoNumberSeesNoneAndHearsNone() {
        lists = listsOf(GuideSamples.channels, showsNumbers = false)
        show()
        search("info")
        press(Key.DirectionDown)
        assertEquals("Info 24", spoken())
        assertFalse(compose.said(12))
        press(Key.Back)
        search("quiz")
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        assertEquals("Le Quiz du soir, 20:30 – 21:00, Hexa", spoken())
        assertEquals(listOf("Le Quiz du soir", "20:30 – 21:00 ·", "Hexa", "En direct"), selected().takeLast(4))
        press(Key.DirectionCenter)
        rest()
        compose.onNode(hasText("Hexa · France") and hasAnyAncestor(hasTestTag(GUIDE_SHEET_TAG))).assertExists()
        assertEquals("Le Quiz du soir, 20:30 – 21:00, Hexa, Regarder", spoken())
        assertFalse(compose.said(11))
    }

    /** What reads the screen presses for the user. */
    @Test
    fun aLineCanBePressedWithoutTheRemote() {
        show()
        search("info")
        compose.onNode(hasText("Info 24") and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("play 12"), led)
        search("quiz")
        compose.onNode(hasText("Le Quiz du soir") and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        sheet.assertExists()
        press(Key.Back)
        assertEquals("Le Quiz du soir", selected().first())
    }

    /** More than fit, with the largest texts: the remote stays in sight to the last one, under the tabs. */
    @Test
    fun aLongListFollowsTheRemote() {
        val samples = listOf(ListedSample(1, "Canal un", "FR", null))
        lists = listsOf(samples)
        show(searchSource(samples = samples, programmesOf = { List(50) { listed(it * 30, it * 30 + 30, "Épisode ${it + 1}") } }), fontScale = 2f)
        search("episode")
        press(listOf(Key.DirectionDown, Key.DirectionRight))
        assertEquals("the most there are of each part", listOf("À venir (20)"), selected())
        press(List(40) { Key.DirectionDown })
        assertEquals("Épisode 21", selected().first())
        val line = compose.onNodeWithTag(LIST_CURSOR_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("$line", line.top > 100 && line.bottom < 520)
        compose.onNodeWithText("Épisode 1").assertDoesNotExist()
        assertTrue("the tabs are still above it", tab("À venir (20)").bottom <= line.top)
    }

    private val evening = listOf(ListedSample(1, "Canal un", "FR", null, replayDays = 7), ListedSample(2, "Canal deux", "FR", null))

    /** On 1, with replay: one that is over, one about to end, one about to start. On 2, without replay: one on. */
    private fun showEvening() {
        lists = listsOf(evening)
        show(
            searchSource(clock = object : Clock { override fun now() = time }, asked = { asked += it }, samples = evening) { sample ->
                if (sample.number == 1) listOf(listed(-120, -60, "Film past"), listed(-10, 5, "Film now"), listed(2, 60, "Film next"))
                else listOf(listed(-5, 40, "Film also"))
            },
        )
        search("film")
    }

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun tabs() = compose.onAllNodes(isTab).fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString { it.text } }

    private fun tab(text: String) = compose.onNode(isTab and hasText(text)).fetchSemanticsNode().boundsInRoot

    private fun later(minutes: Int) {
        time += minutes.minutes
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
    }

    /** Each part is a tab with its count; only the lines of the chosen one are shown, under the tabs, without a name over them. */
    @Test
    fun theProgrammesAreInTabsOnThenToSeeAgainThenToCome() {
        showEvening()
        assertEquals(listOf("En cours (2)", "Replay (1)", "À venir (1)"), tabs())
        assertTrue(tab("En cours (2)").bottom <= top("Film now").top)
        assertEquals("the first one with something is chosen", listOf(true, true, false, false), listOf("Film now", "Film also", "Film past", "Film next").map(::exists))
        compose.onNodeWithText("En cours").assertDoesNotExist()
        press(Key.DirectionDown)
        assertEquals(listOf("En cours (2)"), selected())
        press(Key.DirectionDown)
        assertEquals(listOf("Film now", "Film also"), List(2) { selected().first().also { press(Key.DirectionDown) } })
        press(List(2) { Key.DirectionUp })
        press(Key.DirectionRight)
        assertEquals(listOf("Replay (1)"), selected())
        assertEquals(listOf(false, false, true), listOf("Film now", "Film also", "Film past").map(::exists))
        press(Key.DirectionRight)
        press(Key.DirectionDown)
        assertEquals("Film next", selected().first())
    }

    /** Changing tab looks for nothing, opens nothing, and a tab gives back the line it had. */
    @Test
    fun changingTabOnlyShowsAnotherOne() {
        showEvening()
        val searches = asked.size
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown))
        assertEquals("Film also", selected().first())
        press(listOf(Key.DirectionUp, Key.DirectionUp, Key.DirectionRight, Key.DirectionLeft, Key.DirectionDown))
        assertEquals("Film now", selected().first())
        assertEquals(searches, asked.size)
        sheet.assertDoesNotExist()
        assertEquals(emptyList<String>(), led)
    }

    /** After the last tab, the channels; Back on the tabs goes to the text. */
    @Test
    fun theTabsLeadToTheChannelsAndBackToTheText() {
        lists = listsOf(evening + ListedSample(3, "Film TV", "FR", null))
        show(searchSource(samples = evening) { if (it.number == 1) listOf(listed(-10, 5, "Film now"), listed(2, 60, "Film next")) else emptyList() })
        search("film")
        press(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionRight))
        assertEquals("Film TV", selected().last())
        press(Key.DirectionLeft)
        assertEquals("the line of the chosen tab", "Film next", selected().first())
        press(listOf(Key.DirectionUp, Key.Back))
        field.assertIsFocused()
    }

    /** An empty tab is there, dimmed, and the remote passes over it. */
    @Test
    fun aTabWithNothingIsDimmedAndPassedOver() {
        showEvening()
        search("film n")
        assertEquals(listOf("En cours (1)", "Replay (0)", "À venir (1)"), tabs())
        compose.onNode(isTab and hasText("Replay (0)")).assertIsNotEnabled()
        press(listOf(Key.DirectionDown, Key.DirectionRight))
        assertEquals(listOf("À venir (1)"), selected())
        press(Key.DirectionLeft)
        assertEquals(listOf("En cours (1)"), selected())
        search("info")
        assertEquals(emptyList<String>(), tabs())
        assertTrue(exists("Aucun résultat"))
    }

    /** What ends goes to see again, what starts is on: the counts follow, and the remote stays in its tab. */
    @Test
    fun whatEndsOrStartsChangesTabAndTheRemoteStaysInIt() {
        showEvening()
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        assertEquals("Film now", selected().first())
        val searches = asked.size
        later(6)
        assertEquals(listOf("En cours (2)", "Replay (2)", "À venir (0)"), tabs())
        assertEquals("its neighbour in the tab", "Film also", selected().first())
        assertEquals(listOf(true, true, false), listOf("Film also", "Film next", "Film now").map(::exists))
        assertEquals(searches, asked.size)
    }

    @Test
    fun aTabLeftEmptyGivesWayToTheFirstOneWithTheRemoteOnTheTabs() {
        showEvening()
        press(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionRight, Key.DirectionDown))
        assertEquals("Film next", selected().first())
        later(6)
        assertEquals(listOf("En cours (2)"), selected())
        press(Key.DirectionDown)
        assertEquals("Film also", selected().first())
    }

    /** It ends without replay: the remote goes to what is left in its tab, and an open sheet stays. */
    @Test
    fun whatEndsWithoutReplayGoesAway() {
        showEvening()
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown))
        assertEquals("Film also", selected().first())
        later(41)
        assertTrue(!exists("Film also"))
        assertEquals("in its tab, not in another one", "Film next", selected().first())

        later(-41)
        press(Key.DirectionCenter)
        later(41)
        sheet.assertExists()
        compose.onNode(hasText("Film also") and hasAnyAncestor(hasTestTag(GUIDE_SHEET_TAG))).assertExists()
    }

    /** The tab is told with its count; its lines without its name, but when they were come to without it. */
    @Test
    fun theTabIsToldWithItsCount() {
        showEvening()
        field.performImeAction()
        compose.waitForIdle()
        assertTrue(spoken(), spoken().startsWith("En cours, Film now, "))
        press(Key.DirectionUp)
        assertEquals("En cours, onglet, 2 programmes, sélectionné", spoken())
        press(Key.DirectionDown)
        assertTrue(spoken(), spoken().startsWith("Film now, "))
        press(listOf(Key.DirectionUp, Key.DirectionRight))
        assertEquals("Replay, onglet, 1 programme, sélectionné", spoken())
        press(Key.DirectionDown)
        assertTrue(spoken(), spoken().startsWith("Film past, ") && !spoken().endsWith("Revoir"))
        search("film n")
        compose.onNode(isTab and hasText("Replay (0)"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Replay, aucun programme")))
    }

    // --- the movies

    private fun showWithMovies(vararg names: String) = show(searchSource(movies = FakeMovieSearch(names.toList())))

    @Test
    fun theMoviesHaveATabWithTheirCount() {
        showWithMovies("Le Journal d'un film", "Journal de bord", "Autre")
        search("journal")
        assertTrue(exists("Films (2)"))
        assertTrue(exists("Programmes et films"))
        assertTrue(spoken(), spoken().contains("films : 2"))
        press(Key.DirectionDown)
        repeat(3) { if (selected() != listOf("Films (2)")) press(Key.DirectionRight) }
        assertEquals("Films, onglet, 2 films, sélectionné", spoken())
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        assertEquals(listOf("Journal de bord", "Aventure"), selected())
        assertEquals("the tab was told already", "Journal de bord, Aventure", spoken())
        search("autre")
        assertTrue(exists("Films (1)"))
        search("quiz")
        assertTrue("no movie answers: the tab stays", exists("Films (0)"))
    }

    private fun chosenTab() = compose.onAllNodes(isTab and isSelected()).fetchSemanticsNodes().single().config[SemanticsProperties.Text].joinToString { it.text }

    private val everyKind = listOf(ListedSample(1, "Zorgol TV", "FR", null, replayDays = 7))
    private val zorgols = listOf(listed(-120, -60, "Zorgol hier"), listed(-10, 30, "Zorgol en direct"), listed(60, 120, "Zorgol demain"))

    /** One text goes through the channels, the programmes on, to see again and to come, the movies and the series. */
    @Test
    fun oneTextFindsEveryKind() {
        lists = listsOf(everyKind)
        show(searchSource(samples = everyKind, movies = FakeMovieSearch(listOf("Zorgol, le film", "Autre")), series = FakeMovieSearch(listOf("Zorgol, la série")), programmesOf = { zorgols }))
        search("zorgol")
        assertEquals(listOf("En cours (1)", "Replay (1)", "À venir (1)", "Films (1)", "Séries (1)"), tabs())
        assertTrue(exists("Zorgol TV"))
        press(Key.DirectionDown)
        for (line in listOf("Zorgol en direct", "Zorgol hier", "Zorgol demain", "Zorgol, le film", "Zorgol, la série")) {
            press(Key.DirectionDown)
            assertTrue("$line: ${selected()}", line in selected())
            press(listOf(Key.DirectionUp, Key.DirectionRight))
        }
        assertTrue("${selected()}", selected().any { "Zorgol TV" in it })
    }

    /** Neither a channel nor a programme: their tab is the one chosen, its movies are there without a key, and the remote goes to them. */
    @Test
    fun whenMoviesAloneAnswerTheirTabIsTheOneShown() {
        showWithMovies("Zorgol un", "Zorgol deux")
        search("zorgol")
        assertEquals("Films (2)", chosenTab())
        assertTrue(exists("Zorgol un"))
        field.performImeAction()
        assertTrue("${selected()}", "Zorgol un" in selected())
    }

    /** Opened from the movies, their tab is chosen before those of the programmes; with none found, another one is. */
    @Test
    fun openedFromTheMoviesTheirTabComesFirst() {
        place = SearchPlace(opensOn = SearchPart.MOVIES)
        showWithMovies("Journal de bord")
        assertTrue(exists("Gauche : Films"))
        search("journal")
        assertEquals("Films (1)", chosenTab())
        field.performImeAction()
        assertTrue("${selected()}", "Journal de bord" in selected())
        press(listOf(Key.DirectionUp, Key.DirectionUp))
        search("debat")
        assertTrue(exists("Films (0)"))
        assertFalse(chosenTab(), chosenTab().startsWith("Films"))
    }

    /** OK acts as it is let go: down on the search and up on the page that opens, it would play the movie. */
    @Test
    fun okOnAMovieLeavesTheSearchWhichIsThereAgainAsItWas() {
        showWithMovies("Zorgol un", "Zorgol deux", "Zorgol trois")
        search("zorgol")
        field.performImeAction()
        press(Key.DirectionDown)
        val before = selected()
        assertTrue("$before", "Zorgol deux" in before)
        val keyboardsBefore = keyboards
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.DirectionCenter) }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), led)
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.DirectionCenter) }
        compose.waitForIdle()
        assertEquals(listOf("movie Zorgol deux"), led)
        compose.onNodeWithTag(SEARCH_TAG).assertDoesNotExist()

        isShown = true
        // Without waiting for another search.
        compose.waitForIdle()
        assertEquals(before, selected())
        assertEquals("zorgol", place.text.text.toString())
        rest()
        assertEquals(before, selected())
        assertEquals("no keyboard comes back with it", keyboardsBefore, keyboards)
    }

    /** What reads the screen presses a movie too. */
    @Test
    fun aMovieIsOpenedWithoutTheRemote() {
        showWithMovies("Zorgol un", "Zorgol deux")
        search("zorgol")
        compose.onNodeWithText("Zorgol deux").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf("movie Zorgol deux"), led)
        isShown = true
        compose.waitForIdle()
        assertTrue("${selected()}", "Zorgol deux" in selected())
    }

    /** The label of the provider is neither shown nor read aloud, and the movie is still found by it. */
    @Test
    fun aMovieIsShownWithoutTheLabelOfItsProvider() {
        showWithMovies("|FR| Zorgol")
        search("fr zorgol")
        field.performImeAction()
        assertEquals(listOf("Zorgol", "Aventure"), selected())
        assertEquals("Films, Zorgol, Aventure", spoken())
        press(Key.DirectionCenter)
        assertEquals("the movie itself is as it was delivered", listOf("movie |FR| Zorgol"), led)
    }

    @Test
    fun moviesNeverReadAreToldSoAndOfferedToBeOpened() {
        show(searchSource(movies = FakeMovieSearch(null)))
        search("zorgol")
        assertTrue(exists("La liste des films n’a pas encore été chargée"))
        assertFalse("no count without a list", exists("Films ("))
        field.performImeAction()
        assertTrue(spoken(), spoken().contains("Ouvrir Films, La liste des films n’a pas encore été chargée"))
        press(Key.DirectionCenter)
        assertEquals(listOf("movies"), led)
    }

    @Test
    fun withoutMoviesNothingTellsOfThem() {
        show()
        search("jour")
        assertFalse(exists("Films"))
        assertFalse(exists("films"))
    }

    // --- the series

    private val oneFilm = FakeMovieSearch(listOf("Zorgol, le film"))

    @Test
    fun theSeriesHaveTheirTabAfterTheMovies() {
        show(searchSource(movies = oneFilm, series = FakeMovieSearch(listOf("Zorgol un", "Zorgol deux"))))
        search("zorgol")
        assertTrue(exists("Programmes, films et séries"))
        assertTrue(spoken(), spoken().contains("films : 1, séries : 2"))
        assertEquals("Films (1)", chosenTab())
        press(listOf(Key.DirectionDown, Key.DirectionRight))
        assertEquals("Séries, onglet, 2 séries, sélectionné", spoken())
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        assertEquals("Zorgol deux, Aventure", spoken())
        val before = selected()
        press(Key.DirectionCenter)
        assertEquals(listOf("series Zorgol deux"), led)
        isShown = true
        compose.waitForIdle()
        assertEquals("the search is there again as it was", before, selected())
    }

    @Test
    fun openedFromTheSeriesTheirTabComesFirst() {
        place = SearchPlace(opensOn = SearchPart.SERIES)
        show(searchSource(movies = oneFilm, series = FakeMovieSearch(listOf("Zorgol un"))))
        assertTrue(exists("Gauche : Séries"))
        search("zorgol")
        assertEquals("Séries (1)", chosenTab())
        field.performImeAction()
        assertTrue("${selected()}", "Zorgol un" in selected())
        press(listOf(Key.DirectionUp, Key.DirectionUp))
        search("film zorgol")
        assertTrue(exists("Séries (0)"))
        assertEquals("Films (1)", chosenTab())
    }

    @Test
    fun seriesNeverReadAreOfferedAfterTheMoviesThatWereFound() {
        show(searchSource(movies = oneFilm, series = FakeMovieSearch(null)))
        search("zorgol")
        assertEquals("Films (1)", chosenTab())
        assertTrue(spoken(), spoken().contains("films : 1") && !spoken().contains("séries"))
        press(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionDown))
        assertTrue(spoken(), spoken().contains("Ouvrir Séries, La liste des séries n’a pas encore été chargée"))
        press(Key.DirectionCenter)
        assertEquals(listOf("all series"), led)
    }

    /** Its provider has series and no movie: the movies are not told of. */
    @Test
    fun theSeriesAreThereWithoutTheMovies() {
        show(searchSource(series = FakeMovieSearch(listOf("Zorgol un"))))
        search("zorgol")
        assertTrue(exists("Programmes et séries"))
        assertTrue(spoken(), spoken().contains("séries : 1"))
        assertFalse(exists("ilms"))
        field.performImeAction()
        assertTrue("${selected()}", "Zorgol un" in selected())
    }
}
