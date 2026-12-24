package io.github.zimbrel.qorvel.tv.guide

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.live.NUMBER_ENTRY_TAG
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The playlists in the guide, at 20:41: first in its column, each in its own order and with its own numbers. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class GuidePlaylistsTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val led = mutableListOf<String>()
    private val asked = mutableSetOf<Channel>()
    private val gone = Channel("s", "gone")

    private fun line(number: Int, channel: Channel, name: String, isMissing: Boolean = false) = PlaylistChannel(channel, number, name, listOf(channel), isMissing)

    /** Stade+, one that is gone, then Canal Meuse, numbered from 1. */
    private val evening = EffectivePlaylist(
        "evening", "Soirée",
        listOf(line(1, GuideSamples.channel(13), "Stade+"), line(2, gone, "Mosane", isMissing = true), line(3, GuideSamples.channel(1), "Canal Meuse")),
    )

    /** In no group of the list, as when its own is hidden; [GuideSamples] gives it the evening of Arena 1. */
    private val alone = mapOf(Channel("s", "alone") to EffectiveChannel("Seule", 40, CountryTheme("FR", null), hasReplay = false, replayDays = null))
    private val sport = EffectivePlaylist("sport", "Sport", emptyList())

    private fun show(
        number: Int = 13,
        group: String? = evening.key,
        samples: List<ListedSample> = GuideSamples.channels,
        isWindowEmpty: Boolean = false,
        playlists: List<EffectivePlaylist> = listOf(evening, sport),
        opensSheet: Boolean = false,
    ) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    GuideScreen(
                        listsOf(samples, favourites = listOf(12, 4), playlists = playlists) { it + alone }, ChannelRanking.COUNTRY, if (number == ALONE) alone.keys.single() else GuideSamples.channel(number), group,
                        guideSource { channel -> asked += channel; GuideSamples.programmesOf(if (channel in alone) GuideSamples.channel(3) else channel) },
                        onPlay = { channel, within -> led += "play ${channel.key} in $within" },
                        onReplay = { channel, within, _ -> led += "replay ${channel.key} in $within" },
                        onTop = { led += "close" },
                        inset = GUIDE_INSET.takeIf { isWindowEmpty },
                        isWindowEmpty = isWindowEmpty,
                        opensSheet = opensSheet,
                    )
                }
            }
        }
        pass(1_000)
    }

    private fun pass(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun press(vararg keys: Any) = keys.forEach {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(it as Key) }
        compose.waitForIdle()
    }

    private fun type(vararg digits: Int) = digits.forEach { press(Key(RemoteKeys.DIGITS[it])) }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun title() = compose.onNodeWithTag(GUIDE_TITLE_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    private fun group() = compose.onAllNodesWithTag(GUIDE_GROUP_TAG, useUnmergedTree = true).fetchSemanticsNodes().single().config[SemanticsProperties.Text].single().text

    private fun isOn(vararg texts: String) =
        compose.onAllNodes(texts.fold(isSelected()) { matcher, text -> matcher.and(hasText(text)) }).fetchSemanticsNodes().isNotEmpty()

    /** Where the remote goes in the column from the one it is on, the grid saying the group. */
    private fun column(): List<String> = buildList {
        do {
            add(group())
            press(Key.DirectionDown)
        } while (group() != first())
    }

    /** From the grid: the start of it, then the column, then down to [name]. */
    private fun choose(name: String) {
        repeat(8) { if (!exists(GUIDE_GROUPS_TAG)) press(Key.DirectionLeft) }
        repeat(8) { if (group() != name) press(Key.DirectionDown) }
        assertEquals(name, group())
    }

    @Test
    fun theyComeBeforeTheGroups() {
        show(number = 13, group = null)
        press(Key.DirectionLeft)
        assertTrue(exists(GUIDE_GROUPS_TAG))
        assertEquals(listOf("France", "Royaume-Uni", "Soirée", "Sport", "Favoris", "Belgique"), column())
    }

    @Test
    fun oneShowsItsChannelsInItsOrderAndWithItsNumbers() {
        show(number = 11, group = null)
        choose("Soirée")
        press(Key.DirectionCenter)
        assertTrue(!exists(GUIDE_GROUPS_TAG))
        assertTrue(isOn("Stade+", "1"))
        compose.onNodeWithText("France · 1 Stade+", substring = true).assertExists()
        press(Key.DirectionUp)
        assertTrue(isOn("Canal Meuse", "3"))
        assertEquals("Questions pour tous", title())
        compose.onNodeWithText("Hexa").assertDoesNotExist()
    }

    /** What plays from it is zapped in it. */
    @Test
    fun okPlaysTheChannelInThePlaylist() {
        show()
        press(Key.DirectionCenter)
        assertEquals(listOf("play 13 in ${evening.key}"), led)
    }

    /** On the groups, OK opens one. */
    @Test
    fun theWindowOffersToWatchOnlyOnTheGrid() {
        show(isWindowEmpty = true)
        compose.onNodeWithText("OK : regarder ici").assertIsDisplayed()
        press(Key.DirectionLeft)
        compose.onAllNodesWithText("OK : regarder ici", substring = true).assertCountEquals(0)
        press(Key.DirectionRight)
        compose.onNodeWithText("OK : regarder ici").assertIsDisplayed()
    }

    @Test
    fun aChannelThatIsGoneKeepsItsLineAndPlaysNothing() {
        show(isWindowEmpty = true)
        press(Key.DirectionDown)
        assertTrue(isOn("Mosane", "2"))
        assertEquals("Mosane", title())
        compose.onNodeWithText("« Mosane » n’est plus chez son fournisseur.", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("OK : regarder ici", substring = true).assertCountEquals(0)
        compose.onAllNodes(hasText("Plus chez son fournisseur")).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        assertTrue("read aloud", compose.onAllNodes(hasContentDescription("2 Mosane, Plus chez son fournisseur")).fetchSemanticsNodes().isNotEmpty())
        press(Key.DirectionCenter)
        pass(3_000)
        assertEquals("nothing plays, then or later", emptyList<String>(), led)
        assertTrue(!exists(GUIDE_SHEET_TAG))
        compose.onAllNodesWithText("« Mosane » n’est plus chez son fournisseur.", substring = true).assertCountEquals(2)
    }

    /** Its line has no past to go through: Left is at the start of the grid at once. */
    @Test
    fun leftOfAChannelThatIsGoneLeadsToTheColumn() {
        show()
        press(Key.DirectionDown, Key.DirectionLeft)
        assertTrue(exists(GUIDE_GROUPS_TAG))
        press(Key.DirectionCenter)
        assertTrue("back where it was", isOn("Mosane", "2"))
    }

    /** As the other lines, at the same time: the next channel is on what it shows then. */
    @Test
    fun theTimeIsKeptThroughAChannelThatIsGone() {
        show()
        press(Key.DirectionRight)
        assertEquals("Le Mag du foot", title())
        press(Key.DirectionDown, Key.DirectionDown)
        assertTrue(isOn("Canal Meuse", "3"))
        assertEquals("Le Grand Soir", title())
    }

    /** Nothing more is asked for than for a group of as many channels: not what is gone, nor what the playlist does not have. */
    @Test
    fun onlyTheGuideOfItsOwnChannelsIsAskedFor() {
        show()
        press(Key.DirectionDown, Key.DirectionDown)
        assertEquals(setOf(GuideSamples.channel(13), GuideSamples.channel(1)), asked)
    }

    @Test
    fun onlyItsNumbersCountInIt() {
        show()
        type(3)
        press(Key.DirectionCenter)
        assertTrue(isOn("Canal Meuse", "3"))
        assertEquals("Soirée", group())
        type(1, 3)
        press(Key.DirectionCenter)
        compose.onNodeWithTag(NUMBER_ENTRY_TAG).assertExists()
        compose.onNodeWithText("Aucune chaîne n° 13").assertExists()
        assertTrue(isOn("Canal Meuse", "3"))
    }

    /** What is gone has no number to go to. */
    @Test
    fun theNumberOfAChannelThatIsGoneLeadsNowhere() {
        show()
        type(2)
        press(Key.DirectionCenter)
        compose.onNodeWithText("Aucune chaîne n° 2").assertExists()
        assertTrue(isOn("Stade+", "1"))
    }

    /** Out of the playlists, theirs count for nothing. */
    @Test
    fun outOfThemANumberIsThatOfTheList() {
        show(number = 11, group = null)
        type(3)
        press(Key.DirectionCenter)
        assertTrue(isOn("Arena 1", "3"))
        assertEquals("Belgique", group())
    }

    @Test
    fun anEmptyOneSaysHowToFillIt() {
        show(number = 11, group = null)
        choose("Sport")
        compose.onNodeWithText("Aucune chaîne dans cette playlist").assertIsDisplayed()
        compose.onNodeWithText("Pour la remplir : OK long sur une chaîne").assertIsDisplayed()
        press(Key.DirectionCenter)
        assertTrue("nothing to go to", exists(GUIDE_GROUPS_TAG))
        assertEquals(emptyList<String>(), led)
    }

    /** Channel − from the first group leads to the last playlist with channels, over the empty one. */
    @Test
    fun theGroupKeysPassOverAnEmptyOne() {
        show(number = 12, group = null)
        choose("Favoris")
        press(Key.DirectionCenter, Key.ChannelDown)
        assertEquals("Soirée", group())
        assertTrue(isOn("Stade+", "1"))
        press(Key.ChannelUp)
        assertEquals("Favoris", group())
    }

    /** The sheet asked for is that of the channel, or none. */
    @Test
    fun theSheetOfAChannelThatOnlyAPlaylistShowsIsItsOwn() {
        show(ALONE, group = null, playlists = listOf(sport, evening.copy(channels = evening.channels + line(4, alone.keys.single(), "Seule"))), opensSheet = true)
        assertTrue(exists(GUIDE_SHEET_TAG))
        assertEquals("Soirée", group())
        assertTrue(isOn("Seule", "4"))
    }

    @Test
    fun aChannelThatNothingShowsOpensNoSheet() {
        show(ALONE, group = "country/gone", opensSheet = true)
        pass(3_000)
        assertTrue(!exists(GUIDE_SHEET_TAG))
        press(Key.DirectionDown)
        assertTrue("nor later", !exists(GUIDE_SHEET_TAG))
    }

    private companion object {
        const val ALONE = 0
    }
}
