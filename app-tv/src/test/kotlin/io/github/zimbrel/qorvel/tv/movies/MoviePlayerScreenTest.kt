package io.github.zimbrel.qorvel.tv.movies

import android.app.Application
import android.provider.Settings
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.live.QUALITIES_TAG
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.player.AsideForRefresh
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.remote.LocalRemoteControls
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.ui.movies.LocalDeviceClock
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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

/** What the keys do while a movie plays: what the help of the remote says of it. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-television")
class MoviePlayerScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val engine = FakePlaybackEngine<Surface>()
    private val french = PlaybackTrack("a1", TrackKind.AUDIO, "fr", null)
    private val english = PlaybackTrack("a2", TrackKind.AUDIO, "en", null)
    private val subtitles = PlaybackTrack("s1", TrackKind.SUBTITLE, "fr", null)
    private var closed = 0
    private var time = SAMPLE_TIME
    private lateinit var activity: ActivityController<ComponentActivity>

    private var elsewhere: MovieResume? = null

    private val aside = AsideForRefresh({ 0 }) {}

    /** Whether the screen says that the first picture is awaited. */
    private var isOpening = false

    /** Whether it says that it has nothing open and waits for what is told of the others. */
    private var isAwaitingNews = false
    private var untilHeard: CompletableDeferred<Unit>? = null

    /** What was asked of the source to open the movie, in its order. */
    private val steps = mutableListOf<String>()

    private fun sourceOf(itemOf: suspend (MovieEntry, Long) -> PlaybackItem) = MoviePlayerSource(
        engine = { engine.also { steps += "engine" } },
        itemOf = itemOf,
        keep = { _, _, _ -> },
        seen = {},
        resumeOf = { null },
        trackLanguages = emptyFlow(),
        whileFree = { stop, play -> aside.whileFree("s", stop, play) },
        chosen = { steps += "chosen" },
        elsewhere = { elsewhere },
        opening = {
            isOpening = true
            try {
                awaitCancellation()
            } finally {
                isOpening = false
            }
        },
        untilHeard = untilHeard?.let { { it.await() } },
        awaitingNews = {
            isAwaitingNews = true
            try {
                awaitCancellation()
            } finally {
                isAwaitingNews = false
            }
        },
    )

    private val source by lazy { sourceOf { movie, from -> PlaybackItem("http://stream.invalid/${movie.key}", isRecording = true, startMs = from) } }

    @Test
    fun aMovieOpensUntilItsFirstPicture() {
        open()
        assertTrue(isOpening)
        compose.runOnIdle { engine.offerVideoSize(VideoSize(1280, 720)) }
        compose.waitForIdle()
        assertFalse(isOpening)
    }

    @Test
    fun aMovieThatCannotPlayOpensNoMore() {
        open()
        assertTrue(isOpening)
        compose.runOnIdle { engine.fail(PlaybackError.FORMAT) }
        compose.waitForIdle()
        assertFalse(isOpening)
    }

    /** Building the engine is a part of the wait. */
    @Test
    fun theWaitForAMovieIsCountedOnceFromBeforeItsEngineIsBuilt() {
        open()
        press(Key.DirectionCenter)
        assertEquals(listOf("chosen", "engine"), steps)
    }

    private fun show(
        mapping: RemoteMapping = RemoteMapping(),
        direction: LayoutDirection = LayoutDirection.Ltr,
        from: MoviePlayerSource = source,
        fontScale: Float = 1f,
    ) {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            CompositionLocalProvider(
                LocalRemoteControls provides RemoteControls(mapping),
                LocalLayoutDirection provides direction,
                LocalDeviceClock provides object : Clock { override fun now() = time },
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
            ) {
                QorvelTheme { MoviePlayerScreen(from, MovieEntry("2001", "Fictive Film", "21", "mkv"), startMs = 0, RenderLevel.STANDARD) { closed++ } }
            }
        }
        activity.windowFocusChanged(true)
    }

    private fun open(mapping: RemoteMapping = RemoteMapping(), seekable: Boolean = true, direction: LayoutDirection = LayoutDirection.Ltr) {
        show(mapping, direction)
        compose.waitUntil(5_000) { engine.state.value == PlaybackState.Playing }
        compose.runOnIdle {
            engine.durationMs = if (seekable) 7_200_000 else null
            engine.isSeekable = seekable
            engine.positionMs = 600_000
        }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
    }

    /** Until it may open: while the others are listened to, and while the viewer is asked. */
    @Test
    fun aMovieSaysThatItAwaitsWhatTheOthersTellUntilItOpens() {
        val heard = CompletableDeferred<Unit>()
        untilHeard = heard
        elsewhere = MovieResume(600_000, 7_200_000, 5, "Bedroom")
        show()
        compose.waitUntil(5_000) { isAwaitingNews }
        assertEquals(0, engine.preparations)
        heard.complete(Unit)
        compose.waitUntilExactlyOneExists(hasText("Bedroom", substring = true), 5_000)
        assertTrue(isAwaitingNews)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { engine.state.value == PlaybackState.Playing }
        compose.waitForIdle()
        assertFalse(isAwaitingNews)
    }

    /** A TV may cut the edges of the picture: the bar keeps clear of them, as the banner of the live screen. */
    @Test
    fun theBarKeepsClearOfTheEdges() {
        open()
        assertEquals(DpRect(28.dp, 0.dp, 932.dp, 512.dp), compose.onNodeWithTag(MOVIE_BAR_TAG).getUnclippedBoundsInRoot().copy(top = 0.dp))
    }

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun assertOn(button: MovieButton) = compose.onNodeWithTag(button.tag).assertIsSelected()

    private fun assertAt(position: String) = compose.onNodeWithTag(MOVIE_TIMES_TAG).assertContentDescriptionEquals("$position of 2:00:00")

    private fun back() = compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun pass(millis: Long) {
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    private fun barGoes() {
        pass(BAR_SHOWN_FOR.inWholeMilliseconds + 500)
        assertEquals("gone by itself", false, has(MOVIE_BAR_TAG))
    }

    @Test
    fun theBarShowsAsTheMovieOpensThenGoesByItself() {
        open()
        compose.onNodeWithTag(MOVIE_TIMES_TAG).assertContentDescriptionEquals("10:00 of 2:00:00")
        barGoes()
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun aMovieIsClosedWhileItsSourceIsRefreshedThenGoesOnFromWhereItWas() = runBlocking {
        open()
        val refreshed = CompletableDeferred<Unit>()
        val began = CompletableDeferred<PlaybackState>()
        val refresh = launch(Dispatchers.Default) { aside.during(setOf("s")) { began.complete(engine.state.value); refreshed.await() } }
        compose.waitUntil(5_000) { began.isCompleted }
        assertEquals(PlaybackState.Idle, began.await())
        compose.waitUntilExactlyOneExists(hasText("Updating, then playing…"), 5_000)
        assertEquals(1, engine.preparations)

        refreshed.complete(Unit)
        refresh.join()
        compose.waitUntil(5_000) { engine.state.value == PlaybackState.Playing }
        assertEquals(2 to 600_000L, engine.preparations to engine.item?.startMs)
        assertEquals("the movie is not left", 0, closed)
    }

    @Test
    fun aMovieOpenedDuringARefreshOfItsSourceSaysSoAtOnceAndBackLeavesIt() = runBlocking {
        val refreshed = CompletableDeferred<Unit>()
        val began = CompletableDeferred<Unit>()
        val refresh = launch(Dispatchers.Default) { aside.during(setOf("s")) { began.complete(Unit); refreshed.await() } }
        began.await()
        show()
        compose.waitUntilExactlyOneExists(hasText("Updating, then playing…"), 5_000)
        back()
        assertEquals(1 to 0, closed to engine.preparations)
        refreshed.complete(Unit)
        refresh.join()
    }

    @Test
    fun okAndPlayPausePauseWithTheBarAsLongAsItLasts() {
        open()
        for (key in listOf(Key.DirectionCenter, Key.MediaPlayPause)) {
            barGoes()
            press(key)
            assertEquals("$key", PlaybackState.Paused, engine.state.value)
            pass(20_000)
            assertEquals("$key", true, has(MOVIE_BAR_TAG))
            press(key)
            assertEquals("$key", PlaybackState.Playing, engine.state.value)
        }
        press(Key.MediaPlay)
        assertEquals(PlaybackState.Playing, engine.state.value)
        press(Key.MediaPause)
        assertEquals(PlaybackState.Paused, engine.state.value)
        assertEquals(0, closed)
    }

    @Test
    fun theKeysOfAPlayerMoveOnceTheyStopWhateverIsUnderTheRemote() {
        open()
        barGoes()
        press(Key.MediaFastForward)
        press(Key.MediaFastForward)
        assertAt("10:20")
        press(Key.DirectionUp)
        press(Key.MediaRewind)
        assertEquals("nothing is asked yet", emptyList<Long>(), engine.seeks)
        pass(1_000)
        assertEquals(listOf(610_000L), engine.seeks)
        press(Key.MediaRewind)
        pass(1_000)
        press(Key.Five)
        pass(1_000)
        assertEquals(listOf(610_000L, 600_000L, 3_600_000L), engine.seeks)
    }

    @Test
    fun anArrowOnlyShowsTheBarThatWasHiddenWithTheRemoteOnPlayAndPause() {
        open()
        for (key in listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown)) {
            barGoes()
            press(key)
            assertOn(MovieButton.PLAY)
            compose.onNodeWithTag(MOVIE_TIMES_TAG).assertIsNotSelected()
            pass(1_000)
            assertEquals("$key", emptyList<Long>(), engine.seeks)
            assertEquals("$key", PlaybackState.Playing, engine.state.value)
        }
    }

    @Test
    fun okOnTheButtonsGoesTenSecondsAtATimeWithOneMoveInTheEnd() {
        open()
        press(Key.DirectionRight)
        assertOn(MovieButton.FORWARD)
        assertEquals("the arrow itself moves nothing", emptyList<Long>(), engine.seeks)
        repeat(6) { press(Key.DirectionCenter) }
        assertAt("11:00")
        assertEquals("nothing is asked yet", emptyList<Long>(), engine.seeks)
        pass(1_000)
        assertEquals(listOf(660_000L), engine.seeks)
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        assertOn(MovieButton.BACK)
        press(Key.DirectionCenter)
        pass(1_000)
        assertEquals(listOf(660_000L, 650_000L), engine.seeks)
        assertEquals("OK never paused it", PlaybackState.Playing, engine.state.value)
        assertEquals(1, engine.preparations)
    }

    @Test
    fun theArrowsMoveOnTheLineAlone() {
        open()
        press(Key.DirectionRight)
        press(Key.DirectionUp)
        compose.onNodeWithTag(MOVIE_TIMES_TAG).assertIsSelected()
        compose.onNodeWithTag(MovieButton.FORWARD.tag).assertIsNotSelected()
        compose.onNodeWithTag(MOVIE_HINT_TAG).assertTextEquals("Left, Right: go back, go forward · Down: buttons")
        repeat(5) { press(Key.DirectionRight) }
        assertAt("11:10")
        pass(1_000)
        press(Key.DirectionLeft)
        pass(1_000)
        assertEquals(listOf(670_000L, 660_000L), engine.seeks)
        press(Key.DirectionDown)
        assertOn(MovieButton.FORWARD)
        press(Key.DirectionLeft)
        assertOn(MovieButton.PLAY)
        pass(1_000)
        assertEquals("the arrows are the buttons' again", 2, engine.seeks.size)
    }

    @Test
    fun anArrowHeldOnTheLineGoesOnAndOnTheButtonsDoesNot() {
        open()
        fun hold(key: Key) {
            compose.onNode(isFocused()).performKeyInput {
                keyDown(key)
                advanceEventTime(3_000)
                keyUp(key)
            }
            pass(1_000)
        }
        hold(Key.DirectionRight)
        assertEquals(emptyList<Long>(), engine.seeks)
        press(Key.DirectionUp)
        hold(Key.DirectionRight)
        // The steps go by the time of the device and the move by that of the test: how many moves there are says nothing here.
        assertEquals("further than one press goes: ${engine.seeks}", true, engine.seeks.last() > 610_000L)
    }

    @Test
    fun okOnTheLinePausesAndPlays() {
        open()
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        assertEquals(PlaybackState.Paused, engine.state.value)
        press(Key.DirectionCenter)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun theKeysAndTheBarAreTheSameFromRightToLeft() {
        open(direction = LayoutDirection.Rtl)
        press(Key.DirectionRight)
        assertOn(MovieButton.FORWARD)
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        pass(1_000)
        assertEquals(listOf(610_000L), engine.seeks)
    }

    @Test
    fun theButtonsSayWhatTheyDoAndDoItForAScreenReader() {
        open()
        fun click(button: MovieButton, said: String) {
            compose.onNodeWithTag(button.tag).assertContentDescriptionEquals(said).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        click(MovieButton.PLAY, "Pause")
        assertEquals(PlaybackState.Paused, engine.state.value)
        click(MovieButton.PLAY, "Play")
        assertEquals(PlaybackState.Playing, engine.state.value)
        click(MovieButton.FORWARD, "Go forward 10 s")
        click(MovieButton.BACK, "Go back 10 s")
        click(MovieButton.BACK, "Go back 10 s")
        assertOn(MovieButton.BACK)
        pass(1_000)
        assertEquals(listOf(590_000L), engine.seeks)
    }

    /** What was chosen for the arrows is kept, even where it is what they did by default before. */
    @Test
    fun arrowsSetToGoBackAndOnDoSoFromAnywhere() {
        open(
            RemoteMapping(
                mapOf(
                    KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_LEFT, Gesture.SHORT) to RemoteAction.SEEK_BACK,
                    KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_RIGHT, Gesture.SHORT) to RemoteAction.SEEK_FORWARD,
                ),
            ),
        )
        barGoes()
        press(Key.DirectionRight)
        pass(1_000)
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        pass(1_000)
        assertEquals(listOf(610_000L, 590_000L), engine.seeks)
        assertOn(MovieButton.PLAY)
        compose.onNodeWithTag(MOVIE_HINT_TAG).assertTextEquals("OK: choose · Up: timeline")
    }

    /** There is no other way to the line: what Up and Down are set to do is for the picture alone. */
    @Test
    fun upAndDownSetToDoSomethingElseDoItUntilTheBarShowsThenMoveInIt() {
        open(
            RemoteMapping(
                mapOf(
                    KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_UP, Gesture.SHORT) to RemoteAction.AUDIO_TRACK,
                    KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_DOWN, Gesture.SHORT) to RemoteAction.SUBTITLES,
                ),
            ),
        )
        compose.runOnIdle { engine.offerTracks(listOf(french, english, subtitles)) }
        for (key in listOf(Key.DirectionUp, Key.DirectionDown)) {
            barGoes()
            press(key)
            assertEquals("$key on the picture", true, has(QUALITIES_TAG))
            press(Key.DirectionDown)
            assertEquals("$key: the list keeps its arrows", true, has(QUALITIES_TAG))
            back()
            compose.waitForIdle()
            assertEquals(false, has(QUALITIES_TAG))
        }
        compose.onNodeWithTag(MOVIE_HINT_TAG).assertTextEquals("OK: choose · Left, Right: other button · Up: timeline")
        press(Key.DirectionUp)
        assertEquals("no list once the bar shows", false, has(QUALITIES_TAG))
        compose.onNodeWithTag(MOVIE_TIMES_TAG).assertIsSelected()
        press(Key.DirectionRight)
        pass(1_000)
        assertEquals(listOf(610_000L), engine.seeks)
        press(Key.DirectionDown)
        assertEquals(false, has(QUALITIES_TAG))
        assertOn(MovieButton.PLAY)
    }

    @Test
    fun aSilencedUpGoesToTheLineAndALongOneKeepsWhatItIsSetToDo() {
        open(
            RemoteMapping(
                mapOf(
                    KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_UP, Gesture.SHORT) to RemoteAction.NONE,
                    KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_DOWN, Gesture.LONG) to RemoteAction.AUDIO_TRACK,
                ),
            ),
        )
        compose.runOnIdle { engine.offerTracks(listOf(french, english)) }
        press(Key.DirectionUp)
        compose.onNodeWithTag(MOVIE_TIMES_TAG).assertIsSelected()
        compose.onNode(isFocused()).performKeyInput {
            keyDown(Key.DirectionDown)
            advanceEventTime(1_000)
            keyUp(Key.DirectionDown)
        }
        compose.waitForIdle()
        assertEquals(true, has(QUALITIES_TAG))
    }

    @Test
    fun aKeyThatDoesNothingCallsTheBarToo() {
        open()
        barGoes()
        press(Key.ChannelUp)
        assertEquals(true, has(MOVIE_BAR_TAG))
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun backClosesTheBarAKeyCalledThenTheMovie() {
        open()
        barGoes()
        press(Key.DirectionUp)
        assertEquals(true, has(MOVIE_BAR_TAG))
        back()
        compose.waitForIdle()
        assertEquals(false, has(MOVIE_BAR_TAG))
        assertEquals(0, closed)
        back()
        assertEquals(1, closed)
    }

    @Test
    fun backClosesTheMovieAtOnceUnderTheBarItOpenedWith() {
        open()
        assertEquals(true, has(MOVIE_BAR_TAG))
        back()
        assertEquals(1, closed)
    }

    @Test
    fun theStopKeyClosesTheMovieWhateverShows() {
        open()
        press(Key.DirectionUp)
        press(Key.MediaStop)
        assertEquals(1, closed)
    }

    @Test
    fun aMovieThatCannotBeMovedInSaysSoAndPlaysOn() {
        open(seekable = false)
        barGoes()
        press(Key.DirectionRight)
        assertEquals(true, has(MOVIE_CANNOT_MOVE_TAG))
        assertEquals("no line that would mislead", false, has(MOVIE_TIMES_TAG))
        assertEquals(false, has(MovieButton.BACK.tag) || has(MovieButton.FORWARD.tag))
        for (key in listOf(Key.DirectionUp, Key.DirectionRight, Key.DirectionLeft, Key.MediaFastForward)) press(key)
        assertOn(MovieButton.PLAY)
        compose.onNodeWithTag(MOVIE_HINT_TAG).assertTextEquals("OK: choose")
        pass(1_000)
        assertEquals(emptyList<Long>(), engine.seeks)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun theSoundAndTheSubtitlesAreAfterTheButtonsAndOkListsThem() {
        open()
        compose.runOnIdle { engine.offerTracks(listOf(french, english, subtitles)) }
        barGoes()
        press(Key.ChannelUp)
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        assertOn(MovieButton.SOUND)
        press(Key.DirectionCenter)
        assertEquals(true, has(QUALITIES_TAG))
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals(english, engine.playing.value[TrackKind.AUDIO])
        assertEquals(false, has(QUALITIES_TAG))

        press(Key.DirectionRight)
        assertOn(MovieButton.SUBTITLES)
        press(Key.DirectionCenter)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals(subtitles, engine.playing.value[TrackKind.SUBTITLE])
        press(Key.DirectionCenter)
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        assertEquals(null, engine.playing.value[TrackKind.SUBTITLE])

        press(Key.DirectionCenter)
        back()
        compose.waitForIdle()
        assertEquals("Back closes the list alone", false, has(QUALITIES_TAG))
        assertEquals(true, has(MOVIE_BAR_TAG))
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        pass(1_000)
        assertEquals("the arrows are the line's again", 1, engine.seeks.size)
        assertEquals("the stream is never opened again for a track", 1, engine.preparations)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(0, closed)
    }

    private fun openSounds(sounds: List<PlaybackTrack>, direction: LayoutDirection = LayoutDirection.Ltr) {
        open(direction = direction)
        compose.runOnIdle { engine.offerTracks(sounds) }
        press(Key.ChannelUp)
        repeat(2) { press(Key.DirectionRight) }
        assertOn(MovieButton.SOUND)
        press(Key.DirectionCenter)
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    @Test
    fun theListOpensOverTheButtonItComesFrom() {
        openSounds(listOf(french, english))
        val (list, bar) = bounds(QUALITIES_TAG) to bounds(MOVIE_BAR_TAG)
        // The tag of a button is within its padding.
        assertEquals(bounds(MovieButton.SOUND.tag).left.value - 10, list.left.value, 1f)
        assertTrue("$list just above $bar", (bar.top - list.bottom).value in 4f..16f)
        compose.onNodeWithTag(MOVIE_HINT_TAG).assertTextEquals("Up and down: choose · Back: close")
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals(english, engine.playing.value[TrackKind.AUDIO])
        compose.onNodeWithTag(MOVIE_HINT_TAG).assertTextEquals("OK: choose · Left, Right: other button · Up: timeline")
    }

    /** The bar goes from left to right there too: on its left, the list would go past its edge. */
    @Test
    fun rightToLeftTheListStaysWithinTheBarOverItsButton() {
        openSounds(listOf(french, english), LayoutDirection.Rtl)
        val (list, bar, button) = listOf(QUALITIES_TAG, MOVIE_BAR_TAG, MovieButton.SOUND.tag).map(::bounds)
        assertEquals("by the edge of the bar", bar.left.value, list.left.value, 1f)
        assertTrue("$list just above $bar", (bar.top - list.bottom).value in 4f..16f)
        assertTrue("$list over $button", list.left <= button.left && list.right >= button.right)
    }

    @Test
    fun aLongListGrowsUpwardsThenGoesByWithinTheScreen() {
        openSounds((1..30).map { PlaybackTrack("a$it", TrackKind.AUDIO, null, "Sound $it") })
        val (list, bar) = bounds(QUALITIES_TAG) to bounds(MOVIE_BAR_TAG)
        assertTrue("$list above $bar", list.top >= 20.dp && list.bottom <= bar.top)
        repeat(29) { press(Key.DirectionDown) }
        press(Key.DirectionCenter)
        assertEquals("a30", engine.playing.value[TrackKind.AUDIO]?.id)
    }

    @Test
    fun okAsksAgainAfterAFailure() {
        open()
        compose.runOnIdle { engine.fail(PlaybackError.NETWORK) }
        compose.waitForIdle()
        assertEquals(false, has(MOVIE_BAR_TAG))
        press(Key.DirectionRight)
        assertEquals(1, engine.preparations)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { engine.preparations == 2 && engine.state.value == PlaybackState.Playing }
        assertEquals(600_000L, engine.item?.startMs)
    }

    /** Neither a wait nor any other key has it play: a subscription may accept one device alone. */
    @Test
    fun whatAnotherDeviceMayBePlayingWaitsForOk() {
        elsewhere = MovieResume(600_000, 7_200_000, 5, "Bedroom")
        show()
        pass(5_000)
        assertSays("“Bedroom” was playing this less than a minute ago. Stop it there first: a subscription may accept only one device at a time.\nOK: play here · Back: go back")
        assertFalse(isOpening)
        assertFalse(has(MOVIE_BAR_TAG))
        listOf(Key.DirectionRight, Key.DirectionUp, Key.MediaPause).forEach(::press)
        assertFalse(has(MOVIE_BAR_TAG))
        assertEquals(0, engine.preparations)
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { engine.state.value == PlaybackState.Playing }
        assertEquals(1, engine.preparations)
        assertSays(null)
        assertEquals(listOf("chosen", "engine", "chosen"), steps)
    }

    @Test
    fun backLeavesAtOnceWhatAnotherDeviceMayBePlaying() {
        elsewhere = MovieResume(600_000, 7_200_000, 5, "")
        show()
        assertSays("Another of your devices was playing this less than a minute ago. Stop it there first: a subscription may accept only one device at a time.\nOK: play here · Back: go back")
        press(Key.DirectionRight)
        back()
        assertEquals(1 to 0, closed to engine.preparations)
    }

    @Test
    fun theKeysDoWhatTheyAreSetToDo() {
        val set = mapOf(
            KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.SEEK_FORWARD,
            KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_RIGHT, Gesture.SHORT) to RemoteAction.NONE,
            KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.GUIDE, Gesture.SHORT) to RemoteAction.SUBTITLES,
        )
        open(RemoteMapping(set))
        compose.runOnIdle { engine.offerTracks(listOf(french, subtitles)) }
        press(Key.DirectionRight)
        assertOn(MovieButton.PLAY)
        press(Key.ChannelUp)
        pass(1_000)
        assertEquals(listOf(610_000L), engine.seeks)
        press(Key.Guide)
        assertEquals(true, has(QUALITIES_TAG))
    }

    private fun assertSays(text: String?) = assertEquals(
        listOfNotNull(text), compose.onAllNodes(hasTestTag(MOVIE_SIGN_TAG)).fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }.map { it.text },
    )

    @Test
    fun aMovieSaysThatItOpensAsLongAsNothingOfItWasSeen() {
        engine.loading = true
        show()
        assertSays("Opening the movie…")
        pass(5_000)
        assertSays("Opening the movie…")
        compose.runOnIdle { engine.loading = false; engine.play() }
        pass(100)
        assertSays(null)
    }

    /** The network is slow, or the movie was moved: it is open already, and a wait too short to be read is not told. */
    @Test
    fun aMovieThatWaitsSaysThatItLoadsOnceItLasts() {
        open()
        compose.runOnIdle { engine.buffer() }
        pass(800)
        assertSays(null)
        pass(400)
        assertSays("Loading…")
        compose.runOnIdle { engine.play() }
        pass(100)
        assertSays(null)
    }

    @Test
    fun aMovieThatGivesTheSoundToAnotherAppSaysThatItIsPaused() {
        open()
        compose.runOnIdle { engine.hold() }
        pass(1_200)
        assertSays("Paused")
        compose.runOnIdle { engine.regain() }
        pass(100)
        assertSays(null)
    }

    @Test
    fun askedAgainAfterAFailureItSaysThatItReconnects() {
        open()
        compose.runOnIdle { engine.loading = true; engine.fail(PlaybackError.NETWORK) }
        compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.waitUntil(5_000) { engine.preparations == 2 }
        pass(100)
        assertSays("Reconnecting…")
    }

    @Test
    fun backInFrontAMovieSeenBeforeSaysThatItReconnects() {
        open()
        compose.runOnIdle { engine.loading = true }
        activity.pause().stop()
        compose.waitUntil(5_000) { engine.state.value == PlaybackState.Idle }
        activity.restart().resume()
        compose.waitUntil(5_000) { engine.preparations == 2 }
        pass(1_200)
        assertSays("Reconnecting…")
    }

    private fun clockOf(hours: Int) = Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "$hours")

    private fun assertEnds(at: Instant, is24Hour: Boolean = true) =
        compose.onNodeWithTag(MOVIE_END_TAG).assertTextEquals("Ends at ${LocaleFormats(Locale.getDefault(), is24Hour).time(at)}")

    @Test
    fun theBarSaysWhenTheMovieEndsWhereTheViewerGoesIncluded() {
        clockOf(24)
        open()
        assertEnds(time + 110.minutes)
        press(Key.DirectionCenter)
        time += 5.minutes
        pass(1_100)
        assertEnds(time + 110.minutes)
        press(Key.Five)
        assertEquals("nothing is asked yet", emptyList<Long>(), engine.seeks)
        assertEnds(time + 60.minutes)
        pass(1_000)
        assertEnds(time + 60.minutes)
        compose.runOnIdle { engine.buffer() }
        time += 3.minutes
        pass(1_100)
        assertEnds(time + 60.minutes)
    }

    @Test
    fun theEndIsOnTheClockOfTheDeviceAndIsNeverSaidByItself() {
        clockOf(12)
        open()
        assertEnds(time + 110.minutes, is24Hour = false)
        assertEquals(null, compose.onNodeWithTag(MOVIE_END_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test
    fun aMovieOfNoKnownLengthSaysNoEndAndOneThatCannotBeMovedInDoes() {
        clockOf(24)
        open(seekable = false)
        assertEquals(false, has(MOVIE_END_TAG))
        compose.runOnIdle { engine.durationMs = 7_200_000 }
        pass(600)
        assertEquals(true, has(MOVIE_CANNOT_MOVE_TAG))
        assertEnds(time + 110.minutes)
    }

    /** What a film says once libVLC is given up on: the first time it may be changed, then only quitting helps. */
    private fun says(text: String, from: MoviePlayerSource = source, fontScale: Float = 1f, fail: () -> Unit = {}) {
        show(from = from, fontScale = fontScale)
        if (from === source) compose.waitUntil(5_000) { engine.state.value == PlaybackState.Playing }
        compose.runOnIdle(fail)
        compose.waitForIdle()
        val node = compose.onNodeWithText(text)
        node.assertExists()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("$bounds is within the screen", bounds.left >= 0.dp && bounds.right <= 960.dp && bounds.bottom <= 540.dp)
    }

    private val noRoomForIt = sourceOf { _, _ -> throw StreamGate.StillOpenForGoodException() }

    @Test
    fun aFilmWhoseEngineIsStuckSaysToChangeOrQuit() =
        says("libVLC has stopped responding: change channel or quit.") { engine.fail(PlaybackError.STUCK) }

    @Test
    fun aFilmWhoseEnginesAreAllStuckSaysToQuitAndOpenAgain() =
        says("The previous playback may not have ended: choose “Quit QorveL”, then open the app again.") { engine.fail(PlaybackError.STUCK_FOR_GOOD) }

    @Test
    fun aFilmRefusedForAStreamNobodyWillTellClosedSaysToQuitAndOpenAgain() =
        says("The previous playback may not have ended: choose “Quit QorveL”, then open the app again.", from = noRoomForIt)

    @Test
    @Config(qualifiers = "de-w960dp-h540dp-television")
    fun theGermanTextFitsTheScreenInLargeType() =
        says("Die vorige Wiedergabe ist vielleicht nicht beendet: Wählen Sie „QorveL beenden“ und öffnen Sie die App erneut.", fontScale = 1.6f) {
            engine.fail(PlaybackError.STUCK_FOR_GOOD)
        }

    @Test
    @Config(qualifiers = "de-w960dp-h540dp-television")
    fun whatIsSaidOfTheOtherDeviceFitsTheScreenInLargeType() {
        elsewhere = MovieResume(600_000, 7_200_000, 5, "Wohnzimmerfernseher ".repeat(12))
        show(fontScale = 1.6f)
        val bounds = compose.onNodeWithTag(MOVIE_SIGN_TAG).getUnclippedBoundsInRoot()
        assertTrue("$bounds is within the screen", bounds.left >= 0.dp && bounds.right <= 960.dp && bounds.top >= 0.dp && bounds.bottom <= 540.dp)
    }

    @Test
    @Config(qualifiers = "fr-w960dp-h540dp-television")
    fun theFrenchTextFitsTheScreenInLargeType() =
        says("La lecture précédente n’est peut-être pas terminée : choisissez « Quitter QorveL », puis rouvrez l’application.", fontScale = 1.6f) {
            engine.fail(PlaybackError.STUCK_FOR_GOOD)
        }
}
