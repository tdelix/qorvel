package io.github.zimbrel.qorvel.tv.live

import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.movies.MOVIE_BAR_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIE_CANNOT_MOVE_TAG
import io.github.zimbrel.qorvel.tv.movies.MOVIE_TIMES_TAG
import io.github.zimbrel.qorvel.tv.movies.MovieButton
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the remote does over a replay on the whole screen, and what its bar says. Forty-five minutes long, over a fake engine. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveReplayBarTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val engine = FakePlaybackEngine<Surface>()
    private val samples = listOf(ListedSample(11, "Hexa", "FR", null, replayDays = 7), ListedSample(12, "Stade", "FR", null))
    private val hexa = samples.first().channel
    private var starts = ReplayStarts.ANYWHERE
    private var lists = 0

    /** The other screens that were opened. */
    private val opened = mutableListOf<String>()
    private lateinit var wanted: MutableStateFlow<LiveState<Channel>>

    /** The replay is above the age of the profile, the live is not. */
    private val locked = RatingCap("child", 12, { _, replay -> flowOf(RatedProgramme(SAMPLE_TIME, if (replay == null) 10 else 16, isOnAdultChannel = false)) }, PinSource({ null }, { Duration.ZERO }))

    /** The minutes of the programme that were asked for, in turn. */
    private val asked = mutableListOf<Long>()

    private fun show(mapping: RemoteMapping = RemoteMapping(), inset: LiveInset? = null, cap: RatingCap? = null) {
        val replay = LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 45.minutes), "Cuisine")
        wanted = MutableStateFlow(openReplay(hexa, replay, listsOf(samples).of(ChannelRanking.COUNTRY).groups.first().key))
        val source = LiveSource(
            itemOf = { PlaybackItem(LIVE) },
            onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) },
            clock = object : Clock { override fun now() = SAMPLE_TIME },
            renderLevel = flowOf(RenderLevel.STANDARD),
            engine = { engine },
            watched = NOTHING_WATCHED,
            cap = cap,
            replayOf = { _, _, seen ->
                asked += seen.inWholeMinutes
                ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen, starts)
            },
        )
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme { LiveScreen(listsOf(samples), ChannelRanking.COUNTRY, wanted, source, onList = { lists++ }, onLeave = {}, mapping = mapping, inset = inset, onGuide = { opened += "guide" }, onSearch = { opened += "search" }) }
            }
        }
        compose.waitForIdle()
    }

    private fun press(keys: List<Key>) = keys.forEach(::press)

    private fun press(key: Key) {
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun pass(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    /** Past the last key, and far enough from the move before for a stream to be opened. */
    private fun settle() = pass(3_200)

    private fun isThere(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun hideTheBar() {
        pass(6_000)
        assertFalse("gone by itself", isThere(MOVIE_BAR_TAG))
    }

    private fun assertOn(button: MovieButton) {
        compose.onNodeWithTag(button.tag).assertIsSelected()
    }

    /** What is read of the line of the time. */
    private fun times(): String = compose.onNodeWithTag(MOVIE_TIMES_TAG).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()

    /** In the place of the zap: the first press only shows it, as any arrow does. */
    @Test
    fun upAndDownShowTheBarAndNeverLeaveTheChannel() {
        show()
        for (key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)) {
            hideTheBar()
            press(key)
            assertTrue("$key", isThere(MOVIE_BAR_TAG))
            assertOn(MovieButton.PLAY)
        }
        settle()
        assertEquals(hexa, wanted.value.channel)
        assertNotNull(wanted.value.replay)
        assertEquals("no list, and nothing opened again", 0 to listOf(0L), lists to asked)
    }

    /** Up goes to the line: the places gone by are read, and the last one alone is asked for. */
    @Test
    fun onTheLineTheSidesChooseAPlaceWhichIsOpenedOnce() {
        show()
        press(Key.DirectionUp)
        compose.onNodeWithTag(MOVIE_TIMES_TAG).assertIsSelected()
        press(listOf(Key.DirectionRight, Key.DirectionRight, Key.DirectionRight, Key.DirectionLeft))
        assertTrue(times(), times().startsWith("2:0"))
        assertEquals("while it is chosen", listOf(0L), asked)
        settle()
        assertEquals(listOf(0L, 2L), asked)
        assertTrue(isThere(MOVIE_BAR_TAG))
        press(Key.DirectionDown)
        assertOn(MovieButton.PLAY)
    }

    /** From a button to the next, OK going by a minute each time. */
    @Test
    fun theButtonsOfTheBarGoByAMinute() {
        show()
        compose.onNodeWithTag(MovieButton.BACK.tag).assertContentDescriptionEquals("Reculer de 1 min")
        compose.onNodeWithTag(MovieButton.FORWARD.tag).assertContentDescriptionEquals("Avancer de 1 min")
        press(Key.DirectionRight)
        assertOn(MovieButton.FORWARD)
        press(listOf(Key.DirectionCenter, Key.DirectionCenter))
        settle()
        assertEquals(listOf(0L, 2L), asked)
        compose.onNodeWithTag(MovieButton.BACK.tag).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals("as a reader of the screen does", listOf(0L, 2L, 1L), asked)
    }

    /** No number of a channel is typed there. */
    @Test
    fun aDigitGoesToItsShareOfTheProgramme() {
        show()
        press(Key.Six)
        settle()
        assertEquals(listOf(0L, 27L), asked)
        assertEquals(hexa, wanted.value.channel)
    }

    @Test
    fun theKeysOfAPlayerGoBackAndForward() {
        show()
        press(listOf(Key.MediaFastForward, Key.MediaFastForward, Key.MediaFastForward))
        settle()
        press(Key.MediaRewind)
        settle()
        assertEquals(listOf(0L, 3L, 2L), asked)
    }

    /** Back first closes the bar; the next one leads to the live, not to the list. */
    @Test
    fun backClosesTheBarThenGivesTheLiveBack() {
        show()
        press(Key.Back)
        assertFalse(isThere(MOVIE_BAR_TAG))
        assertNotNull(wanted.value.replay)
        press(Key.Back)
        assertNull(wanted.value.replay)
        assertEquals(LIVE, engine.item?.url)
        assertEquals(0, lists)
    }

    @Test
    fun theKeyThatStopsGivesTheLiveBackAtOnce() {
        show()
        press(Key.MediaStop)
        assertNull(wanted.value.replay)
        assertEquals(LIVE, engine.item?.url)
    }

    /** Over the live, that one would ask whether to leave the app. */
    @Test
    fun anotherKeySetToGoBackToLiveDoesIt() {
        val red = RemoteKeys.COLOURS.first()
        show(RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE_TIMESHIFT, red, Gesture.SHORT) to RemoteAction.BACK_TO_LIVE)))
        press(Key(red))
        assertNull(wanted.value.replay)
    }

    /** They are none of those of the bar: a zap from a replay leads to the next channel, live. */
    @Test
    fun theKeysOfTheChannelsZapAsOverTheLive() {
        show()
        press(Key.ChannelUp)
        assertEquals(samples.last().channel, wanted.value.channel)
        assertNull(wanted.value.replay)
        assertEquals(LIVE, engine.item?.url)
    }

    @Test
    fun theGuideAndTheSearchOpenOverAReplayThatGoesOn() {
        show()
        press(Key.Guide)
        press(Key.Search)
        assertEquals(listOf("guide", "search"), opened)
        assertNotNull(wanted.value.replay)
        assertEquals(listOf(0L), asked)
    }

    /** As over the live: a key of a colour is set for what the viewer watches. */
    @Test
    fun aKeySetForTheLiveWorksOverAReplay() {
        show(RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE, RemoteKeys.COLOURS.first(), Gesture.SHORT) to RemoteAction.PAUSE_LIVE)))
        press(Key(RemoteKeys.COLOURS.first()))
        assertTrue(wanted.value.paused)
    }

    /** The live keeps its keys, before a replay as after it. */
    @Test
    fun overTheLiveTheKeysAreItsOwn() {
        show()
        press(Key.MediaStop)
        assertFalse("the banner of the live, not the bar", isThere(MOVIE_BAR_TAG))
        press(Key.DirectionDown)
        assertEquals(samples.last().channel, wanted.value.channel)
        press(Key.DirectionLeft)
        assertEquals(1, lists)
    }

    /** The bar stays for a pause, which tells where it is. */
    @Test
    fun okPausesAndPlaysAgainUnderTheBar() {
        show()
        press(Key.DirectionCenter)
        assertFalse(engine.playsWhenReady)
        pass(10_000)
        assertTrue(isThere(MOVIE_BAR_TAG))
        press(Key.MediaPause)
        assertTrue("it only pauses", wanted.value.paused)
        press(Key.DirectionCenter)
        assertTrue(engine.playsWhenReady)
        press(Key.MediaPlay)
        assertFalse("it only plays", wanted.value.paused)
        hideTheBar()
    }

    /** A provider that only plays it whole: where it is shows, with why it cannot be moved in, and no key asks it for anything. */
    @Test
    fun aReplayThatOnlyPlaysWholeSaysWhyItCannotBeMovedIn() {
        starts = ReplayStarts.AT_THE_BEGINNING
        show()
        compose.onNodeWithTag(MOVIE_CANNOT_MOVE_TAG).assertTextEquals("Ni avance ni recul : ce replay est donné en entier.")
        assertFalse(isThere(MOVIE_TIMES_TAG))
        assertFalse(isThere(MovieButton.BACK.tag))
        press(listOf(Key.DirectionUp, Key.DirectionRight, Key.Six, Key.MediaFastForward))
        assertOn(MovieButton.PLAY)
        settle()
        assertEquals(listOf(0L), asked)
    }

    /** No second is shown where the provider knows of none. */
    @Test
    fun aReplayThatStartsOnAMinuteIsShownByMinutes() {
        starts = ReplayStarts.ON_THE_MINUTE
        show()
        assertEquals("0 min sur 45 min", times())
        press(Key.Six)
        assertTrue(times(), Regex("2[67] min sur 45 min").matches(times()))
    }

    /** Said, and the live does not come back over it: OK tries the same place again, the line another one. */
    @Test
    fun aPlaceTheProviderRefusesIsSaidAndOkTriesItAgain() {
        show()
        press(Key.DirectionUp)
        engine.refusal = PlaybackError.NETWORK
        press(Key.Six)
        settle()
        pass(LivePlayer.RETRY_DELAYS.take(3).sumOf { it.inWholeMilliseconds } + 1_000)
        compose.onNode(hasText(NOT_THERE)).assertIsDisplayed()
        assertTrue(isThere(MOVIE_BAR_TAG))
        assertNotNull(wanted.value.replay)

        engine.refusal = null
        press(Key.DirectionCenter)
        pass(100)
        compose.onNode(hasText(NOT_THERE)).assertDoesNotExist()
        assertEquals(27L, asked.last())
        assertTrue(engine.playsWhenReady)
    }

    /** What cannot be read is tried again by OK alone: the bar is on play. */
    @Test
    fun aReplayThatCannotBeReadSaysThatOkTriesItAgain() {
        show()
        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        compose.onNode(hasText("OK : réessayer", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("Lecture/Pause pour réessayer", substring = true)).assertDoesNotExist()
        val before = asked.size
        press(Key.DirectionCenter)
        assertEquals(before + 1, asked.size)
    }

    /** Nothing of it plays: what moves does nothing, and the key that only pauses asks for no PIN. */
    @Test
    fun overALockedReplayOnlyOkAsksForThePin() {
        show(cap = locked)
        press(Key.MediaPause)
        assertFalse(isThere(PIN_FIELD_TAG))
        assertFalse("nothing to pause", wanted.value.paused)
        press(listOf(Key.DirectionRight, Key.Six))
        settle()
        assertEquals(emptyList<Long>(), asked)
        press(Key.Back)
        assertFalse(isThere(MOVIE_BAR_TAG))
        assertNotNull("the bar first", wanted.value.replay)
        press(Key.DirectionCenter)
        assertTrue(isThere(PIN_FIELD_TAG))
    }

    @Test
    fun overALockedReplayBackClosesTheBarThenGivesTheLive() {
        show(cap = locked)
        press(Key.DirectionUp)
        press(Key.Back)
        assertFalse(isThere(MOVIE_BAR_TAG))
        assertNotNull(wanted.value.replay)
        press(Key.Back)
        assertNull(wanted.value.replay)
        assertEquals(LIVE, engine.item?.url)
    }

    /** Above its button, in the place of the corner it has over the live; the bar would otherwise go under it. */
    @Test
    fun theListOfItsSoundsKeepsTheBarAndBackClosesItAlone() {
        show()
        engine.offerTracks(listOf(PlaybackTrack("a1", TrackKind.AUDIO, "fr", null), PlaybackTrack("a2", TrackKind.AUDIO, "en", null)))
        compose.waitForIdle()
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        assertOn(MovieButton.SOUND)
        press(Key.DirectionCenter)
        assertTrue(isThere(QUALITIES_TAG))
        pass(10_000)
        assertTrue(isThere(MOVIE_BAR_TAG))
        press(listOf(Key.DirectionDown, Key.DirectionCenter))
        assertEquals("a2", engine.playing.value[TrackKind.AUDIO]?.id)
        if (isThere(QUALITIES_TAG)) press(Key.Back)
        assertFalse(isThere(QUALITIES_TAG))
        assertTrue(isThere(MOVIE_BAR_TAG))
        assertNotNull(wanted.value.replay)
    }

    /** Up still leads to the line once the bar shows. */
    @Test
    fun whatUpIsSetToDoHoldsUntilTheBarShows() {
        show(RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE_TIMESHIFT, RemoteKeys.DPAD_UP, Gesture.SHORT) to RemoteAction.PLAY_PAUSE)))
        press(Key.DirectionUp)
        assertFalse(wanted.value.paused)
        compose.onNodeWithTag(MOVIE_TIMES_TAG).assertIsSelected()
        hideTheBar()
        press(Key.DirectionUp)
        assertTrue(wanted.value.paused)
    }

    /** The remote is then on another screen. */
    @Test
    fun inTheCornerItHasNoBar() {
        show(inset = LiveInset(top = 20.dp, end = 20.dp, width = 320.dp))
        assertFalse(isThere(MOVIE_BAR_TAG))
        compose.onNode(hasText("Cuisine", substring = true)).assertExists()
    }

    private companion object {
        const val LIVE = "http://stream.invalid/live"
        const val NOT_THERE = "Ce replay n’est pas disponible : le fournisseur ne répond pas ou ne l’a plus."
    }
}
