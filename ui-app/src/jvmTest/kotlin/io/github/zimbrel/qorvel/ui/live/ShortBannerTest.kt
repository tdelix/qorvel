package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_preparing
import io.github.zimbrel.qorvel.resources.list_rank_country
import io.github.zimbrel.qorvel.resources.list_rank_theme
import io.github.zimbrel.qorvel.resources.list_ranked_by_said
import io.github.zimbrel.qorvel.resources.live_banner_fold
import io.github.zimbrel.qorvel.resources.live_banner_open
import io.github.zimbrel.qorvel.resources.live_fullscreen
import io.github.zimbrel.qorvel.resources.live_next_channel
import io.github.zimbrel.qorvel.resources.live_no_programme
import io.github.zimbrel.qorvel.resources.live_pause_action
import io.github.zimbrel.qorvel.resources.live_previous_channel
import io.github.zimbrel.qorvel.resources.live_replay_back
import io.github.zimbrel.qorvel.resources.live_replay_forward
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.StringResource
import org.junit.Rule
import org.junit.rules.TestRule

/** The banner of a low phone, the list under it, and the arrow between the short one and the whole one. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class ShortBannerTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val rows = List(30) { LiveChannel(Channel("s", "$it"), "Channel $it", it) }
    private val all = rows.map { it.channel }
    private val groups = MutableStateFlow<List<LiveGroup>?>(listOf(LiveGroup("g", "Group", rows)))
    private val source = ChannelListSource({ groups }, { flowOf(null) }, { flowOf(emptyList()) })
    private val session = LiveSession(
        scope, FakePlaybackEngine<Any>(), MutableStateFlow(all), all[0], replayOf = { _, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen, ReplayStarts.ANYWHERE) },
    ) { PlaybackItem("http://stream.invalid/live") }
    private val held = HeldChannelList(ChannelListState(open = "g"))
    private var about by mutableStateOf(ABOUT)

    /** Without the menu of the app nor the bars of the system, which a low phone of 640 has beside this. */
    private var height = LOW
    private var width = 360
    private var fontScale = 1f

    /** That of the system, which tells its size apart from what its content is given: a scene alone keeps the one it was made with. */
    private var window by mutableStateOf(IntSize.Zero)
    private val keyboard = mutableIntStateOf(0)
    private val insets = object : WindowInsets {
        override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getTop(density: Density) = 0
        override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getBottom(density: Density) = keyboard.intValue
    }
    private val info = object : WindowInfo {
        override val isWindowFocused = true
        override val containerSize get() = window
    }
    private val scene by lazy {
        session.start()
        window = IntSize(width, height)
        // As high as any of the tests makes it: what is beyond the window is not drawn.
        ImageComposeScene(width, 900, density = Density(1f, fontScale), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalWindowInfo provides info) {
                    LiveScreen(session, all, { "Channel ${it.key}" }, { }, about = about.copy(number = 7), onZap = { session.zap(it) }, banner = held.banner, list = { m ->
                        ChannelListScreen(source, all[0], {}, { _, _ -> }, null, m, held)
                    })
                }
            }
        }.also { it.constraints = Constraints(maxWidth = width, maxHeight = height) }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() {
        scene.close()
        session.close()
        scope.cancel()
    }

    private fun ranked(ranking: StringResource) = hands.said(Res.string.list_ranked_by_said, hands.said(ranking))

    private val hasItsLineInTheList get() = held.scroll.layoutInfo.visibleItemsInfo.any { it.key == "ranking" }

    @Test
    fun aLowPhoneHasAShortBannerAndChannelsUnderIt() = hands.run {
        until(Res.string.live_banner_open)
        for (there in listOf(Res.string.live_pause_action, Res.string.live_fullscreen)) assertTrue(shows(there), said(there))
        assertTrue(shows("7 · ") && shows("Rugby"), "the channel and its programme")
        for (away in listOf(Res.string.live_previous_channel, Res.string.live_next_channel)) assertFalse(shows(away), said(away))
        assertFalse(shows(ranked(Res.string.list_rank_country)))
        held.scroll.requestScrollToItem(1)
        frames()
        val whole = nodes().filter { "Channel " in it.says() && it.boundsInRoot.run { height >= 56f && bottom <= LOW && top > 202f } }
        assertTrue(whole.size >= 3, "${whole.map { it.says() }}")
    }

    @Test
    fun aTallerPhoneKeepsTheWholeBannerAndNoArrow() = hands.run {
        height = 740
        until(Res.string.live_next_channel)
        assertFalse(shows(Res.string.live_banner_open) || shows(Res.string.live_banner_fold))
        assertTrue(hasItsLineInTheList)
    }

    /** With little to say, the whole banner would leave enough channels: that of the next one would not. */
    @Test
    fun whatPlaysDoesNotTellWhichBannerItIs() = hands.run {
        about = LiveAbout()
        until(Res.string.live_banner_open)
        assertTrue(shows(Res.string.live_no_programme))
        about = ABOUT
        frames()
        assertTrue(shows(Res.string.live_banner_open))
    }

    /** The screen shared with another app that is closed, or a window of a computer: as wide as before, and its new size known before its new layout. */
    @Test
    fun aWindowThatGetsHigherHasTheWholeBannerAtOnce() = hands.run {
        height = 520
        until(Res.string.live_banner_open)
        window = IntSize(360, 900)
        scene.constraints = Constraints(maxWidth = 360, maxHeight = 900)
        frames()
        assertFalse(shows(Res.string.live_banner_open), "nothing of the height of before is kept")
        assertTrue(shows(Res.string.live_next_channel))
    }

    /** The same window, with more room in it than it had: not at once, for the bars of the system may be on their way back. */
    @Test
    fun moreRoomInTheSameWindowIsTakenOnceItLasts() = hands.run {
        until(Res.string.live_banner_open)
        scene.constraints = Constraints(maxWidth = 360, maxHeight = 900)
        frames()
        assertTrue(shows(Res.string.live_banner_open))
        assertTrue(comes({ frames(1) }) { shows(Res.string.live_next_channel) }, "the whole banner")
    }

    /** In one step, as one that is not animated. */
    @Test
    fun aKeyboardThatGoesLeavesTheBannerAsItWas() {
        val held = HeldBanner()
        val seen = mutableListOf<Boolean>()
        val alone = ImageComposeScene(360, 450, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                Box(Modifier.windowInsetsPadding(insets)) {
                    UnderPicture(held, Modifier.fillMaxSize(), keyboard = insets, banner = { isShort, _ -> SideEffect { seen += isShort } }, list = { Box(it) })
                }
            }
        }
        val hands = Hands(loop) { alone }
        try {
            for (bottom in listOf(0, 300, 0, 300, 0)) {
                keyboard.intValue = bottom
                hands.frames()
            }
            assertEquals(setOf(false), seen.toSet())
        } finally {
            alone.close()
        }
    }

    /** What little there is under a wide picture goes to the line of the arrow before it goes to the list. */
    @Test
    fun theArrowIsWholeInAWindowWithNextToNothingUnderThePicture() = hands.run {
        width = 640
        height = 500
        fontScale = 2f
        held.banner.isOpen = true
        until(Res.string.live_banner_fold)
        val bounds = nodes().single { it.says() == said(Res.string.live_banner_fold) }.boundsInRoot
        assertTrue(bounds.height >= 56f && bounds.bottom <= 500f, "$bounds")
        touch(Res.string.live_banner_fold)
        assertTrue(shows(Res.string.live_pause_action))
    }

    /** Its line would go to the banner as the list comes, and its menu with it. */
    @Test
    fun noRankingIsOfferedWhileTheListIsRead() = hands.run {
        val read = groups.value
        groups.value = null
        until(Res.string.list_preparing)
        assertFalse(shows(ranked(Res.string.list_rank_country)))
        touch(Res.string.live_banner_open)
        assertFalse(shows(ranked(Res.string.list_rank_country)))
        groups.value = read
        until(ranked(Res.string.list_rank_country))
    }

    /** From a channel to the next, over the whole screen and back: the viewer alone folds it. */
    @Test
    fun theArrowOpensAllOfItUntilItIsTouchedAgain() = hands.run {
        until(Res.string.live_banner_open)
        touch(Res.string.live_banner_open)
        for (there in listOf(Res.string.live_previous_channel, Res.string.live_pause_action, Res.string.live_next_channel, Res.string.live_fullscreen)) assertTrue(shows(there), said(there))
        assertTrue(shows("Le journal du sport"), "what follows")
        touch(Res.string.live_next_channel)
        assertEquals(all[1], session.state.value.channel)
        touch(Res.string.live_fullscreen)
        frames(20)
        session.back(held)
        frames(20)
        assertTrue(shows(Res.string.live_banner_fold))
        touch(Res.string.live_banner_fold)
        assertTrue(shows(Res.string.live_banner_open))
        assertFalse(shows(Res.string.live_next_channel))
    }

    /** In the open banner and not in the list: another one is read from its first group. */
    @Test
    fun theRankingIsInTheOpenBanner() = hands.run {
        until(Res.string.live_banner_open)
        assertFalse(hasItsLineInTheList)
        held.scroll.dispatchRawDelta(600f)
        frames()
        touch(Res.string.live_banner_open)
        touch(ranked(Res.string.list_rank_country))
        touch(Res.string.list_rank_theme)
        frames(20)
        assertEquals(ListGrouping.THEME, held.state.ranking)
        assertFalse(hasItsLineInTheList)
        assertEquals(0 to 0, held.scroll.firstVisibleItemIndex to held.scroll.firstVisibleItemScrollOffset)
        assertTrue(shows(ranked(Res.string.list_rank_theme)))
    }

    /** One line of it at a time: above the message, whatever the banner. */
    @Test
    fun anEmptyListKeepsTheRankingAboveWhatItSays() = hands.run {
        groups.value = emptyList()
        until(Res.string.list_empty)
        val name = ranked(Res.string.list_rank_country)
        assertEquals(1, nodes().count { it.says() == name })
        touch(Res.string.live_banner_open)
        assertEquals(1, nodes().count { it.says() == name })
    }

    @Test
    fun theLineOfAReplayIsInTheOpenBanner() = hands.run {
        about = LiveAbout("Film")
        until(Res.string.live_banner_open)
        session.tuneReplay(all[0], LiveReplay(SEEN_AGAIN, "Film", startAt = 40.minutes))
        frames(20)
        fun lines() = nodes().count { SemanticsActions.SetProgress in it.config }
        assertEquals(0, lines())
        touch(Res.string.live_banner_open)
        until(Res.string.live_replay_forward)
        assertTrue(shows(Res.string.live_replay_back))
        assertEquals(1, lines())
    }

    @Test
    fun theKeysAndTheScreenReaderStayOnTheArrow() = hands.run {
        until(Res.string.live_banner_open)
        fun node(what: StringResource) = nodes().single { it.says() == said(what) }
        val arrow = node(Res.string.live_banner_open).id
        checkNotNull(node(Res.string.live_banner_open).config[SemanticsActions.RequestFocus].action)()
        frames()
        press(Key.Enter)
        frames()
        assertEquals(true, node(Res.string.live_banner_fold).config.getOrNull(SemanticsProperties.Focused))
        assertEquals(arrow, node(Res.string.live_banner_fold).id, "the same one for the screen reader, which follows it")
        press(Key.Enter)
        frames()
        assertEquals(true, node(Res.string.live_banner_open).config.getOrNull(SemanticsProperties.Focused))
    }

    private val usual = LineHeights(name = 19.dp, title = 17.dp, small = 15.dp, sign = 28.dp, channel = 56.dp)

    /** What is under the picture of a phone of 360 by 640, then at the limit, then on one of 360 by 800. */
    @Test
    fun itIsShortWhereTheWholeOneWouldLeaveLessThanThreeChannels() {
        val fullest = fullestBanner(360.dp, usual)
        assertEquals(166.dp, fullest)
        for ((room, isShort) in listOf(270.dp to true, fullest + (3 * 56).dp - 1.dp to true, fullest + (3 * 56).dp to false, 430.dp to false)) {
            assertEquals(isShort, isBannerShort(room, fullest, usual.channel), "$room")
        }
    }

    private val narrow = HeldBanner.Window(IntSize(360, 800), 360.dp, 1f)

    @Test
    fun neitherTheKeyboardNorTheBarsThatComeBackChangeTheRoom() {
        val banner = HeldBanner()
        fun room(now: Dp, isKeyboardShown: Boolean = false, of: HeldBanner.Window = narrow) = banner.roomIn(of, now, isKeyboardShown)
        assertEquals(430.dp, room(430.dp))
        assertEquals(430.dp, room(130.dp, isKeyboardShown = true))
        assertEquals(430.dp, room(430.dp), "once it is away")
        assertEquals(430.dp, room(478.dp), "the bars of the system are not back yet")
        assertEquals(270.dp, room(270.dp, of = narrow.copy(size = IntSize(360, 640))), "another window")
        assertEquals(430.dp, room(430.dp))
        assertNull(banner.growth)
        assertEquals(430.dp, room(478.dp))
        banner.settle(checkNotNull(banner.growth))
        assertEquals(478.dp, room(478.dp), "they do not come back")
    }

    @Test
    fun theOpenBannerLeavesAChannelInSightAsLongAsItsFirstLineIsWhole() {
        assertEquals(214.dp, openBannerAtMost(270.dp, usual))
        assertEquals(80.dp, openBannerAtMost(100.dp, usual))
    }

    private companion object {
        /** In dp, and in pixels: of the 640 of a small phone, 112 are for the system, the profile and the menu. */
        const val LOW = 484
    }
}
