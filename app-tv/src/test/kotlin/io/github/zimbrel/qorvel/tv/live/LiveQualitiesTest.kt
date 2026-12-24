package io.github.zimbrel.qorvel.tv.live

import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.organize.PANEL_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The qualities of a line chosen over the live, over a fake engine: Alpha stands for FHD, HD and SD, Beta is alone. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveQualitiesTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val engines = mutableListOf<FakePlaybackEngine<Surface>>()
    private val engine get() = engines.single()
    private val asked = mutableListOf<String>()

    /** For each address asked, whether nothing played then: the stream before was stopped. */
    private val stoppedWhenAsked = mutableListOf<Boolean>()
    private val watched = mutableListOf<String>()
    private val latest = MutableStateFlow(emptyList<Channel>())

    private val alpha = ListedSample(1, "Alpha", "FR", null)
    private val beta = ListedSample(2, "Beta", "FR", null)
    private val lists = listsOf(listOf(alpha, beta), channels = { withQualities(it, 1) })
    private val hd = Channel("s", "1-HD")

    private lateinit var wanted: MutableStateFlow<LiveState<Channel>>
    private var listsOpened = 0
    private var inset by mutableStateOf<LiveInset?>(null)
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()

    /** With a key for the last channel, which has none by default. */
    private var mapping = RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE, RemoteKeys.COLOURS.first(), Gesture.SHORT) to RemoteAction.LAST_CHANNEL))

    private val source = LiveSource(
        itemOf = { channel ->
            asked += channel.key
            stoppedWhenAsked += engines.lastOrNull()?.state?.value.let { it == null || it == PlaybackState.Idle }
            PlaybackItem("http://stream.invalid/${channel.key}")
        },
        onAir = { _, _ -> flowOf(OnAir.NOTHING) },
        clock = Clock.System,
        renderLevel = flowOf(RenderLevel.STANDARD),
        engine = { FakePlaybackEngine<Surface>().also { engines += it } },
        watched = WatchedChannels(latest) { channel, _ -> if (watched.lastOrNull() != channel.key) watched += channel.key },
        replayOf = { channel, _, seen ->
            asked += "replay-${channel.key}"
            ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen)
        },
    )

    /** As the lists show names without their quality marks: the qualities of Alpha share its name, but the one without a mark. */
    private val shownLists = listsOf(listOf(alpha, beta), channels = { channels ->
        val its = channels.getValue(alpha.channel)
        val qualities = listOf(
            Variant(alpha.channel, "Alpha", 1, true, "FHD"),
            Variant(hd, "Alpha", 101, true, "HD"),
            Variant(Channel("s", "1-B"), "Alpha (backup)", 201, true, null),
        )
        channels + (alpha.channel to its.copy(variants = qualities))
    })

    private fun show(lists: ChannelLists = this.lists) {
        wanted = MutableStateFlow(openLive(alpha.channel, lists.of(ChannelRanking.COUNTRY).groups.first().key))
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme { LiveScreen(lists, ChannelRanking.COUNTRY, wanted, source, onList = { listsOpened++ }, onLeave = {}, inset = inset, mapping = mapping) }
            }
        }
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun press(keys: List<Key>) = keys.forEach(::press)

    private fun holdOk() {
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    private fun listQualities() = holdOk()

    /** From the closed banner. */
    private fun openBanner() {
        press(Key.DirectionCenter)
        assertTrue(isOpen())
    }

    private fun isOpen() = compose.onAllNodesWithTag(OPEN_BANNER_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun pass(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun isPanelShown() = compose.onAllNodesWithTag(QUALITIES_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun cursor(): String = compose.onNodeWithTag(PANEL_CURSOR_TAG).fetchSemanticsNode().config
        .getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString(" ") { it.text }

    private fun assertShown(text: String) = compose.onNode(hasText(text)).assertIsDisplayed()

    /** A long OK lists the qualities at once, on the one playing, banner or not, and from the banner opened in full. */
    @Test
    fun aLongOkListsTheQualitiesWhateverTheBanner() {
        show()
        holdOk()
        assertTrue("over the closed banner", isPanelShown())
        assertTrue(cursor(), cursor().startsWith("1 FHD En cours"))
        press(Key.Back)
        openBanner()
        holdOk()
        assertTrue("from the banner opened in full, folded", isPanelShown() && !isOpen())
        press(Key.Back)
        pass(BANNER_MS)
        compose.onNodeWithTag(BANNER_TAG).assertDoesNotExist()
        holdOk()
        assertTrue("without the banner", isPanelShown())
        assertEquals("nothing asked to open it", listOf("1"), asked)
    }

    /** What is read aloud beside what shows: the remote is on the picture, which says nothing. */
    private fun told() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }.filter { it.isNotEmpty() }

    /** The line the remote is on is read with the name of the panel, and each one after it. */
    @Test
    fun theQualitiesAreReadAloudOneByOne() {
        show()
        holdOk()
        val opened = told().single { it.startsWith("Qualités") }
        assertTrue(opened, opened.startsWith("Qualités, 1 : FHD, En cours"))
        press(Key.DirectionDown)
        assertTrue("without the title: ${told()}", told().any { it == "101 : HD" } && told().none { it.startsWith("Qualités") })
        press(Key.DirectionUp)
        assertTrue("nor on the first line again: ${told()}", told().any { it == "1 : FHD, En cours" })
        press(Key.Back)
        assertTrue("${told()}", told().none { "FHD" in it })
    }

    @Test
    fun aProfileThatWantsNoNumberListsTheQualitiesWithoutTheirs() {
        show(listsOf(listOf(alpha, beta), showsNumbers = false, channels = { withQualities(it, 1) }))
        holdOk()
        assertTrue(cursor(), cursor().startsWith("FHD En cours"))
        assertFalse(listOf(1, 101, 201).any { number -> compose.onAllNodes(hasText("$number") and hasAnyAncestor(hasTestTag(QUALITIES_TAG))).fetchSemanticsNodes().isNotEmpty() })
    }

    /** A number being typed goes, the channel of the number not being gone to. */
    @Test
    fun aLongOkOverANumberListsTheQualitiesOfTheChannelPlaying() {
        show()
        press(Key(RemoteKeys.DIGITS[2]))
        holdOk()
        assertTrue(isPanelShown())
        assertEquals(alpha.channel, wanted.value.channel)
    }

    /** With the qualities to act on, the sides stay in the banner, at the end of its row too, and give it its time again. */
    @Test
    fun theSidesStayInTheBannerOpenedInFull() {
        show()
        openBanner()
        compose.onNodeWithTag(QUALITY_LINE_TAG).assertIsSelected()
        for (side in listOf(Key.DirectionLeft, Key.DirectionRight)) {
            pass(10_000)
            press(side)
            assertTrue("$side", isOpen())
            compose.onNodeWithTag(QUALITY_LINE_TAG).assertIsSelected()
        }
        press(Key.DirectionCenter)
        assertTrue(isPanelShown())
        assertEquals(listOf("1"), asked)
    }

    /** A key given to the list opens it from the banner too: the arrows alone move in it. */
    @Test
    fun aKeyThatIsNoArrowDoesWhatItDoesOverTheBannerOpenedInFull() {
        mapping = mapping.with(KeyBinding(RemoteContext.LIVE, RemoteKeys.COLOURS.last(), Gesture.SHORT), RemoteAction.CHANNEL_LIST)
        show()
        openBanner()
        press(Key(RemoteKeys.COLOURS.last()))
        assertEquals(1, listsOpened)
    }

    /**
     * OK opens the banner in full, which says the quality playing on a line of its own, under the remote; OK there lists the qualities on
     * the one playing, over the closed banner.
     */
    @Test
    fun theLineOpensOnItsBestAndTheBannerOpenedInFullListsItsQualities() {
        show()
        assertEquals(listOf("1"), asked)
        compose.onNode(hasText("qualités", substring = true)).assertDoesNotExist()

        press(Key.DirectionCenter)
        assertTrue("the banner opened", isOpen())
        assertTrue("not the panel", !isPanelShown())
        assertShown("Qualité : FHD")
        press(Key.DirectionCenter)
        assertTrue(isPanelShown())
        assertTrue("folded under the panel", !isOpen())
        compose.onNodeWithTag(BANNER_TAG).assertIsDisplayed()
        assertShown("Qualités")
        listOf("FHD", "HD", "SD", "101", "201").forEach(::assertShown)
        assertTrue(cursor(), cursor().startsWith("1 FHD En cours"))
        assertEquals("nothing asked to open it", listOf("1"), asked)
    }

    /** Without a key to press, as a screen reader asks for it. */
    @Test
    fun aLineOfThePanelActsForAScreenReader() {
        show()
        listQualities()
        compose.onNode(hasText("HD") and hasAnyAncestor(hasTestTag(QUALITIES_TAG))).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue("closed", !isPanelShown())
        assertEquals(hd, wanted.value.variant)
    }

    /** The stream playing is closed before the address of the quality chosen is asked: one connection at a time. */
    @Test
    fun aQualityChosenPlaysOnceTheOneBeforeIsClosed() {
        show()
        listQualities()
        press(Key.DirectionDown)
        assertTrue(cursor(), cursor().startsWith("101 HD"))
        assertEquals("Down chooses no channel", listOf("1"), asked)
        press(Key.DirectionCenter)

        assertTrue("closed", !isPanelShown())
        assertEquals(listOf("1", "1-HD"), asked)
        assertEquals(listOf(true, true), stoppedWhenAsked)
        assertEquals(PlaybackItem("http://stream.invalid/1-HD"), engine.item)
        assertEquals(hd, wanted.value.variant)
        assertEquals(alpha.channel, wanted.value.channel)
        openBanner()
        assertShown("Qualité : HD")
        press(Key.DirectionCenter)
        assertTrue("on the one playing", cursor().startsWith("101 HD En cours"))
        // The one playing again: nothing is asked.
        press(Key.DirectionCenter)
        assertEquals(listOf("1", "1-HD"), asked)
    }

    @Test
    fun backClosesThePanelAndChangesNothing() {
        show()
        listQualities()
        press(Key.DirectionDown)
        press(Key.Back)
        assertTrue(!isPanelShown())
        assertEquals(listOf("1"), asked)
        assertEquals(null, wanted.value.variant)
        // Up and Down zap again.
        press(Key.DirectionDown)
        assertEquals(listOf("1", "2"), asked)
    }

    /** A channel alone opens the banner in full too, without the line; OK folds it. */
    @Test
    fun aChannelAloneHasNoPanel() {
        show()
        press(Key.ChannelUp)
        assertEquals(listOf("1", "2"), asked)
        holdOk()
        assertTrue(isOpen())
        compose.onNodeWithTag(QUALITY_LINE_TAG).assertDoesNotExist()
        compose.onNode(hasText("qualités", substring = true)).assertDoesNotExist()
        press(Key.DirectionCenter)
        assertTrue(!isOpen() && !isPanelShown())
        compose.onNodeWithTag(BANNER_TAG).assertIsDisplayed()
        assertEquals(listOf("1", "2"), asked)
    }

    /** The qualities are told by their marks, without the name of the channel; one without a mark says that it is the plain one, in the banner too. */
    @Test
    fun qualitiesAreToldByTheirMarks() {
        show(shownLists)
        listQualities()
        assertShown("Standard")
        compose.onNode(hasText("Alpha (backup)")).assertDoesNotExist()
        assertTrue(cursor(), cursor().startsWith("1 FHD En cours"))
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))
        openBanner()
        assertShown("Qualité : Standard")
        press(Key.Back)

        listOf(1, 0, 1).forEach { press(Key(RemoteKeys.DIGITS[it])) }
        assertShown("Alpha · HD")
        pass(2_100)
        assertEquals(hd, wanted.value.variant)
    }

    /** The number of a quality of the line plays that quality, its name shown as it is typed. */
    @Test
    fun theNumberOfAQualityPlaysIt() {
        show()
        listOf(1, 0, 1).forEach { press(Key(RemoteKeys.DIGITS[it])) }
        assertShown("Alpha HD")
        pass(2_100)
        assertEquals(listOf("1", "1-HD"), asked)
        assertEquals(alpha.channel, wanted.value.channel)
        assertEquals(hd, wanted.value.variant)
    }

    /** The choice holds while the line plays: a zap, then the last channel, open it on its best again. The history keeps the line. */
    @Test
    fun theChoiceGoesWithTheLineAndTheHistoryKeepsTheLine() {
        show()
        listQualities()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        pass(WATCHED_MS)
        press(Key.ChannelUp)
        pass(WATCHED_MS)
        latest.value = listOf(beta.channel, alpha.channel)
        compose.waitForIdle()
        press(Key(RemoteKeys.COLOURS.first()))
        assertEquals(listOf("1", "1-HD", "2", "1"), asked)
        assertEquals(null, wanted.value.variant)
        assertEquals(listOf("1", "2"), watched)
    }

    /** The window plays the same stream, the same quality; the panel is for the whole screen only. */
    @Test
    fun theWindowPlaysTheSameQualityAndHasNoPanel() {
        show()
        listQualities()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        listQualities()
        assertTrue(isPanelShown())
        inset = LiveInset(top = 18.dp, end = 20.dp, width = 360.dp)
        compose.waitForIdle()
        assertTrue("closed under another screen", !isPanelShown())
        inset = null
        compose.waitForIdle()
        assertTrue("not back with the whole screen", !isPanelShown())
        assertEquals(listOf("1", "1-HD"), asked)
        assertEquals(2, engine.preparations)
        assertEquals(hd, wanted.value.variant)
    }

    /** A replay is that of the line: no quality to choose for it. */
    @Test
    fun aReplayHasNoPanel() {
        show()
        listQualities()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        val slot = ReplaySlot(Clock.System.now() - 2.hours, Clock.System.now() - 1.hours)
        wanted.value = openReplay(alpha.channel, LiveReplay(slot, null))
        compose.waitForIdle()
        holdOk()
        assertTrue("opened, without the line", isOpen())
        compose.onNodeWithTag(QUALITY_LINE_TAG).assertDoesNotExist()
        press(Key.DirectionCenter)
        assertTrue(!isPanelShown())
        assertEquals("the replay of the line", listOf("1", "1-HD", "replay-1"), asked)
    }


    /** A line that breaks off goes on with its next quality, says so for a while, and the panel follows. */
    @Test
    fun aQualityThatBreaksOffGoesOnWithTheNextAndSaysSo() {
        show()
        pass(1_000)
        engine.end()
        compose.waitForIdle()

        assertEquals(listOf("1", "1-HD"), asked)
        assertEquals("closed before the next address was asked", listOf(true, true), stoppedWhenAsked)
        assertEquals(hd, wanted.value.variant)
        assertShown("Basculé sur HD")
        listQualities()
        assertTrue(cursor(), cursor().startsWith("101 HD En cours"))
        press(Key.Back)

        pass(SWITCH_SAID_MS)
        compose.onNode(hasText("Basculé sur", substring = true)).assertDoesNotExist()
        // The keys are the live's still: Up zaps.
        press(Key.DirectionUp)
        assertEquals("2", asked.last())
    }

    /** The panel open as the quality breaks off would stay on the one before: it closes. */
    @Test
    fun aSwitchClosesThePanel() {
        show()
        listQualities()
        assertTrue(isPanelShown())
        engine.end()
        compose.waitForIdle()
        assertEquals(listOf("1", "1-HD"), asked)
        assertTrue(!isPanelShown())
    }

    /** A switch while the banner is opened in full: its line says at once the quality playing, the notice what it switched to. */
    @Test
    fun aSwitchUnderTheOpenedBannerIsSaidByItsLine() {
        show()
        pass(1_000)
        openBanner()
        assertShown("Qualité : FHD")
        engine.end()
        compose.waitForIdle()
        assertEquals(hd, wanted.value.variant)
        assertShown("Qualité : HD")
        assertShown("Basculé sur HD")
    }

    /** A quality without a mark is told by its name. */
    @Test
    fun aQualityWithoutAMarkIsToldByItsName() {
        val unmarked = listsOf(listOf(alpha, beta), channels = { withQualities(it, 1).let { all -> all + (alpha.channel to all.getValue(alpha.channel).let { line -> line.copy(variants = line.variants.map { it.copy(quality = null) }) }) } })
        wanted = MutableStateFlow(openLive(alpha.channel, unmarked.of(ChannelRanking.COUNTRY).groups.first().key))
        activity.get().setContent {
            InterfaceLanguage("fr") { QorvelTheme { LiveScreen(unmarked, ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}, mapping = mapping) } }
        }
        compose.waitForIdle()
        engine.end()
        compose.waitForIdle()
        assertShown("Basculé sur Alpha HD")
        // Over the picture, the keys staying with the live.
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        pass(4_500)
        assertShown("Basculé sur Alpha HD")
        pass(600)
        compose.onNode(hasText("Basculé sur", substring = true)).assertDoesNotExist()
    }

    private companion object {
        /** Longer than a channel plays before it counts as watched. */
        const val WATCHED_MS = 6_000L

        /** As long as a switch is said, and a little more. */
        const val SWITCH_SAID_MS = 5_100L

        /** As long as the closed banner shows, and a little more. */
        const val BANNER_MS = 5_100L
    }
}
