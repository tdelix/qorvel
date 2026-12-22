package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TEXT_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** To the search and to what it finds, over the whole app: its list and its guide come from a server. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class SearchFromListTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES)
    private val film = now.minusMinutes(90)

    private fun programme(channel: String, from: Long, to: Long, title: String) =
        """<programme start="${now.plusMinutes(from).format(XMLTV)}" stop="${now.plusMinutes(to).format(XMLTV)}" channel="$channel"><title>$title</title></programme>"""

    private fun show(): AppGraph {
        val source = """catchup="default" catchup-days="3" catchup-source="${app.address("/replay")}/{utc}.ts""""
        app.answer(
            "/list.m3u",
            "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\" $source,Alpha\n${app.address("/alpha.ts")}\n#EXTINF:-1 tvg-id=\"two.fr\" $source,Beta\n${app.address("/beta.ts")}\n" +
                "#EXTINF:-1 tvg-id=\"three.fr\",Gamma\n${app.address("/gamma.ts")}\n",
        )
        app.answer(
            "/guide.xml",
            """<tv><channel id="one.fr"/><channel id="two.fr"/>${programme("one.fr", -90, 60, "Journal")}${programme("two.fr", -90, -30, "Été à la mer")}${programme("two.fr", -30, 60, "Magazine")}</tv>""",
        )
        val graph = app.start()
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { QorvelTheme { QorvelApp(graph, app.address("/list.m3u")) } }
        awaitSelected("Alpha")
        compose.waitUntilExactlyOneExists(hasText("Journal") and hasText("En direct"), TIMEOUT_MS)
        return graph
    }

    private fun press(key: Key) = press(listOf(key))

    private fun press(keys: List<Key>) = keys.forEach { key ->
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun awaitSelected(text: String) = compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText(text), TIMEOUT_MS)

    /** Down goes to the channels when no programme is found, else to the tabs of the programmes, from which a second Down goes into the chosen one. */
    private fun search(text: String, found: String, isProgramme: Boolean = false) {
        compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement(text)
        compose.waitUntil(TIMEOUT_MS) {
            compose.mainClock.advanceTimeBy(50)
            compose.onAllNodes(hasText(found) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).fetchSemanticsNodes().isNotEmpty()
        }
        press(if (isProgramme) listOf(Key.DirectionDown, Key.DirectionDown) else listOf(Key.DirectionDown))
        awaitSelected(found)
    }

    private val seen = mutableListOf<String>()

    private fun awaitStream(expected: String) = compose.waitUntil(TIMEOUT_MS) { seen += app.routes(); seen.lastOrNull { it.endsWith(".ts") } == expected }

    @Test
    fun theRailOpensItAndAChannelIsWatched() {
        show()
        press(listOf(Key.DirectionLeft, Key.DirectionLeft, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))
        compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
        press(Key.Back)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Rechercher"), TIMEOUT_MS)
        press(Key.DirectionCenter)
        compose.onNodeWithTag(INSET_TAG).assertDoesNotExist()
        search("bet", found = "Beta")
        press(Key.DirectionCenter)
        awaitStream("/beta.ts")
        compose.onNodeWithTag(SEARCH_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
    }

    /** The accents are not typed. Over what plays, which goes on in its corner. */
    @Test
    fun theSearchKeyOpensItFromTheLiveAndAPastProgrammeIsSeenAgain() {
        show()
        press(Key.DirectionCenter)
        awaitStream("/alpha.ts")
        press(Key.Search)
        compose.onNodeWithTag(INSET_TAG).assertExists()
        search("ete mer", found = "Été à la mer", isProgramme = true)
        press(listOf(Key.DirectionCenter, Key.DirectionCenter))
        awaitStream("/replay/${film.toEpochSecond()}.ts")
        compose.onNodeWithTag(SEARCH_TAG).assertDoesNotExist()
        compose.onNodeWithTag(INSET_TAG).assertDoesNotExist()
    }

    /** The rail is above it, whatever it was opened over, and gives it back as it was. */
    @Test
    fun backLeadsToTheRailWhateverItWasOpenedOver() {
        show()
        for (keys in listOf(listOf(Key.DirectionDown, Key.Search), listOf(Key.Guide, Key.DirectionUp, Key.Search), listOf(Key.DirectionCenter, Key.DirectionCenter, Key.Search))) {
            press(keys)
            compose.onNodeWithTag(GUIDE_TAG).assertDoesNotExist()
            compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
            press(Key.Back)
            awaitOnTheRail()
            press(Key.DirectionRight)
            compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
            press(listOf(Key.Back, Key.DirectionUp, Key.DirectionUp, Key.DirectionUp, Key.DirectionCenter))
            compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        }
        awaitSelected("Beta")
        awaitStream("/beta.ts")
        assertEquals(listOf("/beta.ts"), seen.filter { it.endsWith(".ts") }.distinct())
    }

    private fun awaitOnTheRail() = compose.waitUntilExactlyOneExists(isFocused() and hasText("Rechercher") and hasAnyAncestor(hasTestTag(RAIL_TAG)), TIMEOUT_MS)

    /** Left on the text does the same, and held down it does nothing more to the rail, where Left asks to leave. */
    @Test
    fun leftLeadsToTheRailAndGoesNoFurtherHeldDown() {
        show()
        press(Key.DirectionDown)
        for (millis in listOf(50L, 1_500L)) {
            press(Key.Search)
            compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionLeft, pressDurationMillis = millis) }
            compose.waitForIdle()
            compose.onNodeWithTag(SEARCH_TAG).assertDoesNotExist()
            awaitOnTheRail()
            press(listOf(Key.DirectionUp, Key.DirectionUp, Key.DirectionUp, Key.DirectionCenter))
            awaitSelected("Beta")
        }
    }

    /**
     * Found by the search, a channel has the group its number would give it: not one of the user, which comes first. The zap goes round
     * it, and the list opens on it.
     */
    @Test
    fun aChannelFoundHasTheGroupItsNumberWouldGiveIt() {
        val graph = show()
        runBlocking {
            val lists = graph.channelLists().first { it != null }!!
            val delivered = lists.channels.entries.associate { (channel, details) -> details.name to Delivered(channel, details.name, null) }
            val profile = graph.overlayEditor.await().profile(ProfileStore(graph.database.await(), graph.clock).current().id)
            profile.createGroup("Soir", null, listOf(delivered.getValue("Alpha"), delivered.getValue("Beta")))
        }
        press(Key.DirectionLeft)
        compose.waitUntilAtLeastOneExists(hasText("Soir", substring = true), TIMEOUT_MS)
        press(Key.DirectionRight)
        press(Key.Search)
        search("bet", found = "Beta")
        press(Key.DirectionCenter)
        awaitStream("/beta.ts")
        press(Key.ChannelUp)
        awaitStream("/gamma.ts")
        press(Key.DirectionLeft)
        awaitSelected("Gamma")
        press(Key.DirectionUp)
        awaitSelected("Beta")
    }

    /**
     * The menu of a channel found while another one plays: what it changes is the list alone. The stream goes on, neither closed nor asked for
     * again, and nothing at all is asked of the source. The list has it all once the search is left.
     */
    @Test
    fun theMenuOfAChannelFoundAsksNothingOfTheSource() {
        app.answer("/alpha.ts") { app.heldStream() }
        val graph = show()
        watchFullScreen { press(Key.DirectionCenter) }
        awaitStream("/alpha.ts")
        press(Key.Search)
        search("bet", found = "Beta")
        app.routes()
        fun isShown(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        fun openMenu() {
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
            compose.waitForIdle()
        }
        fun choose(entry: String) {
            val on = hasTestTag(MENU_CURSOR_TAG) and hasText(entry)
            repeat(12) { if (!isShown(on)) press(Key.DirectionDown) }
            compose.onNode(on).assertExists()
            press(Key.DirectionCenter)
        }
        openMenu()
        choose("Ajouter aux favoris")
        compose.waitUntilAtLeastOneExists(hasText("favoris : Beta", substring = true), TIMEOUT_MS)
        // The list has it a moment later, and closes a menu opened before then on an entry that is gone.
        compose.waitUntil(TIMEOUT_MS) {
            if (!isShown(hasTestTag(MENU_CURSOR_TAG))) openMenu()
            isShown(hasText("Retirer des favoris"))
        }
        choose("Masquer Beta")
        compose.waitUntilAtLeastOneExists(hasText("Chaîne masquée : Beta"), TIMEOUT_MS)
        compose.waitUntilAtLeastOneExists(hasText("Aucun résultat"), TIMEOUT_MS)
        compose.waitUntilExactlyOneExists(hasTestTag(SEARCH_TEXT_TAG) and isFocused(), TIMEOUT_MS)
        press(Key.Back)
        compose.waitUntilAtLeastOneExists(hasText("Annulé"), TIMEOUT_MS)
        awaitSelected("Beta")
        compose.onNodeWithTag(INSET_TAG).assertExists()
        // The same stream has the whole screen again.
        press(Key.Back)
        compose.waitUntilExactlyOneExists(hasTestTag(SEARCH_TEXT_TAG) and isFocused(), TIMEOUT_MS)
        // By the rail and the list, on what plays.
        press(listOf(Key.Back, Key.DirectionUp, Key.DirectionUp, Key.DirectionUp, Key.DirectionCenter, Key.DirectionCenter))
        compose.onNodeWithTag(SEARCH_TAG).assertDoesNotExist()
        compose.waitUntilExactlyOneExists(hasTestTag(PLAYER_TAG) and isFocused(), TIMEOUT_MS)
        assertEquals(emptyList<String>(), app.routes())
        val beta = runBlocking { graph.channelLists().first { it != null }!! }.channels.entries.single { it.value.name == "Beta" }.key
        val profile = runBlocking { ProfileStore(graph.database.await(), graph.clock).current().id }
        assertEquals(setOf(beta), runBlocking { graph.overlayEditor.await().profile(profile).favourites() })
    }

    @Test fun again00() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again01() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again02() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again03() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again04() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again05() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again06() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again07() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again08() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again09() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again10() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again11() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again12() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again13() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again14() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again15() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again16() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again17() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again18() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again19() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again20() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again21() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again22() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again23() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again24() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again25() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again26() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again27() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again28() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again29() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again30() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again31() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again32() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again33() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again34() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again35() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again36() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again37() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again38() = theMenuOfAChannelFoundAsksNothingOfTheSource()
    @Test fun again39() = theMenuOfAChannelFoundAsksNothingOfTheSource()

    private companion object {
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    }
}
