package io.github.zimbrel.qorvel.tv.channels

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.SELECTION_COUNT_TAG
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.text.countryName
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.measureTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a key costs in a long list, counted rather than timed: the rows composed again and the reads. Fictive channels only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class ChannelListFluencyTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    /** The channels whose details were looked for, as a row does each time it is composed. */
    private val composed = mutableListOf<Channel>()
    private val reads = mutableListOf<String>()
    private val loads = mutableListOf<Pair<Logo, Int>>()
    private val requests = mutableListOf<Logo>()
    private var logoUrl: (Channel) -> String? = { null }
    private var time = SAMPLE_TIME

    /** What the list asked to write, never written. */
    private val asked = mutableListOf<OrganizeGesture<Channel>>()
    private val pending = CompletableDeferred<GestureEnd>()

    private inner class Counted(private val all: Map<Channel, EffectiveChannel>) : Map<Channel, EffectiveChannel> by all {
        override fun get(key: Channel): EffectiveChannel? = all[key].also { composed += key }
    }

    private val source = ChannelListSource(
        onAir = { channel, _ ->
            reads += "on air"
            flowOf(OnAir("g", ShownProgramme(SAMPLE_TIME - 11.minutes, SAMPLE_TIME + 300.minutes, "Ici ${channel.key}", null, emptyList()), emptyList()))
        },
        programmes = { _, _ ->
            reads += "programmes"
            flowOf(listOf(ListedProgramme(SAMPLE_TIME - 11.minutes, SAMPLE_TIME + 300.minutes, "Film")))
        },
        logoUrl = { reads += "logo"; logoUrl(it) },
        logos = {
            object : LogoLoader {
                override fun cached(logo: Logo, px: Int): ImageBitmap? = null

                override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? {
                    loads += logo to px
                    beforeAsking()
                    requests += logo
                    return null
                }
            }
        },
        clock = object : Clock { override fun now() = time },
        renderLevel = flowOf(RenderLevel.LIGHT),
        organizer = ListOrganizer(MenuAction.entries.toSet(), flowOf(emptyList())) { gesture -> pending.also { asked += gesture } },
        guide = { shown, _ ->
            shown.map { window ->
                reads += "guide"
                assertTrue("${window.channels.size}", window.channels.size in 1..LINES_READ)
                GuideRows(window, window.channels.map { channel -> List(6) { ListedProgramme(SAMPLE_TIME + (it - 1).minutes, SAMPLE_TIME + it.minutes, "Film $it, ${channel.key}") } })
            }
        },
    )

    private fun show() {
        val countries = listOf("FR", "BE", "DE", "ES", "IT", "NL", "PT", "GB", "PL", "RO", null)
        val themes = listOf("sport", "news", "movies", "kids", null)
        // One group alone shows: its channels are those of the list's first country, after which the others share what is left.
        val samples = List(SIZE) {
            ListedSample(it + 1, "Channel ${it + 1}", if (it < GROUP) "FR" else countries.drop(1)[it * 7 / 5 % (countries.size - 1)], themes[it % themes.size], replayDays = 7.takeIf { _ -> it % 2 == 0 })
        }
        lateinit var lists: ChannelLists
        val made = measureTime { lists = listsOf(samples, channels = ::Counted) }
        assertEquals(SIZE, lists.of(ChannelRanking.COUNTRY).groups.sumOf { it.channels.size })
        assertEquals(GROUP, lists.of(ChannelRanking.COUNTRY).groups.first().channels.size)
        val shown = measureTime {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
                InterfaceLanguage("fr") {
                    QorvelTheme { ChannelListScreen(lists, openChannelList(samples[GROUP / 2].channel, ChannelRanking.COUNTRY), source, onPlay = { _, _ -> }, onClose = {}) }
                }
            }
            settle()
        }
        println("list of $SIZE made in $made, shown in $shown")
        forget()
    }

    private fun forget() {
        composed.clear()
        reads.clear()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun aKeyComposesAgainTheRowsItLeavesAndReachesAlone() {
        show()
        repeat(30) { count ->
            forget()
            press(if (count < 20) Key.DirectionDown else Key.DirectionUp)
            assertTrue("$count: ${composed.distinct()}", composed.distinct().size in 1..MAX_ROWS_OF_A_KEY)
        }
    }

    @Test
    fun aMenuComposesNoRowUnderIt() {
        show()
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.onNodeWithTag(MENU_TAG).assertExists()
        repeat(5) { press(Key.DirectionDown) }
        press(Key.Back)
        // Its title, and the entries that name it, look for the channel.
        assertTrue("${composed.distinct()}", composed.distinct().size <= 1)
    }

    /** The rows stay as they are behind the groups, whose keys within one group change none. */
    @Test
    fun theGroupsOpenOverTheRowsWithoutComposingAny() {
        show()
        repeat(3) {
            forget()
            press(Key.DirectionLeft)
            compose.onNodeWithTag(LIST_GROUPS_TAG).assertExists()
            // The card alone, whose mark tells that the remote has left it.
            assertTrue("open: ${composed.distinct()}", composed.distinct().size <= 1)
            forget()
            press(Key.DirectionRight)
            compose.onNodeWithTag(LIST_GROUPS_TAG).assertDoesNotExist()
            assertTrue("closed: ${composed.distinct()}", composed.distinct().size <= 1)
        }
    }

    /** The list is another one at each key, but for the rows it leaves where they are. */
    @Test
    fun aChannelThatMovesComposesNoRowOfTheOthers() {
        show()
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        repeat(4) { press(Key.DirectionDown) }
        press(Key.DirectionCenter)
        compose.onNodeWithText("Haut et bas : déplacer", substring = true).assertExists()
        val took = measureTime {
            repeat(20) { count ->
                forget()
                press(Key.DirectionDown)
                assertTrue("$count: ${composed.distinct()}", composed.distinct().size <= MAX_ROWS_OF_A_KEY)
            }
        }
        println("a move: ${took / 20} each")
    }

    /** A row whose logo failed asks for it again as it comes back: not while the list scrolls, though its address is known. */
    @Test
    fun aHeldKeyAsksForNoLogoUntilItRests() {
        logoUrl = { "http://logos.invalid/${it.key}.png" }
        show()
        repeat(12) { press(Key.DirectionDown) }
        settle()
        requests.clear()

        repeat(12) { press(Key.DirectionUp) }
        repeat(12) { press(Key.DirectionDown) }
        assertEquals(emptyList<Logo>(), requests)
        settle()
        assertTrue("${requests.size}", requests.distinct().size in 1..LINES_READ)
    }

    /** The titles of the lines follow it by themselves, and nothing is read again for it. */
    @Test
    fun theTimeThatPassesComposesNoRow() {
        show()
        repeat(4) {
            compose.onNodeWithText("Film ${it + 1}, ${GROUP / 2}", substring = true).assertExists()
            time += 1.minutes
            compose.mainClock.advanceTimeBy(6_000)
            compose.waitForIdle()
        }
        assertEquals(emptyList<String>(), reads)
        assertEquals(emptyList<Channel>(), composed.distinct())
    }

    /** A key held down crosses the rows without asking the database for any of them. */
    @Test
    fun whatARowShowsIsReadOnceTheRemoteRestsOnly() {
        show()
        compose.mainClock.autoAdvance = false
        val took = measureTime {
            repeat(HELD) {
                compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionDown, pressDurationMillis = 0) }
                compose.mainClock.advanceTimeBy(50)
            }
        }
        println("$HELD keys in $took, ${took / HELD} each")
        assertEquals(emptyList<String>(), reads)
        compose.mainClock.autoAdvance = true
        settle()
        assertTrue("$reads", reads.size in 3..ROWS_SHOWN + 4)
        assertEquals("all the lines at once", 1, reads.count { it == "guide" })
    }

    /** The programme on air by itself is that of the card alone; the lines have their titles from one read, which composes none of them. */
    @Test
    fun aKeyReadsTheProgrammeOnAirOfOneChannel() {
        show()
        repeat(5) {
            press(Key.DirectionDown)
            settle()
            assertEquals("$reads", 1, reads.count { it == "on air" })
            assertEquals("$reads", 1, reads.count { it == "programmes" })
            assertEquals("$reads", 1, reads.count { it == "guide" })
            assertTrue("${composed.distinct()}", composed.distinct().size <= MAX_ROWS_OF_A_KEY)
            forget()
        }
    }

    /** Two sizes would have each logo read again, for the channel left and for the one reached. */
    @Test
    fun theLogoOfARowIsReadInOneSize() {
        logoUrl = { "http://logo.invalid/${it.key}" }
        show()
        repeat(3) {
            press(Key.DirectionDown)
            settle()
        }
        // The other size is that of the name above the programmes.
        val sizes = loads.groupBy({ it.first }, { it.second }).values
        assertTrue("$loads", sizes.isNotEmpty() && sizes.all { it.toSet().size <= 2 && it.contains(CARD_LOGO_PX) })
    }

    @Test
    fun aJumpAcrossTheListComposesTheRowsItShowsAlone() {
        show()
        forget()
        press(Key.ChannelUp)
        assertTrue("${composed.distinct().size}", composed.distinct().size <= ROWS_SHOWN + 1)
        val took = measureTime { repeat(20) { press(Key.ChannelDown) } }
        println("group to group: ${took / 20} each")
        compose.onNodeWithTag(LIST_CURSOR_TAG).assert(hasText("Channel 1"))
    }

    /** From its first channel to its last, then back: the column jumps to the other end of the group. */
    @Test
    fun aRoundOfTheGroupComposesTheRowsItShowsAlone() {
        show()
        press(Key.ChannelDown)
        press(Key.ChannelUp)
        press(Key.ChannelDown)
        compose.onNodeWithTag(LIST_CURSOR_TAG).assert(hasText("Channel 1"))
        forget()
        press(Key.DirectionUp)
        compose.onNodeWithTag(LIST_CURSOR_TAG).assert(hasText("Channel $GROUP"))
        assertTrue("${composed.distinct().size}", composed.distinct().size <= ROWS_SHOWN + 1)
        forget()
        press(Key.DirectionDown)
        compose.onNodeWithTag(LIST_CURSOR_TAG).assert(hasText("Channel 1"))
        assertTrue("${composed.distinct().size}", composed.distinct().size <= ROWS_SHOWN + 1)
    }

    /**
     * Under a country and a theme: 10,000 channels in 60 countries and 11 themes, half of them in the first country. Held down from
     * country to country, a key composes the rows of the theme it shows alone; into the large country and out of it, none.
     */
    @Test
    fun aKeyFromCountryToCountryComposesTheRowsItShowsAlone() {
        val countries = Locale.getISOCountries().take(COUNTRIES)
        val themes = listOf("sport", "news", "movies", "kids", "music", "documentary", "series", "religion", "weather", "shopping", null)
        val samples = List(COUNTRY_SIZE) {
            val country = if (it < COUNTRY_SIZE / 2) countries.first() else countries[1 + it % (COUNTRIES - 1)]
            ListedSample(it + 1, "Channel ${it + 1}", country, themes[it / COUNTRIES % themes.size])
        }
        lateinit var lists: ChannelLists
        val made = measureTime { lists = listsOf(samples, channels = ::Counted) }
        val ranked = lists.of(ChannelRanking.COUNTRY_THEME)
        assertEquals(COUNTRIES, ranked.lines.size)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme { ChannelListScreen(lists, openChannelList(samples.last().channel, ChannelRanking.COUNTRY_THEME), source, onPlay = { _, _ -> }, onClose = {}) }
            }
        }
        settle()
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        val took = measureTime {
            repeat(COUNTRIES) { count ->
                forget()
                press(if (count < COUNTRIES / 2) Key.DirectionDown else Key.DirectionUp)
                assertTrue("$count: ${composed.distinct().size}", composed.distinct().size <= ROWS_SHOWN + 1)
            }
        }
        println("list of $COUNTRY_SIZE made in $made, country to country: ${took / COUNTRIES} each")
        val large = checkNotNull(countryName(countries.first(), Locale.FRENCH))
        repeat(COUNTRIES) { if (compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG) and hasText(large)).fetchSemanticsNodes().isEmpty()) press(Key.DirectionUp) }
        compose.onNodeWithTag(LIST_CURSOR_TAG).assert(hasText(large))
        for (key in listOf(Key.DirectionRight, Key.DirectionLeft, Key.DirectionRight, Key.Back)) {
            forget()
            val one = measureTime { press(key) }
            println("$key in the large country: $one")
            assertTrue("$key: ${composed.distinct().size}", composed.distinct().size <= MAX_ROWS_OF_A_KEY)
        }
    }

    private fun hold() {
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    /** Opens the menu, or the panel of the ticks, and chooses its entry with that [text]. */
    private fun choose(text: String) {
        hold()
        repeat(30) { if (compose.onAllNodesWithTag(MENU_CURSOR_TAG).fetchSemanticsNodes().single().config[SemanticsProperties.Text].single().text != text) press(Key.DirectionDown) }
        press(Key.DirectionCenter)
    }

    /** Ticking copies no group: a key composes the rows it leaves and reaches alone, OK the row it ticks, and the whole group is ticked in one go. */
    @Test
    fun aKeyWhileTickingComposesTheRowsItChangesAlone() {
        show()
        choose("Sélectionner plusieurs")
        repeat(20) { count ->
            forget()
            press(Key.DirectionDown)
            assertTrue("$count: ${composed.distinct()}", composed.distinct().size in 1..MAX_ROWS_OF_A_KEY)
            forget()
            press(Key.DirectionCenter)
            assertTrue("OK $count: ${composed.distinct()}", composed.distinct().size <= 1)
        }
        val ticked = measureTime { choose("Tout cocher dans ce groupe") }
        println("$GROUP channels ticked in $ticked")
        val count = compose.onNodeWithTag(SELECTION_COUNT_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertEquals(count, "$GROUP", count.filter(Char::isDigit))
        val took = measureTime {
            repeat(20) { count ->
                forget()
                press(if (count < 10) Key.DirectionDown else Key.DirectionUp)
                assertTrue("$count: ${composed.distinct()}", composed.distinct().size in 1..MAX_ROWS_OF_A_KEY)
            }
        }
        println("a key with $GROUP ticked: ${took / 20} each")
    }

    /** The key gives the remote back at once: the writing goes on behind. */
    @Test
    fun hidingThousandsTickedDoesNotWaitForTheWriting() {
        show()
        choose("Sélectionner plusieurs")
        choose("Tout cocher dans ce groupe")
        val took = measureTime { choose("Masquer") }
        println("$GROUP channels hidden, the remote back in $took")
        val hide = asked.single() as OrganizeGesture.HideAll
        assertEquals(GROUP, hide.channels.size)
        assertFalse("written meanwhile", pending.isCompleted)
    }

    /** Hundreds ticked move a place at a time without a copy of the group: a key composes the rows it changes alone. */
    @Test
    fun aBlockOfHundredsMovesWithoutComposingTheGroup() {
        show()
        choose("Sélectionner plusieurs")
        repeat(BLOCK - 1) {
            press(Key.DirectionDown)
            press(Key.DirectionCenter)
        }
        choose("Déplacer en bloc")
        compose.onNodeWithText("Haut et bas", substring = true).assertExists()
        val took = measureTime {
            repeat(10) { count ->
                forget()
                press(Key.DirectionDown)
                assertTrue("$count: ${composed.distinct()}", composed.distinct().size <= MAX_ROWS_OF_A_KEY)
            }
        }
        println("a block of $BLOCK in $GROUP: ${took / 10} a key")
        press(Key.DirectionCenter)
        val move = asked.single() as OrganizeGesture.MoveChannels
        assertEquals(BLOCK, move.channels.size)
    }

    private companion object {
        const val BLOCK = 300
        const val SIZE = 12_000

        /** The channels of the group the list opens on. */
        const val GROUP = 10_000
        const val HELD = 60

        /** Those the key leaves and reaches, the one it brings on the screen, and the one the list composes ahead. */
        const val MAX_ROWS_OF_A_KEY = 4

        const val CARD_LOGO_PX = 38

        /** On a screen, with the one composed ahead. */
        const val ROWS_SHOWN = 8

        /** Those on a screen, and a few on each side. */
        const val LINES_READ = 13

        const val COUNTRY_SIZE = 10_000
        const val COUNTRIES = 60
    }
}
